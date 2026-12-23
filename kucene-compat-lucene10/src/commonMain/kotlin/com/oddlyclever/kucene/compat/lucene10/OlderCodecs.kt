package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene9.LegacyLucene9PostingsReader
import com.oddlyclever.kucene.compat.lucene9.Lucene90BlockTreeTermsReader
import com.oddlyclever.kucene.compat.lucene9.Lucene912PostingsReader
import com.oddlyclever.kucene.compat.lucene9.PostingsReaderContract
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.index.BlockImpacts
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.compat.lucene9.IntBlockTermState as Lucene9TermState

/** A term's statistics and postings, however the codec that wrote it stores them. */
internal class TermHit(val docFreq: Int, val postings: TermPostings)

/** Field statistics, exact-term lookup and full enumeration over one segment's terms dictionary. */
internal interface TermLookup : AutoCloseable {
    fun stats(field: String): Pair<Int, Long>?
    fun lookup(field: FieldInfo, term: ByteArray): TermHit?

    /** Every term of [field] in order, with its full postings; used to merge segments. */
    fun allTerms(field: FieldInfo): List<Pair<ByteArray, TermPostings>>

    /** [field]'s terms as kucene-store's [com.oddlyclever.kucene.store.index.Terms], for kucene-core's searcher. */
    fun storeTerms(field: FieldInfo): com.oddlyclever.kucene.store.index.Terms?
}

/**
 * [TermLookup] dispatching each field to the postings format Lucene's `PerFieldPostingsFormat` recorded for it
 * (`PerFieldPostingsFormat.format` and `.suffix` field attributes), as Lucene reads a segment whose fields use
 * different postings formats.
 */
internal class PerFieldTermLookup private constructor(private val byField: Map<String, TermLookup>, private val all: List<TermLookup>) : TermLookup {
    override fun stats(field: String): Pair<Int, Long>? = byField[field]?.stats(field)

    override fun lookup(field: FieldInfo, term: ByteArray): TermHit? = byField[field.name]?.lookup(field, term)

    override fun allTerms(field: FieldInfo): List<Pair<ByteArray, TermPostings>> = byField[field.name]?.allTerms(field) ?: emptyList()

    override fun storeTerms(field: FieldInfo): com.oddlyclever.kucene.store.index.Terms? = byField[field.name]?.storeTerms(field)

    override fun close() {
        for (lookup in all) lookup.close()
    }

    companion object {
        /**
         * Opens the postings of every indexed field of [segment], defaulting to [defaultFormat] for fields without a
         * per-field format attribute.
         *
         * @throws com.oddlyclever.kucene.store.CorruptIndexException for a postings format this module cannot read.
         */
        fun open(dir: Directory, segment: SegmentInfo, fieldInfos: FieldInfos, defaultFormat: String): PerFieldTermLookup {
            val bySuffix = LinkedHashMap<String, TermLookup>()
            val byField = HashMap<String, TermLookup>()
            try {
                for (fi in fieldInfos) {
                    if (fi.indexOptions == com.oddlyclever.kucene.compat.lucene.IndexOptions.None) continue
                    val format = fi.attributes["PerFieldPostingsFormat.format"] ?: defaultFormat
                    val suffix = "${format}_${fi.attributes["PerFieldPostingsFormat.suffix"] ?: "0"}"
                    val tmd = com.oddlyclever.kucene.compat.lucene.IndexFileNames.segmentFileName(segment.name, suffix, "tmd")
                    if (tmd !in dir.listAll()) continue
                    byField[fi.name] = bySuffix.getOrPut(suffix) { openFormat(dir, segment, fieldInfos, format, suffix) }
                }
            } catch (t: Throwable) {
                for (lookup in bySuffix.values) runCatching { lookup.close() }
                throw t
            }
            return PerFieldTermLookup(byField, bySuffix.values.toList())
        }

        private fun openFormat(dir: Directory, segment: SegmentInfo, fieldInfos: FieldInfos, format: String, suffix: String): TermLookup = when (format) {
            "Lucene90" -> BlockTree90Lookup.lucene90(dir, segment, fieldInfos, suffix)
            "Lucene99" -> BlockTree90Lookup.lucene99(dir, segment, fieldInfos, suffix)
            "Lucene912" -> BlockTree90Lookup.lucene100(dir, segment, fieldInfos, suffix)
            "Lucene101" -> BlockTree90Lookup.lucene101(dir, segment, fieldInfos, suffix)
            "Lucene103", "Lucene104" -> {
                val layout = if (format == "Lucene103") PostingsLayout.LUCENE103 else PostingsLayout.LUCENE104
                val postings = Lucene104PostingsReader(
                    dir, segment, suffix,
                    hasProx = fieldInfos.any { it.indexOptions.hasPositions },
                    hasPayloadsOrOffsets = fieldInfos.any { it.storePayloads || it.indexOptions.hasOffsets },
                    layout = layout,
                )
                BlockTree103Lookup(Lucene103BlockTreeTermsReader(dir, segment, fieldInfos, suffix, postings))
            }
            else -> throw com.oddlyclever.kucene.store.CorruptIndexException("Postings format $format is not supported by the Lucene 10 module")
        }
    }
}

/** [TermLookup] over a Lucene 10.3+ block tree. */
internal class BlockTree103Lookup(private val reader: Lucene103BlockTreeTermsReader) : TermLookup {
    override fun stats(field: String): Pair<Int, Long>? = reader.terms(field)?.let { it.docCount to it.sumTotalTermFreq }

    override fun lookup(field: FieldInfo, term: ByteArray): TermHit? {
        val terms = reader.terms(field.name) ?: return null
        val entry = reader.seekExact(terms, term) ?: return null
        return TermHit(entry.state.docFreq, reader.postings.postings(field, entry.state))
    }

    override fun allTerms(field: FieldInfo): List<Pair<ByteArray, TermPostings>> {
        val terms = reader.terms(field.name) ?: return emptyList()
        return reader.allTerms(terms).map { it.term to reader.postings.postings(field, it.state) }
    }

    override fun storeTerms(field: FieldInfo): com.oddlyclever.kucene.store.index.Terms? {
        val terms = reader.terms(field.name) ?: return null
        return MaterializedTerms(allTerms(field), terms.docCount, terms.sumTotalTermFreq)
    }

    override fun close() = reader.close()
}

/**
 * [TermLookup] over the Lucene 9 block tree that Lucene 10.0 (`Lucene100Codec`, Lucene 9.12 postings)
 * and 10.1-10.2 (`Lucene101Codec`, Lucene 10.1 postings) still use.
 */
internal class BlockTree90Lookup(private val reader: Lucene90BlockTreeTermsReader) : TermLookup {
    override fun stats(field: String): Pair<Int, Long>? = reader.terms(field)?.let { it.docCount() to it.sumTotalTermFreq() }

    override fun lookup(field: FieldInfo, term: ByteArray): TermHit? {
        val terms = reader.terms(field.name) ?: return null
        val termsEnum = terms.iterator()
        if (!termsEnum.seekExact(term.decodeToString())) return null
        val hasFreqs = field.indexOptions.hasFreqs
        val pe = termsEnum.postings(if (hasFreqs) PostingsEnum.FREQS else PostingsEnum.NONE)
        val docs = ArrayList<Int>()
        val freqs = ArrayList<Int>()
        while (true) {
            val doc = pe.nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
            docs += doc
            if (hasFreqs) freqs += pe.freq()
        }
        return TermHit(termsEnum.docFreq(), TermPostings(docs.toIntArray(), if (hasFreqs) freqs.toIntArray() else null, null, null, null, null))
    }

    /**
     * Enumerates the field's terms with docs, freqs, positions, offsets and payloads, as the postings
     * enum reports them.
     */
    override fun allTerms(field: FieldInfo): List<Pair<ByteArray, TermPostings>> {
        val terms = reader.terms(field.name) ?: return emptyList()
        val hasFreqs = field.indexOptions.hasFreqs
        val hasPositions = field.indexOptions.hasPositions
        val hasOffsets = field.indexOptions.hasOffsets
        val hasPayloads = field.storePayloads && hasPositions
        val flags = when {
            hasOffsets || hasPayloads -> PostingsEnum.ALL
            hasPositions -> PostingsEnum.POSITIONS
            hasFreqs -> PostingsEnum.FREQS
            else -> PostingsEnum.NONE
        }
        val out = ArrayList<Pair<ByteArray, TermPostings>>()
        val te = terms.iterator()
        while (te.next() != null) {
            val pe = te.postings(flags)
            val docs = ArrayList<Int>()
            val freqs = ArrayList<Int>()
            val positions = ArrayList<Int>()
            val starts = ArrayList<Int>()
            val ends = ArrayList<Int>()
            val payloads = ArrayList<ByteArray?>()
            while (true) {
                val doc = pe.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                docs += doc
                if (hasFreqs) {
                    val freq = pe.freq()
                    freqs += freq
                    if (hasPositions) repeat(freq) {
                        positions += pe.nextPosition()
                        if (hasOffsets) {
                            starts += pe.startOffset()
                            ends += pe.endOffset()
                        }
                        if (hasPayloads) payloads += pe.payload()?.takeIf { it.isNotEmpty() }
                    }
                }
            }
            out += te.termBytes() to TermPostings(
                docs.toIntArray(),
                if (hasFreqs) freqs.toIntArray() else null,
                if (hasPositions) positions.toIntArray() else null,
                if (hasOffsets) starts.toIntArray() else null,
                if (hasOffsets) ends.toIntArray() else null,
                if (hasPayloads) payloads else null,
            )
        }
        return out
    }

    override fun storeTerms(field: FieldInfo): com.oddlyclever.kucene.store.index.Terms? = reader.terms(field.name)

    override fun close() = reader.close()

    companion object {
        fun lucene100(dir: Directory, segment: SegmentInfo, fieldInfos: FieldInfos, suffix: String = "Lucene912_0"): BlockTree90Lookup {
            val postings = Lucene912PostingsReader(dir, segment, fieldInfos, suffix)
            return BlockTree90Lookup(Lucene90BlockTreeTermsReader(dir, segment, fieldInfos, postings, suffix))
        }

        /** Lucene 9.9-9.11 (`Lucene99Codec`): the Lucene 9 block tree over Lucene 9.9 postings. */
        fun lucene99(dir: Directory, segment: SegmentInfo, fieldInfos: FieldInfos, suffix: String = "Lucene99_0"): BlockTree90Lookup {
            val postings = LegacyLucene9PostingsReader(dir, segment, fieldInfos, suffix, isLucene99 = true)
            return BlockTree90Lookup(Lucene90BlockTreeTermsReader(dir, segment, fieldInfos, postings, suffix))
        }

        /** Lucene 9.0-9.8 (`Lucene90` to `Lucene95`): the Lucene 9 block tree over Lucene 9.0 postings. */
        fun lucene90(dir: Directory, segment: SegmentInfo, fieldInfos: FieldInfos, suffix: String = "Lucene90_0"): BlockTree90Lookup {
            val postings = LegacyLucene9PostingsReader(dir, segment, fieldInfos, suffix, isLucene99 = false)
            return BlockTree90Lookup(Lucene90BlockTreeTermsReader(dir, segment, fieldInfos, postings, suffix))
        }

        fun lucene101(dir: Directory, segment: SegmentInfo, fieldInfos: FieldInfos, suffix: String = "Lucene101_0"): BlockTree90Lookup {
            val postings = Lucene101PostingsAdapter(
                Lucene104PostingsReader(
                    dir, segment, suffix,
                    hasProx = fieldInfos.any { it.indexOptions.hasPositions },
                    hasPayloadsOrOffsets = fieldInfos.any { it.storePayloads || it.indexOptions.hasOffsets },
                    layout = PostingsLayout.LUCENE101,
                ),
            )
            return BlockTree90Lookup(Lucene90BlockTreeTermsReader(dir, segment, fieldInfos, postings, suffix))
        }
    }
}

/** Presents the layout-aware postings reader to the Lucene 9 block tree, for Lucene 10.1 postings. */
internal class Lucene101PostingsAdapter(private val reader: Lucene104PostingsReader) : PostingsReaderContract {
    override fun init(metaIn: IndexInput, segment: SegmentInfo, segmentSuffix: String) = reader.init(metaIn)

    override fun decodeTerm(input: DataInput, fieldInfo: FieldInfo, state: Lucene9TermState, absolute: Boolean) {
        val mine = toMine(state)
        reader.decodeTerm(input, fieldInfo, mine, absolute)
        state.docStartFP = mine.docStartFp
        state.posStartFP = mine.posStartFp
        state.payStartFP = mine.payStartFp
        state.singletonDocID = mine.singletonDocId
        state.lastPosBlockOffset = mine.lastPosBlockOffset
    }

    override fun postings(fieldInfo: FieldInfo, state: Lucene9TermState, flags: Int): PostingsEnum =
        ArrayPostingsEnum(reader.postings(fieldInfo, toMine(state)))

    override fun close() = reader.close()

    private fun toMine(s: Lucene9TermState) =
        IntBlockTermState(s.docFreq, s.totalTermFreq, s.docStartFP, s.posStartFP, s.payStartFP, s.lastPosBlockOffset, s.singletonDocID)
}

/** An [ImpactsEnum] over fully decoded postings. */
internal class ArrayPostingsEnum(private val p: TermPostings) : ImpactsEnum() {
    private var i = -1
    private var posBase = 0
    private var posUpto = 0
    private var blockIdx = 0
    private val blocks: List<BlockImpacts> = p.blockImpacts?.takeIf { it.isNotEmpty() }
        ?: if (p.docs.isEmpty()) {
            emptyList()
        } else {
            val maxF = p.freqs?.maxOrNull()?.coerceAtLeast(1) ?: 1
            listOf(BlockImpacts(p.docs.last(), listOf(Impact(maxF, 1L))))
        }

    override fun docID(): Int = if (i < 0) -1 else if (i >= p.docs.size) NO_MORE_DOCS else p.docs[i]

    override fun nextDoc(): Int {
        if (i >= 0 && i < p.docs.size) posBase += p.freqs?.get(i) ?: 0
        i++
        posUpto = 0
        return docID()
    }

    override fun advance(target: Int): Int {
        if (i >= p.docs.size) return NO_MORE_DOCS
        if (i >= 0 && p.docs[i] >= target) return p.docs[i]
        var lo = (i + 1).coerceAtLeast(0)
        var hi = p.docs.size - 1
        var found = p.docs.size
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (p.docs[mid] >= target) {
                found = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        if (p.positions != null && p.freqs != null) {
            val start = i.coerceAtLeast(0)
            for (k in start until found) {
                posBase += p.freqs[k]
            }
        }
        i = found
        posUpto = 0
        return docID()
    }

    override fun advanceShallow(target: Int): Int {
        if (blockIdx >= blocks.size) return NO_MORE_DOCS
        if (blocks[blockIdx].docIdUpTo < target) {
            var lo = blockIdx + 1
            var hi = blocks.size - 1
            var found = blocks.size
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (blocks[mid].docIdUpTo >= target) {
                    found = mid
                    hi = mid - 1
                } else {
                    lo = mid + 1
                }
            }
            blockIdx = found
        }
        return if (blockIdx < blocks.size) blocks[blockIdx].docIdUpTo else NO_MORE_DOCS
    }

    override fun blockImpacts(): List<Impact> =
        if (blockIdx < blocks.size) blocks[blockIdx].impacts else emptyList()

    override fun cost(): Long = p.docs.size.toLong()

    override fun freq(): Int = p.freqs?.get(i) ?: 1

    override fun nextPosition(): Int = p.positions?.get(posBase + posUpto++) ?: -1

    override fun startOffset(): Int = p.startOffsets?.get(posBase + posUpto - 1) ?: -1

    override fun endOffset(): Int = p.endOffsets?.get(posBase + posUpto - 1) ?: -1

    override fun payload(): ByteArray? = p.payloads?.get(posBase + posUpto - 1)
}
