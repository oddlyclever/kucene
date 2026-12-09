package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.IntervalQuery
import com.oddlyclever.kucene.IntervalScoreFunction
import com.oddlyclever.kucene.Intervals
import com.oddlyclever.kucene.IntervalsSource
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.intervals.IntervalQuery as LuceneIntervalQuery
import org.apache.lucene.queries.intervals.Intervals as L
import org.apache.lucene.queries.intervals.IntervalsSource as LuceneSource
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneIntervalsParityTest {
    private val words = listOf("a", "b", "c", "d", "e", "apple", "apply", "ample", "big", "bag")

    private fun cases(): List<Pair<String, Pair<IntervalsSource, LuceneSource>>> {
        val k = Intervals
        fun t(s: String) = k.term(s) to L.term(s)
        val (a, la) = t("a")
        val (b, lb) = t("b")
        val (c, lc) = t("c")
        val (d, ld) = t("d")
        val (e, le) = t("e")
        return listOf(
            "term" to (a to la),
            "phrase" to (k.phrase("a", "b") to L.phrase("a", "b")),
            "phrase3" to (k.phrase("a", "b", "a") to L.phrase("a", "b", "a")),
            "phraseOfOr" to (k.phrase(k.or(a, c), b) to L.phrase(L.or(la, lc), lb)),
            "or" to (k.or(a, b, c) to L.or(la, lb, lc)),
            "orNoRewrite" to (k.or(false, listOf(k.phrase("a", "b"), c)) to L.or(false, L.phrase("a", "b"), lc)),
            "ordered" to (k.ordered(a, b) to L.ordered(la, lb)),
            "ordered3" to (k.ordered(a, b, c) to L.ordered(la, lb, lc)),
            "orderedRepeat" to (k.ordered(a, a, b) to L.ordered(la, la, lb)),
            "orderedOfOr" to (k.ordered(k.or(a, k.phrase("c", "d")), b) to L.ordered(L.or(la, L.phrase("c", "d")), lb)),
            "unordered" to (k.unordered(a, b) to L.unordered(la, lb)),
            "unordered3" to (k.unordered(a, b, c) to L.unordered(la, lb, lc)),
            "unorderedRepeat" to (k.unordered(a, b, a) to L.unordered(la, lb, la)),
            "unorderedNoOverlaps" to (k.unorderedNoOverlaps(k.phrase("a", "b"), k.or(b, c)) to L.unorderedNoOverlaps(L.phrase("a", "b"), L.or(lb, lc))),
            "maxgaps" to (k.maxgaps(2, k.ordered(a, b)) to L.maxgaps(2, L.ordered(la, lb))),
            "maxgaps0" to (k.maxgaps(0, k.unordered(a, b, c)) to L.maxgaps(0, L.unordered(la, lb, lc))),
            "maxgapsRepeat" to (k.maxgaps(1, k.ordered(a, a)) to L.maxgaps(1, L.ordered(la, la))),
            "maxwidth" to (k.maxwidth(4, k.unordered(a, d)) to L.maxwidth(4, L.unordered(la, ld))),
            "extend" to (k.extend(a, 2, 1) to L.extend(la, 2, 1)),
            "containing" to (k.containing(k.ordered(a, b), c) to L.containing(L.ordered(la, lb), lc)),
            "containedBy" to (k.containedBy(c, k.ordered(a, b)) to L.containedBy(lc, L.ordered(la, lb))),
            "notContaining" to (k.notContaining(k.ordered(a, b), c) to L.notContaining(L.ordered(la, lb), lc)),
            "notContainedBy" to (k.notContainedBy(c, k.ordered(a, b)) to L.notContainedBy(lc, L.ordered(la, lb))),
            "overlapping" to (k.overlapping(k.ordered(a, b), k.ordered(c, d)) to L.overlapping(L.ordered(la, lb), L.ordered(lc, ld))),
            "nonOverlapping" to (k.nonOverlapping(k.ordered(a, b), k.ordered(c, d)) to L.nonOverlapping(L.ordered(la, lb), L.ordered(lc, ld))),
            "within" to (k.within(e, 2, a) to L.within(le, 2, la)),
            "notWithin" to (k.notWithin(e, 1, a) to L.notWithin(le, 1, la)),
            "before" to (k.before(a, b) to L.before(la, lb)),
            "after" to (k.after(a, b) to L.after(la, lb)),
            "atLeast" to (k.atLeast(2, a, b, c) to L.atLeast(2, la, lb, lc)),
            "atLeast3of4" to (k.atLeast(3, a, b, c, d) to L.atLeast(3, la, lb, lc, ld)),
            "prefix" to (k.prefix("app") to L.prefix(BytesRef("app"))),
            "wildcard" to (k.wildcard("b?g") to L.wildcard(BytesRef("b?g"))),
            "fuzzy" to (k.fuzzyTerm("apple", 1) to L.fuzzyTerm("apple", 1)),
            "orderedPrefix" to (k.ordered(k.prefix("ap"), k.wildcard("b*")) to L.ordered(L.prefix(BytesRef("ap")), L.wildcard(BytesRef("b*")))),
            "nested" to (k.maxgaps(3, k.unordered(k.or(a, k.phrase("b", "c")), k.notContaining(k.ordered(d, e), a))) to
                L.maxgaps(3, L.unordered(L.or(la, L.phrase("b", "c")), L.notContaining(L.ordered(ld, le), la)))),
            "containingOr" to (k.containing(k.or(k.ordered(a, c), k.ordered(b, d)), e) to L.containing(L.or(L.ordered(la, lc), L.ordered(lb, ld)), le)),
        )
    }

    @Test
    fun matchesAndScoresMatchLucene() {
        val random = Random(56)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(80)).use { w ->
            for (i in 0 until 400) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.NO))
                add(TextField("body", List(3 + random.nextInt(14)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
            })
            w.deleteDocuments(Term("id", "9"))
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
                for ((name, pair) in cases()) {
                    val (ours, theirs) = pair
                    for ((fn, lq) in listOf(
                        IntervalScoreFunction.Saturation(1f) to LuceneIntervalQuery("body", theirs),
                        IntervalScoreFunction.Saturation(2.5f) to LuceneIntervalQuery("body", theirs, 2.5f),
                        IntervalScoreFunction.Sigmoid(1.5f, 0.7f) to LuceneIntervalQuery("body", theirs, 1.5f, 0.7f),
                    )) {
                        val expected = ls.search(lq, 1000).scoreDocs.associate { it.doc to it.score }
                        val got = ks.search(IntervalQuery("body", ours, fn), 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                        if (name != "notWithin" && name != "notContainedBy") assertTrue(expected.isNotEmpty(), "$name matched nothing")
                        assertEquals(expected.keys, got.keys, "$name documents")
                        assertEquals(expected, got, "$name scores with $fn")
                    }
                }
            }
        }
    }

    /** Tokens of a space-separated `term|payload` string, each payload one byte. */
    private class PayloadStream(text: String) : TokenStream() {
        private val tokens = text.split(" ").map { it.substringBefore('|') to it.substringAfter('|').toInt().toByte() }
        private var i = 0
        private val term = addAttribute(CharTermAttribute::class.java)
        private val payload = addAttribute(PayloadAttribute::class.java)

        override fun incrementToken(): Boolean {
            if (i >= tokens.size) return false
            clearAttributes()
            term.setEmpty().append(tokens[i].first)
            payload.payload = BytesRef(byteArrayOf(tokens[i].second))
            i++
            return true
        }

        override fun reset() {
            super.reset()
            i = 0
        }
    }

    @Test
    fun remainingSourcesMatchLucene() {
        val random = Random(59)
        val lucene = ByteBuffersDirectory()
        val payloadType = FieldType(TextField.TYPE_NOT_STORED).apply { freeze() }
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(70)).use { w ->
            for (i in 0 until 300) w.addDocument(Document().apply {
                add(TextField("body", List(3 + random.nextInt(12)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                add(TextField("title", List(2 + random.nextInt(5)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                add(Field("pay", PayloadStream(List(2 + random.nextInt(8)) { "${words[random.nextInt(5)]}|${random.nextInt(4)}" }.joinToString(" ")), payloadType))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val k = Intervals
        val cases = listOf(
            Triple("regexp", "body", k.regexp("ap+l[ey]") to L.regexp(BytesRef("ap+l[ey]"))),
            Triple("range", "body", k.range("apple", "big", true, false) to L.range(BytesRef("apple"), BytesRef("big"), true, false)),
            Triple("rangeOpen", "body", k.range(null, "b", false, true) to L.range(null, BytesRef("b"), false, true)),
            Triple("fixField", "body", k.ordered(k.term("a"), k.fixField("title", k.term("b"))) to L.ordered(L.term("a"), L.fixField("title", L.term("b")))),
            Triple("payload", "pay", k.term("a") { it != null && it[0] >= 2 } to L.term("a") { it != null && it.bytes[it.offset] >= 2 }),
            Triple("payloadOrdered", "pay", k.ordered(k.term("b") { it?.get(0) == 1.toByte() }, k.term("c")) to
                L.ordered(L.term("b") { it?.let { p -> p.bytes[p.offset] == 1.toByte() } == true }, L.term("c"))),
            Triple("analyzedPhrase", "body", k.analyzedText("A big Bag", com.oddlyclever.kucene.StandardAnalyzer, "body", 0, true) to L.analyzedText("A big Bag", StandardAnalyzer(), "body", 0, true)),
            Triple("analyzedGaps", "body", k.analyzedText("apple c", com.oddlyclever.kucene.StandardAnalyzer, "body", 2, false) to L.analyzedText("apple c", StandardAnalyzer(), "body", 2, false)),
            Triple("analyzedOrdered", "body", k.analyzedText("d e a", com.oddlyclever.kucene.StandardAnalyzer, "body", -1, true) to L.analyzedText("d e a", StandardAnalyzer(), "body", -1, true)),
            Triple("analyzedOne", "body", k.analyzedText("Ample", com.oddlyclever.kucene.StandardAnalyzer, "body", 0, true) to L.analyzedText("Ample", StandardAnalyzer(), "body", 0, true)),
        )
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                for ((name, field, pair) in cases) {
                    val (ours, theirs) = pair
                    val expected = ls.search(LuceneIntervalQuery(field, theirs), 1000).scoreDocs.associate { it.doc to it.score }
                    val got = ks.search(IntervalQuery(field, ours), 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                    assertTrue(expected.isNotEmpty(), "$name matched nothing")
                    assertEquals(expected, got, name)
                }
            }
        }
    }
}
