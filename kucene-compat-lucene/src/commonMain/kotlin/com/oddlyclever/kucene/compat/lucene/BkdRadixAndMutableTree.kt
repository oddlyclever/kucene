package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ArrayUtil
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IntroSelector
import com.oddlyclever.kucene.store.IntroSorter
import com.oddlyclever.kucene.store.MSBRadixSorter
import com.oddlyclever.kucene.store.RadixSelector
import com.oddlyclever.kucene.store.Selector
import com.oddlyclever.kucene.store.Sorter
import com.oddlyclever.kucene.store.StableMSBRadixSorter

/**
 * On-heap and offline radix selector/sorter used to partition BKD point slices around split pivots,
 * matching Apache Lucene's `org.apache.lucene.util.bkd.BKDRadixSelector`.
 */
public class BKDRadixSelector(
    private val config: BkdConfig,
    private val maxPointsSortInHeap: Int,
    private val tempDir: Directory,
    private val tempFileNamePrefix: String,
) {
    private val bytesSorted: Int = config.bytesPerDim +
        (config.numDims - config.numIndexDims) * config.bytesPerDim +
        Int.SIZE_BYTES
    private val offlineBuffer: ByteArray =
        ByteArray(maxOf(1, MAX_SIZE_OFFLINE_BUFFER / config.bytesPerDoc) * config.bytesPerDoc)
    private val partitionBucket: IntArray = IntArray(bytesSorted)
    private val histogram: LongArray = LongArray(HISTOGRAM_SIZE)
    private val scratch: ByteArray = ByteArray(bytesSorted)

    /**
     * Partitioned slice descriptor referencing points in a [PointWriter] over `[start, start + count)`.
     */
    public data class PathSlice(
        /** Backing point writer. */
        public val writer: PointWriter,
        /** Zero-based starting point index within [writer]. */
        public val start: Long,
        /** Number of points in this slice. */
        public val count: Long,
    )

    /**
     * Partitions [points] in `[from, to)` around [partitionPoint] along dimension [dim] (skipping
     * known common prefix [dimCommonPrefix]), writing left/right slices into `partitionSlices[0]`
     * and `partitionSlices[1]` and returning the split dimension value (`config.bytesPerDim` bytes).
     */
    public fun select(
        points: PathSlice,
        partitionSlices: Array<PathSlice?>,
        from: Long,
        to: Long,
        partitionPoint: Long,
        dim: Int,
        dimCommonPrefix: Int,
    ): ByteArray {
        checkArgs(from, to, partitionPoint)
        require(partitionSlices.size > 1) {
            "[partitionSlices] length must be > 1, got ${partitionSlices.size}"
        }

        val writer = points.writer
        if (writer is HeapPointWriter) {
            val partition = heapRadixSelect(
                writer,
                dim,
                from.toInt(),
                to.toInt(),
                partitionPoint.toInt(),
                dimCommonPrefix,
            )
            partitionSlices[0] = PathSlice(writer, from, partitionPoint - from)
            partitionSlices[1] = PathSlice(writer, partitionPoint, to - partitionPoint)
            return partition
        }

        val offlinePointWriter = writer as OfflinePointWriter
        val left = getPointWriter(partitionPoint - from, "left$dim")
        val right = getPointWriter(to - partitionPoint, "right$dim")
        try {
            partitionSlices[0] = PathSlice(left, 0L, partitionPoint - from)
            partitionSlices[1] = PathSlice(right, 0L, to - partitionPoint)
            return buildHistogramAndPartition(
                offlinePointWriter,
                left,
                right,
                from,
                to,
                partitionPoint,
                0,
                dimCommonPrefix,
                dim,
            )
        } finally {
            left.close()
            right.close()
        }
    }

    internal fun checkArgs(from: Long, to: Long, partitionPoint: Long) {
        if (partitionPoint < from) {
            throw IllegalArgumentException("partitionPoint must be >= from")
        }
        if (partitionPoint >= to) {
            throw IllegalArgumentException("partitionPoint must be < to")
        }
    }

    private fun findCommonPrefixAndHistogram(
        points: OfflinePointWriter,
        from: Long,
        to: Long,
        dim: Int,
        dimCommonPrefix: Int,
    ): Int {
        var commonPrefixPosition = bytesSorted
        val offset = dim * config.bytesPerDim
        points.getReader(from, to - from, offlineBuffer).use { reader ->
            require(reader.next()) { "Empty offline slice [$from, $to)" }
            var pv = reader.pointValue()
            var packedValueDocID = pv.packedValueDocIDBytes()
            packedValueDocID.bytes.copyInto(
                scratch,
                destinationOffset = 0,
                startIndex = packedValueDocID.offset + offset,
                endIndex = packedValueDocID.offset + offset + config.bytesPerDim,
            )
            val dataAndDocLen = (config.numDims - config.numIndexDims) * config.bytesPerDim + Int.SIZE_BYTES
            packedValueDocID.bytes.copyInto(
                scratch,
                destinationOffset = config.bytesPerDim,
                startIndex = packedValueDocID.offset + config.packedIndexBytesLength,
                endIndex = packedValueDocID.offset + config.packedIndexBytesLength + dataAndDocLen,
            )

            var i = from + 1L
            while (i < to) {
                require(reader.next())
                pv = reader.pointValue()
                if (commonPrefixPosition == dimCommonPrefix) {
                    histogram[getBucket(offset, commonPrefixPosition, pv)]++
                    var j = i + 1L
                    while (j < to) {
                        require(reader.next())
                        pv = reader.pointValue()
                        histogram[getBucket(offset, commonPrefixPosition, pv)]++
                        j++
                    }
                    break
                } else {
                    val startIndex = minOf(dimCommonPrefix, config.bytesPerDim)
                    val endIndex = minOf(commonPrefixPosition, config.bytesPerDim)
                    packedValueDocID = pv.packedValueDocIDBytes()
                    val j = mismatch(
                        scratch,
                        startIndex,
                        endIndex,
                        packedValueDocID.bytes,
                        packedValueDocID.offset + offset + startIndex,
                    )
                    if (j == -1) {
                        if (commonPrefixPosition > config.bytesPerDim) {
                            val startTieBreak = packedValueDocID.offset + config.packedIndexBytesLength
                            val k = mismatch(
                                scratch,
                                config.bytesPerDim,
                                commonPrefixPosition,
                                packedValueDocID.bytes,
                                startTieBreak,
                            )
                            if (k != -1) {
                                commonPrefixPosition = config.bytesPerDim + k
                                histogram.fill(0L)
                                histogram[scratch[commonPrefixPosition].toInt() and 0xFF] = i - from
                            }
                        }
                    } else {
                        commonPrefixPosition = dimCommonPrefix + j
                        histogram.fill(0L)
                        histogram[scratch[commonPrefixPosition].toInt() and 0xFF] = i - from
                    }
                    if (commonPrefixPosition != bytesSorted) {
                        histogram[getBucket(offset, commonPrefixPosition, pv)]++
                    }
                }
                i++
            }
        }

        for (i in 0 until commonPrefixPosition) {
            partitionBucket[i] = scratch[i].toInt() and 0xFF
        }
        return commonPrefixPosition
    }

    private fun getBucket(offset: Int, commonPrefixPosition: Int, pointValue: PointValue): Int {
        return if (commonPrefixPosition < config.bytesPerDim) {
            val packedValue = pointValue.packedValue()
            packedValue.bytes[packedValue.offset + offset + commonPrefixPosition].toInt() and 0xFF
        } else {
            val packedValueDocID = pointValue.packedValueDocIDBytes()
            packedValueDocID.bytes[
                packedValueDocID.offset + config.packedIndexBytesLength + commonPrefixPosition - config.bytesPerDim,
            ].toInt() and 0xFF
        }
    }

    private fun buildHistogramAndPartition(
        points: OfflinePointWriter,
        left: PointWriter,
        right: PointWriter,
        from: Long,
        to: Long,
        partitionPoint: Long,
        iteration: Int,
        baseCommonPrefix: Int,
        dim: Int,
    ): ByteArray {
        var commonPrefix = findCommonPrefixAndHistogram(points, from, to, dim, baseCommonPrefix)

        if (commonPrefix == bytesSorted) {
            offlinePartition(points, left, right, null, from, to, dim, commonPrefix - 1, partitionPoint)
            return partitionPointFromCommonPrefix()
        }

        var leftCount = 0L
        var rightCount = 0L
        for (i in 0 until HISTOGRAM_SIZE) {
            val size = histogram[i]
            if (leftCount + size > partitionPoint - from) {
                partitionBucket[commonPrefix] = i
                break
            }
            leftCount += size
        }
        for (i in partitionBucket[commonPrefix] + 1 until HISTOGRAM_SIZE) {
            rightCount += histogram[i]
        }

        if (commonPrefix == bytesSorted - 1) {
            val tieBreakCount = partitionPoint - from - leftCount
            offlinePartition(points, left, right, null, from, to, dim, commonPrefix, tieBreakCount)
            return partitionPointFromCommonPrefix()
        }

        val delta = histogram[partitionBucket[commonPrefix]]
        val deltaPoints = getDeltaPointWriter(left, right, delta, iteration)
        deltaPoints.use { tempDeltaPoints ->
            offlinePartition(points, left, right, tempDeltaPoints, from, to, dim, commonPrefix, 0L)
        }

        val newPartitionPoint = partitionPoint - from - leftCount
        return if (deltaPoints is HeapPointWriter) {
            heapPartition(
                deltaPoints,
                left,
                right,
                dim,
                0,
                deltaPoints.count().toInt(),
                newPartitionPoint.toInt(),
                commonPrefix + 1,
            )
        } else {
            buildHistogramAndPartition(
                deltaPoints as OfflinePointWriter,
                left,
                right,
                0L,
                deltaPoints.count(),
                newPartitionPoint,
                iteration + 1,
                commonPrefix + 1,
                dim,
            )
        }
    }

    private fun offlinePartition(
        points: OfflinePointWriter,
        left: PointWriter,
        right: PointWriter,
        deltaPoints: PointWriter?,
        from: Long,
        to: Long,
        dim: Int,
        bytePosition: Int,
        numDocsTiebreak: Long,
    ) {
        val offset = dim * config.bytesPerDim
        var tiebreakCounter = 0L
        points.getReader(from, to - from, offlineBuffer).use { reader ->
            while (reader.next()) {
                val pointValue = reader.pointValue()
                val bucket = getBucket(offset, bytePosition, pointValue)
                if (bucket < partitionBucket[bytePosition]) {
                    left.append(pointValue)
                } else if (bucket > partitionBucket[bytePosition]) {
                    right.append(pointValue)
                } else {
                    if (bytePosition == bytesSorted - 1) {
                        if (tiebreakCounter < numDocsTiebreak) {
                            left.append(pointValue)
                            tiebreakCounter++
                        } else {
                            right.append(pointValue)
                        }
                    } else {
                        deltaPoints!!.append(pointValue)
                    }
                }
            }
        }
        points.destroy()
    }

    private fun partitionPointFromCommonPrefix(): ByteArray {
        val partition = ByteArray(config.bytesPerDim)
        for (i in 0 until config.bytesPerDim) {
            partition[i] = partitionBucket[i].toByte()
        }
        return partition
    }

    private fun heapPartition(
        points: HeapPointWriter,
        left: PointWriter,
        right: PointWriter,
        dim: Int,
        from: Int,
        to: Int,
        partitionPoint: Int,
        commonPrefix: Int,
    ): ByteArray {
        val partition = heapRadixSelect(points, dim, from, to, partitionPoint, commonPrefix)
        for (i in from until to) {
            val value = points.getPackedValueSlice(i)
            if (i < partitionPoint) {
                left.append(value)
            } else {
                right.append(value)
            }
        }
        return partition
    }

    private fun heapRadixSelect(
        points: HeapPointWriter,
        dim: Int,
        from: Int,
        to: Int,
        partitionPoint: Int,
        commonPrefixLength: Int,
    ): ByteArray {
        val dimOffset = dim * config.bytesPerDim + commonPrefixLength
        val dimCmpBytes = config.bytesPerDim - commonPrefixLength
        val dataOffset = config.packedIndexBytesLength - dimCmpBytes
        object : RadixSelector(bytesSorted - commonPrefixLength) {
            override fun swap(i: Int, j: Int) {
                points.swap(i, j)
            }

            override fun byteAt(i: Int, k: Int): Int =
                points.byteAt(i, if (k < dimCmpBytes) dimOffset + k else dataOffset + k)

            override fun getFallbackSelector(d: Int): Selector {
                val skippedBytes = d + commonPrefixLength
                val dimStart = dim * config.bytesPerDim
                return object : IntroSelector() {
                    override fun swap(i: Int, j: Int) {
                        points.swap(i, j)
                    }

                    override fun setPivot(i: Int) {
                        if (skippedBytes < config.bytesPerDim) {
                            points.copyDim(i, dimStart, scratch, 0)
                        }
                        points.copyDataDimsAndDoc(i, scratch, config.bytesPerDim)
                    }

                    override fun compare(i: Int, j: Int): Int {
                        if (skippedBytes < config.bytesPerDim) {
                            val cmp = points.compareDim(i, j, dimStart)
                            if (cmp != 0) return cmp
                        }
                        return points.compareDataDimsAndDoc(i, j)
                    }

                    override fun comparePivot(j: Int): Int {
                        if (skippedBytes < config.bytesPerDim) {
                            val cmp = points.compareDim(j, scratch, 0, dimStart)
                            if (cmp != 0) return cmp
                        }
                        return points.compareDataDimsAndDoc(j, scratch, config.bytesPerDim)
                    }
                }
            }
        }.select(from, to, partitionPoint)

        val partition = ByteArray(config.bytesPerDim)
        val pointValue = points.getPackedValueSlice(partitionPoint)
        val packedValue = pointValue.packedValue()
        packedValue.bytes.copyInto(
            partition,
            destinationOffset = 0,
            startIndex = packedValue.offset + dim * config.bytesPerDim,
            endIndex = packedValue.offset + dim * config.bytesPerDim + config.bytesPerDim,
        )
        return partition
    }

    /**
     * Sorts [points] in `[from, to)` lexicographically by dimension [dim], then data dimensions,
     * then document ID, skipping the shared [commonPrefixLength] prefix on [dim].
     */
    public fun heapRadixSort(
        points: HeapPointWriter,
        from: Int,
        to: Int,
        dim: Int,
        commonPrefixLength: Int,
    ) {
        val dimOffset = dim * config.bytesPerDim + commonPrefixLength
        val dimCmpBytes = config.bytesPerDim - commonPrefixLength
        val dataOffset = config.packedIndexBytesLength - dimCmpBytes
        object : MSBRadixSorter(bytesSorted - commonPrefixLength) {
            override fun byteAt(i: Int, k: Int): Int =
                points.byteAt(i, if (k < dimCmpBytes) dimOffset + k else dataOffset + k)

            override fun swap(i: Int, j: Int) {
                points.swap(i, j)
            }

            override fun getFallbackSorter(k: Int): Sorter {
                val skippedBytes = k + commonPrefixLength
                val dimStart = dim * config.bytesPerDim
                return object : IntroSorter() {
                    override fun swap(i: Int, j: Int) {
                        points.swap(i, j)
                    }

                    override fun setPivot(i: Int) {
                        if (skippedBytes < config.bytesPerDim) {
                            points.copyDim(i, dimStart, scratch, 0)
                        }
                        points.copyDataDimsAndDoc(i, scratch, config.bytesPerDim)
                    }

                    override fun compare(i: Int, j: Int): Int {
                        if (skippedBytes < config.bytesPerDim) {
                            val cmp = points.compareDim(i, j, dimStart)
                            if (cmp != 0) return cmp
                        }
                        return points.compareDataDimsAndDoc(i, j)
                    }

                    override fun comparePivot(j: Int): Int {
                        if (skippedBytes < config.bytesPerDim) {
                            val cmp = points.compareDim(j, scratch, 0, dimStart)
                            if (cmp != 0) return cmp
                        }
                        return points.compareDataDimsAndDoc(j, scratch, config.bytesPerDim)
                    }
                }
            }
        }.sort(from, to)
    }

    private fun getDeltaPointWriter(
        left: PointWriter,
        right: PointWriter,
        delta: Long,
        iteration: Int,
    ): PointWriter {
        return if (delta <= getMaxPointsSortInHeap(left, right)) {
            HeapPointWriter(config, delta.toInt())
        } else {
            OfflinePointWriter(config, tempDir, tempFileNamePrefix, "delta$iteration", delta)
        }
    }

    private fun getMaxPointsSortInHeap(left: PointWriter, right: PointWriter): Int {
        var pointsUsed = 0
        if (left is HeapPointWriter) pointsUsed += left.size
        if (right is HeapPointWriter) pointsUsed += right.size
        require(maxPointsSortInHeap >= pointsUsed) {
            "maxPointsSortInHeap ($maxPointsSortInHeap) < pointsUsed ($pointsUsed)"
        }
        return maxPointsSortInHeap - pointsUsed
    }

    internal fun getPointWriter(count: Long, desc: String): PointWriter {
        return if (count <= maxPointsSortInHeap / 2) {
            HeapPointWriter(config, count.toInt())
        } else {
            OfflinePointWriter(config, tempDir, tempFileNamePrefix, desc, count)
        }
    }

    private companion object {
        private const val HISTOGRAM_SIZE: Int = 256
        private const val MAX_SIZE_OFFLINE_BUFFER: Int = 1024 * 8

        private fun mismatch(a: ByteArray, aFrom: Int, aTo: Int, b: ByteArray, bFrom: Int): Int {
            val len = aTo - aFrom
            for (i in 0 until len) {
                if (a[aFrom + i] != b[bFrom + i]) return i
            }
            return -1
        }
    }
}

/**
 * Single leaf [PointTree] whose point order may be swapped and saved/restored during BKD indexing
 * and flush sorting, matching Apache Lucene's `org.apache.lucene.codecs.MutablePointTree`.
 */
public abstract class MutablePointTree protected constructor() : PointTree {
    /** Copies the packed value bytes of point [i] into [packedValue]. */
    public abstract fun getValue(i: Int, packedValue: BytesRefBuilder)

    /** Returns the [k]-th byte of point [i]'s packed value. */
    public abstract fun getByteAt(i: Int, k: Int): Byte

    /** Returns the document ID of point [i]. */
    public abstract fun getDocID(i: Int): Int

    /** Swaps points [i] and [j]. */
    public abstract fun swap(i: Int, j: Int)

    /** Saves point [i] into temporary slot [j]. */
    public abstract fun save(i: Int, j: Int)

    /** Restores temporary slots `[i, j)` back into `[i, j)` in primary storage. */
    public abstract fun restore(i: Int, j: Int)

    final override fun clone(): PointTree = throw UnsupportedOperationException()

    final override fun moveToChild(): Boolean = false

    final override fun moveToSibling(): Boolean = false

    final override fun moveToParent(): Boolean = false

    override val minPackedValue: ByteArray
        get() = throw UnsupportedOperationException()

    override val maxPackedValue: ByteArray
        get() = throw UnsupportedOperationException()

    override fun visitDocIds(visitor: PointIntersectVisitor): Unit =
        throw UnsupportedOperationException()

    /** Lucene-named alias for [visitDocIds], matching `MutablePointTree.visitDocIDs`. */
    public open fun visitDocIDs(visitor: PointIntersectVisitor): Unit = visitDocIds(visitor)
}

/**
 * Sorting and partitioning utilities operating on a [MutablePointTree], matching Apache Lucene's
 * `org.apache.lucene.util.bkd.MutablePointTreeReaderUtils`.
 */
public object MutablePointTreeReaderUtils {
    /**
     * Sorts points in `[from, to)` by packed bytes then ascending doc ID using a stable MSB radix
     * sort (skipping the doc ID tie-breaker when already doc-ID sorted).
     */
    public fun sort(
        config: BkdConfig,
        maxDoc: Int,
        reader: MutablePointTree,
        from: Int,
        to: Int,
    ) {
        var sortedByDocID = true
        var prevDoc = 0
        for (i in from until to) {
            val doc = reader.getDocID(i)
            if (doc < prevDoc) {
                sortedByDocID = false
                break
            }
            prevDoc = doc
        }
        val bitsPerDocId = if (sortedByDocID) 0 else PackedInts.bitsRequired(maxOf(0, maxDoc - 1).toLong())
        object : StableMSBRadixSorter(config.packedBytesLength + (bitsPerDocId + 7) / 8) {
            override fun swap(i: Int, j: Int) {
                reader.swap(i, j)
            }

            override fun save(i: Int, j: Int) {
                reader.save(i, j)
            }

            override fun restore(i: Int, j: Int) {
                reader.restore(i, j)
            }

            override fun byteAt(i: Int, k: Int): Int {
                return if (k < config.packedBytesLength) {
                    reader.getByteAt(i, k).toInt() and 0xFF
                } else {
                    val shift = bitsPerDocId - ((k - config.packedBytesLength + 1) shl 3)
                    (reader.getDocID(i) ushr maxOf(0, shift)) and 0xFF
                }
            }
        }.sort(from, to)
    }

    /**
     * Sorts points in `[from, to)` on dimension [sortedDim], breaking ties on data-only
     * dimensions and then ascending document ID.
     */
    public fun sortByDim(
        config: BkdConfig,
        sortedDim: Int,
        @Suppress("UNUSED_PARAMETER") commonPrefixLengths: IntArray,
        reader: MutablePointTree,
        from: Int,
        to: Int,
        scratch1: BytesRefBuilder = BytesRefBuilder(),
        scratch2: BytesRefBuilder = BytesRefBuilder(),
    ) {
        val comparator = ArrayUtil.getUnsignedComparator(config.bytesPerDim)
        val start = sortedDim * config.bytesPerDim
        object : IntroSorter() {
            var pivotDoc: Int = -1

            override fun swap(i: Int, j: Int) {
                reader.swap(i, j)
            }

            override fun setPivot(i: Int) {
                reader.getValue(i, scratch1)
                pivotDoc = reader.getDocID(i)
            }

            override fun comparePivot(j: Int): Int {
                reader.getValue(j, scratch2)
                val p1 = scratch1.get()
                val p2 = scratch2.get()
                var cmp = comparator.compare(p1.bytes, p1.offset + start, p2.bytes, p2.offset + start)
                if (cmp == 0) {
                    val dataLen = config.packedBytesLength - config.packedIndexBytesLength
                    cmp = HeapPointWriter.compareUnsignedRange(
                        p1.bytes,
                        p1.offset + config.packedIndexBytesLength,
                        p2.bytes,
                        p2.offset + config.packedIndexBytesLength,
                        dataLen,
                    )
                    if (cmp == 0) {
                        cmp = pivotDoc - reader.getDocID(j)
                    }
                }
                return cmp
            }
        }.sort(from, to)
    }

    /**
     * Partitions points in `[from, to)` around [mid] along dimension [splitDim] (skipping known
     * [commonPrefixLen]), tie-breaking on data dimensions and document ID.
     */
    public fun partition(
        config: BkdConfig,
        maxDoc: Int,
        splitDim: Int,
        commonPrefixLen: Int,
        reader: MutablePointTree,
        from: Int,
        to: Int,
        mid: Int,
        scratch1: BytesRefBuilder = BytesRefBuilder(),
        scratch2: BytesRefBuilder = BytesRefBuilder(),
    ) {
        val dimOffset = splitDim * config.bytesPerDim + commonPrefixLen
        val dimCmpBytes = config.bytesPerDim - commonPrefixLen
        val dataCmpBytes = (config.numDims - config.numIndexDims) * config.bytesPerDim + dimCmpBytes
        val bitsPerDocId = PackedInts.bitsRequired(maxOf(0, maxDoc - 1).toLong())
        object : RadixSelector(dataCmpBytes + (bitsPerDocId + 7) / 8) {
            override fun getFallbackSelector(d: Int): Selector {
                val dimStart = splitDim * config.bytesPerDim
                val dataStart = if (d < dimCmpBytes) {
                    config.packedIndexBytesLength
                } else {
                    config.packedIndexBytesLength + d - dimCmpBytes
                }
                val dataEnd = config.numDims * config.bytesPerDim
                val dimComparator = ArrayUtil.getUnsignedComparator(config.bytesPerDim)
                return object : IntroSelector() {
                    var pivotDoc: Int = -1

                    override fun swap(i: Int, j: Int) {
                        reader.swap(i, j)
                    }

                    override fun setPivot(i: Int) {
                        reader.getValue(i, scratch1)
                        pivotDoc = reader.getDocID(i)
                    }

                    override fun comparePivot(j: Int): Int {
                        val p1 = scratch1.get()
                        if (d < dimCmpBytes) {
                            reader.getValue(j, scratch2)
                            val p2 = scratch2.get()
                            val cmp = dimComparator.compare(
                                p1.bytes,
                                p1.offset + dimStart,
                                p2.bytes,
                                p2.offset + dimStart,
                            )
                            if (cmp != 0) return cmp
                        }
                        if (d < dataCmpBytes) {
                            reader.getValue(j, scratch2)
                            val p2 = scratch2.get()
                            val cmp = HeapPointWriter.compareUnsignedRange(
                                p1.bytes,
                                p1.offset + dataStart,
                                p2.bytes,
                                p2.offset + dataStart,
                                dataEnd - dataStart,
                            )
                            if (cmp != 0) return cmp
                        }
                        return pivotDoc - reader.getDocID(j)
                    }
                }
            }

            override fun swap(i: Int, j: Int) {
                reader.swap(i, j)
            }

            override fun byteAt(i: Int, k: Int): Int {
                return if (k < dimCmpBytes) {
                    reader.getByteAt(i, dimOffset + k).toInt() and 0xFF
                } else if (k < dataCmpBytes) {
                    reader.getByteAt(i, config.packedIndexBytesLength + k - dimCmpBytes).toInt() and 0xFF
                } else {
                    val shift = bitsPerDocId - ((k - dataCmpBytes + 1) shl 3)
                    (reader.getDocID(i) ushr maxOf(0, shift)) and 0xFF
                }
            }
        }.select(from, to, mid)
    }
}
