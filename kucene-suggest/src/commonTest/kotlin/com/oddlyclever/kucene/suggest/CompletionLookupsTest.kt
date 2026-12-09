package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompletionLookupsTest {
    private val sampleEntries = listOf(
        SuggestEntry("apple", 10),
        SuggestEntry("application", 50),
        SuggestEntry("app", 5),
        SuggestEntry("apply", 30),
        SuggestEntry("apricot", 40),
        SuggestEntry("banana", 100),
    )

    @Test
    fun tstLookupSupportsBuildAddGetLookupAndStoreLoad() {
        val tst = TSTLookup()
        tst.build(sampleEntries)
        assertEquals(6L, tst.count)
        assertEquals(50L, tst.get("application"))
        assertNull(tst.get("missing"))
        assertNull(tst.get(""))

        val popular = tst.lookup("app", 3, onlyMorePopular = true)
        assertEquals(listOf("application", "apply", "apple"), popular.map { it.key })
        assertEquals(listOf(50L, 30L, 10L), popular.map { it.weight })

        assertTrue(tst.add("apparatus", 75))
        assertEquals(75L, tst.get("apparatus"))
        assertEquals(
            listOf("apparatus", "application", "apply"),
            tst.lookup("app", 3, onlyMorePopular = true).map { it.key },
        )

        val out = ByteArrayDataOutput()
        assertTrue(tst.store(out))
        val restored = TSTLookup()
        assertTrue(restored.load(ByteArrayDataInput(out.toByteArray())))
        assertEquals(6L, restored.count)
        assertEquals(75L, restored.get("apparatus"))
        assertEquals(popular.first().key, "application")

        assertFailsWith<IllegalArgumentException> {
            tst.build(listOf(SuggestEntry("x", 1, payload = byteArrayOf(1))))
        }
        assertFailsWith<IllegalArgumentException> {
            tst.build(listOf(SuggestEntry("x", 1, contexts = setOf("ctx"))))
        }
    }

    @Test
    fun wfstCompletionLookupSupportsExactFirstDedupGetAndStoreLoad() {
        val entries = sampleEntries + SuggestEntry("application", 80) // duplicate keeps highest weight

        val exactFirst = WFSTCompletionLookup(exactFirst = true)
        exactFirst.build(entries)
        assertEquals(6L, exactFirst.count)
        assertEquals(80L, exactFirst.get("application"))
        assertNull(exactFirst.get("apricot2"))

        val exactRes = exactFirst.lookup("app", 3)
        assertEquals(listOf("app", "application", "apply"), exactRes.map { it.key })
        assertEquals(listOf(5L, 80L, 30L), exactRes.map { it.weight })

        val byWeightOnly = WFSTCompletionLookup(exactFirst = false)
        byWeightOnly.build(entries)
        assertEquals(
            listOf("application", "apply", "apple"),
            byWeightOnly.lookup("app", 3).map { it.key },
        )

        assertFailsWith<IllegalArgumentException> {
            exactFirst.lookup("app", 3, onlyMorePopular = true)
        }
        assertFailsWith<IllegalArgumentException> {
            exactFirst.build(listOf(SuggestEntry("bad", Int.MAX_VALUE.toLong() + 1L)))
        }

        val out = ByteArrayDataOutput()
        assertTrue(exactFirst.store(out))
        val restored = WFSTCompletionLookup(exactFirst = true)
        assertTrue(restored.load(ByteArrayDataInput(out.toByteArray())))
        assertEquals(6L, restored.count)
        assertEquals(exactRes, restored.lookup("app", 3))
    }

    @Test
    fun fstCompletionLookupSupportsBucketsExactFirstModesAndStoreLoad() {
        val fstLookup = FSTCompletionLookup(buckets = 4, exactMatchFirst = true)
        fstLookup.build(sampleEntries)
        assertEquals(6L, fstLookup.count)
        assertTrue(fstLookup.bucketCount >= 2)
        assertEquals(3L, fstLookup.get("banana"))
        assertNull(fstLookup.get("unknown"))

        val highFirst = fstLookup.lookup("app", 10, higherWeightsFirst = true)
        assertEquals("app", highFirst.first().key)
        assertEquals(setOf("app", "apple", "application", "apply"), highFirst.map { it.key }.toSet())

        val lexOrder = fstLookup.lookup("app", 10, higherWeightsFirst = false)
        assertEquals(listOf("app", "apple", "application", "apply"), lexOrder.map { it.key })

        val out = ByteArrayDataOutput()
        assertTrue(fstLookup.store(out))
        val restored = FSTCompletionLookup(buckets = 4, exactMatchFirst = true)
        assertTrue(restored.load(ByteArrayDataInput(out.toByteArray())))
        assertEquals(6L, restored.count)
        assertEquals(highFirst, restored.lookup("app", 10, higherWeightsFirst = true))
        assertEquals(lexOrder, restored.lookup("app", 10, higherWeightsFirst = false))
    }
}
