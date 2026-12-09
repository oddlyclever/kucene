package com.oddlyclever.kucene.store

import java.io.IOException
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * Memory-mapped filesystem [Directory] using Java 21 FFM [MemorySegment] and [Arena.ofShared]
 * for deterministic unmapping on [IndexInput.close].
 */
public class MMapDirectory(
    root: Path,
    public val maxChunkSize: Long = DEFAULT_MAX_CHUNK_SIZE,
) : FileChannelDirectory(root) {
    init {
        require(
            maxChunkSize in MIN_CHUNK_SIZE..DEFAULT_MAX_CHUNK_SIZE &&
                (maxChunkSize and (maxChunkSize - 1L)) == 0L,
        ) {
            "maxChunkSize must be a power of two in [$MIN_CHUNK_SIZE, $DEFAULT_MAX_CHUNK_SIZE]: $maxChunkSize"
        }
    }

    override fun openInput(name: String): IndexInput {
        val file = resolveSafe(name)
        val desc = "MMapIndexInput(path=$file)"
        val channel = try {
            FileChannel.open(file, StandardOpenOption.READ)
        } catch (e: NoSuchFileException) {
            throw FileNotFoundStoreException("File not found: $name", e)
        } catch (e: IOException) {
            throw StoreException("Failed to open mmap input $name", e)
        }

        val fileSize = try {
            channel.size()
        } catch (e: IOException) {
            try {
                channel.close()
            } catch (_: IOException) {
            }
            throw StoreException("Failed to read size for $name", e)
        }

        if (fileSize == 0L) {
            try {
                channel.close()
            } catch (e: IOException) {
                throw StoreException("Failed to close FileChannel for empty file $name", e)
            }
            return MemorySegmentIndexInput(
                resourceDescription = desc,
                arena = null,
                segments = emptyArray(),
                maxChunkSize = maxChunkSize,
                baseOffset = 0L,
                length = 0L,
                isClone = false,
            )
        }

        val arena = Arena.ofShared()
        try {
            val numChunks = ((fileSize - 1L) / maxChunkSize + 1L).toInt()
            val segments = Array(numChunks) { idx ->
                val offset = idx.toLong() * maxChunkSize
                val chunkLen = minOf(maxChunkSize, fileSize - offset)
                channel.map(FileChannel.MapMode.READ_ONLY, offset, chunkLen, arena)
            }
            return MemorySegmentIndexInput(
                resourceDescription = desc,
                arena = arena,
                segments = segments,
                maxChunkSize = maxChunkSize,
                baseOffset = 0L,
                length = fileSize,
                isClone = false,
            )
        } catch (t: Throwable) {
            try {
                arena.close()
            } catch (_: Throwable) {
            }
            if (t is StoreException) throw t
            throw StoreException("Failed to mmap $name (size=$fileSize, chunk=$maxChunkSize)", t)
        } finally {
            try {
                channel.close()
            } catch (_: IOException) {
            }
        }
    }

    private class MemorySegmentIndexInput(
        resourceDescription: String,
        private val arena: Arena?,
        private val segments: Array<MemorySegment>,
        private val maxChunkSize: Long,
        private val baseOffset: Long,
        override val length: Long,
        private val isClone: Boolean,
    ) : IndexInput(resourceDescription) {
        private val chunkShift: Int = maxChunkSize.countTrailingZeroBits()
        private val chunkMask: Long = maxChunkSize - 1L
        private var pos: Long = 0L
        private var closed: Boolean = false

        override val filePointer: Long get() = pos

        override fun seek(pos: Long) {
            ensureOpen()
            if (pos < 0L || pos > length) {
                throw EndOfFileException("Seek out of bounds: pos=$pos length=$length ($resourceDescription)")
            }
            this.pos = pos
        }

        override fun readByte(): Byte {
            ensureOpen()
            if (pos >= length) {
                throw EndOfFileException("Read past EOF at $pos ($resourceDescription)")
            }
            val absPos = baseOffset + pos
            val chunkIdx = (absPos ushr chunkShift).toInt()
            val chunkOff = absPos and chunkMask
            return try {
                val b = segments[chunkIdx].get(ValueLayout.JAVA_BYTE, chunkOff)
                pos++
                b
            } catch (e: IllegalStateException) {
                throw StoreException("MemorySegment closed during read ($resourceDescription)", e)
            }
        }

        override fun readShort(): Short {
            ensureOpen()
            if (pos + 2L > length) {
                throw EndOfFileException("Read past EOF at $pos ($resourceDescription)")
            }
            val absPos = baseOffset + pos
            val chunkIdx = (absPos ushr chunkShift).toInt()
            val chunkOff = absPos and chunkMask
            val seg = segments[chunkIdx]
            if (chunkOff + 2L <= seg.byteSize()) {
                return try {
                    val v = seg.get(SHORT_LE, chunkOff)
                    pos += 2L
                    v
                } catch (e: IllegalStateException) {
                    throw StoreException("MemorySegment closed during read ($resourceDescription)", e)
                }
            }
            return super.readShort()
        }

        override fun readInt(): Int {
            ensureOpen()
            if (pos + 4L > length) {
                throw EndOfFileException("Read past EOF at $pos ($resourceDescription)")
            }
            val absPos = baseOffset + pos
            val chunkIdx = (absPos ushr chunkShift).toInt()
            val chunkOff = absPos and chunkMask
            val seg = segments[chunkIdx]
            if (chunkOff + 4L <= seg.byteSize()) {
                return try {
                    val v = seg.get(INT_LE, chunkOff)
                    pos += 4L
                    v
                } catch (e: IllegalStateException) {
                    throw StoreException("MemorySegment closed during read ($resourceDescription)", e)
                }
            }
            return super.readInt()
        }

        override fun readBEInt(): Int {
            ensureOpen()
            if (pos + 4L > length) {
                throw EndOfFileException("Read past EOF at $pos ($resourceDescription)")
            }
            val absPos = baseOffset + pos
            val chunkIdx = (absPos ushr chunkShift).toInt()
            val chunkOff = absPos and chunkMask
            val seg = segments[chunkIdx]
            if (chunkOff + 4L <= seg.byteSize()) {
                return try {
                    val v = seg.get(INT_BE, chunkOff)
                    pos += 4L
                    v
                } catch (e: IllegalStateException) {
                    throw StoreException("MemorySegment closed during read ($resourceDescription)", e)
                }
            }
            return super.readBEInt()
        }

        override fun readLong(): Long {
            ensureOpen()
            if (pos + 8L > length) {
                throw EndOfFileException("Read past EOF at $pos ($resourceDescription)")
            }
            val absPos = baseOffset + pos
            val chunkIdx = (absPos ushr chunkShift).toInt()
            val chunkOff = absPos and chunkMask
            val seg = segments[chunkIdx]
            if (chunkOff + 8L <= seg.byteSize()) {
                return try {
                    val v = seg.get(LONG_LE, chunkOff)
                    pos += 8L
                    v
                } catch (e: IllegalStateException) {
                    throw StoreException("MemorySegment closed during read ($resourceDescription)", e)
                }
            }
            return super.readLong()
        }

        override fun readBELong(): Long {
            ensureOpen()
            if (pos + 8L > length) {
                throw EndOfFileException("Read past EOF at $pos ($resourceDescription)")
            }
            val absPos = baseOffset + pos
            val chunkIdx = (absPos ushr chunkShift).toInt()
            val chunkOff = absPos and chunkMask
            val seg = segments[chunkIdx]
            if (chunkOff + 8L <= seg.byteSize()) {
                return try {
                    val v = seg.get(LONG_BE, chunkOff)
                    pos += 8L
                    v
                } catch (e: IllegalStateException) {
                    throw StoreException("MemorySegment closed during read ($resourceDescription)", e)
                }
            }
            return super.readBELong()
        }

        override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
            ensureOpen()
            require(offset >= 0 && length >= 0 && offset + length <= dest.size) {
                "Invalid dest range: offset=$offset length=$length size=${dest.size}"
            }
            if (length == 0) return
            if (pos + length > this.length) {
                throw EndOfFileException("Read past EOF: pos=$pos len=$length length=${this.length} ($resourceDescription)")
            }
            var dstOff = offset
            var remaining = length
            while (remaining > 0) {
                val absPos = baseOffset + pos
                val chunkIdx = (absPos ushr chunkShift).toInt()
                val chunkOff = absPos and chunkMask
                val seg = segments[chunkIdx]
                val avail = minOf(remaining.toLong(), seg.byteSize() - chunkOff).toInt()
                try {
                    MemorySegment.copy(seg, ValueLayout.JAVA_BYTE, chunkOff, dest, dstOff, avail)
                } catch (e: IllegalStateException) {
                    throw StoreException("MemorySegment closed during read ($resourceDescription)", e)
                }
                pos += avail
                dstOff += avail
                remaining -= avail
            }
        }

        override fun clone(): IndexInput {
            ensureOpen()
            val copy = MemorySegmentIndexInput(
                resourceDescription = resourceDescription,
                arena = arena,
                segments = segments,
                maxChunkSize = maxChunkSize,
                baseOffset = baseOffset,
                length = length,
                isClone = true,
            )
            copy.seek(pos)
            return copy
        }

        override fun slice(sliceDescription: String, offset: Long, length: Long): IndexInput {
            ensureOpen()
            require(offset >= 0L && length >= 0L && offset + length <= this.length) {
                "Invalid slice: offset=$offset length=$length parentLength=${this.length}"
            }
            return MemorySegmentIndexInput(
                resourceDescription = "$resourceDescription[$sliceDescription]",
                arena = arena,
                segments = segments,
                maxChunkSize = maxChunkSize,
                baseOffset = baseOffset + offset,
                length = length,
                isClone = true,
            )
        }

        override fun close() {
            if (closed) return
            closed = true
            if (!isClone) {
                arena?.close()
            }
        }

        private fun ensureOpen() {
            if (closed || (arena != null && !arena.scope().isAlive)) {
                throw StoreException("IndexInput already closed or unmapped: $resourceDescription")
            }
        }

        private companion object {
            private val SHORT_LE: ValueLayout.OfShort =
                ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN)
            private val INT_LE: ValueLayout.OfInt =
                ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN)
            private val INT_BE: ValueLayout.OfInt =
                ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN)
            private val LONG_LE: ValueLayout.OfLong =
                ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN)
            private val LONG_BE: ValueLayout.OfLong =
                ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN)
        }
    }

    public companion object {
        /** Default maximum chunk size (`1 GiB`). */
        public const val DEFAULT_MAX_CHUNK_SIZE: Long = 1L shl 30

        /** Minimum allowed chunk size (`4 KiB`). */
        public const val MIN_CHUNK_SIZE: Long = 4096L
    }
}

/**
 * Opens an [MMapDirectory] rooted at [path] with optional [maxChunkSize].
 */
public fun openMMapDirectory(
    path: String,
    maxChunkSize: Long = MMapDirectory.DEFAULT_MAX_CHUNK_SIZE,
): MMapDirectory = MMapDirectory(Path.of(path), maxChunkSize)
