package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhoneticAndSnowballFilterTest {
    @Test
    fun caverphoneAndMatchRatingApproachEncoders() {
        val cav1 = Caverphone1()
        assertEquals("111111", cav1.encode(""))
        assertEquals("L11111", cav1.encode("Lee"))
        assertEquals(cav1.encode("Stevenson"), cav1.encode("Stephenson"))

        val cav2 = Caverphone2()
        assertEquals("1111111111", cav2.encode(""))
        assertEquals(cav2.encode("Stevenson"), cav2.encode("Stephenson"))
        assertEquals("KRN1111111", cav2.encode("Karin"))

        val mra = MatchRatingApproachEncoder()
        assertEquals("", mra.encode("A"))
        assertEquals("SMTH", mra.encode("Smith"))
        assertEquals("BYRN", mra.encode("Byrne"))
        assertTrue(mra.isEncodeEquals("Smith", "Smythe"))
        assertTrue(mra.isEncodeEquals("Catherine", "Kathryn"))
        assertFalse(mra.isEncodeEquals("Smith", "Jones"))

        val customCav2 = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("phonetic", mapOf("encoder" to "caverphone2", "inject" to "false"))
            .build()
        assertEquals(listOf("KRN1111111"), customCav2.tokenize("name", "Karin").map { it.term })
    }

    @Test
    fun snowballFilterStemsMultipleLanguagesAndRespectsExclusions() {
        assertEquals("generous", SnowballFilter.stem("English", "generously"))
        assertEquals("commun", SnowballFilter.stem("French", "communément"))
        assertEquals("schon", SnowballFilter.stem("German", "schöner"))
        assertEquals("connect", SnowballFilter.stem("Porter", "connections"))

        val enFilter = SnowballFilter("English", exclusions = setOf("running"))
        val out = enFilter.filter(WhitespaceAnalyzer.tokenize("f", "running jumping generously")).map { it.term }
        assertEquals(listOf("running", "jump", "generous"), out)

        val customDe = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("lowercase")
            .addTokenFilter("snowball", mapOf("language" to "German"))
            .build()
        assertEquals(listOf("haus", "schon"), customDe.tokenize("body", "Häuser schöner").map { it.term })

        val otherLangs = listOf("Danish", "Dutch", "Russian", "Swedish", "Turkish")
        for (lang in otherLangs) {
            assertTrue(lang in SnowballFilter.SUPPORTED_LANGUAGES)
            assertFalse(SnowballFilter.stem(lang, "test").isEmpty())
        }

        assertFailsWith<IllegalArgumentException> {
            SnowballFilter("Klingon")
        }
    }
}
