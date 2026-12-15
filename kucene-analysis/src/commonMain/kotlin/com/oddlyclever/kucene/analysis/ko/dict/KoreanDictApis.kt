package com.oddlyclever.kucene.analysis.ko.dict

import com.oddlyclever.kucene.analysis.CSVUtil
import com.oddlyclever.kucene.analysis.InMemoryKoDictionary
import com.oddlyclever.kucene.analysis.InMemoryKoUnknownDictionary
import com.oddlyclever.kucene.analysis.KoreanCharacterDefinition
import com.oddlyclever.kucene.analysis.KoreanPOS
import com.oddlyclever.kucene.analysis.KoreanUserDictionary
import com.oddlyclever.kucene.analysis.morph.MorphPrefixMatcher

/** Character category table alias matching `org.apache.lucene.analysis.ko.dict.CharacterDefinition`. */
public typealias CharacterDefinition = KoreanCharacterDefinition

/** Korean morphological attribute contract alias matching `org.apache.lucene.analysis.ko.dict.KoMorphData`. */
public typealias KoMorphData = com.oddlyclever.kucene.analysis.KoMorphData

/**
 * Korean system dictionary alias matching `org.apache.lucene.analysis.ko.dict.TokenInfoDictionary`.
 *
 * Intentionally omits static `getInstance()` because Kucene does not bundle the multi-MB mecab-ko-dic
 * binary tables; build instances via [DictionaryBuilder] or [InMemoryKoDictionary.Builder].
 */
public typealias TokenInfoDictionary = InMemoryKoDictionary

/**
 * Korean unknown dictionary alias matching `org.apache.lucene.analysis.ko.dict.UnknownDictionary`.
 *
 * Intentionally omits static `getInstance()` for unbundled mecab-ko-dic data.
 */
public typealias UnknownDictionary = InMemoryKoUnknownDictionary

/** Korean user dictionary alias matching `org.apache.lucene.analysis.ko.dict.UserDictionary`. */
public typealias UserDictionary = KoreanUserDictionary

/**
 * Prefix-matching FST wrapper delegating to [MorphPrefixMatcher], matching Apache Lucene's
 * `org.apache.lucene.analysis.ko.dict.TokenInfoFST`.
 */
public class TokenInfoFST(
    private val matcher: MorphPrefixMatcher,
) {
    /** Invokes [onMatch] for every prefix in [text] starting at [startPos]. */
    public fun matchPrefixes(
        text: CharSequence,
        startPos: Int,
        onMatch: (endPos: Int, wordIds: IntArray) -> Unit,
    ) {
        matcher.matchPrefixes(text, startPos, onMatch)
    }

    /** Collects all `(endPos, wordIds)` prefix matches in [text] starting at [startPos]. */
    public fun findPrefixMatches(
        text: CharSequence,
        startPos: Int,
    ): List<Pair<Int, IntArray>> {
        val out = ArrayList<Pair<Int, IntArray>>()
        matcher.matchPrefixes(text, startPos) { endPos, wordIds ->
            out.add(endPos to wordIds)
        }
        return out
    }
}

/**
 * Compiler building [InMemoryKoDictionary] tables from MeCab-ko CSV lines, matching Apache
 * Lucene's `org.apache.lucene.analysis.ko.dict.DictionaryBuilder`.
 */
public object DictionaryBuilder {
    /**
     * Parses CSV rows (`surface,leftId,rightId,wordCost,leftPos,rightPos,posType,reading,...`) into an
     * [InMemoryKoDictionary]. Blank lines and `#` comments are ignored.
     */
    public fun build(csvLines: Iterable<String>): InMemoryKoDictionary {
        val builder = InMemoryKoDictionary.Builder()
        for (rawLine in csvLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val cols = CSVUtil.parse(trimmed)
            if (cols.size < 4) continue
            val surface = cols[0]
            val leftId = cols[1].toInt()
            val rightId = cols[2].toInt()
            val wordCost = cols[3].toInt()
            val leftPos = cols.getOrNull(4)?.takeIf { it.isNotEmpty() && it != "*" }
                ?.let { KoreanPOS.resolveTag(it.substringBefore('+')) }
                ?: KoreanPOS.Tag.NNG
            val rightPos = cols.getOrNull(5)?.takeIf { it.isNotEmpty() && it != "*" }
                ?.let { KoreanPOS.resolveTag(it.substringBefore('+')) }
                ?: leftPos
            val posType = cols.getOrNull(6)?.takeIf { it.isNotEmpty() }
                ?.let { KoreanPOS.resolveType(it) }
                ?: KoreanPOS.Type.MORPHEME
            val reading = cols.getOrNull(7)?.takeIf { it.isNotEmpty() && it != "*" }
            builder.add(
                surface = surface,
                leftId = leftId,
                rightId = rightId,
                wordCost = wordCost,
                posType = posType,
                leftPos = leftPos,
                rightPos = rightPos,
                reading = reading,
            )
        }
        return builder.build()
    }
}
