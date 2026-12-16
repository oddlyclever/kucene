package com.oddlyclever.kucene.spatial.vector

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.ConstantScoreScorer
import com.oddlyclever.kucene.ConstantScoreWeight
import com.oddlyclever.kucene.DoubleDocValues
import com.oddlyclever.kucene.DoubleDocValuesField
import com.oddlyclever.kucene.DoublePointField
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.Field
import com.oddlyclever.kucene.FunctionValues
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.ScoreMode
import com.oddlyclever.kucene.ScorerSupplier
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.ValueSource
import com.oddlyclever.kucene.Weight
import com.oddlyclever.kucene.spatial.prefix.scorerSupplierOf
import com.oddlyclever.kucene.spatial.SpatialFieldOptions
import com.oddlyclever.kucene.spatial.SpatialStrategy
import com.oddlyclever.kucene.spatial.query.SpatialArgs
import com.oddlyclever.kucene.spatial.query.SpatialOperation
import com.oddlyclever.kucene.spatial.query.UnsupportedSpatialOperation
import com.oddlyclever.kucene.spatial.shape.Circle
import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Rectangle
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.TwoPhaseIterator

/**
 * Simple point-only [SpatialStrategy] storing `x` (`__x`) and `y` (`__y`) in numeric BKD point
 * fields and numeric doc values, matching Apache Lucene's
 * `org.apache.lucene.spatial.vector.PointVectorStrategy`.
 */
public open class PointVectorStrategy(
    ctx: SpatialContext,
    fieldNamePrefix: String,
    options: SpatialFieldOptions = SpatialFieldOptions.DEFAULT,
) : SpatialStrategy(ctx, fieldNamePrefix) {
    /** Indexed/doc-values field name storing X (longitude) coordinates. */
    public val fieldNameX: String = fieldNamePrefix + SUFFIX_X

    /** Indexed/doc-values field name storing Y (latitude) coordinates. */
    public val fieldNameY: String = fieldNamePrefix + SUFFIX_Y

    private val hasStored: Boolean = options.stored
    private val hasDocVals: Boolean = options.docValues
    private val hasPointVals: Boolean = options.pointValues

    override fun createIndexableFields(shape: Shape): Array<Field> {
        if (shape is Point) return createIndexableFields(shape)
        throw UnsupportedOperationException("Can only index Point, not $shape")
    }

    /** Returns the [Field] array indexing a single [Point] (`x` and `y`). */
    public fun createIndexableFields(point: Point): Array<Field> {
        val fields = ArrayList<Field>(6)
        if (hasStored) {
            fields.add(StoredField(fieldNameX, point.getX().toString()))
            fields.add(StoredField(fieldNameY, point.getY().toString()))
        }
        if (hasDocVals) {
            fields.add(DoubleDocValuesField(fieldNameX, point.getX()))
            fields.add(DoubleDocValuesField(fieldNameY, point.getY()))
        }
        if (hasPointVals) {
            fields.add(DoublePointField(fieldNameX, point.getX()))
            fields.add(DoublePointField(fieldNameY, point.getY()))
        }
        return fields.toTypedArray()
    }

    /** Returns the underlying [ValueSource] computing point distances from [queryPoint]. */
    public fun makeDistanceValueSourceImpl(
        queryPoint: Point,
        multiplier: Double = 1.0,
    ): DistanceValueSource = DistanceValueSource(this, queryPoint, multiplier)

    override fun makeDistanceValueSource(
        queryPoint: Point,
        multiplier: Double,
    ): DoubleValuesSource = DistanceValueSource(this, queryPoint, multiplier).asDoubleValuesSource()

    override fun makeQuery(args: SpatialArgs): Query {
        if (!SpatialOperation.`is`(args.operation, SpatialOperation.Intersects, SpatialOperation.IsWithin)) {
            throw UnsupportedSpatialOperation(args.operation)
        }
        return when (val shape = args.shape) {
            is Rectangle -> ConstantScoreQuery(makeWithin(shape))
            is Circle -> {
                val bbox = shape.getBoundingBox()
                DistanceRangeQuery(
                    inner = makeWithin(bbox),
                    distanceValueSource = DistanceValueSource(this, shape.getCenter(), 1.0),
                    limit = shape.getRadius(),
                )
            }
            else -> throw UnsupportedOperationException(
                "Only Rectangles and Circles are supported, found ${shape::class}",
            )
        }
    }

    private fun makeWithin(bbox: Rectangle): Query {
        val clauses = ArrayList<BooleanClause>(2)
        if (bbox.getCrossesDateLine()) {
            val xOr = BooleanQuery(
                clauses = listOf(
                    BooleanClause(rangeQuery(fieldNameX, null, bbox.getMaxX()), Occur.Should),
                    BooleanClause(rangeQuery(fieldNameX, bbox.getMinX(), null), Occur.Should),
                ),
                minimumNumberShouldMatch = 1,
            )
            clauses.add(BooleanClause(xOr, Occur.Must))
        } else {
            clauses.add(BooleanClause(rangeQuery(fieldNameX, bbox.getMinX(), bbox.getMaxX()), Occur.Must))
        }
        clauses.add(BooleanClause(rangeQuery(fieldNameY, bbox.getMinY(), bbox.getMaxY()), Occur.Must))
        return BooleanQuery(clauses)
    }

    private fun rangeQuery(field: String, minVal: Double?, maxVal: Double?): Query {
        if (!hasPointVals) {
            throw UnsupportedOperationException("An index is required for this operation.")
        }
        return DoubleRangeQuery(
            field = field,
            minValue = minVal ?: Double.NEGATIVE_INFINITY,
            maxValue = maxVal ?: Double.POSITIVE_INFINITY,
        )
    }

    public companion object {
        /** Suffix appended to the field prefix for X coordinates. */
        public const val SUFFIX_X: String = "__x"

        /** Suffix appended to the field prefix for Y coordinates. */
        public const val SUFFIX_Y: String = "__y"

        /** Creates a [PointVectorStrategy] with default point-values and doc-values options. */
        public fun newInstance(ctx: SpatialContext, fieldNamePrefix: String): PointVectorStrategy =
            PointVectorStrategy(ctx, fieldNamePrefix, SpatialFieldOptions.DEFAULT)
    }

    private class DistanceRangeQuery(
        private val inner: Query,
        private val distanceValueSource: DistanceValueSource,
        private val limit: Double,
    ) : Query {
        override fun rewrite(searcher: IndexSearcher): Query {
            val rewritten = inner.rewrite(searcher)
            return if (rewritten === inner) this else DistanceRangeQuery(rewritten, distanceValueSource, limit)
        }

        override fun visit(visitor: QueryVisitor) {
            visitor.visitLeaf(this)
        }

        override fun createWeight(
            searcher: IndexSearcher,
            scoreMode: ScoreMode,
            boost: Float,
        ): Weight {
            val innerWeight = inner.createWeight(searcher, ScoreMode.COMPLETE_NO_SCORES, 1f)
            val contextMap = ValueSource.newContext(searcher)
            distanceValueSource.createWeight(contextMap, searcher)
            return object : ConstantScoreWeight(this, boost) {
                override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
                    val scorer = innerWeight.scorer(context) ?: return null
                    val values = distanceValueSource.getValues(contextMap, context)
                    val approximation = scorer.iterator()
                    val twoPhase = object : TwoPhaseIterator(approximation) {
                        override fun matches(): Boolean {
                            val doc = approximation.docID()
                            return values.exists(doc) && values.doubleVal(doc) <= limit
                        }

                        override fun matchCost(): Float = 100f
                    }
                    return scorerSupplierOf(ConstantScoreScorer(score(), scoreMode, twoPhase))
                }

                override fun isCacheable(ctx: LeafReaderContext): Boolean = true
            }
        }

        override fun equals(other: Any?): Boolean =
            this === other || (
                other is DistanceRangeQuery &&
                    inner == other.inner &&
                    distanceValueSource == other.distanceValueSource &&
                    limit == other.limit
                )

        override fun hashCode(): Int {
            var h = inner.hashCode()
            h = 31 * h + distanceValueSource.hashCode()
            h = 31 * h + limit.hashCode()
            return h
        }

        override fun toString(): String = "DistanceRangeQuery($inner; $distanceValueSource <= $limit)"
    }
}

/**
 * Computes great-circle or planar distances from [from] using [PointVectorStrategy]'s numeric doc
 * values, matching Apache Lucene's `org.apache.lucene.spatial.vector.DistanceValueSource`.
 */
public class DistanceValueSource(
    public val strategy: PointVectorStrategy,
    public val from: Point,
    public val multiplier: Double,
) : ValueSource() {
    private val nullValue: Double = 180.0 * multiplier

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val reader = readerContext.reader
        val ptX: NumericDocValues? = reader.numericDocValues(strategy.fieldNameX)
        val ptY: NumericDocValues? = reader.numericDocValues(strategy.fieldNameY)
        val calc = strategy.getSpatialContext().getDistCalc()

        return object : DoubleDocValues(this) {
            override fun exists(doc: Int): Boolean =
                ptX != null && ptY != null && ptX.advanceExact(doc) && ptY.advanceExact(doc)

            override fun doubleVal(doc: Int): Double {
                if (ptX == null || ptY == null || !ptX.advanceExact(doc) || !ptY.advanceExact(doc)) {
                    return nullValue
                }
                val x = Double.fromBits(ptX.longValue())
                val y = Double.fromBits(ptY.longValue())
                return calc.distance(from, x, y) * multiplier
            }
        }
    }

    override fun description(): String = "DistanceValueSource($strategy, $from)"

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is DistanceValueSource &&
                from == other.from &&
                strategy == other.strategy &&
                multiplier == other.multiplier
            )

    override fun hashCode(): Int = from.hashCode()
}
