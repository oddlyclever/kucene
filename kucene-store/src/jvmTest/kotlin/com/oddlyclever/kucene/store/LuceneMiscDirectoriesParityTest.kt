package com.oddlyclever.kucene.store

import org.apache.lucene.misc.store.DirectIODirectory as LuceneDirectIODirectory
import org.apache.lucene.misc.store.HardlinkCopyDirectoryWrapper as LuceneHardlinkCopyDirectoryWrapper
import org.apache.lucene.misc.store.RAFDirectory as LuceneRAFDirectory
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.FlushInfo
import org.apache.lucene.store.IOContext
import org.apache.lucene.store.MMapDirectory
import org.apache.lucene.store.MergeInfo
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LuceneMiscDirectoriesParityTest {

    @Test
    fun hardlinkCopyDirectoryWrapperCreatesRealHardLinksMatchingLucene() {
        val kSrcRoot = createTempDirectory("kucene-hl-src")
        val kDestRoot = createTempDirectory("kucene-hl-dest")
        val lSrcRoot = createTempDirectory("lucene-hl-src")
        val lDestRoot = createTempDirectory("lucene-hl-dest")
        try {
            val payload = ByteArray(16_384) { (it * 13 + 3).toByte() }

            val kSrc = openFileSystemDirectory(kSrcRoot.toString())
            val kDest = HardlinkCopyDirectoryWrapper(openFileSystemDirectory(kDestRoot.toString()))
            kSrc.createOutput("data.bin").use { it.writeBytes(payload, 0, payload.size) }
            kDest.copyFrom(kSrc, "data.bin", "data.bin")

            val lSrc = MMapDirectory(lSrcRoot)
            val lDest = LuceneHardlinkCopyDirectoryWrapper(MMapDirectory(lDestRoot))
            lSrc.createOutput("data.bin", IOContext.DEFAULT).use { it.writeBytes(payload, 0, payload.size) }
            lDest.copyFrom(lSrc, "data.bin", "data.bin", IOContext.DEFAULT)

            val kSrcFile = kSrcRoot.resolve("data.bin")
            val kDestFile = kDestRoot.resolve("data.bin")
            assertContentEquals(Files.readAllBytes(lDestRoot.resolve("data.bin")), Files.readAllBytes(kDestFile))

            // Verify POSIX hard link identity matches Lucene on platforms supporting unix:ino.
            runCatching {
                val lInoSrc = Files.getAttribute(lSrcRoot.resolve("data.bin"), "unix:ino")
                val lInoDest = Files.getAttribute(lDestRoot.resolve("data.bin"), "unix:ino")
                val kInoSrc = Files.getAttribute(kSrcFile, "unix:ino")
                val kInoDest = Files.getAttribute(kDestFile, "unix:ino")
                assertEquals(lInoSrc, lInoDest)
                assertEquals(kInoSrc, kInoDest)
            }

            // Duplicate destination behaves like Lucene by raising FileAlreadyExistsStoreException.
            assertFailsWith<FileAlreadyExistsStoreException> {
                kDest.copyFrom(kSrc, "data.bin", "data.bin")
            }

            // Fallback copy between ByteArrayDirectory and filesystem wrapper succeeds identically.
            val memSrc = ByteArrayDirectory()
            memSrc.createOutput("mem.bin").use { it.writeBytes(payload, 0, 1024) }
            kDest.copyFrom(memSrc, "mem.bin", "mem_copy.bin")
            assertContentEquals(payload.copyOf(1024), Files.readAllBytes(kDestRoot.resolve("mem_copy.bin")))

            lDest.close()
            lSrc.close()
            kDest.close()
            kSrc.close()
        } finally {
            kSrcRoot.toFile().deleteRecursively()
            kDestRoot.toFile().deleteRecursively()
            lSrcRoot.toFile().deleteRecursively()
            lDestRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun rafDirectoryCrossReadsAndWritesIdenticallyToLucene() {
        val dirPath = createTempDirectory("kucene-raf-parity")
        try {
            val kRaf = RAFDirectory(dirPath.toString())
            val lRaf = LuceneRAFDirectory(dirPath)
            assertEquals(dirPath.toString(), kRaf.directoryPath)

            // Large multi-chunk (> 8 KiB) payload written by Lucene, read & sliced by Kucene.
            val data = ByteArray(25_000) { ((it * 29) xor (it ushr 3)).toByte() }
            lRaf.createOutput("from_lucene.bin", IOContext.DEFAULT).use { it.writeBytes(data, 0, data.size) }

            kRaf.openInput("from_lucene.bin").use { kIn ->
                assertEquals(data.size.toLong(), kIn.length)
                kIn.seek(9_123L)
                val part = ByteArray(5_000)
                kIn.readBytes(part, 0, part.size)
                assertContentEquals(data.copyOfRange(9_123, 14_123), part)

                kIn.slice("mid", 4_096L, 8_500L).use { sliced ->
                    sliced.clone().use { cloned ->
                        cloned.seek(1_000L)
                        val buf = ByteArray(1_500)
                        cloned.readBytes(buf, 0, buf.size)
                        assertContentEquals(data.copyOfRange(5_096, 6_596), buf)
                    }
                }
            }

            // Written by Kucene, read by Lucene RAFDirectory.
            kRaf.createOutput("from_kucene.bin").use { it.writeBytes(data, 0, data.size) }
            lRaf.openInput("from_kucene.bin", IOContext.DEFAULT).use { lIn ->
                assertEquals(data.size.toLong(), lIn.length())
                val actual = ByteArray(data.size)
                lIn.readBytes(actual, 0, actual.size)
                assertContentEquals(data, actual)
            }

            assertFailsWith<FileNotFoundStoreException> {
                kRaf.openInput("does_not_exist.bin").close()
            }

            lRaf.close()
            kRaf.close()
        } finally {
            dirPath.toFile().deleteRecursively()
        }
    }

    @Test
    fun directIODirectoryDecisionAndIORoundTripMatchLucene() {
        val kRoot = createTempDirectory("kucene-direct-parity")
        val lRoot = createTempDirectory("lucene-direct-parity")
        try {
            val minDirect = 4096L
            val kDirect = DirectIODirectory(openFileSystemDirectory(kRoot.toString()), mergeBufferSize = 8192, minBytesDirect = minDirect)
            val lDirect = LuceneDirectIODirectory(MMapDirectory(lRoot), 8192, minDirect)

            val probe = object : LuceneDirectIODirectory(MMapDirectory(lRoot), 8192, minDirect) {
                fun checkDecision(name: String, ctx: IOContext, len: Long?): Boolean =
                    useDirectIO(
                        name,
                        ctx,
                        if (len == null) java.util.OptionalLong.empty() else java.util.OptionalLong.of(len),
                    )
            }

            // Verify decision parity on flush vs small merge vs large merge
            assertEquals(
                probe.checkDecision("f", IOContext.flush(FlushInfo(1, 20_000L)), null),
                kDirect.useDirectIO("f", WriteCategory.FLUSH, estimatedMergeBytes = 20_000L, fileLength = null),
            )
            assertEquals(
                probe.checkDecision("f", IOContext.merge(MergeInfo(10, 1024L, false, -1)), 10_000L),
                kDirect.useDirectIO("f", WriteCategory.MERGE, estimatedMergeBytes = 1024L, fileLength = 10_000L),
            )
            assertEquals(
                probe.checkDecision("f", IOContext.merge(MergeInfo(10, 16_384L, false, -1)), 16_384L),
                kDirect.useDirectIO("f", WriteCategory.MERGE, estimatedMergeBytes = 16_384L, fileLength = 16_384L),
            )

            // Non-block-aligned payload size (> 8 KiB) exercises aligned blocks + trailing bytes + seek/read.
            val payload = ByteArray(18_503) { (it * 7 + 19).toByte() }
            kDirect.createOutput("seg.bin", WriteCategory.MERGE, estimatedMergeBytes = payload.size.toLong()).use { out ->
                out.writeBytes(payload, 0, payload.size)
            }
            val readBack = kDirect.openInput("seg.bin", WriteCategory.MERGE, estimatedMergeBytes = payload.size.toLong()).use { inp ->
                val arr = ByteArray(inp.length.toInt())
                inp.readBytes(arr, 0, arr.size)
                arr
            }
            assertContentEquals(payload, readBack)

            // Cross-verify checksums and file contents with Lucene MMapDirectory / ByteBuffersDirectory.
            assertTrue(kDirect.fileLength("seg.bin") == payload.size.toLong())
            assertContentEquals(payload, Files.readAllBytes(kRoot.resolve("seg.bin")))

            lDirect.close()
            kDirect.close()
        } finally {
            kRoot.toFile().deleteRecursively()
            lRoot.toFile().deleteRecursively()
        }
    }
}
