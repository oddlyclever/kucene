package com.oddlyclever.kucene.analysis.icu

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.TokenFilter
import com.oddlyclever.kucene.analysis.TokenFilterFactory
import com.oddlyclever.kucene.analysis.icu.translit.RuleBasedTransliterator
import com.oddlyclever.kucene.analysis.icu.translit.Transliterator

/**
 * Transforms each token's term using an ICU [Transliterator], matching Apache Lucene's
 * `org.apache.lucene.analysis.icu.ICUTransformFilter`.
 *
 * When [transform] is an unfiltered [RuleBasedTransliterator], extracts its `sourceSet` and installs
 * it as the active filter on [transform] so non-matching characters skip rule evaluation cleanly.
 */
public class ICUTransformFilter(
    private val transform: Transliterator,
) : TokenFilter {
    init {
        if (transform.getFilter() == null && transform is RuleBasedTransliterator) {
            val sourceSet = transform.getSourceSet()
            if (!sourceSet.isEmpty()) {
                transform.setFilter(sourceSet)
            }
        }
    }

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val term = token.term
        if (term.isEmpty()) {
            token
        } else {
            val transformed = transform.transliterate(term)
            if (transformed == term) token else token.copy(term = transformed)
        }
    }
}

/**
 * Factory for [ICUTransformFilter] (`NAME = "icuTransform"`), matching Apache Lucene's
 * `org.apache.lucene.analysis.icu.ICUTransformFilterFactory`.
 *
 * Accepts mandatory `"id"` (a transliterator ID valid for [Transliterator.getInstance]) and optional
 * `"direction"` (`"forward"` or `"reverse"`, default `"forward"`).
 */
public class ICUTransformFilterFactory(
    args: Map<String, String> = emptyMap(),
) : TokenFilterFactory(args) {
    private val transliterator: Transliterator

    init {
        val id = require("id")
        val direction = (get("direction", "forward") ?: "forward").lowercase()
        require(direction == "forward" || direction == "reverse") {
            "Invalid 'direction' value '$direction'; expected 'forward' or 'reverse'"
        }
        val dir = if (direction == "forward") Transliterator.FORWARD else Transliterator.REVERSE
        transliterator = Transliterator.getInstance(id, dir)
        ensureNoUnknownArgs()
    }

    override fun create(): TokenFilter = ICUTransformFilter(transliterator)

    override fun normalize(): TokenFilter = create()

    public companion object {
        /** SPI name, matching Lucene's `ICUTransformFilterFactory.NAME`. */
        public const val NAME: String = "icuTransform"
    }
}
