package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.Version
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.MultiReader
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.StandardDirectoryReader
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IndexCoreApisTest {
    private class SimpleLeaf(override val maxDoc: Int) : LeafReader() {
        override val numDocs: Int = maxDoc
        override val liveDocs = null
        override val fieldInfos: FieldInfos = FieldInfos.EMPTY
        override fun terms(field: String): Terms? = null
        override fun norms(field: String): NumericDocValues? = null
        override fun storedFields(): StoredFields = object : StoredFields { override fun document(docId: Int): StoredDocument = StoredDocument() }
        override fun close() {}
    }

    @Test
    fun testLeafMetaDataFieldInvertStateAndSortFieldProvider() {
        val meta = LeafMetaData(10, Version.LATEST, Sort(listOf(SortField.Numeric("ts"))), hasBlocks = true)
        assertEquals(10, meta.createdVersionMajor)
        assertTrue(meta.hasBlocks)

        val state = FieldInvertState(10, "body", IndexOptions.DOCS_AND_FREQS_AND_POSITIONS)
        state.recordToken(1, 0, 5, 1)
        state.recordToken(0, 0, 5, 2)
        assertEquals(2, state.getLength())
        assertEquals(1, state.getNumOverlap())
        assertEquals(2, state.getMaxTermFrequency())
        state.reset()
        assertEquals(0, state.getLength())

        val fields = listOf(
            SortField.Score(),
            SortField.Doc(reverse = true),
            SortField.Numeric("score", reverse = true, missingValue = -1L),
            SortField.DoubleField("weight", missingValue = 1.5),
            SortField.StringField("title", missingLast = true),
            SortField.Binary("bin", reverse = false, missingLast = true),
            SortField.LatLonDistance("geo", 43.6, -79.4),
            SortField.XYDistance("xy", 1f, 2f),
        )
        assertTrue("SortField" in SortFieldProvider.availableSortFieldProviders())
        val provider = SortFieldProvider.forName("SortField")
        for (sf in fields) {
            val out = ByteBuffersDataOutput()
            SortFieldProvider.write(sf, out)
            val roundTripped = provider.readSortField(out.toDataInput())
            assertEquals(sf, roundTripped)
        }
    }

    @Test
    fun testExitableReaderReaderManagerAndIndexSorters() {
        val dir = ByteArrayDirectory()
        var closed = 0
        val leaf1 = object : LeafReader() {
            override val maxDoc = 3
            override val numDocs = 3
            override val liveDocs = null
            override val fieldInfos = FieldInfos.EMPTY
            override fun terms(field: String): Terms? = null
            override fun norms(field: String): NumericDocValues? = null
            override fun storedFields(): StoredFields = object : StoredFields { override fun document(docId: Int): StoredDocument = StoredDocument() }
            override fun close() { closed++ }
        }
        val std = StandardDirectoryReader(dir, listOf(leaf1), version = 1L)
        val exitable = ExitableDirectoryReader.wrap(std, QueryTimeout { false })
        assertEquals(3, exitable.maxDoc)

        val rm = ReaderManager(StandardDirectoryReader(dir, listOf(SimpleLeaf(2)), version = 2L))
        val acquired = rm.acquire()
        assertEquals(2, acquired.maxDoc)
        assertFalse(rm.maybeRefresh())
        rm.release(acquired)
        rm.close()

        val intSorter = IndexSorter.IntSorter("SortField", missingValue = Int.MAX_VALUE, reverse = false) {
            intArrayOf(30, 10, 20)
        }
        val cmp = intSorter.getDocComparator(leaf1, 3)
        assertTrue(cmp.compare(1, 2) < 0)
        assertTrue(cmp.compare(2, 0) < 0)

        val strSorter = IndexSorter.StringSorter("SortField", missingLast = true, reverse = false) {
            arrayOf("b", null, "a")
        }
        val sCmp = strSorter.getDocComparator(leaf1, 3)
        assertTrue(sCmp.compare(2, 0) < 0)
        assertTrue(sCmp.compare(0, 1) < 0)
        assertNotNull(strSorter.getProviderName())

        val numLeafHigh = object : LeafReader() {
            override val maxDoc = 1
            override val numDocs = 1
            override val liveDocs = null
            override val fieldInfos = FieldInfos.EMPTY
            override fun terms(field: String): Terms? = null
            override fun norms(field: String): NumericDocValues? = null
            override fun numericDocValues(field: String): NumericDocValues? = object : NumericDocValues() {
                var d = -1
                override fun docID() = d
                override fun nextDoc(): Int {
                    d = if (d < 0) 0 else NO_MORE_DOCS
                    return d
                }
                override fun advance(target: Int) = slowAdvance(target)
                override fun advanceExact(target: Int): Boolean {
                    d = target
                    return target == 0
                }
                override fun cost() = 1L
                override fun longValue() = 100L
            }
            override fun storedFields(): StoredFields = object : StoredFields { override fun document(docId: Int): StoredDocument = StoredDocument() }
            override fun close() {}
        }
        val numLeafLow = object : LeafReader() {
            override val maxDoc = 1
            override val numDocs = 1
            override val liveDocs = null
            override val fieldInfos = FieldInfos.EMPTY
            override fun terms(field: String): Terms? = null
            override fun norms(field: String): NumericDocValues? = null
            override fun numericDocValues(field: String): NumericDocValues? = object : NumericDocValues() {
                var d = -1
                override fun docID() = d
                override fun nextDoc(): Int {
                    d = if (d < 0) 0 else NO_MORE_DOCS
                    return d
                }
                override fun advance(target: Int) = slowAdvance(target)
                override fun advanceExact(target: Int): Boolean {
                    d = target
                    return target == 0
                }
                override fun cost() = 1L
                override fun longValue() = 10L
            }
            override fun storedFields(): StoredFields = object : StoredFields { override fun document(docId: Int): StoredDocument = StoredDocument() }
            override fun close() {}
        }
        val multi = MultiReader(
            listOf(
                object : IndexReader() {
                    override fun leaves() = listOf(LeafReaderContext(numLeafHigh, 0, 0))
                    override fun doClose() {}
                },
                object : IndexReader() {
                    override fun leaves() = listOf(LeafReaderContext(numLeafLow, 0, 0))
                    override fun doClose() {}
                },
            ),
            closeSubReaders = false,
        )
        val reordered = SegmentOrder.fromSort(Sort(listOf(SortField.Numeric("ts")))).reorder(multi)
        assertEquals(2, reordered.leaves().size)
        val firstNdv = reordered.leaves()[0].reader.numericDocValues("ts")!!
        firstNdv.nextDoc()
        assertEquals(10L, firstNdv.longValue())
    }
}
