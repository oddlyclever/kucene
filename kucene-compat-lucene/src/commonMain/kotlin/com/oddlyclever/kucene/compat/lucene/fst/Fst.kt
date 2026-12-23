package com.oddlyclever.kucene.compat.lucene.fst

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Specifies the allowed label width for transitions in an [Fst] (Lucene's `FST.INPUT_TYPE`; also
 * exposed via top-level [INPUT_TYPE]).
 */
public enum class InputType(internal val code: Byte) {
    /** Unsigned 8-bit byte labels (`0..255`). */
    Byte1(0),

    /** Unsigned 16-bit short labels (`0..65535`). */
    Byte2(1),

    /** Signed 32-bit `VInt` labels (e.g. Unicode code points). */
    Byte4(2),
}

/**
 * Serialized header metadata describing an [Fst] (Lucene's `FST.FSTMetadata`; also exposed via
 * top-level [FSTMetadata]).
 */
public class FstMetadata<T>(
    public val inputType: InputType,
    public val outputs: Outputs<T>,
    emptyOutput: T?,
    startNode: Long,
    public val version: Int,
    numBytes: Long,
) {
    /** Output emitted for the empty input, or `null` if empty input is not accepted. */
    public var emptyOutput: T? = emptyOutput
        internal set

    /** Byte address of the FST root node (`0` if empty string only, `-1` if unfinished). */
    public var startNode: Long = startNode
        internal set

    /** Total length in bytes of the serialized FST node graph. */
    public var numBytes: Long = numBytes
        internal set

    /** Encodes this metadata header to [metaOut] using Apache Lucene's binary `FST` header format. */
    public fun save(metaOut: DataOutput) {
        CodecUtil.writeHeader(metaOut, Fst.FILE_FORMAT_NAME, Fst.VERSION_CURRENT)
        val empty = emptyOutput
        if (empty != null) {
            metaOut.writeByte(1)
            val ros = ByteArrayDataOutput()
            outputs.writeFinalOutput(empty, ros)
            val emptyBytes = ros.toByteArray()
            val stopAt = emptyBytes.size / 2
            for (i in 0 until stopAt) {
                val j = emptyBytes.size - 1 - i
                val tmp = emptyBytes[i]
                emptyBytes[i] = emptyBytes[j]
                emptyBytes[j] = tmp
            }
            metaOut.writeVInt(emptyBytes.size)
            if (emptyBytes.isNotEmpty()) {
                metaOut.writeBytes(emptyBytes, 0, emptyBytes.size)
            }
        } else {
            metaOut.writeByte(0)
        }
        metaOut.writeByte(inputType.code)
        metaOut.writeVLong(startNode)
        metaOut.writeVLong(numBytes)
    }
}

/**
 * Apache Lucene-compatible Finite State Transducer (FST) reader and lookup structure.
 */
public class Fst<T>(
    public val metadata: FstMetadata<T>,
    private val fstReader: FstReader,
) {
    /** Output algebra for arcs and terminal states in this transducer. */
    public val outputs: Outputs<T> = metadata.outputs

    /** Total serialized FST node byte length. */
    public val numBytes: Long get() = metadata.numBytes

    /** Returns [numBytes], matching Lucene's `FST.numBytes`. */
    public fun numBytes(): Long = metadata.numBytes

    /** Output for the empty input sequence, or `null` if not accepted. */
    public val emptyOutput: T? get() = metadata.emptyOutput

    /** Returns a fresh [BytesReader] backed by this FST's store. */
    public fun getBytesReader(): BytesReader = fstReader.getReverseBytesReader()

    /** Saves both metadata and serialized node bytes to [metaOut] and [out]. */
    public fun save(metaOut: DataOutput, out: DataOutput) {
        metadata.save(metaOut)
        fstReader.writeTo(out)
    }

    /** Looks up the output for an integer sequence [input] (`offset until offset + length`), or `null` if absent. */
    public fun get(input: IntArray, offset: Int = 0, length: Int = input.size - offset): T? {
        require(offset >= 0 && length >= 0 && offset + length <= input.size) {
            "Invalid range: offset=$offset length=$length size=${input.size}"
        }
        val arc = getFirstArc(Arc())
        val reader = getBytesReader()
        var output = outputs.noOutput
        for (i in 0 until length) {
            findTargetArc(input[offset + i], arc, arc, reader) ?: return null
            output = outputs.add(output, arc.output ?: outputs.noOutput)
        }
        return if (arc.isFinal) {
            outputs.add(output, arc.nextFinalOutput ?: outputs.noOutput)
        } else {
            null
        }
    }

    /** Looks up the output for a [InputType.Byte1] byte sequence [input], or `null` if absent. */
    public fun get(input: ByteArray, offset: Int = 0, length: Int = input.size - offset): T? {
        require(metadata.inputType == InputType.Byte1) {
            "ByteArray lookup requires InputType.Byte1 (was ${metadata.inputType})"
        }
        require(offset >= 0 && length >= 0 && offset + length <= input.size) {
            "Invalid range: offset=$offset length=$length size=${input.size}"
        }
        val arc = getFirstArc(Arc())
        val reader = getBytesReader()
        var output = outputs.noOutput
        for (i in 0 until length) {
            findTargetArc(input[offset + i].toInt() and 0xFF, arc, arc, reader) ?: return null
            output = outputs.add(output, arc.output ?: outputs.noOutput)
        }
        return if (arc.isFinal) {
            outputs.add(output, arc.nextFinalOutput ?: outputs.noOutput)
        } else {
            null
        }
    }

    /** Looks up the output for [input], or `null` if absent. */
    public fun get(input: BytesRef): T? = get(input.bytes, input.offset, input.length)

    /** Reads one transition label according to [FstMetadata.inputType]. */
    public fun readLabel(input: DataInput): Int =
        when (metadata.inputType) {
            InputType.Byte1 -> input.readByte().toInt() and 0xFF
            InputType.Byte2 -> {
                val raw = input.readShort().toInt() and 0xFFFF
                if (metadata.version < VERSION_LITTLE_ENDIAN) {
                    ((raw and 0xFF) shl 8) or (raw ushr 8)
                } else {
                    raw
                }
            }
            InputType.Byte4 -> input.readVInt()
        }

    /** Initializes [arc] as the virtual incoming arc to the start node of this FST. */
    public fun getFirstArc(arc: Arc<T>): Arc<T> {
        val noOut = outputs.noOutput
        val empty = metadata.emptyOutput
        if (empty != null) {
            arc.flags = (BIT_FINAL_ARC or BIT_LAST_ARC).toByte()
            arc.nextFinalOutput = empty
            if (!outputs.isNoOutput(empty)) {
                arc.flags = (arc.flags.toInt() or BIT_ARC_HAS_FINAL_OUTPUT).toByte()
            }
        } else {
            arc.flags = BIT_LAST_ARC.toByte()
            arc.nextFinalOutput = noOut
        }
        arc.output = noOut
        arc.target = metadata.startNode
        return arc
    }

    /** Follows [follow] and reads the first arc of its target node into [arc]. */
    public fun readFirstTargetArc(follow: Arc<T>, arc: Arc<T>, input: BytesReader): Arc<T> {
        if (follow.isFinal) {
            arc.label = END_LABEL
            arc.output = follow.nextFinalOutput ?: outputs.noOutput
            var flags = BIT_FINAL_ARC
            if (follow.target <= 0L) {
                flags = flags or BIT_LAST_ARC
            } else {
                arc.nextArc = follow.target
            }
            arc.flags = flags.toByte()
            arc.target = FINAL_END_NODE
            arc.nodeFlags = arc.flags
            arc.bytesPerArc = 0
            return arc
        }
        return readFirstRealTargetArc(follow.target, arc, input)
    }

    /** Reads the first physical outgoing arc from the node at [nodeAddress] into [arc]. */
    public fun readFirstRealTargetArc(nodeAddress: Long, arc: Arc<T>, input: BytesReader): Arc<T> {
        readFirstArcInfo(nodeAddress, arc, input)
        return readNextRealArc(arc, input)
    }

    /** Follows [follow] and reads the last outgoing arc of its target node into [arc]. */
    public fun readLastTargetArc(follow: Arc<T>, arc: Arc<T>, input: BytesReader): Arc<T> {
        if (!targetHasArcs(follow)) {
            require(follow.isFinal) { "readLastTargetArc on non-final dead-end follow arc" }
            arc.label = END_LABEL
            arc.target = FINAL_END_NODE
            arc.output = follow.nextFinalOutput ?: outputs.noOutput
            arc.flags = BIT_LAST_ARC.toByte()
            arc.nodeFlags = arc.flags
            return arc
        }
        input.position = follow.target
        val flags = input.readByte()
        arc.nodeFlags = flags
        if (flags == ARCS_FOR_BINARY_SEARCH ||
            flags == ARCS_FOR_DIRECT_ADDRESSING ||
            flags == ARCS_FOR_CONTINUOUS
        ) {
            arc.numArcs = input.readVInt()
            arc.bytesPerArc = input.readVInt()
            when (flags) {
                ARCS_FOR_DIRECT_ADDRESSING -> {
                    readPresenceBytes(arc, input)
                    arc.firstLabel = readLabel(input)
                    arc.posArcsStart = input.position
                    readLastArcByDirectAddressing(arc, input)
                }
                ARCS_FOR_BINARY_SEARCH -> {
                    arc.arcIdx = arc.numArcs - 2
                    arc.posArcsStart = input.position
                    readNextRealArc(arc, input)
                }
                else -> {
                    arc.firstLabel = readLabel(input)
                    arc.posArcsStart = input.position
                    readLastArcByContinuous(arc, input)
                }
            }
        } else {
            arc.flags = flags
            arc.bytesPerArc = 0
            while (!arc.isLast) {
                readLabel(input)
                if (arc.flag(BIT_ARC_HAS_OUTPUT)) {
                    outputs.skipOutput(input)
                }
                if (arc.flag(BIT_ARC_HAS_FINAL_OUTPUT)) {
                    outputs.skipFinalOutput(input)
                }
                if (!arc.flag(BIT_STOP_NODE) && !arc.flag(BIT_TARGET_NEXT)) {
                    readUnpackedNodeTarget(input)
                }
                arc.flags = input.readByte()
            }
            input.skipBytes(-1L)
            arc.nextArc = input.position
            readNextRealArc(arc, input)
        }
        return arc
    }

    /** Advances [arc] in place to the next sibling arc (handling synthetic [END_LABEL] final arcs). */
    public fun readNextArc(arc: Arc<T>, input: BytesReader): Arc<T> {
        if (arc.label == END_LABEL) {
            if (arc.nextArc <= 0L) {
                throw IllegalArgumentException("cannot readNextArc when arc.isLast=true")
            }
            return readFirstRealTargetArc(arc.nextArc, arc, input)
        }
        return readNextRealArc(arc, input)
    }

    /** Peeks at the label of the next sibling arc without altering [arc]. */
    public fun readNextArcLabel(arc: Arc<T>, input: BytesReader): Int {
        require(!arc.isLast) { "Cannot readNextArcLabel when arc.isLast=true" }
        if (arc.label == END_LABEL) {
            input.position = arc.nextArc
            val flags = input.readByte()
            if (flags == ARCS_FOR_BINARY_SEARCH ||
                flags == ARCS_FOR_DIRECT_ADDRESSING ||
                flags == ARCS_FOR_CONTINUOUS
            ) {
                val numArcs = input.readVInt()
                input.readVInt()
                if (flags == ARCS_FOR_BINARY_SEARCH) {
                    input.readByte()
                } else if (flags == ARCS_FOR_DIRECT_ADDRESSING) {
                    input.skipBytes(getNumPresenceBytes(numArcs).toLong())
                }
            }
            return readLabel(input)
        }
        when (arc.nodeFlags) {
            ARCS_FOR_BINARY_SEARCH -> {
                input.position = arc.posArcsStart - (1 + arc.arcIdx) * arc.bytesPerArc.toLong() - 1L
            }
            ARCS_FOR_DIRECT_ADDRESSING -> {
                val nextIndex = Arc.BitTable.nextBitSet(arc.arcIdx, arc, input)
                return arc.firstLabel + nextIndex
            }
            ARCS_FOR_CONTINUOUS -> {
                return arc.firstLabel + arc.arcIdx + 1
            }
            else -> {
                input.position = arc.nextArc - 1L
            }
        }
        return readLabel(input)
    }

    /** Reads arc index [idx] inside a binary-search node. */
    public fun readArcByIndex(arc: Arc<T>, input: BytesReader, idx: Int): Arc<T> {
        require(arc.bytesPerArc > 0 && arc.nodeFlags == ARCS_FOR_BINARY_SEARCH)
        require(idx in 0 until arc.numArcs) { "idx=$idx numArcs=${arc.numArcs}" }
        input.position = arc.posArcsStart - idx.toLong() * arc.bytesPerArc.toLong()
        arc.arcIdx = idx
        arc.flags = input.readByte()
        return readArc(arc, input)
    }

    /** Reads arc at [rangeIndex] inside a continuous-label node. */
    public fun readArcByContinuous(arc: Arc<T>, input: BytesReader, rangeIndex: Int): Arc<T> {
        require(rangeIndex in 0 until arc.numArcs) { "rangeIndex=$rangeIndex numArcs=${arc.numArcs}" }
        input.position = arc.posArcsStart - rangeIndex.toLong() * arc.bytesPerArc.toLong()
        arc.arcIdx = rangeIndex
        arc.flags = input.readByte()
        return readArc(arc, input)
    }

    /** Reads present arc at [rangeIndex] inside a direct-addressing node. */
    public fun readArcByDirectAddressing(arc: Arc<T>, input: BytesReader, rangeIndex: Int): Arc<T> {
        require(rangeIndex in 0 until arc.numArcs) { "rangeIndex=$rangeIndex numArcs=${arc.numArcs}" }
        val presenceIndex = Arc.BitTable.countBitsUpTo(rangeIndex, arc, input)
        return readArcByDirectAddressing(arc, input, rangeIndex, presenceIndex)
    }

    /** Reads the last arc inside a direct-addressing node. */
    public fun readLastArcByDirectAddressing(arc: Arc<T>, input: BytesReader): Arc<T> {
        val presenceIndex = Arc.BitTable.countBits(arc, input) - 1
        return readArcByDirectAddressing(arc, input, arc.numArcs - 1, presenceIndex)
    }

    /** Reads the last arc inside a continuous-label node. */
    public fun readLastArcByContinuous(arc: Arc<T>, input: BytesReader): Arc<T> =
        readArcByContinuous(arc, input, arc.numArcs - 1)

    /** Advances [arc] in place to the next physical arc in the same node. */
    public fun readNextRealArc(arc: Arc<T>, input: BytesReader): Arc<T> {
        when (arc.nodeFlags) {
            ARCS_FOR_BINARY_SEARCH, ARCS_FOR_CONTINUOUS -> {
                arc.arcIdx++
                input.position = arc.posArcsStart - arc.arcIdx.toLong() * arc.bytesPerArc.toLong()
                arc.flags = input.readByte()
            }
            ARCS_FOR_DIRECT_ADDRESSING -> {
                val nextIndex = Arc.BitTable.nextBitSet(arc.arcIdx, arc, input)
                return readArcByDirectAddressing(arc, input, nextIndex, arc.presenceIndex + 1)
            }
            else -> {
                input.position = arc.nextArc
                arc.flags = input.readByte()
            }
        }
        return readArc(arc, input)
    }

    /** Finds the outgoing arc matching [labelToMatch] from [follow.target], writing into [arc]. */
    public fun findTargetArc(labelToMatch: Int, follow: Arc<T>, arc: Arc<T>, input: BytesReader): Arc<T>? {
        if (labelToMatch == END_LABEL) {
            return if (follow.isFinal) {
                if (follow.target <= 0L) {
                    arc.flags = BIT_LAST_ARC.toByte()
                } else {
                    arc.flags = 0
                    arc.nextArc = follow.target
                }
                arc.output = follow.nextFinalOutput ?: outputs.noOutput
                arc.label = END_LABEL
                arc.nodeFlags = arc.flags
                arc
            } else {
                null
            }
        }

        if (!targetHasArcs(follow)) return null

        input.position = follow.target
        val nodeFlags = input.readByte()
        arc.nodeFlags = nodeFlags

        when (nodeFlags) {
            ARCS_FOR_DIRECT_ADDRESSING -> {
                arc.numArcs = input.readVInt()
                arc.bytesPerArc = input.readVInt()
                readPresenceBytes(arc, input)
                arc.firstLabel = readLabel(input)
                arc.posArcsStart = input.position

                val arcIndex = labelToMatch - arc.firstLabel
                if (arcIndex < 0 || arcIndex >= arc.numArcs) return null
                if (!Arc.BitTable.isBitSet(arcIndex, arc, input)) return null
                return readArcByDirectAddressing(arc, input, arcIndex)
            }
            ARCS_FOR_BINARY_SEARCH -> {
                arc.numArcs = input.readVInt()
                arc.bytesPerArc = input.readVInt()
                arc.posArcsStart = input.position

                var low = 0
                var high = arc.numArcs - 1
                while (low <= high) {
                    val mid = (low + high) ushr 1
                    input.position = arc.posArcsStart - (arc.bytesPerArc.toLong() * mid + 1L)
                    val midLabel = readLabel(input)
                    val cmp = midLabel - labelToMatch
                    if (cmp < 0) {
                        low = mid + 1
                    } else if (cmp > 0) {
                        high = mid - 1
                    } else {
                        arc.arcIdx = mid - 1
                        return readNextRealArc(arc, input)
                    }
                }
                return null
            }
            ARCS_FOR_CONTINUOUS -> {
                arc.numArcs = input.readVInt()
                arc.bytesPerArc = input.readVInt()
                arc.firstLabel = readLabel(input)
                arc.posArcsStart = input.position
                val arcIndex = labelToMatch - arc.firstLabel
                if (arcIndex < 0 || arcIndex >= arc.numArcs) return null
                arc.arcIdx = arcIndex - 1
                return readNextRealArc(arc, input)
            }
        }

        readFirstArcInfo(follow.target, arc, input)
        input.position = arc.nextArc
        while (true) {
            val flags = input.readByte()
            arc.flags = flags
            val pos = input.position
            val label = readLabel(input)
            if (label == labelToMatch) {
                input.position = pos
                return readArc(arc, input)
            } else if (label > labelToMatch || arc.isLast) {
                return null
            } else {
                if (flag(flags.toInt(), BIT_ARC_HAS_OUTPUT)) {
                    outputs.skipOutput(input)
                }
                if (flag(flags.toInt(), BIT_ARC_HAS_FINAL_OUTPUT)) {
                    outputs.skipFinalOutput(input)
                }
                if (!flag(flags.toInt(), BIT_STOP_NODE) && !flag(flags.toInt(), BIT_TARGET_NEXT)) {
                    readUnpackedNodeTarget(input)
                }
            }
        }
    }

    internal fun isExpandedTarget(follow: Arc<T>, input: BytesReader): Boolean {
        if (!targetHasArcs(follow)) return false
        input.position = follow.target
        val flags = input.readByte()
        return flags == ARCS_FOR_BINARY_SEARCH ||
            flags == ARCS_FOR_DIRECT_ADDRESSING ||
            flags == ARCS_FOR_CONTINUOUS
    }

    private fun readFirstArcInfo(nodeAddress: Long, arc: Arc<T>, input: BytesReader) {
        input.position = nodeAddress
        val flags = input.readByte()
        arc.nodeFlags = flags
        if (flags == ARCS_FOR_BINARY_SEARCH ||
            flags == ARCS_FOR_DIRECT_ADDRESSING ||
            flags == ARCS_FOR_CONTINUOUS
        ) {
            arc.numArcs = input.readVInt()
            arc.bytesPerArc = input.readVInt()
            arc.arcIdx = -1
            if (flags == ARCS_FOR_DIRECT_ADDRESSING) {
                readPresenceBytes(arc, input)
                arc.firstLabel = readLabel(input)
                arc.presenceIndex = -1
            } else if (flags == ARCS_FOR_CONTINUOUS) {
                arc.firstLabel = readLabel(input)
            }
            arc.posArcsStart = input.position
        } else {
            arc.nextArc = nodeAddress
            arc.bytesPerArc = 0
        }
    }

    private fun readArcByDirectAddressing(
        arc: Arc<T>,
        input: BytesReader,
        rangeIndex: Int,
        presenceIndex: Int,
    ): Arc<T> {
        input.position = arc.posArcsStart - presenceIndex.toLong() * arc.bytesPerArc.toLong()
        arc.arcIdx = rangeIndex
        arc.presenceIndex = presenceIndex
        arc.flags = input.readByte()
        return readArc(arc, input)
    }

    private fun readArc(arc: Arc<T>, input: BytesReader): Arc<T> {
        arc.label =
            if (arc.nodeFlags == ARCS_FOR_DIRECT_ADDRESSING || arc.nodeFlags == ARCS_FOR_CONTINUOUS) {
                arc.firstLabel + arc.arcIdx
            } else {
                readLabel(input)
            }

        arc.output =
            if (arc.flag(BIT_ARC_HAS_OUTPUT)) outputs.read(input) else outputs.noOutput

        arc.nextFinalOutput =
            if (arc.flag(BIT_ARC_HAS_FINAL_OUTPUT)) outputs.readFinalOutput(input) else outputs.noOutput

        if (arc.flag(BIT_STOP_NODE)) {
            arc.target = if (arc.flag(BIT_FINAL_ARC)) FINAL_END_NODE else NON_FINAL_END_NODE
            arc.nextArc = input.position
        } else if (arc.flag(BIT_TARGET_NEXT)) {
            arc.nextArc = input.position
            if (!arc.flag(BIT_LAST_ARC)) {
                if (arc.bytesPerArc == 0) {
                    seekToNextNode(input)
                } else {
                    val count =
                        if (arc.nodeFlags == ARCS_FOR_DIRECT_ADDRESSING) {
                            Arc.BitTable.countBits(arc, input)
                        } else {
                            arc.numArcs
                        }
                    input.position = arc.posArcsStart - arc.bytesPerArc.toLong() * count.toLong()
                }
            }
            arc.target = input.position
        } else {
            arc.target = readUnpackedNodeTarget(input)
            arc.nextArc = input.position
        }
        return arc
    }

    private fun readPresenceBytes(arc: Arc<T>, input: BytesReader) {
        arc.bitTableStart = input.position
        input.skipBytes(getNumPresenceBytes(arc.numArcs).toLong())
    }

    private fun seekToNextNode(input: BytesReader) {
        while (true) {
            val flags = input.readByte().toInt()
            readLabel(input)
            if (flag(flags, BIT_ARC_HAS_OUTPUT)) {
                outputs.skipOutput(input)
            }
            if (flag(flags, BIT_ARC_HAS_FINAL_OUTPUT)) {
                outputs.skipFinalOutput(input)
            }
            if (!flag(flags, BIT_STOP_NODE) && !flag(flags, BIT_TARGET_NEXT)) {
                readUnpackedNodeTarget(input)
            }
            if (flag(flags, BIT_LAST_ARC)) {
                return
            }
        }
    }

    private fun readUnpackedNodeTarget(input: BytesReader): Long = input.readVLong()

    /**
     * Mutable traversal cursor representing one transition in an [Fst].
     */
    public class Arc<T> {
        /** Label on this arc, or [END_LABEL] (`-1`) for synthetic final arcs. */
        public var label: Int = 0
            internal set

        /** Output emitted when traversing this arc. */
        public var output: T? = null
            internal set

        /** Byte address of this arc's target node, or `<= 0` for terminal nodes. */
        public var target: Long = 0L
            internal set

        /** Per-arc bitmask flags. */
        public var flags: Byte = 0
            internal set

        /** Final output carried if the source node is accepting via [END_LABEL]. */
        public var nextFinalOutput: T? = null
            internal set

        /** Node-level encoding flags ([ARCS_FOR_BINARY_SEARCH], [ARCS_FOR_DIRECT_ADDRESSING], [ARCS_FOR_CONTINUOUS]). */
        public var nodeFlags: Byte = 0
            internal set

        /** Fixed byte stride per arc (`> 0` for binary search, direct addressing, or continuous nodes). */
        public var bytesPerArc: Int = 0
            internal set

        /** Byte address of the first arc in a fixed-length arc table. */
        public var posArcsStart: Long = 0L
            internal set

        /** Current index inside a fixed-length arc table or label range. */
        public var arcIdx: Int = 0
            internal set

        /** Arc count (for binary search) or label range span (for direct addressing / continuous nodes). */
        public var numArcs: Int = 0
            internal set

        internal var nextArc: Long = 0L
        internal var bitTableStart: Long = 0L
        internal var firstLabel: Int = 0
        internal var presenceIndex: Int = 0

        /** `true` if this arc is the last outgoing arc of its node. */
        public val isLast: Boolean get() = flag(BIT_LAST_ARC)

        /** `true` if the target reached by this arc accepts an input sequence. */
        public val isFinal: Boolean get() = flag(BIT_FINAL_ARC)

        internal fun flag(mask: Int): Boolean = Fst.flag(flags.toInt(), mask)

        /** Copies all fields from [other] into this arc and returns `this`. */
        public fun copyFrom(other: Arc<T>): Arc<T> {
            label = other.label
            target = other.target
            flags = other.flags
            output = other.output
            nextFinalOutput = other.nextFinalOutput
            nextArc = other.nextArc
            nodeFlags = other.nodeFlags
            bytesPerArc = other.bytesPerArc
            posArcsStart = other.posArcsStart
            arcIdx = other.arcIdx
            numArcs = other.numArcs
            bitTableStart = other.bitTableStart
            firstLabel = other.firstLabel
            presenceIndex = other.presenceIndex
            return this
        }

        internal object BitTable {
            fun isBitSet(bitIndex: Int, arc: Arc<*>, reader: BytesReader): Boolean {
                reader.position = arc.bitTableStart
                return BitTableUtil.isBitSet(bitIndex, reader)
            }

            fun countBits(arc: Arc<*>, reader: BytesReader): Int {
                reader.position = arc.bitTableStart
                return BitTableUtil.countBits(getNumPresenceBytes(arc.numArcs), reader)
            }

            fun countBitsUpTo(bitIndex: Int, arc: Arc<*>, reader: BytesReader): Int {
                reader.position = arc.bitTableStart
                return BitTableUtil.countBitsUpTo(bitIndex, reader)
            }

            fun nextBitSet(bitIndex: Int, arc: Arc<*>, reader: BytesReader): Int {
                reader.position = arc.bitTableStart
                return BitTableUtil.nextBitSet(bitIndex, getNumPresenceBytes(arc.numArcs), reader)
            }

            fun previousBitSet(bitIndex: Int, arc: Arc<*>, reader: BytesReader): Int {
                reader.position = arc.bitTableStart
                return BitTableUtil.previousBitSet(bitIndex, reader)
            }
        }
    }

    public companion object {
        internal const val BIT_FINAL_ARC: Int = 1 shl 0
        internal const val BIT_LAST_ARC: Int = 1 shl 1
        internal const val BIT_TARGET_NEXT: Int = 1 shl 2
        internal const val BIT_STOP_NODE: Int = 1 shl 3

        /** Flag set when an arc carries an output. */
        public const val BIT_ARC_HAS_OUTPUT: Int = 1 shl 4
        internal const val BIT_ARC_HAS_FINAL_OUTPUT: Int = 1 shl 5

        /** Node header marker for fixed-length binary-search arc tables. */
        public const val ARCS_FOR_BINARY_SEARCH: Byte = BIT_ARC_HAS_FINAL_OUTPUT.toByte()

        /** Node header marker for fixed-length direct-addressing arc tables with a presence bitset. */
        public const val ARCS_FOR_DIRECT_ADDRESSING: Byte = (1 shl 6).toByte()

        /** Node header marker for continuous-label fixed-length arc tables. */
        public const val ARCS_FOR_CONTINUOUS: Byte =
            (ARCS_FOR_DIRECT_ADDRESSING + ARCS_FOR_BINARY_SEARCH).toByte()

        internal const val FILE_FORMAT_NAME: String = "FST"

        /** Earliest supported Lucene FST binary format version (`6`). */
        public const val VERSION_START: Int = 6
        internal const val VERSION_LITTLE_ENDIAN: Int = 8

        /** Format version introduced in Lucene 9.0 (`8`). */
        public const val VERSION_90: Int = VERSION_LITTLE_ENDIAN

        /** Format version that introduced continuous-label arc arrays (`9`). */
        public const val VERSION_CONTINUOUS_ARCS: Int = 9

        /** Current Lucene FST binary format version (`9`). */
        public const val VERSION_CURRENT: Int = VERSION_CONTINUOUS_ARCS

        internal const val FINAL_END_NODE: Long = -1L
        internal const val NON_FINAL_END_NODE: Long = 0L

        /** Synthetic label for virtual final arcs (`-1`). */
        public const val END_LABEL: Int = -1

        private fun flag(flags: Int, bit: Int): Boolean = (flags and bit) != 0

        /** Returns `true` if [arc.target] points to a node with outgoing physical arcs. */
        public fun targetHasArcs(arc: Arc<*>): Boolean = arc.target > 0L

        /**
         * Reads the synthetic [END_LABEL] final arc from [follow] into [arc], returning [arc] if
         * [follow.isFinal] is `true` or `null` otherwise.
         */
        public fun <T> readEndArc(follow: Arc<T>, arc: Arc<T>): Arc<T>? {
            if (!follow.isFinal) return null
            arc.label = END_LABEL
            arc.output = follow.nextFinalOutput
            var flags = BIT_FINAL_ARC
            if (follow.target <= 0L) {
                flags = flags or BIT_LAST_ARC
            } else {
                arc.nextArc = follow.target
            }
            arc.flags = flags.toByte()
            arc.target = FINAL_END_NODE
            arc.nodeFlags = arc.flags
            arc.bytesPerArc = 0
            return arc
        }

        internal fun getNumPresenceBytes(labelRange: Int): Int = (labelRange + 7) shr 3

        /** Constructs an [Fst] from [metadata] and [reader], returning `null` if [metadata] is `null`. */
        public fun <T> fromFstReader(metadata: FstMetadata<T>?, reader: FstReader): Fst<T>? =
            if (metadata == null) null else Fst(metadata, reader)

        /** Alias for [fromFstReader] matching Lucene's `FST.fromFSTReader`. */
        public fun <T> fromFSTReader(metadata: FstMetadata<T>?, reader: FstReader): Fst<T>? =
            fromFstReader(metadata, reader)

        /** Reads [FstMetadata] serialized by Apache Lucene `FST.FSTMetadata.save`. */
        public fun <T> readMetadata(metaIn: DataInput, outputs: Outputs<T>): FstMetadata<T> {
            val version = CodecUtil.checkHeader(metaIn, FILE_FORMAT_NAME, VERSION_START, VERSION_CURRENT)
            val emptyOutput: T? = if (metaIn.readByte() == 1.toByte()) {
                val len = metaIn.readVInt()
                if (len < 0) throw CorruptIndexException("Invalid FST emptyOutput byte length: $len")
                val bytes = ByteArray(len)
                if (len > 0) {
                    metaIn.readBytes(bytes, 0, len)
                }
                val reader = ReverseBytesReader(bytes)
                if (len > 0) {
                    reader.position = (len - 1).toLong()
                }
                outputs.readFinalOutput(reader)
            } else {
                null
            }
            val inputType = when (val t = metaIn.readByte().toInt() and 0xFF) {
                0 -> InputType.Byte1
                1 -> InputType.Byte2
                2 -> InputType.Byte4
                else -> throw CorruptIndexException("Invalid FST input type: $t")
            }
            val startNode = metaIn.readVLong()
            val numBytes = metaIn.readVLong()
            return FstMetadata(inputType, outputs, emptyOutput, startNode, version, numBytes)
        }

        /** Reads both metadata from [metaIn] and serialized nodes from [dataIn] on-heap. */
        public fun <T> read(metaIn: DataInput, dataIn: DataInput, outputs: Outputs<T>): Fst<T> {
            val meta = readMetadata(metaIn, outputs)
            val store = OnHeapFstStore.read(dataIn, meta.numBytes)
            return Fst(meta, store)
        }
    }
}
