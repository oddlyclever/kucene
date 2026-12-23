package com.oddlyclever.kucene.spatial.prefix.tree

import com.oddlyclever.kucene.spatial.shape.RectangleImpl
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import com.oddlyclever.kucene.spatial.shape.SpatialContextFactory
import com.oddlyclever.kucene.spatial.shape.SpatialRelation

/**
 * Hierarchical 1-D prefix tree decomposing numbers and closed ranges `[start TO end]` into customizable
 * branching factors per level, matching Apache Lucene's `NumberRangePrefixTree`.
 *
 * Terms are encoded as unsigned 7-bit/15-bit cell paths mapped losslessly into order-preserving
 * uppercase hexadecimal strings (`00` leaf marker sorts strictly before child cell numbers).
 */
public abstract class NumberRangePrefixTree protected constructor(
    maxSubCellsByLevel: IntArray,
) : SpatialPrefixTree(DUMMY_CTX, maxSubCellsByLevel.size) {
    protected val maxSubCellsByLevel: IntArray = maxSubCellsByLevel.copyOf()
    protected val termLenByLevel: IntArray = IntArray(maxSubCellsByLevel.size + 1)
    protected val levelByTermLen: IntArray

    init {
        var termLen = 0
        termLenByLevel[0] = 0
        for (level in 1..maxLevels) {
            val subCells = maxSubCellsByLevel[level - 1]
            require(subCells in 1..(1 shl 15)) {
                "maxSubCellsByLevel[$level] out of bounds 1..32768: $subCells"
            }
            val delta = if (subCells > 255) 2 else 1
            termLen += delta
            termLenByLevel[level] = termLen
        }
        levelByTermLen = IntArray(termLen + 1) { -1 }
        levelByTermLen[0] = 0
        for (level in 1..maxLevels) {
            levelByTermLen[termLenByLevel[level]] = level
        }
    }

    /** Marker interface for 1D unit and span shapes handled by [NumberRangePrefixTree]. */
    public interface NRShape : Shape {
        /** Returns a copy rounded up in granularity to [targetLevel]. */
        public fun roundToLevel(targetLevel: Int): NRShape

        override fun getBoundingBox(): com.oddlyclever.kucene.spatial.shape.Rectangle = DUMMY_CTX.getWorldBounds()
        override fun hasArea(): Boolean = false
        override fun getArea(ctx: SpatialContext?): Double = 0.0
        override fun getCenter(): com.oddlyclever.kucene.spatial.shape.Point =
            DUMMY_CTX.getShapeFactory().pointXY(0.0, 0.0)

        override fun getBuffered(distance: Double, ctx: SpatialContext): Shape = this
        override fun isEmpty(): Boolean = false
        override fun getContext(): SpatialContext = DUMMY_CTX
    }

    /** Single discrete prefix-tree path (point or bucket) at depth [getLevel]. */
    public interface UnitNRShape : NRShape, Comparable<UnitNRShape> {
        /** Depth in the prefix tree (`0` for the full universe). */
        public fun getLevel(): Int

        /** Cell index in `0 until getNumSubCells(parent)` at `level` (`1..getLevel()`). */
        public fun getValAtLevel(level: Int): Int

        /** Ancestor unit shape truncated at [level] (`0..getLevel()`). */
        public fun getShapeAtLevel(level: Int): UnitNRShape

        override fun roundToLevel(targetLevel: Int): UnitNRShape

        /** Creates an independent copy of this shape. */
        public fun copy(): UnitNRShape
    }

    /** Converts a domain value (such as [UtcDateTime]) into a [UnitNRShape]. */
    public abstract fun toUnitShape(value: Any): UnitNRShape

    /** Converts a [UnitNRShape] back into its domain object representation. */
    public abstract fun toObject(shape: UnitNRShape): Any

    /** Formats a [UnitNRShape] into a string accepted by [parseUnitShape]. */
    protected abstract fun toString(lv: UnitNRShape): String

    /** Parses a string into a [UnitNRShape]. `"*"` yields the level-0 full-universe shape. */
    protected abstract fun parseUnitShape(str: String): UnitNRShape

    /** Parses either a unit string (`"2020-05"`) or an inclusive range (`"[a TO b]"`). */
    public open fun parseShape(str: String): NRShape {
        require(str.isNotEmpty()) { "str is empty" }
        if (str.startsWith('[')) {
            require(str.endsWith(']')) { "Range must end with ']': $str" }
            val mid = str.indexOf(" TO ")
            require(mid >= 0) { "Range missing ' TO ': $str" }
            val left = parseUnitShape(str.substring(1, mid).trim())
            val right = parseUnitShape(str.substring(mid + 4, str.length - 1).trim())
            return toRangeShape(left, right)
        }
        require(!str.startsWith('{')) { "Exclusive ranges are not supported: $str" }
        return parseUnitShape(str)
    }

    /** Constructs a normalized inclusive [NRShape] spanning [startUnit]..[endUnit]. */
    public open fun toRangeShape(startUnit: UnitNRShape, endUnit: UnitNRShape): NRShape {
        val normStart = startUnit.getShapeAtLevel(truncateStartVals(startUnit, 0))
        val normEnd = endUnit.getShapeAtLevel(truncateEndVals(endUnit, 0))
        val cmp = comparePrefix(normStart, normEnd)
        require(cmp <= 0) { "Wrong order: $normStart TO $normEnd" }
        if (cmp == 0) {
            if (normStart.getLevel() == normEnd.getLevel()) return normStart
            if (normEnd.getLevel() > normStart.getLevel()) {
                if (truncateStartVals(normEnd, normStart.getLevel()) == normStart.getLevel()) {
                    return normEnd
                }
            } else {
                if (truncateEndVals(normStart, normEnd.getLevel()) == normEnd.getLevel()) {
                    return normStart
                }
            }
        }
        return SpanUnitsNRShape(normStart.copy(), normEnd.copy())
    }

    private fun truncateStartVals(lv: UnitNRShape, endLevel: Int): Int {
        for (level in lv.getLevel() downTo endLevel + 1) {
            if (lv.getValAtLevel(level) != 0) return level
        }
        return endLevel
    }

    private fun truncateEndVals(lv: UnitNRShape, endLevel: Int): Int {
        for (level in lv.getLevel() downTo endLevel + 1) {
            val max = getNumSubCells(lv.getShapeAtLevel(level - 1)) - 1
            if (lv.getValAtLevel(level) != max) return level
        }
        return endLevel
    }

    /** Returns the number of child buckets directly beneath [lv]. */
    public open fun getNumSubCells(lv: UnitNRShape): Int = maxSubCellsByLevel[lv.getLevel()]

    /** Returns a mutable [NRCell] stack initialized at level `0` (or populated via [toShape]). */
    protected fun toShape(valStack: IntArray, len: Int): UnitNRShape {
        val copy = NRCell(IntArray(maxLevels + 1), len)
        for (i in 1..len) {
            copy.vals[i] = valStack[i]
        }
        return copy.getShapeAtLevel(len).copy()
    }

    override fun getLevelForDistance(dist: Double): Int = maxLevels

    override fun getDistanceForLevel(level: Int): Double {
        require(level in 1..maxLevels) { "Level $level out of 1..$maxLevels" }
        var span = 1.0
        for (l in 1..level) {
            span /= maxSubCellsByLevel[l - 1].toDouble()
        }
        return span
    }

    override fun getWorldCell(): Cell = NRCell(IntArray(maxLevels + 1), 0)

    override fun readCell(term: String, scratch: Cell?): Cell {
        val raw = if (term.isEmpty()) ByteArray(0) else term.fromHexBytes()
        var isLeaf = false
        val len: Int
        if (raw.isNotEmpty() && raw.last() == 0.toByte()) {
            isLeaf = true
            len = raw.size - 1
        } else {
            len = raw.size
        }
        val level = levelByTermLen[len]
        require(level >= 0) { "Invalid NumberRangePrefixTree token length $len" }
        val vals = IntArray(maxLevels + 1)
        for (l in 1..level) {
            val byteEnd = termLenByLevel[l]
            val twoBytes = (byteEnd - termLenByLevel[l - 1]) > 1
            vals[l] = if (twoBytes) {
                val h = raw[byteEnd - 2].toInt() and 0xFF
                val lo = raw[byteEnd - 1].toInt() and 0xFF
                (h shl 7) + (lo - 1)
            } else {
                (raw[byteEnd - 1].toInt() and 0xFF) - 1
            }
        }
        val cell = (scratch as? NRCell) ?: NRCell(IntArray(maxLevels + 1), 0)
        cell.resetFrom(vals, level, isLeaf || level == maxLevels)
        return cell
    }

    internal inner class NRCell(
        val vals: IntArray,
        private var level: Int,
    ) : UnitNRShape, Cell {
        private var leafFlag: Boolean = level == maxLevels
        private var shapeRel: SpatialRelation? = null

        fun resetFrom(srcVals: IntArray, newLevel: Int, newLeaf: Boolean) {
            for (i in 1..newLevel) vals[i] = srcVals[i]
            level = newLevel
            leafFlag = newLeaf || newLevel == maxLevels
            shapeRel = null
        }

        override fun getLevel(): Int = level
        override fun getValAtLevel(level: Int): Int {
            require(level in 0..this.level)
            return if (level == 0) 0 else vals[level]
        }

        override fun getShapeAtLevel(level: Int): UnitNRShape {
            require(level in 0..this.level)
            val sub = NRCell(IntArray(maxLevels + 1), level)
            for (i in 1..level) sub.vals[i] = vals[i]
            return sub
        }

        override fun roundToLevel(targetLevel: Int): UnitNRShape =
            if (level <= targetLevel) this else getShapeAtLevel(targetLevel)

        override fun copy(): UnitNRShape = getShapeAtLevel(level)

        override fun getShapeRel(): SpatialRelation? = shapeRel
        override fun setShapeRel(rel: SpatialRelation?) {
            shapeRel = rel
        }

        override fun isLeaf(): Boolean = leafFlag
        override fun setLeaf() {
            leafFlag = true
        }

        private fun encodeBytes(includeLeaf: Boolean): ByteArray {
            val baseLen = termLenByLevel[level]
            val totalLen = if (includeLeaf && leafFlag) baseLen + 1 else baseLen
            val out = ByteArray(totalLen)
            for (l in 1..level) {
                val v = vals[l]
                val endIdx = termLenByLevel[l]
                val twoBytes = (endIdx - termLenByLevel[l - 1]) > 1
                if (twoBytes) {
                    out[endIdx - 2] = (v ushr 7).toByte()
                    out[endIdx - 1] = ((v and 0x7F) + 1).toByte()
                } else {
                    out[endIdx - 1] = (v + 1).toByte()
                }
            }
            if (includeLeaf && leafFlag) {
                out[totalLen - 1] = 0
            }
            return out
        }

        override fun getTokenStringNoLeaf(): String = encodeBytes(false).toUpperHex()
        override fun getTokenStringWithLeaf(): String = encodeBytes(true).toUpperHex()

        override fun isPrefixOf(c: Cell): Boolean = c.getTokenStringNoLeaf().startsWith(getTokenStringNoLeaf())
        override fun compareToNoLeaf(fromCell: Cell): Int =
            getTokenStringNoLeaf().compareTo(fromCell.getTokenStringNoLeaf())

        override fun getShape(): Shape = this

        override fun getNextLevelCells(shapeFilter: Shape?): CellIterator {
            val childLevel = level + 1
            val numChildren = getNumSubCells(this)
            var lo = 0
            var hi = numChildren - 1
            if (shapeFilter != null && !(shapeFilter is UnitNRShape && shapeFilter.getLevel() == 0)) {
                val (minU, maxU) = when (shapeFilter) {
                    is UnitNRShape -> shapeFilter to shapeFilter
                    is SpanUnitsNRShape -> shapeFilter.minUnit to shapeFilter.maxUnit
                    else -> null to null
                }
                if (minU != null && maxU != null) {
                    val cmpLo = comparePrefix(this, minU)
                    if (cmpLo == 0 && minU.getLevel() >= childLevel) {
                        lo = minU.getValAtLevel(childLevel)
                    } else if (cmpLo < 0) {
                        return SingletonCellIteratorOrEmpty.EMPTY
                    }
                    val cmpHi = comparePrefix(this, maxU)
                    if (cmpHi == 0 && maxU.getLevel() >= childLevel) {
                        hi = maxU.getValAtLevel(childLevel)
                    } else if (cmpHi > 0) {
                        return SingletonCellIteratorOrEmpty.EMPTY
                    }
                }
            }
            val list = ArrayList<Cell>((hi - lo + 1).coerceAtLeast(0))
            for (v in lo..hi) {
                val child = NRCell(IntArray(maxLevels + 1), childLevel)
                for (i in 1..level) child.vals[i] = vals[i]
                child.vals[childLevel] = v
                val rel = child.relate(shapeFilter ?: child)
                if (shapeFilter == null || rel.intersects()) {
                    if (shapeFilter != null) {
                        val isExactUnit = shapeFilter is UnitNRShape && child.getLevel() == shapeFilter.getLevel()
                        if (rel == SpatialRelation.WITHIN || isExactUnit) {
                            child.setShapeRel(SpatialRelation.WITHIN)
                            child.setLeaf()
                        } else {
                            child.setShapeRel(rel)
                        }
                    }
                    list.add(child)
                }
            }
            return FilterCellIterator(list.iterator(), null)
        }

        override fun relate(other: Shape): SpatialRelation {
            if (other is SpanUnitsNRShape) return other.relate(this).inverse()
            if (other !is UnitNRShape) return SpatialRelation.DISJOINT
            val cmp = comparePrefix(this, other)
            return when {
                cmp != 0 -> SpatialRelation.DISJOINT
                level == other.getLevel() -> SpatialRelation.CONTAINS
                level < other.getLevel() -> SpatialRelation.CONTAINS
                else -> SpatialRelation.WITHIN
            }
        }

        override fun compareTo(other: UnitNRShape): Int {
            val cmp = comparePrefix(this, other)
            return if (cmp != 0) cmp else level.compareTo(other.getLevel())
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is UnitNRShape) return false
            if (level != other.getLevel()) return false
            for (i in 1..level) {
                if (vals[i] != other.getValAtLevel(i)) return false
            }
            return true
        }

        override fun hashCode(): Int {
            var h = level
            for (i in 1..level) h = 31 * h + vals[i]
            return h
        }

        override fun toString(): String = toString(this)
    }

    /** Continuous closed span `[minUnit TO maxUnit]`, matching Lucene's `SpanUnitsNRShape`. */
    public inner class SpanUnitsNRShape(
        public val minUnit: UnitNRShape,
        public val maxUnit: UnitNRShape,
    ) : NRShape {
        override fun roundToLevel(targetLevel: Int): NRShape =
            toRangeShape(minUnit.roundToLevel(targetLevel), maxUnit.roundToLevel(targetLevel))

        override fun relate(other: Shape): SpatialRelation = when (other) {
            is UnitNRShape -> relateUnit(other)
            is SpanUnitsNRShape -> relateSpan(other)
            else -> SpatialRelation.DISJOINT
        }

        private fun relateUnit(u: UnitNRShape): SpatialRelation {
            val cmpMin = comparePrefix(u, minUnit)
            val cmpMax = comparePrefix(u, maxUnit)
            if (cmpMin < 0 || cmpMax > 0) return SpatialRelation.DISJOINT
            val minCovers = cmpMin > 0 || (cmpMin == 0 && u.getLevel() >= minUnit.getLevel())
            val maxCovers = cmpMax < 0 || (cmpMax == 0 && u.getLevel() >= maxUnit.getLevel())
            return if (minCovers && maxCovers) SpatialRelation.CONTAINS else SpatialRelation.INTERSECTS
        }

        private fun relateSpan(other: SpanUnitsNRShape): SpatialRelation {
            val maxOfMins = if (comparePrefix(minUnit, other.minUnit) >= 0) minUnit else other.minUnit
            val minOfMaxs = if (comparePrefix(maxUnit, other.maxUnit) <= 0) maxUnit else other.maxUnit
            if (comparePrefix(maxOfMins, minOfMaxs) > 0) return SpatialRelation.DISJOINT
            val containsOther = compareUnitLo(minUnit, other.minUnit) <= 0 &&
                compareUnitHi(maxUnit, other.maxUnit) >= 0
            if (containsOther) return SpatialRelation.CONTAINS
            val withinOther = compareUnitLo(other.minUnit, minUnit) <= 0 &&
                compareUnitHi(other.maxUnit, maxUnit) >= 0
            if (withinOther) return SpatialRelation.WITHIN
            return SpatialRelation.INTERSECTS
        }

        private fun compareUnitLo(a: UnitNRShape, b: UnitNRShape): Int {
            val p = comparePrefix(a, b)
            return if (p != 0) p else a.getLevel().compareTo(b.getLevel())
        }

        private fun compareUnitHi(a: UnitNRShape, b: UnitNRShape): Int {
            val p = comparePrefix(a, b)
            return if (p != 0) p else b.getLevel().compareTo(a.getLevel())
        }

        override fun equals(other: Any?): Boolean =
            this === other || (other is SpanUnitsNRShape && minUnit == other.minUnit && maxUnit == other.maxUnit)

        override fun hashCode(): Int = 31 * minUnit.hashCode() + maxUnit.hashCode()

        override fun toString(): String = "[${toString(minUnit)} TO ${toString(maxUnit)}]"
    }

    public companion object {
        internal val DUMMY_CTX: SpatialContext = SpatialContextFactory().apply {
            geo = false
            worldBounds = RectangleImpl(
                Double.NEGATIVE_INFINITY,
                Double.POSITIVE_INFINITY,
                0.0,
                0.0,
                null,
            )
        }.newSpatialContext()

        /** Compares common prefixes of [a] and [b]; returns `0` if one is a prefix of the other. */
        public fun comparePrefix(a: UnitNRShape, b: UnitNRShape): Int {
            val minLen = minOf(a.getLevel(), b.getLevel())
            for (l in 1..minLen) {
                val c = a.getValAtLevel(l).compareTo(b.getValAtLevel(l))
                if (c != 0) return c
            }
            return 0
        }
    }
}

private object SingletonCellIteratorOrEmpty {
    val EMPTY: CellIterator = object : CellIterator() {
        override fun hasNext(): Boolean = false
    }
}
