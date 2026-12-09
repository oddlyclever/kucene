package com.oddlyclever.kucene.analysis.stempel

import com.oddlyclever.kucene.analysis.StempelDiff
import com.oddlyclever.kucene.analysis.StempelFilter
import com.oddlyclever.kucene.analysis.StempelGener
import com.oddlyclever.kucene.analysis.StempelLift
import com.oddlyclever.kucene.analysis.StempelMultiTrie
import com.oddlyclever.kucene.analysis.StempelMultiTrie2
import com.oddlyclever.kucene.analysis.StempelOptimizer
import com.oddlyclever.kucene.analysis.StempelOptimizer2
import com.oddlyclever.kucene.analysis.StempelReduce
import com.oddlyclever.kucene.analysis.StempelRow
import com.oddlyclever.kucene.analysis.StempelStemmer
import com.oddlyclever.kucene.analysis.StempelTableCompiler
import com.oddlyclever.kucene.analysis.StempelTrie

/** Egothor trie table alias matching `org.egothor.stemmer.Trie`. */
public typealias Trie = StempelTrie

/** Egothor multi-trie table alias matching `org.egothor.stemmer.MultiTrie`. */
public typealias MultiTrie = StempelMultiTrie

/** Egothor multi-trie v2 table alias matching `org.egothor.stemmer.MultiTrie2`. */
public typealias MultiTrie2 = StempelMultiTrie2

/** Egothor trie row alias matching `org.egothor.stemmer.Row`. */
public typealias Row = StempelRow

/** Egothor patch diff builder alias matching `org.egothor.stemmer.Diff`. */
public typealias Diff = StempelDiff

/** Egothor trie reducer alias matching `org.egothor.stemmer.Reduce`. */
public typealias Reduce = StempelReduce

/** Egothor trie optimizer alias matching `org.egothor.stemmer.Optimizer`. */
public typealias Optimizer = StempelOptimizer

/** Egothor trie optimizer v2 alias matching `org.egothor.stemmer.Optimizer2`. */
public typealias Optimizer2 = StempelOptimizer2

/** Egothor common-command lifting pass alias matching `org.egothor.stemmer.Lift`. */
public typealias Lift = StempelLift

/** Egothor redundant-leaf pruning pass alias matching `org.egothor.stemmer.Gener`. */
public typealias Gener = StempelGener

/**
 * Factory creating [StempelFilter] instances from SPI-style parameters, matching Apache Lucene's
 * `org.apache.lucene.analysis.stempel.StempelPolishStemFilterFactory`.
 */
public class StempelPolishStemFilterFactory(
    args: Map<String, String> = emptyMap(),
    private val stemmerTable: StempelTrie? = null,
) {
    init {
        require(args.isEmpty()) { "Unknown parameters: $args" }
    }

    /** Creates a [StempelFilter] backed by the supplied [table]. */
    public fun create(table: StempelTrie): StempelFilter =
        StempelFilter(StempelStemmer(table))

    /** Creates a [StempelFilter] backed by the factory's configured [stemmerTable]. */
    public fun create(): StempelFilter {
        val table = stemmerTable
            ?: throw IllegalStateException("StempelPolishStemFilterFactory requires a compiled StempelTrie table")
        return StempelFilter(StempelStemmer(table))
    }

    public companion object {
        /** Factory SPI name (`"stempelPolishStem"`). */
        public const val NAME: String = "stempelPolishStem"
    }
}

/**
 * Dictionary-table compiler helpers matching Egothor's `org.egothor.stemmer.Compile`.
 */
public object Compile {
    /** Allocates a fresh [Trie] or [MultiTrie2] configured for [forward] vs reverse indexing. */
    public fun allocTrie(forward: Boolean, multi: Boolean): Trie =
        if (multi) MultiTrie2(forward) else Trie(forward)

    /** Compiles whitespace-separated `(stem form1 form2 ...)` [lines] using recipe [method]. */
    public fun compile(method: String, lines: Iterable<String>): Trie =
        StempelTableCompiler.compileTrie(method, lines)

    /** Compiles [lines] using recipe [method] into serialized Stempel binary table bytes. */
    public fun compileToBytes(method: String, lines: Iterable<String>): ByteArray =
        StempelTableCompiler.compile(method, lines)
}

/**
 * Patch-script computation utility matching Egothor's `org.egothor.stemmer.DiffIt`.
 */
public object DiffIt {
    private val WHITESPACE = Regex("\\s+")

    /**
     * Extracts 0-based single-digit cost weight at position [index] inside cost descriptor [mode],
     * defaulting to `1` when missing or non-numeric.
     */
    public fun get(index: Int, mode: String): Int {
        return try {
            mode.substring(index, index + 1).toInt()
        } catch (_: Throwable) {
            1
        }
    }

    /**
     * Generates `(word, patch)` pairs from whitespace-delimited `(stem form1 form2 ...)` [lines]
     * using insertion/deletion/replacement/noop cost weights encoded in [mode].
     */
    public fun diffLines(mode: String, lines: Iterable<String>): List<Pair<String, String>> {
        val diff = StempelDiff(get(0, mode), get(1, mode), get(2, mode), get(3, mode))
        val out = ArrayList<Pair<String, String>>()
        for (rawLine in lines) {
            val trimmed = rawLine.trim().lowercase()
            if (trimmed.isEmpty()) continue
            val tokens = trimmed.split(WHITESPACE)
            if (tokens.size < 2) continue
            val stem = tokens[0]
            for (i in 1 until tokens.size) {
                val word = tokens[i]
                if (word != stem) {
                    out.add(word to diff.exec(word, stem))
                }
            }
        }
        return out
    }
}
