package com.oddlyclever.kucene.compat.lucene.codecs.bitvectors

import com.oddlyclever.kucene.compat.lucene.codecs.KnnFieldVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsScorer
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99FlatVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99FlatVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99HnswVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99HnswVectorsWriter
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.KnnVectorValues
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.jvm.JvmOverloads

/**
 * Hamming-distance vector similarity scorer for packed bit vectors (`dimension * 8` bits) stored in
 * [ByteVectorValues], matching Apache Lucene's
 * `org.apache.lucene.codecs.bitvectors.FlatBitVectorsScorer`.
 */
public open class FlatBitVectorsScorer : FlatVectorsScorer {
    override fun getRandomVectorScorerSupplier(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
    ): FlatVectorsScorer.ScorerSupplier {
        val bv = vectors as? ByteVectorValues
            ?: throw IllegalArgumentException("vectorValues must be an instance of ByteVectorValues")
        return object : FlatVectorsScorer.ScorerSupplier {
            override fun scorer(ord: Int): FlatVectorsScorer.Scorer =
                BitRandomVectorScorer(bv, bv.vectorValue(ord).copyOf())

            override fun copy(): FlatVectorsScorer.ScorerSupplier = this
        }
    }

    override fun getRandomVectorScorer(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
        target: FloatArray,
    ): FlatVectorsScorer.Scorer {
        throw UnsupportedOperationException("bit vectors do not support float[] targets")
    }

    override fun getRandomVectorScorer(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
        target: ByteArray,
    ): FlatVectorsScorer.Scorer {
        val bv = vectors as? ByteVectorValues
            ?: throw IllegalArgumentException("vectorValues must be an instance of ByteVectorValues")
        FlatVectorsScorer.checkDimensions(target.size, bv.dimension())
        return BitRandomVectorScorer(bv, target.copyOf())
    }

    override fun toString(): String = "FlatBitVectorsScorer()"

    private class BitRandomVectorScorer(
        private val vectors: ByteVectorValues,
        private val query: ByteArray,
    ) : FlatVectorsScorer.Scorer {
        private val bitDimensions: Int = vectors.dimension() * 8

        override fun score(node: Int): Float {
            val candidate = vectors.vectorValue(node)
            val xorBits = xorBitCount(query, candidate)
            return (bitDimensions - xorBits).toFloat() / bitDimensions.toFloat()
        }

        override fun maxOrd(): Int = vectors.size()
    }

    private companion object {
        fun xorBitCount(a: ByteArray, b: ByteArray): Int {
            var count = 0
            val len = minOf(a.size, b.size)
            for (i in 0 until len) {
                count += ((a[i].toInt() xor b[i].toInt()) and 0xFF).countOneBits()
            }
            return count
        }
    }
}

/**
 * HNSW [KnnVectorsFormat] storing packed binary vectors (`VectorEncoding.BYTE`) scored by bitwise
 * Hamming distance via [FlatBitVectorsScorer] over Lucene 9.9 flat and HNSW vector files
 * (`.vec`/`.vemf`/`.vex`/`.vem`), matching Apache Lucene's
 * `org.apache.lucene.codecs.bitvectors.HnswBitVectorsFormat`.
 */
public class HnswBitVectorsFormat @JvmOverloads constructor(
    /** Maximum number of bi-directional HNSW neighbor connections (`M`). */
    public val maxConn: Int = DEFAULT_MAX_CONN,
    /** Beam width explored during HNSW index construction. */
    public val beamWidth: Int = DEFAULT_BEAM_WIDTH,
    /** Number of concurrent merge workers requested. */
    public val numMergeWorkers: Int = 1,
    private val mergeExec: Any? = null,
) : KnnVectorsFormat(NAME) {

    private val flatVectorsFormat: FlatVectorsFormat = object : FlatVectorsFormat("Lucene99FlatVectorsFormat") {
        private val scorer = FlatBitVectorsScorer()

        override fun fieldsWriter(state: SegmentWriteState): FlatVectorsWriter =
            Lucene99FlatVectorsWriter(state, scorer)

        override fun fieldsReader(state: SegmentReadState): FlatVectorsReader =
            Lucene99FlatVectorsReader(state, scorer)
    }

    init {
        require(maxConn in 1..MAXIMUM_MAX_CONN) {
            "maxConn must be positive and less than or equal to $MAXIMUM_MAX_CONN; maxConn=$maxConn"
        }
        require(beamWidth in 1..MAXIMUM_BEAM_WIDTH) {
            "beamWidth must be positive and less than or equal to $MAXIMUM_BEAM_WIDTH; beamWidth=$beamWidth"
        }
        require(!(numMergeWorkers == 1 && mergeExec != null)) {
            "No executor service is needed as we'll use single thread to merge"
        }
    }

    override fun fieldsWriter(state: SegmentWriteState): KnnVectorsWriter = FlatBitVectorsWriter(
        Lucene99HnswVectorsWriter(
            writeState = state,
            maxConn = maxConn,
            beamWidth = beamWidth,
            flatVectorsFormat = flatVectorsFormat,
            flatVectorsWriter = flatVectorsFormat.fieldsWriter(state),
        ),
    )

    override fun fieldsReader(state: SegmentReadState): KnnVectorsReader = Lucene99HnswVectorsReader(
        readState = state,
        flatVectorsReader = flatVectorsFormat.fieldsReader(state),
    )

    override fun getMaxDimensions(fieldName: String): Int = DEFAULT_MAX_DIMENSIONS

    override fun toString(): String =
        "HnswBitVectorsFormat(name=$NAME, maxConn=$maxConn, beamWidth=$beamWidth, flatVectorFormat=$flatVectorsFormat)"

    private class FlatBitVectorsWriter(
        private val delegate: KnnVectorsWriter,
    ) : KnnVectorsWriter() {
        override fun mergeOneField(fieldInfo: FieldInfo, mergeState: MergeState) {
            delegate.mergeOneField(fieldInfo, mergeState)
        }

        override fun finish() {
            delegate.finish()
        }

        override fun addField(fieldInfo: FieldInfo): KnnFieldVectorsWriter<*> {
            require(fieldInfo.vectorEncoding == VectorEncoding.BYTE) {
                "HnswBitVectorsFormat only supports BYTE encoding"
            }
            return delegate.addField(fieldInfo)
        }

        override fun flush(maxDoc: Int, sortMap: MergeState.DocMap?) {
            delegate.flush(maxDoc, sortMap)
        }

        override fun close() {
            delegate.close()
        }

        override fun ramBytesUsed(): Long = delegate.ramBytesUsed()
    }

    public companion object {
        /** SPI format name (`"HnswBitVectorsFormat"`). */
        public const val NAME: String = "HnswBitVectorsFormat"

        /** Default HNSW fanout (`16`). */
        public const val DEFAULT_MAX_CONN: Int = 16

        /** Maximum allowed HNSW fanout (`512`). */
        public const val MAXIMUM_MAX_CONN: Int = 512

        /** Default construction beam width (`100`). */
        public const val DEFAULT_BEAM_WIDTH: Int = 100

        /** Maximum allowed construction beam width (`3200`). */
        public const val MAXIMUM_BEAM_WIDTH: Int = 3200
    }
}
