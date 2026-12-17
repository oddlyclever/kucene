package com.oddlyclever.kucene.analysis.icu.segmentation

import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript

/**
 * Wraps [RuleBasedBreakIterator], tracking rule status and flagging emoji sequences with
 * [ICUTokenizerConfig.EMOJI_SEQUENCE_STATUS], matching Lucene's `BreakIteratorWrapper`.
 */
internal class BreakIteratorWrapper(private val rbbi: RuleBasedBreakIterator) {
    private var text: CharArray = CharArray(0)
    private var start: Int = 0
    private var status: Int = RuleBasedBreakIterator.WORD_NONE

    fun current(): Int = rbbi.current()

    fun getRuleStatus(): Int = status

    fun next(): Int {
        val cur = rbbi.current()
        val nxt = rbbi.next()
        status = calcStatus(cur, nxt)
        return nxt
    }

    fun setText(text: CharArray, start: Int, length: Int) {
        this.text = text
        this.start = start
        rbbi.setText(text, start, length)
        status = RuleBasedBreakIterator.WORD_NONE
    }

    private fun calcStatus(current: Int, next: Int): Int =
        if (next != RuleBasedBreakIterator.DONE && isEmoji(current, next)) {
            ICUTokenizerConfig.EMOJI_SEQUENCE_STATUS
        } else {
            rbbi.getRuleStatus()
        }

    private fun isEmoji(current: Int, next: Int): Boolean {
        val begin = start + current
        val end = start + next
        val cp = utf16CodePointAt(text, begin, end)
        if ((SegmentationData.props(cp) and SegmentationData.MASK_EMOJI_OR_EXT_PICT) != 0) {
            if (isEmojiRk(cp)) {
                val trailer = begin + utf16CharCount(cp)
                return trailer < end && (text[trailer].code == 0xFE0F || text[trailer].code == 0x20E3)
            }
            return true
        }
        return false
    }

    private companion object {
        // Matches Lucene's EMOJI_RK = "[\u002a\u00230-9©®™〰〽]"
        fun isEmojiRk(cp: Int): Boolean =
            cp == 0x002A ||
                cp == 0x0023 ||
                cp in '0'.code..'9'.code ||
                cp == 0x00A9 ||
                cp == 0x00AE ||
                cp == 0x2122 ||
                cp == 0x3030 ||
                cp == 0x303D
    }
}

/**
 * Coordinates [ScriptIterator] and per-script [BreakIteratorWrapper] instances, matching Apache
 * Lucene's `CompositeBreakIterator`.
 */
internal class CompositeBreakIterator(private val config: ICUTokenizerConfig) {
    private val wordBreakers = arrayOfNulls<BreakIteratorWrapper>(UScript.CODE_LIMIT)
    private val scriptIterator = ScriptIterator(config.combineCJ())
    private var rbbi: BreakIteratorWrapper? = null
    private var text: CharArray = CharArray(0)

    fun next(): Int {
        var curBreaker = rbbi ?: return RuleBasedBreakIterator.DONE
        var nxt = curBreaker.next()
        while (nxt == RuleBasedBreakIterator.DONE && scriptIterator.next()) {
            curBreaker = getBreakIterator(scriptIterator.scriptCode)
            rbbi = curBreaker
            curBreaker.setText(
                text,
                scriptIterator.scriptStart,
                scriptIterator.scriptLimit - scriptIterator.scriptStart,
            )
            nxt = curBreaker.next()
        }
        return if (nxt == RuleBasedBreakIterator.DONE) {
            RuleBasedBreakIterator.DONE
        } else {
            nxt + scriptIterator.scriptStart
        }
    }

    fun current(): Int {
        val curBreaker = rbbi ?: return RuleBasedBreakIterator.DONE
        val cur = curBreaker.current()
        return if (cur == RuleBasedBreakIterator.DONE) {
            RuleBasedBreakIterator.DONE
        } else {
            cur + scriptIterator.scriptStart
        }
    }

    fun getRuleStatus(): Int = rbbi?.getRuleStatus() ?: RuleBasedBreakIterator.WORD_NONE

    fun getScriptCode(): Int = scriptIterator.scriptCode

    fun setText(text: CharArray, start: Int, length: Int) {
        this.text = text
        scriptIterator.setText(text, start, length)
        if (scriptIterator.next()) {
            val curBreaker = getBreakIterator(scriptIterator.scriptCode)
            rbbi = curBreaker
            curBreaker.setText(
                text,
                scriptIterator.scriptStart,
                scriptIterator.scriptLimit - scriptIterator.scriptStart,
            )
        } else {
            val curBreaker = getBreakIterator(UScript.COMMON)
            rbbi = curBreaker
            curBreaker.setText(text, 0, 0)
        }
    }

    private fun getBreakIterator(scriptCode: Int): BreakIteratorWrapper =
        wordBreakers[scriptCode]
            ?: BreakIteratorWrapper(config.getBreakIterator(scriptCode)).also { wordBreakers[scriptCode] = it }
}
