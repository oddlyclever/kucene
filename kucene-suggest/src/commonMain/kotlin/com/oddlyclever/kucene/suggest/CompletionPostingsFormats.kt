package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.BulkScorer
import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.CollectionTerminatedException
import com.oddlyclever.kucene.ConstantScoreScorer
import com.oddlyclever.kucene.Explanation
import com.oddlyclever.kucene.LeafCollector
import com.oddlyclever.kucene.PayloadAttribute
import com.oddlyclever.kucene.PositionIncrementAttribute
import com.oddlyclever.kucene.ScoreMode
import com.oddlyclever.kucene.Scorer
import com.oddlyclever.kucene.ScorerSupplier
import com.oddlyclever.kucene.TokenStream
import com.oddlyclever.kucene.Weight
import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.compat.lucene.fst.IntsRef
import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.RamUsageEstimator
import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.Automaton
import com.oddlyclever.kucene.store.automaton.CharacterRunAutomaton
import com.oddlyclever.kucene.store.automaton.Operations
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.FilterTerms
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.jvm.JvmOverloads

internal data class NrtEntry(
    val surface: String,
    val analyzed: String,
    val weight: Long,
    val docId: Int,
    val payload: ByteArray?,
)

private data class SimpleTermPostings(
    val term: String,
    val docs: List<Pair<Int, Int>>,
)

private class InMemoryDelegatePostingsFormat(name: String) : PostingsFormat(name) {
    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer {
        return object : FieldsConsumer() {
            override fun write(fields: Fields, norms: NormsProducer?) {
                val outName = IndexFileNames.segmentFileName(
                    state.segmentInfo.name,
                    state.segmentSuffix,
                    DELEGATE_EXT,
                )
                state.directory.createOutput(outName, state.context).use { out ->
                    CodecUtil.writeIndexHeader(
                        out,
                        DELEGATE_CODEC,
                        1,
                        state.segmentInfo.id,
                        state.segmentSuffix,
                    )
                    val fieldNames = fields.toList()
                    out.writeVInt(fieldNames.size)
                    for (field in fieldNames) {
                        val terms = fields.terms(field)
                        out.writeString(field)
                        val termList = ArrayList<SimpleTermPostings>()
                        if (terms != null) {
                            val te = terms.iterator()
                            while (true) {
                                val t = te.next() ?: break
                                val pe = te.postings(PostingsEnum.FREQS)
                                val docs = ArrayList<Pair<Int, Int>>()
                                while (true) {
                                    val d = pe.nextDoc()
                                    if (d == DocIdSetIterator.NO_MORE_DOCS) break
                                    docs.add(d to pe.freq())
                                }
                                termList.add(SimpleTermPostings(t, docs))
                            }
                        }
                        out.writeVInt(termList.size)
                        for (tp in termList) {
                            out.writeString(tp.term)
                            out.writeVInt(tp.docs.size)
                            for ((d, f) in tp.docs) {
                                out.writeVInt(d)
                                out.writeVInt(f)
                            }
                        }
                    }
                    CodecUtil.writeFooter(out)
                }
            }

            override fun close() {}
        }
    }

    override fun fieldsProducer(state: SegmentReadState): FieldsProducer {
        val loaded = LinkedHashMap<String, List<SimpleTermPostings>>()
        val inName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            DELEGATE_EXT,
        )
        state.directory.openChecksumInput(inName).use { input ->
            CodecUtil.checkIndexHeader(
                input,
                DELEGATE_CODEC,
                1,
                1,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            val fieldCount = input.readVInt()
            for (f in 0 until fieldCount) {
                val field = input.readString()
                val termCount = input.readVInt()
                val termList = ArrayList<SimpleTermPostings>(termCount)
                for (t in 0 until termCount) {
                    val term = input.readString()
                    val docCount = input.readVInt()
                    val docs = ArrayList<Pair<Int, Int>>(docCount)
                    for (d in 0 until docCount) {
                        docs.add(input.readVInt() to input.readVInt())
                    }
                    termList.add(SimpleTermPostings(term, docs))
                }
                loaded[field] = termList
            }
            CodecUtil.checkFooter(input)
        }
        return object : FieldsProducer() {
            override fun iterator(): Iterator<String> = loaded.keys.iterator()

            override fun terms(field: String): Terms? {
                val entries = loaded[field] ?: return null
                return object : Terms() {
                    override fun size(): Long = entries.size.toLong()
                    override fun docCount(): Int = entries.flatMap { e -> e.docs.map { it.first } }.distinct().size
                    override fun sumTotalTermFreq(): Long = entries.sumOf { e -> e.docs.sumOf { it.second.toLong() } }
                    override fun iterator(): TermsEnum = object : TermsEnum() {
                        private var idx = -1

                        override fun next(): String? {
                            idx++
                            return if (idx in entries.indices) entries[idx].term else null
                        }

                        override fun seekCeil(term: String): SeekStatus {
                            for (i in entries.indices) {
                                val c = entries[i].term.compareTo(term)
                                if (c == 0) {
                                    idx = i
                                    return SeekStatus.FOUND
                                }
                                if (c > 0) {
                                    idx = i
                                    return SeekStatus.NOT_FOUND
                                }
                            }
                            idx = entries.size
                            return SeekStatus.END
                        }

                        override fun term(): String = entries[idx].term
                        override fun docFreq(): Int = entries[idx].docs.size
                        override fun totalTermFreq(): Long = entries[idx].docs.sumOf { it.second.toLong() }
                        override fun postings(flags: Int): PostingsEnum {
                            val docs = entries[idx].docs
                            return object : PostingsEnum() {
                                private var p = -1
                                override fun docID(): Int = when {
                                    p < 0 -> -1
                                    p >= docs.size -> NO_MORE_DOCS
                                    else -> docs[p].first
                                }
                                override fun nextDoc(): Int {
                                    p++
                                    return docID()
                                }
                                override fun advance(target: Int): Int = slowAdvance(target)
                                override fun cost(): Long = docs.size.toLong()
                                override fun freq(): Int = docs[p].second
                                override fun nextPosition(): Int = -1
                                override fun startOffset(): Int = -1
                                override fun endOffset(): Int = -1
                            }
                        }
                    }
                }
            }

            override fun size(): Int = loaded.size
            override fun checkIntegrity() {}
            override fun close() {}
        }
    }

    companion object {
        const val DELEGATE_EXT: String = "cdl"
        const val DELEGATE_CODEC: String = "CompletionDelegate"
    }
}

/**
 * Wraps a delegate [PostingsFormat] to persist per-field NRT completion indexes (`.cmp` + `.lkp`)
 * alongside regular postings, matching Apache Lucene's
 * `org.apache.lucene.search.suggest.document.CompletionPostingsFormat`.
 */
public abstract class CompletionPostingsFormat protected constructor(
    name: String,
) : PostingsFormat(name) {
    /** Returns the underlying [PostingsFormat] responsible for standard postings storage. */
    protected abstract fun delegatePostingsFormat(): PostingsFormat

    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer {
        val delegateConsumer = delegatePostingsFormat().fieldsConsumer(state)
        return object : FieldsConsumer() {
            override fun write(fields: Fields, norms: NormsProducer?) {
                delegateConsumer.write(fields, norms)
                val cmpName = IndexFileNames.segmentFileName(
                    state.segmentInfo.name,
                    state.segmentSuffix,
                    INDEX_EXTENSION,
                )
                val lkpName = IndexFileNames.segmentFileName(
                    state.segmentInfo.name,
                    state.segmentSuffix,
                    DICT_EXTENSION,
                )
                val fieldMeta = ArrayList<Triple<String, Long, Pair<Long, Long>>>()
                state.directory.createOutput(lkpName, state.context).use { lkpOut ->
                    CodecUtil.writeIndexHeader(
                        lkpOut,
                        CODEC_NAME,
                        COMPLETION_VERSION_CURRENT,
                        state.segmentInfo.id,
                        state.segmentSuffix,
                    )
                    for (field in fields.sorted()) {
                        val terms = fields.terms(field) ?: continue
                        val entries = ArrayList<NrtEntry>()
                        val te = terms.iterator()
                        while (true) {
                            val term = te.next() ?: break
                            val pe = te.postings(PostingsEnum.POSITIONS)
                            while (true) {
                                val doc = pe.nextDoc()
                                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                                val pos = pe.nextPosition()
                                val payload = if (pos >= 0) pe.payload() else null
                                val weight = pe.freq().toLong().coerceAtLeast(1L)
                                entries.add(
                                    NrtEntry(
                                        surface = term,
                                        analyzed = term,
                                        weight = weight,
                                        docId = doc,
                                        payload = payload,
                                    ),
                                )
                            }
                        }
                        if (entries.isNotEmpty()) {
                            val offset = lkpOut.filePointer
                            val minW = entries.minOf { it.weight }
                            val maxW = entries.maxOf { it.weight }
                            NRTSuggester(entries).save(lkpOut)
                            fieldMeta.add(Triple(field, offset, minW to maxW))
                        }
                    }
                    CodecUtil.writeFooter(lkpOut)
                }
                state.directory.createOutput(cmpName, state.context).use { cmpOut ->
                    CodecUtil.writeIndexHeader(
                        cmpOut,
                        CODEC_NAME,
                        COMPLETION_VERSION_CURRENT,
                        state.segmentInfo.id,
                        state.segmentSuffix,
                    )
                    cmpOut.writeVInt(fieldMeta.size)
                    for ((field, offset, weights) in fieldMeta) {
                        cmpOut.writeString(field)
                        cmpOut.writeVLong(offset)
                        cmpOut.writeVLong(weights.first)
                        cmpOut.writeVLong(weights.second)
                        cmpOut.writeByte(DEFAULT_FIELD_TYPE)
                    }
                    CodecUtil.writeFooter(cmpOut)
                }
            }

            override fun close() {
                delegateConsumer.close()
            }
        }
    }

    override fun fieldsProducer(state: SegmentReadState): FieldsProducer {
        val delegateProducer = delegatePostingsFormat().fieldsProducer(state)
        val cmpName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            INDEX_EXTENSION,
        )
        val lkpName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            DICT_EXTENSION,
        )
        val readers = LinkedHashMap<String, CompletionsTermsReader>()
        val lkpInput = state.directory.openInput(lkpName, state.context)
        try {
            CodecUtil.checkIndexHeader(
                lkpInput,
                CODEC_NAME,
                COMPLETION_CODEC_VERSION,
                COMPLETION_VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            state.directory.openChecksumInput(cmpName).use { cmpIn ->
                CodecUtil.checkIndexHeader(
                    cmpIn,
                    CODEC_NAME,
                    COMPLETION_CODEC_VERSION,
                    COMPLETION_VERSION_CURRENT,
                    state.segmentInfo.id,
                    state.segmentSuffix,
                )
                val count = cmpIn.readVInt()
                for (i in 0 until count) {
                    val field = cmpIn.readString()
                    val offset = cmpIn.readVLong()
                    val minW = cmpIn.readVLong()
                    val maxW = cmpIn.readVLong()
                    val type = cmpIn.readByte()
                    readers[field] = CompletionsTermsReader(lkpInput, offset, minW, maxW, type)
                }
                CodecUtil.checkFooter(cmpIn)
            }
        } catch (t: Throwable) {
            lkpInput.close()
            delegateProducer.close()
            throw t
        }
        return object : FieldsProducer() {
            override fun iterator(): Iterator<String> = delegateProducer.iterator()

            override fun terms(field: String): Terms? {
                val base = delegateProducer.terms(field) ?: return null
                val reader = readers[field] ?: return base
                return CompletionTerms(base, reader)
            }

            override fun size(): Int = delegateProducer.size()

            override fun checkIntegrity() {
                delegateProducer.checkIntegrity()
            }

            override fun close() {
                try {
                    lkpInput.close()
                } finally {
                    delegateProducer.close()
                }
            }
        }
    }

    public companion object {
        /** Codec format name prefix written to completion headers (`"Completion"`). */
        public const val CODEC_NAME: String = "Completion"

        /** Initial completion codec format version (`1`). */
        public const val COMPLETION_CODEC_VERSION: Int = 1

        /** Current completion codec format version (`1`). */
        public const val COMPLETION_VERSION_CURRENT: Int = 1

        /** Completion index metadata file extension (`"cmp"`). */
        public const val INDEX_EXTENSION: String = "cmp"

        /** Completion FST lookup dictionary file extension (`"lkp"`). */
        public const val DICT_EXTENSION: String = "lkp"

        private const val DEFAULT_FIELD_TYPE: Byte = 0
    }
}

/** Completion postings format compatible with Lucene 5.0 (`"completion"`). */
public open class Completion50PostingsFormat : CompletionPostingsFormat("completion") {
    override fun delegatePostingsFormat(): PostingsFormat = InMemoryDelegatePostingsFormat("Lucene50")
}

/** Completion postings format compatible with Lucene 8.4 (`"Completion84"`). */
public open class Completion84PostingsFormat : CompletionPostingsFormat("Completion84") {
    override fun delegatePostingsFormat(): PostingsFormat = InMemoryDelegatePostingsFormat("Lucene84")
}

/** Completion postings format compatible with Lucene 9.0 (`"Completion90"`). */
public open class Completion90PostingsFormat : CompletionPostingsFormat("Completion90") {
    override fun delegatePostingsFormat(): PostingsFormat = InMemoryDelegatePostingsFormat("Lucene90")
}

/** Completion postings format compatible with Lucene 9.9 (`"Completion99"`). */
public open class Completion99PostingsFormat : CompletionPostingsFormat("Completion99") {
    override fun delegatePostingsFormat(): PostingsFormat = InMemoryDelegatePostingsFormat("Lucene99")
}

/** Completion postings format compatible with Lucene 9.12 (`"Completion912"`). */
public open class Completion912PostingsFormat : CompletionPostingsFormat("Completion912") {
    override fun delegatePostingsFormat(): PostingsFormat = InMemoryDelegatePostingsFormat("Lucene912")
}

/** Completion postings format compatible with Lucene 10.1 (`"Completion101"`). */
public open class Completion101PostingsFormat : CompletionPostingsFormat("Completion101") {
    override fun delegatePostingsFormat(): PostingsFormat = InMemoryDelegatePostingsFormat("Lucene103")
}

/** Completion postings format for Lucene 10.4+ (`"Completion104"`). */
public open class Completion104PostingsFormat : CompletionPostingsFormat("Completion104") {
    override fun delegatePostingsFormat(): PostingsFormat = InMemoryDelegatePostingsFormat("Lucene104")
}

/**
 * Token stream flattening an analyzed completion token graph into separate serialized forms with
 * attached payload bytes, matching Apache Lucene's
 * `org.apache.lucene.search.suggest.document.CompletionTokenStream`.
 */
public class CompletionTokenStream @JvmOverloads constructor(
    internal val input: TokenStream,
    /** Whether separator labels (`U+001F`) are preserved between adjacent tokens. */
    public val preserveSep: Boolean = CompletionAnalyzer.DEFAULT_PRESERVE_SEP,
    /** Whether empty position gaps are preserved as hole markers. */
    public val preservePositionIncrements: Boolean = CompletionAnalyzer.DEFAULT_PRESERVE_POSITION_INCREMENTS,
    /** Maximum expanded graph paths emitted before throwing. */
    public val maxGraphExpansions: Int = CompletionAnalyzer.DEFAULT_MAX_GRAPH_EXPANSIONS,
) : TokenStream() {

    private val termAtt: CharTermAttribute = addAttribute<CharTermAttribute>()
    private val payloadAtt: PayloadAttribute = addAttribute<PayloadAttribute>()
    private val posIncAtt: PositionIncrementAttribute = addAttribute<PositionIncrementAttribute>()

    private var payloadBytes: ByteArray? = null
    private var expanded: List<String> = emptyList()
    private var cursor: Int = 0
    private var prepared: Boolean = false

    /** Attaches [payload] to every emitted completion form from this token stream. */
    public fun setPayload(payload: ByteArray?) {
        this.payloadBytes = payload?.copyOf()
    }

    /** Returns the currently configured completion payload bytes, or `null` if unset. */
    public fun getPayload(): ByteArray? = payloadBytes?.copyOf()

    private fun ensurePrepared() {
        if (prepared) return
        val tokens = input.drainToTokens()
        expanded = CompletionAnalyzer.expandTokenGraphToStrings(
            tokens = tokens,
            textLength = null,
            preserveSep = preserveSep,
            preservePositionIncrements = preservePositionIncrements,
            maxGraphExpansions = maxGraphExpansions,
        )
        cursor = 0
        prepared = true
    }

    override fun incrementToken(): Boolean {
        ensurePrepared()
        if (cursor >= expanded.size) return false
        clearAttributes()
        termAtt.setEmpty().append(expanded[cursor++])
        posIncAtt.setPositionIncrement(1)
        payloadAtt.setPayload(payloadBytes?.copyOf())
        return true
    }

    override fun reset() {
        super.reset()
        prepared = false
        cursor = 0
        expanded = emptyList()
    }

    override fun end() {
        super.end()
    }

    override fun close() {
        input.close()
    }

    /** Converts this stream's emitted completion forms into an [Automaton]. */
    public fun toAutomaton(): Automaton = toAutomaton(unicodeAware = false)

    /**
     * Converts this stream's emitted completion forms into an [Automaton], emitting UTF-32 code-point
     * transitions when [unicodeAware] is `true` or UTF-8 byte transitions when `false`.
     */
    public fun toAutomaton(unicodeAware: Boolean): Automaton {
        val prevPrepared = prepared
        val prevCursor = cursor
        reset()
        ensurePrepared()
        val forms = expanded
        prepared = prevPrepared
        cursor = prevCursor
        if (forms.isEmpty()) return Automata.makeEmpty()
        fun makeFormAutomaton(form: String): Automaton =
            if (unicodeAware) Automata.makeString(form) else Automata.makeBinary(form.encodeToByteArray())
        if (forms.size == 1) return makeFormAutomaton(forms[0])
        return Operations.union(forms.map(::makeFormAutomaton))
    }
}

/**
 * In-memory FST-style weighted completion suggester executing prioritized prefix/regex lookups,
 * matching Apache Lucene's `org.apache.lucene.search.suggest.document.NRTSuggester`.
 */
public class NRTSuggester internal constructor(
    entries: List<NrtEntry>,
) : Accountable {
    private val sortedEntries: List<NrtEntry> = entries.sortedWith(
        compareByDescending<NrtEntry> { it.weight }
            .thenBy { it.surface }
            .thenBy { it.docId },
    )

    /**
     * Evaluates completion entries matching `scorer.automaton` and accepted by [acceptDocs], writing
     * top-scored suggestions into [collector].
     */
    public fun lookup(
        scorer: CompletionScorer,
        acceptDocs: Bits?,
        collector: TopSuggestDocsCollector,
    ) {
        val matcher = CharacterRunAutomaton(scorer.automaton)
        for (entry in sortedEntries) {
            if (!scorer.accept(entry.docId, acceptDocs)) continue
            val matchedPrefix = matchPrefixPath(matcher, entry.analyzed) ?: continue
            scorer.completionWeight.applyMatch(matchedPrefix)
            val boost = scorer.completionWeight.currentBoost()
            val ctx = scorer.completionWeight.currentContext()
            val finalScore = scorer.score(entry.weight.toFloat(), boost)
            try {
                collector.collect(entry.docId, entry.surface, ctx, finalScore)
            } catch (_: CollectionTerminatedException) {
                break
            }
        }
    }

    private fun matchPrefixPath(matcher: CharacterRunAutomaton, analyzed: String): IntsRef? {
        // Check UTF-8 byte transitions first (used by Prefix/Fuzzy/Context queries), then Unicode
        // code-point transitions (used by RegExp/unicode-aware automata and Automata.makeString).
        val utf8 = analyzed.encodeToByteArray()
        var state = 0
        if (matcher.isAccept(state)) return IntsRef(IntArray(0))
        val bytePath = IntArray(utf8.size)
        for (i in utf8.indices) {
            val b = utf8[i].toInt() and 0xFF
            bytePath[i] = b
            state = matcher.step(state, b)
            if (state == -1) break
            if (matcher.isAccept(state)) return IntsRef(bytePath, 0, i + 1)
        }
        if (utf8.size != analyzed.length) {
            state = 0
            val cpPath = IntArray(analyzed.length)
            var idx = 0
            var count = 0
            while (idx < analyzed.length) {
                val hi = analyzed[idx]
                val cp = if (hi.isHighSurrogate() && idx + 1 < analyzed.length && analyzed[idx + 1].isLowSurrogate()) {
                    idx += 2
                    0x10000 + ((hi.code - 0xD800) shl 10) + (analyzed[idx - 1].code - 0xDC00)
                } else {
                    idx++
                    hi.code
                }
                cpPath[count++] = cp
                state = matcher.step(state, cp)
                if (state == -1) break
                if (matcher.isAccept(state)) return IntsRef(cpPath, 0, count)
            }
        }
        return null
    }

    /** Serializes this suggester onto [out]. */
    public fun save(out: DataOutput) {
        out.writeVInt(sortedEntries.size)
        for (entry in sortedEntries) {
            out.writeString(entry.surface)
            out.writeString(entry.analyzed)
            out.writeVLong(encode(entry.weight))
            out.writeVInt(entry.docId)
            val payload = entry.payload
            if (payload == null) {
                out.writeVInt(-1)
            } else {
                out.writeVInt(payload.size)
                if (payload.isNotEmpty()) {
                    out.writeBytes(payload, 0, payload.size)
                }
            }
        }
    }

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() +
            sortedEntries.sumOf {
                64L + it.surface.length * 2L + it.analyzed.length * 2L + (it.payload?.size ?: 0)
            }

    override fun getChildResources(): Collection<Accountable> = emptyList()

    public companion object {
        private const val MAX_ENCODED_WEIGHT: Long = Int.MAX_VALUE.toLong()

        /** Creates an [NRTSuggester] directly from weighted `(surface, analyzed, weight, docId, payload)` entries. */
        public fun fromEntries(
            entries: List<Triple<String, Long, Int>>,
        ): NRTSuggester = NRTSuggester(
            entries.map { (surface, weight, docId) ->
                NrtEntry(surface = surface, analyzed = surface, weight = weight, docId = docId, payload = null)
            },
        )

        /** Loads an [NRTSuggester] serialized by [save] from [input]. */
        public fun load(input: IndexInput): NRTSuggester {
            val count = input.readVInt()
            val list = ArrayList<NrtEntry>(count)
            for (i in 0 until count) {
                val surface = input.readString()
                val analyzed = input.readString()
                val encodedWeight = input.readVLong()
                val weight = decode(encodedWeight)
                val docId = input.readVInt()
                val payloadLen = input.readVInt()
                val payload = if (payloadLen < 0) {
                    null
                } else {
                    ByteArray(payloadLen).also { arr ->
                        if (payloadLen > 0) input.readBytes(arr, 0, payloadLen)
                    }
                }
                list.add(NrtEntry(surface, analyzed, weight, docId, payload))
            }
            return NRTSuggester(list)
        }

        /**
         * Inverts non-negative `0..Int.MAX_VALUE` weight [input] into an ascending byte-sortable
         * cost value matching Lucene's `NRTSuggester.encode`.
         */
        public fun encode(input: Long): Long {
            if (input < 0L || input > MAX_ENCODED_WEIGHT) {
                throw UnsupportedOperationException("cannot encode value: $input")
            }
            return MAX_ENCODED_WEIGHT - input
        }

        /** Restores original completion weight from encoded cost [output]. */
        public fun decode(output: Long): Long {
            require(output in 0L..MAX_ENCODED_WEIGHT) { "cannot decode value: $output" }
            return MAX_ENCODED_WEIGHT - output
        }
    }
}

/**
 * Per-field reader lazily decoding an [NRTSuggester] along with field weight bounds and type
 * marker, matching Apache Lucene's
 * `org.apache.lucene.search.suggest.document.CompletionsTermsReader`.
 */
public class CompletionsTermsReader : Accountable {
    private val dictIn: IndexInput?
    private val offset: Long
    private var cachedSuggester: NRTSuggester?

    /** Minimum indexed completion weight in the field. */
    public val minWeight: Long

    /** Maximum indexed completion weight in the field. */
    public val maxWeight: Long

    /** Encoded completion field type byte. */
    public val type: Byte

    /** Constructs a reader loading its [NRTSuggester] from [dictIn] at byte [offset]. */
    public constructor(
        dictIn: IndexInput,
        offset: Long,
        minWeight: Long,
        maxWeight: Long,
        type: Byte,
    ) {
        this.dictIn = dictIn
        this.offset = offset
        this.minWeight = minWeight
        this.maxWeight = maxWeight
        this.type = type
        this.cachedSuggester = null
    }

    /** Constructs an in-memory [CompletionsTermsReader] backed directly by [suggester]. */
    public constructor(
        suggester: NRTSuggester,
        minWeight: Long,
        maxWeight: Long,
        type: Byte,
    ) {
        this.dictIn = null
        this.offset = 0L
        this.minWeight = minWeight
        this.maxWeight = maxWeight
        this.type = type
        this.cachedSuggester = suggester
    }

    /** Returns the [NRTSuggester] for this field, decoding lazily on first access. */
    public fun suggester(): NRTSuggester {
        val existing = cachedSuggester
        if (existing != null) return existing
        val clone = checkNotNull(dictIn).clone()
        return clone.use { inp ->
            inp.seek(offset)
            NRTSuggester.load(inp).also { cachedSuggester = it }
        }
    }

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + (cachedSuggester?.ramBytesUsed() ?: 0L)

    override fun getChildResources(): Collection<Accountable> =
        listOfNotNull(cachedSuggester)
}

/**
 * [FilterTerms] wrapper exposing [NRTSuggester], minimum/maximum completion weights, and field
 * type for completion fields, matching Apache Lucene's
 * `org.apache.lucene.search.suggest.document.CompletionTerms`.
 */
public class CompletionTerms(
    input: Terms,
    private val reader: CompletionsTermsReader?,
) : FilterTerms(input) {
    /** Returns the completion field type byte. */
    public fun getType(): Byte = reader?.type ?: 0

    /** Returns the minimum completion weight stored in this field. */
    public fun getMinWeight(): Long = reader?.minWeight ?: 0L

    /** Returns the maximum completion weight stored in this field. */
    public fun getMaxWeight(): Long = reader?.maxWeight ?: 0L

    /** Returns the [NRTSuggester] backing this field, or `null` when absent. */
    public fun suggester(): NRTSuggester? = reader?.suggester()
}

/**
 * Expert [Weight] evaluating a [CompletionQuery] automaton over [CompletionTerms], matching
 * Apache Lucene's `org.apache.lucene.search.suggest.document.CompletionWeight`.
 */
public open class CompletionWeight(
    /** Underlying completion query evaluated by this weight. */
    public val completionQuery: CompletionQuery,
    private val automaton: Automaton,
) : Weight(completionQuery) {
    /** Returns the query [Automaton] matched against completion entries. */
    public fun getAutomaton(): Automaton = automaton

    /** Hook invoked when advancing across matched automaton paths. */
    protected open fun setNextMatch(@Suppress("UNUSED_PARAMETER") pathPrefix: IntsRef) {}

    internal fun applyMatch(pathPrefix: IntsRef) {
        setNextMatch(pathPrefix)
    }

    /** Returns the boost multiplier applied to matched completions (`0f` if unboosted). */
    protected open fun boost(): Float = 0f

    /** Returns the context label associated with the current match, or `null` if none. */
    protected open fun context(): CharSequence? = null

    internal fun currentBoost(): Float = boost()

    internal fun currentContext(): CharSequence? = context()

    override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
        val terms = context.reader.terms(completionQuery.field) as? CompletionTerms ?: return null
        val suggester = terms.suggester() ?: return null
        val scorer = CompletionScorer(
            weight = this,
            suggester = suggester,
            reader = context.reader,
            filterDocs = null,
            filtered = false,
            automaton = automaton,
            internalMarker = true,
        )
        return object : ScorerSupplier() {
            override fun get(leadCost: Long): Scorer =
                ConstantScoreScorer(1.0f, ScoreMode.COMPLETE, DocIdSetIterator.empty())

            override fun bulkScorer(): BulkScorer = scorer

            override fun cost(): Long = 0L
        }
    }

    override fun isCacheable(ctx: LeafReaderContext): Boolean = true

    override fun explain(context: LeafReaderContext, doc: Int): Explanation =
        Explanation.noMatch("CompletionWeight does not support per-document explain")
}

/**
 * Expert [BulkScorer] driving [NRTSuggester.lookup] into a [TopSuggestDocsCollector], matching
 * Apache Lucene's `org.apache.lucene.search.suggest.document.CompletionScorer`.
 */
public open class CompletionScorer protected constructor(
    /** Owning [CompletionWeight]. */
    protected val weight: CompletionWeight,
    private val suggester: NRTSuggester,
    /** Target segment [LeafReader]. */
    public val reader: LeafReader,
    private val filterDocs: Bits?,
    /** Whether a document filter restricts candidate hits. */
    public val filtered: Boolean,
    /** Query automaton matched against completion forms. */
    public val automaton: Automaton,
) : BulkScorer() {
    internal constructor(
        weight: CompletionWeight,
        suggester: NRTSuggester,
        reader: LeafReader,
        filterDocs: Bits?,
        filtered: Boolean,
        automaton: Automaton,
        @Suppress("UNUSED_PARAMETER") internalMarker: Boolean,
    ) : this(weight, suggester, reader, filterDocs, filtered, automaton)

    internal val completionWeight: CompletionWeight get() = weight

    override fun score(collector: LeafCollector, acceptDocs: Bits?, min: Int, max: Int): Int {
        require(collector is TopSuggestDocsCollector) {
            "collector is not of type TopSuggestDocsCollector"
        }
        suggester.lookup(this, acceptDocs, collector)
        return max
    }

    override fun cost(): Long = 0L

    /** Returns `true` if [docID] passes both [filterDocs] and [liveDocs]. */
    public fun accept(docID: Int, liveDocs: Bits?): Boolean =
        (filterDocs == null || filterDocs.get(docID)) && (liveDocs == null || liveDocs.get(docID))

    /** Combines base completion [weight] and context [boost] matching Lucene's `CompletionScorer.score`. */
    public open fun score(weight: Float, boost: Float): Float = when {
        boost == 0f -> weight
        weight == 0f -> boost
        else -> weight * boost
    }
}
