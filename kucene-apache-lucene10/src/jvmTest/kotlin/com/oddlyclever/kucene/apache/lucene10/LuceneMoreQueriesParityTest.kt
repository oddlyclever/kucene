package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.CommonTermsQuery
import com.oddlyclever.kucene.CoveringQuery
import com.oddlyclever.kucene.DoubleMultiRangeQuery
import com.oddlyclever.kucene.DoublePointRange
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LongMultiRangeQuery
import com.oddlyclever.kucene.LongPointRange
import com.oddlyclever.kucene.LongValuesSource
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoublePoint
import org.apache.lucene.document.Field
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.CommonTermsQuery as LCommon
import org.apache.lucene.sandbox.document.DoublePointMultiRangeBuilder
import org.apache.lucene.sandbox.document.LongPointMultiRangeBuilder
import org.apache.lucene.sandbox.search.CoveringQuery as LCovering
import org.apache.lucene.search.BooleanClause.Occur as LOccur
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.LongValuesSource as LLongValues
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.search.TermQuery as LTerm
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneMoreQueriesParityTest {
    // "the" and "a" are common, the rest progressively rarer.
    private val words = listOf("the", "the", "the", "a", "a", "fox", "dog", "quick", "lazy", "jumps", "zebra")

    @Test
    fun commonTermsCoveringAndMultiRangeMatchLucene() {
        val random = Random(70)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(80)).use { w ->
            for (i in 0 until 300) w.addDocument(Document().apply {
                add(TextField("body", List(2 + random.nextInt(10)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                add(LongPoint("n", random.nextLong(0, 1000)))
                add(DoublePoint("d", random.nextDouble(-10.0, 10.0)))
                if (i % 6 != 0) add(NumericDocValuesField("need", random.nextLong(0, 4)))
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
                fun check(name: String, ours: com.oddlyclever.kucene.Query, theirs: LQuery) {
                    val expected = ls.search(theirs, 1000).scoreDocs.associate { it.doc to it.score }
                    val got = ks.search(ours, 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                    assertTrue(expected.isNotEmpty(), "$name matched nothing")
                    assertEquals(expected, got, name)
                }
                val terms = listOf("the", "quick", "fox", "a", "zebra")
                for ((maxFreq, occurs) in listOf(0.3f to (Occur.Should to Occur.Should), 0.3f to (Occur.Must to Occur.Should), 0.3f to (Occur.Should to Occur.Must), 120f to (Occur.Should to Occur.Should), 0.01f to (Occur.Should to Occur.Should))) {
                    for ((lowMsm, highMsm) in listOf(0f to 0f, 2f to 0f, 0.5f to 1f)) {
                        val (high, low) = occurs
                        val lq = LCommon(if (high == Occur.Must) LOccur.MUST else LOccur.SHOULD, if (low == Occur.Must) LOccur.MUST else LOccur.SHOULD, maxFreq).apply {
                            for (t in terms) add(Term("body", t))
                            setLowFreqMinimumNumberShouldMatch(lowMsm)
                            setHighFreqMinimumNumberShouldMatch(highMsm)
                        }
                        val kq = CommonTermsQuery("body", terms, maxFreq, high, low, lowMsm, highMsm)
                        val expected = ls.search(lq, 1000).scoreDocs
                        if (expected.isEmpty()) {
                            assertEquals(0, ks.search(kq, 1000).totalHits, "common $maxFreq $occurs $lowMsm/$highMsm")
                        } else {
                            check("common $maxFreq $occurs $lowMsm/$highMsm", kq, lq)
                        }
                    }
                }
                val subs = listOf("fox", "dog", "quick", "lazy", "jumps")
                for ((ours, theirs) in listOf(LongValuesSource.constant(2) to LLongValues.constant(2), LongValuesSource.fromLongField("need") to LLongValues.fromLongField("need"))) {
                    check("covering $ours", CoveringQuery(subs.map { TermQuery("body", it) }, ours), LCovering(subs.map { LTerm(Term("body", it)) }, theirs))
                }
                val lb = LongPointMultiRangeBuilder("n", 1).apply { add(longArrayOf(10), longArrayOf(50)); add(longArrayOf(40), longArrayOf(90)); add(longArrayOf(700), longArrayOf(710)) }
                check("long multi-range", LongMultiRangeQuery("n", listOf(LongPointRange(10, 50), LongPointRange(40, 90), LongPointRange(700, 710))), lb.build())
                val db = DoublePointMultiRangeBuilder("d", 1).apply { add(doubleArrayOf(-5.0), doubleArrayOf(-4.0)); add(doubleArrayOf(3.5), doubleArrayOf(9.0)) }
                check("double multi-range", DoubleMultiRangeQuery("d", listOf(DoublePointRange(-5.0, -4.0), DoublePointRange(3.5, 9.0))), db.build())
            }
        }
    }
}
