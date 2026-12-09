package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.LevenshteinAutomata
import com.oddlyclever.kucene.store.automaton.RegExp
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.index.AutomatonTermsEnum as LuceneAutomatonTermsEnum
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Terms as LuceneTerms
import org.apache.lucene.index.TermsEnum as LuceneTermsEnum
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.automaton.CompiledAutomaton as LuceneCompiledAutomaton
import org.apache.lucene.util.automaton.LevenshteinAutomata as LuceneLevenshteinAutomata
import org.apache.lucene.util.automaton.RegExp as LuceneRegExp
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneFilteredAndAutomatonTermsEnumParityTest {

    private fun wrapLuceneTerms(lTerms: LuceneTerms): Terms = object : Terms() {
        override fun size(): Long = lTerms.size()
        override fun docCount(): Int = lTerms.docCount
        override fun sumTotalTermFreq(): Long = lTerms.sumTotalTermFreq
        override fun iterator(): TermsEnum {
            val lte = lTerms.iterator()
            return object : TermsEnum() {
                override fun next(): String? = lte.next()?.utf8ToString()
                override fun seekCeil(term: String): SeekStatus =
                    when (lte.seekCeil(BytesRef(term))) {
                        LuceneTermsEnum.SeekStatus.FOUND -> SeekStatus.FOUND
                        LuceneTermsEnum.SeekStatus.NOT_FOUND -> SeekStatus.NOT_FOUND
                        LuceneTermsEnum.SeekStatus.END -> SeekStatus.END
                    }
                override fun term(): String = lte.term().utf8ToString()
                override fun docFreq(): Int = lte.docFreq()
                override fun totalTermFreq(): Long = lte.totalTermFreq()
                override fun postings(flags: Int): PostingsEnum =
                    throw UnsupportedOperationException("postings unused")
            }
        }
    }

    private fun drainLucene(te: LuceneTermsEnum): List<String> = buildList {
        while (true) {
            val b = te.next() ?: break
            add(b.utf8ToString())
        }
    }

    private fun drainKucene(te: TermsEnum): List<String> = buildList {
        while (true) {
            add(te.next() ?: break)
        }
    }

    @Test
    fun automatonTermsEnumMatchesLucene106() {
        val dict = listOf(
            "a", "ab", "abz", "ac", "axyyz", "az", "azz", "b", "bar12", "baz",
            "café", "cafe", "cafes", "car", "cat", "cats", "dog",
            "foo", "foo0", "foo42", "foobar", "zz",
            "日本", "日本語", "東京", "🚀",
        )
        ByteBuffersDirectory().use { dir ->
            IndexWriter(dir, IndexWriterConfig(StandardAnalyzer())).use { w ->
                for (t in dict) {
                    w.addDocument(Document().apply { add(StringField("t", t, Field.Store.NO)) })
                }
            }
            DirectoryReader.open(dir).use { reader ->
                val lTerms = reader.leaves().single().reader().terms("t")!!
                val kTerms = wrapLuceneTerms(lTerms)

                val patterns = listOf(
                    "a.*z",
                    "cat|car|dog",
                    "(foo|bar)[0-9]+",
                    "[a-c].*",
                    "caf.*",
                    "日本.*",
                    "doesnotmatch",
                    ".*",
                    "cats",
                )
                for (p in patterns) {
                    val lCa = LuceneCompiledAutomaton(LuceneRegExp(p).toAutomaton())
                    val kCa = CompiledAutomaton(RegExp(p).toAutomaton())
                    assertEquals(
                        drainLucene(lCa.getTermsEnum(lTerms)),
                        drainKucene(kCa.getTermsEnum(kTerms)),
                        "pattern=$p",
                    )
                    if (lCa.type == LuceneCompiledAutomaton.AUTOMATON_TYPE.NORMAL) {
                        assertEquals(
                            drainLucene(LuceneAutomatonTermsEnum(lTerms.iterator(), lCa)),
                            drainKucene(AutomatonTermsEnum(kTerms.iterator(), kCa)),
                            "direct pattern=$p",
                        )
                    }
                }

                val lLev = LuceneCompiledAutomaton(LuceneLevenshteinAutomata("cat", true).toAutomaton(1), true, true)
                val kLev = CompiledAutomaton(LevenshteinAutomata("cat", true).toAutomaton(1)!!, finite = true, simplify = true)
                assertEquals(drainLucene(lLev.getTermsEnum(lTerms)), drainKucene(kLev.getTermsEnum(kTerms)))
            }
        }
    }
}
