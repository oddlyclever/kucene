package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.AutomatonQuery
import com.oddlyclever.kucene.BayesianScoreQuery
import com.oddlyclever.kucene.BinaryRangeFieldRangeQuery
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ByteVectorSimilarityQuery
import com.oddlyclever.kucene.CombinedFieldQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.DocAndScoreQuery
import com.oddlyclever.kucene.DrillDownQuery
import com.oddlyclever.kucene.Float16VectorSimilarityQuery
import com.oddlyclever.kucene.FloatVectorSimilarityQuery
import com.oddlyclever.kucene.FunctionScoreQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.HumanReadableQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.IndexSortSortedNumericDocValuesRangeQuery
import com.oddlyclever.kucene.IndriAndQuery
import com.oddlyclever.kucene.LatLonShapeDocValuesQuery
import com.oddlyclever.kucene.LogOddsFusionQuery
import com.oddlyclever.kucene.MoreLikeThisQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.MultiRangeQuery
import com.oddlyclever.kucene.NGramPhraseQuery
import com.oddlyclever.kucene.SortedNumericDocValuesMultiRangeQuery
import com.oddlyclever.kucene.SortedSetDocValuesMultiRangeQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PatienceKnnVectorQuery
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.RescoreTopNQuery
import com.oddlyclever.kucene.SeededKnnVectorQuery
import com.oddlyclever.kucene.SortedDocValuesSetQuery
import com.oddlyclever.kucene.SortedNumericDocValuesSetQuery
import com.oddlyclever.kucene.XYDocValuesPointInGeometryQuery
import com.oddlyclever.kucene.XYShapeDocValuesQuery
import com.oddlyclever.kucene.SpanFirstQuery
import com.oddlyclever.kucene.SpanMultiTermQueryWrapper
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanNotQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanPositionCheckQuery
import com.oddlyclever.kucene.SpanPositionRangeQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.TopDocs
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.StoredValue
import kotlin.math.max
import kotlin.math.min

/**
 * Source of token offsets used by [UnifiedHighlighter] for a given field, matching Apache Lucene's
 * `UnifiedHighlighter.OffsetSource`.
 */
public enum class OffsetSource {
    /** Offsets are read directly from postings (`DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS`). */
    POSTINGS,

    /** Offsets are read from stored term vectors (`TermVectors`). */
    TERM_VECTORS,

    /** Postings provide offsets while term vectors restrict candidate multi-term matches. */
    POSTINGS_WITH_TERM_VECTORS,

    /** Offsets are computed by re-analyzing the stored field text with the configured [Analyzer]. */
    ANALYSIS,

    /** No offset extraction needed for this highlight configuration. */
    NONE_NEEDED,
}

/**
 * Flags controlling matching and scoring behavior in [UnifiedHighlighter], matching Apache
 * Lucene's `UnifiedHighlighter.HighlightFlag`.
 */
public enum class HighlightFlag {
    /** Highlight phrase and span queries strictly according to their positional constraints. */
    PHRASES,

    /** Expand multi-term queries (prefix, wildcard, fuzzy, regexp, range) when highlighting. */
    MULTI_TERM_QUERY,

    /** Prefer full passage scoring precision over fast-path heuristics. */
    PASSAGE_RELEVANCY_OVER_SPEED,

    /** Match using exact match weights/positions where available. */
    WEIGHT_MATCHES,
}

/**
 * Passage-based highlighter modelled on Apache Lucene's `UnifiedHighlighter`.
 *
 * Unlike snippet extractors tied to fixed-width windows, [UnifiedHighlighter] delegates boundary
 * discovery to a [BreakIterator] (such as [SentenceBreakIterator], [WholeBreakIterator],
 * [CustomSeparatorBreakIterator], or [LengthGoalBreakIterator]), ranks candidate passages using BM25
 * via [PassageScorer], formats overlapping matches and ellipses with [PassageFormatter], and reads
 * character offsets either directly from postings (`OffsetSource.POSTINGS`) or by re-analyzing
 * stored field text (`OffsetSource.ANALYSIS`).
 */
public class UnifiedHighlighter private constructor(
    private val searcher: IndexSearcher?,
    private val analyzer: Analyzer,
    private val breakIteratorFactory: () -> BreakIterator,
    private val scorer: PassageScorer,
    private val formatter: PassageFormatter,
    private val maxLength: Int,
    private val maxNoHighlightPassages: Int,
    private val passageSortComparator: Comparator<Passage>,
    private val fieldMatcher: ((String) -> Boolean)?,
    private val highlightPhrasesStrictly: Boolean,
    private val handleMultiTermQuery: Boolean,
    private val weightMatches: Boolean,
    private val flags: Set<HighlightFlag>,
) {
    /**
     * Constructs a [UnifiedHighlighter] backed by [searcher] (or `null` when using
     * [highlightWithoutSearcher] only) and [analyzer].
     */
    public constructor(
        searcher: IndexSearcher?,
        analyzer: Analyzer = StandardAnalyzer,
    ) : this(
        searcher = searcher,
        analyzer = analyzer,
        breakIteratorFactory = { SentenceBreakIterator() },
        scorer = PassageScorer(),
        formatter = DefaultPassageFormatter(),
        maxLength = DEFAULT_MAX_LENGTH,
        maxNoHighlightPassages = -1,
        passageSortComparator = compareBy { it.startOffset },
        fieldMatcher = null,
        highlightPhrasesStrictly = true,
        handleMultiTermQuery = true,
        weightMatches = true,
        flags = setOf(
            HighlightFlag.PHRASES,
            HighlightFlag.MULTI_TERM_QUERY,
            HighlightFlag.PASSAGE_RELEVANCY_OVER_SPEED,
            HighlightFlag.WEIGHT_MATCHES,
        ),
    )

    /** Fluent builder for customizing [UnifiedHighlighter], matching Lucene's `UnifiedHighlighter.Builder`. */
    public class Builder(
        private val searcher: IndexSearcher?,
        private val analyzer: Analyzer = StandardAnalyzer,
    ) {
        private var breakIteratorFactory: () -> BreakIterator = { SentenceBreakIterator() }
        private var scorer: PassageScorer = PassageScorer()
        private var formatter: PassageFormatter = DefaultPassageFormatter()
        private var maxLength: Int = DEFAULT_MAX_LENGTH
        private var maxNoHighlightPassages: Int = -1
        private var passageSortComparator: Comparator<Passage> = compareBy { it.startOffset }
        private var fieldMatcher: ((String) -> Boolean)? = null
        private var highlightPhrasesStrictly: Boolean? = null
        private var handleMultiTermQuery: Boolean? = null
        private var weightMatches: Boolean? = null
        private var flags: MutableSet<HighlightFlag> = LinkedHashSet()

        /** Sets the [BreakIterator] supplier invoked per field highlight pass. */
        public fun withBreakIterator(factory: () -> BreakIterator): Builder = apply {
            breakIteratorFactory = factory
        }

        /** Sets the [PassageScorer] used to rank candidate passages. */
        public fun withScorer(value: PassageScorer): Builder = apply {
            scorer = value
        }

        /** Sets the [PassageFormatter] used to render top passages to a snippet string. */
        public fun withFormatter(value: PassageFormatter): Builder = apply {
            formatter = value
        }

        /** Sets the maximum number of characters analyzed/highlighted per field value. */
        public fun withMaxLength(value: Int): Builder = apply {
            require(value in 0 until Int.MAX_VALUE) { "maxLength must be >= 0 and < Int.MAX_VALUE" }
            maxLength = value
        }

        /**
         * Sets the maximum number of summary passages returned when a document has zero matches
         * (`-1` defaults to `maxPassages`; `0` returns `null` when no highlights exist).
         */
        public fun withMaxNoHighlightPassages(value: Int): Builder = apply {
            maxNoHighlightPassages = value
        }

        /** Sets the comparator ordering the top selected [Passage]s prior to formatting. */
        public fun withPassageSortComparator(value: Comparator<Passage>): Builder = apply {
            passageSortComparator = value
        }

        /** Sets a predicate matching query field names eligible to highlight target fields. */
        public fun withFieldMatcher(predicate: (String) -> Boolean): Builder = apply {
            fieldMatcher = predicate
        }

        /** Controls whether phrases and spans enforce exact relative positions when highlighting. */
        public fun withHighlightPhrasesStrictly(value: Boolean): Builder = apply {
            highlightPhrasesStrictly = value
        }

        /** Controls whether multi-term queries are expanded against field terms when highlighting. */
        public fun withHandleMultiTermQuery(value: Boolean): Builder = apply {
            handleMultiTermQuery = value
        }

        /** Controls whether multi-term phrase/span matches are emitted as combined match spans. */
        public fun withWeightMatches(value: Boolean): Builder = apply {
            weightMatches = value
        }

        /** Adds behavior [HighlightFlag]s. */
        public fun withFlags(values: Set<HighlightFlag>): Builder = apply {
            flags.addAll(values)
        }

        /** Builds the configured [UnifiedHighlighter]. */
        public fun build(): UnifiedHighlighter {
            val strictPhrases = highlightPhrasesStrictly ?: true
            val handleMtq = handleMultiTermQuery ?: true
            val resolvedWeightMatches = weightMatches ?: true
            val resolvedFlags = LinkedHashSet(flags).apply {
                if (strictPhrases) add(HighlightFlag.PHRASES)
                if (handleMtq) add(HighlightFlag.MULTI_TERM_QUERY)
                if (resolvedWeightMatches) add(HighlightFlag.WEIGHT_MATCHES)
            }
            return UnifiedHighlighter(
                searcher = searcher,
                analyzer = analyzer,
                breakIteratorFactory = breakIteratorFactory,
                scorer = scorer,
                formatter = formatter,
                maxLength = maxLength,
                maxNoHighlightPassages = maxNoHighlightPassages,
                passageSortComparator = passageSortComparator,
                fieldMatcher = fieldMatcher,
                highlightPhrasesStrictly = strictPhrases,
                handleMultiTermQuery = handleMtq,
                weightMatches = resolvedWeightMatches,
                flags = resolvedFlags,
            )
        }
    }

    /** Returns the [HighlightFlag] set active on this highlighter. */
    public fun getFlags(): Set<HighlightFlag> = flags.toSet()

    /**
     * Determines the [OffsetSource] used for [field] from the index's [FieldInfo] metadata.
     */
    public fun getOffsetSource(field: String): OffsetSource {
        val fieldInfo = findFieldInfo(field) ?: return OffsetSource.ANALYSIS
        return if (fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS) {
            OffsetSource.POSTINGS
        } else {
            OffsetSource.ANALYSIS
        }
    }

    /**
     * Highlights [field] across every hit in [topDocs] for [query], keeping up to [maxPassages] per
     * document.
     */
    public fun highlight(
        field: String,
        query: Query,
        topDocs: TopDocs,
        maxPassages: Int = 1,
    ): List<String?> = highlightFields(listOf(field), query, topDocs, intArrayOf(maxPassages)).getValue(field)

    /**
     * Highlights multiple [fields] across every hit in [topDocs] for [query].
     */
    public fun highlightFields(
        fields: List<String>,
        query: Query,
        topDocs: TopDocs,
        maxPassages: IntArray? = null,
    ): Map<String, List<String?>> {
        val activeSearcher = checkNotNull(searcher) {
            "highlight/highlightFields requires an IndexSearcher; use highlightWithoutSearcher otherwise"
        }
        require(fields.isNotEmpty()) { "fields must not be empty" }
        val resolvedMaxPassages = maxPassages ?: IntArray(fields.size) { 1 }
        require(resolvedMaxPassages.size == fields.size) { "maxPassages length must match fields length" }

        val leaves = activeSearcher.reader.leaves()
        val result = LinkedHashMap<String, MutableList<String?>>(fields.size)
        for (field in fields) {
            result[field] = MutableList(topDocs.scoreDocs.size) { null }
        }

        val storedFieldsReader = activeSearcher.reader.storedFields()
        val fieldSources = fields.associateWith { getOffsetSource(it) }

        for ((docIdx, hit) in topDocs.scoreDocs.withIndex()) {
            val storedDoc = storedFieldsReader.document(hit.docId)
            val leafEntry = locateLeaf(leaves, hit.docId)
            for (fIdx in fields.indices) {
                val field = fields[fIdx]
                val maxPass = resolvedMaxPassages[fIdx]
                val values = storedDoc.fields
                    .filter { it.name == field }
                    .mapNotNull { entry ->
                        when (val v = entry.value) {
                            is StoredValue.Text -> v.value
                            is StoredValue.IntVal -> v.value.toString()
                            is StoredValue.LongVal -> v.value.toString()
                            is StoredValue.FloatVal -> v.value.toString()
                            is StoredValue.DoubleVal -> v.value.toString()
                            is StoredValue.Binary -> null
                        }
                    }
                if (values.isEmpty()) continue
                val content = if (values.size == 1) values[0] else values.joinToString(MULTIVAL_SEP_CHAR.toString())
                if (content.isEmpty()) continue

                val offsetSource = fieldSources.getValue(field)
                val passages = extractPassages(
                    field = field,
                    query = query,
                    content = content,
                    maxPassages = maxPass,
                    leaf = leafEntry?.first,
                    localDoc = leafEntry?.second ?: -1,
                    offsetSource = offsetSource,
                )
                result.getValue(field)[docIdx] = formatPassagesOrSummary(field, content, passages, maxPass)
            }
        }
        return result
    }

    /**
     * Highlights raw [content] directly without an [IndexSearcher], using [OffsetSource.ANALYSIS].
     */
    public fun highlightWithoutSearcher(
        field: String,
        query: Query,
        content: String,
        maxPassages: Int = 1,
    ): String? {
        if (content.isEmpty()) return null
        val passages = extractPassages(
            field = field,
            query = query,
            content = content,
            maxPassages = maxPassages,
            leaf = null,
            localDoc = -1,
            offsetSource = OffsetSource.ANALYSIS,
        )
        return formatPassagesOrSummary(field, content, passages, maxPassages)
    }

    /**
     * Returns the ranked [Passage]s for [content] without formatting them.
     */
    public fun highlightPassages(
        field: String,
        query: Query,
        content: String,
        maxPassages: Int = 1,
    ): List<Passage> {
        if (content.isEmpty()) return emptyList()
        return extractPassages(
            field = field,
            query = query,
            content = content,
            maxPassages = maxPassages,
            leaf = null,
            localDoc = -1,
            offsetSource = OffsetSource.ANALYSIS,
        )
    }

    private fun formatPassagesOrSummary(
        field: String,
        content: String,
        passages: List<Passage>,
        maxPassages: Int,
    ): String? {
        if (passages.isNotEmpty()) {
            return formatter.format(passages, content)
        }
        val summaryCount = if (maxNoHighlightPassages == -1) maxPassages else maxNoHighlightPassages
        if (summaryCount <= 0) return null

        val effectiveContent = if (content.length > maxLength) content.substring(0, maxLength) else content
        val bi = breakIteratorFactory()
        bi.setText(effectiveContent)
        val summaryPassages = ArrayList<Passage>(min(summaryCount, 10))
        var pos = bi.first()
        while (summaryPassages.size < summaryCount) {
            val next = bi.next()
            if (next == BreakIterator.DONE) break
            summaryPassages.add(
                Passage().apply {
                    startOffset = pos
                    endOffset = next
                },
            )
            pos = next
        }
        return if (summaryPassages.isEmpty()) null else formatter.format(summaryPassages, content)
    }

    private fun extractPassages(
        field: String,
        query: Query,
        content: String,
        maxPassages: Int,
        leaf: LeafReader?,
        localDoc: Int,
        offsetSource: OffsetSource,
    ): List<Passage> {
        require(maxPassages >= 0) { "maxPassages must be non-negative" }
        if (content.isEmpty() || maxPassages == 0) return emptyList()

        val effectiveContent = if (content.length > maxLength) content.substring(0, maxLength) else content
        val contentLength = effectiveContent.length

        val matches = if (offsetSource == OffsetSource.POSTINGS && leaf != null && localDoc >= 0) {
            extractFromPostings(field, query, leaf, localDoc, contentLength)
        } else {
            extractFromAnalysis(field, query, effectiveContent)
        }

        if (matches.isEmpty()) return emptyList()

        val sortedMatches = matches.sortedWith(compareBy<WeightedMatchSpan> { it.startOffset }.thenBy { it.endOffset })
        val bi = breakIteratorFactory()
        bi.setText(effectiveContent)

        val candidates = ArrayList<Passage>()
        var current = Passage()
        var lastPassageEnd = 0

        for (match in sortedMatches) {
            val start = match.startOffset
            val end = match.endOffset
            if (start < 0 || start >= contentLength || end <= start || end > contentLength) {
                continue
            }
            if (start >= current.endOffset) {
                if (current.startOffset != -1) {
                    current.score = scorer.score(current, contentLength)
                    candidates.add(current)
                    current = Passage()
                }
                val center = start + (end - start) / 2
                val rawPrev = bi.preceding(min(contentLength, max(start + 1, center)))
                val pStart = if (rawPrev == BreakIterator.DONE) lastPassageEnd else max(rawPrev, lastPassageEnd)
                current.startOffset = min(start, pStart)

                val followProbe = max(0, min(end - 1, center))
                val rawNext = bi.following(followProbe)
                val pEnd = if (rawNext == BreakIterator.DONE) contentLength else min(rawNext, contentLength)
                lastPassageEnd = max(end, pEnd)
                current.endOffset = lastPassageEnd
            }
            current.addMatch(start, end, match.term, match.freqInDoc)
        }

        if (current.startOffset != -1) {
            current.score = scorer.score(current, contentLength)
            candidates.add(current)
        }

        if (candidates.isEmpty()) return emptyList()

        val topPassages = candidates
            .sortedWith(compareByDescending<Passage> { it.score }.thenByDescending { it.startOffset })
            .take(maxPassages)
            .sortedWith(passageSortComparator)
        return topPassages
    }

    private fun extractFromAnalysis(
        field: String,
        query: Query,
        effectiveContent: String,
    ): List<WeightedMatchSpan> {
        val tokens = analyzer.tokenize(field, effectiveContent)
        if (tokens.isEmpty()) return emptyList()

        val docTermFreqs = HashMap<String, Int>(tokens.size)
        for (t in tokens) {
            docTermFreqs[t.term] = (docTermFreqs[t.term] ?: 0) + 1
        }
        return collectMatchSpans(field, query, tokens, docTermFreqs)
    }

    private fun extractFromPostings(
        field: String,
        query: Query,
        leaf: LeafReader,
        localDoc: Int,
        contentLength: Int,
    ): List<WeightedMatchSpan> {
        val terms = leaf.terms(field) ?: return emptyList()
        val exactTerms = LinkedHashSet<String>()
        val mtqPredicates = ArrayList<(String) -> Boolean>()
        collectPostingsCriteria(field, query, exactTerms, mtqPredicates)

        if (exactTerms.isEmpty() && mtqPredicates.isEmpty()) {
            return emptyList()
        }

        val tokens = ArrayList<Token>()
        val docTermFreqs = HashMap<String, Int>()
        val te = terms.iterator()

        if (mtqPredicates.isNotEmpty()) {
            while (true) {
                val term = te.next() ?: break
                if (term in exactTerms || mtqPredicates.any { it(term) }) {
                    readPostingTokens(field, term, te.postings(PostingsEnum.OFFSETS), localDoc, contentLength, tokens, docTermFreqs)
                }
            }
        } else {
            for (term in exactTerms) {
                if (te.seekExact(term)) {
                    readPostingTokens(field, term, te.postings(PostingsEnum.OFFSETS), localDoc, contentLength, tokens, docTermFreqs)
                }
            }
        }

        if (tokens.isEmpty()) return emptyList()
        return collectMatchSpans(field, query, tokens, docTermFreqs)
    }

    private fun collectMatchSpans(
        field: String,
        query: Query,
        tokens: List<Token>,
        docTermFreqs: Map<String, Int>,
    ): List<WeightedMatchSpan> {
        val tokenMatches = LinkedHashSet<Token>()
        val weightedMatches = ArrayList<WeightedMatchSpan>()
        val spanCallback: ((WeightedMatchSpan) -> Unit)? = if (weightMatches) {
            { weightedMatches.add(it.copy(freqInDoc = 1)) }
        } else {
            null
        }
        collectQueryMatchedTokens(
            field = field,
            tokens = tokens,
            query = query,
            out = tokenMatches,
            highlightPhrasesStrictly = highlightPhrasesStrictly,
            handleMultiTermQuery = handleMultiTermQuery,
            fieldMatcher = fieldMatcher,
            onWeightedSpan = spanCallback,
        )
        for (t in tokenMatches) {
            val freqInDoc = if (weightMatches) 1 else (docTermFreqs[t.term] ?: 1)
            weightedMatches.add(WeightedMatchSpan(t.startOffset, t.endOffset, t.term, freqInDoc))
        }
        return weightedMatches
    }

    private fun readPostingTokens(
        field: String,
        term: String,
        postings: PostingsEnum,
        localDoc: Int,
        contentLength: Int,
        tokensOut: MutableList<Token>,
        freqsOut: MutableMap<String, Int>,
    ) {
        if (postings.advance(localDoc) != localDoc) return
        val freq = postings.freq()
        freqsOut[term] = freq
        for (i in 0 until freq) {
            val pos = postings.nextPosition()
            val start = postings.startOffset()
            if (start == -1) {
                throw IllegalArgumentException("field '$field' was indexed without offsets, cannot highlight")
            }
            val end = postings.endOffset()
            if (start < contentLength && end > contentLength) continue
            tokensOut.add(Token(term = term, position = pos, startOffset = start, endOffset = end))
        }
    }

    private fun collectPostingsCriteria(
        field: String,
        query: Query,
        exactTerms: MutableSet<String>,
        mtqPredicates: MutableList<(String) -> Boolean>,
    ) {
        fun matchesField(queryField: String): Boolean =
            fieldMatcher?.invoke(queryField) ?: (queryField == field)

        when (query) {
            is TermQuery -> if (matchesField(query.field)) exactTerms.add(query.term)
            is PhraseQuery -> if (matchesField(query.field)) exactTerms.addAll(query.terms)
            is MultiPhraseQuery -> if (matchesField(query.field)) query.termArrays.forEach { exactTerms.addAll(it) }
            is TermInSetQuery -> if (matchesField(query.field)) exactTerms.addAll(query.terms)
            is com.oddlyclever.kucene.SynonymQuery -> if (matchesField(query.field)) exactTerms.addAll(query.terms.keys)
            is com.oddlyclever.kucene.BlendedTermQuery -> for ((q, _) in query.terms) if (matchesField(q.field)) exactTerms.add(q.term)
            is CombinedFieldQuery -> if (query.fields.keys.any { matchesField(it) }) exactTerms.addAll(query.terms)
            is PrefixQuery -> if (handleMultiTermQuery && matchesField(query.field)) {
                mtqPredicates.add { it.startsWith(query.prefix) }
            }
            is WildcardQuery -> if (handleMultiTermQuery && matchesField(query.field)) {
                mtqPredicates.add { com.oddlyclever.kucene.matchesWildcardPattern(it, query.pattern) }
            }
            is TermRangeQuery -> if (handleMultiTermQuery && matchesField(query.field)) {
                mtqPredicates.add {
                    com.oddlyclever.kucene.matchesTermRange(
                        it,
                        query.lowerTerm,
                        query.upperTerm,
                        query.includeLower,
                        query.includeUpper,
                    )
                }
            }
            is FuzzyQuery -> if (handleMultiTermQuery && matchesField(query.field)) {
                mtqPredicates.add { query.matches(it) }
            }
            is RegexpQuery -> if (handleMultiTermQuery && matchesField(query.field)) {
                mtqPredicates.add { query.matches(it) }
            }
            is AutomatonQuery -> if (handleMultiTermQuery && matchesField(query.field)) {
                mtqPredicates.add { query.matches(it) }
            }
            is BoostQuery -> collectPostingsCriteria(field, query.query, exactTerms, mtqPredicates)
            is ConstantScoreQuery -> collectPostingsCriteria(field, query.query, exactTerms, mtqPredicates)
            is FunctionScoreQuery -> collectPostingsCriteria(field, query.query, exactTerms, mtqPredicates)
            is HumanReadableQuery -> collectPostingsCriteria(field, query.wrappedQuery, exactTerms, mtqPredicates)
            is NGramPhraseQuery -> collectPostingsCriteria(field, query.rewrite(), exactTerms, mtqPredicates)
            is RescoreTopNQuery -> collectPostingsCriteria(field, query.query, exactTerms, mtqPredicates)
            is BayesianScoreQuery -> collectPostingsCriteria(field, query.query, exactTerms, mtqPredicates)
            is LogOddsFusionQuery -> query.clauses.forEach { collectPostingsCriteria(field, it, exactTerms, mtqPredicates) }
            is IndriAndQuery -> query.clauses.forEach { collectPostingsCriteria(field, it.query, exactTerms, mtqPredicates) }
            is DocAndScoreQuery -> Unit
            is IndexSortSortedNumericDocValuesRangeQuery -> collectPostingsCriteria(field, query.fallbackQuery, exactTerms, mtqPredicates)
            is MoreLikeThisQuery -> Unit
            is FloatVectorSimilarityQuery, is ByteVectorSimilarityQuery, is Float16VectorSimilarityQuery,
            is SeededKnnVectorQuery, is PatienceKnnVectorQuery,
            is SortedNumericDocValuesSetQuery, is SortedDocValuesSetQuery,
            is BinaryRangeFieldRangeQuery,
            is LatLonShapeDocValuesQuery,
            is XYShapeDocValuesQuery,
            is XYDocValuesPointInGeometryQuery,
            is MultiRangeQuery,
            is SortedNumericDocValuesMultiRangeQuery,
            is SortedSetDocValuesMultiRangeQuery -> Unit
            is DrillDownQuery -> query.baseQuery?.let { collectPostingsCriteria(field, it, exactTerms, mtqPredicates) }
            is DisjunctionMaxQuery -> query.disjuncts.forEach { collectPostingsCriteria(field, it, exactTerms, mtqPredicates) }
            is BooleanQuery -> query.clauses.forEach {
                if (it.occur != Occur.MustNot) collectPostingsCriteria(field, it.query, exactTerms, mtqPredicates)
            }
            is SpanQuery -> if (matchesField(query.field)) {
                collectSpanCriteria(query, exactTerms, mtqPredicates)
            }
            else -> Unit
        }
    }

    private fun collectSpanCriteria(
        query: SpanQuery,
        exactTerms: MutableSet<String>,
        mtqPredicates: MutableList<(String) -> Boolean>,
    ) {
        when (query) {
            is SpanTermQuery -> exactTerms.add(query.term)
            is SpanNearQuery -> query.clauses.forEach { collectSpanCriteria(it, exactTerms, mtqPredicates) }
            is SpanOrQuery -> query.clauses.forEach { collectSpanCriteria(it, exactTerms, mtqPredicates) }
            is SpanNotQuery -> {
                collectSpanCriteria(query.include, exactTerms, mtqPredicates)
                collectSpanCriteria(query.exclude, exactTerms, mtqPredicates)
            }
            is SpanFirstQuery -> collectSpanCriteria(query.match, exactTerms, mtqPredicates)
            is SpanPositionRangeQuery -> collectSpanCriteria(query.match, exactTerms, mtqPredicates)
            is SpanPositionCheckQuery -> collectSpanCriteria(query.match, exactTerms, mtqPredicates)
            is com.oddlyclever.kucene.SpanContainingQuery -> {
                collectSpanCriteria(query.big, exactTerms, mtqPredicates)
                collectSpanCriteria(query.little, exactTerms, mtqPredicates)
            }
            is com.oddlyclever.kucene.SpanWithinQuery -> {
                collectSpanCriteria(query.big, exactTerms, mtqPredicates)
                collectSpanCriteria(query.little, exactTerms, mtqPredicates)
            }
            is com.oddlyclever.kucene.FieldMaskingSpanQuery -> collectSpanCriteria(query.maskedQuery, exactTerms, mtqPredicates)
            is com.oddlyclever.kucene.PayloadScoreQuery -> collectSpanCriteria(query.wrappedQuery, exactTerms, mtqPredicates)
            is com.oddlyclever.kucene.SpanPayloadCheckQuery -> collectSpanCriteria(query.match, exactTerms, mtqPredicates)
            is SpanMultiTermQueryWrapper -> {
                when (val inner = query.query) {
                    is PrefixQuery -> mtqPredicates.add { it.startsWith(inner.prefix) }
                    is WildcardQuery -> mtqPredicates.add { com.oddlyclever.kucene.matchesWildcardPattern(it, inner.pattern) }
                    is TermRangeQuery -> mtqPredicates.add {
                        com.oddlyclever.kucene.matchesTermRange(
                            it,
                            inner.lowerTerm,
                            inner.upperTerm,
                            inner.includeLower,
                            inner.includeUpper,
                        )
                    }
                    is FuzzyQuery -> mtqPredicates.add { inner.matches(it) }
                    is RegexpQuery -> mtqPredicates.add { inner.matches(it) }
                    is AutomatonQuery -> mtqPredicates.add { inner.matches(it) }
                    else -> Unit
                }
            }
        }
    }

    private fun findFieldInfo(field: String): FieldInfo? {
        val leaves = searcher?.reader?.leaves() ?: return null
        for (ctx in leaves) {
            ctx.reader.fieldInfos.fieldInfo(field)?.let { return it }
        }
        return null
    }

    private fun locateLeaf(
        leaves: List<com.oddlyclever.kucene.store.index.LeafReaderContext>,
        globalDocId: Int,
    ): Pair<LeafReader, Int>? {
        for (i in leaves.indices.reversed()) {
            val ctx = leaves[i]
            if (globalDocId >= ctx.docBase) {
                return ctx.reader to (globalDocId - ctx.docBase)
            }
        }
        return null
    }

    public companion object {
        /** Default character limit per highlighted field value (`10_000`), matching Lucene. */
        public const val DEFAULT_MAX_LENGTH: Int = 10_000

        private const val MULTIVAL_SEP_CHAR: Char = '\u0000'
    }
}
