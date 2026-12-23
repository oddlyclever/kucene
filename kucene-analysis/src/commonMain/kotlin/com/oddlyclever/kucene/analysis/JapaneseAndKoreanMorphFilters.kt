package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Japanese stop word set (109 terms) matching Apache Lucene's
 * `JapaneseAnalyzer.getDefaultStopSet()`.
 */
public val JapaneseStopWords: Set<String> = setOf(
    "の", "に", "は", "を", "た", "が", "で", "て", "と", "し",
    "れ", "さ", "ある", "いる", "も", "する", "から", "な", "こと", "として",
    "い", "や", "れる", "など", "なっ", "ない", "この", "ため", "その", "あっ",
    "よう", "また", "もの", "という", "あり", "まで", "られ", "なる", "へ", "か",
    "だ", "これ", "によって", "により", "おり", "より", "による", "ず", "なり", "られる",
    "において", "ば", "なかっ", "なく", "しかし", "について", "せ", "だっ", "その後", "できる",
    "それ", "う", "ので", "なお", "のみ", "でき", "き", "つ", "における", "および",
    "いう", "さらに", "でも", "ら", "たり", "その他", "に関する", "たち", "ます", "ん",
    "なら", "に対して", "特に", "せる", "及び", "これら", "とき", "では", "にて", "ほか",
    "ながら", "うち", "そして", "とともに", "ただし", "かつて", "それぞれ", "または", "お", "ほど",
    "ものの", "に対する", "ほとんど", "と共に", "といった", "です", "とも", "ところ", "ここ",
)

/**
 * Default Japanese part-of-speech stop tag set (27 IPADIC tags) matching Apache Lucene's
 * `JapaneseAnalyzer.getDefaultStopTags()`.
 */
public val JapaneseStopTags: Set<String> = setOf(
    "接続詞",
    "助詞",
    "助詞-格助詞",
    "助詞-格助詞-一般",
    "助詞-格助詞-引用",
    "助詞-格助詞-連語",
    "助詞-接続助詞",
    "助詞-係助詞",
    "助詞-副助詞",
    "助詞-間投助詞",
    "助詞-並立助詞",
    "助詞-終助詞",
    "助詞-副助詞／並立助詞／終助詞",
    "助詞-連体化",
    "助詞-副詞化",
    "助詞-特殊",
    "助動詞",
    "記号",
    "記号-一般",
    "記号-読点",
    "記号-句点",
    "記号-空白",
    "記号-括弧開",
    "記号-括弧閉",
    "その他-間投",
    "フィラー",
    "非言語音",
)

/**
 * Token annotated with Japanese morphological attributes ([baseForm], [reading], [partOfSpeech],
 * and [keyword]) for post-processing by [JapaneseBaseFormFilter], [JapaneseReadingFormFilter], and
 * [JapanesePartOfSpeechStopFilter].
 */
public data class JapaneseMorphToken(
    public val token: Token,
    public val baseForm: String? = null,
    public val reading: String? = null,
    public val partOfSpeech: String? = null,
    public val keyword: Boolean = false,
)

/**
 * Replaces each non-keyword token's term with its morphological [JapaneseMorphToken.baseForm] when
 * available, acting as a lemmatizer for Japanese verbs and adjectives, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseBaseFormFilter`.
 */
public class JapaneseBaseFormFilter {
    /** Lemmatizes non-keyword [tokens] that carry a non-null `baseForm`. */
    public fun filter(tokens: List<JapaneseMorphToken>): List<JapaneseMorphToken> =
        tokens.map { m ->
            if (!m.keyword && m.baseForm != null && m.baseForm != m.token.term) {
                m.copy(token = m.token.copy(term = m.baseForm))
            } else {
                m
            }
        }
}

/**
 * Replaces each token's surface form with its katakana reading (or Modified Hepburn romanization
 * when [useRomaji] is `true`), converting hiragana in OOV tokens to katakana when `reading == null`,
 * matching Apache Lucene's `org.apache.lucene.analysis.ja.JapaneseReadingFormFilter`.
 */
public class JapaneseReadingFormFilter(
    public val useRomaji: Boolean = false,
) : TokenFilter {
    /** Rewrites [tokens] using attached katakana readings or fallback hiragana conversion. */
    public fun filterMorphTokens(tokens: List<JapaneseMorphToken>): List<JapaneseMorphToken> =
        tokens.map { m ->
            val term = m.token.term
            var reading = m.reading
            if (reading == null && containsHiragana(term)) {
                val buf = CharArray(term.length)
                for (i in term.indices) {
                    val ch = term[i]
                    buf[i] = if (isHiragana(ch)) Char(ch.code + 0x60) else ch
                }
                reading = buf.concatToString()
            }
            val nextTerm = if (useRomaji) {
                JapaneseToStringUtil.getRomanization(reading ?: term)
            } else {
                reading ?: term
            }
            if (nextTerm == term) m else m.copy(token = m.token.copy(term = nextTerm))
        }

    override fun filter(tokens: List<Token>): List<Token> =
        filterMorphTokens(tokens.map { JapaneseMorphToken(it) }).map { it.token }

    private fun isHiragana(ch: Char): Boolean = ch.code in 0x3041..0x3096

    private fun containsHiragana(s: String): Boolean {
        for (i in s.indices) {
            if (isHiragana(s[i])) return true
        }
        return false
    }
}

/**
 * Removes Japanese tokens whose [JapaneseMorphToken.partOfSpeech] appears in [stopTags] while
 * preserving original [Token.position] values so phrase queries see exact position gaps, matching
 * Apache Lucene's `org.apache.lucene.analysis.ja.JapanesePartOfSpeechStopFilter`.
 */
public class JapanesePartOfSpeechStopFilter(
    public val stopTags: Set<String> = JapaneseStopTags,
) {
    /** Returns `true` if a token with [partOfSpeech] should be retained. */
    public fun accept(partOfSpeech: String?): Boolean = partOfSpeech == null || partOfSpeech !in stopTags

    /** Retains only tokens accepted by [accept], preserving original [Token.position] values. */
    public fun filter(tokens: List<JapaneseMorphToken>): List<JapaneseMorphToken> =
        tokens.filter { accept(it.partOfSpeech) }
}

/**
 * Token annotated with an optional Korean Hangul [reading] (for Hanja transcriptions) for
 * [KoreanReadingFormFilter].
 */
public data class KoreanReadingToken(
    public val token: Token,
    public val reading: String? = null,
)

/**
 * Replaces token terms with their [KoreanReadingToken.reading] when non-null (transcribing Hanja
 * tokens to Hangul), matching Apache Lucene's
 * `org.apache.lucene.analysis.ko.KoreanReadingFormFilter`.
 */
public class KoreanReadingFormFilter {
    /** Rewrites [tokens] carrying a non-null `reading`. */
    public fun filter(tokens: List<KoreanReadingToken>): List<KoreanReadingToken> =
        tokens.map { tok ->
            val r = tok.reading
            if (r != null && r != tok.token.term) tok.copy(token = tok.token.copy(term = r)) else tok
        }
}

/**
 * Combined Korean morphological token carrying both [leftPos] and optional Hangul [reading] for
 * [KoreanAnalyzer].
 */
public data class KoreanMorphToken(
    public val token: Token,
    public val leftPos: KoreanPOS.Tag? = null,
    public val reading: String? = null,
)

/**
 * Full Japanese morphological analyzer pipeline applying [CJKWidthCharFilter], a pluggable
 * morphological [tokenizer], [JapaneseBaseFormFilter], [JapanesePartOfSpeechStopFilter],
 * [StopFilter], [JapaneseKatakanaStemFilter], and [LowerCaseFilter], matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseAnalyzer`.
 */
public class JapaneseAnalyzer(
    private val tokenizer: (String) -> List<JapaneseMorphToken>,
    public val stopWords: Set<String> = JapaneseStopWords,
    public val stopTags: Set<String> = JapaneseStopTags,
    public val katakanaMinLength: Int = JapaneseKatakanaStemFilter.DEFAULT_MINIMUM_LENGTH,
) : Analyzer {
    /** Creates a [JapaneseAnalyzer] backed directly by a [JapaneseTokenizer]. */
    public constructor(
        tokenizer: JapaneseTokenizer,
        stopWords: Set<String> = JapaneseStopWords,
        stopTags: Set<String> = JapaneseStopTags,
        katakanaMinLength: Int = JapaneseKatakanaStemFilter.DEFAULT_MINIMUM_LENGTH,
    ) : this(tokenizer::tokenizeMorph, stopWords, stopTags, katakanaMinLength)
    private val baseFormFilter = JapaneseBaseFormFilter()
    private val posStopFilter = JapanesePartOfSpeechStopFilter(stopTags)
    private val stopFilter = if (stopWords.isNotEmpty()) StopFilter(stopWords) else null
    private val katakanaStemFilter = JapaneseKatakanaStemFilter(katakanaMinLength)

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val filtered = CJKWidthCharFilter.filter(text)
        var morphTokens = tokenizer(filtered.text)
        morphTokens = baseFormFilter.filter(morphTokens)
        morphTokens = posStopFilter.filter(morphTokens)
        var tokens = morphTokens.map { it.token }
        if (stopFilter != null) {
            tokens = stopFilter.filter(tokens)
        }
        tokens = katakanaStemFilter.filter(tokens)
        tokens = LowerCaseFilter.filter(tokens)
        return tokens.map { t ->
            t.copy(
                startOffset = filtered.correctOffset(t.startOffset),
                endOffset = filtered.correctOffset(t.endOffset),
            )
        }
    }

    public companion object {
        /** Returns the default Japanese stop-word set, matching Lucene's `getDefaultStopSet()`. */
        public fun getDefaultStopSet(): Set<String> = JapaneseStopWords

        /** Returns the default Japanese stop POS tags, matching Lucene's `getDefaultStopTags()`. */
        public fun getDefaultStopTags(): Set<String> = JapaneseStopTags
    }
}

/**
 * Japanese query-completion analyzer pipeline applying [CJKWidthCharFilter], a pluggable
 * morphological [tokenizer], [JapaneseCompletionFilter], and [LowerCaseFilter], matching Apache
 * Lucene's `org.apache.lucene.analysis.ja.JapaneseCompletionAnalyzer`.
 */
public class JapaneseCompletionAnalyzer(
    private val tokenizer: (String) -> List<JapaneseCompletionInput>,
    public val mode: JapaneseCompletionFilter.Mode = JapaneseCompletionFilter.Mode.INDEX,
) : Analyzer {
    /** Creates a [JapaneseCompletionAnalyzer] backed directly by a [JapaneseTokenizer]. */
    public constructor(
        tokenizer: JapaneseTokenizer,
        mode: JapaneseCompletionFilter.Mode = JapaneseCompletionFilter.Mode.INDEX,
    ) : this(tokenizer::tokenizeCompletion, mode)
    private val completionFilter = JapaneseCompletionFilter(mode)

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val filtered = CJKWidthCharFilter.filter(text)
        val inputs = tokenizer(filtered.text)
        var tokens = completionFilter.filterWithReadings(inputs)
        tokens = LowerCaseFilter.filter(tokens)
        return tokens.map { t ->
            t.copy(
                startOffset = filtered.correctOffset(t.startOffset),
                endOffset = filtered.correctOffset(t.endOffset),
            )
        }
    }

    public companion object {
        /** Returns the default Japanese stop-word set, matching Lucene's `getDefaultStopSet()`. */
        public fun getDefaultStopSet(): Set<String> = JapaneseStopWords

        /** Returns the default Japanese stop POS tags, matching Lucene's `getDefaultStopTags()`. */
        public fun getDefaultStopTags(): Set<String> = JapaneseStopTags
    }
}

/**
 * Full Korean morphological analyzer pipeline applying a pluggable morphological [tokenizer],
 * [KoreanPartOfSpeechStopFilter], [KoreanReadingFormFilter], and [LowerCaseFilter], matching
 * Apache Lucene's `org.apache.lucene.analysis.ko.KoreanAnalyzer`.
 */
public class KoreanAnalyzer(
    private val tokenizer: (String) -> List<KoreanMorphToken>,
    public val stopTags: Set<KoreanPOS.Tag> = KoreanPartOfSpeechStopFilter.DEFAULT_STOP_TAGS,
) : Analyzer {
    /** Creates a [KoreanAnalyzer] backed directly by a [KoreanTokenizer]. */
    public constructor(
        tokenizer: KoreanTokenizer,
        stopTags: Set<KoreanPOS.Tag> = KoreanPartOfSpeechStopFilter.DEFAULT_STOP_TAGS,
    ) : this(tokenizer::tokenizeMorph, stopTags)
    private val posStopFilter = KoreanPartOfSpeechStopFilter(stopTags)
    private val readingFormFilter = KoreanReadingFormFilter()

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val morphTokens = tokenizer(text)
        val posFiltered = posStopFilter.filter(
            morphTokens.map { KoreanPosToken(it.token, it.leftPos) },
        )
        // Align kept items sequentially because KoreanPartOfSpeechStopFilter only drops rejected elements.
        var mIdx = 0
        val readingInputs = ArrayList<KoreanReadingToken>(posFiltered.size)
        for (kept in posFiltered) {
            while (mIdx < morphTokens.size && morphTokens[mIdx].token != kept.token) {
                mIdx++
            }
            val reading = morphTokens.getOrNull(mIdx)?.reading
            readingInputs.add(KoreanReadingToken(kept.token, reading))
            mIdx++
        }
        val readingTokens = readingFormFilter.filter(readingInputs).map { it.token }
        return LowerCaseFilter.filter(readingTokens)
    }
}
