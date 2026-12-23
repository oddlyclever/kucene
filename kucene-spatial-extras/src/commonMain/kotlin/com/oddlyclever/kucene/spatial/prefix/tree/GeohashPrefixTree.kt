package com.oddlyclever.kucene.spatial.prefix.tree

import com.oddlyclever.kucene.spatial.shape.GeohashUtils
import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import kotlin.math.max
import kotlin.math.min

/**
 * Geohash-backed [SpatialPrefixTree] dividing longitude/latitude space into base-32 grid cells,
 * matching Apache Lucene's `org.apache.lucene.spatial.prefix.tree.GeohashPrefixTree`.
 */
public open class GeohashPrefixTree(
    ctx: SpatialContext,
    maxLevels: Int = MAX_LEVELS_POSSIBLE,
) : LegacyPrefixTree(ctx, maxLevels) {
    init {
        val bounds = ctx.getWorldBounds()
        require(bounds.getMinX() == -180.0 && bounds.getMaxX() == 180.0) {
            "Geohash only supports [-180, 180] longitude world bounds. Got $bounds"
        }
        require(maxLevels in 1..MAX_LEVELS_POSSIBLE) {
            "maxLevels must be [1-$MAX_LEVELS_POSSIBLE] but got $maxLevels"
        }
    }

    override fun getWorldCell(): Cell = GhCell("")

    override fun getLevelForDistance(dist: Double): Int {
        if (dist == 0.0) return maxLevels
        val level = GeohashUtils.lookupHashLenForWidthHeight(dist, dist)
        return max(min(level, maxLevels), 1)
    }

    override fun getCell(p: Point, level: Int): Cell =
        GhCell(GeohashUtils.encodeLatLon(p.getY(), p.getX(), level.coerceIn(1, maxLevels)))

    private inner class GhCell(rawToken: String) : LegacyCell(rawToken) {
        override fun getGrid(): GeohashPrefixTree = this@GeohashPrefixTree

        override fun getSubCells(): Collection<Cell> {
            val hashes = GeohashUtils.getSubGeohashes(token)
            return List(hashes.size) { idx -> GhCell(hashes[idx]) }
        }

        override fun getSubCellsSize(): Int = 32

        override fun getSubCell(p: Point): LegacyCell =
            this@GeohashPrefixTree.getCell(p, getLevel() + 1) as LegacyCell

        override fun getShape(): Shape {
            var s = cachedShape
            if (s == null) {
                s = if (token.isEmpty()) {
                    ctx.getWorldBounds()
                } else {
                    GeohashUtils.decodeBoundary(token, ctx)
                }
                cachedShape = s
            }
            return s
        }
    }

    /** Factory building [GeohashPrefixTree] instances from configuration maps. */
    public class Factory : SpatialPrefixTreeFactory() {
        override fun getLevelForDistance(degrees: Double): Int =
            GeohashPrefixTree(ctx, MAX_LEVELS_POSSIBLE).getLevelForDistance(degrees)

        override fun newSPT(): SpatialPrefixTree =
            GeohashPrefixTree(ctx, maxLevels ?: MAX_LEVELS_POSSIBLE)
    }

    public companion object {
        /** Maximum supported geohash character length (`24`). */
        public const val MAX_LEVELS_POSSIBLE: Int = GeohashUtils.MAX_PRECISION

        /** Returns [MAX_LEVELS_POSSIBLE]. */
        public fun getMaxLevelsPossible(): Int = MAX_LEVELS_POSSIBLE
    }
}
