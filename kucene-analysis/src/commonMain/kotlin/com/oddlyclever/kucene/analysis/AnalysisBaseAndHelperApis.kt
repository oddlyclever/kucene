package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.isLuceneWhitespace
import com.oddlyclever.kucene.store.ResourceLoader
import com.oddlyclever.kucene.store.ResourceLoaderAware
import kotlin.reflect.KClass

/**
 * Pure-Kotlin base class for SPI-style analysis factories parsing parameter maps, matching Apache
 * Lucene's `org.apache.lucene.analysis.AbstractAnalysisFactory`.
 */
public abstract class AbstractAnalysisFactory(
    args: Map<String, String> = emptyMap(),
) {
    /** Immutable snapshot of the raw arguments supplied to this factory. */
    public val originalArgs: Map<String, String> = args.toMap()

    /** Mutable copy of unconsumed arguments drained by parameter-reading helpers. */
    protected val remainingArgs: MutableMap<String, String> = args.toMutableMap()

    /** Optional Lucene compatibility version string supplied via `"luceneMatchVersion"`. */
    public val luceneMatchVersion: String? = remainingArgs.remove(LUCENE_MATCH_VERSION_PARAM)

    private var explicitLuceneMatchVersion: Boolean = false

    init {
        remainingArgs.remove(CLASS_NAME)
        remainingArgs.remove(SPI_NAME)
    }

    /** Consumes and returns parameter [name], or [defaultVal] if absent. */
    protected fun get(name: String, defaultVal: String? = null): String? =
        remainingArgs.remove(name) ?: defaultVal

    /**
     * Consumes and validates parameter [name] from [args] against [allowedValues]
     * (case-sensitive), returning `null` if absent, matching Lucene's
     * `AbstractAnalysisFactory.get(Map, String, Collection)`.
     */
    public fun get(
        args: MutableMap<String, String>,
        name: String,
        allowedValues: Collection<String>,
    ): String? = get(args, name, allowedValues, null, true)

    /**
     * Consumes and validates parameter [name] from [args] against [allowedValues]
     * (case-sensitive), returning [defaultVal] if absent, matching Lucene's
     * `AbstractAnalysisFactory.get(Map, String, Collection, String)`.
     */
    public fun get(
        args: MutableMap<String, String>,
        name: String,
        allowedValues: Collection<String>,
        defaultVal: String?,
    ): String? = get(args, name, allowedValues, defaultVal, true)

    /**
     * Consumes and validates parameter [name] from [args] against [allowedValues] honoring
     * [caseSensitive], returning [defaultVal] if absent and the supplied value when matched,
     * matching Lucene's `AbstractAnalysisFactory.get(Map, String, Collection, String, boolean)`.
     */
    public fun get(
        args: MutableMap<String, String>,
        name: String,
        allowedValues: Collection<String>,
        defaultVal: String?,
        caseSensitive: Boolean,
    ): String? {
        val s = args.remove(name) ?: return defaultVal
        for (allowedValue in allowedValues) {
            if (if (caseSensitive) s == allowedValue else s.equals(allowedValue, ignoreCase = true)) {
                return s
            }
        }
        throw IllegalArgumentException(
            "Configuration Error: '$name' value must be one of $allowedValues",
        )
    }

    /** Consumes and returns required parameter [name]. */
    protected fun require(name: String): String =
        remainingArgs.remove(name)
            ?: throw IllegalArgumentException("Configuration Error: missing parameter '$name'")

    /**
     * Consumes and validates required parameter [name] from [args] against [allowedValues]
     * (case-sensitive), matching Lucene's `AbstractAnalysisFactory.require(Map, String, Collection)`.
     */
    public fun require(
        args: MutableMap<String, String>,
        name: String,
        allowedValues: Collection<String>,
    ): String = require(args, name, allowedValues, true)

    /**
     * Consumes and validates required parameter [name] from [args] against [allowedValues] honoring
     * [caseSensitive], returning the supplied value when matched, matching Lucene's
     * `AbstractAnalysisFactory.require(Map, String, Collection, boolean)`.
     */
    public fun require(
        args: MutableMap<String, String>,
        name: String,
        allowedValues: Collection<String>,
        caseSensitive: Boolean,
    ): String {
        val s = args.remove(name)
            ?: throw IllegalArgumentException("Configuration Error: missing parameter '$name'")
        for (allowedValue in allowedValues) {
            if (if (caseSensitive) s == allowedValue else s.equals(allowedValue, ignoreCase = true)) {
                return s
            }
        }
        throw IllegalArgumentException(
            "Configuration Error: '$name' value must be one of $allowedValues",
        )
    }

    /** Consumes and parses integer parameter [name], returning [defaultVal] if absent. */
    protected fun getInt(name: String, defaultVal: Int): Int {
        val raw = remainingArgs.remove(name) ?: return defaultVal
        return raw.trim().toIntOrNull()
            ?: throw IllegalArgumentException("Configuration Error: invalid integer '$raw' for '$name'")
    }

    /** Consumes and parses required integer parameter [name]. */
    protected fun requireInt(name: String): Int {
        val raw = require(name)
        return raw.trim().toIntOrNull()
            ?: throw IllegalArgumentException("Configuration Error: invalid integer '$raw' for '$name'")
    }

    /** Consumes and parses floating-point parameter [name], returning [defaultVal] if absent. */
    protected fun getFloat(name: String, defaultVal: Float): Float {
        val raw = remainingArgs.remove(name) ?: return defaultVal
        return raw.trim().toFloatOrNull()
            ?: throw IllegalArgumentException("Configuration Error: invalid float '$raw' for '$name'")
    }

    /** Consumes and parses boolean parameter [name], returning [defaultVal] if absent. */
    protected fun getBoolean(name: String, defaultVal: Boolean): Boolean {
        val raw = remainingArgs.remove(name) ?: return defaultVal
        return when (raw.trim().lowercase()) {
            "true" -> true
            "false" -> false
            else -> throw IllegalArgumentException("Configuration Error: invalid boolean '$raw' for '$name'")
        }
    }

    /** Consumes and parses single-character parameter [name], returning [defaultVal] if absent. */
    protected fun getChar(name: String, defaultVal: Char): Char {
        val raw = remainingArgs.remove(name) ?: return defaultVal
        if (raw.length != 1) {
            throw IllegalArgumentException("Configuration Error: '$name' should be a char ($raw)")
        }
        return raw[0]
    }

    /** Consumes and parses required single-character parameter [name], matching `AbstractAnalysisFactory.requireChar`. */
    protected fun requireChar(name: String): Char {
        val raw = require(name)
        if (raw.length != 1) {
            throw IllegalArgumentException("Configuration Error: '$name' should be a char ($raw)")
        }
        return raw[0]
    }

    /** Consumes comma-separated set parameter [name], returning `null` if absent. */
    protected fun getSet(name: String): Set<String>? {
        val raw = remainingArgs.remove(name) ?: return null
        return raw.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    /** Throws [IllegalArgumentException] if unrecognized arguments remain in [remainingArgs]. */
    protected fun ensureNoUnknownArgs() {
        require(remainingArgs.isEmpty()) { "Unknown parameters: $remainingArgs" }
    }

    /**
     * Returns the serialized `"class"` argument if provided, otherwise the factory class name,
     * matching Lucene's `AbstractAnalysisFactory.getClassArg`.
     */
    public fun getClassArg(): String = originalArgs[CLASS_NAME] ?: (this::class.simpleName ?: "")

    /** Returns whether `"luceneMatchVersion"` was explicitly configured on this factory. */
    public fun isExplicitLuceneMatchVersion(): Boolean = explicitLuceneMatchVersion

    /** Sets whether `"luceneMatchVersion"` was explicitly configured on this factory. */
    public fun setExplicitLuceneMatchVersion(isExplicitLuceneMatchVersion: Boolean) {
        this.explicitLuceneMatchVersion = isExplicitLuceneMatchVersion
    }

    public companion object {
        /** Parameter key specifying the Lucene match version (`"luceneMatchVersion"`). */
        public const val LUCENE_MATCH_VERSION_PARAM: String = "luceneMatchVersion"

        private const val CLASS_NAME: String = "class"
        private const val SPI_NAME: String = "name"
    }

    /** Splits comma-delimited resource [fileNames], ignoring blank entries. */
    protected fun splitFileNames(fileNames: String): List<String> =
        fileNames.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** Reads non-empty lines (stripping `#` comments and trimming) from [resource] via [loader]. */
    protected fun getLines(loader: ResourceLoader, resource: String): List<String> {
        val text = loader.openResource(resource).decodeToString()
        val lines = ArrayList<String>()
        for (rawLine in text.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                lines.add(trimmed)
            }
        }
        return lines
    }

    /** Loads a word set from comma-separated [wordFiles] via [loader]. */
    protected fun getWordSet(loader: ResourceLoader, wordFiles: String, ignoreCase: Boolean): Set<String> {
        val files = splitFileNames(wordFiles)
        if (files.isEmpty()) return emptySet()
        val words = LinkedHashSet<String>()
        for (file in files) {
            val loaded = WordlistLoader.getWordSet(loader.openResource(file).decodeToString(), "#")
            for (word in loaded) {
                words.add(if (ignoreCase) word.lowercase() else word)
            }
        }
        return words
    }

    /** Loads a Snowball-formatted word set from comma-separated [wordFiles] via [loader]. */
    protected fun getSnowballWordSet(
        loader: ResourceLoader,
        wordFiles: String,
        ignoreCase: Boolean,
    ): Set<String> {
        val files = splitFileNames(wordFiles)
        if (files.isEmpty()) return emptySet()
        val words = LinkedHashSet<String>()
        for (file in files) {
            val loaded = WordlistLoader.getSnowballWordSet(loader.openResource(file).decodeToString())
            for (word in loaded) {
                words.add(if (ignoreCase) word.lowercase() else word)
            }
        }
        return words
    }
}

/**
 * Base factory creating [CharFilter] instances, matching `CharFilterFactory`.
 */
public abstract class CharFilterFactory(
    args: Map<String, String> = emptyMap(),
) : AbstractAnalysisFactory(args) {
    /** Creates the configured [CharFilter]. */
    public abstract fun create(): CharFilter

    /**
     * Returns a [CharFilter] suitable for multi-term normalization, defaulting to a no-op identity
     * filter matching Lucene's `CharFilterFactory.normalize`.
     */
    public open fun normalize(): CharFilter = CharFilter { FilteredText(it) }

    /** Applies [normalize] directly to [text]. */
    public open fun normalize(text: String): String = normalize().filter(text).text

    public companion object {
        private val loader: AnalysisSPILoader<CharFilterFactory> by lazy {
            AnalysisSPILoader(CharFilterFactory::class).apply {
                register(HTMLStripCharFilterFactory.NAME, HTMLStripCharFilterFactory::class) { HTMLStripCharFilterFactory(it) }
                register(MappingCharFilterFactory.NAME, MappingCharFilterFactory::class) { MappingCharFilterFactory(it) }
                register(CJKWidthCharFilterFactory.NAME, CJKWidthCharFilterFactory::class) { CJKWidthCharFilterFactory(it) }
                register(PersianCharFilterFactory.NAME, PersianCharFilterFactory::class) { PersianCharFilterFactory(it) }
                register(ThaiCharFilterFactory.NAME, ThaiCharFilterFactory::class) { ThaiCharFilterFactory(it) }
                register(PatternReplaceCharFilterFactory.NAME, PatternReplaceCharFilterFactory::class) { PatternReplaceCharFilterFactory(it) }
            }
        }

        /** Instantiates a [CharFilterFactory] registered under [name] with [args]. */
        public fun forName(name: String, args: Map<String, String> = emptyMap()): CharFilterFactory =
            loader.newInstance(name, args)

        /** Returns the [KClass] for the [CharFilterFactory] registered under [name]. */
        public fun lookupClass(name: String): KClass<out CharFilterFactory> = loader.lookupClass(name)

        /** Returns all registered [CharFilterFactory] SPI names. */
        public fun availableCharFilters(): Set<String> = loader.availableServices()

        /** Returns the canonical SPI name for [serviceClass]. */
        public fun findSPIName(serviceClass: KClass<out CharFilterFactory>): String =
            loader.findSPIName(serviceClass)

        /** Replaces registered [CharFilterFactory] entries from [registrations]. */
        public fun reloadCharFilters(registrations: Map<String, AnalysisSPILoader.FactoryRegistration<CharFilterFactory>>) {
            loader.reload(registrations)
        }
    }
}

/**
 * Base factory creating tokenizer [Analyzer] instances, matching `TokenizerFactory`.
 */
public abstract class TokenizerFactory(
    args: Map<String, String> = emptyMap(),
) : AbstractAnalysisFactory(args) {
    /** Creates the configured tokenizer [Analyzer]. */
    public abstract fun create(): Analyzer

    public companion object {
        private val loader: AnalysisSPILoader<TokenizerFactory> by lazy {
            AnalysisSPILoader(TokenizerFactory::class).apply {
                register(KeywordTokenizerFactory.NAME, KeywordTokenizerFactory::class) { KeywordTokenizerFactory(it) }
                register(LetterTokenizerFactory.NAME, LetterTokenizerFactory::class) { LetterTokenizerFactory(it) }
                register(WhitespaceTokenizerFactory.NAME, WhitespaceTokenizerFactory::class) { WhitespaceTokenizerFactory(it) }
                register(ClassicTokenizerFactory.NAME, ClassicTokenizerFactory::class) { ClassicTokenizerFactory(it) }
                register(UAX29URLEmailTokenizerFactory.NAME, UAX29URLEmailTokenizerFactory::class) { UAX29URLEmailTokenizerFactory(it) }
                register(WikipediaTokenizerFactory.NAME, WikipediaTokenizerFactory::class) { WikipediaTokenizerFactory(it) }
                register(PathHierarchyTokenizerFactory.NAME, PathHierarchyTokenizerFactory::class) { PathHierarchyTokenizerFactory(it) }
                register(EdgeNGramTokenizerFactory.NAME, EdgeNGramTokenizerFactory::class) { EdgeNGramTokenizerFactory(it) }
                register(NGramTokenizerFactory.NAME, NGramTokenizerFactory::class) { NGramTokenizerFactory(it) }
                register(ThaiTokenizerFactory.NAME, ThaiTokenizerFactory::class) { ThaiTokenizerFactory(it) }
                register(PatternTokenizerFactory.NAME, PatternTokenizerFactory::class) { PatternTokenizerFactory(it) }
                register(SimplePatternSplitTokenizerFactory.NAME, SimplePatternSplitTokenizerFactory::class) { SimplePatternSplitTokenizerFactory(it) }
                register(SimplePatternTokenizerFactory.NAME, SimplePatternTokenizerFactory::class) { SimplePatternTokenizerFactory(it) }
                register(StandardTokenizerFactory.NAME, StandardTokenizerFactory::class) { StandardTokenizerFactory(it) }
            }
        }

        /** Instantiates a [TokenizerFactory] registered under [name] with [args]. */
        public fun forName(name: String, args: Map<String, String> = emptyMap()): TokenizerFactory =
            loader.newInstance(name, args)

        /** Returns the [KClass] for the [TokenizerFactory] registered under [name]. */
        public fun lookupClass(name: String): KClass<out TokenizerFactory> = loader.lookupClass(name)

        /** Returns all registered [TokenizerFactory] SPI names. */
        public fun availableTokenizers(): Set<String> = loader.availableServices()

        /** Returns the canonical SPI name for [serviceClass]. */
        public fun findSPIName(serviceClass: KClass<out TokenizerFactory>): String =
            loader.findSPIName(serviceClass)

        /** Replaces registered [TokenizerFactory] entries from [registrations]. */
        public fun reloadTokenizers(registrations: Map<String, AnalysisSPILoader.FactoryRegistration<TokenizerFactory>>) {
            loader.reload(registrations)
        }
    }
}

/**
 * Base factory creating [TokenFilter] instances, matching `TokenFilterFactory`.
 */
public abstract class TokenFilterFactory(
    args: Map<String, String> = emptyMap(),
) : AbstractAnalysisFactory(args) {
    /** Creates the configured [TokenFilter]. */
    public abstract fun create(): TokenFilter

    /**
     * Returns a [TokenFilter] suitable for multi-term normalization, defaulting to a no-op identity
     * filter matching Lucene's `TokenFilterFactory.normalize`.
     */
    public open fun normalize(): TokenFilter = TokenFilter { it }

    /** Applies [normalize] directly to [tokens]. */
    public open fun normalize(tokens: List<Token>): List<Token> = normalize().filter(tokens)

    public companion object {
        private val loader: AnalysisSPILoader<TokenFilterFactory> by lazy {
            AnalysisSPILoader(TokenFilterFactory::class).apply {
                register(CaseFoldingFilterFactory.NAME, CaseFoldingFilterFactory::class) { CaseFoldingFilterFactory(it) }
                register(DecimalDigitFilterFactory.NAME, DecimalDigitFilterFactory::class) { DecimalDigitFilterFactory(it) }
                register(FlattenGraphFilterFactory.NAME, FlattenGraphFilterFactory::class) { FlattenGraphFilterFactory(it) }
                register(LowerCaseFilterFactory.NAME, LowerCaseFilterFactory::class) { LowerCaseFilterFactory(it) }
                register(StopFilterFactory.NAME, StopFilterFactory::class) { StopFilterFactory(it) }
                register(TypeTokenFilterFactory.NAME, TypeTokenFilterFactory::class) { TypeTokenFilterFactory(it) }
                register(UpperCaseFilterFactory.NAME, UpperCaseFilterFactory::class) { UpperCaseFilterFactory(it) }
                register(ClassicFilterFactory.NAME, ClassicFilterFactory::class) { ClassicFilterFactory(it) }
                register(EdgeNGramFilterFactory.NAME, EdgeNGramFilterFactory::class) { EdgeNGramFilterFactory(it) }
                register(NGramFilterFactory.NAME, NGramFilterFactory::class) { NGramFilterFactory(it) }
                register(MinHashFilterFactory.NAME, MinHashFilterFactory::class) { MinHashFilterFactory(it) }
                register(ReverseStringFilterFactory.NAME, ReverseStringFilterFactory::class) { ReverseStringFilterFactory(it) }
                register(FixedShingleFilterFactory.NAME, FixedShingleFilterFactory::class) { FixedShingleFilterFactory(it) }
                register(ShingleFilterFactory.NAME, ShingleFilterFactory::class) { ShingleFilterFactory(it) }
                register(ASCIIFoldingFilterFactory.NAME, ASCIIFoldingFilterFactory::class) { ASCIIFoldingFilterFactory(it) }
                register(CapitalizationFilterFactory.NAME, CapitalizationFilterFactory::class) { CapitalizationFilterFactory(it) }
                register(CodepointCountFilterFactory.NAME, CodepointCountFilterFactory::class) { CodepointCountFilterFactory(it) }
                register(ConcatenateGraphFilterFactory.NAME, ConcatenateGraphFilterFactory::class) { ConcatenateGraphFilterFactory(it) }
                register(DateRecognizerFilterFactory.NAME, DateRecognizerFilterFactory::class) { DateRecognizerFilterFactory(it) }
                register(DelimitedTermFrequencyTokenFilterFactory.NAME, DelimitedTermFrequencyTokenFilterFactory::class) { DelimitedTermFrequencyTokenFilterFactory(it) }
                register(DropIfFlaggedFilterFactory.NAME, DropIfFlaggedFilterFactory::class) { DropIfFlaggedFilterFactory(it) }
                register(FingerprintFilterFactory.NAME, FingerprintFilterFactory::class) { FingerprintFilterFactory(it) }
                register(FixBrokenOffsetsFilterFactory.NAME, FixBrokenOffsetsFilterFactory::class) { FixBrokenOffsetsFilterFactory(it) }
                register(HyphenatedWordsFilterFactory.NAME, HyphenatedWordsFilterFactory::class) { HyphenatedWordsFilterFactory(it) }
                register(KeepWordFilterFactory.NAME, KeepWordFilterFactory::class) { KeepWordFilterFactory(it) }
                register(KeywordMarkerFilterFactory.NAME, KeywordMarkerFilterFactory::class) { KeywordMarkerFilterFactory(it) }
                register(KeywordRepeatFilterFactory.NAME, KeywordRepeatFilterFactory::class) { KeywordRepeatFilterFactory(it) }
                register(LengthFilterFactory.NAME, LengthFilterFactory::class) { LengthFilterFactory(it) }
                register(LimitTokenCountFilterFactory.NAME, LimitTokenCountFilterFactory::class) { LimitTokenCountFilterFactory(it) }
                register(LimitTokenOffsetFilterFactory.NAME, LimitTokenOffsetFilterFactory::class) { LimitTokenOffsetFilterFactory(it) }
                register(LimitTokenPositionFilterFactory.NAME, LimitTokenPositionFilterFactory::class) { LimitTokenPositionFilterFactory(it) }
                register(ProtectedTermFilterFactory.NAME, ProtectedTermFilterFactory::class) { ProtectedTermFilterFactory(it) }
                register(RemoveDuplicatesTokenFilterFactory.NAME, RemoveDuplicatesTokenFilterFactory::class) { RemoveDuplicatesTokenFilterFactory(it) }
                register(ScandinavianFoldingFilterFactory.NAME, ScandinavianFoldingFilterFactory::class) { ScandinavianFoldingFilterFactory(it) }
                register(ScandinavianNormalizationFilterFactory.NAME, ScandinavianNormalizationFilterFactory::class) { ScandinavianNormalizationFilterFactory(it) }
                register(StemmerOverrideFilterFactory.NAME, StemmerOverrideFilterFactory::class) { StemmerOverrideFilterFactory(it) }
                register(TrimFilterFactory.NAME, TrimFilterFactory::class) { TrimFilterFactory(it) }
                register(TruncateTokenFilterFactory.NAME, TruncateTokenFilterFactory::class) { TruncateTokenFilterFactory(it) }
                register(TypeAsSynonymFilterFactory.NAME, TypeAsSynonymFilterFactory::class) { TypeAsSynonymFilterFactory(it) }
                register(WordDelimiterFilterFactory.NAME, WordDelimiterFilterFactory::class) { WordDelimiterFilterFactory(it) }
                register(WordDelimiterGraphFilterFactory.NAME, WordDelimiterGraphFilterFactory::class) { WordDelimiterGraphFilterFactory(it) }
                register(ArabicNormalizationFilterFactory.NAME, ArabicNormalizationFilterFactory::class) { ArabicNormalizationFilterFactory(it) }
                register(ArabicStemFilterFactory.NAME, ArabicStemFilterFactory::class) { ArabicStemFilterFactory(it) }
                register(BulgarianStemFilterFactory.NAME, BulgarianStemFilterFactory::class) { BulgarianStemFilterFactory(it) }
                register(BengaliNormalizationFilterFactory.NAME, BengaliNormalizationFilterFactory::class) { BengaliNormalizationFilterFactory(it) }
                register(BengaliStemFilterFactory.NAME, BengaliStemFilterFactory::class) { BengaliStemFilterFactory(it) }
                register(BrazilianStemFilterFactory.NAME, BrazilianStemFilterFactory::class) { BrazilianStemFilterFactory(it) }
                register(CJKBigramFilterFactory.NAME, CJKBigramFilterFactory::class) { CJKBigramFilterFactory(it) }
                register(CJKWidthFilterFactory.NAME, CJKWidthFilterFactory::class) { CJKWidthFilterFactory(it) }
                register(SoraniNormalizationFilterFactory.NAME, SoraniNormalizationFilterFactory::class) { SoraniNormalizationFilterFactory(it) }
                register(SoraniStemFilterFactory.NAME, SoraniStemFilterFactory::class) { SoraniStemFilterFactory(it) }
                register(CzechStemFilterFactory.NAME, CzechStemFilterFactory::class) { CzechStemFilterFactory(it) }
                register(GermanLightStemFilterFactory.NAME, GermanLightStemFilterFactory::class) { GermanLightStemFilterFactory(it) }
                register(GermanMinimalStemFilterFactory.NAME, GermanMinimalStemFilterFactory::class) { GermanMinimalStemFilterFactory(it) }
                register(GermanNormalizationFilterFactory.NAME, GermanNormalizationFilterFactory::class) { GermanNormalizationFilterFactory(it) }
                register(GermanStemFilterFactory.NAME, GermanStemFilterFactory::class) { GermanStemFilterFactory(it) }
                register(GreekLowerCaseFilterFactory.NAME, GreekLowerCaseFilterFactory::class) { GreekLowerCaseFilterFactory(it) }
                register(GreekStemFilterFactory.NAME, GreekStemFilterFactory::class) { GreekStemFilterFactory(it) }
                register(EnglishMinimalStemFilterFactory.NAME, EnglishMinimalStemFilterFactory::class) { EnglishMinimalStemFilterFactory(it) }
                register(EnglishPossessiveFilterFactory.NAME, EnglishPossessiveFilterFactory::class) { EnglishPossessiveFilterFactory(it) }
                register(KStemFilterFactory.NAME, KStemFilterFactory::class) { KStemFilterFactory(it) }
                register(PorterStemFilterFactory.NAME, PorterStemFilterFactory::class) { PorterStemFilterFactory(it) }
                register(SpanishLightStemFilterFactory.NAME, SpanishLightStemFilterFactory::class) { SpanishLightStemFilterFactory(it) }
                register(SpanishMinimalStemFilterFactory.NAME, SpanishMinimalStemFilterFactory::class) { SpanishMinimalStemFilterFactory(it) }
                register(SpanishPluralStemFilterFactory.NAME, SpanishPluralStemFilterFactory::class) { SpanishPluralStemFilterFactory(it) }
                register(PersianNormalizationFilterFactory.NAME, PersianNormalizationFilterFactory::class) { PersianNormalizationFilterFactory(it) }
                register(PersianStemFilterFactory.NAME, PersianStemFilterFactory::class) { PersianStemFilterFactory(it) }
                register(FinnishLightStemFilterFactory.NAME, FinnishLightStemFilterFactory::class) { FinnishLightStemFilterFactory(it) }
                register(FrenchLightStemFilterFactory.NAME, FrenchLightStemFilterFactory::class) { FrenchLightStemFilterFactory(it) }
                register(FrenchMinimalStemFilterFactory.NAME, FrenchMinimalStemFilterFactory::class) { FrenchMinimalStemFilterFactory(it) }
                register(IrishLowerCaseFilterFactory.NAME, IrishLowerCaseFilterFactory::class) { IrishLowerCaseFilterFactory(it) }
                register(GalicianMinimalStemFilterFactory.NAME, GalicianMinimalStemFilterFactory::class) { GalicianMinimalStemFilterFactory(it) }
                register(GalicianStemFilterFactory.NAME, GalicianStemFilterFactory::class) { GalicianStemFilterFactory(it) }
                register(HindiNormalizationFilterFactory.NAME, HindiNormalizationFilterFactory::class) { HindiNormalizationFilterFactory(it) }
                register(HindiStemFilterFactory.NAME, HindiStemFilterFactory::class) { HindiStemFilterFactory(it) }
                register(HungarianLightStemFilterFactory.NAME, HungarianLightStemFilterFactory::class) { HungarianLightStemFilterFactory(it) }
                register(IndonesianStemFilterFactory.NAME, IndonesianStemFilterFactory::class) { IndonesianStemFilterFactory(it) }
                register(IndicNormalizationFilterFactory.NAME, IndicNormalizationFilterFactory::class) { IndicNormalizationFilterFactory(it) }
                register(ItalianLightStemFilterFactory.NAME, ItalianLightStemFilterFactory::class) { ItalianLightStemFilterFactory(it) }
                register(LatvianStemFilterFactory.NAME, LatvianStemFilterFactory::class) { LatvianStemFilterFactory(it) }
                register(NorwegianLightStemFilterFactory.NAME, NorwegianLightStemFilterFactory::class) { NorwegianLightStemFilterFactory(it) }
                register(NorwegianMinimalStemFilterFactory.NAME, NorwegianMinimalStemFilterFactory::class) { NorwegianMinimalStemFilterFactory(it) }
                register(NorwegianNormalizationFilterFactory.NAME, NorwegianNormalizationFilterFactory::class) { NorwegianNormalizationFilterFactory(it) }
                register(PortugueseLightStemFilterFactory.NAME, PortugueseLightStemFilterFactory::class) { PortugueseLightStemFilterFactory(it) }
                register(PortugueseMinimalStemFilterFactory.NAME, PortugueseMinimalStemFilterFactory::class) { PortugueseMinimalStemFilterFactory(it) }
                register(PortugueseStemFilterFactory.NAME, PortugueseStemFilterFactory::class) { PortugueseStemFilterFactory(it) }
                register(RomanianNormalizationFilterFactory.NAME, RomanianNormalizationFilterFactory::class) { RomanianNormalizationFilterFactory(it) }
                register(RussianLightStemFilterFactory.NAME, RussianLightStemFilterFactory::class) { RussianLightStemFilterFactory(it) }
                register(SerbianNormalizationFilterFactory.NAME, SerbianNormalizationFilterFactory::class) { SerbianNormalizationFilterFactory(it) }
                register(SwedishLightStemFilterFactory.NAME, SwedishLightStemFilterFactory::class) { SwedishLightStemFilterFactory(it) }
                register(SwedishMinimalStemFilterFactory.NAME, SwedishMinimalStemFilterFactory::class) { SwedishMinimalStemFilterFactory(it) }
                register(TeluguNormalizationFilterFactory.NAME, TeluguNormalizationFilterFactory::class) { TeluguNormalizationFilterFactory(it) }
                register(TeluguStemFilterFactory.NAME, TeluguStemFilterFactory::class) { TeluguStemFilterFactory(it) }
                register(ThaiNormalizationFilterFactory.NAME, ThaiNormalizationFilterFactory::class) { ThaiNormalizationFilterFactory(it) }
                register(ThaiRepeatFilterFactory.NAME, ThaiRepeatFilterFactory::class) { ThaiRepeatFilterFactory(it) }
                register(ApostropheFilterFactory.NAME, ApostropheFilterFactory::class) { ApostropheFilterFactory(it) }
                register(TurkishLowerCaseFilterFactory.NAME, TurkishLowerCaseFilterFactory::class) { TurkishLowerCaseFilterFactory(it) }
                register(ElisionFilterFactory.NAME, ElisionFilterFactory::class) { ElisionFilterFactory(it) }
                register(DelimitedBoostTokenFilterFactory.NAME, DelimitedBoostTokenFilterFactory::class) { DelimitedBoostTokenFilterFactory(it) }
                register(CommonGramsFilterFactory.NAME, CommonGramsFilterFactory::class) { CommonGramsFilterFactory(it) }
                register(CommonGramsQueryFilterFactory.NAME, CommonGramsQueryFilterFactory::class) { CommonGramsQueryFilterFactory(it) }
                register(DictionaryCompoundWordTokenFilterFactory.NAME, DictionaryCompoundWordTokenFilterFactory::class) { DictionaryCompoundWordTokenFilterFactory(it) }
                register(HyphenationCompoundWordTokenFilterFactory.NAME, HyphenationCompoundWordTokenFilterFactory::class) { HyphenationCompoundWordTokenFilterFactory(it) }
                register(PatternCaptureGroupFilterFactory.NAME, PatternCaptureGroupFilterFactory::class) { PatternCaptureGroupFilterFactory(it) }
                register(PatternReplaceFilterFactory.NAME, PatternReplaceFilterFactory::class) { PatternReplaceFilterFactory(it) }
                register(PatternTypingFilterFactory.NAME, PatternTypingFilterFactory::class) { PatternTypingFilterFactory(it) }
                register(DelimitedPayloadTokenFilterFactory.NAME, DelimitedPayloadTokenFilterFactory::class) { DelimitedPayloadTokenFilterFactory(it) }
                register(NumericPayloadTokenFilterFactory.NAME, NumericPayloadTokenFilterFactory::class) { NumericPayloadTokenFilterFactory(it) }
                register(TokenOffsetPayloadTokenFilterFactory.NAME, TokenOffsetPayloadTokenFilterFactory::class) { TokenOffsetPayloadTokenFilterFactory(it) }
                register(TypeAsPayloadTokenFilterFactory.NAME, TypeAsPayloadTokenFilterFactory::class) { TypeAsPayloadTokenFilterFactory(it) }
                register(SynonymFilterFactory.NAME, SynonymFilterFactory::class) { SynonymFilterFactory(it) }
                register(SynonymGraphFilterFactory.NAME, SynonymGraphFilterFactory::class) { SynonymGraphFilterFactory(it) }
                register(Word2VecSynonymFilterFactory.NAME, Word2VecSynonymFilterFactory::class) { Word2VecSynonymFilterFactory(it) }
                register(
                    com.oddlyclever.kucene.analysis.hunspell.HunspellStemFilterFactory.NAME,
                    com.oddlyclever.kucene.analysis.hunspell.HunspellStemFilterFactory::class,
                ) { com.oddlyclever.kucene.analysis.hunspell.HunspellStemFilterFactory(it) }
                register(
                    com.oddlyclever.kucene.analysis.snowball.SnowballPorterFilterFactory.NAME,
                    com.oddlyclever.kucene.analysis.snowball.SnowballPorterFilterFactory::class,
                ) { com.oddlyclever.kucene.analysis.snowball.SnowballPorterFilterFactory(it) }
            }
        }

        /** Instantiates a [TokenFilterFactory] registered under [name] with [args]. */
        public fun forName(name: String, args: Map<String, String> = emptyMap()): TokenFilterFactory =
            loader.newInstance(name, args)

        /** Returns the [KClass] for the [TokenFilterFactory] registered under [name]. */
        public fun lookupClass(name: String): KClass<out TokenFilterFactory> = loader.lookupClass(name)

        /** Returns all registered [TokenFilterFactory] SPI names. */
        public fun availableTokenFilters(): Set<String> = loader.availableServices()

        /** Returns the canonical SPI name for [serviceClass]. */
        public fun findSPIName(serviceClass: KClass<out TokenFilterFactory>): String =
            loader.findSPIName(serviceClass)

        /** Replaces registered [TokenFilterFactory] entries from [registrations]. */
        public fun reloadTokenFilters(registrations: Map<String, AnalysisSPILoader.FactoryRegistration<TokenFilterFactory>>) {
            loader.reload(registrations)
        }
    }
}

/**
 * Base factory for word-list-configured token filters (`stop`, `keepWord`, `commonGrams`),
 * matching Apache Lucene's `org.apache.lucene.analysis.en.AbstractWordsFileFilterFactory`.
 */
public abstract class AbstractWordsFileFilterFactory(
    args: Map<String, String> = emptyMap(),
) : TokenFilterFactory(args), ResourceLoaderAware {
    /** Optional `"words"` parameter string. */
    public val wordFiles: String? = get("words")

    /** Word-list format parameter (`"wordset"` or `"snowball"`). */
    public val format: String = get("format", FORMAT_WORDSET) ?: FORMAT_WORDSET

    /** Whether word matching is case-insensitive (defaults to `false`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    private var loadedWords: Set<String> = parseInlineWords(wordFiles, ignoreCase)

    /** Configured word set loaded from inline `"words"` entries or via [inform]. */
    public val words: Set<String>
        get() = loadedWords

    /** Creates the default word set used by [inform] when [wordFiles] is omitted. */
    protected open fun createDefaultWords(): Set<String> = emptySet()

    override fun inform(loader: ResourceLoader) {
        val files = wordFiles
        if (files != null) {
            val loaded = when (format.lowercase()) {
                FORMAT_SNOWBALL -> getSnowballWordSet(loader, files, ignoreCase)
                FORMAT_WORDSET -> getWordSet(loader, files, ignoreCase)
                else -> throw IllegalArgumentException("Unknown words format '$format'")
            }
            loadedWords = loaded
        } else {
            val defaults = createDefaultWords()
            loadedWords = if (ignoreCase) defaults.mapTo(LinkedHashSet()) { it.lowercase() } else defaults
        }
    }

    /** Configures words from a [FilesystemResourceLoader]. */
    public fun inform(loader: FilesystemResourceLoader) {
        inform(loader.asResourceLoader())
    }

    /** Parses newline-delimited word list text honoring [format] and [ignoreCase]. */
    protected fun loadWords(text: String): Set<String> {
        val loaded = when (format.lowercase()) {
            FORMAT_SNOWBALL -> WordlistLoader.getSnowballWordSet(text)
            FORMAT_WORDSET -> WordlistLoader.getWordSet(text)
            else -> throw IllegalArgumentException("Unknown words format '$format'")
        }
        return if (ignoreCase) loaded.map { it.lowercase() }.toSet() else loaded
    }

    public companion object {
        /** Standard line-delimited wordset format (`"wordset"`). */
        public const val FORMAT_WORDSET: String = "wordset"

        /** Snowball comment/pipe-delimited wordset format (`"snowball"`). */
        public const val FORMAT_SNOWBALL: String = "snowball"

        private fun parseInlineWords(raw: String?, ignoreCase: Boolean): Set<String> {
            if (raw.isNullOrBlank()) return emptySet()
            return raw.split(',', '\n', '\r')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapTo(LinkedHashSet()) { if (ignoreCase) it.lowercase() else it }
        }
    }
}

/**
 * Abstract base for [CharFilter] implementations tracking cumulative offset-correction maps,
 * matching Apache Lucene's `org.apache.lucene.analysis.charfilter.BaseCharFilter`.
 */
public abstract class BaseCharFilter : CharFilter {
    private val correctionBuilder = OffsetCorrectionBuilder()

    /** Records that filtered position [off] now lags behind input by [cumulativeDiff] chars. */
    protected fun addOffCorrectMap(off: Int, cumulativeDiff: Int) {
        correctionBuilder.addOffCorrectMap(off, cumulativeDiff)
    }

    /** Maps filtered offset [currentOff] back to the original unfiltered input offset. */
    public fun correctOffset(currentOff: Int): Int = correctionBuilder.correct(currentOff)
}

/**
 * Abstract base class for compound-word decomposing token filters, matching Apache Lucene's
 * `org.apache.lucene.analysis.compound.CompoundWordTokenFilterBase`.
 */
public abstract class CompoundWordTokenFilterBase(
    public val dictionary: Set<String>? = null,
    public val minWordSize: Int = DEFAULT_MIN_WORD_SIZE,
    public val minSubwordSize: Int = DEFAULT_MIN_SUBWORD_SIZE,
    public val maxSubwordSize: Int = DEFAULT_MAX_SUBWORD_SIZE,
    public val onlyLongestMatch: Boolean = false,
) : TokenFilter {
    init {
        require(minWordSize >= 0) { "minWordSize cannot be negative" }
        require(minSubwordSize >= 0) { "minSubwordSize cannot be negative" }
        require(maxSubwordSize >= 0) { "maxSubwordSize cannot be negative" }
    }

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size)
        for (token in tokens) {
            out.add(token)
            if (token.term.length >= minWordSize) {
                decompose(token, out)
            }
        }
        return out
    }

    /** Emits decomposed subwords derived from [token] into [output]. */
    protected abstract fun decompose(token: Token, output: MutableList<Token>)

    /**
     * Subword candidate holding text and character offsets, matching Apache Lucene's
     * `CompoundWordTokenFilterBase.CompoundToken`. Because Kucene emits list elements directly via
     * [decompose] rather than buffering into `incrementToken()`, instances serve as explicit
     * decomposed-token value holders.
     */
    protected open class CompoundToken(
        public val txt: CharSequence,
        public val startOffset: Int,
        public val endOffset: Int,
    ) {
        /** Converts this compound candidate to a [Token] at [position]. */
        public fun toToken(position: Int): Token =
            Token(term = txt.toString(), position = position, startOffset = startOffset, endOffset = endOffset)
    }

    public companion object {
        /** Default minimum word length eligible for decompounding (`5`). */
        public const val DEFAULT_MIN_WORD_SIZE: Int = 5

        /** Default minimum emitted subword length (`2`). */
        public const val DEFAULT_MIN_SUBWORD_SIZE: Int = 2

        /** Default maximum emitted subword length (`15`). */
        public const val DEFAULT_MAX_SUBWORD_SIZE: Int = 15
    }
}

/**
 * Splits text at Lucene whitespace characters, matching Apache Lucene's
 * `org.apache.lucene.analysis.core.WhitespaceTokenizer`.
 */
public class WhitespaceTokenizer(
    maxTokenLen: Int = DEFAULT_MAX_WORD_LEN,
) : CharTokenizer(maxTokenLen = maxTokenLen) {
    override fun isTokenChar(c: Int): Boolean = c <= 0xFFFF && !isLuceneWhitespace(c.toChar()) || c > 0xFFFF

    public companion object : Analyzer by WhitespaceTokenizer()
}

/**
 * Pure-Kotlin lexical scanner facade backing [UAX29URLEmailTokenizer], matching Apache Lucene's
 * `org.apache.lucene.analysis.email.UAX29URLEmailTokenizerImpl`.
 *
 * Generated JFlex state-machine internals (`yy*`, `getNextToken`, `getText`, `setBufferSize`) are
 * intentionally omitted because Kucene implements the scanner directly in pure Kotlin.
 */
public class UAX29URLEmailTokenizerImpl(
    private val maxTokenLength: Int = UAX29URLEmailTokenizer.DEFAULT_MAX_TOKEN_LENGTH,
) {
    private val tokenizer = UAX29URLEmailTokenizer(maxTokenLength = maxTokenLength)

    /** Tokenizes [text] preserving token types matching `UAX29URLEmailTokenizer`. */
    public fun tokenizeWithTypes(text: String): List<TypedToken> =
        tokenizer.tokenizeWithTypes("f", text)

    /** Tokenizes [text] into plain [Token]s. */
    public fun tokenize(text: String): List<Token> = tokenizer.tokenize("f", text)

    public companion object {
        /** Token type ID for `<ALPHANUM>`. */
        public const val ALPHANUM: Int = 0

        /** Token type ID for `<NUM>`. */
        public const val NUM: Int = 1

        /** Token type ID for `<SOUTHEAST_ASIAN>`. */
        public const val SOUTHEAST_ASIAN: Int = 2

        /** Token type ID for `<IDEOGRAPHIC>`. */
        public const val IDEOGRAPHIC: Int = 3

        /** Token type ID for `<HIRAGANA>`. */
        public const val HIRAGANA: Int = 4

        /** Token type ID for `<KATAKANA>`. */
        public const val KATAKANA: Int = 5

        /** Token type ID for `<HANGUL>`. */
        public const val HANGUL: Int = 6

        /** Token type ID for `<EMAIL>`. */
        public const val EMAIL: Int = 7

        /** Token type ID for `<URL>`. */
        public const val URL: Int = 8

        /** Token type ID for `<EMOJI>`. */
        public const val EMOJI: Int = 9
    }
}

/**
 * Abstract base implementation of [PayloadEncoder], matching Apache Lucene's
 * `org.apache.lucene.analysis.payloads.AbstractEncoder`.
 */
public abstract class AbstractEncoder : PayloadEncoder {
    /** Encodes the full [buffer] by delegating to [encode]. */
    public open fun encode(buffer: CharArray): ByteArray = encode(buffer, 0, buffer.size)

    /** Encodes a character-array slice by delegating to [encode]. */
    public open fun encode(buffer: CharArray, offset: Int, length: Int): ByteArray =
        encode(buffer.concatToString(offset, offset + length))
}

/**
 * Pure-Kotlin base class for Portuguese RSLP (Removedor de Sufixos da Língua Portuguesa) rule-based
 * stemmers, matching Apache Lucene's `org.apache.lucene.analysis.pt.RSLPStemmerBase`.
 */
public abstract class RSLPStemmerBase {
    /** Single suffix rewrite rule within an RSLP [Step]. */
    public open class Rule(
        public val suffix: String,
        public val min: Int,
        public val replacement: String,
        public val exceptions: Set<String> = emptySet(),
    ) {
        /** Returns `true` if [word] matches this rule's suffix, minimum stem length, and exception table. */
        public open fun matches(word: String): Boolean =
            word.endsWith(suffix) && (word.length - suffix.length) >= min && word !in exceptions

        /** Applies this rule's replacement suffix to [word]. */
        public fun replace(word: String): String =
            word.substring(0, word.length - suffix.length) + replacement
    }

    /**
     * RSLP [Rule] guarded by exact whole-word [setExceptions], matching Apache Lucene's
     * `RSLPStemmerBase.RuleWithSetExceptions`.
     */
    public open class RuleWithSetExceptions(
        suffix: String,
        min: Int,
        replacement: String,
        exceptions: Array<String>,
    ) : Rule(suffix = suffix, min = min, replacement = replacement, exceptions = exceptions.toSet()) {
        init {
            for (ex in exceptions) {
                require(ex.endsWith(suffix)) { "useless exception '$ex' does not end with '$suffix'" }
            }
        }
    }

    /**
     * RSLP [Rule] guarded by suffix [suffixExceptions], matching Apache Lucene's
     * `RSLPStemmerBase.RuleWithSuffixExceptions`.
     */
    public open class RuleWithSuffixExceptions(
        suffix: String,
        min: Int,
        replacement: String,
        public val suffixExceptions: Array<String>,
    ) : Rule(suffix = suffix, min = min, replacement = replacement) {
        init {
            for (ex in suffixExceptions) {
                require(ex.endsWith(suffix)) { "warning: useless exception '$ex' does not end with '$suffix'" }
            }
        }

        override fun matches(word: String): Boolean {
            if (!super.matches(word)) return false
            return suffixExceptions.none { word.endsWith(it) }
        }
    }

    /** Ordered list of RSLP [rules] triggered when a word meets [minLength] and optional [suffixes]. */
    public class Step(
        public val name: String,
        public val rules: List<Rule>,
        public val minLength: Int = 0,
        public val suffixes: Set<String> = emptySet(),
    ) {
        /** Applies the first matching rule in [rules] to [word], or returns [word] unchanged. */
        public fun apply(word: String): String {
            if (word.length < minLength) return word
            if (suffixes.isNotEmpty() && suffixes.none { word.endsWith(it) }) return word
            for (rule in rules) {
                if (rule.matches(word)) return rule.replace(word)
            }
            return word
        }
    }
}

/**
 * Compatibility token filter applying single- and multi-term synonyms from a [SynonymMap], matching
 * Apache Lucene's `org.apache.lucene.analysis.synonym.SynonymFilter`.
 */
public class SynonymFilter(
    public val synonyms: SynonymMap,
    public val ignoreCase: Boolean = false,
) : TokenFilter {
    private val delegate = SynonymGraphFilter(synonyms = synonyms, ignoreCase = ignoreCase)

    override fun filter(tokens: List<Token>): List<Token> = delegate.filter(tokens)
}

/**
 * Pure-Kotlin resource loader resolving named resources relative to a [baseDirectory] or an
 * in-memory resource map, matching Apache Lucene's
 * `org.apache.lucene.analysis.util.FilesystemResourceLoader`.
 */
public class FilesystemResourceLoader(
    public val baseDirectory: String = "",
    private val resources: Map<String, String> = emptyMap(),
    private val delegate: ResourceLoader? = null,
) {
    private val registeredClasses: MutableMap<String, Pair<KClass<*>, () -> Any>> = LinkedHashMap()

    /** Opens [resource] relative to [baseDirectory] and returns its full text content. */
    public fun openResource(resource: String): String {
        resources[resource]?.let { return it }
        if (baseDirectory.isNotEmpty()) {
            val qualified = "${baseDirectory.trimEnd('/')}/${resource.trimStart('/')}"
            resources[qualified]?.let { return it }
        }
        delegate?.let { return it.openResource(resource).decodeToString() }
        throw IllegalArgumentException("Resource '$resource' not found in FilesystemResourceLoader(baseDirectory='$baseDirectory')")
    }

    /** Registers a factory for class [cname] assignable to [klass] for [findClass] / [newInstance]. */
    public fun <T : Any> registerClass(cname: String, klass: KClass<T>, factory: () -> T) {
        registeredClasses[cname] = klass to factory
    }

    /** Resolves class metadata for [cname] assignable to [expectedType], delegating when configured. */
    @Suppress("UNCHECKED_CAST")
    public fun <T : Any> findClass(cname: String, expectedType: KClass<T>): KClass<out T> {
        val entry = registeredClasses[cname]
        if (entry != null) {
            return entry.first as KClass<out T>
        }
        if (delegate != null) {
            return delegate.findClass(cname, expectedType)
        }
        throw IllegalArgumentException("Cannot resolve class '$cname' for $expectedType in pure KMP FilesystemResourceLoader")
    }

    /** Instantiates registered class [cname] assignable to [expectedType], delegating when configured. */
    @Suppress("UNCHECKED_CAST")
    public fun <T : Any> newInstance(cname: String, expectedType: KClass<T>): T {
        val entry = registeredClasses[cname]
        if (entry != null) {
            val instance = entry.second()
            if (!expectedType.isInstance(instance)) {
                throw IllegalArgumentException("Class '$cname' instance is not of expected type $expectedType")
            }
            return instance as T
        }
        if (delegate != null) {
            return delegate.newInstance(cname, expectedType)
        }
        throw IllegalArgumentException("Cannot instantiate class '$cname' for $expectedType in pure KMP FilesystemResourceLoader")
    }

    /** Returns a [ResourceLoader] adapter backed by this [FilesystemResourceLoader]. */
    public fun asResourceLoader(): ResourceLoader = object : ResourceLoader {
        override fun openResource(resource: String): ByteArray =
            this@FilesystemResourceLoader.openResource(resource).encodeToByteArray()

        override fun <T : Any> findClass(cname: String, expectedType: KClass<T>): KClass<out T> =
            this@FilesystemResourceLoader.findClass(cname, expectedType)

        override fun <T : Any> newInstance(cname: String, expectedType: KClass<T>): T =
            this@FilesystemResourceLoader.newInstance(cname, expectedType)
    }

    /** Reads [resource] as non-empty lines, ignoring `#` comments when [skipComments] is `true`. */
    public fun findLines(resource: String, skipComments: Boolean = true): List<String> =
        openResource(resource)
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && (!skipComments || !it.startsWith("#")) }
            .toList()
}
