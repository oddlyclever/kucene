package com.oddlyclever.kucene.spatial.shape

/**
 * Spatial relationship between two shapes in a topological comparison, matching Spatial4j's
 * `SpatialRelation`.
 *
 * Notice all predicates in this package are boundary-neutral (`a` and `b` share interior/boundary):
 * `relate(other)` expresses `this <RELATION> other`.
 */
public enum class SpatialRelation {
    /** `this` is completely inside `other` (`this ⊆ other`). */
    WITHIN,

    /** `this` completely encloses `other` (`other ⊆ this`). */
    CONTAINS,

    /** `this` and `other` share no points. */
    DISJOINT,

    /** `this` and `other` overlap without either fully containing the other. */
    INTERSECTS;

    /** Returns `true` for any non-[DISJOINT] relation (`WITHIN`, `CONTAINS`, or `INTERSECTS`). */
    public fun intersects(): Boolean = this != DISJOINT

    /** Returns the symmetric relation (`WITHIN` <-> `CONTAINS`, otherwise unchanged). */
    public fun inverse(): SpatialRelation = when (this) {
        WITHIN -> CONTAINS
        CONTAINS -> WITHIN
        DISJOINT -> DISJOINT
        INTERSECTS -> INTERSECTS
    }

    /** Combines this relation with [other] across a multi-part shape aggregation. */
    public fun combine(other: SpatialRelation): SpatialRelation = when {
        this == other -> this
        this == DISJOINT -> if (other == DISJOINT) DISJOINT else INTERSECTS
        other == DISJOINT -> INTERSECTS
        else -> INTERSECTS
    }
}

/**
 * Exception thrown when coordinates or shape parameters violate geometry or world-bounds rules,
 * matching Spatial4j's `InvalidShapeException`.
 */
public open class InvalidShapeException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

/** Pure-Kotlin IEEE-754 next representable double toward positive infinity. */
internal fun Double.kuceneNextUp(): Double {
    if (this.isNaN() || this == Double.POSITIVE_INFINITY) return this
    if (this == 0.0) return Double.MIN_VALUE
    val bits = toRawBits()
    val next = if (this > 0.0) bits + 1L else bits - 1L
    return Double.fromBits(next)
}

/** Pure-Kotlin IEEE-754 next representable double toward negative infinity. */
internal fun Double.kuceneNextDown(): Double {
    if (this.isNaN() || this == Double.NEGATIVE_INFINITY) return this
    if (this == 0.0) return -Double.MIN_VALUE
    val bits = toRawBits()
    val next = if (this > 0.0) bits - 1L else bits + 1L
    return Double.fromBits(next)
}
