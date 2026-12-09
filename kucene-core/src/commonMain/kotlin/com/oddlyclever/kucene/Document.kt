package com.oddlyclever.kucene

/**
 * A single field attached to a [Document].
 *
 * - [TextField]: tokenised by an [Analyzer], indexed with positions for BM25 and phrase search, and optionally stored.
 * - [StringField]: indexed as a single un-tokenised exact term (for IDs, levels, or tags), and optionally stored.
 * - [StoredField]: stored for retrieval on search hits without being indexed.
 */
public sealed interface Field {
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
}

public data class NumericDocValuesField(
    override val name: String,
    public val numericValue: Long,
) : Field {
    override val value: String get() = numericValue.toString()
    override val stored: Boolean = false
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
}

/**
 * A single-value byte-array doc-values field stored per document, matching Lucene's
 * `BinaryDocValuesField`. Kept by [InMemoryIndex] and readable through [LeafReader.binaryDocValues].
 */
public open class BinaryDocValuesField(
    override val name: String,
    binaryValue: ByteArray,
) : Field {
    /** A copy of the stored byte array value. */
    public val binaryValue: ByteArray = binaryValue.copyOf()

    override val value: String
        get() = binaryValue.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    override val stored: Boolean = false

    override fun equals(other: Any?): Boolean =
        other is BinaryDocValuesField && name == other.name && binaryValue.contentEquals(other.binaryValue)

    override fun hashCode(): Int = name.hashCode() * 31 + binaryValue.contentHashCode()
}

/**
 * A unit of indexing and search: an ordered collection of named [fields].
 */
public data class Document(
    public val fields: List<Field> = emptyList(),
) {
    /** Returns the first stored or raw value for [name], or null if absent. */
    public fun get(name: String): String? = fields.firstOrNull { it.name == name }?.value

    /** Returns all values for [name] in order, or an empty list if absent. */
    public fun getValues(name: String): List<String> = fields.filter { it.name == name }.map { it.value }

    public companion object {
        /** Builds a [Document] from the given [fields]. */
        public fun of(vararg fields: Field): Document = Document(fields.toList())
    }
}
