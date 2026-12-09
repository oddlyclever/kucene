package com.oddlyclever.kucene.store.index

/**
 * Splits iteration over an expensive filter or phrase/block check into a cheap superset
 * [approximation] and per-document confirmation via [matches], matching Apache Lucene's
 * `org.apache.lucene.search.TwoPhaseIterator`.
 */
public abstract class TwoPhaseIterator protected constructor(
    /** Underlying superset [DocIdSetIterator] returned by [approximation]. */
    protected val approximation: DocIdSetIterator,
) {
    /**
     * Returns an approximation iterating a superset of matching documents; each candidate must be
     * verified with [matches].
     */
    public open fun approximation(): DocIdSetIterator = approximation

    /**
     * Returns `true` if the document currently positioned on [approximation] is a true match.
     * Should only be called when [approximation] is positioned at a valid doc ID.
     */
    public abstract fun matches(): Boolean

    /**
     * Returns an estimate of the cost of calling [matches] for a single candidate document. Must be
     * positive.
     */
    public abstract fun matchCost(): Float

    /**
     * Returns one past the end of a consecutive matching run known to contain `approximation().docID()`,
     * or `approximation().docID()` by default when no bulk run can be proven.
     */
    public open fun docIDRunEnd(): Int = approximation().docID()

    /**
     * Populates [bitSet] with all confirmed matching docs in `[approximation().docID(), upTo)` at
     * bit `doc - offset`, leaving [approximation] positioned at the first doc `>= upTo`.
     */
    public open fun intoBitSet(upTo: Int, bitSet: FixedBitSet, offset: Int) {
        val approx = approximation()
        var doc = approx.docID()
        while (doc < upTo) {
            if (matches()) {
                bitSet.set(doc - offset)
            }
            doc = approx.nextDoc()
        }
    }

    /**
     * Clears bits in [bitSet] (for docs in `[offset, min(upTo, offset + bitSet.length))`) where
     * [approximation] does not contain `offset + i` or [matches] returns `false`, advancing
     * [approximation] to at least [upTo].
     */
    public open fun applyMask(upTo: Int, bitSet: FixedBitSet, offset: Int) {
        val approx = approximation()
        val upperBound = minOf(bitSet.length, upTo - offset)
        var i = bitSet.nextSetBit(0)
        while (i >= 0 && i < upperBound) {
            val doc = offset + i
            var approxDoc = approx.docID()
            if (approxDoc < doc) {
                approxDoc = approx.advance(doc)
            }
            if (approxDoc != doc || !matches()) {
                bitSet.clear(i)
            }
            i = if (i + 1 >= bitSet.length) -1 else bitSet.nextSetBit(i + 1)
        }
        if (approx.docID() < upTo) {
            approx.advance(upTo)
        }
    }

    internal class TwoPhaseIteratorAsDocIdSetIterator(
        val twoPhaseIterator: TwoPhaseIterator,
    ) : FilterDocIdSetIterator(twoPhaseIterator.approximation()) {
        override fun nextDoc(): Int = doNext(`in`.nextDoc())

        override fun advance(target: Int): Int = doNext(`in`.advance(target))

        private fun doNext(initialDoc: Int): Int {
            var doc = initialDoc
            while (true) {
                if (doc == NO_MORE_DOCS) {
                    return NO_MORE_DOCS
                } else if (twoPhaseIterator.matches()) {
                    return doc
                }
                doc = `in`.nextDoc()
            }
        }
    }

    public companion object {
        /**
         * Returns a [DocIdSetIterator] view that advances [TwoPhaseIterator.approximation] and
         * confirms every doc with [TwoPhaseIterator.matches].
         */
        public fun asDocIdSetIterator(twoPhaseIterator: TwoPhaseIterator): DocIdSetIterator =
            TwoPhaseIteratorAsDocIdSetIterator(twoPhaseIterator)

        /**
         * Returns the wrapped [TwoPhaseIterator] if [iterator] was created via [asDocIdSetIterator],
         * or `null` otherwise.
         */
        public fun unwrap(iterator: DocIdSetIterator): TwoPhaseIterator? =
            (iterator as? TwoPhaseIteratorAsDocIdSetIterator)?.twoPhaseIterator
    }
}

/**
 * Wrapper around a [DocIdSetIterator] and optional [TwoPhaseIterator] managed inside
 * [DisiPriorityQueue] and [DisjunctionDISIApproximation], matching Apache Lucene's
 * `org.apache.lucene.search.DisiWrapper`.
 */
public open class DisiWrapper(
    /** Wrapped full iterator (two-phase verified if [twoPhaseView] is present). */
    public val iterator: DocIdSetIterator,
    /** Extracted two-phase view if supported by [iterator], or `null`. */
    public val twoPhaseView: TwoPhaseIterator? = TwoPhaseIterator.unwrap(iterator),
    /** Optional scoring weight multiplier (defaults to `1f`). */
    public val weight: Float = 1f,
) {
    /** Creates a [DisiWrapper] directly from a [twoPhaseView]. */
    public constructor(
        twoPhaseView: TwoPhaseIterator,
        weight: Float = 1f,
    ) : this(TwoPhaseIterator.asDocIdSetIterator(twoPhaseView), twoPhaseView, weight)

    /** Underlying [PostingsEnum] if [iterator] is one, else `null`. */
    public val postingsEnum: PostingsEnum? = iterator as? PostingsEnum

    /** Estimated cost reported by [iterator]. */
    public val cost: Long = iterator.cost()

    /** Iteration approximation: `twoPhaseView.approximation()` when present, else [iterator]. */
    public val approximation: DocIdSetIterator = twoPhaseView?.approximation() ?: iterator

    /** Two-phase match cost when [twoPhaseView] is non-null, or `0f` otherwise. */
    public val matchCost: Float = twoPhaseView?.matchCost() ?: 0f

    /** Current doc ID cached for heap ordering (`-1` initially). */
    public var doc: Int = -1

    /** Intrusive linked-list pointer populated by [DisiPriorityQueue.topList]. */
    public var next: DisiWrapper? = null

    /** Scaled upper-bound score scratch slot used by block-max/WAND scorers. */
    public var scaledMaxScore: Long = 0L

    /** Window upper-bound score scratch slot used by max-score bulk scorers. */
    public var maxWindowScore: Float = 0f
}

/**
 * Specialized min-heap of [DisiWrapper]s ordered by ascending [DisiWrapper.doc], matching Apache
 * Lucene's `org.apache.lucene.search.DisiPriorityQueue`.
 */
public sealed class DisiPriorityQueue : Iterable<DisiWrapper> {
    /** Returns the number of entries currently in the queue. */
    public abstract fun size(): Int

    /** Returns the minimum-doc entry in the queue, or `null` if empty. */
    public abstract fun top(): DisiWrapper?

    /** Returns the second smallest entry in the queue, or `null` if fewer than 2 entries exist. */
    public abstract fun top2(): DisiWrapper?

    /**
     * Links and returns a singly-linked list (`next`) of all entries currently positioned on the
     * minimum doc ID, or `null` if empty.
     */
    public abstract fun topList(): DisiWrapper?

    /** Adds [entry] to this queue and returns the current top entry. */
    public abstract fun add(entry: DisiWrapper): DisiWrapper

    /** Bulk-adds `entries[offset until offset + len)` into the queue. */
    public open fun addAll(entries: Array<DisiWrapper>, offset: Int, len: Int) {
        for (i in 0 until len) {
            add(entries[offset + i])
        }
    }

    /** Removes and returns the top entry, or `null` if empty. */
    public abstract fun pop(): DisiWrapper?

    /** Rebalances the heap after mutating `top().doc` and returns the new top entry. */
    public abstract fun updateTop(): DisiWrapper?

    /** Replaces the top entry with [topReplacement], rebalances, and returns the new top entry. */
    public abstract fun updateTop(topReplacement: DisiWrapper): DisiWrapper?

    /** Removes all entries from this queue. */
    public abstract fun clear()

    public companion object {
        /** Creates a [DisiPriorityQueue] specialized for up to [maxSize] entries. */
        public fun ofMaxSize(maxSize: Int): DisiPriorityQueue =
            if (maxSize <= 2) DisiPriorityQueue2() else DisiPriorityQueueN(maxSize)
    }
}

/**
 * Specialized [DisiPriorityQueue] storing at most 2 entries without heap indexing, matching Apache
 * Lucene's `org.apache.lucene.search.DisiPriorityQueue2`.
 */
public class DisiPriorityQueue2 internal constructor() : DisiPriorityQueue() {
    private var topEntry: DisiWrapper? = null
    private var top2Entry: DisiWrapper? = null

    override fun iterator(): Iterator<DisiWrapper> = when {
        top2Entry != null -> listOf(topEntry!!, top2Entry!!).iterator()
        topEntry != null -> listOf(topEntry!!).iterator()
        else -> emptyList<DisiWrapper>().iterator()
    }

    override fun size(): Int = if (top2Entry == null) (if (topEntry == null) 0 else 1) else 2

    override fun top(): DisiWrapper? = topEntry

    override fun top2(): DisiWrapper? = top2Entry

    override fun topList(): DisiWrapper? {
        val t1 = topEntry ?: return null
        t1.next = null
        var list = t1
        val t2 = top2Entry
        if (t2 != null && t1.doc == t2.doc) {
            t2.next = list
            list = t2
        }
        return list
    }

    override fun add(entry: DisiWrapper): DisiWrapper {
        if (topEntry == null) {
            topEntry = entry
            return entry
        } else if (top2Entry == null) {
            top2Entry = entry
            return updateTop()!!
        } else {
            throw IllegalStateException(
                "Trying to add a 3rd element to a DisiPriorityQueue configured with a max size of 2",
            )
        }
    }

    override fun pop(): DisiWrapper? {
        val ret = topEntry
        topEntry = top2Entry
        top2Entry = null
        return ret
    }

    override fun updateTop(): DisiWrapper? {
        val t1 = topEntry
        val t2 = top2Entry
        if (t1 != null && t2 != null && t2.doc < t1.doc) {
            topEntry = t2
            top2Entry = t1
        }
        return topEntry
    }

    override fun updateTop(topReplacement: DisiWrapper): DisiWrapper? {
        topEntry = topReplacement
        return updateTop()
    }

    override fun clear() {
        topEntry = null
        top2Entry = null
    }
}

/**
 * Array-backed 0-based binary min-heap [DisiPriorityQueue] matching Apache Lucene's
 * `org.apache.lucene.search.DisiPriorityQueueN`.
 */
public class DisiPriorityQueueN internal constructor(
    maxSize: Int,
) : DisiPriorityQueue() {
    private val heap: Array<DisiWrapper?> = arrayOfNulls(maxSize)
    private var heapSize: Int = 0

    override fun size(): Int = heapSize

    override fun top(): DisiWrapper? = heap[0]

    override fun top2(): DisiWrapper? = when (heapSize) {
        0, 1 -> null
        2 -> heap[1]
        else -> {
            val h1 = heap[1]!!
            val h2 = heap[2]!!
            if (h1.doc <= h2.doc) h1 else h2
        }
    }

    override fun topList(): DisiWrapper? {
        if (heapSize == 0) return null
        var list = heap[0]!!
        list.next = null
        if (heapSize >= 3) {
            list = collectTopList(list, 1)
            list = collectTopList(list, 2)
        } else if (heapSize == 2 && heap[1]!!.doc == list.doc) {
            list = prepend(heap[1]!!, list)
        }
        return list
    }

    private fun prepend(w1: DisiWrapper, w2: DisiWrapper): DisiWrapper {
        w1.next = w2
        return w1
    }

    private fun collectTopList(initialList: DisiWrapper, i: Int): DisiWrapper {
        var list = initialList
        val w = heap[i]!!
        if (w.doc == list.doc) {
            list = prepend(w, list)
            val left = leftNode(i)
            val right = rightNode(left)
            if (right < heapSize) {
                list = collectTopList(list, left)
                list = collectTopList(list, right)
            } else if (left < heapSize && heap[left]!!.doc == list.doc) {
                list = prepend(heap[left]!!, list)
            }
        }
        return list
    }

    override fun add(entry: DisiWrapper): DisiWrapper {
        val currentSize = heapSize
        heap[currentSize] = entry
        upHeap(currentSize)
        heapSize = currentSize + 1
        return heap[0]!!
    }

    override fun addAll(entries: Array<DisiWrapper>, offset: Int, len: Int) {
        if (len == 0) return
        if (heapSize + len > heap.size) {
            throw IndexOutOfBoundsException(
                "Cannot add $len elements to a queue with remaining capacity ${heap.size - heapSize}",
            )
        }
        for (i in 0 until len) {
            heap[heapSize + i] = entries[offset + i]
        }
        heapSize += len

        val firstLeafIndex = heapSize ushr 1
        for (rootIndex in firstLeafIndex - 1 downTo 0) {
            var parentIndex = rootIndex
            val parent = heap[parentIndex]!!
            while (parentIndex < firstLeafIndex) {
                var childIndex = leftNode(parentIndex)
                val rightChildIndex = rightNode(childIndex)
                var child = heap[childIndex]!!
                if (rightChildIndex < heapSize && heap[rightChildIndex]!!.doc < child.doc) {
                    child = heap[rightChildIndex]!!
                    childIndex = rightChildIndex
                }
                if (child.doc >= parent.doc) {
                    break
                }
                heap[parentIndex] = child
                parentIndex = childIndex
            }
            heap[parentIndex] = parent
        }
    }

    override fun pop(): DisiWrapper? {
        if (heapSize == 0) return null
        val result = heap[0]
        val newSize = --heapSize
        heap[0] = heap[newSize]
        heap[newSize] = null
        downHeap(newSize)
        return result
    }

    override fun updateTop(): DisiWrapper? {
        downHeap(heapSize)
        return heap[0]
    }

    override fun updateTop(topReplacement: DisiWrapper): DisiWrapper? {
        heap[0] = topReplacement
        return updateTop()
    }

    override fun clear() {
        heap.fill(null)
        heapSize = 0
    }

    private fun upHeap(initialIdx: Int) {
        var i = initialIdx
        val node = heap[i]!!
        val nodeDoc = node.doc
        var j = parentNode(i)
        while (j >= 0 && nodeDoc < heap[j]!!.doc) {
            heap[i] = heap[j]
            i = j
            j = parentNode(j)
        }
        heap[i] = node
    }

    private fun downHeap(size: Int) {
        if (size <= 1) return
        var i = 0
        val node = heap[0] ?: return
        var j = leftNode(i)
        if (j < size) {
            var k = rightNode(j)
            if (k < size && heap[k]!!.doc < heap[j]!!.doc) {
                j = k
            }
            if (heap[j]!!.doc < node.doc) {
                do {
                    heap[i] = heap[j]
                    i = j
                    j = leftNode(i)
                    k = rightNode(j)
                    if (k < size && heap[k]!!.doc < heap[j]!!.doc) {
                        j = k
                    }
                } while (j < size && heap[j]!!.doc < node.doc)
                heap[i] = node
            }
        }
    }

    override fun iterator(): Iterator<DisiWrapper> =
        (0 until heapSize).asSequence().map { heap[it]!! }.iterator()

    internal companion object {
        fun leftNode(node: Int): Int = ((node + 1) shl 1) - 1

        fun rightNode(leftNode: Int): Int = leftNode + 1

        fun parentNode(node: Int): Int = ((node + 1) ushr 1) - 1
    }
}

/**
 * Disjunctive [DocIdSetIterator] over the approximations of [subIterators], splitting low-cost
 * leading clauses into a [DisiPriorityQueue] and high-cost dense clauses into a linear sweep
 * tuned to [leadCost], matching Apache Lucene's `org.apache.lucene.search.DisjunctionDISIApproximation`.
 */
public class DisjunctionDISIApproximation(
    subIterators: Collection<DisiWrapper>,
    leadCost: Long,
) : AbstractDocIdSetIterator() {
    private val leadIterators: DisiPriorityQueue
    private val otherIterators: Array<DisiWrapper>
    private val costValue: Long
    private var leadTop: DisiWrapper
    private var minOtherDoc: Int
    private var window: FixedBitSet? = null

    init {
        require(subIterators.isNotEmpty()) { "subIterators must not be empty" }
        val wrappers = subIterators.toTypedArray()
        wrappers.sortWith { a, b -> b.cost.compareTo(a.cost) }

        var reorderThreshold = leadCost + (leadCost shr 1)
        if (reorderThreshold < 0L) {
            reorderThreshold = Long.MAX_VALUE
        }

        var totalCost = 0L
        var reorderCost = 0L
        var lastIdx = wrappers.size - 1
        while (lastIdx >= 0) {
            val lastCost = wrappers[lastIdx].cost
            val inc = minOf(lastCost, leadCost)
            if (reorderCost + inc < 0L || reorderCost + inc > reorderThreshold) {
                break
            }
            reorderCost += inc
            totalCost += lastCost
            lastIdx--
        }

        if (lastIdx == wrappers.size - 1) {
            totalCost += wrappers[lastIdx].cost
            lastIdx--
        }

        val pqLen = wrappers.size - lastIdx - 1
        leadIterators = DisiPriorityQueue.ofMaxSize(pqLen)
        leadIterators.addAll(wrappers, lastIdx + 1, pqLen)

        otherIterators = wrappers.copyOfRange(0, lastIdx + 1)
        var minOther = NO_MORE_DOCS
        for (w in otherIterators) {
            totalCost += w.cost
            minOther = minOf(minOther, w.doc)
        }
        minOtherDoc = minOther
        costValue = totalCost
        leadTop = leadIterators.top()!!
    }

    override fun cost(): Long = costValue

    override fun nextDoc(): Int {
        if (leadTop.doc < minOtherDoc) {
            val curDoc = leadTop.doc
            do {
                leadTop.doc = leadTop.approximation.nextDoc()
                leadTop = leadIterators.updateTop()!!
            } while (leadTop.doc == curDoc)
            doc = minOf(leadTop.doc, minOtherDoc)
            return doc
        } else {
            return advance(minOtherDoc + 1)
        }
    }

    override fun advance(target: Int): Int {
        while (leadTop.doc < target) {
            leadTop.doc = leadTop.approximation.advance(target)
            leadTop = leadIterators.updateTop()!!
        }

        var minOther = NO_MORE_DOCS
        for (w in otherIterators) {
            if (w.doc < target) {
                w.doc = w.approximation.advance(target)
            }
            minOther = minOf(minOther, w.doc)
        }
        minOtherDoc = minOther
        doc = minOf(leadTop.doc, minOtherDoc)
        return doc
    }

    override fun intoBitSet(upTo: Int, bitSet: FixedBitSet, offset: Int) {
        while (leadTop.doc < upTo) {
            leadTop.approximation.intoBitSet(upTo, bitSet, offset)
            leadTop.doc = leadTop.approximation.docID()
            leadTop = leadIterators.updateTop()!!
        }

        var minOther = NO_MORE_DOCS
        for (w in otherIterators) {
            w.approximation.intoBitSet(upTo, bitSet, offset)
            w.doc = w.approximation.docID()
            minOther = minOf(minOther, w.doc)
        }
        minOtherDoc = minOther
        doc = minOf(leadTop.doc, minOtherDoc)
    }

    override fun intoArray(upTo: Int, docs: IntArray): Int {
        require(docs.isNotEmpty()) { "docs array must not be empty" }
        val windowSize = minOf(docs.size, WINDOW_SIZE)
        while (doc < upTo) {
            val win = window?.also { it.clear() } ?: FixedBitSet(WINDOW_SIZE).also { window = it }
            val windowMin = doc
            val windowMax = minOf(upTo.toLong(), windowMin.toLong() + windowSize).toInt()
            intoBitSet(windowMax, win, windowMin)
            val size = win.intoArray(0, windowMax - windowMin, windowMin, docs)
            if (size != 0) {
                return size
            }
        }
        return 0
    }

    /** Returns the linked list of [DisiWrapper]s positioned on the current [docID]. */
    public fun topList(): DisiWrapper? =
        if (leadTop.doc < minOtherDoc) {
            leadIterators.topList()
        } else {
            computeTopList()
        }

    private fun computeTopList(): DisiWrapper? {
        var list: DisiWrapper? = if (leadTop.doc == minOtherDoc) leadIterators.topList() else null
        for (w in otherIterators) {
            if (w.doc == minOtherDoc) {
                w.next = list
                list = w
            }
        }
        return list
    }

    override fun docIDRunEnd(): Int {
        var maxDocIDRunEnd = super.docIDRunEnd()
        if (leadTop.doc == doc) {
            var w = leadIterators.topList()
            while (w != null) {
                maxDocIDRunEnd = maxOf(maxDocIDRunEnd, w.approximation.docIDRunEnd())
                w = w.next
            }
        }
        return maxDocIDRunEnd
    }

    public companion object {
        private const val WINDOW_SIZE: Int = 4096

        /** Creates a [DisjunctionDISIApproximation] over [subIterators] for [leadCost]. */
        public fun of(
            subIterators: Collection<DisiWrapper>,
            leadCost: Long,
        ): DisjunctionDISIApproximation = DisjunctionDISIApproximation(subIterators, leadCost)
    }
}
