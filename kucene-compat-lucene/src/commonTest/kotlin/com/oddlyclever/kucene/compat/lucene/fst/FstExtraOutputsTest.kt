package com.oddlyclever.kucene.compat.lucene.fst

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FstExtraOutputsTest {

    @Test
    fun intsRefCharSequenceAndIntSequenceRoundTrip() {
        val r1 = IntsRef.of(10, 20, 30)
        val r2 = IntsRef.of(10, 20)
        assertTrue(r1.startsWith(r2))
        assertFalse(r2.startsWith(r1))
        assertTrue(r2 < r1)
        assertContentEquals(intArrayOf(10, 20, 30), r1.toIntArray())

        // CharSequenceOutputs
        val charEntries = listOf(
            "" to "",
            "alpha" to "prefix-alpha",
            "alphabet" to "prefix-alpha-bet",
            "cafe" to "caf\u00e9",
            "emoji" to "hi-\ud83d\ude80",
        )
        val charCompiler = FstCompiler(InputType.Byte1, CharSequenceOutputs)
        for ((k, v) in charEntries) {
            charCompiler.add(k.encodeToByteArray(), v)
        }
        val charFst = assertNotNull(charCompiler.compileToFst())
        val mOut = ByteArrayDataOutput()
        val dOut = ByteArrayDataOutput()
        charFst.save(mOut, dOut)
        val charRead = Fst.read(
            ByteArrayDataInput(mOut.toByteArray()),
            ByteArrayDataInput(dOut.toByteArray()),
            CharSequenceOutputs,
        )
        for ((k, v) in charEntries) {
            assertEquals(v, charRead.get(k.encodeToByteArray()))
        }
        assertNull(charRead.get("missing".encodeToByteArray()))

        // IntSequenceOutputs
        val intEntries = listOf(
            "a" to IntsRef.EMPTY,
            "b" to IntsRef.of(1, 2, 3),
            "ba" to IntsRef.of(1, 2, 4, 5),
            "c" to IntsRef.of(99, 100),
        )
        val intCompiler = FstCompiler(InputType.Byte1, IntSequenceOutputs)
        for ((k, v) in intEntries) {
            intCompiler.add(k.encodeToByteArray(), v)
        }
        val intFst = assertNotNull(intCompiler.compileToFst())
        val imOut = ByteArrayDataOutput()
        val idOut = ByteArrayDataOutput()
        intFst.save(imOut, idOut)
        val intRead = Fst.read(
            ByteArrayDataInput(imOut.toByteArray()),
            ByteArrayDataInput(idOut.toByteArray()),
            IntSequenceOutputs,
        )
        for ((k, v) in intEntries) {
            assertEquals(v, intRead.get(k.encodeToByteArray()))
        }
    }

    @Test
    fun pairUpToTwoAndListOfOutputsRoundTrip() {
        val pairOutputs = PairOutputs(PositiveIntOutputs, ByteSequenceOutputs)
        val pairEntries = listOf(
            "a" to pairOutputs.newPair(0L, BytesRef.EMPTY),
            "ab" to pairOutputs.newPair(12L, BytesRef.fromUtf8("xy")),
            "abc" to pairOutputs.newPair(12L, BytesRef.fromUtf8("xyz")),
            "b" to pairOutputs.newPair(99L, BytesRef.EMPTY),
        )
        val pCompiler = FstCompiler(InputType.Byte1, pairOutputs)
        for ((k, v) in pairEntries) {
            pCompiler.add(k.encodeToByteArray(), v)
        }
        val pFst = assertNotNull(pCompiler.compileToFst())
        val pmOut = ByteArrayDataOutput()
        val pdOut = ByteArrayDataOutput()
        pFst.save(pmOut, pdOut)
        val pRead = Fst.read(
            ByteArrayDataInput(pmOut.toByteArray()),
            ByteArrayDataInput(pdOut.toByteArray()),
            pairOutputs,
        )
        for ((k, v) in pairEntries) {
            assertEquals(v, pRead.get(k.encodeToByteArray()))
        }
        assertEquals("<pair:12,[78 79]>", pairOutputs.outputToString(pairEntries[1].second))

        // UpToTwoPositiveIntOutputs (share and noShare)
        for (share in listOf(true, false)) {
            val uOut = UpToTwoPositiveIntOutputs.getSingleton(share)
            val uc = FstCompiler(InputType.Byte1, uOut)
            uc.add("".encodeToByteArray(), uOut.get(5L))
            uc.add("".encodeToByteArray(), uOut.get(9L))
            uc.add("aa".encodeToByteArray(), uOut.get(10L))
            uc.add("ab".encodeToByteArray(), uOut.get(15L))
            uc.add("ab".encodeToByteArray(), uOut.get(25L))
            uc.add("b".encodeToByteArray(), uOut.get(0L))

            val uf = assertNotNull(uc.compileToFst())
            val umOut = ByteArrayDataOutput()
            val udOut = ByteArrayDataOutput()
            uf.save(umOut, udOut)
            val ur = Fst.read(ByteArrayDataInput(umOut.toByteArray()), ByteArrayDataInput(udOut.toByteArray()), uOut)
            assertEquals(uOut.get(5L, 9L), ur.get("".encodeToByteArray()))
            assertEquals(10L, ur.get("aa".encodeToByteArray()))
            assertEquals(uOut.get(15L, 25L), ur.get("ab".encodeToByteArray()))
            assertEquals(0L, ur.get("b".encodeToByteArray()))
        }

        // ListOfOutputs
        val listOut = ListOfOutputs(PositiveIntOutputs)
        val lc = FstCompiler(InputType.Byte1, listOut)
        lc.add("cat".encodeToByteArray(), 100L)
        lc.add("cat".encodeToByteArray(), 200L)
        lc.add("cat".encodeToByteArray(), 300L)
        lc.add("catalog".encodeToByteArray(), 50L)
        lc.add("dog".encodeToByteArray(), 77L)
        val lf = assertNotNull(lc.compileToFst())
        val lmOut = ByteArrayDataOutput()
        val ldOut = ByteArrayDataOutput()
        lf.save(lmOut, ldOut)
        val lr = Fst.read(ByteArrayDataInput(lmOut.toByteArray()), ByteArrayDataInput(ldOut.toByteArray()), listOut)

        val catVal = assertNotNull(lr.get("cat".encodeToByteArray()))
        assertEquals(listOf(100L, 200L, 300L), listOut.asList(catVal))
        assertEquals("[100, 200, 300]", listOut.outputToString(catVal))
        assertEquals(listOf(50L), listOut.asList(lr.get("catalog".encodeToByteArray())!!))
        assertEquals(listOf(77L), listOut.asList(lr.get("dog".encodeToByteArray())!!))
        assertEquals("OneOrMoreOutputs(${PositiveIntOutputs})", listOut.toString())
    }
}
