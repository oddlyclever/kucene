package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.SpanFirstQuery
import com.oddlyclever.kucene.SpanMultiTermQueryWrapper
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanNotQuery
import com.oddlyclever.kucene.SpanPositionRangeQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.TermQuery
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField
import org.apache.lucene.document.DoublePoint
import org.apache.lucene.document.Field
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.DisjunctionMaxQuery as LuceneDisjunctionMaxQuery
import org.apache.lucene.search.FuzzyQuery as LuceneFuzzyQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.RegexpQuery as LuceneRegexpQuery
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.automaton.RegExp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneStoreBridgeAdvancedQueriesTest {
    private fun docIdOf(searcher: IndexSearcher, docId: Int): String =
        (searcher.storedDocument(docId).fields.first { it.name == "id" } as StoredField).value

    @Test
    fun bridgeMatchesLucene106AcrossFuzzyDisMaxRegexpSpanPointRangeAndSort() {
        val luceneDir = ByteBuffersDirectory()
        val count = 120
        val fuzzyVocab = listOf("roam", "foam", "room", "roma", "reap", "roams")
        val regexVocab = listOf("color", "colour", "col", "auth12", "auth123", "httpxv2", "httpqv1")
        val spanVocab = listOf("quick", "brown", "fox", "jumps", "lazy", "dog")
        val tags = listOf("alpha", "beta", "gamma", "delta")

        IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(25)).use { w ->
            for (i in 0 until count) {
                val id = "d-${i.toString().padStart(3, '0')}"
                val titleText = "${fuzzyVocab[i % fuzzyVocab.size]} ${tags[i % tags.size]}"
                val bodyParts = buildList {
                    add(fuzzyVocab[i % fuzzyVocab.size])
                    if (i % 2 == 0) add(fuzzyVocab[(i + 1) % fuzzyVocab.size])
                    add(regexVocab[i % regexVocab.size])
                    if (i % 3 == 0) add("quick brown fox")
                    if (i % 4 == 0) add("quick fox")
                    if (i % 5 == 0) add("fox brown dog")
                    add(spanVocab[(i + 2) % spanVocab.size])
                    add("filler")
                }
                val doc = Document().apply {
                    add(StringField("id", id, Field.Store.YES))
                    add(TextField("title", titleText, Field.Store.NO))
                    add(TextField("body", bodyParts.joinToString(" "), Field.Store.NO))
                    add(IntPoint("port", 80 + (i % 10) * 100))
                    add(LongPoint("ts", (i * 100L) - 2500L))
                    val tempVal = when {
                        i % 15 == 0 -> -0.0
                        i % 15 == 1 -> +0.0
                        i % 15 == 2 -> Double.NaN
                        else -> (i - 40) * 0.5
                    }
                    add(DoublePoint("temp", tempVal))
                    // Sparse doc values (intentionally omitted for selected docs)
                    if (i % 7 != 0) add(NumericDocValuesField("rank", ((i * 17) % 19).toLong()))
                    if (i % 9 != 0) {
                        val metric = when {
                            i % 18 == 1 -> -0.0
                            i % 18 == 2 -> +0.0
                            else -> ((i * 13) % 17) * 0.25 - 1.5
                        }
                        add(DoubleDocValuesField("metric", metric))
                    }
                    if (i % 6 != 0) add(SortedDocValuesField("tag", BytesRef(tags[(i * 3) % tags.size])))
                }
                w.addDocument(doc)
            }
            for (i in 0 until count step 11) {
                w.deleteDocuments(LuceneTerm("id", "d-${i.toString().padStart(3, '0')}"))
            }
            w.commit()
        }

        val kDir = luceneDir.toKucene()
        DirectoryReader.open(luceneDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)
            val lStored = lReader.storedFields()

            Lucene10IndexReader.open(kDir).use { kRaw ->
                assertTrue(kRaw.segments.size > 1, "expected multi-segment Lucene index")
                kRaw.asStoreReader().use { storeReader ->
                    val kSearcher = IndexSearcher(storeReader)
                    assertEquals(lReader.numDocs(), storeReader.numDocs)

                    fun assertRankedScores(name: String, kq: Query, lq: LuceneQuery, n: Int = 25) {
                        val expected = lSearcher.search(lq, n)
                        val got = kSearcher.search(kq, n)
                        assertEquals(expected.totalHits.value().toInt(), got.totalHits, "$name totalHits")
                        val eIds = expected.scoreDocs.map { lStored.document(it.doc).get("id")!! }
                        val gIds = got.scoreDocs.map { docIdOf(kSearcher, it.docId) }
                        assertEquals(eIds, gIds, "$name ranking")
                        for ((e, g) in expected.scoreDocs.zip(got.scoreDocs)) {
                            assertTrue(abs(e.score - g.score) < 1e-4, "$name score ${e.score} vs ${g.score}")
                        }
                    }

                    fun assertHitSet(name: String, kq: Query, lq: LuceneQuery) {
                        val expected = lSearcher.search(lq, count)
                        val got = kSearcher.search(kq, count)
                        assertEquals(expected.totalHits.value().toInt(), got.totalHits, "$name totalHits")
                        val eSet = expected.scoreDocs.map { lStored.document(it.doc).get("id")!! }.toSet()
                        val gSet = got.scoreDocs.map { docIdOf(kSearcher, it.docId) }.toSet()
                        assertEquals(eSet, gSet, "$name hitSet")
                    }

                    // 1. FuzzyQuery variants
                    assertRankedScores("fuzzy_ed2", FuzzyQuery("body", "roam"), LuceneFuzzyQuery(LuceneTerm("body", "roam")))
                    assertRankedScores("fuzzy_ed0", FuzzyQuery("body", "roam", maxEdits = 0), LuceneFuzzyQuery(LuceneTerm("body", "roam"), 0))
                    assertRankedScores(
                        "fuzzy_ed1_trans",
                        FuzzyQuery("body", "roam", maxEdits = 1, transpositions = true),
                        LuceneFuzzyQuery(LuceneTerm("body", "roam"), 1, 0, 50, true),
                    )
                    assertRankedScores(
                        "fuzzy_ed1_noTrans",
                        FuzzyQuery("body", "roam", maxEdits = 1, transpositions = false),
                        LuceneFuzzyQuery(LuceneTerm("body", "roam"), 1, 0, 50, false),
                    )
                    assertRankedScores(
                        "fuzzy_pref1",
                        FuzzyQuery("body", "roam", maxEdits = 2, prefixLength = 1),
                        LuceneFuzzyQuery(LuceneTerm("body", "roam"), 2, 1, 50, true),
                    )
                    assertRankedScores(
                        "fuzzy_cap3",
                        FuzzyQuery("body", "roam", maxEdits = 2, maxExpansions = 3),
                        LuceneFuzzyQuery(LuceneTerm("body", "roam"), 2, 0, 3, true),
                    )

                    // 2. DisjunctionMaxQuery
                    for (tie in listOf(0.0f, 0.2f, 1.0f)) {
                        assertRankedScores(
                            "disMax_$tie",
                            DisjunctionMaxQuery(
                                listOf(TermQuery("title", "roam"), TermQuery("body", "foam"), TermQuery("body", "roma")),
                                tieBreakerMultiplier = tie,
                            ),
                            LuceneDisjunctionMaxQuery(
                                listOf(
                                    LuceneTermQuery(LuceneTerm("title", "roam")),
                                    LuceneTermQuery(LuceneTerm("body", "foam")),
                                    LuceneTermQuery(LuceneTerm("body", "roma")),
                                ),
                                tie,
                            ),
                        )
                    }

                    // 3. RegexpQuery
                    for (pat in listOf("colou?r", "auth[0-9]{2,4}", "http.v(1|2)", "ro.*")) {
                        val lq = LuceneRegexpQuery(LuceneTerm("body", pat), RegExp.ALL)
                        assertHitSet("regexp_$pat", RegexpQuery("body", pat), lq)
                        for (hit in kSearcher.search(RegexpQuery("body", pat), count).scoreDocs) {
                            assertEquals(1.0, hit.score.toDouble())
                        }
                    }

                    // 4. SpanQuery BM25 equivalence & positional filtering
                    assertRankedScores(
                        "spanTerm_quick",
                        SpanTermQuery("body", "quick"),
                        LuceneTermQuery(LuceneTerm("body", "quick")),
                    )
                    assertRankedScores(
                        "spanNear_quickFox_exact",
                        SpanNearQuery(listOf(SpanTermQuery("body", "quick"), SpanTermQuery("body", "fox")), slop = 0, inOrder = true),
                        LucenePhraseQuery("body", "quick", "fox"),
                    )
                    val nearSlop1 = SpanNearQuery(listOf(SpanTermQuery("body", "quick"), SpanTermQuery("body", "fox")), slop = 1, inOrder = true)
                    assertTrue(kSearcher.search(nearSlop1, count).totalHits > 0)
                    val spanNotBrown = SpanNotQuery(nearSlop1, SpanTermQuery("body", "brown"))
                    val spanUnordered = SpanNearQuery(listOf(SpanTermQuery("body", "fox"), SpanTermQuery("body", "brown")), slop = 0, inOrder = false)
                    val spanFirst = SpanFirstQuery(SpanTermQuery("body", "quick"), end = 3)
                    val spanPosRange = SpanPositionRangeQuery(SpanTermQuery("body", "fox"), start = 1, end = 5)
                    val spanMulti = SpanNearQuery(
                        listOf(SpanMultiTermQueryWrapper(PrefixQuery("body", "qu")), SpanMultiTermQueryWrapper(RegexpQuery("body", "f.x"))),
                        slop = 0,
                        inOrder = true,
                    )
                    for (sq in listOf(spanNotBrown, spanUnordered, spanFirst, spanPosRange, spanMulti)) {
                        val hits = kSearcher.search(sq, count)
                        assertTrue(hits.totalHits > 0, "expected hits for $sq")
                        for (hit in hits.scoreDocs) {
                            assertTrue(docIdOf(kSearcher, hit.docId).startsWith("d-"))
                        }
                    }

                    // 5. PointRange queries (IntPoint, LongPoint, DoublePoint incl. -0.0/+0.0/NaN)
                    assertHitSet("intPoint_180_580", LongRangeQuery.intRange("port", 180, 580), IntPoint.newRangeQuery("port", 180, 580))
                    assertHitSet("intPoint_exact_380", LongRangeQuery.newExactIntQuery("port", 380), IntPoint.newExactQuery("port", 380))
                    assertEquals(0, kSearcher.search(LongRangeQuery.intRange("port", 500, 100), 10).totalHits)

                    assertHitSet("longPoint_-500_2500", LongRangeQuery("ts", -500L, 2500L), LongPoint.newRangeQuery("ts", -500L, 2500L))
                    assertHitSet("longPoint_exact_0", LongRangeQuery.newExactQuery("ts", 0L), LongPoint.newExactQuery("ts", 0L))

                    assertHitSet("double_neg0", DoubleRangeQuery("temp", -0.0, -0.0), DoublePoint.newExactQuery("temp", -0.0))
                    assertHitSet("double_pos0", DoubleRangeQuery("temp", +0.0, +0.0), DoublePoint.newExactQuery("temp", +0.0))
                    assertHitSet("double_-0_to_+0", DoubleRangeQuery("temp", -0.0, +0.0), DoublePoint.newRangeQuery("temp", -0.0, +0.0))
                    assertEquals(0, kSearcher.search(DoubleRangeQuery("temp", +0.0, -0.0), 10).totalHits)
                    assertEquals(0, kSearcher.search(DoubleRangeQuery("temp", Double.NaN, 10.0), 10).totalHits)
                    assertHitSet("double_-5_to_10", DoubleRangeQuery("temp", -5.0, 10.0), DoublePoint.newRangeQuery("temp", -5.0, 10.0))

                    // 6. Sort across multi-segment Lucene 10 reader with sparse doc values
                    val sortCases = listOf(
                        "relevance" to (Sort.RELEVANCE to LuceneSort.RELEVANCE),
                        "indexorder" to (Sort.INDEXORDER to LuceneSort.INDEXORDER),
                        "numeric_asc" to (
                            Sort.of(SortField.Numeric("rank", reverse = false, missingValue = 5L)) to
                                LuceneSort(LuceneSortField("rank", LuceneSortField.Type.LONG, false).apply { missingValue = 5L })
                            ),
                        "numeric_desc" to (
                            Sort.of(SortField.Numeric("rank", reverse = true, missingValue = -1L)) to
                                LuceneSort(LuceneSortField("rank", LuceneSortField.Type.LONG, true).apply { missingValue = -1L })
                            ),
                        "double_asc" to (
                            Sort.of(SortField.DoubleField("metric", reverse = false, missingValue = 0.5)) to
                                LuceneSort(LuceneSortField("metric", LuceneSortField.Type.DOUBLE, false).apply { missingValue = 0.5 })
                            ),
                        "double_desc" to (
                            Sort.of(SortField.DoubleField("metric", reverse = true, missingValue = -2.0)) to
                                LuceneSort(LuceneSortField("metric", LuceneSortField.Type.DOUBLE, true).apply { missingValue = -2.0 })
                            ),
                        "string_asc_first" to (
                            Sort.of(SortField.StringField("tag", reverse = false, missingLast = false)) to
                                LuceneSort(LuceneSortField("tag", LuceneSortField.Type.STRING, false).apply { missingValue = LuceneSortField.STRING_FIRST })
                            ),
                        "string_desc_last" to (
                            Sort.of(SortField.StringField("tag", reverse = true, missingLast = true)) to
                                LuceneSort(LuceneSortField("tag", LuceneSortField.Type.STRING, true).apply { missingValue = LuceneSortField.STRING_LAST })
                            ),
                        "compound" to (
                            Sort.of(
                                SortField.Numeric("rank", reverse = true, missingValue = 0L),
                                SortField.StringField("tag", reverse = false, missingLast = true),
                            ) to LuceneSort(
                                LuceneSortField("rank", LuceneSortField.Type.LONG, true).apply { missingValue = 0L },
                                LuceneSortField("tag", LuceneSortField.Type.STRING, false).apply { missingValue = LuceneSortField.STRING_LAST },
                            )
                            ),
                    )
                    for ((name, pair) in sortCases) {
                        val (kSort, lSort) = pair
                        val expectedIds = lSearcher.search(LuceneMatchAllDocsQuery(), count, lSort).scoreDocs.map { lStored.document(it.doc).get("id")!! }
                        val gotIds = kSearcher.search(MatchAllDocsQuery, count, kSort).scoreDocs.map { docIdOf(kSearcher, it.docId) }
                        assertEquals(expectedIds, gotIds, "sort/$name")
                    }
                }
            }
        }
    }
}
