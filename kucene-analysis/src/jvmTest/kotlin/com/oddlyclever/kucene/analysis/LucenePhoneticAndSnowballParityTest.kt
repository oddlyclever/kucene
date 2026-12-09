package com.oddlyclever.kucene.analysis

import org.apache.commons.codec.language.Caverphone1 as CodecCaverphone1
import org.apache.commons.codec.language.Caverphone2 as CodecCaverphone2
import org.apache.commons.codec.language.MatchRatingApproachEncoder as CodecMRA
import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.snowball.SnowballFilter as LuceneSnowballFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LucenePhoneticAndSnowballParityTest {
    @Test
    fun caverphone1Caverphone2AndMatchRatingApproachMatchCommonsCodec() {
        val names = listOf(
            "", " ", "A", "Lee", "Thompson", "Thomson", "Stevenson", "Stephenson",
            "Karin", "Catherine", "Kathryn", "Smith", "Smythe", "Byrne", "O'Connor",
            "Müller", "François", "Coughlin", "Rough", "Tough", "Enough", "Trough",
            "Gnome", "Dumb", "Wright", "knight", "Philipp", "Schmitt", "Zack",
            "Williams", "MacDonald", "McDonald", "Jillian", "Gillian", "Hannah",
            "Alexander", "Christopher", "Elizabeth", "Montgomery", "Schwarzenegger",
        )

        val lCav1 = CodecCaverphone1()
        val kCav1 = Caverphone1()
        val lCav2 = CodecCaverphone2()
        val kCav2 = Caverphone2()
        val lMra = CodecMRA()
        val kMra = MatchRatingApproachEncoder()

        for (n in names) {
            assertEquals(lCav1.encode(n), kCav1.encode(n), "Caverphone1 mismatch for '$n'")
            assertEquals(lCav2.encode(n), kCav2.encode(n), "Caverphone2 mismatch for '$n'")
            assertEquals(lMra.encode(n), kMra.encode(n), "MatchRatingApproach encode mismatch for '$n'")
        }

        val pairs = listOf(
            "Smith" to "Smythe",
            "Catherine" to "Kathryn",
            "Stephen" to "Steven",
            "Byrne" to "Boern",
            "Al" to "Ed",
            "O'Neill" to "ONeill",
            "Alexander" to "Aleksander",
            "Smith" to "Jones",
            "" to "Smith",
            "A" to "B",
        )
        for ((a, b) in pairs) {
            assertEquals(lMra.isEncodeEquals(a, b), kMra.isEncodeEquals(a, b), "MRA pair mismatch ($a, $b)")
        }
    }

    @Test
    fun snowballFilterMatchesLucene106AcrossLanguages() {
        val cases = mapOf(
            "English" to listOf(
                "skis", "skies", "dying", "lying", "tying", "idly", "gently", "ugly", "early", "only",
                "singly", "sky", "news", "howe", "atlas", "cosmos", "bias", "andes", "inning", "outing",
                "canning", "herring", "earring", "proceed", "exceed", "succeed", "generously", "communism",
                "nationalism", "rationalize", "conditional", "organisational", "effective", "electricity",
                "comfortably", "happiness", "joyous", "hopped", "hopping", "knack", "yonder", "youth",
                "can't", "don't", "O'Brien's", "cat's", "cats'", "dogs", "churches", "boxes", "cries",
            ),
            "German" to listOf(
                "äpfel", "österreich", "über", "schöner", "schönsten", "häuser", "bücher", "straßen",
                "größe", "wissen", "systeme", "künstliche", "freundlichkeit", "verständigung",
                "lehrerinnen", "arbeiter", "kleinen", "großes", "geordneten", "trinkst", "machst",
                "laufend", "möglich", "fröhlichkeit", "einzig", "qualität", "universitäten", "quelltext",
                "feuer", "bayern", "system", "sicher", "kaufmann", "entwicklung", "geschwindigkeit",
            ),
            "French" to listOf(
                "continu", "continua", "continuait", "continuèrent", "continuer", "continuons",
                "communément", "précédemment", "patiemment", "gentiment", "français", "française",
                "chevaux", "travaux", "journaux", "bijoux", "yeux", "ciel", "oeil", "fameux",
                "joyeux", "national", "nationale", "nationaux", "éducation", "organisations",
                "développement", "simplement", "historique", "générique", "chercher", "trouvaient",
                "pensaient", "dormi", "finir", "finissant", "actuellement", "présentement", "vieux",
            ),
            "Porter" to listOf("caresses", "ponies", "ties", "caress", "cats", "relational", "hopping", "agreed"),
            "Dutch" to listOf("lichamelijk", "lichamelijkheden", "oppaassen", "kinderen", "huizen"),
            "Swedish" to listOf("jakt", "jakten", "jaktens", "hundar", "böcker", "skogar"),
            "Russian" to listOf("бегать", "бегающий", "домами", "городах", "красивый", "книгами"),
            "Turkish" to listOf("kitaplar", "evlerden", "gözlerimiz", "geliyorlar"),
        )

        for ((lang, words) in cases) {
            val joined = words.joinToString(" ")
            val tokenizer = WhitespaceTokenizer().apply { setReader(StringReader(joined)) }
            val expected = ArrayList<String>(words.size)
            LuceneSnowballFilter(tokenizer, lang).use { ts ->
                val attr = ts.addAttribute(CharTermAttribute::class.java)
                ts.reset()
                while (ts.incrementToken()) {
                    expected.add(attr.toString())
                }
                ts.end()
            }

            val actual = SnowballFilter(lang).filter(WhitespaceAnalyzer.tokenize("f", joined)).map { it.term }
            assertEquals(expected.size, actual.size, "Token count mismatch for $lang")
            for (i in expected.indices) {
                assertEquals(expected[i], actual[i], "Snowball($lang) mismatch for '${words[i]}'")
            }
        }
    }
}
