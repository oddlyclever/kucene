package com.oddlyclever.kucene.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoreIoGapClosureTest {
    @Test
    fun indexInputSkipBytesRandomAccessSliceAndHintsWork() {
        val dir = ByteArrayDirectory()
        dir.createOutput("data.bin").use { out ->
            for (i in 0 until 64) {
                out.writeByte((i * 3 and 0xFF).toByte())
            }
            out.writeShort(0x1234.toShort())
            out.writeInt(0x76543210)
            out.writeLong(0x0102030405060708L)
        }

        dir.openInput("data.bin").use { input ->
            input.prefetch(0L, 16L)
            input.updateIOContext(IOContext.DEFAULT)
            assertTrue(input.isEfficientFor(IOContext.DEFAULT))
            assertNull(input.isLoaded())

            input.skipBytes(10L)
            assertEquals(10L, input.filePointer)
            assertEquals((10 * 3 and 0xFF).toByte(), input.readByte())
            assertFailsWith<IllegalArgumentException> { input.skipBytes(-1L) }

            val ra = input.randomAccessSlice(64L, 14L)
            assertEquals(14L, ra.length)
            assertEquals(0x1234.toShort(), ra.readShort(0L))
            assertEquals(0x76543210, ra.readInt(2L))
            assertEquals(0x0102030405060708L, ra.readLong(6L))
            ra.prefetch(0L, 14L)
            assertNull(ra.isLoaded())
            // Random reads on the slice must not move the original IndexInput pointer.
            assertEquals(11L, input.filePointer)
        }
    }

    @Test
    fun byteBuffersIndexInputAndBufferedWrapMatchContracts() {
        val bbDir = ByteBuffersDirectory()
        bbDir.createOutput("bb.bin").use { out ->
            for (i in 0 until 20) {
                out.writeInt(i * 11)
            }
        }

        bbDir.openInput("bb.bin").use { bbIn ->
            bbIn.skipBytes(8L)
            assertEquals(22, bbIn.readInt())
            bbIn.prefetch(0L, 16L)
            assertNull(bbIn.isLoaded())

            val ra = bbIn.randomAccessSlice(16L, 24L)
            assertEquals(24L, ra.length)
            assertEquals(44, ra.readInt(0L))
            assertEquals(99, ra.readInt(20L))

            val wrapped = BufferedIndexInput.wrap("mid", bbIn, 12L, 20L)
            wrapped.use { w ->
                assertEquals(20L, w.length)
                assertEquals(33, w.readInt())
                w.skipBytes(8L)
                assertEquals(66, w.readInt())
                val cloned = w.clone()
                cloned.seek(4L)
                assertEquals(44, cloned.readInt())
            }
            // Closing the wrapped slice must leave the parent IndexInput usable.
            bbIn.seek(0L)
            assertEquals(0, bbIn.readInt())

            assertFailsWith<IllegalArgumentException> {
                BufferedIndexInput.wrap("neg", bbIn, -1L, 4L)
            }
            assertFailsWith<IllegalArgumentException> {
                BufferedIndexInput.wrap("oob", bbIn, 70L, 20L)
            }

            val buf = ByteArray(8)
            ra.readBytes(0L, buf, 0, 8)
            assertContentEquals(
                byteArrayOf(44, 0, 0, 0, 55, 0, 0, 0),
                buf,
            )
        }
    }

    @Test
    fun checksumIndexInputSkipBytesUpdatesChecksum() {
        val dir = ByteArrayDirectory()
        dir.createOutput("crc.bin").use { out ->
            for (i in 0 until 32) {
                out.writeByte((i + 1).toByte())
            }
        }

        val fullCrc = dir.openInput("crc.bin").use { raw ->
            BufferedChecksumIndexInput(raw).use { chk ->
                val all = ByteArray(32)
                chk.readBytes(all, 0, 32)
                chk.checksum
            }
        }
        val skippedCrc = dir.openInput("crc.bin").use { raw ->
            BufferedChecksumIndexInput(raw).use { chk ->
                chk.seek(20L)
                val tail = ByteArray(12)
                chk.readBytes(tail, 0, 12)
                chk.checksum
            }
        }
        assertEquals(fullCrc, skippedCrc)
    }
}
