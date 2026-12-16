package com.oddlyclever.kucene.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.apache.lucene.store.BufferedIndexInput as LuceneBufferedIndexInput
import org.apache.lucene.store.ByteBuffersDirectory as LuceneByteBuffersDirectory
import org.apache.lucene.store.IOContext as LuceneIOContext

class LuceneStoreIoParityTest {
    @Test
    fun indexInputRandomAccessSliceAndBufferedWrapMatchLucene106() {
        val kDir = ByteBuffersDirectory()
        val lDir = LuceneByteBuffersDirectory()

        kDir.createOutput("seg.bin").use { kOut ->
            lDir.createOutput("seg.bin", LuceneIOContext.DEFAULT).use { lOut ->
                for (i in 0 until 32) {
                    val v = i * 17 - 100
                    kOut.writeInt(v)
                    lOut.writeInt(v)
                }
                val txt = "kucene-store-parity"
                kOut.writeString(txt)
                lOut.writeString(txt)
            }
        }

        kDir.openInput("seg.bin").use { kIn ->
            lDir.openInput("seg.bin", LuceneIOContext.DEFAULT).use { lIn ->
                assertEquals(lIn.isEfficientFor(LuceneIOContext.DEFAULT), kIn.isEfficientFor(IOContext.DEFAULT))
                assertFalse(lIn.isLoaded().isPresent)
                assertNull(kIn.isLoaded())
                lIn.prefetch(0L, 16L)
                kIn.prefetch(0L, 16L)

                kIn.skipBytes(20L)
                lIn.skipBytes(20L)
                assertEquals(lIn.filePointer, kIn.filePointer)
                assertEquals(lIn.readInt(), kIn.readInt())

                val kRa = kIn.randomAccessSlice(40L, 48L)
                val lRa = lIn.randomAccessSlice(40L, 48L)
                assertEquals(lRa.length(), kRa.length)
                assertEquals(lRa.readByte(0L), kRa.readByte(0L))
                assertEquals(lRa.readShort(2L), kRa.readShort(2L))
                assertEquals(lRa.readInt(8L), kRa.readInt(8L))
                assertEquals(lRa.readLong(16L), kRa.readLong(16L))
                val kBuf = ByteArray(12)
                val lBuf = ByteArray(12)
                kRa.readBytes(24L, kBuf, 0, 12)
                lRa.readBytes(24L, lBuf, 0, 12)
                assertContentEquals(lBuf, kBuf)

                val kWrapped = BufferedIndexInput.wrap("slice", kIn, 128L, kIn.length - 128L)
                val lWrapped = LuceneBufferedIndexInput.wrap("slice", lIn, 128L, lIn.length() - 128L)
                kWrapped.use { kw ->
                    lWrapped.use { lw ->
                        assertEquals(lw.length(), kw.length)
                        assertEquals(lw.readString(), kw.readString())
                        assertTrue(kw.filePointer == lw.filePointer)
                    }
                }
            }
        }
    }
}
