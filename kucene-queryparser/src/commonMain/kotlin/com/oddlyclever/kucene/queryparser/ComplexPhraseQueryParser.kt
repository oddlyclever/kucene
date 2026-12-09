package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.AutomatonQuery
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.SpanMultiTermQueryWrapper
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanNotQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.WildcardQuery

/**
 * [QueryParser] supporting complex query constructs inside quoted phrases — such as wildcards,
 * prefixes, fuzzy terms, character ranges, regular expressions, parenthesized boolean `OR`
 * alternatives, and negated `-term` clauses — rewritten into positional [SpanQuery] trees,
 * mirroring Apache Lucene's `ComplexPhraseQueryParser`.
 *
 * All clauses nested inside a single quoted phrase must target the same field; mixing fields inside
 * quotes (for example `body:"title:foo bar"`) throws [QueryParseException].
 *
 * @property inOrder Whether span clauses generated from complex phrases require terms to appear in
 *   query order (`true` by default).
 */
public open class ComplexPhraseQueryParser(
    defaultField: String,
    analyzer: Analyzer = StandardAnalyzer,
    defaultOperator: DefaultOperator = DefaultOperator.Or,
    fieldAnalyzers: Map<String, Analyzer> = emptyMap(),
    public var inOrder: Boolean = true,
) : QueryParser(defaultField, analyzer, defaultOperator, fieldAnalyzers) {

    override fun getPhraseQuery(field: String?, queryText: String, slop: Int): Query? {
        val target = requireNotNull(field) { "Field must not be null" }
        if (queryText.isBlank()) return null

        val innerParser = InnerPhraseParser(target)
        val parsed = innerParser.parseOrNull(queryText) ?: return null
        return translateContents(target, parsed, slop)
    }

    private fun translateContents(field: String, rawQuery: Query, slop: Int): Query {
        var contents = rawQuery
        var outerBoost = 1.0f
        while (contents is BoostQuery) {
            outerBoost *= contents.boost
            contents = contents.query
        }

        val translated: Query = when (contents) {
            is TermQuery,
            is PrefixQuery,
            is WildcardQuery,
            is FuzzyQuery,
            is TermRangeQuery,
            is RegexpQuery,
            is AutomatonQuery -> contents
            is PhraseQuery -> if (contents.slop == slop) contents else contents.copy(slop = slop)
            is MultiPhraseQuery -> if (contents.slop == slop) contents else contents.copy(slop = slop)
            is BooleanQuery -> translateBooleanPhrase(field, contents, slop)
            else -> throw QueryParseException(
                "Unsupported query type inside complex phrase for field \"$field\": ${contents::class.simpleName}",
            )
        }
        return if (outerBoost == 1.0f) translated else BoostQuery(translated, outerBoost)
    }

    private fun translateBooleanPhrase(phraseField: String, bq: BooleanQuery, slop: Int): Query {
        val clauses = bq.clauses
        val allSpanClauses = ArrayList<SpanQuery>(clauses.size)
        var numNegatives = 0

        for (clause in clauses) {
            if (clause.occur == Occur.MustNot) {
                numNegatives++
            }
            allSpanClauses.add(clauseQueryToSpan(phraseField, clause.query))
        }

        if (numNegatives == 0) {
            return if (allSpanClauses.size == 1) {
                allSpanClauses[0]
            } else {
                SpanNearQuery(allSpanClauses, slop = slop, inOrder = inOrder)
            }
        }

        val positiveClauses = ArrayList<SpanQuery>(clauses.size - numNegatives)
        for (i in clauses.indices) {
            if (clauses[i].occur != Occur.MustNot) {
                positiveClauses.add(allSpanClauses[i])
            }
        }
        if (positiveClauses.isEmpty()) {
            throw QueryParseException("Complex phrase for field \"$phraseField\" cannot contain only negated clauses")
        }

        val include = if (positiveClauses.size == 1) {
            positiveClauses[0]
        } else {
            SpanNearQuery(positiveClauses, slop = slop + numNegatives, inOrder = inOrder)
        }
        val exclude = SpanNearQuery(allSpanClauses, slop = slop, inOrder = inOrder)
        return SpanNotQuery(include = include, exclude = exclude)
    }

    private fun clauseQueryToSpan(phraseField: String, rawQuery: Query): SpanQuery {
        var q = rawQuery
        while (q is BoostQuery) {
            q = q.query
        }
        return when (q) {
            is TermQuery -> SpanTermQuery(q.field, q.term)
            is PrefixQuery,
            is WildcardQuery,
            is FuzzyQuery,
            is TermRangeQuery,
            is RegexpQuery,
            is AutomatonQuery -> SpanMultiTermQueryWrapper(q)
            is PhraseQuery -> {
                if (q.terms.size == 1) {
                    SpanTermQuery(q.field, q.terms[0])
                } else {
                    SpanNearQuery(
                        q.terms.map { SpanTermQuery(q.field, it) },
                        slop = q.slop,
                        inOrder = true,
                    )
                }
            }
            is MultiPhraseQuery -> {
                val slots = q.termArrays.map { arr ->
                    if (arr.size == 1) {
                        SpanTermQuery(q.field, arr[0])
                    } else {
                        SpanOrQuery(arr.map { SpanTermQuery(q.field, it) })
                    }
                }
                if (slots.size == 1) slots[0] else SpanNearQuery(slots, slop = q.slop, inOrder = true)
            }
            is BooleanQuery -> buildComplexSpanClause(phraseField, q)
            else -> throw QueryParseException(
                "Unsupported clause inside complex phrase for field \"$phraseField\": ${q::class.simpleName}",
            )
        }
    }

    private fun buildComplexSpanClause(phraseField: String, bq: BooleanQuery): SpanQuery {
        val ors = ArrayList<SpanQuery>()
        val nots = ArrayList<SpanQuery>()
        for (clause in bq.clauses) {
            val span = clauseQueryToSpan(phraseField, clause.query)
            if (clause.occur == Occur.MustNot) {
                nots.add(span)
            } else {
                ors.add(span)
            }
        }
        if (ors.isEmpty()) {
            throw QueryParseException("Complex phrase sub-clause for field \"$phraseField\" has no positive terms")
        }
        val include = if (ors.size == 1) ors[0] else SpanOrQuery(ors)
        if (nots.isEmpty()) return include
        val exclude = if (nots.size == 1) nots[0] else SpanOrQuery(nots)
        return SpanNotQuery(include = include, exclude = exclude)
    }

    private inner class InnerPhraseParser(
        private val phraseField: String,
    ) : QueryParser(phraseField, analyzer, defaultOperator, fieldAnalyzers) {

        fun parseOrNull(text: String): Query? = try {
            parse(text)
        } catch (e: QueryParseException) {
            if (e.message == "Query produced no searchable clauses") null else throw e
        }

        private fun checkSameField(clauseField: String?): String {
            val resolved = requireNotNull(clauseField) { "Field must not be null" }
            if (resolved != phraseField) {
                throw QueryParseException(
                    "Cannot have clause for field \"$resolved\" nested in phrase for field \"$phraseField\"",
                )
            }
            return resolved
        }

        override fun getFieldQuery(field: String?, queryText: String, quoted: Boolean): Query? {
            checkSameField(field)
            return super.getFieldQuery(field, queryText, quoted)
        }

        override fun getPhraseQuery(field: String?, queryText: String, slop: Int): Query? {
            checkSameField(field)
            val base = super.getFieldQuery(field, queryText, quoted = true) ?: return null
            return when (base) {
                is PhraseQuery -> if (base.slop == slop) base else base.copy(slop = slop)
                is MultiPhraseQuery -> if (base.slop == slop) base else base.copy(slop = slop)
                else -> base
            }
        }

        override fun getPrefixQuery(field: String?, termStr: String): Query? {
            checkSameField(field)
            return super.getPrefixQuery(field, termStr)
        }

        override fun getWildcardQuery(field: String?, termStr: String): Query? {
            checkSameField(field)
            return super.getWildcardQuery(field, termStr)
        }

        override fun getFuzzyQuery(field: String?, termStr: String, minSimilarity: Float): Query? {
            checkSameField(field)
            return super.getFuzzyQuery(field, termStr, minSimilarity)
        }

        override fun getRegexpQuery(field: String?, termStr: String): Query? {
            checkSameField(field)
            return super.getRegexpQuery(field, termStr)
        }

        override fun getRangeQuery(
            field: String?,
            part1: String?,
            part2: String?,
            startInclusive: Boolean,
            endInclusive: Boolean,
        ): Query? {
            checkSameField(field)
            return super.getRangeQuery(field, part1, part2, startInclusive, endInclusive)
        }
    }
}
