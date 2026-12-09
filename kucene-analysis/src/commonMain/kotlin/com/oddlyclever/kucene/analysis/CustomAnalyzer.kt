package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.cn.smart.HMMChineseTokenizerFactory

/**
 * Configurable [Analyzer] pipeline composed via [CustomAnalyzer.builder] from optional
 * [CharFilter]s, a tokenizer [Analyzer], and sequential [TokenFilter]s (including conditional
 * filter branches), matching Apache Lucene's `CustomAnalyzer`.
 */
public class CustomAnalyzer internal constructor(
    public val charFilters: List<CharFilter>,
    public val tokenizer: Analyzer,
    public val tokenFilters: List<TokenFilter>,
    public val positionIncrementGap: Int = 0,
    public val offsetGap: Int = 1,
) : Analyzer {
    private val chain = AnalyzerChain(charFilters, tokenizer, tokenFilters)

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    /** Fluent builder for constructing a [CustomAnalyzer]. */
    public class Builder {
        private val charFilterList = ArrayList<CharFilter>()
        private var configuredTokenizer: Analyzer? = null
        private val tokenFilterList = ArrayList<TokenFilter>()
        private var posIncGap: Int = 0
        private var offGap: Int = 1

        /** Sets the tokenizer [Analyzer] directly. */
        public fun withTokenizer(tokenizer: Analyzer): Builder = apply {
            configuredTokenizer = tokenizer
        }

        /** Sets the tokenizer by factory [name] and parameter map [params]. */
        public fun withTokenizer(name: String, params: Map<String, String> = emptyMap()): Builder = apply {
            configuredTokenizer = createTokenizer(name, params)
        }

        /** Sets the tokenizer by factory [name] and `key to value` [params]. */
        public fun withTokenizer(name: String, vararg params: Pair<String, String>): Builder =
            withTokenizer(name, params.toMap())

        /** Appends a pre-tokenization [charFilter] directly. */
        public fun addCharFilter(charFilter: CharFilter): Builder = apply {
            charFilterList.add(charFilter)
        }

        /** Appends a pre-tokenization [CharFilter] by factory [name] and [params]. */
        public fun addCharFilter(name: String, params: Map<String, String> = emptyMap()): Builder = apply {
            charFilterList.add(createCharFilter(name, params))
        }

        /** Appends a pre-tokenization [CharFilter] by factory [name] and `key to value` [params]. */
        public fun addCharFilter(name: String, vararg params: Pair<String, String>): Builder =
            addCharFilter(name, params.toMap())

        /** Appends a [TokenFilter] directly. */
        public fun addTokenFilter(filter: TokenFilter): Builder = apply {
            tokenFilterList.add(filter)
        }

        /** Appends a [TokenFilter] by factory [name] and [params]. */
        public fun addTokenFilter(name: String, params: Map<String, String> = emptyMap()): Builder = apply {
            tokenFilterList.add(createTokenFilter(name, params))
        }

        /** Appends a [TokenFilter] by factory [name] and `key to value` [params]. */
        public fun addTokenFilter(name: String, vararg params: Pair<String, String>): Builder =
            addTokenFilter(name, params.toMap())

        /** Begins a conditional block applying inner filters only to tokens matching [predicate]. */
        public fun whenToken(predicate: (Token) -> Boolean): ConditionBuilder =
            ConditionBuilder(this, predicate)

        /** Begins a conditional block applying inner filters only when `token.term` matches [predicate]. */
        public fun whenTerm(predicate: (String) -> Boolean): ConditionBuilder =
            ConditionBuilder(this) { token -> predicate(token.term) }

        /** Sets the configured multi-value [positionIncrementGap] metadata (must be `>= 0`). */
        public fun withPositionIncrementGap(gap: Int): Builder = apply {
            require(gap >= 0) { "positionIncrementGap must be >= 0, got $gap" }
            posIncGap = gap
        }

        /** Sets the configured multi-value [offsetGap] metadata (must be `>= 0`). */
        public fun withOffsetGap(gap: Int): Builder = apply {
            require(gap >= 0) { "offsetGap must be >= 0, got $gap" }
            offGap = gap
        }

        /** Builds the immutable [CustomAnalyzer]; throws [IllegalStateException] if no tokenizer is set. */
        public fun build(): CustomAnalyzer {
            val tok = checkNotNull(configuredTokenizer) {
                "You have to set at least a tokenizer before building CustomAnalyzer"
            }
            return CustomAnalyzer(
                charFilters = charFilterList.toList(),
                tokenizer = tok,
                tokenFilters = tokenFilterList.toList(),
                positionIncrementGap = posIncGap,
                offsetGap = offGap,
            )
        }

        /** Conditional filter chain builder opened via [whenToken] or [whenTerm]. */
        public class ConditionBuilder internal constructor(
            private val parent: Builder,
            private val predicate: (Token) -> Boolean,
        ) {
            private val innerFilters = ArrayList<TokenFilter>()

            /** Appends a conditional [TokenFilter]. */
            public fun addTokenFilter(filter: TokenFilter): ConditionBuilder = apply {
                innerFilters.add(filter)
            }

            /** Appends a conditional [TokenFilter] resolved by factory [name] and [params]. */
            public fun addTokenFilter(
                name: String,
                params: Map<String, String> = emptyMap(),
            ): ConditionBuilder = apply {
                innerFilters.add(createTokenFilter(name, params))
            }

            /** Appends a conditional [TokenFilter] resolved by factory [name] and `key to value` [params]. */
            public fun addTokenFilter(
                name: String,
                vararg params: Pair<String, String>,
            ): ConditionBuilder = addTokenFilter(name, params.toMap())

            /** Closes the conditional block and wraps all inner filters via [ConditionalTokenFilter]. */
            public fun endwhen(): Builder {
                val pipeline = innerFilters.toList()
                val combined = TokenFilter { tokens ->
                    var current = tokens
                    for (f in pipeline) {
                        current = f.filter(current)
                    }
                    current
                }
                parent.tokenFilterList.add(ConditionalTokenFilter(combined, predicate))
                return parent
            }
        }
    }

    public companion object {
        /** Creates a new [Builder] for assembling a [CustomAnalyzer]. */
        public fun builder(): Builder = Builder()

        private fun normalizeFactoryName(name: String): String =
            name.trim().lowercase().removeSuffix("factory").replace("_", "")

        private fun intParam(params: Map<String, String>, key: String, default: Int): Int {
            val raw = params[key] ?: return default
            return raw.toIntOrNull()
                ?: throw IllegalArgumentException("Invalid integer parameter '$key': $raw")
        }

        private fun boolParam(params: Map<String, String>, key: String, default: Boolean): Boolean {
            val raw = params[key] ?: return default
            return when (raw.lowercase()) {
                "true" -> true
                "false" -> false
                else -> throw IllegalArgumentException("Invalid boolean parameter '$key': $raw")
            }
        }

        private fun requireParam(params: Map<String, String>, key: String): String =
            params[key] ?: throw IllegalArgumentException("Missing required parameter '$key'")

        internal fun createTokenizer(name: String, params: Map<String, String>): Analyzer =
            when (normalizeFactoryName(name)) {
                "standard" -> Uax29StandardTokenizer(
                    maxTokenLength = intParam(params, "maxTokenLength", Uax29StandardTokenizer.DEFAULT_MAX_TOKEN_LENGTH),
                )
                "corestandard" -> StandardAnalyzer
                "whitespace" -> WhitespaceAnalyzer
                "unicodewhitespace" -> UnicodeWhitespaceTokenizer(
                    maxTokenLen = intParam(params, "maxTokenLen", LetterTokenizer.DEFAULT_MAX_WORD_LEN),
                )
                "keyword" -> KeywordTokenizer(
                    bufferSize = intParam(params, "bufferSize", KeywordTokenizer.DEFAULT_BUFFER_SIZE),
                )
                "letter" -> LetterTokenizer(
                    maxTokenLen = intParam(params, "maxTokenLen", LetterTokenizer.DEFAULT_MAX_WORD_LEN),
                )
                "classic" -> ClassicTokenizer(
                    maxTokenLength = intParam(params, "maxTokenLength", ClassicTokenizer.DEFAULT_MAX_TOKEN_LENGTH),
                )
                "uax29urlemail" -> UAX29URLEmailTokenizer(
                    maxTokenLength = intParam(params, "maxTokenLength", UAX29URLEmailTokenizer.DEFAULT_MAX_TOKEN_LENGTH),
                )
                "ngram" -> NGramTokenizer(
                    minGram = intParam(params, "minGramSize", 1),
                    maxGram = intParam(params, "maxGramSize", 2),
                )
                "edgengram" -> EdgeNGramTokenizer(
                    minGram = intParam(params, "minGramSize", EdgeNGramTokenizer.DEFAULT_MIN_GRAM_SIZE),
                    maxGram = intParam(params, "maxGramSize", EdgeNGramTokenizer.DEFAULT_MAX_GRAM_SIZE),
                )
                "pathhierarchy" -> PathHierarchyTokenizer(
                    delimiter = (params["delimiter"] ?: "/").first(),
                    replacement = (params["replacement"] ?: params["delimiter"] ?: "/").first(),
                    skip = intParam(params, "skip", PathHierarchyTokenizer.DEFAULT_SKIP),
                )
                "reversepathhierarchy" -> ReversePathHierarchyTokenizer(
                    delimiter = (params["delimiter"] ?: "/").first(),
                    replacement = (params["replacement"] ?: params["delimiter"] ?: "/").first(),
                    skip = intParam(params, "skip", ReversePathHierarchyTokenizer.DEFAULT_SKIP),
                )
                "pattern" -> PatternTokenizer(
                    pattern = Regex(requireParam(params, "pattern")),
                    group = intParam(params, "group", -1),
                )
                "simplepattern" -> SimplePatternTokenizer(requireParam(params, "pattern"))
                "simplepatternsplit" -> SimplePatternSplitTokenizer(requireParam(params, "pattern"))
                "wikipedia" -> {
                    val tokenOutput = when (val raw = params["tokenOutput"]?.trim()?.uppercase()) {
                        null, "", "0", "TOKENS_ONLY" -> WikipediaTokenizer.TOKENS_ONLY
                        "1", "UNTOKENIZED_ONLY" -> WikipediaTokenizer.UNTOKENIZED_ONLY
                        "2", "BOTH" -> WikipediaTokenizer.BOTH
                        else -> throw IllegalArgumentException("Invalid WikipediaTokenizer tokenOutput '${params["tokenOutput"]}'")
                    }
                    val untokenized = params["untokenizedTypes"]
                        ?.split(',', ' ')
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.toSet()
                        ?: emptySet()
                    WikipediaTokenizer(tokenOutput = tokenOutput, untokenizedTypes = untokenized)
                }
                "hmmchinese" -> HMMChineseTokenizerFactory(params).create()
                else -> throw IllegalArgumentException("Unknown tokenizer factory '$name'")
            }

        internal fun createCharFilter(name: String, params: Map<String, String>): CharFilter =
            when (normalizeFactoryName(name)) {
                "htmlstrip" -> {
                    val escaped = params["escapedTags"]
                        ?.split(',')
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.toSet()
                    HTMLStripCharFilter(escaped)
                }
                "patternreplace" -> PatternReplaceCharFilter(
                    pattern = requireParam(params, "pattern"),
                    replacement = params["replacement"] ?: "",
                )
                "thai", "thaichar" -> ThaiCharFilter
                "cjkwidth" -> CJKWidthCharFilter
                "persian", "persianchar" -> PersianCharFilter
                "japaneseiterationmark" -> JapaneseIterationMarkCharFilter(
                    normalizeKanji = boolParam(params, "normalizeKanji", JapaneseIterationMarkCharFilter.NORMALIZE_KANJI_DEFAULT),
                    normalizeKana = boolParam(params, "normalizeKana", JapaneseIterationMarkCharFilter.NORMALIZE_KANA_DEFAULT),
                )
                else -> throw IllegalArgumentException("Unknown charFilter factory '$name'")
            }

        internal fun createTokenFilter(name: String, params: Map<String, String>): TokenFilter =
            when (normalizeFactoryName(name)) {
                "lowercase" -> LowerCaseFilter
                "casefolding" -> CaseFoldingFilter
                "uppercase" -> UpperCaseFilter
                "stop" -> {
                    val words = params["words"]
                        ?.split(',')
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.toSet()
                        ?: EnglishStopWords
                    StopFilter(words)
                }
                "asciifolding" -> ASCIIFoldingFilter(
                    preserveOriginal = boolParam(params, "preserveOriginal", false),
                )
                "porterstem" -> PorterStemFilter()
                "englishpossessive" -> EnglishPossessiveFilter
                "classic" -> ClassicFilter
                "trim" -> TrimFilter
                "length" -> LengthFilter(
                    min = intParam(params, "min", 0),
                    max = intParam(params, "max", Int.MAX_VALUE),
                )
                "reversestring" -> ReverseStringFilter()
                "removeduplicates" -> RemoveDuplicatesTokenFilter
                "fingerprint" -> FingerprintFilter(
                    maxOutputTokenSize = intParam(params, "maxOutputTokenSize", FingerprintFilter.DEFAULT_MAX_OUTPUT_TOKEN_SIZE),
                    separator = (params["separator"] ?: FingerprintFilter.DEFAULT_SEPARATOR.toString()).first(),
                )
                "limittokencount" -> LimitTokenCountFilter(
                    maxTokenCount = intParam(params, "maxTokenCount", 10),
                )
                "shingle" -> ShingleFilter(
                    minShingleSize = intParam(params, "minShingleSize", ShingleFilter.DEFAULT_MIN_SHINGLE_SIZE),
                    maxShingleSize = intParam(params, "maxShingleSize", ShingleFilter.DEFAULT_MAX_SHINGLE_SIZE),
                    outputUnigrams = boolParam(params, "outputUnigrams", true),
                    outputUnigramsIfNoShingles = boolParam(params, "outputUnigramsIfNoShingles", false),
                    tokenSeparator = params["tokenSeparator"] ?: ShingleFilter.DEFAULT_TOKEN_SEPARATOR,
                )
                "ngram" -> NGramTokenFilter(
                    minGram = intParam(params, "minGramSize", 1),
                    maxGram = intParam(params, "maxGramSize", 2),
                )
                "edgengram" -> EdgeNGramTokenFilter(
                    minGram = intParam(params, "minGramSize", 1),
                    maxGram = intParam(params, "maxGramSize", 1),
                )
                "worddelimiter" -> WordDelimiterFilter()
                "worddelimitergraph" -> WordDelimiterGraphFilter()
                "flattengraph" -> FlattenGraphFilter()
                "decimaldigit" -> DecimalDigitFilter
                "cjkwidth" -> CJKWidthFilter
                "cjkbigram" -> CJKBigramFilter(
                    outputUnigrams = boolParam(params, "outputUnigrams", false),
                )
                "minhash" -> {
                    val defaults = MinHashFilter()
                    MinHashFilter(
                        hashCount = intParam(params, "hashCount", defaults.hashCount),
                        bucketCount = intParam(params, "bucketCount", defaults.bucketCount),
                        hashSetSize = intParam(params, "hashSetSize", defaults.hashSetSize),
                        withRotation = boolParam(params, "withRotation", defaults.withRotation),
                    )
                }
                "capitalization" -> CapitalizationFilter(
                    onlyFirstWord = boolParam(params, "onlyFirstWord", true),
                    forceFirstLetter = boolParam(params, "forceFirstLetter", true),
                )
                "truncate" -> TruncateTokenFilter.truncateAfterChars(
                    intParam(params, "prefixLength", 5),
                )
                "hyphenatedwords" -> HyphenatedWordsFilter
                "patternreplace" -> PatternReplaceFilter(
                    pattern = Regex(requireParam(params, "pattern")),
                    replacement = params["replacement"] ?: "",
                    all = params["replace"] != "first",
                )
                "phonetic" -> {
                    val encoderName = (params["encoder"] ?: "doubleMetaphone").lowercase()
                    val maxLen = intParam(params, "maxCodeLength", 4)
                    val inject = boolParam(params, "inject", true)
                    val encoder: PhoneticEncoder = when (encoderName) {
                        "soundex" -> Soundex()
                        "refinedsoundex", "refined_soundex" -> RefinedSoundex()
                        "metaphone" -> Metaphone(maxLen)
                        "doublemetaphone", "double_metaphone" -> DoubleMetaphone(maxLen)
                        "colognephonetic", "cologne_phonetic", "cologne" -> ColognePhonetic()
                        "nysiis" -> Nysiis(strict = boolParam(params, "strict", true))
                        "caverphone1" -> Caverphone1()
                        "caverphone2", "caverphone" -> Caverphone2()
                        "matchratingapproach", "match_rating_approach", "mra" -> MatchRatingApproachEncoder()
                        else -> throw IllegalArgumentException("Unknown phonetic encoder '${params["encoder"]}'")
                    }
                    PhoneticFilter(encoder = encoder, inject = inject)
                }
                "doublemetaphone" -> DoubleMetaphoneFilter(
                    maxCodeLength = intParam(params, "maxCodeLength", 4),
                    inject = boolParam(params, "inject", true),
                )
                "daitchmokotoffsoundex" -> DaitchMokotoffSoundexFilter(
                    inject = boolParam(params, "inject", true),
                )
                "fixedshingle" -> FixedShingleFilter(
                    shingleSize = intParam(params, "shingleSize", FixedShingleFilter.DEFAULT_SHINGLE_SIZE),
                    tokenSeparator = params["tokenSeparator"] ?: FixedShingleFilter.DEFAULT_TOKEN_SEPARATOR,
                    fillerToken = params["fillerToken"] ?: FixedShingleFilter.DEFAULT_FILLER_TOKEN,
                )
                "thainormalization" -> ThaiNormalizationFilter
                "thairepeat" -> ThaiRepeatFilter
                "daterecognizer" -> DateRecognizerFilter(
                    pattern = params["datePattern"] ?: params["pattern"] ?: DateRecognizerFilter.DEFAULT_DATE_PATTERN,
                    lenient = boolParam(params, "lenient", false),
                )
                "germanminimalstem" -> GermanMinimalStemFilter()
                "germanstem" -> GermanStemFilter()
                "frenchminimalstem" -> FrenchMinimalStemFilter()
                "spanishminimalstem" -> SpanishMinimalStemFilter()
                "spanishpluralstem" -> SpanishPluralStemFilter()
                "swedishlightstem" -> SwedishLightStemFilter()
                "swedishminimalstem" -> SwedishMinimalStemFilter()
                "norwegianlightstem" -> NorwegianLightStemFilter(flags = parseNorwegianFlags(params["variant"]))
                "norwegianminimalstem" -> NorwegianMinimalStemFilter(flags = parseNorwegianFlags(params["variant"]))
                "norwegiannormalization" -> NorwegianNormalizationFilter
                "finnishlightstem" -> FinnishLightStemFilter()
                "hungarianlightstem" -> HungarianLightStemFilter()
                "russianlightstem" -> RussianLightStemFilter()
                "portugueseminimalstem" -> PortugueseMinimalStemFilter()
                "portuguesestem" -> PortugueseStemFilter()
                "galicianstem" -> GalicianStemFilter()
                "galicianminimalstem" -> GalicianMinimalStemFilter()
                "arabicnormalization" -> ArabicNormalizationFilter
                "bengalinormalization" -> BengaliNormalizationFilter
                "germannormalization" -> GermanNormalizationFilter
                "greeklowercase" -> GreekLowerCaseFilter
                "hindinormalization" -> HindiNormalizationFilter
                "indicnormalization" -> IndicNormalizationFilter
                "irishlowercase" -> IrishLowerCaseFilter
                "persiannormalization" -> PersianNormalizationFilter
                "japanesehiraganauppercase" -> JapaneseHiraganaUppercaseFilter
                "japanesekatakanauppercase" -> JapaneseKatakanaUppercaseFilter
                "japanesekatakanastem" -> JapaneseKatakanaStemFilter(
                    minimumLength = intParam(params, "minimumLength", JapaneseKatakanaStemFilter.DEFAULT_MINIMUM_LENGTH),
                )
                "japanesereadingform" -> JapaneseReadingFormFilter(
                    useRomaji = boolParam(params, "useRomaji", false),
                )
                "japanesenumber" -> JapaneseNumberFilter()
                "japanesecompletion" -> {
                    val mode = when (params["mode"]?.trim()?.uppercase()) {
                        null, "", "INDEX" -> JapaneseCompletionFilter.Mode.INDEX
                        "QUERY" -> JapaneseCompletionFilter.Mode.QUERY
                        else -> throw IllegalArgumentException("Invalid JapaneseCompletionFilter mode '${params["mode"]}'")
                    }
                    JapaneseCompletionFilter(mode = mode)
                }
                "koreannumber" -> KoreanNumberFilter()
                "romaniannormalization" -> RomanianNormalizationFilter
                "serbiannormalization" -> SerbianNormalizationFilter
                "soraninormalization" -> SoraniNormalizationFilter
                "telugunormalization" -> TeluguNormalizationFilter
                "turkishlowercase" -> TurkishLowerCaseFilter
                "apostrophe" -> ApostropheFilter
                "elision" -> {
                    val articles = params["articles"]
                        ?.split(',')
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.toSet()
                        ?: FrenchDefaultArticles
                    ElisionFilter(
                        articles = articles,
                        ignoreCase = boolParam(params, "ignoreCase", true),
                    )
                }
                "arabicstem" -> ArabicStemFilter()
                "armenianstem" -> ArmenianStemFilter()
                "basquestem" -> BasqueStemFilter()
                "bengalistem" -> BengaliStemFilter()
                "brazilianstem" -> BrazilianStemFilter()
                "bulgarianstem" -> BulgarianStemFilter()
                "catalanstem" -> CatalanStemFilter()
                "czechstem" -> CzechStemFilter()
                "danishstem" -> DanishStemFilter()
                "dutchstem" -> DutchStemFilter()
                "estonianstem" -> EstonianStemFilter()
                "finnishstem" -> FinnishStemFilter()
                "frenchlightstem" -> FrenchLightStemFilter()
                "germanlightstem" -> GermanLightStemFilter()
                "greekstem" -> GreekStemFilter()
                "hindistem" -> HindiStemFilter()
                "hungarianstem" -> HungarianStemFilter()
                "indonesianstem" -> IndonesianStemFilter()
                "irishstem" -> IrishStemFilter()
                "italianlightstem" -> ItalianLightStemFilter()
                "latvianstem" -> LatvianStemFilter()
                "lithuanianstem" -> LithuanianStemFilter()
                "nepalistem" -> NepaliStemFilter()
                "norwegianstem" -> NorwegianStemFilter()
                "persianstem" -> PersianStemFilter()
                "portugueselightstem" -> PortugueseLightStemFilter()
                "romanianstem" -> RomanianStemFilter()
                "russianstem" -> RussianStemFilter()
                "serbianstem" -> SerbianStemFilter()
                "soranistem" -> SoraniStemFilter()
                "spanishlightstem" -> SpanishLightStemFilter()
                "swedishstem" -> SwedishStemFilter()
                "tamilstem" -> TamilStemFilter()
                "telugustem" -> TeluguStemFilter()
                "turkishstem" -> TurkishStemFilter()
                "englishminimalstem" -> EnglishMinimalStemFilter
                "scandinavianfolding" -> ScandinavianFoldingFilter
                "scandinaviannormalization" -> ScandinavianNormalizationFilter()
                "limittokenposition" -> LimitTokenPositionFilter(
                    maxTokenPosition = intParam(params, "maxTokenPosition", 10),
                )
                "limittokenoffset" -> LimitTokenOffsetFilter(
                    maxStartOffset = intParam(params, "maxStartOffset", 100),
                )
                "codepointcount" -> CodepointCountFilter(
                    min = intParam(params, "min", 0),
                    max = intParam(params, "max", Int.MAX_VALUE),
                )
                "keepword" -> {
                    val words = params["words"]
                        ?.split(',')
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.toSet()
                        ?: emptySet()
                    KeepWordFilter(words)
                }
                "fixbrokenoffsets" -> FixBrokenOffsetsFilter
                "concatenategraph" -> ConcatenateGraphFilter(
                    tokenSeparator = if (boolParam(params, "preserveSep", true)) {
                        ConcatenateGraphFilter.DEFAULT_TOKEN_SEPARATOR
                    } else {
                        null
                    },
                    preservePositionIncrements = boolParam(
                        params,
                        "preservePositionIncrements",
                        ConcatenateGraphFilter.DEFAULT_PRESERVE_POSITION_INCREMENTS,
                    ),
                    maxGraphExpansions = intParam(
                        params,
                        "maxGraphExpansions",
                        ConcatenateGraphFilter.DEFAULT_MAX_GRAPH_EXPANSIONS,
                    ),
                )
                "commongrams" -> {
                    val words = params["words"]
                        ?.split(',')
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.toSet()
                        ?: EnglishStopWords
                    CommonGramsFilter(words)
                }
                "commongramsquery" -> {
                    val words = params["words"]
                        ?.split(',')
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.toSet()
                        ?: EnglishStopWords
                    CommonGramsQueryFilter(words)
                }
                "kstem" -> KStemFilter()
                "snowball", "snowballporter" -> SnowballFilter(
                    name = params["language"] ?: params["name"] ?: "English",
                )
                else -> throw IllegalArgumentException("Unknown tokenFilter factory '$name'")
            }

        private fun parseNorwegianFlags(variant: String?): Int = when (variant?.lowercase()) {
            null, "", "nb", "bokmaal" -> NorwegianLightStemFilter.BOKMAAL
            "nn", "nynorsk" -> NorwegianLightStemFilter.NYNORSK
            "no", "both" -> NorwegianLightStemFilter.BOKMAAL or NorwegianLightStemFilter.NYNORSK
            else -> throw IllegalArgumentException("Invalid Norwegian stemmer variant '$variant'")
        }
    }
}
