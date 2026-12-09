package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.hunspell.Dictionary as LuceneHunspellDictionary
import org.apache.lucene.analysis.hunspell.Hunspell as LuceneHunspell
import org.apache.lucene.analysis.hunspell.Suggester as LuceneSuggester
import org.apache.lucene.store.ByteBuffersDirectory
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneHunspellSpellParityTest {
    private fun createLuceneDictionary(
        aff: String,
        dic: String,
        ignoreCase: Boolean = false,
    ): LuceneHunspellDictionary = LuceneHunspellDictionary(
        ByteBuffersDirectory(),
        "hunspell",
        ByteArrayInputStream(aff.toByteArray(Charsets.UTF_8)),
        listOf(ByteArrayInputStream(dic.toByteArray(Charsets.UTF_8))),
        ignoreCase,
    )

    @Test
    fun englishLikeSpellSuggestAndAnalysisMatchLucene106() {
        val aff = """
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
            MAP 1
            MAP uúùü
            REP 3
            REP ph f
            REP f ph
            REP alots a_lot
            SFX S Y 2
            SFX S 0 s [^s]
            SFX S 0 es [s]
            PFX U Y 1
            PFX U 0 un .
        """.trimIndent()

        val dic = """
            15
            cat/SB
            dog/SE
            house/BE
            work/US
            bus/S
            run
            good/U
            bad/X
            secret/N
            Java/K
            nasa/U
            phone/S
            colour/S
            program/S
            algorithm/S
        """.trimIndent()

        val kDict = HunspellDictionary.fromStrings(aff, dic)
        val lDict = createLuceneDictionary(aff, dic)
        val kHunspell = Hunspell(kDict)
        val lHunspell = LuceneHunspell(lDict)

        val spellWords = listOf(
            "", "123", "3.14", "1,000-2",
            "cat", "cats", "Cats", "CATS", "cats.", "cats...",
            "bus", "buses", "unwork", "unworks", "ungood",
            "bad", "secret", "Java", "java", "JAVA",
            "Nasa", "nasa", "NASA",
            "cat-dog", "cat-unknown", "-cat", "cat-",
            "catdog", "cathouse", "househouse", "catcathouse",
            "phone", "phones", "xyzzy",
        )
        for (w in spellWords) {
            assertEquals(lHunspell.spell(w), kHunspell.spell(w), "spell mismatch for '$w'")
        }

        val suggestWords = listOf(
            "cta", "wrk", "WRK", "Wrk", "workk", "jouse",
            "fone", "fones", "alots", "catrun", "secre",
            "nasa", "porgarm", "algoritm", "colur", "unwrk",
            "cat-wrk", "busesz", "dgo", "hoouse",
        )
        for (w in suggestWords) {
            assertEquals(lHunspell.suggest(w), kHunspell.suggest(w), "suggest mismatch for '$w'")
        }

        val lSuggester = LuceneSuggester(lDict).proceedPastRep()
        val kSuggester = HunspellSuggester(kDict).proceedPastRep()
        assertEquals(lSuggester.suggestNoTimeout("fone") {}, kSuggester.suggestNoTimeout("fone"))

        assertEquals(lHunspell.getRoots("unworks"), kHunspell.getRoots("unworks"))
        val lAnalyzed = lHunspell.analyzeSimpleWord("unworks")
            .map { "${it.dictEntry.stem}:${it.prefixes.map { p -> p.flag }}:${it.suffixes.map { s -> s.flag }}" }
            .sorted()
        val kAnalyzed = kHunspell.analyzeSimpleWord("unworks")
            .map { "${it.dictEntry.root}:${it.prefixes.map { p -> p.flag }}:${it.suffixes.map { s -> s.flag }}" }
            .sorted()
        assertEquals(lAnalyzed, kAnalyzed)
    }

    @Test
    fun germanLikeCompoundsAndSharpSMatchLucene106() {
        val aff = """
            SET UTF-8
            LANG de_DE
            CHECKSHARPS
            KEEPCASE K
            COMPOUNDBEGIN B
            COMPOUNDMIDDLE M
            COMPOUNDEND E
            COMPOUNDMIN 3
            COMPOUNDWORDMAX 3
            CHECKCOMPOUNDDUP
            CHECKCOMPOUNDTRIPLE
            SIMPLIFIEDTRIPLE
            CHECKCOMPOUNDPATTERN 1
            CHECKCOMPOUNDPATTERN s h
            TRY eriasntodulgcmphbzfwkväöüß
        """.trimIndent()
        val dic = """
            7
            Haus/BE
            Straße/KBE
            Schiff/BE
            Fahrt/BE
            Auto/BE
            Tag/B
            Buch/E
        """.trimIndent()

        val kDict = HunspellDictionary.fromStrings(aff, dic)
        val lDict = createLuceneDictionary(aff, dic)
        val kHunspell = Hunspell(kDict)
        val lHunspell = LuceneHunspell(lDict)

        val words = listOf(
            "Haus", "HAUS", "haus",
            "Straße", "STRASSE", "straße",
            "AutoHaus", "Autohaus", "HausAuto",
            "SchiffFahrt", "Schiffahrt", "HausHaus",
            "TagBuch", "BuchTag", "HausAutoBuch",
            "HausAutoAutoHaus", "Haussh",
        )
        for (w in words) {
            assertEquals(lHunspell.spell(w), kHunspell.spell(w), "German spell mismatch for '$w'")
        }
    }

    @Test
    fun compoundRulesAndCustomBreaksMatchLucene106() {
        val aff = """
            FLAG num
            COMPOUNDMIN 1
            COMPOUNDRULE 2
            COMPOUNDRULE (10)*(11)
            COMPOUNDRULE (12)?(13)
            BREAK 2
            BREAK ^pre-
            BREAK -suf$
            TRY 12abcpth
        """.trimIndent()
        val dic = """
            5
            1/10,12
            2/10
            th/11
            a/13
            pre/
            base
            suf
        """.trimIndent()

        val kDict = HunspellDictionary.fromStrings(aff, dic)
        val lDict = createLuceneDictionary(aff, dic)
        val kHunspell = Hunspell(kDict)
        val lHunspell = LuceneHunspell(lDict)

        for (w in listOf("1th", "21th", "121th", "a", "1a", "2a", "thth", "pre-base", "base-suf", "base-base")) {
            assertEquals(lHunspell.spell(w), kHunspell.spell(w), "CompoundRule/Break mismatch for '$w'")
        }
    }
}
