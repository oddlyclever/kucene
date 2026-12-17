package com.oddlyclever.kucene.analysis.icu

import com.ibm.icu.text.Transliterator as IcuTransliterator
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.icu.dictionaries.ICUWordDictionaries
import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionaries
import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionarySource
import com.oddlyclever.kucene.analysis.icu.translit.ICUTransliterationRules
import com.oddlyclever.kucene.analysis.icu.translit.ICUTransliterators
import com.oddlyclever.kucene.analysis.icu.translit.Transliterator
import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.icu.ICUTransformFilter as LuceneICUTransformFilter
import org.apache.lucene.analysis.icu.ICUTransformFilterFactory as LuceneICUTransformFilterFactory
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import java.io.StringReader
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Full Stage B parity verification against ICU4J 77.1 and Apache Lucene 10.6.0 with
 * [ICUTransliterationRules.install] registered.
 */
class ICUTransformParityTest {
    private inline fun withTranslitRules(block: () -> Unit) {
        try {
            ICUTransliterationRules.install()
            ICUWordDictionaries.install()
            block()
        } finally {
            ICUTransliterators.clear()
            ICUDictionaries.register(EMPTY_DICT)
        }
    }

    private fun runLuceneFactory(id: String, direction: String, input: String): List<String> {
        val tok = WhitespaceTokenizer()
        tok.setReader(StringReader(input))
        val factory = LuceneICUTransformFilterFactory(mutableMapOf("id" to id, "direction" to direction))
        val ts = factory.create(tok)
        val term = ts.addAttribute(CharTermAttribute::class.java)
        val out = ArrayList<String>()
        ts.reset()
        while (ts.incrementToken()) out.add(term.toString())
        ts.end()
        ts.close()
        return out
    }

    private fun runKuceneFactory(id: String, direction: String, input: String): List<String> {
        val tokens = input.split(' ').filter { it.isNotEmpty() }.map { Token(it, 0, 0, it.length) }
        val factory = ICUTransformFilterFactory(mapOf("id" to id, "direction" to direction))
        return factory.create().filter(tokens).map { it.term }
    }

    private fun assertIdParity(id: String, input: String, dir: Int = Transliterator.FORWARD) {
        val icuDir = if (dir == Transliterator.FORWARD) IcuTransliterator.FORWARD else IcuTransliterator.REVERSE
        val expected = IcuTransliterator.getInstance(id, icuDir).transliterate(input)
        val actual = Transliterator.getInstance(id, dir).transliterate(input)
        assertEquals(expected, actual, "Transliterator parity mismatch [$id dir=$dir]: ${input.take(80)}")
    }

    @Test
    fun luceneTestSuiteAndCommonSearchIdsMatchIcu4j() = withTranslitRules {
        // TestICUTransformFilter & TestICUTransformFilterFactory core cases
        assertIdParity("Traditional-Simplified", "簡化字 繁體中文 定義切分字串的基本單位")
        assertIdParity("Simplified-Traditional", "简化字 中国")
        assertIdParity("Katakana-Hiragana", "ヒラガナ カタカナ コンピュータ")
        assertIdParity("Hiragana-Katakana", "ひらがな かたかな")
        assertIdParity("Fullwidth-Halfwidth", "アルアノリウ ＡＢＣ１２３　！")
        assertIdParity("Halfwidth-Fullwidth", "ｱﾙｱﾉﾘｳ ABC123 !")
        assertIdParity("Latin-ASCII", "Café Æther ßeta Œuvre naïve Đuro Łukasz — “hi”")
        assertIdParity("Han-Latin", "中国 日本語 漢字")
        assertIdParity("Traditional-Simplified; CaseFold", "ABCDE 簡化字")
        assertIdParity("Any-Latin", "Αλφαβητικός Κατάλογος Российская Федерация 簡化字 ヒラガナ 서울")
        assertIdParity("Any-Latin; NFD; [:Nonspacing Mark:] Remove", "Αλφαβητικός Κατάλογος")
        assertIdParity("Cyrillic-Latin", "Российская Федерация")
        assertIdParity("Cyrillic-Latin", "Rossijskaâ Federaciâ", Transliterator.REVERSE)
        assertIdParity("Greek-Latin", "Αλφαβητικός Κατάλογος")
        assertIdParity("Greek-Latin/UNGEGN", "Αθήνα Θεσσαλονίκη")
        assertIdParity("Serbian-Latin/BGN", "Београд Србија")
        assertIdParity("Russian-Latin/BGN", "Москва Санкт-Петербург")
        assertIdParity("Arabic-Latin", "مرحبا بكم في القاهرة")
        assertIdParity("Hebrew-Latin", "שלום עולם ירושלים")
        assertIdParity("Devanagari-Latin", "नमस्ते दुनिया भारत")
        assertIdParity("Hangul-Latin", "안녕하세요 한글입니다")
        assertIdParity("Thai-Latin", "ประเทศไทย ภาษาไทย")
        assertIdParity("Any-Name", "A 0 가 一 \uD83D\uDCA9")
        assertIdParity("Name-Any", "\\N{LATIN CAPITAL LETTER A} \\N{HANGUL SYLLABLE GA} \\N{CJK UNIFIED IDEOGRAPH-4E00}")

        // Property expressions and \N escapes using the installed Unicode names table
        assertEquals(listOf('A'.code, 'A'.code), UnicodeSet("[:Name=LATIN CAPITAL LETTER A:]").toRanges().toList())
        assertEquals(listOf(0xAC00, 0xAC00), UnicodeSet("[:Name=HANGUL SYLLABLE GA:]").toRanges().toList())
        assertEquals(listOf(0x4E00, 0x4E00), UnicodeSet("[:Name=CJK UNIFIED IDEOGRAPH-4E00:]").toRanges().toList())
        assertTrue(UnicodeSet("[\\N{SPACE}]").contains(' '.code))

        // Direct Lucene ICUTransformFilter & ICUTransformFilterFactory comparison
        assertEquals(
            runLuceneFactory("Traditional-Simplified", "forward", "簡化字 繁體中文"),
            runKuceneFactory("Traditional-Simplified", "forward", "簡化字 繁體中文"),
        )
        assertEquals(
            runLuceneFactory("Cyrillic-Latin", "forward", "Российская Федерация"),
            runKuceneFactory("Cyrillic-Latin", "forward", "Российская Федерация"),
        )
        assertEquals(
            runLuceneFactory("Cyrillic-Latin", "reverse", "Rossijskaâ Federaciâ"),
            runKuceneFactory("Cyrillic-Latin", "reverse", "Rossijskaâ Federaciâ"),
        )
    }

    @Test
    fun randomizedMultiScriptCorpusMatchesIcu4j() = withTranslitRules {
        val snippets = listOf(
            "abc", "XYZ", "Café", "naïve", "Æther", "ß", "Đuro",
            "Αθήνα", "Κατάλογος", "Москва", "Федерация", "Србија",
            "簡化字", "繁體", "中国", "日本", "ヒラガナ", "ひら", "ｱﾙｱ", "ＡＢＣ",
            "한국", "안", "שלום", "مرحبا", "नमस्ते", "ไทย", "123", "-", " ", "\uD83D\uDCA9",
        )
        val ids = listOf(
            "Any-Latin" to Transliterator.FORWARD,
            "Latin-ASCII" to Transliterator.FORWARD,
            "Traditional-Simplified" to Transliterator.FORWARD,
            "Fullwidth-Halfwidth" to Transliterator.FORWARD,
            "Katakana-Hiragana" to Transliterator.FORWARD,
            "Cyrillic-Latin" to Transliterator.FORWARD,
            "Cyrillic-Latin" to Transliterator.REVERSE,
            "Greek-Latin" to Transliterator.FORWARD,
            "Han-Latin" to Transliterator.FORWARD,
        )
        val rng = Random(20261218L)
        for (trial in 0 until 300) {
            val sb = StringBuilder()
            repeat(5 + rng.nextInt(15)) {
                sb.append(snippets[rng.nextInt(snippets.size)])
            }
            val text = sb.toString()
            val (id, dir) = ids[trial % ids.size]
            assertIdParity("$id #$trial", idInput = text, idToUse = id, dir = dir)
        }
    }

    @Test
    fun allPublicIcuRuleIdsCompileAndMatchIcu4j() = withTranslitRules {
        val sample = buildString {
            append("ABC abc Café Æther ßeta 123 .,!? - ")
            append("Αθήνα αβγ Российская Москва Србија ")
            append("مرحبا القاهرة שלום ירושלים नमस्ते भारत ")
            append("中国 日本語 漢字 簡化字 繁體 ヒラガナ ひらがな ｱﾙｱ ＡＢＣ ")
            append("한국어 서울 ภาษาไทย ประเทศไทย Հայաստան საქართველო ")
            append("ኢትዮጵያ বাংলা தமிழ் తెలుగు ಕನ್ನಡ മലയാളം ")
            append("ગુજરાતી ਪੰਜਾਬੀ ଓଡ଼ିଆ සිංහල မြန်မာ ខ្មែរ ລາວ ")
            append("ܫܠܡܐ ދިވެހި")
        }
        val mismatches = ArrayList<String>()
        val publicIds = ICUTransliterationRules.availableRuleIDs().sorted()
        assertTrue(publicIds.size >= 500, "Expected >= 500 public ICU IDs, found ${publicIds.size}")
        for (id in publicIds) {
            val expected = try {
                IcuTransliterator.getInstance(id).transliterate(sample)
            } catch (_: Throwable) {
                continue
            }
            val actual = try {
                Transliterator.getInstance(id).transliterate(sample)
            } catch (t: Throwable) {
                mismatches.add("$id: THREW ${t::class.simpleName}: ${t.message}")
                continue
            }
            if (expected != actual) {
                mismatches.add("$id: expected='${expected.take(120)}' actual='${actual.take(120)}'")
            }
        }
        assertTrue(
            mismatches.isEmpty(),
            "Mismatches in ${mismatches.size}/${publicIds.size} public IDs:\n" + mismatches.take(30).joinToString("\n"),
        )
    }

    private fun assertIdParity(label: String, idInput: String, idToUse: String, dir: Int) {
        val icuDir = if (dir == Transliterator.FORWARD) IcuTransliterator.FORWARD else IcuTransliterator.REVERSE
        val expected = IcuTransliterator.getInstance(idToUse, icuDir).transliterate(idInput)
        val actual = Transliterator.getInstance(idToUse, dir).transliterate(idInput)
        assertEquals(expected, actual, "Mismatch [$label]: $idInput")
    }

    private companion object {
        val EMPTY_DICT = object : ICUDictionarySource {
            override fun dictionaryFile(key: String): ByteArray? = null
        }
    }
}
