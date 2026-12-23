package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Constructs word shingles (token n-grams) from a sequence of [Token]s, inserting [fillerToken]
 * across position gaps (`posInc > 1`) and preserving positions, position lengths, and character
 * offsets, matching Apache Lucene's `ShingleFilter`.
 */
public class ShingleFilter(
    private var minShingleSize: Int = DEFAULT_MIN_SHINGLE_SIZE,
    private var maxShingleSize: Int = DEFAULT_MAX_SHINGLE_SIZE,
    private var outputUnigrams: Boolean = true,
    private var outputUnigramsIfNoShingles: Boolean = false,
    private var tokenSeparator: String = DEFAULT_TOKEN_SEPARATOR,
    private var fillerToken: String = DEFAULT_FILLER_TOKEN,
) : TokenFilter {
    private var tokenType: String = DEFAULT_TOKEN_TYPE

    init {
        require(maxShingleSize >= 2) { "Max shingle size must be >= 2" }
        require(minShingleSize >= 2) { "Min shingle size must be >= 2" }
        require(minShingleSize <= maxShingleSize) { "Min shingle size must be <= max shingle size" }
    }

    /**
     * Sets the token type string associated with emitted shingles, matching Lucene's
     * `ShingleFilter.setTokenType`.
     */
    public fun setTokenType(tokenType: String) {
        this.tokenType = tokenType
    }

    /** Returns the configured shingle token type string. */
    public fun getTokenType(): String = tokenType

    /** Sets whether input unigrams are emitted alongside shingles, matching Lucene's `ShingleFilter.setOutputUnigrams`. */
    public fun setOutputUnigrams(outputUnigrams: Boolean) {
        this.outputUnigrams = outputUnigrams
    }

    /** Sets whether unigrams are emitted when no shingles can be formed, matching Lucene's `ShingleFilter.setOutputUnigramsIfNoShingles`. */
    public fun setOutputUnigramsIfNoShingles(outputUnigramsIfNoShingles: Boolean) {
        this.outputUnigramsIfNoShingles = outputUnigramsIfNoShingles
    }

    /** Sets the maximum shingle size (must be `>= 2`), matching Lucene's `ShingleFilter.setMaxShingleSize`. */
    public fun setMaxShingleSize(maxShingleSize: Int) {
        require(maxShingleSize >= 2) { "Max shingle size must be >= 2" }
        this.maxShingleSize = maxShingleSize
    }

    /**
     * Sets the minimum shingle size (must be `>= 2` and `<= maxShingleSize`), matching Lucene's
     * `ShingleFilter.setMinShingleSize`.
     */
    public fun setMinShingleSize(minShingleSize: Int) {
        require(minShingleSize >= 2) { "Min shingle size must be >= 2" }
        require(minShingleSize <= maxShingleSize) { "Min shingle size must be <= max shingle size" }
        this.minShingleSize = minShingleSize
    }

    /** Sets the separator string placed between tokens in shingles (`null` becomes `""`), matching Lucene's `ShingleFilter.setTokenSeparator`. */
    public fun setTokenSeparator(tokenSeparator: String?) {
        this.tokenSeparator = tokenSeparator ?: ""
    }

    /** Sets the filler string inserted across position gaps (`null` becomes `""`), matching Lucene's `ShingleFilter.setFillerToken`. */
    public fun setFillerToken(fillerToken: String?) {
        this.fillerToken = fillerToken ?: ""
    }

    private class WindowToken(
        val term: String,
        val startOffset: Int,
        val endOffset: Int,
        val isFiller: Boolean,
    )

    private class CircularSequence(
        outputUnigrams: Boolean,
        private val minShingleSize: Int,
        private val maxShingleSize: Int,
    ) {
        var minValue: Int = if (outputUnigrams) 1 else minShingleSize
        var value: Int = minValue
            private set
        var previousValue: Int = minValue
            private set

        fun advance() {
            previousValue = value
            value = when (value) {
                1 -> minShingleSize
                maxShingleSize -> minValue
                else -> value + 1
            }
        }

        fun reset() {
            value = minValue
            previousValue = minValue
        }

        fun atMinValue(): Boolean = value == minValue
    }

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val expanded = expandFillers(tokens)
        val out = ArrayList<Token>()
        val gramSize = CircularSequence(outputUnigrams, minShingleSize, maxShingleSize)
        val gramBuilder = StringBuilder()

        var windowStart = 0
        var noShingleOutput = true
        var isOutputHere = false
        var outPosition = -1
        var firstIteration = true

        while (true) {
            var builtGramSize = 0
            val curWindowSize = expanded.size - windowStart
            if (firstIteration || gramSize.atMinValue() || curWindowSize < gramSize.value) {
                if (!firstIteration) {
                    windowStart++
                }
                firstIteration = false
                if (windowStart >= expanded.size) break

                val remaining = expanded.size - windowStart
                if (outputUnigramsIfNoShingles &&
                    noShingleOutput &&
                    gramSize.minValue > 1 &&
                    remaining < minShingleSize
                ) {
                    gramSize.minValue = 1
                }
                gramSize.reset()
                isOutputHere = false
                gramBuilder.clear()
            } else {
                builtGramSize = gramSize.previousValue
            }

            val remaining = expanded.size - windowStart
            if (remaining >= gramSize.value) {
                var isAllFiller = true
                var lastToken: WindowToken? = null
                var gramNum = 1
                var idx = windowStart
                while (idx < expanded.size && builtGramSize < gramSize.value) {
                    val wt = expanded[idx++]
                    lastToken = wt
                    if (builtGramSize < gramNum) {
                        if (builtGramSize > 0) {
                            gramBuilder.append(tokenSeparator)
                        }
                        gramBuilder.append(wt.term)
                        builtGramSize++
                    }
                    if (isAllFiller && wt.isFiller) {
                        if (gramNum == gramSize.value) {
                            gramSize.advance()
                        }
                    } else {
                        isAllFiller = false
                    }
                    gramNum++
                }

                if (!isAllFiller && builtGramSize == gramSize.value) {
                    val firstTok = expanded[windowStart]
                    val posInc = if (isOutputHere) 0 else 1
                    outPosition += posInc
                    if (gramSize.value > 1) {
                        noShingleOutput = false
                    }
                    val posLen = if (outputUnigrams) {
                        builtGramSize
                    } else {
                        maxOf(1, (builtGramSize - minShingleSize) + 1)
                    }
                    out.add(
                        Token(
                            term = gramBuilder.toString(),
                            position = outPosition,
                            startOffset = firstTok.startOffset,
                            endOffset = lastToken!!.endOffset,
                            positionLength = posLen,
                        ),
                    )
                    isOutputHere = true
                    gramSize.advance()
                    continue
                }
            }

            // No token emitted at this gramSize.
            if (remaining < gramSize.value) {
                if (gramSize.atMinValue()) {
                    // Fewer than minValue tokens remain, so no further unigrams/shingles can start here.
                    break
                }
                // Reached end-of-input mid-shingle; wrap back to minValue so next iteration shifts windowStart.
                gramSize.reset()
            } else if (!gramSize.atMinValue()) {
                // Keep advancing from previous built gram size (when all tokens so far were fillers).
                continue
            } else {
                break
            }
        }
        return out
    }

    private fun expandFillers(tokens: List<Token>): List<WindowToken> {
        val out = ArrayList<WindowToken>(tokens.size)
        var prevPos = -1
        for (tok in tokens) {
            val posInc = tok.position - prevPos
            prevPos = tok.position
            if (posInc > 1) {
                val fillers = minOf(posInc - 1, maxShingleSize - 1)
                repeat(fillers) {
                    out.add(
                        WindowToken(
                            term = fillerToken,
                            startOffset = tok.startOffset,
                            endOffset = tok.startOffset,
                            isFiller = true,
                        ),
                    )
                }
            }
            out.add(
                WindowToken(
                    term = tok.term,
                    startOffset = tok.startOffset,
                    endOffset = tok.endOffset,
                    isFiller = false,
                ),
            )
        }
        return out
    }

    public companion object {
        /** Default filler term inserted for position gaps (`posInc > 1`). */
        public const val DEFAULT_FILLER_TOKEN: String = "_"

        /** Default maximum shingle size. */
        public const val DEFAULT_MAX_SHINGLE_SIZE: Int = 2

        /** Default minimum shingle size. */
        public const val DEFAULT_MIN_SHINGLE_SIZE: Int = 2

        /** Default separator inserted between terms in a shingle. */
        public const val DEFAULT_TOKEN_SEPARATOR: String = " "

        /** Default token type string for emitted shingles (`"shingle"`). */
        public const val DEFAULT_TOKEN_TYPE: String = "shingle"
    }
}
