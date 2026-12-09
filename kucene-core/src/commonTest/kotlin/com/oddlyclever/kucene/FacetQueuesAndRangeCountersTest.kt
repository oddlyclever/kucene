package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FacetQueuesAndRangeCountersTest {

    @Test
    fun facetLabelLongHashCodeAndTopOrdQueues() {
        assertEquals(0L, FacetLabel(emptyList()).longHashCode())
        val a = FacetLabel("root", "branch", "leaf")
        val b = FacetLabel("root", "branch", "other")
        assertNotEquals(a.longHashCode(), b.longHashCode())
        assertEquals(FacetLabel("root", "branch").longHashCode(), a.subpath(2).longHashCode())

        val intQ = TopOrdAndIntQueue(2)
        val samples = listOf(1 to 5, 2 to 10, 0 to 10, 3 to 3)
        for ((ord, value) in samples) {
            val e = intQ.newOrdAndValue() as TopOrdAndIntQueue.OrdAndInt
            e.ord = ord
            e.value = value
            intQ.insertWithOverflow(e)
        }
        assertEquals(2, intQ.size())
        // Min-heap top is the worst among kept: (ord=2, val=10), next is (ord=0, val=10)
        val firstInt = intQ.pop()!!
        val secondInt = intQ.pop()!!
        assertEquals(2, firstInt.ord)
        assertEquals(10, firstInt.getValue().toInt())
        assertEquals(0, secondInt.ord)
        assertEquals(10, secondInt.getValue().toInt())

        val floatQ = TopOrdAndFloatQueue(2)
        for ((ord, v) in listOf(4 to 1.5f, 1 to 2.5f, 0 to 2.5f, 3 to 0.5f)) {
            val e = floatQ.newOrdAndValue() as TopOrdAndFloatQueue.OrdAndFloat
            e.ord = ord
            e.value = v
            floatQ.insertWithOverflow(e)
        }
        val f1 = floatQ.pop()!!
        val f2 = floatQ.pop()!!
        assertEquals(1, f1.ord)
        assertEquals(2.5f, f1.getValue().toFloat())
        assertEquals(0, f2.ord)
        assertEquals(2.5f, f2.getValue().toFloat())
    }

    @Test
    fun exclusiveAndOverlappingLongRangeCounters() {
        val exclusiveRanges = arrayOf(
            LongRange("min", Long.MIN_VALUE, true, -1L, true),
            LongRange("zero", 0L, true, 0L, true),
            LongRange("pos", 10L, true, 20L, true),
            LongRange("max", 100L, true, Long.MAX_VALUE, true),
        )
        val excCounts = IntArray(exclusiveRanges.size)
        val exc = LongRangeCounter.create(exclusiveRanges, excCounts)
        assertTrue(exc is ExclusiveLongRangeCounter)
        exc.addSingleValued(Long.MIN_VALUE)
        exc.addSingleValued(0L)
        exc.addSingleValued(5L)
        exc.addSingleValued(15L)
        exc.addSingleValued(Long.MAX_VALUE)

        exc.startMultiValuedDoc()
        exc.addMultiValued(1L)
        exc.addMultiValued(12L)
        exc.addMultiValued(19L)
        assertTrue(exc.endMultiValuedDoc())

        exc.startMultiValuedDoc()
        exc.addMultiValued(2L)
        exc.addMultiValued(9L)
        assertFalse(exc.endMultiValuedDoc())

        assertEquals(1, exc.finish())
        assertContentEquals(intArrayOf(1, 1, 2, 1), excCounts)

        val overlapRanges = arrayOf(
            LongRange("a", 0L, true, 10L, true),
            LongRange("b", 5L, true, 15L, true),
            LongRange("exact", 10L, true, 10L, true),
        )
        val ovCounts = IntArray(overlapRanges.size)
        val ov = LongRangeCounter.create(overlapRanges, ovCounts)
        assertTrue(ov is OverlappingLongRangeCounter)
        ov.addSingleValued(10L)
        ov.addSingleValued(100L)

        ov.startMultiValuedDoc()
        ov.addMultiValued(0L)
        ov.addMultiValued(7L)
        ov.addMultiValued(10L)
        ov.addMultiValued(12L)
        assertTrue(ov.endMultiValuedDoc())

        ov.startMultiValuedDoc()
        ov.addMultiValued(-5L)
        ov.addMultiValued(99L)
        assertFalse(ov.endMultiValuedDoc())

        assertEquals(1, ov.finish())
        assertContentEquals(intArrayOf(2, 2, 2), ovCounts)

        val emptyBuf = IntArray(0)
        val emptyCounter = LongRangeCounter.create(emptyArray(), emptyBuf)
        emptyCounter.addSingleValued(42L)
        emptyCounter.startMultiValuedDoc()
        emptyCounter.addMultiValued(42L)
        assertFalse(emptyCounter.endMultiValuedDoc())
        assertEquals(1, emptyCounter.finish())
    }

    @Test
    fun lruHashMapCachesCharBlockArrayAndLabelToOrdinal() {
        val lru = LRUHashMap<String, Int>(2)
        assertNull(lru.put("a", 1))
        assertNull(lru.put("b", 2))
        assertEquals(1, lru["a"])
        assertNull(lru.put("c", 3))
        assertEquals(listOf("a", "c"), lru.entries.map { it.key })

        lru.setMaxSize(5)
        val cloned = lru.copy()
        cloned["d"] = 4
        assertFalse(lru.containsKey("d"))
        assertEquals(3, cloned.size)
        assertEquals(1, lru.remove("a"))
        assertEquals(1, lru.size)
        lru.clear()
        assertTrue(lru.isEmpty())

        for (type in listOf(LruTaxonomyWriterCache.LRUType.LRU_STRING, LruTaxonomyWriterCache.LRUType.LRU_HASHED)) {
            val cache = LruTaxonomyWriterCache(cacheSize = 3, lruType = type)
            assertFalse(cache.isFull())
            assertFalse(cache.put(FacetLabel("a"), 1))
            assertFalse(cache.put(FacetLabel("b"), 2))
            assertFalse(cache.put(FacetLabel("c"), 3))
            assertTrue(cache.isFull())
            assertEquals(1, cache.get(FacetLabel("a")))
            assertTrue(cache.put(FacetLabel("d"), 4))
            assertEquals(2, cache.size())
            assertEquals(-1, cache.get(FacetLabel("b")))
            assertEquals(4, cache.get(FacetLabel("d")))
            cache.clear()
            assertEquals(0, cache.size())
            cache.close()
        }

        val cba = CharBlockArray(blockSize = 4)
        cba.append('a')
        cba.append("bcd" as CharSequence)
        cba.append("efghij".toCharArray(), 1, 4)
        cba.append("kl")
        assertEquals(10, cba.length)
        assertEquals('a', cba[0])
        assertEquals('f', cba[4])
        assertEquals("cdfg", cba.subSequence(2, 6).toString())
        assertEquals("abcdfghikl", cba.toString())
        assertFailsWith<IndexOutOfBoundsException> { cba[10] }

        val table = object : LabelToOrdinal() {
            private val map = HashMap<FacetLabel, Int>()
            override fun addLabel(label: FacetLabel, ordinal: Int) {
                map[label] = ordinal
            }
            override fun getOrdinal(label: FacetLabel): Int = map[label] ?: INVALID_ORDINAL
        }
        assertEquals(LabelToOrdinal.INVALID_ORDINAL, table.getOrdinal(FacetLabel("missing")))
        assertEquals(0, table.getNextOrdinal())
        assertEquals(1, table.getNextOrdinal())
        assertEquals(2, table.getMaxOrdinal())
        table.addLabel(FacetLabel("x"), 1)
        assertEquals(1, table.getOrdinal(FacetLabel("x")))
    }
}
