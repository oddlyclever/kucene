package com.oddlyclever.kucene.analysis.icu.segmentation

import com.ibm.icu.impl.ICUBinary
import com.ibm.icu.lang.UCharacter
import com.ibm.icu.lang.UScript as LuceneUScript
import com.ibm.icu.util.BytesTrie
import com.ibm.icu.util.CharsTrie
import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.OffsetAttribute
import com.oddlyclever.kucene.TypeAttribute
import com.oddlyclever.kucene.analysis.icu.dictionaries.ICUWordDictionaries
import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionaries
import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionarySource
import com.oddlyclever.kucene.analysis.icu.tokenattributes.ScriptAttribute
import org.apache.lucene.analysis.icu.segmentation.DefaultICUTokenizerConfig as LuceneDefaultICUTokenizerConfig
import org.apache.lucene.analysis.icu.segmentation.ICUTokenizer as LuceneICUTokenizer
import org.apache.lucene.analysis.icu.tokenattributes.ScriptAttribute as LuceneScriptAttribute
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute as LuceneCharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute as LuceneOffsetAttribute
import org.apache.lucene.analysis.tokenattributes.TypeAttribute as LuceneTypeAttribute
import java.io.StringReader
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ICUTokenizerDictionaryParityTest {
    private data class Tok(
        val term: String,
        val start: Int,
        val end: Int,
        val type: String,
        val script: Int,
    )

    private inline fun withWordDictionaries(block: () -> Unit) {
        try {
            ICUWordDictionaries.install()
            block()
        } finally {
            ICUDictionaries.register(EMPTY_DICTIONARY_SOURCE)
        }
    }

    private fun runLucene(text: String, cjkAsWords: Boolean = true, myanmarAsWords: Boolean = true): List<Tok> {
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

    private fun runKucene(text: String, cjkAsWords: Boolean = true, myanmarAsWords: Boolean = true): List<Tok> {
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

    private fun assertParity(label: String, text: String, cjkAsWords: Boolean = true, myanmarAsWords: Boolean = true) {
        assertEquals(
            runLucene(text, cjkAsWords, myanmarAsWords),
            runKucene(text, cjkAsWords, myanmarAsWords),
            "Dictionary parity mismatch [$label]: ${text.take(80)}",
        )
    }

    @Test
    fun absentDictionaryRefusesEveryDictionaryScriptWithClearError() {
        ICUDictionaries.register(EMPTY_DICTIONARY_SOURCE)
        val tok = ICUTokenizer()
        val cases = listOf(
            "Thai" to "การที่ได้",
            "Lao" to "ພາສາລາວ",
            "Khmer" to "ផ្ទះស្កឹមស្កៃ",
            "Myanmar" to "သက်ဝင်လှုပ်ရှား",
            "Japanese" to "我是中国人",
            "Japanese" to "それはまだ実験段階にあります",
        )
        for ((expectedScriptName, text) in cases) {
            val err = assertFailsWith<UnsupportedOperationException>(
                "Expected UnsupportedOperationException naming $expectedScriptName for '$text'",
            ) {
                tok.tokenize("body", text)
            }
            assertTrue(
                err.message!!.contains(expectedScriptName),
                "Error '${err.message}' did not name $expectedScriptName",
            )
        }
    }

    @Test
    fun southeastAsianDictionaryParityAgainstLucene() = withWordDictionaries {
        val samples = listOf(
            "Thai" to "การที่ได้ต้องแสดงว่างานดี. แล้วเธอจะไปไหน? ๑๒๓๔",
            "Thai2" to "5_การที่ การ_ที่",
            "ThaiSuffix" to "ฯลฯ และ กกๆ",
            "Lao1" to "ກວ່າດອກ",
            "Lao2" to "ພາສາລາວ",
            "Khmer" to "ផ្ទះស្កឹមស្កៃបីបួនខ្នងនេះ",
            "MyanmarWords" to "သက်ဝင်လှုပ်ရှားစေပြီး",
            "Mixed" to "英 เบียร์ ビール ເບຍ abc ផ្ទះស្កឹមស្កៃ သက်ဝင်လှုပ်ရှားစေပြီး",
        )
        for ((label, text) in samples) {
            assertParity(label, text, cjkAsWords = true, myanmarAsWords = true)
            assertParity("$label (no-cjk)", text, cjkAsWords = false, myanmarAsWords = true)
        }
    }

    @Test
    fun cjkDictionaryParityAgainstLuceneTestICUTokenizerCJK() = withWordDictionaries {
        val samples = listOf(
            "SimpleChinese" to "我购买了道具和服装。",
            "TradChinese1" to "我購買了道具和服裝。",
            "TradChinese2" to "定義切分字串的基本單位是訂定分詞標準的首要工作",
            "ChineseNum1" to "９４８３",
            "ChineseNum2" to "院內分機９４８３。",
            "ChineseNum3" to "院內分機9483。",
            "SimpleJapanese" to "それはまだ実験段階にあります",
            "JapaneseEmoji" to "それはまだ実験段階にあります💩",
            "JapaneseTypes" to "仮名遣い カタカナ",
            "Korean" to "안녕하세요 한글입니다 훈민정음",
            "NonNfkcDecomp" to "か\u3099あ 漢\u3099字",
            "HalfwidthKata" to "ｱｲｳｴｵ ｶﾀｶﾅ",
            "CompatSquare" to "㌓カタカナコンピュータ ㍅㌓",
            "HanNonIdeographicAndIterationMarks" to "⺍啄 人々 々 ⺍ カタ_カタ",
        )
        for ((label, text) in samples) {
            assertParity(label, text, cjkAsWords = true, myanmarAsWords = true)
        }
        // Also verify Katakana dictionary splitting when cjkAsWords = false (`Default.brk` behavior)
        assertParity("KataDefaultBrk", "カタカナコンピュータ ㍅㌓", cjkAsWords = false, myanmarAsWords = false)
    }

    @Test
    fun randomizedMixedDictionaryAndNonDictionaryCorpusMatchesLucene() = withWordDictionaries {
        val pool = ArrayList<String>()
        // Include Thai, Lao, Khmer, Myanmar, CJK (Han/Hira/Kata), Hangul, Latin, Arabic, digits, marks
        for (cp in 0..0x2FFFF) {
            if (cp in 0xD800..0xDFFF) continue
            val sc = LuceneUScript.getScript(cp)
            val interesting = sc == LuceneUScript.THAI ||
                sc == LuceneUScript.LAO ||
                sc == LuceneUScript.KHMER ||
                sc == LuceneUScript.MYANMAR ||
                sc == LuceneUScript.HAN ||
                sc == LuceneUScript.HIRAGANA ||
                sc == LuceneUScript.KATAKANA ||
                sc == LuceneUScript.HANGUL ||
                sc == LuceneUScript.LATIN ||
                sc == LuceneUScript.ARABIC
            if (interesting && UCharacter.getType(cp) != 0) {
                if (sc != LuceneUScript.HAN || cp % 17 == 0) {
                    pool.add(String(Character.toChars(cp)))
                }
            }
        }
        val words = listOf(
            "การ", "ที่", "ได้", "พາສາ", "ລາວ", "ផ្ទះ", "ខ្នង", "သက်", "ဝင်",
            "中国", "日本", "カタカナ", "ひらがな", "実験", "テスト", "hello", "123", " ", "_", "💩",
        )
        val rng = Random(20261217)
        for (trial in 0 until 600) {
            val sb = StringBuilder()
            val len = 6 + rng.nextInt(40)
            repeat(len) {
                if (rng.nextInt(3) == 0) {
                    sb.append(words[rng.nextInt(words.size)])
                } else {
                    sb.append(pool[rng.nextInt(pool.size)])
                }
            }
            val text = sb.toString()
            assertParity("dict-random true #$trial", text, cjkAsWords = true, myanmarAsWords = true)
            assertParity("dict-random false #$trial", text, cjkAsWords = false, myanmarAsWords = false)
        }
    }

    @Test
    fun dictionaryWordSequenceParityAgainstLucene() = withWordDictionaries {
        val dictionaries = listOf(
            "thaidict.dict",
            "laodict.dict",
            "khmerdict.dict",
            "burmesedict.dict",
            "cjdict.dict",
        )
        val inserts = listOf("42", "2026", ".", ",", "-", "_", "abc", "test")
        val longTargets = listOf(
            Triple(2200, false, false),
            Triple(3500, true, false),
            Triple(4800, true, true),
        )

        for ((dictIndex, dictName) in dictionaries.withIndex()) {
            val words = enumerateDictWords(dictName)
            assertTrue(words.isNotEmpty(), "Expected non-empty word list for $dictName")
            val rng = Random(0x5EED_1000L + dictIndex)

            for (trial in 0 until 300) {
                val sb = StringBuilder()
                val wordCount = 5 + rng.nextInt(56)
                for (w in 0 until wordCount) {
                    if (w > 0 && rng.nextInt(10) == 0) {
                        sb.append(inserts[rng.nextInt(inserts.size)])
                    }
                    sb.append(words[rng.nextInt(words.size)])
                }
                assertParity("$dictName #$trial", sb.toString(), cjkAsWords = true, myanmarAsWords = true)
            }

            for ((idx, spec) in longTargets.withIndex()) {
                val (targetLen, allowInserts, allowSpaces) = spec
                val sb = StringBuilder(targetLen + 32)
                while (sb.length < targetLen) {
                    if (sb.isNotEmpty() && allowInserts && rng.nextInt(15) == 0) {
                        if (allowSpaces && rng.nextBoolean()) {
                            sb.append(' ')
                        } else {
                            sb.append(inserts[rng.nextInt(inserts.size)])
                        }
                    }
                    sb.append(words[rng.nextInt(words.size)])
                }
                assertParity("$dictName long-$idx", sb.toString(), cjkAsWords = true, myanmarAsWords = true)
            }
        }
    }

    private fun enumerateDictWords(dictResource: String): List<String> {
        val bb = ICUBinary.getRequiredData("brkitr/$dictResource")
        ICUBinary.readHeader(bb, 0x44696374, null)
        val idx = IntArray(8) { bb.getInt() }
        val offset = idx[0]
        val totalSize = idx[3]
        val trieType = idx[4] and 0x7
        val transformOffset = idx[5] and 0x001FFFFF
        val dataSize = totalSize - offset
        val words = ArrayList<String>()
        if (trieType == 0) {
            val bytes = ByteArray(dataSize)
            bb.get(bytes)
            val trie = BytesTrie(bytes, 0)
            for (entry in trie) {
                val sb = StringBuilder(entry.bytesLength())
                for (i in 0 until entry.bytesLength()) {
                    val b = entry.byteAt(i).toInt() and 0xFF
                    val cp = when (b) {
                        0xFF -> 0x200D
                        0xFE -> 0x200C
                        else -> b + transformOffset
                    }
                    sb.appendCodePoint(cp)
                }
                words.add(sb.toString())
            }
        } else {
            val numChars = dataSize / 2
            val chars = CharArray(numChars) { bb.getChar() }
            val trie = CharsTrie(String(chars), 0)
            for (entry in trie) {
                words.add(entry.chars.toString())
            }
        }
        return words
    }

    private companion object {
        val EMPTY_DICTIONARY_SOURCE = object : ICUDictionarySource {
            override fun dictionaryFile(key: String): ByteArray? = null
        }
    }
}
