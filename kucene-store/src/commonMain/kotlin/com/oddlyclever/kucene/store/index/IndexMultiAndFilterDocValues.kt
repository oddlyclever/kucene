package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.PriorityQueue

/**
 * Multi-field dictionary mapping indexed field names to their [Terms], matching Apache Lucene's
 * `org.apache.lucene.index.Fields`.
 */
public abstract class Fields : Iterable<String> {
    /** Returns the [Terms] for [field], or `null` if the field is absent. */
    public abstract fun terms(field: String): Terms?

    /** Returns the number of fields if known, or `-1`. */
    public abstract fun size(): Int

    public companion object {
        /** Shared empty [Fields] array. */
        public val EMPTY_ARRAY: Array<Fields> = emptyArray()
    }
}

/**
 * Composite [Fields] merging multiple per-segment [Fields] instances seamlessly, matching Apache
 * Lucene's `org.apache.lucene.index.MultiFields`.
 */
public class MultiFields(
    /** Per-sub-reader [Fields] views. */
    public val subs: Array<Fields>,
    /** Global doc-ID slices matching [subs] index-for-index. */
    public val subSlices: Array<ReaderSlice>,
) : Fields() {
    private val fieldNames: List<String> = run {
        val names = LinkedHashSet<String>()
        for (sub in subs) {
            for (f in sub) names.add(f)
        }
        names.sorted()
    }

    override fun iterator(): Iterator<String> = fieldNames.iterator()

    override fun terms(field: String): Terms? {
        val matchingSubs = ArrayList<Terms>()
        val matchingSlices = ArrayList<ReaderSlice>()
        for (i in subs.indices) {
            val t = subs[i].terms(field)
            if (t != null) {
                matchingSubs.add(t)
                matchingSlices.add(subSlices[i])
            }
        }
        return when {
            matchingSubs.isEmpty() -> null
            matchingSubs.size == 1 && matchingSlices[0].start == 0 -> matchingSubs[0]
            else -> MultiTerms(matchingSubs.toTypedArray(), matchingSlices.toTypedArray())
        }
    }

    override fun size(): Int = fieldNames.size

    public companion object {
        /** Builds a unified [Fields] view across all leaves of [reader]. */
        public fun getFields(reader: IndexReader): Fields {
            val leaves = reader.leaves()
            if (leaves.size == 1 && leaves[0].reader is CodecReader) {
                (leaves[0].reader as CodecReader).fields()?.let { return it }
            }
            val subs = Array<Fields>(leaves.size) { i -> LeafFieldsView(leaves[i].reader) }
            val slices = Array(leaves.size) { i ->
                ReaderSlice(leaves[i].docBase, leaves[i].reader.maxDoc, i)
            }
            return MultiFields(subs, slices)
        }

        /** Returns merged [Terms] for [field] across all leaves of [reader], or `null` if absent. */
        public fun getTerms(reader: IndexReader, field: String): Terms? =
            getFields(reader).terms(field)

        /** Merges [FieldInfos] metadata across all leaves of [reader]. */
        public fun getMergedFieldInfos(reader: IndexReader): FieldInfos {
            val byName = LinkedHashMap<String, FieldInfo>()
            for (ctx in reader.leaves()) {
                for (fi in ctx.reader.fieldInfos) {
                    if (fi.name !in byName) {
                        byName[fi.name] = fi
                    }
                }
            }
            return FieldInfos(byName.values.toList())
        }

        /** Returns unified [Bits] over live documents across [reader], or `null` if none deleted. */
        public fun getLiveDocs(reader: IndexReader): Bits? {
            val leaves = reader.leaves()
            if (leaves.isEmpty()) return null
            if (leaves.size == 1) return leaves[0].reader.liveDocs
            var hasDeletes = false
            val subBits = Array(leaves.size) { i ->
                val b = leaves[i].reader.liveDocs
                if (b != null) hasDeletes = true
                b
            }
            if (!hasDeletes) return null
            val totalMaxDoc = reader.maxDoc
            val starts = IntArray(leaves.size + 1) { i ->
                if (i < leaves.size) leaves[i].docBase else totalMaxDoc
            }
            return object : Bits {
                override val length: Int get() = totalMaxDoc
                override fun get(index: Int): Boolean {
                    val idx = IndexReader.findLeafIndex(leaves, index)
                    val b = subBits[idx] ?: return true
                    return b.get(index - starts[idx])
                }
            }
        }
    }

    private class LeafFieldsView(private val leaf: LeafReader) : Fields() {
        private val names = leaf.fieldInfos.map { it.name }.filter { leaf.terms(it) != null }.sorted()
        override fun iterator(): Iterator<String> = names.iterator()
        override fun terms(field: String): Terms? = leaf.terms(field)
        override fun size(): Int = names.size
    }
}

/**
 * Remaps document IDs exposed through a [MultiFields] view using [MergeState.docMaps], matching
 * Apache Lucene's `org.apache.lucene.index.MappedMultiFields`.
 */
public class MappedMultiFields(
    private val mergeState: MergeState,
    private val multiFields: MultiFields,
) : Fields() {
    override fun iterator(): Iterator<String> = multiFields.iterator()

    override fun size(): Int = multiFields.size()

    override fun terms(field: String): Terms? {
        val raw = multiFields.terms(field) ?: return null
        return MappedTerms(raw, mergeState)
    }

    private class MappedTerms(
        private val delegate: Terms,
        private val mergeState: MergeState,
    ) : Terms() {
        override fun size(): Long = delegate.size()
        override fun docCount(): Int = delegate.docCount()
        override fun sumTotalTermFreq(): Long = delegate.sumTotalTermFreq()
        override fun hasFreqs(): Boolean = delegate.hasFreqs()
        override fun hasPositions(): Boolean = delegate.hasPositions()
        override fun hasOffsets(): Boolean = delegate.hasOffsets()
        override fun hasPayloads(): Boolean = delegate.hasPayloads()

        override fun iterator(): TermsEnum {
            val te = delegate.iterator()
            return object : BaseTermsEnum() {
                override fun next(): String? = te.next()
                override fun seekCeil(term: String): SeekStatus = te.seekCeil(term)
                override fun term(): String = te.term()
                override fun termBytes(): ByteArray = te.termBytes()
                override fun docFreq(): Int = te.docFreq()
                override fun totalTermFreq(): Long = te.totalTermFreq()
                override fun postings(flags: Int): PostingsEnum {
                    val pe = te.postings(flags)
                    return if (pe is MultiPostingsEnum) {
                        MappedMultiPostingsEnum(pe, mergeState)
                    } else {
                        val docMap = mergeState.docMaps[0]
                        MappedSinglePostingsEnum(pe, docMap)
                    }
                }
            }
        }
    }

    private class MappedMultiPostingsEnum(
        private val pe: MultiPostingsEnum,
        private val mergeState: MergeState,
    ) : PostingsEnum() {
        private var currentDoc: Int = -1
        override fun docID(): Int = currentDoc
        override fun nextDoc(): Int {
            while (true) {
                val rawDoc = pe.nextDoc()
                if (rawDoc == NO_MORE_DOCS) {
                    currentDoc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
                val sliceIdx = pe.currentSliceIndex()
                val local = rawDoc - pe.subs[sliceIdx].slice.start
                val mapped = mergeState.docMaps[pe.subs[sliceIdx].slice.readerIndex].get(local)
                if (mapped != -1) {
                    currentDoc = mapped
                    return mapped
                }
            }
        }
        override fun advance(target: Int): Int = slowAdvance(target)
        override fun cost(): Long = pe.cost()
        override fun freq(): Int = pe.freq()
        override fun nextPosition(): Int = pe.nextPosition()
        override fun startOffset(): Int = pe.startOffset()
        override fun endOffset(): Int = pe.endOffset()
        override fun payload(): ByteArray? = pe.payload()
    }

    private class MappedSinglePostingsEnum(
        private val pe: PostingsEnum,
        private val docMap: MergeState.DocMap,
    ) : PostingsEnum() {
        private var currentDoc: Int = -1
        override fun docID(): Int = currentDoc
        override fun nextDoc(): Int {
            while (true) {
                val d = pe.nextDoc()
                if (d == NO_MORE_DOCS) {
                    currentDoc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
                val mapped = docMap.get(d)
                if (mapped != -1) {
                    currentDoc = mapped
                    return mapped
                }
            }
        }
        override fun advance(target: Int): Int = slowAdvance(target)
        override fun cost(): Long = pe.cost()
        override fun freq(): Int = pe.freq()
        override fun nextPosition(): Int = pe.nextPosition()
        override fun startOffset(): Int = pe.startOffset()
        override fun endOffset(): Int = pe.endOffset()
        override fun payload(): ByteArray? = pe.payload()
    }
}

/**
 * Merged [Terms] combining sorted term dictionaries across multiple sub-readers, matching Apache
 * Lucene's `org.apache.lucene.index.MultiTerms`.
 */
public class MultiTerms(
    /** Component per-segment [Terms] instances. */
    private val subs: Array<Terms>,
    /** Global doc-ID slices matching [subs] index-for-index. */
    private val subSlices: Array<ReaderSlice>,
) : Terms() {
    init {
        require(subs.size == subSlices.size) {
            "subs (${subs.size}) and subSlices (${subSlices.size}) must match in size"
        }
    }

    /** Returns the component [Terms] array. */
    public fun getSubTerms(): Array<Terms> = subs

    /** Returns the [ReaderSlice] offsets corresponding to [subs]. */
    public fun getSubSlices(): Array<ReaderSlice> = subSlices

    override fun iterator(): TermsEnum {
        val enums = Array(subs.size) { i ->
            MultiTermsEnum.TermsEnumIndex(subs[i].iterator(), subSlices[i])
        }
        return MultiTermsEnum(subSlices).reset(enums)
    }

    override fun size(): Long = -1L

    override fun docCount(): Int {
        var sum = 0
        for (sub in subs) {
            val dc = sub.docCount()
            if (dc < 0) return -1
            sum += dc
        }
        return sum
    }

    override fun sumTotalTermFreq(): Long {
        var sum = 0L
        for (sub in subs) {
            val sttf = sub.sumTotalTermFreq()
            if (sttf < 0L) return -1L
            sum += sttf
        }
        return sum
    }

    override fun hasFreqs(): Boolean = subs.all { it.hasFreqs() }
    override fun hasPositions(): Boolean = subs.all { it.hasPositions() }
    override fun hasOffsets(): Boolean = subs.all { it.hasOffsets() }
    override fun hasPayloads(): Boolean = subs.all { it.hasPayloads() }
}

/**
 * K-way sorted [TermsEnum] merging sub-segment term cursors, matching Apache Lucene's
 * `org.apache.lucene.index.MultiTermsEnum`.
 */
public class MultiTermsEnum(
    /** Doc-ID slices for all sub-readers covered by this enum. */
    private val subSlices: Array<ReaderSlice>,
) : BaseTermsEnum() {
    /** Pairs a segment [TermsEnum] with its [ReaderSlice] and current term state. */
    public class TermsEnumIndex(
        /** Sub-segment [TermsEnum]. */
        public val termsEnum: TermsEnum,
        /** Doc-ID slice for this sub-segment. */
        public val slice: ReaderSlice,
    ) {
        internal var currentTerm: String? = null
    }

    private var activeSubs: Array<TermsEnumIndex> = emptyArray()
    private var topSubs: ArrayList<TermsEnumIndex> = ArrayList()
    private var currentTermValue: String? = null
    private var reusePostings: MultiPostingsEnum? = null

    /** Initializes/resets this enum over the supplied [termsEnums]. */
    public fun reset(termsEnums: Array<TermsEnumIndex>): MultiTermsEnum {
        activeSubs = termsEnums
        topSubs.clear()
        currentTermValue = null
        for (sub in activeSubs) {
            sub.currentTerm = null
        }
        return this
    }

    override fun next(): String? {
        if (currentTermValue == null) {
            for (sub in activeSubs) {
                sub.currentTerm = sub.termsEnum.next()
            }
        } else {
            for (sub in topSubs) {
                sub.currentTerm = sub.termsEnum.next()
            }
        }
        return advanceTop()
    }

    override fun seekCeil(term: String): SeekStatus {
        topSubs.clear()
        for (sub in activeSubs) {
            val status = sub.termsEnum.seekCeil(term)
            sub.currentTerm = if (status == SeekStatus.END) null else sub.termsEnum.term()
        }
        val foundTerm = advanceTop() ?: return SeekStatus.END
        return if (foundTerm == term) SeekStatus.FOUND else SeekStatus.NOT_FOUND
    }

    private fun advanceTop(): String? {
        topSubs.clear()
        var minTerm: String? = null
        for (sub in activeSubs) {
            val t = sub.currentTerm ?: continue
            if (minTerm == null || t < minTerm) {
                minTerm = t
                topSubs.clear()
                topSubs.add(sub)
            } else if (t == minTerm) {
                topSubs.add(sub)
            }
        }
        currentTermValue = minTerm
        return minTerm
    }

    override fun term(): String =
        checkNotNull(currentTermValue) { "MultiTermsEnum is not positioned on a valid term" }

    override fun docFreq(): Int = topSubs.sumOf { it.termsEnum.docFreq() }

    override fun totalTermFreq(): Long {
        var total = 0L
        for (sub in topSubs) {
            val v = sub.termsEnum.totalTermFreq()
            if (v < 0L) return -1L
            total += v
        }
        return total
    }

    override fun postings(flags: Int): PostingsEnum {
        val mpe = reusePostings ?: MultiPostingsEnum(this, subSlices.size).also { reusePostings = it }
        val slices = Array(topSubs.size) { i ->
            val sub = topSubs[i]
            MultiPostingsEnum.EnumWithSlice(sub.termsEnum.postings(flags), sub.slice)
        }
        return mpe.reset(slices, slices.size)
    }

    /** Returns the number of sub-enums positioned on the current term. */
    public fun getMatchCount(): Int = topSubs.size
}

/**
 * Multi-segment [PostingsEnum] concatenating document IDs offset by each slice's `start` docBase,
 * matching Apache Lucene's `org.apache.lucene.index.MultiPostingsEnum`.
 */
public class MultiPostingsEnum(
    /** Parent [MultiTermsEnum] that owns this enum. */
    public val parent: MultiTermsEnum,
    subReaderCount: Int,
) : PostingsEnum() {
    /** Pairs a leaf [PostingsEnum] with its global [ReaderSlice]. */
    public class EnumWithSlice(
        /** Sub-segment postings cursor. */
        public var postingsEnum: PostingsEnum,
        /** Global doc-ID slice associated with [postingsEnum]. */
        public var slice: ReaderSlice,
    )

    /** Currently active per-segment cursors. */
    public var subs: Array<EnumWithSlice> = emptyArray()
        private set

    private var numSubs: Int = 0
    private var upto: Int = -1
    private var current: PostingsEnum? = null
    private var currentBase: Int = 0
    private var doc: Int = -1

    /** Resets this postings enum to iterate over `newSubs[0 until numNewSubs]`. */
    public fun reset(newSubs: Array<EnumWithSlice>, numNewSubs: Int): MultiPostingsEnum {
        this.subs = newSubs
        this.numSubs = numNewSubs
        this.upto = -1
        this.current = null
        this.currentBase = 0
        this.doc = -1
        return this
    }

    internal fun currentSliceIndex(): Int = upto

    override fun docID(): Int = doc

    override fun nextDoc(): Int {
        while (true) {
            val cur = current
            if (cur == null) {
                upto++
                if (upto >= numSubs) {
                    doc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
                current = subs[upto].postingsEnum
                currentBase = subs[upto].slice.start
            } else {
                val d = cur.nextDoc()
                if (d != NO_MORE_DOCS) {
                    doc = currentBase + d
                    return doc
                }
                current = null
            }
        }
    }

    override fun advance(target: Int): Int {
        while (true) {
            val cur = current
            if (cur == null) {
                upto++
                if (upto >= numSubs) {
                    doc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
                // Skip slices whose entire doc range lies strictly below target
                while (subs[upto].slice.start + subs[upto].slice.length <= target) {
                    upto++
                    if (upto >= numSubs) {
                        doc = NO_MORE_DOCS
                        return NO_MORE_DOCS
                    }
                }
                current = subs[upto].postingsEnum
                currentBase = subs[upto].slice.start
            } else {
                val localTarget = maxOf(0, target - currentBase)
                val d = cur.advance(localTarget)
                if (d != NO_MORE_DOCS) {
                    doc = currentBase + d
                    return doc
                }
                current = null
            }
        }
    }

    override fun cost(): Long {
        var total = 0L
        for (i in 0 until numSubs) {
            total += subs[i].postingsEnum.cost()
        }
        return total
    }

    override fun freq(): Int = checkNotNull(current).freq()

    override fun nextPosition(): Int = checkNotNull(current).nextPosition()

    override fun startOffset(): Int = checkNotNull(current).startOffset()

    override fun endOffset(): Int = checkNotNull(current).endOffset()

    override fun payload(): ByteArray? = checkNotNull(current).payload()
}

/**
 * Multi-leaf doc-values union helpers for composite [IndexReader]s, matching Apache Lucene's
 * `org.apache.lucene.index.MultiDocValues`.
 */
public object MultiDocValues {
    /** Returns a merged [NumericDocValues] view for [field] over [reader], or `null` if absent. */
    public fun getNumericValues(reader: IndexReader, field: String): NumericDocValues? {
        val leaves = reader.leaves()
        if (leaves.isEmpty()) return null
        if (leaves.size == 1) return leaves[0].reader.numericDocValues(field)
        val entries = leaves.mapNotNull { ctx ->
            ctx.reader.numericDocValues(field)?.let { it to ctx.docBase }
        }
        if (entries.isEmpty()) return null
        return object : NumericDocValues() {
            private var idx = 0
            private var cur = -1
            override fun docID(): Int = cur
            override fun nextDoc(): Int {
                while (idx < entries.size) {
                    val d = entries[idx].first.nextDoc()
                    if (d != NO_MORE_DOCS) {
                        cur = entries[idx].second + d
                        return cur
                    }
                    idx++
                }
                cur = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            override fun advance(target: Int): Int {
                while (idx < entries.size) {
                    val base = entries[idx].second
                    if (target < base) {
                        return nextDoc()
                    }
                    val d = entries[idx].first.advance(target - base)
                    if (d != NO_MORE_DOCS) {
                        cur = base + d
                        return cur
                    }
                    idx++
                }
                cur = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            override fun advanceExact(target: Int): Boolean {
                val found = advance(target)
                return found == target
            }
            override fun cost(): Long = entries.sumOf { it.first.cost() }
            override fun longValue(): Long = entries[idx].first.longValue()
        }
    }

    /** Returns a merged [NumericDocValues] view for norms of [field] over [reader], or `null`. */
    public fun getNormValues(reader: IndexReader, field: String): NumericDocValues? {
        val leaves = reader.leaves()
        if (leaves.isEmpty()) return null
        if (leaves.size == 1) return leaves[0].reader.norms(field)
        val entries = leaves.mapNotNull { ctx ->
            ctx.reader.norms(field)?.let { it to ctx.docBase }
        }
        if (entries.isEmpty()) return null
        return object : NumericDocValues() {
            private var idx = 0
            private var cur = -1
            override fun docID(): Int = cur
            override fun nextDoc(): Int {
                while (idx < entries.size) {
                    val d = entries[idx].first.nextDoc()
                    if (d != NO_MORE_DOCS) {
                        cur = entries[idx].second + d
                        return cur
                    }
                    idx++
                }
                cur = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            override fun advance(target: Int): Int = slowAdvance(target)
            override fun advanceExact(target: Int): Boolean = advance(target) == target
            override fun cost(): Long = entries.sumOf { it.first.cost() }
            override fun longValue(): Long = entries[idx].first.longValue()
        }
    }

    /** Returns a merged [BinaryDocValues] view for [field] over [reader], or `null` if absent. */
    public fun getBinaryValues(reader: IndexReader, field: String): BinaryDocValues? {
        val leaves = reader.leaves()
        if (leaves.isEmpty()) return null
        if (leaves.size == 1) return leaves[0].reader.binaryDocValues(field)
        val entries = leaves.mapNotNull { ctx ->
            ctx.reader.binaryDocValues(field)?.let { it to ctx.docBase }
        }
        if (entries.isEmpty()) return null
        return object : BinaryDocValues() {
            private var idx = 0
            private var cur = -1
            override fun docID(): Int = cur
            override fun nextDoc(): Int {
                while (idx < entries.size) {
                    val d = entries[idx].first.nextDoc()
                    if (d != NO_MORE_DOCS) {
                        cur = entries[idx].second + d
                        return cur
                    }
                    idx++
                }
                cur = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            override fun advance(target: Int): Int = slowAdvance(target)
            override fun advanceExact(target: Int): Boolean = advance(target) == target
            override fun cost(): Long = entries.sumOf { it.first.cost() }
            override fun binaryValue(): ByteArray = entries[idx].first.binaryValue()
        }
    }

    /** Returns a merged [SortedDocValues] view for [field] over [reader], or `null` if absent. */
    public fun getSortedValues(reader: IndexReader, field: String): SortedDocValues? {
        val leaves = reader.leaves()
        if (leaves.isEmpty()) return null
        if (leaves.size == 1) return leaves[0].reader.sortedDocValues(field)
        val entries = leaves.mapNotNull { ctx ->
            ctx.reader.sortedDocValues(field)?.let { it to ctx.docBase }
        }
        if (entries.isEmpty()) return null
        // Segment ordinals map to global ones over the union of the segments' dictionaries, as Lucene's MultiDocValues does.
        val map = OrdinalMap.build(entries.map { it.first })
        return object : SortedDocValues() {
            private var idx = 0
            private var cur = -1
            override fun docID(): Int = cur
            override fun nextDoc(): Int {
                while (idx < entries.size) {
                    val d = entries[idx].first.nextDoc()
                    if (d != NO_MORE_DOCS) {
                        cur = entries[idx].second + d
                        return cur
                    }
                    idx++
                }
                cur = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            override fun advance(target: Int): Int = slowAdvance(target)
            override fun advanceExact(target: Int): Boolean = advance(target) == target
            override fun cost(): Long = entries.sumOf { it.first.cost() }
            override fun ordValue(): Int = map.getGlobalOrds(idx)[entries[idx].first.ordValue()].toInt()
            override fun lookupOrd(ord: Int): ByteArray = map.lookupGlobalOrd(ord.toLong())
            override fun getValueCount(): Int = map.getValueCount().toInt()
        }
    }

    /** Returns a merged [SortedNumericDocValues] view for [field] over [reader], or `null`. */
    public fun getSortedNumericValues(reader: IndexReader, field: String): SortedNumericDocValues? {
        val leaves = reader.leaves()
        if (leaves.isEmpty()) return null
        if (leaves.size == 1) return leaves[0].reader.sortedNumericDocValues(field)
        val entries = leaves.mapNotNull { ctx ->
            ctx.reader.sortedNumericDocValues(field)?.let { it to ctx.docBase }
        }
        if (entries.isEmpty()) return null
        return object : SortedNumericDocValues() {
            private var idx = 0
            private var cur = -1
            override fun docID(): Int = cur
            override fun nextDoc(): Int {
                while (idx < entries.size) {
                    val d = entries[idx].first.nextDoc()
                    if (d != NO_MORE_DOCS) {
                        cur = entries[idx].second + d
                        return cur
                    }
                    idx++
                }
                cur = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            override fun advance(target: Int): Int = slowAdvance(target)
            override fun advanceExact(target: Int): Boolean = advance(target) == target
            override fun cost(): Long = entries.sumOf { it.first.cost() }
            override fun longValues(): LongArray = entries[idx].first.longValues()
        }
    }

    /** Returns a merged [SortedSetDocValues] view for [field] over [reader], or `null`. */
    public fun getSortedSetValues(reader: IndexReader, field: String): SortedSetDocValues? {
        val leaves = reader.leaves()
        if (leaves.isEmpty()) return null
        if (leaves.size == 1) return leaves[0].reader.sortedSetDocValues(field)
        val entries = leaves.mapNotNull { ctx ->
            ctx.reader.sortedSetDocValues(field)?.let { it to ctx.docBase }
        }
        if (entries.isEmpty()) return null
        val map = OrdinalMap.buildForSets(entries.map { it.first })
        return object : SortedSetDocValues() {
            private var idx = 0
            private var cur = -1
            override fun docID(): Int = cur
            override fun nextDoc(): Int {
                while (idx < entries.size) {
                    val d = entries[idx].first.nextDoc()
                    if (d != NO_MORE_DOCS) {
                        cur = entries[idx].second + d
                        return cur
                    }
                    idx++
                }
                cur = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            override fun advance(target: Int): Int = slowAdvance(target)
            override fun advanceExact(target: Int): Boolean = advance(target) == target
            override fun cost(): Long = entries.sumOf { it.first.cost() }
            override fun docValueCount(): Int = entries[idx].first.docValueCount()
            override fun nextOrd(): Long = map.getGlobalOrds(idx)[entries[idx].first.nextOrd().toInt()]
            override fun lookupOrd(ord: Long): ByteArray = map.lookupGlobalOrd(ord)
            override fun getValueCount(): Long = map.getValueCount()
        }
    }
}

/**
 * Unified single-[LeafReader] view flattening a composite [IndexReader] or list of [LeafReader]s,
 * matching Apache Lucene's `org.apache.lucene.index.MultiLeafReader`.
 */
public open class MultiLeafReader(
    private val subReader: IndexReader,
) : LeafReader() {
    private val leafList: List<LeafReaderContext> = subReader.leaves()
    private val cachedMaxDoc: Int = subReader.maxDoc
    private val cachedNumDocs: Int = subReader.numDocs
    private val mergedFieldInfos: FieldInfos = MultiFields.getMergedFieldInfos(subReader)
    private val multiFields: Fields = MultiFields.getFields(subReader)
    private val mergedLiveDocs: Bits? = MultiFields.getLiveDocs(subReader)

    override val maxDoc: Int get() = cachedMaxDoc
    override val numDocs: Int get() = cachedNumDocs
    override val liveDocs: Bits? get() = mergedLiveDocs
    override val fieldInfos: FieldInfos get() = mergedFieldInfos

    override fun terms(field: String): Terms? = multiFields.terms(field)
    override fun norms(field: String): NumericDocValues? = MultiDocValues.getNormValues(subReader, field)
    override fun storedFields(): StoredFields = subReader.storedFields()
    override fun numericDocValues(field: String): NumericDocValues? =
        MultiDocValues.getNumericValues(subReader, field)
    override fun binaryDocValues(field: String): BinaryDocValues? =
        MultiDocValues.getBinaryValues(subReader, field)
    override fun sortedDocValues(field: String): SortedDocValues? =
        MultiDocValues.getSortedValues(subReader, field)
    override fun sortedNumericDocValues(field: String): SortedNumericDocValues? =
        MultiDocValues.getSortedNumericValues(subReader, field)
    override fun sortedSetDocValues(field: String): SortedSetDocValues? =
        MultiDocValues.getSortedSetValues(subReader, field)

    override fun close() {
        subReader.close()
    }
}

/**
 * Convenience base doc-values producer returning `null` for all doc-values columns, matching Apache
 * Lucene's `org.apache.lucene.index.EmptyDocValuesProducer`.
 */
public open class EmptyDocValuesProducer : AutoCloseable {
    /** Returns numeric doc values for [field], or `null`. */
    public open fun getNumeric(field: FieldInfo): NumericDocValues? = null

    /** Returns binary doc values for [field], or `null`. */
    public open fun getBinary(field: FieldInfo): BinaryDocValues? = null

    /** Returns sorted single-value string doc values for [field], or `null`. */
    public open fun getSorted(field: FieldInfo): SortedDocValues? = null

    /** Returns sorted numeric doc values for [field], or `null`. */
    public open fun getSortedNumeric(field: FieldInfo): SortedNumericDocValues? = null

    /** Returns sorted set doc values for [field], or `null`. */
    public open fun getSortedSet(field: FieldInfo): SortedSetDocValues? = null

    /** Verifies integrity of doc-values files (no-op for empty producer). */
    public open fun checkIntegrity() {}

    override fun close() {}
}

/**
 * Forwarding wrapper around [BinaryDocValues], matching Apache Lucene's
 * `org.apache.lucene.index.FilterBinaryDocValues`.
 */
public open class FilterBinaryDocValues(
    /** Wrapped [BinaryDocValues] delegate. */
    protected val inValues: BinaryDocValues,
) : BinaryDocValues() {
    override fun docID(): Int = inValues.docID()
    override fun nextDoc(): Int = inValues.nextDoc()
    override fun advance(target: Int): Int = inValues.advance(target)
    override fun cost(): Long = inValues.cost()
    override fun advanceExact(target: Int): Boolean = inValues.advanceExact(target)
    override fun binaryValue(): ByteArray = inValues.binaryValue()
}

/**
 * Forwarding wrapper around [NumericDocValues], matching Apache Lucene's
 * `org.apache.lucene.index.FilterNumericDocValues`.
 */
public open class FilterNumericDocValues(
    /** Wrapped [NumericDocValues] delegate. */
    protected val inValues: NumericDocValues,
) : NumericDocValues() {
    override fun docID(): Int = inValues.docID()
    override fun nextDoc(): Int = inValues.nextDoc()
    override fun advance(target: Int): Int = inValues.advance(target)
    override fun cost(): Long = inValues.cost()
    override fun advanceExact(target: Int): Boolean = inValues.advanceExact(target)
    override fun longValue(): Long = inValues.longValue()
}

/**
 * Forwarding wrapper around [SortedDocValues], matching Apache Lucene's
 * `org.apache.lucene.index.FilterSortedDocValues`.
 */
public open class FilterSortedDocValues(
    /** Wrapped [SortedDocValues] delegate. */
    protected val inValues: SortedDocValues,
) : SortedDocValues() {
    override fun docID(): Int = inValues.docID()
    override fun nextDoc(): Int = inValues.nextDoc()
    override fun advance(target: Int): Int = inValues.advance(target)
    override fun cost(): Long = inValues.cost()
    override fun advanceExact(target: Int): Boolean = inValues.advanceExact(target)
    override fun ordValue(): Int = inValues.ordValue()
    override fun lookupOrd(ord: Int): ByteArray = inValues.lookupOrd(ord)
    override fun getValueCount(): Int = inValues.getValueCount()
    override fun lookupTerm(key: ByteArray): Int = inValues.lookupTerm(key)
    override fun termsEnum(): TermsEnum = inValues.termsEnum()
    override fun intersect(automaton: com.oddlyclever.kucene.store.automaton.CompiledAutomaton): TermsEnum = inValues.intersect(automaton)
}

/**
 * Forwarding wrapper around [SortedNumericDocValues], matching Apache Lucene's
 * `org.apache.lucene.index.FilterSortedNumericDocValues`.
 */
public open class FilterSortedNumericDocValues(
    /** Wrapped [SortedNumericDocValues] delegate. */
    protected val inValues: SortedNumericDocValues,
) : SortedNumericDocValues() {
    override fun docID(): Int = inValues.docID()
    override fun nextDoc(): Int = inValues.nextDoc()
    override fun advance(target: Int): Int = inValues.advance(target)
    override fun cost(): Long = inValues.cost()
    override fun advanceExact(target: Int): Boolean = inValues.advanceExact(target)
    override fun longValues(): LongArray = inValues.longValues()
    override fun docValueCount(): Int = inValues.docValueCount()
    override fun nextValue(): Long = inValues.nextValue()
}

/**
 * Forwarding wrapper around [SortedSetDocValues], matching Apache Lucene's
 * `org.apache.lucene.index.FilterSortedSetDocValues`.
 */
public open class FilterSortedSetDocValues(
    /** Wrapped [SortedSetDocValues] delegate. */
    protected val inValues: SortedSetDocValues,
) : SortedSetDocValues() {
    override fun docID(): Int = inValues.docID()
    override fun nextDoc(): Int = inValues.nextDoc()
    override fun advance(target: Int): Int = inValues.advance(target)
    override fun cost(): Long = inValues.cost()
    override fun advanceExact(target: Int): Boolean = inValues.advanceExact(target)
    override fun docValueCount(): Int = inValues.docValueCount()
    override fun nextOrd(): Long = inValues.nextOrd()
    override fun lookupOrd(ord: Long): ByteArray = inValues.lookupOrd(ord)
    override fun getValueCount(): Long = inValues.getValueCount()
    override fun lookupTerm(key: ByteArray): Long = inValues.lookupTerm(key)
    override fun termsEnum(): TermsEnum = inValues.termsEnum()
    override fun intersect(automaton: com.oddlyclever.kucene.store.automaton.CompiledAutomaton): TermsEnum = inValues.intersect(automaton)
}
