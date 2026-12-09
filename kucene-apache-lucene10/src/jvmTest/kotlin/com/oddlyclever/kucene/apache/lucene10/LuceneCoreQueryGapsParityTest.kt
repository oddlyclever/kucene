package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.DocValuesRangeQuery
import com.oddlyclever.kucene.FieldExistsQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchNoDocsQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.SortedDocValuesRangeQuery
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LClause
import org.apache.lucene.search.BooleanQuery as LBoolean
import org.apache.lucene.search.FieldDoc
import org.apache.lucene.search.FieldExistsQuery as LExists
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchNoDocsQuery as LNoDocs
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.SortField as LSortField
import org.apache.lucene.search.TermInSetQuery as LTermInSet
import org.apache.lucene.search.TermQuery as LTerm
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LuceneCoreQueryGapsParityTest {
    private val words = listOf("red", "green", "blue", "fast", "slow", "big", "small")

    @Test
    fun queriesAndPaginationMatchLucene() {
        val random = Random(66)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(60)).use { w ->
            for (i in 0 until 300) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.NO))
                if (i % 9 != 0) add(TextField("body", List(1 + random.nextInt(8)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                if (i % 4 != 0) add(NumericDocValuesField("n", random.nextLong(-50, 50)))
                repeat(random.nextInt(3)) { add(SortedNumericDocValuesField("sn", random.nextLong(0, 100))) }
                if (i % 5 != 0) add(SortedDocValuesField("s", BytesRef(words[random.nextInt(words.size)])))
                repeat(random.nextInt(3)) { add(SortedSetDocValuesField("ss", BytesRef(words[random.nextInt(words.size)]))) }
                if (i % 7 == 0) add(KnnFloatVectorField("v", floatArrayOf(random.nextFloat(), random.nextFloat())))
            })
            w.deleteDocuments(Term("id", "10"))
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
                fun lucene(q: LQuery) = ls.search(q, 1000).scoreDocs.associate { it.doc to it.score }
                fun ours(q: com.oddlyclever.kucene.Query) = ks.search(q, 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                fun lt(t: String) = LTerm(Term("body", t))
                for (msm in 0..4) {
                    val lb = LBoolean.Builder().setMinimumNumberShouldMatch(msm)
                    val clauses = ArrayList<BooleanClause>()
                    for (w in listOf("red", "green", "blue", "fast")) {
                        lb.add(lt(w), LClause.Occur.SHOULD)
                        clauses += BooleanClause(TermQuery("body", w), Occur.Should)
                    }
                    assertEquals(lucene(lb.build()), ours(BooleanQuery(clauses, msm)), "msm=$msm")
                    val lm = LBoolean.Builder().setMinimumNumberShouldMatch(msm).add(lt("big"), LClause.Occur.MUST)
                        .add(lt("red"), LClause.Occur.SHOULD).add(lt("slow"), LClause.Occur.SHOULD).add(lt("small"), LClause.Occur.FILTER).build()
                    val km = BooleanQuery(listOf(
                        BooleanClause(TermQuery("body", "big"), Occur.Must), BooleanClause(TermQuery("body", "red"), Occur.Should),
                        BooleanClause(TermQuery("body", "slow"), Occur.Should), BooleanClause(TermQuery("body", "small"), Occur.Filter),
                    ), msm)
                    assertEquals(lucene(lm), ours(km), "must+msm=$msm")
                }
                assertEquals(lucene(LNoDocs()), ours(MatchNoDocsQuery))
                assertEquals(lucene(LTermInSet("body", listOf(BytesRef("red"), BytesRef("slow"), BytesRef("nope")))), ours(TermInSetQuery("body", setOf("red", "slow", "nope"))))
                for (f in listOf("body", "n", "sn", "s", "ss", "v")) {
                    val expected = lucene(LExists(f))
                    assertTrue(expected.isNotEmpty(), f)
                    assertEquals(expected, ours(FieldExistsQuery(f)), "exists $f")
                }
                assertFailsWith<IllegalStateException> { ks.search(FieldExistsQuery("id"), 10) }
                assertEquals(lucene(NumericDocValuesField.newSlowRangeQuery("n", -10, 20)), ours(DocValuesRangeQuery("n", -10, 20)))
                assertEquals(lucene(SortedNumericDocValuesField.newSlowRangeQuery("sn", 30, 60)), ours(DocValuesRangeQuery("sn", 30, 60)))
                for ((lo, hi, li, hiI) in listOf(Quad("blue", "red", true, true), Quad("big", "red", false, false), Quad(null, "fast", true, false), Quad("green", null, false, true))) {
                    assertEquals(
                        lucene(SortedDocValuesField.newSlowRangeQuery("s", lo?.let { BytesRef(it) }, hi?.let { BytesRef(it) }, li, hiI)),
                        ours(SortedDocValuesRangeQuery("s", lo, hi, li, hiI)), "sorted $lo..$hi",
                    )
                    assertEquals(
                        lucene(SortedSetDocValuesField.newSlowRangeQuery("ss", lo?.let { BytesRef(it) }, hi?.let { BytesRef(it) }, li, hiI)),
                        ours(SortedDocValuesRangeQuery("ss", lo, hi, li, hiI)), "sorted set $lo..$hi",
                    )
                }
                // Pagination by score.
                val lq = LBoolean.Builder().add(lt("red"), LClause.Occur.SHOULD).add(lt("big"), LClause.Occur.SHOULD).build()
                val kq = BooleanQuery(listOf(BooleanClause(TermQuery("body", "red"), Occur.Should), BooleanClause(TermQuery("body", "big"), Occur.Should)))
                var lPage = ls.search(lq, 7)
                var kPage = ks.search(kq, 7)
                repeat(6) {
                    assertEquals(lPage.scoreDocs.map { it.doc to it.score }, kPage.scoreDocs.map { it.docId to it.score.toFloat() })
                    assertEquals(lPage.totalHits.value(), kPage.totalHits.toLong())
                    if (lPage.scoreDocs.isEmpty()) return@repeat
                    val la = lPage.scoreDocs.last()
                    val ka = kPage.scoreDocs.last()
                    lPage = ls.searchAfter(la, lq, 7)
                    kPage = ks.searchAfter(ka, kq, 7)
                }
                // Pagination by field sort.
                val lSort = LSort(LSortField("n", LSortField.Type.LONG, true))
                val kSort = com.oddlyclever.kucene.Sort(listOf(SortField.Numeric("n", reverse = true)))
                var lf: org.apache.lucene.search.TopDocs = ls.search(LTerm(Term("body", "green")), 5, lSort)
                var kf = ks.search(TermQuery("body", "green"), 5, kSort)
                repeat(8) {
                    assertEquals(lf.scoreDocs.map { it.doc }, kf.scoreDocs.map { it.docId }, "sorted page")
                    if (lf.scoreDocs.isEmpty()) return@repeat
                    lf = ls.searchAfter(lf.scoreDocs.last() as FieldDoc, LTerm(Term("body", "green")), 5, lSort)
                    kf = ks.searchAfter(kf.scoreDocs.last(), TermQuery("body", "green"), 5, kSort)
                }
            }
        }
    }

    private data class Quad(val lo: String?, val hi: String?, val li: Boolean, val hiI: Boolean)
}
