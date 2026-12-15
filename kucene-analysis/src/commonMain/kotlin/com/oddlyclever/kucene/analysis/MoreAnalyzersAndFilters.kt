package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.lowercaseLikeLucene
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader

/**
 * Constructs fixed-width word shingles (token n-grams) from a token graph, matching Apache Lucene's
 * `FixedShingleFilter`.
 *
 * Unlike [ShingleFilter], `FixedShingleFilter` only emits shingles of exact size [shingleSize]
 * (in `2..4`), never emits unigrams or shorter trailing n-grams, inserts [fillerToken] across
 * position increments greater than `1`, and traverses stacked synonym/graph edges cleanly.
 */
public class FixedShingleFilter(
    public val shingleSize: Int = DEFAULT_SHINGLE_SIZE,
    public val tokenSeparator: String = DEFAULT_TOKEN_SEPARATOR,
    public val fillerToken: String = DEFAULT_FILLER_TOKEN,
) : TokenFilter {
    init {
        require(shingleSize in MIN_SHINGLE_SIZE..MAX_SHINGLE_SIZE) {
            "Shingle size must be between $MIN_SHINGLE_SIZE and $MAX_SHINGLE_SIZE, got $shingleSize"
        }
    }

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()

        val n = tokens.size
        val posIncs = IntArray(n)
        var prevPos = -1
        for (idx in 0 until n) {
            val tok = tokens[idx]
            posIncs[idx] = tok.position - prevPos
            prevPos = tok.position
        }

        val currentGraph = IntArray(shingleSize + 1)
        var baseIdx = -1
        var graphDepth = 0
        var graphPos = 0
        var stackSize = 0
        var currentTokIdx = -1

        fun nextTokenInStream(idx: Int): Int {
            val next = idx + 1
            return if (next < n) next else -1
        }

        fun lastInStack(idx: Int): Boolean {
            val next = nextTokenInStream(idx)
            return next < 0 || posIncs[next] != 0
        }

        fun nextTokenInGraph(idx: Int): Int {
            var remaining = tokens[idx].positionLength.coerceAtLeast(1)
            var cur = idx
            while (remaining > 0) {
                cur = nextTokenInStream(cur)
                if (cur < 0) return -1
                remaining -= posIncs[cur]
            }
            return cur
        }

        fun incrementBaseToken(): Boolean {
            stackSize = 0
            graphDepth = 0
            graphPos = 0
            val next = nextTokenInStream(baseIdx)
            if (next < 0) {
                baseIdx = -1
                return false
            }
            baseIdx = next
            currentGraph[0] = next
            currentTokIdx = next
            return true
        }

        fun incrementGraphToken(): Boolean {
            if (graphPos < graphDepth) {
                graphPos++
                currentTokIdx = currentGraph[graphPos]
                return true
            }
            val next = nextTokenInGraph(currentGraph[graphDepth])
            if (next < 0) {
                return false
            }
            graphDepth++
            graphPos++
            currentGraph[graphDepth] = next
            currentTokIdx = next
            return true
        }

        fun incrementGraph(): Boolean {
            if (baseIdx < 0) return false
            graphPos = 0
            for (i in graphDepth downTo 1) {
                if (!lastInStack(currentGraph[i])) {
                    currentGraph[i] = nextTokenInStream(currentGraph[i])
                    if (++stackSize > MAX_GRAPH_STACK_SIZE) {
                        throw IllegalStateException("Too many graph paths (> $MAX_GRAPH_STACK_SIZE)")
                    }
                    currentTokIdx = currentGraph[0]
                    graphDepth = i
                    return true
                }
            }
            return false
        }

        val out = ArrayList<Token>()
        val buffer = StringBuilder()
        var pendingPosInc = 0
        var outPos = -1

        outer@ while (true) {
            if (!incrementGraph()) {
                if (!incrementBaseToken()) {
                    return out
                }
                pendingPosInc += posIncs[currentTokIdx]
            }

            val baseToken = tokens[currentTokIdx]
            val startOffset = baseToken.startOffset
            var endOffset = baseToken.endOffset
            buffer.clear()
            buffer.append(baseToken.term)

            var i = 1
            while (i < shingleSize) {
                if (!incrementGraphToken()) {
                    // Kucene Token streams do not carry trailing EOF position increments beyond the
                    // final token, so an incomplete route cannot reach shingleSize and is skipped.
                    continue@outer
                }
                val stepToken = tokens[currentTokIdx]
                var posInc = posIncs[currentTokIdx]
                if (posInc > 1) {
                    if (i + posInc > shingleSize) {
                        while (i < shingleSize) {
                            buffer.append(tokenSeparator).append(fillerToken)
                            i++
                        }
                        break
                    }
                    while (posInc > 1) {
                        buffer.append(tokenSeparator).append(fillerToken)
                        posInc--
                        i++
                    }
                }
                buffer.append(tokenSeparator).append(stepToken.term)
                endOffset = stepToken.endOffset
                i++
            }

            outPos += pendingPosInc
            out.add(
                Token(
                    term = buffer.toString(),
                    position = outPos,
                    startOffset = startOffset,
                    endOffset = endOffset,
                    positionLength = 1,
                ),
            )
            pendingPosInc = 0
        }
    }

    public companion object {
        /** Minimum supported fixed shingle size. */
        public const val MIN_SHINGLE_SIZE: Int = 2

        /** Maximum supported fixed shingle size, matching Lucene's `MAX_SHINGLE_SIZE`. */
        public const val MAX_SHINGLE_SIZE: Int = 4

        /** Default fixed shingle size. */
        public const val DEFAULT_SHINGLE_SIZE: Int = 2

        /** Default separator inserted between terms in a shingle. */
        public const val DEFAULT_TOKEN_SEPARATOR: String = " "

        /** Default filler token used for position increments greater than `1`. */
        public const val DEFAULT_FILLER_TOKEN: String = "_"

        private const val MAX_GRAPH_STACK_SIZE: Int = 1000
    }
}

/**
 * Wraps another [Analyzer] with a [ShingleFilter], matching Apache Lucene's
 * `ShingleAnalyzerWrapper`.
 */
public class ShingleAnalyzerWrapper(
    public val delegate: Analyzer = UnicodeStandardAnalyzer.Companion,
    public val minShingleSize: Int = ShingleFilter.DEFAULT_MIN_SHINGLE_SIZE,
    public val maxShingleSize: Int = ShingleFilter.DEFAULT_MAX_SHINGLE_SIZE,
    public val tokenSeparator: String = ShingleFilter.DEFAULT_TOKEN_SEPARATOR,
    public val outputUnigrams: Boolean = true,
    public val outputUnigramsIfNoShingles: Boolean = false,
    public val fillerToken: String = ShingleFilter.DEFAULT_FILLER_TOKEN,
) : Analyzer {
    /** Wraps [UnicodeStandardAnalyzer] with shingles sized between [minShingleSize] and [maxShingleSize]. */
    public constructor(minShingleSize: Int, maxShingleSize: Int) : this(
        delegate = UnicodeStandardAnalyzer.Companion,
        minShingleSize = minShingleSize,
        maxShingleSize = maxShingleSize,
    )

    init {
        require(maxShingleSize >= 2) { "Max shingle size must be >= 2" }
        require(minShingleSize >= 2) { "Min shingle size must be >= 2" }
        require(minShingleSize <= maxShingleSize) { "Min shingle size must be <= max shingle size" }
    }

    private val shingleFilter = ShingleFilter(
        minShingleSize = minShingleSize,
        maxShingleSize = maxShingleSize,
        outputUnigrams = outputUnigrams,
        outputUnigramsIfNoShingles = outputUnigramsIfNoShingles,
        tokenSeparator = tokenSeparator,
        fillerToken = fillerToken,
    )

    /** Returns the wrapped delegate [Analyzer], matching Lucene's `DelegatingAnalyzerWrapper.getWrappedAnalyzer`. */
    public fun getWrappedAnalyzer(fieldName: String): Analyzer = delegate

    override fun tokenize(fieldName: String, text: String): List<Token> =
        shingleFilter.filter(delegate.tokenize(fieldName, text))
}

/**
 * Applies [delegate] only to tokens whose term is not in [protectedTerms], leaving protected terms
 * untouched while preserving relative positions, matching Apache Lucene's `ProtectedTermFilter`.
 */
public class ProtectedTermFilter(
    public val protectedTerms: Set<String>,
    private val delegate: TokenFilter,
    private val ignoreCase: Boolean = false,
) : TokenFilter {
    private val normalizedProtected: Set<String> = if (ignoreCase) {
        protectedTerms.mapTo(HashSet(protectedTerms.size)) { lowercaseLikeLucene(it) }
    } else {
        protectedTerms
    }

    private val shouldFilterFn: (Token) -> Boolean = { token: Token ->
        val term = if (ignoreCase) lowercaseLikeLucene(token.term) else token.term
        term !in normalizedProtected
    }

    private val conditional = ConditionalTokenFilter(delegate, shouldFilterFn)

    override fun filter(tokens: List<Token>): List<Token> = conditional.filter(tokens)
}

/**
 * Limits the number of tokens emitted per field by wrapping [delegate] in [LimitTokenCountFilter],
 * matching Apache Lucene's `LimitTokenCountAnalyzer`.
 */
public class LimitTokenCountAnalyzer(
    public val delegate: Analyzer,
    public val maxTokenCount: Int,
    public val consumeAllTokens: Boolean = false,
) : Analyzer {
    init {
        require(maxTokenCount >= 1) { "maxTokenCount must be greater than zero, got $maxTokenCount" }
    }

    private val limitFilter = LimitTokenCountFilter(maxTokenCount)

    override fun tokenize(fieldName: String, text: String): List<Token> =
        limitFilter.filter(delegate.tokenize(fieldName, text))

    override fun toString(): String =
        "LimitTokenCountAnalyzer($delegate, maxTokenCount=$maxTokenCount, consumeAllTokens=$consumeAllTokens)"
}

/**
 * Wraps an [Analyzer] and automatically builds per-field stopword filters from high-frequency index
 * terms, matching Apache Lucene's `QueryAutoStopWordAnalyzer`.
 */
public class QueryAutoStopWordAnalyzer : Analyzer {
    public val delegate: Analyzer
    private val stopWordsPerField: Map<String, Set<String>>

    /**
     * Identifies stopwords for all indexed fields in [indexReader] whose document frequency exceeds
     * `floor(indexReader.numDocs * maxPercentDocs)`.
     */
    public constructor(
        delegate: Analyzer,
        indexReader: IndexReader,
        maxPercentDocs: Float = DEFAULT_MAX_DOC_FREQ_PERCENT,
    ) : this(
        delegate = delegate,
        indexReader = indexReader,
        fields = indexedFieldsOf(indexReader),
        maxPercentDocs = maxPercentDocs,
    )

    /**
     * Identifies stopwords for all indexed fields in [indexReader] whose document frequency strictly
     * exceeds [maxDocFreq].
     */
    public constructor(
        delegate: Analyzer,
        indexReader: IndexReader,
        maxDocFreq: Int,
    ) : this(
        delegate = delegate,
        indexReader = indexReader,
        fields = indexedFieldsOf(indexReader),
        maxDocFreq = maxDocFreq,
    )

    /**
     * Identifies stopwords for [fields] in [indexReader] whose document frequency strictly exceeds
     * `(indexReader.numDocs * maxPercentDocs).toInt()`.
     */
    public constructor(
        delegate: Analyzer,
        indexReader: IndexReader,
        fields: Collection<String>,
        maxPercentDocs: Float,
    ) : this(
        delegate = delegate,
        indexReader = indexReader,
        fields = fields,
        maxDocFreq = (indexReader.numDocs * maxPercentDocs).toInt(),
    )

    /**
     * Identifies stopwords for [fields] in [indexReader] whose document frequency strictly exceeds
     * [maxDocFreq].
     */
    public constructor(
        delegate: Analyzer,
        indexReader: IndexReader,
        fields: Collection<String>,
        maxDocFreq: Int,
    ) {
        this.delegate = delegate
        val perField = LinkedHashMap<String, Set<String>>()
        val leaves = indexReader.leaves()
        for (field in fields) {
            val docFreqs = LinkedHashMap<String, Int>()
            for (ctx in leaves) {
                val terms = ctx.reader.terms(field) ?: continue
                val te = terms.iterator()
                while (true) {
                    val term = te.next() ?: break
                    docFreqs[term] = (docFreqs[term] ?: 0) + te.docFreq()
                }
            }
            val stopWords = LinkedHashSet<String>()
            for ((term, df) in docFreqs) {
                if (df > maxDocFreq) {
                    stopWords.add(term)
                }
            }
            perField[field] = stopWords
        }
        this.stopWordsPerField = perField
    }

    override fun tokenize(fieldName: String, text: String): List<Token> {
        val base = delegate.tokenize(fieldName, text)
        val stopWords = stopWordsPerField[fieldName] ?: return base
        if (stopWords.isEmpty()) return base
        return StopFilter(stopWords).filter(base)
    }

    /** Returns the identified stopwords for [fieldName], or an empty list if none were identified. */
    public fun getStopWords(fieldName: String): List<String> =
        stopWordsPerField[fieldName]?.toList().orEmpty()

    /** Returns an immutable map from field name to its identified stopwords. */
    public fun getStopWords(): Map<String, Set<String>> = stopWordsPerField

    public companion object {
        /** Default document-frequency fraction threshold (`0.4f`) matching Lucene. */
        public const val DEFAULT_MAX_DOC_FREQ_PERCENT: Float = 0.4f

        private fun indexedFieldsOf(reader: IndexReader): Set<String> {
            val fields = LinkedHashSet<String>()
            for (ctx in reader.leaves()) {
                for (info in ctx.reader.fieldInfos) {
                    if (info.indexOptions != IndexOptions.NONE) {
                        fields.add(info.name)
                    }
                }
            }
            return fields
        }
    }
}
