package com.oddlyclever.kucene.store

import org.apache.lucene.store.ByteBuffersDataOutput
import java.nio.file.Files
import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LuceneStoreCompatibilityTest {
    @Test
    fun crc32MatchesJavaUtilZipCrc32() {
        val samples = listOf(
            ByteArray(0),
            "Apache Lucene 10.6.0".encodeToByteArray(),
            ByteArray(32_768) { (it * 73 + 7).toByte() },
        )
        for (sample in samples) {
            val expected = CRC32().apply { update(sample) }.value
            assertEquals(expected, Crc32.compute(sample))
        }
    }

    @Test
    fun dataOutputMatchesLuceneByteBuffersDataOutput() {
        val kOut = ByteArrayDataOutput()
        val lOut = ByteBuffersDataOutput()

        val map = linkedMapOf("alpha" to "1", "beta" to "two")
        val set = linkedSetOf("seg0", "seg1", "seg2")

        kOut.writeByte(0x42)
        lOut.writeByte(0x42)

        kOut.writeShort((-12345).toShort())
        lOut.writeShort((-12345).toShort())

        kOut.writeInt(0x11223344)
        lOut.writeInt(0x11223344)

        kOut.writeLong(-0x1122334455667788L)
        lOut.writeLong(-0x1122334455667788L)

        for (v in listOf(0, 1, 127, 128, 16383, 16384, Int.MAX_VALUE)) {
            kOut.writeVInt(v)
            lOut.writeVInt(v)
        }
        for (v in listOf(0, -1, 1, -128, 128, -99999, 99999)) {
            kOut.writeZInt(v)
            lOut.writeZInt(v)
        }
        for (v in listOf(0L, 127L, 128L, 1L shl 40, Long.MAX_VALUE)) {
            kOut.writeVLong(v)
            lOut.writeVLong(v)
        }
        for (v in listOf(0L, -1L, 1L, -1234567890123L, 1234567890123L)) {
            kOut.writeZLong(v)
            lOut.writeZLong(v)
        }

        kOut.writeString("luc\u00E9ne-compatible")
        lOut.writeString("luc\u00E9ne-compatible")

        kOut.writeMapOfStrings(map)
        lOut.writeMapOfStrings(map)

        kOut.writeSetOfStrings(set)
        lOut.writeSetOfStrings(set)

        assertContentEquals(lOut.toArrayCopy(), kOut.toByteArray())
    }

    @Test
    fun fileChannelDirectoryAtomicWriteSyncReadAndLockWork() {
        val tempDir = Files.createTempDirectory("kucene-store-jvm")
        try {
            val dir = openFileSystemDirectory(tempDir.toString())
            val payload = ByteArray(25_000) { (it * 17).toByte() }

            dir.createTempOutput("segments", "tmp").use { out ->
                out.writeBEInt(0x3FD76C17)
                out.writeBytes(payload)
                out.writeInt(out.checksum.toInt())
                dir.rename(out.name, "segments_1")
            }
            dir.sync(listOf("segments_1"))
            dir.syncMetaData()

            assertEquals(listOf("segments_1"), dir.listAll())
            dir.openChecksumInput("segments_1").use { inp ->
                assertEquals(0x3FD76C17, inp.readBEInt())
                val actual = ByteArray(payload.size)
                inp.readBytes(actual)
                assertContentEquals(payload, actual)
                val computed = inp.checksum
                assertEquals(computed.toInt(), inp.readInt())
            }

            val lock = dir.obtainLock("write.lock")
            lock.ensureValid()
            assertFailsWith<LockObtainFailedException> { dir.obtainLock("write.lock") }
            lock.close()
            dir.close()
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun mmapDirectoryChunkedReadsSlicesClonesAndDeterministicUnmap() {
        val tempDir = Files.createTempDirectory("kucene-mmap-jvm")
        try {
            val dir = MMapDirectory(tempDir, maxChunkSize = 4096L)

            // 1. Empty 0-byte file
            dir.createOutput("empty.bin").close()
            dir.openInput("empty.bin").use { emptyIn ->
                assertEquals(0L, emptyIn.length)
                assertFailsWith<EndOfFileException> { emptyIn.readByte() }
            }

            // 2. Multi-chunk (~25 KiB) file with primitives straddling 4096 and 8192 chunk boundaries
            val expectedSize = 25_000
            val pad1 = ByteArray(4095) { (it + 1).toByte() } // puts Short at [4095, 4096]
            val crossShort: Short = (-12345).toShort()
            val pad2 = ByteArray(4092) { (it * 3 + 5).toByte() } // puts Int at [8189, 8192]
            val crossInt = 0x12345678
            val crossBEInt = -0x55443322
            val crossLong = 0x0102030405060708L
            val crossBELong = -0x0F1E2D3C4B5A6978L
            val headerAndFixed = 4095 + 2 + 4092 + 4 + 4 + 8 + 8
            val tailPayload = ByteArray(expectedSize - headerAndFixed - 4) { (it * 17).toByte() }

            dir.createOutput("chunked.bin").use { out ->
                out.writeBytes(pad1)
                out.writeShort(crossShort)
                out.writeBytes(pad2)
                out.writeInt(crossInt)
                out.writeBEInt(crossBEInt)
                out.writeLong(crossLong)
                out.writeBELong(crossBELong)
                out.writeBytes(tailPayload)
                out.writeInt(out.checksum.toInt())
            }

            dir.openChecksumInput("chunked.bin").use { inp ->
                val b1 = ByteArray(pad1.size)
                inp.readBytes(b1)
                assertContentEquals(pad1, b1)
                assertEquals(crossShort, inp.readShort())
                val b2 = ByteArray(pad2.size)
                inp.readBytes(b2)
                assertContentEquals(pad2, b2)
                assertEquals(crossInt, inp.readInt())
                assertEquals(crossBEInt, inp.readBEInt())
                assertEquals(crossLong, inp.readLong())
                assertEquals(crossBELong, inp.readBELong())
                val actualTail = ByteArray(tailPayload.size)
                inp.readBytes(actualTail)
                assertContentEquals(tailPayload, actualTail)
                val computed = inp.checksum.toInt()
                assertEquals(computed, inp.readInt())
            }

            val root = dir.openInput("chunked.bin")
            val clone = root.clone()
            clone.seek(4095L)
            assertEquals(crossShort, clone.readShort())

            val slice = root.slice("boundary", 8189L, 24L)
            assertEquals(crossInt, slice.readInt())
            assertEquals(crossBEInt, slice.readBEInt())
            assertEquals(crossLong, slice.readLong())
            assertEquals(crossBELong, slice.readBELong())

            // Closing clone/slice must not unmap parent
            clone.close()
            slice.close()
            root.seek(8189L)
            assertEquals(crossInt, root.readInt())

            // Create another clone to verify deterministic unmap invalidates all views
            val survivorClone = root.clone()
            root.close()
            assertFailsWith<StoreException> { root.readByte() }
            assertFailsWith<StoreException> { survivorClone.readByte() }
            survivorClone.close()

            dir.deleteFile("chunked.bin")
            dir.deleteFile("empty.bin")
            dir.close()
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
