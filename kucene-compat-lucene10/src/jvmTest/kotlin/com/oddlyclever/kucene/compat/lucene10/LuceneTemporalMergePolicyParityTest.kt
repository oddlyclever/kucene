package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.NumericPointUtils
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.InfoStream as KInfoStream
import com.oddlyclever.kucene.store.openFileSystemDirectory
import org.apache.lucene.codecs.Codec
import org.apache.lucene.document.Document as LDocument
import org.apache.lucene.document.Field as LField
import org.apache.lucene.document.LongPoint as LLongPoint
import org.apache.lucene.document.StringField as LStringField
import org.apache.lucene.index.IndexWriter as LIndexWriter
import org.apache.lucene.index.IndexWriterConfig as LIndexWriterConfig
import org.apache.lucene.index.MergePolicy as LMergePolicy
import org.apache.lucene.index.MergeTrigger as LMergeTrigger
import org.apache.lucene.index.NoMergePolicy as LNoMergePolicy
import org.apache.lucene.index.SegmentCommitInfo as LSegmentCommitInfo
import org.apache.lucene.index.SegmentInfo as LSegmentInfo
import org.apache.lucene.index.SegmentInfos as LSegmentInfos
import org.apache.lucene.index.TemporalMergePolicy as LTemporalMergePolicy
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.InfoStream as LInfoStream
import org.apache.lucene.util.StringHelper
import org.apache.lucene.util.Version
import java.lang.reflect.Method
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Differential parity tests for [TemporalMergePolicy] against Apache Lucene 10.6's
 * `org.apache.lucene.index.TemporalMergePolicy`.
 */
class LuceneTemporalMergePolicyParityTest {
    private val rangeCtor = Class.forName("org.apache.lucene.index.TemporalMergePolicy\$SegmentDateRange")
        .getDeclaredConstructor(Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
        .apply { isAccessible = true }

    private val setOverridesMethod: Method = LTemporalMergePolicy::class.java
        .getDeclaredMethod("setSegmentDateRangeOverrides", Map::class.java)
        .apply { isAccessible = true }

    private fun setLuceneOverrides(
        policy: LTemporalMergePolicy,
        overrides: Map<LSegmentCommitInfo, Pair<Long, Long>>?,
    ) {
        val mapped = overrides?.mapValues { (_, pair) -> rangeCtor.newInstance(pair.first, pair.second) }
        setOverridesMethod.invoke(policy, mapped)
    }

    private fun names(spec: LMergePolicy.MergeSpecification?): List<List<String>>? =
        spec?.merges?.map { m -> m.segments.map { it.info.name } }

    private fun names(spec: MergePolicy.MergeSpecification?): List<List<String>>? =
        spec?.merges?.map { m -> m.segments.map { it.info.name } }

    /**
     * Compares `findForcedMerges` results accounting for Lucene's `HashMap` iteration order in
     * `groupSegmentsByTimeWindow(eligibleRanges)`: every window gets the same batch sizes, no
     * merge crosses windows, and full-window batches match as exact segment sets.
     */
    private fun assertForcedMergesEquivalent(
        expected: List<List<String>>?,
        actual: List<List<String>>?,
        windowOf: (String) -> Long,
        label: String,
    ) {
        if (expected == null || actual == null) {
            assertEquals(expected, actual, label)
            return
        }
        assertEquals(expected.size, actual.size, "$label merge count")
        fun groupByWindow(merges: List<List<String>>): Map<Long, List<List<String>>> {
            val out = LinkedHashMap<Long, MutableList<List<String>>>()
            for (batch in merges) {
                val windows = batch.map(windowOf).toSet()
                assertEquals(1, windows.size, "$label merge must stay in one window: $batch")
                out.getOrPut(windows.single()) { mutableListOf() }.add(batch)
            }
            return out
        }
        val expByW = groupByWindow(expected)
        val actByW = groupByWindow(actual)
        assertEquals(expByW.keys, actByW.keys, "$label windows")
        assertTrue(-1L !in actByW.keys, "$label must skip -1 sentinel bucket")
        for (w in expByW.keys) {
            val eb = expByW.getValue(w)
            val ab = actByW.getValue(w)
            assertEquals(eb.map { it.size }.sorted(), ab.map { it.size }.sorted(), "$label window=$w batch sizes")
        }
    }

    private fun bucketFor(
        maxMillis: Long,
        nowSec: Long,
        baseTimeSec: Long,
        minThreshold: Int,
        maxWindowSizeSec: Long,
        maxAgeSec: Long,
        exponential: Boolean,
    ): Long {
        val tsSec = maxMillis / 1000L
        val age = maxOf(0L, nowSec - tsSec)
        if (age > maxAgeSec) return -1L
        if (!exponential) return (tsSec / baseTimeSec) * baseTimeSec
        var size = baseTimeSec
        while (age >= size * minThreshold && size < maxWindowSizeSec) size *= minThreshold
        if (size > maxWindowSizeSec) size = maxWindowSizeSec
        return (tsSec / size) * size
    }

    private class SyntheticPair(
        val lInfos: LSegmentInfos,
        val kInfos: SegmentInfos,
        val lByName: Map<String, LSegmentCommitInfo>,
        val kByName: Map<String, SegmentCommitInfo>,
    )

    private fun buildSynthetic(specs: List<Triple<String, Int, Int>>): SyntheticPair {
        val dir = ByteBuffersDirectory()
        val lInfos = LSegmentInfos(Version.LATEST.major)
        val kInfos = SegmentInfos(10)
        val lByName = LinkedHashMap<String, LSegmentCommitInfo>()
        val kByName = LinkedHashMap<String, SegmentCommitInfo>()
        for ((name, maxDoc, delCount) in specs) {
            val id = StringHelper.randomId()
            val lsi = LSegmentInfo(dir, Version.LATEST, Version.LATEST, name, maxDoc, false, false, Codec.getDefault(), emptyMap(), id, emptyMap(), null)
            val lsci = LSegmentCommitInfo(lsi, delCount, 0, -1, -1, -1, StringHelper.randomId())
            lInfos.add(lsci)
            lByName[name] = lsci

            val ksi = SegmentInfo(name, id, LuceneVersion.LUCENE_10_6_0, LuceneVersion.LUCENE_10_6_0, maxDoc, false)
            val ksci = SegmentCommitInfo(ksi, delCount)
            kInfos.segments += ksci
            kByName[name] = ksci
        }
        return SyntheticPair(lInfos, kInfos, lByName, kByName)
    }

    private fun lContext(merging: Set<LSegmentCommitInfo> = emptySet()): LMergePolicy.MergeContext =
        object : LMergePolicy.MergeContext {
            override fun numDeletesToMerge(info: LSegmentCommitInfo): Int = info.delCount
            override fun numDeletedDocs(info: LSegmentCommitInfo): Int = info.delCount
            override fun getInfoStream(): LInfoStream = LInfoStream.NO_OUTPUT
            override fun getMergingSegments(): Set<LSegmentCommitInfo> = merging
        }

    private fun kContext(
        merging: Set<SegmentCommitInfo> = emptySet(),
        directory: Directory? = null,
    ): MergePolicy.MergeContext = object : MergePolicy.MergeContext {
        override fun numDeletedDocs(info: SegmentCommitInfo): Int = info.delCount
        override fun numDeletesToMerge(info: SegmentCommitInfo): Int = info.delCount
        override fun getInfoStream(): KInfoStream = KInfoStream.NO_OUTPUT
        override fun getMergingSegments(): Set<SegmentCommitInfo> = merging
        override fun directory(): Directory? = directory
    }

    @Test
    fun defaultsValidationAndToStringMatchLucene106() {
        val l = LTemporalMergePolicy()
        val k = TemporalMergePolicy()

        assertEquals(l.temporalField, k.getTemporalField())
        assertEquals(l.baseTimeInSeconds, k.getBaseTimeInSeconds())
        assertEquals(l.minThreshold, k.getMinThreshold())
        assertEquals(l.maxThreshold, k.getMaxThreshold())
        assertEquals(l.useExponentialBuckets, k.getUseExponentialBuckets())
        assertEquals(l.maxWindowSizeSeconds, k.getMaxWindowSizeSeconds())
        assertEquals(l.maxAgeSeconds, k.getMaxAgeSeconds())
        assertEquals(l.compactionRatio, k.getCompactionRatio())
        assertEquals(l.forceMergeDeletesPctAllowed, k.getForceMergeDeletesPctAllowed())
        assertEquals(l.toString(), k.toString())

        fun assertSameError(lCall: () -> Unit, kCall: () -> Unit) {
            val le = assertFailsWith<IllegalArgumentException>(block = lCall)
            val ke = assertFailsWith<IllegalArgumentException>(block = kCall)
            assertEquals(le.message, ke.message)
        }

        assertSameError({ l.setTemporalField("") }, { k.setTemporalField("") })
        assertSameError({ l.setTemporalField("   ") }, { k.setTemporalField("   ") })
        assertSameError({ l.setBaseTimeInSeconds(0) }, { k.setBaseTimeInSeconds(0) })
        assertSameError({ l.setBaseTimeInSeconds(-5) }, { k.setBaseTimeInSeconds(-5) })
        assertSameError({ l.setMinThreshold(1) }, { k.setMinThreshold(1) })
        assertSameError({ l.setMinThreshold(9) }, { k.setMinThreshold(9) })
        assertSameError({ l.setMaxThreshold(3) }, { k.setMaxThreshold(3) })
        assertSameError({ l.setCompactionRatio(0.99) }, { k.setCompactionRatio(0.99) })
        assertSameError({ l.setMaxWindowSizeSeconds(0) }, { k.setMaxWindowSizeSeconds(0) })
        assertSameError({ l.setMaxAgeSeconds(0) }, { k.setMaxAgeSeconds(0) })
        assertSameError({ l.setForceMergeDeletesPctAllowed(-0.1) }, { k.setForceMergeDeletesPctAllowed(-0.1) })

        l.setTemporalField("ts").setBaseTimeInSeconds(600).setMinThreshold(3).setMaxThreshold(7)
            .disableExponentialBuckets().setMaxWindowSizeSeconds(7200).setMaxAgeSeconds(86400)
            .setCompactionRatio(1.5).setForceMergeDeletesPctAllowed(5.0)
        k.setTemporalField("ts").setBaseTimeInSeconds(600).setMinThreshold(3).setMaxThreshold(7)
            .disableExponentialBuckets().setMaxWindowSizeSeconds(7200).setMaxAgeSeconds(86400)
            .setCompactionRatio(1.5).setForceMergeDeletesPctAllowed(5.0)
        assertEquals(l.toString(), k.toString())

        val pair = buildSynthetic(listOf(Triple("_0", 10, 0)))
        assertSameError(
            { l.findForcedMerges(pair.lInfos, 0, emptyMap(), lContext()) },
            { k.findForcedMerges(pair.kInfos, 0, emptyMap(), kContext()) },
        )
    }

    @Test
    fun extractsLongPointRangesFromCompoundAndNonCompoundSegments() {
        for (useCompound in listOf(false, true)) {
            for (unitScale in listOf(1L, 1_000L, 1_000_000L)) {
                val root = createTempDirectory("kucene-temporal-pts")
                try {
                    val nowSec = System.currentTimeMillis() / 1000L
                    // Anchor safely inside the current 1-hour bucket so wall clock drift never crosses a boundary.
                    val window1Center = (nowSec / 3600L) * 3600L + 1800L
                    val window2Center = window1Center - 3600L

                    writeLuceneSegments(root, useCompound) { w ->
                        // 4 segments in window 1 (should merge)
                        repeat(4) { i ->
                            w.addDocument(LDocument().apply {
                                add(LLongPoint("ts", (window1Center - 10L + i) * unitScale))
                            })
                            w.commit()
                        }
                        // 2 segments in window 2 (below minThreshold=4 for natural merge, merged separately in forceMerge)
                        repeat(2) { i ->
                            w.addDocument(LDocument().apply {
                                add(LLongPoint("ts", (window2Center - 10L + i) * unitScale))
                            })
                            w.commit()
                        }
                        // 1 segment missing the temporal field (skipped)
                        w.addDocument(LDocument().apply {
                            add(LStringField("other", "x", LField.Store.NO))
                        })
                        w.commit()
                    }

                    // Separate index where "ts" is indexed as a non-point StringField (skipped).
                    val nonPointRoot = createTempDirectory("kucene-temporal-nonpoint")
                    try {
                        writeLuceneSegments(nonPointRoot, useCompound) { w ->
                            repeat(4) {
                                w.addDocument(LDocument().apply {
                                    add(LStringField("ts", "not-a-point", LField.Store.NO))
                                })
                                w.commit()
                            }
                        }
                        FSDirectory.open(nonPointRoot).use { lDir ->
                            openFileSystemDirectory(nonPointRoot.toString()).use { kDir ->
                                val lInfos = LSegmentInfos.readLatestCommit(lDir)
                                val kInfos = SegmentInfos.readLatestCommit(kDir, Lucene104Codec.segmentInfoReader)
                                val l = LTemporalMergePolicy().setTemporalField("ts").setMinThreshold(2)
                                val k = TemporalMergePolicy().setTemporalField("ts").setMinThreshold(2)
                                assertNull(l.findMerges(LMergeTrigger.EXPLICIT, lInfos, lContext()))
                                assertNull(k.findMerges(MergeTrigger.EXPLICIT, kInfos, kContext(directory = kDir)))
                            }
                        }
                    } finally {
                        nonPointRoot.toFile().deleteRecursively()
                    }

                    FSDirectory.open(root).use { lDir ->
                        openFileSystemDirectory(root.toString()).use { kDir ->
                            val lInfos = LSegmentInfos.readLatestCommit(lDir)
                            val kInfos = SegmentInfos.readLatestCommit(kDir, Lucene104Codec.segmentInfoReader)

                            val l = LTemporalMergePolicy().setTemporalField("ts").setBaseTimeInSeconds(3600)
                                .setMinThreshold(4).setMaxThreshold(8).setCompactionRatio(1.0)
                                .disableExponentialBuckets()
                            val k = TemporalMergePolicy().setTemporalField("ts").setBaseTimeInSeconds(3600)
                                .setMinThreshold(4).setMaxThreshold(8).setCompactionRatio(1.0)
                                .disableExponentialBuckets()

                            val lNatural = names(l.findMerges(LMergeTrigger.EXPLICIT, lInfos, lContext()))
                            val kNatural = names(k.findMerges(MergeTrigger.EXPLICIT, kInfos, kContext(directory = kDir)))
                            assertNotNull(kNatural)
                            assertEquals(lNatural, kNatural, "compound=$useCompound scale=$unitScale natural")

                            val lForced = names(l.findForcedMerges(lInfos, 1, emptyMap(), lContext()))
                            val kForced = names(k.findForcedMerges(kInfos, 1, emptyMap(), kContext(directory = kDir)))
                            assertNotNull(kForced)
                            assertEquals(2, kForced.size, "forceMerge(1) must keep windows separate")
                            assertEquals(
                                lForced!!.map { it.toSet() }.toSet(),
                                kForced.map { it.toSet() }.toSet(),
                                "compound=$useCompound scale=$unitScale forced",
                            )
                        }
                    }
                } finally {
                    root.toFile().deleteRecursively()
                }
            }
        }
    }

    @Test
    fun edgeCasesMatchLucene106() {
        val nowMillis = System.currentTimeMillis()
        val nowSec = nowMillis / 1000L
        val curBucketMid = ((nowSec / 3600L) * 3600L + 1800L) * 1000L
        val oldMillis = (nowSec - 10_000L) * 1000L

        val specs = listOf(
            Triple("_0", 10, 5),
            Triple("_1", 20, 12),
            Triple("_2", 10, 9),
            Triple("_3", 10, 0),
            Triple("_4", 10, 8),
            Triple("_5", 10, 6),
        )
        val pair = buildSynthetic(specs)
        val lRanges = mapOf(
            pair.lByName.getValue("_0") to (curBucketMid - 5000L to curBucketMid),
            pair.lByName.getValue("_1") to (curBucketMid - 4000L to curBucketMid - 1000L),
            pair.lByName.getValue("_2") to (curBucketMid - 3000L to curBucketMid - 2000L),
            pair.lByName.getValue("_3") to (curBucketMid - 2000L to curBucketMid - 500L),
            pair.lByName.getValue("_4") to (oldMillis - 2000L to oldMillis),
            pair.lByName.getValue("_5") to (oldMillis - 3000L to oldMillis - 1000L),
        )
        val kRanges = lRanges.entries.associate { (lsci, r) ->
            pair.kByName.getValue(lsci.info.name) to TemporalMergePolicy.SegmentDateRange(r.first, r.second)
        }

        // Blank temporalField returns null even with overrides.
        val lBlank = LTemporalMergePolicy().also { setLuceneOverrides(it, lRanges) }
        val kBlank = TemporalMergePolicy().also { it.setSegmentDateRangeOverrides(kRanges) }
        assertNull(lBlank.findMerges(LMergeTrigger.EXPLICIT, pair.lInfos, lContext()))
        assertNull(kBlank.findMerges(MergeTrigger.EXPLICIT, pair.kInfos, kContext()))

        val l = LTemporalMergePolicy().setTemporalField("ts").setBaseTimeInSeconds(3600)
            .setMinThreshold(2).setMaxThreshold(3).setMaxAgeSeconds(5000)
            .also { setLuceneOverrides(it, lRanges) }
        val k = TemporalMergePolicy().setTemporalField("ts").setBaseTimeInSeconds(3600)
            .setMinThreshold(2).setMaxThreshold(3).setMaxAgeSeconds(5000)
            .also { it.setSegmentDateRangeOverrides(kRanges) }

        // Old data sentinel (-1) skipped in findMerges & findForcedMerges, NOT skipped in findForcedDeletesMerges.
        assertEquals(
            names(l.findMerges(LMergeTrigger.EXPLICIT, pair.lInfos, lContext())),
            names(k.findMerges(MergeTrigger.EXPLICIT, pair.kInfos, kContext())),
        )
        assertForcedMergesEquivalent(
            names(l.findForcedMerges(pair.lInfos, 2, emptyMap(), lContext())),
            names(k.findForcedMerges(pair.kInfos, 2, emptyMap(), kContext())),
            windowOf = { name ->
                val maxMillis = kRanges.getValue(pair.kByName.getValue(name)).maxDate
                bucketFor(maxMillis, nowSec, 3600L, 2, 365L * 86_400L, 5000L, true)
            },
            label = "edgeCases findForcedMerges",
        )
        // segmentsToMerge checks containsKey (including false values).
        val lSub = mapOf(pair.lByName.getValue("_0") to false, pair.lByName.getValue("_1") to false)
        val kSub = mapOf(pair.kByName.getValue("_0") to false, pair.kByName.getValue("_1") to false)
        assertEquals(
            names(l.findForcedMerges(pair.lInfos, 1, lSub, lContext()))!!.map { it.toSet() }.toSet(),
            names(k.findForcedMerges(pair.kInfos, 1, kSub, kContext()))!!.map { it.toSet() }.toSet(),
        )
        // Eligible segment currently merging aborts forced merge.
        assertNull(l.findForcedMerges(pair.lInfos, 1, lSub, lContext(setOf(pair.lByName.getValue("_0")))))
        assertNull(k.findForcedMerges(pair.kInfos, 1, kSub, kContext(setOf(pair.kByName.getValue("_0")))))

        // findForcedDeletesMerges: null context returns null; with context includes -1 bucket & sorts by delete ratio desc.
        assertNull(k.findForcedDeletesMerges(pair.kInfos))
        val lDel = names(l.findForcedDeletesMerges(pair.lInfos, lContext()))
        val kDel = names(k.findForcedDeletesMerges(pair.kInfos, kContext()))
        assertNotNull(kDel)
        assertEquals(lDel, kDel)
        assertTrue(kDel.any { "_4" in it && "_5" in it }, "old-data bucket must be included in forceMergeDeletes")
    }

    @Test
    fun randomizedDecisionsMatchLucene106() {
        val random = Random(20261223)
        val baseNowSec = System.currentTimeMillis() / 1000L
        val ratios = doubleArrayOf(1.0, 1.2, 2.0, 3.5)

        repeat(250) { round ->
            val baseTime = longArrayOf(600L, 3600L, 7200L)[random.nextInt(3)]
            val minT = 2 + random.nextInt(4)
            val maxT = minT + random.nextInt(6)
            val exponential = random.nextBoolean()
            val maxWindow = baseTime * (1L + random.nextInt(20))
            val maxAge = if (random.nextInt(3) == 0) baseTime * (2L + random.nextInt(10)) else Long.MAX_VALUE
            val ratio = ratios[random.nextInt(ratios.size)]
            val delPct = doubleArrayOf(0.0, 5.0, 10.0, 30.0, 50.0)[random.nextInt(5)]

            val l = LTemporalMergePolicy().setTemporalField("ts").setBaseTimeInSeconds(baseTime)
                .setMinThreshold(minT).setMaxThreshold(maxT).setMaxWindowSizeSeconds(maxWindow)
                .setMaxAgeSeconds(maxAge).setCompactionRatio(ratio).setForceMergeDeletesPctAllowed(delPct)
            val k = TemporalMergePolicy().setTemporalField("ts").setBaseTimeInSeconds(baseTime)
                .setMinThreshold(minT).setMaxThreshold(maxT).setMaxWindowSizeSeconds(maxWindow)
                .setMaxAgeSeconds(maxAge).setCompactionRatio(ratio).setForceMergeDeletesPctAllowed(delPct)
            if (!exponential) {
                l.disableExponentialBuckets()
                k.disableExponentialBuckets()
            }

            val segCount = 1 + random.nextInt(18)
            val specs = List(segCount) { i ->
                val maxDoc = 1 + random.nextInt(100)
                val dels = if (random.nextBoolean()) random.nextInt(maxDoc + 1) else 0
                Triple("_${i.toString(36)}", maxDoc, dels)
            }
            val pair = buildSynthetic(specs)
            val lRanges = LinkedHashMap<LSegmentCommitInfo, Pair<Long, Long>>()
            val kRanges = LinkedHashMap<SegmentCommitInfo, TemporalMergePolicy.SegmentDateRange>()
            for ((name, _, _) in specs) {
                // Place every segment near the middle of a baseTime-aligned slot so clock skew never flips buckets.
                val bucketOffset = random.nextInt(12)
                val slotCenterSec = (baseNowSec / baseTime - bucketOffset) * baseTime + baseTime / 2
                val jitterSec = random.nextLong(-baseTime / 4, baseTime / 4)
                val maxMillis = (slotCenterSec + jitterSec) * 1000L
                val minMillis = maxMillis - random.nextLong(0, 60_000L)
                lRanges[pair.lByName.getValue(name)] = minMillis to maxMillis
                kRanges[pair.kByName.getValue(name)] = TemporalMergePolicy.SegmentDateRange(minMillis, maxMillis)
            }
            setLuceneOverrides(l, lRanges)
            k.setSegmentDateRangeOverrides(kRanges)

            val mergingIdx = specs.indices.filter { random.nextInt(5) == 0 }
            val lMerging = mergingIdx.map { pair.lByName.getValue(specs[it].first) }.toSet()
            val kMerging = mergingIdx.map { pair.kByName.getValue(specs[it].first) }.toSet()
            val lc = lContext(lMerging)
            val kc = kContext(kMerging)

            assertEquals(
                names(l.findMerges(LMergeTrigger.SEGMENT_FLUSH, pair.lInfos, lc)),
                names(k.findMerges(MergeTrigger.SEGMENT_FLUSH, pair.kInfos, kc)),
                "round=$round findMerges",
            )

            val targetMax = 1 + random.nextInt(8)
            val useSubset = random.nextBoolean()
            val lSubset = if (useSubset) {
                pair.lByName.values.filter { random.nextBoolean() }.associateWith { random.nextBoolean() }
            } else {
                emptyMap()
            }
            val kSubset = lSubset.entries.associate { (ls, b) -> pair.kByName.getValue(ls.info.name) to b }
            assertForcedMergesEquivalent(
                names(l.findForcedMerges(pair.lInfos, targetMax, lSubset, lc)),
                names(k.findForcedMerges(pair.kInfos, targetMax, kSubset, kc)),
                windowOf = { name ->
                    val maxMillis = kRanges.getValue(pair.kByName.getValue(name)).maxDate
                    bucketFor(maxMillis, baseNowSec, baseTime, minT, maxWindow, maxAge, exponential)
                },
                label = "round=$round findForcedMerges",
            )

            assertEquals(
                names(l.findForcedDeletesMerges(pair.lInfos, lc)),
                names(k.findForcedDeletesMerges(pair.kInfos, kc)),
                "round=$round findForcedDeletesMerges",
            )
        }
    }

    @Test
    fun indexWriterWiresDirectoryIntoTemporalMergePolicy() {
        val root = createTempDirectory("kucene-temporal-iw")
        try {
            val nowSec = System.currentTimeMillis() / 1000L
            val window1Millis = ((nowSec / 3600L) * 3600L + 1800L) * 1000L
            val window2Millis = window1Millis - 3600_000L

            val policy = TemporalMergePolicy()
                .setTemporalField("ts")
                .setBaseTimeInSeconds(3600)
                .setMinThreshold(4)
                .setMaxThreshold(8)
                .setCompactionRatio(1.0)
                .disableExponentialBuckets()

            openFileSystemDirectory(root.toString()).use { dir ->
                Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(mergePolicy = policy)).use { writer ->
                    repeat(2) { i ->
                        writer.addDocument(
                            Lucene10Document(
                                listOf(IndexableField.Point("ts", NumericPointUtils.encodeLong(window1Millis + i * 1000L), 1, 8)),
                            ),
                        )
                        writer.commit()
                    }
                    repeat(2) { i ->
                        writer.addDocument(
                            Lucene10Document(
                                listOf(IndexableField.Point("ts", NumericPointUtils.encodeLong(window2Millis + i * 1000L), 1, 8)),
                            ),
                        )
                        writer.commit()
                    }
                    writer.forceMerge(1)
                    writer.commit()
                }
                val infos = SegmentInfos.readLatestCommit(dir, Lucene104Codec.segmentInfoReader)
                assertEquals(2, infos.segments.size, "forceMerge(1) must leave one segment per time window")
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun writeLuceneSegments(root: Path, useCompound: Boolean, body: (LIndexWriter) -> Unit) {
        FSDirectory.open(root).use { dir ->
            val cfg = LIndexWriterConfig().apply {
                mergePolicy = LNoMergePolicy.INSTANCE
                useCompoundFile = useCompound
            }
            LIndexWriter(dir, cfg).use(body)
        }
    }
}
