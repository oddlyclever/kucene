package com.oddlyclever.kucene.nativeformat

import com.oddlyclever.kucene.compat.lucene.FieldInfos as ApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldVectors
import com.oddlyclever.kucene.compat.lucene.HnswGraphData
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.Lucene99FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99HnswVectorsFormat
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.compat.lucene.VectorEncoding as ApacheVectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as ApacheVectorSimilarity
import com.oddlyclever.kucene.store.Float16
import com.oddlyclever.kucene.store.index.FloatVectorValues
import kotlin.math.sqrt

/**
 * Pluggable optional vector section codec embedded inside a `.kseg` segment container.
 *
 * Text-only segments never invoke a vector codec and emit zero vector sections; implementations can
 * supply flat or graph-indexed KNN storage without coupling the core container format to a single
 * vector engine.
 */
public interface NativeVectorSectionCodec {
    /** Identifier stored in field attributes for fields encoded by this vector section codec. */
    public val name: String

    /**
     * Writes vector sections for non-empty vector fields in [vectorsByField] to [sectionSink].
     */
    public fun writeVectors(
        segment: ApacheSegmentInfo,
        fieldInfos: ApacheFieldInfos,
        vectorsByField: Map<String, List<Pair<Int, FloatArray>>>,
        sectionSink: KsegSectionSink,
    )

    /**
     * Opens any vector fields stored inside [ksegReader], returning a map keyed by field name.
     */
    public fun openVectors(
        segment: ApacheSegmentInfo,
        fieldInfos: ApacheFieldInfos,
        ksegReader: KsegReader,
    ): Map<String, FloatVectorValues>
}

/**
 * Default optional vector section codec using `:kucene-compat-lucene`'s `Lucene99FlatVectorsFormat` and
 * `Lucene99HnswVectorsFormat` stored inside aligned `.kseg` sections.
 */
public object Lucene99VectorSectionCodec : NativeVectorSectionCodec {
    public override val name: String = "Lucene99HnswVectorsFormat"
    private const val SUFFIX = "Lucene99HnswVectorsFormat_0"

    public override fun writeVectors(
        segment: ApacheSegmentInfo,
        fieldInfos: ApacheFieldInfos,
        vectorsByField: Map<String, List<Pair<Int, FloatArray>>>,
        sectionSink: KsegSectionSink,
    ) {
        if (vectorsByField.isEmpty()) return
        val fieldsAndGraphs = ArrayList<Pair<FieldVectors, HnswGraphData?>>()
        val fieldVectorsOnly = ArrayList<FieldVectors>()
        for (fi in fieldInfos) {
            if (fi.vectorDimension <= 0) continue
            val pairs = vectorsByField[fi.name].orEmpty().sortedBy { it.first }
            if (pairs.isEmpty()) continue
            val docs = IntArray(pairs.size) { pairs[it].first }
            val vecs = pairs.map { it.second }
            val fv = FieldVectors(
                fieldNumber = fi.number,
                encoding = fi.vectorEncoding,
                similarity = fi.vectorSimilarity,
                dimension = fi.vectorDimension,
                docs = docs,
                floatVectors = if (fi.vectorEncoding == ApacheVectorEncoding.Float32) vecs else null,
                byteVectors = if (fi.vectorEncoding == ApacheVectorEncoding.Byte) {
                    vecs.map { floats -> ByteArray(floats.size) { idx -> floats[idx].toInt().toByte() } }
                } else {
                    null
                },
            )
            fieldVectorsOnly += fv
            fieldsAndGraphs += fv to buildConnectedLevel0Graph(vecs, fi.vectorSimilarity)
        }
        if (fieldVectorsOnly.isEmpty()) return

        sectionSink.writeMultiSectionGroup { dir ->
            Lucene99FlatVectorsFormat.write(dir, segment, fieldVectorsOnly, SUFFIX)
            Lucene99HnswVectorsFormat.write(
                dir,
                segment,
                fieldsAndGraphs,
                SUFFIX,
                version = Lucene99HnswVectorsFormat.VERSION_START,
            )
        }
    }

    public override fun openVectors(
        segment: ApacheSegmentInfo,
        fieldInfos: ApacheFieldInfos,
        ksegReader: KsegReader,
    ): Map<String, FloatVectorValues> {
        val metaName = IndexFileNames.segmentFileName(segment.name, SUFFIX, Lucene99FlatVectorsFormat.META_EXTENSION)
        if (metaName !in ksegReader.sections) return emptyMap()

        val byNum = Lucene99FlatVectorsFormat.read(ksegReader.asDirectory(), segment, SUFFIX)
        val out = LinkedHashMap<String, FloatVectorValues>(byNum.size)
        for ((fieldNum, fv) in byNum) {
            val fi = fieldInfos.byNumber(fieldNum) ?: continue
            out[fi.name] = ApacheFieldVectorValues(fv)
        }
        return out
    }

    private fun buildConnectedLevel0Graph(
        vectors: List<FloatArray>,
        similarity: ApacheVectorSimilarity,
        maxConn: Int = 16,
    ): HnswGraphData {
        val n = vectors.size
        if (n == 0) return HnswGraphData(maxConn, listOf(IntArray(0)), listOf(emptyList()))
        val nodes = IntArray(n) { it }
        val adj = List(n) { src ->
            if (n == 1) {
                IntArray(0)
            } else {
                val limit = minOf(maxConn, n - 1)
                val chosen = (0 until n)
                    .filter { it != src }
                    .map { dst -> dst to scoreSimilarity(vectors[src], vectors[dst], similarity) }
                    .sortedByDescending { it.second }
                    .take(limit)
                    .map { it.first }
                    .toMutableSet()
                if (chosen.size < maxConn) {
                    chosen += (src + 1) % n
                }
                chosen.sorted().toIntArray()
            }
        }
        return HnswGraphData(maxConn, listOf(nodes), listOf(adj))
    }

    private fun scoreSimilarity(a: FloatArray, b: FloatArray, similarity: ApacheVectorSimilarity): Float {
        var dot = 0f
        for (i in a.indices) dot += a[i] * b[i]
        return when (similarity) {
            ApacheVectorSimilarity.Euclidean -> {
                var sumSq = 0f
                for (i in a.indices) {
                    val d = a[i] - b[i]
                    sumSq += d * d
                }
                1f / (1f + sumSq)
            }
            ApacheVectorSimilarity.DotProduct -> (1f + dot) * 0.5f
            ApacheVectorSimilarity.MaximumInnerProduct -> dot
            ApacheVectorSimilarity.Cosine -> {
                var na = 0f
                var nb = 0f
                for (i in a.indices) {
                    na += a[i] * a[i]
                    nb += b[i] * b[i]
                }
                val denom = sqrt(na * nb)
                if (denom == 0f) 0f else (1f + dot / denom) * 0.5f
            }
        }
    }

    private class ApacheFieldVectorValues(private val fv: FieldVectors) : FloatVectorValues() {
        override fun dimension(): Int = fv.dimension
        override fun size(): Int = fv.docs.size
        override fun vectorValue(ord: Int): FloatArray = when (fv.encoding) {
            ApacheVectorEncoding.Float32 -> fv.floatVectors!![ord]
            ApacheVectorEncoding.Byte -> {
                val raw = fv.byteVectors!![ord]
                FloatArray(fv.dimension) { idx -> raw[idx].toFloat() }
            }
            ApacheVectorEncoding.Float16 -> Float16.toFloatArray(fv.float16Vectors!![ord])
        }
        override fun ordToDoc(ord: Int): Int = fv.docs[ord]
    }
}
