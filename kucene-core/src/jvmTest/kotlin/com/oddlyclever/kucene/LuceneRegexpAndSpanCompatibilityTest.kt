package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.MultiReader
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.RegexpQuery as LuceneRegexpQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.automaton.RegExp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneRegexpAndSpanCompatibilityTest {
    private val corpus: List<Document> = listOf(
        Document.of(StringField("id", "d0"), TextField("body", "color colour col timeout", stored = true)),
        Document.of(StringField("id", "d1"), TextField("body", "socket timeout retry retry auth123", stored = true)),
        Document.of(StringField("id", "d2"), TextField("body", "authentication socket timeout", stored = true)),
        Document.of(StringField("id", "d3"), TextField("body", "httpxv2 fast lookup cache", stored = true)),
        Document.of(StringField("id", "d4"), TextField("body", "socket fast retry timeout", stored = true)),
    )

    private fun withBoth(
        multiSegment: Boolean = false,
        block: (InMemoryIndex, IndexSearcher, LuceneIndexSearcher) -> Unit,
    ) {
        val kIndex = InMemoryIndex()
        corpus.forEach { kIndex.addDocument(it) }
        val reader = if (!multiSegment) {
            kIndex.asReader()
        } else {
            val partA = InMemoryIndex().apply { corpus.subList(0, 2).forEach { addDocument(it) } }
            val partB = InMemoryIndex().apply { corpus.subList(2, corpus.size).forEach { addDocument(it) } }
            MultiReader(listOf(partA.asReader(), partB.asReader()))
        }

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                    for (doc in corpus) {
                        val lDoc = LuceneDocument()
                        for (f in doc.fields) {
                            when (f) {
                                is TextField -> lDoc.add(LuceneTextField(f.name, f.value, LuceneField.Store.YES))
                                is StringField -> lDoc.add(LuceneStringField(f.name, f.value, LuceneField.Store.YES))
                                else -> Unit
                            }
                        }
                        writer.addDocument(lDoc)
                    }
                    writer.commit()
                }
            }
            DirectoryReader.open(dir).use { lReader ->
                reader.use { kr ->
                    block(kIndex, IndexSearcher(kr), LuceneIndexSearcher(lReader))
                }
            }
        }
    }

    @Test
    fun regexpQueryMatchesLucene106HitSetsAndConstantScores() = withBoth { kIndex, kSearcher, lSearcher ->
        val patterns = listOf(
            "colou?r",
            "time",
            "auth[0-9]{2,4}",
            "auth.*",
            "http.v(1|2)",
            "sock.*",
            "(retry|cache)",
        )
        val sf = lSearcher.storedFields()
        for (pat in patterns) {
            val lHits = lSearcher.search(LuceneRegexpQuery(Term("body", pat), RegExp.ALL), 10)
            val lIds = lHits.scoreDocs.map { sf.document(it.doc).get("id")!! }.toSet()

            val kMemHits = kIndex.search(RegexpQuery("body", pat), 10)
            val kReaderHits = kSearcher.search(RegexpQuery("body", pat), 10)

            assertEquals(lIds, kMemHits.scoreDocs.map { kIndex.document(it.docId).get("id")!! }.toSet(), "inMem/$pat")
            assertEquals(lIds, kReaderHits.scoreDocs.map { kSearcher.storedDocument(it.docId).get("id")!! }.toSet(), "reader/$pat")
            for (hit in kMemHits.scoreDocs) assertEquals(1.0, hit.score.toDouble())
            for (hit in kReaderHits.scoreDocs) assertEquals(1.0, hit.score.toDouble())
        }
    }

    @Test
    fun spanTermAndExactSpanNearMatchLucene106Bm25Scores() {
        for (multi in listOf(false, true)) {
            withBoth(multiSegment = multi) { kIndex, kSearcher, lSearcher ->
                val sf = lSearcher.storedFields()

                // SpanTermQuery == Lucene TermQuery
                for (term in listOf("timeout", "retry", "socket")) {
                    val lHits = lSearcher.search(LuceneTermQuery(Term("body", term)), 10)
                    val lById = lHits.scoreDocs.associate { sf.document(it.doc).get("id")!! to it.score.toDouble() }
                    val kMem = kIndex.search(SpanTermQuery("body", term), 10)
                    val kRead = kSearcher.search(SpanTermQuery("body", term), 10)
                    assertEquals(lById.keys, kMem.scoreDocs.map { kIndex.document(it.docId).get("id")!! }.toSet())
                    assertEquals(lById.keys, kRead.scoreDocs.map { kSearcher.storedDocument(it.docId).get("id")!! }.toSet())
                    for (hit in kMem.scoreDocs) {
                        val id = kIndex.document(hit.docId).get("id")!!
                        assertTrue(abs(lById.getValue(id) - hit.score) < 1e-5, "mem/spanTerm/$term/$id")
                    }
                    for (hit in kRead.scoreDocs) {
                        val id = kSearcher.storedDocument(hit.docId).get("id")!!
                        assertTrue(abs(lById.getValue(id) - hit.score) < 1e-5, "read/spanTerm/$term/$id")
                    }
                }

                // Exact SpanNearQuery(inOrder=true, slop=0) == Lucene exact PhraseQuery
                val lPhrase = LucenePhraseQuery("body", "socket", "timeout")
                val kSpanNear = SpanNearQuery(
                    listOf(SpanTermQuery("body", "socket"), SpanTermQuery("body", "timeout")),
                    slop = 0,
                    inOrder = true,
                )
                val lHits = lSearcher.search(lPhrase, 10)
                val lById = lHits.scoreDocs.associate { sf.document(it.doc).get("id")!! to it.score.toDouble() }
                val kMem = kIndex.search(kSpanNear, 10)
                val kRead = kSearcher.search(kSpanNear, 10)
                assertEquals(lById.keys, kMem.scoreDocs.map { kIndex.document(it.docId).get("id")!! }.toSet())
                assertEquals(lById.keys, kRead.scoreDocs.map { kSearcher.storedDocument(it.docId).get("id")!! }.toSet())
                for (hit in kMem.scoreDocs) {
                    val id = kIndex.document(hit.docId).get("id")!!
                    assertTrue(abs(lById.getValue(id) - hit.score) < 1e-5, "mem/spanNear/$id")
                }
                for (hit in kRead.scoreDocs) {
                    val id = kSearcher.storedDocument(hit.docId).get("id")!!
                    assertTrue(abs(lById.getValue(id) - hit.score) < 1e-5, "read/spanNear/$id")
                }
            }
        }
    }
}
