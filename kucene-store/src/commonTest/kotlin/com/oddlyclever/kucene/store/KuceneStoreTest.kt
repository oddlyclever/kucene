package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexOptions
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KuceneStoreTest {
    @Test
    fun crc32MatchesKnownVector() {
        val bytes = "123456789".encodeToByteArray()
        assertEquals(0xCBF43926L, Crc32.compute(bytes))
        assertEquals(0L, Crc32.compute(ByteArray(0)))
    }

    @Test
    fun dataInputAndOutputRoundTripAllPrimitives() {
        val out = ByteArrayDataOutput()
        out.writeByte(0x7A.toByte())
        out.writeShort((-1234).toShort())
        out.writeInt(0x12345678)
        out.writeBEInt(0x3FD76C17)
        out.writeLong(0x0102030405060708L)
        out.writeBELong(-0x1122334455667788L)
        out.writeVInt(0)
        out.writeVInt(127)
        out.writeVInt(16384)
        out.writeVInt(Int.MAX_VALUE)
        out.writeZInt(-42)
        out.writeZInt(42)
        out.writeVLong(1L shl 45)
        out.writeZLong(-9876543210123L)
        out.writeString("")
        out.writeString("kucene-store-utf8-\u00E9")
        out.writeMapOfStrings(mapOf("k1" to "v1", "k2" to "v2"))
        out.writeSetOfStrings(setOf("a", "b", "c"))

        val inp = ByteArrayDataInput(out.toByteArray())
        assertEquals(0x7A.toByte(), inp.readByte())
        assertEquals((-1234).toShort(), inp.readShort())
        assertEquals(0x12345678, inp.readInt())
        assertEquals(0x3FD76C17, inp.readBEInt())
        assertEquals(0x0102030405060708L, inp.readLong())
        assertEquals(-0x1122334455667788L, inp.readBELong())
        assertEquals(0, inp.readVInt())
        assertEquals(127, inp.readVInt())
        assertEquals(16384, inp.readVInt())
        assertEquals(Int.MAX_VALUE, inp.readVInt())
        assertEquals(-42, inp.readZInt())
        assertEquals(42, inp.readZInt())
        assertEquals(1L shl 45, inp.readVLong())
        assertEquals(-9876543210123L, inp.readZLong())
        assertEquals("", inp.readString())
        assertEquals("kucene-store-utf8-\u00E9", inp.readString())
        assertEquals(mapOf("k1" to "v1", "k2" to "v2"), inp.readMapOfStrings())
        assertEquals(setOf("a", "b", "c"), inp.readSetOfStrings())
    }

    @Test
    fun zLongRoundTripsExtreme64BitValues() {
        val values = listOf(Long.MIN_VALUE, Long.MIN_VALUE + 1L, -256L, -1L, 0L, 1L, 255L, Long.MAX_VALUE - 1L, Long.MAX_VALUE)
        val out = ByteArrayDataOutput()
        for (v in values) out.writeZLong(v)
        val inp = ByteArrayDataInput(out.toByteArray())
        for (v in values) assertEquals(v, inp.readZLong(), "ZLong mismatch for $v")
    }

    @Test
    fun byteArrayDirectorySupportsAtomicLifecycleSlicesClonesChecksumsAndLocks() {
        val dir = ByteArrayDirectory()
        val payload = ByteArray(20_000) { (it * 31).toByte() }
        var expectedCrc = 0L

        dir.createTempOutput("pending_segments", "1").use { out ->
            out.writeString("header")
            out.writeBytes(payload)
            expectedCrc = out.checksum
            out.writeInt(expectedCrc.toInt())
            assertEquals("pending_segments_1_0.tmp", out.name)
        }
        assertFailsWith<FileAlreadyExistsStoreException> {
            dir.createOutput("pending_segments_1_0.tmp")
        }

        dir.rename("pending_segments_1_0.tmp", "segments_1")
        assertEquals(listOf("segments_1"), dir.listAll())
        dir.sync(listOf("segments_1"))
        dir.syncMetaData()

        dir.openChecksumInput("segments_1").use { cIn ->
            assertEquals("header", cIn.readString())
            val readBack = ByteArray(payload.size)
            cIn.readBytes(readBack)
            assertContentEquals(payload, readBack)
            assertEquals(expectedCrc, cIn.checksum)
            assertEquals(expectedCrc.toInt(), cIn.readInt())
        }

        dir.openInput("segments_1").use { input ->
            val cloned = input.clone()
            cloned.seek(7)
            assertEquals(7L, cloned.filePointer)
            assertEquals(0L, input.filePointer)

            val slice = input.slice("mid", 100L, 64L)
            assertEquals(64L, slice.length)
            val sliceBytes = ByteArray(64)
            slice.readBytes(sliceBytes)
            assertFailsWith<EndOfFileException> { slice.readByte() }
            slice.close()
            cloned.close()

            // Closing clones/slices must not close the parent input.
            assertEquals("header", input.readString())
        }

        val lock = dir.obtainLock("write.lock")
        lock.ensureValid()
        assertFailsWith<LockObtainFailedException> { dir.obtainLock("write.lock") }
        lock.close()
        dir.obtainLock("write.lock").close()

        dir.deleteFile("segments_1")
        assertEquals(emptyList(), dir.listAll())
        dir.close()
    }

    @Test
    fun fixedBitSetAndFieldInfosWork() {
        val bits = FixedBitSet(130)
        bits.set(0)
        bits.set(64)
        bits.set(129)
        assertEquals(3, bits.cardinality())
        assertTrue(bits.get(64))
        assertFalse(bits.get(65))
        assertEquals(64, bits.nextSetBit(1))
        assertEquals(129, bits.nextSetBit(65))
        assertEquals(-1, bits.nextSetBit(130))

        bits.clear(64)
        assertEquals(2, bits.cardinality())
        assertEquals(129, bits.nextSetBit(1))

        val infos = FieldInfos(
            listOf(
                FieldInfo("id", 0, IndexOptions.DOCS, omitNorms = true),
                FieldInfo("body", 1, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS),
            ),
        )
        assertEquals(2, infos.size)
        assertEquals(0, infos.fieldInfo("id")?.number)
        assertEquals("body", infos.fieldInfo(1)?.name)
        assertFalse(infos.fieldInfo("id")!!.hasNorms)
        assertTrue(infos.fieldInfo("body")!!.hasNorms)
    }

    @Test
    fun syncFileContainerDirectorySupportsAtomicCommitReopenAndCrashRecovery() {
        val payload0 = ByteArray(10_240) { (it * 31 + 3).toByte() }
        val payload1 = ByteArray(4_096) { (it * 19 + 5).toByte() }

        val h1 = ByteArraySyncFileHandle()
        val dir1 = SyncFileContainerDirectory(h1)

        // Exclusive lock check + concurrent createOutput guard
        val lock = dir1.obtainLock("write.lock")
        lock.ensureValid()
        assertFailsWith<LockObtainFailedException> { dir1.obtainLock("write.lock") }

        val openOut = dir1.createOutput("seg_0.dat")
        assertFailsWith<FileAlreadyExistsStoreException> { dir1.createOutput("seg_0.dat") }
        openOut.writeBEInt(0x12345678)
        openOut.writeBytes(payload0)
        openOut.writeInt(openOut.checksum.toInt())
        openOut.close()

        dir1.createTempOutput("segments", "tmp").use { tmp ->
            tmp.writeString("commit-1")
            tmp.close()
            dir1.rename(tmp.name, "segments_1")
        }

        dir1.sync(listOf("seg_0.dat", "segments_1"))
        dir1.syncMetaData() // Generation 1 -> Superblock A
        assertEquals(listOf("seg_0.dat", "segments_1"), dir1.listAll())
        assertEquals((4 + payload0.size + 4).toLong(), dir1.fileLength("seg_0.dat"))

        dir1.openChecksumInput("seg_0.dat").use { inp ->
            assertEquals(0x12345678, inp.readBEInt())
            val readBuf = ByteArray(payload0.size)
            inp.readBytes(readBuf)
            assertContentEquals(payload0, readBuf)
            assertEquals(inp.checksum.toInt(), inp.readInt())
        }

        dir1.openInput("seg_0.dat").use { base ->
            val cloned = base.clone()
            cloned.seek(4L + 100L)
            val cloneBytes = ByteArray(64)
            cloned.readBytes(cloneBytes)
            assertContentEquals(payload0.copyOfRange(100, 164), cloneBytes)
            cloned.close()

            val slice = base.slice("mid", 4L + 5000L, 128L)
            val sliceBytes = ByteArray(128)
            slice.readBytes(sliceBytes)
            assertContentEquals(payload0.copyOfRange(5000, 5128), sliceBytes)
            slice.close()
        }

        lock.close()
        val gen1Bytes = h1.toByteArray()
        dir1.close()

        // Reopen gen 1, add seg_1.dat, replace segments_1, commit gen 2 -> Superblock B
        val h2 = ByteArraySyncFileHandle(gen1Bytes)
        val gen2Bytes: ByteArray
        SyncFileContainerDirectory(h2).use { dir2 ->
            assertEquals(listOf("seg_0.dat", "segments_1"), dir2.listAll())
            dir2.createOutput("seg_1.dat").use { out ->
                out.writeBytes(payload1)
            }
            dir2.deleteFile("segments_1")
            dir2.createOutput("segments_2").use { out ->
                out.writeString("commit-2")
            }
            dir2.sync(listOf("seg_1.dat", "segments_2"))
            dir2.syncMetaData() // Generation 2 -> Superblock B
            assertEquals(listOf("seg_0.dat", "seg_1.dat", "segments_2"), dir2.listAll())
            gen2Bytes = h2.toByteArray()
        }

        // Crash test 1: torn write corrupts Superblock B -> recovers cleanly to gen 1 in Superblock A
        val corruptBHandle = ByteArraySyncFileHandle(gen2Bytes)
        corruptBHandle.copyBytes(SyncFileContainerDirectory.SUPERBLOCK_B_OFFSET, ByteArray(16) { 0x7F })
        SyncFileContainerDirectory(corruptBHandle).use { recovered1 ->
            assertEquals(listOf("seg_0.dat", "segments_1"), recovered1.listAll())
            recovered1.openInput("segments_1").use { inp ->
                assertEquals("commit-1", inp.readString())
            }
        }

        // Crash test 2: torn write corrupts Superblock A -> recovers cleanly to gen 2 in Superblock B
        val corruptAHandle = ByteArraySyncFileHandle(gen2Bytes)
        corruptAHandle.copyBytes(SyncFileContainerDirectory.SUPERBLOCK_A_OFFSET, ByteArray(16) { 0x7F })
        SyncFileContainerDirectory(corruptAHandle).use { recovered2 ->
            assertEquals(listOf("seg_0.dat", "seg_1.dat", "segments_2"), recovered2.listAll())
            recovered2.openInput("seg_1.dat").use { inp ->
                val actual = ByteArray(payload1.size)
                inp.readBytes(actual)
                assertContentEquals(payload1, actual)
            }
            recovered2.openInput("segments_2").use { inp ->
                assertEquals("commit-2", inp.readString())
            }
        }

        // Crash test 3: corrupt both superblocks -> throws CorruptIndexException
        val corruptBothHandle = ByteArraySyncFileHandle(gen2Bytes)
        corruptBothHandle.copyBytes(SyncFileContainerDirectory.SUPERBLOCK_A_OFFSET, ByteArray(16) { 0x7F })
        corruptBothHandle.copyBytes(SyncFileContainerDirectory.SUPERBLOCK_B_OFFSET, ByteArray(16) { 0x7F })
        assertFailsWith<CorruptIndexException> {
            SyncFileContainerDirectory(corruptBothHandle)
        }
        corruptBothHandle.close()
    }
}
