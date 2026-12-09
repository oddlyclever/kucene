package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.automaton.Automaton
import com.oddlyclever.kucene.store.automaton.FiniteStringsIterator
import com.oddlyclever.kucene.store.automaton.Operations
import com.oddlyclever.kucene.store.automaton.Transition
import kotlin.jvm.JvmName

/**
 * Graph-aware token entry carrying explicit [positionIncrement], [positionLength], and term
 * [boost] metadata for [GraphTokenStreamFiniteStrings] and [QueryBuilder].
 */
public data class GraphToken(
    /** Normalized [Token] containing term text, linear position, and source character offsets. */
    public val token: Token,
    /** Position delta relative to the preceding token (`1` normal step, `0` stacked synonym, `> 1` gap). */
    public val positionIncrement: Int,
    /** Number of graph positions spanned by this token (`> 1` for multi-word synonyms). */
    public val positionLength: Int = token.positionLength,
    /** Multiplicative boost assigned to this token (default `1.0f`). */
    public val boost: Float = 1.0f,
) {
    public companion object {
        /**
         * Converts a linear or synonym-stacked [Token] list into [GraphToken] entries, deriving
         * each [GraphToken.positionIncrement] from successive [Token.position] differences.
         */
        public fun fromTokens(tokens: List<Token>): List<GraphToken> {
            if (tokens.isEmpty()) return emptyList()
            return List(tokens.size) { idx ->
                val tok = tokens[idx]
                val inc = if (idx == 0) tok.position + 1 else tok.position - tokens[idx - 1].position
                GraphToken(
                    token = tok,
                    positionIncrement = inc,
                    positionLength = tok.positionLength,
                    boost = 1.0f,
                )
            }
        }
    }
}

/**
 * Converts a graph token stream into a deterministic finite-state [Automaton] whose transitions
 * carry token indices and provides helpers to inspect articulation points, side paths, and finite
 * token paths.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.graph.GraphTokenStreamFiniteStrings`.
 */
public class GraphTokenStreamFiniteStrings {

    private var tokens: ArrayList<GraphToken> = ArrayList(4)
    private val det: Automaton
    private val transition: Transition = Transition()

    /**
     * Constructs a graph automaton from explicit [graphTokens].
     *
     * @throws IllegalStateException if the first token has [GraphToken.positionIncrement] `< 1`.
     */
    public constructor(graphTokens: List<GraphToken>) {
        val aut = build(graphTokens)
        this.det = Operations.removeDeadStates(
            Operations.determinize(aut, Operations.DEFAULT_DETERMINIZE_WORK_LIMIT),
        )
    }

    /**
     * Returns `true` if [state] starts multiple alternative paths reaching different destination
     * states (for example multi-word synonym `"new york"` vs `"ny"`).
     */
    public fun hasSidePath(state: Int): Boolean {
        val numT = det.initTransition(state, transition)
        if (numT <= 1) return false
        det.getNextTransition(transition)
        val dest = transition.dest
        for (i in 1 until numT) {
            det.getNextTransition(transition)
            if (dest != transition.dest) return true
        }
        return false
    }

    /** Returns the normalized [Token]s originating at [state]. */
    public fun getTokens(state: Int): List<Token> = getGraphTokens(state).map { it.token }

    /** Returns the normalized [GraphToken]s originating at [state]. */
    public fun getGraphTokens(state: Int): List<GraphToken> {
        val numT = det.initTransition(state, transition)
        val result = ArrayList<GraphToken>(numT)
        for (i in 0 until numT) {
            det.getNextTransition(transition)
            for (id in transition.min..transition.max) {
                result.add(tokens[id])
            }
        }
        return result
    }

    /** Returns the [QueryTerm]s originating at [state] bound to [field]. */
    public fun getTerms(field: String, state: Int): List<QueryTerm> =
        getGraphTokens(state).map { QueryTerm(field, it.token.term) }

    /** Returns an iterator over every finite linear [Token] path accepted by the graph. */
    public fun getFiniteStrings(): Iterator<List<Token>> = getFiniteStrings(0, -1)

    /**
     * Returns an iterator over every finite linear [Token] path starting at [startState] and ending
     * at [endState] (or any accepting state when `endState == -1`).
     */
    public fun getFiniteStrings(startState: Int, endState: Int): Iterator<List<Token>> {
        val graphPaths = getFiniteGraphPaths(startState, endState)
        return object : Iterator<List<Token>> {
            override fun hasNext(): Boolean = graphPaths.hasNext()

            override fun next(): List<Token> {
                val path = graphPaths.next()
                var pos = -1
                return path.map { gt ->
                    pos += gt.positionIncrement
                    gt.token.copy(position = pos, positionLength = gt.positionLength)
                }
            }
        }
    }

    /**
     * Returns an iterator over every finite linear [GraphToken] path starting at [startState] and
     * ending at [endState] (or any accepting state when `endState == -1`).
     */
    public fun getFiniteGraphPaths(
        startState: Int = 0,
        endState: Int = -1,
    ): Iterator<List<GraphToken>> {
        val it = FiniteStringsIterator(det, startState, endState)
        return object : Iterator<List<GraphToken>> {
            private var current: IntArray? = null
            private var finished = false

            override fun hasNext(): Boolean {
                if (!finished && current == null) {
                    current = it.next()
                    if (current == null) {
                        finished = true
                    }
                }
                return current != null
            }

            override fun next(): List<GraphToken> {
                if (current == null && !hasNext()) {
                    throw NoSuchElementException("No remaining finite paths")
                }
                val ids = current!!
                current = null
                return List(ids.size) { idx -> tokens[ids[idx]] }
            }
        }
    }

    /**
     * Returns the articulation points (cut vertices) of the graph in forward traversal order,
     * partitioning alternative multi-word side paths cleanly from surrounding positions.
     */
    public fun articulationPoints(): IntArray {
        val numStates = det.getNumStates()
        if (numStates == 0) return IntArray(0)

        val undirect = Automaton.Builder()
        undirect.copy(det)
        for (i in 0 until numStates) {
            val numT = det.initTransition(i, transition)
            for (j in 0 until numT) {
                det.getNextTransition(transition)
                undirect.addTransition(transition.dest, i, transition.min)
            }
        }

        val visited = BooleanArray(numStates)
        val depth = IntArray(numStates)
        val low = IntArray(numStates)
        val parent = IntArray(numStates) { -1 }
        val points = ArrayList<Int>()
        articulationPointsRecurse(undirect.finish(), 0, 0, depth, low, parent, visited, points)
        return IntArray(points.size) { idx -> points[points.size - 1 - idx] }
    }

    private fun build(input: List<GraphToken>): Automaton {
        val builder = Automaton.Builder()
        var pos = -1
        var prevIncr = 1
        var state = -1
        var gap = 0

        for (raw in input) {
            val currentIncr = raw.positionIncrement
            if (pos == -1 && currentIncr < 1) {
                throw IllegalStateException(
                    "Malformed TokenStream, start token can't have increment less than 1",
                )
            }
            if (currentIncr == 0) {
                if (gap > 0) {
                    pos -= gap
                }
            } else {
                pos++
                gap = currentIncr - 1
            }

            val endPos = pos + raw.positionLength + gap
            while (state < endPos) {
                state = builder.createState()
            }

            val id = tokens.size
            val normalizedIncr = if (currentIncr == 0) prevIncr else currentIncr
            tokens.add(
                raw.copy(
                    token = raw.token.copy(positionLength = 1),
                    positionIncrement = normalizedIncr,
                    positionLength = 1,
                ),
            )
            builder.addTransition(pos, endPos, id)
            pos += gap

            if (currentIncr > 0) {
                prevIncr = currentIncr
            }
        }

        if (state != -1) {
            builder.setAccept(state, true)
        }
        return builder.finish()
    }

    private fun articulationPointsRecurse(
        a: Automaton,
        state: Int,
        d: Int,
        depth: IntArray,
        low: IntArray,
        parent: IntArray,
        visited: BooleanArray,
        points: MutableList<Int>,
    ) {
        visited[state] = true
        depth[state] = d
        low[state] = d
        var childCount = 0
        var isArticulation = false
        val t = Transition()
        val numT = a.initTransition(state, t)
        for (i in 0 until numT) {
            a.getNextTransition(t)
            val dest = t.dest
            if (!visited[dest]) {
                parent[dest] = state
                if (d < MAX_RECURSION_LEVEL) {
                    articulationPointsRecurse(a, dest, d + 1, depth, low, parent, visited, points)
                } else {
                    throw IllegalArgumentException(
                        "Exceeded maximum recursion level during graph analysis",
                    )
                }
                childCount++
                if (low[dest] >= depth[state]) {
                    isArticulation = true
                }
                low[state] = minOf(low[state], low[dest])
            } else if (dest != parent[state]) {
                low[state] = minOf(low[state], depth[dest])
            }
        }
        if ((parent[state] != -1 && isArticulation) || (parent[state] == -1 && childCount > 1)) {
            points.add(state)
        }
    }

    public companion object {
        private const val MAX_RECURSION_LEVEL: Int = 1000

        /**
         * Builds a [GraphTokenStreamFiniteStrings] instance from a [tokens] list, deriving
         * position increments from successive [Token.position] values.
         */
        public fun fromTokens(tokens: List<Token>): GraphTokenStreamFiniteStrings =
            GraphTokenStreamFiniteStrings(GraphToken.fromTokens(tokens))
    }
}

/**
 * Creates structured [Query] trees by running query text through an [Analyzer] chain (supporting
 * single terms, boolean disjunctions/conjunctions, minimum-should-match clauses, sloppy phrases,
 * stacked synonyms, and multi-word graph synonym paths).
 *
 * Ports Apache Lucene's `org.apache.lucene.util.QueryBuilder`.
 */
public open class QueryBuilder(
    /** The [Analyzer] used to tokenize query text. */
    public var analyzer: Analyzer,
) {
    /** Wraps an indexed term string and its multiplicative boost (`1.0f` by default). */
    public data class TermAndBoost(
        /** Indexed term text. */
        public val term: String,
        /** Boost associated with [term]. */
        public val boost: Float = 1.0f,
    )

    /** When `true` (default), position increments (such as stop-word holes) shape phrase offsets. */
    public var enablePositionIncrements: Boolean = true

    /** When `true` (default), multi-position graph tokens are expanded via [GraphTokenStreamFiniteStrings]. */
    public var enableGraphQueries: Boolean = true

    /**
     * When `true`, multi-term synonym side paths inside non-quoted graph boolean queries expand into
     * phrase queries rather than MUST conjunctions.
     */
    public var autoGenerateMultiTermSynonymsPhraseQuery: Boolean = false

    /**
     * Creates a boolean (or single-term / graph) query by analyzing [queryText] on [field],
     * connecting top-level positions with [operator] (`[Occur.Should]` or `[Occur.Must]`).
     *
     * @throws IllegalArgumentException if [operator] is neither [Occur.Should] nor [Occur.Must].
     */
    public fun createBooleanQuery(
        field: String,
        queryText: String,
        operator: Occur = Occur.Should,
    ): Query? {
        require(operator == Occur.Should || operator == Occur.Must) {
            "invalid operator: only Should or Must are allowed"
        }
        return createFieldQuery(analyzer, operator, field, queryText, quoted = false, phraseSlop = 0)
    }

    /**
     * Creates a phrase (or single-term / multi-phrase / graph-phrase) query by analyzing
     * [queryText] on [field] with allowed slop [phraseSlop].
     */
    public fun createPhraseQuery(
        field: String,
        queryText: String,
        phraseSlop: Int = 0,
    ): Query? = createFieldQuery(analyzer, Occur.Must, field, queryText, quoted = true, phraseSlop = phraseSlop)

    /**
     * Creates a query from [queryText] on [field] requiring at least `floor(fraction * clauses.size)`
     * optional clauses to match (`fraction` in `0.0f..1.0f`).
     *
     * @throws IllegalArgumentException if [fraction] is `NaN` or outside `0.0f..1.0f`.
     */
    public fun createMinShouldMatchQuery(
        field: String,
        queryText: String,
        fraction: Float,
    ): Query? {
        require(!fraction.isNaN() && fraction >= 0f && fraction <= 1f) {
            "fraction should be >= 0 and <= 1"
        }
        if (fraction == 1f) {
            return createBooleanQuery(field, queryText, Occur.Must)
        }
        val query = createFieldQuery(analyzer, Occur.Should, field, queryText, quoted = false, phraseSlop = 0)
        return if (query is BooleanQuery) {
            addMinShouldMatchToBoolean(query, fraction)
        } else {
            query
        }
    }

    private fun addMinShouldMatchToBoolean(query: BooleanQuery, fraction: Float): BooleanQuery =
        newBooleanQuery(
            clauses = query.clauses,
            minimumNumberShouldMatch = (fraction * query.clauses.size).toInt(),
        )

    /**
     * Builds a field query over an already-tokenized [tokens] list without invoking [analyzer].
     */
    public fun createFieldQuery(
        tokens: List<Token>,
        operator: Occur,
        field: String,
        quoted: Boolean,
        phraseSlop: Int,
    ): Query? = createFieldQuery(
        graphTokens = GraphToken.fromTokens(tokens),
        operator = operator,
        field = field,
        quoted = quoted,
        phraseSlop = phraseSlop,
    )

    /**
     * Builds a field query over explicit [graphTokens] without invoking [analyzer].
     */
    @JvmName("createGraphFieldQuery")
    public fun createFieldQuery(
        graphTokens: List<GraphToken>,
        operator: Occur,
        field: String,
        quoted: Boolean,
        phraseSlop: Int,
    ): Query? {
        require(operator == Occur.Should || operator == Occur.Must) {
            "invalid operator: only Should or Must are allowed"
        }
        if (graphTokens.isEmpty()) return null

        var numTokens = 0
        var positionCount = 0
        var hasSynonyms = false
        var isGraph = false

        for (tok in graphTokens) {
            numTokens++
            val positionIncrement = tok.positionIncrement
            if (positionIncrement != 0) {
                positionCount += positionIncrement
            } else {
                hasSynonyms = true
            }
            if (enableGraphQueries && tok.positionLength > 1) {
                isGraph = true
            }
        }

        if (numTokens == 0) {
            return null
        } else if (numTokens == 1) {
            return analyzeTerm(field, graphTokens)
        } else if (isGraph) {
            return if (quoted) {
                analyzeGraphPhrase(graphTokens, field, phraseSlop)
            } else {
                analyzeGraphBoolean(field, graphTokens, operator)
            }
        } else if (quoted && positionCount > 1) {
            return if (hasSynonyms) {
                analyzeMultiPhrase(field, graphTokens, phraseSlop)
            } else {
                analyzePhrase(field, graphTokens, phraseSlop)
            }
        } else {
            return if (positionCount == 1) {
                analyzeBoolean(field, graphTokens)
            } else {
                analyzeMultiBoolean(field, graphTokens, operator)
            }
        }
    }

    /** Expert extension point: analyzes [queryText] with [analyzer] and delegates to [createFieldQuery]. */
    protected open fun createFieldQuery(
        analyzer: Analyzer,
        operator: Occur,
        field: String,
        queryText: String,
        quoted: Boolean,
        phraseSlop: Int,
    ): Query? {
        require(operator == Occur.Should || operator == Occur.Must) {
            "invalid operator: only Should or Must are allowed"
        }
        val tokens = analyzer.tokenize(field, queryText)
        return createFieldQuery(tokens, operator, field, quoted, phraseSlop)
    }

    /** Builds a query for a single-token stream [tokens]. */
    protected open fun analyzeTerm(field: String, tokens: List<GraphToken>): Query {
        val tok = tokens[0]
        return newTermQuery(field, tok.token.term, tok.boost)
    }

    /** Builds a synonym query for a single-position multi-token stream [tokens]. */
    protected open fun analyzeBoolean(field: String, tokens: List<GraphToken>): Query =
        newSynonymQuery(field, tokens.map { TermAndBoost(it.token.term, it.boost) })

    /** Builds a multi-position [BooleanQuery] over linear/synonym [tokens] using [operator]. */
    protected open fun analyzeMultiBoolean(
        field: String,
        tokens: List<GraphToken>,
        operator: Occur,
    ): Query {
        val clauses = ArrayList<BooleanClause>()
        val currentQuery = ArrayList<TermAndBoost>()
        for (tok in tokens) {
            if (tok.positionIncrement != 0) {
                addPositionGroup(field, clauses, currentQuery, operator)
                currentQuery.clear()
            }
            currentQuery.add(TermAndBoost(tok.token.term, tok.boost))
        }
        addPositionGroup(field, clauses, currentQuery, operator)
        return newBooleanQuery(clauses)
    }

    private fun addPositionGroup(
        field: String,
        clauses: MutableList<BooleanClause>,
        current: List<TermAndBoost>,
        operator: Occur,
    ) {
        if (current.isEmpty()) return
        val q = if (current.size == 1) {
            newTermQuery(field, current[0].term, current[0].boost)
        } else {
            newSynonymQuery(field, current)
        }
        clauses.add(BooleanClause(q, operator))
    }

    /** Builds a [PhraseQuery] (optionally boosted) from a synonym-free multi-position stream. */
    protected open fun analyzePhrase(
        field: String,
        tokens: List<GraphToken>,
        slop: Int,
    ): Query {
        val terms = ArrayList<String>(tokens.size)
        val positions = ArrayList<Int>(tokens.size)
        var position = -1
        var phraseBoost = 1.0f
        for (tok in tokens) {
            position += if (enablePositionIncrements) tok.positionIncrement else 1
            terms.add(tok.token.term)
            positions.add(position)
            phraseBoost *= tok.boost
        }
        val query = newPhraseQuery(field, terms, positions, slop)
        return if (phraseBoost == 1.0f) query else BoostQuery(query, phraseBoost)
    }

    /** Builds a [MultiPhraseQuery] from a multi-position stream containing synonyms (`posInc == 0`). */
    protected open fun analyzeMultiPhrase(
        field: String,
        tokens: List<GraphToken>,
        slop: Int,
    ): Query {
        val termArrays = ArrayList<List<String>>()
        val positions = ArrayList<Int>()
        var position = -1
        var multiTerms = ArrayList<String>()

        for (tok in tokens) {
            val positionIncrement = tok.positionIncrement
            if (positionIncrement > 0 && multiTerms.isNotEmpty()) {
                termArrays.add(multiTerms)
                positions.add(if (enablePositionIncrements) position else positions.size)
                multiTerms = ArrayList()
            }
            position += positionIncrement
            multiTerms.add(tok.token.term)
        }
        if (multiTerms.isNotEmpty()) {
            termArrays.add(multiTerms)
            positions.add(if (enablePositionIncrements) position else positions.size)
        }
        return newMultiPhraseQuery(field, termArrays, positions, slop)
    }

    /**
     * Builds a boolean query from a graph token stream by splitting it at its articulation points
     * and expanding side-path subgraphs.
     */
    protected open fun analyzeGraphBoolean(
        field: String,
        tokens: List<GraphToken>,
        operator: Occur,
    ): Query {
        val graph = GraphTokenStreamFiniteStrings(tokens)
        val clauses = ArrayList<BooleanClause>()
        val articulationPoints = graph.articulationPoints()
        var lastState = 0

        for (i in 0..articulationPoints.size) {
            val start = lastState
            val end = if (i < articulationPoints.size) articulationPoints[i] else -1
            lastState = end

            val positionalQuery: Query? = if (graph.hasSidePath(start)) {
                val sidePathsIterator = graph.getFiniteGraphPaths(start, end)
                val queries = object : Iterator<Query> {
                    private var nextQuery: Query? = null

                    override fun hasNext(): Boolean {
                        while (nextQuery == null && sidePathsIterator.hasNext()) {
                            val sidePath = sidePathsIterator.next()
                            nextQuery = createFieldQuery(
                                graphTokens = sidePath,
                                operator = Occur.Must,
                                field = field,
                                quoted = autoGenerateMultiTermSynonymsPhraseQuery,
                                phraseSlop = 0,
                            )
                        }
                        return nextQuery != null
                    }

                    override fun next(): Query {
                        if (!hasNext()) throw NoSuchElementException()
                        val q = nextQuery!!
                        nextQuery = null
                        return q
                    }
                }
                newGraphSynonymQuery(queries)
            } else {
                val attributes = graph.getGraphTokens(start)
                check(attributes.isNotEmpty())
                if (attributes.size == 1) {
                    newTermQuery(field, attributes[0].token.term, attributes[0].boost)
                } else {
                    newSynonymQuery(field, attributes.map { TermAndBoost(it.token.term, it.boost) })
                }
            }
            if (positionalQuery != null) {
                clauses.add(BooleanClause(positionalQuery, operator))
            }
        }
        return newBooleanQuery(clauses)
    }

    /** Builds a disjunctive phrase query over every finite path extracted from a graph token stream. */
    protected open fun analyzeGraphPhrase(
        tokens: List<GraphToken>,
        field: String,
        phraseSlop: Int,
    ): Query {
        val graph = GraphTokenStreamFiniteStrings(tokens)
        val clauses = ArrayList<BooleanClause>()
        val it = graph.getFiniteGraphPaths()
        while (it.hasNext()) {
            val q = createFieldQuery(
                graphTokens = it.next(),
                operator = Occur.Must,
                field = field,
                quoted = true,
                phraseSlop = phraseSlop,
            )
            if (q != null) {
                clauses.add(BooleanClause(q, Occur.Should))
            }
        }
        return newBooleanQuery(clauses)
    }

    /** Subclass factory hook returning a [TermQuery] or [BoostQuery] when `boost != 1.0f`. */
    protected open fun newTermQuery(
        field: String,
        term: String,
        boost: Float = 1.0f,
    ): Query {
        val q = TermQuery(field, term)
        return if (boost == 1.0f) q else BoostQuery(q, boost)
    }

    /** Subclass factory hook building a [SynonymQuery] from [terms]. */
    protected open fun newSynonymQuery(
        field: String,
        terms: List<TermAndBoost>,
    ): Query {
        val termBoosts = LinkedHashMap<String, Float>()
        for (t in terms) {
            termBoosts[t.term] = t.boost
        }
        return SynonymQuery(field, termBoosts)
    }

    /** Subclass factory hook combining graph side-path subqueries, unwrapping single-clause graphs. */
    protected open fun newGraphSynonymQuery(queries: Iterator<Query>): Query {
        val clauses = ArrayList<BooleanClause>()
        while (queries.hasNext()) {
            clauses.add(BooleanClause(queries.next(), Occur.Should))
        }
        return if (clauses.size == 1) clauses[0].query else newBooleanQuery(clauses)
    }

    /** Subclass factory hook constructing a [BooleanQuery]. */
    protected open fun newBooleanQuery(
        clauses: List<BooleanClause>,
        minimumNumberShouldMatch: Int = 0,
    ): BooleanQuery = BooleanQuery(clauses = clauses, minimumNumberShouldMatch = minimumNumberShouldMatch)

    /** Subclass factory hook constructing a [PhraseQuery]. */
    protected open fun newPhraseQuery(
        field: String,
        terms: List<String>,
        positions: List<Int>,
        slop: Int,
    ): PhraseQuery = PhraseQuery(field = field, terms = terms, slop = slop, positions = positions)

    /** Subclass factory hook constructing a [MultiPhraseQuery]. */
    protected open fun newMultiPhraseQuery(
        field: String,
        termArrays: List<List<String>>,
        positions: List<Int>,
        slop: Int,
    ): MultiPhraseQuery = MultiPhraseQuery(field = field, termArrays = termArrays, slop = slop, positions = positions)
}
