package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.AutomatonQuery
import com.oddlyclever.kucene.BayesianScoreQuery
import com.oddlyclever.kucene.BinaryRangeFieldRangeQuery
import com.oddlyclever.kucene.BlendedTermQuery
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ByteVectorSimilarityQuery
import com.oddlyclever.kucene.CombinedFieldQuery
import com.oddlyclever.kucene.CommonTermsQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.CoveringQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.DocAndScoreQuery
import com.oddlyclever.kucene.DrillDownQuery
import com.oddlyclever.kucene.FieldMaskingSpanQuery
import com.oddlyclever.kucene.Float16VectorSimilarityQuery
import com.oddlyclever.kucene.FloatVectorSimilarityQuery
import com.oddlyclever.kucene.FunctionScoreQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.HumanReadableQuery
import com.oddlyclever.kucene.IndexSortSortedNumericDocValuesRangeQuery
import com.oddlyclever.kucene.IndriAndQuery
import com.oddlyclever.kucene.LatLonShapeDocValuesQuery
import com.oddlyclever.kucene.LogOddsFusionQuery
import com.oddlyclever.kucene.MoreLikeThisQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.MultiRangeQuery
import com.oddlyclever.kucene.NGramPhraseQuery
import com.oddlyclever.kucene.SortedNumericDocValuesMultiRangeQuery
import com.oddlyclever.kucene.SortedSetDocValuesMultiRangeQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PatienceKnnVectorQuery
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PhraseWildcardQuery
import com.oddlyclever.kucene.PhraseWildcardTerm
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.SortedDocValuesSetQuery
import com.oddlyclever.kucene.XYDocValuesPointInGeometryQuery
import com.oddlyclever.kucene.XYShapeDocValuesQuery
import com.oddlyclever.kucene.SortedNumericDocValuesSetQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.RescoreTopNQuery
import com.oddlyclever.kucene.SeededKnnVectorQuery
import com.oddlyclever.kucene.SpanContainingQuery
import com.oddlyclever.kucene.SpanFirstQuery
import com.oddlyclever.kucene.SpanMultiTermQueryWrapper
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanNotQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanPositionCheckQuery
import com.oddlyclever.kucene.SpanPositionRangeQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.SpanWithinQuery
import com.oddlyclever.kucene.SynonymQuery
import com.oddlyclever.kucene.TermAutomatonQuery
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.evaluateDocumentSpans
import com.oddlyclever.kucene.matchesPhraseWildcard
import com.oddlyclever.kucene.matchesTermRange
import com.oddlyclever.kucene.matchesWildcardPattern
import com.oddlyclever.kucene.store.index.IndexReader
import kotlin.math.abs
import kotlin.math.ln

/**
 * Thrown when a token's start or end character offset exceeds the length of the highlighted source
 * text, matching Lucene's `InvalidTokenOffsetsException`.
 */
public class InvalidTokenOffsetsException(message: String) : Exception(message)

/**
 * Inclusive start/end token position range recorded for a position-sensitive query match, matching
 * Lucene's `PositionSpan`.
 */
public data class PositionSpan(
    /** First 0-based token position covered by this span. */
    public val start: Int,
    /** Last 0-based token position covered by this span (inclusive). */
    public val end: Int,
)

/** A query term paired with its extracted relevance [weight], matching Lucene's `WeightedTerm`. */
public open class WeightedTerm(
    /** Scoring weight of [term] (typically accumulated query boost times optional IDF). */
    public var weight: Float,
    /** Normalized term text. */
    public val term: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WeightedTerm) return false
        return term == other.term && weight == other.weight
    }

    override fun hashCode(): Int = term.hashCode() * 31 + weight.hashCode()

    override fun toString(): String = "WeightedTerm(term=$term, weight=$weight)"
}

/**
 * A [WeightedTerm] that may also restrict highlighting to specific [PositionSpan]s (for phrase and
 * span queries), matching Lucene's `WeightedSpanTerm`.
 */
public class WeightedSpanTerm(
    weight: Float,
    term: String,
    /** Whether callers such as [QueryScorer] must verify [checkPosition] against attached [PositionSpan]s. */
    public var positionSensitive: Boolean = false,
) : WeightedTerm(weight, term) {
    private val positionSpans = ArrayList<PositionSpan>()

    /** Appends [spans] to this term's valid highlight position windows. */
    public fun addPositionSpans(spans: List<PositionSpan>) {
        positionSpans.addAll(spans)
    }

    /** Returns an immutable snapshot of all [PositionSpan]s attached to this term. */
    public fun getPositionSpans(): List<PositionSpan> = positionSpans.toList()

    /**
     * Returns `true` if [position] falls inside at least one attached [PositionSpan], matching
     * Lucene's `WeightedSpanTerm.checkPosition`.
     */
    public fun checkPosition(position: Int): Boolean {
        for (span in positionSpans) {
            if (position in span.start..span.end) return true
        }
        return false
    }
}

/**
 * One token, or several overlapping tokens occupying the same character extent, together with
 * their combined [getTotalScore], matching Lucene's `TokenGroup`.
 */
public class TokenGroup {
    private val scores = FloatArray(MAX_NUM_TOKENS_PER_GROUP)
    private var numTokens = 0
    private var startOffset = 0
    private var endOffset = 0
    private var tot = 0f
    private var matchStartOffset = 0
    private var matchEndOffset = 0

    internal fun addToken(token: Token, score: Float) {
        if (numTokens < MAX_NUM_TOKENS_PER_GROUP) {
            val termStart = token.startOffset
            val termEnd = token.endOffset
            if (numTokens == 0) {
                startOffset = termStart
                matchStartOffset = termStart
                endOffset = termEnd
                matchEndOffset = termEnd
                tot += score
            } else {
                startOffset = minOf(startOffset, termStart)
                endOffset = maxOf(endOffset, termEnd)
                if (score > 0f) {
                    if (tot == 0f) {
                        matchStartOffset = termStart
                        matchEndOffset = termEnd
                    } else {
                        matchStartOffset = minOf(matchStartOffset, termStart)
                        matchEndOffset = maxOf(matchEndOffset, termEnd)
                    }
                    tot += score
                }
            }
            scores[numTokens] = score
            numTokens++
        }
    }

    internal fun isDistinct(token: Token): Boolean = token.startOffset >= endOffset

    internal fun clear() {
        numTokens = 0
        tot = 0f
    }

    /** Score of the [index]-th token inside this group (`0 until getNumTokens()`). */
    public fun getScore(index: Int): Float = scores[index]

    /** Earliest start offset in the source text of a matching token (or any token if none scored). */
    public fun getStartOffset(): Int = matchStartOffset

    /** Latest end offset in the source text of a matching token (or any token if none scored). */
    public fun getEndOffset(): Int = matchEndOffset

    /** Number of tokens accumulated into this group. */
    public fun getNumTokens(): Int = numTokens

    /** Sum of token scores across all tokens in this group. */
    public fun getTotalScore(): Float = tot

    private companion object {
        const val MAX_NUM_TOKENS_PER_GROUP = 50
    }
}

/**
 * Contiguous slice of marked-up text backed by a shared buffer and carrying a relevance [score] and
 * sequential [fragNum], matching Lucene's `TextFragment`.
 */
public class TextFragment(
    /** Buffer holding the complete marked-up text across fragments. */
    public val markedUpText: CharSequence,
    /** Starting character index in [markedUpText] for this fragment. */
    public val textStartPos: Int,
    /** Zero-based sequence index of this fragment in document order. */
    public val fragNum: Int,
) {
    /** Exclusive end character index in [markedUpText] for this fragment. */
    public var textEndPos: Int = textStartPos
        internal set

    /** Relevance score assigned to this fragment by the active [HighlightScorer]. */
    public var score: Float = 0f
        internal set

    /** Merges [frag2] (which must directly follow this fragment) into this fragment. */
    public fun merge(frag2: TextFragment) {
        textEndPos = frag2.textEndPos
        score = maxOf(score, frag2.score)
    }

    /** Returns `true` if this fragment starts immediately where [fragment] ends. */
    public fun follows(fragment: TextFragment): Boolean = textStartPos == fragment.textEndPos

    override fun toString(): String = markedUpText.subSequence(textStartPos, textEndPos).toString()
}

/** Formats matched token text for output in [ClassicHighlighter], matching Lucene's `Formatter`. */
public fun interface Formatter {
    /** Returns formatted markup for [originalText] based on [tokenGroup]'s score. */
    public fun highlightTerm(originalText: String, tokenGroup: TokenGroup): String
}

/**
 * Marks up positive-scoring tokens by wrapping them in [preTag] and [postTag] (defaulting to
 * `<B>` and `</B>`), matching Lucene's `SimpleHTMLFormatter`.
 */
public open class SimpleHTMLFormatter(
    /** Opening tag inserted before matched text. */
    public val preTag: String = DEFAULT_PRE_TAG,
    /** Closing tag inserted after matched text. */
    public val postTag: String = DEFAULT_POST_TAG,
) : Formatter {
    override fun highlightTerm(originalText: String, tokenGroup: TokenGroup): String {
        if (tokenGroup.getTotalScore() <= 0f) return originalText
        return StringBuilder(preTag.length + originalText.length + postTag.length)
            .append(preTag)
            .append(originalText)
            .append(postTag)
            .toString()
    }

    private companion object {
        const val DEFAULT_PRE_TAG = "<B>"
        const val DEFAULT_POST_TAG = "</B>"
    }
}

/**
 * Formats matched tokens with HTML `<font color="..." bgcolor="..." >` tags whose RGB colors are
 * linearly interpolated between min and max hex colors by score up to [maxScore], matching Lucene's
 * `GradientFormatter`.
 */
public open class GradientFormatter(
    /** Upper score clamp corresponding to the max foreground/background colors. */
    public val maxScore: Float,
    minForegroundColor: String?,
    maxForegroundColor: String?,
    minBackgroundColor: String?,
    maxBackgroundColor: String?,
) : Formatter {
    protected val highlightForeground: Boolean = minForegroundColor != null && maxForegroundColor != null
    protected val highlightBackground: Boolean = minBackgroundColor != null && maxBackgroundColor != null

    private var fgRMin = 0
    private var fgGMin = 0
    private var fgBMin = 0
    private var fgRMax = 0
    private var fgGMax = 0
    private var fgBMax = 0

    private var bgRMin = 0
    private var bgGMin = 0
    private var bgBMin = 0
    private var bgRMax = 0
    private var bgGMax = 0
    private var bgBMax = 0

    init {
        if (highlightForeground) {
            val minFg = validateHexColor(minForegroundColor!!, "minForegroundColor")
            val maxFg = validateHexColor(maxForegroundColor!!, "maxForegroundColor")
            fgRMin = hexToInt(minFg.substring(1, 3))
            fgGMin = hexToInt(minFg.substring(3, 5))
            fgBMin = hexToInt(minFg.substring(5, 7))
            fgRMax = hexToInt(maxFg.substring(1, 3))
            fgGMax = hexToInt(maxFg.substring(3, 5))
            fgBMax = hexToInt(maxFg.substring(5, 7))
        }
        if (highlightBackground) {
            val minBg = validateHexColor(minBackgroundColor!!, "minBackgroundColor")
            val maxBg = validateHexColor(maxBackgroundColor!!, "maxBackgroundColor")
            bgRMin = hexToInt(minBg.substring(1, 3))
            bgGMin = hexToInt(minBg.substring(3, 5))
            bgBMin = hexToInt(minBg.substring(5, 7))
            bgRMax = hexToInt(maxBg.substring(1, 3))
            bgGMax = hexToInt(maxBg.substring(3, 5))
            bgBMax = hexToInt(maxBg.substring(5, 7))
        }
    }

    override fun highlightTerm(originalText: String, tokenGroup: TokenGroup): String {
        val score = tokenGroup.getTotalScore()
        if (score == 0f) return originalText
        val sb = StringBuilder()
        sb.append("<font ")
        if (highlightForeground) {
            sb.append("color=\"")
            sb.append(getForegroundColorString(score))
            sb.append("\" ")
        }
        if (highlightBackground) {
            sb.append("bgcolor=\"")
            sb.append(getBackgroundColorString(score))
            sb.append("\" ")
        }
        sb.append('>')
        sb.append(originalText)
        sb.append("</font>")
        return sb.toString()
    }

    /** Returns the `#RRGGBB` foreground hex color interpolated for [score]. */
    protected fun getForegroundColorString(score: Float): String =
        formatHex(
            getColorVal(fgRMin, fgRMax, score),
            getColorVal(fgGMin, fgGMax, score),
            getColorVal(fgBMin, fgBMax, score),
        )

    /** Returns the `#RRGGBB` background hex color interpolated for [score]. */
    protected fun getBackgroundColorString(score: Float): String =
        formatHex(
            getColorVal(bgRMin, bgRMax, score),
            getColorVal(bgGMin, bgGMax, score),
            getColorVal(bgBMin, bgBMax, score),
        )

    private fun getColorVal(colorMin: Int, colorMax: Int, score: Float): Int {
        if (colorMin == colorMax) return colorMin
        val scale = abs(colorMin - colorMax).toFloat()
        val relScorePercent = minOf(maxScore, score) / maxScore
        val colScore = scale * relScorePercent
        return minOf(colorMin, colorMax) + colScore.toInt()
    }

    private fun formatHex(r: Int, g: Int, b: Int): String =
        "#${byteToHex(r)}${byteToHex(g)}${byteToHex(b)}"

    private fun byteToHex(i: Int): String =
        "${HEX_DIGITS[(i and 0xF0) ushr 4]}${HEX_DIGITS[i and 0x0F]}"

    private fun validateHexColor(value: String, name: String): String {
        if (value.length != 7) {
            throw IllegalArgumentException("$name is not 7 bytes long eg a hex RGB value such as #FFFFFF")
        }
        return value
    }

    public companion object {
        private val HEX_DIGITS = charArrayOf(
            '0', '1', '2', '3', '4', '5', '6', '7',
            '8', '9', 'A', 'B', 'C', 'D', 'E', 'F',
        )

        /** Parses an unsigned or two's-complement hex string of up to 16 digits into an `Int`. */
        public fun hexToInt(hex: String): Int {
            if (hex.length > 16) throw NumberFormatException("Hex string too long: $hex")
            var result = 0
            for (ch in hex) {
                result = result shl 4
                val digit = when (ch) {
                    in '0'..'9' -> ch - '0'
                    in 'a'..'f' -> ch - 'a' + 10
                    in 'A'..'F' -> ch - 'A' + 10
                    else -> throw NumberFormatException("Invalid hex digit '$ch' in $hex")
                }
                result = result or digit
            }
            return result
        }
    }
}

/**
 * [GradientFormatter] variant emitting `<span style="color: #...; background: #...; ">...</span>`
 * tags instead of legacy `<font>` elements, matching Lucene's `SpanGradientFormatter`.
 */
public open class SpanGradientFormatter(
    maxScore: Float,
    minForegroundColor: String?,
    maxForegroundColor: String?,
    minBackgroundColor: String?,
    maxBackgroundColor: String?,
) : GradientFormatter(maxScore, minForegroundColor, maxForegroundColor, minBackgroundColor, maxBackgroundColor) {
    override fun highlightTerm(originalText: String, tokenGroup: TokenGroup): String {
        val score = tokenGroup.getTotalScore()
        if (score == 0f) return originalText
        val sb = StringBuilder(originalText.length + EXTRA)
        sb.append("<span style=\"")
        if (highlightForeground) {
            sb.append("color: ")
            sb.append(getForegroundColorString(score))
            sb.append("; ")
        }
        if (highlightBackground) {
            sb.append("background: ")
            sb.append(getBackgroundColorString(score))
            sb.append("; ")
        }
        sb.append("\">")
        sb.append(originalText)
        sb.append("</span>")
        return sb.toString()
    }

    private companion object {
        const val EXTRA = "<span style=\"background: #EEEEEE; color: #000000;\">...</span>".length
    }
}

/** Encodes raw document text before insertion into highlighted output, matching Lucene's `Encoder`. */
public fun interface Encoder {
    /** Returns the encoded form of [originalText]. */
    public fun encodeText(originalText: String): String
}

/** No-op [Encoder] returning [originalText] unchanged, matching Lucene's `DefaultEncoder`. */
public class DefaultEncoder : Encoder {
    override fun encodeText(originalText: String): String = originalText
}

/**
 * HTML-escapes `"`, `&`, `<`, `>`, `'`, and `/` characters into entities, matching Lucene's
 * `SimpleHTMLEncoder`.
 */
public class SimpleHTMLEncoder : Encoder {
    override fun encodeText(originalText: String): String = htmlEncode(originalText)

    public companion object {
        /** Escapes HTML special characters in [plainText] (returns `""` for null or empty input). */
        public fun htmlEncode(plainText: String?): String {
            if (plainText.isNullOrEmpty()) return ""
            val sb = StringBuilder(plainText.length)
            for (ch in plainText) {
                when (ch) {
                    '"' -> sb.append("&quot;")
                    '&' -> sb.append("&amp;")
                    '<' -> sb.append("&lt;")
                    '>' -> sb.append("&gt;")
                    '\'' -> sb.append("&#x27;")
                    '/' -> sb.append("&#x2F;")
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }
    }
}

/** Splits a token stream into highlight candidate fragments, matching Lucene's `Fragmenter`. */
public interface Fragmenter {
    /** Resets state at the start of highlighting [originalText] across [tokens]. */
    public fun start(originalText: String, tokens: List<Token>)

    /** Returns `true` if a new [TextFragment] should start right before [token]. */
    public fun isNewFragment(token: Token): Boolean
}

/** [Fragmenter] that treats the entire document text as a single fragment, matching `NullFragmenter`. */
public class NullFragmenter : Fragmenter {
    override fun start(originalText: String, tokens: List<Token>): Unit = Unit

    override fun isNewFragment(token: Token): Boolean = false
}

/**
 * [Fragmenter] that starts a new fragment whenever token offsets cross a multiple of
 * [fragmentSize] characters, matching Lucene's `SimpleFragmenter`.
 */
public class SimpleFragmenter(
    /** Target fragment size in characters (`100` by default). */
    public var fragmentSize: Int = DEFAULT_FRAGMENT_SIZE,
) : Fragmenter {
    private var currentNumFrags = 1

    override fun start(originalText: String, tokens: List<Token>) {
        currentNumFrags = 1
    }

    override fun isNewFragment(token: Token): Boolean {
        val isNewFrag = token.endOffset >= fragmentSize * currentNumFrags
        if (isNewFrag) {
            currentNumFrags++
        }
        return isNewFrag
    }

    private companion object {
        const val DEFAULT_FRAGMENT_SIZE = 100
    }
}

/**
 * [Fragmenter] that avoids breaking inside active phrase or span query matches captured by
 * [queryScorer], matching Lucene's `SimpleSpanFragmenter`.
 */
public class SimpleSpanFragmenter(
    private val queryScorer: QueryScorer,
    /** Target fragment size in characters (`100` by default). */
    public var fragmentSize: Int = DEFAULT_FRAGMENT_SIZE,
) : Fragmenter {
    private var position = -1
    private var waitForPos = -1
    private var currentNumFrags = 1
    private var textSize = 0
    private var prevRawPos = -1

    override fun start(originalText: String, tokens: List<Token>) {
        position = -1
        waitForPos = -1
        currentNumFrags = 1
        textSize = originalText.length
        prevRawPos = -1
    }

    override fun isNewFragment(token: Token): Boolean {
        val posInc = if (prevRawPos == -1) token.position + 1 else (token.position - prevRawPos)
        prevRawPos = token.position
        position += posInc

        if (waitForPos <= position) {
            waitForPos = -1
        } else if (waitForPos != -1) {
            return false
        }

        val wSpanTerm = queryScorer.getWeightedSpanTerm(token.term)
        if (wSpanTerm != null) {
            for (span in wSpanTerm.getPositionSpans()) {
                if (span.start == position) {
                    waitForPos = span.end + 1
                    break
                }
            }
        }

        val isNewFrag = token.endOffset >= fragmentSize * currentNumFrags &&
            (textSize - token.endOffset) >= (fragmentSize ushr 1)
        if (isNewFrag) {
            currentNumFrags++
        }
        return isNewFrag
    }

    private companion object {
        const val DEFAULT_FRAGMENT_SIZE = 100
    }
}

/**
 * Assigns relevance scores to individual tokens and accumulated fragments for [ClassicHighlighter],
 * matching Lucene's `highlight.Scorer`.
 */
public interface HighlightScorer {
    /** Prepares term weights or position spans for [tokens]. */
    public fun init(tokens: List<Token>)

    /** Resets fragment-level score tracking for [newFragment]. */
    public fun startFragment(newFragment: TextFragment)

    /** Returns the positive match score for [token], or `0f` if it does not match. */
    public fun getTokenScore(token: Token): Float

    /** Returns the relevance score accumulated for the current fragment so far. */
    public fun getFragmentScore(): Float
}

/**
 * Alias for [HighlightScorer], matching Apache Lucene's `org.apache.lucene.search.highlight.Scorer`.
 */
public typealias Scorer = HighlightScorer

/**
 * Extracts flat [WeightedTerm]s and optional IDF-weighted terms from a [Query], matching Lucene's
 * `QueryTermExtractor`.
 */
public object QueryTermExtractor {
    /**
     * Extracts unique weighted terms referenced by [query]. When [prohibited] is `false`, `MustNot`
     * clauses are skipped. When [fieldName] is non-null, only clauses matching that field are
     * collected.
     */
    public fun getTerms(
        query: Query,
        prohibited: Boolean = false,
        fieldName: String? = null,
    ): List<WeightedTerm> {
        val terms = HashMap<String, WeightedTerm>()
        extractTerms(query, boost = 1f, terms = terms, prohibited = prohibited, fieldName = fieldName)
        return terms.values.toList()
    }

    /**
     * Extracts [fieldName] terms from [query] weighted by Lucene's classic highlighter IDF formula:
     * `boost * (ln(totalNumDocs / (docFreq + 1.0)) + 1.0)`.
     */
    public fun getIdfWeightedTerms(
        query: Query,
        reader: IndexReader,
        fieldName: String,
    ): List<WeightedTerm> {
        val extracted = getTerms(query, prohibited = false, fieldName = fieldName)
        val totalNumDocs = reader.maxDoc
        for (wt in extracted) {
            val df = readerDocFreq(reader, fieldName, wt.term)
            val idf = (ln(totalNumDocs / (df + 1.0)) + 1.0).toFloat()
            wt.weight *= idf
        }
        return extracted
    }

    private fun extractTerms(
        query: Query,
        boost: Float,
        terms: MutableMap<String, WeightedTerm>,
        prohibited: Boolean,
        fieldName: String?,
    ) {
        fun addTerm(field: String, term: String, weight: Float = boost) {
            if (fieldName != null && field != fieldName) return
            val existing = terms[term]
            if (existing == null || existing.weight < weight) {
                terms[term] = WeightedTerm(weight, term)
            }
        }

        when (query) {
            is BoostQuery -> extractTerms(query.query, boost * query.boost, terms, prohibited, fieldName)
            is ConstantScoreQuery -> extractTerms(query.query, boost, terms, prohibited, fieldName)
            is BooleanQuery -> {
                for (clause in query.clauses) {
                    if (clause.occur != Occur.MustNot || prohibited) {
                        extractTerms(clause.query, boost, terms, prohibited, fieldName)
                    }
                }
            }
            is DisjunctionMaxQuery -> {
                for (d in query.disjuncts) extractTerms(d, boost, terms, prohibited, fieldName)
            }
            is FunctionScoreQuery -> extractTerms(query.query, boost, terms, prohibited, fieldName)
            is HumanReadableQuery -> extractTerms(query.wrappedQuery, boost, terms, prohibited, fieldName)
            is NGramPhraseQuery -> extractTerms(query.rewrite(), boost, terms, prohibited, fieldName)
            is RescoreTopNQuery -> extractTerms(query.query, boost, terms, prohibited, fieldName)
            is BayesianScoreQuery -> extractTerms(query.query, boost, terms, prohibited, fieldName)
            is LogOddsFusionQuery -> for (clause in query.clauses) extractTerms(clause, boost, terms, prohibited, fieldName)
            is IndriAndQuery -> for (clause in query.clauses) extractTerms(clause.query, boost, terms, prohibited, fieldName)
            is DocAndScoreQuery -> Unit
            is IndexSortSortedNumericDocValuesRangeQuery -> extractTerms(query.fallbackQuery, boost, terms, prohibited, fieldName)
            is MoreLikeThisQuery -> Unit
            is FloatVectorSimilarityQuery, is ByteVectorSimilarityQuery, is Float16VectorSimilarityQuery,
            is SeededKnnVectorQuery, is PatienceKnnVectorQuery,
            is SortedNumericDocValuesSetQuery, is SortedDocValuesSetQuery,
            is BinaryRangeFieldRangeQuery,
            is LatLonShapeDocValuesQuery,
            is XYShapeDocValuesQuery,
            is XYDocValuesPointInGeometryQuery,
            is MultiRangeQuery,
            is SortedNumericDocValuesMultiRangeQuery,
            is SortedSetDocValuesMultiRangeQuery -> Unit
            is CoveringQuery -> {
                for (q in query.queries) extractTerms(q, boost, terms, prohibited, fieldName)
            }
            is DrillDownQuery -> query.baseQuery?.let { extractTerms(it, boost, terms, prohibited, fieldName) }
            is TermQuery -> addTerm(query.field, query.term)
            is PhraseQuery -> for (t in query.terms) addTerm(query.field, t)
            is MultiPhraseQuery -> for (slot in query.termArrays) for (t in slot) addTerm(query.field, t)
            is TermInSetQuery -> for (t in query.terms) addTerm(query.field, t)
            is CommonTermsQuery -> for (t in query.terms) addTerm(query.field, t)
            is SynonymQuery -> for ((t, tb) in query.terms) addTerm(query.field, t, boost * tb)
            is BlendedTermQuery -> for ((tq, tb) in query.terms) addTerm(tq.field, tq.term, boost * tb)
            is CombinedFieldQuery -> for (f in query.fields.keys) for (t in query.terms) addTerm(f, t)
            is PhraseWildcardQuery -> {
                for (t in query.terms) {
                    if (t is PhraseWildcardTerm.Single) addTerm(query.field, t.term)
                }
            }
            is TermAutomatonQuery -> for (t in query.terms()) addTerm(query.field, t)
            is AutomatonQuery -> {
                if (query.compiled.type == com.oddlyclever.kucene.store.automaton.CompiledAutomaton.AUTOMATON_TYPE.SINGLE) {
                    query.compiled.term?.let { addTerm(query.field, it.decodeToString()) }
                }
            }
            is SpanQuery -> {
                val spanTerms = HashSet<String>()
                collectFlatSpanTerms(query, spanTerms)
                for (t in spanTerms) addTerm(query.field, t)
            }
            else -> Unit
        }
    }
}

/**
 * Scores fragments by the sum of unique query term weights encountered inside each fragment,
 * matching Lucene's `QueryTermScorer`.
 */
public open class QueryTermScorer(weightedTerms: List<WeightedTerm>) : HighlightScorer {
    private val termsToFind = HashMap<String, WeightedTerm>()
    private var uniqueTermsInFragment = HashSet<String>()
    private var totalScore = 0f

    /** Highest term weight across all terms indexed by this scorer. */
    public var maxTermWeight: Float = 0f
        private set

    /** Creates a [QueryTermScorer] extracting terms from [query] (optionally scoped to [fieldName]). */
    public constructor(query: Query, fieldName: String? = null) :
        this(QueryTermExtractor.getTerms(query, prohibited = false, fieldName = fieldName))

    /** Creates an IDF-weighted [QueryTermScorer] using statistics from [reader] on [fieldName]. */
    public constructor(query: Query, reader: IndexReader, fieldName: String) :
        this(QueryTermExtractor.getIdfWeightedTerms(query, reader, fieldName))

    init {
        for (wt in weightedTerms) {
            val existing = termsToFind[wt.term]
            if (existing == null || existing.weight < wt.weight) {
                termsToFind[wt.term] = wt
                maxTermWeight = maxOf(maxTermWeight, wt.weight)
            }
        }
    }

    override fun init(tokens: List<Token>): Unit = Unit

    override fun startFragment(newFragment: TextFragment) {
        uniqueTermsInFragment = HashSet()
        totalScore = 0f
    }

    override fun getTokenScore(token: Token): Float {
        val qt = termsToFind[token.term] ?: return 0f
        if (uniqueTermsInFragment.add(token.term)) {
            totalScore += qt.weight
        }
        return qt.weight
    }

    override fun getFragmentScore(): Float = totalScore

    /** Hook invoked once all fragments for a document have been processed, matching Lucene. */
    public open fun allFragmentsProcessed(): Unit = Unit
}

/**
 * Position-aware fragment scorer matching Lucene's `QueryScorer`: extracts [WeightedSpanTerm]s
 * from phrases, spans, and multi-term queries so tokens in phrase/span queries only highlight when
 * their token position falls inside a real match in the analyzed document.
 */
public open class QueryScorer : HighlightScorer {
    private val query: Query?
    private val reader: IndexReader?
    private val field: String?
    private val defaultField: String?
    private val skipInitExtractor: Boolean

    private var fieldWeightedSpanTerms: MutableMap<String, WeightedSpanTerm> = HashMap()
    private var foundTerms: HashSet<String> = HashSet()
    private var totalScore = 0f

    /** Highest weight among all extracted [WeightedSpanTerm]s. */
    public var maxTermWeight: Float = 0f
        private set

    /** Whether prefix/wildcard/fuzzy/regexp/range queries expand against document tokens (`true` by default). */
    public var expandMultiTermQuery: Boolean = true

    /** Whether payloads are inspected during extraction (`false` by default, parity toggle). */
    public var usePayloads: Boolean = false

    /**
     * Whether non-caching token streams would be wrapped for reset (`true` by default; parity toggle
     * for Lucene's `QueryScorer.setWrapIfNotCachingTokenFilter`).
     */
    public var wrapIfNotCachingTokenFilter: Boolean = true

    /** Maximum character offset inspected while extracting span terms (`51_200` by default). */
    public var maxDocCharsToAnalyze: Int = ClassicHighlighter.DEFAULT_MAX_CHARS_TO_ANALYZE

    /** Returns whether payloads are enabled on this scorer, matching Lucene's `isUsePayloads()`. */
    public fun isUsePayloads(): Boolean = usePayloads

    /** Creates a position-aware scorer for [query], optionally scoped to [field] with fallback [defaultField]. */
    public constructor(
        query: Query,
        field: String? = null,
        defaultField: String? = null,
    ) {
        this.query = query
        this.reader = null
        this.field = field
        this.defaultField = defaultField
        this.skipInitExtractor = false
    }

    /** Creates an IDF-weighted position-aware scorer using document frequencies from [reader] on [field]. */
    public constructor(
        query: Query,
        reader: IndexReader,
        field: String,
        defaultField: String? = null,
    ) {
        this.query = query
        this.reader = reader
        this.field = field
        this.defaultField = defaultField
        this.skipInitExtractor = false
    }

    /** Creates a scorer directly from pre-built [weightedTerms] without query re-extraction. */
    public constructor(weightedTerms: List<WeightedSpanTerm>) {
        this.query = null
        this.reader = null
        this.field = null
        this.defaultField = null
        this.skipInitExtractor = true
        for (wt in weightedTerms) {
            putWeightedSpanTerm(fieldWeightedSpanTerms, wt)
            maxTermWeight = maxOf(maxTermWeight, wt.weight)
        }
    }

    /** Returns the extracted [WeightedSpanTerm] for [token], or `null` if [token] is not matched. */
    public fun getWeightedSpanTerm(token: String): WeightedSpanTerm? = fieldWeightedSpanTerms[token]

    override fun init(tokens: List<Token>) {
        if (skipInitExtractor) return
        val q = query ?: return
        val extracted = HashMap<String, WeightedSpanTerm>()
        val boundedTokens = tokens.filter { it.startOffset < maxDocCharsToAnalyze }
        val byTerm = HashMap<String, MutableList<Token>>()
        for (t in boundedTokens) {
            byTerm.getOrPut(t.term) { ArrayList() }.add(t)
        }
        extractWeightedSpanTermsFromQuery(
            q = q,
            boost = 1f,
            boundedTokens = boundedTokens,
            byTerm = byTerm,
            expandMultiTermQuery = expandMultiTermQuery,
            fieldMatches = ::fieldMatches,
            out = extracted,
        )

        val r = reader
        if (r != null) {
            val totalNumDocs = r.maxDoc
            val dfField = field ?: defaultField ?: ""
            for (wt in extracted.values) {
                val df = readerDocFreq(r, dfField, wt.term)
                val idf = (ln(totalNumDocs / (df + 1.0)) + 1.0).toFloat()
                wt.weight *= idf
            }
        }

        var maxW = 0f
        for (wt in extracted.values) {
            maxW = maxOf(maxW, wt.weight)
        }
        fieldWeightedSpanTerms = extracted
        maxTermWeight = maxW
    }

    override fun startFragment(newFragment: TextFragment) {
        foundTerms = HashSet()
        totalScore = 0f
    }

    override fun getTokenScore(token: Token): Float {
        val wt = fieldWeightedSpanTerms[token.term] ?: return 0f
        if (wt.positionSensitive && !wt.checkPosition(token.position)) {
            return 0f
        }
        val score = wt.weight
        if (foundTerms.add(token.term)) {
            totalScore += score
        }
        return score
    }

    override fun getFragmentScore(): Float = totalScore

    private fun fieldMatches(queryField: String): Boolean = when {
        field == null -> true
        queryField == field -> true
        defaultField != null && queryField == defaultField -> true
        else -> false
    }
}

internal fun extractWeightedSpanTermsFromQuery(
    q: Query,
    boost: Float,
    boundedTokens: List<Token>,
    byTerm: Map<String, List<Token>>,
    expandMultiTermQuery: Boolean,
    fieldMatches: (String) -> Boolean,
    out: MutableMap<String, WeightedSpanTerm>,
    onUnknownQuery: (Query, Float, MutableMap<String, WeightedSpanTerm>) -> Unit = { _, _, _ -> },
) {
    fun addSimpleTerm(term: String, weight: Float = boost) {
        putWeightedSpanTerm(out, WeightedSpanTerm(weight, term, positionSensitive = false))
    }

    fun recurse(sub: Query, subBoost: Float = boost) {
        extractWeightedSpanTermsFromQuery(
            q = sub,
            boost = subBoost,
            boundedTokens = boundedTokens,
            byTerm = byTerm,
            expandMultiTermQuery = expandMultiTermQuery,
            fieldMatches = fieldMatches,
            out = out,
            onUnknownQuery = onUnknownQuery,
        )
    }

    when (q) {
        is BoostQuery -> recurse(q.query, boost * q.boost)
        is ConstantScoreQuery -> recurse(q.query)
        is BooleanQuery -> {
            for (clause in q.clauses) {
                if (clause.occur != Occur.MustNot) {
                    recurse(clause.query)
                }
            }
        }
        is DisjunctionMaxQuery -> {
            for (d in q.disjuncts) recurse(d)
        }
        is FunctionScoreQuery -> recurse(q.query)
        is HumanReadableQuery -> recurse(q.wrappedQuery)
        is NGramPhraseQuery -> recurse(q.rewrite())
        is RescoreTopNQuery -> recurse(q.query)
        is BayesianScoreQuery -> recurse(q.query)
        is LogOddsFusionQuery -> for (clause in q.clauses) recurse(clause)
        is IndriAndQuery -> for (clause in q.clauses) recurse(clause.query)
        is DocAndScoreQuery -> Unit
        is IndexSortSortedNumericDocValuesRangeQuery -> recurse(q.fallbackQuery)
        is MoreLikeThisQuery -> Unit
        is FloatVectorSimilarityQuery, is ByteVectorSimilarityQuery, is Float16VectorSimilarityQuery,
        is SeededKnnVectorQuery, is PatienceKnnVectorQuery,
        is SortedNumericDocValuesSetQuery, is SortedDocValuesSetQuery,
        is BinaryRangeFieldRangeQuery,
        is LatLonShapeDocValuesQuery,
        is XYShapeDocValuesQuery,
        is XYDocValuesPointInGeometryQuery,
        is MultiRangeQuery,
        is SortedNumericDocValuesMultiRangeQuery,
        is SortedSetDocValuesMultiRangeQuery -> Unit
        is CoveringQuery -> for (sub in q.queries) recurse(sub)
        is DrillDownQuery -> q.baseQuery?.let { recurse(it) }
        is TermQuery -> if (fieldMatches(q.field)) addSimpleTerm(q.term)
        is TermInSetQuery -> if (fieldMatches(q.field)) q.terms.forEach { addSimpleTerm(it) }
        is CommonTermsQuery -> if (fieldMatches(q.field)) q.terms.forEach { addSimpleTerm(it) }
        is SynonymQuery -> if (fieldMatches(q.field)) {
            for ((t, tb) in q.terms) addSimpleTerm(t, boost * tb)
        }
        is BlendedTermQuery -> {
            for ((tq, tb) in q.terms) {
                if (fieldMatches(tq.field)) addSimpleTerm(tq.term, boost * tb)
            }
        }
        is CombinedFieldQuery -> if (q.fields.keys.any { fieldMatches(it) }) q.terms.forEach { addSimpleTerm(it) }
        is PrefixQuery -> if (expandMultiTermQuery && fieldMatches(q.field)) {
            for (term in byTerm.keys) if (term.startsWith(q.prefix)) addSimpleTerm(term)
        }
        is WildcardQuery -> if (expandMultiTermQuery && fieldMatches(q.field)) {
            for (term in byTerm.keys) if (matchesWildcardPattern(term, q.pattern)) addSimpleTerm(term)
        }
        is FuzzyQuery -> if (expandMultiTermQuery && fieldMatches(q.field)) {
            for (term in byTerm.keys) if (q.matches(term)) addSimpleTerm(term)
        }
        is RegexpQuery -> if (expandMultiTermQuery && fieldMatches(q.field)) {
            for (term in byTerm.keys) if (q.matches(term)) addSimpleTerm(term)
        }
        is AutomatonQuery -> if (expandMultiTermQuery && fieldMatches(q.field)) {
            for (term in byTerm.keys) if (q.matches(term)) addSimpleTerm(term)
        }
        is TermRangeQuery -> if (expandMultiTermQuery && fieldMatches(q.field)) {
            for (term in byTerm.keys) {
                if (matchesTermRange(term, q.lowerTerm, q.upperTerm, q.includeLower, q.includeUpper)) {
                    addSimpleTerm(term)
                }
            }
        }
        is PhraseQuery -> if (fieldMatches(q.field) && q.terms.isNotEmpty()) {
            if (q.terms.size == 1) {
                addSimpleTerm(q.terms[0])
            } else {
                val slotLists = q.terms.map { t -> byTerm[t] ?: return }
                val spanList = findPhrasePositionSpans(q.terms, slotLists, q.positions, q.slop)
                if (spanList.isNotEmpty()) {
                    for (term in q.terms.distinct()) {
                        putWeightedSpanTerm(
                            out,
                            WeightedSpanTerm(boost, term, positionSensitive = true).apply {
                                addPositionSpans(spanList)
                            },
                        )
                    }
                }
            }
        }
        is MultiPhraseQuery -> if (fieldMatches(q.field) && q.termArrays.isNotEmpty() && q.termArrays.none { it.isEmpty() }) {
            if (q.termArrays.size == 1) {
                for (t in q.termArrays[0]) addSimpleTerm(t)
            } else {
                val slotLists = q.termArrays.map { slot ->
                    slot.flatMap { byTerm[it].orEmpty() }.sortedBy { it.position }
                }
                if (slotLists.all { it.isNotEmpty() }) {
                    val slotKeys = q.termArrays.map { slot -> slot.sorted().joinToString("\u0000") }
                    val matchedGroups = ArrayList<List<Token>>()
                    findSlotPhraseMatches(slotKeys, slotLists, q.positions, q.slop, matchedGroups)
                    if (matchedGroups.isNotEmpty()) {
                        val spans = matchedGroups.map { g ->
                            PositionSpan(g.minOf { it.position }, g.maxOf { it.position })
                        }
                        for (term in q.termArrays.flatten().distinct()) {
                            putWeightedSpanTerm(
                                out,
                                WeightedSpanTerm(boost, term, positionSensitive = true).apply {
                                    addPositionSpans(spans)
                                },
                            )
                        }
                    }
                }
            }
        }
        is PhraseWildcardQuery -> if (fieldMatches(q.field)) {
            for (t in q.terms) {
                when (t) {
                    is PhraseWildcardTerm.Single -> addSimpleTerm(t.term)
                    is PhraseWildcardTerm.Multi -> if (expandMultiTermQuery) {
                        for (term in byTerm.keys) if (matchesPhraseWildcard(t, term)) addSimpleTerm(term)
                    }
                }
            }
        }
        is TermAutomatonQuery -> if (fieldMatches(q.field)) {
            for (t in q.terms()) addSimpleTerm(t)
        }
        is SpanQuery -> if (fieldMatches(q.field) && boundedTokens.isNotEmpty()) {
            val positionsByTerm = HashMap<String, MutableList<Int>>()
            for (tok in boundedTokens) {
                positionsByTerm.getOrPut(tok.term) { ArrayList() }.add(tok.position)
            }
            val docSpans = evaluateDocumentSpans(q, positionsByTerm, positionsByTerm.keys)
            if (docSpans.isNotEmpty()) {
                val posSpans = docSpans.map { PositionSpan(it.start, (it.end - 1).coerceAtLeast(it.start)) }
                val leafTerms = HashSet<String>()
                collectSpanMatchingTerms(q, byTerm.keys, leafTerms)
                for (term in leafTerms) {
                    putWeightedSpanTerm(
                        out,
                        WeightedSpanTerm(boost, term, positionSensitive = true).apply {
                            addPositionSpans(posSpans)
                        },
                    )
                }
            }
        }
        else -> onUnknownQuery(q, boost, out)
    }
}

/**
 * Classic token-stream fragment highlighter matching Apache Lucene's
 * `org.apache.lucene.search.highlight.Highlighter`: splits analyzed text using a [Fragmenter],
 * scores each fragment using a [HighlightScorer], encodes text with an [Encoder], formats hits
 * with a [Formatter], and optionally merges contiguous top-scoring fragments.
 */
public open class ClassicHighlighter(
    /** Formatter used to decorate matched token groups (default [SimpleHTMLFormatter]). */
    public var formatter: Formatter = SimpleHTMLFormatter(),
    /** Encoder applied to plain text and highlighted tokens (default [DefaultEncoder]). */
    public var encoder: Encoder = DefaultEncoder(),
    /** Scorer assigning weights to tokens and fragments. */
    public var fragmentScorer: HighlightScorer,
) {
    /** Secondary constructor matching Lucene's `Highlighter(Scorer)` with default formatter and encoder. */
    public constructor(fragmentScorer: HighlightScorer) : this(
        formatter = SimpleHTMLFormatter(),
        encoder = DefaultEncoder(),
        fragmentScorer = fragmentScorer,
    )

    /** Fragmenter dividing text into scored fragments (default 100-char [SimpleFragmenter]). */
    public var textFragmenter: Fragmenter = SimpleFragmenter()

    /** Maximum character offset in input text to analyze (`51_200` by default). */
    public var maxDocCharsToAnalyze: Int = DEFAULT_MAX_CHARS_TO_ANALYZE

    /** Analyzes [text] with [analyzer] on [fieldName] and returns the single highest-scoring fragment, or `null`. */
    public fun getBestFragment(analyzer: Analyzer, fieldName: String, text: String): String? =
        getBestFragment(analyzer.tokenize(fieldName, text), text)

    /** Highlights [tokens] against [text] and returns the single highest-scoring fragment, or `null`. */
    public fun getBestFragment(tokens: List<Token>, text: String): String? =
        getBestFragments(tokens, text, maxNumFragments = 1).firstOrNull()

    /** Returns up to [maxNumFragments] positive-scoring highlighted fragments for [text] using [analyzer]. */
    public fun getBestFragments(
        analyzer: Analyzer,
        fieldName: String,
        text: String,
        maxNumFragments: Int,
    ): List<String> = getBestFragments(analyzer.tokenize(fieldName, text), text, maxNumFragments)

    /** Returns up to [maxNumFragments] positive-scoring highlighted fragments for [tokens] over [text]. */
    public fun getBestFragments(
        tokens: List<Token>,
        text: String,
        maxNumFragments: Int,
    ): List<String> =
        getBestTextFragments(tokens, text, mergeContiguousFragments = true, maxNumFragments = maxNumFragments)
            .filter { it.score > 0f }
            .map { it.toString() }

    /** Highlights up to [maxNumFragments] fragments with [analyzer] and joins them with [separator]. */
    public fun getBestFragments(
        analyzer: Analyzer,
        fieldName: String,
        text: String,
        maxNumFragments: Int,
        separator: String,
    ): String = getBestFragments(analyzer.tokenize(fieldName, text), text, maxNumFragments, separator)

    /** Highlights up to [maxNumFragments] fragments over [tokens] and joins them with [separator]. */
    public fun getBestFragments(
        tokens: List<Token>,
        text: String,
        maxNumFragments: Int,
        separator: String,
    ): String = getBestFragments(tokens, text, maxNumFragments).joinToString(separator)

    /**
     * Produces up to [maxNumFragments] top-scoring [TextFragment]s ordered by descending score (and
     * ascending fragment number on ties), optionally merging contiguous fragments.
     */
    public fun getBestTextFragments(
        tokens: List<Token>,
        text: String,
        mergeContiguousFragments: Boolean,
        maxNumFragments: Int,
    ): List<TextFragment> {
        val docFrags = ArrayList<TextFragment>()
        val newText = StringBuilder()
        var currentFrag = TextFragment(newText, newText.length, docFrags.size)

        fragmentScorer.init(tokens)
        textFragmenter.start(text, tokens)
        fragmentScorer.startFragment(currentFrag)
        docFrags.add(currentFrag)

        val fragQueue = FragmentMinHeap(maxNumFragments.coerceAtLeast(1))
        var lastEndOffset = 0
        val tokenGroup = TokenGroup()

        for (token in tokens) {
            if (token.startOffset >= maxDocCharsToAnalyze) break
            if (token.endOffset > text.length || token.startOffset > text.length) {
                throw InvalidTokenOffsetsException(
                    "Token ${token.term} exceeds length of provided text sized ${text.length}",
                )
            }
            if (tokenGroup.getNumTokens() > 0 && tokenGroup.isDistinct(token)) {
                val startOffset = tokenGroup.getStartOffset()
                val endOffset = tokenGroup.getEndOffset()
                val tokenText = text.substring(startOffset, endOffset)
                val markedUp = formatter.highlightTerm(encoder.encodeText(tokenText), tokenGroup)
                if (startOffset > lastEndOffset) {
                    newText.append(encoder.encodeText(text.substring(lastEndOffset, startOffset)))
                }
                newText.append(markedUp)
                lastEndOffset = maxOf(endOffset, lastEndOffset)
                tokenGroup.clear()

                if (textFragmenter.isNewFragment(token)) {
                    currentFrag.score = fragmentScorer.getFragmentScore()
                    currentFrag.textEndPos = newText.length
                    currentFrag = TextFragment(newText, newText.length, docFrags.size)
                    fragmentScorer.startFragment(currentFrag)
                    docFrags.add(currentFrag)
                }
            }
            tokenGroup.addToken(token, fragmentScorer.getTokenScore(token))
        }

        currentFrag.score = fragmentScorer.getFragmentScore()

        if (tokenGroup.getNumTokens() > 0) {
            val startOffset = tokenGroup.getStartOffset()
            val endOffset = tokenGroup.getEndOffset()
            val tokenText = text.substring(startOffset, endOffset)
            val markedUp = formatter.highlightTerm(encoder.encodeText(tokenText), tokenGroup)
            if (startOffset > lastEndOffset) {
                newText.append(encoder.encodeText(text.substring(lastEndOffset, startOffset)))
            }
            newText.append(markedUp)
            lastEndOffset = maxOf(lastEndOffset, endOffset)
        }

        if (lastEndOffset < text.length && text.length <= maxDocCharsToAnalyze) {
            newText.append(encoder.encodeText(text.substring(lastEndOffset)))
        }
        currentFrag.textEndPos = newText.length

        if (maxNumFragments <= 0) return emptyList()

        for (frag in docFrags) {
            fragQueue.insertWithOverflow(frag)
        }

        val count = fragQueue.size
        val result = arrayOfNulls<TextFragment>(count)
        for (idx in count - 1 downTo 0) {
            result[idx] = fragQueue.pop()
        }

        if (mergeContiguousFragments) {
            mergeContiguous(result)
        }
        return result.filterNotNull()
    }

    private fun mergeContiguous(frag: Array<TextFragment?>) {
        if (frag.size <= 1) return
        var mergingStillBeingDone: Boolean
        do {
            mergingStillBeingDone = false
            for (i in frag.indices) {
                if (frag[i] == null) continue
                for (x in frag.indices) {
                    if (frag[x] == null) continue
                    val fi = frag[i] ?: break
                    val fx = frag[x]!!
                    var frag1: TextFragment? = null
                    var frag2: TextFragment? = null
                    var frag1Num = 0
                    var frag2Num = 0
                    if (fi.follows(fx)) {
                        frag1 = fx
                        frag1Num = x
                        frag2 = fi
                        frag2Num = i
                    } else if (fx.follows(fi)) {
                        frag1 = fi
                        frag1Num = i
                        frag2 = fx
                        frag2Num = x
                    }
                    if (frag1 != null && frag2 != null) {
                        val bestNum: Int
                        val worstNum: Int
                        if (frag1.score > frag2.score) {
                            bestNum = frag1Num
                            worstNum = frag2Num
                        } else {
                            bestNum = frag2Num
                            worstNum = frag1Num
                        }
                        frag1.merge(frag2)
                        frag[worstNum] = null
                        frag[bestNum] = frag1
                        mergingStillBeingDone = true
                    }
                }
            }
        } while (mergingStillBeingDone)
    }

    private class FragmentMinHeap(private val maxSize: Int) {
        private val heap = arrayOfNulls<TextFragment>(maxSize + 1)
        var size = 0
            private set

        fun insertWithOverflow(element: TextFragment) {
            if (size < maxSize) {
                size++
                heap[size] = element
                upHeap(size)
                return
            }
            val top = heap[1] ?: return
            if (lessThan(top, element)) {
                heap[1] = element
                downHeap(1)
            }
        }

        fun pop(): TextFragment? {
            if (size == 0) return null
            val res = heap[1]
            heap[1] = heap[size]
            heap[size] = null
            size--
            downHeap(1)
            return res
        }

        private fun lessThan(a: TextFragment, b: TextFragment): Boolean =
            if (a.score == b.score) a.fragNum > b.fragNum else a.score < b.score

        private fun upHeap(orig: Int) {
            var i = orig
            val node = heap[i]!!
            var j = i ushr 1
            while (j > 0 && lessThan(node, heap[j]!!)) {
                heap[i] = heap[j]
                i = j
                j = j ushr 1
            }
            heap[i] = node
        }

        private fun downHeap(start: Int) {
            var i = start
            val node = heap[i] ?: return
            var j = i shl 1
            var k = j + 1
            if (k <= size && lessThan(heap[k]!!, heap[j]!!)) j = k
            while (j <= size && lessThan(heap[j]!!, node)) {
                heap[i] = heap[j]
                i = j
                j = i shl 1
                k = j + 1
                if (k <= size && lessThan(heap[k]!!, heap[j]!!)) j = k
            }
            heap[i] = node
        }
    }

    public companion object {
        /** Default maximum number of characters analyzed in a document (`51_200`). */
        public const val DEFAULT_MAX_CHARS_TO_ANALYZE: Int = 50 * 1024
    }
}

internal fun readerDocFreq(reader: IndexReader, field: String, term: String): Int {
    var df = 0
    for (ctx in reader.leaves()) {
        val te = ctx.reader.terms(field)?.iterator() ?: continue
        if (te.seekExact(term)) df += te.docFreq()
    }
    return df
}

internal fun putWeightedSpanTerm(map: MutableMap<String, WeightedSpanTerm>, incoming: WeightedSpanTerm) {
    val existing = map[incoming.term]
    if (existing == null) {
        map[incoming.term] = incoming
        return
    }
    if (existing.weight < incoming.weight) {
        existing.weight = incoming.weight
    }
    if (!incoming.positionSensitive) {
        // Matches Lucene's PositionCheckingMap: any non-positional match overrides positional restriction.
        existing.positionSensitive = false
    } else if (existing.positionSensitive) {
        existing.addPositionSpans(incoming.getPositionSpans())
    }
}

private fun collectFlatSpanTerms(query: SpanQuery, out: MutableSet<String>) {
    when (query) {
        is com.oddlyclever.kucene.SpanGapQuery -> Unit
        is SpanTermQuery -> out.add(query.term)
        is SpanNearQuery -> query.clauses.forEach { collectFlatSpanTerms(it, out) }
        is SpanOrQuery -> query.clauses.forEach { collectFlatSpanTerms(it, out) }
        is SpanNotQuery -> collectFlatSpanTerms(query.include, out)
        is SpanFirstQuery -> collectFlatSpanTerms(query.match, out)
        is SpanPositionRangeQuery -> collectFlatSpanTerms(query.match, out)
        is SpanPositionCheckQuery -> collectFlatSpanTerms(query.match, out)
        is SpanContainingQuery -> {
            collectFlatSpanTerms(query.big, out)
            collectFlatSpanTerms(query.little, out)
        }
        is SpanWithinQuery -> {
            collectFlatSpanTerms(query.big, out)
            collectFlatSpanTerms(query.little, out)
        }
        is FieldMaskingSpanQuery -> collectFlatSpanTerms(query.maskedQuery, out)
        is com.oddlyclever.kucene.PayloadScoreQuery -> collectFlatSpanTerms(query.wrappedQuery, out)
        is com.oddlyclever.kucene.SpanPayloadCheckQuery -> collectFlatSpanTerms(query.match, out)
        is SpanMultiTermQueryWrapper -> Unit
    }
}

private fun collectSpanMatchingTerms(query: SpanQuery, vocabulary: Set<String>, out: MutableSet<String>) {
    when (query) {
        is com.oddlyclever.kucene.SpanGapQuery -> Unit
        is SpanTermQuery -> out.add(query.term)
        is SpanNearQuery -> query.clauses.forEach { collectSpanMatchingTerms(it, vocabulary, out) }
        is SpanOrQuery -> query.clauses.forEach { collectSpanMatchingTerms(it, vocabulary, out) }
        is SpanNotQuery -> collectSpanMatchingTerms(query.include, vocabulary, out)
        is SpanFirstQuery -> collectSpanMatchingTerms(query.match, vocabulary, out)
        is SpanPositionRangeQuery -> collectSpanMatchingTerms(query.match, vocabulary, out)
        is SpanPositionCheckQuery -> collectSpanMatchingTerms(query.match, vocabulary, out)
        is SpanContainingQuery -> {
            collectSpanMatchingTerms(query.big, vocabulary, out)
            collectSpanMatchingTerms(query.little, vocabulary, out)
        }
        is SpanWithinQuery -> {
            collectSpanMatchingTerms(query.big, vocabulary, out)
            collectSpanMatchingTerms(query.little, vocabulary, out)
        }
        is FieldMaskingSpanQuery -> collectSpanMatchingTerms(query.maskedQuery, vocabulary, out)
        is com.oddlyclever.kucene.PayloadScoreQuery -> collectSpanMatchingTerms(query.wrappedQuery, vocabulary, out)
        is com.oddlyclever.kucene.SpanPayloadCheckQuery -> collectSpanMatchingTerms(query.match, vocabulary, out)
        is SpanMultiTermQueryWrapper -> {
            when (val inner = query.query) {
                is PrefixQuery -> vocabulary.filterTo(out) { it.startsWith(inner.prefix) }
                is WildcardQuery -> vocabulary.filterTo(out) { matchesWildcardPattern(it, inner.pattern) }
                is FuzzyQuery -> vocabulary.filterTo(out) { inner.matches(it) }
                is RegexpQuery -> vocabulary.filterTo(out) { inner.matches(it) }
                is AutomatonQuery -> vocabulary.filterTo(out) { inner.matches(it) }
                is TermRangeQuery -> vocabulary.filterTo(out) {
                    matchesTermRange(it, inner.lowerTerm, inner.upperTerm, inner.includeLower, inner.includeUpper)
                }
                else -> Unit
            }
        }
    }
}

private fun findPhrasePositionSpans(
    terms: List<String>,
    tokenLists: List<List<Token>>,
    positions: List<Int>,
    slop: Int,
): List<PositionSpan> {
    val groups = ArrayList<List<Token>>()
    findSlotPhraseMatches(terms, tokenLists, positions, slop, groups)
    return groups.map { g -> PositionSpan(g.minOf { it.position }, g.maxOf { it.position }) }
}

private fun findSlotPhraseMatches(
    slotKeys: List<String>,
    tokenLists: List<List<Token>>,
    positions: List<Int>,
    slop: Int,
    out: MutableList<List<Token>>,
) {
    val basePos = positions[0]
    val relOffsets = IntArray(positions.size) { positions[it] - basePos }

    if (slop == 0) {
        val posSets = tokenLists.map { list -> list.groupBy { it.position } }
        for (startTok in tokenLists[0]) {
            val matched = ArrayList<Token>(slotKeys.size)
            matched.add(startTok)
            var ok = true
            for (i in 1 until slotKeys.size) {
                val atPos = posSets[i][startTok.position + relOffsets[i]]
                if (atPos == null) {
                    ok = false
                    break
                }
                matched.addAll(atPos)
            }
            if (ok) out.add(matched)
        }
        return
    }

    val indices = IntArray(slotKeys.size)
    val hasRepeats = slotKeys.toSet().size < slotKeys.size
    if (hasRepeats) {
        for (i in slotKeys.indices) {
            for (j in 0 until i) {
                while (slotKeys[i] == slotKeys[j] &&
                    tokenLists[i][indices[i]].position <= tokenLists[j][indices[j]].position
                ) {
                    if (indices[i] + 1 >= tokenLists[i].size) return
                    indices[i]++
                }
            }
        }
    }

    var end = slotKeys.indices.maxOf { tokenLists[it][indices[it]].position - relOffsets[it] }
    while (true) {
        var minIdx = 0
        for (i in 1 until slotKeys.size) {
            val ni = tokenLists[i][indices[i]].position - relOffsets[i]
            val nMin = tokenLists[minIdx][indices[minIdx]].position - relOffsets[minIdx]
            if (ni < nMin || (ni == nMin && relOffsets[i] < relOffsets[minIdx])) {
                minIdx = i
            }
        }
        var nextMin = Int.MAX_VALUE
        for (i in slotKeys.indices) {
            if (i != minIdx) {
                val ni = tokenLists[i][indices[i]].position - relOffsets[i]
                if (ni < nextMin) nextMin = ni
            }
        }

        var bestLen = end - (tokenLists[minIdx][indices[minIdx]].position - relOffsets[minIdx])
        var bestSnapshot = Array(slotKeys.size) { tokenLists[it][indices[it]] }
        var exhausted = false

        while (true) {
            if (indices[minIdx] + 1 >= tokenLists[minIdx].size) {
                exhausted = true
                break
            }
            indices[minIdx]++
            if (hasRepeats && !advanceClassicRepeats(slotKeys, tokenLists, relOffsets, indices, minIdx)) {
                exhausted = true
                break
            }
            val newNorm = tokenLists[minIdx][indices[minIdx]].position - relOffsets[minIdx]
            if (hasRepeats) {
                for (i in slotKeys.indices) {
                    val ni = tokenLists[i][indices[i]].position - relOffsets[i]
                    if (ni > end) end = ni
                }
            } else if (newNorm > end) {
                end = newNorm
            }
            if (newNorm > nextMin) break
            val candLen = end - newNorm
            if (candLen < bestLen) {
                bestLen = candLen
                bestSnapshot = Array(slotKeys.size) { tokenLists[it][indices[it]] }
            }
        }

        if (bestLen <= slop) out.add(bestSnapshot.toList())
        if (exhausted) break
    }
}

private fun advanceClassicRepeats(
    terms: List<String>,
    tokenLists: List<List<Token>>,
    relOffsets: IntArray,
    indices: IntArray,
    movedIdx: Int,
): Boolean {
    var changed = true
    while (changed) {
        changed = false
        val movedPos = tokenLists[movedIdx][indices[movedIdx]].position
        for (i in terms.indices) {
            if (i == movedIdx || terms[i] != terms[movedIdx]) continue
            if (tokenLists[i][indices[i]].position == movedPos && relOffsets[i] != relOffsets[movedIdx]) {
                val advanceIdx = if (relOffsets[i] > relOffsets[movedIdx]) i else movedIdx
                if (indices[advanceIdx] + 1 >= tokenLists[advanceIdx].size) return false
                indices[advanceIdx]++
                changed = true
            }
        }
    }
    return true
}
