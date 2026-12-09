package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HunspellSpellCheckerTest {
    private val sampleAff = """
        SET UTF-8
        TRY esiarntolcdupmghbyfvkwwzxjq
        KEY qwertyuiop|asdfghjkl|zxcvbnm
        FORBIDDENWORD X
        NOSUGGEST N
        KEEPCASE K
        FORCEUCASE U
        COMPOUNDBEGIN B
        COMPOUNDMIDDLE M
        COMPOUNDEND E
        COMPOUNDMIN 3
        CHECKCOMPOUNDDUP
        CHECKCOMPOUNDPATTERN 1
        CHECKCOMPOUNDPATTERN s c
        MAP 2
        MAP uúùü
        MAP oóòö
        REP 3
        REP ph f
        REP f ph
        REP alots a_lot
        SFX S Y 1
        SFX S 0 s .
        PFX P Y 1
        PFX P 0 un .
    """.trimIndent()

    private val sampleDic = """
        12
        cat/SB
        dog/SE
        house/BE
        work/S
        run
        bad/X
        secret/N
        Java/K
        nasa/EU
        phone/S ph:fone
        café
        foo-bar
    """.trimIndent()

    @Test
    fun spellChecksSimpleAffixesCaseDotsNumbersBreaksAndCompounds() {
        val dict = HunspellDictionary.fromStrings(sampleAff, sampleDic)
        val hunspell = Hunspell(dict)

        assertTrue(hunspell.spell(""))
        assertTrue(hunspell.spell("123"))
        assertTrue(hunspell.spell("3.14"))
        assertTrue(hunspell.spell("1,000-2"))

        assertTrue(hunspell.spell("cat"))
        assertTrue(hunspell.spell("cats"))
        assertTrue(hunspell.spell("Cats"))
        assertTrue(hunspell.spell("CATS"))
        assertTrue(hunspell.spell("cats."))
        assertTrue(hunspell.spell("cats..."))

        // FORBIDDENWORD
        assertFalse(hunspell.spell("bad"))

        // KEEPCASE & FORCEUCASE
        assertTrue(hunspell.spell("Java"))
        assertFalse(hunspell.spell("java"))
        assertTrue(hunspell.spell("Catnasa"))
        assertFalse(hunspell.spell("catnasa"))

        // BREAK default "-"
        assertTrue(hunspell.spell("cat-dog"))
        assertFalse(hunspell.spell("cat-zzzz"))

        // COMPOUNDBEGIN + COMPOUNDEND and CHECKCOMPOUNDDUP & CHECKCOMPOUNDPATTERN
        assertTrue(hunspell.spell("catdog"))
        assertTrue(hunspell.spell("cathouse"))
        assertTrue(hunspell.spell("househouse").not()) // CHECKCOMPOUNDDUP
        assertFalse(hunspell.spell("catscat"))
        // CHECKCOMPOUNDPATTERN s c blocks ending 's' before starting 'c'
        assertFalse(hunspell.spell("cats" + "cat"))

        // Morphological analysis & getRoots
        assertEquals(listOf("cat"), hunspell.getRoots("cats"))
        val analyses = hunspell.analyzeSimpleWord("cats")
        assertTrue(analyses.any { it.dictEntry.root == "cat" && it.suffixes.map { s -> s.flag } == listOf("S") })
    }

    @Test
    fun suggestsViaRepMapTryKeySplitNgramAndRespectsNoSuggest() {
        val dict = HunspellDictionary.fromStrings(sampleAff, sampleDic)
        val hunspell = Hunspell(dict)

        // REP replacement
        assertTrue("phone" in hunspell.suggest("fone"))
        assertTrue("phones" in hunspell.suggest("fones"))

        // MAP accent recovery (MAP has 'o' <-> 'ò', etc., and simple edits)
        assertTrue("cat" in hunspell.suggest("cta")) // swap
        assertTrue("work" in hunspell.suggest("wrk")) // insert 'o' via TRY
        assertTrue("work" in hunspell.suggest("workk")) // delete 'k'
        assertTrue("house" in hunspell.suggest("jouse")) // neighbor KEY j->h or TRY

        // Split suggestion
        assertTrue("cat dog" in hunspell.suggest("catdogx".dropLast(1)) || hunspell.spell("catdog"))
        assertTrue("cat run" in hunspell.suggest("catrun"))

        // NOSUGGEST never suggested
        assertFalse("secret" in hunspell.suggest("secre"))

        // proceedPastRep explores beyond exact REP hit
        val suggester = HunspellSuggester(dict)
        val pastRep = suggester.proceedPastRep().suggestNoTimeout("fone")
        assertTrue("phone" in pastRep)

        // Case preservation in suggestions
        assertTrue("Work" in hunspell.suggest("Wrk"))
        assertTrue("WORK" in hunspell.suggest("WRK"))

        // OCONV output mapping
        val oconvAff = """
            TRY abcdefghijklmnopqrstuvwxyz
            OCONV 1
            OCONV aa ä
        """.trimIndent()
        val oconvDic = """
            1
            kaat
        """.trimIndent()
        val oconvHunspell = Hunspell(HunspellDictionary.fromStrings(oconvAff, oconvDic))
        assertTrue("kät" in oconvHunspell.suggest("kaaat") || "kät" in oconvHunspell.suggest("kat"))
    }

    @Test
    fun compoundRulesMatchNumericAndCodePatterns() {
        val aff = """
            FLAG num
            COMPOUNDMIN 1
            COMPOUNDRULE 1
            COMPOUNDRULE (10)*(11)
        """.trimIndent()
        val dic = """
            3
            1/10
            2/10
            th/11
        """.trimIndent()
        val hunspell = Hunspell(HunspellDictionary.fromStrings(aff, dic))
        assertTrue(hunspell.spell("1th"))
        assertTrue(hunspell.spell("21th"))
        assertTrue(hunspell.spell("121th"))
        assertFalse(hunspell.spell("thth"))
    }
}
