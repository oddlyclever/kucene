package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MultiTermRewrite
import com.oddlyclever.kucene.MultiTermScoringQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.MultiTermQuery
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.PrefixQuery as LPrefix
import org.apache.lucene.search.RegexpQuery as LRegexp
import org.apache.lucene.search.TermRangeQuery as LTermRange
import org.apache.lucene.search.WildcardQuery as LWildcard
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneMultiTermRewriteParityTest {
    @Test
    fun scoringRewritesMatchLucene() {
        val random = Random(104)
        val words = listOf("car", "cart", "carton", "cat", "catalog", "cab", "dog", "dot", "door", "dorm", "zebra")
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(60)).use { w ->
            for (i in 0 until 250) w.addDocument(Document().apply {
                add(TextField("body", List(1 + random.nextInt(10)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val rewrites = listOf<Pair<MultiTermRewrite, MultiTermQuery.RewriteMethod>>(
            MultiTermRewrite.ScoringBoolean to MultiTermQuery.SCORING_BOOLEAN_REWRITE,
            MultiTermRewrite.TopTermsScoringBoolean(2) to MultiTermQuery.TopTermsScoringBooleanQueryRewrite(2),
            MultiTermRewrite.TopTermsBlendedFreqScoring(3) to MultiTermQuery.TopTermsBlendedFreqScoringRewrite(3),
            MultiTermRewrite.TopTermsBlendedFreqScoring(50) to MultiTermQuery.TopTermsBlendedFreqScoringRewrite(50),
            MultiTermRewrite.TopTermsBoostOnlyBoolean(2) to MultiTermQuery.TopTermsBoostOnlyBooleanQueryRewrite(2),
            MultiTermRewrite.TopTermsBoostOnlyBoolean(50) to MultiTermQuery.TopTermsBoostOnlyBooleanQueryRewrite(50),
        )
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                for ((kr, lrw) in rewrites) {
                    val cases = listOf<Triple<String, Query, org.apache.lucene.search.Query>>(
                        Triple("prefix", PrefixQuery("body", "ca"), LPrefix(Term("body", "ca"), lrw)),
                        Triple("wildcard", WildcardQuery("body", "do?"), LWildcard(Term("body", "do?"), org.apache.lucene.util.automaton.Operations.DEFAULT_DETERMINIZE_WORK_LIMIT, lrw)),
                        Triple("regexp", RegexpQuery("body", "d.*r.*"), LRegexp(Term("body", "d.*r.*"), org.apache.lucene.util.automaton.RegExp.ALL, 0, LRegexp.DEFAULT_PROVIDER, org.apache.lucene.util.automaton.Operations.DEFAULT_DETERMINIZE_WORK_LIMIT, lrw, false)),
                        Triple("range", TermRangeQuery("body", "cat", "dot", true, false), LTermRange("body", org.apache.lucene.util.BytesRef("cat"), org.apache.lucene.util.BytesRef("dot"), true, false, lrw)),
                    )
                    for ((name, kq, lq) in cases) {
                        val expected = ls.search(lq, 1000).scoreDocs.associate { it.doc to it.score }
                        val q = MultiTermScoringQuery(kq, kr)
                        val got = ks.search(q, 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                        assertTrue(expected.isNotEmpty(), "$name $kr")
                        assertEquals(expected, got, "$name $kr")
                        val doc = expected.keys.first()
                        assertEquals(expected.getValue(doc), ks.explain(q, doc).value.toFloat(), "explain $name $kr")
                    }
                }
            }
        }
    }
}
