package com.oddlyclever.kucene.nativeformat

import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Crc32
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.DirectoryLock
import com.oddlyclever.kucene.store.EndOfFileException
import com.oddlyclever.kucene.store.FileNotFoundStoreException
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.StoreException

/**
 * Constants and helpers for Kucene's single-file `.kseg` immutable segment container.
 *
 * File layout:
 * - Bytes `[0, 64)`: fixed little-endian header (`HEADER_MAGIC` big-endian 4B, `version` 4B,
 *   `segmentId` 16B, `maxDoc` 4B, `flags` 4B, zero-padded to 64 bytes).
 * - Sections: each section payload begins on a 64-byte boundary (`offset % 64 == 0`), padded with
 *   zero bytes beforehand.
 * - TOC: aligned to 8 bytes after the last section (`sectionCount` 4B, followed by entries of
 *   `(name, offset, length, crc32)`).
 * - Trailer (`24` bytes at EOF): `tocOffset` (8B LE), `tocLength` (8B LE), `tocCrc32` (4B LE),
 *   `FOOTER_MAGIC` (4B BE).
 */
public object KsegFormat {
    /** File extension of native single-file segments. */
    public const val EXTENSION: String = "kseg"

    /** Big-endian header magic (`"KSEG"`). */
    public const val HEADER_MAGIC: Int = 0x4B534547

    /** Big-endian footer magic (`"GESK"`). */
    public const val FOOTER_MAGIC: Int = 0x4745534B

    /** Fixed header size in bytes (also a multiple of [SECTION_ALIGNMENT]). */
    public const val HEADER_SIZE: Int = 64

    /** Fixed trailer size at the end of a `.kseg` file in bytes. */
    public const val TRAILER_SIZE: Int = 24

    /** Alignment required for the start of every section in bytes. */
    public const val SECTION_ALIGNMENT: Int = 64

    /** Initial `.kseg` container format version (`1`). */
    public const val VERSION_1: Int = 1

    /** Length of a segment identifier in bytes. */
    public const val SEGMENT_ID_LENGTH: Int = 16

    /** Returns the `.kseg` file name for [segmentName]. */
    public fun segmentFileName(segmentName: String): String = "$segmentName.$EXTENSION"
}

/**
 * Metadata for one section inside a `.kseg` file.
 */
public data class KsegSectionEntry(
    public val name: String,
    public val offset: Long,
    public val length: Long,
    public val crc32: Long,
)

/**
 * Decoded 64-byte header of a `.kseg` segment file.
 */
public class KsegHeader(
    public val version: Int,
    public val segmentId: ByteArray,
    public val maxDoc: Int,
    public val flags: Int,
) {
    init {
        require(segmentId.size == KsegFormat.SEGMENT_ID_LENGTH) {
            "segmentId must be ${KsegFormat.SEGMENT_ID_LENGTH} bytes"
        }
        require(maxDoc >= 0) { "maxDoc must be non-negative: $maxDoc" }
    }
}

/**
 * Write target accepted by codec components to store named 64-byte-aligned sections inside a
 * single `.kseg` container without creating temporary files in the outer [Directory].
 */
public interface KsegSectionSink {
    /** Writes a single section named [name] by streaming bytes to the provided [IndexOutput]. */
    public fun writeSection(name: String, writer: (IndexOutput) -> Unit)

    /** Writes a contiguous slice `[offset, offset + length)` of [bytes] as section [name]. */
    public fun writeSectionBytes(
        name: String,
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size - offset,
    )

    /**
     * Stages multi-file format outputs into a transient in-memory [Directory] and emits each
     * created file as its own aligned, CRC-verified `.kseg` section in deterministic sorted order.
     */
    public fun writeMultiSectionGroup(block: (Directory) -> Unit)
}

/**
 * Writes a single immutable `.kseg` segment container file.
 *
 * Callers may write sections via [writeSection], [writeSectionBytes], or [writeMultiSectionGroup],
 * then finish with [finish] (or [close], which finalizes cleanly if not already finished or aborted).
 */
public class KsegWriter(
    directory: Directory,
    public val fileName: String,
    segmentId: ByteArray,
    maxDoc: Int,
    private val version: Int = KsegFormat.VERSION_1,
    private val flags: Int = 0,
) : KsegSectionSink, AutoCloseable {
    private val segId = segmentId.copyOf()
    private val out: IndexOutput
    private val entries = LinkedHashMap<String, KsegSectionEntry>()
    private var finished = false
    private var aborted = false
    private var closed = false

    init {
        require(segId.size == KsegFormat.SEGMENT_ID_LENGTH) {
            "segmentId must be ${KsegFormat.SEGMENT_ID_LENGTH} bytes, got ${segId.size}"
        }
        require(maxDoc >= 0) { "maxDoc must be non-negative: $maxDoc" }
        require(version >= KsegFormat.VERSION_1) { "Unsupported version: $version" }

        out = directory.createOutput(fileName)
        var ok = false
        try {
            out.writeBEInt(KsegFormat.HEADER_MAGIC)
            out.writeInt(version)
            out.writeBytes(segId, 0, segId.size)
            out.writeInt(maxDoc)
            out.writeInt(flags)
            padZeroes(out, KsegFormat.HEADER_SIZE.toLong() - out.filePointer)
            check(out.filePointer == KsegFormat.HEADER_SIZE.toLong())
            ok = true
        } finally {
            if (!ok) {
                aborted = true
                runCatching { out.close() }
            }
        }
    }

    override fun writeSection(name: String, writer: (IndexOutput) -> Unit) {
        checkWritable(name)
        alignTo(KsegFormat.SECTION_ALIGNMENT)
        val startOffset = out.filePointer
        val counting = CrcSectionOutput(out, name)
        writer(counting)
        val length = counting.filePointer
        entries[name] = KsegSectionEntry(name, startOffset, length, counting.checksum)
    }

    override fun writeSectionBytes(name: String, bytes: ByteArray, offset: Int, length: Int) {
        checkWritable(name)
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size) {
            "Invalid section slice: offset=$offset length=$length size=${bytes.size}"
        }
        alignTo(KsegFormat.SECTION_ALIGNMENT)
        val startOffset = out.filePointer
        if (length > 0) {
            out.writeBytes(bytes, offset, length)
        }
        val crc = Crc32.compute(bytes, offset, length)
        entries[name] = KsegSectionEntry(name, startOffset, length.toLong(), crc)
    }

    override fun writeMultiSectionGroup(block: (Directory) -> Unit) {
        checkWritableForGroup()
        val staging = ByteArrayDirectory()
        staging.use { dir ->
            block(dir)
            for (sectionName in dir.listAll()) {
                val payload = dir.toByteArray(sectionName)
                writeSectionBytes(sectionName, payload)
            }
        }
    }

    /** Marks this writer aborted so [close] does not append a TOC or trailer. */
    public fun abort() {
        aborted = true
    }

    /** Returns the list of section entries written so far (finalized after [finish]). */
    public fun writtenSections(): List<KsegSectionEntry> = entries.values.toList()

    /** Writes the Table of Contents and 24-byte trailer, finalizing the `.kseg` container. */
    public fun finish() {
        if (finished || aborted) return
        check(!closed) { "KsegWriter is already closed: $fileName" }
        finished = true

        alignTo(8)
        val tocOffset = out.filePointer
        val tocBuf = ByteArrayDataOutput()
        tocBuf.writeInt(entries.size)
        for (entry in entries.values) {
            tocBuf.writeString(entry.name)
            tocBuf.writeLong(entry.offset)
            tocBuf.writeLong(entry.length)
            tocBuf.writeLong(entry.crc32)
        }
        val tocBytes = tocBuf.toByteArray()
        val tocLength = tocBytes.size.toLong()
        out.writeBytes(tocBytes, 0, tocBytes.size)

        val metaBuf = ByteArrayDataOutput()
        metaBuf.writeLong(tocOffset)
        metaBuf.writeLong(tocLength)
        val metaBytes = metaBuf.toByteArray()

        val tocCrc = Crc32().apply {
            update(tocBytes, 0, tocBytes.size)
            update(metaBytes, 0, metaBytes.size)
        }.value

        out.writeLong(tocOffset)
        out.writeLong(tocLength)
        out.writeInt(tocCrc.toInt())
        out.writeBEInt(KsegFormat.FOOTER_MAGIC)
    }

    override fun close() {
        if (closed) return
        var err: Throwable? = null
        try {
            if (!finished && !aborted) {
                finish()
            }
        } catch (t: Throwable) {
            err = t
        }
        try {
            out.close()
        } catch (t: Throwable) {
            if (err == null) err = t else err.addSuppressed(t)
        } finally {
            closed = true
        }
        if (err != null) throw err
    }

    private fun checkWritable(name: String) {
        check(!closed && !finished && !aborted) { "KsegWriter cannot accept sections in its current state" }
        require(name.isNotEmpty()) { "Section name must not be empty" }
        require(name !in entries) { "Duplicate section name '$name' in $fileName" }
    }

    private fun checkWritableForGroup() {
        check(!closed && !finished && !aborted) { "KsegWriter cannot accept sections in its current state" }
    }

    private fun alignTo(alignment: Int) {
        val rem = (out.filePointer % alignment.toLong()).toInt()
        if (rem != 0) {
            padZeroes(out, (alignment - rem).toLong())
        }
    }

    private fun padZeroes(target: IndexOutput, count: Long) {
        var remaining = count
        val chunk = ByteArray(minOf(remaining, 64L).toInt())
        while (remaining > 0L) {
            val n = minOf(remaining, chunk.size.toLong()).toInt()
            target.writeBytes(chunk, 0, n)
            remaining -= n.toLong()
        }
    }

    private class CrcSectionOutput(
        private val delegate: IndexOutput,
        name: String,
    ) : IndexOutput("KsegSectionOutput($name)", name) {
        private val crc = Crc32()
        private var written = 0L

        override val filePointer: Long get() = written
        override val checksum: Long get() = crc.value

        override fun writeByte(b: Byte) {
            delegate.writeByte(b)
            crc.update(b)
            written++
        }

        override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
            if (length == 0) return
            delegate.writeBytes(src, offset, length)
            crc.update(src, offset, length)
            written += length.toLong()
        }

        override fun close() {
            // Outer KsegWriter owns the underlying IndexOutput lifecycle.
        }
    }
}

/**
 * Reads sections from an immutable `.kseg` container with lazy per-section CRC-32 verification and
 * bounded [IndexInput.slice] views.
 */
public class KsegReader private constructor(
    public val fileName: String,
    private val input: IndexInput,
    public val header: KsegHeader,
    public val sections: Map<String, KsegSectionEntry>,
    private val verifySectionsOnFirstRead: Boolean,
) : AutoCloseable {
    private val verified = HashSet<String>()
    private var closed = false

    /**
     * Verifies the stored CRC-32 checksum of section [name] by streaming its bytes from the `.kseg`
     * file, throwing [CorruptIndexException] on mismatch or [FileNotFoundStoreException] if absent.
     */
    public fun verifySection(name: String) {
        checkOpen()
        val entry = sections[name] ?: throw FileNotFoundStoreException("Missing section '$name' in $fileName")
        if (name in verified) return
        val crc = Crc32()
        input.clone().use { clone ->
            clone.seek(entry.offset)
            var remaining = entry.length
            val buf = ByteArray(8192)
            while (remaining > 0L) {
                val n = minOf(remaining, buf.size.toLong()).toInt()
                clone.readBytes(buf, 0, n)
                crc.update(buf, 0, n)
                remaining -= n.toLong()
            }
        }
        if (crc.value != entry.crc32) {
            throw CorruptIndexException(
                "Section '$name' checksum mismatch in $fileName: expected=${entry.crc32}, actual=${crc.value}",
            )
        }
        verified += name
    }

    /** Eagerly verifies every section listed in the Table of Contents. */
    public fun verifyAll() {
        checkOpen()
        for (name in sections.keys) {
            verifySection(name)
        }
    }

    /**
     * Opens a bounded, independent [IndexInput] slice for section [name], verifying its CRC-32 on
     * first touch when [verifySectionsOnFirstRead] is `true`.
     */
    public fun openSection(name: String): IndexInput {
        checkOpen()
        val entry = sections[name] ?: throw FileNotFoundStoreException("Missing section '$name' in $fileName")
        if (verifySectionsOnFirstRead && name !in verified) {
            verifySection(name)
        }
        return input.slice("kseg($fileName#$name)", entry.offset, entry.length)
    }

    /**
     * Exposes every section inside this `.kseg` file as a read-only [Directory] keyed by section
     * name. Closing the returned [Directory] does not close this [KsegReader].
     */
    public fun asDirectory(): Directory = KsegSectionDirectory(this)

    override fun close() {
        if (closed) return
        closed = true
        input.close()
    }

    private fun checkOpen() {
        if (closed) throw StoreException("KsegReader is closed: $fileName")
    }

    public companion object {
        /**
         * Opens [fileName] from [directory], validating its header, trailer magic, TOC bounds, and
         * TOC CRC-32 checksum.
         */
        public fun open(
            directory: Directory,
            fileName: String,
            expectedSegmentId: ByteArray? = null,
            verifySectionsOnFirstRead: Boolean = true,
        ): KsegReader {
            val input = directory.openInput(fileName)
            var ok = false
            try {
                val totalLen = input.length
                val minSize = (KsegFormat.HEADER_SIZE + KsegFormat.TRAILER_SIZE).toLong()
                if (totalLen < minSize) {
                    throw CorruptIndexException("$fileName truncated: length=$totalLen < $minSize")
                }

                // 1. Fixed 64-byte header
                input.seek(0L)
                val magic = input.readBEInt()
                if (magic != KsegFormat.HEADER_MAGIC) {
                    throw CorruptIndexException("Invalid KSEG header magic in $fileName: $magic")
                }
                val version = input.readInt()
                if (version != KsegFormat.VERSION_1) {
                    throw CorruptIndexException("Unsupported KSEG version in $fileName: $version")
                }
                val segId = ByteArray(KsegFormat.SEGMENT_ID_LENGTH)
                input.readBytes(segId, 0, segId.size)
                if (expectedSegmentId != null && !segId.contentEquals(expectedSegmentId)) {
                    throw CorruptIndexException("Segment ID mismatch in $fileName")
                }
                val maxDoc = input.readInt()
                if (maxDoc < 0) throw CorruptIndexException("Invalid maxDoc in $fileName: $maxDoc")
                val flags = input.readInt()

                // 2. Fixed 24-byte trailer
                input.seek(totalLen - KsegFormat.TRAILER_SIZE)
                val tocOffset = input.readLong()
                val tocLength = input.readLong()
                val expectedTocCrc = input.readInt().toLong() and 0xFFFFFFFFL
                val footerMagic = input.readBEInt()
                if (footerMagic != KsegFormat.FOOTER_MAGIC) {
                    throw CorruptIndexException("Invalid KSEG footer magic in $fileName: $footerMagic")
                }

                val dataEnd = totalLen - KsegFormat.TRAILER_SIZE
                if (tocOffset < KsegFormat.HEADER_SIZE || tocLength < 4L || tocOffset + tocLength != dataEnd) {
                    throw CorruptIndexException(
                        "Invalid TOC bounds in $fileName: tocOffset=$tocOffset tocLength=$tocLength totalLen=$totalLen",
                    )
                }
                if (tocLength > Int.MAX_VALUE.toLong()) {
                    throw CorruptIndexException("TOC too large in $fileName: $tocLength")
                }

                // 3. TOC bytes + CRC-32
                input.seek(tocOffset)
                val tocBytes = ByteArray(tocLength.toInt())
                input.readBytes(tocBytes, 0, tocBytes.size)
                val metaBuf = ByteArrayDataOutput()
                metaBuf.writeLong(tocOffset)
                metaBuf.writeLong(tocLength)
                val metaBytes = metaBuf.toByteArray()
                val actualTocCrc = Crc32().apply {
                    update(tocBytes, 0, tocBytes.size)
                    update(metaBytes, 0, metaBytes.size)
                }.value
                if (actualTocCrc != expectedTocCrc) {
                    throw CorruptIndexException(
                        "TOC checksum mismatch in $fileName: expected=$expectedTocCrc actual=$actualTocCrc",
                    )
                }

                val tocIn = com.oddlyclever.kucene.store.ByteArrayDataInput(tocBytes)
                val count = tocIn.readInt()
                if (count < 0) throw CorruptIndexException("Negative section count in $fileName: $count")
                val map = LinkedHashMap<String, KsegSectionEntry>(count)
                repeat(count) {
                    val name = tocIn.readString()
                    val offset = tocIn.readLong()
                    val length = tocIn.readLong()
                    val crc = tocIn.readLong()
                    if (offset % KsegFormat.SECTION_ALIGNMENT.toLong() != 0L) {
                        throw CorruptIndexException("Unaligned section '$name' in $fileName: offset=$offset")
                    }
                    if (offset < KsegFormat.HEADER_SIZE || length < 0L || offset + length > tocOffset) {
                        throw CorruptIndexException(
                            "Section '$name' out of bounds in $fileName: offset=$offset length=$length tocOffset=$tocOffset",
                        )
                    }
                    if (map.put(name, KsegSectionEntry(name, offset, length, crc)) != null) {
                        throw CorruptIndexException("Duplicate section '$name' in TOC of $fileName")
                    }
                }
                if (tocIn.position != tocBytes.size) {
                    throw CorruptIndexException("Trailing bytes in TOC of $fileName")
                }

                val reader = KsegReader(
                    fileName = fileName,
                    input = input,
                    header = KsegHeader(version, segId, maxDoc, flags),
                    sections = map,
                    verifySectionsOnFirstRead = verifySectionsOnFirstRead,
                )
                ok = true
                return reader
            } catch (e: EndOfFileException) {
                throw CorruptIndexException("Truncated KSEG container $fileName: ${e.message}", e)
            } finally {
                if (!ok) {
                    runCatching { input.close() }
                }
            }
        }
    }
}

private class KsegSectionDirectory(
    private val reader: KsegReader,
) : Directory() {
    override fun listAll(): List<String> = reader.sections.keys.sorted()

    override fun fileLength(name: String): Long =
        reader.sections[name]?.length ?: throw FileNotFoundStoreException("Missing section '$name' in ${reader.fileName}")

    override fun openInput(name: String): IndexInput = reader.openSection(name)

    override fun deleteFile(name: String): Unit = throw UnsupportedOperationException("KSEG container directory is read-only")

    override fun createOutput(name: String): IndexOutput = throw UnsupportedOperationException("KSEG container directory is read-only")

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput =
        throw UnsupportedOperationException("KSEG container directory is read-only")

    override fun rename(source: String, dest: String): Unit =
        throw UnsupportedOperationException("KSEG container directory is read-only")

    override fun sync(names: Collection<String>) {}

    override fun syncMetaData() {}

    override fun obtainLock(name: String): DirectoryLock =
        throw UnsupportedOperationException("KSEG container directory is read-only")

    override fun close() {
        // Parent KsegReader owns the underlying IndexInput.
    }
}
