package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ChecksumIndexInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.FileNotFoundStoreException
import com.oddlyclever.kucene.store.InfoStream

/**
 * One segment's entry in a commit: its [info] plus the per-commit state that changes without rewriting
 * the segment, namely deletions and doc-values and field-infos update generations.
 *
 * A generation of -1 means "none": no deletions file, no field-infos update, no doc-values update.
 *
 * @property id the per-commit id Lucene records since 8.6, or null if none.
 * @property docValuesOverlays per field number, the base generation followed by the delta generations
 * (newest first) of incremental doc-values updates; only written by the Lucene 10.6 commit format.
 */
public class SegmentCommitInfo(
    public val info: SegmentInfo,
    public val delCount: Int = 0,
    public val softDelCount: Int = 0,
    public val delGen: Long = -1,
    public val fieldInfosGen: Long = -1,
    public val docValuesGen: Long = -1,
    public val id: ByteArray? = null,
    public val fieldInfosFiles: Set<String> = emptySet(),
    public val docValuesUpdatesFiles: Map<Int, Set<String>> = emptyMap(),
    public val docValuesOverlays: Map<Int, LongArray> = emptyMap(),
) {
    init {
        require(delCount in 0..info.maxDoc) { "invalid delCount $delCount for maxDoc ${info.maxDoc}" }
        require(softDelCount in 0..info.maxDoc && delCount + softDelCount <= info.maxDoc) {
            "invalid softDelCount $softDelCount for maxDoc ${info.maxDoc}"
        }
        require(id == null || id.size == CodecUtil.ID_LENGTH) { "Commit id must be ${CodecUtil.ID_LENGTH} bytes" }
    }

    /** Returns `true` if this segment carries a live-docs deletion file (`delGen != -1`). */
    public fun hasDeletions(): Boolean = delGen != -1L

    /** Returns `true` if this segment carries updated field infos (`fieldInfosGen != -1`). */
    public fun hasFieldUpdates(): Boolean = fieldInfosGen != -1L

    /** Returns the next live-docs generation number to write. */
    public fun getNextDelGen(): Long = if (delGen == -1L) 1L else delGen + 1L

    /** Returns the next field-infos update generation number to write. */
    public fun getNextFieldInfosGen(): Long = if (fieldInfosGen == -1L) 1L else fieldInfosGen + 1L

    /** Returns the next doc-values update generation number to write. */
    public fun getNextDocValuesGen(): Long = if (docValuesGen == -1L) 1L else docValuesGen + 1L

    /** Returns every file currently referenced by this segment commit (base, live docs, updates). */
    public fun files(): Set<String> {
        val all = LinkedHashSet<String>(info.files)
        if (hasDeletions()) {
            IndexFileNames.fileNameFromGeneration(info.name, Lucene90LiveDocsFormat.EXTENSION, delGen)?.let { all.add(it) }
        }
        all.addAll(fieldInfosFiles)
        for (updateSet in docValuesUpdatesFiles.values) {
            all.addAll(updateSet)
        }
        return all
    }

    /** Returns total byte length of all [files] in [dir]. */
    public fun sizeInBytes(dir: Directory): Long {
        var total = 0L
        for (f in files()) {
            total += dir.fileLength(f)
        }
        return total
    }
}

/**
 * Reads the `.si` file of a segment once its codec is known. Each storage module supplies one that maps
 * the codec names it supports to their segment info format and rejects the rest.
 */
public fun interface SegmentInfoReader {
    /** Reads the segment info of [segmentName], written by the codec named [codecName]. */
    public fun read(dir: Directory, codecName: String, segmentName: String, segmentId: ByteArray): SegmentInfo
}

/**
 * A commit point: the list of segments in the index at one generation, read from and written to
 * `segments_N`, byte-compatible with Lucene's `SegmentInfos`.
 *
 * The file layout depends on [format]: [VERSION_86] is what Lucene 9.x writes and reads, and
 * [VERSION_10_6] adds per-field doc-values overlays and can only be read by Lucene 10.6 and later.
 * A storage module writes the format of the Lucene line it targets.
 *
 * Committing is two-phase, as in Lucene: [prepareCommit] writes and syncs `pending_segments_N`, and
 * [finishCommit] renames it to `segments_N` and syncs the directory, so a crash never leaves a
 * half-written commit visible to readers.
 */
public class SegmentInfos(
    /** Major Lucene version the index was created with; it never changes over the index's life. */
    public val indexCreatedVersionMajor: Int,
) : Iterable<SegmentCommitInfo> {
    /** Segments in this commit, in order. */
    public val segments: MutableList<SegmentCommitInfo> = mutableListOf()

    /** Opaque user data stored with the commit. */
    public var userData: Map<String, String> = emptyMap()

    /** Counts changes to the index; incremented on every commit that changes it. */
    public var version: Long = 0

    /** Counter used to name new segments (`_0`, `_1`, ... in base 36). */
    public var counter: Long = 0

    /** Generation of the last commit read or written, or -1 if none. */
    public var generation: Long = -1
        private set

    private var lastGenerationValue: Long = -1L

    /** The Lucene version that wrote this commit, when it was read from a file. */
    public var luceneVersion: LuceneVersion? = null
        private set

    private var minSegmentLuceneVersionValue: LuceneVersion? = null

    /** The commit's random id from its header, when it was read from a file. */
    public var id: ByteArray? = null
        private set

    private var pendingGeneration: Long = -1

    /** File name of the commit this instance was last read from or committed as, or null if none. */
    public val segmentsFileName: String?
        get() = IndexFileNames.fileNameFromGeneration(IndexFileNames.SEGMENTS, "", lastGenerationValue)

    /** Total documents across all segments, deleted ones included. */
    public val totalMaxDoc: Long get() = segments.sumOf { it.info.maxDoc.toLong() }

    /** Number of segments in this commit. */
    public fun size(): Int = segments.size

    /** The segment at [i], as Lucene's `SegmentInfos.info(int)`. */
    public fun info(i: Int): SegmentCommitInfo = segments[i]

    /** Appends [sci] to this commit's segment list. */
    public fun add(sci: SegmentCommitInfo) {
        segments.add(sci)
    }

    /** Appends every [SegmentCommitInfo] in [scis] to this commit. */
    public fun addAll(scis: Iterable<SegmentCommitInfo>) {
        segments.addAll(scis)
    }

    /** Removes [sci] from this commit, returning `true` if present. */
    public fun remove(sci: SegmentCommitInfo): Boolean = segments.remove(sci)

    /** Removes all segments from this commit. */
    public fun clear() {
        segments.clear()
    }

    /** Returns an immutable snapshot list of [segments]. */
    public fun asList(): List<SegmentCommitInfo> = segments.toList()

    /** Records an index mutation by incrementing [version]. */
    public fun changed() {
        version++
    }

    override fun iterator(): Iterator<SegmentCommitInfo> = segments.iterator()

    /**
     * Returns every file referenced by segments in this commit, optionally including
     * [segmentsFileName] when [includeSegmentsFile] is `true`.
     */
    public fun files(includeSegmentsFile: Boolean): Collection<String> {
        val result = LinkedHashSet<String>()
        if (includeSegmentsFile) {
            segmentsFileName?.let { result.add(it) }
        }
        for (sci in segments) {
            result.addAll(sci.files())
        }
        return result
    }

    /** Returns the Lucene version that wrote this commit, or `null` if uncommitted. */
    public fun getCommitLuceneVersion(): LuceneVersion? = luceneVersion

    /** Returns the minimum Lucene version across segments in this commit, or `null` if empty. */
    public fun getMinSegmentLuceneVersion(): LuceneVersion? =
        minSegmentLuceneVersionValue ?: segments.minOfOrNull { it.info.minVersion ?: it.info.version }

    /** Returns the generation of the last successfully read or finished commit (`lastGeneration`). */
    public fun getLastGeneration(): Long = lastGenerationValue

    /** Returns the file name of the last committed `segments_N`, or `null` if none. */
    public fun getLastCommitSegmentsFileName(): String? =
        IndexFileNames.fileNameFromGeneration(IndexFileNames.SEGMENTS, "", lastGenerationValue)

    /** Sets the generation to advance from on the next [prepareCommit]. */
    public fun setNextWriteGeneration(nextGen: Long) {
        check(nextGen >= generation) {
            "cannot decrease generation to $nextGen from current generation $generation"
        }
        generation = nextGen
    }

    /** Carries over generation counters from [other] to this [SegmentInfos]. */
    public fun updateGeneration(other: SegmentInfos) {
        lastGenerationValue = other.lastGenerationValue
        generation = other.generation
    }

    /** Returns the next unused segment name, `_` plus the counter in base 36, and advances the counter. */
    public fun newSegmentName(): String = "_" + (counter++).toString(36)

    /**
     * Writes and syncs `pending_segments_N` for the next generation, in [format], recording
     * [writerVersion] as the version that wrote it. Readers cannot see it until [finishCommit].
     *
     * @throws IllegalStateException if a commit is already pending.
     * @throws IllegalArgumentException if [format] is not one this class writes.
     */
    public fun prepareCommit(dir: Directory, format: Int, writerVersion: LuceneVersion) {
        check(pendingGeneration == -1L) { "prepareCommit was already called" }
        require(format == VERSION_86 || format == VERSION_10_6) { "Unsupported segments format $format" }
        val nextGeneration = if (generation == -1L) 1 else generation + 1
        val fileName = IndexFileNames.fileNameFromGeneration(IndexFileNames.PENDING_SEGMENTS, "", nextGeneration)!!
        dir.syncMetaData()
        try {
            dir.createOutput(fileName).use { out -> write(out, format, writerVersion, nextGeneration) }
            dir.sync(listOf(fileName))
        } catch (e: Throwable) {
            runCatching { dir.deleteFile(fileName) }
            throw e
        }
        pendingGeneration = nextGeneration
    }

    /**
     * Makes the pending commit visible by renaming `pending_segments_N` to `segments_N` and syncing the
     * directory. Returns the committed file name.
     *
     * @throws IllegalStateException if [prepareCommit] was not called.
     */
    public fun finishCommit(dir: Directory): String {
        check(pendingGeneration != -1L) { "prepareCommit was not called" }
        val src = IndexFileNames.fileNameFromGeneration(IndexFileNames.PENDING_SEGMENTS, "", pendingGeneration)!!
        val dest = IndexFileNames.fileNameFromGeneration(IndexFileNames.SEGMENTS, "", pendingGeneration)!!
        try {
            dir.rename(src, dest)
            dir.syncMetaData()
        } catch (e: Throwable) {
            runCatching { dir.deleteFile(dest) }
            runCatching { dir.deleteFile(src) }
            pendingGeneration = -1
            throw e
        }
        generation = pendingGeneration
        lastGenerationValue = pendingGeneration
        pendingGeneration = -1
        return dest
    }

    /** Abandons a pending commit, deleting its `pending_segments_N` file. */
    public fun rollbackCommit(dir: Directory) {
        if (pendingGeneration == -1L) return
        IndexFileNames.fileNameFromGeneration(IndexFileNames.PENDING_SEGMENTS, "", pendingGeneration)?.let {
            runCatching { dir.deleteFile(it) }
        }
        pendingGeneration = -1
    }

    /** Runs [prepareCommit] then [finishCommit], and returns the committed file name. */
    public fun commit(dir: Directory, format: Int, writerVersion: LuceneVersion): String {
        prepareCommit(dir, format, writerVersion)
        return finishCommit(dir)
    }

    /**
     * Writes these infos, as a `segments_N` file of the current [generation] would hold them, to [out], like Lucene's
     * `SegmentInfos.write(IndexOutput)`.
     */
    public fun write(out: com.oddlyclever.kucene.store.IndexOutput) {
        write(out, VERSION_10_6, LuceneVersion.LUCENE_10_6_0, generation)
    }

    private fun write(out: com.oddlyclever.kucene.store.IndexOutput, format: Int, writerVersion: LuceneVersion, gen: Long) {
        CodecUtil.writeIndexHeader(out, CODEC_NAME, format, IndexFileNames.randomId(), gen.toString(36))
        out.writeVInt(writerVersion.major)
        out.writeVInt(writerVersion.minor)
        out.writeVInt(writerVersion.bugfix)
        out.writeVInt(indexCreatedVersionMajor)
        out.writeBELong(version)
        out.writeVLong(counter)
        out.writeBEInt(segments.size)
        if (segments.isNotEmpty()) {
            val minSegmentVersion = segments.minOf { it.info.version }
            out.writeVInt(minSegmentVersion.major)
            out.writeVInt(minSegmentVersion.minor)
            out.writeVInt(minSegmentVersion.bugfix)
        }
        for (sci in segments) {
            val si = sci.info
            check(indexCreatedVersionMajor < 7 || si.minVersion != null) {
                "Segments must record minVersion if they have been created on or after Lucene 7: ${si.name}"
            }
            check(si.codecName.isNotEmpty()) { "Segment ${si.name} has no codec name" }
            out.writeString(si.name)
            out.writeBytes(si.id, 0, si.id.size)
            out.writeString(si.codecName)
            out.writeBELong(sci.delGen)
            out.writeBEInt(sci.delCount)
            out.writeBELong(sci.fieldInfosGen)
            out.writeBELong(sci.docValuesGen)
            out.writeBEInt(sci.softDelCount)
            val sciId = sci.id
            if (sciId != null) {
                out.writeByte(1)
                out.writeBytes(sciId, 0, sciId.size)
            } else {
                out.writeByte(0)
            }
            out.writeSetOfStrings(sci.fieldInfosFiles)
            out.writeBEInt(sci.docValuesUpdatesFiles.size)
            for ((field, files) in sci.docValuesUpdatesFiles) {
                out.writeBEInt(field)
                out.writeSetOfStrings(files)
            }
            if (format >= VERSION_10_6) {
                out.writeBEInt(sci.docValuesOverlays.size)
                for ((field, packed) in sci.docValuesOverlays) {
                    out.writeBEInt(field)
                    out.writeBELong(packed[0])
                    out.writeBEInt(packed.size - 1)
                    for (g in 1 until packed.size) out.writeBELong(packed[g])
                }
            } else {
                check(sci.docValuesOverlays.isEmpty()) { "Doc-values overlays need segments format $VERSION_10_6" }
            }
        }
        out.writeMapOfStrings(userData)
        CodecUtil.writeFooter(out)
    }

    public companion object {
        internal const val CODEC_NAME = "segments"

        /** Commit format written by Lucene 8.0 through 8.5; read only. */
        public const val VERSION_74: Int = 9

        /** Commit format written by Lucene 8.6 through 10.5, adding per-commit ids. */
        public const val VERSION_86: Int = 10

        /** Commit format written by Lucene 10.6, adding per-field doc-values overlays. */
        public const val VERSION_10_6: Int = 11

        /** Lucene's `IndexWriter.MAX_DOCS`: the most documents an index may hold. */
        public const val MAX_DOCS: Int = Int.MAX_VALUE - 128

        private var diagnosticStream: InfoStream = InfoStream.getDefault()

        /** Returns the diagnostic [InfoStream] used when reading commits. */
        public fun getInfoStream(): InfoStream = diagnosticStream

        /** Sets the diagnostic [InfoStream] used when reading commits. */
        public fun setInfoStream(infoStream: InfoStream) {
            diagnosticStream = infoStream
        }

        /** Returns the file name of the latest `segments_N` among [files], or `null` if none exists. */
        public fun getLastCommitSegmentsFileName(files: Collection<String>): String? =
            IndexFileNames.fileNameFromGeneration(IndexFileNames.SEGMENTS, "", lastCommitGeneration(files))

        /** Returns the file name of the latest `segments_N` in [directory], or `null` if none exists. */
        public fun getLastCommitSegmentsFileName(directory: Directory): String? =
            getLastCommitSegmentsFileName(directory.listAll())

        /**
         * Returns the generation of the newest `segments_N` among [files], or -1 if there is none.
         * Pending commits are ignored.
         */
        public fun lastCommitGeneration(files: Collection<String>): Long =
            files.filter { it.startsWith(IndexFileNames.SEGMENTS) && it != "segments.gen" }
                .maxOfOrNull { generationFromSegmentsFileName(it) } ?: -1L

        /** Parses N from `segments_N` (base 36); plain `segments` is generation 0. */
        public fun generationFromSegmentsFileName(fileName: String): Long = when {
            fileName == IndexFileNames.SEGMENTS -> 0L
            fileName.startsWith(IndexFileNames.SEGMENTS + "_") -> fileName.substring(IndexFileNames.SEGMENTS.length + 1).toLong(36)
            else -> throw IllegalArgumentException("fileName \"$fileName\" is not a segments file")
        }

        /**
         * Reads the newest commit in [dir].
         *
         * @throws FileNotFoundStoreException if the directory holds no commit.
         */
        public fun readLatestCommit(
            dir: Directory,
            segmentInfoReader: SegmentInfoReader,
            maxFormat: Int = VERSION_10_6,
            minSupportedMajorVersion: Int? = null,
        ): SegmentInfos {
            val generation = lastCommitGeneration(dir.listAll())
            if (generation == -1L) throw FileNotFoundStoreException("no segments_N file found in $dir")
            val fileName = IndexFileNames.fileNameFromGeneration(IndexFileNames.SEGMENTS, "", generation)!!
            return readCommit(dir, fileName, segmentInfoReader, maxFormat, minSupportedMajorVersion)
        }

        /**
         * Reads the commit in [fileName], resolving each segment's `.si` through [segmentInfoReader].
         * Formats above [maxFormat] are rejected, so a Lucene 9 reader can refuse a 10.6 commit. With a
         * [minSupportedMajorVersion], a segment whose oldest contributing Lucene major version is below it is
         * refused, as Lucene's `SegmentInfos.readCommit(Directory, String, int)` does; `null` skips that check.
         *
         * @throws CorruptIndexException if the file or a segment info is damaged or inconsistent, or the
         *   segments hold more documents than an index may.
         * @throws IndexFormatTooOldException if the commit predates Lucene 7.4, or a segment derives from a
         *   major version below [minSupportedMajorVersion].
         * @throws IndexFormatTooNewException if the commit format is above [maxFormat].
         */
        public fun readCommit(
            dir: Directory,
            fileName: String,
            segmentInfoReader: SegmentInfoReader,
            maxFormat: Int = VERSION_10_6,
            minSupportedMajorVersion: Int? = null,
        ): SegmentInfos {
            val generation = generationFromSegmentsFileName(fileName)
            return dir.openChecksumInput(fileName).use { input -> readCommit(dir, input, generation, segmentInfoReader, maxFormat, minSupportedMajorVersion) }
        }

        /**
         * Reads a commit of [generation] from [input], whose segments live in [dir], like Lucene's
         * `SegmentInfos.readCommit(Directory, ChecksumIndexInput, long)`; near-real-time replication reads infos
         * sent over the wire this way. [minSupportedMajorVersion] is checked as in the file-name overload.
         */
        public fun readCommit(
            dir: Directory,
            input: ChecksumIndexInput,
            generation: Long,
            segmentInfoReader: SegmentInfoReader,
            maxFormat: Int = VERSION_10_6,
            minSupportedMajorVersion: Int? = null,
        ): SegmentInfos {
            run {
                val magic = input.readBEInt()
                if (magic != CodecUtil.CODEC_MAGIC) {
                    throw IndexFormatTooOldException("segments_${generation.toString(36)} has no codec header: magic=$magic; the index predates Lucene 4")
                }
                val format = CodecUtil.checkHeaderNoMagic(input, CODEC_NAME, VERSION_74, maxFormat)
                val id = ByteArray(CodecUtil.ID_LENGTH)
                input.readBytes(id, 0, id.size)
                CodecUtil.checkIndexHeaderSuffix(input, generation.toString(36))
                val luceneVersion = LuceneVersion.readVInts(input)
                val indexCreatedVersion = input.readVInt()
                if (luceneVersion.major < indexCreatedVersion) {
                    throw CorruptIndexException("Creation version [$indexCreatedVersion.x] can't be greater than the version that wrote the segment infos: [$luceneVersion]")
                }
                val infos = SegmentInfos(indexCreatedVersion)
                infos.id = id
                infos.generation = generation
                infos.lastGenerationValue = generation
                infos.luceneVersion = luceneVersion
                parse(dir, input, infos, format, segmentInfoReader, minSupportedMajorVersion)
                CodecUtil.checkFooter(input)
                return infos
            }
        }

        private fun parse(dir: Directory, input: ChecksumIndexInput, infos: SegmentInfos, format: Int, reader: SegmentInfoReader, minSupportedMajorVersion: Int?) {
            var totalDocs = 0L
            infos.version = input.readBELong()
            infos.counter = input.readVLong()
            val numSegments = input.readBEInt()
            if (numSegments < 0) throw CorruptIndexException("invalid segment count: $numSegments")
            val minSegmentVersion = if (numSegments > 0) LuceneVersion.readVInts(input) else null
            infos.minSegmentLuceneVersionValue = minSegmentVersion
            repeat(numSegments) {
                val segName = input.readString()
                val segmentId = ByteArray(CodecUtil.ID_LENGTH)
                input.readBytes(segmentId, 0, segmentId.size)
                val codecName = input.readString()
                val info = reader.read(dir, codecName, segName, segmentId).copy(codecName = codecName)
                totalDocs += info.maxDoc
                val delGen = input.readBELong()
                val delCount = input.readBEInt()
                if (delCount < 0 || delCount > info.maxDoc) throw CorruptIndexException("invalid deletion count: $delCount vs maxDoc=${info.maxDoc}")
                val fieldInfosGen = input.readBELong()
                val dvGen = input.readBELong()
                val softDelCount = input.readBEInt()
                if (softDelCount < 0 || softDelCount > info.maxDoc) {
                    throw CorruptIndexException("invalid deletion count: $softDelCount vs maxDoc=${info.maxDoc}")
                }
                if (softDelCount + delCount > info.maxDoc) {
                    throw CorruptIndexException("invalid deletion count: ${softDelCount + delCount} vs maxDoc=${info.maxDoc}")
                }
                val sciId = if (format > VERSION_74) {
                    when (val marker = input.readByte().toInt()) {
                        1 -> ByteArray(CodecUtil.ID_LENGTH).also { input.readBytes(it, 0, it.size) }
                        0 -> null
                        else -> throw CorruptIndexException("invalid SegmentCommitInfo ID marker: $marker")
                    }
                } else {
                    null
                }
                val fieldInfosFiles = input.readSetOfStrings()
                val numDvFields = input.readBEInt()
                val dvUpdateFiles = LinkedHashMap<Int, Set<String>>(numDvFields)
                repeat(numDvFields) { dvUpdateFiles[input.readBEInt()] = input.readSetOfStrings() }
                val overlays = LinkedHashMap<Int, LongArray>()
                if (format >= VERSION_10_6) {
                    repeat(input.readBEInt()) {
                        val field = input.readBEInt()
                        val baseGen = input.readBELong()
                        val numDeltas = input.readBEInt()
                        overlays[field] = LongArray(numDeltas + 1).also { packed ->
                            packed[0] = baseGen
                            for (g in 1..numDeltas) packed[g] = input.readBELong()
                        }
                    }
                }
                if (minSegmentVersion != null && info.version < minSegmentVersion) {
                    throw CorruptIndexException("segments file recorded minSegmentLuceneVersion=$minSegmentVersion but segment=${info.name} has older version=${info.version}")
                }
                if (infos.indexCreatedVersionMajor >= 7 && info.version.major < infos.indexCreatedVersionMajor) {
                    throw CorruptIndexException("segments file recorded indexCreatedVersionMajor=${infos.indexCreatedVersionMajor} but segment=${info.name} has older version=${info.version}")
                }
                if (infos.indexCreatedVersionMajor >= 7 && info.minVersion == null) {
                    throw CorruptIndexException("segments infos must record minVersion with indexCreatedVersionMajor=${infos.indexCreatedVersionMajor}")
                }
                if (minSupportedMajorVersion != null) {
                    val minVersion = info.minVersion
                    if (minVersion == null || minVersion.major < minSupportedMajorVersion) {
                        val found = minVersion?.major ?: infos.indexCreatedVersionMajor
                        throw IndexFormatTooOldException(
                            "Index has segments derived from Lucene version $found.x and is not supported by Lucene " +
                                "${LuceneVersion.LUCENE_10_6_0}. This Lucene version only supports indexes with major version " +
                                "$minSupportedMajorVersion or later (found: $found, minimum supported: $minSupportedMajorVersion). " +
                                "To resolve this issue re-index your data using Lucene $minSupportedMajorVersion.x or later.",
                        )
                    }
                }
                infos.segments.add(
                    SegmentCommitInfo(info, delCount, softDelCount, delGen, fieldInfosGen, dvGen, sciId, fieldInfosFiles, dvUpdateFiles, overlays),
                )
            }
            infos.userData = input.readMapOfStrings()
            if (totalDocs > MAX_DOCS) {
                throw CorruptIndexException("Too many documents: an index cannot exceed $MAX_DOCS but readers have total maxDoc=$totalDocs")
            }
        }
    }
}
