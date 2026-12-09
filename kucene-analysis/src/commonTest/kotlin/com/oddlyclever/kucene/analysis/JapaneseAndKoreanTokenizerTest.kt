package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.morph.ConnectionCosts
import com.oddlyclever.kucene.analysis.morph.MorphTokenType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JapaneseAndKoreanTokenizerTest {
    private fun buildJapaneseTokenizer(
        mode: JapaneseTokenizer.Mode = JapaneseTokenizer.Mode.SEARCH,
        discardPunctuation: Boolean = true,
        discardCompoundToken: Boolean = true,
        userDictionary: JapaneseUserDictionary? = null,
        nBestCost: Int = 0,
    ): JapaneseTokenizer {
        val sysDict = InMemoryJaDictionary.Builder()
            .add("関西国際空港", leftId = 1, rightId = 1, wordCost = 500, partOfSpeech = "名詞-固有名詞-一般", reading = "カンサイコクサイクウコウ")
            .add("関西", leftId = 1, rightId = 1, wordCost = 1200, partOfSpeech = "名詞-固有名詞-地域", reading = "カンサイ")
            .add("国際", leftId = 1, rightId = 1, wordCost = 1200, partOfSpeech = "名詞-一般", reading = "コクサイ")
            .add("空港", leftId = 1, rightId = 1, wordCost = 1200, partOfSpeech = "名詞-一般", reading = "クウコウ")
            .add("食べ", leftId = 2, rightId = 2, wordCost = 800, partOfSpeech = "動詞-自立", baseForm = "食べる", reading = "タベ", pronunciation = "タベ", inflectionType = "一段", inflectionForm = "連用形")
            .add("たい", leftId = 3, rightId = 3, wordCost = 700, partOfSpeech = "助動詞", baseForm = "たい", reading = "タイ")
            .add("大阪", leftId = 1, rightId = 1, wordCost = 900, partOfSpeech = "名詞-固有名詞-地域", reading = "オオサカ")
            .add("駅", leftId = 1, rightId = 1, wordCost = 1000, partOfSpeech = "名詞-接尾-地域", reading = "エキ")
            .add("大阪駅", leftId = 1, rightId = 1, wordCost = 400, partOfSpeech = "名詞-固有名詞-一般", reading = "オオサカエキ")
            .build()

        val charDef = JapaneseCharacterDefinition.defaultDefinition()
        val unkDict = InMemoryJaUnknownDictionary.Builder(charDef)
            .apply {
                for (cls in 0 until JapaneseCharacterDefinition.CLASS_COUNT) {
                    add(cls.toByte(), leftId = 4, rightId = 4, wordCost = 5000, partOfSpeech = "名詞-一般")
                }
            }
            .build()

        val costs = ConnectionCosts.fromMatrix(forwardSize = 8, backwardSize = 8, defaultCost = 100) { set ->
            set(0, 1, 50)
            set(1, 1, 200)
            set(1, 0, 50)
            set(2, 3, 20)
            set(3, 0, 10)
            set(5, 0, 0)
            set(0, 5, 0)
        }

        return JapaneseTokenizer(
            systemMatcher = sysDict,
            systemDictionary = sysDict,
            unknownDictionary = unkDict,
            connectionCosts = costs,
            userDictionary = userDictionary,
            discardPunctuation = discardPunctuation,
            discardCompoundToken = discardCompoundToken,
            mode = mode,
            nBestCost = nBestCost,
        )
    }

    @Test
    fun japaneseModesCompoundsExtendedPunctuationNBestAndAnalyzers() {
        // Mode.NORMAL keeps compound as single token
        val normal = buildJapaneseTokenizer(mode = JapaneseTokenizer.Mode.NORMAL)
        assertEquals(
            listOf(Token("関西国際空港", 0, 0, 6, 1)),
            normal.tokenize("f", "関西国際空港"),
        )

        // Mode.SEARCH splits compound >2 kanji and discards compound when discardCompoundToken=true
        val searchDiscard = buildJapaneseTokenizer(mode = JapaneseTokenizer.Mode.SEARCH, discardCompoundToken = true)
        assertEquals(
            listOf(
                Token("関西", 0, 0, 2, 1),
                Token("国際", 1, 2, 4, 1),
                Token("空港", 2, 4, 6, 1),
            ),
            searchDiscard.tokenize("f", "関西国際空港"),
        )

        // Mode.SEARCH keeps compound at positionIncrement=0, positionLength=3 when discardCompoundToken=false
        val searchKeep = buildJapaneseTokenizer(mode = JapaneseTokenizer.Mode.SEARCH, discardCompoundToken = false)
        assertEquals(
            listOf(
                Token("関西", 0, 0, 2, 1),
                Token("関西国際空港", 0, 0, 6, 3),
                Token("国際", 1, 2, 4, 1),
                Token("空港", 2, 4, 6, 1),
            ),
            searchKeep.tokenize("f", "関西国際空港"),
        )

        // Mode.EXTENDED emits unigrams for unknown katakana words
        val ext = buildJapaneseTokenizer(mode = JapaneseTokenizer.Mode.EXTENDED)
        val extTokens = ext.analyze("カタカナ")
        assertEquals(listOf("カ", "タ", "カ", "ナ"), extTokens.map { it.surfaceFormString() })
        assertTrue(extTokens.all { it.isUnknown })

        // discardPunctuation = false preserves punctuation tokens
        val keepPunct = buildJapaneseTokenizer(mode = JapaneseTokenizer.Mode.NORMAL, discardPunctuation = false)
        assertEquals(
            listOf("食べ", "たい", "。"),
            keepPunct.tokenize("f", "食べたい。").map { it.term },
        )

        // N-best and calcNBestCost
        val delta = searchKeep.calcNBestCost("大阪駅-大阪")
        assertTrue(delta > 0)
        val nBestTok = buildJapaneseTokenizer(mode = JapaneseTokenizer.Mode.NORMAL, nBestCost = delta + 10)
        val nBestTerms = nBestTok.tokenize("f", "大阪駅").map { it.term }
        assertTrue("大阪駅" in nBestTerms)
        assertTrue("大阪" in nBestTerms)
        assertTrue("駅" in nBestTerms)

        // UserDictionary overrides and analyzer convenience constructors
        val userDict = assertNotNull(JapaneseUserDictionary.open("食べ,食べ,タベ,カスタム動詞"))
        val withUser = buildJapaneseTokenizer(mode = JapaneseTokenizer.Mode.NORMAL, userDictionary = userDict)
        val morphAnalyzed = withUser.analyze("食べたい")
        assertEquals(2, morphAnalyzed.size)
        assertTrue(morphAnalyzed[0].isUser)
        assertFalse(morphAnalyzed[0].isKnown)

        val analyzer = JapaneseAnalyzer(buildJapaneseTokenizer(mode = JapaneseTokenizer.Mode.NORMAL))
        val lemmatized = analyzer.tokenize("f", "食べたい。")
        assertEquals(listOf("食べる"), lemmatized.map { it.term })

        val compAnalyzer = JapaneseCompletionAnalyzer(
            buildJapaneseTokenizer(mode = JapaneseTokenizer.Mode.NORMAL),
            mode = JapaneseCompletionFilter.Mode.INDEX,
        )
        val compTokens = compAnalyzer.tokenize("f", "関西国際空港")
        assertTrue(compTokens.any { it.term == "kansaikokusaikuukou" })

        val dot = normal.formatDot("食べたい")
        assertTrue(dot.startsWith("digraph viterbi {"))
        assertTrue(dot.contains("EOS"))
    }

    private fun buildKoreanTokenizer(
        mode: KoreanTokenizer.DecompoundMode = KoreanTokenizer.DecompoundMode.DISCARD,
        outputUnknownUnigrams: Boolean = false,
        discardPunctuation: Boolean = true,
        userDictionary: KoreanUserDictionary? = null,
    ): KoreanTokenizer {
        val sysDict = InMemoryKoDictionary.Builder()
            .add(
                surface = "복합명사",
                leftId = 1,
                rightId = 1,
                wordCost = 300,
                posType = KoreanPOS.Type.COMPOUND,
                leftPos = KoreanPOS.Tag.NNG,
                rightPos = KoreanPOS.Tag.NNG,
                morphemes = arrayOf(
                    KoreanMorpheme(KoreanPOS.Tag.NNG, "복합"),
                    KoreanMorpheme(KoreanPOS.Tag.NNG, "명사"),
                ),
            )
            .add(
                surface = "가깝으나",
                leftId = 2,
                rightId = 2,
                wordCost = 400,
                posType = KoreanPOS.Type.INFLECT,
                leftPos = KoreanPOS.Tag.VA,
                rightPos = KoreanPOS.Tag.EC,
                morphemes = arrayOf(
                    KoreanMorpheme(KoreanPOS.Tag.VA, "가깝"),
                    KoreanMorpheme(KoreanPOS.Tag.EC, "으나"),
                ),
            )
            .add(
                surface = "韓國",
                leftId = 1,
                rightId = 1,
                wordCost = 200,
                posType = KoreanPOS.Type.MORPHEME,
                leftPos = KoreanPOS.Tag.NNG,
                rightPos = KoreanPOS.Tag.NNG,
                reading = "한국",
            )
            .add(
                surface = "은",
                leftId = 3,
                rightId = 3,
                wordCost = 100,
                posType = KoreanPOS.Type.MORPHEME,
                leftPos = KoreanPOS.Tag.JX,
                rightPos = KoreanPOS.Tag.JX,
            )
            .build()

        val charDef = KoreanCharacterDefinition.defaultDefinition()
        val unkDict = InMemoryKoUnknownDictionary.Builder(charDef)
            .apply {
                for (cls in 0 until KoreanCharacterDefinition.CLASS_COUNT) {
                    val tag = when (cls.toByte()) {
                        KoreanCharacterDefinition.ALPHA -> KoreanPOS.Tag.SL
                        KoreanCharacterDefinition.NUMERIC -> KoreanPOS.Tag.SN
                        KoreanCharacterDefinition.SPACE -> KoreanPOS.Tag.SP
                        KoreanCharacterDefinition.SYMBOL -> KoreanPOS.Tag.SY
                        else -> KoreanPOS.Tag.UNKNOWN
                    }
                    add(cls.toByte(), leftId = 4, rightId = 4, wordCost = 5000, posTag = tag)
                }
            }
            .build()

        val baseCosts = ConnectionCosts.fromMatrix(forwardSize = 8, backwardSize = 8, defaultCost = 100) { set ->
            set(0, 1, 10)
            set(1, 0, 10)
            set(1, 3, 20)
            set(3, 0, 10)
            set(4, 3, 50)
        }
        val costs = object : ConnectionCosts(0, 0, ShortArray(0)) {
            override fun get(forwardId: Int, backwardId: Int): Int =
                if (forwardId in 0 until 8 && backwardId in 0 until 8) baseCosts.get(forwardId, backwardId) else 100
        }

        return KoreanTokenizer(
            systemMatcher = sysDict,
            systemDictionary = sysDict,
            unknownDictionary = unkDict,
            connectionCosts = costs,
            userDictionary = userDictionary,
            mode = mode,
            outputUnknownUnigrams = outputUnknownUnigrams,
            discardPunctuation = discardPunctuation,
        )
    }

    @Test
    fun koreanModesSpacePenaltyUnknownUnigramsUserDictAndAnalyzer() {
        // NONE keeps compound and inflect unsplit
        val noneTok = buildKoreanTokenizer(mode = KoreanTokenizer.DecompoundMode.NONE)
        assertEquals(listOf(Token("복합명사", 0, 0, 4, 1)), noneTok.tokenize("f", "복합명사"))
        assertEquals(listOf(Token("가깝으나", 0, 0, 4, 1)), noneTok.tokenize("f", "가깝으나"))

        // DISCARD splits compounds (precise offsets) and inflects (parent offsets)
        val discardTok = buildKoreanTokenizer(mode = KoreanTokenizer.DecompoundMode.DISCARD)
        assertEquals(
            listOf(
                Token("복합", 0, 0, 2, 1),
                Token("명사", 1, 2, 4, 1),
            ),
            discardTok.tokenize("f", "복합명사"),
        )
        assertEquals(
            listOf(
                Token("가깝", 0, 0, 4, 1),
                Token("으나", 1, 0, 4, 1),
            ),
            discardTok.tokenize("f", "가깝으나"),
        )

        // MIXED emits parent (posLen=2) followed by sub-morpheme at same pos (posInc=0)
        val mixedTok = buildKoreanTokenizer(mode = KoreanTokenizer.DecompoundMode.MIXED)
        assertEquals(
            listOf(
                Token("복합명사", 0, 0, 4, 2),
                Token("복합", 0, 0, 2, 1),
                Token("명사", 1, 2, 4, 1),
            ),
            mixedTok.tokenize("f", "복합명사"),
        )

        // outputUnknownUnigrams splits unknown Hangul into 1-char tokens
        val unigramTok = buildKoreanTokenizer(outputUnknownUnigrams = true)
        val unigramAnalyzed = unigramTok.analyze("가나")
        assertEquals(listOf("가", "나"), unigramAnalyzed.map { it.surfaceFormString() })
        assertTrue(unigramAnalyzed.all { it is KoreanDictionaryToken && it.isUnknown })
        assertNull(unigramAnalyzed[0].getReading())

        // discardPunctuation = false emits space token and \u318D interpunct
        val keepPunctTok = buildKoreanTokenizer(mode = KoreanTokenizer.DecompoundMode.NONE, discardPunctuation = false)
        assertEquals(
            listOf("韓國", " ", "은", "ㆍ", "안녕"),
            keepPunctTok.tokenize("f", "韓國 은ㆍ안녕").map { it.term },
        )

        // KoreanAnalyzer drops JX particle and converts Hanja reading 韓國 -> 한국
        val analyzer = KoreanAnalyzer(buildKoreanTokenizer(mode = KoreanTokenizer.DecompoundMode.DISCARD))
        assertEquals(
            listOf(Token("한국", 0, 0, 2, 1)),
            analyzer.tokenize("f", "韓國 은"),
        )

        // UserDictionary compound
        val uDict = assertNotNull(KoreanUserDictionary.open("세종시 세종 시"))
        val userMixed = buildKoreanTokenizer(mode = KoreanTokenizer.DecompoundMode.MIXED, userDictionary = uDict)
        assertEquals(
            listOf("세종시", "세종", "시"),
            userMixed.tokenize("f", "세종시").map { it.term },
        )

        val dot = discardTok.formatDot("韓國 은")
        assertTrue(dot.startsWith("digraph viterbi {"))
        assertTrue(dot.contains("EOS"))
    }
}
