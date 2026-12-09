package com.oddlyclever.kucene.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CoreStoreParityApisTest {
    @Test
    fun ioContextHintsAndInfosWork() {
        assertEquals(IOContext.Context.DEFAULT, IOContext.DEFAULT.context())
        assertTrue(IOContext.DEFAULT.hints().isEmpty())
        assertEquals(setOf(ReadOnceHint.INSTANCE), IOContext.READONCE.hints())

        val flushInfo = FlushInfo(120, 4096L)
        val flushCtx = IOContext.flush(flushInfo)
        assertEquals(IOContext.Context.FLUSH, flushCtx.context())
        assertEquals(flushInfo, flushCtx.flushInfo())
        assertNull(flushCtx.mergeInfo())

        val mergeInfo = MergeInfo(500, 16384L, isExternal = true, mergeMaxNumSegments = 1)
        val mergeCtx = IOContext.merge(mergeInfo)
        assertEquals(IOContext.Context.MERGE, mergeCtx.context())
        assertEquals(mergeInfo, mergeCtx.mergeInfo())
        assertEquals(IOContext.Context.MERGE, IOContext.merge().context())

        val hinted = IOContext.DEFAULT
            .withHints(DataAccessHint.RANDOM, FileDataHint.POSTINGS)
            .union(FileTypeHint.DATA, NoReuseHint.INSTANCE, PreloadHint.INSTANCE)
        assertEquals(
            setOf(
                DataAccessHint.RANDOM,
                FileDataHint.POSTINGS,
                FileTypeHint.DATA,
                NoReuseHint.INSTANCE,
                PreloadHint.INSTANCE,
            ),
            hinted.hints(),
        )
        assertEquals(listOf(ReadAdvice.NORMAL, ReadAdvice.RANDOM, ReadAdvice.SEQUENTIAL), ReadAdvice.entries)
    }

    @Test
    fun lockingFrameworkAndStressVerifyWork() {
        val dir = ByteBuffersDirectory(SingleInstanceLockFactory())
        val lock = dir.obtainLock("write.lock")
        lock.ensureValid()
        assertFailsWith<LockObtainFailedException> {
            dir.obtainLock("write.lock")
        }

        val wrapper = LockValidatingDirectoryWrapper(dir, lock)
        wrapper.createOutput("valid.bin", IOContext.DEFAULT).use { out ->
            out.writeInt(99)
        }
        assertTrue(dir.fileExists("valid.bin"))

        lock.close()
        assertFailsWith<AlreadyClosedException> {
            lock.ensureValid()
        }
        assertFailsWith<AlreadyClosedException> {
            wrapper.deleteFile("valid.bin")
        }

        // Now re-acquiring works via SingleInstanceLockFactory + SleepingLockWrapper
        val sleeps = ArrayList<Long>()
        val sleeping = SleepingLockWrapper(dir, lockWaitTimeout = 50L, pollInterval = 10L) {
            sleeps.add(it)
        }
        val l2 = sleeping.obtainLock("write.lock")
        l2.close()
        assertTrue(sleeps.isEmpty())

        // Contended timeout test
        val held = dir.obtainLock("held.lock")
        assertFailsWith<LockObtainFailedException> {
            sleeping.obtainLock("held.lock")
        }
        assertTrue(sleeps.isNotEmpty())
        held.close()

        // NoLockFactory
        val noLock = NoLockFactory.INSTANCE.obtainLock(dir, "any.lock")
        noLock.ensureValid()
        noLock.close()

        // VerifyingLockFactory + LockVerifyServer + LockStressTest
        val server = LockVerifyServer()
        assertEquals(43, LockVerifyServer.START_GUN_SIGNAL)
        val verifyingFactory = VerifyingLockFactory(SingleInstanceLockFactory()) { msg ->
            server.processMessage(clientId = 7, command = msg)
        }
        assertEquals(10, LockStressTest().run(dir, rounds = 10, lockFactory = verifyingFactory))
        assertEquals(-1, server.currentHolder())

        val ex = AlreadyClosedException("closed", LockReleaseFailedException("release failed"))
        assertTrue(ex.cause is LockReleaseFailedException)
        dir.close()
        assertFailsWith<AlreadyClosedException> {
            dir.listAll()
        }
    }

    @Test
    fun byteBuffersStreamsChecksumsAndRateLimitingWork() {
        val out = ByteBuffersDataOutput()
        out.writeByte(0x12)
        out.writeShort(0x3456.toShort())
        out.writeInt(0x789ABCDE)
        out.writeLong(0x0102030405060708L)
        out.writeString("kucene-store")
        val payload = out.toArrayCopy()
        assertTrue(out.size() == payload.size.toLong())
        assertTrue(out.ramBytesUsed() > 0L)

        val dIn = out.toDataInput()
        assertEquals(payload.size.toLong(), dIn.length)
        assertEquals(0x12.toByte(), dIn.readByte())
        assertEquals(0x3456.toShort(), dIn.readShort())
        assertEquals(0x789ABCDE, dIn.readInt())
        assertEquals(0x0102030405060708L, dIn.readLong())
        assertEquals("kucene-store", dIn.readString())

        // RandomAccessInput methods + slicing
        assertEquals(0x3456.toShort(), dIn.readShort(1L))
        assertEquals(0x789ABCDE, dIn.readInt(3L))
        assertEquals(0x0102030405060708L, dIn.readLong(7L))
        val sliced = dIn.slice(1L, 6L)
        assertEquals(0x3456.toShort(), sliced.readShort())
        assertEquals(0x789ABCDE, sliced.readInt())
        assertFailsWith<EndOfFileException> {
            sliced.readByte()
        }

        // ByteBuffersDirectory + BufferedChecksumIndexInput + FilterIndexInput/Output + RateLimiter
        val dir = ByteBuffersDirectory()
        val sleptNanos = ArrayList<Long>()
        val limiter = RateLimiter.SimpleRateLimiter(mbPerSec = 1.0, nanoTime = { 0L }) { sleptNanos.add(it) }
        val rawOut = dir.createOutput("data.bin", IOContext.DEFAULT)
        val filteredOut = RateLimitedIndexOutput(limiter, rawOut)
        assertSame(rawOut, FilterIndexOutput.unwrap(filteredOut))
        filteredOut.use { o ->
            o.writeBytes(payload, 0, payload.size)
            assertTrue(o.checksum != 0L)
        }
        assertTrue(sleptNanos.isEmpty() || sleptNanos.all { it >= 0L })

        val rawIn = dir.openInput("data.bin", IOContext.READONCE)
        val filteredIn = object : FilterIndexInput("wrapped", rawIn) {}
        assertSame(rawIn, FilterIndexInput.unwrap(filteredIn))
        val bci = BufferedChecksumIndexInput(filteredIn)
        val readBack = ByteArray(payload.size)
        bci.readBytes(readBack, 0, readBack.size)
        assertContentEquals(payload, readBack)

        val directCrc = Crc32.compute(payload)
        assertEquals(directCrc, bci.checksum)
        val bufCrc = BufferedChecksum(Crc32(), bufferSize = 8)
        bufCrc.update(payload, 0, payload.size)
        assertEquals(directCrc, bufCrc.getValue())
        bufCrc.reset()
        assertEquals(0L, bufCrc.getValue())
        bci.close()

        // InputStreamDataInput / OutputStreamDataOutput / OutputStreamIndexOutput
        val sink = ArrayList<Byte>()
        OutputStreamIndexOutput("mem", "stream.bin", { buf, off, len ->
            for (i in 0 until len) sink.add(buf[off + i])
        }, bufferSize = 4).use { o ->
            o.writeString("stream-ok")
            o.writeInt(777)
            assertTrue(o.checksum != 0L)
        }
        val streamIn = InputStreamDataInput(sink.toByteArray())
        assertEquals("stream-ok", streamIn.readString())
        assertEquals(777, streamIn.readInt())
        streamIn.close()

        val sink2 = ArrayList<Byte>()
        OutputStreamDataOutput({ buf, off, len ->
            for (i in 0 until len) sink2.add(buf[off + i])
        }).use { o -> o.writeLong(123456789L) }
        assertEquals(123456789L, InputStreamDataInput(sink2.toByteArray()).readLong())
    }

    @Test
    fun fileSwitchNrtCachingAndTrackingDirectoryWrappersWork() {
        assertEquals("si", FileSwitchDirectory.getExtension("segments_1.si"))
        assertEquals("cfs", FileSwitchDirectory.getExtension("_0.cfs"))
        assertEquals("", FileSwitchDirectory.getExtension("segments_1"))
        assertEquals("", FileSwitchDirectory.getExtension("trailing."))

        val primary = ByteBuffersDirectory()
        val secondary = ByteBuffersDirectory()
        val switched = FileSwitchDirectory(setOf("si"), primary, secondary, doClose = true)
        assertSame(primary, switched.getPrimaryDir())
        assertSame(secondary, switched.getSecondaryDir())
        switched.createOutput("a.si").use { it.writeInt(1) }
        switched.createOutput("b.doc").use { it.writeInt(2) }
        assertTrue(primary.fileExists("a.si"))
        assertFalse(primary.fileExists("b.doc"))
        assertTrue(secondary.fileExists("b.doc"))
        assertEquals(listOf("a.si", "b.doc"), switched.listAll())
        switched.rename("a.si", "a.doc")
        assertFalse(primary.fileExists("a.si"))
        assertTrue(secondary.fileExists("a.doc"))
        switched.close()

        val base = ByteBuffersDirectory()
        val nrt = NRTCachingDirectory(base, maxMergeSizeMB = 1.0, maxCachedMB = 5.0)
        val tracking = TrackingDirectoryWrapper(nrt)
        val flushCtx = IOContext.flush(FlushInfo(10, 512L))
        tracking.createOutput("_0.tim", flushCtx).use { out ->
            out.writeBytes(ByteArray(32) { it.toByte() })
        }
        assertEquals(setOf("_0.tim"), tracking.getCreatedFiles())
        assertEquals(listOf("_0.tim"), nrt.listCachedFiles())
        assertEquals(32L, nrt.ramBytesUsed())
        assertFalse(base.fileExists("_0.tim"))

        nrt.sync(listOf("_0.tim"))
        assertTrue(nrt.listCachedFiles().isEmpty())
        assertTrue(base.fileExists("_0.tim"))
        tracking.clearCreatedFiles()
        assertTrue(tracking.getCreatedFiles().isEmpty())
        tracking.close()
    }
}
