package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.DocValuesType as ApacheDocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldInfo as ApacheFieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos as ApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexOptions as ApacheIndexOptions
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.compat.lucene.VectorEncoding as ApacheVectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as ApacheSimilarity
import com.oddlyclever.kucene.compat.lucene.codecs.BlockTermState
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsReaderBase
import com.oddlyclever.kucene.compat.lucene.codecs.PushPostingsWriterBase
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType as StoreDocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo as StoreFieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos as StoreFieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexOptions as StoreIndexOptions
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentInfo as StoreSegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.TermState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import com.oddlyclever.kucene.store.index.VectorEncoding as StoreVectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind as StoreSimilarity

/**
 * [BlockTermState] carrying the Lucene 10.4 postings pointers ([IntBlockTermState]) used when
 * bridging alternate term dictionaries to [Lucene104PostingsWriter] and [Lucene104PostingsReader].
 */
public class Lucene104BlockTermState(
    internal var inner: IntBlockTermState = IntBlockTermState(),
) : BlockTermState() {
    override fun copyFrom(other: TermState) {
        super.copyFrom(other)
        if (other is Lucene104BlockTermState) {
            inner = other.inner.copy()
        }
    }

    override fun clone(): Lucene104BlockTermState =
        Lucene104BlockTermState(inner.copy()).also { it.copyFrom(this) }
}

/**
 * [PushPostingsWriterBase] adapter delegating to [Lucene104PostingsWriter] so alternate term
 * dictionaries (such as `FST50`, `BlockTerms`, and `BlockTreeOrds`) emit Lucene 10.4
 * `.doc`/`.pos`/`.pay`/`.psm` files.
 */
public class Lucene104PostingsWriterAdapter(
    state: SegmentWriteState,
) : PushPostingsWriterBase() {
    private val writer = Lucene104PostingsWriter(
        dir = state.directory,
        segment = state.segmentInfo.toApacheSegmentInfo(),
        segmentSuffix = state.segmentSuffix,
        hasProx = state.fieldInfos.any { it.indexOptions.hasPositions },
        hasPayloads = state.fieldInfos.any { it.storePayloads },
        hasOffsets = state.fieldInfos.any { it.indexOptions.hasOffsets },
    )

    override fun init(termsOut: IndexOutput, state: SegmentWriteState) {
        writer.init(termsOut)
    }

    override fun newTermState(): BlockTermState = Lucene104BlockTermState()

    override fun setField(fieldInfo: StoreFieldInfo) {
        super.setField(fieldInfo)
        writer.setField(fieldInfo.toApache())
    }

    override fun startTerm(norms: NumericDocValues?) {
        writer.startTerm(norms?.let { n -> { doc -> if (n.advanceExact(doc)) n.longValue() else null } })
    }

    override fun startDoc(docID: Int, freq: Int) {
        writer.startDoc(docID, freq)
    }

    override fun addPosition(position: Int, payload: ByteArray?, startOffset: Int, endOffset: Int) {
        writer.addPosition(position, payload, startOffset, endOffset)
    }

    override fun finishDoc() {
        writer.finishDoc()
    }

    override fun finishTerm(state: BlockTermState) {
        val typed = state as Lucene104BlockTermState
        typed.inner.docFreq = typed.docFreq
        typed.inner.totalTermFreq = typed.totalTermFreq
        writer.finishTerm(typed.inner)
    }

    override fun encodeTerm(
        out: DataOutput,
        fieldInfo: StoreFieldInfo,
        state: BlockTermState,
        absolute: Boolean,
    ) {
        val typed = state as Lucene104BlockTermState
        writer.encodeTerm(out, typed.inner.copy(), absolute)
    }

    override fun close() {
        writer.close()
    }
}

/**
 * [PostingsReaderBase] adapter delegating to [Lucene104PostingsReader] so alternate term
 * dictionaries (such as `FST50`, `BlockTerms`, and `BlockTreeOrds`) decode Lucene 10.4
 * `.doc`/`.pos`/`.pay`/`.psm` files.
 */
public class Lucene104PostingsReaderAdapter(
    state: SegmentReadState,
) : PostingsReaderBase() {
    private val reader = Lucene104PostingsReader(
        dir = state.directory,
        segment = state.segmentInfo.toApacheSegmentInfo(),
        segmentSuffix = state.segmentSuffix,
        hasProx = state.fieldInfos.any { it.indexOptions.hasPositions },
        hasPayloadsOrOffsets = state.fieldInfos.any { it.storePayloads || it.indexOptions.hasOffsets },
    )

    override fun init(termsIn: IndexInput, state: SegmentReadState) {
        reader.init(termsIn)
    }

    override fun newTermState(): BlockTermState = Lucene104BlockTermState()

    override fun decodeTerm(
        inInput: DataInput,
        fieldInfo: StoreFieldInfo,
        state: BlockTermState,
        absolute: Boolean,
    ) {
        val typed = state as Lucene104BlockTermState
        typed.inner.docFreq = typed.docFreq
        typed.inner.totalTermFreq = typed.totalTermFreq
        reader.decodeTerm(inInput, fieldInfo.toApache(), typed.inner, absolute)
    }

    override fun postings(
        fieldInfo: StoreFieldInfo,
        state: BlockTermState,
        reuse: PostingsEnum?,
        flags: Int,
    ): PostingsEnum = decodePostings(fieldInfo, state)

    override fun impacts(
        fieldInfo: StoreFieldInfo,
        state: BlockTermState,
        flags: Int,
    ): ImpactsEnum = decodePostings(fieldInfo, state)

    private fun decodePostings(
        fieldInfo: StoreFieldInfo,
        state: BlockTermState,
    ): ArrayPostingsEnum {
        val typed = state as Lucene104BlockTermState
        val inner = typed.inner.copy().also {
            it.docFreq = typed.docFreq
            it.totalTermFreq = typed.totalTermFreq
        }
        return ArrayPostingsEnum(reader.postings(fieldInfo.toApache(), inner))
    }

    override fun checkIntegrity() {
        reader.checkIntegrity()
    }

    override fun close() {
        reader.close()
    }
}

/**
 * Full [PostingsFormat] (`"Lucene104"`) backed by [Lucene104PostingsWriter]/[Lucene104PostingsReader]
 * and [Lucene103BlockTreeTermsWriter]/[Lucene103BlockTreeTermsReader].
 */
private class Lucene104PostingsFormatAdapter : PostingsFormat(Lucene104Codec.NAME) {
    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer {
        val apacheSegment = state.segmentInfo.toApacheSegmentInfo()
        val hasProx = state.fieldInfos.any { it.indexOptions.hasPositions }
        val hasPayloads = state.fieldInfos.any { it.storePayloads }
        val hasOffsets = state.fieldInfos.any { it.indexOptions.hasOffsets }
        val postingsWriter = Lucene104PostingsWriter(
            dir = state.directory,
            segment = apacheSegment,
            segmentSuffix = state.segmentSuffix,
            hasProx = hasProx,
            hasPayloads = hasPayloads,
            hasOffsets = hasOffsets,
        )
        val termsWriter = Lucene103BlockTreeTermsWriter(
            dir = state.directory,
            segment = apacheSegment,
            segmentSuffix = state.segmentSuffix,
            postingsWriter = postingsWriter,
        )
        return object : FieldsConsumer() {
            override fun write(fields: Fields, norms: NormsProducer?) {
                val sortedFields = fields.toList().sorted()
                for (fieldName in sortedFields) {
                    val terms = fields.terms(fieldName) ?: continue
                    val storeInfo = state.fieldInfos.fieldInfo(fieldName)
                        ?: throw IllegalArgumentException("Unknown field '$fieldName'")
                    val apacheInfo = storeInfo.toApache()
                    val collected = ArrayList<Pair<ByteArray, TermPostings>>()
                    val te = terms.iterator()
                    val flags = when {
                        !storeInfo.indexOptions.hasFreqs -> PostingsEnum.NONE
                        !storeInfo.indexOptions.hasPositions -> PostingsEnum.FREQS
                        storeInfo.indexOptions.hasOffsets -> PostingsEnum.OFFSETS
                        else -> PostingsEnum.POSITIONS
                    }
                    while (te.next() != null) {
                        val termBytes = te.termBytes().copyOf()
                        val pe = te.postings(flags)
                        val docs = ArrayList<Int>()
                        val freqs = if (storeInfo.indexOptions.hasFreqs) ArrayList<Int>() else null
                        val positions = if (storeInfo.indexOptions.hasPositions) ArrayList<Int>() else null
                        val starts = if (storeInfo.indexOptions.hasOffsets) ArrayList<Int>() else null
                        val ends = if (storeInfo.indexOptions.hasOffsets) ArrayList<Int>() else null
                        val payloads = if (storeInfo.storePayloads) ArrayList<ByteArray?>() else null
                        while (true) {
                            val doc = pe.nextDoc()
                            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                            docs.add(doc)
                            if (storeInfo.indexOptions.hasFreqs) {
                                val f = pe.freq()
                                freqs!!.add(f)
                                if (storeInfo.indexOptions.hasPositions) {
                                    repeat(f) {
                                        positions!!.add(pe.nextPosition())
                                        if (storeInfo.indexOptions.hasOffsets) {
                                            starts!!.add(pe.startOffset())
                                            ends!!.add(pe.endOffset())
                                        }
                                        if (storeInfo.storePayloads) {
                                            payloads!!.add(pe.payload()?.copyOf())
                                        }
                                    }
                                }
                            }
                        }
                        if (docs.isNotEmpty()) {
                            collected.add(
                                termBytes to TermPostings(
                                    docs = docs.toIntArray(),
                                    freqs = freqs?.toIntArray(),
                                    positions = positions?.toIntArray(),
                                    startOffsets = starts?.toIntArray(),
                                    endOffsets = ends?.toIntArray(),
                                    payloads = payloads,
                                ),
                            )
                        }
                    }
                    if (collected.isNotEmpty()) {
                        collected.sortWith { a, b -> TrieWriter.compareUnsigned(a.first, b.first) }
                        val normValues = if (storeInfo.hasNorms && norms != null) norms.getNorms(storeInfo) else null
                        val normLookup: ((Int) -> Long?)? = normValues?.let { n ->
                            { doc -> if (n.advanceExact(doc)) n.longValue() else null }
                        }
                        termsWriter.writeField(apacheInfo, collected.asSequence(), normLookup)
                    }
                }
            }

            override fun close() {
                termsWriter.close()
            }
        }
    }

    override fun fieldsProducer(state: SegmentReadState): FieldsProducer {
        val apacheSegment = state.segmentInfo.toApacheSegmentInfo()
        val apacheFieldInfos = state.fieldInfos.toApache()
        val hasProx = state.fieldInfos.any { it.indexOptions.hasPositions }
        val hasPayloadsOrOffsets = state.fieldInfos.any { it.storePayloads || it.indexOptions.hasOffsets }
        val postingsReader = Lucene104PostingsReader(
            dir = state.directory,
            segment = apacheSegment,
            segmentSuffix = state.segmentSuffix,
            hasProx = hasProx,
            hasPayloadsOrOffsets = hasPayloadsOrOffsets,
        )
        val termsReader = Lucene103BlockTreeTermsReader(
            dir = state.directory,
            segment = apacheSegment,
            fieldInfos = apacheFieldInfos,
            segmentSuffix = state.segmentSuffix,
            postings = postingsReader,
        )
        val loaded = LinkedHashMap<String, Terms>()
        for (fieldName in termsReader.fieldNames) {
            val ft = termsReader.terms(fieldName) ?: continue
            val entries = termsReader.allTerms(ft).map { entry ->
                entry.term to postingsReader.postings(ft.field, entry.state)
            }
            val sumTtf = if (ft.field.indexOptions.hasFreqs) ft.sumTotalTermFreq else ft.sumDocFreq
            loaded[fieldName] = FieldMaterializedTerms(ft.field, entries, ft.docCount, sumTtf)
        }
        return object : FieldsProducer() {
            override fun iterator(): Iterator<String> = loaded.keys.iterator()
            override fun terms(field: String): Terms? = loaded[field]
            override fun size(): Int = loaded.size
            override fun checkIntegrity() {
                termsReader.checkIntegrity()
            }
            override fun close() {
                termsReader.close()
            }
        }
    }
}

private class FieldMaterializedTerms(
    private val field: ApacheFieldInfo,
    private val entries: List<Pair<ByteArray, TermPostings>>,
    private val docCountValue: Int,
    private val sumTotalTermFreqValue: Long,
) : Terms() {
    override fun size(): Long = entries.size.toLong()
    override fun docCount(): Int = docCountValue
    override fun sumTotalTermFreq(): Long = sumTotalTermFreqValue
    override fun hasFreqs(): Boolean = field.indexOptions.hasFreqs
    override fun hasPositions(): Boolean = field.indexOptions.hasPositions
    override fun hasOffsets(): Boolean = field.indexOptions.hasOffsets
    override fun hasPayloads(): Boolean = field.storePayloads

    override fun iterator(): TermsEnum = object : TermsEnum() {
        private var i = -1

        override fun next(): String? {
            i++
            return if (i < entries.size) entries[i].first.decodeToString() else null
        }

        override fun seekCeil(term: String): SeekStatus {
            val target = term.encodeToByteArray()
            var lo = 0
            var hi = entries.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val c = TrieWriter.compareUnsigned(entries[mid].first, target)
                when {
                    c < 0 -> lo = mid + 1
                    c > 0 -> hi = mid - 1
                    else -> {
                        i = mid
                        return SeekStatus.FOUND
                    }
                }
            }
            i = lo
            return if (lo >= entries.size) SeekStatus.END else SeekStatus.NOT_FOUND
        }

        override fun term(): String = entries[i].first.decodeToString()
        override fun termBytes(): ByteArray = entries[i].first.copyOf()
        override fun docFreq(): Int = entries[i].second.docs.size
        override fun totalTermFreq(): Long =
            entries[i].second.freqs?.sumOf { it.toLong() } ?: entries[i].second.docs.size.toLong()

        override fun postings(flags: Int): PostingsEnum = ArrayPostingsEnum(entries[i].second)
        override fun impacts(flags: Int): ImpactsEnum = ArrayPostingsEnum(entries[i].second)
    }
}

/**
 * Registers the standard `"Lucene104"` [PostingsFormat] and its [PushPostingsWriterBase]/
 * [PostingsReaderBase] factories in `kucene-compat-lucene`'s SPI loaders so alternate codecs (`Direct`,
 * `BloomFilter`, `FST50`, `BlockTerms`, `BlockTreeOrds`) read and write real Lucene 10.4 postings streams.
 */
public object Lucene104PostingsCodec {
    /** Registered [PostingsFormat] instance for `"Lucene104"`. */
    public val format: PostingsFormat = Lucene104PostingsFormatAdapter()

    init {
        register()
    }

    /** Ensures `"Lucene104"` is registered in both [PostingsFormat] registries. */
    public fun register() {
        PostingsFormat.register(format)
        PostingsFormat.registerPostingsBase(
            name = Lucene104Codec.NAME,
            writerFactory = { Lucene104PostingsWriterAdapter(it) },
            readerFactory = { Lucene104PostingsReaderAdapter(it) },
        )
    }
}

private val StoreIndexOptions.hasFreqs: Boolean
    get() = this != StoreIndexOptions.NONE && this != StoreIndexOptions.DOCS

private val StoreIndexOptions.hasPositions: Boolean
    get() = this == StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS ||
        this == StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

private val StoreIndexOptions.hasOffsets: Boolean
    get() = this == StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

private fun StoreSegmentInfo.toApacheSegmentInfo(): ApacheSegmentInfo = ApacheSegmentInfo(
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

private fun StoreFieldInfo.toApache(): ApacheFieldInfo = ApacheFieldInfo(
    name = name,
    number = number,
    storeTermVectors = storeTermVector,
    omitNorms = omitNorms,
    storePayloads = storePayloads,
    indexOptions = when (indexOptions) {
        StoreIndexOptions.NONE -> ApacheIndexOptions.None
        StoreIndexOptions.DOCS -> ApacheIndexOptions.Docs
        StoreIndexOptions.DOCS_AND_FREQS -> ApacheIndexOptions.DocsAndFreqs
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS -> ApacheIndexOptions.DocsAndFreqsAndPositions
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS -> ApacheIndexOptions.DocsAndFreqsAndPositionsAndOffsets
    },
    docValuesType = when (docValuesType) {
        StoreDocValuesType.NONE -> ApacheDocValuesType.None
        StoreDocValuesType.NUMERIC -> ApacheDocValuesType.Numeric
        StoreDocValuesType.BINARY -> ApacheDocValuesType.Binary
        StoreDocValuesType.SORTED -> ApacheDocValuesType.Sorted
        StoreDocValuesType.SORTED_NUMERIC -> ApacheDocValuesType.SortedNumeric
        StoreDocValuesType.SORTED_SET -> ApacheDocValuesType.SortedSet
    },
    vectorDimension = vectorDimension,
    vectorEncoding = when (vectorEncoding) {
        StoreVectorEncoding.BYTE -> ApacheVectorEncoding.Byte
        StoreVectorEncoding.FLOAT32 -> ApacheVectorEncoding.Float32
        StoreVectorEncoding.FLOAT16 -> ApacheVectorEncoding.Float16
    },
    vectorSimilarity = when (vectorSimilarity) {
        StoreSimilarity.EUCLIDEAN -> ApacheSimilarity.Euclidean
        StoreSimilarity.DOT_PRODUCT -> ApacheSimilarity.DotProduct
        StoreSimilarity.COSINE -> ApacheSimilarity.Cosine
        StoreSimilarity.MAXIMUM_INNER_PRODUCT -> ApacheSimilarity.MaximumInnerProduct
    },
    attributes = attributes,
)

private fun StoreFieldInfos.toApache(): ApacheFieldInfos = ApacheFieldInfos(map { it.toApache() })
