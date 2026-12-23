package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.store.ResourceLoader
import com.oddlyclever.kucene.store.ResourceLoaderAware

/** Factory for [ArabicNormalizationFilter] (`"arabicNormalization"`). */
public class ArabicNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ArabicNormalizationFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "arabicNormalization" }
}

/** Factory for [ArabicStemFilter] (`"arabicStem"`). */
public class ArabicStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ArabicStemFilter()
    public companion object { public const val NAME: String = "arabicStem" }
}

/** Factory for [BulgarianStemFilter] (`"bulgarianStem"`). */
public class BulgarianStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = BulgarianStemFilter()
    public companion object { public const val NAME: String = "bulgarianStem" }
}

/** Factory for [BengaliNormalizationFilter] (`"bengaliNormalization"`). */
public class BengaliNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = BengaliNormalizationFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "bengaliNormalization" }
}

/** Factory for [BengaliStemFilter] (`"bengaliStem"`). */
public class BengaliStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = BengaliStemFilter()
    public companion object { public const val NAME: String = "bengaliStem" }
}

/** Factory for [BrazilianStemFilter] (`"brazilianStem"`). */
public class BrazilianStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = BrazilianStemFilter()
    public companion object { public const val NAME: String = "brazilianStem" }
}

/** Factory for [CJKBigramFilter] (`"cjkBigram"`). */
public class CJKBigramFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Bitmask of enabled script flags (`HAN`, `HIRAGANA`, `KATAKANA`, `HANGUL`). */
    public val flags: Int

    /** Whether unigrams are also emitted (`"outputUnigrams"`). */
    public val outputUnigrams: Boolean

    init {
        var f = 0
        if (getBoolean("han", true)) f = f or CJKBigramFilter.HAN
        if (getBoolean("hiragana", true)) f = f or CJKBigramFilter.HIRAGANA
        if (getBoolean("katakana", true)) f = f or CJKBigramFilter.KATAKANA
        if (getBoolean("hangul", true)) f = f or CJKBigramFilter.HANGUL
        flags = f
        outputUnigrams = getBoolean("outputUnigrams", false)
        ensureNoUnknownArgs()
    }

    override fun create(): TokenFilter = CJKBigramFilter(flags = flags, outputUnigrams = outputUnigrams)
    public companion object { public const val NAME: String = "cjkBigram" }
}

/** Factory for [CJKWidthCharFilter] (`"cjkWidth"`). */
public class CJKWidthCharFilterFactory(args: Map<String, String> = emptyMap()) : CharFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): CharFilter = CJKWidthCharFilter
    override fun normalize(): CharFilter = create()
    public companion object { public const val NAME: String = "cjkWidth" }
}

/** Factory for [CJKWidthFilter] (`"cjkWidth"`). */
public class CJKWidthFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = CJKWidthFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "cjkWidth" }
}

/** Factory for [SoraniNormalizationFilter] (`"soraniNormalization"`). */
public class SoraniNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = SoraniNormalizationFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "soraniNormalization" }
}

/** Factory for [SoraniStemFilter] (`"soraniStem"`). */
public class SoraniStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = SoraniStemFilter()
    public companion object { public const val NAME: String = "soraniStem" }
}

/** Factory for [CzechStemFilter] (`"czechStem"`). */
public class CzechStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = CzechStemFilter()
    public companion object { public const val NAME: String = "czechStem" }
}

/** Factory for [GermanLightStemFilter] (`"germanLightStem"`). */
public class GermanLightStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = GermanLightStemFilter()
    public companion object { public const val NAME: String = "germanLightStem" }
}

/** Factory for [GermanMinimalStemFilter] (`"germanMinimalStem"`). */
public class GermanMinimalStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = GermanMinimalStemFilter()
    public companion object { public const val NAME: String = "germanMinimalStem" }
}

/** Factory for [GermanNormalizationFilter] (`"germanNormalization"`). */
public class GermanNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = GermanNormalizationFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "germanNormalization" }
}

/** Factory for [GermanStemFilter] (`"germanStem"`). */
public class GermanStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = GermanStemFilter()
    public companion object { public const val NAME: String = "germanStem" }
}

/** Factory for [GreekLowerCaseFilter] (`"greekLowercase"`). */
public class GreekLowerCaseFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = GreekLowerCaseFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "greekLowercase" }
}

/** Factory for [GreekStemFilter] (`"greekStem"`). */
public class GreekStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = GreekStemFilter()
    public companion object { public const val NAME: String = "greekStem" }
}

/** Factory for [EnglishMinimalStemFilter] (`"englishMinimalStem"`). */
public class EnglishMinimalStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = EnglishMinimalStemFilter
    public companion object { public const val NAME: String = "englishMinimalStem" }
}

/** Factory for [EnglishPossessiveFilter] (`"englishPossessive"`). */
public class EnglishPossessiveFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = EnglishPossessiveFilter
    public companion object { public const val NAME: String = "englishPossessive" }
}

/** Factory for [KStemFilter] (`"kStem"`). */
public class KStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = KStemFilter()
    public companion object { public const val NAME: String = "kStem" }
}

/** Factory for [PorterStemFilter] (`"porterStem"`). */
public class PorterStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = PorterStemFilter()
    public companion object { public const val NAME: String = "porterStem" }
}

/** Factory for [SpanishLightStemFilter] (`"spanishLightStem"`). */
public class SpanishLightStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = SpanishLightStemFilter()
    public companion object { public const val NAME: String = "spanishLightStem" }
}

/** Factory for [SpanishMinimalStemFilter] (`"spanishMinimalStem"`). */
public class SpanishMinimalStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = SpanishMinimalStemFilter()
    public companion object { public const val NAME: String = "spanishMinimalStem" }
}

/** Factory for [SpanishPluralStemFilter] (`"spanishPluralStem"`). */
public class SpanishPluralStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = SpanishPluralStemFilter()
    public companion object { public const val NAME: String = "spanishPluralStem" }
}

/** Factory for [PersianCharFilter] (`"persian"`). */
public class PersianCharFilterFactory(args: Map<String, String> = emptyMap()) : CharFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): CharFilter = PersianCharFilter
    override fun normalize(): CharFilter = create()
    public companion object { public const val NAME: String = "persian" }
}

/** Factory for [PersianNormalizationFilter] (`"persianNormalization"`). */
public class PersianNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = PersianNormalizationFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "persianNormalization" }
}

/** Factory for [PersianStemFilter] (`"persianStem"`). */
public class PersianStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = PersianStemFilter()
    public companion object { public const val NAME: String = "persianStem" }
}

/** Factory for [FinnishLightStemFilter] (`"finnishLightStem"`). */
public class FinnishLightStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = FinnishLightStemFilter()
    public companion object { public const val NAME: String = "finnishLightStem" }
}

/** Factory for [FrenchLightStemFilter] (`"frenchLightStem"`). */
public class FrenchLightStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = FrenchLightStemFilter()
    public companion object { public const val NAME: String = "frenchLightStem" }
}

/** Factory for [FrenchMinimalStemFilter] (`"frenchMinimalStem"`). */
public class FrenchMinimalStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = FrenchMinimalStemFilter()
    public companion object { public const val NAME: String = "frenchMinimalStem" }
}

/** Factory for [IrishLowerCaseFilter] (`"irishLowercase"`). */
public class IrishLowerCaseFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = IrishLowerCaseFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "irishLowercase" }
}

/** Factory for [GalicianMinimalStemFilter] (`"galicianMinimalStem"`). */
public class GalicianMinimalStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = GalicianMinimalStemFilter()
    public companion object { public const val NAME: String = "galicianMinimalStem" }
}

/** Factory for [GalicianStemFilter] (`"galicianStem"`). */
public class GalicianStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = GalicianStemFilter()
    public companion object { public const val NAME: String = "galicianStem" }
}

/** Factory for [HindiNormalizationFilter] (`"hindiNormalization"`). */
public class HindiNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = HindiNormalizationFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "hindiNormalization" }
}

/** Factory for [HindiStemFilter] (`"hindiStem"`). */
public class HindiStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = HindiStemFilter()
    public companion object { public const val NAME: String = "hindiStem" }
}

/** Factory for [HungarianLightStemFilter] (`"hungarianLightStem"`). */
public class HungarianLightStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = HungarianLightStemFilter()
    public companion object { public const val NAME: String = "hungarianLightStem" }
}

/** Factory for [IndonesianStemFilter] (`"indonesianStem"`). */
public class IndonesianStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Whether derivational affixes are stripped (`"stemDerivational"`, defaults to `true`). */
    public val stemDerivational: Boolean = getBoolean("stemDerivational", true)

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = IndonesianStemFilter(stemDerivational = stemDerivational)
    public companion object { public const val NAME: String = "indonesianStem" }
}

/** Factory for [IndicNormalizationFilter] (`"indicNormalization"`). */
public class IndicNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = IndicNormalizationFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "indicNormalization" }
}

/** Factory for [ItalianLightStemFilter] (`"italianLightStem"`). */
public class ItalianLightStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ItalianLightStemFilter()
    public companion object { public const val NAME: String = "italianLightStem" }
}

/** Factory for [LatvianStemFilter] (`"latvianStem"`). */
public class LatvianStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = LatvianStemFilter()
    public companion object { public const val NAME: String = "latvianStem" }
}

internal fun parseNorwegianVariantFlags(variant: String?): Int = when (variant?.trim()?.lowercase()) {
    null, "nb" -> NorwegianLightStemFilter.BOKMAAL
    "nn" -> NorwegianLightStemFilter.NYNORSK
    "both" -> NorwegianLightStemFilter.BOKMAAL or NorwegianLightStemFilter.NYNORSK
    else -> throw IllegalArgumentException("invalid variant '$variant'; expected nb, nn, or both")
}

/** Factory for [NorwegianLightStemFilter] (`"norwegianLightStem"`). */
public class NorwegianLightStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Norwegian variant flags (`BOKMAAL`, `NYNORSK`, or `BOKMAAL or NYNORSK`). */
    public val flags: Int = parseNorwegianVariantFlags(get("variant"))

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = NorwegianLightStemFilter(flags = flags)
    public companion object { public const val NAME: String = "norwegianLightStem" }
}

/** Factory for [NorwegianMinimalStemFilter] (`"norwegianMinimalStem"`). */
public class NorwegianMinimalStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Norwegian variant flags (`BOKMAAL`, `NYNORSK`, or `BOKMAAL or NYNORSK`). */
    public val flags: Int = parseNorwegianVariantFlags(get("variant"))

    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = NorwegianMinimalStemFilter(flags = flags)
    public companion object { public const val NAME: String = "norwegianMinimalStem" }
}

/** Factory for [NorwegianNormalizationFilter] (`"norwegianNormalization"`). */
public class NorwegianNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = NorwegianNormalizationFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "norwegianNormalization" }
}

/** Factory for [PortugueseLightStemFilter] (`"portugueseLightStem"`). */
public class PortugueseLightStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = PortugueseLightStemFilter()
    public companion object { public const val NAME: String = "portugueseLightStem" }
}

/** Factory for [PortugueseMinimalStemFilter] (`"portugueseMinimalStem"`). */
public class PortugueseMinimalStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = PortugueseMinimalStemFilter()
    public companion object { public const val NAME: String = "portugueseMinimalStem" }
}

/** Factory for [PortugueseStemFilter] (`"portugueseStem"`). */
public class PortugueseStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = PortugueseStemFilter()
    public companion object { public const val NAME: String = "portugueseStem" }
}

/** Factory for [RomanianNormalizationFilter] (`"romanianNormalization"`). */
public class RomanianNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = RomanianNormalizationFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "romanianNormalization" }
}

/** Factory for [RussianLightStemFilter] (`"russianLightStem"`). */
public class RussianLightStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = RussianLightStemFilter()
    public companion object { public const val NAME: String = "russianLightStem" }
}

/** Factory for [SerbianNormalizationFilter] / [SerbianNormalizationRegularFilter] (`"serbianNormalization"`). */
public class SerbianNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    /** Transliteration mode (`"bald"` or `"regular"`). */
    public val haircut: String = get("haircut", "bald") ?: "bald"

    init {
        require(haircut == "bald" || haircut == "regular") { "Invalid parameter '$haircut' for haircut" }
        ensureNoUnknownArgs()
    }

    override fun create(): TokenFilter =
        if (haircut == "regular") SerbianNormalizationRegularFilter else SerbianNormalizationFilter

    override fun normalize(): TokenFilter = create()

    public companion object { public const val NAME: String = "serbianNormalization" }
}

/** Factory for [SwedishLightStemFilter] (`"swedishLightStem"`). */
public class SwedishLightStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = SwedishLightStemFilter()
    public companion object { public const val NAME: String = "swedishLightStem" }
}

/** Factory for [SwedishMinimalStemFilter] (`"swedishMinimalStem"`). */
public class SwedishMinimalStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = SwedishMinimalStemFilter()
    public companion object { public const val NAME: String = "swedishMinimalStem" }
}

/** Factory for [TeluguNormalizationFilter] (`"teluguNormalization"`). */
public class TeluguNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = TeluguNormalizationFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "teluguNormalization" }
}

/** Factory for [TeluguStemFilter] (`"teluguStem"`). */
public class TeluguStemFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = TeluguStemFilter()
    public companion object { public const val NAME: String = "teluguStem" }
}

/** Factory for [ThaiCharFilter] (`"thai"`). */
public class ThaiCharFilterFactory(args: Map<String, String> = emptyMap()) : CharFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): CharFilter = ThaiCharFilter
    override fun normalize(): CharFilter = create()
    public companion object { public const val NAME: String = "thai" }
}

/** Factory for [ThaiNormalizationFilter] (`"thaiNormalization"`). */
public class ThaiNormalizationFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ThaiNormalizationFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "thaiNormalization" }
}

/** Factory for [ThaiRepeatFilter] (`"thaiRepeat"`). */
public class ThaiRepeatFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ThaiRepeatFilter
    public companion object { public const val NAME: String = "thaiRepeat" }
}

/** Factory for [ThaiTokenizer] (`"thai"`). */
public class ThaiTokenizerFactory(args: Map<String, String> = emptyMap()) :
    TokenizerFactory(args), ResourceLoaderAware {
    private val dictFile: String? = get("dictionary")
    private var dictionary: Set<String>? = null

    init {
        getInt("bufferSize", 4096)
        ensureNoUnknownArgs()
    }

    override fun inform(loader: ResourceLoader) {
        val file = dictFile ?: return
        dictionary = getWordSet(loader, file, false)
    }

    override fun create(): Analyzer = ThaiTokenizer(userDictionary = dictionary)
    public companion object { public const val NAME: String = "thai" }
}

/** Factory for [ApostropheFilter] (`"apostrophe"`). */
public class ApostropheFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = ApostropheFilter
    public companion object { public const val NAME: String = "apostrophe" }
}

/** Factory for [TurkishLowerCaseFilter] (`"turkishLowercase"`). */
public class TurkishLowerCaseFilterFactory(args: Map<String, String> = emptyMap()) : TokenFilterFactory(args) {
    init { ensureNoUnknownArgs() }
    override fun create(): TokenFilter = TurkishLowerCaseFilter
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "turkishLowercase" }
}

/** Factory for [ElisionFilter] (`"elision"`). */
public class ElisionFilterFactory(args: Map<String, String> = emptyMap()) :
    TokenFilterFactory(args), ResourceLoaderAware {
    private val articlesFiles: String? = get("articles")

    /** Whether article matching is case-insensitive (`"ignoreCase"`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    /** Configured elided article set parameter (`"articles"`) or loaded via [inform]. */
    public var articles: Set<String> = articlesFiles
        ?.split(',')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.toSet()
        ?: FrenchDefaultArticles
        private set

    init { ensureNoUnknownArgs() }

    override fun inform(loader: ResourceLoader) {
        articles = if (articlesFiles == null) {
            FrenchDefaultArticles
        } else {
            getWordSet(loader, articlesFiles, ignoreCase)
        }
    }

    override fun create(): TokenFilter = ElisionFilter(articles = articles, ignoreCase = ignoreCase)
    override fun normalize(): TokenFilter = create()
    public companion object { public const val NAME: String = "elision" }
}
