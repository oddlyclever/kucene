package com.oddlyclever.kucene.analysis.icu.segmentation

import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript

/**
 * Locates ISO 15924 script boundaries in UTF-16 text for segmentation, following UTR #24 and
 * matching Apache Lucene's `org.apache.lucene.analysis.icu.segmentation.ScriptIterator`.
 */
internal class ScriptIterator(private val combineCJ: Boolean) {
    private var text: CharArray = CharArray(0)
    private var start: Int = 0
    private var limit: Int = 0
    private var index: Int = 0

    var scriptStart: Int = 0
        private set
    var scriptLimit: Int = 0
        private set
    var scriptCode: Int = UScript.INVALID_CODE
        private set

    fun setText(text: CharArray, start: Int, length: Int) {
        this.text = text
        this.start = start
        this.index = start
        this.limit = start + length
        this.scriptStart = start
        this.scriptLimit = start
        this.scriptCode = UScript.INVALID_CODE
    }

    fun next(): Boolean {
        if (scriptLimit >= limit) return false
        scriptCode = UScript.COMMON
        scriptStart = scriptLimit

        while (index < limit) {
            val ch = utf16CodePointAt(text, index, limit)
            val sc = getScript(ch)
            if (isSameScript(scriptCode, sc, ch) || SegmentationData.isCombiningMark(ch)) {
                index += utf16CharCount(ch)
                if (scriptCode <= UScript.INHERITED && sc > UScript.INHERITED) {
                    scriptCode = sc
                }
            } else {
                break
            }
        }
        scriptLimit = index
        return true
    }

    private fun isSameScript(currentScript: Int, script: Int, codePoint: Int): Boolean =
        currentScript == script ||
            currentScript <= UScript.INHERITED ||
            script <= UScript.INHERITED ||
            UScript.hasScript(codePoint, currentScript)

    private fun getScript(codePoint: Int): Int {
        if (codePoint in 0..127) {
            return basicLatin[codePoint]
        }
        val script = UScript.getScript(codePoint)
        return if (combineCJ) {
            when {
                script == UScript.HAN || script == UScript.HIRAGANA || script == UScript.KATAKANA ->
                    UScript.JAPANESE
                codePoint in 0xFF10..0xFF19 -> UScript.LATIN
                else -> script
            }
        } else {
            script
        }
    }

    private companion object {
        val basicLatin: IntArray by lazy { IntArray(128) { cp -> UScript.getScript(cp) } }
    }
}
