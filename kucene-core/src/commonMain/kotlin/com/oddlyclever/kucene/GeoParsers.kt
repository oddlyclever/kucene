package com.oddlyclever.kucene

import kotlin.math.max
import kotlin.math.min

/**
 * Exception thrown when parsing WKT or GeoJSON geometry fails, carrying the 0-based character
 * offset (GeoJSON) or 1-based line number (WKT) in [errorOffset].
 */
public class GeoParseException(
    message: String,
    /** Character offset (for GeoJSON) or 1-based line number (for WKT) where parsing failed. */
    public val errorOffset: Int,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)

/**
 * Represents a latitude/longitude polyline on Earth's surface, with cached bounding-box extents.
 *
 * Ports Apache Lucene's `org.apache.lucene.geo.Line`.
 */
public class GeoLine(
    lats: DoubleArray,
    lons: DoubleArray,
) : LatLonGeometry() {
    private val polyLats: DoubleArray
    private val polyLons: DoubleArray

    /** Minimum latitude of this line's bounding box in degrees. */
    public val minLat: Double

    /** Maximum latitude of this line's bounding box in degrees. */
    public val maxLat: Double

    /** Minimum longitude of this line's bounding box in degrees. */
    public val minLon: Double

    /** Maximum longitude of this line's bounding box in degrees. */
    public val maxLon: Double

    init {
        require(lats.size == lons.size) { "lats and lons must be equal length" }
        require(lats.size >= 2) { "at least 2 line points required" }
        var loLat = lats[0]
        var hiLat = lats[0]
        var loLon = lons[0]
        var hiLon = lons[0]
        for (i in lats.indices) {
            GeoEncoding.checkLatitude(lats[i])
            GeoEncoding.checkLongitude(lons[i])
            loLat = min(loLat, lats[i])
            hiLat = max(hiLat, lats[i])
            loLon = min(loLon, lons[i])
            hiLon = max(hiLon, lons[i])
        }
        polyLats = lats.copyOf()
        polyLons = lons.copyOf()
        minLat = loLat
        maxLat = hiLat
        minLon = loLon
        maxLon = hiLon
    }

    /** Returns the number of vertex points in this line. */
    public fun numPoints(): Int = polyLats.size

    /** Returns the latitude value at vertex [vertex]. */
    public fun getLat(vertex: Int): Double = polyLats[vertex]

    /** Returns the longitude value at vertex [vertex]. */
    public fun getLon(vertex: Int): Double = polyLons[vertex]

    /** Returns a defensive copy of the latitude array. */
    public fun getLats(): DoubleArray = polyLats.copyOf()

    /** Returns a defensive copy of the longitude array. */
    public fun getLons(): DoubleArray = polyLons.copyOf()

    /** Formats this line's coordinates as a GeoJSON array `[[[lon, lat], ...]]`. */
    public fun toGeoJSON(): String = "[${Polygon.verticesToGeoJSON(polyLats, polyLons)}]"

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GeoLine) return false
        return polyLats.contentEquals(other.polyLats) && polyLons.contentEquals(other.polyLons)
    }

    override fun hashCode(): Int {
        var result = polyLats.contentHashCode()
        result = 31 * result + polyLons.contentHashCode()
        return result
    }

    override fun toString(): String {
        val sb = StringBuilder("Line(")
        for (i in polyLats.indices) {
            sb.append('[').append(polyLons[i]).append(", ").append(polyLats[i]).append(']')
        }
        sb.append(')')
        return sb.toString()
    }
}

/**
 * Represents a latitude/longitude bounding box on Earth's surface. May cross the antimeridian when
 * `maxLon < minLon`.
 *
 * Ports Apache Lucene's `org.apache.lucene.geo.Rectangle`.
 */
public class GeoRectangle(
    /** Minimum latitude in degrees (`-90.0..90.0`). */
    public val minLat: Double,
    /** Maximum latitude in degrees (`-90.0..90.0`). */
    public val maxLat: Double,
    /** Minimum longitude in degrees (`-180.0..180.0`). May exceed [maxLon] across the dateline. */
    public val minLon: Double,
    /** Maximum longitude in degrees (`-180.0..180.0`). */
    public val maxLon: Double,
) : LatLonGeometry() {
    init {
        GeoEncoding.checkLatitude(minLat)
        GeoEncoding.checkLatitude(maxLat)
        GeoEncoding.checkLongitude(minLon)
        GeoEncoding.checkLongitude(maxLon)
        require(maxLat >= minLat) { "maxLat ($maxLat) must be >= minLat ($minLat)" }
    }

    /** Returns `true` if this bounding box crosses the antimeridian (`maxLon < minLon`). */
    public fun crossesDateline(): Boolean = maxLon < minLon

    /** Converts this rectangle to a [GeoShape.Box] for [LatLonQuery]. */
    public fun toBox(): GeoShape.Box = GeoShape.Box(minLat, maxLat, minLon, maxLon)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GeoRectangle) return false
        return minLat.compareTo(other.minLat) == 0 &&
            maxLat.compareTo(other.maxLat) == 0 &&
            minLon.compareTo(other.minLon) == 0 &&
            maxLon.compareTo(other.maxLon) == 0
    }

    override fun hashCode(): Int {
        var result = minLat.toBits().let { (it xor (it ushr 32)).toInt() }
        result = 31 * result + minLon.toBits().let { (it xor (it ushr 32)).toInt() }
        result = 31 * result + maxLat.toBits().let { (it xor (it ushr 32)).toInt() }
        result = 31 * result + maxLon.toBits().let { (it xor (it ushr 32)).toInt() }
        return result
    }

    override fun toString(): String {
        val b = StringBuilder()
        b.append("Rectangle(lat=").append(minLat).append(" TO ").append(maxLat)
        b.append(" lon=").append(minLon).append(" TO ").append(maxLon)
        if (crossesDateline()) {
            b.append(" [crosses dateline!]")
        }
        b.append(')')
        return b.toString()
    }

    public companion object {
        /** Maximum angular error in degrees for axis-latitude calculations. */
        public val AXISLAT_ERROR: Double = GeoEncoding.toDegrees(0.1 / 6_371_008.7714)

        /**
         * The latitude at which a circle of [radiusMeters] around [centerLat] touches the meridians of its bounding
         * box, like Lucene's `Rectangle.axisLat`.
         */
        public fun axisLat(centerLat: Double, radiusMeters: Double): Double {
            val pio2 = kotlin.math.PI / 2.0
            var l1 = GeoEncoding.toRadians(centerLat)
            val r = (radiusMeters + 7E-2) / 6_371_008.7714
            if (kotlin.math.abs(l1) + r >= GeoUtils.MAX_LAT_RADIANS) return if (centerLat >= 0) 90.0 else -90.0
            l1 = if (centerLat >= 0) pio2 - l1 else l1 + pio2
            var l2 = kotlin.math.acos(kotlin.math.cos(l1) / kotlin.math.cos(r))
            l2 = if (centerLat >= 0) pio2 - l2 else l2 - pio2
            return GeoEncoding.toDegrees(l2)
        }

        /**
         * Returns `true` if the rectangle defined by `(minLat..maxLat, minLon..maxLon)` contains
         * `(lat, lon)`.
         */
        public fun containsPoint(
            lat: Double,
            lon: Double,
            minLat: Double,
            maxLat: Double,
            minLon: Double,
            maxLon: Double,
        ): Boolean = lat >= minLat && lat <= maxLat && lon >= minLon && lon <= maxLon

        /**
         * Computes the WGS-84 sphere bounding box containing all points within [radiusMeters] of
         * `(centerLat, centerLon)`.
         */
        public fun fromPointDistance(
            centerLat: Double,
            centerLon: Double,
            radiusMeters: Double,
        ): GeoRectangle {
            val box = GeoEncoding.boundingBox(centerLat, centerLon, radiusMeters)
            return GeoRectangle(box[0], box[1], box[2], box[3])
        }

        /** Returns the tight [GeoRectangle] enclosing all polygons in [polygons]. */
        public fun fromPolygon(polygons: Array<Polygon>): GeoRectangle {
            require(polygons.isNotEmpty()) { "polygons must not be empty" }
            var minLat = Double.POSITIVE_INFINITY
            var maxLat = Double.NEGATIVE_INFINITY
            var minLon = Double.POSITIVE_INFINITY
            var maxLon = Double.NEGATIVE_INFINITY
            for (poly in polygons) {
                minLat = min(poly.minLat, minLat)
                maxLat = max(poly.maxLat, maxLat)
                minLon = min(poly.minLon, minLon)
                maxLon = max(poly.maxLon, maxLon)
            }
            return GeoRectangle(minLat, maxLat, minLon, maxLon)
        }
    }
}

/**
 * Geographic circle defined by center `(lat, lon)` in degrees and `radius` in meters,
 * matching Apache Lucene's `org.apache.lucene.geo.Circle`.
 */
public class Circle(
    private val lat: Double,
    private val lon: Double,
    private val radiusMeters: Double,
) : LatLonGeometry() {
    init {
        GeoEncoding.checkLatitude(lat)
        GeoEncoding.checkLongitude(lon)
        require(radiusMeters.isFinite() && radiusMeters >= 0.0) {
            "radiusMeters: '$radiusMeters' is invalid"
        }
    }

    /** Returns the center's latitude in degrees. */
    public fun getLat(): Double = lat

    /** Returns the center's longitude in degrees. */
    public fun getLon(): Double = lon

    /** Returns the radius in meters. */
    public fun getRadius(): Double = radiusMeters

    override fun equals(other: Any?): Boolean =
        this === other || (other is Circle && lat == other.lat && lon == other.lon && radiusMeters == other.radiusMeters)

    override fun hashCode(): Int {
        var result = lat.hashCode()
        result = 31 * result + lon.hashCode()
        result = 31 * result + radiusMeters.hashCode()
        return result
    }

    override fun toString(): String = "Circle([$lat,$lon] radius = $radiusMeters meters)"
}

/**
 * Minimal GeoJSON parser extracting either a `Polygon` or `MultiPolygon` from top-level geometry,
 * a `Feature`, or a single-feature `FeatureCollection`.
 *
 * Ports Apache Lucene's `org.apache.lucene.geo.SimpleGeoJSONPolygonParser`.
 */
public class SimpleGeoJSONPolygonParser(
    private val input: String,
) {
    private var upto: Int = 0
    private var polyType: String? = null
    private var coordinates: List<Any?>? = null

    /**
     * Parses [input] into an array of [Polygon] objects (`length == 1` for a GeoJSON `Polygon`).
     *
     * @throws GeoParseException if the GeoJSON document is syntactically invalid or unsupported.
     */
    @Suppress("UNCHECKED_CAST")
    public fun parse(): Array<Polygon> {
        parseObject("")
        readEnd()

        val coords = coordinates ?: throw newParseException("did not see any polygon coordinates")
        val type = polyType ?: throw newParseException("did not see type: Polygon or MultiPolygon")

        return if (type == "Polygon") {
            arrayOf(parsePolygon(coords))
        } else {
            Array(coords.size) { i ->
                val o = coords[i]
                if (o !is List<*>) {
                    throw newParseException(
                        "elements of coordinates array should be an array, but got: ${o?.let { it::class }}",
                    )
                }
                parsePolygon(o as List<Any?>)
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseObject(path: String) {
        scan('{')
        var first = true
        while (true) {
            var ch = peek()
            if (ch == '}') {
                break
            } else if (!first) {
                if (ch == ',') {
                    upto++
                    ch = peek()
                    if (ch == '}') {
                        break
                    }
                } else {
                    throw newParseException("expected , but got $ch")
                }
            }
            first = false

            var uptoStart = upto
            val key = parseString()

            if (path == "crs.properties" && key == "href") {
                upto = uptoStart
                throw newParseException("cannot handle linked crs")
            }

            scan(':')
            ch = peek()
            uptoStart = upto

            val o: Any? = when {
                ch == '[' -> {
                    val newPath = if (path.isEmpty()) key else "$path.$key"
                    parseArray(newPath)
                }
                ch == '{' -> {
                    val newPath = if (path.isEmpty()) key else "$path.$key"
                    parseObject(newPath)
                    null
                }
                ch == '"' -> parseString()
                ch == 't' -> {
                    scan("true")
                    true
                }
                ch == 'f' -> {
                    scan("false")
                    false
                }
                ch == 'n' -> {
                    scan("null")
                    null
                }
                ch == '-' || ch == '.' || ch in '0'..'9' -> parseNumber()
                ch == '}' -> break
                else -> throw newParseException("expected array, object, string or literal value, but got: $ch")
            }

            if (path == "crs.properties" && key == "name") {
                if (o !is String) {
                    upto = uptoStart
                    throw newParseException("crs.properties.name should be a string, but saw: $o")
                }
                if (!o.startsWith("urn:ogc:def:crs:OGC") || !o.endsWith(":CRS84")) {
                    upto = uptoStart
                    throw newParseException("crs must be CRS84 from OGC, but saw: $o")
                }
            }

            if (key == "type" && !path.startsWith("crs")) {
                if (o !is String) {
                    upto = uptoStart
                    throw newParseException("type should be a string, but got: $o")
                }
                when {
                    o == "Polygon" && isValidGeometryPath(path) -> polyType = "Polygon"
                    o == "MultiPolygon" && isValidGeometryPath(path) -> polyType = "MultiPolygon"
                    (o == "FeatureCollection" || o == "Feature") &&
                        (path == "features.[]" || path.isEmpty()) -> Unit
                    else -> {
                        upto = uptoStart
                        throw newParseException(
                            "can only handle type FeatureCollection (if it has a single polygon geometry), Feature, Polygon or MultiPolygon, but got $o",
                        )
                    }
                }
            } else if (key == "coordinates" && isValidGeometryPath(path)) {
                if (o !is List<*>) {
                    upto = uptoStart
                    throw newParseException("coordinates should be an array, but got: ${o?.let { it::class }}")
                }
                if (coordinates != null) {
                    upto = uptoStart
                    throw newParseException("only one Polygon or MultiPolygon is supported")
                }
                coordinates = o as List<Any?>
            }
        }
        scan('}')
    }

    private fun isValidGeometryPath(path: String): Boolean =
        path.isEmpty() || path == "geometry" || path == "features.[].geometry"

    @Suppress("UNCHECKED_CAST")
    private fun parsePolygon(coords: List<Any?>): Polygon {
        val holes = ArrayList<Polygon>()
        val first = coords[0]
        if (first !is List<*>) {
            throw newParseException(
                "first element of polygon array must be an array [[lat, lon], [lat, lon] ...] but got: $first",
            )
        }
        val polyPoints = parsePoints(first as List<Any?>)
        for (i in 1 until coords.size) {
            val holeObj = coords[i]
            if (holeObj !is List<*>) {
                throw newParseException(
                    "elements of coordinates array must be an array [[lat, lon], [lat, lon] ...] but got: $holeObj",
                )
            }
            val holePoints = parsePoints(holeObj as List<Any?>)
            holes.add(Polygon(holePoints[0], holePoints[1]))
        }
        return Polygon(polyPoints[0], polyPoints[1], holes)
    }

    private fun parsePoints(ring: List<Any?>): Array<DoubleArray> {
        val lats = DoubleArray(ring.size)
        val lons = DoubleArray(ring.size)
        for (i in ring.indices) {
            val point = ring[i]
            if (point !is List<*>) {
                throw newParseException("elements of coordinates array must [lat, lon] array, but got: $point")
            }
            if (point.size != 2) {
                throw newParseException(
                    "elements of coordinates array must [lat, lon] array, but got wrong element count: $point",
                )
            }
            val p0 = point[0]
            val p1 = point[1]
            if (p0 !is Double) {
                throw newParseException(
                    "elements of coordinates array must [lat, lon] array, but first element is not a Double: $p0",
                )
            }
            if (p1 !is Double) {
                throw newParseException(
                    "elements of coordinates array must [lat, lon] array, but second element is not a Double: $p1",
                )
            }
            // GeoJSON orders coordinates as [lon, lat].
            lons[i] = p0
            lats[i] = p1
        }
        return arrayOf(lats, lons)
    }

    private fun parseArray(path: String): List<Any?> {
        val result = ArrayList<Any?>()
        scan('[')
        while (upto < input.length) {
            var ch = peek()
            if (ch == ']') {
                scan(']')
                return result
            }
            if (result.isNotEmpty()) {
                if (ch != ',') {
                    throw newParseException("expected ',' separating list items, but got '$ch'")
                }
                upto++
                if (upto == input.length) {
                    throw newParseException("hit EOF while parsing array")
                }
                ch = peek()
            }
            val o: Any? = when {
                ch == '[' -> parseArray("$path.[]")
                ch == '{' -> {
                    parseObject("$path.[]")
                    null
                }
                ch == '-' || ch == '.' || ch in '0'..'9' -> parseNumber()
                ch == '"' -> parseString()
                else -> throw newParseException(
                    "expected another array or number while parsing array, not '$ch'",
                )
            }
            result.add(o)
        }
        throw newParseException("hit EOF while reading array")
    }

    private fun parseNumber(): Double {
        val b = StringBuilder()
        val uptoStart = upto
        while (upto < input.length) {
            val ch = input[upto]
            if (ch == '-' || ch == '+' || ch == '.' || ch in '0'..'9' || ch == 'e' || ch == 'E') {
                upto++
                b.append(ch)
            } else {
                break
            }
        }
        return try {
            b.toString().toDouble()
        } catch (_: NumberFormatException) {
            upto = uptoStart
            throw newParseException("could not parse number as double")
        }
    }

    private fun parseString(): String {
        scan('"')
        val b = StringBuilder()
        while (upto < input.length) {
            var ch = input[upto]
            if (ch == '"') {
                upto++
                return b.toString()
            }
            if (ch == '\\') {
                upto++
                if (upto == input.length) {
                    throw newParseException("hit EOF inside string literal")
                }
                ch = input[upto]
                when (ch) {
                    'u' -> {
                        upto++
                        if (upto + 4 > input.length) {
                            throw newParseException("hit EOF inside string literal")
                        }
                        val hex = input.substring(upto, upto + 4)
                        val code = hex.toIntOrNull(16)
                            ?: throw newParseException("invalid unicode escape \\u$hex")
                        b.append(code.toChar())
                        upto += 4
                    }
                    '\\', '"', '/' -> {
                        b.append(ch)
                        upto++
                    }
                    else -> throw newParseException("unsupported string escape character \\$ch")
                }
            } else {
                b.append(ch)
                upto++
            }
        }
        throw newParseException("hit EOF inside string literal")
    }

    private fun peek(): Char {
        while (upto < input.length) {
            val ch = input[upto]
            if (isJsonWhitespace(ch)) {
                upto++
                continue
            }
            return ch
        }
        throw newParseException("unexpected EOF")
    }

    private fun scan(expected: Char) {
        while (upto < input.length) {
            val ch = input[upto]
            if (isJsonWhitespace(ch)) {
                upto++
                continue
            }
            if (ch != expected) {
                throw newParseException("expected '$expected' but got '$ch'")
            }
            upto++
            return
        }
        throw newParseException("expected '$expected' but got EOF")
    }

    private fun readEnd() {
        while (upto < input.length) {
            val ch = input[upto]
            if (!isJsonWhitespace(ch)) {
                throw newParseException("unexpected character '$ch' after end of GeoJSON object")
            }
            upto++
        }
    }

    private fun scan(expected: String) {
        if (upto + expected.length > input.length) {
            throw newParseException("expected \"$expected\" but hit EOF")
        }
        val subString = input.substring(upto, upto + expected.length)
        if (subString != expected) {
            throw newParseException("expected \"$expected\" but got \"$subString\"")
        }
        upto += expected.length
    }

    private fun isJsonWhitespace(ch: Char): Boolean =
        ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r'

    private fun newParseException(details: String): GeoParseException {
        val end = min(input.length, upto + 1)
        val fragment = if (upto < 50) {
            input.substring(0, end)
        } else {
            "..." + input.substring(upto - 50, end)
        }
        return GeoParseException(
            "$details at character offset $upto; fragment leading to this:\n$fragment",
            upto,
        )
    }
}

/**
 * Parses Well-Known Text (WKT) geometry strings conforming to OGC 12-063r5 / ISO/IEC 13249-3:2016
 * into Kucene geo objects (`DoubleArray` points, [GeoLine], [Polygon], [GeoRectangle], or nested
 * `Array`s).
 *
 * Ports Apache Lucene's `org.apache.lucene.geo.SimpleWKTShapeParser`.
 */
public object SimpleWKTShapeParser {
    /** WKT `EMPTY` keyword. */
    public const val EMPTY: String = "EMPTY"

    /** Single space separator. */
    public const val SPACE: String = " "

    /** Left parenthesis token. */
    public const val LPAREN: String = "("

    /** Right parenthesis token. */
    public const val RPAREN: String = ")"

    /** Comma separator token. */
    public const val COMMA: String = ","

    /** Case-insensitive `NaN` numeric literal. */
    public const val NAN: String = "NaN"

    private const val NUMBER_DESC = "<NUMBER>"
    private const val EOF_DESC = "END-OF-STREAM"
    private const val EOL_DESC = "END-OF-LINE"

    /** Enumerated WKT geometry types supported by [SimpleWKTShapeParser]. */
    public enum class ShapeType(private val shapeName: String) {
        /** WKT `POINT`. */
        POINT("point"),

        /** WKT `MULTIPOINT`. */
        MULTIPOINT("multipoint"),

        /** WKT `LINESTRING`. */
        LINESTRING("linestring"),

        /** WKT `MULTILINESTRING`. */
        MULTILINESTRING("multilinestring"),

        /** WKT `POLYGON`. */
        POLYGON("polygon"),

        /** WKT `MULTIPOLYGON`. */
        MULTIPOLYGON("multipolygon"),

        /** WKT `GEOMETRYCOLLECTION`. */
        GEOMETRYCOLLECTION("geometrycollection"),

        /** WKT `ENVELOPE` / `BBOX`. */
        ENVELOPE("envelope");

        /** Returns the canonical lowercase WKT keyword for this shape type. */
        public fun typename(): String = shapeName

        /** Returns `"BBOX"` for [ENVELOPE], or the lowercase [shapeName] otherwise. */
        public fun wktName(): String = if (this == ENVELOPE) BBOX else shapeName

        public companion object {
            private const val BBOX = "BBOX"
            private val shapeTypeMap: Map<String, ShapeType> = buildMap {
                for (t in ShapeType.entries) {
                    put(t.shapeName, t)
                }
                put(ENVELOPE.wktName().lowercase(), ENVELOPE)
            }

            /** Resolves a WKT shape name (case-insensitive) to a [ShapeType]. */
            public fun forName(shapename: String): ShapeType =
                shapeTypeMap[shapename.lowercase()]
                    ?: throw IllegalArgumentException("unknown geo_shape [$shapename]")
        }
    }

    private class WktTokenizer(private val input: String) {
        companion object {
            const val TT_EOF = -1
            const val TT_WORD = -3
        }

        private var pos: Int = 0
        private var pushedBack: Boolean = false
        var lineNumber: Int = 1
            private set
        var ttype: Int = 0
            private set
        var sval: String = ""
            private set

        fun pushBack() {
            pushedBack = true
        }

        private fun isWordChar(c: Int): Boolean =
            (c in 'a'.code..'z'.code) ||
                (c in 'A'.code..'Z'.code) ||
                (c in 160..255) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code ||
                c == '+'.code ||
                c == '.'.code

        fun nextToken(): Int {
            if (pushedBack) {
                pushedBack = false
                return ttype
            }
            val n = input.length
            while (pos < n) {
                val ch = input[pos]
                val code = ch.code
                if (code <= ' '.code) {
                    if (ch == '\n') {
                        lineNumber++
                    } else if (ch == '\r') {
                        lineNumber++
                        if (pos + 1 < n && input[pos + 1] == '\n') {
                            pos++
                        }
                    }
                    pos++
                    continue
                }
                if (ch == '#') {
                    while (pos < n && input[pos] != '\n' && input[pos] != '\r') {
                        pos++
                    }
                    continue
                }
                if (isWordChar(code)) {
                    val start = pos
                    while (pos < n && isWordChar(input[pos].code)) {
                        pos++
                    }
                    sval = input.substring(start, pos)
                    ttype = TT_WORD
                    return ttype
                }
                pos++
                sval = ch.toString()
                ttype = code
                return ttype
            }
            sval = ""
            ttype = TT_EOF
            return ttype
        }
    }

    /**
     * Parses a WKT geometry string without restricting the top-level [ShapeType].
     *
     * @throws GeoParseException if the WKT text is malformed.
     */
    public fun parse(wkt: String): Any? = parseExpectedType(wkt, null)

    /**
     * Parses a WKT geometry string, verifying the top-level geometry matches [shapeType] when
     * `shapeType != null && shapeType != ShapeType.GEOMETRYCOLLECTION`.
     *
     * @throws GeoParseException if the WKT text is malformed or does not match [shapeType].
     */
    public fun parseExpectedType(wkt: String, shapeType: ShapeType?): Any? {
        val tokenizer = WktTokenizer(wkt)
        val geometry = parseGeometry(tokenizer, shapeType)
        checkEOF(tokenizer)
        return geometry
    }

    private fun parseGeometry(stream: WktTokenizer, shapeType: ShapeType?): Any? {
        val type = ShapeType.forName(nextWord(stream))
        if (shapeType != null && shapeType != ShapeType.GEOMETRYCOLLECTION) {
            if (type.wktName() != shapeType.wktName()) {
                throw GeoParseException(
                    "Expected geometry type: [$shapeType], but found: [$type]",
                    stream.lineNumber,
                )
            }
        }
        return when (type) {
            ShapeType.POINT -> parsePoint(stream)
            ShapeType.MULTIPOINT -> parseMultiPoint(stream)
            ShapeType.LINESTRING -> parseLine(stream)
            ShapeType.MULTILINESTRING -> parseMultiLine(stream)
            ShapeType.POLYGON -> parsePolygon(stream)
            ShapeType.MULTIPOLYGON -> parseMultiPolygon(stream)
            ShapeType.ENVELOPE -> parseBBox(stream)
            ShapeType.GEOMETRYCOLLECTION -> parseGeometryCollection(stream)
        }
    }

    private fun parsePoint(stream: WktTokenizer): DoubleArray? {
        if (nextEmptyOrOpen(stream) == EMPTY) return null
        val pt = doubleArrayOf(nextNumber(stream), nextNumber(stream))
        if (isNumberNext(stream)) {
            nextNumber(stream)
        }
        nextCloser(stream)
        return pt
    }

    private fun parseCoordinates(
        stream: WktTokenizer,
        lats: MutableList<Double>,
        lons: MutableList<Double>,
    ) {
        var isOpenParen = false
        if (isNumberNext(stream) || run {
                isOpenParen = nextWord(stream) == LPAREN
                isOpenParen
            }
        ) {
            parseCoordinate(stream, lats, lons)
        }

        while (nextCloserOrComma(stream) == COMMA) {
            isOpenParen = false
            if (isNumberNext(stream) || run {
                    isOpenParen = nextWord(stream) == LPAREN
                    isOpenParen
                }
            ) {
                parseCoordinate(stream, lats, lons)
            }
            if (isOpenParen && nextCloser(stream) != RPAREN) {
                throw GeoParseException(
                    "expected: [$RPAREN] but found: [${tokenString(stream)}]",
                    stream.lineNumber,
                )
            }
        }

        if (isOpenParen && nextCloser(stream) != RPAREN) {
            throw GeoParseException(
                "expected: [$RPAREN] but found: [${tokenString(stream)}]",
                stream.lineNumber,
            )
        }
    }

    private fun parseCoordinate(
        stream: WktTokenizer,
        lats: MutableList<Double>,
        lons: MutableList<Double>,
    ) {
        lons.add(nextNumber(stream))
        lats.add(nextNumber(stream))
        if (isNumberNext(stream)) {
            nextNumber(stream)
        }
    }

    private fun parseMultiPoint(stream: WktTokenizer): Array<DoubleArray>? {
        val token = nextEmptyOrOpen(stream)
        if (token == EMPTY) return null
        val lats = ArrayList<Double>()
        val lons = ArrayList<Double>()
        parseCoordinates(stream, lats, lons)
        return Array(lats.size) { i -> doubleArrayOf(lons[i], lats[i]) }
    }

    private fun parseLine(stream: WktTokenizer): GeoLine? {
        val token = nextEmptyOrOpen(stream)
        if (token == EMPTY) return null
        val lats = ArrayList<Double>()
        val lons = ArrayList<Double>()
        parseCoordinates(stream, lats, lons)
        return GeoLine(lats.toDoubleArray(), lons.toDoubleArray())
    }

    private fun parseMultiLine(stream: WktTokenizer): Array<GeoLine>? {
        val token = nextEmptyOrOpen(stream)
        if (token == EMPTY) return null
        val lines = ArrayList<GeoLine>()
        parseLine(stream)?.let { lines.add(it) }
        while (nextCloserOrComma(stream) == COMMA) {
            parseLine(stream)?.let { lines.add(it) }
        }
        return lines.toTypedArray()
    }

    private fun parsePolygonHole(stream: WktTokenizer): Polygon {
        val lats = ArrayList<Double>()
        val lons = ArrayList<Double>()
        parseCoordinates(stream, lats, lons)
        return Polygon(lats.toDoubleArray(), lons.toDoubleArray())
    }

    private fun parsePolygon(stream: WktTokenizer): Polygon? {
        if (nextEmptyOrOpen(stream) == EMPTY) return null
        nextOpener(stream)
        val lats = ArrayList<Double>()
        val lons = ArrayList<Double>()
        parseCoordinates(stream, lats, lons)
        val holes = ArrayList<Polygon>()
        while (nextCloserOrComma(stream) == COMMA) {
            holes.add(parsePolygonHole(stream))
        }
        return Polygon(lats.toDoubleArray(), lons.toDoubleArray(), holes)
    }

    private fun parseMultiPolygon(stream: WktTokenizer): Array<Polygon>? {
        val token = nextEmptyOrOpen(stream)
        if (token == EMPTY) return null
        val polygons = ArrayList<Polygon>()
        parsePolygon(stream)?.let { polygons.add(it) }
        while (nextCloserOrComma(stream) == COMMA) {
            parsePolygon(stream)?.let { polygons.add(it) }
        }
        return polygons.toTypedArray()
    }

    private fun parseBBox(stream: WktTokenizer): GeoRectangle? {
        if (nextEmptyOrOpen(stream) == EMPTY) return null
        val minLon = nextNumber(stream)
        nextComma(stream)
        val maxLon = nextNumber(stream)
        nextComma(stream)
        val maxLat = nextNumber(stream)
        nextComma(stream)
        val minLat = nextNumber(stream)
        nextCloser(stream)
        return GeoRectangle(minLat, maxLat, minLon, maxLon)
    }

    private fun parseGeometryCollection(stream: WktTokenizer): Array<Any?>? {
        if (nextEmptyOrOpen(stream) == EMPTY) return null
        val geometries = ArrayList<Any?>()
        geometries.add(parseGeometry(stream, ShapeType.GEOMETRYCOLLECTION))
        while (nextCloserOrComma(stream) == COMMA) {
            geometries.add(parseGeometry(stream, null))
        }
        return geometries.toTypedArray()
    }

    private fun nextWord(stream: WktTokenizer): String = when (stream.nextToken()) {
        WktTokenizer.TT_WORD -> {
            val word = stream.sval
            if (word.equals(EMPTY, ignoreCase = true)) EMPTY else word
        }
        '('.code -> LPAREN
        ')'.code -> RPAREN
        ','.code -> COMMA
        else -> throw GeoParseException(
            "expected word but found: ${tokenString(stream)}",
            stream.lineNumber,
        )
    }

    private fun nextNumber(stream: WktTokenizer): Double {
        if (stream.nextToken() == WktTokenizer.TT_WORD) {
            return if (stream.sval.equals(NAN, ignoreCase = true)) {
                Double.NaN
            } else {
                try {
                    stream.sval.toDouble()
                } catch (_: NumberFormatException) {
                    throw GeoParseException("invalid number found: ${stream.sval}", stream.lineNumber)
                }
            }
        }
        throw GeoParseException(
            "expected number but found: ${tokenString(stream)}",
            stream.lineNumber,
        )
    }

    private fun tokenString(stream: WktTokenizer): String = when (stream.ttype) {
        WktTokenizer.TT_WORD -> stream.sval
        WktTokenizer.TT_EOF -> EOF_DESC
        else -> "'${stream.ttype.toChar()}'"
    }

    private fun isNumberNext(stream: WktTokenizer): Boolean {
        val type = stream.nextToken()
        stream.pushBack()
        return type == WktTokenizer.TT_WORD
    }

    private fun nextEmptyOrOpen(stream: WktTokenizer): String {
        val next = nextWord(stream)
        if (next == EMPTY || next == LPAREN) return next
        throw GeoParseException(
            "expected $EMPTY or $LPAREN but found: ${tokenString(stream)}",
            stream.lineNumber,
        )
    }

    private fun nextCloser(stream: WktTokenizer): String {
        if (nextWord(stream) == RPAREN) return RPAREN
        throw GeoParseException(
            "expected $RPAREN but found: ${tokenString(stream)}",
            stream.lineNumber,
        )
    }

    private fun nextComma(stream: WktTokenizer): String {
        if (nextWord(stream) == COMMA) return COMMA
        throw GeoParseException(
            "expected $COMMA but found: ${tokenString(stream)}",
            stream.lineNumber,
        )
    }

    private fun nextOpener(stream: WktTokenizer): String {
        if (nextWord(stream) == LPAREN) return LPAREN
        throw GeoParseException(
            "expected $LPAREN but found: ${tokenString(stream)}",
            stream.lineNumber,
        )
    }

    private fun nextCloserOrComma(stream: WktTokenizer): String {
        val token = nextWord(stream)
        if (token == COMMA || token == RPAREN) return token
        throw GeoParseException(
            "expected $COMMA or $RPAREN but found: ${tokenString(stream)}",
            stream.lineNumber,
        )
    }

    private fun checkEOF(stream: WktTokenizer) {
        if (stream.nextToken() != WktTokenizer.TT_EOF) {
            throw GeoParseException(
                "expected end of WKT string but found additional text: ${tokenString(stream)}",
                stream.lineNumber,
            )
        }
    }
}
