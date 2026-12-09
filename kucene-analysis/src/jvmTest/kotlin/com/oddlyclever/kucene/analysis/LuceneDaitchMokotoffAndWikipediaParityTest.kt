package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.phonetic.DaitchMokotoffSoundexFilter as LuceneDaitchMokotoffSoundexFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.FlagsAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.TypeAttribute
import org.apache.lucene.analysis.wikipedia.WikipediaTokenizer as LuceneWikipediaTokenizer
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneDaitchMokotoffAndWikipediaParityTest {

    private data class TokenTuple(
        val term: String,
        val position: Int,
        val startOffset: Int,
        val endOffset: Int,
        val type: String,
        val flags: Int,
    )

    private fun drainStream(stream: TokenStream): List<TokenTuple> {
        val termAtt = stream.addAttribute(CharTermAttribute::class.java)
        val posAtt = stream.addAttribute(PositionIncrementAttribute::class.java)
        val offsetAtt = stream.addAttribute(OffsetAttribute::class.java)
        val typeAtt = stream.addAttribute(TypeAttribute::class.java)
        val flagsAtt = stream.addAttribute(FlagsAttribute::class.java)
        val out = ArrayList<TokenTuple>()
        stream.reset()
        var pos = -1
        while (stream.incrementToken()) {
            pos += posAtt.positionIncrement
            out.add(
                TokenTuple(
                    term = termAtt.toString(),
                    position = pos,
                    startOffset = offsetAtt.startOffset(),
                    endOffset = offsetAtt.endOffset(),
                    type = typeAtt.type(),
                    flags = flagsAtt.flags,
                ),
            )
        }
        stream.end()
        stream.close()
        return out
    }

    @Test
    fun daitchMokotoffSoundexFilterMatchesLucene106() {
        val sample = "Auerbach Peters Moskowitz Goldman Breslau Czernowitz Schwartz Jankelowicz Müller țes kę 123"
        val inputTokens = WhitespaceAnalyzer.tokenize("f", sample)

        for (inject in listOf(true, false)) {
            val lSrc = LuceneWhitespaceTokenizer().apply { setReader(sample.reader()) }
            val lOut = drainStream(LuceneDaitchMokotoffSoundexFilter(lSrc, inject))
            val kOut = DaitchMokotoffSoundexFilter(inject).filter(inputTokens)
            assertEquals(
                lOut.map { it.term to it.position },
                kOut.map { it.term to it.position },
                "Mismatch for inject=$inject",
            )
        }
    }

    @Test
    fun wikipediaTokenizerModesMatchLucene106() {
        val wikiSample =
            "[[link]] This is a [[Category:foo]] linked [[:Category:bar none]] " +
                "''italics'' and ''more italics'', '''bold''' and '''''five quotes''''' " +
                "[[link|display info]] $3.25 and 3.50 Here's Johnny U.S.A. AT&T user@example.org example.org " +
                "==heading== ===sub head=== followed by text [[Category:h   i   j]] " +
                "''[[Category:ital_cat]]'' " +
                "[http://example.org/test/index.html?g=b&c=d Test Test] " +
                "{{Infobox_test}} {{cite_web|title=abc}} <ref>Citation</ref> " +
                "<sup>martian</sup> <span class=\"glue\">code</span> 日本語"

        val untoks = setOf(LuceneWikipediaTokenizer.CATEGORY, LuceneWikipediaTokenizer.ITALICS)
        val modes = listOf(
            LuceneWikipediaTokenizer.TOKENS_ONLY to emptySet(),
            LuceneWikipediaTokenizer.TOKENS_ONLY to untoks,
            LuceneWikipediaTokenizer.UNTOKENIZED_ONLY to untoks,
            LuceneWikipediaTokenizer.BOTH to untoks,
        )

        for ((mode, types) in modes) {
            val lt = LuceneWikipediaTokenizer(mode, types).apply { setReader(wikiSample.reader()) }
            val expected = drainStream(lt)
            val actual = WikipediaTokenizer(mode, types).tokenizeAttributed("f", wikiSample).map {
                TokenTuple(
                    term = it.token.term,
                    position = it.token.position,
                    startOffset = it.token.startOffset,
                    endOffset = it.token.endOffset,
                    type = it.type,
                    flags = it.flags,
                )
            }
            assertEquals(expected, actual, "Mismatch for mode=$mode types=$types")
        }
    }
}
