package com.oddlyclever.kucene.analysis.ja.dict

import com.oddlyclever.kucene.analysis.CSVUtil
import com.oddlyclever.kucene.analysis.InMemoryJaDictionary
import com.oddlyclever.kucene.analysis.InMemoryJaUnknownDictionary
import com.oddlyclever.kucene.analysis.JapaneseCharacterDefinition
import com.oddlyclever.kucene.analysis.JapaneseToStringUtil
import com.oddlyclever.kucene.analysis.JapaneseUserDictionary
import com.oddlyclever.kucene.analysis.morph.MorphPrefixMatcher

/** Character category table alias matching `org.apache.lucene.analysis.ja.dict.CharacterDefinition`. */
public typealias CharacterDefinition = JapaneseCharacterDefinition

/** Japanese morphological attribute contract alias matching `org.apache.lucene.analysis.ja.dict.JaMorphData`. */
public typealias JaMorphData = com.oddlyclever.kucene.analysis.JaMorphData

/** Romanization utility alias matching `org.apache.lucene.analysis.ja.dict.ToStringUtil`. */
public typealias ToStringUtil = JapaneseToStringUtil

/**
 * Japanese system dictionary alias matching `org.apache.lucene.analysis.ja.dict.TokenInfoDictionary`.
 *
 * Intentionally omits static `getInstance()` because Kucene does not bundle the multi-MB IPADIC
 * binary tables; build instances via [DictionaryBuilder] or [InMemoryJaDictionary.Builder].
 */
public typealias TokenInfoDictionary = InMemoryJaDictionary

/**
 * Japanese unknown dictionary alias matching `org.apache.lucene.analysis.ja.dict.UnknownDictionary`.
 *
 * Intentionally omits static `getInstance()` for unbundled IPADIC data.
 */
public typealias UnknownDictionary = InMemoryJaUnknownDictionary

/** Japanese user dictionary alias matching `org.apache.lucene.analysis.ja.dict.UserDictionary`. */
public typealias UserDictionary = JapaneseUserDictionary

/**
 * Prefix-matching FST wrapper delegating to [MorphPrefixMatcher], matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.dict.TokenInfoFST`.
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
 * Compiler building [InMemoryJaDictionary] tables from IPADIC or UniDic CSV lines, matching
 * Apache Lucene's `org.apache.lucene.analysis.ja.dict.DictionaryBuilder`.
 */
public object DictionaryBuilder {
    /** Source lexicon CSV schema format. */
    public enum class DictionaryFormat {
        /** Mecab-IPADIC column layout. */
        IPADIC,

        /** UniDic column layout. */
        UNIDIC,
    }

    /**
     * Parses [csvLines] formatted per [format] into an [InMemoryJaDictionary]. Blank lines and
     * `#` comments are ignored.
     */
    public fun build(
        format: DictionaryFormat,
        csvLines: Iterable<String>,
    ): InMemoryJaDictionary {
        val builder = InMemoryJaDictionary.Builder()
        for (rawLine in csvLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val cols = CSVUtil.parse(trimmed)
            if (cols.size < 4) continue
            val surface = cols[0]
            val leftId = cols[1].toInt()
            val rightId = cols[2].toInt()
            val wordCost = cols[3].toInt()
            val posParts = (4..7).mapNotNull { idx -> cols.getOrNull(idx)?.takeIf { it != "*" && it.isNotEmpty() } }
            val pos = posParts.takeIf { it.isNotEmpty() }?.joinToString("-")
            if (format == DictionaryFormat.IPADIC) {
                val inflectionType = cols.getOrNull(8)?.takeIf { it != "*" && it.isNotEmpty() }
                val inflectionForm = cols.getOrNull(9)?.takeIf { it != "*" && it.isNotEmpty() }
                val baseForm = cols.getOrNull(10)?.takeIf { it != "*" && it.isNotEmpty() }
                val reading = cols.getOrNull(11)?.takeIf { it != "*" && it.isNotEmpty() }
                val pronunciation = cols.getOrNull(12)?.takeIf { it != "*" && it.isNotEmpty() }
                builder.add(
                    surface = surface,
                    leftId = leftId,
                    rightId = rightId,
                    wordCost = wordCost,
                    partOfSpeech = pos,
                    baseForm = baseForm,
                    reading = reading,
                    pronunciation = pronunciation,
                    inflectionType = inflectionType,
                    inflectionForm = inflectionForm,
                )
            } else {
                val inflectionType = cols.getOrNull(8)?.takeIf { it != "*" && it.isNotEmpty() }
                val inflectionForm = cols.getOrNull(9)?.takeIf { it != "*" && it.isNotEmpty() }
                val baseForm = cols.getOrNull(11)?.takeIf { it != "*" && it.isNotEmpty() }
                    ?: cols.getOrNull(10)?.takeIf { it != "*" && it.isNotEmpty() }
                val reading = cols.getOrNull(12)?.takeIf { it != "*" && it.isNotEmpty() }
                val pronunciation = cols.getOrNull(13)?.takeIf { it != "*" && it.isNotEmpty() } ?: reading
                builder.add(
                    surface = surface,
                    leftId = leftId,
                    rightId = rightId,
                    wordCost = wordCost,
                    partOfSpeech = pos,
                    baseForm = baseForm,
                    reading = reading,
                    pronunciation = pronunciation,
                    inflectionType = inflectionType,
                    inflectionForm = inflectionForm,
                )
            }
        }
        return builder.build()
    }
}
