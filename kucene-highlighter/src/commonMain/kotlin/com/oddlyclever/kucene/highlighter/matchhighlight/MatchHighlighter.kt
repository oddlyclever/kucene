package com.oddlyclever.kucene.highlighter.matchhighlight

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.AutomatonQuery
import com.oddlyclever.kucene.BayesianScoreQuery
import com.oddlyclever.kucene.BinaryRangeFieldRangeQuery
import com.oddlyclever.kucene.BlendedTermQuery
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ByteVectorSimilarityQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.CoveringQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.DocAndScoreQuery
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.DrillDownQuery
import com.oddlyclever.kucene.FieldExistsQuery
import com.oddlyclever.kucene.Float16VectorSimilarityQuery
import com.oddlyclever.kucene.FloatVectorSimilarityQuery
import com.oddlyclever.kucene.FunctionScoreQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.HumanReadableQuery
import com.oddlyclever.kucene.IndexOrDocValuesQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.IndexSortSortedNumericDocValuesRangeQuery
import com.oddlyclever.kucene.IndriAndQuery
import com.oddlyclever.kucene.LatLonShapeDocValuesQuery
import com.oddlyclever.kucene.LogOddsFusionQuery
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchSpan
import com.oddlyclever.kucene.Matches
import com.oddlyclever.kucene.MultiRangeQuery
import com.oddlyclever.kucene.SortedNumericDocValuesMultiRangeQuery
import com.oddlyclever.kucene.SortedSetDocValuesMultiRangeQuery
import com.oddlyclever.kucene.MoreLikeThisQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.MultiTermScoringQuery
import com.oddlyclever.kucene.NGramPhraseQuery
import com.oddlyclever.kucene.NamedQuery
import com.oddlyclever.kucene.PatienceKnnVectorQuery
import com.oddlyclever.kucene.XYDocValuesPointInGeometryQuery
import com.oddlyclever.kucene.XYShapeDocValuesQuery
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PhraseWildcardQuery
import com.oddlyclever.kucene.SortedDocValuesSetQuery
import com.oddlyclever.kucene.SortedNumericDocValuesSetQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.RescoreTopNQuery
import com.oddlyclever.kucene.SeededKnnVectorQuery
import com.oddlyclever.kucene.SpanPositionCheckQuery
import com.oddlyclever.kucene.SpanMultiTermQueryWrapper
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanNotQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.TermAutomatonQuery
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.TopDocs
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.highlighter.collectQueryMatchedTokens
import com.oddlyclever.kucene.matches
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredValue
import kotlin.math.max
import kotlin.math.min

/**
 * Determines how match [OffsetRange] regions are computed for a field in a matched document,
 * mirroring Apache Lucene's `org.apache.lucene.search.matchhighlight.OffsetsRetrievalStrategy`.
 */
public fun interface OffsetsRetrievalStrategy {
    /** Computes character offset ranges for [matches] using preloaded stored fields in [doc]. */
    public fun get(
        matches: List<MatchSpan>,
        doc: MatchRegionRetriever.FieldValueProvider,
    ): List<OffsetRange>
}

/**
 * Per-field supplier of [OffsetsRetrievalStrategy], mirroring Apache Lucene's
 * `org.apache.lucene.search.matchhighlight.OffsetsRetrievalStrategySupplier`.
 */
public fun interface OffsetsRetrievalStrategySupplier {
    /** Returns the [OffsetsRetrievalStrategy] to apply for [field]. */
    public fun apply(field: String): OffsetsRetrievalStrategy
}

/**
 * Retrieves character offsets by re-analyzing field values when only token positions (without
 * stored character offsets) are available in [MatchSpan]s, mirroring Apache Lucene's
 * `OffsetsFromPositions`.
 */
public class OffsetsFromPositions(
    private val field: String,
    private val analyzer: Analyzer,
    private val positionIncrementGap: Int = 0,
    private val offsetGap: Int = 1,
) : OffsetsRetrievalStrategy {
    private class PositionSpan(from: Int, to: Int) : OffsetRange(from, to) {
        var leftOffset: Int = Int.MAX_VALUE
        var rightOffset: Int = Int.MIN_VALUE
    }

    override fun get(
        matches: List<MatchSpan>,
        doc: MatchRegionRetriever.FieldValueProvider,
    ): List<OffsetRange> {
        if (matches.isEmpty()) return emptyList()
        val positionRanges = ArrayList<OffsetRange>(matches.size)
        for (span in matches) {
            check(span.startPosition >= 0 && span.endPosition >= 0) {
                "Matches API returned negative positions for field: $field"
            }
            positionRanges.add(OffsetRange(span.startPosition, span.endPosition))
        }
        return convertPositionsToOffsets(positionRanges, doc.getValues(field))
    }

    /** Converts indexed position ranges [positionRanges] into character [OffsetRange]s over [values]. */
    public fun convertPositionsToOffsets(
        positionRanges: List<OffsetRange>,
        values: List<String>,
    ): List<OffsetRange> {
        if (positionRanges.isEmpty() || values.isEmpty()) return emptyList()

        val spans = ArrayList<PositionSpan>(positionRanges.size)
        var minPosition = Int.MAX_VALUE
        var maxPosition = Int.MIN_VALUE
        for (range in positionRanges) {
            spans.add(PositionSpan(range.from, range.to))
            minPosition = min(minPosition, range.from)
            maxPosition = max(maxPosition, range.to)
        }

        val activeSpans = ArrayList<PositionSpan>(spans)
        var basePos = 0
        var valueOffset = 0

        for ((valueIdx, value) in values.withIndex()) {
            val isLastValue = valueIdx == values.lastIndex
            val tokens = analyzer.tokenize(field, value)
            var lastTokenEnd = value.length
            var maxRelPos = -1

            for (token in tokens) {
                val position = basePos + token.position
                if (token.position > maxRelPos) maxRelPos = token.position
                if (token.endOffset > lastTokenEnd) lastTokenEnd = token.endOffset

                if (position >= minPosition && activeSpans.isNotEmpty()) {
                    val startOffset = valueOffset + token.startOffset
                    val endOffset = valueOffset + token.endOffset
                    var writeIdx = 0
                    for (i in activeSpans.indices) {
                        val span = activeSpans[i]
                        if (position >= span.from) {
                            if (position <= span.to) {
                                span.leftOffset = min(span.leftOffset, startOffset)
                                span.rightOffset = max(span.rightOffset, endOffset)
                                activeSpans[writeIdx++] = span
                            }
                        } else {
                            activeSpans[writeIdx++] = span
                        }
                    }
                    while (activeSpans.size > writeIdx) {
                        activeSpans.removeAt(activeSpans.lastIndex)
                    }
                    if (position > maxPosition && isLastValue) {
                        break
                    }
                }
            }

            if (tokens.isNotEmpty()) {
                basePos += maxRelPos + 1 + positionIncrementGap
            }
            valueOffset += lastTokenEnd + offsetGap
        }

        val converted = ArrayList<OffsetRange>(spans.size)
        for (span in spans) {
            check(span.leftOffset != Int.MAX_VALUE && span.rightOffset != Int.MIN_VALUE) {
                "One of the offsets missing for position range: [${span.from}-${span.to}]"
            }
            converted.add(OffsetRange(span.leftOffset, span.rightOffset))
        }
        return converted
    }
}

/**
 * Retrieves character offsets directly from [MatchSpan]s when present, falling back to
 * [OffsetsFromPositions] whenever any match lacks stored offsets, mirroring Apache Lucene's
 * `OffsetsFromMatchIterator`.
 */
public class OffsetsFromMatchIterator(
    private val field: String,
    private val noOffsetsFallback: OffsetsFromPositions,
) : OffsetsRetrievalStrategy {
    override fun get(
        matches: List<MatchSpan>,
        doc: MatchRegionRetriever.FieldValueProvider,
    ): List<OffsetRange> {
        if (matches.isEmpty()) return emptyList()
        val positionRanges = ArrayList<OffsetRange>(matches.size)
        var offsetRanges: ArrayList<OffsetRange>? = ArrayList(matches.size)

        for (span in matches) {
            check(span.startPosition >= 0 && span.endPosition >= 0) {
                "Matches API returned negative positions for field: $field"
            }
            positionRanges.add(OffsetRange(span.startPosition, span.endPosition))
            val currentOffsets = offsetRanges
            if (currentOffsets != null) {
                if (span.startOffset < 0 || span.endOffset < 0) {
                    offsetRanges = null
                } else {
                    currentOffsets.add(OffsetRange(span.startOffset, span.endOffset))
                }
            }
        }

        return offsetRanges ?: noOffsetsFallback.convertPositionsToOffsets(positionRanges, doc.getValues(field))
    }
}

/**
 * Re-analyzes stored field values to find offsets of tokens matching [query] clauses for [field],
 * mirroring Apache Lucene's `OffsetsFromTokens`. Used when fields are indexed without positions
 * or offsets (`DOCS` or `DOCS_AND_FREQS`).
 */
public class OffsetsFromTokens(
    private val field: String,
    private val analyzer: Analyzer,
    private val query: Query? = null,
    private val offsetGap: Int = 1,
) : OffsetsRetrievalStrategy {
    override fun get(
        matches: List<MatchSpan>,
        doc: MatchRegionRetriever.FieldValueProvider,
    ): List<OffsetRange> {
        val values = doc.getValues(field)
        if (values.isEmpty()) return emptyList()

        if (query == null) {
            val direct = matches.mapNotNull { span ->
                if (span.startOffset >= 0 && span.endOffset >= 0) OffsetRange(span.startOffset, span.endOffset) else null
            }
            if (direct.isNotEmpty()) return direct
            if (matches.any { it.startPosition >= 0 && it.endPosition >= 0 }) {
                return OffsetsFromPositions(field, analyzer, offsetGap = offsetGap).get(matches, doc)
            }
            return emptyList()
        }

        val ranges = ArrayList<OffsetRange>()
        var valueOffset = 0
        for (value in values) {
            val tokens = analyzer.tokenize(field, value)
            val matchedTokens = LinkedHashSet<Token>()
            collectQueryMatchedTokens(
                field = field,
                tokens = tokens,
                query = query,
                out = matchedTokens,
                highlightPhrasesStrictly = true,
                handleMultiTermQuery = true,
            )
            var valueEnd = value.length
            for (token in tokens) {
                if (token.endOffset > valueEnd) valueEnd = token.endOffset
                if (token in matchedTokens) {
                    ranges.add(OffsetRange(valueOffset + token.startOffset, valueOffset + token.endOffset))
                }
            }
            valueOffset += valueEnd + offsetGap
        }
        return ranges
    }
}

/**
 * Returns [OffsetRange] spans covering each stored value in [field] verbatim, mirroring Apache
 * Lucene's `OffsetsFromValues`.
 */
public class OffsetsFromValues(
    private val field: String,
    private val offsetGap: Int = 1,
) : OffsetsRetrievalStrategy {
    /** Convenience constructor accepting an unused [analyzer] to match Lucene's signature. */
    @Suppress("UNUSED_PARAMETER")
    public constructor(field: String, analyzer: Analyzer, offsetGap: Int = 1) : this(field, offsetGap)

    override fun get(
        matches: List<MatchSpan>,
        doc: MatchRegionRetriever.FieldValueProvider,
    ): List<OffsetRange> {
        val values = doc.getValues(field)
        if (values.isEmpty()) return emptyList()
        val ranges = ArrayList<OffsetRange>(values.size)
        var valueOffset = 0
        for (value in values) {
            val start = valueOffset
            val end = valueOffset + value.length
            ranges.add(OffsetRange(start, end))
            valueOffset = end + offsetGap
        }
        return ranges
    }
}

/**
 * Retrieves match [OffsetRange] regions for documents matching a [Query] via [IndexSearcher.matches],
 * mirroring Apache Lucene's `org.apache.lucene.search.matchhighlight.MatchRegionRetriever`.
 */
public class MatchRegionRetriever {
    private val searcher: IndexSearcher
    private val query: Query
    private val leaves: List<LeafReaderContext>
    private val offsetStrategies: Map<String, OffsetsRetrievalStrategy>
    private val queryAffectedHighlightedFields: Set<String>
    private val shouldLoadStoredField: (String) -> Boolean

    /** Callback receiving preloaded stored fields and per-field match [OffsetRange] lists for one doc. */
    public fun interface MatchOffsetsConsumer {
        /** Processes the highlights for document [docId] ([leafDocId] in [leafReader]). */
        public fun accept(
            docId: Int,
            leafReader: LeafReader,
            leafDocId: Int,
            fieldValueProvider: FieldValueProvider,
            hits: Map<String, List<OffsetRange>>,
        )
    }

    /** Preloaded stored values for a highlighted document. */
    public interface FieldValueProvider : Iterable<String> {
        /** Returns all stored string values for [field], or an empty list if absent/unloaded. */
        public fun getValues(field: String): List<String>
    }

    /**
     * Constructs a retriever using default per-field strategies inferred from [IndexReader.fieldInfos]
     * and [analyzer].
     */
    public constructor(
        searcher: IndexSearcher,
        query: Query,
        analyzer: Analyzer,
        fieldsToLoadUnconditionally: (String) -> Boolean = { true },
        fieldsToLoadIfWithHits: (String) -> Boolean = { true },
    ) : this(
        searcher = searcher,
        query = query,
        fieldOffsetStrategySupplier = computeOffsetRetrievalStrategies(searcher.reader, analyzer, query),
        fieldsToLoadUnconditionally = fieldsToLoadUnconditionally,
        fieldsToLoadIfWithHits = fieldsToLoadIfWithHits,
    )

    /** Constructs a retriever with a custom [fieldOffsetStrategySupplier]. */
    public constructor(
        searcher: IndexSearcher,
        query: Query,
        fieldOffsetStrategySupplier: OffsetsRetrievalStrategySupplier,
        fieldsToLoadUnconditionally: (String) -> Boolean = { true },
        fieldsToLoadIfWithHits: (String) -> Boolean = { true },
    ) {
        this.searcher = searcher
        this.query = query
        this.leaves = searcher.reader.leaves()

        val affected = LinkedHashSet<String>()
        collectQueryFields(query) { field ->
            if (fieldsToLoadIfWithHits(field)) {
                affected.add(field)
            }
        }
        val sortedAffected = affected.toList().sorted().toCollection(LinkedHashSet())
        this.queryAffectedHighlightedFields = sortedAffected

        val strategies = LinkedHashMap<String, OffsetsRetrievalStrategy>(sortedAffected.size)
        for (field in sortedAffected) {
            strategies[field] = fieldOffsetStrategySupplier.apply(field)
        }
        this.offsetStrategies = strategies
        this.shouldLoadStoredField = { field ->
            fieldsToLoadUnconditionally(field) || field in queryAffectedHighlightedFields
        }
    }

    /** Processes every document in [topDocs] sorted by document ID and streams hits to [consumer]. */
    public fun highlightDocuments(
        topDocs: TopDocs,
        consumer: MatchOffsetsConsumer,
    ) {
        val sortedIds = topDocs.scoreDocs.map { it.docId }.sorted()
        highlightDocuments(sortedIds.iterator(), consumer) { Int.MAX_VALUE }
    }

    /**
     * Streams match regions for sorted document IDs from [docIds] to [consumer], capping extracted
     * hits per field with [maxHitsPerField].
     */
    public fun highlightDocuments(
        docIds: Iterator<Int>,
        consumer: MatchOffsetsConsumer,
        maxHitsPerField: (String) -> Int = { Int.MAX_VALUE },
    ) {
        if (leaves.isEmpty() || !docIds.hasNext()) return
        val storedFields = searcher.reader.storedFields()

        var previousDocId = -1
        var leafIdx = 0

        while (docIds.hasNext()) {
            val docId = docIds.next()
            check(docId >= previousDocId) { "Input document IDs must be sorted (increasing)." }
            previousDocId = docId

            while (leafIdx < leaves.size - 1 && docId >= leaves[leafIdx].docBase + leaves[leafIdx].reader.maxDoc) {
                leafIdx++
            }
            val currentContext = leaves[leafIdx]
            val leafDocId = docId - currentContext.docBase
            val doc = StoredDocumentFieldValueProvider(storedFields.document(docId), shouldLoadStoredField)
            val highlights = LinkedHashMap<String, List<OffsetRange>>()
            highlightDocument(docId, doc, maxHitsPerField, highlights)
            consumer.accept(docId, currentContext.reader, leafDocId, doc, highlights)
        }
    }

    /**
     * Computes hit offset ranges for document [contextDocId] within [leafReaderContext] into
     * [outputHighlights], matching Apache Lucene's
     * `MatchRegionRetriever.highlightDocument(LeafReaderContext, int, FieldValueProvider, ToIntFunction, Map)`.
     */
    public fun highlightDocument(
        leafReaderContext: LeafReaderContext,
        contextDocId: Int,
        doc: FieldValueProvider,
        maxHitsPerField: (String) -> Int,
        outputHighlights: MutableMap<String, List<OffsetRange>>,
    ) {
        highlightDocument(leafReaderContext.docBase + contextDocId, doc, maxHitsPerField, outputHighlights)
    }

    /** Computes hit offset ranges for a single global [docId] into [outputHighlights]. */
    public fun highlightDocument(
        docId: Int,
        doc: FieldValueProvider,
        maxHitsPerField: (String) -> Int,
        outputHighlights: MutableMap<String, List<OffsetRange>>,
    ) {
        if (queryAffectedHighlightedFields.isEmpty()) return
        val matches: Matches = searcher.matches(query, docId) ?: return

        for (field in queryAffectedHighlightedFields) {
            val fieldMatches = matches.getMatches(field)
            if (fieldMatches.isNullOrEmpty()) {
                continue
            }
            val strategy = offsetStrategies[field]
                ?: throw IllegalStateException("Non-empty matches but no offset retrieval strategy for field: $field")
            val maxHits = maxHitsPerField(field)
            require(maxHits >= 0) { "maxHitsPerField must be non-negative (was $maxHits)" }
            val limitedMatches = if (maxHits == Int.MAX_VALUE || fieldMatches.size <= maxHits) {
                fieldMatches
            } else {
                fieldMatches.subList(0, maxHits)
            }
            val ranges = strategy.get(limitedMatches, doc)
            if (ranges.isNotEmpty()) {
                outputHighlights[field] = ranges
            }
        }
    }

    private class StoredDocumentFieldValueProvider(
        document: StoredDocument,
        shouldLoad: (String) -> Boolean,
    ) : FieldValueProvider {
        private val valuesByField = LinkedHashMap<String, MutableList<String>>()

        init {
            for (entry in document.fields) {
                if (!shouldLoad(entry.name)) continue
                val str = when (val v = entry.value) {
                    is StoredValue.Text -> v.value
                    is StoredValue.IntVal -> v.value.toString()
                    is StoredValue.LongVal -> v.value.toString()
                    is StoredValue.FloatVal -> v.value.toString()
                    is StoredValue.DoubleVal -> v.value.toString()
                    is StoredValue.Binary -> null
                } ?: continue
                valuesByField.getOrPut(entry.name) { ArrayList() }.add(str)
            }
        }

        override fun getValues(field: String): List<String> = valuesByField[field] ?: emptyList()

        override fun iterator(): Iterator<String> = valuesByField.keys.iterator()
    }

    public companion object {
        /**
         * Computes default per-field [OffsetsRetrievalStrategy] instances from merged [FieldInfo]
         * metadata and [analyzer].
         */
        public fun computeOffsetRetrievalStrategies(
            reader: IndexReader,
            analyzer: Analyzer,
            query: Query? = null,
        ): OffsetsRetrievalStrategySupplier {
            val merged = LinkedHashMap<String, IndexOptions>()
            for (leaf in reader.leaves()) {
                for (fi in leaf.reader.fieldInfos) {
                    val prev = merged[fi.name]
                    if (prev == null || fi.indexOptions.ordinal > prev.ordinal) {
                        merged[fi.name] = fi.indexOptions
                    }
                }
            }
            return OffsetsRetrievalStrategySupplier { field ->
                val options = merged[field]
                    ?: return@OffsetsRetrievalStrategySupplier OffsetsRetrievalStrategy { _, _ ->
                        throw IllegalStateException("FieldInfo is null for field: $field")
                    }
                when (options) {
                    IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS ->
                        OffsetsFromMatchIterator(field, OffsetsFromPositions(field, analyzer))
                    IndexOptions.DOCS_AND_FREQS_AND_POSITIONS ->
                        OffsetsFromPositions(field, analyzer)
                    IndexOptions.DOCS_AND_FREQS,
                    IndexOptions.DOCS ->
                        OffsetsFromTokens(field, analyzer, query)
                    IndexOptions.NONE ->
                        OffsetsRetrievalStrategy { _, _ ->
                            throw IllegalStateException("Field is indexed without positions and/or offsets: $field, $options")
                        }
                }
            }
        }
    }
}

/**
 * Factory helpers for standard [MatchHighlighter.FieldValueHighlighter] implementations,
 * mirroring Apache Lucene's `org.apache.lucene.search.matchhighlight.FieldValueHighlighters`.
 */
public object FieldValueHighlighters {
    /**
     * Default preconfigured [PassageSelector] using [PassageSelector.DEFAULT_SCORER] and
     * [BreakIteratorShrinkingAdjuster].
     */
    public fun defaultPassageSelector(): PassageSelector =
        PassageSelector(PassageSelector.DEFAULT_SCORER, BreakIteratorShrinkingAdjuster())

    /**
     * Displays up to [maxLeadingCharacters] of each field in [fields], regardless of whether the
     * field contained query matches.
     */
    public fun maxLeadingCharacters(
        maxLeadingCharacters: Int,
        ellipsis: String,
        fields: Set<String>,
    ): MatchHighlighter.FieldValueHighlighter {
        val passageSelector = defaultPassageSelector()
        val passageFormatter = PassageFormatter(ellipsis, "", "")
        return object : MatchHighlighter.FieldValueHighlighter {
            override fun isApplicable(field: String, hasMatches: Boolean): Boolean = field in fields

            override fun format(
                field: String,
                values: List<String>,
                contiguousValue: String,
                valueRanges: List<OffsetRange>,
                matchOffsets: List<MatchHighlighter.QueryOffsetRange>?,
            ): List<String> {
                val bestPassages = passageSelector.pickBest(
                    value = contiguousValue,
                    markers = emptyList(),
                    maxPassageWindow = maxLeadingCharacters,
                    maxPassages = 1,
                    permittedPassageRanges = valueRanges,
                )
                return passageFormatter.format(contiguousValue, bestPassages, valueRanges)
            }

            override fun alwaysFetchedFields(): Collection<String> = fields
        }
    }

    /**
     * Highlights fields matching [matchFields] when they contained query matches using the given
     * [passageFormatter].
     */
    public fun highlighted(
        maxPassageWindow: Int,
        maxPassages: Int,
        passageFormatter: PassageFormatter,
        matchFields: (String) -> Boolean,
    ): MatchHighlighter.FieldValueHighlighter {
        val passageSelector = defaultPassageSelector()
        return object : MatchHighlighter.FieldValueHighlighter {
            override fun isApplicable(field: String, hasMatches: Boolean): Boolean =
                matchFields(field) && hasMatches

            override fun format(
                field: String,
                values: List<String>,
                contiguousValue: String,
                valueRanges: List<OffsetRange>,
                matchOffsets: List<MatchHighlighter.QueryOffsetRange>?,
            ): List<String> {
                val markers = matchOffsets ?: emptyList()
                val bestPassages = passageSelector.pickBest(
                    value = contiguousValue,
                    markers = markers,
                    maxPassageWindow = maxPassageWindow,
                    maxPassages = maxPassages,
                    permittedPassageRanges = valueRanges,
                )
                return passageFormatter.format(contiguousValue, bestPassages, valueRanges)
            }
        }
    }

    /**
     * Convenience overload highlighting [fields] into up to [maxPassages] snippets within
     * [maxPassageWindow] width using [preTag], [postTag], and [ellipsis].
     */
    public fun highlighted(
        maxPassageWindow: Int,
        maxPassages: Int,
        fields: Set<String>,
        preTag: String = "<em>",
        postTag: String = "</em>",
        ellipsis: String = "...",
    ): MatchHighlighter.FieldValueHighlighter = highlighted(
        maxPassageWindow = maxPassageWindow,
        maxPassages = maxPassages,
        passageFormatter = PassageFormatter(ellipsis, preTag, postTag),
        matchFields = { it in fields },
    )

    /** Returns raw stored values verbatim (without markup or truncation) for [fields]. */
    public fun verbatimValue(fields: Set<String>): MatchHighlighter.FieldValueHighlighter =
        object : MatchHighlighter.FieldValueHighlighter {
            override fun isApplicable(field: String, hasMatches: Boolean): Boolean = field in fields

            override fun alwaysFetchedFields(): Collection<String> = fields

            override fun format(
                field: String,
                values: List<String>,
                contiguousValue: String,
                valueRanges: List<OffsetRange>,
                matchOffsets: List<MatchHighlighter.QueryOffsetRange>?,
            ): List<String> = values
        }

    /** Returns raw stored values verbatim for [field] and [moreFields], matching Lucene's signature. */
    public fun verbatimValue(
        field: String,
        vararg moreFields: String,
    ): MatchHighlighter.FieldValueHighlighter = verbatimValue(
        LinkedHashSet<String>(1 + moreFields.size).apply {
            add(field)
            addAll(moreFields)
        },
    )

    /**
     * Terminal highlighter that matches all remaining fields and returns `null` so no value is
     * emitted in [MatchHighlighter.DocHighlights.fields].
     */
    public fun skipRemaining(): MatchHighlighter.FieldValueHighlighter =
        object : MatchHighlighter.FieldValueHighlighter {
            override fun isApplicable(field: String, hasMatches: Boolean): Boolean = true

            override fun format(
                field: String,
                values: List<String>,
                contiguousValue: String,
                valueRanges: List<OffsetRange>,
                matchOffsets: List<MatchHighlighter.QueryOffsetRange>?,
            ): List<String>? = null
        }
}

/**
 * High-level match-based highlighter supporting multi-query highlighting and ordered
 * [FieldValueHighlighter] chains backed by [IndexSearcher.matches], mirroring Apache Lucene's
 * `org.apache.lucene.search.matchhighlight.MatchHighlighter`.
 */
public class MatchHighlighter(
    private val searcher: IndexSearcher,
    private val analyzer: Analyzer,
    private val offsetsRetrievalStrategies: OffsetsRetrievalStrategySupplier =
        MatchRegionRetriever.computeOffsetRetrievalStrategies(searcher.reader, analyzer),
) {
    private val fieldsAlwaysReturned = LinkedHashSet<String>()
    private val fieldHighlighters = ArrayList<FieldValueHighlighter>()

    /** Convenience constructor registering initial [fieldHighlighters]. */
    public constructor(
        searcher: IndexSearcher,
        analyzer: Analyzer,
        vararg fieldHighlighters: FieldValueHighlighter,
    ) : this(searcher, analyzer) {
        for (h in fieldHighlighters) {
            appendFieldHighlighter(h)
        }
    }

    /** Per-query highlight [OffsetRange] tagging hits with their originating [query]. */
    public class QueryOffsetRange(
        public val query: Query,
        from: Int,
        to: Int,
    ) : OffsetRange(from, to) {
        override fun slice(from: Int, to: Int): QueryOffsetRange {
            if (from == this.from && to == this.to) return this
            return QueryOffsetRange(query, from, to)
        }

        override fun equals(other: Any?): Boolean =
            this === other || (other is QueryOffsetRange && query == other.query && from == other.from && to == other.to)

        override fun hashCode(): Int = 31 * super.hashCode() + query.hashCode()
    }

    /** Formats matched or always-fetched field values into display strings. */
    public interface FieldValueHighlighter {
        /** Returns `true` if this highlighter applies to [field] given [hasMatches]. */
        public fun isApplicable(field: String, hasMatches: Boolean): Boolean

        /**
         * Formats [values] into display snippets given optional [matchOffsets], or returns `null` to
         * omit the field from the highlighted output.
         */
        public fun format(
            field: String,
            values: List<String>,
            contiguousValue: String,
            valueRanges: List<OffsetRange>,
            matchOffsets: List<QueryOffsetRange>?,
        ): List<String>?

        /** Returns field names always loaded from stored fields, regardless of query matches. */
        public fun alwaysFetchedFields(): Collection<String> = emptyList()

        /** Returns a combined highlighter delegating to `this` when applicable, else [other]. */
        public infix fun or(other: FieldValueHighlighter): FieldValueHighlighter {
            val first = this
            val second = other
            val fieldUnion = LinkedHashSet<String>().apply {
                addAll(first.alwaysFetchedFields())
                addAll(second.alwaysFetchedFields())
            }
            return object : FieldValueHighlighter {
                override fun isApplicable(field: String, hasMatches: Boolean): Boolean =
                    first.isApplicable(field, hasMatches) || second.isApplicable(field, hasMatches)

                override fun format(
                    field: String,
                    values: List<String>,
                    contiguousValue: String,
                    valueRanges: List<OffsetRange>,
                    matchOffsets: List<QueryOffsetRange>?,
                ): List<String>? {
                    val hasMatches = !matchOffsets.isNullOrEmpty()
                    val delegate = if (first.isApplicable(field, hasMatches)) first else second
                    return delegate.format(field, values, contiguousValue, valueRanges, matchOffsets)
                }

                override fun alwaysFetchedFields(): Collection<String> = fieldUnion
            }
        }
    }

    /** Highlight output for one matched document [docId]. */
    public data class DocHighlights(
        public val docId: Int,
        public val fields: MutableMap<String, List<String>> = LinkedHashMap(),
    )

    private class DocHit(
        val docId: Int,
        provider: MatchRegionRetriever.FieldValueProvider,
    ) {
        val fieldValues = LinkedHashMap<String, List<String>>()
        val matchRanges = LinkedHashMap<String, MutableList<QueryOffsetRange>>()

        init {
            for (fieldName in provider) {
                fieldValues[fieldName] = provider.getValues(fieldName)
            }
        }

        fun addMatches(query: Query, hits: Map<String, List<OffsetRange>>) {
            for ((field, offsets) in hits) {
                val target = matchRanges.getOrPut(field) { ArrayList() }
                for (o in offsets) {
                    target.add(QueryOffsetRange(query, o.from, o.to))
                }
            }
        }
    }

    /** Appends [highlighter] to the chain (first-matching wins) and returns `this`. */
    public fun appendFieldHighlighter(highlighter: FieldValueHighlighter): MatchHighlighter {
        fieldHighlighters.add(highlighter)
        fieldsAlwaysReturned.addAll(highlighter.alwaysFetchedFields())
        return this
    }

    /** Marks [fields] to always be loaded from stored fields for every returned document. */
    public fun alwaysFetchFields(vararg fields: String) {
        for (fld in fields) {
            fieldsAlwaysReturned.add(fld)
        }
    }

    /**
     * Highlights every hit document in [topDocs] (preserving [TopDocs.scoreDocs] ordering) against
     * [queries].
     */
    public fun highlight(topDocs: TopDocs, vararg queries: Query): List<DocHighlights> {
        require(queries.isNotEmpty()) { "At least one query must be supplied." }
        if (topDocs.scoreDocs.isEmpty()) return emptyList()

        val docHits = LinkedHashMap<Int, DocHit?>(topDocs.scoreDocs.size)
        for (scoreDoc in topDocs.scoreDocs) {
            docHits[scoreDoc.docId] = null
        }

        val fieldsToLoadUnconditionally: (String) -> Boolean = { it in fieldsAlwaysReturned }
        val fieldsToLoadIfWithHits: (String) -> Boolean = { fieldName ->
            fieldHighlighters.any { it.isApplicable(fieldName, true) || it.isApplicable(fieldName, false) }
        }

        for (q in queries) {
            val retriever = MatchRegionRetriever(
                searcher = searcher,
                query = q,
                fieldOffsetStrategySupplier = OffsetsRetrievalStrategySupplier { field ->
                    // Supply query-aware default strategy if using standard strategies.
                    val base = offsetsRetrievalStrategies.apply(field)
                    if (base is OffsetsFromTokens) {
                        OffsetsFromTokens(field, analyzer, q)
                    } else {
                        base
                    }
                },
                fieldsToLoadUnconditionally = fieldsToLoadUnconditionally,
                fieldsToLoadIfWithHits = fieldsToLoadIfWithHits,
            )

            retriever.highlightDocuments(topDocs) { docId, _, _, provider, hits ->
                var docHit = docHits[docId]
                if (docHit == null) {
                    docHit = DocHit(docId, provider)
                    docHits[docId] = docHit
                }
                docHit.addMatches(q, hits)
            }
        }

        val result = ArrayList<DocHighlights>(docHits.size)
        for (hit in docHits.values) {
            if (hit != null) {
                result.add(computeDocFieldValues(hit))
            }
        }
        return result
    }

    private fun computeDocFieldValues(docHit: DocHit): DocHighlights {
        val docHighlights = DocHighlights(docHit.docId)
        for ((field, values) in docHit.fieldValues) {
            val contiguousValue = contiguousFieldValue(values)
            val valueRanges = computeValueRanges(values)
            val offsets = docHit.matchRanges[field]
            val formattedValues = fieldValueHighlighter(field, offsets != null)
                .format(field, values, contiguousValue, valueRanges, offsets)
            if (formattedValues != null) {
                docHighlights.fields[field] = formattedValues
            }
        }
        return docHighlights
    }

    private fun fieldValueHighlighter(field: String, hasMatches: Boolean): FieldValueHighlighter {
        for (highlighter in fieldHighlighters) {
            if (highlighter.isApplicable(field, hasMatches)) {
                return highlighter
            }
        }
        throw IllegalStateException("No field highlighter could be matched to field: $field")
    }

    public companion object {
        /** Computes character [OffsetRange] spans for multi-valued [values] separated by [offsetGap]. */
        public fun computeValueRanges(values: List<String>, offsetGap: Int = 1): List<OffsetRange> {
            if (values.isEmpty()) return emptyList()
            val ranges = ArrayList<OffsetRange>(values.size)
            var offset = 0
            for (value in values) {
                val end = offset + value.length
                ranges.add(OffsetRange(offset, end))
                offset = end + offsetGap
            }
            return ranges
        }

        /** Joins multi-valued [values] into one contiguous string separated by [valueSeparator]. */
        public fun contiguousFieldValue(values: List<String>, valueSeparator: String = " "): String =
            if (values.size == 1) values[0] else values.joinToString(valueSeparator)
    }
}

private fun collectQueryFields(query: Query, onField: (String) -> Unit) {
    when (query) {
        is TermQuery -> onField(query.field)
        is TermInSetQuery -> onField(query.field)
        is FieldExistsQuery -> onField(query.field)
        is PhraseQuery -> onField(query.field)
        is MultiPhraseQuery -> onField(query.field)
        is PrefixQuery -> onField(query.field)
        is WildcardQuery -> onField(query.field)
        is TermRangeQuery -> onField(query.field)
        is FuzzyQuery -> onField(query.field)
        is RegexpQuery -> onField(query.field)
        is AutomatonQuery -> onField(query.field)
        is LongRangeQuery -> onField(query.field)
        is DoubleRangeQuery -> onField(query.field)
        is PhraseWildcardQuery -> onField(query.field)
        is TermAutomatonQuery -> onField(query.field)
        is SpanTermQuery -> onField(query.field)
        is SpanMultiTermQueryWrapper -> collectQueryFields(query.query, onField)
        is SpanNearQuery -> for (c in query.clauses) collectQueryFields(c, onField)
        is SpanOrQuery -> for (c in query.clauses) collectQueryFields(c, onField)
        is SpanNotQuery -> {
            collectQueryFields(query.include, onField)
            collectQueryFields(query.exclude, onField)
        }
        is SpanPositionCheckQuery -> collectQueryFields(query.match, onField)
        is BooleanQuery -> for (c in query.clauses) collectQueryFields(c.query, onField)
        is DisjunctionMaxQuery -> for (d in query.disjuncts) collectQueryFields(d, onField)
        is BoostQuery -> collectQueryFields(query.query, onField)
        is ConstantScoreQuery -> collectQueryFields(query.query, onField)
        is FunctionScoreQuery -> collectQueryFields(query.query, onField)
        is NamedQuery -> collectQueryFields(query.query, onField)
        is HumanReadableQuery -> collectQueryFields(query.wrappedQuery, onField)
        is NGramPhraseQuery -> collectQueryFields(query.rewrite(), onField)
        is RescoreTopNQuery -> collectQueryFields(query.query, onField)
        is BayesianScoreQuery -> collectQueryFields(query.query, onField)
        is LogOddsFusionQuery -> for (c in query.clauses) collectQueryFields(c, onField)
        is IndriAndQuery -> for (c in query.clauses) collectQueryFields(c.query, onField)
        is DocAndScoreQuery -> Unit
        is IndexSortSortedNumericDocValuesRangeQuery -> collectQueryFields(query.fallbackQuery, onField)
        is MoreLikeThisQuery -> for (f in query.moreLikeFields) onField(f)
        is SortedNumericDocValuesSetQuery -> onField(query.field)
        is SortedDocValuesSetQuery -> onField(query.field)
        is BinaryRangeFieldRangeQuery -> onField(query.field)
        is LatLonShapeDocValuesQuery -> onField(query.field)
        is XYShapeDocValuesQuery -> onField(query.field)
        is XYDocValuesPointInGeometryQuery -> onField(query.field)
        is MultiRangeQuery -> onField(query.field)
        is SortedNumericDocValuesMultiRangeQuery -> onField(query.fieldName)
        is SortedSetDocValuesMultiRangeQuery -> onField(query.fieldName)
        is FloatVectorSimilarityQuery, is ByteVectorSimilarityQuery, is Float16VectorSimilarityQuery,
        is SeededKnnVectorQuery, is PatienceKnnVectorQuery -> Unit
        is MultiTermScoringQuery -> collectQueryFields(query.query, onField)
        is IndexOrDocValuesQuery -> {
            collectQueryFields(query.indexQuery, onField)
            collectQueryFields(query.dvQuery, onField)
        }
        is BlendedTermQuery -> for ((q, _) in query.terms) collectQueryFields(q, onField)
        is CoveringQuery -> for (q in query.queries) collectQueryFields(q, onField)
        is DrillDownQuery -> query.baseQuery?.let { collectQueryFields(it, onField) }
        else -> Unit
    }
}
