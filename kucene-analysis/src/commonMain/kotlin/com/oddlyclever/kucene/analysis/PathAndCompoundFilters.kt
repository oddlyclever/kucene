package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Tokenizer for hierarchical paths (for example `/a/b/c` -> `/a`, `/a/b`, `/a/b/c`), matching
 * Lucene's `PathHierarchyTokenizer`.
 */
public class PathHierarchyTokenizer(
    public val delimiter: Char = DEFAULT_DELIMITER,
    public val replacement: Char = delimiter,
    public val skip: Int = DEFAULT_SKIP,
) : Analyzer {
    init {
        require(skip >= 0) { "skip cannot be negative, got $skip" }
    }

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val tokens = ArrayList<Token>()
        val resultToken = StringBuilder()
        var cursor = 0
        var startPosition = 0
        var skipped = 0
        var endDelimiter = false
        var tokenPos = 0

        while (true) {
            val term = StringBuilder(resultToken.toString())
            var length = 0
            var added = false
            if (endDelimiter) {
                term.append(replacement)
                length++
                endDelimiter = false
                added = true
            }

            var reachedEnd = false
            while (true) {
                if (cursor >= text.length) {
                    if (skipped > skip && added) {
                        length += resultToken.length
                        val termStr = term.toString()
                        resultToken.clear()
                        resultToken.append(termStr)
                        tokens.add(Token(termStr, tokenPos++, startPosition, startPosition + length))
                    }
                    reachedEnd = true
                    break
                }
                val c = text[cursor++]
                if (!added) {
                    added = true
                    skipped++
                    if (skipped > skip) {
                        term.append(if (c == delimiter) replacement else c)
                        length++
                    } else {
                        startPosition++
                    }
                } else if (c == delimiter) {
                    if (skipped > skip) {
                        endDelimiter = true
                        break
                    }
                    skipped++
                    if (skipped > skip) {
                        term.append(replacement)
                        length++
                    } else {
                        startPosition++
                    }
                } else {
                    if (skipped > skip) {
                        term.append(c)
                        length++
                    } else {
                        startPosition++
                    }
                }
            }

            if (reachedEnd) break

            length += resultToken.length
            val termStr = term.toString()
            resultToken.clear()
            resultToken.append(termStr)
            tokens.add(Token(termStr, tokenPos++, startPosition, startPosition + length))
        }
        return tokens
    }

    public companion object {
        /** Default hierarchy delimiter character (`'/'`). */
        public const val DEFAULT_DELIMITER: Char = '/'

        /** Default number of leading segments skipped (`0`). */
        public const val DEFAULT_SKIP: Int = 0
    }
}

/**
 * Tokenizer for domain-style reverse hierarchies (for example `www.site.co.uk` ->
 * `www.site.co.uk`, `site.co.uk`, `co.uk`, `uk`), matching Lucene's
 * `ReversePathHierarchyTokenizer`.
 */
public class ReversePathHierarchyTokenizer(
    public val delimiter: Char = DEFAULT_DELIMITER,
    public val replacement: Char = delimiter,
    public val skip: Int = DEFAULT_SKIP,
) : Analyzer {
    init {
        require(skip >= 0) { "skip cannot be negative, got $skip" }
    }

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val delimiterPositions = ArrayList<Int>()
        val resultToken = StringBuilder(text.length)
        delimiterPositions.add(0)
        for (i in text.indices) {
            val c = text[i]
            if (c == delimiter) {
                delimiterPositions.add(i + 1)
                resultToken.append(replacement)
            } else {
                resultToken.append(c)
            }
        }
        var delimitersCount = delimiterPositions.size
        if (delimiterPositions[delimitersCount - 1] < text.length) {
            delimiterPositions.add(text.length)
            delimitersCount++
        }
        val idx = delimitersCount - 1 - skip
        if (idx < 0) return emptyList()
        val endPosition = delimiterPositions[idx]
        val full = resultToken.toString()

        val tokens = ArrayList<Token>()
        var tokenPos = 0
        for (s in 0 until delimitersCount - skip - 1) {
            val start = delimiterPositions[s]
            tokens.add(Token(full.substring(start, endPosition), tokenPos++, start, endPosition))
        }
        return tokens
    }

    public companion object {
        /** Default hierarchy delimiter character (`'/'`). */
        public const val DEFAULT_DELIMITER: Char = '/'

        /** Default number of trailing segments skipped (`0`). */
        public const val DEFAULT_SKIP: Int = 0
    }
}

/**
 * Decomposes compound words into dictionary subwords overlaid at the same [Token.position],
 * matching Lucene's `DictionaryCompoundWordTokenFilter`.
 */
public class DictionaryCompoundWordTokenFilter(
    dictionary: Set<String>,
    public val minWordSize: Int = DEFAULT_MIN_WORD_SIZE,
    public val minSubwordSize: Int = DEFAULT_MIN_SUBWORD_SIZE,
    public val maxSubwordSize: Int = DEFAULT_MAX_SUBWORD_SIZE,
    public val onlyLongestMatchIgnoreSubwords: Boolean = false,
    public val ignoreCase: Boolean = false,
) : TokenFilter {
    init {
        require(minWordSize >= 0) { "minWordSize cannot be negative, got $minWordSize" }
        require(minSubwordSize >= 0) { "minSubwordSize cannot be negative, got $minSubwordSize" }
        require(maxSubwordSize >= 0) { "maxSubwordSize cannot be negative, got $maxSubwordSize" }
    }

    private val lookupDict: Set<String> =
        if (ignoreCase) dictionary.mapTo(HashSet()) { it.lowercase() } else dictionary.toHashSet()

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size * 2)
        for (tok in tokens) {
            out.add(tok)
            if (tok.term.length >= minWordSize) {
                decompose(tok, out)
            }
        }
        return out
    }

    private fun decompose(tok: Token, out: MutableList<Token>) {
        val term = tok.term
        val len = term.length
        var i = 0
        while (i <= len - minSubwordSize) {
            var longestSub: String? = null
            var j = minSubwordSize
            while (j <= maxSubwordSize) {
                if (i + j > len) break
                val sub = term.substring(i, i + j)
                val key = if (ignoreCase) sub.lowercase() else sub
                if (key in lookupDict) {
                    if (onlyLongestMatchIgnoreSubwords) {
                        if (longestSub == null || longestSub.length < j) {
                            longestSub = sub
                        }
                    } else {
                        out.add(tok.copy(term = sub, positionLength = 1))
                    }
                }
                j++
            }
            if (longestSub != null) {
                out.add(tok.copy(term = longestSub, positionLength = 1))
                i += longestSub.length - 1
            }
            i++
        }
    }

    public companion object {
        /** Default minimum token length eligible for decomposition (`5`). */
        public const val DEFAULT_MIN_WORD_SIZE: Int = 5

        /** Default minimum extracted subword length (`2`). */
        public const val DEFAULT_MIN_SUBWORD_SIZE: Int = 2

        /** Default maximum extracted subword length (`15`). */
        public const val DEFAULT_MAX_SUBWORD_SIZE: Int = 15
    }
}

/**
 * Applies capitalization rules to each token (capitalizing either the first word or all words
 * while respecting keep lists, protected prefixes, and word/length thresholds), matching
 * Lucene's `CapitalizationFilter`.
 */
public class CapitalizationFilter(
    public val onlyFirstWord: Boolean = true,
    keep: Set<String>? = null,
    public val forceFirstLetter: Boolean = true,
    okPrefix: Collection<String>? = null,
    public val minWordLength: Int = 0,
    public val maxWordCount: Int = DEFAULT_MAX_WORD_COUNT,
    public val maxTokenLength: Int = DEFAULT_MAX_TOKEN_LENGTH,
) : TokenFilter {
    init {
        require(minWordLength >= 0) { "minWordLength must be >= 0, got $minWordLength" }
        require(maxWordCount >= 1) { "maxWordCount must be >= 1, got $maxWordCount" }
        require(maxTokenLength >= 1) { "maxTokenLength must be >= 1, got $maxTokenLength" }
    }

    private val keepSet: Set<String>? = keep?.toHashSet()
    private val prefixes: List<String>? = okPrefix?.toList()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { tok ->
        val term = tok.term
        if (term.length >= maxTokenLength) {
            tok
        } else {
            val buf = term.toCharArray()
            val backup = if (maxWordCount < DEFAULT_MAX_WORD_COUNT) term else null
            var wordCount = 0
            var lastWordStart = 0
            var i = 0
            while (i < buf.size) {
                val c = buf[i]
                if (c <= ' ' || c == '.') {
                    val len = i - lastWordStart
                    if (len > 0) {
                        processWord(buf, lastWordStart, len, wordCount++)
                        lastWordStart = i + 1
                        i++
                    }
                }
                i++
            }
            if (lastWordStart < buf.size) {
                processWord(buf, lastWordStart, buf.size - lastWordStart, wordCount++)
            }
            if (backup != null && wordCount > maxWordCount) {
                tok
            } else {
                tok.copy(term = buf.concatToString())
            }
        }
    }

    private fun processWord(buffer: CharArray, offset: Int, length: Int, wordCount: Int) {
        if (length < 1) return
        if (onlyFirstWord && wordCount > 0) {
            for (i in 0 until length) {
                buffer[offset + i] = buffer[offset + i].lowercaseChar()
            }
            return
        }
        val word = buffer.concatToString(offset, offset + length)
        if (keepSet != null && word in keepSet) {
            if (wordCount == 0 && forceFirstLetter) {
                buffer[offset] = buffer[offset].uppercaseChar()
            }
            return
        }
        if (length < minWordLength) return
        if (prefixes != null) {
            for (prefix in prefixes) {
                if (length >= prefix.length && word.startsWith(prefix)) {
                    return
                }
            }
        }
        buffer[offset] = buffer[offset].uppercaseChar()
        for (i in 1 until length) {
            buffer[offset + i] = buffer[offset + i].lowercaseChar()
        }
    }

    public companion object {
        /** Default unlimited maximum word count per token (`Int.MAX_VALUE`). */
        public const val DEFAULT_MAX_WORD_COUNT: Int = Int.MAX_VALUE

        /** Default unlimited maximum token character length (`Int.MAX_VALUE`). */
        public const val DEFAULT_MAX_TOKEN_LENGTH: Int = Int.MAX_VALUE
    }
}

/**
 * Emits tokens captured by regular expression capture groups across one or more [patterns]
 * (optionally preserving the original token), matching Lucene's
 * `PatternCaptureGroupTokenFilter`.
 */
public class PatternCaptureGroupTokenFilter(
    public val preserveOriginal: Boolean,
    private val patterns: List<Regex>,
) : TokenFilter {
    /** Creates a [PatternCaptureGroupTokenFilter] from vararg [patterns]. */
    public constructor(preserveOriginal: Boolean, vararg patterns: Regex) :
        this(preserveOriginal, patterns.toList())

    private data class CaptureSpan(val start: Int, val end: Int, val text: String)

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size * 2)
        for (tok in tokens) {
            val captures = extractOrderedCaptures(tok.term)
            if (preserveOriginal) {
                out.add(tok)
                for (cap in captures) {
                    out.add(tok.copy(term = cap))
                }
            } else if (captures.isEmpty()) {
                out.add(tok)
            } else {
                for (cap in captures) {
                    out.add(tok.copy(term = cap))
                }
            }
        }
        return out
    }

    private fun extractOrderedCaptures(term: String): List<String> {
        if (patterns.isEmpty()) return emptyList()
        val perPattern = patterns.map { pattern ->
            val spans = ArrayList<CaptureSpan>()
            for (match in pattern.findAll(term)) {
                var searchFrom = match.range.first
                for (g in 1 until match.groups.size) {
                    val grp = match.groups[g] ?: continue
                    val v = grp.value
                    val s = if (v.isEmpty()) {
                        searchFrom
                    } else {
                        val found = term.indexOf(v, startIndex = searchFrom)
                        if (found in match.range) found else term.indexOf(v, startIndex = match.range.first)
                    }
                    val e = s + v.length
                    if (s >= searchFrom && e <= match.range.last + 1) {
                        searchFrom = e
                    }
                    if (s == e || (preserveOriginal && s == 0 && e == term.length)) {
                        continue
                    }
                    spans.add(CaptureSpan(s, e, v))
                }
            }
            spans
        }

        val indices = IntArray(perPattern.size)
        val ordered = ArrayList<String>()
        while (true) {
            var bestPattern = -1
            var minOffset = Int.MAX_VALUE
            for (p in perPattern.indices) {
                val idx = indices[p]
                val list = perPattern[p]
                if (idx < list.size && list[idx].start < minOffset) {
                    minOffset = list[idx].start
                    bestPattern = p
                }
            }
            if (bestPattern == -1) break
            val chosen = perPattern[bestPattern][indices[bestPattern]++]
            ordered.add(chosen.text)
        }
        return ordered
    }
}

/**
 * Minimal English plural stemmer implementing Harman's S-stemmer (`EnglishMinimalStemmer`),
 * matching Lucene's `EnglishMinimalStemFilter`.
 */
public object EnglishMinimalStemFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { tok ->
        val stemmed = stem(tok.term)
        if (stemmed == tok.term) tok else tok.copy(term = stemmed)
    }

    private fun stem(term: String): String {
        val len = term.length
        if (len < 3 || term[len - 1] != 's') return term
        return when (term[len - 2]) {
            'u', 's' -> term
            'e' -> {
                if (len > 3 && term[len - 3] == 'i' && term[len - 4] != 'a' && term[len - 4] != 'e') {
                    "${term.substring(0, len - 3)}y"
                } else if (term[len - 3] == 'i' || term[len - 3] == 'a' || term[len - 3] == 'o' || term[len - 3] == 'e') {
                    term
                } else {
                    term.substring(0, len - 1)
                }
            }
            else -> term.substring(0, len - 1)
        }
    }
}

/**
 * Replaces matching tokens with explicit stem mappings from [overrides] or [StemmerOverrideMap] and
 * protects matched tokens from downstream stemming when wrapped around [fallback] (matching Lucene's
 * `StemmerOverrideFilter` setting `KeywordAttribute`), or passes unmatched tokens through [fallback]
 * when provided.
 */
public class StemmerOverrideFilter(
    overrides: Map<String, String>,
    private val fallback: TokenFilter? = null,
    public val ignoreCase: Boolean = false,
) : TokenFilter {
    private val dictionary: StemmerOverrideMap = Builder(ignoreCase).apply {
        for ((k, v) in overrides) add(k, v)
    }.build()

    /** Constructs a [StemmerOverrideFilter] backed by a pre-built [overrideMap]. */
    public constructor(
        overrideMap: StemmerOverrideMap,
        fallback: TokenFilter? = null,
    ) : this(emptyMap(), fallback, overrideMap.ignoreCase) {
        explicitOverrideMap = overrideMap
    }

    private var explicitOverrideMap: StemmerOverrideMap? = null

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val activeMap = explicitOverrideMap ?: dictionary
        val out = ArrayList<Token>(tokens.size)
        for (tok in tokens) {
            val mapped = activeMap.get(tok.term)
            if (mapped != null) {
                out.add(tok.copy(term = mapped))
            } else if (fallback != null) {
                out.addAll(fallback.filter(listOf(tok)))
            } else {
                out.add(tok)
            }
        }
        return out
    }

    /**
     * Read-only lookup table mapping surface terms to replacement stems for [StemmerOverrideFilter],
     * matching Apache Lucene's `StemmerOverrideFilter.StemmerOverrideMap`.
     */
    public class StemmerOverrideMap internal constructor(
        private val entries: Map<String, String>,
        public val ignoreCase: Boolean,
    ) {
        /** Returns the replacement stem for [word], or `null` if absent. */
        public fun get(word: CharSequence): String? {
            val key = if (ignoreCase) word.toString().lowercase() else word.toString()
            return entries[key]
        }

        /** Returns the replacement stem for `buffer[0 until bufferLen]`, or `null` if absent. */
        public fun get(buffer: CharArray, bufferLen: Int): String? =
            get(buffer.concatToString(0, bufferLen))
    }

    /**
     * Builder assembling a [StemmerOverrideMap] from `(input, output)` rules, matching Apache Lucene's
     * `StemmerOverrideFilter.Builder`.
     */
    public class Builder(
        public val ignoreCase: Boolean = false,
    ) {
        private val entries = LinkedHashMap<String, String>()

        /**
         * Adds an override rule mapping [input] to [output]. Returns `false` if [input] was already
         * present, `true` otherwise.
         */
        public fun add(input: CharSequence, output: CharSequence): Boolean {
            val key = if (ignoreCase) input.toString().lowercase() else input.toString()
            if (key in entries) return false
            entries[key] = output.toString()
            return true
        }

        /** Compiles added rules into a read-only [StemmerOverrideMap]. */
        public fun build(): StemmerOverrideMap = StemmerOverrideMap(entries.toMap(), ignoreCase)
    }
}
