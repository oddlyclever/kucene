package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TermVectorsRoundTripTest {
    private val segment = SegmentInfo(
        name = "_0",
        id = ByteArray(16) { (it + 3).toByte() },
        version = LuceneVersion.LUCENE_10_6_0,
        minVersion = LuceneVersion.LUCENE_10_6_0,
        maxDoc = 180,
        isCompoundFile = false,
        attributes = emptyMap(),
        codecName = "Lucene104",
    )

    @Test
    fun bothCompressionModesRoundTripAllFeatures() {
        val random = Random(11)
        val fieldCount = 10 // > 8 distinct fields triggers chunk token VInt overflow path
        val fields = (0 until fieldCount).map { idx ->
            FieldInfo(
                name = "f$idx",
                number = idx * 3 + 1,
                storeTermVectors = true,
                indexOptions = IndexOptions.DocsAndFreqsAndPositionsAndOffsets,
            )
        }
        val infos = FieldInfos(fields)

        val docs = List(180) { doc ->
            when {
                doc % 17 == 0 -> emptyList()
                doc % 2 == 0 -> {
                    // Use many distinct fields so distinctFields >= 9 in chunk
                    val chosen = fields.filterIndexed { i, _ -> (doc + i) % 2 == 0 }
                    chosen.mapIndexed { idx, fi ->
                        val hasPos = idx % 3 != 1
                        val hasOff = idx % 2 == 0
                        val hasPay = hasPos && idx % 3 == 0
                        // Vary flags across docs for same field to trigger flagsFormat = 1
                        val forceFlip = doc % 6 == 0 && idx == 0
                        val posFlag = hasPos || forceFlip
                        val offFlag = hasOff && !forceFlip
                        val payFlag = hasPay && !forceFlip
                        val terms = listOf("alpha", "alpha_$doc", "beta", "gamma_$idx", "zeta")
                            .sorted()
                            .mapIndexed { tIdx, termStr ->
                                val freq = 1 + (doc + tIdx + idx) % 3
                                val positions = if (posFlag) IntArray(freq) { k -> tIdx * 10 + k * 3 + (doc % 4) } else null
                                val starts = if (offFlag) IntArray(freq) { k -> tIdx * 30 + k * 7 + (doc % 5) } else null
                                val ends = if (offFlag) IntArray(freq) { k -> starts!![k] + termStr.length + (k % 2) } else null
                                val payloads = if (payFlag) {
                                    List(freq) { k ->
                                        if ((doc + k + tIdx) % 2 == 0) {
                                            ByteArray(1 + k * 2) { b -> ((doc + b + k) and 0x7F).toByte() }
                                        } else {
                                            null
                                        }
                                    }
                                } else {
                                    null
                                }
                                TermVectorEntry(termStr.encodeToByteArray(), freq, positions, starts, ends, payloads)
                            }
                        FieldTermVector(fi.number, terms, hasPos = posFlag, hasOffsets = offFlag, hasPayloads = payFlag)
                    }
                }
                else -> {
                    val fi = fields[0]
                    val entries = List(12) { t ->
                        val termStr = "t_${t.toString().padStart(2, '0')}_${random.nextInt(100, 999)}"
                        val freq = 2
                        TermVectorEntry(
                            term = termStr.encodeToByteArray(),
                            freq = freq,
                            positions = intArrayOf(t * 2, t * 2 + 1),
                            startOffsets = intArrayOf(t * 15, t * 15 + 8),
                            endOffsets = intArrayOf(t * 15 + termStr.length, t * 15 + 8 + termStr.length),
                            payloads = listOf(byteArrayOf(doc.toByte(), t.toByte()), null),
                        )
                    }.sortedWith { a, b -> compareBytes(a.term, b.term) }
                    listOf(FieldTermVector(fi.number, entries, hasPositions = true, hasOffsets = true, hasPayloads = true))
                }
            }
        }

        for (mode in listOf(Lucene90TermVectorsFormat.BEST_SPEED, Lucene90TermVectorsFormat.BEST_COMPRESSION)) {
            val dir = ByteArrayDirectory()
            Lucene90TermVectorsFormat.write(
                dir = dir,
                segment = segment,
                documents = docs,
                mode = mode,
                chunkSize = 512,
                maxDocsPerChunk = 16,
            )
            // Verify auto-detection (mode = null) as well as explicit mode
            for (readMode in listOf(null, mode)) {
                Lucene90TermVectorsFormat.open(dir, segment, infos, mode = readMode).use { reader ->
                    for (d in docs.indices) {
                        val expected = docs[d]
                        val actual = reader.get(d)
                        if (expected.isEmpty()) {
                            assertNull(actual, "doc=$d mode=$mode")
                        } else {
                            assertEquals(expected, actual, "doc=$d mode=$mode")
                            assertEquals(expected.first(), reader.get(d, fields.first { it.number == expected.first().fieldNumber }.name))
                        }
                    }
                }
            }
        }
    }

    @Test
    fun offsetsWithoutPositionsAndEmptySegmentRoundTrip() {
        val fi = FieldInfo("onlyOff", 2, storeTermVectors = true)
        val infos = FieldInfos(listOf(fi))
        val singleSeg = segment.copy(maxDoc = 1)
        val singleDoc = listOf(
            listOf(
                FieldTermVector(
                    fieldNumber = 2,
                    terms = listOf(
                        TermVectorEntry(
                            term = "hello".encodeToByteArray(),
                            freq = 2,
                            startOffsets = intArrayOf(4, 20),
                            endOffsets = intArrayOf(9, 27),
                        ),
                    ),
                    hasPositions = false,
                    hasOffsets = true,
                    hasPayloads = false,
                ),
            ),
        )
        for (mode in listOf(Lucene90TermVectorsFormat.BEST_SPEED, Lucene90TermVectorsFormat.BEST_COMPRESSION)) {
            val dir = ByteArrayDirectory()
            Lucene90TermVectorsFormat.write(dir, singleSeg, singleDoc, mode = mode)
            Lucene90TermVectorsFormat.open(dir, singleSeg, infos, mode = mode).use { r ->
                assertEquals(singleDoc[0], r.get(0))
            }

            val emptyDir = ByteArrayDirectory()
            val emptySeg = segment.copy(maxDoc = 0)
            Lucene90TermVectorsFormat.write(emptyDir, emptySeg, emptyList(), mode = mode)
            Lucene90TermVectorsFormat.open(emptyDir, emptySeg, infos, mode = mode).close()
        }
    }

    private fun FieldTermVector(
        fieldNumber: Int,
        terms: List<TermVectorEntry>,
        hasPos: Boolean,
        hasOffsets: Boolean,
        hasPayloads: Boolean,
    ): FieldTermVector = FieldTermVector(
        fieldNumber = fieldNumber,
        terms = terms,
        hasPositions = hasPos,
        hasOffsets = hasOffsets,
        hasPayloads = hasPayloads,
    )

    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        val len = minOf(a.size, b.size)
        for (i in 0 until len) {
            val cmp = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (cmp != 0) return cmp
        }
        return a.size.compareTo(b.size)
    }
}
