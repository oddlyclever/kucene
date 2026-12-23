package com.oddlyclever.kucene.spatial.shape

/**
 * Spatial coordinate-system configuration, factory facade, and shape serialization codec matching
 * Spatial4j's `SpatialContext` / `SpatialContextFactory`.
 */
public open class SpatialContextFactory {
    /** Whether coordinates live on a spherical/geodetic globe (`true`) or flat Cartesian plane (`false`). */
    public var geo: Boolean = true

    /** Distance calculation strategy; defaults to [HaversineDistCalc] for geo or [CartesianDistCalc] for planar. */
    public var distCalc: DistanceCalculator? = null

    /** Optional custom world bounds rectangle. */
    public var worldBounds: Rectangle? = null

    /** Whether longitudes outside `[-180, 180]` are wrapped instead of rejected. */
    public var normWrapLongitude: Boolean = false

    /** Factory hook creating the context's [ShapeFactory]. */
    public open fun makeShapeFactory(ctx: SpatialContext): ShapeFactory =
        ShapeFactoryImpl(ctx, normWrapLongitude)

    /** Factory hook creating the context's [BinaryCodec]. */
    public open fun makeBinaryCodec(ctx: SpatialContext): BinaryCodec =
        BinaryCodec(ctx)

    /** Constructs a configured [SpatialContext] instance from this factory. */
    public open fun newSpatialContext(): SpatialContext {
        if (distCalc == null) {
            distCalc = if (geo) HaversineDistCalc() else CartesianDistCalc()
        }
        return SpatialContext(this)
    }
}

/**
 * Central entry point for creating shapes, measuring distances, and parsing/serializing WKT and
 * binary shapes, matching Spatial4j's `SpatialContext`.
 */
public open class SpatialContext(factory: SpatialContextFactory) {
    private val geo: Boolean = factory.geo
    private val calculator: DistanceCalculator =
        factory.distCalc ?: if (geo) HaversineDistCalc() else CartesianDistCalc()
    private val worldBounds: Rectangle = factory.worldBounds
        ?: if (geo) {
            RectangleImpl(-180.0, 180.0, -90.0, 90.0, this)
        } else {
            RectangleImpl(
                -Double.MAX_VALUE,
                Double.MAX_VALUE,
                -Double.MAX_VALUE,
                Double.MAX_VALUE,
                this,
            )
        }
    private val shapeFactory: ShapeFactory
    private val binaryCodec: BinaryCodec

    init {
        this.shapeFactory = factory.makeShapeFactory(this)
        this.binaryCodec = factory.makeBinaryCodec(this)
    }

    /** Returns `true` if this context uses spherical/geodetic longitude-latitude coordinates. */
    public fun isGeo(): Boolean = geo

    /** Returns the [DistanceCalculator] configured for this context. */
    public fun getDistCalc(): DistanceCalculator = calculator

    /** Returns the bounding [Rectangle] enclosing all valid coordinates in this context. */
    public fun getWorldBounds(): Rectangle = worldBounds

    /** Returns the [ShapeFactory] bound to this context. */
    public fun getShapeFactory(): ShapeFactory = shapeFactory

    /** Returns the [BinaryCodec] used to serialize shapes for DocValues storage. */
    public fun getBinaryCodec(): BinaryCodec = binaryCodec

    /** Formats [shape] into a WKT/Spatial4j string representation. */
    public fun toString(shape: Shape): String = WktShapeCodec.writeShape(shape)

    /** Parses WKT / Spatial4j shape syntax (e.g. `POINT(...)`, `ENVELOPE(...)`, `BUFFER(POINT(...), d)`). */
    public fun readShapeFromWkt(wkt: String): Shape = WktShapeCodec.readShape(wkt, this)

    public companion object {
        /** Default spherical geographic context (`geo=true`, Haversine, world bounds `[-180..180, -90..90]`). */
        public val GEO: SpatialContext = SpatialContextFactory().newSpatialContext()

        /** Default unbounded Euclidean Cartesian context (`geo=false`). */
        public val GEO_FALSE: SpatialContext = SpatialContextFactory().apply { geo = false }.newSpatialContext()
    }
}

/**
 * Pure-Kotlin binary codec encoding and decoding Spatial4j core shapes (`Point`, `Rectangle`,
 * `Circle`, `ShapeCollection`), matching Spatial4j's `BinaryCodec` wire layout.
 */
public open class BinaryCodec(protected val ctx: SpatialContext) {
    /** Encodes [shape] to a compact big-endian byte array. */
    public fun writeShape(shape: Shape): ByteArray {
        val out = ByteArrayBuilder()
        writeShapeTo(out, shape)
        return out.toByteArray()
    }

    /** Encodes [shape] into [out]. */
    protected open fun writeShapeTo(out: ByteArrayBuilder, shape: Shape) {
        when (shape) {
            is Point -> {
                out.writeByte(TYPE_POINT)
                writeDim(out, shape.getX())
                writeDim(out, shape.getY())
            }
            is Rectangle -> {
                out.writeByte(TYPE_BBOX)
                writeDim(out, shape.getMinX())
                writeDim(out, shape.getMaxX())
                writeDim(out, shape.getMinY())
                writeDim(out, shape.getMaxY())
            }
            is Circle -> {
                out.writeByte(TYPE_CIRCLE)
                writeDim(out, shape.getCenter().getX())
                writeDim(out, shape.getCenter().getY())
                writeDim(out, shape.getRadius())
            }
            is ShapeCollection<*> -> {
                out.writeByte(TYPE_COLL)
                out.writeInt(shape.size())
                for (i in 0 until shape.size()) {
                    writeShapeTo(out, shape[i])
                }
            }
            else -> {
                if (!writeType(out, shape)) {
                    throw InvalidShapeException("Unsupported shape type for binary encoding: ${shape::class}")
                }
            }
        }
    }

    /** Subclass hook for custom shape encoding (e.g. Geo3D shapes). */
    protected open fun writeType(out: ByteArrayBuilder, shape: Shape): Boolean = false

    /** Decodes a shape serialized by [writeShape]. */
    public fun readShape(bytes: ByteArray): Shape {
        val reader = ByteArrayReader(bytes)
        return readShapeFrom(reader)
    }

    /** Decodes the next shape from [reader]. */
    protected open fun readShapeFrom(reader: ByteArrayReader): Shape {
        return when (val type = reader.readByte()) {
            TYPE_POINT -> ctx.getShapeFactory().pointXY(readDim(reader), readDim(reader))
            TYPE_BBOX -> ctx.getShapeFactory().rect(
                readDim(reader),
                readDim(reader),
                readDim(reader),
                readDim(reader),
            )
            TYPE_CIRCLE -> ctx.getShapeFactory().circle(
                readDim(reader),
                readDim(reader),
                readDim(reader),
            )
            TYPE_COLL -> {
                val count = reader.readInt()
                val list = ArrayList<Shape>(count)
                repeat(count) {
                    list.add(readShapeFrom(reader))
                }
                ctx.getShapeFactory().multiShape(list)
            }
            else -> readShapeByType(type, reader)
                ?: throw InvalidShapeException("Unknown binary shape type tag: $type")
        }
    }

    /** Subclass hook for decoding custom shape tags. */
    protected open fun readShapeByType(type: Byte, reader: ByteArrayReader): Shape? = null

    /** Writes an IEEE-754 big-endian double. */
    public fun writeDim(out: ByteArrayBuilder, v: Double): Unit = out.writeLong(v.toRawBits())

    /** Reads an IEEE-754 big-endian double. */
    public fun readDim(reader: ByteArrayReader): Double = Double.fromBits(reader.readLong())

    public companion object {
        internal const val TYPE_POINT: Byte = 1
        internal const val TYPE_BBOX: Byte = 2
        internal const val TYPE_CIRCLE: Byte = 3
        internal const val TYPE_COLL: Byte = 4
        internal const val TYPE_GEOM: Byte = 5
    }
}

/** Lightweight big-endian byte buffer for binary shape serialization in common KMP code. */
public class ByteArrayBuilder(initialCapacity: Int = 128) {
    private var buf = ByteArray(initialCapacity)
    private var len = 0

    private fun ensure(needed: Int) {
        if (len + needed <= buf.size) return
        val newCap = maxOf(buf.size * 2, len + needed)
        buf = buf.copyOf(newCap)
    }

    /** Appends a single byte. */
    public fun writeByte(b: Byte) {
        ensure(1)
        buf[len++] = b
    }

    /** Appends a raw byte array. */
    public fun writeBytes(bytes: ByteArray) {
        ensure(bytes.size)
        bytes.copyInto(buf, len)
        len += bytes.size
    }

    /** Appends a big-endian 32-bit integer. */
    public fun writeInt(v: Int) {
        ensure(4)
        buf[len++] = (v ushr 24).toByte()
        buf[len++] = (v ushr 16).toByte()
        buf[len++] = (v ushr 8).toByte()
        buf[len++] = v.toByte()
    }

    /** Appends a big-endian 64-bit integer. */
    public fun writeLong(v: Long) {
        ensure(8)
        buf[len++] = (v ushr 56).toByte()
        buf[len++] = (v ushr 48).toByte()
        buf[len++] = (v ushr 40).toByte()
        buf[len++] = (v ushr 32).toByte()
        buf[len++] = (v ushr 24).toByte()
        buf[len++] = (v ushr 16).toByte()
        buf[len++] = (v ushr 8).toByte()
        buf[len++] = v.toByte()
    }

    /** Appends a UTF-8 string prefixed by its 32-bit byte length. */
    public fun writeString(s: String) {
        val bytes = s.encodeToByteArray()
        writeInt(bytes.size)
        writeBytes(bytes)
    }

    /** Returns an exact-sized copy of written bytes. */
    public fun toByteArray(): ByteArray = buf.copyOf(len)
}

/** Big-endian byte array reader paired with [ByteArrayBuilder]. */
public class ByteArrayReader(private val bytes: ByteArray) {
    private var pos = 0

    /** Returns remaining unread byte count. */
    public fun remaining(): Int = bytes.size - pos

    /** Reads one byte. */
    public fun readByte(): Byte {
        if (pos >= bytes.size) throw InvalidShapeException("Unexpected end of binary shape stream")
        return bytes[pos++]
    }

    /** Reads [count] bytes into a new array. */
    public fun readBytes(count: Int): ByteArray {
        if (pos + count > bytes.size) throw InvalidShapeException("Unexpected end of binary shape stream")
        return bytes.copyOfRange(pos, pos + count).also { pos += count }
    }

    /** Reads a big-endian 32-bit integer. */
    public fun readInt(): Int {
        if (pos + 4 > bytes.size) throw InvalidShapeException("Unexpected end of binary shape stream")
        return ((bytes[pos++].toInt() and 0xFF) shl 24) or
            ((bytes[pos++].toInt() and 0xFF) shl 16) or
            ((bytes[pos++].toInt() and 0xFF) shl 8) or
            (bytes[pos++].toInt() and 0xFF)
    }

    /** Reads a big-endian 64-bit integer. */
    public fun readLong(): Long {
        if (pos + 8 > bytes.size) throw InvalidShapeException("Unexpected end of binary shape stream")
        var v = 0L
        repeat(8) {
            v = (v shl 8) or (bytes[pos++].toLong() and 0xFFL)
        }
        return v
    }

    /** Reads a length-prefixed UTF-8 string. */
    public fun readString(): String = readBytes(readInt()).decodeToString()
}

/** Minimal WKT & Spatial4j text codec for points, envelopes, and buffered circles. */
internal object WktShapeCodec {
    fun writeShape(shape: Shape): String = when (shape) {
        is Point -> "POINT (${shape.getX()} ${shape.getY()})"
        is Rectangle ->
            "ENVELOPE (${shape.getMinX()}, ${shape.getMaxX()}, ${shape.getMaxY()}, ${shape.getMinY()})"
        is Circle ->
            "BUFFER (POINT (${shape.getCenter().getX()} ${shape.getCenter().getY()}), ${shape.getRadius()})"
        is ShapeCollection<*> ->
            "GEOMETRYCOLLECTION (${shape.shapes.joinToString(", ") { writeShape(it) }})"
        else -> shape.toString()
    }

    fun readShape(raw: String, ctx: SpatialContext): Shape {
        val text = raw.trim()
        val open = text.indexOf('(')
        val close = text.lastIndexOf(')')
        if (open > 0 && close == text.length - 1) {
            val header = text.substring(0, open).trim().uppercase()
            val body = text.substring(open + 1, close).trim()
            when (header) {
                "POINT" -> {
                    val coords = splitNumbers(body)
                    require(coords.size == 2) { "Expected 2 numbers in POINT, got: $raw" }
                    return ctx.getShapeFactory().pointXY(coords[0], coords[1])
                }
                "ENVELOPE" -> {
                    val coords = splitNumbers(body)
                    require(coords.size == 4) { "Expected 4 numbers in ENVELOPE(minX,maxX,maxY,minY), got: $raw" }
                    // WKT ENVELOPE order in Spatial4j / OGC is (minX, maxX, maxY, minY)
                    return ctx.getShapeFactory().rect(coords[0], coords[1], coords[3], coords[2])
                }
                "BUFFER" -> {
                    val lastComma = body.lastIndexOf(',')
                    require(lastComma > 0) { "Invalid BUFFER syntax: $raw" }
                    val inner = readShape(body.substring(0, lastComma).trim(), ctx)
                    val dist = body.substring(lastComma + 1).trim().toDouble()
                    return inner.getBuffered(dist, ctx)
                }
                "CIRCLE" -> {
                    val nums = splitNumbers(body)
                    require(nums.size == 3) { "Expected 3 numbers in CIRCLE(x, y, d), got: $raw" }
                    return ctx.getShapeFactory().circle(nums[0], nums[1], nums[2])
                }
            }
        }
        // Fallback: comma/space separated lon/lat pair or rect minX minY maxX maxY
        val parts = text.split(',', ' ', '\t', '\n').filter { it.isNotEmpty() }
        if (parts.size == 2) {
            val y = parts[0].toDoubleOrNull()
            val x = parts[1].toDoubleOrNull()
            if (x != null && y != null) {
                return ctx.getShapeFactory().pointXY(x, y)
            }
        }
        throw InvalidShapeException("Cannot parse shape WKT: $raw")
    }

    private fun splitNumbers(body: String): List<Double> =
        body.split(',', ' ', '\t', '\n')
            .filter { it.isNotEmpty() }
            .map {
                it.toDoubleOrNull() ?: throw InvalidShapeException("Invalid numeric coordinate: '$it'")
            }
}
