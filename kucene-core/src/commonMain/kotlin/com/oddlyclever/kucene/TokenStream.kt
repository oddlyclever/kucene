package com.oddlyclever.kucene

/**
 * Pull-based token stream enumerating tokens and their attributes, matching Apache Lucene's
 * `org.apache.lucene.analysis.TokenStream`.
 */
public abstract class TokenStream : AttributeSource, AutoCloseable {
    /** Creates a [TokenStream] using [DEFAULT_TOKEN_ATTRIBUTE_FACTORY]. */
    protected constructor() : super(DEFAULT_TOKEN_ATTRIBUTE_FACTORY)

    /** Creates a [TokenStream] sharing attributes with [input]. */
    protected constructor(input: AttributeSource) : super(input)

    /** Creates a [TokenStream] using the supplied [factory]. */
    protected constructor(factory: AttributeFactory) : super(factory)

    /**
     * Advances to the next token in this stream, returning `false` when the stream is exhausted.
     */
    public abstract fun incrementToken(): Boolean

    /**
     * Invoked after [incrementToken] returns `false` to set end-of-stream attributes (such as
     * final offsets and trailing position increments).
     */
    public open fun end() {
        endAttributes()
    }

    /** Resets this stream to a clean state before consuming tokens. */
    public open fun reset() {}

    /** Releases resources held by this stream. */
    override fun close() {}

    /**
     * Consumes this stream from [reset] through [end] and [close], returning its tokens as
     * Kucene [Token] values.
     */
    public fun drainToTokens(): List<Token> {
        val termAtt = getAttribute<CharTermAttribute>()
        val offsetAtt = getAttribute<OffsetAttribute>()
        val posIncAtt = getAttribute<PositionIncrementAttribute>()
        val posLenAtt = getAttribute<PositionLengthAttribute>()
        val out = ArrayList<Token>()
        var position = -1
        reset()
        try {
            while (incrementToken()) {
                val incr = posIncAtt?.getPositionIncrement() ?: 1
                position += incr
                val effectivePos = if (position < 0) 0 else position
                out.add(
                    Token(
                        term = termAtt?.toString() ?: "",
                        position = effectivePos,
                        startOffset = offsetAtt?.startOffset() ?: 0,
                        endOffset = offsetAtt?.endOffset() ?: 0,
                        positionLength = posLenAtt?.getPositionLength() ?: 1,
                    ),
                )
            }
            end()
        } finally {
            close()
        }
        return out
    }

    public companion object {
        /**
         * Default [AttributeFactory] for [TokenStream]s using [PackedTokenAttributeImpl] for core
         * token attributes, matching `TokenStream.DEFAULT_TOKEN_ATTRIBUTE_FACTORY`.
         */
        public val DEFAULT_TOKEN_ATTRIBUTE_FACTORY: AttributeFactory =
            AttributeFactory.getStaticImplementation(
                AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY,
                PackedTokenAttributeImpl::class,
            ) { PackedTokenAttributeImpl() }

        /**
         * Wraps a list of [Token]s in a resettable [TokenStream] emitting matching term, offset,
         * position increment, and position length attributes.
         */
        public fun fromTokens(
            tokens: List<Token>,
            factory: AttributeFactory = DEFAULT_TOKEN_ATTRIBUTE_FACTORY,
        ): TokenStream = object : TokenStream(factory) {
            private val termAtt = addAttribute<CharTermAttribute>()
            private val offsetAtt = addAttribute<OffsetAttribute>()
            private val posIncAtt = addAttribute<PositionIncrementAttribute>()
            private val posLenAtt = addAttribute<PositionLengthAttribute>()
            private var index = 0

            override fun incrementToken(): Boolean {
                if (index >= tokens.size) return false
                clearAttributes()
                val tok = tokens[index]
                termAtt.append(tok.term)
                offsetAtt.setOffset(tok.startOffset, tok.endOffset)
                val incr = if (index == 0) {
                    tok.position + 1
                } else {
                    (tok.position - tokens[index - 1].position).coerceAtLeast(0)
                }
                posIncAtt.setPositionIncrement(incr)
                posLenAtt.setPositionLength(tok.positionLength.coerceAtLeast(1))
                index++
                return true
            }

            override fun end() {
                super.end()
                val finalOff = tokens.lastOrNull()?.endOffset ?: 0
                offsetAtt.setOffset(finalOff, finalOff)
            }

            override fun reset() {
                super.reset()
                index = 0
            }
        }
    }
}

/**
 * Base class for tokenizers turning character input into a [TokenStream], matching Apache
 * Lucene's `org.apache.lucene.analysis.Tokenizer`.
 */
public abstract class Tokenizer : TokenStream {
    /** Current input text being tokenized. */
    protected var input: String = ""

    private var inputPending: String? = null
    private var closed: Boolean = false

    /** Creates a [Tokenizer] using [TokenStream.DEFAULT_TOKEN_ATTRIBUTE_FACTORY]. */
    protected constructor() : super()

    /** Creates a [Tokenizer] using the supplied [factory]. */
    protected constructor(factory: AttributeFactory) : super(factory)

    override fun close() {
        input = ""
        inputPending = null
        closed = true
    }

    /** Hook for mapping filtered offsets back to original source text offsets. */
    protected open fun correctOffset(currentOff: Int): Int = currentOff

    /** Supplies new [input] text to consume after the next [reset]. */
    public fun setReader(input: String) {
        setReaderTestPoint()
        inputPending = input
        closed = false
    }

    override fun reset() {
        super.reset()
        inputPending?.let {
            input = it
            inputPending = null
        }
        closed = false
    }

    /** Test hook invoked whenever [setReader] is called. */
    protected open fun setReaderTestPoint() {}
}

/**
 * Caches tokens consumed from [input] on the first pass so subsequent passes after [reset] replay
 * from memory, matching Apache Lucene's `org.apache.lucene.analysis.CachingTokenFilter`.
 */
public open class CachingTokenFilter(
    /** Wrapped upstream token stream. */
    protected val input: TokenStream,
) : TokenStream(input) {
    private var cache: MutableList<State>? = null
    private var iterator: Iterator<State>? = null
    private var finalState: State? = null

    override fun reset() {
        val currentCache = cache
        if (currentCache == null) {
            input.reset()
        } else {
            iterator = currentCache.iterator()
        }
    }

    final override fun incrementToken(): Boolean {
        if (cache == null) {
            cache = ArrayList(64)
            fillCache()
            iterator = cache!!.iterator()
        }
        val it = iterator ?: return false
        if (!it.hasNext()) return false
        restoreState(it.next())
        return true
    }

    final override fun end() {
        finalState?.let { restoreState(it) }
    }

    override fun close() {
        input.close()
    }

    private fun fillCache() {
        while (input.incrementToken()) {
            captureState()?.let { cache!!.add(it) }
        }
        input.end()
        finalState = captureState()
    }

    /** Returns `true` if the upstream stream has already been consumed and cached. */
    public fun isCached(): Boolean = cache != null
}

/**
 * Abstract base filter removing tokens for which [accept] returns `false` while preserving
 * cumulative position increments, matching Apache Lucene's
 * `org.apache.lucene.analysis.FilteringTokenFilter`.
 */
public abstract class FilteringTokenFilter(
    /** Wrapped upstream token stream. */
    protected val input: TokenStream,
) : TokenStream(input) {
    private val posIncrAtt: PositionIncrementAttribute =
        addAttribute(PositionIncrementAttribute::class)
    private var skippedPositions: Int = 0

    /** Returns `true` iff the current token from [input] should be emitted. */
    protected abstract fun accept(): Boolean

    final override fun incrementToken(): Boolean {
        skippedPositions = 0
        while (input.incrementToken()) {
            if (accept()) {
                if (skippedPositions != 0) {
                    posIncrAtt.setPositionIncrement(posIncrAtt.getPositionIncrement() + skippedPositions)
                }
                return true
            }
            skippedPositions += posIncrAtt.getPositionIncrement()
        }
        return false
    }

    override fun reset() {
        super.reset()
        input.reset()
        skippedPositions = 0
    }

    override fun end() {
        super.end()
        input.end()
        posIncrAtt.setPositionIncrement(posIncrAtt.getPositionIncrement() + skippedPositions)
    }

    override fun close() {
        input.close()
    }
}

/**
 * Abstract filter exposing a graph [TokenStream] as enumerable linear routes from each base token,
 * matching Apache Lucene's `org.apache.lucene.analysis.GraphTokenFilter`.
 */
public abstract class GraphTokenFilter(
    /** Wrapped upstream graph token stream. */
    protected val input: TokenStream,
) : TokenStream(input) {
    private class GraphNode(var attSource: AttributeSource) {
        val posIncAtt: PositionIncrementAttribute =
            attSource.addAttribute(PositionIncrementAttribute::class)
        val lengthAtt: PositionLengthAttribute? = if (attSource.hasAttribute(PositionLengthAttribute::class)) {
            attSource.addAttribute(PositionLengthAttribute::class)
        } else {
            null
        }
        var nextToken: GraphNode? = null

        fun posInc(): Int = posIncAtt.getPositionIncrement()

        fun length(): Int = lengthAtt?.getPositionLength() ?: 1

        fun reset(source: AttributeSource) {
            source.copyTo(attSource)
            nextToken = null
        }

        override fun toString(): String = attSource.toString()
    }

    private val tokenPool: ArrayDeque<GraphNode> = ArrayDeque()
    private val currentGraph: ArrayList<GraphNode> = ArrayList()

    private var baseToken: GraphNode? = null
    private var graphDepth: Int = 0
    private var graphPos: Int = 0
    private var trailingPositions: Int = -1
    private var finalOffsets: Int = -1
    private var stackSize: Int = 0
    private var cacheSize: Int = 0

    private val posIncAtt: PositionIncrementAttribute =
        input.addAttribute(PositionIncrementAttribute::class)
    private val offsetAtt: OffsetAttribute = input.addAttribute(OffsetAttribute::class)

    /** Moves the graph root to the next token in [input], returning `false` on EOS. */
    protected fun incrementBaseToken(): Boolean {
        stackSize = 0
        graphDepth = 0
        graphPos = 0
        val oldBase = baseToken
        val nextBase = nextTokenInStream(oldBase)
        baseToken = nextBase
        if (nextBase == null) {
            return false
        }
        currentGraph.clear()
        currentGraph.add(nextBase)
        nextBase.attSource.copyTo(this)
        recycleToken(oldBase)
        return true
    }

    /** Advances to the next token along the current route through the graph. */
    protected fun incrementGraphToken(): Boolean {
        if (graphPos < graphDepth) {
            graphPos++
            currentGraph[graphPos].attSource.copyTo(this)
            return true
        }
        val token = nextTokenInGraph(currentGraph[graphDepth]) ?: return false
        graphDepth++
        graphPos++
        currentGraph.add(graphDepth, token)
        token.attSource.copyTo(this)
        return true
    }

    /** Resets to the current root token and advances to the next alternative graph route. */
    protected fun incrementGraph(): Boolean {
        if (baseToken == null) return false
        graphPos = 0
        for (i in graphDepth downTo 1) {
            if (!lastInStack(currentGraph[i])) {
                val advanced = nextTokenInStream(currentGraph[i])
                    ?: error("Unexpected EOS advancing stack branch")
                currentGraph[i] = advanced
                for (j in i + 1 until graphDepth) {
                    val nextInPath = nextTokenInGraph(currentGraph[j - 1])
                        ?: error("Unexpected EOS advancing graph path")
                    currentGraph[j] = nextInPath
                }
                if (stackSize++ > MAX_GRAPH_STACK_SIZE) {
                    throw IllegalStateException("Too many graph paths (> $MAX_GRAPH_STACK_SIZE)")
                }
                currentGraph[0].attSource.copyTo(this)
                graphDepth = i
                return true
            }
        }
        return false
    }

    /** Returns trailing skipped positions observed at the end of the underlying stream. */
    public fun getTrailingPositions(): Int = trailingPositions

    override fun end() {
        if (trailingPositions == -1) {
            input.end()
            trailingPositions = posIncAtt.getPositionIncrement()
            finalOffsets = offsetAtt.endOffset()
        } else {
            endAttributes()
            posIncAtt.setPositionIncrement(trailingPositions)
            offsetAtt.setOffset(finalOffsets, finalOffsets)
        }
    }

    override fun reset() {
        input.reset()
        tokenPool.clear()
        cacheSize = 0
        graphDepth = 0
        graphPos = 0
        stackSize = 0
        trailingPositions = -1
        finalOffsets = -1
        baseToken = null
        currentGraph.clear()
    }

    override fun close() {
        input.close()
    }

    private fun newToken(): GraphNode {
        if (tokenPool.isEmpty()) {
            cacheSize++
            if (cacheSize > MAX_TOKEN_CACHE_SIZE) {
                throw IllegalStateException("Too many cached tokens (> $MAX_TOKEN_CACHE_SIZE)")
            }
            return GraphNode(cloneAttributes())
        }
        val token = tokenPool.removeFirst()
        token.reset(input)
        return token
    }

    private fun recycleToken(token: GraphNode?) {
        if (token == null) return
        token.nextToken = null
        tokenPool.addLast(token)
    }

    private fun nextTokenInGraph(startToken: GraphNode): GraphNode? {
        var token: GraphNode = startToken
        var remaining = token.length()
        do {
            token = nextTokenInStream(token) ?: return null
            remaining -= token.posInc()
        } while (remaining > 0)
        return token
    }

    private fun lastInStack(token: GraphNode): Boolean {
        val next = nextTokenInStream(token)
        return next == null || next.posInc() != 0
    }

    private fun nextTokenInStream(token: GraphNode?): GraphNode? {
        if (token != null && token.nextToken != null) {
            return token.nextToken
        }
        if (trailingPositions != -1) {
            return null
        }
        if (!input.incrementToken()) {
            input.end()
            trailingPositions = posIncAtt.getPositionIncrement()
            finalOffsets = offsetAtt.endOffset()
            return null
        }
        val created = newToken()
        if (token != null) {
            token.nextToken = created
        }
        return created
    }

    public companion object {
        /** Maximum permitted number of alternative routes through a graph (`1000`). */
        public const val MAX_GRAPH_STACK_SIZE: Int = 1000

        /** Maximum permitted read-ahead token cache size (`100`). */
        public const val MAX_TOKEN_CACHE_SIZE: Int = 100
    }
}

/**
 * Base wrapper delegating field tokenization to an underlying [Analyzer] while permitting subclasses
 * to wrap text preprocessing or resulting tokens, matching Apache Lucene's
 * `org.apache.lucene.analysis.AnalyzerWrapper`.
 */
public abstract class AnalyzerWrapper protected constructor() : Analyzer {
    /** Returns the delegate [Analyzer] for [fieldName]. */
    protected abstract fun getWrappedAnalyzer(fieldName: String): Analyzer

    /** Optionally transforms raw [text] prior to tokenization for [fieldName]. */
    protected open fun wrapText(fieldName: String, text: String): String = text

    /** Optionally transforms tokens produced for [fieldName]. */
    protected open fun wrapTokens(fieldName: String, tokens: List<Token>): List<Token> = tokens

    /** Optionally wraps a [TokenStream] produced for [fieldName]. */
    protected open fun wrapTokenStream(fieldName: String, stream: TokenStream): TokenStream = stream

    /** The wrapped analyzer's position increment gap for [fieldName], as Lucene's `AnalyzerWrapper` delegates it. */
    override fun getPositionIncrementGap(fieldName: String): Int = getWrappedAnalyzer(fieldName).getPositionIncrementGap(fieldName)

    /** The wrapped analyzer's offset gap for [fieldName], as Lucene's `AnalyzerWrapper` delegates it. */
    override fun getOffsetGap(fieldName: String): Int = getWrappedAnalyzer(fieldName).getOffsetGap(fieldName)

    /** Applies [wrapText] to [text] for [fieldName]. */
    public fun initReader(fieldName: String, text: String): String = wrapText(fieldName, text)

    override fun tokenize(fieldName: String, text: String): List<Token> {
        val wrapped = getWrappedAnalyzer(fieldName)
        val processedText = wrapText(fieldName, text)
        return wrapTokens(fieldName, wrapped.tokenize(fieldName, processedText))
    }
}

/**
 * Trivial [AnalyzerWrapper] that delegates directly to [getWrappedAnalyzer] without wrapping text,
 * tokens, or streams, matching Apache Lucene's
 * `org.apache.lucene.analysis.DelegatingAnalyzerWrapper`.
 */
public abstract class DelegatingAnalyzerWrapper protected constructor() : AnalyzerWrapper() {
    final override fun wrapText(fieldName: String, text: String): String = text

    final override fun wrapTokens(fieldName: String, tokens: List<Token>): List<Token> = tokens

    final override fun wrapTokenStream(fieldName: String, stream: TokenStream): TokenStream = stream
}
