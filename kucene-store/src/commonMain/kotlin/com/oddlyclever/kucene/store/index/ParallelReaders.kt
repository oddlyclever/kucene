package com.oddlyclever.kucene.store.index

/**
 * Utility helpers for mapping global document IDs to leaf segments, matching Apache Lucene's
 * `org.apache.lucene.index.ReaderUtil`.
 */
public object ReaderUtil {
    /**
     * Global [docIds], in any order, split by the leaf owning each: per leaf, its global doc IDs ascending,
     * and each one's position in [docIds], like Lucene's `ReaderUtil.partitionByLeaf`.
     */
    public fun partitionByLeaf(docIds: IntArray, leaves: List<LeafReaderContext>): PartitionedHits {
        val packed = LongArray(docIds.size) { (docIds[it].toLong() shl 32) or (it.toLong() and 0xFFFFFFFFL) }
        packed.sort()
        val byLeafDocs = Array(leaves.size) { IntArray(0) }
        val byLeafOrds = Array(leaves.size) { IntArray(0) }
        var from = 0
        for ((leafIdx, leaf) in leaves.withIndex()) {
            if (from >= packed.size) break
            val end = (leaf.docBase + leaf.reader.maxDoc).toLong() shl 32
            if (packed[from] >= end) continue
            var lo = from
            var hi = packed.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (packed[mid] < end) lo = mid + 1 else hi = mid
            }
            val to = lo
            byLeafDocs[leafIdx] = IntArray(to - from) { (packed[from + it] ushr 32).toInt() }
            byLeafOrds[leafIdx] = IntArray(to - from) { packed[from + it].toInt() }
            from = to
        }
        return PartitionedHits(byLeafDocs, byLeafOrds)
    }

    /** The result of [partitionByLeaf], like Lucene's `ReaderUtil.PartitionedHits`. */
    public class PartitionedHits(
        /** Per leaf, the global doc IDs it owns, ascending. */
        public val docIdsByLeaf: Array<IntArray>,
        /** Per leaf, the position in the input array of each entry of [docIdsByLeaf]. */
        public val ordinalsByLeaf: Array<IntArray>,
    )

    /**
     * Returns the index of the sub-reader owning document [n] given sorted segment start bases
     * [docStarts], scanning to the last match when empty segments share the same start offset.
     */
    public fun subIndex(n: Int, docStarts: IntArray): Int {
        val size = docStarts.size
        var lo = 0
        var hi = size - 1
        while (hi >= lo) {
            var mid = (lo + hi) ushr 1
            val midValue = docStarts[mid]
            if (n < midValue) {
                hi = mid - 1
            } else if (n > midValue) {
                lo = mid + 1
            } else {
                while (mid + 1 < size && docStarts[mid + 1] == midValue) {
                    mid++
                }
                return mid
            }
        }
        return hi
    }

    /**
     * Returns the index of the leaf in [leaves] owning global document [n], scanning to the last
     * match when empty segments share the same `docBase`.
     */
    public fun subIndex(n: Int, leaves: List<LeafReaderContext>): Int {
        val size = leaves.size
        var lo = 0
        var hi = size - 1
        while (hi >= lo) {
            var mid = (lo + hi) ushr 1
            val midValue = leaves[mid].docBase
            if (n < midValue) {
                hi = mid - 1
            } else if (n > midValue) {
                lo = mid + 1
            } else {
                while (mid + 1 < size && leaves[mid + 1].docBase == midValue) {
                    mid++
                }
                return mid
            }
        }
        return hi
    }
}

/**
 * Composite [Bits] concatenating per-leaf bitsets across a multi-segment [IndexReader], matching
 * Apache Lucene's `org.apache.lucene.index.MultiBits`.
 */
public class MultiBits private constructor(
    private val subs: Array<Bits?>,
    private val starts: IntArray,
    private val defaultValue: Boolean,
) : Bits {
    override val length: Int
        get() = if (starts.isEmpty()) 0 else starts[starts.lastIndex]

    override fun get(index: Int): Boolean {
        val reader = ReaderUtil.subIndex(index, starts)
        val bits = subs[reader] ?: return defaultValue
        return bits.get(index - starts[reader])
    }

    public companion object {
        /**
         * Returns a unified [Bits] view over live documents in [reader], or `null` when no leaf in
         * [reader] has deletions.
         */
        public fun getLiveDocs(reader: IndexReader): Bits? {
            val leaves = reader.leaves()
            if (leaves.none { it.reader.liveDocs != null }) return null
            if (leaves.size == 1) return leaves[0].reader.liveDocs
            val size = leaves.size
            val subs = arrayOfNulls<Bits>(size)
            val starts = IntArray(size + 1)
            for (i in 0 until size) {
                val ctx = leaves[i]
                subs[i] = ctx.reader.liveDocs
                starts[i] = ctx.docBase
            }
            starts[size] = reader.maxDoc
            return MultiBits(subs, starts, defaultValue = true)
        }
    }
}

private fun <T> identityDistinct(items: List<T>): List<T> {
    val out = ArrayList<T>(items.size)
    for (item in items) {
        if (out.none { it === item }) out.add(item)
    }
    return out
}

/**
 * [LeafReader] combining multiple document-aligned [LeafReader]s (typically holding disjoint field
 * subsets) into one unified leaf view with first-reader precedence for overlapping fields, matching
 * Apache Lucene's `org.apache.lucene.index.ParallelLeafReader`.
 */
public class ParallelLeafReader(
    private val closeSubReaders: Boolean,
    readers: List<LeafReader>,
    storedFieldsReaders: List<LeafReader>,
) : LeafReader() {
    /** Creates a [ParallelLeafReader] that auto-closes [readers] when closed. */
    public constructor(vararg readers: LeafReader) : this(true, readers.toList(), readers.toList())

    /** Creates a [ParallelLeafReader] over [readers] with explicit [closeSubReaders] ownership. */
    public constructor(closeSubReaders: Boolean, vararg readers: LeafReader) : this(
        closeSubReaders,
        readers.toList(),
        readers.toList(),
    )

    private val parallelReaders: List<LeafReader> = readers.toList()
    private val storedReaders: List<LeafReader> = storedFieldsReaders.toList()
    private val uniqueReaders: List<LeafReader> = identityDistinct(parallelReaders + storedReaders)

    override val maxDoc: Int
    override val numDocs: Int
    override val liveDocs: Bits?
    override val fieldInfos: FieldInfos
    override val primaryNumericIndexSort: PrimaryNumericIndexSort?
    override val hasBlocks: Boolean

    private val fieldToReader: LinkedHashMap<String, LeafReader> = LinkedHashMap()

    init {
        if (parallelReaders.isEmpty() && storedReaders.isNotEmpty()) {
            throw IllegalArgumentException(
                "There must be at least one main reader if storedFieldsReaders are used.",
            )
        }
        if (parallelReaders.isNotEmpty()) {
            val first = parallelReaders[0]
            maxDoc = first.maxDoc
            numDocs = first.numDocs
            liveDocs = first.liveDocs
        } else {
            maxDoc = 0
            numDocs = 0
            liveDocs = null
        }

        for (reader in uniqueReaders) {
            if (reader.maxDoc != maxDoc) {
                throw IllegalArgumentException(
                    "All readers must have same maxDoc: $maxDoc != ${reader.maxDoc}",
                )
            }
        }

        val mergedInfos = ArrayList<FieldInfo>()
        var nextFieldNum = 0
        var detectedSort: PrimaryNumericIndexSort? = null
        var anyBlocks = false

        for (reader in parallelReaders) {
            val leafSort = reader.primaryNumericIndexSort
            if (detectedSort == null) {
                detectedSort = leafSort
            } else if (leafSort != null && detectedSort != leafSort) {
                throw IllegalArgumentException(
                    "Cannot combine LeafReaders with different primaryNumericIndexSort: $detectedSort and $leafSort",
                )
            }
            if (reader.hasBlocks) anyBlocks = true
            for (fi in reader.fieldInfos) {
                if (fi.name !in fieldToReader) {
                    fieldToReader[fi.name] = reader
                    mergedInfos.add(fi.copy(number = nextFieldNum++))
                }
            }
        }

        fieldInfos = FieldInfos(mergedInfos)
        primaryNumericIndexSort = detectedSort
        hasBlocks = anyBlocks
    }

    override fun terms(field: String): Terms? = fieldToReader[field]?.terms(field)

    override fun norms(field: String): NumericDocValues? = fieldToReader[field]?.norms(field)

    override fun storedFields(): StoredFields {
        val readersStored = storedReaders.map { it.storedFields() }
        return object : StoredFields {
            override fun document(docId: Int): StoredDocument {
                if (readersStored.isEmpty()) return StoredDocument()
                val entries = ArrayList<StoredFieldEntry>()
                for (sf in readersStored) {
                    entries.addAll(sf.document(docId).fields)
                }
                return StoredDocument(entries)
            }
        }
    }

    override fun floatVectorValues(field: String): FloatVectorValues? =
        fieldToReader[field]?.floatVectorValues(field)

    override fun byteVectorValues(field: String): ByteVectorValues? =
        fieldToReader[field]?.byteVectorValues(field)

    override fun float16VectorValues(field: String): Float16VectorValues? =
        fieldToReader[field]?.float16VectorValues(field)

    override fun numericDocValues(field: String): NumericDocValues? =
        fieldToReader[field]?.numericDocValues(field)

    override fun binaryDocValues(field: String): BinaryDocValues? =
        fieldToReader[field]?.binaryDocValues(field)

    override fun sortedDocValues(field: String): SortedDocValues? =
        fieldToReader[field]?.sortedDocValues(field)

    override fun sortedSetDocValues(field: String): SortedSetDocValues? =
        fieldToReader[field]?.sortedSetDocValues(field)

    override fun sortedNumericDocValues(field: String): SortedNumericDocValues? =
        fieldToReader[field]?.sortedNumericDocValues(field)

    override fun singleValuedNumericDocValues(field: String): NumericDocValues? =
        fieldToReader[field]?.singleValuedNumericDocValues(field)

    override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? =
        fieldToReader[field]?.longPointRange(field, minValue, maxValue)

    override fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? =
        fieldToReader[field]?.doublePointRange(field, minValue, maxValue)

    override fun latLonPoints(field: String, boxes: List<IntArray>, accept: (lat: Int, lon: Int) -> Boolean): DocIdSetIterator? =
        fieldToReader[field]?.latLonPoints(field, boxes, accept)

    override fun visitPoints(field: String, visit: (docId: Int, packedValue: ByteArray) -> Unit): Boolean =
        fieldToReader[field]?.visitPoints(field, visit) ?: false

    override fun vectorGraph(field: String): VectorGraph? =
        fieldToReader[field]?.vectorGraph(field)

    override fun close() {
        if (!closeSubReaders) return
        var firstError: Throwable? = null
        for (reader in uniqueReaders) {
            try {
                reader.close()
            } catch (t: Throwable) {
                if (firstError == null) firstError = t else firstError.addSuppressed(t)
            }
        }
        if (firstError != null) throw firstError
    }
}

/**
 * Composite [IndexReader] combining multiple segment-aligned [IndexReader]s into parallel
 * [ParallelLeafReader] segments, matching Apache Lucene's
 * `org.apache.lucene.index.ParallelCompositeReader`.
 */
public class ParallelCompositeReader(
    private val closeSubReaders: Boolean,
    readers: List<IndexReader>,
    storedFieldsReaders: List<IndexReader>,
) : IndexReader() {
    /** Creates a [ParallelCompositeReader] that auto-closes [readers] when closed. */
    public constructor(vararg readers: IndexReader) : this(true, readers.toList(), readers.toList())

    /** Creates a [ParallelCompositeReader] over [readers] with explicit [closeSubReaders] ownership. */
    public constructor(closeSubReaders: Boolean, vararg readers: IndexReader) : this(
        closeSubReaders,
        readers.toList(),
        readers.toList(),
    )

    private val subReaders: List<IndexReader> = identityDistinct(readers + storedFieldsReaders)
    private val leafContexts: List<LeafReaderContext>

    init {
        if (readers.isEmpty() && storedFieldsReaders.isNotEmpty()) {
            throw IllegalArgumentException(
                "There must be at least one main reader if storedFieldsReaders are used.",
            )
        }
        if (readers.isEmpty()) {
            leafContexts = emptyList()
        } else {
            val firstLeaves = readers[0].leaves()
            val numLeaves = firstLeaves.size
            val expectedMaxDoc = readers[0].maxDoc
            val leafMaxDocs = IntArray(numLeaves) { i -> firstLeaves[i].reader.maxDoc }

            fun validate(list: List<IndexReader>) {
                for (r in list) {
                    if (r.maxDoc != expectedMaxDoc) {
                        throw IllegalArgumentException(
                            "All readers must have same maxDoc: $expectedMaxDoc != ${r.maxDoc}",
                        )
                    }
                    val leaves = r.leaves()
                    if (leaves.size != numLeaves) {
                        throw IllegalArgumentException(
                            "All readers must have same number of leaves: $numLeaves != ${leaves.size}",
                        )
                    }
                    for (i in 0 until numLeaves) {
                        if (leaves[i].reader.maxDoc != leafMaxDocs[i]) {
                            throw IllegalArgumentException(
                                "Leaf $i maxDoc mismatch: ${leafMaxDocs[i]} != ${leaves[i].reader.maxDoc}",
                            )
                        }
                    }
                }
            }
            validate(readers)
            validate(storedFieldsReaders)

            val built = ArrayList<LeafReaderContext>(numLeaves)
            var docBase = 0
            for (i in 0 until numLeaves) {
                val leaf = ParallelLeafReader(
                    closeSubReaders = false,
                    readers = readers.map { it.leaves()[i].reader },
                    storedFieldsReaders = storedFieldsReaders.map { it.leaves()[i].reader },
                )
                built.add(LeafReaderContext(leaf, ord = i, docBase = docBase))
                docBase += leafMaxDocs[i]
            }
            leafContexts = built
        }
    }

    override fun leaves(): List<LeafReaderContext> = leafContexts

    init {
        // As Lucene's ParallelCompositeReader: sub-readers it does not close are referenced while it lives.
        if (!closeSubReaders) for (reader in subReaders) reader.incRef()
    }

    override fun doClose() {
        var firstError: Throwable? = null
        for (reader in subReaders) {
            try {
                if (closeSubReaders) reader.close() else reader.decRef()
            } catch (t: Throwable) {
                if (firstError == null) firstError = t else firstError.addSuppressed(t)
            }
        }
        if (firstError != null) throw firstError
    }
}
