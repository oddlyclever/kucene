package com.oddlyclever.kucene.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame

class FilterAndByteTrackingDirectoryTest {
    @Test
    fun filterDirectoryUnwrapsAndDelegatesOperations() {
        val base = ByteArrayDirectory()
        val wrapper1 = FilterDirectory(base)
        val wrapper2 = ByteWritesTrackingDirectoryWrapper(wrapper1)

        assertSame(base, FilterDirectory.unwrap(base))
        assertSame(base, FilterDirectory.unwrap(wrapper1))
        assertSame(base, FilterDirectory.unwrap(wrapper2))

        wrapper2.createOutput("hello.bin", WriteCategory.FLUSH).use { out ->
            out.writeBytes(byteArrayOf(1, 2, 3, 4), 0, 4)
        }
        assertEquals(listOf("hello.bin"), wrapper2.listAll())
        assertEquals(4L, wrapper2.fileLength("hello.bin"))
        val readBack = wrapper2.openInput("hello.bin").use { input ->
            ByteArray(4).also { input.readBytes(it, 0, 4) }
        }
        assertContentEquals(byteArrayOf(1, 2, 3, 4), readBack)
    }

    @Test
    fun byteWritesTrackingDirectoryWrapperTracksCategoriesAndTemps() {
        val base = ByteArrayDirectory()
        val noTempTracker = ByteWritesTrackingDirectoryWrapper(base, trackTempOutput = false)

        val flushOut = noTempTracker.createOutput("seg0.dat", WriteCategory.FLUSH)
        flushOut.writeBytes(ByteArray(12), 0, 12)
        // Not counted until closed; double-close must not double-count.
        assertEquals(0L, noTempTracker.flushedBytes)
        flushOut.close()
        flushOut.close()
        assertEquals(12L, noTempTracker.flushedBytes)
        assertEquals(0L, noTempTracker.mergedBytes)
        assertEquals(12L, noTempTracker.totalBytesWritten)

        noTempTracker.createOutput("seg1.dat", WriteCategory.MERGE).use {
            it.writeBytes(ByteArray(20), 0, 20)
        }
        assertEquals(20L, noTempTracker.mergedBytes)
        assertEquals(32L, noTempTracker.totalBytesWritten)

        // Temp output not tracked when trackTempOutput = false
        noTempTracker.createTempOutput("tmp", ".dat", WriteCategory.FLUSH).use {
            it.writeBytes(ByteArray(5), 0, 5)
        }
        assertEquals(12L, noTempTracker.flushedBytes)

        // Temp output tracked when trackTempOutput = true
        val withTempTracker = ByteWritesTrackingDirectoryWrapper(base, trackTempOutput = true)
        withTempTracker.createTempOutput("tmp2", ".dat", WriteCategory.MERGE).use {
            it.writeBytes(ByteArray(7), 0, 7)
        }
        assertEquals(7L, withTempTracker.mergedBytes)
        assertEquals(7L, withTempTracker.totalBytesWritten)
    }
}
