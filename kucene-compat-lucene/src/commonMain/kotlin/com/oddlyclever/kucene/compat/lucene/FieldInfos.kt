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

    /** Returns `true` if this [IndexOptions] level includes all postings data required by [other]. */
    public fun subsumes(other: IndexOptions): Boolean {
        if (this == DocsAndCustomFreqs) return DocsAndFreqs.subsumes(other)
        if (other == DocsAndCustomFreqs) return subsumes(DocsAndFreqs)
        return this.ordinal >= other.ordinal
    }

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

    /**
     * The similarity score of [v1] and [v2], higher being closer, like Lucene's
     * `VectorSimilarityFunction.compare(float[], float[])`. Sums follow Lucene's scalar loops; Lucene fuses
     * multiply-adds on CPUs with fast FMA, so its result can differ in the last bit there.
     */
    public fun compare(v1: FloatArray, v2: FloatArray): Float {
        require(v1.size == v2.size) { "vector dimensions differ: ${v1.size}!=${v2.size}" }
        return when (this) {
            Euclidean -> 1f / (1f + floatSquareDistance(v1, v2))
            DotProduct -> maxOf((1 + floatDot(v1, v2)) / 2, 0f)
            Cosine -> maxOf((1 + floatCosine(v1, v2)) / 2, 0f)
            MaximumInnerProduct -> floatDot(v1, v2).let { if (it < 0) 1 / (1 + -1 * it) else it + 1 }
        }
    }

    /** The similarity score of [v1] and [v2], higher being closer, like Lucene's `VectorSimilarityFunction.compare(byte[], byte[])`. */
    public fun compare(v1: ByteArray, v2: ByteArray): Float {
        require(v1.size == v2.size) { "vector dimensions differ: ${v1.size}!=${v2.size}" }
        return when (this) {
            Euclidean -> {
                var sum = 0
                for (i in v1.indices) {
                    val d = v1[i] - v2[i]
                    sum += d * d
                }
                1f / (1f + sum)
            }
            DotProduct -> 0.5f + byteDot(v1, v2) / (v1.size * (1 shl 15)).toFloat()
            Cosine -> {
                var sum = 0
                var norm1 = 0
                var norm2 = 0
                for (i in v1.indices) {
                    val a = v1[i].toInt()
                    val b = v2[i].toInt()
                    sum += a * b
                    norm1 += a * a
                    norm2 += b * b
                }
                (1 + (sum / kotlin.math.sqrt(norm1.toDouble() * norm2.toDouble())).toFloat()) / 2
            }
            MaximumInnerProduct -> {
                val d = byteDot(v1, v2).toFloat()
                if (d < 0) 1f / (1f - d) else d + 1f
            }
        }
    }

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
    public var omitNorms: Boolean = false,
    public val storePayloads: Boolean = false,
    public val indexOptions: IndexOptions = IndexOptions.None,
    public val docValuesType: DocValuesType = DocValuesType.None,
    public val docValuesSkipIndex: DocValuesSkipIndexType = DocValuesSkipIndexType.None,
    public val docValuesGen: Long = -1,
    public var attributes: Map<String, String> = emptyMap(),
    public var pointDimensionCount: Int = 0,
    public var pointIndexDimensionCount: Int = 0,
    public var pointNumBytes: Int = 0,
    public val vectorDimension: Int = 0,
    public val vectorEncoding: VectorEncoding = VectorEncoding.Float32,
    public val vectorSimilarity: VectorSimilarityFunction = VectorSimilarityFunction.Euclidean,
    public val isSoftDeletesField: Boolean = false,
    public val isParentField: Boolean = false,
) {
    /** Whether the field has norms: it is indexed and does not omit them. */
    public val hasNorms: Boolean get() = indexOptions != IndexOptions.None && !omitNorms

    /** Returns [number], matching Lucene's `FieldInfo.getFieldNumber`. */
    public fun getFieldNumber(): Int = number

    /** Returns `true` if norms are omitted, matching Lucene's `FieldInfo.omitsNorms`. */
    public fun omitsNorms(): Boolean = omitNorms

    /** Marks this field as omitting norms when indexed. */
    public fun setOmitsNorms() {
        require(indexOptions != IndexOptions.None) { "cannot set omitNorms on non-indexed field '$name'" }
        omitNorms = true
    }

    /** Returns `true` if payloads are stored for this field. */
    public fun hasPayloads(): Boolean = storePayloads

    /** Returns `true` if term vectors are stored for this field. */
    public fun hasTermVectors(): Boolean = storeTermVectors

    /** Returns `true` if dense vectors are indexed for this field. */
    public fun hasVectorValues(): Boolean = vectorDimension > 0

    /** Returns `true` if indexed with [IndexOptions.DocsAndCustomFreqs]. */
    public fun isTermDocField(): Boolean = indexOptions == IndexOptions.DocsAndCustomFreqs

    /** Returns custom attribute [key], or `null` if absent. */
    public fun getAttribute(key: String): String? = attributes[key]

    /** Records custom attribute [key] -> [value], returning any prior value. */
    public fun putAttribute(key: String, value: String): String? {
        val updated = attributes.toMutableMap()
        val prev = updated.put(key, value)
        attributes = updated
        return prev
    }

    /** Sets and validates point dimensions for this field. */
    public fun setPointDimensions(dimensionCount: Int, indexDimensionCount: Int, numBytes: Int) {
        require(dimensionCount > 0) { "point dimension count must be > 0; got $dimensionCount for field=\"$name\"" }
        require(indexDimensionCount in 1..8) { "point index dimension count must be in 1..8; got $indexDimensionCount for field=\"$name\"" }
        require(indexDimensionCount <= dimensionCount) {
            "point index dimension count must be <= point dimension count ($dimensionCount); got $indexDimensionCount"
        }
        require(numBytes in 1..16) { "point numBytes must be in 1..16; got $numBytes for field=\"$name\"" }
        pointDimensionCount = dimensionCount
        pointIndexDimensionCount = indexDimensionCount
        pointNumBytes = numBytes
    }

    /** Validates consistency of indexing, doc-values, point, and vector options. */
    public fun checkConsistency() {
        require(number >= 0) { "illegal field number: $number for field '$name'" }
        if (indexOptions != IndexOptions.None) {
            require(indexOptions.subsumes(IndexOptions.DocsAndFreqsAndPositions) || !storePayloads) {
                "indexed field '$name' cannot have payloads without positions"
            }
        } else {
            require(!storeTermVectors) { "non-indexed field '$name' cannot store term vectors" }
            require(!storePayloads) { "non-indexed field '$name' cannot store payloads" }
            require(!omitNorms) { "non-indexed field '$name' cannot omit norms" }
        }
        require(docValuesGen == -1L || docValuesType != DocValuesType.None) {
            "field '$name' cannot have a docvalues update generation without having docvalues"
        }
        require(docValuesSkipIndex == DocValuesSkipIndexType.None || docValuesType != DocValuesType.None) {
            "field '$name' cannot have docValuesSkipIndex=$docValuesSkipIndex with NONE doc values"
        }
        require(!(isSoftDeletesField && isParentField)) {
            "field '$name' cannot be both soft-deletes and parent document field"
        }
    }
}

/** The fields of a segment, by name and by number. */
public class FieldInfos(fields: List<FieldInfo>) : Iterable<FieldInfo> {
    private val list = fields.toList()
    private val byName = list.associateBy { it.name }
    private val byNumber = list.associateBy { it.number }
    private val hasFreqFlag = list.any { it.indexOptions.hasFreqs }
    private val hasPostingsFlag = list.any { it.indexOptions != IndexOptions.None }
    private val hasProxFlag = list.any { it.indexOptions.hasPositions }
    private val hasPayloadsFlag = list.any { it.storePayloads }
    private val hasOffsetsFlag = list.any { it.indexOptions.hasOffsets }
    private val hasTermVectorsFlag = list.any { it.storeTermVectors }
    private val hasNormsFlag = list.any { it.hasNorms }
    private val hasDocValuesFlag = list.any { it.docValuesType != DocValuesType.None }
    private val hasPointValuesFlag = list.any { it.pointDimensionCount != 0 }
    private val hasVectorValuesFlag = list.any { it.vectorDimension != 0 }
    private val softDeletesFieldName = list.firstOrNull { it.isSoftDeletesField }?.name
    private val parentFieldName = list.firstOrNull { it.isParentField }?.name

    init {
        require(byName.size == list.size) { "duplicate field name in $list" }
        require(byNumber.size == list.size) { "duplicate field number in $list" }
        require(list.filter { it.isSoftDeletesField }.map { it.name }.distinct().size <= 1) {
            "multiple soft-deletes fields in $list"
        }
        require(list.filter { it.isParentField }.map { it.name }.distinct().size <= 1) {
            "multiple parent fields in $list"
        }
    }

    /** Number of fields. */
    public val size: Int get() = list.size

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

    /** Returns the soft-deletes field name if configured, or `null`. */
    public fun getSoftDeletesField(): String? = softDeletesFieldName

    /** Returns the parent document field name if configured, or `null`. */
    public fun getParentField(): String? = parentFieldName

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

private fun byteDot(a: ByteArray, b: ByteArray): Int {
    var total = 0
    for (i in a.indices) total += a[i] * b[i]
    return total
}

// Lucene's DefaultVectorUtilSupport loops, unrolled the same way so sums round alike.
private fun floatDot(a: FloatArray, b: FloatArray): Float {
    var res = 0f
    var i = 0
    if (a.size > 32) {
        var acc1 = 0f
        var acc2 = 0f
        var acc3 = 0f
        var acc4 = 0f
        val upper = a.size and 3.inv()
        while (i < upper) {
            acc1 += a[i] * b[i]
            acc2 += a[i + 1] * b[i + 1]
            acc3 += a[i + 2] * b[i + 2]
            acc4 += a[i + 3] * b[i + 3]
            i += 4
        }
        res += acc1 + acc2 + acc3 + acc4
    }
    while (i < a.size) {
        res += a[i] * b[i]
        i++
    }
    return res
}

private fun floatCosine(a: FloatArray, b: FloatArray): Float {
    var sum = 0f
    var norm1 = 0f
    var norm2 = 0f
    var i = 0
    if (a.size > 32) {
        var sum1 = 0f
        var sum2 = 0f
        var n11 = 0f
        var n12 = 0f
        var n21 = 0f
        var n22 = 0f
        val upper = a.size and 1.inv()
        while (i < upper) {
            sum1 += a[i] * b[i]; n11 += a[i] * a[i]; n21 += b[i] * b[i]
            sum2 += a[i + 1] * b[i + 1]; n12 += a[i + 1] * a[i + 1]; n22 += b[i + 1] * b[i + 1]
            i += 2
        }
        sum += sum1 + sum2
        norm1 += n11 + n12
        norm2 += n21 + n22
    }
    while (i < a.size) {
        sum += a[i] * b[i]; norm1 += a[i] * a[i]; norm2 += b[i] * b[i]
        i++
    }
    return (sum / kotlin.math.sqrt(norm1.toDouble() * norm2.toDouble())).toFloat()
}

private fun floatSquareDistance(a: FloatArray, b: FloatArray): Float {
    var res = 0f
    var i = 0
    if (a.size > 32) {
        var acc1 = 0f
        var acc2 = 0f
        var acc3 = 0f
        var acc4 = 0f
        val upper = a.size and 3.inv()
        while (i < upper) {
            val d1 = a[i] - b[i]; acc1 += d1 * d1
            val d2 = a[i + 1] - b[i + 1]; acc2 += d2 * d2
            val d3 = a[i + 2] - b[i + 2]; acc3 += d3 * d3
            val d4 = a[i + 3] - b[i + 3]; acc4 += d4 * d4
            i += 4
        }
        res += acc1 + acc2 + acc3 + acc4
    }
    while (i < a.size) {
        val d = a[i] - b[i]
        res += d * d
        i++
    }
    return res
}
