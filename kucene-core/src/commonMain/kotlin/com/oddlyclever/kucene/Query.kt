package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.Automaton
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.LevenshteinAutomata
import com.oddlyclever.kucene.store.automaton.Operations
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.LeafReader

/**
 * A query, matching Apache Lucene's `org.apache.lucene.search.Query`.
 *
 * Every query, built-in or written by an application, executes through the same contract: [IndexSearcher]
 * rewrites it with [rewrite] until it stops changing, checks its clause count by walking it with [visit], then
 * asks [createWeight] for a [Weight] and scores each index segment through that weight's [ScorerSupplier] and
 * [Scorer]. A query nested inside another, such as a clause of a [BooleanQuery], runs the same way. See ADR-0004.
 *
 * To add a query type, implement this interface as a value class (`equals`, `hashCode` and `toString`
 * describe the query, as in Lucene) and override [createWeight]. Override [rewrite] if the query simplifies
 * into other queries, and [visit] if it holds terms or child queries.
 */
public interface Query {
    /**
     * Creates the [Weight] that scores this query in [searcher], matching Lucene's `Query.createWeight`.
     * [scoreMode] says whether scores are needed, and [boost] multiplies every score.
     */
    public fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight

    /**
     * Returns a simpler query equivalent to this one, or this query when it is already primitive, matching
     * Lucene's `Query.rewrite(IndexSearcher)`. [IndexSearcher.rewrite] calls it until the result stops changing.
     */
    public fun rewrite(searcher: IndexSearcher): Query = this

    /**
     * Walks this query with [visitor], matching Lucene's `Query.visit`. A leaf query reports its terms through
     * [QueryVisitor.consumeTerms] or itself through [QueryVisitor.visitLeaf]; a compound query passes each child
     * a visitor from [QueryVisitor.getSubVisitor]. The default reports this query as a leaf.
     */
    public fun visit(visitor: QueryVisitor): Unit = visitBuiltIn(visitor)
}

/** Matches every indexed document with constant score `1.0`. */
public data object MatchAllDocsQuery : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        ConstantIteratorWeight(this, boost, "MatchAllDocsQuery") { DocIdSetIterator.all(it.reader.maxDoc) }
}

/** Matches no documents, like Lucene's `MatchNoDocsQuery`. */
public data object MatchNoDocsQuery : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        ConstantIteratorWeight(this, boost, "MatchNoDocsQuery") { null }
}

/** Matches documents containing any of [terms] in [field], with constant score `1.0`, like Lucene's `TermInSetQuery`. */
public data class TermInSetQuery(public val field: String, public val terms: Set<String>) : Query {
    /** The number of distinct terms, like Lucene's `TermInSetQuery.getTermsCount`. */
    public fun getTermsCount(): Long = terms.size.toLong()

    /**
     * Iterates over the UTF-8 byte encodings of [terms] in sorted unsigned byte order, matching
     * Lucene's `TermInSetQuery.getBytesRefIterator`.
     */
    public fun getBytesRefIterator(): Iterator<ByteArray> =
        terms.map { it.encodeToByteArray() }
            .sortedWith { a, b ->
                val len = minOf(a.size, b.size)
                var cmp = 0
                for (i in 0 until len) {
                    val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
                    if (d != 0) {
                        cmp = d
                        break
                    }
                }
                if (cmp != 0) cmp else a.size - b.size
            }
            .iterator()

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.termInSetLeafDocs(this))

    public companion object {
        /**
         * Wraps a [TermInSetQuery] index query with a [SortedDocValuesSetQuery] fallback in an
         * [IndexOrDocValuesQuery], matching Lucene's `TermInSetQuery.newIndexOrDocValuesQuery`.
         */
        public fun newIndexOrDocValuesQuery(
            field: String,
            terms: Collection<String>,
        ): IndexOrDocValuesQuery {
            val termSet = terms.toCollection(LinkedHashSet())
            return IndexOrDocValuesQuery(
                indexQuery = TermInSetQuery(field, termSet),
                dvQuery = SortedDocValuesSetQuery(field, termSet),
            )
        }

        /**
         * Overload accepting a [MultiTermRewrite] (kept for Lucene API compatibility alongside
         * [TermInSetQuery]) and returning an [IndexOrDocValuesQuery].
         */
        public fun newIndexOrDocValuesQuery(
            @Suppress("UNUSED_PARAMETER") rewriteMethod: MultiTermRewrite,
            field: String,
            terms: Collection<ByteArray>,
        ): IndexOrDocValuesQuery = newIndexOrDocValuesQuery(field, terms.map { it.decodeToString() })

        /** UTF-8 byte-array overload for [newIndexOrDocValuesQuery]. */
        public fun newIndexOrDocValuesQuery(
            field: String,
            terms: Collection<ByteArray>,
            @Suppress("UNUSED_PARAMETER") unused: Unit = Unit,
        ): IndexOrDocValuesQuery = newIndexOrDocValuesQuery(field, terms.map { it.decodeToString() })
    }
}

/**
 * Matches documents that have a value in [field], with constant score `1.0`, like Lucene's `FieldExistsQuery`:
 * read from norms when the field has them, otherwise from its vectors or doc values. Searching throws
 * [IllegalStateException] for a field with none of these, as Lucene does.
 */
public data class FieldExistsQuery(public val field: String) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.fieldExistsLeafDocs(field))

    public companion object {
        /**
         * Returns the [DocIdSetIterator] for [field]'s doc values in [reader], or `null` if the
         * field has no doc values, matching Lucene's `FieldExistsQuery.getDocValuesDocIdSetIterator`.
         */
        public fun getDocValuesDocIdSetIterator(field: String, reader: LeafReader): DocIdSetIterator? {
            val fieldInfo = reader.fieldInfos.fieldInfo(field) ?: return null
            return when (fieldInfo.docValuesType) {
                DocValuesType.NONE -> null
                DocValuesType.NUMERIC -> reader.numericDocValues(field)
                DocValuesType.BINARY -> reader.binaryDocValues(field)
                DocValuesType.SORTED -> reader.sortedDocValues(field)
                DocValuesType.SORTED_NUMERIC -> reader.sortedNumericDocValues(field)
                DocValuesType.SORTED_SET -> reader.sortedSetDocValues(field)
            }
        }
    }
}

/**
 * Matches documents with a numeric or sorted-numeric doc value in [field] within `[minValue, maxValue]`, with
 * constant score `1.0`, like Lucene's `NumericDocValuesField.newSlowRangeQuery` and
 * `SortedNumericDocValuesField.newSlowRangeQuery` (any of a document's values may match).
 */
public data class DocValuesRangeQuery(public val field: String, public val minValue: Long, public val maxValue: Long) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.docValuesRangeLeafDocs(this))
}

/**
 * Matches documents with a sorted or sorted-set doc value in [field] between [lowerValue] and [upperValue] in
 * UTF-8 byte order (null bounds are open), with constant score `1.0`, like Lucene's
 * `SortedDocValuesField.newSlowRangeQuery` and `SortedSetDocValuesField.newSlowRangeQuery`.
 */
public data class SortedDocValuesRangeQuery(
    public val field: String,
    public val lowerValue: String?,
    public val upperValue: String?,
    public val lowerInclusive: Boolean = true,
    public val upperInclusive: Boolean = true,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.sortedDocValuesRangeLeafDocs(this))
}

/** Matches documents containing the exact [term] in [field]. */
public data class TermQuery(
    public val field: String,
    public val term: String,
) : Query {
    /** Lucene's term weight; inside the evaluator's folded-boost scope, that boost folds in too. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        TermWeight(this, searcher, boost * searcher.foldBoost, scoreMode)
}

/** Matches documents containing any term in [field] starting with [prefix] (constant score `1.0`). */
public data class PrefixQuery(
    public val field: String,
    public val prefix: String,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        multiTermConstantWeight(this, boost, field, prefix, { !it.startsWith(prefix) }, { it.startsWith(prefix) })

    public companion object {
        /** Builds a binary automaton accepting all terms starting with [prefix], matching Lucene's `PrefixQuery.toAutomaton`. */
        public fun toAutomaton(prefix: ByteArray): Automaton {
            val numStates = prefix.size + 1
            val automaton = Automaton(numStates, numStates)
            var lastState = automaton.createState()
            for (b in prefix) {
                val state = automaton.createState()
                automaton.addTransition(lastState, state, b.toInt() and 0xFF)
                lastState = state
            }
            automaton.setAccept(lastState, true)
            automaton.addTransition(lastState, lastState, 0, 255)
            automaton.finishState()
            return automaton
        }

        /** UTF-8 string overload for [toAutomaton]. */
        public fun toAutomaton(prefix: String): Automaton = toAutomaton(prefix.encodeToByteArray())
    }
}

/**
 * Matches documents containing any term in [field] matching [pattern] (constant score `1.0`),
 * where `*` matches zero or more characters, `?` matches one character, and `\` escapes literals.
 */
public data class WildcardQuery(
    public val field: String,
    public val pattern: String,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val literal = searcher.extractWildcardPrefix(pattern)
        return multiTermConstantWeight(
            this, boost, field, literal.takeIf { it.isNotEmpty() },
            { literal.isNotEmpty() && !it.startsWith(literal) }, { matchesWildcardPattern(it, pattern) },
        )
    }

    public companion object {
        /** String-matching wildcard (`*`) matching any sequence of characters. */
        public const val WILDCARD_STRING: Char = '*'

        /** Single-character wildcard (`?`). */
        public const val WILDCARD_CHAR: Char = '?'

        /** Escape character (`\`) treating the next character as literal. */
        public const val WILDCARD_ESCAPE: Char = '\\'

        /**
         * Builds a Unicode code-point [Automaton] matching [term]'s pattern, matching Lucene's
         * `WildcardQuery.toAutomaton`.
         */
        public fun toAutomaton(
            term: QueryTerm,
            determinizeWorkLimit: Int = Operations.DEFAULT_DETERMINIZE_WORK_LIMIT,
        ): Automaton = toAutomaton(term.text, determinizeWorkLimit)

        /**
         * Builds a Unicode code-point [Automaton] matching [wildcardText], matching Lucene's
         * `WildcardQuery.toAutomaton`.
         */
        public fun toAutomaton(
            wildcardText: String,
            determinizeWorkLimit: Int = Operations.DEFAULT_DETERMINIZE_WORK_LIMIT,
        ): Automaton {
            val automata = ArrayList<Automaton>()
            var i = 0
            while (i < wildcardText.length) {
                val ch = wildcardText[i]
                val isPair = ch.isHighSurrogate() && i + 1 < wildcardText.length && wildcardText[i + 1].isLowSurrogate()
                val cp = if (isPair) {
                    val hi = ch.code
                    val lo = wildcardText[i + 1].code
                    ((hi - 0xD800) shl 10) + (lo - 0xDC00) + 0x10000
                } else {
                    ch.code
                }
                var length = if (isPair) 2 else 1
                when (cp) {
                    WILDCARD_STRING.code -> {
                        if (automata.isEmpty() || !Operations.isTotal(automata.last())) {
                            automata.add(Automata.makeAnyString())
                        }
                    }
                    WILDCARD_CHAR.code -> automata.add(Automata.makeAnyChar())
                    WILDCARD_ESCAPE.code -> {
                        if (i + length < wildcardText.length) {
                            val nextCh = wildcardText[i + length]
                            val nextPair = nextCh.isHighSurrogate() &&
                                i + length + 1 < wildcardText.length &&
                                wildcardText[i + length + 1].isLowSurrogate()
                            val nextCp = if (nextPair) {
                                val hi = nextCh.code
                                val lo = wildcardText[i + length + 1].code
                                ((hi - 0xD800) shl 10) + (lo - 0xDC00) + 0x10000
                            } else {
                                nextCh.code
                            }
                            length += if (nextPair) 2 else 1
                            automata.add(Automata.makeChar(nextCp))
                        } else {
                            automata.add(Automata.makeChar(cp))
                        }
                    }
                    else -> automata.add(Automata.makeChar(cp))
                }
                i += length
            }
            return Operations.determinize(Operations.concatenate(automata), determinizeWorkLimit)
        }
    }
}

/**
 * Matches documents containing any term in [field] within the lexicographical bounds
 * `[lowerTerm, upperTerm]` (constant score `1.0`), where `null` indicates an open bound.
 */
public data class TermRangeQuery(
    public val field: String,
    public val lowerTerm: String?,
    public val upperTerm: String?,
    public val includeLower: Boolean = true,
    public val includeUpper: Boolean = true,
) : Query {
    /** Whether [lowerTerm] itself matches, like Lucene's `TermRangeQuery.includesLower`. */
    public fun includesLower(): Boolean = includeLower

    /** Whether [upperTerm] itself matches, like Lucene's `TermRangeQuery.includesUpper`. */
    public fun includesUpper(): Boolean = includeUpper

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        multiTermConstantWeight(
            this, boost, field, lowerTerm,
            { term -> upperTerm != null && term.compareTo(upperTerm).let { if (includeUpper) it > 0 else it >= 0 } },
            { matchesTermRange(it, lowerTerm, upperTerm, includeLower, includeUpper) },
        )

    public companion object {
        /** Constructs a UTF-8 [TermRangeQuery], matching Lucene's `TermRangeQuery.newStringRange`. */
        public fun newStringRange(
            field: String,
            lowerTerm: String?,
            upperTerm: String?,
            includeLower: Boolean,
            includeUpper: Boolean,
        ): TermRangeQuery = TermRangeQuery(field, lowerTerm, upperTerm, includeLower, includeUpper)

        /** Constructs a scored [MultiTermScoringQuery] over a [TermRangeQuery], matching Lucene's `TermRangeQuery.newStringRange`. */
        public fun newStringRange(
            field: String,
            lowerTerm: String?,
            upperTerm: String?,
            includeLower: Boolean,
            includeUpper: Boolean,
            rewriteMethod: MultiTermRewrite,
        ): MultiTermScoringQuery =
            MultiTermScoringQuery(TermRangeQuery(field, lowerTerm, upperTerm, includeLower, includeUpper), rewriteMethod)

        /** Builds a binary interval automaton over `[lowerTerm, upperTerm]`, matching Lucene's `TermRangeQuery.toAutomaton`. */
        public fun toAutomaton(
            lowerTerm: ByteArray?,
            upperTerm: ByteArray?,
            includeLower: Boolean,
            includeUpper: Boolean,
        ): Automaton = if (lowerTerm == null && upperTerm == null) {
            Automata.makeAnyBinary()
        } else {
            Automata.makeBinaryInterval(lowerTerm, includeLower, upperTerm, includeUpper)
        }

        /** UTF-8 string overload for [toAutomaton]. */
        public fun toAutomaton(
            lowerTerm: String?,
            upperTerm: String?,
            includeLower: Boolean,
            includeUpper: Boolean,
        ): Automaton = toAutomaton(
            lowerTerm?.encodeToByteArray(),
            upperTerm?.encodeToByteArray(),
            includeLower,
            includeUpper,
        )
    }
}

/** Wraps [query] and multiplies its document scores by [boost]. */
public data class BoostQuery(
    public val query: Query,
    public val boost: Float,
) : Query {
    init {
        require(boost.isFinite() && boost >= 0.0f) {
            "boost must be finite and non-negative, got $boost"
        }
    }

    /** Passes this boost, multiplied into [boost], to the wrapped query's weight, as Lucene's `BoostQuery` does. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(query, scoreMode, this.boost * boost)
}

/** Wraps [query] and assigns a constant score of `1.0` to every matching document, stripping inner scores. */
public data class ConstantScoreQuery(
    public val query: Query,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        ConstantScoreQueryWeight(this, searcher.createWeight(query, ScoreMode.COMPLETE_NO_SCORES, 1f), boost)
}

/**
 * Matches documents where [terms] appear in [field] at relative [positions] within [slop] edit
 * distance (`0` requires exact relative positions).
 *
 * By default [positions] assigns sequential `0 until terms.size`. Passing explicit non-decreasing
 * [positions] preserves position gaps produced by filters such as stop-word removal.
 */
public data class PhraseQuery(
    public val field: String,
    public val terms: List<String>,
    public val slop: Int = 0,
    public val positions: List<Int> = List(terms.size) { it },
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        if (terms.size == 1) return searcher.createWeight(TermQuery(field, terms[0]), scoreMode, boost)
        return searcher.withFoldedBoost(boost) {
            LeafScoresWeight(this, searcher.phraseLeafScoring(this)) { ctx, doc ->
                searcher.withFoldedBoost(boost) { searcher.explainLeafDoc(this, ctx, doc) }
            }
        }
    }

    init {
        require(slop >= 0) { "slop must be non-negative" }
        require(positions.size == terms.size) {
            "positions size (${positions.size}) must match terms size (${terms.size})"
        }
        for (i in 1 until positions.size) {
            require(positions[i] >= positions[i - 1]) {
                "positions must be non-decreasing: ${positions[i - 1]} > ${positions[i]} at index $i"
            }
        }
    }

    /**
     * Mutable builder for constructing a [PhraseQuery], matching Lucene's `PhraseQuery.Builder`.
     */
    public class Builder {
        private var slop: Int = 0
        private var maxTerms: Int = Int.MAX_VALUE
        private var field: String? = null
        private val terms: ArrayList<String> = ArrayList()
        private val positions: ArrayList<Int> = ArrayList()

        /** Sets the phrase edit-distance slop (default `0`). */
        public fun setSlop(slop: Int): Builder = apply {
            require(slop >= 0) { "slop must be >= 0, got $slop" }
            this.slop = slop
        }

        /**
         * Limits the total number of terms allowed in this builder (`> 0`), matching Lucene's
         * `PhraseQuery.Builder.setMaxTerms`. Throws [IllegalArgumentException] once exceeded.
         */
        public fun setMaxTerms(maxTerms: Int): Builder = apply {
            require(maxTerms > 0) { "maxTerms must be > 0, got $maxTerms" }
            this.maxTerms = maxTerms
        }

        /** Appends [term] on [field] immediately after the previous term's position. */
        public fun add(field: String, term: String): Builder {
            val nextPos = if (positions.isEmpty()) 0 else positions.last() + 1
            return add(field, term, nextPos)
        }

        /** Appends [term] on [field] at [position]. */
        public fun add(field: String, term: String, position: Int): Builder {
            require(position >= 0) { "position must be >= 0, got $position" }
            if (terms.size >= maxTerms) {
                throw IllegalArgumentException("PhraseQuery cannot have more than $maxTerms terms")
            }
            val currentField = this.field
            if (currentField == null) {
                this.field = field
            } else {
                require(currentField == field) {
                    "All terms must be on the same field: expected '$currentField', got '$field'"
                }
            }
            if (positions.isNotEmpty()) {
                val prev = positions.last()
                require(position >= prev) { "positions must be non-decreasing: $prev > $position" }
            }
            terms.add(term)
            positions.add(position)
            return this
        }

        /** Appends [term] immediately after the previous term's position. */
        public fun add(term: QueryTerm): Builder = add(term.field, term.text)

        /** Appends [term] at explicit [position]. */
        public fun add(term: QueryTerm, position: Int): Builder = add(term.field, term.text, position)

        /** Builds the configured [PhraseQuery]. */
        public fun build(): PhraseQuery {
            val f = field ?: ""
            return PhraseQuery(field = f, terms = terms.toList(), slop = slop, positions = positions.toList())
        }
    }
}

/**
 * Generalized [PhraseQuery] allowing multiple alternative terms at each position slot in
 * [termArrays] (logical OR of terms within each slot, matching Apache Lucene's `MultiPhraseQuery`).
 *
 * When [termArrays] is empty or contains an empty slot, no documents match. When [termArrays] has a
 * single slot, it evaluates as a disjunction (`Should`) of [TermQuery] clauses.
 */
public data class MultiPhraseQuery(
    public val field: String,
    public val termArrays: List<List<String>>,
    public val slop: Int = 0,
    public val positions: List<Int> = List(termArrays.size) { it },
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        if (termArrays.size == 1 && termArrays[0].isNotEmpty()) {
            val disjunction = BooleanQuery(termArrays[0].map { BooleanClause(TermQuery(field, it), Occur.Should) })
            return searcher.createWeight(disjunction, scoreMode, boost)
        }
        return searcher.withFoldedBoost(boost) {
            LeafScoresWeight(this, searcher.multiPhraseLeafScoring(this)) { ctx, doc ->
                searcher.withFoldedBoost(boost) { searcher.explainLeafDoc(this, ctx, doc) }
            }
        }
    }

    init {
        require(slop >= 0) { "slop must be non-negative" }
        require(positions.size == termArrays.size) {
            "positions size (${positions.size}) must match termArrays size (${termArrays.size})"
        }
        for (i in 1 until positions.size) {
            require(positions[i] >= positions[i - 1]) {
                "positions must be non-decreasing: ${positions[i - 1]} > ${positions[i]} at index $i"
            }
        }
    }

    /**
     * Mutable builder for constructing a [PhraseQuery], matching Lucene's `PhraseQuery.Builder`.
     */
    public class Builder {
        private var slop: Int = 0
        private var maxTerms: Int = Int.MAX_VALUE
        private var field: String? = null
        private val terms: ArrayList<String> = ArrayList()
        private val positions: ArrayList<Int> = ArrayList()

        /** Sets the phrase edit-distance slop (default `0`). */
        public fun setSlop(slop: Int): Builder = apply {
            require(slop >= 0) { "slop must be >= 0, got $slop" }
            this.slop = slop
        }

        /**
         * Limits the total number of terms allowed in this builder (`> 0`), matching Lucene's
         * `PhraseQuery.Builder.setMaxTerms`. Throws [IllegalArgumentException] once exceeded.
         */
        public fun setMaxTerms(maxTerms: Int): Builder = apply {
            require(maxTerms > 0) { "maxTerms must be > 0, got $maxTerms" }
            this.maxTerms = maxTerms
        }

        /** Appends [term] on [field] immediately after the previous term's position. */
        public fun add(field: String, term: String): Builder {
            val nextPos = if (positions.isEmpty()) 0 else positions.last() + 1
            return add(field, term, nextPos)
        }

        /** Appends [term] on [field] at [position]. */
        public fun add(field: String, term: String, position: Int): Builder {
            require(position >= 0) { "position must be >= 0, got $position" }
            if (terms.size >= maxTerms) {
                throw IllegalArgumentException("PhraseQuery cannot have more than $maxTerms terms")
            }
            val currentField = this.field
            if (currentField == null) {
                this.field = field
            } else {
                require(currentField == field) {
                    "All terms must be on the same field: expected '$currentField', got '$field'"
                }
            }
            if (positions.isNotEmpty()) {
                val prev = positions.last()
                require(position >= prev) { "positions must be non-decreasing: $prev > $position" }
            }
            terms.add(term)
            positions.add(position)
            return this
        }

        /** Appends [term] immediately after the previous term's position. */
        public fun add(term: QueryTerm): Builder = add(term.field, term.text)

        /** Appends [term] at explicit [position]. */
        public fun add(term: QueryTerm, position: Int): Builder = add(term.field, term.text, position)

        /** Builds the configured [PhraseQuery]. */
        public fun build(): PhraseQuery {
            val f = field ?: ""
            return PhraseQuery(field = f, terms = terms.toList(), slop = slop, positions = positions.toList())
        }
    }
}

/**
 * Optimized [PhraseQuery] for fixed-size [n]-grams that keeps every `n`-th term plus the final
 * term when `slop == 0`, `n >= 2`, `terms.size >= 3`, and positions are consecutive, matching
 * Apache Lucene's `NGramPhraseQuery`.
 */
public data class NGramPhraseQuery(
    public val n: Int,
    public val phraseQuery: PhraseQuery,
) : Query {
    /** Scores as the phrase query of n-grams it rewrites to. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(rewrite(), scoreMode, boost)


    /** Terms from the underlying [phraseQuery]. */
    public val terms: List<String> get() = phraseQuery.terms

    /** Relative term positions from the underlying [phraseQuery]. */
    public val positions: List<Int> get() = phraseQuery.positions

    /**
     * Rewrites to a pruned [PhraseQuery] keeping `i % n == 0 || i == lastIndex` when optimizable,
     * otherwise returning [phraseQuery] unchanged.
     */
    public fun rewrite(): PhraseQuery {
        val ts = phraseQuery.terms
        val ps = phraseQuery.positions
        var isOptimizable = phraseQuery.slop == 0 && n >= 2 && ts.size >= 3
        if (isOptimizable) {
            for (i in 1 until ps.size) {
                if (ps[i] != ps[i - 1] + 1) {
                    isOptimizable = false
                    break
                }
            }
        }
        if (!isOptimizable) return phraseQuery
        val keptTerms = ArrayList<String>()
        val keptPositions = ArrayList<Int>()
        for (i in ts.indices) {
            if (i % n == 0 || i == ts.lastIndex) {
                keptTerms.add(ts[i])
                keptPositions.add(i)
            }
        }
        return PhraseQuery(phraseQuery.field, keptTerms, slop = 0, positions = keptPositions)
    }
}

/** How a clause participates in a [BooleanQuery]. */
public enum class Occur {
    /** Must match; contributes to score. */
    Must,

    /** Must match, like [Must], without contributing to score. */
    Filter,

    /** Optional; boosts score when present, and at least one [Should] must match if there are no [Must] or [Filter] clauses. */
    Should,

    /** Must not match; excludes matching documents. */
    MustNot,
}

/** One clause inside a [BooleanQuery]. */
public data class BooleanClause(
    public val query: Query,
    public val occur: Occur,
) {
    /** Whether the clause must not match, like Lucene's `BooleanClause.isProhibited`. */
    public fun isProhibited(): Boolean = occur == Occur.MustNot

    /** Whether the clause must match, like Lucene's `BooleanClause.isRequired`. */
    public fun isRequired(): Boolean = occur == Occur.Must || occur == Occur.Filter

    /** Whether the clause contributes to the score, like Lucene's `BooleanClause.isScoring`. */
    public fun isScoring(): Boolean = occur == Occur.Must || occur == Occur.Should
}

/**
 * Combines multiple [clauses] using boolean logic and sums scores across matching positive clauses. With
 * [minimumNumberShouldMatch] above zero, at least that many [Occur.Should] clauses must match, as in Lucene's
 * `BooleanQuery.Builder.setMinimumNumberShouldMatch`. Throws [IndexSearcher.TooManyClauses] when there are more
 * than [IndexSearcher.maxClauseCount] clauses, as Lucene's builder does.
 */
public data class BooleanQuery(
    public val clauses: List<BooleanClause>,
    public val minimumNumberShouldMatch: Int = 0,
) : Query, Iterable<BooleanClause> {
    /** Iterates over [clauses] in declaration order, matching Lucene's `BooleanQuery.iterator`. */
    override fun iterator(): Iterator<BooleanClause> = clauses.iterator()

    /** The queries of the clauses with [occur], in order, as Lucene's `BooleanQuery.getClauses(Occur)`. */
    public fun getClauses(occur: Occur): List<Query> = clauses.filter { it.occur == occur }.map { it.query }
    init {
        require(minimumNumberShouldMatch >= 0) { "minimumNumberShouldMatch must be >= 0, got $minimumNumberShouldMatch" }
        if (clauses.size > IndexSearcher.maxClauseCount) throw IndexSearcher.TooManyClauses()
    }

    public companion object {
        /** Builds a [BooleanQuery] from the given [clauses]. */
        public fun of(vararg clauses: BooleanClause): BooleanQuery = BooleanQuery(clauses.toList())
    }

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        BooleanWeight(flattened(), searcher, scoreMode, boost)

    /**
     * Rewrites each clause, then inlines nested pure disjunctions into a pure disjunction, as Lucene's
     * `BooleanQuery.rewrite` does, so their scores add in one sum.
     */
    override fun rewrite(searcher: IndexSearcher): Query {
        val rewritten = copy(clauses = clauses.map { it.copy(query = it.query.rewrite(searcher)) })
        return if (rewritten == this) flattened() else rewritten
    }

    /** This query with nested pure disjunctions inlined when it is itself a pure disjunction, as Lucene flattens them. */
    internal fun flattened(): BooleanQuery {
        if (minimumNumberShouldMatch != 0 || clauses.any { it.occur != Occur.Should }) return this
        if (clauses.none { isPureDisjunction(it.query) }) return this
        val out = ArrayList<BooleanClause>()
        for (c in clauses) {
            val q = c.query
            if (q is BooleanQuery && isPureDisjunction(q)) out.addAll(q.flattened().clauses) else out.add(c)
        }
        return BooleanQuery(out)
    }

    private fun isPureDisjunction(q: Query): Boolean =
        q is BooleanQuery && q.minimumNumberShouldMatch == 0 && q.clauses.isNotEmpty() && q.clauses.all { it.occur == Occur.Should }
}

/**
 * Matches terms within [maxEdits] edits (Damerau-Levenshtein when [transpositions] is `true`,
 * classic Levenshtein otherwise) of [term] in [field], matching Lucene's `FuzzyQuery`.
 *
 * Uses Lucene's default `TopTermsBlendedFreqScoringRewrite` (`BlendedTermQuery.BOOLEAN_REWRITE`:
 * max DF across expanded terms, summing per-term weighted BM25 scores, keeping up to [maxExpansions]
 * top terms sorted by boost descending then term ascending).
 */
public data class FuzzyQuery(
    public val field: String,
    public val term: String,
    public val maxEdits: Int = DEFAULT_MAX_EDITS,
    public val prefixLength: Int = DEFAULT_PREFIX_LENGTH,
    public val maxExpansions: Int = DEFAULT_MAX_EXPANSIONS,
    public val transpositions: Boolean = DEFAULT_TRANSPOSITIONS,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.fuzzyWeight(this, scoreMode, boost)


    init {
        require(maxEdits in 0..DEFAULT_MAX_EDITS) { "maxEdits must be in 0..$DEFAULT_MAX_EDITS, got $maxEdits" }
        require(prefixLength >= 0) { "prefixLength must be >= 0, got $prefixLength" }
        require(maxExpansions > 0) { "maxExpansions must be > 0, got $maxExpansions" }
    }

    /**
     * Returns `true` if [candidate] falls within [maxEdits] of [term] respecting [prefixLength],
     * [transpositions], and Lucene's similarity threshold (`ed < min(len(term), len(candidate))` when `ed > 0`).
     */
    public fun matches(candidate: String): Boolean {
        val qcp = term.toCodePoints()
        val ed = fuzzyEditDistance(qcp, candidate, maxEdits, prefixLength, transpositions)
        return !fuzzySimilarityBoost(qcp.size, candidate.toCodePoints().size, ed).isNaN()
    }

    /** Returns the compiled automaton matching terms for this query, like Lucene's `FuzzyQuery.getAutomata`. */
    public fun getAutomata(): CompiledAutomaton =
        getFuzzyAutomaton(term, maxEdits, prefixLength, transpositions)

    public companion object {
        /** Maximum edit distance supported by [FuzzyQuery] (`2`). */
        public const val DEFAULT_MAX_EDITS: Int = 2

        /** Default non-fuzzy prefix length (`0`). */
        public const val DEFAULT_PREFIX_LENGTH: Int = 0

        /** Default maximum number of expanded terms (`50`). */
        public const val DEFAULT_MAX_EXPANSIONS: Int = 50

        /** Whether adjacent transpositions count as a single edit by default (`true`). */
        public const val DEFAULT_TRANSPOSITIONS: Boolean = true

        /**
         * Returns the default [MultiTermRewrite] keeping up to [maxExpansions] terms, matching
         * Lucene's `FuzzyQuery.defaultRewriteMethod`.
         */
        public fun defaultRewriteMethod(maxExpansions: Int): MultiTermRewrite =
            MultiTermRewrite.TopTermsBlendedFreqScoring(maxExpansions)

        /**
         * Builds the [CompiledAutomaton] matching terms within [maxEdits] edits of [term] with
         * [prefixLength] exact prefix code points, matching Lucene's `FuzzyQuery.getFuzzyAutomaton`.
         */
        public fun getFuzzyAutomaton(
            term: String,
            maxEdits: Int,
            prefixLength: Int,
            transpositions: Boolean,
        ): CompiledAutomaton {
            require(maxEdits in 0..DEFAULT_MAX_EDITS) {
                "maxEdits must be in 0..$DEFAULT_MAX_EDITS, got $maxEdits"
            }
            require(prefixLength >= 0) { "prefixLength must be >= 0, got $prefixLength" }
            var splitIdx = 0
            var cpCount = 0
            while (splitIdx < term.length && cpCount < prefixLength) {
                val ch = term[splitIdx]
                splitIdx += if (ch.isHighSurrogate() && splitIdx + 1 < term.length && term[splitIdx + 1].isLowSurrogate()) 2 else 1
                cpCount++
            }
            val prefix = term.substring(0, splitIdx)
            val suffix = term.substring(splitIdx)
            val automaton = checkNotNull(LevenshteinAutomata(suffix, transpositions).toAutomaton(maxEdits, prefix)) {
                "Unsupported maxEdits=$maxEdits"
            }
            return CompiledAutomaton(automaton)
        }

        /**
         * Converts a similarity float threshold `[0.0, 1.0)` or explicit integer edit count `>= 1.0`
         * into an edit distance in `0..2`, matching Lucene's `FuzzyQuery.floatToEdits`.
         */
        public fun floatToEdits(minimumSimilarity: Float, termLen: Int): Int =
            when {
                minimumSimilarity >= 1.0f -> minOf(minimumSimilarity.toInt(), DEFAULT_MAX_EDITS)
                minimumSimilarity == 0.0f -> 0
                else -> minOf(((1.0 - minimumSimilarity) * termLen).toInt(), DEFAULT_MAX_EDITS)
            }
    }
}

/**
 * Matches documents matching any of [disjuncts], scoring as:
 * `(scoreMax + otherScoreSum * tieBreakerMultiplier).toFloat().toDouble()`.
 */
public data class DisjunctionMaxQuery(
    public val disjuncts: List<Query>,
    public val tieBreakerMultiplier: Float = 0.0f,
) : Query, Iterable<Query> {
    /** Iterates over [disjuncts] in declaration order, matching Lucene's `DisjunctionMaxQuery.iterator`. */
    override fun iterator(): Iterator<Query> = disjuncts.iterator()
    /** Scores the best disjunct plus the others times the tie-breaker, the boost passed to each disjunct as in Lucene. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        disjunctionMaxWeight(searcher, this, scoreMode, boost)


    init {
        require(!tieBreakerMultiplier.isNaN() && tieBreakerMultiplier >= 0.0f) {
            "tieBreakerMultiplier must be non-negative, got $tieBreakerMultiplier"
        }
    }
}

/**
 * Matches documents whose indexed integer point (`IntPointField` or `LongPointField`) in [field]
 * lies within `[minValue, maxValue]` inclusive, scoring `1.0`.
 */
public data class LongRangeQuery(
    public val field: String,
    public val minValue: Long,
    public val maxValue: Long,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        ConstantIteratorWeight(this, boost, toString()) { it.reader.longPointRange(field, minValue, maxValue) }


    public companion object {
        /** Exact-value 64-bit integer point query matching `point == value`. */
        public fun newExactQuery(field: String, value: Long): LongRangeQuery =
            LongRangeQuery(field, value, value)

        /** 32-bit integer inclusive range query backed by 64-bit integer point storage. */
        public fun intRange(field: String, minValue: Int, maxValue: Int): LongRangeQuery =
            LongRangeQuery(field, minValue.toLong(), maxValue.toLong())

        /** Exact-value 32-bit integer point query matching `point == value`. */
        public fun newExactIntQuery(field: String, value: Int): LongRangeQuery =
            LongRangeQuery(field, value.toLong(), value.toLong())
    }
}

/**
 * Matches documents whose indexed floating-point value ([DoublePointField]) in [field] lies
 * within `[minValue, maxValue]` inclusive, scoring `1.0`.
 */
public data class DoubleRangeQuery(
    public val field: String,
    public val minValue: Double,
    public val maxValue: Double,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        ConstantIteratorWeight(this, boost, toString()) { it.reader.doublePointRange(field, minValue, maxValue) }


    public companion object {
        /** Exact-value double point query matching `point == value`. */
        public fun newExactQuery(field: String, value: Double): DoubleRangeQuery =
            DoubleRangeQuery(field, value, value)
    }
}

/**
 * Matches indexed terms in [field] whose full text matches the regular expression [pattern],
 * scoring matching documents with a constant score of `1.0` (boosted via [BoostQuery]).
 */
public data class RegexpQuery(
    public val field: String,
    public val pattern: String,
    public val caseInsensitive: Boolean = false,
) : Query {
    private val compiled: Regex = compileLuceneRegex(pattern, caseInsensitive)

    /** Returns `true` if the entire [candidate] term matches [pattern]. */
    public fun matches(candidate: String): Boolean = compiled.matches(candidate)

    /** The regular expression, like Lucene's `RegexpQuery.getRegexp`. */
    public fun getRegexp(): String = pattern

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        multiTermConstantWeight(this, boost, field, null, { false }, ::matches)
}

/**
 * BM25F: scores [terms] as if [fields] were one field, like Lucene's sandbox `CombinedFieldQuery`. Each field's
 * term frequency and length count [fields]' weight times over (weights must be at least `1`), and document
 * frequency is the highest of any field's. The fields must all have norms, or all omit them.
 */
public data class CombinedFieldQuery(public val terms: Set<String>, public val fields: Map<String, Float>) : Query {
    /** Builds a [CombinedFieldQuery], like Lucene's `CombinedFieldQuery.Builder`. */
    public class Builder {
        private val fields = LinkedHashMap<String, Float>()
        private val terms = LinkedHashSet<String>()

        /** Adds [field] with [weight] (at least `1`). */
        public fun addField(field: String, weight: Float = 1f): Builder = apply { fields[field] = weight }

        /** Adds [term] to search for in every field. */
        public fun addTerm(term: String): Builder = apply { terms += term }

        /** The query built so far. */
        public fun build(): CombinedFieldQuery = CombinedFieldQuery(terms.toSet(), fields.toMap())
    }

    /** Scores BM25F with the boost folded into the similarity weight. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, 1f, searcher.withFoldedBoost(boost) { searcher.scoreCombinedField(this) })


    init {
        for ((field, weight) in fields) require(weight >= 1) { "weight must be greater or equal to 1, got $weight for $field" }
    }
}

/**
 * Matches documents containing any of [terms] in [field] and scores them as one term, like Lucene's
 * `SynonymQuery`: the document frequency is the largest of the terms', the total term frequency
 * their sum, and a document's frequency the sum of each matching term's frequency times its boost.
 * Each boost must lie in `(0, 1]`. Terms are kept sorted, so equality does not depend on their order.
 */
public class SynonymQuery(
    public val field: String,
    terms: Map<String, Float>,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.withFoldedBoost(boost) {
            LeafScoresWeight(this, searcher.synonymLeafScoring(this)) { ctx, doc ->
                searcher.withFoldedBoost(boost) { searcher.explainLeafDoc(this, ctx, doc) }
            }
        }


    /** The terms and their boosts, sorted by term. */
    public val terms: Map<String, Float>

    init {
        for ((term, boost) in terms) {
            require(!boost.isNaN() && boost > 0f && boost <= 1f) { "boost must be a positive float between 0 (exclusive) and 1 (inclusive), got $boost for $term" }
        }
        this.terms = LinkedHashMap<String, Float>().apply { for (t in terms.keys.sorted()) put(t, terms.getValue(t)) }
    }

    /** A synonym query over [terms], each with boost `1`. */
    public constructor(field: String, terms: Collection<String>) : this(field, terms.associateWith { 1f })

    override fun equals(other: Any?): Boolean = other is SynonymQuery && field == other.field && terms == other.terms

    override fun hashCode(): Int = field.hashCode() * 31 + terms.hashCode()

    override fun toString(): String = terms.entries.joinToString(" ", "Synonym(", ")") { (t, b) -> if (b != 1f) "$field:$t^$b" else "$field:$t" }
}

/** How a [BlendedTermQuery] combines its per-term queries, like Lucene's `BlendedTermQuery.RewriteMethod`. */
public sealed interface BlendedRewrite {
    /** A [BooleanQuery] of SHOULD clauses: scores add up. */
    public data object Boolean : BlendedRewrite

    /** A [DisjunctionMaxQuery] with [tieBreakerMultiplier]. Lucene's default uses `0.01`. */
    public data class DisjunctionMax(public val tieBreakerMultiplier: Float = 0.01f) : BlendedRewrite
}

/**
 * Scores each of [terms] (each a field and term, with a boost) as a [TermQuery] whose statistics are
 * blended, like Lucene's `BlendedTermQuery`: every term takes the largest document frequency and the
 * summed total term frequency of all of them, and its own field's norms. The per-term queries are then
 * combined by [rewrite]. Terms are sorted by field and term, as Lucene sorts them.
 */
public class BlendedTermQuery(
    terms: List<Pair<TermQuery, Float>>,
    public val rewrite: BlendedRewrite = BlendedRewrite.DisjunctionMax(),
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.blendedWeight(this, scoreMode, boost)


    /** The terms and their boosts, sorted by field then term. */
    public val terms: List<Pair<TermQuery, Float>> = terms.sortedWith(compareBy<Pair<TermQuery, Float>> { it.first.field }.thenBy { it.first.term })

    override fun equals(other: Any?): Boolean = other is BlendedTermQuery && terms == other.terms && rewrite == other.rewrite

    override fun hashCode(): Int = terms.hashCode() * 31 + rewrite.hashCode()

    override fun toString(): String = terms.joinToString(" ", "Blended(", ")") { (q, b) -> if (b != 1f) "(${q.field}:${q.term})^$b" else "${q.field}:${q.term}" }
}

/** How a [MultiTermScoringQuery] turns its matching terms into a scored query, like Lucene's `MultiTermQuery.RewriteMethod`. */
public sealed interface MultiTermRewrite {
    /** Lucene's `SCORING_BOOLEAN_REWRITE`: a SHOULD [TermQuery] per matching term, scores summed. */
    public data object ScoringBoolean : MultiTermRewrite

    /** Lucene's `TopTermsScoringBooleanQueryRewrite`: like [ScoringBoolean] over at most [size] terms, the first in term order. */
    public data class TopTermsScoringBoolean(public val size: Int) : MultiTermRewrite {
        init {
            require(size >= 1) { "size must be at least 1, got $size" }
        }
    }

    /**
     * Lucene's `TopTermsBoostOnlyBooleanQueryRewrite`: at most [size] terms, the first in term order, each a constant
     * score carrying only its term boost (1 for every term of a non-fuzzy query), summed.
     */
    public data class TopTermsBoostOnlyBoolean(public val size: Int) : MultiTermRewrite {
        init {
            require(size >= 1) { "size must be at least 1, got $size" }
        }
    }

    /**
     * Lucene's `TopTermsBlendedFreqScoringRewrite`: at most [size] terms, the first in term order, scored as a
     * [BlendedTermQuery] with the boolean rewrite (shared document frequency and total term frequency).
     */
    public data class TopTermsBlendedFreqScoring(public val size: Int) : MultiTermRewrite {
        init {
            require(size >= 1) { "size must be at least 1, got $size" }
        }
    }
}

/**
 * Scores a [PrefixQuery], [WildcardQuery], [RegexpQuery], [AutomatonQuery] or [TermRangeQuery] by its
 * matching terms instead of with a constant score, like setting a scoring rewrite method on Lucene's
 * `MultiTermQuery`. The terms are the field's indexed terms (with live postings) that [query] accepts,
 * in UTF-8 byte order.
 */
public data class MultiTermScoringQuery(public val query: Query, public val rewrite: MultiTermRewrite) : Query {
    /** Scores as the term query its rewrite method expands it to. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(searcher.multiTermRewrite(this), scoreMode, boost)


    init {
        require(
            query is PrefixQuery ||
                query is WildcardQuery ||
                query is RegexpQuery ||
                query is AutomatonQuery ||
                query is TermRangeQuery,
        ) {
            "MultiTermScoringQuery needs a prefix, wildcard, regexp, automaton or term-range query, got $query"
        }
    }

    /** The field [query] searches. */
    public val field: String
        get() = when (query) {
            is PrefixQuery -> query.field
            is WildcardQuery -> query.field
            is RegexpQuery -> query.field
            is AutomatonQuery -> query.field
            is TermRangeQuery -> query.field
            else -> error("unreachable: $query")
        }
}

/**
 * Matches documents with a point in [field] whose packed value passes [test], with a constant score of 1.
 * An extension hook: modules outside kucene-core (spatial queries, say) build their point queries from it,
 * since [Query] is sealed. Every indexed point of the field is visited, so the cost is linear in the field's
 * point count; deleted documents never match. [description] names the query in `toString` and explanations.
 */
public open class PointPredicateQuery(
    public val field: String,
    public val description: String,
    public val test: (packedValue: ByteArray) -> Boolean,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost) { ctx ->
            val docs = HashSet<Int>()
            ctx.reader.visitPoints(field) { d, packed -> if (test(packed)) docs.add(d) }
            docs.asSequence()
        }


    override fun toString(): String = "PointPredicateQuery($field, $description)"
}
