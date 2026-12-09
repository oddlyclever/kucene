package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.ScalarEncoding
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.dedup.DedupHnswScalarQuantizedVectorsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.dedup.DedupHnswVectorsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.idversion.IDVersionPostingsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.idversion.VersionBlockTreeTermsWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.apache.lucene.sandbox.codecs.dedup.DedupHnswScalarQuantizedVectorsFormat as LuceneDedupHnswScalarQuantizedVectorsFormat
import org.apache.lucene.sandbox.codecs.dedup.DedupHnswVectorsFormat as LuceneDedupHnswVectorsFormat
import org.apache.lucene.sandbox.codecs.idversion.IDVersionPostingsFormat as LuceneIDVersionPostingsFormat
import org.apache.lucene.sandbox.codecs.idversion.VersionBlockTreeTermsWriter as LuceneVersionBlockTreeTermsWriter
import org.apache.lucene.util.BytesRef as LuceneBytesRef

class LuceneSandboxCodecsParityTest {
    @Test
    fun idVersionLongByteEncodingAndConstantsMatchLucene106() {
        assertEquals(LuceneIDVersionPostingsFormat.MIN_VERSION, IDVersionPostingsFormat.MIN_VERSION)
        assertEquals(LuceneIDVersionPostingsFormat.MAX_VERSION, IDVersionPostingsFormat.MAX_VERSION)
        assertEquals(
            LuceneVersionBlockTreeTermsWriter.DEFAULT_MIN_BLOCK_SIZE,
            VersionBlockTreeTermsWriter.DEFAULT_MIN_BLOCK_SIZE,
        )
        assertEquals(
            LuceneVersionBlockTreeTermsWriter.DEFAULT_MAX_BLOCK_SIZE,
            VersionBlockTreeTermsWriter.DEFAULT_MAX_BLOCK_SIZE,
        )
        assertEquals(LuceneIDVersionPostingsFormat().name, IDVersionPostingsFormat().getName())

        val versions = listOf(0L, 1L, 42L, Int.MAX_VALUE.toLong(), IDVersionPostingsFormat.MAX_VERSION)
        for (v in versions) {
            val luceneBytes = LuceneBytesRef(ByteArray(8))
            LuceneIDVersionPostingsFormat.longToBytes(v, luceneBytes)
            val kuceneBytes = BytesRef(ByteArray(8))
            IDVersionPostingsFormat.longToBytes(v, kuceneBytes)

            assertContentEquals(
                luceneBytes.bytes.copyOfRange(luceneBytes.offset, luceneBytes.offset + luceneBytes.length),
                kuceneBytes.toByteArray(),
            )
            assertEquals(
                LuceneIDVersionPostingsFormat.bytesToLong(luceneBytes),
                IDVersionPostingsFormat.bytesToLong(kuceneBytes),
            )
        }

        assertFailsWith<IllegalArgumentException> {
            LuceneIDVersionPostingsFormat.longToBytes(-1L, LuceneBytesRef(ByteArray(8)))
        }
        assertFailsWith<IllegalArgumentException> {
            IDVersionPostingsFormat.longToBytes(-1L, BytesRef(ByteArray(8)))
        }
        assertFailsWith<IllegalArgumentException> {
            LuceneIDVersionPostingsFormat.longToBytes(
                LuceneIDVersionPostingsFormat.MAX_VERSION + 1L,
                LuceneBytesRef(ByteArray(8)),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            IDVersionPostingsFormat.longToBytes(
                IDVersionPostingsFormat.MAX_VERSION + 1L,
                BytesRef(ByteArray(8)),
            )
        }
    }

    @Test
    fun dedupHnswFormatsMatchLucene106NamesAndDimensions() {
        val luceneDedup = LuceneDedupHnswVectorsFormat()
        val kuceneDedup = DedupHnswVectorsFormat()
        assertEquals(luceneDedup.name, kuceneDedup.getName())
        assertEquals(luceneDedup.getMaxDimensions("f"), kuceneDedup.getMaxDimensions("f"))

        val luceneQuant = LuceneDedupHnswScalarQuantizedVectorsFormat()
        val kuceneQuant = DedupHnswScalarQuantizedVectorsFormat(ScalarEncoding.UnsignedByte)
        assertEquals(luceneQuant.name, kuceneQuant.getName())
        assertEquals(luceneQuant.getMaxDimensions("f"), kuceneQuant.getMaxDimensions("f"))
    }
}
