package com.oddlyclever.kucene.analysis.opennlp

import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.OffsetAttribute
import com.oddlyclever.kucene.PayloadAttribute
import com.oddlyclever.kucene.PositionIncrementAttribute
import com.oddlyclever.kucene.SentenceAttribute
import com.oddlyclever.kucene.TokenStream
import com.oddlyclever.kucene.TypeAttribute
import com.oddlyclever.kucene.analysis.opennlp.tools.OpenNLPOpsFactory
import com.oddlyclever.kucene.store.ClasspathResourceLoader
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.apache.lucene.analysis.custom.CustomAnalyzer as LuceneCustomAnalyzer
import org.apache.lucene.analysis.miscellaneous.KeywordRepeatFilterFactory as LuceneKeywordRepeatFilterFactory
import org.apache.lucene.analysis.miscellaneous.RemoveDuplicatesTokenFilterFactory as LuceneRemoveDuplicatesTokenFilterFactory
import org.apache.lucene.analysis.opennlp.OpenNLPSentenceBreakIterator as LuceneOpenNLPSentenceBreakIterator
import org.apache.lucene.analysis.opennlp.OpenNLPTokenizerFactory as LuceneOpenNLPTokenizerFactory
import org.apache.lucene.analysis.opennlp.tools.OpenNLPOpsFactory as LuceneOpenNLPOpsFactory
import org.apache.lucene.analysis.payloads.TypeAsPayloadTokenFilterFactory as LuceneTypeAsPayloadTokenFilterFactory
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute as LuceneCharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute as LuceneOffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute as LucenePayloadAttribute
import org.apache.lucene.analysis.tokenattributes.SentenceAttribute as LuceneSentenceAttribute
import org.apache.lucene.analysis.tokenattributes.TypeAttribute as LuceneTypeAttribute
import org.apache.lucene.util.ResourceLoader as LuceneResourceLoader
import java.io.ByteArrayInputStream
import java.io.InputStream

class LuceneOpenNLPParityTest {
    private fun loadResourceBytes(name: String): ByteArray {
        val stream = LuceneOpenNLPParityTest::class.java.getResourceAsStream(
            "/org/apache/lucene/analysis/opennlp/$name",
        ) ?: error("Missing test resource: $name")
        return stream.use { it.readBytes() }
    }

    private fun createLuceneLoader(): LuceneResourceLoader = object : LuceneResourceLoader {
        override fun openResource(resource: String): InputStream =
            ByteArrayInputStream(loadResourceBytes(resource))

        override fun <T : Any?> findClass(cname: String, expectedType: Class<T>): Class<out T> =
            Class.forName(cname).asSubclass(expectedType)

        override fun <T : Any?> newInstance(cname: String, expectedType: Class<T>): T =
            findClass(cname, expectedType).getDeclaredConstructor().newInstance()
    }

    private fun createKuceneLoader(): ClasspathResourceLoader = ClasspathResourceLoader(
        owner = this,
        resources = listOf(
            "en-test-sent.bin",
            "en-test-tokenizer.bin",
            "en-test-pos-maxent.bin",
            "en-test-chunker.bin",
            "en-test-lemmatizer.bin",
            "en-test-ner.bin",
            "en-test-lemmas.dict",
        ).associateWith(::loadResourceBytes),
    )

    private data class RecordedToken(
        val term: String,
        val startOffset: Int,
        val endOffset: Int,
        val type: String,
        val sentenceIndex: Int,
        val payloadUtf8: String?,
    )

    private fun drainKucene(stream: TokenStream): List<RecordedToken> {
        val termAtt = stream.addAttribute(CharTermAttribute::class)
        val offsetAtt = stream.addAttribute(OffsetAttribute::class)
        val typeAtt = stream.addAttribute(TypeAttribute::class)
        val sentenceAtt = stream.addAttribute(SentenceAttribute::class)
        val payloadAtt = stream.getAttribute(PayloadAttribute::class)
        val out = ArrayList<RecordedToken>()
        stream.reset()
        try {
            while (stream.incrementToken()) {
                val payload = payloadAtt?.getPayload()?.decodeToString()
                out.add(
                    RecordedToken(
                        term = termAtt.toString(),
                        startOffset = offsetAtt.startOffset(),
                        endOffset = offsetAtt.endOffset(),
                        type = typeAtt.type(),
                        sentenceIndex = sentenceAtt.getSentenceIndex(),
                        payloadUtf8 = payload,
                    ),
                )
            }
            stream.end()
        } finally {
            stream.close()
        }
        return out
    }

    private fun drainLucene(analyzer: LuceneCustomAnalyzer, text: String): List<RecordedToken> {
        val stream = analyzer.tokenStream("f", text)
        val termAtt = stream.addAttribute(LuceneCharTermAttribute::class.java)
        val offsetAtt = stream.addAttribute(LuceneOffsetAttribute::class.java)
        val typeAtt = stream.addAttribute(LuceneTypeAttribute::class.java)
        val sentenceAtt = stream.addAttribute(LuceneSentenceAttribute::class.java)
        val payloadAtt = if (stream.hasAttribute(LucenePayloadAttribute::class.java)) {
            stream.getAttribute(LucenePayloadAttribute::class.java)
        } else {
            null
        }
        val out = ArrayList<RecordedToken>()
        stream.reset()
        try {
            while (stream.incrementToken()) {
                val p = payloadAtt?.payload?.utf8ToString()
                out.add(
                    RecordedToken(
                        term = termAtt.toString(),
                        startOffset = offsetAtt.startOffset(),
                        endOffset = offsetAtt.endOffset(),
                        type = typeAtt.type(),
                        sentenceIndex = sentenceAtt.sentenceIndex,
                        payloadUtf8 = p,
                    ),
                )
            }
            stream.end()
        } finally {
            stream.close()
        }
        return out
    }

    @Test
    fun sentenceBreakIteratorMatchesLucene() {
        val kLoader = createKuceneLoader()
        val lLoader = createLuceneLoader()
        OpenNLPOpsFactory.getSentenceModel("en-test-sent.bin", kLoader)
        LuceneOpenNLPOpsFactory.getSentenceModel("en-test-sent.bin", lLoader)

        val kBi = OpenNLPSentenceBreakIterator(OpenNLPOpsFactory.getSentenceDetector("en-test-sent.bin"))
        val lBi = LuceneOpenNLPSentenceBreakIterator(LuceneOpenNLPOpsFactory.getSentenceDetector("en-test-sent.bin"))

        val text = "Sentence number 1 has 6 words. Sentence number 2, 5 words. And finally, sentence number 3 has 8 words."
        kBi.setText(text)
        lBi.setText(text)

        assertEquals(lBi.current(), kBi.current())
        assertEquals(lBi.first(), kBi.first())
        assertEquals(lBi.next(), kBi.next())
        assertEquals(lBi.next(), kBi.next())
        assertEquals(lBi.next(), kBi.next())
        assertEquals(lBi.next(), kBi.next()) // DONE
        assertEquals(lBi.last(), kBi.last())
        assertEquals(lBi.previous(), kBi.previous())
        assertEquals(lBi.previous(), kBi.previous())
        assertEquals(lBi.previous(), kBi.previous())
        assertEquals(lBi.previous(), kBi.previous()) // DONE
        assertEquals(lBi.following(39), kBi.following(39))
        assertEquals(lBi.following(31), kBi.following(31))
        assertEquals(lBi.following(30), kBi.following(30))
        assertEquals(lBi.preceding(57), kBi.preceding(57))
        assertEquals(lBi.preceding(58), kBi.preceding(58))
        assertEquals(lBi.preceding(59), kBi.preceding(59))
        assertEquals(lBi.first(), kBi.first())
        assertEquals(lBi.next(2), kBi.next(2))
        assertEquals(lBi.next(-2), kBi.next(-2))

        for (emptyText in listOf("", "   \n \n\n\r\n\t  \n", "This is sentence one. This is sentence two.")) {
            kBi.setText(emptyText)
            lBi.setText(emptyText)
            assertEquals(lBi.first(), kBi.first())
            assertEquals(lBi.next(), kBi.next())
            assertEquals(lBi.last(), kBi.last())
            assertEquals(lBi.previous(), kBi.previous())
            assertEquals(lBi.following(0), kBi.following(0))
            assertEquals(lBi.preceding(0), kBi.preceding(0))
        }
    }

    @Test
    fun tokenizerAndFactoryMatchLucene() {
        val kLoader = createKuceneLoader()
        val lLoader = createLuceneLoader()
        val sentences = "Sentence number 1 has 6 words. Sentence number 2, 5 words."

        val kAnalyzer = OpenNLPAnalyzer.builder(kLoader)
            .withTokenizer("en-test-sent.bin", "en-test-tokenizer.bin")
            .build()
        val lAnalyzer = LuceneCustomAnalyzer.builder(lLoader)
            .withTokenizer("opennlp", "sentenceModel", "en-test-sent.bin", "tokenizerModel", "en-test-tokenizer.bin")
            .build()

        assertEquals(drainLucene(lAnalyzer, sentences), drainKucene(kAnalyzer.tokenStream("f", sentences)))
        assertEquals(drainLucene(lAnalyzer, ""), drainKucene(kAnalyzer.tokenStream("f", "")))

        // Factory missing-parameter validation parity
        assertFailsWith<IllegalArgumentException> {
            OpenNLPTokenizerFactory(mapOf("tokenizerModel" to "en-test-tokenizer.bin"))
        }
        assertFailsWith<IllegalArgumentException> {
            OpenNLPTokenizerFactory(mapOf("sentenceModel" to "en-test-sent.bin"))
        }

        // Reuse / close / reset cycle parity from TestOpenNLPTokenizerFactory.testClose
        val kFactory = OpenNLPTokenizerFactory(
            mapOf("sentenceModel" to "en-test-sent.bin", "tokenizerModel" to "en-test-tokenizer.bin"),
        ).apply { inform(kLoader) }
        val ts = kFactory.create(TokenStream.DEFAULT_TOKEN_ATTRIBUTE_FACTORY)
        ts.setReader(sentences)
        ts.reset()
        ts.close()
        ts.setReader(sentences)
        val firstRun = drainKucene(ts)
        ts.setReader(sentences)
        val secondRun = drainKucene(ts)
        assertEquals(firstRun, secondRun)
        assertEquals(14, firstRun.size)
    }

    @Test
    fun posTaggerAndChunkerMatchLucene() {
        val kLoader = createKuceneLoader()
        val lLoader = createLuceneLoader()
        val sentences = "Sentence number 1 has 6 words. Sentence number 2, 5 words."

        val kPos = OpenNLPAnalyzer.builder(kLoader)
            .withTokenizer("en-test-sent.bin", "en-test-tokenizer.bin")
            .withPOSTagger("en-test-pos-maxent.bin")
            .withTypeAsPayload()
            .build()
        val lPos = LuceneCustomAnalyzer.builder(lLoader)
            .withTokenizer("opennlp", "sentenceModel", "en-test-sent.bin", "tokenizerModel", "en-test-tokenizer.bin")
            .addTokenFilter("opennlpPOS", "posTaggerModel", "en-test-pos-maxent.bin")
            .addTokenFilter(LuceneTypeAsPayloadTokenFilterFactory::class.java)
            .build()
        assertEquals(drainLucene(lPos, sentences), drainKucene(kPos.tokenStream("f", sentences)))
        assertEquals(drainLucene(lPos, "No period"), drainKucene(kPos.tokenStream("f", "No period")))

        val kChunker = OpenNLPAnalyzer.builder(kLoader)
            .withTokenizer("en-test-sent.bin", "en-test-tokenizer.bin")
            .withPOSTagger("en-test-pos-maxent.bin")
            .withChunker("en-test-chunker.bin")
            .withTypeAsPayload()
            .build()
        val lChunker = LuceneCustomAnalyzer.builder(lLoader)
            .withTokenizer("opennlp", "sentenceModel", "en-test-sent.bin", "tokenizerModel", "en-test-tokenizer.bin")
            .addTokenFilter("opennlpPOS", "posTaggerModel", "en-test-pos-maxent.bin")
            .addTokenFilter("opennlpChunker", "chunkerModel", "en-test-chunker.bin")
            .addTokenFilter(LuceneTypeAsPayloadTokenFilterFactory::class.java)
            .build()
        assertEquals(drainLucene(lChunker, sentences), drainKucene(kChunker.tokenStream("f", sentences)))
        assertEquals(drainLucene(lChunker, ""), drainKucene(kChunker.tokenStream("f", "")))
    }

    @Test
    fun lemmatizerModesAndEarlyExitMatchLucene() {
        val kLoader = createKuceneLoader()
        val lLoader = createLuceneLoader()
        val sentences = "They sent him running in the evening. He did not come back."
        val sentencesBoth = "Konstantin Kalashnitsov constantly caliphed. Coreena could care, completely."

        // 1. Dictionary only + KeywordRepeat + RemoveDuplicates
        val kDict = OpenNLPAnalyzer.builder(kLoader)
            .withTokenizer("en-test-sent.bin", "en-test-tokenizer.bin")
            .withPOSTagger("en-test-pos-maxent.bin")
            .withKeywordRepeat()
            .withLemmatizer(dictionary = "en-test-lemmas.dict")
            .withRemoveDuplicates()
            .build()
        val lDict = LuceneCustomAnalyzer.builder(lLoader)
            .withTokenizer("opennlp", "sentenceModel", "en-test-sent.bin", "tokenizerModel", "en-test-tokenizer.bin")
            .addTokenFilter("opennlpPOS", "posTaggerModel", "en-test-pos-maxent.bin")
            .addTokenFilter(LuceneKeywordRepeatFilterFactory::class.java)
            .addTokenFilter("opennlplemmatizer", "dictionary", "en-test-lemmas.dict")
            .addTokenFilter(LuceneRemoveDuplicatesTokenFilterFactory::class.java)
            .build()
        assertEquals(drainLucene(lDict, sentences), drainKucene(kDict.tokenStream("f", sentences)))

        // 2. MaxEnt only + KeywordRepeat + RemoveDuplicates
        val kMaxEnt = OpenNLPAnalyzer.builder(kLoader)
            .withTokenizer("en-test-sent.bin", "en-test-tokenizer.bin")
            .withPOSTagger("en-test-pos-maxent.bin")
            .withKeywordRepeat()
            .withLemmatizer(lemmatizerModel = "en-test-lemmatizer.bin")
            .withRemoveDuplicates()
            .build()
        val lMaxEnt = LuceneCustomAnalyzer.builder(lLoader)
            .withTokenizer("opennlp", "sentenceModel", "en-test-sent.bin", "tokenizerModel", "en-test-tokenizer.bin")
            .addTokenFilter("opennlpPOS", "posTaggerModel", "en-test-pos-maxent.bin")
            .addTokenFilter(LuceneKeywordRepeatFilterFactory::class.java)
            .addTokenFilter("opennlplemmatizer", "lemmatizerModel", "en-test-lemmatizer.bin")
            .addTokenFilter(LuceneRemoveDuplicatesTokenFilterFactory::class.java)
            .build()
        assertEquals(drainLucene(lMaxEnt, sentences), drainKucene(kMaxEnt.tokenStream("f", sentences)))

        // 3. Dictionary + MaxEnt fallback + KeywordRepeat + RemoveDuplicates
        val kBoth = OpenNLPAnalyzer.builder(kLoader)
            .withTokenizer("en-test-sent.bin", "en-test-tokenizer.bin")
            .withPOSTagger("en-test-pos-maxent.bin")
            .withKeywordRepeat()
            .withLemmatizer(dictionary = "en-test-lemmas.dict", lemmatizerModel = "en-test-lemmatizer.bin")
            .withRemoveDuplicates()
            .build()
        val lBoth = LuceneCustomAnalyzer.builder(lLoader)
            .withTokenizer("opennlp", "sentenceModel", "en-test-sent.bin", "tokenizerModel", "en-test-tokenizer.bin")
            .addTokenFilter("opennlpPOS", "posTaggerModel", "en-test-pos-maxent.bin")
            .addTokenFilter(LuceneKeywordRepeatFilterFactory::class.java)
            .addTokenFilter(
                "opennlplemmatizer",
                "dictionary",
                "en-test-lemmas.dict",
                "lemmatizerModel",
                "en-test-lemmatizer.bin",
            )
            .addTokenFilter(LuceneRemoveDuplicatesTokenFilterFactory::class.java)
            .build()
        assertEquals(drainLucene(lBoth, sentencesBoth), drainKucene(kBoth.tokenStream("f", sentencesBoth)))

        // 4. Early-exit bug fixture
        val earlyInput = loadResourceBytes("data/early-exit-bug-input.txt").decodeToString()
        val earlyExpected = loadResourceBytes("data/early-exit-bug-output.txt").decodeToString()
            .trim()
            .split(Regex("[\\s\\r\\n]+"))
        val kEarly = OpenNLPAnalyzer.builder(kLoader)
            .withTokenizer("en-test-sent.bin", "en-test-tokenizer.bin")
            .withPOSTagger("en-test-pos-maxent.bin")
            .withKeywordRepeat()
            .withLemmatizer(dictionary = "en-test-lemmas.dict")
            .build()
        val earlyActual = drainKucene(kEarly.tokenStream("f", earlyInput)).map { it.term }
        assertEquals(earlyExpected, earlyActual)
    }

    @Test
    fun nerPerceptronTaggerMatchesLucene() {
        val kLoader = createKuceneLoader()
        val lLoader = createLuceneLoader()
        OpenNLPOpsFactory.getNERTaggerModel("en-test-ner.bin", kLoader)
        LuceneOpenNLPOpsFactory.getNERTaggerModel("en-test-ner.bin", lLoader)

        val kNer = OpenNLPOpsFactory.getNERTagger("en-test-ner.bin")
        val lNer = LuceneOpenNLPOpsFactory.getNERTagger("en-test-ner.bin")

        val sentence1 = arrayOf("Flashman", "was", "in", "London", "on", "Wednesday", ".")
        val sentence2 = arrayOf("Flashman", "returned", "home", ".")

        val kSpans1 = kNer.getNames(sentence1)
        val lSpans1 = lNer.getNames(sentence1)
        assertEquals(lSpans1.size, kSpans1.size)
        for (i in lSpans1.indices) {
            assertEquals(lSpans1[i].start, kSpans1[i].start)
            assertEquals(lSpans1[i].end, kSpans1[i].end)
            assertEquals(lSpans1[i].type, kSpans1[i].type)
            assertEquals(lSpans1[i].prob, kSpans1[i].prob, 1e-6)
        }

        val kSpans2 = kNer.getNames(sentence2)
        val lSpans2 = lNer.getNames(sentence2)
        assertEquals(lSpans2.size, kSpans2.size)
        for (i in lSpans2.indices) {
            assertEquals(lSpans2[i].start, kSpans2[i].start)
            assertEquals(lSpans2[i].end, kSpans2[i].end)
            assertEquals(lSpans2[i].type, kSpans2[i].type)
        }

        kNer.reset()
        lNer.reset()
        assertEquals(lNer.getNames(sentence2).size, kNer.getNames(sentence2).size)

        // Direct NLPChunkerOp probs + OpenNLPOpsFactory.clearModels parity
        OpenNLPOpsFactory.getPOSTaggerModel("en-test-pos-maxent.bin", kLoader)
        LuceneOpenNLPOpsFactory.getPOSTaggerModel("en-test-pos-maxent.bin", lLoader)
        OpenNLPOpsFactory.getChunkerModel("en-test-chunker.bin", kLoader)
        LuceneOpenNLPOpsFactory.getChunkerModel("en-test-chunker.bin", lLoader)

        val words = arrayOf("Sentence", "number", "1", "has", "6", "words", ".")
        val kPosTags = OpenNLPOpsFactory.getPOSTagger("en-test-pos-maxent.bin").getPOSTags(words)
        val lPosTags = LuceneOpenNLPOpsFactory.getPOSTagger("en-test-pos-maxent.bin").getPOSTags(words)
        assertContentEquals(lPosTags, kPosTags)

        val kProbs = DoubleArray(words.size)
        val lProbs = DoubleArray(words.size)
        val kChunks = OpenNLPOpsFactory.getChunker("en-test-chunker.bin").getChunks(words, kPosTags, kProbs)
        val lChunks = LuceneOpenNLPOpsFactory.getChunker("en-test-chunker.bin").getChunks(words, lPosTags, lProbs)
        assertContentEquals(lChunks, kChunks)
        for (i in lProbs.indices) {
            assertEquals(lProbs[i], kProbs[i], 1e-6)
        }

        OpenNLPOpsFactory.clearModels()
        assertFailsWith<IllegalArgumentException> { OpenNLPOpsFactory.getChunker("en-test-chunker.bin") }
    }

    @Test
    fun stressParityAcrossEarlyExitLinesQuotesNumbersHyphensAndNer() {
        val kLoader = createKuceneLoader()
        val lLoader = createLuceneLoader()

        val earlyLines = loadResourceBytes("data/early-exit-bug-input.txt")
            .decodeToString()
            .lines()
            .filter { it.isNotBlank() }

        val stressCorpus = earlyLines + listOf(
            """"The U.S.A. isn't 100% ready," said Dr. O'Brien on Jan. 5!""",
            """Dr. Smith met Mr. Jones in St. Paul; revenue rose 12.5% to $1,234.50 million in Q4-2025.""",
            """The state-of-the-art, well-known co-founder left early (cf. e.g. section 3.2).""",
            """Flashman traveled from London to New York with Mary on Wednesday. He returned on Friday.""",
            """Prices fell 3-4% yesterday, yet long-term growth remains 2.75x above baseline.""",
        )

        val kTok = OpenNLPAnalyzer.builder(kLoader)
            .withTokenizer("en-test-sent.bin", "en-test-tokenizer.bin")
            .build()
        val lTok = LuceneCustomAnalyzer.builder(lLoader)
            .withTokenizer("opennlp", "sentenceModel", "en-test-sent.bin", "tokenizerModel", "en-test-tokenizer.bin")
            .build()

        val kPos = OpenNLPAnalyzer.builder(kLoader)
            .withTokenizer("en-test-sent.bin", "en-test-tokenizer.bin")
            .withPOSTagger("en-test-pos-maxent.bin")
            .build()
        val lPos = LuceneCustomAnalyzer.builder(lLoader)
            .withTokenizer("opennlp", "sentenceModel", "en-test-sent.bin", "tokenizerModel", "en-test-tokenizer.bin")
            .addTokenFilter("opennlpPOS", "posTaggerModel", "en-test-pos-maxent.bin")
            .build()

        val kChunk = OpenNLPAnalyzer.builder(kLoader)
            .withTokenizer("en-test-sent.bin", "en-test-tokenizer.bin")
            .withPOSTagger("en-test-pos-maxent.bin")
            .withChunker("en-test-chunker.bin")
            .withTypeAsPayload()
            .build()
        val lChunk = LuceneCustomAnalyzer.builder(lLoader)
            .withTokenizer("opennlp", "sentenceModel", "en-test-sent.bin", "tokenizerModel", "en-test-tokenizer.bin")
            .addTokenFilter("opennlpPOS", "posTaggerModel", "en-test-pos-maxent.bin")
            .addTokenFilter("opennlpChunker", "chunkerModel", "en-test-chunker.bin")
            .addTokenFilter(LuceneTypeAsPayloadTokenFilterFactory::class.java)
            .build()

        val kLemma = OpenNLPAnalyzer.builder(kLoader)
            .withTokenizer("en-test-sent.bin", "en-test-tokenizer.bin")
            .withPOSTagger("en-test-pos-maxent.bin")
            .withKeywordRepeat()
            .withLemmatizer(dictionary = "en-test-lemmas.dict", lemmatizerModel = "en-test-lemmatizer.bin")
            .withRemoveDuplicates()
            .build()
        val lLemma = LuceneCustomAnalyzer.builder(lLoader)
            .withTokenizer("opennlp", "sentenceModel", "en-test-sent.bin", "tokenizerModel", "en-test-tokenizer.bin")
            .addTokenFilter("opennlpPOS", "posTaggerModel", "en-test-pos-maxent.bin")
            .addTokenFilter(LuceneKeywordRepeatFilterFactory::class.java)
            .addTokenFilter(
                "opennlplemmatizer",
                "dictionary",
                "en-test-lemmas.dict",
                "lemmatizerModel",
                "en-test-lemmatizer.bin",
            )
            .addTokenFilter(LuceneRemoveDuplicatesTokenFilterFactory::class.java)
            .build()

        OpenNLPOpsFactory.getNERTaggerModel("en-test-ner.bin", kLoader)
        LuceneOpenNLPOpsFactory.getNERTaggerModel("en-test-ner.bin", lLoader)
        val kNer = OpenNLPOpsFactory.getNERTagger("en-test-ner.bin")
        val lNer = LuceneOpenNLPOpsFactory.getNERTagger("en-test-ner.bin")

        for (sample in stressCorpus) {
            val expectedTok = drainLucene(lTok, sample)
            assertEquals(expectedTok, drainKucene(kTok.tokenStream("f", sample)), "Tokenizer mismatch for: $sample")
            assertEquals(drainLucene(lPos, sample), drainKucene(kPos.tokenStream("f", sample)), "POS mismatch for: $sample")
            assertEquals(drainLucene(lChunk, sample), drainKucene(kChunk.tokenStream("f", sample)), "Chunker mismatch for: $sample")
            assertEquals(drainLucene(lLemma, sample), drainKucene(kLemma.tokenStream("f", sample)), "Lemmatizer mismatch for: $sample")

            val words = expectedTok.map { it.term }.toTypedArray()
            val kSpans = kNer.getNames(words)
            val lSpans = lNer.getNames(words)
            assertEquals(lSpans.size, kSpans.size, "NER span count mismatch for: $sample")
            for (i in lSpans.indices) {
                assertEquals(lSpans[i].start, kSpans[i].start)
                assertEquals(lSpans[i].end, kSpans[i].end)
                assertEquals(lSpans[i].type, kSpans[i].type)
                assertEquals(lSpans[i].prob, kSpans[i].prob, 1e-6)
            }
        }
        kNer.reset()
        lNer.reset()
    }
}
