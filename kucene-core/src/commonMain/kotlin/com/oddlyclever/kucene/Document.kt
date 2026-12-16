package com.oddlyclever.kucene

/**
 * A single field attached to a [Document].
 *
 * Kucene models fields as an immutable sealed hierarchy rather than Lucene Java's mutable
 * `Field` + `IndexableField` class, so setter/stream plumbing (`set*Value`, `readerValue`,
 * `tokenStream`, `tokenStreamValue`, `fieldType`, `invertableType`, `storedValue`) is
 * intentionally omitted.
 *
 * - [TextField]: tokenised by an [Analyzer], indexed with positions for BM25 and phrase search, and optionally stored.
 * - [StringField]: indexed as a single un-tokenised exact term (for IDs, levels, or tags), and optionally stored.
 * - [StoredField]: stored for retrieval on search hits without being indexed.
 */
public sealed interface Field {
    /** Whether a field's raw value is stored in the index, matching `org.apache.lucene.document.Field.Store`. */
    public enum class Store {
        /** Store the field value in the index for retrieval. */
        YES,

        /** Do not store the field value in the index. */
        NO,
        ;

        /** Converts this enum constant to the boolean [stored] flag used by Kucene field constructors. */
        public fun toBoolean(): Boolean = this == YES
    }

    /** The field name. */
    public val name: String

    /** The field value as text. */
    public val value: String

    /** Whether the raw value is stored for retrieval in search results. */
    public val stored: Boolean
}

/** A text field that is analysed into terms and indexed with token positions. */
public data class TextField(
    override val name: String,
    override val value: String,
    override val stored: Boolean = false,
) : Field

/** An exact-match string field indexed as a single un-tokenised term. */
public data class StringField(
    override val name: String,
    override val value: String,
    override val stored: Boolean = true,
) : Field

/** A value stored with the document for retrieval without indexing. */
public data class StoredField(
    override val name: String,
    override val value: String,
) : Field {
    override val stored: Boolean = true
}

/**
 * A 32-bit integer point field indexed for fast exact and range queries via [LongRangeQuery].
 */
public data class IntPointField(
    override val name: String,
    public val pointValue: Int,
) : Field {
    override val value: String get() = pointValue.toString()
    override val stored: Boolean = false
}

/**
 * A 64-bit integer point field indexed for fast exact and range queries via [LongRangeQuery].
 */
public data class LongPointField(
    override val name: String,
    public val pointValue: Long,
) : Field {
    override val value: String get() = pointValue.toString()
    override val stored: Boolean = false
}

/**
 * A 64-bit floating-point point field indexed for fast exact and range queries via [DoubleRangeQuery].
 */
public data class DoublePointField(
    override val name: String,
    public val pointValue: Double,
) : Field {
    override val value: String get() = pointValue.toString()
    override val stored: Boolean = false
}

/**
 * A 64-bit integer doc-values field stored per document for sorting via [SortField.Numeric].
 */
/**
 * A point of any dimension count, given as its packed bytes ([bytesPerDim] sortable bytes per dimension), like
 * a Lucene point field of a custom type. Indexed for [PointPredicateQuery] and other point visitors; it is
 * not stored. Kept by [InMemoryIndex]; the native format does not write it.
 */
public open class PackedPointField(
    override val name: String,
    packedValue: ByteArray,
    public val bytesPerDim: Int,
) : Field {
    init {
        require(bytesPerDim > 0 && packedValue.isNotEmpty() && packedValue.size % bytesPerDim == 0) { "packedValue must hold whole dimensions of bytesPerDim bytes" }
    }

    /** Backing packed byte buffer; subclasses may update in place via [updatePackedValue]. */
    protected var packedBytes: ByteArray = packedValue.copyOf()

    /** A copy of the packed bytes. */
    public val packedValue: ByteArray
        get() = packedBytes.copyOf()

    /** Replaces the packed byte buffer after validating dimension alignment. */
    protected fun updatePackedValue(bytes: ByteArray) {
        require(bytes.isNotEmpty() && bytes.size % bytesPerDim == 0) {
            "packedValue must hold whole dimensions of bytesPerDim bytes"
        }
        packedBytes = bytes.copyOf()
    }

    override val value: String get() = packedBytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    override val stored: Boolean = false

    override fun equals(other: Any?): Boolean = other is PackedPointField && name == other.name && bytesPerDim == other.bytesPerDim && packedBytes.contentEquals(other.packedBytes)

    override fun hashCode(): Int = (name.hashCode() * 31 + bytesPerDim) * 31 + packedBytes.contentHashCode()
}

/**
 * One value of a multi-valued 64-bit doc-values field, like Lucene's `SortedNumericDocValuesField`: a document
 * may carry several, read back in ascending order. Kept by [InMemoryIndex]; the native format does not write it.
 */
public data class SortedNumericDocValuesField(
    override val name: String,
    public val numericValue: Long,
) : Field {
    override val value: String get() = numericValue.toString()
    override val stored: Boolean = false

    public companion object {
        /** Creates an indexed [SortedNumericDocValuesField] matching Lucene's `indexedField`. */
        public fun indexedField(name: String, value: Long): SortedNumericDocValuesField =
            SortedNumericDocValuesField(name, value)

        /** Creates a slow doc-values exact-value query, matching Lucene's `newSlowExactQuery`. */
        public fun newSlowExactQuery(field: String, value: Long): Query =
            newSlowRangeQuery(field, value, value)

        /** Creates a slow doc-values inclusive range query `[lowerValue, upperValue]`, matching Lucene's `newSlowRangeQuery`. */
        public fun newSlowRangeQuery(field: String, lowerValue: Long, upperValue: Long): Query =
            DocValuesRangeQuery(field, lowerValue, upperValue)

        /** Creates a slow doc-values set query matching any of [numbers], matching Lucene's `newSlowSetQuery`. */
        public fun newSlowSetQuery(field: String, vararg numbers: Long): Query =
            SortedNumericDocValuesSetQuery(field, *numbers)

        /** Creates a slow doc-values set query matching any of [numbers], matching Lucene's `newSlowSetQuery`. */
        public fun newSlowSetQuery(field: String, numbers: Collection<Long>): Query =
            SortedNumericDocValuesSetQuery(field, numbers)
    }
}

public data class NumericDocValuesField(
    override val name: String,
    public val numericValue: Long,
) : Field {
    override val value: String get() = numericValue.toString()
    override val stored: Boolean = false

    public companion object {
        /** Creates an indexed [NumericDocValuesField] matching Lucene's `indexedField`. */
        public fun indexedField(name: String, value: Long): NumericDocValuesField =
            NumericDocValuesField(name, value)

        /** Creates a slow doc-values exact-value query, matching Lucene's `newSlowExactQuery`. */
        public fun newSlowExactQuery(field: String, value: Long): Query =
            newSlowRangeQuery(field, value, value)

        /** Creates a slow doc-values inclusive range query `[lowerValue, upperValue]`, matching Lucene's `newSlowRangeQuery`. */
        public fun newSlowRangeQuery(field: String, lowerValue: Long, upperValue: Long): Query =
            DocValuesRangeQuery(field, lowerValue, upperValue)

        /** Creates a slow doc-values set query matching any of [numbers], matching Lucene's `newSlowSetQuery`. */
        public fun newSlowSetQuery(field: String, vararg numbers: Long): Query =
            SortedNumericDocValuesSetQuery(field, *numbers)

        /** Creates a slow doc-values set query matching any of [numbers], matching Lucene's `newSlowSetQuery`. */
        public fun newSlowSetQuery(field: String, numbers: Collection<Long>): Query =
            SortedNumericDocValuesSetQuery(field, numbers)
    }
}

/**
 * A 64-bit IEEE-754 floating-point doc-values field stored per document for sorting via [SortField.DoubleField].
 */
public data class DoubleDocValuesField(
    override val name: String,
    public val doubleValue: Double,
) : Field {
    override val value: String get() = doubleValue.toString()
    override val stored: Boolean = false
}

/**
 * A 32-bit IEEE-754 floating-point doc-values field storing raw float bits in a numeric doc-values
 * column, readable via [DoubleValuesSource.fromFloatField], matching Apache Lucene's `FloatDocValuesField`.
 */
public data class FloatDocValuesField(
    override val name: String,
    public val floatValue: Float,
) : Field {
    override val value: String get() = floatValue.toString()
    override val stored: Boolean = false
}

/**
 * A single-value string doc-values field stored per document for sorting via [SortField.StringField].
 */
public data class SortedDocValuesField(
    override val name: String,
    public val stringValue: String,
) : Field {
    override val value: String get() = stringValue
    override val stored: Boolean = false

    public companion object {
        /** Creates an indexed [SortedDocValuesField] matching Lucene's `indexedField`. */
        public fun indexedField(name: String, value: String): SortedDocValuesField =
            SortedDocValuesField(name, value)

        /** Creates a slow doc-values exact-term query, matching Lucene's `newSlowExactQuery`. */
        public fun newSlowExactQuery(field: String, value: String): Query =
            newSlowRangeQuery(field, value, value, lowerInclusive = true, upperInclusive = true)

        /** Creates a slow doc-values term range query, matching Lucene's `newSlowRangeQuery`. */
        public fun newSlowRangeQuery(
            field: String,
            lowerValue: String?,
            upperValue: String?,
            lowerInclusive: Boolean = true,
            upperInclusive: Boolean = true,
        ): Query = SortedDocValuesRangeQuery(field, lowerValue, upperValue, lowerInclusive, upperInclusive)

        /** Creates a slow doc-values term-set query matching any of [values], matching Lucene's `newSlowSetQuery`. */
        public fun newSlowSetQuery(field: String, vararg values: String): Query =
            SortedDocValuesSetQuery(field, *values)

        /** Creates a slow doc-values term-set query matching any of [values], matching Lucene's `newSlowSetQuery`. */
        public fun newSlowSetQuery(field: String, values: Collection<String>): Query =
            SortedDocValuesSetQuery(field, values)
    }
}

/**
 * One value of a multi-valued deduplicated string doc-values field ordered by unsigned UTF-8 byte
 * order, matching Apache Lucene's `SortedSetDocValuesField`.
 */
public data class SortedSetDocValuesField(
    override val name: String,
    public val stringValue: String,
) : Field {
    override val value: String get() = stringValue
    override val stored: Boolean = false

    public companion object {
        /** Creates an indexed [SortedSetDocValuesField] matching Lucene's `indexedField`. */
        public fun indexedField(name: String, value: String): SortedSetDocValuesField =
            SortedSetDocValuesField(name, value)

        /** Creates a slow doc-values exact-term query, matching Lucene's `newSlowExactQuery`. */
        public fun newSlowExactQuery(field: String, value: String): Query =
            newSlowRangeQuery(field, value, value, lowerInclusive = true, upperInclusive = true)

        /** Creates a slow doc-values term range query, matching Lucene's `newSlowRangeQuery`. */
        public fun newSlowRangeQuery(
            field: String,
            lowerValue: String?,
            upperValue: String?,
            lowerInclusive: Boolean = true,
            upperInclusive: Boolean = true,
        ): Query = SortedDocValuesRangeQuery(field, lowerValue, upperValue, lowerInclusive, upperInclusive)

        /** Creates a slow doc-values term-set query matching any of [values], matching Lucene's `newSlowSetQuery`. */
        public fun newSlowSetQuery(field: String, vararg values: String): Query =
            SortedDocValuesSetQuery(field, *values)

        /** Creates a slow doc-values term-set query matching any of [values], matching Lucene's `newSlowSetQuery`. */
        public fun newSlowSetQuery(field: String, values: Collection<String>): Query =
            SortedDocValuesSetQuery(field, values)
    }
}

/**
 * A single-value byte-array doc-values field stored per document, matching Lucene's
 * `BinaryDocValuesField`. Kept by [InMemoryIndex] and readable through [LeafReader.binaryDocValues].
 */
public open class BinaryDocValuesField(
    override val name: String,
    binaryValue: ByteArray,
) : Field {
    /** Mutable backing byte array; subclasses may update in place via [updateBinaryValue]. */
    protected var rawBinaryValue: ByteArray = binaryValue.copyOf()

    /** A copy of the stored byte array value. */
    public val binaryValue: ByteArray
        get() = rawBinaryValue.copyOf()

    /** Replaces the stored byte array with a copy of [bytes]. */
    protected fun updateBinaryValue(bytes: ByteArray) {
        rawBinaryValue = bytes.copyOf()
    }

    override val value: String
        get() = rawBinaryValue.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    override val stored: Boolean = false

    override fun equals(other: Any?): Boolean =
        other is BinaryDocValuesField && name == other.name && rawBinaryValue.contentEquals(other.rawBinaryValue)

    override fun hashCode(): Int = name.hashCode() * 31 + rawBinaryValue.contentHashCode()
}

/**
 * A unit of indexing and search: an immutable ordered collection of named [fields], matching the
 * read/iteration surface of Apache Lucene's `org.apache.lucene.document.Document`.
 *
 * Because [Document] is an immutable Kotlin data class, Lucene's in-place mutators (`add`,
 * `clear`, `removeField`, `removeFields`) are intentionally omitted; construct updated documents
 * with `copy(fields = ...)` instead.
 */
public data class Document(
    public val fields: List<Field> = emptyList(),
) : Iterable<Field> {
    override fun iterator(): Iterator<Field> = fields.iterator()

    /** Returns the first [Field] matching [name], or `null` if absent, matching Lucene's `getField`. */
    public fun getField(name: String): Field? = fields.firstOrNull { it.name == name }

    /** Returns all [Field]s matching [name] in order, matching Lucene's `getFields`. */
    public fun getFields(name: String): List<Field> = fields.filter { it.name == name }

    /** Returns the first stored or raw value for [name], or null if absent. */
    public fun get(name: String): String? = fields.firstOrNull { it.name == name }?.value

    /** Returns all values for [name] in order, or an empty list if absent. */
    public fun getValues(name: String): List<String> = fields.filter { it.name == name }.map { it.value }

    /** Returns the first binary payload for [name], or `null` if absent, matching Lucene's `getBinaryValue`. */
    public fun getBinaryValue(name: String): ByteArray? =
        fields.firstNotNullOfOrNull { extractBinaryValue(it, name) }

    /** Returns all binary payloads for [name] in order, matching Lucene's `getBinaryValues`. */
    public fun getBinaryValues(name: String): List<ByteArray> =
        fields.mapNotNull { extractBinaryValue(it, name) }

    private fun extractBinaryValue(field: Field, name: String): ByteArray? =
        if (field.name != name) {
            null
        } else {
            when (field) {
                is BinaryDocValuesField -> field.binaryValue
                is PackedPointField -> field.packedValue
                else -> null
            }
        }

    public companion object {
        /** Builds a [Document] from the given [fields]. */
        public fun of(vararg fields: Field): Document = Document(fields.toList())
    }
}
