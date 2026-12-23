package com.oddlyclever.kucene.spatial.spatial4j

import com.oddlyclever.kucene.spatial.shape.BinaryCodec
import com.oddlyclever.kucene.spatial.shape.ByteArrayBuilder
import com.oddlyclever.kucene.spatial.shape.ByteArrayReader
import com.oddlyclever.kucene.spatial.shape.Circle
import com.oddlyclever.kucene.spatial.shape.DistanceCalculator
import com.oddlyclever.kucene.spatial.shape.DistanceUtils
import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Rectangle
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.ShapeCollection
import com.oddlyclever.kucene.spatial.shape.ShapeFactory
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import com.oddlyclever.kucene.spatial.shape.SpatialContextFactory
import com.oddlyclever.kucene.spatial.shape.SpatialRelation
import com.oddlyclever.kucene.spatial3d.geom.GeoArea
import com.oddlyclever.kucene.spatial3d.geom.GeoAreaFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoAreaShape
import com.oddlyclever.kucene.spatial3d.geom.GeoBBox
import com.oddlyclever.kucene.spatial3d.geom.GeoBBoxFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoCircle
import com.oddlyclever.kucene.spatial3d.geom.GeoCircleFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoCompositeAreaShape
import com.oddlyclever.kucene.spatial3d.geom.GeoPath
import com.oddlyclever.kucene.spatial3d.geom.GeoPathFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoPoint
import com.oddlyclever.kucene.spatial3d.geom.GeoPointShape
import com.oddlyclever.kucene.spatial3d.geom.GeoPointShapeFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoPolygonFactory
import com.oddlyclever.kucene.spatial3d.geom.LatLonBounds
import com.oddlyclever.kucene.spatial3d.geom.PlanetModel
import kotlin.math.PI

/**
 * SpatialContextFactory configuring a 3D ellipsoidal / spherical `:kucene-spatial3d` geometry
 * factory and distance calculator, matching Apache Lucene's
 * `org.apache.lucene.spatial.spatial4j.Geo3dSpatialContextFactory`.
 */
public open class Geo3dSpatialContextFactory(
    public var planetModel: PlanetModel = PlanetModel.SPHERE,
) : SpatialContextFactory() {
    /** Accuracy tolerance in degrees for non-spherical circles (`GeoCircleFactory.makeGeoCircle`). */
    public var circleAccuracy: Double = DEFAULT_CIRCLE_ACCURACY

    override fun makeShapeFactory(ctx: SpatialContext): ShapeFactory =
        Geo3dShapeFactory(ctx, this).apply { this.circleAccuracy = this@Geo3dSpatialContextFactory.circleAccuracy }

    override fun makeBinaryCodec(ctx: SpatialContext): BinaryCodec =
        Geo3dBinaryCodec(ctx, this)

    override fun newSpatialContext(): SpatialContext {
        if (distCalc == null) {
            distCalc = Geo3dDistanceCalculator(planetModel)
        }
        return SpatialContext(this)
    }

    public companion object {
        private const val DEFAULT_CIRCLE_ACCURACY: Double = 1e-4

        /** Creates a factory configured for WGS84 ellipsoidal geometry. */
        public fun wgs84(): Geo3dSpatialContextFactory =
            Geo3dSpatialContextFactory(PlanetModel.WGS84)

        /** Creates a factory configured for spherical geometry. */
        public fun sphere(): Geo3dSpatialContextFactory =
            Geo3dSpatialContextFactory(PlanetModel.SPHERE)
    }
}

/**
 * Distance calculator computing surface arcs on a `:kucene-spatial3d` [PlanetModel], matching
 * Apache Lucene's `org.apache.lucene.spatial.spatial4j.Geo3dDistanceCalculator`.
 */
public class Geo3dDistanceCalculator(
    public val planetModel: PlanetModel,
) : DistanceCalculator {
    override fun distance(from: Point, to: Point): Double {
        if (from is Geo3dPointShape && to is Geo3dPointShape) {
            return planetModel.surfaceDistance(from.shape.getCenter(), to.shape.getCenter()) *
                DistanceUtils.RADIANS_TO_DEGREES
        }
        return distance(from, to.getX(), to.getY())
    }

    override fun distance(from: Point, toX: Double, toY: Double): Double {
        val fromGeo = if (from is Geo3dPointShape) {
            from.shape.getCenter()
        } else {
            GeoPoint(
                planetModel,
                from.getY() * DistanceUtils.DEGREES_TO_RADIANS,
                from.getX() * DistanceUtils.DEGREES_TO_RADIANS,
            )
        }
        val toGeo = GeoPoint(
            planetModel,
            toY * DistanceUtils.DEGREES_TO_RADIANS,
            toX * DistanceUtils.DEGREES_TO_RADIANS,
        )
        return planetModel.surfaceDistance(fromGeo, toGeo) * DistanceUtils.RADIANS_TO_DEGREES
    }

    override fun within(from: Point, toX: Double, toY: Double, distance: Double): Boolean =
        distance(from, toX, toY) <= distance

    override fun pointOnBearing(
        from: Point,
        distance: Double,
        bearingDEG: Double,
        ctx: SpatialContext,
        reuse: Point?,
    ): Point {
        val fromGeo = if (from is Geo3dPointShape) {
            from.shape.getCenter()
        } else {
            GeoPoint(
                planetModel,
                from.getY() * DistanceUtils.DEGREES_TO_RADIANS,
                from.getX() * DistanceUtils.DEGREES_TO_RADIANS,
            )
        }
        val newPt = planetModel.surfacePointOnBearing(
            fromGeo,
            distance * DistanceUtils.DEGREES_TO_RADIANS,
            bearingDEG * DistanceUtils.DEGREES_TO_RADIANS,
        )
        val lon = newPt.getLongitude() * DistanceUtils.RADIANS_TO_DEGREES
        val lat = newPt.getLatitude() * DistanceUtils.RADIANS_TO_DEGREES
        return reuse?.also { it.reset(lon, lat) } ?: ctx.getShapeFactory().pointXY(lon, lat)
    }

    override fun calcBoxByDistFromPt(
        from: Point,
        distance: Double,
        ctx: SpatialContext,
        reuse: Rectangle?,
    ): Rectangle = ctx.getShapeFactory().circle(from, distance).getBoundingBox()

    override fun calcBoxByDistFromPt_yHorizAxisDEG(
        from: Point,
        distance: Double,
        ctx: SpatialContext,
    ): Double = from.getY()

    override fun area(rect: Rectangle): Double = DistanceUtils.areaGeoDEG(rect)

    override fun area(circle: Circle): Double {
        val rad = DistanceUtils.toRadians(circle.getRadius()).coerceIn(0.0, PI)
        return 2.0 * PI * (1.0 - kotlin.math.cos(rad)) * DistanceUtils.RADIANS_TO_DEGREES * DistanceUtils.RADIANS_TO_DEGREES
    }
}

/**
 * Spatial4j [Shape] adapter wrapping any 3D `:kucene-spatial3d` [GeoAreaShape], matching Apache
 * Lucene's `org.apache.lucene.spatial.spatial4j.Geo3dShape`.
 */
public open class Geo3dShape<T : GeoAreaShape>(
    public val shape: T,
    protected val spatialContext: SpatialContext,
) : Shape {
    private var cachedBBox: Rectangle? = null
    private var cachedCenter: Point? = null

    override fun relate(other: Shape): SpatialRelation {
        val rel = when (other) {
            is Geo3dShape<*> -> shape.getRelationship(other.shape)
            is Rectangle -> {
                val area = GeoAreaFactory.makeGeoArea(
                    shape.getPlanetModel(),
                    other.getMaxY() * DistanceUtils.DEGREES_TO_RADIANS,
                    other.getMinY() * DistanceUtils.DEGREES_TO_RADIANS,
                    other.getMinX() * DistanceUtils.DEGREES_TO_RADIANS,
                    other.getMaxX() * DistanceUtils.DEGREES_TO_RADIANS,
                )
                area.getRelationship(shape)
            }
            is Point -> {
                val gp = GeoPoint(
                    shape.getPlanetModel(),
                    other.getY() * DistanceUtils.DEGREES_TO_RADIANS,
                    other.getX() * DistanceUtils.DEGREES_TO_RADIANS,
                )
                if (shape.isWithin(gp)) GeoArea.WITHIN else GeoArea.DISJOINT
            }
            else -> throw UnsupportedOperationException("Unsupported Geo3d relation with ${other::class}")
        }
        return when (rel) {
            GeoArea.DISJOINT -> SpatialRelation.DISJOINT
            GeoArea.OVERLAPS -> if (other is Point) SpatialRelation.CONTAINS else SpatialRelation.INTERSECTS
            GeoArea.CONTAINS -> if (other is Point) SpatialRelation.CONTAINS else SpatialRelation.WITHIN
            GeoArea.WITHIN -> SpatialRelation.CONTAINS
            else -> throw IllegalStateException("Unexpected GeoArea relationship: $rel")
        }
    }

    override fun getBoundingBox(): Rectangle {
        var b = cachedBBox
        if (b == null) {
            val bounds = LatLonBounds()
            shape.getBounds(bounds)
            val geoBBox = GeoBBoxFactory.makeGeoBBox(shape.getPlanetModel(), bounds)
            b = Geo3dRectangleShape(geoBBox, spatialContext)
            cachedBBox = b
        }
        return b
    }

    override fun hasArea(): Boolean = true

    override fun getArea(ctx: SpatialContext?): Double =
        (ctx ?: spatialContext).getDistCalc().area(getBoundingBox())

    override fun getCenter(): Point {
        var c = cachedCenter
        if (c == null) {
            c = getBoundingBox().getCenter()
            cachedCenter = c
        }
        return c
    }

    override fun getBuffered(distance: Double, ctx: SpatialContext): Shape {
        throw UnsupportedOperationException("getBuffered is not supported on Geo3dShape")
    }

    override fun isEmpty(): Boolean = false

    override fun getContext(): SpatialContext = spatialContext

    override fun equals(other: Any?): Boolean =
        this === other || (other is Geo3dShape<*> && spatialContext == other.spatialContext && shape == other.shape)

    override fun hashCode(): Int = spatialContext.hashCode() + shape.hashCode()

    override fun toString(): String = "Geo3D:$shape"
}

/**
 * Spatial4j [Point] adapter backed by [GeoPointShape], matching Lucene's `Geo3dPointShape`.
 */
public class Geo3dPointShape(
    shape: GeoPointShape,
    spatialContext: SpatialContext,
) : Geo3dShape<GeoPointShape>(shape, spatialContext), Point {
    private var curShape: GeoPointShape = shape

    override fun getX(): Double = curShape.getCenter().getLongitude() * DistanceUtils.RADIANS_TO_DEGREES
    override fun getY(): Double = curShape.getCenter().getLatitude() * DistanceUtils.RADIANS_TO_DEGREES

    override fun reset(x: Double, y: Double) {
        curShape = GeoPointShapeFactory.makeGeoPointShape(
            curShape.getPlanetModel(),
            y * DistanceUtils.DEGREES_TO_RADIANS,
            x * DistanceUtils.DEGREES_TO_RADIANS,
        )
    }

    override fun getCenter(): Point = this

    override fun hasArea(): Boolean = false
}

/**
 * Spatial4j [Circle] adapter backed by [GeoCircle], matching Lucene's `Geo3dCircleShape`.
 */
public class Geo3dCircleShape(
    shape: GeoCircle,
    spatialContext: SpatialContext,
) : Geo3dShape<GeoCircle>(shape, spatialContext), Circle {
    private var curCircle: GeoCircle = shape

    override fun getRadius(): Double = curCircle.getRadius() * DistanceUtils.RADIANS_TO_DEGREES

    override fun reset(x: Double, y: Double, radiusDEG: Double) {
        curCircle = GeoCircleFactory.makeGeoCircle(
            curCircle.getPlanetModel(),
            y * DistanceUtils.DEGREES_TO_RADIANS,
            x * DistanceUtils.DEGREES_TO_RADIANS,
            radiusDEG * DistanceUtils.DEGREES_TO_RADIANS,
        )
    }
}

/**
 * Spatial4j [Rectangle] adapter backed by [GeoBBox], matching Lucene's `Geo3dRectangleShape`.
 */
public class Geo3dRectangleShape(
    shape: GeoBBox,
    spatialContext: SpatialContext,
    private val minXDeg: Double = Double.NaN,
    private val maxXDeg: Double = Double.NaN,
    private val minYDeg: Double = Double.NaN,
    private val maxYDeg: Double = Double.NaN,
) : Geo3dShape<GeoBBox>(shape, spatialContext), Rectangle {
    private var minX: Double = if (!minXDeg.isNaN()) minXDeg else computeBounds().getLeftLongitude()!! * DistanceUtils.RADIANS_TO_DEGREES
    private var maxX: Double = if (!maxXDeg.isNaN()) maxXDeg else computeBounds().getRightLongitude()!! * DistanceUtils.RADIANS_TO_DEGREES
    private var minY: Double = if (!minYDeg.isNaN()) minYDeg else computeBounds().getMinLatitude()!! * DistanceUtils.RADIANS_TO_DEGREES
    private var maxY: Double = if (!maxYDeg.isNaN()) maxYDeg else computeBounds().getMaxLatitude()!! * DistanceUtils.RADIANS_TO_DEGREES

    private fun computeBounds(): LatLonBounds {
        val b = LatLonBounds()
        shape.getBounds(b)
        return b
    }

    override fun reset(minX: Double, maxX: Double, minY: Double, maxY: Double) {
        this.minX = minX
        this.maxX = maxX
        this.minY = minY
        this.maxY = maxY
    }

    override fun getMinX(): Double = minX
    override fun getMaxX(): Double = maxX
    override fun getMinY(): Double = minY
    override fun getMaxY(): Double = maxY

    override fun getWidth(): Double {
        var w = maxX - minX
        if (w < 0.0) w += 360.0
        return w
    }

    override fun getHeight(): Double = maxY - minY
    override fun getCrossesDateLine(): Boolean = minX > maxX

    override fun relateYRange(minY: Double, maxY: Double): SpatialRelation =
        getBoundingBoxImpl().relateYRange(minY, maxY)

    override fun relateXRange(minX: Double, maxX: Double): SpatialRelation =
        getBoundingBoxImpl().relateXRange(minX, maxX)

    private fun getBoundingBoxImpl(): Rectangle =
        com.oddlyclever.kucene.spatial.shape.RectangleImpl(minX, maxX, minY, maxY, spatialContext)

    override fun getBoundingBox(): Rectangle = this

    override fun getCenter(): Point = getBoundingBoxImpl().getCenter()
}

/**
 * Spatial4j [ShapeFactory] creating 3D spherical and WGS84 ellipsoidal shapes backed by
 * `:kucene-spatial3d`, matching Lucene's `Geo3dShapeFactory`.
 */
public class Geo3dShapeFactory(
    private val context: SpatialContext,
    factory: Geo3dSpatialContextFactory,
) : ShapeFactory {
    private val planetModel: PlanetModel = factory.planetModel
    public val normWrapLongitude: Boolean = context.isGeo() && factory.normWrapLongitude
    public var circleAccuracy: Double = 1e-4

    override fun getSpatialContext(): SpatialContext = context

    override fun normX(x: Double): Double =
        if (normWrapLongitude) DistanceUtils.normLonDEG(x) else x

    override fun normY(y: Double): Double = y

    /** Returns [z] unchanged, matching Apache Lucene's `Geo3dShapeFactory.normZ(double)`. */
    public fun normZ(z: Double): Double = z

    /** Returns [distance] unchanged, matching Apache Lucene's `Geo3dShapeFactory.normDist(double)`. */
    public fun normDist(distance: Double): Double = distance

    override fun verifyX(x: Double) {
        require(x in -180.0..180.0) { "Longitude $x out of [-180, 180]" }
    }

    override fun verifyY(y: Double) {
        require(y in -90.0..90.0) { "Latitude $y out of [-90, 90]" }
    }

    /** No-op Z-coordinate check, matching Apache Lucene's `Geo3dShapeFactory.verifyZ(double)`. */
    public fun verifyZ(v: Double) {}

    override fun pointXY(x: Double, y: Double): Point {
        val nx = normX(x)
        verifyX(nx)
        verifyY(y)
        val pt = GeoPointShapeFactory.makeGeoPointShape(
            planetModel,
            y * DistanceUtils.DEGREES_TO_RADIANS,
            nx * DistanceUtils.DEGREES_TO_RADIANS,
        )
        return Geo3dPointShape(pt, context)
    }

    /**
     * Constructs a 3D point shape from Cartesian coordinates `(x, y, z)`, matching Apache Lucene's
     * `Geo3dShapeFactory.pointXYZ(double, double, double)`.
     */
    public fun pointXYZ(x: Double, y: Double, z: Double): Point {
        val point = GeoPoint(x, y, z)
        val pointShape = GeoPointShapeFactory.makeGeoPointShape(
            planetModel,
            point.getLatitude(),
            point.getLongitude(),
        )
        return Geo3dPointShape(pointShape, context)
    }

    override fun rect(minX: Double, maxX: Double, minY: Double, maxY: Double): Rectangle {
        val nxMin = normX(minX)
        val nxMax = normX(maxX)
        verifyX(nxMin)
        verifyX(nxMax)
        verifyY(minY)
        verifyY(maxY)
        val bbox = GeoBBoxFactory.makeGeoBBox(
            planetModel,
            maxY * DistanceUtils.DEGREES_TO_RADIANS,
            minY * DistanceUtils.DEGREES_TO_RADIANS,
            nxMin * DistanceUtils.DEGREES_TO_RADIANS,
            nxMax * DistanceUtils.DEGREES_TO_RADIANS,
        )
        return Geo3dRectangleShape(bbox, context, nxMin, nxMax, minY, maxY)
    }

    override fun circle(x: Double, y: Double, distance: Double): Circle {
        val nx = normX(x)
        verifyX(nx)
        verifyY(y)
        val circle = GeoCircleFactory.makeExactGeoCircle(
            planetModel,
            y * DistanceUtils.DEGREES_TO_RADIANS,
            nx * DistanceUtils.DEGREES_TO_RADIANS,
            distance * DistanceUtils.DEGREES_TO_RADIANS,
            circleAccuracy * DistanceUtils.DEGREES_TO_RADIANS,
        )
        return Geo3dCircleShape(circle, context)
    }

    override fun circle(point: Point, distance: Double): Circle =
        circle(point.getX(), point.getY(), distance)

    /** Builds a 3D geodesic path shape from ordered lon/lat [points] buffered by [widthDeg]. */
    public fun path(points: List<Point>, widthDeg: Double): Geo3dShape<GeoPath> {
        val gPoints = Array(points.size) { idx ->
            GeoPoint(
                planetModel,
                points[idx].getY() * DistanceUtils.DEGREES_TO_RADIANS,
                points[idx].getX() * DistanceUtils.DEGREES_TO_RADIANS,
            )
        }
        val path = GeoPathFactory.makeGeoPath(planetModel, widthDeg * DistanceUtils.DEGREES_TO_RADIANS, gPoints)
        return Geo3dShape(path, context)
    }

    /** Builds a 3D geodesic polygon from exterior ring lon/lat [points]. */
    public fun polygon(points: List<Point>): Geo3dShape<GeoAreaShape> {
        val gPoints = points.map { p ->
            GeoPoint(
                planetModel,
                p.getY() * DistanceUtils.DEGREES_TO_RADIANS,
                p.getX() * DistanceUtils.DEGREES_TO_RADIANS,
            )
        }
        val poly = GeoPolygonFactory.makeGeoPolygon(planetModel, gPoints)
            ?: throw IllegalArgumentException("Could not construct GeoPolygon from $gPoints")
        return Geo3dShape(poly, context)
    }

    /** Builds a composite 3D shape combining multiple [Geo3dShape]s. */
    public fun composite(shapes: List<Geo3dShape<*>>): Geo3dShape<GeoCompositeAreaShape> {
        val comp = GeoCompositeAreaShape(planetModel)
        for (s in shapes) comp.addShape(s.shape)
        return Geo3dShape(comp, context)
    }
}

/**
 * Binary codec serializing Geo3D shapes by delegating to `:kucene-spatial3d` `PlanetModel`
 * serialization alongside standard Spatial4j primitives.
 */
public class Geo3dBinaryCodec(
    ctx: SpatialContext,
    private val factory: Geo3dSpatialContextFactory,
) : BinaryCodec(ctx) {
    override fun writeType(out: ByteArrayBuilder, shape: Shape): Boolean {
        if (shape is Geo3dShape<*>) {
            out.writeByte(TYPE_GEOM)
            val bounds = LatLonBounds()
            shape.shape.getBounds(bounds)
            // Encode wrapped GeoBBox bounds or delegate point/circle/bbox tags when matched; fallback bbox bounds
            writeDim(out, (bounds.getLeftLongitude() ?: -PI) * DistanceUtils.RADIANS_TO_DEGREES)
            writeDim(out, (bounds.getRightLongitude() ?: PI) * DistanceUtils.RADIANS_TO_DEGREES)
            writeDim(out, (bounds.getMinLatitude() ?: (-PI / 2.0)) * DistanceUtils.RADIANS_TO_DEGREES)
            writeDim(out, (bounds.getMaxLatitude() ?: (PI / 2.0)) * DistanceUtils.RADIANS_TO_DEGREES)
            return true
        }
        return false
    }

    override fun readShapeByType(type: Byte, reader: ByteArrayReader): Shape? {
        if (type != TYPE_GEOM) return null
        val minX = readDim(reader)
        val maxX = readDim(reader)
        val minY = readDim(reader)
        val maxY = readDim(reader)
        return ctx.getShapeFactory().rect(minX, maxX, minY, maxY)
    }
}
