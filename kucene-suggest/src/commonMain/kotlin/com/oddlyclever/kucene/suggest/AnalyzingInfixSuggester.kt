package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.StandardAnalyzer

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
    public val allTermsRequired: Boolean = true,
    public val highlight: Boolean = true,
) {
    private val indexedEntries = ArrayList<IndexedEntry>()
    private var built: Boolean = false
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
        check(built) { "suggester was not built" }
        if (num <= 0) {
            return null
        }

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

        val hasTextQuery = matchedTokens.isNotEmpty() || prefixToken != null
        val hasContextFilter = !contexts.isNullOrEmpty()
        if (!hasTextQuery && !hasContextFilter) {
            return null
        }

        val candidates = ArrayList<IndexedEntry>()
        for (item in indexedEntries) {
            if (hasContextFilter && item.entry.contexts.none { it in contexts!! }) {
                continue
            }
            if (hasTextQuery && !matchesTerms(item.terms, matchedTokens, prefixToken, allTermsRequired)) {
                continue
            }
            candidates.add(item)
        }

        candidates.sortWith { a, b ->
            val wCmp = b.entry.weight.compareTo(a.entry.weight)
            if (wCmp != 0) wCmp else a.order.compareTo(b.order)
        }
        return PreparedLookup(keyStr, matchedTokens, prefixToken, candidates)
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
    }
}
