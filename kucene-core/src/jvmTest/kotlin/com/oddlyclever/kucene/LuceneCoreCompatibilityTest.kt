package com.oddlyclever.kucene

import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.LowerCaseFilter
import org.apache.lucene.analysis.StopFilter
import org.apache.lucene.analysis.standard.StandardTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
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
import org.apache.lucene.util.BytesRef
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.TermRangeQuery as LuceneTermRangeQuery
import org.apache.lucene.search.WildcardQuery as LuceneWildcardQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneCoreCompatibilityTest {

    private val corpus: List<Document> = listOf(
        Document.of(
            StringField("id", "doc-1"),
            StringField("level", "ERROR"),
            TextField("body", "socket timeout on retry during handshake", stored = true),
            StoredField("meta", "node-a"),
        ),
        Document.of(
            StringField("id", "doc-2"),
            StringField("level", "ERROR"),
            TextField("body", "timeout timeout socket timeout after reconnect", stored = true),
            StoredField("meta", "node-b"),
        ),
        Document.of(
            StringField("id", "doc-3"),
            StringField("level", "WARN"),
            TextField("body", "socket read timeout during handshake", stored = true),
            StoredField("meta", "node-c"),
        ),
        Document.of(
            StringField("id", "doc-4"),
            StringField("level", "ERROR"),
            TextField("body", "authentication token expired after reconnect", stored = true),
            StoredField("meta", "node-d"),
        ),
        Document.of(
            StringField("id", "doc-5"),
            StringField("level", "INFO"),
            TextField("body", "healthy response from cache healthcheck", stored = true),
            StoredField("meta", "node-e"),
        ),
    )

    @Test
    fun standardAnalyzerMatchesLuceneTokensAndOffsets() {
        val samples = listOf(
            "Socket timeout on retry!",
            "HTTP 504: gateway timeout, retrying 3 times.",
            "MixedCase123 alpha-beta/gamma",
            "",
        )
        LuceneStandardAnalyzer().use { luceneAnalyzer ->
            for (text in samples) {
                val kuceneTokens = StandardAnalyzer.tokenize("body", text)
                val luceneTokens = tokenizeWithLucene(luceneAnalyzer, "body", text)
                assertEquals(luceneTokens, kuceneTokens, "Mismatch for input: <$text>")
            }
        }
    }

    @Test
    fun termQueryAndBm25RankingMatchLucene() {
        withBothIndexes { kucene, luceneSearcher ->
            val kHits = kucene.search(TermQuery("body", "timeout"), topN = 10)
            val lHits = luceneSearcher.search(LuceneTermQuery(Term("body", "timeout")), 10)

            assertEquals(lHits.totalHits.value(), kHits.totalHits.toLong())
            assertEquals(
                luceneIds(luceneSearcher, lHits),
                kuceneIds(kucene, kHits),
            )
            assertScoresMatchLucene(kucene, kHits, luceneSearcher, lHits, "TermQuery(body:timeout)")
        }
    }

    @Test
    fun bm25ScoresMatchLuceneAcrossSparseFieldsPhrasePrefixAndBoolean() {
        val sparseCorpus = corpus + listOf(
            Document.of(
                StringField("id", "doc-6"),
                StringField("level", "ERROR"),
                TextField("body", "disk full error"),
                TextField("notes", "primary node alert alert"),
            ),
            Document.of(
                StringField("id", "doc-7"),
                StringField("level", "WARN"),
                TextField("body", "disk latency warning"),
                TextField("notes", "backup node alert"),
            ),
        )

        val kucene = InMemoryIndex()
        sparseCorpus.forEach { kucene.addDocument(it) }

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                    for (doc in sparseCorpus) {
                        writer.addDocument(toLuceneDocument(doc))
                    }
                    writer.commit()
                }
                DirectoryReader.open(dir).use { reader ->
                    val searcher = IndexSearcher(reader)

                    // 1. Sparse field (only 2 of 7 docs have "notes")
                    val kSparse = kucene.search(TermQuery("notes", "alert"), topN = 10)
                    val lSparse = searcher.search(LuceneTermQuery(Term("notes", "alert")), 10)
                    assertScoresMatchLucene(kucene, kSparse, searcher, lSparse, "Sparse TermQuery(notes:alert)")

                    // 2. Exact PhraseQuery
                    val kPhrase = kucene.search(PhraseQuery("body", listOf("socket", "timeout"), slop = 0), topN = 10)
                    val lPhrase = searcher.search(
                        LucenePhraseQuery.Builder()
                            .add(Term("body", "socket"))
                            .add(Term("body", "timeout"))
                            .build(),
                        10,
                    )
                    assertScoresMatchLucene(kucene, kPhrase, searcher, lPhrase, "PhraseQuery(socket timeout)")

                    // 3. PrefixQuery (constant score 1.0)
                    val kPrefix = kucene.search(PrefixQuery("body", "auth"), topN = 10)
                    val lPrefix = searcher.search(LucenePrefixQuery(Term("body", "auth")), 10)
                    assertScoresMatchLucene(kucene, kPrefix, searcher, lPrefix, "PrefixQuery(body:auth*)")

                    // 4. BooleanQuery (Must + Should + MustNot)
                    val kBool = kucene.search(
                        BooleanQuery.of(
                            BooleanClause(TermQuery("level", "ERROR"), Occur.Must),
                            BooleanClause(TermQuery("body", "reconnect"), Occur.Should),
                            BooleanClause(TermQuery("body", "authentication"), Occur.MustNot),
                        ),
                        topN = 10,
                    )
                    val lBool = searcher.search(
                        LuceneBooleanQuery.Builder()
                            .add(LuceneTermQuery(Term("level", "ERROR")), LuceneBooleanClause.Occur.MUST)
                            .add(LuceneTermQuery(Term("body", "reconnect")), LuceneBooleanClause.Occur.SHOULD)
                            .add(LuceneTermQuery(Term("body", "authentication")), LuceneBooleanClause.Occur.MUST_NOT)
                            .build(),
                        10,
                    )
                    assertScoresMatchLucene(kucene, kBool, searcher, lBool, "BooleanQuery")

                    // 5. Out-of-order sloppy PhraseQuery ("timeout socket"~1 vs ~2)
                    val kRev1 = kucene.search(PhraseQuery("body", listOf("timeout", "socket"), slop = 1), topN = 10)
                    val lRev1 = searcher.search(
                        LucenePhraseQuery.Builder()
                            .setSlop(1)
                            .add(Term("body", "timeout"))
                            .add(Term("body", "socket"))
                            .build(),
                        10,
                    )
                    assertEquals(lRev1.totalHits.value(), kRev1.totalHits.toLong())

                    val kRev2 = kucene.search(PhraseQuery("body", listOf("timeout", "socket"), slop = 2), topN = 10)
                    val lRev2 = searcher.search(
                        LucenePhraseQuery.Builder()
                            .setSlop(2)
                            .add(Term("body", "timeout"))
                            .add(Term("body", "socket"))
                            .build(),
                        10,
                    )
                    assertScoresMatchLucene(kucene, kRev2, searcher, lRev2, "SloppyReversedPhrase(~2)")

                    // 6. MatchAllDocsQuery
                    val kAll = kucene.search(MatchAllDocsQuery, topN = 10)
                    val lAll = searcher.search(LuceneMatchAllDocsQuery(), 10)
                    assertScoresMatchLucene(kucene, kAll, searcher, lAll, "MatchAllDocsQuery")

                    // 7. WildcardQuery
                    val kWild = kucene.search(WildcardQuery("body", "t?m*t"), topN = 10)
                    val lWild = searcher.search(LuceneWildcardQuery(Term("body", "t?m*t")), 10)
                    assertScoresMatchLucene(kucene, kWild, searcher, lWild, "WildcardQuery(t?m*t)")

                    // 8. TermRangeQuery
                    val kRange = kucene.search(TermRangeQuery("body", "auth", "handshake", includeLower = true, includeUpper = false), topN = 10)
                    val lRange = searcher.search(LuceneTermRangeQuery.newStringRange("body", "auth", "handshake", true, false), 10)
                    assertScoresMatchLucene(kucene, kRange, searcher, lRange, "TermRangeQuery([auth TO handshake})")

                    // 9. BoostQuery
                    val kBoost = kucene.search(BoostQuery(TermQuery("body", "timeout"), 2.5f), topN = 10)
                    val lBoost = searcher.search(LuceneBoostQuery(LuceneTermQuery(Term("body", "timeout")), 2.5f), 10)
                    assertScoresMatchLucene(kucene, kBoost, searcher, lBoost, "BoostQuery(timeout^2.5)")

                    // 10. Occur.Filter (both Filter-only and Must+Filter)
                    val kFilterOnly = kucene.search(BooleanQuery.of(BooleanClause(TermQuery("level", "ERROR"), Occur.Filter)), topN = 10)
                    val lFilterOnly = searcher.search(
                        LuceneBooleanQuery.Builder().add(LuceneTermQuery(Term("level", "ERROR")), LuceneBooleanClause.Occur.FILTER).build(),
                        10,
                    )
                    assertScoresMatchLucene(kucene, kFilterOnly, searcher, lFilterOnly, "FilterOnly")

                    val kFiltered = kucene.search(
                        BooleanQuery.of(
                            BooleanClause(TermQuery("body", "timeout"), Occur.Must),
                            BooleanClause(TermQuery("level", "ERROR"), Occur.Filter),
                        ),
                        topN = 10,
                    )
                    val lFiltered = searcher.search(
                        LuceneBooleanQuery.Builder()
                            .add(LuceneTermQuery(Term("body", "timeout")), LuceneBooleanClause.Occur.MUST)
                            .add(LuceneTermQuery(Term("level", "ERROR")), LuceneBooleanClause.Occur.FILTER)
                            .build(),
                        10,
                    )
                    assertScoresMatchLucene(kucene, kFiltered, searcher, lFiltered, "Must+Filter")
                }
            }
        }
    }

    @Test
    fun phraseQueryExactAndSlopMatchLucene() {
        withBothIndexes { kucene, luceneSearcher ->
            for (slop in listOf(0, 1, 2)) {
                val kHits = kucene.search(PhraseQuery("body", listOf("socket", "timeout"), slop = slop), topN = 10)
                val lQuery = LucenePhraseQuery.Builder()
                    .setSlop(slop)
                    .add(Term("body", "socket"))
                    .add(Term("body", "timeout"))
                    .build()
                val lHits = luceneSearcher.search(lQuery, 10)

                assertEquals(lHits.totalHits.value(), kHits.totalHits.toLong(), "Total hits mismatch for slop=$slop")
                assertEquals(
                    luceneIds(luceneSearcher, lHits).toSet(),
                    kuceneIds(kucene, kHits).toSet(),
                    "Matched doc set mismatch for slop=$slop",
                )
            }
        }
    }

    @Test
    fun prefixQueryMatchesLucene() {
        withBothIndexes { kucene, luceneSearcher ->
            val kHits = kucene.search(PrefixQuery("body", "auth"), topN = 10)
            val lHits = luceneSearcher.search(LucenePrefixQuery(Term("body", "auth")), 10)

            assertEquals(lHits.totalHits.value(), kHits.totalHits.toLong())
            assertEquals(luceneIds(luceneSearcher, lHits).toSet(), kuceneIds(kucene, kHits).toSet())
        }
    }

    @Test
    fun booleanQueryMustShouldMustNotMatchesLucene() {
        withBothIndexes { kucene, luceneSearcher ->
            val kQuery = BooleanQuery.of(
                BooleanClause(TermQuery("level", "ERROR"), Occur.Must),
                BooleanClause(TermQuery("body", "reconnect"), Occur.Should),
                BooleanClause(TermQuery("body", "authentication"), Occur.MustNot),
            )
            val lQuery = LuceneBooleanQuery.Builder()
                .add(LuceneTermQuery(Term("level", "ERROR")), LuceneBooleanClause.Occur.MUST)
                .add(LuceneTermQuery(Term("body", "reconnect")), LuceneBooleanClause.Occur.SHOULD)
                .add(LuceneTermQuery(Term("body", "authentication")), LuceneBooleanClause.Occur.MUST_NOT)
                .build()

            val kHits = kucene.search(kQuery, topN = 10)
            val lHits = luceneSearcher.search(lQuery, 10)

            assertEquals(lHits.totalHits.value(), kHits.totalHits.toLong())
            assertEquals(luceneIds(luceneSearcher, lHits).toSet(), kuceneIds(kucene, kHits).toSet())
        }
    }

    @Test
    fun stringFieldExactMatchAndStoredFieldRetrievalMatchLucene() {
        withBothIndexes { kucene, luceneSearcher ->
            val kHits = kucene.search(TermQuery("level", "ERROR"), topN = 10)
            val lHits = luceneSearcher.search(LuceneTermQuery(Term("level", "ERROR")), 10)

            assertEquals(lHits.totalHits.value(), kHits.totalHits.toLong())

            val kStoredById = kHits.scoreDocs.associate { hit ->
                val doc = kucene.document(hit.docId)
                doc.get("id")!! to Pair(doc.get("body"), doc.get("meta"))
            }
            val storedFields = luceneSearcher.storedFields()
            val lStoredById = lHits.scoreDocs.associate { hit ->
                val doc = storedFields.document(hit.doc)
                doc.get("id")!! to Pair(doc.get("body"), doc.get("meta"))
            }
            assertEquals(lStoredById, kStoredById)
        }
    }

    @Test
    fun multiValuedTextFieldPositionsMatchLuceneWithStopFilterAndGap() {
        val kStopAnalyzer = Analyzer { fieldName, text ->
            StandardAnalyzer.tokenize(fieldName, text).filter { it.term != "the" }
        }
        val docs = listOf(
            Triple("both-stopped", "the cat", "the dog"),
            Triple("second-direct", "the cat", "dog"),
        )

        for (gap in listOf(0, 100)) {
            val kucene = InMemoryIndex(analyzer = kStopAnalyzer, positionIncrementGap = gap)
            for ((id, v1, v2) in docs) {
                kucene.addDocument(
                    Document.of(
                        StringField("id", id),
                        TextField("body", v1),
                        TextField("body", v2),
                    ),
                )
            }

            val stopWords = CharArraySet(listOf("the"), true)
            val lAnalyzer = object : org.apache.lucene.analysis.Analyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val tok = StandardTokenizer()
                    val lower = LowerCaseFilter(tok)
                    val stop = StopFilter(lower, stopWords)
                    return TokenStreamComponents(tok, stop)
                }

                override fun getPositionIncrementGap(fieldName: String): Int = gap
            }

            ByteBuffersDirectory().use { dir ->
                lAnalyzer.use { analyzer ->
                    IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                        for ((id, v1, v2) in docs) {
                            val lDoc = LuceneDocument()
                            lDoc.add(LuceneStringField("id", id, LuceneField.Store.YES))
                            lDoc.add(LuceneTextField("body", v1, LuceneField.Store.NO))
                            lDoc.add(LuceneTextField("body", v2, LuceneField.Store.NO))
                            writer.addDocument(lDoc)
                        }
                        writer.commit()
                    }
                    DirectoryReader.open(dir).use { reader ->
                        val searcher = IndexSearcher(reader)
                        for (slop in listOf(0, 1)) {
                            val kHits = kucene.search(PhraseQuery("body", listOf("cat", "dog"), slop = slop))
                            val lQuery = LucenePhraseQuery.Builder()
                                .setSlop(slop)
                                .add(Term("body", "cat"))
                                .add(Term("body", "dog"))
                                .build()
                            val lHits = searcher.search(lQuery, 10)
                            assertEquals(
                                luceneIds(searcher, lHits).toSet(),
                                kuceneIds(kucene, kHits).toSet(),
                                "Multi-valued mismatch for gap=$gap slop=$slop",
                            )
                        }
                    }
                }
            }
        }
    }

    private fun tokenizeWithLucene(
        analyzer: org.apache.lucene.analysis.Analyzer,
        field: String,
        text: String,
    ): List<Token> {
        val tokens = mutableListOf<Token>()
        analyzer.tokenStream(field, text).use { ts ->
            val termAttr = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
            val offsetAttr = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var position = -1
            while (ts.incrementToken()) {
                position += posIncAttr.positionIncrement
                tokens.add(
                    Token(
                        term = termAttr.toString(),
                        position = position,
                        startOffset = offsetAttr.startOffset(),
                        endOffset = offsetAttr.endOffset(),
                    ),
                )
            }
            ts.end()
        }
        return tokens
    }

    private inline fun withBothIndexes(block: (InMemoryIndex, IndexSearcher) -> Unit) {
        val kucene = InMemoryIndex()
        for (doc in corpus) {
            kucene.addDocument(doc)
        }

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                    for (doc in corpus) {
                        writer.addDocument(toLuceneDocument(doc))
                    }
                    writer.commit()
                }
                DirectoryReader.open(dir).use { reader ->
                    val searcher = IndexSearcher(reader)
                    block(kucene, searcher)
                }
            }
        }
    }

    private fun toLuceneDocument(doc: Document): LuceneDocument = LuceneDocument().apply {
        for (field in doc.fields) {
            when (field) {
                is TextField -> add(
                    LuceneTextField(
                        field.name,
                        field.value,
                        if (field.stored) LuceneField.Store.YES else LuceneField.Store.NO,
                    ),
                )
                is StringField -> add(
                    LuceneStringField(
                        field.name,
                        field.value,
                        if (field.stored) LuceneField.Store.YES else LuceneField.Store.NO,
                    ),
                )
                is StoredField -> add(LuceneStoredField(field.name, field.value))
                is IntPointField -> add(LuceneIntPoint(field.name, field.pointValue))
                is LongPointField -> add(LuceneLongPoint(field.name, field.pointValue))
                is DoublePointField -> add(LuceneDoublePoint(field.name, field.pointValue))
                is LatLonPointField -> add(org.apache.lucene.document.LatLonPoint(field.name, field.latitude, field.longitude))
                is NumericDocValuesField -> add(LuceneNumericDocValuesField(field.name, field.numericValue))
                is DoubleDocValuesField -> add(LuceneDoubleDocValuesField(field.name, field.doubleValue))
                is FloatDocValuesField -> add(org.apache.lucene.document.FloatDocValuesField(field.name, field.floatValue))
                is SortedDocValuesField -> add(LuceneSortedDocValuesField(field.name, BytesRef(field.stringValue)))
                is SortedSetDocValuesField -> add(org.apache.lucene.document.SortedSetDocValuesField(field.name, BytesRef(field.stringValue)))
                is PackedPointField -> add(org.apache.lucene.document.BinaryPoint(field.name, *field.packedValue.toList().chunked(field.bytesPerDim).map { it.toByteArray() }.toTypedArray()))
                is SortedNumericDocValuesField -> add(org.apache.lucene.document.SortedNumericDocValuesField(field.name, field.numericValue))
                is BinaryDocValuesField -> add(org.apache.lucene.document.BinaryDocValuesField(field.name, BytesRef(field.binaryValue)))
                is LatLonDocValuesField,
                is XYDocValuesField,
                is KnnFloatVectorField,
                is KnnByteVectorField,
                -> Unit
            }
        }
    }

    private fun kuceneIds(index: InMemoryIndex, topDocs: TopDocs): List<String> =
        topDocs.scoreDocs.map { index.document(it.docId).get("id")!! }

    private fun luceneIds(searcher: IndexSearcher, topDocs: org.apache.lucene.search.TopDocs): List<String> {
        val storedFields = searcher.storedFields()
        return topDocs.scoreDocs.map { storedFields.document(it.doc).get("id")!! }
    }

    private fun assertScoresMatchLucene(
        kucene: InMemoryIndex,
        kHits: TopDocs,
        searcher: IndexSearcher,
        lHits: org.apache.lucene.search.TopDocs,
        label: String,
    ) {
        val kById = kHits.scoreDocs.associate { kucene.document(it.docId).get("id")!! to it.score }
        val storedFields = searcher.storedFields()
        val lById = lHits.scoreDocs.associate { storedFields.document(it.doc).get("id")!! to it.score.toDouble() }
        assertEquals(lById.keys, kById.keys, "$label matched doc set mismatch")
        for ((id, lScore) in lById) {
            val kScore = kById.getValue(id)
            assertTrue(
                abs(lScore - kScore) < 1e-5,
                "$label score mismatch for $id: expected=$lScore actual=$kScore",
            )
        }
    }

    @Test
    fun indexSearcherMatchesLuceneScoresAcrossQueries() {
        withBothIndexes { kucene, luceneSearcher ->
            kucene.asReader().use { reader ->
                val kSearcher = com.oddlyclever.kucene.IndexSearcher(reader)
                val pairs: List<Triple<String, Query, LuceneQuery>> = listOf(
                    Triple("MatchAllDocsQuery", MatchAllDocsQuery, LuceneMatchAllDocsQuery()),
                    Triple("TermQuery", TermQuery("body", "timeout"), LuceneTermQuery(Term("body", "timeout"))),
                    Triple(
                        "PhraseQuery(slop=1)",
                        PhraseQuery("body", listOf("socket", "timeout"), slop = 1),
                        LucenePhraseQuery.Builder().setSlop(1).add(Term("body", "socket")).add(Term("body", "timeout")).build(),
                    ),
                    Triple("PrefixQuery", PrefixQuery("body", "hand"), LucenePrefixQuery(Term("body", "hand"))),
                    Triple("WildcardQuery", WildcardQuery("body", "t?m*t"), LuceneWildcardQuery(Term("body", "t?m*t"))),
                    Triple(
                        "TermRangeQuery",
                        TermRangeQuery("body", "auth", "handshake", includeLower = true, includeUpper = false),
                        LuceneTermRangeQuery.newStringRange("body", "auth", "handshake", true, false),
                    ),
                    Triple("BoostQuery", BoostQuery(TermQuery("body", "timeout"), 2.0f), LuceneBoostQuery(LuceneTermQuery(Term("body", "timeout")), 2.0f)),
                    Triple(
                        "BooleanQuery(Must+Filter+MustNot)",
                        BooleanQuery.of(
                            BooleanClause(TermQuery("body", "timeout"), Occur.Must),
                            BooleanClause(TermQuery("level", "ERROR"), Occur.Filter),
                            BooleanClause(TermQuery("body", "authentication"), Occur.MustNot),
                        ),
                        LuceneBooleanQuery.Builder()
                            .add(LuceneTermQuery(Term("body", "timeout")), LuceneBooleanClause.Occur.MUST)
                            .add(LuceneTermQuery(Term("level", "ERROR")), LuceneBooleanClause.Occur.FILTER)
                            .add(LuceneTermQuery(Term("body", "authentication")), LuceneBooleanClause.Occur.MUST_NOT)
                            .build(),
                    ),
                )

                for ((label, kQuery, lQuery) in pairs) {
                    val kHits = kSearcher.search(kQuery, topN = 10)
                    val lHits = luceneSearcher.search(lQuery, 10)
                    assertScoresMatchLucene(kucene, kHits, luceneSearcher, lHits, "IndexSearcher/$label")
                    for (sd in kHits.scoreDocs) {
                        assertEquals(kucene.document(sd.docId).get("id"), kSearcher.storedDocument(sd.docId).get("id"))
                    }
                }
            }
        }
    }
}
