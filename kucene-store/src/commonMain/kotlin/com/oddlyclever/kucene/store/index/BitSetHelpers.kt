package com.oddlyclever.kucene.store.index

/**
 * Immutable view over a [LongArray]-backed [FixedBitSet], matching Apache Lucene 10.6's
 * `org.apache.lucene.util.FixedBits`.
 */
public class FixedBits(
    bits: LongArray,
    length: Int,
) : Bits {
    private val bitSet: FixedBitSet = FixedBitSet(bits, length)

    override fun get(index: Int): Boolean = bitSet.get(index)

    override val length: Int
        get() = bitSet.length

    /**
     * Clears bits in [target] that are unset in this bitset starting at [offset].
     *
     * @throws IllegalArgumentException if [target] has set bits beyond `length - offset`.
     */
    override fun applyMask(bitSet: FixedBitSet, offset: Int) {
        val len = minOf(bitSet.length, this.bitSet.length - offset)
        if (len > 0) {
            for (i in 0 until len) {
                if (!this.bitSet.get(offset + i)) {
                    bitSet.clear(i)
                }
            }
        }
        if (len < bitSet.length) {
            val stray = bitSet.nextSetBit(maxOf(0, len))
            require(stray < 0) { "Some bits are set beyond the end of live docs" }
        }
    }
}

/**
 * [DocIdSetIterator] backed by a [FixedBitSet] whose logical document IDs start at [docBase]
 * (a multiple of 64), matching Apache Lucene 10.6's `org.apache.lucene.util.DocBaseBitSetIterator`.
 */
public class DocBaseBitSetIterator(
    private val bits: FixedBitSet,
    private val costValue: Long,
    private val docBase: Int,
) : DocIdSetIterator() {
    init {
        require(costValue >= 0L) { "cost must be >= 0, got $costValue" }
        require((docBase and 63) == 0) { "docBase need to be a multiple of 64, got $docBase" }
    }

    private val length: Int = bits.length + docBase
    private var doc: Int = -1

    /** Returns the underlying offset-relative [FixedBitSet]. */
    public fun getBitSet(): FixedBitSet = bits

    /** Returns the 64-aligned base document ID added to bit indices in [getBitSet]. */
    public fun getDocBase(): Int = docBase

    override fun docID(): Int = doc

    override fun nextDoc(): Int = advance(doc + 1)

    override fun advance(target: Int): Int {
        if (target >= length) {
            doc = NO_MORE_DOCS
            return NO_MORE_DOCS
        }
        val next = bits.nextSetBit(maxOf(0, target - docBase))
        doc = if (next < 0) NO_MORE_DOCS else next + docBase
        return doc
    }

    override fun cost(): Long = costValue

    /** Copies set bits strictly below [upTo] from the current position into [bitSet] shifted by [offset]. */
    override fun intoBitSet(upTo: Int, bitSet: FixedBitSet, offset: Int) {
        while (doc != NO_MORE_DOCS && doc < upTo) {
            bitSet.set(doc - offset)
            nextDoc()
        }
    }
}
