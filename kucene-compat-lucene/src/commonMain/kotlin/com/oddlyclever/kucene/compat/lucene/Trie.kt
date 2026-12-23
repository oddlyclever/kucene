package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput

/**
 * What a terms-index prefix points to: the file pointer of an on-disk terms block, whether that block
 * holds terms (rather than only pointers to child blocks), and the floor data when one prefix's terms
 * are split across several blocks.
 */
public class TrieOutput(public val fp: Long, public val hasTerms: Boolean, public val floorData: ByteArray? = null) {
    override fun equals(other: Any?): Boolean =
        other is TrieOutput && fp == other.fp && hasTerms == other.hasTerms &&
            (floorData?.contentEquals(other.floorData ?: return false) ?: (other.floorData == null))

    override fun hashCode(): Int = fp.hashCode() * 31 + hasTerms.hashCode()

    override fun toString(): String = "TrieOutput(fp=$fp, hasTerms=$hasTerms, floor=${floorData?.size})"
}

/**
 * Writes the prefix trie that indexes a field's terms blocks since Lucene 10.3, byte-compatible with
 * the `lucene103.blocktree.TrieBuilder` save format.
 *
 * Nodes are written bottom-up as the sorted keys are walked. Each node is a leaf (just an output), a
 * node with one child, or a node with several children whose labels are stored as a bit set, a sorted
 * array or the gaps of a dense range, whichever is smallest. Child pointers are deltas back from the
 * parent, in the fewest bytes that hold the largest one.
 */
public object TrieWriter {
    private const val SIGN_NO_CHILDREN = 0x00
    private const val SIGN_SINGLE_CHILD_WITH_OUTPUT = 0x01
    private const val SIGN_SINGLE_CHILD_WITHOUT_OUTPUT = 0x02
    private const val SIGN_MULTI_CHILDREN = 0x03
    private const val LEAF_NODE_HAS_TERMS = 1 shl 5
    private const val LEAF_NODE_HAS_FLOOR = 1 shl 6
    private const val NON_LEAF_NODE_HAS_TERMS = 1L shl 1
    private const val NON_LEAF_NODE_HAS_FLOOR = 1L shl 0

    private class Frontier {
        var output: TrieOutput? = null
        val labels = ArrayList<Int>()
        val fps = ArrayList<Long>()

        fun reset() {
            output = null
            labels.clear()
            fps.clear()
        }
    }

    /**
     * Writes the trie for [entries] (non-empty keys in strictly increasing unsigned byte order) and the
     * optional [emptyOutput] for the empty prefix. Writes the start pointer, root pointer and end
     * pointer to [meta] as VLongs, as Lucene's block tree expects.
     *
     * @throws IllegalArgumentException if the keys are empty or out of order.
     */
    public fun save(emptyOutput: TrieOutput?, entries: List<Pair<ByteArray, TrieOutput>>, meta: DataOutput, index: IndexOutput) {
        for (i in entries.indices) {
            require(entries[i].first.isNotEmpty()) { "Use emptyOutput for the empty key" }
            if (i > 0) require(compareUnsigned(entries[i - 1].first, entries[i].first) < 0) { "Keys must be strictly increasing" }
        }
        meta.writeVLong(index.filePointer)
        meta.writeVLong(saveNodes(emptyOutput, entries, index))
        index.writeLong(0L) // lets readers over-read a whole word at the end
        meta.writeVLong(index.filePointer)
    }

    private fun saveNodes(emptyOutput: TrieOutput?, entries: List<Pair<ByteArray, TrieOutput>>, index: IndexOutput): Long {
        val startFp = index.filePointer
        val maxDepth = entries.maxOfOrNull { it.first.size } ?: 0
        val frontier = Array(maxDepth + 1) { Frontier() }
        frontier[0].output = emptyOutput
        var prevKey = ByteArray(0)
        for ((key, output) in entries) {
            val prefix = commonPrefix(prevKey, key)
            freezeFrom(prevKey, prevKey.size, prefix, frontier, startFp, index)
            frontier[key.size].output = output
            prevKey = key
        }
        freezeFrom(prevKey, prevKey.size, 0, frontier, startFp, index)
        return freezeNode(frontier[0], startFp, index)
    }

    private fun freezeFrom(key: ByteArray, keyLen: Int, toDepth: Int, frontier: Array<Frontier>, startFp: Long, index: IndexOutput) {
        for (d in keyLen downTo toDepth + 1) {
            val fp = freezeNode(frontier[d], startFp, index)
            frontier[d - 1].labels += key[d - 1].toInt() and 0xFF
            frontier[d - 1].fps += fp
            frontier[d].reset()
        }
    }

    private fun freezeNode(node: Frontier, startFp: Long, index: IndexOutput): Long {
        val childrenNum = node.labels.size
        val bottomFp = index.filePointer - startFp
        when (childrenNum) {
            0 -> {
                val output = checkNotNull(node.output) { "A trie leaf must have an output" }
                val fpBytes = bytesRequired(output.fp)
                val header = SIGN_NO_CHILDREN or ((fpBytes - 1) shl 2) or
                    (if (output.hasTerms) LEAF_NODE_HAS_TERMS else 0) or (if (output.floorData != null) LEAF_NODE_HAS_FLOOR else 0)
                index.writeByte(header.toByte())
                writeNBytes(output.fp, fpBytes, index)
                output.floorData?.let { index.writeBytes(it, 0, it.size) }
            }
            1 -> {
                val childDeltaFp = bottomFp - node.fps[0]
                val childFpBytes = bytesRequired(childDeltaFp)
                val output = node.output
                val encodedOutputFpBytes = if (output == null) 0 else bytesRequired(output.fp shl 2)
                val sign = if (output != null) SIGN_SINGLE_CHILD_WITH_OUTPUT else SIGN_SINGLE_CHILD_WITHOUT_OUTPUT
                val header = sign or ((childFpBytes - 1) shl 2) or ((encodedOutputFpBytes - 1) shl 5)
                index.writeByte(header.toByte())
                index.writeByte(node.labels[0].toByte())
                writeNBytes(childDeltaFp, childFpBytes, index)
                if (output != null) {
                    writeNBytes(encode(output), encodedOutputFpBytes, index)
                    output.floorData?.let { index.writeBytes(it, 0, it.size) }
                }
            }
            else -> {
                val minLabel = node.labels[0]
                val maxLabel = node.labels[childrenNum - 1]
                val strategy = ChildStrategy.choose(minLabel, maxLabel, childrenNum)
                val strategyBytes = strategy.needBytes(minLabel, maxLabel, childrenNum)
                val childrenFpBytes = bytesRequired(bottomFp - node.fps[0])
                val output = node.output
                val encodedOutputFpBytes = if (output == null) 1 else bytesRequired(output.fp shl 2)
                val header = SIGN_MULTI_CHILDREN or ((childrenFpBytes - 1) shl 2) or ((if (output != null) 1 else 0) shl 5) or
                    ((encodedOutputFpBytes - 1) shl 6) or (strategy.code shl 9) or ((strategyBytes - 1) shl 11) or (minLabel shl 16)
                writeNBytes(header.toLong(), 3, index)
                if (output != null) {
                    writeNBytes(encode(output), encodedOutputFpBytes, index)
                    if (output.floorData != null) index.writeByte((childrenNum - 1).toByte())
                }
                strategy.save(node.labels, index)
                for (i in 0 until childrenNum) writeNBytes(bottomFp - node.fps[i], childrenFpBytes, index)
                output?.floorData?.let { index.writeBytes(it, 0, it.size) }
            }
        }
        return bottomFp
    }

    private fun encode(output: TrieOutput): Long =
        (if (output.floorData != null) NON_LEAF_NODE_HAS_FLOOR else 0L) or (if (output.hasTerms) NON_LEAF_NODE_HAS_TERMS else 0L) or (output.fp shl 2)

    internal fun bytesRequired(v: Long): Int = 8 - ((v or 1L).countLeadingZeroBits() ushr 3)

    private fun writeNBytes(value: Long, n: Int, out: DataOutput) {
        var v = value
        repeat(n) {
            out.writeByte(v.toByte())
            v = v ushr 8
        }
    }

    private fun commonPrefix(a: ByteArray, b: ByteArray): Int {
        val n = minOf(a.size, b.size)
        for (i in 0 until n) if (a[i] != b[i]) return i
        return n
    }

    /** Compares two byte strings as unsigned bytes, the order Lucene sorts terms in. */
    public fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
        val n = minOf(a.size, b.size)
        for (i in 0 until n) {
            val c = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (c != 0) return c
        }
        return a.size - b.size
    }
}

/** How a multi-child trie node stores its child labels; [code] is the value written in the node header. */
internal enum class ChildStrategy(val code: Int) {
    ReverseArray(0) {
        override fun needBytes(minLabel: Int, maxLabel: Int, labelCount: Int): Int = (maxLabel - minLabel + 1) - labelCount + 1

        override fun save(labels: List<Int>, out: IndexOutput) {
            out.writeByte(labels.last().toByte())
            var lastLabel = labels[0]
            for (i in 1 until labels.size) {
                while (++lastLabel < labels[i]) out.writeByte(lastLabel.toByte())
            }
        }

        override fun lookup(target: Int, reader: TrieReader, offset: Long, strategyBytes: Int, minLabel: Int): Int {
            val maxLabel = reader.byteAt(offset)
            if (target >= maxLabel) return if (target == maxLabel) maxLabel - minLabel - strategyBytes + 1 else -1
            if (strategyBytes == 1) return target - minLabel
            var low = 0
            var high = strategyBytes - 2
            while (low <= high) {
                val mid = (low + high) ushr 1
                val midLabel = reader.byteAt(offset + 1 + mid)
                when {
                    midLabel < target -> low = mid + 1
                    midLabel > target -> high = mid - 1
                    else -> return -1
                }
            }
            return target - minLabel - low
        }
    },
    Array(1) {
        override fun needBytes(minLabel: Int, maxLabel: Int, labelCount: Int): Int = labelCount - 1

        override fun save(labels: List<Int>, out: IndexOutput) {
            for (i in 1 until labels.size) out.writeByte(labels[i].toByte())
        }

        override fun lookup(target: Int, reader: TrieReader, offset: Long, strategyBytes: Int, minLabel: Int): Int {
            var low = 0
            var high = strategyBytes - 1
            while (low <= high) {
                val mid = (low + high) ushr 1
                val midLabel = reader.byteAt(offset + mid)
                when {
                    midLabel < target -> low = mid + 1
                    midLabel > target -> high = mid - 1
                    else -> return mid + 1
                }
            }
            return -1
        }
    },
    Bits(2) {
        override fun needBytes(minLabel: Int, maxLabel: Int, labelCount: Int): Int = (maxLabel - minLabel + 1 + 7) ushr 3

        override fun save(labels: List<Int>, out: IndexOutput) {
            var presence = 1
            var presenceIndex = 0
            var previous = labels[0]
            for (i in 1 until labels.size) {
                presenceIndex += labels[i] - previous
                while (presenceIndex >= 8) {
                    out.writeByte(presence.toByte())
                    presence = 0
                    presenceIndex -= 8
                }
                presence = presence or (1 shl presenceIndex)
                previous = labels[i]
            }
            out.writeByte(presence.toByte())
        }

        override fun lookup(target: Int, reader: TrieReader, offset: Long, strategyBytes: Int, minLabel: Int): Int {
            val bitIndex = target - minLabel
            if (bitIndex >= strategyBytes shl 3) return -1
            val wordIndex = bitIndex ushr 6
            val wordFp = offset + (wordIndex shl 3)
            val word = reader.longAt(wordFp)
            val mask = 1L shl bitIndex
            if (word and mask == 0L) return -1
            var pos = 0
            var fp = offset
            while (fp < wordFp) {
                pos += reader.longAt(fp).countOneBits()
                fp += 8
            }
            return pos + (word and (mask - 1)).countOneBits()
        }
    },
    ;

    abstract fun needBytes(minLabel: Int, maxLabel: Int, labelCount: Int): Int

    abstract fun save(labels: List<Int>, out: IndexOutput)

    abstract fun lookup(target: Int, reader: TrieReader, offset: Long, strategyBytes: Int, minLabel: Int): Int

    companion object {
        private val priorityOrder = listOf(Bits, Array, ReverseArray)

        fun choose(minLabel: Int, maxLabel: Int, labelCount: Int): ChildStrategy =
            priorityOrder.minBy { it.needBytes(minLabel, maxLabel, labelCount) }

        fun byCode(code: Int): ChildStrategy = entries.first { it.code == code }
    }
}

/**
 * Reads a prefix trie written by [TrieWriter] or Lucene, starting from the node at [rootFp] within
 * [input], which must cover exactly the trie's bytes.
 */
public class TrieReader(private val input: IndexInput, rootFp: Long) {
    /** A loaded trie node. */
    public class Node internal constructor() {
        internal var fp = 0L
        internal var sign = 0
        internal var childDeltaFp = 0L
        internal var strategyFp = 0L
        internal var strategyCode = 0
        internal var strategyBytes = 0
        internal var childrenDeltaFpBytes = 0
        internal var minChildLabel = 0

        /** The label of the arc leading to this node; meaningless on the root. */
        public var label: Int = 0
            internal set

        /** File pointer of the terms block this prefix points to, or -1 if the node has no output. */
        public var outputFp: Long = -1
            internal set

        /** Whether the pointed-to block holds terms. */
        public var hasTerms: Boolean = false
            internal set

        /** Position of this node's floor data in the trie input, or -1 if none. */
        public var floorDataFp: Long = -1
            internal set

        /** Whether this node has an output. */
        public val hasOutput: Boolean get() = outputFp != -1L
    }

    /** The root node, for the empty prefix. */
    public val root: Node = Node().also { load(it, rootFp) }

    /** Returns the child of [parent] reached by byte [label] (0..255), or null if there is none. */
    public fun child(parent: Node, label: Int): Node? {
        when (parent.sign) {
            SIGN_NO_CHILDREN -> return null
            SIGN_MULTI_CHILDREN -> {
                val position = when {
                    label == parent.minChildLabel -> 0
                    label > parent.minChildLabel -> ChildStrategy.byCode(parent.strategyCode)
                        .lookup(label, this, parent.strategyFp, parent.strategyBytes, parent.minChildLabel)
                    else -> -1
                }
                if (position < 0) return null
                val pos = parent.strategyFp + parent.strategyBytes + parent.childrenDeltaFpBytes.toLong() * position
                val fp = parent.fp - (longAt(pos) and mask(parent.childrenDeltaFpBytes - 1))
                return Node().also { it.label = label; load(it, fp) }
            }
            else -> {
                if (label != parent.minChildLabel) return null
                return Node().also { it.label = label; load(it, parent.fp - parent.childDeltaFp) }
            }
        }
    }

    /** Returns the node at exactly [key], or null if no key in the trie starts with [key]. */
    public fun find(key: ByteArray): Node? {
        var node = root
        for (b in key) node = child(node, b.toInt() and 0xFF) ?: return null
        return node
    }

    /** Positions [input] at [node]'s floor data, so a block tree reader can decode it in place. */
    public fun seekToFloorData(node: Node): IndexInput {
        require(node.floorDataFp != -1L) { "node has no floor data" }
        input.seek(node.floorDataFp)
        return input
    }

    internal fun longAt(fp: Long): Long {
        input.seek(fp)
        return input.readLong()
    }

    internal fun byteAt(fp: Long): Int {
        input.seek(fp)
        return input.readByte().toInt() and 0xFF
    }

    private fun load(node: Node, fp: Long) {
        node.fp = fp
        val termLong = longAt(fp)
        val term = termLong.toInt()
        node.sign = term and 0x03
        when (node.sign) {
            SIGN_NO_CHILDREN -> {
                val fpBytesMinus1 = (term ushr 2) and 0x07
                node.outputFp = if (fpBytesMinus1 <= 6) (termLong ushr 8) and mask(fpBytesMinus1) else longAt(fp + 1)
                node.hasTerms = term and LEAF_NODE_HAS_TERMS != 0
                node.floorDataFp = if (term and LEAF_NODE_HAS_FLOOR != 0) fp + 2 + fpBytesMinus1 else -1
            }
            SIGN_MULTI_CHILDREN -> {
                node.childrenDeltaFpBytes = ((term ushr 2) and 0x07) + 1
                node.strategyCode = (term ushr 9) and 0x03
                node.strategyBytes = ((term ushr 11) and 0x1F) + 1
                node.minChildLabel = (term ushr 16) and 0xFF
                if (term and 0x20 != 0) {
                    val outBytesMinus1 = (term ushr 6) and 0x07
                    val l = if (outBytesMinus1 <= 4) termLong ushr 24 else longAt(fp + 3)
                    val encoded = l and mask(outBytesMinus1)
                    node.outputFp = encoded ushr 2
                    node.hasTerms = encoded and NON_LEAF_NODE_HAS_TERMS != 0L
                    if (encoded and NON_LEAF_NODE_HAS_FLOOR != 0L) {
                        val offset = fp + 4 + outBytesMinus1
                        val childrenNum = byteAt(offset).toLong() + 1
                        node.strategyFp = offset + 1
                        node.floorDataFp = node.strategyFp + node.strategyBytes + childrenNum * node.childrenDeltaFpBytes
                    } else {
                        node.floorDataFp = -1
                        node.strategyFp = fp + 4 + outBytesMinus1
                    }
                } else {
                    node.outputFp = -1
                    node.floorDataFp = -1
                    node.strategyFp = fp + 3
                }
            }
            else -> {
                val childBytesMinus1 = (term ushr 2) and 0x07
                val l = if (childBytesMinus1 <= 5) termLong ushr 16 else longAt(fp + 2)
                node.childDeltaFp = l and mask(childBytesMinus1)
                node.minChildLabel = (term ushr 8) and 0xFF
                if (node.sign == SIGN_SINGLE_CHILD_WITHOUT_OUTPUT) {
                    node.outputFp = -1
                    node.floorDataFp = -1
                } else {
                    val outBytesMinus1 = (term ushr 5) and 0x07
                    val offset = fp + childBytesMinus1 + 3
                    val encoded = longAt(offset) and mask(outBytesMinus1)
                    node.outputFp = encoded ushr 2
                    node.hasTerms = encoded and NON_LEAF_NODE_HAS_TERMS != 0L
                    node.floorDataFp = if (encoded and NON_LEAF_NODE_HAS_FLOOR != 0L) offset + outBytesMinus1 + 1 else -1
                }
            }
        }
    }

    private companion object {
        const val SIGN_NO_CHILDREN = 0x00
        const val SIGN_SINGLE_CHILD_WITHOUT_OUTPUT = 0x02
        const val SIGN_MULTI_CHILDREN = 0x03
        const val LEAF_NODE_HAS_TERMS = 1 shl 5
        const val LEAF_NODE_HAS_FLOOR = 1 shl 6
        const val NON_LEAF_NODE_HAS_TERMS = 1L shl 1
        const val NON_LEAF_NODE_HAS_FLOOR = 1L shl 0

        fun mask(bytesMinus1: Int): Long = if (bytesMinus1 >= 7) -1L else (1L shl (8 * (bytesMinus1 + 1))) - 1
    }
}
