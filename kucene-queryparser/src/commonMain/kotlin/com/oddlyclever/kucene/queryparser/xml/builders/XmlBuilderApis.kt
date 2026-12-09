package com.oddlyclever.kucene.queryparser.xml.builders

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MatchNoDocsQuery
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
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.queryparser.QueryParseException
import com.oddlyclever.kucene.queryparser.QueryParser
import com.oddlyclever.kucene.queryparser.XmlElement
import com.oddlyclever.kucene.queryparser.XmlFuzzyLikeThisQueryBuilder
import com.oddlyclever.kucene.queryparser.XmlLikeThisQueryBuilder
import com.oddlyclever.kucene.queryparser.XmlParserException
import com.oddlyclever.kucene.queryparser.XmlQueryBuilder
import com.oddlyclever.kucene.queryparser.XmlSpanQueryBuilder
import com.oddlyclever.kucene.queryparser.XmlSpanQueryBuilderFactory

/** Alias for [XmlSpanQueryBuilder] matching `org.apache.lucene.queryparser.xml.builders.SpanQueryBuilder`. */
public typealias SpanQueryBuilder = XmlSpanQueryBuilder

/** Alias for [XmlSpanQueryBuilderFactory] matching `org.apache.lucene.queryparser.xml.builders.SpanQueryBuilderFactory`. */
public typealias SpanQueryBuilderFactory = XmlSpanQueryBuilderFactory

/** Alias for [XmlLikeThisQueryBuilder] matching `org.apache.lucene.queryparser.xml.builders.LikeThisQueryBuilder`. */
public typealias LikeThisQueryBuilder = XmlLikeThisQueryBuilder

/** Alias for [XmlFuzzyLikeThisQueryBuilder] matching `org.apache.lucene.queryparser.xml.builders.FuzzyLikeThisQueryBuilder`. */
public typealias FuzzyLikeThisQueryBuilder = XmlFuzzyLikeThisQueryBuilder

/**
 * Abstract base for XML span query builders delegating [getQuery] to [getSpanQuery], matching
 * Apache Lucene's `org.apache.lucene.queryparser.xml.builders.SpanBuilderBase`.
 */
public abstract class SpanBuilderBase : XmlSpanQueryBuilder

/**
 * XML query builder for `<TermQuery>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.TermQueryBuilder`.
 */
public open class TermQueryBuilder : XmlQueryBuilder {
    override fun getQuery(element: XmlElement): Query {
        val field = element.getAttributeWithInheritanceOrFail("fieldName")
        val value = element.getNonBlankTextOrFail()
        val q: Query = TermQuery(field, value)
        val boost = element.getAttribute("boost", 1.0f)
        return if (boost != 1.0f) BoostQuery(q, boost) else q
    }
}

/**
 * XML query builder for `<TermsQuery>` elements analyzed via [analyzer], matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.TermsQueryBuilder`.
 */
public open class TermsQueryBuilder(
    private val analyzer: Analyzer,
) : XmlQueryBuilder {
    override fun getQuery(element: XmlElement): Query {
        val field = element.getAttributeWithInheritanceOrFail("fieldName")
        val text = element.getNonBlankTextOrFail()
        val minShould = element.getAttribute("minimumNumberShouldMatch", 0)
        val clauses = analyzer.tokenize(field, text).map {
            BooleanClause(TermQuery(field, it.term), Occur.Should)
        }
        val q: Query = BooleanQuery(clauses, minimumNumberShouldMatch = minShould)
        val boost = element.getAttribute("boost", 1.0f)
        return if (boost != 1.0f) BoostQuery(q, boost) else q
    }
}

/**
 * XML query builder for `<MatchAllDocsQuery>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.MatchAllDocsQueryBuilder`.
 */
public open class MatchAllDocsQueryBuilder : XmlQueryBuilder {
    override fun getQuery(element: XmlElement): Query = MatchAllDocsQuery
}

/**
 * XML query builder for `<BooleanQuery>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.BooleanQueryBuilder`.
 */
public open class BooleanQueryBuilder(
    private val factory: XmlQueryBuilder,
) : XmlQueryBuilder {
    override fun getQuery(element: XmlElement): Query {
        val minShould = element.getAttribute("minimumNumberShouldMatch", 0)
        val clauses = ArrayList<BooleanClause>()
        for (child in element.children) {
            if (child.tagName == "Clause") {
                val occur = parseOccur(child.getAttribute("occurs"))
                val inner = factory.getQuery(child.getFirstChildOrFail())
                clauses.add(BooleanClause(inner, occur))
            }
        }
        val q: Query = BooleanQuery(clauses, minimumNumberShouldMatch = minShould)
        val boost = element.getAttribute("boost", 1.0f)
        return if (boost != 1.0f) BoostQuery(q, boost) else q
    }

    private fun parseOccur(raw: String?): Occur = when {
        raw.isNullOrEmpty() || raw.equals("should", ignoreCase = true) -> Occur.Should
        raw.equals("must", ignoreCase = true) -> Occur.Must
        raw.equals("mustNot", ignoreCase = true) -> Occur.MustNot
        raw == "filter" -> Occur.Filter
        else -> throw XmlParserException("Invalid value for \"occurs\" attribute of clause: $raw")
    }
}

/**
 * XML query builder for `<PointRangeQuery>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.PointRangeQueryBuilder`.
 */
public open class PointRangeQueryBuilder : XmlQueryBuilder {
    override fun getQuery(element: XmlElement): Query {
        val field = element.getAttributeWithInheritanceOrFail("fieldName")
        val lowerStr = element.getAttribute("lowerTerm")
        val upperStr = element.getAttribute("upperTerm")
        val type = element.getAttribute("type", "int").lowercase()
        return try {
            when (type) {
                "int" -> {
                    val lo = lowerStr?.toInt() ?: Int.MIN_VALUE
                    val hi = upperStr?.toInt() ?: Int.MAX_VALUE
                    if (lo > hi) MatchNoDocsQuery else LongRangeQuery(field, lo.toLong(), hi.toLong())
                }
                "long" -> {
                    val lo = lowerStr?.toLong() ?: Long.MIN_VALUE
                    val hi = upperStr?.toLong() ?: Long.MAX_VALUE
                    if (lo > hi) MatchNoDocsQuery else LongRangeQuery(field, lo, hi)
                }
                "double" -> {
                    val lo = lowerStr?.toDouble() ?: Double.NEGATIVE_INFINITY
                    val hi = upperStr?.toDouble() ?: Double.POSITIVE_INFINITY
                    if (lo > hi) MatchNoDocsQuery else DoubleRangeQuery(field, lo, hi)
                }
                "float" -> {
                    val lo = lowerStr?.toFloat() ?: Float.NEGATIVE_INFINITY
                    val hi = upperStr?.toFloat() ?: Float.POSITIVE_INFINITY
                    if (lo > hi) MatchNoDocsQuery else DoubleRangeQuery(field, lo.toDouble(), hi.toDouble())
                }
                else -> throw XmlParserException("type attribute must be one of: [long, int, double, float]")
            }
        } catch (nfe: NumberFormatException) {
            throw XmlParserException("Could not parse lowerTerm or upperTerm into a number", nfe)
        }
    }
}

/**
 * XML query builder for `<RangeQuery>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.RangeQueryBuilder`.
 */
public open class RangeQueryBuilder : XmlQueryBuilder {
    override fun getQuery(element: XmlElement): Query {
        val field = element.getAttributeWithInheritanceOrFail("fieldName")
        val lowerTerm = element.getAttribute("lowerTerm") ?: ""
        val upperTerm = element.getAttribute("upperTerm") ?: ""
        val includeLower = element.getAttribute("includeLower", true)
        val includeUpper = element.getAttribute("includeUpper", true)
        return TermRangeQuery(field, lowerTerm, upperTerm, includeLower, includeUpper)
    }
}

/**
 * XML query builder for `<DisjunctionMaxQuery>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.DisjunctionMaxQueryBuilder`.
 */
public open class DisjunctionMaxQueryBuilder(
    private val factory: XmlQueryBuilder,
) : XmlQueryBuilder {
    override fun getQuery(element: XmlElement): Query {
        val tieBreaker = element.getAttribute("tieBreaker", 0.0f)
        val disjuncts = element.children.map { factory.getQuery(it) }
        val q: Query = DisjunctionMaxQuery(disjuncts, tieBreaker)
        val boost = element.getAttribute("boost", 1.0f)
        return if (boost != 1.0f) BoostQuery(q, boost) else q
    }
}

/**
 * XML query builder for `<UserQuery>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.UserInputQueryBuilder`.
 */
public open class UserInputQueryBuilder private constructor(
    private val existingParser: QueryParser?,
    private val defaultField: String?,
    private val analyzer: Analyzer,
) : XmlQueryBuilder {
    /** Builds user queries using a preconfigured [QueryParser] instance. */
    public constructor(parser: QueryParser) : this(parser, null, parser.analyzer)

    /** Builds user queries creating a fresh [QueryParser] with [defaultField] and [analyzer]. */
    public constructor(defaultField: String?, analyzer: Analyzer) : this(null, defaultField, analyzer)

    override fun getQuery(element: XmlElement): Query {
        val text = element.textContent.trim()
        val q = try {
            if (existingParser != null) {
                existingParser.parse(text)
            } else {
                val fieldName = element.getAttribute("fieldName") ?: defaultField
                    ?: throw XmlParserException("<UserQuery> requires 'fieldName' attribute or defaultField")
                QueryParser(fieldName, analyzer).parse(text)
            }
        } catch (e: QueryParseException) {
            throw XmlParserException(e.message ?: "Invalid UserQuery", e)
        }
        val boost = element.getAttribute("boost", 1.0f)
        return if (boost != 1.0f) BoostQuery(q, boost) else q
    }
}

/**
 * XML query builder for `<ConstantScoreQuery>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.ConstantScoreQueryBuilder`.
 */
public open class ConstantScoreQueryBuilder(
    private val factory: XmlQueryBuilder,
) : XmlQueryBuilder {
    override fun getQuery(element: XmlElement): Query {
        val inner = factory.getQuery(element.getFirstChildOrFail())
        val q: Query = ConstantScoreQuery(inner)
        val boost = element.getAttribute("boost", 1.0f)
        return if (boost != 1.0f) BoostQuery(q, boost) else q
    }
}

/**
 * XML span builder for `<SpanTerm>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.SpanTermBuilder`.
 */
public open class SpanTermBuilder : SpanBuilderBase() {
    override fun getSpanQuery(element: XmlElement): SpanQuery {
        val field = element.getAttributeWithInheritanceOrFail("fieldName")
        val value = element.getNonBlankTextOrFail()
        return SpanTermQuery(field, value)
    }
}

/**
 * XML span builder for `<SpanOr>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.SpanOrBuilder`.
 */
public open class SpanOrBuilder(
    private val factory: XmlSpanQueryBuilder,
) : SpanBuilderBase() {
    override fun getSpanQuery(element: XmlElement): SpanQuery {
        val clauses = element.children.map { factory.getSpanQuery(it) }
        if (clauses.isEmpty()) throw XmlParserException("<SpanOr> requires at least one child clause")
        return SpanOrQuery(clauses)
    }
}

/**
 * XML span builder for `<SpanOrTerms>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.SpanOrTermsBuilder`.
 */
public open class SpanOrTermsBuilder(
    private val analyzer: Analyzer,
) : SpanBuilderBase() {
    override fun getSpanQuery(element: XmlElement): SpanQuery {
        val field = element.getAttributeWithInheritanceOrFail("fieldName")
        val value = element.getNonBlankTextOrFail()
        val clauses = analyzer.tokenize(field, value).map { SpanTermQuery(field, it.term) }
        if (clauses.isEmpty()) throw XmlParserException("<SpanOrTerms> produced no tokens for '$value'")
        return SpanOrQuery(clauses)
    }
}

/**
 * XML span builder for `<SpanFirst>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.SpanFirstBuilder`.
 */
public open class SpanFirstBuilder(
    private val factory: XmlSpanQueryBuilder,
) : SpanBuilderBase() {
    override fun getSpanQuery(element: XmlElement): SpanQuery {
        val end = element.getAttribute("end", 1)
        val child = factory.getSpanQuery(element.getFirstChildOrFail())
        return SpanFirstQuery(child, end)
    }
}

/**
 * XML span builder for `<SpanNear>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.SpanNearBuilder`.
 */
public open class SpanNearBuilder(
    private val factory: XmlSpanQueryBuilder,
) : SpanBuilderBase() {
    override fun getSpanQuery(element: XmlElement): SpanQuery {
        val slop = element.getAttributeOrFail("slop").toIntOrNull()
            ?: throw XmlParserException("Invalid slop on <SpanNear>")
        val inOrder = element.getAttribute("inOrder", false)
        val clauses = element.children.map { factory.getSpanQuery(it) }
        if (clauses.isEmpty()) throw XmlParserException("<SpanNear> requires at least one child clause")
        return SpanNearQuery(clauses, slop, inOrder)
    }
}

/**
 * XML span builder for `<SpanNot>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.SpanNotBuilder`.
 */
public open class SpanNotBuilder(
    private val factory: XmlSpanQueryBuilder,
) : SpanBuilderBase() {
    override fun getSpanQuery(element: XmlElement): SpanQuery {
        val includeElem = element.getChildByTagOrFail("Include").getFirstChildOrFail()
        val excludeElem = element.getChildByTagOrFail("Exclude").getFirstChildOrFail()
        return SpanNotQuery(factory.getSpanQuery(includeElem), factory.getSpanQuery(excludeElem))
    }
}

/**
 * XML span builder for `<SpanPositionRange>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.SpanPositionRangeBuilder`.
 */
public open class SpanPositionRangeBuilder(
    private val factory: XmlSpanQueryBuilder,
) : SpanBuilderBase() {
    override fun getSpanQuery(element: XmlElement): SpanQuery {
        val start = element.getAttribute("start", 1)
        val end = element.getAttribute("end", 1)
        val child = factory.getSpanQuery(element.getFirstChildOrFail())
        return SpanPositionRangeQuery(child, start, end)
    }
}

/**
 * XML span builder for `<BoostingTermQuery>` elements, matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.builders.BoostingTermBuilder`.
 */
public open class BoostingTermBuilder : SpanBuilderBase() {
    override fun getSpanQuery(element: XmlElement): SpanQuery {
        val field = element.getAttributeWithInheritanceOrFail("fieldName")
        val value = element.getNonBlankTextOrFail()
        return PayloadScoreQuery(
            wrappedQuery = SpanTermQuery(field, value),
            function = PayloadFunction.Average,
            decoder = PayloadDecoder.FLOAT_DECODER,
        )
    }
}
