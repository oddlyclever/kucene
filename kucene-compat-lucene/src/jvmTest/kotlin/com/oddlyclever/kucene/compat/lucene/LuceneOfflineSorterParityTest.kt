package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.apache.lucene.codecs.CodecUtil as LuceneCodecUtil
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.OfflineSorter as LuceneOfflineSorter

class LuceneOfflineSorterParityTest {
    @Test
    fun bidirectionalWireCompatibilityWithLucene106() {
        val random = Random(210)
        val records = List(150) { i ->
            val len = 4 + random.nextInt(24)
            ByteArray(len) { b -> ((i * 31 + b * 17 + random.nextInt(256)) and 0xFF).toByte() }
        }

        // 1. Write unsorted file in Lucene, sort in both Lucene and Kucene, compare file bytes!
        val lDir = ByteBuffersDirectory()
        lDir.createOutput("unsorted.bin", IOContext.DEFAULT).use { lOut ->
            LuceneOfflineSorter.ByteSequencesWriter(lOut).use { writer ->
                for (r in records) writer.write(r)
                LuceneCodecUtil.writeFooter(lOut)
            }
        }
        val kDir = lDir.toKucene()
        val lSortedName = LuceneOfflineSorter(lDir, "lsort").sort("unsorted.bin")
        val kSortedName = OfflineSorter(kDir, "ksort").sort("unsorted.bin")

        val lSortedBytes = lDir.openInput(lSortedName, IOContext.READONCE).use { inp ->
            ByteArray(inp.length().toInt()).also { inp.readBytes(it, 0, it.size) }
        }
        assertContentEquals(lSortedBytes, kDir.toByteArray(kSortedName))

        // 2. Write unsorted file in Kucene, copy into Lucene and sort with Lucene OfflineSorter!
        val kOutDir = ByteArrayDirectory()
        kOutDir.createOutput("k_unsorted.bin").use { kOut ->
            OfflineSorter.ByteSequencesWriter(kOut).use { writer ->
                for (r in records) writer.write(BytesRef(r))
                CodecUtil.writeFooter(kOut)
            }
        }
        val lFromKDir = ByteBuffersDirectory()
        kOutDir.copyInto(lFromKDir)
        val lSortedFromKName = LuceneOfflineSorter(lFromKDir, "lk").sort("k_unsorted.bin")

        val expectedSorted = ArrayList<ByteArray>()
        lFromKDir.openChecksumInput(lSortedFromKName).use { lIn ->
            LuceneOfflineSorter.ByteSequencesReader(lIn, lSortedFromKName).use { r ->
                while (true) {
                    val item: LuceneBytesRef = r.next() ?: break
                    expectedSorted += item.bytes.copyOfRange(item.offset, item.offset + item.length)
                }
                LuceneCodecUtil.checkFooter(lIn)
            }
        }
        val actualSorted = ArrayList<ByteArray>()
        kDir.openChecksumInput(kSortedName).use { kIn ->
            OfflineSorter.ByteSequencesReader(kIn, kSortedName).use { r ->
                while (true) {
                    val item = r.next() ?: break
                    actualSorted += item.toByteArray()
                }
                CodecUtil.checkFooter(kIn)
            }
        }
        assertEquals(expectedSorted.size, actualSorted.size)
        for (i in expectedSorted.indices) {
            assertContentEquals(expectedSorted[i], actualSorted[i])
        }
    }
}
