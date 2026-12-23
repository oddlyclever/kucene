package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.codecs.FilterCodec
import org.apache.lucene.codecs.PostingsFormat
import org.apache.lucene.codecs.bloom.BloomFilteringPostingsFormat as LuceneBloomFilteringPostingsFormat
import org.apache.lucene.codecs.bloom.FuzzySet as LuceneFuzzySet
import org.apache.lucene.codecs.lucene104.Lucene104Codec
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.store.ByteArrayDataInput
import org.apache.lucene.store.ByteArrayDataOutput
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef as LuceneBytesRef

class LuceneBloomFilterParityTest {

    @Test
    fun testFuzzySetByteExactParityWithLucene106() {
        for (n in listOf(10, 100, 1000)) {
            assertEquals(LuceneFuzzySet.getNearestSetSize(n), FuzzySet.getNearestSetSize(n))
            assertEquals(LuceneFuzzySet.getNearestSetSize(n, 0.25f), FuzzySet.getNearestSetSize(n, 0.25f))
        }

        val kSet = FuzzySet.createOptimalSet(300, 0.1023f)
        val lSet = LuceneFuzzySet.createOptimalSet(300, 0.1023f)
        assertEquals(lSet.hashCode().let { lSet.toString() }, kSet.toString())

        val items = (0 until 60).map { "item-$it-${it * 13}" }
        for (item in items) {
            kSet.addValue(item)
            lSet.addValue(LuceneBytesRef(item))
        }
        assertEquals(lSet.toString(), kSet.toString())
        assertEquals(lSet.saturation, kSet.getSaturation())
        assertEquals(lSet.estimatedUniqueValues, kSet.getEstimatedUniqueValues())

        for (probe in items + listOf("absent-a", "absent-b", "absent-c")) {
            assertEquals(lSet.contains(LuceneBytesRef(probe)).name, kSet.contains(probe).name)
        }

        val kDown = kSet.downsize(kSet.getTargetMaxSaturation())!!
        val lDown = lSet.downsize(lSet.targetMaxSaturation)!!
        assertEquals(lDown.toString(), kDown.toString())

        // Byte-exact serialization parity
        val dir = ByteArrayDirectory()
        dir.createOutput("k.bin").use { kDown.serialize(it) }
        val kBytes = dir.toByteArray("k.bin")

        val lBuf = ByteArray(kBytes.size + 64)
        val lOut = ByteArrayDataOutput(lBuf)
        lDown.serialize(lOut)
        val lBytes = lBuf.copyOf(lOut.position)
        assertContentEquals(lBytes, kBytes)

        // Cross-deserialize Lucene -> Kucene and Kucene -> Lucene
        val kFromL = dir.apply { createOutput("l.bin").use { it.writeBytes(lBytes) } }
            .openInput("l.bin").use { FuzzySet.deserialize(it) }
        assertEquals(lDown.toString(), kFromL.toString())
        val lFromK = LuceneFuzzySet.deserialize(ByteArrayDataInput(kBytes))
        assertEquals(kDown.toString(), lFromK.toString())
    }

    @Test
    fun testReadLucene106BloomFilteringPostingsFormatBlmFile() {
        val luceneDir = ByteBuffersDirectory()
        val bloomCodec = object : FilterCodec("BloomTestCodec", Lucene104Codec()) {
            private val bloomPf = LuceneBloomFilteringPostingsFormat(PostingsFormat.forName("Lucene104"))
            override fun postingsFormat(): PostingsFormat = bloomPf
        }

        val keys = (0 until 40).map { "pk-${it.toString().padStart(4, '0')}" }
        LuceneStandardAnalyzer().use { analyzer ->
            val iwc = IndexWriterConfig(analyzer)
                .setCodec(bloomCodec)
                .setUseCompoundFile(false)
            IndexWriter(luceneDir, iwc).use { writer ->
                for (k in keys) {
                    val doc = LuceneDocument()
                    doc.add(LuceneStringField("id", k, LuceneField.Store.YES))
                    writer.addDocument(doc)
                }
                writer.commit()
            }
        }

        val kDir = luceneDir.toKucene()
        val blmName = kDir.listAll().firstOrNull { it.endsWith(".blm") }
        assertNotNull(blmName, "Expected .blm file in Lucene output: ${kDir.listAll()}")

        val segReader = SegmentInfoReader { dir, _, segName, segId ->
            Lucene99SegmentInfoFormat.read(dir, segName, segId)
        }
        val segment = SegmentInfos.readLatestCommit(kDir, segReader).segments.single().info
        val infos = Lucene94FieldInfosFormat.read(kDir, segment)

        // Extract suffix if any between "<segName>_" and ".blm"
        val basePrefix = "${segment.name}_"
        val suffix = if (blmName.startsWith(basePrefix)) {
            blmName.removePrefix(basePrefix).removeSuffix(".blm")
        } else {
            ""
        }

        val blm = BloomFilterCodec.read(
            directory = kDir,
            segmentName = segment.name,
            segmentId = segment.id,
            fieldInfos = infos,
            segmentSuffix = suffix,
        )
        assertEquals("Lucene104", blm.delegatePostingsFormatName)
        val idFilter = blm.filtersByFieldName["id"]
        assertNotNull(idFilter)
        for (k in keys) {
            assertEquals(FuzzySet.ContainsResult.MAYBE, idFilter.contains(BytesRef.fromUtf8(k)))
        }

        // Writing the decoded filters back through Kucene BloomFilterCodec must produce byte-identical .blm
        val rewritten = ByteArrayDirectory()
        BloomFilterCodec.write(
            directory = rewritten,
            segmentName = segment.name,
            segmentId = segment.id,
            fieldInfos = infos,
            delegatePostingsFormatName = blm.delegatePostingsFormatName,
            filtersByFieldName = blm.filtersByFieldName,
            segmentSuffix = suffix,
        )
        assertContentEquals(kDir.toByteArray(blmName), rewritten.toByteArray(blmName))
        luceneDir.close()
    }
}
