package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue

/**
 * Matches documents whose [field] numeric or sorted-numeric doc values contain at least one value in
 * [numbers], with constant score `1.0`, matching Apache Lucene's `SortedNumericDocValuesSetQuery`
 * (created by `NumericDocValuesField.newSlowSetQuery` and `SortedNumericDocValuesField.newSlowSetQuery`).
 */
public class SortedNumericDocValuesSetQuery(
    public val field: String,
    numbers: Collection<Long>,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.sortedNumericDocValuesSetLeafDocs(this))


    /** Creates a query matching any document with a value in [numbers]. */
    public constructor(field: String, vararg numbers: Long) : this(field, numbers.toList())

    /** Sorted distinct target numbers. */
    public val numbers: LongArray = numbers.toSet().toLongArray().also { it.sort() }

    internal val numberSet: Set<Long> = this.numbers.toHashSet()

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is SortedNumericDocValuesSetQuery &&
                field == other.field &&
                numbers.contentEquals(other.numbers)
            )

    override fun hashCode(): Int = 31 * field.hashCode() + numbers.contentHashCode()

    override fun toString(): String =
        "SortedNumericDocValuesSetQuery(field='$field', numbers=${numbers.contentToString()})"
}

/**
 * Matches documents whose [field] sorted or sorted-set doc values contain at least one term in [values],
 * with constant score `1.0`, matching Apache Lucene's `SortedDocValuesSetQuery` (created by
 * `SortedDocValuesField.newSlowSetQuery` and `SortedSetDocValuesField.newSlowSetQuery`).
 */
public class SortedDocValuesSetQuery(
    public val field: String,
    values: Collection<String>,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.sortedDocValuesSetLeafDocs(this))


    /** Creates a query matching any document with a value in [values]. */
    public constructor(field: String, vararg values: String) : this(field, values.toList())

    /** Distinct target terms ordered by unsigned UTF-8 byte order. */
    public val values: List<String> = values.distinct().sortedWith(::compareStringsUtf8)

    internal val valueSet: Set<String> = this.values.toHashSet()

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is SortedDocValuesSetQuery &&
                field == other.field &&
                values == other.values
            )

    override fun hashCode(): Int = 31 * field.hashCode() + values.hashCode()

    override fun toString(): String = "SortedDocValuesSetQuery(field='$field', values=$values)"
}

/**
 * Matches documents whose [field] `BinaryDocValues` packed range relates to [packedRange] according to
 * [relation], with constant score `1.0`, matching Apache Lucene's `BinaryRangeFieldRangeQuery`
 * (`LongRangeDocValuesField.newSlowIntersectsQuery`, `IntRangeDocValuesField.newSlowIntersectsQuery`,
 * `DoubleRangeDocValuesField.newSlowIntersectsQuery`, and `FloatRangeDocValuesField.newSlowIntersectsQuery`).
 */
public class BinaryRangeFieldRangeQuery(
    public val field: String,
    packedRange: ByteArray,
    public val bytesPerDim: Int,
    public val relation: RangeRelation = RangeRelation.Intersects,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.binaryRangeFieldRangeLeafDocs(this))


    /** Defensive copy of the packed query range (`2 * dimensions * bytesPerDim` bytes). */
    public val packedRange: ByteArray = packedRange.copyOf()

    private val matcher: RangeFieldQuery = RangeFieldQuery(field, this.packedRange, bytesPerDim, relation)

    init {
        require(this.packedRange.isNotEmpty()) { "packedRange must not be empty" }
    }

    /** Returns `true` when one binary doc-values range [value] matches this query's range and [relation]. */
    internal fun matches(value: ByteArray): Boolean =
        value.size == packedRange.size && matcher.matches(value)

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is BinaryRangeFieldRangeQuery &&
                field == other.field &&
                bytesPerDim == other.bytesPerDim &&
                relation == other.relation &&
                packedRange.contentEquals(other.packedRange)
            )

    override fun hashCode(): Int {
        var h = field.hashCode()
        h = 31 * h + packedRange.contentHashCode()
        h = 31 * h + bytesPerDim
        h = 31 * h + relation.hashCode()
        return h
    }

    override fun toString(): String =
        "BinaryRangeFieldRangeQuery(field='$field', bytesPerDim=$bytesPerDim, relation=$relation)"
}

/**
 * Defers loading stored fields for [docId] until one of its [LazyField] values is accessed, backing all
 * requested fields with a single [StoredFields.document] read when possible, matching Apache Lucene's
 * `org.apache.lucene.misc.document.LazyDocument`.
 */
public class LazyDocument(
    private val storedFields: StoredFields,
    public val docId: Int,
) {
    /** Creates a lazy document backed by [reader.storedFields()][IndexReader.storedFields] for [docId]. */
    public constructor(reader: IndexReader, docId: Int) : this(reader.storedFields(), docId)

    private var cachedDoc: StoredDocument? = null
    private val fields: LinkedHashMap<String, MutableList<LazyField>> = LinkedHashMap()
    private val fieldNames: LinkedHashSet<String> = LinkedHashSet()

    /**
     * Returns a [LazyField] for the next occurrence of [fieldInfo.name][FieldInfo.name] in this document.
     * Call once per stored value occurrence in sequence. Adding a new field invalidates any cached load so
     * subsequent access reloads all requested fields together.
     */
    public fun getField(fieldInfo: FieldInfo): LazyField = getField(fieldInfo.name)

    /**
     * Returns a [LazyField] for the next occurrence of [name] in this document.
     */
    public fun getField(name: String): LazyField {
        fieldNames.add(name)
        val values = fields.getOrPut(name) { ArrayList() }
        val lazyField = LazyField(name)
        values.add(lazyField)
        // Re-fetch if new fields are requested after an earlier lazy load.
        cachedDoc = null
        return lazyField
    }

    /**
     * Returns the materialized [StoredDocument] restricted to the fields requested via [getField],
     * loading it from [storedFields] if not already cached.
     */
    public fun getDocument(): StoredDocument {
        cachedDoc?.let { return it }
        val loaded = storedFields.document(docId)
        val filtered = StoredDocument(loaded.fields.filter { it.name in fieldNames })
        cachedDoc = filtered
        return filtered
    }

    private fun fetchRealValues(name: String) {
        val d = getDocument()
        val lazyValues = fields[name].orEmpty()
        val realValues = d.fields.filter { it.name == name }
        check(lazyValues.size <= realValues.size) {
            "More lazy values (${lazyValues.size}) than real values (${realValues.size}) for field: $name"
        }
        for (i in lazyValues.indices) {
            lazyValues[i].realValue = realValues[i]
        }
    }

    /** A stored field handle whose underlying [StoredFieldEntry] is materialized on first value access. */
    public inner class LazyField internal constructor(
        /** Field name. */
        public val name: String,
    ) {
        internal var realValue: StoredFieldEntry? = null

        /** Returns `true` if this field's value has already been materialized from the underlying reader. */
        public fun hasBeenLoaded(): Boolean = realValue != null

        private fun ensureLoaded(): StoredFieldEntry {
            if (realValue == null) {
                fetchRealValues(name)
            }
            return checkNotNull(realValue) { "Field value was not lazy loaded for field: $name" }
        }

        /** Materializes (if needed) and returns the underlying [StoredFieldEntry]. */
        public fun fieldEntry(): StoredFieldEntry = ensureLoaded()

        /** Materializes (if needed) and returns the underlying [StoredValue]. */
        public fun storedValue(): StoredValue = ensureLoaded().value

        /** Materializes (if needed) and returns the string value, or `null` if stored as binary bytes. */
        public fun stringValue(): String? = when (val v = ensureLoaded().value) {
            is StoredValue.Text -> v.value
            is StoredValue.IntVal -> v.value.toString()
            is StoredValue.LongVal -> v.value.toString()
            is StoredValue.FloatVal -> v.value.toString()
            is StoredValue.DoubleVal -> v.value.toString()
            is StoredValue.Binary -> null
        }

        /** Materializes (if needed) and returns a copy of the binary payload, or `null` if not binary. */
        public fun binaryValue(): ByteArray? = (ensureLoaded().value as? StoredValue.Binary)?.value?.copyOf()

        /** Materializes (if needed) and returns the numeric value, or `null` if stored as text or binary. */
        public fun numericValue(): Number? = when (val v = ensureLoaded().value) {
            is StoredValue.IntVal -> v.value
            is StoredValue.LongVal -> v.value
            is StoredValue.FloatVal -> v.value
            is StoredValue.DoubleVal -> v.value
            is StoredValue.Text, is StoredValue.Binary -> null
        }
    }
}
