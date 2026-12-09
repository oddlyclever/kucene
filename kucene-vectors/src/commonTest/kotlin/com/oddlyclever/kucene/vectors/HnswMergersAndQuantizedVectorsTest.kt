package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.TaskExecutor
import com.oddlyclever.kucene.VectorScorer
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.KnnVectorValues
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HnswMergersAndQuantizedVectorsTest {
    private class ArrayFloatValues(
        private val vectors: List<FloatArray>,
        private val docIds: IntArray = IntArray(vectors.size) { it },
    ) : FloatVectorValues() {
        override fun dimension(): Int = vectors[0].size
        override fun size(): Int = vectors.size
        override fun vectorValue(ord: Int): FloatArray = vectors[ord]
        override fun ordToDoc(ord: Int): Int = docIds[ord]
    }

    private class ArrayScorerSupplier(
        private val vectors: List<FloatArray>,
    ) : RandomVectorScorerSupplier {
        override fun scorer(): UpdateableRandomVectorScorer {
            var q = vectors[0]
            return object : UpdateableRandomVectorScorer {
                override fun setScoringOrdinal(node: Int) {
                    q = vectors[node]
                }

                override fun score(node: Int): Float =
                    VectorSimilarity.Cosine.compare(q, vectors[node])

                override fun maxOrd(): Int = vectors.size
            }
        }

        override fun copy(): RandomVectorScorerSupplier = ArrayScorerSupplier(vectors)
    }

    @Test
    fun testKnnVectorValuesContractsAndHelpers() {
        val values = ArrayFloatValues(
            listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(1f, 1f)),
            docIds = intArrayOf(2, 5, 9),
        )
        assertEquals(VectorEncoding.FLOAT32, values.getEncoding())
        assertEquals(8, values.getVectorByteLength())
        val accept = values.getAcceptOrds(object : Bits {
            override val length: Int = 10
            override fun get(index: Int): Boolean = index != 5
        })
        assertNotNull(accept)
        assertTrue(accept.get(0))
        assertFalse(accept.get(1))
        assertTrue(accept.get(2))

        val disi = object : DocIdSetIterator() {
            private val docs = intArrayOf(2, 5, 9)
            private var pos = -1
            override fun docID(): Int = when {
                pos < 0 -> -1
                pos >= docs.size -> NO_MORE_DOCS
                else -> docs[pos]
            }

            override fun nextDoc(): Int {
                pos++
                return docID()
            }

            override fun advance(target: Int): Int = slowAdvance(target)
            override fun cost(): Long = docs.size.toLong()
        }
        val iter = KnnVectorValues.fromDISI(disi)
        assertEquals(2, iter.nextDoc())
        assertEquals(0, iter.index())
        assertEquals(5, iter.nextDoc())
        assertEquals(1, iter.index())
    }

    @Test
    fun testIncrementalAndConcurrentHnswMerging() {
        val vecsA = List(12) { i ->
            floatArrayOf(kotlin.math.cos(i * 0.25f), kotlin.math.sin(i * 0.25f))
        }
        val vecsB = List(10) { i ->
            floatArrayOf(kotlin.math.cos((i + 12) * 0.25f), kotlin.math.sin((i + 12) * 0.25f))
        }
        val mergedVecs = vecsA + vecsB
        val graphA = HnswGraphBuilder.create(ArrayScorerSupplier(vecsA), maxConn = 4, beamWidth = 16).build(vecsA.size)
        val graphB = HnswGraphBuilder.create(ArrayScorerSupplier(vecsB), maxConn = 4, beamWidth = 16).build(vecsB.size)

        val fieldInfo = FieldInfo(
            name = "vec",
            number = 0,
            vectorDimension = 2,
            vectorEncoding = VectorEncoding.FLOAT32,
            vectorSimilarity = VectorSimilarityKind.COSINE,
        )
        val mergedValues = ArrayFloatValues(mergedVecs)

        val merger = IncrementalHnswGraphMerger(fieldInfo, ArrayScorerSupplier(mergedVecs), M = 4, beamWidth = 16)
        merger.addReader(graphA, ArrayFloatValues(vecsA), { d -> d }, null)
        merger.addReader(graphB, ArrayFloatValues(vecsB), { d -> vecsA.size + d }, null)
        val merged = merger.merge(mergedValues, InfoStream.NO_OUTPUT, mergedVecs.size)
        assertEquals(mergedVecs.size, merged.size())
        assertTrue(merged.numLevels() >= 1)

        // ConcurrentHnswMerger with TaskExecutor
        val concurrentMerger = ConcurrentHnswMerger(
            fieldInfo = fieldInfo,
            scorerSupplier = ArrayScorerSupplier(mergedVecs),
            M = 4,
            beamWidth = 16,
            taskExecutor = TaskExecutor(),
            numWorker = 2,
        )
        concurrentMerger.addReader(graphA, ArrayFloatValues(vecsA), { d -> d }, null)
        concurrentMerger.addReader(graphB, ArrayFloatValues(vecsB), { d -> vecsA.size + d }, null)
        val concurrentMerged = concurrentMerger.merge(mergedValues, InfoStream.NO_OUTPUT, mergedVecs.size)
        assertEquals(mergedVecs.size, concurrentMerged.size())

        // High deletion ratio triggers fallback rebuild cleanly
        val liveOnlyOne = object : Bits {
            override val length: Int = vecsA.size
            override fun get(index: Int): Boolean = index == 0
        }
        val deleteFallback = IncrementalHnswGraphMerger(fieldInfo, ArrayScorerSupplier(mergedVecs), M = 4, beamWidth = 16)
        deleteFallback.addReader(graphA, ArrayFloatValues(vecsA), { d -> d }, liveOnlyOne)
        val rebuilt = deleteFallback.merge(mergedValues, InfoStream.NO_OUTPUT, mergedVecs.size)
        assertEquals(mergedVecs.size, rebuilt.size())
    }

    @Test
    fun testCloseableSupplierLockAndQuantizedVectorApis() {
        var closed = false
        val supplier = ArrayScorerSupplier(listOf(floatArrayOf(1f, 0f)))
        val closeable = CloseableRandomVectorScorerSupplier.create(supplier, 1, AutoCloseable { closed = true })
        assertEquals(1, closeable.totalVectorCount())
        closeable.close()
        assertTrue(closed)

        val lock = HnswLock()
        val wl = lock.write(0, 7)
        wl.lock()
        assertEquals(1, wl.holdCount())
        wl.unlock()
        assertEquals(0, wl.holdCount())

        assertEquals(QuantizedByteVectorValues.ScalarEncoding.UNSIGNED_BYTE, QuantizedByteVectorValues.ScalarEncoding.fromNumBits(8))
        assertEquals(QuantizedByteVectorValues.ScalarEncoding.DIBIT_QUERY_NIBBLE, QuantizedByteVectorValues.ScalarEncoding.fromWireNumber(4))
        assertNull(QuantizedByteVectorValues.ScalarEncoding.fromWireNumber(99))
        assertTrue(QuantizedByteVectorValues.ScalarEncoding.SINGLE_BIT_QUERY_NIBBLE.isAsymmetric())
        assertFalse(QuantizedByteVectorValues.ScalarEncoding.PACKED_NIBBLE.isAsymmetric())

        val qv = object : LegacyQuantizedByteVectorValues() {
            override fun dimension(): Int = 4
            override fun size(): Int = 1
            override fun vectorValue(ord: Int): ByteArray = byteArrayOf(1, 2, 3, 4)
            override fun ordToDoc(ord: Int): Int = ord
            override fun getScoreCorrectionConstant(ord: Int): Float = 0.25f
        }
        assertEquals(0.25f, qv.getScoreCorrectionConstant(0))

        val reader = object : QuantizedVectorsReader {
            override fun getQuantizedVectorValues(field: String): BaseQuantizedByteVectorValues? = qv
            override fun getQuantizationState(field: String): ScalarQuantizer? = null
            override fun getRandomVectorScorerSupplierForMerge(fieldInfo: FieldInfo): CloseableRandomVectorScorerSupplier? = null
            override fun ramBytesUsed(): Long = 0L
            override fun close() {}
        }
        assertNotNull(reader.getQuantizedVectorValues("v"))
    }
}
