package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput

/** A stored field value, in one of the six types Lucene's stored fields record. */
public sealed interface StoredValue {
    /** A string, stored as UTF-8. */
    public data class Text(public val value: String) : StoredValue

    /** Raw bytes. */
    public class Bytes(public val value: ByteArray) : StoredValue {
        override fun equals(other: Any?): Boolean = other is Bytes && value.contentEquals(other.value)
        override fun hashCode(): Int = value.contentHashCode()
        override fun toString(): String = "Bytes(${value.size})"
    }

    public data class IntValue(public val value: Int) : StoredValue
    public data class LongValue(public val value: Long) : StoredValue
    public data class FloatValue(public val value: Float) : StoredValue
    public data class DoubleValue(public val value: Double) : StoredValue
}

/** One stored value of a document, tagged with its field number. */
public data class StoredFieldValue(public val fieldNumber: Int, public val value: StoredValue)

/**
 * Lucene 9.x/10.x stored fields (`.fdt` data, `.fdx` index, `.fdm` metadata), compatible with Lucene's
 * `Lucene90StoredFieldsFormat` in both modes: [BEST_SPEED] (LZ4 with a preset dictionary, the default)
 * and [BEST_COMPRESSION] (DEFLATE with a preset dictionary, larger chunks).
 *
 * Documents are buffered into chunks (about 80 KiB or 1024 documents for [BEST_SPEED], 480 KiB or 4096
 * documents for [BEST_COMPRESSION]) and each chunk is compressed with a preset dictionary. The index
 * maps chunk number to first document and file pointer, as [DirectMonotonic] sequences.
 */
public object Lucene90StoredFieldsFormat {
    /** Segment attribute key recording the stored fields mode, which a reader requires. */
    public const val MODE_KEY: String = "Lucene90StoredFieldsFormat.mode"

    /** The LZ4 mode, Lucene's default: faster, larger. */
    public const val BEST_SPEED: String = "BEST_SPEED"

    /** The DEFLATE mode, smaller and slower. */
    public const val BEST_COMPRESSION: String = "BEST_COMPRESSION"

    private class Mode(val formatName: String, val chunkSize: Int, val maxDocsPerChunk: Int, val deflate: Boolean)

    private val MODES = mapOf(
        BEST_SPEED to Mode("Lucene90StoredFieldsFastData", 10 * 8 * 1024, 1024, deflate = false),
        BEST_COMPRESSION to Mode("Lucene90StoredFieldsHighData", 10 * 48 * 1024, 4096, deflate = true),
    )

    public const val FIELDS_EXTENSION: String = "fdt"
    public const val INDEX_EXTENSION: String = "fdx"
    public const val META_EXTENSION: String = "fdm"

    private const val INDEX_CODEC_NAME = "Lucene90FieldsIndex"
    private const val VERSION_CURRENT = 1
    private const val META_VERSION_START = 0
    private const val INDEX_VERSION_CURRENT = 0
    private const val BLOCK_SHIFT = 10

    private const val STRING = 0x00
    private const val BYTE_ARR = 0x01
    private const val NUMERIC_INT = 0x02
    private const val NUMERIC_FLOAT = 0x03
    private const val NUMERIC_LONG = 0x04
    private const val NUMERIC_DOUBLE = 0x05
    private const val TYPE_BITS = 3
    private const val TYPE_MASK = 7

    /**
     * Writes one entry per document of [documents] for [segment]. The segment's attributes must carry
     * [MODE_KEY] = [mode] when its `.si` is written.
     */
    public fun write(dir: Directory, segment: SegmentInfo, documents: List<List<StoredFieldValue>>, segmentSuffix: String = "", mode: String = BEST_SPEED) {
        val m = MODES[mode] ?: throw IllegalArgumentException("Unknown stored fields mode $mode")
        val chunkSize = m.chunkSize
        val maxDocsPerChunk = m.maxDocsPerChunk
        require(documents.size == segment.maxDoc) { "Expected ${segment.maxDoc} documents, got ${documents.size}" }
        dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)).use { meta ->
            dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, FIELDS_EXTENSION)).use { fields ->
                CodecUtil.writeIndexHeader(meta, "${INDEX_CODEC_NAME}Meta", VERSION_CURRENT, segment.id, segmentSuffix)
                CodecUtil.writeIndexHeader(fields, m.formatName, VERSION_CURRENT, segment.id, segmentSuffix)
                meta.writeVInt(chunkSize)

                val chunkDocCounts = ArrayList<Int>()
                val chunkPointers = ArrayList<Long>()
                var numDirtyChunks = 0L
                var numDirtyDocs = 0L
                var docBase = 0
                var buffered = ByteArrayDataOutput()
                val table = LZ4.FastCompressionHashTable() // one per writer, as Lucene's compressor keeps
                val numStoredFields = ArrayList<Int>()
                val endOffsets = ArrayList<Int>()

                fun flush(force: Boolean) {
                    if (force) {
                        numDirtyChunks++
                        numDirtyDocs += numStoredFields.size
                    }
                    chunkDocCounts += numStoredFields.size
                    chunkPointers += fields.filePointer
                    val n = numStoredFields.size
                    val lengths = IntArray(n) { i -> endOffsets[i] - (if (i == 0) 0 else endOffsets[i - 1]) }
                    val sliced = buffered.size >= 2 * chunkSize
                    fields.writeVInt(docBase)
                    fields.writeVInt((n shl 2) or (if (force) 2 else 0) or (if (sliced) 1 else 0))
                    saveInts(numStoredFields.toIntArray(), fields)
                    saveInts(lengths, fields)
                    val bytes = buffered.toByteArray()
                    if (sliced) {
                        var start = 0
                        while (start < bytes.size) {
                            val l = minOf(chunkSize, bytes.size - start)
                            compressChunk(m, bytes.copyOfRange(start, start + l), fields, table)
                            start += l
                        }
                    } else {
                        compressChunk(m, bytes, fields, table)
                    }
                    docBase += n
                    numStoredFields.clear()
                    endOffsets.clear()
                    buffered = ByteArrayDataOutput()
                }

                for (doc in documents) {
                    for (field in doc) writeField(buffered, field)
                    numStoredFields += doc.size
                    endOffsets += buffered.size
                    if (buffered.size >= chunkSize || numStoredFields.size >= maxDocsPerChunk) flush(force = false)
                }
                if (numStoredFields.isNotEmpty()) flush(force = true)

                writeIndex(dir, segment, segmentSuffix, meta, chunkDocCounts, chunkPointers, fields.filePointer)
                meta.writeVLong(chunkDocCounts.size.toLong())
                meta.writeVLong(numDirtyChunks)
                meta.writeVLong(numDirtyDocs)
                CodecUtil.writeFooter(meta)
                CodecUtil.writeFooter(fields)
            }
        }
    }

    /**
     * Opens the stored fields of [segment].
     *
     * @throws CorruptIndexException if the files are damaged or the segment records no known mode.
     */
    public fun open(dir: Directory, segment: SegmentInfo, segmentSuffix: String = ""): StoredFieldsReader {
        val mode = segment.attributes[MODE_KEY]
        val m = MODES[mode] ?: throw CorruptIndexException("Unknown stored fields mode $mode for segment ${segment.name}")
        val fields = dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, FIELDS_EXTENSION))
        try {
            val version = CodecUtil.checkIndexHeader(fields, m.formatName, VERSION_CURRENT, VERSION_CURRENT, segment.id, segmentSuffix)
            dir.openChecksumInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)).use { meta ->
                CodecUtil.checkIndexHeader(meta, "${INDEX_CODEC_NAME}Meta", META_VERSION_START, version, segment.id, segmentSuffix)
                val chunkSize = meta.readVInt()
                val maxDoc = meta.readInt()
                val blockShift = meta.readInt()
                val numChunkEntries = meta.readInt()
                val docsStart = meta.readLong()
                val docsMeta = DirectMonotonic.readMeta(meta, numChunkEntries.toLong(), blockShift)
                val pointersStart = meta.readLong()
                val pointersMeta = DirectMonotonic.readMeta(meta, numChunkEntries.toLong(), blockShift)
                meta.readLong() // end of the start-pointers sequence
                val maxPointer = meta.readLong()
                meta.readVLong() // numChunks
                meta.readVLong() // numDirtyChunks
                meta.readVLong() // numDirtyDocs
                CodecUtil.checkFooter(meta)
                if (maxDoc != segment.maxDoc) throw CorruptIndexException("stored fields index covers $maxDoc docs, segment has ${segment.maxDoc}")
                CodecUtil.retrieveChecksum(fields)
                val index = dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, INDEX_EXTENSION))
                CodecUtil.checkIndexHeader(index, "${INDEX_CODEC_NAME}Idx", INDEX_VERSION_CURRENT, INDEX_VERSION_CURRENT, segment.id, segmentSuffix)
                CodecUtil.retrieveChecksum(index)
                val numChunks = numChunkEntries - 1
                val chunkFirstDocs = LongArray(numChunkEntries) { DirectMonotonic.get(docsMeta, index, docsStart, it.toLong()) }
                val chunkPointers = LongArray(numChunkEntries) { DirectMonotonic.get(pointersMeta, index, pointersStart, it.toLong()) }
                index.close()
                if (chunkPointers[numChunks] != maxPointer) throw CorruptIndexException("stored fields index does not end at maxPointer")
                return StoredFieldsReader(fields, chunkSize, chunkFirstDocs, chunkPointers, maxDoc, m.deflate)
            }
        } catch (e: Throwable) {
            fields.close()
            throw e
        }
    }

    private fun writeIndex(
        dir: Directory,
        segment: SegmentInfo,
        segmentSuffix: String,
        meta: DataOutput,
        chunkDocCounts: List<Int>,
        chunkPointers: List<Long>,
        maxPointer: Long,
    ) {
        dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, INDEX_EXTENSION)).use { data ->
            CodecUtil.writeIndexHeader(data, "${INDEX_CODEC_NAME}Idx", INDEX_VERSION_CURRENT, segment.id, segmentSuffix)
            val totalChunks = chunkDocCounts.size
            meta.writeInt(segment.maxDoc)
            meta.writeInt(BLOCK_SHIFT)
            meta.writeInt(totalChunks + 1)
            meta.writeLong(data.filePointer)
            val docs = LongArray(totalChunks + 1)
            for (i in 0 until totalChunks) docs[i + 1] = docs[i] + chunkDocCounts[i]
            DirectMonotonic.write(meta, data, docs, BLOCK_SHIFT)
            meta.writeLong(data.filePointer)
            val pointers = LongArray(totalChunks + 1) { if (it < totalChunks) chunkPointers[it] else maxPointer }
            DirectMonotonic.write(meta, data, pointers, BLOCK_SHIFT)
            meta.writeLong(data.filePointer)
            meta.writeLong(maxPointer)
            CodecUtil.writeFooter(data)
        }
    }

    private fun writeField(out: DataOutput, field: StoredFieldValue) {
        val type = when (field.value) {
            is StoredValue.Text -> STRING
            is StoredValue.Bytes -> BYTE_ARR
            is StoredValue.IntValue -> NUMERIC_INT
            is StoredValue.FloatValue -> NUMERIC_FLOAT
            is StoredValue.LongValue -> NUMERIC_LONG
            is StoredValue.DoubleValue -> NUMERIC_DOUBLE
        }
        out.writeVLong((field.fieldNumber.toLong() shl TYPE_BITS) or type.toLong())
        when (val v = field.value) {
            is StoredValue.Text -> out.writeString(v.value)
            is StoredValue.Bytes -> {
                out.writeVInt(v.value.size)
                out.writeBytes(v.value, 0, v.value.size)
            }
            is StoredValue.IntValue -> out.writeZInt(v.value)
            is StoredValue.FloatValue -> writeZFloat(out, v.value)
            is StoredValue.LongValue -> writeTLong(out, v.value)
            is StoredValue.DoubleValue -> writeZDouble(out, v.value)
        }
    }

    /**
     * Reads one stored value of [type] (the low bits of a field's `infoAndBits`). Fixed-width numbers are read
     * through [input]'s own byte order, so Lucene 8.x readers pass a big-endian input.
     *
     * @throws CorruptIndexException if [type] is not a stored-field type.
     */
    public fun readField(input: DataInput, type: Int): StoredValue = when (type) {
        STRING -> StoredValue.Text(input.readString())
        BYTE_ARR -> StoredValue.Bytes(ByteArray(input.readVInt()).also { input.readBytes(it, 0, it.size) })
        NUMERIC_INT -> StoredValue.IntValue(input.readZInt())
        NUMERIC_FLOAT -> StoredValue.FloatValue(readZFloat(input))
        NUMERIC_LONG -> StoredValue.LongValue(readTLong(input))
        NUMERIC_DOUBLE -> StoredValue.DoubleValue(readZDouble(input))
        else -> throw CorruptIndexException("Unknown type flag: ${type.toString(16)}")
    }

    /** The value type packed into a stored field's `infoAndBits`. */
    public fun typeOf(infoAndBits: Long): Int = (infoAndBits and TYPE_MASK.toLong()).toInt()

    /** The field number packed into a stored field's `infoAndBits`. */
    public fun fieldNumberOf(infoAndBits: Long): Int = (infoAndBits ushr TYPE_BITS).toInt()

    // ---- LZ4 with preset dictionary, as LZ4WithPresetDictCompressionMode frames it ----

    private const val NUM_SUB_BLOCKS = 10
    private const val DICT_SIZE_FACTOR = 2

    private fun compressChunk(m: Mode, bytes: ByteArray, out: DataOutput, table: LZ4.HashTable) {
        if (m.deflate) compressDeflateWithPresetDict(bytes, out) else compressWithPresetDict(bytes, out, table)
    }

    /**
     * Decompresses one chunk of [originalLength] bytes framed as Lucene's `LZ4WithPresetDictCompressionMode`, or
     * `DeflateWithPresetDictCompressionMode` when [deflate]; Lucene 8.7's stored fields use the same framing.
     */
    public fun decompressChunk(deflate: Boolean, input: DataInput, originalLength: Int): ByteArray =
        if (deflate) decompressDeflateWithPresetDict(input, originalLength) else decompressWithPresetDict(input, originalLength)

    private const val DEFLATE_DICT_SIZE_FACTOR = 6

    /** Lucene's `DeflateWithPresetDictCompressionMode` framing: a dictionary block, then sub-blocks deflated against it. */
    private fun compressDeflateWithPresetDict(bytes: ByteArray, out: DataOutput) {
        val len = bytes.size
        val dictLength = len / (NUM_SUB_BLOCKS * DEFLATE_DICT_SIZE_FACTOR)
        val blockLength = (len - dictLength + NUM_SUB_BLOCKS - 1) / NUM_SUB_BLOCKS
        out.writeVInt(dictLength)
        out.writeVInt(blockLength)
        val dict = bytes.copyOfRange(0, dictLength)
        writeDeflated(out, dict, ByteArray(0))
        var start = dictLength
        while (start < len) {
            val l = minOf(blockLength, len - start)
            writeDeflated(out, bytes.copyOfRange(start, start + l), dict)
            start += blockLength
        }
    }

    private fun writeDeflated(out: DataOutput, block: ByteArray, dict: ByteArray) {
        if (block.isEmpty()) {
            out.writeVInt(0)
            return
        }
        val compressed = Deflate.deflate(block, dictionary = dict)
        out.writeVInt(compressed.size)
        out.writeBytes(compressed, 0, compressed.size)
    }

    private fun decompressDeflateWithPresetDict(input: DataInput, originalLength: Int): ByteArray {
        val result = ByteArray(originalLength)
        if (originalLength == 0) return result
        val dictLength = input.readVInt()
        val blockLength = input.readVInt()
        val dict = readInflated(input, ByteArray(0))
        if (dict.size != dictLength) throw CorruptIndexException("Unexpected dict length")
        dict.copyInto(result)
        var offset = dictLength
        while (offset < originalLength) {
            val block = readInflated(input, dict)
            block.copyInto(result, offset, 0, minOf(block.size, originalLength - offset))
            offset += blockLength
        }
        return result
    }

    private fun readInflated(input: DataInput, dict: ByteArray): ByteArray {
        val n = input.readVInt()
        if (n == 0) return ByteArray(0)
        val compressed = ByteArray(n).also { input.readBytes(it, 0, n) }
        return Deflate.inflate(compressed, dictionary = dict)
    }

    private fun compressWithPresetDict(bytes: ByteArray, out: DataOutput, table: LZ4.HashTable) {
        val len = bytes.size
        val dictLength = minOf(LZ4.MAX_DISTANCE, len / (NUM_SUB_BLOCKS * DICT_SIZE_FACTOR))
        val blockLength = (len - dictLength + NUM_SUB_BLOCKS - 1) / NUM_SUB_BLOCKS
        out.writeVInt(dictLength)
        out.writeVInt(blockLength)
        val compressed = ByteArrayDataOutput()
        val buffer = ByteArray(dictLength + blockLength)
        bytes.copyInto(buffer, 0, 0, dictLength)
        var before = compressed.size
        LZ4.compressWithDictionary(buffer, 0, 0, dictLength, compressed, table)
        out.writeVInt(compressed.size - before)
        var start = dictLength
        while (start < len) {
            val l = minOf(blockLength, len - start)
            bytes.copyInto(buffer, dictLength, start, start + l)
            before = compressed.size
            LZ4.compressWithDictionary(buffer, 0, dictLength, l, compressed, table)
            out.writeVInt(compressed.size - before)
            start += blockLength
        }
        val c = compressed.toByteArray()
        out.writeBytes(c, 0, c.size)
    }

    internal fun decompressWithPresetDict(input: DataInput, originalLength: Int): ByteArray {
        val result = ByteArray(originalLength)
        if (originalLength == 0) return result
        val dictLength = input.readVInt()
        val blockLength = input.readVInt()
        input.readVInt() // compressed length of the dictionary
        var total = dictLength
        while (total < originalLength) {
            input.readVInt() // compressed length of each block
            total += blockLength
        }
        val buffer = ByteArray(dictLength + blockLength)
        if (LZ4.decompress(input, dictLength, buffer, 0) != dictLength) throw CorruptIndexException("Illegal dict length")
        buffer.copyInto(result, 0, 0, dictLength)
        var offset = dictLength
        while (offset < originalLength) {
            val n = minOf(blockLength, originalLength - offset)
            LZ4.decompress(input, n, buffer, dictLength)
            buffer.copyInto(result, offset, dictLength, dictLength + n)
            offset += blockLength
        }
        return result
    }

    // ---- number encodings ----

    private const val SECOND = 1000L
    private const val HOUR = 60 * 60 * SECOND
    private const val DAY = 24 * HOUR
    private const val SECOND_ENCODING = 0x40
    private const val HOUR_ENCODING = 0x80
    private const val DAY_ENCODING = 0xC0

    private fun writeZFloat(out: DataOutput, f: Float) {
        val intVal = f.toInt()
        val bits = f.toRawBits()
        if (f == intVal.toFloat() && intVal in -1..0x7D && bits != (-0f).toRawBits()) {
            out.writeByte((0x80 or (1 + intVal)).toByte())
        } else if (bits ushr 31 == 0) {
            out.writeByte((bits shr 24).toByte())
            out.writeShort((bits ushr 8).toShort())
            out.writeByte(bits.toByte())
        } else {
            out.writeByte(0xFF.toByte())
            out.writeInt(bits)
        }
    }

    private fun readZFloat(input: DataInput): Float {
        val b = input.readByte().toInt() and 0xFF
        return when {
            b == 0xFF -> Float.fromBits(input.readInt())
            b and 0x80 != 0 -> ((b and 0x7F) - 1).toFloat()
            else -> Float.fromBits((b shl 24) or ((input.readShort().toInt() and 0xFFFF) shl 8) or (input.readByte().toInt() and 0xFF))
        }
    }

    private fun writeZDouble(out: DataOutput, d: Double) {
        val intVal = d.toInt()
        val bits = d.toRawBits()
        when {
            d == intVal.toDouble() && intVal in -1..0x7C && bits != (-0.0).toRawBits() -> out.writeByte((0x80 or (intVal + 1)).toByte())
            d == d.toFloat().toDouble() -> {
                out.writeByte(0xFE.toByte())
                out.writeInt(d.toFloat().toRawBits())
            }
            bits ushr 63 == 0L -> {
                out.writeByte((bits shr 56).toByte())
                out.writeInt((bits ushr 24).toInt())
                out.writeShort((bits ushr 8).toInt().toShort())
                out.writeByte(bits.toByte())
            }
            else -> {
                out.writeByte(0xFF.toByte())
                out.writeLong(bits)
            }
        }
    }

    private fun readZDouble(input: DataInput): Double {
        val b = input.readByte().toInt() and 0xFF
        return when {
            b == 0xFF -> Double.fromBits(input.readLong())
            b == 0xFE -> Float.fromBits(input.readInt()).toDouble()
            b and 0x80 != 0 -> ((b and 0x7F) - 1).toDouble()
            else -> Double.fromBits(
                (b.toLong() shl 56) or ((input.readInt().toLong() and 0xFFFFFFFFL) shl 24) or
                    ((input.readShort().toLong() and 0xFFFFL) shl 8) or (input.readByte().toLong() and 0xFFL),
            )
        }
    }

    private fun writeTLong(out: DataOutput, value: Long) {
        var l = value
        var header: Int
        when {
            l % SECOND != 0L -> header = 0
            l % DAY == 0L -> { header = DAY_ENCODING; l /= DAY }
            l % HOUR == 0L -> { header = HOUR_ENCODING; l /= HOUR }
            else -> { header = SECOND_ENCODING; l /= SECOND }
        }
        val zigZag = (l shl 1) xor (l shr 63)
        header = header or (zigZag and 0x1F).toInt()
        val upper = zigZag ushr 5
        if (upper != 0L) header = header or 0x20
        out.writeByte(header.toByte())
        if (upper != 0L) out.writeVLong(upper)
    }

    private fun readTLong(input: DataInput): Long {
        val header = input.readByte().toInt() and 0xFF
        var bits = (header and 0x1F).toLong()
        if (header and 0x20 != 0) bits = bits or (input.readVLong() shl 5)
        val l = (bits ushr 1) xor -(bits and 1)
        return when (header and DAY_ENCODING) {
            SECOND_ENCODING -> l * SECOND
            HOUR_ENCODING -> l * HOUR
            DAY_ENCODING -> l * DAY
            else -> l
        }
    }

    // ---- per-chunk int arrays, as StoredFieldsInts writes them ----

    private fun saveInts(values: IntArray, out: DataOutput) {
        if (values.size == 1) {
            out.writeVInt(values[0])
            return
        }
        if (values.all { it == values[0] }) {
            out.writeByte(0)
            out.writeVInt(values[0])
            return
        }
        var max = 0L
        for (v in values) max = max or (v.toLong() and 0xFFFFFFFFL)
        val count = values.size
        when {
            max <= 0xFF -> {
                out.writeByte(8)
                var k = 0
                while (k < count - 127) {
                    for (i in 0 until 16) {
                        var l = 0L
                        for (j in 0 until 8) l = l or (values[k + i + 16 * j].toLong() shl (56 - 8 * j))
                        out.writeLong(l)
                    }
                    k += 128
                }
                while (k < count) out.writeByte(values[k++].toByte())
            }
            max <= 0xFFFF -> {
                out.writeByte(16)
                var k = 0
                while (k < count - 127) {
                    for (i in 0 until 32) {
                        var l = 0L
                        for (j in 0 until 4) l = l or (values[k + i + 32 * j].toLong() shl (48 - 16 * j))
                        out.writeLong(l)
                    }
                    k += 128
                }
                while (k < count) out.writeShort(values[k++].toShort())
            }
            else -> {
                out.writeByte(32)
                var k = 0
                while (k < count - 127) {
                    for (i in 0 until 64) out.writeLong((values[k + i].toLong() shl 32) or (values[k + 64 + i].toLong() and 0xFFFFFFFFL))
                    k += 128
                }
                while (k < count) out.writeInt(values[k++])
            }
        }
    }

    internal fun readInts(input: DataInput, count: Int): LongArray {
        val values = LongArray(count)
        when (val bpv = input.readByte().toInt()) {
            0 -> values.fill(input.readVInt().toLong())
            8, 16, 32 -> {
                val perLong = 64 / bpv
                val group = 128 / perLong
                val mask = if (bpv == 32) 0xFFFFFFFFL else (1L shl bpv) - 1
                var k = 0
                while (k < count - 127) {
                    val longs = LongArray(group) { input.readLong() }
                    for (i in 0 until group) {
                        for (j in 0 until perLong) values[k + i + group * j] = (longs[i] ushr (64 - bpv * (j + 1))) and mask
                    }
                    k += 128
                }
                while (k < count) {
                    values[k++] = when (bpv) {
                        8 -> input.readByte().toLong() and 0xFF
                        16 -> input.readShort().toLong() and 0xFFFF
                        else -> input.readInt().toLong()
                    }
                }
            }
            else -> throw CorruptIndexException("Unsupported number of bits per value: $bpv")
        }
        return values
    }
}

/**
 * A segment's stored documents, whatever format wrote them: [StoredFieldsReader] for Lucene 9 and 10, and the
 * Lucene 8.x readers of `kucene-compat-lucene10`.
 */
public interface StoredDocumentSource : AutoCloseable {
    /** Number of documents, deleted or not. */
    public val maxDoc: Int

    /** The stored values of [doc], in the order they were written. */
    public fun document(doc: Int): List<StoredFieldValue>

    /** Verifies the checksums of the stored-fields files. */
    public fun checkIntegrity()
}

/**
 * Reads documents from a segment's stored fields. Not thread-safe; [close] releases the data file.
 */
public class StoredFieldsReader internal constructor(
    private val fields: IndexInput,
    private val chunkSize: Int,
    private val chunkFirstDocs: LongArray,
    private val chunkPointers: LongArray,
    override val maxDoc: Int,
    private val deflate: Boolean = false,
) : StoredDocumentSource {
    /**
     * Returns the stored values of [doc], in the order they were written.
     *
     * @throws CorruptIndexException if the chunk holding the document is damaged.
     */
    override fun document(doc: Int): List<StoredFieldValue> {
        require(doc in 0 until maxDoc) { "doc $doc out of range 0..<$maxDoc" }
        var lo = 0
        var hi = chunkFirstDocs.size - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (chunkFirstDocs[mid] <= doc) lo = mid else hi = mid - 1
        }
        fields.seek(chunkPointers[lo])
        val docBase = fields.readVInt()
        val token = fields.readVInt()
        val chunkDocs = token ushr 2
        val sliced = token and 1 != 0
        if (doc < docBase || doc >= docBase + chunkDocs) throw CorruptIndexException("Corrupted: docID=$doc, docBase=$docBase, chunkDocs=$chunkDocs")
        val numStoredFields: LongArray
        val offsets = LongArray(chunkDocs + 1)
        if (chunkDocs == 1) {
            numStoredFields = longArrayOf(fields.readVInt().toLong())
            offsets[1] = fields.readVInt().toLong()
        } else {
            numStoredFields = Lucene90StoredFieldsFormat.readInts(fields, chunkDocs)
            Lucene90StoredFieldsFormat.readInts(fields, chunkDocs).copyInto(offsets, 1)
            for (i in 0 until chunkDocs) offsets[i + 1] += offsets[i]
        }
        val totalLength = offsets[chunkDocs].toInt()
        val bytes = if (sliced) {
            val out = ByteArray(totalLength)
            var done = 0
            while (done < totalLength) {
                val n = minOf(totalLength - done, chunkSize)
                Lucene90StoredFieldsFormat.decompressChunk(deflate, fields, n).copyInto(out, done)
                done += n
            }
            out
        } else {
            Lucene90StoredFieldsFormat.decompressChunk(deflate, fields, totalLength)
        }
        val index = doc - docBase
        val start = offsets[index].toInt()
        val input = ByteArrayDataInput(bytes, start, offsets[index + 1].toInt() - start)
        return List(numStoredFields[index].toInt()) {
            val infoAndBits = input.readVLong()
            StoredFieldValue(
                Lucene90StoredFieldsFormat.fieldNumberOf(infoAndBits),
                Lucene90StoredFieldsFormat.readField(input, Lucene90StoredFieldsFormat.typeOf(infoAndBits)),
            )
        }
    }

    /** Verifies CRC-32 checksum integrity of the `.fdt` stored-fields data stream. */
    override fun checkIntegrity() {
        CodecUtil.checksumEntireFile(fields)
    }

    /** Returns a reader instance optimized for sequential merge iteration. */
    public fun getMergeInstance(): StoredFieldsReader = this

    /** Completes sequential merge cleanup after merge iteration finishes. */
    public fun finishMerge() {}

    override fun close() {
        fields.close()
    }
}
