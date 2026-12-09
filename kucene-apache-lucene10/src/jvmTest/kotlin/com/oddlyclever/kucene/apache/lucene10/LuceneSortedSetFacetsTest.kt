package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.facet.FacetsCollectorManager
import org.apache.lucene.facet.FacetsConfig
import org.apache.lucene.facet.sortedset.DefaultSortedSetDocValuesReaderState
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetCounts
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.TermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneSortedSetFacetsTest {
    private fun same(expected: org.apache.lucene.facet.FacetResult?, actual: FacetResult?) {
        if (expected == null) {
            assertEquals(null, actual)
            return
        }
        assertEquals(expected.dim, actual!!.dim)
        assertEquals(expected.value.toInt(), actual.value, "dim count of ${expected.dim}")
        assertEquals(expected.childCount, actual.childCount, "child count of ${expected.dim}")
        assertEquals(expected.labelValues.map { it.label to it.value.toInt() }, actual.labelValues.map { it.label to it.value })
    }

    @Test
    fun countsMatchLuceneOverLuceneAndKuceneWrittenIndexes() {
        val random = Random(8)
        val config = FacetsConfig().apply { setMultiValued("tag", true) }
        val colors = listOf("red", "green", "blue", "yellow", "black")
        val sizes = listOf("S", "M", "L", "XL")
        val tags = listOf("new", "sale", "eco", "gift", "limited", "a\u001Fb")
        val docs = List(800) { i ->
            Triple(colors[random.nextInt(colors.size)], sizes[random.nextInt(sizes.size)], tags.shuffled(random).take(random.nextInt(4)))
        }

        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(150)).use { w ->
            for ((i, d) in docs.withIndex()) w.addDocument(config.build(Document().apply {
                add(StringField("id", "$i", Field.Store.NO))
                add(StringField("parity", if (i % 2 == 0) "even" else "odd", Field.Store.NO))
                add(SortedSetDocValuesFacetField("color", d.first))
                add(SortedSetDocValuesFacetField("size", d.second))
                for (t in d.third) add(SortedSetDocValuesFacetField("tag", t))
            }))
            w.commit()
        }

        val kuceneWritten = ByteArrayDirectory()
        Lucene10IndexWriter(kuceneWritten, Lucene10IndexWriterConfig(maxBufferedDocs = 150)).use { w ->
            for ((i, d) in docs.withIndex()) w.addDocument(Lucene10Document(buildList {
                add(IndexableField.Indexed.keyword("id", "$i"))
                add(IndexableField.Indexed.keyword("parity", if (i % 2 == 0) "even" else "odd"))
                addAll(SortedSetFacetCounts.facetFields("color", d.first))
                addAll(SortedSetFacetCounts.facetFields("size", d.second))
                for (t in d.third) addAll(SortedSetFacetCounts.facetFields("tag", t))
            }))
            w.commit()
        }

        val fromLucene = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            fromLucene.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }

        DirectoryReader.open(lucene).use { lreader ->
            val state = DefaultSortedSetDocValuesReaderState(lreader, config)
            val all = SortedSetDocValuesFacetCounts(state)
            val searcher = IndexSearcher(lreader)
            val even = SortedSetDocValuesFacetCounts(state, searcher.search(TermQuery(org.apache.lucene.index.Term("parity", "even")), FacetsCollectorManager()))
            for (dir in listOf(fromLucene, kuceneWritten)) {
                Lucene10IndexReader.open(dir).use { reader ->
                    val ours = SortedSetFacetCounts(reader, multiValuedDims = setOf("tag"))
                    for (dim in listOf("color", "size", "tag")) same(all.getTopChildren(3, dim), ours.topChildren(3, dim))
                    assertEquals(all.getAllDims(10).map { it.dim }, ours.allDims(10).map { it.dim })
                    val evenDocs = reader.termQuery("parity", "even".encodeToByteArray(), n = Int.MAX_VALUE).map { it.doc }
                    val oursEven = SortedSetFacetCounts(reader, evenDocs, multiValuedDims = setOf("tag"))
                    for (dim in listOf("color", "size", "tag")) same(even.getTopChildren(10, dim), oursEven.topChildren(10, dim))
                }
            }
        }
    }
}
