package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BlendedRewrite
import com.oddlyclever.kucene.BlendedTermQuery
import com.oddlyclever.kucene.ClassicSimilarity
import com.oddlyclever.kucene.FieldMaskingSpanQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.SpanContainingQuery
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.SpanWithinQuery
import com.oddlyclever.kucene.SynonymQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.spans.FieldMaskingSpanQuery as LMask
import org.apache.lucene.queries.spans.SpanContainingQuery as LContaining
import org.apache.lucene.queries.spans.SpanNearQuery as LNear
import org.apache.lucene.queries.spans.SpanOrQuery as LOr
import org.apache.lucene.queries.spans.SpanQuery as LSpan
import org.apache.lucene.queries.spans.SpanTermQuery as LSpanTerm
import org.apache.lucene.queries.spans.SpanWithinQuery as LWithin
import org.apache.lucene.search.BlendedTermQuery as LBlended
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.search.SynonymQuery as LSynonym
import org.apache.lucene.search.similarities.ClassicSimilarity as LClassic
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneSynonymAndSpanContainParityTest {
    private val words = listOf("quick", "fast", "rapid", "brown", "fox", "dog", "lazy", "jumps", "over", "red")

    private fun build(): Pair<ByteBuffersDirectory, ByteArrayDirectory> {
        val random = Random(91)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(60)).use { w ->
            for (i in 0 until 250) w.addDocument(Document().apply {
                add(TextField("body", List(2 + random.nextInt(14)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                if (random.nextInt(3) != 0) add(TextField("title", List(1 + random.nextInt(6)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return lucene to dir
    }

    private fun st(f: String, t: String) = SpanTermQuery(f, t)

    private fun lst(f: String, t: String) = LSpanTerm(Term(f, t))

    private fun check(cases: List<Triple<String, Query, LQuery>>, classic: Boolean = false) {
        val (lucene, dir) = build()
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr).also { if (classic) it.similarity = LClassic() }
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = if (classic) IndexSearcher(reader, similarity = ClassicSimilarity()) else IndexSearcher(reader)
                for ((name, kq, lq) in cases) {
                    val expected = ls.search(lq, 1000).scoreDocs.associate { it.doc to it.score }
                    val got = ks.search(kq, 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                    assertTrue(expected.isNotEmpty(), name)
                    assertEquals(expected, got, name)
                    val doc = expected.keys.first()
                    assertEquals(expected.getValue(doc), ks.explain(kq, doc).value.toFloat(), "explain $name")
                }
            }
        }
    }

    @Test
    fun synonymAndBlendedMatchLucene() {
        fun syn(vararg t: Pair<String, Float>) = Triple(
            "syn ${t.toList()}",
            SynonymQuery("body", t.toMap()),
            LSynonym.Builder("body").apply { for ((term, b) in t) addTerm(Term("body", term), b) }.build() as LQuery,
        )
        fun blended(rewrite: BlendedRewrite, vararg t: Triple<String, String, Float>) = Triple(
            "blended $rewrite ${t.toList()}",
            BlendedTermQuery(t.map { (f, term, b) -> TermQuery(f, term) to b }, rewrite),
            LBlended.Builder().apply {
                setRewriteMethod(if (rewrite is BlendedRewrite.DisjunctionMax) LBlended.DisjunctionMaxRewrite(rewrite.tieBreakerMultiplier) else LBlended.BOOLEAN_REWRITE)
                for ((f, term, b) in t) add(Term(f, term), b)
            }.build() as LQuery,
        )
        val cases = listOf(
            syn("quick" to 1f, "fast" to 1f, "rapid" to 1f),
            syn("quick" to 1f, "fast" to 0.5f),
            syn("fox" to 0.25f),
            syn("dog" to 1f),
            syn("fox" to 0.7f, "dog" to 0.3f, "missing" to 1f),
            blended(BlendedRewrite.DisjunctionMax(), Triple("body", "fox", 1f), Triple("title", "fox", 1f)),
            blended(BlendedRewrite.Boolean, Triple("body", "fox", 1f), Triple("title", "fox", 2f), Triple("title", "dog", 1f)),
            blended(BlendedRewrite.DisjunctionMax(0.3f), Triple("body", "quick", 1f), Triple("title", "lazy", 1f), Triple("title", "nothing", 1f)),
        )
        check(cases)
        check(cases, classic = true)
    }

    @Test
    fun spanContainmentAndMaskingMatchLucene() {
        val near: SpanQuery = SpanNearQuery(listOf(st("body", "quick"), st("body", "fox")), 3, false)
        val lnear = LNear(arrayOf<LSpan>(lst("body", "quick"), lst("body", "fox")), 3, false)
        val orLittle: SpanQuery = SpanOrQuery(listOf(st("body", "brown"), st("body", "red")))
        val lorLittle = LOr(lst("body", "brown"), lst("body", "red"))
        val cases = listOf(
            Triple("containing", SpanContainingQuery(near, orLittle), LContaining(lnear, lorLittle) as LQuery),
            Triple("within", SpanWithinQuery(near, orLittle), LWithin(lnear, lorLittle) as LQuery),
            Triple(
                "containing ordered",
                SpanContainingQuery(SpanNearQuery(listOf(st("body", "lazy"), st("body", "dog")), 4, true), st("body", "over")),
                LContaining(LNear(arrayOf<LSpan>(lst("body", "lazy"), lst("body", "dog")), 4, true), lst("body", "over")),
            ),
            Triple(
                "within near little",
                SpanWithinQuery(SpanNearQuery(listOf(st("body", "jumps"), st("body", "dog")), 6, false), SpanNearQuery(listOf(st("body", "over"), st("body", "lazy")), 1, true)),
                LWithin(LNear(arrayOf<LSpan>(lst("body", "jumps"), lst("body", "dog")), 6, false), LNear(arrayOf<LSpan>(lst("body", "over"), lst("body", "lazy")), 1, true)),
            ),
            Triple("mask alone", FieldMaskingSpanQuery(st("title", "fox"), "body"), LMask(lst("title", "fox"), "body")),
            Triple(
                "mask in near",
                SpanNearQuery(listOf(st("body", "fox"), FieldMaskingSpanQuery(st("title", "dog"), "body")), 2, false),
                LNear(arrayOf<LSpan>(lst("body", "fox"), LMask(lst("title", "dog"), "body")), 2, false),
            ),
            Triple(
                "mask first",
                SpanNearQuery(listOf(FieldMaskingSpanQuery(st("title", "red"), "body"), st("body", "fox")), 3, false),
                LNear(arrayOf<LSpan>(LMask(lst("title", "red"), "body"), lst("body", "fox")), 3, false),
            ),
        )
        check(cases)
        check(cases, classic = true)
    }
}
