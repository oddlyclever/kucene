package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.index.FieldInfo as StoreFieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos as StoreFieldInfos
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.round

/**
 * Space-efficient probabilistic Bloom filter set backed by a [FixedBitSet] and 128-bit MurmurHash3
 * (`x64_128`) double hashing, supporting serialization and dynamic downsizing.
 *
 * Ports Apache Lucene's `org.apache.lucene.codecs.bloom.FuzzySet`.
 */
public class FuzzySet private constructor(
    private val filter: FixedBitSet,
    /** Bitmask size (`2^k - 1`) used for fast modulo projection into [filter]. */
    public val bloomSize: Int,
    /** Number of double-hashing probes recorded per value. */
    public val hashCount: Int,
) {
    /** Membership test outcome returned by [contains]. */
    public enum class ContainsResult {
        /** The key might exist in the set (possible false positive). */
        MAYBE,

        /** The key is guaranteed absent from the set (zero false negatives). */
        NO,
    }

    /** Records the byte sequence [value] into this filter using [hashCount] MurmurHash3 probes. */
    public fun addValue(value: BytesRef) {
        val hash = StringHelper.murmurhash3_x64_128(value)
        val msb = hash[0]
        val lsb = hash[1]
        for (i in 0 until hashCount) {
            val bloomPos = (lsb + i.toLong() * msb).toInt() and bloomSize
            filter.set(bloomPos)
        }
    }

    /** Records the UTF-8 encoding of [value] into this filter. */
    public fun addValue(value: String) {
        addValue(BytesRef.fromUtf8(value))
    }

    /**
     * Tests membership of [value], returning [ContainsResult.NO] when definitively absent or
     * [ContainsResult.MAYBE] when all [hashCount] bit positions are set.
     */
    public fun contains(value: BytesRef): ContainsResult {
        val hash = StringHelper.murmurhash3_x64_128(value)
        val msb = hash[0]
        val lsb = hash[1]
        for (i in 0 until hashCount) {
            val bloomPos = (lsb + i.toLong() * msb).toInt() and bloomSize
            if (!filter.get(bloomPos)) {
                return ContainsResult.NO
            }
        }
        return ContainsResult.MAYBE
    }

    /** Tests membership of the UTF-8 encoding of [value]. */
    public fun contains(value: String): ContainsResult = contains(BytesRef.fromUtf8(value))

    /** Serializes this [FuzzySet] to [out] in Lucene `.blm` wire format. */
    public fun serialize(out: DataOutput) {
        out.writeVInt(hashCount)
        out.writeInt(bloomSize)
        val bits = filter.getBits()
        out.writeInt(bits.size)
        for (w in bits) {
            out.writeLong(w)
        }
    }

    /**
     * Projects this filter into a smaller bitset whose saturation does not exceed
     * [targetMaxSaturation], or returns `null` if no smaller usable size qualifies.
     */
    public fun downsize(targetMaxSaturation: Float): FuzzySet? {
        val numBitsSet = filter.cardinality()
        var rightSizedBitSetSize = bloomSize
        for (candidate in usableBitSetSizes) {
            val saturation = numBitsSet.toFloat() / candidate.toFloat()
            if (saturation <= targetMaxSaturation) {
                rightSizedBitSetSize = candidate
                break
            }
        }
        if (rightSizedBitSetSize >= bloomSize) {
            return null
        }
        val rightSizedBitSet = FixedBitSet(rightSizedBitSetSize + 1)
        var bitIndex = 0
        while (bitIndex <= bloomSize) {
            bitIndex = filter.nextSetBit(bitIndex)
            if (bitIndex < 0) break
            val downSizedBitIndex = bitIndex and rightSizedBitSetSize
            rightSizedBitSet.set(downSizedBitIndex)
            bitIndex++
        }
        return FuzzySet(rightSizedBitSet, rightSizedBitSetSize, hashCount)
    }

    /** Returns an estimate of the number of distinct values recorded in this filter. */
    public fun getEstimatedUniqueValues(): Int =
        getEstimatedNumberUniqueValuesAllowingForCollisions(bloomSize, filter.cardinality(), hashCount)

    /** Returns the target maximum saturation ratio (`0.5f`) used when downsizing. */
    public fun getTargetMaxSaturation(): Float = 0.5f

    /** Returns the fraction of bits currently set in this filter. */
    public fun getSaturation(): Float = filter.cardinality().toFloat() / bloomSize.toFloat()

    /** Returns the backing [FixedBitSet] word array size in bits (`bloomSize + 1`). */
    public fun bitSetLength(): Int = filter.length

    override fun toString(): String =
        "FuzzySet(k=$hashCount, bits=${filter.cardinality()}/${filter.length})"

    public companion object {
        private val usableBitSetSizes: IntArray = IntArray(26) { i -> (1 shl (i + 6)) - 1 }

        /**
         * Rounds [maxNumberOfBits] down to the largest supported `(2^k - 1)` mask size (clamped to
         * at least `usableBitSetSizes[0] == 63`).
         */
        public fun getNearestSetSize(maxNumberOfBits: Int): Int {
            var result = usableBitSetSizes[0]
            for (usableBitSetSize in usableBitSetSizes) {
                if (usableBitSetSize <= maxNumberOfBits) {
                    result = usableBitSetSize
                }
            }
            return result
        }

        /**
         * Selects the smallest supported mask size capable of holding [maxNumberOfValuesExpected]
         * unique values at [desiredSaturation], or `-1` if no size suffices.
         */
        public fun getNearestSetSize(
            maxNumberOfValuesExpected: Int,
            desiredSaturation: Float,
        ): Int {
            for (usableBitSetSize in usableBitSetSizes) {
                val numSetBitsAtDesiredSaturation = (usableBitSetSize.toFloat() * desiredSaturation).toInt()
                val estimatedNumUniqueValues = getEstimatedNumberUniqueValuesAllowingForCollisions(
                    usableBitSetSize,
                    numSetBitsAtDesiredSaturation,
                )
                if (estimatedNumUniqueValues > maxNumberOfValuesExpected) {
                    return usableBitSetSize
                }
            }
            return -1
        }

        /** Creates a single-hash [FuzzySet] bounded to approximately [maxNumBytes] of RAM. */
        public fun createSetBasedOnMaxMemory(maxNumBytes: Int): FuzzySet {
            val setSize = getNearestSetSize(maxNumBytes * 8)
            return FuzzySet(FixedBitSet(setSize + 1), setSize, 1)
        }

        /** Creates a single-hash [FuzzySet] sized to satisfy [desiredMaxSaturation] for [maxNumUniqueValues]. */
        public fun createSetBasedOnQuality(
            maxNumUniqueValues: Int,
            desiredMaxSaturation: Float,
            version: Int = BloomFilterCodec.VERSION_CURRENT,
        ): FuzzySet {
            require(version >= BloomFilterCodec.VERSION_START) { "Unsupported BloomFilter version: $version" }
            val setSize = getNearestSetSize(maxNumUniqueValues, desiredMaxSaturation)
            return FuzzySet(FixedBitSet(setSize + 1), setSize, 1)
        }

        /**
         * Creates a [FuzzySet] sized for up to [maxNumUniqueValues] items targeting at most
         * [targetMaxFpp] false-positive probability, matching Lucene's `FuzzySet.createOptimalSet`.
         */
        public fun createOptimalSet(maxNumUniqueValues: Int, targetMaxFpp: Float): FuzzySet {
            val optimalNumBits = ceil(
                (maxNumUniqueValues.toDouble() * ln(targetMaxFpp.toDouble())) /
                    ln(1.0 / 2.0.pow(ln(2.0))),
            ).toInt()
            val setSize = getNearestSetSize(2 * optimalNumBits)
            val optimalK = maxOf(
                1,
                round((setSize.toDouble() / maxNumUniqueValues.toDouble()) * ln(2.0)).toInt(),
            )
            return FuzzySet(FixedBitSet(setSize + 1), setSize, optimalK)
        }

        /** Deserializes a [FuzzySet] previously written by [serialize]. */
        public fun deserialize(input: DataInput): FuzzySet {
            val hashCount = input.readVInt()
            val bloomSize = input.readInt()
            val numLongs = input.readInt()
            val longs = LongArray(numLongs) { input.readLong() }
            val bits = FixedBitSet(longs, bloomSize + 1)
            return FuzzySet(bits, bloomSize, hashCount)
        }

        /**
         * Estimates unique values inserted into a filter of mask [setSize] with [numRecordedBits]
         * bits set under [hashCount] hash functions (default `1`).
         */
        public fun getEstimatedNumberUniqueValuesAllowingForCollisions(
            setSize: Int,
            numRecordedBits: Int,
            hashCount: Int = 1,
        ): Int {
            val setSizeAsDouble = setSize.toDouble()
            val numRecordedBitsAsDouble = numRecordedBits.toDouble()
            val saturation = numRecordedBitsAsDouble / setSizeAsDouble
            val logInverseSaturation = -ln(1.0 - saturation)
            return (setSizeAsDouble * logInverseSaturation / hashCount.toDouble()).toInt()
        }
    }
}

/**
 * Policy factory responsible for allocating, downsizing, and retiring saturated [FuzzySet] filters
 * per field.
 *
 * Ports Apache Lucene's `org.apache.lucene.codecs.bloom.BloomFilterFactory`.
 */
public abstract class BloomFilterFactory {
    /**
     * Returns a newly allocated [FuzzySet] appropriate for [fieldInfo] in a segment with [maxDoc]
     * documents, or `null` if Bloom filtering should be skipped for the field.
     */
    public abstract fun getSetForField(maxDoc: Int, fieldInfo: StoreFieldInfo): FuzzySet?

    /** Returns a downsized [FuzzySet] for [initialSet], or `null` if shrinking is not worthwhile. */
    public open fun downsize(fieldInfo: StoreFieldInfo, initialSet: FuzzySet): FuzzySet? =
        initialSet.downsize(initialSet.getTargetMaxSaturation())

    /** Returns `true` when [bloomFilter] has become too saturated to remain useful. */
    public abstract fun isSaturated(bloomFilter: FuzzySet, fieldInfo: StoreFieldInfo): Boolean
}

/**
 * Default [BloomFilterFactory] sizing each field at a `10.23%` target false-positive rate and
 * retiring filters above `90%` saturation, matching Lucene's `DefaultBloomFilterFactory`.
 */
public open class DefaultBloomFilterFactory : BloomFilterFactory() {
    override fun getSetForField(maxDoc: Int, fieldInfo: StoreFieldInfo): FuzzySet? =
        FuzzySet.createOptimalSet(maxDoc, 0.1023f)

    override fun isSaturated(bloomFilter: FuzzySet, fieldInfo: StoreFieldInfo): Boolean =
        bloomFilter.getSaturation() > 0.9f
}

/**
 * Reader/writer for Apache Lucene's `.blm` Bloom filter sidecar format (`BloomFilter` codec v3).
 *
 * Ports the wire encoding and decoding of `org.apache.lucene.codecs.bloom.BloomFilteringPostingsFormat`.
 */
public object BloomFilterCodec {
    /** Codec name written to the `.blm` header. */
    public const val BLOOM_CODEC_NAME: String = "BloomFilter"

    /** Earliest supported `.blm` format version (`3`). */
    public const val VERSION_START: Int = 3

    /** Current `.blm` format version (`3`). */
    public const val VERSION_CURRENT: Int = VERSION_START

    /** File extension (`blm`) used for Bloom filter sidecar files. */
    public const val BLOOM_EXTENSION: String = "blm"

    /** Decoded contents of a `.blm` Bloom filter sidecar file. */
    public data class BloomFileData(
        /** Name of the delegate postings format recorded in the `.blm` header. */
        public val delegatePostingsFormatName: String,
        /** Decoded Bloom filters keyed by field number. */
        public val filtersByFieldNumber: Map<Int, FuzzySet>,
        /** Decoded Bloom filters keyed by field name. */
        public val filtersByFieldName: Map<String, FuzzySet>,
    )

    /** Returns the segment `.blm` filename matching `IndexFileNames.segmentFileName`. */
    public fun fileName(segmentName: String, segmentSuffix: String = ""): String =
        IndexFileNames.segmentFileName(segmentName, segmentSuffix, BLOOM_EXTENSION)

    /**
     * Writes [filtersByFieldName] to `<segment>.blm` using Lucene 10.6 `BloomFilter` v3 wire
     * framing (index header, delegate postings format name, entries, CRC-32 footer).
     */
    public fun write(
        directory: Directory,
        segmentName: String,
        segmentId: ByteArray,
        fieldInfos: FieldInfos,
        delegatePostingsFormatName: String,
        filtersByFieldName: Map<String, FuzzySet>,
        segmentSuffix: String = "",
    ) {
        val entries = filtersByFieldName.entries
            .map { (name, set) ->
                val info = fieldInfos[name]
                    ?: throw IllegalArgumentException("Unknown field '$name' in FieldInfos")
                info.number to set
            }
            .sortedBy { it.first }
        writeNumbered(directory, segmentName, segmentId, delegatePostingsFormatName, entries, segmentSuffix)
    }

    /**
     * Writes [filtersByFieldName] using store [StoreFieldInfos] metadata.
     */
    public fun write(
        directory: Directory,
        segmentName: String,
        segmentId: ByteArray,
        fieldInfos: StoreFieldInfos,
        delegatePostingsFormatName: String,
        filtersByFieldName: Map<String, FuzzySet>,
        segmentSuffix: String = "",
    ) {
        val entries = filtersByFieldName.entries
            .map { (name, set) ->
                val info = fieldInfos.fieldInfo(name)
                    ?: throw IllegalArgumentException("Unknown field '$name' in FieldInfos")
                info.number to set
            }
            .sortedBy { it.first }
        writeNumbered(directory, segmentName, segmentId, delegatePostingsFormatName, entries, segmentSuffix)
    }

    private fun writeNumbered(
        directory: Directory,
        segmentName: String,
        segmentId: ByteArray,
        delegatePostingsFormatName: String,
        entries: List<Pair<Int, FuzzySet>>,
        segmentSuffix: String,
    ) {
        directory.createOutput(fileName(segmentName, segmentSuffix)).use { out ->
            CodecUtil.writeIndexHeader(out, BLOOM_CODEC_NAME, VERSION_CURRENT, segmentId, segmentSuffix)
            out.writeString(delegatePostingsFormatName)
            out.writeInt(entries.size)
            for ((fieldNumber, bloom) in entries) {
                out.writeInt(fieldNumber)
                bloom.serialize(out)
            }
            CodecUtil.writeFooter(out)
        }
    }

    /**
     * Reads and checksum-verifies `<segment>.blm`, resolving field numbers against [fieldInfos].
     */
    public fun read(
        directory: Directory,
        segmentName: String,
        segmentId: ByteArray,
        fieldInfos: FieldInfos,
        segmentSuffix: String = "",
    ): BloomFileData = readResolved(directory, segmentName, segmentId, segmentSuffix) { fieldNum ->
        fieldInfos.byNumber(fieldNum)?.name
            ?: throw CorruptIndexException("Unknown field number $fieldNum in BloomFilter file")
    }

    /**
     * Reads and checksum-verifies `<segment>.blm`, resolving field numbers against store
     * [StoreFieldInfos].
     */
    public fun read(
        directory: Directory,
        segmentName: String,
        segmentId: ByteArray,
        fieldInfos: StoreFieldInfos,
        segmentSuffix: String = "",
    ): BloomFileData = readResolved(directory, segmentName, segmentId, segmentSuffix) { fieldNum ->
        fieldInfos.fieldInfo(fieldNum)?.name
            ?: throw CorruptIndexException("Unknown field number $fieldNum in BloomFilter file")
    }

    private fun readResolved(
        directory: Directory,
        segmentName: String,
        segmentId: ByteArray,
        segmentSuffix: String,
        resolveFieldName: (Int) -> String,
    ): BloomFileData {
        directory.openChecksumInput(fileName(segmentName, segmentSuffix)).use { input ->
            CodecUtil.checkIndexHeader(
                input = input,
                codec = BLOOM_CODEC_NAME,
                minVersion = VERSION_START,
                maxVersion = VERSION_CURRENT,
                expectedId = segmentId,
                expectedSuffix = segmentSuffix,
            )
            val delegateName = input.readString()
            val numBlooms = input.readInt()
            val byNumber = LinkedHashMap<Int, FuzzySet>(numBlooms)
            val byName = LinkedHashMap<String, FuzzySet>(numBlooms)
            for (i in 0 until numBlooms) {
                val fieldNum = input.readInt()
                val bloom = FuzzySet.deserialize(input)
                byNumber[fieldNum] = bloom
                byName[resolveFieldName(fieldNum)] = bloom
            }
            CodecUtil.checkFooter(input)
            return BloomFileData(delegateName, byNumber, byName)
        }
    }

    /**
     * Builds compacted, non-saturated [FuzzySet] filters for every indexed field in [reader]
     * selected by [factory].
     */
    public fun buildFromLeafReader(
        reader: LeafReader,
        factory: BloomFilterFactory = DefaultBloomFilterFactory(),
    ): Map<String, FuzzySet> {
        val result = LinkedHashMap<String, FuzzySet>()
        val maxDoc = reader.maxDoc
        for (info in reader.fieldInfos) {
            val initial = factory.getSetForField(maxDoc, info) ?: continue
            val terms = reader.terms(info.name) ?: continue
            val te = terms.iterator()
            var hasTerms = false
            while (te.next() != null) {
                hasTerms = true
                initial.addValue(BytesRef(te.termBytes()))
            }
            if (!hasTerms) continue
            val compacted = factory.downsize(info, initial) ?: initial
            if (!factory.isSaturated(compacted, info)) {
                result[info.name] = compacted
            }
        }
        return result
    }
}

/**
 * [Terms] wrapper that returns a lazy [TermsEnum] whose `seekExact` calls short-circuit to `false`
 * via [filter] before opening [delegate]'s underlying term dictionary iterator.
 */
public class BloomFilteredTerms(
    private val delegate: Terms,
    /** Bloom filter consulted during `seekExact` lookups. */
    public val filter: FuzzySet,
) : Terms() {

    override fun size(): Long = delegate.size()

    override fun docCount(): Int = delegate.docCount()

    override fun sumTotalTermFreq(): Long = delegate.sumTotalTermFreq()

    override fun hasFreqs(): Boolean = delegate.hasFreqs()

    override fun hasPositions(): Boolean = delegate.hasPositions()

    override fun hasOffsets(): Boolean = delegate.hasOffsets()

    override fun hasPayloads(): Boolean = delegate.hasPayloads()

    override fun iterator(): TermsEnum = BloomFilteredTermsEnum(delegate, filter)

    private class BloomFilteredTermsEnum(
        private val delegateTerms: Terms,
        private val filter: FuzzySet,
    ) : TermsEnum() {
        private var delegateEnum: TermsEnum? = null

        private fun delegate(): TermsEnum =
            delegateEnum ?: delegateTerms.iterator().also { delegateEnum = it }

        override fun next(): String? = delegate().next()

        override fun seekExact(term: String): Boolean {
            if (filter.contains(term) == FuzzySet.ContainsResult.NO) {
                return false
            }
            return delegate().seekExact(term)
        }

        override fun seekCeil(term: String): SeekStatus = delegate().seekCeil(term)

        override fun term(): String = delegate().term()

        override fun termBytes(): ByteArray = delegate().termBytes()

        override fun docFreq(): Int = delegate().docFreq()

        override fun totalTermFreq(): Long = delegate().totalTermFreq()

        override fun postings(flags: Int): PostingsEnum = delegate().postings(flags)

        override fun impacts(flags: Int): ImpactsEnum = delegate().impacts(flags)
    }
}

/**
 * [FilterLeafReader] decorator wrapping fields present in [filtersByFieldName] with
 * [BloomFilteredTerms] so absent primary-key lookups avoid touching the underlying term dictionary.
 */
public class BloomFilteredLeafReader(
    delegate: LeafReader,
    private val filtersByFieldName: Map<String, FuzzySet>,
) : FilterLeafReader(delegate) {

    override fun terms(field: String): Terms? {
        val inner = delegate.terms(field) ?: return null
        val filter = filtersByFieldName[field] ?: return inner
        return BloomFilteredTerms(inner, filter)
    }
}
