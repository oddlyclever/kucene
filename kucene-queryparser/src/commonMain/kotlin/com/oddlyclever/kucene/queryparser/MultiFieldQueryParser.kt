package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StandardAnalyzer

/**
 * Classic [QueryParser] subclass that expands unqualified clauses across multiple [fields],
 * optionally applying per-field [boosts], matching Apache Lucene's `MultiFieldQueryParser`.
 *
 * Unqualified queries like `term1 term2` expand to `(field1:term1 field2:term1) (field1:term2
 * field2:term2)`, or with [DefaultOperator.And] to `+(field1:term1 field2:term1) +(field1:term2
 * field2:term2)`.
 */
public open class MultiFieldQueryParser(
    private val fields: List<String>,
    analyzer: Analyzer = StandardAnalyzer,
    private val boosts: Map<String, Float>? = null,
    defaultOperator: DefaultOperator = DefaultOperator.Or,
    fieldAnalyzers: Map<String, Analyzer> = emptyMap(),
) : QueryParser(
    defaultField = null,
    analyzer = analyzer,
    defaultOperator = defaultOperator,
    fieldAnalyzers = fieldAnalyzers,
    allowNullField = true,
) {
    /** Creates a [MultiFieldQueryParser] from an [Array] of [fields]. */
    public constructor(
        fields: Array<String>,
        analyzer: Analyzer = StandardAnalyzer,
        boosts: Map<String, Float>? = null,
        defaultOperator: DefaultOperator = DefaultOperator.Or,
        fieldAnalyzers: Map<String, Analyzer> = emptyMap(),
    ) : this(fields.toList(), analyzer, boosts, defaultOperator, fieldAnalyzers)

    override fun getPhraseQuery(field: String?, queryText: String, slop: Int): Query? {
        if (field == null) {
            val clauses = mutableListOf<Query>()
            for (f in fields) {
                var q = super.getFieldQuery(f, queryText, quoted = true) ?: continue
                q = applyBoost(q, f)
                q = applySlop(q, slop)
                clauses.add(q)
            }
            return getMultiFieldQuery(clauses)
        }
        val q = super.getFieldQuery(field, queryText, quoted = true) ?: return null
        return applySlop(q, slop)
    }

    override fun getFieldQuery(field: String?, queryText: String, quoted: Boolean): Query? {
        if (field == null) {
            val clauses = mutableListOf<Query>()
            val fieldQueries = arrayOfNulls<Query>(fields.size)
            var maxTerms = 0
            for (i in fields.indices) {
                val q = super.getFieldQuery(fields[i], queryText, quoted)
                if (q != null) {
                    maxTerms = if (q is BooleanQuery) {
                        maxOf(maxTerms, q.clauses.size)
                    } else {
                        maxOf(1, maxTerms)
                    }
                    fieldQueries[i] = q
                }
            }
            for (termNum in 0 until maxTerms) {
                val termClauses = mutableListOf<Query>()
                for (i in fields.indices) {
                    val fq = fieldQueries[i] ?: continue
                    var q: Query? = when {
                        fq is BooleanQuery -> fq.clauses.getOrNull(termNum)?.query
                        termNum == 0 -> fq
                        else -> null
                    }
                    if (q != null) {
                        q = applyBoost(q, fields[i])
                        termClauses.add(q)
                    }
                }
                if (maxTerms > 1) {
                    if (termClauses.isNotEmpty()) {
                        clauses.add(BooleanQuery(termClauses.map { BooleanClause(it, Occur.Should) }))
                    }
                } else {
                    clauses.addAll(termClauses)
                }
            }
            return if (maxTerms > 1) getMultiTermPositionQuery(clauses) else getMultiFieldQuery(clauses)
        }
        return super.getFieldQuery(field, queryText, quoted)
    }

    /**
     * Combines per-position field-disjunction groups produced when a single unquoted token
     * analyzes into multiple terms, honoring [defaultOperator].
     */
    protected open fun getMultiTermPositionQuery(positionGroups: List<Query>): Query? {
        if (positionGroups.isEmpty()) return null
        if (positionGroups.size == 1) return positionGroups[0]
        val occur = if (defaultOperator == DefaultOperator.Or) Occur.Should else Occur.Must
        return BooleanQuery(positionGroups.map { BooleanClause(it, occur) })
    }

    override fun getFuzzyQuery(field: String?, termStr: String, minSimilarity: Float): Query? {
        if (field == null) {
            val clauses = fields.mapNotNull { getFuzzyQuery(it, termStr, minSimilarity) }
            return getMultiFieldQuery(clauses)
        }
        val q = super.getFuzzyQuery(field, termStr, minSimilarity) ?: return null
        return applyBoost(q, field)
    }

    override fun getPrefixQuery(field: String?, termStr: String): Query? {
        if (field == null) {
            val clauses = fields.mapNotNull { getPrefixQuery(it, termStr) }
            return getMultiFieldQuery(clauses)
        }
        val q = super.getPrefixQuery(field, termStr) ?: return null
        return applyBoost(q, field)
    }

    override fun getWildcardQuery(field: String?, termStr: String): Query? {
        if (field == null) {
            val clauses = fields.mapNotNull { getWildcardQuery(it, termStr) }
            return getMultiFieldQuery(clauses)
        }
        val q = super.getWildcardQuery(field, termStr) ?: return null
        return applyBoost(q, field)
    }

    override fun getRangeQuery(
        field: String?,
        part1: String?,
        part2: String?,
        startInclusive: Boolean,
        endInclusive: Boolean,
    ): Query? {
        if (field == null) {
            val clauses = fields.mapNotNull {
                getRangeQuery(it, part1, part2, startInclusive, endInclusive)
            }
            return getMultiFieldQuery(clauses)
        }
        val q = super.getRangeQuery(field, part1, part2, startInclusive, endInclusive) ?: return null
        return applyBoost(q, field)
    }

    override fun getRegexpQuery(field: String?, termStr: String): Query? {
        if (field == null) {
            val clauses = fields.mapNotNull { getRegexpQuery(it, termStr) }
            return getMultiFieldQuery(clauses)
        }
        val q = super.getRegexpQuery(field, termStr) ?: return null
        return applyBoost(q, field)
    }

    /** Combines non-empty field-specific subqueries into a `Should` [BooleanQuery], or `null` if empty. */
    protected open fun getMultiFieldQuery(queries: List<Query>): Query? {
        if (queries.isEmpty()) return null
        return BooleanQuery(queries.map { BooleanClause(it, Occur.Should) })
    }

    private fun applyBoost(q: Query, field: String): Query {
        val boost = boosts?.get(field) ?: return q
        return BoostQuery(q, boost)
    }

    private fun applySlop(q: Query, slop: Int): Query = when (q) {
        is PhraseQuery -> if (q.slop == slop) q else q.copy(slop = slop)
        is MultiPhraseQuery -> if (q.slop == slop) q else q.copy(slop = slop)
        is BoostQuery -> BoostQuery(applySlop(q.query, slop), q.boost)
        else -> q
    }

    public companion object {
        /**
         * Parses parallel per-field [queries] and [fields] lists, combining them with [Occur.Should].
         */
        public fun parse(
            queries: List<String>,
            fields: List<String>,
            analyzer: Analyzer = StandardAnalyzer,
        ): Query {
            require(queries.size == fields.size) { "queries.size != fields.size" }
            val clauses = mutableListOf<BooleanClause>()
            for (i in fields.indices) {
                val q = QueryParser(fields[i], analyzer).parse(queries[i])
                if (q !is BooleanQuery || q.clauses.isNotEmpty()) {
                    clauses.add(BooleanClause(q, Occur.Should))
                }
            }
            return BooleanQuery(clauses)
        }

        /**
         * Parses [query] across all [fields] using per-field [flags] (`Occur`).
         */
        public fun parse(
            query: String,
            fields: List<String>,
            flags: List<Occur>,
            analyzer: Analyzer = StandardAnalyzer,
        ): Query {
            require(fields.size == flags.size) { "fields.size != flags.size" }
            val clauses = mutableListOf<BooleanClause>()
            for (i in fields.indices) {
                val q = QueryParser(fields[i], analyzer).parse(query)
                if (q !is BooleanQuery || q.clauses.isNotEmpty()) {
                    clauses.add(BooleanClause(q, flags[i]))
                }
            }
            return BooleanQuery(clauses)
        }

        /**
         * Parses parallel [queries], [fields], and [flags] lists into a combined [BooleanQuery].
         */
        public fun parse(
            queries: List<String>,
            fields: List<String>,
            flags: List<Occur>,
            analyzer: Analyzer = StandardAnalyzer,
        ): Query {
            require(queries.size == fields.size && queries.size == flags.size) {
                "queries, fields, and flags lists have different lengths"
            }
            val clauses = mutableListOf<BooleanClause>()
            for (i in fields.indices) {
                val q = QueryParser(fields[i], analyzer).parse(queries[i])
                if (q !is BooleanQuery || q.clauses.isNotEmpty()) {
                    clauses.add(BooleanClause(q, flags[i]))
                }
            }
            return BooleanQuery(clauses)
        }
    }
}
