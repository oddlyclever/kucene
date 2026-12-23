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
import com.oddlyclever.kucene.QueryTerm
import com.oddlyclever.kucene.QueryVisitor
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
import com.oddlyclever.kucene.store.index.StoredFieldVisitor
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
public open class UnifiedHighlighter private constructor(
    private val searcher: IndexSearcher?,
    private val analyzer: Analyzer,
    private var breakIteratorFactory: () -> BreakIterator,
    private var scorer: PassageScorer,
    private var formatter: PassageFormatter,
    private var maxLength: Int,
    private var maxNoHighlightPassages: Int,
    private var passageSortComparator: Comparator<Passage>,
    private var fieldMatcher: ((String) -> Boolean)?,
    private val maskedFieldsFunc: ((String) -> Set<String>)?,
    private var cacheFieldValCharsThreshold: Int,
    private var highlightPhrasesStrictly: Boolean,
    private var handleMultiTermQuery: Boolean,
    private var passageRelevancyOverSpeed: Boolean,
    private var weightMatches: Boolean,
    private var flags: Set<HighlightFlag>,
) {
    /**
     * Constructs a [UnifiedHighlighter] from a configured [Builder], matching Lucene's
     * `UnifiedHighlighter(Builder)`.
     */
    public constructor(builder: Builder) : this(
        searcher = builder.getIndexSearcher(),
        analyzer = builder.getIndexAnalyzer(),
        breakIteratorFactory = builder.breakIteratorFactoryState,
        scorer = builder.scorerState,
        formatter = builder.formatterState,
        maxLength = builder.maxLengthState,
        maxNoHighlightPassages = builder.maxNoHighlightPassagesState,
        passageSortComparator = builder.passageSortComparatorState,
        fieldMatcher = builder.fieldMatcherState,
        maskedFieldsFunc = builder.maskedFieldsFuncState,
        cacheFieldValCharsThreshold = builder.cacheFieldValCharsThresholdState,
        highlightPhrasesStrictly = HighlightFlag.PHRASES in builder.resolvedFlags(),
        handleMultiTermQuery = HighlightFlag.MULTI_TERM_QUERY in builder.resolvedFlags(),
        passageRelevancyOverSpeed = HighlightFlag.PASSAGE_RELEVANCY_OVER_SPEED in builder.resolvedFlags(),
        weightMatches = if (builder.getFlags() != null) HighlightFlag.WEIGHT_MATCHES in builder.resolvedFlags() else builder.weightMatchesState,
        flags = builder.resolvedFlags(),
    )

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
        maskedFieldsFunc = null,
        cacheFieldValCharsThreshold = DEFAULT_CACHE_CHARS_THRESHOLD,
        highlightPhrasesStrictly = true,
        handleMultiTermQuery = true,
        passageRelevancyOverSpeed = true,
        weightMatches = true,
        flags = evaluateFlags(
            shouldHandleMultiTermQuery = true,
            shouldHighlightPhrasesStrictly = true,
            shouldPassageRelevancyOverSpeed = true,
            shouldEnableWeightMatches = true,
        ),
    )

    /** Fluent builder for customizing [UnifiedHighlighter], matching Lucene's `UnifiedHighlighter.Builder`. */
    public class Builder(
        private val searcher: IndexSearcher?,
        private val analyzer: Analyzer = StandardAnalyzer,
    ) {
        internal var breakIteratorFactoryState: () -> BreakIterator = { SentenceBreakIterator() }
        internal var scorerState: PassageScorer = PassageScorer()
        internal var formatterState: PassageFormatter = DefaultPassageFormatter()
        internal var maxLengthState: Int = DEFAULT_MAX_LENGTH
        internal var maxNoHighlightPassagesState: Int = -1
        internal var passageSortComparatorState: Comparator<Passage> = compareBy { it.startOffset }
        internal var fieldMatcherState: ((String) -> Boolean)? = null
        internal var maskedFieldsFuncState: ((String) -> Set<String>)? = null
        internal var cacheFieldValCharsThresholdState: Int = DEFAULT_CACHE_CHARS_THRESHOLD
        private var highlightPhrasesStrictly: Boolean = true
        private var handleMultiTermQuery: Boolean = true
        private var passageRelevancyOverSpeed: Boolean = true
        internal var weightMatchesState: Boolean = true
        private var flags: Set<HighlightFlag>? = null

        /** Returns the [IndexSearcher] passed to this builder, or `null` if constructed without one. */
        public fun getIndexSearcher(): IndexSearcher? = searcher

        /** Returns the [Analyzer] passed to this builder. */
        public fun getIndexAnalyzer(): Analyzer = analyzer

        /** Returns the explicit [HighlightFlag] set configured via [withFlags], or `null` if unset. */
        public fun getFlags(): Set<HighlightFlag>? = flags?.toSet()

        /** Sets the [BreakIterator] supplier invoked per field highlight pass. */
        public fun withBreakIterator(factory: () -> BreakIterator): Builder = apply {
            breakIteratorFactoryState = factory
        }

        /** Sets the [PassageScorer] used to rank candidate passages. */
        public fun withScorer(value: PassageScorer): Builder = apply {
            scorerState = value
        }

        /** Sets the [PassageFormatter] used to render top passages to a snippet string. */
        public fun withFormatter(value: PassageFormatter): Builder = apply {
            formatterState = value
        }

        /** Sets the maximum number of characters analyzed/highlighted per field value. */
        public fun withMaxLength(value: Int): Builder = apply {
            require(value in 0 until Int.MAX_VALUE) { "maxLength must be >= 0 and < Int.MAX_VALUE" }
            maxLengthState = value
        }

        /**
         * Sets the maximum number of summary passages returned when a document has zero matches
         * (`-1` defaults to `maxPassages`; `0` returns `null` when no highlights exist).
         */
        public fun withMaxNoHighlightPassages(value: Int): Builder = apply {
            maxNoHighlightPassagesState = value
        }

        /** Sets the comparator ordering the top selected [Passage]s prior to formatting. */
        public fun withPassageSortComparator(value: Comparator<Passage>): Builder = apply {
            passageSortComparatorState = value
        }

        /** Sets a predicate matching query field names eligible to highlight target fields. */
        public fun withFieldMatcher(predicate: (String) -> Boolean): Builder = apply {
            fieldMatcherState = predicate
        }

        /**
         * Configures a function returning masked field names whose query matches combine into the
         * target field's highlights.
         */
        public fun withMaskedFieldsFunc(maskedFieldsFunc: (String) -> Set<String>): Builder = apply {
            maskedFieldsFuncState = maskedFieldsFunc
        }

        /** Controls whether phrases and spans enforce exact relative positions when highlighting. */
        public fun withHighlightPhrasesStrictly(value: Boolean): Builder = apply {
            highlightPhrasesStrictly = value
        }

        /** Controls whether multi-term queries are expanded against field terms when highlighting. */
        public fun withHandleMultiTermQuery(value: Boolean): Builder = apply {
            handleMultiTermQuery = value
        }

        /** Controls whether passage relevancy scoring takes precedence over fast-path heuristics. */
        public fun withPassageRelevancyOverSpeed(value: Boolean): Builder = apply {
            passageRelevancyOverSpeed = value
        }

        /** Controls whether multi-term phrase/span matches are emitted as combined match spans. */
        public fun withWeightMatches(value: Boolean): Builder = apply {
            weightMatchesState = value
        }

        /** Sets the stored-field value prefetch batch character threshold. */
        public fun withCacheFieldValCharsThreshold(value: Int): Builder = apply {
            cacheFieldValCharsThresholdState = value
        }

        /** Adds explicit [HighlightFlag]s, overriding the boolean flag setters once built. */
        public fun withFlags(values: Set<HighlightFlag>): Builder = apply {
            flags = LinkedHashSet(values)
        }

        internal fun resolvedFlags(): Set<HighlightFlag> {
            val builderFlags = flags
            return if (builderFlags != null) {
                evaluateFlags(
                    shouldHandleMultiTermQuery = HighlightFlag.MULTI_TERM_QUERY in builderFlags,
                    shouldHighlightPhrasesStrictly = HighlightFlag.PHRASES in builderFlags,
                    shouldPassageRelevancyOverSpeed = HighlightFlag.PASSAGE_RELEVANCY_OVER_SPEED in builderFlags,
                    shouldEnableWeightMatches = HighlightFlag.WEIGHT_MATCHES in builderFlags,
                )
            } else {
                evaluateFlags(
                    shouldHandleMultiTermQuery = handleMultiTermQuery,
                    shouldHighlightPhrasesStrictly = highlightPhrasesStrictly,
                    shouldPassageRelevancyOverSpeed = passageRelevancyOverSpeed,
                    shouldEnableWeightMatches = weightMatchesState,
                )
            }
        }

        /** Builds the configured [UnifiedHighlighter]. */
        public fun build(): UnifiedHighlighter = UnifiedHighlighter(this)
    }

    /** Returns the configured [IndexSearcher], or `null` if constructed without one. */
    public fun getIndexSearcher(): IndexSearcher? = searcher

    /** Returns the configured [Analyzer]. */
    public fun getIndexAnalyzer(): Analyzer = analyzer

    /** Returns the configured [maxLength] truncation limit. */
    public fun getMaxLength(): Int = maxLength

    /** Returns the stored-field value prefetch character threshold. */
    public fun getCacheFieldValCharsThreshold(): Int = cacheFieldValCharsThreshold

    /** Updates the [BreakIterator] supplier invoked per field highlight pass. */
    public fun setBreakIterator(value: () -> BreakIterator) {
        breakIteratorFactory = value
    }

    /** Updates the stored-field value prefetch character threshold. */
    public fun setCacheFieldValCharsThreshold(value: Int) {
        cacheFieldValCharsThreshold = value
    }

    /** Updates [HighlightFlag.PASSAGE_RELEVANCY_OVER_SPEED] and re-evaluates [getFlags]. */
    public fun setPassageRelevancyOverSpeed(value: Boolean) {
        passageRelevancyOverSpeed = value
        refreshFlags()
    }

    /** Updates [HighlightFlag.MULTI_TERM_QUERY] and re-evaluates [getFlags]. */
    public fun setHandleMultiTermQuery(value: Boolean) {
        handleMultiTermQuery = value
        refreshFlags()
    }

    /** Updates [HighlightFlag.PHRASES] and re-evaluates [getFlags]. */
    public fun setHighlightPhrasesStrictly(value: Boolean) {
        highlightPhrasesStrictly = value
        refreshFlags()
    }

    /** Updates [HighlightFlag.WEIGHT_MATCHES] and re-evaluates [getFlags]. */
    public fun setWeightMatches(value: Boolean) {
        weightMatches = value
        refreshFlags()
    }

    /** Updates the maximum field character length to highlight. */
    public fun setMaxLength(value: Int) {
        require(value in 0 until Int.MAX_VALUE) { "maxLength must be >= 0 and < Int.MAX_VALUE" }
        maxLength = value
    }

    /** Updates the [PassageScorer]. */
    public fun setScorer(value: PassageScorer) {
        scorer = value
    }

    /** Updates the [PassageFormatter]. */
    public fun setFormatter(value: PassageFormatter) {
        formatter = value
    }

    /** Updates the summary passage limit when no highlights match. */
    public fun setMaxNoHighlightPassages(value: Int) {
        maxNoHighlightPassages = value
    }

    /** Updates the field matcher predicate. */
    public fun setFieldMatcher(predicate: ((String) -> Boolean)?) {
        fieldMatcher = predicate
    }

    /** Updates the passage sort comparator. */
    public fun setPassageSortComparator(value: Comparator<Passage>) {
        passageSortComparator = value
    }

    private fun refreshFlags() {
        flags = evaluateFlags(
            shouldHandleMultiTermQuery = handleMultiTermQuery,
            shouldHighlightPhrasesStrictly = highlightPhrasesStrictly,
            shouldPassageRelevancyOverSpeed = passageRelevancyOverSpeed,
            shouldEnableWeightMatches = weightMatches,
        )
    }

    /** Evaluates the active [HighlightFlag] set according to Lucene's flag dependency rules. */
    protected open fun evaluateFlags(
        shouldHandleMultiTermQuery: Boolean,
        shouldHighlightPhrasesStrictly: Boolean,
        shouldPassageRelevancyOverSpeed: Boolean,
        shouldEnableWeightMatches: Boolean,
    ): Set<HighlightFlag> =
        UnifiedHighlighter.evaluateFlags(
            shouldHandleMultiTermQuery = shouldHandleMultiTermQuery,
            shouldHighlightPhrasesStrictly = shouldHighlightPhrasesStrictly,
            shouldPassageRelevancyOverSpeed = shouldPassageRelevancyOverSpeed,
            shouldEnableWeightMatches = shouldEnableWeightMatches,
        )

    /** Returns the [HighlightFlag] set active on this highlighter. */
    public fun getFlags(): Set<HighlightFlag> = flags.toSet()

    /** Returns any masked field names mapped for [field], or `null` if none are configured. */
    protected open fun getMaskedFields(field: String): Set<String>? = maskedFieldsFunc?.invoke(field)

    /** Returns the effective field predicate combining [fieldMatcher] and [getMaskedFields]. */
    protected open fun getFieldMatcher(field: String): (String) -> Boolean {
        val base: (String) -> Boolean = fieldMatcher ?: { qf -> qf == field }
        val masked = getMaskedFields(field)
        return if (masked.isNullOrEmpty()) {
            base
        } else {
            { qf -> base(qf) || qf in masked }
        }
    }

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
    ): Map<String, List<String?>> = highlightFields(
        fields = fields,
        query = query,
        docIds = IntArray(topDocs.scoreDocs.size) { topDocs.scoreDocs[it].docId },
        maxPassages = maxPassages,
    )

    /**
     * Highlights multiple [fields] across explicit [docIds] for [query], matching Apache Lucene's
     * `UnifiedHighlighter.highlightFields(String[], Query, int[], int[])`.
     */
    public fun highlightFields(
        fields: List<String>,
        query: Query,
        docIds: IntArray,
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
            result[field] = MutableList(docIds.size) { null }
        }

        val storedFieldsReader = activeSearcher.reader.storedFields()
        val fieldSources = fields.associateWith { getOffsetSource(it) }

        for ((docIdx, docId) in docIds.withIndex()) {
            val storedDoc = storedFieldsReader.document(docId)
            val leafEntry = locateLeaf(leaves, docId)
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
        val candidateFields = buildList {
            add(field)
            getMaskedFields(field)?.forEach { mf -> if (mf != field && mf !in this) add(mf) }
        }
        val effectiveMatcher = getFieldMatcher(field)
        val exactTerms = LinkedHashSet<String>()
        val mtqPredicates = ArrayList<(String) -> Boolean>()
        collectPostingsCriteria(field, query, exactTerms, mtqPredicates, effectiveMatcher)

        if (exactTerms.isEmpty() && mtqPredicates.isEmpty()) {
            return emptyList()
        }

        val tokens = ArrayList<Token>()
        val docTermFreqs = HashMap<String, Int>()
        for (candidateField in candidateFields) {
            val terms = leaf.terms(candidateField) ?: continue
            val te = terms.iterator()

            if (mtqPredicates.isNotEmpty()) {
                while (true) {
                    val term = te.next() ?: break
                    if (term in exactTerms || mtqPredicates.any { it(term) }) {
                        readPostingTokens(candidateField, term, te.postings(PostingsEnum.OFFSETS), localDoc, contentLength, tokens, docTermFreqs)
                    }
                }
            } else {
                for (term in exactTerms) {
                    if (te.seekExact(term)) {
                        readPostingTokens(candidateField, term, te.postings(PostingsEnum.OFFSETS), localDoc, contentLength, tokens, docTermFreqs)
                    }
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
        val activeWeightMatches = HighlightFlag.WEIGHT_MATCHES in flags
        val spanCallback: ((WeightedMatchSpan) -> Unit)? = if (activeWeightMatches) {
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
            fieldMatcher = getFieldMatcher(field),
            onWeightedSpan = spanCallback,
        )
        for (t in tokenMatches) {
            val freqInDoc = if (activeWeightMatches) 1 else (docTermFreqs[t.term] ?: 1)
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
        matchesField: (String) -> Boolean = getFieldMatcher(field),
    ) {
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
            is BoostQuery -> collectPostingsCriteria(field, query.query, exactTerms, mtqPredicates, matchesField)
            is ConstantScoreQuery -> collectPostingsCriteria(field, query.query, exactTerms, mtqPredicates, matchesField)
            is FunctionScoreQuery -> collectPostingsCriteria(field, query.query, exactTerms, mtqPredicates, matchesField)
            is HumanReadableQuery -> collectPostingsCriteria(field, query.wrappedQuery, exactTerms, mtqPredicates, matchesField)
            is NGramPhraseQuery -> collectPostingsCriteria(field, query.rewrite(), exactTerms, mtqPredicates, matchesField)
            is RescoreTopNQuery -> collectPostingsCriteria(field, query.query, exactTerms, mtqPredicates, matchesField)
            is BayesianScoreQuery -> collectPostingsCriteria(field, query.query, exactTerms, mtqPredicates, matchesField)
            is LogOddsFusionQuery -> query.clauses.forEach { collectPostingsCriteria(field, it, exactTerms, mtqPredicates, matchesField) }
            is IndriAndQuery -> query.clauses.forEach { collectPostingsCriteria(field, it.query, exactTerms, mtqPredicates, matchesField) }
            is DocAndScoreQuery -> Unit
            is IndexSortSortedNumericDocValuesRangeQuery -> collectPostingsCriteria(field, query.fallbackQuery, exactTerms, mtqPredicates, matchesField)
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
            is DrillDownQuery -> query.baseQuery?.let { collectPostingsCriteria(field, it, exactTerms, mtqPredicates, matchesField) }
            is DisjunctionMaxQuery -> query.disjuncts.forEach { collectPostingsCriteria(field, it, exactTerms, mtqPredicates, matchesField) }
            is BooleanQuery -> query.clauses.forEach {
                if (it.occur != Occur.MustNot) collectPostingsCriteria(field, it.query, exactTerms, mtqPredicates, matchesField)
            }
            is SpanQuery -> if (matchesField(query.field)) {
                collectSpanCriteria(query, exactTerms, mtqPredicates)
            }
            else -> query.visit(
                object : QueryVisitor() {
                    override fun acceptField(field: String): Boolean = matchesField(field)

                    override fun consumeTerms(query: Query, vararg terms: QueryTerm) {
                        for (t in terms) {
                            if (matchesField(t.field)) exactTerms.add(t.text)
                        }
                    }

                    override fun consumeTermsMatching(
                        query: Query,
                        field: String,
                        matcher: (String) -> Boolean,
                    ) {
                        if (handleMultiTermQuery && matchesField(field)) {
                            mtqPredicates.add(matcher)
                        }
                    }
                },
            )
        }
    }

    private fun collectSpanCriteria(
        query: SpanQuery,
        exactTerms: MutableSet<String>,
        mtqPredicates: MutableList<(String) -> Boolean>,
    ) {
        when (query) {
            is com.oddlyclever.kucene.SpanGapQuery -> Unit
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

    /**
     * Fetches stored string fields up to [maxLength] characters per field and joins multi-valued
     * entries using [valueSeparator], matching Lucene's `UnifiedHighlighter.LimitedStoredFieldVisitor`.
     *
     * Note: [fields] must be sorted lexicographically for [needsField] binary lookup.
     */
    public open class LimitedStoredFieldVisitor(
        /** Lexicographically sorted field names to load. */
        protected val fields: Array<String>,
        /** Separator inserted between multiple values of the same field. */
        protected val valueSeparator: Char,
        /** Maximum total character count retained per field value. */
        protected val maxLength: Int,
    ) : StoredFieldVisitor() {
        /** Accumulated field values indexed cleanly by [fields] order. */
        protected var values: Array<CharSequence?> = arrayOfNulls(fields.size)

        /** Index into [fields] resolved by the most recent [needsField] call. */
        protected var currentField: Int = -1

        /** Resets the accumulator buffers for reuse on the next document. */
        public open fun init() {
            values = arrayOfNulls(fields.size)
            currentField = -1
        }

        override fun stringField(fieldInfo: FieldInfo, value: String) {
            check(currentField >= 0) { "stringField called without matching needsField" }
            val curValue = values[currentField]
            if (curValue == null) {
                values[currentField] = value.substring(0, min(maxLength, value.length))
                return
            }
            val lengthBudget = maxLength - curValue.length
            if (lengthBudget <= 0) {
                return
            }
            val curValueBuilder = if (curValue is StringBuilder) {
                curValue
            } else {
                StringBuilder(curValue.length + min(lengthBudget, value.length + 256)).apply {
                    append(curValue)
                }
            }
            curValueBuilder.append(valueSeparator)
            curValueBuilder.append(value, 0, min(lengthBudget - 1, value.length))
            values[currentField] = curValueBuilder
        }

        override fun needsField(fieldInfo: FieldInfo): Status {
            currentField = fields.asList().binarySearch(fieldInfo.name)
            if (currentField < 0) {
                return Status.NO
            }
            val curVal = values[currentField]
            if (curVal != null && curVal.length >= maxLength) {
                return if (fields.size == 1) Status.STOP else Status.NO
            }
            return Status.YES
        }

        /** Returns the collected field values parallel to [fields]. */
        public open fun getValuesByField(): Array<CharSequence?> = values
    }

    public companion object {
        /** Default character limit per highlighted field value (`10_000`), matching Lucene. */
        public const val DEFAULT_MAX_LENGTH: Int = 10_000

        /** Default character threshold for batching stored field pre-fetches (`524_288`), matching Lucene. */
        public const val DEFAULT_CACHE_CHARS_THRESHOLD: Int = 524_288

        private const val MULTIVAL_SEP_CHAR: Char = '\u0000'

        /** Returns a fluent [Builder] backed by [searcher] and [indexAnalyzer]. */
        public fun builder(
            searcher: IndexSearcher,
            indexAnalyzer: Analyzer = StandardAnalyzer,
        ): Builder = Builder(searcher, indexAnalyzer)

        /** Returns a fluent [Builder] for highlighting without an [IndexSearcher]. */
        public fun builderWithoutSearcher(
            indexAnalyzer: Analyzer = StandardAnalyzer,
        ): Builder = Builder(null, indexAnalyzer)

        internal fun evaluateFlags(
            shouldHandleMultiTermQuery: Boolean,
            shouldHighlightPhrasesStrictly: Boolean,
            shouldPassageRelevancyOverSpeed: Boolean,
            shouldEnableWeightMatches: Boolean,
        ): Set<HighlightFlag> {
            val highlightFlags = LinkedHashSet<HighlightFlag>()
            if (shouldHandleMultiTermQuery) highlightFlags.add(HighlightFlag.MULTI_TERM_QUERY)
            if (shouldHighlightPhrasesStrictly) highlightFlags.add(HighlightFlag.PHRASES)
            if (shouldPassageRelevancyOverSpeed) highlightFlags.add(HighlightFlag.PASSAGE_RELEVANCY_OVER_SPEED)
            if (HighlightFlag.MULTI_TERM_QUERY in highlightFlags &&
                HighlightFlag.PHRASES in highlightFlags &&
                HighlightFlag.PASSAGE_RELEVANCY_OVER_SPEED in highlightFlags &&
                shouldEnableWeightMatches
            ) {
                highlightFlags.add(HighlightFlag.WEIGHT_MATCHES)
            }
            return highlightFlags
        }
    }
}
