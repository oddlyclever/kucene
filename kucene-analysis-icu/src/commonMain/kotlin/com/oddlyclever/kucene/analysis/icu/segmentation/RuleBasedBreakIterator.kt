package com.oddlyclever.kucene.analysis.icu.segmentation

import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionaries
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_ALETTER_PLUS
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_CR
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_DOUBLE_QUOTE
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_EXTEND
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_EXTENDED_PICT
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_EXTENDNUMLET
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_FORMAT
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_HANGUL_SYLLABLE
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_HEBREW_LETTER
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_HIRAGANA
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_IDEOGRAPHIC
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_KATAKANA
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_LF
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_MIDLETTER
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_MIDNUM
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_MIDNUMLET
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_NEWLINE
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_NUMERIC
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_REGIONAL_INDICATOR
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_SINGLE_QUOTE
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_WSEGSPACE
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_WB_ZWJ
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_MY_ASAT
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_MY_CONS
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_MY_EXTEND
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_MY_VIRAMA
import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData.MASK_MY_WORDJOIN
import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript

internal fun utf16CodePointAt(text: CharArray, index: Int, limit: Int): Int {
    val c1 = text[index]
    if (c1.isHighSurrogate() && index + 1 < limit) {
        val c2 = text[index + 1]
        if (c2.isLowSurrogate()) {
            return 0x10000 + ((c1.code - 0xD800) shl 10) + (c2.code - 0xDC00)
        }
    }
    return c1.code
}

internal fun utf16CharCount(cp: Int): Int = if (cp >= 0x10000) 2 else 1

/**
 * Pure-Kotlin boundary iterator abstraction corresponding to ICU's `RuleBasedBreakIterator`, used
 * by [ICUTokenizerConfig] to segment script runs into tokens and report word-rule status tags.
 */
public abstract class RuleBasedBreakIterator {
    /** Points this iterator at the slice `[start, start + length)` of [text], resetting position to `0`. */
    public abstract fun setText(text: CharArray, start: Int, length: Int)

    /** Points this iterator at [text], resetting position to `0`. */
    public open fun setText(text: String) {
        val chars = text.toCharArray()
        setText(chars, 0, chars.size)
    }

    /** Returns the current relative character boundary offset, or [DONE] if exhausted. */
    public abstract fun current(): Int

    /** Advances to the next boundary offset relative to slice start, returning [DONE] at end-of-slice. */
    public abstract fun next(): Int

    /** Returns the rule status code for the most recently crossed boundary interval. */
    public abstract fun getRuleStatus(): Int

    /** Returns an independent copy of this break iterator with its own iteration cursor. */
    public abstract fun clone(): RuleBasedBreakIterator

    public companion object {
        /** Sentinel returned by [next] and [current] after iteration reaches end-of-text. */
        public const val DONE: Int = -1

        /** Rule status for non-word characters (whitespace, punctuation, unmatched symbols). */
        public const val WORD_NONE: Int = 0

        /** Rule status for numeric tokens (`{100}`). */
        public const val WORD_NUMBER: Int = 100

        /** Rule status for alphabetic/alphanumeric tokens (`{200}`). */
        public const val WORD_LETTER: Int = 200

        /** Rule status for Hiragana/Katakana tokens (`{300}`). */
        public const val WORD_KANA: Int = 300

        /** Rule status for ideographic tokens (`{400}`). */
        public const val WORD_IDEO: Int = 400

        /**
         * Compiles ICU `RuleBasedBreakIterator` rules ([rules]) into a [RuleBasedBreakIterator].
         *
         * Supports `!!chain;`, `!!quoted_literals_only;`, `!!lookAheadHardBreak;`, `!!forward;`
         * rules, `$var` definitions, `^` non-chaining anchors, `UnicodeSet` expressions (including
         * UCD 16.0.0 properties), `{status}` tags, and lookahead `/`. `\N{...}` character-name
         * escapes require `ICUTransliterationRules.install()` from `kucene-analysis-icu-translit`.
         */
        public fun fromRules(rules: String): RuleBasedBreakIterator = RBBIRuleCompiler.compile(rules)

        /** Compiles ICU `RuleBasedBreakIterator` rules ([rules]), matching `RuleBasedBreakIterator(rules)`. */
        public operator fun invoke(rules: String): RuleBasedBreakIterator = fromRules(rules)
    }
}

/**
 * Pure-Kotlin implementation of Apache Lucene's `Default.rbbi` (when [cjkWords] is `false`) and
 * ICU's `BreakIterator.getWordInstance(ULocale.ROOT)` (when [cjkWords] is `true`), including
 * dictionary handoff via [ICUDictionaries].
 */
internal class DefaultWordBreakIterator(
    private val cjkWords: Boolean = false,
) : RuleBasedBreakIterator() {
    private var text: CharArray = CharArray(0)
    private var start: Int = 0
    private var limit: Int = 0
    private var cur: Int = 0
    private var status: Int = WORD_NONE

    private val dictBreaks = DictionaryBreakEngine.DequeI()
    private var dictPos: Int = -1
    private var dictStatus: Int = WORD_NONE

    override fun setText(text: CharArray, start: Int, length: Int) {
        this.text = text
        this.start = start
        this.limit = start + length
        this.cur = start
        this.status = WORD_NONE
        this.dictBreaks.removeAllElements()
        this.dictPos = -1
        this.dictStatus = WORD_NONE
    }

    override fun current(): Int = if (cur == DONE) DONE else cur - start

    override fun getRuleStatus(): Int = status

    override fun clone(): RuleBasedBreakIterator = DefaultWordBreakIterator(cjkWords)

    override fun next(): Int {
        if (dictPos in 0 until dictBreaks.size) {
            val rel = dictBreaks.elementAt(dictPos++)
            cur = start + rel
            status = dictStatus
            if (dictPos >= dictBreaks.size) {
                dictBreaks.removeAllElements()
                dictPos = -1
            }
            return rel
        }
        if (cur == DONE || cur >= limit) {
            cur = DONE
            return DONE
        }
        val spanStart = cur - start
        val spanEnd = nextRuleBoundary()
        val tokStatus = status
        if (spanEnd > spanStart && (spanEnd - spanStart > 1 || cjkWords)) {
            if (DictionaryBreakHelper.tryPopulateDictionary(text, start, limit, spanStart, spanEnd, cjkWords, dictBreaks)) {
                val firstBreak = dictBreaks.elementAt(1)
                cur = start + firstBreak
                status = tokStatus
                dictStatus = tokStatus
                dictPos = 2
                if (dictPos >= dictBreaks.size) {
                    dictBreaks.removeAllElements()
                    dictPos = -1
                }
                return firstBreak
            }
        }
        cur = start + spanEnd
        status = tokStatus
        return spanEnd
    }

    private fun nextRuleBoundary(): Int {
        var p = cur
        val cp0 = utf16CodePointAt(text, p, limit)
        val m0 = SegmentationData.props(cp0)
        p += utf16CharCount(cp0)

        // Rules 3 & CR/LF/Newline: single line break, or CR+LF pair
        if ((m0 and MASK_CR_LF_NL) != 0) {
            if ((m0 and MASK_WB_CR) != 0 && p < limit) {
                val cp1 = utf16CodePointAt(text, p, limit)
                if ((SegmentationData.props(cp1) and MASK_WB_LF) != 0) {
                    p += utf16CharCount(cp1)
                }
            }
            cur = p
            status = WORD_NONE
            return cur - start
        }

        // Leading Extend/Format/ZWJ: `^$ExFm+` (status 0) unless a higher base rule (e.g. `$Ideographic $ExFm*`) matches
        var curStatus = baseStatusNoExFm(m0)
        val sawExFm = (m0 and MASK_EXFM) != 0
        var lastWasZwj = (m0 and MASK_WB_ZWJ) != 0
        var riState = if ((m0 and MASK_WB_REGIONAL_INDICATOR) != 0) 1 else 0
        var activeCp = cp0
        var activeMask = m0
        var endedOnRuleJoinStatus = curStatus

        if (sawExFm && curStatus == WORD_NONE) {
            var exFmStatus = WORD_NONE
            while (p < limit) {
                val cp = utf16CodePointAt(text, p, limit)
                val m = SegmentationData.props(cp)
                if ((m and MASK_EXFM) == 0) break
                lastWasZwj = (m and MASK_WB_ZWJ) != 0
                exFmStatus = maxStatus(exFmStatus, baseStatusWithExFm(m))
                p += utf16CharCount(cp)
            }
            // If trailing ExFm ended with ZWJ and next char is Extended_Pictographic, Rule 3c chains
            if (lastWasZwj && p < limit) {
                val nextCp = utf16CodePointAt(text, p, limit)
                val nextM = SegmentationData.props(nextCp)
                if ((nextM and MASK_WB_EXTENDED_PICT) != 0) {
                    p += utf16CharCount(nextCp)
                    activeCp = nextCp
                    activeMask = nextM
                    lastWasZwj = false
                    endedOnRuleJoinStatus = baseStatusNoExFm(nextM)
                } else {
                    cur = p
                    status = exFmStatus
                    return cur - start
                }
            } else {
                cur = p
                status = exFmStatus
                return cur - start
            }
        }

        // Main chaining loop starting from an active base character at or ending before p
        while (true) {
            // Attach trailing ExFm* to the current base
            var hadExFmAfterBase = false
            var exFmStatus = WORD_NONE
            while (p < limit) {
                val cp = utf16CodePointAt(text, p, limit)
                val m = SegmentationData.props(cp)
                if ((m and MASK_EXFM) == 0) break
                hadExFmAfterBase = true
                lastWasZwj = (m and MASK_WB_ZWJ) != 0
                exFmStatus = maxStatus(exFmStatus, baseStatusWithExFm(m))
                p += utf16CharCount(cp)
            }
            curStatus = if (hadExFmAfterBase) {
                maxStatus(baseStatusWithExFm(activeMask), exFmStatus)
            } else {
                endedOnRuleJoinStatus
            }
            if (p >= limit) break

            val nextCp = utf16CodePointAt(text, p, limit)
            val nextLen = utf16CharCount(nextCp)
            val nextM = SegmentationData.props(nextCp)

            // No ExFm before newline/CR/LF anyway; line breaks never chain in
            if ((nextM and MASK_CR_LF_NL) != 0) break

            // Rule 3c: `$ZWJ $Extended_Pict` (chaining from trailing ZWJ)
            if (lastWasZwj && (nextM and MASK_WB_EXTENDED_PICT) != 0) {
                p += nextLen
                activeCp = nextCp
                activeMask = nextM
                lastWasZwj = false
                endedOnRuleJoinStatus = baseStatusNoExFm(nextM)
                riState = 0
                continue
            }

            // Rules 15-17: `^$Regional_Indicator $ExFm* $Regional_Indicator` (pairs only)
            if (riState == 1 && (nextM and MASK_WB_REGIONAL_INDICATOR) != 0) {
                p += nextLen
                activeCp = nextCp
                activeMask = nextM
                lastWasZwj = false
                riState = 2
                endedOnRuleJoinStatus = baseStatusNoExFm(nextM)
                continue
            }

            // Rule 3d: `$WSegSpace $WSegSpace` (only directly adjacent, no intervening ExFm)
            if (!hadExFmAfterBase &&
                (activeMask and MASK_WB_WSEGSPACE) != 0 &&
                (nextM and MASK_WB_WSEGSPACE) != 0
            ) {
                p += nextLen
                activeCp = nextCp
                activeMask = nextM
                lastWasZwj = false
                riState = 0
                endedOnRuleJoinStatus = baseStatusNoExFm(nextM)
                continue
            }

            // Hangul syllable chaining: `$HangulSyllable $HangulSyllable {200}` (no ExFm in between)
            if (!hadExFmAfterBase &&
                (activeMask and MASK_WB_HANGUL_SYLLABLE) != 0 &&
                (nextM and MASK_WB_HANGUL_SYLLABLE) != 0
            ) {
                p += nextLen
                activeCp = nextCp
                activeMask = nextM
                lastWasZwj = false
                riState = 0
                endedOnRuleJoinStatus = WORD_LETTER
                continue
            }

            // CJK chaining in word.brk (`cjkWords == true`): `$KanaKanji $KanaKanji {400}`
            if (cjkWords &&
                !hadExFmAfterBase &&
                isKanaKanji(activeCp, activeMask) &&
                isKanaKanji(nextCp, nextM)
            ) {
                p += nextLen
                activeCp = nextCp
                activeMask = nextM
                lastWasZwj = false
                riState = 0
                endedOnRuleJoinStatus = WORD_IDEO
                continue
            }

            val isActiveAlpha = (activeMask and (MASK_WB_ALETTER_PLUS or MASK_WB_HEBREW_LETTER)) != 0
            val isActiveHebrew = (activeMask and MASK_WB_HEBREW_LETTER) != 0
            val isActiveNum = (activeMask and MASK_WB_NUMERIC) != 0
            val isActiveKata = (activeMask and MASK_WB_KATAKANA) != 0
            val isActiveExtNumLet = (activeMask and MASK_WB_EXTENDNUMLET) != 0

            val isNextAlpha = (nextM and (MASK_WB_ALETTER_PLUS or MASK_WB_HEBREW_LETTER)) != 0
            val isNextHebrew = (nextM and MASK_WB_HEBREW_LETTER) != 0
            val isNextNum = (nextM and MASK_WB_NUMERIC) != 0
            val isNextKata = (nextM and MASK_WB_KATAKANA) != 0
            val isNextExtNumLet = (nextM and MASK_WB_EXTENDNUMLET) != 0

            // Direct joins: Rules 5, 8, 9, 10, 13, 13a, 13b
            var joined = false
            var joinStatus = WORD_NONE
            when {
                (isActiveAlpha && isNextAlpha) -> {
                    joined = true
                    joinStatus = baseStatusNoExFm(nextM)
                }
                (isActiveNum && isNextNum) -> {
                    joined = true
                    joinStatus = baseStatusNoExFm(nextM)
                }
                (isActiveAlpha && isNextNum) || (isActiveNum && isNextAlpha) -> {
                    joined = true
                    joinStatus = baseStatusNoExFm(nextM)
                }
                isActiveKata && isNextKata -> {
                    joined = true
                    joinStatus = maxStatus(kanaStatus(), baseStatusNoExFm(nextM))
                }
                (isActiveAlpha || isActiveNum || isActiveKata || isActiveExtNumLet) && isNextExtNumLet -> {
                    joined = true
                    joinStatus = when {
                        isActiveAlpha || isActiveExtNumLet -> WORD_LETTER
                        isActiveKata -> kanaStatus()
                        else -> WORD_NUMBER
                    }
                }
                isActiveExtNumLet && (isNextAlpha || isNextNum || isNextKata) -> {
                    joined = true
                    joinStatus = maxStatus(
                        when {
                            isNextAlpha -> WORD_LETTER
                            isNextKata -> kanaStatus()
                            else -> WORD_NUMBER
                        },
                        baseStatusNoExFm(nextM),
                    )
                }
            }
            if (joined) {
                p += nextLen
                activeCp = nextCp
                activeMask = nextM
                lastWasZwj = false
                riState = 0
                endedOnRuleJoinStatus = joinStatus
                continue
            }

            // Lookahead 2-step rules (6/7, 7a, 7b/7c, 11/12) across `nextBase` + `ExFm*` + `thirdBase`
            val afterNextExFm = skipExFm(p + nextLen)

            // Rules 6 & 7: (ALetterPlus | Hebrew) ExFm* (MidLetter | MidNumLet | Single_Quote) ExFm* (ALetterPlus | Hebrew)
            if (isActiveAlpha && (nextM and (MASK_WB_MIDLETTER or MASK_WB_MIDNUMLET or MASK_WB_SINGLE_QUOTE)) != 0) {
                if (afterNextExFm < limit) {
                    val thirdCp = utf16CodePointAt(text, afterNextExFm, limit)
                    val thirdM = SegmentationData.props(thirdCp)
                    if ((thirdM and (MASK_WB_ALETTER_PLUS or MASK_WB_HEBREW_LETTER)) != 0) {
                        p = afterNextExFm + utf16CharCount(thirdCp)
                        activeCp = thirdCp
                        activeMask = thirdM
                        lastWasZwj = false
                        riState = 0
                        endedOnRuleJoinStatus = maxStatus(WORD_LETTER, baseStatusNoExFm(thirdM))
                        continue
                    }
                }
            }

            // Rule 7b/7c: Hebrew_Letter ExFm* Double_Quote ExFm* Hebrew_Letter
            if (isActiveHebrew && (nextM and MASK_WB_DOUBLE_QUOTE) != 0 && afterNextExFm < limit) {
                val thirdCp = utf16CodePointAt(text, afterNextExFm, limit)
                val thirdM = SegmentationData.props(thirdCp)
                if ((thirdM and MASK_WB_HEBREW_LETTER) != 0) {
                    p = afterNextExFm + utf16CharCount(thirdCp)
                    activeCp = thirdCp
                    activeMask = thirdM
                    lastWasZwj = false
                    riState = 0
                    endedOnRuleJoinStatus = baseStatusNoExFm(thirdM)
                    continue
                }
            }

            // Rule 11/12: Numeric ExFm* (MidNum | MidNumLet | Single_Quote) ExFm* Numeric
            if (isActiveNum && (nextM and (MASK_WB_MIDNUM or MASK_WB_MIDNUMLET or MASK_WB_SINGLE_QUOTE)) != 0) {
                if (afterNextExFm < limit) {
                    val thirdCp = utf16CodePointAt(text, afterNextExFm, limit)
                    val thirdM = SegmentationData.props(thirdCp)
                    if ((thirdM and MASK_WB_NUMERIC) != 0) {
                        p = afterNextExFm + utf16CharCount(thirdCp)
                        activeCp = thirdCp
                        activeMask = thirdM
                        lastWasZwj = false
                        riState = 0
                        endedOnRuleJoinStatus = baseStatusNoExFm(thirdM)
                        continue
                    }
                }
            }

            // Rule 7a: Hebrew_Letter ExFm* Single_Quote {200}
            if (isActiveHebrew && (nextM and MASK_WB_SINGLE_QUOTE) != 0) {
                p += nextLen
                activeCp = nextCp
                activeMask = nextM
                lastWasZwj = false
                riState = 0
                endedOnRuleJoinStatus = WORD_LETTER
                continue
            }

            break
        }

        status = curStatus
        return p - start
    }

    private fun isKanaKanji(cp: Int, m: Int): Boolean =
        (m and (MASK_WB_HIRAGANA or MASK_WB_KATAKANA)) != 0 ||
            SegmentationData.getScript(cp) == UScript.HAN

    private fun skipExFm(pos: Int): Int {
        var p = pos
        while (p < limit) {
            val cp = utf16CodePointAt(text, p, limit)
            if ((SegmentationData.props(cp) and MASK_EXFM) == 0) break
            p += utf16CharCount(cp)
        }
        return p
    }

    private fun kanaStatus(): Int = if (cjkWords) WORD_IDEO else WORD_KANA

    private fun baseStatusWithExFm(m: Int): Int {
        var st = WORD_NONE
        if ((m and MASK_WB_NUMERIC) != 0) st = WORD_NUMBER
        if ((m and (MASK_WB_ALETTER_PLUS or MASK_WB_HEBREW_LETTER)) != 0) st = WORD_LETTER
        if ((m and (MASK_WB_KATAKANA or MASK_WB_HIRAGANA)) != 0) st = kanaStatus()
        if ((m and MASK_WB_IDEOGRAPHIC) != 0) st = WORD_IDEO
        return st
    }

    private fun baseStatusNoExFm(m: Int): Int {
        var st = baseStatusWithExFm(m)
        if (st < WORD_LETTER && (m and MASK_WB_HANGUL_SYLLABLE) != 0) st = WORD_LETTER
        return st
    }

    private fun maxStatus(a: Int, b: Int): Int = if (a >= b) a else b

    private companion object {
        const val MASK_CR_LF_NL: Int = MASK_WB_CR or MASK_WB_LF or MASK_WB_NEWLINE
        const val MASK_EXFM: Int = MASK_WB_EXTEND or MASK_WB_FORMAT or MASK_WB_ZWJ
    }
}

internal object DictionaryBreakHelper {
    fun tryPopulateDictionary(
        text: CharArray,
        start: Int,
        limit: Int,
        spanStart: Int,
        spanEnd: Int,
        cjkWords: Boolean,
        dictBreaks: DictionaryBreakEngine.DequeI,
    ): Boolean {
        var hasDictChar = false
        var checkPos = start + spanStart
        val absEnd = start + spanEnd
        while (checkPos < absEnd) {
            val cp = utf16CodePointAt(text, checkPos, absEnd)
            if (isAnyDictChar(cp)) {
                hasDictChar = true
                break
            }
            checkPos += utf16CharCount(cp)
        }
        if (!hasDictChar) return false

        dictBreaks.removeAllElements()
        val iter = CharArrayCharacterIterator(text, start, limit)
        iter.setIndex(spanStart)
        var foundBreakCount = 0

        while (true) {
            var current = iter.getIndex()
            var c = CharacterIteration.current32(iter)
            while (current < spanEnd && c != CharacterIteration.DONE32 && !isAnyDictChar(c)) {
                CharacterIteration.next32(iter)
                current = iter.getIndex()
                c = CharacterIteration.current32(iter)
            }
            if (current >= spanEnd || c == CharacterIteration.DONE32) break

            val engine = resolveBreakEngine(c, iter, spanEnd, cjkWords)
            if (engine != null) {
                foundBreakCount += engine.findBreaks(iter, spanStart, spanEnd, dictBreaks)
            } else {
                // Skip non-dictionary Complex_Context or disabled cjkAsWords=false run cleanly
                while (iter.getIndex() < spanEnd) {
                    val curC = CharacterIteration.current32(iter)
                    if (curC == CharacterIteration.DONE32 || !isSameUnbrokenGroup(c, curC)) break
                    CharacterIteration.next32(iter)
                }
            }
        }

        if (foundBreakCount > 0) {
            if (spanStart < dictBreaks.elementAt(0)) {
                dictBreaks.offer(spanStart)
            }
            if (spanEnd > dictBreaks.peek()) {
                dictBreaks.push(spanEnd)
            }
            return dictBreaks.size >= 2
        }
        return false
    }

    private fun resolveBreakEngine(
        firstCp: Int,
        iter: CharArrayCharacterIterator,
        spanEnd: Int,
        cjkWords: Boolean,
    ): LanguageBreakEngine? {
        val sc = SegmentationData.getScript(firstCp)
        if (SegmentationData.isComplexContext(firstCp)) {
            val dictKey = when (sc) {
                UScript.THAI -> "Thai"
                UScript.LAO -> "Laoo"
                UScript.KHMER -> "Khmr"
                UScript.MYANMAR -> "Mymr"
                else -> null
            }
            if (dictKey != null) {
                val matcher = ICUDictionaries.loadDictionaryFor(dictKey)
                if (matcher == null) {
                    var baseCount = 0
                    val saved = iter.getIndex()
                    while (iter.getIndex() < spanEnd) {
                        val cp = CharacterIteration.current32(iter)
                        if (cp == CharacterIteration.DONE32 || !SegmentationData.isComplexContext(cp)) break
                        if ((SegmentationData.props(cp) and MASK_WB_ALETTER_PLUS) != 0) {
                            baseCount++
                            if (baseCount >= 2) {
                                val name = UScript.getName(sc)
                                val short = UScript.getShortName(sc)
                                val hint = if (sc == UScript.MYANMAR) "; pass myanmarAsWords = false for syllable segmentation" else ""
                                throw UnsupportedOperationException(
                                    "Dictionary-based word breaking for script $name ($short) requires kucene-analysis-icu-dictionaries$hint",
                                )
                            }
                        }
                        CharacterIteration.next32(iter)
                    }
                    iter.setIndex(saved)
                    return null
                }
                return when (sc) {
                    UScript.THAI -> ThaiBreakEngine(matcher)
                    UScript.LAO -> LaoBreakEngine(matcher)
                    UScript.KHMER -> KhmerBreakEngine(matcher)
                    UScript.MYANMAR -> BurmeseBreakEngine(matcher)
                    else -> null
                }
            }
            return null
        }

        if (isCjkDictChar(firstCp)) {
            val matcher = ICUDictionaries.loadDictionaryFor("Hira")
            if (matcher == null) {
                if (cjkWords) {
                    throw UnsupportedOperationException(
                        "Dictionary-based word breaking for script Japanese (Han/Hiragana/Katakana) requires kucene-analysis-icu-dictionaries; pass cjkAsWords = false",
                    )
                }
                return null
            }
            return CjkBreakEngine(matcher)
        }
        return null
    }

    private fun isAnyDictChar(cp: Int): Boolean =
        SegmentationData.isComplexContext(cp) || isCjkDictChar(cp)

    private fun isSameUnbrokenGroup(firstCp: Int, curCp: Int): Boolean =
        if (SegmentationData.isComplexContext(firstCp)) {
            SegmentationData.isComplexContext(curCp) &&
                SegmentationData.getScript(curCp) == SegmentationData.getScript(firstCp)
        } else {
            isCjkDictChar(curCp)
        }

    private fun isCjkDictChar(cp: Int): Boolean {
        val sc = SegmentationData.getScript(cp)
        return sc == UScript.HAN ||
            sc == UScript.HIRAGANA ||
            sc == UScript.KATAKANA ||
            cp == 0x30FC ||
            cp == 0xFF70 ||
            cp == 0xFF9E ||
            cp == 0xFF9F
    }
}

/**
 * Pure-Kotlin implementation of Apache Lucene's `MyanmarSyllable.rbbi`, segmenting Myanmar script runs
 * into joined syllables (`{200}`) and numeric sequences (`{100}`).
 */
internal class MyanmarSyllableBreakIterator : RuleBasedBreakIterator() {
    private var text: CharArray = CharArray(0)
    private var start: Int = 0
    private var limit: Int = 0
    private var cur: Int = 0
    private var status: Int = WORD_NONE

    override fun setText(text: CharArray, start: Int, length: Int) {
        this.text = text
        this.start = start
        this.limit = start + length
        this.cur = start
        this.status = WORD_NONE
    }

    override fun current(): Int = if (cur == DONE) DONE else cur - start

    override fun getRuleStatus(): Int = status

    override fun clone(): RuleBasedBreakIterator = MyanmarSyllableBreakIterator()

    override fun next(): Int {
        if (cur == DONE || cur >= limit) {
            cur = DONE
            return DONE
        }
        val sylEnd = matchJoinedSyllable(cur)
        if (sylEnd > cur) {
            cur = sylEnd
            status = WORD_LETTER
            return cur - start
        }
        val numEnd = matchNumeric(cur)
        if (numEnd > cur) {
            cur = numEnd
            status = WORD_NUMBER
            return cur - start
        }
        val cp = utf16CodePointAt(text, cur, limit)
        cur += utf16CharCount(cp)
        status = WORD_NONE
        return cur - start
    }

    /** `$MyanmarJoinedSyllableEx = $MyanmarSyllableEx ($WordJoin $MyanmarSyllableEx)*;` */
    private fun matchJoinedSyllable(pos: Int): Int {
        var p = matchSyllable(pos)
        if (p < 0) return -1
        while (p < limit) {
            val wjCp = utf16CodePointAt(text, p, limit)
            if ((SegmentationData.props(wjCp) and MASK_MY_WORDJOIN) == 0) break
            val nextSyl = matchSyllable(p + utf16CharCount(wjCp))
            if (nextSyl < 0) break
            p = nextSyl
        }
        return p
    }

    /** `$MyanmarSyllableEx = $ConsEx ($Virama $ConsEx)? ($AsatEx)*;` */
    private fun matchSyllable(pos: Int): Int {
        var p = matchConsEx(pos)
        if (p < 0) return -1
        // Optional `($Virama $ConsEx)?` (note: if the following $Cons is immediately followed by $Asat, prefer `$AsatEx`)
        if (p < limit) {
            val vCp = utf16CodePointAt(text, p, limit)
            if ((SegmentationData.props(vCp) and MASK_MY_VIRAMA) != 0) {
                val afterViramaCons = matchConsEx(p + utf16CharCount(vCp))
                if (afterViramaCons > 0) {
                    p = afterViramaCons
                }
            }
        }
        // Zero or more `$AsatEx = $Cons $Asat ($Virama $ConsEx)? ($Extend | $Format)*`
        while (p < limit) {
            val asatEnd = matchAsatEx(p)
            if (asatEnd < 0) break
            p = asatEnd
        }
        return p
    }

    private fun matchConsEx(pos: Int): Int {
        if (pos >= limit) return -1
        val cp = utf16CodePointAt(text, pos, limit)
        if ((SegmentationData.props(cp) and MASK_MY_CONS) == 0) return -1
        return skipMyExtFmt(pos + utf16CharCount(cp))
    }

    private fun matchAsatEx(pos: Int): Int {
        if (pos >= limit) return -1
        val cCp = utf16CodePointAt(text, pos, limit)
        if ((SegmentationData.props(cCp) and MASK_MY_CONS) == 0) return -1
        val afterC = pos + utf16CharCount(cCp)
        if (afterC >= limit) return -1
        val aCp = utf16CodePointAt(text, afterC, limit)
        if ((SegmentationData.props(aCp) and MASK_MY_ASAT) == 0) return -1
        var p = afterC + utf16CharCount(aCp)
        if (p < limit) {
            val vCp = utf16CodePointAt(text, p, limit)
            if ((SegmentationData.props(vCp) and MASK_MY_VIRAMA) != 0) {
                val afterVC = matchConsEx(p + utf16CharCount(vCp))
                if (afterVC > 0) p = afterVC
            }
        }
        return skipMyExtFmt(p)
    }

    private fun matchNumeric(pos: Int): Int {
        var p = matchNumericEx(pos)
        if (p < 0) return -1
        val ext1 = matchExtendNumLetEx(p)
        if (ext1 > 0) p = ext1
        while (p < limit) {
            val save = p
            val mid = matchMidNumOrMidNumLetEx(p)
            val afterMid = if (mid > 0) mid else p
            val num2 = matchNumericEx(afterMid)
            if (num2 < 0) {
                p = save
                break
            }
            p = num2
            val ext2 = matchExtendNumLetEx(p)
            if (ext2 > 0) p = ext2
        }
        return p
    }

    private fun matchNumericEx(pos: Int): Int {
        if (pos >= limit) return -1
        val cp = utf16CodePointAt(text, pos, limit)
        if ((SegmentationData.props(cp) and MASK_WB_NUMERIC) == 0) return -1
        return skipMyExtFmt(pos + utf16CharCount(cp))
    }

    private fun matchExtendNumLetEx(pos: Int): Int {
        if (pos >= limit) return -1
        val cp = utf16CodePointAt(text, pos, limit)
        if ((SegmentationData.props(cp) and MASK_WB_EXTENDNUMLET) == 0) return -1
        return skipMyExtFmt(pos + utf16CharCount(cp))
    }

    private fun matchMidNumOrMidNumLetEx(pos: Int): Int {
        if (pos >= limit) return -1
        val cp = utf16CodePointAt(text, pos, limit)
        if ((SegmentationData.props(cp) and (MASK_WB_MIDNUM or MASK_WB_MIDNUMLET)) == 0) return -1
        return skipMyExtFmt(pos + utf16CharCount(cp))
    }

    private fun skipMyExtFmt(pos: Int): Int {
        var p = pos
        while (p < limit) {
            val cp = utf16CodePointAt(text, p, limit)
            if ((SegmentationData.props(cp) and MASK_MY_EXT_FMT) == 0) break
            p += utf16CharCount(cp)
        }
        return p
    }

    private companion object {
        const val MASK_MY_EXT_FMT: Int = MASK_MY_EXTEND or MASK_WB_FORMAT
    }
}

