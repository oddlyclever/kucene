package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.MultiReader
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.IntPoint as LuceneIntPoint
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.ConstantScoreQuery as LuceneConstantScoreQuery
import org.apache.lucene.search.DisjunctionMaxQuery as LuceneDisjunctionMaxQuery
import org.apache.lucene.search.FuzzyQuery as LuceneFuzzyQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.MultiPhraseQuery as LuceneMultiPhraseQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.RegexpQuery as LuceneRegexpQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.WildcardQuery as LuceneWildcardQuery
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneMultiPhraseConstantScoreExplainCompatibilityTest {
    private val docs: List<Document> = listOf(
        Document.of(
            StringField("id", "doc-0"),
            TextField("body", "quick brown fox jumps over lazy dog", stored = true),
            IntPointField("port", 80),
        ),
        Document.of(
            StringField("id", "doc-1"),
            TextField("body", "fast red fox leaps past brown hound", stored = true),
            IntPointField("port", 443),
        ),
        Document.of(
            StringField("id", "doc-2"),
            TextField("body", "quick gray hound waits and quick black fox sleeps", stored = true),
            IntPointField("port", 8080),
        ),
        Document.of(
            StringField("id", "doc-3"),
            TextField("body", "swift silver wolf runs far from quick brown hound", stored = true),
            IntPointField("port", 9000),
        ),
        Document.of(
            StringField("id", "doc-4"),
            TextField("body", "alpha beta alpha gamma delta", stored = true),
            IntPointField("port", 9090),
        ),
        Document.of(
            StringField("id", "doc-5"),
            TextField("body", "fast brown fox and fast brown fox again", stored = true),
            IntPointField("port", 8443),
        ),
    )

    private fun toLuceneDoc(doc: Document): LuceneDocument = LuceneDocument().apply {
        for (f in doc.fields) {
            when (f) {
                is TextField -> add(LuceneTextField(f.name, f.value, LuceneField.Store.YES))
                is StringField -> add(LuceneStringField(f.name, f.value, LuceneField.Store.YES))
                is IntPointField -> add(LuceneIntPoint(f.name, f.pointValue))
                else -> Unit
            }
        }
    }

    private fun idOf(searcher: IndexSearcher, docId: Int): String =
        (searcher.storedDocument(docId).fields.first { it.name == "id" } as StoredField).value

    @Test
    fun multiPhraseConstantScoreAndExplainMatchLucene106AcrossMultipleSegments() {
        val seg0 = InMemoryIndex().apply { docs.subList(0, 3).forEach { addDocument(it) } }
        val seg1 = InMemoryIndex().apply { docs.subList(3, docs.size).forEach { addDocument(it) } }
        val multiReader = MultiReader(listOf(seg0.asReader(), seg1.asReader()))

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer).setMaxBufferedDocs(3)).use { w ->
                    docs.forEach { w.addDocument(toLuceneDoc(it)) }
                    w.commit()
                }
            }

            DirectoryReader.open(dir).use { lReader ->
                multiReader.use { kr ->
                    val kSearcher = IndexSearcher(kr)
                    val lSearcher = LuceneIndexSearcher(lReader)
                    val lStored = lSearcher.storedFields()

                    val cases: List<Triple<String, Query, LuceneQuery>> = listOf(
                        Triple(
                            "multiphrase_exact",
                            MultiPhraseQuery(
                                "body",
                                listOf(listOf("quick", "fast"), listOf("brown", "red"), listOf("fox")),
                            ),
                            LuceneMultiPhraseQuery.Builder()
                                .add(arrayOf(Term("body", "quick"), Term("body", "fast")))
                                .add(arrayOf(Term("body", "brown"), Term("body", "red")))
                                .add(Term("body", "fox"))
                                .build(),
                        ),
                        Triple(
                            "multiphrase_slop2",
                            MultiPhraseQuery(
                                "body",
                                listOf(listOf("fox", "hound"), listOf("brown", "gray")),
                                slop = 2,
                            ),
                            LuceneMultiPhraseQuery.Builder()
                                .setSlop(2)
                                .add(arrayOf(Term("body", "fox"), Term("body", "hound")))
                                .add(arrayOf(Term("body", "brown"), Term("body", "gray")))
                                .build(),
                        ),
                        Triple(
                            "multiphrase_gap",
                            MultiPhraseQuery(
                                "body",
                                listOf(listOf("quick", "fast"), listOf("fox", "hound")),
                                positions = listOf(0, 2),
                            ),
                            LuceneMultiPhraseQuery.Builder()
                                .add(arrayOf(Term("body", "quick"), Term("body", "fast")), 0)
                                .add(arrayOf(Term("body", "fox"), Term("body", "hound")), 2)
                                .build(),
                        ),
                        Triple(
                            "multiphrase_with_absent_term_in_slot",
                            MultiPhraseQuery(
                                "body",
                                listOf(listOf("missingterm", "quick", "fast"), listOf("brown", "nonexistent")),
                            ),
                            LuceneMultiPhraseQuery.Builder()
                                .add(arrayOf(Term("body", "missingterm"), Term("body", "quick"), Term("body", "fast")))
                                .add(arrayOf(Term("body", "brown"), Term("body", "nonexistent")))
                                .build(),
                        ),
                        Triple(
                            "multiphrase_single_slot",
                            MultiPhraseQuery("body", listOf(listOf("jumps", "leaps", "sleeps"))),
                            LuceneMultiPhraseQuery.Builder()
                                .add(arrayOf(Term("body", "jumps"), Term("body", "leaps"), Term("body", "sleeps")))
                                .build(),
                        ),
                        Triple(
                            "multiphrase_repeated_slot",
                            MultiPhraseQuery(
                                "body",
                                listOf(listOf("alpha", "beta"), listOf("alpha", "beta")),
                                slop = 1,
                            ),
                            LuceneMultiPhraseQuery.Builder()
                                .setSlop(1)
                                .add(arrayOf(Term("body", "alpha"), Term("body", "beta")))
                                .add(arrayOf(Term("body", "alpha"), Term("body", "beta")))
                                .build(),
                        ),
                        Triple(
                            "constant_score_boolean",
                            ConstantScoreQuery(
                                BooleanQuery.of(
                                    BooleanClause(TermQuery("body", "fox"), Occur.Must),
                                    BooleanClause(TermQuery("body", "brown"), Occur.Should),
                                ),
                            ),
                            LuceneConstantScoreQuery(
                                LuceneBooleanQuery.Builder()
                                    .add(LuceneTermQuery(Term("body", "fox")), LuceneBooleanClause.Occur.MUST)
                                    .add(LuceneTermQuery(Term("body", "brown")), LuceneBooleanClause.Occur.SHOULD)
                                    .build(),
                            ),
                        ),
                        Triple(
                            "boosted_constant_score",
                            BoostQuery(ConstantScoreQuery(TermQuery("body", "brown")), 3.25f),
                            LuceneBoostQuery(LuceneConstantScoreQuery(LuceneTermQuery(Term("body", "brown"))), 3.25f),
                        ),
                        Triple(
                            "term_fox",
                            TermQuery("body", "fox"),
                            LuceneTermQuery(Term("body", "fox")),
                        ),
                        Triple(
                            "phrase_brown_fox",
                            PhraseQuery("body", listOf("brown", "fox")),
                            LucenePhraseQuery("body", "brown", "fox"),
                        ),
                        Triple(
                            "fuzzy_quikc",
                            FuzzyQuery("body", "quikc", maxEdits = 2),
                            LuceneFuzzyQuery(Term("body", "quikc"), 2),
                        ),
                        Triple(
                            "dismax",
                            DisjunctionMaxQuery(
                                listOf(TermQuery("body", "fox"), TermQuery("body", "hound")),
                                tieBreakerMultiplier = 0.25f,
                            ),
                            LuceneDisjunctionMaxQuery(
                                listOf(
                                    LuceneTermQuery(Term("body", "fox")),
                                    LuceneTermQuery(Term("body", "hound")),
                                ),
                                0.25f,
                            ),
                        ),
                        Triple(
                            "boolean_mixed",
                            BooleanQuery.of(
                                BooleanClause(TermQuery("body", "brown"), Occur.Must),
                                BooleanClause(LongRangeQuery.intRange("port", 80, 9000), Occur.Filter),
                                BooleanClause(TermQuery("body", "fast"), Occur.Should),
                                BooleanClause(TermQuery("body", "wolf"), Occur.MustNot),
                            ),
                            LuceneBooleanQuery.Builder()
                                .add(LuceneTermQuery(Term("body", "brown")), LuceneBooleanClause.Occur.MUST)
                                .add(LuceneIntPoint.newRangeQuery("port", 80, 9000), LuceneBooleanClause.Occur.FILTER)
                                .add(LuceneTermQuery(Term("body", "fast")), LuceneBooleanClause.Occur.SHOULD)
                                .add(LuceneTermQuery(Term("body", "wolf")), LuceneBooleanClause.Occur.MUST_NOT)
                                .build(),
                        ),
                        Triple(
                            "match_all_and_multiterm",
                            BooleanQuery.of(
                                BooleanClause(MatchAllDocsQuery, Occur.Filter),
                                BooleanClause(PrefixQuery("body", "qui"), Occur.Should),
                                BooleanClause(WildcardQuery("body", "h*d"), Occur.Should),
                                BooleanClause(RegexpQuery("body", "sl.*"), Occur.Should),
                            ),
                            LuceneBooleanQuery.Builder()
                                .add(LuceneMatchAllDocsQuery.INSTANCE, LuceneBooleanClause.Occur.FILTER)
                                .add(LucenePrefixQuery(Term("body", "qui")), LuceneBooleanClause.Occur.SHOULD)
                                .add(LuceneWildcardQuery(Term("body", "h*d")), LuceneBooleanClause.Occur.SHOULD)
                                .add(LuceneRegexpQuery(Term("body", "sl.*")), LuceneBooleanClause.Occur.SHOULD)
                                .build(),
                        ),
                    )

                    // Map Lucene docId -> id string (segment order matches insertion order)
                    val lDocById = (0 until lReader.maxDoc()).associateBy { lStored.document(it).get("id")!! }

                    for ((label, kq, lq) in cases) {
                        val kDocs = kSearcher.search(kq, docs.size)
                        val lDocs = lSearcher.search(lq, docs.size)
                        val kIds = kDocs.scoreDocs.map { idOf(kSearcher, it.docId) }
                        val lIds = lDocs.scoreDocs.map { lStored.document(it.doc).get("id")!! }
                        assertEquals(lIds.toSet(), kIds.toSet(), "$label hit set mismatch")
                        if (!label.startsWith("multiphrase_slop") && !label.startsWith("fuzzy")) {
                            assertEquals(lIds, kIds, "$label hit order mismatch")
                        }

                        // Map id -> search score
                        val kScoreById = kDocs.scoreDocs.associate { idOf(kSearcher, it.docId) to it.score }

                        // Verify explain() for every document in the corpus against BOTH Kucene search() and Lucene explain()
                        for (kDocId in docs.indices) {
                            val id = idOf(kSearcher, kDocId)
                            val lDocId = lDocById.getValue(id)
                            val kExpl = kSearcher.explain(kq, kDocId)
                            val lExpl = lSearcher.explain(lq, lDocId)
                            assertEquals(lExpl.isMatch, kExpl.isMatch, "$label explain isMatch mismatch for $id")
                            if (kExpl.isMatch) {
                                val expectedSearchScore = kScoreById.getValue(id)
                                assertTrue(
                                    abs(expectedSearchScore - kExpl.value) < 1e-12,
                                    "$label kSearcher.explain=$kExpl vs search=$expectedSearchScore for $id",
                                )
                                assertTrue(
                                    abs(lExpl.value.toDouble() - kExpl.value) < 1e-4,
                                    "$label explain score mismatch for $id: expected=${lExpl.value} actual=${kExpl.value}",
                                )
                            } else {
                                assertEquals(0.0, kExpl.value, "$label noMatch explain value should be 0.0 for $id")
                            }
                        }
                    }
                }
            }
        }
    }
}
