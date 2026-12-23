package com.oddlyclever.kucene.spatial.prefix

import com.oddlyclever.kucene.spatial.prefix.tree.Cell
import com.oddlyclever.kucene.spatial.prefix.tree.NumberRangePrefixTree
import com.oddlyclever.kucene.spatial.shape.Rectangle
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialRelation
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.IndexReaderContext
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Computes hierarchical cell facet counts across a [PrefixTreeStrategy]'s inverted index, matching
 * Apache Lucene's `org.apache.lucene.spatial.prefix.PrefixTreeFacetCounter`.
 */
public object PrefixTreeFacetCounter {
    /** Callback receiving cell facet counts per leaf segment. */
    public abstract class FacetVisitor {
        /** Invoked at the start of each segment that contains indexed spatial terms. */
        public open fun startOfSegment() {}

        /** Invoked for each leaf cell or cell at target `facetLevel` with positive [count]. */
        public abstract fun visit(cell: Cell, count: Int)
    }

    /** Computes facets across all leaves of [context] filtered by [topAcceptDocs] and [queryShape]. */
    public fun compute(
        strategy: PrefixTreeStrategy,
        context: IndexReaderContext,
        topAcceptDocs: Bits?,
        queryShape: Shape?,
        facetLevel: Int,
        facetVisitor: FacetVisitor,
    ) {
        for (leafCtx in context.leaves()) {
            val leafAcceptDocs: Bits? = if (topAcceptDocs == null) {
                leafCtx.reader.liveDocs
            } else {
                val base = leafCtx.docBase
                val len = leafCtx.reader.maxDoc
                object : Bits {
                    override val length: Int = len
                    override fun get(index: Int): Boolean = topAcceptDocs.get(base + index)
                }
            }
            compute(strategy, leafCtx, leafAcceptDocs, queryShape, facetLevel, facetVisitor)
        }
    }

    /** Computes facets for a single leaf segment [context]. */
    public fun compute(
        strategy: PrefixTreeStrategy,
        context: LeafReaderContext,
        acceptDocs: Bits?,
        queryShape: Shape?,
        facetLevel: Int,
        facetVisitor: FacetVisitor,
    ) {
        val grid = strategy.grid
        val effectiveShape = queryShape ?: if (grid is NumberRangePrefixTree) {
            grid.getWorldCell().getShape()
        } else {
            strategy.getSpatialContext().getWorldBounds()
        }
        val te = context.reader.terms(strategy.getFieldName())?.iterator() ?: return
        var thisTerm = te.next() ?: return
        var indexedCell: Cell = grid.readCell(thisTerm, null)
        facetVisitor.startOfSegment()

        fun countDocs(): Int {
            val postings: PostingsEnum = te.postings(0)
            var count = 0
            while (true) {
                val doc = postings.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                if (acceptDocs != null && !acceptDocs.get(doc)) continue
                count++
            }
            return count
        }

        if (grid is NumberRangePrefixTree) {
            val worldLeaf = grid.getWorldCell().apply { setLeaf() }
            if (te.seekCeil(worldLeaf.getTokenStringWithLeaf()) == SeekStatus.FOUND) {
                val cnt = countDocs()
                if (cnt > 0) facetVisitor.visit(worldLeaf, cnt)
            }
        }

        fun visitCellTree(cell: Cell) {
            val status = te.seekCeil(cell.getTokenStringNoLeaf())
            if (status == SeekStatus.END) return
            thisTerm = te.term()
            indexedCell = grid.readCell(thisTerm, indexedCell)
            if (status == SeekStatus.NOT_FOUND &&
                (!indexedCell.isLeaf() || indexedCell.compareToNoLeaf(cell) != 0)
            ) {
                return
            }

            if (indexedCell.compareToNoLeaf(cell) != 0) return

            if (indexedCell.isLeaf()) {
                val cnt = countDocs()
                if (cnt > 0) facetVisitor.visit(indexedCell, cnt)
                val n = te.next() ?: return
                thisTerm = n
                indexedCell = grid.readCell(n, indexedCell)
                return
            }

            if (cell.getLevel() == facetLevel) {
                val cnt = countDocs()
                if (cnt > 0) facetVisitor.visit(cell, cnt)
                // Check adjacent leaf on same cell
                val n = te.next() ?: return
                thisTerm = n
                indexedCell = grid.readCell(n, indexedCell)
                if (indexedCell.isLeaf() && indexedCell.compareToNoLeaf(cell) == 0) {
                    val leafCnt = countDocs()
                    if (leafCnt > 0) facetVisitor.visit(indexedCell, leafCnt)
                }
                return
            }

            val next = te.next() ?: return
            thisTerm = next
            indexedCell = grid.readCell(next, indexedCell)
            if (indexedCell.isLeaf() && indexedCell.compareToNoLeaf(cell) == 0) {
                val leafCnt = countDocs()
                if (leafCnt > 0) facetVisitor.visit(indexedCell, leafCnt)
                val n2 = te.next() ?: return
                thisTerm = n2
                indexedCell = grid.readCell(n2, indexedCell)
            }

            val subCells = cell.getNextLevelCells(effectiveShape)
            while (subCells.hasNext()) {
                visitCellTree(subCells.next())
            }
        }

        val topCells = grid.getWorldCell().getNextLevelCells(effectiveShape)
        while (topCells.hasNext()) {
            visitCellTree(topCells.next())
        }
    }
}

/**
 * Computes 2D spatial grid facet heatmaps over a [PrefixTreeStrategy], matching Apache Lucene's
 * `org.apache.lucene.spatial.prefix.HeatmapFacetCounter`.
 */
public object HeatmapFacetCounter {
    /** Maximum column or row dimension bounded cleanly under 32-bit int arrays. */
    public const val MAX_ROWS_OR_COLUMNS: Int = 46_340

    /** Grid result holding per-cell document counts ordered column-major (`counts[x * rows + y]`). */
    public class Heatmap(
        public val columns: Int,
        public val rows: Int,
        public val region: Rectangle,
    ) {
        /** Row-by-column counts array of size `columns * rows`. */
        public val counts: IntArray = IntArray(columns * rows)

        /** Returns the aggregated count at column [x] (west-to-east) and row [y] (south-to-north). */
        public fun getCount(x: Int, y: Int): Int = counts[x * rows + y]

        override fun toString(): String = "Heatmap{${columns}x${rows} $region}"
    }

    /** Computes a 2D [Heatmap] at [facetLevel] covering [inputShape] (or world bounds if `null`). */
    public fun calcFacets(
        strategy: PrefixTreeStrategy,
        context: IndexReaderContext,
        topAcceptDocs: Bits?,
        inputShape: Shape?,
        facetLevel: Int,
        maxCells: Int,
    ): Heatmap {
        require(maxCells <= MAX_ROWS_OR_COLUMNS * MAX_ROWS_OR_COLUMNS) {
            "maxCells ($maxCells) too large"
        }
        val grid = strategy.grid
        val ctx = grid.getSpatialContext()
        val effectiveInput = inputShape ?: ctx.getWorldBounds()
        val inputRect = effectiveInput.getBoundingBox()

        val cornerPt = ctx.getShapeFactory().pointXY(inputRect.getMinX(), inputRect.getMinY())
        val iter = grid.getTreeCellIterator(cornerPt, facetLevel)
        var cornerCell: Cell? = null
        while (iter.hasNext()) {
            cornerCell = iter.next()
        }
        val cornerRect = cornerCell!!.getShape() as Rectangle
        var heatMinX = cornerRect.getMinX()
        val cellWidth = cornerRect.getWidth()
        val worldRect = ctx.getWorldBounds()
        val columns = calcRowsOrCols(cellWidth, heatMinX, inputRect.getWidth(), inputRect.getMinX(), worldRect.getWidth())
        val heatMinY = cornerRect.getMinY()
        val cellHeight = cornerRect.getHeight()
        val rows = calcRowsOrCols(cellHeight, heatMinY, inputRect.getHeight(), inputRect.getMinY(), worldRect.getHeight())

        require(columns in 1..MAX_ROWS_OR_COLUMNS && rows in 1..MAX_ROWS_OR_COLUMNS && columns * rows <= maxCells) {
            "Too many cells (${columns}x${rows}) for level $facetLevel shape $inputRect"
        }

        val halfCellWidth = cellWidth / 2.0
        if (columns * cellWidth + halfCellWidth > worldRect.getWidth()) {
            heatMinX = worldRect.getMinX()
        }
        var heatMaxX = heatMinX + columns * cellWidth
        if (kotlin.math.abs(heatMaxX - worldRect.getMaxX()) < halfCellWidth) {
            heatMaxX = worldRect.getMaxX()
        } else if (heatMaxX > worldRect.getMaxX()) {
            heatMaxX = heatMaxX - worldRect.getMaxX() + worldRect.getMinX()
        }
        val halfCellHeight = cellHeight / 2.0
        var heatMaxY = heatMinY + rows * cellHeight
        if (kotlin.math.abs(heatMaxY - worldRect.getMaxY()) < halfCellHeight) {
            heatMaxY = worldRect.getMaxY()
        }

        val heatmap = Heatmap(columns, rows, ctx.getShapeFactory().rect(heatMinX, heatMaxX, heatMinY, heatMaxY))
        var allCellsAncestorCount = 0
        val ancestors = HashMap<Rectangle, Int>()

        PrefixTreeFacetCounter.compute(
            strategy = strategy,
            context = context,
            topAcceptDocs = topAcceptDocs,
            queryShape = effectiveInput,
            facetLevel = facetLevel,
            facetVisitor = object : PrefixTreeFacetCounter.FacetVisitor() {
                override fun visit(cell: Cell, count: Int) {
                    val rect = cell.getShape() as Rectangle
                    if (cell.getLevel() == facetLevel) {
                        val hMinX = heatmap.region.getMinX()
                        val col = if (rect.getMinX() >= hMinX) {
                            ((rect.getMinX() - hMinX) / cellWidth).roundToInt()
                        } else {
                            ((rect.getMinX() + 360.0 - hMinX) / cellWidth).roundToInt()
                        }
                        val row = ((rect.getMinY() - heatMinY) / cellHeight).roundToInt()
                        if (col in 0 until heatmap.columns && row in 0 until heatmap.rows) {
                            heatmap.counts[col * heatmap.rows + row] += count
                        }
                    } else if (rect.relate(heatmap.region) == SpatialRelation.CONTAINS) {
                        allCellsAncestorCount += count
                    } else {
                        ancestors[rect] = (ancestors[rect] ?: 0) + count
                    }
                }
            },
        )

        if (allCellsAncestorCount > 0) {
            for (i in heatmap.counts.indices) {
                heatmap.counts[i] += allCellsAncestorCount
            }
        }

        val pair = IntArray(2)
        for ((rect, cnt) in ancestors) {
            intersectInterval(heatMinY, heatMaxY, cellHeight, rows, rect.getMinY(), rect.getMaxY(), pair)
            val startRow = pair[0]
            val endRow = pair[1]
            if (!heatmap.region.getCrossesDateLine()) {
                intersectInterval(heatMinX, heatMaxX, cellWidth, columns, rect.getMinX(), rect.getMaxX(), pair)
                incrementRange(heatmap, pair[0], pair[1], startRow, endRow, cnt)
            } else {
                val leftCols = ((180.0 - heatMinX) / cellWidth).roundToInt()
                val rightCols = heatmap.columns - leftCols
                if (rect.getMaxX() > heatMinX) {
                    intersectInterval(heatMinX, 180.0, cellWidth, leftCols, rect.getMinX(), rect.getMaxX(), pair)
                    incrementRange(heatmap, pair[0], pair[1], startRow, endRow, cnt)
                }
                if (rect.getMinX() < heatMaxX) {
                    intersectInterval(-180.0, heatMaxX, cellWidth, rightCols, rect.getMinX(), rect.getMaxX(), pair)
                    incrementRange(heatmap, pair[0] + leftCols, pair[1] + leftCols, startRow, endRow, cnt)
                }
            }
        }

        return heatmap
    }

    private fun calcRowsOrCols(
        cellSpan: Double,
        heatMin: Double,
        inputSpan: Double,
        inputMin: Double,
        worldSpan: Double,
    ): Int {
        if (inputSpan >= worldSpan) {
            return (worldSpan / cellSpan).roundToInt().coerceAtLeast(1)
        }
        val offset = if (inputMin >= heatMin) inputMin - heatMin else inputMin + 360.0 - heatMin
        val total = offset + inputSpan
        return max(1, ceil(total / cellSpan).toInt())
    }

    private fun intersectInterval(
        heatMin: Double,
        heatMax: Double,
        cellSize: Double,
        numCells: Int,
        minVal: Double,
        maxVal: Double,
        outPair: IntArray,
    ) {
        if (heatMax <= minVal || heatMin >= maxVal) {
            outPair[0] = 0
            outPair[1] = -1
            return
        }
        val start = if (minVal <= heatMin) 0 else ((minVal - heatMin) / cellSize).toInt().coerceIn(0, numCells - 1)
        val end = if (maxVal >= heatMax) numCells - 1 else (ceil((maxVal - heatMin) / cellSize).toInt() - 1).coerceIn(0, numCells - 1)
        outPair[0] = start
        outPair[1] = end
    }

    private fun incrementRange(
        heatmap: Heatmap,
        startCol: Int,
        endCol: Int,
        startRow: Int,
        endRow: Int,
        count: Int,
    ) {
        if (startCol > endCol || startRow > endRow) return
        for (c in startCol..endCol) {
            val base = c * heatmap.rows
            for (r in startRow..endRow) {
                heatmap.counts[base + r] += count
            }
        }
    }
}
