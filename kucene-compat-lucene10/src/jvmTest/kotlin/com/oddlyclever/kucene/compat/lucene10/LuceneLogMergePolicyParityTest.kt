package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import org.apache.lucene.codecs.Codec
import org.apache.lucene.index.MergePolicy as LMergePolicy
import org.apache.lucene.index.MergeTrigger as LMergeTrigger
import org.apache.lucene.index.SegmentCommitInfo as LSegmentCommitInfo
import org.apache.lucene.index.SegmentInfo as LSegmentInfo
import org.apache.lucene.index.SegmentInfos as LSegmentInfos
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.InfoStream
import org.apache.lucene.util.StringHelper
import org.apache.lucene.util.Version
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Kucene's [LogByteSizeMergePolicy] and [LogDocMergePolicy] against Lucene 10.6's: for the same segments every natural,
 * forced, forced-deletes and full-flush merge specification, and every compound-file decision, is the same.
 */
class LuceneLogMergePolicyParityTest {
    private class Seg(val name: String, val bytes: Long, val maxDoc: Int, val delCount: Int, val compound: Boolean, val old: Boolean = false)

    private class Pair2(val lucene: LSegmentInfos, val lContext: LMergePolicy.MergeContext, val kucene: SegmentInfos, val kContext: MergePolicy.MergeContext)

    private fun build(segs: List<Seg>): Pair2 {
        val sizes = HashMap<String, Long>()
        // Lucene's sizeInBytes sums the lengths of a segment's files; report each segment's file at its target size.
        val dir = object : org.apache.lucene.store.FilterDirectory(ByteBuffersDirectory()) {
            override fun fileLength(name: String): Long = sizes[name.removeSuffix(".bin")] ?: super.fileLength(name)
        }
        val lInfos = LSegmentInfos(Version.LATEST.major)
        val kInfos = SegmentInfos(10)
        for (s in segs) {
            val file = "${s.name}.bin"
            dir.createOutput(file, IOContext.DEFAULT).close()
            val id = StringHelper.randomId()
            val lVersion = if (s.old) Version.LUCENE_9_12_0 else Version.LATEST
            val lsi = LSegmentInfo(dir, lVersion, lVersion, s.name, s.maxDoc, s.compound, false, Codec.getDefault(), emptyMap(), id, emptyMap(), null)
            lsi.setFiles(setOf(file))
            lInfos.add(LSegmentCommitInfo(lsi, s.delCount, 0, -1, -1, -1, StringHelper.randomId()))
            val kVersion = if (s.old) LuceneVersion.LUCENE_9_12_0 else LuceneVersion.LUCENE_10_6_0
            val ksi = SegmentInfo(s.name, id, kVersion, kVersion, s.maxDoc, s.compound, files = setOf(file))
            kInfos.segments += SegmentCommitInfo(ksi, s.delCount)
            sizes[s.name] = s.bytes
        }
        val lContext = object : LMergePolicy.MergeContext {
            override fun numDeletesToMerge(info: LSegmentCommitInfo): Int = info.delCount
            override fun numDeletedDocs(info: LSegmentCommitInfo): Int = info.delCount
            override fun getInfoStream(): InfoStream = InfoStream.NO_OUTPUT
            override fun getMergingSegments(): Set<LSegmentCommitInfo> = emptySet()
        }
        val kContext = object : MergePolicy.MergeContext {
            override fun numDeletedDocs(info: SegmentCommitInfo): Int = info.delCount
            override fun numDeletesToMerge(info: SegmentCommitInfo): Int = info.delCount
            override fun getInfoStream(): com.oddlyclever.kucene.store.InfoStream = com.oddlyclever.kucene.store.InfoStream.NO_OUTPUT
            override fun getMergingSegments(): Set<SegmentCommitInfo> = emptySet()
            override fun sizeInBytes(info: SegmentCommitInfo): Long = sizes.getValue(info.info.name)
        }
        return Pair2(lInfos, lContext, kInfos, kContext)
    }

    private fun names(spec: LMergePolicy.MergeSpecification?): List<List<String>>? = spec?.merges?.map { m -> m.segments.map { it.info.name } }

    private fun names(spec: MergePolicy.MergeSpecification?): List<List<String>>? = spec?.merges?.map { m -> m.segments.map { it.info.name } }

    private fun randomSegments(random: Random, count: Int, sizeScale: Int): List<Seg> = List(count) { i ->
        val bytes = when (sizeScale) {
            0 -> 1L + random.nextLong(200_000) // all far below the 16 MB floor
            1 -> (1024.0 * Math.pow(10.0, random.nextDouble(0.0, 7.0))).toLong() // 1 KB to 10 GB
            else -> 1L + random.nextLong(64L * 1024 * 1024)
        }
        val maxDoc = 1 + random.nextInt(100_000)
        val delCount = if (random.nextInt(3) == 0) random.nextInt(maxDoc + 1) else 0
        Seg("_" + i.toString(36), bytes, maxDoc, delCount, random.nextBoolean())
    }

    private fun policies(random: Random): Pair<org.apache.lucene.index.LogMergePolicy, LogMergePolicy> {
        val bytes = random.nextBoolean()
        val l: org.apache.lucene.index.LogMergePolicy = if (bytes) org.apache.lucene.index.LogByteSizeMergePolicy() else org.apache.lucene.index.LogDocMergePolicy()
        val k: LogMergePolicy = if (bytes) LogByteSizeMergePolicy() else LogDocMergePolicy()
        when (random.nextInt(6)) {
            0 -> {}
            1 -> { l.mergeFactor = 3; k.setMergeFactor(3) }
            2 -> { l.maxMergeDocs = 50_000; k.setMaxMergeDocs(50_000) }
            3 -> { l.targetSearchConcurrency = 3; k.setTargetSearchConcurrency(3) }
            4 -> { l.calibrateSizeByDeletes = false; k.setCalibrateSizeByDeletes(false); l.noCFSRatio = 1.0; k.setNoCFSRatio(1.0) }
            else -> if (bytes) {
                (l as org.apache.lucene.index.LogByteSizeMergePolicy).maxMergeMB = 20.0; (k as LogByteSizeMergePolicy).setMaxMergeMB(20.0)
                l.maxMergeMBForForcedMerge = 30.0; k.setMaxMergeMBForForcedMerge(30.0)
                l.minMergeMB = 0.05; k.setMinMergeMB(0.05)
            } else {
                (l as org.apache.lucene.index.LogDocMergePolicy).minMergeDocs = 10; (k as LogDocMergePolicy).setMinMergeDocs(10)
            }
        }
        return l to k
    }

    @Test
    fun logPoliciesChooseTheSameMergesAsLucene() {
        val random = Random(20261221)
        repeat(400) { round ->
            val segs = randomSegments(random, 1 + random.nextInt(40), round % 3)
            val b = build(segs)
            val (l, k) = policies(random)
            val where = "round $round (${segs.size} segments, $l)"
            assertEquals(
                names(l.findMerges(LMergeTrigger.SEGMENT_FLUSH, b.lucene, b.lContext)),
                names(k.findMerges(MergeTrigger.SEGMENT_FLUSH, b.kucene, b.kContext)),
                "$where natural",
            )
            for (maxSegments in intArrayOf(1, 2, 5, Int.MAX_VALUE)) {
                // Mark a random subset as segments produced by the forced merge itself (false), the rest as originals.
                val produced = segs.filter { random.nextInt(4) == 0 }.map { it.name }.toSet()
                val lToMerge = b.lucene.associateWith { it.info.name !in produced }
                val kToMerge = b.kucene.segments.associateWith { it.info.name !in produced }
                assertEquals(
                    names(l.findForcedMerges(b.lucene, maxSegments, lToMerge, b.lContext)),
                    names(k.findForcedMerges(b.kucene, maxSegments, kToMerge, b.kContext)),
                    "$where forced to $maxSegments",
                )
            }
            assertEquals(
                names(l.findForcedDeletesMerges(b.lucene, b.lContext)),
                names(k.findForcedDeletesMerges(b.kucene, b.kContext)),
                "$where forced deletes",
            )
            assertEquals(
                names(l.findFullFlushMerges(LMergeTrigger.FULL_FLUSH, b.lucene, b.lContext)),
                names(k.findFullFlushMerges(MergeTrigger.FULL_FLUSH, b.kucene, b.kContext)),
                "$where full flush",
            )
            for (i in b.kucene.segments.indices) {
                assertEquals(
                    l.useCompoundFile(b.lucene, b.lucene.info(i), b.lContext),
                    k.useCompoundFile(b.kucene, b.kucene.segments[i], b.kContext),
                    "$where compound ${segs[i].name}",
                )
            }
        }
    }

    @Test
    fun upgradeAndOneMergeWrappingPoliciesMatchLucene() {
        val random = Random(4242)
        repeat(200) { round ->
            val segs = randomSegments(random, 1 + random.nextInt(30), round % 3).map {
                Seg(it.name, it.bytes, it.maxDoc, it.delCount, it.compound, old = random.nextInt(3) == 0)
            }
            val b = build(segs)
            val tiered = round % 2 == 0
            val lIn: LMergePolicy = if (tiered) org.apache.lucene.index.TieredMergePolicy() else org.apache.lucene.index.LogByteSizeMergePolicy()
            val kIn: MergePolicy = if (tiered) TieredMergePolicy() else LogByteSizeMergePolicy()
            val l = org.apache.lucene.index.UpgradeIndexMergePolicy(lIn)
            val k = UpgradeIndexMergePolicy(kIn)
            for (maxSegments in intArrayOf(1, 3, Int.MAX_VALUE)) {
                assertEquals(
                    names(l.findForcedMerges(b.lucene, maxSegments, b.lucene.associateWith { true }, b.lContext)),
                    names(k.findForcedMerges(b.kucene, maxSegments, b.kucene.segments.associateWith { true }, b.kContext)),
                    "round $round upgrade to $maxSegments",
                )
            }
            assertEquals(
                names(l.findMerges(LMergeTrigger.SEGMENT_FLUSH, b.lucene, b.lContext)),
                names(k.findMerges(MergeTrigger.SEGMENT_FLUSH, b.kucene, b.kContext)),
                "round $round upgrade natural",
            )
            // Wrapping each OneMerge keeps the wrapped policy's choices, for every kind of merge.
            val lw = org.apache.lucene.index.OneMergeWrappingMergePolicy(lIn) { it }
            val kw = OneMergeWrappingMergePolicy(kIn) { it }
            assertEquals(names(lw.findMerges(LMergeTrigger.SEGMENT_FLUSH, b.lucene, b.lContext)), names(kw.findMerges(MergeTrigger.SEGMENT_FLUSH, b.kucene, b.kContext)))
            assertEquals(names(lw.findForcedDeletesMerges(b.lucene, b.lContext)), names(kw.findForcedDeletesMerges(b.kucene, b.kContext)))
            assertEquals(
                names(lw.findFullFlushMerges(LMergeTrigger.FULL_FLUSH, b.lucene, b.lContext)),
                names(kw.findFullFlushMerges(MergeTrigger.FULL_FLUSH, b.kucene, b.kContext)),
            )
        }
    }
}
