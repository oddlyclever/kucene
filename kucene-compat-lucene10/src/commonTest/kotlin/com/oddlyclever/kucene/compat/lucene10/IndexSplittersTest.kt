package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.KnnFloatVectorQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.NumericPointUtils
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class IndexSplittersTest {

    private fun buildSampleIndex(dir: ByteArrayDirectory) {
        // Two segments so IndexSplitter can list/split/remove segments cleanly, plus 1 deleted doc.
        Lucene10IndexWriter(
            dir,
            Lucene10IndexWriterConfig(mergePolicy = TieredMergePolicy().setSegmentsPerTier(10.toDouble()).setMaxMergeAtOnce(10)),
        ).use { w ->
            fun add(id: String, num: Int, v: FloatArray) {
                w.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.Indexed.keyword("id", id),
                            IndexableField.Indexed("body", listOf(TokenOccurrence("item".encodeToByteArray(), 0))),
                            IndexableField.Stored("id", StoredValue.Text(id)),
                            IndexableField.DocValue.numeric("num", num.toLong()),
                            IndexableField.Point("pt", NumericPointUtils.encodeInt(num), 1, 4),
                            IndexableField.Vector("vec", v, VectorSimilarityFunction.Cosine),
                        ),
                    ),
                )
            }
            add("k01", 1, floatArrayOf(1f, 0f))
            add("k02", 2, floatArrayOf(0.9f, 0.1f))
            add("k03", 3, floatArrayOf(0.8f, 0.2f))
            w.commit() // segment _0

            add("k04", 4, floatArrayOf(0.2f, 0.8f))
            add("k_del", 99, floatArrayOf(0.5f, 0.5f))
            add("k05", 5, floatArrayOf(0.1f, 0.9f))
            add("k06", 6, floatArrayOf(0f, 1f))
            w.commit() // segment _1
            w.deleteDocuments(Term("id", "k_del"))
            w.commit() // write live docs for _1
        }
    }

    private fun storedIds(dir: ByteArrayDirectory): List<String> =
        Lucene10IndexReader.open(dir).use { r ->
            val s = IndexSearcher(r.asStoreReader())
            s.search(MatchAllDocsQuery, 100).scoreDocs.map { s.storedDocument(it.docId).get("id")!! }
        }

    @Test
    fun indexSplitterListsSplitsAndRemovesSegments() {
        val src = ByteArrayDirectory()
        buildSampleIndex(src)

        val splitter = IndexSplitter(src)
        val summaries = splitter.listSegments()
        assertEquals(2, summaries.size)
        assertTrue(summaries.all { it.sizeInBytes > 0L })

        val splitDir = ByteArrayDirectory()
        splitter.split(splitDir, summaries[1].name)
        assertEquals(listOf("k04", "k05", "k06"), storedIds(splitDir))

        assertFailsWith<IllegalArgumentException> {
            splitter.split(ByteArrayDirectory(), "_nonexistent")
        }

        splitter.remove(summaries[0].name)
        assertEquals(listOf("k04", "k05", "k06"), storedIds(src))
    }

    @Test
    fun multiPassIndexSplitterRoundRobinAndSequential() {
        val src = ByteArrayDirectory()
        buildSampleIndex(src)

        val rrOut = List(2) { ByteArrayDirectory() }
        MultiPassIndexSplitter.split(src, rrOut, sequential = false)
        val rr0 = storedIds(rrOut[0])
        val rr1 = storedIds(rrOut[1])
        assertEquals(6, rr0.size + rr1.size)
        assertEquals(setOf("k01", "k02", "k03", "k04", "k05", "k06"), (rr0 + rr1).toSet())
        // Round-robin on maxDoc=7 (doc 4 deleted) puts globals {0,2,6}->{k01,k03,k06} and {1,3,5}->{k02,k04,k05}
        assertEquals(listOf("k01", "k03", "k06"), rr0)
        assertEquals(listOf("k02", "k04", "k05"), rr1)

        val seqOut = List(2) { ByteArrayDirectory() }
        MultiPassIndexSplitter.split(src, seqOut, sequential = true)
        val s0 = storedIds(seqOut[0])
        val s1 = storedIds(seqOut[1])
        // maxDoc=7, partLen=3 -> globals [0..2] -> k01,k02,k03; [3..6] minus deleted 4 -> k04,k05,k06
        assertEquals(listOf("k01", "k02", "k03"), s0)
        assertEquals(listOf("k04", "k05", "k06"), s1)

        // Check KNN vectors survived splitting in seqOut[0]
        Lucene10IndexReader.open(seqOut[0]).use { r ->
            val searcher = IndexSearcher(r.asStoreReader())
            val knn = searcher.search(KnnFloatVectorQuery("vec", floatArrayOf(1f, 0f), 1), 1)
            assertEquals("k01", searcher.storedDocument(knn.scoreDocs[0].docId).get("id"))
        }

        assertFailsWith<IllegalArgumentException> {
            MultiPassIndexSplitter.split(src, listOf(ByteArrayDirectory()))
        }
    }

    @Test
    fun pkIndexSplitterByMidTermAndDocSet() {
        val src = ByteArrayDirectory()
        buildSampleIndex(src)

        val d1 = ByteArrayDirectory()
        val d2 = ByteArrayDirectory()
        PKIndexSplitter(src, d1, d2, Term("id", "k04")).split()
        assertEquals(listOf("k01", "k02", "k03"), storedIds(d1))
        assertEquals(listOf("k04", "k05", "k06"), storedIds(d2))

        val q1 = ByteArrayDirectory()
        val q2 = ByteArrayDirectory()
        val matchSet = Lucene10IndexReader.open(src).use { r ->
            val searcher = IndexSearcher(r.asStoreReader())
            searcher.search(TermQuery("id", "k02"), 10).scoreDocs.map { it.docId }.toSet()
        }
        PKIndexSplitter(src, q1, q2, matchSet).split()
        assertEquals(listOf("k02"), storedIds(q1))
        assertEquals(listOf("k01", "k03", "k04", "k05", "k06"), storedIds(q2))
    }
}
