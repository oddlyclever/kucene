package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.analysis.cn.smart.AnalyzerProfile
import com.oddlyclever.kucene.analysis.cn.smart.CharType
import com.oddlyclever.kucene.analysis.cn.smart.HMMChineseTokenizerFactory
import com.oddlyclever.kucene.analysis.cn.smart.InMemorySmartBigramDictionary
import com.oddlyclever.kucene.analysis.cn.smart.InMemorySmartWordDictionary
import com.oddlyclever.kucene.analysis.cn.smart.SegToken
import com.oddlyclever.kucene.analysis.cn.smart.SegTokenFilter
import com.oddlyclever.kucene.analysis.cn.smart.SmartCharType
import com.oddlyclever.kucene.analysis.cn.smart.SmartWordType
import com.oddlyclever.kucene.analysis.cn.smart.Utility
import com.oddlyclever.kucene.analysis.cn.smart.WordType
import com.oddlyclever.kucene.analysis.stempel.Compile
import com.oddlyclever.kucene.analysis.stempel.Diff
import com.oddlyclever.kucene.analysis.stempel.DiffIt
import com.oddlyclever.kucene.analysis.stempel.Gener
import com.oddlyclever.kucene.analysis.stempel.Lift
import com.oddlyclever.kucene.analysis.stempel.MultiTrie2
import com.oddlyclever.kucene.analysis.stempel.Optimizer
import com.oddlyclever.kucene.analysis.stempel.Optimizer2
import com.oddlyclever.kucene.analysis.stempel.Reduce
import com.oddlyclever.kucene.analysis.stempel.Row
import com.oddlyclever.kucene.analysis.stempel.StempelPolishStemFilterFactory
import com.oddlyclever.kucene.analysis.stempel.Trie
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnalysisFactoriesAndAliasesTest {

    @Test
    fun morfologikAttributeAndFactoryWork() {
        val attr1 = MorphosyntacticTagsAttributeImpl()
        assertNull(attr1.getTags())
        attr1.setTags(listOf(StringBuilder("subst:sg:nom:m1"), StringBuilder("adj")))
        val cloned = attr1.clone()
        assertNotSame(attr1, cloned)
        assertEquals(attr1, cloned)
        assertEquals(attr1.hashCode(), cloned.hashCode())
        cloned.getTags()!![0].append(":x")
        assertNotEquals(attr1, cloned)
        attr1.copyTo(cloned)
        assertEquals(attr1, cloned)
        attr1.clear()
        assertNull(attr1.getTags())

        val stemmer = InMemoryMorfologikDictionary.Builder()
            .add("cats", "cat", "noun:pl")
            .build()
        val factory = MorfologikFilterFactory(mapOf(MorfologikFilterFactory.DICTIONARY_ATTRIBUTE to "custom.dict"))
        assertEquals("custom.dict", factory.resourceName)
        assertFailsWith<IllegalStateException> { factory.create() }
        factory.inform { stemmer }
        val filtered = factory.create().filter(WhitespaceAnalyzer.tokenize("f", "cats"))
        assertEquals(listOf("cat"), filtered.map { it.term })
        assertFailsWith<IllegalArgumentException> {
            MorfologikFilterFactory(mapOf("badParam" to "1"))
        }
    }

    @Test
    fun phoneticFilterFactoriesAndCustomAnalyzerWork() {
        val dmFactory = PhoneticFilterFactory(
            mapOf(
                PhoneticFilterFactory.ENCODER to "DoubleMetaphone",
                PhoneticFilterFactory.INJECT to "false",
                PhoneticFilterFactory.MAX_CODE_LENGTH to "6",
            ),
        )
        assertEquals(
            PhoneticFilter(DoubleMetaphone(maxCodeLen = 6), inject = false).filter(WhitespaceAnalyzer.tokenize("f", "Schmidt")).map { it.term },
            dmFactory.create().filter(WhitespaceAnalyzer.tokenize("f", "Schmidt")).map { it.term },
        )

        val dmf = DoubleMetaphoneFilterFactory(
            mapOf(
                DoubleMetaphoneFilterFactory.INJECT to "true",
                DoubleMetaphoneFilterFactory.MAX_CODE_LENGTH to "5",
            ),
        ).create()
        val dmfTokens = dmf.filter(WhitespaceAnalyzer.tokenize("f", "Stephenson")).map { it.term }
        assertTrue("Stephenson" in dmfTokens && dmfTokens.size >= 2)

        val dms = DaitchMokotoffSoundexFilterFactory(
            mapOf(DaitchMokotoffSoundexFilterFactory.INJECT to "false"),
        ).create()
        assertEquals(
            DaitchMokotoffSoundexFilter(inject = false).filter(WhitespaceAnalyzer.tokenize("f", "Auerbach")).map { it.term },
            dms.filter(WhitespaceAnalyzer.tokenize("f", "Auerbach")).map { it.term },
        )

        val bmFactory = BeiderMorseFilterFactory(
            args = mapOf("nameType" to "ASHKENAZI", "ruleType" to "EXACT", "concat" to "false", "languageSet" to "german,polish"),
            engineProvider = { _, _, _ -> BeiderMorseEngine { input, langs -> "${input}_${langs?.size}" } },
        )
        assertEquals(setOf("german", "polish"), bmFactory.languageSet)
        val bmTokens = bmFactory.create().filter(WhitespaceAnalyzer.tokenize("f", "kowalski"))
        assertEquals(listOf("kowalski_2"), bmTokens.map { it.term })

        // CustomAnalyzer integration
        val custom = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("doubleMetaphone", "inject" to "false")
            .addTokenFilter("phonetic", "encoder" to "Soundex", "inject" to "true")
            .addTokenFilter("daitchMokotoffSoundex", "inject" to "false")
            .build()
        assertTrue(custom.tokenize("f", "Catherine").isNotEmpty())

        assertFailsWith<IllegalArgumentException> { PhoneticFilterFactory(emptyMap()) }
        assertFailsWith<IllegalArgumentException> { PhoneticFilterFactory(mapOf("encoder" to "Unknown")) }
        assertFailsWith<IllegalArgumentException> { BeiderMorseFilterFactory(mapOf("nameType" to "INVALID")) }
    }

    @Test
    fun smartChineseAndStempelFactoriesAndAliasesWork() {
        AnalyzerProfile.loadFromProperties(mapOf("analysis.data.dir" to "/tmp/smartcn"))
        assertEquals("/tmp/smartcn", AnalyzerProfile.ANALYSIS_DATA_DIR)
        assertEquals(SmartCharType.HANZI, CharType.HANZI)
        assertEquals(SmartWordType.CHINESE_WORD, WordType.CHINESE_WORD)
        assertEquals(0, Utility.compareArray(charArrayOf('a'), 0, charArrayOf('a'), 0))

        val wordDict = InMemorySmartWordDictionary.Builder()
            .add("研究", 100)
            .add("生命", 100)
            .build()
        val bigramDict = InMemorySmartBigramDictionary.Builder()
            .add("研究", "生命", 50)
            .build()
        val factoryTok = HMMChineseTokenizerFactory(emptyMap(), wordDict, bigramDict).create()
        val toks = factoryTok.tokenize("f", "研究生命")
        assertEquals(listOf("研究", "生命"), toks.map { it.term })
        assertTrue(toks.all { SegToken(it.term.toCharArray(), it.startOffset, it.endOffset, WordType.CHINESE_WORD, 1).weight >= 0 })
        val stFilter = SegTokenFilter()
        assertNotNullSegToken(stFilter.filter(SegToken(charArrayOf('（'), 0, 1, WordType.DELIMITER, 1)))

        val customSmart = CustomAnalyzer.builder().withTokenizer("hmmChinese").build()
        assertEquals(listOf("abc"), customSmart.tokenize("f", "abc").map { it.term })

        // Stempel & Egothor aliases
        assertTrue(Compile.allocTrie(forward = true, multi = false) is Trie)
        assertTrue(Compile.allocTrie(forward = true, multi = true) is MultiTrie2)
        val lines = listOf("pisz pisać piszę", "dom domach domu")
        val trie: Trie = Compile.compile("-0M2LG", lines)
        val stemFilter = StempelPolishStemFilterFactory(stemmerTable = trie).create()
        assertEquals(listOf("pisz", "dom"), stemFilter.filter(WhitespaceAnalyzer.tokenize("f", "pisać domach")).map { it.term })

        val bytes = Compile.compileToBytes("-0M2LG", lines)
        assertEquals("dom", StempelStemmer(bytes).stem("domu"))

        assertEquals(2, DiffIt.get(0, "2345"))
        assertEquals(5, DiffIt.get(3, "2345"))
        assertEquals(1, DiffIt.get(9, "2345"))
        val patches = DiffIt.diffLines("1111", listOf("dom dom domach"))
        assertEquals(1, patches.size)
        assertEquals("domach", patches[0].first)
        assertTrue(Diff(1, 1, 1, 1).exec("domach", "dom").isNotEmpty())
        val row: StempelRow = Row()
        val red: StempelReduce = Reduce()
        val opt1: StempelOptimizer = Optimizer()
        val opt2: StempelOptimizer2 = Optimizer2()
        val lift: StempelLift = Lift(true)
        val gener: StempelGener = Gener()
        assertTrue(row.toString().isNotEmpty() && listOf(red, opt1, opt2, lift, gener).size == 5)
    }

    private fun assertNotNullSegToken(tok: SegToken) {
        assertEquals(WordType.DELIMITER, tok.wordType)
    }
}
