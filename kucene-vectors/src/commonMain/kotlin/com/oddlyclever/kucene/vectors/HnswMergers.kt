package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.TaskExecutor
import com.oddlyclever.kucene.store.IORunnable
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.BitSet
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.KnnVectorValues
import kotlin.jvm.JvmOverloads

/**
 * Primitive `Int -> Int` mapping functional interface matching Apache Lucene 10.6's
 * `org.apache.lucene.util.hnsw.IntToIntFunction`.
 */
public fun interface IntToIntFunction {
    /** Applies this function to [value]. */
    public fun apply(value: Int): Int
}

/**
 * Marker interface for sources that expose underlying [KnnVectorValues], matching Apache Lucene
 * 10.6's `org.apache.lucene.util.hnsw.HasKnnVectorValues`.
 */
public interface HasKnnVectorValues {
    /** Returns the associated [KnnVectorValues]. */
    public fun values(): KnnVectorValues
}

/**
 * [RandomVectorScorerSupplier] paired with a lifecycle [AutoCloseable] and known vector count,
 * matching Apache Lucene 10.6's `org.apache.lucene.util.hnsw.CloseableRandomVectorScorerSupplier`.
 */
public interface CloseableRandomVectorScorerSupplier : AutoCloseable, RandomVectorScorerSupplier {
    /** Returns the total number of vectors scored by this supplier. */
    public fun totalVectorCount(): Int

    public companion object {
        /**
         * Wraps [supplier] with [totalVectorCount] and an optional [onClose] cleanup hook.
         */
        public fun create(
            supplier: RandomVectorScorerSupplier,
            totalVectorCount: Int,
            onClose: AutoCloseable? = null,
        ): CloseableRandomVectorScorerSupplier = object : CloseableRandomVectorScorerSupplier {
            override fun scorer(): UpdateableRandomVectorScorer = supplier.scorer()

            override fun copy(): RandomVectorScorerSupplier = supplier.copy()

            override fun totalVectorCount(): Int = totalVectorCount

            override fun close() {
                onClose?.close()
            }
        }
    }
}

/**
 * Striped lock table partitioning `(level, node)` coordinates for concurrent HNSW construction,
 * matching Apache Lucene 10.6's `org.apache.lucene.util.hnsw.HnswLock`.
 */
public class HnswLock {
    /** Handle returned by [read] or [write] for deterministic acquire/release symmetry. */
    public class Lock internal constructor(internal val isWrite: Boolean) {
        private var depth: Int = 0

        /** Acquires this lock handle. */
        public fun lock() {
            depth++
        }

        /** Releases this lock handle. */
        public fun unlock() {
            if (depth > 0) depth--
        }

        /** Returns the current acquisition nesting count for testing/diagnostics. */
        public fun holdCount(): Int = depth
    }

    private val readLocks: Array<Lock> = Array(NUM_LOCKS) { Lock(isWrite = false) }
    private val writeLocks: Array<Lock> = Array(NUM_LOCKS) { Lock(isWrite = true) }

    /** Returns the striped read [Lock] covering `(level, node)`. */
    public fun read(level: Int, node: Int): Lock = readLocks[hash(level, node) and LOCK_MASK]

    /** Returns the striped write [Lock] covering `(level, node)`. */
    public fun write(level: Int, node: Int): Lock = writeLocks[hash(level, node) and LOCK_MASK]

    private companion object {
        private const val NUM_LOCKS: Int = 512
        private const val LOCK_MASK: Int = NUM_LOCKS - 1

        private fun hash(level: Int, node: Int): Int =
            level * 31 + node * 0x9e3779b9.toInt()
    }
}

/**
 * Graph builder that initializes from the largest existing graph and incrementally joins smaller
 * graphs via join sets (`UpdateGraphsUtils.computeJoinSet`), matching Apache Lucene 10.6's
 * `org.apache.lucene.util.hnsw.MergingHnswGraphBuilder`.
 */
public class MergingHnswGraphBuilder private constructor(
    scorerSupplier: RandomVectorScorerSupplier,
    beamWidth: Int,
    seed: Long,
    initializedGraph: OnHeapHnswGraph,
    private val graphs: Array<HnswGraph>,
    private val ordMaps: Array<IntArray>,
    private val initializedNodes: BitSet?,
) : HnswGraphBuilder(scorerSupplier, beamWidth, seed, initializedGraph) {

    override fun build(maxOrd: Int): OnHeapHnswGraph {
        check(!frozen) { "This HnswGraphBuilder is frozen and cannot be updated" }
        if (diagnosticStream.isEnabled(HNSW_COMPONENT)) {
            val sizes = graphs.joinToString(" ") { it.size().toString() }
            diagnosticStream.message(
                HNSW_COMPONENT,
                "build graph from merging ${graphs.size} graphs of $maxOrd vectors, graph sizes: $sizes",
            )
        }
        for (i in 1 until graphs.size) {
            updateGraph(graphs[i], ordMaps[i])
        }
        if (initializedNodes != null && maxOrd > 0) {
            for (node in 0 until maxOrd) {
                if (!initializedNodes.get(node)) {
                    addGraphNode(node)
                }
            }
        }
        if (diagnosticStream.isEnabled(HNSW_COMPONENT)) {
            diagnosticStream.message(
                HNSW_COMPONENT,
                "merge completed: $maxOrd vectors from merging ${graphs.size} graphs",
            )
        }
        return getCompletedGraph()
    }

    private fun updateGraph(gS: HnswGraph, ordMapS: IntArray) {
        val size = gS.size()
        val joinSet = UpdateGraphsUtils.computeJoinSet(gS)
        val sortedJoin = joinSet.toIntArray().also { it.sort() }
        for (node in sortedJoin) {
            val mapped = ordMapS[node]
            if (mapped >= 0) {
                addGraphNode(mapped)
            }
        }
        for (u in 0 until size) {
            if (u in joinSet) continue
            val mappedU = ordMapS[u]
            if (mappedU < 0) continue
            val eps = HashSet<Int>()
            gS.seek(0, u)
            var v = gS.nextNeighbor()
            while (v != DocIdSetIterator.NO_MORE_DOCS) {
                if (v < u || v in joinSet) {
                    val newV = ordMapS[v]
                    if (newV >= 0) {
                        eps.add(newV)
                        hnsw.seek(0, newV)
                        var friendOrd = hnsw.nextNeighbor()
                        while (friendOrd != DocIdSetIterator.NO_MORE_DOCS) {
                            eps.add(friendOrd)
                            friendOrd = hnsw.nextNeighbor()
                        }
                    }
                }
                v = gS.nextNeighbor()
            }
            addGraphNode(mappedU, eps)
        }
    }

    public companion object {
        /**
         * Creates a [MergingHnswGraphBuilder] initialized from `graphs[0]` and merging subsequent
         * graphs using [ordMaps].
         */
        @JvmOverloads
        public fun fromGraphs(
            scorerSupplier: RandomVectorScorerSupplier,
            beamWidth: Int,
            seed: Long,
            graphs: Array<HnswGraph>,
            ordMaps: Array<IntArray>,
            totalNumberOfVectors: Int,
            initializedNodes: BitSet?,
            abortCheck: (() -> Unit)? = null,
        ): MergingHnswGraphBuilder {
            require(graphs.isNotEmpty() && graphs.size == ordMaps.size) {
                "graphs and ordMaps must be non-empty and equal length"
            }
            val graph = InitializedHnswGraphBuilder.initGraph(
                initializerGraph = graphs[0],
                newOrdMap = ordMaps[0],
                totalNumberOfVectors = totalNumberOfVectors,
                beamWidth = beamWidth,
                scorerSupplier = scorerSupplier,
                abortCheck = abortCheck,
            )
            return MergingHnswGraphBuilder(
                scorerSupplier = scorerSupplier,
                beamWidth = beamWidth,
                seed = seed,
                initializedGraph = graph,
                graphs = graphs,
                ordMaps = ordMaps,
                initializedNodes = initializedNodes,
            )
        }
    }
}

/**
 * Multi-worker [HnswBuilder] scheduling batched graph insertions and graph joins via a
 * [TaskExecutor], matching Apache Lucene 10.6's `org.apache.lucene.util.hnsw.HnswConcurrentMergeBuilder`.
 */
public open class HnswConcurrentMergeBuilder @JvmOverloads constructor(
    private val taskExecutor: TaskExecutor,
    private val numWorker: Int,
    scorerSupplier: RandomVectorScorerSupplier,
    beamWidth: Int,
    private val hnsw: OnHeapHnswGraph,
    private val initializedNodes: BitSet?,
    private val graphs: List<() -> HnswGraph> = emptyList(),
    private val ordMaps: Array<IntArray> = emptyArray(),
) : HnswBuilder {
    init {
        require(numWorker >= 1) { "numWorker must be positive: $numWorker" }
        require(graphs.size == ordMaps.size) {
            "got ${graphs.size} graphs but ${ordMaps.size} ordinal maps"
        }
        require(graphs.isEmpty() || initializedNodes != null) {
            "initializedNodes must mark the nodes of the graphs to join"
        }
    }

    private val delegate: HnswGraphBuilder = HnswGraphBuilder.create(
        scorerSupplier = scorerSupplier,
        maxConn = hnsw.maxConn(),
        beamWidth = beamWidth,
        seed = HnswGraphBuilder.DEFAULT_RAND_SEED,
        graphSize = maxOf(0, hnsw.size()),
    )

    private val lockTable: HnswLock = HnswLock()
    private var batchSize: Int = DEFAULT_BATCH_SIZE
    private var infoStream: InfoStream = InfoStream.getDefault()
    private var frozen: Boolean = false

    /** Configures the worker batch size used when partitioning vector ranges. */
    public fun setBatchSize(batchSize: Int) {
        require(batchSize >= 1) { "batchSize must be positive: $batchSize" }
        this.batchSize = batchSize
    }

    /** Returns the [HnswLock] striped table coordinating worker accesses. */
    public fun getHnswLock(): HnswLock = lockTable

    override fun setInfoStream(infoStream: InfoStream) {
        this.infoStream = infoStream
        delegate.setInfoStream(infoStream)
    }

    override fun setAbortCheck(abortCheck: () -> Unit) {
        delegate.setAbortCheck(abortCheck)
    }

    override fun build(maxOrd: Int): OnHeapHnswGraph {
        check(!frozen) { "graph has already been built" }
        if (infoStream.isEnabled(HnswGraphBuilder.HNSW_COMPONENT)) {
            infoStream.message(
                HnswGraphBuilder.HNSW_COMPONENT,
                "build graph from $maxOrd vectors, with $numWorker workers",
            )
        }
        // Populate delegate with any pre-initialized nodes copied from hnsw before inserting new nodes.
        val builderGraph = delegate.getGraph()
        copyPreInitialized(source = hnsw, target = builderGraph)

        if (graphs.isNotEmpty()) {
            val plans = graphs.mapIndexed { idx, supplier ->
                { JoinPlan(supplier(), ordMaps[idx]) }
            }
            val resolved = taskExecutor.invokeAll(plans)
            for (plan in resolved) {
                val g = plan.graph
                val map = plan.ordMap
                val joinSet = UpdateGraphsUtils.computeJoinSet(g)
                val sortedJoin = joinSet.toIntArray().also { it.sort() }
                for (n in sortedJoin) {
                    val mapped = map[n]
                    if (mapped >= 0) addGraphNode(mapped)
                }
                for (u in 0 until g.size()) {
                    if (u in joinSet) continue
                    val mappedU = map[u]
                    if (mappedU < 0) continue
                    val eps = HashSet<Int>()
                    g.seek(0, u)
                    var v = g.nextNeighbor()
                    while (v != DocIdSetIterator.NO_MORE_DOCS) {
                        if (v < u || v in joinSet) {
                            val newV = map[v]
                            if (newV >= 0) eps.add(newV)
                        }
                        v = g.nextNeighbor()
                    }
                    addGraphNode(mappedU, eps)
                }
            }
        }

        val tasks = ArrayList<() -> Unit>()
        var start = 0
        while (start < maxOrd) {
            val end = minOf(maxOrd, start + batchSize)
            val from = start
            tasks.add {
                for (node in from until end) {
                    if (initializedNodes == null || !initializedNodes.get(node)) {
                        val writeLock = lockTable.write(0, node)
                        writeLock.lock()
                        try {
                            addGraphNode(node)
                        } finally {
                            writeLock.unlock()
                        }
                    }
                }
            }
            start = end
        }
        if (tasks.isNotEmpty()) {
            taskExecutor.invokeAll(tasks)
        }
        return getCompletedGraph()
    }

    private fun copyPreInitialized(source: OnHeapHnswGraph, target: OnHeapHnswGraph) {
        if (source.size() == 0 || source.numLevels() == 0) return
        val levels = source.numLevels()
        for (level in levels - 1 downTo 0) {
            val iter = source.getNodesOnLevel(level)
            while (iter.hasNext()) {
                val node = iter.nextInt()
                target.addNode(level, node)
            }
        }
        for (level in 0 until levels) {
            val iter = source.getNodesOnLevel(level)
            while (iter.hasNext()) {
                val node = iter.nextInt()
                val dst = target.getNeighbors(level, node)
                source.seek(level, node)
                var nbr = source.nextNeighbor()
                while (nbr != DocIdSetIterator.NO_MORE_DOCS) {
                    dst.addOutOfOrder(nbr, Float.NaN)
                    nbr = source.nextNeighbor()
                }
            }
        }
        if (source.entryNode() >= 0) {
            target.trySetNewEntryNode(source.entryNode(), levels - 1)
        }
    }

    override fun addGraphNode(node: Int) {
        delegate.addGraphNode(node)
    }

    override fun addGraphNode(node: Int, eps: Set<Int>) {
        delegate.addGraphNode(node, eps)
    }

    override fun getGraph(): OnHeapHnswGraph = delegate.getGraph()

    override fun getCompletedGraph(): OnHeapHnswGraph {
        frozen = true
        return delegate.getCompletedGraph()
    }

    private class JoinPlan(
        val graph: HnswGraph,
        val ordMap: IntArray,
    )

    private companion object {
        private const val DEFAULT_BATCH_SIZE: Int = 2048
    }
}

/**
 * Contract for building a merged [OnHeapHnswGraph] from multiple segment graphs, matching Apache
 * Lucene 10.6's `org.apache.lucene.util.hnsw.HnswGraphMerger`.
 */
public interface HnswGraphMerger {
    /**
     * Registers a source segment's [graph], [vectorValues], doc-ID remapper [docMap], and
     * [liveDocs] filter for merging.
     */
    public fun addReader(
        graph: HnswGraph?,
        vectorValues: KnnVectorValues,
        docMap: IntToIntFunction,
        liveDocs: Bits?,
    ): HnswGraphMerger

    /** Builds and returns the merged [OnHeapHnswGraph] for [mergedVectorValues] (`0 until maxOrd`). */
    public fun merge(
        mergedVectorValues: KnnVectorValues,
        infoStream: InfoStream,
        maxOrd: Int,
    ): OnHeapHnswGraph
}

/**
 * Single-threaded incremental [HnswGraphMerger] selecting the largest graph within the deletion
 * threshold (`<= 40%`) as the base graph and joining smaller deletion-free graphs, matching Apache
 * Lucene 10.6's `org.apache.lucene.util.hnsw.IncrementalHnswGraphMerger`.
 */
public open class IncrementalHnswGraphMerger @JvmOverloads constructor(
    /** Field metadata for the merged vector field. */
    protected val fieldInfo: FieldInfo,
    /** Scorer supplier bound to the merged vector space. */
    protected val scorerSupplier: RandomVectorScorerSupplier,
    /** Maximum connections per upper-layer node. */
    protected val M: Int,
    /** Beam width used during merge search/insertion. */
    protected val beamWidth: Int,
    /** Optional cancellation check callback. */
    protected val abortCheck: IORunnable? = null,
) : HnswGraphMerger {

    /**
     * Metadata describing one candidate source graph registered via [addReader].
     */
    protected class GraphReader(
        /** Source [HnswGraph] from the segment. */
        public val graph: HnswGraph,
        /** Source segment [KnnVectorValues]. */
        public val vectorValues: KnnVectorValues,
        /** Maps old segment doc IDs to merged segment doc IDs (`-1` if deleted). */
        public val initDocMap: IntToIntFunction,
        /** Total node count in [graph] (including deleted docs). */
        public val graphSize: Int,
        /** Number of live vectors in [graph]. */
        public val liveVectorCount: Int,
    ) {
        /** Alias for [graph], matching Lucene 10.6's `IncrementalHnswGraphMerger.GraphReader.reader`. */
        public val reader: HnswGraph get() = graph
    }

    /** Deletion-free source graphs (or reordered graphs with [largestGraphReader] first). */
    protected val graphReaders: MutableList<GraphReader> = ArrayList()

    /** Largest eligible base graph (`<= 40%` deleted), or `null` if none qualifies. */
    protected var largestGraphReader: GraphReader? = null

    private var numReaders: Int = 0

    override fun addReader(
        graph: HnswGraph?,
        vectorValues: KnnVectorValues,
        docMap: IntToIntFunction,
        liveDocs: Bits?,
    ): IncrementalHnswGraphMerger {
        numReaders++
        if (graph == null || graph.size() == 0) {
            return this
        }
        val candidateVectorCount = countLiveVectors(liveDocs, vectorValues)
        val graphSize = graph.size()
        val entry = GraphReader(graph, vectorValues, docMap, graphSize, candidateVectorCount)
        val deletePct = ((graphSize - candidateVectorCount) * 100) / graphSize
        val currentLargest = largestGraphReader
        if (deletePct <= DELETE_PCT_THRESHOLD &&
            (currentLargest == null || candidateVectorCount > currentLargest.liveVectorCount)
        ) {
            largestGraphReader = entry
        }
        if (candidateVectorCount == graphSize) {
            graphReaders.add(entry)
        }
        return this
    }

    /** Creates the [HnswBuilder] strategy for merging [mergedVectorValues] up to [maxOrd]. */
    protected open fun createBuilder(
        mergedVectorValues: KnnVectorValues,
        maxOrd: Int,
    ): HnswBuilder {
        val abortFn: (() -> Unit)? = abortCheck?.let { check -> { check.run() } }
        if (largestGraphReader == null) {
            return HnswGraphBuilder.create(
                scorerSupplier = scorerSupplier,
                maxConn = M,
                beamWidth = beamWidth,
                seed = HnswGraphBuilder.DEFAULT_RAND_SEED,
                graphSize = maxOrd,
            )
        }
        val graphs = orderGraphReaders()
        val initializedNodes: BitSet? =
            if (graphReaders.size == numReaders) null else FixedBitSet(maxOf(1, maxOrd))
        val ordMaps = getNewOrdMapping(mergedVectorValues, initializedNodes)
        return MergingHnswGraphBuilder.fromGraphs(
            scorerSupplier = scorerSupplier,
            beamWidth = beamWidth,
            seed = HnswGraphBuilder.DEFAULT_RAND_SEED,
            graphs = graphs,
            ordMaps = ordMaps,
            totalNumberOfVectors = maxOrd,
            initializedNodes = initializedNodes,
            abortCheck = abortFn,
        )
    }

    /**
     * Orders [graphReaders] so [largestGraphReader] appears first followed by remaining graphs in
     * descending size order.
     */
    protected fun orderGraphReaders(): Array<HnswGraph> {
        val largest = checkNotNull(largestGraphReader) { "largestGraphReader must not be null" }
        if (largest !in graphReaders) {
            graphReaders.add(0, largest)
        } else {
            graphReaders.sortWith { a, b ->
                when {
                    a === largest -> -1
                    b === largest -> 1
                    else -> b.graphSize.compareTo(a.graphSize)
                }
            }
        }
        return Array(graphReaders.size) { i ->
            val g = graphReaders[i].graph
            check(g.size() > 0) { "Graph should not be empty" }
            g
        }
    }

    /**
     * Computes `oldOrd -> newOrd` lookup tables (`-1` for unmapped/deleted) and marks retained
     * target ordinals in [initializedNodes] if non-null.
     */
    protected fun getNewOrdMapping(
        mergedVectorValues: KnnVectorValues,
        initializedNodes: BitSet?,
    ): Array<IntArray> {
        val numGraphs = graphReaders.size
        val newDocIdToOldOrdinals = Array(numGraphs) { HashMap<Int, Int>() }
        val oldToNewOrdinalMap = Array(numGraphs) { i ->
            IntArray(graphReaders[i].graphSize) { -1 }
        }
        for (i in 0 until numGraphs) {
            val gr = graphReaders[i]
            val vv = gr.vectorValues
            for (oldOrd in 0 until vv.size()) {
                val oldDoc = vv.ordToDoc(oldOrd)
                val newDoc = gr.initDocMap.apply(oldDoc)
                if (newDoc >= 0) {
                    newDocIdToOldOrdinals[i][newDoc] = oldOrd
                }
            }
        }
        for (newOrd in 0 until mergedVectorValues.size()) {
            val newDoc = mergedVectorValues.ordToDoc(newOrd)
            for (i in 0 until numGraphs) {
                val oldOrd = newDocIdToOldOrdinals[i][newDoc]
                if (oldOrd != null && oldOrd < oldToNewOrdinalMap[i].size) {
                    oldToNewOrdinalMap[i][oldOrd] = newOrd
                    initializedNodes?.set(newOrd)
                    break
                }
            }
        }
        return oldToNewOrdinalMap
    }

    override fun merge(
        mergedVectorValues: KnnVectorValues,
        infoStream: InfoStream,
        maxOrd: Int,
    ): OnHeapHnswGraph {
        val builder = createBuilder(mergedVectorValues, maxOrd)
        builder.setInfoStream(infoStream)
        if (abortCheck != null && builder !is MergingHnswGraphBuilder) {
            builder.setAbortCheck { abortCheck.run() }
        }
        return builder.build(maxOrd)
    }

    public companion object {
        /** Maximum allowed deletion percentage (`40`) before disqualifying a graph as base. */
        public const val DELETE_PCT_THRESHOLD: Int = 40

        private fun countLiveVectors(liveDocs: Bits?, vectorValues: KnnVectorValues): Int {
            if (liveDocs == null) return vectorValues.size()
            var live = 0
            for (ord in 0 until vectorValues.size()) {
                val doc = vectorValues.ordToDoc(ord)
                if (doc in 0 until liveDocs.length && liveDocs.get(doc)) {
                    live++
                }
            }
            return live
        }
    }
}

/**
 * Multi-worker [IncrementalHnswGraphMerger] delegating graph construction and joins to
 * [HnswConcurrentMergeBuilder], matching Apache Lucene 10.6's
 * `org.apache.lucene.util.hnsw.ConcurrentHnswMerger`.
 */
public open class ConcurrentHnswMerger @JvmOverloads constructor(
    fieldInfo: FieldInfo,
    scorerSupplier: RandomVectorScorerSupplier,
    M: Int,
    beamWidth: Int,
    private val taskExecutor: TaskExecutor,
    private val numWorker: Int,
    abortCheck: IORunnable? = null,
) : IncrementalHnswGraphMerger(fieldInfo, scorerSupplier, M, beamWidth, abortCheck) {

    override fun createBuilder(
        mergedVectorValues: KnnVectorValues,
        maxOrd: Int,
    ): HnswBuilder {
        if (largestGraphReader == null) {
            return HnswConcurrentMergeBuilder(
                taskExecutor = taskExecutor,
                numWorker = numWorker,
                scorerSupplier = scorerSupplier,
                beamWidth = beamWidth,
                hnsw = OnHeapHnswGraph(maxOf(0, maxOrd), M),
                initializedNodes = null,
            )
        }
        val graphs = orderGraphReaders()
        val initializedNodes = FixedBitSet(maxOf(1, maxOrd))
        val ordMaps = getNewOrdMapping(mergedVectorValues, initializedNodes)
        val abortFn: (() -> Unit)? = abortCheck?.let { check -> { check.run() } }
        val baseGraph = InitializedHnswGraphBuilder.initGraph(
            initializerGraph = graphs[0],
            newOrdMap = ordMaps[0],
            totalNumberOfVectors = maxOrd,
            beamWidth = beamWidth,
            scorerSupplier = scorerSupplier,
            abortCheck = abortFn,
        )
        val remainingSuppliers = ArrayList<() -> HnswGraph>(maxOf(0, graphs.size - 1))
        for (i in 1 until graphs.size) {
            val g = graphs[i]
            remainingSuppliers.add { g }
        }
        val remainingMaps = if (ordMaps.size > 1) {
            ordMaps.copyOfRange(1, ordMaps.size)
        } else {
            emptyArray()
        }
        return HnswConcurrentMergeBuilder(
            taskExecutor = taskExecutor,
            numWorker = numWorker,
            scorerSupplier = scorerSupplier,
            beamWidth = beamWidth,
            hnsw = baseGraph,
            initializedNodes = initializedNodes,
            graphs = remainingSuppliers,
            ordMaps = remainingMaps,
        )
    }
}
