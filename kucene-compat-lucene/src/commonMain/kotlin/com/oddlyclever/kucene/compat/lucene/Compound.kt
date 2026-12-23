package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.DirectoryLock
import com.oddlyclever.kucene.store.FileNotFoundStoreException
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput

/**
 * The `.cfs`/`.cfe` compound file format used by Lucene 9.x and 10.x, compatible with Lucene's
 * `Lucene90CompoundFormat`: a segment's files packed into one data file, each aligned to 64 bytes and
 * keeping its own header and footer, plus an entries file mapping each file to its offset and length.
 */
public object Lucene90CompoundFormat {
    /** File extension of the compound data file. */
    public const val DATA_EXTENSION: String = "cfs"

    /** File extension of the compound entries file. */
    public const val ENTRIES_EXTENSION: String = "cfe"

    internal const val DATA_CODEC = "Lucene90CompoundData"
    internal const val ENTRY_CODEC = "Lucene90CompoundEntries"
    internal const val VERSION_CURRENT = 0
    private const val ALIGNMENT_BYTES = 64

    /**
     * Packs every file in [segment]'s file list from [dir] into its compound files. The originals are
     * left in place; the caller deletes them and records the segment as compound.
     *
     * Files go in ascending size order, as Lucene writes them. Ties are broken by name, so the output
     * is deterministic but not always byte-identical to Lucene's, whose order for equal sizes follows
     * its hash set; readers do not depend on the order.
     *
     * @throws CorruptIndexException if a file's header id does not match the segment or its footer
     * checksum is wrong.
     */
    public fun write(dir: Directory, segment: SegmentInfo) {
        val files = segment.files.map { it to dir.fileLength(it) }.sortedWith(compareBy({ it.second }, { it.first }))
        dir.createOutput(IndexFileNames.segmentFileName(segment.name, "", DATA_EXTENSION)).use { data ->
            dir.createOutput(IndexFileNames.segmentFileName(segment.name, "", ENTRIES_EXTENSION)).use { entries ->
                CodecUtil.writeIndexHeader(data, DATA_CODEC, VERSION_CURRENT, segment.id, "")
                CodecUtil.writeIndexHeader(entries, ENTRY_CODEC, VERSION_CURRENT, segment.id, "")
                entries.writeVInt(files.size)
                for ((file, _) in files) {
                    val startOffset = align(data)
                    dir.openChecksumInput(file).use { input ->
                        copyIndexHeader(input, data, segment.id)
                        data.copyBytes(input, input.length - CodecUtil.FOOTER_LENGTH - input.filePointer)
                        val checksum = CodecUtil.checkFooter(input)
                        data.writeBEInt(CodecUtil.FOOTER_MAGIC)
                        data.writeBEInt(0)
                        data.writeBELong(checksum)
                    }
                    entries.writeString(stripSegmentName(file))
                    entries.writeLong(startOffset)
                    entries.writeLong(data.filePointer - startOffset)
                }
                CodecUtil.writeFooter(data)
                CodecUtil.writeFooter(entries)
            }
        }
    }

    /**
     * Opens [segment]'s compound files as a read-only directory of its inner files.
     *
     * @throws CorruptIndexException if the entries file is damaged or the data file's length does not
     * match its entries.
     */
    public fun open(dir: Directory, segment: SegmentInfo): CompoundDirectory {
        val entries = LinkedHashMap<String, Pair<Long, Long>>()
        val entriesName = IndexFileNames.segmentFileName(segment.name, "", ENTRIES_EXTENSION)
        val version = dir.openChecksumInput(entriesName).use { input ->
            val version = CodecUtil.checkIndexHeader(input, ENTRY_CODEC, VERSION_CURRENT, VERSION_CURRENT, segment.id, "")
            repeat(input.readVInt()) {
                val name = input.readString()
                val offset = input.readLong()
                val length = input.readLong()
                if (entries.put(name, offset to length) != null) throw CorruptIndexException("Duplicate cfs entry id=$name in CFS")
            }
            CodecUtil.checkFooter(input)
            version
        }
        val expectedLength = (entries.values.maxOfOrNull { it.first + it.second } ?: CodecUtil.indexHeaderLength(DATA_CODEC, "").toLong()) +
            CodecUtil.FOOTER_LENGTH
        val handle = dir.openInput(IndexFileNames.segmentFileName(segment.name, "", DATA_EXTENSION))
        try {
            CodecUtil.checkIndexHeader(handle, DATA_CODEC, version, version, segment.id, "")
            CodecUtil.retrieveChecksum(handle)
            if (handle.length != expectedLength) {
                throw CorruptIndexException("length should be $expectedLength bytes, but is ${handle.length} instead")
            }
        } catch (e: Throwable) {
            handle.close()
            throw e
        }
        return CompoundDirectory(segment.name, handle, entries)
    }

    /** Returns [fileName] without its segment name prefix, as compound entries record it. */
    public fun stripSegmentName(fileName: String): String {
        var idx = fileName.indexOf('_', 1)
        if (idx == -1) idx = fileName.indexOf('.')
        return if (idx == -1) fileName else fileName.substring(idx)
    }

    private fun align(out: IndexOutput): Long {
        val pad = ((ALIGNMENT_BYTES - (out.filePointer % ALIGNMENT_BYTES)) % ALIGNMENT_BYTES).toInt()
        repeat(pad) { out.writeByte(0) }
        return out.filePointer
    }

    private fun copyIndexHeader(input: IndexInput, out: IndexOutput, expectedId: ByteArray) {
        if (input.length < CodecUtil.FOOTER_LENGTH + CodecUtil.headerLength("")) {
            throw CorruptIndexException("compound sub-files must have a valid codec header and footer: file is too small (${input.length} bytes)")
        }
        val magic = input.readBEInt()
        if (magic != CodecUtil.CODEC_MAGIC) {
            throw CorruptIndexException("compound sub-files must have a valid codec header and footer: codec header mismatch")
        }
        val codec = input.readString()
        val version = input.readBEInt()
        val id = CodecUtil.checkIndexHeaderId(input, expectedId)
        val suffixLength = input.readByte().toInt() and 0xFF
        val suffix = ByteArray(suffixLength).also { input.readBytes(it, 0, suffixLength) }
        out.writeBEInt(CodecUtil.CODEC_MAGIC)
        out.writeString(codec)
        out.writeBEInt(version)
        out.writeBytes(id, 0, id.size)
        out.writeByte(suffixLength.toByte())
        out.writeBytes(suffix, 0, suffixLength)
    }
}

/**
 * Lucene's `Lucene50CompoundFormat` (read-only), the `.cfs`/`.cfe` compound format of every Lucene 8.x
 * codec. It differs from [Lucene90CompoundFormat] in its codec names, its big-endian entries file and its
 * unaligned data file, whose length must equal the header, every entry and the footer exactly.
 */
public object Lucene50CompoundFormat {
    internal const val DATA_CODEC = "Lucene50CompoundData"
    internal const val ENTRY_CODEC = "Lucene50CompoundEntries"
    internal const val VERSION_CURRENT = 0

    /**
     * Opens [segment]'s compound files as a read-only directory of its inner files. Each inner file keeps
     * the byte order it was written in; readers of Lucene 8.x formats reverse it themselves.
     *
     * @throws CorruptIndexException if the entries file is damaged, an entry repeats, or the data file's
     * length does not match its entries.
     */
    public fun open(dir: Directory, segment: SegmentInfo): CompoundDirectory {
        val entries = LinkedHashMap<String, Pair<Long, Long>>()
        val entriesName = IndexFileNames.segmentFileName(segment.name, "", Lucene90CompoundFormat.ENTRIES_EXTENSION)
        val version = dir.openChecksumInput(entriesName).use { input ->
            val version = CodecUtil.checkIndexHeader(input, ENTRY_CODEC, VERSION_CURRENT, VERSION_CURRENT, segment.id, "")
            repeat(input.readVInt()) {
                val name = input.readString()
                val offset = input.readBELong()
                val length = input.readBELong()
                if (entries.put(name, offset to length) != null) throw CorruptIndexException("Duplicate cfs entry id=$name in CFS ")
            }
            CodecUtil.checkFooter(input)
            version
        }
        val expectedLength = CodecUtil.indexHeaderLength(DATA_CODEC, "").toLong() + entries.values.sumOf { it.second } + CodecUtil.FOOTER_LENGTH
        val handle = dir.openInput(IndexFileNames.segmentFileName(segment.name, "", Lucene90CompoundFormat.DATA_EXTENSION))
        try {
            CodecUtil.checkIndexHeader(handle, DATA_CODEC, version, version, segment.id, "")
            CodecUtil.retrieveChecksum(handle)
            if (handle.length != expectedLength) {
                throw CorruptIndexException("length should be $expectedLength bytes, but is ${handle.length} instead")
            }
        } catch (e: Throwable) {
            handle.close()
            throw e
        }
        return CompoundDirectory(segment.name, handle, entries)
    }
}

/**
 * A read-only view of the files inside a segment's compound file. Writing, renaming and deleting are
 * not supported; [close] closes the underlying data file.
 */
public class CompoundDirectory internal constructor(
    private val segmentName: String,
    private val handle: IndexInput,
    private val entries: Map<String, Pair<Long, Long>>,
) : Directory() {
    /**
     * Offset/length span of a sub-file inside a `.cfs` archive, matching Lucene's
     * `Lucene90CompoundReader.FileEntry`.
     */
    public data class FileEntry(
        /** Byte offset inside the compound data file. */
        public val offset: Long,
        /** Length in bytes of the sub-file slice. */
        public val length: Long,
    )

    /** Verifies CRC-32 checksum integrity of the backing compound data file. */
    public fun checkIntegrity() {
        CodecUtil.checksumEntireFile(handle)
    }
    private fun entry(name: String): Pair<Long, Long> {
        val id = Lucene90CompoundFormat.stripSegmentName(name)
        return entries[id] ?: throw FileNotFoundStoreException("No sub-file with id $id found in compound file for segment $segmentName")
    }

    override fun listAll(): List<String> = entries.keys.map { segmentName + it }.sorted()

    override fun fileLength(name: String): Long = entry(name).second

    override fun openInput(name: String): IndexInput {
        val (offset, length) = entry(name)
        return handle.slice(name, offset, length)
    }

    override fun deleteFile(name: String): Unit = throw UnsupportedOperationException("compound directories are read-only")

    override fun createOutput(name: String): IndexOutput = throw UnsupportedOperationException("compound directories are read-only")

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput =
        throw UnsupportedOperationException("compound directories are read-only")

    override fun rename(source: String, dest: String): Unit = throw UnsupportedOperationException("compound directories are read-only")

    override fun sync(names: Collection<String>): Unit = throw UnsupportedOperationException("compound directories are read-only")

    override fun syncMetaData(): Unit = throw UnsupportedOperationException("compound directories are read-only")

    override fun obtainLock(name: String): DirectoryLock = throw UnsupportedOperationException("compound directories are read-only")

    override fun close() {
        handle.close()
    }
}
