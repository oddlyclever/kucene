package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.morph.ConnectionCosts
import com.oddlyclever.kucene.analysis.morph.MorphDictionary
import com.oddlyclever.kucene.analysis.morph.MorphPrefixMatcher
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.ja.JapaneseAnalyzer as LuceneJapaneseAnalyzer
import org.apache.lucene.analysis.ja.JapaneseCompletionAnalyzer as LuceneJapaneseCompletionAnalyzer
import org.apache.lucene.analysis.ja.JapaneseCompletionFilter as LuceneJapaneseCompletionFilter
import org.apache.lucene.analysis.ja.JapaneseTokenizer as LuceneJapaneseTokenizer
import org.apache.lucene.analysis.ja.dict.CharacterDefinition as LuceneJaCharDef
import org.apache.lucene.analysis.ja.dict.ConnectionCosts as LuceneJaCosts
import org.apache.lucene.analysis.ja.dict.JaMorphData as LuceneJaMorphData
import org.apache.lucene.analysis.ja.dict.TokenInfoDictionary as LuceneJaTokenInfoDict
import org.apache.lucene.analysis.ja.dict.UnknownDictionary as LuceneJaUnknownDict
import org.apache.lucene.analysis.ja.dict.UserDictionary as LuceneJaUserDict
import org.apache.lucene.analysis.ja.tokenattributes.BaseFormAttribute
import org.apache.lucene.analysis.ja.tokenattributes.InflectionAttribute
import org.apache.lucene.analysis.ja.tokenattributes.PartOfSpeechAttribute as LuceneJaPosAttr
import org.apache.lucene.analysis.ja.tokenattributes.ReadingAttribute as LuceneJaReadingAttr
import org.apache.lucene.analysis.ko.KoreanAnalyzer as LuceneKoreanAnalyzer
import org.apache.lucene.analysis.ko.KoreanTokenizer as LuceneKoreanTokenizer
import org.apache.lucene.analysis.ko.dict.CharacterDefinition as LuceneKoCharDef
import org.apache.lucene.analysis.ko.dict.ConnectionCosts as LuceneKoCosts
import org.apache.lucene.analysis.ko.dict.KoMorphData as LuceneKoMorphData
import org.apache.lucene.analysis.ko.dict.TokenInfoDictionary as LuceneKoTokenInfoDict
import org.apache.lucene.analysis.ko.dict.UnknownDictionary as LuceneKoUnknownDict
import org.apache.lucene.analysis.ko.dict.UserDictionary as LuceneKoUserDict
import org.apache.lucene.analysis.ko.tokenattributes.PartOfSpeechAttribute as LuceneKoPosAttr
import org.apache.lucene.analysis.ko.tokenattributes.ReadingAttribute as LuceneKoReadingAttr
import org.apache.lucene.analysis.morph.TokenInfoFST
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import org.apache.lucene.util.IntsRef
import org.apache.lucene.util.fst.FST
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneJapaneseAndKoreanTokenizerParityTest {
    private data class JaRichToken(
        val term: String,
        val pos: Int,
        val startOffset: Int,
        val endOffset: Int,
        val posLen: Int,
        val partOfSpeech: String?,
        val baseForm: String?,
        val reading: String?,
        val pronunciation: String?,
        val inflectionType: String?,
        val inflectionForm: String?,
    )

    private data class KoRichToken(
        val term: String,
        val pos: Int,
        val startOffset: Int,
        val endOffset: Int,
        val posLen: Int,
        val posType: String,
        val leftPos: String,
        val rightPos: String,
        val reading: String?,
    )

    private class LuceneJaSysAdapter : MorphDictionary<JaMorphData>, MorphPrefixMatcher {
        private val dict = LuceneJaTokenInfoDict.getInstance()
        private val fst: TokenInfoFST = dict.fst
        private val lMorph: LuceneJaMorphData = dict.morphAttributes
        private val morphAdapter = object : JaMorphData {
            override fun getLeftId(morphId: Int): Int = lMorph.getLeftId(morphId)
            override fun getRightId(morphId: Int): Int = lMorph.getRightId(morphId)
            override fun getWordCost(morphId: Int): Int = lMorph.getWordCost(morphId)
            override fun getPartOfSpeech(morphId: Int): String? = lMorph.getPartOfSpeech(morphId)
            override fun getReading(morphId: Int, surface: CharArray, off: Int, len: Int): String? =
                lMorph.getReading(morphId, surface, off, len)
            override fun getBaseForm(morphId: Int, surface: CharArray, off: Int, len: Int): String? =
                lMorph.getBaseForm(morphId, surface, off, len)
            override fun getPronunciation(morphId: Int, surface: CharArray, off: Int, len: Int): String? =
                lMorph.getPronunciation(morphId, surface, off, len)
            override fun getInflectionType(morphId: Int): String? = lMorph.getInflectionType(morphId)
            override fun getInflectionForm(morphId: Int): String? = lMorph.getInflectionForm(morphId)
        }

        override fun getMorphAttributes(): JaMorphData = morphAdapter

        override fun matchPrefixes(
            text: CharSequence,
            startPos: Int,
            onMatch: (endPos: Int, wordIds: IntArray) -> Unit,
        ) {
            val arc = FST.Arc<Long>()
            fst.getFirstArc(arc)
            val reader = fst.bytesReader
            var output = 0
            val ref = IntsRef()
            for (posAhead in startPos until text.length) {
                val ch = text[posAhead].code
                if (fst.findTargetArc(ch, arc, arc, posAhead == startPos, reader) == null) break
                output += arc.output().toInt()
                if (arc.isFinal) {
                    dict.lookupWordIds(output + arc.nextFinalOutput().toInt(), ref)
                    val ids = IntArray(ref.length) { idx -> ref.ints[ref.offset + idx] }
                    onMatch(posAhead + 1, ids)
                }
            }
        }
    }

    private class LuceneJaUnkAdapter : JapaneseUnknownDictionary {
        private val lUnk = LuceneJaUnknownDict.getInstance()
        private val lDef = lUnk.characterDefinition
        private val lMorph: LuceneJaMorphData = lUnk.morphAttributes

        override val characterDefinition: JapaneseCharacterDefinition = run {
            val map = ByteArray(0x10000) { i -> lDef.getCharacterClass(i.toChar()) }
            val inv = BooleanArray(LuceneJaCharDef.CLASS_COUNT)
            val grp = BooleanArray(LuceneJaCharDef.CLASS_COUNT)
            for (i in 0..0xFFFF) {
                val c = i.toChar()
                val cls = map[i].toInt() and 0xFF
                inv[cls] = lDef.isInvoke(c)
                grp[cls] = lDef.isGroup(c)
            }
            JapaneseCharacterDefinition(map, inv, grp)
        }

        private val morphAdapter = object : JaMorphData {
            override fun getLeftId(morphId: Int): Int = lMorph.getLeftId(morphId)
            override fun getRightId(morphId: Int): Int = lMorph.getRightId(morphId)
            override fun getWordCost(morphId: Int): Int = lMorph.getWordCost(morphId)
            override fun getPartOfSpeech(morphId: Int): String? = lMorph.getPartOfSpeech(morphId)
            override fun getReading(morphId: Int, surface: CharArray, off: Int, len: Int): String? =
                lMorph.getReading(morphId, surface, off, len)
            override fun getBaseForm(morphId: Int, surface: CharArray, off: Int, len: Int): String? =
                lMorph.getBaseForm(morphId, surface, off, len)
            override fun getPronunciation(morphId: Int, surface: CharArray, off: Int, len: Int): String? =
                lMorph.getPronunciation(morphId, surface, off, len)
            override fun getInflectionType(morphId: Int): String? = lMorph.getInflectionType(morphId)
            override fun getInflectionForm(morphId: Int): String? = lMorph.getInflectionForm(morphId)
        }

        override fun getMorphAttributes(): JaMorphData = morphAdapter

        override fun lookupWordIds(categoryId: Int): IntArray {
            val ref = IntsRef()
            lUnk.lookupWordIds(categoryId, ref)
            return IntArray(ref.length) { i -> ref.ints[ref.offset + i] }
        }
    }

    private class LuceneJaCostsAdapter : ConnectionCosts(0, 0, ShortArray(0)) {
        private val lCosts = LuceneJaCosts.getInstance()
        override fun get(forwardId: Int, backwardId: Int): Int = lCosts.get(forwardId, backwardId)
    }

    private class LuceneKoSysAdapter : MorphDictionary<KoMorphData>, MorphPrefixMatcher {
        private val dict = LuceneKoTokenInfoDict.getInstance()
        private val fst: TokenInfoFST = dict.fst
        private val lMorph: LuceneKoMorphData = dict.morphAttributes
        private val morphAdapter = object : KoMorphData {
            override fun getLeftId(morphId: Int): Int = lMorph.getLeftId(morphId)
            override fun getRightId(morphId: Int): Int = lMorph.getRightId(morphId)
            override fun getWordCost(morphId: Int): Int = lMorph.getWordCost(morphId)
            override fun getPOSType(morphId: Int): KoreanPOS.Type =
                KoreanPOS.Type.valueOf(lMorph.getPOSType(morphId).name)
            override fun getLeftPOS(morphId: Int): KoreanPOS.Tag =
                KoreanPOS.resolveTag(lMorph.getLeftPOS(morphId).name)
            override fun getRightPOS(morphId: Int): KoreanPOS.Tag =
                KoreanPOS.resolveTag(lMorph.getRightPOS(morphId).name)
            override fun getReading(morphId: Int): String? = lMorph.getReading(morphId)
            override fun getMorphemes(
                morphId: Int,
                surfaceForm: CharArray,
                off: Int,
                len: Int,
            ): Array<KoreanMorpheme>? = lMorph.getMorphemes(morphId, surfaceForm, off, len)?.let { arr ->
                Array(arr.size) { i ->
                    KoreanMorpheme(KoreanPOS.resolveTag(arr[i].posTag.name), arr[i].surfaceForm)
                }
            }
        }

        override fun getMorphAttributes(): KoMorphData = morphAdapter

        override fun matchPrefixes(
            text: CharSequence,
            startPos: Int,
            onMatch: (endPos: Int, wordIds: IntArray) -> Unit,
        ) {
            val arc = FST.Arc<Long>()
            fst.getFirstArc(arc)
            val reader = fst.bytesReader
            var output = 0
            val ref = IntsRef()
            for (posAhead in startPos until text.length) {
                val ch = text[posAhead].code
                if (fst.findTargetArc(ch, arc, arc, posAhead == startPos, reader) == null) break
                output += arc.output().toInt()
                if (arc.isFinal) {
                    dict.lookupWordIds(output + arc.nextFinalOutput().toInt(), ref)
                    val ids = IntArray(ref.length) { idx -> ref.ints[ref.offset + idx] }
                    onMatch(posAhead + 1, ids)
                }
            }
        }
    }

    private class LuceneKoUnkAdapter : KoreanUnknownDictionary {
        private val lUnk = LuceneKoUnknownDict.getInstance()
        private val lDef = lUnk.characterDefinition
        private val lMorph: LuceneKoMorphData = lUnk.morphAttributes

        override val characterDefinition: KoreanCharacterDefinition = run {
            val map = ByteArray(0x10000) { i -> lDef.getCharacterClass(i.toChar()) }
            val inv = BooleanArray(LuceneKoCharDef.CLASS_COUNT)
            val grp = BooleanArray(LuceneKoCharDef.CLASS_COUNT)
            for (i in 0..0xFFFF) {
                val c = i.toChar()
                val cls = map[i].toInt() and 0xFF
                inv[cls] = lDef.isInvoke(c)
                grp[cls] = lDef.isGroup(c)
            }
            KoreanCharacterDefinition(map, inv, grp)
        }

        private val morphAdapter = object : KoMorphData {
            override fun getLeftId(morphId: Int): Int = lMorph.getLeftId(morphId)
            override fun getRightId(morphId: Int): Int = lMorph.getRightId(morphId)
            override fun getWordCost(morphId: Int): Int = lMorph.getWordCost(morphId)
            override fun getPOSType(morphId: Int): KoreanPOS.Type =
                KoreanPOS.Type.valueOf(lMorph.getPOSType(morphId).name)
            override fun getLeftPOS(morphId: Int): KoreanPOS.Tag =
                KoreanPOS.resolveTag(lMorph.getLeftPOS(morphId).name)
            override fun getRightPOS(morphId: Int): KoreanPOS.Tag =
                KoreanPOS.resolveTag(lMorph.getRightPOS(morphId).name)
            override fun getReading(morphId: Int): String? = lMorph.getReading(morphId)
            override fun getMorphemes(
                morphId: Int,
                surfaceForm: CharArray,
                off: Int,
                len: Int,
            ): Array<KoreanMorpheme>? = null
        }

        override fun getMorphAttributes(): KoMorphData = morphAdapter

        override fun lookupWordIds(categoryId: Int): IntArray {
            val ref = IntsRef()
            lUnk.lookupWordIds(categoryId, ref)
            return IntArray(ref.length) { i -> ref.ints[ref.offset + i] }
        }
    }

    private class LuceneKoCostsAdapter : ConnectionCosts(0, 0, ShortArray(0)) {
        private val lCosts = LuceneKoCosts.getInstance()
        override fun get(forwardId: Int, backwardId: Int): Int = lCosts.get(forwardId, backwardId)
    }

    private fun collectJaRich(tok: LuceneJapaneseTokenizer, text: String): List<JaRichToken> {
        val termAttr = tok.addAttribute(CharTermAttribute::class.java)
        val posIncAttr = tok.addAttribute(PositionIncrementAttribute::class.java)
        val posLenAttr = tok.addAttribute(PositionLengthAttribute::class.java)
        val offAttr = tok.addAttribute(OffsetAttribute::class.java)
        val posAttr = tok.addAttribute(LuceneJaPosAttr::class.java)
        val baseAttr = tok.addAttribute(BaseFormAttribute::class.java)
        val readAttr = tok.addAttribute(LuceneJaReadingAttr::class.java)
        val infAttr = tok.addAttribute(InflectionAttribute::class.java)
        tok.setReader(StringReader(text))
        tok.reset()
        val out = ArrayList<JaRichToken>()
        var pos = -1
        while (tok.incrementToken()) {
            pos += posIncAttr.positionIncrement
            out.add(
                JaRichToken(
                    term = termAttr.toString(),
                    pos = pos,
                    startOffset = offAttr.startOffset(),
                    endOffset = offAttr.endOffset(),
                    posLen = posLenAttr.positionLength,
                    partOfSpeech = posAttr.partOfSpeech,
                    baseForm = baseAttr.baseForm,
                    reading = readAttr.reading,
                    pronunciation = readAttr.pronunciation,
                    inflectionType = infAttr.inflectionType,
                    inflectionForm = infAttr.inflectionForm,
                ),
            )
        }
        tok.end()
        tok.close()
        return out
    }

    private fun collectKuceneJaRich(tok: JapaneseTokenizer, text: String): List<JaRichToken> {
        val analyzed = tok.analyze(text)
        val out = ArrayList<JaRichToken>(analyzed.size)
        var lastTokenPos = -1
        var currentPos = -1
        val outputNBest = tok.getNBestCost() > 0
        for (t in analyzed) {
            val posInc: Int
            val posLen: Int
            if (t.startOffset == lastTokenPos) {
                posInc = 0
                posLen = t.positionLength
            } else if (outputNBest) {
                posInc = 1
                posLen = t.positionLength
            } else {
                posInc = 1
                posLen = 1
            }
            currentPos += posInc
            out.add(
                JaRichToken(
                    term = t.surfaceFormString(),
                    pos = currentPos,
                    startOffset = t.startOffset,
                    endOffset = t.endOffset,
                    posLen = posLen,
                    partOfSpeech = t.getPartOfSpeech(),
                    baseForm = t.getBaseForm(),
                    reading = t.getReading(),
                    pronunciation = t.getPronunciation(),
                    inflectionType = t.getInflectionType(),
                    inflectionForm = t.getInflectionForm(),
                ),
            )
            lastTokenPos = t.startOffset
        }
        return out
    }

    private fun collectKoRich(tok: LuceneKoreanTokenizer, text: String): List<KoRichToken> {
        val termAttr = tok.addAttribute(CharTermAttribute::class.java)
        val posIncAttr = tok.addAttribute(PositionIncrementAttribute::class.java)
        val posLenAttr = tok.addAttribute(PositionLengthAttribute::class.java)
        val offAttr = tok.addAttribute(OffsetAttribute::class.java)
        val posAttr = tok.addAttribute(LuceneKoPosAttr::class.java)
        val readAttr = tok.addAttribute(LuceneKoReadingAttr::class.java)
        tok.setReader(StringReader(text))
        tok.reset()
        val out = ArrayList<KoRichToken>()
        var pos = -1
        while (tok.incrementToken()) {
            pos += posIncAttr.positionIncrement
            out.add(
                KoRichToken(
                    term = termAttr.toString(),
                    pos = pos,
                    startOffset = offAttr.startOffset(),
                    endOffset = offAttr.endOffset(),
                    posLen = posLenAttr.positionLength,
                    posType = posAttr.posType.name,
                    leftPos = posAttr.leftPOS.name,
                    rightPos = posAttr.rightPOS.name,
                    reading = readAttr.reading,
                ),
            )
        }
        tok.end()
        tok.close()
        return out
    }

    private fun collectKuceneKoRich(tok: KoreanTokenizer, text: String): List<KoRichToken> {
        val analyzed = tok.analyze(text)
        val out = ArrayList<KoRichToken>(analyzed.size)
        var currentPos = -1
        for (t in analyzed) {
            currentPos += t.positionIncrement
            out.add(
                KoRichToken(
                    term = t.surfaceFormString(),
                    pos = currentPos,
                    startOffset = t.startOffset,
                    endOffset = t.endOffset,
                    posLen = t.positionLength,
                    posType = t.getPOSType().name,
                    leftPos = t.getLeftPOS().name,
                    rightPos = t.getRightPOS().name,
                    reading = t.getReading(),
                ),
            )
        }
        return out
    }

    private fun collectStreamWithPosLen(ts: TokenStream): List<Token> {
        val termAttr = ts.addAttribute(CharTermAttribute::class.java)
        val posIncrAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
        val posLenAttr = ts.addAttribute(PositionLengthAttribute::class.java)
        val offAttr = ts.addAttribute(OffsetAttribute::class.java)
        ts.reset()
        val out = ArrayList<Token>()
        var pos = -1
        while (ts.incrementToken()) {
            pos += posIncrAttr.positionIncrement
            out.add(Token(termAttr.toString(), pos, offAttr.startOffset(), offAttr.endOffset(), posLenAttr.positionLength))
        }
        ts.end()
        ts.close()
        return out
    }

    @Test
    fun japaneseTokenizerMatchesLucene106OnRealIpadic() {
        val sys = LuceneJaSysAdapter()
        val unk = LuceneJaUnkAdapter()
        val costs = LuceneJaCostsAdapter()

        val samples = listOf(
            "関西国際空港",
            "日本経済新聞",
            "寿司が食べたいです。",
            "明日の天気は晴れです！",
            "東京都渋谷区渋谷2丁目",
            "カタカナとABC123とドラえもん",
            "今日は2026年12月です",
        )

        data class Config(
            val lMode: LuceneJapaneseTokenizer.Mode,
            val kMode: JapaneseTokenizer.Mode,
            val discardPunctuation: Boolean,
            val discardCompoundToken: Boolean,
        )

        val configs = listOf(
            Config(LuceneJapaneseTokenizer.Mode.NORMAL, JapaneseTokenizer.Mode.NORMAL, true, true),
            Config(LuceneJapaneseTokenizer.Mode.SEARCH, JapaneseTokenizer.Mode.SEARCH, true, true),
            Config(LuceneJapaneseTokenizer.Mode.SEARCH, JapaneseTokenizer.Mode.SEARCH, true, false),
            Config(LuceneJapaneseTokenizer.Mode.EXTENDED, JapaneseTokenizer.Mode.EXTENDED, true, true),
            Config(LuceneJapaneseTokenizer.Mode.SEARCH, JapaneseTokenizer.Mode.SEARCH, false, true),
        )

        for (cfg in configs) {
            val lTok = LuceneJapaneseTokenizer(null, cfg.discardPunctuation, cfg.discardCompoundToken, cfg.lMode)
            val kTok = JapaneseTokenizer(sys, sys, unk, costs, null, cfg.discardPunctuation, cfg.discardCompoundToken, cfg.kMode)
            for (text in samples) {
                assertEquals(
                    collectJaRich(lTok, text),
                    collectKuceneJaRich(kTok, text),
                    "JapaneseTokenizer parity mismatch for '$text' ($cfg)",
                )
            }
        }

        // N-best and calcNBestCost parity
        val lNBest = LuceneJapaneseTokenizer(null, true, false, LuceneJapaneseTokenizer.Mode.NORMAL)
        val kNBest = JapaneseTokenizer(sys, sys, unk, costs, null, true, false, JapaneseTokenizer.Mode.NORMAL)
        val probeExamples = "大阪駅-大阪/関西国際空港-関西"
        assertEquals(lNBest.calcNBestCost(probeExamples), kNBest.calcNBestCost(probeExamples))
        lNBest.setNBestCost(2000)
        kNBest.setNBestCost(2000)
        for (text in listOf("関西国際空港", "大阪駅", "日本経済新聞")) {
            assertEquals(
                collectJaRich(lNBest, text),
                collectKuceneJaRich(kNBest, text),
                "Japanese N-best parity mismatch for '$text'",
            )
        }

        // User dictionary parity
        val jaCsv = """
            関西国際空港,関西 国際 空港,カンサイ コクサイ クウコウ,テスト名詞
            ドラえもん,ドラえもん,ドラエモン,カスタム名詞
        """.trimIndent()
        val lUser = assertNotNull(LuceneJaUserDict.open(StringReader(jaCsv)))
        val kUser = assertNotNull(JapaneseUserDictionary.open(jaCsv))
        val lWithUser = LuceneJapaneseTokenizer(lUser, true, true, LuceneJapaneseTokenizer.Mode.SEARCH)
        val kWithUser = JapaneseTokenizer(sys, sys, unk, costs, kUser, true, true, JapaneseTokenizer.Mode.SEARCH)
        for (text in listOf("関西国際空港でドラえもんを見た", "明日の天気は晴れです！")) {
            assertEquals(
                collectJaRich(lWithUser, text),
                collectKuceneJaRich(kWithUser, text),
                "Japanese UserDict parity mismatch for '$text'",
            )
        }

        // Full JapaneseAnalyzer & JapaneseCompletionAnalyzer convenience constructor parity
        val kAnalyzer = JapaneseAnalyzer(
            JapaneseTokenizer(sys, sys, unk, costs, null, true, true, JapaneseTokenizer.DEFAULT_MODE),
        )
        LuceneJapaneseAnalyzer().use { lAnalyzer ->
            for (text in listOf("私は昨日東京に行って走った。", "関西国際空港のサーバーＡＢＣとﾊﾟｿｺﾝ")) {
                assertEquals(
                    collectStreamWithPosLen(lAnalyzer.tokenStream("f", text)),
                    kAnalyzer.tokenize("f", text),
                    "JapaneseAnalyzer convenience constructor parity mismatch for '$text'",
                )
            }
        }

        val kCompAnalyzer = JapaneseCompletionAnalyzer(
            JapaneseTokenizer(sys, sys, unk, costs, null, true, true, JapaneseTokenizer.Mode.NORMAL),
            mode = JapaneseCompletionFilter.Mode.QUERY,
        )
        LuceneJapaneseCompletionAnalyzer(null, LuceneJapaneseCompletionFilter.Mode.QUERY).use { lCompAnalyzer ->
            for (text in listOf("東京", "ソースコード", "東京ｔ")) {
                assertEquals(
                    collectStreamWithPosLen(lCompAnalyzer.tokenStream("f", text)),
                    kCompAnalyzer.tokenize("f", text),
                    "JapaneseCompletionAnalyzer convenience constructor parity mismatch for '$text'",
                )
            }
        }
    }

    @Test
    fun koreanTokenizerMatchesLucene106OnRealMecabKoDic() {
        val sys = LuceneKoSysAdapter()
        val unk = LuceneKoUnkAdapter()
        val costs = LuceneKoCostsAdapter()

        val samples = listOf(
            "복합명사와 한국어 형태소 분석기 테스트",
            "대한민국 서울특별시 중구",
            "韓國과 日本의 경제 성장률은 2026년에 증가했다.",
            "C++과 Java21 그리고 KotlinMultiplatform!!",
            "가깝으나 어두웠고 아름다웠다",
            "세종시에서 열린 행사ㆍ회의",
        )

        data class Config(
            val lMode: LuceneKoreanTokenizer.DecompoundMode,
            val kMode: KoreanTokenizer.DecompoundMode,
            val outputUnknownUnigrams: Boolean,
            val discardPunctuation: Boolean,
        )

        val configs = listOf(
            Config(LuceneKoreanTokenizer.DecompoundMode.NONE, KoreanTokenizer.DecompoundMode.NONE, false, true),
            Config(LuceneKoreanTokenizer.DecompoundMode.DISCARD, KoreanTokenizer.DecompoundMode.DISCARD, false, true),
            Config(LuceneKoreanTokenizer.DecompoundMode.MIXED, KoreanTokenizer.DecompoundMode.MIXED, false, true),
            Config(LuceneKoreanTokenizer.DecompoundMode.DISCARD, KoreanTokenizer.DecompoundMode.DISCARD, true, true),
            Config(LuceneKoreanTokenizer.DecompoundMode.DISCARD, KoreanTokenizer.DecompoundMode.DISCARD, false, false),
        )

        for (cfg in configs) {
            val factory = org.apache.lucene.util.AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY
            val lTok = LuceneKoreanTokenizer(factory, null, cfg.lMode, cfg.outputUnknownUnigrams, cfg.discardPunctuation)
            val kTok = KoreanTokenizer(sys, sys, unk, costs, null, cfg.kMode, cfg.outputUnknownUnigrams, cfg.discardPunctuation)
            for (text in samples) {
                assertEquals(
                    collectKoRich(lTok, text),
                    collectKuceneKoRich(kTok, text),
                    "KoreanTokenizer parity mismatch for '$text' ($cfg)",
                )
            }
        }

        // User dictionary parity
        val koUserTxt = """
            세종시 세종 시
            코틀린멀티플랫폼
        """.trimIndent()
        val lUser = assertNotNull(LuceneKoUserDict.open(StringReader(koUserTxt)))
        val kUser = assertNotNull(KoreanUserDictionary.open(koUserTxt))
        val lWithUser = LuceneKoreanTokenizer(
            org.apache.lucene.util.AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY,
            lUser,
            LuceneKoreanTokenizer.DecompoundMode.MIXED,
            false,
            true,
        )
        val kWithUser = KoreanTokenizer(
            sys,
            sys,
            unk,
            costs,
            kUser,
            KoreanTokenizer.DecompoundMode.MIXED,
            false,
            true,
        )
        for (text in listOf("세종시에서 코틀린멀티플랫폼을 사용한다", "대한민국 서울")) {
            assertEquals(
                collectKoRich(lWithUser, text),
                collectKuceneKoRich(kWithUser, text),
                "Korean UserDict parity mismatch for '$text'",
            )
        }

        // Full KoreanAnalyzer convenience constructor parity
        val kAnalyzer = KoreanAnalyzer(
            KoreanTokenizer(sys, sys, unk, costs, null, KoreanTokenizer.DEFAULT_DECOMPOUND, false, true),
        )
        LuceneKoreanAnalyzer().use { lAnalyzer ->
            for (text in listOf("韓國의 수도는 서울이고 Hello World.", "복합명사와 한국어 형태소 분석기")) {
                assertEquals(
                    collectStreamWithPosLen(lAnalyzer.tokenStream("f", text)),
                    kAnalyzer.tokenize("f", text),
                    "KoreanAnalyzer convenience constructor parity mismatch for '$text'",
                )
            }
        }
    }
}
