package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MatchNoDocsQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Context-aware infix suggester that matches prefix or whole tokens anywhere inside analyzed
 * suggestion strings and ranks results by descending weight.
 *
 * Mirrors Apache Lucene's `AnalyzingInfixSuggester`: supports whole-token matches, final-token
 * prefix matching (unless the query has trailing discarded characters such as whitespace), optional
 * context filtering, incremental additions via [add], and optional HTML bold highlighting (`<b>...</b>`)
 * in [LookupResult.highlightKey].
 *
 * @property indexAnalyzer [Analyzer] used to tokenize indexed suggestion terms.
 * @property queryAnalyzer [Analyzer] used to tokenize lookup queries and produce highlights.
 * @property minPrefixChars Minimum prefix length configuration value (retained for API parity).
 * @property allTermsRequired Default behavior specifying whether all analyzed query tokens must
 *   match (`true`) or any token may match (`false`).
 * @property highlight Default setting controlling whether [LookupResult.highlightKey] is populated.
 */
public open class AnalyzingInfixSuggester(
    public val indexAnalyzer: Analyzer = StandardAnalyzer,
    public val queryAnalyzer: Analyzer = indexAnalyzer,
    public val minPrefixChars: Int = DEFAULT_MIN_PREFIX_CHARS,
    public val allTermsRequired: Boolean = DEFAULT_ALL_TERMS_REQUIRED,
    public val highlight: Boolean = DEFAULT_HIGHLIGHT,
) : AutoCloseable {
    private val indexedEntries = ArrayList<IndexedEntry>()
    private var built: Boolean = false
    private var closed: Boolean = false
    protected var hasPayloads: Boolean = false
        private set
    protected var hasContexts: Boolean = false
        private set

    /** Total number of entries currently stored in this suggester. */
    public val count: Long
        get() = indexedEntries.size.toLong()

    init {
        require(minPrefixChars >= 0) {
            "minPrefixChars must be >= 0 (got $minPrefixChars)"
        }
    }

    /**
     * Replaces all entries and builds the suggester index from [entries].
     */
    public fun build(entries: Iterable<SuggestEntry>) {
        closed = false
        indexedEntries.clear()
        val list = entries.toList()
        hasPayloads = list.any { it.payload != null }
        hasContexts = list.any { it.contexts.isNotEmpty() }
        for (entry in list) {
            appendInternal(entry)
        }
        built = true
    }

    /**
     * Incrementally adds a single [entry] to this suggester. May be called after [build] (or on an
     * empty instance to add suggestions incrementally).
     */
    public fun add(entry: SuggestEntry) {
        closed = false
        if (!built) {
            built = true
        }
        if (entry.payload != null) {
            hasPayloads = true
        }
        if (entry.contexts.isNotEmpty()) {
            hasContexts = true
        }
        appendInternal(entry)
    }

    /**
     * Incrementally adds a suggestion with [text], optional [contexts], [weight], and optional
     * [payload], matching Apache Lucene's `AnalyzingInfixSuggester.add(BytesRef, Set, long, BytesRef)`.
     */
    public fun add(
        text: String,
        contexts: Set<String>?,
        weight: Long,
        payload: ByteArray?,
    ) {
        add(
            SuggestEntry(
                term = text,
                weight = weight,
                payload = payload,
                contexts = contexts ?: emptySet(),
            ),
        )
    }

    /**
     * Replaces any previously indexed suggestion with the exact same `term` as [entry], or adds
     * [entry] if none exists, matching Apache Lucene's `AnalyzingInfixSuggester.update`.
     */
    public fun update(entry: SuggestEntry) {
        closed = false
        indexedEntries.removeAll { it.entry.term == entry.term }
        add(entry)
    }

    /**
     * Replaces any previously indexed suggestion matching [text] with updated [contexts], [weight],
     * and [payload], matching Apache Lucene's `AnalyzingInfixSuggester.update(BytesRef, Set, long, BytesRef)`.
     */
    public fun update(
        text: String,
        contexts: Set<String>?,
        weight: Long,
        payload: ByteArray?,
    ) {
        update(
            SuggestEntry(
                term = text,
                weight = weight,
                payload = payload,
                contexts = contexts ?: emptySet(),
            ),
        )
    }

    /**
     * Commits pending suggester updates; throws [IllegalStateException] if not built or closed,
     * matching Apache Lucene's `AnalyzingInfixSuggester.commit`.
     */
    public open fun commit() {
        check(built && !closed) { "Cannot commit on a closed suggester. Add documents first" }
    }

    /**
     * Refreshes the internal reader state; throws [IllegalStateException] if not built or closed,
     * matching Apache Lucene's `AnalyzingInfixSuggester.refresh`.
     */
    public open fun refresh() {
        check(built && !closed) { "suggester was not built" }
    }

    /**
     * Not supported by [AnalyzingInfixSuggester]; always returns `false`, matching Apache Lucene.
     */
    public open fun store(@Suppress("UNUSED_PARAMETER") output: DataOutput): Boolean = false

    /**
     * Not supported by [AnalyzingInfixSuggester]; always returns `false`, matching Apache Lucene.
     */
    public open fun load(@Suppress("UNUSED_PARAMETER") input: DataInput): Boolean = false

    /**
     * Releases internal suggester state, matching Apache Lucene's `AnalyzingInfixSuggester.close`.
     */
    override fun close() {
        indexedEntries.clear()
        built = false
        closed = true
        hasPayloads = false
        hasContexts = false
    }

    /**
     * Appends a context filter clause over [CONTEXTS_FIELD_NAME] to [clauses], matching Apache
     * Lucene's `AnalyzingInfixSuggester.addContextToQuery`.
     */
    public fun addContextToQuery(
        clauses: MutableList<BooleanClause>,
        context: String,
        occur: Occur,
    ) {
        clauses.add(BooleanClause(TermQuery(CONTEXTS_FIELD_NAME, context), occur))
    }

    /**
     * Appends a UTF-8 [context] filter clause over [CONTEXTS_FIELD_NAME] to [clauses], matching
     * Apache Lucene's `AnalyzingInfixSuggester.addContextToQuery`.
     */
    public fun addContextToQuery(
        clauses: MutableList<BooleanClause>,
        context: BytesRef,
        occur: Occur,
    ) {
        addContextToQuery(clauses, context.utf8ToString(), occur)
    }

    /**
     * Returns a copy of [query] with an added context clause over [CONTEXTS_FIELD_NAME] for
     * [context] and [occur].
     */
    public fun addContextToQuery(
        query: BooleanQuery,
        context: String,
        occur: Occur,
    ): BooleanQuery = BooleanQuery(
        clauses = query.clauses + BooleanClause(TermQuery(CONTEXTS_FIELD_NAME, context), occur),
        minimumNumberShouldMatch = query.minimumNumberShouldMatch,
    )

    /**
     * Returns a copy of [query] with an added context clause over [CONTEXTS_FIELD_NAME] for
     * UTF-8 [context] and [occur].
     */
    public fun addContextToQuery(
        query: BooleanQuery,
        context: BytesRef,
        occur: Occur,
    ): BooleanQuery = addContextToQuery(query, context.utf8ToString(), occur)

    private fun appendInternal(entry: SuggestEntry) {
        val tokens = indexAnalyzer.tokenize("", entry.term)
        val termSet = HashSet<String>(tokens.size)
        val firstPositions = HashMap<String, Int>(tokens.size)
        for (tok in tokens) {
            termSet.add(tok.term)
            if (tok.term !in firstPositions) {
                firstPositions[tok.term] = tok.position
            }
        }
        indexedEntries.add(
            IndexedEntry(
                entry = SuggestEntry(
                    term = entry.term,
                    weight = entry.weight,
                    payload = entry.payload?.copyOf(),
                    contexts = entry.contexts.toSet(),
                ),
                terms = termSet,
                firstPositions = firstPositions,
                order = indexedEntries.size,
            ),
        )
    }

    /**
     * Looks up up to [num] matching suggestions for [key] with optional [contexts] filter,
     * [allTermsRequired] requirement, and [doHighlight] toggle.
     */
    public open fun lookup(
        key: CharSequence,
        num: Int,
        contexts: Set<String>? = null,
        allTermsRequired: Boolean = this.allTermsRequired,
        doHighlight: Boolean = this.highlight,
    ): List<LookupResult> {
        val prepared = collectCandidates(key, num, contexts, allTermsRequired) ?: return emptyList()
        return formatResults(prepared, num, doHighlight)
    }

    /**
     * Looks up up to [num] matching suggestions for [key] filtered by an arbitrary context
     * [BooleanQuery] (typically built with [addContextToQuery]), matching Apache Lucene's
     * `AnalyzingInfixSuggester.lookup(CharSequence, BooleanQuery, int, boolean, boolean)`.
     */
    public open fun lookup(
        key: CharSequence,
        contextFilterQuery: BooleanQuery?,
        num: Int,
        allTermsRequired: Boolean = this.allTermsRequired,
        doHighlight: Boolean = this.highlight,
    ): List<LookupResult> {
        check(built && !closed) { "suggester was not built" }
        if (contextFilterQuery == null) {
            return lookup(key, num, null, allTermsRequired, doHighlight)
        }
        if (num <= 0) return emptyList()

        val prepared = collectCandidatesWithQueryFilter(key, contextFilterQuery, allTermsRequired) ?: return emptyList()
        return formatResults(prepared, num, doHighlight)
    }

    private fun formatResults(
        prepared: PreparedLookup,
        num: Int,
        doHighlight: Boolean,
    ): List<LookupResult> {
        val limit = minOf(num, prepared.candidates.size)
        val results = ArrayList<LookupResult>(limit)
        for (i in 0 until limit) {
            val item = prepared.candidates[i]
            val entry = item.entry
            val payload =
                if (hasPayloads) {
                    entry.payload?.copyOf() ?: ByteArray(0)
                } else {
                    null
                }
            val resultContexts =
                if (hasContexts) {
                    entry.contexts.toSet()
                } else {
                    null
                }
            val highlightText =
                if (doHighlight) {
                    highlight(entry.term, prepared.matchedTokens, prepared.prefixToken)
                } else {
                    null
                }
            results.add(
                LookupResult(
                    key = entry.term,
                    weight = entry.weight,
                    payload = payload,
                    highlightKey = highlightText,
                    contexts = resultContexts,
                ),
            )
        }
        return results
    }

    internal fun collectCandidates(
        key: CharSequence,
        num: Int,
        contexts: Set<String>?,
        allTermsRequired: Boolean,
    ): PreparedLookup? {
        check(built && !closed) { "suggester was not built" }
        if (num <= 0) {
            return null
        }

        val (keyStr, matchedTokens, prefixToken) = analyzeLookupKey(key)
        val hasTextQuery = matchedTokens.isNotEmpty() || prefixToken != null
        val hasContextFilter = !contexts.isNullOrEmpty()
        if (!hasTextQuery && !hasContextFilter) {
            return null
        }

        val candidates = ArrayList<IndexedEntry>()
        for (item in indexedEntries) {
            if (hasContextFilter && item.entry.contexts.none { it in contexts }) {
                continue
            }
            if (hasTextQuery && !matchesTerms(item.terms, matchedTokens, prefixToken, allTermsRequired)) {
                continue
            }
            candidates.add(item)
        }

        sortCandidates(candidates)
        return PreparedLookup(keyStr, matchedTokens, prefixToken, candidates)
    }

    private fun collectCandidatesWithQueryFilter(
        key: CharSequence,
        contextFilterQuery: BooleanQuery,
        allTermsRequired: Boolean,
    ): PreparedLookup? {
        val (keyStr, matchedTokens, prefixToken) = analyzeLookupKey(key)
        val hasTextQuery = matchedTokens.isNotEmpty() || prefixToken != null
        val allMustNot = contextFilterQuery.clauses.isNotEmpty() &&
            contextFilterQuery.clauses.all { it.occur == Occur.MustNot }

        if (!hasTextQuery && (contextFilterQuery.clauses.isEmpty() || allMustNot)) {
            return null
        }

        val candidates = ArrayList<IndexedEntry>()
        for (item in indexedEntries) {
            if (hasTextQuery && !matchesTerms(item.terms, matchedTokens, prefixToken, allTermsRequired)) {
                continue
            }
            val contextMatches = if (allMustNot) {
                contextFilterQuery.clauses.none { matchesContextQuery(it.query, item.entry.contexts) }
            } else {
                matchesContextQuery(contextFilterQuery, item.entry.contexts)
            }
            if (!contextMatches) continue
            candidates.add(item)
        }

        sortCandidates(candidates)
        return PreparedLookup(keyStr, matchedTokens, prefixToken, candidates)
    }

    private fun analyzeLookupKey(key: CharSequence): Triple<String, Set<String>, String?> {
        val keyStr = key.toString()
        val tokens = queryAnalyzer.tokenize("", keyStr)
        val matchedTokens = HashSet<String>()
        var prefixToken: String? = null

        if (tokens.isNotEmpty()) {
            for (i in 0 until tokens.size - 1) {
                matchedTokens.add(tokens[i].term)
            }
            val lastToken = tokens.last()
            val maxEndOffset = tokens.maxOf { it.endOffset }
            if (maxEndOffset == keyStr.length) {
                prefixToken = lastToken.term
            } else {
                matchedTokens.add(lastToken.term)
            }
        }
        return Triple(keyStr, matchedTokens, prefixToken)
    }

    private fun sortCandidates(candidates: ArrayList<IndexedEntry>) {
        candidates.sortWith { a, b ->
            val wCmp = b.entry.weight.compareTo(a.entry.weight)
            if (wCmp != 0) wCmp else a.order.compareTo(b.order)
        }
    }

    private fun matchesContextQuery(query: Query, docContexts: Set<String>): Boolean = when (query) {
        is TermQuery -> query.field == CONTEXTS_FIELD_NAME && query.term in docContexts
        is PrefixQuery -> query.field == CONTEXTS_FIELD_NAME && docContexts.any { it.startsWith(query.prefix) }
        is TermInSetQuery -> query.field == CONTEXTS_FIELD_NAME && docContexts.any { it in query.terms }
        is WildcardQuery -> query.field == CONTEXTS_FIELD_NAME && docContexts.any { matchesWildcard(it, query.pattern) }
        is RegexpQuery -> query.field == CONTEXTS_FIELD_NAME && docContexts.any { query.matches(it) }
        is MatchAllDocsQuery -> true
        is MatchNoDocsQuery -> false
        is BoostQuery -> matchesContextQuery(query.query, docContexts)
        is ConstantScoreQuery -> matchesContextQuery(query.query, docContexts)
        is BooleanQuery -> {
            if (query.clauses.isEmpty()) {
                false
            } else {
                var mustOrFilterCount = 0
                var shouldCount = 0
                var shouldMatched = 0
                var allRequiredOk = true
                for (clause in query.clauses) {
                    val matched = matchesContextQuery(clause.query, docContexts)
                    when (clause.occur) {
                        Occur.Must, Occur.Filter -> {
                            mustOrFilterCount++
                            if (!matched) {
                                allRequiredOk = false
                                break
                            }
                        }
                        Occur.Should -> {
                            shouldCount++
                            if (matched) shouldMatched++
                        }
                        Occur.MustNot -> {
                            if (matched) {
                                allRequiredOk = false
                                break
                            }
                        }
                    }
                }
                if (!allRequiredOk) {
                    false
                } else {
                    val requiredMinShould = if (mustOrFilterCount == 0 && query.minimumNumberShouldMatch == 0) {
                        1
                    } else {
                        query.minimumNumberShouldMatch
                    }
                    if (shouldCount == 0 && mustOrFilterCount == 0) {
                        false
                    } else {
                        shouldMatched >= requiredMinShould
                    }
                }
            }
        }
        else -> false
    }

    private fun matchesWildcard(text: String, pattern: String): Boolean {
        var ti = 0
        var pi = 0
        var starPi = -1
        var starTi = 0
        while (ti < text.length) {
            if (pi < pattern.length && pattern[pi] == '\\' && pi + 1 < pattern.length) {
                if (text[ti] == pattern[pi + 1]) {
                    ti++
                    pi += 2
                    continue
                }
            } else if (pi < pattern.length && (pattern[pi] == '?' || pattern[pi] == text[ti])) {
                ti++
                pi++
                continue
            } else if (pi < pattern.length && pattern[pi] == '*') {
                starPi = pi++
                starTi = ti
                continue
            }
            if (starPi != -1) {
                pi = starPi + 1
                ti = ++starTi
            } else {
                return false
            }
        }
        while (pi < pattern.length && pattern[pi] == '*') {
            pi++
        }
        return pi == pattern.length
    }

    private fun matchesTerms(
        docTerms: Set<String>,
        exactTokens: Set<String>,
        prefixToken: String?,
        allRequired: Boolean,
    ): Boolean {
        if (allRequired) {
            for (exact in exactTokens) {
                if (exact !in docTerms) return false
            }
            if (prefixToken != null && docTerms.none { it.startsWith(prefixToken) }) {
                return false
            }
            return true
        } else {
            for (exact in exactTokens) {
                if (exact in docTerms) return true
            }
            if (prefixToken != null && docTerms.any { it.startsWith(prefixToken) }) {
                return true
            }
            return false
        }
    }

    /**
     * Formats [text] with `<b>...</b>` tags around matched exact tokens and prefix matches,
     * mirroring Apache Lucene's `AnalyzingInfixSuggester.highlight`.
     */
    protected open fun highlight(
        text: String,
        matchedTokens: Set<String>,
        prefixToken: String?,
    ): String {
        val tokens = queryAnalyzer.tokenize("text", text)
        val sb = StringBuilder()
        var upto = 0
        for (tok in tokens) {
            val startOffset = tok.startOffset
            val endOffset = tok.endOffset
            if (upto < startOffset) {
                sb.append(text, upto, startOffset)
                upto = startOffset
            } else if (upto > startOffset) {
                continue
            }

            if (tok.term in matchedTokens) {
                sb.append("<b>")
                sb.append(text, startOffset, endOffset)
                sb.append("</b>")
                upto = endOffset
            } else if (prefixToken != null && tok.term.startsWith(prefixToken)) {
                val surfaceLen = endOffset - startOffset
                if (prefixToken.length >= surfaceLen) {
                    sb.append("<b>")
                    sb.append(text, startOffset, endOffset)
                    sb.append("</b>")
                } else {
                    sb.append("<b>")
                    sb.append(text, startOffset, startOffset + prefixToken.length)
                    sb.append("</b>")
                    sb.append(text, startOffset + prefixToken.length, endOffset)
                }
                upto = endOffset
            }
        }
        if (upto < text.length) {
            sb.append(text, upto, text.length)
        }
        return sb.toString()
    }

    internal class IndexedEntry(
        val entry: SuggestEntry,
        val terms: Set<String>,
        val firstPositions: Map<String, Int>,
        val order: Int,
    )

    internal class PreparedLookup(
        val keyStr: String,
        val matchedTokens: Set<String>,
        val prefixToken: String?,
        val candidates: List<IndexedEntry>,
    )

    public companion object {
        /** Default minimum prefix length (`4`), matching Lucene's `DEFAULT_MIN_PREFIX_CHARS`. */
        public const val DEFAULT_MIN_PREFIX_CHARS: Int = 4

        /** Default all-terms-required setting (`true`), matching Lucene's `DEFAULT_ALL_TERMS_REQUIRED`. */
        public const val DEFAULT_ALL_TERMS_REQUIRED: Boolean = true

        /** Default highlight setting (`true`), matching Lucene's `DEFAULT_HIGHLIGHT`. */
        public const val DEFAULT_HIGHLIGHT: Boolean = true

        /** Field name used to store analyzed text tokens (`"text"`). */
        public const val TEXT_FIELD_NAME: String = "text"

        /** Field name used to store edge n-gram prefix tokens (`"textgrams"`). */
        public const val TEXTGRAMS_FIELD_NAME: String = "textgrams"

        /** Field name used to store exact surface text (`"exacttext"`). */
        public const val EXACT_TEXT_FIELD_NAME: String = "exacttext"

        /** Field name used when filtering suggestions by context (`"contexts"`). */
        public const val CONTEXTS_FIELD_NAME: String = "contexts"
    }
}
