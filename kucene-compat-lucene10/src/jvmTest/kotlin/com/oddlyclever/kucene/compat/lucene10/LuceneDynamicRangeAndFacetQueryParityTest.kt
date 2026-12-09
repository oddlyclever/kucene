package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.FacetQuery
import com.oddlyclever.kucene.FacetsConfig
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MultiFacetQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.facet.FacetField
import org.apache.lucene.facet.FacetQuery as LuceneFacetQuery
import org.apache.lucene.facet.FacetsConfig as LuceneFacetsConfig
import org.apache.lucene.facet.MultiFacetQuery as LuceneMultiFacetQuery
import org.apache.lucene.facet.range.DynamicRangeUtil as LuceneDynamicRangeUtil
import org.apache.lucene.facet.sortedset.DefaultSortedSetDocValuesReaderState
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetField
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyWriter
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneDynamicRangeAndFacetQueryParityTest {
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
    fun dynamicRangeUtilAndFacetQueriesMatchLucene10() {
        // 1. DynamicRangeUtil.computeDynamicNumericRanges exact parity
        val lValues = longArrayOf(100, 10, 50, 20, 20, 75, 10, 200)
        val lWeights = longArrayOf(15, 5, 25, 10, 30, 5, 5, 5)
        val kValues = lValues.copyOf()
        val kWeights = lWeights.copyOf()
        val lTotal = lWeights.sum()
        val lBuckets = LuceneDynamicRangeUtil.computeDynamicNumericRanges(lValues, lWeights, lValues.size, lTotal, 3)
        val kBuckets = com.oddlyclever.kucene.DynamicRangeUtil.computeDynamicNumericRanges(kValues, kWeights, kValues.size, lTotal, 3)
        assertEquals(lBuckets.size, kBuckets.size)
        for (i in lBuckets.indices) {
            assertEquals(lBuckets[i].count(), kBuckets[i].count)
            assertEquals(lBuckets[i].weight(), kBuckets[i].weight)
            assertEquals(lBuckets[i].min(), kBuckets[i].min)
            assertEquals(lBuckets[i].max(), kBuckets[i].max)
            assertEquals(lBuckets[i].centroid(), kBuckets[i].centroid)
        }

        // 2. FacetQuery & MultiFacetQuery over an on-disk Lucene 10 index
        val indexDir = ByteBuffersDirectory()
        val taxoDir = ByteBuffersDirectory()
        val lCfg = LuceneFacetsConfig().apply {
            setHierarchical("Category", true)
            setIndexFieldName("Category", "\$facets_cat")
        }
        val kCfg = FacetsConfig().apply {
            setHierarchical("Category", true)
            setIndexFieldName("Category", "\$facets_cat")
        }
        DirectoryTaxonomyWriter(taxoDir).use { taxoWriter ->
            IndexWriter(indexDir, IndexWriterConfig()).use { iw ->
                fun add(id: String, price: Long, w: Long, vararg cat: String) {
                    val d = Document().apply {
                        add(StringField("id", id, Field.Store.YES))
                        add(NumericDocValuesField("price", price))
                        add(NumericDocValuesField("weight", w))
                        add(FacetField("Category", *cat))
                        add(SortedSetDocValuesFacetField("Region", cat.first()))
                    }
                    iw.addDocument(lCfg.build(taxoWriter, d))
                }
                add("0", 10L, 4L, "Electronics", "Audio")
                add("1", 25L, 6L, "Books", "SciFi")
                add("2", 40L, 10L, "Electronics", "Cameras")
                add("3", 50L, 5L, "Books", "History")
            }
        }

        val byteDir = copyToByteArrayDir(indexDir)
        DirectoryReader.open(indexDir).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(byteDir).asStoreReader().use { kr ->
                val ks = IndexSearcher(kr)

                val fqL = LuceneFacetQuery(lCfg, "Category", "Electronics", "Audio")
                val fqK = FacetQuery(kCfg, "Category", "Electronics", "Audio")
                assertEquals(
                    ls.search(fqL, 10).scoreDocs.map { lr.storedFields().document(it.doc).get("id") }.toSet(),
                    ks.search(fqK, 10).scoreDocs.map { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value }.toSet(),
                )

                val mfqL = LuceneMultiFacetQuery(lCfg, "Category", arrayOf("Books", "SciFi"), arrayOf("Books", "History"))
                val mfqK = MultiFacetQuery(kCfg, "Category", listOf("Books", "SciFi"), listOf("Books", "History"))
                assertEquals(
                    ls.search(mfqL, 10).scoreDocs.map { lr.storedFields().document(it.doc).get("id") }.toSet(),
                    ks.search(mfqK, 10).scoreDocs.map { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value }.toSet(),
                )

                // Verify DynamicRangeUtil.computeDynamicRanges over the Lucene 10 reader
                val dyn = com.oddlyclever.kucene.DynamicRangeUtil.computeDynamicRanges(
                    searcher = ks,
                    query = com.oddlyclever.kucene.MatchAllDocsQuery,
                    fieldValueSource = DoubleValuesSource.fromLongField("price"),
                    weightValueSource = DoubleValuesSource.fromLongField("weight"),
                    topN = 2,
                )
                val refL = LuceneDynamicRangeUtil.computeDynamicNumericRanges(
                    longArrayOf(10L, 25L, 40L, 50L),
                    longArrayOf(4L, 6L, 10L, 5L),
                    4,
                    25L,
                    2,
                )
                assertEquals(refL.size, dyn.size)
                for (i in refL.indices) {
                    assertEquals(refL[i].count(), dyn[i].count)
                    assertEquals(refL[i].weight(), dyn[i].weight)
                    assertEquals(refL[i].min(), dyn[i].min)
                    assertEquals(refL[i].max(), dyn[i].max)
                    assertEquals(refL[i].centroid(), dyn[i].centroid)
                }
            }
        }
    }
}
