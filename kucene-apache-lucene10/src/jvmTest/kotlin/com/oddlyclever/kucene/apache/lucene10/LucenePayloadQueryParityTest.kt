package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.PayloadFunction
import com.oddlyclever.kucene.PayloadMatchOperation
import com.oddlyclever.kucene.PayloadScoreQuery
import com.oddlyclever.kucene.PayloadType
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanPayloadCheckQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.Analyzer
import org.apache.lucene.analysis.TokenFilter
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.payloads.AveragePayloadFunction
import org.apache.lucene.queries.payloads.MaxPayloadFunction
import org.apache.lucene.queries.payloads.MinPayloadFunction
import org.apache.lucene.queries.payloads.PayloadDecoder as LDecoder
import org.apache.lucene.queries.payloads.PayloadScoreQuery as LPayloadScore
import org.apache.lucene.queries.payloads.SpanPayloadCheckQuery as LPayloadCheck
import org.apache.lucene.queries.payloads.SumPayloadFunction
import org.apache.lucene.queries.spans.SpanNearQuery as LNear
import org.apache.lucene.queries.spans.SpanOrQuery as LOr
import org.apache.lucene.queries.spans.SpanQuery as LSpan
import org.apache.lucene.queries.spans.SpanTermQuery as LSpanTerm
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LucenePayloadQueryParityTest {
    /** Gives each token a 4-byte payload from its term and position, or none for every fifth token. */
    private class PayloadFilter(input: TokenStream) : TokenFilter(input) {
        private val term = addAttribute(CharTermAttribute::class.java)
        private val payload = addAttribute(PayloadAttribute::class.java)
        private var n = 0

        override fun incrementToken(): Boolean {
            if (!input.incrementToken()) return false
            n++
            payload.payload = if (n % 5 == 0) null else {
                val v = (term.toString().hashCode() * 31 + n) and 0x7fffffff
                BytesRef(byteArrayOf((1 + v % 9).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte()))
            }
            return true
        }

        override fun reset() {
            super.reset()
            n = 0
        }
    }

    private val analyzer = object : Analyzer() {
        override fun createComponents(fieldName: String): TokenStreamComponents {
            val tokenizer = StandardTokenizer()
            return TokenStreamComponents(tokenizer, PayloadFilter(tokenizer))
        }
    }

    private val words = listOf("alpha", "beta", "gamma", "delta", "eps", "zeta")

    private fun st(t: String) = SpanTermQuery("body", t)

    private fun lst(t: String) = LSpanTerm(Term("body", t))

    @Test
    fun payloadQueriesMatchLucene() {
        val random = Random(93)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(analyzer).setMaxBufferedDocs(50)).use { w ->
            for (i in 0 until 200) w.addDocument(Document().apply {
                add(TextField("body", List(2 + random.nextInt(12)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val spans = listOf<Pair<SpanQuery, LSpan>>(
            st("alpha") to lst("alpha"),
            SpanNearQuery(listOf(st("alpha"), st("beta")), 2, true) to LNear(arrayOf<LSpan>(lst("alpha"), lst("beta")), 2, true),
            SpanNearQuery(listOf(st("gamma"), st("delta"), st("eps")), 4, false) to LNear(arrayOf<LSpan>(lst("gamma"), lst("delta"), lst("eps")), 4, false),
            SpanOrQuery(listOf(st("zeta"), st("beta"))) to LOr(lst("zeta"), lst("beta")),
        )
        val functions = listOf(
            PayloadFunction.Sum to SumPayloadFunction(),
            PayloadFunction.Average to AveragePayloadFunction(),
            PayloadFunction.Max to MaxPayloadFunction(),
            PayloadFunction.Min to MinPayloadFunction(),
        )
        val cases = ArrayList<Triple<String, Query, LQuery>>()
        for ((k, l) in spans) for ((kf, lf) in functions) for (include in listOf(true, false)) {
            cases.add(Triple("score $k $kf $include", PayloadScoreQuery(k, kf, includeSpanScore = include), LPayloadScore(l, lf, LDecoder.FLOAT_DECODER, include)))
        }
        // Payload checks: the payloads of the first matching spans, and ordering comparisons.
        val threshold = byteArrayOf(5, 0, 0, 0)
        for (op in PayloadMatchOperation.entries.filter { it != PayloadMatchOperation.Eq }) for (type in listOf(PayloadType.Int, PayloadType.Float)) {
            val lop = LPayloadCheck.MatchOperation.valueOf(op.name.uppercase())
            val ltype = LPayloadCheck.PayloadType.valueOf(type.name.uppercase())
            cases.add(
                Triple(
                    "check $op $type",
                    SpanPayloadCheckQuery(st("gamma"), listOf(threshold), type, op),
                    LPayloadCheck(lst("gamma"), listOf(BytesRef(threshold)), ltype, lop),
                ),
            )
        }
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                // Equality checks against payloads actually indexed in the first document matching "alpha beta".
                val pairDoc = ls.search(LNear(arrayOf<LSpan>(lst("alpha"), lst("beta")), 0, true), 1).scoreDocs.first().doc
                val leaf = lr.leaves().first { pairDoc - it.docBase in 0 until it.reader().maxDoc() }
                fun payloadsOf(t: String): List<BytesRef?> {
                    val pe = leaf.reader().postings(Term("body", t), org.apache.lucene.index.PostingsEnum.PAYLOADS.toInt())!!
                    pe.advance(pairDoc - leaf.docBase)
                    return List(pe.freq()) { pe.nextPosition(); pe.payload?.let { BytesRef.deepCopyOf(it) } }
                }
                val a = payloadsOf("alpha")
                val b = payloadsOf("beta")
                for (pa in a.distinct()) for (pb in b.distinct()) {
                    val near = SpanNearQuery(listOf(st("alpha"), st("beta")), 0, true)
                    val lnear = LNear(arrayOf<LSpan>(lst("alpha"), lst("beta")), 0, true)
                    cases.add(
                        Triple(
                            "check eq $pa $pb",
                            SpanPayloadCheckQuery(near, listOf(pa?.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) }, pb?.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) })),
                            LPayloadCheck(lnear, listOf(pa, pb)),
                        ),
                    )
                }
                var nonEmpty = 0
                for ((name, kq, lq) in cases) {
                    val expected = ls.search(lq, 1000).scoreDocs.associate { it.doc to it.score }
                    val got = ks.search(kq, 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                    if (expected.isNotEmpty()) nonEmpty++
                    assertEquals(expected, got, name)
                    expected.keys.firstOrNull()?.let { assertEquals(expected.getValue(it), ks.explain(kq, it).value.toFloat(), "explain $name") }
                }
                assertTrue(nonEmpty > cases.size * 3 / 4, "$nonEmpty of ${cases.size} cases matched")
            }
        }
    }
}
