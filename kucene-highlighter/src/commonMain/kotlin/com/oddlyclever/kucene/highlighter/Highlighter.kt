package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.AutomatonQuery
import com.oddlyclever.kucene.BinaryRangeFieldRangeQuery
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.CombinedFieldQuery
import com.oddlyclever.kucene.CommonTermsQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.CoveringQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.DocAndScoreQuery
import com.oddlyclever.kucene.DocValuesRangeQuery
import com.oddlyclever.kucene.DoubleMultiRangeQuery
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.DrillDownQuery
import com.oddlyclever.kucene.FeatureQuery
import com.oddlyclever.kucene.FieldExistsQuery
import com.oddlyclever.kucene.FunctionMatchQuery
import com.oddlyclever.kucene.FunctionRangeQuery
import com.oddlyclever.kucene.FunctionScoreQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.IndexSortSortedNumericDocValuesRangeQuery
import com.oddlyclever.kucene.IndriAndQuery
import com.oddlyclever.kucene.IntervalQuery
import com.oddlyclever.kucene.JoinQuery
import com.oddlyclever.kucene.KnnByteVectorQuery
import com.oddlyclever.kucene.KnnFloatVectorQuery
import com.oddlyclever.kucene.LatLonQuery
import com.oddlyclever.kucene.LatLonShapeDocValuesQuery
import com.oddlyclever.kucene.LatLonShapeQuery
import com.oddlyclever.kucene.XYDocValuesPointInGeometryQuery
import com.oddlyclever.kucene.LongMultiRangeQuery
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MatchNoDocsQuery
import com.oddlyclever.kucene.MoreLikeThisQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.MultiRangeQuery
import com.oddlyclever.kucene.NumericDocValuesMultiRangeQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PhraseWildcardQuery
import com.oddlyclever.kucene.PhraseWildcardTerm
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.RangeFieldQuery
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.SortedDocValuesMultiRangeQuery
import com.oddlyclever.kucene.SortedNumericDocValuesMultiRangeQuery
import com.oddlyclever.kucene.SortedSetDocValuesMultiRangeQuery
import com.oddlyclever.kucene.SortedDocValuesRangeQuery
import com.oddlyclever.kucene.SortedDocValuesSetQuery
import com.oddlyclever.kucene.SortedNumericDocValuesSetQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermAutomatonQuery
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.ToChildBlockJoinQuery
import com.oddlyclever.kucene.ToParentBlockJoinQuery
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.XYShapeDocValuesQuery
import com.oddlyclever.kucene.XYPointQuery
import com.oddlyclever.kucene.XYShapeQuery
import com.oddlyclever.kucene.evaluateDocumentSpans
import com.oddlyclever.kucene.matchesTermRange
import com.oddlyclever.kucene.matchesWildcardPattern

/**
 * A single query match within source text.
 *
 * [startOffset] and [endOffset] are UTF-16 code-unit indices matching [String] indexing, and
 * [lineNumber] is 1-based counting `\n` line breaks only.
 */
public data class MatchedSpan(
    public val startOffset: Int,
    public val endOffset: Int,
    public val term: String,
    public val lineNumber: Int,
)

/**
 * A highlighted snippet extracted around matched spans, with UTF-16 source bounds
 * ([startOffset], [endOffset]) and 1-based [startLine] (counting `\n` line breaks only).
 */
public data class HighlightFragment(
    public val text: String,
    public val startOffset: Int,
    public val endOffset: Int,
    public val startLine: Int,
    public val spans: List<MatchedSpan>,
)

/**
 * Extracts matched token spans, inline highlights, and ranked snippets for [Query] matches
 * against a field's source text.
 *
 * This is Kucene's ergonomic high-level highlighter; for direct parity with Apache Lucene's
 * `org.apache.lucene.search.highlight.Highlighter` (`getBestFragment`, `getBestTextFragments`,
 * `encoder`, `fragmentScorer`, `maxDocCharsToAnalyze`, `textFragmenter`), use [ClassicHighlighter].
 *
 * Pass the same [analyzer] used when indexing the field so highlighted spans align with indexed
 * terms and positions.
 */
public class Highlighter(
    private val analyzer: Analyzer = StandardAnalyzer,
    private val preTag: String = "<b>",
    private val postTag: String = "</b>",
    private val fragmentSize: Int = 100,
) {
    init {
        require(fragmentSize > 0) { "fragmentSize must be positive" }
    }

    /**
     * Returns sorted, deduplicated [MatchedSpan]s in [text] for [field] matching [query].
     */
    public fun findSpans(field: String, text: String, query: Query): List<MatchedSpan> {
        if (text.isEmpty()) return emptyList()
        val tokens = analyzer.tokenize(field, text)
        if (tokens.isEmpty()) return emptyList()

        val lineStarts = computeLineStarts(text)
        val matchedTokens = LinkedHashSet<Token>()
        collectMatchedTokens(field, tokens, query, matchedTokens)

        return matchedTokens
            .sortedWith(compareBy<Token> { it.startOffset }.thenBy { it.endOffset })
            .map { token ->
                MatchedSpan(
                    startOffset = token.startOffset,
                    endOffset = token.endOffset,
                    term = token.term,
                    lineNumber = lineNumberAt(lineStarts, token.startOffset),
                )
            }
    }

    /**
     * Returns [text] with every matched span wrapped in [preTag] and [postTag].
     */
    public fun highlight(field: String, text: String, query: Query): String {
        val spans = findSpans(field, text, query)
        if (spans.isEmpty()) return text
        return renderRange(text, 0, text.length, spans)
    }

    /**
     * Extracts up to [maxFragments] non-overlapping snippets targeting [fragmentSize] UTF-16
     * characters centered around matched spans, ranked by distinct matched terms then total span
     * count.
     *
     * A fragment may exceed [fragmentSize] when a single matched span extends past the window or is
     * itself longer than [fragmentSize].
     */
    public fun bestFragments(
        field: String,
        text: String,
        query: Query,
        maxFragments: Int = 3,
    ): List<HighlightFragment> {
        require(maxFragments >= 0) { "maxFragments must be non-negative" }
        if (maxFragments == 0 || text.isEmpty()) return emptyList()

        val spans = findSpans(field, text, query)
        if (spans.isEmpty()) return emptyList()

        val lineStarts = computeLineStarts(text)
        val candidates = mutableListOf<FragmentCandidate>()
        var idx = 0
        var prevWindowEnd = 0
        while (idx < spans.size) {
            val anchor = spans[idx]
            var windowStart = maxOf(prevWindowEnd, (anchor.startOffset - fragmentSize / 4).coerceAtLeast(0))
            var windowEnd = (windowStart + fragmentSize).coerceAtMost(text.length)

            // Expand end slightly if needed so we don't split the anchor span.
            if (windowEnd < anchor.endOffset) {
                windowEnd = anchor.endOffset.coerceAtMost(text.length)
                windowStart = maxOf(prevWindowEnd, (windowEnd - fragmentSize).coerceAtLeast(0))
            }

            // Snap boundaries away from mid-word cuts when possible without overlapping prior windows.
            windowStart = snapStartBoundary(text, windowStart, anchor.startOffset).coerceAtLeast(prevWindowEnd)
            windowEnd = snapEndBoundary(text, windowEnd, anchor.endOffset)

            // Ensure no span inside the window is sliced in half.
            val contained = spans.filter { it.startOffset >= windowStart && it.startOffset < windowEnd }
            if (contained.isNotEmpty()) {
                val maxSpanEnd = contained.maxOf { it.endOffset }
                if (maxSpanEnd > windowEnd) {
                    windowEnd = maxSpanEnd
                }
            }

            val windowSpans = spans.filter { it.startOffset >= windowStart && it.endOffset <= windowEnd }
            val distinctTerms = windowSpans.mapTo(HashSet()) { it.term }.size
            candidates.add(
                FragmentCandidate(
                    startOffset = windowStart,
                    endOffset = windowEnd,
                    spans = windowSpans,
                    score = distinctTerms * 1000 + windowSpans.size,
                ),
            )
            prevWindowEnd = windowEnd

            // Advance past spans already covered by this window.
            val nextIdx = spans.indexOfFirst { it.endOffset > windowEnd }
            idx = if (nextIdx == -1) spans.size else nextIdx
        }

        return candidates
            .sortedWith(compareByDescending<FragmentCandidate> { it.score }.thenBy { it.startOffset })
            .take(maxFragments)
            .sortedBy { it.startOffset }
            .map { candidate ->
                HighlightFragment(
                    text = renderRange(text, candidate.startOffset, candidate.endOffset, candidate.spans),
                    startOffset = candidate.startOffset,
                    endOffset = candidate.endOffset,
                    startLine = lineNumberAt(lineStarts, candidate.startOffset),
                    spans = candidate.spans,
                )
            }
    }

    private data class FragmentCandidate(
        val startOffset: Int,
        val endOffset: Int,
        val spans: List<MatchedSpan>,
        val score: Int,
    )

    private fun collectMatchedTokens(
        field: String,
        tokens: List<Token>,
        query: Query,
        out: MutableSet<Token>,
    ): Unit = collectQueryMatchedTokens(field, tokens, query, out)

    private fun renderRange(
        text: String,
        rangeStart: Int,
        rangeEnd: Int,
        spans: List<MatchedSpan>,
    ): String {
        val sb = StringBuilder(rangeEnd - rangeStart + spans.size * (preTag.length + postTag.length))
        var cursor = rangeStart
        for (span in spans) {
            if (span.startOffset < cursor || span.endOffset > rangeEnd) continue
            sb.append(text, cursor, span.startOffset)
            sb.append(preTag)
            sb.append(text, span.startOffset, span.endOffset)
            sb.append(postTag)
            cursor = span.endOffset
        }
        sb.append(text, cursor, rangeEnd)
        return sb.toString()
    }

    private fun computeLineStarts(text: String): IntArray {
        val starts = mutableListOf(0)
        for (i in text.indices) {
            if (text[i] == '\n') starts.add(i + 1)
        }
        return starts.toIntArray()
    }

    private fun lineNumberAt(lineStarts: IntArray, offset: Int): Int {
        var lo = 0
        var hi = lineStarts.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lineStarts[mid] <= offset) {
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return hi + 1
    }

    private fun snapStartBoundary(text: String, candidateStart: Int, anchorStart: Int): Int {
        if (candidateStart == 0) return 0
        var i = candidateStart
        while (i < anchorStart && !text[i - 1].isWhitespace()) {
            i++
        }
        return i
    }

    private fun snapEndBoundary(text: String, candidateEnd: Int, anchorEnd: Int): Int {
        if (candidateEnd >= text.length) return text.length
        var i = candidateEnd
        while (i > anchorEnd && !text[i - 1].isWhitespace() && i < text.length && !text[i].isWhitespace()) {
            i--
        }
        return if (i <= anchorEnd) candidateEnd else i
    }
}

internal data class WeightedMatchSpan(
    val startOffset: Int,
    val endOffset: Int,
    val term: String,
    val freqInDoc: Int,
)

internal fun collectQueryMatchedTokens(
    field: String,
    tokens: List<Token>,
    query: Query,
    out: MutableSet<Token>,
    highlightPhrasesStrictly: Boolean = true,
    handleMultiTermQuery: Boolean = true,
    fieldMatcher: ((String) -> Boolean)? = null,
    onWeightedSpan: ((WeightedMatchSpan) -> Unit)? = null,
) {
    fun matchesField(queryField: String): Boolean =
        fieldMatcher?.invoke(queryField) ?: (queryField == field)

    when (query) {
        is MatchAllDocsQuery, is com.oddlyclever.kucene.FunctionQuery -> Unit
        is TermQuery -> {
            if (matchesField(query.field)) {
                for (token in tokens) {
                    if (token.term == query.term) out.add(token)
                }
            }
        }
        is PrefixQuery -> {
            if (handleMultiTermQuery && matchesField(query.field)) {
                for (token in tokens) {
                    if (token.term.startsWith(query.prefix)) out.add(token)
                }
            }
        }
        is WildcardQuery -> {
            if (handleMultiTermQuery && matchesField(query.field)) {
                for (token in tokens) {
                    if (matchesWildcardPattern(token.term, query.pattern)) out.add(token)
                }
            }
        }
        is TermRangeQuery -> {
            if (handleMultiTermQuery && matchesField(query.field)) {
                for (token in tokens) {
                    if (matchesTermRange(
                            token.term,
                            query.lowerTerm,
                            query.upperTerm,
                            query.includeLower,
                            query.includeUpper,
                        )
                    ) {
                        out.add(token)
                    }
                }
            }
        }
        is PhraseQuery -> {
            if (matchesField(query.field) && query.terms.isNotEmpty()) {
                if (!highlightPhrasesStrictly) {
                    val termSet = query.terms.toHashSet()
                    for (token in tokens) {
                        if (token.term in termSet) out.add(token)
                    }
                } else if (query.terms.size == 1) {
                    val target = query.terms[0]
                    for (token in tokens) {
                        if (token.term == target) out.add(token)
                    }
                } else {
                    val byTerm = tokens.groupBy { it.term }
                    val tokenLists = query.terms.map { byTerm[it] ?: return }
                    if (onWeightedSpan != null) {
                        val groups = ArrayList<List<Token>>()
                        collectSlotPhraseTokens(query.terms, tokenLists, query.positions, query.slop, out) { grp ->
                            groups.add(grp)
                        }
                        val label = query.terms.joinToString(" ")
                        for (grp in groups) {
                            onWeightedSpan(
                                WeightedMatchSpan(
                                    startOffset = grp.minOf { it.startOffset },
                                    endOffset = grp.maxOf { it.endOffset },
                                    term = label,
                                    freqInDoc = groups.size,
                                ),
                            )
                        }
                    } else {
                        collectSlotPhraseTokens(query.terms, tokenLists, query.positions, query.slop, out)
                    }
                }
            }
        }
        is MultiPhraseQuery -> {
            if (matchesField(query.field) && query.termArrays.isNotEmpty() && query.termArrays.all { it.isNotEmpty() }) {
                if (!highlightPhrasesStrictly) {
                    val accepted = HashSet<String>()
                    query.termArrays.forEach { accepted.addAll(it) }
                    for (token in tokens) {
                        if (token.term in accepted) out.add(token)
                    }
                } else if (query.termArrays.size == 1) {
                    val accepted = query.termArrays[0].toHashSet()
                    for (token in tokens) {
                        if (token.term in accepted) out.add(token)
                    }
                } else {
                    val slotSets = query.termArrays.map { it.toHashSet() }
                    val tokenLists = slotSets.map { set ->
                        val list = tokens.filter { it.term in set }
                        if (list.isEmpty()) return
                        list
                    }
                    val slotKeys = query.termArrays.map { it.sorted().distinct().joinToString("\u0000") }
                    if (onWeightedSpan != null) {
                        val groups = ArrayList<List<Token>>()
                        collectSlotPhraseTokens(slotKeys, tokenLists, query.positions, query.slop, out) { grp ->
                            groups.add(grp)
                        }
                        val label = query.termArrays.joinToString(" ") { it.first() }
                        for (grp in groups) {
                            onWeightedSpan(
                                WeightedMatchSpan(
                                    startOffset = grp.minOf { it.startOffset },
                                    endOffset = grp.maxOf { it.endOffset },
                                    term = label,
                                    freqInDoc = groups.size,
                                ),
                            )
                        }
                    } else {
                        collectSlotPhraseTokens(slotKeys, tokenLists, query.positions, query.slop, out)
                    }
                }
            }
        }
        is BoostQuery -> collectQueryMatchedTokens(field, tokens, query.query, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is ConstantScoreQuery -> collectQueryMatchedTokens(field, tokens, query.query, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is FuzzyQuery -> {
            if (handleMultiTermQuery && matchesField(query.field)) {
                for (token in tokens) {
                    if (query.matches(token.term)) out.add(token)
                }
            }
        }
        is DisjunctionMaxQuery -> {
            for (disjunct in query.disjuncts) {
                collectQueryMatchedTokens(field, tokens, disjunct, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
            }
        }
        is LongRangeQuery, is DoubleRangeQuery, is LatLonQuery, is KnnFloatVectorQuery, is KnnByteVectorQuery, is com.oddlyclever.kucene.KnnFloat16VectorQuery,
        is com.oddlyclever.kucene.DiversifyingChildrenFloatKnnVectorQuery, is com.oddlyclever.kucene.DiversifyingChildrenByteKnnVectorQuery, is com.oddlyclever.kucene.DiversifyingChildrenFloat16KnnVectorQuery,
        is com.oddlyclever.kucene.FloatVectorSimilarityQuery, is com.oddlyclever.kucene.ByteVectorSimilarityQuery, is com.oddlyclever.kucene.Float16VectorSimilarityQuery,
        is com.oddlyclever.kucene.SeededKnnVectorQuery, is com.oddlyclever.kucene.PatienceKnnVectorQuery -> Unit
        is com.oddlyclever.kucene.BayesianScoreQuery -> collectQueryMatchedTokens(field, tokens, query.query, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is com.oddlyclever.kucene.LogOddsFusionQuery -> for (clause in query.clauses) collectQueryMatchedTokens(field, tokens, clause, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is IndriAndQuery -> for (clause in query.clauses) collectQueryMatchedTokens(field, tokens, clause.query, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is DocAndScoreQuery -> Unit
        is IndexSortSortedNumericDocValuesRangeQuery -> collectQueryMatchedTokens(field, tokens, query.fallbackQuery, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is MoreLikeThisQuery, is com.oddlyclever.kucene.FuzzyLikeThisQuery -> Unit
        is JoinQuery, is ToParentBlockJoinQuery, is ToChildBlockJoinQuery, is com.oddlyclever.kucene.NumericJoinQuery, is com.oddlyclever.kucene.TermsIncludingScoreQuery, is com.oddlyclever.kucene.PointInSetIncludingScoreQuery, is com.oddlyclever.kucene.ParentChildrenBlockJoinQuery, is com.oddlyclever.kucene.ParentsChildrenBlockJoinQuery -> Unit
        is FunctionScoreQuery -> collectQueryMatchedTokens(field, tokens, query.query, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is com.oddlyclever.kucene.FunctionQuery, is FunctionMatchQuery, is FunctionRangeQuery, is IntervalQuery, is MatchNoDocsQuery, is XYPointQuery, is LatLonShapeQuery, is XYShapeQuery, is RangeFieldQuery, is NumericDocValuesMultiRangeQuery, is SortedDocValuesMultiRangeQuery, is SortedNumericDocValuesMultiRangeQuery, is SortedSetDocValuesMultiRangeQuery, is MultiRangeQuery, is FeatureQuery, is LongMultiRangeQuery, is DoubleMultiRangeQuery, is FieldExistsQuery, is DocValuesRangeQuery, is SortedDocValuesRangeQuery,
        is SortedNumericDocValuesSetQuery, is SortedDocValuesSetQuery, is BinaryRangeFieldRangeQuery,
        is LatLonShapeDocValuesQuery, is XYShapeDocValuesQuery, is XYDocValuesPointInGeometryQuery,
        is com.oddlyclever.kucene.LongDistanceFeatureQuery, is com.oddlyclever.kucene.LatLonPointDistanceFeatureQuery, is com.oddlyclever.kucene.PointInSetQuery, is com.oddlyclever.kucene.LatLonDocValuesQuery, is com.oddlyclever.kucene.XYDocValuesQuery, is com.oddlyclever.kucene.PointPredicateQuery -> Unit
        is com.oddlyclever.kucene.NamedQuery -> collectQueryMatchedTokens(field, tokens, query.query, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is com.oddlyclever.kucene.HumanReadableQuery -> collectQueryMatchedTokens(field, tokens, query.wrappedQuery, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is com.oddlyclever.kucene.NGramPhraseQuery -> collectQueryMatchedTokens(field, tokens, query.rewrite(), out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is com.oddlyclever.kucene.RescoreTopNQuery -> collectQueryMatchedTokens(field, tokens, query.query, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is com.oddlyclever.kucene.MultiTermScoringQuery -> collectQueryMatchedTokens(field, tokens, query.query, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is com.oddlyclever.kucene.IndexOrDocValuesQuery -> collectQueryMatchedTokens(field, tokens, query.indexQuery, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is TermInSetQuery -> if (matchesField(query.field)) for (token in tokens) if (token.term in query.terms) out.add(token)
        is com.oddlyclever.kucene.SynonymQuery -> if (matchesField(query.field)) for (token in tokens) if (token.term in query.terms) out.add(token)
        is com.oddlyclever.kucene.BlendedTermQuery -> for ((q, _) in query.terms) collectQueryMatchedTokens(field, tokens, q, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is CommonTermsQuery -> if (matchesField(query.field)) for (token in tokens) if (token.term in query.terms) out.add(token)
        is CoveringQuery -> for (q in query.queries) collectQueryMatchedTokens(field, tokens, q, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
        is PhraseWildcardQuery -> if (matchesField(query.field)) for (token in tokens) {
            if (query.terms.any { t -> when (t) { is PhraseWildcardTerm.Single -> t.term == token.term; is PhraseWildcardTerm.Multi -> com.oddlyclever.kucene.matchesPhraseWildcard(t, token.term) } }) out.add(token)
        }
        is TermAutomatonQuery -> if (matchesField(query.field)) {
            val terms = query.terms()
            for (token in tokens) if (token.term in terms) out.add(token)
        }
        is CombinedFieldQuery -> if (query.fields.keys.any { matchesField(it) }) for (token in tokens) if (token.term in query.terms) out.add(token)
        is DrillDownQuery -> query.baseQuery?.let { collectQueryMatchedTokens(field, tokens, it, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan) }
        is RegexpQuery -> {
            if (handleMultiTermQuery && matchesField(query.field)) {
                for (token in tokens) {
                    if (query.matches(token.term)) out.add(token)
                }
            }
        }
        is AutomatonQuery -> {
            if (handleMultiTermQuery && matchesField(query.field)) {
                for (token in tokens) {
                    if (query.matches(token.term)) out.add(token)
                }
            }
        }
        is SpanQuery -> {
            if (matchesField(query.field) && tokens.isNotEmpty()) {
                if (!highlightPhrasesStrictly) {
                    val terms = HashSet<String>()
                    collectSpanTerms(query, terms)
                    for (token in tokens) {
                        if (token.term in terms) out.add(token)
                    }
                } else {
                    val positionsByTerm = HashMap<String, MutableList<Int>>()
                    for (token in tokens) {
                        positionsByTerm.getOrPut(token.term) { mutableListOf() }.add(token.position)
                    }
                    val spans = evaluateDocumentSpans(query, positionsByTerm, positionsByTerm.keys)
                    if (spans.isNotEmpty()) {
                        if (onWeightedSpan != null) {
                            val label = query.toString()
                            for (s in spans) {
                                val covered = tokens.filter { it.position >= s.start && it.position < s.end }
                                if (covered.isNotEmpty()) {
                                    onWeightedSpan(
                                        WeightedMatchSpan(
                                            startOffset = covered.minOf { it.startOffset },
                                            endOffset = covered.maxOf { it.endOffset },
                                            term = label,
                                            freqInDoc = spans.size,
                                        ),
                                    )
                                }
                            }
                        } else {
                            for (token in tokens) {
                                if (spans.any { s -> token.position >= s.start && token.position < s.end }) {
                                    out.add(token)
                                }
                            }
                        }
                    }
                }
            }
        }
        is BooleanQuery -> {
            for (clause in query.clauses) {
                if (clause.occur != Occur.MustNot) {
                    collectQueryMatchedTokens(field, tokens, clause.query, out, highlightPhrasesStrictly, handleMultiTermQuery, fieldMatcher, onWeightedSpan)
                }
            }
        }
        else -> {
            val mtqMatchers = ArrayList<(String) -> Boolean>()
            query.visit(
                object : QueryVisitor() {
                    override fun acceptField(field: String): Boolean = matchesField(field)

                    override fun consumeTermsMatching(
                        query: Query,
                        field: String,
                        matcher: (String) -> Boolean,
                    ) {
                        if (handleMultiTermQuery && matchesField(field)) {
                            mtqMatchers.add(matcher)
                        }
                    }
                },
            )
            if (mtqMatchers.isNotEmpty()) {
                for (token in tokens) {
                    if (mtqMatchers.any { it(token.term) }) out.add(token)
                }
            }
        }
    }
}

private fun collectSpanTerms(query: SpanQuery, out: MutableSet<String>) {
    when (query) {
        is com.oddlyclever.kucene.SpanGapQuery -> Unit
        is com.oddlyclever.kucene.SpanTermQuery -> out.add(query.term)
        is com.oddlyclever.kucene.SpanNearQuery -> query.clauses.forEach { collectSpanTerms(it, out) }
        is com.oddlyclever.kucene.SpanOrQuery -> query.clauses.forEach { collectSpanTerms(it, out) }
        is com.oddlyclever.kucene.SpanNotQuery -> collectSpanTerms(query.include, out)
        is com.oddlyclever.kucene.SpanFirstQuery -> collectSpanTerms(query.match, out)
        is com.oddlyclever.kucene.SpanPositionRangeQuery -> collectSpanTerms(query.match, out)
        is com.oddlyclever.kucene.SpanMultiTermQueryWrapper -> Unit
        is com.oddlyclever.kucene.SpanContainingQuery -> { collectSpanTerms(query.big, out); collectSpanTerms(query.little, out) }
        is com.oddlyclever.kucene.SpanWithinQuery -> { collectSpanTerms(query.big, out); collectSpanTerms(query.little, out) }
        is com.oddlyclever.kucene.FieldMaskingSpanQuery -> collectSpanTerms(query.maskedQuery, out)
        is com.oddlyclever.kucene.PayloadScoreQuery -> collectSpanTerms(query.wrappedQuery, out)
        is com.oddlyclever.kucene.SpanPayloadCheckQuery -> collectSpanTerms(query.match, out)
        is com.oddlyclever.kucene.SpanPositionCheckQuery -> collectSpanTerms(query.match, out)
    }
}

private fun collectSlotPhraseTokens(
    terms: List<String>,
    tokenLists: List<List<Token>>,
    positions: List<Int>,
    slop: Int,
    out: MutableSet<Token>,
    onGroupMatch: ((List<Token>) -> Unit)? = null,
) {
    val basePos = positions[0]
    val relOffsets = IntArray(positions.size) { positions[it] - basePos }

    if (slop == 0) {
        val posSets = tokenLists.map { list -> list.groupBy { it.position } }
        for (startToken in tokenLists[0]) {
            val matched = ArrayList<Token>(terms.size)
            matched.add(startToken)
            var ok = true
            for (i in 1 until terms.size) {
                val slotMatches = posSets[i][startToken.position + relOffsets[i]]
                if (slotMatches == null) {
                    ok = false
                    break
                }
                matched.addAll(slotMatches)
            }
            if (ok) {
                if (onGroupMatch != null) onGroupMatch(matched) else out.addAll(matched)
            }
        }
        return
    }

    // Sloppy edit-distance phrase matching (matches Lucene SloppyPhraseMatcher semantics).
    val indices = IntArray(terms.size) { 0 }
    val hasRepeats = terms.toSet().size < terms.size
    if (hasRepeats) {
        for (i in terms.indices) {
            for (j in 0 until i) {
                while (terms[i] == terms[j] &&
                    tokenLists[i][indices[i]].position <= tokenLists[j][indices[j]].position
                ) {
                    if (indices[i] + 1 >= tokenLists[i].size) return
                    indices[i]++
                }
            }
        }
    }

    var end = terms.indices.maxOf { tokenLists[it][indices[it]].position - relOffsets[it] }
    while (true) {
        var minIdx = 0
        for (i in 1 until terms.size) {
            val ni = tokenLists[i][indices[i]].position - relOffsets[i]
            val nMin = tokenLists[minIdx][indices[minIdx]].position - relOffsets[minIdx]
            if (ni < nMin || (ni == nMin && relOffsets[i] < relOffsets[minIdx])) {
                minIdx = i
            }
        }
        var nextMin = Int.MAX_VALUE
        for (i in terms.indices) {
            if (i != minIdx) {
                val ni = tokenLists[i][indices[i]].position - relOffsets[i]
                if (ni < nextMin) nextMin = ni
            }
        }

        var bestMatchLength = end - (tokenLists[minIdx][indices[minIdx]].position - relOffsets[minIdx])
        var bestSnapshot = Array(terms.size) { tokenLists[it][indices[it]] }
        var exhausted = false

        while (true) {
            if (indices[minIdx] + 1 >= tokenLists[minIdx].size) {
                exhausted = true
                break
            }
            indices[minIdx]++
            if (hasRepeats && !resolveHighlightRepeats(terms, tokenLists, relOffsets, indices, minIdx)) {
                exhausted = true
                break
            }
            val newNorm = tokenLists[minIdx][indices[minIdx]].position - relOffsets[minIdx]
            if (hasRepeats) {
                for (i in terms.indices) {
                    val ni = tokenLists[i][indices[i]].position - relOffsets[i]
                    if (ni > end) end = ni
                }
            } else if (newNorm > end) {
                end = newNorm
            }
            if (newNorm > nextMin) {
                break
            }
            val candidateLen = end - newNorm
            if (candidateLen < bestMatchLength) {
                bestMatchLength = candidateLen
                bestSnapshot = Array(terms.size) { tokenLists[it][indices[it]] }
            }
        }

        if (bestMatchLength <= slop) {
            if (onGroupMatch != null) onGroupMatch(bestSnapshot.toList()) else out.addAll(bestSnapshot)
        }
        if (exhausted) break
    }
}

private fun resolveHighlightRepeats(
    terms: List<String>,
    tokenLists: List<List<Token>>,
    relOffsets: IntArray,
    indices: IntArray,
    movedIdx: Int,
): Boolean {
    var changed = true
    while (changed) {
        changed = false
        val movedPos = tokenLists[movedIdx][indices[movedIdx]].position
        for (i in terms.indices) {
            if (i == movedIdx || terms[i] != terms[movedIdx]) continue
            if (tokenLists[i][indices[i]].position == movedPos) {
                val advIdx = if (relOffsets[movedIdx] >= relOffsets[i]) movedIdx else i
                if (indices[advIdx] + 1 >= tokenLists[advIdx].size) return false
                indices[advIdx]++
                changed = true
                break
            }
        }
    }
    return true
}
