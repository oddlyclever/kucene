package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BlockJoinSortType
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.JoinNumericType
import com.oddlyclever.kucene.JoinScoreMode
import com.oddlyclever.kucene.NumericJoinQuery
import com.oddlyclever.kucene.ParentChildrenBlockJoinQuery
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.SortField as LSortField
import org.apache.lucene.search.TermQuery as LTerm
import org.apache.lucene.search.join.JoinUtil
import org.apache.lucene.search.join.ParentChildrenBlockJoinQuery as LParentChildren
import org.apache.lucene.search.join.QueryBitSetProducer
import org.apache.lucene.search.join.ScoreMode
import org.apache.lucene.search.join.ToParentBlockJoinSortField
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneJoinExtrasParityTest {
    private val words = listOf("red", "green", "blue", "cyan")

    @Test
    fun joinExtrasMatchLucene() {
        val random = Random(145)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(40)).use { w ->
            for (p in 0 until 80) {
                val block = ArrayList<Document>()
                repeat(random.nextInt(5)) {
                    block += Document().apply {
                        add(StringField("type", "child", Field.Store.NO))
                        add(TextField("body", List(1 + random.nextInt(4)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                        if (random.nextInt(4) != 0) repeat(1 + random.nextInt(2)) { add(SortedNumericDocValuesField("price", random.nextLong(0, 500))) }
                        if (random.nextInt(4) != 0) repeat(1 + random.nextInt(2)) { add(SortedSetDocValuesField("tag", BytesRef(words[random.nextInt(words.size)]))) }
                    }
                }
                block += Document().apply {
                    add(StringField("type", "parent", Field.Store.NO))
                    add(TextField("body", words[random.nextInt(words.size)], Field.Store.NO))
                    add(NumericDocValuesField("ref", random.nextLong(0, 30)))
                    add(SortedNumericDocValuesField("refs", random.nextLong(0, 30)))
                    add(LongPoint("id", p.toLong()))
                    add(IntPoint("iid", p))
                }
                w.addDocuments(block)
            }
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val parents = QueryBitSetProducer(LTerm(Term("type", "parent")))
        val children = QueryBitSetProducer(LTerm(Term("type", "child")))
        val kParents = TermQuery("type", "parent")
        val kChildren = TermQuery("type", "child")
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                // ParentChildrenBlockJoinQuery for every parent.
                for (sd in ls.search(LTerm(Term("type", "parent")), 1000).scoreDocs) {
                    val expected = ls.search(LParentChildren(parents, LTerm(Term("body", "red")), sd.doc), 1000).scoreDocs.associate { it.doc to it.score }
                    val got = ks.search(ParentChildrenBlockJoinQuery(kParents, TermQuery("body", "red"), sd.doc), 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                    assertEquals(expected, got, "parent ${sd.doc}")
                }
                // ToParentBlockJoinSortField over numeric and string child values.
                for (reverse in listOf(false, true)) for (reverseChildren in listOf(false, true)) {
                    val lNum = ToParentBlockJoinSortField("price", LSortField.Type.LONG, reverse, reverseChildren, parents, children)
                    val kNum = SortField.ToParentBlockJoin("price", BlockJoinSortType.Long, kParents, kChildren, reverse, reverseChildren)
                    assertEquals(
                        ls.search(LTerm(Term("type", "parent")), 1000, LSort(lNum, LSortField.FIELD_DOC)).scoreDocs.map { it.doc },
                        ks.search(kParents, 1000, Sort.of(kNum, SortField.Doc())).scoreDocs.map { it.docId },
                        "price $reverse $reverseChildren",
                    )
                    val lStr = ToParentBlockJoinSortField("tag", LSortField.Type.STRING, reverse, reverseChildren, parents, children)
                    val kStr = SortField.ToParentBlockJoin("tag", BlockJoinSortType.String, kParents, kChildren, reverse, reverseChildren)
                    assertEquals(
                        ls.search(LTerm(Term("type", "parent")), 1000, LSort(lStr, LSortField.FIELD_DOC)).scoreDocs.map { it.doc },
                        ks.search(kParents, 1000, Sort.of(kStr, SortField.Doc())).scoreDocs.map { it.docId },
                        "tag $reverse $reverseChildren",
                    )
                }
                val withChildMissing = ToParentBlockJoinSortField("price", LSortField.Type.LONG, false, false, 250L, 100L, parents, children)
                assertEquals(
                    ls.search(LTerm(Term("type", "parent")), 1000, LSort(withChildMissing, LSortField.FIELD_DOC)).scoreDocs.map { it.doc },
                    ks.search(kParents, 1000, Sort.of(SortField.ToParentBlockJoin("price", BlockJoinSortType.Long, kParents, kChildren, parentMissingValue = 250.0, childMissingValue = 100.0), SortField.Doc())).scoreDocs.map { it.docId },
                    "child missing",
                )
                // Numeric joins from parents' ref values to the id points.
                for (mode in ScoreMode.entries) {
                    val kMode = JoinScoreMode.valueOf(mode.name)
                    for ((multi, from) in listOf(false to "ref", true to "refs")) {
                        for ((type, to) in listOf(Long::class.javaObjectType to "id", Int::class.javaObjectType to "iid")) {
                            val lq = JoinUtil.createJoinQuery(from, multi, to, type, LTerm(Term("body", "blue")), ls, mode)
                            val expected = ls.search(lq, 1000).scoreDocs.associate { it.doc to it.score }
                            val kType = if (to == "id") JoinNumericType.Long else JoinNumericType.Int
                            val got = ks.search(NumericJoinQuery(from, multi, to, kType, TermQuery("body", "blue"), kMode), 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                            assertTrue(expected.isNotEmpty())
                            assertEquals(expected, got, "join $mode $from $to")
                        }
                    }
                }
            }
        }
    }
}
