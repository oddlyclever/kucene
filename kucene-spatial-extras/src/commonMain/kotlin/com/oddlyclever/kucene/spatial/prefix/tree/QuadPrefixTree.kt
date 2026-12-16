package com.oddlyclever.kucene.spatial.prefix.tree

import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Rectangle
import com.oddlyclever.kucene.spatial.shape.RectangleImpl
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import com.oddlyclever.kucene.spatial.shape.SpatialRelation

/**
 * Quad-tree [SpatialPrefixTree] dividing the domain into `'A'`..`'D'` Z-order quadrants per level,
 * matching Apache Lucene's `org.apache.lucene.spatial.prefix.tree.QuadPrefixTree`.
 */
public open class QuadPrefixTree(
    ctx: SpatialContext,
    bounds: Rectangle = ctx.getWorldBounds(),
    maxLevels: Int = DEFAULT_MAX_LEVELS,
) : LegacyPrefixTree(ctx, maxLevels) {
    public constructor(ctx: SpatialContext, maxLevels: Int) : this(ctx, ctx.getWorldBounds(), maxLevels)

    protected val xmin: Double = bounds.getMinX()
    protected val xmax: Double = bounds.getMaxX()
    protected val ymin: Double = bounds.getMinY()
    protected val ymax: Double = bounds.getMaxY()
    protected val xmid: Double
    protected val ymid: Double
    protected val gridW: Double = xmax - xmin
    protected val gridH: Double = ymax - ymin

    internal val levelW: DoubleArray = DoubleArray(maxLevels + 1)
    internal val levelH: DoubleArray = DoubleArray(maxLevels + 1)

    init {
        require(maxLevels <= MAX_LEVELS_POSSIBLE) {
            "maxLevels ($maxLevels) exceeds MAX_LEVELS_POSSIBLE ($MAX_LEVELS_POSSIBLE)"
        }
        xmid = xmin + gridW / 2.0
        ymid = ymin + gridH / 2.0
        levelW[0] = gridW / 2.0
        levelH[0] = gridH / 2.0
        for (i in 1 until levelW.lengthCompat) {
            levelW[i] = levelW[i - 1] / 2.0
            levelH[i] = levelH[i - 1] / 2.0
        }
    }

    private val DoubleArray.lengthCompat: Int get() = size

    override fun getWorldCell(): Cell = QuadCell("")

    override fun getLevelForDistance(dist: Double): Int {
        if (dist == 0.0) return maxLevels
        for (i in 0 until maxLevels - 1) {
            if (dist > levelW[i] && dist > levelH[i]) {
                return i + 1
            }
        }
        return maxLevels
    }

    override fun getCell(p: Point, level: Int): Cell {
        var currentXmid = xmid
        var currentYmid = ymid
        val xp = p.getX()
        val yp = p.getY()
        val levelLimit = minOf(level, maxLevels)
        val sb = StringBuilder(levelLimit)
        for (lvl in 0 until levelLimit) {
            val c = battenberg(currentXmid, currentYmid, xp, yp)
            val halfWidth = levelW[lvl + 1]
            val halfHeight = levelH[lvl + 1]
            when (c) {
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
            sb.append(('A'.code + c).toChar())
        }
        return QuadCell(sb.toString(), SpatialRelation.CONTAINS)
    }

    /** Returns Z-order quadrant index `0..3` (`A..D`) for point `(xp, yp)` relative to `(xmid, ymid)`. */
    protected fun battenberg(xmid: Double, ymid: Double, xp: Double, yp: Double): Int =
        if (ymid <= yp) {
            if (xmid >= xp) 0 else 1
        } else {
            if (xmid >= xp) 2 else 3
        }

    protected open inner class QuadCell(
        rawToken: String,
        shapeRel: SpatialRelation? = null,
    ) : LegacyCell(rawToken) {
        init {
            this.cachedShapeRel = shapeRel
        }

        override fun getGrid(): QuadPrefixTree = this@QuadPrefixTree

        override fun getSubCells(): Collection<Cell> = listOf(
            QuadCell(token + 'A'),
            QuadCell(token + 'B'),
            QuadCell(token + 'C'),
            QuadCell(token + 'D'),
        )

        override fun getSubCellsSize(): Int = 4

        override fun getSubCell(p: Point): QuadCell =
            this@QuadPrefixTree.getCell(p, getLevel() + 1) as QuadCell

        override fun getShape(): Shape {
            var s = cachedShape
            if (s == null) {
                s = makeShape()
                cachedShape = s
            }
            return s
        }

        protected fun makeShape(): Rectangle {
            var minX = xmin
            var minY = ymin
            for (i in token.indices) {
                when (token[i]) {
                    'A' -> minY += levelH[i]
                    'B' -> {
                        minX += levelW[i]
                        minY += levelH[i]
                    }
                    'C' -> Unit
                    'D' -> minX += levelW[i]
                    else -> throw IllegalStateException("Unexpected quad char: '${token[i]}' in $token")
                }
            }
            val width = if (token.isEmpty()) gridW else levelW[token.length - 1]
            val height = if (token.isEmpty()) gridH else levelH[token.length - 1]
            return RectangleImpl(minX, minX + width, minY, minY + height, ctx)
        }
    }

    /** Factory building [QuadPrefixTree] instances from configuration maps. */
    public open class Factory : SpatialPrefixTreeFactory() {
        override fun getLevelForDistance(degrees: Double): Int =
            newSPT().getLevelForDistance(degrees)

        override fun newSPT(): SpatialPrefixTree =
            QuadPrefixTree(ctx, maxLevels ?: MAX_LEVELS_POSSIBLE)
    }

    public companion object {
        /** Maximum supported depth for standard [QuadPrefixTree]. */
        public const val MAX_LEVELS_POSSIBLE: Int = 50

        /** Default level depth matching Lucene (`12`). */
        public const val DEFAULT_MAX_LEVELS: Int = 12
    }
}
