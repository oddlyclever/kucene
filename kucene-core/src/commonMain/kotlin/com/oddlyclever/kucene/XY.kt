package com.oddlyclever.kucene

import kotlin.math.sqrt

/**
 * Lucene's `XYEncodingUtils`: cartesian coordinates are finite floats, indexed as sortable 32-bit integers.
 * An `XYPointField` is a two-dimensional point of these, `x` then `y`; an `XYDocValuesField` packs them into
 * one sorted-numeric value, `x` in the high 32 bits.
 */
public object XYEncoding {
    /** [x] as Lucene's sortable int; throws [IllegalArgumentException] for a non-finite value. */
    public fun encode(x: Float): Int {
        require(x.isFinite()) { "invalid value $x; must be between ${-Float.MAX_VALUE} and ${Float.MAX_VALUE}" }
        val bits = x.toRawBits()
        return bits xor ((bits shr 31) and 0x7fffffff)
    }

    /** The float [encoded] by [encode]. */
    public fun decode(encoded: Int): Float = Float.fromBits(encoded xor ((encoded shr 31) and 0x7fffffff))

    internal fun nextUp(f: Float): Float = if (f == 0f) Float.fromBits(1) else Float.fromBits(f.toRawBits() + 1)
}

/** A closed polygon in cartesian coordinates, like Lucene's `XYPolygon`, with optional [holes]. */
public class XYPolygon(public val x: FloatArray, public val y: FloatArray, public val holes: List<XYPolygon> = emptyList()) : XYGeometry() {
    init {
        require(x.size == y.size) { "x and y must be equal length" }
        require(x.size >= 4) { "at least 4 polygon points required" }
        require(x.first() == x.last() && y.first() == y.last()) { "first and last points of the polygon must be the same (it must close itself)" }
        for (v in x) XYEncoding.encode(v)
        for (v in y) XYEncoding.encode(v)
        require(holes.all { it.holes.isEmpty() }) { "holes may not contain holes: polygons may not nest" }
    }

    /** The number of vertices, including the closing one, like Lucene's `XYPolygon.numPoints`. */
    public fun numPoints(): Int = x.size

    /** A copy of the vertex x values, like Lucene's `XYPolygon.getPolyX`. */
    public fun getPolyX(): FloatArray = x.copyOf()

    /** The x value of [vertex], like Lucene's `XYPolygon.getPolyX(int)`. */
    public fun getPolyX(vertex: Int): Float = x[vertex]

    /** A copy of the vertex y values, like Lucene's `XYPolygon.getPolyY`. */
    public fun getPolyY(): FloatArray = y.copyOf()

    /** The y value of [vertex], like Lucene's `XYPolygon.getPolyY(int)`. */
    public fun getPolyY(vertex: Int): Float = y[vertex]

    /** The number of holes, like Lucene's `XYPolygon.numHoles`. */
    public fun numHoles(): Int = holes.size

    /** The outer ring's winding order from its signed area in float arithmetic, like Lucene's `XYPolygon.getWindingOrder`. */
    public fun getWindingOrder(): GeoUtils.WindingOrder {
        var windingSum = 0.0
        val n = x.size - 1
        var j = 0
        for (i in 1 until n) {
            windingSum += ((x[j] - x[n]) * (y[i] - y[n]) - (y[j] - y[n]) * (x[i] - x[n])).toDouble()
            j = i
        }
        return if (windingSum < 0) GeoUtils.WindingOrder.CCW else GeoUtils.WindingOrder.CW
    }

    private val xs = DoubleArray(x.size) { x[it].toDouble() }
    private val ys = DoubleArray(y.size) { y[it].toDouble() }
    internal val minX: Double = xs.min()
    internal val maxX: Double = xs.max()
    internal val minY: Double = ys.min()
    internal val maxY: Double = ys.max()

    /** Lucene's `Polygon2D.contains`: edges count as inside, holes (and their edges) as outside. */
    internal fun contains(px: Double, py: Double): Boolean {
        if (px < minX || px > maxX || py < minY || py > maxY) return false
        if (!ringContains(px, py)) return false
        return holes.none { it.contains(px, py) }
    }

    private fun ringContains(x: Double, y: Double): Boolean {
        var inside = false
        for (i in 0 until xs.size - 1) {
            val x1 = xs[i]
            val y1 = ys[i]
            val x2 = xs[i + 1]
            val y2 = ys[i + 1]
            if ((y == y1 && y == y2) || ((y <= y1 && y >= y2) != (y >= y1 && y <= y2))) {
                if ((x == x1 && x == x2) || (((x <= x1 && x >= x2) != (x >= x1 && x <= x2)) && orient(x1, y1, x2, y2, x, y) == 0)) {
                    return true
                } else if ((y1 > y) != (y2 > y)) {
                    if (x < (x2 - x1) * (y - y1) / (y2 - y1) + x1) inside = !inside
                }
            }
        }
        return inside
    }

    private fun orient(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Int {
        val v1 = (bx - ax) * (cy - ay)
        val v2 = (cx - ax) * (by - ay)
        return if (v1 > v2) 1 else if (v1 < v2) -1 else 0
    }

    public companion object {
        /** Formats cartesian vertex arrays ([xs], [ys]) as a GeoJSON coordinate array string. */
        public fun verticesToGeoJSON(xs: FloatArray, ys: FloatArray): String {
            require(xs.size == ys.size) { "xs and ys must have the same length" }
            val sb = StringBuilder()
            sb.append('[')
            for (i in xs.indices) {
                sb.append('[').append(xs[i]).append(", ").append(ys[i]).append(']')
                if (i != xs.lastIndex) {
                    sb.append(", ")
                }
            }
            sb.append(']')
            return sb.toString()
        }
    }
}

/** The region an [XYPointQuery] matches. */
public sealed interface XYShape {
    /** Points with `minX <= x <= maxX` and `minY <= y <= maxY`, like Lucene's `XYRectangle`. */
    public data class Rectangle(public val minX: Float, public val maxX: Float, public val minY: Float, public val maxY: Float) : XYShape {
        init {
            require(minX <= maxX) { "minX must be lower than maxX, got $minX > $maxX" }
            require(minY <= maxY) { "minY must be lower than maxY, got $minY > $maxY" }
            for (v in listOf(minX, maxX, minY, maxY)) XYEncoding.encode(v)
        }
    }

    /** Points within [radius] of `(x, y)`, like Lucene's `XYCircle`. */
    public data class Circle(public val x: Float, public val y: Float, public val radius: Float) : XYShape {
        init {
            require(radius > 0) { "radius must be bigger than 0, got $radius" }
            require(radius.isFinite()) { "radius must be finite, got $radius" }
            XYEncoding.encode(x)
            XYEncoding.encode(y)
        }
    }

    /** Points inside any of [polygons]. */
    public data class Polygons(public val polygons: List<XYPolygon>) : XYShape {
        init {
            require(polygons.isNotEmpty()) { "polygons must not be empty" }
        }
    }

    /**
     * Static field/query factory methods matching Apache Lucene's `org.apache.lucene.document.XYShape`.
     */
    public companion object {
        /** Creates packed triangle point fields representing [polygon]. */
        public fun createIndexableFields(
            fieldName: String,
            polygon: XYPolygon,
            checkSelfIntersections: Boolean = false,
        ): Array<Field> = XYShapeEncoding.polygon(polygon, checkSelfIntersections)
            .map { PackedPointField(fieldName, it, 4) }
            .toTypedArray()

        /** Creates packed triangle point fields representing [line]. */
        public fun createIndexableFields(fieldName: String, line: XYLine): Array<Field> =
            XYShapeEncoding.line(line.getX(), line.getY())
                .map { PackedPointField(fieldName, it, 4) }
                .toTypedArray()

        /** Creates packed triangle point fields representing a single Cartesian point `(x, y)`. */
        public fun createIndexableFields(fieldName: String, x: Float, y: Float): Array<Field> =
            XYShapeEncoding.point(x, y)
                .map { PackedPointField(fieldName, it, 4) }
                .toTypedArray()

        /** Creates an [XYShapeDocValuesField] encoding [polygon]. */
        public fun createDocValueField(
            fieldName: String,
            polygon: XYPolygon,
            checkSelfIntersections: Boolean = false,
        ): XYShapeDocValuesField =
            XYShapeDocValuesField.polygon(fieldName, polygon, checkSelfIntersections)

        /** Creates an [XYShapeDocValuesField] encoding [line]. */
        public fun createDocValueField(fieldName: String, line: XYLine): XYShapeDocValuesField =
            XYShapeDocValuesField.line(fieldName, line.getX(), line.getY())

        /** Creates an [XYShapeDocValuesField] encoding a single Cartesian point `(x, y)`. */
        public fun createDocValueField(fieldName: String, x: Float, y: Float): XYShapeDocValuesField =
            XYShapeDocValuesField.point(fieldName, x, y)

        /** Creates an [XYShapeDocValuesField] from pre-encoded doc-values bytes [binaryValue]. */
        public fun createDocValueField(fieldName: String, binaryValue: ByteArray): XYShapeDocValuesField =
            XYShapeDocValuesField.fromBinaryValue(fieldName, binaryValue)

        /** Creates an [XYShapeDocValuesField] from already-decoded triangles. */
        public fun createDocValueField(
            fieldName: String,
            triangles: List<ShapeField.DecodedTriangle>,
        ): XYShapeDocValuesField {
            val packed = triangles.map { tri ->
                LatLonShapeEncoding.encode(
                    tri.aY, tri.aX, tri.ab,
                    tri.bY, tri.bX, tri.bc,
                    tri.cY, tri.cX, tri.ca,
                )
            }
            return XYShapeDocValuesField.fromEncodedTriangles(fieldName, packed)
        }

        /** Creates an [XYShapeDocValuesField] from previously generated indexable triangle [fields]. */
        public fun createDocValueField(fieldName: String, fields: Array<Field>): XYShapeDocValuesField {
            val packed = fields.map { f ->
                require(f is PackedPointField) { "Expected PackedPointField triangle, got ${f::class.simpleName}" }
                f.packedValue
            }
            return XYShapeDocValuesField.fromEncodedTriangles(fieldName, packed)
        }

        /** Decodes an [XYShapeDocValues] instance from raw stored [bytes]. */
        public fun createXYShapeDocValues(bytes: ByteArray): XYShapeDocValues =
            XYShapeDocValues(bytes)

        /** Creates a bounding-box spatial query over indexed `XYShape` fields. */
        public fun newBoxQuery(
            field: String,
            queryRelation: ShapeRelation,
            minX: Float,
            maxX: Float,
            minY: Float,
            maxY: Float,
        ): Query = XYShapeQuery(
            field,
            queryRelation,
            XYShapeGeometry.Rectangle(minX, maxX, minY, maxY),
        )

        /** Creates a bounding-box spatial query over [XYShapeDocValuesField]. */
        public fun newSlowDocValuesBoxQuery(
            field: String,
            queryRelation: ShapeRelation,
            minX: Float,
            maxX: Float,
            minY: Float,
            maxY: Float,
        ): Query = XYShapeDocValuesQuery(
            field,
            queryRelation,
            XYShapeGeometry.Rectangle(minX, maxX, minY, maxY),
        )

        /** Creates a line spatial query over indexed `XYShape` fields. */
        public fun newLineQuery(
            field: String,
            queryRelation: ShapeRelation,
            vararg lines: XYLine,
        ): Query = newGeometryQuery(field, queryRelation, *lines)

        /** Creates a polygon spatial query over indexed `XYShape` fields. */
        public fun newPolygonQuery(
            field: String,
            queryRelation: ShapeRelation,
            vararg polygons: XYPolygon,
        ): Query {
            if (polygons.size == 1) {
                return XYShapeQuery(field, queryRelation, XYShapeGeometry.PolygonShape(polygons[0]))
            }
            return newGeometryQuery(field, queryRelation, *polygons)
        }

        /** Creates a multi-point spatial query over indexed `XYShape` fields (`points` are `[x, y]` pairs). */
        public fun newPointQuery(
            field: String,
            queryRelation: ShapeRelation,
            vararg points: FloatArray,
        ): Query {
            if (points.size == 1) {
                val pt = points[0]
                return XYShapeQuery(field, queryRelation, XYShapeGeometry.Point(pt[0], pt[1]))
            }
            val pts = Array<XYGeometry>(points.size) { i -> XYPoint(points[i][0], points[i][1]) }
            return newGeometryQuery(field, queryRelation, *pts)
        }

        /** Creates a distance spatial query matching circles against indexed `XYShape` fields. */
        public fun newDistanceQuery(
            field: String,
            queryRelation: ShapeRelation,
            vararg circle: XYCircle,
        ): Query = newGeometryQuery(field, queryRelation, *circle)

        /** Creates a distance spatial query centered at `(centerX, centerY)` with [radius]. */
        public fun newDistanceQuery(
            field: String,
            queryRelation: ShapeRelation,
            centerX: Float,
            centerY: Float,
            radius: Float,
        ): Query = newDistanceQuery(field, queryRelation, XYCircle(centerX, centerY, radius))

        /** Creates a general geometry spatial query over indexed `XYShape` fields. */
        public fun newGeometryQuery(
            field: String,
            queryRelation: ShapeRelation,
            vararg xyGeometries: XYGeometry,
        ): Query {
            if (queryRelation == ShapeRelation.Contains && xyGeometries.size > 1) {
                return BooleanQuery(
                    clauses = xyGeometries.map { g ->
                        BooleanClause(newGeometryQuery(field, queryRelation, g), Occur.Must)
                    },
                )
            }
            if (xyGeometries.size == 1) {
                when (val g = xyGeometries[0]) {
                    is XYRectangle -> return XYShapeQuery(
                        field,
                        queryRelation,
                        XYShapeGeometry.Rectangle(g.minX, g.maxX, g.minY, g.maxY),
                    )
                    is XYPolygon -> return XYShapeQuery(
                        field,
                        queryRelation,
                        XYShapeGeometry.PolygonShape(g),
                    )
                    is XYPoint -> return XYShapeQuery(
                        field,
                        queryRelation,
                        XYShapeGeometry.Point(g.getX(), g.getY()),
                    )
                }
            }
            return XYComponentShapeQuery(field, queryRelation, xyGeometries.toList())
        }
    }
}

/**
 * Matches documents with a cartesian point in [field] inside [shape], with constant score `1.0`, like Lucene's
 * `XYPointField.newBoxQuery`, `newDistanceQuery` and `newPolygonQuery`. Points are read from a two-dimensional
 * 4-byte point field encoded as [XYEncoding] describes.
 */
public data class XYPointQuery(public val field: String, public val shape: XYShape) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val (boxes, test) = matcher()
        return ConstantIteratorWeight(this, boost, toString()) { ctx -> ctx.reader.latLonPoints(field, boxes, test) }
    }


    /** Encoded `(minX, maxX, minY, maxY)` boxes to prune with, and the exact test on decoded coordinates. */
    internal fun matcher(): Pair<List<IntArray>, (Int, Int) -> Boolean> = when (val s = shape) {
        is XYShape.Rectangle -> {
            val box = intArrayOf(XYEncoding.encode(s.minX), XYEncoding.encode(s.maxX), XYEncoding.encode(s.minY), XYEncoding.encode(s.maxY))
            listOf(box) to { x: Int, y: Int -> x >= box[0] && x <= box[1] && y >= box[2] && y <= box[3] }
        }
        is XYShape.Circle -> {
            val d = XYEncoding.nextUp(s.radius)
            val minX = maxOf(-Float.MAX_VALUE, f32(s.x - d))
            val maxX = minOf(Float.MAX_VALUE, f32(s.x + d))
            val minY = maxOf(-Float.MAX_VALUE, f32(s.y - d))
            val maxY = minOf(Float.MAX_VALUE, f32(s.y + d))
            val radiusSquared = s.radius.toDouble() * s.radius
            val box = intArrayOf(XYEncoding.encode(minX), XYEncoding.encode(maxX), XYEncoding.encode(minY), XYEncoding.encode(maxY))
            listOf(box) to { xe: Int, ye: Int ->
                val x = XYEncoding.decode(xe).toDouble()
                val y = XYEncoding.decode(ye).toDouble()
                if (x < minX || x > maxX || y < minY || y > maxY) {
                    false
                } else {
                    val dx = x - s.x
                    val dy = y - s.y
                    dx * dx + dy * dy <= radiusSquared
                }
            }
        }
        is XYShape.Polygons -> {
            val boxes = s.polygons.map { p ->
                intArrayOf(XYEncoding.encode(p.minX.toFloat()), XYEncoding.encode(p.maxX.toFloat()), XYEncoding.encode(p.minY.toFloat()), XYEncoding.encode(p.maxY.toFloat()))
            }
            boxes to { xe: Int, ye: Int ->
                val x = XYEncoding.decode(xe).toDouble()
                val y = XYEncoding.decode(ye).toDouble()
                s.polygons.any { it.contains(x, y) }
            }
        }
    }

    private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())
}

/** Lucene's `XYPointDistanceComparator` sort key: the nearest of a document's values, or infinity without one. */
internal fun xyDistanceSortKey(values: LongArray?, x: Float, y: Float): Double {
    if (values == null || values.isEmpty()) return Double.POSITIVE_INFINITY
    var min = Double.POSITIVE_INFINITY
    for (v in values) {
        val dx = XYEncoding.decode((v ushr 32).toInt()).toDouble() - x
        val dy = XYEncoding.decode(v.toInt()).toDouble() - y
        min = minOf(min, sqrt(dx * dx + dy * dy))
    }
    return min
}

/**
 * Matches documents with an `XYDocValuesField` value in [field] (sorted numeric doc values packed as
 * [XYEncoding] describes, x in the high 32 bits) inside [shape], with a constant score of 1, like Lucene's
 * `XYDocValuesField.newSlowBoxQuery`, `newSlowDistanceQuery` and `newSlowPolygonQuery`. It reads doc values
 * instead of points, and a document matches when any of its values does.
 */
public data class XYDocValuesQuery(public val field: String, public val shape: XYShape) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val test = XYPointQuery(field, shape).matcher().second
        return constantLeafWeight(this, boost, searcher.docValuesLeafDocs(field) { values -> values.any { v -> test((v ushr 32).toInt(), v.toInt()) } })
    }
}
