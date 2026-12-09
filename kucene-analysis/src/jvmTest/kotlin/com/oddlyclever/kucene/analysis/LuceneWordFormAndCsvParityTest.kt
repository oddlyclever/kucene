package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.core.KeywordTokenizer as LuceneKeywordTokenizer
import org.apache.lucene.analysis.hunspell.Dictionary as LuceneHunspellDictionary
import org.apache.lucene.analysis.hunspell.WordFormGenerator as LuceneWordFormGenerator
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.util.CSVUtil as LuceneCSVUtil
import org.apache.lucene.store.ByteBuffersDirectory
import java.io.ByteArrayInputStream
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneWordFormAndCsvParityTest {
    @Test
    fun wordFormGeneratorAndCompressMatchLucene106() {
        val aff = """
            SET UTF-8
            NEEDAFFIX N
            FORBIDDENWORD X
            PFX U Y 1
            PFX U 0 un .
            SFX S Y 1
            SFX S 0 s [^s]
            SFX D Y 1
            SFX D 0 ed .
        """.trimIndent()
        val dic = """
            4
            work/USD
            walk/SD
            bound/NS
            jump
        """.trimIndent()

        val lDict = LuceneHunspellDictionary(
            ByteBuffersDirectory(),
            "hunspell",
            ByteArrayInputStream(aff.toByteArray(Charsets.UTF_8)),
            listOf(ByteArrayInputStream(dic.toByteArray(Charsets.UTF_8))),
            false,
        )
        val kDict = HunspellDictionary.fromStrings(aff, dic)

        val lGen = LuceneWordFormGenerator(lDict)
        val kGen = HunspellWordFormGenerator(kDict)

        for (root in listOf("work", "walk", "bound", "jump", "missing")) {
            val lWords = lGen.getAllWordForms(root) {}.map { it.word }.sorted()
            val kWords = kGen.getAllWordForms(root).map { it.word }.sorted()
            assertEquals(lWords, kWords, "getAllWordForms mismatch for '$root'")
        }

        val lAll = ArrayList<String>()
        lGen.generateAllSimpleWords({ lAll.add(it.word) }) {}
        val kAll = ArrayList<String>()
        kGen.generateAllSimpleWords({ kAll.add(it.word) })
        assertEquals(lAll.sorted(), kAll.sorted(), "generateAllSimpleWords mismatch")

        val lComp = lGen.compress(listOf("jump", "jumps", "jumped"), emptySet()) {}
        val kComp = kGen.compress(listOf("jump", "jumps", "jumped"), emptySet())
        assertNotNull(lComp)
        assertNotNull(kComp)
        assertEquals(
            lComp.entriesToEdit.map { "${it.stem}:${it.flags}" }.sorted(),
            kComp.entriesToEdit.map { "${it.root}:${it.flags}" }.sorted(),
        )
        assertEquals(
            lComp.entriesToAdd.map { "${it.stem}:${it.flags}" }.sorted(),
            kComp.entriesToAdd.map { "${it.root}:${it.flags}" }.sorted(),
        )
        assertEquals(lComp.extraGeneratedWords, kComp.extraGeneratedWords)
    }

    @Test
    fun csvUtilAndKeywordTokenizerMatchLucene106() {
        val csvSamples = listOf(
            "",
            "simple",
            "a,b,c",
            "\"quoted\",middle,\"two\"\"quotes\"",
            "\"a,b\",\"c,d\",\"tail\"",
            "broken,\"unclosed",
        )
        for (line in csvSamples) {
            assertContentEquals(LuceneCSVUtil.parse(line), CSVUtil.parse(line), "CSV parse mismatch for '$line'")
        }
        for (raw in listOf("", "plain", "has\"quote", "has,comma", "both,\"here")) {
            assertEquals(LuceneCSVUtil.quoteEscape(raw), CSVUtil.quoteEscape(raw), "CSV quoteEscape mismatch for '$raw'")
        }

        for (input in listOf("", "single token with spaces and 123!")) {
            val lt = LuceneKeywordTokenizer().apply { setReader(StringReader(input)) }
            val lOut = ArrayList<String>()
            lt.use { ts ->
                val attr = ts.addAttribute(CharTermAttribute::class.java)
                ts.reset()
                while (ts.incrementToken()) {
                    lOut.add(attr.toString())
                }
                ts.end()
            }
            val kOut = KeywordTokenizer().tokenize("f", input).map { it.term }
            assertEquals(lOut, kOut, "KeywordTokenizer mismatch for '$input'")
        }
    }
}
