package com.oddlyclever.kucene.store.automaton

import com.oddlyclever.kucene.store.index.FixedBitSet

/**
 * Runnable automaton accepting raw UTF-8/binary byte sequences as input.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.ByteRunnable`.
 */
public interface ByteRunnable {
    /**
     * Returns the state reached from [state] on unsigned byte [c], or `-1` if no transition matches.
     */
    public fun step(state: Int, c: Int): Int

    /** Returns `true` if [state] is an accepting state. */
    public fun isAccept(state: Int): Boolean

    /** Returns `true` if [state] accepts all remaining suffixes from that point onward. */
    public fun isMatchAllSuffix(state: Int): Boolean = false

    /** Returns `true` if this automaton tracks match-all-suffix states via [isMatchAllSuffix]. */
    public fun hasMatchAllSuffixStates(): Boolean = false

    /** Returns the number of states in this runnable automaton. */
    public fun getSize(): Int

    /** Returns `true` if [length] bytes starting at [offset] in [s] are accepted. */
    public fun run(s: ByteArray, offset: Int = 0, length: Int = s.size - offset): Boolean {
        var p = 0
        val limit = offset + length
        for (i in offset until limit) {
            p = step(p, s[i].toInt() and 0xFF)
            if (p == -1) return false
        }
        return isAccept(p)
    }
}

/**
 * Precompiled table-driven representation of a deterministic [Automaton] for fast transition
 * execution. Initial state is always `0`.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.RunAutomaton`.
 */
public abstract class RunAutomaton protected constructor(
    /** Underlying deterministic automaton. */
    protected val automaton: Automaton,
    /** Alphabet size (`256` for bytes, `MAX_CODE_POINT + 1` for Unicode code points). */
    protected val alphabetSize: Int,
    computeMatchAllSuffix: Boolean = false,
) {
    /** Number of states (at least `1` so state `0` is always addressable). */
    protected val automatonSize: Int

    /** Acceptance status bitset indexed by state ID. */
    protected val accept: FixedBitSet

    /** Optional match-all-suffix bitset indexed by state ID when enabled. */
    protected val matchAllSuffix: FixedBitSet?

    /** Flattened `delta(state, charClass)` transition table storing `-1` for missing transitions. */
    protected val transitions: IntArray

    /** Sorted interval start points mapping label ranges to dense character classes. */
    protected val points: IntArray

    internal val underlyingAutomaton: Automaton get() = automaton

    /** Direct lookup table for the first `min(256, alphabetSize)` labels. */
    protected val classmap: IntArray

    init {
        require(automaton.isDeterministic()) { "Automaton must be deterministic" }
        points = automaton.getStartPoints()
        automatonSize = maxOf(1, automaton.getNumStates())
        accept = FixedBitSet(automatonSize)
        matchAllSuffix = if (computeMatchAllSuffix) FixedBitSet(automatonSize) else null
        transitions = IntArray(automatonSize * points.size) { -1 }

        val numStates = automaton.getNumStates()
        val transition = Transition()
        for (n in 0 until numStates) {
            if (automaton.isAccept(n)) {
                accept.set(n)
                if (matchAllSuffix != null && computeMatchAllSuffix(n)) {
                    matchAllSuffix.set(n)
                }
            }
            transition.source = n
            transition.transitionUpto = -1
            for (c in points.indices) {
                val dest = automaton.next(transition, points[c])
                transitions[n * points.size + c] = dest
            }
        }

        classmap = IntArray(minOf(256, alphabetSize))
        var i = 0
        for (j in classmap.indices) {
            if (i + 1 < points.size && j == points[i + 1]) {
                i++
            }
            classmap[j] = i
        }
    }

    private fun computeMatchAllSuffix(state: Int): Boolean {
        val transition = Transition()
        if (automaton.getNumTransitions(state) == 1) {
            automaton.getTransition(state, 0, transition)
            if (transition.dest == state && transition.min == 0 && transition.max == alphabetSize - 1) {
                return true
            }
        }
        return false
    }

    /** Returns the number of states in this runnable automaton. */
    public open fun getSize(): Int = automatonSize

    /** Returns `true` if [state] is an accepting state. */
    public open fun isAccept(state: Int): Boolean = accept.get(state)

    /**
     * Returns `true` if [state] accepts all remaining suffixes from that point onward. Must only be
     * called when [hasMatchAllSuffixStates] returns `true`.
     */
    public open fun isMatchAllSuffix(state: Int): Boolean =
        checkNotNull(matchAllSuffix) { "matchAllSuffix was not computed" }.get(state)

    /** Returns `true` if match-all-suffix state information was computed for this automaton. */
    public open fun hasMatchAllSuffixStates(): Boolean = matchAllSuffix != null

    /** Returns a defensive copy of the character interval start points. */
    public fun getCharIntervals(): IntArray = points.copyOf()

    /** Maps input label [c] to its dense character class index. */
    internal fun getCharClass(c: Int): Int {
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

    /**
     * Returns the state reached from [state] on label [c], or `-1` if no transition matches.
     */
    public fun step(state: Int, c: Int): Int {
        require(c < alphabetSize) { "label $c >= alphabetSize ($alphabetSize)" }
        val cls = if (c >= classmap.size) getCharClass(c) else classmap[c]
        return transitions[state * points.size + cls]
    }

    override fun toString(): String {
        val b = StringBuilder()
        b.append("initial state: 0\n")
        for (i in 0 until automatonSize) {
            b.append("state ").append(i)
            if (accept.get(i)) b.append(" [accept]:\n") else b.append(" [reject]:\n")
            if (matchAllSuffix != null && matchAllSuffix.get(i)) {
                b.append(" [matchAllSuffix]:\n")
            }
            for (j in points.indices) {
                val k = transitions[i * points.size + j]
                if (k != -1) {
                    val min = points[j]
                    val max = if (j + 1 < points.size) points[j + 1] - 1 else alphabetSize
                    b.append(' ')
                    Automaton.appendCharString(min, b)
                    if (min != max) {
                        b.append('-')
                        Automaton.appendCharString(max, b)
                    }
                    b.append(" -> ").append(k).append('\n')
                }
            }
        }
        return b.toString()
    }

    override fun hashCode(): Int {
        var result = 1
        result = 31 * result + alphabetSize
        result = 31 * result + points.size
        result = 31 * result + automatonSize
        return result
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as RunAutomaton
        if (alphabetSize != other.alphabetSize || automatonSize != other.automatonSize) return false
        if (!points.contentEquals(other.points)) return false
        if (!accept.toLongArray().contentEquals(other.accept.toLongArray())) return false
        val m1 = matchAllSuffix?.toLongArray()
        val m2 = other.matchAllSuffix?.toLongArray()
        if ((m1 == null) != (m2 == null)) return false
        if (m1 != null && m2 != null && !m1.contentEquals(m2)) return false
        return transitions.contentEquals(other.transitions)
    }
}

/**
 * Deterministic [RunAutomaton] matching Unicode strings and `CharArray` slices.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.CharacterRunAutomaton`.
 */
public open class CharacterRunAutomaton(
    a: Automaton,
) : RunAutomaton(a, MAX_CODE_POINT + 1, false) {

    /** Returns `true` if [s] is accepted by this automaton. */
    public fun run(s: String): Boolean {
        var p = 0
        var i = 0
        val len = s.length
        while (i < len) {
            val cp = codePointAt(s, i)
            p = step(p, cp)
            if (p == -1) return false
            i += charCount(cp)
        }
        return accept.get(p)
    }

    /** Returns `true` if [length] chars starting at [offset] in [s] are accepted. */
    public fun run(s: CharArray, offset: Int = 0, length: Int = s.size - offset): Boolean {
        var p = 0
        val limit = offset + length
        var i = offset
        while (i < limit) {
            val cp = codePointAt(s, i, limit)
            p = step(p, cp)
            if (p == -1) return false
            i += charCount(cp)
        }
        return accept.get(p)
    }
}

/**
 * Deterministic [RunAutomaton] matching UTF-8 or arbitrary binary `ByteArray` sequences.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.ByteRunAutomaton`.
 */
public open class ByteRunAutomaton(
    a: Automaton,
    isBinary: Boolean = false,
    computeMatchAllSuffix: Boolean = false,
) : RunAutomaton(
    if (isBinary) a else convert(a),
    256,
    computeMatchAllSuffix,
), ByteRunnable {

    /** Constructs a [ByteRunAutomaton] converting a deterministic code-point [a] to UTF-8 bytes. */
    public constructor(a: Automaton) : this(a, isBinary = false, computeMatchAllSuffix = false)

    /**
     * Constructs a [ByteRunAutomaton]; when [isBinary] is `true`, [a] is assumed to already use
     * `0..255` byte transitions.
     */
    public constructor(a: Automaton, isBinary: Boolean) : this(a, isBinary, computeMatchAllSuffix = false)

    override fun getSize(): Int = automatonSize

    override fun isAccept(state: Int): Boolean = accept.get(state)

    override fun isMatchAllSuffix(state: Int): Boolean = super<RunAutomaton>.isMatchAllSuffix(state)

    override fun hasMatchAllSuffixStates(): Boolean = super<RunAutomaton>.hasMatchAllSuffixStates()

    public companion object {
        /**
         * Converts deterministic code-point automaton [a] into a deterministic UTF-8 byte
         * automaton.
         */
        public fun convert(a: Automaton): Automaton {
            require(a.isDeterministic()) { "Automaton must be deterministic" }
            return Operations.determinize(UTF32ToUTF8().convert(a), Int.MAX_VALUE)
        }
    }
}

/**
 * Converts UTF-32 code-point automata to equivalent UTF-8 byte automata.
 *
 * Note that the returned automaton may be non-deterministic; pass through [Operations.determinize]
 * when a DFA is required.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.UTF32ToUTF8`.
 */
public class UTF32ToUTF8 {

    private class Utf8Byte {
        var value: Int = 0
        var bits: Int = 0
    }

    private class Utf8Sequence {
        val bytes = Array(4) { Utf8Byte() }
        var len: Int = 0

        fun byteAt(idx: Int): Int = bytes[idx].value and 0xFF

        fun numBits(idx: Int): Int = bytes[idx].bits

        fun set(code: Int) {
            when {
                code < 128 -> {
                    bytes[0].value = code
                    bytes[0].bits = 7
                    len = 1
                }
                code < 2048 -> {
                    bytes[0].value = ((6 shl 5) or (code shr 6)) and 0xFF
                    bytes[0].bits = 5
                    setRest(code, 1)
                    len = 2
                }
                code < 65536 -> {
                    bytes[0].value = ((14 shl 4) or (code shr 12)) and 0xFF
                    bytes[0].bits = 4
                    setRest(code, 2)
                    len = 3
                }
                else -> {
                    bytes[0].value = ((30 shl 3) or (code shr 18)) and 0xFF
                    bytes[0].bits = 3
                    setRest(code, 3)
                    len = 4
                }
            }
        }

        fun setFirstByte(code: Int) {
            when {
                code < 128 -> {
                    bytes[0].value = code and 0xFF
                    len = 1
                }
                code < 2048 -> {
                    bytes[0].value = ((6 shl 5) or (code shr 6)) and 0xFF
                    len = 2
                }
                code < 65536 -> {
                    bytes[0].value = ((14 shl 4) or (code shr 12)) and 0xFF
                    len = 3
                }
                else -> {
                    bytes[0].value = ((30 shl 3) or (code shr 18)) and 0xFF
                    len = 4
                }
            }
        }

        private fun setRest(codeInput: Int, numBytes: Int) {
            var code = codeInput
            for (i in 0 until numBytes) {
                bytes[numBytes - i].value = (128 or (code and MASKS[6])) and 0xFF
                bytes[numBytes - i].bits = 6
                code = code shr 6
            }
        }
    }

    private val startUTF8 = Utf8Sequence()
    private val endUTF8 = Utf8Sequence()
    private val tmpUTF8a = Utf8Sequence()
    private val tmpUTF8b = Utf8Sequence()
    private lateinit var utf8: Automaton.Builder

    private fun convertOneEdge(start: Int, end: Int, startCodePoint: Int, endCodePoint: Int) {
        startUTF8.set(startCodePoint)
        endUTF8.set(endCodePoint)
        build(start, end, startUTF8, endUTF8, 0)
    }

    private fun build(start: Int, end: Int, startSeq: Utf8Sequence, endSeq: Utf8Sequence, upto: Int) {
        if (startSeq.byteAt(upto) == endSeq.byteAt(upto)) {
            if (upto == startSeq.len - 1 && upto == endSeq.len - 1) {
                utf8.addTransition(start, end, startSeq.byteAt(upto), endSeq.byteAt(upto))
                return
            } else {
                val n = utf8.createState()
                utf8.addTransition(start, n, startSeq.byteAt(upto))
                build(n, end, startSeq, endSeq, upto + 1)
            }
        } else if (startSeq.len == endSeq.len) {
            if (upto == startSeq.len - 1) {
                utf8.addTransition(start, end, startSeq.byteAt(upto), endSeq.byteAt(upto))
            } else {
                start(start, end, startSeq, upto, false)
                if (endSeq.byteAt(upto) - startSeq.byteAt(upto) > 1) {
                    all(
                        start,
                        end,
                        startSeq.byteAt(upto) + 1,
                        endSeq.byteAt(upto) - 1,
                        startSeq.len - upto - 1,
                    )
                }
                end(start, end, endSeq, upto, false)
            }
        } else {
            start(start, end, startSeq, upto, true)
            var byteCount = 1 + startSeq.len - upto
            val limit = endSeq.len - upto
            while (byteCount < limit) {
                tmpUTF8a.setFirstByte(START_CODES[byteCount - 1])
                tmpUTF8b.setFirstByte(END_CODES[byteCount - 1])
                all(start, end, tmpUTF8a.byteAt(0), tmpUTF8b.byteAt(0), tmpUTF8a.len - 1)
                byteCount++
            }
            end(start, end, endSeq, upto, true)
        }
    }

    private fun start(start: Int, end: Int, startSeq: Utf8Sequence, upto: Int, doAll: Boolean) {
        if (upto == startSeq.len - 1) {
            utf8.addTransition(
                start,
                end,
                startSeq.byteAt(upto),
                startSeq.byteAt(upto) or MASKS[startSeq.numBits(upto)],
            )
        } else {
            val n = utf8.createState()
            utf8.addTransition(start, n, startSeq.byteAt(upto))
            start(n, end, startSeq, upto + 1, true)
            val endCode = startSeq.byteAt(upto) or MASKS[startSeq.numBits(upto)]
            if (doAll && startSeq.byteAt(upto) != endCode) {
                all(start, end, startSeq.byteAt(upto) + 1, endCode, startSeq.len - upto - 1)
            }
        }
    }

    private fun end(start: Int, end: Int, endSeq: Utf8Sequence, upto: Int, doAll: Boolean) {
        if (upto == endSeq.len - 1) {
            utf8.addTransition(
                start,
                end,
                endSeq.byteAt(upto) and (MASKS[endSeq.numBits(upto)].inv()),
                endSeq.byteAt(upto),
            )
        } else {
            val startCode = when {
                endSeq.len == 2 -> 0xC2
                endSeq.len == 3 && upto == 1 && endSeq.byteAt(0) == 0xE0 -> 0xA0
                endSeq.len == 4 && upto == 1 && endSeq.byteAt(0) == 0xF0 -> 0x90
                else -> endSeq.byteAt(upto) and (MASKS[endSeq.numBits(upto)].inv())
            }
            if (doAll && endSeq.byteAt(upto) != startCode) {
                all(start, end, startCode, endSeq.byteAt(upto) - 1, endSeq.len - upto - 1)
            }
            val n = utf8.createState()
            utf8.addTransition(start, n, endSeq.byteAt(upto))
            end(n, end, endSeq, upto + 1, true)
        }
    }

    private fun all(start: Int, end: Int, startCode: Int, endCode: Int, left: Int) {
        if (left == 0) {
            utf8.addTransition(start, end, startCode, endCode)
        } else {
            var remaining = left
            var lastN = utf8.createState()
            utf8.addTransition(start, lastN, startCode, endCode)
            while (remaining > 1) {
                val n = utf8.createState()
                utf8.addTransition(lastN, n, 128, 191)
                remaining--
                lastN = n
            }
            utf8.addTransition(lastN, end, 128, 191)
        }
    }

    /**
     * Converts [utf32] (which need not be deterministic) to an equivalent UTF-8 byte automaton.
     */
    public fun convert(utf32: Automaton): Automaton {
        if (utf32.getNumStates() == 0) {
            return utf32
        }

        val map = IntArray(utf32.getNumStates()) { -1 }
        val pending = ArrayDeque<Int>()
        pending.addLast(0)
        utf8 = Automaton.Builder()

        val rootUtf8 = utf8.createState()
        utf8.setAccept(rootUtf8, utf32.isAccept(0))
        map[0] = rootUtf8

        val scratch = Transition()
        while (pending.isNotEmpty()) {
            val utf32State = pending.removeLast()
            val utf8State = map[utf32State]

            val numTransitions = utf32.initTransition(utf32State, scratch)
            for (i in 0 until numTransitions) {
                utf32.getNextTransition(scratch)
                val destUtf32 = scratch.dest
                var destUtf8 = map[destUtf32]
                if (destUtf8 == -1) {
                    destUtf8 = utf8.createState()
                    utf8.setAccept(destUtf8, utf32.isAccept(destUtf32))
                    map[destUtf32] = destUtf8
                    pending.addLast(destUtf32)
                }
                convertOneEdge(utf8State, destUtf8, scratch.min, scratch.max)
            }
        }
        return utf8.finish()
    }

    private companion object {
        private val START_CODES = intArrayOf(0, 128, 2048, 65536)
        private val END_CODES = intArrayOf(127, 2047, 65535, 1114111)
        private val MASKS = IntArray(8).apply {
            for (i in 0 until 7) {
                this[i + 1] = (2 shl i) - 1
            }
        }
    }
}

/**
 * Iterates all accepted strings from a finite (acyclic) [Automaton], returning each sequence as an
 * [IntArray] of transition labels (code points or bytes).
 *
 * Throws [IllegalArgumentException] if a cycle is encountered along a live path.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.FiniteStringsIterator`.
 */
public open class FiniteStringsIterator(
    private val a: Automaton,
    startState: Int = 0,
    private val endState: Int = -1,
) {
    /** Constructs an iterator starting at state `0` and stopping at accepting states. */
    public constructor(a: Automaton) : this(a, 0, -1)

    private class PathNode {
        var state: Int = 0
        var to: Int = 0
        var transition: Int = 0
        var label: Int = 0
        private val t = Transition()

        fun resetState(a: Automaton, state: Int) {
            this.state = state
            transition = 0
            a.getTransition(state, 0, t)
            label = t.min
            to = t.dest
        }

        fun nextLabel(a: Automaton): Int {
            if (label > t.max) {
                transition++
                if (transition >= a.getNumTransitions(state)) {
                    label = -1
                    return -1
                }
                a.getTransition(state, transition, t)
                label = t.min
                to = t.dest
            }
            return label++
        }
    }

    private val pathStates = FixedBitSet(a.getNumStates())
    private var stringBuf = IntArray(16)
    private var stringLen = 0
    private var nodes = Array(16) { PathNode() }
    private var emitEmptyString = a.getNumStates() > 0 && a.isAccept(0)

    init {
        if (a.getNumStates() > startState && a.getNumTransitions(startState) > 0) {
            pathStates.set(startState)
            nodes[0].resetState(a, startState)
            stringBuf[0] = startState
            stringLen = 1
        }
    }

    /**
     * Generates and returns the next accepted label sequence, or `null` when exhausted.
     */
    public open fun next(): IntArray? {
        if (emitEmptyString) {
            emitEmptyString = false
            return IntArray(0)
        }

        var depth = stringLen
        while (depth > 0) {
            val node = nodes[depth - 1]
            val label = node.nextLabel(a)
            if (label != -1) {
                stringBuf[depth - 1] = label
                val to = node.to
                if (a.getNumTransitions(to) != 0 && to != endState) {
                    if (pathStates.get(to)) {
                        throw IllegalArgumentException("automaton has cycles")
                    }
                    pathStates.set(to)
                    growStack(depth)
                    nodes[depth].resetState(a, to)
                    depth++
                    stringLen = depth
                    if (stringBuf.size < depth) {
                        stringBuf = growIntArray(stringBuf, depth)
                    }
                } else if (endState == to || a.isAccept(to)) {
                    stringLen = depth
                    return stringBuf.copyOf(depth)
                }
            } else {
                val state = node.state
                pathStates.clear(state)
                depth--
                stringLen = depth
                if (a.isAccept(state)) {
                    return stringBuf.copyOf(depth)
                }
            }
        }
        return null
    }

    private fun growStack(depth: Int) {
        if (nodes.size == depth) {
            val newSize = nodes.size + (nodes.size ushr 1) + 4
            val old = nodes
            nodes = Array(newSize) { idx -> if (idx < old.size) old[idx] else PathNode() }
        }
    }
}

/**
 * [FiniteStringsIterator] that caps the maximum number of generated strings at [limit] (or
 * unbounded when `limit == -1`).
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.LimitedFiniteStringsIterator`.
 */
public class LimitedFiniteStringsIterator(
    a: Automaton,
    limit: Int,
) : FiniteStringsIterator(a) {
    private val limit: Int
    private var count: Int = 0

    init {
        require(limit == -1 || limit > 0) {
            "limit must be -1 (which means no limit), or > 0; got: $limit"
        }
        this.limit = if (limit > 0) limit else Int.MAX_VALUE
    }

    override fun next(): IntArray? {
        if (count >= limit) return null
        val result = super.next()
        if (result != null) {
            count++
        }
        return result
    }

    /** Returns the number of finite strings returned so far. */
    public fun size(): Int = count
}
