package com.oddlyclever.kucene

/** How an indexed shape must relate to a [LatLonShapeQuery] geometry, like Lucene's `ShapeField.QueryRelation`. */
public enum class ShapeRelation {
    /** The shape and the geometry share at least one point. */
    Intersects,

    /** The shape lies entirely inside the geometry. */
    Within,

    /** The shape and the geometry share no point. */
    Disjoint,

    /** The shape entirely contains the geometry. */
    Contains,
}

/** A query geometry for [LatLonShapeQuery]. */
public sealed interface LatLonShapeGeometry {
    /** A latitude/longitude box; [minLongitude] above [maxLongitude] crosses the dateline. */
    public data class Box(
        public val minLatitude: Double,
        public val maxLatitude: Double,
        public val minLongitude: Double,
        public val maxLongitude: Double,
    ) : LatLonShapeGeometry {
        init {
            GeoEncoding.checkLatitude(minLatitude)
            GeoEncoding.checkLatitude(maxLatitude)
            GeoEncoding.checkLongitude(minLongitude)
            GeoEncoding.checkLongitude(maxLongitude)
            require(minLatitude <= maxLatitude) { "maxLat cannot be less than minLat" }
        }
    }

    /** A polygon, with any holes it carries. */
    public data class PolygonShape(public val polygon: Polygon) : LatLonShapeGeometry

    /** A single point. */
    public data class Point(public val latitude: Double, public val longitude: Double) : LatLonShapeGeometry {
        init {
            GeoEncoding.checkLatitude(latitude)
            GeoEncoding.checkLongitude(longitude)
        }
    }
}

/**
 * Matches documents whose `LatLonShape` in [field] (Lucene's triangle-encoded points, lines and polygons) has
 * [relation] to [geometry], with constant score `1.0`, like `LatLonShape.newBoxQuery`, `newPolygonQuery` and
 * `newPointQuery`. Index shapes with [LatLonShapeEncoding], or read ones Lucene wrote.
 */
public data class LatLonShapeQuery(public val field: String, public val relation: ShapeRelation, public val geometry: LatLonShapeGeometry) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.shapeLeafDocs(field) { ShapeSearch.matches(this, it) })


    init {
        if (geometry is LatLonShapeGeometry.Box && relation == ShapeRelation.Contains) {
            require(geometry.minLongitude <= geometry.maxLongitude) { "CONTAINS with a dateline-crossing box is not supported" }
        }
    }
}

/** A query geometry for [XYShapeQuery], in cartesian coordinates. */
public sealed interface XYShapeGeometry {
    /** A rectangle, like Lucene's `XYRectangle`. */
    public data class Rectangle(public val minX: Float, public val maxX: Float, public val minY: Float, public val maxY: Float) : XYShapeGeometry {
        init {
            require(minX <= maxX) { "minX must be lower than maxX, got $minX > $maxX" }
            require(minY <= maxY) { "minY must be lower than maxY, got $minY > $maxY" }
            for (v in listOf(minX, maxX, minY, maxY)) XYEncoding.encode(v)
        }
    }

    /** A polygon, with any holes it carries. */
    public data class PolygonShape(public val polygon: XYPolygon) : XYShapeGeometry

    /** A single point. */
    public data class Point(public val x: Float, public val y: Float) : XYShapeGeometry {
        init {
            XYEncoding.encode(x)
            XYEncoding.encode(y)
        }
    }
}

/**
 * Matches documents whose `XYShape` in [field] has [relation] to [geometry], with constant score `1.0`, like
 * Lucene's `XYShape.newBoxQuery`, `newPolygonQuery` and `newPointQuery`. Index shapes with [XYShapeEncoding].
 */
public data class XYShapeQuery(public val field: String, public val relation: ShapeRelation, public val geometry: XYShapeGeometry) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.shapeLeafDocs(field) { ShapeSearch.matches(this, it) })

    override fun visit(visitor: QueryVisitor) {
        if (visitor.acceptField(field)) visitor.visitLeaf(this)
    }
}

/**
 * Spatial query evaluating arbitrary [XYGeometry] collections against indexed cartesian `XYShape`
 * triangles, backing multi-geometry [XYShape.newGeometryQuery] calls.
 */
public data class XYComponentShapeQuery(
    public val field: String,
    public val relation: ShapeRelation,
    public val geometries: List<XYGeometry>,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(
            this,
            boost,
            searcher.shapeLeafDocs(field) { triangles ->
                ShapeSearch.matchesComponent(XYGeometry.create(*geometries.toTypedArray()), relation, triangles)
            },
        )

    override fun visit(visitor: QueryVisitor) {
        if (visitor.acceptField(field)) visitor.visitLeaf(this)
    }
}

// ---- Component2D ports (x = longitude, y = latitude) ----

/**
 * Three-valued containment result for a query geometry relative to an indexed triangle or edge,
 * matching Apache Lucene's `org.apache.lucene.geo.Component2D.WithinRelation`.
 */
public enum class WithinRelation {
    /** Geometry may be within the indexed shape pending boundary containment checks. */
    Candidate,

    /** Geometry is definitely not within the indexed shape. */
    NotWithin,

    /** Geometry is completely disjoint from the tested primitive. */
    Disjoint,
}

internal object Geo2D {
    fun orient(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Int {
        val v1 = (bx - ax) * (cy - ay)
        val v2 = (cx - ax) * (by - ay)
        return if (v1 > v2) 1 else if (v1 < v2) -1 else 0
    }

    fun lineCrossesLine(a1x: Double, a1y: Double, b1x: Double, b1y: Double, a2x: Double, a2y: Double, b2x: Double, b2y: Double): Boolean =
        orient(a2x, a2y, b2x, b2y, a1x, a1y) * orient(a2x, a2y, b2x, b2y, b1x, b1y) < 0 &&
            orient(a1x, a1y, b1x, b1y, a2x, a2y) * orient(a1x, a1y, b1x, b1y, b2x, b2y) < 0

    fun lineCrossesLineWithBoundary(a1x: Double, a1y: Double, b1x: Double, b1y: Double, a2x: Double, a2y: Double, b2x: Double, b2y: Double): Boolean =
        orient(a2x, a2y, b2x, b2y, a1x, a1y) * orient(a2x, a2y, b2x, b2y, b1x, b1y) <= 0 &&
            orient(a1x, a1y, b1x, b1y, a2x, a2y) * orient(a1x, a1y, b1x, b1y, b2x, b2y) <= 0

    fun disjoint(minX1: Double, maxX1: Double, minY1: Double, maxY1: Double, minX2: Double, maxX2: Double, minY2: Double, maxY2: Double): Boolean =
        maxY1 < minY2 || minY1 > maxY2 || maxX1 < minX2 || minX1 > maxX2

    fun within(minX1: Double, maxX1: Double, minY1: Double, maxY1: Double, minX2: Double, maxX2: Double, minY2: Double, maxY2: Double): Boolean =
        minY2 <= minY1 && maxY2 >= maxY1 && minX2 <= minX1 && maxX2 >= maxX1

    fun containsPoint(x: Double, y: Double, minX: Double, maxX: Double, minY: Double, maxY: Double): Boolean =
        x >= minX && x <= maxX && y >= minY && y <= maxY

    fun pointInTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, x: Double, y: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean {
        if (!(x >= minX && x <= maxX && y >= minY && y <= maxY)) return false
        val a = orient(x, y, aX, aY, bX, bY)
        val b = orient(x, y, bX, bY, cX, cY)
        if (a == 0 || b == 0 || (a < 0) == (b < 0)) {
            val c = orient(x, y, cX, cY, aX, aY)
            return c == 0 || ((c < 0) == (b < 0 || a < 0))
        }
        return false
    }
}

/**
 * Three-valued spatial relation between an indexed/doc-values bounding box cell and a query
 * geometry, matching Apache Lucene's `PointValues.Relation`.
 */
public enum class ShapeDocValuesRelation {
    /** The cell bounding box is completely outside the query geometry. */
    CELL_OUTSIDE_QUERY,

    /** The cell bounding box is completely contained inside the query geometry. */
    CELL_INSIDE_QUERY,

    /** The cell bounding box crosses or touches the query geometry boundary. */
    CELL_CROSSES_QUERY,
}

/**
 * Compiled 2D spatial component tree supporting point-in-geometry, line, triangle, and box relation
 * predicates, matching Apache Lucene's `org.apache.lucene.geo.Component2D`.
 */
public abstract class Component2D {
    /** Minimum X (or longitude) extent of this component. */
    public abstract val minX: Double

    /** Maximum X (or longitude) extent of this component. */
    public abstract val maxX: Double

    /** Minimum Y (or latitude) extent of this component. */
    public abstract val minY: Double

    /** Maximum Y (or latitude) extent of this component. */
    public abstract val maxY: Double

    /** Computes the spatial relation against the query bounding box `[minX, maxX] x [minY, maxY]`. */
    public abstract fun relate(minX: Double, maxX: Double, minY: Double, maxY: Double): ShapeDocValuesRelation

    /** Returns `true` if point `(x, y)` lies inside or on the boundary of this component. */
    public abstract fun contains(x: Double, y: Double): Boolean

    /** Returns `true` if line segment `(aX, aY)-(bX, bY)` intersects this component. */
    public abstract fun intersectsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double): Boolean

    /** Returns `true` if triangle `(a, b, c)` intersects this component. */
    public abstract fun intersectsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean

    /** Returns `true` if line segment `(aX, aY)-(bX, bY)` is wholly contained in this component. */
    public abstract fun containsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double): Boolean

    /** Returns `true` if triangle `(a, b, c)` is wholly contained in this component. */
    public abstract fun containsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean

    /** Evaluates `WITHIN` relation against point `(x, y)`. */
    public abstract fun withinPoint(x: Double, y: Double): WithinRelation

    /** Evaluates `WITHIN` relation against line segment `(a, b)` with edge flag [ab]. */
    public abstract fun withinLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double): WithinRelation

    /** Evaluates `WITHIN` relation against triangle `(a, b, c)` with edge flags `[ab, bc, ca]`. */
    public abstract fun withinTriangle(
        minX: Double, maxX: Double, minY: Double, maxY: Double,
        aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double, bc: Boolean, cX: Double, cY: Double, ca: Boolean,
    ): WithinRelation

    /** Convenience overload deriving segment bounding box before calling [intersectsLine]. */
    public fun intersectsLine(aX: Double, aY: Double, bX: Double, bY: Double): Boolean =
        intersectsLine(minOf(aX, bX), maxOf(aX, bX), minOf(aY, bY), maxOf(aY, bY), aX, aY, bX, bY)

    /** Convenience overload deriving triangle bounding box before calling [intersectsTriangle]. */
    public fun intersectsTriangle(aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean =
        intersectsTriangle(
            minOf(aX, minOf(bX, cX)),
            maxOf(aX, maxOf(bX, cX)),
            minOf(aY, minOf(bY, cY)),
            maxOf(aY, maxOf(bY, cY)),
            aX, aY, bX, bY, cX, cY,
        )

    /** Convenience overload deriving segment bounding box before calling [containsLine]. */
    public fun containsLine(aX: Double, aY: Double, bX: Double, bY: Double): Boolean =
        containsLine(minOf(aX, bX), maxOf(aX, bX), minOf(aY, bY), maxOf(aY, bY), aX, aY, bX, bY)

    /** Convenience overload deriving triangle bounding box before calling [containsTriangle]. */
    public fun containsTriangle(aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean =
        containsTriangle(
            minOf(aX, minOf(bX, cX)),
            maxOf(aX, maxOf(bX, cX)),
            minOf(aY, minOf(bY, cY)),
            maxOf(aY, maxOf(bY, cY)),
            aX, aY, bX, bY, cX, cY,
        )

    /** Convenience overload deriving segment bounding box before calling [withinLine]. */
    public fun withinLine(aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double): WithinRelation =
        withinLine(minOf(aX, bX), maxOf(aX, bX), minOf(aY, bY), maxOf(aY, bY), aX, aY, ab, bX, bY)

    /** Convenience overload deriving triangle bounding box before calling [withinTriangle]. */
    public fun withinTriangle(
        aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double, bc: Boolean, cX: Double, cY: Double, ca: Boolean,
    ): WithinRelation =
        withinTriangle(
            minOf(aX, minOf(bX, cX)),
            maxOf(aX, maxOf(bX, cX)),
            minOf(aY, minOf(bY, cY)),
            maxOf(aY, maxOf(bY, cY)),
            aX, aY, ab, bX, bY, bc, cX, cY, ca,
        )

    public companion object {
        /** Returns `true` if two axis-aligned rectangles `[axMin..axMax] x [ayMin..ayMax]` and `[bxMin..bxMax] x [byMin..byMax]` are disjoint. */
        public fun disjoint(
            axMin: Double, axMax: Double, ayMin: Double, ayMax: Double,
            bxMin: Double, bxMax: Double, byMin: Double, byMax: Double,
        ): Boolean = Geo2D.disjoint(axMin, axMax, ayMin, ayMax, bxMin, bxMax, byMin, byMax)

        /** Returns `true` if rectangle `A` is wholly inside rectangle `B`. */
        public fun within(
            axMin: Double, axMax: Double, ayMin: Double, ayMax: Double,
            bxMin: Double, bxMax: Double, byMin: Double, byMax: Double,
        ): Boolean = Geo2D.within(axMin, axMax, ayMin, ayMax, bxMin, bxMax, byMin, byMax)

        /** Returns `true` if point `(x, y)` lies inside or on `[minX..maxX] x [minY..maxY]`. */
        public fun containsPoint(
            x: Double, y: Double,
            minX: Double, maxX: Double, minY: Double, maxY: Double,
        ): Boolean = Geo2D.containsPoint(x, y, minX, maxX, minY, maxY)

        /** Returns `true` if point `(x, y)` lies inside or on triangle `(a, b, c)` bounded by `[minX..maxX] x [minY..maxY]`. */
        public fun pointInTriangle(
            minX: Double, maxX: Double, minY: Double, maxY: Double,
            x: Double, y: Double,
            aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double,
        ): Boolean = Geo2D.pointInTriangle(minX, maxX, minY, maxY, x, y, aX, aY, bX, bY, cX, cY)
    }
}

/** Lucene's `ComponentTree` for the relations that combine over several components: any one matching counts. */
internal class ComponentList(private val parts: List<Component2D>) : Component2D() {
    override val minX: Double = parts.minOf { it.minX }
    override val maxX: Double = parts.maxOf { it.maxX }
    override val minY: Double = parts.minOf { it.minY }
    override val maxY: Double = parts.maxOf { it.maxY }

    override fun relate(minX: Double, maxX: Double, minY: Double, maxY: Double): ShapeDocValuesRelation {
        var result = ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
        for (part in parts) {
            when (part.relate(minX, maxX, minY, maxY)) {
                ShapeDocValuesRelation.CELL_INSIDE_QUERY -> return ShapeDocValuesRelation.CELL_INSIDE_QUERY
                ShapeDocValuesRelation.CELL_CROSSES_QUERY -> result = ShapeDocValuesRelation.CELL_CROSSES_QUERY
                ShapeDocValuesRelation.CELL_OUTSIDE_QUERY -> Unit
            }
        }
        return result
    }

    override fun contains(x: Double, y: Double) = parts.any { it.contains(x, y) }
    override fun intersectsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double) =
        parts.any { it.intersectsLine(minX, maxX, minY, maxY, aX, aY, bX, bY) }
    override fun intersectsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double) =
        parts.any { it.intersectsTriangle(minX, maxX, minY, maxY, aX, aY, bX, bY, cX, cY) }
    override fun containsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double) =
        parts.any { it.containsLine(minX, maxX, minY, maxY, aX, aY, bX, bY) }
    override fun containsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double) =
        parts.any { it.containsTriangle(minX, maxX, minY, maxY, aX, aY, bX, bY, cX, cY) }
    override fun withinPoint(x: Double, y: Double): WithinRelation = single().withinPoint(x, y)
    override fun withinLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double) =
        single().withinLine(minX, maxX, minY, maxY, aX, aY, ab, bX, bY)
    override fun withinTriangle(
        minX: Double, maxX: Double, minY: Double, maxY: Double,
        aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double, bc: Boolean, cX: Double, cY: Double, ca: Boolean,
    ) = single().withinTriangle(minX, maxX, minY, maxY, aX, aY, ab, bX, bY, bc, cX, cY, ca)

    private fun single(): Component2D {
        require(parts.size == 1) { "within relations are not supported for shapes with more than one component" }
        return parts[0]
    }
}

internal class Rectangle2D(
    override val minX: Double,
    override val maxX: Double,
    override val minY: Double,
    override val maxY: Double,
) : Component2D() {
    override fun relate(minX: Double, maxX: Double, minY: Double, maxY: Double): ShapeDocValuesRelation {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) {
            return ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
        }
        if (Geo2D.within(minX, maxX, minY, maxY, this.minX, this.maxX, this.minY, this.maxY)) {
            return ShapeDocValuesRelation.CELL_INSIDE_QUERY
        }
        return ShapeDocValuesRelation.CELL_CROSSES_QUERY
    }

    override fun contains(x: Double, y: Double) = Geo2D.containsPoint(x, y, minX, maxX, minY, maxY)

    override fun intersectsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        return contains(aX, aY) || contains(bX, bY) || edgesIntersect(aX, aY, bX, bY)
    }

    override fun intersectsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        return contains(aX, aY) || contains(bX, bY) || contains(cX, cY) ||
            Geo2D.pointInTriangle(minX, maxX, minY, maxY, this.minX, this.minY, aX, aY, bX, bY, cX, cY) ||
            edgesIntersect(aX, aY, bX, bY) || edgesIntersect(bX, bY, cX, cY) || edgesIntersect(cX, cY, aX, aY)
    }

    override fun containsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double) =
        Geo2D.within(minX, maxX, minY, maxY, this.minX, this.maxX, this.minY, this.maxY)

    override fun containsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double) =
        Geo2D.within(minX, maxX, minY, maxY, this.minX, this.maxX, this.minY, this.maxY)

    override fun withinPoint(x: Double, y: Double) = if (contains(x, y)) WithinRelation.NotWithin else WithinRelation.Disjoint

    override fun withinLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double): WithinRelation {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return WithinRelation.Disjoint
        if (contains(aX, aY) || contains(bX, bY)) return WithinRelation.NotWithin
        if (ab && edgesIntersect(aX, aY, bX, bY)) return WithinRelation.NotWithin
        return WithinRelation.Disjoint
    }

    override fun withinTriangle(
        minX: Double, maxX: Double, minY: Double, maxY: Double,
        aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double, bc: Boolean, cX: Double, cY: Double, ca: Boolean,
    ): WithinRelation {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return WithinRelation.Disjoint
        if (contains(aX, aY) || contains(bX, bY) || contains(cX, cY)) return WithinRelation.NotWithin
        var relation = WithinRelation.Disjoint
        if (edgesIntersect(aX, aY, bX, bY)) { if (ab) return WithinRelation.NotWithin else relation = WithinRelation.Candidate }
        if (edgesIntersect(bX, bY, cX, cY)) { if (bc) return WithinRelation.NotWithin else relation = WithinRelation.Candidate }
        if (edgesIntersect(cX, cY, aX, aY)) { if (ca) return WithinRelation.NotWithin else relation = WithinRelation.Candidate }
        if (relation == WithinRelation.Candidate) return WithinRelation.Candidate
        if (Geo2D.pointInTriangle(minX, maxX, minY, maxY, this.minX, this.minY, aX, aY, bX, bY, cX, cY)) return WithinRelation.Candidate
        return relation
    }

    private fun edgesIntersect(aX: Double, aY: Double, bX: Double, bY: Double): Boolean {
        if (maxOf(aX, bX) < minX || minOf(aX, bX) > maxX || minOf(aY, bY) > maxY || maxOf(aY, bY) < minY) return false
        return Geo2D.lineCrossesLineWithBoundary(aX, aY, bX, bY, minX, maxY, maxX, maxY) ||
            Geo2D.lineCrossesLineWithBoundary(aX, aY, bX, bY, maxX, maxY, maxX, minY) ||
            Geo2D.lineCrossesLineWithBoundary(aX, aY, bX, bY, maxX, minY, minX, minY) ||
            Geo2D.lineCrossesLineWithBoundary(aX, aY, bX, bY, minX, minY, minX, maxY)
    }
}

internal class Point2D(private val x: Double, private val y: Double) : Component2D() {
    override val minX: Double get() = x
    override val maxX: Double get() = x
    override val minY: Double get() = y
    override val maxY: Double get() = y

    override fun relate(minX: Double, maxX: Double, minY: Double, maxY: Double): ShapeDocValuesRelation =
        if (Geo2D.containsPoint(x, y, minX, maxX, minY, maxY)) {
            ShapeDocValuesRelation.CELL_CROSSES_QUERY
        } else {
            ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
        }

    override fun contains(x: Double, y: Double) = x == this.x && y == this.y
    override fun intersectsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double) =
        Geo2D.containsPoint(x, y, minX, maxX, minY, maxY) && Geo2D.orient(aX, aY, bX, bY, x, y) == 0
    override fun intersectsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double) =
        Geo2D.pointInTriangle(minX, maxX, minY, maxY, x, y, aX, aY, bX, bY, cX, cY)
    override fun containsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double) = false
    override fun containsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double) = false
    override fun withinPoint(x: Double, y: Double) = if (contains(x, y)) WithinRelation.Candidate else WithinRelation.Disjoint
    override fun withinLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double) =
        if (intersectsLine(minX, maxX, minY, maxY, aX, aY, bX, bY)) WithinRelation.Candidate else WithinRelation.Disjoint
    override fun withinTriangle(
        minX: Double, maxX: Double, minY: Double, maxY: Double,
        aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double, bc: Boolean, cX: Double, cY: Double, ca: Boolean,
    ) = if (Geo2D.pointInTriangle(minX, maxX, minY, maxY, x, y, aX, aY, bX, bY, cX, cY)) WithinRelation.Candidate else WithinRelation.Disjoint
}

/** Lucene's `EdgeTree`, a balanced tree of polygon edges sorted by their low y, then their high y. */
internal class EdgeTree private constructor(val x1: Double, val y1: Double, val x2: Double, val y2: Double, val low: Double, var max: Double) {
    var left: EdgeTree? = null
    var right: EdgeTree? = null

    fun crossesLine(minX: Double, maxX: Double, minY: Double, maxY: Double, a2x: Double, a2y: Double, b2x: Double, b2y: Double, includeBoundary: Boolean): Boolean {
        if (minY <= max) {
            val outside = (y1 < minY && y2 < minY) || (y1 > maxY && y2 > maxY) || (x1 < minX && x2 < minX) || (x1 > maxX && x2 > maxX)
            if (!outside) {
                val crosses = if (includeBoundary) Geo2D.lineCrossesLineWithBoundary(x1, y1, x2, y2, a2x, a2y, b2x, b2y) else Geo2D.lineCrossesLine(x1, y1, x2, y2, a2x, a2y, b2x, b2y)
                if (crosses) return true
            }
            if (left?.crossesLine(minX, maxX, minY, maxY, a2x, a2y, b2x, b2y, includeBoundary) == true) return true
            if (right != null && maxY >= low && right!!.crossesLine(minX, maxX, minY, maxY, a2x, a2y, b2x, b2y, includeBoundary)) return true
        }
        return false
    }

    fun crossesTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double, includeBoundary: Boolean): Boolean {
        if (minY <= max) {
            val outside = (y1 < minY && y2 < minY) || (y1 > maxY && y2 > maxY) || (x1 < minX && x2 < minX) || (x1 > maxX && x2 > maxX)
            if (!outside) {
                val crosses = if (includeBoundary) {
                    Geo2D.lineCrossesLineWithBoundary(x1, y1, x2, y2, ax, ay, bx, by) ||
                        Geo2D.lineCrossesLineWithBoundary(x1, y1, x2, y2, bx, by, cx, cy) ||
                        Geo2D.lineCrossesLineWithBoundary(x1, y1, x2, y2, cx, cy, ax, ay)
                } else {
                    Geo2D.lineCrossesLine(x1, y1, x2, y2, ax, ay, bx, by) ||
                        Geo2D.lineCrossesLine(x1, y1, x2, y2, bx, by, cx, cy) ||
                        Geo2D.lineCrossesLine(x1, y1, x2, y2, cx, cy, ax, ay)
                }
                if (crosses) return true
            }
            if (left?.crossesTriangle(minX, maxX, minY, maxY, ax, ay, bx, by, cx, cy, includeBoundary) == true) return true
            if (right != null && maxY >= low && right!!.crossesTriangle(minX, maxX, minY, maxY, ax, ay, bx, by, cx, cy, includeBoundary)) return true
        }
        return false
    }

    fun crossesBox(minX: Double, maxX: Double, minY: Double, maxY: Double, includeBoundary: Boolean): Boolean {
        if (minY <= max) {
            if (Geo2D.containsPoint(x1, y1, minX, maxX, minY, maxY) ||
                Geo2D.containsPoint(x2, y2, minX, maxX, minY, maxY)
            ) {
                return true
            }
            val outside = (y1 < minY && y2 < minY) || (y1 > maxY && y2 > maxY) || (x1 < minX && x2 < minX) || (x1 > maxX && x2 > maxX)
            if (!outside) {
                val crosses = if (includeBoundary) {
                    Geo2D.lineCrossesLineWithBoundary(x1, y1, x2, y2, minX, minY, maxX, minY) ||
                        Geo2D.lineCrossesLineWithBoundary(x1, y1, x2, y2, maxX, minY, maxX, maxY) ||
                        Geo2D.lineCrossesLineWithBoundary(x1, y1, x2, y2, maxX, maxY, minX, maxY) ||
                        Geo2D.lineCrossesLineWithBoundary(x1, y1, x2, y2, minX, maxY, minX, minY)
                } else {
                    Geo2D.lineCrossesLine(x1, y1, x2, y2, minX, minY, maxX, minY) ||
                        Geo2D.lineCrossesLine(x1, y1, x2, y2, maxX, minY, maxX, maxY) ||
                        Geo2D.lineCrossesLine(x1, y1, x2, y2, maxX, maxY, minX, maxY) ||
                        Geo2D.lineCrossesLine(x1, y1, x2, y2, minX, maxY, minX, minY)
                }
                if (crosses) return true
            }
            if (left?.crossesBox(minX, maxX, minY, maxY, includeBoundary) == true) return true
            if (right != null && maxY >= low && right!!.crossesBox(minX, maxX, minY, maxY, includeBoundary)) return true
        }
        return false
    }

    companion object {
        fun create(x: DoubleArray, y: DoubleArray): EdgeTree {
            val edges = (1 until x.size).map { i -> EdgeTree(x[i - 1], y[i - 1], x[i], y[i], minOf(y[i - 1], y[i]), maxOf(y[i - 1], y[i])) }
                .sortedWith { a, b -> a.low.compareTo(b.low).let { if (it != 0) it else a.max.compareTo(b.max) } }
            return build(edges, 0, edges.size - 1)!!
        }

        private fun build(edges: List<EdgeTree>, low: Int, high: Int): EdgeTree? {
            if (low > high) return null
            val mid = (low + high) ushr 1
            val node = edges[mid]
            node.left = build(edges, low, mid - 1)
            node.right = build(edges, mid + 1, high)
            node.left?.let { node.max = maxOf(node.max, it.max) }
            node.right?.let { node.max = maxOf(node.max, it.max) }
            return node
        }
    }
}

internal class Polygon2D private constructor(
    override val minX: Double,
    override val maxX: Double,
    override val minY: Double,
    override val maxY: Double,
    xs: DoubleArray,
    ys: DoubleArray,
    private val containsPoint: (Double, Double) -> Boolean,
    private val holes: Component2D?,
) : Component2D() {
    private val tree = EdgeTree.create(xs, ys)

    /** A geographic polygon: x is longitude, y latitude. */
    constructor(polygon: Polygon) : this(
        polygon.minLon, polygon.maxLon, polygon.minLat, polygon.maxLat, polygon.lons, polygon.lats,
        { x, y -> polygon.contains(y, x) },
        if (polygon.holes.isEmpty()) null else ComponentList(polygon.holes.map { Polygon2D(it) }),
    )

    /** A cartesian polygon. */
    constructor(polygon: XYPolygon) : this(
        polygon.minX, polygon.maxX, polygon.minY, polygon.maxY,
        DoubleArray(polygon.x.size) { polygon.x[it].toDouble() }, DoubleArray(polygon.y.size) { polygon.y[it].toDouble() },
        { x, y -> polygon.contains(x, y) },
        if (polygon.holes.isEmpty()) null else ComponentList(polygon.holes.map { Polygon2D(it) }),
    )

    override fun relate(minX: Double, maxX: Double, minY: Double, maxY: Double): ShapeDocValuesRelation {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) {
            return ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
        }
        if (Geo2D.within(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) {
            return ShapeDocValuesRelation.CELL_CROSSES_QUERY
        }
        if (holes != null) {
            when (holes.relate(minX, maxX, minY, maxY)) {
                ShapeDocValuesRelation.CELL_CROSSES_QUERY -> return ShapeDocValuesRelation.CELL_CROSSES_QUERY
                ShapeDocValuesRelation.CELL_INSIDE_QUERY -> return ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
                ShapeDocValuesRelation.CELL_OUTSIDE_QUERY -> Unit
            }
        }
        return when (numberOfCorners(minX, maxX, minY, maxY)) {
            4 -> if (tree.crossesBox(minX, maxX, minY, maxY, true)) {
                ShapeDocValuesRelation.CELL_CROSSES_QUERY
            } else {
                ShapeDocValuesRelation.CELL_INSIDE_QUERY
            }
            0 -> if (Geo2D.containsPoint(tree.x1, tree.y1, minX, maxX, minY, maxY) ||
                tree.crossesBox(minX, maxX, minY, maxY, true)
            ) {
                ShapeDocValuesRelation.CELL_CROSSES_QUERY
            } else {
                ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
            }
            else -> ShapeDocValuesRelation.CELL_CROSSES_QUERY
        }
    }

    private fun numberOfCorners(minX: Double, maxX: Double, minY: Double, maxY: Double): Int {
        var containsCount = 0
        if (contains(minX, minY)) containsCount++
        if (contains(maxX, minY)) containsCount++
        if (containsCount == 1) return containsCount
        if (contains(maxX, maxY)) containsCount++
        if (containsCount == 2) return containsCount
        if (contains(minX, maxY)) containsCount++
        return containsCount
    }

    override fun contains(x: Double, y: Double): Boolean = containsPoint(x, y)

    override fun intersectsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        if (contains(aX, aY) || contains(bX, bY) || tree.crossesLine(minX, maxX, minY, maxY, aX, aY, bX, bY, true)) {
            return holes == null || !holes.containsLine(minX, maxX, minY, maxY, aX, aY, bX, bY)
        }
        return false
    }

    override fun intersectsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        if (contains(aX, aY) || contains(bX, bY) || contains(cX, cY) ||
            Geo2D.pointInTriangle(minX, maxX, minY, maxY, tree.x1, tree.y1, aX, aY, bX, bY, cX, cY) ||
            tree.crossesTriangle(minX, maxX, minY, maxY, aX, aY, bX, bY, cX, cY, true)
        ) {
            return holes == null || !holes.containsTriangle(minX, maxX, minY, maxY, aX, aY, bX, bY, cX, cY)
        }
        return false
    }

    override fun containsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        if (contains(aX, aY) && contains(bX, bY) && !tree.crossesLine(minX, maxX, minY, maxY, aX, aY, bX, bY, false)) {
            return holes == null || !holes.intersectsLine(minX, maxX, minY, maxY, aX, aY, bX, bY)
        }
        return false
    }

    override fun containsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        if (contains(aX, aY) && contains(bX, bY) && contains(cX, cY) && !tree.crossesTriangle(minX, maxX, minY, maxY, aX, aY, bX, bY, cX, cY, false)) {
            return holes == null || !holes.intersectsTriangle(minX, maxX, minY, maxY, aX, aY, bX, bY, cX, cY)
        }
        return false
    }

    override fun withinPoint(x: Double, y: Double) = if (contains(x, y)) WithinRelation.NotWithin else WithinRelation.Disjoint

    override fun withinLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double): WithinRelation {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return WithinRelation.Disjoint
        if (contains(aX, aY) || contains(bX, bY)) return WithinRelation.NotWithin
        if (ab && tree.crossesLine(minX, maxX, minY, maxY, aX, aY, bX, bY, true)) return WithinRelation.NotWithin
        return WithinRelation.Disjoint
    }

    override fun withinTriangle(
        minX: Double, maxX: Double, minY: Double, maxY: Double,
        aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double, bc: Boolean, cX: Double, cY: Double, ca: Boolean,
    ): WithinRelation {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return WithinRelation.Disjoint
        if (contains(aX, aY) || contains(bX, bY) || contains(cX, cY)) return WithinRelation.NotWithin
        var relation = WithinRelation.Disjoint
        if (tree.crossesLine(minX, maxX, minY, maxY, aX, aY, bX, bY, true)) { if (ab) return WithinRelation.NotWithin else relation = WithinRelation.Candidate }
        if (tree.crossesLine(minX, maxX, minY, maxY, bX, bY, cX, cY, true)) { if (bc) return WithinRelation.NotWithin else relation = WithinRelation.Candidate }
        if (tree.crossesLine(minX, maxX, minY, maxY, cX, cY, aX, aY, true)) { if (ca) return WithinRelation.NotWithin else relation = WithinRelation.Candidate }
        if (relation == WithinRelation.Candidate) return WithinRelation.Candidate
        if (Geo2D.pointInTriangle(minX, maxX, minY, maxY, tree.x1, tree.y1, aX, aY, bX, bY, cX, cY)) return WithinRelation.Candidate
        return relation
    }
}

/** A decoded `ShapeField` triangle in encoded integer coordinates, with Lucene's edge-belongs-to-shape flags. */
internal class DecodedTriangle(
    val aX: Int, val aY: Int, val ab: Boolean,
    val bX: Int, val bY: Int, val bc: Boolean,
    val cX: Int, val cY: Int, val ca: Boolean,
    val type: Type,
) {
    enum class Type { Point, Line, Triangle }

    companion object {
        private fun intAt(t: ByteArray, dim: Int): Int {
            var v = 0
            for (i in 0 until 4) v = (v shl 8) or (t[dim * 4 + i].toInt() and 0xFF)
            return v xor Int.MIN_VALUE
        }

        /** Lucene's `ShapeField.decodeTriangle` followed by `resolveTriangleType`. */
        fun decode(t: ByteArray): DecodedTriangle {
            val bits = intAt(t, 6)
            val dims = when (bits and 7) {
                0 -> intArrayOf(0, 1, 2, 3, 4, 5)
                1 -> intArrayOf(0, 1, 4, 5, 2, 3)
                2 -> intArrayOf(2, 1, 4, 5, 0, 3)
                3 -> intArrayOf(2, 1, 0, 3, 4, 5)
                4 -> intArrayOf(4, 1, 0, 5, 2, 3)
                5 -> intArrayOf(4, 1, 0, 3, 2, 5)
                6 -> intArrayOf(2, 1, 0, 5, 4, 3)
                else -> intArrayOf(0, 1, 4, 3, 2, 5)
            }
            var aY = intAt(t, dims[0])
            var aX = intAt(t, dims[1])
            var bY = intAt(t, dims[2])
            var bX = intAt(t, dims[3])
            var cY = intAt(t, dims[4])
            var cX = intAt(t, dims[5])
            var ab = (bits and (1 shl 3)) != 0
            val bc = (bits and (1 shl 4)) != 0
            val ca = (bits and (1 shl 5)) != 0
            val type: Type
            if (aX == bX && aY == bY) {
                if (aX == cX && aY == cY) {
                    type = Type.Point
                } else {
                    ab = bc || ca
                    bX = cX
                    bY = cY
                    cX = aX
                    cY = aY
                    type = Type.Line
                }
            } else if (aX == cX && aY == cY) {
                ab = ab || bc
                type = Type.Line
            } else if (bX == cX && bY == cY) {
                ab = ab || ca
                cX = aX
                cY = aY
                type = Type.Line
            } else {
                type = Type.Triangle
            }
            return DecodedTriangle(aX, aY, ab, bX, bY, bc, cX, cY, ca, type)
        }
    }
}

internal class ShapeMatcher(private val decodeX: (Int) -> Double, private val decodeY: (Int) -> Double) {
    fun component(g: LatLonShapeGeometry): Component2D = when (g) {
        is LatLonShapeGeometry.Point -> Point2D(
            if (g.longitude == 180.0) g.longitude else GeoEncoding.decodeLongitude(GeoEncoding.encodeLongitudeCeil(g.longitude)),
            if (g.latitude == 90.0) g.latitude else GeoEncoding.decodeLatitude(GeoEncoding.encodeLatitudeCeil(g.latitude)),
        )
        is LatLonShapeGeometry.PolygonShape -> Polygon2D(g.polygon)
        is LatLonShapeGeometry.Box -> {
            var minLon = g.minLongitude
            var crosses = g.minLongitude > g.maxLongitude
            if (minLon == 180.0 && crosses) {
                minLon = -180.0
                crosses = false
            }
            val qMinLat = GeoEncoding.decodeLatitude(GeoEncoding.encodeLatitudeCeil(g.minLatitude))
            val qMaxLat = GeoEncoding.decodeLatitude(GeoEncoding.encodeLatitude(g.maxLatitude))
            val qMinLon = GeoEncoding.decodeLongitude(GeoEncoding.encodeLongitudeCeil(minLon))
            val qMaxLon = GeoEncoding.decodeLongitude(GeoEncoding.encodeLongitude(g.maxLongitude))
            if (crosses) {
                ComponentList(listOf(
                    Rectangle2D(GeoEncoding.decodeLongitude(Int.MIN_VALUE), qMaxLon, qMinLat, qMaxLat),
                    Rectangle2D(qMinLon, GeoEncoding.decodeLongitude(Int.MAX_VALUE), qMinLat, qMaxLat),
                ))
            } else {
                Rectangle2D(qMinLon, qMaxLon, qMinLat, qMaxLat)
            }
        }
    }

    private fun lon(v: Int) = decodeX(v)

    private fun lat(v: Int) = decodeY(v)

    private fun bounds(vararg xy: Double): DoubleArray {
        var minX = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        for (i in xy.indices step 2) {
            minX = minOf(minX, xy[i])
            maxX = maxOf(maxX, xy[i])
            minY = minOf(minY, xy[i + 1])
            maxY = maxOf(maxY, xy[i + 1])
        }
        return doubleArrayOf(minX, maxX, minY, maxY)
    }

    private fun intersects(c: Component2D, t: DecodedTriangle): Boolean = when (t.type) {
        DecodedTriangle.Type.Point -> c.contains(lon(t.aX), lat(t.aY))
        DecodedTriangle.Type.Line -> {
            val b = bounds(lon(t.aX), lat(t.aY), lon(t.bX), lat(t.bY))
            c.intersectsLine(b[0], b[1], b[2], b[3], lon(t.aX), lat(t.aY), lon(t.bX), lat(t.bY))
        }
        DecodedTriangle.Type.Triangle -> {
            val b = bounds(lon(t.aX), lat(t.aY), lon(t.bX), lat(t.bY), lon(t.cX), lat(t.cY))
            c.intersectsTriangle(b[0], b[1], b[2], b[3], lon(t.aX), lat(t.aY), lon(t.bX), lat(t.bY), lon(t.cX), lat(t.cY))
        }
    }

    private fun within(c: Component2D, t: DecodedTriangle): Boolean = when (t.type) {
        DecodedTriangle.Type.Point -> c.contains(lon(t.aX), lat(t.aY))
        DecodedTriangle.Type.Line -> {
            val b = bounds(lon(t.aX), lat(t.aY), lon(t.bX), lat(t.bY))
            c.containsLine(b[0], b[1], b[2], b[3], lon(t.aX), lat(t.aY), lon(t.bX), lat(t.bY))
        }
        DecodedTriangle.Type.Triangle -> {
            val b = bounds(lon(t.aX), lat(t.aY), lon(t.bX), lat(t.bY), lon(t.cX), lat(t.cY))
            c.containsTriangle(b[0], b[1], b[2], b[3], lon(t.aX), lat(t.aY), lon(t.bX), lat(t.bY), lon(t.cX), lat(t.cY))
        }
    }

    private fun contains(c: Component2D, t: DecodedTriangle): WithinRelation = when (t.type) {
        DecodedTriangle.Type.Point -> c.withinPoint(lon(t.aX), lat(t.aY))
        DecodedTriangle.Type.Line -> {
            val b = bounds(lon(t.aX), lat(t.aY), lon(t.bX), lat(t.bY))
            c.withinLine(b[0], b[1], b[2], b[3], lon(t.aX), lat(t.aY), t.ab, lon(t.bX), lat(t.bY))
        }
        DecodedTriangle.Type.Triangle -> {
            val b = bounds(lon(t.aX), lat(t.aY), lon(t.bX), lat(t.bY), lon(t.cX), lat(t.cY))
            c.withinTriangle(b[0], b[1], b[2], b[3], lon(t.aX), lat(t.aY), t.ab, lon(t.bX), lat(t.bY), t.bc, lon(t.cX), lat(t.cY), t.ca)
        }
    }

    fun xyComponent(g: XYShapeGeometry): Component2D = when (g) {
        is XYShapeGeometry.Rectangle -> Rectangle2D(g.minX.toDouble(), g.maxX.toDouble(), g.minY.toDouble(), g.maxY.toDouble())
        is XYShapeGeometry.Point -> Point2D(g.x.toDouble(), g.y.toDouble())
        is XYShapeGeometry.PolygonShape -> Polygon2D(g.polygon)
    }

    /** Local doc ids of [triangles] (each document's decoded triangles) that relate to [c] as Lucene's `SpatialQuery` does. */
    fun matches(c: Component2D, relation: ShapeRelation, triangles: Map<Int, List<DecodedTriangle>>): Set<Int> {
        return triangles.filter { (_, ts) ->
            when (relation) {
                ShapeRelation.Intersects -> ts.any { intersects(c, it) }
                ShapeRelation.Disjoint -> ts.none { intersects(c, it) }
                ShapeRelation.Within -> ts.all { within(c, it) }
                ShapeRelation.Contains -> {
                    val rels = ts.map { contains(c, it) }
                    WithinRelation.NotWithin !in rels && WithinRelation.Candidate in rels
                }
            }
        }.keys
    }
}

/**
 * Internal BKD-triangle matching engine encapsulating Lucene's `SpatialQuery.EncodedRectangle` and
 * `SpatialQuery.SpatialVisitor` evaluation over decoded `28`-byte triangles.
 */
internal object ShapeSearch {
    private val geo = ShapeMatcher({ GeoEncoding.decodeLongitude(it) }, { GeoEncoding.decodeLatitude(it) })
    private val xy = ShapeMatcher({ XYEncoding.decode(it).toDouble() }, { XYEncoding.decode(it).toDouble() })

    fun latLonComponent(g: LatLonShapeGeometry): Component2D = geo.component(g)

    fun xyComponent(g: XYShapeGeometry): Component2D = xy.xyComponent(g)

    fun matches(query: LatLonShapeQuery, triangles: Map<Int, List<DecodedTriangle>>): Set<Int> =
        geo.matches(geo.component(query.geometry), query.relation, triangles)

    fun matches(query: XYShapeQuery, triangles: Map<Int, List<DecodedTriangle>>): Set<Int> =
        xy.matches(xy.xyComponent(query.geometry), query.relation, triangles)

    fun matchesComponent(component: Component2D, relation: ShapeRelation, triangles: Map<Int, List<DecodedTriangle>>): Set<Int> =
        xy.matches(component, relation, triangles)
}
