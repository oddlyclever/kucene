package com.oddlyclever.kucene.store.automaton

import com.oddlyclever.kucene.store.index.AutomatonTermsEnum
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SingleTermsEnum
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum

/**
 * Runnable automaton that lazily determinizes an NFA [Automaton] on demand and caches explored
 * DFA states and transitions.
 *
 * Designed for single-threaded or externally synchronized execution across Kotlin Multiplatform
 * targets; prefer [RunAutomaton] subclasses when an automaton is already deterministic.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.NFARunAutomaton`.
 */
public class NFARunAutomaton(
    private val automaton: Automaton,
    private val alphabetSize: Int = MAX_CODE_POINT + 1,
) : ByteRunnable, TransitionAccessor {

    private val points: IntArray = automaton.getStartPoints()
    private val dStateToOrd: HashMap<DState, Int> = HashMap()
    private var dStates: Array<DState?> = arrayOfNulls(10)
    internal val classmap: IntArray

    init {
        findDState(DState(intArrayOf(0)))

        classmap = IntArray(minOf(256, alphabetSize))
        var i = 0
        for (j in classmap.indices) {
            if (i + 1 < points.size && j == points[i + 1]) {
                i++
            }
            classmap[j] = i
        }
    }

    internal fun getAutomaton(): Automaton = automaton

    override fun step(state: Int, c: Int): Int {
        val dState = getDState(state)
        val charClass = getCharClass(c)
        return dState.nextState(charClass)
    }

    override fun isAccept(state: Int): Boolean = getDState(state).isAccept

    override fun isMatchAllSuffix(state: Int): Boolean = false

    override fun getSize(): Int = dStates.size

    internal fun run(codePoints: IntArray): Boolean {
        var p = 0
        for (c in codePoints) {
            p = step(p, c)
            if (p == MISSING) return false
        }
        return getDState(p).isAccept
    }

    private fun getDState(state: Int): DState =
        checkNotNull(dStates[state]) { "Missing DState at ordinal $state" }

    private fun findDState(dState: DState?): Int {
        if (dState == null) return MISSING
        val existing = dStateToOrd[dState]
        if (existing != null) return existing
        val ord = dStateToOrd.size
        dStateToOrd[dState] = ord
        if (ord >= dStates.size) {
            val newSize = maxOf(ord + 1, dStates.size + (dStates.size ushr 1) + 4)
            dStates = dStates.copyOf(newSize)
        }
        dStates[ord] = dState
        return ord
    }

    internal fun getCharClass(c: Int): Int {
        require(c < alphabetSize) { "label $c >= alphabetSize ($alphabetSize)" }
        if (c < classmap.size) {
            return classmap[c]
        }
        var a = 0
        var b = points.size
        while (b - a > 1) {
            val d = (a + b) ushr 1
            if (points[d] > c) {
                b = d
            } else if (points[d] < c) {
                a = d
            } else {
                return d
            }
        }
        return a
    }

    override fun initTransition(state: Int, t: Transition): Int {
        val dState = getDState(state)
        dState.determinize()
        t.source = state
        t.transitionUpto = -1
        return dState.outgoingTransitions
    }

    override fun getNextTransition(t: Transition) {
        val dState = getDState(t.source)
        dState.determinize()
        val trans = checkNotNull(dState.transitions)
        while (trans[++t.transitionUpto] == MISSING) {
            // Skip sparse intervals not backed by an outgoing transition.
        }
        setTransitionAccordingly(t, dState)
    }

    private fun setTransitionAccordingly(t: Transition, dState: DState) {
        val trans = checkNotNull(dState.transitions)
        t.dest = trans[t.transitionUpto]
        t.min = points[t.transitionUpto]
        t.max = if (t.transitionUpto == points.lastIndex) {
            alphabetSize - 1
        } else {
            points[t.transitionUpto + 1] - 1
        }
    }

    override fun getNumTransitions(state: Int): Int {
        val dState = getDState(state)
        dState.determinize()
        return dState.outgoingTransitions
    }

    override fun getTransition(state: Int, index: Int, t: Transition) {
        val dState = getDState(state)
        dState.determinize()
        val trans = checkNotNull(dState.transitions)
        var outgoing = -1
        t.transitionUpto = -1
        t.source = state
        while (outgoing < index && t.transitionUpto < points.lastIndex) {
            if (trans[++t.transitionUpto] != MISSING) {
                outgoing++
            }
        }
        require(outgoing == index) { "transition index $index out of range" }
        setTransitionAccordingly(t, dState)
    }

    override fun hashCode(): Int = automaton.hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NFARunAutomaton) return false
        return automaton == other.automaton
    }

    private inner class DState(
        val nfaStates: IntArray,
    ) {
        var transitions: IntArray? = null
        val hashCodeValue: Int
        val isAccept: Boolean
        private val stepTransition = Transition()
        private var minimalTransition: Transition? = null
        private var computedTransitions = 0
        var outgoingTransitions = 0

        init {
            var h = nfaStates.size
            var acc = false
            for (s in nfaStates) {
                h += mix32(s)
                if (automaton.isAccept(s)) {
                    acc = true
                }
            }
            this.isAccept = acc
            this.hashCodeValue = h
        }

        fun nextState(charClass: Int): Int {
            initTransitions()
            val trans = transitions!!
            if (trans[charClass] == NOT_COMPUTED) {
                assignTransition(charClass, findDState(step(points[charClass])))
                val minT = minimalTransition
                if (minT != null) {
                    var cls = charClass
                    while (cls > 0 && points[--cls] >= minT.min) {
                        assignTransition(cls, trans[charClass])
                    }
                    cls = charClass
                    while (cls < points.lastIndex && points[++cls] <= minT.max) {
                        assignTransition(cls, trans[charClass])
                    }
                    minimalTransition = null
                }
            }
            return trans[charClass]
        }

        private fun assignTransition(charClass: Int, dest: Int) {
            val trans = transitions!!
            if (trans[charClass] == NOT_COMPUTED) {
                computedTransitions++
                trans[charClass] = dest
                if (dest != MISSING) {
                    outgoingTransitions++
                }
            }
        }

        private fun step(c: Int): DState? {
            val statesSet = StateSet(5)
            var left = -1
            var right = alphabetSize
            for (nfaState in nfaStates) {
                val numTransitions = automaton.initTransition(nfaState, stepTransition)
                for (i in 0 until numTransitions) {
                    automaton.getNextTransition(stepTransition)
                    if (stepTransition.min <= c && stepTransition.max >= c) {
                        statesSet.incr(stepTransition.dest)
                        left = maxOf(stepTransition.min, left)
                        right = minOf(stepTransition.max, right)
                    }
                    if (stepTransition.max < c) {
                        left = maxOf(stepTransition.max + 1, left)
                    }
                    if (stepTransition.min > c) {
                        right = minOf(stepTransition.min - 1, right)
                        break
                    }
                }
            }
            if (statesSet.size() == 0) {
                return null
            }
            val bounds = Transition()
            bounds.min = left
            bounds.max = right
            minimalTransition = bounds
            return DState(statesSet.getArray().copyOf(statesSet.size()))
        }

        fun determinize() {
            val existing = transitions
            if (existing != null && computedTransitions == existing.size) {
                return
            }
            initTransitions()
            val trans = transitions!!
            val transitionSet = PointTransitionSet()
            val statesSet = StateSet(5)
            for (nfaState in nfaStates) {
                val numTransitions = automaton.initTransition(nfaState, stepTransition)
                for (i in 0 until numTransitions) {
                    automaton.getNextTransition(stepTransition)
                    transitionSet.add(stepTransition)
                }
            }
            if (transitionSet.count == 0) {
                trans.fill(MISSING)
                computedTransitions = trans.size
                return
            }

            transitionSet.sort()
            statesSet.reset()
            var lastPoint = -1
            var charClass = 0
            for (i in 0 until transitionSet.count) {
                val pt = transitionSet.points[i]
                val point = pt.point
                if (statesSet.size() > 0) {
                    val ord = findDState(DState(statesSet.getArray().copyOf(statesSet.size())))
                    while (charClass < points.size && points[charClass] < lastPoint) {
                        assignTransition(charClass++, MISSING)
                    }
                    while (charClass < points.size && points[charClass] < point) {
                        assignTransition(charClass++, ord)
                    }
                }

                var listArr = pt.ends.transitions
                var limit = pt.ends.next
                var j = 0
                while (j < limit) {
                    statesSet.decr(listArr[j])
                    j += 3
                }
                pt.ends.next = 0

                listArr = pt.starts.transitions
                limit = pt.starts.next
                j = 0
                while (j < limit) {
                    statesSet.incr(listArr[j])
                    j += 3
                }
                lastPoint = point
                pt.starts.next = 0
            }
            trans.fill(MISSING, fromIndex = charClass, toIndex = trans.size)
            computedTransitions = trans.size
        }

        private fun initTransitions() {
            if (transitions == null) {
                transitions = IntArray(points.size) { NOT_COMPUTED }
            }
        }

        override fun hashCode(): Int = hashCodeValue

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is DState) return false
            return hashCodeValue == other.hashCodeValue && nfaStates.contentEquals(other.nfaStates)
        }
    }

    private companion object {
        private const val MISSING: Int = -1
        private const val NOT_COMPUTED: Int = -2
    }
}

/**
 * Immutable compiled representation of an [Automaton] specialized into [AUTOMATON_TYPE.NONE],
 * [AUTOMATON_TYPE.ALL], [AUTOMATON_TYPE.SINGLE], or [AUTOMATON_TYPE.NORMAL] (either a compiled
 * UTF-8 [ByteRunAutomaton] or lazy [NFARunAutomaton]).
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.CompiledAutomaton`. Note: query visitor
 * inspection (`visit(QueryVisitor, Query, String)`) is hosted in `kucene-core`'s query layer
 * rather than `kucene-store`.
 */
public class CompiledAutomaton(
    automaton: Automaton,
    /** Whether the automaton is known to accept a finite set of strings. */
    public val finite: Boolean = false,
    simplify: Boolean = true,
    isBinary: Boolean = false,
) {
    /** Specialized compiled form classifying the automaton language. */
    public enum class AUTOMATON_TYPE {
        /** Automaton accepting no strings. */
        NONE,

        /** Automaton accepting all strings. */
        ALL,

        /** Automaton accepting a single fixed byte sequence. */
        SINGLE,

        /** General automaton executed via [runAutomaton] or [nfaRunAutomaton]. */
        NORMAL,
    }

    /** Classified compiled type of this automaton. */
    public val type: AUTOMATON_TYPE

    /** Fixed accepted byte sequence when [type] is [AUTOMATON_TYPE.SINGLE]; otherwise `null`. */
    public val term: ByteArray?

    /** Compiled deterministic byte runner when [type] is [AUTOMATON_TYPE.NORMAL] and DFA-backed. */
    public val runAutomaton: ByteRunAutomaton?

    /** Underlying deterministic UTF-8 [Automaton] when [type] is [AUTOMATON_TYPE.NORMAL] and DFA-backed. */
    public val automaton: Automaton?

    internal val nfaRunAutomaton: NFARunAutomaton?

    /**
     * Common byte suffix of all accepted strings when [type] is [AUTOMATON_TYPE.NORMAL] and the
     * automaton is non-finite and compact; otherwise `null`.
     */
    public val commonSuffixBytes: ByteArray?

    /** Accept state index with a `0..255` self-loop, or `-1` if none exists. */
    public val sinkState: Int

    private val scratchTransition = Transition()

    /** Compiles [automaton] with `finite = false` and `simplify = true`. */
    public constructor(automaton: Automaton) : this(automaton, finite = false, simplify = true, isBinary = false)

    /** Compiles [automaton] with explicit [finite] and [simplify] flags (`isBinary = false`). */
    public constructor(automaton: Automaton, finite: Boolean, simplify: Boolean) :
        this(automaton, finite = finite, simplify = simplify, isBinary = false)

    init {
        val resolvedInput = if (automaton.getNumStates() == 0) {
            Automaton().apply { createState() }
        } else {
            automaton
        }

        if (simplify && resolvedInput.isDeterministic()) {
            if (Operations.isEmpty(resolvedInput)) {
                type = AUTOMATON_TYPE.NONE
                term = null
                commonSuffixBytes = null
                runAutomaton = null
                this.automaton = null
                sinkState = -1
                nfaRunAutomaton = null
            } else if (if (isBinary) Operations.isTotal(resolvedInput, 0, 0xFF) else Operations.isTotal(resolvedInput)) {
                type = AUTOMATON_TYPE.ALL
                term = null
                commonSuffixBytes = null
                runAutomaton = null
                this.automaton = null
                sinkState = -1
                nfaRunAutomaton = null
            } else {
                val singleton = Operations.getSingleton(resolvedInput)
                if (singleton != null) {
                    type = AUTOMATON_TYPE.SINGLE
                    commonSuffixBytes = null
                    runAutomaton = null
                    this.automaton = null
                    term = if (isBinary) {
                        ByteArray(singleton.size) { singleton[it].toByte() }
                    } else {
                        val sb = StringBuilder(singleton.size)
                        for (cp in singleton) {
                            appendCodePoint(sb, cp)
                        }
                        sb.toString().encodeToByteArray()
                    }
                    sinkState = -1
                    nfaRunAutomaton = null
                } else {
                    type = AUTOMATON_TYPE.NORMAL
                    term = null
                    val binary = if (isBinary) resolvedInput else UTF32ToUTF8().convert(resolvedInput)
                    commonSuffixBytes = computeCommonSuffix(resolvedInput, binary, finite)
                    if (!resolvedInput.isDeterministic() && !binary.isDeterministic()) {
                        this.automaton = null
                        this.runAutomaton = null
                        this.sinkState = -1
                        this.nfaRunAutomaton = NFARunAutomaton(binary, 0x100)
                    } else {
                        val detBinary = Operations.determinize(binary, Int.MAX_VALUE)
                        val ra = ByteRunAutomaton(detBinary, isBinary = true, computeMatchAllSuffix = isBinary)
                        this.runAutomaton = ra
                        this.automaton = ra.underlyingAutomaton
                        this.sinkState = findSinkState(ra.underlyingAutomaton)
                        this.nfaRunAutomaton = null
                    }
                }
            }
        } else {
            type = AUTOMATON_TYPE.NORMAL
            term = null
            val binary = if (isBinary) resolvedInput else UTF32ToUTF8().convert(resolvedInput)
            commonSuffixBytes = computeCommonSuffix(resolvedInput, binary, finite)
            if (!resolvedInput.isDeterministic() && !binary.isDeterministic()) {
                this.automaton = null
                this.runAutomaton = null
                this.sinkState = -1
                this.nfaRunAutomaton = NFARunAutomaton(binary, 0x100)
            } else {
                val detBinary = Operations.determinize(binary, Int.MAX_VALUE)
                val ra = ByteRunAutomaton(detBinary, isBinary = true, computeMatchAllSuffix = isBinary)
                this.runAutomaton = ra
                this.automaton = ra.underlyingAutomaton
                this.sinkState = findSinkState(ra.underlyingAutomaton)
                this.nfaRunAutomaton = null
            }
        }
    }

    /**
     * Returns the runtime [ByteRunnable] for this compiled automaton (either [runAutomaton] or the
     * lazy NFA runner), or `null` when simplified to [AUTOMATON_TYPE.NONE]/[ALL]/[SINGLE].
     */
    public fun getByteRunnable(): ByteRunnable? = nfaRunAutomaton ?: runAutomaton

    /**
     * Returns a [TransitionAccessor] over the byte automaton when [type] is [AUTOMATON_TYPE.NORMAL],
     * or `null` otherwise.
     */
    public fun getTransitionAccessor(): TransitionAccessor? = nfaRunAutomaton ?: automaton

    /**
     * Returns `true` if this [CompiledAutomaton] internally retains a reference to [a].
     */
    public fun sharesAutomaton(a: Automaton): Boolean =
        a === automaton || (nfaRunAutomaton != null && nfaRunAutomaton.getAutomaton() === a)

    /**
     * Returns a [TermsEnum] enumerating only terms in [terms] accepted by this compiled
     * automaton, matching Apache Lucene's `CompiledAutomaton.getTermsEnum`.
     */
    public fun getTermsEnum(terms: Terms): TermsEnum = when (type) {
        AUTOMATON_TYPE.NONE -> EmptyTermsEnum
        AUTOMATON_TYPE.ALL -> terms.iterator()
        AUTOMATON_TYPE.SINGLE -> SingleTermsEnum(terms.iterator(), requireNotNull(term).decodeToString())
        AUTOMATON_TYPE.NORMAL -> AutomatonTermsEnum(terms.iterator(), this)
    }

    private fun addTail(initialState: Int, outputInit: ByteArray, idxInit: Int, leadLabel: Int): ByteArray {
        val dfa = checkNotNull(automaton) { "floor requires deterministic CompiledAutomaton" }
        val ra = checkNotNull(runAutomaton)
        var maxIndex = -1
        val numTransitions = dfa.initTransition(initialState, scratchTransition)
        for (i in 0 until numTransitions) {
            dfa.getNextTransition(scratchTransition)
            if (scratchTransition.min < leadLabel) {
                maxIndex = i
            } else {
                break
            }
        }

        check(maxIndex != -1) { "No transition < $leadLabel from state $initialState" }
        dfa.getTransition(initialState, maxIndex, scratchTransition)
        val floorLabel = minOf(scratchTransition.max, leadLabel - 1)

        var output = growByteArray(outputInit, idxInit + 1)
        output[idxInit] = floorLabel.toByte()
        var state = scratchTransition.dest
        var idx = idxInit + 1

        while (true) {
            val transCount = dfa.getNumTransitions(state)
            if (transCount == 0) {
                check(ra.isAccept(state)) { "Dead end state $state is not accepting" }
                return output.copyOf(idx)
            }
            dfa.getTransition(state, transCount - 1, scratchTransition)
            output = growByteArray(output, idx + 1)
            output[idx] = scratchTransition.max.toByte()
            state = scratchTransition.dest
            idx++
        }
    }

    /**
     * Finds and returns the lexicographically largest byte sequence accepted by this DFA that is
     * `<=` the slice `input[offset until offset + length]`, or `null` if no such term exists.
     */
    public fun floor(
        input: ByteArray,
        offset: Int = 0,
        length: Int = input.size - offset,
    ): ByteArray? {
        val ra = checkNotNull(runAutomaton) { "floor requires deterministic NORMAL CompiledAutomaton" }
        val dfa = checkNotNull(automaton)
        var state = 0
        if (length == 0) {
            return if (ra.isAccept(state)) ByteArray(0) else null
        }

        var output = ByteArray(maxOf(8, length))
        val stack = ArrayList<Int>()
        var idx = 0
        while (true) {
            var label = input[offset + idx].toInt() and 0xFF
            var nextState = ra.step(state, label)

            if (idx == length - 1) {
                if (nextState != -1 && ra.isAccept(nextState)) {
                    output = growByteArray(output, idx + 1)
                    output[idx] = label.toByte()
                    return output.copyOf(length)
                } else {
                    nextState = -1
                }
            }

            if (nextState == -1) {
                while (true) {
                    val numTransitions = dfa.getNumTransitions(state)
                    if (numTransitions == 0) {
                        return output.copyOf(idx)
                    }
                    dfa.getTransition(state, 0, scratchTransition)
                    if (label - 1 < scratchTransition.min) {
                        if (ra.isAccept(state)) {
                            return output.copyOf(idx)
                        }
                        if (stack.isEmpty()) {
                            return null
                        }
                        state = stack.removeAt(stack.lastIndex)
                        idx--
                        label = input[offset + idx].toInt() and 0xFF
                    } else {
                        break
                    }
                }
                return addTail(state, output, idx, label)
            } else {
                output = growByteArray(output, idx + 1)
                output[idx] = label.toByte()
                stack.add(state)
                state = nextState
                idx++
            }
        }
    }

    override fun hashCode(): Int {
        var result = 1
        result = 31 * result + (runAutomaton?.hashCode() ?: 0)
        result = 31 * result + (nfaRunAutomaton?.hashCode() ?: 0)
        result = 31 * result + (term?.contentHashCode() ?: 0)
        result = 31 * result + type.hashCode()
        return result
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CompiledAutomaton) return false
        if (type != other.type) return false
        if (type == AUTOMATON_TYPE.SINGLE) {
            val t1 = term
            val t2 = other.term
            if (t1 == null || t2 == null || !t1.contentEquals(t2)) return false
        } else if (type == AUTOMATON_TYPE.NORMAL) {
            return runAutomaton == other.runAutomaton && nfaRunAutomaton == other.nfaRunAutomaton
        }
        return true
    }

    private companion object {
        private fun computeCommonSuffix(
            input: Automaton,
            binary: Automaton,
            finite: Boolean,
        ): ByteArray? {
            if (finite || input.getNumStates() + input.getNumTransitions() > 1000) {
                return null
            }
            val suffix = Operations.getCommonSuffixBytes(binary)
            return if (suffix.isEmpty()) null else suffix
        }

        private fun findSinkState(automaton: Automaton): Int {
            val numStates = automaton.getNumStates()
            val t = Transition()
            for (s in 0 until numStates) {
                if (automaton.isAccept(s)) {
                    val count = automaton.initTransition(s, t)
                    for (i in 0 until count) {
                        automaton.getNextTransition(t)
                        if (t.dest == s && t.min == 0 && t.max == 0xFF) {
                            return s
                        }
                    }
                }
            }
            return -1
        }

        private fun growByteArray(arr: ByteArray, minCapacity: Int): ByteArray {
            if (arr.size >= minCapacity) return arr
            return arr.copyOf(maxOf(minCapacity, arr.size + (arr.size ushr 1) + 4))
        }
    }
}

private object EmptyTermsEnum : TermsEnum() {
    override fun next(): String? = null
    override fun seekCeil(term: String): SeekStatus = SeekStatus.END
    override fun term(): String = throw NoSuchElementException("EmptyTermsEnum is not positioned")
    override fun docFreq(): Int = 0
    override fun totalTermFreq(): Long = 0L
    override fun postings(flags: Int): PostingsEnum =
        throw UnsupportedOperationException("EmptyTermsEnum has no postings")
}
