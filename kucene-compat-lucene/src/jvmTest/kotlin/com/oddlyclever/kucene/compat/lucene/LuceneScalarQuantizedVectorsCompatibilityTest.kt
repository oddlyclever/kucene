package com.oddlyclever.kucene.compat.lucene

import org.apache.lucene.codecs.KnnVectorsFormat
import org.apache.lucene.codecs.lucene104.Lucene104Codec as LuceneCodec
import org.apache.lucene.codecs.lucene104.Lucene104HnswScalarQuantizedVectorsFormat as LuceneHnswSq
import org.apache.lucene.document.Document
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.Field
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.KnnFloatVectorQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.quantization.QuantizedByteVectorValues.ScalarEncoding as LuceneEncoding
import org.apache.lucene.index.VectorSimilarityFunction as LuceneSimilarity
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneScalarQuantizedVectorsCompatibilityTest {
    private val dimension = 37

    private fun luceneIndex(encoding: LuceneEncoding, similarity: LuceneSimilarity, docs: Int): ByteBuffersDirectory {
        val codec = object : LuceneCodec() {
            override fun getKnnVectorsFormatForField(field: String): KnnVectorsFormat = LuceneHnswSq(encoding, 16, 100)
        }
        val dir = ByteBuffersDirectory()
        val random = Random(similarity.ordinal * 31 + encoding.ordinal)
        IndexWriter(dir, IndexWriterConfig().setCodec(codec).setUseCompoundFile(false).setRAMBufferSizeMB(256.0)).use { w ->
            for (d in 0 until docs) w.addDocument(Document().apply {
                add(StringField("id", "$d", Field.Store.NO))
                if (d % 5 != 3) {
                    val v = FloatArray(dimension) { random.nextFloat() * 2 - 1 + it * 0.01f }
                    if (similarity == LuceneSimilarity.DOT_PRODUCT) {
                        val norm = kotlin.math.sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
                        for (i in v.indices) v[i] /= norm
                    }
                    add(KnnFloatVectorField("v", v, similarity))
                }
            })
            w.commit()
        }
        return dir
    }

    private fun bytes(dir: com.oddlyclever.kucene.store.Directory, name: String): ByteArray =
        dir.openInput(name).use { input -> ByteArray(input.length.toInt()).also { input.readBytes(it, 0, it.size) } }

    @Test
    fun quantizedVectorsMatchLuceneForEveryEncodingAndSimilarity() {
        for (luceneEncoding in LuceneEncoding.entries) for (similarity in LuceneSimilarity.entries) {
            val encoding = ScalarEncoding.fromWireNumber(luceneEncoding.wireNumber)
            val label = "$encoding/$similarity"
            val lucene = luceneIndex(luceneEncoding, similarity, 400)
            val kucene = lucene.toKucene()
            val segment = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader).segments.single().info
            val suffix = Lucene104HnswScalarQuantizedVectorsFormat.SUFFIX
            val raw = Lucene99FlatVectorsFormat.read(kucene, segment, suffix)
            val quantized = Lucene104ScalarQuantizedVectorsFormat.read(kucene, segment, suffix)
            val field = quantized.values.single()
            assertEquals(encoding, field.encoding, label)
            assertEquals(320, field.quantized.size, label)
            assertContentEquals(raw.values.single().docs, field.docs, label)
            val graphs = Lucene99HnswVectorsFormat.read(kucene, segment, suffix)

            val names = listOf("vec", "vemf", "veq", "vemq", "vex", "vem").map { IndexFileNames.segmentFileName(segment.name, suffix, it) }
            val originals = names.associateWith { bytes(kucene, it) }
            names.forEach { kucene.deleteFile(it) }
            val fieldVectors = raw.values.single()
            Lucene104HnswScalarQuantizedVectorsFormat.write(kucene, segment, listOf(fieldVectors to graphs[fieldVectors.fieldNumber]), suffix, encoding)
            for (name in names) assertContentEquals(originals.getValue(name), bytes(kucene, name), "$label $name")

            val target = ByteBuffersDirectory()
            kucene.copyInto(target)
            DirectoryReader.open(target).use { reader ->
                reader.leaves().single().reader().checkIntegrity()
                val hits = IndexSearcher(reader).search(KnnFloatVectorQuery("v", FloatArray(dimension) { 0.1f }, 5), 5)
                assertTrue(hits.scoreDocs.size == 5, label)
            }
        }
    }
}
