package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.de.GermanAnalyzer as LuceneGermanAnalyzer
import org.apache.lucene.analysis.en.EnglishAnalyzer as LuceneEnglishAnalyzer
import org.apache.lucene.analysis.es.SpanishAnalyzer as LuceneSpanishAnalyzer
import org.apache.lucene.analysis.fr.FrenchAnalyzer as LuceneFrenchAnalyzer
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.standard.StandardTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneUax29AndLanguagesCompatibilityTest {
    private val uaxSamples = listOf(
        "don't dog's O'Brien's cats'",
        "3.14 1,000.50 192.0.2.1 v1.2 1/2 foo:bar",
        "camelCase http_v2 snake_case_123 _leading trailing_",
        "U.S.A. e.g. Dr. Smith arrived.",
        "東京タワー こんにちは世界 한국어 테스트 ภาษาไทย",
        "🚀 launch 🇺🇸 flag 👨‍👩‍👧‍👦 family 1️⃣ keycap © ™",
        "   multiple   spaces\tand\nnewlines  ",
        "",
    )

    @Test
    fun uax29StandardTokenizerAndUnicodeStandardAnalyzerMatchLucene106() {
        val luceneTokAnalyzer = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents =
                TokenStreamComponents(StandardTokenizer())
        }
        luceneTokAnalyzer.use { lTok ->
            for (text in uaxSamples) {
                assertEquals(
                    tokenizeWithLucene(lTok, "body", text),
                    Uax29StandardTokenizer.tokenize("body", text),
                    "Uax29StandardTokenizer mismatch for <$text>",
                )
            }
        }

        LuceneStandardAnalyzer().use { lStd ->
            for (text in uaxSamples) {
                assertEquals(
                    tokenizeWithLucene(lStd, "body", text),
                    UnicodeStandardAnalyzer.tokenize("body", text),
                    "UnicodeStandardAnalyzer mismatch for <$text>",
                )
            }
        }
    }

    @Test
    fun englishFrenchGermanAndSpanishAnalyzersMatchLucene106() {
        val enSamples = listOf(
            "The dog's bone doesn't belong to O'Brien's cats.",
            "HTTP_v2 servers running faster queries and indices without stopping.",
        )
        LuceneEnglishAnalyzer().use { lEn ->
            assertMatchesAll(lEn, EnglishAnalyzer(), enSamples, "English")
        }

        val frSamples = listOf(
            "L'école d'ingénieurs jusqu'aujourd'hui: les étudiants travaillent sur les algorithmes numériques.",
            "Aux chevaux blancs, c'est l'arbre qu'il aime, mais ils finiront demain.",
            "La capitalisation et les réalisations informatiques.",
        )
        LuceneFrenchAnalyzer().use { lFr ->
            assertMatchesAll(lFr, FrenchAnalyzer(), frSamples, "French")
        }
        LuceneFrenchAnalyzer(LuceneFrenchAnalyzer.getDefaultStopSet(), CharArraySet(listOf("maisons"), false)).use { lFrExcl ->
            assertMatchesAll(
                lFrExcl,
                FrenchAnalyzer(stemExclusions = setOf("maisons")),
                listOf("Les grandes maisons bleues"),
                "French/exclusion",
            )
        }

        val deSamples = listOf(
            "Die großen Häuser in der Straße haben schöne Gärten und neue Bücher.",
            "Äpfel, Bäume, Löwen, Übergröße und Straßenbahn in München.",
            "Er arbeitet schneller und besser als andere Entwicklern.",
        )
        LuceneGermanAnalyzer().use { lDe ->
            assertMatchesAll(lDe, GermanAnalyzer(), deSamples, "German")
        }
        LuceneGermanAnalyzer(LuceneGermanAnalyzer.getDefaultStopSet(), CharArraySet(listOf("haeuser", "häuser", "hauser"), false)).use { lDeExcl ->
            assertMatchesAll(
                lDeExcl,
                GermanAnalyzer(stemExclusions = setOf("haeuser", "häuser", "hauser")),
                listOf("Große Häuser"),
                "German/exclusion",
            )
        }

        val esSamples = listOf(
            "Los desarrolladores escriben algoritmos rápidos para búsquedas textuales y documentos electrónicos.",
            "Las luces verdes, los lápices azules, árboles grandes y casas pequeñas.",
            "La organización española trabaja en soluciones técnicas modernas.",
        )
        LuceneSpanishAnalyzer().use { lEs ->
            assertMatchesAll(lEs, SpanishAnalyzer(), esSamples, "Spanish")
        }
        LuceneSpanishAnalyzer(LuceneSpanishAnalyzer.getDefaultStopSet(), CharArraySet(listOf("luces"), false)).use { lEsExcl ->
            assertMatchesAll(
                lEsExcl,
                SpanishAnalyzer(stemExclusions = setOf("luces")),
                listOf("Las luces rápidas"),
                "Spanish/exclusion",
            )
        }
    }

    @Test
    fun uax29MatchesLuceneOn2000RandomizedMixedScriptStrings() {
        val pool = listOf(
            // ASCII letters & digits
            "a", "b", "Z", "0", "1", "9",
            // Whitespace
            " ", "  ", "\t", "\n", "\r\n", "\u00A0", "\u200B",
            // Accented Latin, Cyrillic, Greek, Hebrew, Arabic, Devanagari
            "é", "ü", "ß", "ñ", "Ł",
            "ж", "Я", "α", "Ω",
            "א", "ב", "ש",
            "ع", "م", "٠", "٩",
            "क", "ा", "्",
            // Han, Hiragana, Katakana, Hangul, Complex context (Thai/Lao/Myanmar/Khmer)
            "中", "文", "日", "あ", "の", "ア", "カ", "ー", "한", "글", "ก", "ข", "ក",
            // Combining marks, format, extend, ZWJ, variation selectors, keycap mark
            "\u0301", "\u0308", "\u00AD", "\u200C", "\u200D", "\uFE0E", "\uFE0F", "\u20E3",
            // Word-boundary punctuation & connectors
            "'", "\u2019", "\"", ".", ",", ":", ";", "/", "_", "-", "+", "#", "*", "@", "!", "?", "(", ")",
            // Regional Indicators (isolated & paired)
            "\uD83C\uDDFA", "\uD83C\uDDF8", "\uD83C\uDDE8", "\uD83C\uDDE6", "\uD83C\uDDFA\uD83C\uDDF8",
            // Emoji & pictographs
            "🚀", "👨", "👩", "👧", "👦", "👍", "❤",
            "\uD83C\uDFFB", "\uD83C\uDFFF",
            "\u00A9", "\u00AE", "\u2122", "\u203C",
        )
        val rng = Random(20261206L)
        val luceneTokAnalyzer = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents =
                TokenStreamComponents(StandardTokenizer())
        }
        luceneTokAnalyzer.use { lTok ->
            val mismatches = ArrayList<String>()
            repeat(2_000) { idx ->
                val count = 1 + rng.nextInt(40)
                val sb = StringBuilder(count * 2)
                repeat(count) {
                    sb.append(pool[rng.nextInt(pool.size)])
                }
                val text = sb.toString()
                val expected = tokenizeWithLucene(lTok, "body", text)
                val actual = Uax29StandardTokenizer.tokenize("body", text)
                if (expected != actual) {
                    if (mismatches.size < 25) {
                        val escaped = text.codePoints().toArray().joinToString(" ") { "U+%04X".format(it) }
                        mismatches.add("case#$idx codePoints=[$escaped]\n  expected=$expected\n  actual  =$actual")
                    }
                }
            }
            assertEquals(emptyList<String>(), mismatches, "UAX#29 randomized parity mismatches (${mismatches.size} shown)")
        }
    }

    private fun assertMatchesAll(
        lAnalyzer: LuceneAnalyzer,
        kAnalyzer: Analyzer,
        samples: List<String>,
        label: String,
    ) {
        for (text in samples) {
            assertEquals(
                tokenizeWithLucene(lAnalyzer, "body", text),
                kAnalyzer.tokenize("body", text),
                "$label mismatch for <$text>",
            )
        }
    }

    private fun tokenizeWithLucene(
        analyzer: LuceneAnalyzer,
        field: String,
        text: String,
    ): List<Token> {
        val tokens = mutableListOf<Token>()
        analyzer.tokenStream(field, text).use { ts ->
            val termAttr = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
            val offsetAttr = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var position = -1
            while (ts.incrementToken()) {
                position += posIncAttr.positionIncrement
                tokens.add(
                    Token(
                        term = termAttr.toString(),
                        position = position,
                        startOffset = offsetAttr.startOffset(),
                        endOffset = offsetAttr.endOffset(),
                    ),
                )
            }
            ts.end()
        }
        return tokens
    }
}
