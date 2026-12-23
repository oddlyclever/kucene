package com.oddlyclever.kucene.store.index

/**
 * Forwards all [Terms] operations to [delegate], matching Apache Lucene's
 * `org.apache.lucene.index.FilterLeafReader.FilterTerms`.
 */
public open class FilterTerms(
    /** Underlying [Terms] instance. */
    protected val delegate: Terms,
) : Terms() {
    override fun size(): Long = delegate.size()

    override fun docCount(): Int = delegate.docCount()

    override fun sumTotalTermFreq(): Long = delegate.sumTotalTermFreq()

    override fun iterator(): TermsEnum = delegate.iterator()

    override fun hasFreqs(): Boolean = delegate.hasFreqs()

    override fun hasPositions(): Boolean = delegate.hasPositions()

    override fun hasOffsets(): Boolean = delegate.hasOffsets()

    override fun hasPayloads(): Boolean = delegate.hasPayloads()

    override fun sumDocFreq(): Long = delegate.sumDocFreq()

    override fun getMin(): ByteArray? = delegate.getMin()

    override fun getMax(): ByteArray? = delegate.getMax()

    override fun intersect(compiled: com.oddlyclever.kucene.store.automaton.CompiledAutomaton, startTerm: String?): TermsEnum =
        delegate.intersect(compiled, startTerm)

    override fun getStats(): Any = delegate.getStats()
}

/**
 * Forwards all [TermsEnum] operations to [delegate], matching Apache Lucene's
 * `org.apache.lucene.index.FilterLeafReader.FilterTermsEnum`.
 */
public open class FilterTermsEnum(
    /** Underlying [TermsEnum] cursor. */
    protected val delegate: TermsEnum,
) : TermsEnum() {
    override fun next(): String? = delegate.next()

    override fun seekExact(term: String): Boolean = delegate.seekExact(term)

    override fun seekCeil(term: String): SeekStatus = delegate.seekCeil(term)

    override fun term(): String = delegate.term()

    override fun termBytes(): ByteArray = delegate.termBytes()

    override fun docFreq(): Int = delegate.docFreq()

    override fun totalTermFreq(): Long = delegate.totalTermFreq()

    override fun postings(flags: Int): PostingsEnum = delegate.postings(flags)

    override fun impacts(flags: Int): ImpactsEnum = delegate.impacts(flags)

    override fun ord(): Long = delegate.ord()

    override fun seekExact(ord: Long): Unit = delegate.seekExact(ord)

    override fun termState(): TermState = delegate.termState()

    override fun seekExact(term: String, state: TermState): Unit = delegate.seekExact(term, state)

    override fun prepareSeekExact(term: String): com.oddlyclever.kucene.store.IOBooleanSupplier = delegate.prepareSeekExact(term)

    override fun preferSeekExact(): Boolean = delegate.preferSeekExact()
}

/**
 * Forwards all [PostingsEnum] operations to [delegate], matching Apache Lucene's
 * `org.apache.lucene.index.FilterLeafReader.FilterPostingsEnum`.
 */
public open class FilterPostingsEnum(
    /** Underlying [PostingsEnum] cursor. */
    protected val delegate: PostingsEnum,
) : PostingsEnum() {
    override fun docID(): Int = delegate.docID()

    override fun nextDoc(): Int = delegate.nextDoc()

    override fun advance(target: Int): Int = delegate.advance(target)

    override fun cost(): Long = delegate.cost()

    override fun freq(): Int = delegate.freq()

    override fun nextPosition(): Int = delegate.nextPosition()

    override fun startOffset(): Int = delegate.startOffset()

    override fun endOffset(): Int = delegate.endOffset()

    override fun payload(): ByteArray? = delegate.payload()
}

/**
 * Wraps another [LeafReader] forwarding every operation by default so subclasses can selectively
 * override or filter individual index views, matching Apache Lucene's
 * `org.apache.lucene.index.FilterLeafReader`.
 */
public open class FilterLeafReader(
    /** Underlying [LeafReader] delegate. */
    public val delegate: LeafReader,
) : LeafReader() {
    override val maxDoc: Int
        get() = delegate.maxDoc

    override val numDocs: Int
        get() = delegate.numDocs

    override val liveDocs: Bits?
        get() = delegate.liveDocs

    override val fieldInfos: FieldInfos
        get() = delegate.fieldInfos

    override fun terms(field: String): Terms? = delegate.terms(field)

    override fun norms(field: String): NumericDocValues? = delegate.norms(field)

    override fun storedFields(): StoredFields = delegate.storedFields()

    override fun floatVectorValues(field: String): FloatVectorValues? = delegate.floatVectorValues(field)

    override fun byteVectorValues(field: String): ByteVectorValues? = delegate.byteVectorValues(field)

    override fun float16VectorValues(field: String): Float16VectorValues? = delegate.float16VectorValues(field)

    override fun numericDocValues(field: String): NumericDocValues? = delegate.numericDocValues(field)

    override fun binaryDocValues(field: String): BinaryDocValues? = delegate.binaryDocValues(field)

    override fun sortedDocValues(field: String): SortedDocValues? = delegate.sortedDocValues(field)

    override fun sortedSetDocValues(field: String): SortedSetDocValues? = delegate.sortedSetDocValues(field)

    override fun sortedNumericDocValues(field: String): SortedNumericDocValues? =
        delegate.sortedNumericDocValues(field)

    override val primaryNumericIndexSort: PrimaryNumericIndexSort?
        get() = delegate.primaryNumericIndexSort

    override val hasBlocks: Boolean
        get() = delegate.hasBlocks

    override fun singleValuedNumericDocValues(field: String): NumericDocValues? =
        delegate.singleValuedNumericDocValues(field)

    override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? =
        delegate.longPointRange(field, minValue, maxValue)

    override fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? =
        delegate.doublePointRange(field, minValue, maxValue)

    override fun latLonPoints(
        field: String,
        boxes: List<IntArray>,
        accept: (lat: Int, lon: Int) -> Boolean,
    ): DocIdSetIterator? = delegate.latLonPoints(field, boxes, accept)

    override fun visitPoints(field: String, visit: (docId: Int, packedValue: ByteArray) -> Unit): Boolean =
        delegate.visitPoints(field, visit)

    override fun vectorGraph(field: String): VectorGraph? = delegate.vectorGraph(field)

    override fun termVectors(): TermVectors = delegate.termVectors()

    override fun pointValues(field: String): PointValues? = delegate.pointValues(field)

    override fun docValuesSkipper(field: String): DocValuesSkipper? = delegate.docValuesSkipper(field)

    override fun checkIntegrity(): Unit = delegate.checkIntegrity()

    override fun close(): Unit = delegate.close()

    public companion object {
        /** Unwraps any nested [FilterLeafReader] wrappers to return the underlying [LeafReader]. */
        public fun unwrap(reader: LeafReader): LeafReader {
            var current = reader
            while (current is FilterLeafReader) {
                current = current.delegate
            }
            return current
        }
    }
}

/**
 * Composite [IndexReader] delegating to [delegate] while optionally wrapping each segment leaf
 * via [wrapLeaf], matching Apache Lucene's `org.apache.lucene.index.FilterDirectoryReader` /
 * `FilterCodecReader`.
 */
public open class FilterIndexReader(
    /** Underlying composite [IndexReader]. */
    public val delegate: IndexReader,
    private val wrapLeaf: (LeafReader) -> LeafReader = { it },
) : IndexReader() {
    private val contexts: List<LeafReaderContext> by lazy {
        delegate.leaves().map { ctx ->
            LeafReaderContext(
                reader = wrapLeaf(ctx.reader),
                ord = ctx.ord,
                docBase = ctx.docBase,
            )
        }
    }

    override fun leaves(): List<LeafReaderContext> = contexts

    override fun doClose(): Unit = delegate.close()
}
