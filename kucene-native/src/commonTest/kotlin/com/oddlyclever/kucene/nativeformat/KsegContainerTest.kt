package com.oddlyclever.kucene.nativeformat

import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.CorruptIndexException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class KsegContainerTest {
    @Test
    fun alignedSectionsAndLazyCrcVerification() {
        val dir = ByteArrayDirectory()
        val segId = IndexFileNames.randomId()
        val sizes = listOf(0, 1, 13, 63, 64, 65, 4097)
        val payloads = sizes.mapIndexed { idx, sz ->
            "sec_$idx" to ByteArray(sz) { b -> ((idx * 31 + b * 17) and 0xFF).toByte() }
        }

        KsegWriter(dir, "_0.kseg", segId, maxDoc = 12, flags = 7).use { w ->
            for ((name, bytes) in payloads) {
                w.writeSectionBytes(name, bytes)
            }
            w.writeSection("streamed") { out ->
                out.writeString("hello kseg")
                out.writeLong(1234567890123L)
            }
        }

        KsegReader.open(dir, "_0.kseg", segId, verifySectionsOnFirstRead = true).use { r ->
            assertEquals(KsegFormat.VERSION_1, r.header.version)
            assertContentEquals(segId, r.header.segmentId)
            assertEquals(12, r.header.maxDoc)
            assertEquals(7, r.header.flags)

            for ((name, expected) in payloads) {
                val entry = r.sections[name]!!
                assertEquals(0L, entry.offset % KsegFormat.SECTION_ALIGNMENT)
                assertEquals(expected.size.toLong(), entry.length)
                r.openSection(name).use { inp ->
                    val actual = ByteArray(expected.size)
                    inp.readBytes(actual, 0, actual.size)
                    assertContentEquals(expected, actual)
                }
            }

            r.openSection("streamed").use { inp ->
                assertEquals("hello kseg", inp.readString())
                assertEquals(1234567890123L, inp.readLong())
            }

            r.verifyAll()

            val sDir = r.asDirectory()
            assertEquals(r.sections.keys.sorted(), sDir.listAll())
            assertFailsWith<UnsupportedOperationException> { sDir.createOutput("nope") }
            assertFailsWith<UnsupportedOperationException> { sDir.deleteFile("sec_0") }
        }
    }

    @Test
    fun perSectionAndTocChecksumDetection() {
        val dir = ByteArrayDirectory()
        val segId = IndexFileNames.randomId()
        KsegWriter(dir, "_0.kseg", segId, maxDoc = 1).use { w ->
            w.writeSectionBytes("alpha", "clean section data".encodeToByteArray())
            w.writeSectionBytes("beta", "corruptible section payload".encodeToByteArray())
        }

        // Flip one byte inside "beta" payload only.
        val betaOffset = KsegReader.open(dir, "_0.kseg", segId).use { it.sections["beta"]!!.offset.toInt() }
        val rawCorruptSection = dir.toByteArray("_0.kseg")
        rawCorruptSection[betaOffset + 3] = (rawCorruptSection[betaOffset + 3].toInt() xor 0xFF).toByte()
        dir.deleteFile("_0.kseg")
        dir.createOutput("_0.kseg").use { it.writeBytes(rawCorruptSection, 0, rawCorruptSection.size) }

        // Opening and reading untouched "alpha" succeeds lazily; touching "beta" or verifyAll throws.
        KsegReader.open(dir, "_0.kseg", segId, verifySectionsOnFirstRead = true).use { r ->
            r.openSection("alpha").use { inp ->
                val actual = ByteArray(inp.length.toInt())
                inp.readBytes(actual, 0, actual.size)
                assertEquals("clean section data", actual.decodeToString())
            }
            assertFailsWith<CorruptIndexException> { r.openSection("beta") }
            assertFailsWith<CorruptIndexException> { r.verifyAll() }
        }

        // Corrupt TOC / trailer -> open fails immediately.
        val rawCorruptTrailer = rawCorruptSection.copyOf()
        rawCorruptTrailer[rawCorruptTrailer.size - 10] = (rawCorruptTrailer[rawCorruptTrailer.size - 10].toInt() xor 0x01).toByte()
        dir.deleteFile("_0.kseg")
        dir.createOutput("_0.kseg").use { it.writeBytes(rawCorruptTrailer, 0, rawCorruptTrailer.size) }
        assertFailsWith<CorruptIndexException> { KsegReader.open(dir, "_0.kseg", segId) }

        // Wrong expected segmentId -> fails immediately.
        dir.deleteFile("_0.kseg")
        KsegWriter(dir, "_0.kseg", segId, maxDoc = 1).use { it.writeSectionBytes("x", byteArrayOf(1)) }
        assertFailsWith<CorruptIndexException> {
            KsegReader.open(dir, "_0.kseg", expectedSegmentId = IndexFileNames.randomId())
        }
    }

    @Test
    fun tieredMergePolicySelectionAndForceMerge() {
        fun makeCommit(name: String, maxDoc: Int, delCount: Int = 0): SegmentCommitInfo =
            SegmentCommitInfo(
                info = SegmentInfo(
                    name = name,
                    id = IndexFileNames.randomId(),
                    version = LuceneVersion.LUCENE_10_6_0,
                    minVersion = LuceneVersion.LUCENE_10_6_0,
                    maxDoc = maxDoc,
                    isCompoundFile = false,
                    codecName = "KuceneNative1",
                ),
                delCount = delCount,
            )

        val policy = TieredMergePolicy(maxMergeAtOnce = 4, segmentsPerTier = 3, floorSegmentDocs = 10)
        // Below tier budget -> no natural merge
        val small = listOf(makeCommit("_0", 10), makeCommit("_1", 10))
        assertTrue(policy.findMerges(small).isEmpty())

        // Exceeding tier budget -> selects a merge batch prioritizing high deletes / small segments
        val crowded = (0 until 8).map { idx ->
            makeCommit("_$idx", 20, delCount = if (idx in 5..7) 10 else 0)
        }
        val merges = policy.findMerges(crowded)
        assertEquals(1, merges.size)
        assertTrue(merges[0].segmentNames.size in 2..4)

        // Forced merge compacts to 1 segment and cleans deletions
        val forced = policy.findForcedMerges(crowded, 1)
        assertTrue(forced.isNotEmpty())
        val singleDeleted = listOf(makeCommit("_0", 50, delCount = 10))
        assertEquals(listOf(MergeSpec(listOf("_0"))), policy.findForcedMerges(singleDeleted, 1))
    }
}
