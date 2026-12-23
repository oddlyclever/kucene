package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.CorruptIndexException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OfflineSorterTest {
    @Test
    fun sortEmptyAndSinglePartitionAndCustomComparator() {
        val dir = ByteArrayDirectory()
        dir.createOutput("empty.bin").use { CodecUtil.writeFooter(it) }
        val sorter = OfflineSorter(dir, "test")
        val emptyOut = sorter.sort("empty.bin")
        dir.openChecksumInput(emptyOut).use { input ->
            OfflineSorter.ByteSequencesReader(input, emptyOut).use { reader ->
                assertEquals(null, reader.next())
                CodecUtil.checkFooter(input)
            }
        }
        assertEquals(0L, sorter.sortInfo?.lineCount)

        val records = listOf("banana", "apple", "cherry", "date", "apricot")
        dir.createOutput("in.bin").use { out ->
            OfflineSorter.ByteSequencesWriter(out).use { writer ->
                for (r in records) writer.write(BytesRef.fromUtf8(r))
                CodecUtil.writeFooter(out)
            }
        }
        val revSorter = OfflineSorter(
            dir = dir,
            tempFileNamePrefix = "rev",
            comparator = Comparator { a, b -> b.compareTo(a) },
        )
        val sortedFile = revSorter.sort("in.bin")
        val actual = readAll(dir, sortedFile)
        assertEquals(records.sortedDescending(), actual)
        assertEquals(5L, revSorter.sortInfo?.lineCount)
        assertEquals(0, revSorter.sortInfo?.mergeRounds)
    }

    @Test
    fun sortMultiRoundMergeFixedLengthAndCorruptFooter() {
        val dir = ByteArrayDirectory()
        val items = (0 until 120).reversed().map { "k-${it.toString().padStart(4, '0')}" }
        dir.createOutput("many.bin").use { out ->
            OfflineSorter.ByteSequencesWriter(out).use { writer ->
                for (item in items) writer.write(BytesRef.fromUtf8(item))
                CodecUtil.writeFooter(out)
            }
        }
        // Small buffer forces multiple partitions; maxTempFiles=3 forces cascading merge rounds.
        val multiSorter = OfflineSorter(
            dir = dir,
            tempFileNamePrefix = "multi",
            ramBufferSize = OfflineSorter.BufferSize.ofBytesUnchecked(128),
            maxTempFiles = 3,
            valueLength = 6,
        )
        val sortedName = multiSorter.sort("many.bin")
        assertTrue(multiSorter.sortInfo!!.mergeRounds >= 2)
        assertEquals(items.sorted(), readAll(dir, sortedName))
        // Only original input and final sorted output remain in dir
        assertEquals(setOf("many.bin", sortedName), dir.listAll().toSet())

        // Corrupt the last byte before footer -> checkFooter should fail
        val bytes = dir.toByteArray("many.bin")
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0xFF).toByte()
        dir.createOutput("corrupt.bin").use { it.writeBytes(bytes) }
        assertFailsWith<CorruptIndexException> { multiSorter.sort("corrupt.bin") }

        assertFailsWith<IllegalArgumentException> { OfflineSorter.BufferSize.megabytes(0) }
        assertFailsWith<IllegalArgumentException> { OfflineSorter(dir, "bad", maxTempFiles = 1) }
        assertFailsWith<IllegalArgumentException> { OfflineSorter(dir, "bad", valueLength = 0) }
    }

    private fun readAll(dir: ByteArrayDirectory, name: String): List<String> {
        val out = ArrayList<String>()
        dir.openChecksumInput(name).use { input ->
            OfflineSorter.ByteSequencesReader(input, name).use { reader ->
                while (true) {
                    val next = reader.next() ?: break
                    out += next.utf8ToString()
                }
                CodecUtil.checkFooter(input)
            }
        }
        return out
    }
}
