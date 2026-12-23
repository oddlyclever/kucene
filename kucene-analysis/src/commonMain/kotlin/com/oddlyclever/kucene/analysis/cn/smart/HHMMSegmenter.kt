package com.oddlyclever.kucene.analysis.cn.smart

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.PorterStemFilter
import com.oddlyclever.kucene.analysis.StopFilter
import kotlin.math.ln

/**
 * Bigram transition graph with deleted-interpolation log-likelihood weights and Viterbi shortest
 * path decoding over a [SmartSegGraph], matching Apache Lucene's
 * `org.apache.lucene.analysis.cn.smart.hhmm.BiSegGraph`.
 */
public class SmartBiSegGraph(
    segGraph: SmartSegGraph,
    private val bigramDict: SmartBigramDictionary,
) {
    private val tokenPairListTable = HashMap<Int, ArrayList<SmartSegTokenPair>>()
    private val segTokenList: List<SmartSegToken> = segGraph.makeIndex()

    private class PathNode(
        var weight: Double = 0.0,
        var preNode: Int = 0,
    )

    init {
        generateBiSegGraph(segGraph)
    }

    private fun generateBiSegGraph(segGraph: SmartSegGraph) {
        val smooth = 0.1
        val maxStart = segGraph.getMaxStart()
        val tinyDouble = 1.0 / SmartChineseUtility.MAX_FREQUENCE

        var key = -1
        while (key < maxStart) {
            val tokenList = segGraph.getStartList(key)
            if (tokenList != null) {
                for (t1 in tokenList) {
                    val oneWordFreq = t1.weight.toDouble()
                    var next = t1.endOffset
                    var nextTokens: List<SmartSegToken>? = null
                    while (next <= maxStart) {
                        val candidate = segGraph.getStartList(next)
                        if (candidate != null) {
                            nextTokens = candidate
                            break
                        }
                        next++
                    }
                    if (nextTokens == null) {
                        break
                    }
                    for (t2 in nextTokens) {
                        val idBuffer = CharArray(t1.charArray.size + t2.charArray.size + 1)
                        t1.charArray.copyInto(idBuffer, destinationOffset = 0)
                        idBuffer[t1.charArray.size] = SmartBigramDictionary.WORD_SEGMENT_CHAR
                        t2.charArray.copyInto(idBuffer, destinationOffset = t1.charArray.size + 1)

                        val wordPairFreq = bigramDict.getFrequency(idBuffer)
                        val weight = -ln(
                            smooth * (1.0 + oneWordFreq) / SmartChineseUtility.MAX_FREQUENCE +
                                (1.0 - smooth) * ((1.0 - tinyDouble) * wordPairFreq / (1.0 + oneWordFreq) + tinyDouble),
                        )
                        addSegTokenPair(SmartSegTokenPair(idBuffer, t1.index, t2.index, weight))
                    }
                }
            }
            key++
        }
    }

    /** Returns `true` if incoming edges exist for vertex index [to]. */
    public fun isToExist(to: Int): Boolean = tokenPairListTable.containsKey(to)

    /** Returns the list of incoming [SmartSegTokenPair] edges targeting vertex [to], or `null`. */
    public fun getToList(to: Int): List<SmartSegTokenPair>? = tokenPairListTable[to]

    /** Registers directed bigram edge [tokenPair]. */
    public fun addSegTokenPair(tokenPair: SmartSegTokenPair) {
        tokenPairListTable.getOrPut(tokenPair.to) { ArrayList() }.add(tokenPair)
    }

    /** Returns the number of target vertices with incoming bigram edges. */
    public fun getToCount(): Int = tokenPairListTable.size

    /** Computes the minimum-negative-log-likelihood path from BOS to EOS via Viterbi DP. */
    public fun getShortPath(): List<SmartSegToken> {
        val nodeCount = getToCount()
        val path = ArrayList<PathNode>(nodeCount + 1)
        path.add(PathNode(weight = 0.0, preNode = 0))
        for (current in 1..nodeCount) {
            val edges = getToList(current)!!
            var minWeight = Double.MAX_VALUE
            var minEdge: SmartSegTokenPair? = null
            for (edge in edges) {
                val candidateWeight = path[edge.from].weight + edge.weight
                if (candidateWeight < minWeight) {
                    minWeight = candidateWeight
                    minEdge = edge
                }
            }
            path.add(PathNode(weight = minWeight, preNode = minEdge!!.from))
        }

        val reverseIndices = ArrayList<Int>(path.size)
        var cursor = path.size - 1
        reverseIndices.add(cursor)
        while (cursor != 0) {
            cursor = path[cursor].preNode
            reverseIndices.add(cursor)
        }
        val resultPath = ArrayList<SmartSegToken>(reverseIndices.size)
        for (j in reverseIndices.size - 1 downTo 0) {
            resultPath.add(segTokenList[reverseIndices[j]])
        }
        return resultPath
    }
}

/**
 * Normalizes a [SmartSegToken] by folding full-width ASCII/digits to half-width, lowercasing
 * Latin letters, and collapsing punctuation delimiters to `","`, matching Apache Lucene's
 * `org.apache.lucene.analysis.cn.smart.hhmm.SegTokenFilter`.
 */
public class SmartSegTokenFilter {
    /** Mutates [token] in place according to its [SmartSegToken.wordType] and returns it. */
    public fun filter(token: SmartSegToken): SmartSegToken {
        when (token.wordType) {
            SmartWordType.FULLWIDTH_NUMBER,
            SmartWordType.FULLWIDTH_STRING,
            -> {
                val chars = token.charArray
                for (i in chars.indices) {
                    if (chars[i].code >= 0xFF10) {
                        chars[i] = Char(chars[i].code - 0xFEE0)
                    }
                    if (chars[i] in 'A'..'Z') {
                        chars[i] = Char(chars[i].code + 0x0020)
                    }
                }
            }
            SmartWordType.STRING -> {
                val chars = token.charArray
                for (i in chars.indices) {
                    if (chars[i] in 'A'..'Z') {
                        chars[i] = Char(chars[i].code + 0x0020)
                    }
                }
            }
            SmartWordType.DELIMITER -> {
                token.charArray = SmartChineseUtility.COMMON_DELIMITER
            }
        }
        return token
    }
}

/**
 * Hierarchical Hidden Markov Model (HHMM) word segmenter for Simplified Chinese and mixed Latin/digit
 * text, matching Apache Lucene's `org.apache.lucene.analysis.cn.smart.hhmm.HHMMSegmenter`.
 */
public class HHMMSegmenter(
    private val wordDict: SmartWordDictionary,
    private val bigramDict: SmartBigramDictionary,
) {
    private fun createSegGraph(sentence: String): SmartSegGraph {
        var i = 0
        val length = sentence.length
        val charTypeArray = IntArray(length) { idx -> SmartChineseUtility.getCharType(sentence[idx]) }
        val wordBuf = StringBuilder()
        val segGraph = SmartSegGraph()

        while (i < length) {
            var hasFullWidth = false
            when (charTypeArray[i]) {
                SmartCharType.SPACE_LIKE -> i++
                SmartCharType.SURROGATE -> {
                    val count = if (sentence[i].isHighSurrogate() && i + 1 < length && sentence[i + 1].isLowSurrogate()) {
                        2
                    } else {
                        1
                    }
                    val charArray = CharArray(count) { offset -> sentence[i + offset] }
                    segGraph.addToken(SmartSegToken(charArray, i, i + count, SmartWordType.CHINESE_WORD, 0))
                    i += count
                }
                SmartCharType.HANZI -> {
                    var j = i + 1
                    wordBuf.clear()
                    wordBuf.append(sentence[i])
                    val unigramChars = charArrayOf(sentence[i])
                    var frequency = wordDict.getFrequency(unigramChars)
                    segGraph.addToken(
                        SmartSegToken(unigramChars, i, j, SmartWordType.CHINESE_WORD, frequency),
                    )

                    var charArray = unigramChars
                    var foundIndex = wordDict.getPrefixMatch(charArray)
                    while (j <= length && foundIndex != -1) {
                        if (wordDict.isEqual(charArray, foundIndex) && charArray.size > 1) {
                            frequency = wordDict.getFrequency(charArray)
                            segGraph.addToken(
                                SmartSegToken(charArray.copyOf(), i, j, SmartWordType.CHINESE_WORD, frequency),
                            )
                        }
                        while (j < length && charTypeArray[j] == SmartCharType.SPACE_LIKE) {
                            j++
                        }
                        if (j < length && charTypeArray[j] == SmartCharType.HANZI) {
                            wordBuf.append(sentence[j])
                            charArray = CharArray(wordBuf.length) { k -> wordBuf[k] }
                            foundIndex = wordDict.getPrefixMatch(charArray, foundIndex)
                            j++
                        } else {
                            break
                        }
                    }
                    i++
                }
                SmartCharType.FULLWIDTH_LETTER,
                SmartCharType.LETTER,
                -> {
                    if (charTypeArray[i] == SmartCharType.FULLWIDTH_LETTER) {
                        hasFullWidth = true
                    }
                    var j = i + 1
                    while (j < length &&
                        (charTypeArray[j] == SmartCharType.LETTER || charTypeArray[j] == SmartCharType.FULLWIDTH_LETTER)
                    ) {
                        if (charTypeArray[j] == SmartCharType.FULLWIDTH_LETTER) {
                            hasFullWidth = true
                        }
                        j++
                    }
                    val charArray = SmartChineseUtility.STRING_CHAR_ARRAY
                    val frequency = wordDict.getFrequency(charArray)
                    val wordType = if (hasFullWidth) SmartWordType.FULLWIDTH_STRING else SmartWordType.STRING
                    segGraph.addToken(SmartSegToken(charArray, i, j, wordType, frequency))
                    i = j
                }
                SmartCharType.FULLWIDTH_DIGIT,
                SmartCharType.DIGIT,
                -> {
                    if (charTypeArray[i] == SmartCharType.FULLWIDTH_DIGIT) {
                        hasFullWidth = true
                    }
                    var j = i + 1
                    while (j < length &&
                        (charTypeArray[j] == SmartCharType.DIGIT || charTypeArray[j] == SmartCharType.FULLWIDTH_DIGIT)
                    ) {
                        if (charTypeArray[j] == SmartCharType.FULLWIDTH_DIGIT) {
                            hasFullWidth = true
                        }
                        j++
                    }
                    val charArray = SmartChineseUtility.NUMBER_CHAR_ARRAY
                    val frequency = wordDict.getFrequency(charArray)
                    val wordType = if (hasFullWidth) SmartWordType.FULLWIDTH_NUMBER else SmartWordType.NUMBER
                    segGraph.addToken(SmartSegToken(charArray, i, j, wordType, frequency))
                    i = j
                }
                SmartCharType.DELIMITER -> {
                    val j = i + 1
                    val charArray = charArrayOf(sentence[i])
                    segGraph.addToken(
                        SmartSegToken(
                            charArray = charArray,
                            startOffset = i,
                            endOffset = j,
                            wordType = SmartWordType.DELIMITER,
                            weight = SmartChineseUtility.MAX_FREQUENCE,
                        ),
                    )
                    i = j
                }
                else -> {
                    val j = i + 1
                    val charArray = SmartChineseUtility.STRING_CHAR_ARRAY
                    val frequency = wordDict.getFrequency(charArray)
                    segGraph.addToken(SmartSegToken(charArray, i, j, SmartWordType.STRING, frequency))
                    i = j
                }
            }
        }

        val startFreq = wordDict.getFrequency(SmartChineseUtility.START_CHAR_ARRAY)
        segGraph.addToken(
            SmartSegToken(SmartChineseUtility.START_CHAR_ARRAY, -1, 0, SmartWordType.SENTENCE_BEGIN, startFreq),
        )
        val endFreq = wordDict.getFrequency(SmartChineseUtility.END_CHAR_ARRAY)
        segGraph.addToken(
            SmartSegToken(SmartChineseUtility.END_CHAR_ARRAY, length, length + 1, SmartWordType.SENTENCE_END, endFreq),
        )
        return segGraph
    }

    /** Segments [sentence] (without BOS/EOS markers) and returns the optimal token sequence including BOS/EOS. */
    public fun process(sentence: String): List<SmartSegToken> {
        val segGraph = createSegGraph(sentence)
        val biSegGraph = SmartBiSegGraph(segGraph, bigramDict)
        return biSegGraph.getShortPath()
    }
}

/**
 * Segments a sentence with [HHMMSegmenter], materializes surface characters for non-lexicon spans,
 * normalizes tokens with [SmartSegTokenFilter], and applies [sentenceStartOffset], matching Apache
 * Lucene's `org.apache.lucene.analysis.cn.smart.WordSegmenter`.
 */
public class SmartWordSegmenter(
    wordDict: SmartWordDictionary,
    bigramDict: SmartBigramDictionary,
) {
    private val hhmmSegmenter = HHMMSegmenter(wordDict, bigramDict)
    private val tokenFilter = SmartSegTokenFilter()

    /** Segments [sentence] starting at character offset [startOffset], excluding BOS/EOS sentinels. */
    public fun segmentSentence(sentence: String, startOffset: Int): List<SmartSegToken> {
        val raw = hhmmSegmenter.process(sentence)
        if (raw.size <= 2) return emptyList()
        val result = raw.subList(1, raw.size - 1)
        for (st in result) {
            convertSegToken(st, sentence, startOffset)
        }
        return result
    }

    /** Populates concrete characters for non-Hanzi tokens, normalizes them, and shifts offsets. */
    public fun convertSegToken(st: SmartSegToken, sentence: String, sentenceStartOffset: Int): SmartSegToken {
        when (st.wordType) {
            SmartWordType.STRING,
            SmartWordType.NUMBER,
            SmartWordType.FULLWIDTH_NUMBER,
            SmartWordType.FULLWIDTH_STRING,
            -> st.charArray = sentence.substring(st.startOffset, st.endOffset).toCharArray()
        }
        tokenFilter.filter(st)
        st.startOffset += sentenceStartOffset
        st.endOffset += sentenceStartOffset
        return st
    }
}

/**
 * Default stop-word punctuation set (53 terms) matching Apache Lucene's
 * `SmartChineseAnalyzer.getDefaultStopSet()`.
 */
public val SmartChineseStopWords: Set<String> = setOf(
    ",", ".", "`", "-", "_", "=", "?", "'", "|", "\"",
    "(", ")", "{", "}", "[", "]", "<", ">", "*", "#",
    "&", "^", "$", "@", "!", "~", ":", ";", "+", "/",
    "\\", "《", "》", "—", "－", "，", "。", "、", "：", "；",
    "！", "·", "？", "“", "”", "）", "（", "【", "】", "［",
    "］", "●", "\u3000",
)

/**
 * Sentence-splitting Smart Chinese HHMM tokenizer, matching Apache Lucene's
 * `org.apache.lucene.analysis.cn.smart.HMMChineseTokenizer`.
 */
public class HMMChineseTokenizer(
    wordDict: SmartWordDictionary,
    bigramDict: SmartBigramDictionary,
) : Analyzer {
    private val wordSegmenter = SmartWordSegmenter(wordDict, bigramDict)

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<Token>()
        var pos = 0
        for ((sentStart, sentEnd) in splitSentences(text)) {
            val sentence = text.substring(sentStart, sentEnd)
            for (seg in wordSegmenter.segmentSentence(sentence, sentStart)) {
                out.add(
                    Token(
                        term = seg.charArray.concatToString(),
                        position = pos++,
                        startOffset = seg.startOffset,
                        endOffset = seg.endOffset,
                    ),
                )
            }
        }
        return out
    }

    private fun splitSentences(text: String): List<Pair<Int, Int>> {
        val ranges = ArrayList<Pair<Int, Int>>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            val isSentenceBreak = when (ch) {
                '。', '！', '？', '!', '?' -> true
                '.' -> {
                    val prevIsDigit = i > 0 && text[i - 1] in '0'..'9'
                    val nextIsDigit = i + 1 < text.length && text[i + 1] in '0'..'9'
                    val nextIsSpaceOrEnd = i + 1 >= text.length || text[i + 1].isWhitespace() ||
                        SmartChineseUtility.getCharType(text[i + 1]) == SmartCharType.HANZI
                    !(prevIsDigit && nextIsDigit) && nextIsSpaceOrEnd
                }
                '\n', '\r' -> true
                else -> false
            }
            if (isSentenceBreak) {
                var end = i + 1
                while (end < text.length && (text[end] == ' ' || text[end] == '\t' || text[end] == '\r' || text[end] == '\n')) {
                    end++
                }
                ranges.add(start to end)
                start = end
                i = end
            } else {
                i++
            }
        }
        if (start < text.length) {
            ranges.add(start to text.length)
        }
        return ranges
    }
}

/**
 * Full Smart Chinese analyzer pipeline combining [HMMChineseTokenizer], `PorterStemFilter`, and
 * [StopFilter] over [stopWords] (defaulting to [SmartChineseStopWords]), matching Apache Lucene's
 * `org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer`.
 *
 * Intentionally omits Lucene's `createComponents(String)` per RAD-0002 because Kucene analyzers
 * execute their token pipeline via [tokenize].
 */
public class SmartChineseAnalyzer(
    wordDict: SmartWordDictionary,
    bigramDict: SmartBigramDictionary,
    public val stopWords: Set<String> = SmartChineseStopWords,
) : Analyzer {
    private val tokenizer = HMMChineseTokenizer(wordDict, bigramDict)
    private val porter = PorterStemFilter()
    private val stopFilter = if (stopWords.isNotEmpty()) StopFilter(stopWords) else null

    override fun tokenize(fieldName: String, text: String): List<Token> {
        var tokens = tokenizer.tokenize(fieldName, text)
        tokens = porter.filter(tokens)
        if (stopFilter != null) {
            tokens = stopFilter.filter(tokens)
        }
        return tokens
    }

    public companion object {
        /** Returns the default Smart Chinese stop-word set, matching Lucene's `getDefaultStopSet()`. */
        public fun getDefaultStopSet(): Set<String> = SmartChineseStopWords
    }
}
