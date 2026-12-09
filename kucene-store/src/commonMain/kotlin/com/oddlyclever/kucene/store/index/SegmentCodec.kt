package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.Directory

/**
 * Metadata describing a single immutable segment on disk or in a [Directory].
 */
public data class SegmentInfo(
    public val name: String,
    public val id: ByteArray,
    public val maxDoc: Int,
    public val codecName: String,
    public val files: Set<String> = emptySet(),
    public val diagnostics: Map<String, String> = emptyMap(),
    public val attributes: Map<String, String> = emptyMap(),
    public val useCompoundFile: Boolean = false,
    public val hasBlocks: Boolean = false,
) {
    init {
        require(name.isNotEmpty()) { "Segment name must not be empty" }
        require(id.size == ID_LENGTH) { "Segment id must be $ID_LENGTH bytes, got ${id.size}" }
        require(maxDoc >= 0) { "maxDoc must be non-negative: $maxDoc" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SegmentInfo) return false
        return name == other.name &&
            id.contentEquals(other.id) &&
            maxDoc == other.maxDoc &&
            codecName == other.codecName &&
            files == other.files &&
            diagnostics == other.diagnostics &&
            attributes == other.attributes &&
            useCompoundFile == other.useCompoundFile &&
            hasBlocks == other.hasBlocks
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + id.contentHashCode()
        result = 31 * result + maxDoc
        result = 31 * result + codecName.hashCode()
        result = 31 * result + files.hashCode()
        result = 31 * result + diagnostics.hashCode()
        result = 31 * result + attributes.hashCode()
        result = 31 * result + useCompoundFile.hashCode()
        result = 31 * result + hasBlocks.hashCode()
        return result
    }

    public companion object {
        /** Length of a Lucene-compatible segment ID in bytes. */
        public const val ID_LENGTH: Int = 16
    }
}

/**
 * Postings for a single `(field, term)` inside a flushed segment.
 */
public class SegmentTermPosting(
    public val docId: Int,
    public val freq: Int,
    public val positions: IntArray = IntArray(0),
    public val startOffsets: IntArray = IntArray(0),
    public val endOffsets: IntArray = IntArray(0),
)

/**
 * Complete flushed segment payload handed to a [SegmentCodec.writeSegment] implementation.
 */
public class SegmentWriteData(
    public val segmentInfo: SegmentInfo,
    public val fieldInfos: FieldInfos,
    public val termsByField: Map<String, Map<String, List<SegmentTermPosting>>>,
    public val normsByField: Map<String, LongArray>,
    public val storedDocuments: List<StoredDocument>,
    public val vectorsByField: Map<String, List<Pair<Int, FloatArray>>> = emptyMap(),
)

/**
 * Pluggable segment reader/writer contract implemented by Lucene major codecs and Kucene's native
 * format.
 */
public interface SegmentCodec {
    /** Unique codec name stored in segment metadata (e.g. `Lucene104`, `Lucene912`, `KuceneNative1`). */
    public val name: String

    /** Writes [data] as an immutable segment into [directory], returning the finalized [SegmentInfo]. */
    public fun writeSegment(directory: Directory, data: SegmentWriteData): SegmentInfo

    /** Opens an immutable [LeafReader] for [segmentInfo] inside [directory]. */
    public fun openReader(directory: Directory, segmentInfo: SegmentInfo, liveDocs: Bits? = null): LeafReader
}
