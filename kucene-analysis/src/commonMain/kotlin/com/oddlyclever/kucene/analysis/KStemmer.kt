package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * English Krovetz stemmer (KStem) combining inflectional and derivational suffix stripping with
 * Lucene's dictionary, exception, conflation, and nationality tables, mirroring Apache Lucene's
 * `org.apache.lucene.analysis.en.KStemmer`.
 */
public class KStemmer {
    private data class DictEntry(
        val root: String?,
        val exception: Boolean,
    )

    private class WordBuffer {
        private var buf = CharArray(64)
        var length: Int = 0
            private set

        fun reset() {
            length = 0
        }

        fun reserve(required: Int) {
            if (required > buf.size) {
                var newCap = buf.size * 2
                while (newCap < required) newCap *= 2
                buf = buf.copyOf(newCap)
            }
        }

        fun setLength(newLength: Int) {
            length = newLength
        }

        fun charAt(index: Int): Char = buf[index]

        fun setCharAt(index: Int, ch: Char) {
            buf[index] = ch
        }

        fun unsafeWrite(ch: Char) {
            buf[length++] = ch
        }

        fun append(s: String) {
            reserve(length + s.length)
            for (i in s.indices) {
                buf[length++] = s[i]
            }
        }

        fun asString(): String = buf.concatToString(0, length)
    }

    private val word = WordBuffer()
    private var j: Int = 0
    private var k: Int = 0
    private var matchedEntry: DictEntry? = null
    private var result: String? = null

    /** Returns the stemmed form of [term] (`term` unchanged if short, non-alphabetic, or unchanged). */
    public fun stem(term: String): String {
        val len = term.length
        result = null
        k = len - 1
        if (k <= 1 || k >= MAX_WORD_LEN - 1) {
            return term
        }

        val direct = dictTable[term]
        if (direct != null) {
            return direct.root ?: term
        }

        word.reset()
        word.reserve(len + 10)
        for (i in 0 until len) {
            val ch = term[i]
            if (!isAlpha(ch)) return term
            word.unsafeWrite(ch)
        }

        matchedEntry = null
        while (true) {
            plural()
            if (matched()) break
            pastTense()
            if (matched()) break
            aspect()
            if (matched()) break
            ityEndings()
            if (matched()) break
            nessEndings()
            if (matched()) break
            ionEndings()
            if (matched()) break
            erAndOrEndings()
            if (matched()) break
            lyEndings()
            if (matched()) break
            alEndings()
            if (matched()) break
            wordInDict()
            iveEndings()
            if (matched()) break
            izeEndings()
            if (matched()) break
            mentEndings()
            if (matched()) break
            bleEndings()
            if (matched()) break
            ismEndings()
            if (matched()) break
            icEndings()
            if (matched()) break
            ncyEndings()
            if (matched()) break
            nceEndings()
            matched()
            break
        }

        val entry = matchedEntry
        if (entry != null) {
            result = entry.root
        }
        return result ?: word.asString()
    }

    private fun penultChar(): Char = word.charAt(k - 1)

    private fun isVowel(index: Int): Boolean = !isCons(index)

    private fun isCons(index: Int): Boolean {
        val ch = word.charAt(index)
        if (ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u') return false
        return if (ch != 'y' || index == 0) true else !isCons(index - 1)
    }

    private fun isAlpha(ch: Char): Boolean = ch in 'a'..'z'

    private fun stemLength(): Int = j + 1

    private fun endsIn(s: CharArray): Boolean {
        if (s.size > k) return false
        val r = word.length - s.size
        j = k
        var r1 = r
        for (i in s.indices) {
            if (s[i] != word.charAt(r1)) return false
            r1++
        }
        j = r - 1
        return true
    }

    private fun endsIn(a: Char, b: Char): Boolean {
        if (2 > k) return false
        if (word.charAt(k - 1) == a && word.charAt(k) == b) {
            j = k - 2
            return true
        }
        return false
    }

    private fun endsIn(a: Char, b: Char, c: Char): Boolean {
        if (3 > k) return false
        if (word.charAt(k - 2) == a && word.charAt(k - 1) == b && word.charAt(k) == c) {
            j = k - 3
            return true
        }
        return false
    }

    private fun endsIn(a: Char, b: Char, c: Char, d: Char): Boolean {
        if (4 > k) return false
        if (word.charAt(k - 3) == a &&
            word.charAt(k - 2) == b &&
            word.charAt(k - 1) == c &&
            word.charAt(k) == d
        ) {
            j = k - 4
            return true
        }
        return false
    }

    private fun wordInDict(): DictEntry? {
        matchedEntry?.let { return it }
        val e = dictTable[word.asString()]
        if (e != null && !e.exception) {
            matchedEntry = e
        }
        return e
    }

    private fun setSuffix(s: String) {
        word.setLength(j + 1)
        for (l in s.indices) {
            word.unsafeWrite(s[l])
        }
        k = j + s.length
    }

    private fun lookup(): Boolean {
        matchedEntry = dictTable[word.asString()]
        return matchedEntry != null
    }

    private fun matched(): Boolean = matchedEntry != null

    private fun doubleC(i: Int): Boolean {
        if (i < 1) return false
        if (word.charAt(i) != word.charAt(i - 1)) return false
        return isCons(i)
    }

    private fun vowelInStem(): Boolean {
        for (i in 0 until stemLength()) {
            if (isVowel(i)) return true
        }
        return false
    }

    private fun plural() {
        if (word.charAt(k) != 's') return
        if (endsIn('i', 'e', 's')) {
            word.setLength(j + 3)
            k--
            if (lookup()) return
            k++
            word.unsafeWrite('s')
            setSuffix("y")
            lookup()
        } else if (endsIn('e', 's')) {
            word.setLength(j + 2)
            k--

            val tryE = j > 0 && !(word.charAt(j) == 's' && word.charAt(j - 1) == 's')
            if (tryE && lookup()) return

            word.setLength(j + 1)
            k--
            if (lookup()) return

            word.unsafeWrite('e')
            k++
            if (!tryE) lookup()
        } else {
            if (word.length > 3 && penultChar() != 's' && !endsIn('o', 'u', 's')) {
                word.setLength(k)
                k--
                lookup()
            }
        }
    }

    private fun pastTense() {
        if (word.length <= 4) return

        if (endsIn('i', 'e', 'd')) {
            word.setLength(j + 3)
            k--
            if (lookup()) return
            k++
            word.unsafeWrite('d')
            setSuffix("y")
            lookup()
            return
        }

        if (endsIn('e', 'd') && vowelInStem()) {
            word.setLength(j + 2)
            k = j + 1

            val entry = wordInDict()
            if (entry != null && !entry.exception) return

            word.setLength(j + 1)
            k = j
            if (lookup()) return

            if (doubleC(k)) {
                word.setLength(k)
                k--
                if (lookup()) return
                word.unsafeWrite(word.charAt(k))
                k++
                lookup()
                return
            }

            if (word.charAt(0) == 'u' && word.charAt(1) == 'n') {
                word.unsafeWrite('e')
                word.unsafeWrite('d')
                k += 2
                return
            }

            word.setLength(j + 1)
            word.unsafeWrite('e')
            k = j + 1
        }
    }

    private fun aspect() {
        if (word.length <= 5) return

        if (endsIn('i', 'n', 'g') && vowelInStem()) {
            word.setCharAt(j + 1, 'e')
            word.setLength(j + 2)
            k = j + 1

            val entry = wordInDict()
            if (entry != null && !entry.exception) return

            word.setLength(k)
            k--
            if (lookup()) return

            if (doubleC(k)) {
                k--
                word.setLength(k + 1)
                if (lookup()) return
                word.unsafeWrite(word.charAt(k))
                k++
                lookup()
                return
            }

            if (j > 0 && isCons(j) && isCons(j - 1)) {
                k = j
                word.setLength(k + 1)
                return
            }

            word.setLength(j + 1)
            word.unsafeWrite('e')
            k = j + 1
        }
    }

    private fun ityEndings() {
        val oldK = k
        if (!endsIn('i', 't', 'y')) return

        word.setLength(j + 1)
        k = j
        if (lookup()) return
        word.unsafeWrite('e')
        k = j + 1
        if (lookup()) return
        word.setCharAt(j + 1, 'i')
        word.append("ty")
        k = oldK

        if (j > 0 && word.charAt(j - 1) == 'i' && word.charAt(j) == 'l') {
            word.setLength(j - 1)
            word.append("le")
            k = j
            lookup()
            return
        }

        if (j > 0 && word.charAt(j - 1) == 'i' && word.charAt(j) == 'v') {
            word.setLength(j + 1)
            word.unsafeWrite('e')
            k = j + 1
            lookup()
            return
        }

        if (j > 0 && word.charAt(j - 1) == 'a' && word.charAt(j) == 'l') {
            word.setLength(j + 1)
            k = j
            lookup()
            return
        }

        if (lookup()) return

        word.setLength(j + 1)
        k = j
    }

    private fun nceEndings() {
        val oldK = k
        if (!endsIn('n', 'c', 'e')) return

        val wordChar = word.charAt(j)
        if (wordChar != 'e' && wordChar != 'a') return
        word.setLength(j)
        word.unsafeWrite('e')
        k = j
        if (lookup()) return
        word.setLength(j)
        k = j - 1
        if (lookup()) return
        word.unsafeWrite(wordChar)
        word.append("nce")
        k = oldK
    }

    private fun nessEndings() {
        if (endsIn('n', 'e', 's', 's')) {
            word.setLength(j + 1)
            k = j
            if (word.charAt(j) == 'i') word.setCharAt(j, 'y')
            lookup()
        }
    }

    private fun ismEndings() {
        if (endsIn('i', 's', 'm')) {
            word.setLength(j + 1)
            k = j
            lookup()
        }
    }

    private fun mentEndings() {
        val oldK = k
        if (endsIn('m', 'e', 'n', 't')) {
            word.setLength(j + 1)
            k = j
            if (lookup()) return
            word.append("ment")
            k = oldK
        }
    }

    private fun izeEndings() {
        val oldK = k
        if (!endsIn('i', 'z', 'e')) return

        word.setLength(j + 1)
        k = j
        if (lookup()) return
        word.unsafeWrite('i')

        if (doubleC(j)) {
            word.setLength(j)
            k = j - 1
            if (lookup()) return
            word.unsafeWrite(word.charAt(j - 1))
        }

        word.setLength(j + 1)
        word.unsafeWrite('e')
        k = j + 1
        if (lookup()) return
        word.setLength(j + 1)
        word.append("ize")
        k = oldK
    }

    private fun ncyEndings() {
        if (!endsIn('n', 'c', 'y')) return
        if (word.charAt(j) != 'e' && word.charAt(j) != 'a') return
        word.setCharAt(j + 2, 't')
        word.setLength(j + 3)
        k = j + 2
        if (lookup()) return

        word.setCharAt(j + 2, 'c')
        word.unsafeWrite('e')
        k = j + 3
        lookup()
    }

    private fun bleEndings() {
        val oldK = k
        if (!endsIn('b', 'l', 'e')) return
        val wordChar = word.charAt(j)
        if (wordChar != 'a' && wordChar != 'i') return

        word.setLength(j)
        k = j - 1
        if (lookup()) return
        if (doubleC(k)) {
            word.setLength(k)
            k--
            if (lookup()) return
            k++
            word.unsafeWrite(word.charAt(k - 1))
        }
        word.setLength(j)
        word.unsafeWrite('e')
        k = j
        if (lookup()) return
        word.setLength(j)
        word.append("ate")
        k = j + 2
        if (lookup()) return
        word.setLength(j)
        word.unsafeWrite(wordChar)
        word.append("ble")
        k = oldK
    }

    private fun icEndings() {
        if (!endsIn('i', 'c')) return
        word.setLength(j + 3)
        word.append("al")
        k = j + 4
        if (lookup()) return

        word.setCharAt(j + 1, 'y')
        word.setLength(j + 2)
        k = j + 1
        if (lookup()) return

        word.setCharAt(j + 1, 'e')
        if (lookup()) return

        word.setLength(j + 1)
        k = j
        if (lookup()) return
        word.append("ic")
        k = j + 2
    }

    private fun ionEndings() {
        val oldK = k
        if (!endsIn('i', 'o', 'n')) return

        if (endsIn(IZATION)) {
            word.setLength(j + 3)
            word.unsafeWrite('e')
            k = j + 3
            lookup()
            return
        }

        if (endsIn(ITION)) {
            word.setLength(j + 1)
            word.unsafeWrite('e')
            k = j + 1
            if (lookup()) return
            word.setLength(j + 1)
            word.append("ition")
            k = oldK
        } else if (endsIn(ATION)) {
            word.setLength(j + 3)
            word.unsafeWrite('e')
            k = j + 3
            if (lookup()) return

            word.setLength(j + 1)
            word.unsafeWrite('e')
            k = j + 1
            if (lookup()) return

            word.setLength(j + 1)
            k = j
            if (lookup()) return

            word.setLength(j + 1)
            word.append("ation")
            k = oldK
        }

        if (endsIn(ICATION)) {
            word.setLength(j + 1)
            word.unsafeWrite('y')
            k = j + 1
            if (lookup()) return

            word.setLength(j + 1)
            word.append("ication")
            k = oldK
        }

        j = k - 3
        word.setLength(j + 1)
        word.unsafeWrite('e')
        k = j + 1
        if (lookup()) return

        word.setLength(j + 1)
        k = j
        if (lookup()) return

        word.setLength(j + 1)
        word.append("ion")
        k = oldK
    }

    private fun erAndOrEndings() {
        val oldK = k
        if (word.charAt(k) != 'r') return

        if (endsIn('i', 'z', 'e', 'r')) {
            word.setLength(j + 4)
            k = j + 3
            lookup()
            return
        }

        if (endsIn('e', 'r') || endsIn('o', 'r')) {
            val wordChar = word.charAt(j + 1)
            if (doubleC(j)) {
                word.setLength(j)
                k = j - 1
                if (lookup()) return
                word.unsafeWrite(word.charAt(j - 1))
            }

            if (word.charAt(j) == 'i') {
                word.setCharAt(j, 'y')
                word.setLength(j + 1)
                k = j
                if (lookup()) return
                word.setCharAt(j, 'i')
                word.unsafeWrite('e')
            }

            if (word.charAt(j) == 'e') {
                word.setLength(j)
                k = j - 1
                if (lookup()) return
                word.unsafeWrite('e')
            }

            word.setLength(j + 2)
            k = j + 1
            if (lookup()) return
            word.setLength(j + 1)
            k = j
            if (lookup()) return
            word.unsafeWrite('e')
            k = j + 1
            if (lookup()) return
            word.setLength(j + 1)
            word.unsafeWrite(wordChar)
            word.unsafeWrite('r')
            k = oldK
        }
    }

    private fun lyEndings() {
        val oldK = k
        if (!endsIn('l', 'y')) return

        word.setCharAt(j + 2, 'e')
        if (lookup()) return
        word.setCharAt(j + 2, 'y')

        word.setLength(j + 1)
        k = j
        if (lookup()) return

        if (j > 0 && word.charAt(j - 1) == 'a' && word.charAt(j) == 'l') return
        word.append("ly")
        k = oldK

        if (j > 0 && word.charAt(j - 1) == 'a' && word.charAt(j) == 'b') {
            word.setCharAt(j + 2, 'e')
            k = j + 2
            return
        }

        if (word.charAt(j) == 'i') {
            word.setLength(j)
            word.unsafeWrite('y')
            k = j
            if (lookup()) return
            word.setLength(j)
            word.append("ily")
            k = oldK
        }

        word.setLength(j + 1)
        k = j
    }

    private fun alEndings() {
        val oldK = k
        if (word.length < 4) return
        if (!endsIn('a', 'l')) return

        word.setLength(j + 1)
        k = j
        if (lookup()) return

        if (doubleC(j)) {
            word.setLength(j)
            k = j - 1
            if (lookup()) return
            word.unsafeWrite(word.charAt(j - 1))
        }

        word.setLength(j + 1)
        word.unsafeWrite('e')
        k = j + 1
        if (lookup()) return

        word.setLength(j + 1)
        word.append("um")
        k = j + 2
        if (lookup()) return

        word.setLength(j + 1)
        word.append("al")
        k = oldK

        if (j > 0 && word.charAt(j - 1) == 'i' && word.charAt(j) == 'c') {
            word.setLength(j - 1)
            k = j - 2
            if (lookup()) return

            word.setLength(j - 1)
            word.unsafeWrite('y')
            k = j - 1
            if (lookup()) return

            word.setLength(j - 1)
            word.append("ic")
            k = j
            lookup()
            return
        }

        if (word.charAt(j) == 'i') {
            word.setLength(j)
            k = j - 1
            if (lookup()) return
            word.append("ial")
            k = oldK
            lookup()
        }
    }

    private fun iveEndings() {
        val oldK = k
        if (!endsIn('i', 'v', 'e')) return

        word.setLength(j + 1)
        k = j
        if (lookup()) return

        word.unsafeWrite('e')
        k = j + 1
        if (lookup()) return
        word.setLength(j + 1)
        word.append("ive")
        if (j > 0 && word.charAt(j - 1) == 'a' && word.charAt(j) == 't') {
            word.setCharAt(j - 1, 'e')
            word.setLength(j)
            k = j - 1
            if (lookup()) return
            word.setLength(j - 1)
            if (lookup()) return

            word.append("ative")
            k = oldK
        }

        word.setCharAt(j + 2, 'o')
        word.setCharAt(j + 3, 'n')
        if (lookup()) return

        word.setCharAt(j + 2, 'v')
        word.setCharAt(j + 3, 'e')
        k = oldK
    }

    private companion object {
        const val MAX_WORD_LEN = 50
        val IZATION = "ization".toCharArray()
        val ITION = "ition".toCharArray()
        val ATION = "ation".toCharArray()
        val ICATION = "ication".toCharArray()

        val dictTable: HashMap<String, DictEntry> by lazy {
            val d = HashMap<String, DictEntry>(32768)
            for (w in KSTEM_EXCEPTION_WORDS.split(' ')) {
                if (w !in d) d[w] = DictEntry(w, true)
            }
            for (pair in KSTEM_DIRECT_CONFLATIONS.split(' ')) {
                val eq = pair.indexOf('=')
                val key = pair.substring(0, eq)
                val root = pair.substring(eq + 1)
                if (key !in d) d[key] = DictEntry(root, false)
            }
            for (pair in KSTEM_COUNTRY_NATIONALITY.split(' ')) {
                val eq = pair.indexOf('=')
                val key = pair.substring(0, eq)
                val root = pair.substring(eq + 1)
                if (key !in d) d[key] = DictEntry(root, false)
            }
            val defaultEntry = DictEntry(null, false)
            for (chunk in kstemDictChunks()) {
                for (w in chunk.split(' ')) {
                    if (w !in d) d[w] = defaultEntry
                }
            }
            d
        }
    }
}

/**
 * English Krovetz stem filter applying [KStemmer] to every lowercased non-excluded token,
 * mirroring Apache Lucene's `org.apache.lucene.analysis.en.KStemFilter`.
 */
public class KStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val stemmer = KStemmer()
        return tokens.map { token ->
            if (token.term in exclusions) {
                token
            } else {
                val stemmed = stemmer.stem(token.term)
                if (stemmed == token.term) token else token.copy(term = stemmed)
            }
        }
    }
}
