package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.PriorityQueue

/**
 * Input suggestion record fed into a suggester's `build` (or `add`) method.
 *
 * @property term Surface suggestion text returned to callers when matched.
 * @property weight Non-negative ranking weight; higher weights rank earlier.
 * @property payload Optional arbitrary binary payload stored alongside the suggestion.
 * @property contexts Optional context labels used by context-aware suggesters such as
 *   [AnalyzingInfixSuggester].
 */
public class SuggestEntry(
    public val term: String,
    public val weight: Long,
    public val payload: ByteArray? = null,
    public val contexts: Set<String> = emptySet(),
) {
    init {
        require(weight >= 0L) { "weight must be non-negative (got $weight)" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SuggestEntry) return false
        return term == other.term &&
            weight == other.weight &&
            contexts == other.contexts &&
            ((payload == null && other.payload == null) ||
                (payload != null && other.payload != null && payload.contentEquals(other.payload)))
    }

    override fun hashCode(): Int {
        var result = term.hashCode()
        result = 31 * result + weight.hashCode()
        result = 31 * result + (payload?.contentHashCode() ?: 0)
        result = 31 * result + contexts.hashCode()
        return result
    }

    override fun toString(): String = "SuggestEntry(term=$term, weight=$weight)"
}

/**
 * Single autocomplete suggestion returned by a suggester lookup.
 *
 * Mirrors Apache Lucene's `Lookup.LookupResult`. Natural ordering compares [key] lexicographically
 * by UTF-16 code unit.
 *
 * @property key Matched surface suggestion text.
 * @property weight Weight associated with the suggestion.
 * @property payload Optional payload stored with the suggestion, or `null` if absent.
 * @property highlightKey Optional formatted snippet highlighting matched tokens (e.g. `<b>...</b>`),
 *   populated by suggesters such as [AnalyzingInfixSuggester] when highlighting is enabled.
 * @property contexts Optional context labels associated with this suggestion, or `null` if none.
 */
public class LookupResult(
    public val key: String,
    public val weight: Long,
    public val payload: ByteArray? = null,
    public val highlightKey: String? = null,
    public val contexts: Set<String>? = null,
) : Comparable<LookupResult> {

    /** Compares [key] lexicographically by UTF-16 code unit, matching Lucene's `LookupResult`. */
    override fun compareTo(other: LookupResult): Int = key.compareTo(other.key)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LookupResult) return false
        return key == other.key &&
            weight == other.weight &&
            highlightKey == other.highlightKey &&
            contexts == other.contexts &&
            ((payload == null && other.payload == null) ||
                (payload != null && other.payload != null && payload.contentEquals(other.payload)))
    }

    override fun hashCode(): Int {
        var result = key.hashCode()
        result = 31 * result + weight.hashCode()
        result = 31 * result + (highlightKey?.hashCode() ?: 0)
        result = 31 * result + (contexts?.hashCode() ?: 0)
        result = 31 * result + (payload?.contentHashCode() ?: 0)
        return result
    }

    override fun toString(): String = "$key/$weight"
}

/**
 * Abstract base class for autocomplete and term-lookup structures, matching Apache Lucene's
 * `org.apache.lucene.search.suggest.Lookup`.
 */
public abstract class Lookup : Accountable {
    /** Builds the lookup structure from [dict] via [SuggestDictionary.getEntryIterator]. */
    public open fun build(dict: SuggestDictionary) {
        build(dict.getEntryIterator())
    }

    /** Returns the total number of suggestion entries indexed by this lookup. */
    public abstract fun getCount(): Long

    /** Builds up the internal lookup representation from [inputIterator]. */
    public abstract fun build(inputIterator: InputIterator)

    /** Looks up up to [num] completions matching [key]. */
    public open fun lookup(
        key: CharSequence,
        onlyMorePopular: Boolean,
        num: Int,
    ): List<LookupResult> = lookup(key, null, onlyMorePopular, num)

    /** Looks up up to [num] completions matching [key], optionally restricted to [contexts]. */
    public abstract fun lookup(
        key: CharSequence,
        contexts: Set<String>?,
        onlyMorePopular: Boolean,
        num: Int,
    ): List<LookupResult>

    /** Looks up completions with an optional [contextFilterQuery], returning `null` if unsupported. */
    public open fun lookup(
        key: CharSequence,
        contextFilterQuery: BooleanQuery?,
        num: Int,
        allTermsRequired: Boolean,
        doHighlight: Boolean,
    ): List<LookupResult>? = null

    /** Persists the constructed lookup structure to [output], returning `true` on success. */
    public abstract fun store(output: DataOutput): Boolean

    /** Loads a persisted lookup structure from [input], returning `true` on success. */
    public abstract fun load(input: DataInput): Boolean

    /**
     * Bounded min-heap retaining the top [size] highest-weighted [LookupResult] items, matching
     * Apache Lucene's `org.apache.lucene.search.suggest.Lookup.LookupPriorityQueue`.
     */
    public class LookupPriorityQueue(
        size: Int,
    ) : PriorityQueue<LookupResult>(
        maxSize = size,
        lessThan = LessThan { a, b -> a.weight < b.weight },
    ) {
        /**
         * Drains all queued [LookupResult] items in descending [LookupResult.weight] order.
         */
        public fun getResults(): Array<LookupResult> = drainToListHighestFirst().toTypedArray()
    }

    public companion object {
        /** Simple UTF-16 code-unit comparator matching Lucene's `Lookup.CHARSEQUENCE_COMPARATOR`. */
        public val CHARSEQUENCE_COMPARATOR: Comparator<CharSequence> =
            Comparator { o1, o2 ->
                val l1 = o1.length
                val l2 = o2.length
                val stop = minOf(l1, l2)
                for (i in 0 until stop) {
                    val diff = o1[i] - o2[i]
                    if (diff != 0) return@Comparator diff
                }
                l1 - l2
            }
    }
}
