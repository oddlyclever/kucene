@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.oddlyclever.kucene.store

import platform.posix.getpid
import platform.posix.rmdir
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PosixFSDirectoryTest {
    @Test
    fun posixDirectorySupportsAtomicWriteSyncPreadSliceCloneAndLock() {
        val path = "/tmp/kucene_store_test_${getpid()}"
        val dir = openFileSystemDirectory(path)
        try {
            val payload = ByteArray(16_500) { (it * 13).toByte() }
            dir.createTempOutput("seg", "0").use { out ->
                out.writeString("kseg-hdr")
                out.writeBytes(payload)
                out.writeInt(out.checksum.toInt())
                dir.rename(out.name, "seg_0.dat")
            }

            dir.sync(listOf("seg_0.dat"))
            dir.syncMetaData()
            assertEquals(listOf("seg_0.dat"), dir.listAll())
            assertEquals((9 + payload.size + 4).toLong(), dir.fileLength("seg_0.dat"))

            dir.openInput("seg_0.dat").use { input ->
                assertEquals("kseg-hdr", input.readString())
                val cloned = input.clone()
                val actual = ByteArray(payload.size)
                cloned.readBytes(actual)
                assertContentEquals(payload, actual)

                val slice = input.slice("tail", 9L + 1000L, 32L)
                val sliceBuf = ByteArray(32)
                slice.readBytes(sliceBuf)
                assertContentEquals(payload.copyOfRange(1000, 1032), sliceBuf)
                slice.close()
                cloned.close()
            }

            val lock = dir.obtainLock("write.lock")
            lock.ensureValid()
            assertFailsWith<LockObtainFailedException> { dir.obtainLock("write.lock") }
            lock.close()
            dir.deleteFile("write.lock")
            dir.deleteFile("seg_0.dat")
            assertEquals(emptyList(), dir.listAll())
        } finally {
            dir.close()
            rmdir(path)
        }
    }

    @Test
    fun posixMMapDirectoryReadsEmptyAndLargeFilesWithSliceCloneAndUnmapGuard() {
        val path = "/tmp/kucene_mmap_test_${getpid()}"
        val dir = openMMapDirectory(path)
        try {
            dir.createOutput("empty.bin").close()
            dir.openInput("empty.bin").use { emptyIn ->
                assertEquals(0L, emptyIn.length)
                assertFailsWith<EndOfFileException> { emptyIn.readByte() }
            }

            val payload = ByteArray(20_000) { (it * 29 + 11).toByte() }
            dir.createOutput("mmap_test.dat").use { out ->
                out.writeString("posix-mmap")
                out.writeBytes(payload)
                out.writeInt(out.checksum.toInt())
            }

            dir.openChecksumInput("mmap_test.dat").use { inp ->
                assertEquals("posix-mmap", inp.readString())
                val actual = ByteArray(payload.size)
                inp.readBytes(actual)
                assertContentEquals(payload, actual)
                val computed = inp.checksum.toInt()
                assertEquals(computed, inp.readInt())
            }

            val root = dir.openInput("mmap_test.dat")
            val headerLen = 11L // VInt(10) + 10 ASCII bytes
            val clone = root.clone()
            clone.seek(headerLen + 1000L)
            val cloneBuf = ByteArray(64)
            clone.readBytes(cloneBuf)
            assertContentEquals(payload.copyOfRange(1000, 1064), cloneBuf)
            clone.close()

            val slice = root.slice("tail", headerLen + 15_000L, 128L)
            val sliceBuf = ByteArray(128)
            slice.readBytes(sliceBuf)
            assertContentEquals(payload.copyOfRange(15_000, 15_128), sliceBuf)
            slice.close()

            val survivor = root.clone()
            root.close()
            assertFailsWith<StoreException> { root.readByte() }
            assertFailsWith<StoreException> { survivor.readByte() }
            survivor.close()

            dir.deleteFile("empty.bin")
            dir.deleteFile("mmap_test.dat")
        } finally {
            dir.close()
            rmdir(path)
        }
    }
}
