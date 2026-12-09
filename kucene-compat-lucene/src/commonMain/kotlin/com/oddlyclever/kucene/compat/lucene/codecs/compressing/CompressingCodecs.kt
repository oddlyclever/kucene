package com.oddlyclever.kucene.compat.lucene.codecs.compressing

import com.oddlyclever.kucene.compat.lucene.Deflate
import com.oddlyclever.kucene.compat.lucene.LZ4
import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteBuffersDataInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.index.MergeState

/**
 * Compresses buffered codec blocks directly to a [DataOutput], matching Apache Lucene's
 * `org.apache.lucene.codecs.compressing.Compressor`.
 */
public abstract class Compressor protected constructor() : AutoCloseable {
    /**
     * Compresses all remaining bytes from [buffersInput] and writes the compressed frame to [out].
     */
    public abstract fun compress(buffersInput: ByteBuffersDataInput, out: DataOutput)

    /**
     * Compresses the slice `[offset, offset + length)` of [bytes] to [out].
     */
    public open fun compress(
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size - offset,
        out: DataOutput,
    ) {
        val slice = if (offset == 0 && length == bytes.size) bytes else bytes.copyOfRange(offset, offset + length)
        compress(ByteBuffersDataInput(listOf(slice)), out)
    }

    override fun close() {}
}

/**
 * Decompresses blocks produced by a matching [Compressor], matching Apache Lucene's
 * `org.apache.lucene.codecs.compressing.Decompressor`.
 */
public abstract class Decompressor protected constructor() {
    /**
     * Decompresses at least `[offset, offset + length)` of a block whose uncompressed size is
     * [originalLength] from [input] into [bytes].
     *
     * Note: Implementations may decode up to `offset + length` (or the full block) into
     * `bytes.bytes()` starting at index `0`, leaving valid slice bounds at `[offset, offset + length)`
     * or compacted at `[0, length)` depending on whether callers read via [decompressSlice].
     */
    public abstract fun decompress(
        input: DataInput,
        originalLength: Int,
        offset: Int,
        length: Int,
        bytes: BytesRefBuilder,
    )

    /**
     * Decompresses `[offset, offset + length)` of a block of [originalLength] bytes from [input]
     * and returns it as a [BytesRef] slice.
     */
    public fun decompressSlice(
        input: DataInput,
        originalLength: Int,
        offset: Int = 0,
        length: Int = originalLength - offset,
    ): BytesRef {
        val builder = BytesRefBuilder()
        decompress(input, originalLength, offset, length, builder)
        return builder.get()
    }

    /** Returns a stateful copy safe for concurrent use by another thread or reader. */
    public abstract fun clone(): Decompressor
}

/**
 * Factory and presets for stored-fields and term-vectors block compression, matching Apache
 * Lucene's `org.apache.lucene.codecs.compressing.CompressionMode`.
 */
public abstract class CompressionMode protected constructor() {
    /** Returns a new [Compressor] instance for this mode. */
    public abstract fun newCompressor(): Compressor

    /** Returns a new [Decompressor] instance for this mode. */
    public abstract fun newDecompressor(): Decompressor

    public companion object {
        /** Fast LZ4 block compression and decompression. */
        public val FAST: CompressionMode = object : CompressionMode() {
            override fun newCompressor(): Compressor = LZ4FastCompressor()
            override fun newDecompressor(): Decompressor = LZ4FastDecompressor()
            override fun toString(): String = "FAST"
        }

        /** Fast LZ4 decompression paired with higher-ratio LZ4HC compression. */
        public val FAST_DECOMPRESSION: CompressionMode = object : CompressionMode() {
            override fun newCompressor(): Compressor = LZ4HighCompressor()
            override fun newDecompressor(): Decompressor = LZ4FastDecompressor()
            override fun toString(): String = "FAST_DECOMPRESSION"
        }

        /** Raw DEFLATE compression optimizing ratio over speed. */
        public val HIGH_COMPRESSION: CompressionMode = object : CompressionMode() {
            override fun newCompressor(): Compressor = DeflateCompressor()
            override fun newDecompressor(): Decompressor = DeflateDecompressor()
            override fun toString(): String = "HIGH_COMPRESSION"
        }
    }
}

private fun readRemainingBytes(input: ByteBuffersDataInput): ByteArray {
    val remaining = (input.length - input.position()).toInt()
    if (remaining <= 0) return ByteArray(0)
    val bytes = ByteArray(remaining)
    input.readBytes(bytes, 0, remaining)
    return bytes
}

private class LZ4FastCompressor : Compressor() {
    private val ht = LZ4.FastCompressionHashTable()

    override fun compress(buffersInput: ByteBuffersDataInput, out: DataOutput) {
        val bytes = readRemainingBytes(buffersInput)
        LZ4.compressWithDictionary(bytes, 0, 0, bytes.size, out, ht)
    }
}

private class LZ4HighCompressor : Compressor() {
    private val ht = LZ4.HighCompressionHashTable()

    override fun compress(buffersInput: ByteBuffersDataInput, out: DataOutput) {
        val bytes = readRemainingBytes(buffersInput)
        LZ4.compressWithDictionary(bytes, 0, 0, bytes.size, out, ht)
    }
}

private class LZ4FastDecompressor : Decompressor() {
    override fun decompress(
        input: DataInput,
        originalLength: Int,
        offset: Int,
        length: Int,
        bytes: BytesRefBuilder,
    ) {
        if (offset + length > originalLength) {
            throw IllegalArgumentException(
                "Requested slice [$offset, ${offset + length}) exceeds originalLength=$originalLength",
            )
        }
        // LZ4 sequences spanning the requested slice may emit bytes up to originalLength.
        val required = originalLength + 15
        bytes.grow(required)
        val buffer = bytes.bytes()
        val decompressedLen = LZ4.decompress(input, originalLength, buffer, 0)
        if (decompressedLen > originalLength) {
            throw CorruptIndexException(
                "Jump past EOF: decompressedLen=$decompressedLen > originalLength=$originalLength",
            )
        }
        bytes.copyBytes(buffer, offset, length)
    }

    override fun clone(): Decompressor = LZ4FastDecompressor()
}

private class DeflateCompressor : Compressor() {
    override fun compress(buffersInput: ByteBuffersDataInput, out: DataOutput) {
        val bytes = readRemainingBytes(buffersInput)
        if (bytes.isEmpty()) {
            out.writeVInt(0)
            return
        }
        val compressed = Deflate.deflate(bytes, 0, bytes.size)
        out.writeVInt(compressed.size)
        out.writeBytes(compressed, 0, compressed.size)
    }
}

private class DeflateDecompressor : Decompressor() {
    override fun decompress(
        input: DataInput,
        originalLength: Int,
        offset: Int,
        length: Int,
        bytes: BytesRefBuilder,
    ) {
        if (offset + length > originalLength) {
            throw IllegalArgumentException(
                "Requested slice [$offset, ${offset + length}) exceeds originalLength=$originalLength",
            )
        }
        if (length == 0) {
            bytes.clear()
            return
        }
        val compressedLength = input.readVInt()
        if (compressedLength == 0) {
            bytes.clear()
            return
        }
        val compressed = ByteArray(compressedLength)
        input.readBytes(compressed, 0, compressedLength)
        val inflated = try {
            Deflate.inflate(compressed, 0, compressedLength)
        } catch (e: IllegalArgumentException) {
            throw CorruptIndexException("Invalid DEFLATE stream: ${e.message}", e)
        } catch (e: IllegalStateException) {
            throw CorruptIndexException("Corrupt DEFLATE stream: ${e.message}", e)
        }
        if (inflated.size != originalLength) {
            throw CorruptIndexException(
                "Unexpected uncompressed length: expected=$originalLength, actual=${inflated.size}",
            )
        }
        bytes.copyBytes(inflated, offset, length)
    }

    override fun clone(): Decompressor = DeflateDecompressor()
}

/**
 * Computes which source readers in a [MergeState] have identical field-number-to-name mappings to
 * [MergeState.mergeFieldInfos], enabling bulk compressed-block copies during merges, matching
 * Apache Lucene's `org.apache.lucene.codecs.compressing.MatchingReaders`.
 */
public open class MatchingReaders(mergeState: MergeState) {
    /** Per-reader flags where `true` indicates bulk-copy compatibility with the merged schema. */
    public val matchingReaders: BooleanArray

    /** Total number of matching readers in [matchingReaders]. */
    public val count: Int

    init {
        val numReaders = mergeState.maxDocs.size
        val matched = BooleanArray(numReaders)
        var matchedCount = 0
        val mergeInfos = mergeState.mergeFieldInfos

        for (i in 0 until numReaders) {
            var allMatch = true
            for (fi in mergeState.fieldInfos[i]) {
                val other = mergeInfos?.fieldInfo(fi.number)
                if (other == null || other.name != fi.name) {
                    allMatch = false
                    break
                }
            }
            if (allMatch) {
                matched[i] = true
                matchedCount++
            }
        }
        this.matchingReaders = matched
        this.count = matchedCount

        if (mergeState.infoStream.isEnabled("SM")) {
            mergeState.infoStream.message("SM", "merge store matchedCount=$count vs $numReaders")
            if (count != numReaders) {
                mergeState.infoStream.message("SM", "${numReaders - count} non-bulk merges")
            }
        }
    }
}
