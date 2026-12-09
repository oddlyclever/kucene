package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreIndexParityApisTest {
    private class StubLeafReader(
        override val maxDoc: Int,
        private val numericValuesMap: Map<Int, Long> = emptyMap(),
        private val softDeleteDocs: Set<Int> = emptySet(),
        private val termsMap: Map<String, Map<String, IntArray>> = emptyMap(),
        override val liveDocs: Bits? = null,
    ) : LeafReader() {
        override val numDocs: Int = if (liveDocs == null) {
            maxDoc
        } else {
            (0 until maxDoc).count { liveDocs.get(it) }
        }

        override val fieldInfos: FieldInfos = FieldInfos(
            buildList {
                if (softDeleteDocs.isNotEmpty() || numericValuesMap.isNotEmpty()) {
                    add(FieldInfo("num", 0, docValuesType = DocValuesType.NUMERIC))
                }
                if (softDeleteDocs.isNotEmpty()) {
                    add(FieldInfo("_soft_deletes", 1, docValuesType = DocValuesType.NUMERIC))
                }
                for (f in termsMap.keys) {
                    add(FieldInfo(f, size + 2, indexOptions = IndexOptions.DOCS_AND_FREQS))
                }
            },
        )

        override fun terms(field: String): Terms? {
            val map = termsMap[field] ?: return null
            val sorted = map.keys.sorted()
            return object : Terms() {
                override fun size(): Long = sorted.size.toLong()
                override fun docCount(): Int = maxDoc
                override fun sumTotalTermFreq(): Long = map.values.sumOf { it.size.toLong() }
                override fun iterator(): TermsEnum = object : BaseTermsEnum() {
                    private var idx = -1
                    override fun next(): String? {
                        idx++
                        return if (idx < sorted.size) sorted[idx] else null
                    }

                    override fun seekCeil(term: String): SeekStatus {
                        val pos = sorted.binarySearch(term)
                        return if (pos >= 0) {
                            idx = pos
                            SeekStatus.FOUND
                        } else {
                            val ins = -pos - 1
                            idx = ins
                            if (ins < sorted.size) SeekStatus.NOT_FOUND else SeekStatus.END
                        }
                    }

                    override fun term(): String = sorted[idx]
                    override fun docFreq(): Int = map[sorted[idx]]!!.size
                    override fun totalTermFreq(): Long = map[sorted[idx]]!!.size.toLong()
                    override fun postings(flags: Int): PostingsEnum = object : PostingsEnum() {
                        private val docs = map[sorted[idx]]!!
                        private var p = -1
                        override fun docID(): Int = when {
                            p < 0 -> -1
                            p >= docs.size -> NO_MORE_DOCS
                            else -> docs[p]
                        }
                        override fun nextDoc(): Int {
                            p++
                            return docID()
                        }
                        override fun advance(target: Int): Int = slowAdvance(target)
                        override fun cost(): Long = docs.size.toLong()
                        override fun freq(): Int = 1
                        override fun nextPosition(): Int = 0
                        override fun startOffset(): Int = -1
                        override fun endOffset(): Int = -1
                    }
                }
            }
        }

        override fun norms(field: String): NumericDocValues? = numericDocValues(field)

        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument = StoredDocument(
                listOf(StoredFieldEntry("id", StoredValue.Text(docId.toString()))),
            )
        }

        override fun numericDocValues(field: String): NumericDocValues? {
            val source = if (field == "_soft_deletes") {
                softDeleteDocs.associateWith { 1L }
            } else {
                numericValuesMap
            }
            if (source.isEmpty()) return null
            val sortedDocs = source.keys.sorted().toIntArray()
            return object : NumericDocValues() {
                private var p = -1
                override fun docID(): Int = when {
                    p < 0 -> -1
                    p >= sortedDocs.size -> NO_MORE_DOCS
                    else -> sortedDocs[p]
                }
                override fun nextDoc(): Int {
                    p++
                    return docID()
                }
                override fun advance(target: Int): Int {
                    while (p + 1 < sortedDocs.size && sortedDocs[p + 1] < target) p++
                    p++
                    return docID()
                }
                override fun advanceExact(target: Int): Boolean {
                    val found = sortedDocs.toList().binarySearch(target)
                    return if (found >= 0) {
                        p = found
                        true
                    } else {
                        false
                    }
                }
                override fun cost(): Long = sortedDocs.size.toLong()
                override fun longValue(): Long = source[sortedDocs[p]]!!
            }
        }

        override fun close() {}
    }

    @Test
    fun testStatesExceptionsBuffersDocsWithFieldAndPrefixCodedTerms() {
        val ex = CorruptSegmentInfoException("bad seg", "seg0", "test.si")
        assertEquals("seg0", ex.getSegmentName())
        val notFound = IndexNotFoundException("missing index")
        assertEquals("missing index", notFound.message)

        val state1 = OrdTermState().apply { ord = 42L }
        val state2 = OrdTermState().apply { copyFrom(state1) }
        assertEquals(42L, state2.clone().ord)

        val sfdi = StoredFieldDataInput(ByteArrayDataInput(byteArrayOf(1, 2, 3)))
        assertEquals(3, sfdi.getLength())

        val buf = FreqAndNormBuffer()
        buf.add(2, 10L)
        buf.add(5, 20L)
        assertEquals(2, buf.size)
        assertEquals(5, buf.freqs[1])
        buf.growNoCopy(32)
        assertTrue(buf.freqs.size >= 32)

        val denseSet = DocsWithFieldSet()
        denseSet.add(0)
        denseSet.addRange(1, 4)
        val denseIt = denseSet.iterator()
        assertEquals(0, denseIt.nextDoc())
        assertEquals(3, denseIt.advance(3))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, denseIt.nextDoc())

        val sparseSet = DocsWithFieldSet()
        sparseSet.add(1)
        sparseSet.add(5)
        val sparseIt = sparseSet.iterator()
        assertEquals(1, sparseIt.nextDoc())
        assertEquals(5, sparseIt.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, sparseIt.nextDoc())

        val builder = PrefixCodedTerms.Builder()
        builder.add("a", "alpha".encodeToByteArray())
        builder.add("a", "alp".plus("hine").encodeToByteArray())
        builder.add("b", "beta".encodeToByteArray())
        val pct = builder.finish()
        pct.setDelGen(99L)
        assertEquals(3L, pct.size())
        val it = pct.iterator()
        assertEquals("alpha", it.next()!!.decodeToString())
        assertEquals("a", it.field())
        assertEquals(99L, it.delGen())
        assertEquals("alphine", it.next()!!.decodeToString())
        assertEquals("beta", it.next()!!.decodeToString())
        assertEquals("b", it.field())
        assertNull(it.next())
    }

    @Test
    fun testDocIDMergerSortedAndUnsorted() {
        val docs1 = intArrayOf(0, 2, 4)
        val docs2 = intArrayOf(1, 3)

        class ArraySub(
            private val docs: IntArray,
            docMap: MergeState.DocMap,
        ) : DocIDMerger.Sub(docMap) {
            private var i = -1
            override fun nextDoc(): Int {
                i++
                return if (i < docs.size) docs[i] else DocIdSetIterator.NO_MORE_DOCS
            }
        }

        val sortedMerger = DocIDMerger.of(
            listOf(
                ArraySub(docs1, MergeState.DocMap { d -> d }),
                ArraySub(docs2, MergeState.DocMap { d -> d }),
            ),
            indexIsSorted = true,
        )
        val collected = ArrayList<Int>()
        while (true) {
            val sub = sortedMerger.next() ?: break
            collected.add(sub.mappedDocID)
        }
        assertEquals(listOf(0, 1, 2, 3, 4), collected)

        val live = FixedBitSet(5).apply { set(0); set(2); set(4) }
        val docMap = MergeState.removeDeletes(5, live)
        assertEquals(0, docMap.get(0))
        assertEquals(-1, docMap.get(1))
        assertEquals(1, docMap.get(2))
        assertEquals(2, docMap.get(4))
    }

    @Test
    fun testDirectoryReadersCodecReadersMultiFieldsAndSoftDeletes() {
        val dir = ByteArrayDirectory()
        val r1 = StubLeafReader(
            maxDoc = 3,
            numericValuesMap = mapOf(0 to 10L, 2 to 30L),
            softDeleteDocs = setOf(1),
            termsMap = mapOf("body" to mapOf("cat" to intArrayOf(0, 2), "dog" to intArrayOf(1))),
        )
        val r2 = StubLeafReader(
            maxDoc = 2,
            numericValuesMap = mapOf(0 to 40L, 1 to 50L),
            termsMap = mapOf("body" to mapOf("cat" to intArrayOf(1), "fox" to intArrayOf(0))),
        )
        val std = StandardDirectoryReader(dir, listOf(r1, r2), version = 7L)
        assertEquals(5, std.maxDoc)
        assertEquals(5, std.numDocs)
        assertEquals(7L, std.getVersion())
        assertTrue(std.isCurrent())

        val soft = SoftDeletesDirectoryReaderWrapper(std, "_soft_deletes")
        assertEquals(4, soft.numDocs)
        assertFalse(soft.leaves()[0].reader.liveDocs!!.get(1))

        val multiTerms = MultiFields.getTerms(std, "body")!!
        val te = multiTerms.iterator()
        assertEquals("cat", te.next())
        assertEquals(3, te.docFreq())
        val pe = te.postings()
        assertEquals(0, pe.nextDoc())
        assertEquals(2, pe.nextDoc())
        assertEquals(4, pe.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, pe.nextDoc())

        val multiNum = MultiDocValues.getNumericValues(std, "num")!!
        assertEquals(0, multiNum.nextDoc())
        assertEquals(10L, multiNum.longValue())
        assertEquals(2, multiNum.nextDoc())
        assertEquals(30L, multiNum.longValue())
        assertEquals(3, multiNum.nextDoc())
        assertEquals(40L, multiNum.longValue())

        val multiLeaf = MultiLeafReader(std)
        assertEquals(5, multiLeaf.maxDoc)

        val codecReader = SlowCodecReaderWrapper.wrap(r2)
        val segInfo = SegmentInfo("_0", ByteArray(SegmentInfo.ID_LENGTH) { 1 }, 2, "Lucene104")
        val segReader = SegmentReader(segInfo, codecReader)
        assertEquals("_0", segReader.getSegmentName())
        val reversed = SortingCodecReader(segReader, intArrayOf(1, 0))
        assertEquals(0, reversed.oldToNew(1))
        assertEquals("1", reversed.storedFields().document(0).get("id"))
    }
}
