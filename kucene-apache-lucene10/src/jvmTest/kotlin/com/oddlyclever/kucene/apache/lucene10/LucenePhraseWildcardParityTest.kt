package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.PhraseWildcardQuery
import com.oddlyclever.kucene.PhraseWildcardTerm
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.sandbox.search.PhraseWildcardQuery as LPhraseWildcard
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.PrefixQuery as LPrefix
import org.apache.lucene.search.WildcardQuery as LWildcard
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LucenePhraseWildcardParityTest {
    private val words = listOf("big", "bad", "bat", "bag", "cat", "car", "cart", "dog", "dot", "red")

    @Test
    fun phraseWildcardMatchesLucene() {
        val random = Random(82)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(40)).use { w ->
            for (i in 0 until 200) w.addDocument(Document().apply {
                add(TextField("body", List(3 + random.nextInt(10)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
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
                for (maxExp in listOf(1, 3, 20)) for (segOpt in listOf(true, false)) for (slop in listOf(0, 2)) {
                    val cases = listOf(
                        listOf<Any>("big", "ca*"),
                        listOf<Any>("ba*", "dog"),
                        listOf<Any>("b?t", "c*", "red"),
                        listOf<Any>("red", "do*", "ba*"),
                    )
                    for (case in cases) {
                        val lb = LPhraseWildcard.Builder("body", maxExp, segOpt).setSlop(slop)
                        val ours = case.map { t ->
                            val s = t as String
                            when {
                                s.endsWith("*") && !s.contains('?') && s.count { it == '*' } == 1 -> {
                                    lb.addMultiTerm(LPrefix(Term("body", s.dropLast(1))))
                                    PhraseWildcardTerm.Multi(PrefixQuery("body", s.dropLast(1)))
                                }
                                s.contains('*') || s.contains('?') -> {
                                    lb.addMultiTerm(LWildcard(Term("body", s)))
                                    PhraseWildcardTerm.Multi(WildcardQuery("body", s))
                                }
                                else -> {
                                    lb.addTerm(Term("body", s))
                                    PhraseWildcardTerm.Single(s)
                                }
                            }
                        }
                        val expected = ls.search(lb.build(), 1000).scoreDocs.associate { it.doc to it.score }
                        val got = ks.search(PhraseWildcardQuery("body", ours, slop, maxExp, segOpt), 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                        if (maxExp == 20) assertTrue(expected.isNotEmpty(), "$case")
                        assertEquals(expected, got, "$case maxExp=$maxExp segOpt=$segOpt slop=$slop")
                    }
                }
            }
        }
    }
}
