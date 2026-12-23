package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.analysis.morph.MorphData
import com.oddlyclever.kucene.analysis.morph.MorphDictionary
import com.oddlyclever.kucene.analysis.morph.MorphPrefixMatcher

/**
 * Morphological metadata table for entries registered in [JapaneseUserDictionary], matching Apache
 * Lucene's `org.apache.lucene.analysis.ja.dict.UserMorphData`.
 */
public class JapaneseUserMorphData internal constructor(
    private val data: Array<String>,
) : JaMorphData {
    override fun getLeftId(morphId: Int): Int = LEFT_ID

    override fun getRightId(morphId: Int): Int = RIGHT_ID

    override fun getWordCost(morphId: Int): Int = WORD_COST

    /** Returns the katakana reading string for segmented [morphId], or `null` if unavailable. */
    public fun getReading(morphId: Int): String? = getFeature(morphId, 0)

    override fun getReading(morphId: Int, surface: CharArray, off: Int, len: Int): String? = getFeature(morphId, 0)

    override fun getPartOfSpeech(morphId: Int): String? = getFeature(morphId, 1)

    override fun getBaseForm(morphId: Int, surface: CharArray, off: Int, len: Int): String? = null

    override fun getPronunciation(morphId: Int, surface: CharArray, off: Int, len: Int): String? = null

    override fun getInflectionType(morphId: Int): String? = null

    override fun getInflectionForm(morphId: Int): String? = null

    private fun getFeature(wordId: Int, fieldIndex: Int): String? {
        val idx = wordId - JapaneseUserDictionary.CUSTOM_DICTIONARY_WORD_ID_OFFSET
        if (idx !in data.indices) return null
        val fields = data[idx].split(JapaneseUserDictionary.INTERNAL_SEPARATOR)
        return fields.getOrNull(fieldIndex)
    }

    public companion object {
        /** Low negative word cost (`-100000`) ensuring user dictionary entries win Viterbi paths. */
        public const val WORD_COST: Int = -100000

        /** Fixed left connection ID (`5`) assigned to Japanese user entries. */
        public const val LEFT_ID: Int = 5

        /** Fixed right connection ID (`5`) assigned to Japanese user entries. */
        public const val RIGHT_ID: Int = 5
    }
}

/**
 * Custom Japanese user dictionary mapping surface phrases to one or more segmented sub-words,
 * katakana readings, and part-of-speech tags parsed from Lucene CSV format, matching Apache
 * Lucene's `org.apache.lucene.analysis.ja.dict.UserDictionary`.
 */
public class JapaneseUserDictionary private constructor(
    private val root: TrieNode,
    private val segmentations: Array<IntArray>,
    private val morphAtts: JapaneseUserMorphData,
) : MorphDictionary<JapaneseUserMorphData>, MorphPrefixMatcher {
    private class TrieNode {
        val children: MutableMap<Char, TrieNode> = HashMap(2)
        var phraseId: Int = -1
    }

    override fun getMorphAttributes(): JapaneseUserMorphData = morphAtts

    /** Returns the [TokenInfoFST] prefix-matching view backed by this dictionary. */
    public fun getFST(): com.oddlyclever.kucene.analysis.ja.dict.TokenInfoFST =
        com.oddlyclever.kucene.analysis.ja.dict.TokenInfoFST(this)

    /** Returns the segmentation descriptor (`[firstWordId, len1, len2, ...]`) for [phraseId]. */
    public fun lookupSegmentation(phraseId: Int): IntArray = segmentations[phraseId]

    /**
     * Scans `chars[off until off + len]` for longest-match phrase entries starting at each offset,
     * returning triples `[wordId, relativePos, charLength]` matching Lucene's `UserDictionary.lookup`.
     */
    public fun lookup(chars: CharArray, off: Int, len: Int): Array<IntArray> {
        val end = off + len
        val matches = ArrayList<Pair<Int, IntArray>>()
        var numResults = 0

        for (startOffset in off until end) {
            var wordIdAndLength: IntArray? = null
            var node = root
            for (i in startOffset until end) {
                node = node.children[chars[i]] ?: break
                if (node.phraseId >= 0) {
                    wordIdAndLength = segmentations[node.phraseId]
                }
            }
            if (wordIdAndLength != null) {
                matches.add((startOffset - off) to wordIdAndLength)
                numResults += wordIdAndLength.size - 1
            }
        }
        if (numResults == 0) return emptyArray()

        val result = Array(numResults) { IntArray(3) }
        var outIdx = 0
        for ((basePos, wordIdAndLength) in matches) {
            val baseWordId = wordIdAndLength[0]
            var pos = basePos
            for (j in 1 until wordIdAndLength.size) {
                val tokLen = wordIdAndLength[j]
                result[outIdx++] = intArrayOf(baseWordId + j - 1, pos, tokLen)
                pos += tokLen
            }
        }
        return result
    }

    override fun matchPrefixes(
        text: CharSequence,
        startPos: Int,
        onMatch: (endPos: Int, wordIds: IntArray) -> Unit,
    ) {
        var node = root
        for (i in startPos until text.length) {
            node = node.children[text[i]] ?: break
            if (node.phraseId >= 0) {
                onMatch(i + 1, intArrayOf(node.phraseId))
            }
        }
    }

    public companion object {
        /** Internal delimiter separating reading and POS fields in compacted entry records. */
        public const val INTERNAL_SEPARATOR: String = "\u0000"

        /** Base word ID offset (`100_000_000`) preventing collision with system dictionary IDs. */
        public const val CUSTOM_DICTIONARY_WORD_ID_OFFSET: Int = 100_000_000

        private val LINE_COMMENT = Regex("^#.*$")
        private val WHITESPACE = Regex("\\s")
        private val SPACES = Regex(" +")

        /**
         * Parses [text] containing `#`-commented CSV lines (`phrase,segmentation,readings,pos`),
         * returning `null` if no active entries are found.
         */
        public fun open(text: String): JapaneseUserDictionary? {
            val featureEntries = ArrayList<Array<String>>()
            for (rawLine in text.lineSequence()) {
                val stripped = LINE_COMMENT.replace(rawLine, "")
                if (stripped.trim().isEmpty()) continue
                featureEntries.add(CSVUtil.parse(stripped))
            }
            if (featureEntries.isEmpty()) return null

            featureEntries.sortWith { left, right -> left[0].compareTo(right[0]) }

            var wordId = CUSTOM_DICTIONARY_WORD_ID_OFFSET
            val data = ArrayList<String>(featureEntries.size)
            val segmentations = ArrayList<IntArray>(featureEntries.size)
            val root = TrieNode()

            for (ord in featureEntries.indices) {
                val values = featureEntries[ord]
                val surface = WHITESPACE.replace(values[0], "")
                val concatenatedSegment = WHITESPACE.replace(values[1], "")
                val segmentation = SPACES.split(values[1]).toTypedArray()
                val readings = SPACES.split(values[2]).toTypedArray()
                val pos = values[3]

                require(segmentation.size == readings.size) {
                    "Illegal user dictionary entry ${values[0]} - segmentation count (${segmentation.size}) != reading count (${readings.size})"
                }
                require(surface == concatenatedSegment) {
                    "Illegal user dictionary entry ${values[0]} - concatenated segmentation ($concatenatedSegment) != surface ($surface)"
                }

                val wordIdAndLength = IntArray(segmentation.size + 1)
                wordIdAndLength[0] = wordId
                for (i in segmentation.indices) {
                    wordIdAndLength[i + 1] = segmentation[i].length
                    data.add("${readings[i]}$INTERNAL_SEPARATOR$pos")
                    wordId++
                }
                var cur = root
                for (ch in values[0]) {
                    cur = cur.children.getOrPut(ch) { TrieNode() }
                }
                cur.phraseId = ord
                segmentations.add(wordIdAndLength)
            }

            return JapaneseUserDictionary(
                root = root,
                segmentations = segmentations.toTypedArray(),
                morphAtts = JapaneseUserMorphData(data.toTypedArray()),
            )
        }
    }
}

/**
 * Single sub-morpheme inside a decompounded [KoreanUserDictionary] noun entry, matching Apache
 * Lucene's `KoMorphData.Morpheme`.
 */
public typealias KoreanMorpheme = KoMorphData.Morpheme

/**
 * Morphological metadata for entries registered in [KoreanUserDictionary], matching Apache
 * Lucene's `org.apache.lucene.analysis.ko.dict.UserMorphData`.
 */
public class KoreanUserMorphData internal constructor(
    private val segmentations: Array<IntArray?>,
    private val rightIds: ShortArray,
) : KoMorphData {
    override fun getLeftId(morphId: Int): Int = LEFT_ID

    override fun getRightId(morphId: Int): Int = rightIds[morphId].toInt()

    override fun getWordCost(morphId: Int): Int = WORD_COST

    override fun getPOSType(morphId: Int): KoreanPOS.Type =
        if (segmentations[morphId] == null) KoreanPOS.Type.MORPHEME else KoreanPOS.Type.COMPOUND

    override fun getLeftPOS(morphId: Int): KoreanPOS.Tag = KoreanPOS.Tag.NNG

    override fun getRightPOS(morphId: Int): KoreanPOS.Tag = KoreanPOS.Tag.NNG

    override fun getReading(morphId: Int): String? = null

    override fun getMorphemes(
        morphId: Int,
        surfaceForm: CharArray,
        off: Int,
        len: Int,
    ): Array<KoreanMorpheme>? {
        val segs = segmentations[morphId] ?: return null
        var offset = 0
        return Array(segs.size) { i ->
            val piece = surfaceForm.concatToString(off + offset, off + offset + segs[i])
            offset += segs[i]
            KoreanMorpheme(KoreanPOS.Tag.NNG, piece)
        }
    }

    public companion object {
        private const val WORD_COST: Int = -100000
        private const val LEFT_ID: Int = 1781
    }
}

/**
 * Custom Korean user dictionary supporting simple custom nouns and compound noun segmentations,
 * matching Apache Lucene's `org.apache.lucene.analysis.ko.dict.UserDictionary`.
 */
public class KoreanUserDictionary private constructor(
    private val root: TrieNode,
    private val morphAtts: KoreanUserMorphData,
) : MorphDictionary<KoreanUserMorphData>, MorphPrefixMatcher {
    private class TrieNode {
        val children: MutableMap<Char, TrieNode> = HashMap(2)
        var wordId: Int = -1
    }

    override fun getMorphAttributes(): KoreanUserMorphData = morphAtts

    /** Returns the [TokenInfoFST] prefix-matching view backed by this dictionary. */
    public fun getFST(): com.oddlyclever.kucene.analysis.ko.dict.TokenInfoFST =
        com.oddlyclever.kucene.analysis.ko.dict.TokenInfoFST(this)

    /** Returns the entry ID assigned to exact [surface] form, or `null` if absent. */
    public fun lookup(surface: String): Int? {
        var node = root
        for (ch in surface) {
            node = node.children[ch] ?: return null
        }
        return if (node.wordId >= 0) node.wordId else null
    }

    /**
     * Scans `chars[off until off + len]` for matching user dictionary entries starting at any
     * offset, returning their word IDs matching Lucene's `ko.dict.UserDictionary.lookup`.
     */
    public fun lookup(chars: CharArray, off: Int, len: Int): List<Int> {
        val result = ArrayList<Int>()
        val end = off + len
        for (startOffset in off until end) {
            var node = root
            for (i in startOffset until end) {
                node = node.children[chars[i]] ?: break
                if (node.wordId >= 0) {
                    result.add(node.wordId)
                }
            }
        }
        return result
    }

    override fun matchPrefixes(
        text: CharSequence,
        startPos: Int,
        onMatch: (endPos: Int, wordIds: IntArray) -> Unit,
    ) {
        var node = root
        for (i in startPos until text.length) {
            node = node.children[text[i]] ?: break
            if (node.wordId >= 0) {
                onMatch(i + 1, intArrayOf(node.wordId))
            }
        }
    }

    public companion object {
        private const val RIGHT_ID: Short = 3533
        private const val RIGHT_ID_T: Short = 3535
        private const val RIGHT_ID_F: Short = 3534

        private val LINE_COMMENT = Regex("#.*$")
        private val WHITESPACE = Regex("\\s+")

        private fun isHangulSyllable(ch: Char): Boolean = ch in '\uAC00'..'\uD7A3'

        private fun hasCoda(ch: Char): Boolean = ((ch.code - 0xAC00) % 0x001C) != 0

        /**
         * Parses [text] containing `#`-commented whitespace-delimited lines (`token [sub1 sub2 ...]`),
         * returning `null` if no active entries are found.
         */
        public fun open(text: String): KoreanUserDictionary? {
            val entries = ArrayList<String>()
            for (rawLine in text.lineSequence()) {
                val stripped = LINE_COMMENT.replace(rawLine, "")
                if (stripped.trim().isEmpty()) continue
                entries.add(stripped)
            }
            if (entries.isEmpty()) return null

            entries.sortWith(compareBy { it.split(WHITESPACE)[0] })

            val segmentations = ArrayList<IntArray?>(entries.size)
            val rightIds = ShortArray(entries.size)
            val root = TrieNode()
            var lastToken: String? = null
            var ord = 0

            for (entry in entries) {
                val splits = entry.split(WHITESPACE).filter { it.isNotEmpty() }
                val token = splits[0]
                if (token == lastToken) continue

                val lastChar = entry[entry.length - 1]
                rightIds[ord] = if (isHangulSyllable(lastChar)) {
                    if (hasCoda(lastChar)) RIGHT_ID_T else RIGHT_ID_F
                } else {
                    RIGHT_ID
                }

                if (splits.size == 1) {
                    segmentations.add(null)
                } else {
                    val lengths = IntArray(splits.size - 1)
                    var totalLen = 0
                    for (i in 1 until splits.size) {
                        lengths[i - 1] = splits[i].length
                        totalLen += splits[i].length
                    }
                    require(totalLen <= token.length) {
                        "Illegal user dictionary entry $entry - segmentation exceeds surface length ($token)"
                    }
                    segmentations.add(lengths)
                }

                var cur = root
                for (ch in token) {
                    cur = cur.children.getOrPut(ch) { TrieNode() }
                }
                cur.wordId = ord
                lastToken = token
                ord++
            }

            val trimmedRightIds = if (ord < rightIds.size) rightIds.copyOf(ord) else rightIds
            return KoreanUserDictionary(
                root = root,
                morphAtts = KoreanUserMorphData(segmentations.toTypedArray(), trimmedRightIds),
            )
        }
    }
}
