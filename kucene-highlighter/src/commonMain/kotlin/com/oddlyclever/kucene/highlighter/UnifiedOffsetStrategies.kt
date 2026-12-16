/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.AutomatonQuery
import com.oddlyclever.kucene.BayesianScoreQuery
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.CoveringQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.DrillDownQuery
import com.oddlyclever.kucene.FieldMaskingSpanQuery
import com.oddlyclever.kucene.FunctionScoreQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.HumanReadableQuery
import com.oddlyclever.kucene.IndexOrDocValuesQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.IndexSortSortedNumericDocValuesRangeQuery
import com.oddlyclever.kucene.IndriAndQuery
import com.oddlyclever.kucene.LogOddsFusionQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MatchSpan
import com.oddlyclever.kucene.MemoryIndex
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.MultiTermScoringQuery
import com.oddlyclever.kucene.NGramPhraseQuery
import com.oddlyclever.kucene.NamedQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PayloadScoreQuery
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.SpanPositionCheckQuery
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.RescoreTopNQuery
import com.oddlyclever.kucene.SpanContainingQuery
import com.oddlyclever.kucene.SpanFirstQuery
import com.oddlyclever.kucene.SpanMultiTermQueryWrapper
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanNotQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanPayloadCheckQuery
import com.oddlyclever.kucene.SpanPositionRangeQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.SpanWithinQuery
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.matches
import com.oddlyclever.kucene.matchesTermRange
import com.oddlyclever.kucene.matchesWildcardPattern
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext

/**
 * Extracts [LabelledCharArrayMatcher]s from multi-term queries for unified highlighting, matching
 * Apache Lucene's `org.apache.lucene.search.uhighlight.MultiTermHighlighting`.
 */
public object MultiTermHighlighting {
    /**
     * Returns `true` if [query] is a leaf multi-term query from which character automata can be
     * extracted directly.
     */
    public fun canExtractAutomataFromLeafQuery(query: Query): Boolean = when (query) {
        is PrefixQuery,
        is WildcardQuery,
        is FuzzyQuery,
        is RegexpQuery,
        is TermRangeQuery,
        is AutomatonQuery,
        is SpanMultiTermQueryWrapper,
        -> true
        else -> false
    }

    /**
     * Extracts [LabelledCharArrayMatcher]s from multi-term leaf queries inside [query] whose field
     * satisfies [fieldMatcher], optionally recursing into [SpanQuery] clauses when [lookInSpan]
     * is `true`.
     */
    public fun extractAutomata(
        query: Query,
        fieldMatcher: (String) -> Boolean,
        lookInSpan: Boolean = false,
    ): List<LabelledCharArrayMatcher> {
        val out = ArrayList<LabelledCharArrayMatcher>()
        walk(query, fieldMatcher, lookInSpan, out)
        return out
    }

    internal fun matcherForQuery(query: Query): LabelledCharArrayMatcher? = when (query) {
        is PrefixQuery -> LabelledCharArrayMatcher.wrap(
            query.toString(),
            CharArrayMatcher { s, off, len ->
                s.concatToString(off, off + len).startsWith(query.prefix)
            },
        )
        is WildcardQuery -> LabelledCharArrayMatcher.wrap(
            query.toString(),
            CharArrayMatcher { s, off, len ->
                matchesWildcardPattern(s.concatToString(off, off + len), query.pattern)
            },
        )
        is TermRangeQuery -> LabelledCharArrayMatcher.wrap(
            query.toString(),
            CharArrayMatcher { s, off, len ->
                matchesTermRange(
                    s.concatToString(off, off + len),
                    query.lowerTerm,
                    query.upperTerm,
                    query.includeLower,
                    query.includeUpper,
                )
            },
        )
        is FuzzyQuery -> LabelledCharArrayMatcher.wrap(
            query.toString(),
            CharArrayMatcher { s, off, len ->
                query.matches(s.concatToString(off, off + len))
            },
        )
        is RegexpQuery -> LabelledCharArrayMatcher.wrap(
            query.toString(),
            CharArrayMatcher { s, off, len ->
                query.matches(s.concatToString(off, off + len))
            },
        )
        is AutomatonQuery -> LabelledCharArrayMatcher.wrap(
            query.toString(),
            CharArrayMatcher { s, off, len ->
                query.matches(s.concatToString(off, off + len))
            },
        )
        is SpanMultiTermQueryWrapper -> matcherForQuery(query.query)
        else -> null
    }

    private fun walk(
        query: Query,
        fieldMatcher: (String) -> Boolean,
        lookInSpan: Boolean,
        out: MutableList<LabelledCharArrayMatcher>,
    ) {
        when (query) {
            is BooleanQuery -> for (c in query.clauses) {
                if (c.occur != Occur.MustNot) walk(c.query, fieldMatcher, lookInSpan, out)
            }
            is DisjunctionMaxQuery -> for (d in query.disjuncts) walk(d, fieldMatcher, lookInSpan, out)
            is BoostQuery -> walk(query.query, fieldMatcher, lookInSpan, out)
            is ConstantScoreQuery -> walk(query.query, fieldMatcher, lookInSpan, out)
            is FunctionScoreQuery -> walk(query.query, fieldMatcher, lookInSpan, out)
            is NamedQuery -> walk(query.query, fieldMatcher, lookInSpan, out)
            is HumanReadableQuery -> walk(query.wrappedQuery, fieldMatcher, lookInSpan, out)
            is RescoreTopNQuery -> walk(query.query, fieldMatcher, lookInSpan, out)
            is BayesianScoreQuery -> walk(query.query, fieldMatcher, lookInSpan, out)
            is LogOddsFusionQuery -> for (c in query.clauses) walk(c, fieldMatcher, lookInSpan, out)
            is IndriAndQuery -> for (c in query.clauses) walk(c.query, fieldMatcher, lookInSpan, out)
            is MultiTermScoringQuery -> walk(query.query, fieldMatcher, lookInSpan, out)
            is IndexOrDocValuesQuery -> {
                walk(query.indexQuery, fieldMatcher, lookInSpan, out)
                walk(query.dvQuery, fieldMatcher, lookInSpan, out)
            }
            is IndexSortSortedNumericDocValuesRangeQuery -> walk(query.fallbackQuery, fieldMatcher, lookInSpan, out)
            is CoveringQuery -> for (q in query.queries) walk(q, fieldMatcher, lookInSpan, out)
            is DrillDownQuery -> query.baseQuery?.let { walk(it, fieldMatcher, lookInSpan, out) }
            is PrefixQuery -> if (fieldMatcher(query.field)) matcherForQuery(query)?.let(out::add)
            is WildcardQuery -> if (fieldMatcher(query.field)) matcherForQuery(query)?.let(out::add)
            is TermRangeQuery -> if (fieldMatcher(query.field)) matcherForQuery(query)?.let(out::add)
            is FuzzyQuery -> if (fieldMatcher(query.field)) matcherForQuery(query)?.let(out::add)
            is RegexpQuery -> if (fieldMatcher(query.field)) matcherForQuery(query)?.let(out::add)
            is AutomatonQuery -> if (fieldMatcher(query.field)) matcherForQuery(query)?.let(out::add)
            is SpanQuery -> if (lookInSpan && fieldMatcher(query.field)) {
                walkSpan(query, fieldMatcher, out)
            }
            else -> query.visit(
                object : QueryVisitor() {
                    override fun acceptField(field: String): Boolean = fieldMatcher(field)

                    override fun consumeTermsMatching(
                        query: Query,
                        field: String,
                        matcher: (String) -> Boolean,
                    ) {
                        if (fieldMatcher(field)) {
                            out.add(
                                LabelledCharArrayMatcher.wrap(
                                    label = query.toString(),
                                    matcher = CharArrayMatcher { s, off, len ->
                                        matcher(s.concatToString(off, off + len))
                                    },
                                ),
                            )
                        }
                    }
                },
            )
        }
    }

    private fun walkSpan(
        query: SpanQuery,
        fieldMatcher: (String) -> Boolean,
        out: MutableList<LabelledCharArrayMatcher>,
    ) {
        when (query) {
            is com.oddlyclever.kucene.SpanGapQuery -> Unit
            is SpanMultiTermQueryWrapper -> if (fieldMatcher(query.field)) matcherForQuery(query.query)?.let(out::add)
            is SpanNearQuery -> for (c in query.clauses) walkSpan(c, fieldMatcher, out)
            is SpanOrQuery -> for (c in query.clauses) walkSpan(c, fieldMatcher, out)
            is SpanNotQuery -> {
                walkSpan(query.include, fieldMatcher, out)
                walkSpan(query.exclude, fieldMatcher, out)
            }
            is SpanFirstQuery -> walkSpan(query.match, fieldMatcher, out)
            is SpanPositionRangeQuery -> walkSpan(query.match, fieldMatcher, out)
            is SpanPositionCheckQuery -> walkSpan(query.match, fieldMatcher, out)
            is SpanContainingQuery -> {
                walkSpan(query.big, fieldMatcher, out)
                walkSpan(query.little, fieldMatcher, out)
            }
            is SpanWithinQuery -> {
                walkSpan(query.big, fieldMatcher, out)
                walkSpan(query.little, fieldMatcher, out)
            }
            is FieldMaskingSpanQuery -> walkSpan(query.maskedQuery, fieldMatcher, out)
            is PayloadScoreQuery -> walkSpan(query.wrappedQuery, fieldMatcher, out)
            is SpanPayloadCheckQuery -> walkSpan(query.match, fieldMatcher, out)
            is SpanTermQuery -> Unit
        }
    }
}

/**
 * Separates position-sensitive queries ([PhraseQuery], [MultiPhraseQuery], [SpanQuery]) from
 * position-insensitive literal terms and produces offset enums for span matches, matching Apache
 * Lucene's `org.apache.lucene.search.uhighlight.PhraseHelper`.
 */
public open class PhraseHelper(
    query: Query,
    private val fieldName: String,
    private val fieldMatcher: (String) -> Boolean = { it == fieldName },
    private val rewriteQueryPred: (SpanQuery) -> Boolean? = { null },
    private val preExtractRewriteFunction: (Query) -> Collection<Query>? = { null },
    private val ignoreQueriesNeedingRewrite: Boolean = false,
) {
    private val positionInsensitiveTerms: LinkedHashSet<String> = LinkedHashSet()
    private val spanQueries: LinkedHashSet<SpanQuery> = LinkedHashSet()
    private var willRewriteFlag: Boolean = false

    init {
        extract(query)
    }

    /** Returns the extracted position-sensitive [SpanQuery] instances for the target field. */
    public fun getSpanQueries(): Set<SpanQuery> = spanQueries.toSet()

    /** Returns `true` when at least one position-sensitive phrase/span clause must be evaluated. */
    public fun hasPositionSensitivity(): Boolean = spanQueries.isNotEmpty()

    /** Returns `true` when any collected [SpanQuery] contains a multi-term clause needing rewrite. */
    public fun willRewrite(): Boolean = willRewriteFlag

    /** Returns distinct position-insensitive literal query terms in sorted order. */
    public fun getAllPositionInsensitiveTerms(): List<String> = positionInsensitiveTerms.sorted()

    /**
     * Evaluates every tracked [SpanQuery] against [docId] in [leafReader] and appends matching
     * [OffsetsEnum]s to [results].
     */
    public fun createOffsetsEnumsForSpans(
        leafReader: LeafReader,
        docId: Int,
        results: MutableList<OffsetsEnum>,
    ) {
        if (spanQueries.isEmpty()) return
        val singleLeafReader = object : IndexReader() {
            private val ctxList = listOf(LeafReaderContext(leafReader, ord = 0, docBase = 0))
            override fun leaves(): List<LeafReaderContext> = ctxList
            override fun doClose(): Unit = Unit
        }
        val searcher = IndexSearcher(singleLeafReader)
        for (spanQuery in spanQueries) {
            val matches = searcher.matches(spanQuery, docId) ?: continue
            val spans = matches.getMatches(spanQuery.field) ?: continue
            if (spans.isNotEmpty()) {
                val sorted = spans.sortedWith(compareBy<MatchSpan>({ it.startOffset }, { it.endOffset }))
                results.add(OffsetsEnum.OfMatchSpans(sorted, term = null, freqValue = sorted.size))
            }
        }
    }

    private fun extract(q: Query) {
        val rewritten = preExtractRewriteFunction(q)
        if (rewritten != null) {
            for (sub in rewritten) extract(sub)
            return
        }
        when (q) {
            is BoostQuery -> extract(q.query)
            is ConstantScoreQuery -> extract(q.query)
            is FunctionScoreQuery -> extract(q.query)
            is NamedQuery -> extract(q.query)
            is HumanReadableQuery -> extract(q.wrappedQuery)
            is NGramPhraseQuery -> extract(q.rewrite())
            is RescoreTopNQuery -> extract(q.query)
            is BayesianScoreQuery -> extract(q.query)
            is LogOddsFusionQuery -> q.clauses.forEach(::extract)
            is IndriAndQuery -> q.clauses.forEach { extract(it.query) }
            is MultiTermScoringQuery -> extract(q.query)
            is IndexOrDocValuesQuery -> {
                extract(q.indexQuery)
                extract(q.dvQuery)
            }
            is IndexSortSortedNumericDocValuesRangeQuery -> extract(q.fallbackQuery)
            is CoveringQuery -> q.queries.forEach(::extract)
            is DrillDownQuery -> q.baseQuery?.let(::extract)
            is DisjunctionMaxQuery -> q.disjuncts.forEach(::extract)
            is BooleanQuery -> {
                for (c in q.clauses) {
                    if (c.occur != Occur.MustNot) extract(c.query)
                }
            }
            is PhraseQuery -> if (fieldMatcher(q.field) && q.terms.isNotEmpty()) {
                if (q.terms.size == 1) {
                    positionInsensitiveTerms.add(q.terms[0])
                } else {
                    val spanClauses = q.terms.map { SpanTermQuery(q.field, it) }
                    addSpanQuery(SpanNearQuery(spanClauses, slop = q.slop, inOrder = q.slop == 0))
                }
            }
            is MultiPhraseQuery -> if (fieldMatcher(q.field) && q.termArrays.isNotEmpty() && q.termArrays.none { it.isEmpty() }) {
                if (q.termArrays.size == 1) {
                    positionInsensitiveTerms.addAll(q.termArrays[0])
                } else {
                    val slotQueries = q.termArrays.map { arr ->
                        if (arr.size == 1) {
                            SpanTermQuery(q.field, arr[0])
                        } else {
                            SpanOrQuery(arr.map { SpanTermQuery(q.field, it) })
                        }
                    }
                    addSpanQuery(SpanNearQuery(slotQueries, slop = q.slop, inOrder = q.slop == 0))
                }
            }
            is SpanQuery -> if (fieldMatcher(q.field)) {
                addSpanQuery(q)
            }
            else -> {
                val visitor = object : QueryVisitor() {
                    override fun acceptField(field: String): Boolean = fieldMatcher(field)
                    override fun consumeTerms(query: Query, vararg terms: com.oddlyclever.kucene.QueryTerm) {
                        for (t in terms) {
                            positionInsensitiveTerms.add(t.text)
                        }
                    }
                }
                q.visit(visitor)
            }
        }
    }

    private fun addSpanQuery(sq: SpanQuery) {
        val customRewrite = rewriteQueryPred(sq)
        val needsRewrite = customRewrite ?: hasMultiTermSpan(sq)
        if (needsRewrite) {
            willRewriteFlag = true
            if (ignoreQueriesNeedingRewrite) {
                return
            }
        }
        spanQueries.add(sq)
    }

    private fun hasMultiTermSpan(sq: SpanQuery): Boolean = when (sq) {
        is com.oddlyclever.kucene.SpanGapQuery -> false
        is SpanMultiTermQueryWrapper -> true
        is FieldMaskingSpanQuery -> hasMultiTermSpan(sq.maskedQuery)
        is SpanFirstQuery -> hasMultiTermSpan(sq.match)
        is SpanPositionRangeQuery -> hasMultiTermSpan(sq.match)
        is SpanPositionCheckQuery -> hasMultiTermSpan(sq.match)
        is SpanNotQuery -> hasMultiTermSpan(sq.include) || hasMultiTermSpan(sq.exclude)
        is SpanContainingQuery -> hasMultiTermSpan(sq.big) || hasMultiTermSpan(sq.little)
        is SpanWithinQuery -> hasMultiTermSpan(sq.big) || hasMultiTermSpan(sq.little)
        is SpanNearQuery -> sq.clauses.any(::hasMultiTermSpan)
        is SpanOrQuery -> sq.clauses.any(::hasMultiTermSpan)
        is PayloadScoreQuery -> hasMultiTermSpan(sq.wrappedQuery)
        is SpanPayloadCheckQuery -> hasMultiTermSpan(sq.match)
        is SpanTermQuery -> false
    }

    public companion object {
        /** Empty [PhraseHelper] representing no position-sensitive clauses or literal terms. */
        public val NONE: PhraseHelper = PhraseHelper(
            query = MatchAllDocsQuery,
            fieldName = "_ignored_",
            fieldMatcher = { false },
            rewriteQueryPred = { null },
            preExtractRewriteFunction = { null },
            ignoreQueriesNeedingRewrite = true,
        )
    }
}

/**
 * Bundles field metadata, query components, and flags passed to unified highlighter
 * [FieldOffsetStrategy] implementations, matching Apache Lucene's
 * `org.apache.lucene.search.uhighlight.UHComponents`.
 */
public data class UHComponents(
    /** Target field name being highlighted. */
    public val field: String,
    /** Predicate matching source query field names contributing to [field]. */
    public val fieldMatcher: (String) -> Boolean,
    /** Root search query. */
    public val query: Query,
    /** Extracted query terms targeting [field]. */
    public val terms: List<String>,
    /** Position-sensitive phrase/span helper for [field]. */
    public val phraseHelper: PhraseHelper = PhraseHelper.NONE,
    /** Extracted multi-term character matchers targeting [field]. */
    public val automata: List<LabelledCharArrayMatcher> = emptyList(),
    /** Whether the query contains leaf types with no extractable terms or automata. */
    public val hasUnrecognizedQueryPart: Boolean = false,
    /** Configured [HighlightFlag] options. */
    public val highlightFlags: Set<HighlightFlag> = emptySet(),
)

/**
 * Base [FieldOffsetStrategy] deriving character offsets by re-analyzing field content with an
 * [Analyzer], matching Apache Lucene's `org.apache.lucene.search.uhighlight.AnalysisOffsetStrategy`.
 */
public abstract class AnalysisOffsetStrategy(
    /** Extracted unified highlighter query components for this field. */
    protected val components: UHComponents,
    /** Analyzer used to tokenize document content. */
    protected val analyzer: Analyzer,
) : FieldOffsetStrategy(components.field) {

    final override val offsetSource: OffsetSource
        get() = OffsetSource.ANALYSIS

    /** Analyzes [content] for [field] via [analyzer]. */
    protected open fun tokenize(content: String): List<Token> = analyzer.tokenize(field, content)
}

/**
 * [AnalysisOffsetStrategy] that streams analyzed tokens and filters them directly against
 * [UHComponents.terms] and [UHComponents.automata] (for position-insensitive queries), matching
 * Apache Lucene's `org.apache.lucene.search.uhighlight.TokenStreamOffsetStrategy`.
 */
public open class TokenStreamOffsetStrategy(
    components: UHComponents,
    analyzer: Analyzer,
) : AnalysisOffsetStrategy(components, analyzer) {

    private val combinedAutomata: Array<LabelledCharArrayMatcher>

    init {
        require(!components.phraseHelper.hasPositionSensitivity()) {
            "TokenStreamOffsetStrategy does not support position-sensitive queries"
        }
        val list = ArrayList<LabelledCharArrayMatcher>(components.terms.size + components.automata.size)
        for (term in components.terms) {
            list.add(
                LabelledCharArrayMatcher.wrap(
                    label = term,
                    matcher = CharArrayMatcher { s, off, len ->
                        s.concatToString(off, off + len) == term
                    },
                ),
            )
        }
        list.addAll(components.automata)
        combinedAutomata = list.toTypedArray()
    }

    override fun getOffsetsEnum(reader: LeafReader, docId: Int, content: String): OffsetsEnum {
        val tokens = tokenize(content)
        return TokenStreamOffsetsEnum(tokens, combinedAutomata)
    }

    private class TokenStreamOffsetsEnum(
        private val tokens: List<Token>,
        private val matchers: Array<LabelledCharArrayMatcher>,
    ) : OffsetsEnum() {
        private var tokenIdx: Int = -1
        private var matchedLabel: String? = null
        private var curStart: Int = -1
        private var curEnd: Int = -1

        override fun nextPosition(): Boolean {
            while (++tokenIdx < tokens.size) {
                val tok = tokens[tokenIdx]
                val chars = tok.term.toCharArray()
                for (m in matchers) {
                    if (m.match(chars, 0, chars.size)) {
                        matchedLabel = m.label
                        curStart = tok.startOffset
                        curEnd = tok.endOffset
                        return true
                    }
                }
            }
            return false
        }

        override fun freq(): Int = Int.MAX_VALUE

        override fun getTerm(): String? = matchedLabel

        override fun startOffset(): Int = curStart

        override fun endOffset(): Int = curEnd
    }
}

/**
 * [AnalysisOffsetStrategy] that tokenizes document content, pre-filters non-matching tokens while
 * preserving position gaps, indexes the single document into a reusable [MemoryIndex], and
 * evaluates exact/phrase/span offsets (optionally overlaid onto a base [LeafReader] for multi-term
 * expansion), matching Lucene's `org.apache.lucene.search.uhighlight.MemoryIndexOffsetStrategy`.
 */
public open class MemoryIndexOffsetStrategy(
    components: UHComponents,
    analyzer: Analyzer,
) : AnalysisOffsetStrategy(components, analyzer) {

    private val memoryIndex = MemoryIndex(storeOffsets = true)
    private val preFilterMatcher: CharArrayMatcher? = buildCombinedMatcher(components)

    override fun getOffsetsEnum(reader: LeafReader, docId: Int, content: String): OffsetsEnum {
        val analyzed = tokenize(content)
        val filtered = if (preFilterMatcher != null) {
            analyzed.filter { preFilterMatcher.match(it.term) }
        } else {
            analyzed
        }
        if (filtered.isEmpty()) return OffsetsEnum.EMPTY

        memoryIndex.reset()
        memoryIndex.addField(field, filtered)
        val memLeaf = memoryIndex.asReader().leaves().single().reader
        return createOffsetsEnumFromReader(
            leafReader = OverlaySingleDocTermsLeafReader(reader, memLeaf, field, docId),
            docId = docId,
            terms = components.terms,
            automata = components.automata,
            phraseHelper = components.phraseHelper,
        )
    }

    /** Convenience overload highlighting standalone [content] without an underlying index [LeafReader]. */
    public fun getOffsetsEnum(content: String): OffsetsEnum {
        val analyzed = tokenize(content)
        val filtered = if (preFilterMatcher != null) {
            analyzed.filter { preFilterMatcher.match(it.term) }
        } else {
            analyzed
        }
        if (filtered.isEmpty()) return OffsetsEnum.EMPTY

        memoryIndex.reset()
        memoryIndex.addField(field, filtered)
        val memLeaf = memoryIndex.asReader().leaves().single().reader
        return createOffsetsEnumFromReader(
            leafReader = memLeaf,
            docId = 0,
            terms = components.terms,
            automata = components.automata,
            phraseHelper = components.phraseHelper,
        )
    }

    private companion object {
        private fun collectSpanTerms(sq: SpanQuery, out: MutableList<String>) {
            when (sq) {
                is com.oddlyclever.kucene.SpanGapQuery -> Unit
                is SpanTermQuery -> out.add(sq.term)
                is SpanNearQuery -> sq.clauses.forEach { collectSpanTerms(it, out) }
                is SpanOrQuery -> sq.clauses.forEach { collectSpanTerms(it, out) }
                is SpanNotQuery -> {
                    collectSpanTerms(sq.include, out)
                    collectSpanTerms(sq.exclude, out)
                }
                is SpanFirstQuery -> collectSpanTerms(sq.match, out)
                is SpanPositionRangeQuery -> collectSpanTerms(sq.match, out)
                is SpanPositionCheckQuery -> collectSpanTerms(sq.match, out)
                is SpanContainingQuery -> {
                    collectSpanTerms(sq.big, out)
                    collectSpanTerms(sq.little, out)
                }
                is SpanWithinQuery -> {
                    collectSpanTerms(sq.big, out)
                    collectSpanTerms(sq.little, out)
                }
                is FieldMaskingSpanQuery -> collectSpanTerms(sq.maskedQuery, out)
                is PayloadScoreQuery -> collectSpanTerms(sq.wrappedQuery, out)
                is SpanPayloadCheckQuery -> collectSpanTerms(sq.match, out)
                is SpanMultiTermQueryWrapper -> Unit
            }
        }

        private fun buildCombinedMatcher(components: UHComponents): CharArrayMatcher? {
            if (components.hasUnrecognizedQueryPart) {
                return null
            }
            val matchers = ArrayList<CharArrayMatcher>()
            val literalTerms = LinkedHashSet<String>(components.terms)
            literalTerms.addAll(components.phraseHelper.getAllPositionInsensitiveTerms())
            val spanLiterals = ArrayList<String>()
            for (sq in components.phraseHelper.getSpanQueries()) {
                collectSpanTerms(sq, spanLiterals)
                matchers.addAll(MultiTermHighlighting.extractAutomata(sq, components.fieldMatcher, lookInSpan = true))
            }
            literalTerms.addAll(spanLiterals)
            if (literalTerms.isNotEmpty()) {
                matchers.add(CharArrayMatcher.fromTerms(literalTerms.toList()))
            }
            matchers.addAll(components.automata)
            return when (matchers.size) {
                0 -> CharArrayMatcher { _, _, _ -> false }
                1 -> matchers[0]
                else -> CharArrayMatcher { s, off, len -> matchers.any { it.match(s, off, len) } }
            }
        }
    }
}

/**
 * [FieldOffsetStrategy] reading character offsets directly from stored [TermVectors] via
 * [TermVectorLeafReader] and [OverlaySingleDocTermsLeafReader], matching Apache Lucene's
 * `org.apache.lucene.search.uhighlight.TermVectorOffsetStrategy`.
 */
public open class TermVectorOffsetStrategy(
    /** Extracted unified highlighter query components for this field. */
    protected val components: UHComponents,
) : FieldOffsetStrategy(components.field) {

    override val offsetSource: OffsetSource
        get() = OffsetSource.TERM_VECTORS

    override fun getOffsetsEnum(reader: LeafReader, docId: Int, content: String): OffsetsEnum {
        val tvTerms = reader.termVectors().get(docId, field) ?: return OffsetsEnum.EMPTY
        val singleDocReader = TermVectorLeafReader(field, tvTerms)
        val overlaid = OverlaySingleDocTermsLeafReader(reader, singleDocReader, field, docId)
        return createOffsetsEnumFromReader(
            leafReader = overlaid,
            docId = docId,
            terms = components.terms,
            automata = components.automata,
            phraseHelper = components.phraseHelper,
        )
    }
}

/**
 * [FieldOffsetStrategy] reading offsets from full-index postings restricted to terms present in the
 * document's stored [TermVectors] via [TermVectorFilteredLeafReader], matching Apache Lucene's
 * `org.apache.lucene.search.uhighlight.PostingsWithTermVectorsOffsetStrategy`.
 */
public open class PostingsWithTermVectorsOffsetStrategy(
    /** Extracted unified highlighter query components for this field. */
    protected val components: UHComponents,
) : FieldOffsetStrategy(components.field) {

    override val offsetSource: OffsetSource
        get() = OffsetSource.POSTINGS_WITH_TERM_VECTORS

    override fun getOffsetsEnum(reader: LeafReader, docId: Int, content: String): OffsetsEnum {
        val docTerms = reader.termVectors().get(docId, field) ?: return OffsetsEnum.EMPTY
        val filteredReader = TermVectorFilteredLeafReader(reader, docTerms, field)
        return createOffsetsEnumFromReader(
            leafReader = filteredReader,
            docId = docId,
            terms = components.terms,
            automata = components.automata,
            phraseHelper = components.phraseHelper,
        )
    }
}

/**
 * Composite [FieldOffsetStrategy] aggregating offsets across multiple [fieldsOffsetStrategies],
 * matching Apache Lucene's `org.apache.lucene.search.uhighlight.MultiFieldsOffsetStrategy`.
 */
public open class MultiFieldsOffsetStrategy(
    private val fieldsOffsetStrategies: List<FieldOffsetStrategy>,
) : FieldOffsetStrategy("_multi_") {

    init {
        require(fieldsOffsetStrategies.isNotEmpty()) {
            "fieldsOffsetStrategies must not be empty"
        }
    }

    /** Throws [IllegalStateException] because a multi-field strategy has no single field name. */
    override val field: String
        get() = throw IllegalStateException("MultiFieldsOffsetStrategy does not have a single field.")

    override val offsetSource: OffsetSource
        get() = fieldsOffsetStrategies.first().offsetSource

    override fun getOffsetsEnum(reader: LeafReader, docId: Int, content: String): OffsetsEnum {
        val enums = ArrayList<OffsetsEnum>(fieldsOffsetStrategies.size)
        for (strategy in fieldsOffsetStrategies) {
            val oe = strategy.getOffsetsEnum(reader, docId, content)
            if (oe !== OffsetsEnum.EMPTY) {
                enums.add(oe)
            }
        }
        return when (enums.size) {
            0 -> OffsetsEnum.EMPTY
            1 -> enums[0]
            else -> OffsetsEnum.MultiOffsetsEnum(enums)
        }
    }
}
