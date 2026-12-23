package com.oddlyclever.kucene.compat.lucene

import org.apache.lucene.codecs.lucene104.Lucene104Codec as LuceneCodec
import org.apache.lucene.codecs.lucene90.Lucene90StoredFieldsFormat as LuceneStoredFieldsFormat
import org.apache.lucene.document.Document
import org.apache.lucene.document.StoredField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.store.ByteBuffersDirectory
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class DeflateCompatibilityTest {
    private val samples = run {
        val random = Random(21)
        listOf(
            ByteArray(0),
            "a".encodeToByteArray(),
            "the quick brown fox jumps over the lazy dog ".repeat(300).encodeToByteArray(),
            ByteArray(50_000) { random.nextInt(8).toByte() },
            ByteArray(70_000) { random.nextInt().toByte() },
            ByteArray(200_000) { (it % 97).toByte() },
        )
    }
    private val dict = "socket timeout retry handshake node ".repeat(40).encodeToByteArray()

    private fun zlibDeflate(data: ByteArray, dictionary: ByteArray?): ByteArray {
        val d = Deflater(6, true)
        if (dictionary != null) d.setDictionary(dictionary)
        d.setInput(data)
        d.finish()
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    private fun zlibInflate(data: ByteArray, size: Int, dictionary: ByteArray?): ByteArray {
        val inf = Inflater(true)
        if (dictionary != null) inf.setDictionary(dictionary) // raw streams never ask for it
        inf.setInput(data + byteArrayOf(0))
        val out = ByteArray(size)
        val n = inf.inflate(out)
        inf.end()
        assertEquals(size, n)
        return out
    }

    @Test
    fun inflatesZlibOutputAndZlibInflatesOurs() {
        for (data in samples) {
            for (dictionary in listOf(null, dict)) {
                val fromZlib = zlibDeflate(data, dictionary)
                assertContentEquals(data, Deflate.inflate(fromZlib, dictionary = dictionary ?: ByteArray(0)), "inflate zlib output, size=${data.size}")
                val ours = Deflate.deflate(data, dictionary = dictionary ?: ByteArray(0))
                assertContentEquals(data, zlibInflate(ours, data.size, dictionary), "zlib inflates ours, size=${data.size}")
            }
        }
    }

    @Test
    fun bestCompressionStoredFieldsRoundTripWithLucene() {
        val lucene = ByteBuffersDirectory()
        val config = IndexWriterConfig().setCodec(LuceneCodec(LuceneCodec.Mode.BEST_COMPRESSION)).setUseCompoundFile(false)
        IndexWriter(lucene, config).use { w ->
            for (i in 0 until 6000) w.addDocument(Document().apply {
                add(StoredField("text", "document $i " + "lorem ipsum dolor ".repeat(i % 20)))
                add(StoredField("n", i.toLong()))
            })
            w.forceMerge(1)
            w.commit()
        }
        val kucene = lucene.toKucene()
        val segment = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader).segments.single().info
        assertEquals(Lucene90StoredFieldsFormat.BEST_COMPRESSION, segment.attributes[Lucene90StoredFieldsFormat.MODE_KEY])
        val docs = Lucene90StoredFieldsFormat.open(kucene, segment).use { r -> (0 until segment.maxDoc).map { r.document(it) } }
        assertEquals(StoredValue.Text("document 4321 " + "lorem ipsum dolor ".repeat(4321 % 20)), docs[4321][0].value)
        assertEquals(StoredValue.LongValue(4321L), docs[4321][1].value)

        for (ext in listOf("fdt", "fdx", "fdm")) kucene.deleteFile("${segment.name}.$ext")
        Lucene90StoredFieldsFormat.write(kucene, segment, docs, mode = Lucene90StoredFieldsFormat.BEST_COMPRESSION)
        val target = ByteBuffersDirectory()
        kucene.copyInto(target)
        DirectoryReader.open(target).use { reader ->
            reader.leaves().single().reader().checkIntegrity()
            assertEquals("document 5999 " + "lorem ipsum dolor ".repeat(5999 % 20), reader.storedFields().document(5999).get("text"))
            assertEquals(17L, reader.storedFields().document(17).getField("n").numericValue())
        }
    }
}
