package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.index.BitSet
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.PostingsEnum
import kotlin.math.ceil
import kotlin.math.ln

/**
 * Reorders document IDs inside a segment using recursive bipartite graph partitioning (BP) to
 * reduce the sum of log gaps between consecutive postings, matching Apache Lucene's
 * `org.apache.lucene.misc.index.BPIndexReorderer`.
 *
 * Clustering documents that share terms together improves postings compression and block-max query
 * throughput. Optionally accepts a parent-document [BitSet] (or `parentField` in [reorder]) to
 * keep nested parent-child document blocks contiguous.
 */
public class BPIndexReorderer {

    /** Bidirectional permutation mapping between original and reordered segment document IDs. */
    public interface DocMap {
        /** Total number of documents covered by this mapping. */
        public val size: Int

        /** Returns the new document ID assigned to original [docId]. */
        public fun oldToNew(docId: Int): Int

        /** Returns the original document ID placed at reordered position [docId]. */
        public fun newToOld(docId: Int): Int
    }

    /** Thrown when the configured [setRAMBudgetMB] budget cannot hold forward-index partitioning state. */
    public class NotEnoughRAMException(message: String) : RuntimeException(message)

    private var minDocFreq: Int = DEFAULT_MIN_DOC_FREQ
    private var maxDocFreq: Float = 1.0f
    private var minPartitionSize: Int = DEFAULT_MIN_PARTITION_SIZE
    private var maxIters: Int = DEFAULT_MAX_ITERS
    private var ramBudgetMB: Double = DEFAULT_RAM_BUDGET_MB
    private var fields: Set<String>? = null

    /**
     * Sets the minimum document frequency for terms considered during partitioning (default
     * [DEFAULT_MIN_DOC_FREQ]).
     */
    public fun setMinDocFreq(minDocFreq: Int) {
        require(minDocFreq >= 1) { "minDocFreq must be at least 1, got $minDocFreq" }
        this.minDocFreq = minDocFreq
    }

    /**
     * Sets the maximum document frequency ratio of `maxDoc` in `(0, 1]` for terms considered during
     * partitioning (default `1.0f`).
     */
    public fun setMaxDocFreq(maxDocFreq: Float) {
        require(maxDocFreq > 0f && maxDocFreq <= 1f) { "maxDocFreq must be in (0, 1], got $maxDocFreq" }
        this.maxDocFreq = maxDocFreq
    }

    /**
     * Sets the minimum partition size below which recursive bisection stops (default
     * [DEFAULT_MIN_PARTITION_SIZE]).
     */
    public fun setMinPartitionSize(minPartitionSize: Int) {
        require(minPartitionSize >= 1) { "minPartitionSize must be at least 1, got $minPartitionSize" }
        this.minPartitionSize = minPartitionSize
    }

    /**
     * Sets the maximum swap iterations at each bisection level (default [DEFAULT_MAX_ITERS]).
     */
    public fun setMaxIters(maxIters: Int) {
        require(maxIters >= 1) { "maxIters must be at least 1, got $maxIters" }
        this.maxIters = maxIters
    }

    /** Sets the RAM budget in megabytes permitted for metadata and per-term frequency arrays. */
    public fun setRAMBudgetMB(ramBudgetMB: Double) {
        require(ramBudgetMB > 0.0 && ramBudgetMB.isFinite()) { "ramBudgetMB must be positive and finite, got $ramBudgetMB" }
        this.ramBudgetMB = ramBudgetMB
    }

    /**
     * Restricts graph partitioning to the indexed [fields], or uses all indexed fields when `null`.
     */
    public fun setFields(fields: Set<String>?) {
        this.fields = fields?.toSet()
    }

    /**
     * Computes a [DocMap] permutation for [reader], preserving contiguous document blocks ended by
     * set bits in [parents] when non-null.
     *
     * @throws NotEnoughRAMException if the configured RAM budget is exceeded.
     */
    public fun computeDocMap(reader: LeafReader, parents: BitSet? = null): DocMap {
        val maxDoc = reader.maxDoc
        val docRamBytes = 2L * Int.SIZE_BYTES * maxDoc
        val budgetBytes = ramBudgetMB * 1024.0 * 1024.0
        if (docRamBytes >= budgetBytes) {
            val neededMb = ceil(docRamBytes / 1024.0 / 1024.0)
            throw NotEnoughRAMException(
                "At least ${neededMb}MB of RAM are required to hold metadata about documents in RAM, but current RAM budget is ${ramBudgetMB}MB",
            )
        }
        if (maxDoc == 0) {
            return ArrayDocMap(IntArray(0), IntArray(0))
        }

        val targetFields: Set<String> = fields ?: reader.fieldInfos
            .filter { it.indexOptions != IndexOptions.NONE }
            .mapTo(LinkedHashSet()) { it.name }

        val maxNumTerms = ((budgetBytes - docRamBytes) / (2.0 * Int.SIZE_BYTES)).toLong()
        val maxDocFreqCount = (maxDocFreq.toDouble() * maxDoc).toInt()

        val docCounts = IntArray(maxDoc)
        var pairCapacity = maxOf(64, maxDoc * 4)
        var pairDocs = IntArray(pairCapacity)
        var pairTerms = IntArray(pairCapacity)
        var pairCount = 0
        var numTerms = 0

        for (field in targetFields) {
            val terms = reader.terms(field) ?: continue
            val iterator = terms.iterator()
            while (iterator.next() != null) {
                val df = iterator.docFreq()
                if (df < minDocFreq || df > maxDocFreqCount) continue
                if (numTerms.toLong() >= maxNumTerms) {
                    throw NotEnoughRAMException(
                        "Too many terms are matching given the RAM budget of ${ramBudgetMB}MB. Consider raising the RAM budget or raising minDocFreq",
                    )
                }
                val termId = numTerms++
                val postings = iterator.postings(PostingsEnum.NONE)
                while (true) {
                    val doc = postings.nextDoc()
                    if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                    if (doc in 0 until maxDoc) {
                        if (pairCount == pairDocs.size) {
                            pairDocs = pairDocs.copyOf(pairDocs.size * 2)
                            pairTerms = pairTerms.copyOf(pairTerms.size * 2)
                        }
                        pairDocs[pairCount] = doc
                        pairTerms[pairCount] = termId
                        pairCount++
                        docCounts[doc]++
                    }
                }
            }
        }

        val docOffsets = IntArray(maxDoc + 1)
        for (d in 0 until maxDoc) {
            docOffsets[d + 1] = docOffsets[d] + docCounts[d]
        }
        val writeCursor = docOffsets.copyOf(maxDoc)
        val docTerms = IntArray(pairCount)
        for (i in 0 until pairCount) {
            val d = pairDocs[i]
            docTerms[writeCursor[d]++] = pairTerms[i]
        }

        val sortedDocs = IntArray(maxDoc) { it }
        val biases = FloatArray(maxDoc)
        val leftDocFreqs = IntArray(numTerms)
        val rightDocFreqs = IntArray(numTerms)

        reorderSlice(
            docIDs = sortedDocs,
            offset = 0,
            length = maxDoc,
            docOffsets = docOffsets,
            docTerms = docTerms,
            biases = biases,
            leftDocFreqs = leftDocFreqs,
            rightDocFreqs = rightDocFreqs,
            parents = parents,
            depth = 0,
        )

        val oldToNew = IntArray(maxDoc)
        for (newDoc in sortedDocs.indices) {
            oldToNew[sortedDocs[newDoc]] = newDoc
        }
        return ArrayDocMap(oldToNew = oldToNew, newToOld = sortedDocs)
    }

    /**
     * Reorders every segment in the committed index at [input] into [output] (without merging
     * segments together) using [config] and optional [parentField] numeric block markers.
     *
     * @throws IllegalArgumentException if [config] specifies an index sort.
     */
    public fun reorder(
        input: Directory,
        output: Directory,
        config: Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(),
        parentField: String? = null,
    ) {
        require(config.indexSort == null) { "Cannot BP-reorder an index with an index sort" }
        Lucene10IndexWriter(output, config).use { writer ->
            writer.disableAutoMerges = true
            Lucene10IndexReader.open(input).use { reader ->
                for (seg in reader.segments) {
                    val leaf = Lucene10LeafReader(seg)
                    val parents = parentField?.let { field ->
                        leaf.numericDocValues(field)?.let { ndv -> BitSet.of(ndv, leaf.maxDoc) }
                    }
                    val docMap = computeDocMap(leaf, parents)
                    val live = seg.liveDocs
                    val oldToCompact = IntArray(seg.maxDoc) { -1 }
                    var compactCount = 0
                    for (d in 0 until seg.maxDoc) {
                        if (live == null || live.isLive(d)) {
                            oldToCompact[d] = compactCount++
                        }
                    }
                    if (compactCount == 0) continue
                    val compactNewToOld = IntArray(compactCount)
                    var outIdx = 0
                    for (newDoc in 0 until docMap.size) {
                        val compact = oldToCompact[docMap.newToOld(newDoc)]
                        if (compact >= 0) {
                            compactNewToOld[outIdx++] = compact
                        }
                    }
                    writer.addReorderedSegment(input, seg.commit, compactNewToOld)
                }
            }
            writer.commit()
        }
    }

    private fun reorderSlice(
        docIDs: IntArray,
        offset: Int,
        length: Int,
        docOffsets: IntArray,
        docTerms: IntArray,
        biases: FloatArray,
        leftDocFreqs: IntArray,
        rightDocFreqs: IntArray,
        parents: BitSet?,
        depth: Int,
    ) {
        if (depth > 0) {
            docIDs.sort(offset, offset + length)
        }
        val halfLength = length / 2
        if (halfLength < minPartitionSize) return

        val midPoint = offset + halfLength
        val end = offset + length
        computeDocFreqs(docIDs, offset, midPoint, docOffsets, docTerms, leftDocFreqs)
        computeDocFreqs(docIDs, midPoint, end, docOffsets, docTerms, rightDocFreqs)

        for (iter in 0 until maxIters) {
            for (i in offset until end) {
                biases[i] = computeBias(docIDs[i], docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
            }
            if (parents != null) {
                var i = offset
                while (i < end) {
                    val firstChild = docIDs[i]
                    val parent = parents.nextSetBit(firstChild)
                    val numChildren = parent - firstChild
                    require(parent >= firstChild && i + numChildren < end && docIDs[i + numChildren] == parent) {
                        "Invalid parent block structure starting at doc $firstChild"
                    }
                    var cumulativeBias = 0.0
                    for (j in 0..numChildren) {
                        cumulativeBias += biases[i + j]
                    }
                    val blockBias = cumulativeBias.toFloat()
                    for (j in 0..numChildren) {
                        biases[i + j] = blockBias
                    }
                    i += numChildren + 1
                }
            }

            var maxLeftBias = Float.NEGATIVE_INFINITY
            for (i in offset until midPoint) {
                if (biases[i] > maxLeftBias) maxLeftBias = biases[i]
            }
            var minRightBias = Float.POSITIVE_INFINITY
            for (i in midPoint until end) {
                if (biases[i] < minRightBias) minRightBias = biases[i]
            }
            val gain = maxLeftBias - minRightBias
            if (gain <= iter) break

            if (parents == null) {
                introSelect(
                    from = offset,
                    to = end,
                    k = midPoint,
                    midPoint = midPoint,
                    docIDs = docIDs,
                    biases = biases,
                    docOffsets = docOffsets,
                    docTerms = docTerms,
                    leftDocFreqs = leftDocFreqs,
                    rightDocFreqs = rightDocFreqs,
                )
            } else {
                introSort(
                    from = offset,
                    to = end,
                    midPoint = midPoint,
                    docIDs = docIDs,
                    biases = biases,
                    docOffsets = docOffsets,
                    docTerms = docTerms,
                    leftDocFreqs = leftDocFreqs,
                    rightDocFreqs = rightDocFreqs,
                )
            }
        }

        var split = midPoint
        if (parents != null) {
            val lastLeftDocId = docIDs[midPoint - 1]
            val nextParent = parents.nextSetBit(lastLeftDocId)
            split = midPoint + (nextParent - lastLeftDocId)
            if (split == end) {
                val prevParent = parents.prevSetBit(lastLeftDocId)
                split = if (prevParent < 0) offset else midPoint - (lastLeftDocId - prevParent)
                if (split == offset) return
            }
        }

        reorderSlice(
            docIDs = docIDs,
            offset = offset,
            length = split - offset,
            docOffsets = docOffsets,
            docTerms = docTerms,
            biases = biases,
            leftDocFreqs = leftDocFreqs,
            rightDocFreqs = rightDocFreqs,
            parents = parents,
            depth = depth + 1,
        )
        reorderSlice(
            docIDs = docIDs,
            offset = split,
            length = end - split,
            docOffsets = docOffsets,
            docTerms = docTerms,
            biases = biases,
            leftDocFreqs = leftDocFreqs,
            rightDocFreqs = rightDocFreqs,
            parents = parents,
            depth = depth + 1,
        )
    }

    private fun computeDocFreqs(
        docIDs: IntArray,
        from: Int,
        to: Int,
        docOffsets: IntArray,
        docTerms: IntArray,
        docFreqs: IntArray,
    ) {
        docFreqs.fill(0)
        for (i in from until to) {
            val doc = docIDs[i]
            for (p in docOffsets[doc] until docOffsets[doc + 1]) {
                docFreqs[docTerms[p]]++
            }
        }
    }

    private fun computeBias(
        docId: Int,
        docOffsets: IntArray,
        docTerms: IntArray,
        leftDocFreqs: IntArray,
        rightDocFreqs: IntArray,
    ): Float {
        var bias = 0.0
        for (p in docOffsets[docId] until docOffsets[docId + 1]) {
            val termId = docTerms[p]
            val leftDf = leftDocFreqs[termId]
            val rightDf = rightDocFreqs[termId]
            bias += (if (rightDf == 0) 0f else fastLog2(rightDf)) - (if (leftDf == 0) 0f else fastLog2(leftDf))
        }
        return bias.toFloat()
    }

    private fun compareEntries(biases: FloatArray, docIDs: IntArray, i: Int, j: Int): Int {
        val c = biases[i].compareTo(biases[j])
        return if (c != 0) c else docIDs[i].compareTo(docIDs[j])
    }

    private fun compareWithPivot(pivotBias: Float, pivotDoc: Int, biases: FloatArray, docIDs: IntArray, j: Int): Int {
        val c = pivotBias.compareTo(biases[j])
        return if (c != 0) c else pivotDoc.compareTo(docIDs[j])
    }

    private fun swapEntries(
        i: Int,
        j: Int,
        midPoint: Int,
        docIDs: IntArray,
        biases: FloatArray,
        docOffsets: IntArray,
        docTerms: IntArray,
        leftDocFreqs: IntArray,
        rightDocFreqs: IntArray,
    ) {
        if (i == j) return
        val tmpBias = biases[i]
        biases[i] = biases[j]
        biases[j] = tmpBias

        if ((i < midPoint) == (j < midPoint)) {
            val tmpDoc = docIDs[i]
            docIDs[i] = docIDs[j]
            docIDs[j] = tmpDoc
        } else {
            val leftIdx = minOf(i, j)
            val rightIdx = maxOf(i, j)
            val leftDoc = docIDs[leftIdx]
            val rightDoc = docIDs[rightIdx]
            for (p in docOffsets[leftDoc] until docOffsets[leftDoc + 1]) {
                val termId = docTerms[p]
                leftDocFreqs[termId]--
                rightDocFreqs[termId]++
            }
            for (p in docOffsets[rightDoc] until docOffsets[rightDoc + 1]) {
                val termId = docTerms[p]
                leftDocFreqs[termId]++
                rightDocFreqs[termId]--
            }
            docIDs[leftIdx] = rightDoc
            docIDs[rightIdx] = leftDoc
        }
    }

    private fun introSelect(
        from: Int,
        to: Int,
        k: Int,
        midPoint: Int,
        docIDs: IntArray,
        biases: FloatArray,
        docOffsets: IntArray,
        docTerms: IntArray,
        leftDocFreqs: IntArray,
        rightDocFreqs: IntArray,
    ) {
        var lo = from
        var hi = to
        var maxDepth = 2 * maxOf(1, 31 - (to - from).countLeadingZeroBits())
        while (hi - lo > 16) {
            if (maxDepth == 0) {
                heapSortRange(lo, hi, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
                return
            }
            maxDepth--
            val p = partitionAroundMedian(lo, hi, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
            when {
                k < p -> hi = p
                k > p -> lo = p + 1
                else -> return
            }
        }
        insertionSortRange(lo, hi, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
    }

    private fun introSort(
        from: Int,
        to: Int,
        midPoint: Int,
        docIDs: IntArray,
        biases: FloatArray,
        docOffsets: IntArray,
        docTerms: IntArray,
        leftDocFreqs: IntArray,
        rightDocFreqs: IntArray,
    ) {
        val depthLimit = 2 * maxOf(1, 31 - (to - from).countLeadingZeroBits())
        introSortLoop(from, to, depthLimit, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
    }

    private fun introSortLoop(
        from: Int,
        to: Int,
        depthLimit: Int,
        midPoint: Int,
        docIDs: IntArray,
        biases: FloatArray,
        docOffsets: IntArray,
        docTerms: IntArray,
        leftDocFreqs: IntArray,
        rightDocFreqs: IntArray,
    ) {
        var lo = from
        var hi = to
        var remainingDepth = depthLimit
        while (hi - lo > 16) {
            if (remainingDepth == 0) {
                heapSortRange(lo, hi, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
                return
            }
            remainingDepth--
            val p = partitionAroundMedian(lo, hi, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
            introSortLoop(p + 1, hi, remainingDepth, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
            hi = p
        }
        insertionSortRange(lo, hi, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
    }

    private fun partitionAroundMedian(
        lo: Int,
        hi: Int,
        midPoint: Int,
        docIDs: IntArray,
        biases: FloatArray,
        docOffsets: IntArray,
        docTerms: IntArray,
        leftDocFreqs: IntArray,
        rightDocFreqs: IntArray,
    ): Int {
        val mid = lo + ((hi - lo) ushr 1)
        val last = hi - 1
        if (compareEntries(biases, docIDs, mid, lo) < 0) {
            swapEntries(lo, mid, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
        }
        if (compareEntries(biases, docIDs, last, lo) < 0) {
            swapEntries(lo, last, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
        }
        if (compareEntries(biases, docIDs, last, mid) < 0) {
            swapEntries(mid, last, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
        }
        val pivotIdx = last - 1
        swapEntries(mid, pivotIdx, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
        val pivotBias = biases[pivotIdx]
        val pivotDoc = docIDs[pivotIdx]

        var i = lo
        var j = pivotIdx
        while (true) {
            while (compareWithPivot(pivotBias, pivotDoc, biases, docIDs, ++i) > 0) {
                // advance left
            }
            while (compareWithPivot(pivotBias, pivotDoc, biases, docIDs, --j) < 0) {
                // advance right
            }
            if (i >= j) break
            swapEntries(i, j, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
        }
        swapEntries(i, pivotIdx, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
        return i
    }

    private fun insertionSortRange(
        lo: Int,
        hi: Int,
        midPoint: Int,
        docIDs: IntArray,
        biases: FloatArray,
        docOffsets: IntArray,
        docTerms: IntArray,
        leftDocFreqs: IntArray,
        rightDocFreqs: IntArray,
    ) {
        for (i in lo + 1 until hi) {
            var j = i
            while (j > lo && compareEntries(biases, docIDs, j, j - 1) < 0) {
                swapEntries(j, j - 1, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
                j--
            }
        }
    }

    private fun heapSortRange(
        lo: Int,
        hi: Int,
        midPoint: Int,
        docIDs: IntArray,
        biases: FloatArray,
        docOffsets: IntArray,
        docTerms: IntArray,
        leftDocFreqs: IntArray,
        rightDocFreqs: IntArray,
    ) {
        val count = hi - lo
        fun siftDown(start: Int, n: Int) {
            var root = start
            while (2 * root + 1 < n) {
                var child = 2 * root + 1
                if (child + 1 < n && compareEntries(biases, docIDs, lo + child, lo + child + 1) < 0) {
                    child++
                }
                if (compareEntries(biases, docIDs, lo + root, lo + child) >= 0) break
                swapEntries(lo + root, lo + child, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
                root = child
            }
        }
        for (start in (count / 2 - 1) downTo 0) siftDown(start, count)
        for (end in (count - 1) downTo 1) {
            swapEntries(lo, lo + end, midPoint, docIDs, biases, docOffsets, docTerms, leftDocFreqs, rightDocFreqs)
            siftDown(0, end)
        }
    }

    private class ArrayDocMap(
        private val oldToNew: IntArray,
        private val newToOld: IntArray,
    ) : DocMap {
        override val size: Int get() = newToOld.size

        override fun oldToNew(docId: Int): Int = oldToNew[docId]

        override fun newToOld(docId: Int): Int = newToOld[docId]
    }

    public companion object {
        /** Default minimum document frequency for terms considered during partitioning (`4096`). */
        public const val DEFAULT_MIN_DOC_FREQ: Int = 4096

        /** Default minimum partition size below which bisection stops (`32`). */
        public const val DEFAULT_MIN_PARTITION_SIZE: Int = 32

        /** Default maximum swap iterations per bisection level (`20`). */
        public const val DEFAULT_MAX_ITERS: Int = 20

        private const val DEFAULT_RAM_BUDGET_MB: Double = 256.0

        private val LOG2_TABLE: FloatArray = FloatArray(256).also { table ->
            val one = 1.0f.toBits()
            val ln2 = ln(2.0)
            for (i in 0 until 256) {
                val f = Float.fromBits(one or (i shl (23 - 8)))
                table[i] = (ln(f.toDouble()) / ln2).toFloat()
            }
        }

        /** Approximate base-2 logarithm matching Apache Lucene's `BPIndexReorderer.fastLog2`. */
        internal fun fastLog2(i: Int): Float {
            require(i > 0) { "Cannot compute log of i=$i" }
            val floorLog2 = 31 - i.countLeadingZeroBits()
            val tableIndex = if (floorLog2 == 0) 0 else (i shl (32 - floorLog2)) ushr 24
            return floorLog2 + LOG2_TABLE[tableIndex]
        }
    }
}
