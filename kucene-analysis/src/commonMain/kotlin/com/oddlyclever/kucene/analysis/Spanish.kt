package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Spanish stop words matching Apache Lucene's `SpanishAnalyzer.getDefaultStopSet()`.
 */
public val SpanishStopWords: Set<String> = setOf(
    "de", "la", "que", "el", "en", "y", "a", "los", "del", "se", "las", "por", "un", "para",
    "con", "no", "una", "su", "al", "lo", "como", "más", "pero", "sus", "le", "ya", "o",
    "este", "sí", "porque", "esta", "entre", "cuando", "muy", "sin", "sobre", "también", "me",
    "hasta", "hay", "donde", "quien", "desde", "todo", "nos", "durante", "todos", "uno", "les",
    "ni", "contra", "otros", "ese", "eso", "ante", "ellos", "e", "esto", "mí", "antes",
    "algunos", "qué", "unos", "yo", "otro", "otras", "otra", "él", "tanto", "esa", "estos",
    "mucho", "quienes", "nada", "muchos", "cual", "poco", "ella", "estar", "estas", "algunas",
    "algo", "nosotros", "mi", "mis", "tú", "te", "ti", "tu", "tus", "ellas", "nosotras",
    "vosotros", "vosotras", "os", "mío", "mía", "míos", "mías", "tuyo", "tuya", "tuyos",
    "tuyas", "suyo", "suya", "suyos", "suyas", "nuestro", "nuestra", "nuestros", "nuestras",
    "vuestro", "vuestra", "vuestros", "vuestras", "esos", "esas", "estoy", "estás", "está",
    "estamos", "estáis", "están", "esté", "estés", "estemos", "estéis", "estén", "estaré",
    "estarás", "estará", "estaremos", "estaréis", "estarán", "estaría", "estarías",
    "estaríamos", "estaríais", "estarían", "estaba", "estabas", "estábamos", "estabais",
    "estaban", "estuve", "estuviste", "estuvo", "estuvimos", "estuvisteis", "estuvieron",
    "estuviera", "estuvieras", "estuviéramos", "estuvierais", "estuvieran", "estuviese",
    "estuvieses", "estuviésemos", "estuvieseis", "estuviesen", "estando", "estado", "estada",
    "estados", "estadas", "estad", "he", "has", "ha", "hemos", "habéis", "han", "haya",
    "hayas", "hayamos", "hayáis", "hayan", "habré", "habrás", "habrá", "habremos", "habréis",
    "habrán", "habría", "habrías", "habríamos", "habríais", "habrían", "había", "habías",
    "habíamos", "habíais", "habían", "hube", "hubiste", "hubo", "hubimos", "hubisteis",
    "hubieron", "hubiera", "hubieras", "hubiéramos", "hubierais", "hubieran", "hubiese",
    "hubieses", "hubiésemos", "hubieseis", "hubiesen", "habiendo", "habido", "habida",
    "habidos", "habidas", "soy", "eres", "es", "somos", "sois", "son", "sea", "seas",
    "seamos", "seáis", "sean", "seré", "serás", "será", "seremos", "seréis", "serán",
    "sería", "serías", "seríamos", "seríais", "serían", "era", "eras", "éramos", "erais",
    "eran", "fui", "fuiste", "fue", "fuimos", "fuisteis", "fueron", "fuera", "fueras",
    "fuéramos", "fuerais", "fueran", "fuese", "fueses", "fuésemos", "fueseis", "fuesen",
    "siendo", "sido", "tengo", "tienes", "tiene", "tenemos", "tenéis", "tienen", "tenga",
    "tengas", "tengamos", "tengáis", "tengan", "tendré", "tendrás", "tendrá", "tendremos",
    "tendréis", "tendrán", "tendría", "tendrías", "tendríamos", "tendríais", "tendrían",
    "tenía", "tenías", "teníamos", "teníais", "tenían", "tuve", "tuviste", "tuvo", "tuvimos",
    "tuvisteis", "tuvieron", "tuviera", "tuvieras", "tuviéramos", "tuvierais", "tuvieran",
    "tuviese", "tuvieses", "tuviésemos", "tuvieseis", "tuviesen", "teniendo", "tenido",
    "tenida", "tenidos", "tenidas", "tened",
)

/**
 * Light stemmer filter for Spanish matching Apache Lucene's `SpanishLightStemFilter`
 * (Jacques Savoy).
 */
public class SpanishLightStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemSpanishLight(token.term))
    }

    internal fun stemSpanishLight(word: String): String {
        val len = word.length
        if (len < 5) return word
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
            'o', 'a', 'e' -> len - 1
            's' -> when {
                s[len - 2] == 'e' && s[len - 3] == 's' && s[len - 4] == 'e' -> len - 2
                s[len - 2] == 'e' && s[len - 3] == 'c' -> {
                    s[len - 3] = 'z'
                    len - 2
                }
                s[len - 2] == 'o' || s[len - 2] == 'a' || s[len - 2] == 'e' -> len - 2
                else -> len
            }
            else -> len
        }
        return s.concatToString(0, newLen)
    }
}

/**
 * Spanish [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [SpanishLightStemFilter], matching Apache Lucene's `SpanishAnalyzer`.
 */
public class SpanishAnalyzer(
    private val stopWords: Set<String> = SpanishStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        SpanishLightStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [SpanishAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = SpanishStopWords
    }
}

/**
 * Minimal stemmer filter for Spanish matching Apache Lucene's `SpanishMinimalStemFilter`
 * (light accent folding and plural normalization).
 */
public class SpanishMinimalStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemSpanishMinimal(token.term))
    }

    internal fun stemSpanishMinimal(word: String): String {
        val len = word.length
        if (len < 4 || word[len - 1] != 's') return word
        val s = word.toCharArray()
        for (i in 0 until len) {
            s[i] = when (s[i]) {
                'à', 'á', 'â', 'ä' -> 'a'
                'ò', 'ó', 'ô', 'ö' -> 'o'
                'è', 'é', 'ê', 'ë' -> 'e'
                'ù', 'ú', 'û', 'ü' -> 'u'
                'ì', 'í', 'î', 'ï' -> 'i'
                'ñ' -> 'n'
                else -> s[i]
            }
        }
        if (s[len - 1] == 's') {
            return when {
                s[len - 2] == 'a' || s[len - 2] == 'o' -> s.concatToString(0, len - 1)
                s[len - 2] == 'e' -> when {
                    s[len - 3] == 's' && s[len - 4] == 'e' -> s.concatToString(0, len - 2)
                    s[len - 3] == 'c' -> {
                        s[len - 3] = 'z'
                        s.concatToString(0, len - 2)
                    }
                    else -> s.concatToString(0, len - 2)
                }
                else -> s.concatToString(0, len - 1)
            }
        }
        return s.concatToString(0, len)
    }
}

/**
 * Spanish plural stemmer filter matching Apache Lucene's `SpanishPluralStemFilter`.
 */
public class SpanishPluralStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemSpanishPlural(token.term))
    }

    internal fun stemSpanishPlural(word: String): String {
        val len = word.length
        if (len < 4) return word
        val s = word.toCharArray()
        for (i in 0 until len) {
            s[i] = when (s[i]) {
                'à', 'á', 'â', 'ä' -> 'a'
                'ò', 'ó', 'ô', 'ö' -> 'o'
                'è', 'é', 'ê', 'ë' -> 'e'
                'ù', 'ú', 'û', 'ü' -> 'u'
                'ì', 'í', 'î', 'ï' -> 'i'
                else -> s[i]
            }
        }
        val foldedLower = s.concatToString(0, len).lowercase()
        if (foldedLower in INVARIANTS) return s.concatToString(0, len)
        if (foldedLower in SPECIAL_CASES) return s.concatToString(0, len - 2)
        if (s[len - 1] == 's') {
            if (!isVowel(s[len - 2])) return s.concatToString(0, len - 1)
            if (s[len - 4] == 'q' || (s[len - 4] == 'g' && s[len - 3] == 'u' && (s[len - 2] == 'i' || s[len - 2] == 'e'))) {
                return s.concatToString(0, len - 1)
            }
            if (isVowel(s[len - 4]) && s[len - 3] == 'r' && s[len - 2] == 'e') {
                return s.concatToString(0, len - 2)
            }
            if (isVowel(s[len - 4]) && (s[len - 3] == 'd' || s[len - 3] == 'l' || s[len - 3] == 'n' || s[len - 3] == 'x') && s[len - 2] == 'e') {
                return s.concatToString(0, len - 2)
            }
            if ((s[len - 3] == 'y' || s[len - 3] == 'u') && s[len - 2] == 'e') {
                return s.concatToString(0, len - 2)
            }
            if ((s[len - 4] == 'u' || s[len - 4] == 'l' || s[len - 4] == 'r' || s[len - 4] == 't' || s[len - 4] == 'n') && s[len - 3] == 'i' && s[len - 2] == 'e') {
                return s.concatToString(0, len - 2)
            }
            if (s[len - 3] == 's' && s[len - 2] == 'e') {
                return s.concatToString(0, len - 2)
            }
            if (isVowel(s[len - 3]) && s[len - 2] == 'i') {
                s[len - 2] = 'y'
                return s.concatToString(0, len - 1)
            }
            if (s[len - 3] == 'd' && s[len - 2] == 'i') {
                s[len - 2] = 'y'
                return s.concatToString(0, len - 1)
            }
            if (s[len - 2] == 'e' && s[len - 3] == 'c') {
                s[len - 3] = 'z'
                return s.concatToString(0, len - 2)
            }
            if (isVowel(s[len - 2])) {
                return s.concatToString(0, len - 1)
            }
        }
        return s.concatToString(0, len)
    }

    private fun isVowel(c: Char): Boolean =
        c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u'

    private companion object {
        val INVARIANTS: Set<String> = setOf(
            "abrebotellas", "abrecartas", "abrelatas", "afueras", "albatros", "albricias",
            "aledaños", "alexis", "alicates", "analisis", "andurriales", "antitesis",
            "añicos", "apendicitis", "apocalipsis", "arcoiris", "aries", "bilis",
            "boletus", "boris", "brindis", "cactus", "canutas", "caries",
            "cascanueces", "cascarrabias", "ciempies", "cifosis", "cortaplumas", "corpus",
            "cosmos", "cosquillas", "creces", "crisis", "cuatrocientas", "cuatrocientos",
            "cuelgacapas", "cuentacuentos", "cuentapasos", "cumpleaños", "doscientas", "doscientos",
            "dosis", "enseres", "entonces", "esponsales", "estatus", "exequias",
            "fauces", "forceps", "fotosintesis", "gafas", "gafotas", "gargaras",
            "gris", "honorarios", "ictus", "jueves", "lapsus", "lavacoches",
            "lavaplatos", "limpiabotas", "lunes", "maitines", "martes", "mondadientes",
            "novecientas", "novecientos", "nupcias", "ochocientas", "ochocientos", "pais",
            "paris", "parabrisas", "paracaidas", "parachoques", "paraguas", "pararrayos",
            "pisapapeles", "piscis", "portaaviones", "portamaletas", "portamantas", "quinientas",
            "quinientos", "quitamanchas", "recogepelotas", "rictus", "rompeolas", "sacacorchos",
            "sacapuntas", "saltamontes", "salvavidas", "seis", "seiscientas", "seiscientos",
            "setecientas", "setecientos", "sintesis", "tenis", "tifus", "trabalenguas",
            "vacaciones", "venus", "versus", "viacrucis", "virus", "viveres",
            "volandas",
        )

        val SPECIAL_CASES: Set<String> = setOf(
            "yoes", "noes", "sies", "clubes", "faralaes", "albalaes",
            "itemes", "albumes", "sandwiches", "relojes", "bojes", "contrarreloj",
            "carcajes",
        )
    }
}
