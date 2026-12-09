package com.oddlyclever.kucene.apache.lucene10.codecs

import com.oddlyclever.kucene.apache.lucene10.codecs.lucene104.ForUtil as KForUtil
import com.oddlyclever.kucene.store.ByteArrayDataInput as KByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput as KByteArrayDataOutput
import org.apache.lucene.codecs.lucene104.ForUtil as LForUtil
import kotlin.test.Test
import kotlin.test.assertEquals

class Lucene103And104CodecApisParityTest {

    @Test
    fun forUtilBlockSizeMatchesLucene1060() {
        assertEquals(LForUtil.BLOCK_SIZE, KForUtil.BLOCK_SIZE)
        val out = KByteArrayDataOutput()
        val kFor = KForUtil()
        val src = IntArray(KForUtil.BLOCK_SIZE) { it % 16 }
        kFor.encode(src, 4, out)
        val decoded = IntArray(KForUtil.BLOCK_SIZE)
        kFor.decode(4, KByteArrayDataInput(out.toByteArray()), decoded)
        assertEquals(src.toList(), decoded.toList())
    }
}
