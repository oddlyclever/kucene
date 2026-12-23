package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ArrayUtil
import com.oddlyclever.kucene.store.ChecksumIndexInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.EndOfFileException
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput

/**
 * Utility helpers for BKD tree construction (common prefix computation and fixed-width byte-slice
 * equality), matching Apache Lucene's `org.apache.lucene.util.bkd.BKDUtil`.
 */
public object BKDUtil {
    /** Fixed-width byte-slice equality predicate. */
    public fun interface ByteArrayPredicate {
        /** Returns `true` if `a[aOffset until aOffset + n]` equals `b[bOffset until bOffset + n]`. */
        public fun test(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int): Boolean
    }

    /**
     * Returns an unsigned common-prefix-length computer comparing [numBytes] consecutive bytes,
     * with fast paths for 4-byte (`Int`/`Float`) and 8-byte (`Long`/`Double`) dimensions.
     */
    public fun getPrefixLengthComparator(numBytes: Int): ArrayUtil.ByteArrayComparator = when (numBytes) {
        Long.SIZE_BYTES -> ArrayUtil.ByteArrayComparator(::commonPrefixLength8)
        Int.SIZE_BYTES -> ArrayUtil.ByteArrayComparator(::commonPrefixLength4)
        else -> ArrayUtil.ByteArrayComparator { a, aOffset, b, bOffset ->
            commonPrefixLengthN(a, aOffset, b, bOffset, numBytes)
        }
    }

    /** Returns the length of the common byte prefix (`0..8`) across the next 8 bytes. */
    public fun commonPrefixLength8(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int): Int {
        val aLong = readBELong(a, aOffset)
        val bLong = readBELong(b, bOffset)
        return (aLong xor bLong).countLeadingZeroBits() ushr 3
    }

    /** Returns the length of the common byte prefix (`0..4`) across the next 4 bytes. */
    public fun commonPrefixLength4(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int): Int {
        val aInt = readBEInt(a, aOffset)
        val bInt = readBEInt(b, bOffset)
        return (aInt xor bInt).countLeadingZeroBits() ushr 3
    }

    /** Returns the length of the common byte prefix (`0..numBytes`) across [numBytes] bytes. */
    public fun commonPrefixLengthN(
        a: ByteArray,
        aOffset: Int,
        b: ByteArray,
        bOffset: Int,
        numBytes: Int,
    ): Int {
        for (i in 0 until numBytes) {
            if (a[aOffset + i] != b[bOffset + i]) {
                return i
            }
        }
        return numBytes
    }

    /**
     * Returns a predicate testing equality across [numBytes] consecutive bytes, with fast paths
     * for 4-byte and 8-byte dimensions.
     */
    public fun getEqualsPredicate(numBytes: Int): ByteArrayPredicate = when (numBytes) {
        Long.SIZE_BYTES -> ByteArrayPredicate(::equals8)
        Int.SIZE_BYTES -> ByteArrayPredicate(::equals4)
        else -> ByteArrayPredicate { a, aOffset, b, bOffset ->
            for (i in 0 until numBytes) {
                if (a[aOffset + i] != b[bOffset + i]) return@ByteArrayPredicate false
            }
            true
        }
    }

    /** Returns `true` iff the next 8 bytes in [a] at [aOffset] match [b] at [bOffset]. */
    public fun equals8(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int): Boolean =
        readBELong(a, aOffset) == readBELong(b, bOffset)

    /** Returns `true` iff the next 4 bytes in [a] at [aOffset] match [b] at [bOffset]. */
    public fun equals4(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int): Boolean =
        readBEInt(a, aOffset) == readBEInt(b, bOffset)

    internal fun readBEInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    internal fun writeBEInt(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr 24).toByte()
        bytes[offset + 1] = (value ushr 16).toByte()
        bytes[offset + 2] = (value ushr 8).toByte()
        bytes[offset + 3] = value.toByte()
    }

    internal fun readBELong(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFFL) shl 56) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 48) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 40) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 32) or
            ((bytes[offset + 4].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 5].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 6].toLong() and 0xFFL) shl 8) or
            (bytes[offset + 7].toLong() and 0xFFL)
}

/**
 * Reusable view of a single BKD point's packed bytes and document ID, matching Apache Lucene's
 * `org.apache.lucene.util.bkd.PointValue`.
 */
public interface PointValue {
    /** Returns the packed value bytes (`config.packedBytesLength` bytes). */
    public fun packedValue(): BytesRef

    /** Returns the document ID associated with this point. */
    public fun docID(): Int

    /**
     * Returns a slice holding both `packedValue` and big-endian 4-byte `docID`
     * (`config.bytesPerDoc` bytes).
     */
    public fun packedValueDocIDBytes(): BytesRef
}

/**
 * Forward cursor over stored BKD points, matching Apache Lucene's
 * `org.apache.lucene.util.bkd.PointReader`.
 */
public interface PointReader : AutoCloseable {
    /** Advances to the next point, returning `false` when exhausted. */
    public fun next(): Boolean

    /** Returns the current point value (valid only after [next] returns `true`). */
    public fun pointValue(): PointValue
}

/**
 * Sink for appending BKD `(packedValue, docID)` entries in on-heap or offline storage, matching
 * Apache Lucene's `org.apache.lucene.util.bkd.PointWriter`.
 */
public interface PointWriter : AutoCloseable {
    /** Appends a single point encoded as [packedValue] (`config.packedBytesLength`) and [docID]. */
    public fun append(packedValue: ByteArray, docID: Int)

    /** Appends an existing [pointValue] using its `packedValueDocIDBytes`. */
    public fun append(pointValue: PointValue)

    /** Returns a [PointReader] covering [length] entries starting at point index [start]. */
    public fun getReader(start: Long, length: Long): PointReader

    /** Returns the total number of points written so far. */
    public fun count(): Long

    /** Releases and deletes any temporary backing resources created by this writer. */
    public fun destroy()
}

/**
 * In-memory slice cursor over points stored in a [HeapPointWriter], matching Apache Lucene's
 * `org.apache.lucene.util.bkd.HeapPointReader`.
 */
public class HeapPointReader internal constructor(
    private val readValue: (Int) -> PointValue,
    start: Int,
    private val end: Int,
) : PointReader {
    private var curRead: Int = start - 1

    override fun next(): Boolean {
        curRead++
        return curRead < end
    }

    override fun pointValue(): PointValue = readValue(curRead)

    override fun close() {}
}

/**
 * Contiguous in-heap buffer storing up to [size] BKD points (`packedBytes + big-endian docID`),
 * matching Apache Lucene's `org.apache.lucene.util.bkd.HeapPointWriter`.
 */
public class HeapPointWriter(
    private val config: BkdConfig,
    /** Maximum capacity of points this writer can store. */
    public val size: Int,
) : PointWriter {
    private val block: ByteArray = ByteArray(config.bytesPerDoc * size)
    private val scratch: ByteArray = ByteArray(config.bytesPerDoc)
    private val dimComparator: ArrayUtil.ByteArrayComparator =
        ArrayUtil.getUnsignedComparator(config.bytesPerDim)
    private val dataDimsAndDocLength: Int = config.bytesPerDoc - config.packedIndexBytesLength
    private var nextWrite: Int = 0
    private var closed: Boolean = false
    private val pointValue: HeapPointValue? = if (size > 0) HeapPointValue(config, block) else null

    /** Returns a reusable [PointValue] view positioned at written index [index]. */
    public fun getPackedValueSlice(index: Int): PointValue {
        require(index in 0 until nextWrite) { "index=$index out of bounds 0..<$nextWrite" }
        val pv = pointValue!!
        pv.setOffset(index * config.bytesPerDoc)
        return pv
    }

    override fun append(packedValue: ByteArray, docID: Int) {
        require(!closed) { "point writer is already closed" }
        require(packedValue.size == config.packedBytesLength) {
            "[packedValue] must have length [${config.packedBytesLength}] but was [${packedValue.size}]"
        }
        require(nextWrite < size) { "nextWrite=${nextWrite + 1} exceeds size=$size" }
        val position = nextWrite * config.bytesPerDoc
        packedValue.copyInto(block, destinationOffset = position)
        BKDUtil.writeBEInt(block, position + config.packedBytesLength, docID)
        nextWrite++
    }

    override fun append(pointValue: PointValue) {
        require(!closed) { "point writer is already closed" }
        require(nextWrite < size) { "nextWrite=${nextWrite + 1} exceeds size=$size" }
        val packedValueDocID = pointValue.packedValueDocIDBytes()
        require(packedValueDocID.length == config.bytesPerDoc) {
            "[packedValue] must have length [${config.bytesPerDoc}] but was [${packedValueDocID.length}]"
        }
        val position = nextWrite * config.bytesPerDoc
        packedValueDocID.bytes.copyInto(
            block,
            destinationOffset = position,
            startIndex = packedValueDocID.offset,
            endIndex = packedValueDocID.offset + config.bytesPerDoc,
        )
        nextWrite++
    }

    internal fun swap(i: Int, j: Int) {
        val indexI = i * config.bytesPerDoc
        val indexJ = j * config.bytesPerDoc
        block.copyInto(scratch, destinationOffset = 0, startIndex = indexI, endIndex = indexI + config.bytesPerDoc)
        block.copyInto(block, destinationOffset = indexI, startIndex = indexJ, endIndex = indexJ + config.bytesPerDoc)
        scratch.copyInto(block, destinationOffset = indexJ, startIndex = 0, endIndex = config.bytesPerDoc)
    }

    internal fun byteAt(i: Int, k: Int): Int =
        block[i * config.bytesPerDoc + k].toInt() and 0xFF

    internal fun copyDim(i: Int, dimOffset: Int, bytes: ByteArray, offset: Int) {
        val src = i * config.bytesPerDoc + dimOffset
        block.copyInto(bytes, destinationOffset = offset, startIndex = src, endIndex = src + config.bytesPerDim)
    }

    internal fun copyDataDimsAndDoc(i: Int, bytes: ByteArray, offset: Int) {
        val src = i * config.bytesPerDoc + config.packedIndexBytesLength
        block.copyInto(bytes, destinationOffset = offset, startIndex = src, endIndex = src + dataDimsAndDocLength)
    }

    internal fun compareDim(i: Int, j: Int, dimOffset: Int): Int {
        val iOffset = i * config.bytesPerDoc + dimOffset
        val jOffset = j * config.bytesPerDoc + dimOffset
        return dimComparator.compare(block, iOffset, block, jOffset)
    }

    internal fun compareDim(j: Int, dimValue: ByteArray, offset: Int, dimOffset: Int): Int {
        val jOffset = j * config.bytesPerDoc + dimOffset
        return dimComparator.compare(dimValue, offset, block, jOffset)
    }

    internal fun compareDataDimsAndDoc(i: Int, j: Int): Int {
        val iOffset = i * config.bytesPerDoc + config.packedIndexBytesLength
        val jOffset = j * config.bytesPerDoc + config.packedIndexBytesLength
        return compareUnsignedRange(block, iOffset, block, jOffset, dataDimsAndDocLength)
    }

    internal fun compareDataDimsAndDoc(j: Int, dataDimsAndDocs: ByteArray, offset: Int): Int {
        val jOffset = j * config.bytesPerDoc + config.packedIndexBytesLength
        return compareUnsignedRange(dataDimsAndDocs, offset, block, jOffset, dataDimsAndDocLength)
    }

    /**
     * Counts the number of distinct points in the sorted range `[from, to)`, skipping
     * [commonPrefixLengths] bytes at the start of each dimension.
     */
    public fun computeCardinality(from: Int, to: Int, commonPrefixLengths: IntArray): Int {
        if (to <= from) return 0
        var leafCardinality = 1
        for (i in from + 1 until to) {
            val pointOffset = (i - 1) * config.bytesPerDoc
            val nextPointOffset = pointOffset + config.bytesPerDoc
            for (dim in 0 until config.numDims) {
                val start = dim * config.bytesPerDim + commonPrefixLengths[dim]
                val end = dim * config.bytesPerDim + config.bytesPerDim
                var differs = false
                for (b in start until end) {
                    if (block[nextPointOffset + b] != block[pointOffset + b]) {
                        differs = true
                        break
                    }
                }
                if (differs) {
                    leafCardinality++
                    break
                }
            }
        }
        return leafCardinality
    }

    override fun count(): Long = nextWrite.toLong()

    override fun getReader(start: Long, length: Long): PointReader {
        require(closed) { "point writer is still open and trying to get a reader" }
        require(start >= 0L && length >= 0L && start + length <= nextWrite.toLong()) {
            "start=$start length=$length out of nextWrite=$nextWrite"
        }
        return HeapPointReader(::getPackedValueSlice, start.toInt(), (start + length).toInt())
    }

    override fun close() {
        closed = true
    }

    override fun destroy() {}

    override fun toString(): String = "HeapPointWriter(count=$nextWrite size=$size)"

    private class HeapPointValue(
        config: BkdConfig,
        private val value: ByteArray,
    ) : PointValue {
        private val packedValueLength: Int = config.packedBytesLength
        private val bytesPerDoc: Int = config.bytesPerDoc
        private var currentOffset: Int = 0

        fun setOffset(offset: Int) {
            currentOffset = offset
        }

        override fun packedValue(): BytesRef = BytesRef(value, currentOffset, packedValueLength)

        override fun docID(): Int = BKDUtil.readBEInt(value, currentOffset + packedValueLength)

        override fun packedValueDocIDBytes(): BytesRef = BytesRef(value, currentOffset, bytesPerDoc)
    }

    internal companion object {
        fun compareUnsignedRange(a: ByteArray, aOff: Int, b: ByteArray, bOff: Int, len: Int): Int {
            for (i in 0 until len) {
                val av = a[aOff + i].toInt() and 0xFF
                val bv = b[bOff + i].toInt() and 0xFF
                if (av != bv) return av - bv
            }
            return 0
        }
    }
}

/**
 * Reads fixed-width BKD points written by [OfflinePointWriter], verifying the trailing codec
 * footer checksum when reading the full file, matching Apache Lucene's
 * `org.apache.lucene.util.bkd.OfflinePointReader`.
 */
public class OfflinePointReader(
    private val config: BkdConfig,
    tempDir: Directory,
    tempFileName: String,
    start: Long,
    length: Long,
    reusableBuffer: ByteArray,
) : PointReader {
    private val `in`: IndexInput
    private val onHeapBuffer: ByteArray
    private val maxPointOnHeap: Int
    private var countLeft: Long
    private var offset: Int = 0
    private var pointsInBuffer: Int = 0
    private var checked: Boolean = false
    private val pointValue: OfflinePointValue

    /** Temporary file name read by this reader. */
    public val name: String = tempFileName

    init {
        val fileLen = tempDir.fileLength(tempFileName)
        if ((start + length) * config.bytesPerDoc + CodecUtil.FOOTER_LENGTH > fileLen) {
            throw IllegalArgumentException(
                "requested slice is beyond the length of this file: start=$start length=$length " +
                    "bytesPerDoc=${config.bytesPerDoc} fileLength=$fileLen tempFileName=$tempFileName",
            )
        }
        if (reusableBuffer.size < config.bytesPerDoc) {
            throw IllegalArgumentException(
                "Length of [reusableBuffer] must be bigger than ${config.bytesPerDoc}",
            )
        }
        maxPointOnHeap = reusableBuffer.size / config.bytesPerDoc
        `in` = if (start == 0L && length * config.bytesPerDoc == fileLen - CodecUtil.FOOTER_LENGTH) {
            tempDir.openChecksumInput(tempFileName)
        } else {
            tempDir.openInput(tempFileName)
        }
        `in`.seek(start * config.bytesPerDoc)
        countLeft = length
        onHeapBuffer = reusableBuffer
        pointValue = OfflinePointValue(config, onHeapBuffer)
    }

    override fun next(): Boolean {
        if (pointsInBuffer == 0) {
            if (countLeft == 0L) {
                return false
            }
            try {
                if (countLeft > maxPointOnHeap) {
                    `in`.readBytes(onHeapBuffer, 0, maxPointOnHeap * config.bytesPerDoc)
                    pointsInBuffer = maxPointOnHeap - 1
                    countLeft -= maxPointOnHeap
                } else {
                    val rem = countLeft.toInt()
                    `in`.readBytes(onHeapBuffer, 0, rem * config.bytesPerDoc)
                    pointsInBuffer = rem - 1
                    countLeft = 0L
                }
                offset = 0
            } catch (_: EndOfFileException) {
                check(countLeft == -1L)
                return false
            }
        } else {
            pointsInBuffer--
            offset += config.bytesPerDoc
        }
        return true
    }

    override fun pointValue(): PointValue {
        pointValue.setOffset(offset)
        return pointValue
    }

    override fun close() {
        try {
            if (countLeft == 0L && `in` is ChecksumIndexInput && !checked) {
                checked = true
                CodecUtil.checkFooter(`in`)
            }
        } finally {
            `in`.close()
        }
    }

    private class OfflinePointValue(
        config: BkdConfig,
        private val value: ByteArray,
    ) : PointValue {
        private val packedValueLength: Int = config.packedBytesLength
        private val bytesPerDoc: Int = config.bytesPerDoc
        private var currentOffset: Int = 0

        fun setOffset(offset: Int) {
            currentOffset = offset
        }

        override fun packedValue(): BytesRef = BytesRef(value, currentOffset, packedValueLength)

        override fun docID(): Int = BKDUtil.readBEInt(value, currentOffset + packedValueLength)

        override fun packedValueDocIDBytes(): BytesRef = BytesRef(value, currentOffset, bytesPerDoc)
    }
}

/**
 * Writes fixed-width BKD points (`packedValue + big-endian docID`) to a temporary [Directory] file
 * terminated with a Lucene [CodecUtil] footer, matching Apache Lucene's
 * `org.apache.lucene.util.bkd.OfflinePointWriter`.
 */
public open class OfflinePointWriter(
    internal val config: BkdConfig,
    internal val tempDir: Directory,
    tempFileNamePrefix: String,
    desc: String,
    internal val expectedCount: Long,
) : PointWriter {
    /** Temporary [IndexOutput] backing this writer. */
    public val out: IndexOutput = tempDir.createTempOutput(tempFileNamePrefix, "bkd_$desc")

    /** Name of the temporary file created in [tempDir]. */
    public val name: String = out.name

    private var countWritten: Long = 0L
    private var closed: Boolean = false

    override fun append(packedValue: ByteArray, docID: Int) {
        require(!closed) { "Point writer is already closed" }
        require(packedValue.size == config.packedBytesLength) {
            "[packedValue] must have length [${config.packedBytesLength}] but was [${packedValue.size}]"
        }
        out.writeBytes(packedValue, 0, packedValue.size)
        out.writeBEInt(docID)
        countWritten++
        require(expectedCount == 0L || countWritten <= expectedCount) {
            "expectedCount=$expectedCount vs count=$countWritten"
        }
    }

    override fun append(pointValue: PointValue) {
        require(!closed) { "Point writer is already closed" }
        val packedValueDocID = pointValue.packedValueDocIDBytes()
        require(packedValueDocID.length == config.bytesPerDoc) {
            "[packedValue and docID] must have length [${config.bytesPerDoc}] but was [${packedValueDocID.length}]"
        }
        out.writeBytes(packedValueDocID.bytes, packedValueDocID.offset, packedValueDocID.length)
        countWritten++
        require(expectedCount == 0L || countWritten <= expectedCount) {
            "expectedCount=$expectedCount vs count=$countWritten"
        }
    }

    override fun getReader(start: Long, length: Long): PointReader =
        getReader(start, length, ByteArray(config.bytesPerDoc))

    /**
     * Opens an [OfflinePointReader] over `[start, start + length)` using [reusableBuffer] (at
     * least `config.bytesPerDoc` bytes).
     */
    public open fun getReader(
        start: Long,
        length: Long,
        reusableBuffer: ByteArray,
    ): OfflinePointReader {
        require(closed) { "point writer is still open and trying to get a reader" }
        require(start + length <= countWritten) {
            "start=$start length=$length count=$countWritten"
        }
        require(expectedCount == 0L || countWritten == expectedCount) {
            "expectedCount=$expectedCount vs count=$countWritten"
        }
        return OfflinePointReader(config, tempDir, name, start, length, reusableBuffer)
    }

    override fun count(): Long = countWritten

    override fun close() {
        if (!closed) {
            try {
                CodecUtil.writeFooter(out)
            } finally {
                out.close()
                closed = true
            }
        }
    }

    override fun destroy() {
        tempDir.deleteFile(name)
    }

    override fun toString(): String = "OfflinePointWriter(count=$countWritten tempFileName=$name)"
}
