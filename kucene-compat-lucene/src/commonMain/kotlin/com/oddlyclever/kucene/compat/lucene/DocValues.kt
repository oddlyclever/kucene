package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipper
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput

/**
 * One field's doc values, in the logical form Lucene's indexing API takes: for each document that has
 * the field (in [docs], strictly increasing), its value or values. The format derives ordinals and term
 * dictionaries itself, so sorted values are given as bytes.
 */
public sealed class DocValuesField {
    /** The documents that have a value, strictly increasing. */
    public abstract val docs: IntArray

    /**
     * The field's skip index as read from a Lucene segment (`.dvs`), or `null` when the field has none; open a
     * cursor over it with [SkipIndex.newSkipper].
     */
    public var skipIndex: SkipIndex? = null
        internal set

    /** The doc-values type this field is stored as. */
    public abstract val type: DocValuesType

    /** One `long` per document (`NumericDocValuesField`). */
    public class Numeric(override val docs: IntArray, public val values: LongArray) : DocValuesField() {
        override val type: DocValuesType get() = DocValuesType.Numeric

        init {
            require(docs.size == values.size) { "one value per doc" }
        }
    }

    /** One byte string per document (`BinaryDocValuesField`). */
    public class Binary(override val docs: IntArray, public val values: List<ByteArray>) : DocValuesField() {
        override val type: DocValuesType get() = DocValuesType.Binary

        init {
            require(docs.size == values.size) { "one value per doc" }
        }
    }

    /** One byte string per document, stored as ordinals into a sorted dictionary (`SortedDocValuesField`). */
    public class Sorted(override val docs: IntArray, public val values: List<ByteArray>) : DocValuesField() {
        override val type: DocValuesType get() = DocValuesType.Sorted

        init {
            require(docs.size == values.size) { "one value per doc" }
        }
    }

    /**
     * A set of byte strings per document (`SortedSetDocValuesField`). Each document's values are kept
     * sorted (unsigned byte order) and without duplicates, as Lucene stores them.
     */
    public class SortedSet(override val docs: IntArray, values: List<List<ByteArray>>) : DocValuesField() {
        override val type: DocValuesType get() = DocValuesType.SortedSet

        /** Each document's distinct values, in unsigned byte order. */
        public val values: List<List<ByteArray>> = values.map { v -> distinctSorted(v) }

        init {
            require(docs.size == values.size) { "one value list per doc" }
            require(values.all { it.isNotEmpty() }) { "a listed doc needs at least one value" }
        }
    }

    /** Several `long`s per document, kept sorted (`SortedNumericDocValuesField`). */
    public class SortedNumeric(override val docs: IntArray, values: List<LongArray>) : DocValuesField() {
        override val type: DocValuesType get() = DocValuesType.SortedNumeric

        /** Each document's values, ascending (duplicates kept). */
        public val values: List<LongArray> = values.map { it.sortedArray() }

        init {
            require(docs.size == values.size) { "one value list per doc" }
            require(values.all { it.isNotEmpty() }) { "a listed doc needs at least one value" }
        }
    }

    internal companion object {
        fun distinctSorted(values: List<ByteArray>): List<ByteArray> {
            val sorted = values.sortedWith { a, b -> TrieWriter.compareUnsigned(a, b) }
            val out = ArrayList<ByteArray>(sorted.size)
            for (v in sorted) if (out.isEmpty() || !out.last().contentEquals(v)) out += v
            return out
        }
    }
}

/**
 * Lucene 9/10 doc values (`.dvm`/`.dvd`, plus `.dvs` skip index and `.dvp` doc sets from version 3),
 * byte-compatible with Lucene's `Lucene90DocValuesFormat` as Lucene 10.6 writes it, and reading every
 * earlier version of the format.
 *
 * Numbers are stored with the smallest of: a constant, a table of up to 256 distinct values, a common
 * divisor and offset, or blocks of 16384 values each with its own width, whichever Lucene's heuristics
 * pick. Sorted values become ordinals plus an LZ4-compressed, prefix-coded term dictionary. Fields whose
 * [FieldInfo.docValuesSkipIndex] is set get Lucene 10's multi-level min/max skip index.
 */
public object Lucene90DocValuesFormat {
    /** The name Lucene registers the format under, recorded in `PerFieldDocValuesFormat.format`. */
    public const val NAME: String = "Lucene90"

    /** The segment suffix of the first per-field instance of this format. */
    public const val SUFFIX: String = "${NAME}_0"

    internal const val DATA_CODEC = "Lucene90DocValuesData"
    internal const val DATA_EXTENSION = "dvd"
    internal const val META_CODEC = "Lucene90DocValuesMetadata"
    internal const val META_EXTENSION = "dvm"
    internal const val SKIP_INDEX_CODEC = "Lucene90DocValuesSkipIndex"
    internal const val SKIP_INDEX_EXTENSION = "dvs"
    internal const val DISI_CODEC = "Lucene90DocValuesDISI"
    internal const val DISI_EXTENSION = "dvp"

    internal const val VERSION_START = 0
    internal const val VERSION_SKIPPER_SEPARATE_FILE = 1
    internal const val VERSION_SKIPPER_MAX_VALUE_COUNT = 2
    internal const val VERSION_DISI_SEPARATE_FILE = 3
    internal const val VERSION_CURRENT = VERSION_DISI_SEPARATE_FILE

    private const val NUMERIC: Byte = 0
    private const val BINARY: Byte = 1
    private const val SORTED: Byte = 2
    private const val SORTED_SET: Byte = 3
    private const val SORTED_NUMERIC: Byte = 4

    private const val DIRECT_MONOTONIC_BLOCK_SHIFT = 16
    private const val NUMERIC_BLOCK_SHIFT = 14
    private const val NUMERIC_BLOCK_SIZE = 1 shl NUMERIC_BLOCK_SHIFT
    private const val TERMS_DICT_BLOCK_LZ4_SHIFT = 6
    private const val TERMS_DICT_BLOCK_LZ4_MASK = (1 shl TERMS_DICT_BLOCK_LZ4_SHIFT) - 1
    private const val TERMS_DICT_REVERSE_INDEX_SHIFT = 10
    private const val TERMS_DICT_REVERSE_INDEX_MASK = (1 shl TERMS_DICT_REVERSE_INDEX_SHIFT) - 1
    private const val SKIP_INDEX_LEVEL_SHIFT = 3
    private const val SKIP_INDEX_MAX_LEVEL = 4

    /** Lucene's default number of documents per skip-index interval. */
    public const val DEFAULT_SKIP_INDEX_INTERVAL_SIZE: Int = 4096

    // ------------------------------------------------------------------------------------------ write

    /**
     * Writes [fields] (each with its field info, in the order to write them) for [segment] under
     * [segmentSuffix], producing the bytes Lucene 10.6's flush writes.
     *
     * @throws IllegalArgumentException if a field's docs are not strictly increasing within the segment,
     * or a field's type does not match its info's [FieldInfo.docValuesType].
     */
    public fun write(
        dir: Directory,
        segment: SegmentInfo,
        fields: List<Pair<FieldInfo, DocValuesField>>,
        segmentSuffix: String = SUFFIX,
        skipIndexIntervalSize: Int = DEFAULT_SKIP_INDEX_INTERVAL_SIZE,
    ) {
        require(skipIndexIntervalSize > 1) { "skipIndexIntervalSize must be > 1, got [$skipIndexIntervalSize]" }
        fun name(ext: String) = IndexFileNames.segmentFileName(segment.name, segmentSuffix, ext)
        dir.createOutput(name(DATA_EXTENSION)).use { data ->
            dir.createOutput(name(META_EXTENSION)).use { meta ->
                dir.createOutput(name(SKIP_INDEX_EXTENSION)).use { skip ->
                    dir.createOutput(name(DISI_EXTENSION)).use { disi ->
                        CodecUtil.writeIndexHeader(data, DATA_CODEC, VERSION_CURRENT, segment.id, segmentSuffix)
                        CodecUtil.writeIndexHeader(meta, META_CODEC, VERSION_CURRENT, segment.id, segmentSuffix)
                        CodecUtil.writeIndexHeader(skip, SKIP_INDEX_CODEC, VERSION_CURRENT, segment.id, segmentSuffix)
                        CodecUtil.writeIndexHeader(disi, DISI_CODEC, VERSION_CURRENT, segment.id, segmentSuffix)
                        val w = Writer(data, meta, skip, disi, segment.maxDoc, skipIndexIntervalSize)
                        for ((info, field) in fields) {
                            require(info.docValuesType == field.type) { "field ${info.name} is ${info.docValuesType}, values are ${field.type}" }
                            for (i in 1 until field.docs.size) require(field.docs[i] > field.docs[i - 1]) { "docs of ${info.name} must be strictly increasing" }
                            require(field.docs.all { it in 0 until segment.maxDoc }) { "docs of ${info.name} fall outside the segment" }
                            w.addField(info, field)
                        }
                        meta.writeInt(-1)
                        CodecUtil.writeFooter(meta)
                        CodecUtil.writeFooter(data)
                        CodecUtil.writeFooter(skip)
                        CodecUtil.writeFooter(disi)
                    }
                }
            }
        }
    }

    private class Writer(
        val data: IndexOutput,
        val meta: IndexOutput,
        val skip: IndexOutput,
        val disi: IndexOutput,
        val maxDoc: Int,
        val skipIndexIntervalSize: Int,
    ) {
        fun addField(info: FieldInfo, field: DocValuesField) {
            val skipIndex = info.docValuesSkipIndex != DocValuesSkipIndexType.None
            skipDocs = field.docs
            meta.writeInt(info.number)
            when (field) {
                is DocValuesField.Numeric -> {
                    meta.writeByte(NUMERIC)
                    val perDoc = field.values.map { longArrayOf(it) }
                    if (skipIndex) writeSkipIndex(perDoc)
                    writeValues(field.docs, perDoc, ords = false)
                }
                is DocValuesField.Binary -> {
                    meta.writeByte(BINARY)
                    writeBinary(field)
                }
                is DocValuesField.Sorted -> {
                    meta.writeByte(SORTED)
                    val terms = DocValuesField.distinctSorted(field.values)
                    val ords = field.values.map { longArrayOf(ordOf(terms, it).toLong()) }
                    addSorted(field.docs, ords, terms, skipIndex, typeByte = false)
                }
                is DocValuesField.SortedSet -> {
                    meta.writeByte(SORTED_SET)
                    val terms = DocValuesField.distinctSorted(field.values.flatten())
                    val ords = field.values.map { vs -> LongArray(vs.size) { ordOf(terms, vs[it]).toLong() } }
                    if (ords.all { it.size == 1 }) {
                        addSorted(field.docs, ords, terms, skipIndex, typeByte = true)
                    } else {
                        if (skipIndex) writeSkipIndex(ords)
                        meta.writeByte(1)
                        addSortedNumeric(field.docs, ords, ords = true)
                        addTermsDict(terms)
                    }
                }
                is DocValuesField.SortedNumeric -> {
                    meta.writeByte(SORTED_NUMERIC)
                    if (skipIndex) writeSkipIndex(field.values)
                    addSortedNumeric(field.docs, field.values, ords = false)
                }
            }
        }

        private fun ordOf(terms: List<ByteArray>, term: ByteArray): Int {
            var lo = 0
            var hi = terms.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val c = TrieWriter.compareUnsigned(terms[mid], term)
                when {
                    c < 0 -> lo = mid + 1
                    c > 0 -> hi = mid - 1
                    else -> return mid
                }
            }
            error("term not in dictionary")
        }

        private fun addSorted(docs: IntArray, ords: List<LongArray>, terms: List<ByteArray>, skipIndex: Boolean, typeByte: Boolean) {
            if (skipIndex) writeSkipIndex(ords)
            if (typeByte) meta.writeByte(0)
            writeValues(docs, ords, ords = true)
            addTermsDict(terms)
        }

        private fun addSortedNumeric(docs: IntArray, perDoc: List<LongArray>, ords: Boolean) {
            val (numDocsWithField, numValues) = writeValues(docs, perDoc, ords)
            meta.writeInt(numDocsWithField)
            if (numValues > numDocsWithField) {
                val start = data.filePointer
                meta.writeLong(start)
                meta.writeVInt(DIRECT_MONOTONIC_BLOCK_SHIFT)
                val addresses = LongArray(numDocsWithField + 1)
                for (i in perDoc.indices) addresses[i + 1] = addresses[i] + perDoc[i].size
                DirectMonotonic.write(meta, data, addresses, DIRECT_MONOTONIC_BLOCK_SHIFT)
                meta.writeLong(data.filePointer - start)
            }
        }

        private fun writeDocsWithField(docs: IntArray) {
            when (docs.size) {
                0 -> writeDenseMarker(-2)
                maxDoc -> writeDenseMarker(-1)
                else -> {
                    val offset = disi.filePointer
                    meta.writeLong(offset)
                    val jumps = IndexedDisi.write(docs, disi)
                    meta.writeLong(disi.filePointer - offset)
                    meta.writeShort(jumps)
                    meta.writeByte(IndexedDisi.DEFAULT_DENSE_RANK_POWER)
                }
            }
        }

        private fun writeDenseMarker(offset: Long) {
            meta.writeLong(offset)
            meta.writeLong(0L)
            meta.writeShort((-1).toShort())
            meta.writeByte((-1).toByte())
        }

        private class MinMax {
            var min = Long.MAX_VALUE
            var max = Long.MIN_VALUE
            var numValues = 0L
            var spaceInBits = 0L

            fun reset() {
                min = Long.MAX_VALUE
                max = Long.MIN_VALUE
                numValues = 0
            }

            fun update(v: Long) {
                min = minOf(min, v)
                max = maxOf(max, v)
                numValues++
            }

            fun update(other: MinMax) {
                min = minOf(min, other.min)
                max = maxOf(max, other.max)
                numValues += other.numValues
            }

            fun finish() {
                if (max > min) spaceInBits += DirectPacked.unsignedBitsRequired(max - min) * numValues
            }

            fun nextBlock() {
                finish()
                reset()
            }
        }

        /** Lucene's `writeValues`: returns the number of docs with a value and the number of values. */
        private fun writeValues(docs: IntArray, perDoc: List<LongArray>, ords: Boolean): Pair<Int, Long> {
            val firstValue = if (perDoc.isEmpty()) 0L else perDoc[0][0]
            val minMax = MinMax()
            val blockMinMax = MinMax()
            var gcd = 0L
            var unique: HashSet<Long>? = if (ords) null else HashSet()
            for (vs in perDoc) {
                for (v in vs) {
                    if (gcd != 1L) {
                        gcd = if (v < Long.MIN_VALUE / 2 || v > Long.MAX_VALUE / 2) 1L else gcd(gcd, v - firstValue)
                    }
                    blockMinMax.update(v)
                    if (blockMinMax.numValues == NUMERIC_BLOCK_SIZE.toLong()) {
                        minMax.update(blockMinMax)
                        blockMinMax.nextBlock()
                    }
                    val u = unique
                    if (u != null && u.add(v) && u.size > 256) unique = null
                }
            }
            minMax.update(blockMinMax)
            minMax.finish()
            blockMinMax.finish()
            val numValues = minMax.numValues
            var min = minMax.min
            val max = minMax.max
            writeDocsWithField(docs)
            meta.writeLong(numValues)
            val numBitsPerValue: Int
            var doBlocks = false
            var encode: Map<Long, Int>? = null
            if (min >= max) {
                numBitsPerValue = 0
                meta.writeInt(-1)
            } else {
                val u = unique
                if (u != null && u.size > 1 && DirectPacked.unsignedBitsRequired((u.size - 1).toLong()) < DirectPacked.unsignedBitsRequired((max - min) / gcd)) {
                    numBitsPerValue = DirectPacked.unsignedBitsRequired((u.size - 1).toLong())
                    val sorted = u.toLongArray().sortedArray()
                    meta.writeInt(sorted.size)
                    for (v in sorted) meta.writeLong(v)
                    encode = sorted.withIndex().associate { (i, v) -> v to i }
                    min = 0
                    gcd = 1
                } else {
                    doBlocks = minMax.spaceInBits > 0 && blockMinMax.spaceInBits.toDouble() / minMax.spaceInBits <= 0.9
                    if (doBlocks) {
                        numBitsPerValue = 0xFF
                        meta.writeInt(-2 - NUMERIC_BLOCK_SHIFT)
                    } else {
                        numBitsPerValue = DirectPacked.unsignedBitsRequired((max - min) / gcd)
                        if (gcd == 1L && min > 0 && DirectPacked.unsignedBitsRequired(max) == DirectPacked.unsignedBitsRequired(max - min)) min = 0
                        meta.writeInt(-1)
                    }
                }
            }
            meta.writeByte(numBitsPerValue.toByte())
            meta.writeLong(min)
            meta.writeLong(gcd)
            val startOffset = data.filePointer
            meta.writeLong(startOffset)
            var jumpTableOffset = -1L
            if (doBlocks) {
                jumpTableOffset = writeValuesMultipleBlocks(perDoc, gcd)
            } else if (numBitsPerValue != 0) {
                val packed = LongArray(numValues.toInt())
                var i = 0
                for (vs in perDoc) for (v in vs) packed[i++] = if (encode == null) (v - min) / gcd else encode.getValue(v).toLong()
                DirectPacked.write(data, packed, numBitsPerValue)
            }
            meta.writeLong(data.filePointer - startOffset)
            meta.writeLong(jumpTableOffset)
            return docs.size to numValues
        }

        private fun writeValuesMultipleBlocks(perDoc: List<LongArray>, gcd: Long): Long {
            val offsets = ArrayList<Long>()
            val buffer = LongArray(NUMERIC_BLOCK_SIZE)
            var upTo = 0
            for (vs in perDoc) for (v in vs) {
                buffer[upTo++] = v
                if (upTo == NUMERIC_BLOCK_SIZE) {
                    offsets += data.filePointer
                    writeBlock(buffer, NUMERIC_BLOCK_SIZE, gcd)
                    upTo = 0
                }
            }
            if (upTo > 0) {
                offsets += data.filePointer
                writeBlock(buffer, upTo, gcd)
            }
            val origo = data.filePointer
            for (o in offsets) data.writeLong(o)
            data.writeLong(origo)
            return origo
        }

        private fun writeBlock(values: LongArray, length: Int, gcd: Long) {
            var min = values[0]
            var max = values[0]
            for (i in 1 until length) {
                min = minOf(min, values[i])
                max = maxOf(max, values[i])
            }
            if (min == max) {
                data.writeByte(0)
                data.writeLong(min)
            } else {
                val bits = DirectPacked.unsignedBitsRequired((max - min) / gcd)
                val buf = ByteArrayDataOutput()
                DirectPacked.write(buf, LongArray(length) { (values[it] - min) / gcd }, bits)
                data.writeByte(bits.toByte())
                data.writeLong(min)
                data.writeInt(buf.size)
                val bytes = buf.toByteArray()
                data.writeBytes(bytes, 0, bytes.size)
            }
        }

        private fun writeBinary(field: DocValuesField.Binary) {
            val start = data.filePointer
            meta.writeLong(start)
            var minLength = Int.MAX_VALUE
            var maxLength = 0
            for (v in field.values) {
                data.writeBytes(v, 0, v.size)
                minLength = minOf(minLength, v.size)
                maxLength = maxOf(maxLength, v.size)
            }
            meta.writeLong(data.filePointer - start)
            writeDocsWithField(field.docs)
            meta.writeInt(field.docs.size)
            meta.writeInt(minLength)
            meta.writeInt(maxLength)
            if (maxLength > minLength) {
                val addrStart = data.filePointer
                meta.writeLong(addrStart)
                meta.writeVInt(DIRECT_MONOTONIC_BLOCK_SHIFT)
                val addresses = LongArray(field.values.size + 1)
                for (i in field.values.indices) addresses[i + 1] = addresses[i] + field.values[i].size
                DirectMonotonic.write(meta, data, addresses, DIRECT_MONOTONIC_BLOCK_SHIFT)
                meta.writeLong(data.filePointer - addrStart)
            }
        }

        private fun addTermsDict(terms: List<ByteArray>) {
            val size = terms.size.toLong()
            meta.writeVLong(size)
            meta.writeInt(DIRECT_MONOTONIC_BLOCK_SHIFT)
            val blockAddresses = ArrayList<Long>()
            val start = data.filePointer
            var maxLength = 0
            var maxBlockLength = 0
            val table = LZ4.FastCompressionHashTable()
            var buffer = ByteArray(1 shl 14)
            var pos = 0
            var dictLength = 0
            fun ensure(extra: Int) {
                if (pos + extra >= buffer.size - 1) buffer = buffer.copyOf(maxOf(buffer.size + extra, buffer.size + (buffer.size shr 3)) + 8)
            }
            fun putVInt(value: Int) {
                var v = value
                while (v and 0x7F.inv() != 0) {
                    buffer[pos++] = ((v and 0x7F) or 0x80).toByte()
                    v = v ushr 7
                }
                buffer[pos++] = v.toByte()
            }
            fun flushBlock() {
                val uncompressed = pos - dictLength
                data.writeVInt(uncompressed)
                LZ4.compressWithDictionary(buffer, 0, dictLength, uncompressed, data, table)
                maxBlockLength = maxOf(maxBlockLength, uncompressed)
            }
            var previous = ByteArray(0)
            for ((ord, term) in terms.withIndex()) {
                if (ord and TERMS_DICT_BLOCK_LZ4_MASK == 0) {
                    if (ord != 0) {
                        flushBlock()
                        pos = 0
                    }
                    blockAddresses += data.filePointer - start
                    data.writeVInt(term.size)
                    data.writeBytes(term, 0, term.size)
                    ensure(term.size)
                    term.copyInto(buffer, pos)
                    pos += term.size
                    dictLength = term.size
                } else {
                    val prefix = mismatch(previous, term)
                    val suffix = term.size - prefix
                    ensure(suffix + 11)
                    buffer[pos++] = (minOf(prefix, 15) or (minOf(15, suffix - 1) shl 4)).toByte()
                    if (prefix >= 15) putVInt(prefix - 15)
                    if (suffix >= 16) putVInt(suffix - 16)
                    term.copyInto(buffer, pos, prefix, term.size)
                    pos += suffix
                }
                maxLength = maxOf(maxLength, term.size)
                previous = term
            }
            if (pos > dictLength) flushBlock()
            val addressOut = BufferIndexOutput()
            DirectMonotonic.write(meta, addressOut, blockAddresses.toLongArray(), DIRECT_MONOTONIC_BLOCK_SHIFT)
            meta.writeInt(maxLength)
            meta.writeInt(maxBlockLength)
            meta.writeLong(start)
            meta.writeLong(data.filePointer - start)
            val addrStart = data.filePointer
            addressOut.copyTo(data)
            meta.writeLong(addrStart)
            meta.writeLong(data.filePointer - addrStart)
            writeTermsIndex(terms)
        }

        private fun writeTermsIndex(terms: List<ByteArray>) {
            meta.writeInt(TERMS_DICT_REVERSE_INDEX_SHIFT)
            val start = data.filePointer
            val addresses = ArrayList<Long>()
            var previous = ByteArray(0)
            var offset = 0L
            for ((ord, term) in terms.withIndex()) {
                if (ord and TERMS_DICT_REVERSE_INDEX_MASK == 0) {
                    addresses += offset
                    val sortKeyLength = if (ord == 0) 0 else mismatch(previous, term) + 1
                    offset += sortKeyLength
                    data.writeBytes(term, 0, sortKeyLength)
                } else if (ord and TERMS_DICT_REVERSE_INDEX_MASK == TERMS_DICT_REVERSE_INDEX_MASK) {
                    previous = term
                }
            }
            addresses += offset
            val addressOut = BufferIndexOutput()
            DirectMonotonic.write(meta, addressOut, addresses.toLongArray(), DIRECT_MONOTONIC_BLOCK_SHIFT)
            meta.writeLong(start)
            meta.writeLong(data.filePointer - start)
            val addrStart = data.filePointer
            addressOut.copyTo(data)
            meta.writeLong(addrStart)
            meta.writeLong(data.filePointer - addrStart)
        }

        private class SkipAccumulator(val minDocID: Int) {
            var maxDocID = 0
            var docCount = 0
            var minValue = Long.MAX_VALUE
            var maxValue = Long.MIN_VALUE

            fun isDone(interval: Int, valueCount: Int, nextValue: Long, nextDoc: Int): Boolean {
                if (docCount < interval) return false
                return valueCount > 1 || minValue != maxValue || minValue != nextValue || docCount != nextDoc - minDocID
            }

            fun accumulate(value: Long) {
                minValue = minOf(minValue, value)
                maxValue = maxOf(maxValue, value)
            }

            fun accumulate(other: SkipAccumulator) {
                maxDocID = other.maxDocID
                minValue = minOf(minValue, other.minValue)
                maxValue = maxOf(maxValue, other.maxValue)
                docCount += other.docCount
            }

            fun nextDoc(doc: Int) {
                maxDocID = doc
                docCount++
            }
        }

        /**
         * Lucene's `writeSkipIndex`, over the field's documents and their values (single-valued fields
         * pass one value each). Needs the docs, so callers go through [skipDocs].
         */
        private fun writeSkipIndex(perDoc: List<LongArray>) {
            val docs = skipDocs!!
            val start = skip.filePointer
            var globalMax = Long.MIN_VALUE
            var globalMin = Long.MAX_VALUE
            var globalDocCount = 0
            var globalMaxValueCount = 0
            var maxDocId = -1
            val accumulators = ArrayList<SkipAccumulator>()
            var acc: SkipAccumulator? = null
            val maxAccumulators = 1 shl (SKIP_INDEX_LEVEL_SHIFT * (SKIP_INDEX_MAX_LEVEL - 1))
            for ((i, doc) in docs.withIndex()) {
                val vs = perDoc[i]
                val first = vs[0]
                globalMaxValueCount = maxOf(globalMaxValueCount, vs.size)
                val current = acc
                if (current != null && current.isDone(skipIndexIntervalSize, vs.size, first, doc)) {
                    globalMax = maxOf(globalMax, current.maxValue)
                    globalMin = minOf(globalMin, current.minValue)
                    globalDocCount += current.docCount
                    maxDocId = current.maxDocID
                    acc = null
                    if (accumulators.size == maxAccumulators) {
                        writeLevels(accumulators)
                        accumulators.clear()
                    }
                }
                val a = acc ?: SkipAccumulator(doc).also { accumulators += it; acc = it }
                a.nextDoc(doc)
                for (v in vs) a.accumulate(v)
            }
            if (accumulators.isNotEmpty()) {
                val a = acc!!
                globalMax = maxOf(globalMax, a.maxValue)
                globalMin = minOf(globalMin, a.minValue)
                globalDocCount += a.docCount
                maxDocId = a.maxDocID
                writeLevels(accumulators)
            }
            meta.writeLong(start)
            meta.writeLong(skip.filePointer - start)
            meta.writeLong(globalMax)
            meta.writeLong(globalMin)
            meta.writeInt(globalDocCount)
            meta.writeInt(maxDocId)
            meta.writeInt(globalMaxValueCount)
        }

        private fun writeLevels(accumulators: List<SkipAccumulator>) {
            val levels = ArrayList<List<SkipAccumulator>>(SKIP_INDEX_MAX_LEVEL)
            levels += accumulators
            for (i in 0 until SKIP_INDEX_MAX_LEVEL - 1) levels += buildLevel(levels[i])
            val total = accumulators.size
            for (index in 0 until total) {
                val n = levelsOf(index, total)
                skip.writeByte(n.toByte())
                for (level in n - 1 downTo 0) {
                    val a = levels[level][index shr (SKIP_INDEX_LEVEL_SHIFT * level)]
                    skip.writeInt(a.maxDocID)
                    skip.writeInt(a.minDocID)
                    skip.writeLong(a.maxValue)
                    skip.writeLong(a.minValue)
                    skip.writeInt(a.docCount)
                }
            }
        }

        private fun buildLevel(accumulators: List<SkipAccumulator>): List<SkipAccumulator> {
            val levelSize = 1 shl SKIP_INDEX_LEVEL_SHIFT
            val out = ArrayList<SkipAccumulator>()
            var i = 0
            while (i < accumulators.size - levelSize + 1) {
                val merged = SkipAccumulator(accumulators[i].minDocID)
                for (k in 0 until levelSize) merged.accumulate(accumulators[i + k])
                out += merged
                i += levelSize
            }
            return out
        }

        private fun levelsOf(index: Int, size: Int): Int {
            if (index.countTrailingZeroBits() >= SKIP_INDEX_LEVEL_SHIFT) {
                val left = size - index
                for (level in SKIP_INDEX_MAX_LEVEL - 1 downTo 1) {
                    val intervals = 1 shl (SKIP_INDEX_LEVEL_SHIFT * level)
                    if (left >= intervals && index % intervals == 0) return level + 1
                }
            }
            return 1
        }

        /** The documents of the field being written, for [writeSkipIndex]. */
        private var skipDocs: IntArray? = null
    }

    // ------------------------------------------------------------------------------------------- read

    /**
     * Reads every doc-values field of [si]: fields never updated from the segment's own files in
     * [source], and updated fields from the generation files Lucene writes beside the segment in [dir]
     * (`_N_<gen>_<format>_<suffix>.dvd`), each field from the generation its field info names.
     */
    public fun readFields(dir: Directory, source: Directory, si: SegmentInfo, fieldInfos: FieldInfos): Map<Int, DocValuesField> {
        val groups = fieldInfos.filter { it.docValuesType != DocValuesType.None }.groupBy { f ->
            val format = f.attributes["PerFieldDocValuesFormat.format"] ?: NAME
            val suffix = f.attributes["PerFieldDocValuesFormat.suffix"] ?: "0"
            Triple(f.docValuesGen, format, suffix)
        }
        val out = LinkedHashMap<Int, DocValuesField>()
        for ((key, fields) in groups) {
            val (gen, format, suffix) = key
            val values = if (gen == -1L) {
                read(source, si, fieldInfos, "${format}_$suffix")
            } else {
                read(dir, si, fieldInfos, "${gen.toString(36)}_${format}_$suffix")
            }
            for (f in fields) values[f.number]?.let { out[f.number] = it }
        }
        return out
    }

    /**
     * Reads every field's doc values for [segment] under [segmentSuffix], keyed by field number.
     * [fieldInfos] says which fields carry a skip index, which the metadata does not record itself.
     *
     * @throws CorruptIndexException if the files are damaged, disagree on their version, or name a field
     * or type that does not exist.
     */
    public fun read(dir: Directory, segment: SegmentInfo, fieldInfos: FieldInfos, segmentSuffix: String = SUFFIX): Map<Int, DocValuesField> {
        fun name(ext: String) = IndexFileNames.segmentFileName(segment.name, segmentSuffix, ext)
        val entries = ArrayList<Pair<Int, Entry>>()
        val skipMetas = HashMap<Int, SkipMeta>()
        val version: Int
        dir.openChecksumInput(name(META_EXTENSION)).use { meta ->
            version = CodecUtil.checkIndexHeader(meta, META_CODEC, VERSION_START, VERSION_CURRENT, segment.id, segmentSuffix)
            while (true) {
                val number = meta.readInt()
                if (number == -1) break
                val info = fieldInfos.byNumber(number) ?: throw CorruptIndexException("Invalid field number: $number")
                val type = meta.readByte()
                if (info.docValuesSkipIndex != DocValuesSkipIndexType.None) {
                    val offset = meta.readLong()
                    val length = meta.readLong()
                    val maxValue = meta.readLong()
                    val minValue = meta.readLong()
                    val docCount = meta.readInt()
                    val maxDocId = meta.readInt()
                    val maxValueCount = if (version >= VERSION_SKIPPER_MAX_VALUE_COUNT) meta.readInt() else if (docCount == 0) 0 else -1
                    skipMetas[number] = SkipMeta(offset, length, minValue, maxValue, docCount, maxDocId, maxValueCount)
                }
                entries += number to when (type) {
                    NUMERIC -> Entry.Numeric(readNumeric(meta))
                    BINARY -> readBinary(meta)
                    SORTED -> Entry.Sorted(readNumeric(meta), readTermsDict(meta))
                    SORTED_SET -> when (val multi = meta.readByte().toInt()) {
                        0 -> Entry.SortedSet(single = Entry.Sorted(readNumeric(meta), readTermsDict(meta)), multi = null, terms = null)
                        1 -> Entry.SortedSet(single = null, multi = readSortedNumeric(meta), terms = readTermsDict(meta))
                        else -> throw CorruptIndexException("Invalid multiValued flag: $multi")
                    }
                    SORTED_NUMERIC -> readSortedNumeric(meta)
                    else -> throw CorruptIndexException("invalid type: $type")
                }
            }
            CodecUtil.checkFooter(meta)
        }
        dir.openInput(name(DATA_EXTENSION)).use { data ->
            val dataVersion = CodecUtil.checkIndexHeader(data, DATA_CODEC, VERSION_START, VERSION_CURRENT, segment.id, segmentSuffix)
            if (dataVersion != version) throw CorruptIndexException("Format versions mismatch: meta=$version, data=$dataVersion")
            CodecUtil.checksumEntireFile(data)
            val skipBytes = HashMap<Int, ByteArray>()
            fun sliceSkips(input: IndexInput) {
                for ((number, m) in skipMetas) {
                    input.seek(m.offset)
                    skipBytes[number] = ByteArray(m.length.toInt()).also { input.readBytes(it, 0, it.size) }
                }
            }
            if (version >= VERSION_SKIPPER_SEPARATE_FILE) {
                dir.openInput(name(SKIP_INDEX_EXTENSION)).use { skip ->
                    val v = CodecUtil.checkIndexHeader(skip, SKIP_INDEX_CODEC, VERSION_SKIPPER_SEPARATE_FILE, VERSION_CURRENT, segment.id, segmentSuffix)
                    if (v != version) throw CorruptIndexException("Format versions mismatch: meta=$version, skipIndex=$v")
                    CodecUtil.checksumEntireFile(skip)
                    sliceSkips(skip)
                }
            } else {
                sliceSkips(data)
            }
            val disi = if (version >= VERSION_DISI_SEPARATE_FILE) dir.openInput(name(DISI_EXTENSION)) else null
            try {
                if (disi != null) {
                    val v = CodecUtil.checkIndexHeader(disi, DISI_CODEC, VERSION_DISI_SEPARATE_FILE, VERSION_CURRENT, segment.id, segmentSuffix)
                    if (v != version) throw CorruptIndexException("Format versions mismatch: meta=$version, disi=$v")
                    CodecUtil.checksumEntireFile(disi)
                }
                val r = Reader(data, disi ?: data, segment.maxDoc)
                return entries.associate { (number, e) ->
                    number to r.decode(e).also { field ->
                        skipMetas[number]?.let { m ->
                            field.skipIndex = SkipIndex(skipBytes.getValue(number), m.minValue, m.maxValue, m.docCount, m.maxDocId, m.maxValueCount)
                        }
                    }
                }
            } finally {
                disi?.close()
            }
        }
    }

    private class SkipMeta(val offset: Long, val length: Long, val minValue: Long, val maxValue: Long, val docCount: Int, val maxDocId: Int, val maxValueCount: Int)

    private class NumericEntry(
        val docsOffset: Long,
        val docsLength: Long,
        val denseRankPower: Byte,
        val numValues: Long,
        val table: LongArray?,
        val blockShift: Int,
        val bitsPerValue: Int,
        val minValue: Long,
        val gcd: Long,
        val valuesOffset: Long,
    )

    private class TermsDictEntry(
        val size: Long,
        val maxTermLength: Int,
        val maxBlockLength: Int,
        val dataOffset: Long,
    )

    private sealed class Entry {
        class Numeric(val values: NumericEntry) : Entry()
        class Binary(
            val dataOffset: Long,
            val docsOffset: Long,
            val docsLength: Long,
            val denseRankPower: Byte,
            val numDocs: Int,
            val minLength: Int,
            val maxLength: Int,
            val addressesOffset: Long,
            val addressesMeta: DirectMonotonic.Meta?,
        ) : Entry()
        class Sorted(val ords: NumericEntry, val terms: TermsDictEntry) : Entry()
        class SortedNumeric(val values: NumericEntry, val numDocs: Int, val addressesOffset: Long, val addressesMeta: DirectMonotonic.Meta?) : Entry()
        class SortedSet(val single: Sorted?, val multi: SortedNumeric?, val terms: TermsDictEntry?) : Entry()
    }

    private fun readNumeric(meta: DataInput): NumericEntry {
        val docsOffset = meta.readLong()
        val docsLength = meta.readLong()
        meta.readShort()
        val denseRankPower = meta.readByte()
        val numValues = meta.readLong()
        val tableSize = meta.readInt()
        if (tableSize > 256) throw CorruptIndexException("invalid table size: $tableSize")
        val table = if (tableSize >= 0) LongArray(tableSize) { meta.readLong() } else null
        val blockShift = if (tableSize < -1) -2 - tableSize else -1
        val bitsPerValue = meta.readByte().toInt() and 0xFF
        val minValue = meta.readLong()
        val gcd = meta.readLong()
        val valuesOffset = meta.readLong()
        meta.readLong() // values length
        meta.readLong() // jump table offset
        return NumericEntry(docsOffset, docsLength, denseRankPower, numValues, table, blockShift, bitsPerValue, minValue, gcd, valuesOffset)
    }

    private fun readBinary(meta: DataInput): Entry.Binary {
        val dataOffset = meta.readLong()
        meta.readLong()
        val docsOffset = meta.readLong()
        val docsLength = meta.readLong()
        meta.readShort()
        val denseRankPower = meta.readByte()
        val numDocs = meta.readInt()
        val minLength = meta.readInt()
        val maxLength = meta.readInt()
        var addressesOffset = 0L
        var addressesMeta: DirectMonotonic.Meta? = null
        if (minLength < maxLength) {
            addressesOffset = meta.readLong()
            val blockShift = meta.readVInt()
            addressesMeta = DirectMonotonic.readMeta(meta, numDocs + 1L, blockShift)
            meta.readLong()
        }
        return Entry.Binary(dataOffset, docsOffset, docsLength, denseRankPower, numDocs, minLength, maxLength, addressesOffset, addressesMeta)
    }

    private fun readSortedNumeric(meta: DataInput): Entry.SortedNumeric {
        val values = readNumeric(meta)
        val numDocs = meta.readInt()
        var addressesOffset = 0L
        var addressesMeta: DirectMonotonic.Meta? = null
        if (numDocs.toLong() != values.numValues) {
            addressesOffset = meta.readLong()
            val blockShift = meta.readVInt()
            addressesMeta = DirectMonotonic.readMeta(meta, numDocs + 1L, blockShift)
            meta.readLong()
        }
        return Entry.SortedNumeric(values, numDocs, addressesOffset, addressesMeta)
    }

    private fun readTermsDict(meta: DataInput): TermsDictEntry {
        val size = meta.readVLong()
        val blockShift = meta.readInt()
        val addressesSize = (size + (1L shl TERMS_DICT_BLOCK_LZ4_SHIFT) - 1) ushr TERMS_DICT_BLOCK_LZ4_SHIFT
        DirectMonotonic.readMeta(meta, addressesSize, blockShift)
        val maxTermLength = meta.readInt()
        val maxBlockLength = meta.readInt()
        val dataOffset = meta.readLong()
        repeat(3) { meta.readLong() }
        val indexShift = meta.readInt()
        val indexSize = (size + (1L shl indexShift) - 1) ushr indexShift
        DirectMonotonic.readMeta(meta, 1 + indexSize, blockShift)
        repeat(4) { meta.readLong() }
        return TermsDictEntry(size, maxTermLength, maxBlockLength, dataOffset)
    }

    private class Reader(val data: IndexInput, val disi: IndexInput, val maxDoc: Int) {
        fun decode(e: Entry): DocValuesField = when (e) {
            is Entry.Numeric -> DocValuesField.Numeric(docs(e.values.docsOffset, e.values.docsLength, e.values.denseRankPower), values(e.values))
            is Entry.Binary -> {
                val docs = docs(e.docsOffset, e.docsLength, e.denseRankPower)
                DocValuesField.Binary(docs, List(e.numDocs) { i ->
                    val start: Long
                    val end: Long
                    if (e.addressesMeta == null) {
                        start = e.dataOffset + i.toLong() * e.minLength
                        end = start + e.minLength
                    } else {
                        start = e.dataOffset + DirectMonotonic.get(e.addressesMeta, data, e.addressesOffset, i.toLong())
                        end = e.dataOffset + DirectMonotonic.get(e.addressesMeta, data, e.addressesOffset, i + 1L)
                    }
                    data.seek(start)
                    ByteArray((end - start).toInt()).also { data.readBytes(it, 0, it.size) }
                })
            }
            is Entry.Sorted -> {
                val terms = terms(e.terms)
                DocValuesField.Sorted(docs(e.ords.docsOffset, e.ords.docsLength, e.ords.denseRankPower), values(e.ords).map { terms[it.toInt()] })
            }
            is Entry.SortedNumeric -> sortedNumeric(e).let { (docs, perDoc) -> DocValuesField.SortedNumeric(docs, perDoc) }
            is Entry.SortedSet -> if (e.single != null) {
                val sorted = decode(e.single) as DocValuesField.Sorted
                DocValuesField.SortedSet(sorted.docs, sorted.values.map { listOf(it) })
            } else {
                val terms = terms(e.terms!!)
                val (docs, perDoc) = sortedNumeric(e.multi!!)
                DocValuesField.SortedSet(docs, perDoc.map { ords -> ords.map { terms[it.toInt()] } })
            }
        }

        private fun sortedNumeric(e: Entry.SortedNumeric): Pair<IntArray, List<LongArray>> {
            val docs = docs(e.values.docsOffset, e.values.docsLength, e.values.denseRankPower)
            val all = values(e.values)
            val perDoc = List(e.numDocs) { i ->
                if (e.addressesMeta == null) {
                    longArrayOf(all[i])
                } else {
                    val start = DirectMonotonic.get(e.addressesMeta, data, e.addressesOffset, i.toLong()).toInt()
                    val end = DirectMonotonic.get(e.addressesMeta, data, e.addressesOffset, i + 1L).toInt()
                    all.copyOfRange(start, end)
                }
            }
            return docs to perDoc
        }

        private fun docs(offset: Long, length: Long, denseRankPower: Byte): IntArray = when (offset) {
            -2L -> IntArray(0)
            -1L -> IntArray(maxDoc) { it }
            else -> IndexedDisi.read(disi, offset, length, denseRankPower)
        }

        private fun values(e: NumericEntry): LongArray {
            val n = e.numValues.toInt()
            if (e.bitsPerValue == 0) return LongArray(n) { e.minValue }
            if (e.blockShift >= 0) {
                val out = LongArray(n)
                var offset = e.valuesOffset
                var i = 0
                while (i < n) {
                    data.seek(offset)
                    val bits = data.readByte().toInt() and 0xFF
                    val delta = data.readLong()
                    val count = minOf(1 shl e.blockShift, n - i)
                    if (bits == 0) {
                        for (k in 0 until count) out[i + k] = delta
                        offset = data.filePointer
                    } else {
                        val length = data.readInt()
                        val start = data.filePointer
                        for (k in 0 until count) out[i + k] = e.gcd * DirectPacked.get(data, start, bits, k.toLong()) + delta
                        offset = start + length
                    }
                    i += count
                }
                return out
            }
            return LongArray(n) { i ->
                val raw = DirectPacked.get(data, e.valuesOffset, e.bitsPerValue, i.toLong())
                when {
                    e.table != null -> e.table[raw.toInt()]
                    else -> raw * e.gcd + e.minValue
                }
            }
        }

        fun terms(e: TermsDictEntry): List<ByteArray> {
            val out = ArrayList<ByteArray>(e.size.toInt())
            data.seek(e.dataOffset)
            val buffer = ByteArray(e.maxBlockLength + e.maxTermLength + 7)
            var block: ByteArrayDataInput? = null
            var term = ByteArray(0)
            for (ord in 0 until e.size) {
                if (ord and TERMS_DICT_BLOCK_LZ4_MASK.toLong() == 0L) {
                    val len = data.readVInt()
                    term = ByteArray(len).also { data.readBytes(it, 0, len) }
                    val inBlock = minOf(TERMS_DICT_BLOCK_LZ4_MASK + 1L, e.size - ord)
                    if (inBlock > 1) {
                        val uncompressed = data.readVInt()
                        term.copyInto(buffer, 0)
                        LZ4.decompress(data, uncompressed, buffer, term.size)
                        block = ByteArrayDataInput(buffer, term.size, uncompressed)
                    }
                } else {
                    val input = block!!
                    val token = input.readByte().toInt() and 0xFF
                    var prefix = token and 0x0F
                    var suffix = 1 + (token ushr 4)
                    if (prefix == 15) prefix += input.readVInt()
                    if (suffix == 16) suffix += input.readVInt()
                    val next = term.copyOf(prefix + suffix)
                    input.readBytes(next, prefix, suffix)
                    term = next
                }
                out += term
            }
            return out
        }
    }

    internal fun gcd(a: Long, b: Long): Long {
        var x = if (a < 0) -a else a
        var y = if (b < 0) -b else b
        while (y != 0L) {
            val t = x % y
            x = y
            y = t
        }
        return x
    }

    internal fun mismatch(a: ByteArray, b: ByteArray): Int {
        val n = minOf(a.size, b.size)
        for (i in 0 until n) if (a[i] != b[i]) return i
        return n
    }
}

/** An in-memory [IndexOutput] for building a section before copying it into a real file. */
internal class BufferIndexOutput : IndexOutput("buffer", "buffer") {
    private val buffer = ByteArrayDataOutput()

    override val filePointer: Long get() = buffer.size.toLong()
    override val checksum: Long get() = 0L

    override fun writeByte(b: Byte) = buffer.writeByte(b)

    override fun writeBytes(src: ByteArray, offset: Int, length: Int) = buffer.writeBytes(src, offset, length)

    /** Writes everything buffered so far to [out]. */
    fun copyTo(out: DataOutput) {
        val bytes = buffer.toByteArray()
        out.writeBytes(bytes, 0, bytes.size)
    }

    override fun close() = Unit
}

/**
 * A field's doc-values skip index, the intervals Lucene 10's `Lucene90DocValuesFormat` writes for fields indexed
 * with `DocValuesSkipIndexType.RANGE`, with the field-wide bounds from the metadata.
 */
public class SkipIndex internal constructor(
    private val bytes: ByteArray,
    /** Smallest value in the field. */
    public val minValue: Long,
    /** Largest value in the field. */
    public val maxValue: Long,
    /** Documents with a value. */
    public val docCount: Int,
    /** Largest document with a value. */
    public val maxDocId: Int,
    /** Most values one document holds, or `-1` when unknown. */
    public val maxValueCount: Int,
) {
    /** A fresh cursor over the intervals, as Lucene's `Lucene90DocValuesProducer.getSkipper` returns. */
    public fun newSkipper(): DocValuesSkipper = object : DocValuesSkipper() {
        private val input = ByteArrayDataInput(bytes)
        private val minDocID = IntArray(MAX_LEVEL) { -1 }
        private val maxDocID = IntArray(MAX_LEVEL) { -1 }
        private val minValues = LongArray(MAX_LEVEL)
        private val maxValues = LongArray(MAX_LEVEL)
        private val docCounts = IntArray(MAX_LEVEL)
        private var levels = 1

        override fun advance(target: Int) {
            if (target > maxDocId) {
                minDocID.fill(DocIdSetIterator.NO_MORE_DOCS)
                maxDocID.fill(DocIdSetIterator.NO_MORE_DOCS)
                return
            }
            while (true) {
                levels = input.readByte().toInt()
                var valid = true
                for (level in levels - 1 downTo 0) {
                    maxDocID[level] = input.readInt()
                    if (maxDocID[level] < target) {
                        input.skipBytes(JUMP_LENGTH_PER_LEVEL[level])
                        valid = false
                        break
                    }
                    minDocID[level] = input.readInt()
                    maxValues[level] = input.readLong()
                    minValues[level] = input.readLong()
                    docCounts[level] = input.readInt()
                }
                if (valid) {
                    while (levels < MAX_LEVEL && maxDocID[levels] >= target) levels++
                    return
                }
            }
        }

        override fun numLevels(): Int = levels
        override fun minDocID(level: Int): Int = minDocID[level]
        override fun maxDocID(level: Int): Int = maxDocID[level]
        override fun docCount(level: Int): Int = docCounts[level]
        override fun minValue(level: Int): Long = minValues[level]
        override fun maxValue(level: Int): Long = maxValues[level]
        override fun docCount(): Int = this@SkipIndex.docCount
        override fun minValue(): Long = this@SkipIndex.minValue
        override fun maxValue(): Long = this@SkipIndex.maxValue
        override fun maxValueCount(): Int = this@SkipIndex.maxValueCount
    }

    private companion object {
        const val MAX_LEVEL = 4
        const val LEVEL_SHIFT = 3
        const val INTERVAL_BYTES = 29L

        // Bytes to skip past an interval at each level once its level byte and max doc have been read.
        val JUMP_LENGTH_PER_LEVEL = LongArray(MAX_LEVEL).also { j ->
            j[0] = INTERVAL_BYTES - 5L
            for (level in 1 until MAX_LEVEL) {
                j[level] = j[level - 1] + (1L shl (level * LEVEL_SHIFT)) * INTERVAL_BYTES - (1L shl ((level - 1) * LEVEL_SHIFT))
            }
        }
    }
}
