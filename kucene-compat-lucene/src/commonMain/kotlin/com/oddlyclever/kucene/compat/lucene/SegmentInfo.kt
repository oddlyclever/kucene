package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import kotlin.random.Random

/** A Lucene release version, as index files record it: `major.minor.bugfix`. */
public data class LuceneVersion(
    public val major: Int,
    public val minor: Int,
    public val bugfix: Int,
) : Comparable<LuceneVersion> {
    override fun compareTo(other: LuceneVersion): Int =
        compareValuesBy(this, other, LuceneVersion::major, LuceneVersion::minor, LuceneVersion::bugfix)

    override fun toString(): String = "$major.$minor.$bugfix"

    public companion object {
        /** The Lucene 9 release whose codec the Lucene 9 storage module writes. */
        public val LUCENE_9_12_0: LuceneVersion = LuceneVersion(9, 12, 0)

        /** The Lucene 10 release whose codec the Lucene 10 storage module writes. */
        public val LUCENE_10_6_0: LuceneVersion = LuceneVersion(10, 6, 0)

        internal fun readVInts(input: DataInput): LuceneVersion =
            LuceneVersion(input.readVInt(), input.readVInt(), input.readVInt())

        internal fun readInts(input: DataInput): LuceneVersion =
            LuceneVersion(input.readInt(), input.readInt(), input.readInt())
    }
}

/**
 * Per-segment metadata from a segment's `.si` file: which Lucene version wrote it, how many documents it
 * holds, whether its files are packed into a compound file, and which files it owns.
 *
 * @property name the segment name, such as `_0`, which prefixes every file the segment owns.
 * @property id the segment's random 16-byte id, which every per-segment file header repeats.
 * @property version the Lucene version that wrote the segment.
 * @property minVersion the oldest Lucene version that contributed documents, through merges.
 * @property codecName the codec that encoded the segment, as recorded in `segments_N`.
 * @property indexSort the fields the segment's documents are sorted by, or null when they are in
 * insertion order. Only Lucene's built-in sort field providers are supported.
 */
public data class SegmentInfo(
    public val name: String,
    public val id: ByteArray,
    public val version: LuceneVersion,
    public val minVersion: LuceneVersion?,
    public val maxDoc: Int,
    public val isCompoundFile: Boolean,
    public val hasBlocks: Boolean = false,
    public var diagnostics: Map<String, String> = emptyMap(),
    public var files: Set<String> = emptySet(),
    public var attributes: Map<String, String> = emptyMap(),
    public var codecName: String = "",
    public val indexSort: List<IndexSortField>? = null,
) {
    init {
        require(id.size == CodecUtil.ID_LENGTH) { "Segment id must be ${CodecUtil.ID_LENGTH} bytes" }
        require(maxDoc >= 0) { "maxDoc must be non-negative" }
    }

    /** Appends [moreDiagnostics] to [diagnostics], matching Lucene's `SegmentInfo.addDiagnostics`. */
    public fun addDiagnostics(moreDiagnostics: Map<String, String>) {
        diagnostics = diagnostics + moreDiagnostics
    }

    /** Records [file] as owned by this segment, matching Lucene's `SegmentInfo.addFile`. */
    public fun addFile(file: String) {
        files = files + file
    }

    /** Records [moreFiles] as owned by this segment, matching Lucene's `SegmentInfo.addFiles`. */
    public fun addFiles(moreFiles: Collection<String>) {
        files = files + moreFiles
    }

    /** Returns the custom attribute for [key], or `null` if absent, matching Lucene's `SegmentInfo.getAttribute`. */
    public fun getAttribute(key: String): String? = attributes[key]

    /** Stores custom attribute [key] -> [value], returning the previous value, matching `SegmentInfo.putAttribute`. */
    public fun putAttribute(key: String, value: String): String? {
        val updated = attributes.toMutableMap()
        val prev = updated.put(key, value)
        attributes = updated
        return prev
    }

    /** Returns [codecName], matching Lucene's `SegmentInfo.getCodec` (as codec name). */
    public fun getCodec(): String = codecName

    /** Sets [codecName], matching Lucene's `SegmentInfo.setCodec` (when unassigned or updated). */
    public fun setCodec(codec: String) {
        codecName = codec
    }

    override fun equals(other: Any?): Boolean =
        other is SegmentInfo && name == other.name && id.contentEquals(other.id) && version == other.version &&
            minVersion == other.minVersion && maxDoc == other.maxDoc && isCompoundFile == other.isCompoundFile &&
            hasBlocks == other.hasBlocks && diagnostics == other.diagnostics && files == other.files &&
            attributes == other.attributes && codecName == other.codecName && indexSort == other.indexSort

    override fun hashCode(): Int = 31 * name.hashCode() + id.contentHashCode()
}

/** Index file naming shared by every Lucene format: segment-prefixed files and generation suffixes. */
public object IndexFileNames {
    /** Base name of the commit file, `segments_N`. */
    public const val SEGMENTS: String = "segments"

    /** Base name of a commit file that has been written but not yet made visible. */
    public const val PENDING_SEGMENTS: String = "pending_segments"

    /**
     * Returns `base_gen.ext` with the generation in base 36, `base.ext` for generation 0, or null for
     * generation -1, as Lucene names generational files.
     */
    public fun fileNameFromGeneration(base: String, ext: String, generation: Long): String? = when {
        generation == -1L -> null
        generation == 0L -> segmentFileName(base, "", ext)
        else -> buildString {
            append(base).append('_').append(generation.toString(36))
            if (ext.isNotEmpty()) append('.').append(ext)
        }
    }

    /** Returns `segment_suffix.ext`, or `segment.ext` when [suffix] is empty. */
    public fun segmentFileName(segmentName: String, suffix: String, ext: String): String = buildString {
        append(segmentName)
        if (suffix.isNotEmpty()) append('_').append(suffix)
        if (ext.isNotEmpty()) append('.').append(ext)
    }

    /**
     * Returns `true` if [fileName] ends with `.$ext`, matching Lucene's
     * `IndexFileNames.matchesExtension`.
     */
    public fun matchesExtension(fileName: String, ext: String): Boolean =
        fileName.endsWith(".$ext")

    /** Returns the segment name a file belongs to: everything before its first `.` or second `_`. */
    public fun parseSegmentName(fileName: String): String {
        var idx = fileName.indexOf('_', 1)
        if (idx == -1) idx = fileName.indexOf('.')
        return if (idx == -1) fileName else fileName.substring(0, idx)
    }

    /**
     * Strips the leading segment name prefix from [fileName], matching Lucene's
     * `IndexFileNames.stripSegmentName`.
     */
    public fun stripSegmentName(fileName: String): String {
        var idx = fileName.indexOf('_', 1)
        if (idx == -1) idx = fileName.indexOf('.')
        return if (idx == -1) fileName else fileName.substring(idx)
    }

    /**
     * Removes the extension starting at the first `.`, or returns [fileName] unchanged, matching
     * Lucene's `IndexFileNames.stripExtension`.
     */
    public fun stripExtension(fileName: String): String {
        val idx = fileName.indexOf('.')
        return if (idx == -1) fileName else fileName.substring(0, idx)
    }

    /**
     * Returns the extension after the first `.` in [fileName], or `null` when absent, matching
     * Lucene's `IndexFileNames.getExtension`.
     */
    public fun getExtension(fileName: String): String? {
        val idx = fileName.indexOf('.')
        return if (idx == -1) null else fileName.substring(idx + 1)
    }

    /**
     * Parses the base-36 generation component from a segment file name, or `0L` if none is encoded,
     * matching Lucene's `IndexFileNames.parseGeneration`.
     */
    public fun parseGeneration(fileName: String): Long {
        require(fileName.startsWith("_")) { "Expected segment file name starting with '_', got: $fileName" }
        val parts = stripExtension(fileName).substring(1).split('_')
        return if (parts.size == 2 || parts.size == 4) {
            parts[1].toLong(36)
        } else {
            0L
        }
    }

    /** Returns a fresh random 16-byte id for a segment, commit or object. */
    public fun randomId(random: Random = Random.Default): ByteArray = random.nextBytes(CodecUtil.ID_LENGTH)
}

/**
 * The `.si` segment info format used by Lucene 9.x and 10.x, byte-compatible with Lucene's
 * `Lucene99SegmentInfoFormat` (codec name `Lucene90SegmentInfo`).
 */
public object Lucene99SegmentInfoFormat {
    /** File extension of a segment info file. */
    public const val SI_EXTENSION: String = "si"

    internal const val CODEC_NAME = "Lucene90SegmentInfo"
    internal const val VERSION_START = 0
    internal const val VERSION_CURRENT = VERSION_START

    /**
     * Reads the `.si` file of [segmentName], checking its header id against [segmentId] and its footer
     * checksum.
     *
     * @throws CorruptIndexException if the file is damaged, or its index sort uses a sort field provider
     * other than Lucene's built-in ones.
     */
    public fun read(dir: Directory, segmentName: String, segmentId: ByteArray): SegmentInfo {
        val fileName = IndexFileNames.segmentFileName(segmentName, "", SI_EXTENSION)
        dir.openChecksumInput(fileName).use { input ->
            CodecUtil.checkIndexHeader(input, CODEC_NAME, VERSION_START, VERSION_CURRENT, segmentId, "")
            val version = LuceneVersion.readInts(input)
            val minVersion = when (val marker = input.readByte().toInt()) {
                0 -> null
                1 -> LuceneVersion.readInts(input)
                else -> throw CorruptIndexException("Illegal boolean value $marker in $fileName")
            }
            val maxDoc = input.readInt()
            if (maxDoc < 0) throw CorruptIndexException("invalid docCount: $maxDoc in $fileName")
            val isCompoundFile = input.readByte() == YES
            val hasBlocks = input.readByte() == YES
            val diagnostics = input.readMapOfStrings()
            val files = input.readSetOfStrings()
            val attributes = input.readMapOfStrings()
            val numSortFields = input.readVInt()
            if (numSortFields < 0) throw CorruptIndexException("invalid index sort field count: $numSortFields in $fileName")
            val indexSort = if (numSortFields > 0) List(numSortFields) { IndexSortField.read(input) } else null
            CodecUtil.checkFooter(input)
            return SegmentInfo(
                segmentName, segmentId.copyOf(), version, minVersion, maxDoc, isCompoundFile, hasBlocks, diagnostics, files, attributes,
                indexSort = indexSort,
            )
        }
    }

    /**
     * Writes [info] to its `.si` file and returns the file name. The returned name must be among the
     * segment's files: callers add it to [SegmentInfo.files] before writing, as Lucene does.
     *
     * @throws IllegalArgumentException if the version is older than 7.0, a listed file belongs to
     * another segment, or an index sort field has a missing value its type cannot record.
     */
    public fun write(dir: Directory, info: SegmentInfo): String {
        require(info.version.major >= 7) { "invalid major version: should be >= 7 but got: ${info.version.major}" }
        val fileName = IndexFileNames.segmentFileName(info.name, "", SI_EXTENSION)
        for (file in info.files) {
            require(IndexFileNames.parseSegmentName(file) == info.name) { "invalid files: expected segment=${info.name}, got=$file" }
        }
        dir.createOutput(fileName).use { out ->
            CodecUtil.writeIndexHeader(out, CODEC_NAME, VERSION_CURRENT, info.id, "")
            out.writeInt(info.version.major)
            out.writeInt(info.version.minor)
            out.writeInt(info.version.bugfix)
            val minVersion = info.minVersion
            if (minVersion != null) {
                out.writeByte(1)
                out.writeInt(minVersion.major)
                out.writeInt(minVersion.minor)
                out.writeInt(minVersion.bugfix)
            } else {
                out.writeByte(0)
            }
            out.writeInt(info.maxDoc)
            out.writeByte(if (info.isCompoundFile) YES else NO)
            out.writeByte(if (info.hasBlocks) YES else NO)
            out.writeMapOfStrings(info.diagnostics)
            out.writeSetOfStrings(info.files)
            out.writeMapOfStrings(info.attributes)
            val sort = info.indexSort.orEmpty()
            out.writeVInt(sort.size)
            for (field in sort) IndexSortField.write(out, field)
            CodecUtil.writeFooter(out)
        }
        return fileName
    }

    private const val YES: Byte = 1
    private const val NO: Byte = -1
}
