package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Weighted FST autocomplete suggester, matching Apache Lucene's `WFSTCompletionLookup`.
 *
 * First walks the query prefix in an `Fst<Long>` encoding `(Int.MAX_VALUE - weight)` costs, then
 * runs shortest-path search (`topNSearch`) to return the top-weighted completions.
 *
 * @property exactFirst when `true`, an exact match for the lookup prefix is always returned first,
 *   regardless of weight.
 */
public class WFSTCompletionLookup(
    public val exactFirst: Boolean = true,
) {
    private var fst: Fst<Long>? = null

    /** Number of unique surface entries indexed in the suggester. */
    public var count: Long = 0L
        private set

    private class WeightedRecord(
        val utf8: BytesRef,
        val cost: Long,
    ) : Comparable<WeightedRecord> {
        override fun compareTo(other: WeightedRecord): Int {
            val cmp = utf8.compareTo(other.utf8)
            return if (cmp != 0) cmp else cost.compareTo(other.cost)
        }
    }

    /**
     * Compiles a weighted FST from [entries].
     *
     * Weights must be in `0..Int.MAX_VALUE`. Duplicate surface forms keep only their highest weight.
     *
     * @throws IllegalArgumentException if payloads/contexts are supplied or a weight exceeds `0..Int.MAX_VALUE`.
     */
    public fun build(entries: Iterable<SuggestEntry>) {
        val records = ArrayList<WeightedRecord>()
        for (entry in entries) {
            require(entry.payload == null) { "this suggester doesn't support payloads" }
            require(entry.contexts.isEmpty()) { "this suggester doesn't support contexts" }
            require(entry.weight in 0L..Int.MAX_VALUE.toLong()) {
                "cannot encode value outside 0..Int.MAX_VALUE: ${entry.weight}"
            }
            val cost = Int.MAX_VALUE.toLong() - entry.weight
            records.add(WeightedRecord(BytesRef.fromUtf8(entry.term), cost))
        }

        if (records.isEmpty()) {
            fst = null
            count = 0L
            return
        }

        records.sort()
        val compiler = FstCompiler(InputType.Byte1, PositiveIntOutputs)
        var previous: BytesRef? = null
        var uniqueCount = 0L
        for (rec in records) {
            if (previous != null && rec.utf8 == previous) {
                continue // best weight (smallest cost) already added first
            }
            compiler.add(rec.utf8.toByteArray(), rec.cost)
            previous = rec.utf8
            uniqueCount++
        }
        fst = compiler.compileToFst()
        count = uniqueCount
    }

    /**
     * Looks up up to [num] highest-weighted completions starting with [key].
     *
     * @throws IllegalArgumentException if [onlyMorePopular] is `true`.
     */
    public fun lookup(
        key: String,
        num: Int,
        onlyMorePopular: Boolean = false,
    ): List<LookupResult> {
        require(!onlyMorePopular) { "this suggester only works with onlyMorePopular=false" }
        val activeFst = fst ?: return emptyList()
        if (num <= 0) return emptyList()

        val keyBytes = key.encodeToByteArray()
        val arc = Fst.Arc<Long>()
        val prefixOutput = lookupPrefix(activeFst, keyBytes, arc) ?: return emptyList()

        val results = ArrayList<LookupResult>(num)
        var remaining = num
        if (exactFirst && arc.isFinal) {
            val weight = decodeWeight(prefixOutput + (arc.nextFinalOutput ?: 0L))
            results.add(LookupResult(key, weight))
            remaining--
            if (remaining == 0) return results
        }

        val completions = topNSearch(
            fst = activeFst,
            startPaths = listOf(
                FstPrefixPath(
                    arc = Fst.Arc<Long>().copyFrom(arc),
                    output = prefixOutput,
                    input = IntArray(0),
                ),
            ),
            allowEmptyString = !exactFirst,
            topN = remaining,
            maxQueueDepth = remaining,
            comparator = naturalOrder(),
        )

        for (completion in completions) {
            val suffix = ByteArray(completion.input.size) { completion.input[it].toByte() }
            val full = ByteArray(keyBytes.size + suffix.size)
            keyBytes.copyInto(full)
            suffix.copyInto(full, destinationOffset = keyBytes.size)
            results.add(LookupResult(full.decodeToString(), decodeWeight(completion.output)))
        }
        return results
    }

    /**
     * Returns the weight associated with exact [key], or `null` if [key] is absent.
     */
    public fun get(key: String): Long? {
        val activeFst = fst ?: return null
        val arc = Fst.Arc<Long>()
        val output = lookupPrefix(activeFst, key.encodeToByteArray(), arc) ?: return null
        if (!arc.isFinal) return null
        return decodeWeight(output + (arc.nextFinalOutput ?: 0L))
    }

    /** Serializes [count] and the compiled weighted FST to [output]. Returns `false` if unbuilt. */
    public fun store(output: DataOutput): Boolean {
        output.writeVLong(count)
        val activeFst = fst ?: return false
        activeFst.save(output, output)
        return true
    }

    /** Loads a previously stored weighted FST from [input]. */
    public fun load(input: DataInput): Boolean {
        count = input.readVLong()
        fst = Fst.read(input, input, PositiveIntOutputs)
        return true
    }

    private fun lookupPrefix(
        activeFst: Fst<Long>,
        utf8Bytes: ByteArray,
        arc: Fst.Arc<Long>,
    ): Long? {
        val reader = activeFst.getBytesReader()
        activeFst.getFirstArc(arc)
        var output = 0L
        for (b in utf8Bytes) {
            if (activeFst.findTargetArc(b.toInt() and 0xFF, arc, arc, reader) == null) {
                return null
            }
            output += arc.output ?: 0L
        }
        return output
    }

    private fun decodeWeight(encoded: Long): Long = Int.MAX_VALUE.toLong() - encoded
}
