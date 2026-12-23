package com.oddlyclever.kucene.queryparser.surround.query

import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.queryparser.SrndQuery
import com.oddlyclever.kucene.queryparser.SurroundAndQuery
import com.oddlyclever.kucene.queryparser.SurroundDistanceQuery
import com.oddlyclever.kucene.queryparser.SurroundFieldsQuery
import com.oddlyclever.kucene.queryparser.SurroundNotQuery
import com.oddlyclever.kucene.queryparser.SurroundOrQuery
import com.oddlyclever.kucene.queryparser.SurroundPrefixQuery
import com.oddlyclever.kucene.queryparser.SurroundSimpleTerm
import com.oddlyclever.kucene.queryparser.SurroundTermQuery
import com.oddlyclever.kucene.queryparser.SurroundTruncQuery

/** Alias for [SurroundSimpleTerm] matching `org.apache.lucene.queryparser.surround.query.SimpleTerm`. */
public typealias SimpleTerm = SurroundSimpleTerm

/** Alias for [SurroundTermQuery] matching `org.apache.lucene.queryparser.surround.query.SrndTermQuery`. */
public typealias SrndTermQuery = SurroundTermQuery

/** Alias for [SurroundPrefixQuery] matching `org.apache.lucene.queryparser.surround.query.SrndPrefixQuery`. */
public typealias SrndPrefixQuery = SurroundPrefixQuery

/** Alias for [SurroundTruncQuery] matching `org.apache.lucene.queryparser.surround.query.SrndTruncQuery`. */
public typealias SrndTruncQuery = SurroundTruncQuery

/** Alias for [SurroundOrQuery] matching `org.apache.lucene.queryparser.surround.query.OrQuery`. */
public typealias OrQuery = SurroundOrQuery

/** Alias for [SurroundAndQuery] matching `org.apache.lucene.queryparser.surround.query.AndQuery`. */
public typealias AndQuery = SurroundAndQuery

/** Alias for [SurroundNotQuery] matching `org.apache.lucene.queryparser.surround.query.NotQuery`. */
public typealias NotQuery = SurroundNotQuery

/** Alias for [SurroundDistanceQuery] matching `org.apache.lucene.queryparser.surround.query.DistanceQuery`. */
public typealias DistanceQuery = SurroundDistanceQuery

/** Alias for [SurroundFieldsQuery] matching `org.apache.lucene.queryparser.surround.query.FieldsQuery`. */
public typealias FieldsQuery = SurroundFieldsQuery

/**
 * Thrown when Surround query expansion exceeds [maxBasicQueries], matching Apache Lucene's
 * `org.apache.lucene.queryparser.surround.query.TooManyBasicQueries`.
 */
public class TooManyBasicQueries(
    public val maxBasicQueries: Int,
) : IllegalStateException("Exceeded maximum of $maxBasicQueries basic queries.")

/**
 * Enforces an upper bound on the number of [TermQuery] and [SpanTermQuery] instances constructed
 * during Surround expansion, matching Apache Lucene's `BasicQueryFactory`.
 */
public class BasicQueryFactory(
    private val maxBasicQueries: Int = DEFAULT_MAX_BASIC_QUERIES,
) {
    private var queriesMade: Int = 0

    /** Returns the number of basic queries created so far. */
    public fun getNrQueriesMade(): Int = queriesMade

    /** Returns the configured maximum number of basic queries allowed. */
    public fun getMaxBasicQueries(): Int = maxBasicQueries

    /** Checks the query budget and increments the counter, throwing [TooManyBasicQueries] if full. */
    public fun checkMax() {
        if (queriesMade >= maxBasicQueries) {
            throw TooManyBasicQueries(maxBasicQueries)
        }
        queriesMade++
    }

    /** Creates a [TermQuery] for `(field, text)` after checking [checkMax]. */
    public fun newTermQuery(field: String, text: String): TermQuery {
        checkMax()
        return TermQuery(field, text)
    }

    /** Creates a [TermQuery] for [term] after checking [checkMax], matching Lucene's `BasicQueryFactory.newTermQuery(Term)`. */
    public fun newTermQuery(term: com.oddlyclever.kucene.QueryTerm): TermQuery =
        newTermQuery(term.field, term.text)

    /** Creates a [SpanTermQuery] for `(field, text)` after checking [checkMax]. */
    public fun newSpanTermQuery(field: String, text: String): SpanTermQuery {
        checkMax()
        return SpanTermQuery(field, text)
    }

    /** Creates a [SpanTermQuery] for [term] after checking [checkMax], matching Lucene's `BasicQueryFactory.newSpanTermQuery(Term)`. */
    public fun newSpanTermQuery(term: com.oddlyclever.kucene.QueryTerm): SpanTermQuery =
        newSpanTermQuery(term.field, term.text)

    override fun hashCode(): Int = this::class.hashCode() xor maxBasicQueries.hashCode()

    override fun equals(other: Any?): Boolean =
        other is BasicQueryFactory && (other === this || maxBasicQueries == other.maxBasicQueries)

    override fun toString(): String = "BasicQueryFactory(maxBasicQueries=$maxBasicQueries, queriesMade=$queriesMade)"

    public companion object {
        /** Default basic query limit (`1024`). */
        public const val DEFAULT_MAX_BASIC_QUERIES: Int = 1024
    }
}

/**
 * Base class for composite Surround AST nodes combining child [SrndQuery] clauses, matching Apache
 * Lucene's `org.apache.lucene.queryparser.surround.query.ComposedQuery`.
 */
public abstract class ComposedQuery(
    protected var queries: List<SrndQuery>,
    private val operatorInfix: Boolean,
    protected var opName: String,
) : SrndQuery() {
    /** Updates the child query list after rewriting. */
    protected fun recompose(queries: List<SrndQuery>) {
        this.queries = queries
    }

    /** Returns the Surround operator token name (such as `"OR"`, `"AND"`, `"NOT"`, `"W"`). */
    public fun getOperatorName(): String = opName

    /** Returns an iterator over child [SrndQuery] clauses. */
    public fun getSubQueriesIterator(): Iterator<SrndQuery> = queries.iterator()

    /** Returns the child clause count. */
    public fun getNrSubQueries(): Int = queries.size

    /** Returns child clause at index [qn]. */
    public fun getSubQuery(qn: Int): SrndQuery = queries[qn]

    /** Returns `true` if operator prints in infix form (`(a OP b)`). */
    public fun isOperatorInfix(): Boolean = operatorInfix

    /** Each sub-query's query for [fieldName], like Lucene's `ComposedQuery.makeLuceneSubQueriesField`. */
    public fun makeLuceneSubQueriesField(fieldName: String?, qf: BasicQueryFactory): List<Query> =
        queries.map { it.makeLuceneQueryField(fieldName, qf) }

    override fun toString(): String = buildString {
        if (isOperatorInfix()) infixToString(this) else prefixToString(this)
    }

    protected open fun getPrefixSeparator(): String = ", "
    protected open fun getBracketOpen(): String = "("
    protected open fun getBracketClose(): String = ")"

    protected open fun infixToString(r: StringBuilder) {
        if (queries.isEmpty()) return
        r.append(getBracketOpen())
        queries.forEachIndexed { idx, q ->
            if (idx > 0) r.append(' ').append(opName).append(' ')
            r.append(q.toString())
        }
        r.append(getBracketClose())
    }

    protected open fun prefixToString(r: StringBuilder) {
        if (queries.isEmpty()) return
        r.append(opName).append(getBracketOpen())
        queries.forEachIndexed { idx, q ->
            if (idx > 0) r.append(getPrefixSeparator())
            r.append(q.toString())
        }
        r.append(getBracketClose())
    }
}

/**
 * Contract for Surround clauses that can act as operands to a distance operator (`W`/`N`), matching
 * Apache Lucene's `org.apache.lucene.queryparser.surround.query.DistanceSubQuery`.
 */
public interface DistanceSubQuery {
    /** Returns a reason message if this node cannot appear inside a distance query, or `null` if valid. */
    public fun distanceSubQueryNotAllowed(): String?

    /** Adds expanded span clauses to [sncf]. */
    public fun addSpanQueries(sncf: SpanNearClauseFactory)
}

/**
 * Collector assembling [SpanQuery] clauses for a single distance subquery operand, matching Apache
 * Lucene's `org.apache.lucene.queryparser.surround.query.SpanNearClauseFactory`.
 */
public class SpanNearClauseFactory(
    private val fieldName: String,
    private val qf: BasicQueryFactory = BasicQueryFactory(),
) {
    private var reader: com.oddlyclever.kucene.store.index.IndexReader? = null

    /** A factory over [reader], like Lucene's `SpanNearClauseFactory(IndexReader, String, BasicQueryFactory)`. */
    public constructor(reader: com.oddlyclever.kucene.store.index.IndexReader, fieldName: String, qf: BasicQueryFactory) : this(fieldName, qf) {
        this.reader = reader
    }

    /** The reader terms are expanded against, like Lucene's `getIndexReader`; `null` when built without one. */
    public fun getIndexReader(): com.oddlyclever.kucene.store.index.IndexReader? = reader

    private val weightBySpanQuery = LinkedHashMap<SpanQuery, Float>()

    /** Returns the target field name. */
    public fun getFieldName(): String = fieldName

    /** Returns the backing [BasicQueryFactory]. */
    public fun getBasicQueryFactory(): BasicQueryFactory = qf

    /** Returns the number of accumulated distinct span clauses. */
    public fun size(): Int = weightBySpanQuery.size

    /** Clears all accumulated span clauses. */
    public fun clear() {
        weightBySpanQuery.clear()
    }

    /** Records a [SpanTermQuery] for [termText] with [weight]. */
    public fun addTermWeighted(termText: String, weight: Float) {
        addSpanQueryWeighted(qf.newSpanTermQuery(fieldName, termText), weight)
    }

    /** Records an arbitrary [SpanQuery] (non-span queries are ignored) with weight `1.0f`. */
    public fun addSpanQuery(q: Query) {
        if (q is SpanQuery) {
            addSpanQueryWeighted(q, 1.0f)
        }
    }

    protected fun addSpanQueryWeighted(sq: SpanQuery, weight: Float) {
        val existing = weightBySpanQuery[sq]
        weightBySpanQuery[sq] = if (existing != null) existing + weight else weight
    }

    /** Builds the final [SpanQuery] disjunction over all accumulated clauses. */
    public fun makeSpanClause(): SpanQuery {
        val clauses = weightBySpanQuery.keys.toList()
        return when (clauses.size) {
            0 -> SpanOrQuery(emptyList())
            1 -> clauses[0]
            else -> SpanOrQuery(clauses)
        }
    }
}
