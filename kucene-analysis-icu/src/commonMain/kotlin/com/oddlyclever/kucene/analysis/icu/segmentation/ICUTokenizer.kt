package com.oddlyclever.kucene.analysis.icu.segmentation

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Attribute
import com.oddlyclever.kucene.AttributeFactory
import com.oddlyclever.kucene.AttributeImpl
import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.OffsetAttribute
import com.oddlyclever.kucene.PositionIncrementAttribute
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.TokenStream
import com.oddlyclever.kucene.Tokenizer
import com.oddlyclever.kucene.TypeAttribute
import com.oddlyclever.kucene.analysis.icu.tokenattributes.ScriptAttribute
import com.oddlyclever.kucene.analysis.icu.tokenattributes.ScriptAttributeImpl
import kotlin.reflect.KClass

/**
 * Breaks text into words across UTR #24 script boundaries using [ICUTokenizerConfig] rules, matching
 * Apache Lucene's `org.apache.lucene.analysis.icu.segmentation.ICUTokenizer`.
 *
 * Uses [DefaultICUTokenizerConfig] with `cjkAsWords = true` and `myanmarAsWords = true` by default,
 * matching Lucene's defaults. When no dictionary matcher is available for Thai, Lao, Khmer, Burmese
 * words (`myanmarAsWords = true`), or Han/Kana words (`cjkAsWords = true`), an
 * [UnsupportedOperationException] naming the script is thrown rather than emitting different tokens.
 */
public class ICUTokenizer : Tokenizer, Analyzer {
    private val buffer = CharArray(IOBUFFER)
    private var length: Int = 0
    private var usableLength: Int = 0
    private var offset: Int = 0
    private var readCursor: Int = 0

    private val config: ICUTokenizerConfig
    private val breaker: CompositeBreakIterator

    private val offsetAtt: OffsetAttribute = addAttribute(OffsetAttribute::class)
    private val termAtt: CharTermAttribute = addAttribute(CharTermAttribute::class)
    private val typeAtt: TypeAttribute = addAttribute(TypeAttribute::class)
    private val scriptAtt: ScriptAttribute = addAttribute(ScriptAttribute::class)
    private val posIncAtt: PositionIncrementAttribute = addAttribute(PositionIncrementAttribute::class)

    /** Creates an [ICUTokenizer] matching Lucene's `DefaultICUTokenizerConfig(true, true)` defaults. */
    public constructor() : this(DefaultICUTokenizerConfig(cjkAsWords = true, myanmarAsWords = true))

    /** Creates an [ICUTokenizer] configured with [config] and default attributes. */
    public constructor(config: ICUTokenizerConfig) : this(TokenStream.DEFAULT_TOKEN_ATTRIBUTE_FACTORY, config)

    /** Creates an [ICUTokenizer] using the supplied [factory] and [config]. */
    public constructor(
        factory: AttributeFactory,
        config: ICUTokenizerConfig,
    ) : super(withScriptFallback(factory)) {
        this.config = config
        this.breaker = CompositeBreakIterator(config)
    }

    override fun incrementToken(): Boolean {
        clearAttributes()
        if (length == 0) refill()
        while (!incrementTokenBuffer()) {
            refill()
            if (length <= 0) return false
        }
        return true
    }

    override fun reset() {
        super.reset()
        breaker.setText(buffer, 0, 0)
        length = 0
        usableLength = 0
        offset = 0
        readCursor = 0
    }

    override fun end() {
        super.end()
        val finalOffset = if (length < 0) offset else offset + length
        offsetAtt.setOffset(correctOffset(finalOffset), correctOffset(finalOffset))
    }

    override fun tokenize(fieldName: String, text: String): List<Token> {
        setReader(text)
        return drainToTokens()
    }

    private fun findSafeEnd(): Int {
        for (i in length - 1 downTo 0) {
            if (SegmentationData.isIcuWhitespace(buffer[i].code)) {
                return i + 1
            }
        }
        return -1
    }

    private fun refill() {
        offset += usableLength
        val leftover = length - usableLength
        if (leftover > 0) {
            buffer.copyInto(buffer, destinationOffset = 0, startIndex = usableLength, endIndex = length)
        }
        val requested = buffer.size - leftover
        val available = (input.length - readCursor).coerceAtLeast(0)
        val returned = minOf(requested, available)
        for (i in 0 until returned) {
            buffer[leftover + i] = input[readCursor + i]
        }
        readCursor += returned
        length = returned + leftover
        if (returned < requested) {
            usableLength = length
        } else {
            usableLength = findSafeEnd()
            if (usableLength < 0) {
                usableLength = length
            }
        }
        breaker.setText(buffer, 0, maxOf(0, usableLength))
    }

    private fun incrementTokenBuffer(): Boolean {
        var start = breaker.current()
        if (start == RuleBasedBreakIterator.DONE) return false

        var end = breaker.next()
        while (end != RuleBasedBreakIterator.DONE && breaker.getRuleStatus() == RuleBasedBreakIterator.WORD_NONE) {
            start = end
            end = breaker.next()
        }
        if (end == RuleBasedBreakIterator.DONE) return false

        termAtt.copyBuffer(buffer, start, end - start)
        offsetAtt.setOffset(correctOffset(offset + start), correctOffset(offset + end))
        typeAtt.setType(config.getType(breaker.getScriptCode(), breaker.getRuleStatus()))
        scriptAtt.setCode(breaker.getScriptCode())
        posIncAtt.setPositionIncrement(1)
        return true
    }

    private companion object {
        const val IOBUFFER: Int = 4096

        fun withScriptFallback(delegate: AttributeFactory): AttributeFactory =
            object : AttributeFactory() {
                override fun createAttributeInstance(attClass: KClass<out Attribute>): AttributeImpl =
                    if (attClass == ScriptAttribute::class) {
                        try {
                            delegate.createAttributeInstance(attClass)
                        } catch (_: IllegalArgumentException) {
                            ScriptAttributeImpl()
                        }
                    } else {
                        delegate.createAttributeInstance(attClass)
                    }
            }
    }
}
