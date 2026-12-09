package com.oddlyclever.kucene.analysis.ko

import com.oddlyclever.kucene.analysis.KoreanDecompoundToken
import com.oddlyclever.kucene.analysis.KoreanDictionaryToken
import com.oddlyclever.kucene.analysis.KoreanNumberFilter
import com.oddlyclever.kucene.analysis.KoreanPOS
import com.oddlyclever.kucene.analysis.KoreanPartOfSpeechStopFilter
import com.oddlyclever.kucene.analysis.KoreanReadingFormFilter
import com.oddlyclever.kucene.analysis.KoreanToken
import com.oddlyclever.kucene.analysis.KoreanTokenizer
import com.oddlyclever.kucene.analysis.KoreanUnknownDictionary
import com.oddlyclever.kucene.analysis.KoreanUserDictionary
import com.oddlyclever.kucene.analysis.KoMorphData
import com.oddlyclever.kucene.analysis.morph.ConnectionCosts
import com.oddlyclever.kucene.analysis.morph.MorphDictionary
import com.oddlyclever.kucene.analysis.morph.MorphPrefixMatcher
import com.oddlyclever.kucene.analysis.ko.dict.TokenInfoDictionary

/** Morphological token alias matching `org.apache.lucene.analysis.ko.Token`. */
public typealias Token = KoreanToken

/** Sejong POS tag/type alias matching `org.apache.lucene.analysis.ko.POS`. */
public typealias POS = KoreanPOS

/** Decompounded sub-morpheme token alias matching `org.apache.lucene.analysis.ko.DecompoundToken`. */
public typealias DecompoundToken = KoreanDecompoundToken

/** System/user lexicon token alias matching `org.apache.lucene.analysis.ko.DictionaryToken`. */
public typealias DictionaryToken = KoreanDictionaryToken

/**
 * Factory creating [KoreanNumberFilter] instances from SPI-style parameters, matching Apache
 * Lucene's `org.apache.lucene.analysis.ko.KoreanNumberFilterFactory`.
 */
public class KoreanNumberFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    init {
        require(args.isEmpty()) { "Unknown parameters: $args" }
    }

    /** Creates a [KoreanNumberFilter]. */
    public fun create(): KoreanNumberFilter = KoreanNumberFilter()

    public companion object {
        /** Factory SPI name (`"koreanNumber"`). */
        public const val NAME: String = "koreanNumber"
    }
}

/**
 * Factory creating [KoreanPartOfSpeechStopFilter] instances from SPI-style parameters, matching
 * Apache Lucene's `org.apache.lucene.analysis.ko.KoreanPartOfSpeechStopFilterFactory`.
 */
public class KoreanPartOfSpeechStopFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    /** Configured Sejong POS stop tags (`DEFAULT_STOP_TAGS` when `"tags"` is omitted). */
    public val stopTags: Set<KoreanPOS.Tag>

    init {
        val remaining = args.toMutableMap()
        val rawTags = remaining.remove("tags")
        stopTags = if (rawTags != null) {
            rawTags.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { KoreanPOS.resolveTag(it) }
                .toSet()
        } else {
            KoreanPartOfSpeechStopFilter.DEFAULT_STOP_TAGS
        }
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Creates a [KoreanPartOfSpeechStopFilter] using [stopTags]. */
    public fun create(): KoreanPartOfSpeechStopFilter =
        KoreanPartOfSpeechStopFilter(stopTags)

    public companion object {
        /** Factory SPI name (`"koreanPartOfSpeechStop"`). */
        public const val NAME: String = "koreanPartOfSpeechStop"
    }
}

/**
 * Factory creating [KoreanReadingFormFilter] instances from SPI-style parameters, matching Apache
 * Lucene's `org.apache.lucene.analysis.ko.KoreanReadingFormFilterFactory`.
 */
public class KoreanReadingFormFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    init {
        require(args.isEmpty()) { "Unknown parameters: $args" }
    }

    /** Creates a [KoreanReadingFormFilter]. */
    public fun create(): KoreanReadingFormFilter = KoreanReadingFormFilter()

    public companion object {
        /** Factory SPI name (`"koreanReadingForm"`). */
        public const val NAME: String = "koreanReadingForm"
    }
}

/**
 * Factory creating [KoreanTokenizer] instances from SPI-style parameters, matching Apache Lucene's
 * `org.apache.lucene.analysis.ko.KoreanTokenizerFactory`.
 */
public class KoreanTokenizerFactory(
    args: Map<String, String> = emptyMap(),
) {
    /** Compound handling mode configured via `"decompoundMode"`. */
    public val mode: KoreanTokenizer.DecompoundMode

    /** Optional user dictionary resource path configured via `"userDictionary"`. */
    public val userDictionaryPath: String?

    /** User dictionary character encoding configured via `"userDictionaryEncoding"`. */
    public val userDictionaryEncoding: String

    /** Whether unknown Hangul sequences emit unigrams (`"outputUnknownUnigrams"`). */
    public val outputUnknownUnigrams: Boolean

    /** Whether punctuation tokens are discarded (`"discardPunctuation"`). */
    public val discardPunctuation: Boolean

    private var userDictionary: KoreanUserDictionary? = null

    init {
        val remaining = args.toMutableMap()
        val rawMode = remaining.remove("decompoundMode")
        mode = if (rawMode != null) {
            KoreanTokenizer.DecompoundMode.valueOf(rawMode.uppercase())
        } else {
            KoreanTokenizer.DEFAULT_DECOMPOUND
        }
        userDictionaryPath = remaining.remove("userDictionary")
        userDictionaryEncoding = remaining.remove("userDictionaryEncoding") ?: "UTF-8"
        outputUnknownUnigrams = parseBool(remaining.remove("outputUnknownUnigrams"), false, "outputUnknownUnigrams")
        discardPunctuation = parseBool(remaining.remove("discardPunctuation"), true, "discardPunctuation")
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Loads the configured [userDictionaryPath] via [loader] if present. */
    public fun inform(loader: (path: String, encoding: String) -> KoreanUserDictionary) {
        val path = userDictionaryPath
        if (path != null) {
            userDictionary = loader(path, userDictionaryEncoding)
        }
    }

    /** Creates a [KoreanTokenizer] using [systemDictionary] as both matcher and lexicon. */
    public fun create(
        systemDictionary: TokenInfoDictionary,
        unknownDictionary: KoreanUnknownDictionary,
        connectionCosts: ConnectionCosts,
        userDictionaryOverride: KoreanUserDictionary? = userDictionary,
    ): KoreanTokenizer = KoreanTokenizer(
        systemMatcher = systemDictionary,
        systemDictionary = systemDictionary,
        unknownDictionary = unknownDictionary,
        connectionCosts = connectionCosts,
        userDictionary = userDictionaryOverride,
        mode = mode,
        outputUnknownUnigrams = outputUnknownUnigrams,
        discardPunctuation = discardPunctuation,
    )

    /** Creates a [KoreanTokenizer] from explicit matcher, dictionary, unknown dict, and costs. */
    public fun create(
        systemMatcher: MorphPrefixMatcher,
        systemDictionary: MorphDictionary<out KoMorphData>,
        unknownDictionary: KoreanUnknownDictionary,
        connectionCosts: ConnectionCosts,
        userDictionaryOverride: KoreanUserDictionary? = userDictionary,
    ): KoreanTokenizer = KoreanTokenizer(
        systemMatcher = systemMatcher,
        systemDictionary = systemDictionary,
        unknownDictionary = unknownDictionary,
        connectionCosts = connectionCosts,
        userDictionary = userDictionaryOverride,
        mode = mode,
        outputUnknownUnigrams = outputUnknownUnigrams,
        discardPunctuation = discardPunctuation,
    )

    private fun parseBool(raw: String?, default: Boolean, name: String): Boolean = when (raw?.lowercase()) {
        null -> default
        "true" -> true
        "false" -> false
        else -> throw IllegalArgumentException("Invalid boolean parameter '$name': $raw")
    }

    public companion object {
        /** Factory SPI name (`"korean"`). */
        public const val NAME: String = "korean"
    }
}
