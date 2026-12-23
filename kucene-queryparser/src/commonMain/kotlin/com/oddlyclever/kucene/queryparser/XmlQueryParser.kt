package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MatchNoDocsQuery
import com.oddlyclever.kucene.MoreLikeThis
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PayloadDecoder
import com.oddlyclever.kucene.PayloadFunction
import com.oddlyclever.kucene.PayloadScoreQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.SpanFirstQuery
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanNotQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanPositionRangeQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.queryparser.xml.builders.BooleanQueryBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.BoostingTermBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.ConstantScoreQueryBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.DisjunctionMaxQueryBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.MatchAllDocsQueryBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.PointRangeQueryBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.RangeQueryBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.SpanFirstBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.SpanNearBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.SpanNotBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.SpanOrBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.SpanOrTermsBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.SpanPositionRangeBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.SpanTermBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.TermQueryBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.TermsQueryBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.UserInputQueryBuilder
import kotlin.math.ln

/** Thrown when XML query input cannot be parsed or violates XML schema expectations. */
public class XmlParserException(
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)

/**
 * Lightweight pure-KMP DOM element representing an XML query node, with attribute and child helpers
 * matching Lucene's `DOMUtils`.
 */
public class XmlElement(
    /** XML tag name of this element. */
    public val tagName: String,
    /** Attribute map of this element. */
    public val attributes: Map<String, String>,
    children: List<XmlElement>,
    /** Direct concatenated text and CDATA content of this element. */
    public val textContent: String,
    /** Enclosing parent element, or `null` for the document root. */
    public var parent: XmlElement? = null,
) {
    private val childList: MutableList<XmlElement> = children.toMutableList()

    /** Direct child elements in document order. */
    public val children: List<XmlElement> get() = childList

    /** Appends [child] as this element's last child, as a DOM `appendChild` does. */
    public fun appendChild(child: XmlElement): XmlElement {
        child.parent = this
        childList += child
        return child
    }
    /** Returns the raw attribute value for [name], or `null` if absent. */
    public fun getAttribute(name: String): String? = attributes[name]

    /** Returns the attribute value for [name], or [defaultValue] if absent or empty. */
    public fun getAttribute(name: String, defaultValue: String): String {
        val v = attributes[name]
        return if (v.isNullOrEmpty()) defaultValue else v
    }

    /** Returns the float attribute value for [name], or [defaultValue] if absent or empty. */
    public fun getAttribute(name: String, defaultValue: Float): Float {
        val v = attributes[name]
        if (v.isNullOrEmpty()) return defaultValue
        return v.toFloatOrNull() ?: throw XmlParserException("Invalid float attribute $name='$v' on <$tagName>")
    }

    /** Returns the integer attribute value for [name], or [defaultValue] if absent or empty. */
    public fun getAttribute(name: String, defaultValue: Int): Int {
        val v = attributes[name]
        if (v.isNullOrEmpty()) return defaultValue
        return v.toIntOrNull() ?: throw XmlParserException("Invalid int attribute $name='$v' on <$tagName>")
    }

    /** Returns the boolean attribute value for [name], or [defaultValue] if absent or empty. */
    public fun getAttribute(name: String, defaultValue: Boolean): Boolean {
        val v = attributes[name]
        if (v.isNullOrEmpty()) return defaultValue
        return when {
            v.equals("true", ignoreCase = true) -> true
            v.equals("false", ignoreCase = true) -> false
            else -> throw XmlParserException("Invalid boolean attribute $name='$v' on <$tagName>")
        }
    }

    /** Returns the non-empty value of attribute [name], throwing [XmlParserException] if missing. */
    public fun getAttributeOrFail(name: String): String {
        val v = attributes[name]
        if (v.isNullOrEmpty()) {
            throw XmlParserException("<$tagName> missing attribute '$name'")
        }
        return v
    }

    /**
     * Searches this element and then ancestor elements up the parent chain for a non-empty value of
     * [name], returning `null` if none defines it.
     */
    public fun getAttributeWithInheritance(name: String): String? {
        var cur: XmlElement? = this
        while (cur != null) {
            val v = cur.attributes[name]
            if (!v.isNullOrEmpty()) return v
            cur = cur.parent
        }
        return null
    }

    /** Like [getAttributeWithInheritance], throwing [XmlParserException] if no ancestor defines [name]. */
    public fun getAttributeWithInheritanceOrFail(name: String): String =
        getAttributeWithInheritance(name)
            ?: throw XmlParserException("<$tagName> missing required or inherited attribute '$name'")

    /** Returns trimmed non-blank [textContent], throwing [XmlParserException] if blank. */
    public fun getNonBlankTextOrFail(): String {
        if (textContent.isBlank()) {
            throw XmlParserException("<$tagName> requires non-blank text content")
        }
        return textContent.trim()
    }

    /** Returns the first child element, throwing [XmlParserException] if there are none. */
    public fun getFirstChildOrFail(): XmlElement =
        children.firstOrNull() ?: throw XmlParserException("<$tagName> requires at least one child element")

    /** Returns the first direct child element whose [tagName] matches, throwing [XmlParserException] if absent. */
    public fun getChildByTagOrFail(tagName: String): XmlElement =
        children.firstOrNull { it.tagName == tagName }
            ?: throw XmlParserException("<${this.tagName}> missing required child <$tagName>")
}

/** Builds a [Query] from an [XmlElement], matching Lucene's `QueryBuilder`. */
public fun interface XmlQueryBuilder {
    /** Parses [element] into a [Query]. */
    public fun getQuery(element: XmlElement): Query
}

/** Builds a [SpanQuery] from an [XmlElement], matching Lucene's `SpanQueryBuilder`. */
public interface XmlSpanQueryBuilder : XmlQueryBuilder {
    /** Parses [element] into a [SpanQuery]. */
    public fun getSpanQuery(element: XmlElement): SpanQuery

    override fun getQuery(element: XmlElement): Query {
        val sq = getSpanQuery(element)
        val boost = element.getAttribute("boost", 1.0f)
        return if (boost != 1.0f) BoostQuery(sq, boost) else sq
    }
}

/** Registry mapping XML tag names to [XmlQueryBuilder] instances. */
public class XmlQueryBuilderFactory : XmlQueryBuilder {
    private val builders = HashMap<String, XmlQueryBuilder>()

    /** Registers [builder] under XML element name [nodeName]. */
    public fun addBuilder(nodeName: String, builder: XmlQueryBuilder) {
        builders[nodeName] = builder
    }

    /** Returns the [XmlQueryBuilder] registered for [nodeName], or `null` if none. */
    public fun getQueryBuilder(nodeName: String): XmlQueryBuilder? = builders[nodeName]

    override fun getQuery(element: XmlElement): Query {
        val builder = builders[element.tagName]
            ?: throw XmlParserException("No QueryBuilder defined for XML tag <${element.tagName}>")
        return builder.getQuery(element)
    }
}

/** Registry mapping XML tag names to [XmlSpanQueryBuilder] instances. */
public class XmlSpanQueryBuilderFactory : XmlSpanQueryBuilder {
    private val builders = HashMap<String, XmlSpanQueryBuilder>()

    /** Registers [builder] under XML element name [nodeName]. */
    public fun addBuilder(nodeName: String, builder: XmlSpanQueryBuilder) {
        builders[nodeName] = builder
    }

    /** Returns the [XmlSpanQueryBuilder] registered for [nodeName], or `null` if none. */
    public fun getSpanQueryBuilder(nodeName: String): XmlSpanQueryBuilder? = builders[nodeName]

    override fun getSpanQuery(element: XmlElement): SpanQuery {
        val builder = builders[element.tagName]
            ?: throw XmlParserException("No SpanQueryBuilder defined for XML tag <${element.tagName}>")
        return builder.getSpanQuery(element)
    }
}

/**
 * Pure-KMP XML query parser supporting Apache Lucene 10.6.0's `CoreParser` XML schema in an
 * XXE-safe parser (rejecting `<!DOCTYPE` and `<!ENTITY` declarations).
 *
 * Registers builders for `TermQuery`, `TermsQuery`, `MatchAllDocsQuery`, `BooleanQuery`/`Clause`,
 * `PointRangeQuery`, `RangeQuery`, `DisjunctionMaxQuery`, `UserQuery`, `ConstantScoreQuery`,
 * `BoostingTermQuery`, `SpanTerm`, `SpanOr`, `SpanOrTerms`, `SpanNear`, `SpanFirst`,
 * `SpanPositionRange`, and `SpanNot`.
 */
public open class XmlCoreParser private constructor(
    protected val defaultField: String?,
    protected val analyzer: Analyzer,
    protected val userQueryParser: QueryParser?,
) : XmlSpanQueryBuilder {
    protected val queryFactory: XmlQueryBuilderFactory = XmlQueryBuilderFactory()
    protected val spanFactory: XmlSpanQueryBuilderFactory = XmlSpanQueryBuilderFactory()

    /** Creates an [XmlCoreParser] using [defaultField] and [analyzer] for `<UserQuery>` elements. */
    public constructor(
        defaultField: String?,
        analyzer: Analyzer = StandardAnalyzer,
    ) : this(defaultField, analyzer, null)

    /** Creates an [XmlCoreParser] delegating `<UserQuery>` elements to [parser]. */
    public constructor(
        analyzer: Analyzer,
        parser: QueryParser,
    ) : this(null, analyzer, parser)

    init {
        queryFactory.addBuilder("TermQuery", TermQueryBuilder())
        queryFactory.addBuilder("TermsQuery", TermsQueryBuilder(analyzer))
        queryFactory.addBuilder("MatchAllDocsQuery", MatchAllDocsQueryBuilder())
        queryFactory.addBuilder("BooleanQuery", BooleanQueryBuilder(queryFactory))
        queryFactory.addBuilder("PointRangeQuery", PointRangeQueryBuilder())
        queryFactory.addBuilder("RangeQuery", RangeQueryBuilder())
        queryFactory.addBuilder("DisjunctionMaxQuery", DisjunctionMaxQueryBuilder(queryFactory))
        queryFactory.addBuilder(
            "UserQuery",
            if (userQueryParser != null) UserInputQueryBuilder(userQueryParser)
            else UserInputQueryBuilder(defaultField, analyzer),
        )
        queryFactory.addBuilder("ConstantScoreQuery", ConstantScoreQueryBuilder(queryFactory))

        fun registerSpan(tag: String, builder: XmlSpanQueryBuilder) {
            spanFactory.addBuilder(tag, builder)
            queryFactory.addBuilder(tag, builder)
        }
        registerSpan("BoostingTermQuery", BoostingTermBuilder())
        registerSpan("SpanTerm", SpanTermBuilder())
        registerSpan("SpanOr", SpanOrBuilder(spanFactory))
        registerSpan("SpanOrTerms", SpanOrTermsBuilder(analyzer))
        registerSpan("SpanNear", SpanNearBuilder(spanFactory))
        registerSpan("SpanFirst", SpanFirstBuilder(spanFactory))
        registerSpan("SpanPositionRange", SpanPositionRangeBuilder(spanFactory))
        registerSpan("SpanNot", SpanNotBuilder(spanFactory))
    }

    /** Registers a custom [XmlQueryBuilder] for [nodeName]. */
    public fun addQueryBuilder(nodeName: String, builder: XmlQueryBuilder) {
        queryFactory.addBuilder(nodeName, builder)
    }

    /** Registers a custom [XmlSpanQueryBuilder] for [nodeName] in the span factory only, as Lucene's `addSpanBuilder`. */
    public fun addSpanBuilder(nodeName: String, builder: XmlSpanQueryBuilder) {
        spanFactory.addBuilder(nodeName, builder)
    }

    /**
     * Registers a custom [XmlSpanQueryBuilder] for [nodeName] in both the query and span factories, as Lucene's
     * `addSpanQueryBuilder`.
     */
    public fun addSpanQueryBuilder(nodeName: String, builder: XmlSpanQueryBuilder) {
        queryFactory.addBuilder(nodeName, builder)
        spanFactory.addBuilder(nodeName, builder)
    }

    /** Parses [xml] into a Kucene [Query], throwing [XmlParserException] on invalid XML or tags. */
    public fun parse(xml: String): Query = getQuery(parseXmlDocument(xml))

    override fun getQuery(element: XmlElement): Query = queryFactory.getQuery(element)

    override fun getSpanQuery(element: XmlElement): SpanQuery = spanFactory.getSpanQuery(element)
}

/**
 * XML query builder for `<LikeThisQuery>` elements using [MoreLikeThis], matching Apache Lucene's
 * `LikeThisQueryBuilder`.
 *
 * Supports optional `fieldNames` (comma-separated), `stopWords`, `maxQueryTerms` (default `20`),
 * `minTermFrequency` (default `1`), `minDocFreq`, `percentTermsToMatch` (default `30`%), and
 * `boost`.
 */
public class XmlLikeThisQueryBuilder(
    private val searcher: IndexSearcher,
    private val analyzer: Analyzer,
    private val defaultFieldNames: List<String> = listOf("contents"),
) : XmlQueryBuilder {
    override fun getQuery(element: XmlElement): Query {
        val rawFields = element.getAttribute("fieldNames")
        val fields = if (!rawFields.isNullOrBlank()) {
            rawFields.trim().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            defaultFieldNames
        }
        if (fields.isEmpty()) {
            throw XmlParserException("<LikeThisQuery> requires at least one field name")
        }

        val rawStopWords = element.getAttribute("stopWords")
        var stopWordsSet: Set<String>? = null
        if (rawStopWords != null) {
            val parsed = HashSet<String>()
            for (field in fields) {
                for (tok in analyzer.tokenize(field, rawStopWords)) {
                    parsed.add(tok.term)
                }
            }
            stopWordsSet = parsed
        }

        val mlt = MoreLikeThis(searcher, analyzer)
        mlt.fieldNames = fields
        mlt.maxQueryTerms = element.getAttribute("maxQueryTerms", DEFAULT_MAX_QUERY_TERMS)
        mlt.minTermFreq = element.getAttribute("minTermFrequency", DEFAULT_MIN_TERM_FREQUENCY)
        val minDocFreq = element.getAttribute("minDocFreq", -1)
        if (minDocFreq >= 0) {
            mlt.minDocFreq = minDocFreq
        }
        if (stopWordsSet != null) {
            mlt.stopWords = stopWordsSet
        }

        val percentTermsToMatch =
            element.getAttribute("percentTermsToMatch", DEFAULT_PERCENT_TERMS_TO_MATCH) / 100f
        val base = mlt.like(fields.first(), element.textContent)
        var query: Query = if (base is BooleanQuery) {
            BooleanQuery(
                clauses = base.clauses,
                minimumNumberShouldMatch = (base.clauses.size * percentTermsToMatch).toInt(),
            )
        } else {
            base
        }
        val boost = element.getAttribute("boost", 1.0f)
        if (boost != 1.0f) {
            query = BoostQuery(query, boost)
        }
        return query
    }

    public companion object {
        /** Default maximum number of query terms (`20`). */
        public const val DEFAULT_MAX_QUERY_TERMS: Int = 20

        /** Default minimum source term frequency (`1`). */
        public const val DEFAULT_MIN_TERM_FREQUENCY: Int = 1

        /** Default percentage of query terms required to match (`30`%). */
        public const val DEFAULT_PERCENT_TERMS_TO_MATCH: Float = 30f
    }
}

/**
 * Extended [XmlCoreParser] registering `<LikeThisQuery>` via [XmlLikeThisQueryBuilder] in
 * addition to all core XML query and span builders, matching Apache Lucene's
 * `CorePlusQueriesParser`.
 */
public open class XmlCorePlusQueriesParser : XmlCoreParser {
    /** Creates an [XmlCorePlusQueriesParser] using [searcher], [defaultField], and [analyzer]. */
    public constructor(
        searcher: IndexSearcher,
        defaultField: String?,
        analyzer: Analyzer = StandardAnalyzer,
        defaultLikeThisFields: List<String> = listOf("contents"),
    ) : super(defaultField, analyzer) {
        addQueryBuilder(
            "LikeThisQuery",
            XmlLikeThisQueryBuilder(searcher, analyzer, defaultLikeThisFields),
        )
    }

    /** Creates an [XmlCorePlusQueriesParser] delegating `<UserQuery>` elements to [parser]. */
    public constructor(
        searcher: IndexSearcher,
        analyzer: Analyzer,
        parser: QueryParser,
        defaultLikeThisFields: List<String> = listOf("contents"),
    ) : super(analyzer, parser) {
        addQueryBuilder(
            "LikeThisQuery",
            XmlLikeThisQueryBuilder(searcher, analyzer, defaultLikeThisFields),
        )
    }
}

/**
 * XML query builder for `<FuzzyLikeThisQuery>` elements expanding analyzed terms against the
 * index using bounded Damerau-Levenshtein fuzzy variants weighted by edit similarity and
 * classic IDF, matching Apache Lucene's `FuzzyLikeThisQueryBuilder` / `FuzzyLikeThisQuery`.
 *
 * Supports optional attributes `maxNumTerms` (default `50`), `ignoreTF` (default `false`), and
 * `boost` (default `1.0`), with child `<Field fieldName="..." minSimilarity="2" prefixLength="1">`
 * elements (`fieldName` inherits from enclosing ancestor attributes if omitted).
 */
public class XmlFuzzyLikeThisQueryBuilder(
    private val searcher: IndexSearcher,
    private val analyzer: Analyzer,
) : XmlQueryBuilder {
    private data class FuzzyCandidate(
        val field: String,
        val term: String,
        var score: Float,
        val sourceField: String,
        val sourceTerm: String,
    )

    override fun getQuery(element: XmlElement): Query {
        val maxNumTerms = element.getAttribute("maxNumTerms", DEFAULT_MAX_NUM_TERMS)
        val ignoreTF = element.getAttribute("ignoreTF", DEFAULT_IGNORE_TF)
        val boost = element.getAttribute("boost", 1.0f)

        val fieldElems = ArrayList<XmlElement>()
        fun collectFields(node: XmlElement) {
            for (child in node.children) {
                if (child.tagName == "Field") fieldElems.add(child)
                collectFields(child)
            }
        }
        collectFields(element)

        val globalBest = ArrayList<FuzzyCandidate>()
        val corpusNumDocs = searcher.reader.numDocs

        for (fieldElem in fieldElems) {
            val minSimilarity = fieldElem.getAttribute("minSimilarity", DEFAULT_MIN_SIMILARITY)
            val maxEdits = minSimilarity.toInt()
            if (maxEdits.toFloat() != minSimilarity || maxEdits < 0 || maxEdits > 2) {
                throw XmlParserException(
                    "minSimilarity must be integer value between 0 and 2, inclusive; got $minSimilarity",
                )
            }
            val prefixLength = fieldElem.getAttribute("prefixLength", DEFAULT_PREFIX_LENGTH)
            if (prefixLength < 0) {
                throw XmlParserException("prefixLength must be >= 0, got $prefixLength")
            }
            val fieldName = fieldElem.getAttributeWithInheritance("fieldName")
                ?: throw XmlParserException("<Field> missing required 'fieldName' attribute")
            val text = fieldElem.textContent
            if (text.isEmpty()) continue

            val termDocFreqs = LinkedHashMap<String, Int>()
            for (leaf in searcher.reader.leaves()) {
                val terms = leaf.reader.terms(fieldName) ?: continue
                val te = terms.iterator()
                while (true) {
                    val t = te.next() ?: break
                    termDocFreqs[t] = (termDocFreqs[t] ?: 0) + te.docFreq()
                }
            }
            if (termDocFreqs.isEmpty()) continue

            val processedTerms = HashSet<String>()
            for (tok in analyzer.tokenize(fieldName, text)) {
                val sourceTerm = tok.term
                if (!processedTerms.add(sourceTerm)) continue

                val sourceCps = toCodePoints(sourceTerm)
                val perTermVariants = ArrayList<FuzzyCandidate>()
                var totalVariantDocFreqs = 0
                val exactDf = termDocFreqs[sourceTerm] ?: 0

                for ((candTerm, candDf) in termDocFreqs) {
                    val candCps = toCodePoints(candTerm)
                    val ed = osaDistance(sourceCps, candCps, maxEdits, prefixLength)
                    if (ed >= 0) {
                        val minLen = minOf(sourceCps.size, candCps.size)
                        val sim = when {
                            ed == 0 -> 1.0f
                            minLen == 0 || ed >= minLen -> 0.0f
                            else -> 1.0f - ed.toFloat() / minLen.toFloat()
                        }
                        if (sim > 0.0f) {
                            totalVariantDocFreqs += candDf
                            perTermVariants.add(
                                FuzzyCandidate(
                                    field = fieldName,
                                    term = candTerm,
                                    score = sim,
                                    sourceField = fieldName,
                                    sourceTerm = sourceTerm,
                                ),
                            )
                        }
                    }
                }

                if (perTermVariants.isNotEmpty()) {
                    perTermVariants.sortWith { a, b ->
                        val cmp = b.score.compareTo(a.score)
                        if (cmp != 0) cmp else a.term.compareTo(b.term)
                    }
                    val capped = if (perTermVariants.size > MAX_VARIANTS_PER_TERM) {
                        perTermVariants.subList(0, MAX_VARIANTS_PER_TERM)
                    } else {
                        perTermVariants
                    }
                    val df = if (exactDf == 0) totalVariantDocFreqs / perTermVariants.size else exactDf
                    val idf = (ln((corpusNumDocs + 1).toDouble() / (df + 1).toDouble()) + 1.0).toFloat()
                    for (v in capped) {
                        v.score = (v.score * v.score) * idf
                        globalBest.add(v)
                    }
                }
            }
        }

        val selected = if (maxNumTerms <= 0) {
            emptyList()
        } else if (globalBest.size > maxNumTerms) {
            globalBest.sortWith { a, b ->
                val cmp = b.score.compareTo(a.score)
                if (cmp != 0) cmp else a.term.compareTo(b.term)
            }
            globalBest.subList(0, maxNumTerms)
        } else {
            globalBest
        }

        val grouped = LinkedHashMap<Pair<String, String>, MutableList<FuzzyCandidate>>()
        for (st in selected) {
            grouped.getOrPut(st.sourceField to st.sourceTerm) { ArrayList(1) }.add(st)
        }

        val outerClauses = ArrayList<BooleanClause>(grouped.size)
        for ((_, variants) in grouped) {
            if (variants.size == 1) {
                val st = variants[0]
                val base: Query = if (ignoreTF) ConstantScoreQuery(TermQuery(st.field, st.term)) else TermQuery(st.field, st.term)
                outerClauses.add(BooleanClause(BoostQuery(base, st.score), Occur.Should))
            } else {
                val innerClauses = ArrayList<BooleanClause>(variants.size)
                for (st in variants) {
                    val base: Query = if (ignoreTF) ConstantScoreQuery(TermQuery(st.field, st.term)) else TermQuery(st.field, st.term)
                    innerClauses.add(BooleanClause(BoostQuery(base, st.score), Occur.Should))
                }
                outerClauses.add(BooleanClause(BooleanQuery(innerClauses), Occur.Should))
            }
        }

        var query: Query = BooleanQuery(outerClauses)
        if (boost != 1.0f) {
            query = BoostQuery(query, boost)
        }
        return query
    }

    private fun toCodePoints(s: String): IntArray {
        val out = ArrayList<Int>(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
                val cp = 0x10000 + ((ch.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00)
                out.add(cp)
                i += 2
            } else {
                out.add(ch.code)
                i++
            }
        }
        return out.toIntArray()
    }

    private fun osaDistance(q: IntArray, c: IntArray, maxEdits: Int, prefixLen: Int): Int {
        if (prefixLen > q.size || prefixLen > c.size) return -1
        for (i in 0 until prefixLen) {
            if (q[i] != c[i]) return -1
        }
        val qLen = q.size - prefixLen
        val cLen = c.size - prefixLen
        if (kotlin.math.abs(qLen - cLen) > maxEdits) return -1
        if (qLen == 0) return cLen
        if (cLen == 0) return qLen

        val dp = Array(qLen + 1) { IntArray(cLen + 1) }
        for (i in 0..qLen) dp[i][0] = i
        for (j in 0..cLen) dp[0][j] = j
        for (i in 1..qLen) {
            val qcp = q[prefixLen + i - 1]
            for (j in 1..cLen) {
                val ccp = c[prefixLen + j - 1]
                val cost = if (qcp == ccp) 0 else 1
                var best = minOf(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && qcp == c[prefixLen + j - 2] && q[prefixLen + i - 2] == ccp) {
                    best = minOf(best, dp[i - 2][j - 2] + 1)
                }
                dp[i][j] = best
            }
        }
        val ed = dp[qLen][cLen]
        return if (ed <= maxEdits) ed else -1
    }

    public companion object {
        /** Default global maximum expanded term clauses (`50`). */
        public const val DEFAULT_MAX_NUM_TERMS: Int = 50

        /** Default maximum edit distance (`2.0f`). */
        public const val DEFAULT_MIN_SIMILARITY: Float = 2.0f

        /** Default required exact prefix length (`1`). */
        public const val DEFAULT_PREFIX_LENGTH: Int = 1

        /** Default flag controlling whether term frequency scoring is ignored (`false`). */
        public const val DEFAULT_IGNORE_TF: Boolean = false

        private const val MAX_VARIANTS_PER_TERM: Int = 50
    }
}

/**
 * Extended [XmlCorePlusQueriesParser] registering `<FuzzyLikeThisQuery>` via
 * [XmlFuzzyLikeThisQueryBuilder] alongside `<LikeThisQuery>` and all core XML query and span
 * builders, matching Apache Lucene's `CorePlusExtensionsParser`.
 */
public open class XmlCorePlusExtensionsParser : XmlCorePlusQueriesParser {
    /** Creates an [XmlCorePlusExtensionsParser] using [searcher], [defaultField], and [analyzer]. */
    public constructor(
        searcher: IndexSearcher,
        defaultField: String?,
        analyzer: Analyzer = StandardAnalyzer,
        defaultLikeThisFields: List<String> = listOf("contents"),
    ) : super(searcher, defaultField, analyzer, defaultLikeThisFields) {
        addQueryBuilder("FuzzyLikeThisQuery", XmlFuzzyLikeThisQueryBuilder(searcher, analyzer))
    }

    /** Creates an [XmlCorePlusExtensionsParser] delegating `<UserQuery>` elements to [parser]. */
    public constructor(
        searcher: IndexSearcher,
        analyzer: Analyzer,
        parser: QueryParser,
        defaultLikeThisFields: List<String> = listOf("contents"),
    ) : super(searcher, analyzer, parser, defaultLikeThisFields) {
        addQueryBuilder("FuzzyLikeThisQuery", XmlFuzzyLikeThisQueryBuilder(searcher, analyzer))
    }
}

/**
 * Minimal XXE-safe pure-KMP XML DOM parser used by [XmlCoreParser]. Rejects DOCTYPE and ENTITY
 * declarations, decodes standard and numeric character entities, and preserves parent links.
 */
internal fun parseXmlDocument(xml: String): XmlElement {
    val parser = MiniXmlParser(xml)
    return parser.parseDocument()
}

private class MiniXmlParser(private val input: String) {
    private val len = input.length
    private var pos = 0

    fun parseDocument(): XmlElement {
        if (len > 0 && input[0] == '\uFEFF') pos++
        skipMisc()
        if (pos >= len || input[pos] != '<') {
            throw XmlParserException("Expected root XML element")
        }
        val root = parseElement(parent = null)
        skipMisc()
        if (pos < len) {
            throw XmlParserException("Unexpected trailing XML content at index $pos")
        }
        return root
    }

    private fun skipMisc() {
        while (pos < len) {
            skipWs()
            if (pos >= len) break
            when {
                startsWith("<?") -> skipUntil("?>", "Unterminated XML processing instruction")
                startsWith("<!--") -> skipUntil("-->", "Unterminated XML comment")
                startsWith("<!DOCTYPE") || startsWith("<!ENTITY") ->
                    throw XmlParserException("DOCTYPE and ENTITY declarations are disallowed in XML queries")
                else -> break
            }
        }
    }

    private fun parseElement(parent: XmlElement?): XmlElement {
        expect('<')
        if (pos < len && (input[pos] == '!' || input[pos] == '?')) {
            throw XmlParserException("Unexpected XML directive at index $pos")
        }
        val tagName = readName()
        val attributes = LinkedHashMap<String, String>()
        while (pos < len) {
            val beforeWs = pos
            skipWs()
            if (startsWith("/>") || (pos < len && input[pos] == '>')) break
            if (pos == beforeWs && attributes.isNotEmpty()) {
                throw XmlParserException("Expected whitespace before attribute in <$tagName>")
            }
            val attrName = readName()
            skipWs()
            expect('=')
            skipWs()
            val attrVal = readAttrValue()
            attributes[attrName] = attrVal
        }

        if (startsWith("/>")) {
            pos += 2
            return XmlElement(tagName, attributes, emptyList(), "", parent)
        }
        expect('>')

        val children = ArrayList<XmlElement>()
        val textSb = StringBuilder()
        val elem = XmlElement(tagName, attributes, children, "", parent)

        while (pos < len) {
            if (startsWith("</")) {
                pos += 2
                val closeName = readName()
                skipWs()
                expect('>')
                if (closeName != tagName) {
                    throw XmlParserException("Mismatched closing tag </$closeName> for <$tagName>")
                }
                return XmlElement(tagName, attributes, children, textSb.toString(), parent).also { finalized ->
                    for (c in finalized.children) c.parent = finalized
                }
            } else if (startsWith("<!--")) {
                skipUntil("-->", "Unterminated XML comment")
            } else if (startsWith("<![CDATA[")) {
                pos += 9
                val closeIdx = input.indexOf("]]>", pos)
                if (closeIdx < 0) throw XmlParserException("Unterminated CDATA section")
                textSb.append(input.substring(pos, closeIdx))
                pos = closeIdx + 3
            } else if (startsWith("<!DOCTYPE") || startsWith("<!ENTITY")) {
                throw XmlParserException("DOCTYPE and ENTITY declarations are disallowed in XML queries")
            } else if (input[pos] == '<') {
                children.add(parseElement(elem))
            } else {
                textSb.append(readTextSegment())
            }
        }
        throw XmlParserException("Unclosed XML element <$tagName>")
    }

    private fun readName(): String {
        val start = pos
        while (pos < len && !isXmlWs(input[pos]) && input[pos] != '=' &&
            input[pos] != '>' && input[pos] != '/' && input[pos] != '<'
        ) {
            pos++
        }
        if (pos == start) throw XmlParserException("Expected XML identifier at index $pos")
        return input.substring(start, pos)
    }

    private fun readAttrValue(): String {
        if (pos >= len || (input[pos] != '"' && input[pos] != '\'')) {
            throw XmlParserException("Expected quoted XML attribute value at index $pos")
        }
        val quote = input[pos++]
        val sb = StringBuilder()
        while (pos < len && input[pos] != quote) {
            if (input[pos] == '&') {
                sb.append(readEntity())
            } else {
                sb.append(input[pos++])
            }
        }
        if (pos >= len) throw XmlParserException("Unterminated XML attribute value")
        pos++ // closing quote
        return sb.toString()
    }

    private fun readTextSegment(): String {
        val sb = StringBuilder()
        while (pos < len && input[pos] != '<') {
            if (input[pos] == '&') {
                sb.append(readEntity())
            } else {
                sb.append(input[pos++])
            }
        }
        return sb.toString()
    }

    private fun readEntity(): String {
        pos++ // '&'
        val semi = input.indexOf(';', pos)
        if (semi < 0) throw XmlParserException("Unterminated XML entity at index $pos")
        val ref = input.substring(pos, semi)
        pos = semi + 1
        return when {
            ref == "lt" -> "<"
            ref == "gt" -> ">"
            ref == "amp" -> "&"
            ref == "quot" -> "\""
            ref == "apos" -> "'"
            ref.startsWith("#x") || ref.startsWith("#X") -> {
                val cp = ref.substring(2).toIntOrNull(16)
                    ?: throw XmlParserException("Invalid hex XML entity '&#$ref;'")
                codePointToString(cp)
            }
            ref.startsWith("#") -> {
                val cp = ref.substring(1).toIntOrNull(10)
                    ?: throw XmlParserException("Invalid numeric XML entity '&$ref;'")
                codePointToString(cp)
            }
            else -> throw XmlParserException("Unknown XML entity '&$ref;'")
        }
    }

    private fun codePointToString(cp: Int): String {
        if (cp < 0 || cp > 0x10FFFF) throw XmlParserException("Invalid Unicode code point $cp")
        return if (cp <= 0xFFFF) {
            Char(cp).toString()
        } else {
            val offset = cp - 0x10000
            val hi = Char(0xD800 + (offset ushr 10))
            val lo = Char(0xDC00 + (offset and 0x3FF))
            "$hi$lo"
        }
    }

    private fun startsWith(prefix: String): Boolean = input.startsWith(prefix, pos)

    private fun skipUntil(delimiter: String, errorMsg: String) {
        pos += 2
        val idx = input.indexOf(delimiter, pos)
        if (idx < 0) throw XmlParserException(errorMsg)
        pos = idx + delimiter.length
    }

    private fun expect(ch: Char) {
        if (pos >= len || input[pos] != ch) {
            throw XmlParserException("Expected '$ch' at index $pos")
        }
        pos++
    }

    private fun skipWs() {
        while (pos < len && isXmlWs(input[pos])) pos++
    }

    private fun isXmlWs(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r'
}
