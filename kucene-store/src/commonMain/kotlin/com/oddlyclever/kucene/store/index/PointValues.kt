package com.oddlyclever.kucene.store.index

import kotlin.math.pow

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

        /** BKD codec header name. */
        public const val CODEC_NAME: String = "BKD"
        /** BKD format version, as Lucene's `BKDWriter.VERSION_START`. */
        public const val VERSION_START: Int = 4
        /** BKD format version, as Lucene's `BKDWriter.VERSION_LEAF_STORES_BOUNDS`. */
        public const val VERSION_LEAF_STORES_BOUNDS: Int = 5
        /** BKD format version, as Lucene's `BKDWriter.VERSION_SELECTIVE_INDEXING`. */
        public const val VERSION_SELECTIVE_INDEXING: Int = 6
        /** BKD format version, as Lucene's `BKDWriter.VERSION_LOW_CARDINALITY_LEAVES`. */
        public const val VERSION_LOW_CARDINALITY_LEAVES: Int = 7
        /** BKD format version, as Lucene's `BKDWriter.VERSION_META_FILE`. */
        public const val VERSION_META_FILE: Int = 9
        /** BKD format version, as Lucene's `BKDWriter.VERSION_VECTORIZE_BPV24_AND_INTRODUCE_BPV21`. */
        public const val VERSION_VECTORIZE_BPV24_AND_INTRODUCE_BPV21: Int = 10
        /** BKD format version, as Lucene's `BKDWriter.VERSION_CURRENT`. */
        public const val VERSION_CURRENT: Int = VERSION_VECTORIZE_BPV24_AND_INTRODUCE_BPV21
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

    /** An estimate of the points [visitor] matches, like Lucene's `PointValues.estimatePointCount`. */
    public fun estimatePointCount(visitor: PointIntersectVisitor): Long = estimatePointCount(visitor, pointTree(), Long.MAX_VALUE)

    /** An estimate of the documents [visitor] matches, like Lucene's `PointValues.estimateDocCount`. */
    public fun estimateDocCount(visitor: PointIntersectVisitor): Long {
        val estimatedPointCount = estimatePointCount(visitor)
        val docCount = docCount
        val size = size.toDouble()
        return when {
            estimatedPointCount >= size -> docCount.toLong()
            size == docCount.toDouble() || estimatedPointCount == 0L -> estimatedPointCount
            else -> {
                val estimate = (docCount * (1.0 - ((size - estimatedPointCount) / size).pow(size / docCount))).toLong()
                if (estimate == 0L) 1L else estimate
            }
        }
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

    public companion object {
        /** Most bytes one dimension may take, like Lucene's `PointValues.MAX_NUM_BYTES`. */
        public const val MAX_NUM_BYTES: Int = 16

        /** Most dimensions a point may have, like Lucene's `PointValues.MAX_DIMENSIONS`. */
        public const val MAX_DIMENSIONS: Int = 16

        /** Most indexed dimensions a point may have, like Lucene's `PointValues.MAX_INDEX_DIMENSIONS`. */
        public const val MAX_INDEX_DIMENSIONS: Int = 8

        /** Total points of [field] across [reader], like Lucene's `PointValues.size(IndexReader, String)`. */
        public fun size(reader: IndexReader, field: String): Long = reader.leaves().sumOf { it.reader.pointValues(field)?.size ?: 0L }

        /** Documents with a point in [field], summed over segments, like Lucene's `PointValues.getDocCount(IndexReader, String)`. */
        public fun getDocCount(reader: IndexReader, field: String): Int = reader.leaves().sumOf { it.reader.pointValues(field)?.docCount ?: 0 }

        /** Per-dimension minimum of [field] across [reader], or `null` without points, like Lucene's `PointValues.getMinPackedValue`. */
        public fun getMinPackedValue(reader: IndexReader, field: String): ByteArray? = merge(reader, field, min = true)

        /** Per-dimension maximum of [field] across [reader], or `null` without points, like Lucene's `PointValues.getMaxPackedValue`. */
        public fun getMaxPackedValue(reader: IndexReader, field: String): ByteArray? = merge(reader, field, min = false)

        private fun merge(reader: IndexReader, field: String, min: Boolean): ByteArray? {
            var out: ByteArray? = null
            for (ctx in reader.leaves()) {
                val values = ctx.reader.pointValues(field) ?: continue
                val leaf = if (min) values.minPackedValue else values.maxPackedValue
                if (out == null) {
                    out = leaf.copyOf()
                } else {
                    val bytes = values.getBytesPerDimension()
                    for (dim in 0 until values.getNumIndexDimensions()) {
                        val off = dim * bytes
                        val c = compareUnsigned(leaf, off, out, off, bytes)
                        if (if (min) c < 0 else c > 0) leaf.copyInto(out, off, off, off + bytes)
                    }
                }
            }
            return out
        }

        /**
         * Whether [visitor] is estimated to match at least [upperBound] points of [pointTree], like Lucene's
         * `PointValues.isEstimatedPointCountGreaterThanOrEqualTo`.
         */
        public fun isEstimatedPointCountGreaterThanOrEqualTo(visitor: PointIntersectVisitor, pointTree: PointTree, upperBound: Long): Boolean =
            estimatePointCount(visitor, pointTree, upperBound) >= upperBound

        private fun estimatePointCount(visitor: PointIntersectVisitor, tree: PointTree, upperBound: Long): Long =
            when (visitor.compare(tree.minPackedValue, tree.maxPackedValue)) {
                PointRelation.CellOutsideQuery -> 0L
                PointRelation.CellInsideQuery -> tree.size()
                PointRelation.CellCrossesQuery -> if (tree.moveToChild()) {
                    var cost = 0L
                    do {
                        cost += estimatePointCount(visitor, tree, upperBound - cost)
                    } while (cost < upperBound && tree.moveToSibling())
                    tree.moveToParent()
                    cost
                } else {
                    (tree.size() + 1) / 2
                }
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
