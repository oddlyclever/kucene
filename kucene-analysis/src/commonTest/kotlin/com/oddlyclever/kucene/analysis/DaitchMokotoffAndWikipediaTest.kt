package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DaitchMokotoffAndWikipediaTest {

    @Test
    fun daitchMokotoffSoundexAndFilterMatchExpectedBranchesAndOptions() {
        val dm = DaitchMokotoffSoundex()
        assertEquals("097400", dm.encode("Auerbach"))
        assertEquals("097400|097500", dm.soundex("Auerbach"))
        assertEquals("734000|739400", dm.soundex("Peters"))
        assertEquals("645740", dm.soundex("Moskowitz"))
        assertEquals("583660", dm.soundex("Goldman"))
        assertEquals("794800", dm.soundex("Breslau"))
        assertEquals("496740", dm.soundex("Czernowitz"))
        assertEquals("479400", dm.soundex("Schwartz"))
        assertEquals("165874|465874", dm.soundex("Jankelowicz"))

        // Forced append across adjacent m/n and n/m
        assertEquals("466000", dm.soundex("Smn"))
        assertEquals("466000", dm.soundex("Snm"))

        // Diacritic folding toggle
        val noFold = DaitchMokotoffSoundex(folding = false)
        assertEquals("840000", dm.soundex("Łódź"))
        assertEquals("300000", noFold.soundex("Łódź"))

        // Romanian and Polish rules
        assertEquals("340000|440000", dm.soundex("țes"))
        assertEquals("500000|560000", dm.soundex("kę"))

        val tokens = listOf(Token("Auerbach", 0, 0, 8), Token("", 1, 9, 9), Token("Peters", 2, 10, 16))
        val injected = DaitchMokotoffSoundexFilter(inject = true).filter(tokens)
        assertEquals(
            listOf(
                "Auerbach" to 0,
                "097400" to 0,
                "097500" to 0,
                "" to 1,
                "Peters" to 2,
                "734000" to 2,
                "739400" to 2,
            ),
            injected.map { it.term to it.position },
        )

        val replaced = DaitchMokotoffSoundexFilter(inject = false).filter(tokens)
        assertEquals(
            listOf("097400" to 0, "097500" to 0, "" to 1, "734000" to 2, "739400" to 2),
            replaced.map { it.term to it.position },
        )

        val custom = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("daitchmokotoffsoundex", "inject" to "false")
            .build()
        assertEquals(listOf("097400", "097500"), custom.tokenize("f", "Auerbach").map { it.term })
    }

    @Test
    fun wikipediaTokenizerHandlesSyntaxModesAndCustomAnalyzer() {
        assertFailsWith<IllegalArgumentException> { WikipediaTokenizer(tokenOutput = 99) }

        val text = "[[link]] ''italics'' '''bold''' ==heading== [http://example.org here again] [[Category:a b]] <ref>Ref</ref> 3.50 user@example.org U.S.A."
        val tokensOnly = WikipediaTokenizer().tokenizeAttributed("f", text)
        assertEquals(
            listOf(
                "link" to WikipediaTokenizer.INTERNAL_LINK,
                "italics" to WikipediaTokenizer.ITALICS,
                "bold" to WikipediaTokenizer.BOLD,
                "heading" to WikipediaTokenizer.HEADING,
                "http://example.org" to WikipediaTokenizer.EXTERNAL_LINK_URL,
                "here" to WikipediaTokenizer.EXTERNAL_LINK,
                "again" to WikipediaTokenizer.EXTERNAL_LINK,
                "a" to WikipediaTokenizer.CATEGORY,
                "b" to WikipediaTokenizer.CATEGORY,
                "Ref" to WikipediaTokenizer.CITATION,
                "3.50" to "<NUM>",
                "user@example.org" to "<EMAIL>",
                "U.S.A." to "<ACRONYM>",
            ),
            tokensOnly.map { it.token.term to it.type },
        )

        val phraseText = "[[Category:a b c]] ''more italics'' [[link here]]"
        val untok = WikipediaTokenizer(
            tokenOutput = WikipediaTokenizer.UNTOKENIZED_ONLY,
            untokenizedTypes = setOf(WikipediaTokenizer.CATEGORY, WikipediaTokenizer.ITALICS),
        ).tokenizeAttributed("f", phraseText)
        assertEquals(listOf("a b c", "more italics", "link", "here"), untok.map { it.token.term })
        assertEquals(
            listOf(
                WikipediaTokenizer.UNTOKENIZED_TOKEN_FLAG,
                WikipediaTokenizer.UNTOKENIZED_TOKEN_FLAG,
                0,
                0,
            ),
            untok.map { it.flags },
        )

        val both = WikipediaTokenizer(
            tokenOutput = WikipediaTokenizer.BOTH,
            untokenizedTypes = setOf(WikipediaTokenizer.CATEGORY),
        ).tokenizeAttributed("f", "[[Category:a b]] ok")
        assertEquals(
            listOf("a b" to 0, "a" to 0, "b" to 1, "ok" to 2),
            both.map { it.token.term to it.token.position },
        )
        assertEquals(
            listOf(WikipediaTokenizer.UNTOKENIZED_TOKEN_FLAG, 0, 0, 0),
            both.map { it.flags },
        )

        val custom = CustomAnalyzer.builder()
            .withTokenizer(
                "wikipedia",
                "tokenOutput" to "UNTOKENIZED_ONLY",
                "untokenizedTypes" to "c",
            )
            .build()
        assertEquals(listOf("a b", "ok"), custom.tokenize("f", "[[Category:a b]] ok").map { it.term })
    }
}
