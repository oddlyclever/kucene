package com.oddlyclever.kucene.analysis.icu

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.CharFilter
import com.oddlyclever.kucene.analysis.CharFilterFactory
import com.oddlyclever.kucene.analysis.FilteredText
import com.oddlyclever.kucene.analysis.OffsetCorrectionBuilder
import com.oddlyclever.kucene.analysis.TokenFilter
import com.oddlyclever.kucene.analysis.TokenFilterFactory

/**
 * Normalizes each token's term with [normalizer], like Lucene's `ICUNormalizer2Filter`; positions and offsets are
 * unchanged. The default is NFKC_Casefold, ICU's `nfkc_cf` in compose mode.
 */
public open class ICUNormalizer2Filter(private val normalizer: Normalizer2 = Normalizer2.NFKC_CASEFOLD) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (normalizer.spanQuickCheckYes(token.term) == token.term.length) token else token.copy(term = normalizer.normalize(token.term))
    }
}

/**
 * Folds each token's term with Lucene's UTR #30 search folding (case folding, diacritic removal, width and digit
 * folding and more), like Lucene's `ICUFoldingFilter`.
 */
public class ICUFoldingFilter(normalizer: Normalizer2 = Normalizer2.UTR30) : ICUNormalizer2Filter(normalizer)

/**
 * Normalizes text before tokenization and records offset corrections, like Lucene's `ICUNormalizer2CharFilter`. The
 * text is read in buffers of [bufferSize] chars as Lucene's filter reads its `Reader` (128 by default), and is cut at
 * the same normalization boundaries, so corrected offsets match Lucene's.
 */
public class ICUNormalizer2CharFilter(
    private val normalizer: Normalizer2 = Normalizer2.NFKC_CASEFOLD,
    private val bufferSize: Int = 128,
) : CharFilter {
    init {
        require(bufferSize >= 2) { "numChars must be >= 2 and <= the buffer size" }
    }

    override fun filter(input: String): FilteredText = Run(input).filter()

    private inner class Run(private val source: String) {
        private var sourcePos = 0
        private var pendingHighSurrogate: Char? = null
        private val inputBuffer = StringBuilder()
        private val resultBuffer = StringBuilder()
        private val output = StringBuilder()
        private val corrections = OffsetCorrectionBuilder()
        private var inputFinished = false
        private var afterQuickCheckYes = false
        private var checkedInputBoundary = 0
        private var charCount = 0

        fun filter(): FilteredText {
            while (!inputFinished || inputBuffer.isNotEmpty() || resultBuffer.isNotEmpty()) {
                if (resultBuffer.isNotEmpty()) {
                    drainResult()
                    continue
                }
                if (readAndNormalizeFromInput() > 0) {
                    drainResult()
                    continue
                }
                readInputToBuffer()
            }
            return FilteredText(output.toString()) { corrections.correct(it) }
        }

        private fun drainResult() {
            output.append(resultBuffer)
            resultBuffer.setLength(0)
        }

        /** Lucene's `CharacterUtils.fill`: a full buffer never ends with a high surrogate, which waits for the next. */
        private fun readInputToBuffer() {
            val chunk = StringBuilder(bufferSize)
            pendingHighSurrogate?.let {
                chunk.append(it)
                pendingHighSurrogate = null
            }
            val take = minOf(bufferSize - chunk.length, source.length - sourcePos)
            chunk.append(source, sourcePos, sourcePos + take)
            sourcePos += take
            if (chunk.length < bufferSize) {
                inputFinished = true
            } else if (chunk[chunk.length - 1].isHighSurrogate()) {
                pendingHighSurrogate = chunk[chunk.length - 1]
                chunk.setLength(chunk.length - 1)
            }
            inputBuffer.append(chunk)
            checkedInputBoundary = maxOf(checkedInputBoundary - 1, 0)
        }

        private fun readAndNormalizeFromInput(): Int {
            if (inputBuffer.isEmpty()) {
                afterQuickCheckYes = false
                return 0
            }
            if (!afterQuickCheckYes) {
                val resLen = readFromInputWhileSpanQuickCheckYes()
                if (resLen > 0) return resLen
            }
            val resLen = readFromIoNormalizeUptoBoundary()
            if (resLen > 0) afterQuickCheckYes = false
            return resLen
        }

        private fun readFromInputWhileSpanQuickCheckYes(): Int {
            afterQuickCheckYes = true
            var end = normalizer.spanQuickCheckYes(inputBuffer)
            if (end > 0) {
                if (end == inputBuffer.length) {
                    var cp = Normalizer2.codePointBefore(inputBuffer, end)
                    if (!normalizer.hasBoundaryAfter(cp)) {
                        afterQuickCheckYes = false
                        end -= Normalizer2.charCount(cp)
                        while (end > 0 && !normalizer.hasBoundaryBefore(cp)) {
                            cp = Normalizer2.codePointBefore(inputBuffer, end)
                            end -= Normalizer2.charCount(cp)
                        }
                        if (end == 0) return 0
                    }
                }
                resultBuffer.append(inputBuffer, 0, end)
                inputBuffer.deleteRange(0, end)
                checkedInputBoundary = maxOf(checkedInputBoundary - end, 0)
                charCount += end
            }
            return end
        }

        private fun readFromIoNormalizeUptoBoundary(): Int {
            if (inputBuffer.isEmpty()) return 0
            var foundBoundary = false
            val bufLen = inputBuffer.length
            while (checkedInputBoundary <= bufLen - 1) {
                checkedInputBoundary += Normalizer2.charCount(Normalizer2.codePointAt(inputBuffer, checkedInputBoundary))
                if (checkedInputBoundary < bufLen && normalizer.hasBoundaryBefore(Normalizer2.codePointAt(inputBuffer, checkedInputBoundary))) {
                    foundBoundary = true
                    break
                }
            }
            if (!foundBoundary && checkedInputBoundary >= bufLen && inputFinished) {
                foundBoundary = true
                checkedInputBoundary = bufLen
            }
            if (!foundBoundary) return 0
            return normalizeInputUpto(checkedInputBoundary)
        }

        private fun normalizeInputUpto(length: Int): Int {
            val normalized = normalizer.normalize(inputBuffer.substring(0, length))
            resultBuffer.append(normalized)
            inputBuffer.deleteRange(0, length)
            checkedInputBoundary = maxOf(checkedInputBoundary - length, 0)
            recordOffsetDiff(length, normalized.length)
            return normalized.length
        }

        private fun recordOffsetDiff(inputLength: Int, outputLength: Int) {
            if (inputLength == outputLength) {
                charCount += outputLength
                return
            }
            val diff = inputLength - outputLength
            val cumuDiff = corrections.lastCumulativeDiff()
            if (diff < 0) {
                for (i in 1..-diff) corrections.addOffCorrectMap(charCount + i, cumuDiff - i)
            } else {
                corrections.addOffCorrectMap(charCount + outputLength, cumuDiff + diff)
            }
            charCount += outputLength
        }
    }
}

/** Reads Lucene's `form`, `mode` and `filter` arguments into a [Normalizer2]. */
private fun configuredNormalizer(form: String, mode: String, filter: String?): Normalizer2 {
    require(mode == "compose" || mode == "decompose") { "Configuration Error: 'mode' value must be one of [compose, decompose], got '$mode'" }
    val normalizer = Normalizer2.getInstance(form, if (mode == "compose") Normalizer2.Mode.Compose else Normalizer2.Mode.Decompose)
    return withFilter(normalizer, filter)
}

private fun withFilter(normalizer: Normalizer2, filter: String?): Normalizer2 {
    if (filter == null) return normalizer
    val set = UnicodeSet(filter)
    return if (set.isEmpty()) normalizer else FilteredNormalizer2(normalizer, set)
}

/**
 * Factory for [ICUNormalizer2Filter] (`"icuNormalizer2"`), like Lucene's `ICUNormalizer2FilterFactory`: `form`
 * (`nfc`, `nfkc`, `nfkc_cf` or `nfkc_scf`; default `nfkc_cf`), `mode` (`compose` or `decompose`) and an optional
 * `filter` [UnicodeSet] limiting which characters are normalized.
 *
 * @throws IllegalArgumentException for an unknown form, mode or argument, or a filter pattern [UnicodeSet] refuses.
 */
public class ICUNormalizer2FilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    private val normalizer: Normalizer2 = configuredNormalizer(get("form", "nfkc_cf")!!, get("mode", "compose")!!, get("filter"))

    init {
        ensureNoUnknownArgs()
    }

    override fun create(): TokenFilter = ICUNormalizer2Filter(normalizer)

    override fun normalize(): TokenFilter = create()

    public companion object {
        /** SPI name, as Lucene's `ICUNormalizer2FilterFactory.NAME`. */
        public const val NAME: String = "icuNormalizer2"
    }
}

/**
 * Factory for [ICUFoldingFilter] (`"icuFolding"`), like Lucene's `ICUFoldingFilterFactory`, with an optional
 * `filter` [UnicodeSet] limiting which characters are folded.
 *
 * @throws IllegalArgumentException for an unknown argument or a filter pattern [UnicodeSet] refuses.
 */
public class ICUFoldingFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    private val normalizer: Normalizer2 = withFilter(Normalizer2.UTR30, get("filter"))

    init {
        ensureNoUnknownArgs()
    }

    override fun create(): TokenFilter = ICUFoldingFilter(normalizer)

    override fun normalize(): TokenFilter = create()

    public companion object {
        /** SPI name, as Lucene's `ICUFoldingFilterFactory.NAME`. */
        public const val NAME: String = "icuFolding"
    }
}

/**
 * Factory for [ICUNormalizer2CharFilter] (`"icuNormalizer2"`), like Lucene's `ICUNormalizer2CharFilterFactory`, with
 * the same `form`, `mode` and `filter` arguments as [ICUNormalizer2FilterFactory].
 *
 * @throws IllegalArgumentException for an unknown form, mode or argument, or a filter pattern [UnicodeSet] refuses.
 */
public class ICUNormalizer2CharFilterFactory(args: Map<String, String> = emptyMap()) : CharFilterFactory(args) {
    private val normalizer: Normalizer2 = configuredNormalizer(get("form", "nfkc_cf")!!, get("mode", "compose")!!, get("filter"))

    init {
        ensureNoUnknownArgs()
    }

    override fun create(): CharFilter = ICUNormalizer2CharFilter(normalizer)

    override fun normalize(): CharFilter = create()

    public companion object {
        /** SPI name, as Lucene's `ICUNormalizer2CharFilterFactory.NAME`. */
        public const val NAME: String = "icuNormalizer2"
    }
}
