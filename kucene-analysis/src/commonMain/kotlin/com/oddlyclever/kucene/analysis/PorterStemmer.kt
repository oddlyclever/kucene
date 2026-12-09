package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Reduces each token to its stem with the Porter stemming algorithm (`connections` -> `connect`,
 * `relational` -> `relat`), matching Apache Lucene's `PorterStemFilter`.
 *
 * Like Lucene's, the stemmer expects lowercase input: put it after a lowercasing analyzer or
 * [LowerCaseFilter]. Words of one or two characters are left alone. Positions and offsets are kept.
 *
 * @property exclusions terms that are never stemmed, the equivalent of marking them as keywords
 * with Lucene's `SetKeywordMarkerFilter`.
 */
public class PorterStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) {
            token
        } else {
            val stem = porterStem(token.term)
            if (stem == token.term) token else token.copy(term = stem)
        }
    }
}

/** Returns the Porter stem of [word], the same stem Lucene's `PorterStemmer` produces. */
public fun porterStem(word: String): String = PorterStemmer(word).stem()

/**
 * Martin Porter's algorithm as published, step for step, including the departures in his own
 * reference implementation that Lucene also carries (such as `logi` -> `log`).
 */
private class PorterStemmer(word: String) {
    private var b: CharArray = word.toCharArray().copyOf(word.length + 4)

    /** Index of the last char of the current word. */
    private var k = word.length - 1

    /** End of the stem when a suffix has just matched with [ends]. */
    private var j = 0

    fun stem(): String {
        if (k > 1) {
            step1()
            step2()
            step3()
            step4()
            step5()
            step6()
        }
        return b.concatToString(0, k + 1)
    }

    private fun cons(i: Int): Boolean = when (b[i]) {
        'a', 'e', 'i', 'o', 'u' -> false
        'y' -> i == 0 || !cons(i - 1)
        else -> true
    }

    /** Counts the vowel-consonant sequences between 0 and [j]. */
    private fun m(): Int {
        var n = 0
        var i = 0
        while (true) {
            if (i > j) return n
            if (!cons(i)) break
            i++
        }
        i++
        while (true) {
            while (true) {
                if (i > j) return n
                if (cons(i)) break
                i++
            }
            i++
            n++
            while (true) {
                if (i > j) return n
                if (!cons(i)) break
                i++
            }
            i++
        }
    }

    private fun vowelInStem(): Boolean {
        for (i in 0..j) if (!cons(i)) return true
        return false
    }

    private fun doubleC(at: Int): Boolean = at >= 1 && b[at] == b[at - 1] && cons(at)

    private fun cvc(i: Int): Boolean {
        if (i < 2 || !cons(i) || cons(i - 1) || !cons(i - 2)) return false
        val ch = b[i]
        return ch != 'w' && ch != 'x' && ch != 'y'
    }

    private fun ends(s: String): Boolean {
        val length = s.length
        val o = k - length + 1
        if (o < 0) return false
        for (i in 0 until length) if (b[o + i] != s[i]) return false
        j = k - length
        return true
    }

    private fun setTo(s: String) {
        val o = j + 1
        if (o + s.length > b.size) b = b.copyOf(o + s.length + 4)
        for (i in s.indices) b[o + i] = s[i]
        k = j + s.length
    }

    private fun r(s: String) {
        if (m() > 0) setTo(s)
    }

    /** Plurals and -ed or -ing. */
    private fun step1() {
        if (b[k] == 's') {
            if (ends("sses")) {
                k -= 2
            } else if (ends("ies")) {
                setTo("i")
            } else if (b[k - 1] != 's') {
                k--
            }
        }
        if (ends("eed")) {
            if (m() > 0) k--
        } else if ((ends("ed") || ends("ing")) && vowelInStem()) {
            k = j
            if (ends("at")) {
                setTo("ate")
            } else if (ends("bl")) {
                setTo("ble")
            } else if (ends("iz")) {
                setTo("ize")
            } else if (doubleC(k)) {
                k--
                val ch = b[k]
                if (ch == 'l' || ch == 's' || ch == 'z') k++
            } else if (m() == 1 && cvc(k)) {
                setTo("e")
            }
        }
    }

    /** Terminal y to i when there is another vowel in the stem. */
    private fun step2() {
        if (ends("y") && vowelInStem()) b[k] = 'i'
    }

    /** Double suffixes to single ones. */
    private fun step3() {
        if (k == 0) return
        val pairs = when (b[k - 1]) {
            'a' -> STEP3_A
            'c' -> STEP3_C
            'e' -> STEP3_E
            'l' -> STEP3_L
            'o' -> STEP3_O
            's' -> STEP3_S
            't' -> STEP3_T
            'g' -> STEP3_G
            else -> return
        }
        replaceFirstEnding(pairs)
    }

    /** -ic-, -full, -ness and similar. */
    private fun step4() {
        val pairs = when (b[k]) {
            'e' -> STEP4_E
            'i' -> STEP4_I
            'l' -> STEP4_L
            's' -> STEP4_S
            else -> return
        }
        replaceFirstEnding(pairs)
    }

    private fun replaceFirstEnding(pairs: Array<String>) {
        var i = 0
        while (i < pairs.size) {
            if (ends(pairs[i])) {
                r(pairs[i + 1])
                return
            }
            i += 2
        }
    }

    /** Removes -ant, -ence and similar when the measure is above 1. */
    private fun step5() {
        if (k == 0) return
        val matched = when (b[k - 1]) {
            'a' -> ends("al")
            'c' -> ends("ance") || ends("ence")
            'e' -> ends("er")
            'i' -> ends("ic")
            'l' -> ends("able") || ends("ible")
            'n' -> ends("ant") || ends("ement") || ends("ment") || ends("ent")
            'o' -> (ends("ion") && j >= 0 && (b[j] == 's' || b[j] == 't')) || ends("ou")
            's' -> ends("ism")
            't' -> ends("ate") || ends("iti")
            'u' -> ends("ous")
            'v' -> ends("ive")
            'z' -> ends("ize")
            else -> false
        }
        if (matched && m() > 1) k = j
    }

    /** Removes a final -e and reduces -ll when the measure allows. */
    private fun step6() {
        j = k
        if (b[k] == 'e') {
            val a = m()
            if (a > 1 || (a == 1 && !cvc(k - 1))) k--
        }
        if (b[k] == 'l' && doubleC(k) && m() > 1) k--
    }

    private companion object {
        val STEP3_A = arrayOf("ational", "ate", "tional", "tion")
        val STEP3_C = arrayOf("enci", "ence", "anci", "ance")
        val STEP3_E = arrayOf("izer", "ize")
        val STEP3_L = arrayOf("bli", "ble", "alli", "al", "entli", "ent", "eli", "e", "ousli", "ous")
        val STEP3_O = arrayOf("ization", "ize", "ation", "ate", "ator", "ate")
        val STEP3_S = arrayOf("alism", "al", "iveness", "ive", "fulness", "ful", "ousness", "ous")
        val STEP3_T = arrayOf("aliti", "al", "iviti", "ive", "biliti", "ble")
        val STEP3_G = arrayOf("logi", "log")
        val STEP4_E = arrayOf("icate", "ic", "ative", "", "alize", "al")
        val STEP4_I = arrayOf("iciti", "ic")
        val STEP4_L = arrayOf("ical", "ic", "ful", "")
        val STEP4_S = arrayOf("ness", "")
    }
}
