package com.oddlyclever.kucene.store

import org.apache.lucene.store.BufferedChecksum as LuceneBufferedChecksum
import org.apache.lucene.store.BufferedChecksumIndexInput as LuceneBufferedChecksumIndexInput
import org.apache.lucene.store.ByteBuffersDataInput as LuceneByteBuffersDataInput
import org.apache.lucene.store.ByteBuffersDataOutput as LuceneByteBuffersDataOutput
import org.apache.lucene.store.ByteBuffersDirectory as LuceneByteBuffersDirectory
import org.apache.lucene.store.FSLockFactory as LuceneFSLockFactory
import org.apache.lucene.store.FileSwitchDirectory as LuceneFileSwitchDirectory
import org.apache.lucene.store.FlushInfo as LuceneFlushInfo
import org.apache.lucene.store.IOContext as LuceneIOContext
import org.apache.lucene.store.MergeInfo as LuceneMergeInfo
import org.apache.lucene.store.NIOFSDirectory as LuceneNIOFSDirectory
import org.apache.lucene.store.NRTCachingDirectory as LuceneNRTCachingDirectory
import org.apache.lucene.store.SimpleFSLockFactory as LuceneSimpleFSLockFactory
import org.apache.lucene.store.SingleInstanceLockFactory as LuceneSingleInstanceLockFactory
import org.apache.lucene.store.TrackingDirectoryWrapper as LuceneTrackingDirectoryWrapper
import java.nio.file.Files
import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneCoreStoreParityTest {
    @Test
    fun byteBuffersAndBufferedChecksumMatchLucene106() {
        val payload = ByteArray(1500) { (it * 31 + 7).toByte() }
        val kOut = ByteBuffersDataOutput()
        val lOut = LuceneByteBuffersDataOutput()
        kOut.writeByte(0x2A)
        lOut.writeByte(0x2A)
        kOut.writeShort(12345.toShort())
        lOut.writeShort(12345.toShort())
        kOut.writeInt(-987654321)
        lOut.writeInt(-987654321)
        kOut.writeLong(0x0F1E2D3C4B5A6978L)
        lOut.writeLong(0x0F1E2D3C4B5A6978L)
        kOut.writeString("lucene-10.6-store-parity")
        lOut.writeString("lucene-10.6-store-parity")
        kOut.writeBytes(payload, 0, payload.size)
        lOut.writeBytes(payload, 0, payload.size)

        val kBytes = kOut.toArrayCopy()
        val lBytes = lOut.toArrayCopy()
        assertContentEquals(lBytes, kBytes)
        assertEquals(lOut.size(), kOut.size())

        val kCrc = BufferedChecksum(Crc32())
        val lCrc = LuceneBufferedChecksum(CRC32())
        kCrc.update(kBytes, 0, kBytes.size)
        lCrc.update(lBytes, 0, lBytes.size)
        assertEquals(lCrc.value, kCrc.getValue())

        val kIn = kOut.toDataInput()
        val lIn: LuceneByteBuffersDataInput = lOut.toDataInput()
        assertEquals(lIn.readShort(1L), kIn.readShort(1L))
        assertEquals(lIn.readInt(3L), kIn.readInt(3L))
        assertEquals(lIn.readLong(7L), kIn.readLong(7L))

        val kDir = ByteBuffersDirectory()
        val lDir = LuceneByteBuffersDirectory()
        kDir.createOutput("seg.dat", IOContext.DEFAULT).use { it.writeBytes(kBytes, 0, kBytes.size) }
        lDir.createOutput("seg.dat", LuceneIOContext.DEFAULT).use { it.writeBytes(lBytes, 0, lBytes.size) }

        val kChecksumIn = BufferedChecksumIndexInput(kDir.openInput("seg.dat", IOContext.READONCE))
        val lChecksumIn = LuceneBufferedChecksumIndexInput(lDir.openInput("seg.dat", LuceneIOContext.READONCE))
        val kTmp = ByteArray(kBytes.size)
        val lTmp = ByteArray(lBytes.size)
        kChecksumIn.readBytes(kTmp, 0, kTmp.size)
        lChecksumIn.readBytes(lTmp, 0, lTmp.size)
        assertEquals(lChecksumIn.checksum, kChecksumIn.checksum)
        kChecksumIn.close()
        lChecksumIn.close()
        kDir.close()
        lDir.close()
    }

    @Test
    fun ioContextFileSwitchTrackingNrtAndFsDirectoryMatchLucene() {
        val kMerge = IOContext.merge(MergeInfo(100, 2048L, false, 2))
        val lMerge = LuceneIOContext.merge(LuceneMergeInfo(100, 2048L, false, 2))
        assertEquals(lMerge.context().name, kMerge.context().name)
        assertEquals(lMerge.mergeInfo().estimatedMergeBytes(), kMerge.mergeInfo()!!.estimatedMergeBytes)

        val kFlush = IOContext.flush(FlushInfo(25, 1024L))
        val lFlush = LuceneIOContext.flush(LuceneFlushInfo(25, 1024L))
        assertEquals(lFlush.context().name, kFlush.context().name)
        assertEquals(lFlush.flushInfo().numDocs(), kFlush.flushInfo()!!.numDocs)

        for (name in listOf("segments_1.si", "_0.fdt", "segments_1", "a.b.c", "empty.")) {
            assertEquals(LuceneFileSwitchDirectory.getExtension(name), FileSwitchDirectory.getExtension(name))
        }

        val kWrap = TrackingDirectoryWrapper(NRTCachingDirectory(ByteBuffersDirectory(), 1.0, 4.0))
        val lWrap = LuceneTrackingDirectoryWrapper(LuceneNRTCachingDirectory(LuceneByteBuffersDirectory(), 1.0, 4.0))
        kWrap.createOutput("a.tim", kFlush).use { it.writeInt(7) }
        lWrap.createOutput("a.tim", lFlush).use { it.writeInt(7) }
        kWrap.sync(listOf("a.tim"))
        lWrap.sync(listOf("a.tim"))
        assertEquals(lWrap.createdFiles, kWrap.getCreatedFiles())
        assertEquals(lWrap.listAll().toList(), kWrap.listAll())
        kWrap.close()
        lWrap.close()

        // Verify real filesystem NIOFSDirectory + SimpleFSLockFactory + NativeFSLockFactory behavior
        val kTmpDir = Files.createTempDirectory("kucene-fs-test")
        val lTmpDir = Files.createTempDirectory("lucene-fs-test")
        try {
            val kNio = NIOFSDirectory(kTmpDir.toString(), SimpleFSLockFactory.INSTANCE)
            val lNio = LuceneNIOFSDirectory(lTmpDir, LuceneSimpleFSLockFactory.INSTANCE)
            kNio.obtainLock("write.lock").use { lock ->
                lock.ensureValid()
                kNio.createOutput("real.dat", IOContext.DEFAULT).use { it.writeString("on-disk") }
            }
            lNio.obtainLock("write.lock").use { lock ->
                lock.ensureValid()
                lNio.createOutput("real.dat", LuceneIOContext.DEFAULT).use { it.writeString("on-disk") }
            }
            assertEquals(lNio.listAll().toList(), kNio.listAll())
            assertEquals("on-disk", kNio.openInput("real.dat").use { it.readString() })
            assertEquals("on-disk", lNio.openInput("real.dat", LuceneIOContext.DEFAULT).use { it.readString() })
            kNio.close()
            lNio.close()

            val kNativeFs = FSDirectory.open(kTmpDir.toString(), FSLockFactory.getDefault())
            val lNativeFs = LuceneNIOFSDirectory(lTmpDir, LuceneFSLockFactory.getDefault())
            kNativeFs.obtainLock("native.lock").use { it.ensureValid() }
            lNativeFs.obtainLock("native.lock").use { it.ensureValid() }
            kNativeFs.close()
            lNativeFs.close()
            assertTrue(SingleInstanceLockFactory() != NoLockFactory.INSTANCE)
            assertTrue(LuceneSingleInstanceLockFactory().hashCode() != 0)
        } finally {
            kTmpDir.toFile().deleteRecursively()
            lTmpDir.toFile().deleteRecursively()
        }
    }
}
