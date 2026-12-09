package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.core.WhitespaceAnalyzer as LuceneWhitespaceAnalyzer
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.fa.PersianCharFilter as LucenePersianCharFilter
import org.apache.lucene.analysis.no.NorwegianNormalizationFilter as LuceneNorwegianNormalizationFilter
import org.apache.lucene.analysis.synonym.SynonymGraphFilter as LuceneSynonymGraphFilter
import org.apache.lucene.analysis.synonym.WordnetSynonymParser as LuceneWordnetSynonymParser
import org.apache.lucene.analysis.synonym.word2vec.Dl4jModelReader as LuceneDl4jModelReader
import org.apache.lucene.analysis.synonym.word2vec.Word2VecModel as LuceneWord2VecModel
import org.apache.lucene.analysis.synonym.word2vec.Word2VecSynonymFilter as LuceneWord2VecSynonymFilter
import org.apache.lucene.analysis.synonym.word2vec.Word2VecSynonymProvider as LuceneWord2VecSynonymProvider
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.TermAndVector as LuceneTermAndVector
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneWordnetWord2VecAndNormalizationParityTest {
    private data class TokenTuple(
        val term: String,
        val position: Int,
        val positionLength: Int,
        val startOffset: Int,
        val endOffset: Int,
    )

    private fun collectLuceneTokens(stream: TokenStream): List<TokenTuple> {
        val out = ArrayList<TokenTuple>()
        stream.use { ts ->
            val termAtt = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAtt = ts.addAttribute(PositionIncrementAttribute::class.java)
            val posLenAtt = ts.addAttribute(PositionLengthAttribute::class.java)
            val offsetAtt = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var pos = -1
            while (ts.incrementToken()) {
                pos += posIncAtt.positionIncrement
                out.add(
                    TokenTuple(
                        term = termAtt.toString(),
                        position = pos,
                        positionLength = posLenAtt.positionLength,
                        startOffset = offsetAtt.startOffset(),
                        endOffset = offsetAtt.endOffset(),
                    ),
                )
            }
            ts.end()
        }
        return out
    }

    @Test
    fun wordnetSynonymParserMatchesLucene106() {
        val rules = """
            s(100000001,1,'car',n,1,0).
            s(100000001,2,'automobile',n,1,0).
            s(100000001,3,'motor vehicle',n,1,0).
            s(100000002,1,'don''t',n,1,0).
            s(100000002,2,'do not',n,1,0).
        """.trimIndent()

        for (expand in listOf(true, false)) {
            val lParser = LuceneWordnetSynonymParser(true, expand, LuceneWhitespaceAnalyzer())
            lParser.parse(StringReader(rules))
            val lMap = lParser.build()

            val kMap = WordnetSynonymParser(dedup = true, expand = expand, analyzer = WhitespaceAnalyzer).parse(rules)
            val inputs = listOf("a car here", "my automobile works", "don't stop", "do not stop")

            for (text in inputs) {
                val lTok = LuceneWhitespaceTokenizer().apply { setReader(StringReader(text)) }
                val lExpected = collectLuceneTokens(LuceneSynonymGraphFilter(lTok, lMap, false))
                val kActual = SynonymGraphFilter(kMap, ignoreCase = false)
                    .filter(WhitespaceAnalyzer.tokenize("f", text))
                    .map { TokenTuple(it.term, it.position, it.positionLength, it.startOffset, it.endOffset) }
                assertEquals(lExpected, kActual, "Mismatch for expand=$expand on '$text'")
            }
        }
    }

    @Test
    fun word2VecSynonymProviderAndFilterMatchLucene106() {
        val dl4jText = """
            4 3
            king 1.0 0.0 0.0
            monarch 0.96 0.28 0.0
            queen 0.85 0.52 0.0
            orange -1.0 0.0 0.0
        """.trimIndent()

        val zipBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("syn0.txt"))
                zos.write(dl4jText.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }.toByteArray()

        val lModel: LuceneWord2VecModel = LuceneDl4jModelReader(ByteArrayInputStream(zipBytes)).use { it.read() }
        val kModel = Word2VecModel.parseDl4jText(dl4jText)

        assertEquals(lModel.size(), kModel.size)
        assertEquals(lModel.dimension(), kModel.dimension)

        val lProvider = LuceneWord2VecSynonymProvider(lModel)
        val kProvider = Word2VecSynonymProvider(kModel)

        val lSyns = lProvider.getSynonyms(BytesRef("king"), 2, 0.85f).toList()
        val kSyns = kProvider.getSynonyms("king", 2, 0.85f)
        assertEquals(lSyns.map { it.term().utf8ToString() }, kSyns.map { it.term })
        for (i in lSyns.indices) {
            assertTrue(abs(lSyns[i].boost() - kSyns[i].boost) <= 1e-5f)
        }

        val sentence = "the king and orange"
        val lTok = LuceneWhitespaceTokenizer().apply { setReader(StringReader(sentence)) }
        val lOut = collectLuceneTokens(LuceneWord2VecSynonymFilter(lTok, lProvider, 2, 0.85f))
        val kOut = Word2VecSynonymFilter(kProvider, 2, 0.85f)
            .filter(WhitespaceAnalyzer.tokenize("f", sentence))
            .map { TokenTuple(it.term, it.position, it.positionLength, it.startOffset, it.endOffset) }
        assertEquals(lOut, kOut)
    }

    @Test
    fun norwegianNormalizationAndPersianCharFilterMatchLucene106() {
        val sample = "blåbærsyltetøj blåbärsyltetöj blaabaersyltetoej Ærlig Ärlig Øst Öst Aalborg baot book"
        val lTok = LuceneWhitespaceTokenizer().apply { setReader(StringReader(sample)) }
        val lNormalized = collectLuceneTokens(LuceneNorwegianNormalizationFilter(lTok)).map { it.term }
        val kNormalized = NorwegianNormalizationFilter.filter(WhitespaceAnalyzer.tokenize("f", sample)).map { it.term }
        assertEquals(lNormalized, kNormalized)

        val persianText = "می\u200Cخواهم\u200Cکتاب\u200Cبخوانم"
        val lCharFilter = LucenePersianCharFilter(StringReader(persianText))
        val lBuf = CharArray(persianText.length)
        val n = lCharFilter.read(lBuf, 0, lBuf.size)
        val lFilteredText = String(lBuf, 0, n)

        val kFiltered = PersianCharFilter.filter(persianText)
        assertEquals(lFilteredText, kFiltered.text)
        for (i in 0..persianText.length) {
            assertEquals(lCharFilter.correctOffset(i), kFiltered.correctOffset(i))
        }
    }
}
