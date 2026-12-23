package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.SpanMultiTermQueryWrapper
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchNoDocsQuery
import com.oddlyclever.kucene.QueryTerm
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.ScoreMode
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.Weight
import com.oddlyclever.kucene.queryparser.surround.query.BasicQueryFactory
import com.oddlyclever.kucene.queryparser.surround.query.SpanNearClauseFactory
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.WildcardQuery

/**
 * Base AST node produced by [SurroundQueryParser], matching Apache Lucene's `SrndQuery`.
 *
 * Every node carries an optional multiplicative [weight] applied as a [BoostQuery] when converted
 * to a Kucene [Query] via [makeQuery].
 */
public abstract class SrndQuery(
    public var weight: Float = 1.0f,
    public var isWeighted: Boolean = false,
) {
    /** Updates [weight] and marks this node as explicitly weighted. */
    public fun applyWeight(w: Float) {
        weight = w
        isWeighted = true
    }

    /** Converts this AST node into a [Query] over [fieldName], wrapping with [BoostQuery] if [isWeighted]. */
    public fun makeQuery(fieldName: String): Query {
        val q = makeQueryNoBoost(fieldName)
        return if (isWeighted) BoostQuery(q, weight) else q
    }

    /** Converts this AST node into an unboosted [Query] over [fieldName]. */
    public abstract fun makeQueryNoBoost(fieldName: String): Query


    /** The weight as Java's `Float.toString` writes it, like Lucene's `SrndQuery.getWeightString`. */
    public fun getWeightString(): String = javaFloatString(weight)

    /** The weight operator `^`, like Lucene's `SrndQuery.getWeightOperator`. */
    public open fun getWeightOperator(): String = "^"

    /** Whether this query may sit under a field prefix, like Lucene's `SrndQuery.isFieldsSubQueryAcceptable`. */
    public open fun isFieldsSubQueryAcceptable(): Boolean = true

    /**
     * The query Lucene's surround parser builds for [fieldName], boosted when weighted, like Lucene's
     * `SrndQuery.makeLuceneQueryField`: terms are expanded against the index when searched, each through [qf],
     * which limits how many basic queries one search may create.
     */
    public fun makeLuceneQueryField(fieldName: String?, qf: BasicQueryFactory): Query {
        val q = makeLuceneQueryFieldNoBoost(fieldName, qf)
        return if (isWeighted) BoostQuery(q, weight) else q
    }

    /** As [makeLuceneQueryField], without this node's own boost, like Lucene's `makeLuceneQueryFieldNoBoost`. */
    public abstract fun makeLuceneQueryFieldNoBoost(fieldName: String?, qf: BasicQueryFactory): Query
}

/** [f] as Java's `Float.toString` writes it, for whole numbers too (`2.0`, not `2`). */
internal fun javaFloatString(f: Float): String {
    val s = f.toString()
    return if (s.any { it == '.' || it == 'E' || it == 'e' || it == 'N' || it == 'I' }) s else "$s.0"
}

/** Every distinct term of [fieldName] across [reader]'s segments, in byte order, as Lucene's `MultiTerms` merges them. */
internal fun mergedTerms(reader: IndexReader, fieldName: String): List<String> {
    val all = HashSet<String>()
    for (ctx in reader.leaves()) {
        val te = ctx.reader.terms(fieldName)?.iterator() ?: continue
        while (true) all.add(te.next() ?: break)
    }
    return all.sortedWith { a, b -> compareUtf8(a, b) }
}

private fun compareUtf8(a: String, b: String): Int {
    val x = a.encodeToByteArray()
    val y = b.encodeToByteArray()
    for (i in 0 until minOf(x.size, y.size)) {
        val c = (x[i].toInt() and 0xff) - (y[i].toInt() and 0xff)
        if (c != 0) return c
    }
    return x.size - y.size
}

/** Lucene's `RewriteQuery`: a query that becomes the surround expansion only once it sees the searcher's index. */
private abstract class SurroundRewriteQuery(
    protected val srndQuery: SrndQuery,
    protected val fieldName: String,
    protected val qf: BasicQueryFactory,
) : Query {
    abstract override fun rewrite(searcher: IndexSearcher): Query

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(searcher.rewrite(this), scoreMode, boost)

    override fun visit(visitor: QueryVisitor): Unit = visitor.visitLeaf(this)

    override fun equals(other: Any?): Boolean =
        other != null && other::class == this::class && other is SurroundRewriteQuery &&
            fieldName == other.fieldName && qf == other.qf && srndQuery == other.srndQuery

    override fun hashCode(): Int = this::class.hashCode() xor fieldName.hashCode() xor qf.hashCode() xor srndQuery.hashCode()

    override fun toString(): String = "${this::class.simpleName}($fieldName, $srndQuery, $qf)"
}

/** Lucene's `SimpleTermRewriteQuery`: the matching terms as term queries, OR-ed when more than one. */
private class SimpleTermRewriteQuery(term: SurroundSimpleTerm, fieldName: String, qf: BasicQueryFactory) :
    SurroundRewriteQuery(term, fieldName, qf) {
    override fun rewrite(searcher: IndexSearcher): Query {
        val subs = ArrayList<Query>()
        (srndQuery as SurroundSimpleTerm).visitMatchingTerms(searcher.reader, fieldName) { t -> subs.add(qf.newTermQuery(t.field, t.text)) }
        return when (subs.size) {
            0 -> MatchNoDocsQuery
            1 -> subs[0]
            else -> BooleanQuery(subs.map { BooleanClause(it, Occur.Should) })
        }
    }
}

/** Lucene's `DistanceRewriteQuery`: the span-near query over the expanded operands. */
private class DistanceRewriteQuery(q: SurroundDistanceQuery, fieldName: String, qf: BasicQueryFactory) :
    SurroundRewriteQuery(q, fieldName, qf) {
    override fun rewrite(searcher: IndexSearcher): Query =
        (srndQuery as SurroundDistanceQuery).getSpanNearQuery(searcher.reader, fieldName, qf)
}

internal sealed interface SurroundDistanceSubQuery {
    fun distanceSubQueryNotAllowed(): String?
    fun toSpanQueries(fieldName: String): List<SpanQuery>
}

/**
 * Leaf term node in a [SurroundQueryParser] AST (`SrndQuery`), matching Lucene's `SimpleTerm`.
 *
 * @property quoted whether the term was enclosed in double quotes in the query text.
 */
public sealed class SurroundSimpleTerm(
    public val quoted: Boolean,
) : SrndQuery(), SurroundDistanceSubQuery {
    override fun distanceSubQueryNotAllowed(): String? = null

    /** The quote character pair's text, like Lucene's `SimpleTerm.getQuote`. */
    public fun getQuote(): String = "\""

    /** Lucene's `SimpleTerm.getFieldOperator`, which returns `/`. */
    public open fun getFieldOperator(): String = "/"

    /** The term text without quotes, like Lucene's `SimpleTerm.toStringUnquoted`. */
    public abstract fun toStringUnquoted(): String

    /** Calls [mtv] for each term of [fieldName] in [reader] this term matches, like Lucene's `visitMatchingTerms`. */
    public abstract fun visitMatchingTerms(reader: IndexReader, fieldName: String, mtv: MatchingTermVisitor)

    /** Receives matching terms, like Lucene's `SimpleTerm.MatchingTermVisitor`. */
    public fun interface MatchingTermVisitor {
        /** [term] is in the index and matches. */
        public fun visitMatchingTerm(term: QueryTerm)
    }

    /** Adds a span term per matching term to [sncf], like Lucene's `SimpleTerm.addSpanQueries`. */
    public fun addSpanQueries(sncf: SpanNearClauseFactory) {
        val reader = checkNotNull(sncf.getIndexReader()) { "SpanNearClauseFactory has no IndexReader" }
        visitMatchingTerms(reader, sncf.getFieldName()) { t -> sncf.addTermWeighted(t.text, weight) }
    }

    override fun makeLuceneQueryFieldNoBoost(fieldName: String?, qf: BasicQueryFactory): Query =
        SimpleTermRewriteQuery(this, requireNotNull(fieldName) { "fieldName" }, qf)
}

/**
 * Exact single-term clause in a [SurroundQueryParser] AST, matching Lucene's `SrndTermQuery`.
 *
 * @property termText literal term text.
 */
public class SurroundTermQuery(
    public val termText: String,
    quoted: Boolean = false,
) : SurroundSimpleTerm(quoted) {
    override fun makeQueryNoBoost(fieldName: String): Query = TermQuery(fieldName, termText)

    override fun toSpanQueries(fieldName: String): List<SpanQuery> =
        listOf(SpanTermQuery(fieldName, termText))


    /** The term in [fieldName], like Lucene's `SrndTermQuery.getLuceneTerm`. */
    public fun getLuceneTerm(fieldName: String): QueryTerm = QueryTerm(fieldName, termText)

    override fun toStringUnquoted(): String = termText

    override fun visitMatchingTerms(reader: IndexReader, fieldName: String, mtv: MatchingTermVisitor) {
        if (reader.leaves().any { ctx -> ctx.reader.terms(fieldName)?.iterator()?.seekExact(termText) == true }) {
            mtv.visitMatchingTerm(getLuceneTerm(fieldName))
        }
    }

    override fun toString(): String = if (isWeighted) "$termText^$weight" else termText
}

/**
 * Prefix clause (e.g. `comp*`) in a [SurroundQueryParser] AST, matching Lucene's `SrndPrefixQuery`.
 *
 * @property prefix literal prefix before [suffixOperator].
 * @property suffixOperator trailing truncation marker (default `'*'`).
 */
public class SurroundPrefixQuery(
    public val prefix: String,
    quoted: Boolean = false,
    public val suffixOperator: Char = '*',
) : SurroundSimpleTerm(quoted) {
    override fun makeQueryNoBoost(fieldName: String): Query = PrefixQuery(fieldName, prefix)

    override fun toSpanQueries(fieldName: String): List<SpanQuery> =
        listOf(SpanMultiTermQueryWrapper(PrefixQuery(fieldName, prefix)))



    override fun toStringUnquoted(): String = prefix

    override fun visitMatchingTerms(reader: IndexReader, fieldName: String, mtv: MatchingTermVisitor) {
        for (t in mergedTerms(reader, fieldName)) if (t.startsWith(prefix)) mtv.visitMatchingTerm(QueryTerm(fieldName, t))
    }

    override fun toString(): String =
        (if (quoted) "\"$prefix\"$suffixOperator" else "$prefix$suffixOperator") +
            if (isWeighted) "^$weight" else ""
}

/**
 * Wildcard clause (`*` / `?`) in a [SurroundQueryParser] AST, matching Lucene's `SrndTruncQuery`.
 *
 * @property truncated raw wildcard pattern.
 */
public class SurroundTruncQuery(
    public val truncated: String,
) : SurroundSimpleTerm(quoted = false) {
    override fun makeQueryNoBoost(fieldName: String): Query = WildcardQuery(fieldName, truncated)

    override fun toSpanQueries(fieldName: String): List<SpanQuery> =
        listOf(SpanMultiTermQueryWrapper(WildcardQuery(fieldName, truncated)))


    override fun toStringUnquoted(): String = truncated

    override fun visitMatchingTerms(reader: IndexReader, fieldName: String, mtv: MatchingTermVisitor) {
        for (t in mergedTerms(reader, fieldName)) if (com.oddlyclever.kucene.matchesWildcardPattern(t, truncated)) mtv.visitMatchingTerm(QueryTerm(fieldName, t))
    }

    override fun toString(): String = if (isWeighted) "$truncated^$weight" else truncated
}

/**
 * Disjunction (`OR`) over [subQueries] in a [SurroundQueryParser] AST, matching Lucene's
 * `OrQuery`. Eligible as a child of [SurroundDistanceQuery] whenever all children are valid
 * distance subqueries.
 */
public class SurroundOrQuery(
    public val subQueries: List<SrndQuery>,
    public val isInfix: Boolean = true,
    public val operatorName: String = "OR",
) : SrndQuery(), SurroundDistanceSubQuery {
    init {
        require(subQueries.size >= 2) { "OrQuery requires at least two subqueries" }
    }

    override fun makeQueryNoBoost(fieldName: String): Query =
        BooleanQuery(subQueries.map { BooleanClause(it.makeQuery(fieldName), Occur.Should) })

    override fun distanceSubQueryNotAllowed(): String? {
        for (sq in subQueries) {
            if (sq is SurroundDistanceSubQuery) {
                sq.distanceSubQueryNotAllowed()?.let { return it }
            } else {
                return "subquery not allowed: $sq"
            }
        }
        return null
    }

    override fun makeLuceneQueryFieldNoBoost(fieldName: String?, qf: BasicQueryFactory): Query =
        BooleanQuery(subQueries.map { BooleanClause(it.makeLuceneQueryField(fieldName, qf), Occur.Should) })

    /** Adds each operand's span clauses to [sncf], like Lucene's `OrQuery.addSpanQueries`. */
    public fun addSpanQueries(sncf: SpanNearClauseFactory) {
        for (sq in subQueries) addSpanQueriesOf(sq, sncf)
    }

    override fun toSpanQueries(fieldName: String): List<SpanQuery> =
        subQueries.flatMap { (it as SurroundDistanceSubQuery).toSpanQueries(fieldName) }

    override fun toString(): String = subQueries.joinToString(" $operatorName ", "(", ")")
}

/**
 * Conjunction (`AND`) over [subQueries] in a [SurroundQueryParser] AST, matching Lucene's `AndQuery`.
 */
public class SurroundAndQuery(
    public val subQueries: List<SrndQuery>,
    public val isInfix: Boolean = true,
    public val operatorName: String = "AND",
) : SrndQuery() {
    init {
        require(subQueries.size >= 2) { "AndQuery requires at least two subqueries" }
    }

    override fun makeQueryNoBoost(fieldName: String): Query =
        BooleanQuery(subQueries.map { BooleanClause(it.makeQuery(fieldName), Occur.Must) })

    override fun makeLuceneQueryFieldNoBoost(fieldName: String?, qf: BasicQueryFactory): Query =
        BooleanQuery(subQueries.map { BooleanClause(it.makeLuceneQueryField(fieldName, qf), Occur.Must) })

    override fun toString(): String = subQueries.joinToString(" $operatorName ", "(", ")")
}

/**
 * Prohibited clause (`a NOT b`) in a [SurroundQueryParser] AST, matching Lucene's `NotQuery`.
 *
 * The first subquery in [subQueries] is required (`Occur.Must`) and all subsequent subqueries are
 * prohibited (`Occur.MustNot`).
 */
public class SurroundNotQuery(
    public val subQueries: List<SrndQuery>,
    public val operatorName: String = "NOT",
) : SrndQuery() {
    init {
        require(subQueries.size >= 2) { "NotQuery requires at least two subqueries" }
    }

    override fun makeQueryNoBoost(fieldName: String): Query {
        val clauses = ArrayList<BooleanClause>(subQueries.size)
        clauses.add(BooleanClause(subQueries[0].makeQuery(fieldName), Occur.Must))
        for (i in 1 until subQueries.size) {
            clauses.add(BooleanClause(subQueries[i].makeQuery(fieldName), Occur.MustNot))
        }
        return BooleanQuery(clauses)
    }

    override fun makeLuceneQueryFieldNoBoost(fieldName: String?, qf: BasicQueryFactory): Query {
        val subs = subQueries.map { it.makeLuceneQueryField(fieldName, qf) }
        return BooleanQuery(listOf(BooleanClause(subs[0], Occur.Must)) + subs.drop(1).map { BooleanClause(it, Occur.MustNot) })
    }

    override fun toString(): String = subQueries.joinToString(" $operatorName ", "(", ")")
}

/**
 * Proximity / span operator (`W` ordered or `N` unordered with distance `1..99`) over [subQueries],
 * matching Lucene's `DistanceQuery`.
 *
 * Translates into a [SpanNearQuery] with `slop = opDistance - 1` and `inOrder = ordered`.
 */
public class SurroundDistanceQuery(
    public val subQueries: List<SrndQuery>,
    public val isInfix: Boolean = true,
    public val opDistance: Int = 1,
    public val ordered: Boolean = true,
    public val operatorName: String = if (ordered) "W" else "N",
) : SrndQuery(), SurroundDistanceSubQuery {
    init {
        require(subQueries.size >= 2) { "DistanceQuery requires at least two subqueries" }
        require(opDistance >= 1) { "opDistance must be >= 1, got $opDistance" }
    }

    override fun distanceSubQueryNotAllowed(): String? {
        for (sq in subQueries) {
            if (sq is SurroundDistanceSubQuery) {
                sq.distanceSubQueryNotAllowed()?.let { return it }
            } else {
                return "Operator $operatorName does not allow subquery $sq"
            }
        }
        return null
    }

    override fun makeQueryNoBoost(fieldName: String): Query {
        val clauses = subQueries.map { sq ->
            val spans = (sq as SurroundDistanceSubQuery).toSpanQueries(fieldName)
            if (spans.size == 1) spans[0] else SpanOrQuery(spans)
        }
        return SpanNearQuery(clauses = clauses, slop = opDistance - 1, inOrder = ordered)
    }

    override fun toSpanQueries(fieldName: String): List<SpanQuery> =
        listOf(makeQueryNoBoost(fieldName) as SpanQuery)

    /** Whether the operands must appear in order, like Lucene's `DistanceQuery.subQueriesOrdered`. */
    public fun subQueriesOrdered(): Boolean = ordered

    /**
     * The span-near query over the operands' expansions in [reader], or [MatchNoDocsQuery] when an operand has no
     * matching term, like Lucene's `DistanceQuery.getSpanNearQuery`.
     */
    public fun getSpanNearQuery(reader: IndexReader, fieldName: String, qf: BasicQueryFactory): Query {
        val clauses = ArrayList<SpanQuery>(subQueries.size)
        val it = subQueries.iterator()
        while (it.hasNext()) {
            val sncf = SpanNearClauseFactory(reader, fieldName, qf)
            addSpanQueriesOf(it.next(), sncf)
            if (sncf.size() == 0) {
                // As Lucene: the distance operator needs every operand; the rest still run, for their errors.
                while (it.hasNext()) {
                    addSpanQueriesOf(it.next(), sncf)
                    sncf.clear()
                }
                return MatchNoDocsQuery
            }
            clauses.add(sncf.makeSpanClause())
        }
        return SpanNearQuery(clauses = clauses, slop = opDistance - 1, inOrder = ordered)
    }

    /** Adds this query's span-near query to [sncf], like Lucene's `DistanceQuery.addSpanQueries`. */
    public fun addSpanQueries(sncf: SpanNearClauseFactory) {
        sncf.addSpanQuery(getSpanNearQuery(checkNotNull(sncf.getIndexReader()) { "SpanNearClauseFactory has no IndexReader" }, sncf.getFieldName(), sncf.getBasicQueryFactory()))
    }

    override fun makeLuceneQueryFieldNoBoost(fieldName: String?, qf: BasicQueryFactory): Query =
        DistanceRewriteQuery(this, requireNotNull(fieldName) { "fieldName" }, qf)

    override fun toString(): String = subQueries.joinToString(" $operatorName ", "(", ")")
}

/**
 * Field-scoped wrapper (`f1:f2: subQuery`) in a [SurroundQueryParser] AST, matching Lucene's
 * `FieldsQuery`.
 */
public class SurroundFieldsQuery(
    public val subQuery: SrndQuery,
    public val fieldNames: List<String>,
    public val fieldOperator: Char = ':',
) : SrndQuery() {
    init {
        require(fieldNames.isNotEmpty()) { "FieldsQuery requires at least one field name" }
    }

    override fun makeQueryNoBoost(fieldName: String): Query =
        if (fieldNames.size == 1) {
            subQuery.makeQueryNoBoost(fieldNames[0])
        } else {
            BooleanQuery(
                fieldNames.map { f ->
                    BooleanClause(subQuery.makeQueryNoBoost(f), Occur.Should)
                },
            )
        }

    override fun toString(): String =
        fieldNames.joinToString("") { "$it$fieldOperator" } + subQuery.toString()

    override fun isFieldsSubQueryAcceptable(): Boolean = false



    /**
     * The query over this node's own fields, OR-ed when there are several, like Lucene's
     * `FieldsQuery.makeLuceneQueryNoBoost`.
     */
    public fun makeLuceneQueryNoBoost(qf: BasicQueryFactory): Query =
        if (fieldNames.size == 1) {
            subQuery.makeLuceneQueryFieldNoBoost(fieldNames[0], qf)
        } else {
            SurroundOrQuery(fieldNames.map { SurroundFieldsQuery(subQuery, listOf(it), fieldOperator) }, true, "OR").makeLuceneQueryField(null, qf)
        }

    override fun makeLuceneQueryFieldNoBoost(fieldName: String?, qf: BasicQueryFactory): Query = makeLuceneQueryNoBoost(qf)
}

/** Dispatches Lucene's `DistanceSubQuery.addSpanQueries` to the surround node types that implement it. */
private fun addSpanQueriesOf(q: SrndQuery, sncf: SpanNearClauseFactory) {
    when (q) {
        is SurroundSimpleTerm -> q.addSpanQueries(sncf)
        is SurroundOrQuery -> q.addSpanQueries(sncf)
        is SurroundDistanceQuery -> q.addSpanQueries(sncf)
        else -> throw IllegalArgumentException("Operator does not allow subquery $q")
    }
}

/**
 * Parser for Apache Lucene's Surround proximity query language, matching
 * `org.apache.lucene.queryparser.surround.parser.QueryParser`.
 *
 * Supports boolean operators (`AND`, `OR`, `NOT` case-insensitive), ordered (`W`, `2W`..`99W`) and
 * unordered (`N`, `2N`..`99N`) proximity operators in both infix (`a 2w b`) and prefix
 * (`2w(a, b, c)`) forms, field prefixes (`title:body: term`), prefix (`comp*`), wildcard
 * (`te?t*`), quoted literals, and `^weight` boosts.
 *
 * @property minimumPrefixLength minimum non-`*` characters required in trailing-`*` prefix terms (default 3).
 * @property minimumCharsInTrunc minimum non-wildcard characters required in `*`/`?` truncation terms (default 3).
 */
public open class SurroundQueryParser(
    public val minimumPrefixLength: Int = DEFAULT_MINIMUM_PREFIX_LENGTH,
    public val minimumCharsInTrunc: Int = DEFAULT_MINIMUM_CHARS_IN_TRUNC,
) {
    private sealed interface Tok {
        data class Word(val raw: String, val kind: WordKind) : Tok
        data class OpOr(val image: String) : Tok
        data class OpAnd(val image: String) : Tok
        data class OpNot(val image: String) : Tok
        data class OpW(val image: String) : Tok
        data class OpN(val image: String) : Tok
        data object LParen : Tok
        data object RParen : Tok
        data object Comma : Tok
        data object Colon : Tok
        data class Boost(val raw: String) : Tok
    }

    private enum class WordKind {
        TERM,
        QUOTED,
        SUFFIX_TERM,
        TRUNC_TERM,
        TRUNC_QUOTED,
    }

    /** Parses [queryText] into a [SrndQuery] AST, throwing [QueryParseException] on invalid syntax. */
    public fun parse(queryText: String): SrndQuery {
        val tokens = tokenize(queryText)
        if (tokens.isEmpty()) {
            throw QueryParseException("Cannot parse empty surround query")
        }
        val parser = Parser(tokens)
        val q = parser.parseFieldsQuery()
        if (!parser.isAtEnd()) {
            throw QueryParseException("Unexpected token '${parser.peek()}' in surround query")
        }
        return q
    }

    /** Parses [queryText] and lowers it to a Kucene [Query] targeting [defaultField]. */
    public fun parse(queryText: String, defaultField: String): Query =
        parse(queryText).makeQuery(defaultField)

    private fun tokenize(input: String): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        val n = input.length

        fun isWhitespace(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r'
        fun isTermChar(c: Char): Boolean =
            !isWhitespace(c) && c != ',' && c != '?' && c != '*' &&
                c != '(' && c != ')' && c != ':' && c != '^' && c != '"'

        while (i < n) {
            val c = input[i]
            if (isWhitespace(c)) {
                i++
                continue
            }
            when (c) {
                '(' -> {
                    out.add(Tok.LParen)
                    i++
                }
                ')' -> {
                    out.add(Tok.RParen)
                    i++
                }
                ',' -> {
                    out.add(Tok.Comma)
                    i++
                }
                ':' -> {
                    out.add(Tok.Colon)
                    i++
                }
                '^' -> {
                    i++
                    val start = i
                    while (i < n && input[i] in '0'..'9') i++
                    if (i < n && input[i] == '.') {
                        val dotPos = i
                        i++
                        val fracStart = i
                        while (i < n && input[i] in '0'..'9') i++
                        if (i == fracStart) {
                            throw QueryParseException("Invalid boost value at position $dotPos in '$input'")
                        }
                    }
                    if (i == start) {
                        throw QueryParseException("Expected boost number after '^' at position $i in '$input'")
                    }
                    out.add(Tok.Boost(input.substring(start, i)))
                }
                '"' -> {
                    val start = i
                    i++
                    var closed = false
                    var hasEscape = false
                    while (i < n) {
                        val qc = input[i]
                        if (qc == '\\') {
                            hasEscape = true
                            if (i + 1 >= n || (input[i + 1] != '\\' && input[i + 1] != '"')) {
                                throw QueryParseException("Invalid escape in quoted term at position $i")
                            }
                            i += 2
                        } else if (qc == '"') {
                            i++
                            closed = true
                            break
                        } else {
                            i++
                        }
                    }
                    if (!closed) {
                        throw QueryParseException("Unterminated quoted term at position $start")
                    }
                    val rawQuoted = input.substring(start, i)
                    if (i < n && input[i] == '*') {
                        if (hasEscape || rawQuoted.length <= 2) {
                            throw QueryParseException("Invalid truncated quoted term '$rawQuoted*'")
                        }
                        i++
                        out.add(Tok.Word(input.substring(start, i), WordKind.TRUNC_QUOTED))
                    } else {
                        if (rawQuoted.length <= 2) {
                            throw QueryParseException("Empty quoted term not allowed in surround query")
                        }
                        out.add(Tok.Word(rawQuoted, WordKind.QUOTED))
                    }
                }
                '*', '?' -> {
                    throw QueryParseException("Leading wildcard '$c' is not allowed at position $i in '$input'")
                }
                else -> {
                    val start = i
                    while (i < n && (isTermChar(input[i]) || input[i] == '*' || input[i] == '?')) {
                        i++
                    }
                    val raw = input.substring(start, i)
                    val tok = classifyWord(raw)
                    out.add(tok)
                }
            }
        }
        return out
    }

    private fun classifyWord(raw: String): Tok {
        if (raw.equals("OR", ignoreCase = true)) return Tok.OpOr(raw)
        if (raw.equals("AND", ignoreCase = true)) return Tok.OpAnd(raw)
        if (raw.equals("NOT", ignoreCase = true)) return Tok.OpNot(raw)
        if (isDistanceOp(raw, 'W')) return Tok.OpW(raw)
        if (isDistanceOp(raw, 'N')) return Tok.OpN(raw)

        val wildcardIdx = raw.indexOfAny(charArrayOf('*', '?'))
        if (wildcardIdx < 0) {
            return Tok.Word(raw, WordKind.TERM)
        }
        if (wildcardIdx == raw.length - 1 && raw[wildcardIdx] == '*') {
            return Tok.Word(raw, WordKind.SUFFIX_TERM)
        }
        return Tok.Word(raw, WordKind.TRUNC_TERM)
    }

    private fun isDistanceOp(raw: String, letter: Char): Boolean {
        if (raw.isEmpty()) return false
        val last = raw.last().uppercaseChar()
        if (last != letter) return false
        if (raw.length == 1) return true
        val numPart = raw.substring(0, raw.length - 1)
        return when (numPart.length) {
            1 -> numPart[0] in '2'..'9'
            2 -> numPart[0] in '1'..'9' && numPart[1] in '0'..'9'
            else -> false
        }
    }

    private inner class Parser(private val tokens: List<Tok>) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= tokens.size
        fun peek(offset: Int = 0): Tok? = tokens.getOrNull(pos + offset)
        fun advance(): Tok {
            if (isAtEnd()) throw QueryParseException("Unexpected end of surround query")
            return tokens[pos++]
        }

        fun parseFieldsQuery(): SrndQuery {
            val fields = optionalFields()
            val q = parseOrQuery()
            return if (fields == null) q else SurroundFieldsQuery(q, fields)
        }

        private fun optionalFields(): List<String>? {
            var fields: ArrayList<String>? = null
            while (true) {
                val t0 = peek(0)
                val t1 = peek(1)
                if (t0 is Tok.Word && t0.kind == WordKind.TERM && t1 === Tok.Colon) {
                    if (fields == null) fields = ArrayList()
                    fields.add(t0.raw)
                    pos += 2
                } else {
                    break
                }
            }
            return fields
        }

        private fun parseOrQuery(): SrndQuery {
            var q = parseAndQuery()
            var queries: ArrayList<SrndQuery>? = null
            var opName = "OR"
            while (peek() is Tok.OpOr) {
                val tok = advance() as Tok.OpOr
                opName = tok.image
                if (queries == null) {
                    queries = ArrayList()
                    queries.add(q)
                }
                queries.add(parseAndQuery())
            }
            return if (queries == null) q else SurroundOrQuery(queries, isInfix = true, operatorName = opName)
        }

        private fun parseAndQuery(): SrndQuery {
            var q = parseNotQuery()
            var queries: ArrayList<SrndQuery>? = null
            var opName = "AND"
            while (peek() is Tok.OpAnd) {
                val tok = advance() as Tok.OpAnd
                opName = tok.image
                if (queries == null) {
                    queries = ArrayList()
                    queries.add(q)
                }
                queries.add(parseNotQuery())
            }
            return if (queries == null) q else SurroundAndQuery(queries, isInfix = true, operatorName = opName)
        }

        private fun parseNotQuery(): SrndQuery {
            var q = parseNQuery()
            var queries: ArrayList<SrndQuery>? = null
            var opName = "NOT"
            while (peek() is Tok.OpNot) {
                val tok = advance() as Tok.OpNot
                opName = tok.image
                if (queries == null) {
                    queries = ArrayList()
                    queries.add(q)
                }
                queries.add(parseNQuery())
            }
            return if (queries == null) q else SurroundNotQuery(queries, operatorName = opName)
        }

        private fun parseNQuery(): SrndQuery {
            var q = parseWQuery()
            while (peek() is Tok.OpN) {
                val dt = advance() as Tok.OpN
                val right = parseWQuery()
                val dq = SurroundDistanceQuery(
                    subQueries = listOf(q, right),
                    isInfix = true,
                    opDistance = opDistance(dt.image),
                    operatorName = dt.image,
                    ordered = false,
                )
                dq.distanceSubQueryNotAllowed()?.let {
                    throw QueryParseException("Operator ${dt.image}: $it")
                }
                q = dq
            }
            return q
        }

        private fun parseWQuery(): SrndQuery {
            var q = parsePrimaryQuery()
            while (peek() is Tok.OpW) {
                val wt = advance() as Tok.OpW
                val right = parsePrimaryQuery()
                val dq = SurroundDistanceQuery(
                    subQueries = listOf(q, right),
                    isInfix = true,
                    opDistance = opDistance(wt.image),
                    operatorName = wt.image,
                    ordered = true,
                )
                dq.distanceSubQueryNotAllowed()?.let {
                    throw QueryParseException("Operator ${wt.image}: $it")
                }
                q = dq
            }
            return q
        }

        private fun parsePrimaryQuery(): SrndQuery {
            val q = when (val t = peek()) {
                Tok.LParen -> {
                    advance()
                    val inner = parseFieldsQuery()
                    if (peek() !== Tok.RParen) {
                        throw QueryParseException("Expected ')' in surround query")
                    }
                    advance()
                    inner
                }
                is Tok.OpOr, is Tok.OpAnd, is Tok.OpW, is Tok.OpN -> parsePrefixOperatorQuery()
                is Tok.Word -> parseSimpleTerm(advance() as Tok.Word)
                else -> throw QueryParseException("Unexpected token '$t' in primary surround clause")
            }
            optionalWeights(q)
            return q
        }

        private fun parsePrefixOperatorQuery(): SrndQuery {
            val op = advance()
            val args = parseFieldsQueryList()
            return when (op) {
                is Tok.OpOr -> SurroundOrQuery(args, isInfix = false, operatorName = op.image)
                is Tok.OpAnd -> SurroundAndQuery(args, isInfix = false, operatorName = op.image)
                is Tok.OpN -> {
                    val dq = SurroundDistanceQuery(
                        subQueries = args,
                        isInfix = false,
                        opDistance = opDistance(op.image),
                        operatorName = op.image,
                        ordered = false,
                    )
                    dq.distanceSubQueryNotAllowed()?.let {
                        throw QueryParseException("Operator ${op.image}: $it")
                    }
                    dq
                }
                is Tok.OpW -> {
                    val dq = SurroundDistanceQuery(
                        subQueries = args,
                        isInfix = false,
                        opDistance = opDistance(op.image),
                        operatorName = op.image,
                        ordered = true,
                    )
                    dq.distanceSubQueryNotAllowed()?.let {
                        throw QueryParseException("Operator ${op.image}: $it")
                    }
                    dq
                }
                else -> error("Unreachable operator token: $op")
            }
        }

        private fun parseFieldsQueryList(): List<SrndQuery> {
            if (peek() !== Tok.LParen) {
                throw QueryParseException("Expected '(' after prefix operator")
            }
            advance()
            val list = ArrayList<SrndQuery>()
            list.add(parseFieldsQuery())
            if (peek() !== Tok.Comma) {
                throw QueryParseException("Prefix operator requires at least two comma-separated arguments")
            }
            while (peek() === Tok.Comma) {
                advance()
                list.add(parseFieldsQuery())
            }
            if (peek() !== Tok.RParen) {
                throw QueryParseException("Expected ')' closing prefix operator arguments")
            }
            advance()
            return list
        }

        private fun parseSimpleTerm(tok: Tok.Word): SrndQuery = when (tok.kind) {
            WordKind.TERM -> SurroundTermQuery(tok.raw, quoted = false)
            WordKind.QUOTED -> SurroundTermQuery(tok.raw.substring(1, tok.raw.length - 1), quoted = true)
            WordKind.SUFFIX_TERM -> {
                if (tok.raw.length - 1 < minimumPrefixLength) {
                    throw QueryParseException("Too unrestrictive truncation: ${tok.raw}")
                }
                SurroundPrefixQuery(tok.raw.substring(0, tok.raw.length - 1), quoted = false)
            }
            WordKind.TRUNC_TERM -> {
                var normalCount = 0
                for (ch in tok.raw) {
                    if (ch != '*' && ch != '?') normalCount++
                }
                if (normalCount < minimumCharsInTrunc) {
                    throw QueryParseException("Too unrestrictive truncation: ${tok.raw}")
                }
                SurroundTruncQuery(tok.raw)
            }
            WordKind.TRUNC_QUOTED -> {
                if (tok.raw.length - 3 < minimumPrefixLength) {
                    throw QueryParseException("Too unrestrictive truncation: ${tok.raw}")
                }
                SurroundPrefixQuery(tok.raw.substring(1, tok.raw.length - 2), quoted = true)
            }
        }

        private fun optionalWeights(q: SrndQuery) {
            while (peek() is Tok.Boost) {
                val raw = (advance() as Tok.Boost).raw
                val w = raw.toFloatOrNull()
                    ?: throw QueryParseException("Cannot handle boost value: $raw")
                if (!w.isFinite() || w <= 0.0f) {
                    throw QueryParseException("Cannot handle boost value: $raw")
                }
                q.applyWeight(w * q.weight)
            }
        }

        private fun opDistance(op: String): Int =
            if (op.length == 1) 1 else op.substring(0, op.length - 1).toInt()
    }

    public companion object {
        /** Default minimum non-wildcard prefix length (`3`) for `prefix*` terms. */
        public const val DEFAULT_MINIMUM_PREFIX_LENGTH: Int = 3

        /** Default minimum non-wildcard character count (`3`) for `*`/`?` truncation terms. */
        public const val DEFAULT_MINIMUM_CHARS_IN_TRUNC: Int = 3

        /** Parses [queryText] with default limits into a [SrndQuery] AST. */
        public fun parse(queryText: String): SrndQuery = SurroundQueryParser().parse(queryText)

        /** Parses [queryText] with default limits and lowers it to a [Query] over [defaultField]. */
        public fun parse(queryText: String, defaultField: String): Query =
            SurroundQueryParser().parse(queryText, defaultField)
    }
}
