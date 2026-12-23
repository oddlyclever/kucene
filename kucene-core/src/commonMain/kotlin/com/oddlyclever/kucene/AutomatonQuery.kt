package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.automaton.Automaton
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.LevenshteinAutomata
import com.oddlyclever.kucene.store.automaton.RegExp

/**
 * Matches documents containing terms accepted by a finite-state [Automaton] on [field], assigning a
 * constant score of `1.0` (or per-term scoring when wrapped in [MultiTermScoringQuery]), matching
 * Apache Lucene's `org.apache.lucene.search.AutomatonQuery`.
 *
 * When [isAutomatonBinary] is `false` (default), [automaton] transitions represent Unicode code
 * points and [compiled] converts them to UTF-8 byte transitions. When [isAutomatonBinary] is
 * `true`, transitions already operate on raw UTF-8/unsigned byte values (`0..255`).
 */
public class AutomatonQuery(
    /** The indexed field searched by this query. */
    public val field: String,
    /** Finite-state automaton defining the language of matching terms. */
    public val automaton: Automaton,
    /** Whether [automaton] already operates on raw bytes rather than Unicode code points. */
    public val isAutomatonBinary: Boolean = false,
) : Query {
    /** Compiled byte automaton specializing empty, match-all, singleton, and general automata. */
    public val compiled: CompiledAutomaton =
        CompiledAutomaton(automaton, finite = false, simplify = true, isBinary = isAutomatonBinary)

    /**
     * Returns `true` if the byte slice `bytes[offset until offset + length]` is accepted by
     * [compiled].
     */
    public fun matchesBytes(
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size - offset,
    ): Boolean {
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size) {
            "Invalid byte slice: offset=$offset, length=$length, size=${bytes.size}"
        }
        return when (compiled.type) {
            CompiledAutomaton.AUTOMATON_TYPE.NONE -> false
            CompiledAutomaton.AUTOMATON_TYPE.ALL -> true
            CompiledAutomaton.AUTOMATON_TYPE.SINGLE -> {
                val target = compiled.term ?: return false
                if (target.size != length) return false
                for (i in 0 until length) {
                    if (bytes[offset + i] != target[i]) return false
                }
                true
            }
            CompiledAutomaton.AUTOMATON_TYPE.NORMAL ->
                compiled.getByteRunnable()?.run(bytes, offset, length) ?: false
        }
    }

    /** Returns `true` if the UTF-8 encoding of [term] is accepted by [compiled]. */
    public fun matches(term: String): Boolean = when (compiled.type) {
        CompiledAutomaton.AUTOMATON_TYPE.NONE -> false
        CompiledAutomaton.AUTOMATON_TYPE.ALL -> true
        CompiledAutomaton.AUTOMATON_TYPE.SINGLE,
        CompiledAutomaton.AUTOMATON_TYPE.NORMAL,
        -> {
            val utf8 = term.encodeToByteArray()
            matchesBytes(utf8, 0, utf8.size)
        }
    }

    /** A constant-score weight over the field's terms that [matches] accepts, as Lucene's default rewrite scores them. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        if (compiled.type == CompiledAutomaton.AUTOMATON_TYPE.NONE) {
            ConstantIteratorWeight(this, boost, toString()) { null }
        } else {
            multiTermConstantWeight(this, boost, field, null, { false }, ::matches)
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AutomatonQuery) return false
        return field == other.field && compiled == other.compiled
    }

    override fun hashCode(): Int = 31 * field.hashCode() + compiled.hashCode()

    override fun toString(): String = buildString {
        append(field)
        append(":AutomatonQuery {\n")
        append(automaton.toString())
        append('}')
    }

    public companion object {
        /**
         * Builds an [AutomatonQuery] on [field] by parsing [pattern] with [RegExp] using
         * [syntaxFlags] and [matchFlags].
         */
        public fun fromRegExp(
            field: String,
            pattern: String,
            syntaxFlags: Int = RegExp.ALL,
            matchFlags: Int = 0,
        ): AutomatonQuery = AutomatonQuery(
            field = field,
            automaton = RegExp(pattern, syntaxFlags, matchFlags).toAutomaton(),
            isAutomatonBinary = false,
        )

        /**
         * Builds an [AutomatonQuery] on [field] matching terms within [maxEdits] (`0..2`)
         * Levenshtein (or Damerau-Levenshtein when [transpositions] is `true`) edits of [term]
         * after an exact [prefixLength]-code-point prefix.
         */
        public fun fromLevenshtein(
            field: String,
            term: String,
            maxEdits: Int = FuzzyQuery.DEFAULT_MAX_EDITS,
            prefixLength: Int = 0,
            transpositions: Boolean = true,
        ): AutomatonQuery {
            require(maxEdits in 0..FuzzyQuery.DEFAULT_MAX_EDITS) {
                "maxEdits must be in 0..${FuzzyQuery.DEFAULT_MAX_EDITS}, got $maxEdits"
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
            return AutomatonQuery(field = field, automaton = automaton, isAutomatonBinary = false)
        }
    }
}
