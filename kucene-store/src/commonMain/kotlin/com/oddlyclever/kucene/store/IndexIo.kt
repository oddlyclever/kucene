package com.oddlyclever.kucene.store

/**
 * Stateless, thread-safe positional byte source implemented per platform (`FileChannel` on JVM/Android,
 * `pread` on POSIX native, `MemorySegment`/`mmap`, or in-memory `ByteArray`).
 */
public interface RandomAccessSource : AutoCloseable {
    /** Total length in bytes. */
    public val length: Long

    /**
     * Reads exactly [length] bytes starting at [position] into [dest] at [offset].
     *
     * @throws EndOfFileException if `position < 0` or `position + length > this.length`.
     */
    public fun readFullyAt(position: Long, dest: ByteArray, offset: Int = 0, length: Int = dest.size - offset)
}

/**
 * Random-access, synchronous file input stream with independent cursor [clone] and bounded [slice].
 *
 * Closing a cloned or sliced [IndexInput] must not close the parent's underlying file handle.
 */
public abstract class IndexInput(
    public val resourceDescription: String,
) : DataInput(), AutoCloseable {
    /** Total length of this input (or slice) in bytes. */
    public abstract val length: Long

    /** Current zero-based byte position within this input (or slice). */
    public abstract val filePointer: Long

    /** Repositions [filePointer] to [pos] (`0 <= pos <= length`). */
    public abstract fun seek(pos: Long)

    /**
     * Advances [filePointer] forward by [numBytes] (`numBytes >= 0`), matching Apache Lucene's
     * `IndexInput.skipBytes`.
     */
    override fun skipBytes(numBytes: Long) {
        require(numBytes >= 0L) { "numBytes must be >= 0, got $numBytes" }
        seek(filePointer + numBytes)
    }

    /** Returns an independent cursor over the same immutable backing data at the current position. */
    public abstract fun clone(): IndexInput

    /** Returns an independent bounded view over `[offset, offset + length)`. */
    public abstract fun slice(sliceDescription: String, offset: Long, length: Long): IndexInput

    /**
     * Creates a new random-access view over `[offset, offset + length)` independent from this
     * input, matching Apache Lucene's `IndexInput.randomAccessSlice`.
     */
    public open fun randomAccessSlice(offset: Long, length: Long): RandomAccessInput {
        val sliceInput = slice("randomaccess", offset, length)
        if (sliceInput is RandomAccessInput) {
            return sliceInput
        }
        return object : RandomAccessInput {
            override val length: Long
                get() = sliceInput.length

            override fun readByte(pos: Long): Byte {
                sliceInput.seek(pos)
                return sliceInput.readByte()
            }

            override fun readBytes(pos: Long, bytes: ByteArray, offset: Int, length: Int) {
                sliceInput.seek(pos)
                sliceInput.readBytes(bytes, offset, length)
            }

            override fun readShort(pos: Long): Short {
                sliceInput.seek(pos)
                return sliceInput.readShort()
            }

            override fun readInt(pos: Long): Int {
                sliceInput.seek(pos)
                return sliceInput.readInt()
            }

            override fun readLong(pos: Long): Long {
                sliceInput.seek(pos)
                return sliceInput.readLong()
            }

            override fun prefetch(offset: Long, length: Long) {
                sliceInput.prefetch(offset, length)
            }

            override fun isLoaded(): Boolean? = sliceInput.isLoaded()

            override fun toString(): String = "RandomAccessInput($resourceDescription)"
        }
    }

    /**
     * Hints that `[offset, offset + length)` may be read soon; default implementation is a no-op,
     * matching Apache Lucene's `IndexInput.prefetch`.
     */
    public open fun prefetch(offset: Long, length: Long) {}

    /**
     * Updates the [IOContext] to advise future read access patterns, matching Apache Lucene's
     * `IndexInput.updateIOContext`. Default implementation is a no-op.
     */
    public open fun updateIOContext(context: IOContext) {}

    /**
     * Returns whether this input remains efficient for reads under [context], matching Apache
     * Lucene's `IndexInput.isEfficientFor`. Default implementation returns `true`.
     */
    public open fun isEfficientFor(context: IOContext): Boolean = true

    /**
     * Returns whether backing storage is likely resident in physical memory, or `null` if unknown,
     * matching Apache Lucene's `IndexInput.isLoaded`.
     */
    public open fun isLoaded(): Boolean? = null
}

/**
 * Shared buffered [IndexInput] layered over a stateless [RandomAccessSource].
 */
public class BufferedIndexInput(
    resourceDescription: String,
    private val source: RandomAccessSource,
    private val baseOffset: Long = 0L,
    override val length: Long = source.length - baseOffset,
    private val bufferSize: Int = DEFAULT_BUFFER_SIZE,
    private val isClone: Boolean = false,
) : IndexInput(resourceDescription) {
    private val buffer = ByteArray(bufferSize.coerceAtLeast(64))
    private var bufferStart = 0L
    private var bufferLength = 0
    private var bufferPos = 0
    private var closed = false

    init {
        require(baseOffset >= 0L && length >= 0L && baseOffset + length <= source.length) {
            "Invalid slice bounds: baseOffset=$baseOffset length=$length sourceLength=${source.length}"
        }
    }

    override val filePointer: Long
        get() = bufferStart + bufferPos

    /**
     * Advances forward by reading [numBytes] through [readBytes] so the running [checksum] covers
     * skipped bytes.
     */
    override fun skipBytes(numBytes: Long) {
        require(numBytes >= 0L) { "numBytes must be non-negative: $numBytes" }
        var remaining = numBytes
        val scratch = ByteArray(minOf(4096L, numBytes).toInt())
        while (remaining > 0L) {
            val chunk = minOf(scratch.size.toLong(), remaining).toInt()
            readBytes(scratch, 0, chunk)
            remaining -= chunk
        }
    }

    override fun seek(pos: Long) {
        checkOpen()
        if (pos < 0L || pos > length) {
            throw EndOfFileException("Seek out of bounds: pos=$pos length=$length ($resourceDescription)")
        }
        if (pos >= bufferStart && pos < bufferStart + bufferLength) {
            bufferPos = (pos - bufferStart).toInt()
        } else {
            bufferStart = pos
            bufferPos = 0
            bufferLength = 0
        }
    }

    override fun readByte(): Byte {
        checkOpen()
        if (bufferPos >= bufferLength) {
            refill()
        }
        return buffer[bufferPos++]
    }

    override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
        checkOpen()
        require(offset >= 0 && length >= 0 && offset + length <= dest.size) {
            "Invalid dest range: offset=$offset length=$length size=${dest.size}"
        }
        if (length == 0) return

        val avail = bufferLength - bufferPos
        if (length <= avail) {
            buffer.copyInto(dest, destinationOffset = offset, startIndex = bufferPos, endIndex = bufferPos + length)
            bufferPos += length
            return
        }

        var dstOff = offset
        var remaining = length
        if (avail > 0) {
            buffer.copyInto(dest, destinationOffset = dstOff, startIndex = bufferPos, endIndex = bufferLength)
            bufferPos = bufferLength
            dstOff += avail
            remaining -= avail
        }

        val currentPos = filePointer
        if (currentPos + remaining > this.length) {
            throw EndOfFileException("Read past EOF: pos=$currentPos len=$remaining length=${this.length} ($resourceDescription)")
        }
        if (remaining >= buffer.size) {
            source.readFullyAt(baseOffset + currentPos, dest, dstOff, remaining)
            bufferStart = currentPos + remaining
            bufferPos = 0
            bufferLength = 0
        } else {
            refill()
            buffer.copyInto(dest, destinationOffset = dstOff, startIndex = bufferPos, endIndex = bufferPos + remaining)
            bufferPos += remaining
        }
    }

    override fun clone(): IndexInput {
        checkOpen()
        val copy = BufferedIndexInput(
            resourceDescription = resourceDescription,
            source = source,
            baseOffset = baseOffset,
            length = length,
            bufferSize = buffer.size,
            isClone = true,
        )
        copy.seek(filePointer)
        return copy
    }

    override fun slice(sliceDescription: String, offset: Long, length: Long): IndexInput {
        checkOpen()
        require(offset >= 0L && length >= 0L && offset + length <= this.length) {
            "Invalid slice: offset=$offset length=$length parentLength=${this.length}"
        }
        return BufferedIndexInput(
            resourceDescription = "$resourceDescription[$sliceDescription]",
            source = source,
            baseOffset = baseOffset + offset,
            length = length,
            bufferSize = buffer.size,
            isClone = true,
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        if (!isClone) {
            source.close()
        }
    }

    private fun refill() {
        val currentPos = filePointer
        val remaining = length - currentPos
        if (remaining <= 0L) {
            throw EndOfFileException("Read past EOF at $currentPos ($resourceDescription)")
        }
        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
        source.readFullyAt(baseOffset + currentPos, buffer, 0, toRead)
        bufferStart = currentPos
        bufferPos = 0
        bufferLength = toRead
    }

    private fun checkOpen() {
        if (closed) throw StoreException("IndexInput already closed: $resourceDescription")
    }

    public companion object {
        /** Default internal read buffer size in bytes (8 KiB). */
        public const val DEFAULT_BUFFER_SIZE: Int = 8192

        /**
         * Wraps `[offset, offset + length)` of [other] with buffering, matching Apache Lucene's
         * `BufferedIndexInput.wrap`.
         */
        public fun wrap(
            sliceDescription: String,
            other: IndexInput,
            offset: Long,
            length: Long,
        ): BufferedIndexInput {
            val sliceOffset = offset
            val sliceLength = length
            require(sliceOffset >= 0L && sliceLength >= 0L && sliceOffset <= other.length && sliceLength <= other.length - sliceOffset) {
                "slice() $sliceDescription out of bounds: offset=$sliceOffset, length=$sliceLength, parentLength=${other.length}"
            }
            val cloned = other.clone()
            val wrappedSource = object : RandomAccessSource {
                override val length: Long get() = sliceLength

                override fun readFullyAt(position: Long, dest: ByteArray, offset: Int, length: Int) {
                    if (position < 0L || length < 0 || position + length > sliceLength) {
                        throw EndOfFileException("read past EOF: pos=$position len=$length length=$sliceLength")
                    }
                    if (length == 0) return
                    cloned.seek(sliceOffset + position)
                    cloned.readBytes(dest, offset, length)
                }

                override fun close() {
                    cloned.close()
                }
            }
            return BufferedIndexInput(
                resourceDescription = "${other.resourceDescription} [slice=$sliceDescription]",
                source = wrappedSource,
                baseOffset = 0L,
                length = sliceLength,
            )
        }
    }
}

/**
 * [IndexInput] wrapper that tracks a running [Crc32] checksum across every byte read.
 */
public open class ChecksumIndexInput(
    /** Wrapped delegate input stream. */
    protected val delegate: IndexInput,
) : IndexInput(delegate.resourceDescription) {
    private val crc = Crc32()

    /** Current running CRC-32 checksum over all bytes read since open or last reset. */
    public open val checksum: Long get() = crc.value

    override val length: Long get() = delegate.length
    override val filePointer: Long get() = delegate.filePointer

    override fun readByte(): Byte {
        val b = delegate.readByte()
        crc.update(b)
        return b
    }

    override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
        delegate.readBytes(dest, offset, length)
        if (length > 0) {
            crc.update(dest, offset, length)
        }
    }

    /**
     * Advances forward by reading [numBytes] through [readBytes] so the running [checksum] covers
     * skipped bytes.
     */
    override fun skipBytes(numBytes: Long) {
        require(numBytes >= 0L) { "numBytes must be non-negative: $numBytes" }
        var remaining = numBytes
        val scratch = ByteArray(minOf(4096L, numBytes).toInt())
        while (remaining > 0L) {
            val chunk = minOf(scratch.size.toLong(), remaining).toInt()
            readBytes(scratch, 0, chunk)
            remaining -= chunk
        }
    }

    override fun seek(pos: Long) {
        val current = delegate.filePointer
        if (pos == current) return
        if (pos < current) {
            throw StoreException("ChecksumIndexInput cannot seek backwards from $current to $pos")
        }
        skipBytes(pos - current)
    }

    override fun clone(): IndexInput = throw UnsupportedOperationException("Cannot clone ChecksumIndexInput")

    override fun slice(sliceDescription: String, offset: Long, length: Long): IndexInput =
        throw UnsupportedOperationException("Cannot slice ChecksumIndexInput")

    override fun close() {
        delegate.close()
    }
}

/**
 * Sequential write-once output stream for a file inside a [Directory], maintaining a running CRC-32
 * checksum over every written byte.
 */
public abstract class IndexOutput(
    public val resourceDescription: String,
    public val name: String,
) : DataOutput(), AutoCloseable {
    /** Current zero-based byte offset written so far. */
    public abstract val filePointer: Long

    /** Current running CRC-32 checksum over all bytes written so far. */
    public abstract val checksum: Long

    /**
     * Writes zero bytes until [filePointer] is a multiple of [alignmentBytes], returning the new pointer, like
     * Lucene's `IndexOutput.alignFilePointer`.
     */
    public fun alignFilePointer(alignmentBytes: Int): Long {
        val aligned = alignOffset(filePointer, alignmentBytes)
        repeat((aligned - filePointer).toInt()) { writeByte(0) }
        return aligned
    }

    public companion object {
        /**
         * [offset] rounded up to a multiple of [alignmentBytes], a power of two, like Lucene's
         * `IndexOutput.alignOffset`.
         */
        public fun alignOffset(offset: Long, alignmentBytes: Int): Long {
            require(offset >= 0L) { "Offset must be positive" }
            require(alignmentBytes > 0 && alignmentBytes.countOneBits() == 1) { "Alignment must be a power of 2" }
            return (offset - 1L + alignmentBytes) and (-alignmentBytes).toLong()
        }
    }
}

internal class ByteArrayRandomAccessSource(
    private val data: ByteArray,
) : RandomAccessSource {
    override val length: Long get() = data.size.toLong()

    override fun readFullyAt(position: Long, dest: ByteArray, offset: Int, length: Int) {
        if (position < 0L || position + length > data.size.toLong()) {
            throw EndOfFileException("Read out of bounds: pos=$position len=$length size=${data.size}")
        }
        if (length == 0) return
        val start = position.toInt()
        data.copyInto(dest, destinationOffset = offset, startIndex = start, endIndex = start + length)
    }

    override fun close() = Unit
}
