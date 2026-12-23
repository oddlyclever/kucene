package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.GroupingSearch
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LuceneClause
import org.apache.lucene.search.BooleanQuery as LuceneBoolean
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Sort
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.grouping.GroupingSearch as LuceneGrouping
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.search.SortField as LuceneSortField

class LuceneGroupingParityTest {
    @Test
    fun groupsMatchLucene() {
        val random = Random(9)
        val words = listOf("red", "green", "blue", "fast", "slow", "big")
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(150)).use { w ->
            for (i in 0 until 600) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.YES))
                add(TextField("body", List(2 + random.nextInt(8)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                if (i % 9 != 0) add(SortedDocValuesField("author", BytesRef("author${random.nextInt(25)}")))
                add(NumericDocValuesField("price", random.nextLong(0, 1000)))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                fun lid(doc: Int) = lr.storedFields().document(doc).get("id")
                fun kid(doc: Int) = ks.storedDocument(doc).fields.first { it.name == "id" }.value
                val cases = listOf(
                    Triple(TermQuery("body", "red"), LuceneTermQuery(Term("body", "red")) as org.apache.lucene.search.Query, 0),
                    Triple(
                        BooleanQuery(listOf(BooleanClause(TermQuery("body", "fast"), Occur.Should), BooleanClause(TermQuery("body", "blue"), Occur.Should))),
                        LuceneBoolean.Builder().add(LuceneTermQuery(Term("body", "fast")), LuceneClause.Occur.SHOULD).add(LuceneTermQuery(Term("body", "blue")), LuceneClause.Occur.SHOULD).build(),
                        1,
                    ),
                )
                for ((ours, theirs, variant) in cases) for (byPrice in listOf(false, true)) for (offset in listOf(0, 3)) {
                    val lg = LuceneGrouping("author").apply {
                        setAllGroups(true)
                        setGroupDocsLimit(3)
                        if (byPrice) setGroupSort(Sort(LuceneSortField("price", LuceneSortField.Type.LONG)))
                        if (variant == 1) setSortWithinGroup(Sort(LuceneSortField("price", LuceneSortField.Type.LONG, true)))
                    }
                    val expected = lg.search<BytesRef>(ls, theirs, offset, 7)
                    val kg = GroupingSearch("author").apply {
                        allGroups = true
                        groupDocsLimit = 3
                        if (byPrice) groupSort = com.oddlyclever.kucene.Sort(listOf(SortField.Numeric("price")))
                        if (variant == 1) sortWithinGroup = com.oddlyclever.kucene.Sort(listOf(SortField.Numeric("price", reverse = true)))
                    }
                    val got = kg.search(ks, ours, offset, 7)
                    val label = "$ours byPrice=$byPrice offset=$offset"
                    assertEquals(expected.totalHitCount, got.totalHitCount, "$label totalHitCount")
                    assertEquals(expected.totalGroupedHitCount, got.totalGroupedHitCount, "$label totalGroupedHitCount")
                    assertEquals(expected.totalGroupCount, got.totalGroupCount, "$label totalGroupCount")
                    assertEquals(expected.groups.map { it.groupValue()?.utf8ToString() }, got.groups.map { it.groupValue }, "$label group order")
                    for ((e, g) in expected.groups.zip(got.groups)) {
                        assertEquals(e.scoreDocs().map { lid(it.doc) }, g.scoreDocs.map { kid(it.docId) }, "$label docs of ${g.groupValue}")
                        assertEquals(e.totalHits().value().toInt(), g.totalHits, "$label hits of ${g.groupValue}")
                        if (variant == 0) assertTrue(abs(e.maxScore() - g.maxScore) < 1e-4, "$label maxScore of ${g.groupValue}: ${e.maxScore()} vs ${g.maxScore}")
                    }
                }
            }
        }
    }
}
