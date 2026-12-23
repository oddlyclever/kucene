package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldNorms
import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.DocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldPoints
import com.oddlyclever.kucene.compat.lucene.Lucene90DocValuesFormat
import com.oddlyclever.kucene.compat.lucene.FieldVectors
import com.oddlyclever.kucene.compat.lucene.HnswGraphData
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.FieldTermVector
import com.oddlyclever.kucene.compat.lucene.Lucene90CompoundFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90NormsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90PointsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90TermVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99HnswVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.Lucene104HnswScalarQuantizedVectorsFormat
import com.oddlyclever.kucene.compat.lucene.ScalarEncoding
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfoReader
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory

/** One field's inverted data for a new segment: its sorted terms with postings, and its norms. */
public class InvertedField(
    public val info: FieldInfo,
    public val terms: List<Pair<ByteArray, TermPostings>>,
    public val norms: FieldNorms?,
)

/**
 * Everything a new segment holds, already inverted, with optional points, vectors, doc values,
 * and term vectors.
 * [docValues] pairs a field number with its values; that field's info must declare the same
 * [DocValuesType].
 * [termVectors] holds one list of [FieldTermVector] entries per document (aligned to `0 until maxDoc`).
 */
public class SegmentData(
    public val maxDoc: Int,
    public val fields: List<FieldInfo>,
    public val inverted: List<InvertedField>,
    public val storedFields: List<List<StoredFieldValue>>,
    public val vectors: List<Pair<FieldVectors, HnswGraphData?>> = emptyList(),
    public val points: List<FieldPoints> = emptyList(),
    public val docValues: List<Pair<Int, DocValuesField>> = emptyList(),
    public val termVectors: List<List<FieldTermVector>> = emptyList(),
)

/** One occurrence of a term while inverting a document. */
public class TokenOccurrence(
    public val term: ByteArray,
    public val position: Int,
    public val startOffset: Int = -1,
    public val endOffset: Int = -1,
    public val payload: ByteArray? = null,
)

/**
 * Builds [InvertedField]s from documents' tokens the way Lucene's indexing chain does: postings sorted
 * by term, and norms from [similarity]'s `computeNorm` (by default Lucene's: the token count less overlapping
 * tokens, or the unique term count for docs-only fields, encoded with SmallFloat). A field with no tokens gets no norm.
 *
 * @throws IllegalStateException if [similarity] returns `0` for a non-empty field, as Lucene's indexing chain does.
 */
public class FieldInverter(
    private val info: FieldInfo,
    private val similarity: com.oddlyclever.kucene.Similarity = com.oddlyclever.kucene.BM25Similarity(),
    private val indexCreatedVersionMajor: Int = 10,
) {
    private class Occ(val doc: Int, val position: Int, val start: Int, val end: Int, val payload: ByteArray?)

    private val byTerm = HashMap<String, Pair<ByteArray, MutableList<Occ>>>()
    private val normDocs = ArrayList<Int>()
    private val normValues = ArrayList<Long>()

    /** Adds [doc]'s tokens for this field, in position order. Documents must come in increasing order. */
    public fun add(doc: Int, tokens: List<TokenOccurrence>) {
        var lastPosition = -1
        var overlaps = 0
        val unique = HashSet<String>()
        for (t in tokens) {
            val key = t.term.joinToString(",")
            unique += key
            if (t.position == lastPosition) overlaps++
            lastPosition = t.position
            byTerm.getOrPut(key) { t.term to ArrayList() }.second += Occ(doc, t.position, t.startOffset, t.endOffset, t.payload)
        }
        if (info.hasNorms && tokens.isNotEmpty()) {
            val state = com.oddlyclever.kucene.FieldInvertState(
                indexCreatedVersionMajor, info.name, com.oddlyclever.kucene.store.index.IndexOptions.valueOf(storeIndexOptionsName(info.indexOptions)),
            )
            state.setLength(tokens.size)
            state.setNumOverlap(overlaps)
            state.setUniqueTermCount(unique.size)
            val norm = similarity.computeNorm(state)
            check(norm != 0L) { "Similarity $similarity return 0 for non-empty field" }
            normDocs += doc
            normValues += norm
        }
    }

    /** Returns the inverted field. */
    public fun build(): InvertedField {
        val sorted = byTerm.values.sortedWith { a, b -> TrieWriter.compareUnsigned(a.first, b.first) }
        val terms = sorted.map { (term, occs) ->
            val docs = occs.map { it.doc }.distinct().toIntArray()
            val hasFreqs = info.indexOptions.hasFreqs
            val freqs = if (hasFreqs) IntArray(docs.size) { d -> occs.count { it.doc == docs[d] } } else null
            val sortedOccs = occs.sortedWith(compareBy({ it.doc }, { it.position }))
            val positions = if (info.indexOptions.hasPositions) sortedOccs.map { it.position }.toIntArray() else null
            val starts = if (info.indexOptions.hasOffsets) sortedOccs.map { it.start }.toIntArray() else null
            val ends = if (info.indexOptions.hasOffsets) sortedOccs.map { it.end }.toIntArray() else null
            val payloads = if (info.storePayloads) sortedOccs.map { it.payload } else null
            term to TermPostings(docs, freqs, positions, starts, ends, payloads)
        }
        val norms = if (info.hasNorms) FieldNorms(normDocs.toIntArray(), normValues.toLongArray()) else null
        return InvertedField(info, terms, norms)
    }

    public companion object {
        private fun storeIndexOptionsName(o: IndexOptions): String = when (o) {
            IndexOptions.None -> "NONE"
            IndexOptions.Docs -> "DOCS"
            IndexOptions.DocsAndFreqs, IndexOptions.DocsAndCustomFreqs -> "DOCS_AND_FREQS"
            IndexOptions.DocsAndFreqsAndPositions -> "DOCS_AND_FREQS_AND_POSITIONS"
            IndexOptions.DocsAndFreqsAndPositionsAndOffsets -> "DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS"
        }

        /** Lucene's `SmallFloat.intToByte4`, the lossy length encoding BM25 norms use. */
        public fun intToByte4(i: Int): Byte {
            require(i >= 0) { "Only supports positive values, got $i" }
            return if (i < NUM_FREE_VALUES) i.toByte() else (NUM_FREE_VALUES + longToInt4((i - NUM_FREE_VALUES).toLong())).toByte()
        }

        private fun longToInt4(i: Long): Int {
            val numBits = 64 - i.countLeadingZeroBits()
            return if (numBits < 4) {
                i.toInt()
            } else {
                val shift = numBits - 4
                ((i ushr shift).toInt() and 0x07) or ((shift + 1) shl 3)
            }
        }

        private val NUM_FREE_VALUES = 255 - longToInt4(Int.MAX_VALUE.toLong())
    }
}

/**
 * The Lucene 10.6 codec (`Lucene104Codec`): writes segments real Lucene 10.6 opens, and reads segments it
 * wrote. Postings and terms use [Lucene104PostingsWriter] and [Lucene103BlockTreeTermsWriter] under the
 * per-field suffix `Lucene104_0`, vectors use HNSW under `Lucene99HnswVectorsFormat_0` (or, opted into,
 * HNSW over scalar-quantized vectors under [Lucene104HnswScalarQuantizedVectorsFormat.SUFFIX]), and stored
 * fields, norms, field infos and segment info use the shared Lucene 9/10 formats.
 *
 * Kucene exposes direct static wire-format codecs (`Lucene90*Format`, `Lucene99*Format`,
 * `Lucene104*Format`, and `Lucene104Codec`) rather than `java.util.ServiceLoader`-backed
 * `Codec` subclasses, so format getter hooks reside on the SPI base types in `kucene-compat-lucene`.
 */
public object Lucene104Codec {
    /** Codec name recorded in `segments_N`. */
    public const val NAME: String = "Lucene104"

    /** Per-field postings suffix Lucene uses for the default postings format. */
    public const val POSTINGS_SUFFIX: String = "Lucene104_0"

    /** Per-field vectors suffix Lucene uses for the default vectors format. */
    public const val VECTORS_SUFFIX: String = "Lucene99HnswVectorsFormat_0"

    /** Codecs this module reads, with their postings layout and per-field postings suffix. */
    public val READABLE: Map<String, Pair<PostingsLayout, String>> = mapOf(
        NAME to (PostingsLayout.LUCENE104 to POSTINGS_SUFFIX),
        "Lucene103" to (PostingsLayout.LUCENE103 to "Lucene103_0"),
    )

    /**
     * Older codecs this module reads through the Lucene 9 block tree: Lucene 10.0-10.2 (`Lucene100`,
     * `Lucene101`), Lucene 9.12 (`Lucene912`, whose segments differ from Lucene 10.0's only in name),
     * Lucene 9.9-9.11 (`Lucene99`) and Lucene 9.0-9.8 ([LUCENE90_READABLE]).
     */
    public val OLDER_READABLE: Set<String> = setOf("Lucene100", "Lucene101", "Lucene912", "Lucene99")

    /**
     * Lucene 9.0-9.8 codecs (`Lucene90` to `Lucene95`), read as Lucene 10.6's `lucene-backward-codecs` reads them: the
     * `Lucene90` segment info and postings formats, and the `Lucene90` field infos format up to `Lucene92`.
     */
    public val LUCENE90_READABLE: Set<String> = setOf("Lucene90", "Lucene91", "Lucene92", "Lucene94", "Lucene95")

    /**
     * Segment info reader for codecs this module reads, including the Lucene 8.x codecs in [LUCENE8_READABLE]. Any other
     * `Lucene*` codec is refused with `IndexFormatTooOldException`, as Lucene's `SegmentInfos.readCodec` does.
     */
    public val segmentInfoReader: SegmentInfoReader = SegmentInfoReader { dir, codecName, name, id ->
        when (codecName) {
            "Lucene80", "Lucene84" -> com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene70SegmentInfoFormat.read(dir, name, id)
            "Lucene86", "Lucene87" -> com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene86SegmentInfoFormat.read(dir, name, id)
            in LUCENE90_READABLE -> com.oddlyclever.kucene.compat.lucene9.Lucene90SegmentInfoFormat.read(dir, name, id)
            else -> {
                if (codecName !in READABLE && codecName !in OLDER_READABLE) {
                    // Like Lucene's SegmentInfos.readCodec: an unknown Lucene codec is an old default codec that moved.
                    if (codecName.startsWith("Lucene")) {
                        throw com.oddlyclever.kucene.compat.lucene.IndexFormatTooOldException(
                            "Could not load codec '$codecName'. This version of Lucene only supports indexes created with release 9.0 and later by default.",
                        )
                    }
                    throw CorruptIndexException("Codec $codecName is not supported by the Lucene 10 module")
                }
                Lucene99SegmentInfoFormat.read(dir, name, id)
            }
        }
    }

    /**
     * Lucene 8.x codecs this module reads, read-only, when an index is opened with a minimum supported major
     * version of 8 (`Lucene10IndexReader.open(dir, 8)`), as Lucene 10.6's `lucene-backward-codecs` does.
     */
    public val LUCENE8_READABLE: Set<String> = setOf("Lucene80", "Lucene84", "Lucene86", "Lucene87")

    /**
     * Writes [data] as segment [name] (with a fresh random id) and returns its commit entry, to add to a
     * `SegmentInfos` and commit. Files are packed into a compound file when [useCompoundFile] and, if given,
     * [compoundDecider] agrees once it sees the written (non-compound) segment, as Lucene decides for merged segments. With a
     * [vectorQuantization], vectors are written as `Lucene104HnswScalarQuantizedVectorsFormat` with that
     * encoding instead of plain `Lucene99HnswVectorsFormat`. An [indexSort] is recorded in the segment
     * info; the caller must already have ordered [data]'s documents by it. Optional [extraDiagnostics]
     * entries override or augment default segment diagnostics (e.g., `"source"` or `"bp.reordered"`).
     */
    public fun writeSegment(
        dir: Directory,
        name: String,
        data: SegmentData,
        useCompoundFile: Boolean = false,
        vectorQuantization: ScalarEncoding? = null,
        indexSort: List<IndexSortField>? = null,
        extraDiagnostics: Map<String, String> = emptyMap(),
        compoundDecider: ((SegmentInfo) -> Boolean)? = null,
    ): SegmentCommitInfo {
        val vectorsFormat = if (vectorQuantization != null) Lucene104HnswScalarQuantizedVectorsFormat.NAME else "Lucene99HnswVectorsFormat"
        val vectorsSuffix = if (vectorQuantization != null) Lucene104HnswScalarQuantizedVectorsFormat.SUFFIX else VECTORS_SUFFIX
        val id = IndexFileNames.randomId()
        val vectorFields = data.vectors.map { it.first.fieldNumber }.toSet()
        val fieldInfos = FieldInfos(data.fields.map { f ->
            val attrs = LinkedHashMap(f.attributes)
            if (f.indexOptions != IndexOptions.None) {
                attrs["PerFieldPostingsFormat.format"] = NAME
                attrs["PerFieldPostingsFormat.suffix"] = "0"
            }
            if (f.docValuesType != DocValuesType.None) {
                attrs["PerFieldDocValuesFormat.format"] = Lucene90DocValuesFormat.NAME
                attrs["PerFieldDocValuesFormat.suffix"] = "0"
            }
            if (f.number in vectorFields) {
                attrs["PerFieldKnnVectorsFormat.format"] = vectorsFormat
                attrs["PerFieldKnnVectorsFormat.suffix"] = "0"
            }
            f.copy(attributes = attrs, docValuesGen = -1) // a new segment holds every field's values itself
        })
        var segment = SegmentInfo(
            name = name, id = id, version = LuceneVersion.LUCENE_10_6_0, minVersion = LuceneVersion.LUCENE_10_6_0,
            maxDoc = data.maxDoc, isCompoundFile = false,
            diagnostics = mapOf("source" to "flush", "lucene.version" to LuceneVersion.LUCENE_10_6_0.toString()) + extraDiagnostics,
            attributes = mapOf(Lucene90StoredFieldsFormat.MODE_KEY to Lucene90StoredFieldsFormat.BEST_SPEED),
            codecName = NAME,
            indexSort = indexSort,
        )
        val before = dir.listAll().toSet()
        Lucene94FieldInfosFormat.write(dir, segment, fieldInfos, Lucene94FieldInfosFormat.FORMAT_DOCVALUE_SKIPPER)
        Lucene90StoredFieldsFormat.write(dir, segment, data.storedFields)
        val norms = data.inverted.filter { it.norms != null && fieldInfos.byNumber(it.info.number)!!.hasNorms }
            .associate { it.info.number to it.norms!! }
        if (norms.isNotEmpty()) Lucene90NormsFormat.write(dir, segment, norms)
        val indexed = data.inverted.filter { it.terms.isNotEmpty() }
        if (indexed.isNotEmpty()) {
            val withInfo = indexed.map { fieldInfos.byNumber(it.info.number)!! to it }
            val postingsWriter = Lucene104PostingsWriter(
                dir, segment, POSTINGS_SUFFIX,
                hasProx = withInfo.any { it.first.indexOptions.hasPositions },
                hasPayloads = withInfo.any { it.first.storePayloads },
                hasOffsets = withInfo.any { it.first.indexOptions.hasOffsets },
            )
            Lucene103BlockTreeTermsWriter(dir, segment, POSTINGS_SUFFIX, postingsWriter).use { terms ->
                for ((info, field) in withInfo.sortedBy { it.first.name }) {
                    terms.writeField(info, field.terms.asSequence()) { doc -> field.norms?.get(doc) }
                }
            }
        }
        if (data.vectors.isNotEmpty()) {
            if (vectorQuantization != null) {
                Lucene104HnswScalarQuantizedVectorsFormat.write(dir, segment, data.vectors, vectorsSuffix, vectorQuantization)
            } else {
                Lucene99FlatVectorsFormat.write(dir, segment, data.vectors.map { it.first }, vectorsSuffix)
                Lucene99HnswVectorsFormat.write(dir, segment, data.vectors, vectorsSuffix)
            }
        }
        if (data.points.isNotEmpty() || fieldInfos.any { it.pointDimensionCount > 0 }) {
            Lucene90PointsFormat.write(dir, segment, data.points)
        }
        if (data.docValues.isNotEmpty()) {
            Lucene90DocValuesFormat.write(dir, segment, data.docValues.map { (number, values) -> fieldInfos.byNumber(number)!! to values })
        }
        if (data.termVectors.isNotEmpty() || fieldInfos.any { it.storeTermVectors }) {
            val tvDocs = if (data.termVectors.isNotEmpty()) data.termVectors else List(data.maxDoc) { emptyList() }
            Lucene90TermVectorsFormat.write(dir, segment, tvDocs)
        }
        val written = (dir.listAll().toSet() - before)
        val siName = IndexFileNames.segmentFileName(name, "", Lucene99SegmentInfoFormat.SI_EXTENSION)
        if (useCompoundFile && (compoundDecider?.invoke(segment.copy(files = written)) ?: true)) {
            Lucene90CompoundFormat.write(dir, segment.copy(files = written))
            for (f in written) dir.deleteFile(f)
            segment = segment.copy(isCompoundFile = true, files = setOf("$name.cfs", "$name.cfe", siName))
        } else {
            segment = segment.copy(files = written + siName)
        }
        Lucene99SegmentInfoFormat.write(dir, segment)
        return SegmentCommitInfo(segment, id = IndexFileNames.randomId())
    }

    /** Checks every file of a segment written by this codec against its footer checksum. */
    public fun checkIntegrity(dir: Directory, segment: SegmentInfo) {
        val source = if (segment.isCompoundFile) Lucene90CompoundFormat.open(dir, segment) else dir
        try {
            for (file in source.listAll()) {
                if (IndexFileNames.parseSegmentName(file) != segment.name || file.endsWith(".cfs") || file.endsWith(".cfe")) continue
                source.openInput(file).use { CodecUtil.checksumEntireFile(it) }
            }
        } finally {
            if (source !== dir) source.close()
        }
    }
}
