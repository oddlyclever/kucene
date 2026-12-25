package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.MultiReader
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KuceneCoreTest {
    @Test
    fun bm25RanksHigherTermFrequencyFirst() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StringField("id", "doc-1"),
                TextField("body", "socket timeout on retry"),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "doc-2"),
                TextField("body", "timeout timeout socket timeout after reconnect"),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "doc-3"),
                TextField("body", "healthy response from cache"),
            ),
        )

        val hits = index.search(TermQuery("body", "timeout"))
        assertEquals(2, hits.totalHits)
        assertEquals("doc-2", index.document(hits.scoreDocs[0].docId).get("id"))
        assertEquals("doc-1", index.document(hits.scoreDocs[1].docId).get("id"))
        assertTrue(hits.scoreDocs[0].score.toDouble() > hits.scoreDocs[1].score.toDouble())
    }

    @Test
    fun phraseQueryMatchesAdjacentAndSlopPositions() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StringField("id", "exact"),
                TextField("body", "socket timeout during handshake"),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "gap"),
                TextField("body", "socket read timeout during handshake"),
            ),
        )

        val exact = index.search(PhraseQuery("body", listOf("socket", "timeout"), slop = 0))
        assertEquals(1, exact.totalHits)
        assertEquals("exact", index.document(exact.scoreDocs[0].docId).get("id"))

        val withSlop = index.search(PhraseQuery("body", listOf("socket", "timeout"), slop = 1))
        assertEquals(2, withSlop.totalHits)
    }

    @Test
    fun prefixAndBooleanQueriesFilterCorrectly() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StringField("id", "err-auth"),
                StringField("level", "ERROR"),
                TextField("body", "authentication token expired"),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "warn-auth"),
                StringField("level", "WARN"),
                TextField("body", "authorisation header missing"),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "err-net"),
                StringField("level", "ERROR"),
                TextField("body", "healthcheck ping failed"),
            ),
        )

        val query = BooleanQuery.of(
            BooleanClause(TermQuery("level", "ERROR"), Occur.Must),
            BooleanClause(PrefixQuery("body", "auth"), Occur.Must),
            BooleanClause(TermQuery("body", "healthcheck"), Occur.MustNot),
        )
        val hits = index.search(query)
        assertEquals(1, hits.totalHits)
        assertEquals("err-auth", index.document(hits.scoreDocs[0].docId).get("id"))
    }

    @Test
    fun multiValuedTextFieldsPreservePositionGapsWithoutCollision() {
        val stopAnalyzer = Analyzer { fieldName, text ->
            StandardAnalyzer.tokenize(fieldName, text).filter { it.term != "the" }
        }

        // With gap = 0, "the cat" puts cat@1, and "the dog" puts dog@3 (not colliding at 1).
        val zeroGap = InMemoryIndex(analyzer = stopAnalyzer, positionIncrementGap = 0)
        zeroGap.addDocument(
            Document.of(
                StringField("id", "both-stopped"),
                TextField("body", "the cat"),
                TextField("body", "the dog"),
            ),
        )
        zeroGap.addDocument(
            Document.of(
                StringField("id", "second-adjacent"),
                TextField("body", "the cat"),
                TextField("body", "dog"),
            ),
        )
        assertEquals(
            setOf("second-adjacent"),
            zeroGap.search(PhraseQuery("body", listOf("cat", "dog"), slop = 0))
                .scoreDocs.map { zeroGap.document(it.docId).get("id") }.toSet(),
        )
        assertEquals(2, zeroGap.search(PhraseQuery("body", listOf("cat", "dog"), slop = 1)).totalHits)

        // With gap = 100, "the cat" + "dog" cannot match at slop 0.
        val wideGap = InMemoryIndex(analyzer = stopAnalyzer, positionIncrementGap = 100)
        wideGap.addDocument(
            Document.of(
                StringField("id", "wide"),
                TextField("body", "the cat"),
                TextField("body", "dog"),
            ),
        )
        assertEquals(0, wideGap.search(PhraseQuery("body", listOf("cat", "dog"), slop = 0)).totalHits)
    }

    @Test
    fun phraseQuerySupportsExplicitPositionsAndOutOfOrderSlop() {
        val stopAnalyzer = Analyzer { fieldName, text ->
            StandardAnalyzer.tokenize(fieldName, text).filter { it.term != "the" }
        }
        val index = InMemoryIndex(analyzer = stopAnalyzer)
        index.addDocument(Document.of(StringField("id", "gap"), TextField("body", "quick and fox")))
        index.addDocument(Document.of(StringField("id", "adj"), TextField("body", "quick fox")))
        index.addDocument(Document.of(StringField("id", "rev"), TextField("body", "socket timeout")))

        // Explicit positions [0, 2] match "quick _ fox" at slop 0, and NOT "quick fox".
        val gappedPhrase = PhraseQuery("body", listOf("quick", "fox"), slop = 0, positions = listOf(0, 2))
        val gapHits = index.search(gappedPhrase)
        assertEquals(1, gapHits.totalHits)
        assertEquals("gap", index.document(gapHits.scoreDocs[0].docId).get("id"))

        // Reversed-term sloppy phrase requires slop >= 2 to swap two adjacent words.
        assertEquals(0, index.search(PhraseQuery("body", listOf("timeout", "socket"), slop = 1)).totalHits)
        val revHits = index.search(PhraseQuery("body", listOf("timeout", "socket"), slop = 2))
        assertEquals(1, revHits.totalHits)
        assertEquals("rev", index.document(revHits.scoreDocs[0].docId).get("id"))
    }

    @Test
    fun matchAllWildcardRangeBoostAndFilterQueriesWork() {
        val index = InMemoryIndex()
        index.addDocument(Document.of(StringField("id", "d1"), StringField("level", "ERROR"), TextField("body", "alpha beta")))
        index.addDocument(Document.of(StringField("id", "d2"), StringField("level", "WARN"), TextField("body", "amber gamma")))
        index.addDocument(Document.of(StringField("id", "d3"), StringField("level", "ERROR"), TextField("body", "zeta test")))

        assertEquals(3, index.search(MatchAllDocsQuery).totalHits)

        // WildcardQuery with '?' and mid-term '*'
        val wildHits = index.search(WildcardQuery("body", "a*a"))
        assertEquals(setOf("d1"), wildHits.scoreDocs.map { index.document(it.docId).get("id") }.toSet())
        val qMarkHits = index.search(WildcardQuery("body", "t?st"))
        assertEquals(setOf("d3"), qMarkHits.scoreDocs.map { index.document(it.docId).get("id") }.toSet())

        // TermRangeQuery inclusive & exclusive
        val inclRange = index.search(TermRangeQuery("body", "alpha", "amber", includeLower = true, includeUpper = true))
        assertEquals(setOf("d1", "d2"), inclRange.scoreDocs.map { index.document(it.docId).get("id") }.toSet())
        val exclRange = index.search(TermRangeQuery("body", "alpha", "amber", includeLower = false, includeUpper = false))
        assertEquals(0, exclRange.totalHits)

        // BoostQuery scales score linearly
        val unboosted = index.search(TermQuery("body", "alpha")).scoreDocs.single().score.toDouble()
        val boosted = index.search(BoostQuery(TermQuery("body", "alpha"), 2.5f)).scoreDocs.single().score.toDouble()
        assertEquals(unboosted * 2.5, boosted, 1e-6)

        // Occur.Filter filters without adding to score
        val filterOnly = index.search(BooleanQuery.of(BooleanClause(TermQuery("level", "ERROR"), Occur.Filter)))
        assertEquals(2, filterOnly.totalHits)
        assertTrue(filterOnly.scoreDocs.all { it.score.toDouble() == 0.0 })

        val filtered = index.search(
            BooleanQuery.of(
                BooleanClause(TermQuery("body", "alpha"), Occur.Must),
                BooleanClause(TermQuery("level", "ERROR"), Occur.Filter),
            ),
        )
        assertEquals(1, filtered.totalHits)
        assertEquals(unboosted, filtered.scoreDocs.single().score.toDouble(), 1e-6)
    }

    @Test
    fun indexSearcherMatchesInMemoryIndexAcrossAllQueries() {
        val index = InMemoryIndex()
        index.addDocument(Document.of(StringField("id", "d1"), StringField("level", "ERROR"), TextField("body", "socket timeout on alpha retry")))
        index.addDocument(Document.of(StringField("id", "d2"), StringField("level", "ERROR"), TextField("body", "amber read timeout socket warning")))
        index.addDocument(Document.of(StringField("id", "d3"), StringField("level", "INFO"), TextField("body", "socket read timeout during handshake")))
        index.addDocument(Document.of(StringField("id", "d4"), StringField("level", "WARN"), TextField("body", "apple cache healthy")))

        val queries: List<Query> = listOf(
            MatchAllDocsQuery,
            TermQuery("body", "socket"),
            PrefixQuery("body", "tim"),
            WildcardQuery("body", "*eout"),
            TermRangeQuery("body", "alpha", "amber", includeLower = true, includeUpper = true),
            TermRangeQuery("body", "alpha", "amber", includeLower = false, includeUpper = false),
            PhraseQuery("body", listOf("socket", "timeout"), slop = 0),
            PhraseQuery("body", listOf("socket", "timeout"), slop = 1),
            PhraseQuery("body", listOf("timeout", "socket"), slop = 1),
            BoostQuery(TermQuery("body", "socket"), 2.5f),
            BooleanQuery.of(
                BooleanClause(TermQuery("level", "ERROR"), Occur.Filter),
                BooleanClause(TermQuery("body", "timeout"), Occur.Must),
                BooleanClause(TermQuery("body", "amber"), Occur.MustNot),
            ),
            BooleanQuery.of(
                BooleanClause(TermQuery("body", "socket"), Occur.Should),
                BooleanClause(TermQuery("body", "apple"), Occur.Should),
            ),
        )

        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            for (query in queries) {
                val expected = index.search(query, topN = 10)
                val actual = searcher.search(query, topN = 10)
                assertEquals(expected.totalHits, actual.totalHits, "totalHits mismatch for $query")
                assertEquals(expected.scoreDocs.size, actual.scoreDocs.size, "size mismatch for $query")
                for (i in expected.scoreDocs.indices) {
                    assertEquals(expected.scoreDocs[i].docId, actual.scoreDocs[i].docId, "docId[$i] mismatch for $query")
                    assertEquals(expected.scoreDocs[i].score.toDouble(), actual.scoreDocs[i].score.toDouble(), 1e-9, "score[$i] mismatch for $query")
                    assertEquals(
                        index.document(expected.scoreDocs[i].docId).get("id"),
                        searcher.storedDocument(actual.scoreDocs[i].docId).get("id"),
                    )
                }
            }
        }
    }

    @Test
    fun indexSearcherMultiReaderAndLiveDocsDeletions() {
        val docs = listOf(
            Document.of(StringField("id", "d1"), StringField("level", "ERROR"), TextField("body", "socket timeout on retry")),
            Document.of(StringField("id", "d2"), StringField("level", "INFO"), TextField("body", "healthy response from cache")),
            Document.of(StringField("id", "d3"), StringField("level", "ERROR"), TextField("body", "timeout timeout socket reconnect")),
            Document.of(StringField("id", "d4"), StringField("level", "WARN"), TextField("body", "socket read timeout")),
        )

        val combined = InMemoryIndex()
        val leaf1 = InMemoryIndex()
        val leaf2 = InMemoryIndex()
        docs.forEachIndexed { idx, doc ->
            combined.addDocument(doc)
            if (idx < 2) leaf1.addDocument(doc) else leaf2.addDocument(doc)
        }

        MultiReader(listOf(leaf1.asReader(), leaf2.asReader())).use { multi ->
            val searcher = IndexSearcher(multi)
            assertEquals("d1", searcher.storedDocument(0).get("id"))
            assertEquals("d3", searcher.storedDocument(2).get("id"))

            for (query in listOf(
                TermQuery("body", "timeout"),
                PhraseQuery("body", listOf("socket", "timeout"), slop = 1),
                BooleanQuery.of(
                    BooleanClause(TermQuery("body", "timeout"), Occur.Must),
                    BooleanClause(TermQuery("level", "ERROR"), Occur.Filter),
                ),
            )) {
                val expected = combined.search(query, topN = 10)
                val actual = searcher.search(query, topN = 10)
                assertEquals(expected.totalHits, actual.totalHits, "multi totalHits mismatch for $query")
                assertEquals(expected.scoreDocs.size, actual.scoreDocs.size)
                for (i in expected.scoreDocs.indices) {
                    assertEquals(expected.scoreDocs[i].docId, actual.scoreDocs[i].docId)
                    assertEquals(expected.scoreDocs[i].score.toDouble(), actual.scoreDocs[i].score.toDouble(), 1e-9)
                }
            }
        }

        // Mask out local doc 0 ("d3") in leaf2 via liveDocs
        val rawLeaf2 = leaf2.asReader().leaves().single().reader
        val liveBits = FixedBitSet(rawLeaf2.maxDoc).apply {
            setAll()
            clear(0)
        }
        val filteredLeaf2 = object : LeafReader() {
            override val maxDoc: Int get() = rawLeaf2.maxDoc
            override val numDocs: Int get() = rawLeaf2.numDocs - 1
            override val liveDocs: Bits get() = liveBits
            override val fieldInfos: FieldInfos get() = rawLeaf2.fieldInfos
            override fun terms(field: String): Terms? = rawLeaf2.terms(field)
            override fun norms(field: String): NumericDocValues? = rawLeaf2.norms(field)
            override fun storedFields(): StoredFields = rawLeaf2.storedFields()
            override fun close() = rawLeaf2.close()
        }
        val deletedMulti = object : com.oddlyclever.kucene.store.index.IndexReader() {
            private val ctxs = listOf(
                leaf1.asReader().leaves().single(),
                com.oddlyclever.kucene.store.index.LeafReaderContext(filteredLeaf2, ord = 1, docBase = leaf1.asReader().maxDoc),
            )
            override fun leaves() = ctxs
            override fun doClose() = ctxs.forEach { it.reader.close() }
        }

        deletedMulti.use { reader ->
            val searcher = IndexSearcher(reader)
            assertEquals(3, searcher.search(MatchAllDocsQuery).totalHits)
            val termHits = searcher.search(TermQuery("body", "timeout"))
            assertEquals(setOf("d1", "d4"), termHits.scoreDocs.map { searcher.storedDocument(it.docId).get("id") }.toSet())
            val phraseHits = searcher.search(PhraseQuery("body", listOf("timeout", "socket"), slop = 0))
            assertEquals(0, phraseHits.totalHits)
        }
    }

    @Test
    fun addedDocumentsKeepTheirStoredValuesWhenFieldsAreReused() {
        val index = InMemoryIndex()
        val id = StringField("id", "1")
        val body = TextField("body", "first", stored = true)
        val note = StoredField("note", "a")
        val document = Document.of(id, body, note)
        index.addDocument(document)
        val before = index.asReader()

        id.setStringValue("2")
        body.setStringValue("second")
        note.setStringValue("b")
        index.addDocument(document)
        document.clear()

        fun values(doc: Document) = listOf(doc.get("id"), doc.get("body"), doc.get("note"))
        assertEquals(listOf("1", "first", "a"), values(index.document(0)))
        assertEquals(listOf("2", "second", "b"), values(index.document(1)))

        // A returned document is the caller's own copy.
        val returned = index.document(0)
        (returned.fields.first { it.name == "id" } as StringField).setStringValue("changed")
        returned.clear()
        assertEquals(listOf("1", "first", "a"), values(index.document(0)))
        assertEquals("1", before.storedFields().document(0).get("id"))
        assertEquals("1", index.asReader().storedFields().document(0).get("id"))
    }
}
