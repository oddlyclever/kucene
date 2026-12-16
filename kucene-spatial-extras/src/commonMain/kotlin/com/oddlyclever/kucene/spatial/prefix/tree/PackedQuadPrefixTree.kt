package com.oddlyclever.kucene.spatial.prefix.tree

import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Rectangle
import com.oddlyclever.kucene.spatial.shape.RectangleImpl
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import com.oddlyclever.kucene.spatial.shape.SpatialRelation

/**
 * Compact 64-bit quad-tree [SpatialPrefixTree] packing up to 29 Z-order levels, depth (5 bits),
 * and leaf marker (1 bit) into a single `Long`, matching Apache Lucene's
 * `org.apache.lucene.spatial.prefix.tree.PackedQuadPrefixTree`.
 *
 * Inverted-index terms are emitted as 16-character order-preserving uppercase hexadecimal strings
 * (`"0000000000000000"`..`"FFFFFFFFFFFFFFFF"`) so unsigned 64-bit comparisons map identically onto
 * UTF-8 lexicographical order across all KMP backends.
 */
public class PackedQuadPrefixTree(
    ctx: SpatialContext,
    maxLevels: Int = MAX_LEVELS_POSSIBLE,
) : QuadPrefixTree(ctx, maxLevels) {
    /** Whether full sibling sets at the target detail level are pruned into their parent cell. */
    public var leafyPrune: Boolean = true

    init {
        require(maxLevels <= MAX_LEVELS_POSSIBLE) {
            "maxLevels of $maxLevels exceeds limit of $MAX_LEVELS_POSSIBLE"
        }
    }

    override fun getWorldCell(): Cell = PackedQuadCell(0L)

    override fun readCell(term: String, scratch: Cell?): Cell {
        val raw = if (term.isEmpty()) 0L else bytesToLong(term.fromHexBytes())
        val cell = (scratch as? PackedQuadCell) ?: PackedQuadCell(0L)
        cell.resetTerm(raw)
        return cell
    }

    override fun getCell(p: Point, level: Int): Cell {
        var currentXmid = xmid
        var currentYmid = ymid
        val xp = p.getX()
        val yp = p.getY()
        var term = 0L
        val limit = minOf(level, maxLevels)
        for (lvl in 0 until limit) {
            val quad = battenberg(currentXmid, currentYmid, xp, yp)
            val halfWidth = levelW[lvl + 1]
            val halfHeight = levelH[lvl + 1]
            when (quad) {
                0 -> {
                    currentXmid -= halfWidth
                    currentYmid += halfHeight
                }
                1 -> {
                    currentXmid += halfWidth
                    currentYmid += halfHeight
                }
                2 -> {
                    currentXmid -= halfWidth
                    currentYmid -= halfHeight
                }
                3 -> {
                    currentXmid += halfWidth
                    currentYmid -= halfHeight
                }
            }
            term = term or (quad.toLong() shl (64 - ((lvl + 1) shl 1)))
            term = ((term ushr 1) + 1L) shl 1
        }
        return PackedQuadCell(term, SpatialRelation.CONTAINS)
    }

    override fun getTreeCellIterator(shape: Shape?, detailLevel: Int): CellIterator {
        require(detailLevel <= maxLevels) { "detailLevel > maxLevels" }
        return PrefixTreeIterator(shape, detailLevel.toShort())
    }

    internal inner class PackedQuadCell(
        rawTerm: Long,
        shapeRel: SpatialRelation? = null,
    ) : CellCanPrune {
        var term: Long = rawTerm
            private set
        private var leafFlag: Boolean = false
        private var rel: SpatialRelation? = shapeRel
        private var cachedRect: Rectangle? = null

        init {
            readLeafAdjust()
        }

        fun resetTerm(newTerm: Long) {
            term = newTerm
            rel = null
            cachedRect = null
            readLeafAdjust()
        }

        private fun readLeafAdjust() {
            leafFlag = (term and 0x1L) == 0x1L
            if (getLevel() == maxLevels) {
                leafFlag = true
            }
        }

        override fun getShapeRel(): SpatialRelation? = rel
        override fun setShapeRel(rel: SpatialRelation?) {
            this.rel = rel
        }

        override fun isLeaf(): Boolean = leafFlag
        override fun setLeaf() {
            leafFlag = true
        }

        override fun getLevel(): Int = ((term ushr 1) and 0x1FL).toInt()

        override fun getTokenStringNoLeaf(): String =
            longToBytes(term and 1L.inv()).toUpperHex()

        override fun getTokenStringWithLeaf(): String {
            val encoded = if (leafFlag) term or 0x1L else (term and 1L.inv())
            return longToBytes(encoded).toUpperHex()
        }

        override fun isPrefixOf(c: Cell): Boolean {
            val other = c as PackedQuadCell
            if (term == 0L) return true
            val shift = 64 - (getLevel() shl 1)
            return (term ushr shift) == (other.term ushr shift)
        }

        override fun compareToNoLeaf(fromCell: Cell): Int {
            val other = fromCell as PackedQuadCell
            val a = (term and 1L.inv()).toULong()
            val b = (other.term and 1L.inv()).toULong()
            return a.compareTo(b)
        }

        fun isEnd(level: Int, shift: Int): Boolean =
            term != 0L && ((((0x1L shl (level shl 1)) - 1L) - (term ushr shift)) == 0L)

        fun getShiftForLevel(level: Int): Int =
            if (level == 0) 64 else 64 - (level shl 1)

        fun nextCell(descend: Boolean): PackedQuadCell? {
            val level = getLevel()
            val shift = getShiftForLevel(level)
            if ((!descend && isEnd(level, shift)) || isEnd(maxLevels, getShiftForLevel(maxLevels))) {
                return null
            }
            val newTerm: Long
            if ((descend && !leafFlag && level != maxLevels) || level == 0) {
                newTerm = ((term ushr 1) + 1L) shl 1
            } else {
                var incremented = term + (0x1L shl shift)
                if (((term ushr shift) and 0x3L) == 0x3L) {
                    val tz = (incremented ushr shift).countTrailingZeroBits() ushr 1
                    incremented = ((incremented ushr 1) - tz.toLong()) shl 1
                }
                newTerm = incremented
            }
            return PackedQuadCell(newTerm)
        }

        fun concat(quad: Long): Long =
            term or (quad shl (((maxLevels - getLevel()) shl 1) + 6))

        override fun getSubCellsSize(): Int = 4

        override fun getParentCell(): Cell? {
            val lvl = getLevel()
            if (lvl <= 0) return null
            if (lvl == 1) return PackedQuadCell(0L)
            val parentLvl = lvl - 1
            val shift = 64 - (parentLvl shl 1)
            val mask = (-1L) shl shift
            val parentTerm = (term and mask) or (parentLvl.toLong() shl 1)
            return PackedQuadCell(parentTerm)
        }

        override fun getNextLevelCells(shapeFilter: Shape?): CellIterator {
            val base = PackedQuadCell(term and 1L.inv())
            val first = base.nextCell(true)!!
            val second = first.nextCell(false)!!
            val third = second.nextCell(false)!!
            val fourth = third.nextCell(false)!!
            return FilterCellIterator(listOf(first, second, third, fourth).iterator(), shapeFilter)
        }

        override fun getShape(): Shape {
            var r = cachedRect
            if (r == null) {
                var minX = xmin
                var minY = ymin
                val level = getLevel()
                for (l in 0 until level) {
                    val b = ((term ushr (64 - ((l + 1) shl 1))) and 0x3L).toInt()
                    when (b) {
                        0 -> minY += levelH[l]
                        1 -> {
                            minX += levelW[l]
                            minY += levelH[l]
                        }
                        2 -> Unit
                        3 -> minX += levelW[l]
                    }
                }
                val w = if (level > 0) levelW[level - 1] else gridW
                val h = if (level > 0) levelH[level - 1] else gridH
                r = RectangleImpl(minX, minX + w, minY, minY + h, ctx)
                cachedRect = r
            }
            return r
        }

        override fun equals(other: Any?): Boolean =
            this === other || (other is PackedQuadCell && term == other.term)

        override fun hashCode(): Int = term.hashCode()
        override fun toString(): String = getTokenStringWithLeaf()
    }

    private inner class PrefixTreeIterator(
        private val shape: Shape?,
        private val detailLevel: Short,
    ) : CellIterator() {
        private var currentCell: PackedQuadCell? = (getWorldCell() as PackedQuadCell).nextCell(true)
        private var level: Short = 0

        override fun hasNext(): Boolean {
            if (nextCell != null) return true
            while (currentCell != null) {
                val cell = currentCell!!
                val rel = if (shape == null) SpatialRelation.INTERSECTS else cell.getShape().relate(shape)
                if (rel == SpatialRelation.DISJOINT) {
                    currentCell = cell.nextCell(false)
                } else {
                    cell.setShapeRel(rel)
                    nextCell = cell
                    if (rel == SpatialRelation.WITHIN) {
                        cell.setLeaf()
                        currentCell = cell.nextCell(false)
                    } else {
                        level = cell.getLevel().toShort()
                        if (level == detailLevel || pruned(cell, rel)) {
                            cell.setLeaf()
                            if (shape is Point) {
                                cell.setShapeRel(SpatialRelation.WITHIN)
                                currentCell = null
                            } else {
                                currentCell = cell.nextCell(false)
                            }
                            break
                        }
                        currentCell = cell.nextCell(true)
                    }
                    break
                }
            }
            return nextCell != null
        }

        private fun pruned(cell: PackedQuadCell, rel: SpatialRelation): Boolean {
            if (rel == SpatialRelation.INTERSECTS && leafyPrune && level.toInt() == detailLevel.toInt() - 1) {
                var leaves = 0
                val pruneIter = cell.getNextLevelCells(shape)
                while (pruneIter.hasNext()) {
                    pruneIter.next()
                    leaves++
                }
                return leaves == 4
            }
            return false
        }

        override fun remove() {
            // no-op, matching Lucene's PackedQuadPrefixTree.PrefixTreeIterator
        }
    }

    /** Factory building [PackedQuadPrefixTree] instances from configuration maps. */
    public class Factory : QuadPrefixTree.Factory() {
        override fun newSPT(): SpatialPrefixTree =
            PackedQuadPrefixTree(ctx, maxLevels ?: MAX_LEVELS_POSSIBLE)
    }

    public companion object {
        /** Maximum packed tree depth (`29` 2-bit levels + 5 depth bits + 1 leaf bit = 64 bits). */
        public const val MAX_LEVELS_POSSIBLE: Int = 29

        private fun longToBytes(v: Long): ByteArray = ByteArray(8) { idx ->
            ((v ushr ((7 - idx) * 8)) and 0xFFL).toByte()
        }

        private fun bytesToLong(b: ByteArray): Long {
            var v = 0L
            for (i in 0 until minOf(8, b.size)) {
                v = (v shl 8) or (b[i].toLong() and 0xFFL)
            }
            return v
        }
    }
}
