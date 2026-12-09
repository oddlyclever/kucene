package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.compress.LowercaseAsciiCompression
import com.oddlyclever.kucene.store.hppc.BitMixer
import com.oddlyclever.kucene.store.hppc.CharHashSet
import com.oddlyclever.kucene.store.hppc.CharObjectHashMap
import com.oddlyclever.kucene.store.hppc.FloatArrayList
import com.oddlyclever.kucene.store.hppc.IntArrayList
import com.oddlyclever.kucene.store.hppc.IntDoubleHashMap
import com.oddlyclever.kucene.store.hppc.IntFloatHashMap
import com.oddlyclever.kucene.store.hppc.IntHashSet
import com.oddlyclever.kucene.store.hppc.IntIntHashMap
import com.oddlyclever.kucene.store.hppc.IntLongHashMap
import com.oddlyclever.kucene.store.hppc.IntObjectHashMap
import com.oddlyclever.kucene.store.hppc.LongArrayList
import com.oddlyclever.kucene.store.hppc.LongFloatHashMap
import com.oddlyclever.kucene.store.hppc.LongHashSet
import com.oddlyclever.kucene.store.hppc.LongIntHashMap
import com.oddlyclever.kucene.store.hppc.LongObjectHashMap
import com.oddlyclever.kucene.store.hppc.MaxSizedFloatArrayList
import com.oddlyclever.kucene.store.hppc.MaxSizedIntArrayList
import org.apache.lucene.internal.hppc.BitMixer as LuceneBitMixer
import org.apache.lucene.internal.hppc.CharHashSet as LuceneCharHashSet
import org.apache.lucene.internal.hppc.CharObjectHashMap as LuceneCharObjectHashMap
import org.apache.lucene.internal.hppc.FloatArrayList as LuceneFloatArrayList
import org.apache.lucene.internal.hppc.IntArrayList as LuceneIntArrayList
import org.apache.lucene.internal.hppc.IntDoubleHashMap as LuceneIntDoubleHashMap
import org.apache.lucene.internal.hppc.IntFloatHashMap as LuceneIntFloatHashMap
import org.apache.lucene.internal.hppc.IntHashSet as LuceneIntHashSet
import org.apache.lucene.internal.hppc.IntIntHashMap as LuceneIntIntHashMap
import org.apache.lucene.internal.hppc.IntLongHashMap as LuceneIntLongHashMap
import org.apache.lucene.internal.hppc.IntObjectHashMap as LuceneIntObjectHashMap
import org.apache.lucene.internal.hppc.LongArrayList as LuceneLongArrayList
import org.apache.lucene.internal.hppc.LongFloatHashMap as LuceneLongFloatHashMap
import org.apache.lucene.internal.hppc.LongHashSet as LuceneLongHashSet
import org.apache.lucene.internal.hppc.LongIntHashMap as LuceneLongIntHashMap
import org.apache.lucene.internal.hppc.LongObjectHashMap as LuceneLongObjectHashMap
import org.apache.lucene.internal.hppc.MaxSizedFloatArrayList as LuceneMaxSizedFloatArrayList
import org.apache.lucene.internal.hppc.MaxSizedIntArrayList as LuceneMaxSizedIntArrayList
import org.apache.lucene.store.ByteArrayDataInput as LuceneByteArrayDataInput
import org.apache.lucene.store.ByteBuffersDataOutput as LuceneByteBuffersDataOutput
import org.apache.lucene.store.ByteBuffersDirectory as LuceneByteBuffersDirectory
import org.apache.lucene.store.IOContext as LuceneIOContext
import org.apache.lucene.util.FileDeleter as LuceneFileDeleter
import org.apache.lucene.util.NamedSPILoader as LuceneNamedSPILoader
import org.apache.lucene.util.SmallFloat as LuceneSmallFloat
import org.apache.lucene.util.compress.LowercaseAsciiCompression as LuceneLowercaseAsciiCompression
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LuceneHppcCompressAndUtilParityTest {
    @Test
    fun bitMixerAndSmallFloatMatchLuceneBitForBit() {
        for (b in listOf(Byte.MIN_VALUE, (-1).toByte(), 0.toByte(), 1.toByte(), 42.toByte(), Byte.MAX_VALUE)) {
            assertEquals(LuceneBitMixer.mix(b), BitMixer.mix(b))
            assertEquals(LuceneBitMixer.mixPhi(b), BitMixer.mixPhi(b))
        }
        for (s in listOf(Short.MIN_VALUE, (-7).toShort(), 0.toShort(), 1234.toShort(), Short.MAX_VALUE)) {
            assertEquals(LuceneBitMixer.mix(s), BitMixer.mix(s))
            assertEquals(LuceneBitMixer.mixPhi(s), BitMixer.mixPhi(s))
        }
        for (c in listOf('\u0000', 'a', 'Z', '\uFFFF')) {
            assertEquals(LuceneBitMixer.mix(c), BitMixer.mix(c))
            assertEquals(LuceneBitMixer.mixPhi(c), BitMixer.mixPhi(c))
        }
        for (i in listOf(Int.MIN_VALUE, -99991, 0, 1, 0x12345678, Int.MAX_VALUE)) {
            assertEquals(LuceneBitMixer.mix(i), BitMixer.mix(i))
            assertEquals(LuceneBitMixer.mix32(i), BitMixer.mix32(i))
            assertEquals(LuceneBitMixer.mixPhi(i), BitMixer.mixPhi(i))
        }
        for (l in listOf(Long.MIN_VALUE, -1L, 0L, 1L, 0x0102030405060708L, Long.MAX_VALUE)) {
            assertEquals(LuceneBitMixer.mix(l), BitMixer.mix(l))
            assertEquals(LuceneBitMixer.mix64(l), BitMixer.mix64(l))
            assertEquals(LuceneBitMixer.mixPhi(l), BitMixer.mixPhi(l))
        }
        for (f in listOf(-10.5f, -0.0f, 0.0f, 1e-12f, 1.0f, 3.14159f, 1e12f, Float.MAX_VALUE)) {
            assertEquals(LuceneBitMixer.mix(f), BitMixer.mix(f))
            assertEquals(LuceneBitMixer.mixPhi(f), BitMixer.mixPhi(f))
            assertEquals(LuceneSmallFloat.floatToByte315(f), SmallFloat.floatToByte315(f))
            assertEquals(LuceneSmallFloat.floatToByte(f, 3, 15), SmallFloat.floatToByte(f, 3, 15))
            assertEquals(LuceneSmallFloat.floatToByte(f, 4, 7), SmallFloat.floatToByte(f, 4, 7))
        }
        for (d in listOf(-3.14, 0.0, 2.718281828, Double.MAX_VALUE)) {
            assertEquals(LuceneBitMixer.mix(d), BitMixer.mix(d))
            assertEquals(LuceneBitMixer.mixPhi(d), BitMixer.mixPhi(d))
        }
        for (rawByte in 0..255) {
            val b = rawByte.toByte()
            assertEquals(LuceneSmallFloat.byte315ToFloat(b).toBits(), SmallFloat.byte315ToFloat(b).toBits())
            assertEquals(LuceneSmallFloat.byteToFloat(b, 4, 7).toBits(), SmallFloat.byteToFloat(b, 4, 7).toBits())
            assertEquals(LuceneSmallFloat.byte4ToInt(b), SmallFloat.byte4ToInt(b))
        }
        for (iv in listOf(0, 1, 7, 8, 15, 16, 100, 4095, 1_000_000, Int.MAX_VALUE)) {
            assertEquals(LuceneSmallFloat.longToInt4(iv.toLong()), SmallFloat.longToInt4(iv.toLong()))
            assertEquals(LuceneSmallFloat.intToByte4(iv), SmallFloat.intToByte4(iv))
        }
    }

    @Test
    fun lowercaseAsciiCompressionMatchesLuceneWireFormatExactly() {
        val inputs = listOf(
            "short".encodeToByteArray(),
            "lucene_core_field_name_index_001".encodeToByteArray(),
            ("lowercase_prefix_1234_" + "a".repeat(275) + "Z_tail_00").encodeToByteArray(),
            "ALLCAPS_NOT_COMPRESSIBLE_BECAUSE_EXCEPTIONS".encodeToByteArray(),
        )
        for (src in inputs) {
            val kOut = ByteBuffersDataOutput()
            val lOut = LuceneByteBuffersDataOutput()
            val kRes = LowercaseAsciiCompression.compress(src, src.size, ByteArray(src.size), kOut)
            val lRes = LuceneLowercaseAsciiCompression.compress(src, src.size, ByteArray(src.size), lOut)
            assertEquals(lRes, kRes)
            if (lRes) {
                val kBytes = kOut.toArrayCopy()
                val lBytes = lOut.toArrayCopy()
                assertContentEquals(lBytes, kBytes)

                // Cross-decompress Lucene bytes with Kucene and Kucene bytes with Lucene!
                val kDecoded = ByteArray(src.size)
                LowercaseAsciiCompression.decompress(ByteArrayDataInput(lBytes), kDecoded, src.size)
                assertContentEquals(src, kDecoded)

                val lDecoded = ByteArray(src.size)
                LuceneLowercaseAsciiCompression.decompress(LuceneByteArrayDataInput(kBytes), lDecoded, src.size)
                assertContentEquals(src, lDecoded)
            }
        }
    }

    @Test
    fun hppcCollectionsAndUtilContractsMatchLucene() {
        val kList = IntArrayList.from(5, 1, 9, 1)
        val lList = LuceneIntArrayList.from(5, 1, 9, 1)
        assertEquals(lList.removeAll(1), kList.removeAll(1))
        assertContentEquals(lList.sort().toArray(), kList.sort().toArray())

        val kLongList = LongArrayList.from(10L, 2L, 8L)
        val lLongList = LuceneLongArrayList.from(10L, 2L, 8L)
        assertContentEquals(lLongList.sort().toArray(), kLongList.sort().toArray())

        val kFloatList = FloatArrayList.from(3.5f, 1.25f)
        val lFloatList = LuceneFloatArrayList.from(3.5f, 1.25f)
        assertContentEquals(lFloatList.sort().toArray(), kFloatList.sort().toArray())

        assertEquals(LuceneMaxSizedIntArrayList(2, 2).apply { add(1); add(2) }.size(), MaxSizedIntArrayList(2, 2).apply { add(1); add(2) }.size())
        assertEquals(LuceneMaxSizedFloatArrayList(2, 2).apply { add(1f) }.size(), MaxSizedFloatArrayList(2, 2).apply { add(1f) }.size())

        val kSet = IntHashSet.from(0, 3, 7, 11)
        val lSet = LuceneIntHashSet.from(0, 3, 7, 11)
        assertEquals(lSet.size(), kSet.size())
        assertEquals(lSet.toArray().sorted(), kSet.toArray().sorted())

        assertEquals(LuceneLongHashSet.from(0L, 5L).toArray().sorted(), LongHashSet.from(0L, 5L).toArray().sorted())
        assertEquals(LuceneCharHashSet.from('\u0000', 'x').toArray().sorted(), CharHashSet.from('\u0000', 'x').toArray().sorted())

        val kII = IntIntHashMap.from(intArrayOf(0, 5, 10), intArrayOf(1, 2, 3))
        val lII = LuceneIntIntHashMap.from(intArrayOf(0, 5, 10), intArrayOf(1, 2, 3))
        assertEquals(lII.addTo(5, 4), kII.addTo(5, 4))
        assertEquals(lII.get(0), kII.get(0))

        val kIL = IntLongHashMap().apply { put(0, 10L); addTo(2, 20L) }
        val lIL = LuceneIntLongHashMap().apply { put(0, 10L); addTo(2, 20L) }
        assertEquals(lIL.get(2), kIL.get(2))

        val kIF = IntFloatHashMap().apply { put(0, 1.5f); addTo(2, 2.5f) }
        val lIF = LuceneIntFloatHashMap().apply { put(0, 1.5f); addTo(2, 2.5f) }
        assertEquals(lIF.get(2), kIF.get(2))

        val kID = IntDoubleHashMap().apply { put(0, 1.5); addTo(2, 2.5) }
        val lID = LuceneIntDoubleHashMap().apply { put(0, 1.5); addTo(2, 2.5) }
        assertEquals(lID.get(2), kID.get(2))

        val kIO = IntObjectHashMap.from(intArrayOf(0, 4), arrayOf("z", "four"))
        val lIO = LuceneIntObjectHashMap.from(intArrayOf(0, 4), arrayOf("z", "four"))
        assertEquals(lIO.get(4), kIO.get(4))

        val kLI = LongIntHashMap.from(longArrayOf(0L, 4L), intArrayOf(1, 2))
        val lLI = LuceneLongIntHashMap.from(longArrayOf(0L, 4L), intArrayOf(1, 2))
        assertEquals(lLI.get(4L), kLI.get(4L))

        val kLF = LongFloatHashMap.from(longArrayOf(0L, 4L), floatArrayOf(1f, 2f))
        val lLF = LuceneLongFloatHashMap.from(longArrayOf(0L, 4L), floatArrayOf(1f, 2f))
        assertEquals(lLF.get(4L), kLF.get(4L))

        val kLO = LongObjectHashMap.from(longArrayOf(0L, 4L), arrayOf("a", "b"))
        val lLO = LuceneLongObjectHashMap.from(longArrayOf(0L, 4L), arrayOf("a", "b"))
        assertEquals(lLO.get(4L), kLO.get(4L))

        val kCO = CharObjectHashMap.from(charArrayOf('\u0000', 'k'), arrayOf("a", "b"))
        val lCO = LuceneCharObjectHashMap.from(charArrayOf('\u0000', 'k'), arrayOf("a", "b"))
        assertEquals(lCO.get('k'), kCO.get('k'))

        // NamedSPILoader service name check
        LuceneNamedSPILoader.checkServiceName("ValidName99")
        NamedSPILoader.checkServiceName("ValidName99")
        assertFailsWith<IllegalArgumentException> { LuceneNamedSPILoader.checkServiceName("bad_name") }
        assertFailsWith<IllegalArgumentException> { NamedSPILoader.checkServiceName("bad_name") }

        // FileDeleter parity
        val kDir = ByteBuffersDirectory()
        val lDir = LuceneByteBuffersDirectory()
        kDir.createOutput("_0.tim", IOContext.DEFAULT).close()
        lDir.createOutput("_0.tim", LuceneIOContext.DEFAULT).close()
        val kFd = FileDeleter(kDir)
        val lFd = LuceneFileDeleter(lDir) { _, _ -> }
        kFd.incRef("_0.tim")
        lFd.incRef("_0.tim")
        assertEquals(lFd.getRefCount("_0.tim"), kFd.getRefCount("_0.tim"))
        kFd.decRef(listOf("_0.tim"))
        lFd.decRef(listOf("_0.tim"))
        assertEquals(lDir.listAll().toList(), kDir.listAll())
    }
}
