package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput

/**
 * One field's vectors: the documents that have a vector, in ordinal order, and each vector's components.
 * Exactly one of [floatVectors], [byteVectors], or [float16Vectors] is set, matching [encoding].
 */
public class FieldVectors(
    public val fieldNumber: Int,
    public val encoding: VectorEncoding,
    public val similarity: VectorSimilarityFunction,
    public val dimension: Int,
    public val docs: IntArray,
    public val floatVectors: List<FloatArray>? = null,
    public val byteVectors: List<ByteArray>? = null,
    public val float16Vectors: List<ShortArray>? = null,
) {
    init {
        when (encoding) {
            VectorEncoding.Float32 -> require(floatVectors != null && floatVectors.size == docs.size && floatVectors.all { it.size == dimension }) {
                "Float32 fields need one float vector of $dimension components per doc"
            }
            VectorEncoding.Byte -> require(byteVectors != null && byteVectors.size == docs.size && byteVectors.all { it.size == dimension }) {
                "Byte fields need one byte vector of $dimension components per doc"
            }
            VectorEncoding.Float16 -> require(float16Vectors != null && float16Vectors.size == docs.size && float16Vectors.all { it.size == dimension }) {
                "Float16 fields need one float16 vector of $dimension components per doc"
            }
        }
    }
}

/**
 * An HNSW graph over a field's vector ordinals: for each level, the nodes on it (level 0 holds every
 * ordinal) and each node's neighbours, sorted and without duplicates.
 *
 * @property maxConn the `M` the graph was built with, recorded for readers.
 */
public class HnswGraphData(
    public val maxConn: Int,
    public val nodesByLevel: List<IntArray>,
    public val neighbors: List<List<IntArray>>,
) {
    init {
        require(nodesByLevel.size == neighbors.size) { "one neighbour list per level" }
        for (level in nodesByLevel.indices) require(nodesByLevel[level].size == neighbors[level].size) { "one neighbour array per node on level $level" }
    }

    /** Number of levels; 0 for a field written without a graph. */
    public val numLevels: Int get() = nodesByLevel.size
}

/**
 * Lucene 9.9+ flat vector storage (`.vec`/`.vemf`), compatible with Lucene's `Lucene99FlatVectorsFormat`:
 * the vectors of each field in ordinal order, little-endian, aligned (64 bytes for floats, 4 for bytes),
 * followed for sparse fields by an [IndexedDisi] doc set and a [DirectMonotonic] ordinal-to-doc map.
 */
public object Lucene99FlatVectorsFormat {
    public const val META_EXTENSION: String = "vemf"
    public const val VECTOR_DATA_EXTENSION: String = "vec"
    internal const val META_CODEC_NAME = "Lucene99FlatVectorsFormatMeta"
    internal const val VECTOR_DATA_CODEC_NAME = "Lucene99FlatVectorsFormatData"
    internal const val VERSION_CURRENT = 0
    private const val DIRECT_MONOTONIC_BLOCK_SHIFT = 16

    /** Writes [fields] for [segment] under [segmentSuffix] (Lucene's per-field formats use e.g. `Lucene99HnswVectorsFormat_0`). */
    public fun write(dir: Directory, segment: SegmentInfo, fields: List<FieldVectors>, segmentSuffix: String) {
        dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)).use { meta ->
            dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, VECTOR_DATA_EXTENSION)).use { data ->
                CodecUtil.writeIndexHeader(meta, META_CODEC_NAME, VERSION_CURRENT, segment.id, segmentSuffix)
                CodecUtil.writeIndexHeader(data, VECTOR_DATA_CODEC_NAME, VERSION_CURRENT, segment.id, segmentSuffix)
                for (field in fields) {
                    val offset = align(data, if (field.encoding == VectorEncoding.Byte) 4 else 64)
                    when (field.encoding) {
                        VectorEncoding.Float32 -> for (v in field.floatVectors!!) for (x in v) data.writeInt(x.toRawBits())
                        VectorEncoding.Byte -> for (v in field.byteVectors!!) data.writeBytes(v, 0, v.size)
                        VectorEncoding.Float16 -> for (v in field.float16Vectors!!) for (x in v) data.writeShort(x)
                    }
                    val length = data.filePointer - offset
                    meta.writeInt(field.fieldNumber)
                    meta.writeInt(field.encoding.code.toInt())
                    meta.writeInt(field.similarity.code.toInt())
                    meta.writeVLong(offset)
                    meta.writeVLong(length)
                    meta.writeVInt(field.dimension)
                    meta.writeInt(field.docs.size)
                    writeOrdToDoc(meta, data, field.docs, segment.maxDoc)
                }
                meta.writeInt(-1)
                CodecUtil.writeFooter(meta)
                CodecUtil.writeFooter(data)
            }
        }
    }

    /** Reads every field's vectors for [segment] under [segmentSuffix], keyed by field number. */
    public fun read(dir: Directory, segment: SegmentInfo, segmentSuffix: String): Map<Int, FieldVectors> {
        class Entry(
            val encoding: VectorEncoding,
            val similarity: VectorSimilarityFunction,
            val offset: Long,
            val dimension: Int,
            val docs: OrdToDoc,
        )
        val entries = LinkedHashMap<Int, Entry>()
        dir.openChecksumInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)).use { meta ->
            CodecUtil.checkIndexHeader(meta, META_CODEC_NAME, VERSION_CURRENT, VERSION_CURRENT, segment.id, segmentSuffix)
            while (true) {
                val fieldNumber = meta.readInt()
                if (fieldNumber == -1) break
                val encoding = VectorEncoding.fromCode(meta.readInt().toByte())
                val similarity = VectorSimilarityFunction.fromCode(meta.readInt().toByte())
                val offset = meta.readVLong()
                meta.readVLong()
                val dimension = meta.readVInt()
                val size = meta.readInt()
                entries[fieldNumber] = Entry(encoding, similarity, offset, dimension, readOrdToDoc(meta, size))
            }
            CodecUtil.checkFooter(meta)
        }
        dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, VECTOR_DATA_EXTENSION)).use { data ->
            CodecUtil.checkIndexHeader(data, VECTOR_DATA_CODEC_NAME, VERSION_CURRENT, VERSION_CURRENT, segment.id, segmentSuffix)
            CodecUtil.checksumEntireFile(data)
            return entries.mapValues { (fieldNumber, e) ->
                val docs = e.docs.resolve(data, segment.maxDoc)
                data.seek(e.offset)
                when (e.encoding) {
                    VectorEncoding.Float32 -> FieldVectors(fieldNumber, e.encoding, e.similarity, e.dimension, docs,
                        floatVectors = List(docs.size) { FloatArray(e.dimension) { Float.fromBits(data.readInt()) } })
                    VectorEncoding.Byte -> FieldVectors(fieldNumber, e.encoding, e.similarity, e.dimension, docs,
                        byteVectors = List(docs.size) { ByteArray(e.dimension).also { b -> data.readBytes(b, 0, b.size) } })
                    VectorEncoding.Float16 -> FieldVectors(fieldNumber, e.encoding, e.similarity, e.dimension, docs,
                        float16Vectors = List(docs.size) { ShortArray(e.dimension) { data.readShort() } })
                }
            }
        }
    }

    private fun align(out: IndexOutput, alignment: Int): Long {
        val pad = ((alignment - (out.filePointer % alignment)) % alignment).toInt()
        repeat(pad) { out.writeByte(0) }
        return out.filePointer
    }

    /** Writes the doc set of a vector field the way Lucene's `OrdToDocDISIReaderConfiguration` does. */
    internal fun writeOrdToDoc(meta: DataOutput, data: IndexOutput, docs: IntArray, maxDoc: Int) {
        when (docs.size) {
            0, maxDoc -> {
                meta.writeLong(if (docs.isEmpty()) -2 else -1)
                meta.writeLong(0L)
                meta.writeShort((-1).toShort())
                meta.writeByte((-1).toByte())
            }
            else -> {
                val offset = data.filePointer
                meta.writeLong(offset)
                val jumps = IndexedDisi.write(docs, data)
                meta.writeLong(data.filePointer - offset)
                meta.writeShort(jumps)
                meta.writeByte(IndexedDisi.DEFAULT_DENSE_RANK_POWER)
                val start = data.filePointer
                meta.writeLong(start)
                meta.writeVInt(DIRECT_MONOTONIC_BLOCK_SHIFT)
                DirectMonotonic.write(meta, data, LongArray(docs.size) { docs[it].toLong() }, DIRECT_MONOTONIC_BLOCK_SHIFT)
                meta.writeLong(data.filePointer - start)
            }
        }
    }

    internal class OrdToDoc(val docsOffset: Long, val docsLength: Long, val denseRankPower: Byte, val size: Int) {
        fun resolve(data: IndexInput, maxDoc: Int): IntArray = when (docsOffset) {
            -2L -> IntArray(0)
            -1L -> IntArray(maxDoc) { it }
            else -> IndexedDisi.read(data, docsOffset, docsLength, denseRankPower).also {
                if (it.size != size) throw CorruptIndexException("vector doc count mismatch: ${it.size} vs $size")
            }
        }
    }

    internal fun readOrdToDoc(meta: DataInput, size: Int): OrdToDoc {
        val docsOffset = meta.readLong()
        val docsLength = meta.readLong()
        meta.readShort()
        val denseRankPower = meta.readByte()
        if (docsOffset > -1) {
            meta.readLong()
            val blockShift = meta.readVInt()
            DirectMonotonic.readMeta(meta, size.toLong(), blockShift)
            meta.readLong()
        }
        return OrdToDoc(docsOffset, docsLength, denseRankPower, size)
    }
}

/**
 * Lucene 9.9+ HNSW graphs (`.vex`/`.vem`), compatible with Lucene's `Lucene99HnswVectorsFormat`. The
 * vectors themselves live in [Lucene99FlatVectorsFormat] files with the same segment suffix.
 *
 * Each node's neighbours are written as a count and sorted deltas, group-varint encoded from
 * [VERSION_GROUPVARINT] on; a [DirectMonotonic] table of per-node offsets lets readers seek to any node.
 */
public object Lucene99HnswVectorsFormat {
    public const val META_EXTENSION: String = "vem"
    public const val VECTOR_INDEX_EXTENSION: String = "vex"
    internal const val META_CODEC_NAME = "Lucene99HnswVectorsFormatMeta"
    internal const val VECTOR_INDEX_CODEC_NAME = "Lucene99HnswVectorsFormatIndex"

    /** The first format, with plain varint neighbour lists. */
    public const val VERSION_START: Int = 0

    /** The format that group-varint encodes neighbour lists; what Lucene 10 writes. */
    public const val VERSION_GROUPVARINT: Int = 1
    private const val DIRECT_MONOTONIC_BLOCK_SHIFT = 16

    /**
     * Writes graphs for [fields] (null graph for a field written without one) under [segmentSuffix].
     * The fields' vectors must be written separately with [Lucene99FlatVectorsFormat].
     */
    public fun write(dir: Directory, segment: SegmentInfo, fields: List<Pair<FieldVectors, HnswGraphData?>>, segmentSuffix: String, version: Int = VERSION_GROUPVARINT) {
        require(version == VERSION_START || version == VERSION_GROUPVARINT) { "Unsupported version $version" }
        dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)).use { meta ->
            dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, VECTOR_INDEX_EXTENSION)).use { index ->
                CodecUtil.writeIndexHeader(meta, META_CODEC_NAME, version, segment.id, segmentSuffix)
                CodecUtil.writeIndexHeader(index, VECTOR_INDEX_CODEC_NAME, version, segment.id, segmentSuffix)
                for ((field, graph) in fields) {
                    val indexOffset = index.filePointer
                    val nodeOffsets = ArrayList<Long>()
                    if (graph != null) {
                        for (level in 0 until graph.numLevels) {
                            for (neighbors in graph.neighbors[level]) {
                                val start = index.filePointer
                                val deltas = IntArray(neighbors.size)
                                var n = 0
                                for (i in neighbors.indices) {
                                    if (i > 0 && neighbors[i] == neighbors[i - 1]) continue
                                    deltas[n] = if (i == 0) neighbors[i] else neighbors[i] - neighbors[i - 1]
                                    n++
                                }
                                index.writeVInt(n)
                                if (version >= VERSION_GROUPVARINT) GroupVInt.write(index, deltas, n) else for (i in 0 until n) index.writeVInt(deltas[i])
                                nodeOffsets += index.filePointer - start
                            }
                        }
                    }
                    val indexLength = index.filePointer - indexOffset
                    meta.writeInt(field.fieldNumber)
                    meta.writeInt(field.encoding.code.toInt())
                    meta.writeInt(field.similarity.code.toInt())
                    meta.writeVLong(indexOffset)
                    meta.writeVLong(indexLength)
                    meta.writeVInt(field.dimension)
                    meta.writeInt(field.docs.size)
                    meta.writeVInt(graph?.maxConn ?: 16)
                    if (graph == null) {
                        meta.writeVInt(0)
                    } else {
                        meta.writeVInt(graph.numLevels)
                        for (level in 1 until graph.numLevels) {
                            val nodes = graph.nodesByLevel[level]
                            meta.writeVInt(nodes.size)
                            for (i in nodes.indices) meta.writeVInt(if (i == 0) nodes[0] else nodes[i] - nodes[i - 1])
                        }
                        val start = index.filePointer
                        meta.writeLong(start)
                        meta.writeVInt(DIRECT_MONOTONIC_BLOCK_SHIFT)
                        var sum = 0L
                        val cumulative = LongArray(nodeOffsets.size) { i -> sum.also { sum += nodeOffsets[i] } }
                        DirectMonotonic.write(meta, index, cumulative, DIRECT_MONOTONIC_BLOCK_SHIFT)
                        meta.writeLong(index.filePointer - start)
                    }
                }
                meta.writeInt(-1)
                CodecUtil.writeFooter(meta)
                CodecUtil.writeFooter(index)
            }
        }
    }

    /** Reads every field's graph for [segment] under [segmentSuffix], keyed by field number; null for a field without a graph. */
    public fun read(dir: Directory, segment: SegmentInfo, segmentSuffix: String): Map<Int, HnswGraphData?> {
        class Entry(val indexOffset: Long, val size: Int, val maxConn: Int, val nodesByLevel: List<IntArray>, val offsetsStart: Long, val offsetsMeta: DirectMonotonic.Meta?)
        val entries = LinkedHashMap<Int, Entry>()
        val version = dir.openChecksumInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)).use { meta ->
            val version = CodecUtil.checkIndexHeader(meta, META_CODEC_NAME, VERSION_START, VERSION_GROUPVARINT, segment.id, segmentSuffix)
            while (true) {
                val fieldNumber = meta.readInt()
                if (fieldNumber == -1) break
                meta.readInt() // encoding
                meta.readInt() // similarity
                val indexOffset = meta.readVLong()
                meta.readVLong()
                meta.readVInt() // dimension
                val size = meta.readInt()
                val maxConn = meta.readVInt()
                val numLevels = meta.readVInt()
                val levels = ArrayList<IntArray>()
                var numOffsets = 0L
                for (level in 0 until numLevels) {
                    if (level == 0) {
                        levels += IntArray(size) { it }
                        numOffsets += size
                    } else {
                        val n = meta.readVInt()
                        val nodes = IntArray(n)
                        for (i in 0 until n) nodes[i] = if (i == 0) meta.readVInt() else nodes[i - 1] + meta.readVInt()
                        levels += nodes
                        numOffsets += n
                    }
                }
                var offsetsStart = 0L
                var offsetsMeta: DirectMonotonic.Meta? = null
                if (numOffsets > 0) {
                    offsetsStart = meta.readLong()
                    val blockShift = meta.readVInt()
                    offsetsMeta = DirectMonotonic.readMeta(meta, numOffsets, blockShift)
                    meta.readLong()
                }
                entries[fieldNumber] = Entry(indexOffset, size, maxConn, levels, offsetsStart, offsetsMeta)
            }
            CodecUtil.checkFooter(meta)
            version
        }
        dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, VECTOR_INDEX_EXTENSION)).use { index ->
            CodecUtil.checkIndexHeader(index, VECTOR_INDEX_CODEC_NAME, version, version, segment.id, segmentSuffix)
            CodecUtil.checksumEntireFile(index)
            return entries.mapValues { (_, e) ->
                val offsetsMeta = e.offsetsMeta ?: return@mapValues null
                var ordinal = 0L
                val neighbors = e.nodesByLevel.map { nodes ->
                    List(nodes.size) {
                        val nodeOffset = DirectMonotonic.get(offsetsMeta, index, e.offsetsStart, ordinal++)
                        index.seek(e.indexOffset + nodeOffset)
                        val count = index.readVInt()
                        val values = if (version >= VERSION_GROUPVARINT) GroupVInt.read(index, count) else IntArray(count) { index.readVInt() }
                        for (i in 1 until count) values[i] += values[i - 1]
                        values
                    }
                }
                HnswGraphData(e.maxConn, e.nodesByLevel, neighbors)
            }
        }
    }
}
