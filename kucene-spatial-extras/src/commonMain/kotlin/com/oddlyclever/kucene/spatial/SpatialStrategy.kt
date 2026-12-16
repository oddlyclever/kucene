package com.oddlyclever.kucene.spatial

import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.Field
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.spatial.query.SpatialArgs
import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import com.oddlyclever.kucene.spatial.util.ReciprocalDoubleValuesSource
import com.oddlyclever.kucene.store.index.LeafReaderContext

/**
 * Per-segment iterator yielding indexed [Shape] instances by segment-local document ID, matching
 * Apache Lucene's `org.apache.lucene.spatial.ShapeValues`.
 */
public abstract class ShapeValues {
    /** Advances to segment-local [doc], returning `true` if the document has a shape value. */
    public abstract fun advanceExact(doc: Int): Boolean

    /** Returns the [Shape] at the current positioned document. */
    public abstract fun value(): Shape
}

/**
 * Factory opening per-segment [ShapeValues] cursors, matching Apache Lucene's
 * `org.apache.lucene.spatial.ShapeValuesSource`.
 */
public abstract class ShapeValuesSource {
    /** Opens a [ShapeValues] iterator for leaf segment [ctx]. */
    public abstract fun getValues(ctx: LeafReaderContext): ShapeValues

    /** Returns `true` if segment results depend only on segment contents and can be cached. */
    public open fun isCacheable(ctx: LeafReaderContext): Boolean = true

    abstract override fun equals(other: Any?): Boolean

    abstract override fun hashCode(): Int
}

/**
 * Configuration options controlling how scalar/coordinate strategies index fields on a
 * [com.oddlyclever.kucene.Document].
 */
public data class SpatialFieldOptions(
    public val stored: Boolean = false,
    public val docValues: Boolean = true,
    public val pointValues: Boolean = true,
) {
    public companion object {
        /** Default options: BKD point values and numeric doc values enabled, not stored. */
        public val DEFAULT: SpatialFieldOptions = SpatialFieldOptions()
    }
}

/**
 * Encapsulates an indexing and search strategy for [Shape] values under a [SpatialContext],
 * matching Apache Lucene's `org.apache.lucene.spatial.SpatialStrategy`.
 */
public abstract class SpatialStrategy(
    protected val ctx: SpatialContext,
    private val fieldName: String,
) {
    init {
        require(fieldName.isNotEmpty()) { "fieldName is required" }
    }

    /** Returns the [SpatialContext] governing shapes and distance metrics for this strategy. */
    public fun getSpatialContext(): SpatialContext = ctx

    /** Returns the primary field name or prefix managed by this strategy. */
    public fun getFieldName(): String = fieldName

    /** Returns the indexable [Field]s representing [shape] for addition to a document. */
    public abstract fun createIndexableFields(shape: Shape): Array<Field>

    /** Returns a distance value source in degrees/context units from [queryPoint]. */
    public fun makeDistanceValueSource(queryPoint: Point): DoubleValuesSource =
        makeDistanceValueSource(queryPoint, 1.0)

    /**
     * Returns a [DoubleValuesSource] measuring distance from each document's indexed shape center
     * to [queryPoint], scaled by [multiplier].
     */
    public abstract fun makeDistanceValueSource(
        queryPoint: Point,
        multiplier: Double,
    ): DoubleValuesSource

    /** Builds a constant-scoring [Query] matching [args]. */
    public abstract fun makeQuery(args: SpatialArgs): Query

    /**
     * Returns an inverse-distance relevancy source (`k / (d + k)`), scoring `1.0` at
     * [queryShape]'s center and falling toward `0.0` outward.
     */
    public fun makeRecipDistanceValueSource(queryShape: Shape): DoubleValuesSource {
        val bbox = queryShape.getBoundingBox()
        val diagonalDist = ctx.getDistCalc().distance(
            ctx.getShapeFactory().pointXY(bbox.getMinX(), bbox.getMinY()),
            bbox.getMaxX(),
            bbox.getMaxY(),
        )
        val distToEdge = diagonalDist * 0.5
        val c = distToEdge.toFloat() * 0.1f
        val distance = makeDistanceValueSource(queryShape.getCenter(), 1.0)
        return ReciprocalDoubleValuesSource(c.toDouble(), distance).asDoubleValuesSource()
    }

    override fun toString(): String = "${this::class.simpleName} field:$fieldName ctx=$ctx"
}
