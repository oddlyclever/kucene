package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.IOSupplier
import com.oddlyclever.kucene.store.PriorityQueue
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.BaseTermsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import kotlin.reflect.KClass

/**
 * Iterator over individual position/offset match intervals for one field and query, matching
 * Apache Lucene's `org.apache.lucene.search.MatchesIterator`.
 */
public interface MatchesIterator {
    /** Advances to the next match in the current field, returning `false` when exhausted. */
    public fun next(): Boolean

    /** Returns the starting token position (or `-1` if positions were not indexed). */
    public fun startPosition(): Int

    /** Returns the inclusive ending token position (or `-1` if positions were not indexed). */
    public fun endPosition(): Int

    /** Returns the starting character offset (or `-1` if offsets were not indexed). */
    public fun startOffset(): Int

    /** Returns the exclusive ending character offset (or `-1` if offsets were not indexed). */
    public fun endOffset(): Int

    /** Returns sub-matches contributing to the current composite match, or `null` for leaf terms. */
    public fun getSubMatches(): MatchesIterator?

    /** Returns the [Query] responsible for this match. */
    public fun getQuery(): Query
}

/**
 * Delegating base class for wrapping a [MatchesIterator], matching Apache Lucene's
 * `org.apache.lucene.search.FilterMatchesIterator`.
 */
public abstract class FilterMatchesIterator protected constructor(
    /** Wrapped delegate iterator. */
    protected val delegate: MatchesIterator,
) : MatchesIterator {
    override fun next(): Boolean = delegate.next()

    override fun startPosition(): Int = delegate.startPosition()

    override fun endPosition(): Int = delegate.endPosition()

    override fun startOffset(): Int = delegate.startOffset()

    override fun endOffset(): Int = delegate.endOffset()

    override fun getSubMatches(): MatchesIterator? = delegate.getSubMatches()

    override fun getQuery(): Query = delegate.getQuery()
}

/**
 * Factory and combinator utilities for [Matches] and [MatchesIterator], matching Apache Lucene's
 * `org.apache.lucene.search.MatchesUtils`.
 */
public object MatchesUtils {
    /** Shared [Matches] sentinel representing a query that matched without term positions. */
    public val MATCH_WITH_NO_TERMS: Matches = Matches.NO_TERMS

    /** Combines a list of non-empty [Matches] into a single [Matches], or `null` if empty. */
    public fun fromSubMatches(subMatches: List<Matches>): Matches? = Matches.of(subMatches)

    /** Builds a single-field [Matches] from matching spans supplied by [iteratorSupplier]. */
    public fun forField(
        field: String,
        iteratorSupplier: IOSupplier<MatchesIterator?>,
    ): Matches? {
        val it = iteratorSupplier.get() ?: return null
        val spans = ArrayList<MatchSpan>()
        while (it.next()) {
            spans.add(MatchSpan(it.startPosition(), it.endPosition(), it.startOffset(), it.endOffset()))
        }
        return if (spans.isEmpty()) null else Matches(mapOf(field to spans))
    }

    /** Merges multiple [MatchesIterator]s in Lucene `(startPosition, endPosition)` order. */
    public fun disjunction(iterators: List<MatchesIterator>): MatchesIterator? {
        val active = ArrayList<MatchesIterator>()
        for (it in iterators) {
            if (it.next()) active.add(it)
        }
        if (active.isEmpty()) return null
        if (active.size == 1) return active[0]
        return object : MatchesIterator {
            private val pq = PriorityQueue<MatchesIterator>(
                active.size,
                PriorityQueue.LessThan { a, b ->
                    val cmp = a.startPosition().compareTo(b.startPosition())
                    if (cmp != 0) cmp < 0 else a.endPosition() < b.endPosition()
                },
            ).also { q -> active.forEach { q.add(it) } }
            private var current: MatchesIterator? = null
            private var started = false

            override fun next(): Boolean {
                if (!started) {
                    started = true
                    current = pq.top()
                    return current != null
                }
                val prev = current ?: return false
                if (prev.next()) {
                    pq.updateTop()
                } else {
                    pq.pop()
                }
                current = pq.top()
                return current != null
            }

            override fun startPosition(): Int = current?.startPosition() ?: -1
            override fun endPosition(): Int = current?.endPosition() ?: -1
            override fun startOffset(): Int = current?.startOffset() ?: -1
            override fun endOffset(): Int = current?.endOffset() ?: -1
            override fun getSubMatches(): MatchesIterator? = current?.getSubMatches()
            override fun getQuery(): Query = current?.getQuery() ?: MatchAllDocsQuery
        }
    }

    /** Creates a disjunction [MatchesIterator] over term strings emitted by [terms] in [context]. */
    public fun disjunction(
        context: LeafReaderContext,
        doc: Int,
        query: Query,
        field: String,
        terms: Iterator<String>,
    ): MatchesIterator? {
        val termMap = context.reader.terms(field) ?: return null
        val enum = termMap.iterator()
        val subs = ArrayList<MatchesIterator>()
        while (terms.hasNext()) {
            val t = terms.next()
            if (enum.seekExact(t)) {
                val pe = enum.postings(PostingsEnum.OFFSETS)
                if (pe.advance(doc) == doc) {
                    subs.add(PostingsMatchesIterator(query, pe))
                }
            }
        }
        return disjunction(subs)
    }
}

private class PostingsMatchesIterator(
    private val query: Query,
    private val postings: PostingsEnum,
) : MatchesIterator {
    private val totalFreq = postings.freq()
    private var remaining = totalFreq
    private var curPos = -1
    private var curStartOff = -1
    private var curEndOff = -1

    override fun next(): Boolean {
        if (remaining <= 0) return false
        remaining--
        curPos = postings.nextPosition()
        curStartOff = postings.startOffset()
        curEndOff = postings.endOffset()
        return true
    }

    override fun startPosition(): Int = curPos
    override fun endPosition(): Int = curPos
    override fun startOffset(): Int = curStartOff
    override fun endOffset(): Int = curEndOff
    override fun getSubMatches(): MatchesIterator? = null
    override fun getQuery(): Query = query
}

/**
 * Wrapper associating a [name] with a sub-[Matches] instance, matching Apache Lucene's
 * `org.apache.lucene.search.NamedMatches`.
 */
public class NamedMatches(
    private val name: String,
    private val matches: Matches,
) {
    /** Returns the user-assigned query name. */
    public fun getName(): String = name

    /** Returns matching spans in [field] from the wrapped [Matches]. */
    public fun getMatches(field: String): List<MatchSpan>? = matches.getMatches(field)

    /** Returns the sub-matches wrapped by this instance. */
    public fun getSubMatches(): Collection<Matches> = listOf(matches)

    /** Iterates field names present in the wrapped [Matches]. */
    public fun iterator(): Iterator<String> = matches.fields.iterator()

    public companion object {
        /** Wraps [query] in a [NamedQuery] under [name]. */
        public fun wrapQuery(name: String, query: Query): Query = NamedQuery(name, query)

        /** Collects all named matches nested within [matches]. */
        public fun findNamedMatches(matches: Matches): List<NamedMatches> =
            matches.findNamedMatches().mapNotNull { m -> m.name?.let { NamedMatches(it, m) } }
    }
}

/**
 * Base iterator verifying phrase position alignment for a single document, matching Apache Lucene's
 * `org.apache.lucene.search.PhraseMatcher`.
 */
public abstract class PhraseMatcher {
    /** Resets term position cursors at the start of the current document. */
    public abstract fun resetPositions()

    /** Advances to the next matching phrase alignment within the current document. */
    public abstract fun nextMatch(): Boolean

    /** Returns estimated matching cost. */
    public open fun getMatchCost(): Float = 1.0f
}

/**
 * Exact (zero-slop) [PhraseMatcher] matching consecutive term positions inside a document, matching
 * Apache Lucene's `org.apache.lucene.search.ExactPhraseMatcher`.
 */
public class ExactPhraseMatcher(
    private val postings: List<PostingsEnum>,
    private val positions: IntArray,
) : PhraseMatcher() {
    init {
        require(postings.size == positions.size && postings.isNotEmpty()) {
            "postings and positions must be non-empty and equal length"
        }
    }

    private var posArrays: Array<IntArray> = emptyArray()

    override fun resetPositions() {
        posArrays = Array(postings.size) { i ->
            val pe = postings[i]
            val f = pe.freq()
            val arr = IntArray(f) { pe.nextPosition() }
            arr
        }
        curIndex = 0
    }

    private var curIndex: Int = 0

    override fun nextMatch(): Boolean {
        val lead = posArrays[0]
        val leadOffset = positions[0]
        while (curIndex < lead.size) {
            val base = lead[curIndex] - leadOffset
            curIndex++
            var matched = true
            for (i in 1 until posArrays.size) {
                val target = base + positions[i]
                if (!containsPosition(posArrays[i], target)) {
                    matched = false
                    break
                }
            }
            if (matched) return true
        }
        return false
    }

    private fun containsPosition(arr: IntArray, target: Int): Boolean {
        var lo = 0
        var hi = arr.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val v = arr[mid]
            if (v < target) lo = mid + 1
            else if (v > target) hi = mid - 1
            else return true
        }
        return false
    }
}

/**
 * Sloppy [PhraseMatcher] enumerating phrase alignments within [slop] edit distance, matching
 * Apache Lucene's `org.apache.lucene.search.SloppyPhraseMatcher`.
 */
public class SloppyPhraseMatcher(
    private val postings: List<PostingsEnum>,
    private val positions: IntArray,
    private val slop: Int,
) : PhraseMatcher() {
    init {
        require(postings.size == positions.size && postings.isNotEmpty()) {
            "postings and positions must be non-empty and equal length"
        }
        require(slop >= 0) { "slop must be non-negative, got $slop" }
    }

    private var spans: List<Pair<Int, Int>> = emptyList()
    private var spanIndex: Int = 0

    override fun resetPositions() {
        val allTermPos = postings.map { pe ->
            val f = pe.freq()
            IntArray(f) { pe.nextPosition() }
        }
        val minRelative = positions.min()
        val relOffsets = IntArray(positions.size) { positions[it] - minRelative }
        val found = ArrayList<Pair<Int, Int>>()
        collectMatches(0, Int.MAX_VALUE, Int.MIN_VALUE, allTermPos, relOffsets, found)
        spans = found
        spanIndex = 0
    }

    private fun collectMatches(
        idx: Int,
        minEndOffset: Int,
        maxEndOffset: Int,
        allTermPos: List<IntArray>,
        relOffsets: IntArray,
        out: MutableList<Pair<Int, Int>>,
    ) {
        if (idx == allTermPos.size) {
            if (maxEndOffset - minEndOffset <= slop) {
                val start = allTermPos.indices.minOf { lastChosen[it] }
                val end = allTermPos.indices.maxOf { lastChosen[it] }
                out.add(start to end)
            }
            return
        }
        for (p in allTermPos[idx]) {
            lastChosen[idx] = p
            val adj = p - relOffsets[idx]
            val nMin = minOf(minEndOffset, adj)
            val nMax = maxOf(maxEndOffset, adj)
            if (nMax - nMin <= slop) {
                collectMatches(idx + 1, nMin, nMax, allTermPos, relOffsets, out)
            }
        }
    }

    private val lastChosen = IntArray(positions.size)

    override fun nextMatch(): Boolean {
        if (spanIndex >= spans.size) return false
        spanIndex++
        return true
    }

    /** Start token position of the most recent match (`-1` if none). */
    public fun startPosition(): Int = if (spanIndex in 1..spans.size) spans[spanIndex - 1].first else -1

    /** End token position of the most recent match (`-1` if none). */
    public fun endPosition(): Int = if (spanIndex in 1..spans.size) spans[spanIndex - 1].second else -1

    /** Start character offset (`-1` when unavailable). */
    public fun startOffset(): Int = -1

    /** End character offset (`-1` when unavailable). */
    public fun endOffset(): Int = -1
}

/**
 * Base [Weight] implementation for phrase queries, matching Apache Lucene's
 * `org.apache.lucene.search.PhraseWeight`.
 */
public abstract class PhraseWeight protected constructor(
    query: Query,
    /** Indexed field name. */
    protected val field: String,
    /** Similarity scorer for the phrase. */
    protected val similarity: SimScorer?,
    /** Whether full scores (vs presence) are needed. */
    protected val scoreMode: ScoreMode,
) : Weight(query) {
    /** Opens a [PhraseMatcher] over [context], or `null` when terms are missing. */
    protected abstract fun getPhraseMatcher(context: LeafReaderContext): PhraseMatcher?

    override fun isCacheable(ctx: LeafReaderContext): Boolean = true

    override fun explain(context: LeafReaderContext, doc: Int): Explanation {
        val s = scorer(context)
        return if (s != null && s.iterator().advance(doc) == doc) {
            Explanation.match(s.score().toDouble(), "weight(${getQuery()} in $doc)")
        } else {
            Explanation.noMatch("no matching phrase in doc $doc")
        }
    }
}

/**
 * Attribute carrying per-term rewrite boost inside a [com.oddlyclever.kucene.store.index.TermsEnum],
 * matching Apache Lucene's `org.apache.lucene.search.BoostAttribute`.
 */
public interface BoostAttribute : Attribute {
    /** Sets the boost factor attached to the current expanded term. */
    public fun setBoost(boost: Float)

    /** Returns the boost factor attached to the current expanded term. */
    public fun getBoost(): Float

    public companion object {
        /** Default neutral boost (`1.0f`). */
        public const val DEFAULT_BOOST: Float = 1.0f
    }
}

/**
 * Default implementation of [BoostAttribute], matching Apache Lucene's
 * `org.apache.lucene.search.BoostAttributeImpl`.
 */
public class BoostAttributeImpl : AttributeImpl(), BoostAttribute {
    private var boost: Float = BoostAttribute.DEFAULT_BOOST

    override fun attributeInterfaces(): List<KClass<out Attribute>> = listOf(BoostAttribute::class)

    override fun setBoost(boost: Float) {
        this.boost = boost
    }

    override fun getBoost(): Float = boost

    override fun clear() {
        boost = BoostAttribute.DEFAULT_BOOST
    }

    override fun clone(): AttributeImpl = BoostAttributeImpl().also { it.boost = boost }

    override fun copyTo(target: AttributeImpl) {
        (target as BoostAttribute).setBoost(boost)
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(BoostAttribute::class, "boost", boost)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is BoostAttributeImpl && boost == other.boost)

    override fun hashCode(): Int = boost.hashCode()
}

/**
 * Tracks the minimum competitive boost threshold during fuzzy query expansion, matching Apache
 * Lucene's `org.apache.lucene.search.MaxNonCompetitiveBoostAttribute`.
 */
public interface MaxNonCompetitiveBoostAttribute : Attribute {
    /** Sets the current maximum non-competitive boost. */
    public fun setMaxNonCompetitiveBoost(maxNonCompetitiveBoost: Float)

    /** Returns the current maximum non-competitive boost. */
    public fun getMaxNonCompetitiveBoost(): Float

    /** Sets the last term associated with that threshold. */
    public fun setCompetitiveTerm(competitiveTerm: ByteArray?)

    /** Returns the last competitive term bytes (if any). */
    public fun getCompetitiveTerm(): ByteArray?
}

/**
 * Default implementation of [MaxNonCompetitiveBoostAttribute], matching Apache Lucene's
 * `org.apache.lucene.search.MaxNonCompetitiveBoostAttributeImpl`.
 */
public class MaxNonCompetitiveBoostAttributeImpl :
    AttributeImpl(),
    MaxNonCompetitiveBoostAttribute {
    private var maxNonCompetitiveBoost: Float = Float.NEGATIVE_INFINITY
    private var competitiveTerm: ByteArray? = null

    override fun attributeInterfaces(): List<KClass<out Attribute>> =
        listOf(MaxNonCompetitiveBoostAttribute::class)

    override fun setMaxNonCompetitiveBoost(maxNonCompetitiveBoost: Float) {
        this.maxNonCompetitiveBoost = maxNonCompetitiveBoost
    }

    override fun getMaxNonCompetitiveBoost(): Float = maxNonCompetitiveBoost

    override fun setCompetitiveTerm(competitiveTerm: ByteArray?) {
        this.competitiveTerm = competitiveTerm
    }

    override fun getCompetitiveTerm(): ByteArray? = competitiveTerm

    override fun clear() {
        maxNonCompetitiveBoost = Float.NEGATIVE_INFINITY
        competitiveTerm = null
    }

    override fun clone(): AttributeImpl = MaxNonCompetitiveBoostAttributeImpl().also {
        it.maxNonCompetitiveBoost = maxNonCompetitiveBoost
        it.competitiveTerm = competitiveTerm?.copyOf()
    }

    override fun copyTo(target: AttributeImpl) {
        val t = target as MaxNonCompetitiveBoostAttribute
        t.setMaxNonCompetitiveBoost(maxNonCompetitiveBoost)
        t.setCompetitiveTerm(competitiveTerm?.copyOf())
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(
            MaxNonCompetitiveBoostAttribute::class,
            "maxNonCompetitiveBoost",
            maxNonCompetitiveBoost,
        )
        reflector.reflect(
            MaxNonCompetitiveBoostAttribute::class,
            "competitiveTerm",
            competitiveTerm,
        )
    }
}

/**
 * Enumerates terms within bounded Levenshtein / Damerau-Levenshtein edit distance of a target
 * term and assigns per-term fuzzy similarity boosts via [BoostAttribute], matching Apache Lucene's
 * `org.apache.lucene.search.FuzzyTermsEnum`.
 */
public class FuzzyTermsEnum(
    private val terms: Terms,
    private val queryTerm: String,
    private val maxEdits: Int,
    private val prefixLength: Int,
    private val transpositions: Boolean,
) : BaseTermsEnum() {
    private val downstream = terms.iterator()
    private val queryCodePoints: IntArray = queryTerm.toCodePoints()
    private var currentTerm: String? = null
    private var currentBoost: Float = 1.0f
    private var maxNonCompetitiveBoost: Float = Float.NEGATIVE_INFINITY

    /** Sets the minimum boost below which matching terms may be skipped. */
    public fun setMaxNonCompetitiveBoost(maxNonCompetitiveBoost: Float) {
        this.maxNonCompetitiveBoost = maxNonCompetitiveBoost
    }

    /** Returns the fuzzy similarity boost of the currently positioned term. */
    public fun getBoost(): Float = currentBoost

    override fun next(): String? {
        while (true) {
            val cand = downstream.next() ?: run {
                currentTerm = null
                return null
            }
            val ed = fuzzyEditDistance(queryCodePoints, cand, maxEdits, prefixLength, transpositions)
            if (ed < Int.MAX_VALUE) {
                val candLen = cand.toCodePoints().size
                val b = fuzzySimilarityBoost(queryCodePoints.size, candLen, ed)
                if (!b.isNaN() && b >= maxNonCompetitiveBoost) {
                    currentTerm = cand
                    currentBoost = b
                    return cand
                }
            }
        }
    }

    override fun seekCeil(term: String): SeekStatus = downstream.seekCeil(term).also {
        currentTerm = if (it == SeekStatus.END) null else downstream.term()
    }

    override fun term(): String = currentTerm ?: downstream.term()

    override fun docFreq(): Int = downstream.docFreq()

    override fun totalTermFreq(): Long = downstream.totalTermFreq()

    override fun postings(flags: Int): PostingsEnum = downstream.postings(flags)
}

/**
 * Multiplicity-tracking bag collection supporting duplicate occurrences, matching Apache Lucene's
 * `org.apache.lucene.search.Multiset`.
 */
public class Multiset<T> : AbstractMutableCollection<T>() {
    private val map: LinkedHashMap<T, Int> = LinkedHashMap()
    private var totalSize: Int = 0

    override val size: Int
        get() = totalSize

    override fun clear() {
        map.clear()
        totalSize = 0
    }

    override fun add(element: T): Boolean {
        map[element] = (map[element] ?: 0) + 1
        totalSize++
        return true
    }

    override fun remove(element: T): Boolean {
        val count = map[element] ?: return false
        if (count == 1) {
            map.remove(element)
        } else {
            map[element] = count - 1
        }
        totalSize--
        return true
    }

    override fun contains(element: T): Boolean = map.containsKey(element)

    override fun iterator(): MutableIterator<T> = object : MutableIterator<T> {
        private val entryIt = map.entries.iterator()
        private var currentKey: T? = null
        private var remaining = 0
        private var canRemove = false

        override fun hasNext(): Boolean = remaining > 0 || entryIt.hasNext()

        override fun next(): T {
            if (remaining == 0) {
                if (!entryIt.hasNext()) throw NoSuchElementException()
                val e = entryIt.next()
                currentKey = e.key
                remaining = e.value
            }
            remaining--
            canRemove = true
            @Suppress("UNCHECKED_CAST")
            return currentKey as T
        }

        override fun remove() {
            check(canRemove) { "next() has not been called or already removed" }
            canRemove = false
            @Suppress("UNCHECKED_CAST")
            val k = currentKey as T
            val c = map[k] ?: return
            if (c == 1) {
                entryIt.remove()
            } else {
                map[k] = c - 1
            }
            totalSize--
        }
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is Multiset<*> && totalSize == other.totalSize && map == other.map)

    override fun hashCode(): Int = map.hashCode()
}
