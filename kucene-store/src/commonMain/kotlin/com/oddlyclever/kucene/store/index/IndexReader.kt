package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.AlreadyClosedException

/**
 * Metadata describing the primary numeric (`INT` or `LONG`) index sort of a segment.
 *
 * @property field indexed doc-values field name the segment is ordered by.
 * @property isInt `true` when the sort type is `SortField.Type.INT`, `false` for `LONG`.
 * @property reverse `true` when the segment is sorted descending.
 * @property missingValue numeric value assigned to documents missing a value in [field] during sorting.
 */
public data class PrimaryNumericIndexSort(
    public val field: String,
    public val isInt: Boolean,
    public val reverse: Boolean = false,
    public val missingValue: Long = 0L,
)

/**
 * Random-access term vectors reader per document and field, matching Apache Lucene's
 * `org.apache.lucene.index.TermVectors`.
 */
public interface TermVectors {
    /** Returns the map of indexed fields to term-vector [Terms] for [docId], or `null` if absent. */
    public fun get(docId: Int): Map<String, Terms>?

    /** Hints that [docId] will be read soon, like Lucene's `TermVectors.prefetch`; does nothing by default. */
    public fun prefetch(docId: Int) {}

    /** Returns term-vector [Terms] for [field] on [docId], or `null` if absent. */
    public fun get(docId: Int, field: String): Terms? = get(docId)?.get(field)

    public companion object {
        /** Empty [TermVectors] reader returning `null` for all documents. */
        public val EMPTY: TermVectors = object : TermVectors {
            override fun get(docId: Int): Map<String, Terms>? = null
        }
    }
}

/**
 * Atomic, immutable segment reader exposing terms, postings, norms, stored fields, and vectors.
 */
public abstract class LeafReader : AutoCloseable {
    /** One greater than the maximum local document ID in this segment. */
    public abstract val maxDoc: Int

    /** Number of live (non-deleted) documents in this segment. */
    public abstract val numDocs: Int

    /** Live-document bitset (`get(docId) == true` if live), or `null` if no documents are deleted. */
    public abstract val liveDocs: Bits?

    /** Field metadata for this segment. */
    public abstract val fieldInfos: FieldInfos

    /** Returns the [Terms] dictionary for [field], or `null` if [field] is not indexed here. */
    public abstract fun terms(field: String): Terms?

    /** Returns the encoded length norms for [field], or `null` if unavailable. */
    public abstract fun norms(field: String): NumericDocValues?

    /** Returns a [StoredFields] reader for this segment. */
    public abstract fun storedFields(): StoredFields

    /** Returns dense float vectors for [field], or `null` if absent. */
    public open fun floatVectorValues(field: String): FloatVectorValues? = null

    /** Returns byte vectors for [field], or `null` if absent. */
    public open fun byteVectorValues(field: String): ByteVectorValues? = null

    /** Returns half-precision float16 vectors for [field], or `null` if absent. */
    public open fun float16VectorValues(field: String): Float16VectorValues? = null

    /** Returns numeric doc values for [field], or `null` if absent. */
    public open fun numericDocValues(field: String): NumericDocValues? = null

    /** Returns raw byte doc values for [field], or `null` if absent. */
    public open fun binaryDocValues(field: String): BinaryDocValues? = null

    /** Returns single-value string doc values for [field], or `null` if absent. */
    public open fun sortedDocValues(field: String): SortedDocValues? = null

    /** Returns multi-value string doc values for [field], or `null` if absent. */
    public open fun sortedSetDocValues(field: String): SortedSetDocValues? = null

    /** Returns multi-value numeric doc values for [field], or `null` if absent. */
    public open fun sortedNumericDocValues(field: String): SortedNumericDocValues? = null

    /**
     * [liveDocs] when they can also iterate deleted documents, or `null`, like Lucene's
     * `LeafReader.getLiveDocsWithDeletedIterator`.
     */
    public fun getLiveDocsWithDeletedIterator(): LiveDocs? = liveDocs as? LiveDocs

    /** The points of [field], or `null` when it has none, like Lucene's `LeafReader.getPointValues`. */
    public open fun pointValues(field: String): PointValues? = null

    /** The skip index of [field]'s doc values, or `null` when it has none, like Lucene's `LeafReader.getDocValuesSkipper`. */
    public open fun docValuesSkipper(field: String): DocValuesSkipper? = null

    /**
     * Postings of [term] in [field] with [flags], or `null` when the term is absent, like Lucene's
     * `LeafReader.postings(Term, int)`.
     */
    public fun postings(field: String, term: String, flags: Int = PostingsEnum.FREQS): PostingsEnum? {
        val te = Terms.getTerms(this, field).iterator()
        return if (te.seekExact(term)) te.postings(flags) else null
    }

    /** Checks the segment's checksums, like Lucene's `LeafReader.checkIntegrity`; readers with no checksums do nothing. */
    public open fun checkIntegrity() {}

    /**
     * Primary numeric index sort field (`INT` or `LONG`) recorded for this segment, or `null` if the
     * segment is unsorted or sorted by a non-integer/non-numeric field.
     */
    public open val primaryNumericIndexSort: PrimaryNumericIndexSort? get() = null

    /** Whether documents in this segment belong to indexed parent/child blocks. */
    public open val hasBlocks: Boolean get() = false

    /**
     * Returns single-valued numeric doc values for [field], or `null` if [field] is absent or has
     * multiple values per document (matching Lucene's `DocValues.unwrapSingleton`).
     */
    public open fun singleValuedNumericDocValues(field: String): NumericDocValues? =
        if (sortedNumericDocValues(field) != null) null else numericDocValues(field)

    /**
     * Returns an iterator over document IDs whose indexed 64-bit integer point in [field]
     * falls within `[minValue, maxValue]` inclusive, or `null` if [field] has no point index.
     */
    public open fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? = null

    /**
     * Returns an iterator over document IDs whose indexed 64-bit float point in [field]
     * falls within `[minValue, maxValue]` inclusive, or `null` if [field] has no point index.
     */
    public open fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? = null

    /**
     * Returns an iterator over document IDs with a latitude/longitude point in [field] (two 4-byte sortable
     * ints, encoded latitude then longitude, as Lucene's `LatLonPoint` stores them) that lies in one of the
     * inclusive encoded [boxes] (`minLat, maxLat, minLon, maxLon`) and passes [accept], or `null` if [field]
     * has no such point index. The boxes only prune: every candidate is still passed to [accept].
     */
    public open fun latLonPoints(field: String, boxes: List<IntArray>, accept: (lat: Int, lon: Int) -> Boolean): DocIdSetIterator? = null

    /**
     * Calls [visit] with the doc id and packed value of every point indexed in [field] (deleted documents
     * included), returning `false` if [field] has no point index here. Values are Lucene's packed sortable bytes.
     */
    public open fun visitPoints(field: String, visit: (docId: Int, packedValue: ByteArray) -> Unit): Boolean = false

    /** Returns the HNSW graph over [field]'s vector ordinals, or `null` if the field has none here. */
    public open fun vectorGraph(field: String): VectorGraph? = null

    /**
     * Returns an ordinal-to-score function for float kNN search over [field] against [target] when
     * the segment stores quantized vectors (matching Lucene's quantized `scorer`), or `null` to score
     * raw [floatVectorValues] directly.
     */
    public open fun floatVectorScorer(field: String, target: FloatArray): ((Int) -> Float)? = null

    /**
     * Returns an ordinal-to-score function for float16 kNN search over [field] against [target] when
     * the segment stores quantized vectors, or `null` to score raw [float16VectorValues] directly.
     */
    public open fun float16VectorScorer(field: String, target: ShortArray): ((Int) -> Float)? = null

    /** Returns the [TermVectors] reader for this segment, or [TermVectors.EMPTY] when absent. */
    public open fun termVectors(): TermVectors = TermVectors.EMPTY

    /**
     * A key for caching data that survives deletions, like Lucene's `LeafReader.getCoreCacheHelper`; `null`, as
     * Lucene allows, for readers not suitable for caching.
     */
    public open fun getCoreCacheHelper(): IndexReader.CacheHelper? = null

    /** A key for caching data of this reader, deletions included, like Lucene's `getReaderCacheHelper`; `null` by default. */
    public open fun getReaderCacheHelper(): IndexReader.CacheHelper? = null
}

/**
 * A segment's HNSW graph over vector ordinals (as [FloatVectorValues] numbers them), like Lucene's
 * `HnswGraph`: level 0 holds every ordinal, higher levels a shrinking subset, and searches enter at
 * [entryNode] on the top level.
 */
public interface VectorGraph {
    /** Number of levels; at least 1 when the graph has any node. */
    public val numLevels: Int

    /** The ordinal searches start from, on the top level. */
    public val entryNode: Int

    /** The neighbours of [node] on [level], ascending. */
    public fun neighbors(level: Int, node: Int): IntArray
}

/**
 * Associates a [LeafReader] with its global [docBase] offset inside a parent [IndexReader].
 */
public data class LeafReaderContext(
    public val reader: LeafReader,
    public val ord: Int,
    public val docBase: Int,
) {
    /** A leaf has no children, like Lucene's `LeafReaderContext.children`, which returns `null`. */
    public fun children(): List<LeafReaderContext>? = null
}

/**
 * Composite reader over one or more immutable [LeafReader] segments.
 */
public abstract class IndexReader : AutoCloseable {
    /** Ordered list of leaf segment contexts with monotonically increasing `docBase`. */
    public abstract fun leaves(): List<LeafReaderContext>

    private var refCount = 1
    private var closed = false
    private val cacheHelper: CacheHelper by lazy { DefaultCacheHelper() }

    /** The reader's reference count, like Lucene's `IndexReader.getRefCount`: 1 when opened, 0 once released. */
    public fun getRefCount(): Int = refCount

    /** Takes a reference, like Lucene's `IndexReader.incRef`; throws [AlreadyClosedException] once released. */
    public fun incRef() {
        if (!tryIncRef()) ensureOpen()
    }

    /** Takes a reference when the reader is still open, like Lucene's `IndexReader.tryIncRef`. */
    public fun tryIncRef(): Boolean {
        if (refCount <= 0) return false
        refCount++
        return true
    }

    /**
     * Releases a reference, like Lucene's `IndexReader.decRef`. The last release closes the reader ([doClose]) and
     * notifies the [getReaderCacheHelper] listeners.
     */
    public fun decRef() {
        if (refCount <= 0) throw AlreadyClosedException("this IndexReader is closed")
        refCount--
        if (refCount == 0) {
            closed = true
            try {
                doClose()
            } finally {
                (cacheHelperOrNull() as? DefaultCacheHelper)?.fireClosed()
            }
        }
    }

    /** Releases the opener's reference, once, like Lucene's `IndexReader.close`; the reader closes when no references remain. */
    final override fun close() {
        if (!closed) {
            closed = true
            if (refCount > 0) decRef()
        }
    }

    /** Releases the reader's resources when its last reference goes, like Lucene's `IndexReader.doClose`. */
    protected open fun doClose() {}

    /** Throws [AlreadyClosedException] once every reference is released, like Lucene's `IndexReader.ensureOpen`. */
    protected fun ensureOpen() {
        if (refCount <= 0) throw AlreadyClosedException("this IndexReader is closed")
    }

    /**
     * A key and close notifications for caching data derived from this reader, like Lucene's
     * `IndexReader.getReaderCacheHelper`.
     */
    public open fun getReaderCacheHelper(): CacheHelper? = cacheHelper

    private var cacheHelperCreated = false

    private fun cacheHelperOrNull(): CacheHelper? = if (cacheHelperCreated) cacheHelper else null

    private inner class DefaultCacheHelper : CacheHelper {
        init {
            cacheHelperCreated = true
        }

        private val key = CacheKey()
        private val listeners = ArrayList<ClosedListener>()

        override fun getKey(): CacheKey = key

        override fun addClosedListener(listener: ClosedListener) {
            ensureOpen()
            listeners += listener
        }

        fun fireClosed() {
            var first: Throwable? = null
            for (l in listeners) {
                try {
                    l.onClose(key)
                } catch (t: Throwable) {
                    if (first == null) first = t else first.addSuppressed(t)
                }
            }
            if (first != null) throw first
        }
    }

    /** A cache key and close notifications for a reader, like Lucene's `IndexReader.CacheHelper`. */
    public interface CacheHelper {
        /** The key identifying the cached data. */
        public fun getKey(): CacheKey

        /** Calls [listener] when the data behind the key goes away. */
        public fun addClosedListener(listener: ClosedListener)
    }

    /** An identity key for caches, like Lucene's `IndexReader.CacheKey`. */
    public class CacheKey

    /** Called when a reader's cached data goes away, like Lucene's `IndexReader.ClosedListener`. */
    public fun interface ClosedListener {
        /** [key] is no longer in use. */
        public fun onClose(key: CacheKey)
    }

    /** Total document ID space across all leaves (`sum of leaf.maxDoc`). */
    public open val maxDoc: Int
        get() {
            val l = leaves()
            if (l.isEmpty()) return 0
            val last = l.last()
            return last.docBase + last.reader.maxDoc
        }

    /** Total live documents across all leaves (`sum of leaf.numDocs`). */
    public open val numDocs: Int
        get() = leaves().sumOf { it.reader.numDocs }

    /** Deleted documents across all leaves, like Lucene's `IndexReader.numDeletedDocs`. */
    public fun numDeletedDocs(): Int = maxDoc - numDocs

    /** Whether any document is deleted, like Lucene's `IndexReader.hasDeletions`. */
    public fun hasDeletions(): Boolean = numDeletedDocs() > 0

    /** Documents containing [term] in [field], deleted ones included, like Lucene's `IndexReader.docFreq`. */
    public fun docFreq(field: String, term: String): Int = leaves().sumOf { ctx ->
        val te = ctx.reader.terms(field)?.iterator()
        if (te != null && te.seekExact(term)) te.docFreq() else 0
    }

    /** Occurrences of [term] in [field], like Lucene's `IndexReader.totalTermFreq`. */
    public fun totalTermFreq(field: String, term: String): Long = leaves().sumOf { ctx ->
        val te = ctx.reader.terms(field)?.iterator()
        if (te != null && te.seekExact(term)) te.totalTermFreq() else 0L
    }

    /** Documents with at least one term in [field], like Lucene's `IndexReader.getDocCount`. */
    public fun getDocCount(field: String): Int = leaves().sumOf { it.reader.terms(field)?.docCount() ?: 0 }

    /** Sum of every term's document frequency in [field], like Lucene's `IndexReader.getSumDocFreq`. */
    public fun getSumDocFreq(field: String): Long = leaves().sumOf { it.reader.terms(field)?.sumDocFreq() ?: 0L }

    /** Sum of every term's total frequency in [field], like Lucene's `IndexReader.getSumTotalTermFreq`. */
    public fun getSumTotalTermFreq(field: String): Long = leaves().sumOf { it.reader.terms(field)?.sumTotalTermFreq() ?: 0L }

    /** Returns a [StoredFields] reader addressing global document IDs across all leaves. */
    public open fun storedFields(): StoredFields {
        val leafList = leaves()
        val leafStored = leafList.map { it.reader.storedFields() }
        return object : StoredFields {
            override fun document(docId: Int): StoredDocument {
                val idx = findLeafIndex(leafList, docId)
                val ctx = leafList[idx]
                return leafStored[idx].document(docId - ctx.docBase)
            }
        }
    }

    public companion object {
        /** Binary-searches [leaves] for the leaf index owning global [docId]. */
        public fun findLeafIndex(leaves: List<LeafReaderContext>, docId: Int): Int {
            require(leaves.isNotEmpty() && docId >= 0) { "Invalid global docId: $docId" }
            var lo = 0
            var hi = leaves.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val base = leaves[mid].docBase
                if (base <= docId) {
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            val ctx = leaves[hi]
            require(docId < ctx.docBase + ctx.reader.maxDoc) {
                "Global docId out of bounds: $docId"
            }
            return hi
        }
    }
}

/**
 * Combines multiple [IndexReader]s into a single composite [IndexReader].
 */
public class MultiReader(
    private val subReaders: List<IndexReader>,
    private val closeSubReaders: Boolean = true,
) : IndexReader() {
    private val leafContexts: List<LeafReaderContext> = buildList {
        var docBase = 0
        var ord = 0
        for (sub in subReaders) {
            for (ctx in sub.leaves()) {
                add(LeafReaderContext(ctx.reader, ord++, docBase))
                docBase += ctx.reader.maxDoc
            }
        }
    }

    init {
        // As Lucene's MultiReader: sub-readers it does not close are referenced for as long as it lives.
        if (!closeSubReaders) for (sub in subReaders) sub.incRef()
    }

    override fun leaves(): List<LeafReaderContext> = leafContexts

    override fun doClose() {
        var firstError: Throwable? = null
        for (sub in subReaders) {
            try {
                if (closeSubReaders) sub.close() else sub.decRef()
            } catch (t: Throwable) {
                if (firstError == null) firstError = t else firstError.addSuppressed(t)
            }
        }
        if (firstError != null) throw firstError
    }
}
