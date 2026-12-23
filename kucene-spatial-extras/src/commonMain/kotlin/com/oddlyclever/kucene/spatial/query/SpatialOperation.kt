package com.oddlyclever.kucene.spatial.query

import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialRelation

/**
 * Spatial topological predicate comparing an indexed geometry against a query geometry, matching
 * Apache Lucene's `org.apache.lucene.spatial.query.SpatialOperation`.
 *
 * All operations in this module are boundary-neutral (no distinction between boundary and
 * interior), matching Spatial4j and Lucene spatial-extras semantics.
 */
public sealed class SpatialOperation(public val name: String) {
    /** Evaluates this predicate for [indexedShape] against [queryShape]. */
    public abstract fun evaluate(indexedShape: Shape, queryShape: Shape): Boolean

    override fun toString(): String = name

    /** Indexed bounding box intersects query shape. */
    public data object BBoxIntersects : SpatialOperation("BBoxIntersects") {
        override fun evaluate(indexedShape: Shape, queryShape: Shape): Boolean =
            indexedShape.getBoundingBox().relate(queryShape).intersects()
    }

    /** Indexed bounding box is within (covered by) query shape. */
    public data object BBoxWithin : SpatialOperation("BBoxWithin") {
        override fun evaluate(indexedShape: Shape, queryShape: Shape): Boolean {
            val bbox = indexedShape.getBoundingBox()
            return bbox.relate(queryShape) == SpatialRelation.WITHIN || bbox == queryShape
        }
    }

    /** Indexed shape covers/contains query shape. */
    public data object Contains : SpatialOperation("Contains") {
        override fun evaluate(indexedShape: Shape, queryShape: Shape): Boolean =
            indexedShape.relate(queryShape) == SpatialRelation.CONTAINS || indexedShape == queryShape
    }

    /** Indexed shape intersects query shape (shares at least one point). */
    public data object Intersects : SpatialOperation("Intersects") {
        override fun evaluate(indexedShape: Shape, queryShape: Shape): Boolean =
            indexedShape.relate(queryShape).intersects()
    }

    /** Indexed shape equals query shape. */
    public data object IsEqualTo : SpatialOperation("Equals") {
        override fun evaluate(indexedShape: Shape, queryShape: Shape): Boolean =
            indexedShape == queryShape
    }

    /** Indexed shape is disjoint from query shape (shares no points). */
    public data object IsDisjointTo : SpatialOperation("Disjoint") {
        override fun evaluate(indexedShape: Shape, queryShape: Shape): Boolean =
            !indexedShape.relate(queryShape).intersects()
    }

    /** Indexed shape is within (covered by) query shape. */
    public data object IsWithin : SpatialOperation("Within") {
        override fun evaluate(indexedShape: Shape, queryShape: Shape): Boolean =
            indexedShape.relate(queryShape) == SpatialRelation.WITHIN || indexedShape == queryShape
    }

    /** Indexed shape overlaps query shape (intersects without containment in either direction). */
    public data object Overlaps : SpatialOperation("Overlaps") {
        override fun evaluate(indexedShape: Shape, queryShape: Shape): Boolean =
            indexedShape.relate(queryShape) == SpatialRelation.INTERSECTS
    }

    public companion object {
        private val allOps: List<SpatialOperation> by lazy {
            listOf(
                BBoxIntersects,
                BBoxWithin,
                Contains,
                Intersects,
                IsEqualTo,
                IsDisjointTo,
                IsWithin,
                Overlaps,
            )
        }

        private val byName: Map<String, SpatialOperation> by lazy {
            buildMap {
                for (op in allOps) {
                    put(op.name.uppercase(), op)
                }
                put("BBOXCOVEREDBY", BBoxWithin)
                put("COVERS", Contains)
                put("ISEQUALTO", IsEqualTo)
                put("ISDISJOINTTO", IsDisjointTo)
                put("ISWITHIN", IsWithin)
                put("COVEREDBY", IsWithin)
            }
        }

        /** Looks up a [SpatialOperation] by canonical name or Lucene alias (case-insensitive). */
        public fun get(v: String): SpatialOperation =
            byName[v.uppercase()] ?: throw IllegalArgumentException("Unknown SpatialOperation: $v")

        /** Returns all registered [SpatialOperation] singletons. */
        public fun values(): List<SpatialOperation> = allOps

        /** Returns `true` if [op] matches any element in [candidates]. */
        public fun `is`(op: SpatialOperation, vararg candidates: SpatialOperation): Boolean =
            candidates.any { it == op }
    }
}

/**
 * Thrown when a [SpatialStrategy] cannot execute a requested [SpatialOperation], matching Apache
 * Lucene's `org.apache.lucene.spatial.query.UnsupportedSpatialOperation`.
 */
public class UnsupportedSpatialOperation(op: SpatialOperation) :
    UnsupportedOperationException("Unsupported spatial operation: $op")
