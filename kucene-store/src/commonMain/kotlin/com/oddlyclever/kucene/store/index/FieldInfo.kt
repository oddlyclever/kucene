package com.oddlyclever.kucene.store.index

/** Controls which postings information is stored for a field. */
public enum class IndexOptions {
    NONE,
    DOCS,
    DOCS_AND_FREQS,
    DOCS_AND_FREQS_AND_POSITIONS,
    DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS,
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
    public val omitNorms: Boolean = false,
    public val storePayloads: Boolean = false,
    public val docValuesType: DocValuesType = DocValuesType.NONE,
    public val vectorDimension: Int = 0,
    public val vectorEncoding: VectorEncoding = VectorEncoding.FLOAT32,
    public val vectorSimilarity: VectorSimilarityKind = VectorSimilarityKind.EUCLIDEAN,
    public val attributes: Map<String, String> = emptyMap(),
    public val docValuesSkipIndex: DocValuesSkipIndex = DocValuesSkipIndex.NONE,
    public val docValuesGen: Long = -1L,
    public val pointDimensionCount: Int = 0,
    public val pointIndexDimensionCount: Int = 0,
    public val pointNumBytes: Int = 0,
    public val isSoftDeletesField: Boolean = false,
    public val isParentField: Boolean = false,
) {
    /** `true` if normalization values are recorded for this field. */
    public val hasNorms: Boolean
        get() = indexOptions != IndexOptions.NONE && !omitNorms

    /** `true` if dense vectors are indexed for this field. */
    public val hasVectors: Boolean
        get() = vectorDimension > 0
}

/**
 * Immutable collection of [FieldInfo]s for a segment, indexed by field name and field number.
 */
public class FieldInfos(
    public val infos: List<FieldInfo>,
) : Iterable<FieldInfo> {
    private val byName: Map<String, FieldInfo> = infos.associateBy { it.name }
    private val byNumber: Map<Int, FieldInfo> = infos.associateBy { it.number }

    /** Number of fields in this segment. */
    public val size: Int get() = infos.size

    /** Returns the [FieldInfo] for [fieldName], or `null` if absent. */
    public fun fieldInfo(fieldName: String): FieldInfo? = byName[fieldName]

    /** Returns the [FieldInfo] for [fieldNumber], or `null` if absent. */
    public fun fieldInfo(fieldNumber: Int): FieldInfo? = byNumber[fieldNumber]

    override fun iterator(): Iterator<FieldInfo> = infos.iterator()

    /** Static constants and empty schema instance. */
    public companion object {
        /** Empty [FieldInfos]. */
        public val EMPTY: FieldInfos = FieldInfos(emptyList())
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
