package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.fi.FinnishLightStemFilter as LuceneFinnishLightStemFilter
import org.apache.lucene.analysis.hu.HungarianLightStemFilter as LuceneHungarianLightStemFilter
import org.apache.lucene.analysis.pt.PortugueseMinimalStemFilter as LucenePortugueseMinimalStemFilter
import org.apache.lucene.analysis.pt.PortugueseStemFilter as LucenePortugueseStemFilter
import org.apache.lucene.analysis.ru.RussianLightStemFilter as LuceneRussianLightStemFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneEasternAndPortugueseStemmersParityTest {

    private fun drainTerms(ts: TokenStream): List<String> {
        val termAtt = ts.addAttribute(CharTermAttribute::class.java)
        val out = ArrayList<String>()
        ts.reset()
        while (ts.incrementToken()) {
            out.add(termAtt.toString())
        }
        ts.end()
        ts.close()
        return out
    }

    private fun assertParity(
        label: String,
        sample: String,
        kFilter: TokenFilter,
        lFilterFactory: (TokenStream) -> TokenStream,
    ) {
        val lSrc = LuceneWhitespaceTokenizer().apply { setReader(StringReader(sample)) }
        val expected = drainTerms(lFilterFactory(lSrc))
        val actual = kFilter.filter(WhitespaceAnalyzer.tokenize("f", sample)).map { it.term }
        assertEquals(expected, actual, "Mismatch for $label")
    }

    @Test
    fun finnishHungarianRussianAndPortugueseStemmersMatchLucene106() {
        val fiWords = "kirjasto kirjastossa kirjastosta talo talolle talossa kaupunki kaupungin koti kodissa opettaja opettajien suomalainen suomalaisen ystävällinen ystävällisyys talot kappale leipä leivän"
        assertParity("FinnishLightStemFilter", fiWords, FinnishLightStemFilter()) {
            LuceneFinnishLightStemFilter(it)
        }

        val huWords = "ház házak házakban könyv könyveink könyveket asztal asztalon barát barátok barátokkal ember embereknek szép szépen gyönyörű város városba"
        assertParity("HungarianLightStemFilter", huWords, HungarianLightStemFilter()) {
            LuceneHungarianLightStemFilter(it)
        }

        val ruWords = "компьютер компьютерами книге книгах город городам дерево деревья дом домами синий синего новый новому утренний государственный история"
        assertParity("RussianLightStemFilter", ruWords, RussianLightStemFilter()) {
            LuceneRussianLightStemFilter(it)
        }

        val ptWords = "bom bons balão balões capitão capitães mãe mães normal normais país países lápis pois felizmente experimente professora vila vilã amável amáveis beberíamos partirão cantaríamos cantávamos meninas meninos gangue agrafam"
        assertParity("PortugueseMinimalStemFilter", ptWords, PortugueseMinimalStemFilter()) {
            LucenePortugueseMinimalStemFilter(it)
        }
        assertParity("PortugueseStemFilter", ptWords, PortugueseStemFilter()) {
            LucenePortugueseStemFilter(it)
        }
    }
}
