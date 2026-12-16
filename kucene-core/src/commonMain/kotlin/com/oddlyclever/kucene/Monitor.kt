package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln1p
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())

/**
 * Defines a registered query to be monitored and matched against incoming [Document]s, matching
 * Lucene's `MonitorQuery`.
 */
public class MonitorQuery(
    public val id: String,
    public val query: Query,
    public val queryString: String? = null,
    metadata: Map<String, String> = emptyMap(),
) {
    /** Immutable key-sorted metadata associated with this query. */
    public val metadata: Map<String, String> =
        metadata.entries.sortedBy { it.key }.associate { it.key to it.value }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MonitorQuery) return false
        return id == other.id && query == other.query && metadata == other.metadata
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + query.hashCode()
        result = 31 * result + metadata.hashCode()
        return result
    }

    override fun toString(): String {
        val sb = StringBuilder(id).append(": ")
        sb.append(queryString ?: query.toString())
        if (metadata.isNotEmpty()) {
            sb.append(" { ")
            sb.append(metadata.entries.joinToString(", ") { "${it.key}: ${it.value}" })
            sb.append(" }")
        }
        return sb.toString()
    }
}

/**
 * Calculates the filtering weight of a `(field, term)` pair when selecting representative terms
 * for presearcher indexing, matching Lucene's `TermWeightor`.
 */
public fun interface TermWeightor {
    /** Returns a positive weight for `(field, term)`. Higher weights are preferred for conjunctions. */
    public fun weight(field: String, term: String): Double

    /**
     * Converts a positive term [weight] into the weight of its absence for negated clauses, matching
     * Lucene's `TermWeightor.negate`.
     */
    public fun negate(weight: Double): Double =
        maxOf(MIN_NEGATED_WEIGHT, -ln1p(-exp(-weight)))

    /**
     * Wraps this [TermWeightor] with a custom [negation] function, matching Lucene's
     * `TermWeightor.withNegation`.
     */
    public fun withNegation(negation: (Double) -> Double): TermWeightor =
        NegatingTermWeightor(this, negation)

    public companion object {
        /** Minimum negated weight returned by default [negate], matching Lucene's `MIN_NEGATED_WEIGHT`. */
        public const val MIN_NEGATED_WEIGHT: Double = 1e-6

        /** Default [TermWeightor] weighting longer terms higher via `lengthWeightor(3.0, 0.3f)`. */
        public val DEFAULT: TermWeightor = lengthWeightor(3.0, 0.3f.toDouble())

        /** Combines multiple [weightors] by multiplying their weights. */
        public fun combine(vararg weightors: TermWeightor): TermWeightor {
            for (w in weightors) {
                require(w !is NegatingTermWeightor) {
                    "Cannot combine weightors with a negation; apply withNegation to the combined weightor"
                }
            }
            return TermWeightor { field, term ->
                var r = 1.0
                for (w in weightors) {
                    r *= w.weight(field, term)
                }
                r
            }
        }

        /** Assigns [weight] to terms in [fields], and `1.0` otherwise. */
        public fun fieldWeightor(weight: Double, fields: Set<String>): TermWeightor =
            TermWeightor { field, _ -> if (field in fields) weight else 1.0 }

        /** Assigns [weight] to terms in [fields], and `1.0` otherwise. */
        public fun fieldWeightor(weight: Double, vararg fields: String): TermWeightor =
            fieldWeightor(weight, fields.toSet())

        /** Assigns [weight] to terms matching any value in [terms], and `1.0` otherwise. */
        public fun termWeightor(weight: Double, terms: Set<String>): TermWeightor =
            TermWeightor { _, term -> if (term in terms) weight else 1.0 }

        /** Assigns [weight] to terms matching any value in [terms], and `1.0` otherwise. */
        public fun termWeightor(weight: Double, vararg terms: String): TermWeightor =
            termWeightor(weight, terms.toSet())

        /** Assigns [weight] to `(field, term)` pairs present in [terms], and `1.0` otherwise. */
        public fun termAndFieldWeightor(weight: Double, terms: Set<Pair<String, String>>): TermWeightor =
            TermWeightor { field, term -> if ((field to term) in terms) weight else 1.0 }

        /**
         * Weights terms inversely with their corpus [frequencies] via `(n / freq) + k`, returning
         * `1.0` when a term is absent from [frequencies].
         */
        public fun termFreqWeightor(frequencies: Map<String, Int>, n: Double, k: Double): TermWeightor =
            TermWeightor { _, term ->
                val mapVal = frequencies[term]
                if (mapVal != null) (n / mapVal.toDouble()) + k else 1.0
            }

        /**
         * Assigns weights by UTF-8 term byte length via `4 - float(a * exp(-k * len))` (clamped at
         * length 31), matching Lucene's `TermWeightor.lengthWeightor`.
         */
        public fun lengthWeightor(a: Double, k: Double): TermWeightor {
            val lengthNorms = DoubleArray(32) { i -> f32((a * exp(-k * i)).toFloat()).toDouble() }
            return TermWeightor { _, term ->
                val byteLen = term.encodeToByteArray().size
                val idx = minOf(byteLen, 31)
                4.0 - lengthNorms[idx]
            }
        }
    }
}

/**
 * [TermWeightor] delegating positive weights to [inner] and negated weights to [negation],
 * matching Apache Lucene's `NegatingTermWeightor`.
 */
public class NegatingTermWeightor(
    private val inner: TermWeightor,
    private val negation: (Double) -> Double,
) : TermWeightor {
    override fun weight(field: String, term: String): Double = inner.weight(field, term)

    override fun negate(weight: Double): Double = negation(weight)
}

/**
 * Boolean term-extraction tree representation of a query used by [TermFilteredPresearcher] and
 * [MultipassTermFilteredPresearcher], matching Lucene's `QueryTree`.
 */
public abstract class QueryTree {
    /** Weight of the currently selected extraction path below this node. */
    public abstract fun weight(): Double

    /** Emits representative `(field, term)` pairs along the highest-weighted path below this node. */
    public abstract fun collectTerms(termCollector: (field: String, term: String) -> Unit)

    /**
     * Advances this node to the next-best term path above [minWeight], returning `false` if no
     * further distinct path exists above [minWeight].
     */
    public abstract fun advancePhase(minWeight: Double): Boolean

    /** Returns an indented human-readable description at [depth]. */
    public abstract fun toString(depth: Int): String

    override fun toString(): String = toString(0)

    /** Returns a string of [width] spaces for indentation in [toString]. */
    protected fun space(width: Int): String = " ".repeat(width)

    public companion object {
        /** Creates a weighted term leaf using [weightor]. */
        public fun term(field: String, term: String, weightor: TermWeightor): QueryTree =
            term(field, term, weightor.weight(field, term))

        /** Creates a leaf for `(field, term)` with positive [weight]. */
        public fun term(field: String, term: String, weight: Double): QueryTree {
            return object : QueryTree() {
                override fun weight(): Double {
                    require(weight > 0.0) { "Term weights must be greater than 0" }
                    return weight
                }

                override fun collectTerms(termCollector: (field: String, term: String) -> Unit) {
                    termCollector(field, term)
                }

                override fun advancePhase(minWeight: Double): Boolean = false

                override fun toString(depth: Int): String = "${space(depth)}$field:$term^$weight"
            }
        }

        /** Creates an unrestricted leaf emitting [TermFilteredPresearcher.ANYTOKEN]. */
        public fun anyTerm(reason: String): QueryTree = object : QueryTree() {
            override fun weight(): Double = 0.0

            override fun collectTerms(termCollector: (field: String, term: String) -> Unit) {
                termCollector(TermFilteredPresearcher.ANYTOKEN_FIELD, TermFilteredPresearcher.ANYTOKEN)
            }

            override fun advancePhase(minWeight: Double): Boolean = false

            override fun toString(depth: Int): String = "${space(depth)}ANY[$reason]"
        }

        /** Builds a conjunction node over [children] evaluated with [weightor]. */
        public fun conjunction(
            children: List<(TermWeightor) -> QueryTree>,
            weightor: TermWeightor,
        ): QueryTree {
            require(children.isNotEmpty()) { "Cannot build a conjunction with no children" }
            if (children.size == 1) return children[0](weightor)
            val qt = children.map { it(weightor) }
            if (qt.none { it.weight() > 0.0 }) return qt[0]
            return ConjunctionQueryTree(qt)
        }

        /** Builds a disjunction node over [children] evaluated with [weightor]. */
        public fun disjunction(
            children: List<(TermWeightor) -> QueryTree>,
            weightor: TermWeightor,
        ): QueryTree {
            require(children.isNotEmpty()) { "Cannot build a disjunction with no children" }
            if (children.size == 1) return children[0](weightor)
            val qt = children.map { it(weightor) }
            return qt.firstOrNull { it.weight() == 0.0 } ?: DisjunctionQueryTree(qt)
        }
    }

    private class ConjunctionQueryTree(nodes: List<QueryTree>) : QueryTree() {
        private val children = nodes.toMutableList().apply { sortByDescending { it.weight() } }

        override fun weight(): Double = children[0].weight()

        override fun collectTerms(termCollector: (field: String, term: String) -> Unit) {
            children[0].collectTerms(termCollector)
        }

        override fun advancePhase(minWeight: Double): Boolean {
            if (children[0].advancePhase(minWeight)) {
                children.sortByDescending { it.weight() }
                return true
            }
            if (children.size == 1) return false
            if (children[1].weight() <= minWeight) return false
            children.removeAt(0)
            return true
        }

        override fun toString(depth: Int): String = buildString {
            append(space(depth)).append("Conjunction[").append(children.size).append("]^").append(weight()).append('\n')
            for (child in children) {
                append(child.toString(depth + 2)).append('\n')
            }
        }
    }

    private class DisjunctionQueryTree(nodes: List<QueryTree>) : QueryTree() {
        private val children = nodes.toMutableList().apply { sortBy { it.weight() } }

        override fun weight(): Double = children[0].weight()

        override fun collectTerms(termCollector: (field: String, term: String) -> Unit) {
            for (child in children) {
                child.collectTerms(termCollector)
            }
        }

        override fun advancePhase(minWeight: Double): Boolean {
            var changed = false
            for (child in children) {
                if (child.advancePhase(minWeight)) {
                    changed = true
                }
            }
            if (!changed) return false
            children.sortBy { it.weight() }
            return true
        }

        override fun toString(depth: Int): String = buildString {
            append(space(depth)).append("Disjunction[").append(children.size).append("]^").append(weight()).append('\n')
            for (child in children) {
                append(child.toString(depth + 2)).append('\n')
            }
        }
    }
}

/**
 * Extension point for extracting [QueryTree] terms from custom or non-term [Query] nodes and
 * expanding document terms during presearcher query construction.
 */
public interface CustomQueryHandler {
    /** Converts [query] to a [QueryTree] using [termWeightor], or returns `null` if unhandled. */
    public fun handleQuery(query: Query, termWeightor: TermWeightor): QueryTree?

    /** Transforms document [terms] for [field] before matching against the presearcher index. */
    public fun wrapTerms(field: String, terms: List<String>): List<String> = terms

    /** Wraps document [input] token stream for [field] before indexing terms into the presearcher. */
    public fun wrapTermStream(field: String, input: TokenStream): TokenStream = input
}

/**
 * Extracts longest static n-gram substrings from [RegexpQuery] patterns and generates matching
 * suffixed substrings on incoming document terms, matching Lucene's `RegexpQueryHandler`.
 */
public class RegexpQueryHandler(
    public val ngramSuffix: String = DEFAULT_NGRAM_SUFFIX,
    public val maxTokenSize: Int = DEFAULT_MAX_TOKEN_SIZE,
    public val wildcardToken: String = DEFAULT_WILDCARD_TOKEN,
    public val excludedFields: Set<String> = emptySet(),
) : CustomQueryHandler {

    public constructor(maxTokenSize: Int) : this(
        ngramSuffix = DEFAULT_NGRAM_SUFFIX,
        maxTokenSize = maxTokenSize,
        wildcardToken = DEFAULT_WILDCARD_TOKEN,
        excludedFields = emptySet(),
    )

    override fun wrapTermStream(field: String, input: TokenStream): TokenStream {
        if (field in excludedFields) return input
        return SuffixingNGramTokenStream(input, ngramSuffix, wildcardToken, maxTokenSize)
    }

    override fun wrapTerms(field: String, terms: List<String>): List<String> {
        if (field in excludedFields) return terms
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (term in terms) {
            if (seen.add(term)) out.add(term)
            if (term.length > maxTokenSize) {
                if (seen.add(wildcardToken)) out.add(wildcardToken)
            } else {
                var i = 0
                while (i < term.length) {
                    var j = i + 1
                    while (j <= term.length) {
                        val gram = term.substring(i, j) + ngramSuffix
                        if (seen.add(gram)) out.add(gram)
                        j++
                    }
                    i++
                }
            }
        }
        return out
    }

    override fun handleQuery(query: Query, termWeightor: TermWeightor): QueryTree? {
        if (query !is RegexpQuery) return null
        val selected = selectLongestSubstring(query.pattern)
        val suffixedTerm = selected + ngramSuffix
        val w = termWeightor.weight(query.field, suffixedTerm)
        return object : QueryTree() {
            override fun weight(): Double = w

            override fun collectTerms(termCollector: (field: String, term: String) -> Unit) {
                termCollector(query.field, suffixedTerm)
                termCollector(query.field, wildcardToken)
            }

            override fun advancePhase(minWeight: Double): Boolean = false

            override fun toString(depth: Int): String =
                "${space(depth)}WILDCARD_NGRAM[${query.field}:$suffixedTerm]^$w"
        }
    }

    private fun selectLongestSubstring(regexp: String): String {
        var selected = ""
        for (substr in regexp.split(SPLIT_PATTERN)) {
            if (substr.length > selected.length) {
                selected = substr
            }
        }
        return selected
    }

    public companion object {
        /** Default suffix appended to indexed n-grams. */
        public const val DEFAULT_NGRAM_SUFFIX: String = "XX"

        /** Maximum token length above which [wildcardToken] is emitted instead of n-grams. */
        public const val DEFAULT_MAX_TOKEN_SIZE: Int = 30

        /** Fallback token matching any document term longer than [maxTokenSize]. */
        public const val DEFAULT_WILDCARD_TOKEN: String = "__WILDCARD__"

        private val SPLIT_PATTERN = Regex("\\.|\\*|.\\?")
    }
}

/**
 * Splits disjunction queries into constituent sub-queries so each branch can be indexed and
 * pre-filtered independently in a [Monitor], matching Lucene's `QueryDecomposer`.
 */
public open class QueryDecomposer {
    /** Splits [q] into independent sub-queries. */
    public open fun decompose(q: Query): Set<Query> = when (q) {
        is BooleanQuery -> decomposeBoolean(q)
        is DisjunctionMaxQuery -> LinkedHashSet<Query>().apply {
            for (sub in q.disjuncts) addAll(decompose(sub))
        }
        is BoostQuery -> decomposeBoostQuery(q)
        else -> setOf(q)
    }

    /** Preserves [BoostQuery.boost] across decomposed sub-queries. */
    public open fun decomposeBoostQuery(q: BoostQuery): Set<Query> {
        if (q.boost == 1.0f) return decompose(q.query)
        val out = LinkedHashSet<Query>()
        for (sub in decompose(q.query)) {
            out.add(BoostQuery(sub, q.boost))
        }
        return out
    }

    /** Splits pure disjunctions (and optional single-MUST exclusions) of a [BooleanQuery]. */
    public open fun decomposeBoolean(q: BooleanQuery): Set<Query> {
        if (q.minimumNumberShouldMatch > 1) return setOf(q)

        val subqueries = LinkedHashSet<Query>()
        val exclusions = LinkedHashSet<Query>()
        val mandatory = LinkedHashSet<Query>()

        for (clause in q.clauses) {
            when (clause.occur) {
                Occur.Must, Occur.Filter -> mandatory.add(clause.query)
                Occur.MustNot -> exclusions.add(clause.query)
                Occur.Should -> subqueries.addAll(decompose(clause.query))
            }
        }

        if (mandatory.size > 1 || (mandatory.size == 1 && subqueries.isNotEmpty())) {
            return setOf(q)
        }

        if (mandatory.size == 1) {
            subqueries.addAll(decompose(mandatory.first()))
        }

        if (exclusions.isEmpty()) return subqueries

        val rewritten = LinkedHashSet<Query>(subqueries.size)
        for (subquery in subqueries) {
            val clauses = ArrayList<BooleanClause>(1 + exclusions.size)
            clauses.add(BooleanClause(subquery, Occur.Must))
            for (ex in exclusions) {
                clauses.add(BooleanClause(ex, Occur.MustNot))
            }
            rewritten.add(BooleanQuery(clauses))
        }
        return rewritten
    }
}

internal class QueryAnalyzer(
    private val customHandlers: List<CustomQueryHandler> = emptyList(),
) {
    fun buildTree(query: Query, weightor: TermWeightor): QueryTree {
        return when (query) {
            is TermQuery -> QueryTree.term(query.field, query.term, weightor)
            is PhraseQuery -> {
                if (query.terms.isEmpty()) {
                    QueryTree.anyTerm(query.toString())
                } else {
                    QueryTree.conjunction(
                        query.terms.map { t -> { w: TermWeightor -> QueryTree.term(query.field, t, w) } },
                        weightor,
                    )
                }
            }
            is MultiPhraseQuery -> {
                if (query.termArrays.isEmpty() || query.termArrays.any { it.isEmpty() }) {
                    QueryTree.anyTerm(query.toString())
                } else {
                    val slotBuilders = query.termArrays.map { slot ->
                        { w: TermWeightor ->
                            QueryTree.disjunction(
                                slot.map { t -> { tw: TermWeightor -> QueryTree.term(query.field, t, tw) } },
                                w,
                            )
                        }
                    }
                    QueryTree.conjunction(slotBuilders, weightor)
                }
            }
            is TermInSetQuery -> {
                if (query.terms.isEmpty()) {
                    QueryTree.anyTerm(query.toString())
                } else {
                    QueryTree.disjunction(
                        query.terms.map { t -> { w: TermWeightor -> QueryTree.term(query.field, t, w) } },
                        weightor,
                    )
                }
            }
            is BooleanQuery -> {
                val musts = query.clauses.filter { it.occur == Occur.Must || it.occur == Occur.Filter }
                val shoulds = query.clauses.filter { it.occur == Occur.Should }
                when {
                    musts.isNotEmpty() -> QueryTree.conjunction(
                        musts.map { c -> { w: TermWeightor -> buildTree(c.query, w) } },
                        weightor,
                    )
                    shoulds.isNotEmpty() -> QueryTree.disjunction(
                        shoulds.map { c -> { w: TermWeightor -> buildTree(c.query, w) } },
                        weightor,
                    )
                    else -> QueryTree.anyTerm("PURE NEGATIVE QUERY[$query]")
                }
            }
            is DisjunctionMaxQuery -> {
                if (query.disjuncts.isEmpty()) {
                    QueryTree.anyTerm(query.toString())
                } else {
                    QueryTree.disjunction(
                        query.disjuncts.map { d -> { w: TermWeightor -> buildTree(d, w) } },
                        weightor,
                    )
                }
            }
            is BoostQuery -> buildTree(query.query, weightor)
            is ConstantScoreQuery -> buildTree(query.query, weightor)
            is SpanTermQuery -> QueryTree.term(query.field, query.term, weightor)
            is SpanNearQuery -> QueryTree.conjunction(
                query.clauses.map { c -> { w: TermWeightor -> buildTree(c, w) } },
                weightor,
            )
            is SpanOrQuery -> QueryTree.disjunction(
                query.clauses.map { c -> { w: TermWeightor -> buildTree(c, w) } },
                weightor,
            )
            is SpanNotQuery -> buildTree(query.include, weightor)
            is SpanFirstQuery -> buildTree(query.match, weightor)
            is SpanPositionRangeQuery -> buildTree(query.match, weightor)
            is SpanPositionCheckQuery -> buildTree(query.match, weightor)
            is CombinedFieldQuery -> {
                if (query.terms.isEmpty() || query.fields.isEmpty()) {
                    QueryTree.anyTerm(query.toString())
                } else {
                    QueryTree.conjunction(
                        query.terms.map { t ->
                            { w: TermWeightor ->
                                QueryTree.disjunction(
                                    query.fields.keys.map { f ->
                                        { tw: TermWeightor -> QueryTree.term(f, t, tw) }
                                    },
                                    w,
                                )
                            }
                        },
                        weightor,
                    )
                }
            }
            is DrillDownQuery -> buildTree(query.toQuery(), weightor)
            else -> {
                for (handler in customHandlers) {
                    val qt = handler.handleQuery(query, weightor)
                    if (qt != null) return qt
                }
                QueryTree.anyTerm(query.toString())
            }
        }
    }
}

/**
 * Controls how queries are indexed into a [Monitor]'s internal index and how incoming document
 * batches are converted into candidate-selection queries, matching Lucene's `Presearcher`.
 */
public abstract class Presearcher {
    /** Builds a pre-filtering [Query] from document batch [reader], testing candidate terms with [termAcceptor]. */
    public abstract fun buildQuery(
        reader: LeafReader,
        termAcceptor: (field: String, term: String) -> Boolean,
    ): Query

    /** Converts [query] and optional [metadata] into a [Document] for indexing in the query index. */
    public abstract fun indexQuery(query: Query, metadata: Map<String, String>): Document

    public companion object {
        /** A [Presearcher] that performs no filtering and evaluates every registered query. */
        public val NO_FILTERING: Presearcher = object : Presearcher() {
            override fun buildQuery(
                reader: LeafReader,
                termAcceptor: (field: String, term: String) -> Boolean,
            ): Query = MatchAllDocsQuery

            override fun indexQuery(query: Query, metadata: Map<String, String>): Document =
                Document(emptyList())
        }
    }
}

/**
 * Presearcher extracting representative terms from queries and building disjunctions from incoming
 * document terms, matching Lucene's `TermFilteredPresearcher`.
 *
 * Documents containing values in any of [filterFields] are checked only against registered
 * [MonitorQuery] instances whose [MonitorQuery.metadata] carries matching field-value entries.
 *
 * Kucene intentionally omits Lucene's protected `TermFilteredPresearcher.BytesRefHashIterator`
 * because incoming document terms are accumulated in Kotlin string sets rather than a `BytesRefHash`.
 */
public open class TermFilteredPresearcher(
    protected val weightor: TermWeightor = DEFAULT_WEIGHTOR,
    customQueryHandlers: List<CustomQueryHandler> = emptyList(),
    protected val filterFields: Set<String> = emptySet(),
) : Presearcher() {

    private val extractor: QueryAnalyzer = QueryAnalyzer(customQueryHandlers)
    private val queryHandlers: List<CustomQueryHandler> = customQueryHandlers.toList()

    /** Accumulates document terms per field into a presearcher lookup [Query]. */
    protected interface DocumentQueryBuilder {
        /** Records accepted `(field, term)` from the document batch. */
        public fun addTerm(field: String, term: String)

        /** Builds the final presearcher lookup query. */
        public fun build(): Query
    }

    override fun buildQuery(
        reader: LeafReader,
        termAcceptor: (field: String, term: String) -> Boolean,
    ): Query {
        val queryBuilder = getQueryBuilder()
        for (fieldInfo in reader.fieldInfos) {
            val fieldName = fieldInfo.name
            val terms = reader.terms(fieldName) ?: continue
            var docTerms = ArrayList<String>()
            val te = terms.iterator()
            while (true) {
                val t = te.next() ?: break
                docTerms.add(t)
            }
            for (handler in queryHandlers) {
                docTerms = ArrayList(handler.wrapTerms(fieldName, docTerms))
            }
            for (t in docTerms) {
                if (fieldName !in filterFields && termAcceptor(fieldName, t)) {
                    queryBuilder.addTerm(fieldName, t)
                }
            }
        }
        var presearcherQuery: Query = BooleanQuery(
            listOf(
                BooleanClause(queryBuilder.build(), Occur.Should),
                BooleanClause(TermQuery(ANYTOKEN_FIELD, ANYTOKEN), Occur.Should),
            ),
        )
        if (filterFields.isNotEmpty()) {
            val filterQuery = buildFilterFields(reader)
            if (filterQuery != null) {
                presearcherQuery = BooleanQuery(
                    listOf(
                        BooleanClause(presearcherQuery, Occur.Must),
                        BooleanClause(filterQuery, Occur.Filter),
                    ),
                )
            }
        }
        return presearcherQuery
    }

    private fun buildFilterFields(reader: LeafReader): Query? {
        val clauses = ArrayList<BooleanClause>()
        for (field in filterFields) {
            val q = buildFilterClause(reader, field)
            if (q != null) {
                clauses.add(BooleanClause(q, Occur.Must))
            }
        }
        return if (clauses.isEmpty()) null else BooleanQuery(clauses)
    }

    private fun buildFilterClause(reader: LeafReader, field: String): Query? {
        val terms = reader.terms(field) ?: return null
        val clauses = ArrayList<BooleanClause>()
        val docsInBatch = reader.maxDoc
        val te = terms.iterator()
        while (true) {
            val term = te.next() ?: break
            require(te.docFreq() == docsInBatch) {
                "Some documents in this batch do not have a term value of $field:$term"
            }
            clauses.add(BooleanClause(TermQuery(field, term), Occur.Should))
        }
        return if (clauses.isEmpty()) null else BooleanQuery(clauses)
    }

    /** Returns a [DocumentQueryBuilder] for this presearcher. */
    protected open fun getQueryBuilder(): DocumentQueryBuilder = object : DocumentQueryBuilder {
        private val terms = LinkedHashMap<String, MutableSet<String>>()

        override fun addTerm(field: String, term: String) {
            terms.getOrPut(field) { LinkedHashSet() }.add(term)
        }

        override fun build(): Query = BooleanQuery(
            terms.entries.map { (field, termSet) ->
                BooleanClause(TermInSetQuery(field, termSet), Occur.Should)
            },
        )
    }

    override fun indexQuery(query: Query, metadata: Map<String, String>): Document {
        val queryTree = extractor.buildTree(query, weightor)
        val fields = buildQueryDocument(queryTree).fields.toMutableList()
        for (field in filterFields) {
            val value = metadata[field]
            if (value != null) {
                fields.add(StringField(field, value, stored = true))
            }
        }
        return Document(fields)
    }

    /** Converts [queryTree] into an indexable [Document] containing selected query terms. */
    protected open fun buildQueryDocument(queryTree: QueryTree): Document {
        val fieldTerms = collectTerms(queryTree)
        val fields = ArrayList<Field>()
        for ((field, terms) in fieldTerms) {
            for (t in terms) {
                fields.add(StringField(field, t, stored = false))
            }
        }
        return Document(fields)
    }

    /** Collects representative terms per field along [queryTree]'s current path. */
    protected fun collectTerms(queryTree: QueryTree): Map<String, Set<String>> {
        val fieldTerms = LinkedHashMap<String, MutableSet<String>>()
        queryTree.collectTerms { field, term ->
            fieldTerms.getOrPut(field) { LinkedHashSet() }.add(term)
        }
        return fieldTerms
    }

    public companion object {
        /** Default [TermWeightor] used when none is specified. */
        public val DEFAULT_WEIGHTOR: TermWeightor = TermWeightor.DEFAULT

        /** Synthetic field holding queries that cannot be filtered by a required term. */
        public const val ANYTOKEN_FIELD: String = "__anytokenfield"

        /** Synthetic term stored in [ANYTOKEN_FIELD] for unfilterable queries. */
        public const val ANYTOKEN: String = "__ANYTOKEN__"
    }
}

/**
 * Multi-pass extension of [TermFilteredPresearcher] indexing multiple alternative paths through
 * conjunctions across suffixed fields so partial matches (for instance one word of a phrase) are
 * pruned before query execution, matching Lucene's `MultipassTermFilteredPresearcher`.
 */
public class MultipassTermFilteredPresearcher(
    private val passes: Int,
    private val minWeight: Float = 0.0f,
    weightor: TermWeightor = DEFAULT_WEIGHTOR,
    customQueryHandlers: List<CustomQueryHandler> = emptyList(),
    filterFields: Set<String> = emptySet(),
) : TermFilteredPresearcher(weightor, customQueryHandlers, filterFields) {

    init {
        require(passes >= 1) { "passes must be >= 1, got $passes" }
    }

    override fun getQueryBuilder(): DocumentQueryBuilder = object : DocumentQueryBuilder {
        private val terms = LinkedHashMap<String, MutableSet<String>>()

        override fun addTerm(field: String, term: String) {
            terms.getOrPut(field) { LinkedHashSet() }.add(term)
        }

        override fun build(): Query {
            val passClauses = ArrayList<BooleanClause>(passes)
            for (pass in 0 until passes) {
                val childClauses = terms.entries.map { (field, termSet) ->
                    BooleanClause(TermInSetQuery(suffixedField(field, pass), termSet), Occur.Should)
                }
                passClauses.add(BooleanClause(BooleanQuery(childClauses), Occur.Must))
            }
            return BooleanQuery(passClauses)
        }
    }

    override fun buildQueryDocument(queryTree: QueryTree): Document {
        val fields = ArrayList<Field>()
        for (pass in 0 until passes) {
            val fieldTerms = collectTerms(queryTree)
            for ((field, terms) in fieldTerms) {
                val passField = suffixedField(field, pass)
                for (t in terms) {
                    fields.add(StringField(passField, t, stored = false))
                    fields.add(StringField(field, t, stored = false))
                }
            }
            queryTree.advancePhase(minWeight.toDouble())
        }
        return Document(fields)
    }

    private fun suffixedField(field: String, pass: Int): String = "${field}_$pass"
}

/**
 * Represents a match for [queryId] against a monitored document, matching Lucene's `QueryMatch`.
 */
public open class QueryMatch(
    public val queryId: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QueryMatch) return false
        return queryId == other.queryId
    }

    override fun hashCode(): Int = queryId.hashCode()

    override fun toString(): String = "Match(query=$queryId)"

    public companion object {
        /** Standard [MatcherFactory] recording plain [QueryMatch] entries with no scoring overhead. */
        public val SIMPLE_MATCHER: MatcherFactory<QueryMatch> = MatcherFactory { searcher ->
            object : CollectingMatcher<QueryMatch>(searcher, ScoreMode.COMPLETE_NO_SCORES) {
                override fun doMatch(queryId: String, doc: Int, scorer: Scorable): QueryMatch =
                    QueryMatch(queryId)

                override fun resolve(match1: QueryMatch, match2: QueryMatch): QueryMatch = match1
            }
        }
    }
}

/**
 * A [QueryMatch] carrying the numeric relevance [score] of the matched query, matching Lucene's
 * `ScoringMatch`.
 */
public class ScoringMatch private constructor(
    queryId: String,
    public val score: Float,
) : QueryMatch(queryId) {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ScoringMatch) return false
        return queryId == other.queryId && score == other.score
    }

    override fun hashCode(): Int = 31 * super.hashCode() + score.hashCode()

    public companion object {
        /** Creates a [MatcherFactory] computing [ScoringMatch] scores under [similarity]. */
        public fun matchWithSimilarity(similarity: Similarity): MatcherFactory<ScoringMatch> =
            MatcherFactory { searcher ->
                val scoringSearcher = IndexSearcher(searcher.reader, similarity = similarity)
                object : CollectingMatcher<ScoringMatch>(scoringSearcher, ScoreMode.COMPLETE) {
                    override fun doMatch(queryId: String, doc: Int, scorer: Scorable): ScoringMatch? {
                        val floatScore = f32(scorer.score())
                        return if (floatScore > 0.0f) ScoringMatch(queryId, floatScore) else null
                    }

                    override fun resolve(match1: ScoringMatch, match2: ScoringMatch): ScoringMatch =
                        ScoringMatch(match1.queryId, f32(match1.score + match2.score))
                }
            }

        /** Default [MatcherFactory] scoring matches with [BM25Similarity]. */
        public val DEFAULT_MATCHER: MatcherFactory<ScoringMatch> = matchWithSimilarity(BM25Similarity())
    }
}

/**
 * A [QueryMatch] carrying the score [explanation] for how the query matched the document, matching
 * Lucene's `ExplainingMatch`.
 */
public class ExplainingMatch internal constructor(
    queryId: String,
    public val explanation: Explanation,
) : QueryMatch(queryId) {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ExplainingMatch) return false
        return queryId == other.queryId && explanation == other.explanation
    }

    override fun hashCode(): Int = 31 * super.hashCode() + explanation.hashCode()

    public companion object {
        /** [MatcherFactory] collecting [ExplainingMatch] explanations via `IndexSearcher.explain`. */
        public val MATCHER: MatcherFactory<ExplainingMatch> = MatcherFactory { searcher ->
            object : CandidateMatcher<ExplainingMatch>(searcher) {
                override fun matchQuery(
                    queryId: String,
                    matchQuery: Query,
                    metadata: Map<String, String>,
                ) {
                    val maxDocs = searcher.reader.maxDoc
                    for (docId in 0 until maxDocs) {
                        val explanation = searcher.explain(matchQuery, docId)
                        if (explanation.isMatch) {
                            addMatch(ExplainingMatch(queryId, explanation), docId)
                        }
                    }
                }

                override fun resolve(match1: ExplainingMatch, match2: ExplainingMatch): ExplainingMatch =
                    ExplainingMatch(
                        match1.queryId,
                        Explanation.match(
                            match1.explanation.value + match2.explanation.value,
                            "sum of:",
                            listOf(match1.explanation, match2.explanation),
                        ),
                    )
            }
        }
    }
}

/**
 * Factory creating a [CandidateMatcher] for a single batch [IndexSearcher].
 */
public fun interface MatcherFactory<T : QueryMatch> {
    /** Creates a matcher over [searcher]. */
    public fun createMatcher(searcher: IndexSearcher): CandidateMatcher<T>
}

/**
 * Evaluates candidate queries selected by a [Presearcher] against a document batch and aggregates
 * the resulting [QueryMatch] values per document, matching Lucene's `CandidateMatcher`.
 */
public abstract class CandidateMatcher<T : QueryMatch>(
    protected val searcher: IndexSearcher,
) {
    private val errors = LinkedHashMap<String, Throwable>()
    private val matches = MutableList(searcher.reader.maxDoc) { LinkedHashMap<String, T>() }
    private val startMark = TimeSource.Monotonic.markNow()

    /** Evaluates candidate [matchQuery] (registered under [queryId] and [metadata]) against the batch. */
    public abstract fun matchQuery(
        queryId: String,
        matchQuery: Query,
        metadata: Map<String, String>,
    )

    /** Records [match] for document [doc], resolving duplicate query IDs via [resolve]. */
    protected fun addMatch(match: T, doc: Int) {
        val docMatches = matches[doc]
        val existing = docMatches[match.queryId]
        docMatches[match.queryId] = if (existing != null) resolve(match, existing) else match
    }

    /** Combines two matches produced for the same `queryId` (for instance from decomposed disjuncts). */
    public abstract fun resolve(match1: T, match2: T): T

    /** Records an error thrown while evaluating [queryId]. */
    public fun reportError(queryId: String, error: Throwable) {
        errors[queryId] = error
    }

    /** Finalizes batch matching and constructs [MultiMatchingQueries]. */
    public fun finish(buildTimeNs: Long, queryCount: Int): MultiMatchingQueries<T> =
        finish(buildTimeNs, queryCount, SlowLog())

    internal fun finish(buildTimeNs: Long, queryCount: Int, slowLog: SlowLog): MultiMatchingQueries<T> {
        doFinish()
        val searchTimeMs = startMark.elapsedNow().inWholeMilliseconds
        return MultiMatchingQueries(
            matchesList = matches.map { it.toMap() },
            errors = errors.toMap(),
            queryBuildTime = buildTimeNs,
            searchTime = searchTimeMs,
            queriesRun = queryCount,
            batchSize = matches.size,
            slowLog = slowLog,
        )
    }

    /** Lifecycle hook invoked after all candidate queries finish running. */
    protected open fun doFinish() {}

    /** Copies all recorded matches from [other] into this matcher. */
    protected fun copyMatches(other: CandidateMatcher<T>) {
        matches.clear()
        for (docMatches in other.matches) {
            matches.add(LinkedHashMap(docMatches))
        }
    }
}

/**
 * [CandidateMatcher] subclass that collects each matching document through an internal
 * [SimpleCollector] and delegates match construction to [doMatch], matching Apache Lucene's
 * `org.apache.lucene.monitor.CollectingMatcher`.
 */
public abstract class CollectingMatcher<T : QueryMatch>(
    searcher: IndexSearcher,
    private val scoreMode: ScoreMode,
) : CandidateMatcher<T>(searcher) {

    override fun matchQuery(
        queryId: String,
        matchQuery: Query,
        metadata: Map<String, String>,
    ) {
        searcher.search(matchQuery, MatchCollector(queryId, scoreMode))
    }

    /**
     * Constructs a [QueryMatch] when [queryId] matches batch document [doc] with [scorer], or `null`
     * to ignore the hit.
     */
    protected abstract fun doMatch(queryId: String, doc: Int, scorer: Scorable): T?

    private inner class MatchCollector(
        private val queryId: String,
        private val scoreMode: ScoreMode,
    ) : SimpleCollector() {
        private var docBase: Int = 0
        private lateinit var scorer: Scorable

        override fun doSetNextReader(context: LeafReaderContext) {
            docBase = context.docBase
        }

        override fun setScorer(scorer: Scorable) {
            this.scorer = scorer
        }

        override fun collect(doc: Int) {
            val globalDoc = docBase + doc
            val match = doMatch(queryId, globalDoc, scorer)
            if (match != null) {
                addMatch(match, globalDoc)
            }
        }

        override fun scoreMode(): ScoreMode = scoreMode
    }
}

/**
 * [CandidateMatcher] that collects all candidate queries in one pass and partitions them into
 * [partitions] slices evaluated by sub-matchers built from [matcherFactory], matching Apache
 * Lucene's `org.apache.lucene.monitor.PartitionMatcher`.
 *
 * When a custom [runner] is supplied (for instance backed by a worker pool on JVM), each slice job
 * is handed to [runner] to execute; by default slices run sequentially so pure multiplatform
 * environments work with no threading assumptions.
 */
private data class BufferedMatchTask(
    val queryId: String,
    val matchQuery: Query,
    val metadata: Map<String, String>,
)

private fun <T : QueryMatch> dispatchTaskBuckets(
    buckets: List<List<BufferedMatchTask>>,
    searcher: IndexSearcher,
    matcherFactory: MatcherFactory<T>,
    runner: ((List<() -> Unit>) -> Unit)?,
    addMatch: (T, Int) -> Unit,
    reportError: (String, Throwable) -> Unit,
) {
    val results = arrayOfNulls<MultiMatchingQueries<T>>(buckets.size)
    val jobs = List<() -> Unit>(buckets.size) { index ->
        {
            val subMatcher = matcherFactory.createMatcher(searcher)
            for (task in buckets[index]) {
                try {
                    subMatcher.matchQuery(task.queryId, task.matchQuery, task.metadata)
                } catch (e: Throwable) {
                    subMatcher.reportError(task.queryId, e)
                }
            }
            results[index] = subMatcher.finish(0L, 0)
        }
    }
    if (runner != null) {
        runner.invoke(jobs)
    } else {
        for (job in jobs) job()
    }
    for (res in results) {
        if (res == null) continue
        for (doc in 0 until res.batchSize) {
            for (match in res.getMatches(doc)) {
                addMatch(match, doc)
            }
        }
        for ((queryId, error) in res.errors) {
            reportError(queryId, error)
        }
    }
}

public class PartitionMatcher<T : QueryMatch> private constructor(
    searcher: IndexSearcher,
    private val matcherFactory: MatcherFactory<T>,
    private val partitions: Int,
    private val runner: ((List<() -> Unit>) -> Unit)?,
) : CandidateMatcher<T>(searcher) {

    private val resolvingMatcher: CandidateMatcher<T> = matcherFactory.createMatcher(searcher)
    private val tasks = ArrayList<BufferedMatchTask>()

    override fun matchQuery(
        queryId: String,
        matchQuery: Query,
        metadata: Map<String, String>,
    ) {
        tasks.add(BufferedMatchTask(queryId, matchQuery, metadata))
    }

    override fun resolve(match1: T, match2: T): T = resolvingMatcher.resolve(match1, match2)

    override fun doFinish() {
        dispatchTaskBuckets(
            buckets = partition(tasks, partitions),
            searcher = searcher,
            matcherFactory = matcherFactory,
            runner = runner,
            addMatch = ::addMatch,
            reportError = ::reportError,
        )
    }

    public companion object {
        /**
         * Creates a [MatcherFactory] for a [PartitionMatcher] splitting candidate queries into
         * [partitions] slices, optionally executed via [runner].
         */
        public fun <T : QueryMatch> factory(
            matcherFactory: MatcherFactory<T>,
            partitions: Int = 1,
            runner: ((List<() -> Unit>) -> Unit)? = null,
        ): MatcherFactory<T> {
            require(partitions >= 1) { "partitions must be >= 1, got $partitions" }
            return MatcherFactory { searcher ->
                PartitionMatcher(searcher, matcherFactory, partitions, runner)
            }
        }

        /**
         * Splits [items] into [slices] balanced contiguous sublists matching Apache Lucene's
         * `PartitionMatcher.partition`.
         */
        public fun <T> partition(items: List<T>, slices: Int): List<List<T>> {
            require(slices >= 1) { "slices must be >= 1, got $slices" }
            val size = items.size / slices.toDouble()
            var accum = 0.0
            var start = 0
            val out = ArrayList<List<T>>(slices)
            for (i in 0 until slices) {
                val end = if (i == slices - 1) items.size else floor(accum + size).toInt()
                out.add(items.subList(start, end))
                accum += size
                start = floor(accum).toInt()
            }
            return out
        }
    }
}

/**
 * [CandidateMatcher] that distributes candidate queries across [threads] worker sub-matchers built
 * from [matcherFactory], matching Apache Lucene's `org.apache.lucene.monitor.ParallelMatcher`.
 *
 * When a custom [runner] is supplied (for instance backed by an executor service on JVM), worker
 * jobs are handed to [runner] to execute in parallel; by default workers execute sequentially in
 * pure Kotlin Multiplatform code.
 */
public class ParallelMatcher<T : QueryMatch> private constructor(
    searcher: IndexSearcher,
    private val matcherFactory: MatcherFactory<T>,
    private val threads: Int,
    private val runner: ((List<() -> Unit>) -> Unit)?,
) : CandidateMatcher<T>(searcher) {

    private val resolvingMatcher: CandidateMatcher<T> = matcherFactory.createMatcher(searcher)
    private val tasks = ArrayList<BufferedMatchTask>()

    override fun matchQuery(
        queryId: String,
        matchQuery: Query,
        metadata: Map<String, String>,
    ) {
        tasks.add(BufferedMatchTask(queryId, matchQuery, metadata))
    }

    override fun resolve(match1: T, match2: T): T = resolvingMatcher.resolve(match1, match2)

    override fun doFinish() {
        val buckets = List(threads) { ArrayList<BufferedMatchTask>() }
        for ((index, task) in tasks.withIndex()) {
            buckets[index % threads].add(task)
        }
        dispatchTaskBuckets(
            buckets = buckets,
            searcher = searcher,
            matcherFactory = matcherFactory,
            runner = runner,
            addMatch = ::addMatch,
            reportError = ::reportError,
        )
    }

    public companion object {
        /**
         * Creates a [MatcherFactory] for a [ParallelMatcher] running across [threads] workers,
         * optionally dispatched through [runner].
         */
        public fun <T : QueryMatch> factory(
            matcherFactory: MatcherFactory<T>,
            threads: Int = 1,
            runner: ((List<() -> Unit>) -> Unit)? = null,
        ): MatcherFactory<T> {
            require(threads >= 1) { "threads must be >= 1, got $threads" }
            return MatcherFactory { searcher ->
                ParallelMatcher(searcher, matcherFactory, threads, runner)
            }
        }
    }
}

/**
 * Reusable analyzed batch of one or more [Document]s exposed as a single [LeafReader], matching
 * Apache Lucene's `org.apache.lucene.monitor.DocumentBatch`.
 */
public abstract class DocumentBatch protected constructor() : AutoCloseable {
    /** Returns the [LeafReader] covering all documents in this batch. */
    public abstract fun get(): LeafReader

    /** Returns an [IndexReader] wrapping this batch's reader for searching. */
    public abstract fun asIndexReader(): IndexReader

    public companion object {
        /** Creates a [DocumentBatch] holding a single [doc] backed by a [MemoryIndex]. */
        public fun of(analyzer: Analyzer, doc: Document): DocumentBatch =
            SingletonDocumentBatch(analyzer, doc)

        /**
         * Creates a [DocumentBatch] holding one or more [docs].
         *
         * @throws IllegalArgumentException if [docs] is empty.
         */
        public fun of(analyzer: Analyzer, vararg docs: Document): DocumentBatch =
            of(analyzer, docs.toList())

        /**
         * Creates a [DocumentBatch] holding a non-empty list of [docs].
         *
         * @throws IllegalArgumentException if [docs] is empty.
         */
        public fun of(analyzer: Analyzer, docs: List<Document>): DocumentBatch {
            require(docs.isNotEmpty()) { "A DocumentBatch must contain at least one document" }
            return if (docs.size == 1) {
                SingletonDocumentBatch(analyzer, docs[0])
            } else {
                MultiDocumentBatch(analyzer, docs)
            }
        }
    }

    private class SingletonDocumentBatch(analyzer: Analyzer, doc: Document) : DocumentBatch() {
        private val reader: IndexReader =
            MemoryIndex.fromDocument(doc, analyzer = analyzer, storeOffsets = true).apply { freeze() }.asReader()
        private val leaf: LeafReader = reader.leaves().single().reader

        override fun get(): LeafReader = leaf

        override fun asIndexReader(): IndexReader = reader

        override fun close() {
            reader.close()
        }
    }

    private class MultiDocumentBatch(analyzer: Analyzer, docs: List<Document>) : DocumentBatch() {
        private val reader: IndexReader = InMemoryIndex(analyzer = analyzer).apply {
            for (doc in docs) addDocument(doc)
        }.asReader()
        private val leaf: LeafReader = reader.leaves().single().reader

        override fun get(): LeafReader = leaf

        override fun asIndexReader(): IndexReader = reader

        override fun close() {
            reader.close()
        }
    }
}

/**
 * Reports candidate monitor queries whose execution exceeded `MonitorConfiguration.slowLogLimitNs`,
 * matching Apache Lucene's `SlowLog`.
 */
public class SlowLog : Iterable<SlowLog.Entry> {
    /** Single slow-query timing entry in nanoseconds. */
    public data class Entry(
        public val queryId: String,
        public val timeNs: Long,
    )

    private val slowQueries = ArrayList<Entry>()

    /** Records execution [timeNs] for [queryId]. */
    public fun addQuery(queryId: String, timeNs: Long) {
        slowQueries.add(Entry(queryId, timeNs))
    }

    /** Appends all [entries] to this slow log. */
    public fun addAll(entries: Iterable<Entry>) {
        for (entry in entries) {
            slowQueries.add(entry)
        }
    }

    /** Immutable snapshot of recorded slow-query entries. */
    public val entries: List<Entry> get() = slowQueries.toList()

    override fun iterator(): Iterator<Entry> = slowQueries.iterator()

    override fun toString(): String = buildString {
        for (entry in slowQueries) {
            append(entry.queryId).append(" [").append(entry.timeNs).append("ns]\n")
        }
    }
}

/**
 * [QueryMatch] recording per-field token position and character offset hit spans, matching Apache
 * Lucene's `HighlightsMatch`.
 */
public class HighlightsMatch internal constructor(queryId: String) : QueryMatch(queryId) {
    /** Single match span in a field, ordered by [startPosition] then [endPosition]. */
    public data class Hit(
        public val startPosition: Int,
        public val startOffset: Int,
        public val endPosition: Int,
        public val endOffset: Int,
    ) : Comparable<Hit> {
        override fun compareTo(other: Hit): Int {
            if (startPosition != other.startPosition) return startPosition.compareTo(other.startPosition)
            return endPosition.compareTo(other.endPosition)
        }

        override fun toString(): String = "$startPosition($startOffset)->$endPosition($endOffset)"
    }

    private val fieldHits: MutableMap<String, MutableList<Hit>> = LinkedHashMap()

    /** Per-field sorted hit sets, keyed in lexicographical field order. */
    public val hits: Map<String, Set<Hit>>
        get() = fieldHits.keys.sorted().associateWith { field ->
            fieldHits.getValue(field).sorted().toCollection(LinkedHashSet())
        }

    /** Fields with at least one recorded hit, in lexicographical order. */
    public val fields: Set<String> get() = fieldHits.keys.sorted().toSet()

    /** Sorted hits for [field], or an empty collection if absent. */
    public fun getHits(field: String): Collection<Hit> = fieldHits[field]?.sorted() ?: emptyList()

    /** Total number of distinct hits across all fields. */
    public val hitCount: Int get() = hits.values.sumOf { it.size }

    internal fun addHit(field: String, startPosition: Int, endPosition: Int, startOffset: Int, endOffset: Int) {
        val list = fieldHits.getOrPut(field) { ArrayList() }
        val hit = Hit(startPosition, startOffset, endPosition, endOffset)
        if (hit !in list) list.add(hit)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HighlightsMatch) return false
        return super.equals(other) && hits == other.hits
    }

    override fun hashCode(): Int = 31 * super.hashCode() + hits.hashCode()

    override fun toString(): String = "${super.toString()}{hits=$hits}"

    public companion object {
        /** Combines [matches] under [queryId], merging their per-field hits. */
        public fun merge(queryId: String, vararg matches: HighlightsMatch): HighlightsMatch {
            val merged = HighlightsMatch(queryId)
            for (match in matches) {
                for (field in match.fields) {
                    for (hit in match.getHits(field)) {
                        merged.addHit(field, hit.startPosition, hit.endPosition, hit.startOffset, hit.endOffset)
                    }
                }
            }
            return merged
        }

        /** [MatcherFactory] recording [HighlightsMatch] token positions and character offsets via `IndexSearcher.matches`. */
        public val MATCHER: MatcherFactory<HighlightsMatch> = MatcherFactory { searcher ->
            object : CandidateMatcher<HighlightsMatch>(searcher) {
                override fun matchQuery(
                    queryId: String,
                    matchQuery: Query,
                    metadata: Map<String, String>,
                ) {
                    val maxDocs = searcher.reader.maxDoc
                    for (docId in 0 until maxDocs) {
                        val m = searcher.matches(matchQuery, docId) ?: continue
                        val hm = HighlightsMatch(queryId)
                        for (field in m.fields) {
                            for (span in m.getMatches(field).orEmpty()) {
                                hm.addHit(field, span.startPosition, span.endPosition, span.startOffset, span.endOffset)
                            }
                        }
                        addMatch(hm, docId)
                    }
                }

                override fun resolve(match1: HighlightsMatch, match2: HighlightsMatch): HighlightsMatch =
                    merge(match1.queryId, match1, match2)
            }
        }
    }
}

/**
 * Results of matching a single [Document] against queries in a [Monitor], matching Lucene's
 * `MatchingQueries`.
 */
public class MatchingQueries<T : QueryMatch> internal constructor(
    private val matchesMap: Map<String, T>,
    /** Errors thrown during candidate evaluation keyed by query ID. */
    public val errors: Map<String, Throwable>,
    /** Time in nanoseconds spent constructing the presearcher query. */
    public val queryBuildTime: Long,
    /** Time in milliseconds spent evaluating candidate queries. */
    public val searchTime: Long,
    /** Number of candidate disjuncts selected by the presearcher and executed. */
    public val queriesRun: Int,
    /** Log of queries exceeding `MonitorConfiguration.slowLogLimitNs`. */
    public val slowLog: SlowLog = SlowLog(),
) {
    /** Returns the [QueryMatch] for [queryId], or `null` if it did not match. */
    public fun matches(queryId: String): T? = matchesMap[queryId]

    /** Returns all matching query results. */
    public val matches: Collection<T> get() = matchesMap.values

    /** Number of registered queries that matched. */
    public val matchCount: Int get() = matchesMap.size
}

/**
 * Results of matching a batch of [Document]s against queries in a [Monitor], matching Lucene's
 * `MultiMatchingQueries`.
 */
public class MultiMatchingQueries<T : QueryMatch> internal constructor(
    private val matchesList: List<Map<String, T>>,
    /** Errors thrown during candidate evaluation keyed by query ID. */
    public val errors: Map<String, Throwable>,
    /** Time in nanoseconds spent constructing the presearcher query. */
    public val queryBuildTime: Long,
    /** Time in milliseconds spent evaluating candidate queries. */
    public val searchTime: Long,
    /** Number of candidate disjuncts selected by the presearcher and executed. */
    public val queriesRun: Int,
    /** Number of documents in the batch. */
    public val batchSize: Int,
    /** Log of queries exceeding `MonitorConfiguration.slowLogLimitNs`. */
    public val slowLog: SlowLog = SlowLog(),
) {
    /** Returns the [QueryMatch] for [queryId] on batch document [docId], or `null`. */
    public fun matches(queryId: String, docId: Int): T? = matchesList.getOrNull(docId)?.get(queryId)

    /** Returns all matches for batch document [docId]. */
    public fun getMatches(docId: Int): Collection<T> = matchesList[docId].values

    /** Number of queries matching batch document [docId]. */
    public fun getMatchCount(docId: Int): Int = matchesList[docId].size

    internal fun singleton(): MatchingQueries<T> {
        check(matchesList.size == 1) { "Expected singleton batch, got size ${matchesList.size}" }
        return MatchingQueries(
            matchesMap = matchesList[0],
            errors = errors,
            queryBuildTime = queryBuildTime,
            searchTime = searchTime,
            queriesRun = queriesRun,
            slowLog = slowLog,
        )
    }
}

/**
 * Wraps a [QueryMatch] with debug details explaining which presearcher query terms selected it,
 * matching Lucene's `PresearcherMatch`.
 */
public class PresearcherMatch<T : QueryMatch> internal constructor(
    /** The query ID. */
    public val queryId: String,
    /** Presearcher terms that matched the indexed query document. */
    public val presearcherMatches: String,
    /** Underlying [QueryMatch], or `null` if the candidate query did not match the batch. */
    public val queryMatch: T?,
)

/**
 * Wraps [MultiMatchingQueries] with per-query presearcher selection diagnostics produced by
 * [Monitor.debug], matching Lucene's `PresearcherMatches`.
 */
public class PresearcherMatches<T : QueryMatch> internal constructor(
    private val matchingTerms: Map<String, String>,
    /** Underlying batch match results. */
    public val matcher: MultiMatchingQueries<T>,
) {
    /** Returns presearcher diagnostic details for [queryId] on batch document [doc], or `null`. */
    public fun match(queryId: String, doc: Int): PresearcherMatch<T>? {
        val found = matchingTerms[queryId] ?: return null
        return PresearcherMatch(queryId, found, matcher.matches(queryId, doc))
    }
}

/**
 * Configuration options for [Monitor], matching Lucene's `MonitorConfiguration`.
 */
/**
 * Configuration settings for a [Monitor], matching Lucene's `MonitorConfiguration`.
 *
 * `setIndexPath(java.nio.file.Path, ...)` (JVM-only `Path`/`FSDirectory`) and `buildIndexWriter()`
 * (`Monitor` indexes candidate queries using `InMemoryIndex` rather than a file-based Lucene
 * `IndexWriter`) are intentionally omitted on pure Kotlin Multiplatform; use [setDirectoryProvider]
 * to configure storage providers.
 */
public class MonitorConfiguration(
    /** [QueryDecomposer] used when registering queries. */
    public var queryDecomposer: QueryDecomposer = QueryDecomposer(),
    /** Minimum candidate query execution time in nanoseconds before recording into [SlowLog]. */
    public var slowLogLimitNs: Long = Long.MAX_VALUE,
) {
    private var queryUpdateBufferSize: Int = 5000
    private var purgeFrequency: Long = 5L
    private var purgeFrequencyUnits: DurationUnit = DurationUnit.MINUTES
    private var querySerializer: MonitorQuerySerializer? = null
    private var readOnly: Boolean = false
    private var directoryProvider: () -> Directory = { ByteBuffersDirectory() }

    /** Returns whether the monitor is read-only. */
    public fun isReadOnly(): Boolean = readOnly

    /** Returns the configured directory supplier. */
    public fun getDirectoryProvider(): () -> Directory = directoryProvider

    /** Configures a custom [directoryProvider], [serializer], and [readOnly] flag, returning `this`. */
    public fun setDirectoryProvider(
        directoryProvider: () -> Directory,
        serializer: MonitorQuerySerializer?,
        readOnly: Boolean,
    ): MonitorConfiguration {
        this.directoryProvider = directoryProvider
        this.querySerializer = serializer
        this.readOnly = readOnly
        return this
    }

    /** Configures a custom [directoryProvider] and [serializer], returning `this`. */
    public fun setDirectoryProvider(
        directoryProvider: () -> Directory,
        serializer: MonitorQuerySerializer?,
    ): MonitorConfiguration {
        this.directoryProvider = directoryProvider
        this.querySerializer = serializer
        return this
    }

    /** Returns the configured [MonitorQuerySerializer], or `null` when none is set. */
    public fun getQuerySerializer(): MonitorQuerySerializer? = querySerializer

    /** Sets the background cache purge frequency and units, returning `this`. */
    public fun setPurgeFrequency(frequency: Long, units: DurationUnit): MonitorConfiguration {
        require(frequency >= 0L) { "purgeFrequency must be >= 0 (got: $frequency)" }
        this.purgeFrequency = frequency
        this.purgeFrequencyUnits = units
        return this
    }

    /** Returns the cache purge frequency value. */
    public fun getPurgeFrequency(): Long = purgeFrequency

    /** Returns the cache purge frequency time units. */
    public fun getPurgeFrequencyUnits(): DurationUnit = purgeFrequencyUnits

    /** Sets [queryUpdateBufferSize] and returns `this`. */
    public fun setQueryUpdateBufferSize(size: Int): MonitorConfiguration {
        require(size > 0) { "queryUpdateBufferSize must be > 0 (got: $size)" }
        this.queryUpdateBufferSize = size
        return this
    }

    /** Returns [queryUpdateBufferSize]. */
    public fun getQueryUpdateBufferSize(): Int = queryUpdateBufferSize
}

/**
 * Serializes and deserializes [MonitorQuery] instances into wire-compatible byte arrays,
 * matching Apache Lucene's `org.apache.lucene.monitor.MonitorQuerySerializer`.
 */
public interface MonitorQuerySerializer {
    /** Decodes a [MonitorQuery] from its serialized [binaryValue]. */
    public fun deserialize(binaryValue: ByteArray): MonitorQuery

    /** Encodes [query] into its serialized byte representation. */
    public fun serialize(query: MonitorQuery): ByteArray

    public companion object {
        /**
         * Builds a [MonitorQuerySerializer] backed by [parser], encoding/decoding `(id, queryString,
         * metadata)` using Lucene's `DataOutput`/`DataInput` wire format.
         */
        public fun fromParser(parser: (String) -> Query): MonitorQuerySerializer =
            object : MonitorQuerySerializer {
                override fun deserialize(binaryValue: ByteArray): MonitorQuery {
                    val input = ByteArrayDataInput(binaryValue)
                    val id = input.readString()
                    val queryString = input.readString()
                    val metaCount = input.readInt()
                    val metadata = LinkedHashMap<String, String>(metaCount)
                    for (i in 0 until metaCount) {
                        val k = input.readString()
                        val v = input.readString()
                        metadata[k] = v
                    }
                    return MonitorQuery(id, parser(queryString), queryString, metadata)
                }

                override fun serialize(query: MonitorQuery): ByteArray {
                    val queryString = requireNotNull(query.queryString) {
                        "Cannot serialize MonitorQuery without queryString: ${query.id}"
                    }
                    val out = ByteArrayDataOutput()
                    out.writeString(query.id)
                    out.writeString(queryString)
                    out.writeInt(query.metadata.size)
                    for ((k, v) in query.metadata) {
                        out.writeString(k)
                        out.writeString(v)
                    }
                    return out.toByteArray()
                }
            }
    }
}

/**
 * Listener notified with individual query execution times (in nanoseconds) during [Monitor]
 * matching, matching Apache Lucene's `org.apache.lucene.monitor.QueryTimeListener`.
 */
public fun interface QueryTimeListener {
    /** Reports that query [queryId] took [timeInNanos] nanoseconds to evaluate on a batch. */
    public fun logQueryTime(queryId: String, timeInNanos: Long)

    public companion object {
        /**
         * Wraps [factory] so every candidate query evaluated by its [CandidateMatcher] records
         * execution time in nanoseconds to [listener], matching `QueryTimeListener.timingMatcher`.
         */
        public fun <T : QueryMatch> timingMatcher(
            factory: MatcherFactory<T>,
            listener: QueryTimeListener,
        ): MatcherFactory<T> = MatcherFactory { searcher ->
            val delegate = factory.createMatcher(searcher)
            object : CandidateMatcher<T>(searcher) {
                override fun matchQuery(
                    queryId: String,
                    matchQuery: Query,
                    metadata: Map<String, String>,
                ) {
                    val mark = TimeSource.Monotonic.markNow()
                    delegate.matchQuery(queryId, matchQuery, metadata)
                    listener.logQueryTime(queryId, mark.elapsedNow().inWholeNanoseconds)
                }

                override fun resolve(match1: T, match2: T): T = delegate.resolve(match1, match2)

                override fun doFinish() {
                    copyMatches(delegate)
                }
            }
        }
    }
}

/**
 * Observer notified when registered queries are updated, deleted, or cleared on a [Monitor],
 * matching Lucene's `MonitorUpdateListener`.
 */
public interface MonitorUpdateListener {
    /** Called after [queries] are added or updated in the monitor. */
    public fun afterUpdate(queries: List<MonitorQuery>) {}

    /** Called after [queryIds] are deleted from the monitor. */
    public fun afterDelete(queryIds: List<String>) {}

    /** Called after the monitor is cleared. */
    public fun afterClear() {}

    /** Called after the monitor's query cache has been purged via [Monitor.purgeCache]. */
    public fun onPurge() {}

    /** Called if purging the monitor's query cache fails with error [t]. */
    public fun onPurgeError(t: Throwable) {}
}

/**
 * Reverse-search (percolation) engine storing registered [MonitorQuery] definitions and efficiently
 * matching incoming [Document]s against them, matching Apache Lucene's `Monitor`.
 *
 * Incoming single documents are indexed via [MemoryIndex]; multi-document batches use
 * [InMemoryIndex]. A [Presearcher] extracts representative query terms into an internal inverted
 * index so only candidate queries sharing terms with an incoming batch are executed.
 *
 * Kucene intentionally omits Lucene's package-internal `QueryIndex.DataValues` and
 * `QueryIndex.QueryCollector` types because presearcher candidate matching runs directly over an
 * `InMemoryIndex` rather than a custom two-phase `QueryIndex` collector.
 */
public class Monitor(
    private val analyzer: Analyzer = StandardAnalyzer,
    public val presearcher: Presearcher = TermFilteredPresearcher(),
    private val configuration: MonitorConfiguration = MonitorConfiguration(),
) : AutoCloseable {

    /**
     * Statistics describing the [Monitor]'s query index and cache, matching Lucene's
     * `Monitor.QueryCacheStats`.
     */
    public data class QueryCacheStats(
        public val queries: Int,
        public val cachedQueries: Int,
        public val lastPurged: Long,
    )

    private data class QueryCacheEntry(
        val queryId: String,
        val matchQuery: Query,
        val metadata: Map<String, String>,
        val presearcherDoc: Document,
    )

    private val registeredQueries = LinkedHashMap<String, MonitorQuery>()
    private val cacheEntries = ArrayList<QueryCacheEntry>()
    private val indexedTerms = HashMap<String, MutableSet<String>>()
    private val listeners = ArrayList<MonitorUpdateListener>()
    private val queryTimeListeners = ArrayList<QueryTimeListener>()
    private val createdMark = TimeSource.Monotonic.markNow()
    private var lastPurged: Long = -1L

    private val keywordAnalyzer = Analyzer { _, text ->
        if (text.isEmpty()) emptyList() else listOf(Token(text, position = 0, startOffset = 0, endOffset = text.length))
    }

    private var queryIndex = InMemoryIndex(analyzer = keywordAnalyzer)
    private var queryReader: IndexReader = queryIndex.asReader()
    private var querySearcher: IndexSearcher = IndexSearcher(queryReader)

    /** Registers [listener] to receive query index update callbacks. */
    public fun addQueryIndexUpdateListener(listener: MonitorUpdateListener) {
        listeners.add(listener)
    }

    /** Registers [listener] to receive per-query execution timing callbacks during matching. */
    public fun addQueryTimeListener(listener: QueryTimeListener) {
        queryTimeListeners.add(listener)
    }

    /** Returns current [QueryCacheStats] for this monitor's internal query index and cache. */
    public fun getQueryCacheStats(): QueryCacheStats =
        QueryCacheStats(queries = cacheEntries.size, cachedQueries = cacheEntries.size, lastPurged = lastPurged)

    /** Purges stale entries from the query index and cache and notifies listeners via [MonitorUpdateListener.onPurge]. */
    public fun purgeCache() {
        try {
            rebuildQueryIndex()
            lastPurged = maxOf(1L, createdMark.elapsedNow().inWholeNanoseconds)
            for (l in listeners) {
                l.onPurge()
            }
        } catch (t: Throwable) {
            for (l in listeners) {
                l.onPurgeError(t)
            }
            throw t
        }
    }

    /** Registers or updates [queries] in the monitor. */
    public fun register(queries: Iterable<MonitorQuery>) {
        if (configuration.isReadOnly()) {
            throw UnsupportedOperationException("Monitor is configured as read-only")
        }
        val updates = queries.toList()
        if (updates.isEmpty()) return

        val needsRebuild = updates.any { it.id in registeredQueries } ||
            updates.distinctBy { it.id }.size != updates.size

        for (mq in updates) {
            registeredQueries[mq.id] = mq
        }

        if (needsRebuild) {
            rebuildQueryIndex()
        } else {
            appendEntries(updates)
        }
        for (l in listeners) {
            l.afterUpdate(updates)
        }
    }

    /** Registers or updates [queries] in the monitor. */
    public fun register(vararg queries: MonitorQuery) {
        register(queries.toList())
    }

    /** Deletes queries matching any ID in [queryIds]. */
    public fun deleteById(queryIds: List<String>) {
        if (configuration.isReadOnly()) {
            throw UnsupportedOperationException("Monitor is configured as read-only")
        }
        if (queryIds.isEmpty()) return
        var removedAny = false
        for (id in queryIds) {
            if (registeredQueries.remove(id) != null) {
                removedAny = true
            }
        }
        if (removedAny) {
            rebuildQueryIndex()
        }
        for (l in listeners) {
            l.afterDelete(queryIds)
        }
    }

    /** Deletes queries matching any ID in [queryIds]. */
    public fun deleteById(vararg queryIds: String) {
        deleteById(queryIds.toList())
    }

    /** Removes all registered queries from this monitor. */
    public fun clear() {
        if (configuration.isReadOnly()) {
            throw UnsupportedOperationException("Monitor is configured as read-only")
        }
        registeredQueries.clear()
        rebuildQueryIndex()
        for (l in listeners) {
            l.afterClear()
        }
    }

    /** Returns the [MonitorQuery] registered under [queryId], or `null` if absent. */
    public fun getQuery(queryId: String): MonitorQuery? = registeredQueries[queryId]

    /** Returns the IDs of all registered queries. */
    public fun getQueryIds(): Set<String> = registeredQueries.keys.toSet()

    /** Returns the number of registered queries. */
    public fun getQueryCount(): Int = registeredQueries.size

    /** Returns the number of decomposed sub-queries indexed for presearcher filtering. */
    public fun getDisjunctCount(): Int = cacheEntries.size

    /** Matches a single [doc] against registered queries using [factory]. */
    public fun <T : QueryMatch> match(doc: Document, factory: MatcherFactory<T>): MatchingQueries<T> =
        match(listOf(doc), factory).singleton()

    /** Matches a batch of [docs] against registered queries using [factory]. */
    public fun <T : QueryMatch> match(
        vararg docs: Document,
        factory: MatcherFactory<T>,
    ): MultiMatchingQueries<T> = match(docs.toList(), factory)

    /** Matches a batch of [docs] against registered queries using [factory]. */
    public fun <T : QueryMatch> match(
        docs: List<Document>,
        factory: MatcherFactory<T>,
    ): MultiMatchingQueries<T> = DocumentBatch.of(analyzer, docs).use { batch ->
        match(batch, factory)
    }

    /** Matches a pre-built [batch] against registered queries using [factory] without closing [batch]. */
    public fun <T : QueryMatch> match(
        batch: DocumentBatch,
        factory: MatcherFactory<T>,
    ): MultiMatchingQueries<T> = runBatch(batch, factory, collectDebugTerms = false).first

    /** Matches a single [doc] and records presearcher selection reasons via [PresearcherMatches]. */
    public fun <T : QueryMatch> debug(doc: Document, factory: MatcherFactory<T>): PresearcherMatches<T> =
        debug(listOf(doc), factory)

    /** Matches a batch of [docs] and records presearcher selection reasons via [PresearcherMatches]. */
    public fun <T : QueryMatch> debug(
        docs: List<Document>,
        factory: MatcherFactory<T>,
    ): PresearcherMatches<T> = DocumentBatch.of(analyzer, docs).use { batch ->
        debug(batch, factory)
    }

    /** Matches a pre-built [batch] and records presearcher selection reasons without closing [batch]. */
    public fun <T : QueryMatch> debug(
        batch: DocumentBatch,
        factory: MatcherFactory<T>,
    ): PresearcherMatches<T> {
        val (matches, matchingTerms) = runBatch(batch, factory, collectDebugTerms = true)
        return PresearcherMatches(matchingTerms, matches)
    }

    private fun <T : QueryMatch> runBatch(
        batch: DocumentBatch,
        factory: MatcherFactory<T>,
        collectDebugTerms: Boolean,
    ): Pair<MultiMatchingQueries<T>, Map<String, String>> {
        val matcher = factory.createMatcher(IndexSearcher(batch.asIndexReader()))
        val buildStart = TimeSource.Monotonic.markNow()
        val presearcherQuery = presearcher.buildQuery(batch.get()) { field, term ->
            indexedTerms[field]?.contains(term) == true
        }
        val buildTimeNs = buildStart.elapsedNow().inWholeNanoseconds
        val queryTerms = if (collectDebugTerms) collectQueryTerms(presearcherQuery) else emptySet()
        val matchingTerms = if (collectDebugTerms) LinkedHashMap<String, StringBuilder>() else null
        val slowLog = SlowLog()
        var queriesRun = 0
        if (cacheEntries.isNotEmpty()) {
            val candidates = querySearcher.search(presearcherQuery, topN = cacheEntries.size)
            for (sd in candidates.scoreDocs) {
                val entry = cacheEntries[sd.docId]
                if (matchingTerms != null) {
                    val sb = matchingTerms.getOrPut(entry.queryId) { StringBuilder() }
                    for (field in entry.presearcherDoc.fields) {
                        if (field.name to field.value in queryTerms) {
                            sb.append(' ').append(field.name).append(':').append(field.value)
                        }
                    }
                }
                queriesRun++
                val qStart = TimeSource.Monotonic.markNow()
                try {
                    matcher.matchQuery(entry.queryId, entry.matchQuery, entry.metadata)
                } catch (e: Throwable) {
                    matcher.reportError(entry.queryId, e)
                }
                val elapsedNs = qStart.elapsedNow().inWholeNanoseconds
                for (qtl in queryTimeListeners) {
                    qtl.logQueryTime(entry.queryId, elapsedNs)
                }
                if (elapsedNs >= configuration.slowLogLimitNs) {
                    slowLog.addQuery(entry.queryId, elapsedNs)
                }
            }
        }
        val frozenTerms = matchingTerms?.mapValues { it.value.toString() } ?: emptyMap()
        return matcher.finish(buildTimeNs, queriesRun, slowLog) to frozenTerms
    }

    override fun close() {
        queryReader.close()
    }

    private fun appendEntries(queries: Iterable<MonitorQuery>) {
        val decomposer = configuration.queryDecomposer
        for (mq in queries) {
            for (subQuery in decomposer.decompose(mq.query)) {
                val pDoc = presearcher.indexQuery(subQuery, mq.metadata)
                cacheEntries.add(QueryCacheEntry(mq.id, subQuery, mq.metadata, pDoc))
                queryIndex.addDocument(pDoc)
                for (f in pDoc.fields) {
                    indexedTerms.getOrPut(f.name) { HashSet() }.add(f.value)
                }
            }
        }
        queryReader.close()
        queryReader = queryIndex.asReader()
        querySearcher = IndexSearcher(queryReader)
    }

    private fun rebuildQueryIndex() {
        queryReader.close()
        cacheEntries.clear()
        indexedTerms.clear()
        queryIndex = InMemoryIndex(analyzer = keywordAnalyzer)
        appendEntries(registeredQueries.values)
    }

    private fun collectQueryTerms(query: Query): Set<Pair<String, String>> {
        val result = HashSet<Pair<String, String>>()
        fun walk(q: Query) {
            when (q) {
                is TermQuery -> result.add(q.field to q.term)
                is TermInSetQuery -> for (t in q.terms) result.add(q.field to t)
                is BooleanQuery -> for (c in q.clauses) walk(c.query)
                is BoostQuery -> walk(q.query)
                is ConstantScoreQuery -> walk(q.query)
                is DisjunctionMaxQuery -> for (d in q.disjuncts) walk(d)
                else -> Unit
            }
        }
        walk(query)
        return result
    }
}

/**
 * Buffers [MonitorQuery] registrations in batches and optionally dispatches pre-indexing validation
 * or decomposition tasks through a caller-supplied [dispatch] runner before registering queries
 * into a [Monitor], matching Apache Lucene's `org.apache.lucene.monitor.ConcurrentQueryLoader`.
 *
 * Calls [flush] automatically when the batch fills and on [close]. Calling [add] after [close]
 * throws [IllegalStateException].
 */
public class ConcurrentQueryLoader(
    private val monitor: Monitor,
    batchSize: Int = DEFAULT_QUEUE_SIZE,
    private val dispatch: ((List<() -> Unit>) -> Unit)? = null,
) : AutoCloseable {
    /**
     * Compatibility constructor accepting [threads] and [queueSize] and sizing registration
     * batches to `maxOf(1, queueSize / maxOf(1, threads))`.
     */
    public constructor(
        monitor: Monitor,
        threads: Int,
        queueSize: Int = DEFAULT_QUEUE_SIZE,
    ) : this(
        monitor = monitor,
        batchSize = maxOf(1, queueSize / maxOf(1, threads)),
        dispatch = null,
    )

    private val effectiveBatchSize: Int = maxOf(1, batchSize)
    private val buffer = ArrayList<MonitorQuery>()
    private val errors = ArrayList<Throwable>()
    private var shutdown: Boolean = false

    /**
     * Enqueues [mq] into the loader buffer and flushes to [monitor] when [effectiveBatchSize]
     * entries have accumulated.
     */
    public fun add(mq: MonitorQuery) {
        if (shutdown) {
            throw IllegalStateException("ConcurrentQueryLoader has been shutdown, cannot add new queries")
        }
        buffer.add(mq)
        if (buffer.size >= effectiveBatchSize) {
            flushBatch()
        }
    }

    /** Enqueues every query in [queries] in iteration order. */
    public fun addAll(queries: Iterable<MonitorQuery>) {
        for (mq in queries) {
            add(mq)
        }
    }

    private fun flushBatch() {
        if (buffer.isEmpty()) return
        val batch = buffer.toList()
        buffer.clear()
        val taskErrors = arrayOfNulls<Throwable>(batch.size)
        val tasks: List<() -> Unit> = batch.mapIndexed { idx, mq ->
            {
                try {
                    monitor.presearcher.indexQuery(mq.query, mq.metadata)
                } catch (t: Throwable) {
                    taskErrors[idx] = t
                }
            }
        }
        try {
            if (dispatch != null) {
                dispatch(tasks)
            } else {
                tasks.forEach { it() }
            }
        } catch (t: Throwable) {
            errors.add(t)
        }
        var hadTaskError = false
        for (err in taskErrors) {
            if (err != null) {
                errors.add(err)
                hadTaskError = true
            }
        }
        if (!hadTaskError) {
            try {
                monitor.register(batch)
            } catch (t: Throwable) {
                errors.add(t)
            }
        }
    }

    override fun close() {
        if (shutdown) return
        shutdown = true
        flushBatch()
        if (errors.isNotEmpty()) {
            val first = IllegalStateException("ConcurrentQueryLoader failed while registering queries")
            for (err in errors) {
                first.addSuppressed(err)
            }
            throw first
        }
    }

    public companion object {
        /** Default internal queue capacity (`2000`), matching Lucene's `DEFAULT_QUEUE_SIZE`. */
        public const val DEFAULT_QUEUE_SIZE: Int = 2000
    }
}

/**
 * Pull-based [TokenStream] filter mirroring Apache Lucene's `SuffixingNGramTokenFilter` used by
 * [RegexpQueryHandler.wrapTermStream].
 */
private class SuffixingNGramTokenStream(
    private val input: TokenStream,
    private val suffix: String,
    private val anyToken: String,
    private val maxTokenLength: Int,
) : TokenStream(input) {
    private val termAtt = addAttribute<CharTermAttribute>()
    private val posIncAtt = addAttribute<PositionIncrementAttribute>()
    private val posLenAtt = addAttribute<PositionLengthAttribute>()
    private val offsetAtt = addAttribute<OffsetAttribute>()
    private val keywordAtt = addAttribute<KeywordAttribute>()

    private var curTerm: String? = null
    private var curGramSize: Int = 0
    private var curPos: Int = 0
    private var curPosInc: Int = 0
    private var curPosLen: Int = 1
    private var tokStart: Int = 0
    private var tokEnd: Int = 0

    private val seenSuffixes = HashSet<String>()
    private val seenInfixes = HashSet<String>()

    override fun incrementToken(): Boolean {
        while (true) {
            val active = curTerm
            if (active == null) {
                if (!input.incrementToken()) return false
                if (keywordAtt.isKeyword()) return true
                val term = termAtt.toString()
                curTerm = term
                curGramSize = term.length
                curPos = 0
                curPosInc = posIncAtt.getPositionIncrement()
                curPosLen = posLenAtt.getPositionLength()
                tokStart = offsetAtt.startOffset()
                tokEnd = offsetAtt.endOffset()
                return true
            }

            if (active.length > maxTokenLength) {
                clearAttributes()
                termAtt.append(anyToken)
                curTerm = null
                return true
            }

            if (curGramSize == 0) {
                curPos++
                curGramSize = active.length - curPos
            }
            if (curGramSize >= 0 && curPos + curGramSize <= active.length) {
                val gram = active.substring(curPos, curPos + curGramSize) + suffix
                if (curGramSize == active.length - curPos && !seenSuffixes.add(gram)) {
                    curTerm = null
                    continue
                }
                if (!seenInfixes.add(gram)) {
                    curGramSize = 0
                    continue
                }
                clearAttributes()
                termAtt.append(gram)
                posIncAtt.setPositionIncrement(curPosInc)
                curPosInc = 0
                posLenAtt.setPositionLength(curPosLen)
                offsetAtt.setOffset(tokStart, tokEnd)
                curGramSize--
                return true
            }

            curTerm = null
        }
    }

    override fun reset() {
        input.reset()
        curTerm = null
        seenInfixes.clear()
        seenSuffixes.clear()
    }

    override fun end() {
        input.end()
    }

    override fun close() {
        input.close()
    }
}
