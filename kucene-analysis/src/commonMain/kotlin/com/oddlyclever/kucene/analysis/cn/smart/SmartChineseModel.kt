package com.oddlyclever.kucene.analysis.cn.smart

/**
 * Character classification constants used by the Smart Chinese HHMM word segmenter, matching
 * Apache Lucene's `org.apache.lucene.analysis.cn.smart.CharType`.
 */
public object SmartCharType {
    /** Punctuation characters. */
    public const val DELIMITER: Int = 0

    /** Basic Latin ASCII letters. */
    public const val LETTER: Int = 1

    /** Basic Latin ASCII digits. */
    public const val DIGIT: Int = 2

    /** Han ideographs (`0x4E00..0x9FA5`). */
    public const val HANZI: Int = 3

    /** Space-like characters (` `, `\t`, `\r`, `\n`, `　`). */
    public const val SPACE_LIKE: Int = 4

    /** Full-width Latin letters (`0xFF21..0xFF3A`, `0xFF41..0xFF5A`). */
    public const val FULLWIDTH_LETTER: Int = 5

    /** Full-width digits (`0xFF10..0xFF19`). */
    public const val FULLWIDTH_DIGIT: Int = 6

    /** Unrecognized BMP characters. */
    public const val OTHER: Int = 7

    /** UTF-16 surrogate code units. */
    public const val SURROGATE: Int = 8
}

/**
 * Token type constants produced inside the Smart Chinese segmentation lattice, matching Apache
 * Lucene's `org.apache.lucene.analysis.cn.smart.WordType`.
 */
public object SmartWordType {
    /** Artificial start-of-sentence node. */
    public const val SENTENCE_BEGIN: Int = 0

    /** Artificial end-of-sentence node. */
    public const val SENTENCE_END: Int = 1

    /** Chinese lexicon or unigram character token. */
    public const val CHINESE_WORD: Int = 2

    /** Half-width ASCII letter sequence or unrecognized symbol. */
    public const val STRING: Int = 3

    /** Half-width ASCII numeric sequence. */
    public const val NUMBER: Int = 4

    /** Punctuation delimiter token. */
    public const val DELIMITER: Int = 5

    /** Full-width letter sequence. */
    public const val FULLWIDTH_STRING: Int = 6

    /** Full-width digit sequence. */
    public const val FULLWIDTH_NUMBER: Int = 7
}

/**
 * Utility constants and array/character helpers for Smart Chinese HHMM segmentation, matching
 * Apache Lucene's `org.apache.lucene.analysis.cn.smart.Utility`.
 */
public object SmartChineseUtility {
    /** Sentinel surface key used to score unknown ASCII/symbol strings in dictionaries. */
    public val STRING_CHAR_ARRAY: CharArray = "未##串".toCharArray()

    /** Sentinel surface key used to score numeric spans in dictionaries. */
    public val NUMBER_CHAR_ARRAY: CharArray = "未##数".toCharArray()

    /** Artificial start-of-sentence key (`BOS`). */
    public val START_CHAR_ARRAY: CharArray = "始##始".toCharArray()

    /** Artificial end-of-sentence key (`EOS`). */
    public val END_CHAR_ARRAY: CharArray = "末##末".toCharArray()

    /** Canonical punctuation replacement emitted by [SmartSegTokenFilter]. */
    public val COMMON_DELIMITER: CharArray = charArrayOf(',')

    /** Space-like characters skipped inside segmentation sentences. */
    public const val SPACES: String = " 　\t\r\n"

    /** Maximum corpus frequency constant used in bigram smoothing. */
    public const val MAX_FREQUENCE: Int = 2079997 + 80000

    /**
     * Compares [larray] starting at [lstartIndex] with [rarray] starting at [rstartIndex], returning
     * `0` if equal, `1` if `larray > rarray`, or `-1` if `larray < rarray`.
     */
    public fun compareArray(
        larray: CharArray?,
        lstartIndex: Int,
        rarray: CharArray?,
        rstartIndex: Int,
    ): Int {
        if (larray == null) {
            return if (rarray == null || rstartIndex >= rarray.size) 0 else -1
        }
        if (rarray == null) {
            return if (lstartIndex >= larray.size) 0 else 1
        }
        var li = lstartIndex
        var ri = rstartIndex
        while (li < larray.size && ri < rarray.size && larray[li] == rarray[ri]) {
            li++
            ri++
        }
        return if (li == larray.size) {
            if (ri == rarray.size) 0 else -1
        } else {
            if (ri == rarray.size) 1 else if (larray[li] > rarray[ri]) 1 else -1
        }
    }

    /**
     * Compares [shortArray] from [shortIndex] against [longArray] from [longIndex], returning `0`
     * whenever [shortArray] is a prefix of [longArray] and otherwise acting like [compareArray].
     */
    public fun compareArrayByPrefix(
        shortArray: CharArray?,
        shortIndex: Int,
        longArray: CharArray?,
        longIndex: Int,
    ): Int {
        if (shortArray == null) return 0
        if (longArray == null) return if (shortIndex < shortArray.size) 1 else 0
        var si = shortIndex
        var li = longIndex
        while (si < shortArray.size && li < longArray.size && shortArray[si] == longArray[li]) {
            si++
            li++
        }
        if (si == shortArray.size) return 0
        if (li == longArray.size) return 1
        return if (shortArray[si] > longArray[li]) 1 else -1
    }

    /** Returns the [SmartCharType] constant for UTF-16 code unit [ch]. */
    public fun getCharType(ch: Char): Int {
        if (ch.isSurrogate()) return SmartCharType.SURROGATE
        val code = ch.code
        if (code in 0x4E00..0x9FA5) return SmartCharType.HANZI
        if (code in 0x0041..0x005A || code in 0x0061..0x007A) return SmartCharType.LETTER
        if (code in 0x0030..0x0039) return SmartCharType.DIGIT
        if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n' || ch == '　') {
            return SmartCharType.SPACE_LIKE
        }
        if (code in 0x0021..0x00BB || code in 0x2010..0x2642 || code in 0x3001..0x301E) {
            return SmartCharType.DELIMITER
        }
        if (code in 0xFF21..0xFF3A || code in 0xFF41..0xFF5A) return SmartCharType.FULLWIDTH_LETTER
        if (code in 0xFF10..0xFF19) return SmartCharType.FULLWIDTH_DIGIT
        if (code in 0xFE30..0xFF63) return SmartCharType.DELIMITER
        return SmartCharType.OTHER
    }
}

/**
 * Graph vertex token used inside [SmartSegGraph] and [SmartBiSegGraph], matching Apache Lucene's
 * `org.apache.lucene.analysis.cn.smart.hhmm.SegToken`.
 */
public class SmartSegToken(
    public var charArray: CharArray,
    public var startOffset: Int,
    public var endOffset: Int,
    public val wordType: Int,
    public var weight: Int,
    public var index: Int = 0,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SmartSegToken) return false
        return charArray.contentEquals(other.charArray) &&
            startOffset == other.startOffset &&
            endOffset == other.endOffset &&
            wordType == other.wordType &&
            weight == other.weight &&
            index == other.index
    }

    override fun hashCode(): Int {
        var result = charArray.contentHashCode()
        result = 31 * result + startOffset
        result = 31 * result + endOffset
        result = 31 * result + wordType
        result = 31 * result + weight
        result = 31 * result + index
        return result
    }
}

/**
 * Weighted bigram edge connecting [from] -> [to] in [SmartBiSegGraph], matching Apache Lucene's
 * `org.apache.lucene.analysis.cn.smart.hhmm.SegTokenPair`.
 */
public class SmartSegTokenPair(
    public val charArray: CharArray,
    public val from: Int,
    public val to: Int,
    public var weight: Double,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SmartSegTokenPair) return false
        return charArray.contentEquals(other.charArray) &&
            from == other.from &&
            to == other.to &&
            weight == other.weight
    }

    override fun hashCode(): Int {
        var result = charArray.contentHashCode()
        result = 31 * result + from
        result = 31 * result + to
        result = 31 * result + weight.hashCode()
        return result
    }
}

/**
 * Lattice of candidate tokens indexed by start offset within a sentence, matching Apache Lucene's
 * `org.apache.lucene.analysis.cn.smart.hhmm.SegGraph`.
 */
public class SmartSegGraph {
    private val tokenListTable = HashMap<Int, ArrayList<SmartSegToken>>()
    private var maxStart: Int = -1

    /** Returns `true` if one or more tokens start at offset [s]. */
    public fun isStartExist(s: Int): Boolean = tokenListTable.containsKey(s)

    /** Returns the list of candidate tokens starting at offset [s], or `null` if none exist. */
    public fun getStartList(s: Int): List<SmartSegToken>? = tokenListTable[s]

    /** Returns the highest start offset recorded in this graph, or `-1` if empty. */
    public fun getMaxStart(): Int = maxStart

    /** Assigns sequential [SmartSegToken.index] values ordered by start offset and returns them. */
    public fun makeIndex(): List<SmartSegToken> {
        val result = ArrayList<SmartSegToken>()
        var s = -1
        var count = 0
        val size = tokenListTable.size
        var index = 0
        while (count < size) {
            val list = tokenListTable[s]
            if (list != null) {
                for (st in list) {
                    st.index = index++
                    result.add(st)
                }
                count++
            }
            s++
        }
        return result
    }

    /** Inserts [token] into the start-offset bucket [SmartSegToken.startOffset]. */
    public fun addToken(token: SmartSegToken) {
        val s = token.startOffset
        val list = tokenListTable.getOrPut(s) { ArrayList() }
        list.add(token)
        if (s > maxStart) {
            maxStart = s
        }
    }

    /** Returns all candidate tokens ordered by start offset without renumbering indices. */
    public fun toTokenList(): List<SmartSegToken> {
        val result = ArrayList<SmartSegToken>()
        var s = -1
        var count = 0
        val size = tokenListTable.size
        while (count < size) {
            val list = tokenListTable[s]
            if (list != null) {
                result.addAll(list)
                count++
            }
            s++
        }
        return result
    }
}

/**
 * Unigram lexicon interface providing frequency and prefix lookup for [HHMMSegmenter], matching
 * Apache Lucene's `WordDictionary` operations.
 */
public interface SmartWordDictionary {
    /** Returns the unigram corpus frequency of [charArray], or `0` if not present. */
    public fun getFrequency(charArray: CharArray): Int

    /**
     * Returns the first dictionary index `>= knownStart` within the first-character bucket whose
     * entry begins with prefix [charArray], or `-1` if no match exists.
     */
    public fun getPrefixMatch(charArray: CharArray, knownStart: Int = 0): Int

    /** Returns `true` if the entry at [index] within [charArray]`[0]`'s bucket equals [charArray]. */
    public fun isEqual(charArray: CharArray, index: Int): Boolean
}

/**
 * Pure Kotlin Multiplatform in-memory [SmartWordDictionary] sorted per initial character for binary/linear
 * prefix probing.
 */
public class InMemorySmartWordDictionary private constructor(
    private val buckets: Map<Char, List<Pair<CharArray, Int>>>,
    private val exactFrequencies: Map<String, Int>,
) : SmartWordDictionary {
    override fun getFrequency(charArray: CharArray): Int =
        exactFrequencies[charArray.concatToString()] ?: 0

    override fun getPrefixMatch(charArray: CharArray, knownStart: Int): Int {
        if (charArray.isEmpty() || knownStart < 0) return -1
        val bucket = buckets[charArray[0]] ?: return -1
        if (knownStart >= bucket.size) return -1
        for (i in knownStart until bucket.size) {
            val cmp = SmartChineseUtility.compareArrayByPrefix(charArray, 0, bucket[i].first, 0)
            if (cmp == 0) return i
            if (cmp < 0) return -1
        }
        return -1
    }

    override fun isEqual(charArray: CharArray, index: Int): Boolean {
        if (charArray.isEmpty() || index < 0) return false
        val bucket = buckets[charArray[0]] ?: return false
        if (index >= bucket.size) return false
        return SmartChineseUtility.compareArray(charArray, 0, bucket[index].first, 0) == 0
    }

    /** Fluent builder for [InMemorySmartWordDictionary]. */
    public class Builder {
        private val rawEntries = HashMap<String, Int>()

        /** Adds [word] with its corpus [frequency], keeping the maximum frequency if repeated. */
        public fun add(word: String, frequency: Int): Builder = apply {
            require(word.isNotEmpty()) { "word must not be empty" }
            val prev = rawEntries[word] ?: 0
            if (frequency >= prev) {
                rawEntries[word] = frequency
            }
        }

        /** Builds an immutable [InMemorySmartWordDictionary]. */
        public fun build(): InMemorySmartWordDictionary {
            val grouped = HashMap<Char, MutableList<Pair<CharArray, Int>>>()
            for ((word, freq) in rawEntries) {
                grouped.getOrPut(word[0]) { ArrayList() }.add(word.toCharArray() to freq)
            }
            val sortedBuckets = HashMap<Char, List<Pair<CharArray, Int>>>(grouped.size)
            for ((ch, list) in grouped) {
                list.sortWith { a, b -> SmartChineseUtility.compareArray(a.first, 0, b.first, 0) }
                sortedBuckets[ch] = list
            }
            return InMemorySmartWordDictionary(sortedBuckets, rawEntries.toMap())
        }
    }
}

/**
 * Bigram lexicon interface providing word-pair frequency lookup for [SmartBiSegGraph], matching
 * Apache Lucene's `BigramDictionary` operations.
 */
public interface SmartBigramDictionary {
    /** Returns the corpus frequency for the `'@'`-joined bigram [carray], or `0` if absent. */
    public fun getFrequency(carray: CharArray): Int

    public companion object {
        /** Separator character (`'@'`) placed between consecutive tokens in bigram lookup keys. */
        public const val WORD_SEGMENT_CHAR: Char = '@'
    }
}

/**
 * Pure Kotlin Multiplatform in-memory [SmartBigramDictionary].
 */
public class InMemorySmartBigramDictionary private constructor(
    private val frequencies: Map<String, Int>,
) : SmartBigramDictionary {
    override fun getFrequency(carray: CharArray): Int =
        frequencies[carray.concatToString()] ?: 0

    /** Fluent builder for [InMemorySmartBigramDictionary]. */
    public class Builder {
        private val map = HashMap<String, Int>()

        /** Registers bigram `firstWord@secondWord` with corpus [frequency]. */
        public fun add(firstWord: String, secondWord: String, frequency: Int): Builder = apply {
            val key = buildString(firstWord.length + secondWord.length + 1) {
                append(firstWord)
                append(SmartBigramDictionary.WORD_SEGMENT_CHAR)
                append(secondWord)
            }
            map[key] = frequency
        }

        /** Builds an immutable [InMemorySmartBigramDictionary]. */
        public fun build(): InMemorySmartBigramDictionary = InMemorySmartBigramDictionary(map.toMap())
    }
}
