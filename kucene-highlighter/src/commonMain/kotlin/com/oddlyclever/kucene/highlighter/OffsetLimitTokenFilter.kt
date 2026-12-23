package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Limits the cumulative token character length consumed from an [Analyzer] to at most
 * [offsetLimit] code units, matching Apache Lucene's `OffsetLimitTokenFilter`.
 *
 * Each accepted token adds `token.endOffset - token.startOffset` to the running count as long as
 * the count before that token is strictly less than [offsetLimit]. Once [offsetLimit] is reached
 * or exceeded, all subsequent tokens are omitted.
 *
 * Intentionally omits Lucene's streaming `incrementToken()` and `reset()` methods per RAD-0002,
 * because Kucene's analysis pipeline operates over `List<Token>` via [filter] and [wrap].
 */
public class OffsetLimitTokenFilter(
    public val offsetLimit: Int,
) {
    /**
     * Filters [tokens] in order while the cumulative character span consumed so far is strictly
     * less than [offsetLimit].
     */
    public fun filter(tokens: List<Token>): List<Token> {
        if (offsetLimit <= 0 || tokens.isEmpty()) return emptyList()
        var offsetCount = 0
        val out = ArrayList<Token>()
        for (token in tokens) {
            if (offsetCount >= offsetLimit) break
            offsetCount += token.endOffset - token.startOffset
            out.add(token)
        }
        return out
    }

    /** Returns an [Analyzer] wrapping [upstream] with this [OffsetLimitTokenFilter]. */
    public fun wrap(upstream: Analyzer): Analyzer = Analyzer { fieldName, text ->
        filter(upstream.tokenize(fieldName, text))
    }
}
