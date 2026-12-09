package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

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
    public companion object { public const val NAME: String = "caseFolding" }
}

/** Factory for [DecimalDigitFilter] (`"decimalDigit"`). */
public class DecimalDigitFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = DecimalDigitFilter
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
    public companion object { public const val NAME: String = "lowercase" }
}

/** Factory for [StopFilter] (`"stop"`). */
public class StopFilterFactory(args: Map<String, String> = emptyMap()) : AbstractWordsFileFilterFactory(args) {
    /** Configured stop-word set (falls back to [EnglishStopWords] when `"words"` is omitted). */
    public val stopWords: Set<String> = if (words.isNotEmpty()) words else EnglishStopWords

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = StopFilter(stopWords = stopWords)
    public companion object { public const val NAME: String = "stop" }
}

/** Factory for [TypeTokenFilter] (`"type"`). */
public class TypeTokenFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Token type names configured via `"types"` or [stopTypesFile]. */
    public val stopTypesFile: String? = get("types")

    /** Parsed comma-separated token type names from `"types"`. */
    public val stopTypes: Set<String> = stopTypesFile
        ?.split(',')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.toSet()
        ?: emptySet()

    /** Whether [stopTypes] acts as a whitelist rather than a blacklist (`"useWhitelist"`). */
    public val useWhitelist: Boolean = getBoolean("useWhitelist", false)

    init { ensureNoUnknownArgs() }

    /** Creates an attribute-aware [TypeTokenFilter]. */
    public fun createAttributed(): TypeTokenFilter = TypeTokenFilter(stopTypes = stopTypes, useWhiteList = useWhitelist)

    override fun create(): TokenFilter = createAttributed().asPlainTokenFilter()
    public companion object { public const val NAME: String = "type" }
}

/** Factory for [UpperCaseFilter] (`"uppercase"`). */
public class UpperCaseFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = UpperCaseFilter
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
public class MappingCharFilterFactory(args: Map<String, String> = emptyMap()) : CharFilterFactory(args) {
    /** Optional mapping resource name or inline `"a=>b"` comma-separated rules (`"mapping"`). */
    public val mapping: String? = get("mapping")

    /** Built [NormalizeCharMap] parsed from inline `"a=>b"` mappings when present, or an empty map. */
    public val normMap: NormalizeCharMap

    init {
        val builder = NormalizeCharMap.Builder()
        if (!mapping.isNullOrBlank()) {
            for (entry in mapping.split(',', '\n', '\r')) {
                val idx = entry.indexOf("=>")
                if (idx > 0) {
                    val lhs = entry.substring(0, idx).trim()
                    val rhs = entry.substring(idx + 2).trim()
                    if (lhs.isNotEmpty()) builder.add(lhs, rhs)
                }
            }
        }
        normMap = builder.build()
        ensureNoUnknownArgs()
    }

    /** Creates a [MappingCharFilter] backed by a custom [map]. */
    public fun create(map: NormalizeCharMap): MappingCharFilter = MappingCharFilter(map)

    override fun create(): CharFilter = MappingCharFilter(normMap)
    public companion object { public const val NAME: String = "mapping" }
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
    public val tokenOutput: Int = getInt("tokenOutput", WikipediaTokenizer.TOKENS_ONLY)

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
) : TokenFilterFactory(args) {
    private var configuredInnerFilters: List<TokenFilter> = emptyList()

    /** Inner filter factories configured in sequence when constructing a chain. */
    protected val innerFilters: List<TokenFilter>
        get() = configuredInnerFilters

    /** Registers inner [TokenFilter] instances executed conditionally. */
    public fun setInnerFilters(filters: List<TokenFilter>) {
        configuredInnerFilters = filters.toList()
    }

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

/** Factory for [DateRecognizerFilter] (`"dateRecognizer"`). */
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
public class KeywordMarkerFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Optional protected keyword pattern (`"pattern"`). */
    public val pattern: String? = get("pattern")

    /** Protected keyword entries from `"protected"`. */
    public val protectedWords: Set<String> = getSet("protected") ?: emptySet()

    /** Whether keyword matching ignores case (`"ignoreCase"`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    init { ensureNoUnknownArgs() }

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
    /** Protected terms parameter (`"protected"`). */
    public val protectedTerms: Set<String> = getSet("protected") ?: emptySet()

    /** Whether matching ignores case (`"ignoreCase"`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    init {
        getBoolean("wrappedFilters", false)
        ensureNoUnknownArgs()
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
    public companion object { public const val NAME: String = "scandinavianFolding" }
}

/** Factory for [ScandinavianNormalizationFilter] (`"scandinavianNormalization"`). */
public class ScandinavianNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ScandinavianNormalizationFilter()
    public companion object { public const val NAME: String = "scandinavianNormalization" }
}

/** Factory for [StemmerOverrideFilter] (`"stemmerOverride"`). */
public class StemmerOverrideFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Optional dictionary parameter (`"dictionary"`). */
    public val dictionary: String? = get("dictionary")

    /** Whether matching is case-insensitive (`"ignoreCase"`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    /** Explicit stem overrides parsed from `"dictionary"` inline `src\tdst` or `src=dst` pairs if provided. */
    public val overrides: Map<String, String>

    init {
        val map = LinkedHashMap<String, String>()
        if (!dictionary.isNullOrBlank()) {
            for (line in dictionary.split('\n', ',', '\r')) {
                val sepIdx = line.indexOf('\t').let { if (it >= 0) it else line.indexOf('=') }
                if (sepIdx > 0) {
                    val key = line.substring(0, sepIdx).trim()
                    val value = line.substring(sepIdx + 1).trim()
                    if (key.isNotEmpty() && value.isNotEmpty()) map[key] = value
                }
            }
        }
        overrides = map
        ensureNoUnknownArgs()
    }

    override fun create(): TokenFilter = StemmerOverrideFilter(overrides = overrides, ignoreCase = ignoreCase)
    public companion object { public const val NAME: String = "stemmerOverride" }
}

/** Factory for [TrimFilter] (`"trim"`). */
public class TrimFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = TrimFilter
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
public class WordDelimiterFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Configured bitmask flags for [WordDelimiterFilter]. */
    public val flags: Int

    /** Optional protected words passed via `"protected"`. */
    public val protectedWords: Set<String>

    init {
        flags = parseWordDelimiterFlags(::getBoolean)
        protectedWords = getSet("protected") ?: emptySet()
        get("types")
        ensureNoUnknownArgs()
    }

    override fun create(): TokenFilter = WordDelimiterFilter(configurationFlags = flags, protectedWords = protectedWords)
    public companion object { public const val NAME: String = "wordDelimiter" }
}

/** Factory for [WordDelimiterGraphFilter] (`"wordDelimiterGraph"`). */
public class WordDelimiterGraphFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Configured bitmask flags for [WordDelimiterGraphFilter]. */
    public val flags: Int

    /** Optional protected words passed via `"protected"`. */
    public val protectedWords: Set<String>

    init {
        flags = parseWordDelimiterFlags(::getBoolean)
        protectedWords = getSet("protected") ?: emptySet()
        get("types")
        ensureNoUnknownArgs()
    }

    override fun create(): TokenFilter = WordDelimiterGraphFilter(configurationFlags = flags, protectedWords = protectedWords)
    public companion object { public const val NAME: String = "wordDelimiterGraph" }
}
