package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Search-table entry for [SnowballProgram] pattern matching, matching Apache Lucene's
 * `org.tartarus.snowball.Among`.
 */
public class Among(
    s: String,
    /** Fallback substring entry index (`-1` if none). */
    public val substringI: Int,
    /** Rule match result code returned when the prefix/suffix matches. */
    public val result: Int,
    /** Optional predicate invoked during [SnowballProgram] matching. */
    public val method: (SnowballProgram.() -> Boolean)? = null,
) {
    /** Creates an [Among] entry without an extra matching predicate. */
    public constructor(s: String, substringI: Int, result: Int) : this(s, substringI, result, null)

    /** Match characters encoded as a [CharArray]. */
    public val s: CharArray = s.toCharArray()
}

/**
 * Pure Kotlin Multiplatform base runtime for Snowball stemming algorithms, matching Apache Lucene's
 * `org.tartarus.snowball.SnowballProgram`.
 */
public abstract class SnowballProgram {
    protected var current: CharArray = CharArray(0)
    protected var cursor: Int = 0
    protected var length: Int = 0
    protected var limit: Int = 0
    protected var limitBackward: Int = 0
    protected var bra: Int = 0
    protected var ket: Int = 0

    /** Sets the current word buffer from [value] and resets cursors for stemming. */
    public fun setCurrent(value: String) {
        val chars = value.toCharArray()
        setCurrent(chars, chars.size)
    }

    /** Sets the current word buffer from the first [length] characters of [value]. */
    public fun setCurrent(value: CharArray, length: Int) {
        require(length in 0..value.size) { "length ($length) out of bounds for array of size ${value.size}" }
        current = value
        cursor = 0
        this.length = length
        limit = length
        limitBackward = 0
        bra = 0
        ket = limit
    }

    /** Returns the current word slice in the buffer as a [String]. */
    public fun getCurrent(): String = current.concatToString(0, length)

    /** Returns the backing character buffer. */
    public fun getCurrentBuffer(): CharArray = current

    /** Returns the active character count in [getCurrentBuffer]. */
    public fun getCurrentBufferLength(): Int = length

    /** Stems [word] and returns the resulting stem string. */
    public fun stemWord(word: String): String {
        setCurrent(word)
        stem()
        return current.concatToString(0, length)
    }

    /** Executes this language's stemming state machine over the current buffer. */
    public abstract fun stem(): Boolean

    protected fun inGrouping(s: CharArray, min: Int, max: Int): Boolean {
        if (cursor >= limit) return false
        var ch = current[cursor].code
        if (ch > max || ch < min) return false
        ch -= min
        if ((s[ch ushr 3].code and (1 shl (ch and 7))) == 0) return false
        cursor++
        return true
    }

    protected fun goInGrouping(s: CharArray, min: Int, max: Int): Boolean {
        while (cursor < limit) {
            var ch = current[cursor].code
            if (ch > max || ch < min) return true
            ch -= min
            if ((s[ch ushr 3].code and (1 shl (ch and 7))) == 0) return true
            cursor++
        }
        return false
    }

    protected fun goInGroupingB(s: CharArray, min: Int, max: Int): Boolean {
        while (cursor > limitBackward) {
            var ch = current[cursor - 1].code
            if (ch > max || ch < min) return true
            ch -= min
            if ((s[ch ushr 3].code and (1 shl (ch and 7))) == 0) return true
            cursor--
        }
        return false
    }

    protected fun inGroupingB(s: CharArray, min: Int, max: Int): Boolean {
        if (cursor <= limitBackward) return false
        var ch = current[cursor - 1].code
        if (ch > max || ch < min) return false
        ch -= min
        if ((s[ch ushr 3].code and (1 shl (ch and 7))) == 0) return false
        cursor--
        return true
    }

    protected fun outGrouping(s: CharArray, min: Int, max: Int): Boolean {
        if (cursor >= limit) return false
        var ch = current[cursor].code
        if (ch > max || ch < min) {
            cursor++
            return true
        }
        ch -= min
        if ((s[ch ushr 3].code and (1 shl (ch and 7))) == 0) {
            cursor++
            return true
        }
        return false
    }

    protected fun goOutGrouping(s: CharArray, min: Int, max: Int): Boolean {
        while (cursor < limit) {
            var ch = current[cursor].code
            if (ch in min..max) {
                ch -= min
                if ((s[ch ushr 3].code and (1 shl (ch and 7))) != 0) {
                    return true
                }
            }
            cursor++
        }
        return false
    }

    protected fun outGroupingB(s: CharArray, min: Int, max: Int): Boolean {
        if (cursor <= limitBackward) return false
        var ch = current[cursor - 1].code
        if (ch > max || ch < min) {
            cursor--
            return true
        }
        ch -= min
        if ((s[ch ushr 3].code and (1 shl (ch and 7))) == 0) {
            cursor--
            return true
        }
        return false
    }

    protected fun goOutGroupingB(s: CharArray, min: Int, max: Int): Boolean {
        while (cursor > limitBackward) {
            var ch = current[cursor - 1].code
            if (ch in min..max) {
                ch -= min
                if ((s[ch ushr 3].code and (1 shl (ch and 7))) != 0) {
                    return true
                }
            }
            cursor--
        }
        return false
    }

    protected fun eqS(s: CharSequence): Boolean {
        if (limit - cursor < s.length) return false
        for (i in 0 until s.length) {
            if (current[cursor + i] != s[i]) return false
        }
        cursor += s.length
        return true
    }

    protected fun eqSB(s: CharSequence): Boolean {
        if (cursor - limitBackward < s.length) return false
        val start = cursor - s.length
        for (i in 0 until s.length) {
            if (current[start + i] != s[i]) return false
        }
        cursor -= s.length
        return true
    }

    protected fun findAmong(v: Array<Among>): Int {
        var i = 0
        var j = v.size
        val c = cursor
        val l = limit
        var commonI = 0
        var commonJ = 0
        var firstKeyInspected = false

        while (true) {
            val k = i + ((j - i) shr 1)
            var diff = 0
            var common = minOf(commonI, commonJ)
            val w = v[k]
            for (i2 in common until w.s.size) {
                if (c + common == l) {
                    diff = -1
                    break
                }
                diff = current[c + common].code - w.s[i2].code
                if (diff != 0) break
                common++
            }
            if (diff < 0) {
                j = k
                commonJ = common
            } else {
                i = k
                commonI = common
            }
            if (j - i <= 1) {
                if (i > 0) break
                if (j == i) break
                if (firstKeyInspected) break
                firstKeyInspected = true
            }
        }
        while (true) {
            val w = v[i]
            if (commonI >= w.s.size) {
                cursor = c + w.s.size
                val m = w.method ?: return w.result
                val res = this.m()
                cursor = c + w.s.size
                if (res) return w.result
            }
            i = w.substringI
            if (i < 0) return 0
        }
    }

    protected fun findAmongB(v: Array<Among>): Int {
        var i = 0
        var j = v.size
        val c = cursor
        val lb = limitBackward
        var commonI = 0
        var commonJ = 0
        var firstKeyInspected = false

        while (true) {
            val k = i + ((j - i) shr 1)
            var diff = 0
            var common = minOf(commonI, commonJ)
            val w = v[k]
            for (i2 in w.s.size - 1 - common downTo 0) {
                if (c - common == lb) {
                    diff = -1
                    break
                }
                diff = current[c - 1 - common].code - w.s[i2].code
                if (diff != 0) break
                common++
            }
            if (diff < 0) {
                j = k
                commonJ = common
            } else {
                i = k
                commonI = common
            }
            if (j - i <= 1) {
                if (i > 0) break
                if (j == i) break
                if (firstKeyInspected) break
                firstKeyInspected = true
            }
        }
        while (true) {
            val w = v[i]
            if (commonI >= w.s.size) {
                cursor = c - w.s.size
                val m = w.method ?: return w.result
                val res = this.m()
                cursor = c - w.s.size
                if (res) return w.result
            }
            i = w.substringI
            if (i < 0) return 0
        }
    }

    protected fun replaceS(cBra: Int, cKet: Int, s: CharSequence): Int {
        val adjustment = s.length - (cKet - cBra)
        val newLength = length + adjustment
        if (newLength > current.size) {
            current = current.copyOf(newLength)
        }
        if (adjustment != 0 && cKet < length) {
            current.copyInto(current, destinationOffset = cBra + s.length, startIndex = cKet, endIndex = length)
        }
        for (i in 0 until s.length) {
            current[cBra + i] = s[i]
        }
        length += adjustment
        limit += adjustment
        if (cursor >= cKet) cursor += adjustment
        else if (cursor > cBra) cursor = cBra
        return adjustment
    }

    protected fun sliceFrom(s: CharSequence) {
        replaceS(bra, ket, s)
        ket = bra + s.length
    }

    protected fun sliceDel() {
        sliceFrom("")
    }

    protected fun insert(cBra: Int, cKet: Int, s: CharSequence) {
        val adjustment = replaceS(cBra, cKet, s)
        if (cBra <= bra) bra += adjustment
        if (cBra <= ket) ket += adjustment
    }
}

/**
 * Token filter stemming tokens using a Snowball algorithm selected by [name], mirroring Apache
 * Lucene's `org.apache.lucene.analysis.snowball.SnowballFilter`.
 *
 * Supports all 30 Apache Lucene Snowball languages: `"English"` (Porter2), `"Porter"` (original
 * Porter algorithm), `"German"`, `"French"`, `"Italian"`, `"Spanish"`, `"Portuguese"`, `"Danish"`,
 * `"Dutch"`, `"Finnish"`, `"Hungarian"`, `"Norwegian"`, `"Russian"`, `"Swedish"`, `"Catalan"`,
 * `"Irish"`, `"Romanian"`, `"Turkish"`, `"Basque"`, `"Armenian"`, `"Lithuanian"`, `"Estonian"`,
 * `"Serbian"`, `"Tamil"`, `"Nepali"`, `"Yiddish"`, `"Arabic"`, `"Greek"`, `"Hindi"`, and
 * `"Indonesian"` (case-insensitive).
 */
public class SnowballFilter(
    public val name: String = "English",
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemFn: (String) -> String = resolveStemmer(name)

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        return tokens.map { token ->
            if (token.term in exclusions) {
                token
            } else {
                val stemmed = stemFn(token.term)
                if (stemmed == token.term) token else token.copy(term = stemmed)
            }
        }
    }

    public companion object {
        /** Canonical language names supported by [SnowballFilter] (all 30 Lucene 10.6.0 stemmers). */
        public val SUPPORTED_LANGUAGES: Set<String> = setOf(
            "English",
            "Porter",
            "German",
            "French",
            "Italian",
            "Spanish",
            "Portuguese",
            "Danish",
            "Dutch",
            "Finnish",
            "Hungarian",
            "Norwegian",
            "Russian",
            "Swedish",
            "Catalan",
            "Irish",
            "Romanian",
            "Turkish",
            "Basque",
            "Armenian",
            "Lithuanian",
            "Estonian",
            "Serbian",
            "Tamil",
            "Nepali",
            "Yiddish",
            "Arabic",
            "Greek",
            "Hindi",
            "Indonesian",
        )

        /** Stems a single [word] using the Snowball stemmer for [language]. */
        public fun stem(language: String, word: String): String = resolveStemmer(language)(word)

        private fun wrapStemmer(s: SnowballProgram): (String) -> String = { w -> s.stemWord(w) }

        private fun resolveStemmer(language: String): (String) -> String = when (language.trim().lowercase()) {
            "english", "englishstemmer" -> wrapStemmer(EnglishSnowballStemmer())
            "porter", "porterstemmer" -> ::porterStem
            "german", "germanstemmer" -> wrapStemmer(GermanSnowballStemmer())
            "french", "frenchstemmer" -> wrapStemmer(FrenchSnowballStemmer())
            "italian", "italianstemmer" -> wrapStemmer(ItalianSnowballStemmer())
            "spanish", "spanishstemmer" -> wrapStemmer(SpanishSnowballStemmer())
            "portuguese", "portuguesestemmer" -> wrapStemmer(PortugueseSnowballStemmer())
            "danish", "danishstemmer" -> wrapStemmer(DanishSnowballStemmer())
            "dutch", "dutchstemmer" -> wrapStemmer(DutchSnowballStemmer())
            "finnish", "finnishstemmer" -> wrapStemmer(FinnishSnowballStemmer())
            "hungarian", "hungarianstemmer" -> wrapStemmer(HungarianSnowballStemmer())
            "norwegian", "norwegianstemmer" -> wrapStemmer(NorwegianSnowballStemmer())
            "russian", "russianstemmer" -> wrapStemmer(RussianSnowballStemmer())
            "swedish", "swedishstemmer" -> wrapStemmer(SwedishSnowballStemmer())
            "catalan", "catalanstemmer" -> wrapStemmer(CatalanSnowballStemmer())
            "irish", "irishstemmer" -> wrapStemmer(IrishSnowballStemmer())
            "romanian", "romanianstemmer" -> wrapStemmer(RomanianSnowballStemmer())
            "turkish", "turkishstemmer" -> wrapStemmer(TurkishSnowballStemmer())
            "basque", "basquestemmer" -> wrapStemmer(BasqueSnowballStemmer())
            "armenian", "armenianstemmer" -> wrapStemmer(ArmenianSnowballStemmer())
            "lithuanian", "lithuanianstemmer" -> wrapStemmer(LithuanianSnowballStemmer())
            "estonian", "estonianstemmer" -> wrapStemmer(EstonianSnowballStemmer())
            "serbian", "serbianstemmer" -> wrapStemmer(SerbianSnowballStemmer())
            "tamil", "tamilstemmer" -> wrapStemmer(TamilSnowballStemmer())
            "nepali", "nepalistemmer" -> wrapStemmer(NepaliSnowballStemmer())
            "yiddish", "yiddishstemmer" -> wrapStemmer(YiddishSnowballStemmer())
            "arabic", "arabicstemmer" -> wrapStemmer(ArabicSnowballStemmer())
            "greek", "greekstemmer" -> wrapStemmer(GreekSnowballStemmer())
            "hindi", "hindistemmer" -> wrapStemmer(HindiSnowballStemmer())
            "indonesian", "indonesianstemmer" -> wrapStemmer(IndonesianSnowballStemmer())
            else -> throw IllegalArgumentException("Invalid or unsupported Snowball stemmer language '$language'")
        }
    }
}
