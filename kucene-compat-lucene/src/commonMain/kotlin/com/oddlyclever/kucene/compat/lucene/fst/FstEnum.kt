package com.oddlyclever.kucene.compat.lucene.fst

import com.oddlyclever.kucene.compat.lucene.fst.Fst.Arc.BitTable

/**
 * Base iterator/seeker for traversing input/output pairs stored in an [Fst] in sorted input order.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.fst.FSTEnum`.
 */
public abstract class FstEnum<T> internal constructor(
    protected val fst: Fst<T>,
) {
    @Suppress("UNCHECKED_CAST")
    protected var arcs: Array<Fst.Arc<T>?> = arrayOfNulls(10)

    protected var output: Array<Any?> = arrayOfNulls(10)
    protected val noOutput: T = fst.outputs.noOutput
    protected val fstReader: BytesReader = fst.getBytesReader()
    protected var upto: Int = 0
    internal var targetLength: Int = 0

    init {
        fst.getFirstArc(getArc(0))
        output[0] = noOutput
    }

    /** Returns the target label at the current depth ([upto]). */
    protected abstract fun getTargetLabel(): Int

    /** Returns the current enumerated label at the current depth ([upto]). */
    protected abstract fun getCurrentLabel(): Int

    /** Records [label] at the current depth ([upto]). */
    protected abstract fun setCurrentLabel(label: Int)

    /** Ensures backing input storage has room for index [upto]. */
    protected abstract fun grow()

    @Suppress("UNCHECKED_CAST")
    protected fun outputAt(idx: Int): T = output[idx] as T

    private fun rewindPrefix() {
        if (upto == 0) {
            upto = 1
            fst.readFirstTargetArc(getArc(0), getArc(1), fstReader)
            return
        }
        val currentLimit = upto
        upto = 1
        while (upto < currentLimit && upto <= targetLength + 1) {
            val cmp = getCurrentLabel() - getTargetLabel()
            if (cmp < 0) {
                break
            } else if (cmp > 0) {
                val arc = getArc(upto)
                fst.readFirstTargetArc(getArc(upto - 1), arc, fstReader)
                break
            }
            upto++
        }
    }

    /** Advances to the next input/output entry in lexicographical order. */
    protected fun doNext() {
        if (upto == 0) {
            upto = 1
            fst.readFirstTargetArc(getArc(0), getArc(1), fstReader)
        } else {
            while (getArc(upto).isLast) {
                upto--
                if (upto == 0) {
                    return
                }
            }
            fst.readNextArc(getArc(upto), fstReader)
        }
        pushFirst()
    }

    /** Seeks to the smallest entry whose input is `>=` the configured target. */
    protected fun doSeekCeil() {
        rewindPrefix()
        var arc: Fst.Arc<T>? = getArc(upto)
        while (arc != null) {
            val targetLabel = getTargetLabel()
            if (arc.bytesPerArc != 0 && arc.label != Fst.END_LABEL) {
                val reader = fst.getBytesReader()
                arc = when (arc.nodeFlags) {
                    Fst.ARCS_FOR_DIRECT_ADDRESSING -> doSeekCeilArrayDirectAddressing(arc, targetLabel, reader)
                    Fst.ARCS_FOR_BINARY_SEARCH -> doSeekCeilArrayPacked(arc, targetLabel, reader)
                    else -> doSeekCeilArrayContinuous(arc, targetLabel, reader)
                }
            } else {
                arc = doSeekCeilList(arc, targetLabel)
            }
        }
    }

    private fun doSeekCeilArrayContinuous(
        arc: Fst.Arc<T>,
        targetLabel: Int,
        reader: BytesReader,
    ): Fst.Arc<T>? {
        val targetIndex = targetLabel - arc.firstLabel
        if (targetIndex >= arc.numArcs) {
            rollbackToLastForkThenPush()
            return null
        }
        return if (targetIndex < 0) {
            fst.readArcByContinuous(arc, reader, 0)
            pushFirst()
            null
        } else {
            fst.readArcByContinuous(arc, reader, targetIndex)
            output[upto] = fst.outputs.add(outputAt(upto - 1), arc.output ?: noOutput)
            if (targetLabel == Fst.END_LABEL) {
                return null
            }
            setCurrentLabel(arc.label)
            incr()
            fst.readFirstTargetArc(arc, getArc(upto), fstReader)
        }
    }

    private fun doSeekCeilArrayDirectAddressing(
        arc: Fst.Arc<T>,
        targetLabel: Int,
        reader: BytesReader,
    ): Fst.Arc<T>? {
        var targetIndex = targetLabel - arc.firstLabel
        if (targetIndex >= arc.numArcs) {
            rollbackToLastForkThenPush()
            return null
        }
        if (targetIndex < 0) {
            targetIndex = -1
        } else if (BitTable.isBitSet(targetIndex, arc, reader)) {
            fst.readArcByDirectAddressing(arc, reader, targetIndex)
            output[upto] = fst.outputs.add(outputAt(upto - 1), arc.output ?: noOutput)
            if (targetLabel == Fst.END_LABEL) {
                return null
            }
            setCurrentLabel(arc.label)
            incr()
            return fst.readFirstTargetArc(arc, getArc(upto), fstReader)
        }
        val ceilIndex = BitTable.nextBitSet(targetIndex, arc, reader)
        fst.readArcByDirectAddressing(arc, reader, ceilIndex)
        pushFirst()
        return null
    }

    private fun doSeekCeilArrayPacked(
        arc: Fst.Arc<T>,
        targetLabel: Int,
        reader: BytesReader,
    ): Fst.Arc<T>? {
        var idx = FstUtil.binarySearch(fst, arc, targetLabel)
        if (idx >= 0) {
            fst.readArcByIndex(arc, reader, idx)
            output[upto] = fst.outputs.add(outputAt(upto - 1), arc.output ?: noOutput)
            if (targetLabel == Fst.END_LABEL) {
                return null
            }
            setCurrentLabel(arc.label)
            incr()
            return fst.readFirstTargetArc(arc, getArc(upto), fstReader)
        }
        idx = -1 - idx
        if (idx == arc.numArcs) {
            fst.readArcByIndex(arc, reader, idx - 1)
            rollbackToLastForkThenPush()
            return null
        }
        fst.readArcByIndex(arc, reader, idx)
        pushFirst()
        return null
    }

    private fun doSeekCeilList(arc: Fst.Arc<T>, targetLabel: Int): Fst.Arc<T>? {
        if (arc.label == targetLabel) {
            output[upto] = fst.outputs.add(outputAt(upto - 1), arc.output ?: noOutput)
            if (targetLabel == Fst.END_LABEL) {
                return null
            }
            setCurrentLabel(arc.label)
            incr()
            return fst.readFirstTargetArc(arc, getArc(upto), fstReader)
        } else if (arc.label > targetLabel) {
            pushFirst()
            return null
        } else if (arc.isLast) {
            upto--
            while (true) {
                if (upto == 0) {
                    return null
                }
                val prevArc = getArc(upto)
                if (!prevArc.isLast) {
                    fst.readNextArc(prevArc, fstReader)
                    pushFirst()
                    return null
                }
                upto--
            }
        } else {
            fst.readNextArc(arc, fstReader)
            return arc
        }
    }

    /** Seeks to the largest entry whose input is `<=` the configured target. */
    protected fun doSeekFloor() {
        rewindPrefix()
        var arc: Fst.Arc<T>? = getArc(upto)
        while (arc != null) {
            val targetLabel = getTargetLabel()
            if (arc.bytesPerArc != 0 && arc.label != Fst.END_LABEL) {
                val reader = fst.getBytesReader()
                arc = when (arc.nodeFlags) {
                    Fst.ARCS_FOR_DIRECT_ADDRESSING -> doSeekFloorArrayDirectAddressing(arc, targetLabel, reader)
                    Fst.ARCS_FOR_BINARY_SEARCH -> doSeekFloorArrayPacked(arc, targetLabel, reader)
                    else -> doSeekFloorContinuous(arc, targetLabel, reader)
                }
            } else {
                arc = doSeekFloorList(arc, targetLabel)
            }
        }
    }

    private fun doSeekFloorContinuous(
        arc: Fst.Arc<T>,
        targetLabel: Int,
        reader: BytesReader,
    ): Fst.Arc<T>? {
        val targetIndex = targetLabel - arc.firstLabel
        return if (targetIndex < 0) {
            backtrackToFloorArc(arc, targetLabel, reader)
        } else if (targetIndex >= arc.numArcs) {
            fst.readLastArcByContinuous(arc, reader)
            pushLast()
            null
        } else {
            fst.readArcByContinuous(arc, reader, targetIndex)
            output[upto] = fst.outputs.add(outputAt(upto - 1), arc.output ?: noOutput)
            if (targetLabel == Fst.END_LABEL) {
                return null
            }
            setCurrentLabel(arc.label)
            incr()
            fst.readFirstTargetArc(arc, getArc(upto), fstReader)
        }
    }

    private fun doSeekFloorArrayDirectAddressing(
        arc: Fst.Arc<T>,
        targetLabel: Int,
        reader: BytesReader,
    ): Fst.Arc<T>? {
        val targetIndex = targetLabel - arc.firstLabel
        return if (targetIndex < 0) {
            backtrackToFloorArc(arc, targetLabel, reader)
        } else if (targetIndex >= arc.numArcs) {
            fst.readLastArcByDirectAddressing(arc, reader)
            pushLast()
            null
        } else if (BitTable.isBitSet(targetIndex, arc, reader)) {
            fst.readArcByDirectAddressing(arc, reader, targetIndex)
            output[upto] = fst.outputs.add(outputAt(upto - 1), arc.output ?: noOutput)
            if (targetLabel == Fst.END_LABEL) {
                return null
            }
            setCurrentLabel(arc.label)
            incr()
            fst.readFirstTargetArc(arc, getArc(upto), fstReader)
        } else {
            val floorIndex = BitTable.previousBitSet(targetIndex, arc, reader)
            fst.readArcByDirectAddressing(arc, reader, floorIndex)
            pushLast()
            null
        }
    }

    private fun rollbackToLastForkThenPush() {
        upto--
        while (true) {
            if (upto == 0) {
                return
            }
            val prevArc = getArc(upto)
            if (!prevArc.isLast) {
                fst.readNextArc(prevArc, fstReader)
                pushFirst()
                return
            }
            upto--
        }
    }

    private fun backtrackToFloorArc(
        initialArc: Fst.Arc<T>,
        initialTargetLabel: Int,
        reader: BytesReader,
    ): Fst.Arc<T>? {
        var arc = initialArc
        var targetLabel = initialTargetLabel
        while (true) {
            fst.readFirstTargetArc(getArc(upto - 1), arc, fstReader)
            if (arc.label < targetLabel) {
                if (!arc.isLast) {
                    if (arc.bytesPerArc != 0 && arc.label != Fst.END_LABEL) {
                        when (arc.nodeFlags) {
                            Fst.ARCS_FOR_BINARY_SEARCH -> findNextFloorArcBinarySearch(arc, targetLabel, reader)
                            Fst.ARCS_FOR_DIRECT_ADDRESSING -> findNextFloorArcDirectAddressing(arc, targetLabel, reader)
                            else -> findNextFloorArcContinuous(arc, targetLabel, reader)
                        }
                    } else {
                        while (!arc.isLast && fst.readNextArcLabel(arc, reader) < targetLabel) {
                            fst.readNextArc(arc, fstReader)
                        }
                    }
                }
                pushLast()
                return null
            }
            upto--
            if (upto == 0) {
                return null
            }
            targetLabel = getTargetLabel()
            arc = getArc(upto)
        }
    }

    private fun findNextFloorArcDirectAddressing(
        arc: Fst.Arc<T>,
        targetLabel: Int,
        reader: BytesReader,
    ) {
        if (arc.numArcs > 1) {
            val targetIndex = targetLabel - arc.firstLabel
            if (targetIndex >= arc.numArcs) {
                fst.readLastArcByDirectAddressing(arc, reader)
            } else {
                val floorIndex = BitTable.previousBitSet(targetIndex, arc, reader)
                if (floorIndex > 0) {
                    fst.readArcByDirectAddressing(arc, reader, floorIndex)
                }
            }
        }
    }

    private fun findNextFloorArcContinuous(
        arc: Fst.Arc<T>,
        targetLabel: Int,
        reader: BytesReader,
    ) {
        if (arc.numArcs > 1) {
            val targetIndex = targetLabel - arc.firstLabel
            if (targetIndex >= arc.numArcs) {
                fst.readLastArcByContinuous(arc, reader)
            } else {
                fst.readArcByContinuous(arc, reader, targetIndex - 1)
            }
        }
    }

    private fun findNextFloorArcBinarySearch(
        arc: Fst.Arc<T>,
        targetLabel: Int,
        reader: BytesReader,
    ) {
        if (arc.numArcs > 1) {
            val idx = FstUtil.binarySearch(fst, arc, targetLabel)
            if (idx > 1) {
                fst.readArcByIndex(arc, reader, idx - 1)
            } else if (idx < -2) {
                fst.readArcByIndex(arc, reader, -2 - idx)
            }
        }
    }

    private fun doSeekFloorArrayPacked(
        arc: Fst.Arc<T>,
        targetLabel: Int,
        reader: BytesReader,
    ): Fst.Arc<T>? {
        val idx = FstUtil.binarySearch(fst, arc, targetLabel)
        return if (idx >= 0) {
            fst.readArcByIndex(arc, reader, idx)
            output[upto] = fst.outputs.add(outputAt(upto - 1), arc.output ?: noOutput)
            if (targetLabel == Fst.END_LABEL) {
                return null
            }
            setCurrentLabel(arc.label)
            incr()
            fst.readFirstTargetArc(arc, getArc(upto), fstReader)
        } else if (idx == -1) {
            backtrackToFloorArc(arc, targetLabel, reader)
        } else {
            fst.readArcByIndex(arc, reader, -2 - idx)
            pushLast()
            null
        }
    }

    private fun doSeekFloorList(initialArc: Fst.Arc<T>, initialTargetLabel: Int): Fst.Arc<T>? {
        var arc = initialArc
        var targetLabel = initialTargetLabel
        if (arc.label == targetLabel) {
            output[upto] = fst.outputs.add(outputAt(upto - 1), arc.output ?: noOutput)
            if (targetLabel == Fst.END_LABEL) {
                return null
            }
            setCurrentLabel(arc.label)
            incr()
            return fst.readFirstTargetArc(arc, getArc(upto), fstReader)
        } else if (arc.label > targetLabel) {
            while (true) {
                fst.readFirstTargetArc(getArc(upto - 1), arc, fstReader)
                if (arc.label < targetLabel) {
                    while (!arc.isLast && fst.readNextArcLabel(arc, fstReader) < targetLabel) {
                        fst.readNextArc(arc, fstReader)
                    }
                    pushLast()
                    return null
                }
                upto--
                if (upto == 0) {
                    return null
                }
                targetLabel = getTargetLabel()
                arc = getArc(upto)
            }
        } else if (!arc.isLast) {
            if (fst.readNextArcLabel(arc, fstReader) > targetLabel) {
                pushLast()
                return null
            }
            return fst.readNextArc(arc, fstReader)
        } else {
            pushLast()
            return null
        }
    }

    /** Seeks to an exact match for the configured target, returning `true` if present. */
    protected fun doSeekExact(): Boolean {
        rewindPrefix()
        var arc = getArc(upto - 1)
        var targetLabel = getTargetLabel()
        val reader = fst.getBytesReader()
        while (true) {
            val nextArc = fst.findTargetArc(targetLabel, arc, getArc(upto), reader)
            if (nextArc == null) {
                fst.readFirstTargetArc(arc, getArc(upto), reader)
                return false
            }
            output[upto] = fst.outputs.add(outputAt(upto - 1), nextArc.output ?: noOutput)
            if (targetLabel == Fst.END_LABEL) {
                return true
            }
            setCurrentLabel(targetLabel)
            incr()
            targetLabel = getTargetLabel()
            arc = nextArc
        }
    }

    private fun incr() {
        upto++
        grow()
        if (arcs.size <= upto) {
            val newSize = maxOf(upto + 1, (arcs.size * 3 + 1) ushr 1)
            arcs = arcs.copyOf(newSize)
        }
        if (output.size <= upto) {
            val newSize = maxOf(upto + 1, (output.size * 3 + 1) ushr 1)
            output = output.copyOf(newSize)
        }
    }

    private fun pushFirst() {
        var arc = getArc(upto)
        while (true) {
            output[upto] = fst.outputs.add(outputAt(upto - 1), arc.output ?: noOutput)
            if (arc.label == Fst.END_LABEL) {
                break
            }
            setCurrentLabel(arc.label)
            incr()
            val nextArc = getArc(upto)
            fst.readFirstTargetArc(arc, nextArc, fstReader)
            arc = nextArc
        }
    }

    private fun pushLast() {
        var arc = getArc(upto)
        while (true) {
            setCurrentLabel(arc.label)
            output[upto] = fst.outputs.add(outputAt(upto - 1), arc.output ?: noOutput)
            if (arc.label == Fst.END_LABEL) {
                break
            }
            incr()
            arc = fst.readLastTargetArc(arc, getArc(upto), fstReader)
        }
    }

    protected fun getArc(idx: Int): Fst.Arc<T> {
        var a = arcs[idx]
        if (a == null) {
            a = Fst.Arc()
            arcs[idx] = a
        }
        return a
    }
}

/**
 * Enumerates all `(BytesRef, T)` entries stored in a byte-keyed [Fst], supporting sequential [next]
 * and sorted [seekCeil] / [seekFloor] / [seekExact].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.fst.BytesRefFSTEnum`.
 */
public class BytesRefFstEnum<T>(
    fst: Fst<T>,
) : FstEnum<T>(fst) {

    /** Mutable `(input, output)` pair returned by [BytesRefFstEnum]. */
    public class InputOutput<T>(
        /** Current enumerated input key. */
        public var input: BytesRef,
        /** Accumulated output associated with [input]. */
        public var output: T,
    )

    private var currentBytes: ByteArray = ByteArray(10)
    private val result: InputOutput<T> = InputOutput(BytesRef.EMPTY, fst.outputs.noOutput)
    private var target: BytesRef = BytesRef.EMPTY

    /** Returns the most recently enumerated `(input, output)` pair. */
    public fun current(): InputOutput<T> = result

    /** Advances to the next `(input, output)` entry, or `null` at EOF. */
    public fun next(): InputOutput<T>? {
        doNext()
        return setResult()
    }

    /** Seeks to the smallest entry `>=` [target], or `null` if past the end of the FST. */
    public fun seekCeil(target: BytesRef): InputOutput<T>? {
        this.target = target
        targetLength = target.length
        doSeekCeil()
        return setResult()
    }

    /** Seeks to the largest entry `<=` [target], or `null` if before the first entry in the FST. */
    public fun seekFloor(target: BytesRef): InputOutput<T>? {
        this.target = target
        targetLength = target.length
        doSeekFloor()
        return setResult()
    }

    /** Seeks directly to [target], returning `null` if absent. */
    public fun seekExact(target: BytesRef): InputOutput<T>? {
        this.target = target
        targetLength = target.length
        return if (doSeekExact()) setResult() else null
    }

    override fun getTargetLabel(): Int =
        if (upto - 1 == target.length) {
            Fst.END_LABEL
        } else {
            target.bytes[target.offset + upto - 1].toInt() and 0xFF
        }

    override fun getCurrentLabel(): Int = currentBytes[upto].toInt() and 0xFF

    override fun setCurrentLabel(label: Int) {
        currentBytes[upto] = label.toByte()
    }

    override fun grow() {
        if (currentBytes.size <= upto) {
            val newSize = maxOf(upto + 1, (currentBytes.size * 3 + 1) ushr 1)
            currentBytes = currentBytes.copyOf(newSize)
        }
    }

    private fun setResult(): InputOutput<T>? {
        if (upto == 0) {
            return null
        }
        result.input = BytesRef(currentBytes.copyOfRange(1, upto))
        result.output = outputAt(upto)
        return result
    }
}

/**
 * Enumerates all `(IntsRef, T)` entries stored in an integer-keyed [Fst], supporting sequential
 * [next] and sorted [seekCeil] / [seekFloor] / [seekExact].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.fst.IntsRefFSTEnum`.
 */
public class IntsRefFstEnum<T>(
    fst: Fst<T>,
) : FstEnum<T>(fst) {

    /** Mutable `(input, output)` pair returned by [IntsRefFstEnum]. */
    public class InputOutput<T>(
        /** Current enumerated input key. */
        public var input: IntsRef,
        /** Accumulated output associated with [input]. */
        public var output: T,
    )

    private var currentInts: IntArray = IntArray(10)
    private val result: InputOutput<T> = InputOutput(IntsRef.EMPTY, fst.outputs.noOutput)
    private var target: IntsRef = IntsRef.EMPTY

    /** Returns the most recently enumerated `(input, output)` pair. */
    public fun current(): InputOutput<T> = result

    /** Advances to the next `(input, output)` entry, or `null` at EOF. */
    public fun next(): InputOutput<T>? {
        doNext()
        return setResult()
    }

    /** Seeks to the smallest entry `>=` [target], or `null` if past the end of the FST. */
    public fun seekCeil(target: IntsRef): InputOutput<T>? {
        this.target = target
        targetLength = target.length
        doSeekCeil()
        return setResult()
    }

    /** Seeks to the largest entry `<=` [target], or `null` if before the first entry in the FST. */
    public fun seekFloor(target: IntsRef): InputOutput<T>? {
        this.target = target
        targetLength = target.length
        doSeekFloor()
        return setResult()
    }

    /** Seeks directly to [target], returning `null` if absent. */
    public fun seekExact(target: IntsRef): InputOutput<T>? {
        this.target = target
        targetLength = target.length
        return if (doSeekExact()) setResult() else null
    }

    override fun getTargetLabel(): Int =
        if (upto - 1 == target.length) {
            Fst.END_LABEL
        } else {
            target.ints[target.offset + upto - 1]
        }

    override fun getCurrentLabel(): Int = currentInts[upto]

    override fun setCurrentLabel(label: Int) {
        currentInts[upto] = label
    }

    override fun grow() {
        if (currentInts.size <= upto) {
            val newSize = maxOf(upto + 1, (currentInts.size * 3 + 1) ushr 1)
            currentInts = currentInts.copyOf(newSize)
        }
    }

    private fun setResult(): InputOutput<T>? {
        if (upto == 0) {
            return null
        }
        result.input = IntsRef(currentInts.copyOfRange(1, upto))
        result.output = outputAt(upto)
        return result
    }
}
