package com.oddlyclever.kucene.highlighter

/**
 * Pure-Kotlin boundary iterator over UTF-16 character offsets `[0, text.length]`, modelled on
 * `java.text.BreakIterator` for passage segmentation in [UnifiedHighlighter].
 */
public interface BreakIterator {
    /** The text currently scanned by this iterator. */
    public val text: String

    /** Sets the [text] to segment and resets the iterator cursor to `0`. */
    public fun setText(text: String)

    /** Returns the current character boundary offset. */
    public fun current(): Int

    /** Moves to the start boundary (`0`) and returns it. */
    public fun first(): Int

    /** Moves to the end boundary (`text.length`) and returns it. */
    public fun last(): Int

    /** Advances to the next boundary after [current], or returns [DONE] if already at the end. */
    public fun next(): Int

    /** Moves back to the previous boundary before [current], or returns [DONE] if at `0`. */
    public fun previous(): Int

    /**
     * Returns the first boundary strictly following [offset], updating [current], or [DONE] if
     * [offset] equals `text.length`.
     *
     * @throws IllegalArgumentException if [offset] is outside `0..text.length`.
     */
    public fun following(offset: Int): Int

    /**
     * Returns the last boundary strictly preceding [offset], updating [current], or [DONE] if
     * [offset] equals `0`.
     *
     * @throws IllegalArgumentException if [offset] is outside `0..text.length`.
     */
    public fun preceding(offset: Int): Int

    /**
     * Returns `true` if [offset] is a break boundary in [text].
     *
     * @throws IllegalArgumentException if [offset] is outside `0..text.length`.
     */
    public fun isBoundary(offset: Int): Boolean {
        require(offset in 0..text.length) {
            "offset $offset out of bounds for length ${text.length}"
        }
        if (offset == 0) return true
        val prev = preceding(offset)
        return prev != DONE && next() == offset
    }

    public companion object {
        /** Sentinel returned when there is no further boundary. */
        public const val DONE: Int = -1
    }
}

/**
 * A [BreakIterator] that treats the entire field text as a single passage, matching Apache
 * Lucene's `WholeBreakIterator`.
 */
public class WholeBreakIterator : BreakIterator {
    private var textValue: String = ""
    private var start: Int = 0
    private var end: Int = 0
    private var currentPos: Int = 0

    override val text: String get() = textValue

    override fun setText(text: String) {
        textValue = text
        start = 0
        end = text.length
        currentPos = 0
    }

    override fun current(): Int = currentPos

    override fun first(): Int {
        currentPos = start
        return currentPos
    }

    override fun last(): Int {
        currentPos = end
        return currentPos
    }

    override fun next(): Int =
        if (currentPos == end) BreakIterator.DONE else last()

    /** Advances [n] boundaries forward (or backward if negative) and returns [current], matching Lucene's `WholeBreakIterator.next(int)`. */
    public fun next(n: Int): Int {
        if (n < 0) {
            for (i in 0 until -n) {
                previous()
            }
        } else {
            for (i in 0 until n) {
                next()
            }
        }
        return current()
    }

    override fun previous(): Int =
        if (currentPos == start) BreakIterator.DONE else first()

    override fun following(offset: Int): Int {
        require(offset in start..end) { "offset out of bounds: $offset" }
        if (offset == end) {
            currentPos = end
            return BreakIterator.DONE
        }
        return last()
    }

    override fun preceding(offset: Int): Int {
        require(offset in start..end) { "offset out of bounds: $offset" }
        if (offset == start) {
            currentPos = start
            return BreakIterator.DONE
        }
        return first()
    }
}

/**
 * A [BreakIterator] that breaks text immediately after every occurrence of [separator], matching
 * Apache Lucene's `CustomSeparatorBreakIterator`.
 */
public class CustomSeparatorBreakIterator(
    public val separator: Char,
) : BreakIterator {
    private var textValue: String = ""
    private var charPos: Int = 0
    private var currentPos: Int = 0

    override val text: String get() = textValue

    override fun setText(text: String) {
        textValue = text
        charPos = 0
        currentPos = 0
    }

    override fun current(): Int = currentPos

    override fun first(): Int {
        charPos = 0
        currentPos = 0
        return currentPos
    }

    override fun last(): Int {
        charPos = textValue.length
        currentPos = charPos
        return currentPos
    }

    override fun next(): Int {
        if (charPos == textValue.length) return BreakIterator.DONE
        return advanceForward()
    }

    /** Advances [n] boundaries forward (or backward if negative) and returns [current], matching Lucene's `CustomSeparatorBreakIterator.next(int)`. */
    public fun next(n: Int): Int {
        if (n < 0) {
            for (i in 0 until -n) {
                previous()
            }
        } else {
            for (i in 0 until n) {
                next()
            }
        }
        return current()
    }

    private fun advanceForward(): Int {
        val len = textValue.length
        while (charPos < len - 1) {
            charPos++
            if (textValue[charPos] == separator) {
                currentPos = charPos + 1
                return currentPos
            }
        }
        charPos = len
        currentPos = len
        return currentPos
    }

    override fun following(offset: Int): Int {
        val len = textValue.length
        require(offset in 0..len) { "offset out of bounds: $offset" }
        if (offset == len) {
            charPos = len
            currentPos = len
            return BreakIterator.DONE
        }
        charPos = offset
        currentPos = offset
        return advanceForward()
    }

    override fun previous(): Int {
        if (charPos == 0) return BreakIterator.DONE
        return advanceBackward()
    }

    private fun advanceBackward(): Int {
        while (charPos > 0) {
            charPos--
            if (textValue[charPos] == separator) {
                currentPos = charPos + 1
                return currentPos
            }
        }
        currentPos = 0
        return currentPos
    }

    override fun preceding(offset: Int): Int {
        val len = textValue.length
        require(offset in 0..len) { "offset out of bounds: $offset" }
        if (offset == 0) {
            charPos = 0
            currentPos = 0
            return BreakIterator.DONE
        }
        charPos = offset
        currentPos = offset
        return advanceBackward()
    }
}

/**
 * Wraps another [BreakIterator] to group adjacent short units into passages approaching a target or
 * minimum character length, matching Apache Lucene's `LengthGoalBreakIterator`.
 */
public class LengthGoalBreakIterator private constructor(
    private val baseIter: BreakIterator,
    private val lengthGoal: Int,
    private val fragmentAlignment: Float,
    private val isMinimumLength: Boolean,
    private var currentCache: Int,
) : BreakIterator {

    init {
        require(lengthGoal > 0) { "lengthGoal must be positive" }
        require(fragmentAlignment in 0.0f..1.0f && fragmentAlignment.isFinite()) {
            "fragmentAlignment must be >= zero and <= one"
        }
    }

    override val text: String get() = baseIter.text

    override fun setText(text: String) {
        baseIter.setText(text)
        currentCache = baseIter.current()
    }

    override fun current(): Int = currentCache

    override fun first(): Int {
        currentCache = baseIter.first()
        return currentCache
    }

    override fun last(): Int {
        currentCache = baseIter.last()
        return currentCache
    }

    override fun next(): Int = following(currentCache, currentCache + lengthGoal)

    override fun previous(): Int {
        currentCache = baseIter.previous()
        return currentCache
    }

    override fun following(offset: Int): Int =
        following(offset, (offset + 1) + (lengthGoal * (1.0f - fragmentAlignment)).toInt())

    private fun following(matchEndIndex: Int, targetIdx: Int): Int {
        val len = baseIter.text.length
        if (targetIdx >= len) {
            if (currentCache == baseIter.last()) {
                return BreakIterator.DONE
            }
            currentCache = baseIter.last()
            return currentCache
        }
        val afterIdx = baseIter.following(targetIdx - 1)
        if (afterIdx == BreakIterator.DONE) {
            currentCache = baseIter.last()
            return BreakIterator.DONE
        }
        if (afterIdx == targetIdx || isMinimumLength) {
            currentCache = afterIdx
            return currentCache
        }
        val beforeIdx = baseIter.preceding(targetIdx)
        if (beforeIdx != BreakIterator.DONE &&
            targetIdx - beforeIdx < afterIdx - targetIdx &&
            beforeIdx > matchEndIndex
        ) {
            currentCache = beforeIdx
            return currentCache
        }
        currentCache = afterIdx
        return currentCache
    }

    override fun preceding(offset: Int): Int {
        val targetIdx = (offset - 1) - (lengthGoal * fragmentAlignment).toInt()
        if (targetIdx <= 0) {
            if (currentCache == baseIter.first()) {
                return BreakIterator.DONE
            }
            currentCache = baseIter.first()
            return currentCache
        }
        val beforeIdx = baseIter.preceding(targetIdx + 1)
        if (beforeIdx == BreakIterator.DONE) {
            currentCache = baseIter.first()
            return BreakIterator.DONE
        }
        if (beforeIdx == targetIdx || isMinimumLength) {
            currentCache = beforeIdx
            return currentCache
        }
        val afterIdx = baseIter.following(targetIdx - 1)
        if (afterIdx != BreakIterator.DONE &&
            afterIdx - targetIdx < targetIdx - beforeIdx &&
            afterIdx < offset
        ) {
            currentCache = afterIdx
            return currentCache
        }
        currentCache = beforeIdx
        return currentCache
    }

    public companion object {
        /**
         * Creates a [LengthGoalBreakIterator] whose passages are at least [minLength] characters
         * when possible, aligning matches using [fragmentAlignment] in `[0.0f, 1.0f]`.
         */
        public fun createMinLength(
            baseIter: BreakIterator,
            minLength: Int,
            fragmentAlignment: Float = 0.5f,
        ): LengthGoalBreakIterator =
            LengthGoalBreakIterator(baseIter, minLength, fragmentAlignment, true, baseIter.current())

        /**
         * Creates a [LengthGoalBreakIterator] whose passages target [targetLength] characters by
         * picking the closest underlying break, aligning matches using [fragmentAlignment].
         */
        public fun createClosestToLength(
            baseIter: BreakIterator,
            targetLength: Int,
            fragmentAlignment: Float = 0.5f,
        ): LengthGoalBreakIterator =
            LengthGoalBreakIterator(baseIter, targetLength, fragmentAlignment, false, baseIter.current())
    }
}

/**
 * Pure-Kotlin boundary iterator backed by precomputed sorted boundary offsets `[0, ..., text.length]`.
 */
public sealed class BoundaryBreakIterator : BreakIterator {
    private var textValue: String = ""
    private var boundaries: IntArray = intArrayOf(0)
    private var currentPos: Int = 0

    override val text: String get() = textValue

    protected abstract fun computeBoundaries(text: String): IntArray

    override fun setText(text: String) {
        textValue = text
        boundaries = computeBoundaries(text)
        currentPos = 0
    }

    override fun current(): Int = currentPos

    override fun first(): Int {
        currentPos = 0
        return currentPos
    }

    override fun last(): Int {
        currentPos = textValue.length
        return currentPos
    }

    override fun next(): Int {
        val len = textValue.length
        if (currentPos >= len) return BreakIterator.DONE
        return following(currentPos)
    }

    override fun previous(): Int {
        if (currentPos <= 0) return BreakIterator.DONE
        return preceding(currentPos)
    }

    override fun following(offset: Int): Int {
        val len = textValue.length
        require(offset in 0..len) { "offset out of bounds: $offset" }
        if (offset == len) {
            currentPos = len
            return BreakIterator.DONE
        }
        var lo = 0
        var hi = boundaries.size - 1
        var ans = boundaries.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (boundaries[mid] > offset) {
                ans = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        currentPos = boundaries[ans]
        return currentPos
    }

    override fun preceding(offset: Int): Int {
        val len = textValue.length
        require(offset in 0..len) { "offset out of bounds: $offset" }
        if (offset == 0) {
            currentPos = 0
            return BreakIterator.DONE
        }
        var lo = 0
        var hi = boundaries.size - 1
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (boundaries[mid] < offset) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        currentPos = boundaries[ans]
        return currentPos
    }
}

/**
 * Pure-Kotlin sentence boundary iterator breaking after sentence-ending punctuation (`.`, `!`, `?`,
 * and trailing closing quotes/brackets followed by whitespace) or blank-line breaks.
 */
public class SentenceBreakIterator : BoundaryBreakIterator() {
    override fun computeBoundaries(text: String): IntArray {
        val len = text.length
        if (len == 0) return intArrayOf(0)
        val out = ArrayList<Int>(16)
        out.add(0)
        var i = 0
        while (i < len) {
            val c = text[i]
            if (c == '.' || c == '!' || c == '?') {
                var end = i + 1
                while (end < len && (text[end] == '"' || text[end] == '\'' || text[end] == ')' || text[end] == ']')) {
                    end++
                }
                if (end == len) {
                    if (out.last() != end) out.add(end)
                    i = end
                    continue
                }
                if (text[end].isWhitespace()) {
                    var nextStart = end
                    while (nextStart < len && text[nextStart].isWhitespace()) {
                        nextStart++
                    }
                    if (out.last() != nextStart && nextStart > 0) {
                        out.add(nextStart)
                    }
                    i = nextStart
                    continue
                }
            } else if (c == '\n') {
                var j = i + 1
                while (j < len && (text[j] == ' ' || text[j] == '\t' || text[j] == '\r')) j++
                if (j < len && text[j] == '\n') {
                    while (j < len && text[j].isWhitespace()) j++
                    if (out.last() != j) out.add(j)
                    i = j
                    continue
                }
            }
            i++
        }
        if (out.last() != len) out.add(len)
        return out.toIntArray()
    }
}

/**
 * Pure-Kotlin word/whitespace boundary iterator for use standalone or beneath [LengthGoalBreakIterator].
 */
public class WordBreakIterator : BoundaryBreakIterator() {
    override fun computeBoundaries(text: String): IntArray {
        val len = text.length
        if (len == 0) return intArrayOf(0)
        val out = ArrayList<Int>(len / 4 + 2)
        out.add(0)
        var prevWs = text[0].isWhitespace()
        for (i in 1 until len) {
            val ws = text[i].isWhitespace()
            if (ws != prevWs) {
                out.add(i)
                prevWs = ws
            }
        }
        if (out.last() != len) out.add(len)
        return out.toIntArray()
    }
}

/**
 * Virtually slices text on both sides of [sliceChar] and delegates each non-empty slice to
 * [baseIter], while treating 0-length slices (adjacent separators or separators at string bounds)
 * as boundaries, matching Apache Lucene's `SplittingBreakIterator`.
 */
public class SplittingBreakIterator(
    private val baseIter: BreakIterator,
    public val sliceChar: Char,
) : BreakIterator {
    private var textValue: String = ""
    private var sliceStartIdx: Int = 0
    private var sliceEndIdx: Int = 0
    private var currentPos: Int = 0

    override val text: String
        get() = textValue

    override fun setText(text: String) {
        textValue = text
        first()
    }

    override fun current(): Int = currentPos

    override fun first(): Int {
        sliceStartIdx = 0
        sliceEndIdx = textValue.indexOf(sliceChar)
        if (sliceEndIdx == -1) {
            sliceEndIdx = textValue.length
        }
        if (sliceStartIdx == sliceEndIdx) {
            currentPos = sliceStartIdx
            return currentPos
        }
        baseIter.setText(textValue.substring(sliceStartIdx, sliceEndIdx))
        currentPos = sliceStartIdx + baseIter.current()
        return currentPos
    }

    override fun last(): Int {
        sliceEndIdx = textValue.length
        val sep = textValue.lastIndexOf(sliceChar)
        sliceStartIdx = if (sep == -1) 0 else sep + 1
        if (sliceEndIdx == sliceStartIdx) {
            currentPos = sliceEndIdx
            return currentPos
        }
        baseIter.setText(textValue.substring(sliceStartIdx, sliceEndIdx))
        currentPos = sliceStartIdx + baseIter.last()
        return currentPos
    }

    override fun next(): Int {
        val prevCurrent = currentPos
        val subNext = if (sliceStartIdx == sliceEndIdx) BreakIterator.DONE else baseIter.next()
        if (subNext != BreakIterator.DONE) {
            currentPos = subNext + sliceStartIdx
            return currentPos
        }
        if (sliceEndIdx >= textValue.length) {
            currentPos = prevCurrent
            return BreakIterator.DONE
        }
        sliceStartIdx = sliceEndIdx + 1
        val nextSep = textValue.indexOf(sliceChar, sliceStartIdx)
        sliceEndIdx = if (nextSep == -1) textValue.length else nextSep
        if (sliceStartIdx == sliceEndIdx) {
            currentPos = sliceStartIdx
            return currentPos
        }
        baseIter.setText(textValue.substring(sliceStartIdx, sliceEndIdx))
        currentPos = sliceStartIdx + baseIter.current()
        return currentPos
    }

    /** Advances [n] boundaries (or moves backward when [n] is negative), returning [BreakIterator.DONE] if exhausted. */
    public fun next(n: Int): Int {
        if (n < 0) {
            repeat(-n) {
                if (previous() == BreakIterator.DONE) return BreakIterator.DONE
            }
        } else {
            repeat(n) {
                if (next() == BreakIterator.DONE) return BreakIterator.DONE
            }
        }
        return current()
    }

    override fun previous(): Int {
        val prevCurrent = currentPos
        val subPrev = if (sliceStartIdx == sliceEndIdx) BreakIterator.DONE else baseIter.previous()
        if (subPrev != BreakIterator.DONE) {
            currentPos = subPrev + sliceStartIdx
            return currentPos
        }
        if (sliceStartIdx == 0) {
            currentPos = prevCurrent
            return BreakIterator.DONE
        }
        sliceEndIdx = sliceStartIdx - 1
        val prevSep = if (sliceEndIdx <= 0) -1 else textValue.lastIndexOf(sliceChar, sliceEndIdx - 1)
        sliceStartIdx = if (prevSep == -1) 0 else prevSep + 1
        if (sliceStartIdx == sliceEndIdx) {
            currentPos = sliceStartIdx
            return currentPos
        }
        baseIter.setText(textValue.substring(sliceStartIdx, sliceEndIdx))
        currentPos = sliceStartIdx + baseIter.last()
        return currentPos
    }

    override fun following(offset: Int): Int {
        require(offset in 0..textValue.length) { "offset $offset out of range 0..${textValue.length}" }
        if (offset == textValue.length) {
            last()
            return BreakIterator.DONE
        }
        if (offset + 1 < sliceStartIdx || offset + 1 > sliceEndIdx) {
            val prevSep = textValue.lastIndexOf(sliceChar, offset)
            sliceStartIdx = if (prevSep == -1) 0 else prevSep + 1
            val nextSep = textValue.indexOf(sliceChar, maxOf(offset + 1, sliceStartIdx))
            sliceEndIdx = if (nextSep == -1) textValue.length else nextSep
            if (sliceStartIdx != sliceEndIdx) {
                baseIter.setText(textValue.substring(sliceStartIdx, sliceEndIdx))
            }
        }

        return if (sliceStartIdx == sliceEndIdx) {
            currentPos = offset + 1
            currentPos
        } else if (offset == sliceStartIdx - 1) {
            currentPos = sliceStartIdx + baseIter.first()
            currentPos
        } else {
            currentPos = sliceStartIdx + baseIter.following(offset - sliceStartIdx)
            currentPos
        }
    }

    override fun preceding(offset: Int): Int {
        require(offset in 0..textValue.length) { "offset $offset out of range 0..${textValue.length}" }
        if (offset == 0) {
            first()
            return BreakIterator.DONE
        }
        if (offset - 1 < sliceStartIdx || offset - 1 > sliceEndIdx) {
            val nextSep = textValue.indexOf(sliceChar, offset)
            sliceEndIdx = if (nextSep == -1) textValue.length else nextSep
            val prevSep = textValue.lastIndexOf(sliceChar, offset - 1)
            sliceStartIdx = if (prevSep == -1) 0 else minOf(prevSep + 1, sliceEndIdx)
            if (sliceStartIdx != sliceEndIdx) {
                baseIter.setText(textValue.substring(sliceStartIdx, sliceEndIdx))
            }
        }

        return if (sliceStartIdx == sliceEndIdx) {
            currentPos = offset - 1
            currentPos
        } else if (offset == sliceEndIdx + 1) {
            currentPos = sliceStartIdx + baseIter.last()
            currentPos
        } else {
            currentPos = sliceStartIdx + baseIter.preceding(offset - sliceStartIdx)
            currentPos
        }
    }
}
