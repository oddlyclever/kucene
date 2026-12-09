package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.MultiReader
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.DoubleDocValuesField as LuceneDoubleDocValuesField
import org.apache.lucene.document.DoublePoint as LuceneDoublePoint
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.IntPoint as LuceneIntPoint
import org.apache.lucene.document.LongPoint as LuceneLongPoint
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField as LuceneSortedDocValuesField
import org.apache.lucene.document.StoredField as LuceneStoredField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.DisjunctionMaxQuery as LuceneDisjunctionMaxQuery
import org.apache.lucene.search.FuzzyQuery as LuceneFuzzyQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.TopDocs as LuceneTopDocs
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneAdvancedQueryAndSortCompatibilityTest {
    private val docs: List<Document> = listOf(
        Document.of(
            StringField("id", "doc-0"),
            TextField("title", "roam search engine", stored = true),
            TextField("body", "roam around the index with fast foam lookup", stored = true),
            IntPointField("port", 80),
            LongPointField("ts", 100L),
            DoublePointField("temp", -0.0),
            NumericDocValuesField("rank", 20L),
            DoubleDocValuesField("metric", 1.5),
            SortedDocValuesField("tag", "beta"),
        ),
        Document.of(
            StringField("id", "doc-1"),
            TextField("title", "foam compression", stored = true),
            TextField("body", "foam foam roma room compression", stored = true),
            IntPointField("port", 443),
            LongPointField("ts", 250L),
            LongPointField("ts", 900L),
            DoublePointField("temp", +0.0),
            NumericDocValuesField("rank", 10L),
            DoubleDocValuesField("metric", -0.0),
        ),
        Document.of(
            StringField("id", "doc-2"),
            TextField("title", "roma transposition", stored = true),
            TextField("body", "roma handles transposition in one edit while reap needs two", stored = true),
            IntPointField("port", 8080),
            LongPointField("ts", 500L),
            DoublePointField("temp", 12.25),
            NumericDocValuesField("rank", 20L),
            DoubleDocValuesField("metric", +0.0),
            SortedDocValuesField("tag", "alpha"),
        ),
        Document.of(
            StringField("id", "doc-3"),
            TextField("title", "roam latency", stored = true),
            TextField("body", "roams and roaming terms test prefix and expansions", stored = true),
            IntPointField("port", 8443),
            LongPointField("ts", 750L),
            DoublePointField("temp", -3.5),
            DoubleDocValuesField("metric", 3.5),
            SortedDocValuesField("tag", "gamma"),
        ),
        Document.of(
            StringField("id", "doc-4"),
            TextField("title", "healthy node", stored = true),
            TextField("body", "completely unrelated terms without matches", stored = true),
            DoublePointField("temp", Double.NaN),
            NumericDocValuesField("rank", 30L),
            SortedDocValuesField("tag", "alpha"),
        ),
    )

    private fun toLuceneDoc(doc: Document): LuceneDocument = LuceneDocument().apply {
        for (f in doc.fields) {
            when (f) {
                is TextField -> add(LuceneTextField(f.name, f.value, if (f.stored) LuceneField.Store.YES else LuceneField.Store.NO))
                is StringField -> add(LuceneStringField(f.name, f.value, if (f.stored) LuceneField.Store.YES else LuceneField.Store.NO))
                is StoredField -> add(LuceneStoredField(f.name, f.value))
                is IntPointField -> add(LuceneIntPoint(f.name, f.pointValue))
                is LongPointField -> add(LuceneLongPoint(f.name, f.pointValue))
                is DoublePointField -> add(LuceneDoublePoint(f.name, f.pointValue))
                is LatLonPointField -> add(org.apache.lucene.document.LatLonPoint(f.name, f.latitude, f.longitude))
                is NumericDocValuesField -> add(LuceneNumericDocValuesField(f.name, f.numericValue))
                is DoubleDocValuesField -> add(LuceneDoubleDocValuesField(f.name, f.doubleValue))
                is FloatDocValuesField -> add(org.apache.lucene.document.FloatDocValuesField(f.name, f.floatValue))
                is SortedDocValuesField -> add(LuceneSortedDocValuesField(f.name, BytesRef(f.stringValue)))
                is SortedSetDocValuesField -> add(org.apache.lucene.document.SortedSetDocValuesField(f.name, BytesRef(f.stringValue)))
                is PackedPointField -> add(org.apache.lucene.document.BinaryPoint(f.name, *f.packedValue.toList().chunked(f.bytesPerDim).map { it.toByteArray() }.toTypedArray()))
                is SortedNumericDocValuesField -> add(org.apache.lucene.document.SortedNumericDocValuesField(f.name, f.numericValue))
                is BinaryDocValuesField -> add(org.apache.lucene.document.BinaryDocValuesField(f.name, BytesRef(f.binaryValue)))
                is LatLonDocValuesField,
                is XYDocValuesField,
                is KnnFloatVectorField,
                is KnnByteVectorField,
                -> Unit
            }
        }
    }

    private fun withIndexedPair(
        multiSegment: Boolean = false,
        block: (InMemoryIndex, IndexSearcher, LuceneIndexSearcher) -> Unit,
    ) {
        val kIndex = InMemoryIndex()
        docs.forEach { kIndex.addDocument(it) }

        val kReader = if (!multiSegment) {
            kIndex.asReader()
        } else {
            val partA = InMemoryIndex().apply { docs.subList(0, 2).forEach { addDocument(it) } }
            val partB = InMemoryIndex().apply { docs.subList(2, docs.size).forEach { addDocument(it) } }
            MultiReader(listOf(partA.asReader(), partB.asReader()))
        }

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(
                    dir,
                    IndexWriterConfig(analyzer).apply {
                        if (multiSegment) maxBufferedDocs = 2
                    },
                ).use { writer ->
                    docs.forEach { writer.addDocument(toLuceneDoc(it)) }
                    writer.commit()
                }
            }
            DirectoryReader.open(dir).use { lReader ->
                kReader.use { kr ->
                    block(kIndex, IndexSearcher(kr), LuceneIndexSearcher(lReader))
                }
            }
        }
    }

    private fun assertScoresMatch(
        kDocs: TopDocs,
        kFetcher: (Int) -> String,
        lDocs: LuceneTopDocs,
        lSearcher: LuceneIndexSearcher,
        label: String,
    ) {
        val kOrder = kDocs.scoreDocs.map { kFetcher(it.docId) }
        val sf = lSearcher.storedFields()
        val lOrder = lDocs.scoreDocs.map { sf.document(it.doc).get("id")!! }
        val kDetail = kDocs.scoreDocs.joinToString { "${kFetcher(it.docId)}=${it.score}" }
        val lDetail = lDocs.scoreDocs.joinToString { "${sf.document(it.doc).get("id")}=${it.score}" }
        assertEquals(lOrder, kOrder, "$label hit order mismatch (lucene=[$lDetail], kucene=[$kDetail])")
        for (i in kDocs.scoreDocs.indices) {
            val kScore = kDocs.scoreDocs[i].score
            val lScore = lDocs.scoreDocs[i].score.toDouble()
            assertTrue(
                abs(lScore - kScore) < 1e-5,
                "$label score mismatch at $i (${kOrder[i]}): expected=$lScore actual=$kScore",
            )
        }
    }

    @Test
    fun fuzzyQueriesMatchLucene106ScoresAndRankings() = withIndexedPair { kIndex, kSearcher, lSearcher ->
        val cases = listOf(
            "ed2_default" to (
                FuzzyQuery("body", "roam") to
                    LuceneFuzzyQuery(Term("body", "roam"))
                ),
            "ed0_exact" to (
                FuzzyQuery("body", "roam", maxEdits = 0) to
                    LuceneFuzzyQuery(Term("body", "roam"), 0)
                ),
            "ed1_trans_true" to (
                FuzzyQuery("body", "roam", maxEdits = 1, prefixLength = 0, maxExpansions = 50, transpositions = true) to
                    LuceneFuzzyQuery(Term("body", "roam"), 1, 0, 50, true)
                ),
            "ed1_trans_false" to (
                FuzzyQuery("body", "roam", maxEdits = 1, prefixLength = 0, maxExpansions = 50, transpositions = false) to
                    LuceneFuzzyQuery(Term("body", "roam"), 1, 0, 50, false)
                ),
            "ed2_prefix1" to (
                FuzzyQuery("body", "roam", maxEdits = 2, prefixLength = 1, maxExpansions = 50, transpositions = true) to
                    LuceneFuzzyQuery(Term("body", "roam"), 2, 1, 50, true)
                ),
            "ed2_prefix2" to (
                FuzzyQuery("body", "roam", maxEdits = 2, prefixLength = 2, maxExpansions = 50, transpositions = true) to
                    LuceneFuzzyQuery(Term("body", "roam"), 2, 2, 50, true)
                ),
            "ed2_maxExp2" to (
                FuzzyQuery("body", "roam", maxEdits = 2, prefixLength = 0, maxExpansions = 2, transpositions = true) to
                    LuceneFuzzyQuery(Term("body", "roam"), 2, 0, 2, true)
                ),
        )

        for ((name, pair) in cases) {
            val (kq, lq) = pair
            val lHits = lSearcher.search(lq, 10)
            assertScoresMatch(kIndex.search(kq, 10), { kIndex.document(it).get("id")!! }, lHits, lSearcher, "inMem/$name")
            assertScoresMatch(kSearcher.search(kq, 10), { kSearcher.storedDocument(it).get("id")!! }, lHits, lSearcher, "reader/$name")
        }
    }

    @Test
    fun disjunctionMaxQueriesMatchLucene106ScoresAndRankings() = withIndexedPair { kIndex, kSearcher, lSearcher ->
        for (tie in listOf(0.0f, 0.1f, 0.5f, 1.0f)) {
            val kq = DisjunctionMaxQuery(
                disjuncts = listOf(
                    TermQuery("title", "roam"),
                    TermQuery("body", "foam"),
                    TermQuery("body", "roma"),
                ),
                tieBreakerMultiplier = tie,
            )
            val lq = LuceneDisjunctionMaxQuery(
                listOf(
                    LuceneTermQuery(Term("title", "roam")),
                    LuceneTermQuery(Term("body", "foam")),
                    LuceneTermQuery(Term("body", "roma")),
                ),
                tie,
            )
            val lHits = lSearcher.search(lq, 10)
            assertScoresMatch(kIndex.search(kq, 10), { kIndex.document(it).get("id")!! }, lHits, lSearcher, "disMax/inMem/$tie")
            assertScoresMatch(kSearcher.search(kq, 10), { kSearcher.storedDocument(it).get("id")!! }, lHits, lSearcher, "disMax/reader/$tie")
        }
    }

    @Test
    fun pointRangeQueriesMatchLucene106HitSets() = withIndexedPair { kIndex, kSearcher, lSearcher ->
        val cases: List<Triple<String, Query, LuceneQuery>> = listOf(
            Triple("int_80_8080", LongRangeQuery.intRange("port", 80, 8080), LuceneIntPoint.newRangeQuery("port", 80, 8080)),
            Triple("int_exact_443", LongRangeQuery.newExactIntQuery("port", 443), LuceneIntPoint.newExactQuery("port", 443)),
            Triple("long_200_800", LongRangeQuery("ts", 200L, 800L), LuceneLongPoint.newRangeQuery("ts", 200L, 800L)),
            Triple("long_exact_900", LongRangeQuery.newExactQuery("ts", 900L), LuceneLongPoint.newExactQuery("ts", 900L)),
            Triple("double_neg0", DoubleRangeQuery("temp", -0.0, -0.0), LuceneDoublePoint.newExactQuery("temp", -0.0)),
            Triple("double_pos0", DoubleRangeQuery("temp", +0.0, +0.0), LuceneDoublePoint.newExactQuery("temp", +0.0)),
            Triple("double_band", DoubleRangeQuery("temp", -5.0, 12.25), LuceneDoublePoint.newRangeQuery("temp", -5.0, 12.25)),
        )

        val sf = lSearcher.storedFields()
        for ((name, kq, lq) in cases) {
            val lIds = lSearcher.search(lq, 10).scoreDocs.map { sf.document(it.doc).get("id")!! }.toSet()
            val kIdsMem = kIndex.search(kq, 10).scoreDocs.map { kIndex.document(it.docId).get("id")!! }.toSet()
            val kIdsReader = kSearcher.search(kq, 10).scoreDocs.map { kSearcher.storedDocument(it.docId).get("id")!! }.toSet()
            assertEquals(lIds, kIdsMem, "$name/inMem")
            assertEquals(lIds, kIdsReader, "$name/reader")
        }
    }

    @Test
    fun sortOrdersMatchLucene106SingleAndMultiSegment() {
        for (multi in listOf(false, true)) {
            withIndexedPair(multiSegment = multi) { kIndex, kSearcher, lSearcher ->
                val sortCases = listOf(
                    "relevance" to (Sort.RELEVANCE to LuceneSort.RELEVANCE),
                    "indexorder" to (Sort.INDEXORDER to LuceneSort.INDEXORDER),
                    "numeric_asc_missing15" to (
                        Sort.of(SortField.Numeric("rank", reverse = false, missingValue = 15L)) to
                            LuceneSort(LuceneSortField("rank", LuceneSortField.Type.LONG, false).apply { missingValue = 15L })
                        ),
                    "numeric_desc_docTie" to (
                        Sort.of(SortField.Numeric("rank", reverse = true, missingValue = 0L)) to
                            LuceneSort(LuceneSortField("rank", LuceneSortField.Type.LONG, true).apply { missingValue = 0L })
                        ),
                    "double_asc" to (
                        Sort.of(SortField.DoubleField("metric", reverse = false, missingValue = -1.0)) to
                            LuceneSort(LuceneSortField("metric", LuceneSortField.Type.DOUBLE, false).apply { missingValue = -1.0 })
                        ),
                    "double_desc" to (
                        Sort.of(SortField.DoubleField("metric", reverse = true, missingValue = 2.0)) to
                            LuceneSort(LuceneSortField("metric", LuceneSortField.Type.DOUBLE, true).apply { missingValue = 2.0 })
                        ),
                    "string_asc_missingFirst" to (
                        Sort.of(SortField.StringField("tag", reverse = false, missingLast = false)) to
                            LuceneSort(LuceneSortField("tag", LuceneSortField.Type.STRING, false).apply { missingValue = LuceneSortField.STRING_FIRST })
                        ),
                    "string_asc_missingLast" to (
                        Sort.of(SortField.StringField("tag", reverse = false, missingLast = true)) to
                            LuceneSort(LuceneSortField("tag", LuceneSortField.Type.STRING, false).apply { missingValue = LuceneSortField.STRING_LAST })
                        ),
                    "string_desc_missingFirstDefault" to (
                        Sort.of(SortField.StringField("tag", reverse = true, missingLast = false)) to
                            LuceneSort(LuceneSortField("tag", LuceneSortField.Type.STRING, true).apply { missingValue = LuceneSortField.STRING_FIRST })
                        ),
                    "string_desc_missingLast" to (
                        Sort.of(SortField.StringField("tag", reverse = true, missingLast = true)) to
                            LuceneSort(LuceneSortField("tag", LuceneSortField.Type.STRING, true).apply { missingValue = LuceneSortField.STRING_LAST })
                        ),
                    "compound_rankDesc_tagAsc" to (
                        Sort.of(
                            SortField.Numeric("rank", reverse = true, missingValue = 0L),
                            SortField.StringField("tag", reverse = false, missingLast = true),
                        ) to LuceneSort(
                            LuceneSortField("rank", LuceneSortField.Type.LONG, true).apply { missingValue = 0L },
                            LuceneSortField("tag", LuceneSortField.Type.STRING, false).apply { missingValue = LuceneSortField.STRING_LAST },
                        )
                        ),
                )

                val sf = lSearcher.storedFields()
                for ((name, pair) in sortCases) {
                    val (kSort, lSort) = pair
                    val lIds = lSearcher.search(LuceneMatchAllDocsQuery(), 10, lSort).scoreDocs.map { sf.document(it.doc).get("id")!! }
                    val kIdsReader = kSearcher.search(MatchAllDocsQuery, 10, kSort).scoreDocs.map { kSearcher.storedDocument(it.docId).get("id")!! }
                    assertEquals(lIds, kIdsReader, "multi=$multi/reader/$name")
                    if (!multi) {
                        val kIdsMem = kIndex.search(MatchAllDocsQuery, 10, kSort).scoreDocs.map { kIndex.document(it.docId).get("id")!! }
                        assertEquals(lIds, kIdsMem, "inMem/$name")
                    }
                }
            }
        }
    }
}
