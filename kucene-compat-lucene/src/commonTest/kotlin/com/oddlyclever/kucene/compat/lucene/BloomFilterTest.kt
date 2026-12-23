package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo as StoreFieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos as StoreFieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions as StoreIndexOptions
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BloomFilterTest {

    @Test
    fun testFuzzySetOperationsDownsizeAndSerialization() {
        val set = FuzzySet.createOptimalSet(200, 0.05f)
        val inserted = (0 until 50).map { "key_$it" }
        for (k in inserted) {
            set.addValue(k)
        }
        for (k in inserted) {
            assertEquals(FuzzySet.ContainsResult.MAYBE, set.contains(k))
        }
        assertTrue(set.getEstimatedUniqueValues() in 30..70)
        assertTrue(set.getSaturation() in 0.0f..1.0f)
        assertTrue(set.toString().startsWith("FuzzySet("))

        val downsized = set.downsize(set.getTargetMaxSaturation())
        assertNotNull(downsized)
        assertTrue(downsized.bloomSize <= set.bloomSize)
        for (k in inserted) {
            assertEquals(FuzzySet.ContainsResult.MAYBE, downsized.contains(k))
        }

        val quality = FuzzySet.createSetBasedOnQuality(100, 0.25f)
        quality.addValue("alpha")
        assertEquals(FuzzySet.ContainsResult.MAYBE, quality.contains("alpha"))

        val memBounded = FuzzySet.createSetBasedOnMaxMemory(1024)
        assertTrue(memBounded.bitSetLength() <= 8192)

        val dir = ByteArrayDirectory()
        dir.createOutput("set.bin").use { downsized.serialize(it) }
        val roundTripped = dir.openInput("set.bin").use { FuzzySet.deserialize(it) }
        assertEquals(downsized.bloomSize, roundTripped.bloomSize)
        assertEquals(downsized.hashCount, roundTripped.hashCount)
        assertEquals(downsized.toString(), roundTripped.toString())
        for (k in inserted) {
            assertEquals(FuzzySet.ContainsResult.MAYBE, roundTripped.contains(k))
        }
    }

    @Test
    fun testBloomFilterCodecAndLazyBloomFilteredLeafReader() {
        val dir = ByteArrayDirectory()
        val segId = StringHelper.randomId()
        val infos = FieldInfos(
            listOf(
                FieldInfo(name = "id", number = 0, indexOptions = IndexOptions.Docs),
                FieldInfo(name = "title", number = 1, indexOptions = IndexOptions.DocsAndFreqsAndPositions),
            ),
        )
        val set = DefaultBloomFilterFactory().getSetForField(100, StoreFieldInfo("id", 0))!!
        set.addValue("doc-1")
        set.addValue("doc-2")
        val compacted = DefaultBloomFilterFactory().downsize(StoreFieldInfo("id", 0), set) ?: set

        BloomFilterCodec.write(
            directory = dir,
            segmentName = "_0",
            segmentId = segId,
            fieldInfos = infos,
            delegatePostingsFormatName = "Lucene104",
            filtersByFieldName = mapOf("id" to compacted),
        )
        assertTrue("_0.blm" in dir.listAll())

        val decoded = BloomFilterCodec.read(dir, "_0", segId, infos)
        assertEquals("Lucene104", decoded.delegatePostingsFormatName)
        assertEquals(setOf("id"), decoded.filtersByFieldName.keys)

        // Verify BloomFilteredLeafReader avoids calling delegate.iterator() on guaranteed-absent terms
        var iteratorOpens = 0
        val baseReader = object : LeafReader() {
            override val maxDoc: Int = 2
            override val numDocs: Int = 2
            override val fieldInfos: StoreFieldInfos = StoreFieldInfos(
                listOf(StoreFieldInfo("id", 0, StoreIndexOptions.DOCS)),
            )
            override val liveDocs: Bits? = null
            override fun terms(field: String): Terms? = if (field != "id") null else object : Terms() {
                override fun size(): Long = 2L
                override fun docCount(): Int = 2
                override fun sumTotalTermFreq(): Long = 2L
                override fun iterator(): TermsEnum {
                    iteratorOpens++
                    val sorted = listOf("doc-1", "doc-2")
                    return object : TermsEnum() {
                        private var idx = -1
                        override fun next(): String? = if (++idx < sorted.size) sorted[idx] else null
                        override fun seekCeil(term: String): SeekStatus {
                            val i = sorted.indexOf(term)
                            return if (i >= 0) {
                                idx = i
                                SeekStatus.FOUND
                            } else SeekStatus.END
                        }
                        override fun term(): String = sorted[idx]
                        override fun docFreq(): Int = 1
                        override fun totalTermFreq(): Long = 1L
                        override fun postings(flags: Int): PostingsEnum = object : PostingsEnum() {
                            private var d = -1
                            override fun freq(): Int = 1
                            override fun nextPosition(): Int = -1
                            override fun startOffset(): Int = -1
                            override fun endOffset(): Int = -1
                            override fun docID(): Int = d
                            override fun nextDoc(): Int {
                                d = if (d == -1) idx else NO_MORE_DOCS
                                return d
                            }
                            override fun advance(target: Int): Int = if (target <= idx) nextDoc() else NO_MORE_DOCS.also { d = it }
                            override fun cost(): Long = 1L
                        }
                    }
                }
            }
            override fun norms(field: String): NumericDocValues? = null
            override fun storedFields(): StoredFields = object : StoredFields {
                override fun document(docId: Int): StoredDocument = StoredDocument(emptyList())
            }
            override fun close() = Unit
        }

        val bloomReader = BloomFilteredLeafReader(baseReader, decoded.filtersByFieldName)
        val te = bloomReader.terms("id")!!.iterator()
        // Query nonexistent terms that the Bloom filter rejects immediately without opening delegate iterator
        var fastRejected = 0
        for (i in 0 until 20) {
            val probe = "missing-primary-key-$i"
            if (compacted.contains(probe) == FuzzySet.ContainsResult.NO) {
                assertFalse(te.seekExact(probe))
                fastRejected++
            }
        }
        assertTrue(fastRejected > 0)
        assertEquals(0, iteratorOpens)
        assertNull(bloomReader.terms("nonexistent"))

        assertTrue(te.seekExact("doc-1"))
        assertEquals(1, iteratorOpens)
        val pe = te.postings(PostingsEnum.NONE)
        assertEquals(0, pe.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, pe.nextDoc())
    }
}
