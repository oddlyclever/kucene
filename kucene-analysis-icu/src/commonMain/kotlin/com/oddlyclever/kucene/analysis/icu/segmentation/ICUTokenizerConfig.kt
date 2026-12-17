package com.oddlyclever.kucene.analysis.icu.segmentation

import com.oddlyclever.kucene.analysis.StandardTokenizer
import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript

/**
 * Tailors per-script segmentation rules and token type classification for [ICUTokenizer], matching
 * Apache Lucene's `org.apache.lucene.analysis.icu.segmentation.ICUTokenizerConfig`.
 */
public abstract class ICUTokenizerConfig {
    /** Returns a [RuleBasedBreakIterator] capable of processing text in [script]. */
    public abstract fun getBreakIterator(script: Int): RuleBasedBreakIterator

    /** Returns the token type label for [script] and break iterator [ruleStatus]. */
    public abstract fun getType(script: Int, ruleStatus: Int): String

    /**
     * Returns `true` if Han, Hiragana, and Katakana script runs should be merged under
     * [UScript.JAPANESE].
     */
    public abstract fun combineCJ(): Boolean

    public companion object {
        /** Rule status emitted for detected emoji characters and sequences (`299`). */
        public const val EMOJI_SEQUENCE_STATUS: Int = 299
    }
}

/**
 * Default [ICUTokenizerConfig] implementing UAX #29 default word boundaries (`Default.rbbi` rules)
 * and Myanmar syllable segmentation (`MyanmarSyllable.rbbi` when [myanmarAsWords] is `false`),
 * matching Apache Lucene's `DefaultICUTokenizerConfig(true, true)` defaults.
 *
 * When a script run requires an ICU dictionary break engine (Thai, Lao, Khmer, Myanmar words when
 * [myanmarAsWords] is `true`, or Han/Kana when [cjkAsWords] is `true`) and dictionary matching is
 * unavailable, [UnsupportedOperationException] is thrown naming the script instead of emitting
 * mismatched tokens.
 */
public open class DefaultICUTokenizerConfig(
    private val cjkAsWords: Boolean = true,
    private val myanmarAsWords: Boolean = true,
) : ICUTokenizerConfig() {
    override fun combineCJ(): Boolean = cjkAsWords

    override fun getBreakIterator(script: Int): RuleBasedBreakIterator = when (script) {
        UScript.MYANMAR -> if (myanmarAsWords) DefaultWordBreakIterator(cjkWords = false) else MyanmarSyllableBreakIterator()
        UScript.JAPANESE -> DefaultWordBreakIterator(cjkWords = true)
        else -> DefaultWordBreakIterator(cjkWords = false)
    }

    override fun getType(script: Int, ruleStatus: Int): String = when (ruleStatus) {
        RuleBasedBreakIterator.WORD_IDEO -> WORD_IDEO
        RuleBasedBreakIterator.WORD_KANA -> if (script == UScript.HIRAGANA) WORD_HIRAGANA else WORD_KATAKANA
        RuleBasedBreakIterator.WORD_LETTER -> if (script == UScript.HANGUL) WORD_HANGUL else WORD_LETTER
        RuleBasedBreakIterator.WORD_NUMBER -> WORD_NUMBER
        EMOJI_SEQUENCE_STATUS -> WORD_EMOJI
        else -> "<OTHER>"
    }

    public companion object {
        /** Token type for words containing ideographic characters (`<IDEOGRAPHIC>`). */
        public val WORD_IDEO: String = StandardTokenizer.TOKEN_TYPES[StandardTokenizer.IDEOGRAPHIC]

        /** Token type for words containing Japanese Hiragana (`<HIRAGANA>`). */
        public val WORD_HIRAGANA: String = StandardTokenizer.TOKEN_TYPES[StandardTokenizer.HIRAGANA]

        /** Token type for words containing Japanese Katakana (`<KATAKANA>`). */
        public val WORD_KATAKANA: String = StandardTokenizer.TOKEN_TYPES[StandardTokenizer.KATAKANA]

        /** Token type for words containing Korean Hangul (`<HANGUL>`). */
        public val WORD_HANGUL: String = StandardTokenizer.TOKEN_TYPES[StandardTokenizer.HANGUL]

        /** Token type for words containing letters (`<ALPHANUM>`). */
        public val WORD_LETTER: String = StandardTokenizer.TOKEN_TYPES[StandardTokenizer.ALPHANUM]

        /** Token type for words that appear to be numbers (`<NUM>`). */
        public val WORD_NUMBER: String = StandardTokenizer.TOKEN_TYPES[StandardTokenizer.NUM]

        /** Token type for emoji characters and sequences (`<EMOJI>`). */
        public val WORD_EMOJI: String = StandardTokenizer.TOKEN_TYPES[StandardTokenizer.EMOJI]
    }
}
