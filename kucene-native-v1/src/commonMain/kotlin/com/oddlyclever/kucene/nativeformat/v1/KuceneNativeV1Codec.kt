package com.oddlyclever.kucene.nativeformat.v1

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.compat.lucene.DocValuesSkipIndexType
import com.oddlyclever.kucene.compat.lucene.DocValuesType as ApacheDocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldInfo as ApacheFieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos as ApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldNorms
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions as ApacheIndexOptions
import com.oddlyclever.kucene.compat.lucene.Lucene90NormsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.compat.lucene.StoredFieldsReader
import com.oddlyclever.kucene.compat.lucene.StoredValue as ApacheStoredValue
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.compat.lucene.VectorEncoding as ApacheVectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as ApacheVectorSimilarity
import com.oddlyclever.kucene.compat.lucene10.FieldTerms
import com.oddlyclever.kucene.compat.lucene10.Lucene103BlockTreeTermsReader
import com.oddlyclever.kucene.compat.lucene10.Lucene103BlockTreeTermsWriter
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsReader
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsWriter
import com.oddlyclever.kucene.compat.lucene10.PostingsLayout
import com.oddlyclever.kucene.compat.lucene10.TermEntry
import com.oddlyclever.kucene.compat.lucene10.TermPostings
import com.oddlyclever.kucene.nativeformat.KsegFormat
import com.oddlyclever.kucene.nativeformat.KsegReader
import com.oddlyclever.kucene.nativeformat.KsegWriter
import com.oddlyclever.kucene.nativeformat.Lucene99VectorSectionCodec
import com.oddlyclever.kucene.nativeformat.NativeCodecRegistry
import com.oddlyclever.kucene.nativeformat.NativeIndexReader
import com.oddlyclever.kucene.nativeformat.NativeIndexWriter
import com.oddlyclever.kucene.nativeformat.NativeIndexWriterConfig
import com.oddlyclever.kucene.nativeformat.NativeSegmentCodec
import com.oddlyclever.kucene.nativeformat.NativeVectorSectionCodec
import com.oddlyclever.kucene.nativeformat.TieredMergePolicy
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocValuesType as StoreDocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo as StoreFieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos as StoreFieldInfos
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.IndexOptions as StoreIndexOptions
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentInfo as StoreSegmentInfo
import com.oddlyclever.kucene.store.index.SegmentWriteData
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue as StoreStoredValue
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import com.oddlyclever.kucene.store.index.VectorEncoding as StoreVectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind

/**
 * Version 1 native segment codec (`KuceneNative1`).
 *
 * Packs an immutable segment directly into a single 64-byte-aligned `.kseg` container with
 * per-section and TOC CRC-32 checksums, reusing `:kucene-compat-lucene` and Lucene 10.3/10.4 building
 * blocks (`SegmentInfos`, `Lucene94FieldInfosFormat`, `Lucene90StoredFieldsFormat`,
 * `Lucene90NormsFormat`, `Lucene103BlockTreeTerms*`, `Lucene104Postings*`) plus an optional
 * pluggable [NativeVectorSectionCodec].
 */
public class KuceneNativeV1Codec(
    public val vectorCodec: NativeVectorSectionCodec = Lucene99VectorSectionCodec,
    public val verifySectionsOnFirstRead: Boolean = true,
) : NativeSegmentCodec {
    public override val name: String = CODEC_NAME
    public override val formatVersion: Int = KsegFormat.VERSION_1

    public override fun readSegmentInfo(
        directory: Directory,
        segmentName: String,
        segmentId: ByteArray,
    ): ApacheSegmentInfo {
        val ksegFile = KsegFormat.segmentFileName(segmentName)
        return KsegReader.open(directory, ksegFile, segmentId, verifySectionsOnFirstRead).use { kseg ->
            Lucene99SegmentInfoFormat.read(kseg.asDirectory(), segmentName, segmentId)
                .copy(codecName = CODEC_NAME, files = setOf(ksegFile))
        }
    }

    public override fun writeSegment(directory: Directory, data: SegmentWriteData): StoreSegmentInfo {
        val commit = writeNativeSegment(directory, data)
        return data.segmentInfo.copy(
            codecName = CODEC_NAME,
            files = commit.info.files,
            attributes = commit.info.attributes,
        )
    }

    public override fun writeNativeSegment(directory: Directory, data: SegmentWriteData): SegmentCommitInfo {
        val segName = data.segmentInfo.name
        val segId = data.segmentInfo.id
        val maxDoc = data.segmentInfo.maxDoc
        val ksegFile = KsegFormat.segmentFileName(segName)

        val activePostingsFields = data.termsByField.entries
            .filter { (_, terms) -> terms.values.any { it.isNotEmpty() } }
            .map { it.key }
            .toSet()

        val activeVectorFields = data.vectorsByField.entries
            .filter { (_, vecs) -> vecs.isNotEmpty() }
            .map { it.key }
            .toSet()

        val apacheFieldInfos = ApacheFieldInfos(
            data.fieldInfos.infos.map { fi ->
                val attrs = LinkedHashMap(fi.attributes)
                if (fi.name in activePostingsFields && fi.indexOptions != StoreIndexOptions.NONE) {
                    attrs[PER_FIELD_POSTINGS_FORMAT_KEY] = POSTINGS_FORMAT_NAME
                    attrs[PER_FIELD_POSTINGS_SUFFIX_KEY] = "0"
                }
                if (fi.name in activeVectorFields && fi.hasVectors) {
                    attrs[PER_FIELD_VECTORS_FORMAT_KEY] = vectorCodec.name
                    attrs[PER_FIELD_VECTORS_SUFFIX_KEY] = "0"
                }
                fi.toApache(attrs)
            },
        )

        val segAttributes = LinkedHashMap(data.segmentInfo.attributes).apply {
            this[Lucene90StoredFieldsFormat.MODE_KEY] = Lucene90StoredFieldsFormat.BEST_SPEED
        }

        val sectionSegmentInfo = ApacheSegmentInfo(
            name = segName,
            id = segId,
            version = LuceneVersion.LUCENE_10_6_0,
            minVersion = LuceneVersion.LUCENE_10_6_0,
            maxDoc = maxDoc,
            isCompoundFile = false,
            hasBlocks = false,
            diagnostics = data.segmentInfo.diagnostics,
            files = emptySet(),
            attributes = segAttributes,
            codecName = CODEC_NAME,
        )

        val normsMap = LinkedHashMap<Int, FieldNorms>()
        for (fi in apacheFieldInfos) {
            if (!fi.hasNorms) continue
            val raw = data.normsByField[fi.name]
            if (raw != null) {
                require(raw.size == maxDoc) {
                    "Norms array for '${fi.name}' has ${raw.size} entries, expected maxDoc=$maxDoc"
                }
                val docsList = ArrayList<Int>(maxDoc)
                val valList = ArrayList<Long>(maxDoc)
                for (d in 0 until maxDoc) {
                    if (raw[d] != 0L) {
                        docsList += d
                        valList += raw[d]
                    }
                }
                normsMap[fi.number] = FieldNorms(docsList.toIntArray(), valList.toLongArray())
            } else {
                normsMap[fi.number] = FieldNorms(IntArray(0), LongArray(0))
            }
        }

        val storedDocs = List(maxDoc) { docId ->
            val doc = data.storedDocuments.getOrNull(docId) ?: StoredDocument()
            doc.fields.map { entry ->
                val fi = apacheFieldInfos[entry.name]
                    ?: throw IllegalArgumentException("Stored field '${entry.name}' missing from FieldInfos")
                StoredFieldValue(fi.number, entry.value.toApache())
            }
        }

        KsegWriter(
            directory = directory,
            fileName = ksegFile,
            segmentId = segId,
            maxDoc = maxDoc,
            version = formatVersion,
        ).use { sink ->
            // 1. FieldInfos (.fnm)
            sink.writeMultiSectionGroup { dir ->
                Lucene94FieldInfosFormat.write(
                    dir,
                    sectionSegmentInfo,
                    apacheFieldInfos,
                    Lucene94FieldInfosFormat.FORMAT_DOCVALUE_SKIPPER,
                )
            }

            // 2. Stored fields (.fdt/.fdx/.fdm)
            sink.writeMultiSectionGroup { dir ->
                Lucene90StoredFieldsFormat.write(dir, sectionSegmentInfo, storedDocs)
            }

            // 3. Norms (.nvd/.nvm)
            if (normsMap.isNotEmpty()) {
                sink.writeMultiSectionGroup { dir ->
                    Lucene90NormsFormat.write(dir, sectionSegmentInfo, normsMap)
                }
            }

            // 4. Inverted postings & 10.3 block-tree terms (.tim/.tip/.tmd/.psm/.doc/.pos/.pay)
            if (activePostingsFields.isNotEmpty()) {
                sink.writeMultiSectionGroup { dir ->
                    val indexedInfos = activePostingsFields
                        .map { name -> apacheFieldInfos[name]!! }
                        .sortedBy { it.name }
                    val postingsWriter = Lucene104PostingsWriter(
                        dir,
                        sectionSegmentInfo,
                        POSTINGS_SUFFIX,
                        hasProx = indexedInfos.any { it.indexOptions.hasPositions },
                        hasPayloads = indexedInfos.any { it.storePayloads },
                        hasOffsets = indexedInfos.any { it.indexOptions.hasOffsets },
                    )
                    Lucene103BlockTreeTermsWriter(
                        dir,
                        sectionSegmentInfo,
                        POSTINGS_SUFFIX,
                        postingsWriter,
                    ).use { termsWriter ->
                        for (fi in indexedInfos) {
                            val rawTerms = data.termsByField[fi.name] ?: continue
                            val sortedTerms = rawTerms.entries
                                .filter { it.value.isNotEmpty() }
                                .sortedWith { a, b ->
                                    TrieWriter.compareUnsigned(
                                        a.key.encodeToByteArray(),
                                        b.key.encodeToByteArray(),
                                    )
                                }
                            if (sortedTerms.isEmpty()) continue
                            val seq = sortedTerms.asSequence().map { (term, postings) ->
                                term.encodeToByteArray() to postings.toLucene10Postings(fi)
                            }
                            val fieldNorms = normsMap[fi.number]
                            termsWriter.writeField(fi, seq) { doc -> fieldNorms?.get(doc) }
                        }
                    }
                }
            }

            // 5. Optional pluggable vectors section (omitted completely for text-only segments)
            if (activeVectorFields.isNotEmpty()) {
                vectorCodec.writeVectors(
                    segment = sectionSegmentInfo,
                    fieldInfos = apacheFieldInfos,
                    vectorsByField = data.vectorsByField.filterKeys { it in activeVectorFields },
                    sectionSink = sink,
                )
            }

            // 6. SegmentInfo metadata (.si)
            val sectionNames = sink.writtenSections()
                .map { it.name }
                .filter { name -> IndexFileNames.parseSegmentName(name) == segName }
                .toSet()
            val finalSi = sectionSegmentInfo.copy(files = sectionNames)
            sink.writeMultiSectionGroup { dir ->
                Lucene99SegmentInfoFormat.write(dir, finalSi)
            }
        }

        val externalSegmentInfo = sectionSegmentInfo.copy(files = setOf(ksegFile))
        return SegmentCommitInfo(externalSegmentInfo, id = IndexFileNames.randomId())
    }

    public override fun openReader(directory: Directory, segmentInfo: StoreSegmentInfo, liveDocs: Bits?): LeafReader {
        val apacheSi = readSegmentInfo(directory, segmentInfo.name, segmentInfo.id)
        val commit = SegmentCommitInfo(apacheSi)
        return openLeafReader(directory, commit, liveDocs)
    }

    public override fun openLeafReader(directory: Directory, commit: SegmentCommitInfo, liveDocs: Bits?): LeafReader {
        val seg = commit.info
        val ksegFile = KsegFormat.segmentFileName(seg.name)
        val ksegReader = KsegReader.open(directory, ksegFile, seg.id, verifySectionsOnFirstRead)
        var ok = false
        try {
            val sectionDir = ksegReader.asDirectory()
            val sectionSi = Lucene99SegmentInfoFormat.read(sectionDir, seg.name, seg.id)
            val apacheFieldInfos = Lucene94FieldInfosFormat.read(sectionDir, sectionSi)
            val storeFieldInfos = StoreFieldInfos(apacheFieldInfos.map { it.toStore() })
            val normsByNum = if (apacheFieldInfos.any { it.hasNorms }) {
                Lucene90NormsFormat.read(sectionDir, sectionSi)
            } else {
                emptyMap()
            }
            val storedReader = Lucene90StoredFieldsFormat.open(sectionDir, sectionSi)

            val hasPostings = apacheFieldInfos.any { it.indexOptions != ApacheIndexOptions.None }
            val blockTreeReader: Lucene103BlockTreeTermsReader? = if (hasPostings) {
                val postingsReader = Lucene104PostingsReader(
                    sectionDir,
                    sectionSi,
                    POSTINGS_SUFFIX,
                    hasProx = apacheFieldInfos.any { it.indexOptions.hasPositions },
                    hasPayloadsOrOffsets = apacheFieldInfos.any { it.storePayloads || it.indexOptions.hasOffsets },
                    layout = PostingsLayout.LUCENE104,
                )
                Lucene103BlockTreeTermsReader(
                    sectionDir,
                    sectionSi,
                    apacheFieldInfos,
                    POSTINGS_SUFFIX,
                    postingsReader,
                )
            } else {
                null
            }

            val vectorsByName = vectorCodec.openVectors(sectionSi, apacheFieldInfos, ksegReader)

            val leaf = KuceneNativeV1LeafReader(
                ksegReader = ksegReader,
                apacheFieldInfos = apacheFieldInfos,
                fieldInfos = storeFieldInfos,
                storedReader = storedReader,
                normsByNum = normsByNum,
                blockTree = blockTreeReader,
                vectorsByName = vectorsByName,
                liveDocs = liveDocs,
                delCount = commit.delCount,
                maxDoc = sectionSi.maxDoc,
            )
            ok = true
            return leaf
        } finally {
            if (!ok) {
                runCatching { ksegReader.close() }
            }
        }
    }

    public companion object {
        /** Codec identifier recorded in `segments_N` for v1 native segments. */
        public const val CODEC_NAME: String = "KuceneNative1"
        private const val POSTINGS_FORMAT_NAME = "Lucene104"
        private const val POSTINGS_SUFFIX = "${POSTINGS_FORMAT_NAME}_0"
        private const val PER_FIELD_POSTINGS_FORMAT_KEY = "PerFieldPostingsFormat.format"
        private const val PER_FIELD_POSTINGS_SUFFIX_KEY = "PerFieldPostingsFormat.suffix"
        private const val PER_FIELD_VECTORS_FORMAT_KEY = "PerFieldKnnVectorsFormat.format"
        private const val PER_FIELD_VECTORS_SUFFIX_KEY = "PerFieldKnnVectorsFormat.suffix"
    }
}

/**
 * Convenience helpers for opening a [NativeIndexWriter] or [NativeIndexReader] backed by
 * [KuceneNativeV1Codec].
 */
public object NativeV1Index {
    /** Opens a [NativeIndexWriter] configured with [KuceneNativeV1Codec]. */
    public fun openWriter(
        directory: Directory,
        analyzer: Analyzer = StandardAnalyzer,
        maxBufferedDocs: Int = 1_000,
        mergePolicy: TieredMergePolicy = TieredMergePolicy(),
        vectorCodec: NativeVectorSectionCodec = Lucene99VectorSectionCodec,
        indexOffsets: Boolean = true,
    ): NativeIndexWriter {
        val codec = KuceneNativeV1Codec(vectorCodec = vectorCodec)
        return NativeIndexWriter(
            directory = directory,
            config = NativeIndexWriterConfig(
                codec = codec,
                registry = NativeCodecRegistry(listOf(codec)),
                analyzer = analyzer,
                maxBufferedDocs = maxBufferedDocs,
                mergePolicy = mergePolicy,
                indexOffsets = indexOffsets,
            ),
        )
    }

    /** Opens a [NativeIndexReader] configured with [KuceneNativeV1Codec]. */
    public fun openReader(
        directory: Directory,
        vectorCodec: NativeVectorSectionCodec = Lucene99VectorSectionCodec,
        verifySectionsOnFirstRead: Boolean = true,
    ): NativeIndexReader {
        val codec = KuceneNativeV1Codec(
            vectorCodec = vectorCodec,
            verifySectionsOnFirstRead = verifySectionsOnFirstRead,
        )
        return NativeIndexReader.open(directory, NativeCodecRegistry(listOf(codec)))
    }
}

/**
 * Immutable [LeafReader] reading sections from a single `.kseg` file encoded with [KuceneNativeV1Codec].
 */
public class KuceneNativeV1LeafReader internal constructor(
    public val ksegReader: KsegReader,
    private val apacheFieldInfos: ApacheFieldInfos,
    override val fieldInfos: StoreFieldInfos,
    private val storedReader: StoredFieldsReader,
    private val normsByNum: Map<Int, FieldNorms>,
    private val blockTree: Lucene103BlockTreeTermsReader?,
    private val vectorsByName: Map<String, FloatVectorValues>,
    override val liveDocs: Bits?,
    delCount: Int,
    override val maxDoc: Int,
) : LeafReader() {
    override val numDocs: Int = maxDoc - delCount
    private val termsCache = HashMap<String, Terms>()

    override fun terms(field: String): Terms? {
        val bt = blockTree ?: return null
        termsCache[field]?.let { return it }
        val ft = bt.terms(field) ?: return null
        return NativeV1FieldTerms(bt, ft).also { termsCache[field] = it }
    }

    override fun norms(field: String): NumericDocValues? {
        val fi = apacheFieldInfos[field] ?: return null
        val fn = normsByNum[fi.number] ?: return null
        return NativeV1NormsDocValues(fn)
    }

    override fun storedFields(): StoredFields = object : StoredFields {
        override fun document(docId: Int): StoredDocument {
            val raw = storedReader.document(docId)
            val entries = raw.map { sv ->
                val name = apacheFieldInfos.byNumber(sv.fieldNumber)?.name ?: ""
                StoredFieldEntry(name, sv.value.toStore())
            }
            return StoredDocument(entries)
        }
    }

    override fun floatVectorValues(field: String): FloatVectorValues? = vectorsByName[field]

    override fun close() {
        var firstErr: Throwable? = null
        val closeables: List<AutoCloseable> = buildList {
            blockTree?.let { add(it) }
            add(storedReader)
            add(ksegReader)
        }
        for (c in closeables) {
            try {
                c.close()
            } catch (t: Throwable) {
                if (firstErr == null) firstErr = t else firstErr.addSuppressed(t)
            }
        }
        if (firstErr != null) throw firstErr
    }
}

private class NativeV1FieldTerms(
    private val blockTree: Lucene103BlockTreeTermsReader,
    private val fieldTerms: FieldTerms,
) : Terms() {
    private val allEntries: List<TermEntry> by lazy(LazyThreadSafetyMode.NONE) {
        blockTree.allTerms(fieldTerms)
    }

    override fun size(): Long = fieldTerms.numTerms
    override fun docCount(): Int = fieldTerms.docCount
    override fun sumTotalTermFreq(): Long = fieldTerms.sumTotalTermFreq

    override fun iterator(): TermsEnum = NativeV1TermsEnum(blockTree, fieldTerms) { allEntries }
}

private class NativeV1TermsEnum(
    private val blockTree: Lucene103BlockTreeTermsReader,
    private val fieldTerms: FieldTerms,
    private val allProvider: () -> List<TermEntry>,
) : TermsEnum() {
    private var cursor = -1
    private var currentEntry: TermEntry? = null
    private var currentText: String? = null

    override fun seekExact(term: String): Boolean {
        val exact = blockTree.seekExact(fieldTerms, term.encodeToByteArray())
        if (exact != null) {
            currentEntry = exact
            currentText = term
            cursor = -1
            return true
        }
        currentEntry = null
        currentText = null
        return false
    }

    override fun seekCeil(term: String): SeekStatus {
        val entries = allProvider()
        if (entries.isEmpty()) {
            currentEntry = null
            currentText = null
            cursor = -1
            return SeekStatus.END
        }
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
                    cursor = mid
                    currentEntry = entries[mid]
                    currentText = entries[mid].term.decodeToString()
                    return SeekStatus.FOUND
                }
            }
        }
        if (lo >= entries.size) {
            cursor = entries.size
            currentEntry = null
            currentText = null
            return SeekStatus.END
        }
        cursor = lo
        currentEntry = entries[lo]
        currentText = entries[lo].term.decodeToString()
        return SeekStatus.NOT_FOUND
    }

    override fun next(): String? {
        val entries = allProvider()
        val nextIdx = if (cursor >= 0) {
            cursor + 1
        } else {
            val existing = currentEntry
            if (existing == null) {
                0
            } else {
                // Locate position of seekExact result so next() continues sequentially.
                findIndex(entries, existing.term) + 1
            }
        }
        if (nextIdx >= entries.size) {
            cursor = entries.size
            currentEntry = null
            currentText = null
            return null
        }
        cursor = nextIdx
        val entry = entries[nextIdx]
        currentEntry = entry
        val text = entry.term.decodeToString()
        currentText = text
        return text
    }

    override fun term(): String =
        currentText ?: throw IllegalStateException("TermsEnum is not positioned")

    override fun docFreq(): Int =
        currentEntry?.state?.docFreq ?: throw IllegalStateException("TermsEnum is not positioned")

    override fun totalTermFreq(): Long =
        currentEntry?.state?.totalTermFreq ?: throw IllegalStateException("TermsEnum is not positioned")

    override fun postings(flags: Int): PostingsEnum {
        val entry = currentEntry ?: throw IllegalStateException("TermsEnum is not positioned")
        val decoded = blockTree.postings.postings(fieldTerms.field, entry.state)
        return NativeV1PostingsEnum(decoded, fieldTerms.field)
    }

    private fun findIndex(entries: List<TermEntry>, target: ByteArray): Int {
        var lo = 0
        var hi = entries.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = TrieWriter.compareUnsigned(entries[mid].term, target)
            when {
                cmp < 0 -> lo = mid + 1
                cmp > 0 -> hi = mid - 1
                else -> return mid
            }
        }
        return -1
    }
}

private class NativeV1PostingsEnum(
    private val data: TermPostings,
    private val field: ApacheFieldInfo,
) : PostingsEnum() {
    private val docs = data.docs
    private val freqs = data.freqs
    private val positions = data.positions
    private val starts = data.startOffsets
    private val ends = data.endOffsets

    private var docIdx = -1
    private var doc = -1
    private var posCursor = 0
    private var posEndForDoc = 0
    private var curStart = -1
    private var curEnd = -1

    override fun docID(): Int = doc

    override fun freq(): Int = if (freqs != null && docIdx in docs.indices) freqs[docIdx] else 1

    override fun nextDoc(): Int {
        val next = docIdx + 1
        if (next >= docs.size) {
            docIdx = docs.size
            doc = NO_MORE_DOCS
            return doc
        }
        advancePosCursorTo(next)
        docIdx = next
        doc = docs[next]
        return doc
    }

    override fun advance(target: Int): Int {
        if (docIdx >= docs.size) return NO_MORE_DOCS
        if (doc >= target) return doc
        var lo = docIdx + 1
        var hi = docs.size - 1
        var hit = docs.size
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (docs[mid] >= target) {
                hit = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        if (hit >= docs.size) {
            docIdx = docs.size
            doc = NO_MORE_DOCS
            return doc
        }
        advancePosCursorTo(hit)
        docIdx = hit
        doc = docs[hit]
        return doc
    }

    override fun nextPosition(): Int {
        val posArr = positions ?: return -1
        if (posCursor >= posEndForDoc) return -1
        val p = posArr[posCursor]
        curStart = starts?.get(posCursor) ?: -1
        curEnd = ends?.get(posCursor) ?: -1
        posCursor++
        return p
    }

    override fun startOffset(): Int = if (field.indexOptions.hasOffsets) curStart else -1

    override fun endOffset(): Int = if (field.indexOptions.hasOffsets) curEnd else -1

    override fun cost(): Long = docs.size.toLong()

    private fun advancePosCursorTo(targetDocIdx: Int) {
        if (positions == null || freqs == null) return
        var p = posEndForDoc
        for (i in (docIdx + 1).coerceAtLeast(0) until targetDocIdx) {
            p += freqs[i]
        }
        posCursor = p
        posEndForDoc = p + freqs[targetDocIdx]
        curStart = -1
        curEnd = -1
    }
}

private class NativeV1NormsDocValues(private val norms: FieldNorms) : NumericDocValues() {
    private var cursor = -1

    override fun docID(): Int = when {
        cursor < 0 -> -1
        cursor >= norms.docs.size -> NO_MORE_DOCS
        else -> norms.docs[cursor]
    }

    override fun nextDoc(): Int {
        cursor++
        return docID()
    }

    override fun advance(target: Int): Int {
        advanceExact(target)
        return docID()
    }

    override fun advanceExact(target: Int): Boolean {
        var lo = cursor.coerceAtLeast(0)
        var hi = norms.docs.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val d = norms.docs[mid]
            when {
                d < target -> lo = mid + 1
                d > target -> hi = mid - 1
                else -> {
                    cursor = mid
                    return true
                }
            }
        }
        cursor = lo
        return false
    }

    override fun longValue(): Long = norms.values[cursor]

    override fun cost(): Long = norms.docs.size.toLong()
}

private fun List<com.oddlyclever.kucene.store.index.SegmentTermPosting>.toLucene10Postings(
    field: ApacheFieldInfo,
): TermPostings {
    val docCount = size
    val docs = IntArray(docCount)
    val hasFreqs = field.indexOptions.hasFreqs
    val hasPositions = field.indexOptions.hasPositions
    val hasOffsets = field.indexOptions.hasOffsets
    val freqs = if (hasFreqs) IntArray(docCount) else null
    var totalOccurrences = 0
    for (i in indices) {
        val p = this[i]
        docs[i] = p.docId
        if (freqs != null) freqs[i] = p.freq
        totalOccurrences += p.freq
    }
    if (!hasPositions) {
        return TermPostings(docs, freqs, null, null, null, null)
    }
    val positions = IntArray(totalOccurrences)
    val starts = if (hasOffsets) IntArray(totalOccurrences) else null
    val ends = if (hasOffsets) IntArray(totalOccurrences) else null
    var outIdx = 0
    for (p in this) {
        for (j in 0 until p.freq) {
            positions[outIdx] = p.positions[j]
            if (starts != null && ends != null) {
                starts[outIdx] = if (j < p.startOffsets.size) p.startOffsets[j] else 0
                ends[outIdx] = if (j < p.endOffsets.size) p.endOffsets[j] else 0
            }
            outIdx++
        }
    }
    return TermPostings(docs, freqs, positions, starts, ends, null)
}

private fun StoreFieldInfo.toApache(attributes: Map<String, String>): ApacheFieldInfo = ApacheFieldInfo(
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
    docValuesSkipIndex = DocValuesSkipIndexType.None,
    docValuesGen = -1L,
    attributes = attributes,
    vectorDimension = vectorDimension,
    vectorEncoding = when (vectorEncoding) {
        StoreVectorEncoding.BYTE -> ApacheVectorEncoding.Byte
        StoreVectorEncoding.FLOAT32 -> ApacheVectorEncoding.Float32
        StoreVectorEncoding.FLOAT16 -> ApacheVectorEncoding.Float16
    },
    vectorSimilarity = when (vectorSimilarity) {
        VectorSimilarityKind.EUCLIDEAN -> ApacheVectorSimilarity.Euclidean
        VectorSimilarityKind.DOT_PRODUCT -> ApacheVectorSimilarity.DotProduct
        VectorSimilarityKind.COSINE -> ApacheVectorSimilarity.Cosine
        VectorSimilarityKind.MAXIMUM_INNER_PRODUCT -> ApacheVectorSimilarity.MaximumInnerProduct
    },
)

private fun ApacheFieldInfo.toStore(): StoreFieldInfo = StoreFieldInfo(
    name = name,
    number = number,
    indexOptions = when (indexOptions) {
        ApacheIndexOptions.None -> StoreIndexOptions.NONE
        ApacheIndexOptions.Docs -> StoreIndexOptions.DOCS
        ApacheIndexOptions.DocsAndFreqs, ApacheIndexOptions.DocsAndCustomFreqs -> StoreIndexOptions.DOCS_AND_FREQS
        ApacheIndexOptions.DocsAndFreqsAndPositions -> StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS
        ApacheIndexOptions.DocsAndFreqsAndPositionsAndOffsets -> StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
    },
    storeTermVector = storeTermVectors,
    omitNorms = omitNorms,
    storePayloads = storePayloads,
    docValuesType = when (docValuesType) {
        ApacheDocValuesType.None -> StoreDocValuesType.NONE
        ApacheDocValuesType.Numeric -> StoreDocValuesType.NUMERIC
        ApacheDocValuesType.Binary -> StoreDocValuesType.BINARY
        ApacheDocValuesType.Sorted -> StoreDocValuesType.SORTED
        ApacheDocValuesType.SortedNumeric -> StoreDocValuesType.SORTED_NUMERIC
        ApacheDocValuesType.SortedSet -> StoreDocValuesType.SORTED_SET
    },
    vectorDimension = vectorDimension,
    vectorEncoding = when (vectorEncoding) {
        ApacheVectorEncoding.Byte -> StoreVectorEncoding.BYTE
        ApacheVectorEncoding.Float32 -> StoreVectorEncoding.FLOAT32
        ApacheVectorEncoding.Float16 -> StoreVectorEncoding.FLOAT16
    },
    vectorSimilarity = when (vectorSimilarity) {
        ApacheVectorSimilarity.Euclidean -> VectorSimilarityKind.EUCLIDEAN
        ApacheVectorSimilarity.DotProduct -> VectorSimilarityKind.DOT_PRODUCT
        ApacheVectorSimilarity.Cosine -> VectorSimilarityKind.COSINE
        ApacheVectorSimilarity.MaximumInnerProduct -> VectorSimilarityKind.MAXIMUM_INNER_PRODUCT
    },
    attributes = attributes,
)

private fun StoreStoredValue.toApache(): ApacheStoredValue = when (this) {
    is StoreStoredValue.Text -> ApacheStoredValue.Text(value)
    is StoreStoredValue.Binary -> ApacheStoredValue.Bytes(value)
    is StoreStoredValue.IntVal -> ApacheStoredValue.IntValue(value)
    is StoreStoredValue.LongVal -> ApacheStoredValue.LongValue(value)
    is StoreStoredValue.FloatVal -> ApacheStoredValue.FloatValue(value)
    is StoreStoredValue.DoubleVal -> ApacheStoredValue.DoubleValue(value)
}

private fun ApacheStoredValue.toStore(): StoreStoredValue = when (this) {
    is ApacheStoredValue.Text -> StoreStoredValue.Text(value)
    is ApacheStoredValue.Bytes -> StoreStoredValue.Binary(value)
    is ApacheStoredValue.IntValue -> StoreStoredValue.IntVal(value)
    is ApacheStoredValue.LongValue -> StoreStoredValue.LongVal(value)
    is ApacheStoredValue.FloatValue -> StoreStoredValue.FloatVal(value)
    is ApacheStoredValue.DoubleValue -> StoreStoredValue.DoubleVal(value)
}
