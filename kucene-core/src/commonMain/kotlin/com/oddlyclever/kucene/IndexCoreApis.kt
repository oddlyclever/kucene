package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.NamedSPILoader
import com.oddlyclever.kucene.store.NumericUtils
import com.oddlyclever.kucene.store.Version
import com.oddlyclever.kucene.store.index.DirectoryReader
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FilterDirectoryReader
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.MultiReader
import kotlin.jvm.JvmOverloads

/**
 * Per-segment metadata describing index creation version, minimum contributing version, sort
 * order, and block structure, matching Apache Lucene's `org.apache.lucene.index.LeafMetaData`.
 */
public data class LeafMetaData @JvmOverloads constructor(
    /** Major Lucene format version that originally created this index. */
    public val createdVersionMajor: Int,
    /** Earliest version that wrote any data into this segment, or `null` if unknown. */
    public val minVersion: Version?,
    /** Segment index sort order, or `null` if unsorted. */
    public val sort: Sort?,
    /** `true` if documents in this segment carry parent/child block markers. */
    public val hasBlocks: Boolean = false,
) {
    init {
        require(createdVersionMajor <= Version.LATEST.major) {
            "createdVersionMajor is in the future: $createdVersionMajor"
        }
        require(createdVersionMajor >= 6) {
            "createdVersionMajor must be >= 6 (got: $createdVersionMajor)"
        }
        if (createdVersionMajor >= 7) {
            requireNotNull(minVersion) { "minVersion must be set when createdVersionMajor >= 7" }
        }
    }
}

/**
 * Mutable per-field indexing state accumulated during token analysis for length-norm calculation,
 * matching Apache Lucene's `org.apache.lucene.index.FieldInvertState`.
 */
public class FieldInvertState @JvmOverloads constructor(
    private val indexCreatedVersionMajor: Int,
    private val name: String,
    private val indexOptions: IndexOptions,
    private var position: Int = 0,
    private var length: Int = 0,
    private var numOverlap: Int = 0,
    private var offset: Int = 0,
    private var maxTermFrequency: Int = 0,
    private var uniqueTermCount: Int = 0,
    private var lastStartOffset: Int = 0,
    private var lastPosition: Int = 0,
    private var attributeSource: AttributeSource? = null,
) {
    /** Resets all accumulated per-document counters for the next field value. */
    public fun reset() {
        position = 0
        length = 0
        numOverlap = 0
        offset = 0
        maxTermFrequency = 0
        uniqueTermCount = 0
        lastStartOffset = 0
        lastPosition = 0
    }

    /** Records a token occurrence during field inversion, updating length/overlap/position stats. */
    public fun recordToken(posIncrement: Int, startOffset: Int = offset, endOffset: Int = offset, termFreq: Int = 1) {
        if (posIncrement == 0) {
            numOverlap++
        } else {
            position += posIncrement
        }
        length++
        lastPosition = position
        lastStartOffset = startOffset
        if (endOffset > offset) offset = endOffset
        if (termFreq > maxTermFrequency) maxTermFrequency = termFreq
        uniqueTermCount++
    }

    /** Sets the backing [AttributeSource] for the current token stream. */
    public fun setAttributeSource(attributeSource: AttributeSource?) {
        this.attributeSource = attributeSource
    }

    /** Returns the last processed token position. */
    public fun getPosition(): Int = position

    /** Returns the total indexed token count for this field instance. */
    public fun getLength(): Int = length

    /** Explicitly overrides the accumulated token length. */
    public fun setLength(length: Int) {
        this.length = length
    }

    /** Sets the number of distinct terms, used for docs-only fields' norms. */
    public fun setUniqueTermCount(uniqueTermCount: Int) {
        this.uniqueTermCount = uniqueTermCount
    }

    /** Returns the count of tokens with zero position increment (`posIncr == 0`). */
    public fun getNumOverlap(): Int = numOverlap

    /** Explicitly overrides the overlap token count. */
    public fun setNumOverlap(numOverlap: Int) {
        this.numOverlap = numOverlap
    }

    /** Returns the maximum character end offset observed. */
    public fun getOffset(): Int = offset

    /** Returns the highest single-term frequency observed in this field value. */
    public fun getMaxTermFrequency(): Int = maxTermFrequency

    /** Returns the distinct term count observed in this field value. */
    public fun getUniqueTermCount(): Int = uniqueTermCount

    /** Returns the last token's start character offset. */
    public fun getLastStartOffset(): Int = lastStartOffset

    /** Returns the last token's position. */
    public fun getLastPosition(): Int = lastPosition

    /** Returns the associated [AttributeSource], or `null` if unset. */
    public fun getAttributeSource(): AttributeSource? = attributeSource

    /** Returns the indexed field name. */
    public fun getName(): String = name

    /** Returns the index creation major version. */
    public fun getIndexCreatedVersionMajor(): Int = indexCreatedVersionMajor

    /** Returns the [IndexOptions] configured for this field. */
    public fun getIndexOptions(): IndexOptions = indexOptions
}

/**
 * [FilterDirectoryReader] enforcing [queryTimeout] across every leaf reader's term, postings, and
 * point lookups, matching Apache Lucene's `org.apache.lucene.index.ExitableDirectoryReader`.
 */
public open class ExitableDirectoryReader(
    inReader: DirectoryReader,
    /** Timeout consulted during leaf term/postings/point iteration. */
    public val queryTimeout: QueryTimeout,
) : FilterDirectoryReader(inReader, ExitableSubReaderWrapper(queryTimeout)) {

    /** [FilterDirectoryReader.SubReaderWrapper] wrapping each leaf in an [ExitableLeafReader]. */
    public class ExitableSubReaderWrapper(
        private val queryTimeout: QueryTimeout,
    ) : SubReaderWrapper() {
        override fun wrap(reader: LeafReader): LeafReader =
            ExitableLeafReader(reader, queryTimeout)
    }

    override fun doOpenIfChanged(): DirectoryReader? {
        val reopened = openIfChanged(inReader) ?: return null
        return wrap(reopened, queryTimeout)
    }

    public companion object {
        /** Wraps [inReader] with [queryTimeout] enforcement across all segment leaves. */
        public fun wrap(inReader: DirectoryReader, queryTimeout: QueryTimeout): DirectoryReader =
            ExitableDirectoryReader(inReader, queryTimeout)
    }
}

/**
 * [ReferenceManager] managing safe reference counting and NRT reopening of [DirectoryReader]s,
 * matching Apache Lucene's `org.apache.lucene.index.ReaderManager`.
 */
public class ReaderManager(
    directoryReader: DirectoryReader,
) : ReferenceManager<DirectoryReader>(directoryReader) {
    private val refCounts: HashMap<DirectoryReader, Int> = hashMapOf(directoryReader to 1)

    override fun decRef(reference: DirectoryReader) {
        val currentCount = refCounts[reference] ?: return
        val nextCount = currentCount - 1
        if (nextCount <= 0) {
            refCounts.remove(reference)
            reference.close()
        } else {
            refCounts[reference] = nextCount
        }
    }

    override fun refreshIfNeeded(referenceToRefresh: DirectoryReader): DirectoryReader? {
        val refreshed = DirectoryReader.openIfChanged(referenceToRefresh) ?: return null
        refCounts[refreshed] = 1
        return refreshed
    }

    override fun tryIncRef(reference: DirectoryReader): Boolean {
        val count = refCounts[reference] ?: return false
        if (count <= 0) return false
        refCounts[reference] = count + 1
        return true
    }

    override fun getRefCount(reference: DirectoryReader): Int = refCounts[reference] ?: 0
}

/**
 * Segment-level index sorting strategy comparing pairs of document IDs during segment sorting and
 * merge checks, matching Apache Lucene's `org.apache.lucene.index.IndexSorter`.
 */
public interface IndexSorter {
    /** Compares two document IDs during sort permutation construction. */
    public fun interface DocComparator {
        /** Returns `< 0`, `0`, or `> 0` comparing [docID1] with [docID2]. */
        public fun compare(docID1: Int, docID2: Int): Int
    }

    /** Per-document comparable key packed as an ordered 64-bit signed value. */
    public fun interface ComparableProvider {
        /** Returns sortable long representation for [docID]. */
        public fun getAsComparableLong(docID: Int): Long
    }

    /** Creates a [DocComparator] comparing documents up to [maxDoc] within [reader]. */
    public fun getDocComparator(reader: LeafReader, maxDoc: Int): DocComparator

    /** Returns the [SortFieldProvider] name used to persist this sorter's configuration. */
    public fun getProviderName(): String

    /** Sorts documents using 32-bit integer numeric doc values. */
    public class IntSorter(
        private val providerName: String,
        private val missingValue: Int,
        private val reverse: Boolean,
        private val valuesProvider: (LeafReader) -> IntArray?,
    ) : IndexSorter {
        override fun getProviderName(): String = providerName

        override fun getDocComparator(reader: LeafReader, maxDoc: Int): DocComparator {
            val values = valuesProvider(reader)
            return DocComparator { docID1, docID2 ->
                val v1 = if (values != null && docID1 < values.size) values[docID1] else missingValue
                val v2 = if (values != null && docID2 < values.size) values[docID2] else missingValue
                val cmp = v1.compareTo(v2)
                if (reverse) -cmp else cmp
            }
        }
    }

    /** Sorts documents using 64-bit long numeric doc values. */
    public class LongSorter(
        private val providerName: String,
        private val missingValue: Long,
        private val reverse: Boolean,
        private val valuesProvider: (LeafReader) -> LongArray?,
    ) : IndexSorter {
        override fun getProviderName(): String = providerName

        override fun getDocComparator(reader: LeafReader, maxDoc: Int): DocComparator {
            val values = valuesProvider(reader)
            return DocComparator { docID1, docID2 ->
                val v1 = if (values != null && docID1 < values.size) values[docID1] else missingValue
                val v2 = if (values != null && docID2 < values.size) values[docID2] else missingValue
                val cmp = v1.compareTo(v2)
                if (reverse) -cmp else cmp
            }
        }
    }

    /** Sorts documents using 32-bit IEEE-754 float numeric doc values. */
    public class FloatSorter(
        private val providerName: String,
        private val missingValue: Float,
        private val reverse: Boolean,
        private val valuesProvider: (LeafReader) -> FloatArray?,
    ) : IndexSorter {
        override fun getProviderName(): String = providerName

        override fun getDocComparator(reader: LeafReader, maxDoc: Int): DocComparator {
            val values = valuesProvider(reader)
            return DocComparator { docID1, docID2 ->
                val v1 = if (values != null && docID1 < values.size) values[docID1] else missingValue
                val v2 = if (values != null && docID2 < values.size) values[docID2] else missingValue
                val cmp = v1.compareTo(v2)
                if (reverse) -cmp else cmp
            }
        }
    }

    /** Sorts documents using 64-bit IEEE-754 double numeric doc values. */
    public class DoubleSorter(
        private val providerName: String,
        private val missingValue: Double,
        private val reverse: Boolean,
        private val valuesProvider: (LeafReader) -> DoubleArray?,
    ) : IndexSorter {
        override fun getProviderName(): String = providerName

        override fun getDocComparator(reader: LeafReader, maxDoc: Int): DocComparator {
            val values = valuesProvider(reader)
            return DocComparator { docID1, docID2 ->
                val v1 = if (values != null && docID1 < values.size) values[docID1] else missingValue
                val v2 = if (values != null && docID2 < values.size) values[docID2] else missingValue
                val cmp = v1.compareTo(v2)
                if (reverse) -cmp else cmp
            }
        }
    }

    /** Sorts documents lexicographically using single-valued string doc values. */
    public class StringSorter(
        private val providerName: String,
        private val missingLast: Boolean,
        private val reverse: Boolean,
        private val valuesProvider: (LeafReader) -> Array<String?>?,
    ) : IndexSorter {
        override fun getProviderName(): String = providerName

        override fun getDocComparator(reader: LeafReader, maxDoc: Int): DocComparator {
            val values = valuesProvider(reader)
            return DocComparator { docID1, docID2 ->
                val s1 = if (values != null && docID1 < values.size) values[docID1] else null
                val s2 = if (values != null && docID2 < values.size) values[docID2] else null
                val cmp = when {
                    s1 == null && s2 == null -> 0
                    s1 == null -> if (missingLast) 1 else -1
                    s2 == null -> if (missingLast) -1 else 1
                    else -> s1.compareTo(s2)
                }
                if (reverse) -cmp else cmp
            }
        }
    }
}

/**
 * Codec SPI registry for serializing and deserializing [SortField] metadata in segment headers,
 * matching Apache Lucene's `org.apache.lucene.index.SortFieldProvider`.
 */
public abstract class SortFieldProvider protected constructor(
    private val name: String,
) : NamedSPILoader.NamedSPI {
    override fun getName(): String = name

    /** Deserializes a [SortField] instance from [input]. */
    public abstract fun readSortField(input: DataInput): SortField

    /** Serializes [sortField] to [output]. */
    public abstract fun writeSortField(sortField: SortField, output: DataOutput)

    private class DefaultSortFieldProvider : SortFieldProvider("SortField") {
        override fun readSortField(input: DataInput): SortField {
            val kind = input.readByte().toInt()
            val reverse = input.readByte().toInt() != 0
            return when (kind) {
                0 -> SortField.Score(reverse)
                1 -> SortField.Doc(reverse)
                2 -> SortField.Numeric(input.readString(), reverse, input.readLong())
                3 -> SortField.DoubleField(input.readString(), reverse, Double.fromBits(input.readLong()))
                4 -> SortField.StringField(input.readString(), reverse, input.readByte().toInt() != 0)
                5 -> SortField.Binary(input.readString(), reverse, input.readByte().toInt() != 0)
                6 -> {
                    val field = input.readString()
                    val type = NumericSortType.valueOf(input.readString())
                    val selector = SortedNumericSelector.valueOf(input.readString())
                    val hasMissing = input.readByte().toInt() != 0
                    val missing = if (hasMissing) Double.fromBits(input.readLong()) else null
                    SortField.SortedNumeric(field, type, reverse, selector, missing)
                }
                7 -> {
                    val field = input.readString()
                    val selector = SortedSetSelector.valueOf(input.readString())
                    val missingLast = input.readByte().toInt() != 0
                    SortField.SortedSet(field, reverse, selector, missingLast)
                }
                8 -> SortField.LatLonDistance(
                    input.readString(),
                    Double.fromBits(input.readLong()),
                    Double.fromBits(input.readLong()),
                    reverse,
                )
                9 -> SortField.XYDistance(
                    input.readString(),
                    Float.fromBits(input.readInt()),
                    Float.fromBits(input.readInt()),
                    reverse,
                )
                else -> throw IllegalArgumentException("Unsupported SortField serialization tag: $kind")
            }
        }

        override fun writeSortField(sortField: SortField, output: DataOutput) {
            val sf = if (sortField is NonPruningSortField) sortField.delegate else sortField
            when (sf) {
                is SortField.Score -> {
                    output.writeByte(0)
                    output.writeByte(if (sf.reverse) 1 else 0)
                }
                is SortField.Doc -> {
                    output.writeByte(1)
                    output.writeByte(if (sf.reverse) 1 else 0)
                }
                is SortField.Numeric -> {
                    output.writeByte(2)
                    output.writeByte(if (sf.reverse) 1 else 0)
                    output.writeString(sf.field)
                    output.writeLong(sf.missingValue)
                }
                is SortField.DoubleField -> {
                    output.writeByte(3)
                    output.writeByte(if (sf.reverse) 1 else 0)
                    output.writeString(sf.field)
                    output.writeLong(sf.missingValue.toRawBits())
                }
                is SortField.StringField -> {
                    output.writeByte(4)
                    output.writeByte(if (sf.reverse) 1 else 0)
                    output.writeString(sf.field)
                    output.writeByte(if (sf.missingLast) 1 else 0)
                }
                is SortField.Binary -> {
                    output.writeByte(5)
                    output.writeByte(if (sf.reverse) 1 else 0)
                    output.writeString(sf.field)
                    output.writeByte(if (sf.missingLast) 1 else 0)
                }
                is SortField.SortedNumeric -> {
                    output.writeByte(6)
                    output.writeByte(if (sf.reverse) 1 else 0)
                    output.writeString(sf.field)
                    output.writeString(sf.type.name)
                    output.writeString(sf.selector.name)
                    if (sf.missingValue != null) {
                        output.writeByte(1)
                        output.writeLong(sf.missingValue.toRawBits())
                    } else {
                        output.writeByte(0)
                    }
                }
                is SortField.SortedSet -> {
                    output.writeByte(7)
                    output.writeByte(if (sf.reverse) 1 else 0)
                    output.writeString(sf.field)
                    output.writeString(sf.selector.name)
                    output.writeByte(if (sf.missingLast) 1 else 0)
                }
                is SortField.LatLonDistance -> {
                    output.writeByte(8)
                    output.writeByte(if (sf.reverse) 1 else 0)
                    output.writeString(sf.field)
                    output.writeLong(sf.latitude.toRawBits())
                    output.writeLong(sf.longitude.toRawBits())
                }
                is SortField.XYDistance -> {
                    output.writeByte(9)
                    output.writeByte(if (sf.reverse) 1 else 0)
                    output.writeString(sf.field)
                    output.writeInt(sf.x.toRawBits())
                    output.writeInt(sf.y.toRawBits())
                }
                else -> throw IllegalArgumentException(
                    "SortField ${sf::class.simpleName} does not support default SortFieldProvider serialization",
                )
            }
        }
    }

    public companion object {
        private val loader: NamedSPILoader<SortFieldProvider> = NamedSPILoader(
            listOf(DefaultSortFieldProvider()),
        )

        /** Looks up a registered [SortFieldProvider] by [name]. */
        public fun forName(name: String): SortFieldProvider = loader.lookup(name)

        /** Returns the set of all registered [SortFieldProvider] names. */
        public fun availableSortFieldProviders(): Set<String> = loader.availableServices()

        /** Registers an additional [SortFieldProvider] in the global SPI loader. */
        public fun register(provider: SortFieldProvider) {
            loader.register(provider)
        }

        /** Writes [sortField] to [output] using the default `"SortField"` provider. */
        public fun write(sortField: SortField, output: DataOutput) {
            val providerName = when (sortField) {
                is SortField.SortedNumeric -> "SortField"
                is SortField.SortedSet -> "SortField"
                else -> "SortField"
            }
            forName(providerName).writeSortField(sortField, output)
        }
    }
}

/**
 * Reorders leaf segments within an [IndexReader] according to an index sort criterion, matching
 * Apache Lucene's `org.apache.lucene.index.SegmentOrder`.
 */
public abstract class SegmentOrder {
    /** Returns a reordered view of [reader] matching this segment ordering rule. */
    public abstract fun reorder(reader: IndexReader): IndexReader

    public companion object {
        /** Creates a [SegmentOrder] derived from the primary field of [sort]. */
        public fun fromSort(sort: Sort): SegmentOrder = SortSegmentOrder(sort)
    }

    private class SortSegmentOrder(
        private val sort: Sort,
    ) : SegmentOrder() {
        override fun reorder(reader: IndexReader): IndexReader {
            val leaves = reader.leaves()
            if (leaves.size <= 1 || sort.fields.isEmpty()) return reader
            val primary = sort.fields.first()
            val keyed = leaves.mapIndexed { idx, ctx ->
                val leaf = ctx.reader
                val key: Comparable<Any>? = when (primary) {
                    is SortField.Numeric -> {
                        val ndv = leaf.numericDocValues(primary.field)
                        if (ndv != null && ndv.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
                            @Suppress("UNCHECKED_CAST")
                            ndv.longValue() as Comparable<Any>
                        } else {
                            @Suppress("UNCHECKED_CAST")
                            primary.missingValue as Comparable<Any>
                        }
                    }
                    is SortField.StringField -> {
                        val sdv = leaf.sortedDocValues(primary.field)
                        if (sdv != null && sdv.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
                            @Suppress("UNCHECKED_CAST")
                            sdv.stringValue() as Comparable<Any>
                        } else {
                            null
                        }
                    }
                    else -> {
                        @Suppress("UNCHECKED_CAST")
                        idx as Comparable<Any>
                    }
                }
                IndexedLeaf(leaf, idx, key)
            }
            val ordered = keyed.sortedWith { a, b ->
                val cmp = when {
                    a.key == null && b.key == null -> a.index.compareTo(b.index)
                    a.key == null -> if (primary is SortField.StringField && primary.missingLast) 1 else -1
                    b.key == null -> if (primary is SortField.StringField && primary.missingLast) -1 else 1
                    else -> a.key.compareTo(b.key)
                }
                if (primary.reverse) -cmp else cmp
            }
            val wrappedSubs = ordered.map { entry ->
                object : IndexReader() {
                    private val single = listOf(com.oddlyclever.kucene.store.index.LeafReaderContext(entry.leaf, 0, 0))
                    override val maxDoc: Int get() = entry.leaf.maxDoc
                    override val numDocs: Int get() = entry.leaf.numDocs
                    override fun leaves(): List<com.oddlyclever.kucene.store.index.LeafReaderContext> = single
                    override fun doClose(): Unit = entry.leaf.close()
                }
            }
            return MultiReader(wrappedSubs, closeSubReaders = false)
        }

        private class IndexedLeaf(
            val leaf: LeafReader,
            val index: Int,
            val key: Comparable<Any>?,
        )
    }
}
