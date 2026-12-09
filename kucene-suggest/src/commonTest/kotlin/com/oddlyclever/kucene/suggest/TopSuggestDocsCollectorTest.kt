package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.CollectionTerminatedException
import com.oddlyclever.kucene.ScoreMode
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TopSuggestDocsCollectorTest {

    private class DummyLeafReader(override val maxDoc: Int) : LeafReader() {
        override val numDocs: Int get() = maxDoc
        override val liveDocs: Bits? get() = null
        override val fieldInfos: FieldInfos get() = FieldInfos.EMPTY
        override fun terms(field: String): Terms? = null
        override fun norms(field: String): NumericDocValues? = null
        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument = StoredDocument()
        }
        override fun close() {}
    }

    @Test
    fun topSuggestDocsCollectorDeduplicatesAndTerminatesOnOverflow() {
        assertFailsWith<IllegalArgumentException> { TopSuggestDocsCollector(0, false) }

        val producer = object : BitsProducer() {
            override fun getBits(context: LeafReaderContext): Bits = Bits.MatchAllBits(context.reader.maxDoc)
        }
        val leaf1 = LeafReaderContext(DummyLeafReader(4), ord = 0, docBase = 0)
        val leaf2 = LeafReaderContext(DummyLeafReader(4), ord = 1, docBase = 10)
        assertTrue(producer.getBits(leaf1).get(2))

        val col = TopSuggestDocsCollector(num = 2, skipDuplicates = true)
        assertEquals(2, col.getCountToCollect())
        assertEquals(ScoreMode.COMPLETE, col.scoreMode())

        val lc1 = col.getLeafCollector(leaf1) as TopSuggestDocsCollector
        lc1.collect(0, "kotlin", "ctx1", 10f)
        lc1.collect(1, "lucene", "ctx2", 8f)
        // Lower score than both existing -> throws CollectionTerminatedException
        assertFailsWith<CollectionTerminatedException> {
            lc1.collect(2, "search", null, 5f)
        }
        col.finish()

        val lc2 = col.getLeafCollector(leaf2) as TopSuggestDocsCollector
        lc2.collect(0, "kotlin", "ctx3", 9f) // duplicate surface key with doc 0, lower score
        lc2.collect(1, "kucene", null, 12f) // becomes #1 overall
        col.finish()

        val top = col.get()
        assertEquals(2L, top.totalHits)
        assertEquals(listOf("kucene" to 11, "kotlin" to 0), top.scoreLookupDocs.map { it.key to it.doc })

        // collect(Int) is a safe no-op
        col.collect(0)
        assertFalse(TopSuggestDocsCollector(2, false).get().scoreLookupDocs.isNotEmpty())
    }

    @Test
    fun suggestIndexSearcherWorksWithTopSuggestDocsCollector() {
        val searcher = SuggestIndexSearcher().apply {
            addDocument(SuggestField("suggest", "apple pie", 10))
            addDocument(SuggestField("suggest", "apple pie", 6))
            addDocument(SuggestField("suggest", "apple tart", 8))
            addDocument(SuggestField("suggest", "apricot jam", 12))
        }
        val query = PrefixCompletionQuery(searcher.indexAnalyzer, "suggest", "apple")

        val expected = searcher.suggest(query, num = 2, skipDuplicates = true)
        val collector = TopSuggestDocsCollector(num = 2, skipDuplicates = true)
        searcher.suggest(query, collector)
        val actual = collector.get()

        assertEquals(expected.totalHits, actual.totalHits)
        assertEquals(
            expected.scoreLookupDocs.map { Triple(it.doc, it.key, it.score) },
            actual.scoreLookupDocs.map { Triple(it.doc, it.key, it.score) },
        )
    }
}
