package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.isLuceneWhitespace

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

    /** Consumes and returns parameter [name], or [defaultVal] if absent. */
    protected fun get(name: String, defaultVal: String? = null): String? =
        remainingArgs.remove(name) ?: defaultVal

    /** Consumes and returns required parameter [name]. */
    protected fun require(name: String): String =
        remainingArgs.remove(name)
            ?: throw IllegalArgumentException("Configuration Error: missing parameter '$name'")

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
}

/**
 * Base factory creating [CharFilter] instances, matching `CharFilterFactory`.
 */
public abstract class CharFilterFactory(
    args: Map<String, String> = emptyMap(),
) : AbstractAnalysisFactory(args) {
    /** Creates the configured [CharFilter]. */
    public abstract fun create(): CharFilter
}

/**
 * Base factory creating tokenizer [Analyzer] instances, matching `TokenizerFactory`.
 */
public abstract class TokenizerFactory(
    args: Map<String, String> = emptyMap(),
) : AbstractAnalysisFactory(args) {
    /** Creates the configured tokenizer [Analyzer]. */
    public abstract fun create(): Analyzer
}

/**
 * Base factory creating [TokenFilter] instances, matching `TokenFilterFactory`.
 */
public abstract class TokenFilterFactory(
    args: Map<String, String> = emptyMap(),
) : AbstractAnalysisFactory(args) {
    /** Creates the configured [TokenFilter]. */
    public abstract fun create(): TokenFilter
}

/**
 * Base factory for word-list-configured token filters (`stop`, `keepWord`, `commonGrams`),
 * matching Apache Lucene's `org.apache.lucene.analysis.en.AbstractWordsFileFilterFactory`.
 */
public abstract class AbstractWordsFileFilterFactory(
    args: Map<String, String> = emptyMap(),
) : TokenFilterFactory(args) {
    /** Optional `"words"` parameter string. */
    public val wordFiles: String? = get("words")

    /** Word-list format parameter (`"wordset"` or `"snowball"`). */
    public val format: String = get("format", FORMAT_WORDSET) ?: FORMAT_WORDSET

    /** Whether word matching is case-insensitive (defaults to `false`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    /** Parsed word set extracted from inline `"words"` entries (empty when omitted). */
    public val words: Set<String> = parseInlineWords(wordFiles, ignoreCase)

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
    public class Rule(
        public val suffix: String,
        public val min: Int,
        public val replacement: String,
        public val exceptions: Set<String> = emptySet(),
    ) {
        /** Returns `true` if [word] matches this rule's suffix, minimum stem length, and exception table. */
        public fun matches(word: String): Boolean =
            word.endsWith(suffix) && (word.length - suffix.length) >= min && word !in exceptions

        /** Applies this rule's replacement suffix to [word]. */
        public fun replace(word: String): String =
            word.substring(0, word.length - suffix.length) + replacement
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
) {
    /** Opens [resource] relative to [baseDirectory] and returns its full text content. */
    public fun openResource(resource: String): String {
        resources[resource]?.let { return it }
        if (baseDirectory.isNotEmpty()) {
            val qualified = "${baseDirectory.trimEnd('/')}/${resource.trimStart('/')}"
            resources[qualified]?.let { return it }
        }
        throw IllegalArgumentException("Resource '$resource' not found in FilesystemResourceLoader(baseDirectory='$baseDirectory')")
    }

    /** Reads [resource] as non-empty lines, ignoring `#` comments when [skipComments] is `true`. */
    public fun findLines(resource: String, skipComments: Boolean = true): List<String> =
        openResource(resource)
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && (!skipComments || !it.startsWith("#")) }
            .toList()
}
