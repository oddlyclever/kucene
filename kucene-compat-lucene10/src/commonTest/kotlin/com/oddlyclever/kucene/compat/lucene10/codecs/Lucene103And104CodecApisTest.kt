package com.oddlyclever.kucene.compat.lucene10.codecs

import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene10.Lucene103BlockTreeTermsReader
import com.oddlyclever.kucene.compat.lucene10.Lucene103BlockTreeTermsWriter
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsReader
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsWriter
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene103.blocktree.FieldReader
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene104.ForUtil
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene104.PostingIndexInput
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Lucene103And104CodecApisTest {

    @Test
    fun forUtilAndPostingIndexInputEncodeDecodeRoundTrip() {
        val dir = ByteBuffersDirectory()
        val forUtil = ForUtil()
        val values = IntArray(ForUtil.BLOCK_SIZE) { (it * 7) % 61 }
        val deltas = IntArray(ForUtil.BLOCK_SIZE) { (it % 5) + 1 }

        dir.createOutput("postings.bin", IOContext.DEFAULT).use { out ->
            forUtil.encode(values, bitsPerValue = 6, out = out)
            forUtil.encodeDeltas(deltas, bitsPerValue = 3, out = out)
        }

        dir.openInput("postings.bin", IOContext.READONCE).use { inp ->
            val pii = PostingIndexInput(inp, forUtil)
            val decodedValues = IntArray(ForUtil.BLOCK_SIZE)
            pii.decode(bitsPerValue = 6, ints = decodedValues)
            assertContentEquals(values, decodedValues)

            val decodedDocs = IntArray(ForUtil.BLOCK_SIZE)
            pii.decodeDeltas(bitsPerValue = 3, base = 100, ints = decodedDocs)
            var expected = 100
            for (i in 0 until ForUtil.BLOCK_SIZE) {
                expected += deltas[i]
                assertEquals(expected, decodedDocs[i])
            }
        }
    }

    @Test
    fun fieldReaderAndStatsExposeBlockTreeMetadataAndTermsEnum() {
        val dir = ByteBuffersDirectory()
        val fieldInfo = FieldInfo(
            name = "body",
            number = 0,
            indexOptions = IndexOptions.DocsAndFreqsAndPositions,
        )
        val fieldInfos = FieldInfos(listOf(fieldInfo))
        val seg = SegmentInfo(
            name = "_0",
            id = ByteArray(16) { (it + 1).toByte() },
            version = LuceneVersion.LUCENE_10_6_0,
            minVersion = LuceneVersion.LUCENE_10_6_0,
            maxDoc = 3,
            isCompoundFile = false,
            codecName = "Lucene104",
        )

        val postingsWriter = Lucene104PostingsWriter(
            dir = dir,
            segment = seg,
            segmentSuffix = "",
            hasProx = true,
            hasPayloads = false,
            hasOffsets = false,
        )
        Lucene103BlockTreeTermsWriter(dir, seg, "", postingsWriter).use { termsWriter ->
            termsWriter.writeField(
                fieldInfo,
                sequenceOf(
                    "alpha".encodeToByteArray() to com.oddlyclever.kucene.compat.lucene10.TermPostings(
                        docs = intArrayOf(0, 2),
                        freqs = intArrayOf(1, 3),
                        positions = intArrayOf(0, 1, 2, 4),
                        startOffsets = null,
                        endOffsets = null,
                        payloads = null,
                    ),
                    "beta".encodeToByteArray() to com.oddlyclever.kucene.compat.lucene10.TermPostings(
                        docs = intArrayOf(1),
                        freqs = intArrayOf(2),
                        positions = intArrayOf(0, 5),
                        startOffsets = null,
                        endOffsets = null,
                        payloads = null,
                    ),
                ),
            )
        }

        val postingsReader = Lucene104PostingsReader(
            dir = dir,
            segment = seg,
            segmentSuffix = "",
            hasProx = true,
            hasPayloadsOrOffsets = false,
        )
        val termsReader = Lucene103BlockTreeTermsReader(dir, seg, fieldInfos, "", postingsReader)
        val bodyTerms = termsReader.terms("body")!!
        val fr = FieldReader("_0", bodyTerms, termsReader)

        assertEquals("alpha", fr.getMin().decodeToString())
        assertEquals("beta", fr.getMax().decodeToString())
        assertEquals(2L, fr.size())
        assertEquals(6L, fr.sumTotalTermFreq())
        assertEquals(3L, fr.getSumDocFreq())
        assertEquals(3, fr.docCount())
        assertTrue(fr.hasFreqs())
        assertTrue(fr.hasPositions())

        val stats = fr.getStats()
        assertEquals("_0", stats.segment)
        assertEquals("body", stats.field)
        assertEquals(2L, stats.totalTermCount)
        assertTrue(stats.totalTermBytes == 9L)

        val te = fr.iterator()
        assertTrue(te.seekExact("alpha"))
        val pe = te.postings(0)
        assertEquals(0, pe.nextDoc())
        assertEquals(2, pe.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, pe.nextDoc())
        termsReader.close()
    }
}
