package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory

/** What a field's postings record, with the byte each value has in Lucene's `.fnm` file. */
public enum class IndexOptions(internal val code: Byte) {
    /** Not indexed. */
    None(0),

    /** Doc ids only. */
    Docs(1),

    /** Doc ids and term frequencies. */
    DocsAndFreqs(2),

    /** Doc ids, frequencies and positions. */
    DocsAndFreqsAndPositions(3),

    /** Doc ids, frequencies, positions and character offsets. */
    DocsAndFreqsAndPositionsAndOffsets(4),

    /** Doc ids and caller-supplied frequencies; Lucene 10 only. */
    DocsAndCustomFreqs(5),
    ;

    /** Whether postings record term frequencies (custom frequencies count). */
    public val hasFreqs: Boolean get() = this != None && this != Docs

    /** Whether postings record positions. */
    public val hasPositions: Boolean get() = this == DocsAndFreqsAndPositions || this == DocsAndFreqsAndPositionsAndOffsets

    /** Whether postings record character offsets. */
    public val hasOffsets: Boolean get() = this == DocsAndFreqsAndPositionsAndOffsets

    internal companion object {
        fun fromCode(code: Byte): IndexOptions =
            entries.firstOrNull { it.code == code } ?: throw CorruptIndexException("invalid IndexOptions byte: $code")
    }
}

/** A field's doc-values type, with its byte in Lucene's `.fnm` file. */
public enum class DocValuesType(internal val code: Byte) {
    None(0),
    Numeric(1),
    Binary(2),
    Sorted(3),
    SortedSet(4),
    SortedNumeric(5),
    ;

    internal companion object {
        fun fromCode(code: Byte): DocValuesType =
            entries.firstOrNull { it.code == code } ?: throw CorruptIndexException("invalid docvalues byte: $code")
    }
}

/** Whether a field's doc values carry a skip index (Lucene 10), with its byte in the `.fnm` file. */
public enum class DocValuesSkipIndexType(internal val code: Byte) {
    None(0),
    Range(1),
    ;

    internal companion object {
        fun fromCode(code: Byte): DocValuesSkipIndexType =
            entries.firstOrNull { it.code == code } ?: throw CorruptIndexException("invalid docvaluesskipindex byte: $code")
    }
}

/** How vector components are stored, with its byte in the `.fnm` file. */
public enum class VectorEncoding(internal val code: Byte) {
    Byte(0),
    Float32(1),
    Float16(2),
    ;

    internal companion object {
        fun fromCode(code: kotlin.Byte): VectorEncoding =
            entries.firstOrNull { it.code == code } ?: throw CorruptIndexException("invalid vector encoding: $code")
    }
}

/** The similarity a vector field is searched with, with its byte in the `.fnm` file. */
public enum class VectorSimilarityFunction(internal val code: Byte) {
    Euclidean(0),
    DotProduct(1),
    Cosine(2),
    MaximumInnerProduct(3),
    ;

    internal companion object {
        fun fromCode(code: Byte): VectorSimilarityFunction =
            entries.firstOrNull { it.code == code } ?: throw CorruptIndexException("invalid distance function: $code")
    }
}

/** Everything a segment records about one field: how it is indexed, its doc values, points and vectors. */
public data class FieldInfo(
    public val name: String,
    public val number: Int,
    public val storeTermVectors: Boolean = false,
    public val omitNorms: Boolean = false,
    public val storePayloads: Boolean = false,
    public val indexOptions: IndexOptions = IndexOptions.None,
    public val docValuesType: DocValuesType = DocValuesType.None,
    public val docValuesSkipIndex: DocValuesSkipIndexType = DocValuesSkipIndexType.None,
    public val docValuesGen: Long = -1,
    public val attributes: Map<String, String> = emptyMap(),
    public val pointDimensionCount: Int = 0,
    public val pointIndexDimensionCount: Int = 0,
    public val pointNumBytes: Int = 0,
    public val vectorDimension: Int = 0,
    public val vectorEncoding: VectorEncoding = VectorEncoding.Float32,
    public val vectorSimilarity: VectorSimilarityFunction = VectorSimilarityFunction.Euclidean,
    public val isSoftDeletesField: Boolean = false,
    public val isParentField: Boolean = false,
) {
    /** Whether the field has norms: it is indexed and does not omit them. */
    public val hasNorms: Boolean get() = indexOptions != IndexOptions.None && !omitNorms
}

/** The fields of a segment, by name and by number. */
public class FieldInfos(fields: List<FieldInfo>) : Iterable<FieldInfo> {
    private val list = fields.toList()
    private val byName = list.associateBy { it.name }
    private val byNumber = list.associateBy { it.number }

    init {
        require(byName.size == list.size) { "duplicate field name in $list" }
        require(byNumber.size == list.size) { "duplicate field number in $list" }
    }

    /** Number of fields. */
    public val size: Int get() = list.size

    /** Returns the field named [name], or null. */
    public operator fun get(name: String): FieldInfo? = byName[name]

    /** Returns the field numbered [number], or null. */
    public fun byNumber(number: Int): FieldInfo? = byNumber[number]

    override fun iterator(): Iterator<FieldInfo> = list.iterator()
}

/**
 * The `.fnm` field infos format used by Lucene 9.x and 10.x, byte-compatible with Lucene's
 * `Lucene94FieldInfosFormat`.
 *
 * Lucene 9.12 writes [FORMAT_PARENT_FIELD]; Lucene 10 writes [FORMAT_DOCVALUE_SKIPPER], which adds a
 * doc-values skip-index byte per field. A storage module passes the format of the line it targets.
 */
public object Lucene94FieldInfosFormat {
    /** File extension of a field infos file. */
    public const val EXTENSION: String = "fnm"

    internal const val CODEC_NAME = "Lucene94FieldInfos"

    /** The format Lucene 9.0 through 9.9 wrote. */
    public const val FORMAT_START: Int = 0

    /** The format Lucene 9.10 through 9.12 writes, adding the parent-field flag. */
    public const val FORMAT_PARENT_FIELD: Int = 1

    /** The format Lucene 10 writes, adding the doc-values skip index. */
    public const val FORMAT_DOCVALUE_SKIPPER: Int = 2

    private const val STORE_TERMVECTOR = 0x1
    private const val OMIT_NORMS = 0x2
    private const val STORE_PAYLOADS = 0x4
    private const val SOFT_DELETES_FIELD = 0x8
    private const val PARENT_FIELD = 0x10
    private const val DOCVALUES_SKIPPER = 0x20

    /**
     * Reads the field infos of [segment] (with [segmentSuffix] for a generation's update file).
     *
     * @throws CorruptIndexException if the file is damaged or holds bits its format does not allow.
     */
    public fun read(dir: Directory, segment: SegmentInfo, segmentSuffix: String = ""): FieldInfos {
        val fileName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, EXTENSION)
        dir.openChecksumInput(fileName).use { input ->
            val format = CodecUtil.checkIndexHeader(input, CODEC_NAME, FORMAT_START, FORMAT_DOCVALUE_SKIPPER, segment.id, segmentSuffix)
            val size = input.readVInt()
            val fields = ArrayList<FieldInfo>(size)
            repeat(size) {
                val name = input.readString()
                val number = input.readVInt()
                if (number < 0) throw CorruptIndexException("invalid field number for field: $name, fieldNumber=$number")
                val bits = input.readByte().toInt() and 0xFF
                if (bits and 0xC0 != 0) throw CorruptIndexException("unused bits are set \"${bits.toString(2)}\"")
                if (format < FORMAT_PARENT_FIELD && bits and 0xF0 != 0) {
                    throw CorruptIndexException("parent field bit is set but shouldn't \"${bits.toString(2)}\"")
                }
                if (format < FORMAT_DOCVALUE_SKIPPER && bits and DOCVALUES_SKIPPER != 0) {
                    throw CorruptIndexException("doc values skipper bit is set but shouldn't \"${bits.toString(2)}\"")
                }
                val indexOptions = IndexOptions.fromCode(input.readByte())
                val docValuesType = DocValuesType.fromCode(input.readByte())
                val skipIndex = if (format >= FORMAT_DOCVALUE_SKIPPER) {
                    DocValuesSkipIndexType.fromCode(input.readByte())
                } else {
                    DocValuesSkipIndexType.None
                }
                val dvGen = input.readLong()
                val attributes = input.readMapOfStrings()
                val pointDims = input.readVInt()
                var pointIndexDims = pointDims
                var pointNumBytes = 0
                if (pointDims != 0) {
                    pointIndexDims = input.readVInt()
                    pointNumBytes = input.readVInt()
                }
                val vectorDimension = input.readVInt()
                val vectorEncoding = VectorEncoding.fromCode(input.readByte())
                val similarity = VectorSimilarityFunction.fromCode(input.readByte())
                fields += FieldInfo(
                    name, number,
                    storeTermVectors = bits and STORE_TERMVECTOR != 0,
                    omitNorms = bits and OMIT_NORMS != 0,
                    storePayloads = bits and STORE_PAYLOADS != 0,
                    indexOptions = indexOptions,
                    docValuesType = docValuesType,
                    docValuesSkipIndex = skipIndex,
                    docValuesGen = dvGen,
                    attributes = attributes,
                    pointDimensionCount = pointDims,
                    pointIndexDimensionCount = pointIndexDims,
                    pointNumBytes = pointNumBytes,
                    vectorDimension = vectorDimension,
                    vectorEncoding = vectorEncoding,
                    vectorSimilarity = similarity,
                    isSoftDeletesField = bits and SOFT_DELETES_FIELD != 0,
                    isParentField = format >= FORMAT_PARENT_FIELD && bits and PARENT_FIELD != 0,
                )
            }
            CodecUtil.checkFooter(input)
            return FieldInfos(fields)
        }
    }

    /**
     * Writes [infos] for [segment] in [format] and returns the file name.
     *
     * @throws IllegalArgumentException if a field uses something [format] cannot record, such as a
     * doc-values skip index before [FORMAT_DOCVALUE_SKIPPER].
     */
    public fun write(dir: Directory, segment: SegmentInfo, infos: FieldInfos, format: Int, segmentSuffix: String = ""): String {
        require(format in FORMAT_START..FORMAT_DOCVALUE_SKIPPER) { "Unsupported field infos format $format" }
        val fileName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, EXTENSION)
        dir.createOutput(fileName).use { out ->
            CodecUtil.writeIndexHeader(out, CODEC_NAME, format, segment.id, segmentSuffix)
            out.writeVInt(infos.size)
            for (fi in infos) {
                require(format >= FORMAT_PARENT_FIELD || !fi.isParentField) { "Field ${fi.name}: parent fields need format $FORMAT_PARENT_FIELD" }
                require(format >= FORMAT_DOCVALUE_SKIPPER || fi.docValuesSkipIndex == DocValuesSkipIndexType.None) {
                    "Field ${fi.name}: doc-values skip indexes need format $FORMAT_DOCVALUE_SKIPPER"
                }
                out.writeString(fi.name)
                out.writeVInt(fi.number)
                var bits = 0
                if (fi.storeTermVectors) bits = bits or STORE_TERMVECTOR
                if (fi.omitNorms) bits = bits or OMIT_NORMS
                if (fi.storePayloads) bits = bits or STORE_PAYLOADS
                if (fi.isSoftDeletesField) bits = bits or SOFT_DELETES_FIELD
                if (fi.isParentField) bits = bits or PARENT_FIELD
                out.writeByte(bits.toByte())
                out.writeByte(fi.indexOptions.code)
                out.writeByte(fi.docValuesType.code)
                if (format >= FORMAT_DOCVALUE_SKIPPER) out.writeByte(fi.docValuesSkipIndex.code)
                out.writeLong(fi.docValuesGen)
                out.writeMapOfStrings(fi.attributes)
                out.writeVInt(fi.pointDimensionCount)
                if (fi.pointDimensionCount != 0) {
                    out.writeVInt(fi.pointIndexDimensionCount)
                    out.writeVInt(fi.pointNumBytes)
                }
                out.writeVInt(fi.vectorDimension)
                out.writeByte(fi.vectorEncoding.code)
                out.writeByte(fi.vectorSimilarity.code)
            }
            CodecUtil.writeFooter(out)
        }
        return fileName
    }
}
