package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.NumericUtils
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipIndex
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexableFieldType
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFieldVisitor
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind

/**
 * Declares how an inverted field produces postings when indexed, matching Apache Lucene's
 * `org.apache.lucene.document.InvertableType`.
 */
public enum class InvertableType {
    /** Single binary term without tokenization. */
    BINARY,

    /** Stream of analyzed tokens produced by a [TokenStream]. */
    TOKEN_STREAM,
}

/**
 * Mutable [IndexableFieldType] descriptor configuring storage, tokenization, postings, doc
 * values, points, and vector settings for a field, matching Apache Lucene's
 * `org.apache.lucene.document.FieldType`.
 */
public open class FieldType : IndexableFieldType {
    private var stored: Boolean = false
    private var tokenized: Boolean = true
    private var storeTermVectors: Boolean = false
    private var storeTermVectorOffsets: Boolean = false
    private var storeTermVectorPositions: Boolean = false
    private var storeTermVectorPayloads: Boolean = false
    private var omitNorms: Boolean = false
    private var indexOptions: IndexOptions = IndexOptions.NONE
    private var docValuesType: DocValuesType = DocValuesType.NONE
    private var docValuesSkipIndexType: DocValuesSkipIndex = DocValuesSkipIndex.NONE
    private var dimensionCount: Int = 0
    private var indexDimensionCount: Int = 0
    private var dimensionNumBytes: Int = 0
    private var vectorDimension: Int = 0
    private var vectorEncoding: VectorEncoding = VectorEncoding.FLOAT32
    private var vectorSimilarityFunction: VectorSimilarityKind = VectorSimilarityKind.EUCLIDEAN
    private val attributes: MutableMap<String, String> = LinkedHashMap()
    private var frozen: Boolean = false

    /** Creates a mutable [FieldType] with Lucene defaults (`tokenized = true`). */
    public constructor()

    /** Creates a mutable copy initialized from [ref]. */
    public constructor(ref: IndexableFieldType) {
        this.stored = ref.stored()
        this.tokenized = ref.tokenized()
        this.storeTermVectors = ref.storeTermVectors()
        this.storeTermVectorOffsets = ref.storeTermVectorOffsets()
        this.storeTermVectorPositions = ref.storeTermVectorPositions()
        this.storeTermVectorPayloads = ref.storeTermVectorPayloads()
        this.omitNorms = ref.omitNorms()
        this.indexOptions = ref.indexOptions()
        this.docValuesType = ref.docValuesType()
        this.docValuesSkipIndexType = ref.docValuesSkipIndexType()
        this.dimensionCount = ref.pointDimensionCount()
        this.indexDimensionCount = ref.pointIndexDimensionCount()
        this.dimensionNumBytes = ref.pointNumBytes()
        this.vectorDimension = ref.vectorDimension()
        this.vectorEncoding = ref.vectorEncoding()
        this.vectorSimilarityFunction = ref.vectorSimilarityFunction()
        this.attributes.putAll(ref.getAttributes())
    }

    private fun checkIfFrozen() {
        check(!frozen) { "this FieldType is already frozen and cannot be changed" }
    }

    /** Prevents any further mutation to this [FieldType]. */
    public fun freeze() {
        frozen = true
    }

    /** Returns `true` if [freeze] has been called. */
    public fun isFrozen(): Boolean = frozen

    override fun stored(): Boolean = stored

    /** Sets whether this field's raw value should be stored. */
    public fun setStored(value: Boolean) {
        checkIfFrozen()
        stored = value
    }

    override fun tokenized(): Boolean = tokenized

    /** Sets whether this field's text should be analyzed. */
    public fun setTokenized(value: Boolean) {
        checkIfFrozen()
        tokenized = value
    }

    override fun storeTermVectors(): Boolean = storeTermVectors

    /** Sets whether term vectors are indexed for this field. */
    public fun setStoreTermVectors(value: Boolean) {
        checkIfFrozen()
        storeTermVectors = value
    }

    override fun storeTermVectorOffsets(): Boolean = storeTermVectorOffsets

    /** Sets whether character offsets are stored in term vectors. */
    public fun setStoreTermVectorOffsets(value: Boolean) {
        checkIfFrozen()
        storeTermVectorOffsets = value
    }

    override fun storeTermVectorPositions(): Boolean = storeTermVectorPositions

    /** Sets whether token positions are stored in term vectors. */
    public fun setStoreTermVectorPositions(value: Boolean) {
        checkIfFrozen()
        storeTermVectorPositions = value
    }

    override fun storeTermVectorPayloads(): Boolean = storeTermVectorPayloads

    /** Sets whether payloads are stored in term vectors. */
    public fun setStoreTermVectorPayloads(value: Boolean) {
        checkIfFrozen()
        storeTermVectorPayloads = value
    }

    override fun omitNorms(): Boolean = omitNorms

    /** Sets whether norms are omitted for this field. */
    public fun setOmitNorms(value: Boolean) {
        checkIfFrozen()
        omitNorms = value
    }

    override fun indexOptions(): IndexOptions = indexOptions

    /** Sets the [IndexOptions] controlling postings storage. */
    public fun setIndexOptions(value: IndexOptions) {
        checkIfFrozen()
        indexOptions = value
    }

    /** Enables point indexing with [dimensionCount] dimensions of [dimensionNumBytes] bytes each. */
    public fun setDimensions(dimensionCount: Int, dimensionNumBytes: Int) {
        setDimensions(dimensionCount, dimensionCount, dimensionNumBytes)
    }

    /**
     * Enables point indexing with [dimensionCount] total dimensions, [indexDimensionCount] indexed
     * dimensions, and [dimensionNumBytes] bytes per dimension.
     */
    public fun setDimensions(dimensionCount: Int, indexDimensionCount: Int, dimensionNumBytes: Int) {
        checkIfFrozen()
        require(dimensionCount >= 0) { "dimensionCount must be >= 0; got $dimensionCount" }
        require(dimensionCount <= MAX_POINT_DIMENSIONS) {
            "dimensionCount must be <= $MAX_POINT_DIMENSIONS; got $dimensionCount"
        }
        require(indexDimensionCount >= 0) { "indexDimensionCount must be >= 0; got $indexDimensionCount" }
        require(indexDimensionCount <= dimensionCount) {
            "indexDimensionCount ($indexDimensionCount) must be <= dimensionCount ($dimensionCount)"
        }
        require(indexDimensionCount <= MAX_POINT_INDEX_DIMENSIONS) {
            "indexDimensionCount must be <= $MAX_POINT_INDEX_DIMENSIONS; got $indexDimensionCount"
        }
        require(dimensionNumBytes >= 0) { "dimensionNumBytes must be >= 0; got $dimensionNumBytes" }
        require(dimensionNumBytes <= MAX_POINT_BYTES) {
            "dimensionNumBytes must be <= $MAX_POINT_BYTES; got $dimensionNumBytes"
        }
        if (dimensionCount == 0) {
            require(dimensionNumBytes == 0) {
                "when dimensionCount is 0, dimensionNumBytes must also be 0"
            }
        } else {
            require(indexDimensionCount > 0 && dimensionNumBytes > 0) {
                "when dimensionCount > 0, indexDimensionCount and dimensionNumBytes must be > 0"
            }
        }
        this.dimensionCount = dimensionCount
        this.indexDimensionCount = indexDimensionCount
        this.dimensionNumBytes = dimensionNumBytes
    }

    override fun pointDimensionCount(): Int = dimensionCount

    override fun pointIndexDimensionCount(): Int = indexDimensionCount

    override fun pointNumBytes(): Int = dimensionNumBytes

    /** Configures KNN vector dimensions, [encoding], and [similarity]. */
    public fun setVectorAttributes(
        numDimensions: Int,
        encoding: VectorEncoding,
        similarity: VectorSimilarityKind,
    ) {
        checkIfFrozen()
        require(numDimensions > 0) { "vector numDimensions must be > 0, got $numDimensions" }
        this.vectorDimension = numDimensions
        this.vectorEncoding = encoding
        this.vectorSimilarityFunction = similarity
    }

    override fun vectorDimension(): Int = vectorDimension

    override fun vectorEncoding(): VectorEncoding = vectorEncoding

    override fun vectorSimilarityFunction(): VectorSimilarityKind = vectorSimilarityFunction

    /** Associates [attribute] with [value], returning any previous value. */
    public fun putAttribute(attribute: String, value: String?): String? {
        checkIfFrozen()
        return if (value == null) attributes.remove(attribute) else attributes.put(attribute, value)
    }

    override fun getAttributes(): Map<String, String> = attributes.toMap()

    override fun docValuesType(): DocValuesType = docValuesType

    /** Sets the [DocValuesType] stored for this field. */
    public fun setDocValuesType(type: DocValuesType) {
        checkIfFrozen()
        docValuesType = type
    }

    override fun docValuesSkipIndexType(): DocValuesSkipIndex = docValuesSkipIndexType

    /** Sets the [DocValuesSkipIndex] strategy for this field. */
    public fun setDocValuesSkipIndexType(type: DocValuesSkipIndex) {
        checkIfFrozen()
        docValuesSkipIndexType = type
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FieldType) return false
        return stored == other.stored &&
            tokenized == other.tokenized &&
            storeTermVectors == other.storeTermVectors &&
            storeTermVectorOffsets == other.storeTermVectorOffsets &&
            storeTermVectorPositions == other.storeTermVectorPositions &&
            storeTermVectorPayloads == other.storeTermVectorPayloads &&
            omitNorms == other.omitNorms &&
            indexOptions == other.indexOptions &&
            docValuesType == other.docValuesType &&
            docValuesSkipIndexType == other.docValuesSkipIndexType &&
            dimensionCount == other.dimensionCount &&
            indexDimensionCount == other.indexDimensionCount &&
            dimensionNumBytes == other.dimensionNumBytes &&
            vectorDimension == other.vectorDimension &&
            vectorEncoding == other.vectorEncoding &&
            vectorSimilarityFunction == other.vectorSimilarityFunction &&
            attributes == other.attributes
    }

    override fun hashCode(): Int {
        var h = stored.hashCode()
        h = 31 * h + tokenized.hashCode()
        h = 31 * h + storeTermVectors.hashCode()
        h = 31 * h + storeTermVectorOffsets.hashCode()
        h = 31 * h + storeTermVectorPositions.hashCode()
        h = 31 * h + storeTermVectorPayloads.hashCode()
        h = 31 * h + omitNorms.hashCode()
        h = 31 * h + indexOptions.hashCode()
        h = 31 * h + docValuesType.hashCode()
        h = 31 * h + docValuesSkipIndexType.hashCode()
        h = 31 * h + dimensionCount
        h = 31 * h + indexDimensionCount
        h = 31 * h + dimensionNumBytes
        h = 31 * h + vectorDimension
        h = 31 * h + vectorEncoding.hashCode()
        h = 31 * h + vectorSimilarityFunction.hashCode()
        h = 31 * h + attributes.hashCode()
        return h
    }

    override fun toString(): String = buildString {
        if (stored) append("stored")
        if (indexOptions != IndexOptions.NONE) {
            if (isNotEmpty()) append(',')
            append("indexed,tokenized=").append(tokenized)
            append(",indexOptions=").append(indexOptions)
            if (omitNorms) append(",omitNorms")
        }
        if (docValuesType != DocValuesType.NONE) {
            if (isNotEmpty()) append(',')
            append("docValuesType=").append(docValuesType)
        }
        if (dimensionCount > 0) {
            if (isNotEmpty()) append(',')
            append("pointDimensionCount=").append(dimensionCount)
            append(",pointNumBytes=").append(dimensionNumBytes)
        }
        if (vectorDimension > 0) {
            if (isNotEmpty()) append(',')
            append("vectorDimension=").append(vectorDimension)
            append(",vectorEncoding=").append(vectorEncoding)
            append(",vectorSimilarityFunction=").append(vectorSimilarityFunction)
        }
    }

    private companion object {
        private const val MAX_POINT_DIMENSIONS: Int = 16
        private const val MAX_POINT_INDEX_DIMENSIONS: Int = 8
        private const val MAX_POINT_BYTES: Int = 16
    }
}

/**
 * [StoredFieldVisitor] accumulating visited stored fields into a Kucene [Document], matching
 * Apache Lucene's `org.apache.lucene.document.DocumentStoredFieldVisitor`.
 */
public open class DocumentStoredFieldVisitor : StoredFieldVisitor {
    private val fieldsToAdd: Set<String>?
    private val collectedFields: MutableList<Field> = ArrayList()
    private val entries: MutableList<StoredFieldEntry> = ArrayList()

    /** Captures every stored field encountered. */
    public constructor() {
        this.fieldsToAdd = null
    }

    /** Captures only fields present in [fieldsToAdd] (or all fields when `null`). */
    public constructor(fieldsToAdd: Set<String>?) {
        this.fieldsToAdd = fieldsToAdd?.toSet()
    }

    /** Captures only fields named in [fields]. */
    public constructor(vararg fields: String) {
        this.fieldsToAdd = fields.toSet()
    }

    /** Typed stored entries collected during visitation, preserving binary and numeric fidelity. */
    public val storedEntries: List<StoredFieldEntry>
        get() = entries.toList()

    override fun binaryField(fieldInfo: FieldInfo, value: ByteArray) {
        val copy = value.copyOf()
        entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.Binary(copy)))
        val hex = copy.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        collectedFields.add(StoredField(fieldInfo.name, hex))
    }

    override fun stringField(fieldInfo: FieldInfo, value: String) {
        entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.Text(value)))
        collectedFields.add(StoredField(fieldInfo.name, value))
    }

    override fun intField(fieldInfo: FieldInfo, value: Int) {
        entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.IntVal(value)))
        collectedFields.add(StoredField(fieldInfo.name, value.toString()))
    }

    override fun longField(fieldInfo: FieldInfo, value: Long) {
        entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.LongVal(value)))
        collectedFields.add(StoredField(fieldInfo.name, value.toString()))
    }

    override fun floatField(fieldInfo: FieldInfo, value: Float) {
        entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.FloatVal(value)))
        collectedFields.add(StoredField(fieldInfo.name, value.toString()))
    }

    override fun doubleField(fieldInfo: FieldInfo, value: Double) {
        entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.DoubleVal(value)))
        collectedFields.add(StoredField(fieldInfo.name, value.toString()))
    }

    override fun needsField(fieldInfo: FieldInfo): Status =
        if (fieldsToAdd == null || fieldInfo.name in fieldsToAdd) Status.YES else Status.NO

    /** Returns the [Document] built from visited stored fields. */
    public open fun getDocument(): Document = Document(collectedFields.toList())
}

/**
 * Validating wrapper around a [BinaryDocValues] column holding fixed-width packed range values,
 * matching Apache Lucene's `org.apache.lucene.document.BinaryRangeDocValues`.
 */
public open class BinaryRangeDocValues(
    private val delegate: BinaryDocValues,
    private val numDims: Int,
    private val numBytesPerDimension: Int,
) : BinaryDocValues() {
    private var packedValue: ByteArray = ByteArray(0)
    private var hasValue: Boolean = false

    private fun refreshPackedValue() {
        val raw = delegate.binaryValue()
        val expected = 2 * numDims * numBytesPerDimension
        check(raw.size == expected) {
            "Expected $expected bytes for $numDims-dimensional range, got ${raw.size}"
        }
        packedValue = raw.copyOf()
        hasValue = true
    }

    override fun docID(): Int = delegate.docID()

    override fun nextDoc(): Int {
        val doc = delegate.nextDoc()
        if (doc != DocIdSetIterator.NO_MORE_DOCS) {
            refreshPackedValue()
        } else {
            hasValue = false
        }
        return doc
    }

    override fun advance(target: Int): Int {
        val doc = delegate.advance(target)
        if (doc != DocIdSetIterator.NO_MORE_DOCS) {
            refreshPackedValue()
        } else {
            hasValue = false
        }
        return doc
    }

    override fun advanceExact(target: Int): Boolean {
        hasValue = delegate.advanceExact(target)
        if (hasValue) {
            refreshPackedValue()
        }
        return hasValue
    }

    override fun cost(): Long = delegate.cost()

    override fun binaryValue(): ByteArray = packedValue

    /** Returns the packed range bytes for the current document. */
    public fun getPackedValue(): ByteArray {
        check(hasValue) { "BinaryRangeDocValues has no value at docID=${docID()}" }
        return packedValue
    }
}

/**
 * Multi-dimensional indexed 32-bit integer range field (`1..4` dimensions), matching Apache Lucene's
 * `org.apache.lucene.document.IntRange`.
 */
public open class IntRange(
    name: String,
    min: IntArray,
    max: IntArray,
) : PackedPointField(name, RangeEncoding.ints(min, max), BYTES) {
    private val numDims: Int = min.size

    /** Replaces the `[min, max]` range bounds encoded by this field. */
    public fun setRangeValues(min: IntArray, max: IntArray) {
        updatePackedValue(RangeEncoding.ints(min, max))
    }

    /** Returns the lower bound for [dimension]. */
    public fun getMin(dimension: Int): Int {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableBytesToInt(packedBytes, dimension * BYTES)
    }

    /** Returns the upper bound for [dimension]. */
    public fun getMax(dimension: Int): Int {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableBytesToInt(packedBytes, (numDims + dimension) * BYTES)
    }

    override fun toString(): String = buildString {
        append("IntRange <").append(name).append(':')
        for (i in 0 until numDims) {
            if (i > 0) append(' ')
            append('[').append(getMin(i)).append(" : ").append(getMax(i)).append(']')
        }
        append('>')
    }

    public companion object {
        /** Number of bytes per range bound (`4`). */
        public const val BYTES: Int = Int.SIZE_BYTES

        /** Matches indexed ranges intersecting `[min, max]`. */
        public fun newIntersectsQuery(field: String, min: IntArray, max: IntArray): Query =
            RangeFieldQuery(field, RangeEncoding.ints(min, max), BYTES, RangeRelation.Intersects)

        /** Matches indexed ranges containing `[min, max]`. */
        public fun newContainsQuery(field: String, min: IntArray, max: IntArray): Query =
            RangeFieldQuery(field, RangeEncoding.ints(min, max), BYTES, RangeRelation.Contains)

        /** Matches indexed ranges contained within `[min, max]`. */
        public fun newWithinQuery(field: String, min: IntArray, max: IntArray): Query =
            RangeFieldQuery(field, RangeEncoding.ints(min, max), BYTES, RangeRelation.Within)

        /** Matches indexed ranges crossing `[min, max]`. */
        public fun newCrossesQuery(field: String, min: IntArray, max: IntArray): Query =
            RangeFieldQuery(field, RangeEncoding.ints(min, max), BYTES, RangeRelation.Crosses)
    }
}

/**
 * Multi-dimensional indexed 32-bit float range field (`1..4` dimensions), matching Apache Lucene's
 * `org.apache.lucene.document.FloatRange`.
 */
public open class FloatRange(
    name: String,
    min: FloatArray,
    max: FloatArray,
) : PackedPointField(name, RangeEncoding.floats(min, max), BYTES) {
    private val numDims: Int = min.size

    /** Replaces the `[min, max]` range bounds encoded by this field. */
    public fun setRangeValues(min: FloatArray, max: FloatArray) {
        updatePackedValue(RangeEncoding.floats(min, max))
    }

    /** Returns the lower bound for [dimension]. */
    public fun getMin(dimension: Int): Float {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableIntToFloat(
            NumericUtils.sortableBytesToInt(packedBytes, dimension * BYTES),
        )
    }

    /** Returns the upper bound for [dimension]. */
    public fun getMax(dimension: Int): Float {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableIntToFloat(
            NumericUtils.sortableBytesToInt(packedBytes, (numDims + dimension) * BYTES),
        )
    }

    override fun toString(): String = buildString {
        append("FloatRange <").append(name).append(':')
        for (i in 0 until numDims) {
            if (i > 0) append(' ')
            append('[').append(getMin(i)).append(" : ").append(getMax(i)).append(']')
        }
        append('>')
    }

    public companion object {
        /** Number of bytes per range bound (`4`). */
        public const val BYTES: Int = Int.SIZE_BYTES

        /** Matches indexed ranges intersecting `[min, max]`. */
        public fun newIntersectsQuery(field: String, min: FloatArray, max: FloatArray): Query =
            RangeFieldQuery(field, RangeEncoding.floats(min, max), BYTES, RangeRelation.Intersects)

        /** Matches indexed ranges containing `[min, max]`. */
        public fun newContainsQuery(field: String, min: FloatArray, max: FloatArray): Query =
            RangeFieldQuery(field, RangeEncoding.floats(min, max), BYTES, RangeRelation.Contains)

        /** Matches indexed ranges contained within `[min, max]`. */
        public fun newWithinQuery(field: String, min: FloatArray, max: FloatArray): Query =
            RangeFieldQuery(field, RangeEncoding.floats(min, max), BYTES, RangeRelation.Within)

        /** Matches indexed ranges crossing `[min, max]`. */
        public fun newCrossesQuery(field: String, min: FloatArray, max: FloatArray): Query =
            RangeFieldQuery(field, RangeEncoding.floats(min, max), BYTES, RangeRelation.Crosses)
    }
}

/**
 * Binary doc-values field storing a multi-dimensional 32-bit integer range, matching Apache Lucene's
 * `org.apache.lucene.document.IntRangeDocValuesField`.
 */
public open class IntRangeDocValuesField(
    name: String,
    min: IntArray,
    max: IntArray,
) : BinaryDocValuesField(name, RangeEncoding.ints(min, max)) {
    private val numDims: Int = min.size

    /** Returns the lower bound for [dimension]. */
    public fun getMin(dimension: Int): Int {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableBytesToInt(binaryValue, dimension * Int.SIZE_BYTES)
    }

    /** Returns the upper bound for [dimension]. */
    public fun getMax(dimension: Int): Int {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableBytesToInt(binaryValue, (numDims + dimension) * Int.SIZE_BYTES)
    }

    public companion object {
        /** Builds a doc-values intersects query over packed integer ranges in [field]. */
        public fun newSlowIntersectsQuery(field: String, min: IntArray, max: IntArray): Query =
            BinaryRangeFieldRangeQuery(
                field,
                RangeEncoding.ints(min, max),
                Int.SIZE_BYTES,
                RangeRelation.Intersects,
            )
    }
}

/**
 * Binary doc-values field storing a multi-dimensional 64-bit integer range, matching Apache Lucene's
 * `org.apache.lucene.document.LongRangeDocValuesField`.
 */
public open class LongRangeDocValuesField(
    name: String,
    min: LongArray,
    max: LongArray,
) : BinaryDocValuesField(name, RangeEncoding.longs(min, max)) {
    private val numDims: Int = min.size

    /** Returns the lower bound for [dimension]. */
    public fun getMin(dimension: Int): Long {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableBytesToLong(binaryValue, dimension * Long.SIZE_BYTES)
    }

    /** Returns the upper bound for [dimension]. */
    public fun getMax(dimension: Int): Long {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableBytesToLong(binaryValue, (numDims + dimension) * Long.SIZE_BYTES)
    }

    public companion object {
        /** Builds a doc-values intersects query over packed long ranges in [field]. */
        public fun newSlowIntersectsQuery(field: String, min: LongArray, max: LongArray): Query =
            BinaryRangeFieldRangeQuery(
                field,
                RangeEncoding.longs(min, max),
                Long.SIZE_BYTES,
                RangeRelation.Intersects,
            )
    }
}

/**
 * Binary doc-values field storing a multi-dimensional 32-bit float range, matching Apache Lucene's
 * `org.apache.lucene.document.FloatRangeDocValuesField`.
 */
public open class FloatRangeDocValuesField(
    name: String,
    min: FloatArray,
    max: FloatArray,
) : BinaryDocValuesField(name, RangeEncoding.floats(min, max)) {
    private val numDims: Int = min.size

    /** Returns the lower bound for [dimension]. */
    public fun getMin(dimension: Int): Float {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableIntToFloat(
            NumericUtils.sortableBytesToInt(binaryValue, dimension * Int.SIZE_BYTES),
        )
    }

    /** Returns the upper bound for [dimension]. */
    public fun getMax(dimension: Int): Float {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableIntToFloat(
            NumericUtils.sortableBytesToInt(binaryValue, (numDims + dimension) * Int.SIZE_BYTES),
        )
    }

    public companion object {
        /** Builds a doc-values intersects query over packed float ranges in [field]. */
        public fun newSlowIntersectsQuery(field: String, min: FloatArray, max: FloatArray): Query =
            BinaryRangeFieldRangeQuery(
                field,
                RangeEncoding.floats(min, max),
                Int.SIZE_BYTES,
                RangeRelation.Intersects,
            )
    }
}

/**
 * Binary doc-values field storing a multi-dimensional 64-bit double range, matching Apache Lucene's
 * `org.apache.lucene.document.DoubleRangeDocValuesField`.
 */
public open class DoubleRangeDocValuesField(
    name: String,
    min: DoubleArray,
    max: DoubleArray,
) : BinaryDocValuesField(name, RangeEncoding.doubles(min, max)) {
    private val numDims: Int = min.size

    /** Returns the lower bound for [dimension]. */
    public fun getMin(dimension: Int): Double {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableLongToDouble(
            NumericUtils.sortableBytesToLong(binaryValue, dimension * Long.SIZE_BYTES),
        )
    }

    /** Returns the upper bound for [dimension]. */
    public fun getMax(dimension: Int): Double {
        require(dimension in 0 until numDims) { "dimension $dimension out of range 0..<$numDims" }
        return NumericUtils.sortableLongToDouble(
            NumericUtils.sortableBytesToLong(binaryValue, (numDims + dimension) * Long.SIZE_BYTES),
        )
    }

    public companion object {
        /** Builds a doc-values intersects query over packed double ranges in [field]. */
        public fun newSlowIntersectsQuery(field: String, min: DoubleArray, max: DoubleArray): Query =
            BinaryRangeFieldRangeQuery(
                field,
                RangeEncoding.doubles(min, max),
                Long.SIZE_BYTES,
                RangeRelation.Intersects,
            )
    }
}

/**
 * Dense `float[]` KNN vector document field, matching Apache Lucene's
 * `org.apache.lucene.document.KnnFloatVectorField`.
 */
public open class KnnFloatVectorField(
    override val name: String,
    vector: FloatArray,
    /** Type descriptor configuring vector dimension, encoding, and similarity function. */
    public val fieldType: FieldType,
) : Field {
    private var vectorData: FloatArray

    /** Creates a [KnnFloatVectorField] with [similarityFunction] (defaulting to [VectorSimilarityKind.EUCLIDEAN]). */
    public constructor(
        name: String,
        vector: FloatArray,
        similarityFunction: VectorSimilarityKind = VectorSimilarityKind.EUCLIDEAN,
    ) : this(name, vector, createFieldType(vector.size, similarityFunction))

    init {
        require(fieldType.vectorEncoding() == VectorEncoding.FLOAT32) {
            "Expected FLOAT32 vector encoding, got ${fieldType.vectorEncoding()}"
        }
        require(vector.size == fieldType.vectorDimension()) {
            "Vector length ${vector.size} does not match fieldType dimension ${fieldType.vectorDimension()}"
        }
        validateVector(vector, fieldType.vectorSimilarityFunction())
        this.vectorData = vector.copyOf()
    }

    /** Returns a copy of the vector coordinates. */
    public fun vectorValue(): FloatArray = vectorData.copyOf()

    /** Replaces the vector coordinates after validating length, finiteness, and cosine non-zero rule. */
    public fun setVectorValue(value: FloatArray) {
        require(value.size == vectorData.size) {
            "Expected vector of dimension ${vectorData.size}, got ${value.size}"
        }
        validateVector(value, fieldType.vectorSimilarityFunction())
        vectorData = value.copyOf()
    }

    override val value: String
        get() = vectorData.joinToString(",", prefix = "[", postfix = "]")

    override val stored: Boolean = false

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is KnnFloatVectorField &&
                name == other.name &&
                fieldType == other.fieldType &&
                vectorData.contentEquals(other.vectorData)
            )

    override fun hashCode(): Int {
        var h = name.hashCode()
        h = 31 * h + fieldType.hashCode()
        h = 31 * h + vectorData.contentHashCode()
        return h
    }

    public companion object {
        private fun validateVector(vector: FloatArray, sim: VectorSimilarityKind) {
            require(vector.isNotEmpty()) { "vector must not be empty" }
            var allZero = true
            for (v in vector) {
                require(v.isFinite()) { "vector contains non-finite value $v" }
                if (v != 0f) allZero = false
            }
            require(!(allZero && sim == VectorSimilarityKind.COSINE)) {
                "zero vector is not allowed with COSINE similarity function"
            }
        }

        /** Creates a frozen [FieldType] for [dimension] FLOAT32 vectors with [similarityFunction]. */
        public fun createFieldType(
            dimension: Int,
            similarityFunction: VectorSimilarityKind,
        ): FieldType = FieldType().apply {
            setVectorAttributes(dimension, VectorEncoding.FLOAT32, similarityFunction)
            freeze()
        }

        /** Creates a top-[k] float KNN query targeting [field]. */
        public fun newVectorQuery(field: String, target: FloatArray, k: Int): Query =
            KnnFloatVectorQuery(field, target, k)
    }
}

/**
 * Dense `byte[]` KNN vector document field, matching Apache Lucene's
 * `org.apache.lucene.document.KnnByteVectorField`.
 */
public open class KnnByteVectorField(
    override val name: String,
    vector: ByteArray,
    /** Type descriptor configuring vector dimension, encoding, and similarity function. */
    public val fieldType: FieldType,
) : Field {
    private var vectorData: ByteArray

    /** Creates a [KnnByteVectorField] with [similarityFunction] (defaulting to [VectorSimilarityKind.EUCLIDEAN]). */
    public constructor(
        name: String,
        vector: ByteArray,
        similarityFunction: VectorSimilarityKind = VectorSimilarityKind.EUCLIDEAN,
    ) : this(name, vector, createFieldType(vector.size, similarityFunction))

    init {
        require(fieldType.vectorEncoding() == VectorEncoding.BYTE) {
            "Expected BYTE vector encoding, got ${fieldType.vectorEncoding()}"
        }
        require(vector.size == fieldType.vectorDimension()) {
            "Vector length ${vector.size} does not match fieldType dimension ${fieldType.vectorDimension()}"
        }
        validateVector(vector, fieldType.vectorSimilarityFunction())
        this.vectorData = vector.copyOf()
    }

    /** Returns a copy of the byte vector coordinates. */
    public fun vectorValue(): ByteArray = vectorData.copyOf()

    /** Replaces the byte vector coordinates after validating length and cosine non-zero rule. */
    public fun setVectorValue(value: ByteArray) {
        require(value.size == vectorData.size) {
            "Expected vector of dimension ${vectorData.size}, got ${value.size}"
        }
        validateVector(value, fieldType.vectorSimilarityFunction())
        vectorData = value.copyOf()
    }

    override val value: String
        get() = vectorData.joinToString(",", prefix = "[", postfix = "]")

    override val stored: Boolean = false

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is KnnByteVectorField &&
                name == other.name &&
                fieldType == other.fieldType &&
                vectorData.contentEquals(other.vectorData)
            )

    override fun hashCode(): Int {
        var h = name.hashCode()
        h = 31 * h + fieldType.hashCode()
        h = 31 * h + vectorData.contentHashCode()
        return h
    }

    public companion object {
        private fun validateVector(vector: ByteArray, sim: VectorSimilarityKind) {
            require(vector.isNotEmpty()) { "vector must not be empty" }
            if (sim == VectorSimilarityKind.COSINE) {
                require(vector.any { it.toInt() != 0 }) {
                    "zero vector is not allowed with COSINE similarity function"
                }
            }
        }

        /** Creates a frozen [FieldType] for [dimension] BYTE vectors with [similarityFunction]. */
        public fun createFieldType(
            dimension: Int,
            similarityFunction: VectorSimilarityKind,
        ): FieldType = FieldType().apply {
            setVectorAttributes(dimension, VectorEncoding.BYTE, similarityFunction)
            freeze()
        }

        /** Creates a top-[k] byte KNN query targeting [field]. */
        public fun newVectorQuery(field: String, target: ByteArray, k: Int): Query =
            KnnByteVectorQuery(field, target, k)
    }
}

/**
 * Geographic doc-values field storing a quantized `(latitude, longitude)` point packed into one
 * 64-bit sorted numeric doc value, matching Apache Lucene's
 * `org.apache.lucene.document.LatLonDocValuesField`.
 */
public open class LatLonDocValuesField(
    override val name: String,
    latitude: Double,
    longitude: Double,
) : Field {
    /** Packed 64-bit quantized coordinate (`lat` in high 32 bits, `lon` in low 32 bits). */
    public var numericValue: Long
        private set

    init {
        GeoEncoding.checkLatitude(latitude)
        GeoEncoding.checkLongitude(longitude)
        numericValue = GeoEncoding.encodeDocValue(latitude, longitude)
    }

    /** Updates the quantized geographic coordinate held by this doc-values field. */
    public fun setLocationValue(latitude: Double, longitude: Double) {
        GeoEncoding.checkLatitude(latitude)
        GeoEncoding.checkLongitude(longitude)
        numericValue = GeoEncoding.encodeDocValue(latitude, longitude)
    }

    override val value: String
        get() {
            val lat = GeoEncoding.decodeLatitude((numericValue shr 32).toInt())
            val lon = GeoEncoding.decodeLongitude(numericValue.toInt())
            return "$lat,$lon"
        }

    override val stored: Boolean = false

    override fun toString(): String = "LatLonDocValuesField <$name:$value>"

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is LatLonDocValuesField &&
                name == other.name &&
                numericValue == other.numericValue
            )

    override fun hashCode(): Int = 31 * name.hashCode() + numericValue.hashCode()

    public companion object {
        /** Frozen [FieldType] for [LatLonDocValuesField]. */
        public val TYPE: FieldType = FieldType().apply {
            setDocValuesType(DocValuesType.SORTED_NUMERIC)
            freeze()
        }

        /** Creates a haversine distance [SortField] from ([latitude], [longitude]). */
        public fun newDistanceSort(field: String, latitude: Double, longitude: Double): SortField =
            SortField.LatLonDistance(field, latitude, longitude)

        /** Creates a doc-values bounding-box query on [field]. */
        public fun newSlowBoxQuery(
            field: String,
            minLatitude: Double,
            maxLatitude: Double,
            minLongitude: Double,
            maxLongitude: Double,
        ): Query = LatLonDocValuesQuery(
            field,
            GeoShape.Box(minLatitude, maxLatitude, minLongitude, maxLongitude),
        )

        /** Creates a doc-values distance query on [field]. */
        public fun newSlowDistanceQuery(
            field: String,
            latitude: Double,
            longitude: Double,
            radiusMeters: Double,
        ): Query = LatLonDocValuesQuery(
            field,
            GeoShape.Distance(latitude, longitude, radiusMeters),
        )

        /** Creates a doc-values polygon query on [field]. */
        public fun newSlowPolygonQuery(field: String, vararg polygons: Polygon): Query =
            LatLonDocValuesQuery(field, GeoShape.Polygons(polygons.toList()))

        /** Creates a doc-values geometry query on [field] using [queryRelation]. */
        public fun newSlowGeometryQuery(
            field: String,
            queryRelation: ShapeRelation,
            vararg latLonGeometries: LatLonGeometry,
        ): Query {
            if (queryRelation == ShapeRelation.Intersects && latLonGeometries.all { it is Polygon }) {
                return LatLonDocValuesQuery(
                    field,
                    GeoShape.Polygons(latLonGeometries.map { it as Polygon }),
                )
            }
            if (queryRelation == ShapeRelation.Intersects &&
                latLonGeometries.size == 1 &&
                latLonGeometries[0] is GeoRectangle
            ) {
                val r = latLonGeometries[0] as GeoRectangle
                return LatLonDocValuesQuery(field, GeoShape.Box(r.minLat, r.maxLat, r.minLon, r.maxLon))
            }
            val tree = LatLonGeometry.create(*latLonGeometries)
            return PointPredicateQuery(field, "LatLonDocValuesGeometry($queryRelation)") { packed ->
                if (packed.size != 8) return@PointPredicateQuery false
                val lat = GeoEncoding.decodeLatitude(NumericUtils.sortableBytesToInt(packed, 0))
                val lon = GeoEncoding.decodeLongitude(NumericUtils.sortableBytesToInt(packed, 4))
                val inside = tree.contains(lon, lat)
                if (queryRelation == ShapeRelation.Disjoint) !inside else inside
            }
        }
    }
}

/**
 * Quantized 2D geographic point field (`latitude`, `longitude`) packed into 2 x 4-byte BKD
 * dimensions, matching Apache Lucene's `org.apache.lucene.document.LatLonPoint`.
 */
public open class LatLonPoint(
    name: String,
    latitude: Double,
    longitude: Double,
) : PackedPointField(name, encodePoint(latitude, longitude), BYTES) {
    /** Current latitude value in degrees. */
    public var latitude: Double = latitude
        private set

    /** Current longitude value in degrees. */
    public var longitude: Double = longitude
        private set

    init {
        GeoEncoding.checkLatitude(latitude)
        GeoEncoding.checkLongitude(longitude)
    }

    /** Updates the indexed coordinates stored in this point field. */
    public fun setLocationValue(latitude: Double, longitude: Double) {
        updatePackedValue(encodePoint(latitude, longitude))
        this.latitude = latitude
        this.longitude = longitude
    }

    override fun toString(): String = "LatLonPoint <$name:$latitude,$longitude>"

    public companion object {
        /** Bytes per quantized coordinate (`4`). */
        public const val BYTES: Int = Int.SIZE_BYTES

        /** Frozen [FieldType] for [LatLonPoint] (`2` dimensions, `4` bytes per dimension). */
        public val TYPE: FieldType = FieldType().apply {
            setDimensions(2, BYTES)
            freeze()
        }

        private fun encodePoint(latitude: Double, longitude: Double): ByteArray {
            GeoEncoding.checkLatitude(latitude)
            GeoEncoding.checkLongitude(longitude)
            val out = ByteArray(2 * BYTES)
            NumericUtils.intToSortableBytes(GeoEncoding.encodeLatitude(latitude), out, 0)
            NumericUtils.intToSortableBytes(GeoEncoding.encodeLongitude(longitude), out, BYTES)
            return out
        }

        /** Creates a bounding-box point query over [field]. */
        public fun newBoxQuery(
            field: String,
            minLatitude: Double,
            maxLatitude: Double,
            minLongitude: Double,
            maxLongitude: Double,
        ): Query = LatLonQuery(
            field,
            GeoShape.Box(minLatitude, maxLatitude, minLongitude, maxLongitude),
        )

        /** Creates a haversine distance point query over [field]. */
        public fun newDistanceQuery(
            field: String,
            latitude: Double,
            longitude: Double,
            radiusMeters: Double,
        ): Query = LatLonQuery(field, GeoShape.Distance(latitude, longitude, radiusMeters))

        /** Creates a polygon point query over [field]. */
        public fun newPolygonQuery(field: String, vararg polygons: Polygon): Query =
            LatLonQuery(field, GeoShape.Polygons(polygons.toList()))

        /** Creates a geometry point query over [field] with [queryRelation]. */
        public fun newGeometryQuery(
            field: String,
            queryRelation: ShapeRelation,
            vararg latLonGeometries: LatLonGeometry,
        ): Query {
            if (queryRelation == ShapeRelation.Intersects && latLonGeometries.all { it is Polygon }) {
                return LatLonQuery(field, GeoShape.Polygons(latLonGeometries.map { it as Polygon }))
            }
            if (queryRelation == ShapeRelation.Intersects &&
                latLonGeometries.size == 1 &&
                latLonGeometries[0] is GeoRectangle
            ) {
                val r = latLonGeometries[0] as GeoRectangle
                return LatLonQuery(field, GeoShape.Box(r.minLat, r.maxLat, r.minLon, r.maxLon))
            }
            val tree = LatLonGeometry.create(*latLonGeometries)
            return PointPredicateQuery(field, "LatLonPointGeometry($queryRelation)") { packed ->
                if (packed.size != 2 * BYTES) return@PointPredicateQuery false
                val lat = GeoEncoding.decodeLatitude(NumericUtils.sortableBytesToInt(packed, 0))
                val lon = GeoEncoding.decodeLongitude(NumericUtils.sortableBytesToInt(packed, BYTES))
                val inside = tree.contains(lon, lat)
                if (queryRelation == ShapeRelation.Disjoint) !inside else inside
            }
        }

        /** Creates a distance rank-feature query around ([originLat], [originLon]). */
        public fun newDistanceFeatureQuery(
            field: String,
            weight: Float,
            originLat: Double,
            originLon: Double,
            pivotDistanceInMeters: Double,
        ): Query = LatLonPointDistanceFeatureQuery(
            field = field,
            originLatitude = originLat,
            originLongitude = originLon,
            pivotDistanceMeters = pivotDistanceInMeters,
            weight = weight,
        )

        /** Finds the [n] nearest points in [field] to ([latitude], [longitude]). */
        public fun nearest(
            searcher: IndexSearcher,
            field: String,
            latitude: Double,
            longitude: Double,
            n: Int,
        ): TopFieldDocs {
            val hits = searcher.nearestLatLon(field, latitude, longitude, n)
            val docs = hits.map { hit ->
                FieldDoc(docId = hit.docId, score = Float.NaN, fields = listOf(hit.distanceMeters))
            }
            return TopFieldDocs(
                totalHits = hits.size,
                fieldDocs = docs,
                fields = listOf(SortField.LatLonDistance(field, latitude, longitude)),
            )
        }
    }
}

/**
 * Quantized 2D cartesian point field (`x`, `y`) packed into 2 x 4-byte BKD dimensions, matching
 * Apache Lucene's `org.apache.lucene.document.XYPointField`.
 */
public open class XYPointField(
    name: String,
    x: Float,
    y: Float,
) : PackedPointField(name, encodePoint(x, y), BYTES) {
    /** Current cartesian X coordinate. */
    public var x: Float = x
        private set

    /** Current cartesian Y coordinate. */
    public var y: Float = y
        private set

    init {
        XYEncoding.encode(x)
        XYEncoding.encode(y)
    }

    /** Updates the cartesian coordinates stored in this field. */
    public fun setLocationValue(x: Float, y: Float) {
        updatePackedValue(encodePoint(x, y))
        this.x = x
        this.y = y
    }

    override fun toString(): String = "XYPointField <$name:$x,$y>"

    public companion object {
        /** Bytes per quantized coordinate (`4`). */
        public const val BYTES: Int = Int.SIZE_BYTES

        /** Frozen [FieldType] for [XYPointField] (`2` dimensions, `4` bytes per dimension). */
        public val TYPE: FieldType = FieldType().apply {
            setDimensions(2, BYTES)
            freeze()
        }

        private fun encodePoint(x: Float, y: Float): ByteArray {
            val out = ByteArray(2 * BYTES)
            NumericUtils.intToSortableBytes(XYEncoding.encode(x), out, 0)
            NumericUtils.intToSortableBytes(XYEncoding.encode(y), out, BYTES)
            return out
        }

        /** Creates a cartesian bounding-box query over [field]. */
        public fun newBoxQuery(
            field: String,
            minX: Float,
            maxX: Float,
            minY: Float,
            maxY: Float,
        ): Query = XYPointQuery(field, XYShape.Rectangle(minX, maxX, minY, maxY))

        /** Creates a cartesian circle distance query over [field]. */
        public fun newDistanceQuery(
            field: String,
            x: Float,
            y: Float,
            radius: Float,
        ): Query = XYPointQuery(field, XYShape.Circle(x, y, radius))

        /** Creates a cartesian polygon query over [field]. */
        public fun newPolygonQuery(field: String, vararg polygons: XYPolygon): Query =
            XYPointQuery(field, XYShape.Polygons(polygons.toList()))

        /** Creates a cartesian geometry query over [field]. */
        public fun newGeometryQuery(field: String, vararg xyGeometries: XYGeometry): Query {
            val component = XYGeometry.create(*xyGeometries)
            return PointPredicateQuery(field, "XYPointGeometry(${xyGeometries.size})") { packed ->
                if (packed.size != 2 * BYTES) return@PointPredicateQuery false
                val px = XYEncoding.decode(NumericUtils.sortableBytesToInt(packed, 0)).toDouble()
                val py = XYEncoding.decode(NumericUtils.sortableBytesToInt(packed, BYTES)).toDouble()
                component.contains(px, py)
            }
        }
    }
}

/**
 * Cartesian doc-values field packing `(x, y)` floats into one 64-bit sorted numeric value, matching
 * Apache Lucene's `org.apache.lucene.document.XYDocValuesField`.
 */
public open class XYDocValuesField(
    override val name: String,
    x: Float,
    y: Float,
) : Field {
    /** Packed 64-bit coordinate (`x` in high 32 bits, `y` in low 32 bits). */
    public var numericValue: Long
        private set

    init {
        numericValue = encodeDocValue(x, y)
    }

    /** Updates the quantized cartesian coordinates held by this field. */
    public fun setLocationValue(x: Float, y: Float) {
        numericValue = encodeDocValue(x, y)
    }

    override val value: String
        get() {
            val dx = XYEncoding.decode((numericValue ushr 32).toInt())
            val dy = XYEncoding.decode(numericValue.toInt())
            return "$dx,$dy"
        }

    override val stored: Boolean = false

    override fun toString(): String = "XYDocValuesField <$name:$value>"

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is XYDocValuesField &&
                name == other.name &&
                numericValue == other.numericValue
            )

    override fun hashCode(): Int = 31 * name.hashCode() + numericValue.hashCode()

    public companion object {
        /** Frozen [FieldType] for [XYDocValuesField]. */
        public val TYPE: FieldType = FieldType().apply {
            setDocValuesType(DocValuesType.SORTED_NUMERIC)
            freeze()
        }

        private fun encodeDocValue(x: Float, y: Float): Long =
            (XYEncoding.encode(x).toLong() shl 32) or (XYEncoding.encode(y).toLong() and 0xFFFF_FFFFL)

        /** Creates a Euclidean distance [SortField] from `(x, y)`. */
        public fun newDistanceSort(field: String, x: Float, y: Float): SortField =
            SortField.XYDistance(field, x, y)

        /** Creates a cartesian doc-values bounding-box query over [field]. */
        public fun newSlowBoxQuery(
            field: String,
            minX: Float,
            maxX: Float,
            minY: Float,
            maxY: Float,
        ): Query = XYDocValuesQuery(field, XYShape.Rectangle(minX, maxX, minY, maxY))

        /** Creates a cartesian doc-values circle distance query over [field]. */
        public fun newSlowDistanceQuery(
            field: String,
            x: Float,
            y: Float,
            radius: Float,
        ): Query = XYDocValuesQuery(field, XYShape.Circle(x, y, radius))

        /** Creates a cartesian doc-values polygon query over [field]. */
        public fun newSlowPolygonQuery(field: String, vararg polygons: XYPolygon): Query =
            XYDocValuesQuery(field, XYShape.Polygons(polygons.toList()))

        /** Creates a cartesian doc-values geometry query over [field]. */
        public fun newSlowGeometryQuery(field: String, vararg xyGeometries: XYGeometry): Query =
            XYDocValuesPointInGeometryQuery(field, xyGeometries.toList())
    }
}

/**
 * Query matching [XYDocValuesField] points against arbitrary [XYGeometry] objects, matching Apache
 * Lucene's `org.apache.lucene.document.XYDocValuesPointInGeometryQuery`.
 */
public open class XYDocValuesPointInGeometryQuery(
    /** Indexed doc-values field name. */
    public val field: String,
    /** Geometries compiled into the matching [Component2D] tree. */
    public val geometries: List<XYGeometry>,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.docValuesLeafDocs(field) { values -> values.any { v -> matches((v ushr 32).toInt(), v.toInt()) } })

    override fun visit(visitor: QueryVisitor) {
        if (visitor.acceptField(field)) {
            visitor.visitLeaf(this)
        }
    }


    /** Convenience constructor accepting vararg [xyGeometries]. */
    public constructor(field: String, vararg xyGeometries: XYGeometry) : this(field, xyGeometries.toList())

    private val component: Component2D = XYGeometry.create(*geometries.toTypedArray())

    /** Tests whether an encoded `(encodedX, encodedY)` point falls inside [geometries]. */
    internal fun matches(encodedX: Int, encodedY: Int): Boolean {
        val x = XYEncoding.decode(encodedX).toDouble()
        val y = XYEncoding.decode(encodedY).toDouble()
        return component.contains(x, y)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is XYDocValuesPointInGeometryQuery &&
                field == other.field &&
                geometries == other.geometries
            )

    override fun hashCode(): Int = 31 * field.hashCode() + geometries.hashCode()

    override fun toString(): String = "XYDocValuesPointInGeometryQuery(field=$field, geometries=$geometries)"
}

/**
 * Triangle encoding/decoding helpers backing tessellated 2D shape fields, matching Apache Lucene's
 * `org.apache.lucene.document.ShapeField`.
 */
public object ShapeField {
    /** Spatial query relation enum alias matching `ShapeField.QueryRelation`. */
    public typealias QueryRelation = ShapeRelation

    /** Mutable decoded triangle holder matching `ShapeField.DecodedTriangle`. */
    public class DecodedTriangle {
        /** Geometric classification of a decoded triangle (`POINT`, `LINE`, or `TRIANGLE`). */
        public enum class TYPE {
            POINT,
            LINE,
            TRIANGLE,
        }

        public var aX: Int = 0
        public var aY: Int = 0
        public var bX: Int = 0
        public var bY: Int = 0
        public var cX: Int = 0
        public var cY: Int = 0
        public var ab: Boolean = false
        public var bc: Boolean = false
        public var ca: Boolean = false
        public var type: TYPE = TYPE.POINT

        /** Populates all triangle vertex coordinates, edge flags, and [type]. */
        public fun setValues(
            aX: Int,
            aY: Int,
            ab: Boolean,
            bX: Int,
            bY: Int,
            bc: Boolean,
            cX: Int,
            cY: Int,
            ca: Boolean,
            type: TYPE,
        ) {
            this.aX = aX
            this.aY = aY
            this.ab = ab
            this.bX = bX
            this.bY = bY
            this.bc = bc
            this.cX = cX
            this.cY = cY
            this.ca = ca
            this.type = type
        }

        override fun equals(other: Any?): Boolean =
            this === other || (
                other is DecodedTriangle &&
                    aX == other.aX && aY == other.aY &&
                    bX == other.bX && bY == other.bY &&
                    cX == other.cX && cY == other.cY &&
                    ab == other.ab && bc == other.bc && ca == other.ca &&
                    type == other.type
                )

        override fun hashCode(): Int {
            var h = aX
            h = 31 * h + aY
            h = 31 * h + bX
            h = 31 * h + bY
            h = 31 * h + cX
            h = 31 * h + cY
            h = 31 * h + ab.hashCode()
            h = 31 * h + bc.hashCode()
            h = 31 * h + ca.hashCode()
            h = 31 * h + type.hashCode()
            return h
        }

        override fun toString(): String =
            "DecodedTriangle($type: ($aX,$aY), ($bX,$bY), ($cX,$cY))"
    }

    /** Encodes a 2D triangle and edge flags into 28-byte packed BKD representation in [bytes]. */
    public fun encodeTriangle(
        bytes: ByteArray,
        aY: Int,
        aX: Int,
        ab: Boolean,
        bY: Int,
        bX: Int,
        bc: Boolean,
        cY: Int,
        cX: Int,
        ca: Boolean,
    ) {
        require(bytes.size == 28) { "bytes must have length 28, got ${bytes.size}" }
        val encoded = LatLonShapeEncoding.encode(aY, aX, ab, bY, bX, bc, cY, cX, ca)
        encoded.copyInto(bytes, destinationOffset = 0, startIndex = 0, endIndex = 28)
    }

    /** Decodes a 28-byte packed triangle [t] into [triangle]. */
    public fun decodeTriangle(t: ByteArray, triangle: DecodedTriangle) {
        val d = com.oddlyclever.kucene.DecodedTriangle.decode(t)
        val mappedType = when (d.type) {
            com.oddlyclever.kucene.DecodedTriangle.Type.Point -> DecodedTriangle.TYPE.POINT
            com.oddlyclever.kucene.DecodedTriangle.Type.Line -> DecodedTriangle.TYPE.LINE
            com.oddlyclever.kucene.DecodedTriangle.Type.Triangle -> DecodedTriangle.TYPE.TRIANGLE
        }
        triangle.setValues(d.aX, d.aY, d.ab, d.bX, d.bY, d.bc, d.cX, d.cY, d.ca, mappedType)
    }
}

/**
 * Factory creating indexable triangle fields, doc-values fields, and spatial queries for geographic
 * 2D shapes, matching Apache Lucene's `org.apache.lucene.document.LatLonShape`.
 */
public object LatLonShape {
    /** Creates packed triangle point fields representing [polygon]. */
    public fun createIndexableFields(
        fieldName: String,
        polygon: Polygon,
        checkSelfIntersections: Boolean = false,
    ): Array<Field> = LatLonShapeEncoding.polygon(polygon, checkSelfIntersections)
        .map { PackedPointField(fieldName, it, 4) }
        .toTypedArray()

    /** Creates packed triangle point fields representing [line]. */
    public fun createIndexableFields(fieldName: String, line: GeoLine): Array<Field> =
        LatLonShapeEncoding.line(line.getLats(), line.getLons())
            .map { PackedPointField(fieldName, it, 4) }
            .toTypedArray()

    /** Creates packed triangle point fields representing a single geographic point. */
    public fun createIndexableFields(fieldName: String, lat: Double, lon: Double): Array<Field> =
        LatLonShapeEncoding.point(lat, lon)
            .map { PackedPointField(fieldName, it, 4) }
            .toTypedArray()

    /** Creates a [LatLonShapeDocValuesField] encoding [polygon]. */
    public fun createDocValueField(
        fieldName: String,
        polygon: Polygon,
        checkSelfIntersections: Boolean = false,
    ): LatLonShapeDocValuesField =
        LatLonShapeDocValuesField.polygon(fieldName, polygon, checkSelfIntersections)

    /** Creates a [LatLonShapeDocValuesField] encoding [line]. */
    public fun createDocValueField(fieldName: String, line: GeoLine): LatLonShapeDocValuesField =
        LatLonShapeDocValuesField.line(fieldName, line.getLats(), line.getLons())

    /** Creates a [LatLonShapeDocValuesField] encoding a single geographic point. */
    public fun createDocValueField(
        fieldName: String,
        lat: Double,
        lon: Double,
    ): LatLonShapeDocValuesField = LatLonShapeDocValuesField.point(fieldName, lat, lon)

    /** Creates a [LatLonShapeDocValuesField] from pre-encoded doc-values bytes [binaryValue]. */
    public fun createDocValueField(fieldName: String, binaryValue: ByteArray): LatLonShapeDocValuesField =
        LatLonShapeDocValuesField.fromBinaryValue(fieldName, binaryValue)

    /** Creates a [LatLonShapeDocValuesField] from already-decoded triangles. */
    public fun createDocValueField(
        fieldName: String,
        triangles: List<ShapeField.DecodedTriangle>,
    ): LatLonShapeDocValuesField {
        val packed = triangles.map { tri ->
            LatLonShapeEncoding.encode(
                tri.aY, tri.aX, tri.ab,
                tri.bY, tri.bX, tri.bc,
                tri.cY, tri.cX, tri.ca,
            )
        }
        return LatLonShapeDocValuesField.fromEncodedTriangles(fieldName, packed)
    }

    /** Creates a [LatLonShapeDocValuesField] from previously generated indexable triangle [fields]. */
    public fun createDocValueField(fieldName: String, fields: Array<Field>): LatLonShapeDocValuesField {
        val packed = fields.map { f ->
            require(f is PackedPointField) { "Expected PackedPointField triangle, got ${f::class.simpleName}" }
            f.packedValue
        }
        return LatLonShapeDocValuesField.fromEncodedTriangles(fieldName, packed)
    }

    /** Decodes a [LatLonShapeDocValues] instance from raw stored [bytes]. */
    public fun createLatLonShapeDocValues(bytes: ByteArray): LatLonShapeDocValues =
        LatLonShapeDocValues(bytes)

    /** Creates a bounding-box spatial query over indexed `LatLonShape` fields. */
    public fun newBoxQuery(
        field: String,
        queryRelation: ShapeRelation,
        minLatitude: Double,
        maxLatitude: Double,
        minLongitude: Double,
        maxLongitude: Double,
    ): Query = LatLonShapeQuery(
        field,
        queryRelation,
        LatLonShapeGeometry.Box(minLatitude, maxLatitude, minLongitude, maxLongitude),
    )

    /** Creates a bounding-box spatial query over [LatLonShapeDocValuesField]. */
    public fun newSlowDocValuesBoxQuery(
        field: String,
        queryRelation: ShapeRelation,
        minLatitude: Double,
        maxLatitude: Double,
        minLongitude: Double,
        maxLongitude: Double,
    ): Query = LatLonShapeDocValuesQuery(
        field,
        queryRelation,
        LatLonShapeGeometry.Box(minLatitude, maxLatitude, minLongitude, maxLongitude),
    )

    /** Creates a line spatial query over [field]. */
    public fun newLineQuery(
        field: String,
        queryRelation: ShapeRelation,
        vararg lines: GeoLine,
    ): Query = newGeometryQuery(field, queryRelation, *lines)

    /** Creates a polygon spatial query over [field]. */
    public fun newPolygonQuery(
        field: String,
        queryRelation: ShapeRelation,
        vararg polygons: Polygon,
    ): Query {
        if (polygons.size == 1) {
            return LatLonShapeQuery(field, queryRelation, LatLonShapeGeometry.PolygonShape(polygons[0]))
        }
        return newGeometryQuery(field, queryRelation, *polygons)
    }

    /** Creates a multi-point spatial query over [field] (`points` are `[lat, lon]` arrays). */
    public fun newPointQuery(
        field: String,
        queryRelation: ShapeRelation,
        vararg points: DoubleArray,
    ): Query {
        if (points.size == 1) {
            val pt = points[0]
            return LatLonShapeQuery(field, queryRelation, LatLonShapeGeometry.Point(pt[0], pt[1]))
        }
        val occur = if (queryRelation == ShapeRelation.Disjoint) Occur.Must else Occur.Should
        return BooleanQuery(
            clauses = points.map {
                BooleanClause(
                    LatLonShapeQuery(field, queryRelation, LatLonShapeGeometry.Point(it[0], it[1])),
                    occur,
                )
            },
        )
    }

    /** Creates a distance spatial query over [field]. */
    public fun newDistanceQuery(
        field: String,
        queryRelation: ShapeRelation,
        centerLatitude: Double,
        centerLongitude: Double,
        radiusMeters: Double,
    ): Query {
        val matcher = GeoMatcher.of(GeoShape.Distance(centerLatitude, centerLongitude, radiusMeters))
        return PointPredicateQuery(field, "LatLonShapeDistance($queryRelation)") { packed ->
            if (packed.size != 28) return@PointPredicateQuery false
            val dec = com.oddlyclever.kucene.DecodedTriangle.decode(packed)
            val hits = matcher.test(dec.aY, dec.aX) ||
                matcher.test(dec.bY, dec.bX) ||
                matcher.test(dec.cY, dec.cX)
            if (queryRelation == ShapeRelation.Disjoint) !hits else hits
        }
    }

    /** Creates a general geometry spatial query over [field]. */
    public fun newGeometryQuery(
        field: String,
        queryRelation: ShapeRelation,
        vararg latLonGeometries: LatLonGeometry,
    ): Query {
        if (latLonGeometries.size == 1) {
            when (val g = latLonGeometries[0]) {
                is GeoRectangle -> return LatLonShapeQuery(
                    field,
                    queryRelation,
                    LatLonShapeGeometry.Box(g.minLat, g.maxLat, g.minLon, g.maxLon),
                )
                is Polygon -> return LatLonShapeQuery(
                    field,
                    queryRelation,
                    LatLonShapeGeometry.PolygonShape(g),
                )
            }
        }
        val tree = LatLonGeometry.create(*latLonGeometries)
        return PointPredicateQuery(field, "LatLonShapeGeometry($queryRelation)") { packed ->
            if (packed.size != 28) return@PointPredicateQuery false
            val dec = com.oddlyclever.kucene.DecodedTriangle.decode(packed)
            val ax = GeoEncoding.decodeLongitude(dec.aX)
            val ay = GeoEncoding.decodeLatitude(dec.aY)
            val bx = GeoEncoding.decodeLongitude(dec.bX)
            val by = GeoEncoding.decodeLatitude(dec.bY)
            val cx = GeoEncoding.decodeLongitude(dec.cX)
            val cy = GeoEncoding.decodeLatitude(dec.cY)
            val intersects = when (dec.type) {
                com.oddlyclever.kucene.DecodedTriangle.Type.Point -> tree.contains(ax, ay)
                com.oddlyclever.kucene.DecodedTriangle.Type.Line -> tree.intersectsLine(ax, ay, bx, by)
                com.oddlyclever.kucene.DecodedTriangle.Type.Triangle -> tree.intersectsTriangle(ax, ay, bx, by, cx, cy)
            }
            if (queryRelation == ShapeRelation.Disjoint) !intersects else intersects
        }
    }
}
