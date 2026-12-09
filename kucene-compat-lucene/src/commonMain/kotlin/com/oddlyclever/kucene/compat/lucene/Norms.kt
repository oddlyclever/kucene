package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory

/**
 * One field's norms: an encoded length value for each document that has the field.
 *
 * @property docs the documents with a value, strictly increasing.
 * @property values each document's value, in the same order as [docs].
 */
public class FieldNorms(public val docs: IntArray, public val values: LongArray) {
    init {
        require(docs.size == values.size) { "docs and values must have the same length" }
    }

    /** Returns the norm of [doc], or null if it has none. */
    public fun get(doc: Int): Long? {
        var lo = 0
        var hi = docs.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            when {
                docs[mid] < doc -> lo = mid + 1
                docs[mid] > doc -> hi = mid - 1
                else -> return values[mid]
            }
        }
        return null
    }
}

/**
 * The `.nvm`/`.nvd` norms format used by Lucene 9.x and 10.x, byte-compatible with Lucene's
 * `Lucene90NormsFormat`.
 *
 * The metadata file lists, per field, which documents have a value (all, none, or an [IndexedDisi] set
 * in the data file) and how many bytes each value takes: 0 when every value is the same, otherwise the
 * narrowest of 1, 2, 4 or 8 that holds the range.
 */
public object Lucene90NormsFormat {
    /** File extension of the norms data file. */
    public const val DATA_EXTENSION: String = "nvd"

    /** File extension of the norms metadata file. */
    public const val METADATA_EXTENSION: String = "nvm"

    internal const val DATA_CODEC = "Lucene90NormsData"
    internal const val METADATA_CODEC = "Lucene90NormsMetadata"
    internal const val VERSION_CURRENT = 0

    /**
     * Writes [norms], keyed by field number in the order to write them, for [segment].
     *
     * @throws IllegalArgumentException if a field's docs fall outside the segment.
     */
    public fun write(dir: Directory, segment: SegmentInfo, norms: Map<Int, FieldNorms>, segmentSuffix: String = "") {
        val maxDoc = segment.maxDoc
        dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, DATA_EXTENSION)).use { data ->
            dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, METADATA_EXTENSION)).use { meta ->
                CodecUtil.writeIndexHeader(data, DATA_CODEC, VERSION_CURRENT, segment.id, segmentSuffix)
                CodecUtil.writeIndexHeader(meta, METADATA_CODEC, VERSION_CURRENT, segment.id, segmentSuffix)
                for ((fieldNumber, field) in norms) {
                    require(field.docs.all { it in 0 until maxDoc }) { "Field $fieldNumber has docs outside 0..<$maxDoc" }
                    meta.writeInt(fieldNumber)
                    when (field.docs.size) {
                        0 -> writeNoDisi(meta, -2)
                        maxDoc -> writeNoDisi(meta, -1)
                        else -> {
                            val offset = data.filePointer
                            meta.writeLong(offset)
                            val jumpTableEntryCount = IndexedDisi.write(field.docs, data)
                            meta.writeLong(data.filePointer - offset)
                            meta.writeShort(jumpTableEntryCount)
                            meta.writeByte(IndexedDisi.DEFAULT_DENSE_RANK_POWER)
                        }
                    }
                    meta.writeInt(field.docs.size)
                    val min = field.values.minOrNull() ?: Long.MAX_VALUE
                    val max = field.values.maxOrNull() ?: Long.MIN_VALUE
                    val bytesPerValue = bytesPerValue(min, max)
                    meta.writeByte(bytesPerValue.toByte())
                    if (bytesPerValue == 0) {
                        meta.writeLong(min)
                    } else {
                        meta.writeLong(data.filePointer)
                        for (v in field.values) {
                            when (bytesPerValue) {
                                1 -> data.writeByte(v.toByte())
                                2 -> data.writeShort(v.toInt().toShort())
                                4 -> data.writeInt(v.toInt())
                                else -> data.writeLong(v)
                            }
                        }
                    }
                }
                meta.writeInt(-1)
                CodecUtil.writeFooter(meta)
                CodecUtil.writeFooter(data)
            }
        }
    }

    /**
     * Reads every field's norms for [segment], keyed by field number.
     *
     * @throws CorruptIndexException if either file is damaged or they disagree.
     */
    public fun read(dir: Directory, segment: SegmentInfo, segmentSuffix: String = ""): Map<Int, FieldNorms> {
        class Entry(
            val docsOffset: Long,
            val docsLength: Long,
            val denseRankPower: Byte,
            val numDocs: Int,
            val bytesPerValue: Int,
            val valuesOffsetOrConstant: Long,
        )
        val entries = LinkedHashMap<Int, Entry>()
        val version = dir.openChecksumInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, METADATA_EXTENSION)).use { meta ->
            val version = CodecUtil.checkIndexHeader(meta, METADATA_CODEC, VERSION_CURRENT, VERSION_CURRENT, segment.id, segmentSuffix)
            while (true) {
                val fieldNumber = meta.readInt()
                if (fieldNumber == -1) break
                val docsOffset = meta.readLong()
                val docsLength = meta.readLong()
                meta.readShort() // jump table entry count: only needed for seeking
                val denseRankPower = meta.readByte()
                val numDocs = meta.readInt()
                val bytesPerValue = meta.readByte().toInt()
                if (bytesPerValue !in setOf(0, 1, 2, 4, 8)) throw CorruptIndexException("Invalid bytesPerValue: $bytesPerValue, field: $fieldNumber")
                entries[fieldNumber] = Entry(docsOffset, docsLength, denseRankPower, numDocs, bytesPerValue, meta.readLong())
            }
            CodecUtil.checkFooter(meta)
            version
        }
        dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, DATA_EXTENSION)).use { data ->
            val dataVersion = CodecUtil.checkIndexHeader(data, DATA_CODEC, VERSION_CURRENT, VERSION_CURRENT, segment.id, segmentSuffix)
            if (dataVersion != version) throw CorruptIndexException("Format versions mismatch: meta=$version,data=$dataVersion")
            CodecUtil.checksumEntireFile(data)
            return entries.mapValues { (_, e) ->
                val docs = when (e.docsOffset) {
                    -2L -> IntArray(0)
                    -1L -> IntArray(segment.maxDoc) { it }
                    else -> IndexedDisi.read(data, e.docsOffset, e.docsLength, e.denseRankPower)
                }
                if (docs.size != e.numDocs) throw CorruptIndexException("norms doc count mismatch: ${docs.size} vs ${e.numDocs}")
                val values = if (e.bytesPerValue == 0) {
                    LongArray(docs.size) { e.valuesOffsetOrConstant }
                } else {
                    data.seek(e.valuesOffsetOrConstant)
                    LongArray(docs.size) {
                        when (e.bytesPerValue) {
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

    private fun writeNoDisi(meta: com.oddlyclever.kucene.store.IndexOutput, docsWithFieldOffset: Long) {
        meta.writeLong(docsWithFieldOffset)
        meta.writeLong(0L)
        meta.writeShort((-1).toShort())
        meta.writeByte((-1).toByte())
    }

    private fun bytesPerValue(min: Long, max: Long): Int = when {
        min >= max -> 0
        min >= Byte.MIN_VALUE && max <= Byte.MAX_VALUE -> 1
        min >= Short.MIN_VALUE && max <= Short.MAX_VALUE -> 2
        min >= Int.MIN_VALUE && max <= Int.MAX_VALUE -> 4
        else -> 8
    }
}
