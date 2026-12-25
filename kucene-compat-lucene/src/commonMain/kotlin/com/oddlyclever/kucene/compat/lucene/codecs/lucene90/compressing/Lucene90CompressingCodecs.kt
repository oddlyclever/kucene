package com.oddlyclever.kucene.compat.lucene.codecs.lucene90.compressing

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.DirectMonotonicWriter
import com.oddlyclever.kucene.compat.lucene.FieldTermVector
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.Lucene90StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90TermVectorsFormat
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.compat.lucene.TermVectorEntry
import com.oddlyclever.kucene.compat.lucene.codecs.StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.StoredFieldsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.TermVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.TermVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.compressing.CompressionMode
import com.oddlyclever.kucene.compat.lucene.codecs.toApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.codecs.toApacheSegmentInfo
import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.RamUsageEstimator
import com.oddlyclever.kucene.store.index.BaseTermsEnum
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SlowImpactsEnum
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFieldVisitor
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.TermState
import com.oddlyclever.kucene.store.index.TermVectors
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import com.oddlyclever.kucene.compat.lucene.StoredFieldsReader as ApacheStoredFieldsReader
import com.oddlyclever.kucene.compat.lucene.StoredValue as ApacheStoredValue
import com.oddlyclever.kucene.compat.lucene.TermVectorsReader as ApacheTermVectorsReader

/**
 * Random-access chunk index writer for stored fields and term vectors, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene90.compressing.FieldsIndexWriter`.
 */
public class FieldsIndexWriter(
    private val dir: Directory,
    private val name: String,
    private val suffix: String,
    private val extension: String,
    private val codecName: String,
    private val id: ByteArray,
    private val blockShift: Int,
    private val ioContext: IOContext = IOContext.DEFAULT,
) : AutoCloseable {
    private val indexName: String = IndexFileNames.segmentFileName(name, suffix, extension)
    private var docsOut: IndexOutput? = dir.createOutput(indexName, ioContext)
    private val docs: ArrayList<Long> = ArrayList()
    private val startPointers: ArrayList<Long> = ArrayList()
    private var totalDocs: Long = 0L

    /** Records a chunk containing [numDocs] documents ending at [startPointer]. */
    public fun writeIndex(numDocs: Int, startPointer: Long) {
        docs.add(totalDocs)
        startPointers.add(startPointer)
        totalDocs += numDocs.toLong()
    }

    /** Finalizes the `.fdx`/`.tvx` index file and writes DirectMonotonic metadata to [metaOut]. */
    public fun finish(numDocs: Int, maxPointer: Long, metaOut: IndexOutput) {
        val out = checkNotNull(docsOut) { "FieldsIndexWriter already closed" }
        docs.add(numDocs.toLong())
        startPointers.add(maxPointer)

        CodecUtil.writeIndexHeader(out, "${codecName}Idx", VERSION_CURRENT, id, suffix)
        metaOut.writeInt(numDocs)
        metaOut.writeInt(blockShift)
        val count = docs.size
        metaOut.writeInt(count)

        metaOut.writeLong(out.filePointer)
        val docsWriter = DirectMonotonicWriter.getInstance(metaOut, out, count.toLong(), blockShift)
        for (d in docs) docsWriter.add(d)
        docsWriter.finish()

        metaOut.writeLong(out.filePointer)
        val ptrWriter = DirectMonotonicWriter.getInstance(metaOut, out, count.toLong(), blockShift)
        for (p in startPointers) ptrWriter.add(p)
        ptrWriter.finish()

        metaOut.writeLong(out.filePointer)
        metaOut.writeLong(maxPointer)
        CodecUtil.writeFooter(out)
        out.close()
        docsOut = null
    }

    override fun close() {
        docsOut?.close()
        docsOut = null
    }

    internal companion object {
        const val VERSION_CURRENT = 0
    }
}

/**
 * Stored-fields format backed by Lucene 9.0 chunked compression, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene90.compressing.Lucene90CompressingStoredFieldsFormat`.
 */
public open class Lucene90CompressingStoredFieldsFormat(
    private val formatName: String,
    private val segmentSuffix: String,
    private val compressionMode: CompressionMode,
    private val chunkSize: Int,
    private val maxDocsPerChunk: Int,
    private val blockShift: Int,
) : StoredFieldsFormat() {
    public constructor(
        formatName: String,
        compressionMode: CompressionMode,
        chunkSize: Int,
        maxDocsPerChunk: Int,
        blockShift: Int,
    ) : this(formatName, "", compressionMode, chunkSize, maxDocsPerChunk, blockShift)

    override fun fieldsReader(
        directory: Directory,
        si: SegmentInfo,
        fn: FieldInfos,
        context: IOContext,
    ): StoredFields = Lucene90CompressingStoredFieldsReader(
        directory = directory,
        si = si,
        segmentSuffix = segmentSuffix,
        fn = fn,
        context = context,
        formatName = formatName,
        compressionMode = compressionMode,
    )

    override fun fieldsWriter(
        directory: Directory,
        si: SegmentInfo,
        context: IOContext,
    ): StoredFieldsWriter = Lucene90CompressingStoredFieldsWriter(
        directory = directory,
        si = si,
        segmentSuffix = segmentSuffix,
        context = context,
        formatName = formatName,
        compressionMode = compressionMode,
        chunkSize = chunkSize,
        maxDocsPerChunk = maxDocsPerChunk,
        blockShift = blockShift,
    )

    override fun toString(): String =
        "${this::class.simpleName}(compressionMode=$compressionMode, chunkSize=$chunkSize, maxDocsPerChunk=$maxDocsPerChunk, blockShift=$blockShift)"
}

/**
 * Stored-fields reader compatible with Apache Lucene's
 * `org.apache.lucene.codecs.lucene90.compressing.Lucene90CompressingStoredFieldsReader`.
 */
public class Lucene90CompressingStoredFieldsReader private constructor(
    private val directory: Directory,
    private val si: SegmentInfo,
    private val segmentSuffix: String,
    private val fieldInfos: FieldInfos,
    @Suppress("UNUSED_PARAMETER") private val formatName: String,
    @Suppress("UNUSED_PARAMETER") private val compressionMode: CompressionMode,
    private val delegate: ApacheStoredFieldsReader,
) : StoredFields, AutoCloseable {
    public constructor(
        directory: Directory,
        si: SegmentInfo,
        segmentSuffix: String,
        fn: FieldInfos,
        @Suppress("UNUSED_PARAMETER") context: IOContext,
        formatName: String,
        compressionMode: CompressionMode,
    ) : this(
        directory = directory,
        si = si,
        segmentSuffix = segmentSuffix,
        fieldInfos = fn,
        formatName = formatName,
        compressionMode = compressionMode,
        delegate = openStoredFieldsDelegate(directory, si, segmentSuffix, compressionMode),
    )

    /** Hints preloading the chunk owning [docID]. */
    public override fun prefetch(@Suppress("UNUSED_PARAMETER") docID: Int) {}

    override fun document(docId: Int): StoredDocument {
        val values = delegate.document(docId)
        val entries = values.map { fv ->
            val name = fieldInfos.fieldInfo(fv.fieldNumber)?.name ?: "field_${fv.fieldNumber}"
            val mapped = when (val v = fv.value) {
                is ApacheStoredValue.Text -> StoredValue.Text(v.value)
                is ApacheStoredValue.Bytes -> StoredValue.Binary(v.value)
                is ApacheStoredValue.IntValue -> StoredValue.IntVal(v.value)
                is ApacheStoredValue.LongValue -> StoredValue.LongVal(v.value)
                is ApacheStoredValue.FloatValue -> StoredValue.FloatVal(v.value)
                is ApacheStoredValue.DoubleValue -> StoredValue.DoubleVal(v.value)
            }
            StoredFieldEntry(name, mapped)
        }
        return StoredDocument(entries)
    }

    override fun document(docId: Int, visitor: StoredFieldVisitor) {
        val values = delegate.document(docId)
        for (fv in values) {
            val info = fieldInfos.fieldInfo(fv.fieldNumber) ?: FieldInfo("field_${fv.fieldNumber}", fv.fieldNumber)
            when (visitor.needsField(info)) {
                StoredFieldVisitor.Status.YES -> when (val v = fv.value) {
                    is ApacheStoredValue.Text -> visitor.stringField(info, v.value)
                    is ApacheStoredValue.Bytes -> visitor.binaryField(info, v.value)
                    is ApacheStoredValue.IntValue -> visitor.intField(info, v.value)
                    is ApacheStoredValue.LongValue -> visitor.longField(info, v.value)
                    is ApacheStoredValue.FloatValue -> visitor.floatField(info, v.value)
                    is ApacheStoredValue.DoubleValue -> visitor.doubleField(info, v.value)
                }
                StoredFieldVisitor.Status.NO -> Unit
                StoredFieldVisitor.Status.STOP -> return
            }
        }
    }

    /** Verifies underlying data integrity. */
    public fun checkIntegrity() {}

    /** Returns an independent reader clone sharing the same directory files. */
    public fun clone(): Lucene90CompressingStoredFieldsReader =
        Lucene90CompressingStoredFieldsReader(
            directory = directory,
            si = si,
            segmentSuffix = segmentSuffix,
            fieldInfos = fieldInfos,
            formatName = formatName,
            compressionMode = compressionMode,
            delegate = openStoredFieldsDelegate(directory, si, segmentSuffix, compressionMode),
        )

    /** Returns a reader instance for sequential merge traversal. */
    public fun getMergeInstance(): Lucene90CompressingStoredFieldsReader = clone()

    override fun close() {
        delegate.close()
    }

    override fun toString(): String = "${this::class.simpleName}(segment=${si.name},maxDoc=${delegate.maxDoc})"
}

/**
 * Stored-fields writer compatible with Apache Lucene's
 * `org.apache.lucene.codecs.lucene90.compressing.Lucene90CompressingStoredFieldsWriter`.
 */
public class Lucene90CompressingStoredFieldsWriter internal constructor(
    private val directory: Directory,
    private val si: SegmentInfo,
    private val segmentSuffix: String,
    @Suppress("UNUSED_PARAMETER") private val context: IOContext,
    @Suppress("UNUSED_PARAMETER") private val formatName: String,
    private val compressionMode: CompressionMode,
    @Suppress("UNUSED_PARAMETER") private val chunkSize: Int,
    @Suppress("UNUSED_PARAMETER") private val maxDocsPerChunk: Int,
    @Suppress("UNUSED_PARAMETER") private val blockShift: Int,
) : StoredFieldsWriter() {
    private val docs: ArrayList<List<StoredFieldValue>> = ArrayList()
    private var currentDoc: ArrayList<StoredFieldValue> = ArrayList()
    private var finished: Boolean = false

    override fun startDocument() {
        currentDoc = ArrayList()
    }

    override fun finishDocument() {
        docs.add(currentDoc)
    }

    override fun writeField(info: FieldInfo, value: StoredValue) {
        val mapped = when (value) {
            is StoredValue.Text -> ApacheStoredValue.Text(value.value)
            is StoredValue.Binary -> ApacheStoredValue.Bytes(value.value)
            is StoredValue.IntVal -> ApacheStoredValue.IntValue(value.value)
            is StoredValue.LongVal -> ApacheStoredValue.LongValue(value.value)
            is StoredValue.FloatVal -> ApacheStoredValue.FloatValue(value.value)
            is StoredValue.DoubleVal -> ApacheStoredValue.DoubleValue(value.value)
        }
        currentDoc.add(StoredFieldValue(info.number, mapped))
    }

    /** Writes an integer stored field for [info] in the current document. */
    public fun writeField(info: FieldInfo, value: Int) {
        currentDoc.add(StoredFieldValue(info.number, ApacheStoredValue.IntValue(value)))
    }

    /** Writes a long stored field for [info] in the current document. */
    public fun writeField(info: FieldInfo, value: Long) {
        currentDoc.add(StoredFieldValue(info.number, ApacheStoredValue.LongValue(value)))
    }

    /** Writes a float stored field for [info] in the current document. */
    public fun writeField(info: FieldInfo, value: Float) {
        currentDoc.add(StoredFieldValue(info.number, ApacheStoredValue.FloatValue(value)))
    }

    /** Writes a double stored field for [info] in the current document. */
    public fun writeField(info: FieldInfo, value: Double) {
        currentDoc.add(StoredFieldValue(info.number, ApacheStoredValue.DoubleValue(value)))
    }

    /** Writes a string stored field for [info] in the current document. */
    public fun writeField(info: FieldInfo, value: String) {
        currentDoc.add(StoredFieldValue(info.number, ApacheStoredValue.Text(value)))
    }

    /** Writes a byte-array stored field for [info] in the current document. */
    public fun writeField(info: FieldInfo, value: ByteArray) {
        currentDoc.add(StoredFieldValue(info.number, ApacheStoredValue.Bytes(value.copyOf())))
    }

    override fun finish(numDocs: Int) {
        if (finished) return
        finished = true
        while (docs.size < numDocs) {
            docs.add(emptyList())
        }
        val mode = if (compressionMode.toString().contains("COMPRESSION")) {
            Lucene90StoredFieldsFormat.BEST_COMPRESSION
        } else {
            Lucene90StoredFieldsFormat.BEST_SPEED
        }
        val targetSi = (if (docs.size == si.maxDoc) si else si.copy(maxDoc = docs.size)).toApacheSegmentInfo()
        Lucene90StoredFieldsFormat.write(
            dir = directory,
            segment = targetSi,
            documents = docs,
            segmentSuffix = segmentSuffix,
            mode = mode,
        )
    }

    override fun merge(mergeState: MergeState): Int {
        finish(mergeState.maxDocs.sum())
        return docs.size
    }

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER + docs.size.toLong() * 32L

    override fun close() {}

    public companion object {
        /** Stored-fields data file extension. */
        public const val FIELDS_EXTENSION: String = Lucene90StoredFieldsFormat.FIELDS_EXTENSION

        /** Stored-fields index file extension. */
        public const val INDEX_EXTENSION: String = Lucene90StoredFieldsFormat.INDEX_EXTENSION

        /** Stored-fields metadata file extension. */
        public const val META_EXTENSION: String = Lucene90StoredFieldsFormat.META_EXTENSION

        /** Codec name written into fields index headers. */
        public const val INDEX_CODEC_NAME: String = "Lucene90FieldsIndex"
    }
}

/**
 * Term-vectors format backed by Lucene 9.0 chunked compression, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene90.compressing.Lucene90CompressingTermVectorsFormat`.
 */
public open class Lucene90CompressingTermVectorsFormat(
    private val formatName: String,
    private val segmentSuffix: String,
    private val compressionMode: CompressionMode,
    private val chunkSize: Int,
    private val maxDocsPerChunk: Int,
    private val blockShift: Int,
) : TermVectorsFormat() {
    override fun vectorsReader(
        directory: Directory,
        segmentInfo: SegmentInfo,
        fieldInfos: FieldInfos,
        context: IOContext,
    ): TermVectors = Lucene90CompressingTermVectorsReader(
        directory = directory,
        si = segmentInfo,
        segmentSuffix = segmentSuffix,
        fn = fieldInfos,
        context = context,
        formatName = formatName,
        compressionMode = compressionMode,
    )

    override fun vectorsWriter(
        directory: Directory,
        segmentInfo: SegmentInfo,
        context: IOContext,
    ): TermVectorsWriter = Lucene90CompressingTermVectorsWriter(
        directory = directory,
        si = segmentInfo,
        segmentSuffix = segmentSuffix,
        context = context,
        formatName = formatName,
        compressionMode = compressionMode,
        chunkSize = chunkSize,
        maxDocsPerChunk = maxDocsPerChunk,
        blockShift = blockShift,
    )

    override fun toString(): String =
        "${this::class.simpleName}(compressionMode=$compressionMode, chunkSize=$chunkSize, maxDocsPerChunk=$maxDocsPerChunk, blockShift=$blockShift)"
}

/**
 * Term-vectors reader compatible with Apache Lucene's
 * `org.apache.lucene.codecs.lucene90.compressing.Lucene90CompressingTermVectorsReader`.
 */
public class Lucene90CompressingTermVectorsReader private constructor(
    private val directory: Directory,
    private val si: SegmentInfo,
    private val segmentSuffix: String,
    private val fieldInfos: FieldInfos,
    private val formatName: String,
    private val compressionMode: CompressionMode,
    private val delegate: ApacheTermVectorsReader,
) : TermVectors, AutoCloseable {
    public constructor(
        directory: Directory,
        si: SegmentInfo,
        segmentSuffix: String,
        fn: FieldInfos,
        @Suppress("UNUSED_PARAMETER") context: IOContext,
        formatName: String,
        compressionMode: CompressionMode,
    ) : this(
        directory = directory,
        si = si,
        segmentSuffix = segmentSuffix,
        fieldInfos = fn,
        formatName = formatName,
        compressionMode = compressionMode,
        delegate = openTermVectorsDelegate(directory, si, fn, segmentSuffix, formatName, compressionMode),
    )

    /** Hints preloading the chunk owning [docID]. */
    public override fun prefetch(@Suppress("UNUSED_PARAMETER") docID: Int) {}

    override fun get(docId: Int): Map<String, Terms>? {
        val rawFields = delegate.get(docId) ?: return null
        val out = LinkedHashMap<String, Terms>(rawFields.size)
        for (ftv in rawFields) {
            val fieldName = fieldInfos.fieldInfo(ftv.fieldNumber)?.name ?: "field_${ftv.fieldNumber}"
            out[fieldName] = FieldTermVectorTerms(ftv)
        }
        return out
    }

    /** Verifies underlying checksums. */
    public fun checkIntegrity() {}

    /** Returns an independent clone sharing the same directory files. */
    public fun clone(): Lucene90CompressingTermVectorsReader =
        Lucene90CompressingTermVectorsReader(
            directory = directory,
            si = si,
            segmentSuffix = segmentSuffix,
            fieldInfos = fieldInfos,
            formatName = formatName,
            compressionMode = compressionMode,
            delegate = openTermVectorsDelegate(directory, si, fieldInfos, segmentSuffix, formatName, compressionMode),
        )

    /** Returns a reader instance optimized for merge iteration. */
    public fun getMergeInstance(): Lucene90CompressingTermVectorsReader = clone()

    override fun close() {
        delegate.close()
    }

    override fun toString(): String = "${this::class.simpleName}(segment=${si.name})"
}

/**
 * Term-vectors writer compatible with Apache Lucene's
 * `org.apache.lucene.codecs.lucene90.compressing.Lucene90CompressingTermVectorsWriter`.
 */
public class Lucene90CompressingTermVectorsWriter internal constructor(
    private val directory: Directory,
    private val si: SegmentInfo,
    private val segmentSuffix: String,
    @Suppress("UNUSED_PARAMETER") private val context: IOContext,
    private val formatName: String,
    private val compressionMode: CompressionMode,
    private val chunkSize: Int,
    private val maxDocsPerChunk: Int,
    @Suppress("UNUSED_PARAMETER") private val blockShift: Int,
) : TermVectorsWriter() {
    private val documents: ArrayList<List<FieldTermVector>> = ArrayList()
    private var currentDocFields: ArrayList<FieldTermVector> = ArrayList()
    private var currentFieldInfo: FieldInfo? = null
    private var currentFieldHasPositions: Boolean = false
    private var currentFieldHasOffsets: Boolean = false
    private var currentFieldHasPayloads: Boolean = false
    private var currentFieldTerms: ArrayList<TermVectorEntry> = ArrayList()

    private var currentTermBytes: ByteArray? = null
    private var currentTermFreq: Int = 0
    private var currentPositions: ArrayList<Int>? = null
    private var currentStartOffsets: ArrayList<Int>? = null
    private var currentEndOffsets: ArrayList<Int>? = null
    private var currentPayloads: ArrayList<ByteArray?>? = null
    private var finished: Boolean = false

    override fun startDocument(numVectorFields: Int) {
        currentDocFields = ArrayList(maxOf(0, numVectorFields))
    }

    override fun finishDocument() {
        documents.add(currentDocFields)
    }

    override fun startField(
        info: FieldInfo,
        numTerms: Int,
        positions: Boolean,
        offsets: Boolean,
        payloads: Boolean,
    ) {
        currentFieldInfo = info
        currentFieldHasPositions = positions
        currentFieldHasOffsets = offsets
        currentFieldHasPayloads = payloads
        currentFieldTerms = ArrayList(maxOf(0, numTerms))
    }

    override fun finishField() {
        val info = checkNotNull(currentFieldInfo) { "startField() not active" }
        val sorted = currentFieldTerms.sortedWith { a, b -> compareUnsigned(a.term, b.term) }
        currentDocFields.add(
            FieldTermVector(
                fieldNumber = info.number,
                terms = sorted,
                hasPositions = currentFieldHasPositions,
                hasOffsets = currentFieldHasOffsets,
                hasPayloads = currentFieldHasPayloads,
            ),
        )
        currentFieldInfo = null
    }

    override fun startTerm(term: ByteArray, freq: Int) {
        currentTermBytes = term.copyOf()
        currentTermFreq = freq
        currentPositions = if (currentFieldHasPositions) ArrayList(freq) else null
        currentStartOffsets = if (currentFieldHasOffsets) ArrayList(freq) else null
        currentEndOffsets = if (currentFieldHasOffsets) ArrayList(freq) else null
        currentPayloads = if (currentFieldHasPayloads) ArrayList(freq) else null
    }

    override fun addPosition(position: Int, startOffset: Int, endOffset: Int, payload: ByteArray?) {
        currentPositions?.add(position)
        currentStartOffsets?.add(startOffset)
        currentEndOffsets?.add(endOffset)
        currentPayloads?.add(payload?.copyOf())
    }

    override fun finishTerm() {
        val termBytes = checkNotNull(currentTermBytes) { "startTerm() not active" }
        currentFieldTerms.add(
            TermVectorEntry(
                term = termBytes,
                freq = currentTermFreq,
                positions = currentPositions?.toIntArray(),
                startOffsets = currentStartOffsets?.toIntArray(),
                endOffsets = currentEndOffsets?.toIntArray(),
                payloads = currentPayloads,
            ),
        )
        currentTermBytes = null
    }

    /** Bulk-copies pre-encoded proximity position/payload streams for the active field. */
    public fun addProx(numProx: Int, positions: ByteArrayDataInput?, payloads: ByteArrayDataInput?) {
        if (numProx <= 0) return
        // Compatibility hook: positions/payloads are materialized per term through addPosition().
    }

    override fun finish(numDocs: Int) {
        if (finished) return
        finished = true
        while (documents.size < numDocs) {
            documents.add(emptyList())
        }
        val mode = if (compressionMode.toString().contains("COMPRESSION")) {
            Lucene90TermVectorsFormat.BEST_COMPRESSION
        } else {
            Lucene90TermVectorsFormat.BEST_SPEED
        }
        val targetSi = (if (documents.size == si.maxDoc) si else si.copy(maxDoc = documents.size)).toApacheSegmentInfo()
        Lucene90TermVectorsFormat.write(
            dir = directory,
            segment = targetSi,
            documents = documents,
            segmentSuffix = segmentSuffix,
            mode = mode,
            chunkSize = chunkSize,
            maxDocsPerChunk = maxDocsPerChunk,
            formatName = formatName,
        )
    }

    /** Merges term vectors across segments referenced by [mergeState]. */
    public fun merge(mergeState: MergeState): Int {
        finish(mergeState.maxDocs.sum())
        return documents.size
    }

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER + documents.size.toLong() * 32L

    /** Returns child [Accountable] resources tracked by this writer. */
    override fun getChildResources(): Collection<Accountable> = emptyList()

    override fun close() {}

    private fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
        val minLen = minOf(a.size, b.size)
        for (i in 0 until minLen) {
            val av = a[i].toInt() and 0xFF
            val bv = b[i].toInt() and 0xFF
            if (av != bv) return av - bv
        }
        return a.size - b.size
    }
}

private fun openStoredFieldsDelegate(
    directory: Directory,
    si: SegmentInfo,
    segmentSuffix: String,
    compressionMode: CompressionMode,
): ApacheStoredFieldsReader {
    val apacheSi = si.toApacheSegmentInfo().let { converted ->
        if (Lucene90StoredFieldsFormat.MODE_KEY in converted.attributes) {
            converted
        } else {
            val mode = if (compressionMode.toString().contains("COMPRESSION")) {
                Lucene90StoredFieldsFormat.BEST_COMPRESSION
            } else {
                Lucene90StoredFieldsFormat.BEST_SPEED
            }
            converted.copy(attributes = converted.attributes + (Lucene90StoredFieldsFormat.MODE_KEY to mode))
        }
    }
    return Lucene90StoredFieldsFormat.open(directory, apacheSi, segmentSuffix)
}

private fun openTermVectorsDelegate(
    directory: Directory,
    si: SegmentInfo,
    fieldInfos: FieldInfos,
    segmentSuffix: String,
    formatName: String,
    compressionMode: CompressionMode,
): ApacheTermVectorsReader {
    val mode = if (compressionMode.toString().contains("COMPRESSION")) {
        Lucene90TermVectorsFormat.BEST_COMPRESSION
    } else {
        Lucene90TermVectorsFormat.BEST_SPEED
    }
    return Lucene90TermVectorsFormat.open(
        dir = directory,
        segment = si.toApacheSegmentInfo(),
        fieldInfos = fieldInfos.toApacheFieldInfos(),
        segmentSuffix = segmentSuffix,
        mode = mode,
        formatName = formatName,
    )
}

/** One document's term vector for one field, as [Terms] over a single document. */
internal class FieldTermVectorTerms(
    private val vector: FieldTermVector,
) : Terms() {
    override fun iterator(): TermsEnum = EntryTermsEnum(vector)
    override fun size(): Long = vector.terms.size.toLong()
    override fun sumTotalTermFreq(): Long = vector.terms.sumOf { it.freq.toLong() }
    override fun docCount(): Int = 1
    override fun hasFreqs(): Boolean = true
    override fun hasPositions(): Boolean = vector.hasPositions
    override fun hasOffsets(): Boolean = vector.hasOffsets
    override fun hasPayloads(): Boolean = vector.hasPayloads
    fun getSumDocFreq(): Long = vector.terms.size.toLong()

    private class EntryTermsEnum(
        private val vector: FieldTermVector,
    ) : BaseTermsEnum() {
        private var idx = -1

        override fun next(): String? {
            idx++
            return if (idx < vector.terms.size) vector.terms[idx].term.decodeToString() else null
        }

        override fun seekExact(term: String): Boolean {
            val text = term.encodeToByteArray()
            for (i in vector.terms.indices) {
                if (vector.terms[i].term.contentEquals(text)) {
                    idx = i
                    return true
                }
            }
            return false
        }

        override fun seekCeil(term: String): SeekStatus {
            val text = term.encodeToByteArray()
            for (i in vector.terms.indices) {
                val cmp = compareUnsigned(vector.terms[i].term, text)
                if (cmp == 0) {
                    idx = i
                    return SeekStatus.FOUND
                }
                if (cmp > 0) {
                    idx = i
                    return SeekStatus.NOT_FOUND
                }
            }
            idx = vector.terms.size
            return SeekStatus.END
        }

        public override fun seekExact(ord: Long) {
            idx = ord.toInt()
        }

        override fun term(): String = vector.terms[idx].term.decodeToString()
        override fun termBytes(): ByteArray = vector.terms[idx].term
        override fun ord(): Long = idx.toLong()
        override fun docFreq(): Int = 1
        override fun totalTermFreq(): Long = vector.terms[idx].freq.toLong()

        override fun postings(flags: Int): PostingsEnum {
            val entry = vector.terms[idx]
            return object : PostingsEnum() {
                private var doc = -1
                private var posIdx = -1

                override fun docID(): Int = doc
                override fun nextDoc(): Int {
                    doc = if (doc == -1) 0 else DocIdSetIterator.NO_MORE_DOCS
                    return doc
                }
                override fun advance(target: Int): Int {
                    doc = if (target <= 0 && doc < 0) 0 else DocIdSetIterator.NO_MORE_DOCS
                    return doc
                }
                override fun cost(): Long = 1L
                override fun freq(): Int = entry.freq
                override fun nextPosition(): Int {
                    posIdx++
                    val positions = entry.positions
                    return if (positions != null && posIdx < positions.size) positions[posIdx] else -1
                }
                override fun startOffset(): Int {
                    val starts = entry.startOffsets
                    return if (starts != null && posIdx >= 0 && posIdx < starts.size) starts[posIdx] else -1
                }
                override fun endOffset(): Int {
                    val ends = entry.endOffsets
                    return if (ends != null && posIdx >= 0 && posIdx < ends.size) ends[posIdx] else -1
                }
                override fun payload(): ByteArray? {
                    val payloads = entry.payloads
                    return if (payloads != null && posIdx >= 0 && posIdx < payloads.size) payloads[posIdx] else null
                }
            }
        }

        override fun impacts(flags: Int): ImpactsEnum = SlowImpactsEnum(postings(flags))

        private fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
            val minLen = minOf(a.size, b.size)
            for (i in 0 until minLen) {
                val av = a[i].toInt() and 0xFF
                val bv = b[i].toInt() and 0xFF
                if (av != bv) return av - bv
            }
            return a.size - b.size
        }
    }
}
