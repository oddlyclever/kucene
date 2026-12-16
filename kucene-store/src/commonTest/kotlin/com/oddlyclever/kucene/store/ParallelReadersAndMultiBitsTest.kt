package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.MultiBits
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.ParallelCompositeReader
import com.oddlyclever.kucene.store.index.ParallelLeafReader
import com.oddlyclever.kucene.store.index.ReaderUtil
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.Terms
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParallelReadersAndMultiBitsTest {

    private class FakeLeafReader(
        override val maxDoc: Int,
        override val liveDocs: Bits?,
        private val fields: List<String>,
        private val storedText: String,
    ) : LeafReader() {
        var closed: Boolean = false
        override val numDocs: Int
            get() = if (liveDocs == null) maxDoc else (0 until maxDoc).count { liveDocs.get(it) }
        override val fieldInfos: FieldInfos = FieldInfos(
            fields.mapIndexed { idx, name -> FieldInfo(name = name, number = idx, indexOptions = IndexOptions.DOCS) },
        )
        override fun terms(field: String): Terms? = null
        override fun norms(field: String): NumericDocValues? = null
        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument =
                StoredDocument(fields.map { StoredFieldEntry(it, StoredValue.Text("$storedText:$docId")) })
        }
        override fun close() {
            closed = true
        }
    }

    private fun wrapIndexReader(vararg leaves: LeafReader): IndexReader = object : IndexReader() {
        private val ctxs = buildList {
            var base = 0
            leaves.forEachIndexed { ord, r ->
                add(LeafReaderContext(r, ord, base))
                base += r.maxDoc
            }
        }
        override fun leaves(): List<LeafReaderContext> = ctxs
        override fun doClose() {
            leaves.forEach { it.close() }
        }
    }

    @Test
    fun readerUtilAndMultiBitsResolveMultiLeafLiveDocs() {
        val starts = intArrayOf(0, 0, 5, 5, 10)
        assertEquals(1, ReaderUtil.subIndex(0, starts))
        assertEquals(1, ReaderUtil.subIndex(4, starts))
        assertEquals(3, ReaderUtil.subIndex(5, starts))
        assertEquals(4, ReaderUtil.subIndex(10, starts))

        val noDelReader = wrapIndexReader(
            FakeLeafReader(3, null, listOf("a"), "s0"),
            FakeLeafReader(2, null, listOf("a"), "s1"),
        )
        assertNull(MultiBits.getLiveDocs(noDelReader))

        val leaf1Live = FixedBitSet(3).apply { set(0); set(2) } // doc 1 deleted
        val delReader = wrapIndexReader(
            FakeLeafReader(2, null, listOf("a"), "s0"),
            FakeLeafReader(3, leaf1Live, listOf("a"), "s1"),
        )
        val multiBits = assertNotNull(MultiBits.getLiveDocs(delReader))
        assertEquals(5, multiBits.length)
        assertTrue(multiBits.get(0))
        assertTrue(multiBits.get(1))
        assertTrue(multiBits.get(2))
        assertFalse(multiBits.get(3)) // global 3 -> local 1 in leaf 1 (deleted)
        assertTrue(multiBits.get(4))
        assertEquals(1, ReaderUtil.subIndex(3, delReader.leaves()))
    }

    @Test
    fun parallelLeafAndCompositeReadersMergeStoredFieldsAndValidateAlignment() {
        val lA = FakeLeafReader(3, null, listOf("f1", "shared"), "A")
        val lB = FakeLeafReader(3, null, listOf("f2", "shared"), "B")
        val pLeaf = ParallelLeafReader(true, lA, lB)
        assertEquals(listOf("f1", "shared", "f2"), pLeaf.fieldInfos.infos.map { it.name })
        val doc1 = pLeaf.storedFields().document(1)
        assertEquals("A:1", doc1.get("f1"))
        assertEquals("B:1", doc1.get("f2"))
        pLeaf.close()
        assertTrue(lA.closed && lB.closed)

        val lMismatch = FakeLeafReader(4, null, listOf("f3"), "C")
        assertFailsWith<IllegalArgumentException> {
            ParallelLeafReader(FakeLeafReader(3, null, listOf("f1"), "A"), lMismatch)
        }
        assertFailsWith<IllegalArgumentException> {
            ParallelLeafReader(closeSubReaders = false, readers = emptyList(), storedFieldsReaders = listOf(lMismatch))
        }

        val cA = wrapIndexReader(FakeLeafReader(2, null, listOf("a"), "CA0"), FakeLeafReader(2, null, listOf("a"), "CA1"))
        val cB = wrapIndexReader(FakeLeafReader(2, null, listOf("b"), "CB0"), FakeLeafReader(2, null, listOf("b"), "CB1"))
        val pComp = ParallelCompositeReader(cA, cB)
        assertEquals(4, pComp.maxDoc)
        assertEquals(2, pComp.leaves().size)
        assertEquals("CB1:1", pComp.storedFields().document(3).get("b"))
        pComp.close()

        val cBadLeaves = wrapIndexReader(FakeLeafReader(4, null, listOf("c"), "C"))
        assertFailsWith<IllegalArgumentException> {
            ParallelCompositeReader(cA, cBadLeaves)
        }
    }
}
