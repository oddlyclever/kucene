package com.oddlyclever.kucene.spatial.shape

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geometric shape abstraction matching Spatial4j's `Shape`.
 */
public interface Shape {
    /** Computes the topological relation of this shape relative to [other] (`this <rel> other`). */
    public fun relate(other: Shape): SpatialRelation

    /** Returns the tightest axis-aligned bounding [Rectangle] enclosing this shape. */
    public fun getBoundingBox(): Rectangle

    /** Returns `true` if this shape has non-zero 2D surface area. */
    public fun hasArea(): Boolean

    /** Computes the area of this shape under [ctx], or planar units if [ctx] is `null`. */
    public fun getArea(ctx: SpatialContext?): Double

    /** Returns the geometric center of this shape's bounding box. */
    public fun getCenter(): Point

    /** Returns a shape expanded by [distance] in all directions. */
    public fun getBuffered(distance: Double, ctx: SpatialContext): Shape

    /** Returns `true` if this shape represents no geometry at all. */
    public fun isEmpty(): Boolean

    /** Returns the [SpatialContext] that created or governs this shape. */
    public fun getContext(): SpatialContext
}

/** 2D coordinate point `(x, y)` (longitude, latitude in geo mode), matching Spatial4j's `Point`. */
public interface Point : Shape {
    /** Horizontal coordinate (longitude in geo mode). */
    public fun getX(): Double

    /** Vertical coordinate (latitude in geo mode). */
    public fun getY(): Double

    /** Mutates this point's coordinates when reused as a scratch object. */
    public fun reset(x: Double, y: Double)
}

/**
 * Axis-aligned bounding rectangle, supporting antimeridian crossing (`crossesDateLine`) when
 * governed by a geodesic [SpatialContext], matching Spatial4j's `Rectangle`.
 */
public interface Rectangle : Shape {
    /** Resets all bounds when reused as a scratch object. */
    public fun reset(minX: Double, maxX: Double, minY: Double, maxY: Double)

    /** Minimum X (west edge in geo mode). */
    public fun getMinX(): Double

    /** Maximum X (east edge in geo mode). */
    public fun getMaxX(): Double

    /** Minimum Y (south edge in geo mode). */
    public fun getMinY(): Double

    /** Maximum Y (north edge in geo mode). */
    public fun getMaxY(): Double

    /** Width across X, accounting for antimeridian wrap if [getCrossesDateLine] is `true`. */
    public fun getWidth(): Double

    /** Height across Y (`maxY - minY`). */
    public fun getHeight(): Double

    /** Returns `true` when `minX > maxX` across the antimeridian in geo mode. */
    public fun getCrossesDateLine(): Boolean

    /** Computes the relation between this rectangle and an arbitrary raw y/x interval. */
    public fun relateYRange(minY: Double, maxY: Double): SpatialRelation

    /** Computes the relation between this rectangle and an arbitrary raw x interval. */
    public fun relateXRange(minX: Double, maxX: Double): SpatialRelation
}

/** Circular region defined by a center [Point] and [getRadius], matching Spatial4j's `Circle`. */
public interface Circle : Shape {
    /** Resets center and radius when reused as a scratch object. */
    public fun reset(x: Double, y: Double, radiusDEG: Double)

    /** Returns the angular (geo) or planar radius. */
    public fun getRadius(): Double
}

/** Mutable [Point] implementation matching Spatial4j's `PointImpl`. */
public open class PointImpl(
    private var x: Double,
    private var y: Double,
    private val ctx: SpatialContext,
) : Point {
    override fun getX(): Double = x
    override fun getY(): Double = y
    override fun reset(x: Double, y: Double) {
        this.x = x
        this.y = y
    }

    override fun getContext(): SpatialContext = ctx
    override fun isEmpty(): Boolean = x.isNaN() || y.isNaN()
    override fun hasArea(): Boolean = false
    override fun getArea(ctx: SpatialContext?): Double = 0.0
    override fun getCenter(): Point = this
    override fun getBoundingBox(): Rectangle = ctx.getShapeFactory().rect(x, x, y, y)

    override fun getBuffered(distance: Double, ctx: SpatialContext): Shape =
        ctx.getShapeFactory().circle(this, distance)

    override fun relate(other: Shape): SpatialRelation = when {
        isEmpty() || other.isEmpty() -> SpatialRelation.DISJOINT
        other is Point -> if (this == other) SpatialRelation.CONTAINS else SpatialRelation.DISJOINT
        else -> other.relate(this).inverse()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Point) return false
        if (isEmpty() && other.isEmpty()) return true
        return x == other.getX() && y == other.getY()
    }

    override fun hashCode(): Int {
        if (isEmpty()) return 0
        var res = x.toBits().let { (it xor (it ushr 32)).toInt() }
        res = 31 * res + y.toBits().let { (it xor (it ushr 32)).toInt() }
        return res
    }

    override fun toString(): String = "Pt(x=$x,y=$y)"
}

/**
 * Axis-aligned [Rectangle] implementation supporting antimeridian wrap, matching Spatial4j's
 * `RectangleImpl`.
 */
public open class RectangleImpl(
    private var minX: Double,
    private var maxX: Double,
    private var minY: Double,
    private var maxY: Double,
    private val ctx: SpatialContext?,
) : Rectangle {
    override fun getMinX(): Double = minX
    override fun getMaxX(): Double = maxX
    override fun getMinY(): Double = minY
    override fun getMaxY(): Double = maxY

    override fun reset(minX: Double, maxX: Double, minY: Double, maxY: Double) {
        this.minX = minX
        this.maxX = maxX
        this.minY = minY
        this.maxY = maxY
    }

    override fun isEmpty(): Boolean = minX.isNaN() || maxX.isNaN() || minY.isNaN() || maxY.isNaN()

    override fun getCrossesDateLine(): Boolean = minX > maxX

    override fun getWidth(): Double {
        var w = maxX - minX
        if (w < 0.0) {
            w += 360.0
        }
        return w
    }

    override fun getHeight(): Double = maxY - minY

    override fun hasArea(): Boolean = maxX != minX && maxY != minY

    override fun getArea(ctx: SpatialContext?): Double =
        ctx?.getDistCalc()?.area(this) ?: (getWidth() * getHeight())

    override fun getBoundingBox(): Rectangle = this

    override fun getContext(): SpatialContext =
        ctx ?: throw UnsupportedOperationException("RectangleImpl created without SpatialContext")

    override fun getCenter(): Point {
        if (isEmpty()) return (ctx ?: SpatialContext.GEO).getShapeFactory().pointXY(Double.NaN, Double.NaN)
        val y = (minY + maxY) * 0.5
        var x = (minX + maxX) * 0.5
        if (minX > maxX) {
            x = DistanceUtils.normLonDEG(x + 180.0)
        }
        return (ctx ?: SpatialContext.GEO).getShapeFactory().pointXY(x, y)
    }

    override fun getBuffered(distance: Double, ctx: SpatialContext): Shape {
        val world = ctx.getWorldBounds()
        val newMinY = max(world.getMinY(), minY - distance)
        val newMaxY = min(world.getMaxY(), maxY + distance)
        if (!ctx.isGeo()) {
            return ctx.getShapeFactory().rect(
                max(world.getMinX(), minX - distance),
                min(world.getMaxX(), maxX + distance),
                newMinY,
                newMaxY,
            )
        }
        val latRad = DistanceUtils.toRadians(max(abs(minY), abs(maxY)))
        val lonExpand = DistanceUtils.calcLonDegreesAtLat(latRad, DistanceUtils.toRadians(distance))
        val newW = getWidth() + 2.0 * lonExpand
        if (newW >= 360.0) {
            return ctx.getShapeFactory().rect(-180.0, 180.0, newMinY, newMaxY)
        }
        return ctx.getShapeFactory().rect(
            DistanceUtils.normLonDEG(minX - lonExpand),
            DistanceUtils.normLonDEG(maxX + lonExpand),
            newMinY,
            newMaxY,
        )
    }

    override fun relateYRange(minY: Double, maxY: Double): SpatialRelation =
        relateRange(this.minY, this.maxY, minY, maxY)

    override fun relateXRange(minX: Double, maxX: Double): SpatialRelation {
        val yAxis: SpatialRelation
        val aCross = getCrossesDateLine()
        val bCross = minX > maxX
        if (aCross == bCross) {
            return if (!aCross) {
                relateRange(this.minX, this.maxX, minX, maxX)
            } else {
                // Both cross antimeridian: compare gap [maxX, minX] vs intersect of left+right wraps
                yAxis = relateRange(this.maxX, this.minX, maxX, minX)
                when {
                    this.minX <= minX && this.maxX >= maxX -> SpatialRelation.CONTAINS
                    this.minX >= minX && this.maxX <= maxX -> SpatialRelation.WITHIN
                    else -> if (yAxis == SpatialRelation.DISJOINT) SpatialRelation.INTERSECTS else SpatialRelation.INTERSECTS
                }
            }
        }
        return if (aCross) {
            // this crosses dateline (minX..180 U -180..maxX), other [minX..maxX] does not
            when {
                minX >= this.minX || maxX <= this.maxX -> SpatialRelation.CONTAINS
                maxX < this.minX && minX > this.maxX -> SpatialRelation.DISJOINT
                else -> SpatialRelation.INTERSECTS
            }
        } else {
            // other crosses dateline, this [this.minX..this.maxX] does not
            when {
                this.minX >= minX || this.maxX <= maxX -> SpatialRelation.WITHIN
                this.maxX < minX && this.minX > maxX -> SpatialRelation.DISJOINT
                else -> SpatialRelation.INTERSECTS
            }
        }
    }

    override fun relate(other: Shape): SpatialRelation {
        if (isEmpty() || other.isEmpty()) return SpatialRelation.DISJOINT
        return when (other) {
            is Point -> relatePoint(other)
            is Rectangle -> relateRectangle(other)
            else -> other.relate(this).inverse()
        }
    }

    private fun relatePoint(pt: Point): SpatialRelation {
        val x = pt.getX()
        val y = pt.getY()
        if (y !in minY..maxY) return SpatialRelation.DISJOINT
        val insideX = if (getCrossesDateLine()) (x >= minX || x <= maxX) else (x in minX..maxX)
        return if (insideX) SpatialRelation.CONTAINS else SpatialRelation.DISJOINT
    }

    private fun relateRectangle(rect: Rectangle): SpatialRelation {
        val yRel = relateYRange(rect.getMinY(), rect.getMaxY())
        if (yRel == SpatialRelation.DISJOINT) return SpatialRelation.DISJOINT
        val xRel = relateXRange(rect.getMinX(), rect.getMaxX())
        if (xRel == SpatialRelation.DISJOINT) return SpatialRelation.DISJOINT
        if (xRel == yRel) return xRel
        if (rect.getMinX() == rect.getMaxX() && rect.getMinY() == rect.getMaxY()) {
            // Point-like rectangle
            return if (xRel != SpatialRelation.DISJOINT && yRel != SpatialRelation.DISJOINT) {
                if (this == rect) SpatialRelation.CONTAINS else SpatialRelation.CONTAINS
            } else {
                SpatialRelation.DISJOINT
            }
        }
        return SpatialRelation.INTERSECTS
    }

    private fun relateRange(aMin: Double, aMax: Double, bMin: Double, bMax: Double): SpatialRelation {
        if (bMin > aMax || bMax < aMin) return SpatialRelation.DISJOINT
        if (bMin >= aMin && bMax <= aMax) return SpatialRelation.CONTAINS
        if (aMin >= bMin && aMax <= bMax) return SpatialRelation.WITHIN
        return SpatialRelation.INTERSECTS
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Rectangle) return false
        if (isEmpty() && other.isEmpty()) return true
        return minX == other.getMinX() &&
            maxX == other.getMaxX() &&
            minY == other.getMinY() &&
            maxY == other.getMaxY()
    }

    override fun hashCode(): Int {
        if (isEmpty()) return 0
        var h = minX.toBits().let { (it xor (it ushr 32)).toInt() }
        h = 31 * h + maxX.toBits().let { (it xor (it ushr 32)).toInt() }
        h = 31 * h + minY.toBits().let { (it xor (it ushr 32)).toInt() }
        h = 31 * h + maxY.toBits().let { (it xor (it ushr 32)).toInt() }
        return h
    }

    override fun toString(): String = "Rect(minX=$minX,maxX=$maxX,minY=$minY,maxY=$maxY)"
}

/** Euclidean / spherical circle implementation matching Spatial4j's `CircleImpl` / `GeoCircle`. */
public open class CircleImpl(
    protected var point: Point,
    protected var radiusDEG: Double,
    protected val ctx: SpatialContext,
) : Circle {
    protected var enclosingBox: Rectangle? = null

    init {
        reset(point.getX(), point.getY(), radiusDEG)
    }

    override fun getRadius(): Double = radiusDEG
    override fun getCenter(): Point = point
    override fun getContext(): SpatialContext = ctx
    override fun isEmpty(): Boolean = point.isEmpty()
    override fun hasArea(): Boolean = radiusDEG > 0.0
    override fun getArea(ctx: SpatialContext?): Double =
        (ctx ?: this.ctx).getDistCalc().area(this)

    override fun reset(x: Double, y: Double, radiusDEG: Double) {
        require(!radiusDEG.isNaN() && radiusDEG >= 0.0) { "radius must be >= 0, got $radiusDEG" }
        point.reset(x, y)
        this.radiusDEG = radiusDEG
        enclosingBox = null
    }

    override fun getBoundingBox(): Rectangle {
        var box = enclosingBox
        if (box == null) {
            box = calcBoundingBox()
            enclosingBox = box
        }
        return box
    }

    protected open fun calcBoundingBox(): Rectangle =
        ctx.getDistCalc().calcBoxByDistFromPt(point, radiusDEG, ctx, null)

    override fun getBuffered(distance: Double, ctx: SpatialContext): Shape =
        ctx.getShapeFactory().circle(point, radiusDEG + distance)

    override fun relate(other: Shape): SpatialRelation {
        if (isEmpty() || other.isEmpty()) return SpatialRelation.DISJOINT
        return when (other) {
            is Point -> if (contains(other.getX(), other.getY())) SpatialRelation.CONTAINS else SpatialRelation.DISJOINT
            is Rectangle -> relateRectangle(other)
            is Circle -> relateCircle(other)
            else -> other.relate(this).inverse()
        }
    }

    protected open fun contains(x: Double, y: Double): Boolean =
        ctx.getDistCalc().within(point, x, y, radiusDEG)

    protected open fun relateRectangle(r: Rectangle): SpatialRelation {
        val bboxRel = getBoundingBox().relate(r)
        if (bboxRel == SpatialRelation.DISJOINT) return SpatialRelation.DISJOINT
        if (!ctx.isGeo()) {
            return relateCartesianRectangle(r)
        }
        return relateGeoRectangle(r)
    }

    private fun relateCartesianRectangle(r: Rectangle): SpatialRelation {
        // Check if circle is inside rectangle
        val rMinX = r.getMinX()
        val rMaxX = r.getMaxX()
        val rMinY = r.getMinY()
        val rMaxY = r.getMaxY()
        val box = getBoundingBox()
        if (box.relate(r) == SpatialRelation.WITHIN) return SpatialRelation.WITHIN

        val cx = point.getX()
        val cy = point.getY()
        val corners = numCornersInside(r)
        if (corners == 4) return SpatialRelation.CONTAINS
        if (corners > 0) return SpatialRelation.INTERSECTS

        // Check closest point on rectangle to circle center
        val nearX = cx.coerceIn(rMinX, rMaxX)
        val nearY = cy.coerceIn(rMinY, rMaxY)
        return if (contains(nearX, nearY)) SpatialRelation.INTERSECTS else SpatialRelation.DISJOINT
    }

    private fun relateGeoRectangle(r: Rectangle): SpatialRelation {
        // Quick corner & closest-edge test matching Spatial4j GeoCircle logic for lat/lon rectangles
        val corners = numCornersInside(r)
        if (corners == 4) {
            // Whole rectangle corners inside circle; handle wide longitude spans across poles/antipodes
            return if (r.getWidth() < 180.0) SpatialRelation.CONTAINS else {
                // Check midpoint along bottom/top edges as safeguard
                val midX = r.getCenter().getX()
                if (contains(midX, r.getMinY()) && contains(midX, r.getMaxY())) {
                    SpatialRelation.CONTAINS
                } else {
                    SpatialRelation.INTERSECTS
                }
            }
        }
        if (corners > 0) return SpatialRelation.INTERSECTS

        // Check if circle lies strictly within rectangle
        val box = getBoundingBox()
        if (r.relate(box) == SpatialRelation.CONTAINS) return SpatialRelation.WITHIN

        // Closest point on rectangle (handling dateline wrap if needed)
        val closestY = point.getY().coerceIn(r.getMinY(), r.getMaxY())
        val closestX = if (!r.getCrossesDateLine()) {
            point.getX().coerceIn(r.getMinX(), r.getMaxX())
        } else {
            val px = point.getX()
            if (px >= r.getMinX() || px <= r.getMaxX()) {
                px
            } else {
                val distWest = abs(DistanceUtils.normLonDEG(px - r.getMinX()))
                val distEast = abs(DistanceUtils.normLonDEG(px - r.getMaxX()))
                if (distWest <= distEast) r.getMinX() else r.getMaxX()
            }
        }
        return if (contains(closestX, closestY)) SpatialRelation.INTERSECTS else SpatialRelation.DISJOINT
    }

    private fun numCornersInside(r: Rectangle): Int {
        var count = 0
        if (contains(r.getMinX(), r.getMinY())) count++
        if (contains(r.getMinX(), r.getMaxY())) count++
        if (contains(r.getMaxX(), r.getMinY())) count++
        if (contains(r.getMaxX(), r.getMaxY())) count++
        return count
    }

    private fun relateCircle(other: Circle): SpatialRelation {
        val d = ctx.getDistCalc().distance(point, other.getCenter())
        val r1 = radiusDEG
        val r2 = other.getRadius()
        return when {
            d > r1 + r2 -> SpatialRelation.DISJOINT
            d + r2 <= r1 -> SpatialRelation.CONTAINS
            d + r1 <= r2 -> SpatialRelation.WITHIN
            else -> SpatialRelation.INTERSECTS
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Circle) return false
        return point == other.getCenter() && radiusDEG == other.getRadius()
    }

    override fun hashCode(): Int = 31 * point.hashCode() + radiusDEG.toBits().let { (it xor (it ushr 32)).toInt() }

    override fun toString(): String = "Circle($point d=${radiusDEG}°)"
}

/**
 * Composite collection of [Shape] instances behaving as their union, matching Spatial4j's
 * `ShapeCollection`.
 */
public open class ShapeCollection<S : Shape>(
    public val shapes: List<S>,
    private val ctx: SpatialContext,
) : Shape {
    private val bbox: Rectangle = computeBBox()

    private fun computeBBox(): Rectangle {
        if (shapes.isEmpty()) return ctx.getShapeFactory().rect(Double.NaN, Double.NaN, Double.NaN, Double.NaN)
        var minX = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        for (s in shapes) {
            if (s.isEmpty()) continue
            val b = s.getBoundingBox()
            minX = min(minX, b.getMinX())
            maxX = max(maxX, b.getMaxX())
            minY = min(minY, b.getMinY())
            maxY = max(maxY, b.getMaxY())
        }
        return if (minX.isInfinite()) {
            ctx.getShapeFactory().rect(Double.NaN, Double.NaN, Double.NaN, Double.NaN)
        } else {
            ctx.getShapeFactory().rect(minX, maxX, minY, maxY)
        }
    }

    /** Number of component shapes in this collection. */
    public fun size(): Int = shapes.size

    /** Component shape at [index]. */
    public operator fun get(index: Int): S = shapes[index]

    override fun getBoundingBox(): Rectangle = bbox
    override fun getContext(): SpatialContext = ctx
    override fun isEmpty(): Boolean = shapes.all { it.isEmpty() }
    override fun hasArea(): Boolean = shapes.any { it.hasArea() }
    override fun getArea(ctx: SpatialContext?): Double = shapes.sumOf { it.getArea(ctx) }
    override fun getCenter(): Point = bbox.getCenter()
    override fun getBuffered(distance: Double, ctx: SpatialContext): Shape =
        ShapeCollection(shapes.map { it.getBuffered(distance, ctx) }, ctx)

    override fun relate(other: Shape): SpatialRelation {
        if (isEmpty() || other.isEmpty()) return SpatialRelation.DISJOINT
        val bboxRel = bbox.relate(other)
        if (bboxRel == SpatialRelation.DISJOINT) return SpatialRelation.DISJOINT
        var allWithin = true
        var anyDisjoint = false
        var anyNonDisjoint = false
        for (s in shapes) {
            val rel = s.relate(other)
            if (rel == SpatialRelation.CONTAINS) return SpatialRelation.CONTAINS
            if (rel != SpatialRelation.DISJOINT) anyNonDisjoint = true else anyDisjoint = true
            if (rel != SpatialRelation.WITHIN) allWithin = false
        }
        return when {
            !anyNonDisjoint -> SpatialRelation.DISJOINT
            allWithin && !anyDisjoint -> SpatialRelation.WITHIN
            else -> SpatialRelation.INTERSECTS
        }
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is ShapeCollection<*> && shapes == other.shapes)

    override fun hashCode(): Int = shapes.hashCode()
    override fun toString(): String = "ShapeCollection(${shapes.size} shapes)"
}

/** Factory creating [Shape] instances validated and normalized against a [SpatialContext]. */
public interface ShapeFactory {
    /** Owning [SpatialContext]. */
    public fun getSpatialContext(): SpatialContext

    /** Normalizes [x] into valid world longitude if wrapping is enabled. */
    public fun normX(x: Double): Double

    /** Normalizes [y]. */
    public fun normY(y: Double): Double

    /** Validates [x] against world bounds, throwing [InvalidShapeException] if out of bounds. */
    public fun verifyX(x: Double)

    /** Validates [y] against world bounds, throwing [InvalidShapeException] if out of bounds. */
    public fun verifyY(y: Double)

    /** Creates a 2D [Point] at `(x, y)`. */
    public fun pointXY(x: Double, y: Double): Point

    /** Creates an axis-aligned [Rectangle] spanning `[minX..maxX, minY..maxY]`. */
    public fun rect(minX: Double, maxX: Double, minY: Double, maxY: Double): Rectangle

    /** Creates an axis-aligned [Rectangle] spanning [lowerLeft] and [upperRight]. */
    public fun rect(lowerLeft: Point, upperRight: Point): Rectangle =
        rect(lowerLeft.getX(), upperRight.getX(), lowerLeft.getY(), upperRight.getY())

    /** Creates a [Circle] centered at `(x, y)` with [distance] radius. */
    public fun circle(x: Double, y: Double, distance: Double): Circle

    /** Creates a [Circle] centered at [point] with [distance] radius. */
    public fun circle(point: Point, distance: Double): Circle

    /** Creates a [ShapeCollection] wrapping [shapes]. */
    public fun <S : Shape> multiShape(shapes: List<S>): ShapeCollection<S> =
        ShapeCollection(shapes, getSpatialContext())
}

/** Default pure-Kotlin [ShapeFactory] implementation matching Spatial4j's `ShapeFactoryImpl`. */
public open class ShapeFactoryImpl(
    private val ctx: SpatialContext,
    public val normWrapLongitude: Boolean,
) : ShapeFactory {
    override fun getSpatialContext(): SpatialContext = ctx

    override fun normX(x: Double): Double =
        if (normWrapLongitude && ctx.isGeo()) DistanceUtils.normLonDEG(x) else x

    override fun normY(y: Double): Double = y

    override fun verifyX(x: Double) {
        val wb = ctx.getWorldBounds()
        if (x < wb.getMinX() || x > wb.getMaxX()) {
            throw InvalidShapeException("X coordinate $x is out of world bounds [${wb.getMinX()}, ${wb.getMaxX()}]")
        }
    }

    override fun verifyY(y: Double) {
        val wb = ctx.getWorldBounds()
        if (y < wb.getMinY() || y > wb.getMaxY()) {
            throw InvalidShapeException("Y coordinate $y is out of world bounds [${wb.getMinY()}, ${wb.getMaxY()}]")
        }
    }

    override fun pointXY(x: Double, y: Double): Point {
        if (x.isNaN() && y.isNaN()) return PointImpl(Double.NaN, Double.NaN, ctx)
        val nx = normX(x)
        val ny = normY(y)
        verifyX(nx)
        verifyY(ny)
        return PointImpl(nx, ny, ctx)
    }

    override fun rect(minX: Double, maxX: Double, minY: Double, maxY: Double): Rectangle {
        if (minX.isNaN() || maxX.isNaN() || minY.isNaN() || maxY.isNaN()) {
            return RectangleImpl(Double.NaN, Double.NaN, Double.NaN, Double.NaN, ctx)
        }
        val nMinX = normX(minX)
        val nMaxX = normX(maxX)
        val nMinY = normY(minY)
        val nMaxY = normY(maxY)
        verifyX(nMinX)
        verifyX(nMaxX)
        verifyY(nMinY)
        verifyY(nMaxY)
        if (nMinY > nMaxY) {
            throw InvalidShapeException("minY ($nMinY) > maxY ($nMaxY)")
        }
        if (!ctx.isGeo() && nMinX > nMaxX) {
            throw InvalidShapeException("minX ($nMinX) > maxX ($nMaxX) in non-geo rectangle")
        }
        return RectangleImpl(nMinX, nMaxX, nMinY, nMaxY, ctx)
    }

    override fun circle(x: Double, y: Double, distance: Double): Circle =
        circle(pointXY(x, y), distance)

    override fun circle(point: Point, distance: Double): Circle =
        CircleImpl(PointImpl(point.getX(), point.getY(), ctx), distance, ctx)
}
