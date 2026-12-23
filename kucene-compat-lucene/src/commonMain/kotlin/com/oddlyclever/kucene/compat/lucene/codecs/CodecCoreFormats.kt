package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.DocValuesType as ApacheDocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldInfo as ApacheFieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos as ApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexOptions as ApacheIndexOptions
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.NamedSPILoader
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.OrdTermState
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.TermState
import com.oddlyclever.kucene.store.index.TermVectors

/**
 * Encodes and decodes all per-segment inverted index structures (`postings`, `docValues`,
 * `storedFields`, `termVectors`, `fieldInfos`, `segmentInfo`, `norms`, `liveDocs`, `compound`,
 * `points`, and `knnVectors`), matching Apache Lucene's `org.apache.lucene.codecs.Codec`.
 *
 * Java `ClassLoader` service-reloading plumbing (`reloadCodecs`) is intentionally omitted in pure
 * Kotlin Multiplatform in favor of explicit [register].
 */
public abstract class Codec protected constructor(
    private val name: String,
) : NamedSPILoader.NamedSPI {
    override fun getName(): String = name

    /** Returns the [PostingsFormat] responsible for terms and postings. */
    public abstract fun postingsFormat(): PostingsFormat

    /** Returns the [DocValuesFormat] responsible for columnar doc values. */
    public abstract fun docValuesFormat(): DocValuesFormat

    /** Returns the [StoredFieldsFormat] responsible for stored document fields. */
    public abstract fun storedFieldsFormat(): StoredFieldsFormat

    /** Returns the [TermVectorsFormat] responsible for per-document term vectors. */
    public abstract fun termVectorsFormat(): TermVectorsFormat

    /** Returns the [FieldInfosFormat] responsible for per-segment field schemas. */
    public abstract fun fieldInfosFormat(): FieldInfosFormat

    /** Returns the [SegmentInfoFormat] responsible for `.si` segment metadata. */
    public abstract fun segmentInfoFormat(): SegmentInfoFormat

    /** Returns the [NormsFormat] responsible for field length normalization values. */
    public abstract fun normsFormat(): NormsFormat

    /** Returns the [LiveDocsFormat] responsible for deleted-document bitsets. */
    public abstract fun liveDocsFormat(): LiveDocsFormat

    /** Returns the [CompoundFormat] responsible for `.cfs`/`.cfe` compound segment packaging. */
    public abstract fun compoundFormat(): CompoundFormat

    /** Returns the [PointsFormat] responsible for BKD spatial/numeric points. */
    public abstract fun pointsFormat(): PointsFormat

    /** Returns the [KnnVectorsFormat] responsible for dense vector fields and HNSW graphs. */
    public abstract fun knnVectorsFormat(): KnnVectorsFormat

    override fun toString(): String = name

    public companion object {
        private val loader: NamedSPILoader<Codec> = NamedSPILoader()
        private var defaultCodec: Codec? = null

        /** Looks up a registered [Codec] by [name]. */
        public fun forName(name: String): Codec = loader.lookup(name)

        /** Returns the set of all registered codec names. */
        public fun availableCodecs(): Set<String> = loader.availableServices()

        /** Registers [codec] in the global SPI loader. */
        public fun register(codec: Codec) {
            loader.register(codec)
            if (defaultCodec == null) {
                defaultCodec = codec
            }
        }

        /** Returns the default [Codec], throwing if none has been registered yet. */
        public fun getDefault(): Codec =
            defaultCodec ?: throw IllegalStateException("No default Codec has been registered")

        /** Updates the default [Codec]. */
        public fun setDefault(codec: Codec) {
            register(codec)
            defaultCodec = codec
        }
    }
}

/**
 * Abstract forwarding [Codec] delegating all format lookups to [delegate], matching Apache Lucene's
 * `org.apache.lucene.codecs.FilterCodec`.
 */
public abstract class FilterCodec protected constructor(
    name: String,
    /** Underlying [Codec] delegate. */
    protected val delegate: Codec,
) : Codec(name) {
    override fun postingsFormat(): PostingsFormat = delegate.postingsFormat()
    override fun docValuesFormat(): DocValuesFormat = delegate.docValuesFormat()
    override fun storedFieldsFormat(): StoredFieldsFormat = delegate.storedFieldsFormat()
    override fun termVectorsFormat(): TermVectorsFormat = delegate.termVectorsFormat()
    override fun fieldInfosFormat(): FieldInfosFormat = delegate.fieldInfosFormat()
    override fun segmentInfoFormat(): SegmentInfoFormat = delegate.segmentInfoFormat()
    override fun normsFormat(): NormsFormat = delegate.normsFormat()
    override fun liveDocsFormat(): LiveDocsFormat = delegate.liveDocsFormat()
    override fun compoundFormat(): CompoundFormat = delegate.compoundFormat()
    override fun pointsFormat(): PointsFormat = delegate.pointsFormat()
    override fun knnVectorsFormat(): KnnVectorsFormat = delegate.knnVectorsFormat()
}

/**
 * Encodes and decodes compound `.cfs`/`.cfe` segment archives, matching Apache Lucene's
 * `org.apache.lucene.codecs.CompoundFormat`.
 */
public abstract class CompoundFormat protected constructor() {
    /** Opens a read-only compound [Directory] view over files owned by [si]. */
    public abstract fun getCompoundReader(dir: Directory, si: SegmentInfo): Directory

    /** Packs all segment files of [si] in [dir] into a compound file archive. */
    public abstract fun write(dir: Directory, si: SegmentInfo, context: IOContext)
}

/**
 * Encodes and decodes per-segment [FieldInfos] metadata, matching Apache Lucene's
 * `org.apache.lucene.codecs.FieldInfosFormat`.
 */
public abstract class FieldInfosFormat protected constructor() {
    /** Reads [FieldInfos] for [segmentInfo] (with optional [segmentSuffix]) from [directory]. */
    public abstract fun read(
        directory: Directory,
        segmentInfo: SegmentInfo,
        segmentSuffix: String,
        context: IOContext,
    ): FieldInfos

    /** Writes [infos] for [segmentInfo] (with optional [segmentSuffix]) to [directory]. */
    public abstract fun write(
        directory: Directory,
        segmentInfo: SegmentInfo,
        segmentSuffix: String,
        infos: FieldInfos,
        context: IOContext,
    )
}

/**
 * Encodes and decodes `.si` [SegmentInfo] metadata files, matching Apache Lucene's
 * `org.apache.lucene.codecs.SegmentInfoFormat`.
 */
public abstract class SegmentInfoFormat protected constructor() {
    /** Reads [SegmentInfo] for [segmentName] validating [segmentID]. */
    public abstract fun read(
        directory: Directory,
        segmentName: String,
        segmentID: ByteArray,
        context: IOContext,
    ): SegmentInfo

    /** Persists [info] into [dir]. */
    public abstract fun write(dir: Directory, info: SegmentInfo, context: IOContext)
}

/**
 * Encodes and decodes live-document tombstone bitsets, matching Apache Lucene's
 * `org.apache.lucene.codecs.LiveDocsFormat`.
 */
public abstract class LiveDocsFormat protected constructor() {
    /** Reads live documents bitset for segment [info] under deletion generation [delGen]. */
    public abstract fun readLiveDocs(
        dir: Directory,
        info: SegmentInfo,
        delGen: Long,
        context: IOContext,
    ): Bits

    /** Persists live documents [bits] tracking [newDelCount] new deletions for segment [info]. */
    public abstract fun writeLiveDocs(
        bits: Bits,
        dir: Directory,
        info: SegmentInfo,
        newDelCount: Int,
        delGen: Long,
        context: IOContext,
    )

    /** Appends live-doc file names for [info] to [files]. */
    public abstract fun files(info: SegmentInfo, delGen: Long, files: MutableCollection<String>)
}

/**
 * Encodes and decodes stored document fields, matching Apache Lucene's
 * `org.apache.lucene.codecs.StoredFieldsFormat`.
 */
public abstract class StoredFieldsFormat protected constructor() {
    /** Opens a [StoredFields] reader for segment [si] using [fn]. */
    public abstract fun fieldsReader(
        directory: Directory,
        si: SegmentInfo,
        fn: FieldInfos,
        context: IOContext,
    ): StoredFields

    /** Opens a [StoredFieldsWriter] writing stored fields for segment [si]. */
    public abstract fun fieldsWriter(
        directory: Directory,
        si: SegmentInfo,
        context: IOContext,
    ): StoredFieldsWriter
}

/**
 * Streaming writer persisting document stored fields, matching Apache Lucene's
 * `org.apache.lucene.codecs.StoredFieldsWriter` (`close` is inherited from `AutoCloseable`, and
 * `MergeVisitor` is replaced by [writeField] over [StoredValue]).
 */
public abstract class StoredFieldsWriter protected constructor() : AutoCloseable, Accountable {
    /** Begins writing stored fields for the next document. */
    public abstract fun startDocument()

    /** Completes writing stored fields for the current document. */
    public open fun finishDocument() {}

    /** Writes a stored [value] belonging to [info] in the current document. */
    public abstract fun writeField(info: FieldInfo, value: StoredValue)

    /** Finalizes writing after [numDocs] documents have been emitted. */
    public abstract fun finish(numDocs: Int)

    /** Copies stored fields across segments referenced by [mergeState], returning total docs merged. */
    public open fun merge(mergeState: MergeState): Int {
        val total = mergeState.maxDocs.sum()
        finish(total)
        return total
    }
}

/**
 * Encodes and decodes per-document term vectors, matching Apache Lucene's
 * `org.apache.lucene.codecs.TermVectorsFormat`.
 */
public abstract class TermVectorsFormat protected constructor() {
    /** Opens a [TermVectors] reader for [segmentInfo]. */
    public abstract fun vectorsReader(
        directory: Directory,
        segmentInfo: SegmentInfo,
        fieldInfos: FieldInfos,
        context: IOContext,
    ): TermVectors

    /** Opens a [TermVectorsWriter] writing term vectors for [segmentInfo]. */
    public abstract fun vectorsWriter(
        directory: Directory,
        segmentInfo: SegmentInfo,
        context: IOContext,
    ): TermVectorsWriter
}

/**
 * Streaming writer persisting per-document term vectors, matching Apache Lucene's
 * `org.apache.lucene.codecs.TermVectorsWriter`.
 */
public abstract class TermVectorsWriter protected constructor() : AutoCloseable, Accountable {
    /** Begins writing term vectors for a document containing [numVectorFields] vector fields. */
    public abstract fun startDocument(numVectorFields: Int)

    /** Completes writing term vectors for the current document. */
    public open fun finishDocument() {}

    /** Begins writing terms for [info]. */
    public abstract fun startField(
        info: FieldInfo,
        numTerms: Int,
        positions: Boolean,
        offsets: Boolean,
        payloads: Boolean,
    )

    /** Completes the current field's term vectors. */
    public open fun finishField() {}

    /** Begins writing positions/offsets for [term] occurring [freq] times in the current doc. */
    public abstract fun startTerm(term: ByteArray, freq: Int)

    /** Completes the current term's postings data. */
    public open fun finishTerm() {}

    /** Records a position occurrence with optional character offsets and [payload]. */
    public abstract fun addPosition(
        position: Int,
        startOffset: Int,
        endOffset: Int,
        payload: ByteArray?,
    )

    /** Appends prox-stream data in bulk, matching Lucene's `TermVectorsWriter.addProx`. */
    public open fun addProx(numProx: Int, positions: DataInput?, offsets: DataInput?) {}

    /** Finalizes writing after [numDocs] documents have been emitted. */
    public abstract fun finish(numDocs: Int)
}

/**
 * Term dictionary pointer state storing block-tree term statistics and file pointer, matching
 * Apache Lucene's `org.apache.lucene.codecs.BlockTermState`.
 */
public open class BlockTermState protected constructor() : OrdTermState() {
    /** Number of documents containing this term. */
    public var docFreq: Int = 0

    /** Cumulative term occurrences across documents in this segment. */
    public var totalTermFreq: Long = 0L

    /** Ordinal position within the current terms block. */
    public var termBlockOrd: Int = 0

    /** Starting byte offset of the block owning this term. */
    public var blockFilePointer: Long = 0L

    public companion object {
        /** Creates a new initialized [BlockTermState]. */
        public fun create(): BlockTermState = BlockTermState()
    }

    override fun copyFrom(other: TermState) {
        require(other is BlockTermState) { "can not copy from ${other::class.simpleName}" }
        super.copyFrom(other)
        this.docFreq = other.docFreq
        this.totalTermFreq = other.totalTermFreq
        this.termBlockOrd = other.termBlockOrd
        this.blockFilePointer = other.blockFilePointer
    }

    override fun clone(): BlockTermState = BlockTermState().also { it.copyFrom(this) }

    override fun toString(): String =
        "docFreq=$docFreq totalTermFreq=$totalTermFreq termBlockOrd=$termBlockOrd blockFP=$blockFilePointer ord=$ord"
}

/**
 * Per-term summary statistics (`docFreq` and `totalTermFreq`) passed to term-index selection hooks,
 * matching Apache Lucene's `org.apache.lucene.codecs.TermStats`.
 */
public data class TermStats(
    /** Number of documents containing the term. */
    public val docFreq: Int,
    /** Total term occurrences across the segment (or `-1` when omitted). */
    public val totalTermFreq: Long,
)

internal fun SegmentInfo.toApacheSegmentInfo(): ApacheSegmentInfo = ApacheSegmentInfo(
    name = name,
    id = id,
    version = LuceneVersion.LUCENE_10_6_0,
    minVersion = LuceneVersion.LUCENE_10_6_0,
    maxDoc = maxDoc,
    isCompoundFile = false,
    diagnostics = diagnostics,
    files = files,
    attributes = attributes,
    codecName = codecName,
)

internal fun FieldInfos.toApacheFieldInfos(): ApacheFieldInfos = ApacheFieldInfos(
    infos.map { fi ->
        ApacheFieldInfo(
            name = fi.name,
            number = fi.number,
            storeTermVectors = fi.storeTermVector,
            omitNorms = fi.omitNorms,
            storePayloads = fi.storePayloads,
            indexOptions = when (fi.indexOptions) {
                IndexOptions.NONE -> ApacheIndexOptions.None
                IndexOptions.DOCS -> ApacheIndexOptions.Docs
                IndexOptions.DOCS_AND_FREQS -> ApacheIndexOptions.DocsAndFreqs
                IndexOptions.DOCS_AND_FREQS_AND_POSITIONS -> ApacheIndexOptions.DocsAndFreqsAndPositions
                IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS -> ApacheIndexOptions.DocsAndFreqsAndPositionsAndOffsets
            },
            docValuesType = when (fi.docValuesType) {
                DocValuesType.NONE -> ApacheDocValuesType.None
                DocValuesType.NUMERIC -> ApacheDocValuesType.Numeric
                DocValuesType.BINARY -> ApacheDocValuesType.Binary
                DocValuesType.SORTED -> ApacheDocValuesType.Sorted
                DocValuesType.SORTED_NUMERIC -> ApacheDocValuesType.SortedNumeric
                DocValuesType.SORTED_SET -> ApacheDocValuesType.SortedSet
            },
            attributes = fi.attributes,
        )
    },
)
