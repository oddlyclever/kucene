package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.KnnByteVectorQuery
import com.oddlyclever.kucene.KnnFloatVectorQuery
import com.oddlyclever.kucene.LateInteractionField
import com.oddlyclever.kucene.LateInteractionRescorer
import com.oddlyclever.kucene.PatienceKnnVectorQuery
import com.oddlyclever.kucene.RescoreTopNQuery
import com.oddlyclever.kucene.SeededKnnVectorQuery
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import org.apache.lucene.document.BinaryDocValuesField
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.KnnByteVectorField
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.LateInteractionField as LLateInteractionField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.search.BinarySortField
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.KnnByteVectorQuery as LKnnByteVectorQuery
import org.apache.lucene.search.KnnFloatVectorQuery as LKnnFloatVectorQuery
import org.apache.lucene.search.LateInteractionRescorer as LLateInteractionRescorer
import org.apache.lucene.search.PatienceKnnVectorQuery as LPatienceKnnVectorQuery
import org.apache.lucene.search.RescoreTopNQuery as LRescoreTopNQuery
import org.apache.lucene.search.SeededKnnVectorQuery as LSeededKnnVectorQuery
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.SortField as LSortField
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneLateInteractionBinarySortAndKnnParityTest {
    private fun copyToByteArrayDir(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) {
            lucene.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return dir
    }

    @Test
    fun lateInteractionBinarySortAndKnnWrappersMatchLucene10() {
        val m0 = arrayOf(floatArrayOf(1.0f, 0.0f), floatArrayOf(0.0f, 1.0f))
        val m1 = arrayOf(floatArrayOf(0.8f, 0.6f), floatArrayOf(0.2f, 0.9f))
        val m2 = arrayOf(floatArrayOf(0.1f, 0.99f), floatArrayOf(0.5f, 0.5f))
        val qVec = arrayOf(floatArrayOf(0.85f, 0.52f), floatArrayOf(0.4f, 0.91f))

        // Byte-for-byte LateInteractionField wire format check
        val lEncoded = LLateInteractionField.encode(m1)
        val kEncoded = LateInteractionField.encode(m1)
        assertContentEquals(lEncoded.bytes.copyOfRange(lEncoded.offset, lEncoded.offset + lEncoded.length), kEncoded)
        val kDecoded = LateInteractionField.decode(lEncoded.bytes.copyOfRange(lEncoded.offset, lEncoded.offset + lEncoded.length))
        assertContentEquals(m1[0], kDecoded[0])
        assertContentEquals(m1[1], kDecoded[1])

        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun add(
                id: String,
                body: String,
                bin: ByteArray?,
                li: Array<FloatArray>?,
                fv: FloatArray,
                bv: ByteArray,
            ) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                if (bin != null) add(BinaryDocValuesField("bin", BytesRef(bin)))
                if (li != null) add(LLateInteractionField("li", li))
                add(KnnFloatVectorField("fv", fv, VectorSimilarityFunction.COSINE))
                add(KnnByteVectorField("bv", bv, VectorSimilarityFunction.DOT_PRODUCT))
            }
            w.addDocument(add("0", "red blue red", byteArrayOf(0x02, 0x01), m0, floatArrayOf(1.0f, 0.0f), byteArrayOf(10, 0)))
            w.addDocument(add("1", "red green", byteArrayOf(0x7F), m1, floatArrayOf(0.8f, 0.6f), byteArrayOf(8, 5)))
            w.addDocument(add("2", "red yellow", byteArrayOf(0x80.toByte()), m2, floatArrayOf(0.3f, 0.9f), byteArrayOf(3, 9)))
            w.addDocument(add("3", "red", null, null, floatArrayOf(0.0f, 1.0f), byteArrayOf(0, 10)))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ks = IndexSearcher(kr)
                val lTermQ = LTermQuery(Term("body", "red"))
                val kTermQ = TermQuery("body", "red")

                // 1. LateInteractionRescorer & RescoreTopNQuery.createLateInteractionQuery across similarities
                val lFirst = ls.search(lTermQ, 10)
                val kFirst = ks.search(kTermQ, 10)
                for ((lSimFunc, kSimKind) in listOf(
                    VectorSimilarityFunction.COSINE to VectorSimilarityKind.COSINE,
                    VectorSimilarityFunction.DOT_PRODUCT to VectorSimilarityKind.DOT_PRODUCT,
                    VectorSimilarityFunction.EUCLIDEAN to VectorSimilarityKind.EUCLIDEAN,
                    VectorSimilarityFunction.MAXIMUM_INNER_PRODUCT to VectorSimilarityKind.MAXIMUM_INNER_PRODUCT,
                )) {
                    val lRescored = LLateInteractionRescorer.create("li", qVec, lSimFunc).rescore(ls, lFirst, 10)
                    val kRescored = LateInteractionRescorer.create("li", qVec, kSimKind).rescore(ks, kFirst, 10)
                    assertEquals(lRescored.scoreDocs.map { it.doc }, kRescored.scoreDocs.map { it.docId }, "$kSimKind docs")
                    for (i in lRescored.scoreDocs.indices) {
                        assertTrue(abs(lRescored.scoreDocs[i].score - kRescored.scoreDocs[i].score) < 1e-5, "$kSimKind score[$i]")
                    }

                    val lFirstForFallback = ls.search(lTermQ, 10)
                    val lFallback = LLateInteractionRescorer.withFallbackToFirstPassScore("li", qVec, lSimFunc).rescore(ls, lFirstForFallback, 10)
                    val kFallback = LateInteractionRescorer.withFallbackToFirstPassScore("li", qVec, kSimKind).rescore(ks, kFirst, 10)
                    assertEquals(lFallback.scoreDocs.map { it.doc }, kFallback.scoreDocs.map { it.docId }, "$kSimKind fallback docs")
                    for (i in lFallback.scoreDocs.indices) {
                        assertTrue(abs(lFallback.scoreDocs[i].score - kFallback.scoreDocs[i].score) < 1e-5, "$kSimKind fallback[$i]")
                    }
                }

                val ltTopN = ls.search(LRescoreTopNQuery.createLateInteractionQuery(lTermQ, 2, "li", qVec, VectorSimilarityFunction.COSINE), 10)
                val ktTopN = ks.search(RescoreTopNQuery.createLateInteractionQuery(kTermQ, 2, "li", qVec, VectorSimilarityKind.COSINE), 10)
                assertEquals(ltTopN.scoreDocs.map { it.doc }, ktTopN.scoreDocs.map { it.docId })
                for (i in ltTopN.scoreDocs.indices) {
                    assertTrue(abs(ltTopN.scoreDocs[i].score - ktTopN.scoreDocs[i].score) < 1e-5)
                }

                // 2. BinarySortField parity across reverse and missingFirst / missingLast
                for ((lSort, kSort) in listOf(
                    LSort(BinarySortField("bin", false)) to Sort.of(SortField.Binary("bin", reverse = false, missingLast = false)),
                    LSort(BinarySortField("bin", false, LSortField.STRING_LAST)) to Sort.of(SortField.Binary("bin", reverse = false, missingLast = true)),
                    LSort(BinarySortField("bin", true)) to Sort.of(SortField.Binary("bin", reverse = true, missingLast = false)),
                    LSort(BinarySortField("bin", true, LSortField.STRING_LAST)) to Sort.of(SortField.Binary("bin", reverse = true, missingLast = true)),
                )) {
                    val lsSorted = ls.search(lTermQ, 10, lSort)
                    val ksSorted = ks.search(kTermQ, 10, kSort)
                    assertEquals(lsSorted.scoreDocs.map { it.doc }, ksSorted.scoreDocs.map { it.docId }, "BinarySort $kSort")
                }

                // 3. SeededKnnVectorQuery & PatienceKnnVectorQuery parity
                val lfKnn = LKnnFloatVectorQuery("fv", floatArrayOf(1f, 0f), 3)
                val kfKnn = KnnFloatVectorQuery("fv", floatArrayOf(1f, 0f), 3)
                val lbKnn = LKnnByteVectorQuery("bv", byteArrayOf(10, 0), 3)
                val kbKnn = KnnByteVectorQuery("bv", byteArrayOf(10, 0), 3)

                val lSeededF = LSeededKnnVectorQuery.fromFloatQuery(lfKnn, lTermQ)
                val kSeededF = SeededKnnVectorQuery.fromFloatQuery(kfKnn, kTermQ)
                val lSeededB = LSeededKnnVectorQuery.fromByteQuery(lbKnn, lTermQ)
                val kSeededB = SeededKnnVectorQuery.fromByteQuery(kbKnn, kTermQ)

                for ((lq, kq, label) in listOf<Triple<org.apache.lucene.search.Query, com.oddlyclever.kucene.Query, String>>(
                    Triple(lSeededF, kSeededF, "SeededFloat"),
                    Triple(lSeededB, kSeededB, "SeededByte"),
                    Triple(LPatienceKnnVectorQuery.fromFloatQuery(lfKnn), PatienceKnnVectorQuery.fromFloatQuery(kfKnn), "PatienceFloat"),
                    Triple(LPatienceKnnVectorQuery.fromByteQuery(lbKnn), PatienceKnnVectorQuery.fromByteQuery(kbKnn), "PatienceByte"),
                    Triple(LPatienceKnnVectorQuery.fromSeededQuery(lSeededF), PatienceKnnVectorQuery.fromSeededQuery(kSeededF), "PatienceSeeded"),
                )) {
                    val lt = ls.search(lq, 3)
                    val kt = ks.search(kq, 3)
                    assertEquals(lt.scoreDocs.map { it.doc }, kt.scoreDocs.map { it.docId }, "$label docs")
                    for (i in lt.scoreDocs.indices) {
                        assertTrue(abs(lt.scoreDocs[i].score - kt.scoreDocs[i].score) < 1e-5, "$label score[$i]")
                    }
                }
            }
        }
    }
}
