package com.oddlyclever.kucene.analysis

/**
 * Character-filtered text together with its cumulative offset-correction function mapping
 * character indices in [text] back to offsets in the original unfiltered input, matching Apache
 * Lucene's `CharFilter.correctOffset`.
 */
public class FilteredText(
    public val text: String,
    private val offsetCorrector: (Int) -> Int = { it },
) {
    /** Maps [currentOff] in [text] back to its corresponding offset in the original input. */
    public fun correctOffset(currentOff: Int): Int = offsetCorrector(currentOff)
}

/**
 * Pre-tokenization character stream transformation (matching Apache Lucene's `CharFilter`) that
 * rewrites raw input text before tokenization while tracking cumulative offset corrections.
 */
public fun interface CharFilter {
    /** Transforms [input] and returns a [FilteredText] with offset-correction metadata. */
    public fun filter(input: String): FilteredText
}

/**
 * Records monotonically non-decreasing output-to-input offset adjustments for [CharFilter]
 * implementations, matching Apache Lucene's `BaseCharFilter`.
 */
public open class OffsetCorrectionBuilder {
    private var offsets: IntArray? = null
    private var diffs: IntArray? = null
    private var size: Int = 0

    /** Returns the cumulative diff at [currentOff] added to [currentOff]. */
    public open fun correct(currentOff: Int): Int {
        val offs = offsets ?: return currentOff
        val ds = diffs!!
        var index = binarySearch(offs, size, currentOff)
        if (index < -1) {
            index = -2 - index
        }
        val diff = if (index < 0) 0 else ds[index]
        return currentOff + diff
    }

    /** Returns the most recently recorded cumulative diff, or `0` if none has been added. */
    public fun lastCumulativeDiff(): Int {
        val ds = diffs ?: return 0
        return if (size == 0) 0 else ds[size - 1]
    }

    /**
     * Records that at output offset [off] (non-decreasing across successive calls), original input
     * offsets satisfy `inputOff = outputOff + cumulativeDiff`.
     */
    public fun addOffCorrectMap(off: Int, cumulativeDiff: Int) {
        var offs = offsets
        var ds = diffs
        if (offs == null) {
            offs = IntArray(64)
            ds = IntArray(64)
            offsets = offs
            diffs = ds
        } else if (size == offs.size) {
            offs = offs.copyOf(offs.size * 2)
            ds = ds!!.copyOf(ds.size * 2)
            offsets = offs
            diffs = ds
        }
        require(size == 0 || off >= offs[size - 1]) {
            "Offset $off is less than the last recorded offset ${offs[size - 1]}"
        }
        if (size == 0 || off != offs[size - 1]) {
            offs[size] = off
            ds!![size++] = cumulativeDiff
        } else {
            ds!![size - 1] = cumulativeDiff
        }
    }

    /** Builds a [FilteredText] using this builder's recorded offset map. */
    public fun build(text: String): FilteredText = FilteredText(text, ::correct)

    private fun binarySearch(a: IntArray, toIndex: Int, key: Int): Int {
        var low = 0
        var high = toIndex - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val midVal = a[mid]
            if (midVal < key) {
                low = mid + 1
            } else if (midVal > key) {
                high = mid - 1
            } else {
                return mid
            }
        }
        return -(low + 1)
    }
}

/**
 * Compiled character-sequence lookup table used by [MappingCharFilter], matching Apache Lucene's
 * `NormalizeCharMap`.
 */
public class NormalizeCharMap private constructor(
    internal val root: TrieNode,
) {
    internal class TrieNode {
        val children: MutableMap<Char, TrieNode> = HashMap()
        var replacement: String? = null
    }

    /** Builds a [NormalizeCharMap] from string replacement pairs. */
    public class Builder {
        private val pendingPairs: MutableMap<String, String> = HashMap()

        /**
         * Registers a replacement from [match] to [replacement]. Rejects empty [match] or
         * duplicate keys, matching Lucene's `NormalizeCharMap.Builder.add`.
         */
        public fun add(match: String, replacement: String): Builder {
            require(match.isNotEmpty()) { "cannot match the empty string" }
            require(match !in pendingPairs) { "match \"$match\" was already added" }
            pendingPairs[match] = replacement
            return this
        }

        /** Compiles all registered mappings into a [NormalizeCharMap]. */
        public fun build(): NormalizeCharMap {
            val root = TrieNode()
            for ((key, value) in pendingPairs) {
                var node = root
                for (ch in key) {
                    node = node.children.getOrPut(ch) { TrieNode() }
                }
                node.replacement = value
            }
            return NormalizeCharMap(root)
        }
    }
}

/**
 * Greedy longest-match character replacement [CharFilter] backed by a [NormalizeCharMap], matching
 * Apache Lucene's `MappingCharFilter`.
 *
 * Lucene's `java.io.Reader` `read(char[], int, int)` streaming API is intentionally omitted because
 * Kucene filters [String] inputs via [filter] (RAD-0002).
 */
public class MappingCharFilter(
    private val normMap: NormalizeCharMap,
) : CharFilter {
    override fun filter(input: String): FilteredText {
        val offsets = OffsetCorrectionBuilder()
        val out = StringBuilder(input.length)
        var inputOff = 0
        val n = input.length

        while (inputOff < n) {
            var lastMatchLen = -1
            var lastMatch: String? = null
            var node: NormalizeCharMap.TrieNode? = normMap.root
            var lookahead = 0

            while (node != null) {
                if (lookahead > 0 && node.replacement != null) {
                    lastMatchLen = lookahead
                    lastMatch = node.replacement
                }
                if (inputOff + lookahead >= n) break
                node = node.children[input[inputOff + lookahead]]
                if (node != null) {
                    lookahead++
                }
            }
            if (node != null && lookahead > 0 && node.replacement != null) {
                lastMatchLen = lookahead
                lastMatch = node.replacement
            }

            if (lastMatch != null) {
                inputOff += lastMatchLen
                val diff = lastMatchLen - lastMatch.length
                if (diff != 0) {
                    val prevCumulativeDiff = offsets.lastCumulativeDiff()
                    if (diff > 0) {
                        offsets.addOffCorrectMap(inputOff - diff - prevCumulativeDiff, prevCumulativeDiff + diff)
                    } else {
                        val outputStart = inputOff - prevCumulativeDiff
                        for (extraIdx in 0 until -diff) {
                            offsets.addOffCorrectMap(outputStart + extraIdx, prevCumulativeDiff - extraIdx - 1)
                        }
                    }
                }
                out.append(lastMatch)
            } else {
                out.append(input[inputOff++])
            }
        }
        return offsets.build(out.toString())
    }
}

/**
 * Regex-based character replacement [CharFilter] supporting Java-style `$0`/`$N` group references
 * and `\` escapes while maintaining original character offsets, matching Apache Lucene's
 * `PatternReplaceCharFilter`.
 *
 * Lucene's `java.io.Reader` `read(char[], int, int)` streaming API is intentionally omitted because
 * Kucene filters [String] inputs via [filter] (RAD-0002).
 */
public class PatternReplaceCharFilter(
    private val pattern: Regex,
    private val replacement: String,
) : CharFilter {
    /** Creates a [PatternReplaceCharFilter] compiling [pattern] into a [Regex]. */
    public constructor(pattern: String, replacement: String) : this(Regex(pattern), replacement)

    override fun filter(input: String): FilteredText {
        val offsets = object : OffsetCorrectionBuilder() {
            override fun correct(currentOff: Int): Int = maxOf(0, super.correct(currentOff))
        }
        val out = StringBuilder(input.length)
        var cumulative = 0
        var lastMatchEnd = 0

        for (match in pattern.findAll(input)) {
            val start = match.range.first
            val end = match.range.last + 1
            val groupSize = end - start
            val skippedSize = start - lastMatchEnd
            if (skippedSize > 0) {
                out.append(input, lastMatchEnd, start)
            }
            lastMatchEnd = end
            val lengthBeforeReplacement = out.length
            appendExpandedReplacement(out, match, replacement)
            val replacementSize = out.length - lengthBeforeReplacement

            if (groupSize != replacementSize) {
                if (replacementSize < groupSize) {
                    cumulative += groupSize - replacementSize
                    offsets.addOffCorrectMap(lengthBeforeReplacement + replacementSize, cumulative)
                } else {
                    for (i in groupSize until replacementSize) {
                        offsets.addOffCorrectMap(lengthBeforeReplacement + i, --cumulative)
                    }
                }
            }
        }

        if (lastMatchEnd < input.length) {
            out.append(input, lastMatchEnd, input.length)
        }
        return offsets.build(out.toString())
    }

    private fun appendExpandedReplacement(out: StringBuilder, match: MatchResult, repl: String) {
        var i = 0
        val len = repl.length
        while (i < len) {
            val ch = repl[i]
            if (ch == '\\') {
                if (i + 1 >= len) {
                    throw IllegalArgumentException("character to be escaped is missing")
                }
                i++
                out.append(repl[i])
                i++
            } else if (ch == '$') {
                if (i + 1 >= len) {
                    throw IllegalArgumentException("Illegal group reference: group index is missing")
                }
                i++
                var refNum = repl[i] - '0'
                if (refNum !in 0..9) {
                    throw IllegalArgumentException("Illegal group reference")
                }
                i++
                val maxGroups = match.groupValues.size - 1
                while (i < len) {
                    val nextDigit = repl[i] - '0'
                    if (nextDigit !in 0..9) break
                    val combined = refNum * 10 + nextDigit
                    if (combined > maxGroups) break
                    refNum = combined
                    i++
                }
                val groupVal = match.groupValues.getOrNull(refNum)
                if (groupVal != null) {
                    out.append(groupVal)
                }
            } else {
                out.append(ch)
                i++
            }
        }
    }
}
