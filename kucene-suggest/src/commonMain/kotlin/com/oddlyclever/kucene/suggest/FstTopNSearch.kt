package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.Outputs
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

internal data class OutputPair<A, B>(
    val output1: A,
    val output2: B,
)

/**
 * FST [Outputs] holding two child outputs, matching Apache Lucene's `PairOutputs`.
 */
internal class PairOutputs<A, B>(
    private val outputs1: Outputs<A>,
    private val outputs2: Outputs<B>,
) : Outputs<OutputPair<A, B>>() {

    override val noOutput: OutputPair<A, B> = OutputPair(outputs1.noOutput, outputs2.noOutput)

    fun newPair(first: A, second: B): OutputPair<A, B> {
        val no1 = first == outputs1.noOutput
        val no2 = second == outputs2.noOutput
        val a = if (no1) outputs1.noOutput else first
        val b = if (no2) outputs2.noOutput else second
        return if (no1 && no2) {
            noOutput
        } else {
            OutputPair(a, b)
        }
    }

    override fun common(
        output1: OutputPair<A, B>,
        output2: OutputPair<A, B>,
    ): OutputPair<A, B> =
        newPair(
            outputs1.common(output1.output1, output2.output1),
            outputs2.common(output1.output2, output2.output2),
        )

    override fun subtract(
        output: OutputPair<A, B>,
        inc: OutputPair<A, B>,
    ): OutputPair<A, B> =
        newPair(
            outputs1.subtract(output.output1, inc.output1),
            outputs2.subtract(output.output2, inc.output2),
        )

    override fun add(
        prefix: OutputPair<A, B>,
        output: OutputPair<A, B>,
    ): OutputPair<A, B> =
        newPair(
            outputs1.add(prefix.output1, output.output1),
            outputs2.add(prefix.output2, output.output2),
        )

    override fun write(output: OutputPair<A, B>, out: DataOutput) {
        outputs1.write(output.output1, out)
        outputs2.write(output.output2, out)
    }

    override fun read(input: DataInput): OutputPair<A, B> =
        newPair(outputs1.read(input), outputs2.read(input))

    override fun skipOutput(input: DataInput) {
        outputs1.skipOutput(input)
        outputs2.skipOutput(input)
    }

    override fun outputToString(output: OutputPair<A, B>): String =
        "<pair:${outputs1.outputToString(output.output1)},${outputs2.outputToString(output.output2)}>"
}

internal class FstPrefixPath<T>(
    val arc: Fst.Arc<T>,
    val output: T,
    val input: IntArray,
)

internal class TopNResult<T>(
    val input: IntArray,
    val output: T,
)

private class SearchPath<T>(
    val arc: Fst.Arc<T>,
    var output: T,
    val input: MutableList<Int>,
)

internal fun compareIntLists(a: List<Int>, b: List<Int>): Int {
    val minLen = minOf(a.size, b.size)
    for (i in 0 until minLen) {
        val cmp = a[i].compareTo(b[i])
        if (cmp != 0) return cmp
    }
    return a.size.compareTo(b.size)
}

/**
 * Bounded ordered queue supporting min-polling and max-eviction, mirroring Lucene's `TreeSet` usage
 * inside `Util.TopNSearcher`.
 */
private class BoundedPathQueue<T>(
    private val maxSize: Int,
    private val comparator: Comparator<T>,
) {
    private val items = ArrayList<SearchPath<T>>()

    private fun comparePaths(a: SearchPath<T>, b: SearchPath<T>): Int {
        val cmp = comparator.compare(a.output, b.output)
        if (cmp != 0) return cmp
        return compareIntLists(a.input, b.input)
    }

    fun isEmpty(): Boolean = items.isEmpty()

    fun size(): Int = items.size

    fun peekLast(): SearchPath<T>? = items.lastOrNull()

    fun pollFirst(): SearchPath<T>? = if (items.isEmpty()) null else items.removeAt(0)

    fun removeLast(): SearchPath<T>? = if (items.isEmpty()) null else items.removeAt(items.lastIndex)

    fun add(path: SearchPath<T>) {
        var low = 0
        var high = items.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val cmp = comparePaths(items[mid], path)
            if (cmp < 0) {
                low = mid + 1
            } else if (cmp > 0) {
                high = mid - 1
            } else {
                // Distinct path instances have distinct input prefixes or endpoints.
                low = mid + 1
                break
            }
        }
        items.add(low, path)
        while (items.size > maxSize) {
            items.removeAt(items.lastIndex)
        }
    }
}

/**
 * Finds the top-[topN] shortest (minimum-cost) paths in [fst] starting from [startPaths],
 * matching Apache Lucene's `Util.TopNSearcher`.
 */
internal fun <T> topNSearch(
    fst: Fst<T>,
    startPaths: List<FstPrefixPath<T>>,
    allowEmptyString: Boolean,
    topN: Int,
    maxQueueDepth: Int,
    comparator: Comparator<T>,
    acceptResult: (IntArray, T) -> Boolean = { _, _ -> true },
): List<TopNResult<T>> {
    if (topN <= 0 || maxQueueDepth <= 0 || startPaths.isEmpty()) {
        return emptyList()
    }

    val bytesReader = fst.getBytesReader()
    val noOutput = fst.outputs.noOutput
    var queue: BoundedPathQueue<T>? = BoundedPathQueue(maxQueueDepth, comparator)
    val scratchArc = Fst.Arc<T>()
    val scratchInput = ArrayList<Int>()

    fun addIfCompetitive(arc: Fst.Arc<T>, startOutput: T, baseInput: List<Int>) {
        val q = queue ?: return
        val out = fst.outputs.add(startOutput, arc.output ?: noOutput)
        if (q.size() == maxQueueDepth) {
            val topOut = q.peekLast()!!
            val cmp = comparator.compare(out, topOut.output)
            if (cmp > 0) {
                return
            } else if (cmp == 0) {
                scratchInput.clear()
                scratchInput.addAll(baseInput)
                scratchInput.add(arc.label)
                if (compareIntLists(scratchInput, topOut.input) > 0) {
                    return
                }
            }
        }

        val clonedInput = ArrayList<Int>(baseInput.size + 1)
        clonedInput.addAll(baseInput)
        clonedInput.add(arc.label)
        val clonedArc = Fst.Arc<T>().copyFrom(arc)
        q.add(SearchPath(clonedArc, out, clonedInput))
    }

    for (sp in startPaths) {
        if (!sp.arc.isFinal && !Fst.targetHasArcs(sp.arc)) {
            continue
        }
        val baseInput = ArrayList<Int>(sp.input.size)
        for (v in sp.input) {
            baseInput.add(v)
        }
        val iterArc = Fst.Arc<T>()
        fst.readFirstTargetArc(sp.arc, iterArc, bytesReader)
        while (true) {
            if (allowEmptyString || iterArc.label != Fst.END_LABEL) {
                addIfCompetitive(iterArc, sp.output, baseInput)
            }
            if (iterArc.isLast) {
                break
            }
            fst.readNextArc(iterArc, bytesReader)
        }
    }

    val results = ArrayList<TopNResult<T>>()

    while (results.size < topN) {
        val q = queue ?: break
        val path = q.pollFirst() ?: break

        if (path.arc.label == Fst.END_LABEL) {
            val trimmedSize = maxOf(0, path.input.size - 1)
            val resultInput = IntArray(trimmedSize) { path.input[it] }
            if (acceptResult(resultInput, path.output)) {
                results.add(TopNResult(resultInput, path.output))
            }
            continue
        }

        if (results.size == topN - 1 && maxQueueDepth == topN) {
            queue = null
        }

        while (true) {
            fst.readFirstTargetArc(path.arc, path.arc, bytesReader)

            var foundZero = false
            var arcCopyIsPending = false
            while (true) {
                val arcOut = path.arc.output ?: noOutput
                if (comparator.compare(noOutput, arcOut) == 0) {
                    if (queue == null) {
                        foundZero = true
                        break
                    } else if (!foundZero) {
                        arcCopyIsPending = true
                        foundZero = true
                    } else {
                        addIfCompetitive(path.arc, path.output, path.input)
                    }
                } else if (queue != null) {
                    addIfCompetitive(path.arc, path.output, path.input)
                }

                if (path.arc.isLast) {
                    break
                }
                if (arcCopyIsPending) {
                    scratchArc.copyFrom(path.arc)
                    arcCopyIsPending = false
                }
                fst.readNextArc(path.arc, bytesReader)
            }

            if (!foundZero) {
                // Path does not have a zero-cost completion; abort branch safely.
                break
            }

            if (queue != null && !arcCopyIsPending) {
                path.arc.copyFrom(scratchArc)
            }

            if (path.arc.label == Fst.END_LABEL) {
                path.output = fst.outputs.add(path.output, path.arc.output ?: noOutput)
                val resultInput = IntArray(path.input.size) { path.input[it] }
                if (acceptResult(resultInput, path.output)) {
                    results.add(TopNResult(resultInput, path.output))
                }
                break
            } else {
                path.input.add(path.arc.label)
                path.output = fst.outputs.add(path.output, path.arc.output ?: noOutput)
            }
        }
    }

    return results
}
