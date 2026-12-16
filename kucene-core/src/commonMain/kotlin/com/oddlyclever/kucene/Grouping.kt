package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SortedDocValues
import kotlin.math.floor

/**
 * A closed-open `[min, max)` bucket for [LongRangeGroupSelector], matching Lucene's grouping
 * `LongRange`.
 */
public data class LongRangeGroup(
    public val min: Long,
    public val max: Long,
)

/**
 * Buckets `Long` values into uniform-width [LongRangeGroup] intervals between [min] and [max],
 * matching Apache Lucene's `LongRangeFactory`.
 *
 * Values `< min` map to `[Long.MIN_VALUE, min)` and values `>= max` map to `[max, Long.MAX_VALUE)`.
 */
public class LongRangeFactory(
    public val min: Long,
    public val width: Long,
    public val max: Long,
) {
    init {
        require(width > 0L) { "width must be positive (got: $width)" }
    }

    /** Returns the [LongRangeGroup] bucket containing [value]. */
    public fun getRange(value: Long): LongRangeGroup {
        if (value < min) return LongRangeGroup(Long.MIN_VALUE, min)
        if (value >= max) return LongRangeGroup(max, Long.MAX_VALUE)
        val bucket = (value - min) / width
        val start = min + bucket * width
        return LongRangeGroup(start, start + width)
    }
}

/**
 * A closed-open `[min, max)` bucket for [DoubleRangeGroupSelector], matching Lucene's grouping
 * `DoubleRange`.
 */
public data class DoubleRangeGroup(
    public val min: Double,
    public val max: Double,
)

/**
 * Buckets `Double` values into uniform-width [DoubleRangeGroup] intervals between [min] and [max],
 * matching Apache Lucene's `DoubleRangeFactory`.
 *
 * Values `< min` map to `[Double.MIN_VALUE, min)` and values `>= max` map to
 * `[max, Double.MAX_VALUE)`.
 */
public class DoubleRangeFactory(
    public val min: Double,
    public val width: Double,
    public val max: Double,
) {
    init {
        require(width > 0.0) { "width must be positive (got: $width)" }
    }

    /** Returns the [DoubleRangeGroup] bucket containing [value]. */
    public fun getRange(value: Double): DoubleRangeGroup {
        if (value < min) return DoubleRangeGroup(Double.MIN_VALUE, min)
        if (value >= max) return DoubleRangeGroup(max, Double.MAX_VALUE)
        val bucket = floor((value - min) / width)
        val start = min + bucket * width
        return DoubleRangeGroup(start, start + width)
    }
}

/**
 * Selects a grouping key of type [T] (or `null` when absent) for each matching document, like
 * Apache Lucene's `GroupSelector<T>`.
 */
public sealed class GroupSelector<T> {
    /** Whether the current document is excluded or included during collector iteration. */
    public enum class State {
        /** Skip the current document (e.g. second-pass filter exclusion or missing value). */
        SKIP,

        /** Accept the current document for the current group value. */
        ACCEPT,
    }

    /** Prepares this selector to read documents from segment [readerContext]. */
    public abstract fun setNextReader(readerContext: LeafReaderContext)

    /** Binds the active segment [scorer] for score-dependent selectors. */
    public open fun setScorer(scorer: Scorable) {}

    /** Advances this selector to segment-local [doc] and returns [State.ACCEPT] or [State.SKIP]. */
    public abstract fun advanceTo(doc: Int): State

    /** Returns the group key at the current document, or `null` when absent. */
    public abstract fun currentValue(): T?

    /** Returns a detached copy of [currentValue], or `null` when absent. */
    public abstract fun copyValue(): T?

    /** Restricts accepted groups in a second pass to [groups]. */
    public abstract fun setGroups(groups: Collection<SearchGroup<T>>)

    /** Extracts the group key for each global docId in [docs]. */
    internal abstract fun extractGroups(
        searcher: IndexSearcher,
        docs: Set<Int>,
        scores: Map<Int, Double>,
    ): Map<Int, T?>

    internal abstract fun createLeafResolver(
        context: LeafReaderContext,
        scorerProvider: () -> Scorable?,
    ): (Int) -> T?
}

/** Groups documents by a `SortedDocValues` [field], matching Lucene's `TermGroupSelector`. */
public class TermGroupSelector(public val field: String) : GroupSelector<String>() {
    private var docValues: SortedDocValues? = null
    private var current: String? = null
    private var secondPass: Boolean = false
    private var includeEmpty: Boolean = false
    private var allowedGroups: HashSet<String>? = null

    override fun setNextReader(readerContext: LeafReaderContext) {
        docValues = readerContext.reader.sortedDocValues(field)
        current = null
    }

    override fun setScorer(scorer: Scorable) {}

    override fun advanceTo(doc: Int): State {
        val dv = docValues
        if (dv == null || !dv.advanceExact(doc)) {
            current = null
            return if (includeEmpty) State.ACCEPT else State.SKIP
        }
        val value = dv.stringValue()
        val allowed = allowedGroups
        if (secondPass && (allowed == null || value !in allowed)) {
            current = value
            return State.SKIP
        }
        current = value
        return State.ACCEPT
    }

    override fun currentValue(): String? = current

    override fun copyValue(): String? = current

    override fun setGroups(groups: Collection<SearchGroup<String>>) {
        secondPass = true
        includeEmpty = false
        val set = HashSet<String>(groups.size * 2)
        for (sg in groups) {
            if (sg.groupValue == null) {
                includeEmpty = true
            } else {
                set.add(sg.groupValue)
            }
        }
        allowedGroups = set
    }

    internal override fun extractGroups(
        searcher: IndexSearcher,
        docs: Set<Int>,
        scores: Map<Int, Double>,
    ): Map<Int, String?> {
        val out = HashMap<Int, String?>(docs.size * 2)
        val sorted = docs.sorted()
        var i = 0
        for (ctx in searcher.leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            val dv = ctx.reader.sortedDocValues(field)
            while (i < sorted.size && sorted[i] < end) {
                val doc = sorted[i++]
                out[doc] = if (dv != null && dv.advanceExact(doc - ctx.docBase)) dv.stringValue() else null
            }
        }
        return out
    }

    internal override fun createLeafResolver(
        context: LeafReaderContext,
        scorerProvider: () -> Scorable?,
    ): (Int) -> String? {
        val dv = context.reader.sortedDocValues(field) ?: return { null }
        return { doc -> if (dv.advanceExact(doc)) dv.stringValue() else null }
    }
}

/**
 * Groups documents by a numeric doc-values [field] bucketed with [factory], matching Lucene's
 * `LongRangeGroupSelector`.
 */
public class LongRangeGroupSelector(
    public val field: String,
    public val factory: LongRangeFactory,
) : GroupSelector<LongRangeGroup>() {
    private var docValues: NumericDocValues? = null
    private var current: LongRangeGroup? = null
    private var positioned: Boolean = false
    private var secondPassGroups: HashSet<LongRangeGroup>? = null
    private var includeEmpty: Boolean = false

    override fun setNextReader(readerContext: LeafReaderContext) {
        docValues = readerContext.reader.numericDocValues(field)
        current = null
        positioned = false
    }

    override fun setScorer(scorer: Scorable) {}

    override fun advanceTo(doc: Int): State {
        val dv = docValues
        positioned = dv != null && dv.advanceExact(doc)
        if (!positioned) {
            current = null
            return if (includeEmpty) State.ACCEPT else State.SKIP
        }
        val range = factory.getRange(dv!!.longValue())
        current = range
        val allowed = secondPassGroups ?: return State.ACCEPT
        return if (range in allowed) State.ACCEPT else State.SKIP
    }

    override fun currentValue(): LongRangeGroup? = if (positioned) current else null

    override fun copyValue(): LongRangeGroup? = current?.let { if (positioned) LongRangeGroup(it.min, it.max) else null }

    override fun setGroups(groups: Collection<SearchGroup<LongRangeGroup>>) {
        includeEmpty = false
        val set = HashSet<LongRangeGroup>(groups.size * 2)
        for (sg in groups) {
            if (sg.groupValue == null) {
                includeEmpty = true
            } else {
                set.add(sg.groupValue)
            }
        }
        secondPassGroups = set
    }

    internal override fun extractGroups(
        searcher: IndexSearcher,
        docs: Set<Int>,
        scores: Map<Int, Double>,
    ): Map<Int, LongRangeGroup?> {
        val out = HashMap<Int, LongRangeGroup?>(docs.size * 2)
        val sorted = docs.sorted()
        var i = 0
        for (ctx in searcher.leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            val dv = ctx.reader.numericDocValues(field)
            while (i < sorted.size && sorted[i] < end) {
                val doc = sorted[i++]
                out[doc] = if (dv != null && dv.advanceExact(doc - ctx.docBase)) {
                    factory.getRange(dv.longValue())
                } else {
                    null
                }
            }
        }
        return out
    }

    internal override fun createLeafResolver(
        context: LeafReaderContext,
        scorerProvider: () -> Scorable?,
    ): (Int) -> LongRangeGroup? {
        val dv = context.reader.numericDocValues(field) ?: return { null }
        return { doc -> if (dv.advanceExact(doc)) factory.getRange(dv.longValue()) else null }
    }
}

/**
 * Groups documents by [valuesSource] bucketed with [factory], matching Lucene's
 * `DoubleRangeGroupSelector`.
 */
public class DoubleRangeGroupSelector(
    public val valuesSource: DoubleValuesSource,
    public val factory: DoubleRangeFactory,
) : GroupSelector<DoubleRangeGroup>() {
    private var leafContext: LeafReaderContext? = null
    private var leafSearcher: IndexSearcher? = null
    private var currentScorer: Scorable? = null
    private var current: DoubleRangeGroup? = null
    private var positioned: Boolean = false
    private var secondPassGroups: HashSet<DoubleRangeGroup>? = null
    private var includeEmpty: Boolean = false

    /** Convenience constructor reading a `DoubleDocValuesField` named [field]. */
    public constructor(
        field: String,
        factory: DoubleRangeFactory,
    ) : this(DoubleValuesSource.fromDoubleField(field), factory)

    override fun setNextReader(readerContext: LeafReaderContext) {
        leafContext = readerContext
        leafSearcher = leavesIndexSearcher(listOf(readerContext))
        currentScorer = null
        current = null
        positioned = false
    }

    override fun setScorer(scorer: Scorable) {
        currentScorer = scorer
    }

    override fun advanceTo(doc: Int): State {
        val ctx = checkNotNull(leafContext) { "setNextReader must be called before advanceTo" }
        val searcher = checkNotNull(leafSearcher)
        val globalDoc = ctx.docBase + doc
        val scoreMap = if (valuesSource.needsScores()) {
            mapOf(globalDoc to (currentScorer?.score()?.toDouble() ?: 0.0))
        } else {
            emptyMap()
        }
        val value = searcher.functionValues.values(valuesSource, listOf(globalDoc), scoreMap)[globalDoc]
        if (value == null) {
            positioned = false
            current = null
            return if (includeEmpty) State.ACCEPT else State.SKIP
        }
        positioned = true
        val range = factory.getRange(value)
        current = range
        val allowed = secondPassGroups ?: return State.ACCEPT
        return if (range in allowed) State.ACCEPT else State.SKIP
    }

    override fun currentValue(): DoubleRangeGroup? = if (positioned) current else null

    override fun copyValue(): DoubleRangeGroup? = current?.let { if (positioned) DoubleRangeGroup(it.min, it.max) else null }

    override fun setGroups(groups: Collection<SearchGroup<DoubleRangeGroup>>) {
        includeEmpty = false
        val set = HashSet<DoubleRangeGroup>(groups.size * 2)
        for (sg in groups) {
            if (sg.groupValue == null) {
                includeEmpty = true
            } else {
                set.add(sg.groupValue)
            }
        }
        secondPassGroups = set
    }

    internal override fun extractGroups(
        searcher: IndexSearcher,
        docs: Set<Int>,
        scores: Map<Int, Double>,
    ): Map<Int, DoubleRangeGroup?> {
        val evaluated = searcher.functionValues.values(valuesSource, docs.sorted(), scores)
        return docs.associateWith { doc -> evaluated[doc]?.let { factory.getRange(it) } }
    }

    internal override fun createLeafResolver(
        context: LeafReaderContext,
        scorerProvider: () -> Scorable?,
    ): (Int) -> DoubleRangeGroup? {
        val searcher = leavesIndexSearcher(listOf(context))
        return { doc ->
            val globalDoc = context.docBase + doc
            val scoreMap = if (valuesSource.needsScores()) {
                mapOf(globalDoc to (scorerProvider()?.score()?.toDouble() ?: 0.0))
            } else {
                emptyMap()
            }
            searcher.functionValues.values(valuesSource, listOf(globalDoc), scoreMap)[globalDoc]
                ?.let { factory.getRange(it) }
        }
    }
}

/**
 * Groups documents directly by the per-document values evaluated from [valuesSource], matching
 * Lucene's `ValueSourceGroupSelector`.
 */
public class ValueSourceGroupSelector(
    public val valuesSource: DoubleValuesSource,
) : GroupSelector<Double>() {
    private var leafContext: LeafReaderContext? = null
    private var leafSearcher: IndexSearcher? = null
    private var currentScorer: Scorable? = null
    private var current: Double? = null
    private var positioned: Boolean = false
    private var secondPassGroups: HashSet<Double>? = null
    private var includeEmpty: Boolean = false

    override fun setNextReader(readerContext: LeafReaderContext) {
        leafContext = readerContext
        leafSearcher = leavesIndexSearcher(listOf(readerContext))
        currentScorer = null
        current = null
        positioned = false
    }

    override fun setScorer(scorer: Scorable) {
        currentScorer = scorer
    }

    override fun advanceTo(doc: Int): State {
        val ctx = checkNotNull(leafContext) { "setNextReader must be called before advanceTo" }
        val searcher = checkNotNull(leafSearcher)
        val globalDoc = ctx.docBase + doc
        val scoreMap = if (valuesSource.needsScores()) {
            mapOf(globalDoc to (currentScorer?.score()?.toDouble() ?: 0.0))
        } else {
            emptyMap()
        }
        val value = searcher.functionValues.values(valuesSource, listOf(globalDoc), scoreMap)[globalDoc]
        if (value == null) {
            positioned = false
            current = null
            return if (includeEmpty) State.ACCEPT else State.SKIP
        }
        positioned = true
        current = value
        val allowed = secondPassGroups ?: return State.ACCEPT
        return if (value in allowed) State.ACCEPT else State.SKIP
    }

    override fun currentValue(): Double? = if (positioned) current else null

    override fun copyValue(): Double? = if (positioned) current else null

    override fun setGroups(groups: Collection<SearchGroup<Double>>) {
        includeEmpty = false
        val set = HashSet<Double>(groups.size * 2)
        for (sg in groups) {
            if (sg.groupValue == null) {
                includeEmpty = true
            } else {
                set.add(sg.groupValue)
            }
        }
        secondPassGroups = set
    }

    internal override fun extractGroups(
        searcher: IndexSearcher,
        docs: Set<Int>,
        scores: Map<Int, Double>,
    ): Map<Int, Double?> {
        val evaluated = searcher.functionValues.values(valuesSource, docs.sorted(), scores)
        return docs.associateWith { doc -> evaluated[doc] }
    }

    internal override fun createLeafResolver(
        context: LeafReaderContext,
        scorerProvider: () -> Scorable?,
    ): (Int) -> Double? {
        val searcher = leavesIndexSearcher(listOf(context))
        return { doc ->
            val globalDoc = context.docBase + doc
            val scoreMap = if (valuesSource.needsScores()) {
                mapOf(globalDoc to (scorerProvider()?.score()?.toDouble() ?: 0.0))
            } else {
                emptyMap()
            }
            searcher.functionValues.values(valuesSource, listOf(globalDoc), scoreMap)[globalDoc]
        }
    }
}

/**
 * How group-level scores are combined across shards in [TopGroups.merge] and [TypedTopGroups.merge],
 * matching Apache Lucene's `TopGroups.ScoreMergeMode`.
 */
public enum class ScoreMergeMode {
    /** Set the merged group score to [Double.NaN]. */
    None,

    /** Sum the group scores across shards (rounded to float). */
    Total,

    /** Average the group scores across shards weighted by merged total hits (rounded to float). */
    Avg,
}

/**
 * Represents a group discovered during a first-pass grouping search (`collectTopGroups`) with its
 * winning [sortValues], matching Apache Lucene's `SearchGroup`.
 */
public open class SearchGroup<T>(
    public val groupValue: T?,
    public val sortValues: List<Any?>,
) {
    /** Destructuring component 1 returning [groupValue]. */
    public operator fun component1(): T? = groupValue

    /** Destructuring component 2 returning [sortValues]. */
    public operator fun component2(): List<Any?> = sortValues

    /** Returns a copy of this [SearchGroup] with optional overrides. */
    public fun copy(
        groupValue: T? = this.groupValue,
        sortValues: List<Any?> = this.sortValues,
    ): SearchGroup<T> = SearchGroup(groupValue, sortValues)

    override fun toString(): String = "SearchGroup(groupValue=$groupValue, sortValues=$sortValues)"

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SearchGroup<*>) return false
        if (groupValue != other.groupValue) return false
        if (sortValues.size != other.sortValues.size) return false
        for (i in sortValues.indices) {
            val a = sortValues[i]
            val b = other.sortValues[i]
            val eq = if (a is ByteArray && b is ByteArray) a.contentEquals(b) else a == b
            if (!eq) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = groupValue?.hashCode() ?: 0
        for (v in sortValues) {
            result = 31 * result + (if (v is ByteArray) v.contentHashCode() else (v?.hashCode() ?: 0))
        }
        return result
    }

    public companion object {
        private class MergedSearchGroup<T>(
            val groupValue: T?,
            var topValues: List<Any?>,
            var minShardIndex: Int,
            var minHitIndex: Int,
        )

        /**
         * Merges first-pass [SearchGroup] collections from multiple [shards] ordered by [groupSort],
         * returning up to [topN] groups starting at [offset], matching Apache Lucene's
         * `SearchGroup.merge`.
         */
        public fun <T> merge(
            shards: List<Collection<SearchGroup<T>>>,
            offset: Int,
            topN: Int,
            groupSort: Sort,
        ): List<SearchGroup<T>> {
            require(offset >= 0) { "offset must be non-negative: $offset" }
            require(topN >= 0) { "topN must be non-negative: $topN" }
            if (topN == 0 || shards.isEmpty()) return emptyList()

            val seen = HashMap<T?, MergedSearchGroup<T>>()
            for (shardIdx in shards.indices) {
                var hitIdx = 0
                for (group in shards[shardIdx]) {
                    require(group.sortValues.size == groupSort.fields.size) {
                        "group.sortValues size (${group.sortValues.size}) must match groupSort size (${groupSort.fields.size})"
                    }
                    val existing = seen[group.groupValue]
                    if (existing == null) {
                        seen[group.groupValue] = MergedSearchGroup(
                            groupValue = group.groupValue,
                            topValues = group.sortValues,
                            minShardIndex = shardIdx,
                            minHitIndex = hitIdx,
                        )
                    } else {
                        var cmp = 0
                        for (i in groupSort.fields.indices) {
                            cmp = compareSortValues(groupSort.fields[i], group.sortValues[i], existing.topValues[i])
                            if (cmp != 0) break
                        }
                        if (cmp < 0 || (cmp == 0 && shardIdx < existing.minShardIndex)) {
                            existing.topValues = group.sortValues
                            existing.minShardIndex = shardIdx
                            existing.minHitIndex = hitIdx
                        }
                    }
                    hitIdx++
                }
            }
            if (seen.isEmpty()) return emptyList()

            val sorted = seen.values.sortedWith { a, b ->
                for (i in groupSort.fields.indices) {
                    val cmp = compareSortValues(groupSort.fields[i], a.topValues[i], b.topValues[i])
                    if (cmp != 0) return@sortedWith cmp
                }
                val sCmp = a.minShardIndex.compareTo(b.minShardIndex)
                if (sCmp != 0) sCmp else a.minHitIndex.compareTo(b.minHitIndex)
            }
            return sorted.drop(offset).take(topN).map { SearchGroup(it.groupValue, it.topValues) }
        }
    }
}

/**
 * Expert representation of a group tracked during first-pass grouping search, holding the group's
 * representative [topDoc] and [comparatorSlot], matching Apache Lucene's
 * `org.apache.lucene.search.grouping.CollectedSearchGroup`.
 */
public class CollectedSearchGroup<T>(
    groupValue: T?,
    sortValues: List<Any?> = emptyList(),
    /** Segment-local document ID currently leading this group (`-1` when unassigned). */
    public var topDoc: Int = -1,
    /** Slot index allocated in the active field comparator(s) (`-1` when unassigned). */
    public var comparatorSlot: Int = -1,
) : SearchGroup<T>(groupValue, sortValues)

private fun nonNanMax(a: Double, b: Double): Double = when {
    a.isNaN() -> b
    b.isNaN() -> a
    else -> maxOf(a, b)
}

/**
 * One group of a [TopGroups] result, like Lucene's `GroupDocs`.
 *
 * @property groupValue the group field's value shared by the group's documents, or null for documents
 * that have no value (Lucene's null group).
 * @property maxScore the best score of any matching document in the group.
 * @property totalHits how many matching documents the group holds.
 * @property scoreDocs the group's documents in within-group order, after the docs offset and limit.
 * @property groupSortValues the sort values of the group's top document under `groupSort`.
 * @property fieldDocs the populated [FieldDoc]s matching [scoreDocs] in within-group order.
 * @property score optional group-level score combined during [TopGroups.merge].
 */
public data class GroupDocs(
    public val groupValue: String?,
    public val maxScore: Double,
    public val totalHits: Int,
    public val scoreDocs: List<ScoreDoc>,
    public val groupSortValues: List<Any?> = emptyList(),
    public val fieldDocs: List<FieldDoc> = emptyList(),
    public val score: Double = Double.NaN,
) {
    internal fun toTyped(): TypedGroupDocs<String> = TypedGroupDocs(
        groupValue = groupValue,
        maxScore = maxScore,
        totalHits = totalHits,
        scoreDocs = scoreDocs,
        groupSortValues = groupSortValues,
        fieldDocs = fieldDocs,
        score = score,
    )
}

/**
 * The result of [GroupingSearch.search], like Lucene's `TopGroups`.
 *
 * @property totalHitCount matching documents, grouped or not.
 * @property totalGroupedHitCount matching documents that fall in the returned groups.
 * @property totalGroupCount how many distinct groups matched, when [GroupingSearch.allGroups] is set.
 * @property groups the returned groups, in group order.
 */
public data class TopGroups(
    public val totalHitCount: Int,
    public val totalGroupedHitCount: Int,
    public val totalGroupCount: Int?,
    public val groups: List<GroupDocs>,
    public val maxScore: Double,
) {
    internal fun toTyped(): TypedTopGroups<String> = TypedTopGroups(
        totalHitCount = totalHitCount,
        totalGroupedHitCount = totalGroupedHitCount,
        totalGroupCount = totalGroupCount,
        groups = groups.map { it.toTyped() },
        maxScore = maxScore,
    )

    public companion object {
        /**
         * Merges per-shard second-pass [TopGroups] aligned to the same first-pass group order,
         * matching Apache Lucene's `TopGroups.merge`.
         */
        public fun merge(
            shardGroups: List<TopGroups>,
            groupSort: Sort,
            docSort: Sort,
            docOffset: Int,
            docTopN: Int,
            scoreMergeMode: ScoreMergeMode = ScoreMergeMode.None,
        ): TopGroups = TypedTopGroups.merge(
            shardGroups = shardGroups.map { it.toTyped() },
            groupSort = groupSort,
            docSort = docSort,
            docOffset = docOffset,
            docTopN = docTopN,
            scoreMergeMode = scoreMergeMode,
        ).toTopGroups()

        /**
         * Merges pre-sorted block-grouped [TopGroups] across shards, matching Apache Lucene's
         * `TopGroups.mergeBlockGroups`.
         */
        public fun mergeBlockGroups(
            shardGroups: List<TopGroups>,
            groupSort: Sort,
            groupOffset: Int,
            topNGroups: Int,
            docSort: Sort,
        ): TopGroups = TypedTopGroups.mergeBlockGroups(
            shardGroups = shardGroups.map { it.toTyped() },
            groupSort = groupSort,
            groupOffset = groupOffset,
            topNGroups = topNGroups,
            docSort = docSort,
        ).toTopGroups()
    }
}

/**
 * Typed group result for arbitrary group key type [T] returned by [TypedGroupingSearch].
 */
public data class TypedGroupDocs<T>(
    public val groupValue: T?,
    public val maxScore: Double,
    public val totalHits: Int,
    public val scoreDocs: List<ScoreDoc>,
    public val groupSortValues: List<Any?> = emptyList(),
    public val fieldDocs: List<FieldDoc> = emptyList(),
    public val score: Double = Double.NaN,
) {
    internal fun asGroupDocs(): GroupDocs = GroupDocs(
        groupValue = groupValue as String?,
        maxScore = maxScore,
        totalHits = totalHits,
        scoreDocs = scoreDocs,
        groupSortValues = groupSortValues,
        fieldDocs = fieldDocs,
        score = score,
    )
}

/**
 * Typed result of [TypedGroupingSearch.search], analogous to Apache Lucene's `TopGroups<T>`.
 */
public data class TypedTopGroups<T>(
    public val totalHitCount: Int,
    public val totalGroupedHitCount: Int,
    public val totalGroupCount: Int?,
    public val groups: List<TypedGroupDocs<T>>,
    public val maxScore: Double,
) {
    internal fun toTopGroups(): TopGroups = TopGroups(
        totalHitCount = totalHitCount,
        totalGroupedHitCount = totalGroupedHitCount,
        totalGroupCount = totalGroupCount,
        groups = groups.map { it.asGroupDocs() },
        maxScore = maxScore,
    )

    public companion object {
        /**
         * Merges per-shard second-pass [TypedTopGroups] aligned to the same first-pass group order,
         * matching Apache Lucene's `TopGroups.merge`.
         */
        public fun <T> merge(
            shardGroups: List<TypedTopGroups<T>>,
            groupSort: Sort,
            docSort: Sort,
            docOffset: Int,
            docTopN: Int,
            scoreMergeMode: ScoreMergeMode = ScoreMergeMode.None,
        ): TypedTopGroups<T> {
            require(docOffset >= 0) { "docOffset must be non-negative: $docOffset" }
            require(docTopN >= 0) { "docTopN must be non-negative: $docTopN" }
            if (shardGroups.isEmpty()) {
                return TypedTopGroups(0, 0, null, emptyList(), Double.NaN)
            }

            var totalHitCount = 0
            var totalGroupedHitCount = 0
            var totalGroupCount: Int? = null
            val firstShard = shardGroups[0]
            val numGroups = firstShard.groups.size
            for (shard in shardGroups) {
                require(shard.groups.size == numGroups) {
                    "number of groups differs across shards (${shard.groups.size} != $numGroups)"
                }
                totalHitCount += shard.totalHitCount
                totalGroupedHitCount += shard.totalGroupedHitCount
                val gc = shard.totalGroupCount
                if (gc != null) {
                    totalGroupCount = (totalGroupCount ?: 0) + gc
                }
            }

            val sortByRelevance = docSort == Sort.RELEVANCE
            val mergedGroups = ArrayList<TypedGroupDocs<T>>(numGroups)
            var totalMaxScore = Double.NaN

            for (groupIdx in 0 until numGroups) {
                val groupValue = firstShard.groups[groupIdx].groupValue
                var maxScore = Double.NaN
                var totalHits = 0
                var scoreSum = 0.0
                val relevanceShards = if (sortByRelevance) ArrayList<TopDocs>(shardGroups.size) else null
                val fieldShards = if (!sortByRelevance) ArrayList<TopFieldDocs>(shardGroups.size) else null

                for (shard in shardGroups) {
                    val sg = shard.groups[groupIdx]
                    require(groupValue == sg.groupValue) {
                        "group values differ across shards ($groupValue != ${sg.groupValue})"
                    }
                    totalHits += sg.totalHits
                    scoreSum += sg.score
                    if (sortByRelevance) {
                        relevanceShards!!.add(TopDocs(totalHits = sg.totalHits, scoreDocs = sg.scoreDocs))
                    } else {
                        maxScore = nonNanMax(maxScore, sg.maxScore)
                        val fDocs = if (sg.fieldDocs.isNotEmpty() || sg.scoreDocs.isEmpty()) {
                            sg.fieldDocs
                        } else {
                            throw IllegalArgumentException(
                                "fieldDocs must be populated when merging with non-relevance docSort",
                            )
                        }
                        fieldShards!!.add(
                            TopFieldDocs(
                                totalHits = sg.totalHits,
                                fieldDocs = fDocs,
                                fields = docSort.fields,
                            ),
                        )
                    }
                }

                val mergedScoreDocs: List<ScoreDoc>
                val mergedFieldDocs: List<FieldDoc>
                if (sortByRelevance) {
                    val mergedTop = TopDocs.merge(
                        start = 0,
                        topN = docOffset + docTopN,
                        shardHits = relevanceShards!!,
                        setShardIndex = true,
                    )
                    maxScore = mergedTop.scoreDocs.firstOrNull()?.score?.toDouble() ?: Double.NaN
                    mergedScoreDocs = mergedTop.scoreDocs.drop(docOffset)
                    mergedFieldDocs = emptyList()
                } else {
                    val mergedTop = TopDocs.merge(
                        sort = docSort,
                        start = 0,
                        topN = docOffset + docTopN,
                        shardHits = fieldShards!!,
                        setShardIndex = true,
                    )
                    mergedFieldDocs = mergedTop.fieldDocs.drop(docOffset)
                    mergedScoreDocs = mergedFieldDocs.map { it.toScoreDoc() }
                }

                val groupScore = when (scoreMergeMode) {
                    ScoreMergeMode.None -> Double.NaN
                    ScoreMergeMode.Avg -> if (totalHits > 0) (scoreSum / totalHits).toFloat().toDouble() else Double.NaN
                    ScoreMergeMode.Total -> scoreSum.toFloat().toDouble()
                }

                mergedGroups.add(
                    TypedGroupDocs(
                        groupValue = groupValue,
                        maxScore = maxScore,
                        totalHits = totalHits,
                        scoreDocs = mergedScoreDocs,
                        groupSortValues = firstShard.groups[groupIdx].groupSortValues,
                        fieldDocs = mergedFieldDocs,
                        score = groupScore,
                    ),
                )
                totalMaxScore = nonNanMax(totalMaxScore, maxScore)
            }

            return TypedTopGroups(
                totalHitCount = totalHitCount,
                totalGroupedHitCount = totalGroupedHitCount,
                totalGroupCount = totalGroupCount,
                groups = mergedGroups,
                maxScore = totalMaxScore,
            )
        }

        private class IndexedBlockGroup<T>(
            val shardIndex: Int,
            val groupIndex: Int,
            val groupDocs: TypedGroupDocs<T>,
        )

        /**
         * Merges block-grouped [TypedTopGroups] partitioned across shards, matching Apache Lucene's
         * `TopGroups.mergeBlockGroups`.
         */
        public fun <T> mergeBlockGroups(
            shardGroups: List<TypedTopGroups<T>>,
            groupSort: Sort,
            groupOffset: Int,
            topNGroups: Int,
            docSort: Sort,
        ): TypedTopGroups<T> {
            require(groupOffset >= 0) { "groupOffset must be non-negative: $groupOffset" }
            require(topNGroups >= 0) { "topNGroups must be non-negative: $topNGroups" }
            if (shardGroups.isEmpty()) {
                return TypedTopGroups(0, 0, null, emptyList(), Double.NaN)
            }

            var totalHitCount = 0
            var totalGroupCount: Int? = null
            var totalMaxScore = Double.NaN
            val groupSortByRelevance = groupSort == Sort.RELEVANCE
            val candidates = ArrayList<IndexedBlockGroup<T>>()

            for (shardIdx in shardGroups.indices) {
                val sg = shardGroups[shardIdx]
                totalHitCount += sg.totalHitCount
                val gc = sg.totalGroupCount
                if (gc != null) {
                    totalGroupCount = (totalGroupCount ?: 0) + gc
                }
                if (sg.groups.isNotEmpty() && !groupSortByRelevance) {
                    totalMaxScore = nonNanMax(totalMaxScore, sg.maxScore)
                }
                for (gIdx in sg.groups.indices) {
                    val gd = sg.groups[gIdx]
                    require(gd.groupSortValues.size == groupSort.fields.size) {
                        "groupSortValues size (${gd.groupSortValues.size}) must match groupSort size (${groupSort.fields.size})"
                    }
                    candidates.add(IndexedBlockGroup(shardIdx, gIdx, gd))
                }
            }

            if (candidates.isEmpty() || topNGroups == 0 || groupOffset >= candidates.size) {
                return TypedTopGroups(totalHitCount, 0, totalGroupCount, emptyList(), totalMaxScore)
            }

            candidates.sortWith { a, b ->
                for (i in groupSort.fields.indices) {
                    val cmp = compareSortValues(
                        groupSort.fields[i],
                        a.groupDocs.groupSortValues[i],
                        b.groupDocs.groupSortValues[i],
                    )
                    if (cmp != 0) return@sortWith cmp
                }
                val sCmp = a.shardIndex.compareTo(b.shardIndex)
                if (sCmp != 0) sCmp else a.groupIndex.compareTo(b.groupIndex)
            }

            if (groupSortByRelevance) {
                totalMaxScore = shardGroups[candidates[0].shardIndex].maxScore
            }

            val selected = candidates.drop(groupOffset).take(topNGroups).map { it.groupDocs }
            val totalGroupedHitCount = selected.sumOf { it.totalHits }
            return TypedTopGroups(
                totalHitCount = totalHitCount,
                totalGroupedHitCount = totalGroupedHitCount,
                totalGroupCount = totalGroupCount,
                groups = selected,
                maxScore = totalMaxScore,
            )
        }
    }
}

/**
 * Generic two-pass grouping search parameterized by [groupSelector], supporting term, long-range,
 * double-range, and value-source grouping, plus `AllGroups` and `AllGroupHeads` collection.
 */
public class TypedGroupingSearch<T>(public val groupSelector: GroupSelector<T>) {
    /** How groups are ordered, by each group's top document. Lucene's default is relevance. */
    public var groupSort: Sort = Sort.RELEVANCE

    /** How documents are ordered within a group. Lucene's default is relevance. */
    public var sortWithinGroup: Sort = Sort.RELEVANCE

    /** Documents skipped at the start of each group. */
    public var groupDocsOffset: Int = 0

    /** Documents returned per group (Lucene's default is 1). */
    public var groupDocsLimit: Int = 1

    /** Whether to count all matching groups in [TypedTopGroups.totalGroupCount]. */
    public var allGroups: Boolean = false

    /** Whether to include the maximum score across groups and hits in [TypedTopGroups.maxScore]. */
    public var includeMaxScore: Boolean = true

    /** Groups hits of [query] in [searcher], returning [groupLimit] groups after [groupOffset]. */
    public fun search(
        searcher: IndexSearcher,
        query: Query,
        groupOffset: Int,
        groupLimit: Int,
    ): TypedTopGroups<T> {
        require(groupOffset >= 0 && groupLimit >= 1) { "groupOffset must be >= 0 and groupLimit >= 1" }
        val scores = searcher.matchingScores(query)
        if (scores.isEmpty()) {
            return TypedTopGroups(0, 0, if (allGroups) 0 else null, emptyList(), Double.NaN)
        }
        val groupOf = groupSelector.extractGroups(searcher, scores.keys, scores)
        val byGroupSort = sortTopFieldDocsAcrossLeaves(
            searcher.leaves,
            scores,
            scores.size,
            groupSort,
            searcher.functionValues,
        ).fieldDocs
        val order = LinkedHashMap<T?, List<Any?>>()
        for (fd in byGroupSort) {
            val g = groupOf[fd.docId]
            if (!order.containsKey(g)) order[g] = fd.fields
        }
        val selected = order.entries.drop(groupOffset).take(groupLimit)
        val members = scores.keys.groupBy { groupOf[it] }
        var grouped = 0
        val groups = selected.map { (g, groupSortValues) ->
            val docs = members.getValue(g)
            grouped += docs.size
            val groupScores = docs.associateWith { scores.getValue(it) }
            val withinFields = sortTopFieldDocsAcrossLeaves(
                searcher.leaves,
                groupScores,
                docs.size,
                sortWithinGroup,
                searcher.functionValues,
            ).fieldDocs.drop(groupDocsOffset).take(groupDocsLimit)
            TypedGroupDocs(
                groupValue = g,
                maxScore = if (includeMaxScore) groupScores.values.max() else Double.NaN,
                totalHits = docs.size,
                scoreDocs = withinFields.map { it.toScoreDoc() },
                groupSortValues = groupSortValues,
                fieldDocs = withinFields,
                score = Double.NaN,
            )
        }
        return TypedTopGroups(
            totalHitCount = scores.size,
            totalGroupedHitCount = grouped,
            totalGroupCount = if (allGroups) order.size else null,
            groups = groups,
            maxScore = if (includeMaxScore) (groups.maxOfOrNull { it.maxScore } ?: Double.NaN) else Double.NaN,
        )
    }

    /**
     * Runs the first pass of distributed grouping over [searcher] for [query], returning up to
     * [groupLimit] [SearchGroup]s starting at [groupOffset], matching Apache Lucene's
     * `FirstPassGroupingCollector`.
     */
    public fun collectTopGroups(
        searcher: IndexSearcher,
        query: Query,
        groupOffset: Int = 0,
        groupLimit: Int,
    ): List<SearchGroup<T>> {
        require(groupOffset >= 0 && groupLimit >= 0) { "groupOffset and groupLimit must be non-negative" }
        val scores = searcher.matchingScores(query)
        if (scores.isEmpty() || groupLimit == 0) return emptyList()
        val groupOf = groupSelector.extractGroups(searcher, scores.keys, scores)
        val byGroupSort = sortTopFieldDocsAcrossLeaves(
            searcher.leaves,
            scores,
            scores.size,
            groupSort,
            searcher.functionValues,
        ).fieldDocs
        val order = LinkedHashMap<T?, List<Any?>>()
        for (fd in byGroupSort) {
            val g = groupOf[fd.docId]
            if (!order.containsKey(g)) order[g] = fd.fields
        }
        return order.entries.drop(groupOffset).take(groupLimit).map { (g, sv) ->
            SearchGroup(groupValue = g, sortValues = sv)
        }
    }

    /**
     * Runs the second pass of distributed grouping over [searcher] for the pre-merged [topGroups]
     * (preserving [topGroups]'s exact group order across all shards), matching Apache Lucene's
     * `TopGroupsCollector`.
     */
    public fun search(
        searcher: IndexSearcher,
        query: Query,
        topGroups: Collection<SearchGroup<T>>,
    ): TypedTopGroups<T> {
        val scores = searcher.matchingScores(query)
        val groupOf = if (scores.isEmpty()) emptyMap() else groupSelector.extractGroups(searcher, scores.keys, scores)
        val members = if (scores.isEmpty()) emptyMap() else scores.keys.groupBy { groupOf[it] }
        var grouped = 0
        var overallMax = Double.NaN
        val groups = topGroups.map { sg ->
            val docs = members[sg.groupValue]
            if (docs.isNullOrEmpty()) {
                TypedGroupDocs(
                    groupValue = sg.groupValue,
                    maxScore = Double.NaN,
                    totalHits = 0,
                    scoreDocs = emptyList(),
                    groupSortValues = sg.sortValues,
                    fieldDocs = emptyList(),
                    score = Double.NaN,
                )
            } else {
                grouped += docs.size
                val groupScores = docs.associateWith { scores.getValue(it) }
                val groupMax = if (includeMaxScore) groupScores.values.max() else Double.NaN
                overallMax = if (includeMaxScore) nonNanMax(overallMax, groupMax) else Double.NaN
                val withinFields = sortTopFieldDocsAcrossLeaves(
                    searcher.leaves,
                    groupScores,
                    docs.size,
                    sortWithinGroup,
                    searcher.functionValues,
                ).fieldDocs.drop(groupDocsOffset).take(groupDocsLimit)
                TypedGroupDocs(
                    groupValue = sg.groupValue,
                    maxScore = groupMax,
                    totalHits = docs.size,
                    scoreDocs = withinFields.map { it.toScoreDoc() },
                    groupSortValues = sg.sortValues,
                    fieldDocs = withinFields,
                    score = Double.NaN,
                )
            }
        }
        return TypedTopGroups(
            totalHitCount = scores.size,
            totalGroupedHitCount = grouped,
            totalGroupCount = if (allGroups) members.size else null,
            groups = groups,
            maxScore = if (includeMaxScore) overallMax else Double.NaN,
        )
    }

    /**
     * Collects all distinct group keys matched by [query], matching Apache Lucene's
     * `AllGroupsCollector`.
     */
    public fun collectAllGroups(searcher: IndexSearcher, query: Query): Set<T?> {
        val scores = searcher.matchingScores(query)
        if (scores.isEmpty()) return emptySet()
        val groupOf = groupSelector.extractGroups(searcher, scores.keys, scores)
        return LinkedHashSet(groupOf.values)
    }

    /**
     * Collects the highest-ranked (head) global docId per group under [sortWithinGroup] (ties broken
     * by lowest docId), matching Apache Lucene's `AllGroupHeadsCollector`.
     */
    public fun collectAllGroupHeads(searcher: IndexSearcher, query: Query): Set<Int> {
        val scores = searcher.matchingScores(query)
        if (scores.isEmpty()) return emptySet()
        val groupOf = groupSelector.extractGroups(searcher, scores.keys, scores)
        val members = scores.keys.groupBy { groupOf[it] }
        val heads = LinkedHashSet<Int>(members.size * 2)
        for (docs in members.values) {
            val groupScores = docs.associateWith { scores.getValue(it) }
            val top = sortTopDocsAcrossLeaves(
                searcher.leaves,
                groupScores,
                1,
                sortWithinGroup,
                searcher.functionValues,
            ).scoreDocs.firstOrNull()
            if (top != null) {
                heads.add(top.docId)
            }
        }
        return heads
    }
}

/**
 * Groups search results by a sorted doc-values field, like Lucene's `GroupingSearch` with a
 * `TermGroupSelector`: groups are ordered by [groupSort] applied to each group's best document (ties by
 * that document's id), and documents within a group by [sortWithinGroup] (ties by doc id). Documents
 * without a value in the field form the null group, as in Lucene.
 */
public class GroupingSearch(public val groupField: String) {
    /** How groups are ordered, by each group's top document. Lucene's default is relevance. */
    public var groupSort: Sort = Sort.RELEVANCE

    /** How documents are ordered within a group. Lucene's default is relevance. */
    public var sortWithinGroup: Sort = Sort.RELEVANCE

    /** Documents skipped at the start of each group. */
    public var groupDocsOffset: Int = 0

    /** Documents returned per group (Lucene's default is 1). */
    public var groupDocsLimit: Int = 1

    /** Whether to count all matching groups in [TopGroups.totalGroupCount]. */
    public var allGroups: Boolean = false

    /** Whether to include the maximum score across groups in [TopGroups.maxScore]. */
    public var includeMaxScore: Boolean = true

    /** Whether to collect group head document IDs during [search] for [getAllGroupHeads]. */
    public var allGroupHeads: Boolean = false

    private var maxCacheRAMMB: Double? = null
    private var maxDocsToCache: Int? = null
    private var cacheScores: Boolean = false
    private var matchingGroups: Collection<String?> = emptyList()
    private var matchingGroupHeads: Bits = FixedBitSet(0)

    /** Enables document caching for second-pass replay up to [maxDocsToCache] docs, returning `this`. */
    public fun setCaching(maxDocsToCache: Int, cacheScores: Boolean): GroupingSearch {
        this.maxDocsToCache = maxDocsToCache
        this.maxCacheRAMMB = null
        this.cacheScores = cacheScores
        return this
    }

    /** Enables document caching for second-pass replay up to [maxCacheRAMMB] MB, returning `this`. */
    public fun setCachingInMB(maxCacheRAMMB: Double, cacheScores: Boolean): GroupingSearch {
        this.maxCacheRAMMB = maxCacheRAMMB
        this.maxDocsToCache = null
        this.cacheScores = cacheScores
        return this
    }

    /** Disables any enabled first-pass document cache, returning `this`. */
    public fun disableCaching(): GroupingSearch {
        this.maxCacheRAMMB = null
        this.maxDocsToCache = null
        return this
    }

    /** Configures [includeMaxScore] and returns `this`, matching Lucene's `GroupingSearch.setIncludeMaxScore`. */
    public fun setIncludeMaxScore(includeMaxScore: Boolean): GroupingSearch {
        this.includeMaxScore = includeMaxScore
        return this
    }

    /** Configures [allGroupHeads] and returns `this`, matching Lucene's `GroupingSearch.setAllGroupHeads`. */
    public fun setAllGroupHeads(allGroupHeads: Boolean): GroupingSearch {
        this.allGroupHeads = allGroupHeads
        return this
    }

    /** Returns the collected group heads from the last [search] (empty bitset if [allGroupHeads] was `false`). */
    public fun getAllGroupHeads(): Bits = matchingGroupHeads

    /** Returns all distinct matching groups from the last [search] (empty if [allGroups] was `false`). */
    public fun getAllMatchingGroups(): Collection<String?> = matchingGroups

    private fun toTyped(): TypedGroupingSearch<String> = TypedGroupingSearch(TermGroupSelector(groupField)).also {
        it.groupSort = groupSort
        it.sortWithinGroup = sortWithinGroup
        it.groupDocsOffset = groupDocsOffset
        it.groupDocsLimit = groupDocsLimit
        it.allGroups = allGroups
        it.includeMaxScore = includeMaxScore
    }

    /** Groups the hits of [query] in [searcher], returning [groupLimit] groups after skipping [groupOffset]. */
    public fun search(searcher: IndexSearcher, query: Query, groupOffset: Int, groupLimit: Int): TopGroups {
        val typed = toTyped()
        val result = typed.search(searcher, query, groupOffset, groupLimit).toTopGroups()
        val maxDoc = searcher.leaves.sumOf { it.reader.maxDoc }
        matchingGroups = if (allGroups) typed.collectAllGroups(searcher, query).toList() else emptyList()
        matchingGroupHeads = if (allGroupHeads) {
            FixedBitSet(maxDoc).also { bits ->
                for (docId in typed.collectAllGroupHeads(searcher, query)) {
                    if (docId in 0 until maxDoc) bits.set(docId)
                }
            }
        } else {
            FixedBitSet(maxDoc)
        }
        return result
    }

    /**
     * Runs the first pass of distributed grouping over [searcher] for [query], returning up to
     * [groupLimit] [SearchGroup]s starting at [groupOffset], matching `FirstPassGroupingCollector`.
     */
    public fun collectTopGroups(
        searcher: IndexSearcher,
        query: Query,
        groupOffset: Int = 0,
        groupLimit: Int,
    ): List<SearchGroup<String>> =
        toTyped().collectTopGroups(searcher, query, groupOffset, groupLimit)

    /**
     * Runs the second pass of distributed grouping over [searcher] for the pre-merged [topGroups],
     * matching `TopGroupsCollector`.
     */
    public fun search(
        searcher: IndexSearcher,
        query: Query,
        topGroups: Collection<SearchGroup<String>>,
    ): TopGroups = toTyped().search(searcher, query, topGroups).toTopGroups()

    /** Returns all distinct group keys matched by [query], matching `AllGroupsCollector`. */
    public fun collectAllGroups(searcher: IndexSearcher, query: Query): Set<String?> =
        toTyped().collectAllGroups(searcher, query)

    /** Returns the head docId per group under [sortWithinGroup], matching `AllGroupHeadsCollector`. */
    public fun collectAllGroupHeads(searcher: IndexSearcher, query: Query): Set<Int> =
        toTyped().collectAllGroupHeads(searcher, query)
}

/**
 * Distinct values collected for a single [groupValue], matching Apache Lucene's
 * `DistinctValuesCollector.GroupCount`.
 */
public data class GroupDistinctValues<G, V>(
    public val groupValue: G?,
    public val uniqueValues: Set<V?>,
)

/**
 * Collects distinct [valueSelector] values per top group in [groups] across documents matching
 * [query], matching Apache Lucene's `DistinctValuesCollector`.
 */
public fun <G, V> collectDistinctValues(
    searcher: IndexSearcher,
    query: Query,
    groupSelector: GroupSelector<G>,
    valueSelector: GroupSelector<V>,
    groups: Collection<G?>,
): List<GroupDistinctValues<G, V>> {
    if (groups.isEmpty()) return emptyList()
    val scores = searcher.matchingScores(query)
    if (scores.isEmpty()) {
        return groups.map { GroupDistinctValues(it, emptySet()) }
    }
    val groupOf = groupSelector.extractGroups(searcher, scores.keys, scores)
    val valueOf = valueSelector.extractGroups(searcher, scores.keys, scores)
    val perGroup = HashMap<G?, MutableSet<V?>>()
    for (g in groups) {
        perGroup.getOrPut(g) { LinkedHashSet() }
    }
    for (doc in scores.keys) {
        val g = groupOf[doc]
        val set = perGroup[g] ?: continue
        set.add(valueOf[doc])
    }
    return groups.map { g -> GroupDistinctValues(g, perGroup.getValue(g)) }
}

/**
 * Grouped facet counts across distinct groups, matching Apache Lucene's `GroupedFacetResult`.
 *
 * @property totalCount total distinct non-missing `(group, facetValue)` pairs counted.
 * @property totalMissingCount total distinct `(group, null)` pairs counted (always `0` when a prefix
 * filter is set).
 */
public class GroupedFacetResult private constructor(
    public val totalCount: Int,
    public val totalMissingCount: Int,
    private val maxSize: Int,
    private var currentMin: Int,
    private val entryComparator: Comparator<FacetEntry>,
    initialEntries: List<FacetEntry>,
) {
    /** One facet term and the number of distinct groups carrying it, matching `GroupedFacetResult.FacetEntry`. */
    public data class FacetEntry(
        public val value: String,
        public val count: Int,
    ) {
        override fun toString(): String = "FacetEntry{value=$value, count=$count}"
    }

    private val entries: MutableList<FacetEntry> = initialEntries.toMutableList()

    /** Creates an already-populated [GroupedFacetResult] holding [entries]. */
    public constructor(
        totalCount: Int,
        totalMissingCount: Int,
        entries: List<FacetEntry>,
    ) : this(
        totalCount = totalCount,
        totalMissingCount = totalMissingCount,
        maxSize = Int.MAX_VALUE,
        currentMin = 0,
        entryComparator = Comparator { a, b -> compareGroupingUtf8Unsigned(a.value, b.value) },
        initialEntries = entries,
    )

    /**
     * Creates a bounded [GroupedFacetResult] ready to accept counts via [addFacetCount], matching
     * Lucene's package-private `GroupedFacetResult(int, int, boolean, int, int)`.
     */
    public constructor(
        size: Int,
        minCount: Int,
        orderByCount: Boolean,
        totalCount: Int,
        totalMissingCount: Int,
    ) : this(
        totalCount = totalCount,
        totalMissingCount = totalMissingCount,
        maxSize = size,
        currentMin = minCount,
        entryComparator = if (orderByCount) {
            Comparator { a, b ->
                val cmp = b.count.compareTo(a.count)
                if (cmp != 0) cmp else compareGroupingUtf8Unsigned(a.value, b.value)
            }
        } else {
            Comparator { a, b -> compareGroupingUtf8Unsigned(a.value, b.value) }
        },
        initialEntries = emptyList(),
    )

    /** Adds [facetValue] with [count] if it meets [currentMin] and fits within the bounded result size. */
    public fun addFacetCount(facetValue: String, count: Int) {
        if (maxSize <= 0 || count < currentMin) return
        val entry = FacetEntry(facetValue, count)
        if (entries.size == maxSize && entryComparator.compare(entry, entries.last()) >= 0) {
            return
        }
        var idx = entries.binarySearch(entry, entryComparator)
        if (idx >= 0) return
        idx = -idx - 1
        entries.add(idx, entry)
        if (entries.size > maxSize) {
            entries.removeAt(entries.lastIndex)
        }
        if (entries.size == maxSize) {
            currentMin = entries.last().count
        }
    }

    /** Returns up to [limit] facet entries starting from [offset]. */
    public fun getFacetEntries(offset: Int, limit: Int): List<FacetEntry> {
        require(offset >= 0 && limit >= 0) { "offset and limit must be non-negative" }
        if (offset >= entries.size || limit == 0) return emptyList()
        return entries.subList(offset, minOf(offset + limit, entries.size))
    }
}

/** Alias for [GroupedFacetResult.FacetEntry] preserving existing Kucene source compatibility. */
public typealias GroupedFacetEntry = GroupedFacetResult.FacetEntry

/**
 * Computes grouped facet counts across distinct [groupField] values on [facetField] for documents
 * matching [query], matching Apache Lucene's `TermGroupFacetCollectorManager`.
 */
public fun collectTermGroupFacets(
    searcher: IndexSearcher,
    query: Query,
    groupField: String,
    facetField: String,
    facetFieldMultivalued: Boolean = false,
    facetPrefix: String? = null,
    size: Int = Int.MAX_VALUE,
    minCount: Int = 1,
    orderByCount: Boolean = true,
): GroupedFacetResult {
    require(size >= 0) { "size must be non-negative (got: $size)" }
    val matchedDocs = searcher.matchingScores(query).keys
    val (globalPairs, allTermsInRange) = collectTermGroupFacetPairs(
        leaves = searcher.leaves,
        matchedDocs = matchedDocs,
        groupField = groupField,
        facetField = facetField,
        facetFieldMultivalued = facetFieldMultivalued,
        facetPrefix = facetPrefix,
        collectZeroCountTerms = minCount == 0,
    )
    return buildGroupedFacetResult(
        globalPairs = globalPairs,
        allTermsInRange = allTermsInRange,
        size = size,
        minCount = minCount,
        orderByCount = orderByCount,
    )
}

internal data class TermGroupFacetSliceData(
    val pairs: Set<Pair<String?, String?>>,
    val termsInRange: Set<String>?,
)

private fun collectTermGroupFacetPairs(
    leaves: List<LeafReaderContext>,
    matchedDocs: Set<Int>,
    groupField: String,
    facetField: String,
    facetFieldMultivalued: Boolean,
    facetPrefix: String?,
    collectZeroCountTerms: Boolean,
): TermGroupFacetSliceData {
    val globalPairs = HashSet<Pair<String?, String?>>()
    val allTermsInRange = if (collectZeroCountTerms) HashSet<String>() else null
    val sortedDocs = matchedDocs.sorted()
    var i = 0
    for (ctx in leaves) {
        val end = ctx.docBase + ctx.reader.maxDoc
        while (i < sortedDocs.size && sortedDocs[i] < ctx.docBase) i++
        val groupDv = ctx.reader.sortedDocValues(groupField)
        val facetMulti = if (facetFieldMultivalued) ctx.reader.sortedSetDocValues(facetField) else null
        val facetSingle = if (facetMulti == null) ctx.reader.sortedDocValues(facetField) else null

        if (allTermsInRange != null) {
            if (facetMulti != null) {
                while (true) {
                    val d = facetMulti.nextDoc()
                    if (d == DocIdSetIterator.NO_MORE_DOCS) break
                    for (t in facetMulti.stringValues()) {
                        if (facetPrefix == null || t.startsWith(facetPrefix)) {
                            allTermsInRange.add(t)
                        }
                    }
                }
            } else if (facetSingle != null) {
                while (true) {
                    val d = facetSingle.nextDoc()
                    if (d == DocIdSetIterator.NO_MORE_DOCS) break
                    val t = facetSingle.stringValue()
                    if (facetPrefix == null || t.startsWith(facetPrefix)) {
                        allTermsInRange.add(t)
                    }
                }
            }
        }

        val facetMultiIter = if (facetFieldMultivalued) ctx.reader.sortedSetDocValues(facetField) else null
        val facetSingleIter = if (facetMultiIter == null) ctx.reader.sortedDocValues(facetField) else null

        while (i < sortedDocs.size && sortedDocs[i] < end) {
            val localDoc = sortedDocs[i++] - ctx.docBase
            val groupVal = if (groupDv != null && groupDv.advanceExact(localDoc)) groupDv.stringValue() else null

            if (facetMultiIter != null) {
                if (facetMultiIter.advanceExact(localDoc)) {
                    val vals = facetMultiIter.stringValues()
                    if (vals.isEmpty()) {
                        if (facetPrefix == null) globalPairs.add(groupVal to null)
                    } else {
                        for (v in vals) {
                            if (facetPrefix == null || v.startsWith(facetPrefix)) {
                                globalPairs.add(groupVal to v)
                            }
                        }
                    }
                } else if (facetPrefix == null) {
                    globalPairs.add(groupVal to null)
                }
            } else if (facetSingleIter != null) {
                if (facetSingleIter.advanceExact(localDoc)) {
                    val v = facetSingleIter.stringValue()
                    if (facetPrefix == null || v.startsWith(facetPrefix)) {
                        globalPairs.add(groupVal to v)
                    }
                } else if (facetPrefix == null) {
                    globalPairs.add(groupVal to null)
                }
            } else if (facetPrefix == null) {
                globalPairs.add(groupVal to null)
            }
        }
    }
    return TermGroupFacetSliceData(globalPairs, allTermsInRange)
}

private fun buildGroupedFacetResult(
    globalPairs: Set<Pair<String?, String?>>,
    allTermsInRange: Set<String>?,
    size: Int,
    minCount: Int,
    orderByCount: Boolean,
): GroupedFacetResult {
    val facetCounts = HashMap<String, Int>()
    var totalCount = 0
    var missingCount = 0
    for ((_, facetVal) in globalPairs) {
        if (facetVal == null) {
            missingCount++
        } else {
            totalCount++
            facetCounts[facetVal] = (facetCounts[facetVal] ?: 0) + 1
        }
    }

    val terms = HashSet<String>(facetCounts.keys)
    if (allTermsInRange != null) {
        terms.addAll(allTermsInRange)
    }

    val filtered = terms.mapNotNull { term ->
        val c = facetCounts[term] ?: 0
        if (c >= minCount) GroupedFacetEntry(term, c) else null
    }
    val comparator = if (orderByCount) {
        compareByDescending<GroupedFacetEntry> { it.count }
            .thenComparator { a, b -> compareGroupingUtf8Unsigned(a.value, b.value) }
    } else {
        Comparator { a, b -> compareGroupingUtf8Unsigned(a.value, b.value) }
    }
    val ordered = filtered.sortedWith(comparator).take(size)
    return GroupedFacetResult(totalCount = totalCount, totalMissingCount = missingCount, entries = ordered)
}

/**
 * [CollectorManager] computing grouped facet counts over [groupField] and [facetField] with
 * cross-slice deduplication in [reduce], matching Apache Lucene's
 * `org.apache.lucene.search.grouping.TermGroupFacetCollectorManager`.
 */
public class TermGroupFacetCollectorManager(
    /** Sorted doc-values group field name. */
    public val groupField: String,
    /** Sorted or sorted-set doc-values facet field name. */
    public val facetField: String,
    /** Whether [facetField] holds multiple sorted-set values per document. */
    public val facetFieldMultivalued: Boolean = false,
    /** Optional prefix filter applied to facet terms (when non-null, missing facet docs are ignored). */
    public val facetPrefix: String? = null,
    /** Maximum number of facet entries to keep in the returned [GroupedFacetResult]. */
    public val size: Int = Int.MAX_VALUE,
    /** Minimum distinct-group count for a facet term (`0` retains zero-count in-range terms). */
    public val minCount: Int = 1,
    /** Sort order: `true` orders by descending count then term bytes; `false` orders by term bytes. */
    public val orderByCount: Boolean = true,
) : CollectorManager<TermGroupFacetCollectorManager.FacetCollector, GroupedFacetResult> {
    init {
        require(size >= 0) { "size must be non-negative (got: $size)" }
        require(minCount >= 0) { "minCount must be non-negative (got: $minCount)" }
    }

    /** Per-slice [Collector] recording matching `(group, facet)` pairs for [TermGroupFacetCollectorManager]. */
    public class FacetCollector internal constructor(
        private val groupField: String,
        private val facetField: String,
        private val facetFieldMultivalued: Boolean,
        private val facetPrefix: String?,
        private val collectZeroCountTerms: Boolean,
    ) : SimpleCollector() {
        private val collectedLeaves: ArrayList<LeafReaderContext> = ArrayList()
        private val matchedDocs: LinkedHashSet<Int> = LinkedHashSet()
        private var currentDocBase: Int = 0
        private var finishedData: TermGroupFacetSliceData? = null

        override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE_NO_SCORES

        override fun doSetNextReader(context: LeafReaderContext) {
            collectedLeaves.add(context)
            currentDocBase = context.docBase
        }

        override fun collect(doc: Int) {
            matchedDocs.add(currentDocBase + doc)
            finishedData = null
        }

        override fun finish() {
            sliceData()
        }

        internal fun sliceData(): TermGroupFacetSliceData {
            finishedData?.let { return it }
            return collectTermGroupFacetPairs(
                leaves = collectedLeaves,
                matchedDocs = matchedDocs,
                groupField = groupField,
                facetField = facetField,
                facetFieldMultivalued = facetFieldMultivalued,
                facetPrefix = facetPrefix,
                collectZeroCountTerms = collectZeroCountTerms,
            ).also { finishedData = it }
        }
    }

    override fun newCollector(): FacetCollector = FacetCollector(
        groupField = groupField,
        facetField = facetField,
        facetFieldMultivalued = facetFieldMultivalued,
        facetPrefix = facetPrefix,
        collectZeroCountTerms = minCount == 0,
    )

    override fun reduce(collectors: Collection<FacetCollector>): GroupedFacetResult {
        val mergedPairs = HashSet<Pair<String?, String?>>()
        val mergedTerms = if (minCount == 0) HashSet<String>() else null
        for (c in collectors) {
            val data = c.sliceData()
            mergedPairs.addAll(data.pairs)
            if (mergedTerms != null && data.termsInRange != null) {
                mergedTerms.addAll(data.termsInRange)
            }
        }
        return buildGroupedFacetResult(
            globalPairs = mergedPairs,
            allTermsInRange = mergedTerms,
            size = size,
            minCount = minCount,
            orderByCount = orderByCount,
        )
    }
}

/**
 * Base [SimpleCollector] accumulating grouped facet counts per leaf and merging them via
 * [mergeSegmentResults], matching Apache Lucene's `org.apache.lucene.search.grouping.GroupFacetCollector`.
 *
 * `GroupFacetCollector.FacetEntry` is unified with [GroupedFacetResult.FacetEntry] (as in Lucene 10.6).
 */
public abstract class GroupFacetCollector protected constructor(
    /** Doc-values field name used for grouping. */
    public val groupField: String,
    /** Doc-values field name used for faceting. */
    public val facetField: String,
    /** Optional facet term prefix filter. */
    public val facetPrefix: String? = null,
) : SimpleCollector() {
    /** Per-segment facet counts cursor merged by [mergeSegmentResults], matching Lucene's `GroupFacetCollector.SegmentResult`. */
    public open class SegmentResult(
        public val mergeCounts: IntArray,
        public val total: Int,
        public val missingCount: Int,
        public val maxTermPos: Int,
    ) {
        /** Current facet term at [mergePos], or `null` when exhausted. */
        public var mergeTerm: String? = null

        /** Current ordinal position within this segment's facet dictionary. */
        public var mergePos: Int = 0

        /** Advances to the next facet term in this segment; subclasses override when iterating ordinals. */
        public open fun nextTerm() {
            mergePos++
        }
    }

    override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE_NO_SCORES

    /**
     * Merges collected per-segment hits into a [GroupedFacetResult] trimmed to [size], filtered by
     * [minCount], and ordered by descending count when [orderByCount] is true (or term order).
     */
    public abstract fun mergeSegmentResults(
        size: Int,
        minCount: Int,
        orderByCount: Boolean,
    ): GroupedFacetResult
}

/**
 * Grouped facet collector operating on term doc values, matching Apache Lucene's
 * `org.apache.lucene.search.grouping.TermGroupFacetCollector`.
 */
public open class TermGroupFacetCollector protected constructor(
    groupField: String,
    facetField: String,
    /** Whether [facetField] stores sorted-set multivalued facet ordinals. */
    public val facetFieldMultivalued: Boolean,
    facetPrefix: String?,
    /** Hint for initial hash table capacity (validated positive). */
    public val initialSize: Int,
) : GroupFacetCollector(groupField, facetField, facetPrefix) {
    private val collectedLeaves: ArrayList<LeafReaderContext> = ArrayList()
    private val matchedDocs: LinkedHashSet<Int> = LinkedHashSet()
    private var currentDocBase: Int = 0

    override fun doSetNextReader(context: LeafReaderContext) {
        collectedLeaves.add(context)
        currentDocBase = context.docBase
    }

    override fun collect(doc: Int) {
        matchedDocs.add(currentDocBase + doc)
    }

    override fun mergeSegmentResults(
        size: Int,
        minCount: Int,
        orderByCount: Boolean,
    ): GroupedFacetResult {
        require(size >= 0) { "size must be non-negative (got: $size)" }
        require(minCount >= 0) { "minCount must be non-negative (got: $minCount)" }
        val data = collectTermGroupFacetPairs(
            leaves = collectedLeaves,
            matchedDocs = matchedDocs,
            groupField = groupField,
            facetField = facetField,
            facetFieldMultivalued = facetFieldMultivalued,
            facetPrefix = facetPrefix,
            collectZeroCountTerms = minCount == 0,
        )
        return buildGroupedFacetResult(
            globalPairs = data.pairs,
            allTermsInRange = data.termsInRange,
            size = size,
            minCount = minCount,
            orderByCount = orderByCount,
        )
    }

    public companion object {
        /**
         * Creates a [TermGroupFacetCollector] for single- or multi-valued facet fields, matching
         * Lucene's `TermGroupFacetCollector.createTermGroupFacetCollector`.
         */
        public fun createTermGroupFacetCollector(
            groupField: String,
            facetField: String,
            facetFieldMultivalued: Boolean,
            facetPrefix: String? = null,
            initialSize: Int = 128,
        ): TermGroupFacetCollector {
            require(initialSize >= 1) { "initialSize must be >= 1 (got: $initialSize)" }
            return TermGroupFacetCollector(
                groupField = groupField,
                facetField = facetField,
                facetFieldMultivalued = facetFieldMultivalued,
                facetPrefix = facetPrefix,
                initialSize = initialSize,
            )
        }
    }
}

private fun compareGroupingUtf8Unsigned(a: String, b: String): Int {
    val ab = a.encodeToByteArray()
    val bb = b.encodeToByteArray()
    val minLen = minOf(ab.size, bb.size)
    for (i in 0 until minLen) {
        val ai = ab[i].toInt() and 0xFF
        val bi = bb[i].toInt() and 0xFF
        if (ai != bi) return ai - bi
    }
    return ab.size.compareTo(bb.size)
}

/**
 * Single-pass grouping over contiguous parent/child document blocks identified by [parentsFilter],
 * matching Apache Lucene's `BlockGroupingCollector`.
 *
 * Each child document's block is delimited by the first parent document at or after that child
 * within the same segment. [GroupDocs.groupValue] is always `null` (matching Lucene's
 * `BlockGroupingCollector`).
 */
public class BlockGroupingSearch(
    public val parentsFilter: Query,
    public val groupSort: Sort = Sort.RELEVANCE,
    public val sortWithinGroup: Sort = Sort.RELEVANCE,
) {
    /**
     * Groups hits matching [query] into parent/child blocks, returning [groupLimit] blocks after
     * skipping [groupOffset], and up to [maxDocsPerGroup] hits per block starting at
     * [withinGroupOffset].
     */
    public fun search(
        searcher: IndexSearcher,
        query: Query,
        groupOffset: Int,
        groupLimit: Int,
        maxDocsPerGroup: Int = 1,
        withinGroupOffset: Int = 0,
    ): TopGroups {
        require(groupOffset >= 0 && groupLimit >= 1 && maxDocsPerGroup >= 1 && withinGroupOffset >= 0) {
            "Invalid pagination arguments for BlockGroupingSearch"
        }
        val childScores = searcher.matchingScores(query)
        if (childScores.isEmpty()) {
            return TopGroups(0, 0, 0, emptyList(), Double.NaN)
        }
        val parentDocs = searcher.matchingScores(parentsFilter).keys
        val parentsByLeaf = HashMap<Int, IntArray>()
        for (ctx in searcher.leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            val list = parentDocs.filter { it in ctx.docBase until end }.map { it - ctx.docBase }.sorted().toIntArray()
            parentsByLeaf[ctx.ord] = list
        }

        // Map each global docId to its block key `(leafOrd, parentLocalDoc)` via binary search.
        val blockKeyOf = HashMap<Int, Long>(childScores.size * 2)
        val sortedChildren = childScores.keys.sorted()
        var idx = 0
        for (ctx in searcher.leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            val parents = parentsByLeaf[ctx.ord] ?: IntArray(0)
            var pIdx = 0
            while (idx < sortedChildren.size && sortedChildren[idx] < end) {
                val doc = sortedChildren[idx++]
                val local = doc - ctx.docBase
                while (pIdx < parents.size && parents[pIdx] < local) pIdx++
                val blockEnd = if (pIdx < parents.size) parents[pIdx] else Int.MAX_VALUE
                blockKeyOf[doc] = (ctx.ord.toLong() shl 32) or (blockEnd.toLong() and 0xFFFFFFFFL)
            }
        }

        val byGroupSort = sortTopFieldDocsAcrossLeaves(
            searcher.leaves,
            childScores,
            childScores.size,
            groupSort,
            searcher.functionValues,
        ).fieldDocs
        val order = LinkedHashMap<Long, List<Any?>>()
        for (fd in byGroupSort) {
            val bk = blockKeyOf.getValue(fd.docId)
            if (!order.containsKey(bk)) order[bk] = fd.fields
        }
        val selected = order.entries.drop(groupOffset).take(groupLimit)
        val members = childScores.keys.groupBy { blockKeyOf.getValue(it) }
        var grouped = 0
        val groups = selected.map { (bk, groupSortValues) ->
            val docs = members.getValue(bk)
            grouped += docs.size
            val groupScores = docs.associateWith { childScores.getValue(it) }
            val withinFields = sortTopFieldDocsAcrossLeaves(
                searcher.leaves,
                groupScores,
                docs.size,
                sortWithinGroup,
                searcher.functionValues,
            ).fieldDocs.drop(withinGroupOffset).take(maxDocsPerGroup)
            GroupDocs(
                groupValue = null,
                maxScore = groupScores.values.max(),
                totalHits = docs.size,
                scoreDocs = withinFields.map { it.toScoreDoc() },
                groupSortValues = groupSortValues,
                fieldDocs = withinFields,
                score = Double.NaN,
            )
        }
        return TopGroups(
            totalHitCount = childScores.size,
            totalGroupedHitCount = grouped,
            totalGroupCount = order.size,
            groups = groups,
            maxScore = groups.maxOfOrNull { it.maxScore } ?: Double.NaN,
        )
    }
}

private fun sortNeedsScores(sort: Sort): Boolean =
    sort.fields.any { sf ->
        val base = sf.unwrapPruning()
        base is SortField.Score || base is SortField.Custom || (base is SortField.Values && base.source.needsScores())
    }

private fun GroupSelector<*>.selectorNeedsScores(): Boolean = when (this) {
    is TermGroupSelector, is LongRangeGroupSelector -> false
    is DoubleRangeGroupSelector -> valuesSource.needsScores()
    is ValueSourceGroupSelector -> valuesSource.needsScores()
}

private fun leavesIndexSearcher(leaves: List<LeafReaderContext>): IndexSearcher {
    val reader = object : IndexReader() {
        override fun leaves(): List<LeafReaderContext> = leaves
        override fun doClose() {}
    }
    return IndexSearcher(reader)
}

/**
 * First-pass grouping [Collector] gathering the top [topNGroups] sorted groups according to
 * [groupSort], matching Apache Lucene's `org.apache.lucene.search.grouping.FirstPassGroupingCollector`.
 */
public class FirstPassGroupingCollector<T>(
    /** Selector defining each document's group key. */
    public val groupSelector: GroupSelector<T>,
    /** Sort order determining both group rank (via each group's top doc) and tie-breaking. */
    public val groupSort: Sort = Sort.RELEVANCE,
    /** Total number of top groups to retain before offset slicing. */
    public val topNGroups: Int,
    /** When `true`, documents without a group value (`null`) are ignored instead of forming a `null` group. */
    public val ignoreDocsWithoutGroupField: Boolean = false,
) : SimpleCollector() {
    init {
        require(topNGroups >= 1) { "topNGroups must be >= 1 (got: $topNGroups)" }
    }

    private val needsScores: Boolean = sortNeedsScores(groupSort) || groupSelector.selectorNeedsScores()
    private val collectedLeaves: ArrayList<LeafReaderContext> = ArrayList()
    private val docScores: LinkedHashMap<Int, Double> = LinkedHashMap()
    private var currentDocBase: Int = 0
    private var currentScorer: Scorable? = null

    override fun scoreMode(): ScoreMode = if (needsScores) ScoreMode.COMPLETE else ScoreMode.COMPLETE_NO_SCORES

    override fun doSetNextReader(context: LeafReaderContext) {
        collectedLeaves.add(context)
        currentDocBase = context.docBase
    }

    override fun setScorer(scorer: Scorable) {
        currentScorer = scorer
    }

    override fun collect(doc: Int) {
        val score = if (needsScores) (currentScorer?.score()?.toDouble() ?: 0.0) else 0.0
        docScores[currentDocBase + doc] = score
    }

    /**
     * Returns top groups starting at [groupOffset] up to [topNGroups], or `null` if no groups
     * matched or fewer than `groupOffset + 1` groups exist.
     */
    public fun getTopGroups(groupOffset: Int): Collection<SearchGroup<T>>? {
        require(groupOffset >= 0) { "groupOffset must be >= 0 (got: $groupOffset)" }
        if (docScores.isEmpty()) return null
        val searcher = leavesIndexSearcher(collectedLeaves)
        val groupOf = groupSelector.extractGroups(searcher, docScores.keys, docScores)
        val filteredScores = if (!ignoreDocsWithoutGroupField) {
            docScores
        } else {
            docScores.filterKeys { groupOf[it] != null }
        }
        if (filteredScores.isEmpty()) return null

        val byGroupSort = sortTopFieldDocsAcrossLeaves(
            collectedLeaves,
            filteredScores,
            filteredScores.size,
            groupSort,
            searcher.functionValues,
        ).fieldDocs

        val ordered = LinkedHashMap<T?, List<Any?>>()
        for (fd in byGroupSort) {
            val g = groupOf[fd.docId]
            if (!ordered.containsKey(g)) {
                ordered[g] = fd.fields
                if (ordered.size >= topNGroups) break
            }
        }
        if (ordered.size <= groupOffset) return null
        return ordered.entries.drop(groupOffset).map { (g, sv) ->
            SearchGroup(groupValue = g, sortValues = sv)
        }
    }
}

/**
 * [CollectorManager] creating and reducing per-slice [FirstPassGroupingCollector]s via
 * [SearchGroup.merge], matching Apache Lucene's `FirstPassGroupingCollectorManager`.
 */
public class FirstPassGroupingCollectorManager<T>(
    private val groupSelectorFactory: () -> GroupSelector<T>,
    private val groupSort: Sort = Sort.RELEVANCE,
    private val groupOffset: Int = 0,
    private val topNGroups: Int,
    private val ignoreDocsWithoutGroupField: Boolean = false,
) : CollectorManager<FirstPassGroupingCollector<T>, Collection<SearchGroup<T>>> {
    /** Convenience constructor accepting a reusable stateless [groupSelector]. */
    public constructor(
        groupSelector: GroupSelector<T>,
        groupSort: Sort = Sort.RELEVANCE,
        groupOffset: Int = 0,
        topNGroups: Int,
        ignoreDocsWithoutGroupField: Boolean = false,
    ) : this({ groupSelector }, groupSort, groupOffset, topNGroups, ignoreDocsWithoutGroupField)

    init {
        require(groupOffset >= 0) { "groupOffset must be >= 0 (got: $groupOffset)" }
        require(topNGroups >= 1) { "topNGroups must be >= 1 (got: $topNGroups)" }
    }

    override fun newCollector(): FirstPassGroupingCollector<T> = FirstPassGroupingCollector(
        groupSelector = groupSelectorFactory(),
        groupSort = groupSort,
        topNGroups = groupOffset + topNGroups,
        ignoreDocsWithoutGroupField = ignoreDocsWithoutGroupField,
    )

    override fun reduce(collectors: Collection<FirstPassGroupingCollector<T>>): Collection<SearchGroup<T>> {
        val allGroups = collectors.mapNotNull { it.getTopGroups(0) }
        return SearchGroup.merge(allGroups, groupOffset, topNGroups, groupSort)
    }
}

/**
 * Second-pass grouping [Collector] retaining top documents per group from [groups], matching
 * Apache Lucene's `org.apache.lucene.search.grouping.TopGroupsCollector`.
 */
public class TopGroupsCollector<T>(
    /** Selector defining each document's group key. */
    public val groupSelector: GroupSelector<T>,
    /** Pre-selected top [SearchGroup]s (typically from [FirstPassGroupingCollector]). */
    public val groups: Collection<SearchGroup<T>>,
    /** Sort order of [groups]. */
    public val groupSort: Sort = Sort.RELEVANCE,
    /** Sort order of documents within each group. */
    public val withinGroupSort: Sort = Sort.RELEVANCE,
    /** Maximum number of documents returned per group. */
    public val maxDocsPerGroup: Int,
    /** Whether to track each group's maximum score even when [withinGroupSort] is not relevance. */
    public val getMaxScores: Boolean = true,
) : SimpleCollector() {
    init {
        require(maxDocsPerGroup >= 0) { "maxDocsPerGroup must be non-negative (got: $maxDocsPerGroup)" }
    }

    private val needsScores: Boolean =
        getMaxScores || sortNeedsScores(withinGroupSort) || groupSelector.selectorNeedsScores()
    private val collectedLeaves: ArrayList<LeafReaderContext> = ArrayList()
    private val docScores: LinkedHashMap<Int, Double> = LinkedHashMap()
    private var currentDocBase: Int = 0
    private var currentScorer: Scorable? = null

    override fun scoreMode(): ScoreMode = if (needsScores) ScoreMode.COMPLETE else ScoreMode.COMPLETE_NO_SCORES

    override fun doSetNextReader(context: LeafReaderContext) {
        collectedLeaves.add(context)
        currentDocBase = context.docBase
    }

    override fun setScorer(scorer: Scorable) {
        currentScorer = scorer
    }

    override fun collect(doc: Int) {
        val score = if (needsScores) (currentScorer?.score()?.toDouble() ?: 0.0) else 0.0
        docScores[currentDocBase + doc] = score
    }

    /** Returns the grouped hits collected for [groups], slicing each group starting at [withinGroupOffset]. */
    public fun getTopGroups(withinGroupOffset: Int): TypedTopGroups<T> {
        require(withinGroupOffset >= 0) { "withinGroupOffset must be >= 0 (got: $withinGroupOffset)" }
        val searcher = leavesIndexSearcher(collectedLeaves)
        val groupOf = if (docScores.isEmpty()) emptyMap() else groupSelector.extractGroups(searcher, docScores.keys, docScores)
        val members = if (docScores.isEmpty()) emptyMap() else docScores.keys.groupBy { groupOf[it] }
        val trackGroupMax = getMaxScores || withinGroupSort == Sort.RELEVANCE

        var grouped = 0
        var overallMax = Double.NaN
        val groupDocsList = groups.map { sg ->
            val docs = members[sg.groupValue]
            if (docs.isNullOrEmpty()) {
                TypedGroupDocs(
                    groupValue = sg.groupValue,
                    maxScore = Double.NaN,
                    totalHits = 0,
                    scoreDocs = emptyList(),
                    groupSortValues = sg.sortValues,
                    fieldDocs = emptyList(),
                    score = Double.NaN,
                )
            } else {
                grouped += docs.size
                val groupScores = docs.associateWith { docScores.getValue(it) }
                val groupMax = if (trackGroupMax) groupScores.values.max() else Double.NaN
                overallMax = nonNanMax(overallMax, groupMax)
                val withinFields = if (maxDocsPerGroup == 0) {
                    emptyList()
                } else {
                    sortTopFieldDocsAcrossLeaves(
                        collectedLeaves,
                        groupScores,
                        docs.size,
                        withinGroupSort,
                        searcher.functionValues,
                    ).fieldDocs.drop(withinGroupOffset).take(maxDocsPerGroup)
                }
                TypedGroupDocs(
                    groupValue = sg.groupValue,
                    maxScore = groupMax,
                    totalHits = docs.size,
                    scoreDocs = withinFields.map { it.toScoreDoc() },
                    groupSortValues = sg.sortValues,
                    fieldDocs = withinFields,
                    score = Double.NaN,
                )
            }
        }
        return TypedTopGroups(
            totalHitCount = docScores.size,
            totalGroupedHitCount = grouped,
            totalGroupCount = null,
            groups = groupDocsList,
            maxScore = overallMax,
        )
    }
}

/**
 * [CollectorManager] creating and merging per-slice [TopGroupsCollector]s via
 * [TypedTopGroups.merge], matching Apache Lucene's `TopGroupsCollectorManager`.
 */
public class TopGroupsCollectorManager<T>(
    private val groupSelectorFactory: () -> GroupSelector<T>,
    private val searchGroups: Collection<SearchGroup<T>>,
    private val groupSort: Sort = Sort.RELEVANCE,
    private val sortWithinGroup: Sort = Sort.RELEVANCE,
    private val withinGroupOffset: Int = 0,
    private val maxDocsPerGroup: Int,
    private val getMaxScores: Boolean = true,
    private val scoreMergeMode: ScoreMergeMode = ScoreMergeMode.None,
) : CollectorManager<TopGroupsCollector<T>, TypedTopGroups<T>> {
    /** Convenience constructor accepting a reusable stateless [groupSelector]. */
    public constructor(
        groupSelector: GroupSelector<T>,
        searchGroups: Collection<SearchGroup<T>>,
        groupSort: Sort = Sort.RELEVANCE,
        sortWithinGroup: Sort = Sort.RELEVANCE,
        withinGroupOffset: Int = 0,
        maxDocsPerGroup: Int,
        getMaxScores: Boolean = true,
        scoreMergeMode: ScoreMergeMode = ScoreMergeMode.None,
    ) : this(
        { groupSelector },
        searchGroups,
        groupSort,
        sortWithinGroup,
        withinGroupOffset,
        maxDocsPerGroup,
        getMaxScores,
        scoreMergeMode,
    )

    init {
        require(withinGroupOffset >= 0) { "withinGroupOffset must be >= 0 (got: $withinGroupOffset)" }
        require(maxDocsPerGroup >= 0) { "maxDocsPerGroup must be non-negative (got: $maxDocsPerGroup)" }
    }

    override fun newCollector(): TopGroupsCollector<T> = TopGroupsCollector(
        groupSelector = groupSelectorFactory(),
        groups = searchGroups,
        groupSort = groupSort,
        withinGroupSort = sortWithinGroup,
        maxDocsPerGroup = withinGroupOffset + maxDocsPerGroup,
        getMaxScores = getMaxScores,
    )

    override fun reduce(collectors: Collection<TopGroupsCollector<T>>): TypedTopGroups<T> {
        val shards = collectors.map { it.getTopGroups(0) }
        return TypedTopGroups.merge(
            shardGroups = shards,
            groupSort = groupSort,
            docSort = sortWithinGroup,
            docOffset = withinGroupOffset,
            docTopN = maxDocsPerGroup,
            scoreMergeMode = scoreMergeMode,
        )
    }
}

/**
 * Grouping [Collector] recording every distinct group key matched by a search, matching Apache
 * Lucene's `org.apache.lucene.search.grouping.AllGroupsCollector`.
 */
public class AllGroupsCollector<T>(
    /** Selector defining each document's group key. */
    public val groupSelector: GroupSelector<T>,
) : SimpleCollector() {
    private val collectedLeaves: ArrayList<LeafReaderContext> = ArrayList()
    private val collectedDocs: LinkedHashSet<Int> = LinkedHashSet()
    private val docScores: HashMap<Int, Double> = HashMap()
    private val needsScores: Boolean = groupSelector.selectorNeedsScores()
    private var currentDocBase: Int = 0
    private var currentScorer: Scorable? = null
    private var cachedGroups: Set<T?>? = null

    override fun scoreMode(): ScoreMode = if (needsScores) ScoreMode.COMPLETE else ScoreMode.COMPLETE_NO_SCORES

    override fun doSetNextReader(context: LeafReaderContext) {
        collectedLeaves.add(context)
        currentDocBase = context.docBase
    }

    override fun setScorer(scorer: Scorable) {
        currentScorer = scorer
    }

    override fun collect(doc: Int) {
        val globalDoc = currentDocBase + doc
        collectedDocs.add(globalDoc)
        if (needsScores) {
            docScores[globalDoc] = currentScorer?.score()?.toDouble() ?: 0.0
        }
        cachedGroups = null
    }

    /** Returns the distinct group values observed across collected hits. */
    public fun getGroups(): Collection<T?> {
        cachedGroups?.let { return it }
        if (collectedDocs.isEmpty()) {
            val empty = emptySet<T?>()
            cachedGroups = empty
            return empty
        }
        val searcher = leavesIndexSearcher(collectedLeaves)
        val groupOf = groupSelector.extractGroups(searcher, collectedDocs, docScores)
        val unique = LinkedHashSet(groupOf.values)
        cachedGroups = unique
        return unique
    }

    /** Returns the number of distinct groups observed across collected hits. */
    public fun getGroupCount(): Int = getGroups().size
}

/**
 * [CollectorManager] creating and reducing per-slice [AllGroupsCollector]s, matching Apache
 * Lucene's `AllGroupsCollectorManager`.
 */
public class AllGroupsCollectorManager<T>(
    private val groupSelectorFactory: () -> GroupSelector<T>,
) : CollectorManager<AllGroupsCollector<T>, Collection<T?>> {
    /** Convenience constructor accepting a reusable stateless [groupSelector]. */
    public constructor(groupSelector: GroupSelector<T>) : this({ groupSelector })

    override fun newCollector(): AllGroupsCollector<T> = AllGroupsCollector(groupSelectorFactory())

    override fun reduce(collectors: Collection<AllGroupsCollector<T>>): Collection<T?> {
        val merged = LinkedHashSet<T?>()
        for (c in collectors) {
            merged.addAll(c.getGroups())
        }
        return merged
    }
}

/**
 * Single-pass grouping [Collector] finding the highest-ranked head document per group under [sort],
 * matching Apache Lucene's `org.apache.lucene.search.grouping.AllGroupHeadsCollector`.
 */
public class AllGroupHeadsCollector<T>(
    /** Selector defining each document's group key. */
    public val groupSelector: GroupSelector<T>,
    /** Within-group sort choosing the head document per group. */
    public val sort: Sort = Sort.RELEVANCE,
) : SimpleCollector() {
    /**
     * Tracks the highest-ranked head document collected so far for [groupValue], matching Apache
     * Lucene's `AllGroupHeadsCollector.GroupHead`.
     */
    public abstract class GroupHead<T> protected constructor(
        public val groupValue: T?,
        doc: Int,
        protected var docBase: Int,
    ) {
        /** Current global document ID of this group's head document. */
        public var doc: Int = doc + docBase

        /** Updates [docBase] when advancing into segment [ctx]. */
        protected open fun setNextReader(ctx: LeafReaderContext) {
            this.docBase = ctx.docBase
        }

        /** Binds the active segment [scorer]. */
        protected abstract fun setScorer(scorer: Scorable)

        /** Compares candidate segment-local [doc] against the stored head at comparator slot [compIDX]. */
        protected abstract fun compare(compIDX: Int, doc: Int): Int

        /** Replaces the current head document with segment-local [doc]. */
        protected abstract fun updateDocHead(doc: Int)
    }

    private val needsScores: Boolean = sortNeedsScores(sort) || groupSelector.selectorNeedsScores()
    private val collectedLeaves: ArrayList<LeafReaderContext> = ArrayList()
    private val docScores: LinkedHashMap<Int, Double> = LinkedHashMap()
    private var currentDocBase: Int = 0
    private var currentScorer: Scorable? = null

    override fun scoreMode(): ScoreMode = if (needsScores) ScoreMode.COMPLETE else ScoreMode.COMPLETE_NO_SCORES

    override fun doSetNextReader(context: LeafReaderContext) {
        collectedLeaves.add(context)
        currentDocBase = context.docBase
    }

    override fun setScorer(scorer: Scorable) {
        currentScorer = scorer
    }

    override fun collect(doc: Int) {
        val score = if (needsScores) (currentScorer?.score()?.toDouble() ?: 0.0) else 0.0
        docScores[currentDocBase + doc] = score
    }

    internal fun retrieveGroupHeadFieldDocs(): Map<T?, FieldDoc> {
        if (docScores.isEmpty()) return emptyMap()
        val searcher = leavesIndexSearcher(collectedLeaves)
        val groupOf = groupSelector.extractGroups(searcher, docScores.keys, docScores)
        val sorted = sortTopFieldDocsAcrossLeaves(
            collectedLeaves,
            docScores,
            docScores.size,
            sort,
            searcher.functionValues,
        ).fieldDocs
        val heads = LinkedHashMap<T?, FieldDoc>()
        for (fd in sorted) {
            val g = groupOf[fd.docId]
            if (!heads.containsKey(g)) {
                heads[g] = fd
            }
        }
        return heads
    }

    /** Returns the global document IDs of all collected group heads. */
    public fun retrieveGroupHeads(): IntArray =
        retrieveGroupHeadFieldDocs().values.map { it.docId }.toIntArray()

    /** Returns a [FixedBitSet] of size [maxDoc] with bits set at every collected group head document ID. */
    public fun retrieveGroupHeads(maxDoc: Int): FixedBitSet =
        FixedBitSet(maxDoc).also { bits ->
            for (docId in retrieveGroupHeads()) {
                bits.set(docId)
            }
        }

    /** Returns the number of distinct group heads collected. */
    public fun groupHeadsSize(): Int = retrieveGroupHeadFieldDocs().size

    public companion object {
        /** Creates an [AllGroupHeadsCollector] matching Lucene's `AllGroupHeadsCollector.newCollector`. */
        public fun <T> newCollector(
            selector: GroupSelector<T>,
            sort: Sort = Sort.RELEVANCE,
        ): AllGroupHeadsCollector<T> = AllGroupHeadsCollector(selector, sort)
    }
}

/**
 * [CollectorManager] creating and merging per-slice [AllGroupHeadsCollector]s across segments,
 * matching Apache Lucene's `AllGroupHeadsCollectorManager`.
 */
public class AllGroupHeadsCollectorManager<T>(
    private val groupSelectorFactory: () -> GroupSelector<T>,
    private val sort: Sort = Sort.RELEVANCE,
) : CollectorManager<AllGroupHeadsCollector<T>, AllGroupHeadsCollectorManager.GroupHeadsResult> {
    /** Convenience constructor accepting a reusable stateless [groupSelector]. */
    public constructor(
        groupSelector: GroupSelector<T>,
        sort: Sort = Sort.RELEVANCE,
    ) : this({ groupSelector }, sort)

    /** Merged group heads container matching `AllGroupHeadsCollectorManager.GroupHeadsResult`. */
    public class GroupHeadsResult internal constructor(
        private val groupHeads: IntArray,
    ) {
        /** Number of merged group head documents. */
        public val size: Int get() = groupHeads.size

        /** Returns the group head global document IDs. */
        public fun retrieveGroupHeads(): IntArray = groupHeads.copyOf()

        /** Returns a [FixedBitSet] of size [maxDoc] marking every merged group head document ID. */
        public fun retrieveGroupHeads(maxDoc: Int): FixedBitSet =
            FixedBitSet(maxDoc).also { bits ->
                for (docId in groupHeads) {
                    bits.set(docId)
                }
            }
    }

    override fun newCollector(): AllGroupHeadsCollector<T> =
        AllGroupHeadsCollector(groupSelectorFactory(), sort)

    override fun reduce(collectors: Collection<AllGroupHeadsCollector<T>>): GroupHeadsResult {
        val merged = LinkedHashMap<T?, FieldDoc>()
        for (c in collectors) {
            for ((groupVal, head) in c.retrieveGroupHeadFieldDocs()) {
                val existing = merged[groupVal]
                if (existing == null || compareFieldDocs(sort, head, existing) < 0) {
                    merged[groupVal] = head
                }
            }
        }
        return GroupHeadsResult(merged.values.map { it.docId }.toIntArray())
    }
}

/**
 * Second-pass grouping [Collector] gathering distinct [valueSelector] values per group in
 * [groups], matching Apache Lucene's `org.apache.lucene.search.grouping.DistinctValuesCollector`.
 */
public class DistinctValuesCollector<T, R>(
    /** Selector defining each document's top-level group key. */
    public val groupSelector: GroupSelector<T>,
    /** Top-level [SearchGroup]s for which distinct values should be tracked. */
    public val groups: Collection<SearchGroup<T>>,
    /** Selector extracting values whose distinct set is recorded per group. */
    public val valueSelector: GroupSelector<R>,
) : SimpleCollector() {
    /** Per-group distinct values result matching Lucene's `DistinctValuesCollector.GroupCount`. */
    public data class GroupCount<T, R>(
        public val groupValue: T?,
        public val uniqueValues: Set<R?>,
    )

    private val needsScores: Boolean = groupSelector.selectorNeedsScores() || valueSelector.selectorNeedsScores()
    private val collectedLeaves: ArrayList<LeafReaderContext> = ArrayList()
    private val docScores: LinkedHashMap<Int, Double> = LinkedHashMap()
    private var currentDocBase: Int = 0
    private var currentScorer: Scorable? = null

    override fun scoreMode(): ScoreMode = if (needsScores) ScoreMode.COMPLETE else ScoreMode.COMPLETE_NO_SCORES

    override fun doSetNextReader(context: LeafReaderContext) {
        collectedLeaves.add(context)
        currentDocBase = context.docBase
    }

    override fun setScorer(scorer: Scorable) {
        currentScorer = scorer
    }

    override fun collect(doc: Int) {
        val score = if (needsScores) (currentScorer?.score()?.toDouble() ?: 0.0) else 0.0
        docScores[currentDocBase + doc] = score
    }

    /** Returns one [GroupCount] per entry in [groups] containing its distinct observed values. */
    public fun getGroups(): List<GroupCount<T, R>> {
        if (groups.isEmpty()) return emptyList()
        if (docScores.isEmpty()) {
            return groups.map { GroupCount(it.groupValue, emptySet()) }
        }
        val searcher = leavesIndexSearcher(collectedLeaves)
        val groupOf = groupSelector.extractGroups(searcher, docScores.keys, docScores)
        val valueOf = valueSelector.extractGroups(searcher, docScores.keys, docScores)
        val perGroup = HashMap<T?, MutableSet<R?>>()
        for (sg in groups) {
            perGroup.getOrPut(sg.groupValue) { LinkedHashSet() }
        }
        for (doc in docScores.keys) {
            val g = groupOf[doc]
            val set = perGroup[g] ?: continue
            set.add(valueOf[doc])
        }
        return groups.map { sg -> GroupCount(sg.groupValue, perGroup.getValue(sg.groupValue)) }
    }
}

/**
 * [CollectorManager] creating and reducing per-slice [DistinctValuesCollector]s across segments,
 * matching Apache Lucene's `DistinctValuesCollectorManager`.
 */
public class DistinctValuesCollectorManager<T, R>(
    private val groupSelectorFactory: () -> GroupSelector<T>,
    private val groups: Collection<SearchGroup<T>>,
    private val valueSelectorFactory: () -> GroupSelector<R>,
) : CollectorManager<DistinctValuesCollector<T, R>, List<DistinctValuesCollector.GroupCount<T, R>>> {
    /** Convenience constructor accepting reusable stateless [groupSelector] and [valueSelector]. */
    public constructor(
        groupSelector: GroupSelector<T>,
        groups: Collection<SearchGroup<T>>,
        valueSelector: GroupSelector<R>,
    ) : this({ groupSelector }, groups, { valueSelector })

    override fun newCollector(): DistinctValuesCollector<T, R> =
        DistinctValuesCollector(groupSelectorFactory(), groups, valueSelectorFactory())

    override fun reduce(
        collectors: Collection<DistinctValuesCollector<T, R>>,
    ): List<DistinctValuesCollector.GroupCount<T, R>> {
        val merged = groups.associate { it.groupValue to LinkedHashSet<R?>() }
        for (c in collectors) {
            for (gc in c.getGroups()) {
                merged[gc.groupValue]?.addAll(gc.uniqueValues)
            }
        }
        return groups.map { sg -> DistinctValuesCollector.GroupCount(sg.groupValue, merged.getValue(sg.groupValue)) }
    }
}

/**
 * Single-pass grouping [Collector] over contiguous document blocks delimited by [lastDocPerGroup],
 * matching Apache Lucene's `org.apache.lucene.search.grouping.BlockGroupingCollector`.
 */
public class BlockGroupingCollector(
    /** Group-level sort applied to each block's top hit. */
    public val groupSort: Sort = Sort.RELEVANCE,
    /** Total number of top blocks to retain. */
    public val topNGroups: Int,
    /** Whether document scores are retained for relevance sorting and max-score tracking. */
    public val needsScores: Boolean = true,
    /** Query identifying the last (parent) document of each contiguous block. */
    public val lastDocPerGroup: Query,
) : SimpleCollector() {
    /** Convenience constructor accepting a [QueryBitSetProducer] as [lastDocPerGroup]. */
    public constructor(
        groupSort: Sort = Sort.RELEVANCE,
        topNGroups: Int,
        needsScores: Boolean = true,
        lastDocPerGroup: QueryBitSetProducer,
    ) : this(groupSort, topNGroups, needsScores, lastDocPerGroup.query)

    init {
        require(topNGroups >= 1) { "topNGroups must be >= 1 (got: $topNGroups)" }
    }

    private val trackScores: Boolean = needsScores || sortNeedsScores(groupSort)
    private val collectedLeaves: ArrayList<LeafReaderContext> = ArrayList()
    private val docScores: LinkedHashMap<Int, Double> = LinkedHashMap()
    private var currentDocBase: Int = 0
    private var currentScorer: Scorable? = null

    override fun scoreMode(): ScoreMode = if (trackScores) ScoreMode.COMPLETE else ScoreMode.COMPLETE_NO_SCORES

    override fun doSetNextReader(context: LeafReaderContext) {
        collectedLeaves.add(context)
        currentDocBase = context.docBase
    }

    override fun setScorer(scorer: Scorable) {
        currentScorer = scorer
    }

    override fun collect(doc: Int) {
        val score = if (trackScores) (currentScorer?.score()?.toDouble() ?: 0.0) else 0.0
        docScores[currentDocBase + doc] = score
    }

    /**
     * Builds the top grouped blocks ordered by [groupSort] (skipping [groupOffset]), with up to
     * `maxDocsPerGroup` documents kept from index `0` and sliced starting at [withinGroupOffset],
     * matching Lucene's `BlockGroupingCollector.getTopGroups`.
     *
     * Returns `null` if no blocks matched or fewer than `groupOffset + 1` blocks were collected.
     */
    public fun getTopGroups(
        withinGroupSort: Sort = Sort.RELEVANCE,
        groupOffset: Int = 0,
        withinGroupOffset: Int = 0,
        maxDocsPerGroup: Int,
    ): TopGroups? {
        require(groupOffset >= 0) { "groupOffset must be >= 0 (got: $groupOffset)" }
        require(withinGroupOffset >= 0) { "withinGroupOffset must be >= 0 (got: $withinGroupOffset)" }
        require(maxDocsPerGroup >= 1) { "maxDocsPerGroup must be >= 1 (got: $maxDocsPerGroup)" }
        if (withinGroupSort == Sort.RELEVANCE && !needsScores) {
            throw IllegalArgumentException("cannot sort by relevance within group: needsScores=false")
        }
        if (docScores.isEmpty()) return null

        val searcher = leavesIndexSearcher(collectedLeaves)
        val producer = QueryBitSetProducer(lastDocPerGroup)
        val parentsByLeaf = HashMap<Int, IntArray>()
        for (ctx in collectedLeaves) {
            val bs = producer.getBitSet(ctx)
            parentsByLeaf[ctx.ord] = if (bs == null) {
                IntArray(0)
            } else {
                val list = ArrayList<Int>()
                var bit = bs.nextSetBit(0)
                while (bit >= 0) {
                    list.add(bit)
                    bit = bs.nextSetBit(bit + 1)
                }
                list.toIntArray()
            }
        }

        val blockKeyOf = HashMap<Int, Long>(docScores.size * 2)
        val sortedDocs = docScores.keys.sorted()
        var idx = 0
        for (ctx in collectedLeaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (idx < sortedDocs.size && sortedDocs[idx] < ctx.docBase) idx++
            val parents = parentsByLeaf[ctx.ord] ?: IntArray(0)
            var pIdx = 0
            while (idx < sortedDocs.size && sortedDocs[idx] < end) {
                val doc = sortedDocs[idx++]
                val local = doc - ctx.docBase
                while (pIdx < parents.size && parents[pIdx] < local) pIdx++
                val blockEnd = if (pIdx < parents.size) parents[pIdx] else Int.MAX_VALUE
                blockKeyOf[doc] = (ctx.ord.toLong() shl 32) or (blockEnd.toLong() and 0xFFFFFFFFL)
            }
        }

        val byGroupSort = sortTopFieldDocsAcrossLeaves(
            collectedLeaves,
            docScores,
            docScores.size,
            groupSort,
            searcher.functionValues,
        ).fieldDocs

        val order = LinkedHashMap<Long, List<Any?>>()
        for (fd in byGroupSort) {
            val bk = blockKeyOf.getValue(fd.docId)
            if (!order.containsKey(bk)) {
                order[bk] = fd.fields
            }
        }

        val totalGroupsFound = minOf(order.size, topNGroups)
        if (groupOffset >= totalGroupsFound) return null

        val members = docScores.keys.groupBy { blockKeyOf.getValue(it) }
        val selected = order.entries.take(topNGroups).drop(groupOffset)
        var grouped = 0
        val groups = selected.map { (bk, groupSortValues) ->
            val docs = members.getValue(bk)
            grouped += docs.size
            val groupScores = docs.associateWith { docScores.getValue(it) }
            val withinFields = sortTopFieldDocsAcrossLeaves(
                collectedLeaves,
                groupScores,
                docs.size,
                withinGroupSort,
                searcher.functionValues,
            ).fieldDocs.take(maxDocsPerGroup).drop(withinGroupOffset)
            val groupMax = if (needsScores) groupScores.values.max() else Double.NaN
            GroupDocs(
                groupValue = null,
                maxScore = groupMax,
                totalHits = docs.size,
                scoreDocs = withinFields.map { it.toScoreDoc() },
                groupSortValues = groupSortValues,
                fieldDocs = withinFields,
                score = Double.NaN,
            )
        }

        val overallMax = if (groupSort == Sort.RELEVANCE) {
            groups.firstOrNull()?.maxScore ?: Double.NaN
        } else {
            groups.mapNotNull { it.maxScore.takeUnless { m -> m.isNaN() } }.maxOrNull() ?: Double.NaN
        }

        return TopGroups(
            totalHitCount = docScores.size,
            totalGroupedHitCount = grouped,
            totalGroupCount = order.size,
            groups = groups,
            maxScore = overallMax,
        )
    }
}

/**
 * [CollectorManager] creating and merging per-slice [BlockGroupingCollector]s via
 * [TopGroups.mergeBlockGroups], matching Apache Lucene's `BlockGroupingCollectorManager`.
 */
public class BlockGroupingCollectorManager(
    private val groupSort: Sort = Sort.RELEVANCE,
    private val groupOffset: Int = 0,
    private val topNGroups: Int,
    private val needsScores: Boolean = true,
    private val lastDocPerGroup: Query,
    private val withinGroupSort: Sort = Sort.RELEVANCE,
    private val withinGroupOffset: Int = 0,
    private val maxDocsPerGroup: Int,
) : CollectorManager<BlockGroupingCollector, TopGroups> {
    /** Convenience constructor accepting a [QueryBitSetProducer] as [lastDocPerGroup]. */
    public constructor(
        groupSort: Sort = Sort.RELEVANCE,
        groupOffset: Int = 0,
        topNGroups: Int,
        needsScores: Boolean = true,
        lastDocPerGroup: QueryBitSetProducer,
        withinGroupSort: Sort = Sort.RELEVANCE,
        withinGroupOffset: Int = 0,
        maxDocsPerGroup: Int,
    ) : this(
        groupSort = groupSort,
        groupOffset = groupOffset,
        topNGroups = topNGroups,
        needsScores = needsScores,
        lastDocPerGroup = lastDocPerGroup.query,
        withinGroupSort = withinGroupSort,
        withinGroupOffset = withinGroupOffset,
        maxDocsPerGroup = maxDocsPerGroup,
    )

    init {
        require(groupOffset >= 0) { "groupOffset must be >= 0 (got: $groupOffset)" }
        require(topNGroups >= 1) { "topNGroups must be >= 1 (got: $topNGroups)" }
        require(withinGroupOffset >= 0) { "withinGroupOffset must be >= 0 (got: $withinGroupOffset)" }
        require(maxDocsPerGroup >= 1) { "maxDocsPerGroup must be >= 1 (got: $maxDocsPerGroup)" }
    }

    override fun newCollector(): BlockGroupingCollector = BlockGroupingCollector(
        groupSort = groupSort,
        topNGroups = groupOffset + topNGroups,
        needsScores = needsScores,
        lastDocPerGroup = lastDocPerGroup,
    )

    override fun reduce(collectors: Collection<BlockGroupingCollector>): TopGroups {
        val shardGroups = ArrayList<TopGroups>()
        for (c in collectors) {
            val tg = c.getTopGroups(withinGroupSort, 0, withinGroupOffset, maxDocsPerGroup)
            if (tg != null && tg.groups.isNotEmpty()) {
                shardGroups.add(tg)
            }
        }
        return TopGroups.mergeBlockGroups(
            shardGroups = shardGroups,
            groupSort = groupSort,
            groupOffset = groupOffset,
            topNGroups = topNGroups,
            docSort = withinGroupSort,
        )
    }
}

/**
 * Per-group reducer driving a separate [Collector] instance for each selected group during a
 * [SecondPassGroupingCollector] pass, matching Apache Lucene's
 * `org.apache.lucene.search.grouping.GroupReducer`.
 *
 * @param T Group key type.
 * @param C Concrete [Collector] type allocated per group.
 */
public abstract class GroupReducer<T, C : Collector> {
    private class GroupCollector<C : Collector>(
        val collector: C,
        var leafCollector: LeafCollector? = null,
    )

    private val groups: LinkedHashMap<T?, GroupCollector<C>> = LinkedHashMap()

    /** Registers the selected [groups] to reduce, creating one collector per group. */
    public open fun setGroups(groups: Collection<SearchGroup<T>>) {
        this.groups.clear()
        for (group in groups) {
            this.groups[group.groupValue] = GroupCollector(newCollector())
        }
    }

    /** Returns `true` if any per-group collector requires document scores. */
    public abstract fun needsScores(): Boolean

    /** Instantiates a fresh [C] collector for one group. */
    protected abstract fun newCollector(): C

    /** Returns the [C] collector assigned to [value]. */
    public fun getCollector(value: T?): C =
        groups[value]?.collector ?: throw NoSuchElementException("Unknown group value: $value")

    /** Returns `true` if [value] is among the groups registered via [setGroups]. */
    internal fun containsGroup(value: T?): Boolean = value in groups

    /** Forwards local document [doc] to the current [LeafCollector] for [value]. */
    public fun collect(value: T?, doc: Int) {
        val entry = groups[value] ?: throw NoSuchElementException("Unknown group value: $value")
        checkNotNull(entry.leafCollector) { "setNextReader must be called before collect" }.collect(doc)
    }

    /** Propagates [scorer] to every group's active [LeafCollector]. */
    public fun setScorer(scorer: Scorable) {
        for (entry in groups.values) {
            entry.leafCollector?.setScorer(scorer)
        }
    }

    /** Transitions all per-group collectors to segment [context]. */
    public fun setNextReader(context: LeafReaderContext) {
        for (entry in groups.values) {
            entry.leafCollector = entry.collector.getLeafCollector(context)
        }
    }
}

/**
 * Generic second-pass grouping [Collector] dispatching matching hits into a [GroupReducer] for the
 * pre-selected [groups], matching Apache Lucene's
 * `org.apache.lucene.search.grouping.SecondPassGroupingCollector`.
 */
public open class SecondPassGroupingCollector<T>(
    /** Selector determining each matching document's group key. */
    public val groupSelector: GroupSelector<T>,
    /** First-pass selected groups to collect. */
    public val groups: Collection<SearchGroup<T>>,
    /** Reducer collecting per-group results. */
    public val groupReducer: GroupReducer<T, *>,
) : SimpleCollector() {
    init {
        require(groups.isNotEmpty()) { "no groups to collect (groups is empty)" }
        groupReducer.setGroups(groups)
    }

    /** Total documents seen across all leaves. */
    public var totalHitCount: Int = 0
        protected set

    /** Total documents belonging to one of the selected [groups]. */
    public var totalGroupedHitCount: Int = 0
        protected set

    private var currentScorer: Scorable? = null
    private var leafResolver: ((Int) -> T?)? = null

    override fun scoreMode(): ScoreMode =
        if (groupReducer.needsScores() || groupSelector.selectorNeedsScores()) {
            ScoreMode.COMPLETE
        } else {
            ScoreMode.COMPLETE_NO_SCORES
        }

    override fun doSetNextReader(context: LeafReaderContext) {
        groupReducer.setNextReader(context)
        leafResolver = groupSelector.createLeafResolver(context) { currentScorer }
    }

    override fun setScorer(scorer: Scorable) {
        currentScorer = scorer
        groupReducer.setScorer(scorer)
    }

    override fun collect(doc: Int) {
        totalHitCount++
        val resolver = checkNotNull(leafResolver) { "doSetNextReader must be called before collect" }
        val groupValue = resolver(doc)
        if (!groupReducer.containsGroup(groupValue)) {
            return
        }
        totalGroupedHitCount++
        groupReducer.collect(groupValue, doc)
    }
}
