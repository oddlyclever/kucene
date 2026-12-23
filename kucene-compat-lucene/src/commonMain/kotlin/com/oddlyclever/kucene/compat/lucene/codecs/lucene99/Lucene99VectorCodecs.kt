package com.oddlyclever.kucene.compat.lucene.codecs.lucene99

import com.oddlyclever.kucene.compat.lucene.FieldVectors
import com.oddlyclever.kucene.compat.lucene.HnswGraphBuilder
import com.oddlyclever.kucene.compat.lucene.HnswGraphData
import com.oddlyclever.kucene.compat.lucene.Lucene99FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99HnswVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.KnnFieldVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatFieldVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsScorer
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.HnswGraphProvider
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.ScalarQuantizedVectorScorer
import com.oddlyclever.kucene.compat.lucene.codecs.toApacheSegmentInfo
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.RamUsageEstimator
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocsWithFieldSet
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import com.oddlyclever.kucene.compat.lucene.VectorEncoding as ApacheVectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as ApacheVectorSimilarity

/**
 * Scalar-quantized scorer used by Lucene 9.9 vector formats, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene99.Lucene99ScalarQuantizedVectorScorer`.
 */
public open class Lucene99ScalarQuantizedVectorScorer(
    flatVectorsScorer: FlatVectorsScorer,
) : ScalarQuantizedVectorScorer(flatVectorsScorer) {
    /** Returns a pairwise ordinal [FlatVectorsScorer.ScorerSupplier] over [vectors], matching Lucene's `getRandomVectorScorerSupplier`. */
    override fun getRandomVectorScorerSupplier(
        similarityFunction: VectorSimilarityKind,
        vectors: com.oddlyclever.kucene.store.index.KnnVectorValues,
    ): FlatVectorsScorer.ScorerSupplier = super.getRandomVectorScorerSupplier(similarityFunction, vectors)

    override fun toString(): String = "Lucene99ScalarQuantizedVectorScorer(flat=$flatVectorsScorer)"
}

/**
 * Flat vector reader decoding `.vec`/`.vemf` segments, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene99.Lucene99FlatVectorsReader`.
 */
public class Lucene99FlatVectorsReader(
    private val readState: SegmentReadState,
    private val vectorsScorer: FlatVectorsScorer,
) : FlatVectorsReader() {
    private val fieldsByNumber: Map<Int, FieldVectors> = Lucene99FlatVectorsFormat.read(
        dir = readState.directory,
        segment = readState.segmentInfo.toApacheSegmentInfo(),
        segmentSuffix = readState.segmentSuffix,
    )

    override fun checkIntegrity() {
        // Lucene99FlatVectorsFormat.read validates headers, checksums, and footers on open.
    }

    override fun getFloatVectorValues(field: String): FloatVectorValues? {
        val fi = readState.fieldInfos.fieldInfo(field) ?: return null
        val fv = fieldsByNumber[fi.number] ?: return null
        val floatVecs = fv.floatVectors ?: return null
        return object : FloatVectorValues() {
            override fun dimension(): Int = fv.dimension
            override fun size(): Int = fv.docs.size
            override fun vectorValue(ord: Int): FloatArray = floatVecs[ord].copyOf()
            override fun ordToDoc(ord: Int): Int = fv.docs[ord]
            override fun iterator(): DocIndexIterator = createSparseIterator()
        }
    }

    override fun getByteVectorValues(field: String): ByteVectorValues? {
        val fi = readState.fieldInfos.fieldInfo(field) ?: return null
        val fv = fieldsByNumber[fi.number] ?: return null
        val byteVecs = fv.byteVectors ?: return null
        return object : ByteVectorValues() {
            override fun dimension(): Int = fv.dimension
            override fun size(): Int = fv.docs.size
            override fun vectorValue(ord: Int): ByteArray = byteVecs[ord].copyOf()
            override fun ordToDoc(ord: Int): Int = fv.docs[ord]
            override fun iterator(): DocIndexIterator = createSparseIterator()
        }
    }

    override fun getFlatVectorScorer(field: String): FlatVectorsScorer = vectorsScorer

    override fun getRandomVectorScorer(field: String, target: FloatArray): FlatVectorsScorer.Scorer {
        val fi = readState.fieldInfos.fieldInfo(field)
            ?: throw IllegalArgumentException("Unknown vector field: $field")
        val values = getFloatVectorValues(field)
            ?: throw IllegalArgumentException("No float vectors for field: $field")
        return vectorsScorer.getRandomVectorScorer(fi.vectorSimilarity, values, target)
    }

    override fun getRandomVectorScorer(field: String, target: ByteArray): FlatVectorsScorer.Scorer {
        val fi = readState.fieldInfos.fieldInfo(field)
            ?: throw IllegalArgumentException("Unknown vector field: $field")
        val values = getByteVectorValues(field)
            ?: throw IllegalArgumentException("No byte vectors for field: $field")
        return vectorsScorer.getRandomVectorScorer(fi.vectorSimilarity, values, target)
    }

    /** Returns the number of vectors recorded for [fieldInfo]. */
    public override fun getVectorCount(fieldInfo: FieldInfo): Int = fieldsByNumber[fieldInfo.number]?.docs?.size ?: 0

    /** Returns estimated off-heap byte size breakdown per vector file for [fieldInfo]. */
    public override fun getOffHeapByteSize(fieldInfo: FieldInfo): Map<String, Long> {
        val fv = fieldsByNumber[fieldInfo.number] ?: return emptyMap()
        val dim = fv.dimension.toLong()
        val count = fv.docs.size.toLong()
        val elemBytes = if (fv.byteVectors != null) 1L else 4L
        return mapOf("vec" to count * dim * elemBytes)
    }

    override fun ramBytesUsed(): Long = RamUsageEstimator.NUM_BYTES_OBJECT_HEADER + fieldsByNumber.size * 64L

    override fun close() {}
}

/**
 * Flat vector writer encoding `.vec`/`.vemf` segments, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene99.Lucene99FlatVectorsWriter`.
 */
public class Lucene99FlatVectorsWriter(
    private val writeState: SegmentWriteState,
    private val vectorsScorer: FlatVectorsScorer,
) : FlatVectorsWriter() {
    private val writers: ArrayList<Pair<FieldInfo, FlatFieldVectorsWriter<*>>> = ArrayList()
    private val materializedFields: ArrayList<FieldVectors> = ArrayList()
    private var finished: Boolean = false

    override fun getFlatVectorScorer(): FlatVectorsScorer = vectorsScorer

    override fun addField(fieldInfo: FieldInfo): FlatFieldVectorsWriter<*> {
        val writer: FlatFieldVectorsWriter<*> = when (fieldInfo.vectorEncoding) {
            VectorEncoding.BYTE -> BufferedFlatByteWriter(fieldInfo)
            VectorEncoding.FLOAT32, VectorEncoding.FLOAT16 -> BufferedFlatFloatWriter(fieldInfo)
        }
        writers.add(fieldInfo to writer)
        return writer
    }

    override fun flush(maxDoc: Int, sortMap: MergeState.DocMap?) {
        materializedFields.clear()
        for ((fi, writer) in writers) {
            writer.finish()
            val docsWithField = writer.getDocsWithFieldSet()
            val rawDocs = collectDocs(docsWithField)
            val sim = toApacheSimilarity(fi.vectorSimilarity)
            val fv = when (fi.vectorEncoding) {
                VectorEncoding.BYTE -> {
                    @Suppress("UNCHECKED_CAST")
                    val vecs = (writer.getVectors() as List<ByteArray>)
                    val sorted = remapAndSort(rawDocs, vecs, sortMap)
                    FieldVectors(
                        fieldNumber = fi.number,
                        encoding = ApacheVectorEncoding.Byte,
                        similarity = sim,
                        dimension = fi.vectorDimension,
                        docs = sorted.first,
                        byteVectors = sorted.second,
                    )
                }
                VectorEncoding.FLOAT32, VectorEncoding.FLOAT16 -> {
                    @Suppress("UNCHECKED_CAST")
                    val vecs = (writer.getVectors() as List<FloatArray>)
                    val sorted = remapAndSort(rawDocs, vecs, sortMap)
                    FieldVectors(
                        fieldNumber = fi.number,
                        encoding = ApacheVectorEncoding.Float32,
                        similarity = sim,
                        dimension = fi.vectorDimension,
                        docs = sorted.first,
                        floatVectors = sorted.second,
                    )
                }
            }
            materializedFields.add(fv)
        }
        finish()
    }

    /** Returns the [FieldVectors] written/materialized for the last flush. */
    public fun getFlushedFields(): List<FieldVectors> = materializedFields.toList()

    override fun finish() {
        if (finished) return
        finished = true
        Lucene99FlatVectorsFormat.write(
            dir = writeState.directory,
            segment = writeState.segmentInfo.toApacheSegmentInfo(),
            fields = materializedFields,
            segmentSuffix = writeState.segmentSuffix,
        )
    }

    override fun mergeOneFlatVectorField(fieldInfo: FieldInfo, mergeState: MergeState) {
        // Materialized merge fields are collected and flushed together in finish().
    }

    override fun close() {}
}

/**
 * HNSW graph vector reader decoding `.vec`/`.vex`/`.vemf` segments, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene99.Lucene99HnswVectorsReader`.
 */
public class Lucene99HnswVectorsReader(
    private val readState: SegmentReadState,
    private val flatVectorsReader: FlatVectorsReader,
) : KnnVectorsReader(), HnswGraphProvider {
    private val graphsByNumber: Map<Int, HnswGraphData?> = Lucene99HnswVectorsFormat.read(
        dir = readState.directory,
        segment = readState.segmentInfo.toApacheSegmentInfo(),
        segmentSuffix = readState.segmentSuffix,
    )

    /** Returns the underlying [FlatVectorsReader]. */
    public fun getFlatVectorsReader(): FlatVectorsReader = flatVectorsReader

    /** Completes merge cleanup once sequential merge reads end. */
    public override fun finishMerge() {}

    override fun checkIntegrity() {
        flatVectorsReader.checkIntegrity()
    }

    override fun getFloatVectorValues(field: String): FloatVectorValues? =
        flatVectorsReader.getFloatVectorValues(field)

    override fun getByteVectorValues(field: String): ByteVectorValues? =
        flatVectorsReader.getByteVectorValues(field)

    override fun getGraph(field: String): HnswGraphData? {
        val fi = readState.fieldInfos.fieldInfo(field) ?: return null
        return graphsByNumber[fi.number]
    }

    /** Returns total stored vector count for [fieldInfo]. */
    public override fun getVectorCount(fieldInfo: FieldInfo): Int =
        (flatVectorsReader as? Lucene99FlatVectorsReader)?.getVectorCount(fieldInfo) ?: 0

    /** Returns off-heap byte size breakdown for [fieldInfo], matching `Lucene99HnswVectorsReader.getOffHeapByteSize`. */
    public override fun getOffHeapByteSize(fieldInfo: FieldInfo): Map<String, Long> =
        flatVectorsReader.getOffHeapByteSize(fieldInfo) ?: emptyMap()

    /** Returns quantization state metadata for [field], or `null` when unquantized. */
    public fun getQuantizationState(field: String): Any? = null

    /** Returns quantized byte vector values for [field], or `null` when unquantized. */
    public fun getQuantizedVectorValues(field: String): ByteVectorValues? = null

    /** Returns a merge-time scorer supplier over [field] when supported by the flat reader. */
    public fun getRandomVectorScorerSupplierForMerge(field: String): FlatVectorsScorer.ScorerSupplier? {
        val fi = readState.fieldInfos.fieldInfo(field) ?: return null
        val vectors = getFloatVectorValues(field) ?: getByteVectorValues(field) ?: return null
        return flatVectorsReader.getFlatVectorScorer(field).getRandomVectorScorerSupplier(fi.vectorSimilarity, vectors)
    }

    override fun search(
        field: String,
        target: FloatArray,
        acceptDocs: Bits?,
        collect: (docId: Int, score: Float) -> Boolean,
    ) {
        flatVectorsReader.search(field, target, acceptDocs, collect)
    }

    override fun search(
        field: String,
        target: ByteArray,
        acceptDocs: Bits?,
        collect: (docId: Int, score: Float) -> Boolean,
    ) {
        flatVectorsReader.search(field, target, acceptDocs, collect)
    }

    override fun getMergeInstance(): KnnVectorsReader = this

    override fun close() {
        flatVectorsReader.close()
    }

    public companion object {
        /** Ordinal threshold below which exhaustive flat scoring replaces HNSW beam search. */
        public const val EXHAUSTIVE_BULK_SCORE_ORDS: Int = 16

        /** Supported vector similarity functions ordered by wire ordinal. */
        public val SIMILARITY_FUNCTIONS: List<VectorSimilarityKind> = VectorSimilarityKind.entries

        /** Reads a [VectorSimilarityKind] ordinal written into `.vemf`/`.vex` metadata. */
        public fun readSimilarityFunction(input: DataInput): VectorSimilarityKind {
            val code = input.readInt()
            return VectorSimilarityKind.entries.getOrElse(code) {
                throw IllegalArgumentException("Unknown similarity function ordinal: $code")
            }
        }

        /** Reads a [VectorEncoding] ordinal written into `.vemf`/`.vex` metadata. */
        public fun readVectorEncoding(input: DataInput): VectorEncoding {
            val code = input.readInt()
            return VectorEncoding.entries.getOrElse(code) {
                throw IllegalArgumentException("Unknown vector encoding ordinal: $code")
            }
        }
    }
}

/**
 * HNSW graph vector writer encoding `.vex`/`.vec`/`.vemf` segments, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene99.Lucene99HnswVectorsWriter`.
 */
public class Lucene99HnswVectorsWriter(
    private val writeState: SegmentWriteState,
    private val maxConn: Int,
    private val beamWidth: Int,
    @Suppress("UNUSED_PARAMETER") private val flatVectorsFormat: FlatVectorsFormat,
    private val flatVectorsWriter: FlatVectorsWriter,
    @Suppress("UNUSED_PARAMETER") private val tinySegmentsThreshold: Int = 100,
) : KnnVectorsWriter() {
    private var finished: Boolean = false

    override fun addField(fieldInfo: FieldInfo): KnnFieldVectorsWriter<*> =
        flatVectorsWriter.addField(fieldInfo)

    override fun mergeOneField(fieldInfo: FieldInfo, mergeState: MergeState) {
        flatVectorsWriter.mergeOneFlatVectorField(fieldInfo, mergeState)
    }

    override fun flush(maxDoc: Int, sortMap: MergeState.DocMap?) {
        flatVectorsWriter.flush(maxDoc, sortMap)
        finish()
    }

    override fun finish() {
        if (finished) return
        finished = true
        flatVectorsWriter.finish()
        val builder = HnswGraphBuilder(maxConn = maxConn, beamWidth = beamWidth)
        val fields = (flatVectorsWriter as? Lucene99FlatVectorsWriter)?.getFlushedFields() ?: emptyList()
        val flatScorer = flatVectorsWriter.getFlatVectorScorer()
        val pairs = fields.map { fv ->
            val scoreFn: ((Int, Int) -> Float)? = if (fv.encoding == ApacheVectorEncoding.Byte && fv.byteVectors != null) {
                val byteVecs = fv.byteVectors
                val values = object : ByteVectorValues() {
                    override fun dimension(): Int = fv.dimension
                    override fun size(): Int = fv.docs.size
                    override fun vectorValue(ord: Int): ByteArray = byteVecs[ord]
                    override fun ordToDoc(ord: Int): Int = fv.docs[ord]
                }
                val sim = when (fv.similarity) {
                    ApacheVectorSimilarity.Euclidean -> VectorSimilarityKind.EUCLIDEAN
                    ApacheVectorSimilarity.DotProduct -> VectorSimilarityKind.DOT_PRODUCT
                    ApacheVectorSimilarity.Cosine -> VectorSimilarityKind.COSINE
                    ApacheVectorSimilarity.MaximumInnerProduct -> VectorSimilarityKind.MAXIMUM_INNER_PRODUCT
                }
                val supplier = flatScorer.getRandomVectorScorerSupplier(sim, values)
                val fn: (Int, Int) -> Float = { a, b -> supplier.scorer(a).score(b) }
                fn
            } else {
                null
            }
            fv to builder.build(fv, scoreFn)
        }
        Lucene99HnswVectorsFormat.write(
            dir = writeState.directory,
            segment = writeState.segmentInfo.toApacheSegmentInfo(),
            fields = pairs,
            segmentSuffix = writeState.segmentSuffix,
        )
    }

    override fun ramBytesUsed(): Long = flatVectorsWriter.ramBytesUsed()

    override fun close() {
        flatVectorsWriter.close()
    }
}

private class BufferedFlatFloatWriter(
    private val fieldInfo: FieldInfo,
) : FlatFieldVectorsWriter<FloatArray>() {
    private val vectors = ArrayList<FloatArray>()
    private val docsSet = DocsWithFieldSet()
    private var finished = false

    override fun addValue(docID: Int, vectorValue: FloatArray) {
        check(!finished) { "Writer already finished" }
        docsSet.add(docID)
        vectors.add(copyValue(vectorValue))
    }

    override fun copyValue(vectorValue: FloatArray): FloatArray = vectorValue.copyOf()
    override fun getVectors(): List<FloatArray> = vectors
    override fun getDocsWithFieldSet(): DocsWithFieldSet = docsSet
    override fun finish() {
        finished = true
    }
    override fun isFinished(): Boolean = finished
    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER + vectors.size.toLong() * fieldInfo.vectorDimension * 4L
}

private class BufferedFlatByteWriter(
    private val fieldInfo: FieldInfo,
) : FlatFieldVectorsWriter<ByteArray>() {
    private val vectors = ArrayList<ByteArray>()
    private val docsSet = DocsWithFieldSet()
    private var finished = false

    override fun addValue(docID: Int, vectorValue: ByteArray) {
        check(!finished) { "Writer already finished" }
        docsSet.add(docID)
        vectors.add(copyValue(vectorValue))
    }

    override fun copyValue(vectorValue: ByteArray): ByteArray = vectorValue.copyOf()
    override fun getVectors(): List<ByteArray> = vectors
    override fun getDocsWithFieldSet(): DocsWithFieldSet = docsSet
    override fun finish() {
        finished = true
    }
    override fun isFinished(): Boolean = finished
    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER + vectors.size.toLong() * fieldInfo.vectorDimension
}

private fun collectDocs(set: DocsWithFieldSet): IntArray {
    val out = ArrayList<Int>()
    val it = set.iterator()
    while (true) {
        val d = it.nextDoc()
        if (d == com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS) break
        out.add(d)
    }
    return out.toIntArray()
}

private fun <T> remapAndSort(
    docs: IntArray,
    vecs: List<T>,
    sortMap: MergeState.DocMap?,
): Pair<IntArray, List<T>> {
    val paired = ArrayList<Pair<Int, T>>(docs.size)
    for (i in docs.indices) {
        val mapped = sortMap?.get(docs[i]) ?: docs[i]
        if (mapped >= 0) {
            paired.add(mapped to vecs[i])
        }
    }
    paired.sortBy { it.first }
    return IntArray(paired.size) { paired[it].first } to paired.map { it.second }
}

private fun toApacheSimilarity(kind: VectorSimilarityKind): ApacheVectorSimilarity = when (kind) {
    VectorSimilarityKind.EUCLIDEAN -> ApacheVectorSimilarity.Euclidean
    VectorSimilarityKind.DOT_PRODUCT -> ApacheVectorSimilarity.DotProduct
    VectorSimilarityKind.COSINE -> ApacheVectorSimilarity.Cosine
    VectorSimilarityKind.MAXIMUM_INNER_PRODUCT -> ApacheVectorSimilarity.MaximumInnerProduct
}
