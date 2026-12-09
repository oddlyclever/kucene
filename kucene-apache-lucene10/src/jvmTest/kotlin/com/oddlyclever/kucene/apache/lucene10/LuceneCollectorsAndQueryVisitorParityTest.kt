package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.CachingCollector
import com.oddlyclever.kucene.CollectionTerminatedException
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.FunctionScoreQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MultiCollector
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PositiveScoresOnlyCollector
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryTerm
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.ScoreMode
import com.oddlyclever.kucene.SimpleCollector
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TopScoreDocCollector
import com.oddlyclever.kucene.TotalHitCountCollector
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.visit
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.LeafReaderContext as LLeafReaderContext
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.queries.function.FunctionScoreQuery as LFunctionScoreQuery
import org.apache.lucene.queries.spans.SpanNearQuery as LSpanNearQuery
import org.apache.lucene.queries.spans.SpanTermQuery as LSpanTermQuery
import org.apache.lucene.search.BooleanClause as LBooleanClause
import org.apache.lucene.search.BooleanQuery as LBooleanQuery
import org.apache.lucene.search.BoostQuery as LBoostQuery
import org.apache.lucene.search.CachingCollector as LCachingCollector
import org.apache.lucene.search.CollectionTerminatedException as LCollectionTerminatedException
import org.apache.lucene.search.ConstantScoreQuery as LConstantScoreQuery
import org.apache.lucene.search.DisjunctionMaxQuery as LDisjunctionMaxQuery
import org.apache.lucene.search.DoubleValuesSource as LDoubleValuesSource
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAllDocsQuery
import org.apache.lucene.search.MultiCollector as LMultiCollector
import org.apache.lucene.search.PhraseQuery as LPhraseQuery
import org.apache.lucene.search.PositiveScoresOnlyCollector as LPositiveScoresOnlyCollector
import org.apache.lucene.search.PrefixQuery as LPrefixQuery
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.search.QueryVisitor as LQueryVisitor
import org.apache.lucene.search.ScoreMode as LScoreMode
import org.apache.lucene.search.SimpleCollector as LSimpleCollector
import org.apache.lucene.search.TermInSetQuery as LTermInSetQuery
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.search.TopScoreDocCollectorManager
import org.apache.lucene.search.TotalHitCountCollector as LTotalHitCountCollector
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LuceneCollectorsAndQueryVisitorParityTest {
    private fun copyToByteArrayDir(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) {
            lucene.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return dir
    }

    @Test
    fun collectorsMatchLucene10AcrossMultipleSegments() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(3)).use { w ->
            val bodies = listOf(
                "lucene search engine",
                "search ranking index",
                "kotlin multiplatform search",
                "lucene search lucene",
                "bm25 scorer ranking",
                "collector caching query",
                "lucene query visitor",
                "search collector hits",
                "positive scores filter",
                "term vector search",
            )
            val weights = listOf(10L, -2L, 0L, 5L, 3L, -1L, 7L, 0L, 4L, 2L)
            for (i in bodies.indices) {
                w.addDocument(
                    Document().apply {
                        add(StringField("id", "d$i", Field.Store.YES))
                        add(TextField("body", bodies[i], Field.Store.NO))
                        add(NumericDocValuesField("weight", weights[i]))
                    },
                )
            }
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                assertTrue(lr.leaves().size >= 2, "expected multiple segments")
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)

                val lq = LTermQuery(LTerm("body", "search"))
                val kq = TermQuery("body", "search")

                // 1. IndexSearcher.count + TotalHitCountCollector + TopScoreDocCollector
                assertEquals(ls.count(lq), ks.count(kq))
                val lTotal = LTotalHitCountCollector()
                val kTotal = TotalHitCountCollector()
                val lTop = TopScoreDocCollectorManager(4, Int.MAX_VALUE).newCollector()
                val kTop = TopScoreDocCollector(4, Int.MAX_VALUE)
                val lCache = LCachingCollector.create(lTop, true, 50)
                val kCache = CachingCollector.create(kTop, true, 50)

                ls.search(lq, LMultiCollector.wrap(lTotal, lCache))
                ks.search(kq, MultiCollector.wrap(kTotal, kCache))

                assertEquals(lTotal.totalHits, kTotal.totalHits)
                assertTrue(lCache.isCached() && kCache.isCached())
                assertEquals(
                    lTop.topDocs().scoreDocs.map { it.doc to it.score },
                    kTop.topDocs().scoreDocs.map { it.docId to it.score.toFloat() },
                )

                // 2. Replay cached docs + scores
                val lReplayed = TopScoreDocCollectorManager(10, Int.MAX_VALUE).newCollector()
                val kReplayed = TopScoreDocCollector(10, Int.MAX_VALUE)
                lCache.replay(lReplayed)
                kCache.replay(kReplayed)
                assertEquals(
                    lReplayed.topDocs().scoreDocs.map { it.doc to it.score },
                    kReplayed.topDocs().scoreDocs.map { it.docId to it.score.toFloat() },
                )

                // 3. PositiveScoresOnlyCollector on function query with negative/zero values
                val lWeighted = LFunctionScoreQuery(LMatchAllDocsQuery(), LDoubleValuesSource.fromLongField("weight"))
                val kWeighted = FunctionScoreQuery(MatchAllDocsQuery, com.oddlyclever.kucene.DoubleValuesSource.fromLongField("weight"))
                val lPosTop = TopScoreDocCollectorManager(20, Int.MAX_VALUE).newCollector()
                val kPosTop = TopScoreDocCollector(20, Int.MAX_VALUE)
                ls.search(lWeighted, LPositiveScoresOnlyCollector(lPosTop))
                ks.search(kWeighted, PositiveScoresOnlyCollector(kPosTop))
                assertEquals(
                    lPosTop.topDocs().scoreDocs.map { it.doc to it.score },
                    kPosTop.topDocs().scoreDocs.map { it.docId to it.score.toFloat() },
                )

                // 4. CachingCollector overflow
                val lOverflow = LCachingCollector.create(TopScoreDocCollectorManager(20, Int.MAX_VALUE).newCollector(), false, 3)
                val kOverflow = CachingCollector.create(TopScoreDocCollector(20, Int.MAX_VALUE), false, 3)
                ls.search(LMatchAllDocsQuery(), lOverflow)
                ks.search(MatchAllDocsQuery, kOverflow)
                assertFalse(lOverflow.isCached())
                assertFalse(kOverflow.isCached())

                // 5. CollectionTerminatedException stops per leaf while MultiCollector sibling sees all
                val lFirstPerLeaf = ArrayList<Int>()
                val kFirstPerLeaf = ArrayList<Int>()
                val lEarly = object : LSimpleCollector() {
                    private var base = 0
                    override fun doSetNextReader(context: LLeafReaderContext) { base = context.docBase }
                    override fun scoreMode(): LScoreMode = LScoreMode.COMPLETE_NO_SCORES
                    override fun collect(doc: Int) {
                        lFirstPerLeaf.add(base + doc)
                        throw LCollectionTerminatedException()
                    }
                }
                val kEarly = object : SimpleCollector() {
                    private var base = 0
                    override fun doSetNextReader(context: LeafReaderContext) { base = context.docBase }
                    override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE_NO_SCORES
                    override fun collect(doc: Int) {
                        kFirstPerLeaf.add(base + doc)
                        throw CollectionTerminatedException()
                    }
                }
                val lSib = LTotalHitCountCollector()
                val kSib = TotalHitCountCollector()
                ls.search(LMatchAllDocsQuery(), LMultiCollector.wrap(lEarly, lSib))
                ks.search(MatchAllDocsQuery, MultiCollector.wrap(kEarly, kSib))
                assertEquals(lFirstPerLeaf, kFirstPerLeaf)
                assertEquals(lSib.totalHits, kSib.totalHits)
            }
        }
    }

    @Test
    fun queryVisitorMatchesLucene10() {
        val lq: LQuery = LBooleanQuery.Builder()
            .add(LTermQuery(LTerm("title", "rust")), LBooleanClause.Occur.MUST)
            .add(LPhraseQuery("body", "fast", "search"), LBooleanClause.Occur.SHOULD)
            .add(LConstantScoreQuery(LBoostQuery(LTermQuery(LTerm("tag", "kmp")), 2.0f)), LBooleanClause.Occur.FILTER)
            .add(
                LDisjunctionMaxQuery(
                    listOf(
                        LTermInSetQuery("tag", listOf(BytesRef("a"), BytesRef("b"))),
                        LSpanNearQuery(arrayOf(LSpanTermQuery(LTerm("body", "vec")), LSpanTermQuery(LTerm("body", "idx"))), 1, true),
                    ),
                    0.1f,
                ),
                LBooleanClause.Occur.SHOULD,
            )
            .add(LPrefixQuery(LTerm("meta", "v1")), LBooleanClause.Occur.SHOULD)
            .add(LTermQuery(LTerm("body", "secret")), LBooleanClause.Occur.MUST_NOT)
            .build()

        val kq: Query = BooleanQuery(
            listOf(
                BooleanClause(TermQuery("title", "rust"), Occur.Must),
                BooleanClause(PhraseQuery("body", listOf("fast", "search")), Occur.Should),
                BooleanClause(ConstantScoreQuery(BoostQuery(TermQuery("tag", "kmp"), 2.0f)), Occur.Filter),
                BooleanClause(
                    DisjunctionMaxQuery(
                        listOf(
                            TermInSetQuery("tag", setOf("a", "b")),
                            SpanNearQuery(listOf(SpanTermQuery("body", "vec"), SpanTermQuery("body", "idx")), slop = 1, inOrder = true),
                        ),
                        tieBreakerMultiplier = 0.1f,
                    ),
                    Occur.Should,
                ),
                BooleanClause(PrefixQuery("meta", "v1"), Occur.Should),
                BooleanClause(TermQuery("body", "secret"), Occur.MustNot),
            ),
        )

        val lTerms = LinkedHashSet<LTerm>()
        lq.visit(LQueryVisitor.termCollector(lTerms))
        val kTerms = LinkedHashSet<QueryTerm>()
        kq.visit(QueryVisitor.termCollector(kTerms))

        assertEquals(
            lTerms.map { it.field() to it.text() }.toSet(),
            kTerms.map { it.field to it.text }.toSet(),
        )

        var lLeafCount = 0
        var kLeafCount = 0
        val lFilteredTerms = LinkedHashSet<Pair<String, String>>()
        val kFilteredTerms = LinkedHashSet<Pair<String, String>>()

        lq.visit(
            object : LQueryVisitor() {
                override fun acceptField(field: String): Boolean = field == "body" || field == "meta"
                override fun consumeTerms(query: LQuery, vararg terms: LTerm) {
                    terms.forEach { lFilteredTerms.add(it.field() to it.text()) }
                }
                override fun visitLeaf(query: LQuery) {
                    lLeafCount++
                }
            },
        )
        kq.visit(
            object : QueryVisitor() {
                override fun acceptField(field: String): Boolean = field == "body" || field == "meta"
                override fun consumeTerms(query: Query, vararg terms: QueryTerm) {
                    terms.forEach { kFilteredTerms.add(it.field to it.text) }
                }
                override fun visitLeaf(query: Query) {
                    kLeafCount++
                }
            },
        )

        assertEquals(lFilteredTerms, kFilteredTerms)
        assertEquals(lLeafCount, kLeafCount)
    }
}
