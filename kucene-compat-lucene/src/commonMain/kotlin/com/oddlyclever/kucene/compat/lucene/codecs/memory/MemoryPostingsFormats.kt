package com.oddlyclever.kucene.compat.lucene.codecs.memory

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.compat.lucene.codecs.BlockTermState
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsReaderBase
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsWriterBase
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.BytesRefFstEnum
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.FstUtil
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.IntsRefBuilder
import com.oddlyclever.kucene.compat.lucene.fst.Outputs
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.jvm.JvmOverloads

/**
 * In-RAM direct array-backed [PostingsFormat] (`"Direct"`) that delegates on-disk encoding to
 * `Lucene104` and materializes every field's terms and postings into flat primitive arrays at read
 * time (supporting term ordinals), matching Apache Lucene's
 * `org.apache.lucene.codecs.memory.DirectPostingsFormat`.
 */
public class DirectPostingsFormat : PostingsFormat {
    /** Minimum consecutive terms sharing a prefix before emitting an internal skip pointer. */
    public val minSkipCount: Int

    /** Document-frequency cutoff distinguishing inline low-freq postings arrays from split arrays. */
    public val lowFreqCutoff: Int

    private val delegateOverride: PostingsFormat?

    @JvmOverloads
    public constructor(
        minSkipCount: Int = DEFAULT_MIN_SKIP_COUNT,
        lowFreqCutoff: Int = DEFAULT_LOW_FREQ_CUTOFF,
    ) : super("Direct") {
        this.delegateOverride = null
        this.minSkipCount = minSkipCount
        this.lowFreqCutoff = lowFreqCutoff
    }

    internal constructor(
        delegateOverride: PostingsFormat?,
        minSkipCount: Int = DEFAULT_MIN_SKIP_COUNT,
        lowFreqCutoff: Int = DEFAULT_LOW_FREQ_CUTOFF,
    ) : super("Direct") {
        this.delegateOverride = delegateOverride
        this.minSkipCount = minSkipCount
        this.lowFreqCutoff = lowFreqCutoff
    }

    private fun resolveDelegate(): PostingsFormat =
        delegateOverride ?: PostingsFormat.forName("Lucene104")

    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer =
        resolveDelegate().fieldsConsumer(state)

    override fun fieldsProducer(state: SegmentReadState): FieldsProducer {
        val postings = resolveDelegate().fieldsProducer(state)
        return try {
            postings.checkIntegrity()
            DirectFields(postings, state)
        } finally {
            postings.close()
        }
    }

    private class DirectTermEntry(
        val term: ByteArray,
        val docFreq: Int,
        val totalTermFreq: Long,
        val docs: IntArray,
        val freqs: IntArray?,
        val positions: List<IntArray>?,
        val startOffsets: List<IntArray>?,
        val endOffsets: List<IntArray>?,
        val payloads: List<List<ByteArray?>>?,
    )

    private class DirectField(
        private val fieldInfo: FieldInfo,
        private val entries: List<DirectTermEntry>,
        private val docCountValue: Int,
        private val sumTotalTermFreqValue: Long,
    ) : Terms() {
        override fun size(): Long = entries.size.toLong()
        override fun docCount(): Int = docCountValue
        override fun sumTotalTermFreq(): Long = sumTotalTermFreqValue
        override fun hasFreqs(): Boolean = fieldInfo.indexOptions != IndexOptions.DOCS
        override fun hasPositions(): Boolean =
            fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS ||
                fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

        override fun hasOffsets(): Boolean =
            fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

        override fun hasPayloads(): Boolean = fieldInfo.storePayloads

        override fun iterator(): TermsEnum = DirectTermsEnum(fieldInfo, entries)
    }

    private class DirectTermsEnum(
        private val fieldInfo: FieldInfo,
        private val entries: List<DirectTermEntry>,
    ) : TermsEnum() {
        private var ord = -1

        override fun next(): String? {
            ord++
            return if (ord in entries.indices) entries[ord].term.decodeToString() else null
        }

        override fun seekCeil(term: String): SeekStatus {
            val target = term.encodeToByteArray()
            var lo = 0
            var hi = entries.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = TrieWriter.compareUnsigned(entries[mid].term, target)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> {
                        ord = mid
                        return SeekStatus.FOUND
                    }
                }
            }
            ord = lo
            return if (lo >= entries.size) SeekStatus.END else SeekStatus.NOT_FOUND
        }

        /** Seeks directly to term ordinal [targetOrd]. */
        override fun seekExact(targetOrd: Long) {
            require(targetOrd in 0L until entries.size.toLong()) {
                "Ordinal $targetOrd out of bounds (0 until ${entries.size})"
            }
            ord = targetOrd.toInt()
        }

        /** Returns the current zero-based term ordinal. */
        override fun ord(): Long = ord.toLong()

        override fun term(): String = entries[ord].term.decodeToString()
        override fun termBytes(): ByteArray = entries[ord].term.copyOf()
        override fun docFreq(): Int = entries[ord].docFreq
        override fun totalTermFreq(): Long = entries[ord].totalTermFreq
        override fun postings(flags: Int): PostingsEnum = DirectPostingsEnum(fieldInfo, entries[ord])
    }

    private class DirectPostingsEnum(
        private val fieldInfo: FieldInfo,
        private val entry: DirectTermEntry,
    ) : PostingsEnum() {
        private var docIdx = -1
        private var posIdx = -1

        override fun docID(): Int = when {
            docIdx < 0 -> -1
            docIdx >= entry.docs.size -> NO_MORE_DOCS
            else -> entry.docs[docIdx]
        }

        override fun nextDoc(): Int {
            docIdx++
            posIdx = -1
            return docID()
        }

        override fun advance(target: Int): Int {
            if (docIdx >= entry.docs.size) return NO_MORE_DOCS
            if (docIdx >= 0 && entry.docs[docIdx] >= target) return entry.docs[docIdx]
            var lo = (docIdx + 1).coerceAtLeast(0)
            var hi = entry.docs.size - 1
            var found = entry.docs.size
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (entry.docs[mid] >= target) {
                    found = mid
                    hi = mid - 1
                } else {
                    lo = mid + 1
                }
            }
            docIdx = found
            posIdx = -1
            return docID()
        }

        override fun cost(): Long = entry.docs.size.toLong()
        override fun freq(): Int = entry.freqs?.get(docIdx) ?: 1

        override fun nextPosition(): Int {
            val positions = entry.positions?.get(docIdx) ?: return -1
            posIdx++
            return if (posIdx in positions.indices) positions[posIdx] else -1
        }

        override fun startOffset(): Int =
            entry.startOffsets?.get(docIdx)?.getOrNull(posIdx) ?: -1

        override fun endOffset(): Int =
            entry.endOffsets?.get(docIdx)?.getOrNull(posIdx) ?: -1

        override fun payload(): ByteArray? =
            if (fieldInfo.storePayloads) entry.payloads?.get(docIdx)?.getOrNull(posIdx)?.copyOf() else null
    }

    private class DirectFields(
        delegate: FieldsProducer,
        state: SegmentReadState,
    ) : FieldsProducer() {
        private val fields = LinkedHashMap<String, DirectField>()

        init {
            for (fieldName in delegate) {
                val terms = delegate.terms(fieldName) ?: continue
                val fieldInfo = state.fieldInfos.fieldInfo(fieldName)
                    ?: throw CorruptIndexException("Unknown field '$fieldName' in DirectPostingsFormat")
                val hasFreqs = fieldInfo.indexOptions != IndexOptions.DOCS
                val hasPositions =
                    fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS ||
                        fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
                val hasOffsets = fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
                val hasPayloads = fieldInfo.storePayloads
                val flags = when {
                    !hasFreqs -> PostingsEnum.NONE
                    !hasPositions -> PostingsEnum.FREQS
                    hasOffsets -> PostingsEnum.OFFSETS
                    else -> PostingsEnum.POSITIONS
                }
                val entries = ArrayList<DirectTermEntry>()
                val docsSeen = FixedBitSet(state.segmentInfo.maxDoc)
                var sumTtf = 0L
                val te = terms.iterator()
                while (te.next() != null) {
                    val termBytes = te.termBytes().copyOf()
                    val pe = te.postings(flags)
                    val docs = ArrayList<Int>()
                    val freqs = if (hasFreqs) ArrayList<Int>() else null
                    val posList = if (hasPositions) ArrayList<IntArray>() else null
                    val startList = if (hasOffsets) ArrayList<IntArray>() else null
                    val endList = if (hasOffsets) ArrayList<IntArray>() else null
                    val payList = if (hasPayloads) ArrayList<List<ByteArray?>>() else null
                    var termTtf = 0L
                    while (true) {
                        val doc = pe.nextDoc()
                        if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                        docs.add(doc)
                        docsSeen.set(doc)
                        if (hasFreqs) {
                            val freq = pe.freq()
                            freqs!!.add(freq)
                            termTtf += freq.toLong()
                            if (hasPositions) {
                                val ps = IntArray(freq)
                                val ss = if (hasOffsets) IntArray(freq) else null
                                val es = if (hasOffsets) IntArray(freq) else null
                                val pys = if (hasPayloads) ArrayList<ByteArray?>(freq) else null
                                for (k in 0 until freq) {
                                    ps[k] = pe.nextPosition()
                                    if (hasOffsets) {
                                        ss!![k] = pe.startOffset()
                                        es!![k] = pe.endOffset()
                                    }
                                    if (hasPayloads) {
                                        pys!!.add(pe.payload()?.copyOf())
                                    }
                                }
                                posList!!.add(ps)
                                if (hasOffsets) {
                                    startList!!.add(ss!!)
                                    endList!!.add(es!!)
                                }
                                if (hasPayloads) {
                                    payList!!.add(pys!!)
                                }
                            }
                        } else {
                            termTtf += 1L
                        }
                    }
                    sumTtf += termTtf
                    entries.add(
                        DirectTermEntry(
                            term = termBytes,
                            docFreq = docs.size,
                            totalTermFreq = if (hasFreqs) termTtf else docs.size.toLong(),
                            docs = docs.toIntArray(),
                            freqs = freqs?.toIntArray(),
                            positions = posList,
                            startOffsets = startList,
                            endOffsets = endList,
                            payloads = payList,
                        ),
                    )
                }
                entries.sortWith { a, b -> TrieWriter.compareUnsigned(a.term, b.term) }
                val rawDocCount = terms.docCount()
                val rawSumTtf = terms.sumTotalTermFreq()
                fields[fieldName] = DirectField(
                    fieldInfo = fieldInfo,
                    entries = entries,
                    docCountValue = if (rawDocCount >= 0) rawDocCount else docsSeen.cardinality(),
                    sumTotalTermFreqValue = if (rawSumTtf >= 0L) rawSumTtf else sumTtf,
                )
            }
        }

        override fun iterator(): Iterator<String> = fields.keys.iterator()
        override fun terms(field: String): Terms? = fields[field]
        override fun size(): Int = fields.size
        override fun checkIntegrity() {}
        override fun close() {}
        override fun toString(): String = "DirectFields(fields=${fields.size})"
    }

    public companion object {
        /** Default minimum shared-prefix skip count (`8`). */
        public const val DEFAULT_MIN_SKIP_COUNT: Int = 8

        /** Default low-frequency cutoff (`32`). */
        public const val DEFAULT_LOW_FREQ_CUTOFF: Int = 32
    }
}

/**
 * FST output algebra encoding encoded postings metadata bytes and term statistics (`docFreq`,
 * `totalTermFreq`) for [FSTTermsWriter] and [FSTTermsReader], matching Apache Lucene's
 * `org.apache.lucene.codecs.memory.FSTTermOutputs`.
 */
public open class FSTTermOutputs protected constructor(
    fieldInfo: FieldInfo,
) : Outputs<FSTTermOutputs.TermData>() {
    private val hasPos: Boolean = fieldInfo.indexOptions != IndexOptions.DOCS

    /**
     * Per-term metadata payload carried in an [FSTTermsWriter] transducer.
     */
    public class TermData(
        /** Serialized postings metadata bytes emitted by `PostingsWriterBase.encodeTerm`. */
        public var bytes: ByteArray? = null,
        /** Document frequency of this term (`0` when absent/prefix-only). */
        public var docFreq: Int = 0,
        /** Total occurrences across the segment (`-1` when term frequencies are omitted). */
        public var totalTermFreq: Long = -1L,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is TermData) return false
            return statsEqual(this, other) && bytesEqual(this, other)
        }

        override fun hashCode(): Int {
            var h = 0
            val b = bytes
            if (b != null) {
                for (x in b) h += x.toInt()
            }
            return h + docFreq + totalTermFreq.toInt()
        }

        override fun toString(): String =
            "FSTTermOutputs\$TermData bytes=${bytes?.contentToString()} docFreq=$docFreq totalTermFreq=$totalTermFreq"
    }

    override val noOutput: TermData = NO_OUTPUT

    override fun common(output1: TermData, output2: TermData): TermData {
        if (output1 === NO_OUTPUT || output2 === NO_OUTPUT) return NO_OUTPUT
        return if (statsEqual(output1, output2) && bytesEqual(output1, output2)) output1 else NO_OUTPUT
    }

    override fun subtract(output: TermData, inc: TermData): TermData {
        if (inc === NO_OUTPUT) return output
        return if (statsEqual(output, inc) && bytesEqual(output, inc)) {
            NO_OUTPUT
        } else {
            TermData(output.bytes, output.docFreq, output.totalTermFreq)
        }
    }

    override fun add(prefix: TermData, output: TermData): TermData {
        if (prefix === NO_OUTPUT) return output
        if (output === NO_OUTPUT) return prefix
        return if (output.bytes != null || output.docFreq > 0) {
            TermData(output.bytes, output.docFreq, output.totalTermFreq)
        } else {
            TermData(prefix.bytes, prefix.docFreq, prefix.totalTermFreq)
        }
    }

    override fun write(output: TermData, out: DataOutput) {
        val dataBytes = output.bytes
        val bit0 = if (dataBytes == null || dataBytes.isEmpty()) 0 else 1
        val bit1 = (if (output.docFreq == 0) 0 else 1) shl 1
        var bits = bit0 or bit1
        if (bit0 > 0) {
            if (dataBytes!!.size < 32) {
                bits = bits or (dataBytes.size shl 2)
                out.writeByte(bits.toByte())
            } else {
                out.writeByte(bits.toByte())
                out.writeVInt(dataBytes.size)
            }
            out.writeBytes(dataBytes, 0, dataBytes.size)
        } else {
            out.writeByte(bits.toByte())
        }
        if (bit1 > 0) {
            if (hasPos) {
                if (output.docFreq.toLong() == output.totalTermFreq) {
                    out.writeVInt((output.docFreq shl 1) or 1)
                } else {
                    out.writeVInt(output.docFreq shl 1)
                    out.writeVLong(output.totalTermFreq - output.docFreq)
                }
            } else {
                out.writeVInt(output.docFreq)
            }
        }
    }

    override fun read(input: DataInput): TermData {
        val bits = input.readByte().toInt() and 0xFF
        val bit0 = bits and 1
        val bit1 = bits and 2
        var bytesSize = bits ushr 2
        if (bit0 > 0 && bytesSize == 0) {
            bytesSize = input.readVInt()
        }
        var bytes: ByteArray? = null
        if (bit0 > 0) {
            bytes = ByteArray(bytesSize)
            input.readBytes(bytes, 0, bytesSize)
        }
        var docFreq = 0
        var totalTermFreq = -1L
        if (bit1 > 0) {
            val code = input.readVInt()
            if (hasPos) {
                docFreq = code ushr 1
                totalTermFreq = docFreq.toLong()
                if ((code and 1) == 0) {
                    totalTermFreq += input.readVLong()
                }
            } else {
                docFreq = code
            }
        }
        return TermData(bytes, docFreq, totalTermFreq)
    }

    override fun skipOutput(input: DataInput) {
        val bits = input.readByte().toInt() and 0xFF
        val bit0 = bits and 1
        val bit1 = bits and 2
        var bytesSize = bits ushr 2
        if (bit0 > 0 && bytesSize == 0) {
            bytesSize = input.readVInt()
        }
        if (bit0 > 0) {
            input.skipBytes(bytesSize.toLong())
        }
        if (bit1 > 0) {
            val code = input.readVInt()
            if (hasPos && (code and 1) == 0) {
                input.readVLong()
            }
        }
    }

    override fun outputToString(output: TermData): String = output.toString()

    internal companion object {
        val NO_OUTPUT: TermData = TermData()

        fun statsEqual(t1: TermData, t2: TermData): Boolean =
            t1.docFreq == t2.docFreq && t1.totalTermFreq == t2.totalTermFreq

        fun bytesEqual(t1: TermData, t2: TermData): Boolean {
            val b1 = t1.bytes
            val b2 = t2.bytes
            if (b1 == null && b2 == null) return true
            return b1 != null && b2 != null && b1.contentEquals(b2)
        }
    }
}

/**
 * FST-backed [PostingsFormat] (`"FST50"`) storing per-field term dictionaries as `.tfp` FSTs while
 * delegating postings encoding/decoding to `Lucene104`, matching Apache Lucene's
 * `org.apache.lucene.codecs.memory.FSTPostingsFormat`.
 */
public class FSTPostingsFormat : PostingsFormat("FST50") {
    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer {
        val postingsWriter = PostingsFormat.newPostingsWriter("Lucene104", state)
        return try {
            FSTTermsWriter(state, postingsWriter)
        } catch (t: Throwable) {
            runCatching { postingsWriter.close() }
            throw t
        }
    }

    override fun fieldsProducer(state: SegmentReadState): FieldsProducer {
        val postingsReader = PostingsFormat.newPostingsReader("Lucene104", state)
        return try {
            FSTTermsReader(state, postingsReader)
        } catch (t: Throwable) {
            runCatching { postingsReader.close() }
            throw t
        }
    }

    override fun toString(): String = getName()
}

/**
 * FST-based term dictionary writer encoding per-field FSTs into `.tfp` (`FSTTerms` v2) and
 * delegating postings lists to [postingsWriter], matching Apache Lucene's
 * `org.apache.lucene.codecs.memory.FSTTermsWriter`.
 */
public open class FSTTermsWriter(
    private val state: SegmentWriteState,
    private val postingsWriter: PostingsWriterBase,
) : FieldsConsumer() {

    private class FieldMetaData(
        val fieldInfo: FieldInfo,
        val numTerms: Long,
        val sumTotalTermFreq: Long,
        val sumDocFreq: Long,
        val docCount: Int,
        val dict: Fst<FSTTermOutputs.TermData>,
    )

    private var out: IndexOutput? = null
    private val maxDoc: Int = state.segmentInfo.maxDoc
    private val fields = ArrayList<FieldMetaData>()
    private var closed = false

    init {
        val termsFileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            TERMS_EXTENSION,
        )
        val created = state.directory.createOutput(termsFileName, state.context)
        try {
            CodecUtil.writeIndexHeader(
                created,
                TERMS_CODEC_NAME,
                TERMS_VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            postingsWriter.init(created, state)
            out = created
        } catch (t: Throwable) {
            runCatching { created.close() }
            throw t
        }
    }

    override fun write(fields: com.oddlyclever.kucene.store.index.Fields, norms: NormsProducer?) {
        for (fieldName in fields) {
            val terms = fields.terms(fieldName) ?: continue
            val fieldInfo = state.fieldInfos.fieldInfo(fieldName) ?: continue
            val hasFreq = fieldInfo.indexOptions != IndexOptions.DOCS
            val te = terms.iterator()
            val termsWriter = FieldTermsWriter(fieldInfo)
            var sumTotalTermFreq = 0L
            var sumDocFreq = 0L
            val docsSeen = FixedBitSet(maxDoc)
            while (true) {
                if (te.next() == null) break
                val termBytes = te.termBytes()
                val termState = postingsWriter.writeTerm(termBytes, te, docsSeen, norms)
                if (termState != null) {
                    termsWriter.finishTerm(termBytes, termState)
                    sumTotalTermFreq += termState.totalTermFreq
                    sumDocFreq += termState.docFreq.toLong()
                }
            }
            termsWriter.finish(if (hasFreq) sumTotalTermFreq else -1L, sumDocFreq, docsSeen.cardinality())
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        val output = out ?: return
        try {
            output.use { indexOut ->
                postingsWriter.use {
                    val dirStart = indexOut.filePointer
                    indexOut.writeVInt(fields.size)
                    for (field in fields) {
                        indexOut.writeVInt(field.fieldInfo.number)
                        indexOut.writeVLong(field.numTerms)
                        if (field.fieldInfo.indexOptions != IndexOptions.DOCS) {
                            indexOut.writeVLong(field.sumTotalTermFreq)
                        }
                        indexOut.writeVLong(field.sumDocFreq)
                        indexOut.writeVInt(field.docCount)
                        field.dict.save(indexOut, indexOut)
                    }
                    indexOut.writeLong(dirStart)
                    CodecUtil.writeFooter(indexOut)
                }
            }
        } finally {
            out = null
        }
    }

    private class LocalTermOutputs(fieldInfo: FieldInfo) : FSTTermOutputs(fieldInfo)

    private inner class FieldTermsWriter(
        private val fieldInfo: FieldInfo,
    ) {
        private val outputs = LocalTermOutputs(fieldInfo)
        private val fstCompiler = FstCompiler(InputType.Byte1, outputs)
        private val scratchTerm = IntsRefBuilder()
        private val metaWriter = ByteBuffersDataOutput()
        private var numTerms = 0L

        init {
            postingsWriter.setField(fieldInfo)
        }

        fun finishTerm(text: ByteArray, termState: BlockTermState) {
            postingsWriter.encodeTerm(metaWriter, fieldInfo, termState, absolute = true)
            val metaBytes = if (metaWriter.size() > 0L) metaWriter.toArrayCopy() else null
            metaWriter.reset()
            val meta = FSTTermOutputs.TermData(
                bytes = metaBytes,
                docFreq = termState.docFreq,
                totalTermFreq = termState.totalTermFreq,
            )
            fstCompiler.add(FstUtil.toIntsRef(BytesRef(text), scratchTerm).toIntArray(), meta)
            numTerms++
        }

        fun finish(sumTotalTermFreq: Long, sumDocFreq: Long, docCount: Int) {
            if (numTerms > 0L) {
                val fst = fstCompiler.compileToFst()
                    ?: throw CorruptIndexException("Compiled FST was null for field ${fieldInfo.name}")
                fields.add(FieldMetaData(fieldInfo, numTerms, sumTotalTermFreq, sumDocFreq, docCount, fst))
            }
        }
    }

    private fun com.oddlyclever.kucene.compat.lucene.fst.IntsRef.toIntArray(): IntArray =
        ints.copyOfRange(offset, offset + length)

    public companion object {
        internal const val TERMS_EXTENSION: String = "tfp"
        internal const val TERMS_CODEC_NAME: String = "FSTTerms"

        /** Initial `.tfp` wire format version (`2`). */
        public const val TERMS_VERSION_START: Int = 2

        /** Current `.tfp` wire format version (`2`). */
        public const val TERMS_VERSION_CURRENT: Int = TERMS_VERSION_START
    }
}

/**
 * FST-based term dictionary reader decoding `.tfp` (`FSTTerms` v2) and delegating postings
 * retrieval to [postingsReader], matching Apache Lucene's
 * `org.apache.lucene.codecs.memory.FSTTermsReader`.
 */
public open class FSTTermsReader(
    state: SegmentReadState,
    private val postingsReader: PostingsReaderBase,
) : FieldsProducer() {
    private val fields = LinkedHashMap<String, TermsReader>()
    private val fstTermsInput: IndexInput

    init {
        val termsFileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            FSTTermsWriter.TERMS_EXTENSION,
        )
        fstTermsInput = state.directory.openInput(termsFileName, state.context)
        try {
            CodecUtil.checkIndexHeader(
                fstTermsInput,
                FSTTermsWriter.TERMS_CODEC_NAME,
                FSTTermsWriter.TERMS_VERSION_START,
                FSTTermsWriter.TERMS_VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            CodecUtil.checksumEntireFile(fstTermsInput)
            postingsReader.init(fstTermsInput, state)
            seekDir(fstTermsInput)

            val numFields = fstTermsInput.readVInt()
            if (numFields < 0) {
                throw CorruptIndexException("invalid numFields: $numFields")
            }
            for (i in 0 until numFields) {
                val fieldNumber = fstTermsInput.readVInt()
                val fieldInfo = state.fieldInfos.fieldInfo(fieldNumber)
                    ?: throw CorruptIndexException("Unknown field number: $fieldNumber")
                val numTerms = fstTermsInput.readVLong()
                val sumTotalTermFreq = fstTermsInput.readVLong()
                val sumDocFreq = if (fieldInfo.indexOptions == IndexOptions.DOCS) {
                    sumTotalTermFreq
                } else {
                    fstTermsInput.readVLong()
                }
                val docCount = fstTermsInput.readVInt()
                if (docCount < 0 || docCount > state.segmentInfo.maxDoc) {
                    throw CorruptIndexException("invalid docCount: $docCount maxDoc: ${state.segmentInfo.maxDoc}")
                }
                if (sumDocFreq < docCount) {
                    throw CorruptIndexException("invalid sumDocFreq: $sumDocFreq docCount: $docCount")
                }
                if (sumTotalTermFreq < sumDocFreq) {
                    throw CorruptIndexException("invalid sumTotalTermFreq: $sumTotalTermFreq sumDocFreq: $sumDocFreq")
                }
                val current = TermsReader(fieldInfo, fstTermsInput, numTerms, sumTotalTermFreq, sumDocFreq, docCount)
                if (fields.put(fieldInfo.name, current) != null) {
                    throw CorruptIndexException("duplicate fields: ${fieldInfo.name}")
                }
            }
        } catch (t: Throwable) {
            runCatching { fstTermsInput.close() }
            throw t
        }
    }

    private fun seekDir(input: IndexInput) {
        input.seek(input.length - CodecUtil.FOOTER_LENGTH - 8L)
        input.seek(input.readLong())
    }

    override fun iterator(): Iterator<String> = fields.keys.iterator()

    override fun terms(field: String): Terms? = fields[field]

    override fun size(): Int = fields.size

    override fun checkIntegrity() {
        CodecUtil.checksumEntireFile(fstTermsInput)
        postingsReader.checkIntegrity()
    }

    override fun close() {
        try {
            try {
                postingsReader.close()
            } finally {
                fstTermsInput.close()
            }
        } finally {
            fields.clear()
        }
    }

    override fun toString(): String = "FSTTermsReader(fields=${fields.size})"

    private class LocalTermOutputs(fieldInfo: FieldInfo) : FSTTermOutputs(fieldInfo)

    private inner class TermsReader(
        private val fieldInfo: FieldInfo,
        input: IndexInput,
        private val numTerms: Long,
        private val sumTotalTermFreqValue: Long,
        private val sumDocFreqValue: Long,
        private val docCountValue: Int,
    ) : Terms() {
        private val dict: Fst<FSTTermOutputs.TermData> = Fst.read(input, input, LocalTermOutputs(fieldInfo))

        override fun hasFreqs(): Boolean = fieldInfo.indexOptions != IndexOptions.DOCS
        override fun hasPositions(): Boolean =
            fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS ||
                fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

        override fun hasOffsets(): Boolean =
            fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

        override fun hasPayloads(): Boolean = fieldInfo.storePayloads
        override fun size(): Long = numTerms
        override fun sumTotalTermFreq(): Long = sumTotalTermFreqValue
        override fun docCount(): Int = docCountValue

        /** Returns the total document frequency summed across all terms of this field. */
        fun getSumDocFreq(): Long = sumDocFreqValue

        override fun iterator(): TermsEnum = SegmentTermsEnum()

        private inner class SegmentTermsEnum : TermsEnum() {
            private val state: BlockTermState = postingsReader.newTermState()
            private val fstEnum = BytesRefFstEnum(dict)
            private var currentTerm: BytesRef? = null
            private var meta: FSTTermOutputs.TermData? = null
            private var decoded = false

            private fun updateEnum(pair: BytesRefFstEnum.InputOutput<FSTTermOutputs.TermData>?) {
                if (pair == null) {
                    currentTerm = null
                    meta = null
                } else {
                    currentTerm = BytesRef(pair.input.toByteArray())
                    meta = pair.output
                    state.docFreq = pair.output.docFreq
                    state.totalTermFreq = pair.output.totalTermFreq
                }
                decoded = false
            }

            private fun decodeMetaData() {
                if (!decoded) {
                    val m = checkNotNull(meta) { "TermsEnum is not positioned" }
                    val bytes = m.bytes ?: ByteArray(0)
                    postingsReader.decodeTerm(ByteArrayDataInput(bytes), fieldInfo, state, absolute = true)
                    decoded = true
                }
            }

            override fun next(): String? {
                updateEnum(fstEnum.next())
                return currentTerm?.utf8ToString()
            }

            override fun seekExact(term: String): Boolean {
                updateEnum(fstEnum.seekExact(BytesRef.fromUtf8(term)))
                return currentTerm != null
            }

            override fun seekCeil(term: String): SeekStatus {
                val target = BytesRef.fromUtf8(term)
                updateEnum(fstEnum.seekCeil(target))
                val cur = currentTerm ?: return SeekStatus.END
                return if (cur == target) SeekStatus.FOUND else SeekStatus.NOT_FOUND
            }

            override fun term(): String = checkNotNull(currentTerm).utf8ToString()
            override fun termBytes(): ByteArray = checkNotNull(currentTerm).toByteArray()
            override fun docFreq(): Int = state.docFreq
            override fun totalTermFreq(): Long =
                if (state.totalTermFreq == -1L) state.docFreq.toLong() else state.totalTermFreq

            override fun postings(flags: Int): PostingsEnum {
                decodeMetaData()
                return postingsReader.postings(fieldInfo, state, null, flags)
            }

            override fun impacts(flags: Int): ImpactsEnum {
                decodeMetaData()
                return postingsReader.impacts(fieldInfo, state, flags)
            }
        }
    }
}
