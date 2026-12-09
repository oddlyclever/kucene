package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.CorruptIndexException
import org.apache.lucene.codecs.CodecUtil as LuceneCodecUtil
import org.apache.lucene.store.ByteArrayDataInput as LuceneByteArrayDataInput
import org.apache.lucene.store.ByteBuffersDataOutput
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.compress.LZ4 as LuceneLZ4
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LuceneCodecUtilAndLz4CompatibilityTest {
    private val id = ByteArray(16) { (it * 7 + 3).toByte() }

    @Test
    fun headersAndFootersAreByteIdenticalToLucene() {
        val kucene = ByteArrayDirectory()
        kucene.createOutput("f").use { out ->
            CodecUtil.writeIndexHeader(out, "Lucene90NormsData", 1, id, "suffix")
            out.writeVInt(12345)
            out.writeString("payload")
            CodecUtil.writeFooter(out)
        }
        val kBytes = kucene.toByteArray("f")

        val lBytes = ByteBuffersDirectory().use { dir ->
            dir.createOutput("f", IOContext.DEFAULT).use { out ->
                LuceneCodecUtil.writeIndexHeader(out, "Lucene90NormsData", 1, id, "suffix")
                out.writeVInt(12345)
                out.writeString("payload")
                LuceneCodecUtil.writeFooter(out)
            }
            dir.openInput("f", IOContext.DEFAULT).use { input ->
                ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            }
        }
        assertContentEquals(lBytes, kBytes)
        assertEquals(CodecUtil.indexHeaderLength("Lucene90NormsData", "suffix"), LuceneCodecUtil.indexHeaderLength("Lucene90NormsData", "suffix"))
    }

    @Test
    fun kuceneChecksLuceneWrittenHeadersAndFooters() {
        val bytes = ByteBuffersDirectory().use { dir ->
            dir.createOutput("f", IOContext.DEFAULT).use { out ->
                LuceneCodecUtil.writeIndexHeader(out, "Codec", 3, id, "")
                out.writeLong(42L)
                LuceneCodecUtil.writeFooter(out)
            }
            dir.openInput("f", IOContext.DEFAULT).use { ByteArray(it.length().toInt()).also { b -> it.readBytes(b, 0, b.size) } }
        }
        val dir = ByteArrayDirectory()
        dir.createOutput("f").use { it.writeBytes(bytes) }
        dir.openChecksumInput("f").use { input ->
            assertEquals(3, CodecUtil.checkIndexHeader(input, "Codec", 1, 5, id, ""))
            assertEquals(42L, input.readLong())
            CodecUtil.checkFooter(input)
        }
        dir.openInput("f").use { CodecUtil.checksumEntireFile(it) }

        assertFailsWith<IndexFormatTooNewException> {
            dir.openInput("f").use { CodecUtil.checkIndexHeader(it, "Codec", 1, 2, id, "") }
        }
        assertFailsWith<CorruptIndexException> {
            dir.openInput("f").use { CodecUtil.checkIndexHeader(it, "Other", 1, 5, id, "") }
        }

        val corrupted = bytes.copyOf().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() }
        dir.createOutput("bad").use { it.writeBytes(corrupted) }
        assertFailsWith<CorruptIndexException> { dir.openInput("bad").use { CodecUtil.checksumEntireFile(it) } }
    }

    @Test
    fun lz4RoundTripsBothWaysWithLucene() {
        val random = Random(11)
        val samples = listOf(
            ByteArray(0),
            ByteArray(5) { it.toByte() },
            "the quick brown fox jumps over the lazy dog ".repeat(200).encodeToByteArray(),
            ByteArray(100_000) { random.nextInt(4).toByte() },
            ByteArray(70_000) { random.nextInt().toByte() },
            ByteArray(300_000) { (it % 251).toByte() },
        )
        for (data in samples) {
            // Kucene compresses, Lucene decompresses.
            val kOut = ByteArrayDataOutput()
            LZ4.compress(data, 0, data.size, kOut)
            val kCompressed = kOut.toByteArray()
            val lDecoded = ByteArray(data.size)
            LuceneLZ4.decompress(LuceneByteArrayDataInput(kCompressed), data.size, lDecoded, 0)
            assertContentEquals(data, lDecoded, "Lucene decoding Kucene output, size=${data.size}")

            // Lucene compresses, Kucene decompresses.
            val lOut = ByteBuffersDataOutput()
            luceneCompress(data, 0, data.size, lOut, LuceneLZ4.FastCompressionHashTable())
            val kFast = ByteArrayDataOutput()
            LZ4.compressWithDictionary(data, 0, 0, data.size, kFast, LZ4.FastCompressionHashTable())
            assertContentEquals(lOut.toArrayCopy(), kFast.toByteArray(), "fast output byte-identical, size=${data.size}")
            val kDecoded = ByteArray(data.size)
            LZ4.decompress(ByteArrayDataInput(lOut.toArrayCopy()), data.size, kDecoded, 0)
            assertContentEquals(data, kDecoded, "Kucene decoding Lucene output, size=${data.size}")

            val hcOut = ByteBuffersDataOutput()
            luceneCompress(data, 0, data.size, hcOut, LuceneLZ4.HighCompressionHashTable())
            val kHc = ByteArrayDataOutput()
            LZ4.compressWithDictionary(data, 0, 0, data.size, kHc, LZ4.HighCompressionHashTable())
            assertContentEquals(hcOut.toArrayCopy(), kHc.toByteArray(), "HC output byte-identical, size=${data.size}")
            val kDecodedHc = ByteArray(data.size)
            LZ4.decompress(ByteArrayDataInput(hcOut.toArrayCopy()), data.size, kDecodedHc, 0)
            assertContentEquals(data, kDecodedHc, "Kucene decoding Lucene high-compression output, size=${data.size}")
        }
    }

    @Test
    fun lz4PresetDictionaryMatchesLucene() {
        val dict = "socket timeout during handshake retry ".repeat(20).encodeToByteArray()
        val block = "retry after socket timeout during handshake on node-a ".repeat(50).encodeToByteArray()
        val buffer = dict + block

        val kOut = ByteArrayDataOutput()
        LZ4.compress(buffer, dict.size, block.size, kOut, dictionaryLength = dict.size)
        val lDest = buffer.copyOf().also { it.fill(0, dict.size) }
        LuceneLZ4.decompress(LuceneByteArrayDataInput(kOut.toByteArray()), block.size, lDest, dict.size)
        assertContentEquals(buffer, lDest)

        val lOut = ByteBuffersDataOutput()
        luceneCompressWithDictionary(buffer, 0, dict.size, block.size, lOut, LuceneLZ4.FastCompressionHashTable())
        val kDest = buffer.copyOf().also { it.fill(0, dict.size) }
        LZ4.decompress(ByteArrayDataInput(lOut.toArrayCopy()), block.size, kDest, dict.size)
        assertContentEquals(buffer, kDest)
    }

    // LZ4.HashTable is package-private in Lucene, so a direct call fails to link from Kotlin; go through reflection.
    private fun luceneCompress(src: ByteArray, off: Int, len: Int, out: ByteBuffersDataOutput, table: Any) {
        LuceneLZ4::class.java.methods.single { it.name == "compress" && it.parameterCount == 5 }
            .invoke(null, src, off, len, out, table)
    }

    private fun luceneCompressWithDictionary(src: ByteArray, dictOff: Int, dictLen: Int, len: Int, out: ByteBuffersDataOutput, table: Any) {
        LuceneLZ4::class.java.methods.single { it.name == "compressWithDictionary" }
            .invoke(null, src, dictOff, dictLen, len, out, table)
    }
}
