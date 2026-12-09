package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.codecs.compressing.CompressionMode as KCompressionMode
import com.oddlyclever.kucene.store.ByteBuffersDataInput as KByteBuffersDataInput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput as KByteBuffersDataOutput
import com.oddlyclever.kucene.store.index.FieldInfo as KFieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos as KFieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions as KIndexOptions
import com.oddlyclever.kucene.store.index.MergeState as KMergeState
import com.oddlyclever.kucene.store.index.SegmentInfo as KSegmentInfo
import com.oddlyclever.kucene.compat.lucene.codecs.compressing.MatchingReaders as KMatchingReaders
import org.apache.lucene.codecs.compressing.CompressionMode as LCompressionMode
import org.apache.lucene.store.ByteBuffersDataInput as LByteBuffersDataInput
import org.apache.lucene.store.ByteBuffersDataOutput as LByteBuffersDataOutput
import org.apache.lucene.util.BytesRef as LBytesRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneCodecsAndCompressingParityTest {

    @Test
    fun compressionModesCrossDecompressWithLucene1060() {
        val payloads = listOf(
            "Lucene compressing block wire parity check ".repeat(12).encodeToByteArray(),
            ByteArray(256) { ((it * 31) and 0x7f).toByte() },
        )
        val modes = listOf(
            KCompressionMode.FAST to LCompressionMode.FAST,
            KCompressionMode.FAST_DECOMPRESSION to LCompressionMode.FAST_DECOMPRESSION,
            KCompressionMode.HIGH_COMPRESSION to LCompressionMode.HIGH_COMPRESSION,
        )

        for (payload in payloads) {
            for ((kMode, lMode) in modes) {
                // 1. Kucene compresses -> Lucene decompresses (full and slice)
                val kOut = KByteBuffersDataOutput()
                kMode.newCompressor().use { comp ->
                    comp.compress(KByteBuffersDataInput(listOf(payload)), kOut)
                }
                val kEncoded = kOut.toArrayCopy()
                val lBytes = LBytesRef()
                lMode.newDecompressor().decompress(
                    org.apache.lucene.store.ByteArrayDataInput(kEncoded),
                    payload.size,
                    0,
                    payload.size,
                    lBytes,
                )
                assertContentEquals(payload, lBytes.bytes.copyOfRange(lBytes.offset, lBytes.offset + lBytes.length))

                val lSlice = LBytesRef()
                lMode.newDecompressor().decompress(
                    org.apache.lucene.store.ByteArrayDataInput(kEncoded),
                    payload.size,
                    5,
                    19,
                    lSlice,
                )
                assertContentEquals(
                    payload.copyOfRange(5, 24),
                    lSlice.bytes.copyOfRange(lSlice.offset, lSlice.offset + lSlice.length),
                )

                // 2. Lucene compresses -> Kucene decompresses (full and slice)
                val lOut = LByteBuffersDataOutput()
                lMode.newCompressor().use { comp ->
                    comp.compress(
                        LByteBuffersDataInput(listOf(java.nio.ByteBuffer.wrap(payload))),
                        lOut,
                    )
                }
                val lEncoded = lOut.toArrayCopy()
                val kFull = kMode.newDecompressor().decompressSlice(
                    KByteBuffersDataInput(listOf(lEncoded)),
                    payload.size,
                )
                assertContentEquals(payload, kFull.bytes.copyOfRange(kFull.offset, kFull.offset + kFull.length))

                val kSlice = BytesRefBuilder()
                kMode.newDecompressor().decompress(
                    KByteBuffersDataInput(listOf(lEncoded)),
                    payload.size,
                    offset = 5,
                    length = 19,
                    bytes = kSlice,
                )
                assertContentEquals(
                    payload.copyOfRange(5, 24),
                    kSlice.bytes().copyOfRange(0, kSlice.length()),
                )
            }
        }
    }

    @Test
    fun blockTermStateMatchesLuceneFields() {
        val k = BlockTermState.create().apply {
            ord = 7L
            docFreq = 11
            totalTermFreq = 29L
            termBlockOrd = 3
            blockFilePointer = 1024L
        }
        val l = (object : org.apache.lucene.codecs.BlockTermState() {}).apply {
            ord = 7L
            docFreq = 11
            totalTermFreq = 29L
            termBlockOrd = 3
            blockFilePointer = 1024L
        }
        assertEquals(l.ord, k.ord)
        assertEquals(l.docFreq, k.docFreq)
        assertEquals(l.totalTermFreq, k.totalTermFreq)
        assertEquals(l.termBlockOrd, k.termBlockOrd)
        assertEquals(l.blockFilePointer, k.blockFilePointer)
    }

    @Test
    fun matchingReadersMatchesLuceneSemantics() {
        val merged = KFieldInfos(
            listOf(
                KFieldInfo("title", 0, KIndexOptions.DOCS),
                KFieldInfo("body", 1, KIndexOptions.DOCS),
            ),
        )
        val sameSubset = KFieldInfos(listOf(KFieldInfo("body", 1, KIndexOptions.DOCS)))
        val mismatch = KFieldInfos(listOf(KFieldInfo("body", 0, KIndexOptions.DOCS)))
        val si = KSegmentInfo("_0", ByteArray(16) { 2 }, 1, "Lucene104")
        val ms = KMergeState(
            docMaps = arrayOf(KMergeState.DocMap { it }, KMergeState.DocMap { it }),
            segmentInfo = si,
            mergeFieldInfos = merged,
            fieldInfos = arrayOf(sameSubset, mismatch),
            liveDocs = arrayOf(null, null),
            maxDocs = intArrayOf(1, 1),
        )
        val kmr = KMatchingReaders(ms)
        assertEquals(true, kmr.matchingReaders[0])
        assertEquals(false, kmr.matchingReaders[1])
        assertEquals(1, kmr.count)
    }

    @Test
    fun competitiveImpactAccumulatorMatchesLuceneOutput() {
        val kAcc = CompetitiveImpactAccumulator()
        val lAcc = org.apache.lucene.codecs.CompetitiveImpactAccumulator()
        val samples = listOf(
            3 to 1L,
            5 to 1L,
            2 to 2L,
            8 to 4L,
            4 to 10L,
            6 to 200L,
            9 to 150L,
            7 to 300L,
        )
        for ((freq, norm) in samples) {
            kAcc.add(freq, norm)
            lAcc.add(freq, norm)
        }
        val kPairs = kAcc.getCompetitiveFreqNormPairs().map { it.freq to it.norm }
        val lPairs = lAcc.competitiveFreqNormPairs.map { it.freq to it.norm }
        assertEquals(lPairs, kPairs)
    }
}
