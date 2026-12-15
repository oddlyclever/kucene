package com.oddlyclever.kucene.analysis.ja

import com.oddlyclever.kucene.analysis.JaMorphData
import com.oddlyclever.kucene.analysis.JapaneseBaseFormFilter
import com.oddlyclever.kucene.analysis.JapaneseCompletionFilter
import com.oddlyclever.kucene.analysis.JapaneseHiraganaUppercaseFilter
import com.oddlyclever.kucene.analysis.JapaneseIterationMarkCharFilter
import com.oddlyclever.kucene.analysis.JapaneseKatakanaStemFilter
import com.oddlyclever.kucene.analysis.JapaneseKatakanaUppercaseFilter
import com.oddlyclever.kucene.analysis.JapaneseNumberFilter
import com.oddlyclever.kucene.analysis.JapanesePartOfSpeechStopFilter
import com.oddlyclever.kucene.analysis.JapaneseReadingFormFilter
import com.oddlyclever.kucene.analysis.JapaneseStopTags
import com.oddlyclever.kucene.analysis.JapaneseToken
import com.oddlyclever.kucene.analysis.JapaneseTokenizer
import com.oddlyclever.kucene.analysis.JapaneseUnknownDictionary
import com.oddlyclever.kucene.analysis.JapaneseUserDictionary
import com.oddlyclever.kucene.analysis.TokenFilter
import com.oddlyclever.kucene.analysis.ja.dict.TokenInfoDictionary
import com.oddlyclever.kucene.analysis.morph.ConnectionCosts
import com.oddlyclever.kucene.analysis.morph.MorphDictionary
import com.oddlyclever.kucene.analysis.morph.MorphPrefixMatcher

/** Morphological token alias matching `org.apache.lucene.analysis.ja.Token`. */
public typealias Token = JapaneseToken

private fun parseBoolArg(raw: String?, default: Boolean, name: String): Boolean = when (raw?.lowercase()) {
    null -> default
    "true" -> true
    "false" -> false
    else -> throw IllegalArgumentException("Invalid boolean parameter '$name': $raw")
}

private fun parseIntArg(raw: String?, default: Int, name: String): Int =
    raw?.let { it.toIntOrNull() ?: throw IllegalArgumentException("Invalid integer parameter '$name': $raw") }
        ?: default

/**
 * Factory creating [JapaneseBaseFormFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseBaseFormFilterFactory`.
 */
public class JapaneseBaseFormFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    init {
        require(args.isEmpty()) { "Unknown parameters: $args" }
    }

    /** Creates a [JapaneseBaseFormFilter]. */
    public fun create(): JapaneseBaseFormFilter = JapaneseBaseFormFilter()

    public companion object {
        /** Factory SPI name (`"japaneseBaseForm"`). */
        public const val NAME: String = "japaneseBaseForm"
    }
}

/**
 * Factory creating [JapaneseCompletionFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseCompletionFilterFactory`.
 */
public class JapaneseCompletionFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    /** Completion filter mode configured via `"mode"` (`INDEX` by default). */
    public val mode: JapaneseCompletionFilter.Mode

    init {
        val remaining = args.toMutableMap()
        val rawMode = remaining.remove("mode")
        mode = if (rawMode != null) {
            JapaneseCompletionFilter.Mode.valueOf(rawMode.uppercase())
        } else {
            JapaneseCompletionFilter.DEFAULT_MODE
        }
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Creates a [JapaneseCompletionFilter] configured with [mode]. */
    public fun create(): JapaneseCompletionFilter = JapaneseCompletionFilter(mode)

    public companion object {
        /** Factory SPI name (`"japaneseCompletion"`). */
        public const val NAME: String = "japaneseCompletion"
    }
}

/**
 * Factory creating [JapaneseHiraganaUppercaseFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseHiraganaUppercaseFilterFactory`.
 */
public class JapaneseHiraganaUppercaseFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    init {
        require(args.isEmpty()) { "Unknown parameters: $args" }
    }

    /** Returns [JapaneseHiraganaUppercaseFilter]. */
    public fun create(): TokenFilter = JapaneseHiraganaUppercaseFilter

    public companion object {
        /** Factory SPI name (`"japaneseHiraganaUppercase"`). */
        public const val NAME: String = "japaneseHiraganaUppercase"
    }
}

/**
 * Factory creating [JapaneseIterationMarkCharFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseIterationMarkCharFilterFactory`.
 */
public class JapaneseIterationMarkCharFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    /** Whether kanji iteration marks (`々`) are expanded. */
    public val normalizeKanji: Boolean

    /** Whether kana iteration marks (`ゝ`, `ゞ`, `ヽ`, `ヾ`) are expanded. */
    public val normalizeKana: Boolean

    init {
        val remaining = args.toMutableMap()
        normalizeKanji = parseBoolArg(
            remaining.remove(NORMALIZE_KANJI_PARAM),
            JapaneseIterationMarkCharFilter.NORMALIZE_KANJI_DEFAULT,
            NORMALIZE_KANJI_PARAM,
        )
        normalizeKana = parseBoolArg(
            remaining.remove(NORMALIZE_KANA_PARAM),
            JapaneseIterationMarkCharFilter.NORMALIZE_KANA_DEFAULT,
            NORMALIZE_KANA_PARAM,
        )
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Creates a [JapaneseIterationMarkCharFilter] with the configured flags. */
    public fun create(): JapaneseIterationMarkCharFilter =
        JapaneseIterationMarkCharFilter(normalizeKanji = normalizeKanji, normalizeKana = normalizeKana)

    /** Returns a normalizing [JapaneseIterationMarkCharFilter], matching Lucene's `normalize`. */
    public fun normalize(): JapaneseIterationMarkCharFilter = create()

    /** Normalizes iteration marks in [input] for multi-term queries. */
    public fun normalize(input: String): String = normalize().filter(input).text

    public companion object {
        /** Factory SPI name (`"japaneseIterationMark"`). */
        public const val NAME: String = "japaneseIterationMark"
        private const val NORMALIZE_KANJI_PARAM: String = "normalizeKanji"
        private const val NORMALIZE_KANA_PARAM: String = "normalizeKana"
    }
}

/**
 * Factory creating [JapaneseKatakanaStemFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseKatakanaStemFilterFactory`.
 */
public class JapaneseKatakanaStemFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    /** Minimum katakana token length before trailing `ー` is stripped (`4` by default). */
    public val minimumLength: Int

    init {
        val remaining = args.toMutableMap()
        minimumLength = parseIntArg(
            remaining.remove(MINIMUM_LENGTH_PARAM),
            JapaneseKatakanaStemFilter.DEFAULT_MINIMUM_LENGTH,
            MINIMUM_LENGTH_PARAM,
        )
        require(minimumLength >= 2) {
            "Illegal $MINIMUM_LENGTH_PARAM $minimumLength (must be 2 or greater)"
        }
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Creates a [JapaneseKatakanaStemFilter] configured with [minimumLength]. */
    public fun create(): JapaneseKatakanaStemFilter = JapaneseKatakanaStemFilter(minimumLength)

    public companion object {
        /** Factory SPI name (`"japaneseKatakanaStem"`). */
        public const val NAME: String = "japaneseKatakanaStem"
        private const val MINIMUM_LENGTH_PARAM: String = "minimumLength"
    }
}

/**
 * Factory creating [JapaneseKatakanaUppercaseFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseKatakanaUppercaseFilterFactory`.
 */
public class JapaneseKatakanaUppercaseFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    init {
        require(args.isEmpty()) { "Unknown parameters: $args" }
    }

    /** Returns [JapaneseKatakanaUppercaseFilter]. */
    public fun create(): TokenFilter = JapaneseKatakanaUppercaseFilter

    public companion object {
        /** Factory SPI name (`"japaneseKatakanaUppercase"`). */
        public const val NAME: String = "japaneseKatakanaUppercase"
    }
}

/**
 * Factory creating [JapaneseNumberFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseNumberFilterFactory`.
 */
public class JapaneseNumberFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    init {
        require(args.isEmpty()) { "Unknown parameters: $args" }
    }

    /** Creates a [JapaneseNumberFilter]. */
    public fun create(): JapaneseNumberFilter = JapaneseNumberFilter()

    public companion object {
        /** Factory SPI name (`"japaneseNumber"`). */
        public const val NAME: String = "japaneseNumber"
    }
}

/**
 * Factory creating [JapanesePartOfSpeechStopFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapanesePartOfSpeechStopFilterFactory`.
 */
public class JapanesePartOfSpeechStopFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    /** Optional resource path or comma-separated list of IPADIC stop POS tags. */
    public val stopTagFiles: String?

    private var stopTags: Set<String> = JapaneseStopTags

    init {
        val remaining = args.toMutableMap()
        stopTagFiles = remaining.remove("tags")
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
        if (stopTagFiles != null && !stopTagFiles.contains('/') && !stopTagFiles.contains('.')) {
            val inline = stopTagFiles.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
            if (inline.isNotEmpty()) {
                stopTags = inline
            }
        }
    }

    /** Loads stop tags from [stopTagFiles] using [loader] when configured. */
    public fun inform(loader: (String) -> Set<String>) {
        val path = stopTagFiles ?: return
        stopTags = loader(path)
    }

    /** Creates a [JapanesePartOfSpeechStopFilter] with the active [stopTags]. */
    public fun create(): JapanesePartOfSpeechStopFilter =
        JapanesePartOfSpeechStopFilter(stopTags)

    public companion object {
        /** Factory SPI name (`"japanesePartOfSpeechStop"`). */
        public const val NAME: String = "japanesePartOfSpeechStop"
    }
}

/**
 * Factory creating [JapaneseReadingFormFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseReadingFormFilterFactory`.
 */
public class JapaneseReadingFormFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    /** Whether readings are transliterated to Hepburn romaji instead of katakana. */
    public val useRomaji: Boolean

    init {
        val remaining = args.toMutableMap()
        useRomaji = parseBoolArg(remaining.remove(USEROMAJI_PARAM), false, USEROMAJI_PARAM)
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Creates a [JapaneseReadingFormFilter] configured with [useRomaji]. */
    public fun create(): JapaneseReadingFormFilter = JapaneseReadingFormFilter(useRomaji = useRomaji)

    public companion object {
        /** Factory SPI name (`"japaneseReadingForm"`). */
        public const val NAME: String = "japaneseReadingForm"
        private const val USEROMAJI_PARAM: String = "useRomaji"
    }
}

/**
 * Factory creating [JapaneseTokenizer] instances from SPI-style parameters, matching Apache
 * Lucene's `org.apache.lucene.analysis.ja.JapaneseTokenizerFactory`.
 */
public class JapaneseTokenizerFactory(
    args: Map<String, String> = emptyMap(),
) {
    /** Segmentation mode configured via `"mode"` ([JapaneseTokenizer.Mode.SEARCH] by default). */
    public val mode: JapaneseTokenizer.Mode

    /** Whether punctuation tokens are discarded (`true` by default). */
    public val discardPunctuation: Boolean

    /** Whether full compound tokens are suppressed in search modes (`true` by default). */
    public val discardCompoundToken: Boolean

    /** N-best path cost threshold configured via `"nBestCost"` / `"nbestCost"`. */
    public val nbestCost: Int

    /** Optional N-best example string configured via `"nBestExamples"`. */
    public val nbestExamples: String?

    /** Optional user dictionary path configured via `"userDictionary"`. */
    public val userDictionaryPath: String?

    /** User dictionary encoding configured via `"userDictionaryEncoding"` (`"UTF-8"` by default). */
    public val userDictionaryEncoding: String

    private var userDictionary: JapaneseUserDictionary? = null

    init {
        val remaining = args.toMutableMap()
        val rawMode = remaining.remove("mode")
        mode = if (rawMode != null) {
            JapaneseTokenizer.Mode.valueOf(rawMode.uppercase())
        } else {
            JapaneseTokenizer.DEFAULT_MODE
        }
        discardPunctuation = parseBoolArg(remaining.remove("discardPunctuation"), true, "discardPunctuation")
        discardCompoundToken = parseBoolArg(remaining.remove("discardCompoundToken"), true, "discardCompoundToken")
        nbestCost = parseIntArg(remaining.remove("nBestCost") ?: remaining.remove("nbestCost"), 0, "nBestCost")
        nbestExamples = remaining.remove("nBestExamples")
        userDictionaryPath = remaining.remove("userDictionary")
        userDictionaryEncoding = remaining.remove("userDictionaryEncoding") ?: "UTF-8"
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Loads the configured [userDictionaryPath] via [loader] when present. */
    public fun inform(loader: (path: String, encoding: String) -> JapaneseUserDictionary) {
        val path = userDictionaryPath
        if (path != null) {
            userDictionary = loader(path, userDictionaryEncoding)
        }
    }

    /** Creates a [JapaneseTokenizer] using [systemDictionary] as both matcher and lexicon. */
    public fun create(
        systemDictionary: TokenInfoDictionary,
        unknownDictionary: JapaneseUnknownDictionary,
        connectionCosts: ConnectionCosts,
        userDictionaryOverride: JapaneseUserDictionary? = userDictionary,
    ): JapaneseTokenizer = JapaneseTokenizer(
        systemMatcher = systemDictionary,
        systemDictionary = systemDictionary,
        unknownDictionary = unknownDictionary,
        connectionCosts = connectionCosts,
        userDictionary = userDictionaryOverride,
        discardPunctuation = discardPunctuation,
        discardCompoundToken = discardCompoundToken,
        mode = mode,
        nBestCost = nbestCost,
    )

    /** Creates a [JapaneseTokenizer] from explicit matcher, dictionary, unknown dict, and costs. */
    public fun create(
        systemMatcher: MorphPrefixMatcher,
        systemDictionary: MorphDictionary<out JaMorphData>,
        unknownDictionary: JapaneseUnknownDictionary,
        connectionCosts: ConnectionCosts,
        userDictionaryOverride: JapaneseUserDictionary? = userDictionary,
    ): JapaneseTokenizer = JapaneseTokenizer(
        systemMatcher = systemMatcher,
        systemDictionary = systemDictionary,
        unknownDictionary = unknownDictionary,
        connectionCosts = connectionCosts,
        userDictionary = userDictionaryOverride,
        discardPunctuation = discardPunctuation,
        discardCompoundToken = discardCompoundToken,
        mode = mode,
        nBestCost = nbestCost,
    )

    public companion object {
        /** Factory SPI name (`"japanese"`). */
        public const val NAME: String = "japanese"
    }
}
