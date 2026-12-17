package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput

/**
 * Read-only HNSW vector formats of Lucene 9.0 to 9.8 (`Lucene90HnswVectorsFormat`, `Lucene91HnswVectorsFormat`,
 * `lucene92HnswVectorsFormat`, `Lucene94HnswVectorsFormat`, `Lucene95HnswVectorsFormat`), as Lucene 10.6's
 * `lucene-backward-codecs` reads them: each keeps its vectors and graph together in `.vem`/`.vec`/`.vex` files.
 */
public object Lucene9xHnswVectorsFormats {
    /** The per-field format names (`PerFieldKnnVectorsFormat.format`) these readers handle. */
    public val FORMAT_NAMES: Set<String> = setOf(
        "Lucene90HnswVectorsFormat", "Lucene91HnswVectorsFormat", "lucene92HnswVectorsFormat",
        "Lucene94HnswVectorsFormat", "Lucene95HnswVectorsFormat",
    )

    /** One field's vectors and HNSW graph. */
    public class FieldData(public val vectors: FieldVectors, public val graph: HnswGraphData?)

    private class Entry(
        val encoding: VectorEncoding,
        val similarity: VectorSimilarityFunction,
        val dataOffset: Long,
        val indexOffset: Long,
        val indexLength: Long,
        val dimension: Int,
        val size: Int,
        val docs: (IndexInput, Int) -> IntArray,
        val maxConn: Int,
        val nodesByLevel: List<IntArray>,
        /** Byte offset of each graph node's neighbour list within the graph data, level by level. */
        val nodeOffsets: (IndexInput) -> List<LongArray>,
        val neighbourCoding: NeighbourCoding,
    )

    private enum class NeighbourCoding { VIntDeltaCountInt, IntCountInt, VIntDeltaCountVInt }

    /**
     * Reads every field of [format] for [segment] under [segmentSuffix] (for example `Lucene95HnswVectorsFormat_0`),
     * keyed by field number.
     *
     * @throws CorruptIndexException if a file's header, checksum or contents do not match the format.
     */
    public fun read(dir: Directory, segment: SegmentInfo, format: String, segmentSuffix: String): Map<Int, FieldData> {
        val (codecPrefix, versionCurrent) = when (format) {
            "Lucene90HnswVectorsFormat" -> "Lucene90HnswVectorsFormat" to 0
            "Lucene91HnswVectorsFormat" -> "Lucene91HnswVectorsFormat" to 0
            "lucene92HnswVectorsFormat" -> "lucene92HnswVectorsFormat" to 0
            "Lucene94HnswVectorsFormat" -> "lucene94HnswVectorsFormat" to 1
            "Lucene95HnswVectorsFormat" -> "Lucene95HnswVectorsFormat" to 1
            else -> throw IllegalArgumentException("not a Lucene 9.0-9.8 vectors format: $format")
        }
        val entries = LinkedHashMap<Int, Entry>()
        val version = dir.openChecksumInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, "vem")).use { meta ->
            val version = CodecUtil.checkIndexHeader(meta, "${codecPrefix}Meta", 0, versionCurrent, segment.id, segmentSuffix)
            while (true) {
                val fieldNumber = meta.readInt()
                if (fieldNumber == -1) break
                entries[fieldNumber] = when (format) {
                    "Lucene90HnswVectorsFormat" -> readLucene90(meta)
                    "Lucene91HnswVectorsFormat" -> readLucene91(meta)
                    "lucene92HnswVectorsFormat" -> readLucene92Or94(meta, VectorEncoding.Float32)
                    "Lucene94HnswVectorsFormat" -> readLucene92Or94(meta, readEncoding(meta))
                    else -> readLucene95(meta, readEncoding(meta))
                }
            }
            CodecUtil.checkFooter(meta)
            version
        }
        dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, "vec")).use { data ->
            CodecUtil.checkIndexHeader(data, "${codecPrefix}Data", version, version, segment.id, segmentSuffix)
            CodecUtil.checksumEntireFile(data)
            dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, "vex")).use { index ->
                CodecUtil.checkIndexHeader(index, "${codecPrefix}Index", version, version, segment.id, segmentSuffix)
                CodecUtil.checksumEntireFile(index)
                return entries.mapValues { (fieldNumber, e) ->
                    val docs = e.docs(data, segment.maxDoc)
                    if (docs.size != e.size) throw CorruptIndexException("vector doc count mismatch: ${docs.size} vs ${e.size}")
                    data.seek(e.dataOffset)
                    val vectors = when (e.encoding) {
                        VectorEncoding.Float32 -> FieldVectors(fieldNumber, e.encoding, e.similarity, e.dimension, docs,
                            floatVectors = List(e.size) { FloatArray(e.dimension) { Float.fromBits(data.readInt()) } })
                        VectorEncoding.Byte -> FieldVectors(fieldNumber, e.encoding, e.similarity, e.dimension, docs,
                            byteVectors = List(e.size) { ByteArray(e.dimension).also { b -> data.readBytes(b, 0, b.size) } })
                        VectorEncoding.Float16 -> throw CorruptIndexException("float16 vectors in a Lucene 9 vectors format")
                    }
                    FieldData(vectors, readGraph(index, e))
                }
            }
        }
    }

    private fun readGraph(index: IndexInput, e: Entry): HnswGraphData? {
        if (e.size == 0 || e.nodesByLevel.isEmpty() || e.indexLength == 0L) return null
        val offsets = e.nodeOffsets(index)
        val neighbors = e.nodesByLevel.mapIndexed { level, nodes ->
            List(nodes.size) { i ->
                index.seek(e.indexOffset + offsets[level][i])
                when (e.neighbourCoding) {
                    NeighbourCoding.VIntDeltaCountInt -> {
                        val count = index.readInt()
                        var arc = -1
                        IntArray(count) { arc += index.readVInt(); arc }
                    }
                    NeighbourCoding.IntCountInt -> {
                        val count = index.readInt()
                        IntArray(count) { index.readInt() }
                    }
                    NeighbourCoding.VIntDeltaCountVInt -> {
                        val count = index.readVInt()
                        val values = IntArray(count) { index.readVInt() }
                        for (k in 1 until count) values[k] += values[k - 1]
                        values
                    }
                }
            }
        }
        return HnswGraphData(e.maxConn, e.nodesByLevel, neighbors)
    }

    private fun readEncoding(meta: DataInput): VectorEncoding {
        val id = meta.readInt()
        if (id < 0 || id > 1) throw CorruptIndexException("Invalid vector encoding id: $id")
        return VectorEncoding.fromCode(id.toByte())
    }

    private fun readSimilarity(meta: DataInput): VectorSimilarityFunction {
        val id = meta.readInt()
        if (id < 0 || id > 3) throw CorruptIndexException("Invalid similarity function id: $id")
        return VectorSimilarityFunction.fromCode(id.toByte())
    }

    /** Lucene 9.0: one level, explicit doc per ordinal, vint-delta neighbour lists at per-node offsets. */
    private fun readLucene90(meta: DataInput): Entry {
        val similarity = readSimilarity(meta)
        val dataOffset = meta.readVLong()
        meta.readVLong()
        val indexOffset = meta.readVLong()
        val indexLength = meta.readVLong()
        val dimension = meta.readInt()
        val size = meta.readInt()
        val ordToDoc = IntArray(size) { meta.readVInt() }
        val ordOffsets = LongArray(size)
        var offset = 0L
        for (i in 0 until size) {
            offset += meta.readVLong()
            ordOffsets[i] = offset
        }
        return Entry(
            VectorEncoding.Float32, similarity, dataOffset, indexOffset, indexLength, dimension, size,
            { _, _ -> ordToDoc }, 0, listOf(IntArray(size) { it }), { listOf(ordOffsets) }, NeighbourCoding.VIntDeltaCountInt,
        )
    }

    /** Lucene 9.1: levels of fixed-size `maxConn + 1` int slots, dense or explicit docs. */
    private fun readLucene91(meta: DataInput): Entry {
        val similarity = readSimilarity(meta)
        val dataOffset = meta.readVLong()
        meta.readVLong()
        val indexOffset = meta.readVLong()
        val indexLength = meta.readVLong()
        val dimension = meta.readInt()
        val size = meta.readInt()
        val ordToDoc: IntArray? = when (val marker = meta.readByte().toInt()) {
            -1 -> null
            0 -> IntArray(size) { meta.readInt() }
            else -> throw CorruptIndexException("Invalid dense/sparse marker: $marker")
        }
        val maxConn = meta.readInt()
        val nodesByLevel = readIntLevels(meta, size)
        val slot = (1L + maxConn) * 4
        val offsets = fixedOffsets(nodesByLevel, size, slot, slot)
        return Entry(
            VectorEncoding.Float32, similarity, dataOffset, indexOffset, indexLength, dimension, size,
            { _, _ -> ordToDoc ?: IntArray(size) { it } }, maxConn, nodesByLevel, { offsets }, NeighbourCoding.IntCountInt,
        )
    }

    /** Lucene 9.2-9.4: as 9.1 with level 0 slots of `2 * M + 1` ints and an `IndexedDISI` doc set. */
    private fun readLucene92Or94(meta: DataInput, encoding: VectorEncoding): Entry {
        val similarity = readSimilarity(meta)
        val dataOffset = meta.readVLong()
        meta.readVLong()
        val indexOffset = meta.readVLong()
        val indexLength = meta.readVLong()
        val dimension = meta.readInt()
        val size = meta.readInt()
        val ordToDoc = Lucene99FlatVectorsFormat.readOrdToDoc(meta, size)
        val m = meta.readInt()
        val nodesByLevel = readIntLevels(meta, size)
        val offsets = fixedOffsets(nodesByLevel, size, (1L + 2L * m) * 4, (1L + m) * 4)
        return Entry(
            encoding, similarity, dataOffset, indexOffset, indexLength, dimension, size,
            { data, maxDoc -> ordToDoc.resolve(data, maxDoc) }, m, nodesByLevel, { offsets }, NeighbourCoding.IntCountInt,
        )
    }

    /** Lucene 9.5-9.8: vint-delta neighbour lists located through a `DirectMonotonic` offsets table. */
    private fun readLucene95(meta: DataInput, encoding: VectorEncoding): Entry {
        val similarity = readSimilarity(meta)
        val dataOffset = meta.readVLong()
        meta.readVLong()
        val indexOffset = meta.readVLong()
        val indexLength = meta.readVLong()
        val dimension = meta.readVInt()
        val size = meta.readInt()
        val ordToDoc = Lucene99FlatVectorsFormat.readOrdToDoc(meta, size)
        val m = meta.readVInt()
        val numLevels = meta.readVInt()
        val nodesByLevel = ArrayList<IntArray>(numLevels)
        var numOffsets = 0L
        for (level in 0 until numLevels) {
            if (level == 0) {
                nodesByLevel += IntArray(size) { it }
                numOffsets += size
            } else {
                val n = meta.readVInt()
                val nodes = IntArray(n)
                for (i in 0 until n) nodes[i] = if (i == 0) meta.readVInt() else nodes[i - 1] + meta.readVInt()
                nodesByLevel += nodes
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
        val offsets: (IndexInput) -> List<LongArray> = { index ->
            var ordinal = 0L
            nodesByLevel.map { nodes -> LongArray(nodes.size) { DirectMonotonic.get(offsetsMeta!!, index, offsetsStart, ordinal++) } }
        }
        return Entry(
            encoding, similarity, dataOffset, indexOffset, indexLength, dimension, size,
            { data, maxDoc -> ordToDoc.resolve(data, maxDoc) }, m, if (numOffsets > 0) nodesByLevel else emptyList(), offsets,
            NeighbourCoding.VIntDeltaCountVInt,
        )
    }

    private fun readIntLevels(meta: DataInput, size: Int): List<IntArray> {
        val numLevels = meta.readInt()
        return List(numLevels) { level ->
            val n = meta.readInt()
            if (level == 0) {
                if (n != size) throw CorruptIndexException("level 0 has $n nodes, expected $size")
                IntArray(size) { it }
            } else {
                IntArray(n) { meta.readInt() }
            }
        }
    }

    private fun fixedOffsets(nodesByLevel: List<IntArray>, size: Int, level0Slot: Long, slot: Long): List<LongArray> {
        var levelStart = 0L
        return nodesByLevel.mapIndexed { level, nodes ->
            val slotSize = if (level == 0) level0Slot else slot
            val start = levelStart
            levelStart += slotSize * (if (level == 0) size else nodes.size)
            LongArray(nodes.size) { start + it * slotSize }
        }
    }
}
