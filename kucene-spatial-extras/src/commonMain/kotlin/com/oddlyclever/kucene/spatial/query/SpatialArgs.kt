package com.oddlyclever.kucene.spatial.query

import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialContext

/**
 * Holds a query [shape], a [operation], and optional grid precision arguments (`distErr` /
 * `distErrPct`), matching Apache Lucene's `org.apache.lucene.spatial.query.SpatialArgs`.
 */
public open class SpatialArgs(
    public var operation: SpatialOperation,
    public var shape: Shape,
) {
    /** Fractional error relative to center-to-corner distance (`[0.0, 0.5]`), or `null` for default. */
    public var distErrPct: Double? = null
        set(value) {
            if (value != null && (value < 0.0 || value > 0.5)) {
                throw IllegalArgumentException("distErrPct $value must be between [0 to 0.5]")
            }
            field = value
        }

    /** Explicit grid tolerance distance (degrees in geo mode), or `null`. */
    public var distErr: Double? = null
        set(value) {
            if (value != null && value < 0.0) {
                throw IllegalArgumentException("distErr $value must be >= 0")
            }
            field = value
        }

    /** Resolves the effective tolerance distance using [distErr], [distErrPct], or [defaultDistErrPct]. */
    public fun resolveDistErr(ctx: SpatialContext, defaultDistErrPct: Double): Double {
        distErr?.let { return it }
        val pct = distErrPct ?: defaultDistErrPct
        return calcDistanceFromErrPct(shape, pct, ctx)
    }

    /** Validates that [distErr] and [distErrPct] are not simultaneously specified. */
    public fun validate() {
        require(!(distErr != null && distErrPct != null)) {
            "Only distErr or distErrPct can be specified."
        }
    }

    override fun toString(): String = SpatialArgsParser.writeSpatialArgs(this)

    public companion object {
        /** Default distance error percentage (`2.5%`). */
        public const val DEFAULT_DISTERRPCT: Double = 0.025

        /**
         * Computes an error distance proportional to the shortest center-to-corner diagonal of
         * [shape]'s bounding box multiplied by [distErrPct].
         */
        public fun calcDistanceFromErrPct(
            shape: Shape,
            distErrPct: Double,
            ctx: SpatialContext,
        ): Double {
            if (distErrPct < 0.0 || distErrPct > 0.5) {
                throw IllegalArgumentException("distErrPct $distErrPct must be between [0 to 0.5]")
            }
            if (distErrPct == 0.0 || shape is Point) return 0.0
            val bbox = shape.getBoundingBox()
            val ctr = bbox.getCenter()
            val y = if (ctr.getY() >= 0.0) bbox.getMaxY() else bbox.getMinY()
            val diagonalDist = ctx.getDistCalc().distance(ctr, bbox.getMaxX(), y)
            return diagonalDist * distErrPct
        }
    }
}

/**
 * Parses string queries of the form `OPERATION(SHAPE) distErrPct=...` into [SpatialArgs], matching
 * Apache Lucene's `org.apache.lucene.spatial.query.SpatialArgsParser`.
 */
public open class SpatialArgsParser {
    /** Parses [v] into a validated [SpatialArgs] under [ctx]. */
    public fun parse(v: String, ctx: SpatialContext): SpatialArgs {
        val idx = v.indexOf('(')
        val edx = v.lastIndexOf(')')
        if (idx < 0 || idx > edx) {
            throw IllegalArgumentException("missing parens: $v")
        }
        val op = SpatialOperation.get(v.substring(0, idx).trim())
        val body = v.substring(idx + 1, edx).trim()
        require(body.isNotEmpty()) { "missing body: $v" }

        val shape = parseShape(body, ctx)
        val args = SpatialArgs(op, shape)
        if (v.length > edx + 1) {
            val trailing = v.substring(edx + 1).trim()
            if (trailing.isNotEmpty()) {
                val pairs = parseMap(trailing).toMutableMap()
                args.distErrPct = pairs.remove(DIST_ERR_PCT)?.toDouble()
                args.distErr = pairs.remove(DIST_ERR)?.toDouble()
                if (pairs.isNotEmpty()) {
                    throw IllegalArgumentException("unused parameters: $pairs")
                }
            }
        }
        args.validate()
        return args
    }

    /** Hook parsing the shape expression inside parentheses. */
    protected open fun parseShape(str: String, ctx: SpatialContext): Shape =
        ctx.readShapeFromWkt(str)

    public companion object {
        /** Optional trailing argument key for relative precision. */
        public const val DIST_ERR_PCT: String = "distErrPct"

        /** Optional trailing argument key for absolute precision. */
        public const val DIST_ERR: String = "distErr"

        /** Formats [args] back into canonical query string syntax. */
        public fun writeSpatialArgs(args: SpatialArgs): String = buildString {
            append(args.operation.name)
            append('(')
            append(args.shape.toString())
            args.distErrPct?.let { pct ->
                append(" distErrPct=").append(pct * 100.0).append('%')
            }
            args.distErr?.let { err ->
                append(" distErr=").append(err)
            }
            append(')')
        }

        /** Splits whitespace-delimited `k=v` pairs from [body]. */
        public fun parseMap(body: String): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            for (token in body.split(' ', '\n', '\t', '\r')) {
                if (token.isEmpty()) continue
                val eq = token.indexOf('=')
                if (eq > 0) {
                    map[token.substring(0, eq)] = token.substring(eq + 1)
                } else {
                    map[token] = token
                }
            }
            return map
        }
    }
}
