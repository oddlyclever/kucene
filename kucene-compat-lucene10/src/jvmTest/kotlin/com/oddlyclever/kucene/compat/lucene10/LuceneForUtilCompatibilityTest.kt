package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import org.apache.lucene.store.ByteBuffersDataOutput
import org.apache.lucene.store.DataOutput as LuceneDataOutput
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals

class LuceneForUtilCompatibilityTest {
    // ForUtil and PForUtil are package-private in Lucene; drive them by reflection.
    private val forUtilClass = Class.forName("org.apache.lucene.codecs.lucene104.ForUtil")
    private val pforUtilClass = Class.forName("org.apache.lucene.codecs.lucene104.PForUtil")

    private fun luceneFor(values: IntArray, bits: Int): ByteArray {
        val forUtil = forUtilClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val out = ByteBuffersDataOutput()
        forUtilClass.getDeclaredMethod("encode", IntArray::class.java, Int::class.javaPrimitiveType, LuceneDataOutput::class.java)
            .apply { isAccessible = true }.invoke(forUtil, values.copyOf(), bits, out)
        return out.toArrayCopy()
    }

    private fun lucenePFor(values: IntArray): ByteArray {
        val forUtil = forUtilClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val pfor = pforUtilClass.getDeclaredConstructor(forUtilClass).apply { isAccessible = true }.newInstance(forUtil)
        val out = ByteBuffersDataOutput()
        pforUtilClass.getDeclaredMethod("encode", IntArray::class.java, LuceneDataOutput::class.java)
            .apply { isAccessible = true }.invoke(pfor, values.copyOf(), out)
        return out.toArrayCopy()
    }

    @Test
    fun forUtilMatchesLuceneForEveryBitWidth() {
        val random = Random(1)
        for (bits in 1..31) {
            val values = IntArray(256) { random.nextInt() ushr (32 - bits) }
            val expected = luceneFor(values, bits)
            val out = ByteArrayDataOutput()
            ForUtil.encode(values, bits, out)
            assertContentEquals(expected, out.toByteArray(), "encode bits=$bits")
            val decoded = IntArray(256)
            ForUtil.decode(bits, ByteArrayDataInput(expected), decoded)
            assertContentEquals(values, decoded, "decode bits=$bits")
        }
    }

    @Test
    fun pforUtilMatchesLucene() {
        val random = Random(2)
        val cases = listOf(
            IntArray(256) { 1 },
            IntArray(256) { 3 }.also { it[17] = 1000; it[200] = 70000 },
            IntArray(256) { random.nextInt(16) }.also { for (i in 0 until 5) it[random.nextInt(256)] = random.nextInt(4096) },
            IntArray(256) { random.nextInt(1 shl 20) },
            IntArray(256) { random.nextInt(2) },
        )
        for ((n, values) in cases.withIndex()) {
            val expected = lucenePFor(values)
            val out = ByteArrayDataOutput()
            PForUtil.encode(values, out)
            assertContentEquals(expected, out.toByteArray(), "pfor encode case $n")
            val decoded = IntArray(256)
            PForUtil.decode(ByteArrayDataInput(expected), decoded)
            assertContentEquals(values, decoded, "pfor decode case $n")
        }
    }
}
