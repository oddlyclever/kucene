package com.oddlyclever.kucene.nativeformat

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.BinaryDocValuesField
import com.oddlyclever.kucene.DoubleDocValuesField
import com.oddlyclever.kucene.DoublePointField
import com.oddlyclever.kucene.FloatDocValuesField
import com.oddlyclever.kucene.IntPointField
import com.oddlyclever.kucene.KnnByteVectorField
import com.oddlyclever.kucene.KnnFloatVectorField
import com.oddlyclever.kucene.LatLonDocValuesField
import com.oddlyclever.kucene.LatLonPointField
import com.oddlyclever.kucene.LongPointField
import com.oddlyclever.kucene.NumericDocValuesField
import com.oddlyclever.kucene.PackedPointField
import com.oddlyclever.kucene.SortedDocValuesField
import com.oddlyclever.kucene.SortedNumericDocValuesField
import com.oddlyclever.kucene.SortedSetDocValuesField
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.XYDocValuesField
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.LiveDocs
import com.oddlyclever.kucene.compat.lucene.Lucene90LiveDocsFormat
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.DirectoryLock
import com.oddlyclever.kucene.store.StoreException
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentTermPosting
import com.oddlyclever.kucene.store.index.SegmentWriteData
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind

/**
 * Configuration for [NativeIndexWriter].
 */
public data class NativeIndexWriterConfig(
    public val codec: NativeSegmentCodec,
    public val registry: NativeCodecRegistry = NativeCodecRegistry(listOf(codec)),
    public val analyzer: Analyzer = StandardAnalyzer,
    public val maxBufferedDocs: Int = 1_000,
    public val mergePolicy: TieredMergePolicy = TieredMergePolicy(),
    public val indexOffsets: Boolean = true,
) {
    init {
        require(maxBufferedDocs >= 1) { "maxBufferedDocs must be >= 1: $maxBufferedDocs" }
    }
}

/**
 * End-to-end indexing writer targeting Kucene's native single-file `.kseg` format.
 *
 * Holds an exclusive `write.lock` in [directory], buffers incoming documents in RAM, flushes
 * immutable `.kseg` segments, tracks deletions in generational `.liv` bitsets, runs tiered merges,
 * and commits atomically via two-phase `pending_segments_N` -> `segments_N` swaps compatible with
 * filesystem and OPFS container durability.
 *
 * Callers must call [commit] to persist buffered changes; [close] discards uncommitted buffered
 * work (and rolls back any prepared but unfinished commit) before releasing `write.lock`.
 */
public class NativeIndexWriter(
    private val directory: Directory,
    private val config: NativeIndexWriterConfig,
) : AutoCloseable {
    private val writeLock: DirectoryLock = directory.obtainLock("write.lock")
    private var segmentInfos: SegmentInfos
    private var hasCommittedSegments: Boolean
    private val uncommittedFiles = LinkedHashSet<String>()
    private var pendingCommitFiles = emptySet<String>()
    private var closed = false

    // RAM DocumentWriterPerThread buffer state
    private val bufferedFields = LinkedHashMap<String, MutableFieldSchema>()
    private val bufferedPostings = LinkedHashMap<String, LinkedHashMap<String, MutableList<MutableOccurrence>>>()
    private val bufferedDocTermLengths = LinkedHashMap<String, ArrayList<Int>>()
    private val bufferedStoredDocs = ArrayList<StoredDocument>()
    private val bufferedVectors = LinkedHashMap<String, ArrayList<Pair<Int, FloatArray>>>()
    private var bufferedDocDeleted = BooleanArray(64)
    private var bufferedDocCount = 0

    // Deletes queued for previously flushed segments in segmentInfos
    private val pendingSegmentDeletes = ArrayList<Pair<String, String>>()

    init {
        val existingFiles = directory.listAll()
        val latestGen = SegmentInfos.lastCommitGeneration(existingFiles)
        if (latestGen != -1L) {
            segmentInfos = SegmentInfos.readLatestCommit(
                directory,
                config.registry.segmentInfoReader,
                maxFormat = SegmentInfos.VERSION_10_6,
            )
            hasCommittedSegments = true
        } else {
            segmentInfos = SegmentInfos(indexCreatedVersionMajor = 10).apply {
                version = 1L
                counter = 0L
            }
            hasCommittedSegments = false
        }
    }

    /** Adds [document] with optional dense float [vectors] to the index, auto-flushing at capacity. */
    public fun addDocument(
        document: Document,
        vectors: Map<String, FloatArray> = emptyMap(),
        vectorSimilarity: Map<String, VectorSimilarityKind> = emptyMap(),
    ) {
        checkOpen()
        writeLock.ensureValid()

        val docId = bufferedDocCount
        if (docId >= bufferedDocDeleted.size) {
            bufferedDocDeleted = bufferedDocDeleted.copyOf(bufferedDocDeleted.size * 2)
        }
        bufferedDocDeleted[docId] = false
        bufferedDocCount++

        val storedEntries = ArrayList<StoredFieldEntry>()
        val positionOffsetsByField = HashMap<String, Int>()
        val charOffsetsByField = HashMap<String, Int>()
        val docLengthsByField = HashMap<String, Int>()

        for (field in document.fields) {
            when (field) {
                is TextField -> {
                    val schema = bufferedFields.getOrPut(field.name) {
                        MutableFieldSchema(field.name, bufferedFields.size)
                    }
                    val targetOpts = if (config.indexOffsets) {
                        IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
                    } else {
                        IndexOptions.DOCS_AND_FREQS_AND_POSITIONS
                    }
                    schema.upgradeIndexOptions(targetOpts, omitNorms = false)

                    val tokens = config.analyzer.tokenize(field.name, field.value)
                    val basePos = positionOffsetsByField[field.name] ?: 0
                    val baseChar = charOffsetsByField[field.name] ?: 0
                    val fieldTermMap = bufferedPostings.getOrPut(field.name) { LinkedHashMap() }
                    var maxPos = -1
                    var lastPos = Int.MIN_VALUE
                    var overlaps = 0
                    for (tok in tokens) {
                        val pos = basePos + tok.position
                        if (pos == lastPos) overlaps++
                        lastPos = pos
                        if (tok.position > maxPos) maxPos = tok.position
                        fieldTermMap.getOrPut(tok.term) { ArrayList() } += MutableOccurrence(
                            docId = docId,
                            position = pos,
                            startOffset = baseChar + tok.startOffset,
                            endOffset = baseChar + tok.endOffset,
                        )
                    }
                    positionOffsetsByField[field.name] = basePos + maxPos + 1
                    charOffsetsByField[field.name] = baseChar + field.value.length + 1
                    docLengthsByField[field.name] = (docLengthsByField[field.name] ?: 0) + (tokens.size - overlaps)

                    if (field.stored) {
                        storedEntries += StoredFieldEntry(field.name, StoredValue.Text(field.value))
                    }
                }
                is StringField -> {
                    val schema = bufferedFields.getOrPut(field.name) {
                        MutableFieldSchema(field.name, bufferedFields.size)
                    }
                    schema.upgradeIndexOptions(IndexOptions.DOCS, omitNorms = true)
                    val fieldTermMap = bufferedPostings.getOrPut(field.name) { LinkedHashMap() }
                    fieldTermMap.getOrPut(field.value) { ArrayList() } += MutableOccurrence(
                        docId = docId,
                        position = 0,
                        startOffset = 0,
                        endOffset = 0,
                    )
                    if (field.stored) {
                        storedEntries += StoredFieldEntry(field.name, StoredValue.Text(field.value))
                    }
                }
                is StoredField -> {
                    bufferedFields.getOrPut(field.name) {
                        MutableFieldSchema(field.name, bufferedFields.size)
                    }
                    storedEntries += StoredFieldEntry(field.name, StoredValue.Text(field.value))
                }
                is IntPointField,
                is LongPointField,
                is DoublePointField,
                is LatLonPointField,
                is NumericDocValuesField,
                is FloatDocValuesField,
                is DoubleDocValuesField,
                is SortedDocValuesField,
                is SortedSetDocValuesField,
                is BinaryDocValuesField,
                // The native format stores neither packed points nor multi-valued/binary doc values.
                is PackedPointField,
                is SortedNumericDocValuesField,
                is LatLonDocValuesField,
                is XYDocValuesField,
                is KnnFloatVectorField,
                is KnnByteVectorField,
                -> Unit
            }
        }

        // Extend norm length lists to match bufferedDocCount for indexed fields.
        for ((fieldName, len) in docLengthsByField) {
            val lengths = bufferedDocTermLengths.getOrPut(fieldName) { ArrayList() }
            while (lengths.size < docId) lengths += 0
            lengths += len
        }
        for (lengths in bufferedDocTermLengths.values) {
            while (lengths.size < bufferedDocCount) lengths += 0
        }

        bufferedStoredDocs += StoredDocument(storedEntries)

        for ((fieldName, vec) in vectors) {
            require(vec.isNotEmpty()) { "Vector for '$fieldName' cannot be empty" }
            val sim = vectorSimilarity[fieldName] ?: VectorSimilarityKind.COSINE
            val schema = bufferedFields.getOrPut(fieldName) {
                MutableFieldSchema(fieldName, bufferedFields.size).apply {
                    this.omitNorms = true
                }
            }
            if (schema.vectorDimension == 0) {
                schema.vectorDimension = vec.size
                schema.vectorEncoding = VectorEncoding.FLOAT32
                schema.vectorSimilarity = sim
                if (schema.indexOptions == IndexOptions.NONE) {
                    schema.omitNorms = true
                }
            } else {
                require(schema.vectorDimension == vec.size) {
                    "Vector dimension mismatch for '$fieldName': expected ${schema.vectorDimension}, got ${vec.size}"
                }
            }
            bufferedVectors.getOrPut(fieldName) { ArrayList() } += docId to vec.copyOf()
        }

        if (bufferedDocCount >= config.maxBufferedDocs) {
            flush()
        }
    }

    /** Marks all documents currently matching exact `(field, term)` as deleted. */
    public fun deleteDocuments(field: String, term: String) {
        checkOpen()
        writeLock.ensureValid()

        // Mark matching docs in the active RAM buffer immediately so subsequent adds in the same batch survive.
        val occs = bufferedPostings[field]?.get(term)
        if (occs != null) {
            for (occ in occs) {
                if (occ.docId < bufferedDocCount) {
                    bufferedDocDeleted[occ.docId] = true
                }
            }
        }

        // Queue delete against already-flushed segments on disk.
        if (segmentInfos.segments.isNotEmpty()) {
            pendingSegmentDeletes += field to term
        }
    }

    /** Atomically deletes all documents matching `(idField, idTerm)` and adds [document]. */
    public fun updateDocument(
        idField: String,
        idTerm: String,
        document: Document,
        vectors: Map<String, FloatArray> = emptyMap(),
        vectorSimilarity: Map<String, VectorSimilarityKind> = emptyMap(),
    ) {
        deleteDocuments(idField, idTerm)
        addDocument(document, vectors, vectorSimilarity)
    }

    /**
     * Applies any pending deletes to existing flushed segments and flushes buffered documents in RAM
     * to a new immutable `.kseg` segment.
     */
    public fun flush() {
        checkOpen()
        writeLock.ensureValid()
        applyPendingSegmentDeletes()
        flushRamBuffer()
    }

    /** Consults [TieredMergePolicy] and merges selected segments into consolidated `.kseg` files. */
    public fun maybeMerge() {
        checkOpen()
        writeLock.ensureValid()
        flush()
        while (true) {
            val specs = config.mergePolicy.findMerges(segmentInfos.segments)
            if (specs.isEmpty()) break
            var mergedAny = false
            for (spec in specs) {
                if (executeMerge(spec)) mergedAny = true
            }
            if (!mergedAny) break
        }
    }

    /** Merges segments until at most [maxNumSegments] live segments remain and reclaims deletions. */
    public fun forceMerge(maxNumSegments: Int = 1) {
        checkOpen()
        writeLock.ensureValid()
        require(maxNumSegments >= 1) { "maxNumSegments must be >= 1: $maxNumSegments" }
        flush()
        val specs = config.mergePolicy.findForcedMerges(segmentInfos.segments, maxNumSegments)
        for (spec in specs) {
            executeMerge(spec)
        }
    }

    /**
     * Phase 1 of two-phase atomic commit: flushes, merges per policy, `sync`s new data files, and
     * writes + syncs `pending_segments_N` without making it visible to readers.
     */
    public fun prepareCommit(userData: Map<String, String> = emptyMap()) {
        checkOpen()
        writeLock.ensureValid()
        maybeMerge()
        val toSync = uncommittedFiles.filter { name ->
            runCatching { directory.fileLength(name) >= 0L }.getOrDefault(false)
        }
        if (toSync.isNotEmpty()) {
            directory.sync(toSync)
        }
        segmentInfos.userData = LinkedHashMap(userData)
        pendingCommitFiles = toSync.toSet()
        segmentInfos.prepareCommit(directory, SegmentInfos.VERSION_86, LuceneVersion.LUCENE_10_6_0)
    }

    /**
     * Phase 2 of two-phase atomic commit: atomically renames `pending_segments_N` -> `segments_N`,
     * syncs directory metadata, and deletes unreferenced obsolete files. Returns the committed
     * generation number.
     */
    public fun finishCommit(): Long {
        checkOpen()
        writeLock.ensureValid()
        segmentInfos.finishCommit(directory)
        hasCommittedSegments = true
        uncommittedFiles.removeAll(pendingCommitFiles)
        pendingCommitFiles = emptySet()
        pruneObsoleteFiles()
        return segmentInfos.generation
    }

    /** Runs [prepareCommit] followed by [finishCommit] and returns the committed generation number. */
    public fun commit(userData: Map<String, String> = emptyMap()): Long {
        prepareCommit(userData)
        return finishCommit()
    }

    /**
     * Abandons any pending commit, clears buffered documents and pending deletes, deletes uncommitted
     * files created since the last commit, and restores state from the last committed `segments_N`.
     */
    public fun rollback() {
        checkOpen()
        writeLock.ensureValid()
        segmentInfos.rollbackCommit(directory)
        pendingCommitFiles = emptySet()
        clearRamBuffer()
        pendingSegmentDeletes.clear()

        var deletedAny = false
        for (file in uncommittedFiles.toList()) {
            if (runCatching { directory.deleteFile(file) }.isSuccess) {
                deletedAny = true
            }
        }
        uncommittedFiles.clear()
        if (deletedAny) {
            directory.syncMetaData()
        }

        val latestGen = SegmentInfos.lastCommitGeneration(directory.listAll())
        if (latestGen != -1L) {
            segmentInfos = SegmentInfos.readLatestCommit(
                directory,
                config.registry.segmentInfoReader,
                maxFormat = SegmentInfos.VERSION_10_6,
            )
            hasCommittedSegments = true
        } else {
            segmentInfos = SegmentInfos(indexCreatedVersionMajor = 10).apply {
                version = 1L
                counter = 0L
            }
            hasCommittedSegments = false
        }
    }

    /** Number of committed + flushed segments currently tracked by this writer (excluding RAM). */
    public fun flushedSegmentCount(): Int = segmentInfos.segments.size

    /** Total live document count across flushed segments and non-deleted RAM-buffered docs. */
    public fun numDocs(): Int {
        val flushed = segmentInfos.segments.sumOf { (it.info.maxDoc - it.delCount - it.softDelCount).coerceAtLeast(0) }
        var ramLive = 0
        for (i in 0 until bufferedDocCount) {
            if (!bufferedDocDeleted[i]) ramLive++
        }
        return flushed + ramLive
    }

    override fun close() {
        if (closed) return
        var err: Throwable? = null
        try {
            rollback()
        } catch (t: Throwable) {
            err = t
        }
        closed = true
        try {
            writeLock.close()
        } catch (t: Throwable) {
            if (err == null) err = t else err.addSuppressed(t)
        }
        if (err != null) throw err
    }

    private fun applyPendingSegmentDeletes() {
        if (pendingSegmentDeletes.isEmpty()) return
        val deletesSnapshot = pendingSegmentDeletes.toList()
        pendingSegmentDeletes.clear()

        val updated = ArrayList<SegmentCommitInfo>(segmentInfos.segments.size)
        var changed = false
        for (commit in segmentInfos.segments) {
            val liveDocs = if (commit.delGen != -1L) {
                Lucene90LiveDocsFormat.read(directory, commit)
            } else {
                LiveDocs(commit.info.maxDoc)
            }
            var newlyDeleted = 0
            val liveBits = LiveDocsBitsAdapter(liveDocs)
            config.registry.codecFor(commit.info.codecName)
                .openLeafReader(directory, commit, liveBits)
                .use { leaf ->
                    val deletesByField = deletesSnapshot.groupBy({ it.first }, { it.second })
                    for ((fieldName, terms) in deletesByField) {
                        val fieldTerms = leaf.terms(fieldName) ?: continue
                        val te = fieldTerms.iterator()
                        for (term in terms) {
                            if (!te.seekExact(term)) continue
                            val postings = te.postings(PostingsEnum.NONE)
                            while (true) {
                                val doc = postings.nextDoc()
                                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                                if (liveDocs.isLive(doc)) {
                                    liveDocs.delete(doc)
                                    newlyDeleted++
                                }
                            }
                        }
                    }
                }
            if (newlyDeleted > 0) {
                changed = true
                val totalDel = liveDocs.deletedCount
                if (totalDel == commit.info.maxDoc) {
                    // Drop fully deleted segment; obsolete files cleaned on finishCommit().
                    continue
                }
                val nextDelGen = if (commit.delGen == -1L) 1L else commit.delGen + 1L
                val livName = Lucene90LiveDocsFormat.write(directory, commit.info, liveDocs, nextDelGen)
                uncommittedFiles += livName
                updated += SegmentCommitInfo(
                    info = commit.info,
                    delCount = totalDel,
                    softDelCount = commit.softDelCount,
                    delGen = nextDelGen,
                    fieldInfosGen = commit.fieldInfosGen,
                    docValuesGen = commit.docValuesGen,
                    id = IndexFileNames.randomId(),
                    fieldInfosFiles = commit.fieldInfosFiles,
                    docValuesUpdatesFiles = commit.docValuesUpdatesFiles,
                    docValuesOverlays = commit.docValuesOverlays,
                )
            } else {
                updated += commit
            }
        }
        if (changed) {
            segmentInfos.segments.clear()
            segmentInfos.segments.addAll(updated)
            segmentInfos.version++
        }
    }

    private fun flushRamBuffer() {
        if (bufferedDocCount == 0) return

        // Map surviving non-deleted buffered docIds -> dense 0 until liveCount
        val docRemap = IntArray(bufferedDocCount) { -1 }
        var liveCount = 0
        for (d in 0 until bufferedDocCount) {
            if (!bufferedDocDeleted[d]) {
                docRemap[d] = liveCount++
            }
        }
        if (liveCount == 0) {
            clearRamBuffer()
            return
        }

        val sortedFields = bufferedFields.values.sortedBy { it.name }
        val fieldInfosList = ArrayList<FieldInfo>(sortedFields.size)
        for ((newNumber, schema) in sortedFields.withIndex()) {
            fieldInfosList += FieldInfo(
                name = schema.name,
                number = newNumber,
                indexOptions = schema.indexOptions,
                storeTermVector = false,
                omitNorms = schema.omitNorms,
                storePayloads = false,
                vectorDimension = schema.vectorDimension,
                vectorEncoding = schema.vectorEncoding,
                vectorSimilarity = schema.vectorSimilarity,
            )
        }
        val fieldInfos = FieldInfos(fieldInfosList)

        val storedDocsOut = ArrayList<StoredDocument>(liveCount)
        for (oldDoc in 0 until bufferedDocCount) {
            if (docRemap[oldDoc] != -1) {
                storedDocsOut += bufferedStoredDocs[oldDoc]
            }
        }

        val normsOut = LinkedHashMap<String, LongArray>()
        for (fi in fieldInfosList) {
            if (!fi.hasNorms) continue
            val rawLengths = bufferedDocTermLengths[fi.name] ?: continue
            val norms = LongArray(liveCount)
            for (oldDoc in 0 until bufferedDocCount) {
                val newDoc = docRemap[oldDoc]
                if (newDoc == -1) continue
                val len = if (oldDoc < rawLengths.size) rawLengths[oldDoc] else 0
                if (len > 0) {
                    norms[newDoc] = (smallFloatIntToByte4(len).toInt() and 0xFF).toLong()
                }
            }
            normsOut[fi.name] = norms
        }

        val termsOut = LinkedHashMap<String, Map<String, List<SegmentTermPosting>>>()
        for (fi in fieldInfosList) {
            if (fi.indexOptions == IndexOptions.NONE) continue
            val rawTermMap = bufferedPostings[fi.name] ?: continue
            val sortedTerms = rawTermMap.entries.sortedWith { a, b ->
                TrieWriter.compareUnsigned(a.key.encodeToByteArray(), b.key.encodeToByteArray())
            }
            val fieldOut = LinkedHashMap<String, List<SegmentTermPosting>>(sortedTerms.size)
            for ((term, occs) in sortedTerms) {
                val byDoc = LinkedHashMap<Int, MutableList<MutableOccurrence>>()
                for (occ in occs) {
                    val newDoc = docRemap[occ.docId]
                    if (newDoc == -1) continue
                    byDoc.getOrPut(newDoc) { ArrayList() } += occ
                }
                if (byDoc.isEmpty()) continue
                val postings = ArrayList<SegmentTermPosting>(byDoc.size)
                for ((doc, docOccs) in byDoc.entries.sortedBy { it.key }) {
                    val freq = docOccs.size
                    val positions = if (fi.indexOptions.ordinal >= IndexOptions.DOCS_AND_FREQS_AND_POSITIONS.ordinal) {
                        IntArray(freq) { docOccs[it].position }
                    } else {
                        IntArray(0)
                    }
                    val starts = if (fi.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS) {
                        IntArray(freq) { docOccs[it].startOffset }
                    } else {
                        IntArray(0)
                    }
                    val ends = if (fi.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS) {
                        IntArray(freq) { docOccs[it].endOffset }
                    } else {
                        IntArray(0)
                    }
                    postings += SegmentTermPosting(doc, freq, positions, starts, ends)
                }
                fieldOut[term] = postings
            }
            if (fieldOut.isNotEmpty()) {
                termsOut[fi.name] = fieldOut
            }
        }

        val vectorsOut = LinkedHashMap<String, List<Pair<Int, FloatArray>>>()
        for ((fieldName, pairs) in bufferedVectors) {
            val remapped = ArrayList<Pair<Int, FloatArray>>(pairs.size)
            for ((oldDoc, vec) in pairs) {
                val newDoc = docRemap[oldDoc]
                if (newDoc != -1) remapped += newDoc to vec
            }
            if (remapped.isNotEmpty()) vectorsOut[fieldName] = remapped
        }

        val segName = nextUnusedSegmentName()
        val segId = IndexFileNames.randomId()
        val writeData = SegmentWriteData(
            segmentInfo = SegmentInfo(
                name = segName,
                id = segId,
                maxDoc = liveCount,
                codecName = config.codec.name,
                diagnostics = mapOf("source" to "flush"),
            ),
            fieldInfos = fieldInfos,
            termsByField = termsOut,
            normsByField = normsOut,
            storedDocuments = storedDocsOut,
            vectorsByField = vectorsOut,
        )
        val commitInfo = config.codec.writeNativeSegment(directory, writeData)
        uncommittedFiles += commitInfo.info.files
        segmentInfos.segments += commitInfo
        segmentInfos.version++
        clearRamBuffer()
    }

    private fun executeMerge(spec: MergeSpec): Boolean {
        val byName = segmentInfos.segments.associateBy { it.info.name }
        val sources = spec.segmentNames.mapNotNull { byName[it] }
        if (sources.isEmpty()) return false
        if (sources.size == 1 && sources[0].delCount == 0 && sources[0].softDelCount == 0) return false

        val openedLeaves = ArrayList<Pair<SegmentCommitInfo, LeafReader>>(sources.size)
        val docMaps = ArrayList<IntArray>(sources.size)
        var totalMergedLiveDocs = 0
        try {
            for (src in sources) {
                val liveBits: Bits? = if (src.delGen != -1L) {
                    LiveDocsBitsAdapter(Lucene90LiveDocsFormat.read(directory, src))
                } else {
                    null
                }
                val leaf = config.registry.codecFor(src.info.codecName)
                    .openLeafReader(directory, src, liveBits)
                openedLeaves += src to leaf

                val map = IntArray(leaf.maxDoc) { -1 }
                for (d in 0 until leaf.maxDoc) {
                    if (liveBits == null || liveBits.get(d)) {
                        map[d] = totalMergedLiveDocs++
                    }
                }
                docMaps += map
            }

            if (totalMergedLiveDocs == 0) {
                // Every document across merged segments was deleted; drop them cleanly.
                segmentInfos.segments.removeAll(sources.toSet())
                segmentInfos.version++
                return true
            }

            // Union field metadata across all source segments
            val mergedSchema = LinkedHashMap<String, FieldInfo>()
            for ((_, leaf) in openedLeaves) {
                for (fi in leaf.fieldInfos) {
                    val prev = mergedSchema[fi.name]
                    if (prev == null) {
                        mergedSchema[fi.name] = fi
                    } else {
                        val mergedOpts = if (fi.indexOptions.ordinal > prev.indexOptions.ordinal) {
                            fi.indexOptions
                        } else {
                            prev.indexOptions
                        }
                        mergedSchema[fi.name] = prev.copy(
                            indexOptions = mergedOpts,
                            omitNorms = prev.omitNorms && fi.omitNorms,
                            vectorDimension = maxOf(prev.vectorDimension, fi.vectorDimension),
                            vectorEncoding = if (fi.vectorDimension > 0) fi.vectorEncoding else prev.vectorEncoding,
                            vectorSimilarity = if (fi.vectorDimension > 0) fi.vectorSimilarity else prev.vectorSimilarity,
                        )
                    }
                }
            }
            val mergedFields = FieldInfos(
                mergedSchema.values.sortedBy { it.name }.mapIndexed { idx, fi -> fi.copy(number = idx) },
            )

            // Collect stored documents in segment order
            val mergedStored = ArrayList<StoredDocument>(totalMergedLiveDocs)
            for (idx in openedLeaves.indices) {
                val (_, leaf) = openedLeaves[idx]
                val map = docMaps[idx]
                val stored = leaf.storedFields()
                for (oldDoc in 0 until leaf.maxDoc) {
                    if (map[oldDoc] != -1) {
                        mergedStored += stored.document(oldDoc)
                    }
                }
            }

            // Collect norms
            val mergedNorms = LinkedHashMap<String, LongArray>()
            for (fi in mergedFields) {
                if (!fi.hasNorms) continue
                val normsArr = LongArray(totalMergedLiveDocs)
                var hasAny = false
                for (idx in openedLeaves.indices) {
                    val (_, leaf) = openedLeaves[idx]
                    val map = docMaps[idx]
                    val ndv = leaf.norms(fi.name) ?: continue
                    for (oldDoc in 0 until leaf.maxDoc) {
                        val newDoc = map[oldDoc]
                        if (newDoc != -1 && ndv.advanceExact(oldDoc)) {
                            val v = ndv.longValue()
                            normsArr[newDoc] = v
                            if (v != 0L) hasAny = true
                        }
                    }
                }
                if (hasAny) mergedNorms[fi.name] = normsArr
            }

            // Merge terms and postings cleanly
            val mergedTerms = LinkedHashMap<String, Map<String, List<SegmentTermPosting>>>()
            for (fi in mergedFields) {
                if (fi.indexOptions == IndexOptions.NONE) continue
                val wantPositions = fi.indexOptions.ordinal >= IndexOptions.DOCS_AND_FREQS_AND_POSITIONS.ordinal
                val wantOffsets = fi.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
                val postingsFlags = when {
                    wantOffsets -> PostingsEnum.ALL
                    wantPositions -> PostingsEnum.POSITIONS
                    fi.indexOptions != IndexOptions.DOCS -> PostingsEnum.FREQS
                    else -> PostingsEnum.NONE
                }

                val termAccumulator = LinkedHashMap<String, MutableList<SegmentTermPosting>>()
                for (idx in openedLeaves.indices) {
                    val (_, leaf) = openedLeaves[idx]
                    val map = docMaps[idx]
                    val terms = leaf.terms(fi.name) ?: continue
                    val te = terms.iterator()
                    while (true) {
                        val t = te.next() ?: break
                        val list = termAccumulator.getOrPut(t) { ArrayList() }
                        val pe = te.postings(postingsFlags)
                        while (true) {
                            val oldDoc = pe.nextDoc()
                            if (oldDoc == DocIdSetIterator.NO_MORE_DOCS) break
                            val newDoc = map[oldDoc]
                            if (newDoc == -1) continue
                            val freq = pe.freq()
                            val positions = if (wantPositions) IntArray(freq) else IntArray(0)
                            val starts = if (wantOffsets) IntArray(freq) else IntArray(0)
                            val ends = if (wantOffsets) IntArray(freq) else IntArray(0)
                            if (wantPositions) {
                                for (p in 0 until freq) {
                                    positions[p] = pe.nextPosition()
                                    if (wantOffsets) {
                                        starts[p] = pe.startOffset()
                                        ends[p] = pe.endOffset()
                                    }
                                }
                            }
                            list += SegmentTermPosting(newDoc, freq, positions, starts, ends)
                        }
                    }
                }
                val nonEmptySorted = termAccumulator.entries
                    .filter { it.value.isNotEmpty() }
                    .sortedWith { a, b -> TrieWriter.compareUnsigned(a.key.encodeToByteArray(), b.key.encodeToByteArray()) }
                    .associate { it.key to it.value }
                if (nonEmptySorted.isNotEmpty()) mergedTerms[fi.name] = nonEmptySorted
            }

            // Rebuild vector map only when vector fields exist in the unioned schema
            val mergedVectors = LinkedHashMap<String, List<Pair<Int, FloatArray>>>()
            for (fi in mergedFields) {
                if (!fi.hasVectors) continue
                val vecsList = ArrayList<Pair<Int, FloatArray>>()
                for (idx in openedLeaves.indices) {
                    val (_, leaf) = openedLeaves[idx]
                    val map = docMaps[idx]
                    val fvv = leaf.floatVectorValues(fi.name) ?: continue
                    for (ord in 0 until fvv.size()) {
                        val newDoc = map[fvv.ordToDoc(ord)]
                        if (newDoc != -1) {
                            vecsList += newDoc to fvv.vectorValue(ord).copyOf()
                        }
                    }
                }
                if (vecsList.isNotEmpty()) mergedVectors[fi.name] = vecsList
            }

            val mergedName = nextUnusedSegmentName()
            val mergedId = IndexFileNames.randomId()
            val mergedWriteData = SegmentWriteData(
                segmentInfo = SegmentInfo(
                    name = mergedName,
                    id = mergedId,
                    maxDoc = totalMergedLiveDocs,
                    codecName = config.codec.name,
                    diagnostics = mapOf("source" to "merge"),
                ),
                fieldInfos = mergedFields,
                termsByField = mergedTerms,
                normsByField = mergedNorms,
                storedDocuments = mergedStored,
                vectorsByField = mergedVectors,
            )
            val mergedCommit = config.codec.writeNativeSegment(directory, mergedWriteData)
            uncommittedFiles += mergedCommit.info.files

            val srcSet = sources.toSet()
            val insertIdx = segmentInfos.segments.indexOfFirst { it in srcSet }
            segmentInfos.segments.removeAll(srcSet)
            segmentInfos.segments.add(insertIdx.coerceAtLeast(0), mergedCommit)
            segmentInfos.version++
            return true
        } finally {
            for ((_, leaf) in openedLeaves) {
                runCatching { leaf.close() }
            }
        }
    }

    private fun nextUnusedSegmentName(): String {
        val existing = directory.listAll().toSet()
        while (true) {
            val candidate = segmentInfos.newSegmentName()
            if (KsegFormat.segmentFileName(candidate) !in existing) {
                return candidate
            }
        }
    }

    private fun pruneObsoleteFiles() {
        val referenced = HashSet<String>()
        segmentInfos.segmentsFileName?.let { referenced += it }
        for (sci in segmentInfos.segments) {
            referenced += sci.info.files
            if (sci.delGen != -1L) {
                IndexFileNames.fileNameFromGeneration(sci.info.name, Lucene90LiveDocsFormat.EXTENSION, sci.delGen)?.let {
                    referenced += it
                }
            }
            referenced += sci.fieldInfosFiles
            for (files in sci.docValuesUpdatesFiles.values) referenced += files
        }

        for (file in directory.listAll()) {
            if (file == "write.lock" || file == "segments.gen") continue
            if (file !in referenced) {
                runCatching { directory.deleteFile(file) }
            }
        }
    }

    private fun clearRamBuffer() {
        bufferedFields.clear()
        bufferedPostings.clear()
        bufferedDocTermLengths.clear()
        bufferedStoredDocs.clear()
        bufferedVectors.clear()
        bufferedDocCount = 0
    }

    private fun checkOpen() {
        if (closed) throw StoreException("NativeIndexWriter is closed")
    }

    private class MutableOccurrence(
        val docId: Int,
        val position: Int,
        val startOffset: Int,
        val endOffset: Int,
    )

    private class MutableFieldSchema(
        val name: String,
        val number: Int,
    ) {
        var indexOptions: IndexOptions = IndexOptions.NONE
        var omitNorms: Boolean = true
        var vectorDimension: Int = 0
        var vectorEncoding: VectorEncoding = VectorEncoding.FLOAT32
        var vectorSimilarity: VectorSimilarityKind = VectorSimilarityKind.EUCLIDEAN

        fun upgradeIndexOptions(candidate: IndexOptions, omitNorms: Boolean) {
            if (candidate.ordinal > indexOptions.ordinal) {
                indexOptions = candidate
            }
            if (!omitNorms) {
                this.omitNorms = false
            }
        }
    }

    private companion object {
        private val MAX_INT4: Int = longToInt4(Int.MAX_VALUE.toLong())
        private val NUM_FREE_VALUES: Int = 255 - MAX_INT4

        private fun longToInt4(i: Long): Int {
            val numBits = 64 - i.countLeadingZeroBits()
            if (numBits < 4) return i.toInt()
            val shift = numBits - 4
            return ((i ushr shift).toInt() and 0x07) or ((shift + 1) shl 3)
        }

        private fun smallFloatIntToByte4(i: Int): Byte {
            require(i >= 0) { "Norm length must be non-negative: $i" }
            return if (i < NUM_FREE_VALUES) {
                i.toByte()
            } else {
                (NUM_FREE_VALUES + longToInt4((i - NUM_FREE_VALUES).toLong())).toByte()
            }
        }
    }
}
