package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.compress.LowercaseAsciiCompression
import com.oddlyclever.kucene.store.hppc.AbstractIterator
import com.oddlyclever.kucene.store.hppc.BitMixer
import com.oddlyclever.kucene.store.hppc.BufferAllocationException
import com.oddlyclever.kucene.store.hppc.CharHashSet
import com.oddlyclever.kucene.store.hppc.CharObjectHashMap
import com.oddlyclever.kucene.store.hppc.DoubleCursor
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
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HppcCompressAndUtilTest {
    @Test
    fun hppcBitMixerCursorsAndListsWork() {
        assertEquals(BitMixer.mix32(12345), BitMixer.mix(12345))
        assertEquals(BitMixer.mix64(987654321L).toInt(), BitMixer.mix(987654321L))
        assertEquals(0, BitMixer.mix(null))
        assertTrue(BitMixer.mixPhi('z') != 0)
        assertTrue(BufferAllocationException("too big") is RuntimeException)

        val it = object : AbstractIterator<DoubleCursor>() {
            private val cursor = DoubleCursor()
            private var i = 0
            override fun fetch(): DoubleCursor {
                if (i >= 2) return done()
                cursor.index = i
                cursor.value = (i + 1) * 1.5
                i++
                return cursor
            }
        }
        val doubled = ArrayList<Double>()
        while (it.hasNext()) doubled.add(it.next().value)
        assertEquals(listOf(1.5, 3.0), doubled)

        val ints = IntArrayList.from(3, 1, 2, 1)
        assertEquals(4, ints.size())
        assertEquals(2, ints.removeAll(1))
        assertEquals(listOf(3, 2), ints.toArray().toList())
        ints.clear()
        ints.addAll(5, 2, 9)
        assertEquals(listOf(2, 5, 9), ints.sort().toArray().toList())
        assertEquals(listOf(9, 5, 2), ints.reverse().toArray().toList())

        val maxInts = MaxSizedIntArrayList(maxSize = 3)
        maxInts.addAll(10, 20, 30)
        assertEquals(listOf(10, 20, 30), maxInts.toArray().toList())
        assertFailsWith<IllegalStateException> { maxInts.add(40) }

        val longs = LongArrayList.from(100L, 50L, 75L)
        assertEquals(listOf(50L, 75L, 100L), longs.sort().toArray().toList())

        val floats = FloatArrayList.from(3.0f, 1.0f, 2.0f)
        assertEquals(listOf(1.0f, 2.0f, 3.0f), floats.sort().toArray().toList())

        val maxFloats = MaxSizedFloatArrayList(maxSize = 2)
        maxFloats.add(1.0f)
        maxFloats.add(2.0f)
        assertFailsWith<IllegalStateException> { maxFloats.add(3.0f) }
    }

    @Test
    fun hppcSetsAndMapsHandleEmptyKeysCollisionsAndRehash() {
        val intSet = IntHashSet.from(0, 1, 2, 2, 1000, -42)
        assertEquals(5, intSet.size())
        assertTrue(intSet.contains(0))
        assertTrue(intSet.remove(0))
        assertFalse(intSet.contains(0))
        assertEquals(4, intSet.size())

        val longSet = LongHashSet.from(0L, 9999999999L, -5L)
        assertTrue(longSet.contains(0L) && longSet.contains(9999999999L))
        assertTrue(longSet.remove(9999999999L))

        val charSet = CharHashSet.from('\u0000', 'a', 'z')
        assertEquals(3, charSet.size())
        assertTrue(charSet.contains('\u0000') && charSet.contains('z'))

        val ii = IntIntHashMap()
        ii.put(0, 10)
        ii.putOrAdd(0, 1, 5)
        assertEquals(15, ii.get(0))
        assertFalse(ii.putIfAbsent(0, 99))
        for (i in 1..40) ii.addTo(i, i * 2)
        assertEquals(41, ii.size())
        assertEquals(40, ii.get(20))
        assertEquals(40, ii.remove(20))
        assertFalse(ii.containsKey(20))
        assertEquals(40, ii.keys().count())

        val il = IntLongHashMap().apply { put(0, 7L); putOrAdd(1, 10L, 5L); putOrAdd(1, 10L, 5L) }
        assertEquals(15L, il.get(1))
        assertEquals(7L, il.remove(0))

        val inf = IntFloatHashMap().apply { put(0, 1.5f); addTo(2, 2.5f); addTo(2, 1.0f) }
        assertEquals(3.5f, inf.get(2))

        val id = IntDoubleHashMap().apply { put(0, 2.25); addTo(3, 1.5) }
        assertEquals(1.5, id.get(3))

        val io = IntObjectHashMap<String>().apply {
            put(0, "zero")
            put(42, "forty-two")
        }
        assertEquals("zero", io.get(0))
        assertEquals("forty-two", io.get(42))
        assertEquals(2, io.values().count())
        io.remove(0)
        assertNull(io.get(0))

        val li = LongIntHashMap.from(longArrayOf(0L, 77L), intArrayOf(11, 22))
        assertEquals(11, li.get(0L))
        assertEquals(22, li.get(77L))

        val lf = LongFloatHashMap.from(longArrayOf(0L, 88L), floatArrayOf(0.5f, 1.5f))
        assertEquals(1.5f, lf.get(88L))

        val lo = LongObjectHashMap.from(longArrayOf(0L, 99L), arrayOf("nil", "ninety-nine"))
        assertEquals("ninety-nine", lo.get(99L))

        val co = CharObjectHashMap.from(charArrayOf('\u0000', 'k'), arrayOf("null", "kay"))
        assertEquals("null", co.get('\u0000'))
        assertEquals("kay", co.get('k'))
    }

    @Test
    fun lowercaseAsciiCompressionAndUtilClassesWork() {
        val raw = ("lucene_kucene-10.6.0_ascii_term_sample_" + "a".repeat(280) + "!" + "_end").encodeToByteArray()
        val tmp = ByteArray(raw.size)
        val out = ByteArrayDataOutput()
        assertTrue(LowercaseAsciiCompression.compress(raw, raw.size, tmp, out))
        val compressed = out.toByteArray()
        assertTrue(compressed.size < raw.size)

        val decoded = ByteArray(raw.size)
        LowercaseAsciiCompression.decompress(ByteArrayDataInput(compressed), decoded, raw.size)
        assertContentEquals(raw, decoded)

        assertFalse(LowercaseAsciiCompression.compress("short".encodeToByteArray(), 5, ByteArray(5), ByteArrayDataOutput()))

        val b315 = SmallFloat.floatToByte315(1.5f)
        assertTrue(SmallFloat.byte315ToFloat(b315) > 0f)
        assertEquals(0.0f, SmallFloat.byteToFloat(0, 3, 15))
        for (v in listOf(0, 1, 7, 15, 100, 1024, 1_000_000)) {
            val enc = SmallFloat.intToByte4(v)
            assertTrue(SmallFloat.byte4ToInt(enc) <= v)
        }
        assertEquals(9L, SmallFloat.int4ToLong(SmallFloat.longToInt4(9L)))

        val lines = ArrayList<String>()
        val ps = PrintStreamInfoStream(sink = { lines.add(it) }, messageID = 42)
        assertTrue(ps.isEnabled("IW"))
        ps.message("IW", "flushing")
        assertEquals(listOf("IW 42: flushing"), lines)
        InfoStream.NO_OUTPUT.message("IW", "ignored")
        assertFalse(InfoStream.NO_OUTPUT.isEnabled("IW"))

        val loader = NamedSPILoader(
            listOf(
                object : NamedSPILoader.NamedSPI {
                    override fun getName(): String = "CodecAlpha1"
                },
            ),
        )
        assertEquals("CodecAlpha1", loader.lookup("CodecAlpha1").getName())
        assertFailsWith<IllegalArgumentException> { NamedSPILoader.checkServiceName("bad-name!") }

        val dir = ByteBuffersDirectory()
        dir.createOutput("_0.si", IOContext.DEFAULT).use { it.writeInt(1) }
        dir.createOutput("segments_1", IOContext.DEFAULT).use { it.writeInt(2) }
        val msgs = ArrayList<Pair<FileDeleter.MsgType, String>>()
        val deleter = FileDeleter(dir) { t, m -> msgs.add(t to m) }
        deleter.incRef(listOf("_0.si", "segments_1"))
        deleter.initRefCount("orphan.tmp")
        assertEquals(setOf("orphan.tmp"), deleter.getUnrefedFiles())
        assertTrue(deleter.exists("_0.si"))
        deleter.decRef(listOf("_0.si", "segments_1"))
        assertFalse(dir.fileExists("_0.si"))
        assertFalse(dir.fileExists("segments_1"))
        assertTrue(msgs.isNotEmpty())

        IOUtils.close(ps, dir)
        val tie = ThreadInterruptedException(IllegalStateException("interrupted"))
        assertTrue(tie.cause is IllegalStateException)
    }
}
