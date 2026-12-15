package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValues
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues

/**
 * Abstract base for constant numeric [ValueSource] implementations, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.ConstNumberSource`.
 */
public abstract class ConstNumberSource : ValueSource() {
    /** Returns the constant value as an `Int`. */
    public abstract fun getInt(): Int

    /** Returns the constant value as a `Long`. */
    public abstract fun getLong(): Long

    /** Returns the constant value as a `Float`. */
    public abstract fun getFloat(): Float

    /** Returns the constant value as a `Double`. */
    public abstract fun getDouble(): Double

    /** Returns the constant value as a [Number]. */
    public abstract fun getNumber(): Number

    /** Returns the constant value as a `Boolean`. */
    public abstract fun getBool(): Boolean
}

/**
 * Constant 32-bit float [ValueSource], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.ConstValueSource`.
 */
public open class ConstValueSource(
    public val constant: Float,
) : ConstNumberSource() {
    private val dv: Double = constant.toDouble()

    override fun description(): String = "const($constant)"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues = object : FloatDocValues(this@ConstValueSource) {
        override fun floatVal(doc: Int): Float = constant
        override fun intVal(doc: Int): Int = constant.toInt()
        override fun longVal(doc: Int): Long = constant.toLong()
        override fun doubleVal(doc: Int): Double = dv
        override fun strVal(doc: Int): String = constant.toString()
        override fun objectVal(doc: Int): Any = constant
        override fun boolVal(doc: Int): Boolean = constant != 0f
        override fun toString(doc: Int): String = description()
    }

    override fun equals(other: Any?): Boolean =
        other is ConstValueSource && constant == other.constant

    override fun hashCode(): Int = constant.toRawBits() * 31

    override fun getInt(): Int = constant.toInt()
    override fun getLong(): Long = constant.toLong()
    override fun getFloat(): Float = constant
    override fun getDouble(): Double = dv
    override fun getNumber(): Number = constant
    override fun getBool(): Boolean = constant != 0f
}

/**
 * Constant 64-bit double [ValueSource], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.DoubleConstValueSource`.
 */
public open class DoubleConstValueSource(
    public val constant: Double,
) : ConstNumberSource() {
    private val fv: Float = constant.toFloat()
    private val lv: Long = constant.toLong()

    override fun description(): String = "const($constant)"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues = object : DoubleDocValues(this@DoubleConstValueSource) {
        override fun floatVal(doc: Int): Float = fv
        override fun intVal(doc: Int): Int = lv.toInt()
        override fun longVal(doc: Int): Long = lv
        override fun doubleVal(doc: Int): Double = constant
        override fun strVal(doc: Int): String = constant.toString()
        override fun objectVal(doc: Int): Any = constant
        override fun boolVal(doc: Int): Boolean = constant != 0.0
        override fun toString(doc: Int): String = description()
    }

    override fun equals(other: Any?): Boolean =
        other is DoubleConstValueSource && constant == other.constant

    override fun hashCode(): Int {
        val bits = constant.toRawBits()
        return (bits xor (bits ushr 32)).toInt()
    }

    override fun getInt(): Int = lv.toInt()
    override fun getLong(): Long = lv
    override fun getFloat(): Float = fv
    override fun getDouble(): Double = constant
    override fun getNumber(): Number = constant
    override fun getBool(): Boolean = constant != 0.0
}

/**
 * Constant UTF-8 string [ValueSource], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.LiteralValueSource`.
 */
public open class LiteralValueSource(
    public val string: String,
) : ValueSource() {
    private val bytes: ByteArray = string.encodeToByteArray()

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues = object : StrDocValues(this@LiteralValueSource) {
        override fun strVal(doc: Int): String = string

        override fun bytesVal(doc: Int): ByteArray = bytes.copyOf()

        override fun toString(doc: Int): String = "literal($string)"
    }

    override fun description(): String = "literal($string)"

    override fun equals(other: Any?): Boolean =
        other is LiteralValueSource && string == other.string

    override fun hashCode(): Int = 0x05e3a91c + string.hashCode()
}

/**
 * Base class for [ValueSource] implementations backed by segment doc values for [field], matching
 * Apache Lucene's `org.apache.lucene.queries.function.valuesource.FieldCacheSource`.
 */
public abstract class FieldCacheSource(
    public val field: String,
) : ValueSource() {
    override fun description(): String = field

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as FieldCacheSource
        return field == other.field
    }

    override fun hashCode(): Int = field.hashCode()
}

/**
 * Base class for unary function [ValueSource] decorators wrapping [source], matching Apache
 * Lucene's `org.apache.lucene.queries.function.valuesource.SingleFunction`.
 */
public abstract class SingleFunction(
    protected val source: ValueSource,
) : ValueSource() {
    /** Returns the short function name used in [description]. */
    protected abstract fun name(): String

    override fun description(): String = "${name()}(${source.description()})"

    override fun hashCode(): Int = source.hashCode() + name().hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as SingleFunction
        return source == other.source && name() == other.name()
    }

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        source.createWeight(context, searcher)
    }
}

/**
 * Base class for n-ary function [ValueSource] combinators wrapping [sources], matching Apache
 * Lucene's `org.apache.lucene.queries.function.valuesource.MultiFunction`.
 */
public abstract class MultiFunction(
    protected val sources: List<ValueSource>,
) : ValueSource() {
    /** Returns the short function name used in [description]. */
    protected abstract fun name(): String

    override fun description(): String =
        toString(name(), sources)

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        for (source in sources) {
            source.createWeight(context, searcher)
        }
    }

    override fun hashCode(): Int = sources.hashCode() + name().hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as MultiFunction
        return sources == other.sources && name() == other.name()
    }

    /** Multi-input [FunctionValues] helper holding each child [ValueSource]'s [FunctionValues]. */
    public open inner class Values(
        protected val valsArr: Array<FunctionValues>,
    ) : FunctionValues() {
        override fun toString(doc: Int): String =
            toString(name(), valsArr, doc)

        override fun getValueFiller(): ValueFiller = object : ValueFiller() {
            private var v: Any? = null

            override fun getValue(): Any? = v

            override fun fillValue(doc: Int) {
                v = objectVal(doc)
            }
        }
    }

    public companion object {
        /** Whether every one of [values] has a value for [doc], like Lucene's `MultiFunction.allExists`. */
        public fun allExists(doc: Int, vararg values: FunctionValues): Boolean = values.all { it.exists(doc) }

        /** Whether any of [values] has a value for [doc], like Lucene's `MultiFunction.anyExists`. */
        public fun anyExists(doc: Int, vararg values: FunctionValues): Boolean = values.any { it.exists(doc) }

        /** Formats `name(s0,s1,...)` for [sources]. */
        public fun description(sources: List<ValueSource>): String =
            sources.joinToString(",") { it.description() }

        /** Formats `name(desc0,desc1,...)` for a [MultiFunction]. */
        public fun toString(name: String, sources: List<ValueSource>): String =
            "$name(${sources.joinToString(",") { it.description() }})"

        /** Formats per-document child values as `name(v0,v1,...)`. */
        public fun toString(name: String, valsArr: Array<FunctionValues>, doc: Int): String =
            "$name(${valsArr.joinToString(",") { it.toString(doc) }})"
    }
}

/**
 * Abstract base for multi-dimensional [ValueSource] implementations, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.MultiValueSource`.
 */
public abstract class MultiValueSource : ValueSource() {
    /** Number of vector dimensions produced per document. */
    public abstract fun dimension(): Int
}

/**
 * Groups multiple scalar [sources] into a fixed-dimension [MultiValueSource], matching Apache
 * Lucene's `org.apache.lucene.queries.function.valuesource.VectorValueSource`.
 */
public open class VectorValueSource(
    /** Constituent scalar [ValueSource] list. */
    public val sources: List<ValueSource>,
) : MultiValueSource() {
    override fun dimension(): Int = sources.size

    /** Returns the short function name (`vector`) used in [description]. */
    public open fun name(): String = "vector"

    override fun description(): String =
        "${name()}(${sources.joinToString(",") { it.description() }})"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        for (source in sources) {
            source.createWeight(context, searcher)
        }
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val valsArr = Array(sources.size) { i -> sources[i].getValues(context, readerContext) }
        return object : FunctionValues() {
            override fun byteVal(doc: Int, vals: ByteArray) {
                for (i in valsArr.indices) vals[i] = valsArr[i].byteVal(doc)
            }

            override fun shortVal(doc: Int, vals: ShortArray) {
                for (i in valsArr.indices) vals[i] = valsArr[i].shortVal(doc)
            }

            override fun intVal(doc: Int, vals: IntArray) {
                for (i in valsArr.indices) vals[i] = valsArr[i].intVal(doc)
            }

            override fun longVal(doc: Int, vals: LongArray) {
                for (i in valsArr.indices) vals[i] = valsArr[i].longVal(doc)
            }

            override fun floatVal(doc: Int, vals: FloatArray) {
                for (i in valsArr.indices) vals[i] = valsArr[i].floatVal(doc)
            }

            override fun doubleVal(doc: Int, vals: DoubleArray) {
                for (i in valsArr.indices) vals[i] = valsArr[i].doubleVal(doc)
            }

            override fun strVal(doc: Int, vals: Array<String?>) {
                for (i in valsArr.indices) vals[i] = valsArr[i].strVal(doc)
            }

            override fun toString(doc: Int): String =
                "${name()}(${valsArr.joinToString(",") { it.toString(doc) }})"
        }
    }

    override fun equals(other: Any?): Boolean =
        other is VectorValueSource && this::class == other::class && sources == other.sources

    override fun hashCode(): Int = sources.hashCode()
}

/**
 * Base [FunctionValues] for vector-field doc-value iterators checking presence via
 * [getVectorIterator], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.VectorFieldFunction`.
 */
public abstract class VectorFieldFunction protected constructor(
    protected val valueSource: ValueSource,
) : FunctionValues() {
    protected var lastDocID: Int = -1

    /** Returns the underlying vector iterator whose docIDs indicate populated documents. */
    protected abstract fun getVectorIterator(): DocIdSetIterator

    override fun toString(doc: Int): String = "${valueSource.description()}=${strVal(doc)}"

    override fun exists(doc: Int): Boolean {
        val it = getVectorIterator()
        val cur = it.docID()
        val positioned = when {
            cur < doc -> it.advance(doc)
            else -> cur
        }
        lastDocID = doc
        return positioned == doc
    }
}

/**
 * Unary float function [ValueSource] transforming one child [FunctionValues] via [func], matching
 * Apache Lucene's `org.apache.lucene.queries.function.valuesource.SimpleFloatFunction`.
 */
public abstract class SimpleFloatFunction(
    source: ValueSource,
) : SingleFunction(source) {
    /** Evaluates the derived float value at [doc] from [vals]. */
    protected abstract fun func(doc: Int, vals: FunctionValues): Float

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val vals = source.getValues(context, readerContext)
        return object : FloatDocValues(this@SimpleFloatFunction) {
            override fun floatVal(doc: Int): Float = func(doc, vals)
            override fun exists(doc: Int): Boolean = vals.exists(doc)
            override fun toString(doc: Int): String = "${name()}(${vals.toString(doc)})"
        }
    }
}

/**
 * Binary float function [ValueSource] combining [a] and [b] via [func], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.DualFloatFunction`.
 */
public abstract class DualFloatFunction(
    protected val a: ValueSource,
    protected val b: ValueSource,
) : ValueSource() {
    /** Returns the short function name used in [description]. */
    protected abstract fun name(): String

    /** Evaluates the derived float value at [doc] from [aVals] and [bVals]. */
    protected abstract fun func(doc: Int, aVals: FunctionValues, bVals: FunctionValues): Float

    override fun description(): String = "${name()}(${a.description()},${b.description()})"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        a.createWeight(context, searcher)
        b.createWeight(context, searcher)
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val aVals = a.getValues(context, readerContext)
        val bVals = b.getValues(context, readerContext)
        return object : FloatDocValues(this@DualFloatFunction) {
            override fun floatVal(doc: Int): Float = func(doc, aVals, bVals)
            override fun exists(doc: Int): Boolean = aVals.exists(doc) && bVals.exists(doc)
            override fun toString(doc: Int): String = "${name()}(${aVals.toString(doc)},${bVals.toString(doc)})"
        }
    }

    override fun hashCode(): Int =
        (a.hashCode() * 31 + b.hashCode()) * 31 + name().hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as DualFloatFunction
        return a == other.a && b == other.b && name() == other.name()
    }
}

/**
 * N-ary float function [ValueSource] combining [sources] via [func], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.MultiFloatFunction`.
 */
public abstract class MultiFloatFunction(
    protected val sources: Array<ValueSource>,
) : ValueSource() {
    /** Returns the short function name used in [description]. */
    protected abstract fun name(): String

    /** Evaluates the derived float value at [doc] from [valsArr]. */
    protected abstract fun func(doc: Int, valsArr: Array<FunctionValues>): Float

    /** Returns `true` if enough sub-values exist at [doc] to produce a result. */
    protected open fun exists(doc: Int, valsArr: Array<FunctionValues>): Boolean =
        valsArr.all { it.exists(doc) }

    override fun description(): String =
        "${name()}(${sources.joinToString(",") { it.description() }})"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        for (source in sources) {
            source.createWeight(context, searcher)
        }
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val valsArr = Array(sources.size) { i -> sources[i].getValues(context, readerContext) }
        return object : FloatDocValues(this@MultiFloatFunction) {
            override fun floatVal(doc: Int): Float = func(doc, valsArr)
            override fun exists(doc: Int): Boolean = this@MultiFloatFunction.exists(doc, valsArr)
            override fun toString(doc: Int): String =
                "${name()}(${valsArr.joinToString(",") { it.toString(doc) }})"
        }
    }

    override fun hashCode(): Int =
        sources.contentHashCode() * 31 + name().hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as MultiFloatFunction
        return sources.contentEquals(other.sources) && name() == other.name()
    }
}

private class CachedNumericCursor(
    private val opener: () -> NumericDocValues,
) {
    private var dv: NumericDocValues = opener()
    private var lastDoc: Int = -1
    private var lastExists: Boolean = false
    private var lastVal: Long = 0L

    fun advanceTo(doc: Int): Boolean {
        if (doc == lastDoc) return lastExists
        if (doc < lastDoc) {
            dv = opener()
        }
        lastDoc = doc
        lastExists = dv.advanceExact(doc)
        lastVal = if (lastExists) dv.longValue() else 0L
        return lastExists
    }

    fun rawLong(): Long = lastVal
}

/**
 * 32-bit integer numeric doc-values [ValueSource] for [field], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.IntFieldSource`.
 */
public open class IntFieldSource(
    field: String,
) : FieldCacheSource(field) {
    override fun description(): String = "int($field)"

    override fun getSortField(reverse: Boolean): SortField =
        SortField.Numeric(field, reverse)

    /** Opens the underlying [NumericDocValues] cursor for [readerContext]. */
    protected open fun getNumericDocValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): NumericDocValues = DocValues.getNumeric(readerContext.reader, field)

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val cursor = CachedNumericCursor { getNumericDocValues(context, readerContext) }
        return object : IntDocValues(this@IntFieldSource) {
            override fun exists(doc: Int): Boolean = cursor.advanceTo(doc)

            override fun intVal(doc: Int): Int =
                if (cursor.advanceTo(doc)) cursor.rawLong().toInt() else 0
        }
    }
}

/**
 * 64-bit long numeric doc-values [ValueSource] for [field], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.LongFieldSource`.
 */
public open class LongFieldSource(
    field: String,
) : FieldCacheSource(field) {
    override fun description(): String = "long($field)"

    /** Parses an external string range endpoint to a `Long`. */
    public open fun externalToLong(extVal: String): Long = extVal.toLong()

    /** Boxes a `Long` value for [FunctionValues.objectVal]. */
    public open fun longToObject(`val`: Long): Any = `val`

    /** Formats a `Long` value for [FunctionValues.strVal]. */
    public open fun longToString(`val`: Long): String = `val`.toString()

    override fun getSortField(reverse: Boolean): SortField =
        SortField.Numeric(field, reverse)

    /** Opens the underlying [NumericDocValues] cursor for [readerContext]. */
    protected open fun getNumericDocValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): NumericDocValues = DocValues.getNumeric(readerContext.reader, field)

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val cursor = CachedNumericCursor { getNumericDocValues(context, readerContext) }
        return object : LongDocValues(this@LongFieldSource) {
            override fun exists(doc: Int): Boolean = cursor.advanceTo(doc)

            override fun longVal(doc: Int): Long =
                if (cursor.advanceTo(doc)) cursor.rawLong() else 0L

            override fun externalToLong(extVal: String): Long =
                this@LongFieldSource.externalToLong(extVal)

            override fun strVal(doc: Int): String =
                longToString(longVal(doc))

            override fun objectVal(doc: Int): Any? =
                if (exists(doc)) longToObject(cursor.rawLong()) else null
        }
    }
}

/**
 * 32-bit IEEE float numeric doc-values [ValueSource] for [field], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.FloatFieldSource`.
 */
public open class FloatFieldSource(
    field: String,
) : FieldCacheSource(field) {
    override fun description(): String = "float($field)"

    override fun getSortField(reverse: Boolean): SortField =
        SortField.Values(DoubleValuesSource.fromFloatField(field), reverse)

    /** Opens the underlying [NumericDocValues] cursor storing float bits for [readerContext]. */
    protected open fun getNumericDocValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): NumericDocValues = DocValues.getNumeric(readerContext.reader, field)

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val cursor = CachedNumericCursor { getNumericDocValues(context, readerContext) }
        return object : FloatDocValues(this@FloatFieldSource) {
            override fun exists(doc: Int): Boolean = cursor.advanceTo(doc)

            override fun floatVal(doc: Int): Float =
                if (cursor.advanceTo(doc)) Float.fromBits(cursor.rawLong().toInt()) else 0f
        }
    }
}

/**
 * 64-bit IEEE double numeric doc-values [ValueSource] for [field], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.DoubleFieldSource`.
 */
public open class DoubleFieldSource(
    field: String,
) : FieldCacheSource(field) {
    override fun description(): String = "double($field)"

    override fun getSortField(reverse: Boolean): SortField =
        SortField.DoubleField(field, reverse)

    /** Opens the underlying [NumericDocValues] cursor storing double bits for [readerContext]. */
    protected open fun getNumericDocValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): NumericDocValues = DocValues.getNumeric(readerContext.reader, field)

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val cursor = CachedNumericCursor { getNumericDocValues(context, readerContext) }
        return object : DoubleDocValues(this@DoubleFieldSource) {
            override fun exists(doc: Int): Boolean = cursor.advanceTo(doc)

            override fun doubleVal(doc: Int): Double =
                if (cursor.advanceTo(doc)) Double.fromBits(cursor.rawLong()) else 0.0
        }
    }
}

/**
 * Binary / sorted-string doc-values [ValueSource] for [field], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.BytesRefFieldSource`.
 */
public open class BytesRefFieldSource(
    field: String,
) : FieldCacheSource(field) {
    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val fi = readerContext.reader.fieldInfos.fieldInfo(field)
        if (fi != null && fi.docValuesType == DocValuesType.BINARY) {
            var binaryValues: BinaryDocValues = DocValues.getBinary(readerContext.reader, field)
            var lastDoc = -1
            var lastExists = false
            var lastBytes: ByteArray? = null
            fun advanceTo(doc: Int): Boolean {
                if (doc == lastDoc) return lastExists
                if (doc < lastDoc) {
                    binaryValues = DocValues.getBinary(readerContext.reader, field)
                }
                lastDoc = doc
                lastExists = binaryValues.advanceExact(doc)
                lastBytes = if (lastExists) binaryValues.binaryValue() else null
                return lastExists
            }
            return object : FunctionValues() {
                override fun exists(doc: Int): Boolean = advanceTo(doc)

                override fun bytesVal(doc: Int): ByteArray? =
                    if (advanceTo(doc)) lastBytes else null

                override fun strVal(doc: Int): String? =
                    bytesVal(doc)?.decodeToString()

                override fun objectVal(doc: Int): Any? = bytesVal(doc)

                override fun boolVal(doc: Int): Boolean = exists(doc)

                override fun toString(doc: Int): String = "${description()}=${strVal(doc)}"
            }
        }
        return object : DocTermsIndexDocValues(this@BytesRefFieldSource, readerContext, field) {
            override fun toTerm(readableValue: String): String = readableValue

            override fun objectVal(doc: Int): Any? = bytesVal(doc)
        }
    }
}

/**
 * Enumerated integer doc-values [ValueSource] mapping ordinal codes to label strings, matching
 * Apache Lucene's `org.apache.lucene.queries.function.valuesource.EnumFieldSource`.
 */
public open class EnumFieldSource(
    field: String,
    public val enumIntToStringMap: Map<Int, String>,
    public val enumStringToIntMap: Map<String, Int>,
) : FieldCacheSource(field) {
    override fun description(): String = "enum($field)"

    private fun intValueToString(intVal: Int): String? = enumIntToStringMap[intVal]

    private fun stringValueToInt(stringVal: String): Int =
        enumStringToIntMap[stringVal] ?: DEFAULT_VALUE

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val cursor = CachedNumericCursor { DocValues.getNumeric(readerContext.reader, field) }
        return object : IntDocValues(this@EnumFieldSource) {
            override fun exists(doc: Int): Boolean = cursor.advanceTo(doc)

            override fun intVal(doc: Int): Int =
                if (cursor.advanceTo(doc)) cursor.rawLong().toInt() else DEFAULT_VALUE

            override fun strVal(doc: Int): String =
                if (cursor.advanceTo(doc)) {
                    intValueToString(cursor.rawLong().toInt()) ?: DEFAULT_VALUE.toString()
                } else {
                    DEFAULT_VALUE.toString()
                }

            override fun objectVal(doc: Int): Any? =
                if (exists(doc)) strVal(doc) else null

            override fun getRangeScorer(
                readerContext: LeafReaderContext,
                lowerVal: String?,
                upperVal: String?,
                includeLower: Boolean,
                includeUpper: Boolean,
            ): ValueSourceScorer {
                var lower = lowerVal?.let(::stringValueToInt) ?: Int.MIN_VALUE
                var upper = upperVal?.let(::stringValueToInt) ?: Int.MAX_VALUE
                var none = false
                if (!includeLower && lowerVal != null) {
                    if (lower == Int.MAX_VALUE) none = true else lower++
                }
                if (!includeUpper && upperVal != null) {
                    if (upper == Int.MIN_VALUE) none = true else upper--
                }
                val l = lower
                val u = upper
                return object : ValueSourceScorer(readerContext, this) {
                    override fun matches(doc: Int): Boolean {
                        if (none || !exists(doc)) return false
                        val v = intVal(doc)
                        return v in l..u
                    }
                }
            }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        other as EnumFieldSource
        return enumIntToStringMap == other.enumIntToStringMap &&
            enumStringToIntMap == other.enumStringToIntMap
    }

    override fun hashCode(): Int {
        var h = super.hashCode()
        h = 31 * h + enumIntToStringMap.hashCode()
        h = 31 * h + enumStringToIntMap.hashCode()
        return h
    }

    public companion object {
        internal const val DEFAULT_VALUE: Int = -1
    }
}

/**
 * Multi-valued sorted-set string doc-values [ValueSource] selecting one value per document via
 * [selector], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.SortedSetFieldSource`.
 */
public open class SortedSetFieldSource(
    field: String,
    protected val selector: SortedSetSelector = SortedSetSelector.Min,
) : FieldCacheSource(field) {
    override fun getSortField(reverse: Boolean): SortField =
        SortField.SortedSet(field, reverse, selector)

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val sortedView = SortedSetSelector.wrap(DocValues.getSortedSet(readerContext.reader, field), selector)
        return object : DocTermsIndexDocValues(this@SortedSetFieldSource, sortedView) {
            override fun toTerm(readableValue: String): String = readableValue

            override fun objectVal(doc: Int): Any? = strVal(doc)
        }
    }

    override fun description(): String = "sortedset($field,selector=$selector)"

    override fun hashCode(): Int = 31 * super.hashCode() + selector.hashCode()

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        other as SortedSetFieldSource
        return selector == other.selector
    }
}

/**
 * Multi-valued 32-bit integer sorted-numeric doc-values [ValueSource] selecting one value per
 * document via [selector], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.MultiValuedIntFieldSource`.
 */
public open class MultiValuedIntFieldSource(
    field: String,
    protected val selector: SortedNumericSelector,
    public val missingValue: Int? = null,
) : IntFieldSource(field) {
    override fun getSortField(reverse: Boolean): SortField =
        SortField.SortedNumeric(field, NumericSortType.Int, reverse, selector, missingValue?.toDouble())

    override fun description(): String = "int($field,$selector)"

    override fun getNumericDocValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): NumericDocValues =
        SortedNumericSelector.wrap(DocValues.getSortedNumeric(readerContext.reader, field), selector)

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        other as MultiValuedIntFieldSource
        return selector == other.selector
    }

    override fun hashCode(): Int = 31 * super.hashCode() + selector.hashCode()
}

/**
 * Multi-valued 64-bit long sorted-numeric doc-values [ValueSource] selecting one value per
 * document via [selector], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.MultiValuedLongFieldSource`.
 */
public open class MultiValuedLongFieldSource(
    field: String,
    protected val selector: SortedNumericSelector,
    public val missingValue: Long? = null,
) : LongFieldSource(field) {
    override fun getSortField(reverse: Boolean): SortField =
        SortField.SortedNumeric(field, NumericSortType.Long, reverse, selector, missingValue?.toDouble())

    override fun description(): String = "long($field,$selector)"

    override fun getNumericDocValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): NumericDocValues =
        SortedNumericSelector.wrap(DocValues.getSortedNumeric(readerContext.reader, field), selector)

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        other as MultiValuedLongFieldSource
        return selector == other.selector
    }

    override fun hashCode(): Int = 31 * super.hashCode() + selector.hashCode()
}

/**
 * Multi-valued 32-bit float sorted-numeric doc-values [ValueSource] decoding sortable float bits
 * selected via [selector], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.MultiValuedFloatFieldSource`.
 */
public open class MultiValuedFloatFieldSource(
    field: String,
    protected val selector: SortedNumericSelector,
    public val missingValue: Float? = null,
) : FloatFieldSource(field) {
    override fun getSortField(reverse: Boolean): SortField =
        SortField.SortedNumeric(field, NumericSortType.Float, reverse, selector, missingValue?.toDouble())

    override fun description(): String = "float($field,$selector)"

    override fun getNumericDocValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): NumericDocValues {
        val inner = SortedNumericSelector.wrap(DocValues.getSortedNumeric(readerContext.reader, field), selector)
        return object : NumericDocValues() {
            override fun docID(): Int = inner.docID()
            override fun nextDoc(): Int = inner.nextDoc()
            override fun advance(target: Int): Int = inner.advance(target)
            override fun advanceExact(target: Int): Boolean = inner.advanceExact(target)
            override fun cost(): Long = inner.cost()
            override fun longValue(): Long {
                val sortable = inner.longValue().toInt()
                return (sortable xor ((sortable shr 31) and 0x7fffffff)).toLong()
            }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        other as MultiValuedFloatFieldSource
        return selector == other.selector
    }

    override fun hashCode(): Int = 31 * super.hashCode() + selector.hashCode()
}

/**
 * Multi-valued 64-bit double sorted-numeric doc-values [ValueSource] decoding sortable double bits
 * selected via [selector], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.MultiValuedDoubleFieldSource`.
 */
public open class MultiValuedDoubleFieldSource(
    field: String,
    protected val selector: SortedNumericSelector,
    public val missingValue: Double? = null,
) : DoubleFieldSource(field) {
    override fun getSortField(reverse: Boolean): SortField =
        SortField.SortedNumeric(field, NumericSortType.Double, reverse, selector, missingValue)

    override fun description(): String = "double($field,$selector)"

    override fun getNumericDocValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): NumericDocValues {
        val inner = SortedNumericSelector.wrap(DocValues.getSortedNumeric(readerContext.reader, field), selector)
        return object : NumericDocValues() {
            override fun docID(): Int = inner.docID()
            override fun nextDoc(): Int = inner.nextDoc()
            override fun advance(target: Int): Int = inner.advance(target)
            override fun advanceExact(target: Int): Boolean = inner.advanceExact(target)
            override fun cost(): Long = inner.cost()
            override fun longValue(): Long {
                val sortable = inner.longValue()
                return sortable xor ((sortable shr 63) and 0x7fffffffffffffffL)
            }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        other as MultiValuedDoubleFieldSource
        return selector == other.selector
    }

    override fun hashCode(): Int = 31 * super.hashCode() + selector.hashCode()
}
