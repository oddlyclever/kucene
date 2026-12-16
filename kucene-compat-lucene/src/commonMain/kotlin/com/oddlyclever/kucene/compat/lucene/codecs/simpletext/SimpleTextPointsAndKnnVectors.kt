package com.oddlyclever.kucene.compat.lucene.codecs.simpletext

import com.oddlyclever.kucene.compat.lucene.BkdConfig
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.PointIntersectVisitor
import com.oddlyclever.kucene.compat.lucene.PointRelation
import com.oddlyclever.kucene.compat.lucene.PointTree
import com.oddlyclever.kucene.compat.lucene.PointValues
import com.oddlyclever.kucene.compat.lucene.codecs.BufferingKnnVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.PointsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.PointsReader
import com.oddlyclever.kucene.compat.lucene.codecs.PointsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.DefaultFlatVectorScorer
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.Lucene90PointsWriter
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Float16
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.Float16VectorValues
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.VectorSimilarityKind

/**
 * Plain-text `.dim`/`.dii` dimensional points format matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextPointsFormat`.
 */
public class SimpleTextPointsFormat : PointsFormat() {
    override fun fieldsWriter(state: SegmentWriteState): PointsWriter = SimpleTextPointsWriter(state)
    override fun fieldsReader(state: SegmentReadState): PointsReader = SimpleTextPointsReader(state)

    internal companion object {
        const val POINT_EXTENSION: String = "dim"
        const val POINT_INDEX_EXTENSION: String = "dii"
    }
}

internal class SimpleTextPointsWriter(
    private val writeState: SegmentWriteState,
) : PointsWriter() {
    private var dataOut: IndexOutput? = writeState.directory.createOutput(
        IndexFileNames.segmentFileName(
            writeState.segmentInfo.name,
            writeState.segmentSuffix,
            SimpleTextPointsFormat.POINT_EXTENSION,
        ),
        writeState.context,
    )
    private val indexFPs = LinkedHashMap<String, Long>()

    override fun writeField(fieldInfo: FieldInfo, reader: PointsReader) {
        val values = (reader as? Lucene90PointsWriter.PointValuesLookup)?.getValues(fieldInfo.name) ?: return
        val docIds = ArrayList<Int>()
        val packed = ArrayList<ByteArray>()
        val cfg = values.config
        values.intersect(
            object : PointIntersectVisitor {
                override fun visit(docId: Int) {
                    throw IllegalStateException("Expected point values visitor for $fieldInfo")
                }
                override fun visit(docId: Int, packedValue: ByteArray) {
                    docIds.add(docId)
                    packed.add(packedValue.copyOf())
                }
                override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation =
                    PointRelation.CellCrossesQuery
            },
        )
        if (docIds.isEmpty()) return
        val output = checkNotNull(dataOut)
        val effectiveCfg = BkdConfig(
            numDims = cfg.numDims,
            numIndexDims = cfg.numIndexDims,
            bytesPerDim = cfg.bytesPerDim,
            maxPointsInLeafNode = BkdConfig.DEFAULT_MAX_POINTS_IN_LEAF_NODE,
        )
        indexFPs[fieldInfo.name] = SimpleTextBkdWriter(effectiveCfg, docIds, packed).finish(output)
    }

    override fun finish() {
        val output = checkNotNull(dataOut)
        SimpleTextUtil.write(output, END)
        SimpleTextUtil.writeNewline(output)
        SimpleTextUtil.writeChecksum(output)
    }

    override fun close() {
        val output = dataOut ?: return
        dataOut = null
        output.close()
        val indexFile = IndexFileNames.segmentFileName(
            writeState.segmentInfo.name,
            writeState.segmentSuffix,
            SimpleTextPointsFormat.POINT_INDEX_EXTENSION,
        )
        writeState.directory.createOutput(indexFile, writeState.context).use { indexOut ->
            SimpleTextUtil.writeLine(indexOut, FIELD_COUNT, indexFPs.size.toString())
            for ((name, fp) in indexFPs) {
                SimpleTextUtil.writeLine(indexOut, FIELD_FP_NAME, name)
                SimpleTextUtil.writeLine(indexOut, FIELD_FP, fp.toString())
            }
            SimpleTextUtil.writeChecksum(indexOut)
        }
    }

    private class SimpleTextBkdWriter(
        private val config: BkdConfig,
        rawDocIds: List<Int>,
        rawValues: List<ByteArray>,
    ) {
        private data class PointEntry(val docId: Int, val packed: ByteArray)

        private val entries = Array(rawDocIds.size) { i -> PointEntry(rawDocIds[i], rawValues[i]) }
        private val pointCount: Long = entries.size.toLong()
        private val docCount: Int = rawDocIds.distinct().size
        private val minPackedValue: ByteArray = ByteArray(config.packedIndexBytesLength)
        private val maxPackedValue: ByteArray = ByteArray(config.packedIndexBytesLength)

        init {
            val idxBytes = config.packedIndexBytesLength
            entries[0].packed.copyInto(minPackedValue, 0, 0, idxBytes)
            entries[0].packed.copyInto(maxPackedValue, 0, 0, idxBytes)
            for (i in 1 until entries.size) {
                val p = entries[i].packed
                for (dim in 0 until config.numIndexDims) {
                    val off = dim * config.bytesPerDim
                    if (compareUnsignedSlice(p, off, minPackedValue, off, config.bytesPerDim) < 0) {
                        p.copyInto(minPackedValue, off, off, off + config.bytesPerDim)
                    }
                    if (compareUnsignedSlice(p, off, maxPackedValue, off, config.bytesPerDim) > 0) {
                        p.copyInto(maxPackedValue, off, off, off + config.bytesPerDim)
                    }
                }
            }
        }

        fun finish(out: IndexOutput): Long {
            var countPerLeaf = entries.size
            var numLeaves = 1
            while (countPerLeaf > config.maxPointsInLeafNode) {
                countPerLeaf = (countPerLeaf + 1) / 2
                numLeaves *= 2
            }
            val leafBlockFPs = LongArray(numLeaves)
            val splitPackedValues = ByteArray(numLeaves * (1 + config.bytesPerDim))

            build(
                nodeID = 1,
                leafNodeOffset = numLeaves,
                from = 0,
                to = entries.size,
                out = out,
                cellMin = minPackedValue.copyOf(),
                cellMax = maxPackedValue.copyOf(),
                splitPackedValues = splitPackedValues,
                leafBlockFPs = leafBlockFPs,
            )

            val indexFP = out.filePointer
            SimpleTextUtil.writeLine(out, NUM_DATA_DIMS, config.numDims.toString())
            SimpleTextUtil.writeLine(out, NUM_INDEX_DIMS, config.numIndexDims.toString())
            SimpleTextUtil.writeLine(out, BYTES_PER_DIM, config.bytesPerDim.toString())
            SimpleTextUtil.writeLine(out, MAX_LEAF_POINTS, countPerLeaf.toString())
            SimpleTextUtil.writeLine(out, INDEX_COUNT, leafBlockFPs.size.toString())
            SimpleTextUtil.writeLine(out, MIN_VALUE, SimpleTextUtil.bytesToHexString(minPackedValue))
            SimpleTextUtil.writeLine(out, MAX_VALUE, SimpleTextUtil.bytesToHexString(maxPackedValue))
            SimpleTextUtil.writeLine(out, POINT_COUNT, pointCount.toString())
            SimpleTextUtil.writeLine(out, DOC_COUNT, docCount.toString())
            for (fp in leafBlockFPs) {
                SimpleTextUtil.writeLine(out, BLOCK_FP, fp.toString())
            }
            SimpleTextUtil.writeLine(out, SPLIT_COUNT, numLeaves.toString())
            for (i in 0 until numLeaves) {
                val addr = i * (1 + config.bytesPerDim)
                val splitDim = splitPackedValues[addr].toInt() and 0xFF
                SimpleTextUtil.writeLine(out, SPLIT_DIM, splitDim.toString())
                SimpleTextUtil.writeLine(
                    out,
                    SPLIT_VALUE,
                    SimpleTextUtil.bytesToHexString(splitPackedValues, addr + 1, config.bytesPerDim),
                )
            }
            return indexFP
        }

        private fun build(
            nodeID: Int,
            leafNodeOffset: Int,
            from: Int,
            to: Int,
            out: IndexOutput,
            cellMin: ByteArray,
            cellMax: ByteArray,
            splitPackedValues: ByteArray,
            leafBlockFPs: LongArray,
        ) {
            if (nodeID >= leafNodeOffset) {
                val count = to - from
                val sortedDim = chooseLeafSortDim(from, to)
                val sortOff = sortedDim * config.bytesPerDim
                entries.sortWith(
                    Comparator { a, b ->
                        val c = compareUnsignedSlice(a.packed, sortOff, b.packed, sortOff, config.bytesPerDim)
                        if (c != 0) c else a.docId.compareTo(b.docId)
                    },
                    from,
                    to,
                )
                leafBlockFPs[nodeID - leafNodeOffset] = out.filePointer
                SimpleTextUtil.writeLine(out, BLOCK_COUNT, count.toString())
                for (i in from until to) {
                    SimpleTextUtil.writeLine(out, BLOCK_DOC_ID, entries[i].docId.toString())
                }
                for (i in from until to) {
                    SimpleTextUtil.writeLine(out, BLOCK_VALUE, SimpleTextUtil.bytesToHexString(entries[i].packed))
                }
                return
            }

            val splitDim = chooseSplitDim(cellMin, cellMax)
            val splitOff = splitDim * config.bytesPerDim
            val mid = (from + to + 1) ushr 1
            entries.sortWith(
                Comparator { a, b ->
                    val c = compareUnsignedSlice(a.packed, splitOff, b.packed, splitOff, config.bytesPerDim)
                    if (c != 0) c else a.docId.compareTo(b.docId)
                },
                from,
                to,
            )

            val address = nodeID * (1 + config.bytesPerDim)
            splitPackedValues[address] = splitDim.toByte()
            entries[mid].packed.copyInto(splitPackedValues, address + 1, splitOff, splitOff + config.bytesPerDim)

            val minSplit = cellMin.copyOf()
            val maxSplit = cellMax.copyOf()
            entries[mid].packed.copyInto(minSplit, splitOff, splitOff, splitOff + config.bytesPerDim)
            entries[mid].packed.copyInto(maxSplit, splitOff, splitOff, splitOff + config.bytesPerDim)

            build(nodeID * 2, leafNodeOffset, from, mid, out, cellMin, maxSplit, splitPackedValues, leafBlockFPs)
            build(nodeID * 2 + 1, leafNodeOffset, mid, to, out, minSplit, cellMax, splitPackedValues, leafBlockFPs)
        }

        private fun chooseLeafSortDim(from: Int, to: Int): Int {
            var bestDim = 0
            var bestCard = Int.MAX_VALUE
            for (dim in 0 until config.numDims) {
                val off = dim * config.bytesPerDim
                var prefix = 0
                while (prefix < config.bytesPerDim) {
                    val b0 = entries[from].packed[off + prefix]
                    var same = true
                    for (i in from + 1 until to) {
                        if (entries[i].packed[off + prefix] != b0) {
                            same = false
                            break
                        }
                    }
                    if (!same) break
                    prefix++
                }
                if (prefix < config.bytesPerDim) {
                    val seen = BooleanArray(256)
                    var card = 0
                    for (i in from until to) {
                        val u = entries[i].packed[off + prefix].toInt() and 0xFF
                        if (!seen[u]) {
                            seen[u] = true
                            card++
                        }
                    }
                    if (card < bestCard) {
                        bestCard = card
                        bestDim = dim
                    }
                }
            }
            return bestDim
        }

        private fun chooseSplitDim(cellMin: ByteArray, cellMax: ByteArray): Int {
            if (config.numIndexDims == 1) return 0
            var bestDim = 0
            var bestDiff = ByteArray(config.bytesPerDim)
            for (dim in 0 until config.numIndexDims) {
                val off = dim * config.bytesPerDim
                val diff = ByteArray(config.bytesPerDim)
                var borrow = 0
                for (j in config.bytesPerDim - 1 downTo 0) {
                    val hi = cellMax[off + j].toInt() and 0xFF
                    val lo = (cellMin[off + j].toInt() and 0xFF) + borrow
                    if (hi >= lo) {
                        diff[j] = (hi - lo).toByte()
                        borrow = 0
                    } else {
                        diff[j] = (hi + 256 - lo).toByte()
                        borrow = 1
                    }
                }
                if (dim == 0 || compareUnsignedSlice(diff, 0, bestDiff, 0, config.bytesPerDim) > 0) {
                    bestDiff = diff
                    bestDim = dim
                }
            }
            return bestDim
        }
    }

    internal companion object {
        val NUM_DATA_DIMS = "num data dims ".encodeToByteArray()
        val NUM_INDEX_DIMS = "num index dims ".encodeToByteArray()
        val BYTES_PER_DIM = "bytes per dim ".encodeToByteArray()
        val MAX_LEAF_POINTS = "max leaf points ".encodeToByteArray()
        val INDEX_COUNT = "index count ".encodeToByteArray()
        val BLOCK_COUNT = "block count ".encodeToByteArray()
        val BLOCK_DOC_ID = "  doc ".encodeToByteArray()
        val BLOCK_FP = "  block fp ".encodeToByteArray()
        val BLOCK_VALUE = "  block value ".encodeToByteArray()
        val SPLIT_COUNT = "split count ".encodeToByteArray()
        val SPLIT_DIM = "  split dim ".encodeToByteArray()
        val SPLIT_VALUE = "  split value ".encodeToByteArray()
        val FIELD_COUNT = "field count ".encodeToByteArray()
        val FIELD_FP_NAME = "  field fp name ".encodeToByteArray()
        val FIELD_FP = "  field fp ".encodeToByteArray()
        val MIN_VALUE = "min value ".encodeToByteArray()
        val MAX_VALUE = "max value ".encodeToByteArray()
        val POINT_COUNT = "point count ".encodeToByteArray()
        val DOC_COUNT = "doc count ".encodeToByteArray()
        val END = "END".encodeToByteArray()
    }
}

internal class SimpleTextPointsReader(
    private val readState: SegmentReadState,
) : PointsReader(), Lucene90PointsWriter.PointValuesLookup {
    private val dataIn: IndexInput
    private val readers = LinkedHashMap<String, SimpleTextBkdReader>()

    init {
        val fieldToOffset = LinkedHashMap<String, Long>()
        val indexFile = IndexFileNames.segmentFileName(
            readState.segmentInfo.name,
            readState.segmentSuffix,
            SimpleTextPointsFormat.POINT_INDEX_EXTENSION,
        )
        readState.directory.openChecksumInput(indexFile).use { inp ->
            val count = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextPointsWriter.FIELD_COUNT).toInt()
            for (i in 0 until count) {
                val name = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextPointsWriter.FIELD_FP_NAME)
                val fp = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextPointsWriter.FIELD_FP).toLong()
                fieldToOffset[name] = fp
            }
            SimpleTextUtil.checkFooter(inp)
        }
        val dataFile = IndexFileNames.segmentFileName(
            readState.segmentInfo.name,
            readState.segmentSuffix,
            SimpleTextPointsFormat.POINT_EXTENSION,
        )
        dataIn = readState.directory.openInput(dataFile, readState.context)
        try {
            for ((name, fp) in fieldToOffset) {
                readers[name] = initReader(fp)
            }
        } catch (t: Throwable) {
            dataIn.close()
            throw t
        }
    }

    private fun initReader(fp: Long): SimpleTextBkdReader {
        dataIn.seek(fp)
        val numDataDims = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.NUM_DATA_DIMS).toInt()
        val numIndexDims = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.NUM_INDEX_DIMS).toInt()
        val bytesPerDim = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.BYTES_PER_DIM).toInt()
        val maxLeafPoints = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.MAX_LEAF_POINTS).toInt()
        val indexCount = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.INDEX_COUNT).toInt()
        val minVal = SimpleTextUtil.fromBytesRefString(
            SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.MIN_VALUE),
        )
        val maxVal = SimpleTextUtil.fromBytesRefString(
            SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.MAX_VALUE),
        )
        val ptCount = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.POINT_COUNT).toLong()
        val dc = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.DOC_COUNT).toInt()
        val leafBlockFPs = LongArray(indexCount) {
            SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.BLOCK_FP).toLong()
        }
        val splitCount = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.SPLIT_COUNT).toInt()
        val bytesPerEntry = if (numIndexDims == 1) bytesPerDim else 1 + bytesPerDim
        val splitPacked = ByteArray(splitCount * bytesPerEntry)
        for (i in 0 until splitCount) {
            var addr = i * bytesPerEntry
            val splitDim = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.SPLIT_DIM).toInt()
            if (numIndexDims != 1) {
                splitPacked[addr++] = splitDim.toByte()
            }
            val splitVal = SimpleTextUtil.fromBytesRefString(
                SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(dataIn), SimpleTextPointsWriter.SPLIT_VALUE),
            )
            splitVal.copyInto(splitPacked, addr, 0, bytesPerDim)
        }
        return SimpleTextBkdReader(
            inp = dataIn,
            config = BkdConfig(numDataDims, numIndexDims, bytesPerDim, maxLeafPoints),
            leafBlockFPs = leafBlockFPs,
            splitPackedValues = splitPacked,
            minPackedValue = minVal,
            maxPackedValue = maxVal,
            size = ptCount,
            docCount = dc,
        )
    }

    override fun getValues(fieldName: String): PointValues? {
        val fi = readState.fieldInfos.fieldInfo(fieldName)
            ?: throw IllegalArgumentException("field='$fieldName' is unrecognized")
        if (fi.pointDimensionCount == 0) {
            throw IllegalArgumentException("field='$fieldName' did not index points")
        }
        return readers[fieldName]
    }

    override fun checkIntegrity() {
        SimpleTextUtil.checkFooterAtEnd(dataIn)
    }

    override fun close() {
        dataIn.close()
    }
}

internal class SimpleTextBkdReader(
    private val inp: IndexInput,
    override val config: BkdConfig,
    private val leafBlockFPs: LongArray,
    private val splitPackedValues: ByteArray,
    override val minPackedValue: ByteArray,
    override val maxPackedValue: ByteArray,
    override val size: Long,
    override val docCount: Int,
) : PointValues() {
    private val leafNodeOffset = leafBlockFPs.size
    private val bytesPerEntry = if (config.numIndexDims == 1) config.bytesPerDim else config.bytesPerDim + 1

    override fun pointTree(): PointTree =
        SimpleTextTree(inp.clone(), 1, 1, minPackedValue.copyOf(), maxPackedValue.copyOf())

    private inner class SimpleTextTree(
        private val stream: IndexInput,
        private var nodeID: Int,
        private var level: Int,
        private val curMin: ByteArray,
        private val curMax: ByteArray,
    ) : PointTree {
        private val rootNode = nodeID
        private val treeDepth = run {
            var lg = 0
            var x = leafNodeOffset
            while (x > 1) {
                x = x ushr 1
                lg++
            }
            lg + 2
        }
        private val stack = arrayOfNulls<ByteArray>(treeDepth + 1)
        private val splitDims = IntArray(treeDepth + 1)

        override val minPackedValue: ByteArray get() = curMin.copyOf()
        override val maxPackedValue: ByteArray get() = curMax.copyOf()

        private fun isLeafNode(): Boolean = nodeID >= leafNodeOffset

        override fun clone(): PointTree {
            val copy = SimpleTextTree(stream.clone(), nodeID, level, curMin.copyOf(), curMax.copyOf())
            if (!isLeafNode()) {
                copy.splitDims[level] = splitDims[level]
                copy.stack[level] = stack[level]?.copyOf()
            }
            return copy
        }

        override fun moveToChild(): Boolean {
            if (isLeafNode()) return false
            pushLeft()
            return true
        }

        private fun pushLeft() {
            var addr = nodeID * bytesPerEntry
            splitDims[level] = if (config.numIndexDims == 1) 0 else (splitPackedValues[addr++].toInt() and 0xFF)
            val dimOff = splitDims[level] * config.bytesPerDim
            val saved = stack[level] ?: ByteArray(config.bytesPerDim).also { stack[level] = it }
            curMax.copyInto(saved, 0, dimOff, dimOff + config.bytesPerDim)
            nodeID *= 2
            level++
            splitPackedValues.copyInto(curMax, dimOff, addr, addr + config.bytesPerDim)
        }

        override fun moveToSibling(): Boolean {
            if (nodeID != rootNode && (nodeID and 1) == 0) {
                pop(isLeft = true)
                pushRight()
                return true
            }
            return false
        }

        private fun pushRight() {
            var addr = nodeID * bytesPerEntry
            splitDims[level] = if (config.numIndexDims == 1) 0 else (splitPackedValues[addr++].toInt() and 0xFF)
            val dimOff = splitDims[level] * config.bytesPerDim
            val saved = checkNotNull(stack[level])
            curMin.copyInto(saved, 0, dimOff, dimOff + config.bytesPerDim)
            nodeID = 2 * nodeID + 1
            level++
            splitPackedValues.copyInto(curMin, dimOff, addr, addr + config.bytesPerDim)
        }

        override fun moveToParent(): Boolean {
            if (nodeID == rootNode) return false
            pop(isLeft = (nodeID and 1) == 0)
            return true
        }

        private fun pop(isLeft: Boolean) {
            nodeID /= 2
            level--
            val saved = checkNotNull(stack[level])
            val dimOff = splitDims[level] * config.bytesPerDim
            saved.copyInto(if (isLeft) curMax else curMin, dimOff, 0, config.bytesPerDim)
        }

        override fun size(): Long {
            var leftLeaf = nodeID
            while (leftLeaf < leafNodeOffset) leftLeaf *= 2
            var rightLeaf = nodeID
            while (rightLeaf < leafNodeOffset) rightLeaf = rightLeaf * 2 + 1
            val extra = (config.maxPointsInLeafNode.toLong() * leafNodeOffset - this@SimpleTextBkdReader.size).toInt()
            val nodeCutoff = leafNodeOffset - extra
            var total = 0L
            for (leaf in leftLeaf..rightLeaf) {
                total += if (balancedPos(0, leafNodeOffset, leaf - leafNodeOffset, 0, 0) < nodeCutoff) {
                    config.maxPointsInLeafNode
                } else {
                    config.maxPointsInLeafNode - 1
                }
            }
            return total
        }

        private fun balancedPos(minNode: Int, maxNode: Int, node: Int, pos: Int, depth: Int): Int {
            if (maxNode - minNode == 1) return pos
            val mid = (minNode + maxNode + 1) ushr 1
            return if (mid > node) {
                balancedPos(minNode, mid, node, pos, depth + 1)
            } else {
                balancedPos(mid, maxNode, node, pos + (1 shl depth), depth + 1)
            }
        }

        override fun visitDocIds(visitor: PointIntersectVisitor) {
            visitDocsInternal(visitor, grown = false)
        }

        private fun visitDocsInternal(visitor: PointIntersectVisitor, grown: Boolean) {
            var hasGrown = grown
            if (!hasGrown) {
                val sz = size()
                if (sz <= Int.MAX_VALUE) {
                    visitor.grow(sz.toInt())
                    hasGrown = true
                }
            }
            if (isLeafNode()) {
                stream.seek(leafBlockFPs[nodeID - leafNodeOffset])
                val count = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(stream), SimpleTextPointsWriter.BLOCK_COUNT).toInt()
                for (i in 0 until count) {
                    visitor.visit(
                        SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(stream), SimpleTextPointsWriter.BLOCK_DOC_ID).toInt(),
                    )
                }
            } else {
                pushLeft()
                visitDocsInternal(visitor, hasGrown)
                pop(true)
                pushRight()
                visitDocsInternal(visitor, hasGrown)
                pop(false)
            }
        }

        override fun visitDocValues(visitor: PointIntersectVisitor) {
            if (isLeafNode()) {
                stream.seek(leafBlockFPs[nodeID - leafNodeOffset])
                val count = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(stream), SimpleTextPointsWriter.BLOCK_COUNT).toInt()
                val docIds = IntArray(count) {
                    SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(stream), SimpleTextPointsWriter.BLOCK_DOC_ID).toInt()
                }
                visitor.grow(count)
                for (i in 0 until count) {
                    val packed = SimpleTextUtil.fromBytesRefString(
                        SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(stream), SimpleTextPointsWriter.BLOCK_VALUE),
                    )
                    visitor.visit(docIds[i], packed)
                }
            } else {
                pushLeft()
                visitDocValues(visitor)
                pop(true)
                pushRight()
                visitDocValues(visitor)
                pop(false)
            }
        }
    }
}

private fun compareUnsignedSlice(a: ByteArray, aOff: Int, b: ByteArray, bOff: Int, len: Int): Int {
    for (i in 0 until len) {
        val cmp = (a[aOff + i].toInt() and 0xFF).compareTo(b[bOff + i].toInt() and 0xFF)
        if (cmp != 0) return cmp
    }
    return 0
}

/**
 * Plain-text `.vec`/`.gri` kNN vectors format matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextKnnVectorsFormat`.
 */
public class SimpleTextKnnVectorsFormat : KnnVectorsFormat(NAME) {
    override fun fieldsWriter(state: SegmentWriteState): KnnVectorsWriter = SimpleTextKnnVectorsWriter(state)
    override fun fieldsReader(state: SegmentReadState): KnnVectorsReader = SimpleTextKnnVectorsReader(state)
    override fun getMaxDimensions(fieldName: String): Int = DEFAULT_MAX_DIMENSIONS

    internal companion object {
        const val NAME: String = "SimpleTextKnnVectorsFormat"
        const val VECTOR_EXTENSION: String = "vec"
        const val META_EXTENSION: String = "gri"
    }
}

/**
 * Buffered plain-text kNN vectors writer emitting `.vec` value lines and `.gri` field metadata,
 * matching Apache Lucene's `org.apache.lucene.codecs.simpletext.SimpleTextKnnVectorsWriter`.
 */
public open class SimpleTextKnnVectorsWriter(
    state: SegmentWriteState,
) : BufferingKnnVectorsWriter(state) {
    private val meta: IndexOutput = state.directory.createOutput(
        IndexFileNames.segmentFileName(state.segmentInfo.name, state.segmentSuffix, SimpleTextKnnVectorsFormat.META_EXTENSION),
        state.context,
    )
    private val vectorData: IndexOutput = state.directory.createOutput(
        IndexFileNames.segmentFileName(state.segmentInfo.name, state.segmentSuffix, SimpleTextKnnVectorsFormat.VECTOR_EXTENSION),
        state.context,
    )

    override fun writeField(fieldInfo: FieldInfo, floatVectorValues: FloatVectorValues) {
        val offset = vectorData.filePointer
        val docIds = ArrayList<Int>()
        val iter = floatVectorValues.iterator()
        while (true) {
            val docId = iter.nextDoc()
            if (docId == com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS) break
            val vec = floatVectorValues.vectorValue(iter.index())
            SimpleTextUtil.write(vectorData, vec.joinToString(", ", "[", "]"))
            SimpleTextUtil.writeNewline(vectorData)
            docIds.add(docId)
        }
        writeMeta(fieldInfo, offset, vectorData.filePointer - offset, docIds)
    }

    override fun writeField(fieldInfo: FieldInfo, float16VectorValues: Float16VectorValues) {
        val offset = vectorData.filePointer
        val docIds = ArrayList<Int>()
        val iter = float16VectorValues.iterator()
        while (true) {
            val docId = iter.nextDoc()
            if (docId == com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS) break
            val vec = float16VectorValues.vectorValue(iter.index())
            SimpleTextUtil.write(vectorData, vec.joinToString(", ", "[", "]"))
            SimpleTextUtil.writeNewline(vectorData)
            docIds.add(docId)
        }
        writeMeta(fieldInfo, offset, vectorData.filePointer - offset, docIds)
    }

    override fun writeField(fieldInfo: FieldInfo, byteVectorValues: ByteVectorValues) {
        val offset = vectorData.filePointer
        val docIds = ArrayList<Int>()
        val iter = byteVectorValues.iterator()
        while (true) {
            val docId = iter.nextDoc()
            if (docId == com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS) break
            val vec = byteVectorValues.vectorValue(iter.index())
            SimpleTextUtil.write(vectorData, vec.joinToString(", ", "[", "]"))
            SimpleTextUtil.writeNewline(vectorData)
            docIds.add(docId)
        }
        writeMeta(fieldInfo, offset, vectorData.filePointer - offset, docIds)
    }

    private fun writeMeta(field: FieldInfo, offset: Long, length: Long, docIds: List<Int>) {
        SimpleTextUtil.writeLine(meta, FIELD_NUMBER, field.number.toString())
        SimpleTextUtil.writeLine(meta, FIELD_NAME, field.name)
        SimpleTextUtil.writeLine(meta, VECTOR_DATA_OFFSET, offset.toString())
        SimpleTextUtil.writeLine(meta, VECTOR_DATA_LENGTH, length.toString())
        SimpleTextUtil.writeLine(meta, VECTOR_DIMENSION, field.vectorDimension.toString())
        SimpleTextUtil.writeLine(meta, SIZE, docIds.size.toString())
        for (docId in docIds) {
            SimpleTextUtil.write(meta, docId.toString())
            SimpleTextUtil.writeNewline(meta)
        }
    }

    override fun finish() {
        SimpleTextUtil.writeLine(meta, FIELD_NUMBER, "-1")
        SimpleTextUtil.writeChecksum(meta)
        SimpleTextUtil.writeChecksum(vectorData)
    }

    override fun close() {
        var firstError: Throwable? = null
        try {
            vectorData.close()
        } catch (t: Throwable) {
            firstError = t
        }
        try {
            meta.close()
        } catch (t: Throwable) {
            if (firstError == null) firstError = t else firstError.addSuppressed(t)
        }
        if (firstError != null) throw firstError
    }

    internal companion object {
        val FIELD_NUMBER = "field-number ".encodeToByteArray()
        val FIELD_NAME = "field-name ".encodeToByteArray()
        val VECTOR_DATA_OFFSET = "vector-data-offset ".encodeToByteArray()
        val VECTOR_DATA_LENGTH = "vector-data-length ".encodeToByteArray()
        val VECTOR_DIMENSION = "vector-dimension ".encodeToByteArray()
        val SIZE = "size ".encodeToByteArray()
    }
}

/**
 * Random-access reader decoding `.gri`/`.vec` plain-text kNN vectors, matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextKnnVectorsReader`.
 */
public open class SimpleTextKnnVectorsReader(
    private val readState: SegmentReadState,
) : KnnVectorsReader() {
    private data class FieldEntry(
        val dimension: Int,
        val vectorDataOffset: Long,
        val vectorDataLength: Long,
        val ordToDoc: IntArray,
        val similarity: VectorSimilarityKind,
    )

    private val fieldEntries = LinkedHashMap<Int, FieldEntry>()
    private val dataIn: IndexInput

    init {
        val metaFile = IndexFileNames.segmentFileName(
            readState.segmentInfo.name,
            readState.segmentSuffix,
            SimpleTextKnnVectorsFormat.META_EXTENSION,
        )
        val vectorFile = IndexFileNames.segmentFileName(
            readState.segmentInfo.name,
            readState.segmentSuffix,
            SimpleTextKnnVectorsFormat.VECTOR_EXTENSION,
        )
        readState.directory.openChecksumInput(metaFile).use { meta ->
            var fieldNumber = SimpleTextUtil.stripPrefixString(
                SimpleTextUtil.readLine(meta),
                SimpleTextKnnVectorsWriter.FIELD_NUMBER,
            ).toInt()
            while (fieldNumber != -1) {
                val fieldName = SimpleTextUtil.stripPrefixString(
                    SimpleTextUtil.readLine(meta),
                    SimpleTextKnnVectorsWriter.FIELD_NAME,
                )
                val offset = SimpleTextUtil.stripPrefixString(
                    SimpleTextUtil.readLine(meta),
                    SimpleTextKnnVectorsWriter.VECTOR_DATA_OFFSET,
                ).toLong()
                val length = SimpleTextUtil.stripPrefixString(
                    SimpleTextUtil.readLine(meta),
                    SimpleTextKnnVectorsWriter.VECTOR_DATA_LENGTH,
                ).toLong()
                val dimension = SimpleTextUtil.stripPrefixString(
                    SimpleTextUtil.readLine(meta),
                    SimpleTextKnnVectorsWriter.VECTOR_DIMENSION,
                ).toInt()
                val size = SimpleTextUtil.stripPrefixString(
                    SimpleTextUtil.readLine(meta),
                    SimpleTextKnnVectorsWriter.SIZE,
                ).toInt()
                val docIds = IntArray(size) {
                    SimpleTextUtil.readLine(meta).decodeToString().toInt()
                }
                val sim = checkNotNull(readState.fieldInfos.fieldInfo(fieldName)).vectorSimilarity
                fieldEntries[fieldNumber] = FieldEntry(dimension, offset, length, docIds, sim)
                fieldNumber = SimpleTextUtil.stripPrefixString(
                    SimpleTextUtil.readLine(meta),
                    SimpleTextKnnVectorsWriter.FIELD_NUMBER,
                ).toInt()
            }
            SimpleTextUtil.checkFooter(meta)
        }
        dataIn = readState.directory.openInput(vectorFile, readState.context)
    }

    private fun entryFor(field: String): FieldEntry? {
        val fi = readState.fieldInfos.fieldInfo(field) ?: return null
        if (fi.vectorDimension == 0) {
            throw IllegalStateException("Field '$field' does not enable kNN vectors")
        }
        val entry = fieldEntries[fi.number] ?: return null
        if (fi.vectorDimension != entry.dimension) {
            throw IllegalStateException("Vector dimension mismatch for '$field': ${fi.vectorDimension} != ${entry.dimension}")
        }
        return entry
    }

    override fun getFloatVectorValues(field: String): FloatVectorValues? {
        val entry = entryFor(field) ?: return null
        val slice = dataIn.slice("vector-data", entry.vectorDataOffset, entry.vectorDataLength)
        val vectors = Array(entry.ordToDoc.size) {
            val parts = parseBracketedList(SimpleTextUtil.readLine(slice).decodeToString())
            FloatArray(entry.dimension) { i -> parts[i].toFloat() }
        }
        return object : FloatVectorValues() {
            override fun dimension(): Int = entry.dimension
            override fun size(): Int = vectors.size
            override fun vectorValue(ord: Int): FloatArray = vectors[ord]
            override fun ordToDoc(ord: Int): Int = entry.ordToDoc[ord]
            override fun iterator(): DocIndexIterator = createSparseIterator()
        }
    }

    override fun getFloat16VectorValues(field: String): Float16VectorValues? {
        val entry = entryFor(field) ?: return null
        val slice = dataIn.slice("vector-data", entry.vectorDataOffset, entry.vectorDataLength)
        val vectors = Array(entry.ordToDoc.size) {
            val parts = parseBracketedList(SimpleTextUtil.readLine(slice).decodeToString())
            ShortArray(entry.dimension) { i -> parts[i].toShort() }
        }
        return object : Float16VectorValues() {
            override fun dimension(): Int = entry.dimension
            override fun size(): Int = vectors.size
            override fun vectorValue(ord: Int): ShortArray = vectors[ord]
            override fun ordToDoc(ord: Int): Int = entry.ordToDoc[ord]
            override fun iterator(): DocIndexIterator = createSparseIterator()
        }
    }

    override fun getByteVectorValues(field: String): ByteVectorValues? {
        val entry = entryFor(field) ?: return null
        val slice = dataIn.slice("vector-data", entry.vectorDataOffset, entry.vectorDataLength)
        val vectors = Array(entry.ordToDoc.size) {
            val parts = parseBracketedList(SimpleTextUtil.readLine(slice).decodeToString())
            ByteArray(entry.dimension) { i -> parts[i].toByte() }
        }
        return object : ByteVectorValues() {
            override fun dimension(): Int = entry.dimension
            override fun size(): Int = vectors.size
            override fun vectorValue(ord: Int): ByteArray = vectors[ord]
            override fun ordToDoc(ord: Int): Int = entry.ordToDoc[ord]
            override fun iterator(): DocIndexIterator = createSparseIterator()
        }
    }

    /** Returns the number of indexed vectors stored for [fieldInfo]. */
    public open fun getVectorCount(fieldInfo: FieldInfo): Int =
        fieldEntries[fieldInfo.number]?.ordToDoc?.size
            ?: throw IllegalArgumentException("field='${fieldInfo.name}' not found")

    /**
     * Returns off-heap memory usage breakdown by file component for [fieldInfo], or `null` if no
     * vectors exist for the field. `SimpleText` stores no off-heap vector structures, so an empty
     * map is returned when the field is present.
     */
    public open fun getOffHeapByteSize(fieldInfo: FieldInfo): Map<String, Long>? {
        if (fieldInfo.number !in fieldEntries) return null
        return emptyMap()
    }

    /**
     * Performs an exhaustive linear kNN similarity scan over float32 vectors in [field] against
     * [target], forwarding unmasked accepted `(docId, score)` pairs to [collect] until exhausted
     * or [collect] returns `false` for early termination.
     *
     * @throws IllegalArgumentException if [target] length differs from field vector dimension.
     */
    public open fun search(
        field: String,
        target: FloatArray,
        acceptDocs: Bits? = null,
        collect: (docId: Int, score: Float) -> Boolean,
    ) {
        val values = getFloatVectorValues(field) ?: return
        if (target.size != values.dimension()) {
            throw IllegalArgumentException(
                "vector query dimension: ${target.size} differs from field dimension: ${values.dimension()}",
            )
        }
        val info = checkNotNull(readState.fieldInfos.fieldInfo(field))
        val similarity = info.vectorSimilarity
        for (ord in 0 until values.size()) {
            val doc = values.ordToDoc(ord)
            if (acceptDocs != null && !acceptDocs.get(doc)) continue
            val vector = values.vectorValue(ord)
            val score = DefaultFlatVectorScorer.scoreFloats(similarity, vector, target)
            if (!collect(doc, score)) break
        }
    }

    /**
     * Performs an exhaustive linear kNN similarity scan over signed-byte vectors in [field] against
     * [target], forwarding unmasked accepted `(docId, score)` pairs to [collect] until exhausted
     * or [collect] returns `false` for early termination.
     *
     * @throws IllegalArgumentException if [target] length differs from field vector dimension.
     */
    public open fun search(
        field: String,
        target: ByteArray,
        acceptDocs: Bits? = null,
        collect: (docId: Int, score: Float) -> Boolean,
    ) {
        val values = getByteVectorValues(field) ?: return
        if (target.size != values.dimension()) {
            throw IllegalArgumentException(
                "vector query dimension: ${target.size} differs from field dimension: ${values.dimension()}",
            )
        }
        val info = checkNotNull(readState.fieldInfos.fieldInfo(field))
        val similarity = info.vectorSimilarity
        for (ord in 0 until values.size()) {
            val doc = values.ordToDoc(ord)
            if (acceptDocs != null && !acceptDocs.get(doc)) continue
            val vector = values.vectorValue(ord)
            val score = DefaultFlatVectorScorer.scoreBytes(similarity, vector, target)
            if (!collect(doc, score)) break
        }
    }

    /**
     * Performs an exhaustive linear kNN similarity scan over IEEE-754 float16 (`ShortArray`) vectors
     * in [field] against [target], forwarding unmasked accepted `(docId, score)` pairs to [collect]
     * until exhausted or [collect] returns `false` for early termination.
     *
     * @throws IllegalArgumentException if [target] length differs from field vector dimension.
     */
    public open fun search(
        field: String,
        target: ShortArray,
        acceptDocs: Bits? = null,
        collect: (docId: Int, score: Float) -> Boolean,
    ) {
        val values = getFloat16VectorValues(field) ?: return
        if (target.size != values.dimension()) {
            throw IllegalArgumentException(
                "vector query dimension: ${target.size} differs from field dimension: ${values.dimension()}",
            )
        }
        val info = checkNotNull(readState.fieldInfos.fieldInfo(field))
        val similarity = info.vectorSimilarity
        val targetFloats = FloatArray(target.size) { i -> Float16.float16ToFloat(target[i]) }
        val candidateFloats = FloatArray(target.size)
        for (ord in 0 until values.size()) {
            val doc = values.ordToDoc(ord)
            if (acceptDocs != null && !acceptDocs.get(doc)) continue
            val raw = values.vectorValue(ord)
            for (i in raw.indices) candidateFloats[i] = Float16.float16ToFloat(raw[i])
            val score = DefaultFlatVectorScorer.scoreFloats(similarity, candidateFloats, targetFloats)
            if (!collect(doc, score)) break
        }
    }

    override fun checkIntegrity() {
        SimpleTextUtil.checkFooterAtEnd(dataIn, allowEmpty = true)
    }

    override fun close() {
        dataIn.close()
    }

    private fun parseBracketedList(line: String): List<String> {
        val trimmed = line.trim()
        if (trimmed.length < 2 || trimmed.first() != '[' || trimmed.last() != ']') {
            throw CorruptIndexException("Expected bracketed vector line, got '$line'")
        }
        val body = trimmed.substring(1, trimmed.length - 1).trim()
        return if (body.isEmpty()) emptyList() else body.split(',').map { it.trim() }
    }
}
