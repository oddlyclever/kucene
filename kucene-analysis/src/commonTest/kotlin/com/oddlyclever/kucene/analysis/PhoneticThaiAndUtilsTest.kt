package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PhoneticThaiAndUtilsTest {
    @Test
    fun beiderMorseFilterSplitsPhoneticVariantsAtSamePosition() {
        val engine = BeiderMorseEngine { term, languages ->
            when {
                term == "dangelo" && languages == setOf("italian") -> "(anZelo|andZelo)-(danZelo|dandZelo)"
                term == "---" -> ""
                term == "smith" -> "smit|zmit"
                else -> term
            }
        }

        val bm = BeiderMorseFilter(engine, languages = setOf("italian"))
        val input = listOf(
            Token("dangelo", 0, 0, 7),
            Token("---", 1, 8, 11),
            Token("smith", 2, 12, 17),
        )
        assertEquals(
            listOf(
                Token("anZelo", 0, 0, 7),
                Token("andZelo", 0, 0, 7),
                Token("danZelo", 0, 0, 7),
                Token("dandZelo", 0, 0, 7),
                Token("---", 1, 8, 11),
                Token("smit", 2, 12, 17),
                Token("zmit", 2, 12, 17),
            ),
            bm.filter(input),
        )
    }

    @Test
    fun thaiTokenizerThaiAnalyzerScandinavianNormalizerDl4jAndSegmentingBase() {
        assertEquals(87, ThaiStopWords.size)
        assertTrue("และ" in ThaiStopWords)

        // Custom ThaiWordBreaker verifying longest-match userDictionary & suffix re-anchoring
        val customBreaker = ThaiWordBreaker { text ->
            when (text) {
                "กขคงจฉ" -> intArrayOf(0, 2, 4, 6)
                "งจฉ" -> intArrayOf(0, 1, 3)
                else -> intArrayOf(0, text.length)
            }
        }
        val tok = ThaiTokenizer(userDictionary = setOf("กขค"), wordBreaker = customBreaker)
        assertEquals(
            listOf(
                Token("กขค", 0, 0, 3),
                Token("ง", 1, 3, 4),
                Token("จฉ", 2, 4, 6),
            ),
            tok.tokenize("f", "กขคงจฉ"),
        )

        val thaiAnalyzer = ThaiAnalyzer()
        val raw = "ภาษา\u200Bไทย ๑๒๓ ดีๆ และ"
        val analyzed = thaiAnalyzer.tokenize("f", raw)
        assertEquals(listOf("ภาษาไทย", "123", "ดี", "ดี"), analyzed.map { it.term })
        assertEquals(0, analyzed[0].startOffset)
        assertEquals(8, analyzed[0].endOffset) // adjusted past removed \u200B
        assertEquals(9, analyzed[1].startOffset)

        // ScandinavianNormalizer
        val normAll = ScandinavianNormalizer()
        val buf = "blaa braed koel boog ÄÖäö".toCharArray()
        val newLen = normAll.processToken(buf, buf.size)
        assertEquals("blå bræd køl bøg ÆØæø", buf.concatToString(0, newLen))
        val normAaOnly = ScandinavianNormalizer(setOf(ScandinavianFolding.AA))
        assertEquals("blå braed boog", normAaOnly.normalize("blaa braed boog"))

        // Dl4jModelReader (plain and b64:)
        val plainSyn0 = "2 3\nking 3.0 4.0 0.0\nqueen 0.0 3.0 4.0\n"
        val plainModel = Dl4jModelReader.readSyn0(plainSyn0)
        assertEquals(2, plainModel.size)
        val kingVec = plainModel.vectorValue("king")!!
        assertTrue(abs(kingVec[0] - 0.6f) < 1e-5f)
        assertTrue(abs(kingVec[1] - 0.8f) < 1e-5f)

        // "b64:Y2F0" -> "cat", "b64:ZG9n" -> "dog"
        val b64Syn0 = "2 2\nb64:Y2F0 1.0 0.0\nb64:ZG9n 0.0 1.0\n"
        val b64Model = Dl4jModelReader.readSyn0(b64Syn0)
        assertEquals(2, b64Model.size)
        assertTrue(b64Model.vectorValue("dog") != null)
        assertTrue(b64Model.vectorValue("cat") != null)
        assertFailsWith<IllegalArgumentException> {
            Dl4jModelReader.readSyn0("1 3\nbad 1.0 2.0\n")
        }

        // SegmentingTokenizerBase
        val segTok = object : SegmentingTokenizerBase(
            SentenceBreaker { chars, off, len ->
                val str = chars.concatToString(off, off + len)
                val dot = str.indexOf('.')
                if (dot >= 0) intArrayOf(0, dot + 1, len) else intArrayOf(0, len)
            },
        ) {
            override fun tokenizeSentence(
                buffer: CharArray,
                sentenceStart: Int,
                sentenceEnd: Int,
                emit: (term: String, startOffset: Int, endOffset: Int) -> Unit,
            ) {
                var i = sentenceStart
                while (i < sentenceEnd) {
                    while (i < sentenceEnd && (buffer[i] == ' ' || buffer[i] == '.' || isSafeEnd(buffer[i]))) i++
                    val start = i
                    while (i < sentenceEnd && buffer[i].isLetterOrDigit()) i++
                    if (i > start) emit(buffer.concatToString(start, i), start, i)
                }
            }
        }
        assertEquals(
            listOf(
                Token("One", 0, 0, 3),
                Token("Two", 1, 5, 8),
            ),
            segTok.tokenize("f", "One. Two."),
        )
    }
}
