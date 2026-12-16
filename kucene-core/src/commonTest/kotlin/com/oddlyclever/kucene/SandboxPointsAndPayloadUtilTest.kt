package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SandboxPointsAndPayloadUtilTest {

    @Test
    fun halfFloatPointEncodesAndQueries1DAnd2D() {
        assertEquals(0.0f, HalfFloatPoint.sortableShortToHalfFloat(HalfFloatPoint.halfFloatToSortableShort(0.0f)))
        assertEquals(1.5f, HalfFloatPoint.sortableShortToHalfFloat(HalfFloatPoint.halfFloatToSortableShort(1.5f)))
        assertEquals(-42.5f, HalfFloatPoint.sortableShortToHalfFloat(HalfFloatPoint.halfFloatToSortableShort(-42.5f)))
        assertEquals(Float.POSITIVE_INFINITY, HalfFloatPoint.sortableShortToHalfFloat(HalfFloatPoint.halfFloatToSortableShort(65520f)))
        assertTrue(HalfFloatPoint.sortableShortToHalfFloat(HalfFloatPoint.halfFloatToSortableShort(Float.NaN)).isNaN())
        assertTrue(HalfFloatPoint.nextUp(1.0f) > 1.0f)
        assertTrue(HalfFloatPoint.nextDown(1.0f) < 1.0f)

        val idx = InMemoryIndex()
        idx.addDocument(Document(listOf(StringField("id", "0", stored = true), HalfFloatPoint.field("hf", -2.5f), HalfFloatPoint.field("hf2", 1.0f, 10.0f))))
        idx.addDocument(Document(listOf(StringField("id", "1", stored = true), HalfFloatPoint.field("hf", 1.5f), HalfFloatPoint.field("hf2", 2.0f, 20.0f))))
        idx.addDocument(Document(listOf(StringField("id", "2", stored = true), HalfFloatPoint.field("hf", 8.0f), HalfFloatPoint.field("hf2", 5.0f, 5.0f))))

        val searcher = IndexSearcher(idx.asReader())
        assertEquals(listOf(1), idx.search(HalfFloatPoint.newExactQuery("hf", 1.5f), 10).scoreDocs.map { it.docId })
        assertEquals(listOf(0, 1), searcher.search(HalfFloatPoint.newRangeQuery("hf", -3.0f, 2.0f), 10).scoreDocs.map { it.docId }.sorted())
        assertEquals(listOf(0, 2), idx.search(HalfFloatPoint.newSetQuery("hf", listOf(-2.5f, 8.0f, 99.0f)), 10).scoreDocs.map { it.docId }.sorted())
        assertEquals(
            listOf(1),
            searcher.search(
                HalfFloatPoint.newRangeQuery("hf2", floatArrayOf(1.5f, 15.0f), floatArrayOf(3.0f, 25.0f)),
                10,
            ).scoreDocs.map { it.docId },
        )
    }

    @Test
    fun latLonBoundingBoxEncodesAndMatchesRelations() {
        assertFailsWith<IllegalArgumentException> { LatLonBoundingBox.encode(10.0, 0.0, 5.0, 1.0) }
        assertFailsWith<IllegalArgumentException> { LatLonBoundingBox.encode(0.0, 10.0, 5.0, 1.0) }

        val idx = InMemoryIndex()
        // Doc 0: box [10..20] x [10..20]
        idx.addDocument(Document(listOf(StringField("id", "0"), LatLonBoundingBox.field("box", 10.0, 10.0, 20.0, 20.0))))
        // Doc 1: box [15..25] x [15..25]
        idx.addDocument(Document(listOf(StringField("id", "1"), LatLonBoundingBox.field("box", 15.0, 15.0, 25.0, 25.0))))
        // Doc 2: box [40..50] x [40..50]
        idx.addDocument(Document(listOf(StringField("id", "2"), LatLonBoundingBox.field("box", 40.0, 40.0, 50.0, 50.0))))

        assertEquals(listOf(0, 1), idx.search(LatLonBoundingBox.newIntersectsQuery("box", 12.0, 12.0, 18.0, 18.0), 10).scoreDocs.map { it.docId }.sorted())
        assertEquals(listOf(0), idx.search(LatLonBoundingBox.newWithinQuery("box", 9.0, 9.0, 21.0, 21.0), 10).scoreDocs.map { it.docId })
        assertEquals(listOf(0), idx.search(LatLonBoundingBox.newContainsQuery("box", 11.0, 11.0, 14.0, 14.0), 10).scoreDocs.map { it.docId })
        assertEquals(listOf(1), idx.search(LatLonBoundingBox.newCrossesQuery("box", 9.0, 9.0, 21.0, 21.0), 10).scoreDocs.map { it.docId })
    }

    @Test
    fun floatPointNearestNeighborFindsClosestDocsAndDistances() {
        val idx = InMemoryIndex()
        idx.addDocument(Document(listOf(StringField("id", "0"), FloatPointNearestNeighbor.field("pt", 10.0f, 10.0f))))
        idx.addDocument(Document(listOf(StringField("id", "1"), FloatPointNearestNeighbor.field("pt", 3.0f, 4.0f))))
        idx.addDocument(Document(listOf(StringField("id", "2"), FloatPointNearestNeighbor.field("pt", -3.0f, -4.0f))))
        idx.addDocument(Document(listOf(StringField("id", "3"), FloatPointNearestNeighbor.field("pt", 1.0f, 0.0f))))

        val searcher = IndexSearcher(idx.asReader())
        assertFailsWith<IllegalArgumentException> { FloatPointNearestNeighbor.nearest(searcher, "pt", 0, 0f, 0f) }

        val top = FloatPointNearestNeighbor.nearest(searcher, "pt", 3, 0.0f, 0.0f)
        assertEquals(4, top.totalHits)
        assertEquals(listOf(3, 1, 2), top.fieldDocs.map { it.docId })
        assertTrue(abs((top.fieldDocs[0].fields[0] as Float) - 1.0f) < 1e-6f)
        assertTrue(abs((top.fieldDocs[1].fields[0] as Float) - 5.0f) < 1e-6f)
        assertTrue(abs((top.fieldDocs[2].fields[0] as Float) - 5.0f) < 1e-6f)
    }

    @Test
    fun payloadSpanUtilExtractsPayloadsAcrossQueries() {
        // Build a synthetic LeafReader holding term positions and per-occurrence payloads.
        val postingsData = mapOf(
            "alpha" to mapOf(0 to listOf(0 to "p-a0".encodeToByteArray(), 3 to "p-a1".encodeToByteArray()), 1 to listOf(0 to "p-a2".encodeToByteArray())),
            "beta" to mapOf(0 to listOf(1 to "p-b0".encodeToByteArray()), 1 to listOf(2 to "p-b1".encodeToByteArray())),
            "gamma" to mapOf(1 to listOf(1 to "p-g0".encodeToByteArray())),
        )
        val leaf = object : LeafReader() {
            override val maxDoc: Int get() = 2
            override val numDocs: Int get() = 2
            override val liveDocs = null
            override val fieldInfos = FieldInfos(
                listOf(FieldInfo("body", 0, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS, omitNorms = false, storePayloads = true)),
            )
            override fun norms(field: String): NumericDocValues? = null
            override fun storedFields(): StoredFields = object : StoredFields {
                override fun document(docId: Int): StoredDocument = StoredDocument(emptyList())
            }
            override fun terms(field: String): Terms? = if (field != "body") null else object : Terms() {
                private val sortedTerms = postingsData.keys.sorted()
                override fun size(): Long = sortedTerms.size.toLong()
                override fun docCount(): Int = 2
                override fun sumTotalTermFreq(): Long = postingsData.values.sumOf { m -> m.values.sumOf { it.size.toLong() } }
                override fun iterator(): TermsEnum = object : TermsEnum() {
                    private var idx = -1
                    override fun next(): String? {
                        idx++
                        return if (idx < sortedTerms.size) sortedTerms[idx] else null
                    }
                    override fun seekCeil(term: String): SeekStatus {
                        val pos = sortedTerms.indexOfFirst { it >= term }
                        return if (pos < 0) SeekStatus.END else {
                            idx = pos
                            if (sortedTerms[pos] == term) SeekStatus.FOUND else SeekStatus.NOT_FOUND
                        }
                    }
                    override fun seekExact(term: String): Boolean {
                        val pos = sortedTerms.indexOf(term)
                        return if (pos >= 0) {
                            idx = pos; true
                        } else {
                            false
                        }
                    }
                    override fun term(): String = sortedTerms[idx]
                    override fun docFreq(): Int = postingsData.getValue(term()).size
                    override fun totalTermFreq(): Long = postingsData.getValue(term()).values.sumOf { it.size.toLong() }
                    override fun postings(flags: Int): PostingsEnum {
                        val docsMap = postingsData.getValue(term())
                        val docIds = docsMap.keys.sorted().toIntArray()
                        return object : PostingsEnum() {
                            private var di = -1
                            private var pi = -1
                            override fun docID(): Int = if (di < 0) -1 else if (di >= docIds.size) NO_MORE_DOCS else docIds[di]
                            override fun nextDoc(): Int { di++; pi = -1; return docID() }
                            override fun advance(target: Int): Int { while (docID() < target) nextDoc(); return docID() }
                            override fun freq(): Int = docsMap.getValue(docID()).size
                            override fun nextPosition(): Int { pi++; return docsMap.getValue(docID())[pi].first }
                            override fun startOffset(): Int = -1
                            override fun endOffset(): Int = -1
                            override fun payload(): ByteArray = docsMap.getValue(docID())[pi].second
                            override fun cost(): Long = docIds.size.toLong()
                        }
                    }
                }
            }
            override fun close() = Unit
        }
        val reader = object : IndexReader() {
            private val ctx = listOf(LeafReaderContext(leaf, 0, 0))
            override fun leaves(): List<LeafReaderContext> = ctx
            override fun doClose() = leaf.close()
        }

        val util = PayloadSpanUtil(reader)
        fun strs(list: List<ByteArray>): List<String> = list.map { it.decodeToString() }

        assertEquals(listOf("p-a0", "p-a1", "p-a2"), strs(util.getPayloadsForQuery(TermQuery("body", "alpha"))))
        assertEquals(listOf("p-a0", "p-b0"), strs(util.getPayloadsForQuery(PhraseQuery("body", listOf("alpha", "beta")))))
        // slop > 0 uses inOrder = false (matching Lucene's PayloadSpanUtil), matching both (alpha@0, beta@1) and (beta@1, alpha@3) in doc 0.
        assertEquals(
            listOf("p-a0", "p-b0", "p-a1", "p-b0", "p-a2", "p-b1"),
            strs(util.getPayloadsForQuery(PhraseQuery("body", listOf("alpha", "beta"), slop = 1))),
        )
        assertEquals(
            listOf("p-a0", "p-b0", "p-a2", "p-g0"),
            strs(util.getPayloadsForQuery(MultiPhraseQuery("body", listOf(listOf("alpha"), listOf("beta", "gamma"))))),
        )
        assertEquals(
            listOf("p-a0", "p-a1", "p-a2"),
            strs(
                util.getPayloadsForQuery(
                    BooleanQuery(
                        listOf(
                            BooleanClause(BoostQuery(TermQuery("body", "alpha"), 2f), Occur.Should),
                            BooleanClause(TermQuery("body", "gamma"), Occur.MustNot),
                        ),
                    ),
                ),
            ),
        )
        assertContentEquals(
            byteArrayOf(),
            ByteArray(0).takeIf { util.getPayloadsForQuery(MatchNoDocsQuery).isEmpty() } ?: byteArrayOf(1),
        )
    }
}
