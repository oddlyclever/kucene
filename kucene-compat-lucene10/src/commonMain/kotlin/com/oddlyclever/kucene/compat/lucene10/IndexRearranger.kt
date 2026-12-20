package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.index.BitSet
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.LeafReader

/**
 * Copies and rearranges a committed Lucene 10 index from [input] into [output] according to
 * [segmentSelectors], matching Apache Lucene's `org.apache.lucene.misc.index.IndexRearranger`.
 *
 * Each selector in [segmentSelectors] produces one segment in [output], ordered to match
 * [segmentSelectors]. Rearranging runs in three phases:
 * 1. Create one segment per selector in [segmentSelectors], treating all documents in [input]
 *    as live.
 * 2. Verify each selector matches at most one output segment and reorder segments in the commit
 *    to match [segmentSelectors].
 * 3. If [deletedDocsSelector] is provided, mark matching documents deleted in each rearranged
 *    segment without merging them away (discarding any segment in which every document is deleted).
 *
 * @property input Source index directory containing the committed index to rearrange.
 * @property output Destination directory receiving the rearranged index.
 * @property config Writer configuration applied when constructing rearranged segments.
 * @property segmentSelectors Per-segment document selectors defining output segment composition
 *   and order.
 * @property deletedDocsSelector Optional selector identifying documents to mark deleted after
 *   segments are built and ordered.
 */
public open class IndexRearranger(
    protected val input: Directory,
    protected val output: Directory,
    protected val config: Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(),
    protected val segmentSelectors: List<DocumentSelector>,
    protected val deletedDocsSelector: DocumentSelector? = null,
) {
    /** Selects documents within a single segment [LeafReader]. */
    public fun interface DocumentSelector {
        /**
         * Returns a [BitSet] of length `reader.maxDoc` whose set bits identify the documents
         * selected from [reader].
         */
        public fun getFilteredDocs(reader: LeafReader): BitSet
    }

    /** Executes the rearrange pipeline from [input] into [output] and commits the result. */
    public fun execute() {
        createRearrangedIndex()
        finalizeRearrange()
        applyDeletes()
    }

    private fun createRearrangedIndex() {
        // As Lucene's IndexRearranger: no merges, so each output segment keeps its selected documents.
        Lucene10IndexWriter(output, config.copy(mergePolicy = NoMergePolicy.INSTANCE)).use { writer ->
            writer.disableAutoMerges = true
            Lucene10IndexReader.open(input).use { reader ->
                val inputSegments = ArrayList<Pair<Int, Lucene10LeafReader>>(reader.segments.size)
                var globalBase = 0
                for (seg in reader.segments) {
                    inputSegments += globalBase to Lucene10LeafReader(seg)
                    globalBase += seg.maxDoc
                }
                for (selector in segmentSelectors) {
                    val bitsByBase = HashMap<Int, BitSet>(inputSegments.size)
                    for ((base, leaf) in inputSegments) {
                        bitsByBase[base] = selector.getFilteredDocs(leaf)
                    }
                    writer.addIndexesAsSingleSegment(
                        dirs = listOf(input),
                        ignoreSourceLiveDocs = true,
                    ) { base, localDoc ->
                        val bits = bitsByBase[base]
                        bits != null && localDoc < bits.length && bits.get(localDoc)
                    }
                }
            }
            writer.commit()
        }
    }

    private fun finalizeRearrange() {
        val ordered = ArrayList<SegmentCommitInfo>(segmentSelectors.size)
        Lucene10IndexReader.open(output).use { reader ->
            for (ds in segmentSelectors) {
                var foundLeaf = -1
                for ((ord, seg) in reader.segments.withIndex()) {
                    val leaf = Lucene10LeafReader(seg)
                    val docFound = ds.getFilteredDocs(leaf).nextSetBit(0)
                    if (docFound >= 0) {
                        if (foundLeaf != -1) {
                            throw IllegalStateException(
                                "Document selector $ds has matched more than 1 segments. Matched segments order: $foundLeaf, $ord",
                            )
                        }
                        foundLeaf = ord
                        ordered.add(seg.commit)
                    }
                }
            }
        }
        val sis = SegmentInfos.readLatestCommit(output, Lucene104Codec.segmentInfoReader)
        sis.segments.clear()
        sis.segments.addAll(ordered)
        sis.commit(output, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
    }

    private fun applyDeletes() {
        val selector = deletedDocsSelector ?: return
        // As Lucene's IndexRearranger: no merges, so each output segment keeps its selected documents.
        Lucene10IndexWriter(output, config.copy(mergePolicy = NoMergePolicy.INSTANCE)).use { writer ->
            writer.disableAutoMerges = true
            val deletesPerSegment = writer.openReader().use { reader ->
                reader.segments.map { seg ->
                    seg.commit.info.name to selector.getFilteredDocs(Lucene10LeafReader(seg))
                }
            }
            for ((segmentName, deletedBits) in deletesPerSegment) {
                writer.deleteSegmentDocs(
                    segmentName = segmentName,
                    deletedDocs = deletedBits,
                    dropIfAllDeleted = true,
                )
            }
            writer.commit()
        }
    }
}

/**
 * [IndexRearranger.DocumentSelector] identifying documents by unique keys stored in a binary
 * doc-values field, matching Apache Lucene's `org.apache.lucene.misc.index.BinaryDocValueSelector`.
 */
public class BinaryDocValueSelector(
    private val field: String,
    private val keySet: Set<BytesRef>,
) : IndexRearranger.DocumentSelector {

    /**
     * Convenience constructor accepting raw [ByteArray] keys (each copied into an immutable
     * [BytesRef] key entry).
     */
    public constructor(field: String, keys: Collection<ByteArray>) : this(
        field = field,
        keySet = keys.mapTo(HashSet(keys.size)) { BytesRef(it.copyOf()) },
    )

    override fun getFilteredDocs(reader: LeafReader): BitSet {
        val binaryDocValues = reader.binaryDocValues(field)
        val bits = FixedBitSet(reader.maxDoc)
        if (binaryDocValues == null) return bits
        for (docId in 0 until reader.maxDoc) {
            if (binaryDocValues.advanceExact(docId) && BytesRef(binaryDocValues.binaryValue()) in keySet) {
                bits.set(docId)
            }
        }
        return bits
    }

    public companion object {
        /**
         * Creates a selector matching every deleted document in the committed index at [directory],
         * keyed by the binary doc-values field [field].
         *
         * @throws IllegalStateException if a deleted document is missing a value in [field].
         */
        public fun createDeleteSelectorFromIndex(
            field: String,
            directory: Directory,
        ): IndexRearranger.DocumentSelector {
            val keySet = HashSet<BytesRef>()
            Lucene10IndexReader.open(directory).use { reader ->
                for (segment in reader.segments) {
                    val leaf = Lucene10LeafReader(segment)
                    val liveDocs = leaf.liveDocs ?: continue
                    val binaryDocValues = leaf.binaryDocValues(field)
                    for (docId in 0 until leaf.maxDoc) {
                        if (liveDocs.get(docId)) continue
                        if (binaryDocValues != null && binaryDocValues.advanceExact(docId)) {
                            keySet.add(BytesRef(binaryDocValues.binaryValue().copyOf()))
                        } else {
                            throw IllegalStateException("Document $docId doesn't have key $field")
                        }
                    }
                }
            }
            return BinaryDocValueSelector(field, keySet)
        }

        /**
         * Creates one selector per committed segment in [directory] matching that segment's
         * documents (both live and deleted) by [field], allowing [IndexRearranger] to reproduce the
         * index's segment geometry.
         *
         * @throws IllegalStateException if any document in a segment is missing a value in [field].
         */
        public fun createLiveSelectorsFromIndex(
            field: String,
            directory: Directory,
        ): List<IndexRearranger.DocumentSelector> {
            val selectors = ArrayList<IndexRearranger.DocumentSelector>()
            Lucene10IndexReader.open(directory).use { reader ->
                for (segment in reader.segments) {
                    val leaf = Lucene10LeafReader(segment)
                    val keySet = HashSet<BytesRef>()
                    val binaryDocValues = leaf.binaryDocValues(field)
                    for (docId in 0 until leaf.maxDoc) {
                        if (binaryDocValues != null && binaryDocValues.advanceExact(docId)) {
                            keySet.add(BytesRef(binaryDocValues.binaryValue().copyOf()))
                        } else {
                            throw IllegalStateException("Document $docId doesn't have key $field")
                        }
                    }
                    selectors.add(BinaryDocValueSelector(field, keySet))
                }
            }
            return selectors
        }
    }
}
