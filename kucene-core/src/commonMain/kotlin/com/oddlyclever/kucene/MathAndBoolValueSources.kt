package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.LeafReaderContext
import kotlin.math.pow

/**
 * Abstract marker base for boolean [ValueSource] functions, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.BoolFunction`.
 */
public abstract class BoolFunction : ValueSource()

/**
 * Unary boolean [ValueSource] decorator wrapping [source], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.SimpleBoolFunction`.
 */
public abstract class SimpleBoolFunction(
    protected val source: ValueSource,
) : BoolFunction() {
    /** Returns the short function name used in [description]. */
    protected abstract fun name(): String

    /** Evaluates the boolean result at [doc] from child [vals]. */
    protected abstract fun func(doc: Int, vals: FunctionValues): Boolean

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): BoolDocValues {
        val vals = source.getValues(context, readerContext)
        return object : BoolDocValues(this@SimpleBoolFunction) {
            override fun boolVal(doc: Int): Boolean = func(doc, vals)
            override fun exists(doc: Int): Boolean = vals.exists(doc)
            override fun toString(doc: Int): String = "${name()}(${vals.toString(doc)})"
        }
    }

    override fun description(): String = "${name()}(${source.description()})"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        source.createWeight(context, searcher)
    }

    override fun hashCode(): Int = source.hashCode() + name().hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as SimpleBoolFunction
        return source == other.source && name() == other.name()
    }
}

/**
 * N-ary boolean [ValueSource] combinator wrapping [sources], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.MultiBoolFunction`.
 */
public abstract class MultiBoolFunction(
    protected val sources: List<ValueSource>,
) : BoolFunction() {
    /** Returns the short function name used in [description]. */
    protected abstract fun name(): String

    /** Evaluates the boolean result at [doc] across [vals]. */
    protected abstract fun func(doc: Int, vals: Array<FunctionValues>): Boolean

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): BoolDocValues {
        val valsArr = Array(sources.size) { i -> sources[i].getValues(context, readerContext) }
        return object : BoolDocValues(this@MultiBoolFunction) {
            override fun boolVal(doc: Int): Boolean = func(doc, valsArr)
            override fun toString(doc: Int): String =
                MultiFunction.toString(name(), valsArr, doc)
        }
    }

    override fun description(): String =
        MultiFunction.toString(name(), sources)

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        for (source in sources) {
            source.createWeight(context, searcher)
        }
    }

    override fun hashCode(): Int = sources.hashCode() + name().hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as MultiBoolFunction
        return sources == other.sources && name() == other.name()
    }
}

/**
 * Binary comparison boolean [ValueSource] comparing [lhs] and [rhs] via [compare], matching
 * Apache Lucene's `org.apache.lucene.queries.function.valuesource.ComparisonBoolFunction`.
 */
public abstract class ComparisonBoolFunction(
    public val lhs: ValueSource,
    public val rhs: ValueSource,
    private val name: String,
) : BoolFunction() {
    /** Compares values from [lhs] and [rhs] at [doc]. */
    public abstract fun compare(doc: Int, lhs: FunctionValues, rhs: FunctionValues): Boolean

    /** Returns the comparison operator name used in [description]. */
    public open fun name(): String = name

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val lhsVals = lhs.getValues(context, readerContext)
        val rhsVals = rhs.getValues(context, readerContext)
        return object : BoolDocValues(this@ComparisonBoolFunction) {
            override fun boolVal(doc: Int): Boolean = compare(doc, lhsVals, rhsVals)
            override fun exists(doc: Int): Boolean = lhsVals.exists(doc) && rhsVals.exists(doc)
            override fun toString(doc: Int): String =
                "${name()}(${lhsVals.toString(doc)},${rhsVals.toString(doc)})"
        }
    }

    override fun description(): String = "${name()}(${lhs.description()},${rhs.description()})"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        lhs.createWeight(context, searcher)
        rhs.createWeight(context, searcher)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as ComparisonBoolFunction
        return lhs == other.lhs && rhs == other.rhs && name == other.name
    }

    override fun hashCode(): Int =
        (lhs.hashCode() * 31 + rhs.hashCode()) * 31 + name.hashCode()
}

/**
 * Sum of float child values, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.SumFloatFunction`.
 */
public open class SumFloatFunction(
    sources: Array<ValueSource>,
) : MultiFloatFunction(sources) {
    override fun name(): String = "sum"

    override fun func(doc: Int, valsArr: Array<FunctionValues>): Float {
        var total = 0.0f
        for (vals in valsArr) {
            total += vals.floatVal(doc)
        }
        return total
    }
}

/**
 * Product of float child values, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.ProductFloatFunction`.
 */
public open class ProductFloatFunction(
    sources: Array<ValueSource>,
) : MultiFloatFunction(sources) {
    override fun name(): String = "product"

    override fun func(doc: Int, valsArr: Array<FunctionValues>): Float {
        var total = 1.0f
        for (vals in valsArr) {
            total *= vals.floatVal(doc)
        }
        return total
    }
}

/**
 * Quotient `a / b` in float32 precision, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.DivFloatFunction`.
 */
public open class DivFloatFunction(
    a: ValueSource,
    b: ValueSource,
) : DualFloatFunction(a, b) {
    override fun name(): String = "div"

    override fun func(doc: Int, aVals: FunctionValues, bVals: FunctionValues): Float =
        aVals.floatVal(doc) / bVals.floatVal(doc)
}

/**
 * Power `a ^ b` cast back to float32, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.PowFloatFunction`.
 */
public open class PowFloatFunction(
    a: ValueSource,
    b: ValueSource,
) : DualFloatFunction(a, b) {
    override fun name(): String = "pow"

    override fun func(doc: Int, aVals: FunctionValues, bVals: FunctionValues): Float =
        aVals.floatVal(doc).toDouble().pow(bVals.floatVal(doc).toDouble()).toFloat()
}

/**
 * Minimum across all existing child values per document, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.MinFloatFunction`.
 */
public open class MinFloatFunction(
    sources: Array<ValueSource>,
) : MultiFloatFunction(sources) {
    override fun name(): String = "min"

    override fun exists(doc: Int, valsArr: Array<FunctionValues>): Boolean =
        valsArr.any { it.exists(doc) }

    override fun func(doc: Int, valsArr: Array<FunctionValues>): Float {
        var found = false
        var best = 0.0f
        for (vals in valsArr) {
            if (!vals.exists(doc)) continue
            val v = vals.floatVal(doc)
            if (!found) {
                best = v
                found = true
            } else if (v < best) {
                best = v
            }
        }
        return best
    }
}

/**
 * Maximum across all existing child values per document, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.MaxFloatFunction`.
 */
public open class MaxFloatFunction(
    sources: Array<ValueSource>,
) : MultiFloatFunction(sources) {
    override fun name(): String = "max"

    override fun exists(doc: Int, valsArr: Array<FunctionValues>): Boolean =
        valsArr.any { it.exists(doc) }

    override fun func(doc: Int, valsArr: Array<FunctionValues>): Float {
        var found = false
        var best = 0.0f
        for (vals in valsArr) {
            if (!vals.exists(doc)) continue
            val v = vals.floatVal(doc)
            if (!found) {
                best = v
                found = true
            } else if (v > best) {
                best = v
            }
        }
        return best
    }
}

/**
 * Affine linear transform `slope * x + intercept`, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.LinearFloatFunction`.
 */
public open class LinearFloatFunction(
    public val source: ValueSource,
    public val slope: Float,
    public val intercept: Float,
) : ValueSource() {
    override fun description(): String = "$slope*float(${source.description()})+$intercept"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val vals = source.getValues(context, readerContext)
        return object : FloatDocValues(this@LinearFloatFunction) {
            override fun floatVal(doc: Int): Float = vals.floatVal(doc) * slope + intercept
            override fun exists(doc: Int): Boolean = vals.exists(doc)
            override fun toString(doc: Int): String = "$slope*float(${vals.toString(doc)})+$intercept"
        }
    }

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        source.createWeight(context, searcher)
    }

    override fun hashCode(): Int {
        var h = source.hashCode()
        h = h * 31 + slope.toRawBits()
        h = h * 31 + intercept.toRawBits()
        return h
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LinearFloatFunction) return false
        return slope == other.slope && intercept == other.intercept && source == other.source
    }
}

/**
 * Reciprocal function `a / (m * x + b)`, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.ReciprocalFloatFunction`.
 */
public open class ReciprocalFloatFunction(
    protected val source: ValueSource,
    protected val m: Float,
    protected val a: Float,
    protected val b: Float,
) : ValueSource() {
    override fun description(): String = "$a/(float(${source.description()})*$m+$b)"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val vals = source.getValues(context, readerContext)
        return object : FloatDocValues(this@ReciprocalFloatFunction) {
            override fun floatVal(doc: Int): Float = a / (m * vals.floatVal(doc) + b)
            override fun exists(doc: Int): Boolean = vals.exists(doc)
            override fun toString(doc: Int): String = "$a/(float(${vals.toString(doc)})*$m+$b)"
        }
    }

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        source.createWeight(context, searcher)
    }

    override fun hashCode(): Int {
        var h = a.toRawBits() + m.toRawBits()
        h = 31 * h + b.toRawBits()
        return 31 * h + source.hashCode()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReciprocalFloatFunction) return false
        return m == other.m && a == other.a && b == other.b && source == other.source
    }
}

/**
 * Maps values inside `[min, max]` inclusive to [target] and other values to [defaultVal] (or the
 * original [source] value if `null`), matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.RangeMapFloatFunction`.
 */
public open class RangeMapFloatFunction(
    protected val source: ValueSource,
    protected val min: Float,
    protected val max: Float,
    protected val target: ValueSource,
    protected val defaultVal: ValueSource? = null,
) : ValueSource() {
    /** Convenience constructor using constant float [target] and optional constant [def] values. */
    public constructor(
        source: ValueSource,
        min: Float,
        max: Float,
        target: Float,
        def: Float?,
    ) : this(source, min, max, ConstValueSource(target), def?.let(::ConstValueSource))

    override fun description(): String =
        "map(${source.description()},$min,$max,${target.description()},${defaultVal?.description() ?: ""})"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val vals = source.getValues(context, readerContext)
        val targetVals = target.getValues(context, readerContext)
        val defaultVals = defaultVal?.getValues(context, readerContext)
        return object : FloatDocValues(this@RangeMapFloatFunction) {
            override fun floatVal(doc: Int): Float {
                val v = vals.floatVal(doc)
                return if (v >= min && v <= max) targetVals.floatVal(doc) else (defaultVals?.floatVal(doc) ?: v)
            }

            override fun exists(doc: Int): Boolean {
                val v = vals.floatVal(doc)
                return if (vals.exists(doc) && v >= min && v <= max) {
                    targetVals.exists(doc)
                } else {
                    defaultVals?.exists(doc) ?: vals.exists(doc)
                }
            }

            override fun toString(doc: Int): String =
                "map(${vals.toString(doc)},min=$min,max=$max,target=${targetVals.toString(doc)},defaultVal=${defaultVals?.toString(doc)})"
        }
    }

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        source.createWeight(context, searcher)
        target.createWeight(context, searcher)
        defaultVal?.createWeight(context, searcher)
    }

    override fun hashCode(): Int {
        var h = source.hashCode()
        h = 31 * h + min.toRawBits()
        h = 31 * h + max.toRawBits()
        h = 31 * h + target.hashCode()
        h = 31 * h + (defaultVal?.hashCode() ?: 0)
        return h
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RangeMapFloatFunction) return false
        return min == other.min &&
            max == other.max &&
            source == other.source &&
            target == other.target &&
            defaultVal == other.defaultVal
    }
}

/**
 * Min-max linear scaling of [source] across the index into `[min, max]`, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.ScaleFloatFunction`.
 */
public open class ScaleFloatFunction(
    protected val source: ValueSource,
    protected val min: Float,
    protected val max: Float,
) : ValueSource() {
    private data class ScaleInfo(
        val minVal: Float,
        val maxVal: Float,
    )

    private fun computeScaleInfo(
        context: MutableMap<Any, Any>,
        leaves: List<LeafReaderContext>,
    ): ScaleInfo {
        var minVal = Float.POSITIVE_INFINITY
        var maxVal = Float.NEGATIVE_INFINITY
        for (leaf in leaves) {
            val vals = source.getValues(context, leaf)
            val maxDoc = leaf.reader.maxDoc
            for (d in 0 until maxDoc) {
                if (!vals.exists(d)) continue
                val v = vals.floatVal(d)
                if (v.isNaN()) continue
                if (v < minVal) minVal = v
                if (v > maxVal) maxVal = v
            }
        }
        return ScaleInfo(minVal, maxVal).also { context[this] = it }
    }

    override fun description(): String = "scale(${source.description()},$min,$max)"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        source.createWeight(context, searcher)
        computeScaleInfo(context, searcher.leaves)
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val info = (context[this] as? ScaleInfo)
            ?: computeScaleInfo(
                context,
                (context["searcher"] as? IndexSearcher)?.leaves ?: listOf(readerContext),
            )
        val vals = source.getValues(context, readerContext)
        val minVal = info.minVal
        val maxVal = info.maxVal
        val empty = minVal == Float.POSITIVE_INFINITY
        val scale = if (empty || maxVal - minVal == 0f) 0f else (max - min) / (maxVal - minVal)
        return object : FloatDocValues(this@ScaleFloatFunction) {
            override fun exists(doc: Int): Boolean = !empty && vals.exists(doc)

            override fun floatVal(doc: Int): Float =
                if (empty || !vals.exists(doc)) 0f else (vals.floatVal(doc) - minVal) * scale + min

            override fun toString(doc: Int): String =
                "scale(${vals.toString(doc)},toMin=$min,toMax=$max,fromMin=$minVal,fromMax=$maxVal)"
        }
    }

    override fun hashCode(): Int {
        var h = min.toRawBits()
        h = 31 * h + max.toRawBits()
        return 31 * h + source.hashCode()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ScaleFloatFunction) return false
        return min == other.min && max == other.max && source == other.source
    }
}

/**
 * Conditional selector evaluating [trueSource] when [ifSource] is truthy (`boolVal(doc) == true`)
 * and [falseSource] otherwise, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.IfFunction`.
 */
public open class IfFunction(
    private val ifSource: ValueSource,
    private val trueSource: ValueSource,
    private val falseSource: ValueSource,
) : BoolFunction() {
    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val ifVals = ifSource.getValues(context, readerContext)
        val trueVals = trueSource.getValues(context, readerContext)
        val falseVals = falseSource.getValues(context, readerContext)
        return object : FunctionValues() {
            private fun pick(doc: Int): FunctionValues =
                if (ifVals.boolVal(doc)) trueVals else falseVals

            override fun byteVal(doc: Int): Byte = pick(doc).byteVal(doc)
            override fun shortVal(doc: Int): Short = pick(doc).shortVal(doc)
            override fun floatVal(doc: Int): Float = pick(doc).floatVal(doc)
            override fun intVal(doc: Int): Int = pick(doc).intVal(doc)
            override fun longVal(doc: Int): Long = pick(doc).longVal(doc)
            override fun doubleVal(doc: Int): Double = pick(doc).doubleVal(doc)
            override fun strVal(doc: Int): String? = pick(doc).strVal(doc)
            override fun boolVal(doc: Int): Boolean = pick(doc).boolVal(doc)
            override fun bytesVal(doc: Int): ByteArray? = pick(doc).bytesVal(doc)
            override fun objectVal(doc: Int): Any? = pick(doc).objectVal(doc)
            override fun exists(doc: Int): Boolean = pick(doc).exists(doc)
            override fun toString(doc: Int): String =
                "if(${ifVals.toString(doc)},${trueVals.toString(doc)},${falseVals.toString(doc)})"
        }
    }

    override fun description(): String =
        "if(${ifSource.description()},${trueSource.description()},${falseSource.description()})"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        ifSource.createWeight(context, searcher)
        trueSource.createWeight(context, searcher)
        falseSource.createWeight(context, searcher)
    }

    override fun hashCode(): Int {
        var h = ifSource.hashCode()
        h = h * 31 + trueSource.hashCode()
        h = h * 31 + falseSource.hashCode()
        return h
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IfFunction) return false
        return ifSource == other.ifSource &&
            trueSource == other.trueSource &&
            falseSource == other.falseSource
    }
}

/**
 * Fallback combinator returning the first child [ValueSource] whose [FunctionValues.exists] is
 * `true` (or the final child when none exist), matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.DefFunction`.
 */
public open class DefFunction(
    sources: List<ValueSource>,
) : MultiFunction(sources) {
    init {
        require(sources.isNotEmpty()) { "DefFunction requires at least one source" }
    }

    override fun name(): String = "def"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val valsArr = Array(sources.size) { i -> sources[i].getValues(context, readerContext) }
        return object : Values(valsArr) {
            private fun get(doc: Int): FunctionValues {
                for (vals in valsArr) {
                    if (vals.exists(doc)) return vals
                }
                return valsArr.last()
            }

            override fun byteVal(doc: Int): Byte = get(doc).byteVal(doc)
            override fun shortVal(doc: Int): Short = get(doc).shortVal(doc)
            override fun floatVal(doc: Int): Float = get(doc).floatVal(doc)
            override fun intVal(doc: Int): Int = get(doc).intVal(doc)
            override fun longVal(doc: Int): Long = get(doc).longVal(doc)
            override fun doubleVal(doc: Int): Double = get(doc).doubleVal(doc)
            override fun strVal(doc: Int): String? = get(doc).strVal(doc)
            override fun boolVal(doc: Int): Boolean = get(doc).boolVal(doc)
            override fun bytesVal(doc: Int): ByteArray? = get(doc).bytesVal(doc)
            override fun objectVal(doc: Int): Any? = get(doc).objectVal(doc)
            override fun exists(doc: Int): Boolean = valsArr.any { it.exists(doc) }
        }
    }
}
