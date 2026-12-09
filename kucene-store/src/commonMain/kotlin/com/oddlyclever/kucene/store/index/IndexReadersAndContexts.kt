package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.Directory

/**
 * Contiguous slice range within a multi-reader array (`start`, `length`, `readerIndex`), matching
 * Apache Lucene's `org.apache.lucene.index.ReaderSlice`.
 */
public data class ReaderSlice(
    /** First global document ID owned by this sub-reader slice. */
    public val start: Int,
    /** Number of documents covered by this sub-reader slice. */
    public val length: Int,
    /** Zero-based index of the sub-reader in the parent array. */
    public val readerIndex: Int,
) {
    public companion object {
        /** Shared empty [ReaderSlice] array. */
        public val EMPTY_ARRAY: Array<ReaderSlice> = emptyArray()
    }
}

/**
 * Hierarchical context node representing a node in an [IndexReader] tree, matching Apache
 * Lucene's `org.apache.lucene.index.IndexReaderContext`.
 */
public abstract class IndexReaderContext internal constructor(
    /** Parent composite context, or `null` at the root. */
    public val parent: CompositeReaderContext?,
    /** `true` if this context is the root of the reader hierarchy. */
    public val isTopLevel: Boolean,
    /** Starting document ID relative to [parent]. */
    public val docBaseInParent: Int,
    /** Ordinal index within [parent]'s children list. */
    public val ordInParent: Int,
) {
    /** Returns the [IndexReader] represented by this context node. */
    public abstract fun reader(): IndexReader

    /** Returns all flattened leaf [LeafReaderContext]s beneath this node. */
    public abstract fun leaves(): List<LeafReaderContext>

    /** Returns direct child contexts for composite nodes, or `null` for leaves. */
    public abstract fun children(): List<IndexReaderContext>?
}

/**
 * [IndexReaderContext] node for a [CompositeReader], matching Apache Lucene's
 * `org.apache.lucene.index.CompositeReaderContext`.
 */
public class CompositeReaderContext private constructor(
    parent: CompositeReaderContext?,
    private val readerValue: CompositeReader,
    docBaseInParent: Int,
    ordInParent: Int,
    private val childrenList: List<IndexReaderContext>,
    private val leavesList: List<LeafReaderContext>,
) : IndexReaderContext(
    parent = parent,
    isTopLevel = parent == null,
    docBaseInParent = docBaseInParent,
    ordInParent = ordInParent,
) {
    override fun reader(): CompositeReader = readerValue

    override fun leaves(): List<LeafReaderContext> = leavesList

    override fun children(): List<IndexReaderContext> = childrenList

    public companion object {
        /** Builds the complete [CompositeReaderContext] tree rooted at [reader]. */
        public fun create(reader: CompositeReader): CompositeReaderContext {
            val allLeaves = ArrayList<LeafReaderContext>()
            var docBase = 0
            val children = ArrayList<IndexReaderContext>()
            val root = CompositeReaderContext(
                parent = null,
                readerValue = reader,
                docBaseInParent = 0,
                ordInParent = 0,
                childrenList = children,
                leavesList = allLeaves,
            )
            for ((ord, sub) in reader.getSequentialSubReaders().withIndex()) {
                when (sub) {
                    is CompositeReader -> {
                        val subCtx = create(sub)
                        for (leaf in subCtx.leaves()) {
                            allLeaves.add(LeafReaderContext(leaf.reader, allLeaves.size, docBase + leaf.docBase))
                        }
                        children.add(subCtx)
                        docBase += sub.maxDoc
                    }
                    else -> {
                        val subLeaves = sub.leaves()
                        val nodeLeaves = ArrayList<LeafReaderContext>(subLeaves.size)
                        for (leaf in subLeaves) {
                            val shifted = LeafReaderContext(leaf.reader, allLeaves.size, docBase)
                            allLeaves.add(shifted)
                            nodeLeaves.add(shifted)
                            docBase += leaf.reader.maxDoc
                        }
                        children.add(
                            LeafNodeContext(
                                parent = root,
                                readerValue = sub,
                                docBaseInParent = docBase - nodeLeaves.sumOf { it.reader.maxDoc },
                                ordInParent = ord,
                                leavesList = nodeLeaves,
                            ),
                        )
                    }
                }
            }
            return root
        }

        private class LeafNodeContext(
            parent: CompositeReaderContext?,
            private val readerValue: IndexReader,
            docBaseInParent: Int,
            ordInParent: Int,
            private val leavesList: List<LeafReaderContext>,
        ) : IndexReaderContext(
            parent = parent,
            isTopLevel = false,
            docBaseInParent = docBaseInParent,
            ordInParent = ordInParent,
        ) {
            override fun reader(): IndexReader = readerValue
            override fun leaves(): List<LeafReaderContext> = leavesList
            override fun children(): List<IndexReaderContext>? = null
        }
    }
}

/**
 * [IndexReader] composed recursively of ordered sub-readers, matching Apache Lucene's
 * `org.apache.lucene.index.CompositeReader`.
 */
public abstract class CompositeReader : IndexReader() {
    /** Returns the immediate child sub-readers in document-ID order. */
    public abstract fun getSequentialSubReaders(): List<IndexReader>

    /** Returns the [CompositeReaderContext] tree rooted at this reader. */
    public open fun getContext(): CompositeReaderContext = CompositeReaderContext.create(this)

    override fun leaves(): List<LeafReaderContext> {
        val result = ArrayList<LeafReaderContext>()
        var docBase = 0
        for (sub in getSequentialSubReaders()) {
            for (leaf in sub.leaves()) {
                result.add(LeafReaderContext(leaf.reader, result.size, docBase))
                docBase += leaf.reader.maxDoc
            }
        }
        return result
    }
}

/**
 * Base class for [CompositeReader]s maintaining fixed [starts] boundaries across typed child
 * readers, matching Apache Lucene's `org.apache.lucene.index.BaseCompositeReader`.
 */
public abstract class BaseCompositeReader<R : IndexReader>(
    /** Sequential sub-readers wrapped by this composite reader. */
    protected val subReaders: List<R>,
) : CompositeReader() {
    private val starts: IntArray = IntArray(subReaders.size + 1).also { s ->
        var acc = 0
        for (i in subReaders.indices) {
            s[i] = acc
            acc += subReaders[i].maxDoc
        }
        s[subReaders.size] = acc
    }

    private val totalMaxDoc: Int = starts[subReaders.size]
    private val totalNumDocs: Int = subReaders.sumOf { it.numDocs }

    override val maxDoc: Int
        get() = totalMaxDoc

    override val numDocs: Int
        get() = totalNumDocs

    override fun getSequentialSubReaders(): List<R> = subReaders

    /** Binary searches [starts] to find the sub-reader index containing global [docID]. */
    protected fun readerIndex(docID: Int): Int {
        require(docID in 0 until totalMaxDoc) { "docID must be in 0 until $totalMaxDoc (got $docID)" }
        var lo = 0
        var hi = subReaders.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= docID) {
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return hi
    }

    /** Returns the starting global docBase for child reader [readerIndex]. */
    protected fun readerBase(readerIndex: Int): Int = starts[readerIndex]

    /** Returns total document frequency across all leaf readers for `(field, term)`. */
    public open fun docFreq(field: String, term: String): Int =
        leaves().sumOf { it.reader.terms(field)?.iterator()?.let { te -> if (te.seekExact(term)) te.docFreq() else 0 } ?: 0 }

    /** Returns total term frequency across all leaf readers for `(field, term)`. */
    public open fun totalTermFreq(field: String, term: String): Long =
        leaves().sumOf { it.reader.terms(field)?.iterator()?.let { te -> if (te.seekExact(term)) te.totalTermFreq() else 0L } ?: 0L }

    override fun close() {
        var firstError: Throwable? = null
        for (sub in subReaders) {
            try {
                sub.close()
            } catch (t: Throwable) {
                if (firstError == null) firstError = t else firstError.addSuppressed(t)
            }
        }
        if (firstError != null) throw firstError
    }
}

/**
 * Composite reader backed by a Lucene [Directory] supporting version checks and NRT reopening,
 * matching Apache Lucene's `org.apache.lucene.index.DirectoryReader`.
 */
public abstract class DirectoryReader protected constructor(
    /** Directory from which segment readers were opened. */
    protected val dir: Directory,
    segmentReaders: List<LeafReader>,
) : BaseCompositeReader<IndexReader>(
    segmentReaders.map { leaf -> LeafAsIndexReader(leaf) },
) {
    /** Wrapper exposing a [LeafReader] directly through [IndexReader] child slot. */
    private class LeafAsIndexReader(val leaf: LeafReader) : IndexReader() {
        private val single = listOf(LeafReaderContext(leaf, 0, 0))
        override val maxDoc: Int get() = leaf.maxDoc
        override val numDocs: Int get() = leaf.numDocs
        override fun leaves(): List<LeafReaderContext> = single
        override fun close(): Unit = leaf.close()
    }

    /** Wrapped [LeafReader] sub-readers in segment order. */
    private val leafReaders: List<LeafReader> = segmentReaders

    /** Returns the [Directory] containing the index read by this reader. */
    public fun directory(): Directory = dir

    /** Returns the sequential leaf segment readers contained in this [DirectoryReader]. */
    public fun getSegmentReaders(): List<LeafReader> = leafReaders

    /** Returns the commit/index version recorded by this reader. */
    public abstract fun getVersion(): Long

    /** Returns `true` if no newer commit has been written since this reader opened. */
    public abstract fun isCurrent(): Boolean

    /** Reopens if a newer commit or update exists, or returns `null` if unchanged. */
    protected open fun doOpenIfChanged(): DirectoryReader? = null

    public companion object {
        /** Reopens [oldReader] if changes exist in the underlying directory, or returns `null`. */
        public fun openIfChanged(oldReader: DirectoryReader): DirectoryReader? =
            oldReader.doOpenIfChanged()

        /** Returns `true` if the [directory] appears to contain an initialized segment commit file. */
        public fun indexExists(directory: Directory): Boolean =
            directory.listAll().any { name ->
                name.startsWith("segments_") || name.endsWith(".kseg")
            }
    }
}

/**
 * Standard immutable [DirectoryReader] implementation over segment [LeafReader]s with commit
 * version tracking and optional reopen callback, matching Apache Lucene's
 * `org.apache.lucene.index.StandardDirectoryReader`.
 */
public open class StandardDirectoryReader(
    directory: Directory,
    readers: List<LeafReader>,
    private val version: Long = 0L,
    private val currentCheck: () -> Boolean = { true },
    private val reopenHandler: ((StandardDirectoryReader) -> DirectoryReader?)? = null,
) : DirectoryReader(directory, readers) {
    override fun getVersion(): Long = version

    override fun isCurrent(): Boolean = currentCheck()

    override fun doOpenIfChanged(): DirectoryReader? = reopenHandler?.invoke(this)
}

/**
 * Wrapper around a [DirectoryReader] transforming every leaf segment via [SubReaderWrapper],
 * matching Apache Lucene's `org.apache.lucene.index.FilterDirectoryReader`.
 */
public open class FilterDirectoryReader protected constructor(
    /** Wrapped underlying [DirectoryReader]. */
    protected val inReader: DirectoryReader,
    wrappedLeaves: List<LeafReader>,
) : DirectoryReader(inReader.directory(), wrappedLeaves) {
    public constructor(
        inReader: DirectoryReader,
        wrapper: SubReaderWrapper,
    ) : this(inReader, inReader.leaves().map { wrapper.wrap(it.reader) })

    /** Factory wrapping each individual [LeafReader] of a [DirectoryReader]. */
    public abstract class SubReaderWrapper {
        /** Returns a wrapped [LeafReader] for [reader]. */
        public abstract fun wrap(reader: LeafReader): LeafReader
    }

    override fun getVersion(): Long = inReader.getVersion()

    override fun isCurrent(): Boolean = inReader.isCurrent()

    /** Returns the delegate [DirectoryReader] wrapped by this filter. */
    public fun getDelegate(): DirectoryReader = inReader

    override fun close() {
        inReader.close()
    }

    public companion object {
        /** Unwraps nested [FilterDirectoryReader] instances to obtain the base [DirectoryReader]. */
        public fun unwrap(reader: DirectoryReader): DirectoryReader {
            var cur = reader
            while (cur is FilterDirectoryReader) {
                cur = cur.getDelegate()
            }
            return cur
        }
    }
}

/**
 * [FilterDirectoryReader] masking documents that carry a soft-delete marker in doc-values [field]
 * by adjusting per-leaf [LeafReader.liveDocs] and [LeafReader.numDocs], matching Apache Lucene's
 * `org.apache.lucene.index.SoftDeletesDirectoryReaderWrapper`.
 */
public open class SoftDeletesDirectoryReaderWrapper(
    inReader: DirectoryReader,
    /** Doc-values field name whose presence marks a document as soft-deleted. */
    public val field: String,
) : FilterDirectoryReader(inReader, SoftDeletesSubReaderWrapper(field)) {

    private class SoftDeletesSubReaderWrapper(
        private val field: String,
    ) : SubReaderWrapper() {
        override fun wrap(reader: LeafReader): LeafReader {
            val fieldInfo = reader.fieldInfos.fieldInfo(field) ?: return reader
            if (fieldInfo.docValuesType == DocValuesType.NONE) return reader
            val docIdSet: DocIdSetIterator = when (fieldInfo.docValuesType) {
                DocValuesType.NUMERIC -> reader.numericDocValues(field)
                DocValuesType.BINARY -> reader.binaryDocValues(field)
                DocValuesType.SORTED -> reader.sortedDocValues(field)
                DocValuesType.SORTED_NUMERIC -> reader.sortedNumericDocValues(field)
                DocValuesType.SORTED_SET -> reader.sortedSetDocValues(field)
                DocValuesType.NONE -> null
            } ?: return reader

            val maxDoc = reader.maxDoc
            val hardLive = reader.liveDocs
            val softLive = FixedBitSet(maxOf(1, maxDoc))
            for (d in 0 until maxDoc) {
                if (hardLive == null || hardLive.get(d)) {
                    softLive.set(d)
                }
            }
            var newlyDeleted = 0
            var doc = docIdSet.nextDoc()
            while (doc != DocIdSetIterator.NO_MORE_DOCS) {
                if (doc in 0 until maxDoc && softLive.get(doc)) {
                    softLive.clear(doc)
                    newlyDeleted++
                }
                doc = docIdSet.nextDoc()
            }
            if (newlyDeleted == 0) return reader
            return SoftDeletesLeafReader(reader, softLive, maxOf(0, reader.numDocs - newlyDeleted))
        }
    }

    private class SoftDeletesLeafReader(
        delegate: LeafReader,
        private val combinedLiveDocs: Bits,
        private val adjustedNumDocs: Int,
    ) : FilterLeafReader(delegate) {
        override val liveDocs: Bits get() = combinedLiveDocs
        override val numDocs: Int get() = adjustedNumDocs
    }
}

/**
 * [LeafReader] backed by codec-level producers exposing [Fields] and integrity verification,
 * matching Apache Lucene's `org.apache.lucene.index.CodecReader`.
 */
public abstract class CodecReader : LeafReader() {
    /** Verifies checksums and structural integrity across codec files for this segment. */
    public open fun checkIntegrity() {}

    /** Returns the [Fields] dictionary for this segment, if available. */
    public open fun fields(): Fields? = null
}

/**
 * [CodecReader] forwarding all operations to [inReader], matching Apache Lucene's
 * `org.apache.lucene.index.FilterCodecReader`.
 */
public open class FilterCodecReader(
    /** Underlying [CodecReader] delegate. */
    protected val inReader: CodecReader,
) : CodecReader() {
    override val maxDoc: Int get() = inReader.maxDoc
    override val numDocs: Int get() = inReader.numDocs
    override val liveDocs: Bits? get() = inReader.liveDocs
    override val fieldInfos: FieldInfos get() = inReader.fieldInfos
    override val primaryNumericIndexSort: PrimaryNumericIndexSort? get() = inReader.primaryNumericIndexSort
    override val hasBlocks: Boolean get() = inReader.hasBlocks

    override fun terms(field: String): Terms? = inReader.terms(field)
    override fun norms(field: String): NumericDocValues? = inReader.norms(field)
    override fun storedFields(): StoredFields = inReader.storedFields()
    override fun floatVectorValues(field: String): FloatVectorValues? = inReader.floatVectorValues(field)
    override fun byteVectorValues(field: String): ByteVectorValues? = inReader.byteVectorValues(field)
    override fun float16VectorValues(field: String): Float16VectorValues? = inReader.float16VectorValues(field)
    override fun numericDocValues(field: String): NumericDocValues? = inReader.numericDocValues(field)
    override fun binaryDocValues(field: String): BinaryDocValues? = inReader.binaryDocValues(field)
    override fun sortedDocValues(field: String): SortedDocValues? = inReader.sortedDocValues(field)
    override fun sortedSetDocValues(field: String): SortedSetDocValues? = inReader.sortedSetDocValues(field)
    override fun sortedNumericDocValues(field: String): SortedNumericDocValues? = inReader.sortedNumericDocValues(field)
    override fun singleValuedNumericDocValues(field: String): NumericDocValues? = inReader.singleValuedNumericDocValues(field)
    override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? =
        inReader.longPointRange(field, minValue, maxValue)
    override fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? =
        inReader.doublePointRange(field, minValue, maxValue)
    override fun latLonPoints(
        field: String,
        boxes: List<IntArray>,
        accept: (lat: Int, lon: Int) -> Boolean,
    ): DocIdSetIterator? = inReader.latLonPoints(field, boxes, accept)
    override fun visitPoints(field: String, visit: (docId: Int, packedValue: ByteArray) -> Unit): Boolean =
        inReader.visitPoints(field, visit)
    override fun vectorGraph(field: String): VectorGraph? = inReader.vectorGraph(field)
    override fun termVectors(): TermVectors = inReader.termVectors()
    override fun checkIntegrity(): Unit = inReader.checkIntegrity()
    override fun fields(): Fields? = inReader.fields()
    override fun close(): Unit = inReader.close()
}

/**
 * [CodecReader] over a single immutable segment described by [segmentInfo], matching Apache Lucene's
 * `org.apache.lucene.index.SegmentReader`.
 */
public open class SegmentReader(
    /** Segment commit metadata for this reader. */
    public val segmentInfo: SegmentInfo,
    private val delegate: LeafReader,
    /** Hard live-document bitset before any soft-delete filtering. */
    public val hardLiveDocs: Bits? = delegate.liveDocs,
) : CodecReader() {
    override val maxDoc: Int get() = delegate.maxDoc
    override val numDocs: Int get() = delegate.numDocs
    override val liveDocs: Bits? get() = delegate.liveDocs
    override val fieldInfos: FieldInfos get() = delegate.fieldInfos
    override val primaryNumericIndexSort: PrimaryNumericIndexSort? get() = delegate.primaryNumericIndexSort
    override val hasBlocks: Boolean get() = delegate.hasBlocks

    /** Returns the segment name from [segmentInfo]. */
    public fun getSegmentName(): String = segmentInfo.name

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
    override fun sortedNumericDocValues(field: String): SortedNumericDocValues? = delegate.sortedNumericDocValues(field)
    override fun singleValuedNumericDocValues(field: String): NumericDocValues? = delegate.singleValuedNumericDocValues(field)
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
    override fun fields(): Fields? = (delegate as? CodecReader)?.fields()
    override fun checkIntegrity() {
        (delegate as? CodecReader)?.checkIntegrity()
    }
    override fun close(): Unit = delegate.close()
}

/**
 * Adapts an arbitrary [LeafReader] into a [CodecReader], matching Apache Lucene's
 * `org.apache.lucene.index.SlowCodecReaderWrapper`.
 */
public object SlowCodecReaderWrapper {
    /** Returns [reader] unchanged if already a [CodecReader], or wraps it cleanly. */
    public fun wrap(reader: LeafReader): CodecReader =
        if (reader is CodecReader) reader else WrappedLeafCodecReader(reader)

    private class WrappedLeafCodecReader(
        private val leaf: LeafReader,
    ) : CodecReader() {
        override val maxDoc: Int get() = leaf.maxDoc
        override val numDocs: Int get() = leaf.numDocs
        override val liveDocs: Bits? get() = leaf.liveDocs
        override val fieldInfos: FieldInfos get() = leaf.fieldInfos
        override val primaryNumericIndexSort: PrimaryNumericIndexSort? get() = leaf.primaryNumericIndexSort
        override val hasBlocks: Boolean get() = leaf.hasBlocks

        override fun terms(field: String): Terms? = leaf.terms(field)
        override fun norms(field: String): NumericDocValues? = leaf.norms(field)
        override fun storedFields(): StoredFields = leaf.storedFields()
        override fun floatVectorValues(field: String): FloatVectorValues? = leaf.floatVectorValues(field)
        override fun byteVectorValues(field: String): ByteVectorValues? = leaf.byteVectorValues(field)
        override fun float16VectorValues(field: String): Float16VectorValues? = leaf.float16VectorValues(field)
        override fun numericDocValues(field: String): NumericDocValues? = leaf.numericDocValues(field)
        override fun binaryDocValues(field: String): BinaryDocValues? = leaf.binaryDocValues(field)
        override fun sortedDocValues(field: String): SortedDocValues? = leaf.sortedDocValues(field)
        override fun sortedSetDocValues(field: String): SortedSetDocValues? = leaf.sortedSetDocValues(field)
        override fun sortedNumericDocValues(field: String): SortedNumericDocValues? = leaf.sortedNumericDocValues(field)
        override fun singleValuedNumericDocValues(field: String): NumericDocValues? = leaf.singleValuedNumericDocValues(field)
        override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? =
            leaf.longPointRange(field, minValue, maxValue)
        override fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? =
            leaf.doublePointRange(field, minValue, maxValue)
        override fun latLonPoints(
            field: String,
            boxes: List<IntArray>,
            accept: (lat: Int, lon: Int) -> Boolean,
        ): DocIdSetIterator? = leaf.latLonPoints(field, boxes, accept)
        override fun visitPoints(field: String, visit: (docId: Int, packedValue: ByteArray) -> Unit): Boolean =
            leaf.visitPoints(field, visit)
        override fun vectorGraph(field: String): VectorGraph? = leaf.vectorGraph(field)
        override fun termVectors(): TermVectors = leaf.termVectors()
        override fun close(): Unit = leaf.close()
    }
}

/**
 * [FilterCodecReader] permuting document IDs according to [oldToNew] (`oldToNew[oldDoc] = newDoc`),
 * matching Apache Lucene's `org.apache.lucene.index.SortingCodecReader`.
 */
public open class SortingCodecReader(
    inReader: CodecReader,
    private val oldToNew: IntArray,
) : FilterCodecReader(inReader) {
    private val newToOld: IntArray = IntArray(inReader.maxDoc) { -1 }

    init {
        require(oldToNew.size == inReader.maxDoc) {
            "oldToNew length (${oldToNew.size}) must equal maxDoc (${inReader.maxDoc})"
        }
        for (oldDoc in oldToNew.indices) {
            val newDoc = oldToNew[oldDoc]
            require(newDoc in 0 until inReader.maxDoc && newToOld[newDoc] == -1) {
                "Invalid doc permutation at oldDoc=$oldDoc -> newDoc=$newDoc"
            }
            newToOld[newDoc] = oldDoc
        }
    }

    /** Returns the new permuted doc ID for [oldDoc]. */
    public fun oldToNew(oldDoc: Int): Int = oldToNew[oldDoc]

    /** Returns the original doc ID mapped to [newDoc]. */
    public fun newToOld(newDoc: Int): Int = newToOld[newDoc]

    override val liveDocs: Bits?
        get() {
            val inner = inReader.liveDocs ?: return null
            return object : Bits {
                override val length: Int get() = inner.length
                override fun get(index: Int): Boolean = inner.get(newToOld[index])
            }
        }

    override fun storedFields(): StoredFields {
        val inner = inReader.storedFields()
        return object : StoredFields {
            override fun document(docId: Int): StoredDocument = inner.document(newToOld[docId])
        }
    }

    override fun termVectors(): TermVectors {
        val inner = inReader.termVectors()
        return object : TermVectors {
            override fun get(docId: Int): Map<String, Terms>? = inner.get(newToOld[docId])
        }
    }

    override fun norms(field: String): NumericDocValues? {
        val inner = inReader.norms(field) ?: return null
        return sortedNumericDocValuesAdapter(inner)
    }

    override fun numericDocValues(field: String): NumericDocValues? {
        val inner = inReader.numericDocValues(field) ?: return null
        return sortedNumericDocValuesAdapter(inner)
    }

    private fun sortedNumericDocValuesAdapter(inner: NumericDocValues): NumericDocValues {
        val docs = FixedBitSet(maxOf(1, maxDoc))
        val values = LongArray(maxDoc)
        var oldDoc = inner.nextDoc()
        while (oldDoc != DocIdSetIterator.NO_MORE_DOCS) {
            val newDoc = oldToNew[oldDoc]
            docs.set(newDoc)
            values[newDoc] = inner.longValue()
            oldDoc = inner.nextDoc()
        }
        val iter = BitSetIterator(docs, docs.cardinality().toLong())
        return object : NumericDocValues() {
            private var cur = -1
            override fun docID(): Int = cur
            override fun nextDoc(): Int {
                cur = iter.nextDoc()
                return cur
            }
            override fun advance(target: Int): Int {
                cur = iter.advance(target)
                return cur
            }
            override fun cost(): Long = iter.cost()
            override fun advanceExact(target: Int): Boolean {
                val found = iter.advance(target)
                cur = found
                return found == target
            }
            override fun longValue(): Long = values[cur]
        }
    }

    override fun terms(field: String): Terms? {
        val inner = inReader.terms(field) ?: return null
        return SortingTerms(inner, oldToNew)
    }

    private class SortingTerms(
        private val delegate: Terms,
        private val oldToNew: IntArray,
    ) : Terms() {
        override fun size(): Long = delegate.size()
        override fun docCount(): Int = delegate.docCount()
        override fun sumTotalTermFreq(): Long = delegate.sumTotalTermFreq()
        override fun hasFreqs(): Boolean = delegate.hasFreqs()
        override fun hasPositions(): Boolean = delegate.hasPositions()
        override fun hasOffsets(): Boolean = delegate.hasOffsets()
        override fun hasPayloads(): Boolean = delegate.hasPayloads()

        override fun iterator(): TermsEnum {
            val innerEnum = delegate.iterator()
            return object : BaseTermsEnum() {
                override fun next(): String? = innerEnum.next()
                override fun seekCeil(term: String): SeekStatus = innerEnum.seekCeil(term)
                override fun term(): String = innerEnum.term()
                override fun termBytes(): ByteArray = innerEnum.termBytes()
                override fun docFreq(): Int = innerEnum.docFreq()
                override fun totalTermFreq(): Long = innerEnum.totalTermFreq()
                override fun postings(flags: Int): PostingsEnum =
                    wrapPostings(innerEnum.postings(flags), oldToNew)
            }
        }

        private fun wrapPostings(pe: PostingsEnum, map: IntArray): PostingsEnum {
            data class Entry(
                val doc: Int,
                val freq: Int,
                val positions: IntArray,
                val starts: IntArray,
                val ends: IntArray,
                val payloads: List<ByteArray?>,
            )
            val entries = ArrayList<Entry>()
            var oldDoc = pe.nextDoc()
            while (oldDoc != DocIdSetIterator.NO_MORE_DOCS) {
                val freq = pe.freq()
                val pos = IntArray(freq)
                val st = IntArray(freq)
                val en = IntArray(freq)
                val pay = ArrayList<ByteArray?>(freq)
                for (i in 0 until freq) {
                    pos[i] = pe.nextPosition()
                    st[i] = pe.startOffset()
                    en[i] = pe.endOffset()
                    pay.add(pe.payload()?.copyOf())
                }
                entries.add(Entry(map[oldDoc], freq, pos, st, en, pay))
                oldDoc = pe.nextDoc()
            }
            entries.sortBy { it.doc }
            return object : PostingsEnum() {
                private var idx = -1
                private var posIdx = 0
                override fun docID(): Int = when {
                    idx < 0 -> -1
                    idx >= entries.size -> NO_MORE_DOCS
                    else -> entries[idx].doc
                }
                override fun nextDoc(): Int {
                    idx++
                    posIdx = 0
                    return docID()
                }
                override fun advance(target: Int): Int {
                    while (nextDoc() < target) {}
                    return docID()
                }
                override fun cost(): Long = entries.size.toLong()
                override fun freq(): Int = entries[idx].freq
                override fun nextPosition(): Int {
                    val e = entries[idx]
                    return if (posIdx < e.positions.size) e.positions[posIdx++] else -1
                }
                override fun startOffset(): Int {
                    val e = entries[idx]
                    return if (posIdx in 1..e.starts.size) e.starts[posIdx - 1] else -1
                }
                override fun endOffset(): Int {
                    val e = entries[idx]
                    return if (posIdx in 1..e.ends.size) e.ends[posIdx - 1] else -1
                }
                override fun payload(): ByteArray? {
                    val e = entries[idx]
                    return if (posIdx in 1..e.payloads.size) e.payloads[posIdx - 1] else null
                }
            }
        }
    }
}
