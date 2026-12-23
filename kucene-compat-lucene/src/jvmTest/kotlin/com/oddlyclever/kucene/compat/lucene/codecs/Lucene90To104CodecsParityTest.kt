package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.codecs.lucene104.OffHeapScalarQuantizedVectorValues
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.DeflateWithPresetDictCompressionMode as KDeflatePreset
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.IndexedDISI as KIndexedDISI
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.LZ4WithPresetDictCompressionMode as KLz4Preset
import com.oddlyclever.kucene.compat.lucene.codecs.lucene95.OrdToDocDISIReaderConfiguration as KOrdToDocCfg
import com.oddlyclever.kucene.store.ByteBuffersDataInput as KByteBuffersDataInput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput as KByteBuffersDataOutput
import com.oddlyclever.kucene.store.ByteBuffersDirectory as KByteBuffersDirectory
import com.oddlyclever.kucene.store.IOContext as KIOContext
import com.oddlyclever.kucene.store.index.DocsWithFieldSet as KDocsWithFieldSet
import org.apache.lucene.codecs.lucene104.OffHeapScalarQuantizedVectorValues as LOffHeapSQ
import org.apache.lucene.codecs.lucene90.DeflateWithPresetDictCompressionMode as LDeflatePreset
import org.apache.lucene.codecs.lucene90.LZ4WithPresetDictCompressionMode as LLz4Preset
import org.apache.lucene.codecs.lucene95.OrdToDocDISIReaderConfiguration as LOrdToDocCfg
import org.apache.lucene.index.DocsWithFieldSet as LDocsWithFieldSet
import org.apache.lucene.store.ByteArrayDataInput as LByteArrayDataInput
import org.apache.lucene.store.ByteBuffersDataInput as LByteBuffersDataInput
import org.apache.lucene.store.ByteBuffersDataOutput as LByteBuffersDataOutput
import org.apache.lucene.store.ByteBuffersDirectory as LByteBuffersDirectory
import org.apache.lucene.store.IOContext as LIOContext
import org.apache.lucene.util.BytesRef as LBytesRef
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class Lucene90To104CodecsParityTest {

    @Test
    fun presetDictCompressionModesCrossDecompressWithLucene1060() {
        val sample = (
            "preset dict lucene wire compatibility segment chunk repeated header " +
                "document term vector payload 0123456789abcdef "
            ).repeat(16).encodeToByteArray()

        val modes = listOf(
            KLz4Preset() to LLz4Preset(),
            KDeflatePreset() to LDeflatePreset(),
        )
        for ((kMode, lMode) in modes) {
            // Kucene -> Lucene
            val kOut = KByteBuffersDataOutput()
            kMode.newCompressor().use { comp ->
                comp.compress(KByteBuffersDataInput(listOf(sample)), kOut)
            }
            val kEncoded = kOut.toArrayCopy()
            val lRef = LBytesRef()
            lMode.newDecompressor().decompress(
                LByteArrayDataInput(kEncoded),
                sample.size,
                0,
                sample.size,
                lRef,
            )
            assertContentEquals(sample, lRef.bytes.copyOfRange(lRef.offset, lRef.offset + lRef.length))

            val lSlice = LBytesRef()
            val off = sample.size / 3
            lMode.newDecompressor().decompress(
                LByteArrayDataInput(kEncoded),
                sample.size,
                off,
                41,
                lSlice,
            )
            assertContentEquals(sample.copyOfRange(off, off + 41), lSlice.bytes.copyOfRange(lSlice.offset, lSlice.offset + lSlice.length))

            // Lucene -> Kucene
            val lOut = LByteBuffersDataOutput()
            lMode.newCompressor().use { comp ->
                comp.compress(LByteBuffersDataInput(listOf(ByteBuffer.wrap(sample))), lOut)
            }
            val lEncoded = lOut.toArrayCopy()
            val kRef = kMode.newDecompressor().decompressSlice(KByteBuffersDataInput(listOf(lEncoded)), sample.size)
            assertContentEquals(sample, kRef.bytes.copyOfRange(kRef.offset, kRef.offset + kRef.length))

            val kSub = BytesRefBuilder()
            kMode.newDecompressor().decompress(
                KByteBuffersDataInput(listOf(lEncoded)),
                sample.size,
                offset = off,
                length = 41,
                bytes = kSub,
            )
            assertContentEquals(sample.copyOfRange(off, off + 41), kSub.bytes().copyOfRange(0, kSub.length()))
        }
    }

    @Test
    fun ordToDocDisiMatchesLucene1060WireBytes() {
        val docs = listOf(2, 7, 15, 64, 513, 1900)
        val kDocs = KDocsWithFieldSet().apply { docs.forEach { add(it) } }
        val lDocs = LDocsWithFieldSet().apply { docs.forEach { add(it) } }

        val kDir = KByteBuffersDirectory()
        kDir.createOutput("vec", KIOContext.DEFAULT).use { kd ->
            kDir.createOutput("meta", KIOContext.DEFAULT).use { km ->
                KOrdToDocCfg.writeStoredMeta(4, km, kd, docs.size, 2048, kDocs)
            }
        }
        val lDir = LByteBuffersDirectory()
        lDir.createOutput("vec", LIOContext.DEFAULT).use { ld ->
            lDir.createOutput("meta", LIOContext.DEFAULT).use { lm ->
                LOrdToDocCfg.writeStoredMeta(4, lm, ld, docs.size, 2048, lDocs)
            }
        }

        val kMetaBytes = kDir.openInput("meta", KIOContext.READONCE).use { inp ->
            ByteArray(inp.length.toInt()).also { inp.readBytes(it, 0, it.size) }
        }
        val lMetaBytes = lDir.openInput("meta", LIOContext.READONCE).use { inp ->
            ByteArray(inp.length().toInt()).also { inp.readBytes(it, 0, it.size) }
        }
        val kVecBytes = kDir.openInput("vec", KIOContext.READONCE).use { inp ->
            ByteArray(inp.length.toInt()).also { inp.readBytes(it, 0, it.size) }
        }
        val lVecBytes = lDir.openInput("vec", LIOContext.READONCE).use { inp ->
            ByteArray(inp.length().toInt()).also { inp.readBytes(it, 0, it.size) }
        }

        assertContentEquals(lMetaBytes, kMetaBytes)
        assertContentEquals(lVecBytes, kVecBytes)

        // Read Lucene's bytes back with Kucene OrdToDocDISIReaderConfiguration & IndexedDISI
        kDir.createOutput("lm", KIOContext.DEFAULT).use { it.writeBytes(lMetaBytes, 0, lMetaBytes.size) }
        kDir.createOutput("lv", KIOContext.DEFAULT).use { it.writeBytes(lVecBytes, 0, lVecBytes.size) }
        kDir.openInput("lm", KIOContext.READONCE).use { km ->
            kDir.openInput("lv", KIOContext.READONCE).use { kv ->
                val cfg = KOrdToDocCfg.fromStoredMeta(km, docs.size)
                val disi: KIndexedDISI = cfg.getIndexedDISI(kv)
                val readDocs = ArrayList<Int>()
                while (true) {
                    val d = disi.nextDoc()
                    if (d == com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS) break
                    readDocs.add(d)
                }
                assertEquals(docs, readDocs)
                val mono = cfg.getDirectMonotonicReader(kv)
                for (i in docs.indices) {
                    assertEquals(docs[i].toLong(), mono.get(i.toLong()))
                }
            }
        }
    }

    @Test
    fun packNibblesMatchesLuceneByteForByte() {
        val unpacked = byteArrayOf(0, 1, 5, 15, 9, 2, 12, 7, 3, 14)
        val kPacked = ByteArray(5)
        val lPacked = ByteArray(5)
        OffHeapScalarQuantizedVectorValues.packNibbles(unpacked, kPacked)
        LOffHeapSQ.packNibbles(unpacked, lPacked)
        assertContentEquals(lPacked, kPacked)

        val kUnpacked = ByteArray(10)
        val lUnpacked = ByteArray(10)
        OffHeapScalarQuantizedVectorValues.unpackNibbles(kPacked, kUnpacked)
        LOffHeapSQ.unpackNibbles(lPacked, lUnpacked)
        assertContentEquals(lUnpacked, kUnpacked)
    }
}
