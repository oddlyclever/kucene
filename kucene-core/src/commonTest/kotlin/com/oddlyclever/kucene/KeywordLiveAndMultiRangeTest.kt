package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeywordLiveAndMultiRangeTest {
    private fun docIds(index: InMemoryIndex, query: Query): Set<String> {
        val s = IndexSearcher(index.asReader())
        return s.search(query, 20).scoreDocs.map { s.storedDocument(it.docId).get("id")!! }.toSet()
    }

    @Test
    fun keywordFieldAndLiveFieldValuesWork() {
        val idx1 = InMemoryIndex()
        idx1.addDocument(Document.of(*(listOf(StringField("id", "d0")) + KeywordField.fields("cat", "zebra", stored = true)).toTypedArray()))
        idx1.addDocument(Document.of(*(listOf(StringField("id", "d1")) + KeywordField.fields("cat", "apple", stored = true)).toTypedArray()))
        idx1.addDocument(Document.of(*(listOf(StringField("id", "d2")) + KeywordField.fields("cat", "mango", stored = true)).toTypedArray()))

        assertEquals(setOf("d1"), docIds(idx1, KeywordField.newExactQuery("cat", "apple")))
        assertEquals(setOf("d0", "d2"), docIds(idx1, KeywordField.newSetQuery("cat", "zebra", "mango")))
        val s1 = IndexSearcher(idx1.asReader())
        val sorted = s1.search(MatchAllDocsQuery, 10, Sort(listOf(KeywordField.newSortField("cat"))))
        assertEquals(listOf("d1", "d2", "d0"), sorted.scoreDocs.map { s1.storedDocument(it.docId).get("id")!! })

        val idx2 = InMemoryIndex()
        idx2.addDocument(Document.of(*(listOf(StringField("id", "d0")) + KeywordField.fields("cat", "zebra", stored = true)).toTypedArray()))
        idx2.addDocument(Document.of(*(listOf(StringField("id", "d1")) + KeywordField.fields("cat", "updated-apple", stored = true)).toTypedArray()))
        idx2.addDocument(Document.of(*(listOf(StringField("id", "d2")) + KeywordField.fields("cat", "mango", stored = true)).toTypedArray()))

        var nextReader: com.oddlyclever.kucene.store.index.IndexReader? = null
        val mgr = SearcherManager(idx1.asReader(), reopen = { _ -> nextReader.also { nextReader = null } })
        val live = object : LiveFieldValues<IndexSearcher, String>(mgr, missingValue = "__DELETED__") {
            override fun lookupFromSearcher(s: IndexSearcher, id: String): String? {
                val hits = s.search(KeywordField.newExactQuery("id", id), 1).scoreDocs
                if (hits.isEmpty()) return null
                return s.storedDocument(hits[0].docId).get("cat")
            }
        }
        assertEquals("apple", live.get("d1"))
        live.add("d1", "live-pear")
        live.delete("d2")
        assertEquals(2, live.size())
        assertEquals("live-pear", live.get("d1"))
        assertNull(live.get("d2"))

        nextReader = idx2.asReader()
        assertTrue(mgr.maybeRefresh())
        assertEquals(0, live.size())
        assertEquals("updated-apple", live.get("d1"))
        live.close()
        mgr.close()
    }

    @Test
    fun intFloatPointsAndMultiRangeBuildersWork() {
        assertEquals(0f, FloatPoint.nextUp(-0.0f))
        assertTrue(FloatPoint.nextUp(-0.0f).toRawBits() == 0)
        assertTrue(FloatPoint.nextDown(+0.0f).toRawBits() == Int.MIN_VALUE)
        assertContentEquals(FloatPoint.encode(Float.NEGATIVE_INFINITY).let { FloatPoint.encode(FloatPoint.decodeDimension(it)) }, FloatPoint.encode(Float.NEGATIVE_INFINITY))

        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StringField("id", "d0"),
                IntPoint.field("i1", -10),
                IntPoint.field("i2", 0, 5),
                FloatPoint.field("f1", -0.0f),
                FloatPoint.field("f2", 1.0f, 2.0f),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d1"),
                IntPoint.field("i1", 25),
                IntPoint.field("i2", 10, 15),
                FloatPoint.field("f1", 3.5f),
                FloatPoint.field("f2", 5.0f, 6.0f),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d2"),
                IntPoint.field("i1", 100),
                IntPoint.field("i2", 30, 40),
                FloatPoint.field("f1", 10.0f),
                FloatPoint.field("f2", 9.0f, 10.0f),
            ),
        )

        assertEquals(setOf("d0"), docIds(index, IntPoint.newExactQuery("i1", -10)))
        assertEquals(setOf("d0", "d1"), docIds(index, IntPoint.newRangeQuery("i1", -15, 30)))
        assertEquals(setOf("d1"), docIds(index, IntPoint.newRangeQuery("i2", intArrayOf(5, 10), intArrayOf(15, 20))))
        assertEquals(setOf("d0", "d2"), docIds(index, IntPoint.newSetQuery("i1", -10, 100)))

        assertTrue(docIds(index, FloatPoint.newExactQuery("f1", +0.0f)).isEmpty())
        assertEquals(setOf("d0"), docIds(index, FloatPoint.newExactQuery("f1", -0.0f)))
        assertEquals(setOf("d0"), docIds(index, FloatPoint.newRangeQuery("f1", -0.0f, +0.0f)))
        assertEquals(setOf("d1"), docIds(index, FloatPoint.newRangeQuery("f1", 1.0f, 5.0f)))
        assertEquals(setOf("d1", "d2"), docIds(index, FloatPoint.newSetQuery("f1", 3.5f, 10.0f)))

        val emptyInt = IntPointMultiRangeBuilder("i1", 1).build()
        assertEquals(MatchNoDocsQuery, emptyInt)
        assertEquals(MatchNoDocsQuery, FloatPointMultiRangeBuilder("f1", 1).build())

        val intMulti = IntPointMultiRangeBuilder("i2", 2).apply {
            add(intArrayOf(-1, 0), intArrayOf(1, 6))
            add(intArrayOf(25, 35), intArrayOf(35, 45))
        }.build()
        assertEquals(setOf("d0", "d2"), docIds(index, intMulti))

        val floatMulti = FloatPointMultiRangeBuilder("f2", 2).apply {
            add(floatArrayOf(0.5f, 1.5f), floatArrayOf(1.5f, 2.5f))
            add(floatArrayOf(4.5f, 5.5f), floatArrayOf(5.5f, 6.5f))
        }.build()
        assertEquals(setOf("d0", "d1"), docIds(index, floatMulti))
    }

    @Test
    fun collectorManagerAdaptersWorkThroughSearch() {
        val index = InMemoryIndex()
        index.addDocument(Document.of(StringField("id", "d0"), TextField("body", "search engine", stored = true)))
        index.addDocument(Document.of(StringField("id", "d1"), TextField("body", "search search ranking", stored = true)))
        index.addDocument(Document.of(StringField("id", "d2"), TextField("body", "kotlin kmp", stored = true)))

        val q = TermQuery("body", "search")

        val largeTop = index.search(q, LargeNumHitsTopDocsCollectorManager(requestedHitCount = 2))
        assertEquals(2, largeTop.totalHits)
        assertEquals(listOf(1, 0), largeTop.scoreDocs.map { it.docId })

        val fc = index.search(q, FacetsCollectorManager(keepScores = true))
        assertEquals(2, fc.totalHits)
        val md = fc.getMatchingDocs()
        assertEquals(1, md.size)
        assertContentEquals(intArrayOf(0, 1), md[0].docs)
        assertEquals(2, md[0].scores?.size)

        val tracker = CollectorMemoryTracker("bitset", 4096L)
        val result = index.search(q, MemoryAccountingBitsetCollectorManager(tracker))
        val bits = result.bitSet
        assertEquals(tracker.getBytes(), result.totalBytesUsed)
        // As Lucene 10.6: the merged set is sized to the highest match, and an empty result still has one bit.
        assertEquals(2, bits.numBits)
        assertEquals(1, MemoryAccountingBitsetCollectorManager(CollectorMemoryTracker("empty", 1_000)).reduce(emptyList()).bitSet.numBits)
        // HumanReadableQuery rewrites to, and visits, the query it labels.
        val labelled = HumanReadableQuery(q, "label")
        assertEquals(q, labelled.rewrite(IndexSearcher(index.asReader())))
        assertTrue(bits.get(0))
        assertTrue(bits.get(1))
        assertEquals(false, bits.numBits > 2 && bits.get(2))
        assertTrue(tracker.getBytes() > 0L)

        val tinyTracker = CollectorMemoryTracker("tiny", 40L)
        assertFailsWith<IllegalStateException> {
            index.search(q, MemoryAccountingBitsetCollectorManager(tinyTracker))
        }
    }
}
