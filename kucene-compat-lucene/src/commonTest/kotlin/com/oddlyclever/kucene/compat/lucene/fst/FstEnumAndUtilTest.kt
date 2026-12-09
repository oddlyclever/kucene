package com.oddlyclever.kucene.compat.lucene.fst

import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FstEnumAndUtilTest {

    private fun buildByteFst(
        entries: List<Pair<String, Long>>,
        allowFixedLengthArcs: Boolean = true,
        directAddressingOversize: Float = FstCompiler.DEFAULT_DIRECT_ADDRESSING_MAX_OVERSIZING_FACTOR,
    ): Fst<Long> {
        val compiler = FstCompiler(
            inputType = InputType.Byte1,
            outputs = PositiveIntOutputs,
            allowFixedLengthArcs = allowFixedLengthArcs,
            directAddressingMaxOversizingFactor = directAddressingOversize,
        )
        for ((k, v) in entries.sortedBy { BytesRef.fromUtf8(it.first) }) {
            compiler.add(BytesRef.fromUtf8(k), v)
        }
        return compiler.compileToFst()!!
    }

    @Test
    fun testBytesRefFstEnumNextSeekCeilSeekFloorSeekExact() {
        val entries = listOf(
            "" to 5L,
            "a" to 10L,
            "ab" to 20L,
            "abc" to 30L,
            "b" to 40L,
            "cat" to 50L,
            "dog" to 60L,
            "zebra" to 70L,
        )
        val fst = buildByteFst(entries)

        // Full iteration via next()
        val iter = BytesRefFstEnum(fst)
        val visited = mutableListOf<Pair<String, Long>>()
        while (true) {
            val io = iter.next() ?: break
            visited.add(io.input.utf8ToString() to io.output)
        }
        assertEquals(entries, visited)

        // Seek exact, ceil, floor
        val seeker = BytesRefFstEnum(fst)
        assertEquals(10L, seeker.seekExact(BytesRef.fromUtf8("a"))?.output)
        assertNull(seeker.seekExact(BytesRef.fromUtf8("car")))

        assertEquals("cat" to 50L, seeker.seekCeil(BytesRef.fromUtf8("car"))?.let { it.input.utf8ToString() to it.output })
        assertEquals("b" to 40L, seeker.seekFloor(BytesRef.fromUtf8("car"))?.let { it.input.utf8ToString() to it.output })
        assertEquals("abc" to 30L, seeker.seekFloor(BytesRef.fromUtf8("abc"))?.let { it.input.utf8ToString() to it.output })
        assertNull(seeker.seekCeil(BytesRef.fromUtf8("zzz")))
        assertEquals("" to 5L, seeker.seekFloor(BytesRef.EMPTY)?.let { it.input.utf8ToString() to it.output })
    }

    @Test
    fun testBytesRefFstEnumAcrossAllNodeEncodings() {
        // High-fanout root node triggers CONTINUOUS (dense ASCII '!'..'Z'), DIRECT_ADDRESSING (with gaps),
        // BINARY_SEARCH (with directAddressing disabled), and list (low fanout / disabled fixed-length).
        val denseEntries = (33..90).map { ch -> ch.toChar().toString() to (ch * 10L) }
        val sparseGapEntries = (0 until 30).map { i -> ('A' + i * 2).toString() + "x" to (i + 1L) }

        for (pairs in listOf(denseEntries, sparseGapEntries)) {
            for (oversize in listOf(-1f, FstCompiler.DEFAULT_DIRECT_ADDRESSING_MAX_OVERSIZING_FACTOR, 2.0f)) {
                val fst = buildByteFst(pairs, allowFixedLengthArcs = true, directAddressingOversize = oversize)
                val expected = pairs.sortedBy { BytesRef.fromUtf8(it.first) }

                val enumNext = BytesRefFstEnum(fst)
                val actual = mutableListOf<Pair<String, Long>>()
                while (true) {
                    val io = enumNext.next() ?: break
                    actual.add(io.input.utf8ToString() to io.output)
                }
                assertEquals(expected, actual)

                val enumSeek = BytesRefFstEnum(fst)
                for ((k, v) in expected) {
                    assertEquals(v, enumSeek.seekExact(BytesRef.fromUtf8(k))?.output)
                }
                assertEquals(
                    expected.first().second,
                    enumSeek.seekCeil(BytesRef(byteArrayOf(1)))?.output,
                )
                assertNull(enumSeek.seekFloor(BytesRef(byteArrayOf(1))))
                assertEquals(
                    expected.last().second,
                    enumSeek.seekFloor(BytesRef.fromUtf8("~"))?.output,
                )
                assertNull(enumSeek.seekCeil(BytesRef.fromUtf8("~")))
            }
        }
    }

    @Test
    fun testIntsRefFstEnumAndConversions() {
        val entries = listOf(
            IntsRef.of(10, 20) to 1L,
            IntsRef.of(10, 30) to 2L,
            IntsRef.of(500) to 3L,
            IntsRef.of(1000, 1, 2) to 4L,
        )
        val compiler = FstCompiler(InputType.Byte4, PositiveIntOutputs)
        for ((k, v) in entries) {
            compiler.add(k.ints, v)
        }
        val fst = compiler.compileToFst()!!

        val enumIt = IntsRefFstEnum(fst)
        val visited = mutableListOf<Pair<IntsRef, Long>>()
        while (true) {
            val io = enumIt.next() ?: break
            visited.add(io.input to io.output)
        }
        assertEquals(entries, visited)

        val seeker = IntsRefFstEnum(fst)
        assertEquals(3L, seeker.seekCeil(IntsRef.of(200))?.output)
        assertEquals(2L, seeker.seekFloor(IntsRef.of(200))?.output)
        assertEquals(4L, seeker.seekExact(IntsRef.of(1000, 1, 2))?.output)
        assertNull(seeker.seekExact(IntsRef.of(999)))

        // FstUtil conversions including surrogate pairs
        val intsBuilder = IntsRefBuilder()
        val sample = "hi\uD83C\uDF0D!"
        val utf32 = FstUtil.toUTF32(sample, intsBuilder)
        assertContentEquals(intArrayOf('h'.code, 'i'.code, 0x1F30D, '!'.code), utf32.toIntArray())

        val utf16 = FstUtil.toUTF16("abc", intsBuilder)
        assertContentEquals(intArrayOf('a'.code, 'b'.code, 'c'.code), utf16.toIntArray())

        val bytesBuilder = BytesRefBuilder()
        val roundTrip = FstUtil.toBytesRef(FstUtil.toIntsRef(BytesRef.fromUtf8("test"), intsBuilder), bytesBuilder)
        assertEquals("test", roundTrip.utf8ToString())
    }

    @Test
    fun testShortestPathsReadCeilArcAndToDot() {
        val fst = buildByteFst(
            listOf(
                "" to 2L,
                "bar" to 15L,
                "baz" to 3L,
                "cat" to 9L,
                "dog" to 1L,
                "dot" to 4L,
            )
        )
        assertEquals(15L, FstUtil.get(fst, BytesRef.fromUtf8("bar")))

        val firstArc = fst.getFirstArc(Fst.Arc())
        val top = FstUtil.shortestPaths(
            fst = fst,
            fromNode = firstArc,
            startOutput = PositiveIntOutputs.noOutput,
            comparator = naturalOrder(),
            topN = 4,
            allowEmptyString = true,
        )
        assertTrue(top.isComplete)
        val topList = top.map { FstUtil.toBytesRef(it.input).utf8ToString() to it.output }
        assertEquals(listOf("dog" to 1L, "" to 2L, "baz" to 3L, "dot" to 4L), topList)

        val reader = fst.getBytesReader()
        val ceilArc = FstUtil.readCeilArc('c'.code, fst, firstArc, Fst.Arc(), reader)!!
        assertEquals('c'.code, ceilArc.label)
        assertNull(FstUtil.readCeilArc('z'.code, fst, firstArc, Fst.Arc(), reader))

        val dot = FstUtil.toDot(fst, sameRank = true, labelStates = true)
        assertTrue(dot.startsWith("digraph FST {"))
        assertTrue(dot.contains("rank=sink"))
    }
}
