package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.SortMissingValue
import com.oddlyclever.kucene.compat.lucene.SortType
import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BPReorderingMergePolicyTest {

    private fun writeTwoSegmentClusteredIndex(
        dir: ByteArrayDirectory,
        docsPerSegment: Int,
        mergePolicy: MergePolicy,
        indexSort: List<IndexSortField>? = null,
    ): Lucene10IndexWriter {
        val groups = listOf(
            listOf("alpha", "apricot", "amber"),
            listOf("beta", "berry", "bronze"),
            listOf("gamma", "grape", "gold"),
            listOf("delta", "date", "diamond"),
        )
        val config = Lucene10IndexWriterConfig(
            maxBufferedDocs = docsPerSegment,
            segmentsPerTier = 10,
            maxMergeAtOnce = 10,
            indexSort = indexSort,
            mergePolicy = mergePolicy,
        )
        val writer = Lucene10IndexWriter(dir, config)
        val totalDocs = docsPerSegment * 2
        val assignment = IntArray(totalDocs) { it % groups.size }.apply {
            var state = 1234567L
            for (i in size - 1 downTo 1) {
                state = (state * 6364136223846793005L + 1442695040888963407L)
                val j = ((state ushr 32) and 0x7FFFFFFFL).toInt() % (i + 1)
                val tmp = this[i]
                this[i] = this[j]
                this[j] = tmp
            }
        }
        var docIdx = 0
        repeat(2) {
            repeat(docsPerSegment) {
                val grp = groups[assignment[docIdx]]
                val doc = Lucene10Document(
                    listOf(
                        IndexableField.Indexed("body", grp.mapIndexed { pos, t -> TokenOccurrence(t.encodeToByteArray(), pos) }),
                        IndexableField.Stored("id", StoredValue.IntValue(docIdx)),
                        IndexableField.DocValue.numeric("sort_id", (totalDocs - docIdx).toLong()),
                    ),
                )
                writer.addDocument(doc)
                docIdx++
            }
            writer.flush()
        }
        return writer
    }

    private fun sumLogGap(dir: ByteArrayDirectory, field: String): Double {
        var total = 0.0
        Lucene10IndexReader.open(dir).use { reader ->
            for (seg in reader.segments) {
                val leaf = Lucene10LeafReader(seg)
                val terms = leaf.terms(field) ?: continue
                val te = terms.iterator()
                while (te.next() != null) {
                    val pe = te.postings()
                    var prev = -1
                    while (true) {
                        val doc = pe.nextDoc()
                        if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                        if (prev >= 0) total += ln((doc - prev).toDouble()) / ln(2.0)
                        prev = doc
                    }
                }
            }
        }
        return total
    }

    @Test
    fun validatesConfigurationThresholds() {
        val policy = BPReorderingMergePolicy(
            delegate = TieredSegmentMergePolicy(),
            reorderer = BPIndexReorderer(),
        )
        assertFailsWith<IllegalArgumentException> { policy.setMinNaturalMergeNumDocs(0) }
        assertFailsWith<IllegalArgumentException> { policy.setMinNaturalMergeRatioFromBiggestSegment(-0.1f) }
        assertFailsWith<IllegalArgumentException> { policy.setMinNaturalMergeRatioFromBiggestSegment(1.0f) }
        assertFailsWith<IllegalArgumentException> { policy.setMinNaturalMergeRatioFromBiggestSegment(Float.NaN) }

        policy.setMinNaturalMergeNumDocs(42)
        policy.setMinNaturalMergeRatioFromBiggestSegment(0.25f)
        assertEquals(42, policy.getMinNaturalMergeNumDocs())
        assertEquals(0.25f, policy.getMinNaturalMergeRatioFromBiggestSegment())
    }

    @Test
    fun forceMergeReordersNaturalMergeRespectsThresholdAndDiagnostics() {
        // Case 1: Natural merge below minNaturalMergeNumDocs skips BP reordering, while forceMerge runs it.
        val naturalSkippedDir = ByteArrayDirectory()
        val reorderer = BPIndexReorderer().apply {
            setMinDocFreq(2)
            setMinPartitionSize(4)
            setMaxIters(20)
        }
        val highThresholdPolicy = BPReorderingMergePolicy(
            delegate = TieredSegmentMergePolicy(segmentsPerTier = 2, maxMergeAtOnce = 4, floorSegmentDocs = 10),
            reorderer = reorderer,
        ).apply {
            setMinNaturalMergeNumDocs(100)
        }
        Lucene10IndexWriter(
            naturalSkippedDir,
            Lucene10IndexWriterConfig(
                maxBufferedDocs = 16,
                segmentsPerTier = 2,
                maxMergeAtOnce = 4,
                floorSegmentDocs = 10,
                mergePolicy = highThresholdPolicy,
            ),
        ).use { writer ->
            val groups = listOf(listOf("alpha", "apricot"), listOf("beta", "berry"))
            repeat(48) { idx ->
                writer.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.Indexed("body", groups[idx % 2].mapIndexed { p, t -> TokenOccurrence(t.encodeToByteArray(), p) }),
                            IndexableField.Stored("id", StoredValue.IntValue(idx)),
                        ),
                    ),
                )
            }
            writer.commit()
        }
        val natInfos = SegmentInfos.readLatestCommit(naturalSkippedDir, Lucene104Codec.segmentInfoReader)
        val mergedNat = natInfos.segments.firstOrNull { it.info.diagnostics["source"] == "merge" }
        assertTrue(mergedNat != null)
        assertEquals("false", mergedNat.info.diagnostics[BPReorderingMergePolicy.REORDERED])

        // Force merge ignores minNaturalMergeNumDocs (even Int.MAX_VALUE) and reorders.
        val forcedDir = ByteArrayDirectory()
        val forcedPolicy = BPReorderingMergePolicy(
            delegate = TieredSegmentMergePolicy(),
            reorderer = BPIndexReorderer().apply {
                setMinDocFreq(2)
                setMinPartitionSize(4)
                setMaxIters(20)
            },
        ).apply {
            setMinNaturalMergeNumDocs(Int.MAX_VALUE)
        }
        writeTwoSegmentClusteredIndex(forcedDir, 32, forcedPolicy).use { writer ->
            writer.forceMerge(1)
            writer.commit()
        }
        val forcedInfos = SegmentInfos.readLatestCommit(forcedDir, Lucene104Codec.segmentInfoReader)
        assertEquals(1, forcedInfos.segments.size)
        assertEquals("merge", forcedInfos.segments.single().info.diagnostics["source"])
        assertEquals("true", forcedInfos.segments.single().info.diagnostics[BPReorderingMergePolicy.REORDERED])

        // Baseline non-reordered index has higher sum of log gaps than BP-reordered index.
        val baselineDir = ByteArrayDirectory()
        writeTwoSegmentClusteredIndex(baselineDir, 32, TieredSegmentMergePolicy()).use { writer ->
            writer.forceMerge(1)
            writer.commit()
        }
        assertTrue(sumLogGap(forcedDir, "body") < sumLogGap(baselineDir, "body"))
    }

    @Test
    fun skipsReorderingCleanlyOnLowRamBudgetOrIndexSort() {
        val lowRamDir = ByteArrayDirectory()
        val lowRamPolicy = BPReorderingMergePolicy(
            delegate = TieredSegmentMergePolicy(),
            reorderer = BPIndexReorderer().apply {
                setMinDocFreq(1)
                setMinPartitionSize(4)
                setRAMBudgetMB(0.00001)
            },
        )
        writeTwoSegmentClusteredIndex(lowRamDir, 16, lowRamPolicy).use { writer ->
            writer.forceMerge(1)
            writer.commit()
        }
        val lowRamInfos = SegmentInfos.readLatestCommit(lowRamDir, Lucene104Codec.segmentInfoReader)
        assertEquals(1, lowRamInfos.segments.size)
        assertEquals(32, lowRamInfos.segments.single().info.maxDoc)
        assertEquals("false", lowRamInfos.segments.single().info.diagnostics[BPReorderingMergePolicy.REORDERED])

        val sortedDir = ByteArrayDirectory()
        val indexSort = listOf(IndexSortField.Basic("sort_id", SortType.Long, reverse = false, SortMissingValue.LongValue(0L)))
        val sortedPolicy = BPReorderingMergePolicy(
            delegate = TieredSegmentMergePolicy(),
            reorderer = BPIndexReorderer().apply {
                setMinDocFreq(1)
                setMinPartitionSize(4)
            },
        )
        writeTwoSegmentClusteredIndex(sortedDir, 16, sortedPolicy, indexSort = indexSort).use { writer ->
            writer.forceMerge(1)
            writer.commit()
        }
        val sortedInfos = SegmentInfos.readLatestCommit(sortedDir, Lucene104Codec.segmentInfoReader)
        assertEquals("false", sortedInfos.segments.single().info.diagnostics[BPReorderingMergePolicy.REORDERED])
    }
}
