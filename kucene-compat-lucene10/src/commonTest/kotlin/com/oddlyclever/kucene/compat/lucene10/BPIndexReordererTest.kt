package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReader
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BPIndexReordererTest {

    private fun sumLogGap(leaf: LeafReader, field: String): Double {
        val terms = leaf.terms(field) ?: return 0.0
        val te = terms.iterator()
        var total = 0.0
        while (te.next() != null) {
            val pe = te.postings()
            var prev = -1
            while (true) {
                val doc = pe.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                if (prev >= 0) {
                    total += ln((doc - prev).toDouble()) / ln(2.0)
                }
                prev = doc
            }
        }
        return total
    }

    @Test
    fun clustersDisjointTermGroupsAndReducesLogGap() {
        val input = ByteArrayDirectory()
        val clusterTerms = listOf(
            listOf("alpha", "apricot", "amber"),
            listOf("beta", "berry", "bronze"),
            listOf("gamma", "grape", "gold"),
            listOf("delta", "date", "diamond"),
        )
        val assignment = IntArray(64) { it / 16 }.apply {
            var state = 1234567L
            for (i in size - 1 downTo 1) {
                state = (state * 6364136223846793005L + 1442695040888963407L)
                val j = ((state ushr 32) and 0x7FFFFFFFL).toInt() % (i + 1)
                val tmp = this[i]
                this[i] = this[j]
                this[j] = tmp
            }
        }
        Lucene10IndexWriter(input).use { w ->
            for (i in 0 until 64) {
                val c = clusterTerms[assignment[i]]
                val tokens = c.mapIndexed { pos, t -> TokenOccurrence(t.encodeToByteArray(), pos) }
                w.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.Indexed.keyword("id", "d$i"),
                            IndexableField.Stored("id", StoredValue.Text("d$i")),
                            IndexableField.Indexed("body", tokens),
                            IndexableField.DocValue.numeric("cluster", assignment[i].toLong()),
                        ),
                    ),
                )
            }
            w.commit()
        }

        val reorderer = BPIndexReorderer().apply {
            setMinDocFreq(2)
            setMinPartitionSize(4)
            setMaxIters(20)
            setFields(setOf("body"))
        }

        Lucene10IndexReader.open(input).use { reader ->
            val leaf = Lucene10LeafReader(reader.segments.single())
            val docMap = reorderer.computeDocMap(leaf)
            assertEquals(64, docMap.size)
            val seenOld = HashSet<Int>(64)
            for (newDoc in 0 until docMap.size) {
                val oldDoc = docMap.newToOld(newDoc)
                assertTrue(oldDoc in 0 until 64)
                assertEquals(newDoc, docMap.oldToNew(oldDoc))
                seenOld.add(oldDoc)
            }
            assertEquals(64, seenOld.size)
        }

        val output = ByteArrayDirectory()
        reorderer.reorder(input, output)

        val beforeGap = Lucene10IndexReader.open(input).use { r ->
            sumLogGap(Lucene10LeafReader(r.segments.single()), "body")
        }
        val afterGap = Lucene10IndexReader.open(output).use { r ->
            assertEquals(1, r.segments.size)
            assertEquals(64, r.numDocs)
            sumLogGap(Lucene10LeafReader(r.segments.single()), "body")
        }
        assertTrue(afterGap < beforeGap, "Expected log gap sum to decrease: before=$beforeGap after=$afterGap")

        Lucene10IndexReader.open(output).use { r ->
            val searcher = IndexSearcher(r.asStoreReader())
            assertEquals(64, searcher.count(MatchAllDocsQuery))
            assertEquals(16, searcher.count(TermQuery("body", "alpha")))
            assertEquals(16, searcher.count(TermQuery("body", "delta")))
        }
    }

    @Test
    fun preservesParentChildBlocks() {
        val input = ByteArrayDirectory()
        val blockSizes = intArrayOf(2, 3, 1, 4, 2, 2, 3, 1, 2, 4, 3, 2, 1, 2, 3, 2, 4, 3, 2, 2, 3, 1, 2, 4, 3, 2, 2, 3)
        Lucene10IndexWriter(input).use { w ->
            var blockId = 0
            for ((bIdx, sz) in blockSizes.withIndex()) {
                val cluster = if (bIdx % 2 == 0) "even_cluster" else "odd_cluster"
                for (c in 0 until sz) {
                    val fields = ArrayList<IndexableField>()
                    fields += IndexableField.Stored("block", StoredValue.Text("$blockId"))
                    fields += IndexableField.Stored("child_ord", StoredValue.Text("$c"))
                    fields += IndexableField.Indexed("body", listOf(TokenOccurrence(cluster.encodeToByteArray(), 0)))
                    if (c == sz - 1) {
                        fields += IndexableField.DocValue.numeric("parent", 1L)
                    }
                    w.addDocument(Lucene10Document(fields))
                }
                blockId++
            }
            w.commit()
        }

        val reorderer = BPIndexReorderer().apply {
            setMinDocFreq(2)
            setMinPartitionSize(4)
        }
        val output = ByteArrayDirectory()
        reorderer.reorder(input, output, parentField = "parent")

        Lucene10IndexReader.open(output).use { r ->
            val seg = r.segments.single()
            val leaf = Lucene10LeafReader(seg)
            val parents = leaf.numericDocValues("parent")!!
            val seenBlocks = HashSet<Int>()
            var doc = 0
            while (doc < seg.maxDoc) {
                val firstStored = seg.document(doc)
                val bId = (firstStored[0].value as StoredValue.Text).value.toInt()
                assertTrue(seenBlocks.add(bId), "Block $bId split across non-contiguous positions")
                val expectedSize = blockSizes[bId]
                for (offset in 0 until expectedSize) {
                    val stored = seg.document(doc + offset)
                    val curBlock = (stored[0].value as StoredValue.Text).value.toInt()
                    val curOrd = (stored[1].value as StoredValue.Text).value.toInt()
                    assertEquals(bId, curBlock)
                    assertEquals(offset, curOrd)
                    assertEquals(offset == expectedSize - 1, parents.advanceExact(doc + offset))
                }
                doc += expectedSize
            }
        }
    }

    @Test
    fun handlesDeletedDocsFieldFilteringAndValidation() {
        val reorderer = BPIndexReorderer()
        assertFailsWith<IllegalArgumentException> { reorderer.setMinDocFreq(0) }
        assertFailsWith<IllegalArgumentException> { reorderer.setMaxDocFreq(0f) }
        assertFailsWith<IllegalArgumentException> { reorderer.setMaxDocFreq(1.1f) }
        assertFailsWith<IllegalArgumentException> { reorderer.setMinPartitionSize(0) }
        assertFailsWith<IllegalArgumentException> { reorderer.setMaxIters(0) }
        assertFailsWith<IllegalArgumentException> { reorderer.setRAMBudgetMB(0.0) }

        val input = ByteArrayDirectory()
        Lucene10IndexWriter(input).use { w ->
            for (i in 0 until 40) {
                val grp = if (i % 2 == 0) "p" else "q"
                w.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.Indexed.keyword("id", "id$i"),
                            IndexableField.Stored("id", StoredValue.Text("id$i")),
                            IndexableField.Indexed("body", listOf(TokenOccurrence(grp.encodeToByteArray(), 0))),
                            IndexableField.Indexed("aux", listOf(TokenOccurrence("noise$i".encodeToByteArray(), 0))),
                        ),
                    ),
                )
            }
            w.flush()
            w.deleteDocuments(Term("id", "id1"), Term("id", "id10"), Term("id", "id25"))
            w.commit()
        }

        val lowRam = BPIndexReorderer().apply { setRAMBudgetMB(0.0001) }
        Lucene10IndexReader.open(input).use { reader ->
            val leaf = Lucene10LeafReader(reader.segments.single())
            assertFailsWith<BPIndexReorderer.NotEnoughRAMException> {
                lowRam.computeDocMap(leaf)
            }
        }

        val output = ByteArrayDirectory()
        BPIndexReorderer().apply {
            setMinDocFreq(2)
            setMinPartitionSize(4)
            setFields(setOf("body"))
        }.reorder(input, output)

        Lucene10IndexReader.open(output).use { reader ->
            assertEquals(37, reader.numDocs)
            assertEquals(37, reader.segments.single().maxDoc)
        }
    }
}
