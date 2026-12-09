package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StandardAnalyzer

/**
 * Utility helpers for building multi-field queries with [StandardQueryParser] and escaping
 * flexible query parser syntax characters, matching Apache Lucene's flexible
 * `org.apache.lucene.queryparser.flexible.standard.QueryParserUtil`.
 */
public object QueryParserUtil {

    /**
     * Parses each query string in [queries] against its corresponding field in [fields] using
     * [StandardQueryParser] configured with [analyzer], combining the resulting sub-queries as
     * [Occur.Should] clauses in a [BooleanQuery].
     *
     * @throws IllegalArgumentException if `queries.size != fields.size`.
     */
    public fun parse(
        queries: List<String>,
        fields: List<String>,
        analyzer: Analyzer = StandardAnalyzer,
    ): Query {
        require(queries.size == fields.size) { "queries.size != fields.size" }
        val qp = StandardQueryParser(analyzer)
        val clauses = ArrayList<BooleanClause>(fields.size)
        for (i in fields.indices) {
            clauses.add(BooleanClause(qp.parse(queries[i], fields[i]), Occur.Should))
        }
        return BooleanQuery(clauses)
    }

    /**
     * Parses [query] against each field in [fields] using [StandardQueryParser] configured with
     * [analyzer] and applies the corresponding occur flag from [flags].
     *
     * @throws IllegalArgumentException if `fields.size != flags.size`.
     */
    public fun parse(
        query: String,
        fields: List<String>,
        flags: List<Occur>,
        analyzer: Analyzer = StandardAnalyzer,
    ): Query {
        require(fields.size == flags.size) { "fields.size != flags.size" }
        val qp = StandardQueryParser(analyzer)
        val clauses = ArrayList<BooleanClause>(fields.size)
        for (i in fields.indices) {
            clauses.add(BooleanClause(qp.parse(query, fields[i]), flags[i]))
        }
        return BooleanQuery(clauses)
    }

    /**
     * Parses each query string in [queries] against its corresponding field in [fields] with
     * the corresponding occur flag in [flags] using [StandardQueryParser] configured with
     * [analyzer].
     *
     * @throws IllegalArgumentException if `queries.size`, `fields.size`, and `flags.size` differ.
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
        val qp = StandardQueryParser(analyzer)
        val clauses = ArrayList<BooleanClause>(fields.size)
        for (i in fields.indices) {
            clauses.add(BooleanClause(qp.parse(queries[i], fields[i]), flags[i]))
        }
        return BooleanQuery(clauses)
    }

    /**
     * Returns [s] with all characters treated as flexible [StandardQueryParser] syntax tokens
     * escaped by a preceding `\`, matching Lucene's `QueryParserUtil.escape`.
     */
    public fun escape(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (c in s) {
            when (c) {
                '\\', '+', '-', '!', '(', ')', ':', '^', '[', ']', '"', '{', '}', '~', '*', '?', '|', '&', '/' -> {
                    sb.append('\\')
                }
            }
            sb.append(c)
        }
        return sb.toString()
    }
}
