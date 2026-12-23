package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.store.ResourceLoader
import com.oddlyclever.kucene.store.ResourceLoaderAware

// ---------------------------------------------------------------------------
// Boost / CommonGrams / Compound
// ---------------------------------------------------------------------------

/** Factory for [DelimitedBoostTokenFilter] (`"delimitedBoost"`). */
public class DelimitedBoostTokenFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Delimiter character separating term text and float boost (`"delimiter"`). */
    public val delimiter: Char = getChar("delimiter", DelimitedBoostTokenFilter.DEFAULT_DELIMITER)

    init { ensureNoUnknownArgs() }

    /** Creates an attribute-aware [DelimitedBoostTokenFilter]. */
    public fun createAttributed(): DelimitedBoostTokenFilter =
        DelimitedBoostTokenFilter(delimiter = delimiter)

    override fun create(): TokenFilter = createAttributed().asPlainTokenFilter()
    public companion object { public const val NAME: String = "delimitedBoost" }
}

/** Factory for [CommonGramsFilter] (`"commonGrams"`). */
public open class CommonGramsFilterFactory(args: Map<String, String> = emptyMap()) : AbstractWordsFileFilterFactory(args) {
    /** Configured common-word set (defaults to [EnglishStopWords] when `"words"` is omitted). */
    public val commonWords: Set<String>
        get() = if (words.isNotEmpty()) words else EnglishStopWords

    init { ensureNoUnknownArgs() }
    override fun createDefaultWords(): Set<String> = EnglishStopWords
    override fun create(): TokenFilter = CommonGramsFilter(commonWords = commonWords)
    public companion object { public const val NAME: String = "commonGrams" }
}

/** Factory for [CommonGramsQueryFilter] (`"commonGramsQuery"`). */
public class CommonGramsQueryFilterFactory(args: Map<String, String> = emptyMap()) : CommonGramsFilterFactory(args) {
    override fun create(): TokenFilter = CommonGramsQueryFilter(commonWords = commonWords)
    public companion object { public const val NAME: String = "commonGramsQuery" }
}

/** Factory for [DictionaryCompoundWordTokenFilter] (`"dictionaryCompoundWord"`). */
public class DictionaryCompoundWordTokenFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Inline comma-separated dictionary words (`"dictionary"`). */
    public val dictionaryWords: Set<String> = getSet("dictionary") ?: emptySet()

    /** Minimum input word length (`"minWordSize"`). */
    public val minWordSize: Int = getInt("minWordSize", CompoundWordTokenFilterBase.DEFAULT_MIN_WORD_SIZE)

    /** Minimum subword length (`"minSubwordSize"`). */
    public val minSubwordSize: Int = getInt("minSubwordSize", CompoundWordTokenFilterBase.DEFAULT_MIN_SUBWORD_SIZE)

    /** Maximum subword length (`"maxSubwordSize"`). */
    public val maxSubwordSize: Int = getInt("maxSubwordSize", CompoundWordTokenFilterBase.DEFAULT_MAX_SUBWORD_SIZE)

    /** Whether only the longest matching subword per start index is emitted (`"onlyLongestMatch"`). */
    public val onlyLongestMatch: Boolean = getBoolean("onlyLongestMatch", false)

    init { ensureNoUnknownArgs() }

    /** Creates a [DictionaryCompoundWordTokenFilter] with explicit [words]. */
    public fun create(words: Set<String>): DictionaryCompoundWordTokenFilter =
        DictionaryCompoundWordTokenFilter(
            dictionary = words,
            minWordSize = minWordSize,
            minSubwordSize = minSubwordSize,
            maxSubwordSize = maxSubwordSize,
            onlyLongestMatchIgnoreSubwords = onlyLongestMatch,
        )

    override fun create(): TokenFilter = create(dictionaryWords)
    public companion object { public const val NAME: String = "dictionaryCompoundWord" }
}

/** Factory for [HyphenationCompoundWordTokenFilter] (`"hyphenationCompoundWord"`). */
public class HyphenationCompoundWordTokenFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Inline XML or identifier parameter (`"hyphenator"`). */
    public val hyphenatorParam: String? = get("hyphenator")

    /** Inline optional dictionary words (`"dictionary"`). */
    public val dictionaryWords: Set<String>? = getSet("dictionary")

    /** Minimum input word length (`"minWordSize"`). */
    public val minWordSize: Int = getInt("minWordSize", CompoundWordTokenFilterBase.DEFAULT_MIN_WORD_SIZE)

    /** Minimum subword length (`"minSubwordSize"`). */
    public val minSubwordSize: Int = getInt("minSubwordSize", CompoundWordTokenFilterBase.DEFAULT_MIN_SUBWORD_SIZE)

    /** Maximum subword length (`"maxSubwordSize"`). */
    public val maxSubwordSize: Int = getInt("maxSubwordSize", CompoundWordTokenFilterBase.DEFAULT_MAX_SUBWORD_SIZE)

    /** Whether only longest matches are kept (`"onlyLongestMatch"`). */
    public val onlyLongestMatch: Boolean = getBoolean("onlyLongestMatch", false)

    init {
        get("encoding")
        ensureNoUnknownArgs()
    }

    /** Creates a [HyphenationCompoundWordTokenFilter] using [hyphenator]. */
    public fun create(hyphenator: HyphenationTree): HyphenationCompoundWordTokenFilter =
        HyphenationCompoundWordTokenFilter(
            hyphenator = hyphenator,
            dictionary = dictionaryWords,
            minWordSize = minWordSize,
            minSubwordSize = minSubwordSize,
            maxSubwordSize = maxSubwordSize,
            onlyLongestMatch = onlyLongestMatch,
        )

    override fun create(): TokenFilter {
        val tree = HyphenationTree()
        if (hyphenatorParam != null && hyphenatorParam.contains("<hyphenation-info")) {
            tree.loadPatternsXml(hyphenatorParam)
        }
        return create(tree)
    }

    public companion object { public const val NAME: String = "hyphenationCompoundWord" }
}

// ---------------------------------------------------------------------------
// Pattern (7)
// ---------------------------------------------------------------------------

/** Factory for [PatternCaptureGroupTokenFilter] (`"patternCaptureGroup"`). */
public class PatternCaptureGroupFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Compiled regex pattern (`"pattern"`). */
    public val pattern: Regex = Regex(require("pattern"))

    /** Whether original token is retained (`"preserveOriginal"`). */
    public val preserveOriginal: Boolean = getBoolean("preserveOriginal", true)

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = PatternCaptureGroupTokenFilter(preserveOriginal, listOf(pattern))
    public companion object { public const val NAME: String = "patternCaptureGroup" }
}

/** Factory for [PatternReplaceCharFilter] (`"patternReplace"`). */
public class PatternReplaceCharFilterFactory(args: Map<String, String> = emptyMap()) : CharFilterFactory(args) {
    /** Regex pattern (`"pattern"`). */
    public val pattern: Regex = Regex(require("pattern"))

    /** Replacement text (`"replacement"`). */
    public val replacement: String = get("replacement", "") ?: ""

    init { ensureNoUnknownArgs() }
    override fun create(): CharFilter = PatternReplaceCharFilter(pattern = pattern, replacement = replacement)
    override fun normalize(): CharFilter = create()
    public companion object { public const val NAME: String = "patternReplace" }
}

/** Factory for [PatternReplaceFilter] (`"patternReplace"`). */
public class PatternReplaceFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Regex pattern (`"pattern"`). */
    public val pattern: Regex = Regex(require("pattern"))

    /** Replacement text (`"replacement"`). */
    public val replacement: String = get("replacement", "") ?: ""

    /** Replacement mode (`"all"` or `"first"` via `"replace"`). */
    public val replace: String = get("replace", "all") ?: "all"

    init {
        require(replace == "all" || replace == "first") {
            "Configuration Error: 'replace' must be 'all' or 'first', got '$replace'"
        }
        ensureNoUnknownArgs()
    }

    override fun create(): TokenFilter =
        PatternReplaceFilter(pattern = pattern, replacement = replacement, all = replace == "all")

    public companion object { public const val NAME: String = "patternReplace" }
}

/** Factory for [PatternTokenizer] (`"pattern"`). */
public class PatternTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Delimiter or capture regex (`"pattern"`). */
    public val pattern: Regex = Regex(require("pattern"))

    /** Capture group index, or `-1` to split (`"group"`). */
    public val group: Int = getInt("group", -1)

    init { ensureNoUnknownArgs() }
    override fun create(): Analyzer = PatternTokenizer(pattern = pattern, group = group)
    public companion object { public const val NAME: String = "pattern" }
}

/** Factory for [PatternTypingFilter] (`"patternTyping"`). */
public class PatternTypingFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Optional file/rules parameter (`"patternFile"`). */
    public val patternFile: String? = get("patternFile")

    /** Parsed rules extracted from inline lines (`<flags> ::: <regex> ::: <typeTemplate>`). */
    public val rules: List<PatternTypingRule>

    init {
        val parsed = ArrayList<PatternTypingRule>()
        if (!patternFile.isNullOrBlank()) {
            for (rawLine in patternFile.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split(":::").map { it.trim() }
                if (parts.size >= 3) {
                    val flags = parts[0].toIntOrNull() ?: 0
                    parsed.add(PatternTypingRule(pattern = Regex(parts[1]), typeTemplate = parts[2], flags = flags))
                }
            }
        }
        rules = parsed
        ensureNoUnknownArgs()
    }

    /** Creates an attribute-aware [PatternTypingFilter]. */
    public fun createAttributed(): PatternTypingFilter = PatternTypingFilter(rules)

    override fun create(): TokenFilter = createAttributed().asPlainTokenFilter()
    public companion object { public const val NAME: String = "patternTyping" }
}

/** Factory for [SimplePatternSplitTokenizer] (`"simplePatternSplit"`). */
public class SimplePatternSplitTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Delimiter regex pattern (`"pattern"`). */
    public val pattern: String = require("pattern")

    init { ensureNoUnknownArgs() }
    override fun create(): Analyzer = SimplePatternSplitTokenizer(pattern = pattern)
    public companion object { public const val NAME: String = "simplePatternSplit" }
}

/** Factory for [SimplePatternTokenizer] (`"simplePattern"`). */
public class SimplePatternTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Token regex pattern (`"pattern"`). */
    public val pattern: String = require("pattern")

    init { ensureNoUnknownArgs() }
    override fun create(): Analyzer = SimplePatternTokenizer(pattern = pattern)
    public companion object { public const val NAME: String = "simplePattern" }
}

// ---------------------------------------------------------------------------
// Payloads (4)
// ---------------------------------------------------------------------------

/** Factory for [DelimitedPayloadTokenFilter] (`"delimitedPayload"`). */
public class DelimitedPayloadTokenFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Encoder name (`"float"`, `"integer"`, or `"identity"` from `"encoder"`). */
    public val encoderName: String = get("encoder") ?: require("encoder")

    /** Delimiter character separating term and payload (`"delimiter"`). */
    public val delimiter: Char = getChar("delimiter", DelimitedPayloadTokenFilter.DEFAULT_DELIMITER)

    /** Resolved [PayloadEncoder]. */
    public val encoder: PayloadEncoder = when (encoderName.trim().lowercase()) {
        "float" -> FloatEncoder
        "integer", "int" -> IntegerEncoder
        "identity" -> IdentityEncoder
        else -> throw IllegalArgumentException("Unknown payload encoder '$encoderName'")
    }

    init { ensureNoUnknownArgs() }

    /** Creates an attribute-aware [DelimitedPayloadTokenFilter]. */
    public fun createAttributed(): DelimitedPayloadTokenFilter =
        DelimitedPayloadTokenFilter(delimiter = delimiter, encoder = encoder)

    override fun create(): TokenFilter = createAttributed().asPlainTokenFilter()
    public companion object { public const val NAME: String = "delimitedPayload" }
}

/** Factory for [NumericPayloadTokenFilter] (`"numericPayload"`). */
public class NumericPayloadTokenFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Numeric float payload (`"payload"`). */
    public val payload: Float = get("payload")?.toFloatOrNull()
        ?: throw IllegalArgumentException("Missing or invalid float 'payload'")

    /** Matched token type (`"typeMatch"`). */
    public val typeMatch: String = require("typeMatch")

    init { ensureNoUnknownArgs() }

    /** Creates an attribute-aware [NumericPayloadTokenFilter]. */
    public fun createAttributed(): NumericPayloadTokenFilter =
        NumericPayloadTokenFilter(payload = payload, typeMatch = typeMatch)

    override fun create(): TokenFilter = createAttributed().asPlainTokenFilter()
    public companion object { public const val NAME: String = "numericPayload" }
}

/** Factory for [TokenOffsetPayloadTokenFilter] (`"tokenOffsetPayload"`). */
public class TokenOffsetPayloadTokenFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = TokenOffsetPayloadTokenFilter.asPlainTokenFilter()
    public companion object { public const val NAME: String = "tokenOffsetPayload" }
}

/** Factory for [TypeAsPayloadTokenFilter] (`"typeAsPayload"`). */
public class TypeAsPayloadTokenFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = TypeAsPayloadTokenFilter.asPlainTokenFilter()
    public companion object { public const val NAME: String = "typeAsPayload" }
}

// ---------------------------------------------------------------------------
// Synonym & Word2Vec (4)
// ---------------------------------------------------------------------------

/** Factory for [SynonymFilter] (`"synonym"`). */
public class SynonymFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Inline rules or resource name (`"synonyms"`). */
    public val synonyms: String = get("synonyms") ?: ""

    /** Synonym file format (`"solr"` or `"wordnet"`). */
    public val format: String = get("format", "solr") ?: "solr"

    /** Whether matching ignores case (`"ignoreCase"`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    /** Whether equivalence sets expand (`"expand"`). */
    public val expand: Boolean = getBoolean("expand", true)

    /** Built [SynonymMap] parsed when inline rule text is present. */
    public val map: SynonymMap

    init {
        get("tokenizerFactory")
        get("analyzer")
        map = parseSynonymRules(synonyms, format, expand)
        ensureNoUnknownArgs()
    }

    override fun create(): TokenFilter = SynonymFilter(synonyms = map, ignoreCase = ignoreCase)
    public companion object { public const val NAME: String = "synonym" }
}

/** Factory for [SynonymGraphFilter] (`"synonymGraph"`). */
public class SynonymGraphFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Inline rules or resource name (`"synonyms"`). */
    public val synonyms: String = get("synonyms") ?: ""

    /** Synonym file format (`"solr"` or `"wordnet"`). */
    public val format: String = get("format", "solr") ?: "solr"

    /** Whether matching ignores case (`"ignoreCase"`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    /** Whether equivalence sets expand (`"expand"`). */
    public val expand: Boolean = getBoolean("expand", true)

    /** Built [SynonymMap] parsed when inline rule text is present. */
    public val map: SynonymMap

    init {
        get("tokenizerFactory")
        get("analyzer")
        map = parseSynonymRules(synonyms, format, expand)
        ensureNoUnknownArgs()
    }

    override fun create(): TokenFilter = SynonymGraphFilter(synonyms = map, ignoreCase = ignoreCase)
    public companion object { public const val NAME: String = "synonymGraph" }
}

private fun parseSynonymRules(synonymsText: String, format: String, expand: Boolean): SynonymMap {
    if (synonymsText.isBlank() || (!synonymsText.contains("=>") && !synonymsText.contains(',') && !synonymsText.contains("s("))) {
        return SynonymMap.Builder().build()
    }
    return when (format.lowercase()) {
        "wordnet" -> SynonymMap.WordnetSynonymParser(dedup = true, expand = expand).apply {
            addRules(synonymsText)
        }.build()
        else -> SynonymMap.SolrSynonymParser(dedup = true, expand = expand).apply {
            addRules(synonymsText)
        }.build()
    }
}

/**
 * Pure-Kotlin factory caching [Word2VecSynonymProvider] instances keyed by model name, matching
 * Apache Lucene's `org.apache.lucene.analysis.synonym.word2vec.Word2VecSynonymProviderFactory`.
 */
public object Word2VecSynonymProviderFactory {
    /** Supported embedding model formats matching Lucene's `ModelType`. */
    public enum class ModelType {
        /** Deeplearning4j plain/compressed embedding format. */
        DL4J,
    }

    private val providers = HashMap<String, Word2VecSynonymProvider>()

    /**
     * Returns a cached [Word2VecSynonymProvider] for [modelFileName] or builds and caches it via
     * [modelContentProvider].
     */
    public fun getSynonymProvider(
        modelFileName: String,
        modelType: ModelType = ModelType.DL4J,
        modelContentProvider: () -> String,
    ): Word2VecSynonymProvider {
        providers[modelFileName]?.let { return it }
        val model = when (modelType) {
            ModelType.DL4J -> Word2VecModel.parseDl4jText(modelContentProvider())
        }
        val provider = Word2VecSynonymProvider(model)
        providers[modelFileName] = provider
        return provider
    }
}

/** Factory for [Word2VecSynonymFilter] (`"Word2VecSynonym"`). */
public class Word2VecSynonymFilterFactory(args: Map<String, String> = emptyMap()) :
    TokenFilterFactory(args), ResourceLoaderAware {
    /** Configured embedding model name (`"model"`). */
    public val modelName: String = require("model")

    /** Model format (`"DL4J"`). */
    public val format: Word2VecSynonymProviderFactory.ModelType =
        when (get("format", "DL4J")?.uppercase()) {
            "DL4J" -> Word2VecSynonymProviderFactory.ModelType.DL4J
            else -> throw IllegalArgumentException("Model format not supported")
        }

    /** Maximum synonyms emitted per term (`"maxSynonymsPerTerm"`). */
    public val maxSynonymsPerTerm: Int =
        getInt("maxSynonymsPerTerm", Word2VecSynonymFilter.DEFAULT_MAX_SYNONYMS_PER_TERM)

    /** Minimum scaled similarity threshold (`"minAcceptedSimilarity"`). */
    public val minAcceptedSimilarity: Float =
        getFloat("minAcceptedSimilarity", Word2VecSynonymFilter.DEFAULT_MIN_ACCEPTED_SIMILARITY)

    private var cachedProvider: Word2VecSynonymProvider? = null

    init { ensureNoUnknownArgs() }

    /** Loads or initializes the backing [Word2VecSynonymProvider] using [loader]. */
    override fun inform(loader: ResourceLoader) {
        cachedProvider = Word2VecSynonymProviderFactory.getSynonymProvider(modelName, format) {
            loader.openResource(modelName).decodeToString()
        }
    }

    /** Loads or initializes the backing [Word2VecSynonymProvider] using [loader]. */
    public fun inform(loader: FilesystemResourceLoader) {
        inform(loader.asResourceLoader())
    }

    /** Creates a [Word2VecSynonymFilter] backed by an explicit [provider]. */
    public fun create(provider: Word2VecSynonymProvider): Word2VecSynonymFilter =
        Word2VecSynonymFilter(
            synonymProvider = provider,
            maxSynonymsPerTerm = maxSynonymsPerTerm,
            minAcceptedSimilarity = minAcceptedSimilarity,
        )

    override fun create(): TokenFilter {
        val provider = cachedProvider ?: Word2VecSynonymProvider(
            Word2VecModel.parseDl4jText("0 1\n"),
        )
        return create(provider)
    }

    public companion object {
        /** Factory SPI name (`"Word2VecSynonym"`). */
        public const val NAME: String = "Word2VecSynonym"
    }
}
