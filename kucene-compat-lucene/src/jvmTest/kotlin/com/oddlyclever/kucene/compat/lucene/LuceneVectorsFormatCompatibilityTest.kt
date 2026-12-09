package com.oddlyclever.kucene.compat.lucene

import org.apache.lucene.document.Document
import org.apache.lucene.document.KnnByteVectorField
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.VectorSimilarityFunction as LuceneSimilarity
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneVectorsFormatCompatibilityTest {
    @Test
    fun vectorsAndGraphsReadAndRewriteByteIdentically() {
        val random = Random(9)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setUseCompoundFile(false)).use { w ->
            for (i in 0 until 3000) {
                w.addDocument(Document().apply {
                    add(KnnFloatVectorField("dense", FloatArray(8) { random.nextFloat() }, LuceneSimilarity.EUCLIDEAN))
                    if (i % 3 == 0) add(KnnFloatVectorField("sparse", FloatArray(4) { random.nextFloat() - 0.5f }, LuceneSimilarity.DOT_PRODUCT))
                    if (i % 2 == 0) add(KnnByteVectorField("bytes", ByteArray(6) { random.nextInt().toByte() }, LuceneSimilarity.COSINE))
                })
            }
            w.forceMerge(1)
            w.commit()
        }
        val kucene = lucene.toKucene()
        val segment = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader).segments.single().info
        val suffix = kucene.listAll().first { it.endsWith(".vem") }.removePrefix("${segment.name}_").removeSuffix(".vem")
        val vectors = Lucene99FlatVectorsFormat.read(kucene, segment, suffix)
        val graphs = Lucene99HnswVectorsFormat.read(kucene, segment, suffix)
        val fieldInfos = Lucene94FieldInfosFormat.read(kucene, segment)

        DirectoryReader.open(lucene).use { reader ->
            val leaf = reader.leaves().single().reader()
            val dense = leaf.getFloatVectorValues("dense")
            val k = vectors.getValue(fieldInfos["dense"]!!.number)
            assertEquals(dense.size(), k.docs.size)
            for (ord in listOf(0, 1, 1500, 2999)) assertContentEquals(dense.vectorValue(ord), k.floatVectors!![ord])
            val sparse = vectors.getValue(fieldInfos["sparse"]!!.number)
            assertEquals(1000, sparse.docs.size)
            assertEquals(3, sparse.docs[1])
            assertEquals(1500, vectors.getValue(fieldInfos["bytes"]!!.number).docs.size)
        }
        assertEquals(3, graphs.size)

        val files = listOf("vec", "vemf", "vex", "vem").map { "${segment.name}_$suffix.$it" }
        val originals = files.associateWith { kucene.toByteArray(it) }
        files.forEach { kucene.deleteFile(it) }
        val ordered = vectors.values.toList()
        Lucene99FlatVectorsFormat.write(kucene, segment, ordered, suffix)
        Lucene99HnswVectorsFormat.write(kucene, segment, ordered.map { it to graphs[it.fieldNumber] }, suffix)
        for (f in files) assertContentEquals(originals.getValue(f), kucene.toByteArray(f), f)
    }
}
