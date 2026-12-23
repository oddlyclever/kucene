package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.compat.lucene.fst.BytesReader
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.NoOutputs
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Discretized-weight FST autocomplete suggester, matching Apache Lucene's `FSTCompletionLookup`
 * and `FSTCompletion`.
 *
 * Discretizes input weights into `0 until buckets` score buckets encoded as leading arc labels in
 * an unweighted automaton (`Fst<Unit>`), returning matches ordered by descending bucket and then
 * UTF-8 lexicographical order (or purely lexicographical when `higherWeightsFirst = false`).
 *
 * @property buckets number of weight discretization buckets (`1..255`, default [DEFAULT_BUCKETS]).
 * @property exactMatchFirst when `true`, an exact match for the lookup prefix is promoted first.
 * @throws IllegalArgumentException if [buckets] is outside `1..255`.
 */
public class FSTCompletionLookup(
    public val buckets: Int = DEFAULT_BUCKETS,
    public val exactMatchFirst: Boolean = true,
) {
    init {
        require(buckets in 1..255) { "buckets must be in 1..255 (got $buckets)" }
    }

    private var fst: Fst<Unit>? = null
    private var rootArcs: List<Fst.Arc<Unit>> = emptyList()

    /** Number of entries indexed in the most recent [build] or [load]. */
    public var count: Long = 0L
        private set

    /** Number of distinct score buckets populated in the root automaton. */
    public val bucketCount: Int
        get() = rootArcs.size

    private class WeightedInput(
        val utf8: BytesRef,
        val weight: Int,
    )

    /**
     * Compiles a bucketed completion automaton from [entries].
     *
     * @throws IllegalArgumentException if payloads/contexts are supplied or weights fall outside `Int`.
     */
    public fun build(entries: Iterable<SuggestEntry>) {
        val raw = ArrayList<WeightedInput>()
        for (entry in entries) {
            require(entry.payload == null) { "this suggester doesn't support payloads" }
            require(entry.contexts.isEmpty()) { "this suggester doesn't support contexts" }
            require(entry.weight in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
                "cannot encode value: ${entry.weight}"
            }
            raw.add(WeightedInput(BytesRef.fromUtf8(entry.term), entry.weight.toInt()))
        }

        if (raw.isEmpty()) {
            fst = null
            rootArcs = emptyList()
            count = 0L
            return
        }

        // Match OfflineSorter ordering on (4-byte BE int score || utf8 term).
        raw.sortWith { a, b ->
            val cmp = a.weight.toUInt().compareTo(b.weight.toUInt())
            if (cmp != 0) cmp else a.utf8.compareTo(b.utf8)
        }

        val total = raw.size
        val bucketedKeys = ArrayList<BytesRef>(total)
        var previousBucket = 0
        var previousScore = 0
        for (line in 0 until total) {
            val item = raw[line]
            val bucket = if (line > 0 && item.weight == previousScore) {
                previousBucket
            } else {
                ((line.toLong() * buckets.toLong()) / total.toLong()).toInt()
            }
            previousScore = item.weight
            previousBucket = bucket

            val prefixed = ByteArray(1 + item.utf8.length)
            prefixed[0] = bucket.toByte()
            item.utf8.bytes.copyInto(prefixed, destinationOffset = 1, startIndex = item.utf8.offset, endIndex = item.utf8.offset + item.utf8.length)
            bucketedKeys.add(BytesRef(prefixed))
        }

        bucketedKeys.sort()
        val compiler = FstCompiler(InputType.Byte1, NoOutputs)
        var prev: BytesRef? = null
        for (entry in bucketedKeys) {
            if (prev == null || entry != prev) {
                compiler.add(entry.toByteArray(), Unit)
                prev = entry
            }
        }

        val compiled = compiler.compileToFst()
        fst = compiled
        rootArcs = if (compiled == null) emptyList() else cacheRootArcs(compiled)
        count = total.toLong()
    }

    /**
     * Looks up up to [num] completions starting with [key].
     *
     * When [higherWeightsFirst] is `true`, results come ordered by descending bucket and then
     * lexicographically by UTF-8 bytes; when `false`, all matching completions are sorted
     * lexicographically across buckets first (exact match still promoted if [exactMatchFirst] is true
     * — note the exact prefix itself always sorts lexicographically first regardless).
     */
    public fun lookup(
        key: String,
        num: Int,
        higherWeightsFirst: Boolean = true,
    ): List<LookupResult> {
        val activeFst = fst ?: return emptyList()
        if (key.isEmpty() || num <= 0 || rootArcs.isEmpty()) return emptyList()

        val keyUtf8 = BytesRef.fromUtf8(key)
        // Lucene's higherWeightsCompletion is built with FSTCompletion(automaton), which defaults exactFirst=true,
        // while normalCompletion (higherWeightsFirst=false) uses this.exactMatchFirst.
        val useExactFirst = higherWeightsFirst || exactMatchFirst
        val exactBucket = if (useExactFirst) getExactMatchStartingFromRootArc(activeFst, 0, keyUtf8) else -1
        val exactTermBytes = if (exactBucket != -1) keyUtf8 else null

        if (!higherWeightsFirst && rootArcs.size > 1) {
            val all = collectBucketCompletions(activeFst, keyUtf8, useExactFirst, exactBucket, exactTermBytes, Int.MAX_VALUE)
            // Sort by term bytes (matching FSTCompletion.Completion.compareTo), keeping first occurrences
            val sorted = ArrayList<Pair<BytesRef, Long>>(all.size)
            val seenExactFirst = ArrayList<Pair<BytesRef, Long>>(all.size)
            seenExactFirst.addAll(all)
            sorted.addAll(seenExactFirst.sortedBy { it.first })
            return sorted.take(num).map { (utf8, bucket) ->
                LookupResult(utf8.utf8ToString(), bucket)
            }
        }

        val collected = collectBucketCompletions(activeFst, keyUtf8, useExactFirst, exactBucket, exactTermBytes, num)
        return collected.map { (utf8, bucket) -> LookupResult(utf8.utf8ToString(), bucket) }
    }

    /**
     * Returns the discretized bucket (`0 until buckets`) assigned to [key], or `null` if absent.
     */
    public fun get(key: String): Long? {
        val activeFst = fst ?: return null
        if (rootArcs.isEmpty()) return null
        val bucket = getExactMatchStartingFromRootArc(activeFst, 0, BytesRef.fromUtf8(key))
        return if (bucket == -1) null else bucket.toLong()
    }

    /** Serializes [count] and the completion FST to [output]. Returns `false` if unbuilt. */
    public fun store(output: DataOutput): Boolean {
        output.writeVLong(count)
        val activeFst = fst ?: return false
        activeFst.save(output, output)
        return true
    }

    /** Loads a previously stored completion FST from [input]. */
    public fun load(input: DataInput): Boolean {
        count = input.readVLong()
        val loaded = Fst.read(input, input, NoOutputs)
        fst = loaded
        rootArcs = cacheRootArcs(loaded)
        return true
    }

    private fun collectBucketCompletions(
        activeFst: Fst<Unit>,
        keyUtf8: BytesRef,
        useExactFirst: Boolean,
        exactBucket: Int,
        exactTermBytes: BytesRef?,
        limit: Int,
    ): List<Pair<BytesRef, Long>> {
        val out = ArrayList<Pair<BytesRef, Long>>()
        if (useExactFirst && exactBucket != -1) {
            out.add(keyUtf8 to exactBucket.toLong())
            if (out.size >= limit) return out
        }

        val reader = activeFst.getBytesReader()
        for (rootArc in rootArcs) {
            val scratch = Fst.Arc<Unit>().copyFrom(rootArc)
            if (!descendWithPrefix(activeFst, scratch, keyUtf8, reader)) continue
            val bucket = rootArc.label.toLong()

            // Lazy stack-based DFS mirroring FSTCompletion.completionStream
            val buffer = ByteArray(maxOf(64, keyUtf8.length * 2))
            keyUtf8.bytes.copyInto(buffer, 0, keyUtf8.offset, keyUtf8.offset + keyUtf8.length)
            var buf = buffer

            class StackFrame(val arc: Fst.Arc<Unit>, val outputLen: Int)

            val firstChild = Fst.Arc<Unit>()
            activeFst.readFirstTargetArc(scratch, firstChild, reader)
            val stack = ArrayList<StackFrame>()
            stack.add(StackFrame(firstChild, keyUtf8.length))

            while (stack.isNotEmpty()) {
                val frame = stack[stack.lastIndex]
                val arc = frame.arc
                val curLen = frame.outputLen
                val label = arc.label
                if (label == Fst.END_LABEL) {
                    val match = BytesRef(buf.copyOf(curLen))
                    if (exactTermBytes == null || match != exactTermBytes) {
                        out.add(match to bucket)
                        if (out.size >= limit) return out
                    }
                    if (arc.isLast) {
                        stack.removeAt(stack.lastIndex)
                    } else {
                        activeFst.readNextArc(arc, reader)
                    }
                } else {
                    if (curLen >= buf.size) {
                        buf = buf.copyOf(buf.size * 2)
                    }
                    buf[curLen] = label.toByte()
                    val childArc = Fst.Arc<Unit>()
                    activeFst.readFirstTargetArc(arc, childArc, reader)
                    val newFrame = StackFrame(childArc, curLen + 1)
                    if (arc.isLast) {
                        stack.removeAt(stack.lastIndex)
                    } else {
                        activeFst.readNextArc(arc, reader)
                    }
                    stack.add(newFrame)
                }
            }
        }
        return out
    }

    private fun cacheRootArcs(activeFst: Fst<Unit>): List<Fst.Arc<Unit>> {
        val reader = activeFst.getBytesReader()
        val arc = activeFst.getFirstArc(Fst.Arc())
        if (!Fst.targetHasArcs(arc)) return emptyList()
        val arcs = ArrayList<Fst.Arc<Unit>>()
        activeFst.readFirstTargetArc(arc, arc, reader)
        while (true) {
            arcs.add(Fst.Arc<Unit>().copyFrom(arc))
            if (arc.isLast) break
            activeFst.readNextArc(arc, reader)
        }
        arcs.reverse() // highest weight buckets first
        return arcs
    }

    private fun getExactMatchStartingFromRootArc(
        activeFst: Fst<Unit>,
        rootArcIndex: Int,
        utf8: BytesRef,
    ): Int {
        val reader = activeFst.getBytesReader()
        val scratch = Fst.Arc<Unit>()
        for (i in rootArcIndex until rootArcs.size) {
            val rootArc = rootArcs[i]
            scratch.copyFrom(rootArc)
            if (descendWithPrefix(activeFst, scratch, utf8, reader)) {
                activeFst.readFirstTargetArc(scratch, scratch, reader)
                if (scratch.label == Fst.END_LABEL) {
                    return rootArc.label
                }
            }
        }
        return -1
    }

    private fun descendWithPrefix(
        activeFst: Fst<Unit>,
        arc: Fst.Arc<Unit>,
        utf8: BytesRef,
        reader: BytesReader,
    ): Boolean {
        for (i in utf8.offset until utf8.offset + utf8.length) {
            if (activeFst.findTargetArc(utf8.bytes[i].toInt() and 0xFF, arc, arc, reader) == null) {
                return false
            }
        }
        return true
    }

    public companion object {
        /** Default number of weight discretization buckets (`10`). */
        public const val DEFAULT_BUCKETS: Int = 10
    }
}
