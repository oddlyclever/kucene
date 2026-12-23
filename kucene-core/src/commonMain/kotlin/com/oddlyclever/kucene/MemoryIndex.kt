package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.BlockImpacts
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum

/**
 * A high-speed single-document in-memory index optimised for matching one document against many
 * queries (such as streaming document routing, alerting, and highlighting), modelled on Apache
 * Lucene's `MemoryIndex`.
 *
 * Fields are added with [addField] (or built in one call via [fromDocument]), optionally
 * retaining character offsets when [storeOffsets] is `true`. Once populated, call [search] to get
 * the relevance score for a [Query], or call [createSearcher] / [asReader] to reuse a single
 * searcher across many queries. Calling [freeze] locks the index against further writes and caches
 * sorted term views for repeated queries; calling [reset] clears all indexed data so the instance
 * can be reused for the next document.
 *
 * This class is not thread-safe while mutating; after [freeze], concurrent reads are safe as long as
 * [reset] is not called concurrently.
 *
 * @property storeOffsets Whether token start and end character offsets are stored in postings.
 */
public class MemoryIndex(
    public val storeOffsets: Boolean = false,
) {
    private var frozen: Boolean = false
    private var similarity: Similarity = BM25Similarity()
    private val fields = LinkedHashMap<String, FieldData>()

    /** `true` if [freeze] has been called and no further fields or similarity changes are allowed. */
    public val isFrozen: Boolean get() = frozen

    /** Returns the [Similarity] configured on this index (used by [createSearcher] and [search]). */
    public fun getSimilarity(): Similarity = similarity

    /**
     * Sets the [Similarity] used by [createSearcher] and [search].
     *
     * @throws IllegalArgumentException if [isFrozen] is `true`.
     */
    public fun setSimilarity(similarity: Similarity) {
        require(!frozen) { "Cannot set Similarity when MemoryIndex is frozen" }
        this.similarity = similarity
    }

    /**
     * Analyzes [text] with [analyzer] and appends its tokens to [fieldName].
     *
     * Calling this multiple times for the same [fieldName] appends tokens with
     * [positionIncrementGap] between values and [offsetGap] between character offsets, matching
     * Apache Lucene's multi-valued field semantics.
     *
     * @throws IllegalArgumentException if [isFrozen] is `true` or gaps are negative.
     */
    public fun addField(
        fieldName: String,
        text: String,
        analyzer: Analyzer = StandardAnalyzer,
        positionIncrementGap: Int = 0,
        offsetGap: Int = 1,
    ) {
        addField(fieldName, analyzer.tokenize(fieldName, text), positionIncrementGap, offsetGap)
    }

    /**
     * Appends a pre-tokenized stream of [tokens] to [fieldName].
     *
     * Use [keywordTokens] to build an untokenized [Token] list when indexing exact keyword strings.
     *
     * @throws IllegalArgumentException if [isFrozen] is `true` or gaps are negative.
     */
    public fun addField(
        fieldName: String,
        tokens: List<Token>,
        positionIncrementGap: Int = 0,
        offsetGap: Int = 1,
    ) {
        require(!frozen) { "Cannot call addField() when MemoryIndex is frozen" }
        require(positionIncrementGap >= 0) { "positionIncrementGap must be non-negative" }
        require(offsetGap >= 0) { "offsetGap must be non-negative" }

        val info = fields.getOrPut(fieldName) { FieldData(fieldName) }
        info.omitNorms = false
        appendTokens(info, tokens, positionIncrementGap, offsetGap)
    }

    /**
     * Adds a Kucene [Field] (text, exact string, stored value, point, or doc-values field) using
     * [analyzer] when the field is a [TextField].
     *
     * @throws IllegalArgumentException if [isFrozen] is `true` or gaps are negative.
     */
    public fun addField(
        field: Field,
        analyzer: Analyzer = StandardAnalyzer,
        positionIncrementGap: Int = 0,
        offsetGap: Int = 1,
    ) {
        require(!frozen) { "Cannot call addField() when MemoryIndex is frozen" }
        require(positionIncrementGap >= 0) { "positionIncrementGap must be non-negative" }
        require(offsetGap >= 0) { "offsetGap must be non-negative" }

        val info = fields.getOrPut(field.name) { FieldData(field.name) }
        when (field) {
            is TextField -> {
                info.omitNorms = false
                appendTokens(info, analyzer.tokenize(field.name, field.value), positionIncrementGap, offsetGap)
                if (field.stored) {
                    info.storedValues.add(StoredFieldEntry(field.name, StoredValue.Text(field.value)))
                }
            }
            is StringField -> {
                if (info.numTokens == 0) {
                    info.omitNorms = true
                }
                val kwToken = Token(
                    term = field.value,
                    position = 0,
                    startOffset = 0,
                    endOffset = field.value.length,
                )
                appendTokens(info, listOf(kwToken), positionIncrementGap, offsetGap)
                if (field.stored) {
                    info.storedValues.add(StoredFieldEntry(field.name, StoredValue.Text(field.value)))
                }
            }
            is StoredField -> {
                info.storedValues.add(StoredFieldEntry(field.name, StoredValue.Text(field.value)))
            }
            is IntPointField -> {
                info.longPoints.add(field.pointValue.toLong())
            }
            is LongPointField -> {
                info.longPoints.add(field.pointValue)
            }
            is DoublePointField -> {
                info.doublePoints.add(field.pointValue)
            }
            is LatLonPointField -> {
                info.latLonPoints.add(GeoEncoding.encodeLatitude(field.latitude))
                info.latLonPoints.add(GeoEncoding.encodeLongitude(field.longitude))
            }
            is LatLonDocValuesField -> {
                info.numericDocValue = field.numericValue
            }
            is NumericDocValuesField -> {
                info.numericDocValue = field.numericValue
            }
            is DoubleDocValuesField -> {
                info.numericDocValue = field.doubleValue.toRawBits()
            }
            is FloatDocValuesField -> {
                info.numericDocValue = field.floatValue.toRawBits().toLong()
            }
            is SortedDocValuesField -> {
                info.sortedDocValue = field.stringValue
            }
            // MemoryIndex keeps no packed points or multi-valued/binary/vector doc values; use InMemoryIndex for those.
            is PackedPointField,
            is SortedNumericDocValuesField,
            is SortedSetDocValuesField,
            is BinaryDocValuesField,
            is XYDocValuesField,
            is KnnFloatVectorField,
            is KnnByteVectorField,
            -> Unit
        }
    }

    /**
     * Freezes this index for read-only querying and pre-sorts all term dictionaries.
     *
     * Once frozen, calling [addField] or [setSimilarity] throws [IllegalArgumentException] until
     * [reset] is called.
     */
    public fun freeze() {
        frozen = true
        for (info in fields.values) {
            info.freeze()
        }
    }

    /**
     * Resets this index to its empty initial state and restores the default [BM25Similarity] so the
     * instance can be reused for another document.
     */
    public fun reset() {
        fields.clear()
        similarity = BM25Similarity()
        frozen = false
    }

    /**
     * Returns a single-document [IndexReader] snapshot reflecting the current contents of this index.
     */
    public fun asReader(): IndexReader = MemoryIndexReader(
        storeOffsets = storeOffsets,
        fieldsSnapshot = fields.values.map { it.snapshot() },
    )

    /**
     * Creates an [IndexSearcher] over a point-in-time reader of this index using the configured
     * [getSimilarity].
     */
    public fun createSearcher(): IndexSearcher = IndexSearcher(asReader(), similarity = similarity)

    /**
     * Evaluates [query] against this single-document index and returns its relevance score, or
     * `0.0f` if the document does not match.
     */
    public fun search(query: Query): Float =
        createSearcher().search(query, topN = 1).scoreDocs.firstOrNull()?.score?.toFloat() ?: 0.0f

    private fun appendTokens(
        info: FieldData,
        tokens: List<Token>,
        positionIncrementGap: Int,
        offsetGap: Int,
    ) {
        if (tokens.isEmpty()) return

        var pos = if (info.numTokens > 0) info.lastPosition + positionIncrementGap else -1
        val baseOffset = if (info.numTokens > 0) info.lastOffset + offsetGap else 0

        for (i in tokens.indices) {
            val token = tokens[i]
            val posInc = if (i == 0) token.position + 1 else token.position - tokens[i - 1].position
            info.numTokens++
            if (posInc == 0) {
                info.numOverlapTokens++
            }
            pos += posInc
            val posting = info.terms.getOrPut(token.term) { TermPosting(storeOffsets) }
            posting.add(
                position = pos,
                startOffset = token.startOffset + baseOffset,
                endOffset = token.endOffset + baseOffset,
            )
            info.sumTotalTermFreq++
        }

        info.lastPosition = pos
        info.lastOffset = tokens.last().endOffset + baseOffset
        info.cachedSortedTerms = null
    }

    public companion object {
        /**
         * Builds a [MemoryIndex] from all fields of [document] using [analyzer].
         */
        public fun fromDocument(
            document: Document,
            analyzer: Analyzer = StandardAnalyzer,
            storeOffsets: Boolean = false,
        ): MemoryIndex = MemoryIndex(storeOffsets = storeOffsets).apply {
            for (field in document.fields) {
                addField(field, analyzer = analyzer)
            }
        }

        /**
         * Converts raw [keywords] into sequential untokenized [Token]s with 1-character offset
         * separators between consecutive entries, matching Lucene's `MemoryIndex.keywordTokenStream`.
         */
        public fun keywordTokens(keywords: Iterable<String>): List<Token> {
            val result = ArrayList<Token>()
            var start = 0
            var pos = 0
            for (keyword in keywords) {
                val end = start + keyword.length
                result.add(Token(term = keyword, position = pos, startOffset = start, endOffset = end))
                start = end + 1
                pos++
            }
            return result
        }
    }

    private class TermPosting(
        private val storeOffsets: Boolean,
    ) {
        private val positions = ArrayList<Int>(1)
        private val startOffsets = if (storeOffsets) ArrayList<Int>(1) else null
        private val endOffsets = if (storeOffsets) ArrayList<Int>(1) else null

        fun add(position: Int, startOffset: Int, endOffset: Int) {
            positions.add(position)
            if (storeOffsets) {
                startOffsets!!.add(startOffset)
                endOffsets!!.add(endOffset)
            }
        }

        fun freeze(term: String): FrozenTermEntry = FrozenTermEntry(
            term = term,
            positions = positions.toIntArray(),
            startOffsets = startOffsets?.toIntArray(),
            endOffsets = endOffsets?.toIntArray(),
        )
    }

    private class FrozenTermEntry(
        val term: String,
        val positions: IntArray,
        val startOffsets: IntArray?,
        val endOffsets: IntArray?,
    )

    private class FieldData(
        val name: String,
    ) {
        val terms = HashMap<String, TermPosting>()
        var numTokens: Int = 0
        var numOverlapTokens: Int = 0
        var lastPosition: Int = 0
        var lastOffset: Int = 0
        var sumTotalTermFreq: Long = 0L
        var omitNorms: Boolean = false
        val longPoints = ArrayList<Long>()
        val doublePoints = ArrayList<Double>()
        val latLonPoints = ArrayList<Int>()
        var numericDocValue: Long? = null
        var sortedDocValue: String? = null
        val storedValues = ArrayList<StoredFieldEntry>()
        var cachedSortedTerms: List<FrozenTermEntry>? = null

        fun sortedTerms(): List<FrozenTermEntry> {
            cachedSortedTerms?.let { return it }
            val sorted = terms.entries
                .sortedBy { it.key }
                .map { (term, posting) -> posting.freeze(term) }
            cachedSortedTerms = sorted
            return sorted
        }

        fun freeze() {
            sortedTerms()
        }

        fun snapshot(): FieldSnapshot {
            val dvType = when {
                numericDocValue != null -> DocValuesType.NUMERIC
                sortedDocValue != null -> DocValuesType.SORTED
                else -> DocValuesType.NONE
            }
            return FieldSnapshot(
                name = name,
                sortedTerms = sortedTerms(),
                numTokens = numTokens,
                numOverlapTokens = numOverlapTokens,
                sumTotalTermFreq = sumTotalTermFreq,
                omitNorms = omitNorms,
                docValuesType = dvType,
                longPoints = if (longPoints.isEmpty()) null else longPoints.toLongArray(),
                doublePoints = if (doublePoints.isEmpty()) null else doublePoints.toDoubleArray(),
                latLonPoints = if (latLonPoints.isEmpty()) null else latLonPoints.toIntArray(),
                numericDocValue = numericDocValue,
                sortedDocValue = sortedDocValue,
                storedValues = storedValues.toList(),
            )
        }
    }

    private class FieldSnapshot(
        val name: String,
        val sortedTerms: List<FrozenTermEntry>,
        val numTokens: Int,
        val numOverlapTokens: Int,
        val sumTotalTermFreq: Long,
        val omitNorms: Boolean,
        val docValuesType: DocValuesType,
        val longPoints: LongArray?,
        val doublePoints: DoubleArray?,
        val latLonPoints: IntArray?,
        val numericDocValue: Long?,
        val sortedDocValue: String?,
        val storedValues: List<StoredFieldEntry>,
    ) {
        val normLength: Int
            get() = (numTokens - numOverlapTokens).coerceAtLeast(1)
    }

    private class MemoryIndexReader(
        storeOffsets: Boolean,
        fieldsSnapshot: List<FieldSnapshot>,
    ) : IndexReader() {
        private val leaf = MemoryLeafReader(storeOffsets, fieldsSnapshot)
        private val contextList = listOf(LeafReaderContext(leaf, ord = 0, docBase = 0))

        override fun leaves(): List<LeafReaderContext> = contextList

        override fun doClose() {
            leaf.close()
        }
    }

    private class MemoryLeafReader(
        private val storeOffsets: Boolean,
        fieldsSnapshot: List<FieldSnapshot>,
    ) : LeafReader() {
        private val byField: Map<String, FieldSnapshot> = fieldsSnapshot.associateBy { it.name }
        private val orderedSnapshots: List<FieldSnapshot> = fieldsSnapshot
        private val allStoredEntries: List<StoredFieldEntry> = fieldsSnapshot.flatMap { it.storedValues }

        override val maxDoc: Int get() = 1
        override val numDocs: Int get() = 1
        override val liveDocs: Bits? get() = null

        override val fieldInfos: FieldInfos = FieldInfos(
            orderedSnapshots.mapIndexed { idx, f ->
                val indexOpts = when {
                    f.numTokens <= 0 -> IndexOptions.NONE
                    storeOffsets -> IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
                    else -> IndexOptions.DOCS_AND_FREQS_AND_POSITIONS
                }
                FieldInfo(
                    name = f.name,
                    number = idx,
                    indexOptions = indexOpts,
                    omitNorms = f.omitNorms,
                    docValuesType = f.docValuesType,
                )
            },
        )

        private val termsByField: Map<String, Terms> = buildMap {
            for (f in orderedSnapshots) {
                if (f.numTokens > 0) {
                    put(
                        f.name,
                        MemoryTerms(
                            entries = f.sortedTerms,
                            sumTotalTermFreqValue = f.sumTotalTermFreq,
                            normByte = SmallFloat.intToByte4(f.normLength),
                            storeOffsets = storeOffsets,
                        ),
                    )
                }
            }
        }

        override fun terms(field: String): Terms? = termsByField[field]

        override fun norms(field: String): NumericDocValues? {
            val f = byField[field] ?: return null
            if (f.numTokens <= 0 || f.omitNorms) return null
            val normValue = SmallFloat.intToByte4(f.normLength).toLong()
            return SingleDocNumericDocValues(normValue)
        }

        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument {
                require(docId == 0) { "docId out of bounds for single-doc MemoryIndex: $docId" }
                return StoredDocument(allStoredEntries)
            }
        }

        override fun numericDocValues(field: String): NumericDocValues? {
            val v = byField[field]?.numericDocValue ?: return null
            return SingleDocNumericDocValues(v)
        }

        override fun sortedDocValues(field: String): SortedDocValues? {
            val v = byField[field]?.sortedDocValue ?: return null
            return SingleDocSortedDocValues(v)
        }

        override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? {
            val pts = byField[field]?.longPoints ?: return null
            val matched = minValue <= maxValue && pts.any { it in minValue..maxValue }
            return IntArrayDocIdSetIterator(if (matched) DOC_ZERO else EMPTY_DOCS)
        }

        override fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? {
            val pts = byField[field]?.doublePoints ?: return null
            val matched = !minValue.isNaN() && !maxValue.isNaN() &&
                minValue.compareTo(maxValue) <= 0 &&
                pts.any { !it.isNaN() && it.compareTo(minValue) >= 0 && it.compareTo(maxValue) <= 0 }
            return IntArrayDocIdSetIterator(if (matched) DOC_ZERO else EMPTY_DOCS)
        }

        override fun latLonPoints(
            field: String,
            boxes: List<IntArray>,
            accept: (lat: Int, lon: Int) -> Boolean,
        ): DocIdSetIterator? {
            val coords = byField[field]?.latLonPoints ?: return null
            val matched = (coords.indices step 2).any { i -> accept(coords[i], coords[i + 1]) }
            return IntArrayDocIdSetIterator(if (matched) DOC_ZERO else EMPTY_DOCS)
        }

        override fun close() = Unit

        companion object {
            private val DOC_ZERO = intArrayOf(0)
            private val EMPTY_DOCS = IntArray(0)
        }
    }

    private class SingleDocNumericDocValues(
        private val value: Long,
    ) : NumericDocValues() {
        private var docId = -1

        override fun docID(): Int = docId

        override fun nextDoc(): Int {
            docId = if (docId == -1) 0 else NO_MORE_DOCS
            return docId
        }

        override fun advance(target: Int): Int {
            docId = if (docId != NO_MORE_DOCS && target <= 0) 0 else NO_MORE_DOCS
            return docId
        }

        override fun advanceExact(target: Int): Boolean {
            if (docId < target) {
                advance(target)
            }
            return docId == target
        }

        override fun longValue(): Long = value

        override fun cost(): Long = 1L
    }

    private class SingleDocSortedDocValues(
        private val value: String,
    ) : SortedDocValues() {
        private var docId = -1

        override fun docID(): Int = docId

        override fun nextDoc(): Int {
            docId = if (docId == -1) 0 else NO_MORE_DOCS
            return docId
        }

        override fun advance(target: Int): Int {
            docId = if (docId != NO_MORE_DOCS && target <= 0) 0 else NO_MORE_DOCS
            return docId
        }

        override fun advanceExact(target: Int): Boolean {
            if (docId < target) {
                advance(target)
            }
            return docId == target
        }

        // One document, one value: the dictionary holds just that value, with ordinal 0.
        override fun ordValue(): Int = 0

        override fun lookupOrd(ord: Int): ByteArray {
            if (ord != 0) throw IndexOutOfBoundsException("ord $ord out of range 0..0")
            return value.encodeToByteArray()
        }

        override fun getValueCount(): Int = 1

        override fun cost(): Long = 1L
    }

    private class MemoryTerms(
        private val entries: List<FrozenTermEntry>,
        private val sumTotalTermFreqValue: Long,
        private val normByte: Byte,
        private val storeOffsets: Boolean,
    ) : Terms() {
        override fun size(): Long = entries.size.toLong()
        override fun docCount(): Int = 1
        override fun sumTotalTermFreq(): Long = sumTotalTermFreqValue
        override fun iterator(): TermsEnum = MemoryTermsEnum(entries, normByte)
        override fun hasFreqs(): Boolean = true
        override fun hasPositions(): Boolean = true
        override fun hasOffsets(): Boolean = storeOffsets
        override fun hasPayloads(): Boolean = false
    }

    private class MemoryTermsEnum(
        private val entries: List<FrozenTermEntry>,
        private val normByte: Byte,
    ) : TermsEnum() {
        private var pos = -1

        override fun next(): String? {
            pos++
            return if (pos < entries.size) entries[pos].term else null
        }

        override fun seekCeil(term: String): SeekStatus {
            var lo = 0
            var hi = entries.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = entries[mid].term.compareTo(term)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> {
                        pos = mid
                        return SeekStatus.FOUND
                    }
                }
            }
            pos = lo
            return if (pos < entries.size) SeekStatus.NOT_FOUND else SeekStatus.END
        }

        override fun term(): String = entries[pos].term
        override fun docFreq(): Int = 1
        override fun totalTermFreq(): Long = entries[pos].positions.size.toLong()
        override fun postings(flags: Int): PostingsEnum = MemoryImpactsEnum(entries[pos], normByte)
        override fun impacts(flags: Int): ImpactsEnum = MemoryImpactsEnum(entries[pos], normByte)
    }

    private class MemoryImpactsEnum(
        private val entry: FrozenTermEntry,
        normByte: Byte,
    ) : ImpactsEnum() {
        private var docId = -1
        private var posIdx = 0
        private val impactsList = listOf(Impact(entry.positions.size, normByte.toLong()))

        override fun docID(): Int = docId

        override fun nextDoc(): Int {
            if (docId == -1) {
                docId = 0
                posIdx = 0
            } else {
                docId = NO_MORE_DOCS
            }
            return docId
        }

        override fun advance(target: Int): Int {
            docId = when {
                docId == NO_MORE_DOCS -> NO_MORE_DOCS
                target <= 0 -> {
                    if (docId == -1) posIdx = 0
                    0
                }
                else -> NO_MORE_DOCS
            }
            return docId
        }

        override fun advanceShallow(target: Int): Int = if (target <= 0) 0 else NO_MORE_DOCS

        override fun blockImpacts(): List<Impact> = impactsList

        override fun freq(): Int = entry.positions.size

        override fun nextPosition(): Int =
            if (posIdx < entry.positions.size) entry.positions[posIdx++] else -1

        override fun startOffset(): Int {
            val arr = entry.startOffsets ?: return -1
            return if (posIdx > 0) arr[posIdx - 1] else -1
        }

        override fun endOffset(): Int {
            val arr = entry.endOffsets ?: return -1
            return if (posIdx > 0) arr[posIdx - 1] else -1
        }

        override fun cost(): Long = 1L
    }
}
