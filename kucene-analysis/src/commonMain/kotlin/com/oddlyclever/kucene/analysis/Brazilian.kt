package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.lowercaseLikeLucene

/**
 * Default Brazilian Portuguese stop words matching Apache Lucene's
 * `BrazilianAnalyzer.getDefaultStopSet()`.
 */
public val BrazilianStopWords: Set<String> = setOf(
    "a", "ainda", "alem", "ambas", "ambos", "antes", "ao", "aonde", "aos", "apos", "aquele",
    "aqueles", "as", "assim", "com", "como", "contra", "contudo", "cuja", "cujas", "cujo", "cujos",
    "da", "das", "de", "dela", "dele", "deles", "demais", "depois", "desde", "desta", "deste",
    "dispoe", "dispoem", "diversa", "diversas", "diversos", "do", "dos", "durante", "e", "ela",
    "elas", "ele", "eles", "em", "entao", "entre", "essa", "essas", "esse", "esses", "esta",
    "estas", "este", "estes", "ha", "isso", "isto", "logo", "mais", "mas", "mediante", "menos",
    "mesma", "mesmas", "mesmo", "mesmos", "na", "nas", "nao", "nas", "nem", "nesse", "neste", "nos",
    "o", "os", "ou", "outra", "outras", "outro", "outros", "pelas", "pelas", "pelo", "pelos",
    "perante", "pois", "por", "porque", "portanto", "proprio", "propios", "quais", "qual",
    "qualquer", "quando", "quanto", "que", "quem", "quer", "se", "seja", "sem", "sendo", "seu",
    "seus", "sob", "sobre", "sua", "suas", "tal", "tambem", "teu", "teus", "toda", "todas", "todo",
    "todos", "tua", "tuas", "tudo", "um", "uma", "umas", "uns",
)

private class BrazilianStemmerImpl {
    private var ct: String = ""
    private var r1: String? = null
    private var r2: String? = null
    private var rv: String? = null

    fun stem(term: String): String? {
        ct = changeTerm(term)
        if (!isIndexable(ct)) return null
        if (!isStemmable(ct)) return ct

        r1 = getR1(ct)
        r2 = getR1(r1)
        rv = getRV(ct)

        var altered = step1()
        if (!altered) {
            altered = step2()
        }
        if (altered) {
            step3()
        } else {
            step4()
        }
        step5()
        return ct
    }

    private fun isStemmable(term: String): Boolean {
        for (i in term.indices) {
            if (!term[i].isLetter()) return false
        }
        return true
    }

    private fun isIndexable(term: String): Boolean = term.length in 3..29

    private fun isVowel(c: Char): Boolean =
        c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u'

    private fun getR1(value: String?): String? {
        if (value == null) return null
        val i = value.length - 1
        var j = 0
        while (j < i) {
            if (isVowel(value[j])) break
            j++
        }
        if (j >= i) return null
        while (j < i) {
            if (!isVowel(value[j])) break
            j++
        }
        if (j >= i) return null
        return value.substring(j + 1)
    }

    private fun getRV(value: String?): String? {
        if (value == null) return null
        val i = value.length - 1
        if (i > 0 && !isVowel(value[1])) {
            var j = 2
            while (j < i) {
                if (isVowel(value[j])) break
                j++
            }
            if (j < i) return value.substring(j + 1)
        }
        if (i > 1 && isVowel(value[0]) && isVowel(value[1])) {
            var j = 2
            while (j < i) {
                if (!isVowel(value[j])) break
                j++
            }
            if (j < i) return value.substring(j + 1)
        }
        if (i > 2) return value.substring(3)
        return null
    }

    private fun changeTerm(value: String): String {
        val lower = lowercaseLikeLucene(value)
        val sb = StringBuilder(lower.length)
        for (ch in lower) {
            sb.append(
                when (ch) {
                    'á', 'â', 'ã' -> 'a'
                    'é', 'ê' -> 'e'
                    'í' -> 'i'
                    'ó', 'ô', 'õ' -> 'o'
                    'ú', 'ü' -> 'u'
                    'ç' -> 'c'
                    'ñ' -> 'n'
                    else -> ch
                },
            )
        }
        var out = sb.toString()
        if (out.length < 2) return out
        if (out[0] in charArrayOf('"', '\'', '-', ',', ';', '.', '?', '!')) {
            out = out.substring(1)
        }
        if (out.length < 2) return out
        if (out[out.length - 1] in charArrayOf('-', ',', ';', '.', '?', '!', '\'', '"')) {
            out = out.substring(0, out.length - 1)
        }
        return out
    }

    private fun hasSuffix(value: String?, suffix: String): Boolean =
        value != null && value.length >= suffix.length && value.endsWith(suffix)

    private fun removeSuffix(value: String, toRemove: String): String =
        if (hasSuffix(value, toRemove)) value.substring(0, value.length - toRemove.length) else value

    private fun replaceSuffix(value: String, toReplace: String, changeTo: String): String {
        val base = removeSuffix(value, toReplace)
        return if (base == value) value else base + changeTo
    }

    private fun suffixPreceded(value: String?, suffix: String, preceded: String): Boolean {
        if (value == null || !hasSuffix(value, suffix)) return false
        return hasSuffix(removeSuffix(value, suffix), preceded)
    }

    private fun step1(): Boolean {
        if (hasSuffix(ct, "uciones") && hasSuffix(r2, "uciones")) {
            ct = replaceSuffix(ct, "uciones", "u")
            return true
        }
        if (ct.length >= 6) {
            if (hasSuffix(ct, "imentos") && hasSuffix(r2, "imentos")) {
                ct = removeSuffix(ct, "imentos")
                return true
            }
            if (hasSuffix(ct, "amentos") && hasSuffix(r2, "amentos")) {
                ct = removeSuffix(ct, "amentos")
                return true
            }
            if (hasSuffix(ct, "adores") && hasSuffix(r2, "adores")) {
                ct = removeSuffix(ct, "adores")
                return true
            }
            if (hasSuffix(ct, "adoras") && hasSuffix(r2, "adoras")) {
                ct = removeSuffix(ct, "adoras")
                return true
            }
            // Mirrors Lucene 10.6.0 BrazilianStemmer (result intentionally not reassigned to ct).
            if (hasSuffix(ct, "logias") && hasSuffix(r2, "logias")) {
                replaceSuffix(ct, "logias", "log")
                return true
            }
            if (hasSuffix(ct, "encias") && hasSuffix(r2, "encias")) {
                ct = replaceSuffix(ct, "encias", "ente")
                return true
            }
            if (hasSuffix(ct, "amente") && hasSuffix(r1, "amente")) {
                ct = removeSuffix(ct, "amente")
                return true
            }
            if (hasSuffix(ct, "idades") && hasSuffix(r2, "idades")) {
                ct = removeSuffix(ct, "idades")
                return true
            }
        }
        if (ct.length >= 5) {
            if (hasSuffix(ct, "acoes") && hasSuffix(r2, "acoes")) {
                ct = removeSuffix(ct, "acoes")
                return true
            }
            if (hasSuffix(ct, "imento") && hasSuffix(r2, "imento")) {
                ct = removeSuffix(ct, "imento")
                return true
            }
            if (hasSuffix(ct, "amento") && hasSuffix(r2, "amento")) {
                ct = removeSuffix(ct, "amento")
                return true
            }
            if (hasSuffix(ct, "adora") && hasSuffix(r2, "adora")) {
                ct = removeSuffix(ct, "adora")
                return true
            }
            if (hasSuffix(ct, "ismos") && hasSuffix(r2, "ismos")) {
                ct = removeSuffix(ct, "ismos")
                return true
            }
            if (hasSuffix(ct, "istas") && hasSuffix(r2, "istas")) {
                ct = removeSuffix(ct, "istas")
                return true
            }
            if (hasSuffix(ct, "logia") && hasSuffix(r2, "logia")) {
                ct = replaceSuffix(ct, "logia", "log")
                return true
            }
            if (hasSuffix(ct, "ucion") && hasSuffix(r2, "ucion")) {
                ct = replaceSuffix(ct, "ucion", "u")
                return true
            }
            if (hasSuffix(ct, "encia") && hasSuffix(r2, "encia")) {
                ct = replaceSuffix(ct, "encia", "ente")
                return true
            }
            if (hasSuffix(ct, "mente") && hasSuffix(r2, "mente")) {
                ct = removeSuffix(ct, "mente")
                return true
            }
            if (hasSuffix(ct, "idade") && hasSuffix(r2, "idade")) {
                ct = removeSuffix(ct, "idade")
                return true
            }
        }
        if (ct.length >= 4) {
            for (s in STEP1_LEN4_REMOVES) {
                if (hasSuffix(ct, s) && hasSuffix(r2, s)) {
                    ct = removeSuffix(ct, s)
                    return true
                }
            }
            if (hasSuffix(ct, "iras") && hasSuffix(rv, "iras") && suffixPreceded(ct, "iras", "e")) {
                ct = replaceSuffix(ct, "iras", "ir")
                return true
            }
        }
        if (ct.length >= 3) {
            for (s in STEP1_LEN3_REMOVES) {
                if (hasSuffix(ct, s) && hasSuffix(r2, s)) {
                    ct = removeSuffix(ct, s)
                    return true
                }
            }
            if (hasSuffix(ct, "ira") && hasSuffix(rv, "ira") && suffixPreceded(ct, "ira", "e")) {
                ct = replaceSuffix(ct, "ira", "ir")
                return true
            }
        }
        return false
    }

    private fun step2(): Boolean {
        val rv = this.rv ?: return false
        if (rv.length >= 7) {
            for (s in STEP2_LEN7) {
                if (hasSuffix(rv, s)) {
                    ct = removeSuffix(ct, s)
                    return true
                }
            }
        }
        if (rv.length >= 6) {
            for (s in STEP2_LEN6) {
                if (hasSuffix(rv, s)) {
                    ct = removeSuffix(ct, s)
                    return true
                }
            }
        }
        if (rv.length >= 5) {
            for (s in STEP2_LEN5) {
                if (hasSuffix(rv, s)) {
                    ct = removeSuffix(ct, s)
                    return true
                }
            }
        }
        if (rv.length >= 4) {
            for (s in STEP2_LEN4) {
                if (hasSuffix(rv, s)) {
                    ct = removeSuffix(ct, s)
                    return true
                }
            }
        }
        if (rv.length >= 3) {
            if (hasSuffix(rv, "ada")) {
                ct = removeSuffix(ct, "ada")
                return true
            }
            if (hasSuffix(rv, "ida")) {
                ct = removeSuffix(ct, "ida")
                return true
            }
            if (hasSuffix(rv, "ara")) {
                ct = removeSuffix(ct, "ara")
                return true
            }
            if (hasSuffix(rv, "era")) {
                ct = removeSuffix(ct, "era")
                return true
            }
            // Mirrors Lucene 10.6.0 BrazilianStemmer (checks "ira" in RV, removes "ava" from CT).
            if (hasSuffix(rv, "ira")) {
                ct = removeSuffix(ct, "ava")
                return true
            }
            for (s in STEP2_LEN3_TAIL) {
                if (hasSuffix(rv, s)) {
                    ct = removeSuffix(ct, s)
                    return true
                }
            }
        }
        if (rv.length >= 2) {
            for (s in STEP2_LEN2) {
                if (hasSuffix(rv, s)) {
                    ct = removeSuffix(ct, s)
                    return true
                }
            }
        }
        return false
    }

    private fun step3() {
        val rv = this.rv ?: return
        if (hasSuffix(rv, "i") && suffixPreceded(rv, "i", "c")) {
            ct = removeSuffix(ct, "i")
        }
    }

    private fun step4() {
        val rv = this.rv ?: return
        for (s in STEP4_SUFFIXES) {
            if (hasSuffix(rv, s)) {
                ct = removeSuffix(ct, s)
                return
            }
        }
    }

    private fun step5() {
        val rv = this.rv ?: return
        if (hasSuffix(rv, "e")) {
            if (suffixPreceded(rv, "e", "gu")) {
                ct = removeSuffix(ct, "e")
                ct = removeSuffix(ct, "u")
                return
            }
            if (suffixPreceded(rv, "e", "ci")) {
                ct = removeSuffix(ct, "e")
                ct = removeSuffix(ct, "i")
                return
            }
            ct = removeSuffix(ct, "e")
        }
    }

    private companion object {
        val STEP1_LEN4_REMOVES = arrayOf(
            "acao", "ezas", "icos", "icas", "ismo", "avel", "ivel",
            "ista", "osos", "osas", "ador", "ivas", "ivos",
        )
        val STEP1_LEN3_REMOVES = arrayOf("eza", "ico", "ica", "oso", "osa", "iva", "ivo")
        val STEP2_LEN7 = arrayOf("issemos", "essemos", "assemos", "ariamos", "eriamos", "iriamos")
        val STEP2_LEN6 = arrayOf(
            "iremos", "eremos", "aremos", "avamos", "iramos", "eramos", "aramos",
            "asseis", "esseis", "isseis", "arieis", "erieis", "irieis",
        )
        val STEP2_LEN5 = arrayOf(
            "irmos", "iamos", "armos", "ermos", "areis", "ereis", "ireis", "asses", "esses",
            "isses", "astes", "assem", "essem", "issem", "ardes", "erdes", "irdes", "ariam",
            "eriam", "iriam", "arias", "erias", "irias", "estes", "istes", "aveis",
        )
        val STEP2_LEN4 = arrayOf(
            "aria", "eria", "iria", "asse", "esse", "isse", "aste", "este", "iste", "arei",
            "erei", "irei", "aram", "eram", "iram", "avam", "arem", "erem", "irem", "ando",
            "endo", "indo", "arao", "erao", "irao", "adas", "idas", "aras", "eras", "iras",
            "avas", "ares", "eres", "ires", "ados", "idos", "amos", "emos", "imos", "ieis",
        )
        val STEP2_LEN3_TAIL = arrayOf("iam", "ado", "ido", "ias", "ais", "eis", "ear")
        val STEP2_LEN2 = arrayOf("ia", "ei", "am", "em", "ar", "er", "ir", "as", "es", "is", "eu", "iu", "ou")
        val STEP4_SUFFIXES = arrayOf("os", "a", "i", "o")
    }
}

/**
 * Stemmer filter for Brazilian Portuguese matching Apache Lucene's `BrazilianStemFilter`.
 */
public class BrazilianStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = BrazilianStemmerImpl()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) {
            token
        } else {
            val stemmed = stemmer.stem(token.term)
            if (stemmed != null && stemmed != token.term) token.copy(term = stemmed) else token
        }
    }
}

/**
 * Brazilian Portuguese [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [BrazilianStemFilter], matching Apache Lucene's `BrazilianAnalyzer`.
 */
public class BrazilianAnalyzer(
    private val stopWords: Set<String> = BrazilianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        BrazilianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [BrazilianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = BrazilianStopWords
    }
}
