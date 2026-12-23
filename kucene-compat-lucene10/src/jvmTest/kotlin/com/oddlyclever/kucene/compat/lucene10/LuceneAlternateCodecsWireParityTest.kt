package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.SegmentInfoReader
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.BlockTermsReader
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.BlockTermsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.FixedGapTermsIndexReader
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.FixedGapTermsIndexWriter
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.VariableGapTermsIndexReader
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.VariableGapTermsIndexWriter
import com.oddlyclever.kucene.compat.lucene.codecs.blocktreeords.BlockTreeOrdsPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.blocktreeords.OrdsSegmentTermsEnum
import com.oddlyclever.kucene.compat.lucene.codecs.bloom.BloomFilteringPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.UniformSplitPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.UniformSplitTerms
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.sharedterms.STUniformSplitPostingsFormat
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton as KCompiledAutomaton
import com.oddlyclever.kucene.store.automaton.RegExp as KRegExp
import com.oddlyclever.kucene.compat.lucene.codecs.memory.DirectPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.memory.FSTPostingsFormat
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo as StoreFieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos as StoreFieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.IndexOptions as StoreIndexOptions
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentInfo as StoreSegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState as StoreSegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState as StoreSegmentWriteState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.apache.lucene.analysis.Analyzer
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.codecs.FieldsConsumer as LuceneFieldsConsumer
import org.apache.lucene.codecs.FieldsProducer as LuceneFieldsProducer
import org.apache.lucene.codecs.FilterCodec
import org.apache.lucene.codecs.PostingsFormat as LucenePostingsFormat
import org.apache.lucene.codecs.PostingsReaderBase as LucenePostingsReaderBase
import org.apache.lucene.codecs.PostingsWriterBase as LucenePostingsWriterBase
import org.apache.lucene.codecs.blockterms.BlockTermsReader as LuceneBlockTermsReader
import org.apache.lucene.codecs.blockterms.BlockTermsWriter as LuceneBlockTermsWriter
import org.apache.lucene.codecs.blockterms.FixedGapTermsIndexReader as LuceneFixedGapTermsIndexReader
import org.apache.lucene.codecs.blockterms.FixedGapTermsIndexWriter as LuceneFixedGapTermsIndexWriter
import org.apache.lucene.codecs.blockterms.VariableGapTermsIndexReader as LuceneVariableGapTermsIndexReader
import org.apache.lucene.codecs.blockterms.VariableGapTermsIndexWriter as LuceneVariableGapTermsIndexWriter
import org.apache.lucene.codecs.blocktreeords.BlockTreeOrdsPostingsFormat as LuceneBlockTreeOrdsPostingsFormat
import org.apache.lucene.codecs.bloom.BloomFilteringPostingsFormat as LuceneBloomFilteringPostingsFormat
import org.apache.lucene.codecs.uniformsplit.UniformSplitPostingsFormat as LuceneUniformSplitPostingsFormat
import org.apache.lucene.codecs.uniformsplit.sharedterms.STUniformSplitPostingsFormat as LuceneSTUniformSplitPostingsFormat
import org.apache.lucene.util.automaton.CompiledAutomaton as LuceneCompiledAutomaton
import org.apache.lucene.util.automaton.Operations as LuceneOperations
import org.apache.lucene.util.automaton.RegExp as LuceneRegExp
import org.apache.lucene.codecs.lucene104.Lucene104Codec as ApacheLucene104Codec
import org.apache.lucene.codecs.lucene104.Lucene104PostingsReader as ApacheLucene104PostingsReader
import org.apache.lucene.codecs.lucene104.Lucene104PostingsWriter as ApacheLucene104PostingsWriter
import org.apache.lucene.codecs.memory.DirectPostingsFormat as LuceneDirectPostingsFormat
import org.apache.lucene.codecs.memory.FSTPostingsFormat as LuceneFSTPostingsFormat
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DocValuesSkipIndexType
import org.apache.lucene.index.DocValuesType
import org.apache.lucene.index.FieldInfo as LuceneFieldInfo
import org.apache.lucene.index.FieldInfos as LuceneFieldInfos
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.PostingsEnum as LucenePostingsEnum
import org.apache.lucene.index.SegmentInfo as LuceneSegmentInfo
import org.apache.lucene.index.SegmentReadState as LuceneSegmentReadState
import org.apache.lucene.index.TermsEnum as LuceneTermsEnum
import org.apache.lucene.index.VectorEncoding
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.Directory as LuceneDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.IOUtils
import org.apache.lucene.util.Version

class LuceneAlternateCodecsWireParityTest {

    private data class SpecToken(
        val text: String,
        val posInc: Int,
        val startOffset: Int,
        val endOffset: Int,
        val payload: ByteArray?,
    )

    private data class PostingDocSpec(
        val docId: Int,
        val freq: Int,
        val positions: IntArray,
        val startOffsets: IntArray,
        val endOffsets: IntArray,
        val payloads: List<ByteArray?>,
    )

    private data class TermSpec(
        val term: String,
        val docs: List<PostingDocSpec>,
    )

    private data class FieldSpec(
        val name: String,
        val number: Int,
        val options: StoreIndexOptions,
        val storePayloads: Boolean,
        val omitNorms: Boolean,
        val terms: List<TermSpec>,
    )

    private fun ensureRegistered() {
        Lucene104PostingsCodec.register()
    }

    private fun luceneToKucene(src: LuceneDirectory): ByteArrayDirectory {
        val dst = ByteArrayDirectory()
        for (name in src.listAll()) {
            if (name == "write.lock") continue
            val bytes = src.openInput(name, IOContext.READONCE).use { inp ->
                ByteArray(inp.length().toInt()).also { inp.readBytes(it, 0, it.size) }
            }
            dst.createOutput(name).use { it.writeBytes(bytes) }
        }
        return dst
    }

    private fun kuceneToLucene(src: ByteArrayDirectory): ByteBuffersDirectory {
        val dst = ByteBuffersDirectory()
        for (name in src.listAll()) {
            val bytes = src.toByteArray(name)
            dst.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return dst
    }

    private fun buildRichTokenDataset(numDocs: Int = 8, numTerms: Int = 48): Pair<List<FieldSpec>, Map<Int, Map<String, List<SpecToken>>>> {
        val tokensPerDoc = LinkedHashMap<Int, MutableMap<String, MutableList<SpecToken>>>()
        val perFieldTermDocs = LinkedHashMap<String, MutableMap<String, MutableMap<Int, MutableList<Triple<Int, Pair<Int, Int>, ByteArray?>>>>>()

        fun record(field: String, doc: Int, term: String, pos: Int, startOff: Int, endOff: Int, payload: ByteArray?) {
            tokensPerDoc
                .getOrPut(doc) { LinkedHashMap() }
                .getOrPut(field) { ArrayList() }
                .add(SpecToken(term, 1, startOff, endOff, payload))
            perFieldTermDocs
                .getOrPut(field) { LinkedHashMap() }
                .getOrPut(term) { LinkedHashMap() }
                .getOrPut(doc) { ArrayList() }
                .add(Triple(pos, startOff to endOff, payload))
        }

        for (tIdx in 0 until numTerms) {
            val suffix = tIdx.toString().padStart(3, '0')
            val termDocs = "id_$suffix"
            val termDf = "df_$suffix"
            val termPos = "pos_$suffix"
            val termRich = if (tIdx % 2 == 0) "alpha_common_$suffix" else "beta_rare_$suffix"

            // Every term appears in 1..(1 + tIdx % 3) docs to exercise singleton & multi-doc paths.
            val count = 1 + (tIdx % 3)
            for (c in 0 until count) {
                val doc = (tIdx + c * 2) % numDocs
                val freq = 1 + ((tIdx + c) % 3)
                record("id", doc, termDocs, 0, 0, 0, null)
                for (occ in 0 until freq) {
                    val pos = tIdx * 10 + occ * 2
                    record("df", doc, termDf, pos, 0, 0, null)
                    record("pos", doc, termPos, pos, 0, 0, null)
                    val sOff = tIdx * 100 + occ * 25
                    val eOff = sOff + termRich.length
                    val payload = if ((tIdx + occ) % 2 == 0) byteArrayOf(tIdx.toByte(), occ.toByte(), 0x5A) else null
                    record("rich", doc, termRich, pos, sOff, eOff, payload)
                }
            }
        }

        fun specFor(name: String, number: Int, options: StoreIndexOptions, storePayloads: Boolean, omitNorms: Boolean): FieldSpec {
            val map = perFieldTermDocs.getValue(name)
            val terms = map.keys.sorted().map { term ->
                val docMap = map.getValue(term)
                val docSpecs = docMap.keys.sorted().map { doc ->
                    val occs = docMap.getValue(doc)
                    PostingDocSpec(
                        docId = doc,
                        freq = occs.size,
                        positions = occs.map { it.first }.toIntArray(),
                        startOffsets = occs.map { it.second.first }.toIntArray(),
                        endOffsets = occs.map { it.second.second }.toIntArray(),
                        payloads = occs.map { it.third },
                    )
                }
                TermSpec(term, docSpecs)
            }
            return FieldSpec(name, number, options, storePayloads, omitNorms, terms)
        }

        val fieldSpecs = listOf(
            specFor("df", 0, StoreIndexOptions.DOCS_AND_FREQS, storePayloads = false, omitNorms = false),
            specFor("id", 1, StoreIndexOptions.DOCS, storePayloads = false, omitNorms = true),
            specFor("pos", 2, StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS, storePayloads = false, omitNorms = false),
            specFor("rich", 3, StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS, storePayloads = true, omitNorms = false),
        )
        return fieldSpecs to tokensPerDoc
    }

    private fun buildMultiBlockDataset(seed: Long = 0x1060_255L): Pair<List<FieldSpec>, Int> {
        val numDocs = 320
        val rng = Random(seed)
        val perFieldTermDocs = LinkedHashMap<String, MutableMap<String, MutableMap<Int, MutableList<Triple<Int, Pair<Int, Int>, ByteArray?>>>>>()
        val docFieldPos = HashMap<Pair<Int, String>, Int>()
        val docFieldOff = HashMap<Pair<Int, String>, Int>()

        fun pickSortedDocs(count: Int): IntArray {
            val all = IntArray(numDocs) { it }
            for (i in 0 until count) {
                val j = i + rng.nextInt(numDocs - i)
                val tmp = all[i]
                all[i] = all[j]
                all[j] = tmp
            }
            return all.copyOf(count).also { it.sort() }
        }

        fun addTermPostings(field: String, term: String, docFreq: Int, freqForDoc: (Int) -> Int, includePayload: Boolean) {
            val docMap = perFieldTermDocs.getOrPut(field) { LinkedHashMap() }.getOrPut(term) { LinkedHashMap() }
            val docs = pickSortedDocs(docFreq)
            for (dIdx in docs.indices) {
                val doc = docs[dIdx]
                val freq = freqForDoc(dIdx)
                val occs = docMap.getOrPut(doc) { ArrayList(freq) }
                for (occ in 0 until freq) {
                    val key = doc to field
                    val pos = docFieldPos.getOrElse(key) { 0 }
                    docFieldPos[key] = pos + 1 + rng.nextInt(3)
                    val sOff = docFieldOff.getOrElse(key) { 0 }
                    val eOff = sOff + term.length
                    docFieldOff[key] = eOff + 1 + rng.nextInt(4)
                    val payload = if (includePayload && (dIdx + occ) % 3 == 0) {
                        byteArrayOf((dIdx and 0xFF).toByte(), (occ and 0xFF).toByte(), 0x5A)
                    } else {
                        null
                    }
                    occs.add(Triple(pos, sOff to eOff, payload))
                }
            }
        }

        // df: 2,100 bulk terms + 6 heavy-DF terms (>128 docs) + 4 heavy-freq terms (>128 in-doc freq)
        for (i in 0 until 2100) {
            val pfx = (i % 64).toString().padStart(2, '0')
            val term = "pfx_${pfx}_df_${i.toString().padStart(4, '0')}"
            addTermPostings("df", term, docFreq = 1 + rng.nextInt(8), freqForDoc = { 1 + rng.nextInt(4) }, includePayload = false)
        }
        for (i in 0 until 6) {
            val term = "heavy_df_${i.toString().padStart(2, '0')}"
            addTermPostings("df", term, docFreq = 145 + rng.nextInt(136), freqForDoc = { 1 + rng.nextInt(4) }, includePayload = false)
        }
        for (i in 0 until 4) {
            val term = "heavy_freq_df_${i.toString().padStart(2, '0')}"
            val df = if (i < 2) 150 else 12 + i * 3
            addTermPostings(
                field = "df",
                term = term,
                docFreq = df,
                freqForDoc = { dIdx -> if (dIdx < 2) 135 + rng.nextInt(31) else 1 + rng.nextInt(3) },
                includePayload = false,
            )
        }

        // id (DOCS only): 2,100 bulk terms + 6 heavy-DF terms (>128 docs)
        for (i in 0 until 2100) {
            val pfx = (i % 64).toString().padStart(2, '0')
            val term = "pfx_${pfx}_id_${i.toString().padStart(4, '0')}"
            addTermPostings("id", term, docFreq = 1 + rng.nextInt(8), freqForDoc = { 1 }, includePayload = false)
        }
        for (i in 0 until 6) {
            val term = "heavy_id_${i.toString().padStart(2, '0')}"
            addTermPostings("id", term, docFreq = 145 + rng.nextInt(136), freqForDoc = { 1 }, includePayload = false)
        }

        // pos: 350 bulk terms + 4 heavy-DF terms + 3 heavy-freq terms
        for (i in 0 until 350) {
            val pfx = (i % 32).toString().padStart(2, '0')
            val term = "pfx_${pfx}_pos_${i.toString().padStart(4, '0')}"
            addTermPostings("pos", term, docFreq = 1 + rng.nextInt(6), freqForDoc = { 1 + rng.nextInt(4) }, includePayload = false)
        }
        for (i in 0 until 4) {
            val term = "heavy_pos_${i.toString().padStart(2, '0')}"
            addTermPostings("pos", term, docFreq = 140 + rng.nextInt(81), freqForDoc = { 1 + rng.nextInt(3) }, includePayload = false)
        }
        for (i in 0 until 3) {
            val term = "heavy_freq_pos_${i.toString().padStart(2, '0')}"
            val df = if (i == 0) 140 else 8 + i * 2
            addTermPostings(
                field = "pos",
                term = term,
                docFreq = df,
                freqForDoc = { dIdx -> if (dIdx < 2) 135 + rng.nextInt(26) else 1 + rng.nextInt(2) },
                includePayload = false,
            )
        }

        // rich (positions + offsets + payloads): 180 bulk terms + 3 heavy-DF terms + 2 heavy-freq terms
        for (i in 0 until 180) {
            val pfx = (i % 16).toString().padStart(2, '0')
            val term = "pfx_${pfx}_rich_${i.toString().padStart(4, '0')}"
            addTermPostings("rich", term, docFreq = 1 + rng.nextInt(5), freqForDoc = { 1 + rng.nextInt(3) }, includePayload = true)
        }
        for (i in 0 until 3) {
            val term = "heavy_rich_${i.toString().padStart(2, '0')}"
            addTermPostings("rich", term, docFreq = 135 + rng.nextInt(46), freqForDoc = { 1 + rng.nextInt(2) }, includePayload = true)
        }
        for (i in 0 until 2) {
            val term = "heavy_freq_rich_${i.toString().padStart(2, '0')}"
            val df = if (i == 0) 135 else 6
            addTermPostings(
                field = "rich",
                term = term,
                docFreq = df,
                freqForDoc = { dIdx -> if (dIdx < 2) 135 + rng.nextInt(16) else 1 + rng.nextInt(2) },
                includePayload = true,
            )
        }

        fun specFor(name: String, number: Int, options: StoreIndexOptions, storePayloads: Boolean, omitNorms: Boolean): FieldSpec {
            val map = perFieldTermDocs.getValue(name)
            val terms = map.keys.sorted().map { term ->
                val docMap = map.getValue(term)
                val docSpecs = docMap.keys.sorted().map { doc ->
                    val occs = docMap.getValue(doc)
                    PostingDocSpec(
                        docId = doc,
                        freq = occs.size,
                        positions = occs.map { it.first }.toIntArray(),
                        startOffsets = occs.map { it.second.first }.toIntArray(),
                        endOffsets = occs.map { it.second.second }.toIntArray(),
                        payloads = occs.map { it.third },
                    )
                }
                TermSpec(term, docSpecs)
            }
            return FieldSpec(name, number, options, storePayloads, omitNorms, terms)
        }

        val specs = listOf(
            specFor("df", 0, StoreIndexOptions.DOCS_AND_FREQS, storePayloads = false, omitNorms = false),
            specFor("id", 1, StoreIndexOptions.DOCS, storePayloads = false, omitNorms = true),
            specFor("pos", 2, StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS, storePayloads = false, omitNorms = false),
            specFor("rich", 3, StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS, storePayloads = true, omitNorms = false),
        )
        check(numDocs >= 300)
        check(specs.sumOf { it.terms.size } >= 2500)
        check(specs.first { it.name == "df" }.terms.size >= 2000)
        for (fs in specs) {
            check(fs.terms.any { it.docs.size > 128 }) { "Missing >128 docFreq term in ${fs.name}" }
            if (fs.options.hasFreqs) {
                check(fs.terms.any { ts -> ts.docs.any { it.freq > 128 } }) { "Missing >128 freq term in ${fs.name}" }
            }
        }
        return specs to numDocs
    }

    private fun toKuceneFields(fieldSpecs: List<FieldSpec>, numDocs: Int): Pair<StoreFieldInfos, Fields> {
        val infos = StoreFieldInfos(
            fieldSpecs.map { fs ->
                StoreFieldInfo(
                    name = fs.name,
                    number = fs.number,
                    indexOptions = fs.options,
                    omitNorms = fs.omitNorms,
                    storePayloads = fs.storePayloads,
                )
            },
        )
        val byName = fieldSpecs.associateBy { it.name }
        val fields = object : Fields() {
            override fun iterator(): Iterator<String> = byName.keys.sorted().iterator()
            override fun size(): Int = byName.size
            override fun terms(field: String): Terms? {
                val fs = byName[field] ?: return null
                val termsList = fs.terms
                val hasFreqs = fs.options.hasFreqs
                val hasPos = fs.options.hasPositions
                val hasOff = fs.options.hasOffsets
                val hasPay = fs.storePayloads
                val docsWithField = termsList.flatMap { t -> t.docs.map { it.docId } }.distinct().size
                val sumTtf = if (hasFreqs) {
                    termsList.sumOf { t -> t.docs.sumOf { it.freq.toLong() } }
                } else {
                    termsList.sumOf { it.docs.size.toLong() }
                }
                return object : Terms() {
                    override fun size(): Long = termsList.size.toLong()
                    override fun docCount(): Int = docsWithField
                    override fun sumTotalTermFreq(): Long = sumTtf
                    override fun hasFreqs(): Boolean = hasFreqs
                    override fun hasPositions(): Boolean = hasPos
                    override fun hasOffsets(): Boolean = hasOff
                    override fun hasPayloads(): Boolean = hasPay
                    override fun iterator(): TermsEnum = object : TermsEnum() {
                        private var idx = -1
                        override fun next(): String? {
                            idx++
                            return if (idx in termsList.indices) termsList[idx].term else null
                        }

                        override fun seekCeil(term: String): SeekStatus {
                            var lo = 0
                            var hi = termsList.size - 1
                            while (lo <= hi) {
                                val mid = (lo + hi) ushr 1
                                val c = termsList[mid].term.compareTo(term)
                                when {
                                    c < 0 -> lo = mid + 1
                                    c > 0 -> hi = mid - 1
                                    else -> {
                                        idx = mid
                                        return SeekStatus.FOUND
                                    }
                                }
                            }
                            idx = lo
                            return if (lo >= termsList.size) SeekStatus.END else SeekStatus.NOT_FOUND
                        }

                        override fun term(): String = termsList[idx].term
                        override fun docFreq(): Int = termsList[idx].docs.size
                        override fun totalTermFreq(): Long =
                            if (hasFreqs) termsList[idx].docs.sumOf { it.freq.toLong() } else termsList[idx].docs.size.toLong()

                        override fun postings(flags: Int): PostingsEnum {
                            val docs = termsList[idx].docs
                            return object : PostingsEnum() {
                                private var dIdx = -1
                                private var pIdx = -1
                                override fun docID(): Int = when {
                                    dIdx < 0 -> -1
                                    dIdx >= docs.size -> NO_MORE_DOCS
                                    else -> docs[dIdx].docId
                                }

                                override fun nextDoc(): Int {
                                    dIdx++
                                    pIdx = -1
                                    return docID()
                                }

                                override fun advance(target: Int): Int = slowAdvance(target)
                                override fun cost(): Long = docs.size.toLong()
                                override fun freq(): Int = if (hasFreqs) docs[dIdx].freq else 1
                                override fun nextPosition(): Int {
                                    if (!hasPos) return -1
                                    pIdx++
                                    return docs[dIdx].positions[pIdx]
                                }

                                override fun startOffset(): Int =
                                    if (hasOff) docs[dIdx].startOffsets[pIdx] else -1

                                override fun endOffset(): Int =
                                    if (hasOff) docs[dIdx].endOffsets[pIdx] else -1

                                override fun payload(): ByteArray? =
                                    if (hasPay) docs[dIdx].payloads[pIdx]?.copyOf() else null
                            }
                        }
                    }
                }
            }
        }
        check(numDocs > 0)
        return infos to fields
    }

    private fun indexWithLucene(
        postingsFormat: LucenePostingsFormat,
        fieldSpecs: List<FieldSpec>,
        numDocs: Int,
    ): ByteBuffersDirectory {
        val dir = ByteBuffersDirectory()
        val codec = object : FilterCodec("WireParityCodec", ApacheLucene104Codec()) {
            override fun postingsFormat(): LucenePostingsFormat = postingsFormat
        }
        val specByName = fieldSpecs.associateBy { it.name }
        val customAnalyzer = object : Analyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                error("Uses TokenStream directly")
            }
        }
        val iwc = IndexWriterConfig(StandardAnalyzer())
            .setCodec(codec)
            .setUseCompoundFile(false)
        IndexWriter(dir, iwc).use { iw ->
            val fieldsByDoc = LinkedHashMap<Int, ArrayList<Pair<FieldSpec, PostingDocSpec>>>()
            // Build per-doc sorted occurrences directly from TermSpecs
            val docTermOccs = HashMap<Pair<Int, String>, MutableList<SpecToken>>()
            for (fs in fieldSpecs) {
                for (ts in fs.terms) {
                    for (ds in ts.docs) {
                        val list = docTermOccs.getOrPut(ds.docId to fs.name) { ArrayList() }
                        if (fs.options.hasPositions) {
                            for (i in 0 until ds.freq) {
                                list.add(
                                    SpecToken(
                                        text = ts.term,
                                        posInc = ds.positions[i], // absolute position encoded below
                                        startOffset = ds.startOffsets[i],
                                        endOffset = ds.endOffsets[i],
                                        payload = ds.payloads[i],
                                    ),
                                )
                            }
                        } else {
                            repeat(ds.freq) {
                                list.add(SpecToken(ts.term, list.size, 0, 0, null))
                            }
                        }
                    }
                }
            }
            for (docId in 0 until numDocs) {
                val doc = LuceneDocument()
                for (fs in fieldSpecs) {
                    val rawOccs = docTermOccs[docId to fs.name].orEmpty()
                    if (rawOccs.isEmpty()) continue
                    if (fs.options == StoreIndexOptions.DOCS && fs.omitNorms) {
                        for (tok in rawOccs) {
                            doc.add(StringField(fs.name, tok.text, LuceneField.Store.NO))
                        }
                    } else {
                        val sortedOccs = rawOccs.sortedBy { it.posInc }
                        val ft = FieldType().apply {
                            setIndexOptions(fs.options.toLucene())
                            setOmitNorms(fs.omitNorms)
                            setStored(false)
                            freeze()
                        }
                        val stream = object : TokenStream() {
                            private val termAttr = addAttribute(CharTermAttribute::class.java)
                            private val posAttr = addAttribute(PositionIncrementAttribute::class.java)
                            private val offAttr = addAttribute(OffsetAttribute::class.java)
                            private val payAttr = addAttribute(PayloadAttribute::class.java)
                            private var idx = 0
                            private var prevPos = -1

                            override fun reset() {
                                super.reset()
                                idx = 0
                                prevPos = -1
                            }

                            override fun incrementToken(): Boolean {
                                if (idx >= sortedOccs.size) return false
                                clearAttributes()
                                val occ = sortedOccs[idx++]
                                termAttr.append(occ.text)
                                val inc = if (fs.options.hasPositions) occ.posInc - prevPos else 1
                                prevPos = occ.posInc
                                posAttr.positionIncrement = inc
                                if (fs.options.hasOffsets) {
                                    offAttr.setOffset(occ.startOffset, occ.endOffset)
                                }
                                payAttr.payload = occ.payload?.let { LuceneBytesRef(it) }
                                return true
                            }
                        }
                        doc.add(LuceneField(fs.name, stream, ft))
                    }
                }
                iw.addDocument(doc)
            }
            iw.forceMerge(1)
            iw.commit()
        }
        customAnalyzer.close()
        assertNotNull(specByName)
        return dir
    }

    private fun verifyKuceneReadsMatchLucene(
        lDir: LuceneDirectory,
        lucenePostingsFormat: LucenePostingsFormat,
        segmentSuffixOverride: String? = null,
        withBothProducers: ((LuceneFieldsProducer, FieldsProducer) -> Unit)? = null,
        openKuceneProducer: (ByteArrayDirectory, StoreSegmentReadState) -> FieldsProducer,
    ) {
        val kDir = luceneToKucene(lDir)
        val segReader = SegmentInfoReader { dir, _, segName, segId ->
            Lucene99SegmentInfoFormat.read(dir, segName, segId)
        }
        val kSegment = SegmentInfos.readLatestCommit(kDir, segReader).segments.single().info
        val apacheInfos = Lucene94FieldInfosFormat.read(kDir, kSegment)
        val storeInfos = StoreFieldInfos(
            apacheInfos.map { fi ->
                StoreFieldInfo(
                    name = fi.name,
                    number = fi.number,
                    indexOptions = when (fi.indexOptions) {
                        com.oddlyclever.kucene.compat.lucene.IndexOptions.None -> StoreIndexOptions.NONE
                        com.oddlyclever.kucene.compat.lucene.IndexOptions.Docs -> StoreIndexOptions.DOCS
                        com.oddlyclever.kucene.compat.lucene.IndexOptions.DocsAndFreqs,
                        com.oddlyclever.kucene.compat.lucene.IndexOptions.DocsAndCustomFreqs,
                        -> StoreIndexOptions.DOCS_AND_FREQS
                        com.oddlyclever.kucene.compat.lucene.IndexOptions.DocsAndFreqsAndPositions ->
                            StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS
                        com.oddlyclever.kucene.compat.lucene.IndexOptions.DocsAndFreqsAndPositionsAndOffsets ->
                            StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
                    },
                    storeTermVector = fi.storeTermVectors,
                    omitNorms = fi.omitNorms,
                    storePayloads = fi.storePayloads,
                    attributes = fi.attributes,
                )
            },
        )
        val storeSegment = StoreSegmentInfo(
            name = kSegment.name,
            id = kSegment.id,
            maxDoc = kSegment.maxDoc,
            codecName = kSegment.codecName,
            files = kSegment.files,
            diagnostics = kSegment.diagnostics,
            attributes = kSegment.attributes,
        )
        val firstFi = storeInfos.first { it.indexOptions != StoreIndexOptions.NONE }
        val suffix = segmentSuffixOverride ?: run {
            val fmt = firstFi.attributes["PerFieldPostingsFormat.format"]
            val sfx = firstFi.attributes["PerFieldPostingsFormat.suffix"] ?: "0"
            if (fmt != null) "${fmt}_$sfx" else ""
        }
        val kReadState = StoreSegmentReadState(kDir, storeSegment, storeInfos, segmentSuffix = suffix)
        val lSi = LuceneSegmentInfo(
            lDir,
            Version.LATEST,
            Version.LATEST,
            kSegment.name,
            kSegment.maxDoc,
            false,
            false,
            ApacheLucene104Codec(),
            kSegment.diagnostics,
            kSegment.id,
            kSegment.attributes,
            null,
        )
        val lFieldInfos = LuceneFieldInfos(
            storeInfos.map { fi ->
                LuceneFieldInfo(
                    fi.name,
                    fi.number,
                    false,
                    fi.omitNorms,
                    fi.storePayloads,
                    fi.indexOptions.toLucene(),
                    DocValuesType.NONE,
                    DocValuesSkipIndexType.NONE,
                    -1L,
                    fi.attributes,
                    0,
                    0,
                    0,
                    0,
                    VectorEncoding.FLOAT32,
                    VectorSimilarityFunction.EUCLIDEAN,
                    false,
                    false,
                )
            }.toTypedArray(),
        )
        val lReadState = LuceneSegmentReadState(lDir, lSi, lFieldInfos, IOContext.READONCE, suffix)

        lucenePostingsFormat.fieldsProducer(lReadState).use { lProducer ->
            lProducer.checkIntegrity()
            openKuceneProducer(kDir, kReadState).use { kProducer ->
                kProducer.checkIntegrity()
                withBothProducers?.invoke(lProducer, kProducer)

                for (fi in storeInfos) {
                    if (fi.indexOptions == StoreIndexOptions.NONE) continue
                    val lTerms = assertNotNull(lProducer.terms(fi.name), "Missing Lucene field ${fi.name}")
                    val kTerms = assertNotNull(kProducer.terms(fi.name), "Missing Kucene field ${fi.name}")
                    assertEquals(lTerms.size(), kTerms.size(), "Term count mismatch on ${fi.name}")
                    assertEquals(lTerms.docCount, kTerms.docCount(), "Doc count mismatch on ${fi.name}")
                    assertEquals(lTerms.hasFreqs(), kTerms.hasFreqs())
                    assertEquals(lTerms.hasPositions(), kTerms.hasPositions())
                    assertEquals(lTerms.hasOffsets(), kTerms.hasOffsets())
                    assertEquals(lTerms.hasPayloads(), kTerms.hasPayloads())

                    val lTe = lTerms.iterator()
                    val kTe = kTerms.iterator()
                    val allTerms = ArrayList<String>()
                    var heavyDfTerm: String? = null
                    while (true) {
                        val lt = lTe.next()
                        val kt = kTe.next()
                        if (lt == null) {
                            assertEquals(null, kt, "Extra Kucene term $kt on ${fi.name}")
                            break
                        }
                        val ltStr = lt.utf8ToString()
                        assertEquals(ltStr, kt, "Term sequence mismatch on ${fi.name}")
                        allTerms.add(ltStr)

                        val lDf = lTe.docFreq()
                        assertEquals(lDf, kTe.docFreq(), "docFreq mismatch for ${fi.name}:$ltStr")
                        if (heavyDfTerm == null && lDf > 128) heavyDfTerm = ltStr
                        if (fi.indexOptions.hasFreqs) {
                            assertEquals(lTe.totalTermFreq(), kTe.totalTermFreq(), "ttf mismatch for ${fi.name}:$ltStr")
                        }
                        assertPostingsEqual(fi, lTe, kTe)
                    }

                    // Verify seekExact / seekCeil parity across boundary and interior positions
                    val kSeek = kTerms.iterator()
                    val lSeek = lTerms.iterator()
                    val probeIndices = listOf(0, allTerms.size / 4, allTerms.size / 2, (3 * allTerms.size) / 4, allTerms.size - 1).distinct()
                    for (pIdx in probeIndices) {
                        val probeTerm = allTerms[pIdx]
                        assertTrue(kSeek.seekExact(probeTerm))
                        assertEquals(probeTerm, kSeek.term())
                        assertTrue(lSeek.seekExact(LuceneBytesRef(probeTerm)))
                        assertPostingsEqual(fi, lSeek, kSeek)

                        assertFalse(kSeek.seekExact("${probeTerm}_missing"))
                        val expectedCeil = if (pIdx == allTerms.size - 1) SeekStatus.END else SeekStatus.NOT_FOUND
                        assertEquals(expectedCeil, kSeek.seekCeil("${probeTerm}!"))
                    }
                    assertEquals(SeekStatus.NOT_FOUND, kSeek.seekCeil("000_before"))
                    assertEquals(allTerms[0], kSeek.term())
                    assertEquals(SeekStatus.END, kSeek.seekCeil("zzzzzzzzzz_end"))

                    // Verify skip data (advance) parity on a >128 docFreq term when present
                    if (heavyDfTerm != null) {
                        assertTrue(lSeek.seekExact(LuceneBytesRef(heavyDfTerm)))
                        assertTrue(kSeek.seekExact(heavyDfTerm))
                        val targets = intArrayOf(10, 64, 130, 200, 260, kSegment.maxDoc - 1)
                        val lAdv = lSeek.postings(null, luceneFlags(fi.indexOptions))
                        val kAdv = kSeek.postings(kFlags(fi.indexOptions))
                        for (target in targets) {
                            if (target >= kSegment.maxDoc) continue
                            val lDoc = lAdv.advance(target)
                            val kDoc = kAdv.advance(target)
                            assertEquals(lDoc, kDoc, "advance($target) mismatch for ${fi.name}:$heavyDfTerm")
                            if (lDoc == LucenePostingsEnum.NO_MORE_DOCS) break
                            if (fi.indexOptions.hasFreqs) {
                                assertEquals(lAdv.freq(), kAdv.freq(), "advance($target) freq mismatch for ${fi.name}:$heavyDfTerm")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun verifyKuceneWritesLuceneReads(
        fieldSpecs: List<FieldSpec>,
        numDocs: Int,
        suffix: String,
        openKuceneConsumer: (ByteArrayDirectory, StoreSegmentWriteState) -> FieldsConsumer,
        openLuceneProducer: (LuceneSegmentReadState) -> LuceneFieldsProducer,
    ) {
        val segName = "_kw0"
        val segId = ByteArray(16) { (it + 33).toByte() }
        val (storeInfos, kFields) = toKuceneFields(fieldSpecs, numDocs)
        val kDir = ByteArrayDirectory()
        val storeSi = StoreSegmentInfo(segName, segId, numDocs, "Lucene104")
        val kWriteState = StoreSegmentWriteState(InfoStream.NO_OUTPUT, kDir, storeSi, storeInfos, segmentSuffix = suffix)
        openKuceneConsumer(kDir, kWriteState).use { consumer ->
            consumer.write(kFields, null)
        }

        val lDir = kuceneToLucene(kDir)
        val lSi = LuceneSegmentInfo(
            lDir,
            Version.LATEST,
            Version.LATEST,
            segName,
            numDocs,
            false,
            false,
            ApacheLucene104Codec(),
            emptyMap(),
            segId,
            emptyMap(),
            null,
        )
        val lFieldInfos = LuceneFieldInfos(
            fieldSpecs.map { fs ->
                LuceneFieldInfo(
                    fs.name,
                    fs.number,
                    false,
                    fs.omitNorms,
                    fs.storePayloads,
                    fs.options.toLucene(),
                    DocValuesType.NONE,
                    DocValuesSkipIndexType.NONE,
                    -1L,
                    emptyMap(),
                    0,
                    0,
                    0,
                    0,
                    VectorEncoding.FLOAT32,
                    VectorSimilarityFunction.EUCLIDEAN,
                    false,
                    false,
                )
            }.toTypedArray(),
        )
        val lReadState = LuceneSegmentReadState(lDir, lSi, lFieldInfos, IOContext.READONCE, suffix)
        openLuceneProducer(lReadState).use { lProducer ->
            lProducer.checkIntegrity()

            for (fs in fieldSpecs) {
                val lTerms = assertNotNull(lProducer.terms(fs.name), "Lucene missing field ${fs.name}")
                assertEquals(fs.terms.size.toLong(), lTerms.size(), "Term count mismatch for ${fs.name}")
                val lTe = lTerms.iterator()
                for (expectedTerm in fs.terms) {
                    val lt = assertNotNull(lTe.next(), "Missing term ${expectedTerm.term}")
                    assertEquals(expectedTerm.term, lt.utf8ToString())
                    assertEquals(expectedTerm.docs.size, lTe.docFreq())
                    val lPe = lTe.postings(null, luceneFlags(fs.options))
                    for (expectedDoc in expectedTerm.docs) {
                        assertEquals(expectedDoc.docId, lPe.nextDoc())
                        if (fs.options.hasFreqs) {
                            assertEquals(expectedDoc.freq, lPe.freq())
                        }
                        if (fs.options.hasPositions) {
                            for (i in 0 until expectedDoc.freq) {
                                assertEquals(expectedDoc.positions[i], lPe.nextPosition())
                                if (fs.options.hasOffsets) {
                                    assertEquals(expectedDoc.startOffsets[i], lPe.startOffset())
                                    assertEquals(expectedDoc.endOffsets[i], lPe.endOffset())
                                }
                                if (fs.storePayloads) {
                                    val lp = lPe.payload
                                    val lpBytes = lp?.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) }
                                    assertContentEquals(expectedDoc.payloads[i], lpBytes)
                                }
                            }
                        }
                    }
                    assertEquals(LucenePostingsEnum.NO_MORE_DOCS, lPe.nextDoc())
                }
                assertEquals(null, lTe.next())

                // Exercise Lucene seekExact & seekCeil against Kucene-written files
                val lSeek = lTerms.iterator()
                val probe = fs.terms[fs.terms.size / 2].term
                assertTrue(lSeek.seekExact(LuceneBytesRef(probe)))
                assertFalse(lSeek.seekExact(LuceneBytesRef("${probe}_absent")))
                assertEquals(LuceneTermsEnum.SeekStatus.NOT_FOUND, lSeek.seekCeil(LuceneBytesRef("${probe}!")))

                // Exercise Lucene skip reader (advance) against Kucene-written >128 docFreq term
                val heavyTerm = fs.terms.firstOrNull { it.docs.size > 128 }
                if (heavyTerm != null) {
                    assertTrue(lSeek.seekExact(LuceneBytesRef(heavyTerm.term)))
                    val lAdv = lSeek.postings(null, luceneFlags(fs.options))
                    for (target in intArrayOf(10, 64, 130, 200, 260, numDocs - 1)) {
                        if (target >= numDocs) continue
                        val expectedDoc = heavyTerm.docs.firstOrNull { it.docId >= target }
                        val actualDoc = lAdv.advance(target)
                        if (expectedDoc == null) {
                            assertEquals(LucenePostingsEnum.NO_MORE_DOCS, actualDoc)
                            break
                        } else {
                            assertEquals(expectedDoc.docId, actualDoc)
                            if (fs.options.hasFreqs) {
                                assertEquals(expectedDoc.freq, lAdv.freq())
                            }
                        }
                    }
                }
            }
        }
        lDir.close()
    }

    private fun assertPostingsEqual(
        fi: StoreFieldInfo,
        lTe: LuceneTermsEnum,
        kTe: TermsEnum,
    ) {
        val lPe = lTe.postings(null, luceneFlags(fi.indexOptions))
        val kPe = kTe.postings(kFlags(fi.indexOptions))
        while (true) {
            val lDoc = lPe.nextDoc()
            val kDoc = kPe.nextDoc()
            assertEquals(lDoc, kDoc, "docID mismatch on ${fi.name}:${kTe.term()}")
            if (lDoc == LucenePostingsEnum.NO_MORE_DOCS) break
            if (fi.indexOptions.hasFreqs) {
                val lf = lPe.freq()
                val kf = kPe.freq()
                assertEquals(lf, kf, "freq mismatch on ${fi.name}:${kTe.term()} doc=$lDoc")
                if (fi.indexOptions.hasPositions) {
                    repeat(lf) {
                        assertEquals(lPe.nextPosition(), kPe.nextPosition(), "pos mismatch on ${fi.name}:${kTe.term()} doc=$lDoc")
                        if (fi.indexOptions.hasOffsets) {
                            assertEquals(lPe.startOffset(), kPe.startOffset())
                            assertEquals(lPe.endOffset(), kPe.endOffset())
                        }
                        if (fi.storePayloads) {
                            val lp = lPe.payload?.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) }
                            val kp = kPe.payload()
                            assertContentEquals(lp, kp, "payload mismatch on ${fi.name}:${kTe.term()} doc=$lDoc")
                        }
                    }
                }
            }
        }
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, kPe.docID())
    }

    private fun luceneFlags(opt: StoreIndexOptions): Int = when (opt) {
        StoreIndexOptions.NONE, StoreIndexOptions.DOCS -> LucenePostingsEnum.NONE.toInt()
        StoreIndexOptions.DOCS_AND_FREQS -> LucenePostingsEnum.FREQS.toInt()
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS -> LucenePostingsEnum.POSITIONS.toInt()
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS -> LucenePostingsEnum.ALL.toInt()
    }

    private fun kFlags(opt: StoreIndexOptions): Int = when (opt) {
        StoreIndexOptions.NONE, StoreIndexOptions.DOCS -> PostingsEnum.NONE
        StoreIndexOptions.DOCS_AND_FREQS -> PostingsEnum.FREQS
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS -> PostingsEnum.POSITIONS
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS -> PostingsEnum.ALL
    }

    private val StoreIndexOptions.hasFreqs: Boolean
        get() = this != StoreIndexOptions.NONE && this != StoreIndexOptions.DOCS

    private val StoreIndexOptions.hasPositions: Boolean
        get() = this == StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS ||
            this == StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

    private val StoreIndexOptions.hasOffsets: Boolean
        get() = this == StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

    private fun StoreIndexOptions.toLucene(): LuceneIndexOptions = when (this) {
        StoreIndexOptions.NONE -> LuceneIndexOptions.NONE
        StoreIndexOptions.DOCS -> LuceneIndexOptions.DOCS
        StoreIndexOptions.DOCS_AND_FREQS -> LuceneIndexOptions.DOCS_AND_FREQS
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS -> LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS -> LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
    }

    @Test
    fun bloomFilteringPostingsFormatTwoWayWireParity() {
        ensureRegistered()
        val (fieldSpecs, _) = buildRichTokenDataset()
        val (multiSpecs, multiDocs) = buildMultiBlockDataset()
        for ((specs, docs) in listOf(fieldSpecs to 8, multiSpecs to multiDocs)) {
            val lBloom = LuceneBloomFilteringPostingsFormat(LucenePostingsFormat.forName("Lucene104"))
            val lDir = indexWithLucene(lBloom, specs, numDocs = docs)
            verifyKuceneReadsMatchLucene(lDir, lBloom) { _, state ->
                BloomFilteringPostingsFormat().fieldsProducer(state)
            }
            lDir.close()

            verifyKuceneWritesLuceneReads(
                fieldSpecs = specs,
                numDocs = docs,
                suffix = "BloomFilter_0",
                openKuceneConsumer = { _, state ->
                    BloomFilteringPostingsFormat(Lucene104PostingsCodec.format).fieldsConsumer(state)
                },
                openLuceneProducer = { state ->
                    LuceneBloomFilteringPostingsFormat().fieldsProducer(state)
                },
            )
        }
    }

    @Test
    fun directPostingsFormatTwoWayWireParity() {
        ensureRegistered()
        val (fieldSpecs, _) = buildRichTokenDataset()
        val (multiSpecs, multiDocs) = buildMultiBlockDataset()
        for ((specs, docs) in listOf(fieldSpecs to 8, multiSpecs to multiDocs)) {
            val lDirect = LuceneDirectPostingsFormat()
            val lDir = indexWithLucene(lDirect, specs, numDocs = docs)
            verifyKuceneReadsMatchLucene(lDir, lDirect) { _, state ->
                DirectPostingsFormat().fieldsProducer(state)
            }
            lDir.close()

            verifyKuceneWritesLuceneReads(
                fieldSpecs = specs,
                numDocs = docs,
                suffix = "Direct_0",
                openKuceneConsumer = { _, state ->
                    DirectPostingsFormat().fieldsConsumer(state)
                },
                openLuceneProducer = { state ->
                    LuceneDirectPostingsFormat().fieldsProducer(state)
                },
            )
        }
    }

    @Test
    fun fst50PostingsFormatTwoWayWireParity() {
        ensureRegistered()
        val (fieldSpecs, _) = buildRichTokenDataset()
        val (multiSpecs, multiDocs) = buildMultiBlockDataset()
        for ((specs, docs) in listOf(fieldSpecs to 8, multiSpecs to multiDocs)) {
            val lFst = LuceneFSTPostingsFormat()
            val lDir = indexWithLucene(lFst, specs, numDocs = docs)
            verifyKuceneReadsMatchLucene(lDir, lFst) { _, state ->
                FSTPostingsFormat().fieldsProducer(state)
            }
            lDir.close()

            verifyKuceneWritesLuceneReads(
                fieldSpecs = specs,
                numDocs = docs,
                suffix = "FST50_0",
                openKuceneConsumer = { _, state ->
                    FSTPostingsFormat().fieldsConsumer(state)
                },
                openLuceneProducer = { state ->
                    LuceneFSTPostingsFormat().fieldsProducer(state)
                },
            )
        }
    }

    @Test
    fun blockTermsFixedGapTwoWayWireParity() {
        ensureRegistered()
        val (fieldSpecs, _) = buildRichTokenDataset()
        val (multiSpecs, multiDocs) = buildMultiBlockDataset()
        for ((caseIdx, pair) in listOf(fieldSpecs to 8, multiSpecs to multiDocs).withIndex()) {
            val (specs, docs) = pair
            val gapInterval = if (caseIdx == 0) 4 else 32
            val lFixedPf = object : LucenePostingsFormat("BlockFixedGap") {
                override fun fieldsConsumer(state: org.apache.lucene.index.SegmentWriteState): LuceneFieldsConsumer {
                    val pw: LucenePostingsWriterBase = ApacheLucene104PostingsWriter(state)
                    val iw = LuceneFixedGapTermsIndexWriter(state, gapInterval)
                    return try {
                        LuceneBlockTermsWriter(iw, state, pw)
                    } catch (t: Throwable) {
                        IOUtils.closeWhileSuppressingExceptions(t, pw, iw)
                        throw t
                    }
                }

                override fun fieldsProducer(state: LuceneSegmentReadState): LuceneFieldsProducer {
                    val pr: LucenePostingsReaderBase = ApacheLucene104PostingsReader(state)
                    val ir = LuceneFixedGapTermsIndexReader(state)
                    return try {
                        LuceneBlockTermsReader(ir, pr, state)
                    } catch (t: Throwable) {
                        IOUtils.closeWhileSuppressingExceptions(t, pr, ir)
                        throw t
                    }
                }
            }
            val lDir = indexWithLucene(lFixedPf, specs, numDocs = docs)
            verifyKuceneReadsMatchLucene(lDir, lFixedPf) { _, state ->
                val ir = FixedGapTermsIndexReader(state)
                assertTrue(ir.supportsOrd())
                BlockTermsReader(ir, PostingsFormat.newPostingsReader("Lucene104", state), state)
            }
            lDir.close()

            verifyKuceneWritesLuceneReads(
                fieldSpecs = specs,
                numDocs = docs,
                suffix = "BlockFixedGap_0",
                openKuceneConsumer = { _, state ->
                    val pw = PostingsFormat.newPostingsWriter("Lucene104", state)
                    val iw = FixedGapTermsIndexWriter(state, termIndexInterval = gapInterval)
                    BlockTermsWriter(iw, state, pw)
                },
                openLuceneProducer = { state ->
                    lFixedPf.fieldsProducer(state)
                },
            )
        }
    }

    @Test
    fun blockTermsVariableGapTwoWayWireParity() {
        ensureRegistered()
        val (fieldSpecs, _) = buildRichTokenDataset()
        val (multiSpecs, multiDocs) = buildMultiBlockDataset()
        val policies = listOf(
            Triple("VarN4", fieldSpecs to 8) { st: org.apache.lucene.index.SegmentWriteState ->
                LuceneVariableGapTermsIndexWriter(st, LuceneVariableGapTermsIndexWriter.EveryNTermSelector(4))
            } to { st: StoreSegmentWriteState ->
                VariableGapTermsIndexWriter(st, VariableGapTermsIndexWriter.EveryNTermSelector(4))
            },
            Triple("VarDfSmall", fieldSpecs to 8) { st: org.apache.lucene.index.SegmentWriteState ->
                LuceneVariableGapTermsIndexWriter(st, LuceneVariableGapTermsIndexWriter.EveryNOrDocFreqTermSelector(2, 4))
            } to { st: StoreSegmentWriteState ->
                VariableGapTermsIndexWriter(st, VariableGapTermsIndexWriter.EveryNOrDocFreqTermSelector(2, 4))
            },
            Triple("VarN32", multiSpecs to multiDocs) { st: org.apache.lucene.index.SegmentWriteState ->
                LuceneVariableGapTermsIndexWriter(st, LuceneVariableGapTermsIndexWriter.EveryNTermSelector(32))
            } to { st: StoreSegmentWriteState ->
                VariableGapTermsIndexWriter(st, VariableGapTermsIndexWriter.EveryNTermSelector(32))
            },
            Triple("VarDfLarge", multiSpecs to multiDocs) { st: org.apache.lucene.index.SegmentWriteState ->
                LuceneVariableGapTermsIndexWriter(st, LuceneVariableGapTermsIndexWriter.EveryNOrDocFreqTermSelector(128, 32))
            } to { st: StoreSegmentWriteState ->
                VariableGapTermsIndexWriter(st, VariableGapTermsIndexWriter.EveryNOrDocFreqTermSelector(128, 32))
            },
        )

        for ((header, kWriterFactory) in policies) {
            val (codecName, dataPair, lWriterFactory) = header
            val (specs, docs) = dataPair
            val lVarPf = object : LucenePostingsFormat(codecName) {
                override fun fieldsConsumer(state: org.apache.lucene.index.SegmentWriteState): LuceneFieldsConsumer {
                    val pw: LucenePostingsWriterBase = ApacheLucene104PostingsWriter(state)
                    val iw = lWriterFactory(state)
                    return try {
                        LuceneBlockTermsWriter(iw, state, pw)
                    } catch (t: Throwable) {
                        IOUtils.closeWhileSuppressingExceptions(t, pw, iw)
                        throw t
                    }
                }

                override fun fieldsProducer(state: LuceneSegmentReadState): LuceneFieldsProducer {
                    val pr: LucenePostingsReaderBase = ApacheLucene104PostingsReader(state)
                    val ir = LuceneVariableGapTermsIndexReader(state)
                    return try {
                        LuceneBlockTermsReader(ir, pr, state)
                    } catch (t: Throwable) {
                        IOUtils.closeWhileSuppressingExceptions(t, pr, ir)
                        throw t
                    }
                }
            }
            val lDir = indexWithLucene(lVarPf, specs, numDocs = docs)
            verifyKuceneReadsMatchLucene(lDir, lVarPf) { _, state ->
                val ir = VariableGapTermsIndexReader(state)
                assertFalse(ir.supportsOrd())
                BlockTermsReader(ir, PostingsFormat.newPostingsReader("Lucene104", state), state)
            }
            lDir.close()

            verifyKuceneWritesLuceneReads(
                fieldSpecs = specs,
                numDocs = docs,
                suffix = "${codecName}_0",
                openKuceneConsumer = { _, state ->
                    val pw = PostingsFormat.newPostingsWriter("Lucene104", state)
                    val iw = kWriterFactory(state)
                    BlockTermsWriter(iw, state, pw)
                },
                openLuceneProducer = { state ->
                    lVarPf.fieldsProducer(state)
                },
            )
        }
    }

    /** Every term's ord is its position in term order, and seeking by ord lands back on that term. */
    private fun assertOrdsConsistent(producer: FieldsProducer) {
        for (field in producer) {
            val terms = producer.terms(field) ?: continue
            val te = terms.iterator() as OrdsSegmentTermsEnum
            val seen = ArrayList<String>()
            var expectedOrd = 0L
            while (true) {
                val t = te.next() ?: break
                assertEquals(expectedOrd, te.ord(), "ord mismatch on $field:$t")
                seen.add(t)
                expectedOrd++
            }
            assertEquals(terms.size(), expectedOrd, "term count vs ords on $field")
            val probe = terms.iterator() as OrdsSegmentTermsEnum
            for (ord in listOf(0, seen.size / 3, seen.size / 2, seen.size - 1).distinct()) {
                probe.seekExact(ord.toLong())
                assertEquals(seen[ord], probe.term(), "seekExact(ord=$ord) on $field")
                assertEquals(ord.toLong(), probe.ord())
            }
        }
    }

    @Test
    fun blockTreeOrdsPostingsFormatTwoWayWireParity() {
        ensureRegistered()
        val (fieldSpecs, _) = buildRichTokenDataset()
        val (multiSpecs, multiDocs) = buildMultiBlockDataset()
        for ((specs, docs) in listOf(fieldSpecs to 8, multiSpecs to multiDocs)) {
            val lOrds = LuceneBlockTreeOrdsPostingsFormat()
            val lDir = indexWithLucene(lOrds, specs, numDocs = docs)
            verifyKuceneReadsMatchLucene(lDir, lOrds) { _, state ->
                BlockTreeOrdsPostingsFormat().fieldsProducer(state).also { assertOrdsConsistent(it) }
            }
            lDir.close()

            verifyKuceneWritesLuceneReads(
                fieldSpecs = specs,
                numDocs = docs,
                suffix = "BlockTreeOrds_0",
                openKuceneConsumer = { _, state ->
                    BlockTreeOrdsPostingsFormat().fieldsConsumer(state)
                },
                openLuceneProducer = { state ->
                    LuceneBlockTreeOrdsPostingsFormat().fieldsProducer(state)
                },
            )
        }
    }

    /** Replaces the field-name token in every term so that several fields share the same terms. */
    private fun shareTerms(specs: List<FieldSpec>): List<FieldSpec> = specs.map { fs ->
        val renamed = fs.terms.map { ts -> ts.copy(term = ts.term.replace(Regex("(^|_)(df|id|pos|rich)(_|$)"), "$1x$3")) }
        check(renamed.map { it.term }.toSet().size == renamed.size)
        fs.copy(terms = renamed.sortedBy { it.term })
    }

    private val intersectPatterns = listOf(".*_0[0-4].", "(id|pos)_.*7", "heavy_.*_0[12]", ".*x_00.*", "[a-p].*[5-9]")

    /** Lucene and Kucene `Terms.intersect` return the same terms for each pattern and field. */
    private fun assertIntersectParity(lProducer: LuceneFieldsProducer, kProducer: FieldsProducer) {
        var checked = 0
        for (field in kProducer) {
            val kTerms = kProducer.terms(field) as UniformSplitTerms
            // Like Lucene, intersect accepts only NORMAL automata; ".*" compiles to ALL.
            assertFailsWith<IllegalArgumentException> { kTerms.intersect(KCompiledAutomaton(KRegExp(".*").toAutomaton())) }
            val lTerms = assertNotNull(lProducer.terms(field))
            for (pattern in intersectPatterns) {
                val lCompiled = LuceneCompiledAutomaton(
                    LuceneOperations.determinize(LuceneRegExp(pattern).toAutomaton(), LuceneOperations.DEFAULT_DETERMINIZE_WORK_LIMIT),
                )
                val expected = ArrayList<String>()
                val lte = lTerms.intersect(lCompiled, null)
                while (true) expected.add((lte.next() ?: break).utf8ToString())
                val kte = kTerms.intersect(KCompiledAutomaton(KRegExp(pattern).toAutomaton()))
                assertEquals(expected, generateSequence { kte.next() }.toList(), "intersect $pattern on $field")
                if (expected.size > 2) {
                    val start = expected[expected.size / 2]
                    val lStart = lTerms.intersect(lCompiled, LuceneBytesRef(start))
                    val expectedAfter = ArrayList<String>()
                    while (true) expectedAfter.add((lStart.next() ?: break).utf8ToString())
                    val kStart = kTerms.intersect(KCompiledAutomaton(KRegExp(pattern).toAutomaton()), com.oddlyclever.kucene.compat.lucene.fst.BytesRef(start.encodeToByteArray()))
                    assertEquals(expectedAfter, generateSequence { kStart.next() }.toList(), "intersect $pattern on $field after $start")
                }
                checked++
            }
        }
        assertTrue(checked > 0)
    }

    private fun uniformSplitTwoWay(
        luceneFormat: () -> LucenePostingsFormat,
        kuceneFormat: () -> com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat,
        suffix: String,
        datasets: List<Pair<List<FieldSpec>, Int>>,
    ) {
        ensureRegistered()
        for ((specs, docs) in datasets) {
            val lFormat = luceneFormat()
            val lDir = indexWithLucene(lFormat, specs, numDocs = docs)
            verifyKuceneReadsMatchLucene(lDir, lFormat, withBothProducers = ::assertIntersectParity) { _, state ->
                kuceneFormat().fieldsProducer(state)
            }
            lDir.close()

            verifyKuceneWritesLuceneReads(
                fieldSpecs = specs,
                numDocs = docs,
                suffix = suffix,
                openKuceneConsumer = { _, state -> kuceneFormat().fieldsConsumer(state) },
                openLuceneProducer = { state -> luceneFormat().fieldsProducer(state) },
            )
        }
    }

    private fun uniformSplitDatasets(): List<Pair<List<FieldSpec>, Int>> {
        val (rich, _) = buildRichTokenDataset()
        val (multi, multiDocs) = buildMultiBlockDataset()
        return listOf(rich to 8, shareTerms(rich) to 8, multi to multiDocs, shareTerms(multi) to multiDocs)
    }

    @Test
    fun uniformSplitPostingsFormatTwoWayWireParity() {
        uniformSplitTwoWay({ LuceneUniformSplitPostingsFormat() }, { UniformSplitPostingsFormat() }, "UniformSplit_0", uniformSplitDatasets())
    }

    @Test
    fun uniformSplitCustomBlockSizesTwoWayWireParity() {
        uniformSplitTwoWay(
            { LuceneUniformSplitPostingsFormat(8, 2, null, null, true) },
            { UniformSplitPostingsFormat(8, 2, null, null, true) },
            "UniformSplit_0",
            uniformSplitDatasets(),
        )
    }

    @Test
    fun sharedTermsUniformSplitPostingsFormatTwoWayWireParity() {
        uniformSplitTwoWay({ LuceneSTUniformSplitPostingsFormat() }, { STUniformSplitPostingsFormat() }, "SharedTermsUniformSplit_0", uniformSplitDatasets())
    }

    @Test
    fun uniformSplitRejectsInvalidSettingsLikeLucene() {
        for ((target, delta) in listOf(0 to 0, 10 to -1, 10 to 10, 999 to 2)) {
            val lMsg = runCatching { LuceneUniformSplitPostingsFormat(target, delta, null, null, false) }.exceptionOrNull()
            val kMsg = runCatching { UniformSplitPostingsFormat(target, delta, null, null, false) }.exceptionOrNull()
            assertTrue(lMsg is IllegalArgumentException && kMsg is IllegalArgumentException, "$target/$delta")
            assertEquals(lMsg.message, kMsg.message)
        }
    }

    private fun xor(bytes: ByteArray): ByteArray = ByteArray(bytes.size) { (bytes[it].toInt() xor 0x5A).toByte() }

    private val luceneXorEncoder = org.apache.lucene.codecs.uniformsplit.BlockEncoder { input, length ->
        val raw = ByteArray(length.toInt()).also { input.readBytes(it, 0, it.size) }
        val encoded = xor(raw)
        object : org.apache.lucene.codecs.uniformsplit.BlockEncoder.WritableBytes {
            override fun size(): Long = encoded.size.toLong()
            override fun writeTo(dataOutput: org.apache.lucene.store.DataOutput) = dataOutput.writeBytes(encoded, 0, encoded.size)
        }
    }

    private val luceneXorDecoder = org.apache.lucene.codecs.uniformsplit.BlockDecoder { input, length ->
        val raw = ByteArray(length.toInt()).also { input.readBytes(it, 0, it.size) }
        LuceneBytesRef(xor(raw))
    }

    private val kuceneXorEncoder = com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.BlockEncoder { input, length ->
        val raw = ByteArray(length.toInt()).also { input.readBytes(it, 0, it.size) }
        val encoded = xor(raw)
        object : com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.BlockEncoder.WritableBytes {
            override fun size(): Long = encoded.size.toLong()
            override fun writeTo(dataOutput: com.oddlyclever.kucene.store.DataOutput) = dataOutput.writeBytes(encoded, 0, encoded.size)
        }
    }

    private val kuceneXorDecoder = com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.BlockDecoder { input, length ->
        val raw = ByteArray(length.toInt()).also { input.readBytes(it, 0, it.size) }
        com.oddlyclever.kucene.compat.lucene.fst.BytesRef(xor(raw))
    }

    @Test
    fun uniformSplitWithBlockEncodingTwoWayWireParity() {
        uniformSplitTwoWay(
            { LuceneUniformSplitPostingsFormat(32, 3, luceneXorEncoder, luceneXorDecoder, false) },
            { UniformSplitPostingsFormat(32, 3, kuceneXorEncoder, kuceneXorDecoder, false) },
            "UniformSplit_0",
            uniformSplitDatasets(),
        )
        uniformSplitTwoWay(
            { LuceneSTUniformSplitPostingsFormat(32, 3, luceneXorEncoder, luceneXorDecoder, false) },
            { STUniformSplitPostingsFormat(32, 3, kuceneXorEncoder, kuceneXorDecoder, false) },
            "SharedTermsUniformSplit_0",
            uniformSplitDatasets(),
        )
    }
}
