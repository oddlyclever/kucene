package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * The value types a Lucene `SortField` sorts by. [wireName] is the Java enum constant's name, which
 * Lucene writes as a string, so it is the stable code here.
 */
public enum class SortType(public val wireName: String) {
    Score("SCORE"),
    Doc("DOC"),
    String("STRING"),
    Int("INT"),
    Float("FLOAT"),
    Long("LONG"),
    Double("DOUBLE"),
    Custom("CUSTOM"),
    StringVal("STRING_VAL"),
    Rewriteable("REWRITEABLE"),
    ;

    public companion object {
        private val BY_NAME = entries.associateBy { it.wireName }

        /** Returns the type Lucene writes as [name]. */
        public fun of(name: kotlin.String): SortType = BY_NAME[name] ?: throw CorruptIndexException("Unknown sort type $name")
    }
}

/**
 * How a multi-valued numeric field picks its sort value (`SortedNumericSelector.Type`). Lucene writes the
 * Java ordinal; [code] pins that number explicitly so reordering these members cannot change the format.
 */
public enum class SortedNumericSelector(public val code: Int) {
    Min(0),
    Max(1),
    ;

    public companion object {
        /** Returns the selector Lucene writes as [code]. */
        public fun of(code: Int): SortedNumericSelector =
            entries.firstOrNull { it.code == code } ?: throw CorruptIndexException("Unknown sorted-numeric selector $code")
    }
}

/**
 * How a multi-valued string field picks its sort value (`SortedSetSelector.Type`). Lucene writes the Java
 * ordinal; [code] pins that number explicitly so reordering these members cannot change the format.
 */
public enum class SortedSetSelector(public val code: Int) {
    Min(0),
    Max(1),
    MiddleMin(2),
    MiddleMax(3),
    ;

    public companion object {
        /** Returns the selector Lucene writes as [code]. */
        public fun of(code: Int): SortedSetSelector =
            entries.firstOrNull { it.code == code } ?: throw CorruptIndexException("Unknown sorted-set selector $code")
    }
}

/** The value a document without one sorts as. */
public sealed interface SortMissingValue {
    /** Documents without a value sort before all others (`SortField.STRING_FIRST`). */
    public data object StringFirst : SortMissingValue

    /** Documents without a value sort after all others (`SortField.STRING_LAST`). */
    public data object StringLast : SortMissingValue

    /** Missing value of an [SortType.Int] sort. */
    public data class IntValue(public val value: Int) : SortMissingValue

    /** Missing value of a [SortType.Long] sort. */
    public data class LongValue(public val value: Long) : SortMissingValue

    /** Missing value of a [SortType.Float] sort. */
    public data class FloatValue(public val value: Float) : SortMissingValue

    /** Missing value of a [SortType.Double] sort. */
    public data class DoubleValue(public val value: Double) : SortMissingValue
}

/**
 * One field of an index sort, as a segment's `.si` file records it. Each subtype is one of Lucene's
 * built-in `SortFieldProvider`s, named by [providerName], and reads and writes that provider's bytes.
 * Custom providers are not supported: reading one fails with [CorruptIndexException].
 */
public sealed class IndexSortField {
    /** The indexed field the sort reads. */
    public abstract val field: String

    /** Whether the order is descending. */
    public abstract val reverse: Boolean

    /** The name Lucene registers this field's provider under, written before its bytes. */
    public abstract val providerName: String

    internal abstract fun write(out: DataOutput)

    /**
     * A single-valued sort (`SortField`) over numeric or sorted doc values.
     *
     * @property missing [SortMissingValue.StringFirst] or [SortMissingValue.StringLast] for [SortType.String],
     * the matching numeric value for numeric types, or null.
     */
    public data class Basic(
        override val field: String,
        public val type: SortType,
        override val reverse: Boolean = false,
        public val missing: SortMissingValue? = null,
    ) : IndexSortField() {
        override val providerName: String get() = "SortField"

        override fun write(out: DataOutput) {
            out.writeString(field)
            out.writeString(type.wireName)
            out.writeInt(if (reverse) 1 else 0)
            if (missing == null) {
                out.writeInt(0)
            } else {
                out.writeInt(1)
                if (type == SortType.String) {
                    out.writeInt(
                        when (missing) {
                            SortMissingValue.StringLast -> 0
                            SortMissingValue.StringFirst -> 1
                            else -> throw IllegalArgumentException("Cannot serialize missing value $missing for type STRING")
                        },
                    )
                } else {
                    writeNumericMissing(out, type, missing)
                }
            }
        }
    }

    /** A sort over a multi-valued numeric field (`SortedNumericSortField`). */
    public data class SortedNumeric(
        override val field: String,
        public val type: SortType,
        override val reverse: Boolean = false,
        public val selector: SortedNumericSelector = SortedNumericSelector.Min,
        public val missing: SortMissingValue? = null,
    ) : IndexSortField() {
        override val providerName: String get() = "SortedNumericSortField"

        override fun write(out: DataOutput) {
            out.writeString(field)
            out.writeString(type.wireName)
            out.writeInt(if (reverse) 1 else 0)
            out.writeInt(selector.code)
            if (missing == null) {
                out.writeInt(0)
            } else {
                out.writeInt(1)
                writeNumericMissing(out, type, missing)
            }
        }
    }

    /** A sort over a multi-valued string field (`SortedSetSortField`). */
    public data class SortedSet(
        override val field: String,
        override val reverse: Boolean = false,
        public val selector: SortedSetSelector = SortedSetSelector.Min,
        public val missing: SortMissingValue? = null,
    ) : IndexSortField() {
        override val providerName: String get() = "SortedSetSortField"

        override fun write(out: DataOutput) {
            out.writeString(field)
            out.writeInt(if (reverse) 1 else 0)
            out.writeInt(selector.code)
            out.writeInt(stringMissingCode(missing))
        }
    }

    /** A sort over binary doc values (`BinarySortField`). */
    public data class Binary(
        override val field: String,
        override val reverse: Boolean = false,
        public val missing: SortMissingValue? = null,
    ) : IndexSortField() {
        override val providerName: String get() = "BinarySortField"

        override fun write(out: DataOutput) {
            out.writeString(field)
            out.writeInt(if (reverse) 1 else 0)
            out.writeInt(stringMissingCode(missing))
        }
    }

    public companion object {
        /** Reads one sort field: its provider name, then that provider's bytes. */
        public fun read(input: DataInput): IndexSortField = when (val provider = input.readString()) {
            "SortField" -> {
                val field = input.readString()
                val type = SortType.of(input.readString())
                val reverse = input.readInt() == 1
                val missing = if (input.readInt() == 1) {
                    if (type == SortType.String) {
                        if (input.readInt() == 1) SortMissingValue.StringFirst else SortMissingValue.StringLast
                    } else {
                        readNumericMissing(input, type)
                    }
                } else {
                    null
                }
                Basic(field, type, reverse, missing)
            }
            "SortedNumericSortField" -> {
                val field = input.readString()
                val type = SortType.of(input.readString())
                val reverse = input.readInt() == 1
                val selector = SortedNumericSelector.of(input.readInt())
                val missing = if (input.readInt() == 1) readNumericMissing(input, type) else null
                SortedNumeric(field, type, reverse, selector, missing)
            }
            "SortedSetSortField" -> {
                val field = input.readString()
                val reverse = input.readInt() == 1
                val selector = SortedSetSelector.of(input.readInt())
                SortedSet(field, reverse, selector, stringMissing(input.readInt()))
            }
            "BinarySortField" -> {
                val field = input.readString()
                val reverse = input.readInt() == 1
                Binary(field, reverse, stringMissing(input.readInt()))
            }
            else -> throw CorruptIndexException("Unsupported sort field provider $provider")
        }

        /** Writes [field]'s provider name, then its bytes, as `Lucene99SegmentInfoFormat` does. */
        public fun write(out: DataOutput, field: IndexSortField) {
            out.writeString(field.providerName)
            field.write(out)
        }

        private fun readNumericMissing(input: DataInput, type: SortType): SortMissingValue = when (type) {
            SortType.Int -> SortMissingValue.IntValue(input.readInt())
            SortType.Long -> SortMissingValue.LongValue(input.readLong())
            SortType.Float -> SortMissingValue.FloatValue(sortableIntToFloat(input.readInt()))
            SortType.Double -> SortMissingValue.DoubleValue(sortableLongToDouble(input.readLong()))
            else -> throw CorruptIndexException("Cannot deserialize sort of type ${type.wireName}")
        }

        private fun writeNumericMissing(out: DataOutput, type: SortType, missing: SortMissingValue) {
            when {
                type == SortType.Int && missing is SortMissingValue.IntValue -> out.writeInt(missing.value)
                type == SortType.Long && missing is SortMissingValue.LongValue -> out.writeLong(missing.value)
                type == SortType.Float && missing is SortMissingValue.FloatValue -> out.writeInt(floatToSortableInt(missing.value))
                type == SortType.Double && missing is SortMissingValue.DoubleValue -> out.writeLong(doubleToSortableLong(missing.value))
                else -> throw IllegalArgumentException("Cannot serialize missing value $missing for type ${type.wireName}")
            }
        }

        private fun stringMissing(code: Int): SortMissingValue? = when (code) {
            1 -> SortMissingValue.StringFirst
            2 -> SortMissingValue.StringLast
            else -> null
        }

        private fun stringMissingCode(missing: SortMissingValue?): Int = when (missing) {
            SortMissingValue.StringFirst -> 1
            SortMissingValue.StringLast -> 2
            null -> 0
            else -> throw IllegalArgumentException("Missing value of a string sort must be StringFirst or StringLast, got $missing")
        }

        /** Lucene's `NumericUtils.sortableFloatBits`, which is its own inverse. */
        private fun sortableFloatBits(bits: Int): Int = bits xor ((bits shr 31) and 0x7fffffff)

        private fun sortableDoubleBits(bits: Long): Long = bits xor ((bits shr 63) and 0x7fffffffffffffffL)

        private fun floatToSortableInt(value: Float): Int = sortableFloatBits(value.toBits())

        private fun sortableIntToFloat(encoded: Int): Float = Float.fromBits(sortableFloatBits(encoded))

        private fun doubleToSortableLong(value: Double): Long = sortableDoubleBits(value.toBits())

        private fun sortableLongToDouble(encoded: Long): Double = Double.fromBits(sortableDoubleBits(encoded))
    }
}
