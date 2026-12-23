package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.KnnCollector
import com.oddlyclever.kucene.store.NumericUtils
import com.oddlyclever.kucene.store.TernaryLongHeap
import com.oddlyclever.kucene.store.hppc.IntArrayList
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.KnnVectorValues

/**
 * Bounded min-heap storing primitive `Float` values (the smallest element sits at the top),
 * matching Apache Lucene 10.6's `org.apache.lucene.util.hnsw.FloatHeap`.
 */
public class FloatHeap(
    private val maxSize: Int,
) {
    init {
        require(maxSize >= 1) { "maxSize must be positive, got $maxSize" }
    }

    private val heap: FloatArray = FloatArray(maxSize + 1)
    private var count: Int = 0

    /**
     * Inserts [value] into this heap. When full, discards the smallest element if [value] is
     * greater than or equal to the current minimum; returns `true` if retained.
     */
    public fun offer(value: Float): Boolean {
        if (count >= maxSize) {
            if (value < heap[1]) return false
            updateTop(value)
            return true
        }
        push(value)
        return true
    }

    /** Returns a copy of the internal heap elements (`0 until size()`). */
    public fun getHeap(): FloatArray = heap.copyOfRange(1, 1 + count)

    /**
     * Removes and returns the minimum element of this heap.
     *
     * @throws IllegalStateException if the heap is empty.
     */
    public fun poll(): Float {
        check(count > 0) { "The heap is empty" }
        val result = heap[1]
        heap[1] = heap[count]
        count--
        if (count > 0) downHeap(1)
        return result
    }

    /** Returns the minimum element without removing it (`0f` if empty, matching Lucene). */
    public fun peek(): Float = heap[1]

    /** Returns the number of elements currently stored. */
    public fun size(): Int = count

    /** Removes all elements from this heap. */
    public fun clear() {
        count = 0
    }

    private fun push(element: Float) {
        count++
        heap[count] = element
        upHeap(count)
    }

    private fun updateTop(value: Float): Float {
        heap[1] = value
        downHeap(1)
        return heap[1]
    }

    private fun downHeap(startIndex: Int) {
        var i = startIndex
        val value = heap[i]
        var j = i shl 1
        var k = j + 1
        if (k <= count && heap[k] < heap[j]) {
            j = k
        }
        while (j <= count && heap[j] < value) {
            heap[i] = heap[j]
            i = j
            j = i shl 1
            k = j + 1
            if (k <= count && heap[k] < heap[j]) {
                j = k
            }
        }
        heap[i] = value
    }

    private fun upHeap(origPos: Int) {
        var i = origPos
        val value = heap[i]
        var j = i ushr 1
        while (j > 0 && value < heap[j]) {
            heap[i] = heap[j]
            i = j
            j = j ushr 1
        }
        heap[i] = value
    }
}

/**
 * Heap-backed priority queue of HNSW `(nodeId, score)` pairs supporting min-heap and max-heap
 * ordering with Lucene's tie-breaker (smaller node ID wins equal scores), matching Lucene 10.6's
 * `org.apache.lucene.util.hnsw.NeighborQueue`.
 */
public class NeighborQueue(
    initialSize: Int,
    private val maxHeap: Boolean,
) {
    private val heap: TernaryLongHeap = TernaryLongHeap(initialSize)
    private var visited: Int = 0
    private var incompleteFlag: Boolean = false

    /** Returns the number of queued neighbors. */
    public fun size(): Int = heap.size()

    /** Unconditionally adds [newNode] with similarity [newScore], growing storage if necessary. */
    public fun add(newNode: Int, newScore: Float) {
        heap.push(encode(newNode, newScore))
    }

    /**
     * Bounded insertion keeping up to `initialSize` best neighbors (respecting [maxHeap]),
     * returning `true` when [newNode] displaced an existing element or filled a free slot.
     */
    public fun insertWithOverflow(newNode: Int, newScore: Float): Boolean =
        heap.insertWithOverflow(encode(newNode, newScore))

    /** Removes and returns the top node ID. */
    public fun pop(): Int = decodeNodeId(heap.pop())

    /** Returns a snapshot of queued node IDs in internal heap order. */
    public fun nodes(): IntArray {
        val sz = size()
        return IntArray(sz) { i -> decodeNodeId(heap.get(i + 1)) }
    }

    /** Returns the top node ID without removing it. */
    public fun topNode(): Int = decodeNodeId(heap.top())

    /** Returns the top similarity score without removing it. */
    public fun topScore(): Float = decodeScore(heap.top())

    /** Clears all queued entries and resets [visitedCount] and [incomplete]. */
    public fun clear() {
        heap.clear()
        visited = 0
        incompleteFlag = false
    }

    /** Returns the recorded visited node count for this search queue. */
    public fun visitedCount(): Int = visited

    /** Sets the recorded visited node count. */
    public fun setVisitedCount(visitedCount: Int) {
        this.visited = visitedCount
    }

    /** Returns `true` if search stopped early before exhausting candidates. */
    public fun incomplete(): Boolean = incompleteFlag

    /** Marks this queue as incomplete due to hitting a visit limit. */
    public fun markIncomplete() {
        incompleteFlag = true
    }

    override fun toString(): String = "Neighbors[${heap.size()}]"

    private fun applyOrder(v: Long): Long = if (maxHeap) -1L - v else v

    private fun encode(node: Int, score: Float): Long {
        val raw = (NumericUtils.floatToSortableInt(score).toLong() shl 32) or (0xFFFF_FFFFL and node.inv().toLong())
        return applyOrder(raw)
    }

    private fun decodeScore(heapValue: Long): Float =
        NumericUtils.sortableIntToFloat((applyOrder(heapValue) shr 32).toInt())

    private fun decodeNodeId(heapValue: Long): Int =
        applyOrder(heapValue).toInt().inv()
}

/**
 * Vector similarity scorer over indexed graph ordinals, matching Lucene 10.6's
 * `org.apache.lucene.util.hnsw.RandomVectorScorer`.
 */
public interface RandomVectorScorer {
    /** Returns similarity between the scorer's query and indexed ordinal [node]. */
    public fun score(node: Int): Float

    /**
     * Evaluates similarities for [numNodes] ordinals in [nodes] into [scores] and returns the
     * maximum score (`Float.NEGATIVE_INFINITY` when [numNodes] is `0`).
     */
    public fun bulkScore(nodes: IntArray, scores: FloatArray, numNodes: Int): Float {
        var maxScore = Float.NEGATIVE_INFINITY
        for (i in 0 until numNodes) {
            val s = score(nodes[i])
            scores[i] = s
            if (s > maxScore) maxScore = s
        }
        return maxScore
    }

    /** Number of vectors addressable by ordinals `0 until maxOrd()`. */
    public fun maxOrd(): Int

    /** Maps vector ordinal [ord] to its document ID. */
    public fun ordToDoc(ord: Int): Int = ord

    /** Translates document-level [acceptDocs] to ordinal-level acceptance bits. */
    public fun getAcceptOrds(acceptDocs: Bits?): Bits? = acceptDocs

    /**
     * Base implementation of [RandomVectorScorer] and [HasKnnVectorValues] delegating ordinal
     * bounds and doc translation to [values], matching Lucene 10.6's
     * `RandomVectorScorer.AbstractRandomVectorScorer`.
     */
    public abstract class AbstractRandomVectorScorer(
        private val values: KnnVectorValues,
    ) : RandomVectorScorer, HasKnnVectorValues {
        override fun maxOrd(): Int = values.size()

        override fun ordToDoc(ord: Int): Int = values.ordToDoc(ord)

        override fun getAcceptOrds(acceptDocs: Bits?): Bits? = values.getAcceptOrds(acceptDocs)

        override fun values(): KnnVectorValues = values
    }
}

/**
 * [RandomVectorScorer] whose query vector can be switched to an indexed ordinal's vector in place,
 * matching Lucene 10.6's `UpdateableRandomVectorScorer`.
 */
public interface UpdateableRandomVectorScorer : RandomVectorScorer {
    /** Sets the active query vector to the vector stored at ordinal [node]. */
    public fun setScoringOrdinal(node: Int)

    /**
     * Base implementation of [UpdateableRandomVectorScorer] and [HasKnnVectorValues] delegating
     * ordinal bounds and doc translation to [values], matching Lucene 10.6's
     * `UpdateableRandomVectorScorer.AbstractUpdateableRandomVectorScorer`.
     */
    public abstract class AbstractUpdateableRandomVectorScorer(
        private val values: KnnVectorValues,
    ) : UpdateableRandomVectorScorer, HasKnnVectorValues {
        override fun maxOrd(): Int = values.size()

        override fun ordToDoc(ord: Int): Int = values.ordToDoc(ord)

        override fun getAcceptOrds(acceptDocs: Bits?): Bits? = values.getAcceptOrds(acceptDocs)

        override fun values(): KnnVectorValues = values
    }
}

/**
 * Factory creating independent [UpdateableRandomVectorScorer] instances, matching Lucene 10.6's
 * `RandomVectorScorerSupplier`.
 */
public interface RandomVectorScorerSupplier {
    /** Creates a new [UpdateableRandomVectorScorer]. */
    public fun scorer(): UpdateableRandomVectorScorer

    /** Returns an independent copy of this supplier. */
    public fun copy(): RandomVectorScorerSupplier
}

/**
 * Bounded growable neighbor list storing `(nodeId, score)` pairs sorted by score (descending when
 * [scoresDescOrder] is `true`, ascending otherwise) and enforcing the HNSW diversity heuristic,
 * matching Lucene 10.6's `org.apache.lucene.util.hnsw.NeighborArray`.
 */
public open class NeighborArray(
    private val maxSize: Int,
    private val scoresDescOrder: Boolean,
) {
    init {
        require(maxSize >= 1) { "maxSize must be positive, got $maxSize" }
    }

    private var count: Int = 0
    private var scores: FloatArray = FloatArray(maxOf(1, maxSize / 8))
    private var nodeIds: IntArray = IntArray(scores.size)
    private var sortedNodeSize: Int = 0

    /**
     * Appends `(newNode, newScore)` maintaining monotonic order (cannot follow [addOutOfOrder]).
     *
     * @throws IllegalStateException if full or already containing unsorted entries.
     */
    public fun addInOrder(newNode: Int, newScore: Float) {
        check(count == sortedNodeSize) { "cannot call addInOrder after addOutOfOrder" }
        check(count < maxSize) { "No growth is allowed" }
        if (count > 0) {
            val prev = scores[count - 1]
            check((scoresDescOrder && prev >= newScore) || (!scoresDescOrder && prev <= newScore)) {
                "Nodes are added in an incorrect order: $newScore vs $prev"
            }
        }
        growArrays()
        nodeIds[count] = newNode
        scores[count] = newScore
        count++
        sortedNodeSize++
    }

    /** Appends `(newNode, newScore)` without inserting in sorted order. */
    public fun addOutOfOrder(newNode: Int, newScore: Float) {
        check(count < maxSize) { "No growth is allowed" }
        growArrays()
        nodeIds[count] = newNode
        scores[count] = newScore
        count++
    }

    /**
     * Appends `(newNode, newScore)` and, if [size] reaches [maxSize], drops the worst non-diverse
     * neighbor using [scorer] (matching Lucene's `NeighborArray.addAndEnsureDiversity`).
     */
    public fun addAndEnsureDiversity(
        newNode: Int,
        newScore: Float,
        nodeId: Int,
        scorer: UpdateableRandomVectorScorer,
    ) {
        addOutOfOrder(newNode, newScore)
        if (count < maxSize) return
        scorer.setScoringOrdinal(nodeId)
        removeIndex(findWorstNonDiverse(scorer))
    }

    /** Returns the current number of stored neighbors. */
    public fun size(): Int = count

    /** Direct access to the underlying neighbor ID array (`0 until size()` are valid). */
    public fun nodes(): IntArray = nodeIds

    /** Returns the score at index [i]. */
    public fun getScores(i: Int): Float = scores[i]

    /** Resets size and sorted count to `0`. */
    public fun clear() {
        count = 0
        sortedNodeSize = 0
    }

    /** Maximum capacity of this [NeighborArray]. */
    public fun maxSize(): Int = maxSize

    override fun toString(): String = "NeighborArray[$count]"

    internal fun sort(scorer: RandomVectorScorer?): IntArray? {
        if (count == sortedNodeSize) return null
        val uncheckedIndexes = IntArray(count - sortedNodeSize)
        var n = 0
        while (sortedNodeSize != count) {
            val idx = insertSortedInternal(scorer)
            uncheckedIndexes[n] = idx
            for (i in 0 until n) {
                if (uncheckedIndexes[i] >= idx) uncheckedIndexes[i]++
            }
            n++
        }
        uncheckedIndexes.sort()
        return uncheckedIndexes
    }

    internal fun insertSorted(newNode: Int, newScore: Float) {
        addOutOfOrder(newNode, newScore)
        insertSortedInternal(null)
    }

    internal fun removeLast() {
        check(count > 0) { "NeighborArray is empty" }
        count--
        sortedNodeSize = minOf(sortedNodeSize, count)
    }

    internal fun removeIndex(idx: Int) {
        if (idx == count - 1) {
            removeLast()
            return
        }
        nodeIds.copyInto(nodeIds, destinationOffset = idx, startIndex = idx + 1, endIndex = count)
        scores.copyInto(scores, destinationOffset = idx, startIndex = idx + 1, endIndex = count)
        if (idx < sortedNodeSize) {
            sortedNodeSize--
        }
        count--
    }

    private fun growArrays() {
        check(count < maxSize) { "Cannot grow beyond maxSize: $maxSize" }
        if (count == nodeIds.size) {
            val nextCap = minOf(maxSize, maxOf(count + 1, nodeIds.size * 2))
            nodeIds = nodeIds.copyOf(nextCap)
            scores = scores.copyOf(nextCap)
        }
    }

    private fun insertSortedInternal(scorer: RandomVectorScorer?): Int {
        val tmpNode = nodeIds[sortedNodeSize]
        var tmpScore = scores[sortedNodeSize]
        if (tmpScore.isNaN() && scorer != null) {
            tmpScore = scorer.score(tmpNode)
        }
        val insertionPoint = if (scoresDescOrder) {
            descSortFindRightMostInsertionPoint(tmpScore, sortedNodeSize)
        } else {
            ascSortFindRightMostInsertionPoint(tmpScore, sortedNodeSize)
        }
        nodeIds.copyInto(nodeIds, destinationOffset = insertionPoint + 1, startIndex = insertionPoint, endIndex = sortedNodeSize)
        scores.copyInto(scores, destinationOffset = insertionPoint + 1, startIndex = insertionPoint, endIndex = sortedNodeSize)
        nodeIds[insertionPoint] = tmpNode
        scores[insertionPoint] = tmpScore
        sortedNodeSize++
        return insertionPoint
    }

    private fun ascSortFindRightMostInsertionPoint(newScore: Float, bound: Int): Int {
        var lo = 0
        var hi = bound
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (scores[mid] <= newScore) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun descSortFindRightMostInsertionPoint(newScore: Float, bound: Int): Int {
        var start = 0
        var end = bound - 1
        while (start <= end) {
            val mid = (start + end) ushr 1
            if (scores[mid] < newScore) end = mid - 1 else start = mid + 1
        }
        return start
    }

    private fun findWorstNonDiverse(scorer: UpdateableRandomVectorScorer): Int {
        val uncheckedIndexes = sort(scorer) ?: return count - 1
        var uncheckedCursor = uncheckedIndexes.size - 1
        for (i in count - 1 downTo 1) {
            if (uncheckedCursor < 0) break
            scorer.setScoringOrdinal(nodeIds[i])
            if (isWorstNonDiverse(i, uncheckedIndexes, uncheckedCursor, scorer)) {
                return i
            }
            if (i == uncheckedIndexes[uncheckedCursor]) {
                uncheckedCursor--
            }
        }
        return count - 1
    }

    private fun isWorstNonDiverse(
        candidateIndex: Int,
        uncheckedIndexes: IntArray,
        uncheckedCursor: Int,
        scorer: RandomVectorScorer,
    ): Boolean {
        val minAcceptedSimilarity = scores[candidateIndex]
        if (candidateIndex == uncheckedIndexes[uncheckedCursor]) {
            for (i in candidateIndex - 1 downTo 0) {
                if (scorer.score(nodeIds[i]) >= minAcceptedSimilarity) return true
            }
        } else {
            for (i in uncheckedCursor downTo 0) {
                if (scorer.score(nodeIds[uncheckedIndexes[i]]) >= minAcceptedSimilarity) return true
            }
        }
        return false
    }
}

/**
 * Hierarchical Navigable Small World graph abstraction matching Apache Lucene 10.6's
 * `org.apache.lucene.util.hnsw.HnswGraph`.
 */
public abstract class HnswGraph {
    /** Cursor over ordinal node IDs residing on a graph level. */
    public abstract class NodesIterator(
        /** Number of nodes yielded by this iterator. */
        public val nodeCount: Int,
    ) : Iterator<Int> {
        /** Returns the total number of nodes in this iterator. */
        public fun size(): Int = nodeCount

        /** Returns the next node ordinal. */
        public abstract fun nextInt(): Int

        override fun next(): Int = nextInt()

        /** Copies up to `dest.size` node ordinals into [dest], returning the count read. */
        public abstract fun consume(dest: IntArray): Int
    }

    /** [NodesIterator] yielding dense node ordinals `0 until size`. */
    public class DenseNodesIterator(size: Int) : NodesIterator(size) {
        private var cur: Int = 0

        override fun hasNext(): Boolean = cur < nodeCount

        override fun nextInt(): Int {
            if (!hasNext()) throw NoSuchElementException()
            return cur++
        }

        override fun consume(dest: IntArray): Int {
            val n = minOf(dest.size, nodeCount - cur)
            for (i in 0 until n) dest[i] = cur++
            return n
        }

        public companion object {
            /** Shared empty [NodesIterator]. */
            public val EMPTY: NodesIterator = DenseNodesIterator(0)
        }
    }

    /** [NodesIterator] backed by an explicit [IntArray]. */
    public class ArrayNodesIterator(
        private val nodes: IntArray,
        size: Int = nodes.size,
    ) : NodesIterator(size) {
        private var cur: Int = 0

        override fun hasNext(): Boolean = cur < nodeCount

        override fun nextInt(): Int {
            if (!hasNext()) throw NoSuchElementException()
            return nodes[cur++]
        }

        override fun consume(dest: IntArray): Int {
            val n = minOf(dest.size, nodeCount - cur)
            nodes.copyInto(dest, destinationOffset = 0, startIndex = cur, endIndex = cur + n)
            cur += n
            return n
        }
    }

    /** [NodesIterator] backed by a collection of node IDs, matching Lucene 10.6's `HnswGraph.CollectionNodesIterator`. */
    public class CollectionNodesIterator private constructor(
        private val iter: IntIterator,
        size: Int,
    ) : NodesIterator(size) {
        /** Creates a [CollectionNodesIterator] over an HPPC [IntArrayList]. */
        public constructor(nodes: IntArrayList) : this(
            object : IntIterator() {
                private val cursorIter = nodes.iterator()
                override fun hasNext(): Boolean = cursorIter.hasNext()
                override fun nextInt(): Int = cursorIter.next().value
            },
            nodes.elementsCount,
        )

        /** Creates a [CollectionNodesIterator] over a Kotlin [Collection] of node IDs. */
        public constructor(nodes: Collection<Int>) : this(nodes.iterator().let { it ->
            object : IntIterator() {
                override fun hasNext(): Boolean = it.hasNext()
                override fun nextInt(): Int = it.next()
            }
        }, nodes.size)

        override fun hasNext(): Boolean = iter.hasNext()

        override fun nextInt(): Int {
            if (!hasNext()) throw NoSuchElementException()
            return iter.nextInt()
        }

        override fun consume(dest: IntArray): Int {
            if (!hasNext()) throw NoSuchElementException()
            var destIndex = 0
            while (hasNext() && destIndex < dest.size) {
                dest[destIndex++] = nextInt()
            }
            return destIndex
        }
    }

    /** Moves the neighbor cursor to [target]'s neighbor list on [level]. */
    public abstract fun seek(level: Int, target: Int)

    /** Returns the total number of nodes in level 0 of the graph. */
    public abstract fun size(): Int

    /** Returns the highest node ordinal in the graph (`size() - 1` for dense graphs). */
    public open fun maxNodeId(): Int = size() - 1

    /** Returns the next neighbor ordinal after [seek], or [DocIdSetIterator.NO_MORE_DOCS]. */
    public abstract fun nextNeighbor(): Int

    /** Returns the number of hierarchy levels (`0` for an empty graph). */
    public abstract fun numLevels(): Int

    /** Returns the configured maximum connection count (`M`), or [UNKNOWN_MAX_CONN]. */
    public abstract fun maxConn(): Int

    /** Returns the top-level entry node ordinal (`-1` if unset). */
    public abstract fun entryNode(): Int

    /** Returns a [NodesIterator] over all node ordinals present on [level]. */
    public abstract fun getNodesOnLevel(level: Int): NodesIterator

    /** Returns the neighbor count of the node currently targeted by [seek]. */
    public abstract fun neighborCount(): Int

    /** Returns a sorted [NodesIterator] over all node ordinals present on [level]. */
    public open fun getSortedNodes(level: Int): NodesIterator {
        if (level == 0) return DenseNodesIterator(size())
        val iter = getNodesOnLevel(level)
        val sorted = IntArray(iter.size())
        var i = 0
        while (iter.hasNext()) {
            sorted[i++] = iter.nextInt()
        }
        sorted.sort(0, i)
        return ArrayNodesIterator(sorted, i)
    }

    public companion object {
        /** Sentinel returned by [maxConn] when the graph's `M` parameter is unknown. */
        public const val UNKNOWN_MAX_CONN: Int = -1

        /** Empty [HnswGraph] instance containing zero nodes and levels. */
        public val EMPTY: HnswGraph = object : HnswGraph() {
            override fun seek(level: Int, target: Int) {}
            override fun size(): Int = 0
            override fun nextNeighbor(): Int = DocIdSetIterator.NO_MORE_DOCS
            override fun numLevels(): Int = 0
            override fun maxConn(): Int = UNKNOWN_MAX_CONN
            override fun entryNode(): Int = 0
            override fun getNodesOnLevel(level: Int): NodesIterator = DenseNodesIterator.EMPTY
            override fun neighborCount(): Int = 0
        }
    }
}

/**
 * Mutable in-memory [HnswGraph] storing per-level [NeighborArray] adjacency lists, matching
 * Apache Lucene 10.6's `org.apache.lucene.util.hnsw.OnHeapHnswGraph`.
 *
 * Level-0 storage grows dynamically when nodes beyond the initial [numNodes] hint are added, and
 * [numLevels] reflects `entryLevel + 1` so staging a node on a higher level does not expose that
 * level before promotion.
 */
public class OnHeapHnswGraph(
    private val numNodes: Int,
    private val maxConnValue: Int,
) : HnswGraph() {
    init {
        require(numNodes >= 0) { "numNodes must be non-negative: $numNodes" }
        require(maxConnValue >= 1) { "maxConn must be positive: $maxConnValue" }
    }

    private var level0Neighbors: Array<NeighborArray?> = arrayOfNulls(numNodes)
    private val upperLevels: ArrayList<MutableMap<Int, NeighborArray>> = ArrayList()
    private var entryNodeId: Int = -1
    private var entryLevel: Int = -1
    private var curNeighbors: NeighborArray? = null
    private var curIndex: Int = 0
    private var nodeCount: Int = 0
    private var maxNode: Int = -1

    /** Registers [node] at [level] (initializing its [NeighborArray] on that level). */
    public fun addNode(level: Int, node: Int) {
        require(node >= 0) { "node must be non-negative: $node" }
        if (level == 0) {
            if (node >= level0Neighbors.size) {
                level0Neighbors = level0Neighbors.copyOf(maxOf(node + 1, level0Neighbors.size * 2, 16))
            }
            if (level0Neighbors[node] == null) {
                level0Neighbors[node] = NeighborArray(maxConnValue * 2 + 1, scoresDescOrder = true)
                nodeCount++
                if (node > maxNode) maxNode = node
            }
        } else {
            while (upperLevels.size < level) {
                upperLevels += LinkedHashMap()
            }
            upperLevels[level - 1].getOrPut(node) {
                NeighborArray(maxConnValue + 1, scoresDescOrder = true)
            }
        }
    }

    /** Returns the [NeighborArray] storing neighbors of [node] on [level]. */
    public fun getNeighbors(level: Int, node: Int): NeighborArray =
        if (level == 0) {
            requireNotNull(level0Neighbors.getOrNull(node)) { "node $node missing on level 0" }
        } else {
            requireNotNull(upperLevels.getOrNull(level - 1)?.get(node)) {
                "node $node missing on level $level"
            }
        }

    /** Returns `true` if [node] exists on [level]. */
    public fun nodeExistAtLevel(level: Int, node: Int): Boolean =
        if (level == 0) {
            node in level0Neighbors.indices && level0Neighbors[node] != null
        } else {
            upperLevels.getOrNull(level - 1)?.containsKey(node) == true
        }

    /** Sets the graph entry node to [node] at [level] if none is set yet. */
    public fun trySetNewEntryNode(node: Int, level: Int): Boolean {
        if (entryNodeId != -1) return false
        entryNodeId = node
        entryLevel = level
        return true
    }

    /** Promotes [node] to entry node at [newLevel] when the current entry level matches [expectOldLevel]. */
    public fun tryPromoteNewEntryNode(node: Int, newLevel: Int, expectOldLevel: Int): Boolean {
        if (entryLevel != expectOldLevel) return false
        entryNodeId = node
        entryLevel = newLevel
        return true
    }

    override fun size(): Int = nodeCount

    override fun maxNodeId(): Int = maxNode

    override fun seek(level: Int, target: Int) {
        curNeighbors = getNeighbors(level, target)
        curIndex = 0
    }

    override fun neighborCount(): Int = curNeighbors?.size() ?: 0

    override fun nextNeighbor(): Int {
        val cur = curNeighbors ?: return DocIdSetIterator.NO_MORE_DOCS
        if (curIndex >= cur.size()) return DocIdSetIterator.NO_MORE_DOCS
        return cur.nodes()[curIndex++]
    }

    override fun numLevels(): Int = entryLevel + 1

    override fun maxConn(): Int = maxConnValue

    override fun entryNode(): Int = entryNodeId

    override fun getNodesOnLevel(level: Int): NodesIterator {
        if (level == 0) {
            val active = IntArray(nodeCount)
            var idx = 0
            for (i in level0Neighbors.indices) {
                if (level0Neighbors[i] != null) active[idx++] = i
            }
            return ArrayNodesIterator(active, idx)
        }
        val map = upperLevels.getOrNull(level - 1) ?: return DenseNodesIterator.EMPTY
        return ArrayNodesIterator(map.keys.toIntArray())
    }

    override fun toString(): String =
        "OnHeapHnswGraph(size=$nodeCount, numLevels=${numLevels()}, maxConn=$maxConnValue, entryNode=$entryNodeId)"
}

/**
 * [KnnCollector.Decorator] translating vector ordinals emitted by an HNSW search into segment
 * document IDs via [ordToDoc], matching Lucene 10.6's `OrdinalTranslatedKnnCollector`.
 */
public class OrdinalTranslatedKnnCollector(
    collector: KnnCollector,
    private val ordToDoc: (Int) -> Int,
) : KnnCollector.Decorator(collector) {
    override fun collect(docId: Int, similarity: Float): Boolean =
        collector.collect(ordToDoc(docId), similarity)
}
