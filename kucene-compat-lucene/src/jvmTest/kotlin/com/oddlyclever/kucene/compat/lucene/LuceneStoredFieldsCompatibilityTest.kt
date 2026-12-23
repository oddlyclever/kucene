package com.oddlyclever.kucene.compat.lucene

import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.StoredField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneStoredFieldsCompatibilityTest {
    private fun luceneDoc(i: Int, random: Random): Document = Document().apply {
        add(StoredField("title", "document number $i " + "lorem ipsum ".repeat(i % 13)))
        add(StoredField("n", i))
        add(StoredField("big", i.toLong() * 86_400_000L))
        add(StoredField("ts", 1_700_000_000_000L + i))
        add(StoredField("f", i / 3.0f))
        add(StoredField("d", if (i % 2 == 0) i.toDouble() else -i / 7.0))
        add(StoredField("raw", BytesRef(ByteArray(i % 50) { (it * i).toByte() })))
        if (i % 500 == 0) add(StoredField("huge", "x".repeat(200_000) + random.nextInt()))
    }

    private fun build(count: Int): ByteBuffersDirectory {
        val dir = ByteBuffersDirectory()
        val random = Random(3)
        IndexWriter(dir, IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(false)).use { w ->
            for (i in 0 until count) w.addDocument(luceneDoc(i, random))
            w.forceMerge(1)
            w.commit()
        }
        return dir
    }

    private fun luceneValues(reader: DirectoryReader, doc: Int): List<Pair<String, Any>> =
        reader.storedFields().document(doc).fields.map { f ->
            f.name() to (f.numericValue() ?: f.binaryValue()?.let { it.bytes.copyOfRange(it.offset, it.offset + it.length).toList() } ?: f.stringValue())
        }

    private fun kuceneValues(values: List<StoredFieldValue>, names: Map<Int, String>): List<Pair<String, Any>> = values.map { v ->
        names.getValue(v.fieldNumber) to when (val x = v.value) {
            is StoredValue.Text -> x.value
            is StoredValue.Bytes -> x.value.toList()
            is StoredValue.IntValue -> x.value
            is StoredValue.LongValue -> x.value
            is StoredValue.FloatValue -> x.value
            is StoredValue.DoubleValue -> x.value
        }
    }

    @Test
    fun kuceneReadsLuceneStoredFields() {
        val lucene = build(3000)
        val kucene = lucene.toKucene()
        val segment = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader).segments.single().info
        val names = Lucene94FieldInfosFormat.read(kucene, segment).associate { it.number to it.name }
        DirectoryReader.open(lucene).use { reader ->
            Lucene90StoredFieldsFormat.open(kucene, segment).use { stored ->
                for (doc in listOf(0, 1, 2, 499, 500, 501, 1023, 1024, 2047, 2999)) {
                    val l = luceneValues(reader, doc)
                    val k = kuceneValues(stored.document(doc), names)
                    assertEquals(l.size, k.size, "doc $doc field count")
                    for ((a, b) in l.zip(k)) assertEquals("${a.first}=${a.second}:${a.second::class.simpleName}", "${b.first}=${b.second}:${b.second::class.simpleName}", "doc $doc")
                }
            }
        }
    }

    @Test
    fun luceneReadsStoredFieldsKuceneRewrites() {
        val lucene = build(3000)
        val kucene = lucene.toKucene()
        val infos = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader)
        val segment = infos.segments.single().info
        val docs = Lucene90StoredFieldsFormat.open(kucene, segment).use { s -> (0 until segment.maxDoc).map { s.document(it) } }
        for (ext in listOf("fdt", "fdx", "fdm")) kucene.deleteFile("${segment.name}.$ext")
        val originals = listOf("fdt", "fdx", "fdm").associateWith { lucene.toKucene().toByteArray("${segment.name}.$it") }
        Lucene90StoredFieldsFormat.write(kucene, segment, docs)
        for ((ext, bytes) in originals) kotlin.test.assertContentEquals(bytes, kucene.toByteArray("${segment.name}.$ext"), "byte-identical .$ext")

        val target = ByteBuffersDirectory()
        kucene.copyInto(target)
        val expected = build(3000)
        DirectoryReader.open(target).use { reader ->
            DirectoryReader.open(expected).use { original ->
                for (doc in listOf(0, 7, 500, 1024, 2999)) assertEquals(luceneValues(original, doc), luceneValues(reader, doc), "doc $doc")
                reader.leaves().single().reader().checkIntegrity()
            }
        }
    }
}
