package com.oddlyclever.kucene.analysis.cn.smart

/** Character-class constant alias matching `org.apache.lucene.analysis.cn.smart.CharType`. */
public typealias CharType = SmartCharType

/** Token-type constant alias matching `org.apache.lucene.analysis.cn.smart.WordType`. */
public typealias WordType = SmartWordType

/** Character/string utility alias matching `org.apache.lucene.analysis.cn.smart.Utility`. */
public typealias Utility = SmartChineseUtility

/** Segmentation lattice token alias matching `org.apache.lucene.analysis.cn.smart.hhmm.SegToken`. */
public typealias SegToken = SmartSegToken

/** Lattice token normalizing filter alias matching `org.apache.lucene.analysis.cn.smart.hhmm.SegTokenFilter`. */
public typealias SegTokenFilter = SmartSegTokenFilter

/**
 * Configuration profile tracking the Smart Chinese dictionary data directory, matching Apache
 * Lucene's `org.apache.lucene.analysis.cn.smart.AnalyzerProfile`.
 */
public open class AnalyzerProfile {
    public companion object {
        /** Global dictionary directory property (`analysis.data.dir`), empty by default. */
        public var ANALYSIS_DATA_DIR: String = ""

        /**
         * Reads `"analysis.data.dir"` from [properties] and updates [ANALYSIS_DATA_DIR] if non-blank,
         * returning the resolved directory path.
         */
        public fun loadFromProperties(properties: Map<String, String>): String {
            val dir = properties["analysis.data.dir"]?.trim().orEmpty()
            if (dir.isNotEmpty()) {
                ANALYSIS_DATA_DIR = dir
            }
            return ANALYSIS_DATA_DIR
        }
    }
}

/**
 * Factory creating [HMMChineseTokenizer] instances from SPI-style parameters, matching Apache
 * Lucene's `org.apache.lucene.analysis.cn.smart.HMMChineseTokenizerFactory`.
 */
public class HMMChineseTokenizerFactory(
    args: Map<String, String> = emptyMap(),
    private val wordDictionary: SmartWordDictionary? = null,
    private val bigramDictionary: SmartBigramDictionary? = null,
) {
    init {
        require(args.isEmpty()) { "Unknown parameters: $args" }
    }

    /** Creates an [HMMChineseTokenizer] backed by explicit [wordDict] and [bigramDict]. */
    public fun create(
        wordDict: SmartWordDictionary,
        bigramDict: SmartBigramDictionary,
    ): HMMChineseTokenizer = HMMChineseTokenizer(wordDict, bigramDict)

    /** Creates an [HMMChineseTokenizer] using configured dictionaries (or empty in-memory lexicons). */
    public fun create(): HMMChineseTokenizer = HMMChineseTokenizer(
        wordDict = wordDictionary ?: InMemorySmartWordDictionary.Builder().build(),
        bigramDict = bigramDictionary ?: InMemorySmartBigramDictionary.Builder().build(),
    )

    public companion object {
        /** Factory SPI name (`"hmmChinese"`). */
        public const val NAME: String = "hmmChinese"
    }
}
