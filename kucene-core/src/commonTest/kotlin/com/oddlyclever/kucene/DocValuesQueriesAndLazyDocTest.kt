package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocValuesQueriesAndLazyDocTest {
    private fun docIds(index: InMemoryIndex, query: Query): Set<String> {
        val searcher = IndexSearcher(index.asReader())
        return searcher.search(query, 20).scoreDocs.map { searcher.storedDocument(it.docId).get("id")!! }.toSet()
    }

    @Test
    fun sortedNumericDocValuesSetMatchesSingleAndMultiValuedFields() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StringField("id", "d0"),
                NumericDocValuesField("single", 10L),
                SortedNumericDocValuesField("multi", 5L),
                SortedNumericDocValuesField("multi", 15L),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d1"),
                NumericDocValuesField("single", 20L),
                SortedNumericDocValuesField("multi", 25L),
                SortedNumericDocValuesField("multi", 30L),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d2"),
                NumericDocValuesField("single", 35L),
            ),
        )

        assertEquals(setOf("d0", "d2"), docIds(index, SortedNumericDocValuesSetQuery("single", 10L, 35L, 99L)))
        assertEquals(setOf("d0", "d1"), docIds(index, SortedNumericDocValuesSetQuery("multi", 15L, 25L)))
        assertTrue(docIds(index, SortedNumericDocValuesSetQuery("single")).isEmpty())
        assertTrue(docIds(index, SortedNumericDocValuesSetQuery("missing", 10L)).isEmpty())

        val searcher = IndexSearcher(index.asReader())
        val matchExp = searcher.explain(SortedNumericDocValuesSetQuery("multi", 15L), 0)
        val missExp = searcher.explain(SortedNumericDocValuesSetQuery("multi", 15L), 2)
        assertTrue(matchExp.isMatch)
        assertEquals(1.0, matchExp.value)
        assertFalse(missExp.isMatch)
    }

    @Test
    fun sortedDocValuesSetMatchesStringDocValues() {
        val index = InMemoryIndex()
        index.addDocument(Document.of(StringField("id", "d0"), SortedDocValuesField("cat", "alpha")))
        index.addDocument(Document.of(StringField("id", "d1"), SortedDocValuesField("cat", "beta")))
        index.addDocument(Document.of(StringField("id", "d2"), SortedDocValuesField("cat", "gamma")))
        index.addDocument(Document.of(StringField("id", "d3")))

        assertEquals(setOf("d0", "d2"), docIds(index, SortedDocValuesSetQuery("cat", "gamma", "alpha", "delta")))
        assertTrue(docIds(index, SortedDocValuesSetQuery("cat")).isEmpty())
        assertTrue(docIds(index, SortedDocValuesSetQuery("missing", "alpha")).isEmpty())
    }

    @Test
    fun binaryRangeFieldRangeQuerySupportsAllTypesAndRelations() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StringField("id", "d0"),
                RangeDocValuesField.longs("lr", 10L, 20L),
                RangeDocValuesField.ints("ir", intArrayOf(0, 0), intArrayOf(10, 10)),
                RangeDocValuesField.doubles("dr", -1.5, 2.5),
                RangeDocValuesField.floats("fr", 1.0f, 4.0f),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d1"),
                RangeDocValuesField.longs("lr", 15L, 30L),
                RangeDocValuesField.ints("ir", intArrayOf(5, 5), intArrayOf(15, 15)),
                RangeDocValuesField.doubles("dr", 3.0, 5.0),
                RangeDocValuesField.floats("fr", 3.5f, 8.0f),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d2"),
                RangeDocValuesField.longs("lr", 12L, 18L),
                RangeDocValuesField.ints("ir", intArrayOf(2, 2), intArrayOf(4, 4)),
                RangeDocValuesField.doubles("dr", -10.0, 10.0),
                RangeDocValuesField.floats("fr", 10.0f, 12.0f),
            ),
        )

        assertEquals(setOf("d0", "d2"), docIds(index, RangeDocValuesField.newSlowIntersectsQuery("lr", 10L, 14L)))
        assertEquals(
            setOf("d2"),
            docIds(
                index,
                RangeDocValuesField.newSlowRangeQuery("lr", RangeEncoding.longs(longArrayOf(10L), longArrayOf(19L)), 8, RangeRelation.Within),
            ),
        )
        assertEquals(
            setOf("d0", "d2"),
            docIds(
                index,
                RangeDocValuesField.newSlowRangeQuery("lr", RangeEncoding.longs(longArrayOf(13L), longArrayOf(16L)), 8, RangeRelation.Contains),
            ),
        )
        assertEquals(
            setOf("d0", "d1"),
            docIds(index, RangeDocValuesField.newSlowIntersectsQuery("ir", intArrayOf(8, 8), intArrayOf(12, 12))),
        )
        assertEquals(setOf("d0", "d2"), docIds(index, RangeDocValuesField.newSlowIntersectsQuery("dr", -0.5, 1.0)))
        assertEquals(setOf("d0", "d1"), docIds(index, RangeDocValuesField.newSlowIntersectsQuery("fr", 3.5f, 4.5f)))
    }

    @Test
    fun lazyDocumentDefersAndCoalescesStoredFieldLoads() {
        var reads = 0
        val storedDoc = StoredDocument(
            listOf(
                StoredFieldEntry("title", StoredValue.Text("Kucene Search")),
                StoredFieldEntry("tag", StoredValue.Text("kmp")),
                StoredFieldEntry("tag", StoredValue.Text("lucene")),
                StoredFieldEntry("count", StoredValue.IntVal(42)),
                StoredFieldEntry("raw", StoredValue.Binary(byteArrayOf(1, 2, 3))),
                StoredFieldEntry("ignored", StoredValue.Text("never-touched")),
            ),
        )
        val countingStoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument {
                reads++
                return storedDoc
            }
        }

        val lazy = LazyDocument(countingStoredFields, 0)
        val title = lazy.getField("title")
        val tag0 = lazy.getField("tag")
        val tag1 = lazy.getField("tag")
        val count = lazy.getField("count")
        val raw = lazy.getField("raw")

        assertEquals(0, reads)
        assertFalse(title.hasBeenLoaded())
        assertFalse(tag0.hasBeenLoaded())

        assertEquals("Kucene Search", title.stringValue())
        assertEquals(1, reads)
        assertTrue(title.hasBeenLoaded())
        assertFalse(count.hasBeenLoaded())

        assertEquals("kmp", tag0.stringValue())
        assertEquals("lucene", tag1.stringValue())
        assertEquals(42, count.numericValue())
        assertEquals("42", count.stringValue())
        assertContentEquals(byteArrayOf(1, 2, 3), raw.binaryValue())
        assertNull(raw.stringValue())
        assertNull(title.numericValue())
        assertEquals(1, reads)

        val materialized = lazy.getDocument()
        assertEquals(1, reads)
        assertEquals(listOf("title", "tag", "tag", "count", "raw"), materialized.fields.map { it.name })

        // Requesting another field after loading invalidates cachedDoc and reloads on next access.
        val extra = lazy.getField("ignored")
        assertFalse(extra.hasBeenLoaded())
        assertEquals("never-touched", extra.stringValue())
        assertEquals(2, reads)

        // Requesting more occurrences than exist fails when materialized.
        val overflowLazy = LazyDocument(countingStoredFields, 0)
        overflowLazy.getField("title")
        val secondTitle = overflowLazy.getField("title")
        assertFailsWith<IllegalStateException> { secondTitle.stringValue() }
    }
}
