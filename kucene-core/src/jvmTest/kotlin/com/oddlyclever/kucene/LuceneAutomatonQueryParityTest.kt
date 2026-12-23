package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.RegExp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.spans.SpanMultiTermQueryWrapper as LuceneSpanMultiTermQueryWrapper
import org.apache.lucene.queries.spans.SpanNearQuery as LuceneSpanNearQuery
import org.apache.lucene.queries.spans.SpanTermQuery as LuceneSpanTermQuery
import org.apache.lucene.search.AutomatonQuery as LuceneAutomatonQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MultiTermQuery as LuceneMultiTermQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.QueryVisitor as LuceneQueryVisitor
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.automaton.Automata as LuceneAutomata
import org.apache.lucene.util.automaton.RegExp as LuceneRegExp

class LuceneAutomatonQueryParityTest {

    private val corpus: List<Document> = listOf(
        Document.of(StringField("id", "d0"), TextField("body", "color colour col timeout", stored = true)),
        Document.of(StringField("id", "d1"), TextField("body", "socket timeout retry auth123", stored = true)),
        Document.of(StringField("id", "d2"), TextField("body", "authentication httpxv2 cache", stored = true)),
        Document.of(StringField("id", "d3"), TextField("body", "fast retry httpxv1 lookup", stored = true)),
        Document.of(StringField("id", "d4"), TextField("body", "socket fast retry timeout", stored = true)),
    )

    private fun withBoth(block: (InMemoryIndex, IndexSearcher, LuceneIndexSearcher) -> Unit) {
        val kIndex = InMemoryIndex()
        corpus.forEach { kIndex.addDocument(it) }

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
                kIndex.asReader().use { kr ->
                    block(kIndex, IndexSearcher(kr), LuceneIndexSearcher(lReader))
                }
            }
        }
    }

    @Test
    fun automatonQueryMatchesLucene106AcrossCompiledTypesAndRewrites() = withBoth { kIndex, kSearcher, lSearcher ->
        val sf = lSearcher.storedFields()

        val cases = listOf(
            "none" to (AutomatonQuery("body", Automata.makeEmpty()) to
                LuceneAutomatonQuery(Term("body", "none"), LuceneAutomata.makeEmpty())),
            "all" to (AutomatonQuery("body", Automata.makeAnyString()) to
                LuceneAutomatonQuery(Term("body", "all"), LuceneAutomata.makeAnyString())),
            "single" to (AutomatonQuery("body", Automata.makeString("timeout")) to
                LuceneAutomatonQuery(Term("body", "single"), LuceneAutomata.makeString("timeout"))),
            "regexp-color" to (AutomatonQuery("body", RegExp("colou?r").toAutomaton()) to
                LuceneAutomatonQuery(Term("body", "regexp-color"), LuceneRegExp("colou?r").toAutomaton())),
            "regexp-auth" to (AutomatonQuery.fromRegExp("body", "auth[0-9]{2,4}") to
                LuceneAutomatonQuery(Term("body", "regexp-auth"), LuceneRegExp("auth[0-9]{2,4}").toAutomaton())),
            "levenshtein" to (AutomatonQuery.fromLevenshtein("body", "timout", maxEdits = 1, prefixLength = 2) to
                LuceneAutomatonQuery(
                    Term("body", "levenshtein"),
                    org.apache.lucene.util.automaton.LevenshteinAutomata("mout", true).toAutomaton(1, "ti"),
                )),
        )

        for ((name, pair) in cases) {
            val (kq, lq) = pair
            val lHits = lSearcher.search(lq, 10)
            val lIds = lHits.scoreDocs.map { sf.document(it.doc).get("id")!! }.toSet()

            val kMem = kIndex.search(kq, 10)
            val kRead = kSearcher.search(kq, 10)
            assertEquals(lIds, kMem.scoreDocs.map { kIndex.document(it.docId).get("id")!! }.toSet(), "mem/$name")
            assertEquals(lIds, kRead.scoreDocs.map { kSearcher.storedDocument(it.docId).get("id")!! }.toSet(), "read/$name")
            assertTrue(kMem.scoreDocs.all { it.score.toDouble() == 1.0 })
            assertTrue(kRead.scoreDocs.all { it.score.toDouble() == 1.0 })

            // Scoring rewrite parity with SCORING_BOOLEAN_REWRITE
            val kScored = kSearcher.search(MultiTermScoringQuery(kq, MultiTermRewrite.ScoringBoolean), 10)
            val lScoredLq = LuceneAutomatonQuery(
                Term("body", name),
                lq.automaton,
                lq.isAutomatonBinary,
                LuceneMultiTermQuery.SCORING_BOOLEAN_REWRITE,
            )
            val lScored = lSearcher.search(lScoredLq, 10)
            val lById = lScored.scoreDocs.associate { sf.document(it.doc).get("id")!! to it.score.toDouble() }
            assertEquals(lById.keys, kScored.scoreDocs.map { kSearcher.storedDocument(it.docId).get("id")!! }.toSet(), "scored/$name")
            for (hit in kScored.scoreDocs) {
                val id = kSearcher.storedDocument(hit.docId).get("id")!!
                assertTrue(abs(lById.getValue(id) - hit.score) < 1e-5, "score/$name/$id")
            }

            // QueryVisitor parity: SINGLE invokes consumeTerms; ALL/NORMAL invoke visitLeaf
            val kTerms = HashSet<String>()
            var kVisitedLeaf = false
            kq.visit(
                object : QueryVisitor() {
                    override fun consumeTerms(query: Query, vararg terms: QueryTerm) {
                        terms.forEach { kTerms.add(it.text) }
                    }

                    override fun visitLeaf(query: Query) {
                        kVisitedLeaf = true
                    }
                },
            )
            val lTerms = HashSet<String>()
            var lVisitedLeaf = false
            lq.visit(
                object : LuceneQueryVisitor() {
                    override fun consumeTerms(query: LuceneQuery, vararg terms: Term) {
                        terms.forEach { lTerms.add(it.text()) }
                    }

                    override fun visitLeaf(query: LuceneQuery) {
                        lVisitedLeaf = true
                    }
                },
            )
            assertEquals(lTerms, kTerms, "visitorTerms/$name")
            assertEquals(lVisitedLeaf, kVisitedLeaf, "visitorLeaf/$name")
        }

        // SpanMultiTermQueryWrapper(AutomatonQuery) inside SpanNearQuery parity
        val kSpan = SpanNearQuery(
            clauses = listOf(
                SpanTermQuery("body", "socket"),
                SpanMultiTermQueryWrapper(AutomatonQuery.fromRegExp("body", "fast|timeout")),
            ),
            slop = 0,
            inOrder = true,
        )
        val lSpan = LuceneSpanNearQuery(
            arrayOf(
                LuceneSpanTermQuery(Term("body", "socket")),
                LuceneSpanMultiTermQueryWrapper(
                    LuceneAutomatonQuery(Term("body", "re"), LuceneRegExp("fast|timeout").toAutomaton()),
                ),
            ),
            0,
            true,
        )
        val lSpanHits = lSearcher.search(lSpan, 10)
        val lSpanById = lSpanHits.scoreDocs.associate { sf.document(it.doc).get("id")!! to it.score.toDouble() }
        val kSpanHits = kSearcher.search(kSpan, 10)
        assertEquals(lSpanById.keys, kSpanHits.scoreDocs.map { kSearcher.storedDocument(it.docId).get("id")!! }.toSet())
        for (hit in kSpanHits.scoreDocs) {
            val id = kSearcher.storedDocument(hit.docId).get("id")!!
            assertTrue(abs(lSpanById.getValue(id) - hit.score) < 1e-5, "span/$id")
        }
    }
}
