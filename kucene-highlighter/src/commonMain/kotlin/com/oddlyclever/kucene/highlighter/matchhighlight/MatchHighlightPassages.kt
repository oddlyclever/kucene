package com.oddlyclever.kucene.highlighter.matchhighlight

import com.oddlyclever.kucene.highlighter.BreakIterator
import com.oddlyclever.kucene.highlighter.WordBreakIterator
import kotlin.math.max
import kotlin.math.min

/**
 * Half-open character (or position) interval `[from, to)`, mirroring Apache Lucene's
 * `org.apache.lucene.search.matchhighlight.OffsetRange`.
 */
public open class OffsetRange(
    public val from: Int,
    public val to: Int,
) {
    /** Returns the length of this range (`to - from`). */
    public val length: Int
        get() = to - from

    /**
     * Returns an [OffsetRange] representing a sub-slice `[from, to)`. Returns `this` if the
     * bounds already match.
     */
    public open fun slice(from: Int, to: Int): OffsetRange {
        if (from == this.from && to == this.to) return this
        return OffsetRange(from, to)
    }

    /** Returns `true` if this range completely contains [other]. */
    public operator fun contains(other: OffsetRange): Boolean = from <= other.from && to >= other.to

    override fun equals(other: Any?): Boolean =
        this === other || (other is OffsetRange && other::class == this::class && from == other.from && to == other.to)

    override fun hashCode(): Int = 31 * from + to

    override fun toString(): String = "[$from-$to]"
}

/**
 * A selected highlight passage `[from, to)` together with its contained match [markers],
 * mirroring Apache Lucene's `org.apache.lucene.search.matchhighlight.Passage`.
 */
public class Passage(
    from: Int,
    to: Int,
    public val markers: List<OffsetRange>,
) : OffsetRange(from, to) {
    override fun slice(from: Int, to: Int): OffsetRange {
        throw UnsupportedOperationException("Can't slice a Passage.")
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is Passage && from == other.from && to == other.to && markers == other.markers)

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + markers.hashCode()
        return result
    }

    override fun toString(): String = "Passage([$from-$to], markers=$markers)"
}

/**
 * Adjusts passage boundaries over a field value prior to formatting, mirroring Apache Lucene's
 * `org.apache.lucene.search.matchhighlight.PassageAdjuster`.
 */
public interface PassageAdjuster {
    /** Sets the current field value to which subsequent [adjust] calls apply. */
    public fun currentValue(value: CharSequence)

    /** Adjusts the start and/or end offsets of [passage] and returns the adjusted [OffsetRange]. */
    public fun adjust(passage: Passage): OffsetRange
}

/**
 * Shrinks leading and trailing partial tokens/words from passage edges using a [BreakIterator],
 * never moving boundaries past any match markers inside the passage. Mirrors Apache Lucene's
 * `BreakIteratorShrinkingAdjuster`.
 */
public class BreakIteratorShrinkingAdjuster(
    private val breakIterator: BreakIterator = WordBreakIterator(),
) : PassageAdjuster {
    private var value: CharSequence = ""

    override fun currentValue(value: CharSequence) {
        this.value = value
        breakIterator.setText(value.toString())
    }

    override fun adjust(passage: Passage): OffsetRange {
        var from = passage.from
        if (from > 0) {
            while (!breakIterator.isBoundary(from) || (from < value.length && value[from].isWhitespace())) {
                from = breakIterator.following(from)
                if (from == BreakIterator.DONE) {
                    from = passage.from
                    break
                }
            }
            if (from == value.length) {
                from = passage.from
            }
        }

        var to = passage.to
        if (to != value.length) {
            while (!breakIterator.isBoundary(to) || (to > 0 && value[to - 1].isWhitespace())) {
                to = breakIterator.preceding(to)
                if (to == BreakIterator.DONE) {
                    to = passage.to
                    break
                }
            }
            if (to == 0) {
                to = passage.to
            }
        }

        for (r in passage.markers) {
            from = min(from, r.from)
            to = max(to, r.to)
        }

        if (from > to) {
            from = to
        }

        return OffsetRange(from, to)
    }
}

/**
 * Selects non-overlapping, scored [Passage] windows from hit [OffsetRange] markers within a value,
 * mirroring Apache Lucene's `org.apache.lucene.search.matchhighlight.PassageSelector`.
 */
public open class PassageSelector(
    private val passageScorer: Comparator<Passage> = DEFAULT_SCORER,
    private val passageAdjuster: PassageAdjuster? = null,
) {
    /** Default constructor matching Apache Lucene's `PassageSelector()`. */
    public constructor() : this(DEFAULT_SCORER, null)

    /**
     * Picks up to [maxPassages] highest-scoring non-overlapping passages inside [permittedPassageRanges],
     * covering hit markers from [markers] with window width capped at [maxPassageWindow].
     */
    public open fun pickBest(
        value: CharSequence,
        markers: List<OffsetRange>,
        maxPassageWindow: Int,
        maxPassages: Int,
        permittedPassageRanges: List<OffsetRange> = listOf(OffsetRange(0, value.length)),
    ): List<Passage> {
        require(maxPassageWindow >= 0) { "maxPassageWindow must be non-negative (was $maxPassageWindow)" }
        require(maxPassages >= 0) { "maxPassages must be non-negative (was $maxPassages)" }
        sortedAndNonOverlapping(permittedPassageRanges)

        if (value.isEmpty() || maxPassageWindow == 0 || maxPassages == 0 || permittedPassageRanges.isEmpty()) {
            return emptyList()
        }

        val pqSize = max(16, maxPassages)
        val pq = TopKHeap(pqSize, passageScorer)

        val sortedMarkers = splitOrTruncateToWindows(markers, maxPassageWindow, permittedPassageRanges)
            .sortedWith(compareBy<OffsetRange> { it.from }.thenBy { it.to })

        val maxMarkers = sortedMarkers.size
        var markerIndex = 0
        for (range in permittedPassageRanges) {
            val rangeTo = min(range.to, value.length)
            if (range.from >= rangeTo) {
                continue
            }

            while (markerIndex < maxMarkers) {
                val m = sortedMarkers[markerIndex]
                if (m.from >= rangeTo) {
                    break
                }

                if (m.from >= range.from && m.to <= rangeTo && m.length <= maxPassageWindow) {
                    var from = ((m.from.toLong() + m.to - maxPassageWindow) / 2L).toInt()
                    var to = ((m.from.toLong() + m.to + maxPassageWindow) / 2L).toInt()
                    if (from < range.from) {
                        to += range.from - from
                        from = range.from
                    }
                    if (to > rangeTo) {
                        from -= to - rangeTo
                        to = rangeTo
                        if (from < range.from) {
                            from = range.from
                        }
                    }

                    if (from < to && to <= value.length) {
                        val inside = ArrayList<OffsetRange>()
                        var i = markerIndex
                        while (i > 0 && sortedMarkers[i - 1].from >= from) {
                            i--
                        }
                        while (i < maxMarkers) {
                            val c = sortedMarkers[i]
                            if (c.from >= to) break
                            if (c.to <= to) {
                                inside.add(c)
                            }
                            i++
                        }
                        if (inside.isNotEmpty()) {
                            pq.offer(Passage(from, to, inside))
                        }
                    }
                }

                markerIndex++
            }
        }

        val candidates: MutableList<Passage?> = if (pq.size > 0) {
            pq.drainDescending().toMutableList()
        } else {
            pickDefaultPassage(value, maxPassageWindow, maxPassages, permittedPassageRanges).toMutableList()
        }

        if (passageAdjuster != null) {
            passageAdjuster.currentValue(value)
            for (x in candidates.indices) {
                val p = candidates[x] ?: continue
                val newRange = passageAdjuster.adjust(p)
                if (newRange.from != p.from || newRange.to != p.to) {
                    candidates[x] = Passage(newRange.from, newRange.to, p.markers)
                }
            }
        }

        val accepted = ArrayList<Passage>(min(maxPassages, candidates.size))
        for (i in candidates.indices) {
            val a = candidates[i] ?: continue
            if (a.length <= 0) continue
            accepted.add(a)
            if (accepted.size >= maxPassages) break
            for (j in i + 1 until candidates.size) {
                val b = candidates[j]
                if (b != null && adjacentOrOverlapping(a, b)) {
                    candidates[j] = null
                }
            }
        }

        accepted.sortWith(compareBy<Passage> { it.from })
        return accepted
    }

    /**
     * Invoked when no passages could be selected due to lack of highlight markers or constraints.
     */
    protected open fun pickDefaultPassage(
        value: CharSequence,
        maxCharacterWindow: Int,
        maxPassages: Int,
        permittedPassageRanges: List<OffsetRange>,
    ): List<Passage> {
        val defaults = ArrayList<Passage>()
        for (o in permittedPassageRanges) {
            if (defaults.size >= maxPassages) break
            val to = min(value.length, o.to)
            if (o.from < to) {
                defaults.add(
                    Passage(
                        o.from,
                        o.from + min(maxCharacterWindow, o.length),
                        emptyList(),
                    ),
                )
            }
        }
        return defaults
    }

    private fun splitOrTruncateToWindows(
        markers: List<OffsetRange>,
        maxPassageWindow: Int,
        permittedPassageRanges: List<OffsetRange>,
    ): List<OffsetRange> {
        val processed = ArrayList<OffsetRange>(markers.size)
        for (marker in markers) {
            for (permitted in permittedPassageRanges) {
                var newSlice = false
                var from = marker.from
                if (from < permitted.from) {
                    from = permitted.from
                    newSlice = true
                }
                var to = marker.to
                if (to > permitted.to) {
                    to = permitted.to
                    newSlice = true
                }
                if (from >= to) continue
                if (to - from > maxPassageWindow) {
                    to = from + maxPassageWindow
                    newSlice = true
                }
                processed.add(if (newSlice) marker.slice(from, to) else marker)
            }
        }
        return processed
    }

    private fun adjacentOrOverlapping(a: Passage, b: Passage): Boolean =
        if (a.from >= b.from) a.from <= b.to - 1 else a.to - 1 >= b.from

    private class TopKHeap(
        private val maxSize: Int,
        private val comparator: Comparator<Passage>,
    ) {
        private val heap = ArrayList<Passage>(maxSize + 1)

        val size: Int
            get() = heap.size

        fun offer(element: Passage) {
            if (maxSize <= 0) return
            if (heap.size < maxSize) {
                heap.add(element)
                siftUp(heap.size - 1)
            } else if (comparator.compare(element, heap[0]) > 0) {
                heap[0] = element
                siftDown(0)
            }
        }

        fun drainDescending(): List<Passage> {
            val out = ArrayList<Passage>(heap.size)
            while (heap.isNotEmpty()) {
                out.add(popMin())
            }
            out.reverse()
            return out
        }

        private fun popMin(): Passage {
            val top = heap[0]
            val last = heap.removeAt(heap.size - 1)
            if (heap.isNotEmpty()) {
                heap[0] = last
                siftDown(0)
            }
            return top
        }

        private fun siftUp(startIdx: Int) {
            var idx = startIdx
            while (idx > 0) {
                val parent = (idx - 1) ushr 1
                if (comparator.compare(heap[idx], heap[parent]) < 0) {
                    val tmp = heap[idx]
                    heap[idx] = heap[parent]
                    heap[parent] = tmp
                    idx = parent
                } else {
                    break
                }
            }
        }

        private fun siftDown(startIdx: Int) {
            var idx = startIdx
            val n = heap.size
            while (true) {
                val left = (idx shl 1) + 1
                if (left >= n) break
                val right = left + 1
                var smallest = left
                if (right < n && comparator.compare(heap[right], heap[left]) < 0) {
                    smallest = right
                }
                if (comparator.compare(heap[smallest], heap[idx]) < 0) {
                    val tmp = heap[idx]
                    heap[idx] = heap[smallest]
                    heap[smallest] = tmp
                    idx = smallest
                } else {
                    break
                }
            }
        }
    }

    public companion object {
        /**
         * Default passage scorer matching Apache Lucene's `PassageSelector.DEFAULT_SCORER`:
         * prefers passages with more markers, greater total highlighted character length, and
         * earlier offsets on ties.
         */
        public val DEFAULT_SCORER: Comparator<Passage> = Comparator { a, b ->
            val countCmp = a.markers.size.compareTo(b.markers.size)
            if (countCmp != 0) return@Comparator countCmp
            val len1 = a.markers.sumOf { it.length }
            val len2 = b.markers.sumOf { it.length }
            if (len1 != len2) return@Comparator len1.compareTo(len2)
            b.from.compareTo(a.from)
        }

        internal fun sortedAndNonOverlapping(ranges: List<OffsetRange>): Boolean {
            if (ranges.size > 1) {
                for (i in 1 until ranges.size) {
                    require(ranges[i - 1].to <= ranges[i].from) {
                        "Ranges must be sorted and non-overlapping: $ranges"
                    }
                }
            }
            return true
        }
    }
}

/**
 * Formats selected [Passage] instances into highlighted snippet strings with ellipsis markers and
 * proper handling of nested or overlapping match [OffsetRange] markers, mirroring Apache Lucene's
 * `org.apache.lucene.search.matchhighlight.PassageFormatter`.
 */
public class PassageFormatter(
    private val ellipsis: String,
    private val markerStart: (OffsetRange) -> String,
    private val markerEnd: (OffsetRange) -> String,
) {
    /** Convenience constructor using constant [markerStart] and [markerEnd] tags. */
    public constructor(
        ellipsis: String = "...",
        markerStart: String = "<em>",
        markerEnd: String = "</em>",
    ) : this(
        ellipsis = ellipsis,
        markerStart = { markerStart },
        markerEnd = { markerEnd },
    )

    private enum class PointType(val ordering: Int) {
        END(1),
        START(2),
    }

    private data class SlicePoint(
        val type: PointType,
        val offset: Int,
        val marker: OffsetRange,
    ) : Comparable<SlicePoint> {
        override fun compareTo(other: SlicePoint): Int {
            var cmp = offset.compareTo(other.offset)
            if (cmp != 0) return cmp
            cmp = type.ordering.compareTo(other.type.ordering)
            if (cmp != 0) return cmp
            return if (type == PointType.START) {
                other.marker.to.compareTo(marker.to)
            } else {
                other.marker.from.compareTo(marker.from)
            }
        }
    }

    /**
     * Formats [passages] extracted from [value] within permitted [ranges], prepending and/or
     * appending [ellipsis] when a passage starts after or ends before its enclosing value range.
     */
    public fun format(
        value: CharSequence,
        passages: List<Passage>,
        ranges: List<OffsetRange> = listOf(OffsetRange(0, value.length)),
    ): List<String> {
        PassageSelector.sortedAndNonOverlapping(passages)
        PassageSelector.sortedAndNonOverlapping(ranges)
        if (ranges.isEmpty() || passages.isEmpty()) {
            return emptyList()
        }

        val result = ArrayList<String>(passages.size)
        val buf = StringBuilder()

        var rangeIndex = 0
        var range = ranges[rangeIndex]
        for (passage in passages) {
            while (passage.from >= range.to) {
                rangeIndex++
                if (rangeIndex == ranges.size) {
                    return result
                }
                range = ranges[rangeIndex]
            }

            buf.setLength(0)
            if (range.from < passage.from) {
                buf.append(ellipsis)
            }
            format(buf, value, passage)
            if (range.to > passage.to) {
                buf.append(ellipsis)
            }
            result.add(buf.toString())
        }
        return result
    }

    /** Formats a single [passage] over [value] into [buf] and returns [buf]. */
    public fun format(
        buf: StringBuilder,
        value: CharSequence,
        passage: Passage,
    ): StringBuilder {
        when (passage.markers.size) {
            0 -> buf.append(value, passage.from, passage.to)
            1 -> {
                val m = passage.markers[0]
                buf.append(value, passage.from, m.from)
                buf.append(markerStart(m))
                buf.append(value, m.from, m.to)
                buf.append(markerEnd(m))
                buf.append(value, m.to, passage.to)
            }
            else -> multipleMarkers(value, passage, buf)
        }
        return buf
    }

    private fun multipleMarkers(
        value: CharSequence,
        p: Passage,
        buf: StringBuilder,
    ) {
        val points = ArrayList<SlicePoint>(p.markers.size * 2)
        for (m in p.markers) {
            points.add(SlicePoint(PointType.START, m.from, m))
            points.add(SlicePoint(PointType.END, m.to, m))
        }
        points.sort()

        val markerStack = ArrayList<OffsetRange>()
        var at = p.from
        for (slicePoint in points) {
            buf.append(value, at, slicePoint.offset)
            val currentMarker = slicePoint.marker
            when (slicePoint.type) {
                PointType.START -> {
                    markerStack.add(currentMarker)
                    buf.append(markerStart(currentMarker))
                }
                PointType.END -> {
                    val markerIndex = markerStack.lastIndexOf(currentMarker)
                    if (markerIndex >= 0) {
                        for (k in markerIndex until markerStack.size) {
                            buf.append(markerEnd(markerStack[k]))
                        }
                        markerStack.removeAt(markerIndex)
                        for (k in markerIndex until markerStack.size) {
                            buf.append(markerStart(markerStack[k]))
                        }
                    }
                }
            }
            at = slicePoint.offset
        }
        if (at < p.to) {
            buf.append(value, at, p.to)
        }
    }
}
