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
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneDocValuesCompatibilityTest {
    private val maxDoc = 40_000

    private fun term(i: Int) = "term-${i.toString().padStart(6, '0')}-${"x".repeat(i % 23)}"

    private fun luceneIndex(): ByteBuffersDirectory {
        val dir = ByteBuffersDirectory()
        val random = Random(77)
        IndexWriter(dir, IndexWriterConfig().setUseCompoundFile(false).setRAMBufferSizeMB(512.0)).use { w ->
            for (d in 0 until maxDoc) w.addDocument(Document().apply {
                if (d % 3 != 1) add(NumericDocValuesField("sparse", random.nextLong(-1000, 1000)))
                add(NumericDocValuesField.indexedField("dense", (d / 100).toLong()))
                add(NumericDocValuesField("gcd", 5_000_000_000L + (d % 97) * 1000L))
                add(NumericDocValuesField("table", listOf(-7L, 1L shl 40, 99L)[d % 3]))
                add(NumericDocValuesField("blocks", if (d < 16_384) (d % 4).toLong() else random.nextLong(0, 1L shl 40)))
                add(NumericDocValuesField("const", 42L))
                if (d % 5 != 0) add(BinaryDocValuesField("bin", BytesRef("b$d".repeat(d % 4 + 1))))
                add(BinaryDocValuesField("binfixed", BytesRef(String.format("%08d", d))))
                add(SortedDocValuesField.indexedField("sorted", BytesRef(term(d % 3000))))
                if (d % 2 == 0) {
                    add(SortedSetDocValuesField("set", BytesRef(term(d % 500))))
                    add(SortedSetDocValuesField("set", BytesRef(term((d * 7) % 500))))
                }
                add(SortedSetDocValuesField.indexedField("set1", BytesRef(term(d % 17))))
                add(SortedNumericDocValuesField.indexedField("sn", (d % 50).toLong()))
                if (d % 4 == 0) add(SortedNumericDocValuesField.indexedField("sn", -(d % 9).toLong()))
            })
            w.commit()
        }
        return dir
    }

    private fun bytes(dir: com.oddlyclever.kucene.store.Directory, name: String): ByteArray =
        dir.openInput(name).use { input -> ByteArray(input.length.toInt()).also { input.readBytes(it, 0, it.size) } }

    @Test
    fun docValuesRoundTripByteIdenticalWithLucene() {
        val lucene = luceneIndex()
        val kucene = lucene.toKucene()
        val segment = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader).segments.single().info
        val infos = Lucene94FieldInfosFormat.read(kucene, segment)
        val suffix = Lucene90DocValuesFormat.SUFFIX
        val read = Lucene90DocValuesFormat.read(kucene, segment, infos, suffix)
        val byName = read.mapKeys { infos.byNumber(it.key)!!.name }

        DirectoryReader.open(lucene).use { reader ->
            val leaf = reader.leaves().single().reader()
            val sparse = byName.getValue("sparse") as DocValuesField.Numeric
            val lsparse = leaf.getNumericDocValues("sparse")
            for ((i, doc) in sparse.docs.withIndex()) {
                assertEquals(doc, lsparse.nextDoc())
                assertEquals(lsparse.longValue(), sparse.values[i])
            }
            for (name in listOf("dense", "gcd", "table", "blocks", "const")) {
                val f = byName.getValue(name) as DocValuesField.Numeric
                val l = leaf.getNumericDocValues(name)
                assertEquals(maxDoc, f.docs.size, name)
                for (i in 0 until maxDoc) {
                    l.nextDoc()
                    assertEquals(l.longValue(), f.values[i], "$name doc $i")
                }
            }
            val bin = byName.getValue("bin") as DocValuesField.Binary
            val lbin = leaf.getBinaryDocValues("bin")
            for ((i, doc) in bin.docs.withIndex()) {
                assertEquals(doc, lbin.nextDoc())
                assertContentEquals(BytesRef.deepCopyOf(lbin.binaryValue()).bytes, bin.values[i])
            }
            val sorted = byName.getValue("sorted") as DocValuesField.Sorted
            assertEquals(term(1234 % 3000), sorted.values[1234].decodeToString())
            val set = byName.getValue("set") as DocValuesField.SortedSet
            val lset = LuceneDocValues.getSortedSet(leaf, "set")
            for ((i, doc) in set.docs.withIndex()) {
                assertEquals(doc, lset.nextDoc())
                val expected = List(lset.docValueCount()) { lset.lookupOrd(lset.nextOrd()).utf8ToString() }
                assertEquals(expected, set.values[i].map { it.decodeToString() })
            }
            val sn = byName.getValue("sn") as DocValuesField.SortedNumeric
            assertContentEquals(longArrayOf(-8, 44), sn.values[4 * 11])
        }

        val names = listOf("dvd", "dvm", "dvs", "dvp").map { IndexFileNames.segmentFileName(segment.name, suffix, it) }
        val originals = names.associateWith { bytes(kucene, it) }
        names.forEach { kucene.deleteFile(it) }
        Lucene90DocValuesFormat.write(kucene, segment, read.map { (number, field) -> infos.byNumber(number)!! to field }, suffix)
        for (name in names) assertContentEquals(originals.getValue(name), bytes(kucene, name), name)

        val target = ByteBuffersDirectory()
        kucene.copyInto(target)
        assertTrue(CheckIndex(target).use { it.checkIndex() }.clean)
    }
}
