package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.PriorityQueue
import com.oddlyclever.kucene.store.index.ConjunctionUtils
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.TwoPhaseIterator

/**
 * Positional stream enumerating matching `[startPosition, endPosition)` spans document-by-document,
 * matching Apache Lucene's `org.apache.lucene.queries.spans.Spans`.
 */
public abstract class Spans : DocIdSetIterator() {
    /**
     * Advances to the next span start position in the current document, or returns
     * [NO_MORE_POSITIONS] when exhausted.
     */
    public abstract fun nextStartPosition(): Int

    /** Returns the start position of the current span (`-1` before first, [NO_MORE_POSITIONS] at end). */
    public abstract fun startPosition(): Int

    /** Returns the end position of the current span (`-1` before first, [NO_MORE_POSITIONS] at end). */
    public abstract fun endPosition(): Int

    /** Returns the sloppy width of the current span (`0` for adjacent or single-term spans). */
    public abstract fun width(): Int

    /** Delivers leaf term/payload occurrences contributing to the current span to [collector]. */
    public abstract fun collect(collector: SpanCollector)

    /** Returns an estimate of position iteration work per candidate document. */
    public abstract fun positionsCost(): Float

    /** Optionally exposes a two-phase iterator for delayed position verification. */
    public open fun asTwoPhaseIterator(): TwoPhaseIterator? = null

    /** Hook invoked by [SpanScorer] once per document prior to iterating spans. */
    public open fun doStartCurrentDoc() {}

    /** Hook invoked by [SpanScorer] for each scored span within the current document. */
    public open fun doCurrentSpans() {}

    public companion object {
        /** Sentinel returned by [nextStartPosition] and [startPosition]/[endPosition] when exhausted. */
        public const val NO_MORE_POSITIONS: Int = Int.MAX_VALUE
    }
}

/**
 * Filtering decorator over another [Spans] stream allowing subclasses to accept, reject, or abort
 * per candidate span via [accept], matching Apache Lucene's
 * `org.apache.lucene.queries.spans.FilterSpans`.
 */
public abstract class FilterSpans(
    protected val input: Spans,
) : Spans() {
    /** Status returned by [accept] for the current candidate span. */
    public enum class AcceptStatus {
        /** Accept this span as a match. */
        YES,

        /** Skip this span and continue checking subsequent spans in the current document. */
        NO,

        /** Skip this span and advance directly to the next document. */
        NO_MORE_IN_CURRENT_DOC,
    }

    private var atFirstInCurrentDoc: Boolean = false
    private var startPos: Int = -1

    /** Evaluates the current span positioned on [candidate]. */
    protected abstract fun accept(candidate: Spans): AcceptStatus

    final override fun nextDoc(): Int {
        while (true) {
            val doc = input.nextDoc()
            if (doc == NO_MORE_DOCS) {
                return NO_MORE_DOCS
            }
            if (twoPhaseCurrentDocMatches()) {
                return doc
            }
        }
    }

    final override fun advance(target: Int): Int {
        var doc = input.advance(target)
        while (doc != NO_MORE_DOCS) {
            if (twoPhaseCurrentDocMatches()) {
                break
            }
            doc = input.nextDoc()
        }
        return doc
    }

    final override fun docID(): Int = input.docID()

    final override fun nextStartPosition(): Int {
        if (atFirstInCurrentDoc) {
            atFirstInCurrentDoc = false
            return startPos
        }
        while (true) {
            startPos = input.nextStartPosition()
            if (startPos == NO_MORE_POSITIONS) {
                return NO_MORE_POSITIONS
            }
            when (accept(input)) {
                AcceptStatus.YES -> return startPos
                AcceptStatus.NO -> continue
                AcceptStatus.NO_MORE_IN_CURRENT_DOC -> {
                    startPos = NO_MORE_POSITIONS
                    return NO_MORE_POSITIONS
                }
            }
        }
    }

    final override fun startPosition(): Int = if (atFirstInCurrentDoc) -1 else startPos

    final override fun endPosition(): Int = when {
        atFirstInCurrentDoc -> -1
        startPos != NO_MORE_POSITIONS -> input.endPosition()
        else -> NO_MORE_POSITIONS
    }

    override fun width(): Int = input.width()

    override fun collect(collector: SpanCollector): Unit = input.collect(collector)

    final override fun cost(): Long = input.cost()

    override fun positionsCost(): Float = input.positionsCost()

    final override fun asTwoPhaseIterator(): TwoPhaseIterator {
        val innerTpi = input.asTwoPhaseIterator()
        return if (innerTpi != null) {
            object : TwoPhaseIterator(innerTpi.approximation()) {
                override fun matches(): Boolean = innerTpi.matches() && twoPhaseCurrentDocMatches()
                override fun matchCost(): Float = innerTpi.matchCost()
            }
        } else {
            object : TwoPhaseIterator(input) {
                override fun matches(): Boolean = twoPhaseCurrentDocMatches()
                override fun matchCost(): Float = input.positionsCost()
            }
        }
    }

    private fun twoPhaseCurrentDocMatches(): Boolean {
        atFirstInCurrentDoc = false
        startPos = input.nextStartPosition()
        while (startPos != NO_MORE_POSITIONS) {
            when (accept(input)) {
                AcceptStatus.YES -> {
                    atFirstInCurrentDoc = true
                    return true
                }
                AcceptStatus.NO -> startPos = input.nextStartPosition()
                AcceptStatus.NO_MORE_IN_CURRENT_DOC -> {
                    startPos = NO_MORE_POSITIONS
                    return false
                }
            }
        }
        return false
    }
}

/**
 * [Spans] implementation wrapping a term's positional [PostingsEnum], matching Apache Lucene's
 * `org.apache.lucene.queries.spans.TermSpans`.
 */
public open class TermSpans(
    public val postings: PostingsEnum,
    public val field: String,
    public val term: String,
    private val positionsCost: Float = 1f,
) : Spans() {
    protected var doc: Int = -1
    protected var freq: Int = 0
    protected var count: Int = 0
    protected var position: Int = -1
    protected var readPayload: Boolean = false

    override fun nextDoc(): Int {
        doc = postings.nextDoc()
        if (doc != NO_MORE_DOCS) {
            freq = postings.freq()
            count = 0
        }
        position = -1
        readPayload = false
        return doc
    }

    override fun advance(target: Int): Int {
        doc = postings.advance(target)
        if (doc != NO_MORE_DOCS) {
            freq = postings.freq()
            count = 0
        }
        position = -1
        readPayload = false
        return doc
    }

    override fun docID(): Int = doc

    override fun nextStartPosition(): Int {
        if (count == freq) {
            position = NO_MORE_POSITIONS
            return NO_MORE_POSITIONS
        }
        position = postings.nextPosition()
        count++
        readPayload = false
        return position
    }

    override fun startPosition(): Int = position

    override fun endPosition(): Int = when (position) {
        -1 -> -1
        NO_MORE_POSITIONS -> NO_MORE_POSITIONS
        else -> position + 1
    }

    override fun width(): Int = 0

    override fun cost(): Long = postings.cost()

    override fun positionsCost(): Float = positionsCost

    override fun collect(collector: SpanCollector) {
        if (!readPayload) {
            readPayload = true
        }
        collector.collectLeaf(postings, position, field, term)
    }
}

/**
 * Wrapper around a [Spans] iterator exposing its approximation and [TwoPhaseIterator] for
 * conjunction scheduling, matching Apache Lucene's `org.apache.lucene.queries.spans.SpanDisiWrapper`.
 */
public class SpanDisiWrapper(
    public val spans: Spans,
) {
    public val iterator: DocIdSetIterator = spans
    public val cost: Long = spans.cost()
    public val twoPhaseView: TwoPhaseIterator? = spans.asTwoPhaseIterator()
    public val approximation: DocIdSetIterator = twoPhaseView?.approximation() ?: spans
    public val matchCost: Float = twoPhaseView?.matchCost() ?: 0f
    public var doc: Int = -1
    public var next: SpanDisiWrapper? = null
    public var lastApproxMatchDoc: Int = -1
    public var lastApproxNonMatchDoc: Int = -1
}

/**
 * Ordered proximity [Spans] matching [subSpans] occurring in order with total gap width at most
 * [allowedSlop], matching Apache Lucene's `org.apache.lucene.queries.spans.NearSpansOrdered`.
 */
public open class NearSpansOrdered(
    public val allowedSlop: Int,
    public val subSpans: List<Spans>,
) : Spans() {
    init {
        require(allowedSlop >= 0) { "allowedSlop must be non-negative: $allowedSlop" }
        require(subSpans.isNotEmpty()) { "NearSpansOrdered requires at least one subSpan" }
    }

    private val conjunction: DocIdSetIterator =
        if (subSpans.size == 1) subSpans[0] else ConjunctionUtils.intersectIterators(subSpans)

    protected var matchStart: Int = -1
    protected var matchEnd: Int = -1
    protected var matchWidth: Int = -1
    private var atFirstInCurrentDoc: Boolean = true
    private var oneExhaustedInCurrentDoc: Boolean = false

    override fun docID(): Int = conjunction.docID()

    override fun nextDoc(): Int =
        if (conjunction.nextDoc() == NO_MORE_DOCS) NO_MORE_DOCS else toMatchDoc()

    override fun advance(target: Int): Int =
        if (conjunction.advance(target) == NO_MORE_DOCS) NO_MORE_DOCS else toMatchDoc()

    override fun cost(): Long = conjunction.cost()

    override fun positionsCost(): Float = subSpans.sumOf { it.positionsCost().toDouble() }.toFloat()

    override fun asTwoPhaseIterator(): TwoPhaseIterator =
        object : TwoPhaseIterator(conjunction) {
            override fun matches(): Boolean = twoPhaseCurrentDocMatches()
            override fun matchCost(): Float = positionsCost()
        }

    private fun toMatchDoc(): Int {
        while (true) {
            if (twoPhaseCurrentDocMatches()) {
                return docID()
            }
            if (conjunction.nextDoc() == NO_MORE_DOCS) {
                return NO_MORE_DOCS
            }
        }
    }

    private fun twoPhaseCurrentDocMatches(): Boolean {
        oneExhaustedInCurrentDoc = false
        while (subSpans[0].nextStartPosition() != NO_MORE_POSITIONS && !oneExhaustedInCurrentDoc) {
            if (stretchToOrder() && matchWidth <= allowedSlop) {
                atFirstInCurrentDoc = true
                return true
            }
        }
        return false
    }

    override fun nextStartPosition(): Int {
        if (atFirstInCurrentDoc) {
            atFirstInCurrentDoc = false
            return matchStart
        }
        oneExhaustedInCurrentDoc = false
        while (subSpans[0].nextStartPosition() != NO_MORE_POSITIONS && !oneExhaustedInCurrentDoc) {
            if (stretchToOrder() && matchWidth <= allowedSlop) {
                return matchStart
            }
        }
        matchStart = NO_MORE_POSITIONS
        matchEnd = NO_MORE_POSITIONS
        return NO_MORE_POSITIONS
    }

    private fun stretchToOrder(): Boolean {
        var prevSpans = subSpans[0]
        matchStart = prevSpans.startPosition()
        matchWidth = 0
        for (i in 1 until subSpans.size) {
            val spans = subSpans[i]
            while (spans.startPosition() < prevSpans.endPosition()) {
                spans.nextStartPosition()
            }
            if (spans.startPosition() == NO_MORE_POSITIONS) {
                oneExhaustedInCurrentDoc = true
                return false
            }
            matchWidth += spans.startPosition() - prevSpans.endPosition()
            prevSpans = spans
        }
        matchEnd = subSpans[subSpans.lastIndex].endPosition()
        return true
    }

    override fun startPosition(): Int = if (atFirstInCurrentDoc) -1 else matchStart

    override fun endPosition(): Int = if (atFirstInCurrentDoc) -1 else matchEnd

    override fun width(): Int = matchWidth

    override fun collect(collector: SpanCollector) {
        for (span in subSpans) {
            span.collect(collector)
        }
    }
}

/**
 * Unordered proximity [Spans] matching [subSpans] occurring in any order within [allowedSlop],
 * matching Apache Lucene's `org.apache.lucene.queries.spans.NearSpansUnordered`.
 */
public open class NearSpansUnordered(
    public val allowedSlop: Int,
    public val subSpans: List<Spans>,
) : Spans() {
    init {
        require(allowedSlop >= 0) { "allowedSlop must be non-negative: $allowedSlop" }
        require(subSpans.isNotEmpty()) { "NearSpansUnordered requires at least one subSpan" }
    }

    private val conjunction: DocIdSetIterator =
        if (subSpans.size == 1) subSpans[0] else ConjunctionUtils.intersectIterators(subSpans)

    private val spanWindow: PriorityQueue<Spans> = PriorityQueue(
        maxSize = subSpans.size,
        lessThan = PriorityQueue.LessThan { a, b ->
            val cmp = a.startPosition().compareTo(b.startPosition())
            if (cmp != 0) cmp < 0 else a.endPosition() < b.endPosition()
        },
    )

    private var totalSpanLength: Int = 0
    private var maxEndPosition: Int = -1
    private var atFirstInCurrentDoc: Boolean = true
    private var oneExhaustedInCurrentDoc: Boolean = false

    override fun docID(): Int = conjunction.docID()

    override fun nextDoc(): Int =
        if (conjunction.nextDoc() == NO_MORE_DOCS) NO_MORE_DOCS else toMatchDoc()

    override fun advance(target: Int): Int =
        if (conjunction.advance(target) == NO_MORE_DOCS) NO_MORE_DOCS else toMatchDoc()

    override fun cost(): Long = conjunction.cost()

    override fun positionsCost(): Float = subSpans.sumOf { it.positionsCost().toDouble() }.toFloat()

    override fun asTwoPhaseIterator(): TwoPhaseIterator =
        object : TwoPhaseIterator(conjunction) {
            override fun matches(): Boolean = twoPhaseCurrentDocMatches()
            override fun matchCost(): Float = positionsCost()
        }

    private fun toMatchDoc(): Int {
        while (true) {
            if (twoPhaseCurrentDocMatches()) {
                return docID()
            }
            if (conjunction.nextDoc() == NO_MORE_DOCS) {
                return NO_MORE_DOCS
            }
        }
    }

    private fun startDocument() {
        spanWindow.clear()
        totalSpanLength = 0
        maxEndPosition = -1
        for (spans in subSpans) {
            spans.nextStartPosition()
            spanWindow.add(spans)
            if (spans.endPosition() > maxEndPosition) {
                maxEndPosition = spans.endPosition()
            }
            totalSpanLength += spans.endPosition() - spans.startPosition()
        }
    }

    private fun nextPosition(): Boolean {
        val topSpans = spanWindow.top() ?: return false
        val oldLen = topSpans.endPosition() - topSpans.startPosition()
        val nextStartPos = topSpans.nextStartPosition()
        if (nextStartPos == NO_MORE_POSITIONS) {
            return false
        }
        totalSpanLength -= oldLen
        totalSpanLength += topSpans.endPosition() - topSpans.startPosition()
        if (topSpans.endPosition() > maxEndPosition) {
            maxEndPosition = topSpans.endPosition()
        }
        spanWindow.updateTop()
        return true
    }

    private fun atMatch(): Boolean {
        val top = spanWindow.top() ?: return false
        return (maxEndPosition - top.startPosition() - totalSpanLength) <= allowedSlop
    }

    private fun twoPhaseCurrentDocMatches(): Boolean {
        startDocument()
        while (true) {
            if (atMatch()) {
                atFirstInCurrentDoc = true
                oneExhaustedInCurrentDoc = false
                return true
            }
            if (!nextPosition()) {
                return false
            }
        }
    }

    override fun nextStartPosition(): Int {
        if (atFirstInCurrentDoc) {
            atFirstInCurrentDoc = false
            return spanWindow.top()?.startPosition() ?: NO_MORE_POSITIONS
        }
        while (true) {
            if (!nextPosition()) {
                oneExhaustedInCurrentDoc = true
                return NO_MORE_POSITIONS
            }
            if (atMatch()) {
                return spanWindow.top()?.startPosition() ?: NO_MORE_POSITIONS
            }
        }
    }

    override fun startPosition(): Int = when {
        atFirstInCurrentDoc -> -1
        oneExhaustedInCurrentDoc -> NO_MORE_POSITIONS
        else -> spanWindow.top()?.startPosition() ?: NO_MORE_POSITIONS
    }

    override fun endPosition(): Int = when {
        atFirstInCurrentDoc -> -1
        oneExhaustedInCurrentDoc -> NO_MORE_POSITIONS
        else -> maxEndPosition
    }

    override fun width(): Int {
        val top = spanWindow.top() ?: return 0
        return maxEndPosition - top.startPosition()
    }

    override fun collect(collector: SpanCollector) {
        for (spans in subSpans) {
            spans.collect(collector)
        }
    }
}

/**
 * Abstract [SpanQuery] base checking each candidate span of [match] via [acceptPosition],
 * matching Apache Lucene's `org.apache.lucene.queries.spans.SpanPositionCheckQuery`.
 */
public abstract class SpanPositionCheckQuery(
    public val match: SpanQuery,
) : SpanQuery {
    override val field: String
        get() = match.field

    /**
     * Evaluates the current span on [spans] and decides whether to accept, reject, or stop scanning
     * the current document.
     */
    public abstract fun acceptPosition(spans: Spans): FilterSpans.AcceptStatus
}

/**
 * Abstract weight producing per-segment [Spans] and [SpanScorer] instances, matching Apache Lucene's
 * `org.apache.lucene.queries.spans.SpanWeight`.
 */
public abstract class SpanWeight(
    public val query: SpanQuery,
    public val field: String,
) {
    /** Level of positional data needed when opening postings for [getSpans]. */
    public enum class Postings {
        /** Term positions only. */
        POSITIONS,

        /** Positions and per-occurrence payloads. */
        PAYLOADS,

        /** Positions, payloads, and character offsets. */
        OFFSETS,
    }

    /** Returns a [Spans] iterator positioned over [context] with [requiredPostings], or `null`. */
    public abstract fun getSpans(context: LeafReaderContext, requiredPostings: Postings): Spans?

    /** Returns a [SpanScorer] over [getSpans] for [context], or `null` if no matches exist. */
    public open fun scorer(context: LeafReaderContext): SpanScorer? =
        getSpans(context, Postings.POSITIONS)?.let { SpanScorer(it) }
}

/**
 * Basic [Scorable] over a [Spans] stream computing Lucene's sloppy span frequency
 * (`sum(1.0 / (1.0 + width))`), matching Apache Lucene's
 * `org.apache.lucene.queries.spans.SpanScorer`.
 */
public open class SpanScorer(
    public val spans: Spans,
    private val scoreFn: (Float) -> Float = { it },
) : Scorable() {
    private var freq: Float = 0f
    private var numMatches: Int = 0
    private var lastScoredDoc: Int = -1

    /** Current document ID from [spans]. */
    public open fun docID(): Int = spans.docID()

    /** Returns [spans] as the primary [DocIdSetIterator]. */
    public open fun iterator(): DocIdSetIterator = spans

    /** Returns any [TwoPhaseIterator] exposed by [spans]. */
    public open fun twoPhaseIterator(): TwoPhaseIterator? = spans.asTwoPhaseIterator()

    /** Accumulates sloppy span frequency across all spans in the current document. */
    protected fun setFreqCurrentDoc() {
        freq = 0f
        numMatches = 0
        spans.doStartCurrentDoc()
        var startPos = spans.nextStartPosition()
        while (startPos != Spans.NO_MORE_POSITIONS) {
            freq = f32((freq + 1.0 / (1.0 + spans.width())).toFloat())
            numMatches++
            spans.doCurrentSpans()
            startPos = spans.nextStartPosition()
        }
    }

    private fun ensureFreq() {
        val doc = spans.docID()
        if (lastScoredDoc != doc) {
            setFreqCurrentDoc()
            lastScoredDoc = doc
        }
    }

    /** Computes and returns the current document's score using [sloppyFreq]. */
    protected open fun scoreCurrentDoc(): Float = scoreFn(freq)

    override fun score(): Float {
        ensureFreq()
        return scoreCurrentDoc()
    }

    /** Returns the accumulated sloppy frequency for the current document. */
    public open fun sloppyFreq(): Float {
        ensureFreq()
        return freq
    }

    private companion object {
        private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())
    }
}
