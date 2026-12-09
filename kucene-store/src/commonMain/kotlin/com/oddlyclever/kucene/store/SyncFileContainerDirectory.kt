package com.oddlyclever.kucene.store

/**
 * Synchronous positional byte handle over a single durable backing file (such as an OPFS
 * `FileSystemSyncAccessHandle` in a browser Web Worker or an in-memory test handle).
 */
public interface SyncFileHandle : AutoCloseable {
    /** Current byte length of the backing file. */
    public val size: Long

    /**
     * Reads up to [length] bytes starting at [position] into [dest] at [offset], returning the
     * number of bytes read (`0` at EOF).
     */
    public fun readAt(position: Long, dest: ByteArray, offset: Int = 0, length: Int = dest.size - offset): Int

    /**
     * Writes [length] bytes from [src] at [offset] starting at [position], extending the file if
     * necessary, and returns the number of bytes written.
     */
    public fun writeAt(position: Long, src: ByteArray, offset: Int = 0, length: Int = src.size - offset): Int

    /** Resizes the backing file to [newSize] bytes. */
    public fun truncate(newSize: Long)

    /** Flushes buffered writes for this file to underlying storage. */
    public fun flush()
}

/**
 * In-memory [SyncFileHandle] backed by a growable byte array for common tests and offline simulation.
 */
public class ByteArraySyncFileHandle(initialBytes: ByteArray = ByteArray(0)) : SyncFileHandle {
    private var buf: ByteArray = initialBytes.copyOf()
    private var logicalSize: Int = initialBytes.size
    private var closed: Boolean = false

    override val size: Long
        get() {
            checkOpen()
            return logicalSize.toLong()
        }

    override fun readAt(position: Long, dest: ByteArray, offset: Int, length: Int): Int {
        checkOpen()
        require(position >= 0L) { "position must be non-negative: $position" }
        require(offset >= 0 && length >= 0 && offset + length <= dest.size) {
            "Invalid dest range: offset=$offset length=$length size=${dest.size}"
        }
        if (length == 0 || position >= logicalSize.toLong()) return 0
        val start = position.toInt()
        val toRead = minOf(length, logicalSize - start)
        buf.copyInto(dest, destinationOffset = offset, startIndex = start, endIndex = start + toRead)
        return toRead
    }

    override fun writeAt(position: Long, src: ByteArray, offset: Int, length: Int): Int {
        checkOpen()
        require(position >= 0L) { "position must be non-negative: $position" }
        require(offset >= 0 && length >= 0 && offset + length <= src.size) {
            "Invalid src range: offset=$offset length=$length size=${src.size}"
        }
        val endPosLong = position + length
        require(endPosLong <= Int.MAX_VALUE.toLong()) { "Backing array overflow: $endPosLong" }
        val endPos = endPosLong.toInt()
        if (endPos > buf.size) {
            var newCap = buf.size.coerceAtLeast(16)
            while (newCap < endPos) {
                newCap = if (newCap <= Int.MAX_VALUE / 2) newCap * 2 else Int.MAX_VALUE
            }
            buf = buf.copyOf(newCap)
        }
        val start = position.toInt()
        if (start > logicalSize) {
            buf.fill(0, logicalSize, start)
        }
        if (length > 0) {
            src.copyInto(buf, destinationOffset = start, startIndex = offset, endIndex = offset + length)
        }
        if (endPos > logicalSize) {
            logicalSize = endPos
        }
        return length
    }

    override fun truncate(newSize: Long) {
        checkOpen()
        require(newSize in 0L..Int.MAX_VALUE.toLong()) { "Invalid truncate size: $newSize" }
        val target = newSize.toInt()
        if (target < logicalSize) {
            buf.fill(0, target, logicalSize)
            logicalSize = target
        } else if (target > logicalSize) {
            if (target > buf.size) {
                buf = buf.copyOf(target)
            }
            buf.fill(0, logicalSize, target)
            logicalSize = target
        }
    }

    override fun flush() {
        checkOpen()
    }

    override fun close() {
        closed = true
    }

    /** Returns a defensive copy of the current backing bytes (`0 until size`). */
    public fun toByteArray(): ByteArray {
        checkOpen()
        return buf.copyOf(logicalSize)
    }

    /** Overwrites bytes at [offset] with [src], for simulating torn writes in crash tests. */
    public fun copyBytes(offset: Long, src: ByteArray) {
        writeAt(offset, src, 0, src.size)
    }

    private fun checkOpen() {
        if (closed) throw StoreException("SyncFileHandle already closed")
    }
}

/**
 * Single-file [Directory] over a [SyncFileHandle] using alternating A/B CRC-verified superblocks
 * and an append-only payload + directory-table log.
 *
 * Designed for environments such as browser Web Workers (OPFS `FileSystemSyncAccessHandle`) where
 * individual directory fsync and atomic multi-file POSIX renames are unavailable.
 */
public open class SyncFileContainerDirectory(
    private val handle: SyncFileHandle,
) : Directory() {
    private data class Extent(
        val offset: Long,
        val length: Long,
    )

    private data class SuperblockCandidate(
        val generation: Long,
        val writeCursor: Long,
        val files: Map<String, Extent>,
    )

    private val files = mutableMapOf<String, Extent>()
    private val pendingFiles = mutableSetOf<String>()
    private val activeLocks = mutableSetOf<String>()
    private var generation: Long = 0L
    private var writeCursor: Long = DATA_START_OFFSET
    private var tempCounter: Long = 0L
    private var closed: Boolean = false

    init {
        val initialSize = handle.size
        if (initialSize >= DATA_START_OFFSET) {
            val candA = tryLoadCandidate(SUPERBLOCK_A_OFFSET, initialSize)
            val candB = tryLoadCandidate(SUPERBLOCK_B_OFFSET, initialSize)
            val winner = when {
                candA != null && candB != null -> if (candA.generation >= candB.generation) candA else candB
                candA != null -> candA
                candB != null -> candB
                else -> throw CorruptIndexException("No valid container superblock found (size=$initialSize)")
            }
            generation = winner.generation
            writeCursor = winner.writeCursor
            files.putAll(winner.files)
        }
    }

    override fun listAll(): List<String> {
        checkOpen()
        return files.keys.sorted()
    }

    override fun fileLength(name: String): Long {
        checkOpen()
        validateFileName(name)
        return (files[name] ?: throw FileNotFoundStoreException("File not found: $name")).length
    }

    override fun deleteFile(name: String) {
        checkOpen()
        validateFileName(name)
        if (files.remove(name) == null) {
            throw FileNotFoundStoreException("File not found: $name")
        }
    }

    override fun openInput(name: String): IndexInput {
        checkOpen()
        validateFileName(name)
        val extent = files[name] ?: throw FileNotFoundStoreException("File not found: $name")
        return BufferedIndexInput(
            resourceDescription = "SyncFileContainerIndexInput(name=$name)",
            source = ContainerRandomAccessSource(extent),
        )
    }

    override fun createOutput(name: String): IndexOutput {
        checkOpen()
        validateFileName(name)
        if (name in files || name in pendingFiles) {
            throw FileAlreadyExistsStoreException("File already exists: $name")
        }
        return ContainerIndexOutput(name)
    }

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput {
        checkOpen()
        while (true) {
            val idx = tempCounter++
            val candidate = if (suffix.isEmpty()) "${prefix}_$idx.tmp" else "${prefix}_${suffix}_$idx.tmp"
            validateFileName(candidate)
            if (candidate !in files && candidate !in pendingFiles) {
                return ContainerIndexOutput(candidate)
            }
        }
    }

    override fun rename(source: String, dest: String) {
        checkOpen()
        validateFileName(source)
        validateFileName(dest)
        val extent = files.remove(source) ?: throw FileNotFoundStoreException("Source not found: $source")
        files[dest] = extent
    }

    override fun sync(names: Collection<String>) {
        checkOpen()
        for (name in names) {
            validateFileName(name)
            if (name !in files) {
                throw FileNotFoundStoreException("File not found for sync: $name")
            }
        }
        handle.flush()
    }

    override fun syncMetaData() {
        checkOpen()
        handle.flush()

        val tableBody = ByteArrayDataOutput()
        val sortedNames = files.keys.sorted()
        tableBody.writeInt(sortedNames.size)
        for (name in sortedNames) {
            val ext = files.getValue(name)
            tableBody.writeString(name)
            tableBody.writeLong(ext.offset)
            tableBody.writeLong(ext.length)
        }
        val bodyBytes = tableBody.toByteArray()
        val tableOut = ByteArrayDataOutput(bodyBytes.size + 4)
        tableOut.writeBytes(bodyBytes, 0, bodyBytes.size)
        tableOut.writeInt(Crc32.compute(bodyBytes).toInt())
        val tableBytes = tableOut.toByteArray()

        val tableOffset = writeCursor
        writeExact(tableOffset, tableBytes)
        writeCursor += tableBytes.size.toLong()
        handle.flush()

        val nextGeneration = generation + 1L
        val sbHeader = ByteArrayDataOutput(SUPERBLOCK_RECORD_SIZE)
        sbHeader.writeInt(MAGIC)
        sbHeader.writeInt(FORMAT_VERSION)
        sbHeader.writeLong(nextGeneration)
        sbHeader.writeLong(tableOffset)
        sbHeader.writeInt(tableBytes.size)
        sbHeader.writeLong(writeCursor)
        val sbPrefix = sbHeader.toByteArray()
        val sbOut = ByteArrayDataOutput(SUPERBLOCK_RECORD_SIZE)
        sbOut.writeBytes(sbPrefix, 0, sbPrefix.size)
        sbOut.writeInt(Crc32.compute(sbPrefix).toInt())
        val sbBytes = sbOut.toByteArray()

        val slotOffset = if ((nextGeneration and 1L) == 1L) SUPERBLOCK_A_OFFSET else SUPERBLOCK_B_OFFSET
        writeExact(slotOffset, sbBytes)
        handle.flush()
        generation = nextGeneration
    }

    override fun obtainLock(name: String): DirectoryLock {
        checkOpen()
        validateFileName(name)
        if (!activeLocks.add(name)) {
            throw LockObtainFailedException("Lock already held: $name")
        }
        return ContainerLock(name)
    }

    override fun close() {
        if (closed) return
        closed = true
        handle.close()
    }

    private fun tryLoadCandidate(slotOffset: Long, containerSize: Long): SuperblockCandidate? {
        if (slotOffset + SUPERBLOCK_RECORD_SIZE > containerSize) return null
        return try {
            val sbBytes = readExact(slotOffset, SUPERBLOCK_RECORD_SIZE)
            val input = ByteArrayDataInput(sbBytes)
            val magic = input.readInt()
            val version = input.readInt()
            val candGen = input.readLong()
            val tableOffset = input.readLong()
            val tableLength = input.readInt()
            val candWriteCursor = input.readLong()
            val expectedCrc = input.readInt()
            val actualCrc = Crc32.compute(sbBytes, 0, SUPERBLOCK_RECORD_SIZE - 4).toInt()

            if (magic != MAGIC || version != FORMAT_VERSION || candGen < 0L || expectedCrc != actualCrc) {
                return null
            }
            if (tableOffset < DATA_START_OFFSET || tableLength < 8 ||
                tableOffset + tableLength.toLong() > containerSize ||
                candWriteCursor < tableOffset + tableLength.toLong()
            ) {
                return null
            }

            val tableBytes = readExact(tableOffset, tableLength)
            val tablePayloadLen = tableLength - 4
            val expectedTableCrc = ByteArrayDataInput(tableBytes, tablePayloadLen, 4).readInt()
            val actualTableCrc = Crc32.compute(tableBytes, 0, tablePayloadLen).toInt()
            if (expectedTableCrc != actualTableCrc) return null

            val tableIn = ByteArrayDataInput(tableBytes, 0, tablePayloadLen)
            val entryCount = tableIn.readInt()
            if (entryCount < 0) return null
            val loaded = LinkedHashMap<String, Extent>(entryCount)
            for (i in 0 until entryCount) {
                val name = tableIn.readString()
                validateFileName(name)
                val extOffset = tableIn.readLong()
                val extLength = tableIn.readLong()
                if (extOffset < DATA_START_OFFSET || extLength < 0L || extOffset + extLength > tableOffset) {
                    return null
                }
                loaded[name] = Extent(extOffset, extLength)
            }
            if (tableIn.position != tablePayloadLen) return null
            SuperblockCandidate(candGen, candWriteCursor, loaded)
        } catch (_: Throwable) {
            null
        }
    }

    private fun readExact(position: Long, length: Int): ByteArray {
        val dest = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = handle.readAt(position + read, dest, read, length - read)
            if (n <= 0) {
                throw EndOfFileException("Unexpected EOF at ${position + read} (wanted $length bytes)")
            }
            read += n
        }
        return dest
    }

    private fun writeExact(position: Long, src: ByteArray) {
        var written = 0
        while (written < src.size) {
            val n = handle.writeAt(position + written, src, written, src.size - written)
            if (n <= 0) {
                throw StoreException("Failed to write container bytes at ${position + written}")
            }
            written += n
        }
    }

    private fun validateFileName(name: String) {
        require(name.isNotEmpty() && !name.contains('/') && !name.contains('\\') && name != "." && name != "..") {
            "Invalid flat directory filename: '$name'"
        }
    }

    private fun checkOpen() {
        if (closed) throw StoreException("Directory already closed")
    }

    private inner class ContainerRandomAccessSource(
        private val extent: Extent,
    ) : RandomAccessSource {
        override val length: Long get() = extent.length

        override fun readFullyAt(position: Long, dest: ByteArray, offset: Int, length: Int) {
            checkOpen()
            if (position < 0L || position + length > extent.length) {
                throw EndOfFileException("Read past EOF: pos=$position len=$length size=${extent.length}")
            }
            if (length == 0) return
            var totalRead = 0
            while (totalRead < length) {
                val n = handle.readAt(
                    extent.offset + position + totalRead,
                    dest,
                    offset + totalRead,
                    length - totalRead,
                )
                if (n <= 0) {
                    throw EndOfFileException("Unexpected EOF at ${position + totalRead}")
                }
                totalRead += n
            }
        }

        override fun close() = Unit
    }

    private inner class ContainerIndexOutput(name: String) :
        IndexOutput("SyncFileContainerIndexOutput(name=$name)", name) {
        private val out = ByteArrayDataOutput()
        private val crc = Crc32()
        private var outputClosed = false

        init {
            pendingFiles.add(name)
        }

        override val filePointer: Long get() = out.size.toLong()
        override val checksum: Long get() = crc.value

        override fun writeByte(b: Byte) {
            checkOutputOpen()
            out.writeByte(b)
            crc.update(b)
        }

        override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
            checkOutputOpen()
            out.writeBytes(src, offset, length)
            if (length > 0) crc.update(src, offset, length)
        }

        override fun close() {
            if (outputClosed) return
            outputClosed = true
            try {
                checkOpen()
                val bytes = out.toByteArray()
                val offset = writeCursor
                writeExact(offset, bytes)
                writeCursor += bytes.size.toLong()
                files[name] = Extent(offset, bytes.size.toLong())
            } finally {
                pendingFiles.remove(name)
            }
        }

        private fun checkOutputOpen() {
            checkOpen()
            if (outputClosed) throw StoreException("IndexOutput already closed: $name")
        }
    }

    private inner class ContainerLock(private val lockName: String) : DirectoryLock {
        private var released = false

        override fun ensureValid() {
            if (closed || released || lockName !in activeLocks) {
                throw LockObtainFailedException("Lock is no longer valid: $lockName")
            }
        }

        override fun close() {
            if (!released) {
                released = true
                activeLocks.remove(lockName)
            }
        }
    }

    public companion object {
        /** Byte size reserved for each superblock slot (`4096`). */
        public const val SUPERBLOCK_SIZE: Int = 4096

        /** Byte offset of Superblock slot A (`0`). */
        public const val SUPERBLOCK_A_OFFSET: Long = 0L

        /** Byte offset of Superblock slot B (`4096`). */
        public const val SUPERBLOCK_B_OFFSET: Long = 4096L

        /** Start offset of the append-only payload and directory-table region (`8192`). */
        public const val DATA_START_OFFSET: Long = 8192L

        /** Magic header identifying a Kucene sync-file container (`"KOPF"`). */
        public const val MAGIC: Int = 0x4B4F5046

        /** Format version (`1`). */
        public const val FORMAT_VERSION: Int = 1

        private const val SUPERBLOCK_RECORD_SIZE: Int = 40
    }
}
