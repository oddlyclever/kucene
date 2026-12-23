package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.store.ResourceLoader
import com.oddlyclever.kucene.store.ResourceLoaderAware

internal fun AttributedTokenFilter.asPlainTokenFilter(): TokenFilter = TokenFilter { tokens ->
    if (tokens.isEmpty()) emptyList() else filter(tokens.map { it.toAttributed() }).map { it.token }
}

private fun parseWordDelimiterFlags(
    getBool: (String, Boolean) -> Boolean,
): Int {
    var flags = 0
    if (getBool("generateWordParts", true)) flags = flags or WordDelimiterGraphFilter.GENERATE_WORD_PARTS
    if (getBool("generateNumberParts", true)) flags = flags or WordDelimiterGraphFilter.GENERATE_NUMBER_PARTS
    if (getBool("catenateWords", false)) flags = flags or WordDelimiterGraphFilter.CATENATE_WORDS
    if (getBool("catenateNumbers", false)) flags = flags or WordDelimiterGraphFilter.CATENATE_NUMBERS
    if (getBool("catenateAll", false)) flags = flags or WordDelimiterGraphFilter.CATENATE_ALL
    if (getBool("splitOnCaseChange", true)) flags = flags or WordDelimiterGraphFilter.SPLIT_ON_CASE_CHANGE
    if (getBool("preserveOriginal", false)) flags = flags or WordDelimiterGraphFilter.PRESERVE_ORIGINAL
    if (getBool("splitOnNumerics", true)) flags = flags or WordDelimiterGraphFilter.SPLIT_ON_NUMERICS
    if (getBool("stemEnglishPossessive", true)) flags = flags or WordDelimiterGraphFilter.STEM_ENGLISH_POSSESSIVE
    return flags
}

// ---------------------------------------------------------------------------
// Core
// ---------------------------------------------------------------------------

/** Factory for [CaseFoldingFilter] (`"caseFolding"`). */
public class CaseFoldingFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = CaseFoldingFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "caseFolding" }
}

/** Factory for [DecimalDigitFilter] (`"decimalDigit"`). */
public class DecimalDigitFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = DecimalDigitFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "decimalDigit" }
}

/** Factory for [FlattenGraphFilter] (`"flattenGraph"`). */
public class FlattenGraphFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = FlattenGraphFilter()
    public companion object { public const val NAME: String = "flattenGraph" }
}

/** Factory for [KeywordTokenizer] (`"keyword"`). */
public class KeywordTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Maximum token buffer size (`"maxTokenLen"`). */
    public val maxTokenLen: Int = getInt("maxTokenLen", KeywordTokenizer.DEFAULT_BUFFER_SIZE)

    init { ensureNoUnknownArgs() }
    override fun create(): Analyzer = KeywordTokenizer(bufferSize = maxTokenLen)
    public companion object { public const val NAME: String = "keyword" }
}

/** Factory for [LetterTokenizer] (`"letter"`). */
public class LetterTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Maximum token length (`"maxTokenLen"`). */
    public val maxTokenLen: Int = getInt("maxTokenLen", LetterTokenizer.DEFAULT_MAX_WORD_LEN)

    init { ensureNoUnknownArgs() }
    override fun create(): Analyzer = LetterTokenizer(maxTokenLen = maxTokenLen)
    public companion object { public const val NAME: String = "letter" }
}

/** Factory for [LowerCaseFilter] (`"lowercase"`). */
public class LowerCaseFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = LowerCaseFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "lowercase" }
}

/** Factory for [StopFilter] (`"stop"`). */
public class StopFilterFactory(args: Map<String, String> = emptyMap()) : AbstractWordsFileFilterFactory(args) {
    /** Configured stop-word set (falls back to [EnglishStopWords] when `"words"` is omitted). */
    public val stopWords: Set<String>
        get() = if (words.isNotEmpty()) words else EnglishStopWords

    init { ensureNoUnknownArgs() }
    override fun createDefaultWords(): Set<String> = EnglishStopWords
    override fun create(): TokenFilter = StopFilter(stopWords = stopWords)
    public companion object { public const val NAME: String = "stop" }
}

/** Factory for [TypeTokenFilter] (`"type"`). */
public class TypeTokenFilterFactory(args: Map<String, String> = emptyMap()) :
    TokenFilterFactory(args), ResourceLoaderAware {
    /** Token type names configured via `"types"` or [stopTypesFile]. */
    public val stopTypesFile: String? = get("types")

    /** Configured token type names parsed from inline `"types"` or loaded via [inform]. */
    public var stopTypes: Set<String> = stopTypesFile
        ?.split(',')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.toSet()
        ?: emptySet()
        private set

    /** Whether [stopTypes] acts as a whitelist rather than a blacklist (`"useWhitelist"`). */
    public val useWhitelist: Boolean = getBoolean("useWhitelist", false)

    init { ensureNoUnknownArgs() }

    override fun inform(loader: ResourceLoader) {
        val fileSpec = stopTypesFile ?: return
        val loaded = LinkedHashSet<String>()
        for (file in splitFileNames(fileSpec)) {
            loaded.addAll(getLines(loader, file))
        }
        stopTypes = loaded
    }

    /** Creates an attribute-aware [TypeTokenFilter]. */
    public fun createAttributed(): TypeTokenFilter = TypeTokenFilter(stopTypes = stopTypes, useWhiteList = useWhitelist)

    override fun create(): TokenFilter = createAttributed().asPlainTokenFilter()
    public companion object { public const val NAME: String = "type" }
}

/** Factory for [UpperCaseFilter] (`"uppercase"`). */
public class UpperCaseFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = UpperCaseFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "uppercase" }
}

/** Factory for [WhitespaceTokenizer] / [UnicodeWhitespaceTokenizer] (`"whitespace"`). */
public class WhitespaceTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Whitespace rule selector (`"java"` or `"unicode"`). */
    public val rule: String = get("rule", RULE_JAVA) ?: RULE_JAVA

    /** Maximum token length (`"maxTokenLen"`). */
    public val maxTokenLen: Int = getInt("maxTokenLen", CharTokenizer.DEFAULT_MAX_WORD_LEN)

    init {
        require(rule == RULE_JAVA || rule == RULE_UNICODE) {
            "rule '$rule' is not valid (use $RULE_JAVA or $RULE_UNICODE)"
        }
        ensureNoUnknownArgs()
    }

    override fun create(): Analyzer = when (rule) {
        RULE_UNICODE -> UnicodeWhitespaceTokenizer(maxTokenLen = maxTokenLen)
        else -> WhitespaceTokenizer(maxTokenLen = maxTokenLen)
    }

    public companion object {
        /** Factory SPI name (`"whitespace"`). */
        public const val NAME: String = "whitespace"

        /** Java/Lucene whitespace rule (`"java"`). */
        public const val RULE_JAVA: String = "java"

        /** Unicode `WHITESPACE` property rule (`"unicode"`). */
        public const val RULE_UNICODE: String = "unicode"
    }
}

// ---------------------------------------------------------------------------
// CharFilter
// ---------------------------------------------------------------------------

/** Factory for [HTMLStripCharFilter] (`"htmlStrip"`). */
public class HTMLStripCharFilterFactory(args: Map<String, String> = emptyMap()) : CharFilterFactory(args) {
    /** Optional set of tag names whose markup is preserved (`"escapedTags"`). */
    public val escapedTags: Set<String>? = getSet("escapedTags")

    init { ensureNoUnknownArgs() }
    override fun create(): CharFilter = HTMLStripCharFilter(escapedTags = escapedTags)
    public companion object { public const val NAME: String = "htmlStrip" }
}

/** Factory for [MappingCharFilter] (`"mapping"`). */
public class MappingCharFilterFactory(args: Map<String, String> = emptyMap()) :
    CharFilterFactory(args), ResourceLoaderAware {
    /** Optional mapping resource name(s) or inline `"a=>b"` comma-separated rules (`"mapping"`). */
    public val mapping: String? = get("mapping")

    /** Built [NormalizeCharMap] parsed from inline `"a=>b"` mappings or loaded via [inform]. */
    public var normMap: NormalizeCharMap
        private set

    init {
        val builder = NormalizeCharMap.Builder()
        if (!mapping.isNullOrBlank() && mapping.contains("=>")) {
            parseMappingLines(mapping.split(',', '\n', '\r'), builder)
        }
        normMap = builder.build()
        ensureNoUnknownArgs()
    }

    override fun inform(loader: ResourceLoader) {
        val mappingSpec = mapping ?: return
        val builder = NormalizeCharMap.Builder()
        for (file in splitFileNames(mappingSpec)) {
            parseMappingLines(getLines(loader, file), builder)
        }
        normMap = builder.build()
    }

    /** Creates a [MappingCharFilter] backed by a custom [map]. */
    public fun create(map: NormalizeCharMap): MappingCharFilter = MappingCharFilter(map)

    override fun create(): CharFilter = MappingCharFilter(normMap)
    override fun normalize(): CharFilter = create()

    public companion object {
        /** Factory SPI name (`"mapping"`). */
        public const val NAME: String = "mapping"

        private fun parseMappingLines(lines: Iterable<String>, builder: NormalizeCharMap.Builder) {
            for (raw in lines) {
                val idx = raw.indexOf("=>")
                if (idx <= 0) continue
                val lhs = parseQuotedOrPlain(raw.substring(0, idx).trim())
                val rhs = parseQuotedOrPlain(raw.substring(idx + 2).trim())
                if (lhs.isNotEmpty()) builder.add(lhs, rhs)
            }
        }

        private fun parseQuotedOrPlain(token: String): String {
            if (token.length >= 2 && token.startsWith('"') && token.endsWith('"')) {
                val inner = token.substring(1, token.length - 1)
                val sb = StringBuilder(inner.length)
                var i = 0
                while (i < inner.length) {
                    val ch = inner[i++]
                    if (ch == '\\' && i < inner.length) {
                        when (val esc = inner[i++]) {
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> if (i + 4 <= inner.length) {
                                sb.append(inner.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> sb.append(esc)
                        }
                    } else {
                        sb.append(ch)
                    }
                }
                return sb.toString()
            }
            return token
        }
    }
}

// ---------------------------------------------------------------------------
// Classic / Email / Wikipedia / Path / NGram / MinHash / Reverse / Shingle
// ---------------------------------------------------------------------------

/** Factory for [ClassicFilter] (`"classic"`). */
public class ClassicFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ClassicFilter
    public companion object { public const val NAME: String = "classic" }
}

/** Factory for [ClassicTokenizer] (`"classic"`). */
public class ClassicTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Maximum token length (`"maxTokenLength"`). */
    public val maxTokenLength: Int = getInt("maxTokenLength", ClassicTokenizer.DEFAULT_MAX_TOKEN_LENGTH)

    init { ensureNoUnknownArgs() }
    override fun create(): Analyzer = ClassicTokenizer(maxTokenLength = maxTokenLength)
    public companion object { public const val NAME: String = "classic" }
}

/** Factory for [UAX29URLEmailTokenizer] (`"uax29UrlEmail"`). */
public class UAX29URLEmailTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Maximum token length (`"maxTokenLength"`). */
    public val maxTokenLength: Int = getInt("maxTokenLength", UAX29URLEmailTokenizer.DEFAULT_MAX_TOKEN_LENGTH)

    init { ensureNoUnknownArgs() }
    override fun create(): Analyzer = UAX29URLEmailTokenizer(maxTokenLength = maxTokenLength)
    public companion object { public const val NAME: String = "uax29UrlEmail" }
}

/** Factory for [WikipediaTokenizer] (`"wikipedia"`). */
public class WikipediaTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Output mode (`"tokenOutput"`, defaults to `WikipediaTokenizer.TOKENS_ONLY`). */
    public val tokenOutput: Int = when (val raw = get("tokenOutput")?.trim()?.uppercase()) {
        null, "", "0", "TOKENS_ONLY" -> WikipediaTokenizer.TOKENS_ONLY
        "1", "UNTOKENIZED_ONLY" -> WikipediaTokenizer.UNTOKENIZED_ONLY
        "2", "BOTH" -> WikipediaTokenizer.BOTH
        else -> raw.toIntOrNull()
            ?: throw IllegalArgumentException("Invalid WikipediaTokenizer tokenOutput '$raw'")
    }

    /** Token types left untokenized when `tokenOutput != TOKENS_ONLY` (`"untokenizedTypes"`). */
    public val untokenizedTypes: Set<String> = getSet("untokenizedTypes") ?: emptySet()

    init { ensureNoUnknownArgs() }
    override fun create(): Analyzer = WikipediaTokenizer(tokenOutput = tokenOutput, untokenizedTypes = untokenizedTypes)
    public companion object { public const val NAME: String = "wikipedia" }
}

/** Factory for [PathHierarchyTokenizer] / [ReversePathHierarchyTokenizer] (`"pathHierarchy"`). */
public class PathHierarchyTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Path separator character (`"delimiter"`). */
    public val delimiter: Char = getChar("delimiter", PathHierarchyTokenizer.DEFAULT_DELIMITER)

    /** Output separator character (`"replace"`). */
    public val replacement: Char = getChar("replace", delimiter)

    /** Leading path components skipped (`"skip"`). */
    public val skip: Int = getInt("skip", PathHierarchyTokenizer.DEFAULT_SKIP)

    /** Whether paths are split in reverse suffix order (`"reverse"`). */
    public val reverse: Boolean = getBoolean("reverse", false)

    init {
        getInt("bufferSize", 1024)
        ensureNoUnknownArgs()
    }

    override fun create(): Analyzer = if (reverse) {
        ReversePathHierarchyTokenizer(delimiter = delimiter, replacement = replacement, skip = skip)
    } else {
        PathHierarchyTokenizer(delimiter = delimiter, replacement = replacement, skip = skip)
    }

    public companion object { public const val NAME: String = "pathHierarchy" }
}

/** Factory for [EdgeNGramTokenFilter] (`"edgeNGram"`). */
public class EdgeNGramFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Minimum n-gram length (`"minGramSize"`). */
    public val minGramSize: Int = getInt("minGramSize", 1)

    /** Maximum n-gram length (`"maxGramSize"`). */
    public val maxGramSize: Int = getInt("maxGramSize", 1)

    /** Whether the original un-chopped term is preserved (`"preserveOriginal"`). */
    public val preserveOriginal: Boolean = getBoolean("preserveOriginal", false)

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter =
        EdgeNGramTokenFilter(minGram = minGramSize, maxGram = maxGramSize, preserveOriginal = preserveOriginal)
    public companion object { public const val NAME: String = "edgeNGram" }
}

/** Factory for [EdgeNGramTokenizer] (`"edgeNGram"`). */
public class EdgeNGramTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Minimum n-gram length (`"minGramSize"`). */
    public val minGramSize: Int = getInt("minGramSize", EdgeNGramTokenizer.DEFAULT_MIN_GRAM_SIZE)

    /** Maximum n-gram length (`"maxGramSize"`). */
    public val maxGramSize: Int = getInt("maxGramSize", EdgeNGramTokenizer.DEFAULT_MAX_GRAM_SIZE)

    init { ensureNoUnknownArgs() }
    override fun create(): Analyzer = EdgeNGramTokenizer(minGram = minGramSize, maxGram = maxGramSize)
    public companion object { public const val NAME: String = "edgeNGram" }
}

/** Factory for [NGramTokenFilter] (`"nGram"`). */
public class NGramFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Minimum n-gram length (`"minGramSize"`). */
    public val minGramSize: Int = getInt("minGramSize", 1)

    /** Maximum n-gram length (`"maxGramSize"`). */
    public val maxGramSize: Int = getInt("maxGramSize", 2)

    /** Whether the original un-chopped term is preserved (`"preserveOriginal"`). */
    public val preserveOriginal: Boolean = getBoolean("preserveOriginal", false)

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter =
        NGramTokenFilter(minGram = minGramSize, maxGram = maxGramSize, preserveOriginal = preserveOriginal)
    public companion object { public const val NAME: String = "nGram" }
}

/** Factory for [NGramTokenizer] (`"nGram"`). */
public class NGramTokenizerFactory(args: Map<String, String> = emptyMap()) : TokenizerFactory(args) {
    /** Minimum n-gram length (`"minGramSize"`). */
    public val minGramSize: Int = getInt("minGramSize", NGramTokenizer.DEFAULT_MIN_NGRAM_SIZE)

    /** Maximum n-gram length (`"maxGramSize"`). */
    public val maxGramSize: Int = getInt("maxGramSize", NGramTokenizer.DEFAULT_MAX_NGRAM_SIZE)

    init { ensureNoUnknownArgs() }
    override fun create(): Analyzer = NGramTokenizer(minGram = minGramSize, maxGram = maxGramSize)
    public companion object { public const val NAME: String = "nGram" }
}

/** Factory for [MinHashFilter] (`"minHash"`). */
public class MinHashFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Hash family count (`"hashCount"`). */
    public val hashCount: Int

    /** Bucket count (`"bucketCount"`). */
    public val bucketCount: Int

    /** Signature set size per bucket (`"hashSetSize"`). */
    public val hashSetSize: Int

    /** Whether rotation backfilling is enabled (`"withRotation"`). */
    public val withRotation: Boolean

    init {
        val defaults = MinHashFilter()
        hashCount = getInt("hashCount", defaults.hashCount)
        bucketCount = getInt("bucketCount", defaults.bucketCount)
        hashSetSize = getInt("hashSetSize", defaults.hashSetSize)
        withRotation = getBoolean("withRotation", defaults.withRotation)
        ensureNoUnknownArgs()
    }
    override fun create(): TokenFilter = MinHashFilter(hashCount, bucketCount, hashSetSize, withRotation)
    public companion object { public const val NAME: String = "minHash" }
}

/** Factory for [ReverseStringFilter] (`"reverseString"`). */
public class ReverseStringFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ReverseStringFilter()
    public companion object { public const val NAME: String = "reverseString" }
}

/** Factory for [FixedShingleFilter] (`"fixedShingle"`). */
public class FixedShingleFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Fixed shingle size (`"shingleSize"`). */
    public val shingleSize: Int = getInt("shingleSize", FixedShingleFilter.DEFAULT_SHINGLE_SIZE)

    /** Separator placed between shingle terms (`"tokenSeparator"`). */
    public val tokenSeparator: String = get("tokenSeparator", FixedShingleFilter.DEFAULT_TOKEN_SEPARATOR)
        ?: FixedShingleFilter.DEFAULT_TOKEN_SEPARATOR

    /** Filler term inserted for position holes (`"fillerToken"`). */
    public val fillerToken: String = get("fillerToken", FixedShingleFilter.DEFAULT_FILLER_TOKEN)
        ?: FixedShingleFilter.DEFAULT_FILLER_TOKEN

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = FixedShingleFilter(shingleSize, tokenSeparator, fillerToken)
    public companion object { public const val NAME: String = "fixedShingle" }
}

/** Factory for [ShingleFilter] (`"shingle"`). */
public class ShingleFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Minimum shingle length (`"minShingleSize"`). */
    public val minShingleSize: Int = getInt("minShingleSize", ShingleFilter.DEFAULT_MIN_SHINGLE_SIZE)

    /** Maximum shingle length (`"maxShingleSize"`). */
    public val maxShingleSize: Int = getInt("maxShingleSize", ShingleFilter.DEFAULT_MAX_SHINGLE_SIZE)

    /** Whether original unigrams are output (`"outputUnigrams"`). */
    public val outputUnigrams: Boolean = getBoolean("outputUnigrams", true)

    /** Whether unigrams are emitted when no shingles form (`"outputUnigramsIfNoShingles"`). */
    public val outputUnigramsIfNoShingles: Boolean = getBoolean("outputUnigramsIfNoShingles", false)

    /** Separator placed between shingle terms (`"tokenSeparator"`). */
    public val tokenSeparator: String = get("tokenSeparator", ShingleFilter.DEFAULT_TOKEN_SEPARATOR)
        ?: ShingleFilter.DEFAULT_TOKEN_SEPARATOR

    /** Filler token for position gaps (`"fillerToken"`). */
    public val fillerToken: String = get("fillerToken", ShingleFilter.DEFAULT_FILLER_TOKEN)
        ?: ShingleFilter.DEFAULT_FILLER_TOKEN

    init { ensureNoUnknownArgs() }

    override fun create(): TokenFilter = ShingleFilter(
        minShingleSize = minShingleSize,
        maxShingleSize = maxShingleSize,
        outputUnigrams = outputUnigrams,
        outputUnigramsIfNoShingles = outputUnigramsIfNoShingles,
        tokenSeparator = tokenSeparator,
        fillerToken = fillerToken,
    )

    public companion object { public const val NAME: String = "shingle" }
}

// ---------------------------------------------------------------------------
// Miscellaneous (28)
// ---------------------------------------------------------------------------

/** Factory for [ASCIIFoldingFilter] (`"asciiFolding"`). */
public class ASCIIFoldingFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Whether original tokens are emitted alongside folded tokens (`"preserveOriginal"`). */
    public val preserveOriginal: Boolean = getBoolean("preserveOriginal", false)

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ASCIIFoldingFilter(preserveOriginal = preserveOriginal)
    override fun normalize(): TokenFilter = ASCIIFoldingFilter(preserveOriginal = false)
    public companion object { public const val NAME: String = "asciiFolding" }
}

/** Factory for [CapitalizationFilter] (`"capitalization"`). */
public class CapitalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Whether capitalization applies only to the first token (`"onlyFirstWord"`). */
    public val onlyFirstWord: Boolean = getBoolean("onlyFirstWord", true)

    /** Optional words kept uncased (`"keep"`). */
    public val keep: Set<String>? = getSet("keep")

    /** Whether the first character is forced uppercase (`"forceFirstLetter"`). */
    public val forceFirstLetter: Boolean = getBoolean("forceFirstLetter", true)

    /** Optional prefixes kept intact (`"okPrefix"`). */
    public val okPrefix: Set<String>? = getSet("okPrefix")

    /** Minimum word length subject to capitalization (`"minWordLength"`). */
    public val minWordLength: Int = getInt("minWordLength", 0)

    /** Maximum word count considered (`"maxWordCount"`). */
    public val maxWordCount: Int = getInt("maxWordCount", CapitalizationFilter.DEFAULT_MAX_WORD_COUNT)

    /** Maximum token length (`"maxTokenLength"`). */
    public val maxTokenLength: Int = getInt("maxTokenLength", CapitalizationFilter.DEFAULT_MAX_TOKEN_LENGTH)

    init { ensureNoUnknownArgs() }

    override fun create(): TokenFilter = CapitalizationFilter(
        onlyFirstWord = onlyFirstWord,
        keep = keep,
        forceFirstLetter = forceFirstLetter,
        okPrefix = okPrefix,
        minWordLength = minWordLength,
        maxWordCount = maxWordCount,
        maxTokenLength = maxTokenLength,
    )

    public companion object { public const val NAME: String = "capitalization" }
}

/** Factory for [CodepointCountFilter] (`"codepointCount"`). */
public class CodepointCountFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Inclusive minimum code-point length (`"min"`). */
    public val min: Int = requireInt("min")

    /** Inclusive maximum code-point length (`"max"`). */
    public val max: Int = requireInt("max")

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = CodepointCountFilter(min = min, max = max)
    public companion object { public const val NAME: String = "codepointCount" }
}

/** Factory for [ConcatenateGraphFilter] (`"concatenateGraph"`). */
public class ConcatenateGraphFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Whether separator characters are inserted (`"preserveSep"`). */
    public val preserveSep: Boolean = getBoolean("preserveSep", true)

    /** Whether missing positions add extra separators (`"preservePositionIncrements"`). */
    public val preservePositionIncrements: Boolean = getBoolean("preservePositionIncrements", true)

    /** Maximum graph expansion paths (`"maxGraphExpansions"`). */
    public val maxGraphExpansions: Int = getInt("maxGraphExpansions", 10_000)

    init { ensureNoUnknownArgs() }

    override fun create(): TokenFilter = ConcatenateGraphFilter(
        preserveSep = preserveSep,
        preservePositionIncrements = preservePositionIncrements,
        maxGraphExpansions = maxGraphExpansions,
    )

    public companion object { public const val NAME: String = "concatenateGraph" }
}

/**
 * Base factory for conditional token filters (`ProtectedTermFilterFactory`), matching Apache
 * Lucene's `org.apache.lucene.analysis.miscellaneous.ConditionalTokenFilterFactory`.
 */
public open class ConditionalTokenFilterFactory(
    args: Map<String, String> = emptyMap(),
) : TokenFilterFactory(args), ResourceLoaderAware {
    private var configuredInnerFilters: List<TokenFilter> = emptyList()
    private var configuredInnerFactories: List<TokenFilterFactory> = emptyList()

    /** Inner filter factories configured in sequence when constructing a chain. */
    protected val innerFilters: List<TokenFilter>
        get() = configuredInnerFilters

    /** Registers inner [TokenFilter] instances executed conditionally. */
    public fun setInnerFilters(filters: List<TokenFilter>) {
        configuredInnerFilters = filters.toList()
    }

    /** Registers inner [TokenFilterFactory] instances whose resources are loaded during [inform]. */
    public fun setInnerFactories(factories: List<TokenFilterFactory>) {
        configuredInnerFactories = factories.toList()
        configuredInnerFilters = factories.map { it.create() }
    }

    final override fun inform(loader: ResourceLoader) {
        for (factory in configuredInnerFactories) {
            if (factory is ResourceLoaderAware) {
                factory.inform(loader)
            }
        }
        if (configuredInnerFactories.isNotEmpty()) {
            configuredInnerFilters = configuredInnerFactories.map { it.create() }
        }
        doInform(loader)
    }

    /** Template hook for subclasses to load resources when [inform] runs. */
    protected open fun doInform(loader: ResourceLoader) {}

    /** Creates the wrapped filter pipeline using [innerFilters]. */
    protected open fun createConditional(input: List<Token>, inner: TokenFilter): List<Token> =
        inner.filter(input)

    override fun create(): TokenFilter {
        val delegate = TokenFilter { tokens ->
            var cur = tokens
            for (f in innerFilters) {
                cur = f.filter(cur)
            }
            cur
        }
        return ConditionalTokenFilter(delegate) { true }
    }

    public companion object {
        /** Factory SPI name (`"conditional"`). */
        public const val NAME: String = "conditional"
    }
}

/**
 * Factory for [DateRecognizerFilter] (`"dateRecognizer"`).
 *
 * Lucene's `getDataFormat()` (`java.text.DateFormat`) is intentionally omitted because date pattern
 * matching in Kucene is pure Kotlin Multiplatform.
 */
public class DateRecognizerFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Date format pattern (`"datePattern"` or `"pattern"`). */
    public val datePattern: String = get("datePattern")
        ?: get("pattern")
        ?: DateRecognizerFilter.DEFAULT_DATE_PATTERN

    /** Whether lenient calendar bounds are allowed (`"lenient"`). */
    public val lenient: Boolean = getBoolean("lenient", false)

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = DateRecognizerFilter(pattern = datePattern, lenient = lenient)
    public companion object { public const val NAME: String = "dateRecognizer" }
}

/** Factory for [DelimitedTermFrequencyTokenFilter] (`"delimitedTermFrequency"`). */
public class DelimitedTermFrequencyTokenFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Delimiter character separating term and integer TF (`"delimiter"`). */
    public val delimiter: Char = getChar("delimiter", DelimitedTermFrequencyTokenFilter.DEFAULT_DELIMITER)

    init { ensureNoUnknownArgs() }

    /** Creates an attribute-aware [DelimitedTermFrequencyTokenFilter]. */
    public fun createAttributed(): DelimitedTermFrequencyTokenFilter =
        DelimitedTermFrequencyTokenFilter(delimiter = delimiter)

    override fun create(): TokenFilter = createAttributed().asPlainTokenFilter()
    public companion object { public const val NAME: String = "delimitedTermFrequency" }
}

/** Factory for [DropIfFlaggedFilter] (`"dropIfFlagged"`). */
public class DropIfFlaggedFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Flag bitmask dropped by the filter (`"dropFlags"`). */
    public val dropFlags: Int = getInt("dropFlags", 0)

    init { ensureNoUnknownArgs() }

    /** Creates an attribute-aware [DropIfFlaggedFilter]. */
    public fun createAttributed(): DropIfFlaggedFilter = DropIfFlaggedFilter(dropFlags = dropFlags)

    override fun create(): TokenFilter = createAttributed().asPlainTokenFilter()
    public companion object { public const val NAME: String = "dropIfFlagged" }
}

/** Factory for [FingerprintFilter] (`"fingerprint"`). */
public class FingerprintFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Maximum output fingerprint length (`"maxOutputTokenSize"`). */
    public val maxOutputTokenSize: Int = getInt("maxOutputTokenSize", FingerprintFilter.DEFAULT_MAX_OUTPUT_TOKEN_SIZE)

    /** Term separator character (`"separator"`). */
    public val separator: Char = getChar("separator", FingerprintFilter.DEFAULT_SEPARATOR)

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = FingerprintFilter(maxOutputTokenSize = maxOutputTokenSize, separator = separator)
    public companion object { public const val NAME: String = "fingerprint" }
}

/** Factory for [FixBrokenOffsetsFilter] (`"fixBrokenOffsets"`). */
public class FixBrokenOffsetsFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = FixBrokenOffsetsFilter
    public companion object { public const val NAME: String = "fixBrokenOffsets" }
}

/** Factory for [HyphenatedWordsFilter] (`"hyphenatedWords"`). */
public class HyphenatedWordsFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = HyphenatedWordsFilter
    public companion object { public const val NAME: String = "hyphenatedWords" }
}

/** Factory for [KeepWordFilter] (`"keepWord"`). */
public class KeepWordFilterFactory(args: Map<String, String> = emptyMap()) : AbstractWordsFileFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = KeepWordFilter(words = words)
    public companion object { public const val NAME: String = "keepWord" }
}

/** Factory for [SetKeywordMarkerFilter] (`"keywordMarker"`). */
public class KeywordMarkerFilterFactory(args: Map<String, String> = emptyMap()) :
    TokenFilterFactory(args), ResourceLoaderAware {
    /** Optional protected keyword pattern (`"pattern"`). */
    public val pattern: String? = get("pattern")

    private val protectedWordFiles: String? = get("protected")

    /** Protected keyword entries from `"protected"` or loaded via [inform]. */
    public var protectedWords: Set<String> = protectedWordFiles
        ?.split(',')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.toSet()
        ?: emptySet()
        private set

    /** Whether keyword matching ignores case (`"ignoreCase"`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    init { ensureNoUnknownArgs() }

    override fun inform(loader: ResourceLoader) {
        val files = protectedWordFiles ?: return
        protectedWords = getWordSet(loader, files, ignoreCase)
    }

    /** Creates an attribute-aware [KeywordMarkerFilter]. */
    public fun createAttributed(): KeywordMarkerFilter = if (pattern != null) {
        val options = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
        PatternKeywordMarkerFilter(Regex(pattern, options))
    } else {
        SetKeywordMarkerFilter(keywordSet = protectedWords, ignoreCase = ignoreCase)
    }

    override fun create(): TokenFilter = createAttributed().asPlainTokenFilter()
    public companion object { public const val NAME: String = "keywordMarker" }
}

/** Factory for [KeywordRepeatFilter] (`"keywordRepeat"`). */
public class KeywordRepeatFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = KeywordRepeatFilter.asPlainTokenFilter()
    public companion object { public const val NAME: String = "keywordRepeat" }
}

/** Factory for [LengthFilter] (`"length"`). */
public class LengthFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Inclusive minimum token length (`"min"`). */
    public val min: Int = requireInt("min")

    /** Inclusive maximum token length (`"max"`). */
    public val max: Int = requireInt("max")

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = LengthFilter(min = min, max = max)
    public companion object { public const val NAME: String = "length" }
}

/** Factory for [LimitTokenCountFilter] (`"limitTokenCount"`). */
public class LimitTokenCountFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Maximum number of tokens retained (`"maxTokenCount"`). */
    public val maxTokenCount: Int = requireInt("maxTokenCount")

    /** Whether remaining tokens in upstream consumers should be drained (`"consumeAllTokens"`). */
    public val consumeAllTokens: Boolean = getBoolean("consumeAllTokens", false)

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = LimitTokenCountFilter(maxTokenCount = maxTokenCount)
    public companion object { public const val NAME: String = "limitTokenCount" }
}

/** Factory for [LimitTokenOffsetFilter] (`"limitTokenOffset"`). */
public class LimitTokenOffsetFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Maximum allowed token start offset (`"maxStartOffset"`). */
    public val maxStartOffset: Int = requireInt("maxStartOffset")

    /** Whether upstream tokens should be drained (`"consumeAllTokens"`). */
    public val consumeAllTokens: Boolean = getBoolean("consumeAllTokens", false)

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = LimitTokenOffsetFilter(maxStartOffset = maxStartOffset)
    public companion object { public const val NAME: String = "limitTokenOffset" }
}

/** Factory for [LimitTokenPositionFilter] (`"limitTokenPosition"`). */
public class LimitTokenPositionFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Maximum token position (`"maxTokenPosition"`). */
    public val maxTokenPosition: Int = requireInt("maxTokenPosition")

    /** Whether upstream tokens should be drained (`"consumeAllTokens"`). */
    public val consumeAllTokens: Boolean = getBoolean("consumeAllTokens", false)

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = LimitTokenPositionFilter(maxTokenPosition = maxTokenPosition)
    public companion object { public const val NAME: String = "limitTokenPosition" }
}

/** Factory for [ProtectedTermFilter] (`"protectedTerm"`). */
public class ProtectedTermFilterFactory(
    args: Map<String, String> = emptyMap(),
) : ConditionalTokenFilterFactory(args) {
    private val protectedTermFiles: String? = get("protected")

    /** Protected terms parameter (`"protected"`) or terms loaded via [doInform]. */
    public var protectedTerms: Set<String> = protectedTermFiles
        ?.split(',')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.toSet()
        ?: emptySet()
        private set

    /** Whether matching ignores case (`"ignoreCase"`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    init {
        getBoolean("wrappedFilters", false)
        ensureNoUnknownArgs()
    }

    override fun doInform(loader: ResourceLoader) {
        val files = protectedTermFiles ?: return
        protectedTerms = getWordSet(loader, files, ignoreCase)
    }

    override fun create(): TokenFilter {
        val inner = super.create()
        return ProtectedTermFilter(protectedTerms = protectedTerms, delegate = inner, ignoreCase = ignoreCase)
    }

    /** Creates a [ProtectedTermFilter] wrapping explicit [delegate]. */
    public fun create(delegate: TokenFilter): ProtectedTermFilter =
        ProtectedTermFilter(protectedTerms = protectedTerms, delegate = delegate, ignoreCase = ignoreCase)

    public companion object {
        /** Factory SPI name (`"protectedTerm"`). */
        public const val NAME: String = "protectedTerm"
    }
}

/** Factory for [RemoveDuplicatesTokenFilter] (`"removeDuplicates"`). */
public class RemoveDuplicatesTokenFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = RemoveDuplicatesTokenFilter
    public companion object { public const val NAME: String = "removeDuplicates" }
}

/** Factory for [ScandinavianFoldingFilter] (`"scandinavianFolding"`). */
public class ScandinavianFoldingFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ScandinavianFoldingFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "scandinavianFolding" }
}

/** Factory for [ScandinavianNormalizationFilter] (`"scandinavianNormalization"`). */
public class ScandinavianNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ScandinavianNormalizationFilter()
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "scandinavianNormalization" }
}

/** Factory for [StemmerOverrideFilter] (`"stemmerOverride"`). */
public class StemmerOverrideFilterFactory(args: Map<String, String> = emptyMap()) :
    TokenFilterFactory(args), ResourceLoaderAware {
    /** Optional dictionary parameter (`"dictionary"`). */
    public val dictionary: String? = get("dictionary")

    /** Whether matching is case-insensitive (`"ignoreCase"`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    /** Explicit stem overrides parsed from inline rules or loaded via [inform]. */
    public var overrides: Map<String, String>
        private set

    init {
        val map = LinkedHashMap<String, String>()
        if (!dictionary.isNullOrBlank()) {
            parseOverrideLines(dictionary.split('\n', ',', '\r'), map)
        }
        overrides = map
        ensureNoUnknownArgs()
    }

    override fun inform(loader: ResourceLoader) {
        val dictFiles = dictionary ?: return
        val map = LinkedHashMap<String, String>()
        for (file in splitFileNames(dictFiles)) {
            parseOverrideLines(getLines(loader, file), map)
        }
        overrides = map
    }

    override fun create(): TokenFilter = StemmerOverrideFilter(overrides = overrides, ignoreCase = ignoreCase)

    public companion object {
        /** Factory SPI name (`"stemmerOverride"`). */
        public const val NAME: String = "stemmerOverride"

        private fun parseOverrideLines(lines: Iterable<String>, out: MutableMap<String, String>) {
            for (line in lines) {
                val sepIdx = line.indexOf('\t').let { if (it >= 0) it else line.indexOf('=') }
                if (sepIdx > 0) {
                    val key = line.substring(0, sepIdx).trim()
                    val value = line.substring(sepIdx + 1).trim()
                    if (key.isNotEmpty() && value.isNotEmpty()) out[key] = value
                }
            }
        }
    }
}

/** Factory for [TrimFilter] (`"trim"`). */
public class TrimFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = TrimFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "trim" }
}

/** Factory for [TruncateTokenFilter] (`"truncate"`). */
public class TruncateTokenFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Maximum retained prefix length (`"prefixLength"`). */
    public val prefixLength: Int = getInt("prefixLength", 5)

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = TruncateTokenFilter.truncateAfterChars(prefixLength)
    public companion object { public const val NAME: String = "truncate" }
}

/** Factory for [TypeAsSynonymFilter] (`"typeAsSynonym"`). */
public class TypeAsSynonymFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Optional prefix prepended to emitted type synonyms (`"prefix"`). */
    public val prefix: String? = get("prefix")

    /** Token types ignored when emitting type synonyms (`"ignore"`). */
    public val ignore: Set<String>? = getSet("ignore")

    init { ensureNoUnknownArgs() }

    /** Creates an attribute-aware [TypeAsSynonymFilter]. */
    public fun createAttributed(): TypeAsSynonymFilter =
        TypeAsSynonymFilter(prefix = prefix, ignore = ignore)

    override fun create(): TokenFilter = createAttributed().asPlainTokenFilter()
    public companion object { public const val NAME: String = "typeAsSynonym" }
}

/** Factory for [WordDelimiterFilter] (`"wordDelimiter"`). */
public class WordDelimiterFilterFactory(args: Map<String, String> = emptyMap()) :
    TokenFilterFactory(args), ResourceLoaderAware {
    /** Configured bitmask flags for [WordDelimiterFilter]. */
    public val flags: Int = parseWordDelimiterFlags(::getBoolean)

    private val protectedWordFiles: String? = get("protected")
    private val typesFiles: String? = get("types")

    /** Optional protected words passed via `"protected"` or loaded via [inform]. */
    public var protectedWords: Set<String> = protectedWordFiles
        ?.split(',')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.toSet()
        ?: emptySet()
        private set

    private var typeTable: ByteArray? = null

    init {
        ensureNoUnknownArgs()
    }

    override fun inform(loader: ResourceLoader) {
        protectedWordFiles?.let { protectedWords = getWordSet(loader, it, false) }
        typesFiles?.let { files ->
            val rules = ArrayList<String>()
            for (f in splitFileNames(files)) {
                rules.addAll(getLines(loader, f))
            }
            typeTable = parseWordDelimiterTypes(rules)
        }
    }

    override fun create(): TokenFilter = WordDelimiterFilter(
        configurationFlags = flags,
        protectedWords = protectedWords,
        charTypeTable = typeTable ?: WordDelimiterIterator.DEFAULT_WORD_DELIM_TABLE,
    )

    public companion object { public const val NAME: String = "wordDelimiter" }
}

/** Factory for [WordDelimiterGraphFilter] (`"wordDelimiterGraph"`). */
public class WordDelimiterGraphFilterFactory(args: Map<String, String> = emptyMap()) :
    TokenFilterFactory(args), ResourceLoaderAware {
    /** Configured bitmask flags for [WordDelimiterGraphFilter]. */
    public val flags: Int = parseWordDelimiterFlags(::getBoolean)

    private val protectedWordFiles: String? = get("protected")
    private val typesFiles: String? = get("types")

    /** Optional protected words passed via `"protected"` or loaded via [inform]. */
    public var protectedWords: Set<String> = protectedWordFiles
        ?.split(',')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.toSet()
        ?: emptySet()
        private set

    private var typeTable: ByteArray? = null

    init {
        ensureNoUnknownArgs()
    }

    override fun inform(loader: ResourceLoader) {
        protectedWordFiles?.let { protectedWords = getWordSet(loader, it, false) }
        typesFiles?.let { files ->
            val rules = ArrayList<String>()
            for (f in splitFileNames(files)) {
                rules.addAll(getLines(loader, f))
            }
            typeTable = parseWordDelimiterTypes(rules)
        }
    }

    override fun create(): TokenFilter = WordDelimiterGraphFilter(
        configurationFlags = flags,
        protectedWords = protectedWords,
        charTypeTable = typeTable ?: WordDelimiterIterator.DEFAULT_WORD_DELIM_TABLE,
    )

    public companion object { public const val NAME: String = "wordDelimiterGraph" }
}

private fun parseWordDelimiterTypes(rules: List<String>): ByteArray {
    val map = HashMap<Char, Byte>()
    var maxChar = 0
    for (rule in rules) {
        val idx = rule.indexOf("=>")
        require(idx >= 0) { "Invalid Mapping Rule : [$rule]" }
        val lhs = parseEscapedSingleChar(rule.substring(0, idx).trim(), rule)
        val rhs = when (rule.substring(idx + 2).trim().uppercase()) {
            "LOWER" -> WordDelimiterIterator.LOWER.toByte()
            "UPPER" -> WordDelimiterIterator.UPPER.toByte()
            "ALPHA" -> WordDelimiterIterator.ALPHA.toByte()
            "DIGIT" -> WordDelimiterIterator.DIGIT.toByte()
            "ALPHANUM" -> WordDelimiterIterator.ALPHANUM.toByte()
            "SUBWORD_DELIM" -> WordDelimiterIterator.SUBWORD_DELIM.toByte()
            else -> throw IllegalArgumentException("Invalid Mapping Rule : [$rule]. Illegal type.")
        }
        map[lhs] = rhs
        if (lhs.code > maxChar) maxChar = lhs.code
    }
    val defaults = WordDelimiterIterator.DEFAULT_WORD_DELIM_TABLE
    val table = ByteArray(maxOf(maxChar + 1, defaults.size)) { i ->
        if (i < defaults.size) defaults[i] else WordDelimiterIterator.getType(i)
    }
    for ((ch, t) in map) {
        table[ch.code] = t
    }
    return table
}

private fun parseEscapedSingleChar(raw: String, rule: String): Char {
    if (raw.length == 1) return raw[0]
    if (raw.startsWith("\\u") && raw.length == 6) {
        return raw.substring(2).toInt(16).toChar()
    }
    if (raw.startsWith("\\") && raw.length == 2) {
        return when (raw[1]) {
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            else -> raw[1]
        }
    }
    throw IllegalArgumentException("Invalid Mapping Rule : [$rule]. Only a single character is allowed.")
}
