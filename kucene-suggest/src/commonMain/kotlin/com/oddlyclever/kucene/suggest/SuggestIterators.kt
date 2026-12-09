package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.lowercaseLikeLucene
import kotlin.random.Random

/**
 * Iterates over [SuggestEntry] items yielding suggestion weights, optional payloads, and optional
 * context labels, matching Apache Lucene's `org.apache.lucene.search.suggest.InputIterator`.
 */
public interface InputIterator : Iterable<SuggestEntry> {
    /** `true` if any item in this iterator carries a payload. */
    public val hasPayloads: Boolean

    /** `true` if any item in this iterator carries at least one context label. */
    public val hasContexts: Boolean

    /** Advances to the next [SuggestEntry], or returns `null` when exhausted. */
    public fun next(): SuggestEntry?

    /** Returns the weight of the most recently yielded entry, or `0L` before the first [next]. */
    public fun weight(): Long = 0L

    /** Returns the payload of the most recently yielded entry, or `null` if absent. */
    public fun payload(): ByteArray? = null

    /** Returns the contexts of the most recently yielded entry, or an empty set if none. */
    public fun contexts(): Set<String> = emptySet()

    public companion object {
        /** Empty [InputIterator] yielding zero entries. */
        public val EMPTY: InputIterator = object : InputIterator {
            override val hasPayloads: Boolean = false
            override val hasContexts: Boolean = false
            override fun next(): SuggestEntry? = null
            override fun iterator(): Iterator<SuggestEntry> = emptyList<SuggestEntry>().iterator()
        }
    }
}

/**
 * Buffers all incoming [SuggestEntry] items into memory so callers can inspect [hasPayloads],
 * [hasContexts], iterate repeatedly via [next] / [reset], or consume as an [Iterable].
 *
 * Mirrors Apache Lucene's `BufferedInputIterator`.
 */
public open class BufferedInputIterator(
    entries: Iterable<SuggestEntry>,
) : InputIterator {
    protected val buffered: MutableList<SuggestEntry> = entries.toMutableList()
    private var cursor: Int = -1

    /** Number of buffered entries. */
    public val size: Int
        get() = buffered.size

    /** `true` if any buffered entry carries a non-null payload. */
    override val hasPayloads: Boolean = buffered.any { it.payload != null }

    /** `true` if any buffered entry carries at least one context label. */
    override val hasContexts: Boolean = buffered.any { it.contexts.isNotEmpty() }

    /** Advances to the next [SuggestEntry], or returns `null` when exhausted. */
    override fun next(): SuggestEntry? {
        cursor++
        return if (cursor < buffered.size) buffered[cursor] else null
    }

    override fun weight(): Long = currentEntry()?.weight ?: 0L

    override fun payload(): ByteArray? = currentEntry()?.payload

    override fun contexts(): Set<String> = currentEntry()?.contexts ?: emptySet()

    private fun currentEntry(): SuggestEntry? =
        if (cursor in buffered.indices) buffered[cursor] else null

    /** Resets the [next] cursor back before the first entry. */
    public fun reset() {
        cursor = -1
    }

    override fun iterator(): Iterator<SuggestEntry> = buffered.iterator()
}

/**
 * Buffers all incoming [SuggestEntry] items and sorts them according to [comparator], mirroring
 * Apache Lucene's `SortedInputIterator`.
 *
 * By default ([DEFAULT_COMPARATOR]), entries are sorted in UTF-8 unsigned byte order by
 * [SuggestEntry.term], breaking ties by [SuggestEntry.weight] ascending.
 */
public class SortedInputIterator(
    entries: Iterable<SuggestEntry>,
    comparator: Comparator<SuggestEntry> = DEFAULT_COMPARATOR,
) : BufferedInputIterator(entries) {
    init {
        buffered.sortWith(comparator)
    }

    public companion object {
        /** Default comparator ordering by UTF-8 unsigned bytes, then weight ascending. */
        public val DEFAULT_COMPARATOR: Comparator<SuggestEntry> = Comparator { a, b ->
            val cmp = compareUtf8Unsigned(a.term.encodeToByteArray(), b.term.encodeToByteArray())
            if (cmp != 0) cmp else a.weight.compareTo(b.weight)
        }

        private fun compareUtf8Unsigned(a: ByteArray, b: ByteArray): Int {
            val minLen = minOf(a.size, b.size)
            for (i in 0 until minLen) {
                val ai = a[i].toInt() and 0xFF
                val bi = b[i].toInt() and 0xFF
                if (ai != bi) return ai - bi
            }
            return a.size - b.size
        }
    }
}

/**
 * Buffers all incoming [SuggestEntry] items and visits them in randomized order, mirroring Apache
 * Lucene's `UnsortedInputIterator`.
 */
public class UnsortedInputIterator(
    entries: Iterable<SuggestEntry>,
    random: Random = Random.Default,
) : BufferedInputIterator(entries) {
    init {
        // Fisher-Yates shuffle matching Lucene's order permutation.
        for (i in buffered.size - 1 downTo 1) {
            val j = random.nextInt(i + 1)
            if (i != j) {
                val tmp = buffered[i]
                buffered[i] = buffered[j]
                buffered[j] = tmp
            }
        }
    }
}

/**
 * Query-time stopword filter for autocomplete queries, mirroring Apache Lucene's
 * `SuggestStopFilter`.
 *
 * Unlike a standard `StopFilter`, the final token is preserved when it is not followed by any
 * trailing separator characters (`lastToken.endOffset >= inputLength`) so partial queries such as
 * `"find the"` retain `"the"`, whereas `"find the "` or `"find the popsicle"` drops `"the"`.
 * Original [Token.position] values are preserved for retained tokens.
 */
public class SuggestStopFilter(
    public val stopWords: Set<String>,
    public val ignoreCase: Boolean = false,
) {
    private val normalizedStopWords: Set<String> = if (ignoreCase) {
        stopWords.mapTo(HashSet(stopWords.size)) { lowercaseLikeLucene(it) }
    } else {
        stopWords
    }

    private fun isStopWord(term: String): Boolean {
        val probe = if (ignoreCase) lowercaseLikeLucene(term) else term
        return probe in normalizedStopWords
    }

    /**
     * Filters [tokens] obtained from an input text of total length [inputLength].
     */
    public fun filter(tokens: List<Token>, inputLength: Int): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size)
        val lastIdx = tokens.lastIndex
        for (i in tokens.indices) {
            val tok = tokens[i]
            if (!isStopWord(tok.term)) {
                out.add(tok)
            } else if (i == lastIdx && inputLength <= tok.endOffset) {
                out.add(tok)
            }
        }
        return out
    }
}

/**
 * Convenience [Analyzer] wrapping [delegate] with [SuggestStopFilter], passing the full query text
 * length so trailing partial stopwords without a trailing separator are preserved.
 */
public class SuggestStopAnalyzer(
    public val delegate: Analyzer,
    public val stopWords: Set<String>,
    public val ignoreCase: Boolean = false,
) : Analyzer {
    private val filter = SuggestStopFilter(stopWords, ignoreCase)

    override fun tokenize(fieldName: String, text: String): List<Token> =
        filter.filter(delegate.tokenize(fieldName, text), text.length)
}

/**
 * Factory configuring and creating [SuggestStopFilter] and [SuggestStopAnalyzer] instances from
 * parameter maps (`words`, `format`, `ignoreCase`), mirroring Apache Lucene's
 * `org.apache.lucene.search.suggest.analyzing.SuggestStopFilterFactory`.
 */
public class SuggestStopFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    private val stopWordFiles: String?
    private val format: String?
    private val ignoreCase: Boolean
    private var stopWords: Set<String>

    init {
        val remaining = args.toMutableMap()
        stopWordFiles = remaining.remove("words")
        val explicitFormat = remaining.remove("format")
        format = explicitFormat ?: if (stopWordFiles == null) null else FORMAT_WORDSET
        ignoreCase = when (val rawIgnoreCase = remaining.remove("ignoreCase")) {
            null -> false
            "true" -> true
            "false" -> false
            else -> throw IllegalArgumentException("Invalid boolean 'ignoreCase': $rawIgnoreCase")
        }
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
        if (stopWordFiles == null && format != null) {
            throw IllegalArgumentException(
                "'format' can not be specified w/o an explicit 'words' file: $format",
            )
        }
        stopWords = if (stopWordFiles == null) ENGLISH_STOP_WORDS else emptySet()
    }

    /** Loads stop words from [wordsContent] (resolved via caller-supplied resource text) or a [wordLoader] by path. */
    public fun inform(wordLoader: (String) -> String) {
        if (stopWordFiles != null) {
            val loaded = LinkedHashSet<String>()
            for (path in stopWordFiles.split(',')) {
                val trimmed = path.trim()
                if (trimmed.isEmpty()) continue
                val content = wordLoader(trimmed)
                when {
                    FORMAT_WORDSET.equals(format, ignoreCase = true) ->
                        parseWordSet(content, ignoreCase, loaded)
                    FORMAT_SNOWBALL.equals(format, ignoreCase = true) ->
                        parseSnowballWordSet(content, ignoreCase, loaded)
                    else -> throw IllegalArgumentException(
                        "Unknown 'format' specified for 'words' file: $format",
                    )
                }
            }
            stopWords = loaded
        } else {
            if (format != null) {
                throw IllegalArgumentException(
                    "'format' can not be specified w/o an explicit 'words' file: $format",
                )
            }
            stopWords = ENGLISH_STOP_WORDS
        }
    }

    /** Returns `true` if stop-word matching is case-insensitive. */
    public fun isIgnoreCase(): Boolean = ignoreCase

    /** Returns the configured stop-word set. */
    public fun getStopWords(): Set<String> = stopWords

    /** Creates a [SuggestStopFilter] configured with [getStopWords] and [isIgnoreCase]. */
    public fun create(): SuggestStopFilter = SuggestStopFilter(stopWords, ignoreCase)

    /** Creates a [SuggestStopAnalyzer] wrapping [delegate] with [create]. */
    public fun create(delegate: Analyzer): SuggestStopAnalyzer =
        SuggestStopAnalyzer(delegate, stopWords, ignoreCase)

    public companion object {
        /** SPI name matching Lucene's `SuggestStopFilterFactory.NAME`. */
        public const val NAME: String = "suggestStop"

        /** Line-oriented stop-word format with `#` full-line comments. */
        public const val FORMAT_WORDSET: String = "wordset"

        /** Snowball stop-word format allowing multiple words per line and `|` comments. */
        public const val FORMAT_SNOWBALL: String = "snowball"

        /** Default English stop-word set matching Apache Lucene's `EnglishAnalyzer.ENGLISH_STOP_WORDS_SET`. */
        public val ENGLISH_STOP_WORDS: Set<String> = setOf(
            "a", "an", "and", "are", "as", "at", "be", "but", "by",
            "for", "if", "in", "into", "is", "it", "no", "not", "of",
            "on", "or", "such", "that", "the", "their", "then", "there",
            "these", "they", "this", "to", "was", "will", "with",
        )

        private fun parseWordSet(content: String, ignoreCase: Boolean, out: MutableSet<String>) {
            for (line in content.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith('#')) continue
                out.add(if (ignoreCase) lowercaseLikeLucene(trimmed) else trimmed)
            }
        }

        private fun parseSnowballWordSet(content: String, ignoreCase: Boolean, out: MutableSet<String>) {
            for (line in content.lineSequence()) {
                val commentIdx = line.indexOf('|')
                val body = if (commentIdx >= 0) line.substring(0, commentIdx) else line
                for (part in body.trim().split(WHITESPACE_REGEX)) {
                    if (part.isEmpty()) continue
                    out.add(if (ignoreCase) lowercaseLikeLucene(part) else part)
                }
            }
        }

        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}
