package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.analysis.cn.smart.CharType
import com.oddlyclever.kucene.analysis.cn.smart.HMMChineseTokenizerFactory
import com.oddlyclever.kucene.analysis.cn.smart.WordType
import com.oddlyclever.kucene.analysis.stempel.Compile
import com.oddlyclever.kucene.analysis.stempel.DiffIt
import com.oddlyclever.kucene.analysis.stempel.StempelPolishStemFilterFactory
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.cn.smart.CharType as LuceneCharType
import org.apache.lucene.analysis.cn.smart.HMMChineseTokenizerFactory as LuceneHMMChineseTokenizerFactory
import org.apache.lucene.analysis.cn.smart.Utility as LuceneSmartUtility
import org.apache.lucene.analysis.cn.smart.WordType as LuceneWordType
import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.morfologik.MorphosyntacticTagsAttributeImpl as LuceneMorphAttrImpl
import org.apache.lucene.analysis.phonetic.DaitchMokotoffSoundexFilterFactory as LuceneDMSFactory
import org.apache.lucene.analysis.phonetic.DoubleMetaphoneFilterFactory as LuceneDMFactory
import org.apache.lucene.analysis.phonetic.PhoneticFilterFactory as LucenePhoneticFactory
import org.apache.lucene.analysis.pl.PolishAnalyzer as LucenePolishAnalyzer
import org.apache.lucene.analysis.stempel.StempelPolishStemFilterFactory as LuceneStempelPolishFactory
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.util.AttributeFactory
import org.apache.lucene.util.ClasspathResourceLoader
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneAnalysisFactoriesParityTest {

    private fun collectTerms(ts: TokenStream): List<String> {
        val attr = ts.addAttribute(CharTermAttribute::class.java)
        val out = ArrayList<String>()
        ts.reset()
        while (ts.incrementToken()) {
            out.add(attr.toString())
        }
        ts.end()
        ts.close()
        return out
    }

    @Test
    fun phoneticFactoriesMatchLucene106() {
        val sample = "Stephenson Catherine Auerbach Mueller Schmitt"
        val encoders = listOf("DoubleMetaphone", "Metaphone", "Soundex", "RefinedSoundex", "Caverphone2", "ColognePhonetic", "Nysiis")
        for (enc in encoders) {
            for (inject in listOf("true", "false")) {
                val lFactory = LucenePhoneticFactory(mutableMapOf("encoder" to enc, "inject" to inject)).apply {
                    inform(ClasspathResourceLoader(javaClass))
                }
                val ws = WhitespaceTokenizer().apply { setReader(StringReader(sample)) }
                val expected = collectTerms(lFactory.create(ws))

                val kFactory = PhoneticFilterFactory(mapOf("encoder" to enc, "inject" to inject))
                val actual = kFactory.create().filter(WhitespaceAnalyzer.tokenize("f", sample)).map { it.term }
                assertEquals(expected, actual, "PhoneticFilterFactory mismatch for encoder=$enc inject=$inject")
            }
        }

        for (inject in listOf("true", "false")) {
            val lDm = LuceneDMFactory(mutableMapOf("inject" to inject, "maxCodeLength" to "5"))
            val wsDm = WhitespaceTokenizer().apply { setReader(StringReader(sample)) }
            val kDm = DoubleMetaphoneFilterFactory(mapOf("inject" to inject, "maxCodeLength" to "5"))
            assertEquals(
                collectTerms(lDm.create(wsDm)),
                kDm.create().filter(WhitespaceAnalyzer.tokenize("f", sample)).map { it.term },
            )

            val lDms = LuceneDMSFactory(mutableMapOf("inject" to inject))
            val wsDms = WhitespaceTokenizer().apply { setReader(StringReader(sample)) }
            val kDms = DaitchMokotoffSoundexFilterFactory(mapOf("inject" to inject))
            assertEquals(
                collectTerms(lDms.create(wsDms)),
                kDms.create().filter(WhitespaceAnalyzer.tokenize("f", sample)).map { it.term },
            )
        }
    }

    @Test
    fun morfologikSmartCnAndStempelFactoriesMatchLucene106() {
        // MorphosyntacticTagsAttributeImpl parity
        val lAttr = LuceneMorphAttrImpl()
        val kAttr = MorphosyntacticTagsAttributeImpl()
        lAttr.tags = listOf(StringBuilder("subst:sg"), StringBuilder("adj"))
        kAttr.setTags(listOf(StringBuilder("subst:sg"), StringBuilder("adj")))
        assertEquals(lAttr.clone().tags.map { it.toString() }, kAttr.clone().getTags()!!.map { it.toString() })

        // SmartCN constants & factory
        assertEquals(LuceneCharType.DELIMITER, CharType.DELIMITER)
        assertEquals(LuceneCharType.HANZI, CharType.HANZI)
        assertEquals(LuceneCharType.SURROGATE, CharType.SURROGATE)
        assertEquals(LuceneWordType.CHINESE_WORD, WordType.CHINESE_WORD)
        assertEquals(LuceneWordType.FULLWIDTH_NUMBER, WordType.FULLWIDTH_NUMBER)
        assertEquals(String(LuceneSmartUtility.START_CHAR_ARRAY), String(com.oddlyclever.kucene.analysis.cn.smart.Utility.START_CHAR_ARRAY))

        val lHmmFactory = LuceneHMMChineseTokenizerFactory(mutableMapOf())
        val lTok = lHmmFactory.create(AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY).apply { setReader(StringReader("abc 123")) }
        val kTok = HMMChineseTokenizerFactory().create()
        assertEquals(collectTerms(lTok), kTok.tokenize("f", "abc 123").map { it.term })

        // StempelPolishStemFilterFactory with Lucene default Polish stemmer table
        val tableBytes = LucenePolishAnalyzer::class.java
            .getResourceAsStream(LucenePolishAnalyzer.DEFAULT_STEMMER_FILE)!!
            .use { it.readBytes() }
        val trie = StempelStemmer.load(tableBytes)
        val polishWords = "samochodów domach szkołami piszę książkami"
        val lStempelFactory = LuceneStempelPolishFactory(mutableMapOf())
        val lStempelWs = WhitespaceTokenizer().apply { setReader(StringReader(polishWords)) }
        val expectedStems = collectTerms(lStempelFactory.create(lStempelWs))

        val kStempelFactory = StempelPolishStemFilterFactory(stemmerTable = trie)
        val actualStems = kStempelFactory.create().filter(WhitespaceAnalyzer.tokenize("f", polishWords)).map { it.term }
        assertEquals(expectedStems, actualStems)

        // Egothor Compile & DiffIt
        val compiledBytes = Compile.compileToBytes("-0M2LG", listOf("dom domach domu"))
        assertEquals("dom", StempelStemmer(compiledBytes).stem("domu"))
        assertEquals(1, DiffIt.get(0, "1111"))
    }
}
