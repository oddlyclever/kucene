package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default German stop words matching Apache Lucene's `GermanAnalyzer.getDefaultStopSet()`.
 */
public val GermanStopWords: Set<String> = setOf(
    "aber", "alle", "allem", "allen", "aller", "alles", "als", "also", "am", "an", "ander",
    "andere", "anderem", "anderen", "anderer", "anderes", "anderm", "andern", "anderr", "anders",
    "auch", "auf", "aus", "bei", "bin", "bis", "bist", "da", "damit", "dann", "der", "den",
    "des", "dem", "die", "das", "daß", "derselbe", "derselben", "denselben", "desselben",
    "demselben", "dieselbe", "dieselben", "dasselbe", "dazu", "dein", "deine", "deinem",
    "deinen", "deiner", "deines", "denn", "derer", "dessen", "dich", "dir", "du", "dies",
    "diese", "diesem", "diesen", "dieser", "dieses", "doch", "dort", "durch", "ein", "eine",
    "einem", "einen", "einer", "eines", "einig", "einige", "einigem", "einigen", "einiger",
    "einiges", "einmal", "er", "ihn", "ihm", "es", "etwas", "euer", "eure", "eurem", "euren",
    "eurer", "eures", "für", "gegen", "gewesen", "hab", "habe", "haben", "hat", "hatte",
    "hatten", "hier", "hin", "hinter", "ich", "mich", "mir", "ihr", "ihre", "ihrem", "ihren",
    "ihrer", "ihres", "euch", "im", "in", "indem", "ins", "ist", "jede", "jedem", "jeden",
    "jeder", "jedes", "jene", "jenem", "jenen", "jener", "jenes", "jetzt", "kann", "kein",
    "keine", "keinem", "keinen", "keiner", "keines", "können", "könnte", "machen", "man",
    "manche", "manchem", "manchen", "mancher", "manches", "mein", "meine", "meinem", "meinen",
    "meiner", "meines", "mit", "muss", "musste", "nach", "nicht", "nichts", "noch", "nun",
    "nur", "ob", "oder", "ohne", "sehr", "sein", "seine", "seinem", "seinen", "seiner",
    "seines", "selbst", "sich", "sie", "ihnen", "sind", "so", "solche", "solchem", "solchen",
    "solcher", "solches", "soll", "sollte", "sondern", "sonst", "über", "um", "und", "uns",
    "unse", "unsem", "unsen", "unser", "unses", "unter", "viel", "vom", "von", "vor",
    "während", "war", "waren", "warst", "was", "weg", "weil", "weiter", "welche", "welchem",
    "welchen", "welcher", "welches", "wenn", "werde", "werden", "wie", "wieder", "will", "wir",
    "wird", "wirst", "wo", "wollen", "wollte", "würde", "würden", "zu", "zum", "zur", "zwar",
    "zwischen",
)

/**
 * Normalizes German umlauts, `ß -> ss`, and `ae`/`oe`/`ue` spelling variants matching Apache
 * Lucene's `GermanNormalizationFilter`.
 */
public object GermanNormalizationFilter : TokenFilter {
    private const val N = 0
    private const val V = 1
    private const val U = 2

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        token.copy(term = normalizeGerman(token.term))
    }

    internal fun normalizeGerman(word: String): String {
        val out = StringBuilder(word.length + 2)
        var state = N
        for (c in word) {
            when (c) {
                'a', 'o' -> {
                    out.append(c)
                    state = U
                }
                'u' -> {
                    out.append(c)
                    state = if (state == N) U else V
                }
                'e' -> {
                    if (state != U) out.append('e')
                    state = V
                }
                'i', 'q', 'y' -> {
                    out.append(c)
                    state = V
                }
                'ä' -> {
                    out.append('a')
                    state = V
                }
                'ö' -> {
                    out.append('o')
                    state = V
                }
                'ü' -> {
                    out.append('u')
                    state = V
                }
                'ß' -> {
                    out.append("ss")
                    state = N
                }
                else -> {
                    out.append(c)
                    state = N
                }
            }
        }
        return out.toString()
    }
}

/**
 * Light stemmer filter for German matching Apache Lucene's `GermanLightStemFilter`
 * (UniNE algorithm by Jacques Savoy).
 */
public class GermanLightStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemGermanLight(token.term))
    }

    internal fun stemGermanLight(word: String): String {
        val s = word.toCharArray()
        var len = s.size
        for (i in 0 until len) {
            when (s[i]) {
                'ä', 'à', 'á', 'â' -> s[i] = 'a'
                'ö', 'ò', 'ó', 'ô' -> s[i] = 'o'
                'ï', 'ì', 'í', 'î' -> s[i] = 'i'
                'ü', 'ù', 'ú', 'û' -> s[i] = 'u'
            }
        }
        len = step1(s, len)
        len = step2(s, len)
        return s.concatToString(0, len)
    }

    private fun stEnding(ch: Char): Boolean = when (ch) {
        'b', 'd', 'f', 'g', 'h', 'k', 'l', 'm', 'n', 't' -> true
        else -> false
    }

    private fun step1(s: CharArray, len: Int): Int {
        if (len > 5 && s[len - 3] == 'e' && s[len - 2] == 'r' && s[len - 1] == 'n') return len - 3
        if (len > 4 && s[len - 2] == 'e') {
            when (s[len - 1]) {
                'm', 'n', 'r', 's' -> return len - 2
            }
        }
        if (len > 3 && s[len - 1] == 'e') return len - 1
        if (len > 3 && s[len - 1] == 's' && stEnding(s[len - 2])) return len - 1
        return len
    }

    private fun step2(s: CharArray, len: Int): Int {
        if (len > 5 && s[len - 3] == 'e' && s[len - 2] == 's' && s[len - 1] == 't') return len - 3
        if (len > 4 && s[len - 2] == 'e' && (s[len - 1] == 'r' || s[len - 1] == 'n')) return len - 2
        if (len > 4 && s[len - 2] == 's' && s[len - 1] == 't' && stEnding(s[len - 3])) return len - 2
        return len
    }
}

/**
 * German [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [GermanNormalizationFilter] -> [GermanLightStemFilter], matching Apache Lucene's `GermanAnalyzer`.
 */
public class GermanAnalyzer(
    private val stopWords: Set<String> = GermanStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        GermanNormalizationFilter,
        GermanLightStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [GermanAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = GermanStopWords
    }
}

/**
 * Minimal stemmer filter for German matching Apache Lucene's `GermanMinimalStemFilter`
 * (*Morphologie et recherche d'information*, Jacques Savoy).
 */
public class GermanMinimalStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemGermanMinimal(token.term))
    }

    internal fun stemGermanMinimal(word: String): String {
        var len = word.length
        if (len < 5) return word
        val s = word.toCharArray()

        for (i in 0 until len) {
            when (s[i]) {
                'ä' -> s[i] = 'a'
                'ö' -> s[i] = 'o'
                'ü' -> s[i] = 'u'
            }
        }

        if (len > 6 && s[len - 3] == 'n' && s[len - 2] == 'e' && s[len - 1] == 'n') {
            return s.concatToString(0, len - 3)
        }

        if (len > 5) {
            when (s[len - 1]) {
                'n' -> if (s[len - 2] == 'e') return s.concatToString(0, len - 2)
                'e' -> if (s[len - 2] == 's') return s.concatToString(0, len - 2)
                's' -> if (s[len - 2] == 'e') return s.concatToString(0, len - 2)
                'r' -> if (s[len - 2] == 'e') return s.concatToString(0, len - 2)
            }
        }

        len = when (s[len - 1]) {
            'n', 'e', 's', 'r' -> len - 1
            else -> len
        }
        return s.concatToString(0, len)
    }
}

/**
 * German stemmer filter matching Apache Lucene's `GermanStemFilter` (Jörg Caumanns's
 * algorithm).
 */
public class GermanStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    /**
     * Pluggable stemmer strategy used by [GermanStemFilter], matching Apache Lucene's
     * `org.apache.lucene.analysis.de.GermanStemmer`.
     */
    public open class GermanStemmer {
        /** Returns the stemmed form of German [term]. */
        public open fun stem(term: String): String = defaultStem(term)

        internal companion object {
            fun defaultStem(term: String): String = defaultInstance.stemCaumanns(term)
            private val defaultInstance = GermanStemFilter()
        }
    }

    private var customStemmer: ((String) -> String)? = null

    /** Replaces the active stemmer with [stemmer], matching Lucene's `GermanStemFilter.setStemmer`. */
    public fun setStemmer(stemmer: GermanStemmer) {
        customStemmer = stemmer::stem
    }

    /** Replaces the active stemmer function with [stemmer]. */
    public fun setStemmer(stemmer: (String) -> String) {
        customStemmer = stemmer
    }

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) {
            token
        } else {
            val stemmed = customStemmer?.invoke(token.term) ?: stemCaumanns(token.term)
            token.copy(term = stemmed)
        }
    }

    internal fun stemCaumanns(termInput: String): String {
        val term = termInput.lowercase()
        for (ch in term) {
            if (!ch.isLetter()) return term
        }

        val buffer = ArrayList<Char>(term.length + 4)
        for (ch in term) buffer.add(ch)

        val substCount = substitute(buffer)
        strip(buffer, substCount)
        optimize(buffer, substCount)
        resubstitute(buffer)
        removeParticleDenotion(buffer)

        return CharArray(buffer.size) { buffer[it] }.concatToString()
    }

    private fun endsWith(buffer: List<Char>, suffix: String): Boolean {
        if (buffer.size < suffix.length) return false
        val offset = buffer.size - suffix.length
        for (i in suffix.indices) {
            if (buffer[offset + i] != suffix[i]) return false
        }
        return true
    }

    private fun substitute(buffer: MutableList<Char>): Int {
        var substCount = 0
        var c = 0
        while (c < buffer.size) {
            if (c > 0 && buffer[c] == buffer[c - 1]) {
                buffer[c] = '*'
            } else {
                when (buffer[c]) {
                    'ä' -> buffer[c] = 'a'
                    'ö' -> buffer[c] = 'o'
                    'ü' -> buffer[c] = 'u'
                    'ß' -> {
                        buffer[c] = 's'
                        buffer.add(c + 1, 's')
                        substCount++
                    }
                }
            }
            if (c < buffer.size - 1) {
                if (c < buffer.size - 2 && buffer[c] == 's' && buffer[c + 1] == 'c' && buffer[c + 2] == 'h') {
                    buffer[c] = '$'
                    buffer.removeAt(c + 2)
                    buffer.removeAt(c + 1)
                    substCount += 2
                } else if (buffer[c] == 'c' && buffer[c + 1] == 'h') {
                    buffer[c] = '§'
                    buffer.removeAt(c + 1)
                    substCount++
                } else if (buffer[c] == 'e' && buffer[c + 1] == 'i') {
                    buffer[c] = '%'
                    buffer.removeAt(c + 1)
                    substCount++
                } else if (buffer[c] == 'i' && buffer[c + 1] == 'e') {
                    buffer[c] = '&'
                    buffer.removeAt(c + 1)
                    substCount++
                } else if (buffer[c] == 'i' && buffer[c + 1] == 'g') {
                    buffer[c] = '#'
                    buffer.removeAt(c + 1)
                    substCount++
                } else if (buffer[c] == 's' && buffer[c + 1] == 't') {
                    buffer[c] = '!'
                    buffer.removeAt(c + 1)
                    substCount++
                }
            }
            c++
        }
        return substCount
    }

    private fun strip(buffer: MutableList<Char>, substCount: Int) {
        var doMore = true
        while (doMore && buffer.size > 3) {
            when {
                buffer.size + substCount > 5 && endsWith(buffer, "nd") -> {
                    buffer.removeAt(buffer.lastIndex)
                    buffer.removeAt(buffer.lastIndex)
                }
                buffer.size + substCount > 4 && endsWith(buffer, "em") -> {
                    buffer.removeAt(buffer.lastIndex)
                    buffer.removeAt(buffer.lastIndex)
                }
                buffer.size + substCount > 4 && endsWith(buffer, "er") -> {
                    buffer.removeAt(buffer.lastIndex)
                    buffer.removeAt(buffer.lastIndex)
                }
                buffer[buffer.lastIndex] == 'e' ||
                    buffer[buffer.lastIndex] == 's' ||
                    buffer[buffer.lastIndex] == 'n' ||
                    buffer[buffer.lastIndex] == 't' -> buffer.removeAt(buffer.lastIndex)
                else -> doMore = false
            }
        }
    }

    private fun optimize(buffer: MutableList<Char>, substCount: Int) {
        if (buffer.size > 5 && endsWith(buffer, "erin*")) {
            buffer.removeAt(buffer.lastIndex)
            strip(buffer, substCount)
        }
        if (buffer.isNotEmpty() && buffer[buffer.lastIndex] == 'z') {
            buffer[buffer.lastIndex] = 'x'
        }
    }

    private fun resubstitute(buffer: MutableList<Char>) {
        var c = 0
        while (c < buffer.size) {
            when (buffer[c]) {
                '*' -> buffer[c] = buffer[c - 1]
                '$' -> {
                    buffer[c] = 's'
                    buffer.add(c + 1, 'c')
                    buffer.add(c + 2, 'h')
                }
                '§' -> {
                    buffer[c] = 'c'
                    buffer.add(c + 1, 'h')
                }
                '%' -> {
                    buffer[c] = 'e'
                    buffer.add(c + 1, 'i')
                }
                '&' -> {
                    buffer[c] = 'i'
                    buffer.add(c + 1, 'e')
                }
                '#' -> {
                    buffer[c] = 'i'
                    buffer.add(c + 1, 'g')
                }
                '!' -> {
                    buffer[c] = 's'
                    buffer.add(c + 1, 't')
                }
            }
            c++
        }
    }

    private fun removeParticleDenotion(buffer: MutableList<Char>) {
        if (buffer.size > 4) {
            for (c in 0 until buffer.size - 3) {
                if (buffer[c] == 'g' && buffer[c + 1] == 'e' && buffer[c + 2] == 'g' && buffer[c + 3] == 'e') {
                    buffer.removeAt(c + 1)
                    buffer.removeAt(c)
                    return
                }
            }
        }
    }
}
