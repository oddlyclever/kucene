package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.Deflate
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.LZ4
import com.oddlyclever.kucene.compat.lucene.Lucene90StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.StoredDocumentSource
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ChecksumIndexInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput

/**
 * Lucene 8.x stored fields (read-only): `Lucene50StoredFieldsFormat` (codecs `Lucene80` to `Lucene86`) and
 * `Lucene87StoredFieldsFormat` (codec `Lucene87`), both read by Lucene's `Lucene50CompressingStoredFieldsReader`.
 * The segment's mode attribute picks the compression: plain LZ4 or raw deflate for 8.0 to 8.6, LZ4 or deflate
 * with a preset dictionary for 8.7.
 */
public object Lucene8xStoredFieldsFormat {
    private const val VERSION_START = 1
    private const val VERSION_OFFHEAP_INDEX = 2
    private const val VERSION_META = 3
    private const val VERSION_NUM_CHUNKS = 4
    private const val INDEX_CODEC_NAME = "Lucene85FieldsIndex"

    private enum class Compression { Lz4, Deflate, Lz4PresetDict, DeflatePresetDict }

    /**
     * Opens the stored fields of [segment], written by [codecName].
     *
     * @throws CorruptIndexException if the files are damaged, their versions disagree, or the segment records no
     *   or an unknown mode.
     * @throws IllegalStateException if the segment has no mode attribute, as Lucene throws.
     */
    public fun open(dir: Directory, segment: SegmentInfo, codecName: String): StoredDocumentSource {
        val is87 = codecName == "Lucene87"
        val modeKey = if (is87) "Lucene87StoredFieldsFormat.mode" else "Lucene50StoredFieldsFormat.mode"
        val mode = segment.attributes[modeKey] ?: throw IllegalStateException("missing value for $modeKey for segment: ${segment.name}")
        val (formatName, compression) = when {
            is87 && mode == "BEST_SPEED" -> "Lucene87StoredFieldsFastData" to Compression.Lz4PresetDict
            is87 && mode == "BEST_COMPRESSION" -> "Lucene87StoredFieldsHighData" to Compression.DeflatePresetDict
            !is87 && mode == "BEST_SPEED" -> "Lucene50StoredFieldsFastData" to Compression.Lz4
            !is87 && mode == "BEST_COMPRESSION" -> "Lucene50StoredFieldsHighData" to Compression.Deflate
            else -> throw IllegalArgumentException("No enum constant Mode.$mode")
        }
        val fields = EndiannessReverserUtil.openInput(dir, IndexFileNames.segmentFileName(segment.name, "", "fdt"))
        var meta: ChecksumIndexInput? = null
        try {
            val version = CodecUtil.checkIndexHeader(fields, formatName, VERSION_START, VERSION_NUM_CHUNKS, segment.id, "")
            if (version >= VERSION_OFFHEAP_INDEX) {
                meta = EndiannessReverserUtil.openChecksumInput(dir, IndexFileNames.segmentFileName(segment.name, "", "fdm"))
                CodecUtil.checkIndexHeader(meta, "${INDEX_CODEC_NAME}Meta", 0, version, segment.id, "")
            }
            val headerSource: DataInput = if (version >= VERSION_META) meta!! else fields
            val chunkSize = headerSource.readVInt()
            val packedIntsVersion = headerSource.readVInt()
            CodecUtil.retrieveChecksum(fields)
            val index: (Int) -> Long
            var indexFile: AutoCloseable? = null
            if (version < VERSION_OFFHEAP_INDEX) {
                val codecNameIdx = formatName.removeSuffix("Data") + "Index"
                index = EndiannessReverserUtil.openChecksumInput(dir, IndexFileNames.segmentFileName(segment.name, "", "fdx")).use { idx ->
                    val version2 = CodecUtil.checkIndexHeader(idx, codecNameIdx, VERSION_START, VERSION_NUM_CHUNKS, segment.id, "")
                    if (version != version2) {
                        throw CorruptIndexException("Version mismatch between stored fields index and data: $version2 != $version")
                    }
                    val legacy = LegacyFieldsIndex.read(idx, segment.maxDoc)
                    idx.readVLong() // maxPointer
                    CodecUtil.checkFooter(idx)
                    legacy::startPointer
                }
            } else {
                val fieldsIndex = FieldsIndex.read(dir, segment, meta!!)
                indexFile = fieldsIndex.input
                index = fieldsIndex::startPointer
            }
            if (version >= VERSION_NUM_CHUNKS) meta!!.readVLong()
            if (version >= VERSION_META) {
                meta!!.readVLong()
                meta.readVLong()
            }
            meta?.let { CodecUtil.checkFooter(it); it.close() }
            meta = null
            return Reader(fields, version, chunkSize, packedIntsVersion, compression, segment.maxDoc, index, indexFile)
        } catch (e: Throwable) {
            meta?.close()
            fields.close()
            throw e
        }
    }

    private class Reader(
        private val fields: IndexInput,
        private val version: Int,
        private val chunkSize: Int,
        private val packedIntsVersion: Int,
        private val compression: Compression,
        override val maxDoc: Int,
        private val startPointer: (Int) -> Long,
        private val indexFile: AutoCloseable?,
    ) : StoredDocumentSource {
        override fun document(doc: Int): List<StoredFieldValue> {
            if (doc < 0 || doc >= maxDoc) throw IllegalArgumentException("docID out of range [0-$maxDoc]: $doc")
            fields.seek(startPointer(doc))
            val docBase = fields.readVInt()
            val token = fields.readVInt()
            val chunkDocs = if (version >= VERSION_NUM_CHUNKS) token ushr 2 else token ushr 1
            if (doc < docBase || doc >= docBase + chunkDocs || docBase + chunkDocs > maxDoc) {
                throw CorruptIndexException("Corrupted: docID=$doc, docBase=$docBase, chunkDocs=$chunkDocs, numDocs=$maxDoc")
            }
            val sliced = token and 1 != 0
            val numStoredFields = LongArray(chunkDocs)
            val offsets = LongArray(chunkDocs + 1)
            if (chunkDocs == 1) {
                numStoredFields[0] = fields.readVInt().toLong()
                offsets[1] = fields.readVInt().toLong()
            } else {
                val bitsPerStoredFields = fields.readVInt()
                when {
                    bitsPerStoredFields == 0 -> numStoredFields.fill(fields.readVInt().toLong())
                    bitsPerStoredFields > 31 -> throw CorruptIndexException("bitsPerStoredFields=$bitsPerStoredFields")
                    else -> LegacyPackedInts.readNoHeader(fields, LegacyPackedInts.PACKED, packedIntsVersion, chunkDocs, bitsPerStoredFields)
                        .copyInto(numStoredFields)
                }
                val bitsPerLength = fields.readVInt()
                if (bitsPerLength == 0) {
                    val length = fields.readVInt()
                    for (i in 0 until chunkDocs) offsets[1 + i] = (1L + i) * length
                } else if (bitsPerStoredFields > 31) {
                    // Lucene checks bitsPerStoredFields here, not bitsPerLength.
                    throw CorruptIndexException("bitsPerLength=$bitsPerLength")
                } else {
                    LegacyPackedInts.readNoHeader(fields, LegacyPackedInts.PACKED, packedIntsVersion, chunkDocs, bitsPerLength).copyInto(offsets, 1)
                    for (i in 0 until chunkDocs) offsets[i + 1] += offsets[i]
                }
                for (i in 0 until chunkDocs) {
                    val len = offsets[i + 1] - offsets[i]
                    if ((len == 0L) != (numStoredFields[i] == 0L)) {
                        throw CorruptIndexException("length=$len, numStoredFields=${numStoredFields[i]}")
                    }
                }
            }
            val index = doc - docBase
            val offset = offsets[index].toInt()
            val length = offsets[index + 1].toInt() - offset
            val totalLength = offsets[chunkDocs].toInt()
            val count = numStoredFields[index].toInt()
            if (length == 0) return emptyList()
            val bytes: ByteArray
            val start: Int
            if (sliced) {
                // Large documents span several chunks of at most chunkSize bytes, each compressed on its own.
                val out = ByteArray(totalLength)
                var done = 0
                while (done < totalLength) {
                    val n = minOf(totalLength - done, chunkSize)
                    decompress(n).copyInto(out, done)
                    done += n
                }
                bytes = out
                start = offset
            } else {
                bytes = decompress(totalLength)
                start = offset
            }
            val input = BigEndianDataInput(ByteArrayDataInput(bytes, start, length))
            return List(count) {
                val infoAndBits = input.readVLong()
                val type = Lucene90StoredFieldsFormat.typeOf(infoAndBits)
                if (type > 5) throw CorruptIndexException("Unknown type flag: ${type.toString(16)}")
                StoredFieldValue(Lucene90StoredFieldsFormat.fieldNumberOf(infoAndBits), Lucene90StoredFieldsFormat.readField(input, type))
            }
        }

        private fun decompress(originalLength: Int): ByteArray = when (compression) {
            Compression.Lz4 -> {
                val out = ByteArray(originalLength + 7)
                val n = LZ4.decompress(fields, originalLength, out, 0)
                if (n > originalLength) throw CorruptIndexException("Corrupted: lengths mismatch: $n > $originalLength")
                out.copyOf(originalLength)
            }
            Compression.Deflate -> {
                val compressedLength = fields.readVInt()
                val compressed = ByteArray(compressedLength).also { fields.readBytes(it, 0, compressedLength) }
                val out = Deflate.inflate(compressed)
                if (out.size != originalLength) throw CorruptIndexException("Lengths mismatch: ${out.size} != $originalLength")
                out
            }
            Compression.Lz4PresetDict -> Lucene90StoredFieldsFormat.decompressChunk(false, fields, originalLength)
            Compression.DeflatePresetDict -> Lucene90StoredFieldsFormat.decompressChunk(true, fields, originalLength)
        }

        override fun checkIntegrity() {
            CodecUtil.checksumEntireFile(fields)
        }

        override fun close() {
            try {
                fields.close()
            } finally {
                indexFile?.close()
            }
        }
    }

    /** Lucene's `LegacyFieldsIndexReader`: the 8.0 to 8.5 `.fdx` of chunk start pointers in packed blocks. */
    internal class LegacyFieldsIndex(
        private val maxDoc: Int,
        private val docBases: IntArray,
        private val startPointers: LongArray,
        private val avgChunkDocs: IntArray,
        private val avgChunkSizes: LongArray,
        private val docBasesDeltas: Array<LongArray>,
        private val startPointersDeltas: Array<LongArray>,
    ) {
        fun startPointer(doc: Int): Long {
            if (doc < 0 || doc >= maxDoc) throw IllegalArgumentException("docID out of range [0-$maxDoc]: $doc")
            val block = block(doc)
            val chunk = relativeChunk(block, doc - docBases[block])
            return startPointers[block] + avgChunkSizes[block] * chunk + zigZag(startPointersDeltas[block][chunk])
        }

        /** Each chunk's first document and start pointer, in order, ending with [maxDoc] and [maxPointer]. */
        fun chunkArrays(maxPointer: Long): Pair<LongArray, LongArray> {
            val docs = ArrayList<Long>()
            val pointers = ArrayList<Long>()
            for (b in docBases.indices) {
                for (c in docBasesDeltas[b].indices) {
                    docs += (docBases[b] + relativeDocBase(b, c)).toLong()
                    pointers += startPointers[b] + avgChunkSizes[b] * c + zigZag(startPointersDeltas[b][c])
                }
            }
            docs += maxDoc.toLong()
            pointers += maxPointer
            return docs.toLongArray() to pointers.toLongArray()
        }

        private fun block(doc: Int): Int {
            var lo = 0
            var hi = docBases.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val v = docBases[mid]
                if (v == doc) return mid else if (v < doc) lo = mid + 1 else hi = mid - 1
            }
            return hi
        }

        internal fun relativeDocBase(block: Int, chunk: Int): Int = avgChunkDocs[block] * chunk + zigZag(docBasesDeltas[block][chunk]).toInt()

        private fun relativeChunk(block: Int, relativeDoc: Int): Int {
            var lo = 0
            var hi = docBasesDeltas[block].size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val v = relativeDocBase(block, mid)
                if (v == relativeDoc) return mid else if (v < relativeDoc) lo = mid + 1 else hi = mid - 1
            }
            return hi
        }

        companion object {
            private fun zigZag(l: Long): Long = (l ushr 1) xor -(l and 1L)

            fun read(input: DataInput, maxDoc: Int): LegacyFieldsIndex {
                val packedIntsVersion = input.readVInt()
                val docBases = ArrayList<Int>()
                val startPointers = ArrayList<Long>()
                val avgDocs = ArrayList<Int>()
                val avgSizes = ArrayList<Long>()
                val docDeltas = ArrayList<LongArray>()
                val ptrDeltas = ArrayList<LongArray>()
                while (true) {
                    val numChunks = input.readVInt()
                    if (numChunks == 0) break
                    docBases += input.readVInt()
                    avgDocs += input.readVInt()
                    val bitsPerDocBase = input.readVInt()
                    if (bitsPerDocBase > 32) throw CorruptIndexException("Corrupted bitsPerDocBase: $bitsPerDocBase")
                    docDeltas += LegacyPackedInts.readNoHeader(input, LegacyPackedInts.PACKED, packedIntsVersion, numChunks, bitsPerDocBase)
                    startPointers += input.readVLong()
                    avgSizes += input.readVLong()
                    val bitsPerStartPointer = input.readVInt()
                    if (bitsPerStartPointer > 64) throw CorruptIndexException("Corrupted bitsPerStartPointer: $bitsPerStartPointer")
                    ptrDeltas += LegacyPackedInts.readNoHeader(input, LegacyPackedInts.PACKED, packedIntsVersion, numChunks, bitsPerStartPointer)
                }
                return LegacyFieldsIndex(
                    maxDoc, docBases.toIntArray(), startPointers.toLongArray(), avgDocs.toIntArray(), avgSizes.toLongArray(),
                    docDeltas.toTypedArray(), ptrDeltas.toTypedArray(),
                )
            }
        }
    }

    /** Lucene's `FieldsIndexReader`: the 8.6+ `.fdx`/`.fdm` of chunk first docs and start pointers. */
    internal class FieldsIndex(
        private val maxDoc: Int,
        private val numChunks: Int,
        private val docs: LegacyDirectMonotonicReader,
        private val startPointers: LegacyDirectMonotonicReader,
        val input: IndexInput,
        val maxPointer: Long,
    ) {
        /** Each chunk's first document and start pointer, in order, ending with the document count and [maxPointer]. */
        fun chunkArrays(): Pair<LongArray, LongArray> {
            val docs = LongArray(numChunks + 1) { if (it == numChunks) maxDoc.toLong() else this.docs.get(it.toLong()) }
            val pointers = LongArray(numChunks + 1) { if (it == numChunks) maxPointer else startPointers.get(it.toLong()) }
            return docs to pointers
        }

        fun startPointer(doc: Int): Long {
            if (doc < 0 || doc >= maxDoc) throw IndexOutOfBoundsException("Index $doc out of bounds for length $maxDoc")
            var blockIndex = docs.binarySearch(0, numChunks.toLong(), doc.toLong())
            if (blockIndex < 0) blockIndex = -2 - blockIndex
            return startPointers.get(blockIndex)
        }

        companion object {
            fun read(dir: Directory, segment: SegmentInfo, meta: DataInput, extension: String = "fdx", codecName: String = INDEX_CODEC_NAME): FieldsIndex {
                val maxDoc = meta.readInt()
                val blockShift = meta.readInt()
                val numChunks = meta.readInt()
                val docsStart = meta.readLong()
                val docsMeta = LegacyDirectMonotonicReader.loadMeta(meta, numChunks.toLong(), blockShift)
                val docsEnd = meta.readLong()
                val pointersMeta = LegacyDirectMonotonicReader.loadMeta(meta, numChunks.toLong(), blockShift)
                val pointersEnd = meta.readLong()
                val maxPointer = meta.readLong()
                val index = EndiannessReverserUtil.openInput(dir, IndexFileNames.segmentFileName(segment.name, "", extension))
                try {
                    CodecUtil.checkIndexHeader(index, "${codecName}Idx", 0, 0, segment.id, "")
                    CodecUtil.retrieveChecksum(index)
                    val docs = LegacyDirectMonotonicReader.getInstance(docsMeta, index.randomAccessSlice(docsStart, docsEnd - docsStart))
                    val pointers = LegacyDirectMonotonicReader.getInstance(pointersMeta, index.randomAccessSlice(docsEnd, pointersEnd - docsEnd))
                    return FieldsIndex(maxDoc, numChunks, docs, pointers, index, maxPointer)
                } catch (e: Throwable) {
                    index.close()
                    throw e
                }
            }
        }
    }
}
