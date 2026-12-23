package com.oddlyclever.kucene.analysis.icu

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.CharFilter as LuceneCharFilter
import org.apache.lucene.analysis.core.KeywordTokenizer
import org.apache.lucene.analysis.icu.ICUFoldingFilter as LuceneICUFoldingFilter
import org.apache.lucene.analysis.icu.ICUFoldingFilterFactory as LuceneICUFoldingFilterFactory
import org.apache.lucene.analysis.icu.ICUNormalizer2CharFilterFactory as LuceneICUNormalizer2CharFilterFactory
import org.apache.lucene.analysis.icu.ICUNormalizer2FilterFactory as LuceneICUNormalizer2FilterFactory
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import java.io.StringReader
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Lucene 10.6's ICU normalization filters against Kucene's: token filters through their factories with every `form`,
 * `mode` and a `filter`, and the char filter's output and every corrected offset over random text with combining
 * sequences, ligatures, deletions and supplementary characters, cut at Lucene's 128-char buffer.
 */
class LuceneICUNormalizerFiltersParityTest {
    private val samples = listOf(
        "Ångström", "ﬁﬂ", "ＡＢＣ①②", "ȩ́", "각", "İstanbul ǅ", "x­y​z", "𝐀𝐁 ½",
        "ẞtraße", "ᾀᾁ ΐ", "Ⅻ ㎒", "ạ̈́", "𝐀́", "",
    )

    private fun luceneTerm(factory: org.apache.lucene.analysis.TokenFilterFactory, text: String): String {
        val tokenizer = KeywordTokenizer()
        tokenizer.setReader(StringReader(text))
        factory.create(tokenizer).use { ts ->
            val term = ts.addAttribute(CharTermAttribute::class.java)
            ts.reset()
            ts.incrementToken()
            val out = term.toString()
            ts.end()
            return out
        }
    }

    private fun kuceneTerm(factory: com.oddlyclever.kucene.analysis.TokenFilterFactory, text: String): String =
        factory.create().filter(listOf(Token(text, 0, 0, text.length))).single().term

    @Test
    fun tokenFiltersMatchLucene() {
        val configs = listOf(
            emptyMap(),
            mapOf("form" to "nfc"), mapOf("form" to "nfkc"), mapOf("form" to "nfkc_cf", "mode" to "decompose"),
            mapOf("form" to "nfc", "mode" to "decompose"), mapOf("form" to "nfkc_scf"), mapOf("filter" to "[^İ]"),
        )
        for (args in configs) {
            val lucene = LuceneICUNormalizer2FilterFactory(HashMap(args))
            val kucene = ICUNormalizer2FilterFactory(args)
            for (text in samples) assertEquals(luceneTerm(lucene, text), kuceneTerm(kucene, text), "icuNormalizer2 $args of $text")
        }
        for (args in listOf(emptyMap(), mapOf("filter" to "[^åäöÅÄÖ]"))) {
            val lucene = LuceneICUFoldingFilterFactory(HashMap(args))
            val kucene = ICUFoldingFilterFactory(args)
            for (text in samples + listOf("Räksmörgås", "ÅSA")) assertEquals(luceneTerm(lucene, text), kuceneTerm(kucene, text), "icuFolding $args of $text")
        }
        for (text in samples) {
            val tokenizer = KeywordTokenizer().apply { setReader(StringReader(text)) }
            val expected = LuceneICUFoldingFilter(tokenizer).use { ts ->
                val term = ts.addAttribute(CharTermAttribute::class.java)
                ts.reset()
                ts.incrementToken()
                term.toString().also { ts.end() }
            }
            assertEquals(expected, ICUFoldingFilter().filter(listOf(Token(text, 0, 0, text.length))).single().term)
        }
    }

    private fun randomText(random: Random, length: Int): String {
        val pool = listOf(
            "a", "b", "é", "́", "̧", "̈", "ﬁ", "Ａ", "①", "­", "​", "ǅ", "İ", "ß", "ẞ", "가", "ᄀ",
            "ᅡ", "ᆨ", "𝐀", "𝐀", "ᾀ", "Ⅻ", "㎒", " ", "x", "ཱི", "̈́", "ゔ", "゙", "Å", "Å",
        )
        val sb = StringBuilder()
        while (sb.length < length) sb.append(pool[random.nextInt(pool.size)])
        return sb.toString()
    }

    @Test
    fun charFilterOutputAndOffsetsMatchLucene() {
        val random = Random(25)
        val configs = listOf(emptyMap(), mapOf("form" to "nfc"), mapOf("form" to "nfkc", "mode" to "decompose"), mapOf("filter" to "[^ß]"))
        for (args in configs) {
            val lucene = LuceneICUNormalizer2CharFilterFactory(HashMap(args))
            val kucene = ICUNormalizer2CharFilterFactory(args)
            repeat(400) { round ->
                val text = randomText(random, if (round % 4 == 0) 300 + random.nextInt(400) else random.nextInt(60))
                val reader = lucene.create(StringReader(text)) as LuceneCharFilter
                val expected = reader.readText()
                val filtered = kucene.create().filter(text)
                assertEquals(expected, filtered.text, "char filter $args output of ${text.take(40)}")
                for (off in 0..expected.length) {
                    assertEquals(reader.correctOffset(off), filtered.correctOffset(off), "char filter $args offset $off of ${text.take(40)}")
                }
            }
        }
    }

    private fun java.io.Reader.readText(): String {
        val sb = StringBuilder()
        val buf = CharArray(37)
        while (true) {
            val n = read(buf, 0, buf.size)
            if (n < 0) break
            sb.append(buf, 0, n)
        }
        return sb.toString()
    }
}
