package com.oddlyclever.kucene.document.column

import com.oddlyclever.kucene.TokenStream
import com.oddlyclever.kucene.store.Float16
import com.oddlyclever.kucene.store.NumericUtils
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexableFieldType
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.VectorSimilarityKind

/**
 * Single field's columnar values across a [ColumnBatch], carrying field metadata and cursor
 * factories without holding per-document heap objects, matching Apache Lucene's
 * `org.apache.lucene.document.column.Column`.
 */
public abstract class Column protected constructor(
    private val name: String,
    private val fieldType: IndexableFieldType,
    private val density: Density,
) {
    /** Whether every batch document provides a single value (`DENSE`) or may omit/repeat (`SPARSE`). */
    public enum class Density {
        /** One value for every batch-local document ID in `[0, numDocs)`. */
        DENSE,

        /** Sparse or multi-valued document stream. */
        SPARSE,
    }

    /** Returns the field name. */
    public fun name(): String = name

    /** Returns the [IndexableFieldType] describing how this column is indexed. */
    public fun fieldType(): IndexableFieldType = fieldType

    /** Returns whether this column is [Density.DENSE] or [Density.SPARSE]. */
    public fun density(): Density = density
}

/**
 * Column-oriented batch of documents sharing identical field columns, matching Apache Lucene's
 * `org.apache.lucene.document.column.ColumnBatch`.
 */
public abstract class ColumnBatch {
    /** Returns the number of documents in this batch. */
    public abstract fun numDocs(): Int

    /** Returns the columns making up this batch. */
    public abstract fun columns(): Iterable<Column>
}

/**
 * Tuple cursor yielding `(docID, longValue)` pairs from a [LongColumn], matching Apache Lucene's
 * `org.apache.lucene.document.column.LongTupleCursor`.
 */
public abstract class LongTupleCursor {
    /** Advances to the next document ID, returning [DocIdSetIterator.NO_MORE_DOCS] when exhausted. */
    public abstract fun nextDoc(): Int

    /** Returns the 64-bit value associated with the current document. */
    public abstract fun longValue(): Long
}

/**
 * Dense cursor producing [size] consecutive `long` values starting at batch doc `0`, matching
 * Apache Lucene's `org.apache.lucene.document.column.LongValuesCursor`.
 */
public abstract class LongValuesCursor protected constructor(
    private val size: Int,
) {
    /** Total number of values this cursor produces. */
    public fun size(): Int = size

    /** Returns the next `long` value for the current batch document. */
    public abstract fun nextLong(): Long

    /** Copies [length] consecutive doc-value longs into [dst] starting at [offset]. */
    public open fun fillDocValues(dst: LongArray, offset: Int, length: Int) {
        for (i in 0 until length) {
            dst[offset + i] = nextLong()
        }
    }

    /** Encodes [length] values as big-endian 8-byte sortable points into [dst] at [offset]. */
    public open fun fillLongPoints(dst: ByteArray, offset: Int, length: Int) {
        for (i in 0 until length) {
            NumericUtils.longToSortableBytes(nextLong(), dst, offset + (i shl 3))
        }
    }

    /** Encodes [length] values as big-endian 4-byte sortable points into [dst] at [offset]. */
    public open fun fillIntPoints(dst: ByteArray, offset: Int, length: Int) {
        for (i in 0 until length) {
            NumericUtils.intToSortableBytes(nextLong().toInt(), dst, offset + (i shl 2))
        }
    }
}

/**
 * Generic `(docID, value)` tuple cursor, matching Apache Lucene's
 * `org.apache.lucene.document.column.ObjectTupleCursor`.
 */
public abstract class ObjectTupleCursor<T> {
    /** Advances to the next document ID, returning [DocIdSetIterator.NO_MORE_DOCS] when exhausted. */
    public abstract fun nextDoc(): Int

    /** Returns the typed value associated with the current document. */
    public abstract fun value(): T
}

/**
 * Dense cursor producing [size] consecutive binary values starting at batch doc `0`, matching
 * Apache Lucene's `org.apache.lucene.document.column.BytesRefValuesCursor`.
 */
public abstract class BytesRefValuesCursor protected constructor(
    private val size: Int,
) {
    /** Total number of values this cursor produces. */
    public fun size(): Int = size

    /** Returns the next binary payload for the current batch document. */
    public abstract fun nextValue(): ByteArray

    /**
     * Copies [length] fixed-[width]-byte payloads into [dst] starting at [offset].
     *
     * @throws IllegalArgumentException if any payload length differs from [width].
     */
    public open fun fillPackedPoints(dst: ByteArray, offset: Int, length: Int, width: Int) {
        for (i in 0 until length) {
            val v = nextValue()
            require(v.size == width) {
                "dense point value has length=${v.size} but should be $width"
            }
            v.copyInto(dst, destinationOffset = offset + i * width, startIndex = 0, endIndex = width)
        }
    }
}

/**
 * Tuple cursor yielding `(docID, ordValue)` pairs from a [DictionaryColumn], matching Apache
 * Lucene's `org.apache.lucene.document.column.OrdinalsTupleCursor`.
 */
public abstract class OrdinalsTupleCursor {
    /** Advances to the next document ID, returning [DocIdSetIterator.NO_MORE_DOCS] when exhausted. */
    public abstract fun nextDoc(): Int

    /** Returns the zero-based dictionary ordinal for the current document. */
    public abstract fun ordValue(): Int
}

/**
 * Dense cursor producing [size] consecutive ordinal values starting at batch doc `0`, matching Apache
 * Lucene's `org.apache.lucene.document.column.OrdinalsCursor`.
 */
public abstract class OrdinalsCursor protected constructor(
    private val size: Int,
) {
    /** Total number of ordinals this cursor produces. */
    public fun size(): Int = size

    /** Returns the next dictionary ordinal for the current batch document. */
    public abstract fun nextOrd(): Int
}

/**
 * Column providing 64-bit numeric values backed by tuple or dense cursors, matching Apache
 * Lucene's `org.apache.lucene.document.column.LongColumn`.
 */
public abstract class LongColumn : Column {
    /** Interpretation of the stored 64-bit lane. */
    public enum class NumericKind {
        INT,
        LONG,
        FLOAT,
        DOUBLE,
    }

    private val numericKind: NumericKind

    /** Creates a [LongColumn] with [NumericKind.LONG]. */
    protected constructor(
        name: String,
        fieldType: IndexableFieldType,
        density: Density,
    ) : this(name, fieldType, density, NumericKind.LONG)

    /** Creates a [LongColumn] with an explicit [numericKind]. */
    protected constructor(
        name: String,
        fieldType: IndexableFieldType,
        density: Density,
        numericKind: NumericKind,
    ) : super(name, fieldType, density) {
        this.numericKind = numericKind
    }

    /** Returns a fresh tuple cursor starting at the beginning of the batch. */
    public abstract fun tuples(): LongTupleCursor

    /** Returns a dense values cursor when [density] is [Density.DENSE]. */
    public open fun values(): LongValuesCursor {
        throw UnsupportedOperationException(
            "values() requires density() == DENSE for column \"${name()}\"",
        )
    }

    /** Returns the [NumericKind] interpretation of values in this column. */
    public fun numericKind(): NumericKind = numericKind

    /** Returns the default [StoredValue.Type] derived from [numericKind]. */
    public fun storedType(): StoredValue.Type = when (numericKind) {
        NumericKind.INT -> StoredValue.Type.INTEGER
        NumericKind.LONG -> StoredValue.Type.LONG
        NumericKind.FLOAT -> StoredValue.Type.FLOAT
        NumericKind.DOUBLE -> StoredValue.Type.DOUBLE
    }
}

/**
 * Column providing variable-length binary/text values, matching Apache Lucene's
 * `org.apache.lucene.document.column.BinaryColumn`.
 */
public abstract class BinaryColumn protected constructor(
    name: String,
    fieldType: IndexableFieldType,
    density: Density,
) : Column(name, fieldType, density) {
    /** Returns the stored-field representation type (defaults to [StoredValue.Type.BINARY]). */
    public open fun storedType(): StoredValue.Type = StoredValue.Type.BINARY

    /** Returns a fresh tuple cursor yielding binary values. */
    public abstract fun tuples(): ObjectTupleCursor<ByteArray>

    /** Returns a dense values cursor when [density] is [Density.DENSE]. */
    public open fun values(): BytesRefValuesCursor {
        throw UnsupportedOperationException(
            "values() requires density() == DENSE for column \"${name()}\"",
        )
    }
}

/**
 * Dictionary-encoded column mapping document ordinals into an immutable [dictionary] term list,
 * matching Apache Lucene's `org.apache.lucene.document.column.DictionaryColumn`.
 */
public abstract class DictionaryColumn protected constructor(
    name: String,
    fieldType: IndexableFieldType,
    density: Density,
    private val dictionary: List<ByteArray>,
) : Column(name, fieldType, density) {
    private val dictSnapshot: List<ByteArray> = dictionary.map { it.copyOf() }

    /** Returns the immutable term dictionary indexed by ordinal. */
    public fun dictionary(): List<ByteArray> = dictSnapshot

    /** Returns a fresh tuple cursor yielding `(docID, ord)` pairs. */
    public abstract fun tuples(): OrdinalsTupleCursor

    /** Returns a dense ordinals cursor when [density] is [Density.DENSE]. */
    public open fun values(): OrdinalsCursor {
        throw UnsupportedOperationException(
            "values() requires density() == DENSE for column \"${name()}\"",
        )
    }

    /** Returns the stored-field representation type (defaults to [StoredValue.Type.STRING]). */
    public open fun storedType(): StoredValue.Type = StoredValue.Type.STRING
}

/**
 * Column yielding pre-analyzed [TokenStream]s per document, matching Apache Lucene's
 * `org.apache.lucene.document.column.TokenStreamColumn`.
 */
public abstract class TokenStreamColumn protected constructor(
    name: String,
    fieldType: IndexableFieldType,
    density: Density,
) : Column(name, fieldType, density) {
    /** Returns a fresh tuple cursor yielding per-document [TokenStream] values. */
    public abstract fun tuples(): ObjectTupleCursor<TokenStream>
}

/**
 * Column yielding dense vector payloads (`FloatArray`, `ByteArray`, etc.), matching Apache
 * Lucene's `org.apache.lucene.document.column.VectorColumn`.
 */
public abstract class VectorColumn<T> protected constructor(
    name: String,
    fieldType: IndexableFieldType,
    density: Density,
) : Column(name, fieldType, density) {
    /** Returns a fresh tuple cursor yielding per-document vector values. */
    public abstract fun tuples(): ObjectTupleCursor<T>
}

/**
 * Row-oriented adapter stepping through a [Column]'s tuple cursor, exposing stored, binary,
 * numeric, or token-stream values at the current document, matching Apache Lucene's
 * `org.apache.lucene.document.column.ColumnFieldAdapter`.
 */
public abstract class ColumnFieldAdapter protected constructor(
    /** Field name of the adapted column. */
    public val name: String,
    /** Field type descriptor of the adapted column. */
    public val fieldType: IndexableFieldType,
) {
    /** Advances the underlying cursor and returns the next batch-local doc ID or [DocIdSetIterator.NO_MORE_DOCS]. */
    public abstract fun nextDoc(): Int

    /** Returns the [StoredValue] at the current document, or `null` if not stored. */
    public open fun storedValue(): StoredValue? = null

    /** Returns the [TokenStream] at the current document, or `null` if absent. */
    public open fun tokenStreamValue(): TokenStream? = null

    /** Returns the raw binary payload at the current document, or `null` if absent. */
    public open fun binaryValue(): ByteArray? = null

    /** Returns the numeric value at the current document, or `null` if absent. */
    public open fun numericValue(): Long? = null

    public companion object {
        /** Creates an appropriate [ColumnFieldAdapter] dispatching on the concrete [column] type. */
        public fun create(column: Column): ColumnFieldAdapter = when (column) {
            is LongColumn -> LongColumnAdapter(column)
            is BinaryColumn -> BinaryCursorAdapter(
                column.name(),
                column.fieldType(),
                if (column.fieldType().stored()) column.storedType() else null,
                column.tuples(),
            )
            is DictionaryColumn -> {
                val dict = column.dictionary()
                val ordCursor = column.tuples()
                val mapped = object : ObjectTupleCursor<ByteArray>() {
                    override fun nextDoc(): Int = ordCursor.nextDoc()
                    override fun value(): ByteArray = dict[ordCursor.ordValue()]
                }
                BinaryCursorAdapter(
                    column.name(),
                    column.fieldType(),
                    if (column.fieldType().stored()) column.storedType() else null,
                    mapped,
                )
            }
            is TokenStreamColumn -> TokenStreamAdapter(column.name(), column.fieldType(), column.tuples())
            else -> throw IllegalArgumentException("Unknown column type: ${column::class.simpleName}")
        }
    }
}

private class LongColumnAdapter(column: LongColumn) : ColumnFieldAdapter(column.name(), column.fieldType()) {
    private val cursor = column.tuples()
    private val kind = column.numericKind()
    private val isStored = column.fieldType().stored()

    override fun nextDoc(): Int = cursor.nextDoc()

    override fun numericValue(): Long = cursor.longValue()

    override fun storedValue(): StoredValue? {
        if (!isStored) return null
        val v = cursor.longValue()
        return when (kind) {
            LongColumn.NumericKind.INT -> StoredValue.IntVal(v.toInt())
            LongColumn.NumericKind.LONG -> StoredValue.LongVal(v)
            LongColumn.NumericKind.FLOAT -> StoredValue.FloatVal(NumericUtils.sortableIntToFloat(v.toInt()))
            LongColumn.NumericKind.DOUBLE -> StoredValue.DoubleVal(NumericUtils.sortableLongToDouble(v))
        }
    }
}

private class BinaryCursorAdapter(
    name: String,
    fieldType: IndexableFieldType,
    private val storedType: StoredValue.Type?,
    private val cursor: ObjectTupleCursor<ByteArray>,
) : ColumnFieldAdapter(name, fieldType) {
    override fun nextDoc(): Int = cursor.nextDoc()

    override fun binaryValue(): ByteArray = cursor.value()

    override fun storedValue(): StoredValue? = when (storedType) {
        StoredValue.Type.BINARY -> StoredValue.Binary(cursor.value())
        StoredValue.Type.STRING -> StoredValue.Text(cursor.value().decodeToString())
        null -> null
        else -> throw IllegalStateException("Unsupported storedType $storedType for binary column \"$name\"")
    }
}

private class TokenStreamAdapter(
    name: String,
    fieldType: IndexableFieldType,
    private val cursor: ObjectTupleCursor<TokenStream>,
) : ColumnFieldAdapter(name, fieldType) {
    override fun nextDoc(): Int = cursor.nextDoc()

    override fun tokenStreamValue(): TokenStream = cursor.value()
}

/**
 * Pure validation and bounds-checking helpers for the columnar indexing API, matching Apache
 * Lucene's `org.apache.lucene.document.column.ColumnValidation`.
 */
public object ColumnValidation {
    internal const val FEATURE_INVERSION: Int = 1 shl 0
    internal const val FEATURE_STORED: Int = 1 shl 1
    internal const val FEATURE_DOCVALUES: Int = 1 shl 2
    internal const val FEATURE_POINTS: Int = 1 shl 3
    internal const val FEATURE_VECTOR: Int = 1 shl 4

    /** Returns a bitmask of indexing features enabled on [fieldType]. */
    public fun featureMask(fieldType: IndexableFieldType): Int {
        var mask = 0
        if (fieldType.indexOptions() != IndexOptions.NONE) mask = mask or FEATURE_INVERSION
        if (fieldType.stored()) mask = mask or FEATURE_STORED
        if (fieldType.docValuesType() != DocValuesType.NONE) mask = mask or FEATURE_DOCVALUES
        if (fieldType.pointDimensionCount() != 0) mask = mask or FEATURE_POINTS
        if (fieldType.vectorDimension() != 0) mask = mask or FEATURE_VECTOR
        return mask
    }

    /** Formats a human-readable list of feature names represented by [mask]. */
    public fun featureNames(mask: Int): String {
        val sb = StringBuilder()
        fun appendFeature(flag: Int, label: String) {
            if ((mask and flag) != 0) {
                if (sb.isNotEmpty()) sb.append(", ")
                sb.append(label)
            }
        }
        appendFeature(FEATURE_INVERSION, "inversion")
        appendFeature(FEATURE_STORED, "stored")
        appendFeature(FEATURE_DOCVALUES, "doc values")
        appendFeature(FEATURE_POINTS, "points")
        appendFeature(FEATURE_VECTOR, "vectors")
        return "[$sb]"
    }

    /** Ensures [fieldType] enables at least one indexing feature for [fieldName]. */
    public fun validateColumnHasIndexingFeature(
        fieldName: String,
        fieldType: IndexableFieldType,
    ) {
        require(
            fieldType.docValuesType() != DocValuesType.NONE ||
                fieldType.pointDimensionCount() != 0 ||
                fieldType.stored() ||
                fieldType.indexOptions() != IndexOptions.NONE ||
                fieldType.vectorDimension() != 0,
        ) {
            "Column \"$fieldName\" must have a non-NONE docValuesType, point dimensions, be stored, " +
                "have index options, or have vector dimensions"
        }
    }

    /** Validates a [LongColumn] against [fieldType]. */
    public fun validateLongColumn(column: LongColumn, fieldType: IndexableFieldType) {
        val pointDims = fieldType.pointDimensionCount()
        if (pointDims != 0) {
            require(pointDims == 1) {
                "LongColumn \"${column.name()}\" only supports 1-dimensional point fields, got pointDimensionCount=$pointDims"
            }
            val expectedPointBytes = if (
                column.numericKind() == LongColumn.NumericKind.INT ||
                column.numericKind() == LongColumn.NumericKind.FLOAT
            ) {
                Int.SIZE_BYTES
            } else {
                Long.SIZE_BYTES
            }
            require(fieldType.pointNumBytes() == expectedPointBytes) {
                "LongColumn \"${column.name()}\" numericKind=${column.numericKind()} requires " +
                    "pointNumBytes=$expectedPointBytes, got ${fieldType.pointNumBytes()}"
            }
        }
        if (fieldType.stored()) {
            val st = column.storedType()
            require(
                st == StoredValue.Type.INTEGER ||
                    st == StoredValue.Type.LONG ||
                    st == StoredValue.Type.FLOAT ||
                    st == StoredValue.Type.DOUBLE,
            ) {
                "LongColumn \"${column.name()}\" storedType=$st is not supported; use a BinaryColumn for non-numeric stored data"
            }
        }
    }

    /** Validates a [BinaryColumn] against [fieldType]. */
    public fun validateBinaryColumn(column: BinaryColumn, fieldType: IndexableFieldType) {
        val dvType = fieldType.docValuesType()
        require(dvType != DocValuesType.NUMERIC && dvType != DocValuesType.SORTED_NUMERIC) {
            "BinaryColumn \"${column.name()}\" cannot feed docValuesType=$dvType; use a LongColumn"
        }
        if (fieldType.stored()) {
            val st = column.storedType()
            require(st == StoredValue.Type.BINARY || st == StoredValue.Type.STRING) {
                "BinaryColumn \"${column.name()}\" storedType=$st is not supported"
            }
        }
    }

    /** Validates a [DictionaryColumn] against [fieldType]. */
    public fun validateDictionaryColumn(column: DictionaryColumn, fieldType: IndexableFieldType) {
        val dv = fieldType.docValuesType()
        require(dv != DocValuesType.NUMERIC && dv != DocValuesType.SORTED_NUMERIC) {
            "DictionaryColumn \"${column.name()}\" cannot feed docValuesType=$dv; use a LongColumn"
        }
        require(dv != DocValuesType.BINARY) {
            "DictionaryColumn \"${column.name()}\" cannot feed docValuesType=BINARY; use a BinaryColumn"
        }
        require(fieldType.pointDimensionCount() == 0) {
            "DictionaryColumn \"${column.name()}\" does not support points (pointDimensionCount must be 0)"
        }
        if (fieldType.stored()) {
            val st = column.storedType()
            require(st == StoredValue.Type.BINARY || st == StoredValue.Type.STRING) {
                "DictionaryColumn \"${column.name()}\" storedType=$st is not supported"
            }
        }
    }

    /** Validates a [TokenStreamColumn] against [fieldType]. */
    public fun validateTokenStreamColumn(column: TokenStreamColumn, fieldType: IndexableFieldType) {
        require(fieldType.indexOptions() != IndexOptions.NONE && fieldType.tokenized()) {
            "TokenStreamColumn \"${column.name()}\" requires indexOptions != NONE and tokenized == true; " +
                "got indexOptions=${fieldType.indexOptions()}, tokenized=${fieldType.tokenized()}"
        }
        require(
            !fieldType.stored() &&
                fieldType.docValuesType() == DocValuesType.NONE &&
                fieldType.pointDimensionCount() == 0 &&
                fieldType.vectorDimension() == 0,
        ) {
            "TokenStreamColumn \"${column.name()}\" must be inverted-only: stored=false, " +
                "docValuesType=NONE, pointDimensionCount=0, vectorDimension=0"
        }
    }

    /** Validates a [VectorColumn] against [fieldType]. */
    public fun validateVectorColumn(column: VectorColumn<*>, fieldType: IndexableFieldType) {
        require(fieldType.vectorDimension() > 0) {
            "VectorColumn \"${column.name()}\" requires fieldType.vectorDimension() > 0; got ${fieldType.vectorDimension()}"
        }
        require(
            fieldType.docValuesType() == DocValuesType.NONE &&
                fieldType.pointDimensionCount() == 0 &&
                !fieldType.stored() &&
                fieldType.indexOptions() == IndexOptions.NONE,
        ) {
            "VectorColumn \"${column.name()}\" must be vector-only: docValuesType=NONE, " +
                "pointDimensionCount=0, stored=false, indexOptions=NONE"
        }
    }

    /** Validates [batchDocID] lies inside `[0, numDocs)`. */
    public fun checkDocID(column: Column, batchDocID: Int, numDocs: Int) {
        require(batchDocID in 0 until numDocs) {
            "Column \"${column.name()}\" returned batch doc-id $batchDocID which is out of range [0, $numDocs)"
        }
    }

    /** Validates a dense cursor yielded exactly [numDocs] values. */
    public fun checkDenseCount(column: Column, consumed: Int, numDocs: Int) {
        require(consumed == numDocs) {
            "Dense column \"${column.name()}\" provided $consumed values but batch has $numDocs documents"
        }
    }

    /** Validates vector doc IDs advance strictly monotonically. */
    public fun checkVectorDocIDStrictlyIncreasing(
        column: VectorColumn<*>,
        batchDocID: Int,
        prevBatchDocID: Int,
    ) {
        require(batchDocID > prevBatchDocID) {
            "VectorColumn \"${column.name()}\" must yield strictly increasing batch doc-ids; " +
                "got $batchDocID after $prevBatchDocID"
        }
    }

    /** Validates vector length matches the field's declared [expected] dimension. */
    public fun checkVectorDimension(
        column: VectorColumn<*>,
        actual: Int,
        expected: Int,
        batchDocID: Int,
    ) {
        require(actual == expected) {
            "VectorColumn \"${column.name()}\" expected dimension $expected but got vector of length $actual at batch doc $batchDocID"
        }
    }

    /** Validates a vector cursor's dimension matches the field's declared [expected] dimension. */
    public fun checkVectorCursorDimension(column: VectorColumn<*>, actual: Int, expected: Int) {
        require(actual == expected) {
            "VectorColumn \"${column.name()}\" expected dimension $expected but values cursor has dimension $actual"
        }
    }

    /** Validates a float vector slice has finite elements and is non-zero when [similarityFunction] is `COSINE`. */
    public fun checkFloatVectorValue(
        column: VectorColumn<*>,
        vector: FloatArray,
        similarityFunction: VectorSimilarityKind,
        batchDocID: Int,
    ) {
        checkFloatVectorValue(column, vector, 0, vector.size, similarityFunction, batchDocID)
    }

    /** Validates `data[offset until offset + dimension)` is finite and non-zero for `COSINE`. */
    public fun checkFloatVectorValue(
        column: VectorColumn<*>,
        data: FloatArray,
        offset: Int,
        dimension: Int,
        similarityFunction: VectorSimilarityKind,
        batchDocID: Int,
    ) {
        var isZero = true
        for (i in 0 until dimension) {
            val value = data[offset + i]
            require(value.isFinite()) {
                "VectorColumn \"${column.name()}\" has non-finite value at vector[$i]=$value at batch doc $batchDocID"
            }
            if (value != 0f) isZero = false
        }
        require(!(isZero && similarityFunction == VectorSimilarityKind.COSINE)) {
            zeroCosineMessage(column, batchDocID)
        }
    }

    /** Validates a byte vector is non-zero when [similarityFunction] is `COSINE`. */
    public fun checkByteVectorValue(
        column: VectorColumn<*>,
        vector: ByteArray,
        similarityFunction: VectorSimilarityKind,
        batchDocID: Int,
    ) {
        checkByteVectorValue(column, vector, 0, vector.size, similarityFunction, batchDocID)
    }

    /** Validates `data[offset until offset + dimension)` is non-zero for `COSINE`. */
    public fun checkByteVectorValue(
        column: VectorColumn<*>,
        data: ByteArray,
        offset: Int,
        dimension: Int,
        similarityFunction: VectorSimilarityKind,
        batchDocID: Int,
    ) {
        if (similarityFunction != VectorSimilarityKind.COSINE) return
        for (i in 0 until dimension) {
            if (data[offset + i].toInt() != 0) return
        }
        throw IllegalArgumentException(zeroCosineMessage(column, batchDocID))
    }

    /** Validates an IEEE binary16 vector has finite values and is non-zero for `COSINE`. */
    public fun checkFloat16VectorValue(
        column: VectorColumn<*>,
        vector: ShortArray,
        similarityFunction: VectorSimilarityKind,
        batchDocID: Int,
    ) {
        checkFloat16VectorValue(column, vector, 0, vector.size, similarityFunction, batchDocID)
    }

    /** Validates `data[offset until offset + dimension)` binary16 vector has finite values and is non-zero for `COSINE`. */
    public fun checkFloat16VectorValue(
        column: VectorColumn<*>,
        data: ShortArray,
        offset: Int,
        dimension: Int,
        similarityFunction: VectorSimilarityKind,
        batchDocID: Int,
    ) {
        var isZero = true
        for (i in 0 until dimension) {
            val raw = data[offset + i]
            val bits = raw.toInt()
            require((bits and 0x7C00) != 0x7C00) {
                "VectorColumn \"${column.name()}\" has non-finite float16 value at vector[$i]=${Float16.float16ToFloat(raw)} at batch doc $batchDocID"
            }
            if ((bits and 0x7FFF) != 0) isZero = false
        }
        require(!(isZero && similarityFunction == VectorSimilarityKind.COSINE)) {
            zeroCosineMessage(column, batchDocID)
        }
    }

    private fun zeroCosineMessage(column: Column, batchDocID: Int): String =
        "VectorColumn \"${column.name()}\" has a zero vector at batch doc $batchDocID, which is not allowed with cosine similarity function"
}
