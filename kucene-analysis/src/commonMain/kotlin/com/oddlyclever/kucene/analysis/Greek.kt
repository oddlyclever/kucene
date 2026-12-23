package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.charCount
import com.oddlyclever.kucene.codePointAt
import com.oddlyclever.kucene.lowercaseLikeLucene

/**
 * Default Greek stop words matching Apache Lucene's `GreekAnalyzer.getDefaultStopSet()`.
 */
public val GreekStopWords: Set<String> = setOf(
    "ο", "η", "το", "οι", "τα", "του", "τησ", "των", "τον", "την", "και", "κι", "κ", "ειμαι",
    "εισαι", "ειναι", "ειμαστε", "ειστε", "στο", "στον", "στη", "στην", "μα", "αλλα", "απο",
    "για", "προσ", "με", "σε", "ωσ", "παρα", "αντι", "κατα", "μετα", "θα", "να", "δε", "δεν",
    "μη", "μην", "επι", "ενω", "εαν", "αν", "τοτε", "που", "πωσ", "ποιοσ", "ποια", "ποιο",
    "ποιοι", "ποιεσ", "ποιων", "ποιουσ", "αυτοσ", "αυτη", "αυτο", "αυτοι", "αυτων", "αυτουσ",
    "αυτεσ", "αυτα", "εκεινοσ", "εκεινη", "εκεινο", "εκεινοι", "εκεινεσ", "εκεινα", "εκεινων",
    "εκεινουσ", "οπωσ", "ομωσ", "ισωσ", "οσο", "οτι",
)

/**
 * Normalizes Greek text to lowercase, strips Greek vowel diacritics (tonos/dialytika), and folds
 * final sigma (`ς`) to regular sigma (`σ`), matching Apache Lucene's `GreekLowerCaseFilter`.
 */
public object GreekLowerCaseFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val folded = lowerCase(token.term)
        if (folded == token.term) token else token.copy(term = folded)
    }

    internal fun lowerCase(text: String): String {
        val len = text.length
        val out = StringBuilder(len)
        var i = 0
        while (i < len) {
            val cp = codePointAt(text, i)
            val step = charCount(cp)
            val mapped = when (cp) {
                0x03C2 -> '\u03C3' // ς -> σ
                0x0386, 0x03AC -> '\u03B1' // Ά, ά -> α
                0x0388, 0x03AD -> '\u03B5' // Έ, έ -> ε
                0x0389, 0x03AE -> '\u03B7' // Ή, ή -> η
                0x038A, 0x03AA, 0x03AF, 0x03CA, 0x0390 -> '\u03B9' // Ί, Ϊ, ί, ϊ, ΐ -> ι
                0x038E, 0x03AB, 0x03CD, 0x03CB, 0x03B0 -> '\u03C5' // Ύ, Ϋ, ύ, ϋ, ΰ -> υ
                0x038C, 0x03CC -> '\u03BF' // Ό, ό -> ο
                0x038F, 0x03CE -> '\u03C9' // Ώ, ώ -> ω
                0x03A2 -> '\u03C2' // reserved code point -> ς
                else -> null
            }
            if (mapped != null) {
                out.append(mapped)
            } else {
                out.append(lowercaseLikeLucene(text.substring(i, i + step)))
            }
            i += step
        }
        return out.toString()
    }
}

/**
 * Light stemmer filter for Greek matching Apache Lucene's `GreekStemFilter` (expects input
 * casefolded and diacritic-stripped via [GreekLowerCaseFilter]).
 */
public class GreekStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) {
            token
        } else {
            val stemmed = stem(token.term)
            if (stemmed == token.term) token else token.copy(term = stemmed)
        }
    }

    internal fun stem(word: String): String {
        if (word.length < 4) return word
        val s = word.toCharArray()
        var len = s.size
        val origLen = len
        len = rule0(s, len)
        len = rule1(s, len)
        len = rule2(s, len)
        len = rule3(s, len)
        len = rule4(s, len)
        len = rule5(s, len)
        len = rule6(s, len)
        len = rule7(s, len)
        len = rule8(s, len)
        len = rule9(s, len)
        len = rule10(s, len)
        len = rule11(s, len)
        len = rule12(s, len)
        len = rule13(s, len)
        len = rule14(s, len)
        len = rule15(s, len)
        len = rule16(s, len)
        len = rule17(s, len)
        len = rule18(s, len)
        len = rule19(s, len)
        len = rule20(s, len)
        if (len == origLen) len = rule21(s, len)
        len = rule22(s, len)
        return s.concatToString(0, len)
    }

    private fun rule0(s: CharArray, len: Int): Int {
        if (len > 9 && (endsWith(s, len, "καθεστωτοσ") || endsWith(s, len, "καθεστωτων"))) {
            return len - 4
        }
        if (len > 8 && (endsWith(s, len, "γεγονοτοσ") || endsWith(s, len, "γεγονοτων"))) {
            return len - 4
        }
        if (len > 8 && endsWith(s, len, "καθεστωτα")) return len - 3
        if (len > 7 && (endsWith(s, len, "τατογιου") || endsWith(s, len, "τατογιων"))) return len - 4
        if (len > 7 && endsWith(s, len, "γεγονοτα")) return len - 3
        if (len > 7 && endsWith(s, len, "καθεστωσ")) return len - 2
        if ((len > 6 && endsWith(s, len, "σκαγιου")) ||
            endsWith(s, len, "σκαγιων") ||
            endsWith(s, len, "ολογιου") ||
            endsWith(s, len, "ολογιων") ||
            endsWith(s, len, "κρεατοσ") ||
            endsWith(s, len, "κρεατων") ||
            endsWith(s, len, "περατοσ") ||
            endsWith(s, len, "περατων") ||
            endsWith(s, len, "τερατοσ") ||
            endsWith(s, len, "τερατων")
        ) {
            return len - 4
        }
        if (len > 6 && endsWith(s, len, "τατογια")) return len - 3
        if (len > 6 && endsWith(s, len, "γεγονοσ")) return len - 2
        if (len > 5 && (
                endsWith(s, len, "φαγιου") ||
                    endsWith(s, len, "φαγιων") ||
                    endsWith(s, len, "σογιου") ||
                    endsWith(s, len, "σογιων")
                )
        ) {
            return len - 4
        }
        if (len > 5 && (
                endsWith(s, len, "σκαγια") ||
                    endsWith(s, len, "ολογια") ||
                    endsWith(s, len, "κρεατα") ||
                    endsWith(s, len, "περατα") ||
                    endsWith(s, len, "τερατα")
                )
        ) {
            return len - 3
        }
        if (len > 4 && (
                endsWith(s, len, "φαγια") ||
                    endsWith(s, len, "σογια") ||
                    endsWith(s, len, "φωτοσ") ||
                    endsWith(s, len, "φωτων")
                )
        ) {
            return len - 3
        }
        if (len > 4 && (
                endsWith(s, len, "κρεασ") ||
                    endsWith(s, len, "περασ") ||
                    endsWith(s, len, "τερασ")
                )
        ) {
            return len - 2
        }
        if (len > 3 && endsWith(s, len, "φωτα")) return len - 2
        if (len > 2 && endsWith(s, len, "φωσ")) return len - 1
        return len
    }

    private fun rule1(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 4 && (endsWith(s, len, "αδεσ") || endsWith(s, len, "αδων"))) {
            len -= 4
            if (!(
                    endsWith(s, len, "οκ") ||
                        endsWith(s, len, "μαμ") ||
                        endsWith(s, len, "μαν") ||
                        endsWith(s, len, "μπαμπ") ||
                        endsWith(s, len, "πατερ") ||
                        endsWith(s, len, "γιαγι") ||
                        endsWith(s, len, "νταντ") ||
                        endsWith(s, len, "κυρ") ||
                        endsWith(s, len, "θει") ||
                        endsWith(s, len, "πεθερ")
                    )
            ) {
                len += 2
            }
        }
        return len
    }

    private fun rule2(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 4 && (endsWith(s, len, "εδεσ") || endsWith(s, len, "εδων"))) {
            len -= 4
            if (endsWith(s, len, "οπ") ||
                endsWith(s, len, "ιπ") ||
                endsWith(s, len, "εμπ") ||
                endsWith(s, len, "υπ") ||
                endsWith(s, len, "γηπ") ||
                endsWith(s, len, "δαπ") ||
                endsWith(s, len, "κρασπ") ||
                endsWith(s, len, "μιλ")
            ) {
                len += 2
            }
        }
        return len
    }

    private fun rule3(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 5 && (endsWith(s, len, "ουδεσ") || endsWith(s, len, "ουδων"))) {
            len -= 5
            if (endsWith(s, len, "αρκ") ||
                endsWith(s, len, "καλιακ") ||
                endsWith(s, len, "πεταλ") ||
                endsWith(s, len, "λιχ") ||
                endsWith(s, len, "πλεξ") ||
                endsWith(s, len, "σκ") ||
                endsWith(s, len, "σ") ||
                endsWith(s, len, "φλ") ||
                endsWith(s, len, "φρ") ||
                endsWith(s, len, "βελ") ||
                endsWith(s, len, "λουλ") ||
                endsWith(s, len, "χν") ||
                endsWith(s, len, "σπ") ||
                endsWith(s, len, "τραγ") ||
                endsWith(s, len, "φε")
            ) {
                len += 3
            }
        }
        return len
    }

    private fun rule4(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 3 && (endsWith(s, len, "εωσ") || endsWith(s, len, "εων"))) {
            len -= 3
            if (containsSlice(EXC4, s, len)) len++
        }
        return len
    }

    private fun rule5(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 2 && endsWith(s, len, "ια")) {
            len -= 2
            if (endsWithVowel(s, len)) len++
        } else if (len > 3 && (endsWith(s, len, "ιου") || endsWith(s, len, "ιων"))) {
            len -= 3
            if (endsWithVowel(s, len)) len++
        }
        return len
    }

    private fun rule6(s: CharArray, curLen: Int): Int {
        var len = curLen
        var removed = false
        if (len > 3 && (endsWith(s, len, "ικα") || endsWith(s, len, "ικο"))) {
            len -= 3
            removed = true
        } else if (len > 4 && (endsWith(s, len, "ικου") || endsWith(s, len, "ικων"))) {
            len -= 4
            removed = true
        }
        if (removed && (endsWithVowel(s, len) || containsSlice(EXC6, s, len))) len += 2
        return len
    }

    private fun rule7(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len == 5 && endsWith(s, len, "αγαμε")) return len - 1
        if (len > 7 && endsWith(s, len, "ηθηκαμε")) {
            len -= 7
        } else if (len > 6 && endsWith(s, len, "ουσαμε")) {
            len -= 6
        } else if (len > 5 && (
                endsWith(s, len, "αγαμε") ||
                    endsWith(s, len, "ησαμε") ||
                    endsWith(s, len, "ηκαμε")
                )
        ) {
            len -= 5
        }
        if (len > 3 && endsWith(s, len, "αμε")) {
            len -= 3
            if (containsSlice(EXC7, s, len)) len += 2
        }
        return len
    }

    private fun rule8(s: CharArray, curLen: Int): Int {
        var len = curLen
        var removed = false
        if (len > 8 && endsWith(s, len, "ιουντανε")) {
            len -= 8
            removed = true
        } else if ((len > 7 && endsWith(s, len, "ιοντανε")) ||
            endsWith(s, len, "ουντανε") ||
            endsWith(s, len, "ηθηκανε")
        ) {
            len -= 7
            removed = true
        } else if ((len > 6 && endsWith(s, len, "ιοτανε")) ||
            endsWith(s, len, "οντανε") ||
            endsWith(s, len, "ουσανε")
        ) {
            len -= 6
            removed = true
        } else if ((len > 5 && endsWith(s, len, "αγανε")) ||
            endsWith(s, len, "ησανε") ||
            endsWith(s, len, "οτανε") ||
            endsWith(s, len, "ηκανε")
        ) {
            len -= 5
            removed = true
        }
        if (removed && containsSlice(EXC8A, s, len)) {
            len += 4
            s[len - 4] = 'α'
            s[len - 3] = 'γ'
            s[len - 2] = 'α'
            s[len - 1] = 'ν'
        }
        if (len > 3 && endsWith(s, len, "ανε")) {
            len -= 3
            if (endsWithVowelNoY(s, len) || containsSlice(EXC8B, s, len)) {
                len += 2
            }
        }
        return len
    }

    private fun rule9(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 5 && endsWith(s, len, "ησετε")) len -= 5
        if (len > 3 && endsWith(s, len, "ετε")) {
            len -= 3
            if (containsSlice(EXC9, s, len) ||
                endsWithVowelNoY(s, len) ||
                endsWith(s, len, "οδ") ||
                endsWith(s, len, "αιρ") ||
                endsWith(s, len, "φορ") ||
                endsWith(s, len, "ταθ") ||
                endsWith(s, len, "διαθ") ||
                endsWith(s, len, "σχ") ||
                endsWith(s, len, "ενδ") ||
                endsWith(s, len, "ευρ") ||
                endsWith(s, len, "τιθ") ||
                endsWith(s, len, "υπερθ") ||
                endsWith(s, len, "ραθ") ||
                endsWith(s, len, "ενθ") ||
                endsWith(s, len, "ροθ") ||
                endsWith(s, len, "σθ") ||
                endsWith(s, len, "πυρ") ||
                endsWith(s, len, "αιν") ||
                endsWith(s, len, "συνδ") ||
                endsWith(s, len, "συν") ||
                endsWith(s, len, "συνθ") ||
                endsWith(s, len, "χωρ") ||
                endsWith(s, len, "πον") ||
                endsWith(s, len, "βρ") ||
                endsWith(s, len, "καθ") ||
                endsWith(s, len, "ευθ") ||
                endsWith(s, len, "εκθ") ||
                endsWith(s, len, "νετ") ||
                endsWith(s, len, "ρον") ||
                endsWith(s, len, "αρκ") ||
                endsWith(s, len, "βαρ") ||
                endsWith(s, len, "βολ") ||
                endsWith(s, len, "ωφελ")
            ) {
                len += 2
            }
        }
        return len
    }

    private fun rule10(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 5 && (endsWith(s, len, "οντασ") || endsWith(s, len, "ωντασ"))) {
            len -= 5
            if (len == 3 && endsWith(s, len, "αρχ")) {
                len += 3
                s[len - 3] = 'ο'
            }
            if (endsWith(s, len, "κρε")) {
                len += 3
                s[len - 3] = 'ω'
            }
        }
        return len
    }

    private fun rule11(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 6 && endsWith(s, len, "ομαστε")) {
            len -= 6
            if (len == 2 && endsWith(s, len, "ον")) {
                len += 5
            }
        } else if (len > 7 && endsWith(s, len, "ιομαστε")) {
            len -= 7
            if (len == 2 && endsWith(s, len, "ον")) {
                len += 5
                s[len - 5] = 'ο'
                s[len - 4] = 'μ'
                s[len - 3] = 'α'
                s[len - 2] = 'σ'
                s[len - 1] = 'τ'
            }
        }
        return len
    }

    private fun rule12(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 5 && endsWith(s, len, "ιεστε")) {
            len -= 5
            if (containsSlice(EXC12A, s, len)) len += 4
        }
        if (len > 4 && endsWith(s, len, "εστε")) {
            len -= 4
            if (containsSlice(EXC12B, s, len)) len += 3
        }
        return len
    }

    private fun rule13(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 6 && endsWith(s, len, "ηθηκεσ")) {
            len -= 6
        } else if (len > 5 && (endsWith(s, len, "ηθηκα") || endsWith(s, len, "ηθηκε"))) {
            len -= 5
        }
        var removed = false
        if (len > 4 && endsWith(s, len, "ηκεσ")) {
            len -= 4
            removed = true
        } else if (len > 3 && (endsWith(s, len, "ηκα") || endsWith(s, len, "ηκε"))) {
            len -= 3
            removed = true
        }
        if (removed && (
                containsSlice(EXC13, s, len) ||
                    endsWith(s, len, "σκωλ") ||
                    endsWith(s, len, "σκουλ") ||
                    endsWith(s, len, "ναρθ") ||
                    endsWith(s, len, "σφ") ||
                    endsWith(s, len, "οθ") ||
                    endsWith(s, len, "πιθ")
                )
        ) {
            len += 2
        }
        return len
    }

    private fun rule14(s: CharArray, curLen: Int): Int {
        var len = curLen
        var removed = false
        if (len > 5 && endsWith(s, len, "ουσεσ")) {
            len -= 5
            removed = true
        } else if (len > 4 && (endsWith(s, len, "ουσα") || endsWith(s, len, "ουσε"))) {
            len -= 4
            removed = true
        }
        if (removed && (
                containsSlice(EXC14, s, len) ||
                    endsWithVowel(s, len) ||
                    endsWith(s, len, "ποδαρ") ||
                    endsWith(s, len, "βλεπ") ||
                    endsWith(s, len, "πανταχ") ||
                    endsWith(s, len, "φρυδ") ||
                    endsWith(s, len, "μαντιλ") ||
                    endsWith(s, len, "μαλλ") ||
                    endsWith(s, len, "κυματ") ||
                    endsWith(s, len, "λαχ") ||
                    endsWith(s, len, "ληγ") ||
                    endsWith(s, len, "φαγ") ||
                    endsWith(s, len, "ομ") ||
                    endsWith(s, len, "πρωτ")
                )
        ) {
            len += 3
        }
        return len
    }

    private fun rule15(s: CharArray, curLen: Int): Int {
        var len = curLen
        var removed = false
        if (len > 4 && endsWith(s, len, "αγεσ")) {
            len -= 4
            removed = true
        } else if (len > 3 && (endsWith(s, len, "αγα") || endsWith(s, len, "αγε"))) {
            len -= 3
            removed = true
        }
        if (removed) {
            val cond1 = containsSlice(EXC15A, s, len) ||
                endsWith(s, len, "οφ") ||
                endsWith(s, len, "πελ") ||
                endsWith(s, len, "χορτ") ||
                endsWith(s, len, "λλ") ||
                endsWith(s, len, "σφ") ||
                endsWith(s, len, "ρπ") ||
                endsWith(s, len, "φρ") ||
                endsWith(s, len, "πρ") ||
                endsWith(s, len, "λοχ") ||
                endsWith(s, len, "σμην")
            val cond2 = containsSlice(EXC15B, s, len) || endsWith(s, len, "κολλ")
            if (cond1 && !cond2) len += 2
        }
        return len
    }

    private fun rule16(s: CharArray, curLen: Int): Int {
        var len = curLen
        var removed = false
        if (len > 4 && endsWith(s, len, "ησου")) {
            len -= 4
            removed = true
        } else if (len > 3 && (endsWith(s, len, "ησε") || endsWith(s, len, "ησα"))) {
            len -= 3
            removed = true
        }
        if (removed && containsSlice(EXC16, s, len)) len += 2
        return len
    }

    private fun rule17(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 4 && endsWith(s, len, "ηστε")) {
            len -= 4
            if (containsSlice(EXC17, s, len)) len += 3
        }
        return len
    }

    private fun rule18(s: CharArray, curLen: Int): Int {
        var len = curLen
        var removed = false
        if (len > 6 && (endsWith(s, len, "ησουνε") || endsWith(s, len, "ηθουνε"))) {
            len -= 6
            removed = true
        } else if (len > 4 && endsWith(s, len, "ουνε")) {
            len -= 4
            removed = true
        }
        if (removed && containsSlice(EXC18, s, len)) {
            len += 3
            s[len - 3] = 'ο'
            s[len - 2] = 'υ'
            s[len - 1] = 'ν'
        }
        return len
    }

    private fun rule19(s: CharArray, curLen: Int): Int {
        var len = curLen
        var removed = false
        if (len > 6 && (endsWith(s, len, "ησουμε") || endsWith(s, len, "ηθουμε"))) {
            len -= 6
            removed = true
        } else if (len > 4 && endsWith(s, len, "ουμε")) {
            len -= 4
            removed = true
        }
        if (removed && containsSlice(EXC19, s, len)) {
            len += 3
            s[len - 3] = 'ο'
            s[len - 2] = 'υ'
            s[len - 1] = 'μ'
        }
        return len
    }

    private fun rule20(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (len > 5 && (endsWith(s, len, "ματων") || endsWith(s, len, "ματοσ"))) {
            len -= 3
        } else if (len > 4 && endsWith(s, len, "ματα")) {
            len -= 2
        }
        return len
    }

    private fun rule21(s: CharArray, len: Int): Int {
        if (len > 9 && endsWith(s, len, "ιοντουσαν")) return len - 9
        if (len > 8 && (
                endsWith(s, len, "ιομασταν") ||
                    endsWith(s, len, "ιοσασταν") ||
                    endsWith(s, len, "ιουμαστε") ||
                    endsWith(s, len, "οντουσαν")
                )
        ) {
            return len - 8
        }
        if (len > 7 && (
                endsWith(s, len, "ιεμαστε") ||
                    endsWith(s, len, "ιεσαστε") ||
                    endsWith(s, len, "ιομουνα") ||
                    endsWith(s, len, "ιοσαστε") ||
                    endsWith(s, len, "ιοσουνα") ||
                    endsWith(s, len, "ιουνται") ||
                    endsWith(s, len, "ιουνταν") ||
                    endsWith(s, len, "ηθηκατε") ||
                    endsWith(s, len, "ομασταν") ||
                    endsWith(s, len, "οσασταν") ||
                    endsWith(s, len, "ουμαστε")
                )
        ) {
            return len - 7
        }
        if (len > 6 && (
                endsWith(s, len, "ιομουν") ||
                    endsWith(s, len, "ιονταν") ||
                    endsWith(s, len, "ιοσουν") ||
                    endsWith(s, len, "ηθειτε") ||
                    endsWith(s, len, "ηθηκαν") ||
                    endsWith(s, len, "ομουνα") ||
                    endsWith(s, len, "οσαστε") ||
                    endsWith(s, len, "οσουνα") ||
                    endsWith(s, len, "ουνται") ||
                    endsWith(s, len, "ουνταν") ||
                    endsWith(s, len, "ουσατε")
                )
        ) {
            return len - 6
        }
        if (len > 5 && (
                endsWith(s, len, "αγατε") ||
                    endsWith(s, len, "ιεμαι") ||
                    endsWith(s, len, "ιεται") ||
                    endsWith(s, len, "ιεσαι") ||
                    endsWith(s, len, "ιοταν") ||
                    endsWith(s, len, "ιουμα") ||
                    endsWith(s, len, "ηθεισ") ||
                    endsWith(s, len, "ηθουν") ||
                    endsWith(s, len, "ηκατε") ||
                    endsWith(s, len, "ησατε") ||
                    endsWith(s, len, "ησουν") ||
                    endsWith(s, len, "ομουν") ||
                    endsWith(s, len, "ονται") ||
                    endsWith(s, len, "ονταν") ||
                    endsWith(s, len, "οσουν") ||
                    endsWith(s, len, "ουμαι") ||
                    endsWith(s, len, "ουσαν")
                )
        ) {
            return len - 5
        }
        if (len > 4 && (
                endsWith(s, len, "αγαν") ||
                    endsWith(s, len, "αμαι") ||
                    endsWith(s, len, "ασαι") ||
                    endsWith(s, len, "αται") ||
                    endsWith(s, len, "ειτε") ||
                    endsWith(s, len, "εσαι") ||
                    endsWith(s, len, "εται") ||
                    endsWith(s, len, "ηδεσ") ||
                    endsWith(s, len, "ηδων") ||
                    endsWith(s, len, "ηθει") ||
                    endsWith(s, len, "ηκαν") ||
                    endsWith(s, len, "ησαν") ||
                    endsWith(s, len, "ησει") ||
                    endsWith(s, len, "ησεσ") ||
                    endsWith(s, len, "ομαι") ||
                    endsWith(s, len, "οταν")
                )
        ) {
            return len - 4
        }
        if (len > 3 && (
                endsWith(s, len, "αει") ||
                    endsWith(s, len, "εισ") ||
                    endsWith(s, len, "ηθω") ||
                    endsWith(s, len, "ησω") ||
                    endsWith(s, len, "ουν") ||
                    endsWith(s, len, "ουσ")
                )
        ) {
            return len - 3
        }
        if (len > 2 && (
                endsWith(s, len, "αν") ||
                    endsWith(s, len, "ασ") ||
                    endsWith(s, len, "αω") ||
                    endsWith(s, len, "ει") ||
                    endsWith(s, len, "εσ") ||
                    endsWith(s, len, "ησ") ||
                    endsWith(s, len, "οι") ||
                    endsWith(s, len, "οσ") ||
                    endsWith(s, len, "ου") ||
                    endsWith(s, len, "υσ") ||
                    endsWith(s, len, "ων")
                )
        ) {
            return len - 2
        }
        if (len > 1 && endsWithVowel(s, len)) return len - 1
        return len
    }

    private fun rule22(s: CharArray, len: Int): Int {
        if (endsWith(s, len, "εστερ") || endsWith(s, len, "εστατ")) return len - 5
        if (endsWith(s, len, "οτερ") ||
            endsWith(s, len, "οτατ") ||
            endsWith(s, len, "υτερ") ||
            endsWith(s, len, "υτατ") ||
            endsWith(s, len, "ωτερ") ||
            endsWith(s, len, "ωτατ")
        ) {
            return len - 4
        }
        return len
    }

    private fun containsSlice(set: Set<String>, s: CharArray, len: Int): Boolean =
        s.concatToString(0, len) in set

    private fun endsWith(s: CharArray, len: Int, suffix: String): Boolean {
        val sl = suffix.length
        if (sl > len) return false
        for (i in sl - 1 downTo 0) {
            if (s[len - (sl - i)] != suffix[i]) return false
        }
        return true
    }

    private fun endsWithVowel(s: CharArray, len: Int): Boolean {
        if (len == 0) return false
        return when (s[len - 1]) {
            'α', 'ε', 'η', 'ι', 'ο', 'υ', 'ω' -> true
            else -> false
        }
    }

    private fun endsWithVowelNoY(s: CharArray, len: Int): Boolean {
        if (len == 0) return false
        return when (s[len - 1]) {
            'α', 'ε', 'η', 'ι', 'ο', 'ω' -> true
            else -> false
        }
    }

    private companion object {
        val EXC4 = setOf("θ", "δ", "ελ", "γαλ", "ν", "π", "ιδ", "παρ")
        val EXC6 = setOf(
            "αλ", "αδ", "ενδ", "αμαν", "αμμοχαλ", "ηθ", "ανηθ", "αντιδ", "φυσ", "βρωμ", "γερ",
            "εξωδ", "καλπ", "καλλιν", "καταδ", "μουλ", "μπαν", "μπαγιατ", "μπολ", "μποσ", "νιτ",
            "ξικ", "συνομηλ", "πετσ", "πιτσ", "πικαντ", "πλιατσ", "ποστελν", "πρωτοδ", "σερτ",
            "συναδ", "τσαμ", "υποδ", "φιλον", "φυλοδ", "χασ",
        )
        val EXC7 = setOf("αναπ", "αποθ", "αποκ", "αποστ", "βουβ", "ξεθ", "ουλ", "πεθ", "πικρ", "ποτ", "σιχ", "χ")
        val EXC8A = setOf("τρ", "τσ")
        val EXC8B = setOf(
            "βετερ", "βουλκ", "βραχμ", "γ", "δραδουμ", "θ", "καλπουζ", "καστελ", "κορμορ",
            "λαοπλ", "μωαμεθ", "μ", "μουσουλμ", "ν", "ουλ", "π", "πελεκ", "πλ", "πολισ",
            "πορτολ", "σαρακατσ", "σουλτ", "τσαρλατ", "ορφ", "τσιγγ", "τσοπ", "φωτοστεφ", "χ",
            "ψυχοπλ", "αγ", "γαλ", "γερ", "δεκ", "διπλ", "αμερικαν", "ουρ", "πιθ", "πουριτ",
            "σ", "ζωντ", "ικ", "καστ", "κοπ", "λιχ", "λουθηρ", "μαιντ", "μελ", "σιγ", "σπ",
            "στεγ", "τραγ", "τσαγ", "φ", "ερ", "αδαπ", "αθιγγ", "αμηχ", "ανικ", "ανοργ",
            "απηγ", "απιθ", "ατσιγγ", "βασ", "βασκ", "βαθυγαλ", "βιομηχ", "βραχυκ", "διατ",
            "διαφ", "ενοργ", "θυσ", "καπνοβιομηχ", "καταγαλ", "κλιβ", "κοιλαρφ", "λιβ",
            "μεγλοβιομηχ", "μικροβιομηχ", "νταβ", "ξηροκλιβ", "ολιγοδαμ", "ολογαλ", "πενταρφ",
            "περηφ", "περιτρ", "πλατ", "πολυδαπ", "πολυμηχ", "στεφ", "ταβ", "τετ", "υπερηφ",
            "υποκοπ", "χαμηλοδαπ", "ψηλοταβ",
        )
        val EXC9 = setOf(
            "αβαρ", "βεν", "εναρ", "αβρ", "αδ", "αθ", "αν", "απλ", "βαρον", "ντρ", "σκ", "κοπ",
            "μπορ", "νιφ", "παγ", "παρακαλ", "σερπ", "σκελ", "συρφ", "τοκ", "υ", "δ", "εμ",
            "θαρρ", "θ",
        )
        val EXC12A = setOf("π", "απ", "συμπ", "ασυμπ", "ακαταπ", "αμεταμφ")
        val EXC12B = setOf("αλ", "αρ", "εκτελ", "ζ", "μ", "ξ", "παρακαλ", "προ", "νισ")
        val EXC13 = setOf("διαθ", "θ", "παρακαταθ", "προσθ", "συνθ")
        val EXC14 = setOf(
            "φαρμακ", "χαδ", "αγκ", "αναρρ", "βρομ", "εκλιπ", "λαμπιδ", "λεχ", "μ", "πατ", "ρ",
            "λ", "μεδ", "μεσαζ", "υποτειν", "αμ", "αιθ", "ανηκ", "δεσποζ", "ενδιαφερ", "δε",
            "δευτερευ", "καθαρευ", "πλε", "τσα",
        )
        val EXC15A = setOf(
            "αβαστ", "πολυφ", "αδηφ", "παμφ", "ρ", "ασπ", "αφ", "αμαλ", "αμαλλι", "ανυστ",
            "απερ", "ασπαρ", "αχαρ", "δερβεν", "δροσοπ", "ξεφ", "νεοπ", "νομοτ", "ολοπ", "ομοτ",
            "προστ", "προσωποπ", "συμπ", "συντ", "τ", "υποτ", "χαρ", "αειπ", "αιμοστ", "ανυπ",
            "αποτ", "αρτιπ", "διατ", "εν", "επιτ", "κροκαλοπ", "σιδηροπ", "λ", "ναυ", "ουλαμ",
            "ουρ", "π", "τρ", "μ",
        )
        val EXC15B = setOf("ψοφ", "ναυλοχ")
        val EXC16 = setOf("ν", "χερσον", "δωδεκαν", "ερημον", "μεγαλον", "επταν")
        val EXC17 = setOf("ασβ", "σβ", "αχρ", "χρ", "απλ", "αειμν", "δυσχρ", "ευχρ", "κοινοχρ", "παλιμψ")
        val EXC18 = setOf("ν", "ρ", "σπι", "στραβομουτσ", "κακομουτσ", "εξων")
        val EXC19 = setOf("παρασουσ", "φ", "χ", "ωριοπλ", "αζ", "αλλοσουσ", "ασουσ")
    }
}

/**
 * Greek [Analyzer]: [Uax29StandardTokenizer] -> [GreekLowerCaseFilter] -> [StopFilter] ->
 * [GreekStemFilter], matching Apache Lucene's `GreekAnalyzer`.
 */
public class GreekAnalyzer(
    private val stopWords: Set<String> = GreekStopWords,
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        GreekLowerCaseFilter,
        StopFilter(stopWords),
        GreekStemFilter(),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [GreekAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = GreekStopWords
    }
}
