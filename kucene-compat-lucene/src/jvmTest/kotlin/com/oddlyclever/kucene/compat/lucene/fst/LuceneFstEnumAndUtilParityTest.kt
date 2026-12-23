package com.oddlyclever.kucene.compat.lucene.fst

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.IntsRef as LuceneIntsRef
import org.apache.lucene.util.IntsRefBuilder as LuceneIntsRefBuilder
import org.apache.lucene.util.fst.BytesRefFSTEnum as LuceneBytesRefFSTEnum
import org.apache.lucene.util.fst.FST as LuceneFST
import org.apache.lucene.util.fst.FSTCompiler as LuceneFSTCompiler
import org.apache.lucene.util.fst.IntsRefFSTEnum as LuceneIntsRefFSTEnum
import org.apache.lucene.util.fst.PositiveIntOutputs as LucenePositiveIntOutputs
import org.apache.lucene.util.fst.Util as LuceneFstUtil

class LuceneFstEnumAndUtilParityTest {

    @Test
    fun testBytesRefFstEnumParityAcrossEncodings() {
        val rng = Random(12345)
        // Build keys exercising continuous ('a'..'z'), sparse gaps, and multi-char prefixes
        val keys = linkedSetOf<String>("")
        for (ch in 'a'..'z') keys.add(ch.toString())
        for (i in 0 until 80) {
            val len = rng.nextInt(1, 6)
            keys.add(buildString {
                repeat(len) { append(('a' + rng.nextInt(0, 12))) }
            })
        }
        val sortedPairs = keys.sortedBy { BytesRef.fromUtf8(it) }.mapIndexed { idx, s ->
            s to (idx * 3L + 1L)
        }

        val kCompiler = FstCompiler(InputType.Byte1, PositiveIntOutputs)
        val lCompiler = LuceneFSTCompiler.Builder(
            LuceneFST.INPUT_TYPE.BYTE1,
            LucenePositiveIntOutputs.getSingleton(),
        ).build()
        val lScratch = LuceneIntsRefBuilder()

        for ((k, v) in sortedPairs) {
            val kBytes = BytesRef.fromUtf8(k)
            kCompiler.add(kBytes, v)
            lCompiler.add(
                LuceneFstUtil.toIntsRef(LuceneBytesRef(kBytes.toByteArray()), lScratch),
                v,
            )
        }
        val kFst = kCompiler.compileToFst()!!
        val lFst = LuceneFST.fromFSTReader(lCompiler.compile(), lCompiler.getFSTReader())

        // 1. next() full traversal parity
        val kNext = BytesRefFstEnum(kFst)
        val lNext = LuceneBytesRefFSTEnum(lFst)
        while (true) {
            val lIo = lNext.next()
            val kIo = kNext.next()
            if (lIo == null) {
                assertNull(kIo)
                break
            }
            assertEquals(lIo.input.utf8ToString(), kIo!!.input.utf8ToString())
            assertEquals(lIo.output, kIo.output)
        }

        // 2. Random seekCeil / seekFloor / seekExact parity
        val kSeek = BytesRefFstEnum(kFst)
        val lSeek = LuceneBytesRefFSTEnum(lFst)
        val probes = sortedPairs.map { it.first } + listOf("aa", "az", "b0", "mnop", "~", "\u0001")
        for (probe in probes) {
            val pBytes = BytesRef.fromUtf8(probe)
            val lpBytes = LuceneBytesRef(pBytes.toByteArray())

            val lCeil = lSeek.seekCeil(lpBytes)
            val kCeil = kSeek.seekCeil(pBytes)
            assertEquals(lCeil?.input?.utf8ToString(), kCeil?.input?.utf8ToString())
            assertEquals(lCeil?.output, kCeil?.output)

            val lFloor = lSeek.seekFloor(lpBytes)
            val kFloor = kSeek.seekFloor(pBytes)
            assertEquals(lFloor?.input?.utf8ToString(), kFloor?.input?.utf8ToString())
            assertEquals(lFloor?.output, kFloor?.output)

            val lExact = lSeek.seekExact(lpBytes)
            val kExact = kSeek.seekExact(pBytes)
            assertEquals(lExact?.input?.utf8ToString(), kExact?.input?.utf8ToString())
            assertEquals(lExact?.output, kExact?.output)
        }

        // 3. ShortestPaths parity
        val lStart = lFst.getFirstArc(LuceneFST.Arc())
        val kStart = kFst.getFirstArc(Fst.Arc())
        val lTop = LuceneFstUtil.shortestPaths(
            lFst,
            lStart,
            LucenePositiveIntOutputs.getSingleton().noOutput,
            Comparator.naturalOrder(),
            10,
            true,
        )
        val kTop = FstUtil.shortestPaths(
            kFst,
            kStart,
            PositiveIntOutputs.noOutput,
            naturalOrder(),
            10,
            true,
        )
        assertEquals(lTop.isComplete, kTop.isComplete)
        assertEquals(lTop.topN.size, kTop.topN.size)
        for (i in kTop.topN.indices) {
            val lr = lTop.topN[i]
            val kr = kTop.topN[i]
            assertContentEquals(lr.input.ints.copyOfRange(lr.input.offset, lr.input.offset + lr.input.length), kr.input.toIntArray())
            assertEquals(lr.output, kr.output)
        }

        // 4. readCeilArc parity across ASCII labels
        val lReader = lFst.bytesReader
        val kReader = kFst.getBytesReader()
        val lArc = LuceneFST.Arc<Long>()
        val kArc = Fst.Arc<Long>()
        for (lbl in 0..130) {
            val la = LuceneFstUtil.readCeilArc(lbl, lFst, lStart, lArc, lReader)
            val ka = FstUtil.readCeilArc(lbl, kFst, kStart, kArc, kReader)
            if (la == null) {
                assertNull(ka)
            } else {
                assertEquals(la.label(), ka!!.label)
            }
        }
    }

    @Test
    fun testIntsRefFstEnumAndUtfConversionsParity() {
        val entries = listOf(
            intArrayOf(1, 2) to 10L,
            intArrayOf(1, 5) to 20L,
            intArrayOf(40, 100) to 5L,
            intArrayOf(500, 1, 9) to 30L,
        )
        val kCompiler = FstCompiler(InputType.Byte4, PositiveIntOutputs)
        val lCompiler = LuceneFSTCompiler.Builder(
            LuceneFST.INPUT_TYPE.BYTE4,
            LucenePositiveIntOutputs.getSingleton(),
        ).build()

        for ((ints, out) in entries) {
            kCompiler.add(ints, out)
            lCompiler.add(LuceneIntsRef(ints, 0, ints.size), out)
        }
        val kFst = kCompiler.compileToFst()!!
        val lFst = LuceneFST.fromFSTReader(lCompiler.compile(), lCompiler.getFSTReader())

        val kEnum = IntsRefFstEnum(kFst)
        val lEnum = LuceneIntsRefFSTEnum(lFst)
        while (true) {
            val lIo = lEnum.next()
            val kIo = kEnum.next()
            if (lIo == null) {
                assertNull(kIo)
                break
            }
            assertContentEquals(lIo.input.ints.copyOfRange(lIo.input.offset, lIo.input.offset + lIo.input.length), kIo!!.input.toIntArray())
            assertEquals(lIo.output, kIo.output)
        }

        val lSw = LuceneIntsRefBuilder()
        val kSw = IntsRefBuilder()
        val sample = "kucene \uD83D\uDE80 v10.6"
        val l32 = LuceneFstUtil.toUTF32(sample, lSw)
        val k32 = FstUtil.toUTF32(sample, kSw)
        assertContentEquals(l32.ints.copyOfRange(l32.offset, l32.offset + l32.length), k32.toIntArray())
        assertTrue(FstUtil.toDot(kFst).contains("initial"))
    }
}
