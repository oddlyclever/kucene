package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.PriorityQueue
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.DocValues
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SortedDocValues
import kotlin.math.min

/**
 * Bounded [PriorityQueue] holding top-scoring [ScoreDoc] hits, ordering lowest score (and highest
 * document ID on ties) at the heap top, matching Apache Lucene's `org.apache.lucene.search.HitQueue`.
 */
public class HitQueue(
    size: Int,
    prePopulate: Boolean = false,
) : PriorityQueue<ScoreDoc>(
    maxSize = size,
    lessThan = LessThan { hitA, hitB ->
        val cmp = hitA.score.compareTo(hitB.score)
        if (cmp == 0) hitA.docId > hitB.docId else cmp < 0
    },
    sentinelObjectSupplier = if (prePopulate) {
        { ScoreDoc(docId = Int.MAX_VALUE, score = Float.NEGATIVE_INFINITY) }
    } else {
        { null }
    },
)

/**
 * Base class for [Collector]s accumulating top-ranked hits in a bounded [PriorityQueue], matching
 * Apache Lucene's `org.apache.lucene.search.TopDocsCollector`.
 */
public abstract class TopDocsCollector<T>(
    /** Bounded priority queue storing candidate top hits, or `null` when subclasses manage storage directly. */
    protected val pq: PriorityQueue<T>?,
) : Collector {

    /** Total number of matching hits observed so far. */
    @kotlin.jvm.JvmField
    protected var totalHits: Int = 0

    /** Whether [totalHits] is exact or a lower bound after dynamic pruning. */
    protected var totalHitsRelation: TotalHitsRelation = TotalHitsRelation.EqualTo

    /** Returns the total number of matching documents encountered by this collector. */
    public fun getTotalHits(): Int = totalHits

    /** Returns the number of valid entries currently retained inside [pq]. */
    protected open fun topDocsSize(): Int = min(totalHits, pq?.size() ?: 0)

    /** Converts a retained queue element into a [ScoreDoc]. */
    protected open fun toScoreDoc(entry: T): ScoreDoc = when (entry) {
        is ScoreDoc -> entry
        is FieldValueHitQueue.Entry -> entry.toScoreDoc()
        else -> throw UnsupportedOperationException("Override toScoreDoc for custom queue entry type")
    }

    /** Pops [howMany] hits from [pq] into [results] in descending rank order. */
    protected open fun populateResults(results: Array<ScoreDoc?>, howMany: Int) {
        val queue = checkNotNull(pq) { "pq is null; override populateResults" }
        for (i in howMany - 1 downTo 0) {
            val popped = queue.pop() ?: break
            results[i] = toScoreDoc(popped)
        }
    }

    /** Builds the final [TopDocs] from extracted [results] (or [EMPTY_TOPDOCS] when `results == null`). */
    protected open fun newTopDocs(results: List<ScoreDoc>?, start: Int): TopDocs =
        if (results == null) {
            EMPTY_TOPDOCS
        } else {
            TopDocs(totalHits = totalHits, scoreDocs = results, totalHitsRelation = totalHitsRelation)
        }

    /** Prunes the least competitive elements from [pq] until at most [keep] remain. */
    protected open fun pruneLeastCompetitiveHitsTo(keep: Int) {
        val queue = checkNotNull(pq) { "pq is null; override pruneLeastCompetitiveHitsTo" }
        for (i in (queue.size() - keep) downTo 1) {
            queue.pop()
        }
    }

    /** Returns all retained top hits in rank order. */
    public open fun topDocs(): TopDocs = topDocs(0, topDocsSize())

    /** Returns all retained top hits starting at zero-based offset [start]. */
    public open fun topDocs(start: Int): TopDocs = topDocs(start, topDocsSize())

    /** Returns up to [howMany] retained top hits starting at zero-based offset [start]. */
    public open fun topDocs(start: Int, howMany: Int): TopDocs {
        val size = topDocsSize()
        require(howMany >= 0) {
            "Number of hits requested must be >= 0 but value was $howMany"
        }
        require(start >= 0) {
            "Expected value of starting position between 0 and $size, got $start"
        }
        if (start >= size || howMany == 0) {
            return newTopDocs(null, start)
        }
        val actual = min(size - start, howMany)
        val results = arrayOfNulls<ScoreDoc>(actual)
        pruneLeastCompetitiveHitsTo(start + actual)
        populateResults(results, actual)
        return newTopDocs(List(actual) { results[it]!! }, start)
    }

    public companion object {
        /** Shared empty [TopDocs] returned when no hits fall in the requested range. */
        public val EMPTY_TOPDOCS: TopDocs = TopDocs(
            totalHits = 0,
            scoreDocs = emptyList(),
            totalHitsRelation = TotalHitsRelation.EqualTo,
        )
    }
}

/**
 * [FieldComparator] ranking hits by descending relevance score, matching Apache Lucene's
 * `FieldComparator.RelevanceComparator`.
 */
public class RelevanceComparator(numHits: Int) : SimpleFieldComparator<Float>() {
    private val scores = FloatArray(numHits)
    private var bottom: Float = 0f
    private var topValue: Float = 0f
    private var scorer: Scorable? = null

    override fun compare(slot1: Int, slot2: Int): Int =
        scores[slot2].compareTo(scores[slot1])

    override fun compareBottom(doc: Int): Int =
        checkNotNull(scorer).score().compareTo(bottom)

    override fun compareTop(doc: Int): Int =
        checkNotNull(scorer).score().compareTo(topValue)

    override fun copy(slot: Int, doc: Int) {
        scores[slot] = checkNotNull(scorer).score()
    }

    override fun doSetNextReader(context: LeafReaderContext) {}

    override fun setBottom(slot: Int) {
        bottom = scores[slot]
    }

    override fun setTopValue(value: Float) {
        topValue = value
    }

    override fun setScorer(scorer: Scorable) {
        this.scorer = scorer
    }

    override fun value(slot: Int): Float = scores[slot]

    override fun compareValues(first: Float, second: Float): Int =
        second.compareTo(first)
}

/**
 * [FieldComparator] ranking hits by ascending global document ID, matching Apache Lucene's
 * `org.apache.lucene.search.comparators.DocComparator`.
 */
public class DocComparator(numHits: Int) : SimpleFieldComparator<Int>() {
    private val docIds = IntArray(numHits)
    private var docBase: Int = 0
    private var bottom: Int = 0
    private var topValue: Int = 0

    override fun compare(slot1: Int, slot2: Int): Int =
        docIds[slot1].compareTo(docIds[slot2])

    override fun compareBottom(doc: Int): Int =
        bottom.compareTo(docBase + doc)

    override fun compareTop(doc: Int): Int =
        topValue.compareTo(docBase + doc)

    override fun copy(slot: Int, doc: Int) {
        docIds[slot] = docBase + doc
    }

    override fun doSetNextReader(context: LeafReaderContext) {
        docBase = context.docBase
    }

    override fun setBottom(slot: Int) {
        bottom = docIds[slot]
    }

    override fun setTopValue(value: Int) {
        topValue = value
    }

    override fun value(slot: Int): Int = docIds[slot]
}

/**
 * Base [FieldComparator] for single-valued numeric [NumericDocValues] fields with optional
 * competitive skipping/pruning state, matching Apache Lucene's
 * `org.apache.lucene.search.comparators.NumericComparator`.
 */
public abstract class NumericComparator<T : Number>(
    /** Indexed numeric doc-values field name. */
    protected val field: String,
    /** Fallback value substituted for documents lacking a numeric value in [field]. */
    protected val missingValue: T?,
    /** Whether hits are ordered in descending order. */
    protected val reverse: Boolean = false,
    /** Competitive skipping pruning mode. */
    protected val pruning: Pruning = Pruning.NONE,
) : SimpleFieldComparator<T>() {
    /** Whether this comparator is the sole sort criterion. */
    protected var singleSort: Boolean = false

    /** Whether competitive doc-id skipping is active. */
    protected var skippingEnabled: Boolean = pruning != Pruning.NONE

    /** Marks this comparator as the sole sort field, enabling competitive skipping optimizations. */
    override fun setSingleSort() {
        singleSort = true
    }

    /** Disables competitive doc-id skipping even when [pruning] was requested. */
    override fun disableSkipping() {
        skippingEnabled = false
    }
}

/**
 * [FieldComparator] ranking hits by ascending 32-bit integer [NumericDocValues], substituting
 * [missingValue] for missing values, matching Apache Lucene's
 * `org.apache.lucene.search.comparators.IntComparator`.
 */
public open class IntComparator(
    numHits: Int,
    field: String,
    missingValue: Int = 0,
    reverse: Boolean = false,
    pruning: Pruning = Pruning.NONE,
) : NumericComparator<Int>(field, missingValue, reverse, pruning) {
    private val values = IntArray(numHits)
    private var docValues: NumericDocValues = DocValues.emptyNumeric()
    private var bottom: Int = 0
    private var topValue: Int = 0
    private val fallback: Int = missingValue

    private fun getValueForDoc(doc: Int): Int =
        if (docValues.advanceExact(doc)) docValues.longValue().toInt() else fallback

    override fun compare(slot1: Int, slot2: Int): Int =
        values[slot1].compareTo(values[slot2])

    override fun compareBottom(doc: Int): Int =
        bottom.compareTo(getValueForDoc(doc))

    override fun compareTop(doc: Int): Int =
        topValue.compareTo(getValueForDoc(doc))

    override fun copy(slot: Int, doc: Int) {
        values[slot] = getValueForDoc(doc)
    }

    override fun doSetNextReader(context: LeafReaderContext) {
        docValues = DocValues.getNumeric(context.reader, field)
    }

    override fun setBottom(slot: Int) {
        bottom = values[slot]
    }

    override fun setTopValue(value: Int) {
        topValue = value
    }

    override fun value(slot: Int): Int = values[slot]
}

/**
 * [FieldComparator] ranking hits by ascending IEEE-754 `Float` stored as 32-bit raw bits in
 * [NumericDocValues], substituting [missingValue] for missing values, matching Apache Lucene's
 * `org.apache.lucene.search.comparators.FloatComparator`.
 */
public open class FloatComparator(
    numHits: Int,
    field: String,
    missingValue: Float = 0.0f,
    reverse: Boolean = false,
    pruning: Pruning = Pruning.NONE,
) : NumericComparator<Float>(field, missingValue, reverse, pruning) {
    private val values = FloatArray(numHits)
    private var docValues: NumericDocValues = DocValues.emptyNumeric()
    private var bottom: Float = 0.0f
    private var topValue: Float = 0.0f
    private val fallback: Float = missingValue

    private fun getValueForDoc(doc: Int): Float =
        if (docValues.advanceExact(doc)) Float.fromBits(docValues.longValue().toInt()) else fallback

    override fun compare(slot1: Int, slot2: Int): Int =
        values[slot1].compareTo(values[slot2])

    override fun compareBottom(doc: Int): Int =
        bottom.compareTo(getValueForDoc(doc))

    override fun compareTop(doc: Int): Int =
        topValue.compareTo(getValueForDoc(doc))

    override fun copy(slot: Int, doc: Int) {
        values[slot] = getValueForDoc(doc)
    }

    override fun doSetNextReader(context: LeafReaderContext) {
        docValues = DocValues.getNumeric(context.reader, field)
    }

    override fun setBottom(slot: Int) {
        bottom = values[slot]
    }

    override fun setTopValue(value: Float) {
        topValue = value
    }

    override fun value(slot: Int): Float = values[slot]
}

/**
 * [FieldComparator] ranking hits by ascending 64-bit integer [NumericDocValues], substituting
 * [missingValue] for missing values, matching Apache Lucene's
 * `org.apache.lucene.search.comparators.LongComparator`.
 */
public class LongComparator(
    numHits: Int,
    field: String,
    missingValue: Long = 0L,
    reverse: Boolean = false,
    pruning: Pruning = Pruning.NONE,
) : NumericComparator<Long>(field, missingValue, reverse, pruning) {
    private val values = LongArray(numHits)
    private var docValues: NumericDocValues = DocValues.emptyNumeric()
    private var bottom: Long = 0L
    private var topValue: Long = 0L
    private val fallback: Long = missingValue

    private fun getValueForDoc(doc: Int): Long =
        if (docValues.advanceExact(doc)) docValues.longValue() else fallback

    override fun compare(slot1: Int, slot2: Int): Int =
        values[slot1].compareTo(values[slot2])

    override fun compareBottom(doc: Int): Int =
        bottom.compareTo(getValueForDoc(doc))

    override fun compareTop(doc: Int): Int =
        topValue.compareTo(getValueForDoc(doc))

    override fun copy(slot: Int, doc: Int) {
        values[slot] = getValueForDoc(doc)
    }

    override fun doSetNextReader(context: LeafReaderContext) {
        docValues = DocValues.getNumeric(context.reader, field)
    }

    override fun setBottom(slot: Int) {
        bottom = values[slot]
    }

    override fun setTopValue(value: Long) {
        topValue = value
    }

    override fun value(slot: Int): Long = values[slot]
}

/**
 * [FieldComparator] ranking hits by ascending IEEE-754 `Double` stored as raw 64-bit bits in
 * [NumericDocValues], substituting [missingValue] for missing values, matching Apache Lucene's
 * `org.apache.lucene.search.comparators.DoubleComparator`.
 */
public class DoubleComparator(
    numHits: Int,
    field: String,
    missingValue: Double = 0.0,
    reverse: Boolean = false,
    pruning: Pruning = Pruning.NONE,
) : NumericComparator<Double>(field, missingValue, reverse, pruning) {
    private val values = DoubleArray(numHits)
    private var docValues: NumericDocValues = DocValues.emptyNumeric()
    private var bottom: Double = 0.0
    private var topValue: Double = 0.0
    private val fallback: Double = missingValue

    private fun getValueForDoc(doc: Int): Double =
        if (docValues.advanceExact(doc)) Double.fromBits(docValues.longValue()) else fallback

    override fun compare(slot1: Int, slot2: Int): Int =
        values[slot1].compareTo(values[slot2])

    override fun compareBottom(doc: Int): Int =
        bottom.compareTo(getValueForDoc(doc))

    override fun compareTop(doc: Int): Int =
        topValue.compareTo(getValueForDoc(doc))

    override fun copy(slot: Int, doc: Int) {
        values[slot] = getValueForDoc(doc)
    }

    override fun doSetNextReader(context: LeafReaderContext) {
        docValues = DocValues.getNumeric(context.reader, field)
    }

    override fun setBottom(slot: Int) {
        bottom = values[slot]
    }

    override fun setTopValue(value: Double) {
        topValue = value
    }

    override fun value(slot: Int): Double = values[slot]
}

/**
 * [FieldComparator] ranking hits in unsigned UTF-8 byte order over single-valued [SortedDocValues]
 * with competitive skipping hooks, matching Apache Lucene's
 * `org.apache.lucene.search.comparators.TermOrdValComparator`.
 */
public open class TermOrdValComparator(
    numHits: Int,
    private val field: String,
    sortMissingLast: Boolean = false,
    private val reverse: Boolean = false,
    private val pruning: Pruning = Pruning.NONE,
) : SimpleFieldComparator<ByteArray?>() {
    private val values = arrayOfNulls<ByteArray>(numHits)
    private var docValues: SortedDocValues = DocValues.emptySorted()
    private var bottom: ByteArray? = null
    private var topValue: ByteArray? = null
    private val missingSortCmp: Int = if (sortMissingLast) 1 else -1
    private var singleSort: Boolean = false
    private var skippingEnabled: Boolean = pruning != Pruning.NONE

    /** Enables single-sort skipping optimizations. */
    override fun setSingleSort() {
        singleSort = true
    }

    /** Disables competitive doc-id skipping. */
    override fun disableSkipping() {
        skippingEnabled = false
    }

    private fun getValueForDoc(doc: Int): ByteArray? =
        if (docValues.advanceExact(doc)) docValues.stringValue().encodeToByteArray() else null

    override fun compare(slot1: Int, slot2: Int): Int =
        compareValues(values[slot1], values[slot2])

    override fun compareBottom(doc: Int): Int =
        compareValues(bottom, getValueForDoc(doc))

    override fun compareTop(doc: Int): Int =
        compareValues(topValue, getValueForDoc(doc))

    override fun copy(slot: Int, doc: Int) {
        values[slot] = getValueForDoc(doc)
    }

    override fun doSetNextReader(context: LeafReaderContext) {
        docValues = DocValues.getSorted(context.reader, field)
    }

    override fun setBottom(slot: Int) {
        bottom = values[slot]
    }

    override fun setTopValue(value: ByteArray?) {
        topValue = value
    }

    override fun value(slot: Int): ByteArray? = values[slot]

    override fun compareValues(first: ByteArray?, second: ByteArray?): Int {
        if (first == null) {
            return if (second == null) 0 else missingSortCmp
        } else if (second == null) {
            return -missingSortCmp
        }
        val limit = min(first.size, second.size)
        for (i in 0 until limit) {
            val diff = (first[i].toInt() and 0xFF) - (second[i].toInt() and 0xFF)
            if (diff != 0) return diff
        }
        return first.size.compareTo(second.size)
    }
}

/**
 * [FieldComparator] ranking hits by unsigned byte order over [BinaryDocValues], matching Apache
 * Lucene's `FieldComparator.TermValComparator`.
 */
public open class TermValComparator(
    numHits: Int,
    private val field: String,
    sortMissingLast: Boolean = false,
) : SimpleFieldComparator<ByteArray?>() {
    private val values = arrayOfNulls<ByteArray>(numHits)
    private var docValues: BinaryDocValues = DocValues.emptyBinary()
    private var bottom: ByteArray? = null
    private var topValue: ByteArray? = null
    private val missingSortCmp: Int = if (sortMissingLast) 1 else -1

    private fun getValueForDoc(doc: Int): ByteArray? =
        if (docValues.advanceExact(doc)) docValues.binaryValue() else null

    override fun compare(slot1: Int, slot2: Int): Int =
        compareValues(values[slot1], values[slot2])

    override fun compareBottom(doc: Int): Int =
        compareValues(bottom, getValueForDoc(doc))

    override fun compareTop(doc: Int): Int =
        compareValues(topValue, getValueForDoc(doc))

    override fun copy(slot: Int, doc: Int) {
        values[slot] = getValueForDoc(doc)?.copyOf()
    }

    /** Retrieves the [BinaryDocValues] for [field] in [context]. */
    protected open fun getBinaryDocValues(context: LeafReaderContext, field: String): BinaryDocValues =
        DocValues.getBinary(context.reader, field)

    override fun doSetNextReader(context: LeafReaderContext) {
        docValues = getBinaryDocValues(context, field)
    }

    override fun setBottom(slot: Int) {
        bottom = values[slot]
    }

    override fun setTopValue(value: ByteArray?) {
        topValue = value
    }

    override fun value(slot: Int): ByteArray? = values[slot]

    override fun compareValues(first: ByteArray?, second: ByteArray?): Int {
        if (first == null) {
            return if (second == null) 0 else missingSortCmp
        } else if (second == null) {
            return -missingSortCmp
        }
        val limit = min(first.size, second.size)
        for (i in 0 until limit) {
            val diff = (first[i].toInt() and 0xFF) - (second[i].toInt() and 0xFF)
            if (diff != 0) return diff
        }
        return first.size.compareTo(second.size)
    }
}

/**
 * [FieldComparator] ranking hits in unsigned UTF-8 byte order over single-valued
 * [SortedDocValues], matching Apache Lucene's string sort ordering (`TermOrdValComparator`).
 */
public open class StringValComparator(
    numHits: Int,
    private val field: String,
    sortMissingLast: Boolean = false,
) : SimpleFieldComparator<String?>() {
    private val values = arrayOfNulls<String>(numHits)
    private var docValues: SortedDocValues = DocValues.emptySorted()
    private var bottom: String? = null
    private var topValue: String? = null
    private val missingSortCmp: Int = if (sortMissingLast) 1 else -1

    private fun getValueForDoc(doc: Int): String? =
        if (docValues.advanceExact(doc)) docValues.stringValue() else null

    override fun compare(slot1: Int, slot2: Int): Int =
        compareValues(values[slot1], values[slot2])

    override fun compareBottom(doc: Int): Int =
        compareValues(bottom, getValueForDoc(doc))

    override fun compareTop(doc: Int): Int =
        compareValues(topValue, getValueForDoc(doc))

    override fun copy(slot: Int, doc: Int) {
        values[slot] = getValueForDoc(doc)
    }

    /** Retrieves the [SortedDocValues] for [field] in [context]. */
    protected open fun getSortedDocValues(context: LeafReaderContext, field: String): SortedDocValues =
        DocValues.getSorted(context.reader, field)

    override fun doSetNextReader(context: LeafReaderContext) {
        docValues = getSortedDocValues(context, field)
    }

    override fun setBottom(slot: Int) {
        bottom = values[slot]
    }

    override fun setTopValue(value: String?) {
        topValue = value
    }

    override fun value(slot: Int): String? = values[slot]

    override fun compareValues(first: String?, second: String?): Int {
        if (first == null) {
            return if (second == null) 0 else missingSortCmp
        } else if (second == null) {
            return -missingSortCmp
        }
        return compareStringsUtf8(first, second)
    }
}

/**
 * Instantiates a [FieldComparator] for this [SortField] with queue capacity [numHits] and competitive
 * [pruning] mode, matching Apache Lucene's `SortField.getComparator`.
 */
public fun SortField.getComparator(
    numHits: Int,
    pruning: Pruning = Pruning.NONE,
): FieldComparator<*> = when (this) {
    is NonPruningSortField -> delegate.getComparator(numHits, Pruning.NONE)
    is SortField.Score -> RelevanceComparator(numHits)
    is SortField.Doc -> DocComparator(numHits)
    is SortField.Numeric -> LongComparator(numHits, field, missingValue)
    is SortField.DoubleField -> DoubleComparator(numHits, field, missingValue)
    is SortField.StringField -> StringValComparator(numHits, field, missingLast)
    is SortField.Binary -> TermValComparator(numHits, field, missingLast)
    is SortField.Custom -> comparatorSource.newComparator(field, numHits, pruning, reverse)
    else -> throw UnsupportedOperationException("No standalone FieldComparator for sort field: $this")
}

/**
 * Bounded [PriorityQueue] sorting hits by one or more [SortField]s using per-slot
 * [FieldComparator]s, matching Apache Lucene's `org.apache.lucene.search.FieldValueHitQueue`.
 */
public class FieldValueHitQueue<T : FieldValueHitQueue.Entry> private constructor(
    private val fields: List<SortField>,
    size: Int,
    private val comparators: List<FieldComparator<*>>,
    private val reverseMul: IntArray,
) : PriorityQueue<T>(
    maxSize = size,
    lessThan = LessThan { hitA, hitB ->
        for (i in comparators.indices) {
            val c = reverseMul[i] * comparators[i].compare(hitA.slot, hitB.slot)
            if (c != 0) {
                return@LessThan c > 0
            }
        }
        hitA.doc > hitB.doc
    },
) {

    /**
     * Queue entry recording the document ID, optional score, and assigned [FieldComparator] slot,
     * matching Apache Lucene's `FieldValueHitQueue.Entry`.
     */
    public open class Entry(
        /** Slot index assigned to this entry in each [FieldComparator]. */
        public var slot: Int,
        /** Global document ID. */
        public var doc: Int,
        /** Document score (`Double.NaN` when scores are not requested). */
        public var score: Double = Double.NaN,
    ) {
        /** Projects this entry onto a [ScoreDoc] with the same [doc] and [score]. */
        public fun toScoreDoc(): ScoreDoc = ScoreDoc(docId = doc, score = score.toFloat())

        override fun toString(): String = "slot:$slot doc=$doc score=$score"
    }

    /** Returns the [FieldComparator] instances evaluating each sort field. */
    public fun getComparators(): List<FieldComparator<*>> = comparators

    /** Returns the per-field sign multipliers (`-1` when reversed, `1` otherwise). */
    public fun getReverseMul(): IntArray = reverseMul

    /** Opens [LeafFieldComparator] instances for segment [context]. */
    public fun getComparators(context: LeafReaderContext): List<LeafFieldComparator> =
        comparators.map { it.getLeafComparator(context) }

    /** Builds a [FieldDoc] populated with the extracted sort values stored for [entry]. */
    public fun fillFields(entry: Entry): FieldDoc {
        val values = List(comparators.size) { i -> comparators[i].value(entry.slot) }
        return FieldDoc(docId = entry.doc, score = entry.score.toFloat(), fields = values)
    }

    /** Returns the [SortField]s driving this hit queue. */
    public fun getFields(): List<SortField> = fields

    public companion object {
        /**
         * Creates a [FieldValueHitQueue] ordered by [fields] retaining up to [size] hits.
         *
         * @throws IllegalArgumentException if [fields] is empty or [size] is negative.
         */
        public fun <T : Entry> create(fields: List<SortField>, size: Int): FieldValueHitQueue<T> {
            require(fields.isNotEmpty()) { "Sort must contain at least one field" }
            val numComparators = fields.size
            val reverseMul = IntArray(numComparators)
            val comparators = List(numComparators) { i ->
                val sf = fields[i]
                reverseMul[i] = if (sf.reverse) -1 else 1
                val pruning = when {
                    i != 0 -> Pruning.NONE
                    numComparators > 1 -> Pruning.GREATER_THAN
                    else -> Pruning.GREATER_THAN_OR_EQUAL
                }
                sf.getComparator(size, pruning)
            }
            return FieldValueHitQueue(
                fields = fields.toList(),
                size = size,
                comparators = comparators,
                reverseMul = reverseMul,
            )
        }
    }
}
