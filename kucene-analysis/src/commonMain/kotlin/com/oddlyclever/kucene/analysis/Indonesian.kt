package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Indonesian stop words matching Apache Lucene's
 * `IndonesianAnalyzer.getDefaultStopSet()`.
 */
public val IndonesianStopWords: Set<String> = setOf(
    "ada", "adanya", "adalah", "adapun", "agak", "agaknya", "agar", "akan", "akankah", "akhirnya",
    "aku", "akulah", "amat", "amatlah", "anda", "andalah", "antar", "diantaranya", "antara",
    "antaranya", "diantara", "apa", "apaan", "mengapa", "apabila", "apakah", "apalagi", "apatah",
    "atau", "ataukah", "ataupun", "bagai", "bagaikan", "sebagai", "sebagainya", "bagaimana",
    "bagaimanapun", "sebagaimana", "bagaimanakah", "bagi", "bahkan", "bahwa", "bahwasanya",
    "sebaliknya", "banyak", "sebanyak", "beberapa", "seberapa", "begini", "beginian",
    "beginikah", "beginilah", "sebegini", "begitu", "begitukah", "begitulah", "begitupun",
    "sebegitu", "belum", "belumlah", "sebelum", "sebelumnya", "sebenarnya", "berapa",
    "berapakah", "berapalah", "berapapun", "betulkah", "sebetulnya", "biasa", "biasanya", "bila",
    "bilakah", "bisa", "bisakah", "sebisanya", "boleh", "bolehkah", "bolehlah", "buat", "bukan",
    "bukankah", "bukanlah", "bukannya", "cuma", "percuma", "dahulu", "dalam", "dan", "dapat",
    "dari", "daripada", "dekat", "demi", "demikian", "demikianlah", "sedemikian", "dengan",
    "depan", "di", "dia", "dialah", "dini", "diri", "dirinya", "terdiri", "dong", "dulu",
    "enggak", "enggaknya", "entah", "entahlah", "terhadap", "terhadapnya", "hal", "hampir",
    "hanya", "hanyalah", "harus", "haruslah", "harusnya", "seharusnya", "hendak", "hendaklah",
    "hendaknya", "hingga", "sehingga", "ia", "ialah", "ibarat", "ingin", "inginkah", "inginkan",
    "ini", "inikah", "inilah", "itu", "itukah", "itulah", "jangan", "jangankan", "janganlah",
    "jika", "jikalau", "juga", "justru", "kala", "kalau", "kalaulah", "kalaupun", "kalian",
    "kami", "kamilah", "kamu", "kamulah", "kan", "kapan", "kapankah", "kapanpun",
    "dikarenakan", "karena", "karenanya", "ke", "kecil", "kemudian", "kenapa", "kepada",
    "kepadanya", "ketika", "seketika", "khususnya", "kini", "kinilah", "kiranya", "sekiranya",
    "kita", "kitalah", "kok", "lagi", "lagian", "selagi", "lah", "lain", "lainnya",
    "melainkan", "selaku", "lalu", "melalui", "terlalu", "lama", "lamanya", "selama",
    "selamanya", "lebih", "terlebih", "bermacam", "macam", "semacam", "maka", "makanya", "makin",
    "malah", "malahan", "mampu", "mampukah", "mana", "manakala", "manalagi", "masih", "masihkah",
    "semasih", "masing", "mau", "maupun", "semaunya", "memang", "mereka", "merekalah", "meski",
    "meskipun", "semula", "mungkin", "mungkinkah", "nah", "namun", "nanti", "nantinya", "nyaris",
    "oleh", "olehnya", "seorang", "seseorang", "pada", "padanya", "padahal", "paling",
    "sepanjang", "pantas", "sepantasnya", "sepantasnyalah", "para", "pasti", "pastilah", "per",
    "pernah", "pula", "pun", "merupakan", "rupanya", "serupa", "saat", "saatnya", "sesaat",
    "saja", "sajalah", "saling", "bersama", "sama", "sesama", "sambil", "sampai", "sana",
    "sangat", "sangatlah", "saya", "sayalah", "se", "sebab", "sebabnya", "sebuah", "tersebut",
    "tersebutlah", "sedang", "sedangkan", "sedikit", "sedikitnya", "segala", "segalanya",
    "segera", "sesegera", "sejak", "sejenak", "sekali", "sekalian", "sekalipun", "sesekali",
    "sekaligus", "sekarang", "sekitar", "sekitarnya", "sela", "selain", "selalu", "seluruh",
    "seluruhnya", "semakin", "sementara", "sempat", "semua", "semuanya", "sendiri",
    "sendirinya", "seolah", "seperti", "sepertinya", "sering", "seringnya", "serta", "siapa",
    "siapakah", "siapapun", "disini", "disinilah", "sini", "sinilah", "sesuatu", "sesuatunya",
    "suatu", "sesudah", "sesudahnya", "sudah", "sudahkah", "sudahlah", "supaya", "tadi",
    "tadinya", "tak", "tanpa", "setelah", "telah", "tentang", "tentu", "tentulah", "tentunya",
    "tertentu", "seterusnya", "tapi", "tetapi", "setiap", "tiap", "setidaknya", "tidak",
    "tidakkah", "tidaklah", "toh", "waduh", "wah", "wahai", "sewaktu", "walau", "walaupun",
    "wong", "yaitu", "yakni", "yang",
)

/**
 * Stemmer filter for Indonesian matching Apache Lucene's `IndonesianStemFilter`.
 */
public class IndonesianStemFilter(
    private val exclusions: Set<String> = emptySet(),
    private val stemDerivational: Boolean = true,
) : TokenFilter {
    private var numSyllables = 0
    private var flags = 0

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) {
            token
        } else {
            val stemmed = stem(token.term)
            if (stemmed == token.term) token else token.copy(term = stemmed)
        }
    }

    internal fun stem(word: String): String {
        if (word.isEmpty()) return word
        val text = word.toCharArray()
        var length = text.size
        flags = 0
        numSyllables = 0
        for (i in 0 until length) {
            if (isVowel(text[i])) numSyllables++
        }
        if (numSyllables > 2) length = removeParticle(text, length)
        if (numSyllables > 2) length = removePossessivePronoun(text, length)
        if (stemDerivational) length = stemDerivationalAffixes(text, length)
        return text.concatToString(0, length)
    }

    private fun stemDerivationalAffixes(text: CharArray, curLen: Int): Int {
        var length = curLen
        var oldLength = length
        if (numSyllables > 2) length = removeFirstOrderPrefix(text, length)
        if (oldLength != length) {
            oldLength = length
            if (numSyllables > 2) length = removeSuffix(text, length)
            if (oldLength != length && numSyllables > 2) {
                length = removeSecondOrderPrefix(text, length)
            }
        } else {
            if (numSyllables > 2) length = removeSecondOrderPrefix(text, length)
            if (numSyllables > 2) length = removeSuffix(text, length)
        }
        return length
    }

    private fun isVowel(ch: Char): Boolean = when (ch) {
        'a', 'e', 'i', 'o', 'u' -> true
        else -> false
    }

    private fun removeParticle(text: CharArray, length: Int): Int {
        if (endsWith(text, length, "kah") ||
            endsWith(text, length, "lah") ||
            endsWith(text, length, "pun")
        ) {
            numSyllables--
            return length - 3
        }
        return length
    }

    private fun removePossessivePronoun(text: CharArray, length: Int): Int {
        if (endsWith(text, length, "ku") || endsWith(text, length, "mu")) {
            numSyllables--
            return length - 2
        }
        if (endsWith(text, length, "nya")) {
            numSyllables--
            return length - 3
        }
        return length
    }

    private fun removeFirstOrderPrefix(text: CharArray, length: Int): Int {
        if (startsWith(text, length, "meng")) {
            flags = flags or REMOVED_MENG
            numSyllables--
            return deleteN(text, length, 4)
        }
        if (startsWith(text, length, "meny") && length > 4 && isVowel(text[4])) {
            flags = flags or REMOVED_MENG
            text[3] = 's'
            numSyllables--
            return deleteN(text, length, 3)
        }
        if (startsWith(text, length, "men")) {
            flags = flags or REMOVED_MENG
            numSyllables--
            return deleteN(text, length, 3)
        }
        if (startsWith(text, length, "mem")) {
            flags = flags or REMOVED_MENG
            numSyllables--
            return deleteN(text, length, 3)
        }
        if (startsWith(text, length, "me")) {
            flags = flags or REMOVED_MENG
            numSyllables--
            return deleteN(text, length, 2)
        }
        if (startsWith(text, length, "peng")) {
            flags = flags or REMOVED_PENG
            numSyllables--
            return deleteN(text, length, 4)
        }
        if (startsWith(text, length, "peny") && length > 4 && isVowel(text[4])) {
            flags = flags or REMOVED_PENG
            text[3] = 's'
            numSyllables--
            return deleteN(text, length, 3)
        }
        if (startsWith(text, length, "peny")) {
            flags = flags or REMOVED_PENG
            numSyllables--
            return deleteN(text, length, 4)
        }
        if (startsWith(text, length, "pen") && length > 3 && isVowel(text[3])) {
            flags = flags or REMOVED_PENG
            text[2] = 't'
            numSyllables--
            return deleteN(text, length, 2)
        }
        if (startsWith(text, length, "pen")) {
            flags = flags or REMOVED_PENG
            numSyllables--
            return deleteN(text, length, 3)
        }
        if (startsWith(text, length, "pem")) {
            flags = flags or REMOVED_PENG
            numSyllables--
            return deleteN(text, length, 3)
        }
        if (startsWith(text, length, "di")) {
            flags = flags or REMOVED_DI
            numSyllables--
            return deleteN(text, length, 2)
        }
        if (startsWith(text, length, "ter")) {
            flags = flags or REMOVED_TER
            numSyllables--
            return deleteN(text, length, 3)
        }
        if (startsWith(text, length, "ke")) {
            flags = flags or REMOVED_KE
            numSyllables--
            return deleteN(text, length, 2)
        }
        return length
    }

    private fun removeSecondOrderPrefix(text: CharArray, length: Int): Int {
        if (startsWith(text, length, "ber")) {
            flags = flags or REMOVED_BER
            numSyllables--
            return deleteN(text, length, 3)
        }
        if (length == 7 && startsWith(text, length, "belajar")) {
            flags = flags or REMOVED_BER
            numSyllables--
            return deleteN(text, length, 3)
        }
        if (startsWith(text, length, "be") &&
            length > 4 &&
            !isVowel(text[2]) &&
            text[3] == 'e' &&
            text[4] == 'r'
        ) {
            flags = flags or REMOVED_BER
            numSyllables--
            return deleteN(text, length, 2)
        }
        if (startsWith(text, length, "per")) {
            numSyllables--
            return deleteN(text, length, 3)
        }
        if (length == 7 && startsWith(text, length, "pelajar")) {
            numSyllables--
            return deleteN(text, length, 3)
        }
        if (startsWith(text, length, "pe")) {
            flags = flags or REMOVED_PE
            numSyllables--
            return deleteN(text, length, 2)
        }
        return length
    }

    private fun removeSuffix(text: CharArray, length: Int): Int {
        if (endsWith(text, length, "kan") &&
            (flags and REMOVED_KE) == 0 &&
            (flags and REMOVED_PENG) == 0 &&
            (flags and REMOVED_PE) == 0
        ) {
            numSyllables--
            return length - 3
        }
        if (endsWith(text, length, "an") &&
            (flags and REMOVED_DI) == 0 &&
            (flags and REMOVED_MENG) == 0 &&
            (flags and REMOVED_TER) == 0
        ) {
            numSyllables--
            return length - 2
        }
        if (endsWith(text, length, "i") &&
            !endsWith(text, length, "si") &&
            (flags and REMOVED_BER) == 0 &&
            (flags and REMOVED_KE) == 0 &&
            (flags and REMOVED_PENG) == 0
        ) {
            numSyllables--
            return length - 1
        }
        return length
    }

    private fun deleteN(s: CharArray, len: Int, n: Int): Int {
        if (len > n) {
            s.copyInto(s, destinationOffset = 0, startIndex = n, endIndex = len)
        }
        return len - n
    }

    private fun startsWith(s: CharArray, len: Int, prefix: String): Boolean {
        val pl = prefix.length
        if (len < pl) return false
        for (i in 0 until pl) {
            if (s[i] != prefix[i]) return false
        }
        return true
    }

    private fun endsWith(s: CharArray, len: Int, suffix: String): Boolean {
        val sl = suffix.length
        if (len < sl) return false
        val off = len - sl
        for (i in 0 until sl) {
            if (s[off + i] != suffix[i]) return false
        }
        return true
    }

    private companion object {
        const val REMOVED_KE = 1
        const val REMOVED_PENG = 2
        const val REMOVED_DI = 4
        const val REMOVED_MENG = 8
        const val REMOVED_TER = 16
        const val REMOVED_BER = 32
        const val REMOVED_PE = 64
    }
}

/**
 * Indonesian [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [IndonesianStemFilter], matching Apache Lucene's `IndonesianAnalyzer`.
 */
public class IndonesianAnalyzer(
    private val stopWords: Set<String> = IndonesianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        IndonesianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [IndonesianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = IndonesianStopWords
    }
}
