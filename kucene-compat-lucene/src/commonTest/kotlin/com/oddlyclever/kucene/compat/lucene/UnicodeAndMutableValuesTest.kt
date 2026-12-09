package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.CharsRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UnicodeAndMutableValuesTest {
    @Test
    fun unicodeUtilAndCharsRefBuilder() {
        val sample = "hello\u00e9\u4e2d\uD83D\uDE80"
        assertTrue(UnicodeUtil.validUTF16String(sample))
        assertFalse(UnicodeUtil.validUTF16String(buildString { append("bad"); append(0xD800.toChar()) }))
        assertFalse(UnicodeUtil.validUTF16String(charArrayOf(0xDC00.toChar()), 1))

        val len = UnicodeUtil.calcUTF16toUTF8Length(sample, 0, sample.length)
        val out = ByteArray(UnicodeUtil.maxUTF8Length(sample.length))
        val written = UnicodeUtil.UTF16toUTF8(sample, 0, sample.length, out)
        assertEquals(len, written)
        assertEquals(sample, out.decodeToString(0, written))

        val ref = BytesRef(out, 0, written)
        assertEquals(8, UnicodeUtil.codePointCount(ref))
        val cps = IntArray(8)
        assertEquals(8, UnicodeUtil.UTF8toUTF32(ref, cps))
        assertEquals(sample, UnicodeUtil.newString(cps, 0, 8))

        val builder = CharsRefBuilder()
        builder.append("pre-")
        builder.copyUTF8Bytes(ref)
        assertEquals(sample, builder.toString())
        val cp = CharsRefBuilder().apply {
            append(null as CharSequence?)
            append('-')
            append(CharsRef("abcde"))
            clear()
            append(charArrayOf('x', 'y', 'z'), 1, 2)
        }
        assertEquals("yz", cp.toString())
        assertEquals("yz", cp.toCharsRef().toString())
        assertFailsWith<UnsupportedOperationException> { cp.equals("yz") }
        assertFailsWith<UnsupportedOperationException> { cp.hashCode() }
        assertFailsWith<ArithmeticException> { UnicodeUtil.maxUTF8Length(Int.MAX_VALUE) }
        assertEquals(10, UnicodeUtil.BIG_TERM.length)
        assertTrue(UnicodeUtil.toHexString("A\u00e9\uFFFF").contains("F:0xffff"))
    }

    @Test
    fun mutableValueHierarchy() {
        val b1 = MutableValueBool().apply { value = true }
        val b2 = b1.duplicate() as MutableValueBool
        assertEquals(b1, b2)
        assertEquals(b1.hashCode(), b2.hashCode())
        b2.value = false
        assertTrue(b1 > b2)
        b2.exists = false
        assertNull(b2.toObject())
        assertEquals("(null)", b2.toString())

        val i1 = MutableValueInt().apply { value = 42 }
        val i2 = MutableValueInt().apply { copy(i1) }
        assertEquals(0, i1.compareTo(i2))
        i2.value = 100
        assertTrue(i1 < i2)

        val d1 = MutableValueDate().apply { value = 123456L }
        val d2 = d1.duplicate()
        assertEquals(d1, d2)
        assertTrue(d2 is MutableValueDate)

        val fl = MutableValueFloat().apply { value = -0.0f }
        val flPos = MutableValueFloat().apply { value = 0.0f }
        assertTrue(fl.compareSameType(flPos) < 0)

        val db = MutableValueDouble().apply { value = Double.NaN }
        val db2 = db.duplicate() as MutableValueDouble
        assertEquals(0, db.compareSameType(db2))
        assertFalse(db == db2) // IEEE == on NaN is false in equalsSameType

        val s1 = MutableValueStr().apply { value.copyChars("alpha") }
        val s2 = MutableValueStr().apply { copy(s1) }
        assertEquals("alpha", s2.toObject())
        assertEquals(s1, s2)
        s2.value.copyChars("beta")
        assertTrue(s1 < s2)
        assertNotEquals(i1 as MutableValue, d1 as MutableValue)
        assertTrue((i1 as MutableValue).compareTo(d1) != 0)
    }
}
