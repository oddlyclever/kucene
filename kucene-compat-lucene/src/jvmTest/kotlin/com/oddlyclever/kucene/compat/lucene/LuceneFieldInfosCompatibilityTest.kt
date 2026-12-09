package com.oddlyclever.kucene.compat.lucene

import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StoredField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.SegmentReader
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneFieldInfosCompatibilityTest {
    @Test
    fun fieldInfosReadAndRewriteMatchLucene() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(false)).use { writer ->
            val tv = FieldType(TextField.TYPE_STORED).apply { setStoreTermVectors(true); freeze() }
            writer.addDocument(
                Document().apply {
                    add(StringField("id", "1", Field.Store.YES))
                    add(TextField("body", "socket timeout", Field.Store.NO))
                    add(Field("tv", "with term vectors", tv))
                    add(StoredField("meta", "node-a"))
                    add(LongPoint("ts", 1234L))
                    add(NumericDocValuesField("count", 7L))
                    add(SortedSetDocValuesField("tags", BytesRef("x")))
                    add(KnnFloatVectorField("vec", floatArrayOf(0.1f, 0.2f, 0.3f)))
                },
            )
            writer.commit()
        }
        val kucene = lucene.toKucene()
        val segment = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader).segments.single().info
        val infos = Lucene94FieldInfosFormat.read(kucene, segment)

        val expected = DirectoryReader.open(lucene).use { (it.leaves().single().reader() as SegmentReader).fieldInfos }
        assertEquals(expected.size(), infos.size)
        for (l in expected) {
            val k = infos[l.name]!!
            assertEquals(l.number, k.number)
            assertEquals(l.indexOptions.name.replace("_", "").lowercase(), k.indexOptions.name.lowercase())
            assertEquals(l.docValuesType.name.replace("_", "").lowercase(), k.docValuesType.name.lowercase())
            assertEquals(l.omitsNorms(), k.omitNorms)
            assertEquals(l.hasTermVectors(), k.storeTermVectors)
            assertEquals(l.pointDimensionCount, k.pointDimensionCount)
            assertEquals(l.pointNumBytes, k.pointNumBytes)
            assertEquals(l.vectorDimension, k.vectorDimension)
            assertEquals(l.attributes(), k.attributes)
        }

        val fileName = "${segment.name}.fnm"
        val original = kucene.toByteArray(fileName)
        kucene.deleteFile(fileName)
        Lucene94FieldInfosFormat.write(kucene, segment, infos, Lucene94FieldInfosFormat.FORMAT_DOCVALUE_SKIPPER)
        assertContentEquals(original, kucene.toByteArray(fileName))
    }
}
