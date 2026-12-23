package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Portuguese stop words matching Apache Lucene's `PortugueseAnalyzer.getDefaultStopSet()`.
 */
public val PortugueseStopWords: Set<String> = setOf(
    "de", "a", "o", "que", "e", "do", "da", "em", "um", "para", "com", "não", "uma", "os", "no",
    "se", "na", "por", "mais", "as", "dos", "como", "mas", "ao", "ele", "das", "à", "seu", "sua",
    "ou", "quando", "muito", "nos", "já", "eu", "também", "só", "pelo", "pela", "até", "isso",
    "ela", "entre", "depois", "sem", "mesmo", "aos", "seus", "quem", "nas", "me", "esse", "eles",
    "você", "essa", "num", "nem", "suas", "meu", "às", "minha", "numa", "pelos", "elas", "qual",
    "nós", "lhe", "deles", "essas", "esses", "pelas", "este", "dele", "tu", "te", "vocês", "vos",
    "lhes", "meus", "minhas", "teu", "tua", "teus", "tuas", "nosso", "nossa", "nossos", "nossas",
    "dela", "delas", "esta", "estes", "estas", "aquele", "aquela", "aqueles", "aquelas", "isto",
    "aquilo", "estou", "está", "estamos", "estão", "estive", "esteve", "estivemos", "estiveram",
    "estava", "estávamos", "estavam", "estivera", "estivéramos", "esteja", "estejamos", "estejam",
    "estivesse", "estivéssemos", "estivessem", "estiver", "estivermos", "estiverem", "hei", "há",
    "havemos", "hão", "houve", "houvemos", "houveram", "houvera", "houvéramos", "haja", "hajamos",
    "hajam", "houvesse", "houvéssemos", "houvessem", "houver", "houvermos", "houverem", "houverei",
    "houverá", "houveremos", "houverão", "houveria", "houveríamos", "houveriam", "sou", "somos",
    "são", "era", "éramos", "eram", "fui", "foi", "fomos", "foram", "fora", "fôramos", "seja",
    "sejamos", "sejam", "fosse", "fôssemos", "fossem", "for", "formos", "forem", "serei", "será",
    "seremos", "serão", "seria", "seríamos", "seriam", "tenho", "tem", "temos", "tém", "tinha",
    "tínhamos", "tinham", "tive", "teve", "tivemos", "tiveram", "tivera", "tivéramos", "tenha",
    "tenhamos", "tenham", "tivesse", "tivéssemos", "tivessem", "tiver", "tivermos", "tiverem",
    "terei", "terá", "teremos", "terão", "teria", "teríamos", "teriam",
)

/**
 * Light stemmer filter for Portuguese matching Apache Lucene's `PortugueseLightStemFilter`
 * (UniNE algorithm by Jacques Savoy).
 */
public class PortugueseLightStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemPortugueseLight(token.term))
    }

    internal fun stemPortugueseLight(word: String): String {
        val s = word.toCharArray()
        var len = s.size
        if (len < 4) return word

        len = removeSuffix(s, len)

        if (len > 3 && s[len - 1] == 'a') {
            len = normFeminine(s, len)
        }

        if (len > 4) {
            when (s[len - 1]) {
                'e', 'a', 'o' -> len--
            }
        }

        for (i in 0 until len) {
            when (s[i]) {
                'à', 'á', 'â', 'ä', 'ã' -> s[i] = 'a'
                'ò', 'ó', 'ô', 'ö', 'õ' -> s[i] = 'o'
                'è', 'é', 'ê', 'ë' -> s[i] = 'e'
                'ù', 'ú', 'û', 'ü' -> s[i] = 'u'
                'ì', 'í', 'î', 'ï' -> s[i] = 'i'
                'ç' -> s[i] = 'c'
            }
        }

        return s.concatToString(0, len)
    }

    private fun removeSuffix(s: CharArray, len: Int): Int {
        if (len > 4 && endsWith(s, len, "es")) {
            when (s[len - 3]) {
                'r', 's', 'l', 'z' -> return len - 2
            }
        }
        if (len > 3 && endsWith(s, len, "ns")) {
            s[len - 2] = 'm'
            return len - 1
        }
        if (len > 4 && (endsWith(s, len, "eis") || endsWith(s, len, "éis"))) {
            s[len - 3] = 'e'
            s[len - 2] = 'l'
            return len - 1
        }
        if (len > 4 && endsWith(s, len, "ais")) {
            s[len - 2] = 'l'
            return len - 1
        }
        if (len > 4 && endsWith(s, len, "óis")) {
            s[len - 3] = 'o'
            s[len - 2] = 'l'
            return len - 1
        }
        if (len > 4 && endsWith(s, len, "is")) {
            s[len - 1] = 'l'
            return len
        }
        if (len > 3 && (endsWith(s, len, "ões") || endsWith(s, len, "ães"))) {
            val newLen = len - 1
            s[newLen - 2] = 'ã'
            s[newLen - 1] = 'o'
            return newLen
        }
        if (len > 6 && endsWith(s, len, "mente")) return len - 5
        if (len > 3 && s[len - 1] == 's') return len - 1
        return len
    }

    private fun normFeminine(s: CharArray, len: Int): Int {
        if (len > 7 && (endsWith(s, len, "inha") || endsWith(s, len, "iaca") || endsWith(s, len, "eira"))) {
            s[len - 1] = 'o'
            return len
        }
        if (len > 6) {
            if (endsWith(s, len, "osa") ||
                endsWith(s, len, "ica") ||
                endsWith(s, len, "ida") ||
                endsWith(s, len, "ada") ||
                endsWith(s, len, "iva") ||
                endsWith(s, len, "ama")
            ) {
                s[len - 1] = 'o'
                return len
            }
            if (endsWith(s, len, "ona")) {
                s[len - 3] = 'ã'
                s[len - 2] = 'o'
                return len - 1
            }
            if (endsWith(s, len, "ora")) return len - 1
            if (endsWith(s, len, "esa")) {
                s[len - 3] = 'ê'
                return len - 1
            }
            if (endsWith(s, len, "na")) {
                s[len - 1] = 'o'
                return len
            }
        }
        return len
    }

    private fun endsWith(s: CharArray, len: Int, suffix: String): Boolean {
        if (suffix.length > len) return false
        val off = len - suffix.length
        for (i in suffix.indices) {
            if (s[off + i] != suffix[i]) return false
        }
        return true
    }
}

/**
 * Portuguese [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [PortugueseLightStemFilter], matching Apache Lucene's `PortugueseAnalyzer`.
 */
public class PortugueseAnalyzer(
    private val stopWords: Set<String> = PortugueseStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        PortugueseLightStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [PortugueseAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = PortugueseStopWords
    }
}

/**
 * Minimal RSLP plural stemmer filter for Portuguese matching Apache Lucene's
 * `PortugueseMinimalStemFilter` (RSLP-S plural step by Orengo et al.).
 */
public class PortugueseMinimalStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = PT_STEP_PLURAL.apply(token.term))
    }
}

/**
 * Full RSLP stemmer filter for Portuguese matching Apache Lucene's `PortugueseStemFilter`
 * (Removedor de Sufixos da Língua Portuguesa, Orengo et al.).
 */
public class PortugueseStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemPortugueseRslp(token.term))
    }

    internal fun stemPortugueseRslp(word: String): String {
        var s = PT_STEP_PLURAL.apply(word)
        s = PT_STEP_ADVERB.apply(s)
        s = PT_STEP_FEMININE.apply(s)
        s = PT_STEP_AUGMENTATIVE.apply(s)

        val afterAug = s.length
        s = PT_STEP_NOUN.apply(s)
        if (s.length == afterAug) {
            val afterNoun = s.length
            s = PT_STEP_VERB.apply(s)
            if (s.length == afterNoun) {
                s = PT_STEP_VOWEL.apply(s)
            }
        }
        return removePortugueseRslpAccents(s)
    }

    private fun removePortugueseRslpAccents(word: String): String {
        var out: StringBuilder? = null
        for (i in word.indices) {
            val ch = word[i]
            val mapped = when (ch) {
                'à', 'á', 'â', 'ã', 'ä', 'å' -> 'a'
                'ç' -> 'c'
                'è', 'é', 'ê', 'ë' -> 'e'
                'ì', 'í', 'î', 'ï' -> 'i'
                'ñ' -> 'n'
                'ò', 'ó', 'ô', 'õ', 'ö' -> 'o'
                'ù', 'ú', 'û', 'ü' -> 'u'
                'ý', 'ÿ' -> 'y'
                else -> ch
            }
            if (mapped != ch) {
                val sb = out ?: StringBuilder(word.length).also {
                    it.append(word, 0, i)
                    out = it
                }
                sb.append(mapped)
            } else {
                out?.append(ch)
            }
        }
        return out?.toString() ?: word
    }
}

private val PT_STEP_PLURAL: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRule("ns", 1, "m"),
        RslpRule("ões", 3, "ão"),
        RslpRuleWithSetExceptions("ães", 1, "ão", setOf("mães")),
        RslpRuleWithSetExceptions("ais", 1, "al", setOf("cais", "mais")),
        RslpRule("éis", 2, "el"),
        RslpRule("eis", 2, "el"),
        RslpRule("óis", 2, "ol"),
        RslpRuleWithSetExceptions("is", 2, "il", setOf("lápis", "cais", "mais", "crúcis", "biquínis", "pois", "depois", "dois", "leis")),
        RslpRule("les", 3, "l"),
        RslpRuleWithSetExceptions("res", 3, "r", setOf("árvores")),
        RslpRuleWithSetExceptions(
            "s",
            2,
            "",
            setOf(
                "aliás", "pires", "lápis", "cais", "mais", "mas", "menos", "férias", "fezes",
                "pêsames", "crúcis", "gás", "atrás", "moisés", "através", "convés", "ês", "país",
                "após", "ambas", "ambos", "messias", "depois",
            ),
        ),
    ),
    minWordSize = 3,
    suffixes = arrayOf("s"),
)

private val PT_STEP_ADVERB: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRuleWithSuffixExceptions("mente", 4, "", arrayOf("experimente")),
    ),
    minWordSize = 0,
    suffixes = null,
)

private val PT_STEP_FEMININE: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRuleWithSetExceptions("ona", 3, "ão", setOf("abandona", "lona", "iona", "cortisona", "monótona", "maratona", "acetona", "detona", "carona")),
        RslpRuleWithSetExceptions("ã", 2, "ão", setOf("amanhã", "arapuã", "fã", "divã")),
        RslpRule("ora", 3, "or"),
        RslpRuleWithSetExceptions("na", 4, "no", setOf("carona", "abandona", "lona", "iona", "cortisona", "monótona", "maratona", "acetona", "detona", "guiana", "campana", "grana", "caravana", "banana", "paisana")),
        RslpRuleWithSetExceptions("inha", 3, "inho", setOf("rainha", "linha", "minha")),
        RslpRuleWithSetExceptions("esa", 3, "ês", setOf("mesa", "obesa", "princesa", "turquesa", "ilesa", "pesa", "presa")),
        RslpRuleWithSetExceptions("osa", 3, "oso", setOf("mucosa", "prosa")),
        RslpRule("íaca", 3, "íaco"),
        RslpRuleWithSetExceptions("ica", 3, "ico", setOf("dica")),
        RslpRuleWithSetExceptions("ada", 2, "ado", setOf("pitada")),
        RslpRuleWithSetExceptions("ida", 3, "ido", setOf("vida", "dúvida")),
        RslpRuleWithSetExceptions("ída", 3, "ido", setOf("recaída", "saída")),
        RslpRuleWithSetExceptions("ima", 3, "imo", setOf("vítima")),
        RslpRuleWithSetExceptions("iva", 3, "ivo", setOf("saliva", "oliva")),
        RslpRuleWithSetExceptions("eira", 3, "eiro", setOf("beira", "cadeira", "frigideira", "bandeira", "feira", "capoeira", "barreira", "fronteira", "besteira", "poeira")),
    ),
    minWordSize = 3,
    suffixes = arrayOf("a", "ã"),
)

private val PT_STEP_AUGMENTATIVE: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRule("díssimo", 5),
        RslpRule("abilíssimo", 5),
        RslpRule("íssimo", 3),
        RslpRule("ésimo", 3),
        RslpRule("érrimo", 4),
        RslpRule("zinho", 2),
        RslpRule("quinho", 4, "c"),
        RslpRule("uinho", 4),
        RslpRule("adinho", 3),
        RslpRuleWithSetExceptions("inho", 3, "", setOf("caminho", "cominho")),
        RslpRule("alhão", 4),
        RslpRule("uça", 4),
        RslpRuleWithSetExceptions("aço", 4, "", setOf("antebraço")),
        RslpRule("aça", 4),
        RslpRule("adão", 4),
        RslpRule("idão", 4),
        RslpRuleWithSetExceptions("ázio", 3, "", setOf("topázio")),
        RslpRule("arraz", 4),
        RslpRule("zarrão", 3),
        RslpRule("arrão", 4),
        RslpRule("arra", 3),
        RslpRuleWithSetExceptions("zão", 2, "", setOf("coalizão")),
        RslpRuleWithSetExceptions(
            "ão",
            3,
            "",
            setOf(
                "camarão", "chimarrão", "canção", "coração", "embrião", "grotão", "glutão",
                "ficção", "fogão", "feição", "furacão", "gamão", "lampião", "leão", "macacão",
                "nação", "órfão", "orgão", "patrão", "portão", "quinhão", "rincão", "tração",
                "falcão", "espião", "mamão", "folião", "cordão", "aptidão", "campeão", "colchão",
                "limão", "leilão", "melão", "barão", "milhão", "bilhão", "fusão", "cristão",
                "ilusão", "capitão", "estação", "senão",
            ),
        ),
    ),
    minWordSize = 0,
    suffixes = null,
)

private val PT_STEP_NOUN: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRule("encialista", 4),
        RslpRule("alista", 5),
        RslpRuleWithSuffixExceptions("agem", 3, "", arrayOf("coragem", "chantagem", "vantagem", "carruagem")),
        RslpRule("iamento", 4),
        RslpRuleWithSuffixExceptions("amento", 3, "", arrayOf("firmamento", "fundamento", "departamento")),
        RslpRule("imento", 3),
        RslpRuleWithSuffixExceptions("mento", 6, "", arrayOf("firmamento", "elemento", "complemento", "instrumento", "departamento")),
        RslpRule("alizado", 4),
        RslpRule("atizado", 4),
        RslpRuleWithSuffixExceptions("tizado", 4, "", arrayOf("alfabetizado")),
        RslpRuleWithSuffixExceptions("izado", 5, "", arrayOf("organizado", "pulverizado")),
        RslpRuleWithSuffixExceptions("ativo", 4, "", arrayOf("pejorativo", "relativo")),
        RslpRuleWithSuffixExceptions("tivo", 4, "", arrayOf("relativo")),
        RslpRuleWithSuffixExceptions("ivo", 4, "", arrayOf("passivo", "possessivo", "pejorativo", "positivo")),
        RslpRuleWithSuffixExceptions("ado", 2, "", arrayOf("grado")),
        RslpRuleWithSuffixExceptions("ido", 3, "", arrayOf("cândido", "consolido", "rápido", "decido", "tímido", "duvido", "marido")),
        RslpRule("ador", 3),
        RslpRule("edor", 3),
        RslpRuleWithSuffixExceptions("idor", 4, "", arrayOf("ouvidor")),
        RslpRuleWithSuffixExceptions("dor", 4, "", arrayOf("ouvidor")),
        RslpRuleWithSuffixExceptions("sor", 4, "", arrayOf("assessor")),
        RslpRule("atoria", 5),
        RslpRuleWithSuffixExceptions("tor", 3, "", arrayOf("benfeitor", "leitor", "editor", "pastor", "produtor", "promotor", "consultor")),
        RslpRuleWithSuffixExceptions("or", 2, "", arrayOf("motor", "melhor", "redor", "rigor", "sensor", "tambor", "tumor", "assessor", "benfeitor", "pastor", "terior", "favor", "autor")),
        RslpRule("abilidade", 5),
        RslpRule("icionista", 4),
        RslpRule("cionista", 5),
        RslpRule("ionista", 5),
        RslpRule("ionar", 5),
        RslpRule("ional", 4),
        RslpRule("ência", 3),
        RslpRuleWithSuffixExceptions("ância", 4, "", arrayOf("ambulância")),
        RslpRule("edouro", 3),
        RslpRule("queiro", 3, "c"),
        RslpRuleWithSuffixExceptions("adeiro", 4, "", arrayOf("desfiladeiro")),
        RslpRuleWithSuffixExceptions("eiro", 3, "", arrayOf("desfiladeiro", "pioneiro", "mosteiro")),
        RslpRule("uoso", 3),
        RslpRuleWithSuffixExceptions("oso", 3, "", arrayOf("precioso")),
        RslpRule("alizaç", 5),
        RslpRule("atizaç", 5),
        RslpRule("tizaç", 5),
        RslpRuleWithSuffixExceptions("izaç", 5, "", arrayOf("organizaç")),
        RslpRuleWithSuffixExceptions("aç", 3, "", arrayOf("equaç", "relaç")),
        RslpRuleWithSuffixExceptions("iç", 3, "", arrayOf("eleiç")),
        RslpRuleWithSuffixExceptions("ário", 3, "", arrayOf("voluntário", "salário", "aniversário", "diário", "lionário", "armário")),
        RslpRule("atório", 3),
        RslpRuleWithSuffixExceptions("rio", 5, "", arrayOf("voluntário", "salário", "aniversário", "diário", "compulsório", "lionário", "próprio", "stério", "armário")),
        RslpRule("ério", 6),
        RslpRule("ês", 4),
        RslpRule("eza", 3),
        RslpRule("ez", 4),
        RslpRule("esco", 4),
        RslpRuleWithSuffixExceptions("ante", 2, "", arrayOf("gigante", "elefante", "adiante", "possante", "instante", "restaurante")),
        RslpRuleWithSuffixExceptions("ástico", 4, "", arrayOf("eclesiástico")),
        RslpRule("alístico", 3),
        RslpRule("áutico", 4),
        RslpRule("êutico", 4),
        RslpRuleWithSuffixExceptions("tico", 3, "", arrayOf("político", "eclesiástico", "diagnostico", "prático", "doméstico", "diagnóstico", "idêntico", "alopático", "artístico", "autêntico", "eclético", "crítico", "critico")),
        RslpRuleWithSuffixExceptions("ico", 4, "", arrayOf("tico", "público", "explico")),
        RslpRule("ividade", 5),
        RslpRuleWithSuffixExceptions("idade", 4, "", arrayOf("autoridade", "comunidade")),
        RslpRuleWithSuffixExceptions("oria", 4, "", arrayOf("categoria")),
        RslpRule("encial", 5),
        RslpRule("ista", 4),
        RslpRule("auta", 5),
        RslpRule("quice", 4, "c"),
        RslpRuleWithSuffixExceptions("ice", 4, "", arrayOf("cúmplice")),
        RslpRule("íaco", 3),
        RslpRuleWithSuffixExceptions("ente", 4, "", arrayOf("freqüente", "alimente", "acrescente", "permanente", "oriente", "aparente")),
        RslpRule("ense", 5),
        RslpRule("inal", 3),
        RslpRule("ano", 4),
        RslpRuleWithSuffixExceptions("ável", 2, "", arrayOf("afável", "razoável", "potável", "vulnerável")),
        RslpRuleWithSuffixExceptions("ível", 3, "", arrayOf("possível")),
        RslpRuleWithSuffixExceptions("vel", 5, "", arrayOf("possível", "vulnerável", "solúvel")),
        RslpRule("bil", 3, "vel"),
        RslpRuleWithSuffixExceptions("ura", 4, "", arrayOf("imatura", "acupuntura", "costura")),
        RslpRule("ural", 4),
        RslpRuleWithSuffixExceptions("ual", 3, "", arrayOf("bissexual", "virtual", "visual", "pontual")),
        RslpRule("ial", 3),
        RslpRuleWithSuffixExceptions("al", 4, "", arrayOf("afinal", "animal", "estatal", "bissexual", "desleal", "fiscal", "formal", "pessoal", "liberal", "postal", "virtual", "visual", "pontual", "sideral", "sucursal")),
        RslpRule("alismo", 4),
        RslpRule("ivismo", 4),
        RslpRuleWithSuffixExceptions("ismo", 3, "", arrayOf("cinismo")),
    ),
    minWordSize = 0,
    suffixes = null,
)

private val PT_STEP_VERB: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRule("aríamo", 2),
        RslpRule("ássemo", 2),
        RslpRule("eríamo", 2),
        RslpRule("êssemo", 2),
        RslpRule("iríamo", 3),
        RslpRule("íssemo", 3),
        RslpRule("áramo", 2),
        RslpRule("árei", 2),
        RslpRule("aremo", 2),
        RslpRule("ariam", 2),
        RslpRule("aríei", 2),
        RslpRule("ássei", 2),
        RslpRule("assem", 2),
        RslpRule("ávamo", 2),
        RslpRule("êramo", 3),
        RslpRule("eremo", 3),
        RslpRule("eriam", 3),
        RslpRule("eríei", 3),
        RslpRule("êssei", 3),
        RslpRule("essem", 3),
        RslpRule("íramo", 3),
        RslpRule("iremo", 3),
        RslpRule("iriam", 3),
        RslpRule("iríei", 3),
        RslpRule("íssei", 3),
        RslpRule("issem", 3),
        RslpRule("ando", 2),
        RslpRule("endo", 3),
        RslpRule("indo", 3),
        RslpRule("ondo", 3),
        RslpRule("aram", 2),
        RslpRule("arão", 2),
        RslpRule("arde", 2),
        RslpRule("arei", 2),
        RslpRule("arem", 2),
        RslpRule("aria", 2),
        RslpRule("armo", 2),
        RslpRule("asse", 2),
        RslpRule("aste", 2),
        RslpRuleWithSuffixExceptions("avam", 2, "", arrayOf("agravam")),
        RslpRule("ávei", 2),
        RslpRule("eram", 3),
        RslpRule("erão", 3),
        RslpRule("erde", 3),
        RslpRule("erei", 3),
        RslpRule("êrei", 3),
        RslpRule("erem", 3),
        RslpRule("eria", 3),
        RslpRule("ermo", 3),
        RslpRule("esse", 3),
        RslpRuleWithSuffixExceptions("este", 3, "", arrayOf("faroeste", "agreste")),
        RslpRule("íamo", 3),
        RslpRule("iram", 3),
        RslpRule("íram", 3),
        RslpRule("irão", 2),
        RslpRule("irde", 2),
        RslpRuleWithSuffixExceptions("irei", 3, "", arrayOf("admirei")),
        RslpRuleWithSuffixExceptions("irem", 3, "", arrayOf("adquirem")),
        RslpRule("iria", 3),
        RslpRule("irmo", 3),
        RslpRule("isse", 3),
        RslpRule("iste", 4),
        RslpRuleWithSuffixExceptions("iava", 4, "", arrayOf("ampliava")),
        RslpRule("amo", 2),
        RslpRule("iona", 3),
        RslpRuleWithSuffixExceptions("ara", 2, "", arrayOf("arara", "prepara")),
        RslpRuleWithSuffixExceptions("ará", 2, "", arrayOf("alvará")),
        RslpRuleWithSuffixExceptions("are", 2, "", arrayOf("prepare")),
        RslpRuleWithSuffixExceptions("ava", 2, "", arrayOf("agrava")),
        RslpRule("emo", 2),
        RslpRuleWithSuffixExceptions("era", 3, "", arrayOf("acelera", "espera")),
        RslpRule("erá", 3),
        RslpRuleWithSuffixExceptions("ere", 3, "", arrayOf("espere")),
        RslpRuleWithSuffixExceptions("iam", 3, "", arrayOf("enfiam", "ampliam", "elogiam", "ensaiam")),
        RslpRule("íei", 3),
        RslpRuleWithSuffixExceptions("imo", 3, "", arrayOf("reprimo", "intimo", "íntimo", "nimo", "queimo", "ximo")),
        RslpRuleWithSuffixExceptions("ira", 3, "", arrayOf("fronteira", "sátira")),
        RslpRule("ído", 3),
        RslpRule("irá", 3),
        RslpRuleWithSuffixExceptions("tizar", 4, "", arrayOf("alfabetizar")),
        RslpRuleWithSuffixExceptions("izar", 5, "", arrayOf("organizar")),
        RslpRuleWithSuffixExceptions("itar", 5, "", arrayOf("acreditar", "explicitar", "estreitar")),
        RslpRuleWithSuffixExceptions("ire", 3, "", arrayOf("adquire")),
        RslpRule("omo", 3),
        RslpRule("ai", 2),
        RslpRule("am", 2),
        RslpRuleWithSuffixExceptions("ear", 4, "", arrayOf("alardear", "nuclear")),
        RslpRuleWithSuffixExceptions("ar", 2, "", arrayOf("azar", "bazaar", "patamar")),
        RslpRule("uei", 3),
        RslpRule("uía", 5, "u"),
        RslpRule("ei", 3),
        RslpRule("guem", 3, "g"),
        RslpRuleWithSuffixExceptions("em", 2, "", arrayOf("alem", "virgem")),
        RslpRuleWithSuffixExceptions("er", 2, "", arrayOf("éter", "pier")),
        RslpRuleWithSuffixExceptions("eu", 3, "", arrayOf("chapeu")),
        RslpRuleWithSuffixExceptions("ia", 3, "", arrayOf("estória", "fatia", "acia", "praia", "elogia", "mania", "lábia", "aprecia", "polícia", "arredia", "cheia", "ásia")),
        RslpRuleWithSuffixExceptions("ir", 3, "", arrayOf("freir")),
        RslpRule("iu", 3),
        RslpRule("eou", 5),
        RslpRule("ou", 3),
        RslpRule("i", 3),
    ),
    minWordSize = 0,
    suffixes = null,
)

private val PT_STEP_VOWEL: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRule("bil", 2, "vel"),
        RslpRuleWithSuffixExceptions("gue", 2, "g", arrayOf("gangue", "jegue")),
        RslpRule("á", 3),
        RslpRuleWithSuffixExceptions("ê", 3, "", arrayOf("bebê")),
        RslpRuleWithSuffixExceptions("a", 3, "", arrayOf("ásia")),
        RslpRule("e", 3),
        RslpRuleWithSuffixExceptions("o", 3, "", arrayOf("ão")),
    ),
    minWordSize = 0,
    suffixes = null,
)
