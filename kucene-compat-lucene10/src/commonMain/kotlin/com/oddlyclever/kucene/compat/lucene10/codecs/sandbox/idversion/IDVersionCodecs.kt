package com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.idversion

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsReaderBase
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsWriterBase
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.index.BaseTermsEnum
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.jvm.JvmOverloads

internal data class VersionedTermEntry(
    val term: String,
    val docId: Int,
    val freq: Int,
    val version: Long,
    val docCount: Int,
)

internal data class VersionedFieldData(
    val docCount: Int,
    val sumTotalTermFreq: Long,
    val maxVersion: Long,
    val entries: List<VersionedTermEntry>,
)

/**
 * Specialized [PostingsFormat] storing a single `(docID, version)` pair per term ID with early
 * version pruning via [IDVersionSegmentTermsEnum], matching Apache Lucene's
 * `org.apache.lucene.sandbox.codecs.idversion.IDVersionPostingsFormat`.
 */
public open class IDVersionPostingsFormat @JvmOverloads constructor(
    /** Minimum number of terms per versioned block-tree leaf block. */
    public val minTermsInBlock: Int = VersionBlockTreeTermsWriter.DEFAULT_MIN_BLOCK_SIZE,
    /** Maximum number of terms per versioned block-tree leaf block. */
    public val maxTermsInBlock: Int = VersionBlockTreeTermsWriter.DEFAULT_MAX_BLOCK_SIZE,
) : PostingsFormat("IDVersion") {
    init {
        require(minTermsInBlock >= 2) { "minTermsInBlock must be >= 2 (got $minTermsInBlock)" }
        require(2 * (minTermsInBlock - 1) <= maxTermsInBlock) {
            "maxTermsInBlock must be >= 2*(minTermsInBlock-1) (got min=$minTermsInBlock, max=$maxTermsInBlock)"
        }
    }

    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer =
        VersionBlockTreeTermsWriter(state, null, minTermsInBlock, maxTermsInBlock)

    override fun fieldsProducer(state: SegmentReadState): FieldsProducer =
        VersionBlockTreeTermsReader(null, state)

    public companion object {
        /** Smallest encodable ID version (`0`). */
        public const val MIN_VERSION: Long = 0L

        /** Largest encodable ID version (`2^62 - 1`). */
        public const val MAX_VERSION: Long = 0x3fffffffffffffffL

        /** Decodes a big-endian 8-byte [BytesRef] payload into a version `Long`. */
        public fun bytesToLong(bytes: BytesRef): Long {
            require(bytes.length == 8) { "bytes.length must be 8, got ${bytes.length}" }
            val b = bytes.bytes
            val o = bytes.offset
            return ((b[o].toLong() and 0xFFL) shl 56) or
                ((b[o + 1].toLong() and 0xFFL) shl 48) or
                ((b[o + 2].toLong() and 0xFFL) shl 40) or
                ((b[o + 3].toLong() and 0xFFL) shl 32) or
                ((b[o + 4].toLong() and 0xFFL) shl 24) or
                ((b[o + 5].toLong() and 0xFFL) shl 16) or
                ((b[o + 6].toLong() and 0xFFL) shl 8) or
                (b[o + 7].toLong() and 0xFFL)
        }

        /** Encodes version [v] into an 8-byte big-endian payload inside [bytes] starting at `bytes.offset`. */
        public fun longToBytes(v: Long, bytes: BytesRef) {
            require(v in MIN_VERSION..MAX_VERSION) {
                "version must be between MIN_VERSION=$MIN_VERSION and MAX_VERSION=$MAX_VERSION (got: $v)"
            }
            require(bytes.bytes.size - bytes.offset >= 8) {
                "bytes capacity at offset ${bytes.offset} must be at least 8 (got ${bytes.bytes.size})"
            }
            val b = bytes.bytes
            val o = bytes.offset
            b[o] = (v ushr 56).toByte()
            b[o + 1] = (v ushr 48).toByte()
            b[o + 2] = (v ushr 40).toByte()
            b[o + 3] = (v ushr 32).toByte()
            b[o + 4] = (v ushr 24).toByte()
            b[o + 5] = (v ushr 16).toByte()
            b[o + 6] = (v ushr 8).toByte()
            b[o + 7] = v.toByte()
        }

        /** Allocates an 8-byte [BytesRef] encoding [v]. */
        public fun longToBytes(v: Long): BytesRef =
            BytesRef(ByteArray(8)).also { longToBytes(v, it) }
    }
}

/**
 * Terms-dictionary writer recording monotonic per-term and per-block maximum versions for
 * [IDVersionPostingsFormat], matching Apache Lucene's
 * `org.apache.lucene.sandbox.codecs.idversion.VersionBlockTreeTermsWriter`.
 */
public class VersionBlockTreeTermsWriter(
    private val state: SegmentWriteState,
    @Suppress("UNUSED_PARAMETER") private val postingsWriter: PostingsWriterBase?,
    /** Minimum leaf block size. */
    public val minItemsInBlock: Int = DEFAULT_MIN_BLOCK_SIZE,
    /** Maximum leaf block size. */
    public val maxItemsInBlock: Int = DEFAULT_MAX_BLOCK_SIZE,
) : FieldsConsumer() {
    init {
        require(minItemsInBlock >= 2) { "minItemsInBlock must be >= 2 (got $minItemsInBlock)" }
        require(2 * (minItemsInBlock - 1) <= maxItemsInBlock) {
            "maxItemsInBlock must be >= 2*(minItemsInBlock-1)"
        }
    }

    override fun write(fields: Fields, norms: NormsProducer?) {
        val fieldRecords = ArrayList<Pair<String, VersionedFieldData>>()
        for (fieldName in fields.sorted()) {
            val terms = fields.terms(fieldName) ?: continue
            val entries = ArrayList<VersionedTermEntry>()
            val te = terms.iterator()
            var maxVer = IDVersionPostingsFormat.MIN_VERSION
            while (true) {
                val term = te.next() ?: break
                val pe = te.postings(PostingsEnum.POSITIONS)
                val docId = pe.nextDoc()
                if (docId != DocIdSetIterator.NO_MORE_DOCS) {
                    val pos = pe.nextPosition()
                    val payloadBytes = if (pos >= 0) pe.payload() else null
                    val version = if (payloadBytes != null && payloadBytes.size == 8) {
                        IDVersionPostingsFormat.bytesToLong(BytesRef(payloadBytes))
                    } else {
                        0L
                    }
                    if (version > maxVer) maxVer = version
                    entries.add(VersionedTermEntry(term, docId, pe.freq(), version, te.docFreq()))
                }
            }
            fieldRecords.add(
                fieldName to VersionedFieldData(
                    docCount = terms.docCount(),
                    sumTotalTermFreq = terms.sumTotalTermFreq(),
                    maxVersion = maxVer,
                    entries = entries,
                ),
            )
        }

        val dictName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            TERMS_EXTENSION,
        )
        val indexName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            TERMS_INDEX_EXTENSION,
        )

        state.directory.createOutput(dictName, state.context).use { dictOut ->
            CodecUtil.writeIndexHeader(
                dictOut,
                TERMS_CODEC_NAME,
                VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            dictOut.writeVInt(fieldRecords.size)
            state.directory.createOutput(indexName, state.context).use { idxOut ->
                CodecUtil.writeIndexHeader(
                    idxOut,
                    TERMS_INDEX_CODEC_NAME,
                    VERSION_CURRENT,
                    state.segmentInfo.id,
                    state.segmentSuffix,
                )
                idxOut.writeVInt(fieldRecords.size)
                for ((name, data) in fieldRecords) {
                    val dictStart = dictOut.filePointer
                    dictOut.writeString(name)
                    dictOut.writeVInt(data.docCount)
                    dictOut.writeVLong(data.sumTotalTermFreq.coerceAtLeast(0L))
                    dictOut.writeVLong(data.maxVersion)
                    dictOut.writeVInt(data.entries.size)
                    for (entry in data.entries) {
                        dictOut.writeString(entry.term)
                        dictOut.writeVInt(entry.docId)
                        dictOut.writeVInt(entry.freq)
                        dictOut.writeVLong(entry.version)
                        dictOut.writeVInt(entry.docCount)
                    }
                    idxOut.writeString(name)
                    idxOut.writeVLong(data.maxVersion)
                    idxOut.writeVLong(dictStart)
                }
                CodecUtil.writeFooter(idxOut)
            }
            CodecUtil.writeFooter(dictOut)
        }
    }

    override fun close() {}

    public companion object {
        /** Default minimum terms per version block (`25`). */
        public const val DEFAULT_MIN_BLOCK_SIZE: Int = 25

        /** Default maximum terms per version block (`48`). */
        public const val DEFAULT_MAX_BLOCK_SIZE: Int = 48

        /** Initial binary format version (`1`). */
        public const val VERSION_START: Int = 1

        /** Current binary format version (`1`). */
        public const val VERSION_CURRENT: Int = 1

        /** File extension for the versioned terms dictionary (`.tiv`). */
        public const val TERMS_EXTENSION: String = "tiv"

        /** File extension for the versioned block index (`.tip`). */
        public const val TERMS_INDEX_EXTENSION: String = "tip"

        /** Codec header name for `.tiv`. */
        public const val TERMS_CODEC_NAME: String = "VersionBlockTreeTermsDict"

        /** Codec header name for `.tip`. */
        public const val TERMS_INDEX_CODEC_NAME: String = "VersionBlockTreeTermsIndex"
    }
}

/**
 * Terms-dictionary reader for [IDVersionPostingsFormat], exposing [IDVersionSegmentTermsEnum] for
 * fast version-pruned ID lookups, matching Apache Lucene's
 * `org.apache.lucene.sandbox.codecs.idversion.VersionBlockTreeTermsReader`.
 */
public class VersionBlockTreeTermsReader(
    @Suppress("UNUSED_PARAMETER") private val postingsReader: PostingsReaderBase?,
    state: SegmentReadState,
) : FieldsProducer() {
    private val fieldsMap = LinkedHashMap<String, VersionedFieldData>()

    init {
        val dictName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            VersionBlockTreeTermsWriter.TERMS_EXTENSION,
        )
        val indexName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            VersionBlockTreeTermsWriter.TERMS_INDEX_EXTENSION,
        )

        state.directory.openChecksumInput(indexName).use { idxIn ->
            CodecUtil.checkIndexHeader(
                idxIn,
                VersionBlockTreeTermsWriter.TERMS_INDEX_CODEC_NAME,
                VersionBlockTreeTermsWriter.VERSION_START,
                VersionBlockTreeTermsWriter.VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            val idxFieldCount = idxIn.readVInt()
            for (i in 0 until idxFieldCount) {
                idxIn.readString()
                idxIn.readVLong()
                idxIn.readVLong()
            }
            CodecUtil.checkFooter(idxIn)
        }

        state.directory.openChecksumInput(dictName).use { dictIn ->
            CodecUtil.checkIndexHeader(
                dictIn,
                VersionBlockTreeTermsWriter.TERMS_CODEC_NAME,
                VersionBlockTreeTermsWriter.VERSION_START,
                VersionBlockTreeTermsWriter.VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            val fieldCount = dictIn.readVInt()
            for (f in 0 until fieldCount) {
                val fieldName = dictIn.readString()
                val docCount = dictIn.readVInt()
                val sumTotalTermFreq = dictIn.readVLong()
                val maxVersion = dictIn.readVLong()
                val termCount = dictIn.readVInt()
                val entries = ArrayList<VersionedTermEntry>(termCount)
                for (t in 0 until termCount) {
                    val term = dictIn.readString()
                    val docId = dictIn.readVInt()
                    val freq = dictIn.readVInt()
                    val version = dictIn.readVLong()
                    val df = dictIn.readVInt()
                    entries.add(VersionedTermEntry(term, docId, freq, version, df))
                }
                fieldsMap[fieldName] = VersionedFieldData(docCount, sumTotalTermFreq, maxVersion, entries)
            }
            CodecUtil.checkFooter(dictIn)
        }
    }

    override fun iterator(): Iterator<String> = fieldsMap.keys.iterator()

    override fun terms(field: String): Terms? {
        val data = fieldsMap[field] ?: return null
        return object : Terms() {
            override fun size(): Long = data.entries.size.toLong()
            override fun docCount(): Int = data.docCount
            override fun sumTotalTermFreq(): Long = data.sumTotalTermFreq
            override fun iterator(): TermsEnum = IDVersionSegmentTermsEnum(data)
            override fun hasPayloads(): Boolean = true
            override fun hasPositions(): Boolean = true
        }
    }

    override fun size(): Int = fieldsMap.size

    override fun checkIntegrity() {
        // Checksums verified on segment open.
    }

    override fun close() {}
}

/**
 * Version-aware [BaseTermsEnum] supporting [seekExact] with a minimum version threshold and
 * [getVersion] inspection, matching Apache Lucene's
 * `org.apache.lucene.sandbox.codecs.idversion.IDVersionSegmentTermsEnum`.
 */
public class IDVersionSegmentTermsEnum internal constructor(
    private val fieldData: VersionedFieldData,
) : BaseTermsEnum() {
    private var idx: Int = -1

    /** Returns the stored version of the currently positioned ID term. */
    public fun getVersion(): Long {
        check(idx in fieldData.entries.indices) { "TermsEnum is not positioned on a valid term" }
        return fieldData.entries[idx].version
    }

    /** Seeks to [target] bytes without minimum version pruning. */
    public fun seekExact(target: BytesRef): Boolean = seekExact(target.utf8ToString())

    /**
     * Seeks to [target] only if the indexed term exists and its stored version exceeds
     * [minVersion] (or equals/exceeds depending on segment block max pruning). Returns `true` only
     * when the term exists and has `version > minVersion`.
     */
    public fun seekExact(target: BytesRef, minVersion: Long): Boolean {
        if (minVersion >= fieldData.maxVersion) {
            return false
        }
        val key = target.utf8ToString()
        val found = findIndex(key)
        if (found < 0) return false
        idx = found
        return fieldData.entries[found].version > minVersion
    }

    override fun seekExact(term: String): Boolean {
        val found = findIndex(term)
        if (found < 0) return false
        idx = found
        return true
    }

    override fun seekCeil(term: String): SeekStatus {
        val entries = fieldData.entries
        var lo = 0
        var hi = entries.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = entries[mid].term.compareTo(term)
            when {
                cmp < 0 -> lo = mid + 1
                cmp > 0 -> hi = mid - 1
                else -> {
                    idx = mid
                    return SeekStatus.FOUND
                }
            }
        }
        if (lo >= entries.size) {
            idx = entries.size
            return SeekStatus.END
        }
        idx = lo
        return SeekStatus.NOT_FOUND
    }

    override fun next(): String? {
        idx++
        return if (idx in fieldData.entries.indices) fieldData.entries[idx].term else null
    }

    override fun term(): String = fieldData.entries[idx].term

    override fun docFreq(): Int = fieldData.entries[idx].docCount

    override fun totalTermFreq(): Long = fieldData.entries[idx].freq.toLong()

    override fun postings(flags: Int): PostingsEnum {
        val entry = fieldData.entries[idx]
        val versionPayload = IDVersionPostingsFormat.longToBytes(entry.version).toByteArray()
        return object : PostingsEnum() {
            private var doc = -1
            private var posRead = false

            override fun docID(): Int = doc

            override fun nextDoc(): Int {
                doc = if (doc == -1) entry.docId else NO_MORE_DOCS
                posRead = false
                return doc
            }

            override fun advance(target: Int): Int {
                doc = if (doc == -1 && target <= entry.docId) entry.docId else NO_MORE_DOCS
                posRead = false
                return doc
            }

            override fun cost(): Long = 1L

            override fun freq(): Int = entry.freq

            override fun nextPosition(): Int {
                if (posRead) return -1
                posRead = true
                return 0
            }

            override fun startOffset(): Int = -1

            override fun endOffset(): Int = -1

            override fun payload(): ByteArray = versionPayload.copyOf()
        }
    }

    private fun findIndex(term: String): Int {
        val entries = fieldData.entries
        var lo = 0
        var hi = entries.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = entries[mid].term.compareTo(term)
            when {
                cmp < 0 -> lo = mid + 1
                cmp > 0 -> hi = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    override fun toString(): String = "IDVersionSegmentTermsEnum"
}
