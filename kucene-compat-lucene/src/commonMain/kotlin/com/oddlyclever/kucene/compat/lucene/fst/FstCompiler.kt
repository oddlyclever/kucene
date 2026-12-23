package com.oddlyclever.kucene.compat.lucene.fst

import com.oddlyclever.kucene.store.DataOutput

/**
 * Builds a minimal serialized [Fst] from sorted input sequences and associated outputs, producing
 * binary streams byte-identical to Apache Lucene's `FSTCompiler`.
 */
public class FstCompiler<T>(
    public val inputType: InputType,
    public val outputs: Outputs<T>,
    public val allowFixedLengthArcs: Boolean = true,
    public val directAddressingMaxOversizingFactor: Float = DEFAULT_DIRECT_ADDRESSING_MAX_OVERSIZING_FACTOR,
    public val suffixRamLimitMB: Double = 32.0,
    public val version: Int = Fst.VERSION_CURRENT,
    dataOutput: DataOutput? = null,
) {
    private val noOutput: T = outputs.noOutput
    private val dataOutput: DataOutput = dataOutput ?: GrowableFstDataOutput()
    private val fst: Fst<T> = Fst(
        FstMetadata(inputType, outputs, null, -1L, version, 0L),
        NullFstReader,
    )
    private val dedupHash: NodeHash<T>?

    private var lastInput = IntArray(0)
    private var lastInputLen = 0
    private var paddingBytePending = true

    @Suppress("UNCHECKED_CAST")
    private var frontier: Array<UnCompiledNode<T>>

    private var lastFrozenNode: Long = 0L
    private var numBytesPerArc = IntArray(4)
    private var numLabelBytesPerArc = IntArray(4)
    private val fixedLengthArcsBuffer = FixedLengthArcsBuffer()
    private val scratchBytes = ScratchByteOutput()

    /** Total compiled arc count across all frozen nodes. */
    public var arcCount: Long = 0L
        private set

    private var nodeCountRaw: Long = 0L

    /** Total compiled node count (including the implicit empty final node). */
    public val nodeCount: Long get() = 1L + nodeCountRaw

    private var directAddressingExpansionCredit: Long = 0L
    private var numBytesWritten: Long = 1L // Reserve byte 0 so real node addresses are >= 1.

    init {
        require(version in Fst.VERSION_90..Fst.VERSION_CURRENT) {
            "Expected version in [${Fst.VERSION_90}, ${Fst.VERSION_CURRENT}], got $version"
        }
        require(suffixRamLimitMB >= 0.0) {
            "suffixRamLimitMB must be >= 0; got $suffixRamLimitMB"
        }
        dedupHash = if (suffixRamLimitMB > 0.0) NodeHash(this, suffixRamLimitMB) else null

        @Suppress("UNCHECKED_CAST")
        val initialFrontier = arrayOfNulls<UnCompiledNode<T>>(10) as Array<UnCompiledNode<T>>
        for (idx in initialFrontier.indices) {
            initialFrontier[idx] = UnCompiledNode(this, idx)
        }
        frontier = initialFrontier
    }

    /** Total bytes written to the FST stream so far. */
    public val fstSizeInBytes: Long get() = numBytesWritten

    /** Returns [fstSizeInBytes], matching Lucene's `FSTCompiler.fstSizeInBytes`. */
    public fun fstSizeInBytes(): Long = fstSizeInBytes

    /** Returns estimated FST RAM bytes used ([fstSizeInBytes] in Kucene), matching `FSTCompiler.fstRamBytesUsed`. */
    public fun fstRamBytesUsed(): Long = fstSizeInBytes

    /** Returns the [FstReader] over the compiled bytes when the compiler owns the output buffer. */
    public fun getFstReader(): FstReader {
        check(dataOutput is FstReader) {
            "Configured DataOutput does not implement FstReader: $dataOutput"
        }
        return dataOutput
    }

    /** Alias for [getFstReader], matching Lucene's `FSTCompiler.getFSTReader`. */
    public fun getFSTReader(): FstReader = getFstReader()

    /** Alias for [getFstReader], matching Lucene's `FSTCompiler.getOnHeapReaderWriter`. */
    public fun getOnHeapReaderWriter(): FstReader = getFstReader()

    /** Adds sorted [IntsRef] [input] mapped to [output]. */
    public fun add(input: IntsRef, output: T) {
        add(input.ints, output, input.offset, input.length)
    }

    /** Adds sorted integer sequence [input] (`offset until offset + length`) mapped to [output]. */
    public fun add(input: IntArray, output: T, offset: Int = 0, length: Int = input.size - offset) {
        require(offset >= 0 && length >= 0 && offset + length <= input.size) {
            "Invalid range: offset=$offset length=$length size=${input.size}"
        }
        val normalizedOutput = if (outputs.isNoOutput(output)) noOutput else output
        require(lastInputLen == 0 || compareInput(input, offset, length) >= 0) {
            "Inputs added out of sorted order"
        }

        if (length == 0) {
            frontier[0].isFinal = true
            setEmptyOutput(normalizedOutput)
            return
        }

        var pos1 = 0
        var pos2 = offset
        val pos1Stop = minOf(lastInputLen, length)
        while (pos1 < pos1Stop && lastInput[pos1] == input[pos2]) {
            pos1++
            pos2++
        }
        val prefixLenPlus1 = pos1 + 1

        if (frontier.size < length + 1) {
            val oldSize = frontier.size
            val grown = frontier.copyOf(maxOf(length + 1, oldSize * 2))
            @Suppress("UNCHECKED_CAST")
            val typed = grown as Array<UnCompiledNode<T>>
            for (idx in oldSize until typed.size) {
                typed[idx] = UnCompiledNode(this, idx)
            }
            frontier = typed
        }

        freezeTail(prefixLenPlus1)

        for (idx in prefixLenPlus1..length) {
            frontier[idx - 1].addArc(input[offset + idx - 1], frontier[idx])
        }

        val lastNode = frontier[length]
        if (lastInputLen != length || prefixLenPlus1 != length + 1) {
            lastNode.isFinal = true
            lastNode.output = noOutput
        }

        var remOutput = normalizedOutput
        for (idx in 1 until prefixLenPlus1) {
            val node = frontier[idx]
            val parentNode = frontier[idx - 1]
            val label = input[offset + idx - 1]
            val lastOut = parentNode.getLastOutput(label)
            val commonPrefix =
                if (!outputs.isNoOutput(lastOut)) {
                    val common = outputs.common(remOutput, lastOut)
                    val wordSuffix = outputs.subtract(lastOut, common)
                    parentNode.setLastOutput(label, common)
                    node.prependOutput(wordSuffix)
                    common
                } else {
                    noOutput
                }
            remOutput = outputs.subtract(remOutput, commonPrefix)
        }

        if (lastInputLen == length && prefixLenPlus1 == 1 + length) {
            lastNode.output = outputs.merge(lastNode.output, remOutput)
        } else {
            frontier[prefixLenPlus1 - 1].setLastOutput(
                input[offset + prefixLenPlus1 - 1],
                remOutput,
            )
        }

        if (lastInput.size < length) {
            lastInput = IntArray(length)
        }
        input.copyInto(lastInput, destinationOffset = 0, startIndex = offset, endIndex = offset + length)
        lastInputLen = length
    }

    /** Adds sorted unsigned-byte sequence [input] (`offset until offset + length`) mapped to [output]. */
    public fun add(input: ByteArray, output: T, offset: Int = 0, length: Int = input.size - offset) {
        require(inputType == InputType.Byte1) {
            "ByteArray input requires InputType.Byte1 (was $inputType)"
        }
        require(offset >= 0 && length >= 0 && offset + length <= input.size) {
            "Invalid range: offset=$offset length=$length size=${input.size}"
        }
        val ints = IntArray(length) { input[offset + it].toInt() and 0xFF }
        add(ints, output, 0, length)
    }

    /** Adds sorted [BytesRef] [input] mapped to [output]. */
    public fun add(input: BytesRef, output: T) {
        add(input.bytes, output, input.offset, input.length)
    }

    /**
     * Finalizes the transducer and returns its [FstMetadata], or `null` if no inputs were added.
     */
    public fun compile(): FstMetadata<T>? {
        val root = frontier[0]
        freezeTail(0)
        if (root.numArcs == 0) {
            if (fst.metadata.emptyOutput == null) {
                return null
            }
            writePaddingByte()
        }
        finish(compileNode(root).node)
        return fst.metadata
    }

    /** Compiles the transducer and wraps the result in an [Fst], or returns `null` if empty. */
    public fun compileToFst(): Fst<T>? {
        val meta = compile() ?: return null
        return Fst.fromFstReader(meta, getFstReader())
    }

    private fun compareInput(input: IntArray, offset: Int, length: Int): Int {
        val minLen = minOf(lastInputLen, length)
        for (i in 0 until minLen) {
            val cmp = input[offset + i].compareTo(lastInput[i])
            if (cmp != 0) return cmp
        }
        return length - lastInputLen
    }

    private fun setEmptyOutput(v: T) {
        val existing = fst.metadata.emptyOutput
        fst.metadata.emptyOutput = if (existing != null) outputs.merge(existing, v) else v
    }

    private fun finish(rootNode: Long) {
        check(fst.metadata.startNode == -1L) { "FSTCompiler already compiled" }
        fst.metadata.startNode =
            if (rootNode == Fst.FINAL_END_NODE && fst.metadata.emptyOutput != null) 0L else rootNode
        fst.metadata.numBytes = numBytesWritten
    }

    private fun freezeTail(prefixLenPlus1: Int) {
        val downTo = maxOf(1, prefixLenPlus1)
        for (idx in lastInputLen downTo downTo) {
            val node = frontier[idx]
            val prevIdx = idx - 1
            val parent = frontier[prevIdx]
            val nextFinalOutput = node.output
            val isFinal = node.isFinal
            parent.replaceLast(lastInput[prevIdx], compileNode(node), nextFinalOutput, isFinal)
        }
    }

    private fun compileNode(nodeIn: UnCompiledNode<T>): CompiledNode {
        val bytesPosStart = numBytesWritten
        val node =
            if (dedupHash != null) {
                if (nodeIn.numArcs == 0) {
                    addNode(nodeIn).also { lastFrozenNode = it }
                } else {
                    dedupHash.add(nodeIn)
                }
            } else {
                addNode(nodeIn)
            }

        if (numBytesWritten != bytesPosStart) {
            lastFrozenNode = node
        }

        nodeIn.clear()
        return CompiledNode(node)
    }

    internal fun addNode(nodeIn: UnCompiledNode<T>): Long {
        if (nodeIn.numArcs == 0) {
            return if (nodeIn.isFinal) Fst.FINAL_END_NODE else Fst.NON_FINAL_END_NODE
        }

        scratchBytes.position = 0
        val doFixedLengthArcs = shouldExpandNodeWithFixedLengthArcs(nodeIn)
        if (doFixedLengthArcs && numBytesPerArc.size < nodeIn.numArcs) {
            val nextCap = maxOf(nodeIn.numArcs, numBytesPerArc.size * 2)
            numBytesPerArc = IntArray(nextCap)
            numLabelBytesPerArc = IntArray(nextCap)
        }

        arcCount += nodeIn.numArcs
        val lastArc = nodeIn.numArcs - 1
        var lastArcStart = 0
        var maxBytesPerArc = 0
        var maxBytesPerArcWithoutLabel = 0

        for (arcIdx in 0 until nodeIn.numArcs) {
            val arc = nodeIn.arcs[arcIdx]
            val target = arc.target as CompiledNode
            var flags = 0
            if (arcIdx == lastArc) flags += Fst.BIT_LAST_ARC
            if (lastFrozenNode == target.node && !doFixedLengthArcs) {
                flags += Fst.BIT_TARGET_NEXT
            }
            if (arc.isFinal) {
                flags += Fst.BIT_FINAL_ARC
                if (!outputs.isNoOutput(arc.nextFinalOutput)) {
                    flags += Fst.BIT_ARC_HAS_FINAL_OUTPUT
                }
            }
            val targetHasArcs = target.node > 0L
            if (!targetHasArcs) {
                flags += Fst.BIT_STOP_NODE
            }
            if (!outputs.isNoOutput(arc.output)) {
                flags += Fst.BIT_ARC_HAS_OUTPUT
            }

            scratchBytes.writeByte(flags.toByte())
            val labelStart = scratchBytes.position
            writeLabel(scratchBytes, arc.label)
            val numLabelBytes = scratchBytes.position - labelStart

            if (!outputs.isNoOutput(arc.output)) {
                outputs.write(arc.output, scratchBytes)
            }
            if (!outputs.isNoOutput(arc.nextFinalOutput)) {
                outputs.writeFinalOutput(arc.nextFinalOutput, scratchBytes)
            }
            if (targetHasArcs && (flags and Fst.BIT_TARGET_NEXT) == 0) {
                scratchBytes.writeVLong(target.node)
            }

            if (doFixedLengthArcs) {
                val numArcBytes = scratchBytes.position - lastArcStart
                numBytesPerArc[arcIdx] = numArcBytes
                numLabelBytesPerArc[arcIdx] = numLabelBytes
                lastArcStart = scratchBytes.position
                maxBytesPerArc = maxOf(maxBytesPerArc, numArcBytes)
                maxBytesPerArcWithoutLabel = maxOf(maxBytesPerArcWithoutLabel, numArcBytes - numLabelBytes)
            }
        }

        if (doFixedLengthArcs) {
            val labelRange = nodeIn.arcs[nodeIn.numArcs - 1].label - nodeIn.arcs[0].label + 1
            val continuousLabel = labelRange == nodeIn.numArcs
            when {
                continuousLabel && version >= Fst.VERSION_CONTINUOUS_ARCS ->
                    writeNodeForDirectAddressingOrContinuous(
                        nodeIn,
                        maxBytesPerArcWithoutLabel,
                        labelRange,
                        continuous = true,
                    )
                shouldExpandNodeWithDirectAddressing(
                    nodeIn,
                    maxBytesPerArc,
                    maxBytesPerArcWithoutLabel,
                    labelRange,
                ) ->
                    writeNodeForDirectAddressingOrContinuous(
                        nodeIn,
                        maxBytesPerArcWithoutLabel,
                        labelRange,
                        continuous = false,
                    )
                else -> writeNodeForBinarySearch(nodeIn, maxBytesPerArc)
            }
        }

        scratchBytes.reverseInPlace()
        if (paddingBytePending) {
            writePaddingByte()
        }
        val writtenLen = scratchBytes.position
        dataOutput.writeBytes(scratchBytes.bytes, 0, writtenLen)
        numBytesWritten += writtenLen.toLong()
        nodeCountRaw++
        return numBytesWritten - 1L
    }

    private fun writePaddingByte() {
        dataOutput.writeByte(0)
        paddingBytePending = false
    }

    private fun writeLabel(out: DataOutput, v: Int) {
        when (inputType) {
            InputType.Byte1 -> out.writeByte(v.toByte())
            InputType.Byte2 -> out.writeShort(v.toShort())
            InputType.Byte4 -> out.writeVInt(v)
        }
    }

    private fun shouldExpandNodeWithFixedLengthArcs(node: UnCompiledNode<T>): Boolean =
        allowFixedLengthArcs &&
            ((node.depth <= FIXED_LENGTH_ARC_SHALLOW_DEPTH && node.numArcs >= FIXED_LENGTH_ARC_SHALLOW_NUM_ARCS) ||
                node.numArcs >= FIXED_LENGTH_ARC_DEEP_NUM_ARCS)

    private fun shouldExpandNodeWithDirectAddressing(
        nodeIn: UnCompiledNode<T>,
        numBytesPerArc: Int,
        maxBytesPerArcWithoutLabel: Int,
        labelRange: Int,
    ): Boolean {
        val sizeForBinarySearch = numBytesPerArc * nodeIn.numArcs
        val sizeForDirectAddressing =
            Fst.getNumPresenceBytes(labelRange) +
                numLabelBytesPerArc[0] +
                maxBytesPerArcWithoutLabel * nodeIn.numArcs
        val allowedOversize = (sizeForBinarySearch * directAddressingMaxOversizingFactor).toInt()
        val expansionCost = sizeForDirectAddressing - allowedOversize

        if (expansionCost <= 0 ||
            (directAddressingExpansionCredit >= expansionCost &&
                sizeForDirectAddressing <= allowedOversize * DIRECT_ADDRESSING_MAX_OVERSIZE_WITH_CREDIT_FACTOR)
        ) {
            directAddressingExpansionCredit -= expansionCost.toLong()
            return true
        }
        return false
    }

    private fun writeNodeForBinarySearch(nodeIn: UnCompiledNode<T>, maxBytesPerArc: Int) {
        fixedLengthArcsBuffer.reset()
            .writeByte(Fst.ARCS_FOR_BINARY_SEARCH)
            .writeVInt(nodeIn.numArcs)
            .writeVInt(maxBytesPerArc)
        val headerLen = fixedLengthArcsBuffer.position

        var srcPos = scratchBytes.position
        var destPos = headerLen + nodeIn.numArcs * maxBytesPerArc
        if (destPos > srcPos) {
            scratchBytes.setPositionGrowing(destPos)
            for (arcIdx in nodeIn.numArcs - 1 downTo 0) {
                destPos -= maxBytesPerArc
                val arcLen = numBytesPerArc[arcIdx]
                srcPos -= arcLen
                if (srcPos != destPos) {
                    scratchBytes.bytes.copyInto(
                        scratchBytes.bytes,
                        destinationOffset = destPos,
                        startIndex = srcPos,
                        endIndex = srcPos + arcLen,
                    )
                }
            }
        }
        fixedLengthArcsBuffer.bytes.copyInto(
            scratchBytes.bytes,
            destinationOffset = 0,
            startIndex = 0,
            endIndex = headerLen,
        )
    }

    private fun writeNodeForDirectAddressingOrContinuous(
        nodeIn: UnCompiledNode<T>,
        maxBytesPerArcWithoutLabel: Int,
        labelRange: Int,
        continuous: Boolean,
    ) {
        val headerMaxLen = 11
        val numPresenceBytes = if (continuous) 0 else Fst.getNumPresenceBytes(labelRange)
        var srcPos = scratchBytes.position
        val totalArcBytes = numLabelBytesPerArc[0] + nodeIn.numArcs * maxBytesPerArcWithoutLabel
        var bufferOffset = headerMaxLen + numPresenceBytes + totalArcBytes
        val buffer = fixedLengthArcsBuffer.ensureCapacity(bufferOffset)

        for (arcIdx in nodeIn.numArcs - 1 downTo 0) {
            bufferOffset -= maxBytesPerArcWithoutLabel
            val srcArcLen = numBytesPerArc[arcIdx]
            srcPos -= srcArcLen
            val labelLen = numLabelBytesPerArc[arcIdx]
            buffer[bufferOffset] = scratchBytes.bytes[srcPos]
            val remainingArcLen = srcArcLen - 1 - labelLen
            if (remainingArcLen != 0) {
                scratchBytes.bytes.copyInto(
                    buffer,
                    destinationOffset = bufferOffset + 1,
                    startIndex = srcPos + 1 + labelLen,
                    endIndex = srcPos + 1 + labelLen + remainingArcLen,
                )
            }
            if (arcIdx == 0) {
                bufferOffset -= labelLen
                scratchBytes.bytes.copyInto(
                    buffer,
                    destinationOffset = bufferOffset,
                    startIndex = srcPos + 1,
                    endIndex = srcPos + 1 + labelLen,
                )
            }
        }

        fixedLengthArcsBuffer.reset()
            .writeByte(if (continuous) Fst.ARCS_FOR_CONTINUOUS else Fst.ARCS_FOR_DIRECT_ADDRESSING)
            .writeVInt(labelRange)
            .writeVInt(maxBytesPerArcWithoutLabel)
        val headerLen = fixedLengthArcsBuffer.position

        scratchBytes.position = 0
        scratchBytes.writeBytes(fixedLengthArcsBuffer.bytes, 0, headerLen)
        if (!continuous) {
            writePresenceBits(nodeIn)
        }
        scratchBytes.writeBytes(fixedLengthArcsBuffer.bytes, bufferOffset, totalArcBytes)
    }

    private fun writePresenceBits(nodeIn: UnCompiledNode<T>) {
        var presenceBits = 1
        var presenceIndex = 0
        var previousLabel = nodeIn.arcs[0].label
        for (arcIdx in 1 until nodeIn.numArcs) {
            val label = nodeIn.arcs[arcIdx].label
            presenceIndex += label - previousLabel
            while (presenceIndex >= 8) {
                scratchBytes.writeByte(presenceBits.toByte())
                presenceBits = 0
                presenceIndex -= 8
            }
            presenceBits = presenceBits or (1 shl presenceIndex)
            previousLabel = label
        }
        scratchBytes.writeByte(presenceBits.toByte())
    }

    private object NullFstReader : FstReader {
        override fun getReverseBytesReader(): BytesReader =
            throw UnsupportedOperationException("NullFstReader cannot be read")

        override fun writeTo(out: DataOutput) =
            throw UnsupportedOperationException("NullFstReader cannot be written")
    }

    internal interface Node

    internal class CompiledNode(val node: Long) : Node

    internal class Arc<T>(noOutput: T) {
        var label: Int = 0
        var target: Node? = null
        var isFinal: Boolean = false
        var output: T = noOutput
        var nextFinalOutput: T = noOutput
    }

    internal class UnCompiledNode<T>(
        val owner: FstCompiler<T>,
        val depth: Int,
    ) : Node {
        var numArcs: Int = 0

        @Suppress("UNCHECKED_CAST")
        var arcs: Array<Arc<T>> = arrayOf(Arc(owner.noOutput))
        var output: T = owner.noOutput
        var isFinal: Boolean = false

        fun clear() {
            numArcs = 0
            isFinal = false
            output = owner.noOutput
        }

        fun getLastOutput(labelToMatch: Int): T {
            check(numArcs > 0 && arcs[numArcs - 1].label == labelToMatch)
            return arcs[numArcs - 1].output
        }

        fun addArc(label: Int, target: Node) {
            if (numArcs == arcs.size) {
                val nextSize = maxOf(numArcs + 1, arcs.size * 2)
                val grown = arcs.copyOf(nextSize)
                @Suppress("UNCHECKED_CAST")
                val typed = grown as Array<Arc<T>>
                for (i in numArcs until typed.size) {
                    typed[i] = Arc(owner.noOutput)
                }
                arcs = typed
            }
            val arc = arcs[numArcs++]
            arc.label = label
            arc.target = target
            arc.output = owner.noOutput
            arc.nextFinalOutput = owner.noOutput
            arc.isFinal = false
        }

        fun replaceLast(labelToMatch: Int, target: Node, nextFinalOutput: T, isFinal: Boolean) {
            check(numArcs > 0 && arcs[numArcs - 1].label == labelToMatch)
            val arc = arcs[numArcs - 1]
            arc.target = target
            arc.nextFinalOutput = nextFinalOutput
            arc.isFinal = isFinal
        }

        fun setLastOutput(labelToMatch: Int, newOutput: T) {
            check(numArcs > 0 && arcs[numArcs - 1].label == labelToMatch)
            arcs[numArcs - 1].output = newOutput
        }

        fun prependOutput(outputPrefix: T) {
            for (arcIdx in 0 until numArcs) {
                arcs[arcIdx].output = owner.outputs.add(outputPrefix, arcs[arcIdx].output)
            }
            if (isFinal) {
                output = owner.outputs.add(outputPrefix, output)
            }
        }
    }

    private class ScratchByteOutput : DataOutput() {
        var bytes: ByteArray = ByteArray(256)
        var position: Int = 0

        fun setPositionGrowing(newPos: Int) {
            if (newPos > position) {
                ensureCapacity(newPos - position)
            }
            position = newPos
        }

        fun reverseInPlace() {
            val limit = position / 2
            for (i in 0 until limit) {
                val j = position - 1 - i
                val tmp = bytes[i]
                bytes[i] = bytes[j]
                bytes[j] = tmp
            }
        }

        override fun writeByte(b: Byte) {
            ensureCapacity(1)
            bytes[position++] = b
        }

        override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
            if (length == 0) return
            ensureCapacity(length)
            src.copyInto(bytes, destinationOffset = position, startIndex = offset, endIndex = offset + length)
            position += length
        }

        private fun ensureCapacity(extra: Int) {
            val needed = position + extra
            if (needed <= bytes.size) return
            bytes = bytes.copyOf(oversizeBytes(needed))
        }
    }

    private class FixedLengthArcsBuffer {
        var bytes: ByteArray = ByteArray(11)
        var position: Int = 0

        fun ensureCapacity(capacity: Int): ByteArray {
            if (bytes.size < capacity) {
                bytes = ByteArray(oversizeBytes(capacity))
            }
            return bytes
        }

        fun reset(): FixedLengthArcsBuffer {
            position = 0
            return this
        }

        fun writeByte(b: Byte): FixedLengthArcsBuffer {
            if (position + 1 > bytes.size) grow(position + 1)
            bytes[position++] = b
            return this
        }

        fun writeVInt(value: Int): FixedLengthArcsBuffer {
            var v = value
            while ((v and 0x7F.inv()) != 0) {
                writeByte(((v and 0x7F) or 0x80).toByte())
                v = v ushr 7
            }
            writeByte(v.toByte())
            return this
        }

        private fun grow(needed: Int) {
            bytes = bytes.copyOf(oversizeBytes(needed))
        }
    }

    private class NodeHash<T>(
        private val compiler: FstCompiler<T>,
        ramLimitMB: Double,
    ) {
        private val ramLimitBytes: Long
        private var primaryTable = NodeHashTable(16)
        private var fallbackTable: NodeHashTable? = null
        private val scratchArc = Fst.Arc<T>()
        private var lastFallbackNodeLength = -1
        private var lastFallbackHashSlot = -1

        init {
            val asBytes = ramLimitMB * 1024.0 * 1024.0
            ramLimitBytes =
                if (asBytes >= Long.MAX_VALUE.toDouble()) Long.MAX_VALUE else asBytes.toLong()
        }

        fun add(nodeIn: UnCompiledNode<T>): Long {
            val h = hash(nodeIn)
            var hashSlot = (h and primaryTable.mask.toLong()).toInt()
            var c = 0
            while (true) {
                val nodeAddress = primaryTable.fstNodeAddress[hashSlot]
                if (nodeAddress == 0L) {
                    val fbAddr = getFallback(nodeIn, h)
                    val resolvedAddr =
                        if (fbAddr != 0L) {
                            primaryTable.fstNodeAddress[hashSlot] = fbAddr
                            primaryTable.count++
                            val fb = fallbackTable!!
                            primaryTable.copyFallbackNodeBytes(
                                hashSlot,
                                fb,
                                lastFallbackHashSlot,
                                lastFallbackNodeLength,
                            )
                            fbAddr
                        } else {
                            val newAddr = compiler.addNode(nodeIn)
                            primaryTable.fstNodeAddress[hashSlot] = newAddr
                            primaryTable.count++
                            primaryTable.copyNodeBytes(
                                hashSlot,
                                compiler.scratchBytes.bytes,
                                compiler.scratchBytes.position,
                            )
                            newAddr
                        }

                    val copiedBytes = primaryTable.copiedNodesLen.toLong()
                    val ramBytesUsed =
                        primaryTable.count * 2L * bitsRequired(resolvedAddr) / 8L +
                            primaryTable.count * 2L * bitsRequired(copiedBytes) / 8L +
                            copiedBytes

                    if (ramBytesUsed >= ramLimitBytes / 2L) {
                        fallbackTable = primaryTable
                        primaryTable = NodeHashTable(maxOf(16, primaryTable.fstNodeAddress.size))
                    } else if (primaryTable.count > primaryTable.fstNodeAddress.size * (2f / 3f)) {
                        primaryTable.rehash()
                    }
                    return resolvedAddr
                } else if (nodesEqual(primaryTable, nodeIn, nodeAddress, hashSlot) != -1) {
                    return nodeAddress
                }
                hashSlot = ((hashSlot.toLong() + (++c).toLong()) and primaryTable.mask.toLong()).toInt()
            }
        }

        private fun getFallback(nodeIn: UnCompiledNode<T>, h: Long): Long {
            lastFallbackNodeLength = -1
            lastFallbackHashSlot = -1
            val fb = fallbackTable ?: return 0L
            var hashSlot = (h and fb.mask.toLong()).toInt()
            var c = 0
            while (true) {
                val nodeAddress = fb.fstNodeAddress[hashSlot]
                if (nodeAddress == 0L) return 0L
                val length = nodesEqual(fb, nodeIn, nodeAddress, hashSlot)
                if (length != -1) {
                    lastFallbackNodeLength = length
                    lastFallbackHashSlot = hashSlot
                    return nodeAddress
                }
                hashSlot = ((hashSlot.toLong() + (++c).toLong()) and fb.mask.toLong()).toInt()
            }
        }

        private fun hash(node: UnCompiledNode<T>): Long {
            var h = 0L
            for (arcIdx in 0 until node.numArcs) {
                val arc = node.arcs[arcIdx]
                h = 31L * h + arc.label.toLong()
                val n = (arc.target as CompiledNode).node
                h = 31L * h + (n xor (n shr 32)).toInt().toLong()
                h = 31L * h + arc.output.hashCode().toLong()
                h = 31L * h + arc.nextFinalOutput.hashCode().toLong()
                if (arc.isFinal) {
                    h += 17L
                }
            }
            return h
        }

        private fun hashFrozen(table: NodeHashTable, nodeAddress: Long, hashSlot: Int): Long {
            val reader = table.getBytesReader(nodeAddress, hashSlot)
            var h = 0L
            compiler.fst.readFirstRealTargetArc(nodeAddress, scratchArc, reader)
            while (true) {
                h = 31L * h + scratchArc.label.toLong()
                h = 31L * h + (scratchArc.target xor (scratchArc.target shr 32)).toInt().toLong()
                h = 31L * h + (scratchArc.output?.hashCode() ?: 0).toLong()
                h = 31L * h + (scratchArc.nextFinalOutput?.hashCode() ?: 0).toLong()
                if (scratchArc.isFinal) {
                    h += 17L
                }
                if (scratchArc.isLast) break
                compiler.fst.readNextRealArc(scratchArc, reader)
            }
            return h
        }

        private fun nodesEqual(
            table: NodeHashTable,
            node: UnCompiledNode<T>,
            address: Long,
            hashSlot: Int,
        ): Int {
            val reader = table.getBytesReader(address, hashSlot)
            compiler.fst.readFirstRealTargetArc(address, scratchArc, reader)

            if (scratchArc.bytesPerArc != 0) {
                when (scratchArc.nodeFlags) {
                    Fst.ARCS_FOR_BINARY_SEARCH -> {
                        if (node.numArcs != scratchArc.numArcs) return -1
                    }
                    Fst.ARCS_FOR_DIRECT_ADDRESSING -> {
                        val span = node.arcs[node.numArcs - 1].label - node.arcs[0].label + 1
                        if (span != scratchArc.numArcs ||
                            node.numArcs != Fst.Arc.BitTable.countBits(scratchArc, reader)
                        ) {
                            return -1
                        }
                    }
                    Fst.ARCS_FOR_CONTINUOUS -> {
                        val span = node.arcs[node.numArcs - 1].label - node.arcs[0].label + 1
                        if (span != scratchArc.numArcs) return -1
                    }
                    else -> error("Unhandled nodeFlags: ${scratchArc.nodeFlags}")
                }
            }

            for (arcUpto in 0 until node.numArcs) {
                val arc = node.arcs[arcUpto]
                if (arc.label != scratchArc.label ||
                    arc.output != scratchArc.output ||
                    (arc.target as CompiledNode).node != scratchArc.target ||
                    arc.nextFinalOutput != scratchArc.nextFinalOutput ||
                    arc.isFinal != scratchArc.isFinal
                ) {
                    return -1
                }
                if (scratchArc.isLast) {
                    return if (arcUpto == node.numArcs - 1) {
                        (address - reader.position).toInt()
                    } else {
                        -1
                    }
                }
                compiler.fst.readNextRealArc(scratchArc, reader)
            }
            return -1
        }

        private fun bitsRequired(v: Long): Int =
            if (v <= 0L) 1 else 64 - v.countLeadingZeroBits()

        private inner class NodeHashTable(initialCapacity: Int) {
            var fstNodeAddress = LongArray(initialCapacity)
            var copiedNodeEndAddress = LongArray(initialCapacity)
            var mask = initialCapacity - 1
            var count = 0L
            var copiedNodes = ByteArray(1024)
            var copiedNodesLen = 0
            private var reader = ReverseBytesReader(copiedNodes)

            fun copyNodeBytes(hashSlot: Int, src: ByteArray, length: Int) {
                ensureCopiedCapacity(length)
                src.copyInto(copiedNodes, destinationOffset = copiedNodesLen, startIndex = 0, endIndex = length)
                copiedNodesLen += length
                copiedNodeEndAddress[hashSlot] = copiedNodesLen.toLong() - 1L
            }

            fun copyFallbackNodeBytes(
                hashSlot: Int,
                fallback: NodeHashTable,
                fallbackHashSlot: Int,
                nodeLength: Int,
            ) {
                val fbEnd = fallback.copiedNodeEndAddress[fallbackHashSlot].toInt()
                val fbStart = fbEnd - nodeLength + 1
                ensureCopiedCapacity(nodeLength)
                fallback.copiedNodes.copyInto(
                    copiedNodes,
                    destinationOffset = copiedNodesLen,
                    startIndex = fbStart,
                    endIndex = fbStart + nodeLength,
                )
                copiedNodesLen += nodeLength
                copiedNodeEndAddress[hashSlot] = copiedNodesLen.toLong() - 1L
            }

            fun getBytesReader(nodeAddress: Long, hashSlot: Int): BytesReader {
                val localEnd = copiedNodeEndAddress[hashSlot]
                reader.setPosDelta(nodeAddress - localEnd)
                return reader
            }

            fun rehash() {
                val newSize = fstNodeAddress.size * 2
                val newFstAddr = LongArray(newSize)
                val newCopiedAddr = LongArray(newSize)
                val newMask = newSize - 1
                for (idx in fstNodeAddress.indices) {
                    val address = fstNodeAddress[idx]
                    if (address != 0L) {
                        var slot = (hashFrozen(this, address, idx) and newMask.toLong()).toInt()
                        var c = 0
                        while (newFstAddr[slot] != 0L) {
                            slot = ((slot.toLong() + (++c).toLong()) and newMask.toLong()).toInt()
                        }
                        newFstAddr[slot] = address
                        newCopiedAddr[slot] = copiedNodeEndAddress[idx]
                    }
                }
                fstNodeAddress = newFstAddr
                copiedNodeEndAddress = newCopiedAddr
                mask = newMask
            }

            private fun ensureCopiedCapacity(extra: Int) {
                val needed = copiedNodesLen + extra
                if (needed <= copiedNodes.size) return
                var cap = copiedNodes.size * 2
                while (cap < needed) cap *= 2
                copiedNodes = copiedNodes.copyOf(cap)
                reader = ReverseBytesReader(copiedNodes)
            }
        }
    }

    /**
     * Fluent builder configuring an [FstCompiler], matching Apache Lucene's `FSTCompiler.Builder`.
     */
    public class Builder<T>(
        private val inputType: InputType,
        private val outputs: Outputs<T>,
    ) {
        private var allowFixedLengthArcs: Boolean = true
        private var directAddressingMaxOversizingFactor: Float = DEFAULT_DIRECT_ADDRESSING_MAX_OVERSIZING_FACTOR
        private var suffixRamLimitMB: Double = 32.0
        private var version: Int = Fst.VERSION_CURRENT
        private var dataOutput: DataOutput? = null

        /** Sets whether arcs within a node may use fixed-width direct/binary-search tables. */
        public fun allowFixedLengthArcs(allowFixedLengthArcs: Boolean): Builder<T> = apply {
            this.allowFixedLengthArcs = allowFixedLengthArcs
        }

        /** Sets the direct-addressing table oversizing threshold factor. */
        public fun directAddressingMaxOversizingFactor(factor: Float): Builder<T> = apply {
            this.directAddressingMaxOversizingFactor = factor
        }

        /** Sets the suffix deduplication hash RAM budget in megabytes (`0.0` disables deduplication). */
        public fun suffixRAMLimitMB(suffixRamLimitMB: Double): Builder<T> = apply {
            this.suffixRamLimitMB = suffixRamLimitMB
        }

        /** Sets the serialized FST format version (e.g. [Fst.VERSION_CURRENT]). */
        public fun setVersion(version: Int): Builder<T> = apply {
            this.version = version
        }

        /** Directs compiled node bytes to [dataOutput] instead of the default in-memory buffer. */
        public fun dataOutput(dataOutput: DataOutput): Builder<T> = apply {
            this.dataOutput = dataOutput
        }

        /** Builds a configured [FstCompiler]. */
        public fun build(): FstCompiler<T> = FstCompiler(
            inputType = inputType,
            outputs = outputs,
            allowFixedLengthArcs = allowFixedLengthArcs,
            directAddressingMaxOversizingFactor = directAddressingMaxOversizingFactor,
            suffixRamLimitMB = suffixRamLimitMB,
            version = version,
            dataOutput = dataOutput,
        )
    }

    public companion object {
        internal const val FIXED_LENGTH_ARC_SHALLOW_DEPTH: Int = 3
        internal const val FIXED_LENGTH_ARC_SHALLOW_NUM_ARCS: Int = 5
        internal const val FIXED_LENGTH_ARC_DEEP_NUM_ARCS: Int = 10
        internal const val DEFAULT_DIRECT_ADDRESSING_MAX_OVERSIZING_FACTOR: Float = 1.0f
        internal const val DIRECT_ADDRESSING_MAX_OVERSIZE_WITH_CREDIT_FACTOR: Float = 1.66f

        private fun oversizeBytes(minTargetSize: Int): Int {
            if (minTargetSize == 0) return 0
            val extra = maxOf(3, minTargetSize shr 3)
            val newSize = minTargetSize + extra
            return (newSize + 7) and 0x7FFFFFF8
        }
    }
}
