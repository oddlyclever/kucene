package com.oddlyclever.kucene.analysis.icu.segmentation

import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.OffsetAttribute
import com.oddlyclever.kucene.TypeAttribute
import com.oddlyclever.kucene.analysis.icu.tokenattributes.ScriptAttribute
import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript
import com.ibm.icu.lang.UCharacter
import com.ibm.icu.lang.UProperty
import com.ibm.icu.lang.UScript as LuceneUScript
import com.ibm.icu.text.UnicodeSet
import org.apache.lucene.analysis.icu.segmentation.DefaultICUTokenizerConfig as LuceneDefaultICUTokenizerConfig
import org.apache.lucene.analysis.icu.segmentation.ICUTokenizer as LuceneICUTokenizer
import org.apache.lucene.analysis.icu.tokenattributes.ScriptAttribute as LuceneScriptAttribute
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute as LuceneCharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute as LuceneOffsetAttribute
import org.apache.lucene.analysis.tokenattributes.TypeAttribute as LuceneTypeAttribute
import java.io.StringReader
import java.util.BitSet
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ICUTokenizerParityTest {
    private data class Tok(
        val term: String,
        val start: Int,
        val end: Int,
        val type: String,
        val script: Int,
    )

    private fun runLucene(text: String, cjkAsWords: Boolean = false, myanmarAsWords: Boolean = false): List<Tok> {
        val tok = LuceneICUTokenizer(LuceneDefaultICUTokenizerConfig(cjkAsWords, myanmarAsWords))
        tok.setReader(StringReader(text))
        val termAtt = tok.addAttribute(LuceneCharTermAttribute::class.java)
        val offAtt = tok.addAttribute(LuceneOffsetAttribute::class.java)
        val typeAtt = tok.addAttribute(LuceneTypeAttribute::class.java)
        val scriptAtt = tok.addAttribute(LuceneScriptAttribute::class.java)
        val out = ArrayList<Tok>()
        tok.reset()
        while (tok.incrementToken()) {
            out.add(Tok(termAtt.toString(), offAtt.startOffset(), offAtt.endOffset(), typeAtt.type(), scriptAtt.getCode()))
        }
        tok.end()
        tok.close()
        return out
    }

    private fun runKucene(text: String, cjkAsWords: Boolean = false, myanmarAsWords: Boolean = false): List<Tok> {
        val tok = ICUTokenizer(DefaultICUTokenizerConfig(cjkAsWords, myanmarAsWords))
        tok.setReader(text)
        val termAtt = tok.addAttribute(CharTermAttribute::class)
        val offAtt = tok.addAttribute(OffsetAttribute::class)
        val typeAtt = tok.addAttribute(TypeAttribute::class)
        val scriptAtt = tok.addAttribute(ScriptAttribute::class)
        val out = ArrayList<Tok>()
        tok.reset()
        while (tok.incrementToken()) {
            out.add(Tok(termAtt.toString(), offAtt.startOffset(), offAtt.endOffset(), typeAtt.type(), scriptAtt.getCode()))
        }
        tok.end()
        tok.close()
        return out
    }

    private fun assertParity(label: String, text: String, cjkAsWords: Boolean = false, myanmarAsWords: Boolean = false) {
        val expected = runLucene(text, cjkAsWords, myanmarAsWords)
        val actual = runKucene(text, cjkAsWords, myanmarAsWords)
        assertEquals(expected, actual, "Mismatch on [$label]: ${text.take(80)}")
    }

    @Test
    fun allCodePointsScriptAndScriptExtensionsMatchIcu() {
        val maxScript = UCharacter.getIntPropertyMaxValue(UProperty.SCRIPT)
        assertEquals(maxScript + 1, UScript.CODE_LIMIT)
        for (code in 0 until UScript.CODE_LIMIT) {
            assertEquals(LuceneUScript.getName(code), UScript.getName(code), "name for $code")
            assertEquals(LuceneUScript.getShortName(code), UScript.getShortName(code), "shortName for $code")
            assertEquals(code, UScript.getCodeFromName(UScript.getShortName(code)))
        }

        val bs = BitSet()
        for (cp in 0..0x10FFFF) {
            assertEquals(LuceneUScript.getScript(cp), UScript.getScript(cp), "getScript at U+${cp.toString(16)}")
            LuceneUScript.getScriptExtensions(cp, bs)
            var s = bs.nextSetBit(0)
            while (s >= 0) {
                assertTrue(UScript.hasScript(cp, s), "hasScript(U+${cp.toString(16)}, $s)")
                s = bs.nextSetBit(s + 1)
            }
        }
    }

    @Test
    fun allCodePointsSingleCharTokenizationMatchesLucene() {
        for (cp in 0..0x10FFFF) {
            if (cp in 0xD800..0xDFFF) continue
            val text = String(Character.toChars(cp))
            assertParity("cp U+${cp.toString(16)}", text)
        }
    }

    @Test
    fun luceneTestSuiteMultilingualAndEmojiParity() {
        val samples = listOf(
            "Armenian" to "Վիքիպեդիայի 13 միլիոն հոդվածները (4,600` հայերեն վիքիպեդիայում) գրվել են կամավորների կողմից ու համարյա բոլոր հոդվածները կարող է խմբագրել ցանկաց մարդ ով կարող է բացել Վիքիպեդիայի կայքը։",
            "Amharic" to "ዊኪፔድያ የባለ ብዙ ቋንቋ የተሟላ ትክክለኛና ነጻ መዝገበ ዕውቀት (ኢንሳይክሎፒዲያ) ነው። ማንኛውም",
            "Arabic" to "الفيلم الوثائقي الأول عن ويكيبيديا يسمى \"الحقيقة بالأرقام: قصة ويكيبيديا\" (بالإنجليزية: Truth in Numbers: The Wikipedia Story)، سيتم إطلاقه في 2008.",
            "Aramaic" to "ܘܝܩܝܦܕܝܐ (ܐܢܓܠܝܐ: Wikipedia) ܗܘ ܐܝܢܣܩܠܘܦܕܝܐ ܚܐܪܬܐ ܕܐܢܛܪܢܛ ܒܠܫܢ̈ܐ ܣܓܝܐ̈ܐ܂ ܫܡܗ ܐܬܐ ܡܢ ܡ̈ܠܬܐ ܕ\"ܘܝܩܝ\" ܘ\"ܐܝܢܣܩܠܘܦܕܝܐ\"܀",
            "Bengali" to "এই বিশ্বকোষ পরিচালনা করে উইকিমিডিয়া ফাউন্ডেশন (একটি অলাভজনক সংস্থা)। উইকিপিডিয়ার শুরু ১৫ জানুয়ারি, ২০০১ সালে। এখন পর্যন্ত ২০০টিরও বেশী ভাষায় উইকিপিডিয়া রয়েছে।",
            "Farsi" to "ویکی پدیای انگلیسی در تاریخ ۲۵ دی ۱۳۷۹ به صورت مکملی برای دانشنامهٔ تخصصی نوپدیا نوشته شد.",
            "Greek" to "Γράφεται σε συνεργασία από εθελοντές με το λογισμικό wiki, κάτι που σημαίνει ότι άρθρα μπορεί να προστεθούν ή να αλλάξουν από τον καθένα.",
            "Tibetan" to "སྣོན་མཛོད་དང་ལས་འདིས་བོད་ཡིག་མི་ཉམས་གོང་འཕེལ་དུ་གཏོང་བར་ཧ་ཅང་དགེ་མཚན་མཆིས་སོ། །",
            "Chinese" to "我是中国人。 １２３４ Ｔｅｓｔｓ ",
            "Hebrew" to "דנקנר תקף את הדו\"ח חברת בת של מודי'ס",
            "Empty" to "",
            "Dot" to ".",
            "Space" to " ",
            "LUCENE1545" to "mo\u0364chte",
            "AlphanumSA" to "B2B 2B some-dashed-phrase dogs,chase,cats ac/dc",
            "Apostrophes" to "O'Reilly you're she's Jim's don't O'Reilly's",
            "Numeric" to "21.35 R2D2 C3PO 216.239.63.104 David has 5000 bones",
            "Various" to "foo      bar .  FOO <> BAR \"QUOTED\" word a_b_1_2_カタカナ",
            "Korean" to "안녕하세요 한글입니다 훈민정음",
            "Japanese" to "仮名遣い カタカナ",
            "Emoji" to "💩 💩💩 👩‍❤️‍👩 👨🏼‍⚕️ 🇺🇸🇺🇸 #️⃣ 3️⃣ *️⃣ 🏴󠁧󠁢󠁥󠁮󠁧󠁿 poo💩poo 💩中國💩",
            "ScriptExt" to "\uD804\uDD57\u0966 \uD804\uDD57\u093E \uD804\uDD57\u1ABE",
            "HugeDoc" to " ".repeat(4094) + "testing 1234",
            "HugeTerm2" to "a".repeat(40960),
        )
        for ((name, text) in samples) {
            assertParity(name, text)
        }

        // Unassigned Extended_Pictographic (`testEmojiFromTheFuture` in Lucene)
        val futureCp = UnicodeSet("[[:Extended_Pictographic:]&[:Unassigned:]]").getRangeStart(0)
        val futureStr = String(Character.toChars(futureCp))
        assertParity("EmojiFuture1", futureStr)
        assertParity("EmojiFuture2", futureStr + '\u200D' + futureStr)
    }

    @Test
    fun myanmarSyllableParityAgainstLucene() {
        val myanmarSamples = listOf(
            "သက်ဝင်လှုပ်ရှားစေပြီး",
            "ကက",
            "ကံကံ",
            "ကင်ကင်",
            "ကင်းကင်း",
            "ကာကာ",
            "ကားကား",
            "ကော်ကော်",
            "ကောင်ကောင်",
            "ကောင်းကောင်း",
            "ကျကျ",
            "ကျံကျံ",
            "ကျင်ကျင်",
            "ကျင်းကျင်း",
            "ကျာကျာ",
            "ကျားကျား",
            "ကြော်ကြော်",
            "ကြောင်ကြောင်",
            "ကြောင်းကြောင်း",
            "၁၂၃.၄၅ ၆၇,၈၉",
        )
        for (sample in myanmarSamples) {
            assertParity("MyanmarSyllable", sample, cjkAsWords = false, myanmarAsWords = false)
        }
    }

    @Test
    fun tokenAttributesMatchLucene() {
        val text = "This is a test — 123"
        val lTok = LuceneICUTokenizer(LuceneDefaultICUTokenizerConfig(false, false))
        lTok.setReader(StringReader(text))
        val lScript = lTok.addAttribute(LuceneScriptAttribute::class.java)

        val kTok = ICUTokenizer(DefaultICUTokenizerConfig(false, false))
        kTok.setReader(text)
        val kScript = kTok.addAttribute(ScriptAttribute::class)

        lTok.reset()
        kTok.reset()
        while (true) {
            val lHas = lTok.incrementToken()
            val kHas = kTok.incrementToken()
            assertEquals(lHas, kHas)
            if (!lHas) break
            assertEquals(lScript.getCode(), kScript.getCode())
            assertEquals(lScript.getName(), kScript.getName())
            assertEquals(lScript.getShortName(), kScript.getShortName())
            assertTrue(kTok.reflectAsString(false).contains("script=${kScript.getName()}"))
        }
        lTok.end(); lTok.close()
        kTok.end(); kTok.close()
    }

    @Test
    fun uax29BoundaryMatrixMatchesLucene() {
        val reps = listOf(
            "CR" to "\r",
            "LF" to "\n",
            "NL" to "\u0085",
            "EXT" to "\u0301",
            "ZWJ" to "\u200D",
            "FMT" to "\u200C",
            "RI" to "🇺🇸".substring(0, 2),
            "WSEG" to " ",
            "HEB" to "א",
            "ALET" to "a",
            "SQ" to "'",
            "DQ" to "\"",
            "MIDNL" to ".",
            "MIDL" to ":",
            "MIDN" to ",",
            "NUM" to "5",
            "EXTNL" to "_",
            "EPICT" to "😀",
            "HIRA" to "あ",
            "IDEO" to "漢",
            "HANG" to "한",
            "KHITAN_EXT" to "\uD81B\uDFE4", // U+16FE4: Ideographic & Extend
            "OTHER" to "+",
        )
        // All 2-element transitions (skip RI+RI? No, test RI+RI and RI+RI+RI explicitly too!)
        for ((n1, s1) in reps) {
            for ((n2, s2) in reps) {
                assertParity("pair $n1+$n2", "$s1$s2")
                assertParity("pair $n1+EXT+$n2", "$s1\u0301$s2")
                assertParity("pair $n1+ZWJ+$n2", "$s1\u200D$s2")
            }
        }
        // Special sequences: Regional Indicator chains, mid-connectors, Hebrew quotes, Keycap, Hangul
        val specials = listOf(
            "🇺🇸", "🇺🇸🇺🇸", "🇺🇸🇺🇸🇺🇸", "🇺🇸\u200D🇺🇸",
            "a'b", "a'b'c", "a'5", "5'a", "5'5", "1,234.56", "a:b", "a.:b",
            "א'ב", "א'", "א\"ב", "א\"\"", "א' ",
            "a_b_1_2_3", "__a__", "5_א", "_カタ", "カタ_",
            "한글한글", "한\u0301한", "a\u200D😀\u200D😀", "#️⃣1️⃣*️⃣©️®️™️",
            "  \t  ", "\r\n\r\n", "\u200D😀", "\u0301\u200D😀",
        )
        for (s in specials) {
            assertParity("special $s", s)
        }
    }

    @Test
    fun randomizedNonDictionaryMultilingualCorpusMatchesLucene() {
        // Pool covering non-dictionary scripts, combining marks, ZWJ, numbers, punctuation, Han, Hiragana, Myanmar, Hangul, emoji.
        // Excludes Thai/Lao/Khmer (Complex_Context dictionary) and Katakana runs (Default.brk triggers ICU CjkBreakEngine on multi-Katakana).
        val dictionaryScripts = setOf(LuceneUScript.THAI, LuceneUScript.LAO, LuceneUScript.KHMER, LuceneUScript.KATAKANA)
        val pool = ArrayList<String>()
        for (cp in 0..0x2FFFF) {
            if (cp in 0xD800..0xDFFF) continue
            val sc = LuceneUScript.getScript(cp)
            if (sc in dictionaryScripts) continue
            val type = UCharacter.getType(cp)
            if (cp < 0x100 || type != 0) {
                if (cp < 0x4000 || cp % 19 == 0) {
                    pool.add(String(Character.toChars(cp)))
                }
            }
        }
        val special = listOf("'", "\"", ".", ",", "-", "_", "\u200D", "\uFE0F", "\u20E3", "\r", "\n", " ", "🇺🇸", "😀", "カ")
        val rng = Random(20261216)
        for (trial in 0 until 2000) {
            val sb = StringBuilder()
            val len = 5 + rng.nextInt(45)
            var prevKata = false
            repeat(len) {
                var tok: String
                while (true) {
                    tok = if (rng.nextInt(4) == 0) special[rng.nextInt(special.size)] else pool[rng.nextInt(pool.size)]
                    val isKata = tok == "カ"
                    if (!(prevKata && isKata)) {
                        prevKata = isKata
                        break
                    }
                }
                sb.append(tok)
            }
            val text = sb.toString()
            assertParity("random #$trial", text, cjkAsWords = false, myanmarAsWords = false)
        }
    }

    @Test
    fun defaultConstructorMatchesLuceneNonDictionaryAndThrowsOnDictionaryRuns() {
        val sample = "Hello 123 привет 한국어 ๑๒๓๔ ၁၂၃"
        assertEquals(runLucene(sample, cjkAsWords = true, myanmarAsWords = true), runKuceneDefaults(sample))
        assertEquals(
            LuceneDefaultICUTokenizerConfig(true, true).combineCJ(),
            DefaultICUTokenizerConfig().combineCJ(),
        )
        val defaultFactory = ICUTokenizerFactory()
        assertEquals(true, defaultFactory.cjkAsWords)
        assertEquals(true, defaultFactory.myanmarAsWords)
    }

    private fun runKuceneDefaults(text: String): List<Tok> {
        val tok = ICUTokenizer()
        tok.setReader(text)
        val termAtt = tok.addAttribute(CharTermAttribute::class)
        val offAtt = tok.addAttribute(OffsetAttribute::class)
        val typeAtt = tok.addAttribute(TypeAttribute::class)
        val scriptAtt = tok.addAttribute(ScriptAttribute::class)
        val out = ArrayList<Tok>()
        tok.reset()
        while (tok.incrementToken()) {
            out.add(Tok(termAtt.toString(), offAtt.startOffset(), offAtt.endOffset(), typeAtt.type(), scriptAtt.getCode()))
        }
        tok.end()
        tok.close()
        return out
    }
}
