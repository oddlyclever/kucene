package com.oddlyclever.kucene.analysis.hunspell

import com.oddlyclever.kucene.analysis.Hunspell
import com.oddlyclever.kucene.analysis.HunspellAffixedWord
import com.oddlyclever.kucene.analysis.HunspellDictEntry
import com.oddlyclever.kucene.analysis.HunspellDictionary
import com.oddlyclever.kucene.analysis.HunspellEntrySuggestion
import com.oddlyclever.kucene.analysis.HunspellFragmentChecker
import com.oddlyclever.kucene.analysis.HunspellStemFilter
import com.oddlyclever.kucene.analysis.HunspellSuggester
import com.oddlyclever.kucene.analysis.HunspellSuggestionTimeoutException
import com.oddlyclever.kucene.analysis.HunspellTimeoutPolicy
import com.oddlyclever.kucene.analysis.HunspellWordCase
import com.oddlyclever.kucene.analysis.HunspellWordFormGenerator
import com.oddlyclever.kucene.analysis.TokenFilter
import com.oddlyclever.kucene.analysis.TokenFilterFactory
import com.oddlyclever.kucene.store.ResourceLoader
import com.oddlyclever.kucene.store.ResourceLoaderAware

/** Alias for [HunspellDictionary] matching `org.apache.lucene.analysis.hunspell.Dictionary`. */
public typealias Dictionary = HunspellDictionary

/** Alias for [HunspellDictEntry] matching `org.apache.lucene.analysis.hunspell.DictEntry`. */
public typealias DictEntry = HunspellDictEntry

/** Alias for [HunspellWordCase] matching `org.apache.lucene.analysis.hunspell.WordCase`. */
public typealias WordCase = HunspellWordCase

/** Alias for [HunspellAffixedWord] matching `org.apache.lucene.analysis.hunspell.AffixedWord`. */
public typealias AffixedWord = HunspellAffixedWord

/** Alias for [HunspellEntrySuggestion] matching `org.apache.lucene.analysis.hunspell.EntrySuggestion`. */
public typealias EntrySuggestion = HunspellEntrySuggestion

/** Alias for [HunspellFragmentChecker] matching `org.apache.lucene.analysis.hunspell.FragmentChecker`. */
public typealias FragmentChecker = HunspellFragmentChecker

/** Alias for [HunspellSuggester] matching `org.apache.lucene.analysis.hunspell.Suggester`. */
public typealias Suggester = HunspellSuggester

/** Alias for [HunspellSuggestionTimeoutException] matching `org.apache.lucene.analysis.hunspell.SuggestionTimeoutException`. */
public typealias SuggestionTimeoutException = HunspellSuggestionTimeoutException

/** Alias for [HunspellTimeoutPolicy] matching `org.apache.lucene.analysis.hunspell.TimeoutPolicy`. */
public typealias TimeoutPolicy = HunspellTimeoutPolicy

/** Alias for [HunspellWordFormGenerator] matching `org.apache.lucene.analysis.hunspell.WordFormGenerator`. */
public typealias WordFormGenerator = HunspellWordFormGenerator

/**
 * List view of [HunspellDictEntry] records supporting morphological data extraction, matching Apache
 * Lucene's `org.apache.lucene.analysis.hunspell.DictEntries`.
 */
public interface DictEntries : List<HunspellDictEntry> {
    /** Returns the raw whitespace-delimited morphological field string for [entryIndex]. */
    public fun getMorphologicalData(entryIndex: Int): String = this[entryIndex].morphologicalData

    /**
     * Returns all values tagged with [key] (for example `"po:"` or `"st:"`) in
     * [getMorphologicalData], with the [key] prefix stripped.
     */
    public fun getMorphologicalValues(entryIndex: Int, key: String): List<String> {
        val raw = getMorphologicalData(entryIndex)
        if (raw.isBlank()) return emptyList()
        val result = ArrayList<String>()
        for (token in raw.trim().split(WHITESPACE_REGEX)) {
            if (token.startsWith(key)) {
                result.add(token.substring(key.length))
            }
        }
        return result
    }

    /** Concrete list-backed implementation of [DictEntries]. */
    public class ListDictEntries(
        private val delegate: List<HunspellDictEntry>,
    ) : DictEntries, List<HunspellDictEntry> by delegate

    public companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")

        /** Wraps [entries] in a [DictEntries] instance. */
        public fun of(entries: List<HunspellDictEntry>): DictEntries = ListDictEntries(entries)
    }
}

/**
 * Lightweight view of a suggestible dictionary entry used when scanning candidate corrections,
 * matching Apache Lucene's `org.apache.lucene.analysis.hunspell.FlyweightEntry`.
 */
public abstract class FlyweightEntry {
    /** Returns `true` if the canonical dictionary form starts with a title-case/uppercase letter. */
    public abstract fun hasTitleCase(): Boolean

    /** Returns the dictionary root surface form. */
    public abstract fun root(): CharSequence

    /** Returns the lowercased dictionary root form. */
    public abstract fun lowerCaseRoot(): CharSequence

    /** Returns the integer affix/control flag IDs attached to this root entry. */
    public abstract fun forms(): IntArray
}

/**
 * Pre-indexed cache of suggestible dictionary entries grouped by root length, matching Apache
 * Lucene's `org.apache.lucene.analysis.hunspell.SuggestibleEntryCache`.
 */
public class SuggestibleEntryCache private constructor(
    private val bucketsByLength: Map<Int, List<FlyweightEntry>>,
) {
    /** Invokes [processor] for every cached entry whose root length is in `minLength..maxLength`. */
    public fun processSuggestibleWords(
        minLength: Int,
        maxLength: Int,
        processor: (FlyweightEntry) -> Unit,
    ) {
        if (maxLength < minLength) return
        for (len in minLength..maxLength) {
            val entries = bucketsByLength[len] ?: continue
            for (entry in entries) {
                processor(entry)
            }
        }
    }

    private class SimpleFlyweightEntry(
        private val titleCase: Boolean,
        private val rootWord: String,
        private val lowerRoot: String,
        private val flagIds: IntArray,
    ) : FlyweightEntry() {
        override fun hasTitleCase(): Boolean = titleCase

        override fun root(): CharSequence = rootWord

        override fun lowerCaseRoot(): CharSequence = lowerRoot

        override fun forms(): IntArray = flagIds.copyOf()
    }

    public companion object {
        /** Builds a [SuggestibleEntryCache] from all suggestible entries in [dictionary]. */
        public fun buildCache(
            dictionary: HunspellDictionary,
            checkCanceled: () -> Unit = {},
        ): SuggestibleEntryCache {
            val grouped = HashMap<Int, MutableList<FlyweightEntry>>()
            for ((normalizedKey, dictEntries) in dictionary.entries) {
                checkCanceled()
                for (entry in dictEntries) {
                    if (dictionary.hasFlag(entry, dictionary.onlyInCompound)) continue
                    if (dictionary.hasFlag(entry, dictionary.noSuggest)) continue
                    if (dictionary.hasFlag(entry, dictionary.forbiddenWord)) continue
                    val rootSurface = entry.originalWord.ifEmpty { normalizedKey }
                    val wordCase = HunspellWordCase.caseOf(rootSurface)
                    val title = wordCase == HunspellWordCase.TITLE || wordCase == HunspellWordCase.UPPER
                    val item = SimpleFlyweightEntry(
                        titleCase = title,
                        rootWord = rootSurface,
                        lowerRoot = rootSurface.lowercase(),
                        flagIds = entry.flags.sorted().toIntArray(),
                    )
                    grouped.getOrPut(rootSurface.length) { ArrayList() }.add(item)
                }
            }
            return SuggestibleEntryCache(grouped)
        }
    }
}

/**
 * Strategy interface for generating spelling suggestions for a misspelled word against a
 * [Hunspell] instance and [SuggestibleEntryCache], matching Apache Lucene's
 * `org.apache.lucene.analysis.hunspell.DictionarySuggester`.
 */
public fun interface DictionarySuggester {
    /** Produces ordered spelling suggestions for [word] with classified [wordCase]. */
    public fun suggest(
        hunspell: Hunspell,
        cache: SuggestibleEntryCache,
        word: String,
        wordCase: HunspellWordCase,
    ): List<String>
}

/**
 * Character `n`-gram filter rejecting suggestion candidates containing character sequences never
 * observed in known dictionary words, matching Apache Lucene's
 * `org.apache.lucene.analysis.hunspell.NGramFragmentChecker`.
 */
public class NGramFragmentChecker private constructor(
    private val n: Int,
    private val nGramHashes: Set<Int>,
) : HunspellFragmentChecker {
    /**
     * Callback invoked for each observed character n-gram in a dictionary word, matching Apache
     * Lucene's `NGramFragmentChecker.NGramConsumer`.
     */
    public fun interface NGramConsumer {
        /** Processes an n-gram window starting at [start] with hash/end [end]. */
        public fun accept(start: Int, end: Int)
    }

    override fun hasImpossibleFragmentAround(word: CharSequence, start: Int, end: Int): Boolean {
        if (word.length < n) return false
        val firstWindow = maxOf(0, start - n + 1)
        val lastWindow = minOf(word.length - n, end)
        for (i in firstWindow..lastWindow) {
            if (hashWindow(word, i, n) !in nGramHashes) {
                return true
            }
        }
        return false
    }

    public companion object {
        private fun hashWindow(word: CharSequence, start: Int, n: Int): Int {
            var h = 0
            for (i in start until start + n) {
                h = 31 * h + word[i].lowercaseChar().code
            }
            return h
        }

        /** Calls [consumer] with `(start, hash)` for each observed `n`-gram in non-compound [dictionary] words. */
        public fun processNGrams(
            n: Int,
            dictionary: HunspellDictionary,
            checkCanceled: () -> Unit = {},
            consumer: (Int, Int) -> Unit,
        ) {
            require(n > 0) { "n must be positive, got $n" }
            for ((normalizedKey, dictEntries) in dictionary.entries) {
                checkCanceled()
                if (dictEntries.all { dictionary.hasFlag(it, dictionary.onlyInCompound) }) continue
                if (normalizedKey.length < n) continue
                for (i in 0..(normalizedKey.length - n)) {
                    consumer(i, hashWindow(normalizedKey, i, n))
                }
            }
        }

        /** Calls [consumer] with `(start, hash)` for each observed `n`-gram in non-compound [dictionary] words. */
        public fun processNGrams(
            n: Int,
            dictionary: HunspellDictionary,
            consumer: NGramConsumer,
            checkCanceled: () -> Unit = {},
        ) {
            processNGrams(n, dictionary, checkCanceled) { start, hash -> consumer.accept(start, hash) }
        }

        /** Constructs a checker from all non-compound words in [dictionary]. */
        public fun fromAllSimpleWords(
            n: Int,
            dictionary: HunspellDictionary,
            checkCanceled: () -> Unit = {},
        ): NGramFragmentChecker {
            val hashes = HashSet<Int>()
            processNGrams(n, dictionary, checkCanceled) { _, h -> hashes.add(h) }
            return NGramFragmentChecker(n, hashes)
        }

        /** Constructs a checker directly from [words]. */
        public fun fromWords(
            n: Int,
            words: Collection<CharSequence>,
        ): NGramFragmentChecker {
            require(n > 0) { "n must be positive, got $n" }
            val hashes = HashSet<Int>()
            for (word in words) {
                if (word.length < n) continue
                for (i in 0..(word.length - n)) {
                    hashes.add(hashWindow(word, i, n))
                }
            }
            return NGramFragmentChecker(n, hashes)
        }
    }
}

/**
 * Dictionary sorting strategy abstraction used when preparing Hunspell word lists, matching Apache
 * Lucene's `org.apache.lucene.analysis.hunspell.SortingStrategy`.
 */
public abstract class SortingStrategy {
    /** Sorts [entries] deterministically in ascending lexicographical order. */
    public abstract fun sort(entries: List<String>): List<String>

    private class DefaultSortingStrategy(
        @Suppress("unused") val prefix: String?,
    ) : SortingStrategy() {
        override fun sort(entries: List<String>): List<String> = entries.sorted()
    }

    public companion object {
        /** Returns an in-memory sorting strategy. */
        public fun inMemory(): SortingStrategy = DefaultSortingStrategy(null)

        /** Returns a pure-KMP offline-named sorting strategy with [tempPrefix]. */
        public fun offline(tempPrefix: String = "hunspell"): SortingStrategy = DefaultSortingStrategy(tempPrefix)
    }
}

/**
 * Factory creating [HunspellStemFilter] instances from SPI-style parameters, matching Apache
 * Lucene's `org.apache.lucene.analysis.hunspell.HunspellStemFilterFactory`.
 */
public class HunspellStemFilterFactory(
    args: Map<String, String> = emptyMap(),
) : TokenFilterFactory(args), ResourceLoaderAware {
    /** Optional dictionary file/resource name parameter (`"dictionary"`). */
    public val dictionaryName: String? = get("dictionary")

    /** Optional affix file/resource name parameter (`"affix"`). */
    public val affixName: String? = get("affix")

    /** Configured `"ignoreCase"` flag (defaults to `false`). */
    public val ignoreCase: Boolean = getBoolean("ignoreCase", false)

    /** Configured `"longestOnly"` flag (defaults to `false`). */
    public val longestOnly: Boolean = getBoolean("longestOnly", false)

    /** Configured `"dedup"` flag (defaults to `true`). */
    public val dedup: Boolean = getBoolean("dedup", true)

    private var loadedDictionary: HunspellDictionary? = null

    init {
        ensureNoUnknownArgs()
    }

    override fun inform(loader: ResourceLoader) {
        val affFile = affixName
            ?: throw IllegalArgumentException("Configuration Error: missing parameter 'affix'")
        val dicFilesRaw = dictionaryName
            ?: throw IllegalArgumentException("Configuration Error: missing parameter 'dictionary'")
        val affixText = loader.openResource(affFile).decodeToString()
        val dicTexts = splitFileNames(dicFilesRaw).map { file ->
            loader.openResource(file).decodeToString()
        }
        loadedDictionary = HunspellDictionary.fromStrings(
            affix = affixText,
            dictionaries = dicTexts,
            ignoreCase = ignoreCase,
        )
    }

    /** Creates a [HunspellStemFilter] backed by [dictionary]. */
    public fun create(dictionary: HunspellDictionary): HunspellStemFilter =
        HunspellStemFilter(dictionary = dictionary, dedup = dedup, longestOnly = longestOnly)

    override fun create(): TokenFilter {
        val dict = loadedDictionary
            ?: throw IllegalStateException("HunspellStemFilterFactory requires inform(ResourceLoader) before create()")
        return create(dict)
    }

    public companion object {
        /** Factory SPI name (`"hunspellStem"`). */
        public const val NAME: String = "hunspellStem"
    }
}

/**
 * Result wrapper representing spelling suggestions produced for a raw misspelled word, matching
 * Apache Lucene's `org.apache.lucene.analysis.hunspell.Suggestion`.
 */
public open class Suggestion(
    private val raw: String,
    result: List<String>,
) {
    private val resultList: List<String> = result.toList()

    /** Returns the original raw word supplied for spelling suggestion. */
    public fun getRaw(): String = raw

    /** Returns an immutable list of candidate correction strings for [getRaw]. */
    public fun getResult(): List<String> = resultList

    override fun equals(other: Any?): Boolean =
        this === other || (other is Suggestion && raw == other.raw && resultList == other.resultList)

    override fun hashCode(): Int {
        var h = raw.hashCode()
        h = 31 * h + resultList.hashCode()
        return h
    }

    override fun toString(): String = "$raw${resultList}"
}
