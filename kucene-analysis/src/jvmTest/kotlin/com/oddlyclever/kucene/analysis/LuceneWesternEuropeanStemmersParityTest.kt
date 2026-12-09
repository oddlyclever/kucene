package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.de.GermanMinimalStemFilter as LuceneGermanMinimalStemFilter
import org.apache.lucene.analysis.de.GermanStemFilter as LuceneGermanStemFilter
import org.apache.lucene.analysis.es.SpanishMinimalStemFilter as LuceneSpanishMinimalStemFilter
import org.apache.lucene.analysis.es.SpanishPluralStemFilter as LuceneSpanishPluralStemFilter
import org.apache.lucene.analysis.fr.FrenchMinimalStemFilter as LuceneFrenchMinimalStemFilter
import org.apache.lucene.analysis.no.NorwegianLightStemFilter as LuceneNorwegianLightStemFilter
import org.apache.lucene.analysis.no.NorwegianMinimalStemFilter as LuceneNorwegianMinimalStemFilter
import org.apache.lucene.analysis.sv.SwedishLightStemFilter as LuceneSwedishLightStemFilter
import org.apache.lucene.analysis.sv.SwedishMinimalStemFilter as LuceneSwedishMinimalStemFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneWesternEuropeanStemmersParityTest {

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

    private fun assertStemParity(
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
    fun germanFrenchAndSpanishStemmersMatchLucene106() {
        val deWords = "haus häuser hauses häusern kind kinder kindern straße straßen groß große größer blumen bäume matrizen arbeiterinnen schüler geglaubt gegeben fischer 123abc a-b"
        assertStemParity("GermanMinimalStemFilter", deWords.lowercase(), GermanMinimalStemFilter()) {
            LuceneGermanMinimalStemFilter(it)
        }
        assertStemParity("GermanStemFilter", deWords, GermanStemFilter()) {
            LuceneGermanStemFilter(it)
        }

        val frWords = "chat chats chevaux cheval journal journaux pommes pomme regarderont mangés préférée abbé café table tables petit petites belles eau eaux"
        assertStemParity("FrenchMinimalStemFilter", frWords, FrenchMinimalStemFilter()) {
            LuceneFrenchMinimalStemFilter(it)
        }

        val esWords = "casa casas perro perros vez veces meses árbol árboles crisis lunes país países clubes relojes leyes jabalíes jerséis brandis maniquíes parques 123"
        assertStemParity("SpanishMinimalStemFilter", esWords, SpanishMinimalStemFilter()) {
            LuceneSpanishMinimalStemFilter(it)
        }
        assertStemParity("SpanishPluralStemFilter", esWords, SpanishPluralStemFilter()) {
            LuceneSpanishPluralStemFilter(it)
        }
    }

    @Test
    fun swedishAndNorwegianStemmersMatchLucene106() {
        val svWords = "bil bilar bilarna bilens flicka flickor flickorna flickornas nyhet nyheter nyheten skönhet skönheter bok böcker hus huset husen husens arbetande kände"
        assertStemParity("SwedishLightStemFilter", svWords, SwedishLightStemFilter()) {
            LuceneSwedishLightStemFilter(it)
        }
        assertStemParity("SwedishMinimalStemFilter", svWords, SwedishMinimalStemFilter()) {
            LuceneSwedishMinimalStemFilter(it)
        }

        val noWords = "bil biler bilene bilens gut gutar gutane hus huset husene husenes hemmelighet hemmeligheter hemmeligheten hemmelegheita tryggleik tryggleiken sovende sovande finere finare fineste finaste"
        val both = NorwegianLightStemFilter.BOKMAAL or NorwegianLightStemFilter.NYNORSK

        assertStemParity("NorwegianLight(BOKMAAL)", noWords, NorwegianLightStemFilter(NorwegianLightStemFilter.BOKMAAL)) {
            LuceneNorwegianLightStemFilter(it, 1)
        }
        assertStemParity("NorwegianLight(NYNORSK)", noWords, NorwegianLightStemFilter(NorwegianLightStemFilter.NYNORSK)) {
            LuceneNorwegianLightStemFilter(it, 2)
        }
        assertStemParity("NorwegianLight(BOTH)", noWords, NorwegianLightStemFilter(both)) {
            LuceneNorwegianLightStemFilter(it, 3)
        }

        assertStemParity("NorwegianMinimal(BOKMAAL)", noWords, NorwegianMinimalStemFilter(NorwegianMinimalStemFilter.BOKMAAL)) {
            LuceneNorwegianMinimalStemFilter(it, 1)
        }
        assertStemParity("NorwegianMinimal(NYNORSK)", noWords, NorwegianMinimalStemFilter(NorwegianMinimalStemFilter.NYNORSK)) {
            LuceneNorwegianMinimalStemFilter(it, 2)
        }
        assertStemParity("NorwegianMinimal(BOTH)", noWords, NorwegianMinimalStemFilter(both)) {
            LuceneNorwegianMinimalStemFilter(it, 3)
        }
    }
}
