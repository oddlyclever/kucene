package com.oddlyclever.kucene.compat.lucene.fst

import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.UnicodeUtil
import com.oddlyclever.kucene.compat.lucene.fst.Fst.Arc.BitTable

/**
 * Mutable builder for constructing and reusing [IntsRef] slices with amortized array growth.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.IntsRefBuilder`.
 */
public class IntsRefBuilder {
    private var data: IntArray = IntArray(0)
    private var len: Int = 0

    /** Returns the backing integer array (which may exceed [length]). */
    public fun ints(): IntArray = data

    /** Returns the current valid length in elements. */
    public fun length(): Int = len

    /** Sets the valid length to [length]. */
    public fun setLength(length: Int) {
        require(length >= 0 && length <= data.size) {
            "length=$length must be in 0..${data.size}"
        }
        len = length
    }

    /** Returns the element at [offset]. */
    public fun intAt(offset: Int): Int = data[offset]

    /** Sets the element at [offset] to [value]. */
    public fun setIntAt(offset: Int, value: Int) {
        data[offset] = value
    }

    /** Ensures internal storage holds at least [capacity] ints, preserving existing elements. */
    public fun grow(capacity: Int) {
        if (data.size < capacity) {
            val newSize = maxOf(capacity, (data.size * 3 + 1) ushr 1)
            data = data.copyOf(newSize)
        }
    }

    /** Ensures internal storage holds at least [capacity] ints without preserving existing data. */
    public fun growNoCopy(capacity: Int) {
        if (data.size < capacity) {
            val newSize = maxOf(capacity, (data.size * 3 + 1) ushr 1)
            data = IntArray(newSize)
        }
    }

    /** Clears [length] to `0`. */
    public fun clear() {
        len = 0
    }

    /** Appends [value]. */
    public fun append(value: Int) {
        grow(len + 1)
        data[len++] = value
    }

    /** Replaces contents with [length] ints copied from [ints] starting at [offset]. */
    public fun copyInts(ints: IntArray, offset: Int = 0, length: Int = ints.size - offset) {
        growNoCopy(length)
        ints.copyInto(data, destinationOffset = 0, startIndex = offset, endIndex = offset + length)
        len = length
    }

    /** Replaces contents with the elements in [ref]. */
    public fun copyInts(ref: IntsRef) {
        copyInts(ref.ints, ref.offset, ref.length)
    }

    /**
     * Decodes UTF-8 [bytes] into UTF-32 code points stored in this builder, matching Apache
     * Lucene's `IntsRefBuilder.copyUTF8Bytes`.
     */
    public fun copyUTF8Bytes(bytes: BytesRef) {
        growNoCopy(bytes.length)
        len = UnicodeUtil.UTF8toUTF32(bytes, data)
    }

    /** Returns a mutable view backed directly by this builder's array. */
    public fun get(): IntsRef = IntsRef(data, 0, len)

    /** Returns an independent immutable [IntsRef] copy of `[0, length())`. */
    public fun toIntsRef(): IntsRef = IntsRef(data.copyOf(len))
}

/**
 * Static [Fst] lookup, top-N shortest-path search, GraphViz export, and input conversion helpers.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.fst.Util`.
 */
public object FstUtil {

    /** Looks up [input] in [fst], returning its output or `null` if absent. */
    public fun <T> get(fst: Fst<T>, input: IntsRef): T? =
        fst.get(input.ints, input.offset, input.length)

    /** Looks up byte sequence [input] in [fst], returning its output or `null` if absent. */
    public fun <T> get(fst: Fst<T>, input: BytesRef): T? = fst.get(input)

    /**
     * Reads the first outgoing arc from [follow] whose label is `>=` [label] into [arc] and returns
     * it, or `null` if no such arc exists.
     */
    public fun <T> readCeilArc(
        label: Int,
        fst: Fst<T>,
        follow: Fst.Arc<T>,
        arc: Fst.Arc<T>,
        input: BytesReader,
    ): Fst.Arc<T>? {
        if (label == Fst.END_LABEL) {
            return Fst.readEndArc(follow, arc)
        }
        if (!Fst.targetHasArcs(follow)) {
            return null
        }
        fst.readFirstTargetArc(follow, arc, input)
        if (arc.bytesPerArc != 0 && arc.label != Fst.END_LABEL) {
            if (arc.nodeFlags == Fst.ARCS_FOR_DIRECT_ADDRESSING) {
                val targetIndex = label - arc.label
                return if (targetIndex >= arc.numArcs) {
                    null
                } else if (targetIndex < 0) {
                    arc
                } else {
                    if (BitTable.isBitSet(targetIndex, arc, input)) {
                        fst.readArcByDirectAddressing(arc, input, targetIndex)
                    } else {
                        val ceilIndex = BitTable.nextBitSet(targetIndex, arc, input)
                        fst.readArcByDirectAddressing(arc, input, ceilIndex)
                    }
                    arc
                }
            } else if (arc.nodeFlags == Fst.ARCS_FOR_CONTINUOUS) {
                val targetIndex = label - arc.label
                return if (targetIndex >= arc.numArcs) {
                    null
                } else if (targetIndex < 0) {
                    arc
                } else {
                    fst.readArcByContinuous(arc, input, targetIndex)
                    arc
                }
            }

            var idx = binarySearch(fst, arc, label)
            if (idx >= 0) {
                return fst.readArcByIndex(arc, input, idx)
            }
            idx = -1 - idx
            if (idx == arc.numArcs) {
                return null
            }
            return fst.readArcByIndex(arc, input, idx)
        }

        fst.readFirstRealTargetArc(follow.target, arc, input)
        while (true) {
            if (arc.label >= label) {
                return arc
            } else if (arc.isLast) {
                return null
            } else {
                fst.readNextRealArc(arc, input)
            }
        }
    }

    internal fun <T> binarySearch(fst: Fst<T>, arc: Fst.Arc<T>, targetLabel: Int): Int {
        val reader = fst.getBytesReader()
        var low = arc.arcIdx
        var high = arc.numArcs - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            reader.position = arc.posArcsStart - (arc.bytesPerArc.toLong() * mid + 1L)
            val midLabel = fst.readLabel(reader)
            val cmp = midLabel - targetLabel
            if (cmp < 0) {
                low = mid + 1
            } else if (cmp > 0) {
                high = mid - 1
            } else {
                return mid
            }
        }
        return -1 - low
    }

    /**
     * Partial search path explored by [TopNSearcher].
     */
    public class FstPath<T> internal constructor(
        /** Accumulated output along this path so far. */
        public var output: T,
        arc: Fst.Arc<T>,
        /** Accumulated input labels along this path. */
        public val input: IntsRefBuilder,
        /** Caller-supplied boost metadata. */
        public val boost: Float,
        /** Caller-supplied context label. */
        public val context: CharSequence?,
        /** Caller-supplied integer payload. */
        public var payload: Int,
    ) {
        /** Last arc appended to this path. */
        public var arc: Fst.Arc<T> = Fst.Arc<T>().copyFrom(arc)

        internal fun newPath(output: T, input: IntsRefBuilder): FstPath<T> =
            FstPath(output, this.arc, input, this.boost, this.context, this.payload)
    }

    private class TieBreakByInputComparator<T>(
        private val comparator: Comparator<T>,
    ) : Comparator<FstPath<T>> {
        override fun compare(a: FstPath<T>, b: FstPath<T>): Int {
            val cmp = comparator.compare(a.output, b.output)
            return if (cmp == 0) a.input.get().compareTo(b.input.get()) else cmp
        }
    }

    /** Completed `(input, output)` entry returned by [TopNSearcher.search] and [shortestPaths]. */
    public data class Result<T>(
        /** Accepted input label sequence. */
        public val input: IntsRef,
        /** Total output accumulated along [input]. */
        public val output: T,
    )

    /** Result set from [TopNSearcher.search] and [shortestPaths]. */
    public class TopResults<T> internal constructor(
        /** `true` if `maxQueueDepth` was large enough to guarantee optimality without pruning valid candidates. */
        public val isComplete: Boolean,
        /** Ordered list of up to `topN` best results. */
        public val topN: List<Result<T>>,
    ) : Iterable<Result<T>> {
        override fun iterator(): Iterator<Result<T>> = topN.iterator()
    }

    /**
     * Dijkstra-style bounded best-first searcher returning the top [topN] minimum-cost paths
     * in an [Fst] ordered by [comparator].
     *
     * Ports Apache Lucene's `org.apache.lucene.util.fst.Util.TopNSearcher`.
     */
    public open class TopNSearcher<T> {
        private val fst: Fst<T>
        private val bytesReader: BytesReader
        private val topN: Int
        private val maxQueueDepth: Int
        private val scratchArc: Fst.Arc<T> = Fst.Arc()
        private val comparator: Comparator<T>
        private val pathComparator: Comparator<FstPath<T>>
        private var queue: MutableList<FstPath<T>>?

        /** Creates a [TopNSearcher] using [comparator] with lexicographical input tie-breaking. */
        public constructor(
            fst: Fst<T>,
            topN: Int,
            maxQueueDepth: Int,
            comparator: Comparator<T>,
        ) : this(fst, topN, maxQueueDepth, comparator, TieBreakByInputComparator(comparator))

        /** Creates a [TopNSearcher] with custom [comparator] and [pathComparator]. */
        public constructor(
            fst: Fst<T>,
            topN: Int,
            maxQueueDepth: Int,
            comparator: Comparator<T>,
            pathComparator: Comparator<FstPath<T>>,
        ) {
            this.fst = fst
            this.bytesReader = fst.getBytesReader()
            this.topN = topN
            this.maxQueueDepth = maxQueueDepth
            this.comparator = comparator
            this.pathComparator = pathComparator
            this.queue = ArrayList()
        }

        private fun insertSorted(q: MutableList<FstPath<T>>, path: FstPath<T>) {
            var lo = 0
            var hi = q.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = pathComparator.compare(q[mid], path)
                if (cmp < 0) {
                    lo = mid + 1
                } else if (cmp > 0) {
                    hi = mid - 1
                } else {
                    return // Match TreeSet uniqueness on comparator == 0
                }
            }
            q.add(lo, path)
        }

        /** Adds [path] plus its pending [FstPath.arc] if competitive with the current bounded queue. */
        protected open fun addIfCompetitive(path: FstPath<T>) {
            val q = queue ?: return
            val noOut = fst.outputs.noOutput
            val output = fst.outputs.add(path.output, path.arc.output ?: noOut)

            if (q.size == maxQueueDepth) {
                val bottom = q.last()
                val comp = pathComparator.compare(path, bottom)
                if (comp > 0) {
                    return
                } else if (comp == 0) {
                    path.input.append(path.arc.label)
                    val cmp = bottom.input.get().compareTo(path.input.get())
                    path.input.setLength(path.input.length() - 1)
                    if (cmp < 0) {
                        return
                    }
                }
            }

            val newInput = IntsRefBuilder()
            newInput.copyInts(path.input.get())
            newInput.append(path.arc.label)

            val newPath = path.newPath(output, newInput)
            if (acceptPartialPath(newPath)) {
                insertSorted(q, newPath)
                if (q.size == maxQueueDepth + 1) {
                    q.removeAt(q.lastIndex)
                }
            }
        }

        /** Adds all outgoing transitions from [node] into the search queue. */
        public fun addStartPaths(
            node: Fst.Arc<T>,
            startOutput: T,
            allowEmptyString: Boolean,
            input: IntsRefBuilder,
            boost: Float = 0f,
            context: CharSequence? = null,
            payload: Int = -1,
        ) {
            val normalizedStart =
                if (startOutput == fst.outputs.noOutput) fst.outputs.noOutput else startOutput
            val path = FstPath(normalizedStart, node, input, boost, context, payload)
            fst.readFirstTargetArc(node, path.arc, bytesReader)
            while (true) {
                if (allowEmptyString || path.arc.label != Fst.END_LABEL) {
                    addIfCompetitive(path)
                }
                if (path.arc.isLast) {
                    break
                }
                fst.readNextArc(path.arc, bytesReader)
            }
        }

        /** Executes the best-first search and returns up to [topN] results. */
        public fun search(): TopResults<T> {
            val results = ArrayList<Result<T>>()
            val reader = fst.getBytesReader()
            val noOutput = fst.outputs.noOutput
            var rejectCount = 0

            while (results.size < topN) {
                val q = queue ?: break
                if (q.isEmpty()) break
                val path = q.removeAt(0)

                if (!acceptPartialPath(path)) {
                    continue
                }

                if (path.arc.label == Fst.END_LABEL) {
                    path.input.setLength(path.input.length() - 1)
                    results.add(Result(path.input.toIntsRef(), path.output))
                    continue
                }

                if (results.size == topN - 1 && maxQueueDepth == topN) {
                    queue = null
                }

                while (true) {
                    fst.readFirstTargetArc(path.arc, path.arc, reader)
                    var foundZero = false
                    var arcCopyIsPending = false
                    while (true) {
                        val curOut = path.arc.output ?: noOutput
                        if (comparator.compare(noOutput, curOut) == 0) {
                            if (queue == null) {
                                foundZero = true
                                break
                            } else if (!foundZero) {
                                arcCopyIsPending = true
                                foundZero = true
                            } else {
                                addIfCompetitive(path)
                            }
                        } else if (queue != null) {
                            addIfCompetitive(path)
                        }
                        if (path.arc.isLast) {
                            break
                        }
                        if (arcCopyIsPending) {
                            scratchArc.copyFrom(path.arc)
                            arcCopyIsPending = false
                        }
                        fst.readNextArc(path.arc, reader)
                    }

                    if (!foundZero) {
                        // Should not happen in valid non-empty-output FSTs, break defensively
                        break
                    }

                    if (queue != null && !arcCopyIsPending) {
                        path.arc.copyFrom(scratchArc)
                    }

                    if (path.arc.label == Fst.END_LABEL) {
                        path.output = fst.outputs.add(path.output, path.arc.output ?: noOutput)
                        if (acceptResult(path)) {
                            results.add(Result(path.input.toIntsRef(), path.output))
                        } else {
                            rejectCount++
                        }
                        break
                    } else {
                        path.input.append(path.arc.label)
                        path.output = fst.outputs.add(path.output, path.arc.output ?: noOutput)
                        if (!acceptPartialPath(path)) {
                            break
                        }
                    }
                }
            }

            return TopResults(rejectCount + topN <= maxQueueDepth, results)
        }

        /** Hook to reject completed [path]; defaults to [acceptResult]`(input, output)`. */
        protected open fun acceptResult(path: FstPath<T>): Boolean =
            acceptResult(path.input.get(), path.output)

        /** Hook to prune partial prefixes early before exploring further transitions. */
        protected open fun acceptPartialPath(path: FstPath<T>): Boolean = true

        /** Hook to filter accepted `(input, output)` results before inclusion in [TopResults]. */
        protected open fun acceptResult(input: IntsRef, output: T): Boolean = true
    }

    /**
     * Finds the top [topN] minimum-cost completions starting from [fromNode] ordered by
     * [comparator].
     */
    public fun <T> shortestPaths(
        fst: Fst<T>,
        fromNode: Fst.Arc<T>,
        startOutput: T,
        comparator: Comparator<T>,
        topN: Int,
        allowEmptyString: Boolean,
    ): TopResults<T> {
        val searcher = TopNSearcher(fst, topN, topN, comparator)
        searcher.addStartPaths(fromNode, startOutput, allowEmptyString, IntsRefBuilder())
        return searcher.search()
    }

    /**
     * Exports [fst] in GraphViz DOT format into [out].
     */
    public fun <T> toDot(
        fst: Fst<T>,
        out: Appendable,
        sameRank: Boolean = false,
        labelStates: Boolean = false,
    ) {
        val expandedNodeColor = "blue"
        val startArc = fst.getFirstArc(Fst.Arc())
        val thisLevelQueue = ArrayList<Fst.Arc<T>>()
        val nextLevelQueue = ArrayList<Fst.Arc<T>>()
        nextLevelQueue.add(startArc)
        val sameLevelStates = ArrayList<Int>()
        val seen = HashSet<Long>()
        seen.add(startArc.target)

        out.append("digraph FST {\n")
        out.append("  rankdir = LR; splines=true; concentrate=true; ordering=out; ranksep=2.5; \n")
        if (!labelStates) {
            out.append("  node [shape=circle, width=.2, height=.2, style=filled]\n")
        }
        emitDotState(out, "initial", "point", "white", "")

        val reader = fst.getBytesReader()
        val stateName = startArc.target.toString()
        val finalColor = if (fst.isExpandedTarget(startArc, reader)) expandedNodeColor else null
        emitDotState(
            out,
            stateName,
            if (startArc.isFinal) "doublecircle" else "circle",
            finalColor,
            "",
        )
        out.append("  initial -> ").append(stateName).append('\n')

        val noOutput = fst.outputs.noOutput
        var level = 0
        while (nextLevelQueue.isNotEmpty()) {
            thisLevelQueue.clear()
            thisLevelQueue.addAll(nextLevelQueue)
            nextLevelQueue.clear()
            level++
            out.append("\n  // Transitions and states at level: ").append(level.toString()).append('\n')
            while (thisLevelQueue.isNotEmpty()) {
                val arc = thisLevelQueue.removeAt(thisLevelQueue.lastIndex)
                if (Fst.targetHasArcs(arc)) {
                    val node = arc.target
                    fst.readFirstRealTargetArc(node, arc, reader)
                    while (true) {
                        if (arc.target >= 0L && !seen.contains(arc.target)) {
                            val nextStateName = arc.target.toString()
                            val isExpanded = if (Fst.targetHasArcs(arc)) {
                                fst.isExpandedTarget(arc, reader)
                            } else {
                                false
                            }
                            emitDotState(
                                out,
                                nextStateName,
                                if (arc.isFinal) "doublecircle" else "circle",
                                if (isExpanded) expandedNodeColor else null,
                                if (labelStates) nextStateName else "",
                            )
                            seen.add(arc.target)
                            nextLevelQueue.add(Fst.Arc<T>().copyFrom(arc))
                            sameLevelStates.add(arc.target.toInt())
                        }
                        val outStr = if (arc.output != null && arc.output != noOutput) {
                            arc.output.toString()
                        } else {
                            ""
                        }
                        val finalOutStr = if (arc.nextFinalOutput != null && arc.nextFinalOutput != noOutput) {
                            arc.nextFinalOutput.toString()
                        } else {
                            ""
                        }
                        val arcStyle = buildString {
                            if (arc.isFinal) append("style=bold, ")
                            append("label=\"").append(printableLabel(arc.label))
                            if (outStr.isNotEmpty()) append('/').append(outStr)
                            if (finalOutStr.isNotEmpty()) append(" [final:").append(finalOutStr).append(']')
                            append('"')
                        }
                        val targetName = if (arc.target > 0L) arc.target.toString() else "-1"
                        out.append("  ").append(node.toString()).append(" -> ").append(targetName)
                            .append(" [").append(arcStyle).append("]\n")
                        if (arc.isLast) {
                            break
                        }
                        fst.readNextRealArc(arc, reader)
                    }
                }
            }
            if (sameRank && sameLevelStates.isNotEmpty()) {
                out.append("  {rank=same; ")
                for (s in sameLevelStates) {
                    out.append(s.toString()).append("; ")
                }
                out.append("}\n")
            }
            sameLevelStates.clear()
        }

        out.append("  -1 [style=filled, color=black, shape=doublecircle, label=\"\"]\n\n")
        out.append("  {rank=sink; -1 }\n")
        out.append("}\n")
    }

    /** Convenience helper returning the GraphViz DOT representation of [fst] as a [String]. */
    public fun <T> toDot(
        fst: Fst<T>,
        sameRank: Boolean = false,
        labelStates: Boolean = false,
    ): String = buildString { toDot(fst, this, sameRank, labelStates) }

    private fun emitDotState(
        out: Appendable,
        name: String,
        shape: String?,
        color: String?,
        label: String?,
    ) {
        out.append("  ").append(name).append(" [")
        if (shape != null) out.append("shape=").append(shape)
        out.append(' ')
        if (color != null) out.append("color=").append(color)
        out.append(' ')
        out.append("label=\"").append(label ?: "").append("\" ]\n")
    }

    private fun printableLabel(label: Int): String =
        if (label in 0x20..0x7d && label != '"'.code && label != '\\'.code) {
            label.toChar().toString()
        } else {
            "0x" + label.toString(16)
        }

    /** Encodes each UTF-16 code unit of [s] into [scratch] and returns the slice view. */
    public fun toUTF16(s: CharSequence, scratch: IntsRefBuilder = IntsRefBuilder()): IntsRef {
        val charLimit = s.length
        scratch.growNoCopy(charLimit)
        scratch.setLength(charLimit)
        for (idx in 0 until charLimit) {
            scratch.setIntAt(idx, s[idx].code)
        }
        return scratch.get()
    }

    /** Decodes Unicode code points from UTF-16 [s] into [scratch] and returns the slice view. */
    public fun toUTF32(s: CharSequence, scratch: IntsRefBuilder = IntsRefBuilder()): IntsRef {
        var charIdx = 0
        var intIdx = 0
        val charLimit = s.length
        while (charIdx < charLimit) {
            scratch.grow(intIdx + 1)
            val c1 = s[charIdx++]
            val cp = if (c1.isHighSurrogate() && charIdx < charLimit && s[charIdx].isLowSurrogate()) {
                val c2 = s[charIdx++]
                0x10000 + ((c1.code - 0xD800) shl 10) + (c2.code - 0xDC00)
            } else {
                c1.code
            }
            scratch.setIntAt(intIdx++, cp)
        }
        scratch.setLength(intIdx)
        return scratch.get()
    }

    /** Converts unsigned byte values of [input] into an [IntsRef] in [scratch]. */
    public fun toIntsRef(input: BytesRef, scratch: IntsRefBuilder = IntsRefBuilder()): IntsRef {
        scratch.growNoCopy(input.length)
        for (i in 0 until input.length) {
            scratch.setIntAt(i, input.bytes[input.offset + i].toInt() and 0xFF)
        }
        scratch.setLength(input.length)
        return scratch.get()
    }

    /** Converts [input] values (each in `-128..255`) into a [BytesRef] in [scratch]. */
    public fun toBytesRef(input: IntsRef, scratch: BytesRefBuilder = BytesRefBuilder()): BytesRef {
        scratch.growNoCopy(input.length)
        for (i in 0 until input.length) {
            val value = input.ints[input.offset + i]
            require(value in Byte.MIN_VALUE..255) { "value $value doesn't fit into byte" }
            scratch.setByteAt(i, value.toByte())
        }
        scratch.setLength(input.length)
        return scratch.get()
    }
}
