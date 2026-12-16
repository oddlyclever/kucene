package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput

/**
 * Basic structural parameters for a BKD tree matching Apache Lucene's `BKDConfig`.
 *
 * @property numDims Total dimensions stored in leaf blocks (data dimensions included).
 * @property numIndexDims Number of leading dimensions indexed in internal tree nodes.
 * @property bytesPerDim Width in bytes of each encoded dimension value.
 * @property maxPointsInLeafNode Maximum points placed in a single leaf block.
 */
public data class BkdConfig(
    public val numDims: Int,
    public val numIndexDims: Int,
    public val bytesPerDim: Int,
    public val maxPointsInLeafNode: Int = DEFAULT_MAX_POINTS_IN_LEAF_NODE,
) {
    /** Total bytes of one stored point across all [numDims] dimensions. */
    public val packedBytesLength: Int get() = numDims * bytesPerDim

    /** Bytes of one point's indexed prefix across [numIndexDims] dimensions. */
    public val packedIndexBytesLength: Int get() = numIndexDims * bytesPerDim

    /** Total bytes per stored point entry including its 4-byte document ID (`packedBytesLength + 4`). */
    public val bytesPerDoc: Int get() = packedBytesLength + Int.SIZE_BYTES

    init {
        require(numDims in 1..MAX_DIMS) { "numDims must be in 1..$MAX_DIMS (got $numDims)" }
        require(numIndexDims in 1..MAX_INDEX_DIMS) {
            "numIndexDims must be in 1..$MAX_INDEX_DIMS (got $numIndexDims)"
        }
        require(numIndexDims <= numDims) {
            "numIndexDims ($numIndexDims) cannot exceed numDims ($numDims)"
        }
        require(bytesPerDim > 0) { "bytesPerDim must be positive (got $bytesPerDim)" }
        require(maxPointsInLeafNode > 0) {
            "maxPointsInLeafNode must be positive (got $maxPointsInLeafNode)"
        }
    }

    public companion object {
        /** Default maximum number of points per leaf block. */
        public const val DEFAULT_MAX_POINTS_IN_LEAF_NODE: Int = 512

        /** Maximum supported total point dimensions. */
        public const val MAX_DIMS: Int = 16

        /** Maximum supported indexed point dimensions. */
        public const val MAX_INDEX_DIMS: Int = 8

        private val DEFAULT_CONFIGS: List<BkdConfig> = listOf(
            BkdConfig(1, 1, 2, DEFAULT_MAX_POINTS_IN_LEAF_NODE),
            BkdConfig(1, 1, 4, DEFAULT_MAX_POINTS_IN_LEAF_NODE),
            BkdConfig(1, 1, 8, DEFAULT_MAX_POINTS_IN_LEAF_NODE),
            BkdConfig(1, 1, 16, DEFAULT_MAX_POINTS_IN_LEAF_NODE),
            BkdConfig(2, 2, 2, DEFAULT_MAX_POINTS_IN_LEAF_NODE),
            BkdConfig(2, 2, 4, DEFAULT_MAX_POINTS_IN_LEAF_NODE),
            BkdConfig(2, 2, 8, DEFAULT_MAX_POINTS_IN_LEAF_NODE),
            BkdConfig(2, 2, 16, DEFAULT_MAX_POINTS_IN_LEAF_NODE),
            BkdConfig(7, 4, 4, DEFAULT_MAX_POINTS_IN_LEAF_NODE),
        )

        /**
         * Returns a validated [BkdConfig] (reusing pooled default instances for common shapes),
         * matching Apache Lucene's `BKDConfig.of`.
         */
        public fun of(
            numDims: Int,
            numIndexDims: Int,
            bytesPerDim: Int,
            maxPointsInLeafNode: Int = DEFAULT_MAX_POINTS_IN_LEAF_NODE,
        ): BkdConfig {
            val candidate = BkdConfig(numDims, numIndexDims, bytesPerDim, maxPointsInLeafNode)
            val idx = DEFAULT_CONFIGS.indexOf(candidate)
            return if (idx != -1) DEFAULT_CONFIGS[idx] else candidate
        }

        internal const val CODEC_NAME: String = "BKD"
        internal const val VERSION_START: Int = 4
        internal const val VERSION_LEAF_STORES_BOUNDS: Int = 5
        internal const val VERSION_SELECTIVE_INDEXING: Int = 6
        internal const val VERSION_LOW_CARDINALITY_LEAVES: Int = 7
        internal const val VERSION_META_FILE: Int = 9
        internal const val VERSION_VECTORIZE_BPV24_AND_INTRODUCE_BPV21: Int = 10
        internal const val VERSION_CURRENT: Int = VERSION_VECTORIZE_BPV24_AND_INTRODUCE_BPV21
    }
}

/** Spatial relationship between a BKD node's bounding box and a query region. */
public enum class PointRelation {
    /** Every point inside the cell satisfies the query. */
    CellInsideQuery,

    /** No point inside the cell satisfies the query. */
    CellOutsideQuery,

    /** The cell's bounding box overlaps the query boundary and must be inspected further. */
    CellCrossesQuery,
}

/** Callback invoked while intersecting a [PointValues] BKD tree. */
public interface PointIntersectVisitor {
    /** Hints that at least [count] matching documents may be delivered in an upcoming leaf batch. */
    public fun grow(count: Int) {}

    /** Delivers [docId] from a cell known to be completely inside the query. */
    public fun visit(docId: Int)

    /**
     * Delivers candidate [docId] and its packed bytes [packedValue].
     *
     * Callers that retain [packedValue] after this method returns must copy it because the buffer is
     * reused across invocations.
     */
    public fun visit(docId: Int, packedValue: ByteArray)

    /** Compares a cell bounding box `[minPackedValue, maxPackedValue]` against the query. */
    public fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation
}

/** Mutable cursor over the nodes of one field's BKD tree. */
public interface PointTree {
    /** Returns an independent copy of this cursor positioned at the same node. */
    public fun clone(): PointTree

    /** Moves to this inner node's left child, returning `false` if already at a leaf. */
    public fun moveToChild(): Boolean

    /** Moves from a left child to its right sibling, returning `false` if none exists. */
    public fun moveToSibling(): Boolean

    /** Moves up to the parent node, returning `false` if already at the root of this cursor. */
    public fun moveToParent(): Boolean

    /** Lower bound of the current node across indexed dimensions (`packedIndexBytesLength` bytes). */
    public val minPackedValue: ByteArray

    /** Upper bound of the current node across indexed dimensions (`packedIndexBytesLength` bytes). */
    public val maxPackedValue: ByteArray

    /** Total number of points contained in the subtree rooted at the current node. */
    public fun size(): Long

    /** Visits every document ID in all leaves under the current node. */
    public fun visitDocIds(visitor: PointIntersectVisitor)

    /** Visits every `(docId, packedValue)` pair in all leaves under the current node. */
    public fun visitDocValues(visitor: PointIntersectVisitor)
}

/**
 * Raw point values for one field in a segment, laid out for writing with [Lucene90PointsFormat].
 *
 * @property fieldNumber Field number recorded in the segment's `.fnm` field infos.
 * @property config BKD geometry configuration matching the field's `.fnm` point metadata.
 * @property docIds Document ID for each point; length must equal [packedValues]`.size / config.packedBytesLength`.
 * @property packedValues Flattened packed bytes, `docIds.size * config.packedBytesLength` bytes in length.
 */
public class FieldPoints(
    public val fieldNumber: Int,
    public val config: BkdConfig,
    public val docIds: IntArray,
    public val packedValues: ByteArray,
) {
    init {
        require(packedValues.size == docIds.size * config.packedBytesLength) {
            "packedValues size ${packedValues.size} does not match ${docIds.size} * ${config.packedBytesLength}"
        }
    }

    public companion object {
        /** Builds [FieldPoints] from `(docId, packedValue)` pairs. */
        public fun fromPairs(
            fieldNumber: Int,
            config: BkdConfig,
            points: List<Pair<Int, ByteArray>>,
        ): FieldPoints {
            val docIds = IntArray(points.size)
            val packed = ByteArray(points.size * config.packedBytesLength)
            for (i in points.indices) {
                val (docId, value) = points[i]
                require(value.size == config.packedBytesLength) {
                    "point $i has ${value.size} bytes, expected ${config.packedBytesLength}"
                }
                docIds[i] = docId
                value.copyInto(packed, destinationOffset = i * config.packedBytesLength)
            }
            return FieldPoints(fieldNumber, config, docIds, packed)
        }
    }
}

/**
 * Big-endian sortable byte codecs matching Apache Lucene's `NumericUtils`, `IntPoint`,
 * `LongPoint`, `FloatPoint`, and `DoublePoint`.
 */
public object NumericPointUtils {
    /** Encodes [value] at `dest[offset .. offset + 3]` preserving signed integer order under unsigned byte comparison. */
    public fun intToSortableBytes(value: Int, dest: ByteArray, offset: Int = 0) {
        val sortable = value xor Int.MIN_VALUE
        dest[offset] = (sortable ushr 24).toByte()
        dest[offset + 1] = (sortable ushr 16).toByte()
        dest[offset + 2] = (sortable ushr 8).toByte()
        dest[offset + 3] = sortable.toByte()
    }

    /** Decodes an integer previously encoded by [intToSortableBytes] from `src[offset .. offset + 3]`. */
    public fun sortableBytesToInt(src: ByteArray, offset: Int = 0): Int {
        val x = ((src[offset].toInt() and 0xFF) shl 24) or
            ((src[offset + 1].toInt() and 0xFF) shl 16) or
            ((src[offset + 2].toInt() and 0xFF) shl 8) or
            (src[offset + 3].toInt() and 0xFF)
        return x xor Int.MIN_VALUE
    }

    /** Returns a new 4-byte array encoding [value]. */
    public fun encodeInt(value: Int): ByteArray = ByteArray(4).also { intToSortableBytes(value, it) }

    /** Encodes [value] at `dest[offset .. offset + 7]` preserving signed long order under unsigned byte comparison. */
    public fun longToSortableBytes(value: Long, dest: ByteArray, offset: Int = 0) {
        val sortable = value xor Long.MIN_VALUE
        for (i in 0 until 8) {
            dest[offset + i] = (sortable ushr (56 - i * 8)).toByte()
        }
    }

    /** Decodes a long previously encoded by [longToSortableBytes] from `src[offset .. offset + 7]`. */
    public fun sortableBytesToLong(src: ByteArray, offset: Int = 0): Long {
        var v = 0L
        for (i in 0 until 8) {
            v = (v shl 8) or (src[offset + i].toLong() and 0xFFL)
        }
        return v xor Long.MIN_VALUE
    }

    /** Returns a new 8-byte array encoding [value]. */
    public fun encodeLong(value: Long): ByteArray = ByteArray(8).also { longToSortableBytes(value, it) }

    /** Encodes [value] at `dest[offset .. offset + 3]` preserving total float order. */
    public fun floatToSortableBytes(value: Float, dest: ByteArray, offset: Int = 0) {
        val bits = value.toBits()
        val sortable = bits xor ((bits shr 31) and 0x7FFFFFFF)
        intToSortableBytes(sortable, dest, offset)
    }

    /** Decodes a float previously encoded by [floatToSortableBytes] from `src[offset .. offset + 3]`. */
    public fun sortableBytesToFloat(src: ByteArray, offset: Int = 0): Float {
        val encoded = sortableBytesToInt(src, offset)
        val bits = encoded xor ((encoded shr 31) and 0x7FFFFFFF)
        return Float.fromBits(bits)
    }

    /** Returns a new 4-byte array encoding [value]. */
    public fun encodeFloat(value: Float): ByteArray = ByteArray(4).also { floatToSortableBytes(value, it) }

    /** Encodes [value] at `dest[offset .. offset + 7]` preserving total double order. */
    public fun doubleToSortableBytes(value: Double, dest: ByteArray, offset: Int = 0) {
        val bits = value.toBits()
        val sortable = bits xor ((bits shr 63) and 0x7FFFFFFFFFFFFFFFL)
        longToSortableBytes(sortable, dest, offset)
    }

    /** Decodes a double previously encoded by [doubleToSortableBytes] from `src[offset .. offset + 7]`. */
    public fun sortableBytesToDouble(src: ByteArray, offset: Int = 0): Double {
        val encoded = sortableBytesToLong(src, offset)
        val bits = encoded xor ((encoded shr 63) and 0x7FFFFFFFFFFFFFFFL)
        return Double.fromBits(bits)
    }

    /** Returns a new 8-byte array encoding [value]. */
    public fun encodeDouble(value: Double): ByteArray = ByteArray(8).also { doubleToSortableBytes(value, it) }
}

/**
 * Queryable interface over one field's indexed BKD points, matching Apache Lucene's `PointValues`.
 */
public abstract class PointValues {
    /** Geometry of this BKD tree. */
    public abstract val config: BkdConfig

    /** Global lower bound across indexed dimensions. */
    public abstract val minPackedValue: ByteArray

    /** Global upper bound across indexed dimensions. */
    public abstract val maxPackedValue: ByteArray

    /** Total number of point values stored across all documents in this field. */
    public abstract val size: Long

    /** Number of distinct documents that indexed at least one value in this field. */
    public abstract val docCount: Int

    /** Opens a new [PointTree] cursor positioned at the root of the tree. */
    public abstract fun pointTree(): PointTree

    /** Returns `pointTree()`, matching Lucene's `PointValues.getPointTree`. */
    public fun getPointTree(): PointTree = pointTree()

    /** Returns `config.numDims`, matching Lucene's `PointValues.getNumDimensions`. */
    public fun getNumDimensions(): Int = config.numDims

    /** Returns `config.numIndexDims`, matching Lucene's `PointValues.getNumIndexDimensions`. */
    public fun getNumIndexDimensions(): Int = config.numIndexDims

    /** Returns `config.bytesPerDim`, matching Lucene's `PointValues.getBytesPerDimension`. */
    public fun getBytesPerDimension(): Int = config.bytesPerDim

    /** Returns [size], matching Lucene's `PointValues.size`. */
    public fun size(): Long = size

    /** Walks the tree with [visitor], pruning subtrees outside the query region. */
    public fun intersect(visitor: PointIntersectVisitor) {
        intersectTree(pointTree(), visitor)
    }

    /**
     * Returns sorted unique document IDs containing at least one point inside the inclusive box
     * `[lowerInclusive, upperInclusive]` across all `config.numIndexDims` dimensions.
     */
    public fun rangeQuery(lowerInclusive: ByteArray, upperInclusive: ByteArray): IntArray {
        val indexBytes = config.packedIndexBytesLength
        require(lowerInclusive.size == indexBytes && upperInclusive.size == indexBytes) {
            "Range bounds must have $indexBytes bytes (got ${lowerInclusive.size} and ${upperInclusive.size})"
        }
        val numIndexDims = config.numIndexDims
        val bytesPerDim = config.bytesPerDim
        val matched = LinkedHashSet<Int>()
        intersect(
            object : PointIntersectVisitor {
                override fun visit(docId: Int) {
                    matched.add(docId)
                }

                override fun visit(docId: Int, packedValue: ByteArray) {
                    for (dim in 0 until numIndexDims) {
                        val off = dim * bytesPerDim
                        if (compareUnsigned(packedValue, off, lowerInclusive, off, bytesPerDim) < 0) return
                        if (compareUnsigned(packedValue, off, upperInclusive, off, bytesPerDim) > 0) return
                    }
                    matched.add(docId)
                }

                override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation {
                    var crosses = false
                    for (dim in 0 until numIndexDims) {
                        val off = dim * bytesPerDim
                        if (compareUnsigned(maxPackedValue, off, lowerInclusive, off, bytesPerDim) < 0 ||
                            compareUnsigned(minPackedValue, off, upperInclusive, off, bytesPerDim) > 0
                        ) {
                            return PointRelation.CellOutsideQuery
                        }
                        if (compareUnsigned(minPackedValue, off, lowerInclusive, off, bytesPerDim) < 0 ||
                            compareUnsigned(maxPackedValue, off, upperInclusive, off, bytesPerDim) > 0
                        ) {
                            crosses = true
                        }
                    }
                    return if (crosses) PointRelation.CellCrossesQuery else PointRelation.CellInsideQuery
                }
            },
        )
        return matched.toIntArray().also { it.sort() }
    }

    private fun intersectTree(tree: PointTree, visitor: PointIntersectVisitor) {
        when (visitor.compare(tree.minPackedValue, tree.maxPackedValue)) {
            PointRelation.CellInsideQuery -> tree.visitDocIds(visitor)
            PointRelation.CellOutsideQuery -> Unit
            PointRelation.CellCrossesQuery -> {
                if (tree.moveToChild()) {
                    while (true) {
                        intersectTree(tree, visitor)
                        if (!tree.moveToSibling()) break
                    }
                    tree.moveToParent()
                } else {
                    tree.visitDocValues(visitor)
                }
            }
        }
    }
}

/**
 * Reads one field's BKD tree written by Apache Lucene's `BKDWriter` or [BkdWriter].
 */
public class BkdReader(
    metaIn: DataInput,
    private val indexIn: IndexInput,
    private val dataIn: IndexInput,
) : PointValues() {
    /** BKD format version recorded in the metadata header. */
    public val version: Int = CodecUtil.checkHeader(
        metaIn,
        BkdConfig.CODEC_NAME,
        BkdConfig.VERSION_START,
        BkdConfig.VERSION_CURRENT,
    )

    override val config: BkdConfig
    private val numLeaves: Int
    private val minPacked: ByteArray
    private val maxPacked: ByteArray
    override val size: Long
    override val docCount: Int
    private val numIndexBytes: Int
    private val minLeafBlockFP: Long
    private val indexStartPointer: Long
    private val isTreeBalanced: Boolean

    init {
        val numDims = metaIn.readVInt()
        val numIndexDims = if (version >= BkdConfig.VERSION_SELECTIVE_INDEXING) metaIn.readVInt() else numDims
        val maxPointsInLeafNode = metaIn.readVInt()
        val bytesPerDim = metaIn.readVInt()
        config = BkdConfig(numDims, numIndexDims, bytesPerDim, maxPointsInLeafNode)
        numLeaves = metaIn.readVInt()
        if (numLeaves <= 0) {
            throw CorruptIndexException("numLeaves must be > 0, got $numLeaves")
        }

        val packedIndexLen = config.packedIndexBytesLength
        val minBuf = ByteArray(packedIndexLen)
        val maxBuf = ByteArray(packedIndexLen)
        metaIn.readBytes(minBuf, 0, packedIndexLen)
        metaIn.readBytes(maxBuf, 0, packedIndexLen)
        for (dim in 0 until config.numIndexDims) {
            val off = dim * config.bytesPerDim
            if (compareUnsigned(minBuf, off, maxBuf, off, config.bytesPerDim) > 0) {
                throw CorruptIndexException("minPackedValue > maxPackedValue for dim=$dim")
            }
        }
        minPacked = minBuf
        maxPacked = if (minBuf.contentEquals(maxBuf)) minBuf else maxBuf

        size = metaIn.readVLong()
        docCount = metaIn.readVInt()
        numIndexBytes = metaIn.readVInt()
        if (version >= BkdConfig.VERSION_META_FILE) {
            minLeafBlockFP = metaIn.readLong()
            indexStartPointer = metaIn.readLong()
        } else {
            indexStartPointer = indexIn.filePointer
            minLeafBlockFP = indexIn.readVLong()
            indexIn.seek(indexStartPointer)
        }
        isTreeBalanced = numLeaves != 1 && detectBalancedTree()
    }

    override val minPackedValue: ByteArray get() = minPacked.copyOf()
    override val maxPackedValue: ByteArray get() = maxPacked.copyOf()

    override fun pointTree(): PointTree = BkdPointTree(
        innerNodes = indexIn.slice("packedIndex", indexStartPointer, numIndexBytes.toLong()),
        leafNodes = dataIn.clone(),
        config = config,
        leafNodeOffset = numLeaves,
        version = version,
        pointCount = size,
        initialMinPacked = minPacked,
        initialMaxPacked = maxPacked,
        isTreeBalanced = isTreeBalanced,
    )

    private fun detectBalancedTree(): Boolean {
        if (version >= BkdConfig.VERSION_META_FILE) {
            return false
        }
        if (config.numDims > 1) {
            return true
        }
        val logLeaves = 31 - numLeaves.countLeadingZeroBits()
        if ((1 shl logLeaves) != numLeaves) {
            return false
        }
        val lastLeafCount = (size % config.maxPointsInLeafNode).toInt()
        val tree = BkdPointTree(
            innerNodes = indexIn.slice("packedIndex", indexStartPointer, numIndexBytes.toLong()),
            leafNodes = dataIn.clone(),
            config = config,
            leafNodeOffset = numLeaves,
            version = version,
            pointCount = size,
            initialMinPacked = minPacked,
            initialMaxPacked = maxPacked,
            isTreeBalanced = false,
        )
        do {
            while (tree.moveToSibling()) {
                // advance to rightmost sibling at each depth
            }
        } while (tree.moveToChild())
        var count = 0
        tree.visitDocIds(
            object : PointIntersectVisitor {
                override fun visit(docId: Int) {
                    count++
                }

                override fun visit(docId: Int, packedValue: ByteArray) {
                    error("unreachable")
                }

                override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation =
                    error("unreachable")
            },
        )
        return count != lastLeafCount
    }

    private class BkdPointTree(
        private val innerNodes: IndexInput,
        private val leafNodes: IndexInput,
        private val config: BkdConfig,
        private val leafNodeOffset: Int,
        private val version: Int,
        private val pointCount: Long,
        initialMinPacked: ByteArray,
        initialMaxPacked: ByteArray,
        private val isTreeBalanced: Boolean,
        private var nodeID: Int = 1,
        private val nodeRoot: Int = 1,
        private var level: Int = 1,
        private val docIdsBuffer: IntArray = IntArray(config.maxPointsInLeafNode),
        private val docIdsWriter: BkdDocIds = BkdDocIds(config.maxPointsInLeafNode, version),
        private val scratchDataPackedValue: ByteArray = ByteArray(config.packedBytesLength),
        private val scratchMinIndexPackedValue: ByteArray = ByteArray(config.packedIndexBytesLength),
        private val scratchMaxIndexPackedValue: ByteArray = ByteArray(config.packedIndexBytesLength),
        private val commonPrefixLengths: IntArray = IntArray(config.numDims),
        private val isClone: Boolean = false,
    ) : PointTree {
        private val treeDepth: Int = (31 - leafNodeOffset.countLeadingZeroBits()) + 2
        private val rightMostLeafNode: Int = (1 shl (treeDepth - 1)) - 1
        private val lastLeafNodePointCount: Int =
            (pointCount % config.maxPointsInLeafNode).toInt().let {
                if (it == 0) config.maxPointsInLeafNode else it
            }

        private val splitDimValueStack = arrayOfNulls<ByteArray>(treeDepth)
        private val splitValuesStack = arrayOfNulls<ByteArray>(treeDepth)
        private val leafBlockFPStack = LongArray(treeDepth + 1)
        private val readNodeDataPositions = IntArray(treeDepth + 1)
        private val rightNodePositions = IntArray(treeDepth)
        private val splitDimsPos = IntArray(treeDepth)
        private val negativeDeltas = BooleanArray(config.numIndexDims * treeDepth)

        override val minPackedValue: ByteArray = initialMinPacked.copyOf()
        override val maxPackedValue: ByteArray = initialMaxPacked.copyOf()

        init {
            if (!isClone) {
                splitValuesStack[0] = ByteArray(config.packedIndexBytesLength)
                readNodeData(isLeft = false)
            }
        }

        override fun clone(): PointTree {
            val copy = BkdPointTree(
                innerNodes = innerNodes.clone(),
                leafNodes = leafNodes.clone(),
                config = config,
                leafNodeOffset = leafNodeOffset,
                version = version,
                pointCount = pointCount,
                initialMinPacked = minPackedValue,
                initialMaxPacked = maxPackedValue,
                isTreeBalanced = isTreeBalanced,
                nodeID = nodeID,
                nodeRoot = nodeID,
                level = level,
                docIdsBuffer = docIdsBuffer,
                docIdsWriter = docIdsWriter,
                scratchDataPackedValue = scratchDataPackedValue,
                scratchMinIndexPackedValue = scratchMinIndexPackedValue,
                scratchMaxIndexPackedValue = scratchMaxIndexPackedValue,
                commonPrefixLengths = commonPrefixLengths,
                isClone = true,
            )
            copy.leafBlockFPStack[copy.level] = leafBlockFPStack[level]
            if (!isLeafNode()) {
                copy.rightNodePositions[copy.level] = rightNodePositions[level]
                copy.readNodeDataPositions[copy.level] = readNodeDataPositions[level]
                copy.splitValuesStack[copy.level] = splitValuesStack[level]?.copyOf()
                val start = level * config.numIndexDims
                negativeDeltas.copyInto(copy.negativeDeltas, destinationOffset = start, startIndex = start, endIndex = start + config.numIndexDims)
                copy.splitDimsPos[level] = splitDimsPos[level]
            }
            return copy
        }

        override fun moveToChild(): Boolean {
            if (isLeafNode()) return false
            resetNodeDataPosition()
            pushBoundsLeft()
            nodeID *= 2
            level++
            readNodeData(isLeft = true)
            return true
        }

        override fun moveToSibling(): Boolean {
            if (!isLeftNode() || isRootNode()) return false
            pop()
            popBounds(maxPackedValue)
            pushBoundsRight()
            val nodePosition = rightNodePositions[level]
            innerNodes.seek(nodePosition.toLong())
            nodeID = 2 * nodeID + 1
            level++
            readNodeData(isLeft = false)
            return true
        }

        override fun moveToParent(): Boolean {
            if (isRootNode()) return false
            val packed = if (isLeftNode()) maxPackedValue else minPackedValue
            pop()
            popBounds(packed)
            return true
        }

        override fun size(): Long {
            var leftMost = nodeID
            while (leftMost < leafNodeOffset) leftMost *= 2
            var rightMost = nodeID
            while (rightMost < leafNodeOffset) rightMost = rightMost * 2 + 1
            val subLeaves = if (rightMost >= leftMost) {
                rightMost - leftMost + 1
            } else {
                rightMost - leftMost + 1 + leafNodeOffset
            }
            if (isTreeBalanced) {
                return sizeFromBalancedTree(leftMost, rightMost)
            }
            return if (rightMost == rightMostLeafNode) {
                (subLeaves - 1L) * config.maxPointsInLeafNode + lastLeafNodePointCount
            } else {
                subLeaves.toLong() * config.maxPointsInLeafNode
            }
        }

        private fun sizeFromBalancedTree(leftMost: Int, rightMost: Int): Long {
            val extraPoints = (config.maxPointsInLeafNode.toLong() * leafNodeOffset - pointCount).toInt()
            val nodeOffset = leafNodeOffset - extraPoints
            var count = 0L
            for (node in leftMost..rightMost) {
                count += if (balanceTreeNodePosition(0, leafNodeOffset, node - leafNodeOffset, 0, 0) < nodeOffset) {
                    config.maxPointsInLeafNode
                } else {
                    config.maxPointsInLeafNode - 1
                }
            }
            return count
        }

        private fun balanceTreeNodePosition(
            minNode: Int,
            maxNode: Int,
            node: Int,
            position: Int,
            depth: Int,
        ): Int {
            if (maxNode - minNode == 1) return position
            val mid = (minNode + maxNode + 1) ushr 1
            return if (mid > node) {
                balanceTreeNodePosition(minNode, mid, node, position, depth + 1)
            } else {
                balanceTreeNodePosition(mid, maxNode, node, position + (1 shl depth), depth + 1)
            }
        }

        override fun visitDocIds(visitor: PointIntersectVisitor) {
            resetNodeDataPosition()
            addAll(visitor, grown = false)
        }

        private fun addAll(visitor: PointIntersectVisitor, grown: Boolean) {
            var didGrow = grown
            if (!didGrow) {
                val sz = size()
                if (sz <= Int.MAX_VALUE) {
                    visitor.grow(sz.toInt())
                    didGrow = true
                }
            }
            if (isLeafNode()) {
                leafNodes.seek(leafBlockFPStack[level])
                val count = leafNodes.readVInt()
                docIdsWriter.readInts(leafNodes, count, docIdsBuffer)
                for (i in 0 until count) {
                    visitor.visit(docIdsBuffer[i])
                }
            } else {
                nodeID *= 2
                level++
                readNodeData(isLeft = true)
                addAll(visitor, didGrow)
                pop()

                val nodePosition = rightNodePositions[level]
                innerNodes.seek(nodePosition.toLong())
                nodeID = 2 * nodeID + 1
                level++
                readNodeData(isLeft = false)
                addAll(visitor, didGrow)
                pop()
            }
        }

        override fun visitDocValues(visitor: PointIntersectVisitor) {
            resetNodeDataPosition()
            visitLeavesOneByOne(visitor)
        }

        private fun visitLeavesOneByOne(visitor: PointIntersectVisitor) {
            if (isLeafNode()) {
                visitLeafDocValues(visitor, leafBlockFPStack[level])
            } else {
                nodeID *= 2
                level++
                readNodeData(isLeft = true)
                visitLeavesOneByOne(visitor)
                pop()

                val nodePosition = rightNodePositions[level]
                innerNodes.seek(nodePosition.toLong())
                nodeID = 2 * nodeID + 1
                level++
                readNodeData(isLeft = false)
                visitLeavesOneByOne(visitor)
                pop()
            }
        }

        private fun visitLeafDocValues(visitor: PointIntersectVisitor, blockFP: Long) {
            leafNodes.seek(blockFP)
            val count = leafNodes.readVInt()
            docIdsWriter.readInts(leafNodes, count, docIdsBuffer)
            if (version >= BkdConfig.VERSION_LOW_CARDINALITY_LEAVES) {
                visitLeafWithCardinality(count, visitor)
            } else {
                visitLeafNoCardinality(count, visitor)
            }
        }

        private fun visitLeafNoCardinality(count: Int, visitor: PointIntersectVisitor) {
            readCommonPrefixes()
            if (config.numIndexDims != 1 && version >= BkdConfig.VERSION_LEAF_STORES_BOUNDS) {
                val relation = checkActualBounds(visitor)
                if (relation == PointRelation.CellOutsideQuery) return
                visitor.grow(count)
                if (relation == PointRelation.CellInsideQuery) {
                    for (i in 0 until count) visitor.visit(docIdsBuffer[i])
                    return
                }
            } else {
                visitor.grow(count)
            }
            val compressedDim = readCompressedDim()
            if (compressedDim == -1) {
                for (i in 0 until count) visitor.visit(docIdsBuffer[i], scratchDataPackedValue)
            } else {
                visitCompressedDocValues(count, visitor, compressedDim)
            }
        }

        private fun visitLeafWithCardinality(count: Int, visitor: PointIntersectVisitor) {
            readCommonPrefixes()
            val compressedDim = readCompressedDim()
            if (compressedDim == -1) {
                visitor.grow(count)
                for (i in 0 until count) visitor.visit(docIdsBuffer[i], scratchDataPackedValue)
                return
            }
            if (config.numIndexDims != 1) {
                val relation = checkActualBounds(visitor)
                if (relation == PointRelation.CellOutsideQuery) return
                visitor.grow(count)
                if (relation == PointRelation.CellInsideQuery) {
                    for (i in 0 until count) visitor.visit(docIdsBuffer[i])
                    return
                }
            } else {
                visitor.grow(count)
            }
            if (compressedDim == -2) {
                visitSparseRawDocValues(count, visitor)
            } else {
                visitCompressedDocValues(count, visitor, compressedDim)
            }
        }

        private fun checkActualBounds(visitor: PointIntersectVisitor): PointRelation {
            val indexBytes = config.packedIndexBytesLength
            scratchDataPackedValue.copyInto(scratchMinIndexPackedValue, destinationOffset = 0, startIndex = 0, endIndex = indexBytes)
            scratchMinIndexPackedValue.copyInto(scratchMaxIndexPackedValue, destinationOffset = 0, startIndex = 0, endIndex = indexBytes)
            for (dim in 0 until config.numIndexDims) {
                val prefix = commonPrefixLengths[dim]
                val suffix = config.bytesPerDim - prefix
                if (suffix > 0) {
                    val off = dim * config.bytesPerDim + prefix
                    leafNodes.readBytes(scratchMinIndexPackedValue, off, suffix)
                    leafNodes.readBytes(scratchMaxIndexPackedValue, off, suffix)
                }
            }
            return visitor.compare(scratchMinIndexPackedValue, scratchMaxIndexPackedValue)
        }

        private fun visitSparseRawDocValues(count: Int, visitor: PointIntersectVisitor) {
            var i = 0
            while (i < count) {
                val runLen = leafNodes.readVInt()
                for (dim in 0 until config.numDims) {
                    val prefix = commonPrefixLengths[dim]
                    val suffix = config.bytesPerDim - prefix
                    if (suffix > 0) {
                        leafNodes.readBytes(scratchDataPackedValue, dim * config.bytesPerDim + prefix, suffix)
                    }
                }
                for (j in 0 until runLen) {
                    visitor.visit(docIdsBuffer[i + j], scratchDataPackedValue)
                }
                i += runLen
            }
            if (i != count) {
                throw CorruptIndexException("Sub blocks do not add up to expected count: $count != $i")
            }
        }

        private fun visitCompressedDocValues(count: Int, visitor: PointIntersectVisitor, compressedDim: Int) {
            val compressedByteOffset = compressedDim * config.bytesPerDim + commonPrefixLengths[compressedDim]
            commonPrefixLengths[compressedDim]++
            var i = 0
            while (i < count) {
                scratchDataPackedValue[compressedByteOffset] = leafNodes.readByte()
                val runLen = leafNodes.readByte().toInt() and 0xFF
                for (j in 0 until runLen) {
                    for (dim in 0 until config.numDims) {
                        val prefix = commonPrefixLengths[dim]
                        val suffix = config.bytesPerDim - prefix
                        if (suffix > 0) {
                            leafNodes.readBytes(scratchDataPackedValue, dim * config.bytesPerDim + prefix, suffix)
                        }
                    }
                    visitor.visit(docIdsBuffer[i + j], scratchDataPackedValue)
                }
                i += runLen
            }
            if (i != count) {
                throw CorruptIndexException("Sub blocks do not add up to expected count: $count != $i")
            }
        }

        private fun readCompressedDim(): Int {
            val dim = leafNodes.readByte().toInt()
            if (dim < -2 || dim >= config.numDims || (version < BkdConfig.VERSION_LOW_CARDINALITY_LEAVES && dim == -2)) {
                throw CorruptIndexException("Invalid compressedDim=$dim")
            }
            return dim
        }

        private fun readCommonPrefixes() {
            for (dim in 0 until config.numDims) {
                val prefix = leafNodes.readVInt()
                commonPrefixLengths[dim] = prefix
                if (prefix > 0) {
                    leafNodes.readBytes(scratchDataPackedValue, dim * config.bytesPerDim, prefix)
                }
            }
        }

        private fun readNodeData(isLeft: Boolean) {
            leafBlockFPStack[level] = leafBlockFPStack[level - 1]
            if (!isLeft) {
                leafBlockFPStack[level] += innerNodes.readVLong()
            }
            if (!isLeafNode()) {
                val curNegBase = level * config.numIndexDims
                val prevNegBase = (level - 1) * config.numIndexDims
                negativeDeltas.copyInto(negativeDeltas, destinationOffset = curNegBase, startIndex = prevNegBase, endIndex = prevNegBase + config.numIndexDims)
                negativeDeltas[curNegBase + (splitDimsPos[level - 1] / config.bytesPerDim)] = isLeft

                val prevSplit = splitValuesStack[level - 1]!!
                val curSplit = splitValuesStack[level]
                if (curSplit == null) {
                    splitValuesStack[level] = prevSplit.copyOf()
                } else {
                    prevSplit.copyInto(curSplit)
                }
                val activeSplit = splitValuesStack[level]!!

                var code = innerNodes.readVInt()
                val splitDim = code % config.numIndexDims
                splitDimsPos[level] = splitDim * config.bytesPerDim
                code /= config.numIndexDims
                val prefix = code % (1 + config.bytesPerDim)
                val suffix = config.bytesPerDim - prefix

                if (suffix > 0) {
                    var firstDiffByteDelta = code / (1 + config.bytesPerDim)
                    if (negativeDeltas[curNegBase + splitDim]) {
                        firstDiffByteDelta = -firstDiffByteDelta
                    }
                    val startPos = splitDimsPos[level] + prefix
                    val oldByte = activeSplit[startPos].toInt() and 0xFF
                    activeSplit[startPos] = (oldByte + firstDiffByteDelta).toByte()
                    if (suffix > 1) {
                        innerNodes.readBytes(activeSplit, startPos + 1, suffix - 1)
                    }
                }

                val leftNumBytes = if (nodeID * 2 < leafNodeOffset) innerNodes.readVInt() else 0
                rightNodePositions[level] = innerNodes.filePointer.toInt() + leftNumBytes
                readNodeDataPositions[level] = innerNodes.filePointer.toInt()
            }
        }

        private fun resetNodeDataPosition() {
            innerNodes.seek(readNodeDataPositions[level].toLong())
        }

        private fun pushBoundsLeft() {
            val splitDimPos = splitDimsPos[level]
            val saved = splitDimValueStack[level] ?: ByteArray(config.bytesPerDim).also { splitDimValueStack[level] = it }
            maxPackedValue.copyInto(saved, destinationOffset = 0, startIndex = splitDimPos, endIndex = splitDimPos + config.bytesPerDim)
            splitValuesStack[level]!!.copyInto(maxPackedValue, destinationOffset = splitDimPos, startIndex = splitDimPos, endIndex = splitDimPos + config.bytesPerDim)
        }

        private fun pushBoundsRight() {
            val splitDimPos = splitDimsPos[level]
            val saved = splitDimValueStack[level]!!
            minPackedValue.copyInto(saved, destinationOffset = 0, startIndex = splitDimPos, endIndex = splitDimPos + config.bytesPerDim)
            splitValuesStack[level]!!.copyInto(minPackedValue, destinationOffset = splitDimPos, startIndex = splitDimPos, endIndex = splitDimPos + config.bytesPerDim)
        }

        private fun pop() {
            nodeID /= 2
            level--
        }

        private fun popBounds(packed: ByteArray) {
            val splitDimPos = splitDimsPos[level]
            splitDimValueStack[level]!!.copyInto(packed, destinationOffset = splitDimPos, startIndex = 0, endIndex = config.bytesPerDim)
        }

        private fun isRootNode(): Boolean = nodeID == nodeRoot
        private fun isLeftNode(): Boolean = (nodeID and 1) == 0
        private fun isLeafNode(): Boolean = nodeID >= leafNodeOffset
    }
}

/**
 * Writes one field's points into Lucene's BKD wire format (`.kdd` leaves, `.kdi` inner-node index,
 * `.kdm` field metadata header).
 */
public class BkdWriter(
    private val config: BkdConfig,
    private val version: Int = BkdConfig.VERSION_CURRENT,
) : AutoCloseable {
    init {
        require(version >= BkdConfig.VERSION_META_FILE && version <= BkdConfig.VERSION_CURRENT) {
            "Unsupported write version: $version"
        }
    }

    /**
     * Builds the BKD tree for [points], writes its leaf blocks to [dataOut], packed inner index to
     * [indexOut], and field metadata record to [metaOut]. Returns `false` if [points] is empty.
     */
    public fun writeField(
        points: FieldPoints,
        metaOut: IndexOutput,
        indexOut: IndexOutput,
        dataOut: IndexOutput,
    ): Boolean {
        require(points.config == config) { "Config mismatch: expected $config, got ${points.config}" }
        val pointCount = points.docIds.size
        if (pointCount == 0) return false

        val bytesPerDim = config.bytesPerDim
        val packedBytesLen = config.packedBytesLength
        val packedIndexLen = config.packedIndexBytesLength
        val minPackedValue = ByteArray(packedIndexLen)
        val maxPackedValue = ByteArray(packedIndexLen)
        points.packedValues.copyInto(minPackedValue, 0, 0, packedIndexLen)
        points.packedValues.copyInto(maxPackedValue, 0, 0, packedIndexLen)

        val uniqueDocs = HashSet<Int>()
        for (i in 0 until pointCount) {
            uniqueDocs.add(points.docIds[i])
            val valOff = i * packedBytesLen
            for (dim in 0 until config.numIndexDims) {
                val dimOff = dim * bytesPerDim
                if (compareUnsigned(points.packedValues, valOff + dimOff, minPackedValue, dimOff, bytesPerDim) < 0) {
                    points.packedValues.copyInto(minPackedValue, dimOff, valOff + dimOff, valOff + dimOff + bytesPerDim)
                } else if (compareUnsigned(points.packedValues, valOff + dimOff, maxPackedValue, dimOff, bytesPerDim) > 0) {
                    points.packedValues.copyInto(maxPackedValue, dimOff, valOff + dimOff, valOff + dimOff + bytesPerDim)
                }
            }
        }
        val docCount = uniqueDocs.size

        val numLeaves = ((pointCount.toLong() + config.maxPointsInLeafNode - 1) / config.maxPointsInLeafNode).toInt()
        val numSplits = numLeaves - 1
        val splitPackedValues = ByteArray(numSplits * bytesPerDim)
        val splitDimensionValues = ByteArray(numSplits)
        val leafBlockFPs = LongArray(numLeaves)
        val order = IntArray(pointCount) { it }
        val parentSplits = IntArray(config.numIndexDims)
        val docIdsWriter = BkdDocIds(config.maxPointsInLeafNode, version)
        val leafDocIdsScratch = IntArray(config.maxPointsInLeafNode)
        val commonPrefixLengths = IntArray(config.numDims)
        val scratchA = ByteArray(bytesPerDim)
        val scratchB = ByteArray(bytesPerDim)
        val dataStartFP = dataOut.filePointer

        buildTree(
            leavesOffset = 0,
            numLeaves = numLeaves,
            totalNumLeaves = numLeaves,
            from = 0,
            to = pointCount,
            order = order,
            docIds = points.docIds,
            packedValues = points.packedValues,
            minPacked = minPackedValue.copyOf(),
            maxPacked = maxPackedValue.copyOf(),
            parentSplits = parentSplits,
            splitPackedValues = splitPackedValues,
            splitDimensionValues = splitDimensionValues,
            leafBlockFPs = leafBlockFPs,
            dataOut = dataOut,
            docIdsWriter = docIdsWriter,
            leafDocIdsScratch = leafDocIdsScratch,
            commonPrefixLengths = commonPrefixLengths,
            scratchA = scratchA,
            scratchB = scratchB,
        )

        val packedIndex = packIndex(numLeaves, leafBlockFPs, splitPackedValues, splitDimensionValues)
        CodecUtil.writeHeader(metaOut, BkdConfig.CODEC_NAME, version)
        metaOut.writeVInt(config.numDims)
        metaOut.writeVInt(config.numIndexDims)
        metaOut.writeVInt(config.maxPointsInLeafNode)
        metaOut.writeVInt(config.bytesPerDim)
        metaOut.writeVInt(numLeaves)
        metaOut.writeBytes(minPackedValue, 0, packedIndexLen)
        metaOut.writeBytes(maxPackedValue, 0, packedIndexLen)
        metaOut.writeVLong(pointCount.toLong())
        metaOut.writeVInt(docCount)
        metaOut.writeVInt(packedIndex.size)
        metaOut.writeLong(dataStartFP)
        metaOut.writeLong(indexOut.filePointer + if (metaOut === indexOut) 8L else 0L)
        indexOut.writeBytes(packedIndex, 0, packedIndex.size)
        return true
    }

    /**
     * Merges points from [readers], remapping live doc IDs with [docMaps] (`< 0` drops a doc),
     * into [metaOut], [indexOut], and [dataOut]. Returns `false` if no live points remain.
     */
    public fun merge(
        metaOut: IndexOutput,
        indexOut: IndexOutput,
        dataOut: IndexOutput,
        readers: List<PointValues>,
        docMaps: List<(Int) -> Int>,
    ): Boolean {
        require(readers.size == docMaps.size) {
            "readers (${readers.size}) and docMaps (${docMaps.size}) must match"
        }
        val packedBytesLen = config.packedBytesLength
        val mergedDocs = ArrayList<Int>()
        val mergedBytes = ArrayList<Byte>()
        val scratch = ArrayList<Pair<Int, ByteArray>>()
        for (i in readers.indices) {
            val reader = readers[i]
            require(reader.config == config) {
                "Config mismatch in merge reader $i: expected $config, got ${reader.config}"
            }
            val mapDoc = docMaps[i]
            scratch.clear()
            reader.intersect(
                object : PointIntersectVisitor {
                    override fun visit(docId: Int) {
                        error("PointValues.intersect requires visit(docId, packedValue) during merge")
                    }

                    override fun visit(docId: Int, packedValue: ByteArray) {
                        val mapped = mapDoc(docId)
                        if (mapped >= 0) {
                            scratch.add(mapped to packedValue.copyOf())
                        }
                    }

                    override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation =
                        PointRelation.CellCrossesQuery
                },
            )
            for ((doc, value) in scratch) {
                require(value.size == packedBytesLen) {
                    "Expected $packedBytesLen packed bytes, got ${value.size}"
                }
                mergedDocs.add(doc)
                for (b in value) mergedBytes.add(b)
            }
        }
        if (mergedDocs.isEmpty()) return false
        val points = FieldPoints(
            fieldNumber = 0,
            config = config,
            docIds = mergedDocs.toIntArray(),
            packedValues = mergedBytes.toByteArray(),
        )
        return writeField(points, metaOut, indexOut, dataOut)
    }

    override fun close() {}

    private fun buildTree(
        leavesOffset: Int,
        numLeaves: Int,
        totalNumLeaves: Int,
        from: Int,
        to: Int,
        order: IntArray,
        docIds: IntArray,
        packedValues: ByteArray,
        minPacked: ByteArray,
        maxPacked: ByteArray,
        parentSplits: IntArray,
        splitPackedValues: ByteArray,
        splitDimensionValues: ByteArray,
        leafBlockFPs: LongArray,
        dataOut: IndexOutput,
        docIdsWriter: BkdDocIds,
        leafDocIdsScratch: IntArray,
        commonPrefixLengths: IntArray,
        scratchA: ByteArray,
        scratchB: ByteArray,
    ) {
        val bytesPerDim = config.bytesPerDim
        val packedBytesLen = config.packedBytesLength
        if (numLeaves == 1) {
            val count = to - from
            commonPrefixLengths.fill(bytesPerDim)
            val firstOff = order[from] * packedBytesLen
            for (i in (from + 1) until to) {
                val curOff = order[i] * packedBytesLen
                for (dim in 0 until config.numDims) {
                    val dimOff = dim * bytesPerDim
                    val cpl = commonPrefixSameArray(packedValues, firstOff + dimOff, curOff + dimOff, commonPrefixLengths[dim])
                    commonPrefixLengths[dim] = minOf(commonPrefixLengths[dim], cpl)
                }
            }

            val seenBytes = Array<BooleanArray?>(config.numDims) { dim ->
                if (commonPrefixLengths[dim] < bytesPerDim) BooleanArray(256) else null
            }
            val byteCounts = IntArray(config.numDims)
            for (i in (from + 1) until to) {
                val valOff = order[i] * packedBytesLen
                for (dim in 0 until config.numDims) {
                    val table = seenBytes[dim] ?: continue
                    val b = packedValues[valOff + dim * bytesPerDim + commonPrefixLengths[dim]].toInt() and 0xFF
                    if (!table[b]) {
                        table[b] = true
                        byteCounts[dim]++
                    }
                }
            }
            var sortedDim = 0
            var minCard = Int.MAX_VALUE
            for (dim in 0 until config.numDims) {
                if (seenBytes[dim] != null && byteCounts[dim] < minCard) {
                    minCard = byteCounts[dim]
                    sortedDim = dim
                }
            }

            sortSlice(order, from, to, sortedDim, docIds, packedValues)

            var leafCardinality = 1
            var prevOff = order[from] * packedBytesLen
            for (i in (from + 1) until to) {
                val curOff = order[i] * packedBytesLen
                if (!equalsRange(packedValues, prevOff, curOff, packedBytesLen)) {
                    leafCardinality++
                    prevOff = curOff
                }
            }

            leafBlockFPs[leavesOffset] = dataOut.filePointer
            for (i in 0 until count) {
                leafDocIdsScratch[i] = docIds[order[from + i]]
            }
            dataOut.writeVInt(count)
            docIdsWriter.writeDocIds(leafDocIdsScratch, 0, count, dataOut)

            val firstSortedOff = order[from] * packedBytesLen
            for (dim in 0 until config.numDims) {
                val prefix = commonPrefixLengths[dim]
                dataOut.writeVInt(prefix)
                if (prefix > 0) {
                    dataOut.writeBytes(packedValues, firstSortedOff + dim * bytesPerDim, prefix)
                }
            }

            writeLeafBlockPackedValues(
                out = dataOut,
                commonPrefixLengths = commonPrefixLengths,
                from = from,
                count = count,
                order = order,
                packedValues = packedValues,
                sortedDim = sortedDim,
                leafCardinality = leafCardinality,
            )
            return
        }

        val splitDim = if (config.numIndexDims == 1) {
            0
        } else {
            if (numLeaves != totalNumLeaves && config.numIndexDims > 2 && parentSplits.sum() % 4 == 0) {
                computeBounds(order, from, to, packedValues, minPacked, maxPacked)
            }
            selectSplitDim(minPacked, maxPacked, parentSplits, scratchA, scratchB)
        }

        val numLeftLeaves = getNumLeftLeafNodes(numLeaves)
        val mid = from + numLeftLeaves * config.maxPointsInLeafNode
        partition(order, from, to, mid, splitDim, docIds, packedValues)

        val rightOffset = leavesOffset + numLeftLeaves
        val splitOffset = rightOffset - 1
        splitDimensionValues[splitOffset] = splitDim.toByte()
        val midDimOff = order[mid] * packedBytesLen + splitDim * bytesPerDim
        packedValues.copyInto(splitPackedValues, splitOffset * bytesPerDim, midDimOff, midDimOff + bytesPerDim)

        val minSplit = minPacked.copyOf()
        val maxSplit = maxPacked.copyOf()
        packedValues.copyInto(minSplit, splitDim * bytesPerDim, midDimOff, midDimOff + bytesPerDim)
        packedValues.copyInto(maxSplit, splitDim * bytesPerDim, midDimOff, midDimOff + bytesPerDim)

        parentSplits[splitDim]++
        buildTree(
            leavesOffset = leavesOffset,
            numLeaves = numLeftLeaves,
            totalNumLeaves = totalNumLeaves,
            from = from,
            to = mid,
            order = order,
            docIds = docIds,
            packedValues = packedValues,
            minPacked = minPacked,
            maxPacked = maxSplit,
            parentSplits = parentSplits,
            splitPackedValues = splitPackedValues,
            splitDimensionValues = splitDimensionValues,
            leafBlockFPs = leafBlockFPs,
            dataOut = dataOut,
            docIdsWriter = docIdsWriter,
            leafDocIdsScratch = leafDocIdsScratch,
            commonPrefixLengths = commonPrefixLengths,
            scratchA = scratchA,
            scratchB = scratchB,
        )
        buildTree(
            leavesOffset = rightOffset,
            numLeaves = numLeaves - numLeftLeaves,
            totalNumLeaves = totalNumLeaves,
            from = mid,
            to = to,
            order = order,
            docIds = docIds,
            packedValues = packedValues,
            minPacked = minSplit,
            maxPacked = maxPacked,
            parentSplits = parentSplits,
            splitPackedValues = splitPackedValues,
            splitDimensionValues = splitDimensionValues,
            leafBlockFPs = leafBlockFPs,
            dataOut = dataOut,
            docIdsWriter = docIdsWriter,
            leafDocIdsScratch = leafDocIdsScratch,
            commonPrefixLengths = commonPrefixLengths,
            scratchA = scratchA,
            scratchB = scratchB,
        )
        parentSplits[splitDim]--
    }

    private fun computeBounds(
        order: IntArray,
        from: Int,
        to: Int,
        packedValues: ByteArray,
        minPacked: ByteArray,
        maxPacked: ByteArray,
    ) {
        val bytesPerDim = config.bytesPerDim
        val packedBytesLen = config.packedBytesLength
        val packedIndexLen = config.packedIndexBytesLength
        val firstOff = order[from] * packedBytesLen
        packedValues.copyInto(minPacked, 0, firstOff, firstOff + packedIndexLen)
        packedValues.copyInto(maxPacked, 0, firstOff, firstOff + packedIndexLen)
        for (i in (from + 1) until to) {
            val valOff = order[i] * packedBytesLen
            for (dim in 0 until config.numIndexDims) {
                val dimOff = dim * bytesPerDim
                if (compareUnsigned(packedValues, valOff + dimOff, minPacked, dimOff, bytesPerDim) < 0) {
                    packedValues.copyInto(minPacked, dimOff, valOff + dimOff, valOff + dimOff + bytesPerDim)
                } else if (compareUnsigned(packedValues, valOff + dimOff, maxPacked, dimOff, bytesPerDim) > 0) {
                    packedValues.copyInto(maxPacked, dimOff, valOff + dimOff, valOff + dimOff + bytesPerDim)
                }
            }
        }
    }

    private fun selectSplitDim(
        minPacked: ByteArray,
        maxPacked: ByteArray,
        parentSplits: IntArray,
        scratchDiff: ByteArray,
        bestDiff: ByteArray,
    ): Int {
        val bytesPerDim = config.bytesPerDim
        val maxSplits = parentSplits.maxOrNull() ?: 0
        for (dim in 0 until config.numIndexDims) {
            val off = dim * bytesPerDim
            if (parentSplits[dim] < maxSplits / 2 && compareUnsigned(minPacked, off, maxPacked, off, bytesPerDim) != 0) {
                return dim
            }
        }
        var bestDim = -1
        for (dim in 0 until config.numIndexDims) {
            subtractDim(bytesPerDim, dim, maxPacked, minPacked, scratchDiff)
            if (bestDim == -1 || compareUnsigned(scratchDiff, 0, bestDiff, 0, bytesPerDim) > 0) {
                scratchDiff.copyInto(bestDiff)
                bestDim = dim
            }
        }
        return bestDim
    }

    private fun subtractDim(
        bytesPerDim: Int,
        dim: Int,
        a: ByteArray,
        b: ByteArray,
        result: ByteArray,
    ) {
        val start = dim * bytesPerDim
        var borrow = 0
        for (i in (start + bytesPerDim - 1) downTo start) {
            val diff = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF) - borrow
            if (diff < 0) {
                borrow = 1
                result[i - start] = (diff + 256).toByte()
            } else {
                borrow = 0
                result[i - start] = diff.toByte()
            }
        }
    }

    private fun writeLeafBlockPackedValues(
        out: DataOutput,
        commonPrefixLengths: IntArray,
        from: Int,
        count: Int,
        order: IntArray,
        packedValues: ByteArray,
        sortedDim: Int,
        leafCardinality: Int,
    ) {
        val bytesPerDim = config.bytesPerDim
        val packedBytesLen = config.packedBytesLength
        val prefixLenSum = commonPrefixLengths.sum()
        if (prefixLenSum == packedBytesLen) {
            out.writeByte(-1)
            return
        }

        val compressedByteOffset = sortedDim * bytesPerDim + commonPrefixLengths[sortedDim]
        val highCardinalityCost: Int
        val lowCardinalityCost: Int
        if (count == leafCardinality) {
            highCardinalityCost = 0
            lowCardinalityCost = 1
        } else {
            var numRunLens = 0
            var i = 0
            while (i < count) {
                val rl = runLen(order, packedValues, packedBytesLen, from, i, minOf(i + 0xFF, count), compressedByteOffset)
                numRunLens++
                i += rl
            }
            highCardinalityCost = count * (packedBytesLen - prefixLenSum - 1) + 2 * numRunLens
            lowCardinalityCost = leafCardinality * (packedBytesLen - prefixLenSum + 1)
        }

        if (lowCardinalityCost <= highCardinalityCost) {
            out.writeByte(-2)
            writeLowCardinalityLeaf(out, commonPrefixLengths, from, count, order, packedValues)
        } else {
            out.writeByte(sortedDim.toByte())
            writeHighCardinalityLeaf(out, commonPrefixLengths, from, count, order, packedValues, sortedDim, compressedByteOffset)
        }
    }

    private fun writeLowCardinalityLeaf(
        out: DataOutput,
        commonPrefixLengths: IntArray,
        from: Int,
        count: Int,
        order: IntArray,
        packedValues: ByteArray,
    ) {
        val bytesPerDim = config.bytesPerDim
        val packedBytesLen = config.packedBytesLength
        if (config.numIndexDims != 1) {
            writeActualBounds(out, commonPrefixLengths, from, count, order, packedValues)
        }
        var curOff = order[from] * packedBytesLen
        var runCount = 1
        for (i in 1 until count) {
            val nextOff = order[from + i] * packedBytesLen
            if (!equalsRange(packedValues, curOff, nextOff, packedBytesLen)) {
                out.writeVInt(runCount)
                for (dim in 0 until config.numDims) {
                    val prefix = commonPrefixLengths[dim]
                    val suffix = bytesPerDim - prefix
                    if (suffix > 0) {
                        out.writeBytes(packedValues, curOff + dim * bytesPerDim + prefix, suffix)
                    }
                }
                curOff = nextOff
                runCount = 1
            } else {
                runCount++
            }
        }
        out.writeVInt(runCount)
        for (dim in 0 until config.numDims) {
            val prefix = commonPrefixLengths[dim]
            val suffix = bytesPerDim - prefix
            if (suffix > 0) {
                out.writeBytes(packedValues, curOff + dim * bytesPerDim + prefix, suffix)
            }
        }
    }

    private fun writeHighCardinalityLeaf(
        out: DataOutput,
        commonPrefixLengths: IntArray,
        from: Int,
        count: Int,
        order: IntArray,
        packedValues: ByteArray,
        sortedDim: Int,
        compressedByteOffset: Int,
    ) {
        val bytesPerDim = config.bytesPerDim
        val packedBytesLen = config.packedBytesLength
        if (config.numIndexDims != 1) {
            writeActualBounds(out, commonPrefixLengths, from, count, order, packedValues)
        }
        commonPrefixLengths[sortedDim]++
        var i = 0
        while (i < count) {
            val rl = runLen(order, packedValues, packedBytesLen, from, i, minOf(i + 0xFF, count), compressedByteOffset)
            val prefixByte = packedValues[order[from + i] * packedBytesLen + compressedByteOffset]
            out.writeByte(prefixByte)
            out.writeByte(rl.toByte())
            for (j in i until (i + rl)) {
                val off = order[from + j] * packedBytesLen
                for (dim in 0 until config.numDims) {
                    val prefix = commonPrefixLengths[dim]
                    val suffix = bytesPerDim - prefix
                    if (suffix > 0) {
                        out.writeBytes(packedValues, off + dim * bytesPerDim + prefix, suffix)
                    }
                }
            }
            i += rl
        }
    }

    private fun writeActualBounds(
        out: DataOutput,
        commonPrefixLengths: IntArray,
        from: Int,
        count: Int,
        order: IntArray,
        packedValues: ByteArray,
    ) {
        val bytesPerDim = config.bytesPerDim
        val packedBytesLen = config.packedBytesLength
        for (dim in 0 until config.numIndexDims) {
            val prefix = commonPrefixLengths[dim]
            val suffix = bytesPerDim - prefix
            if (suffix > 0) {
                val firstOff = order[from] * packedBytesLen + dim * bytesPerDim + prefix
                var minOff = firstOff
                var maxOff = firstOff
                for (i in 1 until count) {
                    val curOff = order[from + i] * packedBytesLen + dim * bytesPerDim + prefix
                    if (compareUnsigned(packedValues, curOff, packedValues, minOff, suffix) < 0) {
                        minOff = curOff
                    } else if (compareUnsigned(packedValues, curOff, packedValues, maxOff, suffix) > 0) {
                        maxOff = curOff
                    }
                }
                out.writeBytes(packedValues, minOff, suffix)
                out.writeBytes(packedValues, maxOff, suffix)
            }
        }
    }

    private fun packIndex(
        numLeaves: Int,
        leafBlockFPs: LongArray,
        splitPackedValues: ByteArray,
        splitDimensionValues: ByteArray,
    ): ByteArray {
        val blocks = ArrayList<ByteArray>()
        val lastSplitValues = ByteArray(config.packedIndexBytesLength)
        val negativeDeltas = BooleanArray(config.numIndexDims)
        val buf = ResettableByteOutput()
        val totalSize = recursePackIndex(
            writeBuffer = buf,
            leafBlockFPs = leafBlockFPs,
            splitPackedValues = splitPackedValues,
            splitDimensionValues = splitDimensionValues,
            minBlockFP = 0L,
            blocks = blocks,
            lastSplitValues = lastSplitValues,
            negativeDeltas = negativeDeltas,
            isLeft = false,
            leavesOffset = 0,
            numLeaves = numLeaves,
        )
        val index = ByteArray(totalSize)
        var pos = 0
        for (block in blocks) {
            block.copyInto(index, destinationOffset = pos)
            pos += block.size
        }
        return index
    }

    private fun recursePackIndex(
        writeBuffer: ResettableByteOutput,
        leafBlockFPs: LongArray,
        splitPackedValues: ByteArray,
        splitDimensionValues: ByteArray,
        minBlockFP: Long,
        blocks: ArrayList<ByteArray>,
        lastSplitValues: ByteArray,
        negativeDeltas: BooleanArray,
        isLeft: Boolean,
        leavesOffset: Int,
        numLeaves: Int,
    ): Int {
        if (numLeaves == 1) {
            if (isLeft) return 0
            val delta = leafBlockFPs[leavesOffset] - minBlockFP
            writeBuffer.writeVLong(delta)
            val block = writeBuffer.takeAndReset()
            blocks.add(block)
            return block.size
        }

        val leftBlockFP: Long
        if (isLeft) {
            leftBlockFP = minBlockFP
        } else {
            leftBlockFP = leafBlockFPs[leavesOffset]
            writeBuffer.writeVLong(leftBlockFP - minBlockFP)
        }

        val numLeftLeaves = getNumLeftLeafNodes(numLeaves)
        val rightOffset = leavesOffset + numLeftLeaves
        val splitOffset = rightOffset - 1
        val splitDim = splitDimensionValues[splitOffset].toInt() and 0xFF
        val address = splitOffset * config.bytesPerDim
        val lastDimOff = splitDim * config.bytesPerDim

        val prefix = commonPrefixArrays(splitPackedValues, address, lastSplitValues, lastDimOff, config.bytesPerDim)
        val firstDiffByteDelta = if (prefix < config.bytesPerDim) {
            val d = (splitPackedValues[address + prefix].toInt() and 0xFF) -
                (lastSplitValues[lastDimOff + prefix].toInt() and 0xFF)
            if (negativeDeltas[splitDim]) -d else d
        } else {
            0
        }

        val code = (firstDiffByteDelta * (1 + config.bytesPerDim) + prefix) * config.numIndexDims + splitDim
        writeBuffer.writeVInt(code)

        val suffix = config.bytesPerDim - prefix
        val savedSplit = ByteArray(suffix)
        if (suffix > 1) {
            writeBuffer.writeBytes(splitPackedValues, address + prefix + 1, suffix - 1)
        }
        lastSplitValues.copyInto(savedSplit, destinationOffset = 0, startIndex = lastDimOff + prefix, endIndex = lastDimOff + prefix + suffix)
        splitPackedValues.copyInto(lastSplitValues, destinationOffset = lastDimOff + prefix, startIndex = address + prefix, endIndex = address + prefix + suffix)

        val headerBlock = writeBuffer.takeAndReset()
        blocks.add(headerBlock)

        val sizePlaceholderIdx = blocks.size
        blocks.add(ByteArray(0))

        val savedNeg = negativeDeltas[splitDim]
        negativeDeltas[splitDim] = true
        val leftNumBytes = recursePackIndex(
            writeBuffer = writeBuffer,
            leafBlockFPs = leafBlockFPs,
            splitPackedValues = splitPackedValues,
            splitDimensionValues = splitDimensionValues,
            minBlockFP = leftBlockFP,
            blocks = blocks,
            lastSplitValues = lastSplitValues,
            negativeDeltas = negativeDeltas,
            isLeft = true,
            leavesOffset = leavesOffset,
            numLeaves = numLeftLeaves,
        )
        if (numLeftLeaves != 1) {
            writeBuffer.writeVInt(leftNumBytes)
        }
        val sizeBlock = writeBuffer.takeAndReset()
        blocks[sizePlaceholderIdx] = sizeBlock

        negativeDeltas[splitDim] = false
        val rightNumBytes = recursePackIndex(
            writeBuffer = writeBuffer,
            leafBlockFPs = leafBlockFPs,
            splitPackedValues = splitPackedValues,
            splitDimensionValues = splitDimensionValues,
            minBlockFP = leftBlockFP,
            blocks = blocks,
            lastSplitValues = lastSplitValues,
            negativeDeltas = negativeDeltas,
            isLeft = false,
            leavesOffset = rightOffset,
            numLeaves = numLeaves - numLeftLeaves,
        )
        negativeDeltas[splitDim] = savedNeg
        savedSplit.copyInto(lastSplitValues, destinationOffset = lastDimOff + prefix)
        return headerBlock.size + sizeBlock.size + leftNumBytes + rightNumBytes
    }

    private fun getNumLeftLeafNodes(numLeaves: Int): Int {
        val lastFullLevel = 31 - numLeaves.countLeadingZeroBits()
        val leavesFullLevel = 1 shl lastFullLevel
        var numLeft = leavesFullLevel ushr 1
        val unbalanced = numLeaves - leavesFullLevel
        numLeft += minOf(unbalanced, numLeft)
        return numLeft
    }

    private fun sortSlice(
        order: IntArray,
        from: Int,
        to: Int,
        sortDim: Int,
        docIds: IntArray,
        packedValues: ByteArray,
    ) {
        if (to - from <= 1) return
        val mid = (from + to) ushr 1
        sortSlice(order, from, mid, sortDim, docIds, packedValues)
        sortSlice(order, mid, to, sortDim, docIds, packedValues)
        // Quick exit if already ordered
        if (comparePoints(order[mid - 1], order[mid], sortDim, docIds, packedValues) <= 0) return
        val temp = IntArray(to - from)
        var i = from
        var j = mid
        var k = 0
        while (i < mid && j < to) {
            if (comparePoints(order[i], order[j], sortDim, docIds, packedValues) <= 0) {
                temp[k++] = order[i++]
            } else {
                temp[k++] = order[j++]
            }
        }
        while (i < mid) temp[k++] = order[i++]
        while (j < to) temp[k++] = order[j++]
        temp.copyInto(order, destinationOffset = from)
    }

    private fun partition(
        order: IntArray,
        from: Int,
        to: Int,
        target: Int,
        splitDim: Int,
        docIds: IntArray,
        packedValues: ByteArray,
    ) {
        var lo = from
        var hi = to - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            val pivotIdx = medianOfThree(order, lo, mid, hi, splitDim, docIds, packedValues)
            val pivot = order[pivotIdx]
            var lt = lo
            var i = lo
            var gt = hi
            while (i <= gt) {
                val cmp = comparePoints(order[i], pivot, splitDim, docIds, packedValues)
                when {
                    cmp < 0 -> {
                        val tmp = order[lt]
                        order[lt++] = order[i]
                        order[i++] = tmp
                    }
                    cmp > 0 -> {
                        val tmp = order[i]
                        order[i] = order[gt]
                        order[gt--] = tmp
                    }
                    else -> i++
                }
            }
            if (target < lt) {
                hi = lt - 1
            } else if (target > gt) {
                lo = gt + 1
            } else {
                return
            }
        }
    }

    private fun medianOfThree(
        order: IntArray,
        a: Int,
        b: Int,
        c: Int,
        dim: Int,
        docIds: IntArray,
        packedValues: ByteArray,
    ): Int {
        val ab = comparePoints(order[a], order[b], dim, docIds, packedValues)
        val bc = comparePoints(order[b], order[c], dim, docIds, packedValues)
        val ac = comparePoints(order[a], order[c], dim, docIds, packedValues)
        return when {
            (ab <= 0 && bc <= 0) || (ab >= 0 && bc >= 0) -> b
            (ac <= 0 && bc >= 0) || (ac >= 0 && bc <= 0) -> c
            else -> a
        }
    }

    private fun comparePoints(
        idxA: Int,
        idxB: Int,
        dim: Int,
        docIds: IntArray,
        packedValues: ByteArray,
    ): Int {
        val packedLen = config.packedBytesLength
        val bytesPerDim = config.bytesPerDim
        val offA = idxA * packedLen
        val offB = idxB * packedLen
        val cmp = compareUnsigned(packedValues, offA + dim * bytesPerDim, packedValues, offB + dim * bytesPerDim, bytesPerDim)
        if (cmp != 0) return cmp
        if (config.numDims > config.numIndexDims) {
            val dataStart = config.packedIndexBytesLength
            val dataLen = packedLen - dataStart
            val dataCmp = compareUnsigned(packedValues, offA + dataStart, packedValues, offB + dataStart, dataLen)
            if (dataCmp != 0) return dataCmp
        }
        return docIds[idxA].compareTo(docIds[idxB])
    }

    private fun runLen(
        order: IntArray,
        packedValues: ByteArray,
        packedBytesLen: Int,
        from: Int,
        start: Int,
        end: Int,
        byteOffset: Int,
    ): Int {
        val b = packedValues[order[from + start] * packedBytesLen + byteOffset]
        for (i in (start + 1) until end) {
            if (packedValues[order[from + i] * packedBytesLen + byteOffset] != b) {
                return i - start
            }
        }
        return end - start
    }

    private class ResettableByteOutput : DataOutput() {
        private var buf = ByteArray(128)
        private var pos = 0

        override fun writeByte(b: Byte) {
            ensure(1)
            buf[pos++] = b
        }

        override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
            if (length == 0) return
            ensure(length)
            src.copyInto(buf, destinationOffset = pos, startIndex = offset, endIndex = offset + length)
            pos += length
        }

        fun takeAndReset(): ByteArray {
            val copy = buf.copyOf(pos)
            pos = 0
            return copy
        }

        private fun ensure(extra: Int) {
            val needed = pos + extra
            if (needed <= buf.size) return
            var newCap = buf.size * 2
            while (newCap < needed) newCap *= 2
            buf = buf.copyOf(newCap)
        }
    }
}

/**
 * Open BKD point readers for one segment opened by [Lucene90PointsFormat.open].
 */
public class Lucene90PointsReader internal constructor(
    private val readersByName: Map<String, PointValues>,
    private val readersByNumber: Map<Int, PointValues>,
    private val indexIn: IndexInput,
    private val dataIn: IndexInput,
) : AutoCloseable {
    /** Returns [PointValues] for the field named [fieldName], or `null` if none were written. */
    public operator fun get(fieldName: String): PointValues? = readersByName[fieldName]

    /** Returns [PointValues] for the field named [field], matching Lucene's `PointsReader.getValues`. */
    public fun getValues(field: String): PointValues? = readersByName[field]

    /** Verifies CRC-32 checksum integrity of the underlying `.kdi` and `.kdd` point files. */
    public fun checkIntegrity() {
        CodecUtil.checksumEntireFile(indexIn)
        CodecUtil.checksumEntireFile(dataIn)
    }

    /** Returns [PointValues] for the field numbered [fieldNumber], or `null` if none were written. */
    public fun byNumber(fieldNumber: Int): PointValues? = readersByNumber[fieldNumber]

    override fun close() {
        var firstError: Throwable? = null
        try {
            indexIn.close()
        } catch (t: Throwable) {
            firstError = t
        }
        try {
            dataIn.close()
        } catch (t: Throwable) {
            if (firstError == null) firstError = t else firstError.addSuppressed(t)
        }
        if (firstError != null) throw firstError
    }
}

/**
 * Point values format compatible with Apache Lucene's `Lucene90PointsFormat`
 * (`.kdm` metadata, `.kdi` BKD index, `.kdd` leaf blocks).
 */
public object Lucene90PointsFormat {
    /** File extension for BKD leaf data blocks. */
    public const val DATA_EXTENSION: String = "kdd"

    /** File extension for packed BKD inner-node index trees. */
    public const val INDEX_EXTENSION: String = "kdi"

    /** File extension for points metadata. */
    public const val META_EXTENSION: String = "kdm"

    internal const val DATA_CODEC_NAME: String = "Lucene90PointsFormatData"
    internal const val INDEX_CODEC_NAME: String = "Lucene90PointsFormatIndex"
    internal const val META_CODEC_NAME: String = "Lucene90PointsFormatMeta"

    /** Format version writing scalar 24-bit doc IDs (`BKDWriter.VERSION_META_FILE`). */
    public const val VERSION_START: Int = 0

    /** Format version enabling vectorized 24-bit and 21-bit doc ID packing. */
    public const val VERSION_BKD_VECTORIZED_BPV24: Int = 1

    /** Latest format version written by Lucene 9.10+ and 10.x. */
    public const val VERSION_CURRENT: Int = VERSION_BKD_VECTORIZED_BPV24

    /**
     * Writes all non-empty [fields] for [segment] into `.kdm`, `.kdi`, and `.kdd` files.
     */
    public fun write(
        dir: Directory,
        segment: SegmentInfo,
        fields: List<FieldPoints>,
        segmentSuffix: String = "",
        version: Int = VERSION_CURRENT,
    ) {
        require(version in VERSION_START..VERSION_CURRENT) {
            "Unsupported points format version: $version"
        }
        val bkdVersion = if (version >= VERSION_BKD_VECTORIZED_BPV24) {
            BkdConfig.VERSION_VECTORIZE_BPV24_AND_INTRODUCE_BPV21
        } else {
            BkdConfig.VERSION_META_FILE
        }

        val metaName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)
        val indexName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, INDEX_EXTENSION)
        val dataName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, DATA_EXTENSION)

        dir.createOutput(metaName).use { metaOut ->
            dir.createOutput(indexName).use { indexOut ->
                dir.createOutput(dataName).use { dataOut ->
                    CodecUtil.writeIndexHeader(metaOut, META_CODEC_NAME, version, segment.id, segmentSuffix)
                    CodecUtil.writeIndexHeader(indexOut, INDEX_CODEC_NAME, version, segment.id, segmentSuffix)
                    CodecUtil.writeIndexHeader(dataOut, DATA_CODEC_NAME, version, segment.id, segmentSuffix)

                    for (field in fields) {
                        if (field.docIds.isEmpty()) continue
                        val writer = BkdWriter(field.config, bkdVersion)
                        val startMetaPos = metaOut.filePointer
                        // Write fieldNumber right before BKD meta header if non-empty
                        metaOut.writeInt(field.fieldNumber)
                        val wrote = writer.writeField(field, metaOut, indexOut, dataOut)
                        check(wrote || metaOut.filePointer == startMetaPos + 4)
                    }

                    metaOut.writeInt(-1)
                    CodecUtil.writeFooter(indexOut)
                    CodecUtil.writeFooter(dataOut)
                    metaOut.writeLong(indexOut.filePointer)
                    metaOut.writeLong(dataOut.filePointer)
                    CodecUtil.writeFooter(metaOut)
                }
            }
        }
    }

    /**
     * Opens `.kdm`, `.kdi`, and `.kdd` for [segment], validates headers and footers, and returns a
     * [Lucene90PointsReader].
     */
    public fun open(
        dir: Directory,
        segment: SegmentInfo,
        fieldInfos: FieldInfos,
        segmentSuffix: String = "",
    ): Lucene90PointsReader {
        val metaName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)
        val indexName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, INDEX_EXTENSION)
        val dataName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, DATA_EXTENSION)

        val indexIn = dir.openInput(indexName)
        var dataIn: IndexInput? = null
        try {
            CodecUtil.checkIndexHeader(indexIn, INDEX_CODEC_NAME, VERSION_START, VERSION_CURRENT, segment.id, segmentSuffix)
            CodecUtil.retrieveChecksum(indexIn)

            dataIn = dir.openInput(dataName)
            CodecUtil.checkIndexHeader(dataIn, DATA_CODEC_NAME, VERSION_START, VERSION_CURRENT, segment.id, segmentSuffix)
            CodecUtil.retrieveChecksum(dataIn)

            val byNumber = LinkedHashMap<Int, PointValues>()
            val byName = LinkedHashMap<String, PointValues>()
            val indexLength: Long
            val dataLength: Long

            dir.openChecksumInput(metaName).use { metaIn ->
                CodecUtil.checkIndexHeader(metaIn, META_CODEC_NAME, VERSION_START, VERSION_CURRENT, segment.id, segmentSuffix)
                while (true) {
                    val fieldNumber = metaIn.readInt()
                    if (fieldNumber == -1) break
                    if (fieldNumber < 0) {
                        throw CorruptIndexException("Illegal field number in points meta: $fieldNumber")
                    }
                    val reader = BkdReader(metaIn, indexIn, dataIn)
                    byNumber[fieldNumber] = reader
                    val fi = fieldInfos.byNumber(fieldNumber)
                    if (fi != null) {
                        byName[fi.name] = reader
                    }
                }
                indexLength = metaIn.readLong()
                dataLength = metaIn.readLong()
                CodecUtil.checkFooter(metaIn)
            }

            if (indexLength != indexIn.length) {
                throw CorruptIndexException("Points index length mismatch: expected=$indexLength actual=${indexIn.length}")
            }
            if (dataLength != dataIn.length) {
                throw CorruptIndexException("Points data length mismatch: expected=$dataLength actual=${dataIn.length}")
            }
            CodecUtil.retrieveChecksum(indexIn)
            CodecUtil.retrieveChecksum(dataIn)
            return Lucene90PointsReader(byName, byNumber, indexIn, dataIn)
        } catch (t: Throwable) {
            try {
                dataIn?.close()
            } catch (suppressed: Throwable) {
                t.addSuppressed(suppressed)
            }
            try {
                indexIn.close()
            } catch (suppressed: Throwable) {
                t.addSuppressed(suppressed)
            }
            throw t
        }
    }
}

private fun compareUnsigned(a: ByteArray, aOff: Int, b: ByteArray, bOff: Int, len: Int): Int {
    for (i in 0 until len) {
        val ai = a[aOff + i].toInt() and 0xFF
        val bi = b[bOff + i].toInt() and 0xFF
        if (ai != bi) return ai - bi
    }
    return 0
}

private fun commonPrefixArrays(a: ByteArray, aOff: Int, b: ByteArray, bOff: Int, limit: Int): Int {
    for (i in 0 until limit) {
        if (a[aOff + i] != b[bOff + i]) return i
    }
    return limit
}

private fun commonPrefixSameArray(buf: ByteArray, offA: Int, offB: Int, limit: Int): Int {
    for (i in 0 until limit) {
        if (buf[offA + i] != buf[offB + i]) return i
    }
    return limit
}

private fun equalsRange(buf: ByteArray, offA: Int, offB: Int, len: Int): Boolean {
    for (i in 0 until len) {
        if (buf[offA + i] != buf[offB + i]) return false
    }
    return true
}
