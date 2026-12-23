package com.oddlyclever.kucene.store.index

/** Controls which postings information is stored for a field. */
public enum class IndexOptions {
    NONE,
    DOCS,
    DOCS_AND_FREQS,
    DOCS_AND_FREQS_AND_POSITIONS,
    DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS,
    ;

    /**
     * Returns `true` if this [IndexOptions] level records all postings data required by [other],
     * matching Lucene's `IndexOptions.subsumes`.
     */
    public fun subsumes(other: IndexOptions): Boolean = this.ordinal >= other.ordinal
}

/** Columnar doc-values storage kind for a field. */
public enum class DocValuesType {
    NONE,
    NUMERIC,
    BINARY,
    SORTED,
    SORTED_NUMERIC,
    SORTED_SET,
}

/** Element encoding for dense vector fields. */
public enum class VectorEncoding {
    BYTE,
    FLOAT32,
    FLOAT16,
}

/** Similarity function stored in field metadata for vector search. */
public enum class VectorSimilarityKind {
    EUCLIDEAN,
    DOT_PRODUCT,
    COSINE,
    MAXIMUM_INNER_PRODUCT,
}

/**
 * Per-field schema and codec metadata matching Apache Lucene's `FieldInfo`, including optional
 * doc-values generation/skip-index, BKD point dimensions, and document-relationship markers.
 */
public data class FieldInfo(
    public val name: String,
    public val number: Int,
    public val indexOptions: IndexOptions = IndexOptions.NONE,
    public val storeTermVector: Boolean = false,
    public var omitNorms: Boolean = false,
    public val storePayloads: Boolean = false,
    public val docValuesType: DocValuesType = DocValuesType.NONE,
    public val vectorDimension: Int = 0,
    public val vectorEncoding: VectorEncoding = VectorEncoding.FLOAT32,
    public val vectorSimilarity: VectorSimilarityKind = VectorSimilarityKind.EUCLIDEAN,
    public var attributes: Map<String, String> = emptyMap(),
    public val docValuesSkipIndex: DocValuesSkipIndex = DocValuesSkipIndex.NONE,
    public val docValuesGen: Long = -1L,
    public var pointDimensionCount: Int = 0,
    public var pointIndexDimensionCount: Int = 0,
    public var pointNumBytes: Int = 0,
    public val isSoftDeletesField: Boolean = false,
    public val isParentField: Boolean = false,
) {
    /** `true` if normalization values are recorded for this field. */
    public val hasNorms: Boolean
        get() = indexOptions != IndexOptions.NONE && !omitNorms

    /** `true` if dense vectors are indexed for this field. */
    public val hasVectors: Boolean
        get() = vectorDimension > 0

    /** Returns the segment-local field number, matching Lucene's `FieldInfo.getFieldNumber`. */
    public fun getFieldNumber(): Int = number

    /** Returns `true` if normalization values are omitted, matching Lucene's `FieldInfo.omitsNorms`. */
    public fun omitsNorms(): Boolean = omitNorms

    /** Marks this field as omitting norms when indexed, matching Lucene's `FieldInfo.setOmitsNorms`. */
    public fun setOmitsNorms() {
        require(indexOptions != IndexOptions.NONE) { "cannot set omitNorms on non-indexed field '$name'" }
        omitNorms = true
    }

    /** Returns `true` if per-position payloads are stored, matching Lucene's `FieldInfo.hasPayloads`. */
    public fun hasPayloads(): Boolean = storePayloads

    /** Returns `true` if term vectors are stored, matching Lucene's `FieldInfo.hasTermVectors`. */
    public fun hasTermVectors(): Boolean = storeTermVector

    /** Returns `true` if dense vectors are indexed, matching Lucene's `FieldInfo.hasVectorValues`. */
    public fun hasVectorValues(): Boolean = hasVectors

    /**
     * Returns `true` if custom term-document frequencies are used (unrepresented in generic store
     * [IndexOptions], so `false`).
     */
    public fun isTermDocField(): Boolean = false

    /** Returns codec attribute [key], or `null` if absent, matching Lucene's `FieldInfo.getAttribute`. */
    public fun getAttribute(key: String): String? = attributes[key]

    /**
     * Stores codec attribute [key] -> [value], returning any prior value, matching Lucene's
     * `FieldInfo.putAttribute`.
     */
    public fun putAttribute(key: String, value: String): String? {
        val mutable = attributes.toMutableMap()
        val prev = mutable.put(key, value)
        attributes = mutable
        return prev
    }

    /**
     * Records point dimensions for this field after validating consistency, matching Lucene's
     * `FieldInfo.setPointDimensions`.
     */
    public fun setPointDimensions(dimensionCount: Int, indexDimensionCount: Int, numBytes: Int) {
        require(dimensionCount > 0) { "point dimension count must be > 0; got $dimensionCount for field=\"$name\"" }
        require(indexDimensionCount in 1..8) {
            "point index dimension count must be in 1..8; got $indexDimensionCount for field=\"$name\""
        }
        require(indexDimensionCount <= dimensionCount) {
            "point index dimension count must be <= point dimension count ($dimensionCount); got $indexDimensionCount for field=\"$name\""
        }
        require(numBytes in 1..16) { "point numBytes must be in 1..16; got $numBytes for field=\"$name\"" }
        if (pointDimensionCount > 0) {
            require(
                pointDimensionCount == dimensionCount &&
                    pointIndexDimensionCount == indexDimensionCount &&
                    pointNumBytes == numBytes,
            ) {
                "cannot change point dimensions of field '$name' once set"
            }
        }
        pointDimensionCount = dimensionCount
        pointIndexDimensionCount = indexDimensionCount
        pointNumBytes = numBytes
    }

    /**
     * Validates internal consistency of this [FieldInfo], matching Lucene's `FieldInfo.checkConsistency`.
     *
     * @throws IllegalArgumentException if any options contradict one another.
     */
    public fun checkConsistency() {
        require(number >= 0) { "illegal field number: $number for field '$name'" }
        if (indexOptions != IndexOptions.NONE) {
            if (!indexOptions.subsumes(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS) && storePayloads) {
                throw IllegalArgumentException("indexed field '$name' cannot have payloads without positions")
            }
        } else {
            require(!storeTermVector) { "non-indexed field '$name' cannot store term vectors" }
            require(!storePayloads) { "non-indexed field '$name' cannot store payloads" }
            require(!omitNorms) { "non-indexed field '$name' cannot omit norms" }
        }
        if (docValuesGen != -1L && docValuesType == DocValuesType.NONE) {
            throw IllegalArgumentException("field '$name' cannot have a docvalues update generation without having docvalues")
        }
        if (docValuesSkipIndex != DocValuesSkipIndex.NONE && docValuesType == DocValuesType.NONE) {
            throw IllegalArgumentException("field '$name' cannot have docValuesSkipIndex=$docValuesSkipIndex with doc values type NONE")
        }
        require(pointDimensionCount >= 0) { "pointDimensionCount must be >= 0; got $pointDimensionCount (field: '$name')" }
        require(pointIndexDimensionCount >= 0) {
            "pointIndexDimensionCount must be >= 0; got $pointIndexDimensionCount (field: '$name')"
        }
        require(pointNumBytes >= 0) { "pointNumBytes must be >= 0; got $pointNumBytes (field: '$name')" }
        require(!(isSoftDeletesField && isParentField)) {
            "field '$name' cannot be both soft-deletes and parent document field"
        }
    }
}

/**
 * Immutable collection of [FieldInfo]s for a segment, indexed by field name and field number.
 */
public class FieldInfos(
    public val infos: List<FieldInfo>,
) : Iterable<FieldInfo> {
    private val byName: Map<String, FieldInfo> = infos.associateBy { it.name }
    private val byNumber: Map<Int, FieldInfo> = infos.associateBy { it.number }
    private val hasFreqFlag: Boolean = infos.any { it.indexOptions != IndexOptions.DOCS && it.indexOptions != IndexOptions.NONE }
    private val hasPostingsFlag: Boolean = infos.any { it.indexOptions != IndexOptions.NONE }
    private val hasProxFlag: Boolean = infos.any { it.indexOptions.subsumes(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS) }
    private val hasPayloadsFlag: Boolean = infos.any { it.storePayloads }
    private val hasOffsetsFlag: Boolean = infos.any { it.indexOptions.subsumes(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS) }
    private val hasTermVectorsFlag: Boolean = infos.any { it.storeTermVector }
    private val hasNormsFlag: Boolean = infos.any { it.hasNorms }
    private val hasDocValuesFlag: Boolean = infos.any { it.docValuesType != DocValuesType.NONE }
    private val hasPointValuesFlag: Boolean = infos.any { it.pointDimensionCount != 0 }
    private val hasVectorValuesFlag: Boolean = infos.any { it.vectorDimension != 0 }
    private val softDeletesFieldName: String? = infos.firstOrNull { it.isSoftDeletesField }?.name
    private val parentFieldName: String? = infos.firstOrNull { it.isParentField }?.name

    init {
        val softDeletes = infos.filter { it.isSoftDeletesField }.map { it.name }.distinct()
        require(softDeletes.size <= 1) { "multiple soft-deletes fields $softDeletes" }
        val parents = infos.filter { it.isParentField }.map { it.name }.distinct()
        require(parents.size <= 1) { "multiple parent fields $parents" }
    }

    /** Number of fields in this segment. */
    public val size: Int get() = infos.size

    /** Returns `true` if any field indexes term frequencies. */
    public fun hasFreq(): Boolean = hasFreqFlag

    /** Returns `true` if any field indexes postings. */
    public fun hasPostings(): Boolean = hasPostingsFlag

    /** Returns `true` if any field indexes token positions. */
    public fun hasProx(): Boolean = hasProxFlag

    /** Returns `true` if any field stores payloads. */
    public fun hasPayloads(): Boolean = hasPayloadsFlag

    /** Returns `true` if any field indexes character offsets. */
    public fun hasOffsets(): Boolean = hasOffsetsFlag

    /** Returns `true` if any field stores term vectors. */
    public fun hasTermVectors(): Boolean = hasTermVectorsFlag

    /** Returns `true` if any field records normalization values. */
    public fun hasNorms(): Boolean = hasNormsFlag

    /** Returns `true` if any field stores doc values. */
    public fun hasDocValues(): Boolean = hasDocValuesFlag

    /** Returns `true` if any field indexes point values. */
    public fun hasPointValues(): Boolean = hasPointValuesFlag

    /** Returns `true` if any field indexes dense vectors. */
    public fun hasVectorValues(): Boolean = hasVectorValuesFlag

    /** Returns the soft-deletes field name if configured in this schema, or `null`. */
    public fun getSoftDeletesField(): String? = softDeletesFieldName

    /** Returns the parent document field name if configured in this schema, or `null`. */
    public fun getParentField(): String? = parentFieldName

    /** Returns the [FieldInfo] for [fieldName], or `null` if absent. */
    public fun fieldInfo(fieldName: String): FieldInfo? = byName[fieldName]

    /** Returns the [FieldInfo] for [fieldNumber], or `null` if absent. */
    public fun fieldInfo(fieldNumber: Int): FieldInfo? = byNumber[fieldNumber]

    override fun iterator(): Iterator<FieldInfo> = infos.iterator()

    /** Static constants, empty schema instance, and reader inspection helpers. */
    public companion object {
        /** Empty [FieldInfos]. */
        public val EMPTY: FieldInfos = FieldInfos(emptyList())

        /**
         * Returns the merged [FieldInfos] across every leaf of [reader], matching Lucene's
         * `FieldInfos.getMergedFieldInfos`.
         */
        public fun getMergedFieldInfos(reader: IndexReader): FieldInfos {
            val leaves = reader.leaves()
            if (leaves.isEmpty()) return EMPTY
            if (leaves.size == 1) return leaves[0].reader.fieldInfos
            var hasExpectedParent = false
            var expectedParent: String? = null
            for (ctx in leaves) {
                val p = ctx.reader.fieldInfos.getParentField()
                if (hasExpectedParent && p != expectedParent) {
                    throw IllegalStateException(
                        "expected parent doc field to be \"$expectedParent\" across all segments but found \"$p\"",
                    )
                }
                expectedParent = p
                hasExpectedParent = true
            }
            val mergedByName = LinkedHashMap<String, FieldInfo>()
            var nextNumber = 0
            for (ctx in leaves) {
                for (fi in ctx.reader.fieldInfos) {
                    if (fi.name !in mergedByName) {
                        mergedByName[fi.name] = fi.copy(number = nextNumber++, attributes = emptyMap())
                    }
                }
            }
            return FieldInfos(mergedByName.values.toList())
        }

        /**
         * Returns the names of all fields across [reader] that index postings (`indexOptions != NONE`),
         * matching Lucene's `FieldInfos.getIndexedFields`.
         */
        public fun getIndexedFields(reader: IndexReader): Collection<String> {
            val result = LinkedHashSet<String>()
            for (ctx in reader.leaves()) {
                for (fi in ctx.reader.fieldInfos) {
                    if (fi.indexOptions != IndexOptions.NONE) {
                        result.add(fi.name)
                    }
                }
            }
            return result
        }
    }
}

/**
 * Controls skip-index recording for doc-values columns, matching Apache Lucene's
 * `org.apache.lucene.index.DocValuesSkipIndexType`.
 */
public enum class DocValuesSkipIndex {
    NONE,
    RANGE,
}

/**
 * Describes indexing, stored-field, doc-values, point, and vector properties of a field, matching
 * Apache Lucene's `org.apache.lucene.index.IndexableFieldType`.
 */
public interface IndexableFieldType {
    /** Returns `true` if the field's value should be stored for retrieval. */
    public fun stored(): Boolean

    /** Returns `true` if the field's text should be analyzed into tokens. */
    public fun tokenized(): Boolean

    /** Returns `true` if term vectors should be indexed for this field. */
    public fun storeTermVectors(): Boolean

    /** Returns `true` if character offsets should be stored in term vectors. */
    public fun storeTermVectorOffsets(): Boolean

    /** Returns `true` if token positions should be stored in term vectors. */
    public fun storeTermVectorPositions(): Boolean

    /** Returns `true` if token payloads should be stored in term vectors. */
    public fun storeTermVectorPayloads(): Boolean

    /** Returns `true` if field-length normalization values should be omitted. */
    public fun omitNorms(): Boolean

    /** Returns how inverted postings are indexed for this field. */
    public fun indexOptions(): IndexOptions

    /** Returns the [DocValuesType] recorded for this field. */
    public fun docValuesType(): DocValuesType

    /** Returns whether a doc-values skip index is built for this field. */
    public fun docValuesSkipIndexType(): DocValuesSkipIndex = DocValuesSkipIndex.NONE

    /** Returns the total number of point dimensions (`0` if not indexed as points). */
    public fun pointDimensionCount(): Int

    /** Returns the number of indexed point dimensions (`<= pointDimensionCount()`). */
    public fun pointIndexDimensionCount(): Int

    /** Returns the byte width of each point dimension. */
    public fun pointNumBytes(): Int

    /** Returns the vector dimension count (`0` if not indexed as KNN vectors). */
    public fun vectorDimension(): Int

    /** Returns the element [VectorEncoding] used for KNN vectors. */
    public fun vectorEncoding(): VectorEncoding

    /** Returns the [VectorSimilarityKind] used for KNN vector similarity scoring. */
    public fun vectorSimilarityFunction(): VectorSimilarityKind

    /** Returns immutable custom field attributes recorded on this schema. */
    public fun getAttributes(): Map<String, String>
}
