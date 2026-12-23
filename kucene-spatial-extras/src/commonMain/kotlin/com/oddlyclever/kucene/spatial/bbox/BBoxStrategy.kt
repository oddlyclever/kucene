package com.oddlyclever.kucene.spatial.bbox

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.DoubleDocValues
import com.oddlyclever.kucene.DoubleDocValuesField
import com.oddlyclever.kucene.DoublePointField
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.Field
import com.oddlyclever.kucene.FunctionValues
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.ValueSource
import com.oddlyclever.kucene.spatial.ShapeValues
import com.oddlyclever.kucene.spatial.ShapeValuesSource
import com.oddlyclever.kucene.spatial.SpatialFieldOptions
import com.oddlyclever.kucene.spatial.SpatialStrategy
import com.oddlyclever.kucene.spatial.query.SpatialArgs
import com.oddlyclever.kucene.spatial.query.SpatialOperation
import com.oddlyclever.kucene.spatial.query.UnsupportedSpatialOperation
import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Rectangle
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import com.oddlyclever.kucene.spatial.shape.kuceneNextDown
import com.oddlyclever.kucene.spatial.shape.kuceneNextUp
import com.oddlyclever.kucene.spatial.util.DistanceToShapeValueSource
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Spatial strategy indexing and searching axis-aligned bounding boxes across four numeric coordinate
 * fields (`__minX`, `__maxX`, `__minY`, `__maxY`) plus an antimeridian flag (`__xdl`), matching
 * Apache Lucene's `org.apache.lucene.spatial.bbox.BBoxStrategy`.
 */
public open class BBoxStrategy(
    ctx: SpatialContext,
    fieldNamePrefix: String,
    public val options: SpatialFieldOptions = SpatialFieldOptions.DEFAULT,
) : SpatialStrategy(ctx, fieldNamePrefix) {
    /** Field storing western/min X coordinate. */
    public val fieldMinX: String = fieldNamePrefix + SUFFIX_MINX

    /** Field storing eastern/max X coordinate. */
    public val fieldMaxX: String = fieldNamePrefix + SUFFIX_MAXX

    /** Field storing southern/min Y coordinate. */
    public val fieldMinY: String = fieldNamePrefix + SUFFIX_MINY

    /** Field storing northern/max Y coordinate. */
    public val fieldMaxY: String = fieldNamePrefix + SUFFIX_MAXY

    /** Field storing antimeridian-crossing flag (`"T"` or `"F"`). */
    public val fieldXdl: String = fieldNamePrefix + SUFFIX_XDL

    private val hasStored: Boolean = options.stored
    private val hasDocVals: Boolean = options.docValues
    private val hasPointVals: Boolean = options.pointValues

    override fun createIndexableFields(shape: Shape): Array<Field> =
        createIndexableFields(shape.getBoundingBox())

    private fun createIndexableFields(bbox: Rectangle): Array<Field> {
        val fields = ArrayList<Field>(13)
        if (hasStored) {
            fields.add(StoredField(fieldMinX, bbox.getMinX().toString()))
            fields.add(StoredField(fieldMinY, bbox.getMinY().toString()))
            fields.add(StoredField(fieldMaxX, bbox.getMaxX().toString()))
            fields.add(StoredField(fieldMaxY, bbox.getMaxY().toString()))
        }
        if (hasDocVals) {
            fields.add(DoubleDocValuesField(fieldMinX, bbox.getMinX()))
            fields.add(DoubleDocValuesField(fieldMinY, bbox.getMinY()))
            fields.add(DoubleDocValuesField(fieldMaxX, bbox.getMaxX()))
            fields.add(DoubleDocValuesField(fieldMaxY, bbox.getMaxY()))
        }
        if (hasPointVals) {
            fields.add(DoublePointField(fieldMinX, bbox.getMinX()))
            fields.add(DoublePointField(fieldMinY, bbox.getMinY()))
            fields.add(DoublePointField(fieldMaxX, bbox.getMaxX()))
            fields.add(DoublePointField(fieldMaxY, bbox.getMaxY()))
            fields.add(StringField(fieldXdl, if (bbox.getCrossesDateLine()) "T" else "F", stored = false))
        }
        return fields.toTypedArray()
    }

    /** Returns a [ShapeValuesSource] reconstructing each document's [Rectangle] from DocValues. */
    public fun makeShapeValueSource(): ShapeValuesSource = BBoxValueSource(this)

    override fun makeDistanceValueSource(
        queryPoint: Point,
        multiplier: Double,
    ): DoubleValuesSource =
        DistanceToShapeValueSource(makeShapeValueSource(), queryPoint, multiplier, ctx)
            .asDoubleValuesSource()

    /** Returns an overlap ratio relevancy [DoubleValuesSource] for [queryBox]. */
    public fun makeOverlapRatioValueSource(
        queryBox: Rectangle,
        queryTargetProportion: Double = 0.25,
        minSideLength: Double = 0.0,
    ): DoubleValuesSource =
        BBoxOverlapRatioValueSource(
            rectValueSource = makeShapeValueSource(),
            isGeo = ctx.isGeo(),
            queryExtent = queryBox,
            queryTargetProportion = queryTargetProportion,
            minSideLength = minSideLength,
        ).asDoubleValuesSource()

    override fun makeQuery(args: SpatialArgs): Query {
        val shape = args.shape
        if (shape !is Rectangle) {
            throw UnsupportedOperationException("Can only query by Rectangle, not $shape")
        }
        val spatial = when (args.operation) {
            SpatialOperation.BBoxIntersects,
            SpatialOperation.Intersects -> makeIntersects(shape)
            SpatialOperation.BBoxWithin,
            SpatialOperation.IsWithin -> makeWithin(shape)
            SpatialOperation.Contains -> makeContains(shape)
            SpatialOperation.IsEqualTo -> makeEquals(shape)
            SpatialOperation.IsDisjointTo -> makeDisjoint(shape)
            else -> throw UnsupportedSpatialOperation(args.operation)
        }
        return ConstantScoreQuery(spatial)
    }

    internal fun makeContains(bbox: Rectangle): Query {
        val qMinY = makeNumericRangeQuery(fieldMinY, null, bbox.getMinY(), false, true)
        val qMaxY = makeNumericRangeQuery(fieldMaxY, bbox.getMaxY(), null, true, false)
        val yConditions = makeQuery(Occur.Must, qMinY, qMaxY)

        val xConditions: Query = if (!bbox.getCrossesDateLine()) {
            val qMinX = makeNumericRangeQuery(fieldMinX, null, bbox.getMinX(), false, true)
            val qMaxX = makeNumericRangeQuery(fieldMaxX, bbox.getMaxX(), null, true, false)
            val qNonXDL = makeXDL(false, makeQuery(Occur.Must, qMinX, qMaxX))

            if (!ctx.isGeo()) {
                qNonXDL
            } else {
                val qXdlLeft = makeNumericRangeQuery(fieldMinX, null, bbox.getMinX(), false, true)
                val qXdlRight = makeNumericRangeQuery(fieldMaxX, bbox.getMaxX(), null, true, false)
                val qXDL = makeXDL(true, makeQuery(Occur.Should, qXdlLeft, qXdlRight))
                val qEdgeDL = if (bbox.getMinX() == bbox.getMaxX() && abs(bbox.getMinX()) == 180.0) {
                    val edge = bbox.getMinX() * -1.0
                    makeQuery(
                        Occur.Should,
                        makeNumberTermQuery(fieldMinX, edge),
                        makeNumberTermQuery(fieldMaxX, edge),
                    )
                } else {
                    null
                }
                makeQuery(Occur.Should, qNonXDL, qXDL, qEdgeDL)
            }
        } else {
            val qXdlLeft = makeNumericRangeQuery(fieldMinX, null, bbox.getMinX(), false, true)
            val qXdlRight = makeNumericRangeQuery(fieldMaxX, bbox.getMaxX(), null, true, false)
            val qXDL = makeXDL(true, makeQuery(Occur.Must, qXdlLeft, qXdlRight))
            val qWorld = makeQuery(
                Occur.Must,
                makeNumberTermQuery(fieldMinX, -180.0),
                makeNumberTermQuery(fieldMaxX, 180.0),
            )
            makeQuery(Occur.Should, qXDL, qWorld)
        }

        return makeQuery(Occur.Must, xConditions, yConditions)
    }

    internal fun makeDisjoint(bbox: Rectangle): Query {
        val qMinY = makeNumericRangeQuery(fieldMinY, bbox.getMaxY(), null, false, false)
        val qMaxY = makeNumericRangeQuery(fieldMaxY, null, bbox.getMinY(), false, false)
        val yConditions = makeQuery(Occur.Should, qMinY, qMaxY)

        val xConditions: Query = if (!bbox.getCrossesDateLine()) {
            var qMinX = makeNumericRangeQuery(fieldMinX, bbox.getMaxX(), null, false, false)
            if (bbox.getMinX() == -180.0 && ctx.isGeo()) {
                qMinX = BooleanQuery(
                    listOf(
                        BooleanClause(qMinX, Occur.Must),
                        BooleanClause(makeNumberTermQuery(fieldMaxX, 180.0), Occur.MustNot),
                    ),
                )
            }
            var qMaxX = makeNumericRangeQuery(fieldMaxX, null, bbox.getMinX(), false, false)
            if (bbox.getMaxX() == 180.0 && ctx.isGeo()) {
                qMaxX = BooleanQuery(
                    listOf(
                        BooleanClause(qMaxX, Occur.Must),
                        BooleanClause(makeNumberTermQuery(fieldMinX, -180.0), Occur.MustNot),
                    ),
                )
            }
            val qNonXDL = makeXDL(false, makeQuery(Occur.Should, qMinX, qMaxX))

            if (!ctx.isGeo()) {
                qNonXDL
            } else {
                val qXdlMinLeft = makeNumericRangeQuery(fieldMinX, bbox.getMaxX(), null, false, false)
                val qXdlMaxRight = makeNumericRangeQuery(fieldMaxX, null, bbox.getMinX(), false, false)
                val qXDL = makeXDL(true, makeQuery(Occur.Must, qXdlMinLeft, qXdlMaxRight))
                makeQuery(Occur.Should, qNonXDL, qXDL)
            }
        } else {
            val qMinXLeft = makeNumericRangeQuery(fieldMinX, 180.0, null, false, false)
            val qMaxXLeft = makeNumericRangeQuery(fieldMaxX, null, bbox.getMinX(), false, false)
            val qMinXRight = makeNumericRangeQuery(fieldMinX, bbox.getMaxX(), null, false, false)
            val qMaxXRight = makeNumericRangeQuery(fieldMaxX, null, -180.0, false, false)
            val qLeft = makeQuery(Occur.Should, qMinXLeft, qMaxXLeft)
            val qRight = makeQuery(Occur.Should, qMinXRight, qMaxXRight)
            makeXDL(false, makeQuery(Occur.Must, qLeft, qRight))
        }

        return makeQuery(Occur.Should, xConditions, yConditions)
    }

    internal fun makeEquals(bbox: Rectangle): Query = makeQuery(
        Occur.Must,
        makeNumberTermQuery(fieldMinX, bbox.getMinX()),
        makeNumberTermQuery(fieldMinY, bbox.getMinY()),
        makeNumberTermQuery(fieldMaxX, bbox.getMaxX()),
        makeNumberTermQuery(fieldMaxY, bbox.getMaxY()),
    )

    internal fun makeIntersects(bbox: Rectangle): Query {
        val qHasEnv: Query = if (ctx.isGeo()) {
            makeQuery(Occur.Should, makeXDL(false), makeXDL(true))
        } else {
            makeXDL(false)
        }
        return BooleanQuery(
            listOf(
                BooleanClause(qHasEnv, Occur.Must),
                BooleanClause(makeDisjoint(bbox), Occur.MustNot),
            ),
        )
    }

    internal fun makeWithin(bbox: Rectangle): Query {
        val qMinY = makeNumericRangeQuery(fieldMinY, bbox.getMinY(), null, true, false)
        val qMaxY = makeNumericRangeQuery(fieldMaxY, null, bbox.getMaxY(), false, true)
        val yConditions = makeQuery(Occur.Must, qMinY, qMaxY)

        if (ctx.isGeo() && bbox.getMinX() == -180.0 && bbox.getMaxX() == 180.0) {
            return yConditions
        }

        val xConditions: Query = if (!bbox.getCrossesDateLine()) {
            val qMinX = makeNumericRangeQuery(fieldMinX, bbox.getMinX(), null, true, false)
            val qMaxX = makeNumericRangeQuery(fieldMaxX, null, bbox.getMaxX(), false, true)
            var qMinMax: Query = makeQuery(Occur.Must, qMinX, qMaxX)

            val edge = when {
                bbox.getMinX() == -180.0 -> 180.0
                bbox.getMaxX() == 180.0 -> -180.0
                else -> 0.0
            }
            if (edge != 0.0 && ctx.isGeo()) {
                val edgeQ = makeQuery(
                    Occur.Must,
                    makeNumberTermQuery(fieldMinX, edge),
                    makeNumberTermQuery(fieldMaxX, edge),
                )
                qMinMax = makeQuery(Occur.Should, qMinMax, edgeQ)
            }
            makeXDL(false, qMinMax)
        } else {
            val qMinXLeft = makeNumericRangeQuery(fieldMinX, bbox.getMinX(), null, true, false)
            val qMaxXLeft = makeNumericRangeQuery(fieldMaxX, null, 180.0, false, true)
            val qLeft = makeQuery(Occur.Must, qMinXLeft, qMaxXLeft)

            val qMinXRight = makeNumericRangeQuery(fieldMinX, -180.0, null, true, false)
            val qMaxXRight = makeNumericRangeQuery(fieldMaxX, null, bbox.getMaxX(), false, true)
            val qRight = makeQuery(Occur.Must, qMinXRight, qMaxXRight)

            val qNonXDL = makeXDL(false, makeQuery(Occur.Should, qLeft, qRight))

            val qXdlLeft = makeNumericRangeQuery(fieldMinX, bbox.getMinX(), null, true, false)
            val qXdlRight = makeNumericRangeQuery(fieldMaxX, null, bbox.getMaxX(), false, true)
            val qXDL = makeXDL(true, makeQuery(Occur.Must, qXdlLeft, qXdlRight))
            makeQuery(Occur.Should, qNonXDL, qXDL)
        }

        return makeQuery(Occur.Must, xConditions, yConditions)
    }

    private fun makeQuery(occur: Occur, vararg queries: Query?): BooleanQuery =
        BooleanQuery(queries.filterNotNull().map { BooleanClause(it, occur) })

    private fun makeXDL(crossedDateLine: Boolean): Query =
        TermQuery(fieldXdl, if (crossedDateLine) "T" else "F")

    private fun makeXDL(crossedDateLine: Boolean, query: Query): Query {
        if (!ctx.isGeo()) return query
        return BooleanQuery(
            listOf(
                BooleanClause(makeXDL(crossedDateLine), Occur.Must),
                BooleanClause(query, Occur.Must),
            ),
        )
    }

    private fun makeNumberTermQuery(field: String, number: Double): Query {
        if (!hasPointVals) throw UnsupportedOperationException("An index is required for this operation.")
        return DoubleRangeQuery.newExactQuery(field, number)
    }

    private fun makeNumericRangeQuery(
        fieldName: String,
        minVal: Double?,
        maxVal: Double?,
        minInclusive: Boolean,
        maxInclusive: Boolean,
    ): Query {
        if (!hasPointVals) throw UnsupportedOperationException("An index is required for this operation.")
        var lo = minVal ?: Double.NEGATIVE_INFINITY
        var hi = maxVal ?: Double.POSITIVE_INFINITY
        if (!minInclusive) lo = lo.kuceneNextUp()
        if (!maxInclusive) hi = hi.kuceneNextDown()
        return DoubleRangeQuery(fieldName, lo, hi)
    }

    public companion object {
        /** Suffix appended to field prefix for western/minimum X bound. */
        public const val SUFFIX_MINX: String = "__minX"

        /** Suffix appended to field prefix for eastern/maximum X bound. */
        public const val SUFFIX_MAXX: String = "__maxX"

        /** Suffix appended to field prefix for southern/minimum Y bound. */
        public const val SUFFIX_MINY: String = "__minY"

        /** Suffix appended to field prefix for northern/maximum Y bound. */
        public const val SUFFIX_MAXY: String = "__maxY"

        /** Suffix appended to field prefix for antimeridian flag (`T`/`F`). */
        public const val SUFFIX_XDL: String = "__xdl"

        /** Creates a [BBoxStrategy] configured with default point values and doc values. */
        public fun newInstance(ctx: SpatialContext, fieldNamePrefix: String): BBoxStrategy =
            BBoxStrategy(ctx, fieldNamePrefix, SpatialFieldOptions.DEFAULT)
    }
}

/**
 * Reconstructs each document's indexed [Rectangle] from [BBoxStrategy]'s four numeric DocValues
 * columns, matching Apache Lucene's `org.apache.lucene.spatial.bbox.BBoxValueSource`.
 */
public class BBoxValueSource(
    public val strategy: BBoxStrategy,
) : ShapeValuesSource() {
    override fun getValues(ctx: LeafReaderContext): ShapeValues {
        val reader = ctx.reader
        val minX: NumericDocValues? = reader.numericDocValues(strategy.fieldMinX)
        val minY: NumericDocValues? = reader.numericDocValues(strategy.fieldMinY)
        val maxX: NumericDocValues? = reader.numericDocValues(strategy.fieldMaxX)
        val maxY: NumericDocValues? = reader.numericDocValues(strategy.fieldMaxY)
        val rect = strategy.getSpatialContext().getShapeFactory().rect(0.0, 0.0, 0.0, 0.0)

        return object : ShapeValues() {
            override fun advanceExact(doc: Int): Boolean =
                minX != null &&
                    minY != null &&
                    maxX != null &&
                    maxY != null &&
                    minX.advanceExact(doc) &&
                    minY.advanceExact(doc) &&
                    maxX.advanceExact(doc) &&
                    maxY.advanceExact(doc)

            override fun value(): Shape {
                rect.reset(
                    Double.fromBits(minX!!.longValue()),
                    Double.fromBits(maxX!!.longValue()),
                    Double.fromBits(minY!!.longValue()),
                    Double.fromBits(maxY!!.longValue()),
                )
                return rect
            }
        }
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is BBoxValueSource && strategy == other.strategy)

    override fun hashCode(): Int = strategy.hashCode()
}

/**
 * Abstract base [ValueSource] scoring documents based on similarity between an indexed bounding
 * [Rectangle] and a query target, matching Apache Lucene's `BBoxSimilarityValueSource`.
 */
public abstract class BBoxSimilarityValueSource(
    public val bboxValueSource: ShapeValuesSource,
) : ValueSource() {
    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val shapeValues = bboxValueSource.getValues(readerContext)
        return object : DoubleDocValues(this) {
            override fun exists(doc: Int): Boolean = shapeValues.advanceExact(doc)

            override fun doubleVal(doc: Int): Double {
                if (!shapeValues.advanceExact(doc)) return 0.0
                return score(shapeValues.value() as Rectangle)
            }
        }
    }

    /** Computes similarity score for [target] bounding box. */
    protected abstract fun score(target: Rectangle): Double

    /** Short description of the similarity parameters for [description]. */
    protected abstract fun similarityDescription(): String

    override fun description(): String =
        "${this::class.simpleName}($bboxValueSource,${similarityDescription()})"

    override fun equals(other: Any?): Boolean =
        this === other || (other is BBoxSimilarityValueSource && this::class == other::class && bboxValueSource == other.bboxValueSource)

    override fun hashCode(): Int = 31 * this::class.hashCode() + bboxValueSource.hashCode()
}

/**
 * Bounding-box overlap ratio relevancy scorer balancing query overlap (`queryTargetProportion`) and
 * target overlap (`1 - queryTargetProportion`), matching Apache Lucene's
 * `org.apache.lucene.spatial.bbox.BBoxOverlapRatioValueSource`.
 */
public class BBoxOverlapRatioValueSource(
    rectValueSource: ShapeValuesSource,
    private val isGeo: Boolean,
    private val queryExtent: Rectangle,
    private val queryTargetProportion: Double = 0.25,
    private val minSideLength: Double = 0.0,
) : BBoxSimilarityValueSource(rectValueSource) {
    init {
        require(queryTargetProportion in 0.0..1.0) {
            "queryTargetProportion must be >= 0 and <= 1"
        }
    }

    private val queryArea: Double = calcArea(queryExtent.getWidth(), queryExtent.getHeight())

    override fun similarityDescription(): String = "$queryExtent,$queryTargetProportion"

    override fun score(target: Rectangle): Double {
        val top = min(queryExtent.getMaxY(), target.getMaxY())
        val bottom = max(queryExtent.getMinY(), target.getMinY())
        val height = top - bottom
        if (height < 0.0) return 0.0

        var width = 0.0
        var a = queryExtent
        var b = target
        if (a.getCrossesDateLine() == b.getCrossesDateLine()) {
            val left = max(a.getMinX(), b.getMinX())
            val right = min(a.getMaxX(), b.getMaxX())
            if (!a.getCrossesDateLine()) {
                width = when {
                    left <= right -> right - left
                    isGeo &&
                        (abs(a.getMinX()) == 180.0 || abs(a.getMaxX()) == 180.0) &&
                        (abs(b.getMinX()) == 180.0 || abs(b.getMaxX()) == 180.0) -> 0.0
                    else -> return 0.0
                }
            } else {
                width = right - left + 360.0
            }
        } else {
            if (!a.getCrossesDateLine()) {
                a = target
                b = queryExtent
            }
            val qryWestLeft = max(a.getMinX(), b.getMinX())
            val qryWestRight = b.getMaxX()
            if (qryWestLeft < qryWestRight) width += qryWestRight - qryWestLeft

            val qryEastLeft = b.getMinX()
            val qryEastRight = min(a.getMaxX(), b.getMaxX())
            if (qryEastLeft < qryEastRight) width += qryEastRight - qryEastLeft

            if (qryWestLeft > qryWestRight && qryEastLeft > qryEastRight) return 0.0
        }

        val intersectionArea = calcArea(width, height)
        val queryRatio = when {
            queryArea > 0.0 -> intersectionArea / queryArea
            queryExtent.getHeight() > 0.0 -> height / queryExtent.getHeight()
            queryExtent.getWidth() > 0.0 -> width / queryExtent.getWidth()
            else -> if (queryExtent.relate(target).intersects()) 1.0 else 0.0
        }

        val targetArea = calcArea(target.getWidth(), target.getHeight())
        val targetRatio = when {
            targetArea > 0.0 -> intersectionArea / targetArea
            target.getHeight() > 0.0 -> height / target.getHeight()
            target.getWidth() > 0.0 -> width / target.getWidth()
            else -> if (target.relate(queryExtent).intersects()) 1.0 else 0.0
        }

        val queryFactor = queryRatio * queryTargetProportion
        val targetFactor = targetRatio * (1.0 - queryTargetProportion)
        return queryFactor + targetFactor
    }

    private fun calcArea(width: Double, height: Double): Double =
        max(minSideLength, width) * max(minSideLength, height)

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        other as BBoxOverlapRatioValueSource
        return minSideLength == other.minSideLength &&
            queryTargetProportion == other.queryTargetProportion &&
            queryExtent == other.queryExtent
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + queryExtent.hashCode()
        result = 31 * result + minSideLength.hashCode()
        result = 31 * result + queryTargetProportion.hashCode()
        return result
    }
}
