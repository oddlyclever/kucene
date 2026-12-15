package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.DoubleDocValuesField as LuceneDoubleDocValuesField
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField as LuceneSortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField as LuceneSortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField as LuceneSortedSetDocValuesField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.LeafReaderContext as LuceneLeafReaderContext
import org.apache.lucene.index.NumericDocValues as LuceneNumericDocValues
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.misc.HighFreqTerms as LuceneHighFreqTerms
import org.apache.lucene.misc.SweetSpotSimilarity as LuceneSweetSpotSimilarity
import org.apache.lucene.misc.search.DiversifiedTopDocsCollector as LuceneDiversifiedTopDocsCollector
import org.apache.lucene.misc.search.DocValuesStats as LuceneDocValuesStats
import org.apache.lucene.misc.search.DocValuesStatsCollector as LuceneDocValuesStatsCollector
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.NumericUtils
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneMiscParityTest {
    private data class DocSpec(
        val title: String,
        val body: String,
        val group: Long,
        val price: Long?,
        val rating: Double?,
        val tier: String?,
        val multiLongs: List<Long>,
        val multiDoubles: List<Double>,
        val tags: List<String>,
    )

    private fun buildDocs(): List<DocSpec> = listOf(
        DocSpec("t1", "kotlin kotlin search index", 1L, 100L, 4.2, "gold", listOf(10L, 30L), listOf(1.5, 3.5), listOf("jvm", "kmp")),
        DocSpec("t2", "kotlin kotlin kotlin compiler", 1L, 250L, 4.8, "silver", listOf(20L), listOf(2.0), listOf("wasm")),
        DocSpec("t3", "kotlin search", 1L, null, null, null, emptyList(), emptyList(), emptyList()),
        DocSpec("t4", "kotlin index search engine bm25", 2L, 175L, 3.1, "bronze", listOf(5L, 15L, 25L), listOf(0.5, 2.5), listOf("native", "js")),
        DocSpec("t5", "kotlin parser", 2L, 50L, 2.0, "alpha", listOf(40L), listOf(4.0), listOf("jvm")),
        DocSpec("t6", "kotlin vector hnsw", 3L, 320L, 5.0, "platinum", listOf(12L, 18L), listOf(1.25, 2.75), listOf("android")),
        DocSpec("t7", "other unrelated document", 3L, 900L, 1.0, "zz", listOf(99L), listOf(9.9), listOf("misc")),
    )

    private fun withSortedLeafOverlay(
        delegate: LeafReader,
        docs: List<DocSpec>,
        multiLongField: String,
        multiDoubleField: String,
        tagField: String,
    ): IndexReader {
        val wrappedLeaf = object : LeafReader() {
            override val maxDoc: Int get() = delegate.maxDoc
            override val numDocs: Int get() = delegate.numDocs
            override val liveDocs: Bits? get() = delegate.liveDocs
            override val fieldInfos: FieldInfos get() = delegate.fieldInfos
            override fun terms(field: String): Terms? = delegate.terms(field)
            override fun norms(field: String): NumericDocValues? = delegate.norms(field)
            override fun storedFields(): StoredFields = delegate.storedFields()
            override fun numericDocValues(field: String): NumericDocValues? = delegate.numericDocValues(field)
            override fun sortedDocValues(field: String): SortedDocValues? = delegate.sortedDocValues(field)

            override fun sortedNumericDocValues(field: String): SortedNumericDocValues? {
                if (field != multiLongField && field != multiDoubleField) {
                    return delegate.sortedNumericDocValues(field)
                }
                val perDoc = docs.mapIndexed { id, d ->
                    val vals = if (field == multiLongField) {
                        d.multiLongs.sorted().toLongArray()
                    } else {
                        d.multiDoubles.map { NumericUtils.doubleToSortableLong(it) }.sorted()
                            .map { NumericUtils.sortableLongToDouble(it).toRawBits() }.toLongArray()
                    }
                    id to vals
                }.filter { it.second.isNotEmpty() }.toMap()
                return object : SortedNumericDocValues() {
                    private var cur = -1
                    override fun docID(): Int = cur
                    override fun nextDoc(): Int {
                        while (++cur < maxDoc) {
                            if (cur in perDoc) return cur
                        }
                        cur = NO_MORE_DOCS
                        return cur
                    }
                    override fun advance(target: Int): Int {
                        cur = target - 1
                        return nextDoc()
                    }
                    override fun advanceExact(target: Int): Boolean {
                        cur = target
                        return cur in perDoc
                    }
                    override fun longValues(): LongArray = perDoc.getValue(cur)
                    override fun cost(): Long = perDoc.size.toLong()
                }
            }

            override fun sortedSetDocValues(field: String): SortedSetDocValues? {
                if (field != tagField) return delegate.sortedSetDocValues(field)
                val perDoc = docs.mapIndexed { id, d -> id to d.tags.distinct().sorted() }
                    .filter { it.second.isNotEmpty() }.toMap()
                return object : SortedSetDocValues() {
                    private var cur = -1
                    override fun docID(): Int = cur
                    override fun nextDoc(): Int {
                        while (++cur < maxDoc) {
                            if (cur in perDoc) return cur
                        }
                        cur = NO_MORE_DOCS
                        return cur
                    }
                    override fun advance(target: Int): Int {
                        cur = target - 1
                        return nextDoc()
                    }
                    override fun advanceExact(target: Int): Boolean {
                        cur = target
                        return cur in perDoc
                    }
                    override fun stringValues(): List<String> = perDoc.getValue(cur)
                    override fun cost(): Long = perDoc.size.toLong()
                }
            }

            override fun close() = delegate.close()
        }
        return object : IndexReader() {
            private val leavesList = listOf(LeafReaderContext(wrappedLeaf, 0, 0))
            override fun leaves(): List<LeafReaderContext> = leavesList
            override fun close() = wrappedLeaf.close()
        }
    }

    @Test
    fun allMiscUtilitiesMatchLucene106() {
        val docs = buildDocs()
        val kIndex = InMemoryIndex()
        val lDir = ByteBuffersDirectory()

        LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { analyzer ->
            IndexWriter(lDir, IndexWriterConfig(analyzer)).use { writer ->
                for (d in docs) {
                    val kf = mutableListOf<Field>(
                        TextField("title", d.title, stored = true),
                        TextField("body", d.body, stored = true),
                        NumericDocValuesField("group", d.group),
                    )
                    if (d.price != null) kf.add(NumericDocValuesField("price", d.price))
                    if (d.rating != null) kf.add(DoubleDocValuesField("rating", d.rating))
                    if (d.tier != null) kf.add(SortedDocValuesField("tier", d.tier))
                    kIndex.addDocument(Document(kf))

                    val lf = LuceneDocument().apply {
                        add(LuceneTextField("title", d.title, LuceneField.Store.YES))
                        add(LuceneTextField("body", d.body, LuceneField.Store.YES))
                        add(LuceneNumericDocValuesField("group", d.group))
                        if (d.price != null) add(LuceneNumericDocValuesField("price", d.price))
                        if (d.rating != null) add(LuceneDoubleDocValuesField("rating", d.rating))
                        if (d.tier != null) add(LuceneSortedDocValuesField("tier", BytesRef(d.tier)))
                        for (v in d.multiLongs) add(LuceneSortedNumericDocValuesField("mlongs", v))
                        for (v in d.multiDoubles) add(LuceneSortedNumericDocValuesField("mdoubles", NumericUtils.doubleToSortableLong(v)))
                        for (tag in d.tags) add(LuceneSortedSetDocValuesField("tags", BytesRef(tag)))
                    }
                    writer.addDocument(lf)
                }
                writer.commit()
            }

            DirectoryReader.open(lDir).use { lReader ->
                kIndex.asReader().use { baseKReader ->
                    val kReader = withSortedLeafOverlay(baseKReader.leaves().single().reader, docs, "mlongs", "mdoubles", "tags")
                    val lSearcher = LuceneIndexSearcher(lReader)

                    // 1. SweetSpotSimilarity (baselineTf + lengthNorm plateau)
                    val kBaselineSim = SweetSpotSimilarity().apply {
                        setLengthNormFactors(2, 5, 0.5f)
                        setBaselineTfFactors(1.25f, 2.0f)
                    }
                    val lBaselineSim = LuceneSweetSpotSimilarity().apply {
                        setLengthNormFactors(2, 5, 0.5f)
                        setBaselineTfFactors(1.25f, 2.0f)
                    }
                    val kSimSearcher = IndexSearcher(kReader, similarity = kBaselineSim)
                    lSearcher.similarity = lBaselineSim
                    val kSimHits = kSimSearcher.search(TermQuery("body", "kotlin"), 10)
                    val lSimHits = lSearcher.search(LuceneTermQuery(LuceneTerm("body", "kotlin")), 10)
                    assertEquals(lSimHits.totalHits.value().toInt(), kSimHits.totalHits)
                    for (i in lSimHits.scoreDocs.indices) {
                        assertEquals(lSimHits.scoreDocs[i].doc, kSimHits.scoreDocs[i].docId)
                        assertEquals(lSimHits.scoreDocs[i].score.toDouble(), kSimHits.scoreDocs[i].score.toDouble(), 1e-5)
                    }

                    // SweetSpotSimilarity with hyperbolicTf
                    val kHyperSim = object : SweetSpotSimilarity() {
                        init {
                            setLengthNormFactors(1, 3, 0.4f)
                            setHyperbolicTfFactors(0.2f, 2.4f, 1.35, 2.0f)
                        }
                        override fun tf(freq: Float): Float = hyperbolicTf(freq)
                    }
                    val lHyperSim = object : LuceneSweetSpotSimilarity() {
                        init {
                            setLengthNormFactors(1, 3, 0.4f)
                            setHyperbolicTfFactors(0.2f, 2.4f, 1.35, 2.0f)
                        }
                        override fun tf(freq: Float): Float = hyperbolicTf(freq)
                    }
                    val kHyperSearcher = IndexSearcher(kReader, similarity = kHyperSim)
                    lSearcher.similarity = lHyperSim
                    val kHyperHits = kHyperSearcher.search(TermQuery("body", "kotlin"), 10)
                    val lHyperHits = lSearcher.search(LuceneTermQuery(LuceneTerm("body", "kotlin")), 10)
                    assertEquals(lHyperHits.scoreDocs.size, kHyperHits.scoreDocs.size)
                    for (i in lHyperHits.scoreDocs.indices) {
                        assertEquals(lHyperHits.scoreDocs[i].doc, kHyperHits.scoreDocs[i].docId)
                        assertEquals(lHyperHits.scoreDocs[i].score.toDouble(), kHyperHits.scoreDocs[i].score.toDouble(), 1e-5)
                    }

                    // 2. HighFreqTerms (field & all-fields, both comparators)
                    val kDf = HighFreqTerms.getHighFreqTerms(kReader, 5, "body", HighFreqTerms.DOC_FREQ_COMPARATOR)
                    val lDf = LuceneHighFreqTerms.getHighFreqTerms(lReader, 5, "body", LuceneHighFreqTerms.DocFreqComparator())
                    assertEquals(lDf.size, kDf.size)
                    for (i in lDf.indices) {
                        assertEquals(lDf[i].field, kDf[i].field)
                        assertEquals(lDf[i].termtext.utf8ToString(), kDf[i].term)
                        assertEquals(lDf[i].docFreq, kDf[i].docFreq)
                        assertEquals(lDf[i].totalTermFreq, kDf[i].totalTermFreq)
                    }

                    val kTtf = HighFreqTerms.getHighFreqTerms(kReader, 10, null, HighFreqTerms.TOTAL_TERM_FREQ_COMPARATOR)
                    val lTtf = LuceneHighFreqTerms.getHighFreqTerms(lReader, 10, null, LuceneHighFreqTerms.TotalTermFreqComparator())
                    assertEquals(lTtf.size, kTtf.size)
                    for (i in lTtf.indices) {
                        assertEquals(lTtf[i].field, kTtf[i].field)
                        assertEquals(lTtf[i].termtext.utf8ToString(), kTtf[i].term)
                        assertEquals(lTtf[i].docFreq, kTtf[i].docFreq)
                        assertEquals(lTtf[i].totalTermFreq, kTtf[i].totalTermFreq)
                    }

                    // 3. DocValuesStats across all 6 implementations
                    val kPlainSearcher = IndexSearcher(kReader)
                    lSearcher.similarity = org.apache.lucene.search.similarities.BM25Similarity()

                    val kLongStats = DocValuesStatsCollector.collect(kPlainSearcher, TermQuery("body", "kotlin"), DocValuesStats.LongDocValuesStats("price"))
                    val lLongStats = LuceneDocValuesStats.LongDocValuesStats("price")
                    lSearcher.search(LuceneTermQuery(LuceneTerm("body", "kotlin")), LuceneDocValuesStatsCollector(lLongStats))
                    assertEquals(lLongStats.count(), kLongStats.count)
                    assertEquals(lLongStats.missing(), kLongStats.missing)
                    assertEquals(lLongStats.min(), kLongStats.min)
                    assertEquals(lLongStats.max(), kLongStats.max)
                    assertEquals(lLongStats.sum(), kLongStats.sum())
                    assertEquals(lLongStats.mean(), kLongStats.mean, 1e-9)
                    assertEquals(lLongStats.variance(), kLongStats.variance(), 1e-9)
                    assertEquals(lLongStats.stdev(), kLongStats.stdev(), 1e-9)

                    val kDblStats = DocValuesStatsCollector.collect(kPlainSearcher, MatchAllDocsQuery, DocValuesStats.DoubleDocValuesStats("rating"))
                    val lDblStats = LuceneDocValuesStats.DoubleDocValuesStats("rating")
                    lSearcher.search(LuceneMatchAllDocsQuery.INSTANCE, LuceneDocValuesStatsCollector(lDblStats))
                    assertEquals(lDblStats.count(), kDblStats.count)
                    assertEquals(lDblStats.missing(), kDblStats.missing)
                    assertEquals(lDblStats.min(), kDblStats.min, 1e-9)
                    assertEquals(lDblStats.max(), kDblStats.max, 1e-9)
                    assertEquals(lDblStats.sum(), kDblStats.sum(), 1e-9)
                    assertEquals(lDblStats.mean(), kDblStats.mean, 1e-9)
                    assertEquals(lDblStats.variance(), kDblStats.variance(), 1e-9)

                    val kSldStats = DocValuesStatsCollector.collect(kPlainSearcher, MatchAllDocsQuery, DocValuesStats.SortedLongDocValuesStats("mlongs"))
                    val lSldStats = LuceneDocValuesStats.SortedLongDocValuesStats("mlongs")
                    lSearcher.search(LuceneMatchAllDocsQuery.INSTANCE, LuceneDocValuesStatsCollector(lSldStats))
                    assertEquals(lSldStats.count(), kSldStats.count)
                    assertEquals(lSldStats.missing(), kSldStats.missing)
                    assertEquals(lSldStats.valuesCount(), kSldStats.valuesCount)
                    assertEquals(lSldStats.min(), kSldStats.min)
                    assertEquals(lSldStats.max(), kSldStats.max)
                    assertEquals(lSldStats.sum(), kSldStats.sum())
                    assertEquals(lSldStats.mean(), kSldStats.mean, 1e-9)
                    assertEquals(lSldStats.variance(), kSldStats.variance(), 1e-9)

                    val kSddStats = DocValuesStatsCollector.collect(kPlainSearcher, MatchAllDocsQuery, DocValuesStats.SortedDoubleDocValuesStats("mdoubles"))
                    val lSddStats = LuceneDocValuesStats.SortedDoubleDocValuesStats("mdoubles")
                    lSearcher.search(LuceneMatchAllDocsQuery.INSTANCE, LuceneDocValuesStatsCollector(lSddStats))
                    assertEquals(lSddStats.count(), kSddStats.count)
                    assertEquals(lSddStats.valuesCount(), kSddStats.valuesCount)
                    assertEquals(lSddStats.min(), kSddStats.min, 1e-9)
                    assertEquals(lSddStats.max(), kSddStats.max, 1e-9)
                    assertEquals(lSddStats.sum(), kSddStats.sum(), 1e-9)
                    assertEquals(lSddStats.mean(), kSddStats.mean, 1e-9)
                    assertEquals(lSddStats.variance(), kSddStats.variance(), 1e-9)

                    val kStrStats = DocValuesStatsCollector.collect(kPlainSearcher, MatchAllDocsQuery, DocValuesStats.SortedDocValuesStats("tier"))
                    val lStrStats = object : LuceneDocValuesStats.SortedDocValuesStats("tier") {}
                    lSearcher.search(LuceneMatchAllDocsQuery.INSTANCE, LuceneDocValuesStatsCollector(lStrStats))
                    assertEquals(lStrStats.count(), kStrStats.count)
                    assertEquals(lStrStats.missing(), kStrStats.missing)
                    assertEquals(lStrStats.min()?.utf8ToString(), kStrStats.min)
                    assertEquals(lStrStats.max()?.utf8ToString(), kStrStats.max)

                    val kSsetStats = DocValuesStatsCollector.collect(kPlainSearcher, MatchAllDocsQuery, DocValuesStats.SortedSetDocValuesStats("tags"))
                    val lSsetStats = object : LuceneDocValuesStats.SortedSetDocValuesStats("tags") {}
                    lSearcher.search(LuceneMatchAllDocsQuery.INSTANCE, LuceneDocValuesStatsCollector(lSsetStats))
                    assertEquals(lSsetStats.count(), kSsetStats.count)
                    assertEquals(lSsetStats.missing(), kSsetStats.missing)
                    assertEquals(lSsetStats.min()?.utf8ToString(), kSsetStats.min)
                    assertEquals(lSsetStats.max()?.utf8ToString(), kSsetStats.max)

                    // 4. DiversifiedTopDocsCollector
                    val kDivCollector = DiversifiedTopDocsCollector.byNumericField(numHits = 4, maxHitsPerKey = 2, field = "group")
                    val lDivCollector = object : LuceneDiversifiedTopDocsCollector(4, 2) {
                        override fun getKeys(context: LuceneLeafReaderContext): LuceneNumericDocValues =
                            context.reader().getNumericDocValues("group")
                    }
                    val kDiv = kDivCollector.collect(kPlainSearcher, TermQuery("body", "kotlin"))
                    lSearcher.search(LuceneTermQuery(LuceneTerm("body", "kotlin")), lDivCollector)
                    val lDiv = lDivCollector.topDocs()
                    assertEquals(lDiv.totalHits.value().toInt(), kDiv.totalHits)
                    assertEquals(lDiv.scoreDocs.size, kDiv.scoreDocs.size)
                    for (i in lDiv.scoreDocs.indices) {
                        val ls = lDiv.scoreDocs[i] as LuceneDiversifiedTopDocsCollector.ScoreDocKey
                        assertEquals(ls.doc, kDiv.scoreDocs[i].docId)
                        assertEquals(ls.key, kDiv.scoreDocs[i].key)
                        assertEquals(ls.score.toDouble(), kDiv.scoreDocs[i].score, 1e-5)
                    }
                }
            }
        }
    }
}
