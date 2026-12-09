package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchSpan
import com.oddlyclever.kucene.NamedQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.matches
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.spans.SpanNearQuery as LSpanNear
import org.apache.lucene.queries.spans.SpanQuery as LSpan
import org.apache.lucene.queries.spans.SpanTermQuery as LSpanTerm
import org.apache.lucene.search.BooleanClause as LClause
import org.apache.lucene.search.BooleanQuery as LBoolean
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.NamedMatches
import org.apache.lucene.search.PhraseQuery as LPhrase
import org.apache.lucene.search.PrefixQuery as LPrefix
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.search.ScoreMode
import org.apache.lucene.search.TermQuery as LTerm
import org.apache.lucene.search.WildcardQuery as LWildcard
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneMatchesParityTest {
    private val withOffsets = FieldType(TextField.TYPE_NOT_STORED).apply {
        setIndexOptions(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
        freeze()
    }

    @Test
    fun matchesAgreeWithLucene() {
        val random = Random(106)
        val words = listOf("quick", "brown", "fox", "jumps", "over", "lazy", "dog", "dot")
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(40)).use { w ->
            for (i in 0 until 120) w.addDocument(Document().apply {
                add(Field("body", List(2 + random.nextInt(12)) { words[random.nextInt(words.size)] }.joinToString(" "), withOffsets))
                add(Field("title", List(1 + random.nextInt(4)) { words[random.nextInt(words.size)] }.joinToString(" "), withOffsets))
                add(LongPoint("n", i.toLong()))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val cases = listOf<Triple<String, Query, LQuery>>(
            Triple("term", TermQuery("body", "fox"), LTerm(Term("body", "fox"))),
            Triple("prefix", PrefixQuery("body", "do"), LPrefix(Term("body", "do"))),
            Triple("wildcard", WildcardQuery("title", "*o*"), LWildcard(Term("title", "*o*"))),
            Triple("phrase", PhraseQuery("body", listOf("quick", "brown")), LPhrase("body", "quick", "brown")),
            Triple("sloppy", PhraseQuery("body", listOf("quick", "fox"), slop = 3), LPhrase(3, "body", "quick", "fox")),
            Triple("sloppy3", PhraseQuery("body", listOf("lazy", "dog", "over"), slop = 4), LPhrase(4, "body", "lazy", "dog", "over")),
            Triple("sloppy repeats", PhraseQuery("body", listOf("dog", "fox", "dog"), slop = 5), LPhrase(5, "body", "dog", "fox", "dog")),
            Triple("sloppy same", PhraseQuery("body", listOf("dot", "dot"), slop = 2), LPhrase(2, "body", "dot", "dot")),
            Triple(
                "boolean",
                BooleanQuery(listOf(BooleanClause(TermQuery("body", "lazy"), Occur.Must), BooleanClause(TermQuery("title", "dog"), Occur.Should), BooleanClause(TermQuery("body", "dog"), Occur.Should), BooleanClause(TermQuery("body", "fox"), Occur.MustNot))),
                LBoolean.Builder().add(LTerm(Term("body", "lazy")), LClause.Occur.MUST).add(LTerm(Term("title", "dog")), LClause.Occur.SHOULD)
                    .add(LTerm(Term("body", "dog")), LClause.Occur.SHOULD).add(LTerm(Term("body", "fox")), LClause.Occur.MUST_NOT).build(),
            ),
            Triple(
                "span near",
                SpanNearQuery(listOf(SpanTermQuery("body", "over"), SpanTermQuery("body", "dog")), 3, false),
                LSpanNear(arrayOf<LSpan>(LSpanTerm(Term("body", "over")), LSpanTerm(Term("body", "dog"))), 3, false),
            ),
            Triple("range", LongRangeQuery("n", 10, 20), LongPoint.newRangeQuery("n", 10, 20)),
            Triple(
                "named",
                BooleanQuery(listOf(BooleanClause(NamedQuery("a", TermQuery("body", "fox")), Occur.Should), BooleanClause(NamedQuery("b", TermQuery("title", "fox")), Occur.Should))),
                LBoolean.Builder().add(NamedMatches.wrapQuery("a", LTerm(Term("body", "fox"))), LClause.Occur.SHOULD).add(NamedMatches.wrapQuery("b", LTerm(Term("title", "fox"))), LClause.Occur.SHOULD).build(),
            ),
        )
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                for ((name, kq, lq) in cases) {
                    val weight = ls.createWeight(ls.rewrite(lq), ScoreMode.COMPLETE_NO_SCORES, 1f)
                    var matched = 0
                    for (doc in 0 until lr.maxDoc()) {
                        val leaf = lr.leaves().last { doc >= it.docBase }
                        val lm = weight.matches(leaf, doc - leaf.docBase)
                        val km = ks.matches(kq, doc)
                        assertEquals(lm == null, km == null, "$name doc $doc matched")
                        if (lm == null || km == null) continue
                        matched++
                        for (field in listOf("body", "title")) {
                            val it = lm.getMatches(field)
                            val expected = ArrayList<MatchSpan>()
                            if (it != null) while (it.next()) expected += MatchSpan(it.startPosition(), it.endPosition(), it.startOffset(), it.endOffset())
                            assertEquals(expected, km.getMatches(field).orEmpty(), "$name doc $doc $field")
                        }
                        assertEquals(NamedMatches.findNamedMatches(lm).map { it.name }.sorted(), km.findNamedMatches().map { it.name!! }.sorted(), "$name doc $doc names")
                    }
                    assertTrue(matched > 0, name)
                }
            }
        }
    }
}
