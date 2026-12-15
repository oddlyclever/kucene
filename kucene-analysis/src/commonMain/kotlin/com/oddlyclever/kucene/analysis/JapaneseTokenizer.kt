package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.morph.CharacterDefinition
import com.oddlyclever.kucene.analysis.morph.ConnectionCosts
import com.oddlyclever.kucene.analysis.morph.GraphvizFormatter
import com.oddlyclever.kucene.analysis.morph.MorphData
import com.oddlyclever.kucene.analysis.morph.MorphDictionary
import com.oddlyclever.kucene.analysis.morph.MorphPrefixMatcher
import com.oddlyclever.kucene.analysis.morph.MorphToken
import com.oddlyclever.kucene.analysis.morph.MorphTokenType
import com.oddlyclever.kucene.analysis.morph.ViterbiNBest
import com.oddlyclever.kucene.analysis.morph.ViterbiPositionNBest

/**
 * Japanese morphological metadata contract, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.dict.JaMorphData`.
 */
public interface JaMorphData : MorphData {
    /** Returns the IPADIC part-of-speech string for word [morphId], or `null` if unavailable. */
    public fun getPartOfSpeech(morphId: Int): String?

    /** Returns the katakana reading for word [morphId] with surface `surface[off until off + len]`. */
    public fun getReading(morphId: Int, surface: CharArray, off: Int, len: Int): String?

    /** Returns the base/dictionary form for inflected word [morphId], or `null` if uninflected. */
    public fun getBaseForm(morphId: Int, surface: CharArray, off: Int, len: Int): String?

    /** Returns the pronunciation string for word [morphId], or `null` if unavailable. */
    public fun getPronunciation(morphId: Int, surface: CharArray, off: Int, len: Int): String?

    /** Returns the inflection type for word [morphId], or `null` if uninflected. */
    public fun getInflectionType(morphId: Int): String?

    /** Returns the inflection form for word [morphId], or `null` if uninflected. */
    public fun getInflectionForm(morphId: Int): String?
}

/**
 * Japanese character category table supporting kanji classification for search-mode decompounding,
 * matching Apache Lucene's `org.apache.lucene.analysis.ja.dict.CharacterDefinition`.
 */
public open class JapaneseCharacterDefinition(
    characterCategoryMap: ByteArray,
    invokeMap: BooleanArray,
    groupMap: BooleanArray,
) : CharacterDefinition(characterCategoryMap, invokeMap, groupMap) {
    /** Returns `true` if [c] belongs to either `KANJI` or `KANJINUMERIC`. */
    public open fun isKanji(c: Char): Boolean {
        val cc = getCharacterClass(c)
        return cc == KANJI || cc == KANJINUMERIC
    }

    public companion object {
        /** Number of IPADIC character categories (`12`). */
        public const val CLASS_COUNT: Int = 12

        /** Character class for unigram fallback (`0`). */
        public const val NGRAM: Byte = 0

        /** Default character class (`1`). */
        public const val DEFAULT: Byte = 1

        /** Whitespace character class (`2`). */
        public const val SPACE: Byte = 2

        /** Symbol/punctuation character class (`3`). */
        public const val SYMBOL: Byte = 3

        /** ASCII / fullwidth numeric digit class (`4`). */
        public const val NUMERIC: Byte = 4

        /** Latin alphabet character class (`5`). */
        public const val ALPHA: Byte = 5

        /** Cyrillic alphabet character class (`6`). */
        public const val CYRILLIC: Byte = 6

        /** Greek alphabet character class (`7`). */
        public const val GREEK: Byte = 7

        /** Hiragana character class (`8`). */
        public const val HIRAGANA: Byte = 8

        /** Katakana character class (`9`). */
        public const val KATAKANA: Byte = 9

        /** Han / Kanji character class (`10`). */
        public const val KANJI: Byte = 10

        /** Kanji numeral character class (`11`). */
        public const val KANJINUMERIC: Byte = 11

        private val CLASS_NAMES = arrayOf(
            "NGRAM",
            "DEFAULT",
            "SPACE",
            "SYMBOL",
            "NUMERIC",
            "ALPHA",
            "CYRILLIC",
            "GREEK",
            "HIRAGANA",
            "KATAKANA",
            "KANJI",
            "KANJINUMERIC",
        )

        /** Resolves an IPADIC character class constant by [characterClassName]. */
        public fun lookupCharacterClass(characterClassName: String): Byte {
            val idx = CLASS_NAMES.indexOf(characterClassName)
            require(idx >= 0) { "Unknown Japanese character class: $characterClassName" }
            return idx.toByte()
        }

        /**
         * Builds a pure-KMP default [JapaneseCharacterDefinition] following IPADIC category
         * ranges and `invoke`/`group` flags (`char.def`).
         */
        public fun defaultDefinition(): JapaneseCharacterDefinition = Builder(CLASS_COUNT, DEFAULT)
            .setClassFlags(NGRAM, invoke = false, group = false)
            .setClassFlags(DEFAULT, invoke = false, group = true)
            .setClassFlags(SPACE, invoke = false, group = true)
            .setClassFlags(SYMBOL, invoke = true, group = true)
            .setClassFlags(NUMERIC, invoke = true, group = true)
            .setClassFlags(ALPHA, invoke = true, group = true)
            .setClassFlags(CYRILLIC, invoke = true, group = true)
            .setClassFlags(GREEK, invoke = true, group = true)
            .setClassFlags(HIRAGANA, invoke = false, group = true)
            .setClassFlags(KATAKANA, invoke = true, group = true)
            .setClassFlags(KANJI, invoke = false, group = false)
            .setClassFlags(KANJINUMERIC, invoke = true, group = true)
            .apply {
                setRange('\u0020', '\u0020', SPACE)
                setRange('\u0009', '\u000D', SPACE)
                setCategory('\u3000', SPACE)
                setCategory('\u00A0', SPACE)
                setRange('\u0021', '\u002F', SYMBOL)
                setRange('\u003A', '\u0040', SYMBOL)
                setRange('\u005B', '\u0060', SYMBOL)
                setRange('\u007B', '\u007E', SYMBOL)
                setRange('\u3001', '\u303F', SYMBOL)
                setRange('\uFF01', '\uFF0F', SYMBOL)
                setRange('\uFF1A', '\uFF20', SYMBOL)
                setRange('\uFF3B', '\uFF40', SYMBOL)
                setRange('\uFF5B', '\uFF65', SYMBOL)
                setRange('0', '9', NUMERIC)
                setRange('０', '９', NUMERIC)
                setRange('A', 'Z', ALPHA)
                setRange('a', 'z', ALPHA)
                setRange('Ａ', 'Ｚ', ALPHA)
                setRange('ａ', 'ｚ', ALPHA)
                setRange('\u0370', '\u03FF', GREEK)
                setRange('\u0400', '\u04FF', CYRILLIC)
                setRange('\u3040', '\u309F', HIRAGANA)
                setRange('\u30A0', '\u30FF', KATAKANA)
                setRange('\uFF66', '\uFF9F', KATAKANA)
                setRange('\u3400', '\u4DBF', KANJI)
                setRange('\u4E00', '\u9FFF', KANJI)
                setRange('\uF900', '\uFAFF', KANJI)
                for (ch in "一二三四五六七八九〇十百千万億兆") {
                    setCategory(ch, KANJINUMERIC)
                }
            }
            .build()
            .let { def ->
                val map = ByteArray(0x10000) { i -> def.getCharacterClass(i.toChar()) }
                val inv = BooleanArray(CLASS_COUNT) { i ->
                    when (i.toByte()) {
                        SYMBOL, NUMERIC, ALPHA, CYRILLIC, GREEK, KATAKANA, KANJINUMERIC -> true
                        else -> false
                    }
                }
                val grp = BooleanArray(CLASS_COUNT) { i ->
                    when (i.toByte()) {
                        NGRAM, KANJI -> false
                        else -> true
                    }
                }
                JapaneseCharacterDefinition(map, inv, grp)
            }

        /** Returns the default [JapaneseCharacterDefinition], matching Lucene's `CharacterDefinition.getInstance()`. */
        public fun getInstance(): JapaneseCharacterDefinition = defaultDefinition()
    }
}

/**
 * Unknown-word dictionary contract for [JapaneseTokenizer].
 *
 * Kucene does not bundle Lucene's multi-MB IPADIC binary tables (`getInstance()` is omitted);
 * callers construct dictionaries via [InMemoryJaUnknownDictionary.Builder] or `BinaryDictionary`.
 */
public interface JapaneseUnknownDictionary : MorphDictionary<JaMorphData> {
    /** Character category table used when grouping unknown characters. */
    public val characterDefinition: JapaneseCharacterDefinition

    /** Returns unknown-word template entry IDs registered for character category [categoryId]. */
    public fun lookupWordIds(categoryId: Int): IntArray

    /**
     * Computes the contiguous unknown-word character span length starting at `text[offset]` up to
     * [len] characters sharing the same character category, matching Lucene's `UnknownDictionary.lookup`.
     */
    public fun lookup(text: CharArray, offset: Int, len: Int): Int {
        if (len <= 0 || !characterDefinition.isGroup(text[offset])) {
            return 1
        }
        val firstClass = characterDefinition.getCharacterClass(text[offset])
        var length = 1
        for (i in 1 until len) {
            if (firstClass == characterDefinition.getCharacterClass(text[offset + i])) {
                length++
            } else {
                break
            }
        }
        return length
    }
}

/**
 * Pure Kotlin Multiplatform in-memory known dictionary implementing [MorphDictionary] and
 * [MorphPrefixMatcher] for [JapaneseTokenizer].
 *
 * Kucene does not bundle Lucene's multi-MB IPADIC binary lexicon (`TokenInfoDictionary.getInstance()`
 * is intentionally omitted); populate entries via [Builder] or [com.oddlyclever.kucene.analysis.ja.dict.DictionaryBuilder].
 */
public class InMemoryJaDictionary private constructor(
    private val leftIds: IntArray,
    private val rightIds: IntArray,
    private val wordCosts: IntArray,
    private val posTags: Array<String?>,
    private val baseForms: Array<String?>,
    private val readings: Array<String?>,
    private val pronunciations: Array<String?>,
    private val inflectionTypes: Array<String?>,
    private val inflectionForms: Array<String?>,
    private val root: TrieNode,
) : MorphDictionary<JaMorphData>, MorphPrefixMatcher {
    private class TrieNode {
        val children: MutableMap<Char, TrieNode> = HashMap(2)
        var wordIds: IntArray? = null
    }

    private inner class Data : JaMorphData {
        override fun getLeftId(morphId: Int): Int = leftIds[morphId]
        override fun getRightId(morphId: Int): Int = rightIds[morphId]
        override fun getWordCost(morphId: Int): Int = wordCosts[morphId]
        override fun getPartOfSpeech(morphId: Int): String? = posTags[morphId]
        override fun getReading(morphId: Int, surface: CharArray, off: Int, len: Int): String? = readings[morphId]
        override fun getBaseForm(morphId: Int, surface: CharArray, off: Int, len: Int): String? = baseForms[morphId]
        override fun getPronunciation(morphId: Int, surface: CharArray, off: Int, len: Int): String? = pronunciations[morphId]
        override fun getInflectionType(morphId: Int): String? = inflectionTypes[morphId]
        override fun getInflectionForm(morphId: Int): String? = inflectionForms[morphId]
    }

    private val morphData: JaMorphData = Data()

    override fun getMorphAttributes(): JaMorphData = morphData

    /** Returns the [com.oddlyclever.kucene.analysis.ja.dict.TokenInfoFST] view backed by this dictionary. */
    public fun getFST(): com.oddlyclever.kucene.analysis.ja.dict.TokenInfoFST =
        com.oddlyclever.kucene.analysis.ja.dict.TokenInfoFST(this)

    override fun matchPrefixes(
        text: CharSequence,
        startPos: Int,
        onMatch: (endPos: Int, wordIds: IntArray) -> Unit,
    ) {
        var node = root
        for (i in startPos until text.length) {
            node = node.children[text[i]] ?: break
            val ids = node.wordIds
            if (ids != null) {
                onMatch(i + 1, ids)
            }
        }
    }

    /** Mutable builder for [InMemoryJaDictionary]. */
    public class Builder {
        private data class Entry(
            val surface: String,
            val leftId: Int,
            val rightId: Int,
            val wordCost: Int,
            val partOfSpeech: String?,
            val baseForm: String?,
            val reading: String?,
            val pronunciation: String?,
            val inflectionType: String?,
            val inflectionForm: String?,
        )

        private val entries = ArrayList<Entry>()

        /** Appends a lexicon entry with IPADIC metadata fields. */
        public fun add(
            surface: String,
            leftId: Int,
            rightId: Int,
            wordCost: Int,
            partOfSpeech: String? = null,
            baseForm: String? = null,
            reading: String? = null,
            pronunciation: String? = null,
            inflectionType: String? = null,
            inflectionForm: String? = null,
        ): Builder = apply {
            require(surface.isNotEmpty()) { "Japanese dictionary surface must not be empty" }
            entries.add(
                Entry(
                    surface = surface,
                    leftId = leftId,
                    rightId = rightId,
                    wordCost = wordCost,
                    partOfSpeech = partOfSpeech,
                    baseForm = baseForm,
                    reading = reading,
                    pronunciation = pronunciation,
                    inflectionType = inflectionType,
                    inflectionForm = inflectionForm,
                ),
            )
        }

        /** Builds an immutable [InMemoryJaDictionary]. */
        public fun build(): InMemoryJaDictionary {
            val n = entries.size
            val leftIds = IntArray(n)
            val rightIds = IntArray(n)
            val wordCosts = IntArray(n)
            val posTags = arrayOfNulls<String>(n)
            val baseForms = arrayOfNulls<String>(n)
            val readings = arrayOfNulls<String>(n)
            val pronunciations = arrayOfNulls<String>(n)
            val inflectionTypes = arrayOfNulls<String>(n)
            val inflectionForms = arrayOfNulls<String>(n)
            val bySurface = LinkedHashMap<String, MutableList<Int>>()
            val root = TrieNode()

            for (id in 0 until n) {
                val e = entries[id]
                leftIds[id] = e.leftId
                rightIds[id] = e.rightId
                wordCosts[id] = e.wordCost
                posTags[id] = e.partOfSpeech
                baseForms[id] = e.baseForm
                readings[id] = e.reading
                pronunciations[id] = e.pronunciation
                inflectionTypes[id] = e.inflectionType
                inflectionForms[id] = e.inflectionForm
                bySurface.getOrPut(e.surface) { ArrayList(1) }.add(id)
            }

            for ((surface, ids) in bySurface) {
                var node = root
                for (ch in surface) {
                    node = node.children.getOrPut(ch) { TrieNode() }
                }
                node.wordIds = ids.toIntArray()
            }

            return InMemoryJaDictionary(
                leftIds = leftIds,
                rightIds = rightIds,
                wordCosts = wordCosts,
                posTags = posTags,
                baseForms = baseForms,
                readings = readings,
                pronunciations = pronunciations,
                inflectionTypes = inflectionTypes,
                inflectionForms = inflectionForms,
                root = root,
            )
        }
    }
}

/**
 * Pure Kotlin Multiplatform in-memory [JapaneseUnknownDictionary] mapping character category IDs
 * to unknown-word template entries.
 */
public class InMemoryJaUnknownDictionary private constructor(
    override val characterDefinition: JapaneseCharacterDefinition,
    private val leftIds: IntArray,
    private val rightIds: IntArray,
    private val wordCosts: IntArray,
    private val posTags: Array<String?>,
    private val categoryMap: Array<IntArray>,
) : JapaneseUnknownDictionary {
    private inner class Data : JaMorphData {
        override fun getLeftId(morphId: Int): Int = leftIds[morphId]
        override fun getRightId(morphId: Int): Int = rightIds[morphId]
        override fun getWordCost(morphId: Int): Int = wordCosts[morphId]
        override fun getPartOfSpeech(morphId: Int): String? = posTags[morphId]
        override fun getReading(morphId: Int, surface: CharArray, off: Int, len: Int): String? = null
        override fun getBaseForm(morphId: Int, surface: CharArray, off: Int, len: Int): String? = null
        override fun getPronunciation(morphId: Int, surface: CharArray, off: Int, len: Int): String? = null
        override fun getInflectionType(morphId: Int): String? = null
        override fun getInflectionForm(morphId: Int): String? = null
    }

    private val morphData: JaMorphData = Data()

    override fun getMorphAttributes(): JaMorphData = morphData

    override fun lookupWordIds(categoryId: Int): IntArray =
        if (categoryId in categoryMap.indices) categoryMap[categoryId] else EMPTY_INT_ARRAY

    /** Mutable builder for [InMemoryJaUnknownDictionary]. */
    public class Builder(
        private val characterDefinition: JapaneseCharacterDefinition =
            JapaneseCharacterDefinition.defaultDefinition(),
    ) {
        private data class Entry(
            val categoryId: Int,
            val leftId: Int,
            val rightId: Int,
            val wordCost: Int,
            val partOfSpeech: String?,
        )

        private val entries = ArrayList<Entry>()

        /** Registers an unknown-word entry for [categoryId] (first entry `0` is `NGRAM`). */
        public fun add(
            categoryId: Byte,
            leftId: Int,
            rightId: Int,
            wordCost: Int,
            partOfSpeech: String? = null,
        ): Builder = apply {
            val idx = categoryId.toInt() and 0xFF
            require(idx < characterDefinition.classCount) {
                "Category ID $idx out of bounds for classCount=${characterDefinition.classCount}"
            }
            entries.add(Entry(idx, leftId, rightId, wordCost, partOfSpeech))
        }

        /** Builds an immutable [InMemoryJaUnknownDictionary]. */
        public fun build(): InMemoryJaUnknownDictionary {
            val n = entries.size
            val leftIds = IntArray(n)
            val rightIds = IntArray(n)
            val wordCosts = IntArray(n)
            val posTags = arrayOfNulls<String>(n)
            val buckets = Array(characterDefinition.classCount) { ArrayList<Int>(1) }

            for (id in 0 until n) {
                val e = entries[id]
                leftIds[id] = e.leftId
                rightIds[id] = e.rightId
                wordCosts[id] = e.wordCost
                posTags[id] = e.partOfSpeech
                buckets[e.categoryId].add(id)
            }

            return InMemoryJaUnknownDictionary(
                characterDefinition = characterDefinition,
                leftIds = leftIds,
                rightIds = rightIds,
                wordCosts = wordCosts,
                posTags = posTags,
                categoryMap = Array(buckets.size) { buckets[it].toIntArray() },
            )
        }
    }

    public companion object {
        private val EMPTY_INT_ARRAY = IntArray(0)
    }
}

/**
 * Analyzed Japanese token carrying morphological attributes resolved from [JaMorphData], matching
 * Apache Lucene's `org.apache.lucene.analysis.ja.Token`.
 */
public class JapaneseToken(
    surfaceForm: CharArray,
    offset: Int,
    length: Int,
    startOffset: Int,
    endOffset: Int,
    public val morphId: Int,
    type: MorphTokenType,
    private val morphData: JaMorphData,
) : MorphToken(surfaceForm, offset, length, startOffset, endOffset, type) {
    /** Returns katakana reading, or `null` if none is available. */
    public fun getReading(): String? = morphData.getReading(morphId, surfaceForm, offset, length)

    /** Returns katakana pronunciation, or `null` if none is available. */
    public fun getPronunciation(): String? = morphData.getPronunciation(morphId, surfaceForm, offset, length)

    /** Returns IPADIC part-of-speech string, or `null` if unavailable. */
    public fun getPartOfSpeech(): String? = morphData.getPartOfSpeech(morphId)

    /** Returns inflection type, or `null` if uninflected. */
    public fun getInflectionType(): String? = morphData.getInflectionType(morphId)

    /** Returns inflection form, or `null` if uninflected. */
    public fun getInflectionForm(): String? = morphData.getInflectionForm(morphId)

    /** Returns base/dictionary form for inflected words, or `null` otherwise. */
    public fun getBaseForm(): String? = morphData.getBaseForm(morphId, surfaceForm, offset, length)

    /** `true` if matched in the system dictionary. */
    public val isKnown: Boolean
        get() = type == MorphTokenType.KNOWN

    /** `true` if synthesized as an unknown word. */
    public val isUnknown: Boolean
        get() = type == MorphTokenType.UNKNOWN

    /** `true` if matched in the user dictionary. */
    public val isUser: Boolean
        get() = type == MorphTokenType.USER

    override fun toString(): String =
        "Token(\"${surfaceFormString()}\" offset=$startOffset length=$length posLen=$positionLength type=$type morphId=$morphId leftID=${morphData.getLeftId(morphId)})"
}

/**
 * Morphological tokenizer for Japanese supporting `NORMAL`, `SEARCH` (compound noun
 * decompounding with optional full-compound output), and `EXTENDED` (unknown-word unigram
 * splitting) modes as well as N-best lattice paths, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.JapaneseTokenizer`.
 */
public class JapaneseTokenizer(
    private val systemMatcher: MorphPrefixMatcher,
    private val systemDictionary: MorphDictionary<out JaMorphData>,
    private val unknownDictionary: JapaneseUnknownDictionary,
    private val connectionCosts: ConnectionCosts,
    private val userDictionary: JapaneseUserDictionary? = null,
    public val discardPunctuation: Boolean = true,
    public val discardCompoundToken: Boolean = true,
    public val mode: Mode = DEFAULT_MODE,
    nBestCost: Int = 0,
) : Analyzer {
    /** Tokenization mode determining compound and unknown-word handling. */
    public enum class Mode {
        /** Ordinary segmentation without search-mode decompounding. */
        NORMAL,

        /** Search-oriented segmentation splitting long compounds while optionally keeping full tokens. */
        SEARCH,

        /** Search-oriented segmentation plus unigram splitting of unknown words. */
        EXTENDED,
    }

    private var currentNBestCost: Int = nBestCost
    private var dotOut: GraphvizFormatter<JaMorphData>? = null

    /** Attaches a [GraphvizFormatter] to record the Viterbi lattice on subsequent [analyze] calls. */
    public fun setGraphvizFormatter(dotOut: GraphvizFormatter<JaMorphData>?) {
        this.dotOut = dotOut
    }

    /** Sets the N-best path cost threshold (`0` disables alternative path emission). */
    public fun setNBestCost(value: Int) {
        currentNBestCost = value
    }

    /** Returns the active N-best path cost threshold. */
    public fun getNBestCost(): Int = currentNBestCost

    private val searchMode: Boolean
    private val extendedMode: Boolean
    private val outputCompounds: Boolean
    private val characterDefinition: JapaneseCharacterDefinition = unknownDictionary.characterDefinition

    init {
        when (mode) {
            Mode.SEARCH -> {
                searchMode = true
                extendedMode = false
                outputCompounds = !discardCompoundToken
            }
            Mode.EXTENDED -> {
                searchMode = true
                extendedMode = true
                outputCompounds = !discardCompoundToken
            }
            Mode.NORMAL -> {
                searchMode = false
                extendedMode = false
                outputCompounds = false
            }
        }
    }

    private inner class JapaneseViterbiNBest(
        private val dotOut: GraphvizFormatter<JaMorphData>?,
    ) : ViterbiNBest<JapaneseToken, JaMorphData>(
        systemMatcher = systemMatcher,
        systemDictionary = systemDictionary,
        userMatcher = userDictionary,
        userDictionary = userDictionary,
        costs = connectionCosts,
    ) {
        init {
            dictionaryMap[MorphTokenType.KNOWN] = systemDictionary
            dictionaryMap[MorphTokenType.UNKNOWN] = unknownDictionary
            if (userDictionary != null) {
                dictionaryMap[MorphTokenType.USER] = userDictionary
            }
            setNBestCost(currentNBestCost)
        }

        private val dictProvider = GraphvizFormatter.DictionaryProvider<JaMorphData> { type ->
            dictionaryMap.getValue(type)
        }

        private fun getDict(type: MorphTokenType): MorphDictionary<out JaMorphData> =
            dictionaryMap.getValue(type)

        override fun shouldSkipProcessUnknownWord(
            unknownWordEndIndex: Int,
            posData: ViterbiPositionNBest,
        ): Boolean = !searchMode && super.shouldSkipProcessUnknownWord(unknownWordEndIndex, posData)

        override fun computePenalty(pos: Int, length: Int): Int {
            if (length > SEARCH_MODE_KANJI_LENGTH) {
                var allKanji = true
                val endPos = pos + length
                for (pos2 in pos until endPos) {
                    if (!characterDefinition.isKanji(input[pos2])) {
                        allKanji = false
                        break
                    }
                }
                if (allKanji) {
                    return (length - SEARCH_MODE_KANJI_LENGTH) * SEARCH_MODE_KANJI_PENALTY
                } else if (length > SEARCH_MODE_OTHER_LENGTH) {
                    return (length - SEARCH_MODE_OTHER_LENGTH) * SEARCH_MODE_OTHER_PENALTY
                }
            }
            return 0
        }

        private fun computeSecondBestThreshold(pos: Int, length: Int): Int =
            computePenalty(pos, length)

        override fun processUnknownWord(anyMatches: Boolean, posData: ViterbiPositionNBest): Int {
            val firstCharacter = input[pos]
            if (!anyMatches || characterDefinition.isInvoke(firstCharacter)) {
                val characterId = characterDefinition.getCharacterClass(firstCharacter).toInt() and 0xFF
                val isPunct = isPunctuation(firstCharacter)

                var unknownWordLength = 1
                if (characterDefinition.isGroup(firstCharacter)) {
                    var posAhead = pos + 1
                    while (posAhead < input.length && unknownWordLength < MAX_UNKNOWN_WORD_LENGTH) {
                        val ch = input[posAhead]
                        if (characterId == (characterDefinition.getCharacterClass(ch).toInt() and 0xFF) &&
                            isPunctuation(ch) == isPunct
                        ) {
                            unknownWordLength++
                            posAhead++
                        } else {
                            break
                        }
                    }
                }

                val wordIds = unknownDictionary.lookupWordIds(characterId)
                val unkAttr = unknownDictionary.getMorphAttributes()
                for (wordId in wordIds) {
                    add(
                        morphData = unkAttr,
                        fromPosData = posData,
                        wordPos = pos,
                        endPos = posData.pos + unknownWordLength,
                        wordId = wordId,
                        type = MorphTokenType.UNKNOWN,
                        addPenalty = false,
                    )
                }
                return unknownWordLength
            }
            return 0
        }

        override fun backtrace(endPosData: ViterbiPositionNBest, fromIdx: Int) {
            val endPos = endPosData.pos
            if (endPos == lastBackTracePos) {
                return
            }

            val fragment = input.substring(lastBackTracePos, endPos).toCharArray()

            dotOut?.onBacktrace(
                dictProvider = dictProvider,
                positions = positions,
                lastBackTracePos = lastBackTracePos,
                endPosData = endPosData,
                fromIdx = fromIdx,
                fragment = input,
                isEnd = end,
            )

            var posCursor = endPos
            var bestIdx = fromIdx
            var altToken: JapaneseToken? = null
            var lastLeftWordId = -1
            var backCount = 0

            while (posCursor > lastBackTracePos) {
                val posData = positions.get(posCursor)
                var backPos = posData.getBackPos(bestIdx)
                var length = posCursor - backPos
                var backType = posData.getBackType(bestIdx)
                var backId = posData.getBackId(bestIdx)
                var nextBestIdx = posData.getBackIndex(bestIdx)

                if (searchMode && altToken == null && backType != MorphTokenType.USER) {
                    val penalty = computeSecondBestThreshold(backPos, posCursor - backPos)
                    if (penalty > 0) {
                        var maxCost = posData.getCost(bestIdx) + penalty
                        if (lastLeftWordId != -1) {
                            maxCost += costs.get(getDict(backType).getRightId(backId), lastLeftWordId)
                        }

                        pruneAndRescore(backPos, posCursor, posData.getBackIndex(bestIdx))

                        var leastCost = Int.MAX_VALUE
                        var leastIdx = -1
                        for (idx in 0 until posData.count) {
                            var cost = posData.getCost(idx)
                            if (lastLeftWordId != -1) {
                                cost += costs.get(
                                    getDict(posData.getBackType(idx)).getRightId(posData.getBackId(idx)),
                                    lastLeftWordId,
                                )
                            }
                            if (cost < leastCost) {
                                leastCost = cost
                                leastIdx = idx
                            }
                        }

                        if (leastIdx != -1 && leastCost <= maxCost && posData.getBackPos(leastIdx) != backPos) {
                            altToken = JapaneseToken(
                                surfaceForm = fragment,
                                offset = backPos - lastBackTracePos,
                                length = length,
                                startOffset = backPos,
                                endOffset = backPos + length,
                                morphId = backId,
                                type = backType,
                                morphData = getDict(backType).getMorphAttributes(),
                            )
                            bestIdx = leastIdx
                            nextBestIdx = posData.getBackIndex(bestIdx)

                            backPos = posData.getBackPos(bestIdx)
                            length = posCursor - backPos
                            backType = posData.getBackType(bestIdx)
                            backId = posData.getBackId(bestIdx)
                            backCount = 0
                        }
                    }
                }

                val offset = backPos - lastBackTracePos
                if (altToken != null && altToken.startOffset >= backPos) {
                    if (outputCompounds && backCount > 0) {
                        backCount++
                        altToken.positionLength = backCount
                        pending.add(altToken)
                    }
                    altToken = null
                }

                val dict = getDict(backType)
                if (backType == MorphTokenType.USER) {
                    val uDict = userDictionary!!
                    val wordIdAndLength = uDict.lookupSegmentation(backId)
                    val wordId = wordIdAndLength[0]
                    var current = 0
                    val segCount = wordIdAndLength.size - 1
                    val addedStart = pending.size
                    for (j in 1 until wordIdAndLength.size) {
                        val len = wordIdAndLength[j]
                        val startOffset = current + backPos
                        pending.add(
                            JapaneseToken(
                                surfaceForm = fragment,
                                offset = current + offset,
                                length = len,
                                startOffset = startOffset,
                                endOffset = startOffset + len,
                                morphId = wordId + j - 1,
                                type = MorphTokenType.USER,
                                morphData = dict.getMorphAttributes(),
                            ),
                        )
                        current += len
                    }
                    pending.subList(addedStart, pending.size).reverse()
                    backCount += segCount
                } else {
                    if (extendedMode && backType == MorphTokenType.UNKNOWN) {
                        var unigramTokenCount = 0
                        var i = length - 1
                        while (i >= 0) {
                            var charLen = 1
                            if (i > 0 && fragment[offset + i].isLowSurrogate()) {
                                i--
                                charLen = 2
                            }
                            if (!discardPunctuation || !isPunctuation(fragment[offset + i])) {
                                val startOffset = backPos + i
                                pending.add(
                                    JapaneseToken(
                                        surfaceForm = fragment,
                                        offset = offset + i,
                                        length = charLen,
                                        startOffset = startOffset,
                                        endOffset = startOffset + charLen,
                                        morphId = JapaneseCharacterDefinition.NGRAM.toInt(),
                                        type = MorphTokenType.UNKNOWN,
                                        morphData = unknownDictionary.getMorphAttributes(),
                                    ),
                                )
                                unigramTokenCount++
                            }
                            i--
                        }
                        backCount += unigramTokenCount
                    } else if (!discardPunctuation || length == 0 || !isPunctuation(fragment[offset])) {
                        pending.add(
                            JapaneseToken(
                                surfaceForm = fragment,
                                offset = offset,
                                length = length,
                                startOffset = backPos,
                                endOffset = backPos + length,
                                morphId = backId,
                                type = backType,
                                morphData = dict.getMorphAttributes(),
                            ),
                        )
                        backCount++
                    }
                }

                lastLeftWordId = dict.getLeftId(backId)
                posCursor = backPos
                bestIdx = nextBestIdx
            }

            lastBackTracePos = endPos
            positions.freeBefore(endPos)
        }

        private fun pruneAndRescore(startPos: Int, endPos: Int, bestStartIdx: Int) {
            for (p in endPos downTo startPos + 1) {
                val posData = positions.get(p)
                for (arcIdx in 0 until posData.count) {
                    val backPos = posData.getBackPos(arcIdx)
                    if (backPos >= startPos) {
                        positions.get(backPos).addForward(
                            forwardPosValue = p,
                            forwardIndexValue = arcIdx,
                            forwardIdValue = posData.getBackId(arcIdx),
                            forwardTypeValue = posData.getBackType(arcIdx),
                        )
                    }
                }
                if (p != startPos) {
                    posData.setCount(0)
                }
            }

            for (p in startPos until endPos) {
                val posData = positions.get(p)
                if (posData.count == 0) {
                    posData.setForwardCount(0)
                    continue
                }

                if (p == startPos) {
                    val rightId = if (startPos == 0) {
                        0
                    } else {
                        getDict(posData.getBackType(bestStartIdx)).getRightId(posData.getBackId(bestStartIdx))
                    }
                    val pathCost = posData.getCost(bestStartIdx)
                    for (forwardArcIdx in 0 until posData.getForwardCount()) {
                        val forwardType = posData.getForwardType(forwardArcIdx)
                        val dict2 = getDict(forwardType)
                        val wordId = posData.getForwardId(forwardArcIdx)
                        val toPos = posData.getForwardPos(forwardArcIdx)
                        val newCost = pathCost +
                            dict2.getWordCost(wordId) +
                            costs.get(rightId, dict2.getLeftId(wordId)) +
                            computePenalty(p, toPos - p)
                        positions.get(toPos).add(
                            cost = newCost,
                            lastRightId = dict2.getRightId(wordId),
                            backPos = p,
                            backWordPos = -1,
                            backIndex = bestStartIdx,
                            backId = wordId,
                            backType = forwardType,
                        )
                    }
                } else {
                    for (forwardArcIdx in 0 until posData.getForwardCount()) {
                        val forwardType = posData.getForwardType(forwardArcIdx)
                        val toPos = posData.getForwardPos(forwardArcIdx)
                        add(
                            morphData = getDict(forwardType).getMorphAttributes(),
                            fromPosData = posData,
                            wordPos = p,
                            endPos = toPos,
                            wordId = posData.getForwardId(forwardArcIdx),
                            type = forwardType,
                            addPenalty = true,
                        )
                    }
                }
                posData.setForwardCount(0)
            }
        }

        override fun registerNode(node: Int) {
            val lat = lattice!!
            val left = lat.getNodeLeft(node)
            val right = lat.getNodeRight(node)
            val absLeft = lat.rootBase + left
            val absRight = lat.rootBase + right
            val len = right - left
            val type = lat.getNodeDicType(node)
            val fragment = input.substring(absLeft, absRight).toCharArray()

            if (!discardPunctuation || !isPunctuation(fragment[0])) {
                if (type == MorphTokenType.USER) {
                    val uDict = userDictionary!!
                    val wordIdAndLength = uDict.lookupSegmentation(lat.getNodeWordId(node))
                    val wordId = wordIdAndLength[0]
                    pending.add(
                        JapaneseToken(
                            surfaceForm = fragment,
                            offset = 0,
                            length = len,
                            startOffset = absLeft,
                            endOffset = absRight,
                            morphId = wordId,
                            type = MorphTokenType.USER,
                            morphData = uDict.getMorphAttributes(),
                        ),
                    )
                    var current = 0
                    for (j in 1 until wordIdAndLength.size) {
                        val subLen = wordIdAndLength[j]
                        if (subLen < len) {
                            val startOffset = absLeft + current
                            pending.add(
                                JapaneseToken(
                                    surfaceForm = fragment,
                                    offset = current,
                                    length = subLen,
                                    startOffset = startOffset,
                                    endOffset = startOffset + subLen,
                                    morphId = wordId + j - 1,
                                    type = MorphTokenType.USER,
                                    morphData = uDict.getMorphAttributes(),
                                ),
                            )
                        }
                        current += subLen
                    }
                } else {
                    pending.add(
                        JapaneseToken(
                            surfaceForm = fragment,
                            offset = 0,
                            length = len,
                            startOffset = absLeft,
                            endOffset = absRight,
                            morphId = lat.getNodeWordId(node),
                            type = type,
                            morphData = getDict(type).getMorphAttributes(),
                        ),
                    )
                }
            }
        }
    }

    /** Segments [text] into ordered [JapaneseToken] entries preserving all morphological metadata. */
    public fun analyze(text: String): List<JapaneseToken> {
        if (text.isEmpty()) return emptyList()
        val runner = JapaneseViterbiNBest(dotOut = dotOut)
        runner.resetInput(text)
        val out = ArrayList<JapaneseToken>()
        while (runner.pending.isNotEmpty() || !runner.end) {
            if (runner.pending.isEmpty()) {
                runner.forward()
            }
            while (runner.pending.isNotEmpty()) {
                out.add(runner.pending.removeAt(runner.pending.lastIndex))
            }
        }
        return out
    }

    override fun tokenize(fieldName: String, text: String): List<Token> {
        val analyzed = analyze(text)
        if (analyzed.isEmpty()) return emptyList()
        val out = ArrayList<Token>(analyzed.size)
        var lastTokenPos = -1
        var currentPos = -1
        val outputNBest = currentNBestCost > 0
        for (token in analyzed) {
            val posInc: Int
            val posLen: Int
            if (token.startOffset == lastTokenPos) {
                posInc = 0
                posLen = token.positionLength
            } else if (outputNBest) {
                posInc = 1
                posLen = token.positionLength
            } else {
                posInc = 1
                posLen = 1
            }
            currentPos += posInc
            out.add(
                Token(
                    term = token.surfaceFormString(),
                    position = currentPos,
                    startOffset = token.startOffset,
                    endOffset = token.endOffset,
                    positionLength = posLen,
                ),
            )
            lastTokenPos = token.startOffset
        }
        return out
    }

    /**
     * Tokenizes [text] into [JapaneseMorphToken] entries suitable for [JapaneseAnalyzer] filter
     * pipelines.
     */
    public fun tokenizeMorph(text: String): List<JapaneseMorphToken> {
        val analyzed = analyze(text)
        if (analyzed.isEmpty()) return emptyList()
        val out = ArrayList<JapaneseMorphToken>(analyzed.size)
        var lastTokenPos = -1
        var currentPos = -1
        val outputNBest = currentNBestCost > 0
        for (tok in analyzed) {
            val posInc: Int
            val posLen: Int
            if (tok.startOffset == lastTokenPos) {
                posInc = 0
                posLen = tok.positionLength
            } else if (outputNBest) {
                posInc = 1
                posLen = tok.positionLength
            } else {
                posInc = 1
                posLen = 1
            }
            currentPos += posInc
            out.add(
                JapaneseMorphToken(
                    token = Token(
                        term = tok.surfaceFormString(),
                        position = currentPos,
                        startOffset = tok.startOffset,
                        endOffset = tok.endOffset,
                        positionLength = posLen,
                    ),
                    baseForm = tok.getBaseForm(),
                    reading = tok.getReading(),
                    partOfSpeech = tok.getPartOfSpeech(),
                ),
            )
            lastTokenPos = tok.startOffset
        }
        return out
    }

    /**
     * Tokenizes [text] into [JapaneseCompletionInput] entries suitable for
     * [JapaneseCompletionAnalyzer].
     */
    public fun tokenizeCompletion(text: String): List<JapaneseCompletionInput> {
        val analyzed = analyze(text)
        if (analyzed.isEmpty()) return emptyList()
        return analyzed.map { tok ->
            JapaneseCompletionInput(
                surface = tok.surfaceFormString(),
                reading = tok.getReading(),
                startOffset = tok.startOffset,
                endOffset = tok.endOffset,
            )
        }
    }

    private fun probeDelta(inText: String, requiredToken: String): Int {
        val start = inText.indexOf(requiredToken)
        if (start < 0) return -1

        var delta = Int.MAX_VALUE
        val savedNBestCost = currentNBestCost
        setNBestCost(1)
        try {
            val runner = JapaneseViterbiNBest(dotOut = null)
            runner.resetInput(inText)
            var prevRootBase = -1
            while (runner.pending.isNotEmpty() || !runner.end) {
                if (runner.pending.isEmpty()) {
                    runner.forward()
                }
                if (runner.pending.isEmpty()) break
                runner.pending.removeAt(runner.pending.lastIndex)
                val rootBase = runner.getLatticeRootBase()
                if (rootBase != prevRootBase) {
                    prevRootBase = rootBase
                    delta = minOf(delta, runner.probeDelta(start, start + requiredToken.length))
                }
            }
        } finally {
            setNBestCost(savedNBestCost)
        }
        return if (delta == Int.MAX_VALUE) -1 else delta
    }

    /**
     * Computes the minimum N-best cost delta required to surface all `/`‑separated `input-token`
     * pairs in [examples], matching Apache Lucene's `JapaneseTokenizer.calcNBestCost`.
     */
    public fun calcNBestCost(examples: String): Int {
        var maxDelta = 0
        for (example in examples.split('/')) {
            if (example.isEmpty()) continue
            val pair = example.split('-')
            require(pair.size == 2) {
                "Unexpected example form: $example (expected two '-')"
            }
            maxDelta = maxOf(maxDelta, probeDelta(pair[0], pair[1]))
        }
        return maxDelta
    }

    /** Renders the Graphviz DOT representation of the Viterbi lattice for [text]. */
    public fun formatDot(text: String): String {
        val formatter = GraphvizFormatter<JaMorphData>(connectionCosts)
        if (text.isEmpty()) return formatter.finish()
        val runner = JapaneseViterbiNBest(dotOut = formatter)
        runner.resetInput(text)
        while (!runner.end) {
            runner.forward()
            runner.pending.clear()
        }
        return formatter.finish()
    }

    public companion object {
        /** Default tokenization mode ([Mode.SEARCH]). */
        public val DEFAULT_MODE: Mode = Mode.SEARCH

        private const val SEARCH_MODE_KANJI_LENGTH: Int = 2
        private const val SEARCH_MODE_OTHER_LENGTH: Int = 7
        private const val SEARCH_MODE_KANJI_PENALTY: Int = 3000
        private const val SEARCH_MODE_OTHER_PENALTY: Int = 1700

        private fun isPunctuation(ch: Char): Boolean = when (ch.category) {
            CharCategory.SPACE_SEPARATOR,
            CharCategory.LINE_SEPARATOR,
            CharCategory.PARAGRAPH_SEPARATOR,
            CharCategory.CONTROL,
            CharCategory.FORMAT,
            CharCategory.DASH_PUNCTUATION,
            CharCategory.START_PUNCTUATION,
            CharCategory.END_PUNCTUATION,
            CharCategory.CONNECTOR_PUNCTUATION,
            CharCategory.OTHER_PUNCTUATION,
            CharCategory.MATH_SYMBOL,
            CharCategory.CURRENCY_SYMBOL,
            CharCategory.MODIFIER_SYMBOL,
            CharCategory.OTHER_SYMBOL,
            CharCategory.INITIAL_QUOTE_PUNCTUATION,
            CharCategory.FINAL_QUOTE_PUNCTUATION,
            -> true
            else -> false
        }
    }
}
