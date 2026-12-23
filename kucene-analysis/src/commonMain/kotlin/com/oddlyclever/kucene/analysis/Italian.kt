package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Italian elision prefixes matching Apache Lucene's `ItalianAnalyzer.DEFAULT_ARTICLES`.
 */
public val ItalianDefaultArticles: Set<String> = setOf(
    "c", "l", "all", "dall", "dell", "nell", "sull", "coll", "pell", "gl", "agl",
    "dagl", "degl", "negl", "sugl", "un", "m", "t", "s", "v", "d",
)

/**
 * Default Italian stop words matching Apache Lucene's `ItalianAnalyzer.getDefaultStopSet()`.
 */
public val ItalianStopWords: Set<String> = setOf(
    "ad", "al", "allo", "ai", "agli", "all", "agl", "alla", "alle", "con", "col", "coi", "da",
    "dal", "dallo", "dai", "dagli", "dall", "dagl", "dalla", "dalle", "di", "del", "dello", "dei",
    "degli", "dell", "degl", "della", "delle", "in", "nel", "nello", "nei", "negli", "nell", "negl",
    "nella", "nelle", "su", "sul", "sullo", "sui", "sugli", "sull", "sugl", "sulla", "sulle",
    "per", "tra", "contro", "io", "tu", "lui", "lei", "noi", "voi", "loro", "mio", "mia", "miei",
    "mie", "tuo", "tua", "tuoi", "tue", "suo", "sua", "suoi", "sue", "nostro", "nostra", "nostri",
    "nostre", "vostro", "vostra", "vostri", "vostre", "mi", "ti", "ci", "vi", "lo", "la", "li",
    "le", "gli", "ne", "il", "un", "uno", "una", "ma", "ed", "se", "perché", "anche", "come",
    "dov", "dove", "che", "chi", "cui", "non", "più", "quale", "quanto", "quanti", "quanta",
    "quante", "quello", "quelli", "quella", "quelle", "questo", "questi", "questa", "queste",
    "si", "tutto", "tutti", "a", "c", "e", "i", "l", "o", "ho", "hai", "ha", "abbiamo", "avete",
    "hanno", "abbia", "abbiate", "abbiano", "avrò", "avrai", "avrà", "avremo", "avrete", "avranno",
    "avrei", "avresti", "avrebbe", "avremmo", "avreste", "avrebbero", "avevo", "avevi", "aveva",
    "avevamo", "avevate", "avevano", "ebbi", "avesti", "ebbe", "avemmo", "aveste", "ebbero",
    "avessi", "avesse", "avessimo", "avessero", "avendo", "avuto", "avuta", "avuti", "avute",
    "sono", "sei", "è", "siamo", "siete", "sia", "siate", "siano", "sarò", "sarai", "sarà",
    "saremo", "sarete", "saranno", "sarei", "saresti", "sarebbe", "saremmo", "sareste", "sarebbero",
    "ero", "eri", "era", "eravamo", "eravate", "erano", "fui", "fosti", "fu", "fummo", "foste",
    "furono", "fossi", "fosse", "fossimo", "fossero", "essendo", "faccio", "fai", "facciamo",
    "fanno", "faccia", "facciate", "facciano", "farò", "farai", "farà", "faremo", "farete",
    "faranno", "farei", "faresti", "farebbe", "faremmo", "fareste", "farebbero", "facevo", "facevi",
    "faceva", "facevamo", "facevate", "facevano", "feci", "facesti", "fece", "facemmo", "faceste",
    "fecero", "facessi", "facesse", "facessimo", "facessero", "facendo", "sto", "stai", "sta",
    "stiamo", "stanno", "stia", "stiate", "stiano", "starò", "starai", "starà", "staremo",
    "starete", "staranno", "starei", "staresti", "starebbe", "staremmo", "stareste", "starebbero",
    "stavo", "stavi", "stava", "stavamo", "stavate", "stavano", "stetti", "stesti", "stette",
    "stemmo", "steste", "stettero", "stessi", "stesse", "stessimo", "stessero", "stando",
)

/**
 * Light stemmer filter for Italian matching Apache Lucene's `ItalianLightStemFilter`
 * (Jacques Savoy).
 */
public class ItalianLightStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemItalianLight(token.term))
    }

    internal fun stemItalianLight(word: String): String {
        val len = word.length
        if (len < 6) return word
        val s = word.toCharArray()
        for (i in 0 until len) {
            when (s[i]) {
                'à', 'á', 'â', 'ä' -> s[i] = 'a'
                'ò', 'ó', 'ô', 'ö' -> s[i] = 'o'
                'è', 'é', 'ê', 'ë' -> s[i] = 'e'
                'ù', 'ú', 'û', 'ü' -> s[i] = 'u'
                'ì', 'í', 'î', 'ï' -> s[i] = 'i'
            }
        }
        val newLen = when (s[len - 1]) {
            'e' -> if (s[len - 2] == 'i' || s[len - 2] == 'h') len - 2 else len - 1
            'i' -> if (s[len - 2] == 'h' || s[len - 2] == 'i') len - 2 else len - 1
            'a' -> if (s[len - 2] == 'i') len - 2 else len - 1
            'o' -> if (s[len - 2] == 'i') len - 2 else len - 1
            else -> len
        }
        return s.concatToString(0, newLen)
    }
}

/**
 * Italian [Analyzer]: [Uax29StandardTokenizer] -> [ElisionFilter] -> [LowerCaseFilter] ->
 * [StopFilter] -> [ItalianLightStemFilter], matching Apache Lucene's `ItalianAnalyzer`.
 */
public class ItalianAnalyzer(
    private val stopWords: Set<String> = ItalianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
    private val articles: Set<String> = ItalianDefaultArticles,
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        ElisionFilter(articles),
        LowerCaseFilter,
        StopFilter(stopWords),
        ItalianLightStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [ItalianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = ItalianStopWords
    }
}
