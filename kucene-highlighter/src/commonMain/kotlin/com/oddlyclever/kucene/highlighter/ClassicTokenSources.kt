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
import com.oddlyclever.kucene.FieldMaskingSpanQuery
import com.oddlyclever.kucene.PayloadScoreQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.SpanContainingQuery
import com.oddlyclever.kucene.SpanFirstQuery
import com.oddlyclever.kucene.SpanMultiTermQueryWrapper
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanNotQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanPayloadCheckQuery
import com.oddlyclever.kucene.SpanPositionCheckQuery
import com.oddlyclever.kucene.SpanPositionRangeQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.SpanWithinQuery
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.Terms
import kotlin.math.ln

/**
 * Un-inverts a single document's term vector [Terms] back into an ordered token stream with
 * positions, offsets, and optional payloads, matching Apache Lucene's
 * `org.apache.lucene.search.highlight.TokenStreamFromTermVector`.
 *
 * Initialization is deferred lazily until the first call to [tokens] or [incrementToken], and
 * [reset] rewinds the cursor to the beginning without re-reading [termVectorTerms].
 */
public class TokenStreamFromTermVector(
    /** Source term vectors dictionary for one document and field. */
    public val termVectorTerms: Terms,
    maxStartOffset: Int = -1,
) {
    private val effectiveMaxStartOffset: Int =
        if (maxStartOffset < 0) Int.MAX_VALUE else maxStartOffset

    private class Entry(
        val token: Token,
        val positionIncrement: Int,
        val payload: ByteArray?,
    )

    private var initialized: Boolean = false
    private var entries: List<Entry> = emptyList()
    private var cursor: Int = -1

    init {
        require(termVectorTerms.hasPositions() || termVectorTerms.hasOffsets()) {
            "The term vector needs positions and/or offsets."
        }
    }

    /** Returns the un-inverted [Token] list in position and offset order. */
    public fun tokens(): List<Token> {
        ensureInitialized()
        return entries.map { it.token }
    }

    /** Rewinds iteration back before the first token. */
    public fun reset() {
        cursor = -1
    }

    /** Advances to the next un-inverted token, returning `false` when exhausted. */
    public fun incrementToken(): Boolean {
        ensureInitialized()
        if (cursor + 1 >= entries.size) {
            return false
        }
        cursor++
        return true
    }

    /** Returns the current [Token] after [incrementToken] returned `true`, or `null`. */
    public fun currentToken(): Token? = entries.getOrNull(cursor)?.token

    /** Returns the position increment of the current token, or `0` if not positioned. */
    public fun currentPositionIncrement(): Int = entries.getOrNull(cursor)?.positionIncrement ?: 0

    /** Returns the payload attached to the current token, if any. */
    public fun currentPayload(): ByteArray? = entries.getOrNull(cursor)?.payload?.copyOf()

    private fun ensureInitialized() {
        if (initialized) return
        val hasPos = termVectorTerms.hasPositions()
        val hasOffsets = termVectorTerms.hasOffsets()
        val hasPayloads = termVectorTerms.hasPayloads()

        var flags = PostingsEnum.POSITIONS
        if (hasOffsets) flags = flags or PostingsEnum.OFFSETS
        if (hasPayloads) flags = flags or PostingsEnum.ALL

        data class RawOccurrence(
            val term: String,
            val position: Int,
            val startOffset: Int,
            val endOffset: Int,
            val payload: ByteArray?,
        )

        val collected = ArrayList<RawOccurrence>()
        val te = termVectorTerms.iterator()
        while (true) {
            val term = te.next() ?: break
            val pe = te.postings(flags)
            if (pe.nextDoc() == Int.MAX_VALUE) continue
            val freq = pe.freq()
            for (j in 0 until freq) {
                val advancedPos = if (hasPos || hasOffsets || hasPayloads) pe.nextPosition() else -1
                val rawPos = if (hasPos) advancedPos else -1
                val startOffset = if (hasOffsets) pe.startOffset() else -1
                if (hasOffsets && startOffset > effectiveMaxStartOffset) {
                    continue
                }
                val endOffset = if (hasOffsets) pe.endOffset() else -1
                val payload = if (hasPayloads) pe.payload()?.copyOf() else null
                collected.add(RawOccurrence(term, rawPos, startOffset, endOffset, payload))
            }
        }

        if (collected.isEmpty()) {
            entries = emptyList()
            initialized = true
            return
        }

        if (hasPos) {
            collected.sortWith(compareBy<RawOccurrence>({ it.position }, { it.startOffset }, { it.term }))
            var prevPos = -1
            entries = collected.map { occ ->
                val posInc = occ.position - prevPos
                prevPos = occ.position
                Entry(
                    token = Token(occ.term, occ.position, occ.startOffset, occ.endOffset),
                    positionIncrement = posInc,
                    payload = occ.payload,
                )
            }
        } else {
            collected.sortWith(compareBy<RawOccurrence>({ it.startOffset }, { it.endOffset }, { it.term }))
            var curPos = -1
            var prevStart = Int.MIN_VALUE
            entries = collected.map { occ ->
                val posInc = if (curPos == -1 || occ.startOffset != prevStart) 1 else 0
                curPos += posInc
                prevStart = occ.startOffset
                Entry(
                    token = Token(occ.term, curPos, occ.startOffset, occ.endOffset),
                    positionIncrement = posInc,
                    payload = occ.payload,
                )
            }
        }
        initialized = true
    }
}

/**
 * Convenience helpers for obtaining highlight token streams from term vectors (with positions or
 * offsets) or falling back to re-analysis, matching Apache Lucene's
 * `org.apache.lucene.search.highlight.TokenSources`.
 */
public object TokenSources {
    /**
     * Returns a [TokenStreamFromTermVector] for [field] from [tvFields], or `null` if [tvFields]
     * is `null`, absent for [field], or lacks offsets.
     */
    public fun getTermVectorTokenStreamOrNull(
        field: String,
        tvFields: Map<String, Terms>?,
        maxStartOffset: Int = -1,
    ): TokenStreamFromTermVector? {
        val tvTerms = tvFields?.get(field) ?: return null
        if (!tvTerms.hasOffsets()) return null
        return TokenStreamFromTermVector(tvTerms, maxStartOffset)
    }

    /**
     * Returns tokens from [tvFields] when [field] has offsets in term vectors, or analyzes [text]
     * with [analyzer] up to [maxStartOffset].
     */
    public fun getTokenStream(
        field: String,
        tvFields: Map<String, Terms>?,
        text: String,
        analyzer: Analyzer,
        maxStartOffset: Int = -1,
    ): List<Token> {
        getTermVectorTokenStreamOrNull(field, tvFields, maxStartOffset)?.let { return it.tokens() }
        val analyzed = analyzer.tokenize(field, text)
        return if (maxStartOffset >= 0) {
            analyzed.filter { it.startOffset <= maxStartOffset }
        } else {
            analyzed
        }
    }

    /** Un-inverts term vector [vector] directly into a [TokenStreamFromTermVector]. */
    public fun getTokenStream(
        vector: Terms,
        @Suppress("UNUSED_PARAMETER") tokenPositionsGuaranteedContiguous: Boolean = false,
    ): TokenStreamFromTermVector {
        require(vector.hasOffsets()) { "TermVector has no offsets" }
        return TokenStreamFromTermVector(vector, -1)
    }

    /**
     * Returns a [TokenStreamFromTermVector] for document [docId] and [field] in [reader], or
     * `null` if no term vector with offsets exists.
     */
    public fun getTokenStreamWithOffsets(
        reader: LeafReader,
        docId: Int,
        field: String,
    ): TokenStreamFromTermVector? =
        getTermVectorTokenStreamOrNull(field, reader.termVectors().get(docId))

    /**
     * Returns tokens for document [docId] and [field] in [reader] from term vectors if available,
     * otherwise by re-analyzing the stored field value with [analyzer].
     */
    public fun getTokenStream(
        reader: LeafReader,
        docId: Int,
        field: String,
        analyzer: Analyzer,
        maxStartOffset: Int = -1,
    ): List<Token> {
        val tvFields = reader.termVectors().get(docId)
        getTermVectorTokenStreamOrNull(field, tvFields, maxStartOffset)?.let { return it.tokens() }
        val storedText = reader.storedFields().document(docId).get(field) ?: ""
        return getTokenStream(field, null, storedText, analyzer, maxStartOffset)
    }

    /** Analyzes [text] on [field] using [analyzer]. */
    public fun getTokenStream(
        field: String,
        text: String,
        analyzer: Analyzer,
    ): List<Token> = analyzer.tokenize(field, text)

    /**
     * Analyzes the stored value of [field] in [doc] using [analyzer], matching Apache Lucene's
     * deprecated `TokenSources.getTokenStream(Document, String, Analyzer)`.
     *
     * @throws IllegalArgumentException if [doc] does not contain a stored value for [field].
     */
    public fun getTokenStream(
        doc: StoredDocument,
        field: String,
        analyzer: Analyzer,
    ): List<Token> {
        val text = doc.get(field)
            ?: throw IllegalArgumentException("Field '$field' does not exist in document")
        return getTokenStream(field, text, analyzer)
    }

    /**
     * Returns tokens for document [docId] and [field] in [reader] from term vectors if present
     * (throwing [IllegalArgumentException] if the term vector lacks offsets), or else analyzes
     * the stored field text loaded from [reader].
     */
    public fun getAnyTokenStream(
        reader: LeafReader,
        docId: Int,
        field: String,
        analyzer: Analyzer,
    ): List<Token> {
        reader.termVectors().get(docId)?.get(field)?.let { tvTerms ->
            return getTokenStream(tvTerms).tokens()
        }
        return getAnyTokenStream(reader, docId, field, reader.storedFields().document(docId), analyzer)
    }

    /**
     * Returns tokens for document [docId] and [field] in [reader] from term vectors if present
     * (throwing [IllegalArgumentException] if the term vector lacks offsets), or else analyzes
     * the stored value of [field] from [doc].
     */
    public fun getAnyTokenStream(
        reader: LeafReader,
        docId: Int,
        field: String,
        doc: StoredDocument,
        analyzer: Analyzer,
    ): List<Token> {
        reader.termVectors().get(docId)?.get(field)?.let { tvTerms ->
            return getTokenStream(tvTerms).tokens()
        }
        val contents = doc.get(field)
            ?: throw IllegalArgumentException("Field $field does not have a stored value.")
        return getTokenStream(field, contents, analyzer)
    }

    /**
     * Returns tokens for global document [docId] and [field] in [reader] from term vectors if
     * present, or else analyzes the stored field text loaded from [reader].
     */
    public fun getAnyTokenStream(
        reader: IndexReader,
        docId: Int,
        field: String,
        analyzer: Analyzer,
    ): List<Token> {
        val leaves = reader.leaves()
        val ctx = leaves[IndexReader.findLeafIndex(leaves, docId)]
        return getAnyTokenStream(ctx.reader, docId - ctx.docBase, field, analyzer)
    }

    /**
     * Returns tokens for global document [docId] and [field] in [reader] from term vectors if
     * present, or else analyzes the stored value of [field] from [doc].
     */
    public fun getAnyTokenStream(
        reader: IndexReader,
        docId: Int,
        field: String,
        doc: StoredDocument,
        analyzer: Analyzer,
    ): List<Token> {
        val leaves = reader.leaves()
        val ctx = leaves[IndexReader.findLeafIndex(leaves, docId)]
        return getAnyTokenStream(ctx.reader, docId - ctx.docBase, field, doc, analyzer)
    }
}

/**
 * Extracts [WeightedSpanTerm]s from arbitrary [Query] trees while preserving positional matching
 * constraints for phrase and span clauses, matching Apache Lucene's
 * `org.apache.lucene.search.highlight.WeightedSpanTermExtractor`.
 */
public open class WeightedSpanTermExtractor(
    /** Default fallback field when extracting terms from field-agnostic or defaulted queries. */
    public val defaultField: String? = null,
) {
    /** Whether multi-term queries (prefix, wildcard, fuzzy, regexp, range) expand against document tokens. */
    public var expandMultiTermQuery: Boolean = true

    /** Whether token streams are cached for repeated span checks (parity toggle). */
    public var wrapIfNotCachingTokenFilter: Boolean = true

    /** Whether payloads are preserved during extraction (parity toggle). */
    public var usePayloads: Boolean = false

    /** Tracks whether the last evaluated stream was already cached per Lucene's parity flag. */
    protected var cachedTokenStream: Boolean = false

    private var activeFieldName: String? = defaultField

    /**
     * Returns `true` if the token stream inspected for span extraction was treated as cached.
     *
     * Kucene operates over eager `List<Token>` pipelines per RAD-0002, so this returns
     * [cachedTokenStream] for parity with callers checking Lucene's `WeightedSpanTermExtractor`.
     */
    public fun isCachedTokenStream(): Boolean = cachedTokenStream

    /**
     * Map ensuring that once a term is inserted as position-insensitive, subsequent insertions with
     * the same key keep `positionSensitive = false`, matching Lucene's `PositionCheckingMap`.
     */
    public open class PositionCheckingMap<K>(
        private val delegate: MutableMap<K, WeightedSpanTerm> = LinkedHashMap(),
    ) : MutableMap<K, WeightedSpanTerm> by delegate {
        override fun putAll(from: Map<out K, WeightedSpanTerm>) {
            for ((k, v) in from) {
                put(k, v)
            }
        }

        override fun put(key: K, value: WeightedSpanTerm): WeightedSpanTerm? {
            val prevTerm = delegate.put(key, value)
            if (prevTerm != null && !prevTerm.positionSensitive) {
                value.positionSensitive = false
            }
            return prevTerm
        }
    }

    /** Returns `true` when [fieldNameToCheck] should contribute highlighted terms. */
    protected open fun fieldNameComparator(fieldNameToCheck: String): Boolean = when {
        activeFieldName == null -> true
        fieldNameToCheck == activeFieldName -> true
        defaultField != null && fieldNameToCheck == defaultField -> true
        else -> false
    }

    /**
     * Extension hook invoked when encountering a [Query] not handled by built-in extraction rules.
     */
    protected open fun extractUnknownQuery(
        query: Query,
        boost: Float,
        terms: MutableMap<String, WeightedSpanTerm>,
    ) {
        // Subclasses may override to support custom Query subclasses.
    }

    /** Returns `true` when [queryClass] cannot be extracted without rewriting or custom handling. */
    protected open fun isQueryUnsupported(queryClass: Any): Boolean = false

    /**
     * Returns `true` if [spanQuery] wraps a multi-term query (`SpanMultiTermQueryWrapper`) that
     * must be rewritten before extracting literal span terms.
     */
    protected open fun mustRewriteQuery(spanQuery: SpanQuery): Boolean = when (spanQuery) {
        is com.oddlyclever.kucene.SpanGapQuery -> false
        is SpanMultiTermQueryWrapper -> true
        is FieldMaskingSpanQuery -> mustRewriteQuery(spanQuery.maskedQuery)
        is SpanFirstQuery -> mustRewriteQuery(spanQuery.match)
        is SpanPositionRangeQuery -> mustRewriteQuery(spanQuery.match)
        is SpanPositionCheckQuery -> mustRewriteQuery(spanQuery.match)
        is SpanNotQuery -> mustRewriteQuery(spanQuery.include) || mustRewriteQuery(spanQuery.exclude)
        is SpanContainingQuery -> mustRewriteQuery(spanQuery.big) || mustRewriteQuery(spanQuery.little)
        is SpanWithinQuery -> mustRewriteQuery(spanQuery.big) || mustRewriteQuery(spanQuery.little)
        is SpanNearQuery -> spanQuery.clauses.any { mustRewriteQuery(it) }
        is SpanOrQuery -> spanQuery.clauses.any { mustRewriteQuery(it) }
        is PayloadScoreQuery -> mustRewriteQuery(spanQuery.wrappedQuery)
        is SpanPayloadCheckQuery -> mustRewriteQuery(spanQuery.match)
        is SpanTermQuery -> false
    }

    /** Collects every field referenced anywhere within [spanQuery] into [fieldNames]. */
    protected open fun collectSpanQueryFields(spanQuery: SpanQuery, fieldNames: MutableSet<String>) {
        when (spanQuery) {
            is com.oddlyclever.kucene.SpanGapQuery -> Unit
            is SpanTermQuery -> fieldNames.add(spanQuery.field)
            is SpanMultiTermQueryWrapper -> fieldNames.add(spanQuery.field)
            is FieldMaskingSpanQuery -> collectSpanQueryFields(spanQuery.maskedQuery, fieldNames)
            is SpanFirstQuery -> collectSpanQueryFields(spanQuery.match, fieldNames)
            is SpanPositionRangeQuery -> collectSpanQueryFields(spanQuery.match, fieldNames)
            is SpanPositionCheckQuery -> collectSpanQueryFields(spanQuery.match, fieldNames)
            is SpanNotQuery -> collectSpanQueryFields(spanQuery.include, fieldNames)
            is SpanContainingQuery -> collectSpanQueryFields(spanQuery.big, fieldNames)
            is SpanWithinQuery -> collectSpanQueryFields(spanQuery.big, fieldNames)
            is SpanNearQuery -> spanQuery.clauses.forEach { collectSpanQueryFields(it, fieldNames) }
            is SpanOrQuery -> spanQuery.clauses.forEach { collectSpanQueryFields(it, fieldNames) }
            is PayloadScoreQuery -> collectSpanQueryFields(spanQuery.wrappedQuery, fieldNames)
            is SpanPayloadCheckQuery -> collectSpanQueryFields(spanQuery.match, fieldNames)
        }
    }

    /**
     * Extracts [WeightedSpanTerm]s for [query] evaluated against [tokens] under [fieldName] and
     * initial [boost].
     */
    public fun getWeightedSpanTerms(
        query: Query,
        boost: Float,
        tokens: List<Token>,
        fieldName: String? = defaultField,
    ): Map<String, WeightedSpanTerm> {
        val prevField = activeFieldName
        activeFieldName = fieldName
        try {
            cachedTokenStream = !wrapIfNotCachingTokenFilter
            val out = PositionCheckingMap<String>()
            val byTerm = HashMap<String, MutableList<Token>>()
            for (t in tokens) {
                byTerm.getOrPut(t.term) { ArrayList() }.add(t)
            }
            extractWeightedSpanTermsFromQuery(
                q = query,
                boost = boost,
                boundedTokens = tokens,
                byTerm = byTerm,
                expandMultiTermQuery = expandMultiTermQuery,
                fieldMatches = ::fieldNameComparator,
                out = out,
                onUnknownQuery = ::extractUnknownQuery,
            )
            return out
        } finally {
            activeFieldName = prevField
        }
    }

    /**
     * Extracts [WeightedSpanTerm]s for [query] against [tokens] and weights each term by classic
     * IDF (`ln(totalNumDocs / (docFreq + 1)) + 1.0`) computed from [reader].
     */
    public fun getWeightedSpanTermsWithScores(
        query: Query,
        boost: Float,
        tokens: List<Token>,
        fieldName: String? = defaultField,
        reader: IndexReader? = null,
    ): Map<String, WeightedSpanTerm> {
        val terms = getWeightedSpanTerms(query, boost, tokens, fieldName)
        if (reader != null) {
            val totalNumDocs = reader.maxDoc
            val dfField = fieldName ?: defaultField ?: ""
            for (wt in terms.values) {
                val df = readerDocFreq(reader, dfField, wt.term)
                val idf = (ln(totalNumDocs / (df + 1.0)) + 1.0).toFloat()
                wt.weight *= idf
            }
        }
        return terms
    }
}
