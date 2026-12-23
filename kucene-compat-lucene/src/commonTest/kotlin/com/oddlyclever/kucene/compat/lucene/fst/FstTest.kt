package com.oddlyclever.kucene.compat.lucene.fst

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FstTest {
    @Test
    fun emptyAndEmptyStringFstsWork() {
        val emptyBuilder = FstCompiler(InputType.Byte1, ByteSequenceOutputs)
        assertNull(emptyBuilder.compile())
        assertNull(emptyBuilder.compileToFst())

        val onlyEmpty = FstCompiler(InputType.Byte1, PositiveIntOutputs)
        onlyEmpty.add(ByteArray(0), 42L)
        val onlyEmptyFst = assertNotNull(onlyEmpty.compileToFst())
        assertEquals(42L, onlyEmptyFst.get(ByteArray(0)))
        assertNull(onlyEmptyFst.get("a".encodeToByteArray()))

        val roundTripped = roundTripViaDirectory(onlyEmptyFst, PositiveIntOutputs, offHeap = true)
        assertEquals(42L, roundTripped.get(ByteArray(0)))
        assertNull(roundTripped.get("a".encodeToByteArray()))
    }

    @Test
    fun byteSequencePositiveIntAndNoOutputsAcrossInputTypes() {
        // BYTE1 + ByteSequenceOutputs + empty string
        val b1 = FstCompiler(InputType.Byte1, ByteSequenceOutputs)
        val entries = listOf(
            "" to "root-val",
            "alpha" to "v-alpha",
            "alpine" to "v-alpine",
            "cat" to "v-cat",
            "catch" to "v-catch",
            "dog" to "v-dog",
            "zebra" to "v-zebra",
        ).sortedWith { a, b -> BytesRef.fromUtf8(a.first).compareTo(BytesRef.fromUtf8(b.first)) }

        for ((k, v) in entries) {
            b1.add(BytesRef.fromUtf8(k), BytesRef.fromUtf8(v))
        }
        val fst1 = assertNotNull(b1.compileToFst())
        for (offHeap in listOf(false, true)) {
            val loaded = roundTripViaDirectory(fst1, ByteSequenceOutputs, offHeap)
            for ((k, v) in entries) {
                assertEquals(BytesRef.fromUtf8(v), loaded.get(BytesRef.fromUtf8(k)))
            }
            assertNull(loaded.get(BytesRef.fromUtf8("alp")))
            assertNull(loaded.get(BytesRef.fromUtf8("cats")))
        }

        // BYTE2 + PositiveIntOutputs
        val b2 = FstCompiler(InputType.Byte2, PositiveIntOutputs)
        val pairs2 = listOf(
            intArrayOf(0x0100, 0x0200) to 10L,
            intArrayOf(0x0100, 0x7FFF) to 20L,
            intArrayOf(0x8001, 0xFFFF) to 300L,
        )
        for ((k, v) in pairs2) b2.add(k, v)
        val fst2 = roundTripViaDirectory(assertNotNull(b2.compileToFst()), PositiveIntOutputs, offHeap = false)
        for ((k, v) in pairs2) assertEquals(v, fst2.get(k))
        assertNull(fst2.get(intArrayOf(0x0100)))

        // BYTE4 + NoOutputs
        val b4 = FstCompiler(InputType.Byte4, NoOutputs)
        val keys4 = listOf(
            intArrayOf(65, 128512),
            intArrayOf(65, 128513),
            intArrayOf(128640),
        )
        for (k in keys4) b4.add(k, Unit)
        val fst4 = roundTripViaDirectory(assertNotNull(b4.compileToFst()), NoOutputs, offHeap = true)
        for (k in keys4) assertEquals(Unit, fst4.get(k))
        assertNull(fst4.get(intArrayOf(65)))
    }

    @Test
    fun fixedLengthArcEncodingsAndArcTraversalWork() {
        // Build root + dense children triggering continuous, direct-addressing, and binary-search nodes
        val keys = ArrayList<Pair<String, Long>>()
        // Branch 'a': continuous labels '0'..'9' (10 contiguous arcs)
        for (d in '0'..'9') {
            keys.add("a$d" to (100L + (d - '0')))
        }
        // Branch 'b': sparse labels triggering direct addressing with gaps ('A'..'Z' step 2 -> 13 arcs in range 25)
        for (ch in 'A'..'Z' step 2) {
            keys.add("b$ch" to (200L + ch.code))
        }
        // Branch 'c': wide-gap labels triggering binary search (>10 sparse arcs across ASCII)
        val wideChars = listOf('!', '#', '%', '+', '0', '9', 'A', 'M', 'Z', 'a', 'z', '~')
        for (ch in wideChars) {
            keys.add("c$ch" to (300L + ch.code))
        }
        // Additional shared suffixes to exercise NodeHash dedup
        for (prefix in listOf("p1_", "p2_", "p3_")) {
            for (suffix in listOf("alpha", "beta", "gamma", "delta")) {
                keys.add("$prefix$suffix" to (prefix.hashCode().toLong() and 0xFFFFL) + suffix.length)
            }
        }

        val sorted = keys.sortedWith { x, y -> BytesRef.fromUtf8(x.first).compareTo(BytesRef.fromUtf8(y.first)) }
        val compiler = FstCompiler(InputType.Byte1, PositiveIntOutputs)
        for ((k, v) in sorted) {
            compiler.add(BytesRef.fromUtf8(k), v)
        }
        val fst = roundTripViaDirectory(assertNotNull(compiler.compileToFst()), PositiveIntOutputs, offHeap = true)

        for ((k, v) in sorted) {
            assertEquals(v, fst.get(BytesRef.fromUtf8(k)), "Mismatch for key=$k")
        }
        assertNull(fst.get(BytesRef.fromUtf8("bB")))
        assertNull(fst.get(BytesRef.fromUtf8("c$")))

        // Verify readFirstTargetArc / readNextArcLabel / readNextArc / readLastTargetArc across all encodings
        val reader = fst.getBytesReader()
        val rootArc = fst.getFirstArc(Fst.Arc())
        val arc = Fst.Arc<Long>()

        for (branch in listOf('a', 'b', 'c')) {
            val branchArc = assertNotNull(fst.findTargetArc(branch.code, rootArc, Fst.Arc(), reader))
            fst.readFirstTargetArc(branchArc, arc, reader)
            val labels = mutableListOf(arc.label)
            while (!arc.isLast) {
                val peeked = fst.readNextArcLabel(arc, reader)
                fst.readNextArc(arc, reader)
                assertEquals(peeked, arc.label)
                labels.add(arc.label)
            }
            val lastArc = fst.readLastTargetArc(branchArc, Fst.Arc(), reader)
            assertTrue(lastArc.isLast)
            assertEquals(labels.last(), lastArc.label)
        }
    }

    private fun <T> roundTripViaDirectory(fst: Fst<T>, outputs: Outputs<T>, offHeap: Boolean): Fst<T> {
        val dir = ByteArrayDirectory()
        dir.createOutput("test.meta").use { metaOut ->
            dir.createOutput("test.fst").use { dataOut ->
                fst.save(metaOut, dataOut)
            }
        }
        if (offHeap) {
            val metaBytes = dir.toByteArray("test.meta")
            val meta = Fst.readMetadata(ByteArrayDataInput(metaBytes), outputs)
            val dataIn = dir.openInput("test.fst")
            return assertNotNull(Fst.fromFstReader(meta, OffHeapFstStore(dataIn, 0L, meta.numBytes)))
        }
        val metaIn = ByteArrayDataInput(dir.toByteArray("test.meta"))
        val dataIn = ByteArrayDataInput(dir.toByteArray("test.fst"))
        return Fst.read(metaIn, dataIn, outputs)
    }
}
