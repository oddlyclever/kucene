package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValues
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues

/**
 * Defines how matching documents should be ordered on a single sort criterion.
 */
public sealed interface SortField {
    /** Whether higher values or lower values come first (`true` for descending / reversed order). */
    public val reverse: Boolean

    /** Returns a rewritten [SortField] specialized for [searcher], matching Lucene's `SortField.rewrite`. */
    public fun rewrite(searcher: IndexSearcher): SortField = this

    /** Orders documents by descending relevance score (or ascending when [reverse] is `true`). */
    public data class Score(override val reverse: Boolean = false) : SortField

    /** Orders documents by ascending document ID (or descending when [reverse] is `true`). */
    public data class Doc(override val reverse: Boolean = false) : SortField

    /**
     * Orders documents by a 64-bit integer doc-values field ([NumericDocValuesField] or Lucene `NumericDocValues`).
     *
     * @property field Field name holding numeric doc values.
     * @property reverse When `true`, larger numbers come first.
     * @property missingValue Value substituted when a document has no value in [field].
     */
    public data class Numeric(
        public val field: String,
        override val reverse: Boolean = false,
        public val missingValue: Long = 0L,
    ) : SortField

    /**
     * Orders documents by a 64-bit IEEE-754 floating-point doc-values field ([DoubleDocValuesField] or
     * Lucene `DoubleDocValuesField`, whose raw bits are stored in numeric doc values).
     *
     * @property field Field name holding double-encoded numeric doc values.
     * @property reverse When `true`, larger numbers come first.
     * @property missingValue Value substituted when a document has no value in [field].
     */
    public data class DoubleField(
        public val field: String,
        override val reverse: Boolean = false,
        public val missingValue: Double = 0.0,
    ) : SortField

    /**
     * Orders documents by distance from a point, nearest first, using a [LatLonDocValuesField] in [field],
     * like Lucene's `LatLonDocValuesField.newDistanceSort`. Distances are Lucene's haversine sort keys;
     * documents without a value sort last (infinitely far). Only the document's first value is used.
     */
    public data class LatLonDistance(
        public val field: String,
        public val latitude: Double,
        public val longitude: Double,
        override val reverse: Boolean = false,
    ) : SortField {
        init {
            GeoEncoding.checkLatitude(latitude)
            GeoEncoding.checkLongitude(longitude)
        }
    }

    /**
     * Orders documents lexicographically (UTF-8 unsigned byte order) by a single-value string
     * doc-values field ([SortedDocValuesField]).
     *
     * @property field Field name holding sorted doc values.
     * @property reverse When `true`, lexicographically greater values come first.
     * @property missingLast When `true` (and not reversed, or reversed depending on tie-break),
     * documents missing [field] sort after populated documents; otherwise they sort first (Lucene default).
     */
    public data class StringField(
        public val field: String,
        override val reverse: Boolean = false,
        public val missingLast: Boolean = false,
    ) : SortField

    /**
     * Orders documents lexicographically (unsigned byte order) by a single-value
     * [BinaryDocValuesField] (`BinaryDocValues`) in [field], matching Apache Lucene's
     * `BinarySortField`.
     *
     * @property field Field name holding binary doc values.
     * @property reverse When `true`, lexicographically greater byte sequences come first.
     * @property missingLast When `true`, documents missing [field] sort after populated documents;
     * otherwise they sort first (Lucene default).
     */
    public data class Binary(
        public val field: String,
        override val reverse: Boolean = false,
        public val missingLast: Boolean = false,
    ) : SortField

    /**
     * Orders documents by cartesian distance from `(x, y)`, nearest first, using an `XYDocValuesField` (sorted
     * numeric doc values packed as [XYEncoding] describes) in [field], like Lucene's
     * `XYDocValuesField.newDistanceSort`: a document's nearest value counts, and documents without one sort last.
     */
    public data class XYDistance(
        public val field: String,
        public val x: Float,
        public val y: Float,
        override val reverse: Boolean = false,
    ) : SortField

    /**
     * Orders documents by a [DoubleValuesSource]'s value, ascending unless [reverse], like Lucene's
     * `DoubleValuesSource.getSortField`; documents without a value sort as [missingValue]. The source may use
     * [DoubleValuesSource.Scores]. An expression's [Expression.getSortField] returns one of these.
     */
    public data class Values(
        public val source: DoubleValuesSource,
        override val reverse: Boolean = false,
        public val missingValue: Double = 0.0,
    ) : SortField

    /**
     * Orders documents by one value of a multi-valued numeric doc-values field, like Lucene's
     * `SortedNumericSortField`: [selector] picks the smallest or largest of a document's values, read as
     * [type] (`Double` and `Float` values are stored in Lucene's sortable-bits form, as `DoubleField` and
     * `FloatField` index them). Documents without a value sort as [missingValue], `0` by default.
     */
    public data class SortedNumeric(
        public val field: String,
        public val type: NumericSortType = NumericSortType.Long,
        override val reverse: Boolean = false,
        public val selector: SortedNumericSelector = SortedNumericSelector.Min,
        public val missingValue: Double? = null,
    ) : SortField

    /**
     * Orders documents by one value of a multi-valued string doc-values field, like Lucene's
     * `SortedSetSortField`: [selector] picks the document's smallest, largest or middle value in UTF-8 byte
     * order. Documents without a value sort first, or last with [missingLast]; [reverse] flips both.
     */
    /**
     * Orders documents by a key computed from their sorted-numeric (or numeric) doc values in [field],
     * ascending unless [reverse]: [key] receives a document's values in ascending order, and documents
     * without values sort as [missingValue]. An extension hook for modules outside kucene-core (distance
     * sorts over encoded points, say), since [SortField] is sealed. [description] names the sort.
     */
    public class DocValuesKey(
        public val field: String,
        public val description: String,
        override val reverse: Boolean = false,
        public val missingValue: Double = Double.POSITIVE_INFINITY,
        public val key: (values: LongArray) -> Double,
    ) : SortField {
        override fun toString(): String = "DocValuesKey($field, $description${if (reverse) ", reverse" else ""})"
    }

    /**
     * Orders parent documents of a block index by their children's values in [field], like Lucene's
     * `ToParentBlockJoinSortField`. Each parent ([parentsFilter]) takes the smallest of its children's values
     * ([childFilter] children, each child's own smallest value), or the largest with [reverseChildren]; parents
     * then sort by that value, descending with [reverse]. A parent whose children have no value sorts as
     * [parentMissingValue] (`0` for numeric types) or, for [BlockJoinSortType.String], first or last per
     * [missingLast]. When [childMissingValue] is set, a numeric block with any document lacking a value also
     * considers it. String blocks always do, as Lucene's do: a document without a value counts as sorting
     * first, or last with [childMissingLast], so with the default a parent with any such block member sorts
     * as missing unless [reverseChildren]. Float and double values are read in Lucene's sortable-bits form.
     */
    public data class ToParentBlockJoin(
        public val field: String,
        public val type: BlockJoinSortType,
        public val parentsFilter: Query,
        public val childFilter: Query,
        override val reverse: Boolean = false,
        public val reverseChildren: Boolean = reverse,
        public val parentMissingValue: Double? = null,
        public val childMissingValue: Double? = null,
        public val missingLast: Boolean = false,
        public val childMissingLast: Boolean = false,
    ) : SortField

    public data class SortedSet(
        public val field: String,
        override val reverse: Boolean = false,
        public val selector: SortedSetSelector = SortedSetSelector.Min,
        public val missingLast: Boolean = false,
    ) : SortField

    /**
     * Sorts documents using a custom [FieldComparatorSource], matching Apache Lucene's
     * `SortField(String, FieldComparatorSource, boolean)`.
     */
    public data class Custom(
        public val field: String,
        public val comparatorSource: FieldComparatorSource,
        override val reverse: Boolean = false,
    ) : SortField

    public companion object {
        /**
         * Wraps [sortField] to disable search-time competitive iterator pruning, matching Apache
         * Lucene's `SortField.withoutPruning`. If [sortField] is already non-pruning, it is
         * returned unchanged.
         */
        public fun withoutPruning(sortField: SortField): SortField =
            if (sortField is NonPruningSortField) sortField else NonPruningSortField(sortField)
    }
}

/**
 * Search-time [SortField] wrapper disabling competitive iterator pruning while preserving the
 * sorting semantics of [delegate], matching Apache Lucene's `NonPruningSortField`.
 */
public class NonPruningSortField internal constructor(
    /** Wrapped [SortField] whose comparator and sorting order remain active. */
    public val delegate: SortField,
) : SortField {
    override val reverse: Boolean
        get() = delegate.reverse

    override fun equals(other: Any?): Boolean =
        this === other || (other is NonPruningSortField && delegate == other.delegate)

    override fun hashCode(): Int = 31 * delegate.hashCode() + 1

    override fun toString(): String = "$delegate(no pruning)"
}

/**
 * Controls competitive document skipping during sorted top-hit collection, matching Apache
 * Lucene's `org.apache.lucene.search.Pruning`.
 */
public enum class Pruning {
    /** No competitive skipping is performed. */
    NONE,

    /** Documents strictly less competitive than the bottom hit may be skipped. */
    GREATER_THAN,

    /** Documents less competitive than or equal to the bottom hit may be skipped. */
    GREATER_THAN_OR_EQUAL,
}

/**
 * Per-segment companion to [FieldComparator] extracting and comparing sort keys for segment-local
 * documents, matching Apache Lucene's `org.apache.lucene.search.LeafFieldComparator`.
 */
public interface LeafFieldComparator {
    /** Records queue slot [slot] as the current least-competitive hit. */
    public fun setBottom(slot: Int)

    /** Compares segment-local document [doc] against the current bottom slot. */
    public fun compareBottom(doc: Int): Int

    /** Compares segment-local document [doc] against the `after` cursor top value. */
    public fun compareTop(doc: Int): Int

    /** Copies the sort value of segment-local document [doc] into [slot]. */
    public fun copy(slot: Int, doc: Int)

    /** Sets the [scorer] providing scores for subsequent document comparisons and copies. */
    public fun setScorer(scorer: Scorable)

    /** Returns an optional iterator of competitive documents, or `null` when skipping is disabled. */
    public fun competitiveIterator(): DocIdSetIterator? = null

    /** Invoked once enough total hits have been seen that competitive skipping may engage. */
    public fun setHitsThresholdReached() {}

    /** Disables competitive iterator skipping for this leaf comparator. */
    public fun disableSkipping() {}
}

/**
 * Stateful top-N sort comparator storing extracted sort values in fixed queue slots and spawning
 * per-segment [LeafFieldComparator]s, matching Apache Lucene's
 * `org.apache.lucene.search.FieldComparator`.
 */
public abstract class FieldComparator<T> {
    /** Compares values currently stored at queue [slot1] and [slot2]. */
    public abstract fun compare(slot1: Int, slot2: Int): Int

    /** Sets the pagination cursor [value] used by [LeafFieldComparator.compareTop]. */
    public abstract fun setTopValue(value: T)

    /** Returns the extracted sort value stored at queue [slot]. */
    public abstract fun value(slot: Int): T

    /** Creates or binds a [LeafFieldComparator] for segment [context]. */
    public abstract fun getLeafComparator(context: LeafReaderContext): LeafFieldComparator

    /** Compares two extracted sort values [first] and [second] (`null`-safe, ascending). */
    public open fun compareValues(first: T, second: T): Int {
        if (first == null) return if (second == null) 0 else -1
        if (second == null) return 1
        @Suppress("UNCHECKED_CAST")
        return (first as Comparable<Any>).compareTo(second)
    }

    /** Marks this comparator as the sole sort field so optimizations may apply. */
    public open fun setSingleSort() {}

    /** Disables competitive skipping on this comparator. */
    public open fun disableSkipping() {}
}

/**
 * Convenience [FieldComparator] base class implementing [LeafFieldComparator] directly via
 * [doSetNextReader], matching Apache Lucene's `org.apache.lucene.search.SimpleFieldComparator`.
 */
public abstract class SimpleFieldComparator<T> : FieldComparator<T>(), LeafFieldComparator {
    /** Prepares internal leaf state before comparing or copying documents from [context]. */
    protected abstract fun doSetNextReader(context: LeafReaderContext)

    final override fun getLeafComparator(context: LeafReaderContext): LeafFieldComparator {
        doSetNextReader(context)
        return this
    }

    override fun setScorer(scorer: Scorable) {}

    override fun disableSkipping() {}
}

/**
 * Factory creating [FieldComparator] instances for custom [SortField.Custom] sorting, matching
 * Apache Lucene's `org.apache.lucene.search.FieldComparatorSource`.
 */
public abstract class FieldComparatorSource {
    /** Creates a [FieldComparator] for [fieldname] sized for [numHits] queue slots. */
    public abstract fun newComparator(
        fieldname: String,
        numHits: Int,
        enableSkipping: Pruning,
        reversed: Boolean,
    ): FieldComparator<*>
}

internal fun SortField.unwrapPruning(): SortField {
    var cur = this
    while (cur is NonPruningSortField) {
        cur = cur.delegate
    }
    return cur
}

/** The value type of a [SortField.ToParentBlockJoin], like the `SortField.Type`s Lucene's `ToParentBlockJoinSortField` accepts. */
public enum class BlockJoinSortType {
    /** Strings, from sorted-set doc values. */
    String,

    /** 64-bit integers. */
    Long,

    /** 32-bit integers. */
    Int,

    /** Doubles in sortable-long form. */
    Double,

    /** Floats in sortable-int form. */
    Float,
}

/** How a [SortField.SortedNumeric] reads its values, like Lucene's `SortField.Type` numeric types. */
public enum class NumericSortType {
    /** 64-bit integers. */
    Long,

    /** 32-bit integers. */
    Int,

    /** Doubles in sortable-long form. */
    Double,

    /** Floats in sortable-int form. */
    Float,
}

/**
 * Alias for [SortField.ToParentBlockJoin], matching Apache Lucene's
 * `org.apache.lucene.search.join.ToParentBlockJoinSortField`.
 */
public typealias ToParentBlockJoinSortField = SortField.ToParentBlockJoin

/** Which value of a multi-valued numeric field sorts a document, like Lucene's `SortedNumericSelector.Type`. */
public enum class SortedNumericSelector {
    /** The smallest value. */
    Min,

    /** The largest value. */
    Max,
    ;

    public companion object {
        /**
         * Wraps [sortedNumeric] as a single-valued [NumericDocValues] selecting [selector] (`Min`
         * or `Max`) per document, matching Lucene's `SortedNumericSelector.wrap`.
         */
        public fun wrap(
            sortedNumeric: SortedNumericDocValues,
            selector: SortedNumericSelector,
        ): NumericDocValues {
            DocValues.unwrapSingleton(sortedNumeric)?.let { return it }
            return object : NumericDocValues() {
                override fun docID(): Int = sortedNumeric.docID()
                override fun nextDoc(): Int = sortedNumeric.nextDoc()
                override fun advance(target: Int): Int = sortedNumeric.advance(target)
                override fun advanceExact(target: Int): Boolean = sortedNumeric.advanceExact(target)
                override fun cost(): Long = sortedNumeric.cost()
                override fun longValue(): Long {
                    val vals = sortedNumeric.longValues()
                    return when (selector) {
                        Min -> vals[0]
                        Max -> vals[vals.lastIndex]
                    }
                }
            }
        }
    }
}

/** Which value of a multi-valued string field sorts a document, like Lucene's `SortedSetSelector.Type`. */
public enum class SortedSetSelector {
    /** The smallest value. */
    Min,

    /** The largest value. */
    Max,

    /** The middle value, the lower of the two middle values for an even count. */
    MiddleMin,

    /** The middle value, the upper of the two middle values for an even count. */
    MiddleMax,
    ;

    public companion object {
        /**
         * Wraps [sortedSet] as a single-valued [SortedDocValues] selecting [selector] (`Min`, `Max`,
         * `MiddleMin`, or `MiddleMax`) per document, matching Lucene's `SortedSetSelector.wrap`.
         */
        public fun wrap(
            sortedSet: SortedSetDocValues,
            selector: SortedSetSelector,
        ): SortedDocValues {
            DocValues.unwrapSingleton(sortedSet)?.let { return it }
            return object : SortedDocValues() {
                override fun docID(): Int = sortedSet.docID()
                override fun nextDoc(): Int = sortedSet.nextDoc()
                override fun advance(target: Int): Int = sortedSet.advance(target)
                override fun advanceExact(target: Int): Boolean = sortedSet.advanceExact(target)
                override fun cost(): Long = sortedSet.cost()
                // Lucene's SortedSetSelector picks one of the document's ascending ordinals.
                override fun ordValue(): Int {
                    val n = sortedSet.docValueCount()
                    val pick = when (selector) {
                        Min -> 0
                        Max -> n - 1
                        MiddleMin -> (n - 1) ushr 1
                        MiddleMax -> n ushr 1
                    }
                    var ord = sortedSet.nextOrd()
                    repeat(pick) { ord = sortedSet.nextOrd() }
                    return ord.toInt()
                }

                override fun lookupOrd(ord: Int): ByteArray = sortedSet.lookupOrd(ord.toLong())

                override fun getValueCount(): Int = sortedSet.getValueCount().toInt()
            }
        }
    }
}

/**
 * Ordered list of [SortField] criteria applied to search results, matching Lucene's `Sort`.
 */
public data class Sort(public val fields: List<SortField>) {
    /** The sort fields, like Lucene's `Sort.getSort`. */
    public fun getSort(): List<SortField> = fields

    /** Whether any field sorts by score, like Lucene's `Sort.needsScores`. */
    public fun needsScores(): Boolean = fields.any { it.unwrapPruning() is SortField.Score }

    /** Rewrites all sort fields for [searcher], returning `this` if unchanged, matching Lucene's `Sort.rewrite`. */
    public fun rewrite(searcher: IndexSearcher): Sort {
        var changed = false
        val rewritten = ArrayList<SortField>(fields.size)
        for (sf in fields) {
            val r = sf.rewrite(searcher)
            if (r !== sf) changed = true
            rewritten.add(r)
        }
        return if (changed) Sort(rewritten) else this
    }

    init {
        require(fields.isNotEmpty()) { "Sort requires at least one SortField" }
    }

    public companion object {
        /** Default relevance sort: descending score, tie-breaking by ascending document ID. */
        public val RELEVANCE: Sort = Sort(listOf(SortField.Score()))

        /** Document insertion order sort: ascending document ID. */
        public val INDEXORDER: Sort = Sort(listOf(SortField.Doc()))

        /** Convenience factory for building a [Sort] from vararg [SortField]s. */
        public fun of(vararg fields: SortField): Sort = Sort(fields.toList())

        /**
         * Returns the primary [SortField] recorded in [metaData], or `null` if unsorted, matching
         * Lucene's `Sort.getPrimarySortField`.
         */
        public fun getPrimarySortField(metaData: LeafMetaData): SortField? =
            metaData.sort?.fields?.firstOrNull()

        /**
         * Returns the primary index-sort field for [reader], or `null` when unavailable on a
         * standalone [LeafReader] without [LeafMetaData], matching Lucene's `Sort.getPrimarySortField`.
         */
        public fun getPrimarySortField(@Suppress("UNUSED_PARAMETER") reader: LeafReader): SortField? = null
    }
}
