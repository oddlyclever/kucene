package com.oddlyclever.kucene.compat.lucene

import org.apache.lucene.document.BinaryDocValuesField
import org.apache.lucene.document.Document
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.DocValues as LuceneDocValues
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneDocValuesAdversarialTest {
    private fun bytes(dir: com.oddlyclever.kucene.store.Directory, name: String): ByteArray =
        dir.openInput(name).use { input -> ByteArray(input.length.toInt()).also { input.readBytes(it, 0, it.size) } }

    @Test
    fun edgeNumericExtremeValuesGcdOverflowAndMultiBlockAreByteIdenticalWithLucene() {
        val maxDoc = 17_000
        val dir = ByteBuffersDirectory()
        IndexWriter(dir, IndexWriterConfig().setUseCompoundFile(false).setRAMBufferSizeMB(512.0)).use { w ->
            for (d in 0 until maxDoc) {
                w.addDocument(
                    Document().apply {
                        // Sparse extreme values + >256 distinct values (mixes Long.MIN_VALUE / Long.MAX_VALUE / signed negative)
                        when {
                            d == 0 -> add(NumericDocValuesField.indexedField("extreme257", Long.MIN_VALUE))
                            d == 1 -> add(NumericDocValuesField.indexedField("extreme257", Long.MAX_VALUE))
                            d == 2 -> add(NumericDocValuesField.indexedField("extreme257", Long.MIN_VALUE + 1L))
                            d == 3 -> add(NumericDocValuesField.indexedField("extreme257", Long.MAX_VALUE - 1L))
                            d < 270 -> add(NumericDocValuesField.indexedField("extreme257", (d - 135).toLong()))
                            else -> add(NumericDocValuesField.indexedField("extreme257", if (d % 2 == 0) 0L else -1L))
                        }

                        // Table encoding <= 256 uniques containing Long.MIN_VALUE and Long.MAX_VALUE
                        val tableVal = when (d % 4) {
                            0 -> Long.MIN_VALUE
                            1 -> Long.MAX_VALUE
                            2 -> -1L
                            else -> 7L
                        }
                        add(NumericDocValuesField("extreme_table", tableVal))

                        // Block vBPV (>= 16,384 docs) with block 0 uniform constant and block 1 spanning [Long.MIN_VALUE, Long.MAX_VALUE]
                        val blockVal = if (d < 16_384) {
                            42L
                        } else if (d == 16_384) {
                            Long.MIN_VALUE
                        } else if (d == 16_385) {
                            Long.MAX_VALUE
                        } else {
                            (d - 16_384).toLong() * 13L
                        }
                        add(NumericDocValuesField("extreme_blocks", blockVal))

                        // GCD boundary: values just inside Long.MIN_VALUE / 2 .. Long.MAX_VALUE / 2
                        val gcdHalf = when (d % 3) {
                            0 -> Long.MIN_VALUE / 2
                            1 -> 0L
                            else -> Long.MAX_VALUE / 2
                        }
                        add(NumericDocValuesField("gcd_half_boundary", gcdHalf))

                        // GCD with negative multiples and non-trivial divisor
                        add(NumericDocValuesField("gcd_neg", -3_000_000_000L + (d % 17) * 5000L))

                        // SortedNumeric with Long.MIN_VALUE and Long.MAX_VALUE
                        if (d % 11 == 0) {
                            add(SortedNumericDocValuesField.indexedField("sn_extreme", Long.MIN_VALUE))
                            add(SortedNumericDocValuesField.indexedField("sn_extreme", Long.MAX_VALUE))
                        }
                    },
                )
            }
            w.commit()
        }

        verifyByteIdenticalDocValues(dir)
    }

    @Test
    fun edgeBinaryAndSortedTermsEmptyAndBoundaryCountsAreByteIdenticalWithLucene() {
        val boundaryCounts = listOf(1, 63, 64, 65, 128, 129, 1024, 1025)
        for (termCount in boundaryCounts) {
            val maxDoc = maxOf(termCount, 3)
            val dir = ByteBuffersDirectory()
            IndexWriter(dir, IndexWriterConfig().setUseCompoundFile(false).setRAMBufferSizeMB(512.0)).use { w ->
                for (d in 0 until maxDoc) {
                    w.addDocument(
                        Document().apply {
                            val termBytes = if (d % termCount == 0) {
                                ByteArray(0)
                            } else {
                                "term_${(d % termCount).toString().padStart(5, '0')}_${"z".repeat(d % 19)}".encodeToByteArray()
                            }
                            add(SortedDocValuesField.indexedField("s", BytesRef(termBytes)))
                            add(BinaryDocValuesField("b", BytesRef(termBytes)))
                            if (d == 0 && termCount == 1) {
                                // Empty sorted-set single-term block
                                add(SortedSetDocValuesField("ss", BytesRef(ByteArray(0))))
                            } else {
                                add(SortedSetDocValuesField("ss", BytesRef(termBytes)))
                                add(SortedSetDocValuesField("ss", BytesRef(byteArrayOf(0, (d % 251).toByte()))))
                            }
                        },
                    )
                }
                w.commit()
            }
            verifyByteIdenticalDocValues(dir)
        }
    }

    @Test
    fun gcdHandlesLongMinValueWithoutNegativeReturn() {
        assertEquals(1L, Lucene90DocValuesFormat.gcd(Long.MIN_VALUE, 1L))
        assertTrue(Lucene90DocValuesFormat.gcd(Long.MIN_VALUE, 0L) != 0L)
        assertTrue(Lucene90DocValuesFormat.gcd(Long.MIN_VALUE + 2L, 4L) > 0L)
    }

    private fun verifyByteIdenticalDocValues(lucene: ByteBuffersDirectory) {
        val kucene = lucene.toKucene()
        val segment = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader).segments.single().info
        val infos = Lucene94FieldInfosFormat.read(kucene, segment)
        val suffix = Lucene90DocValuesFormat.SUFFIX
        val read = Lucene90DocValuesFormat.read(kucene, segment, infos, suffix)

        DirectoryReader.open(lucene).use { reader ->
            val leaf = reader.leaves().single().reader()
            for ((number, dvField) in read) {
                val name = infos.byNumber(number)!!.name
                when (dvField) {
                    is DocValuesField.Numeric -> {
                        val ldv = leaf.getNumericDocValues(name)
                        for ((i, doc) in dvField.docs.withIndex()) {
                            assertEquals(doc, ldv.nextDoc(), "$name doc $i")
                            assertEquals(ldv.longValue(), dvField.values[i], "$name val at doc $doc")
                        }
                    }
                    is DocValuesField.Binary -> {
                        val ldv = leaf.getBinaryDocValues(name)
                        for ((i, doc) in dvField.docs.withIndex()) {
                            assertEquals(doc, ldv.nextDoc(), "$name doc $i")
                            assertContentEquals(BytesRef.deepCopyOf(ldv.binaryValue()).bytes, dvField.values[i], "$name val at doc $doc")
                        }
                    }
                    is DocValuesField.Sorted -> {
                        val ldv = leaf.getSortedDocValues(name)
                        for ((i, doc) in dvField.docs.withIndex()) {
                            assertEquals(doc, ldv.nextDoc(), "$name doc $i")
                            assertContentEquals(BytesRef.deepCopyOf(ldv.lookupOrd(ldv.ordValue())).bytes, dvField.values[i], "$name val at doc $doc")
                        }
                    }
                    is DocValuesField.SortedSet -> {
                        val ldv = LuceneDocValues.getSortedSet(leaf, name)
                        for ((i, doc) in dvField.docs.withIndex()) {
                            assertEquals(doc, ldv.nextDoc(), "$name doc $i")
                            val expected = List(ldv.docValueCount()) { BytesRef.deepCopyOf(ldv.lookupOrd(ldv.nextOrd())).bytes }
                            assertEquals(expected.size, dvField.values[i].size, "$name count at doc $doc")
                            for (k in expected.indices) {
                                assertContentEquals(expected[k], dvField.values[i][k], "$name[$k] at doc $doc")
                            }
                        }
                    }
                    is DocValuesField.SortedNumeric -> {
                        val ldv = LuceneDocValues.getSortedNumeric(leaf, name)
                        for ((i, doc) in dvField.docs.withIndex()) {
                            assertEquals(doc, ldv.nextDoc(), "$name doc $i")
                            val expected = LongArray(ldv.docValueCount()) { ldv.nextValue() }
                            assertContentEquals(expected, dvField.values[i], "$name val at doc $doc")
                        }
                    }
                }
            }
        }

        val names = listOf("dvd", "dvm", "dvs", "dvp").map { IndexFileNames.segmentFileName(segment.name, suffix, it) }
        val originals = names.associateWith { bytes(kucene, it) }
        names.forEach { kucene.deleteFile(it) }
        Lucene90DocValuesFormat.write(kucene, segment, read.map { (number, field) -> infos.byNumber(number)!! to field }, suffix)
        for (name in names) assertContentEquals(originals.getValue(name), bytes(kucene, name), "byte mismatch on $name")

        val verifyDir = ByteBuffersDirectory()
        kucene.copyInto(verifyDir)
        assertTrue(CheckIndex(verifyDir).use { it.checkIndex() }.clean)
    }
}
