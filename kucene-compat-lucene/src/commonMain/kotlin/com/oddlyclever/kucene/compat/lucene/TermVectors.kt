package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput

/**
 * One term entry in a document's [FieldTermVector], holding optional positions, offsets, and payloads.
 *
 * @property term Raw UTF-8 or binary term bytes.
 * @property freq Total occurrences of this term in the document field (`>= 1`).
 * @property positions Sorted positions of each occurrence, or `null` if positions were not stored.
 * @property startOffsets Start character offsets for each occurrence, or `null` if offsets were not stored.
 * @property endOffsets End character offsets for each occurrence, or `null` if offsets were not stored.
 * @property payloads Per-occurrence payload bytes (`null` for occurrences without a payload), or `null`
 * if payloads were not stored for this field.
 */
public class TermVectorEntry(
    public val term: ByteArray,
    public val freq: Int,
    public val positions: IntArray? = null,
    public val startOffsets: IntArray? = null,
    public val endOffsets: IntArray? = null,
    public val payloads: List<ByteArray?>? = null,
) {
    init {
        require(freq >= 1) { "term freq must be >= 1 (got $freq)" }
        if (positions != null) {
            require(positions.size == freq) { "positions size ${positions.size} != freq $freq" }
        }
        require((startOffsets == null) == (endOffsets == null)) {
            "startOffsets and endOffsets must both be present or both be null"
        }
        if (startOffsets != null && endOffsets != null) {
            require(startOffsets.size == freq && endOffsets.size == freq) {
                "offsets size (${startOffsets.size}, ${endOffsets.size}) != freq $freq"
            }
        }
        if (payloads != null) {
            require(payloads.size == freq) { "payloads size ${payloads.size} != freq $freq" }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TermVectorEntry) return false
        if (freq != other.freq || !term.contentEquals(other.term)) return false
        if (!nullableIntArrayEquals(positions, other.positions)) return false
        if (!nullableIntArrayEquals(startOffsets, other.startOffsets)) return false
        if (!nullableIntArrayEquals(endOffsets, other.endOffsets)) return false
        val p1 = payloads
        val p2 = other.payloads
        if (p1 == null || p2 == null) return p1 === p2
        if (p1.size != p2.size) return false
        for (i in p1.indices) {
            val a = p1[i]
            val b = p2[i]
            if (a == null || b == null) {
                if (a !== b) return false
            } else if (!a.contentEquals(b)) {
                return false
            }
        }
        return true
    }

    override fun hashCode(): Int {
        var h = term.contentHashCode()
        h = 31 * h + freq
        h = 31 * h + (positions?.contentHashCode() ?: 0)
        h = 31 * h + (startOffsets?.contentHashCode() ?: 0)
        h = 31 * h + (endOffsets?.contentHashCode() ?: 0)
        if (payloads != null) {
            for (p in payloads) {
                h = 31 * h + (p?.contentHashCode() ?: 0)
            }
        }
        return h
    }

    override fun toString(): String = "TermVectorEntry(term=${term.decodeToString()}, freq=$freq)"

    private fun nullableIntArrayEquals(a: IntArray?, b: IntArray?): Boolean =
        if (a == null || b == null) a === b else a.contentEquals(b)
}

/**
 * Stored term vector data for one field of a single document.
 *
 * Terms must be ordered in strictly ascending unsigned byte order (`compareUnsigned`) so prefix
 * coding matches Apache Lucene's `Lucene90TermVectorsFormat`.
 *
 * @property fieldNumber Field number in the segment's `.fnm` field infos.
 * @property terms Sorted term entries for this field in the document.
 * @property hasPositions Whether term positions are stored for this field.
 * @property hasOffsets Whether character offsets are stored for this field.
 * @property hasPayloads Whether payloads are stored for this field (requires [hasPositions]).
 */
public data class FieldTermVector(
    public val fieldNumber: Int,
    public val terms: List<TermVectorEntry>,
    public val hasPositions: Boolean = terms.any { it.positions != null },
    public val hasOffsets: Boolean = terms.any { it.startOffsets != null },
    public val hasPayloads: Boolean = terms.any { it.payloads != null },
) {
    init {
        require(!hasPayloads || hasPositions) { "Term vector payloads require positions" }
        for (i in terms.indices) {
            val entry = terms[i]
            require((entry.positions != null) == hasPositions) {
                "Term $i hasPositions=${entry.positions != null}, expected $hasPositions"
            }
            require((entry.startOffsets != null) == hasOffsets) {
                "Term $i hasOffsets=${entry.startOffsets != null}, expected $hasOffsets"
            }
            require((entry.payloads != null) == hasPayloads) {
                "Term $i hasPayloads=${entry.payloads != null}, expected $hasPayloads"
            }
            if (i > 0) {
                require(compareUnsignedBytes(terms[i - 1].term, entry.term) < 0) {
                    "Terms must be strictly sorted in unsigned byte order at index $i"
                }
            }
        }
    }
}

/**
 * Random-access reader over a segment's compressed term vectors (`.tvd` / `.tvx` / `.tvm`), opened
 * via [Lucene90TermVectorsFormat.open].
 */
public class TermVectorsReader internal constructor(
    private val vectorsStream: IndexInput,
    private val fieldInfos: FieldInfos,
    private val chunkFirstDocs: LongArray,
    private val chunkPointers: LongArray,
    private val maxDoc: Int,
    private val deflate: Boolean,
    private val lucene8: Boolean = false,
) : AutoCloseable {
    private val chunkDocsCount = chunkFirstDocs.size - 1

    /** Verifies CRC-32 checksum integrity of the `.tvd` term-vectors data stream. */
    public fun checkIntegrity() {
        CodecUtil.checksumEntireFile(vectorsStream)
    }

    /** Returns a reader instance optimized for sequential merge iteration. */
    public fun getMergeInstance(): TermVectorsReader = this

    /**
     * Returns all term vector fields stored for [doc], or `null` if [doc] has no term vectors.
     *
     * @throws IllegalArgumentException if [doc] is outside `0 until maxDoc`.
     */
    public fun get(doc: Int): List<FieldTermVector>? {
        require(doc in 0 until maxDoc) { "doc $doc out of bounds 0..<$maxDoc" }
        val chunkIdx = findChunk(doc)
        vectorsStream.seek(chunkPointers[chunkIdx])

        val docBase = vectorsStream.readVInt()
        // Lucene 9 added a dirty-chunk bit below the document count; Lucene 8 writes the count alone.
        val chunkDocs = if (lucene8) vectorsStream.readVInt() else vectorsStream.readVInt() ushr 1
        if (doc < docBase || doc >= docBase + chunkDocs || docBase + chunkDocs > maxDoc) {
            throw CorruptIndexException("Invalid term vector chunk header: docBase=$docBase, chunkDocs=$chunkDocs, doc=$doc")
        }

        val skip: Int
        val numFields: Int
        val totalFields: Int
        if (chunkDocs == 1) {
            skip = 0
            numFields = vectorsStream.readVInt()
            totalFields = numFields
        } else {
            val fieldCounts = readBlockPackedAll(vectorsStream, chunkDocs)
            var s = 0
            for (i in 0 until (doc - docBase)) s += fieldCounts[i].toInt()
            skip = s
            numFields = fieldCounts[doc - docBase].toInt()
            var total = s + numFields
            for (i in (doc - docBase + 1) until chunkDocs) total += fieldCounts[i].toInt()
            totalFields = total
        }

        if (numFields == 0) return null

        // Distinct sorted field numbers in chunk
        val token = vectorsStream.readByte().toInt() and 0xFF
        val bitsPerFieldNum = token and 0x1F
        var totalDistinctFields = token ushr 5
        if (totalDistinctFields == 0x07) {
            totalDistinctFields += vectorsStream.readVInt()
        }
        totalDistinctFields += 1
        val fieldNums = readPackedMsb(vectorsStream, totalDistinctFields, bitsPerFieldNum)

        // Field number offsets and per-field flags
        val bitsPerOff = if (lucene8) packedBitsRequired((fieldNums.size - 1).toLong()) else DirectPacked.unsignedBitsRequired((fieldNums.size - 1).toLong())
        val allFieldNumOffs = readPackedInts(vectorsStream, totalFields, bitsPerOff)
        val fieldNumOffs = IntArray(numFields) { allFieldNumOffs[skip + it] }

        val flagsFormat = vectorsStream.readVInt()
        val allFlags: IntArray = when (flagsFormat) {
            0 -> {
                val distinctFlags = readPackedInts(vectorsStream, fieldNums.size, if (lucene8) LUCENE8_FLAGS_BITS else FLAGS_BITS)
                IntArray(totalFields) { i -> distinctFlags[allFieldNumOffs[i]] }
            }
            1 -> readPackedInts(vectorsStream, totalFields, if (lucene8) LUCENE8_FLAGS_BITS else FLAGS_BITS)
            else -> throw CorruptIndexException("Unknown term vector flags format: $flagsFormat")
        }

        // Number of terms per field occurrence
        val bitsPerNumTerms = vectorsStream.readVInt()
        val numTermsAll = readPackedInts(vectorsStream, totalFields, bitsPerNumTerms)
        var totalTerms = 0
        for (i in 0 until totalFields) totalTerms += numTermsAll[i]

        // Term prefix lengths and suffix lengths
        val allPrefixLengths = readBlockPackedAll(vectorsStream, totalTerms)
        val allSuffixLengths = readBlockPackedAll(vectorsStream, totalTerms)

        var termCursor = 0
        var docOff = 0
        for (i in 0 until skip) {
            val count = numTermsAll[i]
            for (j in 0 until count) docOff += allSuffixLengths[termCursor + j].toInt()
            termCursor += count
        }

        // Each field's prefix lengths start where the previous field's ended, as its suffix lengths do below.
        val docPrefixLengths = run {
            var prefixCursor = termCursor
            Array(numFields) { i ->
                val count = numTermsAll[skip + i]
                IntArray(count) { j -> allPrefixLengths[prefixCursor + j].toInt() }.also { prefixCursor += count }
            }
        }
        val docSuffixLengths = Array(numFields) { i ->
            val count = numTermsAll[skip + i]
            IntArray(count) { j -> allSuffixLengths[termCursor + j].toInt() }.also { termCursor += count }
        }
        var docLen = 0
        val fieldLengths = IntArray(numFields) { i ->
            docSuffixLengths[i].sum().also { docLen += it }
        }
        var tailLen = 0
        for (i in (skip + numFields) until totalFields) {
            val count = numTermsAll[i]
            for (j in 0 until count) tailLen += allSuffixLengths[termCursor + j].toInt()
            termCursor += count
        }
        val totalLen = docOff + docLen + tailLen

        // Term frequencies
        val allFreqsRaw = readBlockPackedAll(vectorsStream, totalTerms)
        val allFreqs = IntArray(totalTerms) { 1 + allFreqsRaw[it].toInt() }

        var totalPositions = 0
        var totalOffsets = 0
        var totalPayloads = 0
        var ti = 0
        for (i in 0 until totalFields) {
            val f = allFlags[i]
            val tc = numTermsAll[i]
            for (j in 0 until tc) {
                val freq = allFreqs[ti++]
                if ((f and Lucene90TermVectorsFormat.POSITIONS) != 0) totalPositions += freq
                if ((f and Lucene90TermVectorsFormat.OFFSETS) != 0) totalOffsets += freq
                if ((f and Lucene90TermVectorsFormat.PAYLOADS) != 0) totalPayloads += freq
            }
        }

        val docTermStartIndex = IntArray(numFields)
        val docTermFreqs = Array(numFields) { IntArray(0) }
        val docPosIndex = Array(numFields) { IntArray(0) }
        run {
            var idx = 0
            for (i in 0 until skip) idx += numTermsAll[i]
            for (i in 0 until numFields) {
                docTermStartIndex[i] = idx
                val tc = numTermsAll[skip + i]
                val freqs = IntArray(tc) { j -> allFreqs[idx + j] }
                docTermFreqs[i] = freqs
                val pIdx = IntArray(tc + 1)
                for (j in 0 until tc) pIdx[j + 1] = pIdx[j] + freqs[j]
                docPosIndex[i] = pIdx
                idx += tc
            }
        }

        // Positions
        val docPositions = arrayOfNulls<IntArray>(numFields)
        if (totalPositions > 0) {
            val allPos = readBlockPackedAll(vectorsStream, totalPositions)
            var pCursor = 0
            var tIdx = 0
            for (i in 0 until totalFields) {
                val f = allFlags[i]
                val tc = numTermsAll[i]
                var fieldPosSum = 0
                for (j in 0 until tc) fieldPosSum += allFreqs[tIdx + j]
                tIdx += tc
                if ((f and Lucene90TermVectorsFormat.POSITIONS) != 0) {
                    if (i >= skip && i < skip + numFields) {
                        val fIdx = i - skip
                        docPositions[fIdx] = IntArray(fieldPosSum) { k -> allPos[pCursor + k].toInt() }
                    }
                    pCursor += fieldPosSum
                }
            }
        }

        // Offsets
        val docStartOffsets = arrayOfNulls<IntArray>(numFields)
        val docEndOffsets = arrayOfNulls<IntArray>(numFields)
        if (totalOffsets > 0) {
            val charsPerTerm = FloatArray(fieldNums.size) { Float.fromBits(vectorsStream.readInt()) }
            val allStartOffsets = readBlockPackedAll(vectorsStream, totalOffsets)
            val allLengths = readBlockPackedAll(vectorsStream, totalOffsets)
            var oCursor = 0
            var tIdx = 0
            for (i in 0 until totalFields) {
                val f = allFlags[i]
                val tc = numTermsAll[i]
                var fieldOffSum = 0
                for (j in 0 until tc) fieldOffSum += allFreqs[tIdx + j]
                tIdx += tc
                if ((f and Lucene90TermVectorsFormat.OFFSETS) != 0) {
                    if (i >= skip && i < skip + numFields) {
                        val fIdx = i - skip
                        val fStart = IntArray(fieldOffSum) { k -> allStartOffsets[oCursor + k].toInt() }
                        val fLen = IntArray(fieldOffSum) { k -> allLengths[oCursor + k].toInt() }
                        val fPos = docPositions[fIdx]
                        if (fPos != null) {
                            val cpt = charsPerTerm[fieldNumOffs[fIdx]]
                            for (k in fStart.indices) {
                                fStart[k] += f32(cpt * f32(fPos[k].toFloat())).toInt()
                            }
                        }
                        val pIdx = docPosIndex[fIdx]
                        val fPref = docPrefixLengths[fIdx]
                        val fSuff = docSuffixLengths[fIdx]
                        for (t in 0 until tc) {
                            val termLen = fPref[t] + fSuff[t]
                            val s = pIdx[t]
                            val e = pIdx[t + 1]
                            fLen[s] += termLen
                            for (k in (s + 1) until e) {
                                fStart[k] += fStart[k - 1]
                                fLen[k] += termLen
                            }
                        }
                        docStartOffsets[fIdx] = fStart
                        docEndOffsets[fIdx] = IntArray(fieldOffSum) { k -> fStart[k] + fLen[k] }
                    }
                    oCursor += fieldOffSum
                }
            }
        }

        // Delta-decode positions only after startOffsets have been adjusted using position deltas
        if (totalPositions > 0) {
            for (i in 0 until numFields) {
                val fPos = docPositions[i] ?: continue
                val pIdx = docPosIndex[i]
                for (t in 0 until (pIdx.size - 1)) {
                    for (k in (pIdx[t] + 1) until pIdx[t + 1]) {
                        fPos[k] += fPos[k - 1]
                    }
                }
            }
        }

        // Payload lengths
        val docPayloadIndex = arrayOfNulls<IntArray>(numFields)
        var payloadOff = 0
        var payloadLen = 0
        var totalPayloadLength = 0
        if (totalPayloads > 0) {
            val allPayloadLens = readBlockPackedAll(vectorsStream, totalPayloads)
            var payCursor = 0
            var tIdx = 0
            for (i in 0 until skip) {
                val f = allFlags[i]
                val tc = numTermsAll[i]
                if ((f and Lucene90TermVectorsFormat.PAYLOADS) != 0) {
                    for (j in 0 until tc) {
                        val freq = allFreqs[tIdx + j]
                        for (k in 0 until freq) payloadOff += allPayloadLens[payCursor++].toInt()
                    }
                }
                tIdx += tc
            }
            totalPayloadLength = payloadOff
            for (i in 0 until numFields) {
                val f = allFlags[skip + i]
                val tc = numTermsAll[skip + i]
                if ((f and Lucene90TermVectorsFormat.PAYLOADS) != 0) {
                    val totalFreq = docPosIndex[i][tc]
                    val pIndex = IntArray(totalFreq + 1)
                    var posIdx = 0
                    pIndex[0] = payloadLen
                    for (j in 0 until tc) {
                        val freq = allFreqs[tIdx + j]
                        for (k in 0 until freq) {
                            payloadLen += allPayloadLens[payCursor++].toInt()
                            pIndex[posIdx + 1] = payloadLen
                            posIdx++
                        }
                    }
                    docPayloadIndex[i] = pIndex
                }
                tIdx += tc
            }
            totalPayloadLength += payloadLen
            for (i in (skip + numFields) until totalFields) {
                val f = allFlags[i]
                val tc = numTermsAll[i]
                if ((f and Lucene90TermVectorsFormat.PAYLOADS) != 0) {
                    for (j in 0 until tc) {
                        val freq = allFreqs[tIdx + j]
                        for (k in 0 until freq) totalPayloadLength += allPayloadLens[payCursor++].toInt()
                    }
                }
                tIdx += tc
            }
        }

        // Decompress suffixes and payloads for this document
        val rawSlice = decompressSlice(
            originalLength = totalLen + totalPayloadLength,
            offset = docOff + payloadOff,
            length = docLen + payloadLen,
        )

        val result = ArrayList<FieldTermVector>(numFields)
        var suffixPos = 0
        for (i in 0 until numFields) {
            val fieldNum = fieldNums[fieldNumOffs[i]]
            val flags = allFlags[skip + i]
            val tc = numTermsAll[skip + i]
            val pref = docPrefixLengths[i]
            val suff = docSuffixLengths[i]
            val freqs = docTermFreqs[i]
            val pIdx = docPosIndex[i]
            val fPos = docPositions[i]
            val fStart = docStartOffsets[i]
            val fEnd = docEndOffsets[i]
            val payIdx = docPayloadIndex[i]

            val hasPos = (flags and Lucene90TermVectorsFormat.POSITIONS) != 0
            val hasOff = (flags and Lucene90TermVectorsFormat.OFFSETS) != 0
            val hasPay = (flags and Lucene90TermVectorsFormat.PAYLOADS) != 0

            val entries = ArrayList<TermVectorEntry>(tc)
            var prevTerm = ByteArray(0)
            for (t in 0 until tc) {
                val prefixLen = pref[t]
                val suffixLen = suff[t]
                val termBytes = ByteArray(prefixLen + suffixLen)
                if (prefixLen > 0) {
                    prevTerm.copyInto(termBytes, destinationOffset = 0, startIndex = 0, endIndex = prefixLen)
                }
                if (suffixLen > 0) {
                    rawSlice.copyInto(termBytes, destinationOffset = prefixLen, startIndex = suffixPos, endIndex = suffixPos + suffixLen)
                    suffixPos += suffixLen
                }
                prevTerm = termBytes

                val s = pIdx[t]
                val e = pIdx[t + 1]
                val freq = freqs[t]
                val posArr = if (hasPos && fPos != null) fPos.copyOfRange(s, e) else if (hasPos) IntArray(freq) else null
                val startArr = if (hasOff && fStart != null) fStart.copyOfRange(s, e) else if (hasOff) IntArray(freq) else null
                val endArr = if (hasOff && fEnd != null) fEnd.copyOfRange(s, e) else if (hasOff) IntArray(freq) else null
                val payList = if (hasPay && payIdx != null) {
                    List(freq) { k ->
                        val pStart = payIdx[s + k]
                        val pEnd = payIdx[s + k + 1]
                        if (pEnd > pStart) rawSlice.copyOfRange(docLen + pStart, docLen + pEnd) else null
                    }
                } else {
                    null
                }
                entries += TermVectorEntry(termBytes, freq, posArr, startArr, endArr, payList)
            }
            result += FieldTermVector(
                fieldNumber = fieldNum,
                terms = entries,
                hasPositions = hasPos,
                hasOffsets = hasOff,
                hasPayloads = hasPay,
            )
        }
        return result
    }

    /** Returns the term vector for [fieldName] in [doc], or `null` if absent. */
    public fun get(doc: Int, fieldName: String): FieldTermVector? {
        val fi = fieldInfos[fieldName] ?: return null
        return get(doc)?.firstOrNull { it.fieldNumber == fi.number }
    }

    override fun close() {
        vectorsStream.close()
    }

    private fun findChunk(doc: Int): Int {
        var lo = 0
        var hi = chunkDocsCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val first = chunkFirstDocs[mid]
            when {
                doc < first -> hi = mid - 1
                mid + 1 < chunkFirstDocs.size && doc >= chunkFirstDocs[mid + 1] -> lo = mid + 1
                else -> return mid
            }
        }
        throw CorruptIndexException("Document $doc not indexed in term vectors")
    }

    private fun decompressSlice(originalLength: Int, offset: Int, length: Int): ByteArray {
        if (length == 0) return ByteArray(0)
        return if (deflate) {
            val compressedLen = vectorsStream.readVInt()
            if (compressedLen == 0) {
                ByteArray(0)
            } else {
                val compressed = ByteArray(compressedLen).also { vectorsStream.readBytes(it, 0, compressedLen) }
                val all = Deflate.inflate(compressed)
                if (all.size != originalLength) {
                    throw CorruptIndexException("Term vector inflate size mismatch: ${all.size} != $originalLength")
                }
                all.copyOfRange(offset, offset + length)
            }
        } else {
            val dest = ByteArray(originalLength)
            LZ4.decompress(vectorsStream, originalLength, dest, 0)
            dest.copyOfRange(offset, offset + length)
        }
    }

    /** Lucene 9's length-prefixed `DirectWriter` slices, or Lucene 8's headerless `PackedInts` (most significant bit first). */
    private fun readPackedInts(input: DataInput, count: Int, bitsPerValue: Int): IntArray =
        if (lucene8) readPackedMsb(input, count, bitsPerValue) else readDirectPackedSlice(input, count, bitsPerValue)

    public companion object {
        private const val FLAGS_BITS = 4

        /**
         * A reader over Lucene 8.x term vectors (`Lucene50TermVectorsFormat`): [vectorsStream] is the `.tvd` file past
         * its header, read big-endian, and [chunkFirstDocs] / [chunkPointers] list every chunk's first document and
         * start pointer, ending with the document count and the end of the chunks.
         */
        public fun lucene8(
            vectorsStream: IndexInput,
            fieldInfos: FieldInfos,
            chunkFirstDocs: LongArray,
            chunkPointers: LongArray,
            maxDoc: Int,
            deflate: Boolean,
        ): TermVectorsReader = TermVectorsReader(vectorsStream, fieldInfos, chunkFirstDocs, chunkPointers, maxDoc, deflate, lucene8 = true)

        /** `PackedInts.bitsRequired(POSITIONS | OFFSETS | PAYLOADS)`. */
        private const val LUCENE8_FLAGS_BITS = 3

        /** Lucene's `PackedInts.bitsRequired`: at least one bit. */
        private fun packedBitsRequired(maxValue: Long): Int = maxOf(1, 64 - maxValue.countLeadingZeroBits())
    }
}

/**
 * Lucene 9.x/10.x compressed term vectors format (`.tvd` data, `.tvx` index, `.tvm` metadata),
 * byte-compatible with Apache Lucene's `Lucene90TermVectorsFormat` (`BEST_SPEED` LZ4) and
 * `Lucene90CompressingTermVectorsFormat` with `CompressionMode.HIGH_COMPRESSION` (`BEST_COMPRESSION`
 * DEFLATE).
 */
public object Lucene90TermVectorsFormat {
    /** File extension for compressed term vector data chunks. */
    public const val DATA_EXTENSION: String = "tvd"

    /** File extension for the monotonic chunk index. */
    public const val INDEX_EXTENSION: String = "tvx"

    /** File extension for chunk index metadata and summary counts. */
    public const val META_EXTENSION: String = "tvm"

    /** Codec identifier shared with Apache Lucene for `BEST_SPEED` (LZ4) term vectors. */
    public const val DATA_CODEC_FAST: String = "Lucene90TermVectorsData"

    /** Codec identifier for `BEST_COMPRESSION` (DEFLATE) term vectors. */
    public const val DATA_CODEC_HIGH: String = "Lucene90TermVectorsHighData"

    /** Mode selecting fast LZ4 chunk compression, matching Lucene's default `Lucene90TermVectorsFormat`. */
    public const val BEST_SPEED: String = "BEST_SPEED"

    /** Mode selecting smaller DEFLATE chunk compression (`CompressionMode.HIGH_COMPRESSION`). */
    public const val BEST_COMPRESSION: String = "BEST_COMPRESSION"

    /** Default compressed chunk byte threshold (4 KiB), matching `Lucene90TermVectorsFormat`. */
    public const val DEFAULT_CHUNK_SIZE: Int = 1 shl 12

    /** Default document limit per chunk (128), matching `Lucene90TermVectorsFormat`. */
    public const val DEFAULT_MAX_DOCS_PER_CHUNK: Int = 128

    internal const val INDEX_CODEC_NAME: String = "Lucene90TermVectorsIndex"
    internal const val VERSION_START: Int = 0
    internal const val VERSION_CURRENT: Int = VERSION_START
    internal const val META_VERSION_START: Int = 0
    internal const val PACKED_INTS_VERSION: Int = 2
    internal const val PACKED_BLOCK_SIZE: Int = 64
    internal const val BLOCK_SHIFT: Int = 10

    internal const val POSITIONS: Int = 0x01
    internal const val OFFSETS: Int = 0x02
    internal const val PAYLOADS: Int = 0x04
    private const val FLAGS_BITS = 4

    /**
     * Writes term vectors for every document in [documents] (one entry per doc `0 until segment.maxDoc`)
     * into `.tvm`, `.tvx`, and `.tvd`.
     */
    public fun write(
        dir: Directory,
        segment: SegmentInfo,
        documents: List<List<FieldTermVector>>,
        segmentSuffix: String = "",
        mode: String = BEST_SPEED,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
        maxDocsPerChunk: Int = DEFAULT_MAX_DOCS_PER_CHUNK,
        formatName: String? = null,
    ) {
        require(documents.size == segment.maxDoc) {
            "Expected ${segment.maxDoc} documents, got ${documents.size}"
        }
        val deflate = when (mode) {
            BEST_SPEED -> false
            BEST_COMPRESSION -> true
            else -> throw IllegalArgumentException("Unknown term vectors mode: $mode")
        }
        val dataCodec = formatName ?: if (deflate) DATA_CODEC_HIGH else DATA_CODEC_FAST

        val metaName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)
        val dataName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, DATA_EXTENSION)
        val indexName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, INDEX_EXTENSION)

        dir.createOutput(metaName).use { metaOut ->
            dir.createOutput(dataName).use { tvdOut ->
                CodecUtil.writeIndexHeader(metaOut, "${INDEX_CODEC_NAME}Meta", VERSION_CURRENT, segment.id, segmentSuffix)
                CodecUtil.writeIndexHeader(tvdOut, dataCodec, VERSION_CURRENT, segment.id, segmentSuffix)
                metaOut.writeVInt(PACKED_INTS_VERSION)
                metaOut.writeVInt(chunkSize)

                val chunkDocCounts = ArrayList<Int>()
                val chunkPointers = ArrayList<Long>()
                var numDirtyChunks = 0L
                var numDirtyDocs = 0L
                val pendingDocs = ArrayList<List<PreparedField>>()
                var chunkPayloadAndSuffixes = ByteArrayDataOutput()
                val lz4Table = LZ4.FastCompressionHashTable()

                fun flushChunk(force: Boolean) {
                    val chunkDocs = pendingDocs.size
                    if (force) {
                        numDirtyChunks++
                        numDirtyDocs += chunkDocs
                    }
                    val docBase = chunkDocCounts.sum()
                    chunkDocCounts += chunkDocs
                    chunkPointers += tvdOut.filePointer

                    tvdOut.writeVInt(docBase)
                    tvdOut.writeVInt((chunkDocs shl 1) or (if (force) 1 else 0))

                    var totalFields = 0
                    if (chunkDocs == 1) {
                        val n = pendingDocs[0].size
                        tvdOut.writeVInt(n)
                        totalFields = n
                    } else {
                        val bp = BlockPackedWriter(tvdOut, Lucene90TermVectorsFormat.PACKED_BLOCK_SIZE)
                        for (docFields in pendingDocs) {
                            bp.add(docFields.size.toLong())
                            totalFields += docFields.size
                        }
                        bp.finish()
                    }

                    if (totalFields > 0) {
                        val fieldNumSet = LinkedHashSet<Int>()
                        for (docFields in pendingDocs) {
                            for (pf in docFields) fieldNumSet.add(pf.fieldNumber)
                        }
                        val fieldNums = fieldNumSet.toIntArray().also { it.sort() }
                        val numDistinctFields = fieldNums.size
                        val bitsRequired = packedBitsRequired(fieldNums[numDistinctFields - 1].toLong())
                        val token = (minOf(numDistinctFields - 1, 0x07) shl 5) or bitsRequired
                        tvdOut.writeByte(token.toByte())
                        if (numDistinctFields - 1 >= 0x07) {
                            tvdOut.writeVInt(numDistinctFields - 1 - 0x07)
                        }
                        writePackedMsb(tvdOut, LongArray(numDistinctFields) { fieldNums[it].toLong() }, numDistinctFields, bitsRequired)

                        val fieldIndexMap = HashMap<Int, Int>(numDistinctFields * 2)
                        for (i in fieldNums.indices) fieldIndexMap[fieldNums[i]] = i

                        // Field number offsets
                        val bitsPerOff = DirectPacked.unsignedBitsRequired((numDistinctFields - 1).toLong())
                        val offsBuf = ByteArrayDataOutput()
                        val offsValues = LongArray(totalFields)
                        var fPos = 0
                        for (docFields in pendingDocs) {
                            for (pf in docFields) offsValues[fPos++] = fieldIndexMap.getValue(pf.fieldNumber).toLong()
                        }
                        DirectPacked.write(offsBuf, offsValues, bitsPerOff)
                        val offsBytes = offsBuf.toByteArray()
                        tvdOut.writeVLong(offsBytes.size.toLong())
                        tvdOut.writeBytes(offsBytes, 0, offsBytes.size)

                        // Flags (deduplicated per distinct field when constant across the chunk)
                        val distinctFlags = IntArray(numDistinctFields) { -1 }
                        var nonChangingFlags = true
                        outer@ for (docFields in pendingDocs) {
                            for (pf in docFields) {
                                val idx = fieldIndexMap.getValue(pf.fieldNumber)
                                if (distinctFlags[idx] == -1) {
                                    distinctFlags[idx] = pf.flags
                                } else if (distinctFlags[idx] != pf.flags) {
                                    nonChangingFlags = false
                                    break@outer
                                }
                            }
                        }
                        val flagsBuf = ByteArrayDataOutput()
                        if (nonChangingFlags) {
                            tvdOut.writeVInt(0)
                            DirectPacked.write(flagsBuf, LongArray(numDistinctFields) { distinctFlags[it].toLong() }, FLAGS_BITS)
                        } else {
                            tvdOut.writeVInt(1)
                            val allFlags = LongArray(totalFields)
                            var k = 0
                            for (docFields in pendingDocs) {
                                for (pf in docFields) allFlags[k++] = pf.flags.toLong()
                            }
                            DirectPacked.write(flagsBuf, allFlags, FLAGS_BITS)
                        }
                        val flagsBytes = flagsBuf.toByteArray()
                        tvdOut.writeVInt(flagsBytes.size)
                        tvdOut.writeBytes(flagsBytes, 0, flagsBytes.size)

                        // Number of terms per field instance
                        var maxNumTerms = 0
                        val numTermsVals = LongArray(totalFields)
                        var ntIdx = 0
                        for (docFields in pendingDocs) {
                            for (pf in docFields) {
                                val nt = pf.terms.size
                                numTermsVals[ntIdx++] = nt.toLong()
                                maxNumTerms = maxNumTerms or nt
                            }
                        }
                        val numTermsBits = DirectPacked.unsignedBitsRequired(maxNumTerms.toLong())
                        tvdOut.writeVInt(numTermsBits)
                        val numTermsBuf = ByteArrayDataOutput()
                        DirectPacked.write(numTermsBuf, numTermsVals, numTermsBits)
                        val numTermsBytes = numTermsBuf.toByteArray()
                        tvdOut.writeVInt(numTermsBytes.size)
                        tvdOut.writeBytes(numTermsBytes, 0, numTermsBytes.size)

                        // Prefix lengths
                        val bp = BlockPackedWriter(tvdOut, Lucene90TermVectorsFormat.PACKED_BLOCK_SIZE)
                        for (docFields in pendingDocs) {
                            for (pf in docFields) {
                                for (p in pf.prefixLengths) bp.add(p.toLong())
                            }
                        }
                        bp.finish()

                        // Suffix lengths
                        bp.reset(tvdOut)
                        for (docFields in pendingDocs) {
                            for (pf in docFields) {
                                for (s in pf.suffixLengths) bp.add(s.toLong())
                            }
                        }
                        bp.finish()

                        // Term freqs - 1
                        bp.reset(tvdOut)
                        for (docFields in pendingDocs) {
                            for (pf in docFields) {
                                for (t in pf.terms) bp.add((t.freq - 1).toLong())
                            }
                        }
                        bp.finish()

                        // Positions
                        var hasAnyPositions = false
                        for (docFields in pendingDocs) {
                            for (pf in docFields) {
                                if (pf.hasPositions) {
                                    hasAnyPositions = true
                                    break
                                }
                            }
                        }
                        if (hasAnyPositions) {
                            bp.reset(tvdOut)
                            for (docFields in pendingDocs) {
                                for (pf in docFields) {
                                    if (pf.hasPositions) {
                                        for (t in pf.terms) {
                                            val pos = t.positions!!
                                            var prev = 0
                                            for (p in pos) {
                                                bp.add((p - prev).toLong())
                                                prev = p
                                            }
                                        }
                                    }
                                }
                            }
                            bp.finish()
                        } else {
                            // Even when hasAnyPositions is false, Lucene calls flushPositions -> BlockPackedWriter.finish() if any?
                            // Wait: in Lucene flushPositions always creates a finish() call only if off > 0! With 0 items added, finish() writes 0 bytes.
                        }

                        // Offsets
                        var hasOffsets = false
                        val sumPos = LongArray(numDistinctFields)
                        val sumOffsets = LongArray(numDistinctFields)
                        for (docFields in pendingDocs) {
                            for (pf in docFields) {
                                if (pf.hasOffsets) {
                                    hasOffsets = true
                                    if (pf.hasPositions) {
                                        val idx = fieldIndexMap.getValue(pf.fieldNumber)
                                        for (t in pf.terms) {
                                            sumPos[idx] += t.positions!![t.freq - 1].toLong()
                                            sumOffsets[idx] += t.startOffsets!![t.freq - 1].toLong()
                                        }
                                    }
                                }
                            }
                        }
                        if (hasOffsets) {
                            val charsPerTerm = FloatArray(numDistinctFields) { i ->
                                if (sumPos[i] <= 0L || sumOffsets[i] <= 0L) 0f else f32(sumOffsets[i].toDouble() / sumPos[i])
                            }
                            for (cpt in charsPerTerm) tvdOut.writeInt(cpt.toRawBits())

                            bp.reset(tvdOut)
                            for (docFields in pendingDocs) {
                                for (pf in docFields) {
                                    if (pf.hasOffsets) {
                                        val cpt = charsPerTerm[fieldIndexMap.getValue(pf.fieldNumber)]
                                        for (t in pf.terms) {
                                            var prevPos = 0
                                            var prevOff = 0
                                            val starts = t.startOffsets!!
                                            val pos = t.positions
                                            for (j in 0 until t.freq) {
                                                val curPos = pos?.get(j) ?: 0
                                                val curStart = starts[j]
                                                val pred = f32(cpt * f32((curPos - prevPos).toFloat())).toInt()
                                                bp.add((curStart - prevOff - pred).toLong())
                                                prevPos = curPos
                                                prevOff = curStart
                                            }
                                        }
                                    }
                                }
                            }
                            bp.finish()

                            bp.reset(tvdOut)
                            for (docFields in pendingDocs) {
                                for (pf in docFields) {
                                    if (pf.hasOffsets) {
                                        for (t in pf.terms) {
                                            val starts = t.startOffsets!!
                                            val ends = t.endOffsets!!
                                            val termLen = t.term.size
                                            for (j in 0 until t.freq) {
                                                bp.add(((ends[j] - starts[j]) - termLen).toLong())
                                            }
                                        }
                                    }
                                }
                            }
                            bp.finish()
                        }

                        // Payload lengths
                        var hasAnyPayloads = false
                        for (docFields in pendingDocs) {
                            for (pf in docFields) {
                                if (pf.hasPayloads) {
                                    hasAnyPayloads = true
                                    break
                                }
                            }
                        }
                        if (hasAnyPayloads) {
                            bp.reset(tvdOut)
                            for (docFields in pendingDocs) {
                                for (pf in docFields) {
                                    if (pf.hasPayloads) {
                                        for (t in pf.terms) {
                                            val pays = t.payloads!!
                                            for (p in pays) bp.add((p?.size ?: 0).toLong())
                                        }
                                    }
                                }
                            }
                            bp.finish()
                        }

                        // Compressed term suffixes + payloads
                        val raw = chunkPayloadAndSuffixes.toByteArray()
                        if (deflate) {
                            if (raw.isEmpty()) {
                                tvdOut.writeVInt(0)
                            } else {
                                val compressed = Deflate.deflate(raw)
                                tvdOut.writeVInt(compressed.size)
                                tvdOut.writeBytes(compressed, 0, compressed.size)
                            }
                        } else {
                            LZ4.compressWithDictionary(raw, 0, 0, raw.size, tvdOut, lz4Table)
                        }
                    }

                    pendingDocs.clear()
                    chunkPayloadAndSuffixes = ByteArrayDataOutput()
                }

                for (doc in documents) {
                    val prepared = ArrayList<PreparedField>(doc.size)
                    val docPayloads = ByteArrayDataOutput()
                    for (field in doc) {
                        val terms = field.terms
                        val prefixes = IntArray(terms.size)
                        val suffixes = IntArray(terms.size)
                        var prevTerm = ByteArray(0)
                        for (i in terms.indices) {
                            val term = terms[i].term
                            val prefix = if (prevTerm.isEmpty()) 0 else bytesDifference(prevTerm, term)
                            val suffix = term.size - prefix
                            prefixes[i] = prefix
                            suffixes[i] = suffix
                            if (suffix > 0) {
                                chunkPayloadAndSuffixes.writeBytes(term, prefix, suffix)
                            }
                            prevTerm = term
                        }
                        if (field.hasPayloads) {
                            for (t in terms) {
                                val pays = t.payloads!!
                                for (p in pays) {
                                    if (p != null && p.isNotEmpty()) {
                                        docPayloads.writeBytes(p, 0, p.size)
                                    }
                                }
                            }
                        }
                        val flags = (if (field.hasPositions) POSITIONS else 0) or
                            (if (field.hasOffsets) OFFSETS else 0) or
                            (if (field.hasPayloads) PAYLOADS else 0)
                        prepared += PreparedField(field.fieldNumber, flags, terms, prefixes, suffixes, field.hasPositions, field.hasOffsets, field.hasPayloads)
                    }
                    val payBytes = docPayloads.toByteArray()
                    if (payBytes.isNotEmpty()) {
                        chunkPayloadAndSuffixes.writeBytes(payBytes, 0, payBytes.size)
                    }
                    pendingDocs += prepared
                    if (chunkPayloadAndSuffixes.size >= chunkSize || pendingDocs.size >= maxDocsPerChunk) {
                        flushChunk(force = false)
                    }
                }
                if (pendingDocs.isNotEmpty()) {
                    flushChunk(force = true)
                }

                // Write monotonic chunk index (.tvx) and metadata (.tvm)
                val maxPointer = tvdOut.filePointer
                dir.createOutput(indexName).use { tvxOut ->
                    CodecUtil.writeIndexHeader(tvxOut, "${INDEX_CODEC_NAME}Idx", VERSION_CURRENT, segment.id, segmentSuffix)
                    val totalChunks = chunkDocCounts.size
                    metaOut.writeInt(segment.maxDoc)
                    metaOut.writeInt(BLOCK_SHIFT)
                    metaOut.writeInt(totalChunks + 1)
                    metaOut.writeLong(tvxOut.filePointer)
                    val docs = LongArray(totalChunks + 1)
                    for (i in 0 until totalChunks) docs[i + 1] = docs[i] + chunkDocCounts[i]
                    DirectMonotonic.write(metaOut, tvxOut, docs, BLOCK_SHIFT)
                    metaOut.writeLong(tvxOut.filePointer)
                    val pointers = LongArray(totalChunks + 1) { if (it < totalChunks) chunkPointers[it] else maxPointer }
                    DirectMonotonic.write(metaOut, tvxOut, pointers, BLOCK_SHIFT)
                    metaOut.writeLong(tvxOut.filePointer)
                    metaOut.writeLong(maxPointer)
                    CodecUtil.writeFooter(tvxOut)
                }

                metaOut.writeVLong(chunkDocCounts.size.toLong())
                metaOut.writeVLong(numDirtyChunks)
                metaOut.writeVLong(numDirtyDocs)
                CodecUtil.writeFooter(metaOut)
                CodecUtil.writeFooter(tvdOut)
            }
        }
    }

    /**
     * Opens compressed term vectors for [segment], validates metadata, index, and data headers/footers,
     * and returns a [TermVectorsReader].
     *
     * When [mode] and [formatName] are both `null`, the reader detects `BEST_SPEED` vs
     * `BEST_COMPRESSION` from the `.tvd` codec header name ([DATA_CODEC_FAST] vs [DATA_CODEC_HIGH]).
     */
    public fun open(
        dir: Directory,
        segment: SegmentInfo,
        fieldInfos: FieldInfos,
        segmentSuffix: String = "",
        mode: String? = null,
        formatName: String? = null,
    ): TermVectorsReader {
        val dataName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, DATA_EXTENSION)
        val metaName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)
        val indexName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, INDEX_EXTENSION)

        val tvdIn = dir.openInput(dataName)
        try {
            val magic = tvdIn.readBEInt()
            if (magic != CodecUtil.CODEC_MAGIC) {
                throw CorruptIndexException("codec header mismatch in $dataName: $magic")
            }
            val actualCodec = tvdIn.readString()
            val deflate = resolveCompression(actualCodec, mode, formatName)
            val version = tvdIn.readBEInt()
            if (version < VERSION_START) {
                throw IndexFormatTooOldException("Format version $version of $actualCodec is older than $VERSION_START")
            }
            if (version > VERSION_CURRENT) {
                throw IndexFormatTooNewException("Format version $version of $actualCodec is newer than $VERSION_CURRENT")
            }
            CodecUtil.checkIndexHeaderId(tvdIn, segment.id)
            CodecUtil.checkIndexHeaderSuffix(tvdIn, segmentSuffix)
            CodecUtil.retrieveChecksum(tvdIn)

            dir.openChecksumInput(metaName).use { metaIn ->
                CodecUtil.checkIndexHeader(metaIn, "${INDEX_CODEC_NAME}Meta", META_VERSION_START, version, segment.id, segmentSuffix)
                val packedIntsVer = metaIn.readVInt()
                if (packedIntsVer != PACKED_INTS_VERSION) {
                    throw CorruptIndexException("Unsupported PackedInts version in term vectors: $packedIntsVer")
                }
                metaIn.readVInt() // chunkSize
                val maxDoc = metaIn.readInt()
                val blockShift = metaIn.readInt()
                val numChunkEntries = metaIn.readInt()
                val docsStart = metaIn.readLong()
                val docsMeta = DirectMonotonic.readMeta(metaIn, numChunkEntries.toLong(), blockShift)
                val pointersStart = metaIn.readLong()
                val pointersMeta = DirectMonotonic.readMeta(metaIn, numChunkEntries.toLong(), blockShift)
                metaIn.readLong() // end of pointers sequence
                val maxPointer = metaIn.readLong()
                val numChunks = metaIn.readVLong()
                val numDirtyChunks = metaIn.readVLong()
                val numDirtyDocs = metaIn.readVLong()
                if (numChunks < numDirtyChunks || (numDirtyChunks == 0L) != (numDirtyDocs == 0L) || numDirtyDocs < numDirtyChunks) {
                    throw CorruptIndexException("Corrupt term vector chunk counts: chunks=$numChunks dirty=$numDirtyChunks dirtyDocs=$numDirtyDocs")
                }
                CodecUtil.checkFooter(metaIn)
                if (maxDoc != segment.maxDoc) {
                    throw CorruptIndexException("Term vectors index covers $maxDoc docs, segment has ${segment.maxDoc}")
                }

                val tvxIn = dir.openInput(indexName)
                val chunkFirstDocs: LongArray
                val chunkPointers: LongArray
                try {
                    CodecUtil.checkIndexHeader(tvxIn, "${INDEX_CODEC_NAME}Idx", VERSION_START, VERSION_CURRENT, segment.id, segmentSuffix)
                    CodecUtil.retrieveChecksum(tvxIn)
                    chunkFirstDocs = LongArray(numChunkEntries) { DirectMonotonic.get(docsMeta, tvxIn, docsStart, it.toLong()) }
                    chunkPointers = LongArray(numChunkEntries) { DirectMonotonic.get(pointersMeta, tvxIn, pointersStart, it.toLong()) }
                } finally {
                    tvxIn.close()
                }
                if (chunkPointers[numChunkEntries - 1] != maxPointer) {
                    throw CorruptIndexException("Term vectors index does not end at maxPointer")
                }
                return TermVectorsReader(tvdIn, fieldInfos, chunkFirstDocs, chunkPointers, maxDoc, deflate)
            }
        } catch (t: Throwable) {
            tvdIn.close()
            throw t
        }
    }

    private fun resolveCompression(actualCodec: String, mode: String?, formatName: String?): Boolean {
        if (formatName != null && actualCodec != formatName) {
            throw CorruptIndexException("codec mismatch: actual=$actualCodec vs expected=$formatName")
        }
        return when (mode) {
            null -> when (actualCodec) {
                DATA_CODEC_FAST -> false
                DATA_CODEC_HIGH -> true
                else -> if (formatName != null) false else throw CorruptIndexException("Unknown term vectors codec: $actualCodec")
            }
            BEST_SPEED -> {
                if (formatName == null && actualCodec != DATA_CODEC_FAST) {
                    throw CorruptIndexException("Expected codec $DATA_CODEC_FAST for BEST_SPEED, got $actualCodec")
                }
                false
            }
            BEST_COMPRESSION -> {
                if (formatName == null && actualCodec != DATA_CODEC_HIGH) {
                    throw CorruptIndexException("Expected codec $DATA_CODEC_HIGH for BEST_COMPRESSION, got $actualCodec")
                }
                true
            }
            else -> throw IllegalArgumentException("Unknown term vectors mode: $mode")
        }
    }

    private class PreparedField(
        val fieldNumber: Int,
        val flags: Int,
        val terms: List<TermVectorEntry>,
        val prefixLengths: IntArray,
        val suffixLengths: IntArray,
        val hasPositions: Boolean,
        val hasOffsets: Boolean,
        val hasPayloads: Boolean,
    )
}

private fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
    val minLen = minOf(a.size, b.size)
    for (i in 0 until minLen) {
        val cmp = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
        if (cmp != 0) return cmp
    }
    return a.size.compareTo(b.size)
}

private fun bytesDifference(a: ByteArray, b: ByteArray): Int {
    val len = minOf(a.size, b.size)
    for (i in 0 until len) {
        if (a[i] != b[i]) return i
    }
    return len
}

private fun packedBitsRequired(v: Long): Int =
    maxOf(1, 64 - v.countLeadingZeroBits())

private fun readDirectPackedSlice(input: DataInput, count: Int, bitsPerValue: Int): IntArray {
    val len = input.readVInt()
    val bytes = ByteArray(len)
    if (len > 0) input.readBytes(bytes, 0, len)
    val out = IntArray(count)
    val mask = if (bitsPerValue >= 32) -1L else (1L shl bitsPerValue) - 1L
    for (i in 0 until count) {
        val bit = i.toLong() * bitsPerValue
        val byteIndex = (bit ushr 3).toInt()
        val shift = (bit and 7L).toInt()
        val byteCount = minOf((shift + bitsPerValue + 7) ushr 3, bytes.size - byteIndex)
        var raw = 0L
        for (k in 0 until byteCount) {
            raw = raw or ((bytes[byteIndex + k].toLong() and 0xFFL) shl (8 * k))
        }
        out[i] = ((raw ushr shift) and mask).toInt()
    }
    return out
}

/** Writes [count] MSB-first packed values at [bitsPerValue] bits per value matching `PackedInts.Format.PACKED`. */
private fun writePackedMsb(out: DataOutput, values: LongArray, count: Int, bitsPerValue: Int) {
    if (count == 0) return
    val byteCount = ((count.toLong() * bitsPerValue + 7L) ushr 3).toInt()
    val blocks = ByteArray(byteCount)
    var outIdx = 0
    var curByte = 0
    var bitsLeft = 8
    for (i in 0 until count) {
        val v = values[i]
        if (bitsPerValue < bitsLeft) {
            curByte = curByte or (v shl (bitsLeft - bitsPerValue)).toInt()
            bitsLeft -= bitsPerValue
        } else {
            var bits = bitsPerValue - bitsLeft
            blocks[outIdx++] = (curByte or (v ushr bits).toInt()).toByte()
            while (bits >= 8) {
                bits -= 8
                blocks[outIdx++] = (v ushr bits).toByte()
            }
            bitsLeft = 8 - bits
            val lowMask = if (bits == 0) 0L else (1L shl bits) - 1L
            curByte = ((v and lowMask) shl bitsLeft).toInt()
        }
    }
    if (outIdx < byteCount) {
        blocks[outIdx] = curByte.toByte()
    }
    out.writeBytes(blocks, 0, byteCount)
}

/** Reads [count] MSB-first packed values at [bitsPerValue] bits per value into an [IntArray]. */
private fun readPackedMsb(input: DataInput, count: Int, bitsPerValue: Int): IntArray {
    val byteCount = ((count.toLong() * bitsPerValue + 7L) ushr 3).toInt()
    val blocks = ByteArray(byteCount)
    if (byteCount > 0) input.readBytes(blocks, 0, byteCount)
    val result = IntArray(count)
    val mask = if (bitsPerValue >= 32) -1L else (1L shl bitsPerValue) - 1L
    var blockIdx = 0
    var nextVal = 0L
    var bitsLeft = bitsPerValue
    var outIdx = 0
    while (outIdx < count && blockIdx < byteCount) {
        val b = blocks[blockIdx++].toLong() and 0xFFL
        if (bitsLeft > 8) {
            bitsLeft -= 8
            nextVal = nextVal or (b shl bitsLeft)
        } else {
            var bits = 8 - bitsLeft
            result[outIdx++] = (nextVal or (b ushr bits)).toInt()
            while (outIdx < count && bits >= bitsPerValue) {
                bits -= bitsPerValue
                result[outIdx++] = ((b ushr bits) and mask).toInt()
            }
            bitsLeft = bitsPerValue - bits
            val remMask = if (bits == 0) 0L else (1L shl bits) - 1L
            nextVal = (b and remMask) shl bitsLeft
        }
    }
    return result
}

private fun readPackedMsbLongs(input: DataInput, count: Int, bitsPerValue: Int): LongArray {
    val byteCount = ((count.toLong() * bitsPerValue + 7L) ushr 3).toInt()
    val blocks = ByteArray(byteCount)
    if (byteCount > 0) input.readBytes(blocks, 0, byteCount)
    val result = LongArray(count)
    val mask = if (bitsPerValue == 64) -1L else (1L shl bitsPerValue) - 1L
    var blockIdx = 0
    var nextVal = 0L
    var bitsLeft = bitsPerValue
    var outIdx = 0
    while (outIdx < count && blockIdx < byteCount) {
        val b = blocks[blockIdx++].toLong() and 0xFFL
        if (bitsLeft > 8) {
            bitsLeft -= 8
            nextVal = nextVal or (b shl bitsLeft)
        } else {
            var bits = 8 - bitsLeft
            result[outIdx++] = nextVal or (b ushr bits)
            while (outIdx < count && bits >= bitsPerValue) {
                bits -= bitsPerValue
                result[outIdx++] = (b ushr bits) and mask
            }
            bitsLeft = bitsPerValue - bits
            val remMask = if (bits == 0) 0L else (1L shl bits) - 1L
            nextVal = (b and remMask) shl bitsLeft
        }
    }
    return result
}

private fun readBlockPackedAll(input: DataInput, valueCount: Int): LongArray {
    val result = LongArray(valueCount)
    var ord = 0
    while (ord < valueCount) {
        val blockCount = minOf(Lucene90TermVectorsFormat.PACKED_BLOCK_SIZE, valueCount - ord)
        val token = input.readByte().toInt() and 0xFF
        val minEquals0 = (token and 1) != 0
        val bitsPerValue = token ushr 1
        if (bitsPerValue > 64) {
            throw CorruptIndexException("Corrupt BlockPacked token: bitsPerValue=$bitsPerValue")
        }
        val minValue = if (minEquals0) 0L else zigZagDecode64(1L + readBlockVLong(input))
        if (bitsPerValue == 0) {
            for (i in 0 until blockCount) result[ord + i] = minValue
        } else {
            val block = readPackedMsbLongs(input, blockCount, bitsPerValue)
            for (i in 0 until blockCount) result[ord + i] = block[i] + minValue
        }
        ord += blockCount
    }
    return result
}

private fun readBlockVLong(input: DataInput): Long {
    var l = 0L
    var shift = 0
    while (shift < 56) {
        val b = input.readByte()
        l = l or ((b.toLong() and 0x7FL) shl shift)
        if (b >= 0) return l
        shift += 7
    }
    return l or ((input.readByte().toLong() and 0xFFL) shl 56)
}

private fun zigZagDecode64(l: Long): Long = (l ushr 1) xor -(l and 1L)
