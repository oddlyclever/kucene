package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.cn.smart.AnalyzerProfile
import com.oddlyclever.kucene.analysis.collation.CollationAttributeFactory
import com.oddlyclever.kucene.analysis.collation.CollationDocValuesField
import com.oddlyclever.kucene.analysis.collation.CollationKeyAnalyzer
import com.oddlyclever.kucene.analysis.collation.CollationKeyGenerator
import com.oddlyclever.kucene.analysis.ja.dict.DictionaryBuilder as JaDictionaryBuilder
import com.oddlyclever.kucene.analysis.ko.dict.DictionaryBuilder as KoDictionaryBuilder
import com.oddlyclever.kucene.analysis.snowball.ext.ArabicStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.ArmenianStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.BasqueStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.CatalanStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.DanishStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.DutchStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.EnglishStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.EstonianStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.FinnishStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.FrenchStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.GermanStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.GreekStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.HindiStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.HungarianStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.IndonesianStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.IrishStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.ItalianStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.LithuanianStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.NepaliStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.NorwegianStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.PorterStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.PortugueseStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.RomanianStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.RussianStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.SerbianStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.SpanishStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.SwedishStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.TamilStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.TurkishStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.YiddishStemmer
import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.hunspell.Dictionary as LuceneHunspellDictionary
import org.apache.lucene.analysis.hunspell.Hunspell as LuceneHunspell
import org.apache.lucene.analysis.hunspell.SuggestionTimeoutException as LuceneSuggestionTimeoutException
import org.apache.lucene.analysis.hunspell.TimeoutPolicy as LuceneTimeoutPolicy
import org.apache.lucene.analysis.morfologik.MorfologikFilterFactory as LuceneMorfologikFilterFactory
import org.apache.lucene.analysis.phonetic.BeiderMorseFilterFactory as LuceneBeiderMorseFilterFactory
import org.apache.lucene.analysis.snowball.SnowballFilter as LuceneSnowballFilter
import org.apache.lucene.analysis.synonym.SynonymFilter as LuceneSynonymFilter
import org.apache.lucene.analysis.synonym.SynonymMap as LuceneSynonymMap
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.util.FilesystemResourceLoader as LuceneFilesystemResourceLoader
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.CharsRef
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LuceneAnalysisUntestedParityTest {

    private fun luceneSnowball(language: String, word: String): String {
        val tokenizer = WhitespaceTokenizer().apply { setReader(StringReader(word)) }
        LuceneSnowballFilter(tokenizer, language).use { ts ->
            val attr = ts.addAttribute(CharTermAttribute::class.java)
            ts.reset()
            assertTrue(ts.incrementToken())
            val out = attr.toString()
            ts.end()
            return out
        }
    }

    @Test
    fun hunspellSuggestionTimeoutExceptionMatchesLucene106() {
        val aff = "SET UTF-8\nTRY abcdefghijklmnopqrstuvwxyz\n"
        val dic = "3\nhello\nworld\nalpha\n"

        val kDict = HunspellDictionary.fromStrings(aff, dic)
        val kSpeller = Hunspell(
            kDict,
            policy = HunspellTimeoutPolicy.THROW_EXCEPTION,
            checkCanceled = { throw HunspellSuggestionTimeoutException("cancelled", null) },
        )
        val kEx = assertFailsWith<HunspellSuggestionTimeoutException> {
            kSpeller.suggest("hxllo", timeLimitMs = 0L)
        }
        assertTrue(kEx.partialResult != null)

        val lDict = LuceneHunspellDictionary(
            ByteBuffersDirectory(),
            "hunspell_tmp",
            ByteArrayInputStream(aff.encodeToByteArray()),
            ByteArrayInputStream(dic.encodeToByteArray()),
        )
        val lSpeller = LuceneHunspell(lDict, LuceneTimeoutPolicy.THROW_EXCEPTION) {
            throw LuceneSuggestionTimeoutException("cancelled", null)
        }
        assertFailsWith<LuceneSuggestionTimeoutException> {
            lSpeller.suggest("hxllo")
        }
    }

    @Test
    fun teeSinkSynonymAndWord2VecFactoriesMatchLucene106() {
        // TeeSinkTokenFilter
        val tee = TeeSinkTokenFilter()
        val sink = tee.newSinkTokenStream()
        val input = listOf(
            Token("Alpha", 0, 0, 5),
            Token("Beta", 1, 6, 10),
        )
        val passed = tee.filter(input)
        assertEquals(input, passed)
        assertEquals(listOf("alpha", "beta"), sink.filterWith(LowerCaseFilter).map { it.term })
        tee.reset()
        assertTrue(sink.tokens().isEmpty())

        // SynonymFilter vs Lucene SynonymFilter
        val kSynMap = SynonymMap.Builder(dedup = true).apply {
            add("fast", "quick", includeOrig = true)
        }.build()
        val lSynMap = LuceneSynonymMap.Builder(true).apply {
            add(CharsRef("fast"), CharsRef("quick"), true)
        }.build()
        val kSynTerms = SynonymFilter(kSynMap).filter(listOf(Token("fast", 0, 0, 4))).map { it.term }.toSet()
        val lTokenizer = WhitespaceTokenizer().apply { setReader(StringReader("fast")) }
        val lSynTerms = mutableSetOf<String>()
        @Suppress("DEPRECATION")
        LuceneSynonymFilter(lTokenizer, lSynMap, false).use { ts ->
            val attr = ts.addAttribute(CharTermAttribute::class.java)
            ts.reset()
            while (ts.incrementToken()) lSynTerms.add(attr.toString())
            ts.end()
        }
        assertEquals(lSynTerms, kSynTerms)

        // Word2VecSynonymProviderFactory caching + lookup
        val dl4j = "3 2\ncar 1.0 0.0\nauto 0.99 0.1\ntree 0.0 1.0\n"
        val p1 = Word2VecSynonymProviderFactory.getSynonymProvider("test-model-untested.txt") { dl4j }
        val p2 = Word2VecSynonymProviderFactory.getSynonymProvider("test-model-untested.txt") { error("should be cached") }
        assertTrue(p1 === p2)
        val syns = p1.getSynonyms("car", maxSynonymsPerTerm = 1, minAcceptedSimilarity = 0.5f)
        assertEquals(listOf("auto"), syns.map { it.term })
    }

    @Test
    fun resourceLoaderFactoriesAnalyzerProfileAndDictBuildersMatchLucene106() {
        // FilesystemResourceLoader
        val tempDir = Files.createTempDirectory("kucene-fs-loader")
        try {
            val file = tempDir.resolve("words.txt")
            Files.writeString(file, "alpha\nbeta\n")
            val lLoader = LuceneFilesystemResourceLoader(tempDir, javaClass.classLoader)
            val lContent = lLoader.openResource("words.txt").readAllBytes().decodeToString()
            val kLoader = FilesystemResourceLoader(
                baseDirectory = tempDir.toString(),
                resources = mapOf("${tempDir}/words.txt" to lContent),
            )
            assertEquals(lContent, kLoader.openResource("words.txt"))
        } finally {
            Files.deleteIfExists(tempDir.resolve("words.txt"))
            Files.deleteIfExists(tempDir)
        }

        // MorfologikFilterFactory constant + parameter validation parity
        assertEquals(LuceneMorfologikFilterFactory.NAME, MorfologikFilterFactory.NAME)
        assertEquals(LuceneMorfologikFilterFactory.DICTIONARY_ATTRIBUTE, MorfologikFilterFactory.DICTIONARY_ATTRIBUTE)
        val kMorfoFactory = MorfologikFilterFactory(mapOf("dictionary" to "custom.dict"))
        assertEquals("custom.dict", kMorfoFactory.resourceName)
        kMorfoFactory.inform { InMemoryMorfologikDictionary.Builder().add("running", "run", "VB").build() }
        assertEquals(listOf("run"), kMorfoFactory.create().filter(listOf(Token("running", 0, 0, 7))).map { it.term })

        // BeiderMorseFilterFactory config parity
        assertEquals(LuceneBeiderMorseFilterFactory.NAME, BeiderMorseFilterFactory.NAME)
        val bmArgs = mapOf("nameType" to "ASHKENAZI", "ruleType" to "EXACT", "concat" to "false", "languageSet" to "english,german")
        val kBm = BeiderMorseFilterFactory(bmArgs)
        val lBm = LuceneBeiderMorseFilterFactory(bmArgs.toMutableMap())
        assertEquals("ASHKENAZI", kBm.nameType)
        assertEquals("EXACT", kBm.ruleType)
        assertEquals(false, kBm.concat)
        assertEquals(setOf("english", "german"), kBm.languageSet)
        assertTrue(lBm.toString().isNotEmpty())

        // SmartCN AnalyzerProfile
        val prev = AnalyzerProfile.ANALYSIS_DATA_DIR
        try {
            assertEquals("/opt/dict", AnalyzerProfile.loadFromProperties(mapOf("analysis.data.dir" to "/opt/dict")))
            assertEquals("/opt/dict", AnalyzerProfile.ANALYSIS_DATA_DIR)
        } finally {
            AnalyzerProfile.ANALYSIS_DATA_DIR = prev
        }

        // Kuromoji & Nori DictionaryBuilders
        val jaDict = JaDictionaryBuilder.build(
            JaDictionaryBuilder.DictionaryFormat.IPADIC,
            listOf(
                "# comment",
                "東京,1288,1288,3000,名詞,固有名詞,地域,一般,*,*,東京,トウキョウ,トーキョー",
            ),
        )
        val jaHits = mutableListOf<Int>()
        jaDict.matchPrefixes("東京", 0) { endPos, ids -> if (endPos == 2) jaHits.addAll(ids.toList()) }
        assertEquals(1, jaHits.size)

        val koDict = KoDictionaryBuilder.build(
            listOf(
                "# comment",
                "한국,1,1,1000,NNG,NNG,MORPHEME,한국",
            ),
        )
        val koHits = mutableListOf<Int>()
        koDict.matchPrefixes("한국", 0) { endPos, ids -> if (endPos == 2) koHits.addAll(ids.toList()) }
        assertEquals(1, koHits.size)
    }

    @Test
    fun allSnowballExtWrappersAndBaseCollationApisMatchLucene106() {
        val checks = listOf(
            "Arabic" to (ArabicStemmer() to "المكتبات"),
            "Armenian" to (ArmenianStemmer() to "գրքեր"),
            "Basque" to (BasqueStemmer() to "etxeak"),
            "Catalan" to (CatalanStemmer() to "ciutats"),
            "Danish" to (DanishStemmer() to "hundene"),
            "Dutch" to (DutchStemmer() to "lichamelijk"),
            "English" to (EnglishStemmer() to "generously"),
            "Estonian" to (EstonianStemmer() to "raamatud"),
            "Finnish" to (FinnishStemmer() to "taloissa"),
            "French" to (FrenchStemmer() to "continua"),
            "German" to (GermanStemmer() to "äpfel"),
            "Greek" to (GreekStemmer() to "ανθρωπους"),
            "Hindi" to (HindiStemmer() to "किताबें"),
            "Hungarian" to (HungarianStemmer() to "házakban"),
            "Indonesian" to (IndonesianStemmer() to "mempermainkan"),
            "Irish" to (IrishStemmer() to "bhaile"),
            "Italian" to (ItalianStemmer() to "nazionali"),
            "Lithuanian" to (LithuanianStemmer() to "knygos"),
            "Nepali" to (NepaliStemmer() to "किताबहरू"),
            "Norwegian" to (NorwegianStemmer() to "hundene"),
            "Porter" to (PorterStemmer() to "caresses"),
            "Portuguese" to (PortugueseStemmer() to "nacionalidades"),
            "Romanian" to (RomanianStemmer() to "cărțile"),
            "Russian" to (RussianStemmer() to "бегать"),
            "Serbian" to (SerbianStemmer() to "књигама"),
            "Spanish" to (SpanishStemmer() to "corriendo"),
            "Swedish" to (SwedishStemmer() to "jakten"),
            "Tamil" to (TamilStemmer() to "புத்தகங்கள்"),
            "Turkish" to (TurkishStemmer() to "kitaplar"),
            "Yiddish" to (YiddishStemmer() to "ביכער"),
        )
        for ((lang, pair) in checks) {
            val (stemmer, word) = pair
            stemmer.setCurrent(word)
            assertTrue(stemmer.stem(), "stem() returned false for $lang")
            assertEquals(luceneSnowball(lang, word), stemmer.getCurrent(), "ext stemmer mismatch for $lang")
        }

        // Base locale-free collation APIs (UTF-8 / case-insensitive / ASCII-folded keys)
        val analyzer = CollationKeyAnalyzer(CollationKeyGenerator.CASE_INSENSITIVE)
        assertEquals(analyzer.tokenize("sort", "Alpha"), analyzer.tokenize("sort", "alpha"))

        val dvField = CollationDocValuesField("sort", CollationKeyGenerator.ASCII_FOLDED_CASE_INSENSITIVE)
        dvField.setStringValue("Café")
        assertEquals("cafe", dvField.binaryValue().decodeToString())
        assertEquals("sort", dvField.toField().name)

        val attr = CollationAttributeFactory(CollationKeyGenerator.UTF8_CODEPOINT).createInstance()
        attr.setTerm("beta")
        assertTrue(attr.getBytesRef().contentEquals("beta".encodeToByteArray()))
    }
}
