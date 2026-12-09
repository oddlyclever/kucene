package com.oddlyclever.kucene.nativeformat.v1

import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene10.Lucene103BlockTreeTermsReader
import com.oddlyclever.kucene.compat.lucene10.Lucene103BlockTreeTermsWriter
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsReader
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsWriter
import com.oddlyclever.kucene.compat.lucene10.TermPostings
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.time.TimeSource

/**
 * Benchmarks `Lucene104PostingsWriter`/`Lucene104PostingsReader` (256-int FOR/PFOR) against a plain
 * 128-int bit-packed Frame-of-Reference baseline across dense and sparse distributions to ground the
 * RAD-0001 addendum measurement check on both JVM and Kotlin/Native.
 */
class PostingsCodecBenchmarkTest {
    @Test
    fun benchmarkLucene104VsPlain128ForDecode() {
        val count = 32_768
        val denseDocs = IntArray(count)
        val denseFreqs = IntArray(count)
        var d = 0
        for (i in 0 until count) {
            d += 1 + (i % 3)
            denseDocs[i] = d
            denseFreqs[i] = 1 + (i % 4)
        }

        val sparseDocs = IntArray(count)
        val sparseFreqs = IntArray(count)
        var s = 0
        for (i in 0 until count) {
            s += 7 + ((i * 131) % 1993)
            sparseDocs[i] = s
            sparseFreqs[i] = if (i % 20 == 0) 3 else 1
        }

        runSuite("dense", denseDocs, denseFreqs)
        runSuite("sparse", sparseDocs, sparseFreqs)
    }

    private fun runSuite(label: String, docs: IntArray, freqs: IntArray) {
        val segId = IndexFileNames.randomId()
        val segInfo = SegmentInfo(
            name = "_0",
            id = segId,
            version = LuceneVersion.LUCENE_10_6_0,
            minVersion = LuceneVersion.LUCENE_10_6_0,
            maxDoc = docs.last() + 1,
            isCompoundFile = false,
            codecName = "Bench",
        )
        val field = FieldInfo(
            name = "body",
            number = 0,
            storeTermVectors = false,
            omitNorms = true,
            storePayloads = false,
            indexOptions = IndexOptions.DocsAndFreqs,
        )
        val fieldInfos = com.oddlyclever.kucene.compat.lucene.FieldInfos(listOf(field))
        val dir104 = ByteArrayDirectory()
        val pw = Lucene104PostingsWriter(dir104, segInfo, "b", hasProx = false, hasPayloads = false, hasOffsets = false)
        Lucene103BlockTreeTermsWriter(dir104, segInfo, "b", pw).use { tw ->
            tw.writeField(field, sequenceOf("term".encodeToByteArray() to TermPostings(docs, freqs, null, null, null, null)))
        }
        val bytes104 = dir104.fileLength("_0_b.doc")

        val plainBytes = encodePlainFor128(docs, freqs)

        // Warmup + timed decodes
        val iterations = 25
        val clock = TimeSource.Monotonic

        Lucene103BlockTreeTermsReader(
            dir104,
            segInfo,
            fieldInfos,
            "b",
            Lucene104PostingsReader(dir104, segInfo, "b", hasProx = false, hasPayloadsOrOffsets = false),
        ).use { reader104 ->
            val ft = reader104.terms("body")!!
            val state = reader104.seekExact(ft, "term".encodeToByteArray())!!.state
            repeat(3) {
                val decoded = reader104.postings.postings(field, state)
                assertContentEquals(docs, decoded.docs)
                assertContentEquals(freqs, decoded.freqs)
            }
            val start104 = clock.markNow()
            var sink104 = 0L
            repeat(iterations) {
                val decoded = reader104.postings.postings(field, state)
                sink104 += decoded.docs.last()
            }
            val elapsed104 = start104.elapsedNow()

            val plainDocsOut = IntArray(docs.size)
            val plainFreqsOut = IntArray(docs.size)
            repeat(3) {
                decodePlainFor128(plainBytes, docs.size, plainDocsOut, plainFreqsOut)
                assertContentEquals(docs, plainDocsOut)
                assertContentEquals(freqs, plainFreqsOut)
            }
            val startPlain = clock.markNow()
            var sinkPlain = 0L
            repeat(iterations) {
                decodePlainFor128(plainBytes, docs.size, plainDocsOut, plainFreqsOut)
                sinkPlain += plainDocsOut[docs.size - 1]
            }
            val elapsedPlain = startPlain.elapsedNow()

            assertEquals(sink104, sinkPlain)
            println(
                "BENCHMARK[$label]: lucene104Bytes=$bytes104 plain128Bytes=${plainBytes.size} " +
                    "lucene104Decode=${elapsed104.inWholeMicroseconds / iterations}us/iter " +
                    "plain128Decode=${elapsedPlain.inWholeMicroseconds / iterations}us/iter",
            )
        }
    }

    private fun encodePlainFor128(docs: IntArray, freqs: IntArray): ByteArray {
        val out = ByteArrayDataOutput()
        val blockSize = 128
        var prev = 0
        var idx = 0
        val deltas = IntArray(blockSize)
        val blockFreqs = IntArray(blockSize)
        while (idx < docs.size) {
            val len = minOf(blockSize, docs.size - idx)
            var maxDelta = 0
            var allFreqOne = true
            var maxFreq = 0
            for (i in 0 until len) {
                val delta = docs[idx + i] - prev
                deltas[i] = delta
                prev = docs[idx + i]
                if (delta > maxDelta) maxDelta = delta
                val f = freqs[idx + i]
                blockFreqs[i] = f
                if (f != 1) allFreqOne = false
                if (f > maxFreq) maxFreq = f
            }
            val dBits = if (maxDelta == 0) 0 else 32 - maxDelta.countLeadingZeroBits()
            val fBits = if (allFreqOne) 0 else 32 - maxFreq.countLeadingZeroBits()
            out.writeByte(((dBits shl 1) or (if (allFreqOne) 0 else 1)).toByte())
            packInts(deltas, len, dBits, out)
            if (!allFreqOne) {
                out.writeByte(fBits.toByte())
                packInts(blockFreqs, len, fBits, out)
            }
            idx += len
        }
        return out.toByteArray()
    }

    private fun decodePlainFor128(bytes: ByteArray, total: Int, docsOut: IntArray, freqsOut: IntArray) {
        val inp = ByteArrayDataInput(bytes)
        val blockSize = 128
        var prev = 0
        var idx = 0
        val tmp = IntArray(blockSize)
        while (idx < total) {
            val len = minOf(blockSize, total - idx)
            val header = inp.readByte().toInt() and 0xFF
            val dBits = header ushr 1
            val hasFreqs = (header and 1) != 0
            unpackInts(inp, len, dBits, tmp)
            for (i in 0 until len) {
                prev += tmp[i]
                docsOut[idx + i] = prev
            }
            if (hasFreqs) {
                val fBits = inp.readByte().toInt() and 0xFF
                unpackInts(inp, len, fBits, tmp)
                for (i in 0 until len) freqsOut[idx + i] = tmp[i]
            } else {
                for (i in 0 until len) freqsOut[idx + i] = 1
            }
            idx += len
        }
    }

    private fun packInts(values: IntArray, count: Int, bits: Int, out: ByteArrayDataOutput) {
        if (bits == 0) return
        var bitBuf = 0L
        var bitsInBuf = 0
        val mask = if (bits == 32) 0xFFFFFFFFL else (1L shl bits) - 1L
        for (i in 0 until count) {
            bitBuf = bitBuf or ((values[i].toLong() and mask) shl bitsInBuf)
            bitsInBuf += bits
            while (bitsInBuf >= 8) {
                out.writeByte((bitBuf and 0xFFL).toByte())
                bitBuf = bitBuf ushr 8
                bitsInBuf -= 8
            }
        }
        if (bitsInBuf > 0) {
            out.writeByte((bitBuf and 0xFFL).toByte())
        }
    }

    private fun unpackInts(inp: ByteArrayDataInput, count: Int, bits: Int, out: IntArray) {
        if (bits == 0) {
            for (i in 0 until count) out[i] = 0
            return
        }
        var bitBuf = 0L
        var bitsInBuf = 0
        val mask = if (bits == 32) 0xFFFFFFFFL else (1L shl bits) - 1L
        for (i in 0 until count) {
            while (bitsInBuf < bits) {
                bitBuf = bitBuf or ((inp.readByte().toLong() and 0xFFL) shl bitsInBuf)
                bitsInBuf += 8
            }
            out[i] = (bitBuf and mask).toInt()
            bitBuf = bitBuf ushr bits
            bitsInBuf -= bits
        }
    }
}
