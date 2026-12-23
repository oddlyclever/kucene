package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.IOBooleanSupplier

/**
 * Multi-level skip-block competitive `(freq, norm)` impacts for dynamic top-k pruning, matching
 * Apache Lucene's `org.apache.lucene.index.Impacts`.
 */
public abstract class Impacts {
    /** Returns the number of skip levels exposed by this impacts view (`>= 1`). */
    public abstract fun numLevels(): Int

    /**
     * Returns the inclusive upper document ID bound on [level] up to which [getImpacts] applies.
     */
    public abstract fun getDocIdUpTo(level: Int): Int

    /** Returns competitive `(freq, norm)` impacts for [level] in increasing freq order. */
    public abstract fun getImpacts(level: Int): List<Impact>
}

/**
 * Source of shallow block advancement and [Impacts] summaries, matching Apache Lucene's
 * `org.apache.lucene.index.ImpactsSource`.
 */
public interface ImpactsSource {
    /** Shallow-advances to the block covering [target] and returns its inclusive upper doc bound. */
    public fun advanceShallow(target: Int): Int

    /** Returns an [Impacts] view valid for the current shallow position. */
    public fun getImpacts(): Impacts
}

/**
 * Hierarchical min/max skip index over sorted or numeric doc-values blocks, matching Apache Lucene's
 * `org.apache.lucene.index.DocValuesSkipper`.
 */
public abstract class DocValuesSkipper {
    /** Advances the skipper to the block covering [target] (or past all documents). */
    public abstract fun advance(target: Int)

    /** Returns the number of skip levels (`>= 1`). */
    public abstract fun numLevels(): Int

    /** Minimum document ID covered at [level] (or [DocIdSetIterator.NO_MORE_DOCS]). */
    public abstract fun minDocID(level: Int): Int

    /** Maximum document ID covered at [level]. */
    public abstract fun maxDocID(level: Int): Int

    /** Number of documents with a value covered by the current block at [level]. */
    public abstract fun docCount(level: Int): Int

    /** Minimum value present in the current block at [level]. */
    public abstract fun minValue(level: Int): Long

    /** Maximum value present in the current block at [level]. */
    public abstract fun maxValue(level: Int): Long

    /** Total number of documents with a value in this column. */
    public abstract fun docCount(): Int

    /** Minimum value across the entire column. */
    public abstract fun minValue(): Long

    /** Maximum value across the entire column. */
    public abstract fun maxValue(): Long

    /**
     * Advances to the next block overlapping `[minValue, maxValue]`, skipping multi-level disjoint
     * blocks.
     */
    /**
     * The most values any document has, or `-1` when unknown, like Lucene's `DocValuesSkipper.maxValueCount`;
     * the default knows only that an empty field has none.
     */
    public open fun maxValueCount(): Int = if (docCount() == 0) 0 else -1

    public companion object {
        /**
         * The smallest value of [field] across [reader], or [Long.MIN_VALUE] when a segment with the field has no
         * skip index, like Lucene's `DocValuesSkipper.globalMinValue`.
         */
        public fun globalMinValue(reader: IndexReader, field: String): Long {
            var min = Long.MAX_VALUE
            for (ctx in reader.leaves()) {
                if (ctx.reader.fieldInfos.fieldInfo(field) == null) continue
                val skipper = ctx.reader.docValuesSkipper(field) ?: return Long.MIN_VALUE
                min = minOf(min, skipper.minValue())
            }
            return min
        }

        /**
         * The largest value of [field] across [reader], or [Long.MAX_VALUE] when a segment with the field has no
         * skip index, like Lucene's `DocValuesSkipper.globalMaxValue`.
         */
        public fun globalMaxValue(reader: IndexReader, field: String): Long {
            var max = Long.MIN_VALUE
            for (ctx in reader.leaves()) {
                if (ctx.reader.fieldInfos.fieldInfo(field) == null) continue
                val skipper = ctx.reader.docValuesSkipper(field) ?: return Long.MAX_VALUE
                max = maxOf(max, skipper.maxValue())
            }
            return max
        }

        /** Documents with a value of [field] across segments that have a skip index, like Lucene's `DocValuesSkipper.globalDocCount`. */
        public fun globalDocCount(reader: IndexReader, field: String): Int =
            reader.leaves().sumOf { it.reader.docValuesSkipper(field)?.docCount() ?: 0 }
    }

    public fun advance(minValue: Long, maxValue: Long) {
        while (minDocID(0) != DocIdSetIterator.NO_MORE_DOCS &&
            (minValue(0) > maxValue || maxValue(0) < minValue)
        ) {
            var level = 0
            while (level + 1 < numLevels() &&
                (minValue(level + 1) > maxValue || maxValue(level + 1) < minValue)
            ) {
                level++
            }
            val nextDocId = maxDocID(level) + 1
            advance(if (nextDocId < 0) DocIdSetIterator.NO_MORE_DOCS else nextDocId)
        }
    }
}

/**
 * Opaque per-segment seek state cached across term lookups, matching Apache Lucene's
 * `org.apache.lucene.index.TermState`.
 */
public abstract class TermState {
    /** Copies state from [other] into this instance. */
    public abstract fun copyFrom(other: TermState)

    /** Returns an independent clone of this [TermState]. */
    public abstract fun clone(): TermState
}

/**
 * Collects per-leaf [TermState]s and aggregate corpus term statistics across segments, matching
 * Apache Lucene's `org.apache.lucene.index.TermStates`.
 */
public class TermStates(
    /** Indexed field name. */
    public val field: String,
    /** Indexed term text. */
    public val term: String,
    numLeaves: Int = 0,
) {
    private val states: MutableMap<Int, TermState> = LinkedHashMap(numLeaves)
    private var docFreqTotal: Int = 0
    private var totalTermFreqTotal: Long = 0L

    /** Records [state] and term frequencies for segment ordinal [ord]. */
    public fun register(state: TermState, ord: Int, docFreq: Int, totalTermFreq: Long) {
        states[ord] = state.clone()
        docFreqTotal += docFreq
        if (totalTermFreq >= 0 && totalTermFreqTotal >= 0) {
            totalTermFreqTotal += totalTermFreq
        } else {
            totalTermFreqTotal = -1L
        }
    }

    /** Returns the [TermState] registered for [ctx], or `null` if absent. */
    public fun get(ctx: LeafReaderContext): TermState? = states[ctx.ord]

    /** Clears all registered leaf states and resets statistics. */
    public fun clear() {
        states.clear()
        docFreqTotal = 0
        totalTermFreqTotal = 0L
    }

    /**
     * Adds statistics from a source other than a registered segment, like Lucene's `TermStates.accumulateStatistics`.
     */
    public fun accumulateStatistics(docFreq: Int, totalTermFreq: Long) {
        docFreqTotal += docFreq
        totalTermFreqTotal += totalTermFreq
    }

    private var builtFor: IndexReader? = null

    /** Whether these states were built over [reader], like Lucene's `TermStates.wasBuiltFor`. */
    public fun wasBuiltFor(reader: IndexReader): Boolean = builtFor === reader

    public companion object {
        /**
         * The states of [term] in [field] over every segment of [reader], with statistics when [needsStats], like
         * Lucene's `TermStates.build`. Without statistics the states are left for lazy lookup and stay empty.
         */
        public fun build(reader: IndexReader, field: String, term: String, needsStats: Boolean): TermStates {
            val leaves = reader.leaves()
            val states = TermStates(field, term, leaves.size)
            states.builtFor = reader
            if (needsStats) {
                for (ctx in leaves) {
                    val te = Terms.getTerms(ctx.reader, field).iterator()
                    if (te.prepareSeekExact(term).get()) states.register(te.termState(), ctx.ord, te.docFreq(), te.totalTermFreq())
                }
            }
            return states
        }
    }

    /** Returns the summed document frequency across all registered segments. */
    public fun docFreq(): Int = docFreqTotal

    /** Returns the summed total term frequency across all registered segments (or `-1`). */
    public fun totalTermFreq(): Long = totalTermFreqTotal

    override fun toString(): String = "TermStates($field:$term, docFreq=$docFreqTotal)"
}

/**
 * Base class for [TermsEnum] implementations, matching Apache Lucene's `org.apache.lucene.index.BaseTermsEnum`.
 * The defaults it once held (`ord`, `termState`, `prepareSeekExact`) now live on [TermsEnum] itself.
 */
public abstract class BaseTermsEnum : TermsEnum()
