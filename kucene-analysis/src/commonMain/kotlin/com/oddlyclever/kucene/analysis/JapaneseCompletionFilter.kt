package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Input token paired with an optional katakana reading for [JapaneseCompletionFilter], matching the
 * surface/reading/offset attributes consumed from Lucene's token stream.
 */
public data class JapaneseCompletionInput(
    public val surface: String,
    public val reading: String? = null,
    public val startOffset: Int = 0,
    public val endOffset: Int = surface.length,
)

/**
 * Emits surface forms along with zero-increment Romanized completion variants derived from katakana
 * readings or kana surface forms, supporting both indexing ([Mode.INDEX]) and query-time IME
 * composition ([Mode.QUERY]), matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseCompletionFilter`.
 */
public class JapaneseCompletionFilter(
    public val mode: Mode = DEFAULT_MODE,
) : TokenFilter {
    /** Romanization mode matching Lucene's `JapaneseCompletionFilter.Mode`. */
    public enum class Mode {
        /** Simple romanization of each token for index time. */
        INDEX,

        /** Input-method-aware merging across trailing lowercase ASCII or adjacent kana tokens. */
        QUERY,
    }

    /**
     * Filters [tokens] carrying optional katakana readings, preserving surface tokens (`posIncr = 1`)
     * and emitting each Romanized reading at the same token position (`posIncr = 0`).
     */
    public fun filterWithReadings(tokens: List<JapaneseCompletionInput>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size * 2)
        var pdgSurface: StringBuilder? = null
        var pdgReading: StringBuilder? = null
        var pdgStartOffset = 0
        var pdgEndOffset = 0
        var nextPos = 0

        fun flushPending() {
            val surface = pdgSurface?.toString() ?: return
            val sOff = pdgStartOffset
            val eOff = pdgEndOffset
            val tokenPos = nextPos++
            out.add(Token(term = surface, position = tokenPos, startOffset = sOff, endOffset = eOff))

            val reading = pdgReading?.toString()
            if (!reading.isNullOrEmpty() && JapaneseCharSequenceUtils.isKatakanaOrHWAlphabets(reading)) {
                for (romaji in KatakanaRomanizer.INSTANCE.romanize(reading)) {
                    out.add(Token(term = romaji, position = tokenPos, startOffset = sOff, endOffset = eOff))
                }
            }
        }

        fun resetPending(surface: String, reading: String?, startOffset: Int, endOffset: Int) {
            if (pdgSurface == null) {
                pdgSurface = StringBuilder(surface)
            } else {
                pdgSurface!!.clear()
                pdgSurface!!.append(surface)
            }
            if (pdgReading == null) {
                pdgReading = StringBuilder()
            } else {
                pdgReading!!.clear()
            }
            if (reading != null) {
                pdgReading!!.append(reading)
            }
            pdgStartOffset = startOffset
            pdgEndOffset = endOffset
        }

        for (tok in tokens) {
            val surface = tok.surface
            var reading = tok.reading
            if (reading == null && JapaneseCharSequenceUtils.isKana(surface)) {
                reading = JapaneseCharSequenceUtils.toKatakana(surface)
            }

            val curSurface = pdgSurface
            val curReading = pdgReading
            if (curSurface != null) {
                if (mode == Mode.QUERY &&
                    curReading != null &&
                    !JapaneseCharSequenceUtils.isLowercaseAlphabets(curSurface) &&
                    JapaneseCharSequenceUtils.isLowercaseAlphabets(surface)
                ) {
                    curSurface.append(surface)
                    curReading.append(surface)
                    pdgEndOffset = tok.endOffset
                    flushPending()
                    pdgSurface = null
                    pdgReading = null
                    pdgStartOffset = 0
                    pdgEndOffset = 0
                } else if (mode == Mode.QUERY &&
                    JapaneseCharSequenceUtils.isKana(curSurface) &&
                    JapaneseCharSequenceUtils.isKana(surface)
                ) {
                    curSurface.append(surface)
                    if (reading != null) {
                        curReading?.append(reading)
                    }
                    pdgEndOffset = tok.endOffset
                } else {
                    flushPending()
                    resetPending(surface, reading, tok.startOffset, tok.endOffset)
                }
            } else {
                resetPending(surface, reading, tok.startOffset, tok.endOffset)
            }
        }

        if (pdgSurface != null) {
            flushPending()
        }
        return out
    }

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        return filterWithReadings(
            tokens.map { tok ->
                JapaneseCompletionInput(
                    surface = tok.term,
                    reading = null,
                    startOffset = tok.startOffset,
                    endOffset = tok.endOffset,
                )
            },
        )
    }

    public companion object {
        /** Default completion mode ([Mode.INDEX]). */
        public val DEFAULT_MODE: Mode = Mode.INDEX
    }
}
