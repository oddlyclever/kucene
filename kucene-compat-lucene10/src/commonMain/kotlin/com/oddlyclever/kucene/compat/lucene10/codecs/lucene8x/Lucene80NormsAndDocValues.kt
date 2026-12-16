package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldNorms
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.LZ4
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.index.DocIdSetIterator

internal object LegacyIndexedDisi {
    private const val DENSE_BLOCK_LONGS = 1024
    private const val MAX_ARRAY_LENGTH = (1 shl 12) - 1

    fun readAllDocs(
        data: IndexInput,
        offset: Long,
        length: Long,
        jumpTableEntryCount: Int,
        denseRankPower: Byte,
        expectedCount: Int,
    ): IntArray {
        val jumpTableBytes = if (jumpTableEntryCount < 0) 0L else jumpTableEntryCount.toLong() * 8L
        val sliceLength = length - jumpTableBytes
        if (sliceLength < 0L) {
            throw CorruptIndexException("Invalid IndexedDISI length=$length jumpTableEntries=$jumpTableEntryCount")
        }
        val slice = data.slice("docs", offset, sliceLength)
        val denseRankBytes = when {
            denseRankPower == (-1).toByte() -> 0
            denseRankPower in 7..15 -> DENSE_BLOCK_LONGS ushr (denseRankPower - 7)
            else -> throw CorruptIndexException("Invalid IndexedDISI denseRankPower: $denseRankPower")
        }
        val out = IntArray(expectedCount)
        var outIdx = 0
        while (slice.filePointer < slice.length) {
            val block = slice.readShort().toInt() and 0xFFFF
            val numValues = 1 + (slice.readShort().toInt() and 0xFFFF)
            val blockBase = block shl 16
            if (numValues <= MAX_ARRAY_LENGTH) {
                for (i in 0 until numValues) {
                    val doc = blockBase or (slice.readShort().toInt() and 0xFFFF)
                    if (doc == DocIdSetIterator.NO_MORE_DOCS) {
                        if (outIdx != expectedCount) {
                            throw CorruptIndexException("IndexedDISI doc count mismatch: $outIdx vs $expectedCount")
                        }
                        return out
                    }
                    if (outIdx >= expectedCount) {
                        throw CorruptIndexException("IndexedDISI exceeds expected count $expectedCount")
                    }
                    out[outIdx++] = doc
                }
            } else if (numValues == 65536) {
                if (outIdx + 65536 > expectedCount) {
                    throw CorruptIndexException("IndexedDISI ALL block exceeds expected count $expectedCount")
                }
                for (i in 0 until 65536) {
                    out[outIdx++] = blockBase or i
                }
            } else {
                if (denseRankBytes > 0) {
                    slice.skipBytes(denseRankBytes.toLong())
                }
                for (wordIdx in 0 until DENSE_BLOCK_LONGS) {
                    var word = slice.readLong()
                    while (word != 0L) {
                        val bit = word.countTrailingZeroBits()
                        val doc = blockBase or (wordIdx shl 6) or bit
                        if (outIdx >= expectedCount) {
                            throw CorruptIndexException("IndexedDISI DENSE block exceeds expected count $expectedCount")
                        }
                        out[outIdx++] = doc
                        word = word and (word - 1L)
                    }
                }
            }
        }
        if (outIdx != expectedCount) {
            throw CorruptIndexException("IndexedDISI truncated before NO_MORE_DOCS: $outIdx vs $expectedCount")
        }
        return out
    }
}

/**
 * Read-only support for Apache Lucene's `Lucene80NormsFormat` (`.nvm` metadata + `.nvd` data).
 */
public object Lucene80NormsFormat {
    /** File extension of the norms data file. */
    public const val DATA_EXTENSION: String = "nvd"

    /** File extension of the norms metadata file. */
    public const val METADATA_EXTENSION: String = "nvm"

    internal const val DATA_CODEC: String = "Lucene80NormsData"
    internal const val METADATA_CODEC: String = "Lucene80NormsMetadata"
    internal const val VERSION_START: Int = 0
    internal const val VERSION_CURRENT: Int = VERSION_START

    /**
     * Reads all norm fields for [segment] from [dir], keyed by field number.
     */
    public fun read(
        dir: Directory,
        segment: SegmentInfo,
        fieldInfos: FieldInfos? = null,
        segmentSuffix: String = "",
    ): Map<Int, FieldNorms> {
        class Entry(
            val docsOffset: Long,
            val docsLength: Long,
            val jumpTableEntryCount: Int,
            val denseRankPower: Byte,
            val numDocs: Int,
            val bytesPerNorm: Int,
            val normsOffset: Long,
        )

        val entries = LinkedHashMap<Int, Entry>()
        val metaName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, METADATA_EXTENSION)
        val metaVersion = EndiannessReverserUtil.openChecksumInput(dir, metaName).use { meta ->
            val v = CodecUtil.checkIndexHeader(
                meta,
                METADATA_CODEC,
                VERSION_START,
                VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )
            while (true) {
                val fieldNumber = meta.readInt()
                if (fieldNumber == -1) break
                if (fieldInfos != null) {
                    val info = fieldInfos.byNumber(fieldNumber)
                        ?: throw CorruptIndexException("Invalid field number in norms metadata: $fieldNumber")
                    if (!info.hasNorms) {
                        throw CorruptIndexException("Field ${info.name} does not have norms enabled")
                    }
                }
                val docsOffset = meta.readLong()
                val docsLength = meta.readLong()
                val jumpTableEntryCount = meta.readShort().toInt()
                val denseRankPower = meta.readByte()
                val numDocs = meta.readInt()
                val bytesPerNorm = meta.readByte().toInt()
                if (bytesPerNorm !in setOf(0, 1, 2, 4, 8)) {
                    throw CorruptIndexException("Invalid bytesPerValue: $bytesPerNorm, field: $fieldNumber")
                }
                val normsOffset = meta.readLong()
                entries[fieldNumber] = Entry(
                    docsOffset = docsOffset,
                    docsLength = docsLength,
                    jumpTableEntryCount = jumpTableEntryCount,
                    denseRankPower = denseRankPower,
                    numDocs = numDocs,
                    bytesPerNorm = bytesPerNorm,
                    normsOffset = normsOffset,
                )
            }
            CodecUtil.checkFooter(meta)
            v
        }

        val dataName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, DATA_EXTENSION)
        EndiannessReverserUtil.openInput(dir, dataName).use { data ->
            val dataVersion = CodecUtil.checkIndexHeader(
                data,
                DATA_CODEC,
                VERSION_START,
                VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )
            if (dataVersion != metaVersion) {
                throw CorruptIndexException("Format versions mismatch: meta=$metaVersion,data=$dataVersion")
            }
            CodecUtil.retrieveChecksum(data)
            return entries.mapValues { (_, e) ->
                val docs = when (e.docsOffset) {
                    -2L -> IntArray(0)
                    -1L -> IntArray(segment.maxDoc) { it }
                    else -> LegacyIndexedDisi.readAllDocs(
                        data = data,
                        offset = e.docsOffset,
                        length = e.docsLength,
                        jumpTableEntryCount = e.jumpTableEntryCount,
                        denseRankPower = e.denseRankPower,
                        expectedCount = e.numDocs,
                    )
                }
                val values = if (e.bytesPerNorm == 0) {
                    LongArray(docs.size) { e.normsOffset }
                } else {
                    data.seek(e.normsOffset)
                    LongArray(docs.size) {
                        when (e.bytesPerNorm) {
                            1 -> data.readByte().toLong()
                            2 -> data.readShort().toLong()
                            4 -> data.readInt().toLong()
                            else -> data.readLong()
                        }
                    }
                }
                FieldNorms(docs, values)
            }
        }
    }
}

/**
 * Read-only support for Apache Lucene's `Lucene80DocValuesFormat` (`.dvm` metadata + `.dvd` data).
 */
public object Lucene80DocValuesFormat {
    /** File extension of the doc-values data file. */
    public const val DATA_EXTENSION: String = "dvd"

    /** File extension of the doc-values metadata file. */
    public const val METADATA_EXTENSION: String = "dvm"

    internal const val DATA_CODEC: String = "Lucene80DocValuesData"
    internal const val METADATA_CODEC: String = "Lucene80DocValuesMetadata"
    internal const val MODE_KEY: String = "Lucene80DocValuesFormat.mode"

    internal const val VERSION_START: Int = 0
    internal const val VERSION_BIN_COMPRESSED: Int = 1
    internal const val VERSION_CONFIGURABLE_COMPRESSION: Int = 2
    internal const val VERSION_CURRENT: Int = VERSION_CONFIGURABLE_COMPRESSION

    private const val TYPE_NUMERIC: Byte = 0
    private const val TYPE_BINARY: Byte = 1
    private const val TYPE_SORTED: Byte = 2
    private const val TYPE_SORTED_SET: Byte = 3
    private const val TYPE_SORTED_NUMERIC: Byte = 4

    private const val TERMS_DICT_BLOCK_LZ4_SHIFT = 6
    private const val TERMS_DICT_COMPRESSOR_LZ4_CODE = 1
    private const val TERMS_DICT_BLOCK_LZ4_CODE =
        (TERMS_DICT_BLOCK_LZ4_SHIFT shl 16) or TERMS_DICT_COMPRESSOR_LZ4_CODE

    private open class NumericEntry {
        var table: LongArray? = null
        var blockShift: Int = -1
        var bitsPerValue: Byte = 0
        var docsWithFieldOffset: Long = 0
        var docsWithFieldLength: Long = 0
        var jumpTableEntryCount: Int = -1
        var denseRankPower: Byte = -1
        var numValues: Long = 0
        var minValue: Long = 0
        var gcd: Long = 0
        var valuesOffset: Long = 0
        var valuesLength: Long = 0
        var valueJumpTableOffset: Long = -1L
    }

    private class BinaryEntry {
        var compressed: Boolean = false
        var dataOffset: Long = 0
        var dataLength: Long = 0
        var docsWithFieldOffset: Long = 0
        var docsWithFieldLength: Long = 0
        var jumpTableEntryCount: Int = -1
        var denseRankPower: Byte = -1
        var numDocsWithField: Int = 0
        var minLength: Int = 0
        var maxLength: Int = 0
        var addressesOffset: Long = 0
        var addressesLength: Long = 0
        var addressesMeta: LegacyDirectMonotonicReader.Meta? = null
        var numCompressedChunks: Int = 0
        var docsPerChunkShift: Int = 0
        var maxUncompressedChunkSize: Int = 0
    }

    private open class TermsDictEntry {
        var termsDictSize: Long = 0
        var termsDictBlockShift: Int = 0
        var compressed: Boolean = false
        var termsAddressesMeta: LegacyDirectMonotonicReader.Meta? = null
        var maxTermLength: Int = 0
        var maxBlockLength: Int = 0
        var termsDataOffset: Long = 0
        var termsDataLength: Long = 0
        var termsAddressesOffset: Long = 0
        var termsAddressesLength: Long = 0
        var termsDictIndexShift: Int = 0
        var termsIndexAddressesMeta: LegacyDirectMonotonicReader.Meta? = null
        var termsIndexOffset: Long = 0
        var termsIndexLength: Long = 0
        var termsIndexAddressesOffset: Long = 0
        var termsIndexAddressesLength: Long = 0
    }

    private class SortedEntry : TermsDictEntry() {
        var docsWithFieldOffset: Long = 0
        var docsWithFieldLength: Long = 0
        var jumpTableEntryCount: Int = -1
        var denseRankPower: Byte = -1
        var numDocsWithField: Int = 0
        var bitsPerValue: Byte = 0
        var ordsOffset: Long = 0
        var ordsLength: Long = 0
    }

    private class SortedSetEntry : TermsDictEntry() {
        var singleValueEntry: SortedEntry? = null
        var docsWithFieldOffset: Long = 0
        var docsWithFieldLength: Long = 0
        var jumpTableEntryCount: Int = -1
        var denseRankPower: Byte = -1
        var bitsPerValue: Byte = 0
        var ordsOffset: Long = 0
        var ordsLength: Long = 0
        var numDocsWithField: Int = 0
        var addressesOffset: Long = 0
        var addressesLength: Long = 0
        var addressesMeta: LegacyDirectMonotonicReader.Meta? = null
    }

    private class SortedNumericEntry : NumericEntry() {
        var numDocsWithField: Int = 0
        var addressesOffset: Long = 0
        var addressesLength: Long = 0
        var addressesMeta: LegacyDirectMonotonicReader.Meta? = null
    }

    private sealed class FieldEntry {
        class Numeric(val e: NumericEntry) : FieldEntry()
        class Binary(val e: BinaryEntry) : FieldEntry()
        class Sorted(val e: SortedEntry) : FieldEntry()
        class SortedSet(val e: SortedSetEntry) : FieldEntry()
        class SortedNumeric(val e: SortedNumericEntry) : FieldEntry()
    }

    /**
     * Reads every doc-values field for [segment] from [dir], keyed by field number.
     */
    public fun read(
        dir: Directory,
        segment: SegmentInfo,
        fieldInfos: FieldInfos,
        segmentSuffix: String = "",
    ): Map<Int, DocValuesField> {
        val entries = LinkedHashMap<Int, FieldEntry>()
        val metaName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, METADATA_EXTENSION)
        val version = EndiannessReverserUtil.openChecksumInput(dir, metaName).use { meta ->
            val v = CodecUtil.checkIndexHeader(
                meta,
                METADATA_CODEC,
                VERSION_START,
                VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )
            while (true) {
                val fieldNumber = meta.readInt()
                if (fieldNumber == -1) break
                val info = fieldInfos.byNumber(fieldNumber)
                    ?: throw CorruptIndexException("Invalid field number in doc values metadata: $fieldNumber")
                val entry: FieldEntry = when (val type = meta.readByte()) {
                    TYPE_NUMERIC -> FieldEntry.Numeric(readNumeric(meta, NumericEntry()))
                    TYPE_BINARY -> {
                        val compressed = if (v >= VERSION_CONFIGURABLE_COMPRESSION) {
                            val mode = info.attributes[MODE_KEY]
                                ?: throw CorruptIndexException("Missing $MODE_KEY attribute for field ${info.name}")
                            when (mode) {
                                "BEST_COMPRESSION" -> true
                                "BEST_SPEED" -> false
                                else -> throw CorruptIndexException("Unknown $MODE_KEY '$mode' for field ${info.name}")
                            }
                        } else {
                            v >= VERSION_BIN_COMPRESSED
                        }
                        FieldEntry.Binary(readBinary(meta, compressed))
                    }
                    TYPE_SORTED -> FieldEntry.Sorted(readSorted(meta))
                    TYPE_SORTED_SET -> FieldEntry.SortedSet(readSortedSet(meta))
                    TYPE_SORTED_NUMERIC -> FieldEntry.SortedNumeric(readSortedNumeric(meta))
                    else -> throw CorruptIndexException("Invalid doc values type $type for field ${info.name}")
                }
                entries[fieldNumber] = entry
            }
            CodecUtil.checkFooter(meta)
            v
        }

        val dataName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, DATA_EXTENSION)
        EndiannessReverserUtil.openInput(dir, dataName).use { data ->
            val dataVersion = CodecUtil.checkIndexHeader(
                data,
                DATA_CODEC,
                VERSION_START,
                VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )
            if (dataVersion != version) {
                throw CorruptIndexException("Format versions mismatch: meta=$version,data=$dataVersion")
            }
            CodecUtil.retrieveChecksum(data)
            val maxDoc = segment.maxDoc
            return entries.mapValues { (_, entry) ->
                when (entry) {
                    is FieldEntry.Numeric -> decodeNumeric(data, maxDoc, entry.e)
                    is FieldEntry.Binary -> decodeBinary(data, maxDoc, entry.e)
                    is FieldEntry.Sorted -> decodeSorted(data, maxDoc, entry.e)
                    is FieldEntry.SortedSet -> decodeSortedSet(data, maxDoc, entry.e)
                    is FieldEntry.SortedNumeric -> decodeSortedNumeric(data, maxDoc, entry.e)
                }
            }
        }
    }

    private fun readNumeric(meta: IndexInput, entry: NumericEntry): NumericEntry {
        entry.docsWithFieldOffset = meta.readLong()
        entry.docsWithFieldLength = meta.readLong()
        entry.jumpTableEntryCount = meta.readShort().toInt()
        entry.denseRankPower = meta.readByte()
        entry.numValues = meta.readLong()
        val tableSize = meta.readInt()
        if (tableSize > 256) throw CorruptIndexException("Invalid numeric table size: $tableSize")
        if (tableSize >= 0) {
            entry.table = LongArray(tableSize) { meta.readLong() }
        }
        entry.blockShift = if (tableSize < -1) -2 - tableSize else -1
        entry.bitsPerValue = meta.readByte()
        entry.minValue = meta.readLong()
        entry.gcd = meta.readLong()
        entry.valuesOffset = meta.readLong()
        entry.valuesLength = meta.readLong()
        entry.valueJumpTableOffset = meta.readLong()
        return entry
    }

    private fun readBinary(meta: IndexInput, compressed: Boolean): BinaryEntry {
        val entry = BinaryEntry()
        entry.compressed = compressed
        entry.dataOffset = meta.readLong()
        entry.dataLength = meta.readLong()
        entry.docsWithFieldOffset = meta.readLong()
        entry.docsWithFieldLength = meta.readLong()
        entry.jumpTableEntryCount = meta.readShort().toInt()
        entry.denseRankPower = meta.readByte()
        entry.numDocsWithField = meta.readInt()
        entry.minLength = meta.readInt()
        entry.maxLength = meta.readInt()
        if ((entry.compressed && entry.numDocsWithField > 0) || entry.minLength < entry.maxLength) {
            entry.addressesOffset = meta.readLong()
            var numAddresses = entry.numDocsWithField + 1L
            if (entry.compressed) {
                entry.numCompressedChunks = meta.readVInt()
                entry.docsPerChunkShift = meta.readVInt()
                entry.maxUncompressedChunkSize = meta.readVInt()
                numAddresses = entry.numCompressedChunks.toLong()
            }
            val blockShift = meta.readVInt()
            entry.addressesMeta = LegacyDirectMonotonicReader.loadMeta(meta, numAddresses, blockShift)
            entry.addressesLength = meta.readLong()
        }
        return entry
    }

    private fun readSorted(meta: IndexInput): SortedEntry {
        val entry = SortedEntry()
        entry.docsWithFieldOffset = meta.readLong()
        entry.docsWithFieldLength = meta.readLong()
        entry.jumpTableEntryCount = meta.readShort().toInt()
        entry.denseRankPower = meta.readByte()
        entry.numDocsWithField = meta.readInt()
        entry.bitsPerValue = meta.readByte()
        entry.ordsOffset = meta.readLong()
        entry.ordsLength = meta.readLong()
        readTermDict(meta, entry)
        return entry
    }

    private fun readSortedSet(meta: IndexInput): SortedSetEntry {
        val entry = SortedSetEntry()
        when (val multiValued = meta.readByte()) {
            0.toByte() -> {
                entry.singleValueEntry = readSorted(meta)
                return entry
            }
            1.toByte() -> Unit
            else -> throw CorruptIndexException("Invalid multiValued flag: $multiValued")
        }
        entry.docsWithFieldOffset = meta.readLong()
        entry.docsWithFieldLength = meta.readLong()
        entry.jumpTableEntryCount = meta.readShort().toInt()
        entry.denseRankPower = meta.readByte()
        entry.bitsPerValue = meta.readByte()
        entry.ordsOffset = meta.readLong()
        entry.ordsLength = meta.readLong()
        entry.numDocsWithField = meta.readInt()
        entry.addressesOffset = meta.readLong()
        val blockShift = meta.readVInt()
        entry.addressesMeta = LegacyDirectMonotonicReader.loadMeta(meta, entry.numDocsWithField + 1L, blockShift)
        entry.addressesLength = meta.readLong()
        readTermDict(meta, entry)
        return entry
    }

    private fun readSortedNumeric(meta: IndexInput): SortedNumericEntry {
        val entry = SortedNumericEntry()
        readNumeric(meta, entry)
        entry.numDocsWithField = meta.readInt()
        if (entry.numDocsWithField != entry.numValues.toInt()) {
            entry.addressesOffset = meta.readLong()
            val blockShift = meta.readVInt()
            entry.addressesMeta = LegacyDirectMonotonicReader.loadMeta(meta, entry.numDocsWithField + 1L, blockShift)
            entry.addressesLength = meta.readLong()
        }
        return entry
    }

    private fun readTermDict(meta: IndexInput, entry: TermsDictEntry) {
        entry.termsDictSize = meta.readVLong()
        val termsDictBlockCode = meta.readInt()
        if (termsDictBlockCode == TERMS_DICT_BLOCK_LZ4_CODE) {
            entry.compressed = true
            entry.termsDictBlockShift = TERMS_DICT_BLOCK_LZ4_SHIFT
        } else {
            entry.termsDictBlockShift = termsDictBlockCode
        }
        val blockShift = meta.readInt()
        val addressesSize = (entry.termsDictSize + (1L shl entry.termsDictBlockShift) - 1L) ushr entry.termsDictBlockShift
        entry.termsAddressesMeta = LegacyDirectMonotonicReader.loadMeta(meta, addressesSize, blockShift)
        entry.maxTermLength = meta.readInt()
        if (entry.compressed) {
            entry.maxBlockLength = meta.readInt()
        }
        entry.termsDataOffset = meta.readLong()
        entry.termsDataLength = meta.readLong()
        entry.termsAddressesOffset = meta.readLong()
        entry.termsAddressesLength = meta.readLong()
        entry.termsDictIndexShift = meta.readInt()
        val indexSize = (entry.termsDictSize + (1L shl entry.termsDictIndexShift) - 1L) ushr entry.termsDictIndexShift
        entry.termsIndexAddressesMeta = LegacyDirectMonotonicReader.loadMeta(meta, 1L + indexSize, blockShift)
        entry.termsIndexOffset = meta.readLong()
        entry.termsIndexLength = meta.readLong()
        entry.termsIndexAddressesOffset = meta.readLong()
        entry.termsIndexAddressesLength = meta.readLong()
    }

    private fun docs(
        data: IndexInput,
        maxDoc: Int,
        docsOffset: Long,
        docsLength: Long,
        jumpTableEntryCount: Int,
        denseRankPower: Byte,
        expectedCount: Int,
    ): IntArray = when (docsOffset) {
        -2L -> IntArray(0)
        -1L -> IntArray(maxDoc) { it }
        else -> LegacyIndexedDisi.readAllDocs(
            data = data,
            offset = docsOffset,
            length = docsLength,
            jumpTableEntryCount = jumpTableEntryCount,
            denseRankPower = denseRankPower,
            expectedCount = expectedCount,
        )
    }

    private fun decodeNumericValues(data: IndexInput, entry: NumericEntry): LongArray {
        val count = entry.numValues.toInt()
        if (count == 0) return LongArray(0)
        if (entry.bitsPerValue == 0.toByte()) return LongArray(count) { entry.minValue }
        val slice = data.randomAccessSlice(entry.valuesOffset, entry.valuesLength)
        if (entry.blockShift >= 0) {
            val out = LongArray(count)
            val blockSize = 1 shl entry.blockShift
            var pos = 0L
            var idx = 0
            while (idx < count) {
                val bpv = slice.readByte(pos++).toInt() and 0xFF
                val delta = slice.readLong(pos)
                pos += 8L
                val blockCount = minOf(blockSize, count - idx)
                if (bpv == 0) {
                    for (k in 0 until blockCount) {
                        out[idx + k] = delta
                    }
                } else {
                    val byteLen = slice.readInt(pos)
                    pos += 4L
                    val blockValues = LegacyDirectReader.getInstance(slice, bpv, pos)
                    for (k in 0 until blockCount) {
                        out[idx + k] = entry.gcd * blockValues.get(k.toLong()) + delta
                    }
                    pos += byteLen.toLong()
                }
                idx += blockCount
            }
            return out
        }
        val reader = LegacyDirectReader.getInstance(slice, entry.bitsPerValue.toInt())
        val table = entry.table
        return if (table != null) {
            LongArray(count) { i -> table[reader.get(i.toLong()).toInt()] }
        } else {
            LongArray(count) { i -> entry.gcd * reader.get(i.toLong()) + entry.minValue }
        }
    }

    private fun decodeNumeric(data: IndexInput, maxDoc: Int, entry: NumericEntry): DocValuesField.Numeric {
        val docIds = docs(
            data,
            maxDoc,
            entry.docsWithFieldOffset,
            entry.docsWithFieldLength,
            entry.jumpTableEntryCount,
            entry.denseRankPower,
            entry.numValues.toInt(),
        )
        return DocValuesField.Numeric(docIds, decodeNumericValues(data, entry))
    }

    private fun decodeBinary(data: IndexInput, maxDoc: Int, entry: BinaryEntry): DocValuesField.Binary {
        if (entry.docsWithFieldOffset == -2L) {
            return DocValuesField.Binary(IntArray(0), emptyList())
        }
        val docIds = docs(
            data,
            maxDoc,
            entry.docsWithFieldOffset,
            entry.docsWithFieldLength,
            entry.jumpTableEntryCount,
            entry.denseRankPower,
            entry.numDocsWithField,
        )
        if (!entry.compressed) {
            val bytesSlice = data.slice("fixed-binary", entry.dataOffset, entry.dataLength)
            if (entry.minLength == entry.maxLength) {
                val len = entry.maxLength
                val values = List(docIds.size) { i ->
                    bytesSlice.seek(i.toLong() * len)
                    ByteArray(len).also { if (len > 0) bytesSlice.readBytes(it, 0, len) }
                }
                return DocValuesField.Binary(docIds, values)
            }
            val addressesData = data.randomAccessSlice(entry.addressesOffset, entry.addressesLength)
            val addresses = LegacyDirectMonotonicReader.getInstance(entry.addressesMeta!!, addressesData)
            val values = List(docIds.size) { i ->
                val start = addresses.get(i.toLong())
                val len = (addresses.get(i + 1L) - start).toInt()
                bytesSlice.seek(start)
                ByteArray(len).also { if (len > 0) bytesSlice.readBytes(it, 0, len) }
            }
            return DocValuesField.Binary(docIds, values)
        }

        val addressesData = data.randomAccessSlice(entry.addressesOffset, entry.addressesLength)
        val addresses = LegacyDirectMonotonicReader.getInstance(entry.addressesMeta!!, addressesData)
        val docsPerChunk = 1 shl entry.docsPerChunkShift
        val starts = IntArray(docsPerChunk + 1)
        val chunkBuf = ByteArray(entry.maxUncompressedChunkSize)
        val values = ArrayList<ByteArray>(docIds.size)

        var chunkId = 0L
        var docIdx = 0
        while (docIdx < docIds.size) {
            data.seek(addresses.get(chunkId))
            var uncompressedLen = 0
            var onlyLength = -1
            for (i in 0 until docsPerChunk) {
                if (i == 0) {
                    val lengthPlusSame = data.readVInt()
                    val sameIndicator = lengthPlusSame and 1
                    val firstLen = lengthPlusSame ushr 1
                    if (sameIndicator == 1) {
                        onlyLength = firstLen
                    }
                    uncompressedLen += firstLen
                } else {
                    uncompressedLen += if (onlyLength == -1) data.readVInt() else onlyLength
                }
                starts[i + 1] = uncompressedLen
            }
            if (uncompressedLen > 0) {
                LZ4.decompress(data, uncompressedLen, chunkBuf, 0)
            }
            val take = minOf(docsPerChunk, docIds.size - docIdx)
            for (i in 0 until take) {
                values += chunkBuf.copyOfRange(starts[i], starts[i + 1])
            }
            docIdx += take
            chunkId++
        }
        return DocValuesField.Binary(docIds, values)
    }

    private fun decodeTermsDict(data: IndexInput, entry: TermsDictEntry): List<ByteArray> {
        val size = entry.termsDictSize.toInt()
        if (size == 0) return emptyList()
        val bytes = data.slice("terms", entry.termsDataOffset, entry.termsDataLength)
        val blockMask = (1 shl entry.termsDictBlockShift) - 1
        val out = ArrayList<ByteArray>(size)
        val current = ByteArray(entry.maxTermLength)
        var currentLen = 0
        val blockBuffer = if (entry.compressed) ByteArray(entry.maxBlockLength + 7) else null
        var blockInput: ByteArrayDataInput? = null

        for (ord in 0 until size) {
            if ((ord and blockMask) == 0) {
                currentLen = bytes.readVInt()
                if (currentLen > 0) bytes.readBytes(current, 0, currentLen)
                if (entry.compressed) {
                    val offset = bytes.filePointer
                    if (offset < entry.termsDataLength - 1) {
                        val decompLen = bytes.readVInt()
                        LZ4.decompress(bytes, decompLen, blockBuffer!!, 0)
                        blockInput = ByteArrayDataInput(blockBuffer, 0, decompLen)
                    }
                }
            } else {
                val input: DataInput = if (entry.compressed) blockInput!! else bytes
                val token = input.readByte().toInt() and 0xFF
                var prefixLength = token and 0x0F
                var suffixLength = 1 + (token ushr 4)
                if (prefixLength == 15) prefixLength += input.readVInt()
                if (suffixLength == 16) suffixLength += input.readVInt()
                currentLen = prefixLength + suffixLength
                input.readBytes(current, prefixLength, suffixLength)
            }
            out += current.copyOf(currentLen)
        }
        return out
    }

    private fun decodeSorted(data: IndexInput, maxDoc: Int, entry: SortedEntry): DocValuesField.Sorted {
        if (entry.docsWithFieldOffset == -2L) {
            return DocValuesField.Sorted(IntArray(0), emptyList())
        }
        val docIds = docs(
            data,
            maxDoc,
            entry.docsWithFieldOffset,
            entry.docsWithFieldLength,
            entry.jumpTableEntryCount,
            entry.denseRankPower,
            entry.numDocsWithField,
        )
        val terms = decodeTermsDict(data, entry)
        val values = if (entry.bitsPerValue == 0.toByte()) {
            List(docIds.size) { terms[0] }
        } else {
            val ordsSlice = data.randomAccessSlice(entry.ordsOffset, entry.ordsLength)
            val ords = LegacyDirectReader.getInstance(ordsSlice, entry.bitsPerValue.toInt())
            List(docIds.size) { i -> terms[ords.get(i.toLong()).toInt()] }
        }
        return DocValuesField.Sorted(docIds, values)
    }

    private fun decodeSortedSet(data: IndexInput, maxDoc: Int, entry: SortedSetEntry): DocValuesField.SortedSet {
        val single = entry.singleValueEntry
        if (single != null) {
            val s = decodeSorted(data, maxDoc, single)
            return DocValuesField.SortedSet(s.docs, s.values.map { listOf(it) })
        }
        if (entry.docsWithFieldOffset == -2L) {
            return DocValuesField.SortedSet(IntArray(0), emptyList())
        }
        val docIds = docs(
            data,
            maxDoc,
            entry.docsWithFieldOffset,
            entry.docsWithFieldLength,
            entry.jumpTableEntryCount,
            entry.denseRankPower,
            entry.numDocsWithField,
        )
        val terms = decodeTermsDict(data, entry)
        val ordsSlice = data.randomAccessSlice(entry.ordsOffset, entry.ordsLength)
        val ords = LegacyDirectReader.getInstance(ordsSlice, entry.bitsPerValue.toInt())
        val addressesData = data.randomAccessSlice(entry.addressesOffset, entry.addressesLength)
        val addresses = LegacyDirectMonotonicReader.getInstance(entry.addressesMeta!!, addressesData)
        val values = List(docIds.size) { i ->
            val start = addresses.get(i.toLong())
            val end = addresses.get(i + 1L)
            val list = ArrayList<ByteArray>((end - start).toInt())
            var cur = start
            while (cur < end) {
                list += terms[ords.get(cur++).toInt()]
            }
            list
        }
        return DocValuesField.SortedSet(docIds, values)
    }

    private fun decodeSortedNumeric(data: IndexInput, maxDoc: Int, entry: SortedNumericEntry): DocValuesField.SortedNumeric {
        if (entry.docsWithFieldOffset == -2L) {
            return DocValuesField.SortedNumeric(IntArray(0), emptyList())
        }
        val docIds = docs(
            data,
            maxDoc,
            entry.docsWithFieldOffset,
            entry.docsWithFieldLength,
            entry.jumpTableEntryCount,
            entry.denseRankPower,
            entry.numDocsWithField,
        )
        val allValues = decodeNumericValues(data, entry)
        if (entry.numDocsWithField == entry.numValues.toInt()) {
            return DocValuesField.SortedNumeric(docIds, List(docIds.size) { i -> longArrayOf(allValues[i]) })
        }
        val addressesData = data.randomAccessSlice(entry.addressesOffset, entry.addressesLength)
        val addresses = LegacyDirectMonotonicReader.getInstance(entry.addressesMeta!!, addressesData)
        val perDoc = List(docIds.size) { i ->
            val start = addresses.get(i.toLong()).toInt()
            val end = addresses.get(i + 1L).toInt()
            allValues.copyOfRange(start, end)
        }
        return DocValuesField.SortedNumeric(docIds, perDoc)
    }
}
