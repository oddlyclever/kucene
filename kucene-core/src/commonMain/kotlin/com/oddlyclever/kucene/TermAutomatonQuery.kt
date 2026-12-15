package com.oddlyclever.kucene

/**
 * A proximity [Query] defined as an automaton whose transitions are whole indexed terms in [field]
 * (or [addAnyTransition] matching any indexed term at that position), matching Apache Lucene's
 * sandbox `TermAutomatonQuery`.
 *
 * Build the NFA using [createState], [setAccept], [addTransition], and [addAnyTransition], then
 * call [finish] before executing or calling [rewrite] / [toDot]. State `0` is always the initial
 * state; leading or trailing `ANY` transitions and empty-string acceptance are rejected in [finish].
 */
public class TermAutomatonQuery(
    /** Field searched by this automaton query. */
    public val field: String,
) : Query {
    /** Scores the automaton's matches with the boost folded into the similarity weight. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, 1f, searcher.withFoldedBoost(boost) { searcher.scoreTermAutomaton(this) })



    private val nfaAccept = ArrayList<Boolean>()
    private val nfaTransitions = ArrayList<RawTransition>()
    private val termToId = HashMap<String?, Int>()
    private val idToTermList = ArrayList<String?>()

    internal var anyTermId: Int = -1
        private set
    internal var dfa: CompiledDfa? = null
        private set

    internal val idToTerm: List<String?>
        get() = idToTermList

    /** Creates and returns a new NFA state ID; the first state created is always initial state `0`. */
    public fun createState(): Int {
        checkUnfinished()
        val id = nfaAccept.size
        nfaAccept.add(false)
        return id
    }

    /** Marks [state] as accepting or non-accepting. */
    public fun setAccept(state: Int, accept: Boolean) {
        checkUnfinished()
        require(state in nfaAccept.indices) { "invalid state $state (numStates=${nfaAccept.size})" }
        nfaAccept[state] = accept
    }

    /** Adds a transition from [source] to [dest] labeled by [term]. */
    public fun addTransition(source: Int, dest: Int, term: String) {
        checkUnfinished()
        require(source in nfaAccept.indices) { "invalid source state $source" }
        require(dest in nfaAccept.indices) { "invalid dest state $dest" }
        nfaTransitions.add(RawTransition(source, dest, getTermId(term)))
    }

    /** Adds a wildcard transition from [source] to [dest] matching any single term at that position. */
    public fun addAnyTransition(source: Int, dest: Int) {
        checkUnfinished()
        require(source in nfaAccept.indices) { "invalid source state $source" }
        require(dest in nfaAccept.indices) { "invalid dest state $dest" }
        nfaTransitions.add(RawTransition(source, dest, getTermId(null)))
    }

    /** Returns `true` if [finish] has already been called. */
    public fun isFinished(): Boolean = dfa != null

    /**
     * Determinizes and compacts the automaton, enforcing Lucene's structural invariants: no leading
     * or trailing `ANY` transitions, no empty-string acceptance, and work bounded by
     * [determinizeWorkLimit].
     */
    public fun finish(determinizeWorkLimit: Int = DEFAULT_DETERMINIZE_WORK_LIMIT) {
        checkUnfinished()
        require(determinizeWorkLimit > 0) { "determinizeWorkLimit must be > 0, got $determinizeWorkLimit" }

        if (nfaAccept.isEmpty()) {
            dfa = CompiledDfa.EMPTY
            return
        }

        val expanded = if (anyTermId == -1) {
            nfaTransitions
        } else {
            for (t in nfaTransitions) {
                if (t.termId == anyTermId && t.source == 0) {
                    throw IllegalStateException("automaton cannot lead with an ANY transition")
                }
                if (t.termId == anyTermId && nfaAccept[t.dest]) {
                    throw IllegalStateException("automaton cannot end with an ANY transition")
                }
            }
            val termCount = idToTermList.size
            val out = ArrayList<RawTransition>(nfaTransitions.size + termCount)
            for (t in nfaTransitions) {
                if (t.termId == anyTermId) {
                    for (id in 0 until termCount) {
                        out.add(RawTransition(t.source, t.dest, id))
                    }
                } else {
                    out.add(t)
                }
            }
            out
        }

        val nfaAdj = Array<HashMap<Int, MutableSet<Int>>>(nfaAccept.size) { HashMap() }
        for (t in expanded) {
            nfaAdj[t.source].getOrPut(t.termId) { HashSet() }.add(t.dest)
        }

        val determinized = determinize(nfaAdj, determinizeWorkLimit)
        val compacted = removeDeadStates(determinized)

        if (compacted.numStates > 0 && compacted.isAccept(0)) {
            throw IllegalStateException("cannot accept the empty string")
        }
        dfa = compacted
    }

    /**
     * Simplifies finished linear automata into [MatchNoDocsQuery], [TermQuery], [PhraseQuery], or
     * [MultiPhraseQuery] when equivalent, returning `this` for branching or cyclic automata.
     */
    public fun rewrite(): Query {
        val det = requireFinished()
        if (det.numStates == 0) return MatchNoDocsQuery

        // Singleton 1-term check matches Lucene's Operations.getSingleton(det) when length == 1.
        val rootTrans = det.transitions(0)
        if (rootTrans.size == 1) {
            val only = rootTrans[0]
            if (only.termId != anyTermId && det.isAccept(only.dest) && det.transitions(only.dest).isEmpty()) {
                return TermQuery(field, idToTermList[only.termId]!!)
            }
        }

        val mpqTerms = ArrayList<List<String>>()
        val mpqPositions = ArrayList<Int>()
        val pqTerms = ArrayList<String>()
        val pqPositions = ArrayList<Int>()
        var mpqValid = true
        var pqValid = true

        var state = 0
        var pos = 0
        val visited = BooleanArray(det.numStates)
        while (true) {
            if (visited[state]) {
                mpqValid = false
                pqValid = false
                break
            }
            visited[state] = true
            val trans = det.transitions(state)
            if (trans.isEmpty()) {
                if (!det.isAccept(state)) {
                    mpqValid = false
                    pqValid = false
                }
                break
            } else if (det.isAccept(state)) {
                mpqValid = false
                pqValid = false
                break
            }

            val dest = trans[0].dest
            var allSameDest = true
            var matchesAny = false
            for (i in trans.indices) {
                val t = trans[i]
                if (t.dest != dest) {
                    allSameDest = false
                    break
                }
                if (t.termId == anyTermId) {
                    matchesAny = true
                }
            }
            if (!allSameDest) {
                mpqValid = false
                pqValid = false
                break
            }

            if (!matchesAny) {
                val slotTerms = ArrayList<String>(trans.size)
                for (t in trans) {
                    slotTerms.add(idToTermList[t.termId]!!)
                }
                mpqTerms.add(slotTerms)
                mpqPositions.add(pos)
                if (pqValid) {
                    if (slotTerms.size == 1) {
                        pqTerms.add(slotTerms[0])
                        pqPositions.add(pos)
                    } else {
                        pqValid = false
                    }
                }
            }

            state = dest
            pos++
        }

        if (pqValid && pqTerms.isNotEmpty()) {
            return PhraseQuery(field, pqTerms, slop = 0, positions = pqPositions)
        }
        if (mpqValid && mpqTerms.isNotEmpty()) {
            return MultiPhraseQuery(field, mpqTerms, slop = 0, positions = mpqPositions)
        }
        return this
    }

    /** Returns the Graphviz DOT representation of the determinized automaton. */
    public fun toDot(): String {
        val det = requireFinished()
        val sb = StringBuilder()
        sb.append("digraph Automaton {\n")
        sb.append("  rankdir = LR\n")
        if (det.numStates > 0) {
            sb.append("  initial [shape=plaintext,label=\"0\"]\n")
            sb.append("  initial -> 0\n")
        }
        for (state in 0 until det.numStates) {
            sb.append("  ").append(state)
            if (det.isAccept(state)) {
                sb.append(" [shape=doublecircle,label=\"").append(state).append("\"]\n")
            } else {
                sb.append(" [shape=circle,label=\"").append(state).append("\"]\n")
            }
            for (t in det.transitions(state)) {
                sb.append("  ").append(state).append(" -> ").append(t.dest).append(" [label=\"")
                if (t.termId == anyTermId) {
                    sb.append('*')
                } else {
                    sb.append(idToTermList[t.termId])
                }
                sb.append("\"]\n")
            }
        }
        sb.append('}')
        return sb.toString()
    }

    /** Returns all concrete (non-wildcard) terms referenced by this automaton. */
    public fun terms(): Set<String> {
        val out = HashSet<String>(idToTermList.size)
        for (t in idToTermList) {
            if (t != null) out.add(t)
        }
        return out
    }

    override fun equals(other: Any?): Boolean {
        if (other !is TermAutomatonQuery) return false
        requireFinished()
        other.requireFinished()
        return this === other
    }

    override fun hashCode(): Int {
        requireFinished()
        return this.toString().hashCode() * 31 + field.hashCode()
    }

    override fun toString(): String {
        val det = dfa
        return if (det != null) {
            "TermAutomatonQuery(field=$field numStates=${det.numStates})"
        } else {
            "TermAutomatonQuery(field=$field)"
        }
    }

    private fun checkUnfinished() {
        check(dfa == null) { "TermAutomatonQuery is already finished" }
    }

    internal fun requireFinished(): CompiledDfa =
        dfa ?: throw IllegalStateException("Call finish first on: $this")

    private fun getTermId(term: String?): Int {
        val existing = termToId[term]
        if (existing != null) return existing
        val id = idToTermList.size
        termToId[term] = id
        idToTermList.add(term)
        if (term == null) anyTermId = id
        return id
    }

    private fun determinize(nfaAdj: Array<HashMap<Int, MutableSet<Int>>>, workLimit: Int): CompiledDfa {
        val stateMap = HashMap<IntSetKey, Int>()
        val queue = ArrayDeque<Pair<Int, IntArray>>()
        val start = IntSetKey(intArrayOf(0))
        stateMap[start] = 0
        queue.addLast(0 to start.states)

        val dfaAccept = ArrayList<Boolean>()
        val dfaTrans = ArrayList<List<DfaTransition>>()
        var work = 0

        while (queue.isNotEmpty()) {
            val (stateId, subset) = queue.removeFirst()
            while (dfaAccept.size <= stateId) {
                dfaAccept.add(false)
                dfaTrans.add(emptyList())
            }
            dfaAccept[stateId] = subset.any { nfaAccept[it] }

            val grouped = HashMap<Int, MutableSet<Int>>()
            for (nfaState in subset) {
                for ((termId, dests) in nfaAdj[nfaState]) {
                    grouped.getOrPut(termId) { HashSet() }.addAll(dests)
                }
            }
            if (grouped.isEmpty()) continue

            val sortedTermIds = grouped.keys.sorted()
            val outgoing = ArrayList<DfaTransition>(sortedTermIds.size)
            for (termId in sortedTermIds) {
                val destArr = grouped.getValue(termId).toIntArray().also { it.sort() }
                work += destArr.size
                if (work > workLimit) {
                    throw IllegalStateException("Determinizing automaton exceeded work limit ($workLimit)")
                }
                val key = IntSetKey(destArr)
                var destId = stateMap[key]
                if (destId == null) {
                    destId = stateMap.size
                    stateMap[key] = destId
                    queue.addLast(destId to destArr)
                }
                outgoing.add(DfaTransition(termId, destId))
            }
            dfaTrans[stateId] = outgoing
        }

        return CompiledDfa(
            numStates = dfaAccept.size,
            accept = BooleanArray(dfaAccept.size) { dfaAccept[it] },
            outgoing = Array(dfaTrans.size) { dfaTrans[it] },
        )
    }

    private fun removeDeadStates(raw: CompiledDfa): CompiledDfa {
        if (raw.numStates == 0) return CompiledDfa.EMPTY
        val rev = Array(raw.numStates) { ArrayList<Int>() }
        for (s in 0 until raw.numStates) {
            for (t in raw.transitions(s)) {
                rev[t.dest].add(s)
            }
        }
        val live = BooleanArray(raw.numStates)
        val queue = ArrayDeque<Int>()
        for (s in 0 until raw.numStates) {
            if (raw.isAccept(s)) {
                live[s] = true
                queue.addLast(s)
            }
        }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (prev in rev[cur]) {
                if (!live[prev]) {
                    live[prev] = true
                    queue.addLast(prev)
                }
            }
        }
        if (!live[0]) return CompiledDfa.EMPTY

        val remap = IntArray(raw.numStates) { -1 }
        var nextId = 0
        for (s in 0 until raw.numStates) {
            if (live[s]) remap[s] = nextId++
        }

        val accept = BooleanArray(nextId)
        val outgoing = Array<List<DfaTransition>>(nextId) { emptyList() }
        for (s in 0 until raw.numStates) {
            val newS = remap[s]
            if (newS == -1) continue
            accept[newS] = raw.isAccept(s)
            val filtered = ArrayList<DfaTransition>()
            for (t in raw.transitions(s)) {
                val newD = remap[t.dest]
                if (newD != -1) filtered.add(DfaTransition(t.termId, newD))
            }
            outgoing[newS] = filtered
        }
        return CompiledDfa(nextId, accept, outgoing)
    }

    private data class RawTransition(val source: Int, val dest: Int, val termId: Int)

    internal data class DfaTransition(val termId: Int, val dest: Int)

    internal class CompiledDfa(
        val numStates: Int,
        private val accept: BooleanArray,
        private val outgoing: Array<List<DfaTransition>>,
    ) {
        fun isAccept(state: Int): Boolean = accept[state]

        fun transitions(state: Int): List<DfaTransition> = outgoing[state]

        fun step(state: Int, termId: Int): Int {
            val trans = outgoing[state]
            var lo = 0
            var hi = trans.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val tid = trans[mid].termId
                when {
                    tid < termId -> lo = mid + 1
                    tid > termId -> hi = mid - 1
                    else -> return trans[mid].dest
                }
            }
            return -1
        }

        companion object {
            val EMPTY = CompiledDfa(0, BooleanArray(0), emptyArray())
        }
    }

    private class IntSetKey(val states: IntArray) {
        private val hash = states.contentHashCode()
        override fun hashCode(): Int = hash
        override fun equals(other: Any?): Boolean =
            other is IntSetKey && states.contentEquals(other.states)
    }

    public companion object {
        /** Default maximum determinization work budget, matching Lucene's `DEFAULT_DETERMINIZE_WORK_LIMIT`. */
        public const val DEFAULT_DETERMINIZE_WORK_LIMIT: Int = 10_000
    }
}

/**
 * Converts a sequence of [Token]s (including [Token.positionLength] graph arcs and `*` wildcard
 * tokens) into a finished [TermAutomatonQuery], matching Apache Lucene's
 * `TokenStreamToTermAutomatonQuery`.
 */
public class TokenStreamToTermAutomatonQuery(
    /**
     * Whether to reject position gaps (`posInc > 1`) with an error instead of collapsing them,
     * `true` by default.
     */
    public var preservePositionIncrements: Boolean = true,
) {
    /**
     * Builds and finishes a [TermAutomatonQuery] on [field] from the token graph in [tokens].
     * Tokens whose [Token.term] is `"*"` become `ANY` transitions; gaps (`posInc > 1`) throw
     * [IllegalArgumentException] when [preservePositionIncrements] is `true`.
     */
    public fun toQuery(field: String, tokens: List<Token>): TermAutomatonQuery {
        val query = TermAutomatonQuery(field)
        var prevRawPos = -1
        var pos = -1
        var state = -1

        for (token in tokens) {
            var posInc = token.position - prevRawPos
            prevRawPos = token.position
            require(posInc >= 0) { "token positions must be non-decreasing (saw posInc=$posInc)" }
            if (!preservePositionIncrements && posInc > 1) {
                posInc = 1
            }
            if (posInc > 1) {
                throw IllegalArgumentException("cannot handle holes; to accept any term, use '*' term")
            }
            if (posInc > 0) {
                pos += posInc
            }
            val endPos = pos + token.positionLength
            require(endPos > pos) { "token positionLength must be > 0, got ${token.positionLength}" }
            while (state < endPos) {
                state = query.createState()
            }
            if (token.term == "*") {
                query.addAnyTransition(pos, endPos)
            } else {
                query.addTransition(pos, endPos, token.term)
            }
        }

        if (state >= 0) {
            query.setAccept(state, true)
        }
        query.finish()
        return query
    }

    /** Analyses [text] on [field] using [analyzer] and converts the resulting tokens to a query. */
    public fun toQuery(field: String, analyzer: Analyzer, text: String): TermAutomatonQuery =
        toQuery(field, analyzer.tokenize(field, text))
}

/** Counts how many times [dfa] matches within sorted document `(pos, termId)` occurrences, matching Lucene's `TermAutomatonScorer`. */
internal fun countAutomatonMatches(
    dfa: TermAutomatonQuery.CompiledDfa,
    anyTermId: Int,
    occurrences: List<Pair<Int, Int>>,
): Int {
    if (occurrences.isEmpty() || dfa.numStates == 0) return 0
    val sorted = occurrences.sortedWith(compareBy<Pair<Int, Int>> { it.first }.thenBy { it.second })

    var freq = 0
    var posShift = -1
    var lastPos = -1
    var positions = Array(4) { AutomatonPosState() }

    for ((pos, termId) in sorted) {
        if (posShift == -1) {
            posShift = pos
        }

        val needed = pos + 2 - posShift
        if (needed > positions.size) {
            var newLen = positions.size
            while (newLen < needed) newLen *= 2
            val expanded = Array(newLen) { idx ->
                if (idx < positions.size) positions[idx] else AutomatonPosState()
            }
            positions = expanded
        }

        if (lastPos != -1 && anyTermId != -1) {
            val startLastPos = lastPos
            while (lastPos < pos) {
                val ps = positions[lastPos - posShift]
                if (ps.count == 0 && lastPos > startLastPos) {
                    lastPos = pos
                    break
                }
                val nextPs = positions[lastPos + 1 - posShift]
                for (i in 0 until ps.count) {
                    val next = dfa.step(ps.states[i], anyTermId)
                    if (next != -1) {
                        nextPs.add(next)
                    }
                }
                lastPos++
            }
        }

        var posState = positions[pos - posShift]
        var nextPosState = positions[pos + 1 - posShift]

        if (posState.count == 0 && nextPosState.count == 0) {
            val limit = pos - posShift
            for (i in 0 until limit) positions[i].count = 0
            posShift = pos
            posState = positions[0]
            nextPosState = positions[1]
        }

        for (i in 0 until posState.count) {
            val next = dfa.step(posState.states[i], termId)
            if (next != -1) {
                nextPosState.add(next)
                if (dfa.isAccept(next)) freq++
            }
        }

        val startNext = dfa.step(0, termId)
        if (startNext != -1) {
            nextPosState.add(startNext)
            if (dfa.isAccept(startNext)) freq++
        }

        lastPos = pos
    }

    return freq
}

private class AutomatonPosState {
    var states: IntArray = IntArray(2)
    var count: Int = 0

    fun add(state: Int) {
        if (count == states.size) {
            states = states.copyOf(states.size * 2)
        }
        states[count++] = state
    }
}
