package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DefaultSortedSetDocValuesReaderState as KuceneDefaultSortedSetState
import com.oddlyclever.kucene.FacetResult as KuceneFacetResult
import com.oddlyclever.kucene.FacetUtils as KuceneFacetUtils
import com.oddlyclever.kucene.FacetsCollectorManager as KuceneFacetsCollectorManager
import com.oddlyclever.kucene.FacetsConfig as KuceneFacetsConfig
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.LabelAndValue as KuceneLabelAndValue
import com.oddlyclever.kucene.QueryBitSetProducer as KuceneQueryBitSetProducer
import com.oddlyclever.kucene.SortedSetDocValuesFacetCounts as KuceneSortedSetDocValuesFacetCounts
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.store.MMapDirectory
import com.oddlyclever.kucene.store.index.DocIdSetIterator as KuceneDocIdSetIterator
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.facet.FacetResult as LuceneFacetResult
import org.apache.lucene.facet.FacetUtils as LuceneFacetUtils
import org.apache.lucene.facet.FacetsCollectorManager as LuceneFacetsCollectorManager
import org.apache.lucene.facet.FacetsConfig as LuceneFacetsConfig
import org.apache.lucene.facet.sortedset.DefaultSortedSetDocValuesReaderState as LuceneDefaultSortedSetState
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetCounts as LuceneSortedSetDocValuesFacetCounts
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.join.QueryBitSetProducer as LuceneQueryBitSetProducer
import org.apache.lucene.store.FSDirectory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LuceneSortedSetStateAndBitSetProducerParityTest {

    private fun buildMultiSegmentFixture(dir: Path, lConfig: LuceneFacetsConfig) {
        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                // Segment 1: has blocks + deleted doc + mixed flat/hierarchical facets
                fun addSeg1Doc(id: String, role: String, color: String, date: List<String>, tags: List<String>) {
                    val d = Document()
                    d.add(StringField("id", id, Field.Store.YES))
                    d.add(StringField("role", role, Field.Store.NO))
                    d.add(SortedSetDocValuesFacetField("color", color))
                    d.add(SortedSetDocValuesFacetField("date", *date.toTypedArray()))
                    for (t in tags) d.add(SortedSetDocValuesFacetField("tag", t))
                    writer.addDocument(lConfig.build(d))
                }
                addSeg1Doc("d0", "child", "red", listOf("2024", "01"), listOf("fast", "sale"))
                addSeg1Doc("d1", "child_del", "green", listOf("2024", "06"), listOf("fast"))
                addSeg1Doc("d2", "parent", "blue", listOf("2025", "10"), listOf("new"))
                writer.commit()

                // Segment 2: contains NO "parent" docs (tests null bitset per segment)
                fun addSeg2Doc(id: String, role: String, color: String, date: List<String>, tags: List<String>) {
                    val d = Document()
                    d.add(StringField("id", id, Field.Store.YES))
                    d.add(StringField("role", role, Field.Store.NO))
                    d.add(SortedSetDocValuesFacetField("color", color))
                    d.add(SortedSetDocValuesFacetField("date", *date.toTypedArray()))
                    for (t in tags) d.add(SortedSetDocValuesFacetField("tag", t))
                    writer.addDocument(lConfig.build(d))
                }
                addSeg2Doc("d3", "child", "blue", listOf("2024", "06"), listOf("eco"))
                addSeg2Doc("d4", "child", "yellow", listOf("2024", "01"), listOf("sale"))
                writer.commit()

                writer.deleteDocuments(Term("id", "d1"))
                writer.commit()
            }
        }
    }

    @Test
    fun readerStateFacetUtilsAndQueryBitSetProducerMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_ssdv_state_parity")
        try {
            val lConfig = LuceneFacetsConfig().apply {
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
            }
            val kConfig = KuceneFacetsConfig().apply {
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
            }

            buildMultiSegmentFixture(dir, lConfig)

            val lSize: Int
            val lDims: Set<String>
            val lColorRange: List<String>
            val lDateTopOrds: List<String>
            val lDateChildOrds: List<String>
            val lAllColor: LuceneFacetResult?
            val lAllDate: LuceneFacetResult?
            val lChildFacet: LuceneFacetResult?
            val lLiveDocsByLeaf: List<List<Int>>
            val lParentBitsByLeaf: List<List<Int>?>

            FSDirectory.open(dir).use { luceneDir ->
                DirectoryReader.open(luceneDir).use { lReader ->
                    val lState = LuceneDefaultSortedSetState(lReader, lConfig)
                    val lSearcher = LuceneIndexSearcher(lReader)
                    val lDv = lState.docValues

                    lSize = lState.size
                    lDims = lState.dims.toSet()
                    lColorRange = buildList {
                        val it = lState.getOrdRange("color").iterator()
                        while (it.hasNext()) add(lDv.lookupOrd(it.nextInt().toLong()).utf8ToString())
                    }
                    val lTree = lState.getDimTree("date")
                    lDateTopOrds = buildList {
                        val it = lTree.iterator()
                        while (it.hasNext()) add(lDv.lookupOrd(it.nextInt().toLong()).utf8ToString())
                    }
                    val firstYearOrd = lTree.iterator().nextInt()
                    lDateChildOrds = buildList {
                        val it = lTree.iterator(firstYearOrd)
                        while (it.hasNext()) add(lDv.lookupOrd(it.nextInt().toLong()).utf8ToString())
                    }

                    val lAllCounts = LuceneSortedSetDocValuesFacetCounts(lState)
                    lAllColor = lAllCounts.getTopChildren(10, "color")
                    lAllDate = lAllCounts.getTopChildren(10, "date")

                    val lFc = lSearcher.search(LuceneTermQuery(Term("role", "child")), LuceneFacetsCollectorManager())
                    lChildFacet = LuceneSortedSetDocValuesFacetCounts(lState, lFc).getAllChildren("date", "2024")

                    lLiveDocsByLeaf = lReader.leaves().map { ctx ->
                        val allIt = LuceneDocIdSetIterator.all(ctx.reader().maxDoc())
                        val live = ctx.reader().liveDocs
                        val disi = if (live != null) LuceneFacetUtils.liveDocsDISI(allIt, live) else allIt
                        buildList {
                            while (disi.nextDoc() != LuceneDocIdSetIterator.NO_MORE_DOCS) add(disi.docID())
                        }
                    }

                    val lProducer = LuceneQueryBitSetProducer(LuceneTermQuery(Term("role", "parent")))
                    lParentBitsByLeaf = lReader.leaves().map { ctx ->
                        val bs = lProducer.getBitSet(ctx)
                        bs?.let { bitSet ->
                            (0 until ctx.reader().maxDoc()).filter { bitSet.get(it) }
                        }
                    }
                }
            }

            Lucene10IndexReader.open(MMapDirectory(dir)).use { kBase ->
                val kReader = kBase.asStoreReader()
                val kState = KuceneDefaultSortedSetState(kReader, kConfig)
                val kSearcher = KuceneIndexSearcher(kReader)

                assertEquals(lSize, kState.getSize())
                assertEquals(lDims, kState.getDims().toSet())

                val kColorOrds = buildList {
                    val it = assertNotNull(kState.getOrdRange("color")).iterator()
                    while (it.hasNext()) add(kState.lookupOrd(it.nextInt()))
                }
                assertEquals(lColorRange, kColorOrds)

                val kTree = assertNotNull(kState.getDimTree("date"))
                val kDateTopOrds = buildList {
                    val it = kTree.iterator()
                    while (it.hasNext()) add(kState.lookupOrd(it.nextInt()))
                }
                assertEquals(lDateTopOrds, kDateTopOrds)

                val kFirstYearOrd = kTree.iterator().nextInt()
                val kDateChildOrds = buildList {
                    val it = kTree.iterator(kFirstYearOrd)
                    while (it.hasNext()) add(kState.lookupOrd(it.nextInt()))
                }
                assertEquals(lDateChildOrds, kDateChildOrds)

                val kAllCounts = KuceneSortedSetDocValuesFacetCounts(kState)
                assertFacetEquals(lAllColor, kAllCounts.topChildren(10, "color"))
                assertFacetEquals(lAllDate, kAllCounts.topChildren(10, "date"))

                val kFc = kSearcher.search(KuceneTermQuery("role", "child"), KuceneFacetsCollectorManager())
                assertFacetEquals(lChildFacet, KuceneSortedSetDocValuesFacetCounts(kState, kFc).allChildren("date", "2024"))

                val kLiveDocsByLeaf = kReader.leaves().map { ctx ->
                    val maxDoc = ctx.reader.maxDoc
                    val allIt = object : KuceneDocIdSetIterator() {
                        private var doc = -1
                        override fun docID(): Int = doc
                        override fun nextDoc(): Int {
                            doc = if (doc + 1 < maxDoc) doc + 1 else NO_MORE_DOCS
                            return doc
                        }

                        override fun advance(target: Int): Int {
                            doc = if (target < maxDoc) target else NO_MORE_DOCS
                            return doc
                        }

                        override fun cost(): Long = maxDoc.toLong()
                    }
                    val disi = KuceneFacetUtils.liveDocsDISI(allIt, ctx.reader.liveDocs)
                    buildList {
                        while (disi.nextDoc() != KuceneDocIdSetIterator.NO_MORE_DOCS) add(disi.docID())
                    }
                }
                assertEquals(lLiveDocsByLeaf, kLiveDocsByLeaf)

                val kProducer = KuceneQueryBitSetProducer(KuceneTermQuery("role", "parent"))
                val kParentBitsByLeaf = kReader.leaves().map { ctx ->
                    val bs = kProducer.getBitSet(ctx)
                    bs?.let { bitSet ->
                        (0 until ctx.reader.maxDoc).filter { bitSet.get(it) }
                    }
                }
                assertEquals(lParentBitsByLeaf, kParentBitsByLeaf)
                assertNull(kParentBitsByLeaf[1])
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun assertFacetEquals(expected: LuceneFacetResult?, actual: KuceneFacetResult?) {
        if (expected == null) {
            assertNull(actual)
            return
        }
        assertNotNull(actual)
        assertEquals(expected.dim, actual.dim)
        assertEquals(expected.value.toInt(), actual.value)
        assertEquals(expected.childCount, actual.childCount)
        assertEquals(
            expected.labelValues.map { KuceneLabelAndValue(it.label, it.value.toInt()) },
            actual.labelValues,
        )
    }
}
