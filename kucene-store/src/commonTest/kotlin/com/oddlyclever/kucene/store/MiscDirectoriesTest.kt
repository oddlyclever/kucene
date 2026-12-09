package com.oddlyclever.kucene.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MiscDirectoriesTest {

    @Test
    fun copyFromCopiesBytesAndCleansUpOnFailure() {
        val srcDir = ByteArrayDirectory()
        val destDir = ByteArrayDirectory()
        val payload = ByteArray(20_000) { (it * 31 + 7).toByte() }
        srcDir.createOutput("seg.dat").use { it.writeBytes(payload, 0, payload.size) }

        destDir.copyFrom(srcDir, "seg.dat", "seg_copy.dat")
        assertEquals(payload.size.toLong(), destDir.fileLength("seg_copy.dat"))
        val readBack = destDir.openInput("seg_copy.dat").use { inp ->
            ByteArray(inp.length.toInt()).also { inp.readBytes(it, 0, it.size) }
        }
        assertContentEquals(payload, readBack)

        // Copying onto an existing destination throws without corrupting or deleting existing target.
        assertFailsWith<FileAlreadyExistsStoreException> {
            destDir.copyFrom(srcDir, "seg.dat", "seg_copy.dat")
        }
        assertEquals(payload.size.toLong(), destDir.fileLength("seg_copy.dat"))

        // Missing source leaves no partial output in destination.
        assertFailsWith<FileNotFoundStoreException> {
            destDir.copyFrom(srcDir, "missing.dat", "never_created.dat")
        }
        assertFalse("never_created.dat" in destDir.listAll())
    }

    @Test
    fun hardlinkWrapperFallsBackToByteCopyOnNonFilesystemDirectories() {
        val srcDir = ByteArrayDirectory()
        val rawDest = ByteArrayDirectory()
        val wrapper = HardlinkCopyDirectoryWrapper(rawDest)
        val data = "hardlink-fallback-content".encodeToByteArray()
        srcDir.createOutput("doc.bin").use { it.writeBytes(data, 0, data.size) }

        wrapper.copyFrom(srcDir, "doc.bin", "doc_link.bin")
        val actual = wrapper.openInput("doc_link.bin").use { inp ->
            ByteArray(inp.length.toInt()).also { inp.readBytes(it, 0, it.size) }
        }
        assertContentEquals(data, actual)
    }

    @Test
    fun directIODirectoryValidatesParametersAppliesThresholdsAndTracksClosedState() {
        assertEquals(256 * 1024, DirectIODirectory.DEFAULT_MERGE_BUFFER_SIZE)
        assertEquals(10L * 1024L * 1024L, DirectIODirectory.DEFAULT_MIN_BYTES_DIRECT)

        val inner = ByteArrayDirectory()
        assertFailsWith<IllegalArgumentException> { DirectIODirectory(inner, mergeBufferSize = 0, minBytesDirect = 10L) }
        assertFailsWith<IllegalArgumentException> { DirectIODirectory(inner, mergeBufferSize = 4096, minBytesDirect = -1L) }

        val dir = DirectIODirectory(inner, mergeBufferSize = 8192, minBytesDirect = 1024L)
        assertEquals(8192, dir.mergeBufferSize)
        assertEquals(1024L, dir.minBytesDirect)
        assertEquals(null, dir.directoryPath)

        // Threshold logic matches Lucene's DirectIODirectory.useDirectIO
        assertFalse(dir.useDirectIO("f", WriteCategory.DEFAULT, estimatedMergeBytes = 2048L, fileLength = 2048L))
        assertFalse(dir.useDirectIO("f", WriteCategory.FLUSH, estimatedMergeBytes = 2048L, fileLength = 2048L))
        assertFalse(dir.useDirectIO("f", WriteCategory.MERGE, estimatedMergeBytes = 512L, fileLength = 2048L))
        assertFalse(dir.useDirectIO("f", WriteCategory.MERGE, estimatedMergeBytes = 2048L, fileLength = 512L))
        assertTrue(dir.useDirectIO("f", WriteCategory.MERGE, estimatedMergeBytes = 1024L, fileLength = 1024L))
        assertTrue(dir.useDirectIO("f", WriteCategory.MERGE, estimatedMergeBytes = null, fileLength = null))

        val bytes = ByteArray(4096) { (it and 0xFF).toByte() }
        dir.createOutput("merged.bin", WriteCategory.MERGE, estimatedMergeBytes = 4096L).use {
            it.writeBytes(bytes, 0, bytes.size)
        }
        val read = dir.openInput("merged.bin", WriteCategory.MERGE, estimatedMergeBytes = 4096L).use { inp ->
            ByteArray(inp.length.toInt()).also { inp.readBytes(it, 0, it.size) }
        }
        assertContentEquals(bytes, read)

        dir.close()
        assertFailsWith<StoreException> { dir.openInput("merged.bin") }
        assertFailsWith<StoreException> { dir.createOutput("another.bin") }
    }
}
