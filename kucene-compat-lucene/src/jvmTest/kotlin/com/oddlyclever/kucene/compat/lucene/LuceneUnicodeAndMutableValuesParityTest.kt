package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.CharsRefBuilder as LuceneCharsRefBuilder
import org.apache.lucene.util.UnicodeUtil as LuceneUnicodeUtil
import org.apache.lucene.util.mutable.MutableValueBool as LuceneMutableBool
import org.apache.lucene.util.mutable.MutableValueDouble as LuceneMutableDouble
import org.apache.lucene.util.mutable.MutableValueFloat as LuceneMutableFloat
import org.apache.lucene.util.mutable.MutableValueInt as LuceneMutableInt
import org.apache.lucene.util.mutable.MutableValueLong as LuceneMutableLong
import org.apache.lucene.util.mutable.MutableValueStr as LuceneMutableStr

class LuceneUnicodeAndMutableValuesParityTest {
    @Test
    fun unicodeUtilAndCharsRefBuilderMatchLucene106() {
        val inputs = listOf(
            "",
            "ascii-only",
            "caf\u00e9-\u65e5\u672c\u8a9e-\uD83D\uDE00",
            "unpaired-\uD800-end-\uDC00",
            "\uFFFF\uD83D\uDE80",
        )
        for (s in inputs) {
            assertEquals(LuceneUnicodeUtil.validUTF16String(s), UnicodeUtil.validUTF16String(s))
            assertEquals(
                LuceneUnicodeUtil.calcUTF16toUTF8Length(s, 0, s.length),
                UnicodeUtil.calcUTF16toUTF8Length(s, 0, s.length),
            )
            assertEquals(LuceneUnicodeUtil.toHexString(s), UnicodeUtil.toHexString(s))

            val lBuf = ByteArray(LuceneUnicodeUtil.maxUTF8Length(s.length))
            val kBuf = ByteArray(UnicodeUtil.maxUTF8Length(s.length))
            val lLen = LuceneUnicodeUtil.UTF16toUTF8(s, 0, s.length, lBuf)
            val kLen = UnicodeUtil.UTF16toUTF8(s, 0, s.length, kBuf)
            assertEquals(lLen, kLen)
            assertContentEquals(lBuf.copyOf(lLen), kBuf.copyOf(kLen))

            val lChars = CharArray(lLen + 2)
            val kChars = CharArray(kLen + 2)
            val lC = LuceneUnicodeUtil.UTF8toUTF16(LuceneBytesRef(lBuf, 0, lLen), lChars)
            val kC = UnicodeUtil.UTF8toUTF16(BytesRef(kBuf, 0, kLen), kChars)
            assertEquals(lC, kC)
            assertContentEquals(lChars.copyOf(lC), kChars.copyOf(kC))

            val lBuilder = LuceneCharsRefBuilder().apply { copyUTF8Bytes(lBuf, 0, lLen) }
            val kBuilder = CharsRefBuilder().apply { copyUTF8Bytes(kBuf, 0, kLen) }
            assertEquals(lBuilder.toString(), kBuilder.toString())

            if (s != "unpaired-\uD800-end-\uDC00") {
                assertEquals(
                    LuceneUnicodeUtil.codePointCount(LuceneBytesRef(lBuf, 0, lLen)),
                    UnicodeUtil.codePointCount(BytesRef(kBuf, 0, kLen)),
                )
                val lCps = IntArray(s.length)
                val kCps = IntArray(s.length)
                val n = LuceneUnicodeUtil.UTF8toUTF32(LuceneBytesRef(lBuf, 0, lLen), lCps)
                assertEquals(n, UnicodeUtil.UTF8toUTF32(BytesRef(kBuf, 0, kLen), kCps))
                assertContentEquals(lCps.copyOf(n), kCps.copyOf(n))
                assertEquals(LuceneUnicodeUtil.newString(lCps, 0, n), UnicodeUtil.newString(kCps, 0, n))
            }
        }
    }

    @Test
    fun mutableValuesMatchLucene106() {
        val lb1 = LuceneMutableBool().apply { value = true }
        val lb2 = LuceneMutableBool().apply { value = false; exists = false }
        val kb1 = MutableValueBool().apply { value = true }
        val kb2 = MutableValueBool().apply { value = false; exists = false }
        assertEquals(lb1.hashCode(), kb1.hashCode())
        assertEquals(lb2.hashCode(), kb2.hashCode())
        assertEquals(lb1.compareSameType(lb2), kb1.compareSameType(kb2))
        assertEquals(lb2.toString(), kb2.toString())

        val li = LuceneMutableInt().apply { value = -123456 }
        val ki = MutableValueInt().apply { value = -123456 }
        assertEquals(li.hashCode(), ki.hashCode())

        val ll = LuceneMutableLong().apply { value = 0x1234_5678_9ABC_DEF0L }
        val kl = MutableValueLong().apply { value = 0x1234_5678_9ABC_DEF0L }
        assertEquals(ll.hashCode(), kl.hashCode())

        val lf = LuceneMutableFloat().apply { value = -0.0f }
        val lf2 = LuceneMutableFloat().apply { value = 0.0f }
        val kf = MutableValueFloat().apply { value = -0.0f }
        val kf2 = MutableValueFloat().apply { value = 0.0f }
        assertEquals(lf.hashCode(), kf.hashCode())
        assertEquals(lf.equalsSameType(lf2), kf.equalsSameType(kf2))
        assertEquals(lf.compareSameType(lf2), kf.compareSameType(kf2))

        val ld = LuceneMutableDouble().apply { value = 3.14159 }
        val kd = MutableValueDouble().apply { value = 3.14159 }
        assertEquals(ld.hashCode(), kd.hashCode())
        assertEquals(ld.toString(), kd.toString())

        val ls1 = LuceneMutableStr().apply { value.copyChars("alpha") }
        val ls2 = LuceneMutableStr().apply { value.copyChars("beta") }
        val ks1 = MutableValueStr().apply { value.copyChars("alpha") }
        val ks2 = MutableValueStr().apply { value.copyChars("beta") }
        assertEquals(ls1.compareSameType(ls2).compareTo(0), ks1.compareSameType(ks2).compareTo(0))
        assertEquals(ls1.toObject(), ks1.toObject())
    }
}
