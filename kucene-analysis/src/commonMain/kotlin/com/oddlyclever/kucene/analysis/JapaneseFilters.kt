package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Character filter normalizing Japanese horizontal iteration marks (odoriji: `々`, `ゝ`, `ゞ`, `ヽ`,
 * `ヾ`) to their expanded forms while preserving character offsets, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseIterationMarkCharFilter`.
 *
 * Sequences of iteration marks are supported cleanly. Illegal iteration marks (such as marks at the
 * beginning of input, immediately following an expanded iteration span, or after full-stop `。`) are
 * preserved verbatim. Intentionally omits streaming `Reader.read(...)` methods per RAD-0002,
 * operating over strings via [filter].
 */
public class JapaneseIterationMarkCharFilter(
    public val normalizeKanji: Boolean = NORMALIZE_KANJI_DEFAULT,
    public val normalizeKana: Boolean = NORMALIZE_KANA_DEFAULT,
) : CharFilter {

    override fun filter(input: String): FilteredText {
        if (input.isEmpty()) return FilteredText(input)
        val out = StringBuilder(input.length)
        var iterationMarksSpanSize = 0
        var iterationMarkSpanEndPosition = 0

        for (pos in input.indices) {
            var c = input[pos]

            if (c.isHighSurrogate() || c.isLowSurrogate()) {
                iterationMarkSpanEndPosition = pos + 1
            }

            if (c == FULL_STOP_PUNCTUATION) {
                iterationMarkSpanEndPosition = pos + 1
            }

            if (isIterationMark(c)) {
                if (pos < iterationMarkSpanEndPosition) {
                    c = normalize(input[pos - iterationMarksSpanSize], c)
                } else if (pos == iterationMarkSpanEndPosition) {
                    iterationMarkSpanEndPosition++
                } else {
                    var spanSize = 0
                    var i = pos
                    while (i < input.length && isIterationMark(input[i])) {
                        spanSize++
                        i++
                    }
                    if (pos - spanSize < iterationMarkSpanEndPosition) {
                        spanSize = pos - iterationMarkSpanEndPosition
                    }
                    iterationMarksSpanSize = spanSize
                    iterationMarkSpanEndPosition = pos + spanSize
                    c = normalize(input[pos - spanSize], c)
                }
            }

            out.append(c)
        }

        return FilteredText(out.toString())
    }

    private fun normalize(c: Char, m: Char): Char {
        if (isHiraganaIterationMark(m)) {
            return when (m) {
                HIRAGANA_ITERATION_MARK -> if (isHiraganaDakuten(c)) Char(c.code - 1) else c
                HIRAGANA_VOICED_ITERATION_MARK -> lookupHiraganaDakuten(c)
                else -> c
            }
        }
        if (isKatakanaIterationMark(m)) {
            return when (m) {
                KATAKANA_ITERATION_MARK -> if (isKatakanaDakuten(c)) Char(c.code - 1) else c
                KATAKANA_VOICED_ITERATION_MARK -> lookupKatakanaDakuten(c)
                else -> c
            }
        }
        return c
    }

    private fun isIterationMark(c: Char): Boolean =
        isKanjiIterationMark(c) || isHiraganaIterationMark(c) || isKatakanaIterationMark(c)

    private fun isHiraganaIterationMark(c: Char): Boolean =
        normalizeKana && (c == HIRAGANA_ITERATION_MARK || c == HIRAGANA_VOICED_ITERATION_MARK)

    private fun isKatakanaIterationMark(c: Char): Boolean =
        normalizeKana && (c == KATAKANA_ITERATION_MARK || c == KATAKANA_VOICED_ITERATION_MARK)

    private fun isKanjiIterationMark(c: Char): Boolean =
        normalizeKanji && c == KANJI_ITERATION_MARK

    private fun lookupHiraganaDakuten(c: Char): Char = lookup(c, H2D, '\u304B')

    private fun lookupKatakanaDakuten(c: Char): Char = lookup(c, K2D, '\u30AB')

    private fun isHiraganaDakuten(c: Char): Boolean = inside(c, H2D, '\u304B') && c == lookupHiraganaDakuten(c)

    private fun isKatakanaDakuten(c: Char): Boolean = inside(c, K2D, '\u30AB') && c == lookupKatakanaDakuten(c)

    private fun lookup(c: Char, map: CharArray, offset: Char): Char =
        if (!inside(c, map, offset)) c else map[c.code - offset.code]

    private fun inside(c: Char, map: CharArray, offset: Char): Boolean =
        c.code >= offset.code && c.code < offset.code + map.size

    public companion object {
        /** Normalize kanji iteration marks (`々`) by default. */
        public const val NORMALIZE_KANJI_DEFAULT: Boolean = true

        /** Normalize hiragana and katakana iteration marks (`ゝ`, `ゞ`, `ヽ`, `ヾ`) by default. */
        public const val NORMALIZE_KANA_DEFAULT: Boolean = true

        private const val KANJI_ITERATION_MARK: Char = '\u3005'
        private const val HIRAGANA_ITERATION_MARK: Char = '\u309D'
        private const val HIRAGANA_VOICED_ITERATION_MARK: Char = '\u309E'
        private const val KATAKANA_ITERATION_MARK: Char = '\u30FD'
        private const val KATAKANA_VOICED_ITERATION_MARK: Char = '\u30FE'
        private const val FULL_STOP_PUNCTUATION: Char = '\u3002'

        private val H2D: CharArray = charArrayOf(
            '\u304C', '\u304C', // か, が
            '\u304E', '\u304E', // き, ぎ
            '\u3050', '\u3050', // く, ぐ
            '\u3052', '\u3052', // け, げ
            '\u3054', '\u3054', // こ, ご
            '\u3056', '\u3056', // さ, ざ
            '\u3058', '\u3058', // し, じ
            '\u305A', '\u305A', // す, ず
            '\u305C', '\u305C', // せ, ぜ
            '\u305E', '\u305E', // そ, ぞ
            '\u3060', '\u3060', // た, だ
            '\u3062', '\u3062', // ち, ぢ
            '\u3063',           // っ
            '\u3065', '\u3065', // つ, づ
            '\u3067', '\u3067', // て, で
            '\u3069', '\u3069', // と, ど
            '\u306A', '\u306B', '\u306C', '\u306D', '\u306E', // な..の
            '\u3070', '\u3070', '\u3071', // は, ば, ぱ
            '\u3073', '\u3073', '\u3074', // ひ, び, ぴ
            '\u3076', '\u3076', '\u3077', // ふ, ぶ, ぷ
            '\u3079', '\u3079', '\u307A', // へ, べ, ぺ
            '\u307C', '\u307C',           // ほ, ぼ
        )

        private val K2D: CharArray = CharArray(H2D.size) { i ->
            Char(H2D[i].code + ('\u30AB'.code - '\u304B'.code))
        }
    }
}

/**
 * Normalizes small hiragana characters (sutegana: `ぁ ぃ ぅ ぇ ぉ っ ゃ ゅ ょ ゎ ゕ ゖ`) to their
 * full-sized equivalents (`あ い う え お つ や ゆ よ わ か け`), matching Apache Lucene's
 * `JapaneseHiraganaUppercaseFilter`.
 */
public object JapaneseHiraganaUppercaseFilter : TokenFilter {
    /** Normalizes small hiragana characters within a single [term]. */
    public fun normalize(term: String): String {
        var changed = false
        for (i in term.indices) {
            if (mapChar(term[i]) != term[i]) {
                changed = true
                break
            }
        }
        if (!changed) return term
        val chars = term.toCharArray()
        for (i in chars.indices) {
            chars[i] = mapChar(chars[i])
        }
        return chars.concatToString()
    }

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val normalized = normalize(token.term)
        if (normalized == token.term) token else token.copy(term = normalized)
    }

    private fun mapChar(c: Char): Char = when (c) {
        'ぁ' -> 'あ'
        'ぃ' -> 'い'
        'ぅ' -> 'う'
        'ぇ' -> 'え'
        'ぉ' -> 'お'
        'っ' -> 'つ'
        'ゃ' -> 'や'
        'ゅ' -> 'ゆ'
        'ょ' -> 'よ'
        'ゎ' -> 'わ'
        'ゕ' -> 'か'
        'ゖ' -> 'け'
        else -> c
    }
}

/**
 * Normalizes small katakana characters (`ァ..ヮ`, `ㇰ..ㇿ`, including `ㇷ゚` -> `プ`) to their
 * full-sized equivalents, matching Apache Lucene's `JapaneseKatakanaUppercaseFilter`.
 */
public object JapaneseKatakanaUppercaseFilter : TokenFilter {
    /** Normalizes small katakana characters within a single [term]. */
    public fun normalize(term: String): String {
        val len = term.length
        if (len == 0) return term
        val out = StringBuilder(len)
        var changed = false
        var from = 0
        while (from < len) {
            val c = term[from]
            if (c == 'ㇷ' && from + 1 < len && term[from + 1] == '゚') {
                out.append('プ')
                from += 2
                changed = true
            } else {
                val mapped = mapChar(c)
                if (mapped != c) changed = true
                out.append(mapped)
                from++
            }
        }
        return if (changed) out.toString() else term
    }

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val normalized = normalize(token.term)
        if (normalized == token.term) token else token.copy(term = normalized)
    }

    private fun mapChar(c: Char): Char = when (c) {
        'ァ' -> 'ア'
        'ィ' -> 'イ'
        'ゥ' -> 'ウ'
        'ェ' -> 'エ'
        'ォ' -> 'オ'
        'ヵ' -> 'カ'
        'ㇰ' -> 'ク'
        'ヶ' -> 'ケ'
        'ㇱ' -> 'シ'
        'ㇲ' -> 'ス'
        'ッ' -> 'ツ'
        'ㇳ' -> 'ト'
        'ㇴ' -> 'ヌ'
        'ㇵ' -> 'ハ'
        'ㇶ' -> 'ヒ'
        'ㇷ' -> 'フ'
        'ㇸ' -> 'ヘ'
        'ㇹ' -> 'ホ'
        'ㇺ' -> 'ム'
        'ャ' -> 'ヤ'
        'ュ' -> 'ユ'
        'ョ' -> 'ヨ'
        'ㇻ' -> 'ラ'
        'ㇼ' -> 'リ'
        'ㇽ' -> 'ル'
        'ㇾ' -> 'レ'
        'ㇿ' -> 'ロ'
        'ヮ' -> 'ワ'
        else -> c
    }
}

/**
 * Stems full-width katakana terms longer than or equal to [minimumLength] ending in the prolonged
 * sound mark (`ー`, U+30FC), matching Apache Lucene's `JapaneseKatakanaStemFilter`.
 *
 * Implements [TokenFilter] and also supports attributed streams with keyword protection via
 * [filterAttributed] and [asAttributedFilter].
 */
public class JapaneseKatakanaStemFilter(
    public val minimumLength: Int = DEFAULT_MINIMUM_LENGTH,
) : TokenFilter {
    init {
        require(minimumLength >= 1) { "minimumLength must be >= 1" }
    }

    /** Returns [term] with a trailing prolonged sound mark stripped when eligible. */
    public fun stem(term: String): String {
        if (term.length < minimumLength) return term
        if (term[term.length - 1] != PROLONGED_SOUND_MARK) return term
        for (i in term.indices) {
            val code = term[i].code
            if (code !in 0x30A0..0x30FF) {
                return term
            }
        }
        return term.substring(0, term.length - 1)
    }

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val stemmed = stem(token.term)
        if (stemmed == token.term) token else token.copy(term = stemmed)
    }

    /** Filters [tokens] while preserving any token marked with `keyword = true`. */
    public fun filterAttributed(tokens: List<AttributedToken>): List<AttributedToken> = tokens.map { attr ->
        if (attr.keyword) {
            attr
        } else {
            val stemmed = stem(attr.token.term)
            if (stemmed == attr.token.term) attr else attr.copy(token = attr.token.copy(term = stemmed))
        }
    }

    /** Returns an [AttributedTokenFilter] view respecting `AttributedToken.keyword`. */
    public fun asAttributedFilter(): AttributedTokenFilter = AttributedTokenFilter { filterAttributed(it) }

    public companion object {
        /** Default minimum katakana token length (`4`) required for stemming. */
        public const val DEFAULT_MINIMUM_LENGTH: Int = 4

        private const val PROLONGED_SOUND_MARK: Char = '\u30FC'
    }
}

/**
 * Utility helpers for Japanese kana and ASCII/full-width alphabet predicates and hiragana-to-katakana
 * conversion, matching Apache Lucene's `org.apache.lucene.analysis.ja.completion.CharSequenceUtils`.
 */
public object JapaneseCharSequenceUtils {
    /** Returns `true` if every character in [s] is a half-width or full-width lowercase ASCII letter. */
    public fun isLowercaseAlphabets(s: CharSequence): Boolean {
        for (i in 0 until s.length) {
            val ch = s[i]
            if (!isHalfWidthLowercaseAlphabet(ch) && !isFullWidthLowercaseAlphabet(ch)) {
                return false
            }
        }
        return true
    }

    /** Returns `true` if every character in [s] belongs to the Hiragana or Katakana blocks. */
    public fun isKana(s: CharSequence): Boolean {
        for (i in 0 until s.length) {
            val ch = s[i]
            if (!isHiragana(ch) && !isKatakana(ch)) {
                return false
            }
        }
        return true
    }

    /** Returns `true` if every character in [s] is Katakana or half-width lowercase ASCII. */
    public fun isKatakanaOrHWAlphabets(s: CharSequence): Boolean {
        for (i in 0 until s.length) {
            val ch = s[i]
            if (!isKatakana(ch) && !isHalfWidthLowercaseAlphabet(ch)) {
                return false
            }
        }
        return true
    }

    /** Returns `true` if [ch] is a full-width lowercase ASCII letter (`ａ`..`ｚ`). */
    public fun isFullWidthLowercaseAlphabet(ch: Char): Boolean = ch.code in 0xFF41..0xFF5A

    /** Converts all hiragana characters (including `ゝ`/`ゞ`) in [s] to katakana. */
    public fun toKatakana(s: CharSequence): String {
        val chars = CharArray(s.length)
        for (i in 0 until s.length) {
            val ch = s[i]
            val code = ch.code
            chars[i] = if (code in 0x3041..0x3096 || code == 0x309D || code == 0x309E) {
                Char(code + 0x60)
            } else {
                ch
            }
        }
        return chars.concatToString()
    }

    private fun isHiragana(ch: Char): Boolean = ch.code in 0x3040..0x309F
    private fun isKatakana(ch: Char): Boolean = ch.code in 0x30A0..0x30FF
    private fun isHalfWidthLowercaseAlphabet(ch: Char): Boolean = ch.code in 0x61..0x7A
}

/**
 * Converts Katakana strings to acceptable Romaji keystroke sequences using Lucene 10.6's greedy
 * longest-keystroke ruleset covering Modified Hepburn, Kunrei-shiki, and Wapuro IME variants,
 * matching Apache Lucene's `org.apache.lucene.analysis.ja.completion.KatakanaRomanizer`.
 */
public class KatakanaRomanizer private constructor(
    private val keystrokes: Array<List<String>>,
    private val romajiMap: Map<String, List<String>>,
) {
    /** Translates a Katakana (or half-width lowercase ASCII) [input] string into Romaji variants. */
    public fun romanize(input: String): List<String> {
        var pendingOutputs = ArrayList<StringBuilder>()
        var pos = 0
        while (pos < input.length) {
            val matchLen = longestKeystrokeMatchLen(input, pos)
            if (matchLen == 0) {
                break
            }
            val key = input.substring(pos, pos + matchLen)
            val candidates = romajiMap.getValue(key)
            if (pendingOutputs.isEmpty()) {
                for (c in candidates) {
                    pendingOutputs.add(StringBuilder(c))
                }
            } else if (candidates.size == 1) {
                val c = candidates[0]
                for (pb in pendingOutputs) {
                    pb.append(c)
                }
            } else {
                val next = ArrayList<StringBuilder>(candidates.size * pendingOutputs.size)
                for (c in candidates) {
                    for (pb in pendingOutputs) {
                        val copy = StringBuilder(pb.length + c.length)
                        copy.append(pb)
                        copy.append(c)
                        next.add(copy)
                    }
                }
                pendingOutputs = next
            }
            pos += matchLen
        }

        if (pos < input.length) {
            val remnant = input.substring(pos)
            for (pb in pendingOutputs) {
                pb.append(remnant)
            }
        }
        return pendingOutputs.map { it.toString() }
    }

    private fun longestKeystrokeMatchLen(input: String, offset: Int): Int {
        val maxLen = minOf(input.length - offset, keystrokes.size)
        for (len in maxLen downTo 1) {
            val key = input.substring(offset, offset + len)
            if (keystrokes[len - 1].binarySearch(key) >= 0) {
                return len
            }
        }
        return 0
    }

    public companion object {
        /** Shared singleton [KatakanaRomanizer] loaded with Lucene 10.6's `romaji_map.txt`. */
        public val INSTANCE: KatakanaRomanizer by lazy { buildInstance() }

        /** Returns the shared [INSTANCE]. */
        public fun getInstance(): KatakanaRomanizer = INSTANCE

        private fun buildInstance(): KatakanaRomanizer {
            val map = HashMap<String, List<String>>(360)
            var maxLen = 0
            for (rawLine in ROMAJI_TABLE.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                val parts = line.split(',').dropLastWhile { it.isEmpty() }
                if (parts.size < 2) continue
                val key = parts[0]
                map[key] = parts.subList(1, parts.size)
                if (key.length > maxLen) {
                    maxLen = key.length
                }
            }
            val byLen = Array(maxLen) { len ->
                map.keys.filter { it.length - 1 == len }.sorted()
            }
            return KatakanaRomanizer(byLen, map)
        }

        private const val ROMAJI_TABLE: String = """
ア,a
イ,i
ウ,u
エ,e
オ,o
カ,ka
キ,ki
ク,ku
ケ,ke
コ,ko
キャ,kya
キュ,kyu
キョ,kyo
ガ,ga
ギ,gi
グ,gu
ゲ,ge
ゴ,go
ギャ,gya
ギュ,gyu
ギョ,gyo
サ,sa
シ,si,shi
ス,su
セ,se
ソ,so
シャ,sya,sha
シュ,syu,shu
シェ,sye,she
ショ,syo,sho
ザ,za
ジ,zi,ji
ズ,zu
ゼ,ze
ゾ,zo
ジャ,zya,ja
ジュ,zyu,ju
ジェ,zye,je
ジョ,zyo,jo
タ,ta
チ,ti,chi
ツ,tu,tsu
テ,te
ト,to
チャ,tya,cha,cya
チュ,tyu,chu,cyu
チョ,tyo,cho,cyo
ダ,da
ヂ,di,zi,ji
ヅ,du,zu
デ,de
ド,do
ヂャ,dya,zya,ja
ヂュ,dyu,zyu,ju
ヂョ,dyo,zyo,jo
ナ,na
ニ,ni
ヌ,nu
ネ,ne
ノ,no
ニャ,nya
ニュ,nyu
ニョ,nyo
ハ,ha
ヒ,hi
フ,hu,fu
ヘ,he
ホ,ho
ヒャ,hya
ヒュ,hyu
ヒョ,hyo
バ,ba
ビ,bi
ブ,bu
ベ,be
ボ,bo
ビャ,bya
ビュ,byu
ビョ,byo
パ,pa
ピ,pi
プ,pu
ペ,pe
ポ,po
ピャ,pya
ピュ,pyu
ピョ,pyo
マ,ma
ミ,mi
ム,mu
メ,me
モ,mo
ミャ,mya
ミュ,myu
ミョ,myo
ヤ,ya
ユ,yu
ヨ,yo
ラ,ra
リ,ri
ル,ru
レ,re
ロ,ro
リャ,rya
リュ,ryu
リョ,ryo
ワ,wa
ウィ,wi
ヰ,wi
ウェ,we
ヱ,we
ヲ,wo,o
ン,n,nn
クァ,kwa,kuxa
クィ,kwi,kuxi
クゥ,kwu,kuxu
クェ,kwe,kuxe
クォ,kwo,kuxo
グァ,gwa,guxa
グィ,gwi,guxi
グゥ,gwu,guxu
グェ,gwe,guxe
グォ,gwo,guxo
スァ,swa,suxa
スィ,swi,suxi
スゥ,swu,suxu
スェ,swe,suxe
スォ,swo,suxo
トァ,twa,toxa
トィ,twi,toxi
トゥ,twu,toxu
トェ,twe,toxe
トォ,two,toxo
ドァ,dwa,doxa
ドィ,dwi,
ドゥ,dwu,doxu
ドェ,dwe,doxe
ドォ,dwo,doxo
ファ,hwa,fa,huxa
フィ,hwi,fi,huxi
フェ,hwe,fe,huxe
フォ,hwo,fo,huxo
ヴァ,va,vuxa
ヴィ,vi,vuxi
ヴ,vu
ヴェ,ve,vuxe
ヴォ,vo,vuxo
テァ,tha,texa
ティ,thi,texi
テェ,the,texe
テャ,tha,texya
テュ,thu,texyu
テョ,tho,texyo
フャ,fya,huxya,fuxya
フュ,fyu,huxyu,fuxyu
フョ,fyo,huxyo,fuxyo
ヴャ,vya,vuxya
ヴュ,vyu,vuxyu
ヴョ,vyo,vuxyo
ッカ,kka
ッキ,kki
ック,kku
ッケ,kke
ッコ,kko
ッキャ,kkya
ッキュ,kkyu
ッキョ,kkyo
ッガ,gga
ッギ,ggi
ッグ,ggu
ッゲ,gge
ッゴ,ggo
ッギャ,ggya
ッギュ,ggyu
ッギョ,ggyo
ッサ,ssa
ッシ,ssi
ッス,ssu
ッセ,sse
ッソ,sso
ッシャ,ssya,ssha
ッシュ,ssyu,sshu
ッショ,ssyo,ssho
ッザ,zza
ッジ,zzi,jji
ッズ,zzu
ッゼ,zze
ッゾ,zzo
ッジャ,zzya,jja
ッジュ,zzyu,jju
ッジョ,zzyo,jjo
ッタ,tta
ッチ,tti
ッツ,ttu
ッテ,tte
ット,tto
ッチャ,ttya,ccha,ccya
ッチュ,ttyu,cchu,ccyu
ッチョ,ttyo,ccho,ccyo
ッダ,dda
ッヂ,ddi,
ッヅ,ddu
ッデ,dde
ッド,ddo
ッヂャ,ddya
ッヂュ,ddyu
ッヂョ,ddyo
ッハ,hha
ッヒ,hhi
ッフ,hhu,ffu
ッへ,hhe
ッホ,hho
ッヒャ,hhya
ッヒュ,hhyu
ッヒョ,hhyo
ッバ,bba
ッビ,bbi
ッブ,bbu
ッベ,bbe
ッボ,bbo
ッビャ,bbya
ッビュ,bbyu
ッビョ,bbyo
ッパ,ppa
ッピ,ppi
ップ,ppu
ッペ,ppe
ッポ,ppo
ッピャ,ppya
ッピュ,ppyu
ッピョ,ppyo
ッマ,mma
ッミ,mmi
ッム,mmu
ッメ,mme
ッモ,mmo
ッミャ,mmya
ッミュ,mmyu
ッミョ,mmyo
ッヤ,yya
ッイ,yyi
ッユ,yyu
ッイェ,yye
ッヨ,yyo
ッラ,rra
ッリ,rri
ッル,rru
ッレ,rre
ッロ,rro
ッリャ,rrya
ッリュ,rryu
ッリョ,rryo
ッワ,wwa
ッウィ,wwi
ッウ,wwu
ッウェ,wwe
ッヲ,wwo
ックァ,kkwa,kkuxa
ックィ,kkwi,kkuxi
ックゥ,kkwu,kkuxu
ックェ,kkwe,kkuxe
ックォ,kkwo,kkuxo
ッグァ,ggwa,gguxa
ッグィ,ggwi,gguxi
ッグゥ,ggwu,gguxu
ッグェ,ggwe,gguxe
ッグォ,ggwo,gguxo
ッスァ,sswa,ssuxa
ッスィ,sswi,ssuxi
ッスゥ,sswu,ssuxu
ッスェ,sswe,ssuxe
ッスォ,sswo,suxo
ットァ,ttwa,ttoxa
ットィ,ttwi,ttoxi
ットゥ,ttwu,ttoxu
ットェ,ttwe,ttoxe
ットォ,ttwo,ttoxo
ッドァ,ddwa,ddoxa
ッドィ,ddwi,ddoxi
ッドゥ,ddwu,ddoxi
ッドェ,ddwe,ddoxe
ッドォ,ddwo,ddoxo
ッファ,hhwa,ffa,hhuxa,ffuxa
ッフィ,hhwi,ffi,hhuxi,ffuxi
ッフェ,hhwe,ffe,hhuxe,ffuxe
ッフォ,hhwo,ffo,hhuxo,ffuxo
ッヴァ,vva,vvuxa
ッヴィ,vvi,vvuxi
ッヴ,vvu
ッヴェ,vve,vvuxe
ッヴォ,vvo,vvuxo
ッテァ,ttha,ttexa
ッティ,tthi,ttexi
ッテェ,tthe,ttexe
ッテャ,ttha,ttexya
ッテュ,tthu,ttexyu
ッテョ,ttho,ttexyo
ッフャ,ffya,hhuxya,ffuxya
ッフュ,ffyu,hhuxyu,ffuxyu
ッフョ,ffyo,hhuxyo,ffuxyo
ッヴャ,vvya,vvuxya
ッヴュ,vvyu,vvuxyu
ッヴョ,vvyo,vvuxyo
ァ,xa
ィ,xi
ゥ,xu
ェ,xe
ォ,xo
ヵ,xka
ヶ,xke
ッ,xtu
ャ,xya
ュ,xyu
ョ,xyo
ッk,kk
ッg,gg
ッs,ss
ッz,zz
ッt,tt
ッd,dd
ッh,hh
ッb,bb
ッp,pp
ッm,mm
ッy,yy
ッr,rr
ッw,ww
ー,ー
・,・
"""
    }
}
