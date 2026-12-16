package com.oddlyclever.kucene.spatial.composite

import com.oddlyclever.kucene.ConstantScoreScorer
import com.oddlyclever.kucene.ConstantScoreWeight
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.spatial.prefix.scorerSupplierOf
import com.oddlyclever.kucene.Field
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.ScoreMode
import com.oddlyclever.kucene.ScorerSupplier
import com.oddlyclever.kucene.Weight
import com.oddlyclever.kucene.spatial.SpatialStrategy
import com.oddlyclever.kucene.spatial.prefix.AbstractVisitingPrefixTreeQuery
import com.oddlyclever.kucene.spatial.prefix.RecursivePrefixTreeStrategy
import com.oddlyclever.kucene.spatial.prefix.SpatialBitSet
import com.oddlyclever.kucene.spatial.prefix.tree.Cell
import com.oddlyclever.kucene.spatial.prefix.tree.SpatialPrefixTree
import com.oddlyclever.kucene.spatial.query.SpatialArgs
import com.oddlyclever.kucene.spatial.query.SpatialOperation
import com.oddlyclever.kucene.spatial.query.UnsupportedSpatialOperation
import com.oddlyclever.kucene.spatial.serialized.SerializedDVStrategy
import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialRelation
import com.oddlyclever.kucene.spatial.util.ShapeValuesPredicate
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.TwoPhaseIterator

/**
 * Combines a fast approximate [RecursivePrefixTreeStrategy] index with a [SerializedDVStrategy]
 * exact geometry column, skipping geometry deserialization whenever a grid cell lies strictly
 * within the query shape, matching Apache Lucene's
 * `org.apache.lucene.spatial.composite.CompositeSpatialStrategy`.
 */
public open class CompositeSpatialStrategy(
    fieldName: String,
    public val indexStrategy: RecursivePrefixTreeStrategy,
    public val geometryStrategy: SerializedDVStrategy,
) : SpatialStrategy(indexStrategy.getSpatialContext(), fieldName) {
    /** Whether optimized cell-short-circuiting `Intersects` traversal is enabled. */
    public var optimizePredicates: Boolean = true

    override fun createIndexableFields(shape: Shape): Array<Field> =
        indexStrategy.createIndexableFields(shape) + geometryStrategy.createIndexableFields(shape)

    override fun makeDistanceValueSource(
        queryPoint: Point,
        multiplier: Double,
    ): DoubleValuesSource {
        throw UnsupportedOperationException(
            "CompositeSpatialStrategy does not directly support distance value source; use geometryStrategy",
        )
    }

    override fun makeQuery(args: SpatialArgs): Query {
        val pred = args.operation
        if (pred == SpatialOperation.BBoxIntersects ||
            pred == SpatialOperation.BBoxWithin ||
            pred == SpatialOperation.IsDisjointTo
        ) {
            throw UnsupportedSpatialOperation(pred)
        }

        val predicateValueSource = ShapeValuesPredicate(
            geometryStrategy.makeShapeValueSource(),
            pred,
            args.shape,
        )

        if (pred == SpatialOperation.Intersects && optimizePredicates) {
            val grid = indexStrategy.grid
            val detailLevel = grid.getLevelForDistance(args.resolveDistErr(ctx, 0.0))
            return IntersectsRPTVerifyQuery(
                queryShape = args.shape,
                fieldName = indexStrategy.getFieldName(),
                grid = grid,
                detailLevel = detailLevel,
                prefixGridScanLevel = indexStrategy.prefixGridScanLevel,
                predicateValueSource = predicateValueSource,
            )
        }

        val indexArgs = if (pred == SpatialOperation.Contains) {
            args
        } else {
            SpatialArgs(SpatialOperation.Intersects, args.shape).apply {
                distErr = args.distErr
                distErrPct = args.distErrPct
            }
        }
        if (indexArgs.distErr == null && indexArgs.distErrPct == null) {
            indexArgs.distErrPct = 0.10
        }
        val indexQuery = indexStrategy.makeQuery(indexArgs)
        return CompositeVerifyQuery(indexQuery, predicateValueSource)
    }
}

/**
 * Verifies candidates produced by an index [indexQuery] against a per-document
 * [ShapeValuesPredicate], matching Apache Lucene's `CompositeVerifyQuery`.
 */
public class CompositeVerifyQuery(
    public val indexQuery: Query,
    public val predicateValueSource: ShapeValuesPredicate,
) : Query {
    override fun rewrite(searcher: IndexSearcher): Query {
        val rewritten = indexQuery.rewrite(searcher)
        return if (rewritten === indexQuery) this else CompositeVerifyQuery(rewritten, predicateValueSource)
    }

    override fun createWeight(
        searcher: IndexSearcher,
        scoreMode: ScoreMode,
        boost: Float,
    ): Weight {
        val indexWeight = indexQuery.createWeight(searcher, ScoreMode.COMPLETE_NO_SCORES, 1f)
        return object : ConstantScoreWeight(this, boost) {
            override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
                val indexScorer = indexWeight.scorer(context) ?: return null
                val predValues = predicateValueSource.getValues(context)
                val twoPhase = object : TwoPhaseIterator(indexScorer.iterator()) {
                    override fun matches(): Boolean = predValues.advanceExact(approximation().docID())
                    override fun matchCost(): Float = 100f
                }
                return scorerSupplierOf(ConstantScoreScorer(score(), scoreMode, twoPhase))
            }

            override fun isCacheable(ctx: LeafReaderContext): Boolean = false
        }
    }

    override fun visit(visitor: QueryVisitor) {
        indexQuery.visit(visitor)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is CompositeVerifyQuery &&
                indexQuery == other.indexQuery &&
                predicateValueSource == other.predicateValueSource
            )

    override fun hashCode(): Int = 31 * indexQuery.hashCode() + predicateValueSource.hashCode()

    override fun toString(): String = "CompositeVerifyQuery($indexQuery, $predicateValueSource)"
}

/**
 * Optimized `Intersects` composite query returning confirmed cells directly without deserializing
 * DocValues shapes when a tree cell is wholly inside the query, matching Apache Lucene's
 * `IntersectsRPTVerifyQuery`.
 */
public class IntersectsRPTVerifyQuery(
    queryShape: Shape,
    fieldName: String,
    grid: SpatialPrefixTree,
    detailLevel: Int,
    prefixGridScanLevel: Int,
    private val predicateValueSource: ShapeValuesPredicate,
) : AbstractVisitingPrefixTreeQuery(queryShape, fieldName, grid, detailLevel, prefixGridScanLevel) {
    override fun createWeight(
        searcher: IndexSearcher,
        scoreMode: ScoreMode,
        boost: Float,
    ): Weight = object : ConstantScoreWeight(this, boost) {
        override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
            val res = evalSegment(context)
            val confirmed = res.confirmed
            val unconfirmed = res.unconfirmed
            if (confirmed.isEmpty() && unconfirmed.isEmpty()) return null

            val predValues = predicateValueSource.getValues(context)
            val approx = unconfirmed.iterator()
            val verifiedTwoPhase = object : TwoPhaseIterator(approx) {
                override fun matches(): Boolean = predValues.advanceExact(approx.docID())
                override fun matchCost(): Float = 100f
            }
            val verifiedIter = TwoPhaseIterator.asDocIdSetIterator(verifiedTwoPhase)

            val combined = if (confirmed.isEmpty()) {
                verifiedIter
            } else if (unconfirmed.isEmpty()) {
                confirmed.iterator()
            } else {
                unionIterators(confirmed.iterator(), verifiedIter)
            }
            return scorerSupplierOf(ConstantScoreScorer(score(), scoreMode, combined))
        }

        override fun isCacheable(ctx: LeafReaderContext): Boolean = false
    }

    override fun getDocIdIterator(context: LeafReaderContext): DocIdSetIterator? {
        val res = evalSegment(context)
        val combined = SpatialBitSet(context.reader.maxDoc)
        combined.or(res.confirmed)
        val predValues = predicateValueSource.getValues(context)
        val unconfirmedIter = res.unconfirmed.iterator()
        while (true) {
            val d = unconfirmedIter.nextDoc()
            if (d == DocIdSetIterator.NO_MORE_DOCS) break
            if (predValues.advanceExact(d)) combined.set(d)
        }
        return if (combined.isEmpty()) null else combined.iterator()
    }

    private data class IntersectsResult(val confirmed: SpatialBitSet, val unconfirmed: SpatialBitSet)

    private fun evalSegment(context: LeafReaderContext): IntersectsResult {
        val confirmed = SpatialBitSet(context.reader.maxDoc)
        val unconfirmed = SpatialBitSet(context.reader.maxDoc)
        object : VisitorTemplate(context) {
            override fun start() {}
            override fun finish(): DocIdSetIterator? = null

            override fun visitPrefix(cell: Cell): Boolean {
                if (cell.getShapeRel() == SpatialRelation.WITHIN) {
                    collectDocs(confirmed)
                    return false
                } else if (cell.getLevel() == detailLevel) {
                    collectDocs(unconfirmed)
                    return false
                }
                return true
            }

            override fun visitLeaf(cell: Cell) {
                if (cell.getShapeRel() == SpatialRelation.WITHIN) {
                    collectDocs(confirmed)
                } else {
                    collectDocs(unconfirmed)
                }
            }
        }.getDocIdIterator()
        unconfirmed.andNot(confirmed)
        return IntersectsResult(confirmed, unconfirmed)
    }

    private fun unionIterators(a: DocIdSetIterator, b: DocIdSetIterator): DocIdSetIterator =
        object : DocIdSetIterator() {
            private var docA = a.nextDoc()
            private var docB = b.nextDoc()
            private var cur = -1

            override fun docID(): Int = cur

            override fun nextDoc(): Int {
                cur = minOf(docA, docB)
                if (cur == NO_MORE_DOCS) return NO_MORE_DOCS
                if (docA == cur) docA = a.nextDoc()
                if (docB == cur) docB = b.nextDoc()
                return cur
            }

            override fun advance(target: Int): Int {
                if (docA < target) docA = a.advance(target)
                if (docB < target) docB = b.advance(target)
                return nextDoc()
            }

            override fun cost(): Long = a.cost() + b.cost()
        }

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        return predicateValueSource == (other as IntersectsRPTVerifyQuery).predicateValueSource
    }

    override fun hashCode(): Int = 31 * super.hashCode() + predicateValueSource.hashCode()

    override fun toString(): String =
        "IntersectsRPTVerifyQuery(fieldName=$fieldName,queryShape=$queryShape,detailLevel=$detailLevel)"
}
