package com.oddlyclever.kucene.spatial.util

import com.oddlyclever.kucene.BoolDocValues
import com.oddlyclever.kucene.DoubleDocValues
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.FunctionValues
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.ValueSource
import com.oddlyclever.kucene.spatial.ShapeValues
import com.oddlyclever.kucene.spatial.ShapeValuesSource
import com.oddlyclever.kucene.spatial.query.SpatialOperation
import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext

/**
 * Reciprocal distance value source computing `k / (v + k)` over an input [DoubleValuesSource],
 * matching Apache Lucene's `org.apache.lucene.spatial.util.ReciprocalDoubleValuesSource`.
 */
public class ReciprocalDoubleValuesSource(
    public val distToEdge: Double,
    public val input: DoubleValuesSource,
) : ValueSource() {
    private val inputValueSource: ValueSource =
        (input as? DoubleValuesSource.FromValueSource)?.valueSource
            ?: fromDoubleValuesSource(input)

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        inputValueSource.createWeight(context, searcher)
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val inner = inputValueSource.getValues(context, readerContext)
        return object : DoubleDocValues(this) {
            override fun exists(doc: Int): Boolean = inner.exists(doc)

            override fun doubleVal(doc: Int): Double {
                val v = inner.doubleVal(doc)
                return distToEdge / (v + distToEdge)
            }
        }
    }

    override fun description(): String = "$distToEdge / ($input + $distToEdge)"

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is ReciprocalDoubleValuesSource &&
                distToEdge == other.distToEdge &&
                input == other.input
            )

    override fun hashCode(): Int = 31 * distToEdge.hashCode() + input.hashCode()
}

/**
 * Computes the area of each document's shape from a [ShapeValuesSource], optionally multiplying by
 * geographic squared-degree scaling, matching Lucene's `ShapeAreaValueSource`.
 */
public class ShapeAreaValueSource(
    public val shapeValueSource: ShapeValuesSource,
    public val ctx: SpatialContext?,
    public val geoArea: Boolean = false,
) : ValueSource() {
    private val multiplier: Double = if (geoArea) 1.0 else 1.0

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val sv = shapeValueSource.getValues(readerContext)
        val evalCtx = if (geoArea) ctx else null
        return object : DoubleDocValues(this) {
            override fun exists(doc: Int): Boolean = sv.advanceExact(doc)

            override fun doubleVal(doc: Int): Double =
                if (sv.advanceExact(doc)) sv.value().getArea(evalCtx) * multiplier else 0.0
        }
    }

    override fun description(): String = "area($shapeValueSource)"

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is ShapeAreaValueSource &&
                shapeValueSource == other.shapeValueSource &&
                geoArea == other.geoArea &&
                ctx == other.ctx
            )

    override fun hashCode(): Int {
        var h = shapeValueSource.hashCode()
        h = 31 * h + geoArea.hashCode()
        h = 31 * h + (ctx?.hashCode() ?: 0)
        return h
    }
}

/**
 * Computes the distance from each document's shape center in [shapeValueSource] to [distPoint],
 * matching Apache Lucene's `org.apache.lucene.spatial.util.DistanceToShapeValueSource`.
 */
public class DistanceToShapeValueSource(
    public val shapeValueSource: ShapeValuesSource,
    public val distPoint: Point,
    public val multiplier: Double,
    public val ctx: SpatialContext,
) : ValueSource() {
    private val nullValue: Double = if (ctx.isGeo()) 180.0 * multiplier else Double.MAX_VALUE

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val sv = shapeValueSource.getValues(readerContext)
        val distCalc = ctx.getDistCalc()
        return object : DoubleDocValues(this) {
            override fun exists(doc: Int): Boolean = sv.advanceExact(doc)

            override fun doubleVal(doc: Int): Double = if (sv.advanceExact(doc)) {
                distCalc.distance(distPoint, sv.value().getCenter()) * multiplier
            } else {
                nullValue
            }
        }
    }

    override fun description(): String =
        "distance(${distPoint.getX()},${distPoint.getY()} to $shapeValueSource)*$multiplier"

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is DistanceToShapeValueSource &&
                shapeValueSource == other.shapeValueSource &&
                distPoint == other.distPoint &&
                multiplier == other.multiplier &&
                ctx == other.ctx
            )

    override fun hashCode(): Int {
        var h = shapeValueSource.hashCode()
        h = 31 * h + distPoint.hashCode()
        h = 31 * h + multiplier.hashCode()
        return h
    }
}

/**
 * Caches evaluated values of an underlying [ValueSource] per segment document ID, matching Apache
 * Lucene's `org.apache.lucene.spatial.util.CachingDoubleValueSource`.
 */
public class CachingDoubleValueSource(
    public val source: ValueSource,
) : ValueSource() {
    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        source.createWeight(context, searcher)
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val base = source.getValues(context, readerContext)
        val cache = HashMap<Int, Double?>()
        return object : DoubleDocValues(this) {
            private fun cached(doc: Int): Double? =
                cache.getOrPut(doc) { if (base.exists(doc)) base.doubleVal(doc) else null }

            override fun exists(doc: Int): Boolean = cached(doc) != null

            override fun doubleVal(doc: Int): Double = cached(doc) ?: 0.0
        }
    }

    override fun description(): String = "cached(${source.description()})"

    override fun equals(other: Any?): Boolean =
        this === other || (other is CachingDoubleValueSource && source == other.source)

    override fun hashCode(): Int = source.hashCode()
}

/**
 * Boolean predicate matching indexed shapes from a [ShapeValuesSource] against [queryShape] using
 * [op], matching Apache Lucene's `org.apache.lucene.spatial.util.ShapeValuesPredicate`.
 */
public class ShapeValuesPredicate(
    public val shapeValuesSource: ShapeValuesSource,
    public val op: SpatialOperation,
    public val queryShape: Shape,
) : ValueSource() {
    /** Evaluates this predicate for a specific leaf segment. */
    public fun getValues(readerContext: LeafReaderContext): ShapePredicateValues {
        val sv = shapeValuesSource.getValues(readerContext)
        return ShapePredicateValues(sv, op, queryShape)
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val pv = getValues(readerContext)
        return object : BoolDocValues(this) {
            override fun boolVal(doc: Int): Boolean = pv.advanceExact(doc)
            override fun exists(doc: Int): Boolean = pv.hasValue(doc)
        }
    }

    override fun description(): String = "$op($shapeValuesSource,$queryShape)"

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is ShapeValuesPredicate &&
                shapeValuesSource == other.shapeValuesSource &&
                op == other.op &&
                queryShape == other.queryShape
            )

    override fun hashCode(): Int {
        var h = shapeValuesSource.hashCode()
        h = 31 * h + op.hashCode()
        h = 31 * h + queryShape.hashCode()
        return h
    }

    /** Per-segment evaluator testing [ShapeValues] against `[op]` and `[queryShape]`. */
    public class ShapePredicateValues(
        private val sv: ShapeValues,
        private val op: SpatialOperation,
        private val queryShape: Shape,
    ) {
        /** Advances to [doc] and returns `true` iff [doc] has a shape matching [op]. */
        public fun advanceExact(doc: Int): Boolean =
            sv.advanceExact(doc) && op.evaluate(sv.value(), queryShape)

        /** Returns `true` if [doc] has an indexed shape at all. */
        public fun hasValue(doc: Int): Boolean = sv.advanceExact(doc)
    }
}

/**
 * Per-segment multi-valued cache storing lists of shapes decoded from inverted index terms,
 * matching Apache Lucene's `org.apache.lucene.spatial.util.ShapeFieldCache`.
 */
public class ShapeFieldCache<T : Shape>(
    maxDoc: Int,
    private val defaultLength: Int,
) {
    private val cache: Array<MutableList<T>?> = arrayOfNulls(maxDoc)

    /** Appends [shape] to document [docId]'s list. */
    public fun add(docId: Int, shape: T) {
        var list = cache[docId]
        if (list == null) {
            list = ArrayList(defaultLength)
            cache[docId] = list
        }
        list.add(shape)
    }

    /** Returns all shapes recorded for [docId], or `null` if none. */
    public fun getShapes(docId: Int): List<T>? = cache[docId]
}

/**
 * Populates per-segment [ShapeFieldCache] instances by scanning indexed terms for [fieldName],
 * matching Apache Lucene's `org.apache.lucene.spatial.util.ShapeFieldCacheProvider`.
 */
public abstract class ShapeFieldCacheProvider<T : Shape>(
    protected val fieldName: String,
    protected val defaultSize: Int,
) {
    private val caches = HashMap<LeafReader, ShapeFieldCache<T>>()

    /** Parses an indexed term token into a shape of type [T], or `null` if not a shape leaf. */
    protected abstract fun readShape(term: String): T?

    /** Returns or builds the [ShapeFieldCache] for [reader]. */
    public fun getCache(reader: LeafReader): ShapeFieldCache<T> {
        caches[reader]?.let { return it }
        val built = ShapeFieldCache<T>(reader.maxDoc, defaultSize)
        val terms = reader.terms(fieldName)
        if (terms != null) {
            val te = terms.iterator()
            while (true) {
                val term = te.next() ?: break
                val shape = readShape(term) ?: continue
                val postings = te.postings(0)
                while (true) {
                    val doc = postings.nextDoc()
                    if (doc == com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS) break
                    built.add(doc, shape)
                }
            }
        }
        caches[reader] = built
        return built
    }
}

/**
 * Computes minimum distance from [from] across cached per-document points in [provider], matching
 * Apache Lucene's `org.apache.lucene.spatial.util.ShapeFieldCacheDistanceValueSource`.
 */
public class ShapeFieldCacheDistanceValueSource(
    public val ctx: SpatialContext,
    public val provider: ShapeFieldCacheProvider<Point>,
    public val from: Point,
    public val multiplier: Double,
) : ValueSource() {
    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val nullValue = if (ctx.isGeo()) 180.0 * multiplier else Double.MAX_VALUE
        val cache = provider.getCache(readerContext.reader)
        val calc = ctx.getDistCalc()
        return object : DoubleDocValues(this) {
            override fun exists(doc: Int): Boolean = cache.getShapes(doc) != null

            override fun doubleVal(doc: Int): Double {
                val shapes = cache.getShapes(doc) ?: return nullValue
                var minDist = calc.distance(from, shapes[0])
                for (i in 1 until shapes.size) {
                    val d = calc.distance(from, shapes[i])
                    if (d < minDist) minDist = d
                }
                return minDist * multiplier
            }
        }
    }

    override fun description(): String =
        "${this::class.simpleName}($fieldNameDescription, $from)"

    private val fieldNameDescription: String get() = provider.toString()

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is ShapeFieldCacheDistanceValueSource &&
                ctx == other.ctx &&
                from == other.from &&
                provider == other.provider &&
                multiplier == other.multiplier
            )

    override fun hashCode(): Int = from.hashCode()
}
