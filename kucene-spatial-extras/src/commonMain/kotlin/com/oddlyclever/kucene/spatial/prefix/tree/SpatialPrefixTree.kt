package com.oddlyclever.kucene.spatial.prefix.tree

import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Rectangle
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import com.oddlyclever.kucene.spatial.shape.SpatialRelation
import kotlin.jvm.JvmName
import kotlin.math.sqrt

/**
 * Represents a rectangular cell region in a [SpatialPrefixTree], matching Apache Lucene's
 * `org.apache.lucene.spatial.prefix.tree.Cell`.
 */
public interface Cell {
    /** Relationship relative to the current query shape filter (used during tree traversal). */
    public fun getShapeRel(): SpatialRelation?

    /** Updates [rel] relative to a query shape filter. */
    public fun setShapeRel(rel: SpatialRelation?)

    /** Returns `true` if this cell has no indexed children beneath it (or is at max precision). */
    public fun isLeaf(): Boolean

    /** Marks this cell as a leaf cell. */
    public fun setLeaf()

    /** Returns the string term token INCLUDING any leaf marker byte. */
    public fun getTokenStringWithLeaf(): String

    /** Returns the string term token WITHOUT any leaf marker byte. */
    public fun getTokenStringNoLeaf(): String

    /** Returns the prefix depth (`0` for the world cell, `1..maxLevels` otherwise). */
    public fun getLevel(): Int

    /** Returns an iterator over child cells at `level + 1` intersecting [shapeFilter]. */
    public fun getNextLevelCells(shapeFilter: Shape?): CellIterator

    /** Returns the geometric [Shape] represented by this cell. */
    public fun getShape(): Shape

    /** Returns `true` if this cell's non-leaf token is a strict or equal prefix of [c]. */
    public fun isPrefixOf(c: Cell): Boolean

    /** Compares non-leaf tokens of `this` and [fromCell] in inverted-index term order. */
    public fun compareToNoLeaf(fromCell: Cell): Int
}

/**
 * Marker interface for [Cell] implementations whose subcells hold no traversal-coupled state and
 * can therefore be pruned by `RecursivePrefixTreeStrategy.pruneLeafyBranches`, matching Lucene's
 * `CellCanPrune`.
 */
public interface CellCanPrune : Cell {
    /** Returns the total number of direct child cells at `level + 1`. */
    public fun getSubCellsSize(): Int

    /** Returns this cell's immediate parent cell at `level - 1`, or `null` at level 0. */
    public fun getParentCell(): Cell?
}

/**
 * Mutable iterator over [Cell] instances supporting [remove] to prune child descent in
 * [TreeCellIterator], matching Lucene's `CellIterator`.
 */
public abstract class CellIterator : MutableIterator<Cell> {
    protected var nextCell: Cell? = null
    protected var thisCell: Cell? = null

    /** Returns the cell most recently returned by [next]. */
    public fun thisCell(): Cell? = thisCell

    override fun next(): Cell {
        if (nextCell == null && !hasNext()) {
            throw NoSuchElementException()
        }
        thisCell = nextCell
        nextCell = null
        return thisCell!!
    }

    override fun remove() {
        throw UnsupportedOperationException()
    }

    /**
     * Advances until reaching a cell with `compareToNoLeaf(fromCell) >= 0`, returning that cell or
     * `null` if exhausted, matching Apache Lucene's `CellIterator.nextFrom(Cell)`.
     */
    public open fun nextFrom(fromCell: Cell): Cell? {
        while (hasNext()) {
            val c = next()
            if (c.compareToNoLeaf(fromCell) >= 0) return c
        }
        return null
    }
}

/** [CellIterator] yielding exactly one [Cell]. */
public class SingletonCellIterator(cell: Cell) : CellIterator() {
    init {
        this.nextCell = cell
    }

    override fun hasNext(): Boolean = nextCell != null
}

/** Filters an inner cell iterator against an optional [shapeFilter], recording [Cell.setShapeRel]. */
public class FilterCellIterator(
    private val baseIter: Iterator<Cell>,
    private val shapeFilter: Shape?,
) : CellIterator() {
    override fun hasNext(): Boolean {
        if (nextCell != null) return true
        while (baseIter.hasNext()) {
            val candidate = baseIter.next()
            if (shapeFilter != null) {
                val rel = candidate.getShape().relate(shapeFilter)
                if (!rel.intersects()) continue
                candidate.setShapeRel(rel)
                if (rel == SpatialRelation.WITHIN) {
                    candidate.setLeaf()
                }
            }
            nextCell = candidate
            return true
        }
        return false
    }
}

/**
 * Depth-first iterator decomposing a [Shape] into [SpatialPrefixTree] cells down to [detailLevel],
 * matching Lucene's `TreeCellIterator`.
 */
internal class TreeCellIterator(
    private val shapeFilter: Shape?,
    detailLevel: Int,
    parentCell: Cell,
) : CellIterator() {
    private val iterStack: Array<CellIterator?> = arrayOfNulls(detailLevel)
    private var stackIdx: Int = 0
    private var descend: Boolean = false

    init {
        require(parentCell.getLevel() == 0) { "Root cell must have level 0" }
        iterStack[0] = parentCell.getNextLevelCells(shapeFilter)
    }

    override fun hasNext(): Boolean {
        if (nextCell != null) return true
        while (true) {
            if (stackIdx == -1) return false
            val curIter = iterStack[stackIdx]!!
            if (descend && !(stackIdx == iterStack.size - 1 || curIter.thisCell()!!.isLeaf())) {
                val nextIter = curIter.thisCell()!!.getNextLevelCells(shapeFilter)
                iterStack[++stackIdx] = nextIter
            }
            val topIter = iterStack[stackIdx]!!
            if (topIter.hasNext()) {
                val cell = topIter.next()
                if (stackIdx == iterStack.size - 1 && shapeFilter !is Point) {
                    cell.setLeaf()
                }
                nextCell = cell
                break
            }
            iterStack[stackIdx--] = null
            descend = false
        }
        descend = true
        return true
    }

    override fun remove() {
        descend = false
    }
}

/**
 * Abstract hierarchical grid decomposing 2D or 1D spaces into string-encoded prefix cells, matching
 * Apache Lucene's `org.apache.lucene.spatial.prefix.tree.SpatialPrefixTree`.
 */
public abstract class SpatialPrefixTree(
    protected val ctx: SpatialContext,
    @get:JvmName("maxLevelsProperty")
    public val maxLevels: Int,
) {
    init {
        require(maxLevels > 0) { "maxLevels must be positive, got $maxLevels" }
    }

    /** Returns the [SpatialContext] associated with this tree. */
    public fun getSpatialContext(): SpatialContext = ctx

    /** Returns maximum depth (precision levels) supported by this tree. */
    public fun getMaxLevels(): Int = maxLevels

    /** Returns the level `1..maxLevels` whose cell diagonal fits within [dist]. */
    public abstract fun getLevelForDistance(dist: Double): Int

    /** Returns an approximate upper-bound corner-to-corner cell size at [level]. */
    public abstract fun getDistanceForLevel(level: Int): Double

    /** Returns the level-0 root cell covering the entire domain. */
    public abstract fun getWorldCell(): Cell

    /** Parses an indexed term string into a [Cell], optionally reusing [scratch]. */
    public abstract fun readCell(term: String, scratch: Cell? = null): Cell

    /** Returns a depth-first [CellIterator] covering [shape] down to [detailLevel]. */
    public open fun getTreeCellIterator(shape: Shape?, detailLevel: Int): CellIterator {
        require(detailLevel in 1..maxLevels) { "detailLevel ($detailLevel) out of 1..$maxLevels" }
        return TreeCellIterator(shape, detailLevel, getWorldCell())
    }

    override fun toString(): String = "${this::class.simpleName}(maxLevels:$maxLevels,ctx:$ctx)"
}

/** Shared cell base for ASCII-tokenized [GeohashPrefixTree] and [QuadPrefixTree]. */
public abstract class LegacyCell(
    rawToken: String,
) : CellCanPrune {
    protected var token: String
    protected var leafFlag: Boolean = false
    protected var cachedShapeRel: SpatialRelation? = null
    protected var cachedShape: Shape? = null

    init {
        if (rawToken.isNotEmpty() && rawToken.last() == LEAF_CHAR) {
            this.token = rawToken.substring(0, rawToken.length - 1)
            this.leafFlag = true
        } else {
            this.token = rawToken
            this.leafFlag = false
        }
        if (token.length >= getMaxLevelsInternal()) {
            this.leafFlag = true
        }
    }

    /** Reads [term] into this cell instance, resetting cached shape state. */
    internal open fun resetFromTerm(term: String) {
        cachedShapeRel = null
        cachedShape = null
        if (term.isNotEmpty() && term.last() == LEAF_CHAR) {
            token = term.substring(0, term.length - 1)
            leafFlag = true
        } else {
            token = term
            leafFlag = false
        }
        if (token.length >= getMaxLevelsInternal()) {
            leafFlag = true
        }
    }

    private fun getMaxLevelsInternal(): Int = getGrid().getMaxLevels()

    /** Returns owning [SpatialPrefixTree]. */
    protected abstract fun getGrid(): SpatialPrefixTree

    /** Returns all child cells at `level + 1`. */
    protected abstract fun getSubCells(): Collection<Cell>

    /** Returns the child cell containing [p] at `level + 1`. */
    protected abstract fun getSubCell(p: Point): LegacyCell

    override fun getShapeRel(): SpatialRelation? = cachedShapeRel
    override fun setShapeRel(rel: SpatialRelation?) {
        cachedShapeRel = rel
    }

    override fun isLeaf(): Boolean = leafFlag
    override fun setLeaf() {
        leafFlag = true
    }

    override fun getTokenStringWithLeaf(): String =
        if (!leafFlag || getLevel() >= getGrid().getMaxLevels()) token else token + LEAF_CHAR

    override fun getTokenStringNoLeaf(): String = token

    override fun getLevel(): Int = token.length

    override fun getParentCell(): Cell? =
        if (token.isEmpty()) null else getGrid().readCell(token.substring(0, token.length - 1), null)

    override fun getNextLevelCells(shapeFilter: Shape?): CellIterator {
        return if (shapeFilter is Point) {
            val sub = getSubCell(shapeFilter)
            sub.setShapeRel(SpatialRelation.CONTAINS)
            SingletonCellIterator(sub)
        } else {
            FilterCellIterator(getSubCells().iterator(), shapeFilter)
        }
    }

    override fun isPrefixOf(c: Cell): Boolean = c.getTokenStringNoLeaf().startsWith(token)

    override fun compareToNoLeaf(fromCell: Cell): Int =
        token.compareTo(fromCell.getTokenStringNoLeaf())

    override fun equals(other: Any?): Boolean =
        this === other || (other is LegacyCell && this::class == other::class && token == other.token)

    override fun hashCode(): Int = token.hashCode()

    override fun toString(): String = getTokenStringWithLeaf()

    public companion object {
        /** ASCII leaf suffix character (`'+'`), sorting lexicographically before `[0-9A-Za-z]`. */
        public const val LEAF_CHAR: Char = '+'
    }
}

/** Shared base for [GeohashPrefixTree] and [QuadPrefixTree]. */
public abstract class LegacyPrefixTree(
    ctx: SpatialContext,
    maxLevels: Int,
) : SpatialPrefixTree(ctx, maxLevels) {
    override fun getDistanceForLevel(level: Int): Double {
        require(level in 1..maxLevels) { "Level must be in 1 to $maxLevels" }
        val cell = getCell(ctx.getWorldBounds().getCenter(), level)
        val bbox = cell.getShape().getBoundingBox()
        val width = bbox.getWidth()
        val height = bbox.getHeight()
        return sqrt(width * width + height * height)
    }

    /** Returns the cell containing [p] at [level]. */
    protected abstract fun getCell(p: Point, level: Int): Cell

    override fun readCell(term: String, scratch: Cell?): Cell {
        val cell = (scratch as? LegacyCell) ?: (getWorldCell() as LegacyCell)
        cell.resetFromTerm(term)
        return cell
    }

    override fun getTreeCellIterator(shape: Shape?, detailLevel: Int): CellIterator {
        if (shape !is Point) return super.getTreeCellIterator(shape, detailLevel)
        val leafCell = getCell(shape, detailLevel)
        val full = leafCell.getTokenStringNoLeaf()
        val cells = ArrayList<Cell>(detailLevel)
        for (i in 1 until detailLevel) {
            cells.add(readCell(full.substring(0, i), null))
        }
        cells.add(leafCell)
        return FilterCellIterator(cells.iterator(), null)
    }
}

/**
 * Abstract factory constructing [SpatialPrefixTree] instances from configuration maps, matching
 * Apache Lucene's `org.apache.lucene.spatial.prefix.tree.SpatialPrefixTreeFactory`.
 */
public abstract class SpatialPrefixTreeFactory {
    protected lateinit var args: Map<String, String>
    protected lateinit var ctx: SpatialContext
    protected var maxLevels: Int? = null

    /** Initializes and builds a [SpatialPrefixTree] from [args] under [ctx]. */
    public fun init(args: Map<String, String>, ctx: SpatialContext): SpatialPrefixTree {
        this.args = args
        this.ctx = ctx
        initMaxLevels()
        return newSPT()
    }

    private fun initMaxLevels() {
        val mlStr = args[MAX_LEVELS]
        if (mlStr != null) {
            maxLevels = mlStr.toInt()
            return
        }
        val maxDistErrStr = args[MAX_DIST_ERR]
        if (maxDistErrStr != null) {
            val maxDistErr = maxDistErrStr.toDouble()
            maxLevels = getLevelForDistance(maxDistErr)
        }
    }

    protected abstract fun getLevelForDistance(degrees: Double): Int
    protected abstract fun newSPT(): SpatialPrefixTree

    public companion object {
        /** Configuration key choosing prefix tree implementation (`geohash`, `quad`, `packedQuad`). */
        public const val PREFIX_TREE: String = "prefixTree"

        /** Configuration key specifying explicit [SpatialPrefixTree.maxLevels]. */
        public const val MAX_LEVELS: String = "maxLevels"

        /** Configuration key specifying max cell error distance in degrees. */
        public const val MAX_DIST_ERR: String = "maxDistErr"

        /** Supported prefix tree names: `"geohash"`, `"quad"`, `"packedQuad"`. */
        public fun makeSPT(
            args: Map<String, String>,
            ctx: SpatialContext,
        ): SpatialPrefixTree {
            val name = args[PREFIX_TREE]
                ?: if (ctx.isGeo()) "geohash" else "quad"
            val factory: SpatialPrefixTreeFactory = when (name.lowercase()) {
                "geohash" -> GeohashPrefixTree.Factory()
                "quad" -> QuadPrefixTree.Factory()
                "packedquad" -> PackedQuadPrefixTree.Factory()
                else -> throw IllegalArgumentException("Unknown prefixTree: $name")
            }
            return factory.init(args, ctx)
        }
    }
}

/** Encodes raw byte slice into uppercase hex (order-preserving, 7-bit clean ASCII). */
internal fun ByteArray.toUpperHex(offset: Int = 0, length: Int = size): String {
    val chars = CharArray(length * 2)
    val digits = HEX_CHARS
    for (i in 0 until length) {
        val v = this[offset + i].toInt() and 0xFF
        chars[i * 2] = digits[v ushr 4]
        chars[i * 2 + 1] = digits[v and 0x0F]
    }
    return chars.concatToString()
}

/** Decodes uppercase/lowercase hex back into bytes. */
internal fun String.fromHexBytes(): ByteArray {
    require(length % 2 == 0) { "Hex string length must be even, got $length" }
    val out = ByteArray(length / 2)
    for (i in out.indices) {
        val hi = hexDigit(this[i * 2])
        val lo = hexDigit(this[i * 2 + 1])
        out[i] = ((hi shl 4) or lo).toByte()
    }
    return out
}

private fun hexDigit(c: Char): Int = when (c) {
    in '0'..'9' -> c.code - '0'.code
    in 'A'..'F' -> c.code - 'A'.code + 10
    in 'a'..'f' -> c.code - 'a'.code + 10
    else -> throw IllegalArgumentException("Invalid hex char: '$c'")
}

private val HEX_CHARS = charArrayOf(
    '0', '1', '2', '3', '4', '5', '6', '7',
    '8', '9', 'A', 'B', 'C', 'D', 'E', 'F',
)
