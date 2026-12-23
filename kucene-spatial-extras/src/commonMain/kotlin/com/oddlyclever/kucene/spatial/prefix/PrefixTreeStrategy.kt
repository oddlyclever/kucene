package com.oddlyclever.kucene.spatial.prefix

import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.Field
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.spatial.SpatialStrategy
import com.oddlyclever.kucene.spatial.prefix.tree.Cell
import com.oddlyclever.kucene.spatial.prefix.tree.CellCanPrune
import com.oddlyclever.kucene.spatial.prefix.tree.NumberRangePrefixTree
import com.oddlyclever.kucene.spatial.prefix.tree.SpatialPrefixTree
import com.oddlyclever.kucene.spatial.query.SpatialArgs
import com.oddlyclever.kucene.spatial.query.SpatialOperation
import com.oddlyclever.kucene.spatial.query.UnsupportedSpatialOperation
import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.util.ShapeFieldCacheDistanceValueSource
import com.oddlyclever.kucene.spatial.util.ShapeFieldCacheProvider
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.IndexReaderContext

/**
 * Caches leaf points decoded from [SpatialPrefixTree] terms in a segment for fast distance sorting
 * and scoring, matching Apache Lucene's `PointPrefixTreeFieldCacheProvider`.
 */
public class PointPrefixTreeFieldCacheProvider(
    private val grid: SpatialPrefixTree,
    fieldName: String,
    defaultSize: Int = 2,
) : ShapeFieldCacheProvider<Point>(fieldName, defaultSize) {
    private var scratch: Cell? = null

    override fun readShape(term: String): Point? {
        scratch = grid.readCell(term, scratch)
        if (scratch!!.getLevel() == grid.getMaxLevels() && !scratch!!.isLeaf()) {
            return scratch!!.getShape() as? Point
        }
        return scratch!!.getShape().let { s ->
            if (s is Point) s else if (scratch!!.getLevel() == grid.getMaxLevels()) s.getCenter() else null
        }
    }
}

/**
 * Abstract base [SpatialStrategy] backed by a hierarchical [SpatialPrefixTree], matching Apache
 * Lucene's `org.apache.lucene.spatial.prefix.PrefixTreeStrategy`.
 */
public abstract class PrefixTreeStrategy(
    public val grid: SpatialPrefixTree,
    fieldName: String,
) : SpatialStrategy(grid.getSpatialContext(), fieldName) {
    private val provider = HashMap<String, PointPrefixTreeFieldCacheProvider>()

    /** Expected number of point values per document when populating distance caches. */
    public var defaultFieldValuesArrayLen: Int = 2

    /** Default shape discretization error percentage `[0.0, 0.5]`. */
    public var distErrPct: Double = SpatialArgs.DEFAULT_DISTERRPCT

    /** If `true`, only points are indexed without non-max-level leaf markers. */
    public var pointsOnly: Boolean = false

    override fun createIndexableFields(shape: Shape): Array<Field> {
        val distErr = SpatialArgs.calcDistanceFromErrPct(shape, distErrPct, ctx)
        val detailLevel = grid.getLevelForDistance(distErr)
        return createIndexableFields(shape, detailLevel)
    }

    /** Indexes [shape] up to explicit tolerance [distErr]. */
    public fun createIndexableFields(shape: Shape, distErr: Double): Array<Field> =
        createIndexableFields(shape, grid.getLevelForDistance(distErr))

    /** Indexes [shape] down to grid depth [detailLevel]. */
    public open fun createIndexableFields(shape: Shape, detailLevel: Int): Array<Field> {
        val cells = createCellIteratorToIndex(shape, detailLevel)
        val tokens = LinkedHashSet<String>()
        while (cells.hasNext()) {
            val cell = cells.next()
            tokens.add(tokenForIndexedCell(cell))
        }
        return Array(tokens.size) { idx ->
            StringField(getFieldName(), tokens.elementAt(idx), stored = false)
        }
    }

    /** Hook producing the term string indexed for a cell. */
    protected open fun tokenForIndexedCell(cell: Cell): String =
        if (pointsOnly) cell.getTokenStringNoLeaf() else cell.getTokenStringWithLeaf()

    /** Hook returning the [Iterator] of cells to index for [shape] at [detailLevel]. */
    protected open fun createCellIteratorToIndex(shape: Shape, detailLevel: Int): Iterator<Cell> {
        require(!(pointsOnly && shape !is Point)) {
            "pointsOnly is enabled; cannot index non-point shape: $shape"
        }
        return grid.getTreeCellIterator(shape, detailLevel)
    }

    override fun makeDistanceValueSource(
        queryPoint: Point,
        multiplier: Double,
    ): DoubleValuesSource {
        val p = provider.getOrPut(getFieldName()) {
            PointPrefixTreeFieldCacheProvider(grid, getFieldName(), defaultFieldValuesArrayLen)
        }
        return ShapeFieldCacheDistanceValueSource(ctx, p, queryPoint, multiplier).asDoubleValuesSource()
    }

    /**
     * Computes a 2D [HeatmapFacetCounter.Heatmap] over [inputShape] at [facetLevel] bounded by
     * [maxCells], matching Apache Lucene's
     * `PrefixTreeStrategy.calcFacets(IndexReaderContext, Bits, Shape, int, int)`.
     */
    public fun calcFacets(
        context: IndexReaderContext,
        topAcceptDocs: Bits?,
        inputShape: Shape,
        facetLevel: Int,
        maxCells: Int,
    ): HeatmapFacetCounter.Heatmap =
        HeatmapFacetCounter.calcFacets(this, context, topAcceptDocs, inputShape, facetLevel, maxCells)
}

/**
 * [PrefixTreeStrategy] evaluating `Intersects` via a flat [TermInSetQuery] over leaf cells,
 * best suited for indexed points, matching Apache Lucene's
 * `org.apache.lucene.spatial.prefix.TermQueryPrefixTreeStrategy`.
 */
public class TermQueryPrefixTreeStrategy(
    grid: SpatialPrefixTree,
    fieldName: String,
) : PrefixTreeStrategy(grid, fieldName) {
    override fun tokenForIndexedCell(cell: Cell): String = cell.getTokenStringNoLeaf()

    override fun makeQuery(args: SpatialArgs): Query {
        val op = args.operation
        if (op != SpatialOperation.Intersects) throw UnsupportedSpatialOperation(op)
        val detailLevel = grid.getLevelForDistance(args.resolveDistErr(ctx, distErrPct))
        val cells = grid.getTreeCellIterator(args.shape, detailLevel)
        val terms = LinkedHashSet<String>()
        while (cells.hasNext()) {
            val cell = cells.next()
            if (cell.isLeaf()) {
                terms.add(cell.getTokenStringNoLeaf())
            }
        }
        return ConstantScoreQuery(TermInSetQuery(getFieldName(), terms))
    }
}

/**
 * Recursive divide-and-conquer [PrefixTreeStrategy] supporting `Intersects`, `IsWithin`,
 * `Contains`, and `IsDisjointTo` over points and non-point shapes, matching Apache Lucene's
 * `org.apache.lucene.spatial.prefix.RecursivePrefixTreeStrategy`.
 */
public open class RecursivePrefixTreeStrategy(
    grid: SpatialPrefixTree,
    fieldName: String,
) : PrefixTreeStrategy(grid, fieldName) {
    /** Grid depth at which visitor switches from seek-descent to term scanning. */
    public var prefixGridScanLevel: Int = (grid.getMaxLevels() - 4).coerceAtLeast(0)

    /** Whether full sets of leaf sibling cells are collapsed into their parent leaf cell. */
    public var pruneLeafyBranches: Boolean = true

    /** Whether adjacent/multi-part indexed shapes may combine to contain a query shape. */
    public var multiOverlappingIndexedShapes: Boolean = true

    override fun createCellIteratorToIndex(shape: Shape, detailLevel: Int): Iterator<Cell> {
        val base = super.createCellIteratorToIndex(shape, detailLevel)
        if (!pruneLeafyBranches || detailLevel == 1 || shape is Point) {
            return base
        }
        val list = ArrayList<Cell>(128)
        while (base.hasNext()) {
            list.add(grid.readCell(base.next().getTokenStringWithLeaf(), null))
        }
        pruneBranches(list, detailLevel)
        return list.iterator()
    }

    private fun pruneBranches(cells: MutableList<Cell>, detailLevel: Int) {
        if (cells.isEmpty()) return
        val first = cells[0]
        if (first !is CellCanPrune) return

        // Group runs of consecutive cells at same level `lvl` having same parent prefix and count leaves
        for (lvl in detailLevel downTo 2) {
            var i = 0
            while (i < cells.size) {
                val c = cells[i]
                if (c.getLevel() != lvl || !c.isLeaf() || c !is CellCanPrune) {
                    i++
                    continue
                }
                val parentCell = c.getParentCell() as? CellCanPrune
                if (parentCell == null) {
                    i++
                    continue
                }
                val parentPrefix = parentCell.getTokenStringNoLeaf()
                var j = i
                while (j < cells.size &&
                    cells[j].getLevel() == lvl &&
                    cells[j].isLeaf() &&
                    parentCell.isPrefixOf(cells[j])
                ) {
                    j++
                }
                val runCount = j - i
                if (runCount == parentCell.getSubCellsSize()) {
                    // Replace sibling leaf run (and immediately preceding parent cell if present)
                    if (i > 0 && cells[i - 1].getTokenStringNoLeaf() == parentPrefix) {
                        cells[i - 1].setLeaf()
                        cells.subList(i, j).clear()
                        i = (i - 1).coerceAtLeast(0)
                    } else {
                        parentCell.setLeaf()
                        cells[i] = parentCell
                        if (j > i + 1) cells.subList(i + 1, j).clear()
                        i++
                    }
                } else {
                    i = j
                }
            }
        }
    }

    override fun makeQuery(args: SpatialArgs): Query {
        val op = args.operation
        if (op == SpatialOperation.IsDisjointTo) {
            throw UnsupportedSpatialOperation(op)
        }
        val shape = args.shape
        val detailLevel = grid.getLevelForDistance(args.resolveDistErr(ctx, distErrPct))

        if (op == SpatialOperation.Intersects) {
            return IntersectsPrefixTreeQuery(
                queryShape = shape,
                fieldName = getFieldName(),
                grid = grid,
                detailLevel = detailLevel,
                prefixGridScanLevel = prefixGridScanLevel,
            )
        }
        if (op == SpatialOperation.IsWithin) {
            return WithinPrefixTreeQuery(
                queryShape = shape,
                fieldName = getFieldName(),
                grid = grid,
                detailLevel = detailLevel,
                prefixGridScanLevel = prefixGridScanLevel,
                queryBuffer = -1.0,
            )
        }
        if (op == SpatialOperation.Contains) {
            return ContainsPrefixTreeQuery(
                queryShape = shape,
                fieldName = getFieldName(),
                grid = grid,
                detailLevel = detailLevel,
                multiOverlappingIndexedShapes = multiOverlappingIndexedShapes,
            )
        }
        throw UnsupportedSpatialOperation(op)
    }
}

/**
 * Specialized [RecursivePrefixTreeStrategy] for [NumberRangePrefixTree] (1D numbers and calendar
 * date ranges), matching Apache Lucene's
 * `org.apache.lucene.spatial.prefix.NumberRangePrefixTreeStrategy`.
 */
public open class NumberRangePrefixTreeStrategy(
    private val nrTree: NumberRangePrefixTree,
    fieldName: String,
) : RecursivePrefixTreeStrategy(nrTree, fieldName) {
    init {
        pruneLeafyBranches = false
        prefixGridScanLevel = 16
        pointsOnly = false
    }

    /** Returns the [NumberRangePrefixTree] backing this strategy. */
    public fun getNumberRangePrefixTree(): NumberRangePrefixTree = nrTree

    override fun makeDistanceValueSource(
        queryPoint: Point,
        multiplier: Double,
    ): DoubleValuesSource {
        throw UnsupportedOperationException("Distance value source is not supported for 1D range trees")
    }

    /**
     * Calculates hierarchical range facets between [start] and [end] at one detail level finer
     * than the deeper endpoint, matching Apache Lucene's
     * `NumberRangePrefixTreeStrategy.calcFacets(IndexReaderContext, Bits, UnitNRShape, UnitNRShape)`.
     */
    public fun calcFacets(
        context: IndexReaderContext,
        topAcceptDocs: Bits?,
        start: NumberRangePrefixTree.UnitNRShape,
        end: NumberRangePrefixTree.UnitNRShape,
    ): Facets {
        val facetRange = nrTree.toRangeShape(start, end)
        val detailLevel = maxOf(start.getLevel(), end.getLevel()) + 1
        return calcFacets(context, topAcceptDocs, facetRange, detailLevel)
    }

    /**
     * Calculates hierarchical range facets (aggregated document counts) across [facetRange] at
     * [level], matching Apache Lucene's
     * `NumberRangePrefixTreeStrategy.calcFacets(IndexReaderContext, Bits, Shape, int)`.
     */
    public fun calcFacets(
        context: IndexReaderContext,
        topAcceptDocs: Bits?,
        facetRange: Shape?,
        level: Int,
    ): Facets {
        val facets = Facets(level)
        PrefixTreeFacetCounter.compute(
            this,
            context,
            topAcceptDocs,
            facetRange,
            level,
            object : PrefixTreeFacetCounter.FacetVisitor() {
                private var parentFacet: Facets.FacetParentVal? = null
                private var parentShape: NumberRangePrefixTree.UnitNRShape? = null

                override fun visit(cell: Cell, count: Int) {
                    if (cell.getLevel() < level - 1) {
                        parentFacet = null
                        parentShape = null
                        facets.topLeaves += count
                    } else if (cell.getLevel() == level - 1) {
                        setupParent(cell.getShape() as NumberRangePrefixTree.UnitNRShape)
                        parentFacet!!.parentLeaves += count
                    } else {
                        val unitShape = cell.getShape() as NumberRangePrefixTree.UnitNRShape
                        val unitShapeParent = unitShape.getShapeAtLevel(unitShape.getLevel() - 1)
                        if (parentFacet == null || parentShape != unitShapeParent) {
                            setupParent(unitShapeParent)
                        }
                        val p = parentFacet!!
                        if (p.childCounts == null) {
                            p.childCounts = IntArray(p.childCountsLen)
                        }
                        p.childCounts!![unitShape.getValAtLevel(cell.getLevel())] += count
                    }
                }

                private fun setupParent(unitShape: NumberRangePrefixTree.UnitNRShape) {
                    val copied = unitShape.copy()
                    parentShape = copied
                    var existing = facets.parents[copied]
                    if (existing == null) {
                        existing = Facets.FacetParentVal()
                        existing.childCountsLen = nrTree.getNumSubCells(copied)
                        facets.parents[copied] = existing
                    }
                    parentFacet = existing
                }
            },
        )
        if (facets.parents.size > 1) {
            val sorted = facets.parents.entries.map { it.key to it.value }.sortedBy { it.first }
            facets.parents.clear()
            for ((k, v) in sorted) {
                facets.parents[k] = v
            }
        }
        return facets
    }

    /**
     * Aggregated facet response for [NumberRangePrefixTreeStrategy.calcFacets], matching Apache
     * Lucene's `org.apache.lucene.spatial.prefix.NumberRangePrefixTreeStrategy.Facets`.
     *
     * @property detailLevel bottom-most detail level counted, as requested.
     */
    public class Facets(
        public val detailLevel: Int,
    ) {
        /**
         * Count of documents whose indexed ranges completely span parents of [detailLevel]
         * (leaf cells at level `< detailLevel - 1`).
         */
        public var topLeaves: Int = 0

        /**
         * Sparse map of parent [NumberRangePrefixTree.UnitNRShape] keys to aggregated counts,
         * kept sorted in ascending [NumberRangePrefixTree.UnitNRShape] order to match Lucene's
         * `TreeMap`.
         */
        public val parents: MutableMap<NumberRangePrefixTree.UnitNRShape, FacetParentVal> = LinkedHashMap()

        /**
         * Block of [detailLevel] counts aggregated under one parent cell, matching Apache Lucene's
         * `NumberRangePrefixTreeStrategy.Facets.FacetParentVal`.
         */
        public class FacetParentVal {
            /** Count of indexed ranges spanning all children under this parent cell. */
            public var parentLeaves: Int = 0

            /** Length of [childCounts] (or what it would be if [childCounts] is `null`). */
            public var childCountsLen: Int = 0

            /** Counts per child bucket at [detailLevel], or `null` when all children are zero. */
            public var childCounts: IntArray? = null
        }

        override fun toString(): String {
            val buf = StringBuilder(2048)
            buf.append("Facets: level=")
                .append(detailLevel)
                .append(" topLeaves=")
                .append(topLeaves)
                .append(" parentCount=")
                .append(parents.size)
            for ((key, pVal) in parents) {
                buf.append('\n')
                if (buf.length > 1000) {
                    buf.append("...")
                    break
                }
                buf.append(' ').append(key).append(" leafCount=").append(pVal.parentLeaves)
                val cc = pVal.childCounts
                if (cc != null) {
                    buf.append(' ').append(cc.contentToString())
                }
            }
            return buf.toString()
        }
    }
}
