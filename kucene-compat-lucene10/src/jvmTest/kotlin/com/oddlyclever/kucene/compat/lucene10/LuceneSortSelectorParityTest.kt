package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.NumericSortType
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.SortedNumericSelector
import com.oddlyclever.kucene.SortedSetSelector
import com.oddlyclever.kucene.nearestLatLon
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleField
import org.apache.lucene.document.Field
import org.apache.lucene.document.FloatField
import org.apache.lucene.document.IntField
import org.apache.lucene.document.LatLonPoint
import org.apache.lucene.document.LongField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.FieldDoc
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAll
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.SortField as LSortField
import org.apache.lucene.search.SortedNumericSelector as LNumSel
import org.apache.lucene.search.SortedNumericSortField
import org.apache.lucene.search.SortedSetSelector as LSetSel
import org.apache.lucene.search.SortedSetSortField
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneSortSelectorParityTest {
    @Test
    fun multiValuedSortsAndNearestMatchLucene() {
        val random = Random(100)
        val words = listOf("ant", "bee", "cat", "dog", "eel", "fox", "gnu")
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(50)).use { w ->
            for (i in 0 until 200) w.addDocument(Document().apply {
                repeat(random.nextInt(4)) { add(LongField("l", random.nextLong(-50, 50), Field.Store.NO)) }
                repeat(random.nextInt(4)) { add(IntField("i", random.nextInt(-50, 50), Field.Store.NO)) }
                repeat(random.nextInt(4)) { add(DoubleField("d", random.nextInt(-40, 40) / 4.0, Field.Store.NO)) }
                repeat(random.nextInt(4)) { add(FloatField("f", random.nextInt(-40, 40) / 2f, Field.Store.NO)) }
                repeat(random.nextInt(5)) { add(SortedSetDocValuesField("s", BytesRef(words[random.nextInt(words.size)]))) }
                repeat(random.nextInt(3)) { add(LatLonPoint("p", random.nextDouble(40.0, 50.0), random.nextDouble(-80.0, -70.0))) }
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val numTypes = mapOf(
            "l" to (NumericSortType.Long to LSortField.Type.LONG),
            "i" to (NumericSortType.Int to LSortField.Type.INT),
            "d" to (NumericSortType.Double to LSortField.Type.DOUBLE),
            "f" to (NumericSortType.Float to LSortField.Type.FLOAT),
        )
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                fun check(name: String, kSort: Sort, lSort: LSort) {
                    val expected = ls.search(LMatchAll(), 1000, lSort).scoreDocs.map { it.doc }
                    val got = ks.search(MatchAllDocsQuery, 1000, kSort).scoreDocs.map { it.docId }
                    assertEquals(expected, got, name)
                }
                for ((field, types) in numTypes) for (sel in SortedNumericSelector.entries) for (reverse in listOf(false, true)) {
                    val lsel = if (sel == SortedNumericSelector.Min) LNumSel.Type.MIN else LNumSel.Type.MAX
                    check("$field $sel $reverse", Sort.of(SortField.SortedNumeric(field, types.first, reverse, sel)), LSort(SortedNumericSortField(field, types.second, reverse, lsel)))
                }
                val missing = SortedNumericSortField("l", LSortField.Type.LONG, false).apply { missingValue = 7L }
                check("missing", Sort.of(SortField.SortedNumeric("l", missingValue = 7.0)), LSort(missing))
                for (sel in SortedSetSelector.entries) for (reverse in listOf(false, true)) for (last in listOf(false, true)) {
                    val lsel = LSetSel.Type.valueOf(sel.name.replace(Regex("([a-z])([A-Z])"), "$1_$2").uppercase())
                    val lf = SortedSetSortField("s", reverse, lsel).apply { if (last) missingValue = LSortField.STRING_LAST }
                    check("s $sel $reverse $last", Sort.of(SortField.SortedSet("s", reverse, sel, last)), LSort(lf))
                }
                for (n in listOf(1, 7, 60, 500)) {
                    val expected = LatLonPoint.nearest(ls, "p", 45.0, -75.0, n).scoreDocs.map { it.doc to ((it as FieldDoc).fields[0] as Double) }
                    val got = ks.nearestLatLon("p", 45.0, -75.0, n).map { it.docId to it.distanceMeters }
                    assertEquals(expected, got, "nearest $n")
                }
            }
        }
    }
}
