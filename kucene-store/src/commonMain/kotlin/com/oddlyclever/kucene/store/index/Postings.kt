package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.IOBooleanSupplier
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton

/**
 * Forward cursor over sorted non-negative document IDs, ending with [NO_MORE_DOCS].
 */
public abstract class DocIdSetIterator {
    /** Current document ID, `-1` before the first call to [nextDoc]/[advance], or [NO_MORE_DOCS]. */
    public abstract fun docID(): Int

    /** Advances to the next document ID, returning [NO_MORE_DOCS] when exhausted. */
    public abstract fun nextDoc(): Int

    /** Advances to the first document ID `>= target`, returning [NO_MORE_DOCS] when exhausted. */
    public abstract fun advance(target: Int): Int

    /** Estimated number of documents remaining or in this iterator. */
    public abstract fun cost(): Long

    /**
     * Linear fallback for [advance] that repeatedly calls [nextDoc] until reaching `target` or
     * [NO_MORE_DOCS], matching Lucene's `DocIdSetIterator.slowAdvance`.
     */
    protected fun slowAdvance(target: Int): Int {
        var doc: Int
        do {
            doc = nextDoc()
        } while (doc < target)
        return doc
    }

    /**
     * Loads matching document IDs from [docID] up to (excluding) [upTo] into [bitSet] at bit index
     * `doc - offset`, leaving this iterator positioned at the first doc `>= upTo`, matching
     * Lucene's `DocIdSetIterator.intoBitSet`.
     */
    public open fun intoBitSet(upTo: Int, bitSet: FixedBitSet, offset: Int) {
        var doc = docID()
        while (doc < upTo) {
            bitSet.set(doc - offset)
            doc = nextDoc()
        }
    }

    /**
     * Copies up to `docs.size` matching document IDs strictly below [upTo] into [docs], starting at
     * [docID], and returns the count written, matching Lucene's `DocIdSetIterator.intoArray`.
     */
    public open fun intoArray(upTo: Int, docs: IntArray): Int {
        var size = 0
        var doc = docID()
        while (doc < upTo && size < docs.size) {
            docs[size++] = doc
            doc = nextDoc()
        }
        return size
    }

    /**
     * Returns an upper bound `> docID()` whose entire range `[docID(), docIDRunEnd())` matches this
     * iterator, matching Lucene's `DocIdSetIterator.docIDRunEnd`.
     */
    public open fun docIDRunEnd(): Int = docID() + 1

    public companion object {
        /** Sentinel returned once an iterator is exhausted. */
        public const val NO_MORE_DOCS: Int = Int.MAX_VALUE

        /** Returns a [DocIdSetIterator] containing no documents, matching Lucene's `DocIdSetIterator.empty()`. */
        public fun empty(): DocIdSetIterator = object : DocIdSetIterator() {
            private var exhausted: Boolean = false
            override fun docID(): Int = if (exhausted) NO_MORE_DOCS else -1
            override fun nextDoc(): Int {
                exhausted = true
                return NO_MORE_DOCS
            }
            override fun advance(target: Int): Int {
                exhausted = true
                return NO_MORE_DOCS
            }
            override fun cost(): Long = 0L
        }

        /**
         * Returns a [DocIdSetIterator] iterating all document IDs in `0 until maxDoc`, matching
         * Lucene's `DocIdSetIterator.all(int maxDoc)`.
         */
        public fun all(maxDoc: Int): DocIdSetIterator {
            require(maxDoc >= 0) { "maxDoc must be >= 0 (got: $maxDoc)" }
            return rangeImpl(0, maxDoc)
        }

        /**
         * Returns a [DocIdSetIterator] iterating `[minDoc, maxDoc)`, matching Lucene's
         * `DocIdSetIterator.range(int minDoc, int maxDoc)`.
         */
        public fun range(minDoc: Int, maxDoc: Int): DocIdSetIterator {
            require(minDoc >= 0) { "minDoc must be >= 0 (got: $minDoc)" }
            require(minDoc < maxDoc) { "minDoc must be < maxDoc (got: minDoc=$minDoc, maxDoc=$maxDoc)" }
            return rangeImpl(minDoc, maxDoc)
        }

        private fun rangeImpl(minDoc: Int, maxDoc: Int): DocIdSetIterator =
            object : DocIdSetIterator() {
                private var doc: Int = -1

                override fun docID(): Int = doc

                override fun nextDoc(): Int = advance(if (doc == -1) minDoc else doc + 1)

                override fun advance(target: Int): Int {
                    if (doc == NO_MORE_DOCS) return NO_MORE_DOCS
                    val candidate = if (target < minDoc) minDoc else target
                    doc = if (candidate >= maxDoc) NO_MORE_DOCS else candidate
                    return doc
                }

                override fun cost(): Long = (maxDoc - minDoc).toLong()

                override fun docIDRunEnd(): Int = if (doc in minDoc until maxDoc) maxDoc else doc + 1
            }
    }
}

/**
 * Convenience base class for [DocIdSetIterator] implementations tracking the current [doc] field
 * initialized to `-1`, matching Apache Lucene's `org.apache.lucene.search.AbstractDocIdSetIterator`.
 */
public abstract class AbstractDocIdSetIterator protected constructor() : DocIdSetIterator() {
    /** Current document ID (`-1` before positioning or [NO_MORE_DOCS] once exhausted). */
    protected var doc: Int = -1

    final override fun docID(): Int = doc
}

/**
 * Cursor over postings for a term, exposing document frequencies, positions, and optional offsets.
 */
public abstract class PostingsEnum : DocIdSetIterator() {
    /** Term frequency in the current document (`>= 1` when frequencies are indexed). */
    public abstract fun freq(): Int

    /** Advances to and returns the next position in the current document, or `-1` if unavailable. */
    public abstract fun nextPosition(): Int

    /** Start character offset for the current position, or `-1` if offsets are not indexed. */
    public abstract fun startOffset(): Int

    /** End character offset for the current position, or `-1` if offsets are not indexed. */
    public abstract fun endOffset(): Int

    /**
     * Payload of the position last returned by [nextPosition], or `null` when it has none or the field
     * stores no payloads. Readers that do not decode payloads return `null`.
     */
    public open fun payload(): ByteArray? = null

    public companion object {
        /** Whether [flags] request [feature], like Lucene's `PostingsEnum.featureRequested`. */
        public fun featureRequested(flags: Int, feature: Short): Boolean = (flags and feature.toInt()) == feature.toInt()

        /** Only document IDs are required. */
        public const val NONE: Int = 0

        /** Document IDs and term frequencies are required. */
        public const val FREQS: Int = 1 shl 3

        /** Document IDs, frequencies, and token positions are required. */
        public const val POSITIONS: Int = FREQS or (1 shl 4)

        /** Document IDs, frequencies, positions, and character offsets are required. */
        public const val OFFSETS: Int = POSITIONS or (1 shl 5)

        /** All available postings data is requested. */
        public const val ALL: Int = OFFSETS
    }
}

/**
 * Competitive `(freq, norm)` upper-bound pair for a block of postings, matching Lucene's `Impact`.
 * Within a block, no document has both higher [freq] and shorter field length (smaller unsigned
 * [norm] byte) than every pair listed.
 */
public data class Impact(
    public val freq: Int,
    public val norm: Long,
)

/**
 * Per-block score impact bounds ending at inclusive document ID [docIdUpTo].
 */
public data class BlockImpacts(
    public val docIdUpTo: Int,
    public val impacts: List<Impact>,
)

/**
 * [PostingsEnum] extended with shallow block advancing and per-block competitive `(freq, norm)`
 * impacts for dynamic top-k pruning (Block-Max WAND / MaxScore).
 */
public abstract class ImpactsEnum : PostingsEnum(), ImpactsSource {
    /**
     * Shallow-advances to the block containing [target] without decoding the block's postings,
     * returning the inclusive upper document ID bound (`>= target`, or [NO_MORE_DOCS]) for which
     * [blockImpacts] applies. Calls must pass non-decreasing [target] values.
     */
    abstract override fun advanceShallow(target: Int): Int

    /**
     * Returns competitive `(freq, norm)` pairs valid for documents up to the bound returned by the
     * most recent [advanceShallow] call.
     */
    public abstract fun blockImpacts(): List<Impact>

    override fun getImpacts(): Impacts = object : Impacts() {
        override fun numLevels(): Int = 1
        override fun getDocIdUpTo(level: Int): Int = NO_MORE_DOCS
        override fun getImpacts(level: Int): List<Impact> = blockImpacts()
    }
}

/** Result of [TermsEnum.seekCeil]. */
public enum class SeekStatus {
    /** Exact term was found. */
    FOUND,

    /** Exact term was not found; positioned on the next lexicographically greater term. */
    NOT_FOUND,

    /** Target is greater than all terms in this field. */
    END,
}

/**
 * Lexicographical cursor over indexed terms for a single field.
 */
public abstract class TermsEnum {
    /** Advances to the next term, or `null` when exhausted. */
    public abstract fun next(): String?

    /** Seeks to [term], returning `true` if an exact match exists. */
    public open fun seekExact(term: String): Boolean = seekCeil(term) == SeekStatus.FOUND

    /** Seeks to [term] or the closest greater term, returning [SeekStatus]. */
    public abstract fun seekCeil(term: String): SeekStatus

    /** Current term text (valid only when positioned). */
    public abstract fun term(): String

    /**
     * Current term as its raw indexed bytes (valid only when positioned). Terms need not be valid UTF-8
     * (numeric and binary terms are not), so code that copies terms, such as a merge, reads them here.
     * The default encodes [term], which is exact only for UTF-8 terms.
     */
    public open fun termBytes(): ByteArray = term().encodeToByteArray()

    /** Number of documents containing the current term. */
    public abstract fun docFreq(): Int

    /** Total occurrences of the current term across the segment, or `-1` if unknown. */
    public abstract fun totalTermFreq(): Long

    /** Opens a [PostingsEnum] over documents matching the current term with the requested [flags]. */
    public abstract fun postings(flags: Int = PostingsEnum.FREQS): PostingsEnum

    /**
     * Opens an [ImpactsEnum] exposing per-block competitive impacts for the current term.
     *
     * The default implementation wraps [postings] with a single unbounded block covering up to
     * [DocIdSetIterator.NO_MORE_DOCS].
     */
    public open fun impacts(flags: Int = PostingsEnum.FREQS): ImpactsEnum = DefaultImpactsEnum(postings(flags))

    /** Ordinal of the current term, like Lucene's `TermsEnum.ord`; throws [UnsupportedOperationException] where unsupported. */
    public open fun ord(): Long = throw UnsupportedOperationException()

    /** Seeks to ordinal [ord], like Lucene's `TermsEnum.seekExact(long)`; throws [UnsupportedOperationException] where unsupported. */
    public open fun seekExact(ord: Long): Unit = throw UnsupportedOperationException()

    /** A snapshot of the current term's position, to seek back with [seekExact], like Lucene's `TermsEnum.termState`. */
    public open fun termState(): TermState = DefaultTermState(term())

    /** Seeks to [term] using a [state] from [termState], like Lucene's `TermsEnum.seekExact(BytesRef, TermState)`. */
    public open fun seekExact(term: String, state: TermState) {
        if (!seekExact(term)) throw IllegalArgumentException("term '$term' does not exist")
    }

    /** An exact seek to [term], deferred until the supplier is called, like Lucene's `TermsEnum.prepareSeekExact`. */
    public open fun prepareSeekExact(term: String): IOBooleanSupplier = IOBooleanSupplier { seekExact(term) }

    /** Whether [seekExact] should be preferred over [seekCeil], like Lucene's `TermsEnum.preferSeekExact`; `false` by default. */
    public open fun preferSeekExact(): Boolean = false

    private class DefaultTermState(private var text: String) : TermState() {
        override fun copyFrom(other: TermState) {
            if (other is DefaultTermState) text = other.text
        }

        override fun clone(): TermState = DefaultTermState(text)
    }

    public companion object {
        /** An enum with no terms, like Lucene's `TermsEnum.EMPTY`. */
        public val EMPTY: TermsEnum = object : TermsEnum() {
            override fun next(): String? = null
            override fun seekCeil(term: String): SeekStatus = SeekStatus.END
            override fun term(): String = throw IllegalStateException("this method should never be called")
            override fun docFreq(): Int = throw IllegalStateException("this method should never be called")
            override fun totalTermFreq(): Long = throw IllegalStateException("this method should never be called")
            override fun postings(flags: Int): PostingsEnum = throw IllegalStateException("this method should never be called")
        }
    }
}

private class DefaultImpactsEnum(private val delegate: PostingsEnum) : ImpactsEnum() {
    override fun docID(): Int = delegate.docID()
    override fun nextDoc(): Int = delegate.nextDoc()
    override fun advance(target: Int): Int = delegate.advance(target)
    override fun cost(): Long = delegate.cost()
    override fun freq(): Int = delegate.freq()
    override fun nextPosition(): Int = delegate.nextPosition()
    override fun startOffset(): Int = delegate.startOffset()
    override fun endOffset(): Int = delegate.endOffset()
    override fun advanceShallow(target: Int): Int = NO_MORE_DOCS
    override fun blockImpacts(): List<Impact> = DEFAULT_IMPACTS

    companion object {
        private val DEFAULT_IMPACTS = listOf(Impact(Int.MAX_VALUE, 1L))
    }
}

/**
 * Term dictionary for a single indexed field in a [LeafReader].
 */
public abstract class Terms {
    /** Number of unique terms in this field, or `-1` if unknown. */
    public abstract fun size(): Long

    /** Number of documents containing at least one term in this field, or `-1` if unknown. */
    public abstract fun docCount(): Int

    /** Sum of term frequencies across all documents for this field, or `-1` if unknown. */
    public abstract fun sumTotalTermFreq(): Long

    /**
     * Sum of [TermsEnum.docFreq] over every term of the field, like Lucene's `Terms.getSumDocFreq`. The default
     * walks the terms; readers that store the sum override it.
     */
    public open fun sumDocFreq(): Long {
        val te = iterator()
        var sum = 0L
        while (te.next() != null) sum += te.docFreq()
        return sum
    }

    /** Returns a fresh [TermsEnum] positioned before the first term. */
    public abstract fun iterator(): TermsEnum

    /** Returns `true` if documents in this field store per-document term frequencies. */
    public open fun hasFreqs(): Boolean = true

    /** Returns `true` if documents in this field store token positions. */
    public open fun hasPositions(): Boolean = false

    /** Returns `true` if documents in this field store token character offsets. */
    public open fun hasOffsets(): Boolean = false

    /** Returns `true` if documents in this field store per-position payloads. */
    public open fun hasPayloads(): Boolean = false

    /** The smallest term of the field in byte order, or `null` when it has none, like Lucene's `Terms.getMin`. */
    public open fun getMin(): ByteArray? = iterator().let { if (it.next() == null) null else it.termBytes() }

    /** The largest term of the field in byte order, or `null` when it has none, like Lucene's `Terms.getMax`. */
    public open fun getMax(): ByteArray? {
        val te = iterator()
        var last: ByteArray? = null
        while (te.next() != null) last = te.termBytes()
        return last
    }

    /**
     * Terms accepted by [compiled], starting after [startTerm] when given, like Lucene's `Terms.intersect`. Only
     * [CompiledAutomaton.AUTOMATON_TYPE.NORMAL] automata are accepted, as in Lucene.
     */
    public fun intersect(compiled: CompiledAutomaton): TermsEnum = intersect(compiled, null as String?)

    /** As [intersect], enumerating only terms after [startTerm] when it is given. */
    public open fun intersect(compiled: CompiledAutomaton, startTerm: String?): TermsEnum {
        require(compiled.type == CompiledAutomaton.AUTOMATON_TYPE.NORMAL) { "please use CompiledAutomaton.getTermsEnum instead" }
        val te = iterator()
        return if (startTerm == null) AutomatonTermsEnum(te, compiled) else object : FilteredTermsEnum(AutomatonTermsEnum(te, compiled), startWithSeek = false) {
            override fun accept(term: String): AcceptStatus =
                if (compareUtf8(term, startTerm) <= 0) AcceptStatus.NO else AcceptStatus.YES
        }
    }

    /** Implementation-specific statistics, like Lucene's `Terms.getStats`; a summary string by default. */
    public open fun getStats(): Any = "impl=${this::class.simpleName},size=${size()},docCount=${docCount()},sumTotalTermFreq=${sumTotalTermFreq()},sumDocFreq=${sumDocFreq()}"

    public companion object {
        /** The [Terms] of [field] in [reader], or an empty one when the field has none, like Lucene's `Terms.getTerms`. */
        public fun getTerms(reader: LeafReader, field: String): Terms = reader.terms(field) ?: EMPTY

        /** A field with no terms, like Lucene's `Terms.EMPTY`. */
        public val EMPTY: Terms = object : Terms() {
            override fun size(): Long = 0
            override fun docCount(): Int = 0
            override fun sumTotalTermFreq(): Long = 0
            override fun sumDocFreq(): Long = 0
            override fun iterator(): TermsEnum = TermsEnum.EMPTY
        }
    }
}

private fun compareUtf8(a: String, b: String): Int = compareUnsignedBytes(a.encodeToByteArray(), b.encodeToByteArray())

/**
 * Per-document 64-bit integer values (including encoded BM25 length norms).
 */
public abstract class NumericDocValues : DocIdSetIterator() {
    /**
     * Advances to [target], returning `true` if [target] has a value (`docID() == target`).
     */
    public abstract fun advanceExact(target: Int): Boolean

    /** Numeric value at the current [docID]. */
    public abstract fun longValue(): Long

    /**
     * Sets bit `doc - offset` in [bitSet] for each document in `[fromDoc, toDoc)` whose value lies in
     * `[minValue, maxValue]`, like Lucene's `NumericDocValues.rangeIntoBitSet`.
     */
    public open fun rangeIntoBitSet(fromDoc: Int, toDoc: Int, minValue: Long, maxValue: Long, bitSet: FixedBitSet, offset: Int) {
        for (d in fromDoc until toDoc) {
            if (advanceExact(d)) {
                val v = longValue()
                if (v in minValue..maxValue) bitSet.set(d - offset)
            }
        }
    }
}

/**
 * Per-document single value ordered by document ID, like Lucene's `SortedDocValues`: each document holds an
 * ordinal into the segment's sorted dictionary of distinct values (ADR-0005).
 */
public abstract class SortedDocValues : DocIdSetIterator() {
    /**
     * Advances to [target], returning `true` if [target] has a value (`docID() == target`).
     */
    public abstract fun advanceExact(target: Int): Boolean

    /** The ordinal of the current document's value, like Lucene's `SortedDocValues.ordValue`. */
    public abstract fun ordValue(): Int

    /** The UTF-8 bytes of the value with ordinal [ord], like Lucene's `SortedDocValues.lookupOrd`. */
    public abstract fun lookupOrd(ord: Int): ByteArray

    /** The number of distinct values, like Lucene's `SortedDocValues.getValueCount`. */
    public abstract fun getValueCount(): Int

    /** The current document's value as a string: [lookupOrd] of [ordValue], decoded. */
    public open fun stringValue(): String = lookupOrd(ordValue()).decodeToString()

    /**
     * The ordinal of [key], or `-insertionPoint - 1` when it is absent, like Lucene's `SortedDocValues.lookupTerm`.
     */
    public open fun lookupTerm(key: ByteArray): Int = binarySearchOrds(key, getValueCount(), ::lookupOrd)

    /** The dictionary as a [TermsEnum], in ordinal order, like Lucene's `SortedDocValues.termsEnum`. */
    public open fun termsEnum(): TermsEnum = OrdinalTermsEnum(getValueCount(), ::lookupOrd)

    /** The dictionary's terms accepted by [automaton], like Lucene's `SortedDocValues.intersect`. */
    public open fun intersect(automaton: CompiledAutomaton): TermsEnum = intersectTerms(termsEnum(), automaton)

    /**
     * Sets bit `doc - offset` in [bitSet] for each document in `[fromDoc, toDoc)` whose ordinal lies in
     * `[minOrd, maxOrd]`, like Lucene's `SortedDocValues.ordinalRangeIntoBitSet`.
     */
    public open fun ordinalRangeIntoBitSet(fromDoc: Int, toDoc: Int, minOrd: Long, maxOrd: Long, bitSet: FixedBitSet, offset: Int) {
        var doc = if (docID() >= fromDoc) docID() else advance(fromDoc)
        while (doc < toDoc) {
            val ord = ordValue().toLong()
            if (ord in minOrd..maxOrd) bitSet.set(doc - offset)
            doc = nextDoc()
        }
    }
}

/**
 * Per-document opaque byte array ordered by document ID, matching Lucene's `BinaryDocValues`.
 */
public abstract class BinaryDocValues : DocIdSetIterator() {
    /**
     * Advances to [target], returning `true` if [target] has a value (`docID() == target`).
     */
    public abstract fun advanceExact(target: Int): Boolean

    /** Byte array value at the current [docID]. */
    public abstract fun binaryValue(): ByteArray

    /**
     * Fills `values[valuesOffset + i]` with a copy of the value of `docs[docsOffset + i]`, or `null` when it has
     * none, for `i` below [size], like Lucene's `BinaryDocValues.binaryValues`. [docs] must be ascending.
     */
    public open fun binaryValues(size: Int, docs: IntArray, values: Array<ByteArray?>, docsOffset: Int = 0, valuesOffset: Int = 0) {
        for (i in 0 until size) values[valuesOffset + i] = if (advanceExact(docs[docsOffset + i])) binaryValue().copyOf() else null
    }
}

/**
 * Per-document sorted sets of 64-bit values ordered by document ID, like Lucene's `SortedNumericDocValues`.
 */
public abstract class SortedNumericDocValues : DocIdSetIterator() {
    /**
     * Advances to [target], returning `true` if [target] has values (`docID() == target`).
     */
    public abstract fun advanceExact(target: Int): Boolean

    /** The values at the current [docID], in ascending order. */
    public abstract fun longValues(): LongArray

    private var cursorDoc = -2
    private var cursorValues = LongArray(0)
    private var cursorIndex = 0

    private fun cursor(): LongArray {
        if (cursorDoc != docID()) {
            cursorDoc = docID()
            cursorValues = longValues()
            cursorIndex = 0
        }
        return cursorValues
    }

    /** Number of values of the current document, like Lucene's `SortedNumericDocValues.docValueCount`. */
    public open fun docValueCount(): Int = cursor().size

    /**
     * The current document's next value, in ascending order, like Lucene's `SortedNumericDocValues.nextValue`.
     * Call it at most [docValueCount] times per document.
     */
    public open fun nextValue(): Long = cursor()[cursorIndex++]

    /**
     * Sets bit `doc - offset` in [bitSet] for each document in `[fromDoc, toDoc)` with a value in
     * `[minValue, maxValue]`, like Lucene's `SortedNumericDocValues.rangeIntoBitSet`.
     */
    public open fun rangeIntoBitSet(fromDoc: Int, toDoc: Int, minValue: Long, maxValue: Long, bitSet: FixedBitSet, offset: Int) {
        for (doc in fromDoc until toDoc) {
            if (advanceExact(doc)) {
                for (value in longValues()) {
                    if (value >= minValue) {
                        if (value <= maxValue) bitSet.set(doc - offset)
                        break
                    }
                }
            }
        }
    }
}

/**
 * Per-document sets of values ordered by document ID, like Lucene's `SortedSetDocValues`: each document holds
 * ascending ordinals into the segment's sorted dictionary of distinct values (ADR-0005).
 */
public abstract class SortedSetDocValues : DocIdSetIterator() {
    /**
     * Advances to [target], returning `true` if [target] has values (`docID() == target`).
     */
    public abstract fun advanceExact(target: Int): Boolean

    /** The number of ordinals the current document holds, like Lucene's `SortedSetDocValues.docValueCount`. */
    public abstract fun docValueCount(): Int

    /**
     * The current document's next ordinal, ascending, like Lucene's `SortedSetDocValues.nextOrd`; call it
     * [docValueCount] times per document.
     */
    public abstract fun nextOrd(): Long

    /** The UTF-8 bytes of the value with ordinal [ord], like Lucene's `SortedSetDocValues.lookupOrd`. */
    public abstract fun lookupOrd(ord: Long): ByteArray

    /** The number of distinct values, like Lucene's `SortedSetDocValues.getValueCount`. */
    public abstract fun getValueCount(): Long

    /**
     * The current document's values, in ordinal (unsigned UTF-8 byte) order, read through [nextOrd]: call it at
     * most once per document, instead of reading the ordinals yourself.
     */
    public open fun stringValues(): List<String> = List(docValueCount()) { lookupOrd(nextOrd()).decodeToString() }

    /**
     * The ordinal of [key], or `-insertionPoint - 1` when it is absent, like Lucene's `SortedSetDocValues.lookupTerm`.
     */
    public open fun lookupTerm(key: ByteArray): Long {
        check(getValueCount() <= Int.MAX_VALUE) { "too many values for lookupTerm" }
        return binarySearchOrds(key, getValueCount().toInt()) { lookupOrd(it.toLong()) }.toLong()
    }

    /** The dictionary as a [TermsEnum], in ordinal order, like Lucene's `SortedSetDocValues.termsEnum`. */
    public open fun termsEnum(): TermsEnum = OrdinalTermsEnum(getValueCount().toInt()) { lookupOrd(it.toLong()) }

    /** The dictionary's terms accepted by [automaton], like Lucene's `SortedSetDocValues.intersect`. */
    public open fun intersect(automaton: CompiledAutomaton): TermsEnum = intersectTerms(termsEnum(), automaton)
}

/**
 * Base abstraction for dense or sparse per-segment document vector values addressed by ordinal
 * (`0 until size()`), matching Apache Lucene's `org.apache.lucene.index.KnnVectorValues`.
 */
public abstract class KnnVectorValues {
    /** Vector dimensionality. */
    public abstract fun dimension(): Int

    /** Number of vectors stored in this leaf for the field. */
    public abstract fun size(): Int

    /** Returns the document ID indexed with vector ordinal [ord]. */
    public open fun ordToDoc(ord: Int): Int = ord

    /**
     * Hints that [count] consecutive vectors starting at [ord] will be read soon.
     *
     * @return `true` if a prefetch was actually scheduled, `false` otherwise.
     */
    public open fun prefetch(ord: Int, count: Int): Boolean = false

    /** Prefetches [numOrds] ordinals from [ordsToPrefetch], coalescing contiguous runs. */
    public open fun prefetch(ordsToPrefetch: IntArray?, numOrds: Int) {
        if (ordsToPrefetch == null) return
        val count = minOf(numOrds, ordsToPrefetch.size)
        if (count <= 1) return
        var i = 0
        while (i < count) {
            val runStart = i++
            while (i < count && ordsToPrefetch[i] == ordsToPrefetch[i - 1] + 1) {
                i++
            }
            prefetch(ordsToPrefetch[runStart], i - runStart)
        }
    }

    /** Creates an independent cursor/copy of these vector values. */
    public open fun copy(): KnnVectorValues = this

    /** Returns the byte length of one encoded vector. */
    public open fun getVectorByteLength(): Int =
        dimension() * when (getEncoding()) {
            VectorEncoding.BYTE -> 1
            VectorEncoding.FLOAT16 -> 2
            VectorEncoding.FLOAT32 -> 4
        }

    /** Returns the [VectorEncoding] used for vectors in this instance. */
    public open fun getEncoding(): VectorEncoding = VectorEncoding.FLOAT32

    /** Returns a [Bits] over vector ordinals filtering to documents accepted by [acceptDocs]. */
    public open fun getAcceptOrds(acceptDocs: Bits?): Bits? {
        if (acceptDocs == null) return null
        return object : Bits {
            override val length: Int get() = size()
            override fun get(index: Int): Boolean = acceptDocs.get(ordToDoc(index))
        }
    }

    /** Returns a [DocIndexIterator] over documents that have vector values. */
    public open fun iterator(): DocIndexIterator =
        throw UnsupportedOperationException("${this::class.simpleName} does not support iterator()")

    /** Creates a dense iterator where `ord == docID` for `0 until size()`. */
    protected fun createDenseIterator(): DocIndexIterator = object : DocIndexIterator() {
        private var doc = -1

        override fun docID(): Int = doc

        override fun index(): Int = doc

        override fun nextDoc(): Int {
            doc = if (doc >= size() - 1) NO_MORE_DOCS else doc + 1
            return doc
        }

        override fun advance(target: Int): Int {
            doc = if (target >= size()) NO_MORE_DOCS else target
            return doc
        }

        override fun cost(): Long = size().toLong()
    }

    /** Creates a sparse iterator backed by [ordToDoc]. */
    protected fun createSparseIterator(): DocIndexIterator = object : DocIndexIterator() {
        private var ord = -1

        override fun docID(): Int = when (ord) {
            -1 -> -1
            NO_MORE_DOCS -> NO_MORE_DOCS
            else -> ordToDoc(ord)
        }

        override fun index(): Int = ord

        override fun nextDoc(): Int {
            ord = if (ord >= size() - 1) NO_MORE_DOCS else ord + 1
            return docID()
        }

        override fun advance(target: Int): Int = slowAdvance(target)

        override fun cost(): Long = size().toLong()
    }

    /**
     * [DocIdSetIterator] also exposing [index] as the dense vector ordinal for the current doc,
     * matching `KnnVectorValues.DocIndexIterator`.
     */
    public abstract class DocIndexIterator : DocIdSetIterator() {
        /** Returns the ordinal corresponding to the current document. */
        public abstract fun index(): Int
    }

    public companion object {
        /** Adapts a monotonically ordered [docsWithField] iterator into a [DocIndexIterator]. */
        public fun fromDISI(docsWithField: DocIdSetIterator): DocIndexIterator =
            object : DocIndexIterator() {
                private var ord = -1

                override fun docID(): Int = docsWithField.docID()

                override fun index(): Int = ord

                override fun nextDoc(): Int {
                    if (docID() == NO_MORE_DOCS) return NO_MORE_DOCS
                    ord++
                    return docsWithField.nextDoc()
                }

                override fun advance(target: Int): Int = docsWithField.advance(target)

                override fun cost(): Long = docsWithField.cost()
            }
    }
}

/**
 * Per-segment dense `FloatArray` vector values ordered by ordinal (`0 until size()`).
 */
public abstract class FloatVectorValues : KnnVectorValues() {
    /** Vector dimensionality. */
    abstract override fun dimension(): Int

    /** Number of vectors stored in this leaf for the field. */
    abstract override fun size(): Int

    /** Vector at ordinal [ord]. */
    public abstract fun vectorValue(ord: Int): FloatArray

    /** Document ID corresponding to ordinal [ord]. */
    abstract override fun ordToDoc(ord: Int): Int

    override fun getEncoding(): VectorEncoding = VectorEncoding.FLOAT32

    override fun copy(): FloatVectorValues = this

    public companion object {
        /** Dense values over [vectors], one per document in order, like Lucene's `FloatVectorValues.fromFloats`. */
        public fun fromFloats(vectors: List<FloatArray>, dim: Int): FloatVectorValues = object : FloatVectorValues() {
            override fun dimension(): Int = dim
            override fun size(): Int = vectors.size
            override fun vectorValue(ord: Int): FloatArray = vectors[ord]
            override fun ordToDoc(ord: Int): Int = ord
        }

        /**
         * Throws [IllegalStateException] when [field] in [reader] holds vectors not encoded as
         * [VectorEncoding.FLOAT32], like Lucene's `FloatVectorValues.checkField`.
         */
        public fun checkField(reader: LeafReader, field: String) {
            val fi = reader.fieldInfos.fieldInfo(field) ?: return
            check(!(fi.vectorDimension > 0 && fi.vectorEncoding != VectorEncoding.FLOAT32)) {
                "Unexpected vector encoding (${fi.vectorEncoding}) for field $field(expected=${VectorEncoding.FLOAT32})"
            }
        }
    }
}

/**
 * Per-segment byte vector values ordered by ordinal (`0 until size()`), like Lucene's `ByteVectorValues`.
 */
public abstract class ByteVectorValues : KnnVectorValues() {
    /** Vector dimensionality. */
    abstract override fun dimension(): Int

    /** Number of vectors stored in this leaf for the field. */
    abstract override fun size(): Int

    /** Vector at ordinal [ord]. */
    public abstract fun vectorValue(ord: Int): ByteArray

    /** Document ID corresponding to ordinal [ord]. */
    abstract override fun ordToDoc(ord: Int): Int

    override fun getEncoding(): VectorEncoding = VectorEncoding.BYTE

    override fun copy(): ByteVectorValues = this

    public companion object {
        /** Dense values over [vectors], one per document in order, like Lucene's `ByteVectorValues.fromBytes`. */
        public fun fromBytes(vectors: List<ByteArray>, dim: Int): ByteVectorValues = object : ByteVectorValues() {
            override fun dimension(): Int = dim
            override fun size(): Int = vectors.size
            override fun vectorValue(ord: Int): ByteArray = vectors[ord]
            override fun ordToDoc(ord: Int): Int = ord
        }

        /**
         * Throws [IllegalStateException] when [field] in [reader] holds vectors not encoded as
         * [VectorEncoding.BYTE], like Lucene's `ByteVectorValues.checkField`.
         */
        public fun checkField(reader: LeafReader, field: String) {
            val fi = reader.fieldInfos.fieldInfo(field) ?: return
            check(!(fi.vectorDimension > 0 && fi.vectorEncoding != VectorEncoding.BYTE)) {
                "Unexpected vector encoding (${fi.vectorEncoding}) for field $field(expected=${VectorEncoding.BYTE})"
            }
        }
    }
}

/**
 * Per-segment IEEE-754 half-precision vector values ordered by ordinal (`0 until size()`),
 * matching Lucene's `Float16VectorValues`.
 */
public abstract class Float16VectorValues : KnnVectorValues() {
    /** Vector dimensionality. */
    abstract override fun dimension(): Int

    /** Number of vectors stored in this leaf for the field. */
    abstract override fun size(): Int

    /** Vector at ordinal [ord], with each element encoded as IEEE-754 binary16 bits in a `Short`. */
    public abstract fun vectorValue(ord: Int): ShortArray

    /** Document ID corresponding to ordinal [ord]. */
    abstract override fun ordToDoc(ord: Int): Int

    override fun getEncoding(): VectorEncoding = VectorEncoding.FLOAT16

    override fun copy(): Float16VectorValues = this
}

/** [te] narrowed to the terms [automaton] accepts, as Lucene's doc-values `intersect` does. */
private fun intersectTerms(te: TermsEnum, automaton: CompiledAutomaton): TermsEnum = when (automaton.type) {
    CompiledAutomaton.AUTOMATON_TYPE.NONE -> TermsEnum.EMPTY
    CompiledAutomaton.AUTOMATON_TYPE.ALL -> te
    CompiledAutomaton.AUTOMATON_TYPE.SINGLE -> SingleTermsEnum(te, automaton.term!!.decodeToString())
    CompiledAutomaton.AUTOMATON_TYPE.NORMAL -> AutomatonTermsEnum(te, automaton)
}
