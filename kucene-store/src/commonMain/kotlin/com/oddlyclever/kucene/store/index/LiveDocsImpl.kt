package com.oddlyclever.kucene.store.index

/**
 * [Bits] view over live (non-deleted) documents in a segment, exposing iteration over live and
 * deleted doc IDs as well as bitset masking, matching Apache Lucene 10.6's
 * `org.apache.lucene.util.LiveDocs`.
 */
public interface LiveDocs : Bits {
    /** Returns a [DocIdSetIterator] over all live document IDs in ascending order. */
    public fun liveDocsIterator(): DocIdSetIterator

    /** Returns a [DocIdSetIterator] over all deleted document IDs in ascending order. */
    public fun deletedDocsIterator(): DocIdSetIterator

    /** Returns the number of deleted documents in `[0, length)`. */
    public fun deletedCount(): Int

    /**
     * Clears any set bit at index `i` in [bitSet] when document `offset + i` is deleted.
     *
     * @throws IllegalArgumentException if any set bit `i` in [bitSet] satisfies `offset + i >= length`.
     */
    override fun applyMask(bitSet: FixedBitSet, offset: Int) {
        val len = minOf(bitSet.length, length - offset)
        var i = if (bitSet.length > 0) bitSet.nextSetBit(0) else -1
        while (i != -1 && i < len) {
            if (!get(offset + i)) {
                bitSet.clear(i)
            }
            i = if (i + 1 < len) bitSet.nextSetBit(i + 1) else -1
        }
        val bound = maxOf(0, len)
        if (bound < bitSet.length && bitSet.nextSetBit(bound) != -1) {
            throw IllegalArgumentException("Some bits are set beyond the end of live docs")
        }
    }
}

/**
 * [LiveDocs] implementation optimized for dense deletions backed by a [FixedBitSet] where set bits
 * represent live documents, matching Lucene 10.6's `DenseLiveDocs`.
 */
public class DenseLiveDocs private constructor(
    private val liveDocs: FixedBitSet,
    private val maxDoc: Int,
    private val deletedCountValue: Int,
) : LiveDocs {
    init {
        require(liveDocs.length >= maxDoc) {
            "liveDocs bitset length (${liveDocs.length}) must be >= maxDoc ($maxDoc)"
        }
    }

    /** Builder for [DenseLiveDocs] with optional precomputed [withDeletedCount]. */
    public class Builder internal constructor(
        private val liveDocs: FixedBitSet,
        private val maxDoc: Int,
    ) {
        private var deletedCount: Int? = null

        /** Supplies a precomputed deleted document count to avoid calling `cardinality()`. */
        public fun withDeletedCount(deletedCount: Int): Builder {
            this.deletedCount = deletedCount
            return this
        }

        /**
         * Builds the immutable [DenseLiveDocs] instance.
         *
         * @throws IllegalArgumentException if the deleted count is outside `[0, maxDoc]` or
         * disagrees with `maxDoc - liveDocs.cardinality()`.
         */
        public fun build(): DenseLiveDocs {
            require(maxDoc >= 0) { "maxDoc must be >= 0 (got $maxDoc)" }
            require(liveDocs.length >= maxDoc) {
                "liveDocs bitset length (${liveDocs.length}) must be >= maxDoc ($maxDoc)"
            }
            val liveCard = countSetUpTo(liveDocs, maxDoc)
            val count = deletedCount ?: (maxDoc - liveCard)
            require(count in 0..maxDoc) {
                "deletedCount=$count is outside valid range [0, $maxDoc]"
            }
            require(count == maxDoc - liveCard) {
                "deletedCount=$count does not match maxDoc - liveDocs.cardinality()=${maxDoc - liveCard}"
            }
            return DenseLiveDocs(liveDocs, maxDoc, count)
        }
    }

    override val length: Int get() = maxDoc

    override fun get(index: Int): Boolean = liveDocs.get(index)

    override fun applyMask(bitSet: FixedBitSet, offset: Int) {
        val len = minOf(bitSet.length, maxDoc - offset)
        var i = if (len > 0) bitSet.nextSetBit(0) else -1
        while (i != -1 && i < len) {
            if (!liveDocs.get(offset + i)) {
                bitSet.clear(i)
            }
            i = if (i + 1 < len) bitSet.nextSetBit(i + 1) else -1
        }
        val bound = maxOf(0, len)
        if (bound < bitSet.length && bitSet.nextSetBit(bound) != -1) {
            throw IllegalArgumentException("Some bits are set beyond the end of live docs")
        }
    }

    override fun liveDocsIterator(): DocIdSetIterator {
        val liveCount = (maxDoc - deletedCountValue).toLong()
        return if (liveDocs.length == maxDoc) {
            BitSetIterator(liveDocs, liveCount)
        } else {
            BoundedDocIdSetIterator(maxDoc, liveCount) { liveDocs.get(it) }
        }
    }

    override fun deletedDocsIterator(): DocIdSetIterator =
        BoundedDocIdSetIterator(maxDoc, deletedCountValue.toLong()) { !liveDocs.get(it) }

    override fun deletedCount(): Int = deletedCountValue

    override fun toString(): String =
        "DenseLiveDocs(maxDoc=$maxDoc, deleted=$deletedCountValue)"

    public companion object {
        /** Creates a [Builder] for constructing [DenseLiveDocs] over [maxDoc] documents. */
        public fun builder(liveDocs: FixedBitSet, maxDoc: Int): Builder = Builder(liveDocs, maxDoc)

        private fun countSetUpTo(bitSet: FixedBitSet, maxDoc: Int): Int {
            if (maxDoc == 0) return 0
            if (bitSet.length == maxDoc) return bitSet.cardinality()
            var count = 0
            var i = bitSet.nextSetBit(0)
            while (i != -1 && i < maxDoc) {
                count++
                i = if (i + 1 < maxDoc) bitSet.nextSetBit(i + 1) else -1
            }
            return count
        }
    }
}

/**
 * [LiveDocs] implementation optimized for sparse deletions backed by a [SparseFixedBitSet] where
 * set bits represent deleted documents, matching Lucene 10.6's `SparseLiveDocs`.
 */
public class SparseLiveDocs private constructor(
    private val deletedDocs: SparseFixedBitSet,
    private val maxDoc: Int,
    private val deletedCountValue: Int,
) : LiveDocs {
    init {
        require(deletedDocs.length >= maxDoc) {
            "deletedDocs bitset length (${deletedDocs.length}) must be >= maxDoc ($maxDoc)"
        }
    }

    /** Builder for [SparseLiveDocs] with optional precomputed [withDeletedCount]. */
    public class Builder internal constructor(
        private val deletedDocs: SparseFixedBitSet,
        private val maxDoc: Int,
    ) {
        private var deletedCount: Int? = null

        /** Supplies a precomputed deleted document count to avoid calling `cardinality()`. */
        public fun withDeletedCount(deletedCount: Int): Builder {
            this.deletedCount = deletedCount
            return this
        }

        /**
         * Builds the immutable [SparseLiveDocs] instance.
         *
         * @throws IllegalArgumentException if the deleted count is outside `[0, maxDoc]` or
         * disagrees with `deletedDocs.cardinality()`.
         */
        public fun build(): SparseLiveDocs {
            require(maxDoc >= 0) { "maxDoc must be >= 0 (got $maxDoc)" }
            require(deletedDocs.length >= maxDoc) {
                "deletedDocs bitset length (${deletedDocs.length}) must be >= maxDoc ($maxDoc)"
            }
            val actualCard = countSetUpTo(deletedDocs, maxDoc)
            val count = deletedCount ?: actualCard
            require(count in 0..maxDoc) {
                "deletedCount=$count is outside valid range [0, $maxDoc]"
            }
            require(count == actualCard) {
                "deletedCount=$count does not match deletedDocs.cardinality()=$actualCard"
            }
            return SparseLiveDocs(deletedDocs, maxDoc, count)
        }
    }

    override val length: Int get() = maxDoc

    override fun get(index: Int): Boolean = !deletedDocs.get(index)

    override fun applyMask(bitSet: FixedBitSet, offset: Int) {
        val len = minOf(bitSet.length, maxDoc - offset)
        var i = if (len > 0) bitSet.nextSetBit(0) else -1
        while (i != -1 && i < len) {
            if (deletedDocs.get(offset + i)) {
                bitSet.clear(i)
            }
            i = if (i + 1 < len) bitSet.nextSetBit(i + 1) else -1
        }
        val bound = maxOf(0, len)
        if (bound < bitSet.length && bitSet.nextSetBit(bound) != -1) {
            throw IllegalArgumentException("Some bits are set beyond the end of live docs")
        }
    }

    override fun liveDocsIterator(): DocIdSetIterator =
        BoundedDocIdSetIterator(maxDoc, (maxDoc - deletedCountValue).toLong()) { !deletedDocs.get(it) }

    override fun deletedDocsIterator(): DocIdSetIterator =
        if (deletedDocs.length == maxDoc) {
            BitSetIterator(deletedDocs, deletedCountValue.toLong())
        } else {
            BoundedDocIdSetIterator(maxDoc, deletedCountValue.toLong()) { deletedDocs.get(it) }
        }

    override fun deletedCount(): Int = deletedCountValue

    override fun toString(): String =
        "SparseLiveDocs(maxDoc=$maxDoc, deleted=$deletedCountValue)"

    public companion object {
        /** Creates a [Builder] for constructing [SparseLiveDocs] over [maxDoc] documents. */
        public fun builder(deletedDocs: SparseFixedBitSet, maxDoc: Int): Builder = Builder(deletedDocs, maxDoc)

        private fun countSetUpTo(bitSet: SparseFixedBitSet, maxDoc: Int): Int {
            if (maxDoc == 0) return 0
            if (bitSet.length == maxDoc) return bitSet.cardinality()
            var count = 0
            var i = bitSet.nextSetBit(0)
            while (i != -1 && i < maxDoc) {
                count++
                i = if (i + 1 < maxDoc) bitSet.nextSetBit(i + 1) else -1
            }
            return count
        }
    }
}

private class BoundedDocIdSetIterator(
    private val maxDoc: Int,
    private val costValue: Long,
    private val predicate: (Int) -> Boolean,
) : DocIdSetIterator() {
    private var doc: Int = -1

    override fun docID(): Int = doc

    override fun nextDoc(): Int = if (doc == NO_MORE_DOCS) NO_MORE_DOCS else advance(doc + 1)

    override fun advance(target: Int): Int {
        var cur = maxOf(target, 0)
        while (cur < maxDoc) {
            if (predicate(cur)) {
                doc = cur
                return cur
            }
            cur++
        }
        doc = NO_MORE_DOCS
        return NO_MORE_DOCS
    }

    override fun cost(): Long = costValue
}
