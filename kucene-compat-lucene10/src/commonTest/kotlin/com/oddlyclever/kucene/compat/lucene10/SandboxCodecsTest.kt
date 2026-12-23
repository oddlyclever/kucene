package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.ScalarEncoding
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.dedup.DedupHnswScalarQuantizedVectorsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.dedup.DedupHnswVectorsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.idversion.IDVersionPostingsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.idversion.IDVersionSegmentTermsEnum
import com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.idversion.VersionBlockTreeTermsReader
import com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.idversion.VersionBlockTreeTermsWriter
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import com.oddlyclever.kucene.store.index.VectorEncoding
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SandboxCodecsTest {
    @Test
    fun dedupHnswFormatsDeduplicateAndRoundTripFloatAndByteVectors() {
        for (format in listOf(
            DedupHnswVectorsFormat(),
            DedupHnswScalarQuantizedVectorsFormat(ScalarEncoding.UnsignedByte),
        )) {
            val dir = ByteBuffersDirectory()
            val si = SegmentInfo("_0", ByteArray(16) { 1 }, 4, "TestCodec")
            val floatFi = FieldInfo("fvec", 0, vectorDimension = 3, vectorEncoding = VectorEncoding.FLOAT32)
            val byteFi = FieldInfo("bvec", 1, vectorDimension = 2, vectorEncoding = VectorEncoding.BYTE)
            val fi = FieldInfos(listOf(floatFi, byteFi))
            val writeState = SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fi)

            @Suppress("UNCHECKED_CAST")
            format.fieldsWriter(writeState).use { writer ->
                val fw = writer.addField(floatFi) as com.oddlyclever.kucene.compat.lucene.codecs.KnnFieldVectorsWriter<FloatArray>
                fw.addValue(0, floatArrayOf(1f, 2f, 3f))
                fw.addValue(1, floatArrayOf(1f, 2f, 3f))
                fw.addValue(2, floatArrayOf(4f, 5f, 6f))

                val bw = writer.addField(byteFi) as com.oddlyclever.kucene.compat.lucene.codecs.KnnFieldVectorsWriter<ByteArray>
                bw.addValue(0, byteArrayOf(7, 8))
                bw.addValue(2, byteArrayOf(7, 8))
                writer.flush(4, null)
                writer.finish()
            }

            val readState = SegmentReadState(dir, si, fi)
            format.fieldsReader(readState).use { reader ->
                reader.checkIntegrity()
                val fVals = assertNotNull(reader.getFloatVectorValues("fvec"))
                assertEquals(3, fVals.dimension())
                assertEquals(3, fVals.size())
                assertContentEquals(floatArrayOf(1f, 2f, 3f), fVals.vectorValue(0))
                assertContentEquals(floatArrayOf(1f, 2f, 3f), fVals.vectorValue(1))
                assertContentEquals(floatArrayOf(4f, 5f, 6f), fVals.vectorValue(2))

                val bVals = assertNotNull(reader.getByteVectorValues("bvec"))
                assertEquals(2, bVals.dimension())
                assertEquals(2, bVals.size())
                assertContentEquals(byteArrayOf(7, 8), bVals.vectorValue(0))
                assertEquals(2, bVals.ordToDoc(1))
            }
        }
    }

    @Test
    fun idVersionPostingsFormatRoundTripsAndPrunesByMinVersion() {
        val buf = BytesRef(ByteArray(8))
        IDVersionPostingsFormat.longToBytes(123456789L, buf)
        assertEquals(123456789L, IDVersionPostingsFormat.bytesToLong(buf))
        assertFailsWith<IllegalArgumentException> { IDVersionPostingsFormat.longToBytes(-1L, buf) }
        assertFailsWith<IllegalArgumentException> {
            IDVersionPostingsFormat.longToBytes(IDVersionPostingsFormat.MAX_VERSION + 1L, buf)
        }

        val dir = ByteBuffersDirectory()
        val si = SegmentInfo("_v0", ByteArray(16) { 2 }, 2, "TestCodec")
        val fi = FieldInfos(listOf(FieldInfo("id", 0, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS, storePayloads = true)))
        val idVersions = listOf("id-a" to (0 to 10L), "id-b" to (1 to 25L))

        val fields = object : Fields() {
            override fun iterator(): Iterator<String> = listOf("id").iterator()
            override fun size(): Int = 1
            override fun terms(field: String): Terms? {
                if (field != "id") return null
                return object : Terms() {
                    override fun size(): Long = idVersions.size.toLong()
                    override fun docCount(): Int = idVersions.size
                    override fun sumTotalTermFreq(): Long = idVersions.size.toLong()
                    override fun iterator(): TermsEnum = object : TermsEnum() {
                        private var idx = -1
                        override fun next(): String? = (++idx).let { if (it < idVersions.size) idVersions[it].first else null }
                        override fun seekCeil(term: String): SeekStatus {
                            idx = idVersions.indexOfFirst { it.first == term }
                            return if (idx >= 0) SeekStatus.FOUND else SeekStatus.END
                        }
                        override fun term(): String = idVersions[idx].first
                        override fun docFreq(): Int = 1
                        override fun totalTermFreq(): Long = 1L
                        override fun postings(flags: Int): PostingsEnum {
                            val (doc, ver) = idVersions[idx].second
                            val payload = IDVersionPostingsFormat.longToBytes(ver).toByteArray()
                            return object : PostingsEnum() {
                                private var cur = -1
                                override fun docID(): Int = cur
                                override fun nextDoc(): Int {
                                    cur = if (cur == -1) doc else NO_MORE_DOCS
                                    return cur
                                }
                                override fun advance(target: Int): Int = slowAdvance(target)
                                override fun cost(): Long = 1L
                                override fun freq(): Int = 1
                                override fun nextPosition(): Int = 0
                                override fun startOffset(): Int = -1
                                override fun endOffset(): Int = -1
                                override fun payload(): ByteArray = payload
                            }
                        }
                    }
                }
            }
        }

        val format = IDVersionPostingsFormat()
        val writeState = SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fi)
        format.fieldsConsumer(writeState).use { consumer ->
            assertTrue(consumer is VersionBlockTreeTermsWriter)
            consumer.write(fields, null)
        }

        val readState = SegmentReadState(dir, si, fi)
        format.fieldsProducer(readState).use { producer ->
            assertTrue(producer is VersionBlockTreeTermsReader)
            producer.checkIntegrity()
            val terms = assertNotNull(producer.terms("id"))
            val te = terms.iterator() as IDVersionSegmentTermsEnum
            assertTrue(te.seekExact(BytesRef("id-b".encodeToByteArray()), 20L))
            assertEquals(25L, te.getVersion())
            assertFalse(te.seekExact(BytesRef("id-a".encodeToByteArray()), 15L))
            assertFalse(te.seekExact(BytesRef("id-b".encodeToByteArray()), 25L))
            assertEquals(SeekStatus.FOUND, te.seekCeil("id-a"))
            assertEquals(10L, te.getVersion())
        }
    }
}
