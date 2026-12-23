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
import com.oddlyclever.kucene.analysis.morph.Viterbi
import com.oddlyclever.kucene.analysis.morph.ViterbiPosition

/**
 * Korean morphological metadata contract, matching Apache Lucene's
 * `org.apache.lucene.analysis.ko.dict.KoMorphData`.
 */
public interface KoMorphData : MorphData {
    /** Returns the [KoreanPOS.Type] of word [morphId] (`MORPHEME`, `COMPOUND`, `INFLECT`, or `PREANALYSIS`). */
    public fun getPOSType(morphId: Int): KoreanPOS.Type

    /** Returns the left [KoreanPOS.Tag] of word [morphId]. */
    public fun getLeftPOS(morphId: Int): KoreanPOS.Tag

    /** Returns the right [KoreanPOS.Tag] of word [morphId]. */
    public fun getRightPOS(morphId: Int): KoreanPOS.Tag

    /** Returns the Hangul reading of word [morphId] (used primarily for Hanja transcription), or `null`. */
    public fun getReading(morphId: Int): String?

    /** Returns decomposed [Morpheme] entries for [morphId] over `surfaceForm[off until off + len]`, or `null`. */
    public fun getMorphemes(
        morphId: Int,
        surfaceForm: CharArray,
        off: Int,
        len: Int,
    ): Array<Morpheme>?

    /**
     * Single sub-morpheme inside a decomposed compound noun entry, matching Apache Lucene's
     * `org.apache.lucene.analysis.ko.dict.KoMorphData.Morpheme`.
     */
    public data class Morpheme(
        /** Sejong POS tag of this sub-morpheme. */
        public val posTag: KoreanPOS.Tag,
        /** Surface string of this sub-morpheme. */
        public val surfaceForm: String,
    )
}

/**
 * Korean character category table with Hangul/Hanja helpers, matching Apache Lucene's
 * `org.apache.lucene.analysis.ko.dict.CharacterDefinition`.
 */
public open class KoreanCharacterDefinition(
    characterCategoryMap: ByteArray,
    invokeMap: BooleanArray,
    groupMap: BooleanArray,
) : CharacterDefinition(characterCategoryMap, invokeMap, groupMap) {
    /** Returns `true` if [c] is classified as `HANJA` or `HANJANUMERIC`. */
    public open fun isHanja(c: Char): Boolean {
        val cc = getCharacterClass(c)
        return cc == HANJA || cc == HANJANUMERIC
    }

    /** Returns `true` if [c] is classified as `HANGUL`. */
    public open fun isHangul(c: Char): Boolean = getCharacterClass(c) == HANGUL

    /** Returns `true` if Hangul syllable [ch] carries a final consonant (jongseong / coda). */
    public open fun hasCoda(ch: Char): Boolean = ((ch.code - 0xAC00) % 0x001C) != 0

    public companion object {
        /** Number of MeCab-ko-dic character categories (`14`). */
        public const val CLASS_COUNT: Int = 14

        /** Unigram fallback class (`0`). */
        public const val NGRAM: Byte = 0

        /** Default character class (`1`). */
        public const val DEFAULT: Byte = 1

        /** Whitespace character class (`2`). */
        public const val SPACE: Byte = 2

        /** Symbol/punctuation character class (`3`). */
        public const val SYMBOL: Byte = 3

        /** Digit character class (`4`). */
        public const val NUMERIC: Byte = 4

        /** Latin alphabet character class (`5`). */
        public const val ALPHA: Byte = 5

        /** Cyrillic character class (`6`). */
        public const val CYRILLIC: Byte = 6

        /** Greek character class (`7`). */
        public const val GREEK: Byte = 7

        /** Hiragana character class (`8`). */
        public const val HIRAGANA: Byte = 8

        /** Katakana character class (`9`). */
        public const val KATAKANA: Byte = 9

        /** Japanese Kanji character class (`10`). */
        public const val KANJI: Byte = 10

        /** Hangul character class (`11`). */
        public const val HANGUL: Byte = 11

        /** Korean Hanja character class (`12`). */
        public const val HANJA: Byte = 12

        /** Korean Hanja numeral character class (`13`). */
        public const val HANJANUMERIC: Byte = 13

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
            "HANGUL",
            "HANJA",
            "HANJANUMERIC",
        )

        /** Resolves a MeCab-ko-dic character class constant by [characterClassName]. */
        public fun lookupCharacterClass(characterClassName: String): Byte {
            val idx = CLASS_NAMES.indexOf(characterClassName)
            require(idx >= 0) { "Unknown Korean character class: $characterClassName" }
            return idx.toByte()
        }

        /**
         * Builds a pure-KMP default [KoreanCharacterDefinition] covering Hangul, Hanja, symbols,
         * numerics, Latin, and space ranges.
         */
        public fun defaultDefinition(): KoreanCharacterDefinition = Builder(CLASS_COUNT, DEFAULT)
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
                setCategory('\u318D', SYMBOL)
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
                setRange('\u1100', '\u11FF', HANGUL)
                setRange('\u3130', '\u318F', HANGUL)
                setCategory('\u318D', SYMBOL)
                setRange('\uA960', '\uA97F', HANGUL)
                setRange('\uAC00', '\uD7AF', HANGUL)
                setRange('\uD7B0', '\uD7FF', HANGUL)
                setRange('\u3400', '\u4DBF', HANJA)
                setRange('\u4E00', '\u9FFF', HANJA)
                setRange('\uF900', '\uFAFF', HANJA)
                for (ch in "一二三四五六七八九〇十百千万億兆") {
                    setCategory(ch, HANJANUMERIC)
                }
            }
            .build()
            .let { def ->
                val map = ByteArray(0x10000) { i -> def.getCharacterClass(i.toChar()) }
                val inv = BooleanArray(CLASS_COUNT) { i ->
                    when (i.toByte()) {
                        SYMBOL, NUMERIC, ALPHA, CYRILLIC, GREEK, HANGUL, HANJA, HANJANUMERIC -> true
                        else -> false
                    }
                }
                val grp = BooleanArray(CLASS_COUNT) { i ->
                    when (i.toByte()) {
                        NGRAM -> false
                        else -> true
                    }
                }
                KoreanCharacterDefinition(map, inv, grp)
            }

        /** Returns the default [KoreanCharacterDefinition], matching Lucene's `CharacterDefinition.getInstance()`. */
        public fun getInstance(): KoreanCharacterDefinition = defaultDefinition()
    }
}

/**
 * Unknown-word dictionary contract for [KoreanTokenizer].
 *
 * Kucene does not bundle Lucene's multi-MB mecab-ko-dic binary tables (`getInstance()` is omitted);
 * callers construct dictionaries via [InMemoryKoUnknownDictionary.Builder] or `BinaryDictionary`.
 */
public interface KoreanUnknownDictionary : MorphDictionary<KoMorphData> {
    /** Character category table used during Korean unknown-word grouping. */
    public val characterDefinition: KoreanCharacterDefinition

    /** Returns unknown-word template entry IDs registered for character category [categoryId]. */
    public fun lookupWordIds(categoryId: Int): IntArray
}

/**
 * Pure Kotlin Multiplatform in-memory known dictionary implementing [MorphDictionary] and
 * [MorphPrefixMatcher] for [KoreanTokenizer].
 */
public class InMemoryKoDictionary private constructor(
    private val leftIds: IntArray,
    private val rightIds: IntArray,
    private val wordCosts: IntArray,
    private val posTypes: Array<KoreanPOS.Type>,
    private val leftPos: Array<KoreanPOS.Tag>,
    private val rightPos: Array<KoreanPOS.Tag>,
    private val readings: Array<String?>,
    private val morphemes: Array<Array<KoreanMorpheme>?>,
    private val root: TrieNode,
) : MorphDictionary<KoMorphData>, MorphPrefixMatcher {
    private class TrieNode {
        val children: MutableMap<Char, TrieNode> = HashMap(2)
        var wordIds: IntArray? = null
    }

    private inner class Data : KoMorphData {
        override fun getLeftId(morphId: Int): Int = leftIds[morphId]
        override fun getRightId(morphId: Int): Int = rightIds[morphId]
        override fun getWordCost(morphId: Int): Int = wordCosts[morphId]
        override fun getPOSType(morphId: Int): KoreanPOS.Type = posTypes[morphId]
        override fun getLeftPOS(morphId: Int): KoreanPOS.Tag = leftPos[morphId]
        override fun getRightPOS(morphId: Int): KoreanPOS.Tag = rightPos[morphId]
        override fun getReading(morphId: Int): String? = readings[morphId]
        override fun getMorphemes(
            morphId: Int,
            surfaceForm: CharArray,
            off: Int,
            len: Int,
        ): Array<KoreanMorpheme>? = morphemes[morphId]
    }

    private val morphData: KoMorphData = Data()

    override fun getMorphAttributes(): KoMorphData = morphData

    /** Returns the [com.oddlyclever.kucene.analysis.ko.dict.TokenInfoFST] view backed by this dictionary. */
    public fun getFST(): com.oddlyclever.kucene.analysis.ko.dict.TokenInfoFST =
        com.oddlyclever.kucene.analysis.ko.dict.TokenInfoFST(this)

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

    /** Mutable builder for [InMemoryKoDictionary]. */
    public class Builder {
        private data class Entry(
            val surface: String,
            val leftId: Int,
            val rightId: Int,
            val wordCost: Int,
            val posType: KoreanPOS.Type,
            val leftPos: KoreanPOS.Tag,
            val rightPos: KoreanPOS.Tag,
            val reading: String?,
            val morphemes: Array<KoreanMorpheme>?,
        )

        private val entries = ArrayList<Entry>()

        /** Appends a Korean lexicon entry with Sejong POS, reading, and optional sub-morphemes. */
        public fun add(
            surface: String,
            leftId: Int,
            rightId: Int,
            wordCost: Int,
            posType: KoreanPOS.Type = KoreanPOS.Type.MORPHEME,
            leftPos: KoreanPOS.Tag = KoreanPOS.Tag.NNG,
            rightPos: KoreanPOS.Tag = leftPos,
            reading: String? = null,
            morphemes: Array<KoreanMorpheme>? = null,
        ): Builder = apply {
            require(surface.isNotEmpty()) { "Korean dictionary surface must not be empty" }
            entries.add(
                Entry(
                    surface = surface,
                    leftId = leftId,
                    rightId = rightId,
                    wordCost = wordCost,
                    posType = posType,
                    leftPos = leftPos,
                    rightPos = rightPos,
                    reading = reading,
                    morphemes = morphemes,
                ),
            )
        }

        /** Builds an immutable [InMemoryKoDictionary]. */
        public fun build(): InMemoryKoDictionary {
            val n = entries.size
            val leftIds = IntArray(n)
            val rightIds = IntArray(n)
            val wordCosts = IntArray(n)
            val posTypes = Array(n) { KoreanPOS.Type.MORPHEME }
            val leftPos = Array(n) { KoreanPOS.Tag.NNG }
            val rightPos = Array(n) { KoreanPOS.Tag.NNG }
            val readings = arrayOfNulls<String>(n)
            val morphemes = arrayOfNulls<Array<KoreanMorpheme>>(n)
            val bySurface = LinkedHashMap<String, MutableList<Int>>()
            val root = TrieNode()

            for (id in 0 until n) {
                val e = entries[id]
                leftIds[id] = e.leftId
                rightIds[id] = e.rightId
                wordCosts[id] = e.wordCost
                posTypes[id] = e.posType
                leftPos[id] = e.leftPos
                rightPos[id] = e.rightPos
                readings[id] = e.reading
                morphemes[id] = e.morphemes
                bySurface.getOrPut(e.surface) { ArrayList(1) }.add(id)
            }

            for ((surface, ids) in bySurface) {
                var node = root
                for (ch in surface) {
                    node = node.children.getOrPut(ch) { TrieNode() }
                }
                node.wordIds = ids.toIntArray()
            }

            return InMemoryKoDictionary(
                leftIds = leftIds,
                rightIds = rightIds,
                wordCosts = wordCosts,
                posTypes = posTypes,
                leftPos = leftPos,
                rightPos = rightPos,
                readings = readings,
                morphemes = morphemes,
                root = root,
            )
        }
    }
}

/**
 * Pure Kotlin Multiplatform in-memory [KoreanUnknownDictionary] mapping character category IDs
 * to unknown-word template entries.
 */
public class InMemoryKoUnknownDictionary private constructor(
    override val characterDefinition: KoreanCharacterDefinition,
    private val leftIds: IntArray,
    private val rightIds: IntArray,
    private val wordCosts: IntArray,
    private val posTags: Array<KoreanPOS.Tag>,
    private val categoryMap: Array<IntArray>,
) : KoreanUnknownDictionary {
    private inner class Data : KoMorphData {
        override fun getLeftId(morphId: Int): Int = leftIds[morphId]
        override fun getRightId(morphId: Int): Int = rightIds[morphId]
        override fun getWordCost(morphId: Int): Int = wordCosts[morphId]
        override fun getPOSType(morphId: Int): KoreanPOS.Type = KoreanPOS.Type.MORPHEME
        override fun getLeftPOS(morphId: Int): KoreanPOS.Tag = posTags[morphId]
        override fun getRightPOS(morphId: Int): KoreanPOS.Tag = posTags[morphId]
        override fun getReading(morphId: Int): String? = null
        override fun getMorphemes(
            morphId: Int,
            surfaceForm: CharArray,
            off: Int,
            len: Int,
        ): Array<KoreanMorpheme>? = null
    }

    private val morphData: KoMorphData = Data()

    override fun getMorphAttributes(): KoMorphData = morphData

    override fun lookupWordIds(categoryId: Int): IntArray =
        if (categoryId in categoryMap.indices) categoryMap[categoryId] else EMPTY_INT_ARRAY

    /** Mutable builder for [InMemoryKoUnknownDictionary]. */
    public class Builder(
        private val characterDefinition: KoreanCharacterDefinition =
            KoreanCharacterDefinition.defaultDefinition(),
    ) {
        private data class Entry(
            val categoryId: Int,
            val leftId: Int,
            val rightId: Int,
            val wordCost: Int,
            val posTag: KoreanPOS.Tag,
        )

        private val entries = ArrayList<Entry>()

        /** Registers an unknown-word template entry for [categoryId]. */
        public fun add(
            categoryId: Byte,
            leftId: Int,
            rightId: Int,
            wordCost: Int,
            posTag: KoreanPOS.Tag = KoreanPOS.Tag.UNKNOWN,
        ): Builder = apply {
            val idx = categoryId.toInt() and 0xFF
            require(idx < characterDefinition.classCount) {
                "Category ID $idx out of bounds for classCount=${characterDefinition.classCount}"
            }
            entries.add(Entry(idx, leftId, rightId, wordCost, posTag))
        }

        /** Builds an immutable [InMemoryKoUnknownDictionary]. */
        public fun build(): InMemoryKoUnknownDictionary {
            val n = entries.size
            val leftIds = IntArray(n)
            val rightIds = IntArray(n)
            val wordCosts = IntArray(n)
            val posTags = Array(n) { KoreanPOS.Tag.UNKNOWN }
            val buckets = Array(characterDefinition.classCount) { ArrayList<Int>(1) }

            for (id in 0 until n) {
                val e = entries[id]
                leftIds[id] = e.leftId
                rightIds[id] = e.rightId
                wordCosts[id] = e.wordCost
                posTags[id] = e.posTag
                buckets[e.categoryId].add(id)
            }

            return InMemoryKoUnknownDictionary(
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
 * Base class for analyzed Korean tokens carrying Sejong POS and optional Hangul reading metadata,
 * matching Apache Lucene's `org.apache.lucene.analysis.ko.Token`.
 */
public abstract class KoreanToken protected constructor(
    surfaceForm: CharArray,
    offset: Int,
    length: Int,
    startOffset: Int,
    endOffset: Int,
    type: MorphTokenType,
) : MorphToken(surfaceForm, offset, length, startOffset, endOffset, type) {
    /** Returns the [KoreanPOS.Type] of this token. */
    public abstract fun getPOSType(): KoreanPOS.Type

    /** Returns the left part-of-speech tag. */
    public abstract fun getLeftPOS(): KoreanPOS.Tag

    /** Returns the right part-of-speech tag. */
    public abstract fun getRightPOS(): KoreanPOS.Tag

    /** Returns the optional Hangul reading (for Hanja transcriptions), or `null`. */
    public abstract fun getReading(): String?

    /** Returns the decomposed [KoreanMorpheme] entries for compound/inflected tokens, or `null`. */
    public abstract fun getMorphemes(): Array<KoreanMorpheme>?
}

/**
 * Korean token backed by an entry in a [KoMorphData] dictionary, matching Apache Lucene's
 * `org.apache.lucene.analysis.ko.DictionaryToken`.
 */
public class KoreanDictionaryToken(
    type: MorphTokenType,
    private val morphAtts: KoMorphData,
    public val wordId: Int,
    surfaceForm: CharArray,
    offset: Int,
    length: Int,
    startOffset: Int,
    endOffset: Int,
) : KoreanToken(surfaceForm, offset, length, startOffset, endOffset, type) {
    /** `true` if matched in the system dictionary. */
    public val isKnown: Boolean
        get() = type == MorphTokenType.KNOWN

    /** `true` if synthesized as an unknown word. */
    public val isUnknown: Boolean
        get() = type == MorphTokenType.UNKNOWN

    /** `true` if matched in the user dictionary. */
    public val isUser: Boolean
        get() = type == MorphTokenType.USER

    override fun getPOSType(): KoreanPOS.Type = morphAtts.getPOSType(wordId)

    override fun getLeftPOS(): KoreanPOS.Tag = morphAtts.getLeftPOS(wordId)

    override fun getRightPOS(): KoreanPOS.Tag = morphAtts.getRightPOS(wordId)

    override fun getReading(): String? = morphAtts.getReading(wordId)

    override fun getMorphemes(): Array<KoreanMorpheme>? =
        morphAtts.getMorphemes(wordId, surfaceForm, offset, length)

    override fun toString(): String =
        "DictionaryToken(\"${surfaceFormString()}\" pos=$startOffset length=$length posLen=$positionLength type=$type wordId=$wordId leftID=${morphAtts.getLeftId(wordId)})"
}

/**
 * Korean token extracted while decompounding a `COMPOUND`, `INFLECT`, or `PREANALYSIS` token,
 * matching Apache Lucene's `org.apache.lucene.analysis.ko.DecompoundToken`.
 */
public class KoreanDecompoundToken(
    private val posTag: KoreanPOS.Tag,
    surfaceForm: String,
    startOffset: Int,
    endOffset: Int,
    type: MorphTokenType,
) : KoreanToken(surfaceForm.toCharArray(), 0, surfaceForm.length, startOffset, endOffset, type) {
    override fun getPOSType(): KoreanPOS.Type = KoreanPOS.Type.MORPHEME

    override fun getLeftPOS(): KoreanPOS.Tag = posTag

    override fun getRightPOS(): KoreanPOS.Tag = posTag

    override fun getReading(): String? = null

    override fun getMorphemes(): Array<KoreanMorpheme>? = null

    override fun toString(): String =
        "DecompoundToken(\"${surfaceFormString()}\" pos=$startOffset length=$length startOffset=$startOffset endOffset=$endOffset)"
}

/**
 * Morphological tokenizer for Korean supporting `NONE`, `DISCARD`, and `MIXED` decompounding
 * modes, Sejong whitespace connection penalties, unknown-word script grouping, and optional unigram
 * splitting, matching Apache Lucene's `org.apache.lucene.analysis.ko.KoreanTokenizer`.
 */
public class KoreanTokenizer(
    private val systemMatcher: MorphPrefixMatcher,
    private val systemDictionary: MorphDictionary<out KoMorphData>,
    private val unknownDictionary: KoreanUnknownDictionary,
    private val connectionCosts: ConnectionCosts,
    private val userDictionary: KoreanUserDictionary? = null,
    public val mode: DecompoundMode = DEFAULT_DECOMPOUND,
    public val outputUnknownUnigrams: Boolean = false,
    public val discardPunctuation: Boolean = true,
) : Analyzer {
    private var dotOut: GraphvizFormatter<KoMorphData>? = null

    /** Attaches a [GraphvizFormatter] to record the Viterbi lattice on subsequent [analyze] calls. */
    public fun setGraphvizFormatter(dotOut: GraphvizFormatter<KoMorphData>?) {
        this.dotOut = dotOut
    }
    /** Controls how `COMPOUND`, `INFLECT`, and `PREANALYSIS` tokens are decompounded. */
    public enum class DecompoundMode {
        /** Emit compound/inflected tokens unsplit. */
        NONE,

        /** Emit decomposed morphemes and discard the original compound token (default). */
        DISCARD,

        /** Emit both the original compound token (`posLen > 1`) and decomposed morphemes. */
        MIXED,
    }

    private enum class ScriptKind {
        COMMON,
        INHERITED,
        LATIN,
        GREEK,
        CYRILLIC,
        HANGUL,
        HAN,
        HIRAGANA,
        KATAKANA,
        ARABIC,
        HEBREW,
        DEVANAGARI,
        THAI,
        BOPOMOFO,
        OTHER,
    }

    private val characterDefinition: KoreanCharacterDefinition = unknownDictionary.characterDefinition

    private inner class KoreanViterbi(
        private val dotOut: GraphvizFormatter<KoMorphData>?,
    ) : Viterbi<KoreanToken, ViterbiPosition>(
        systemMatcher = systemMatcher,
        systemDictionary = systemDictionary,
        userMatcher = userDictionary,
        userDictionary = userDictionary,
        costs = connectionCosts,
        positionFactory = ::ViterbiPosition,
    ) {
        private val dictionaryMap: MutableMap<MorphTokenType, MorphDictionary<out KoMorphData>> = HashMap()

        init {
            enableSpacePenaltyFactor = true
            outputLongestUserEntryOnly = true
            dictionaryMap[MorphTokenType.KNOWN] = systemDictionary
            dictionaryMap[MorphTokenType.UNKNOWN] = unknownDictionary
            if (userDictionary != null) {
                dictionaryMap[MorphTokenType.USER] = userDictionary
            }
        }

        private val dictProvider = GraphvizFormatter.DictionaryProvider<KoMorphData> { type ->
            dictionaryMap.getValue(type)
        }

        private fun getDict(type: MorphTokenType): MorphDictionary<out KoMorphData> =
            dictionaryMap.getValue(type)

        override fun processUnknownWord(anyMatches: Boolean, posData: ViterbiPosition): Int {
            val firstCharacter = input[pos]
            if (!anyMatches || characterDefinition.isInvoke(firstCharacter)) {
                var characterId = characterDefinition.getCharacterClass(firstCharacter).toInt() and 0xFF
                var unknownWordLength: Int
                if (!characterDefinition.isGroup(firstCharacter)) {
                    unknownWordLength = 1
                } else {
                    unknownWordLength = 1
                    var scriptCode = classifyScript(firstCharacter)
                    val isPunct = isPunctuation(firstCharacter)
                    val isDigit = firstCharacter.isDigit()
                    var posAhead = pos + 1
                    while (posAhead < input.length && unknownWordLength < MAX_UNKNOWN_WORD_LENGTH) {
                        val ch = input[posAhead]
                        val chCategory = ch.category
                        val sc = classifyScript(ch)
                        val sameScript = isSameScript(scriptCode, sc) ||
                            chCategory == CharCategory.NON_SPACING_MARK

                        if (sameScript &&
                            isPunctuation(ch, chCategory) == isPunct &&
                            ch.isDigit() == isDigit &&
                            characterDefinition.isGroup(ch)
                        ) {
                            unknownWordLength++
                        } else {
                            break
                        }

                        if (isCommonOrInherited(scriptCode) && !isCommonOrInherited(sc)) {
                            scriptCode = sc
                            characterId = characterDefinition.getCharacterClass(ch).toInt() and 0xFF
                        }
                        posAhead++
                    }
                }

                val wordIds = unknownDictionary.lookupWordIds(characterId)
                val unkAttr = unknownDictionary.getMorphAttributes()
                for (wordId in wordIds) {
                    add(
                        morphData = unkAttr,
                        fromPosData = posData,
                        wordPos = pos,
                        endPos = pos + unknownWordLength,
                        wordId = wordId,
                        type = MorphTokenType.UNKNOWN,
                        addPenalty = false,
                    )
                }
            }
            // Mirrors Lucene Nori Viterbi.processUnknownWord returning 0 so grouped OOV spans don't block
            // known matches starting at interior offsets.
            return 0
        }

        override fun backtrace(endPosData: ViterbiPosition, fromIdx: Int) {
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

            while (posCursor > lastBackTracePos) {
                val posData = positions.get(posCursor)
                val backPos = posData.getBackPos(bestIdx)
                val backWordPos = posData.getBackWordPos(bestIdx)
                val length = posCursor - backWordPos
                val backType = posData.getBackType(bestIdx)
                val backId = posData.getBackId(bestIdx)
                val nextBestIdx = posData.getBackIndex(bestIdx)
                val fragmentOffset = backWordPos - lastBackTracePos

                val dict = getDict(backType)

                if (outputUnknownUnigrams && backType == MorphTokenType.UNKNOWN) {
                    var i = length - 1
                    while (i >= 0) {
                        var charLen = 1
                        if (i > 0 && fragment[fragmentOffset + i].isLowSurrogate()) {
                            i--
                            charLen = 2
                        }
                        pending.add(
                            KoreanDictionaryToken(
                                type = MorphTokenType.UNKNOWN,
                                morphAtts = unknownDictionary.getMorphAttributes(),
                                wordId = KoreanCharacterDefinition.NGRAM.toInt(),
                                surfaceForm = fragment,
                                offset = fragmentOffset + i,
                                length = charLen,
                                startOffset = backWordPos + i,
                                endOffset = backWordPos + i + charLen,
                            ),
                        )
                        i--
                    }
                } else {
                    val token = KoreanDictionaryToken(
                        type = backType,
                        morphAtts = dict.getMorphAttributes(),
                        wordId = backId,
                        surfaceForm = fragment,
                        offset = fragmentOffset,
                        length = length,
                        startOffset = backWordPos,
                        endOffset = backWordPos + length,
                    )
                    if (token.getPOSType() == KoreanPOS.Type.MORPHEME || mode == DecompoundMode.NONE) {
                        if (!shouldFilterToken(token)) {
                            pending.add(token)
                        }
                    } else {
                        val morphemes = token.getMorphemes()
                        if (morphemes == null) {
                            pending.add(token)
                        } else {
                            var endOffset = backWordPos + length
                            var posLen = 0
                            for (i in morphemes.indices.reversed()) {
                                val morpheme = morphemes[i]
                                val compoundToken = if (token.getPOSType() == KoreanPOS.Type.COMPOUND) {
                                    KoreanDecompoundToken(
                                        posTag = morpheme.posTag,
                                        surfaceForm = morpheme.surfaceForm,
                                        startOffset = endOffset - morpheme.surfaceForm.length,
                                        endOffset = endOffset,
                                        type = backType,
                                    )
                                } else {
                                    KoreanDecompoundToken(
                                        posTag = morpheme.posTag,
                                        surfaceForm = morpheme.surfaceForm,
                                        startOffset = token.startOffset,
                                        endOffset = token.endOffset,
                                        type = backType,
                                    )
                                }
                                if (i == 0 && mode == DecompoundMode.MIXED) {
                                    compoundToken.positionIncrement = 0
                                }
                                posLen++
                                endOffset -= morpheme.surfaceForm.length
                                pending.add(compoundToken)
                            }
                            if (mode == DecompoundMode.MIXED) {
                                token.positionLength = maxOf(1, posLen)
                                pending.add(token)
                            }
                        }
                    }
                }

                if (!discardPunctuation && backWordPos != backPos) {
                    val offset = backPos - lastBackTracePos
                    val len = backWordPos - backPos
                    val spaceClass = characterDefinition.getCharacterClass(' ').toInt() and 0xFF
                    val spaceWordIds = unknownDictionary.lookupWordIds(spaceClass)
                    pending.add(
                        KoreanDictionaryToken(
                            type = MorphTokenType.UNKNOWN,
                            morphAtts = unknownDictionary.getMorphAttributes(),
                            wordId = spaceWordIds[0],
                            surfaceForm = fragment,
                            offset = offset,
                            length = len,
                            startOffset = backPos,
                            endOffset = backPos + len,
                        ),
                    )
                }

                posCursor = backPos
                bestIdx = nextBestIdx
            }

            lastBackTracePos = endPos
            positions.freeBefore(endPos)
        }

        override fun computeSpacePenalty(morphData: MorphData, wordId: Int, numSpaces: Int): Int {
            if (numSpaces <= 0) return 0
            return when ((morphData as KoMorphData).getLeftPOS(wordId)) {
                KoreanPOS.Tag.EP,
                KoreanPOS.Tag.EF,
                KoreanPOS.Tag.EC,
                KoreanPOS.Tag.ETN,
                KoreanPOS.Tag.ETM,
                KoreanPOS.Tag.JKS,
                KoreanPOS.Tag.JKC,
                KoreanPOS.Tag.JKG,
                KoreanPOS.Tag.JKO,
                KoreanPOS.Tag.JKB,
                KoreanPOS.Tag.JKV,
                KoreanPOS.Tag.JKQ,
                KoreanPOS.Tag.JX,
                KoreanPOS.Tag.JC,
                KoreanPOS.Tag.VCP,
                KoreanPOS.Tag.XSA,
                KoreanPOS.Tag.XSN,
                KoreanPOS.Tag.XSV,
                -> 3000
                else -> 0
            }
        }

        private fun shouldFilterToken(token: KoreanToken): Boolean =
            discardPunctuation && isPunctuation(token.surfaceForm[token.offset])
    }

    /** Segments [text] into ordered [KoreanToken] entries preserving POS and reading metadata. */
    public fun analyze(text: String): List<KoreanToken> {
        if (text.isEmpty()) return emptyList()
        val runner = KoreanViterbi(dotOut = dotOut)
        runner.resetInput(text)
        val out = ArrayList<KoreanToken>()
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
        var currentPos = -1
        for (tok in analyzed) {
            currentPos += tok.positionIncrement
            out.add(
                Token(
                    term = tok.surfaceFormString(),
                    position = currentPos,
                    startOffset = tok.startOffset,
                    endOffset = tok.endOffset,
                    positionLength = tok.positionLength,
                ),
            )
        }
        return out
    }

    /** Tokenizes [text] into [KoreanMorphToken] entries suitable for [KoreanAnalyzer]. */
    public fun tokenizeMorph(text: String): List<KoreanMorphToken> {
        val analyzed = analyze(text)
        if (analyzed.isEmpty()) return emptyList()
        val out = ArrayList<KoreanMorphToken>(analyzed.size)
        var currentPos = -1
        for (tok in analyzed) {
            currentPos += tok.positionIncrement
            out.add(
                KoreanMorphToken(
                    token = Token(
                        term = tok.surfaceFormString(),
                        position = currentPos,
                        startOffset = tok.startOffset,
                        endOffset = tok.endOffset,
                        positionLength = tok.positionLength,
                    ),
                    leftPos = tok.getLeftPOS(),
                    reading = tok.getReading(),
                ),
            )
        }
        return out
    }

    /** Renders the Graphviz DOT representation of the Korean Viterbi lattice for [text]. */
    public fun formatDot(text: String): String {
        val formatter = GraphvizFormatter<KoMorphData>(connectionCosts)
        if (text.isEmpty()) return formatter.finish()
        val runner = KoreanViterbi(dotOut = formatter)
        runner.resetInput(text)
        while (!runner.end) {
            runner.forward()
            runner.pending.clear()
        }
        return formatter.finish()
    }

    public companion object {
        /** Default decompounding mode ([DecompoundMode.DISCARD]). */
        public val DEFAULT_DECOMPOUND: DecompoundMode = DecompoundMode.DISCARD

        private fun isPunctuation(ch: Char): Boolean = isPunctuation(ch, ch.category)

        private fun isPunctuation(ch: Char, category: CharCategory): Boolean {
            if (ch == '\u318D') return true
            return when (category) {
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

        private fun isCommonOrInherited(script: ScriptKind): Boolean =
            script == ScriptKind.INHERITED || script == ScriptKind.COMMON

        private fun isSameScript(a: ScriptKind, b: ScriptKind): Boolean =
            a == b || isCommonOrInherited(a) || isCommonOrInherited(b)

        private fun classifyScript(ch: Char): ScriptKind {
            val code = ch.code
            val cat = ch.category
            if (cat == CharCategory.NON_SPACING_MARK || cat == CharCategory.ENCLOSING_MARK) {
                return if (code in 0x3099..0x309C) ScriptKind.INHERITED else ScriptKind.INHERITED
            }
            return when {
                code in 0x0041..0x005A || code in 0x0061..0x007A ||
                    code in 0x00C0..0x024F || code in 0x1E00..0x1EFF ||
                    code in 0xFF21..0xFF3A || code in 0xFF41..0xFF5A -> ScriptKind.LATIN
                code in 0x0370..0x03FF || code in 0x1F00..0x1FFF -> ScriptKind.GREEK
                code in 0x0400..0x052F || code in 0x2DE0..0x2DFF || code in 0xA640..0xA69F -> ScriptKind.CYRILLIC
                code in 0x1100..0x11FF || code in 0x3130..0x318F ||
                    code in 0xA960..0xA97F || code in 0xAC00..0xD7AF ||
                    code in 0xD7B0..0xD7FF || code in 0xFFA0..0xFFDF -> ScriptKind.HANGUL
                code in 0x3040..0x309F -> ScriptKind.HIRAGANA
                code in 0x30A0..0x30FF || code in 0x31F0..0x31FF || code in 0xFF66..0xFF9F -> ScriptKind.KATAKANA
                code in 0x2E80..0x2EFF || code in 0x2F00..0x2FDF ||
                    code in 0x3400..0x4DBF || code in 0x4E00..0x9FFF ||
                    code in 0xF900..0xFAFF -> ScriptKind.HAN
                code in 0x0590..0x05FF -> ScriptKind.HEBREW
                code in 0x0600..0x06FF || code in 0x0750..0x077F || code in 0x08A0..0x08FF -> ScriptKind.ARABIC
                code in 0x0900..0x097F -> ScriptKind.DEVANAGARI
                code in 0x0E00..0x0E7F -> ScriptKind.THAI
                code in 0x3100..0x312F || code in 0x31A0..0x31BF -> ScriptKind.BOPOMOFO
                cat == CharCategory.SPACE_SEPARATOR || cat == CharCategory.LINE_SEPARATOR ||
                    cat == CharCategory.PARAGRAPH_SEPARATOR || cat == CharCategory.DECIMAL_DIGIT_NUMBER ||
                    cat == CharCategory.DASH_PUNCTUATION || cat == CharCategory.START_PUNCTUATION ||
                    cat == CharCategory.END_PUNCTUATION || cat == CharCategory.CONNECTOR_PUNCTUATION ||
                    cat == CharCategory.OTHER_PUNCTUATION || cat == CharCategory.MATH_SYMBOL ||
                    cat == CharCategory.CURRENCY_SYMBOL || cat == CharCategory.MODIFIER_SYMBOL ||
                    cat == CharCategory.OTHER_SYMBOL || cat == CharCategory.INITIAL_QUOTE_PUNCTUATION ||
                    cat == CharCategory.FINAL_QUOTE_PUNCTUATION || cat == CharCategory.CONTROL ||
                    cat == CharCategory.FORMAT -> ScriptKind.COMMON
                else -> ScriptKind.OTHER
            }
        }
    }
}
