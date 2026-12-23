package com.oddlyclever.kucene.store.automaton

import com.oddlyclever.kucene.store.ArrayTimSorter
import com.oddlyclever.kucene.store.index.FixedBitSet

/**
 * Pair of automaton states used by [Operations.intersection] and automaton equivalence utilities.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.StatePair`.
 */
public class StatePair internal constructor(
    internal var s: Int,
    /** First state. */
    public val s1: Int,
    /** Second state. */
    public val s2: Int,
) {
    /** Constructs a new state pair without an assigned target state index. */
    public constructor(s1: Int, s2: Int) : this(-1, s1, s2)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StatePair) return false
        return s1 == other.s1 && s2 == other.s2
    }

    override fun hashCode(): Int = s1 * 31 + s2

    override fun toString(): String = "StatePair(s1=$s1 s2=$s2)"
}

/**
 * Construction of basic automata.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.Automata`.
 */
public object Automata {
    /**
     * Maximum UTF-8 term byte length accepted by [makeStringUnion] and [makeBinaryStringUnion],
     * matching Lucene's limit to bound recursion depth.
     */
    public const val MAX_STRING_UNION_TERM_LENGTH: Int = 1000

    /** Returns a new deterministic automaton accepting the empty language. */
    public fun makeEmpty(): Automaton {
        val a = Automaton()
        a.finishState()
        return a
    }

    /** Returns a new deterministic automaton accepting only the empty string. */
    public fun makeEmptyString(): Automaton {
        val a = Automaton()
        a.createState()
        a.setAccept(0, true)
        return a
    }

    /** Returns a new deterministic automaton accepting all Unicode strings. */
    public fun makeAnyString(): Automaton {
        val a = Automaton()
        val s = a.createState()
        a.setAccept(s, true)
        a.addTransition(s, s, MIN_CODE_POINT, MAX_CODE_POINT)
        a.finishState()
        return a
    }

    /** Returns a new deterministic automaton accepting all binary byte sequences (`0..255`). */
    public fun makeAnyBinary(): Automaton {
        val a = Automaton()
        val s = a.createState()
        a.setAccept(s, true)
        a.addTransition(s, s, 0, 255)
        a.finishState()
        return a
    }

    /** Returns a new deterministic automaton accepting all non-empty binary byte sequences. */
    public fun makeNonEmptyBinary(): Automaton {
        val a = Automaton()
        val s1 = a.createState()
        val s2 = a.createState()
        a.setAccept(s2, true)
        a.addTransition(s1, s2, 0, 255)
        a.addTransition(s2, s2, 0, 255)
        a.finishState()
        return a
    }

    /** Returns a new deterministic automaton accepting any single Unicode code point. */
    public fun makeAnyChar(): Automaton = makeCharRange(MIN_CODE_POINT, MAX_CODE_POINT)

    /** Appends a transition accepting any single Unicode code point from [state], returning the new state. */
    public fun appendAnyChar(a: Automaton, state: Int): Int {
        val newState = a.createState()
        a.addTransition(state, newState, MIN_CODE_POINT, MAX_CODE_POINT)
        return newState
    }

    /** Returns a new deterministic automaton accepting only the single code point [c]. */
    public fun makeChar(c: Int): Automaton = makeCharRange(c, c)

    /**
     * Returns a new deterministic and minimal automaton accepting all case-insensitive Unicode
     * equivalents of code point [c].
     */
    public fun makeCaseInsensitiveChar(c: Int): Automaton = makeCharSet(toCaseInsensitiveChar(c))

    /** Appends a transition for single code point [c] from [state], returning the new state. */
    public fun appendChar(a: Automaton, state: Int, c: Int): Int {
        val newState = a.createState()
        a.addTransition(state, newState, c, c)
        return newState
    }

    /**
     * Returns a new deterministic automaton accepting any single code point in `[min, max]`
     * (inclusive), or the empty language if `min > max`.
     */
    public fun makeCharRange(min: Int, max: Int): Automaton {
        if (min > max) {
            return makeEmpty()
        }
        val a = Automaton()
        val s1 = a.createState()
        val s2 = a.createState()
        a.setAccept(s2, true)
        a.addTransition(s1, s2, min, max)
        a.finishState()
        return a
    }

    /** Returns a new minimal deterministic automaton accepting any single code point in [codepoints]. */
    public fun makeCharSet(codepoints: IntArray): Automaton = makeCharClass(codepoints, codepoints)

    /**
     * Returns a new automaton accepting any single code point falling in `[starts[i], ends[i]]`.
     */
    public fun makeCharClass(starts: IntArray, ends: IntArray): Automaton {
        require(starts.size == ends.size) { "starts must match ends" }
        if (starts.isEmpty()) {
            return makeEmpty()
        }
        val a = Automaton()
        val s1 = a.createState()
        val s2 = a.createState()
        a.setAccept(s2, true)
        for (i in starts.indices) {
            a.addTransition(s1, s2, starts[i], ends[i])
        }
        a.finishState()
        return a
    }

    /** Returns a new deterministic automaton accepting the single given string [s]. */
    public fun makeString(s: String): Automaton {
        val a = Automaton()
        var lastState = a.createState()
        var i = 0
        while (i < s.length) {
            val state = a.createState()
            val cp = codePointAt(s, i)
            a.addTransition(lastState, state, cp)
            lastState = state
            i += charCount(cp)
        }
        a.setAccept(lastState, true)
        a.finishState()
        return a
    }

    /**
     * Returns a new deterministic and minimal automaton accepting the string [s] and its
     * case-insensitive Unicode equivalents.
     */
    public fun makeCaseInsensitiveString(s: String): Automaton {
        val a = Automaton()
        var lastState = a.createState()
        var i = 0
        while (i < s.length) {
            val state = a.createState()
            val cp = codePointAt(s, i)
            for (alt in toCaseInsensitiveChar(cp)) {
                a.addTransition(lastState, state, alt)
            }
            lastState = state
            i += charCount(cp)
        }
        a.setAccept(lastState, true)
        a.finishState()
        return a
    }

    private fun toCaseInsensitiveChar(codepoint: Int): IntArray {
        var buf = IntArray(4)
        var size = 0
        CaseExpansion.expand(codepoint) { variant ->
            if (size == buf.size) buf = growIntArray(buf, size + 1)
            buf[size++] = variant
        }
        val out = buf.copyOf(size)
        out.sort()
        return out
    }

    /**
     * Returns a new deterministic automaton accepting the single string represented by [length]
     * Unicode code points starting at [offset] in [word].
     */
    public fun makeString(word: IntArray, offset: Int = 0, length: Int = word.size - offset): Automaton {
        val a = Automaton()
        a.createState()
        var s = 0
        for (i in offset until offset + length) {
            val s2 = a.createState()
            a.addTransition(s, s2, word[i])
            s = s2
        }
        a.setAccept(s, true)
        a.finishState()
        return a
    }

    /** Returns a new deterministic automaton accepting the single binary byte sequence [term]. */
    public fun makeBinary(term: ByteArray, offset: Int = 0, length: Int = term.size - offset): Automaton {
        val a = Automaton()
        var lastState = a.createState()
        for (i in 0 until length) {
            val state = a.createState()
            val label = term[offset + i].toInt() and 0xFF
            a.addTransition(lastState, state, label)
            lastState = state
        }
        a.setAccept(lastState, true)
        a.finishState()
        return a
    }

    private fun suffixIsZeros(bytes: ByteArray, len: Int): Boolean {
        for (i in len until bytes.size) {
            if (bytes[i].toInt() != 0) return false
        }
        return true
    }

    /**
     * Creates a new deterministic, minimal automaton accepting all binary byte terms in the
     * specified lexicographical interval (`null` denotes open-ended bound and requires the
     * corresponding inclusive flag to be `true`).
     */
    public fun makeBinaryInterval(
        min: ByteArray?,
        minInclusive: Boolean,
        max: ByteArray?,
        maxInclusive: Boolean,
    ): Automaton {
        require(min != null || minInclusive) {
            "minInclusive must be true when min is null (open ended)"
        }
        require(max != null || maxInclusive) {
            "maxInclusive must be true when max is null (open ended)"
        }

        val resolvedMin: ByteArray
        val resolvedMinInclusive: Boolean
        if (min == null) {
            resolvedMin = ByteArray(0)
            resolvedMinInclusive = true
        } else {
            resolvedMin = min
            resolvedMinInclusive = minInclusive
        }

        val cmp: Int
        if (max != null) {
            cmp = compareUnsignedBytes(resolvedMin, b = max)
        } else {
            cmp = -1
            if (resolvedMin.isEmpty()) {
                return if (resolvedMinInclusive) makeAnyBinary() else makeNonEmptyBinary()
            }
        }

        if (cmp == 0) {
            return if (!resolvedMinInclusive || !maxInclusive) {
                makeEmpty()
            } else {
                makeBinary(resolvedMin)
            }
        } else if (cmp > 0) {
            return makeEmpty()
        }

        if (max != null && startsWithBytes(max, resolvedMin) && suffixIsZeros(max, resolvedMin.size)) {
            var maxLength = max.size
            if (!maxInclusive) {
                maxLength--
            }
            if (maxLength == resolvedMin.size) {
                return if (!resolvedMinInclusive) makeEmpty() else makeBinary(resolvedMin)
            }

            val a = Automaton()
            var lastState = a.createState()
            for (i in resolvedMin.indices) {
                val state = a.createState()
                val label = resolvedMin[i].toInt() and 0xFF
                a.addTransition(lastState, state, label)
                lastState = state
            }
            if (resolvedMinInclusive) {
                a.setAccept(lastState, true)
            }
            for (i in resolvedMin.size until maxLength) {
                val state = a.createState()
                a.addTransition(lastState, state, 0)
                a.setAccept(state, true)
                lastState = state
            }
            a.finishState()
            return a
        }

        val a = Automaton()
        val startState = a.createState()
        val sinkState = a.createState()
        a.setAccept(sinkState, true)
        a.addTransition(sinkState, sinkState, 0, 255)

        var equalPrefix = true
        var lastState = startState
        var firstMaxState = -1
        var sharedPrefixLength = 0

        for (i in resolvedMin.indices) {
            val minLabel = resolvedMin[i].toInt() and 0xFF
            val maxLabel = if (max != null && equalPrefix && i < max.size) {
                max[i].toInt() and 0xFF
            } else {
                -1
            }

            val nextState = if (resolvedMinInclusive &&
                i == resolvedMin.size - 1 &&
                (!equalPrefix || minLabel != maxLabel)
            ) {
                sinkState
            } else {
                a.createState()
            }

            if (equalPrefix) {
                if (minLabel == maxLabel) {
                    a.addTransition(lastState, nextState, minLabel)
                } else if (max == null) {
                    equalPrefix = false
                    sharedPrefixLength = 0
                    a.addTransition(lastState, sinkState, minLabel + 1, 0xFF)
                    a.addTransition(lastState, nextState, minLabel)
                } else {
                    a.addTransition(lastState, nextState, minLabel)
                    if (maxLabel > minLabel + 1) {
                        a.addTransition(lastState, sinkState, minLabel + 1, maxLabel - 1)
                    }
                    if (maxInclusive || i < max.size - 1) {
                        firstMaxState = a.createState()
                        if (i < max.size - 1) {
                            a.setAccept(firstMaxState, true)
                        }
                        a.addTransition(lastState, firstMaxState, maxLabel)
                    }
                    equalPrefix = false
                    sharedPrefixLength = i
                }
            } else {
                a.addTransition(lastState, nextState, minLabel)
                if (minLabel < 255) {
                    a.addTransition(lastState, sinkState, minLabel + 1, 255)
                }
            }
            lastState = nextState
        }

        if (!equalPrefix && lastState != sinkState && lastState != startState) {
            a.addTransition(lastState, sinkState, 0, 255)
        }

        if (resolvedMinInclusive) {
            a.setAccept(lastState, true)
        }

        if (max != null) {
            if (firstMaxState == -1) {
                sharedPrefixLength = resolvedMin.size
            } else {
                lastState = firstMaxState
                sharedPrefixLength++
            }
            for (i in sharedPrefixLength until max.size) {
                val maxLabel = max[i].toInt() and 0xFF
                if (maxLabel > 0) {
                    a.addTransition(lastState, sinkState, 0, maxLabel - 1)
                }
                if (maxInclusive || i < max.size - 1) {
                    val nextState = a.createState()
                    if (i < max.size - 1) {
                        a.setAccept(nextState, true)
                    }
                    a.addTransition(lastState, nextState, maxLabel)
                    lastState = nextState
                }
            }
            if (maxInclusive) {
                a.setAccept(lastState, true)
            }
        }

        a.finishState()
        return a
    }

    private fun anyOfRightLength(builder: Automaton.Builder, x: String, n: Int): Int {
        val s = builder.createState()
        if (x.length == n) {
            builder.setAccept(s, true)
        } else {
            builder.addTransition(s, anyOfRightLength(builder, x, n + 1), '0'.code, '9'.code)
        }
        return s
    }

    private fun atLeast(
        builder: Automaton.Builder,
        x: String,
        n: Int,
        initials: MutableList<Int>,
        zeros: Boolean,
    ): Int {
        val s = builder.createState()
        if (x.length == n) {
            builder.setAccept(s, true)
        } else {
            if (zeros) {
                initials.add(s)
            }
            val c = x[n]
            builder.addTransition(s, atLeast(builder, x, n + 1, initials, zeros && c == '0'), c.code)
            if (c < '9') {
                builder.addTransition(s, anyOfRightLength(builder, x, n + 1), c.code + 1, '9'.code)
            }
        }
        return s
    }

    private fun atMost(builder: Automaton.Builder, x: String, n: Int): Int {
        val s = builder.createState()
        if (x.length == n) {
            builder.setAccept(s, true)
        } else {
            val c = x[n]
            builder.addTransition(s, atMost(builder, x, n + 1), c.code)
            if (c > '0') {
                builder.addTransition(s, anyOfRightLength(builder, x, n + 1), '0'.code, c.code - 1)
            }
        }
        return s
    }

    private fun between(
        builder: Automaton.Builder,
        x: String,
        y: String,
        n: Int,
        initials: MutableList<Int>,
        zeros: Boolean,
    ): Int {
        val s = builder.createState()
        if (x.length == n) {
            builder.setAccept(s, true)
        } else {
            if (zeros) {
                initials.add(s)
            }
            val cx = x[n]
            val cy = y[n]
            if (cx == cy) {
                builder.addTransition(
                    s,
                    between(builder, x, y, n + 1, initials, zeros && cx == '0'),
                    cx.code,
                )
            } else {
                builder.addTransition(s, atLeast(builder, x, n + 1, initials, zeros && cx == '0'), cx.code)
                builder.addTransition(s, atMost(builder, y, n + 1), cy.code)
                if (cx.code + 1 < cy.code) {
                    builder.addTransition(
                        s,
                        anyOfRightLength(builder, x, n + 1),
                        cx.code + 1,
                        cy.code - 1,
                    )
                }
            }
        }
        return s
    }

    /**
     * Returns a new automaton accepting decimal non-negative integers in `[min, max]`.
     * If [digits] > 0, strings must be zero-padded to exactly [digits] characters; otherwise any
     * number of leading zeros is allowed.
     */
    public fun makeDecimalInterval(min: Int, max: Int, digits: Int): Automaton {
        var x = min.toString()
        var y = max.toString()
        require(min <= max && (digits <= 0 || y.length <= digits)) {
            "Invalid decimal interval [$min, $max] with digits=$digits"
        }
        val d = if (digits > 0) digits else y.length
        if (x.length < d) {
            x = "0".repeat(d - x.length) + x
        }
        if (y.length < d) {
            y = "0".repeat(d - y.length) + y
        }

        val builder = Automaton.Builder()
        if (digits <= 0) {
            builder.createState()
        }
        val initials = ArrayList<Int>()
        between(builder, x, y, 0, initials, digits <= 0)

        val a1 = builder.finish()
        if (digits <= 0) {
            a1.addTransition(0, 0, '0'.code)
            for (p in initials) {
                a1.addEpsilon(0, p)
            }
            a1.finishState()
        }
        return Operations.removeDeadStates(a1)
    }

    /**
     * Returns a new deterministic, minimal code-point automaton accepting the union of sorted UTF-8
     * byte strings in [utf8Strings].
     */
    public fun makeStringUnion(utf8Strings: Iterable<ByteArray>): Automaton {
        val iter = utf8Strings.iterator()
        if (!iter.hasNext()) return makeEmpty()
        return StringsToAutomaton.build(iter, asBinary = false)
    }

    /**
     * Returns a new deterministic, minimal code-point automaton accepting the union of sorted UTF-8
     * byte strings from [utf8Strings].
     */
    public fun makeStringUnion(utf8Strings: Iterator<ByteArray>): Automaton {
        if (!utf8Strings.hasNext()) return makeEmpty()
        return StringsToAutomaton.build(utf8Strings, asBinary = false)
    }

    /**
     * Returns a new deterministic, minimal binary (byte-labeled) automaton accepting the union of
     * sorted UTF-8 byte strings in [utf8Strings].
     */
    public fun makeBinaryStringUnion(utf8Strings: Iterable<ByteArray>): Automaton {
        val iter = utf8Strings.iterator()
        if (!iter.hasNext()) return makeEmpty()
        return StringsToAutomaton.build(iter, asBinary = true)
    }

    /**
     * Returns a new deterministic, minimal binary (byte-labeled) automaton accepting the union of
     * sorted UTF-8 byte strings from [utf8Strings].
     */
    public fun makeBinaryStringUnion(utf8Strings: Iterator<ByteArray>): Automaton {
        if (!utf8Strings.hasNext()) return makeEmpty()
        return StringsToAutomaton.build(utf8Strings, asBinary = true)
    }
}

/**
 * Daciuk-Mihov-Watson-Watson incremental minimal acyclic DFA builder for sorted UTF-8 inputs.
 */
private class StringsToAutomaton {
    private class State(val id: Int) {
        var labels: IntArray = NO_LABELS
        var states: Array<State> = NO_STATES
        var isFinal: Boolean = false

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is State) return false
            if (isFinal != other.isFinal || !labels.contentEquals(other.labels)) return false
            if (states.size != other.states.size) return false
            for (i in states.indices) {
                if (states[i] !== other.states[i]) return false
            }
            return true
        }

        override fun hashCode(): Int {
            var hash = if (isFinal) 1 else 0
            hash = hash xor (hash * 31 + labels.size)
            for (c in labels) {
                hash = hash xor (hash * 31 + c)
            }
            for (s in states) {
                hash = hash xor (s.id * 0x9E3779B9.toInt())
            }
            return hash
        }

        fun hasChildren(): Boolean = labels.isNotEmpty()

        fun newState(label: Int, idAllocator: () -> Int): State {
            labels = labels.copyOf(labels.size + 1)
            states = states.copyOf(states.size + 1).let { arr ->
                @Suppress("UNCHECKED_CAST")
                arr as Array<State>
            }
            labels[labels.lastIndex] = label
            val created = State(idAllocator())
            states[states.lastIndex] = created
            return created
        }

        fun lastChild(): State = states[states.lastIndex]

        fun lastChild(label: Int): State? {
            val index = labels.lastIndex
            return if (index >= 0 && labels[index] == label) states[index] else null
        }

        fun replaceLastChild(state: State) {
            states[states.lastIndex] = state
        }

        companion object {
            private val NO_LABELS = IntArray(0)
            private val NO_STATES = emptyArray<State>()
        }
    }

    private var nextNodeId: Int = 0
    private var stateRegistry: HashMap<State, State>? = HashMap()
    private val root: State = State(nextNodeId++)
    private var previous: ByteArray? = null

    private fun allocateId(): Int = nextNodeId++

    private fun convert(a: Automaton.Builder, s: State, visited: HashMap<Int, Int>): Int {
        visited[s.id]?.let { return it }
        val converted = a.createState()
        a.setAccept(converted, s.isFinal)
        visited[s.id] = converted
        val labels = s.labels
        val targets = s.states
        for (i in labels.indices) {
            a.addTransition(converted, convert(a, targets[i], visited), labels[i])
        }
        return converted
    }

    private fun completeAndConvert(): Automaton {
        val registry = stateRegistry ?: throw IllegalStateException("Already built")
        if (root.hasChildren()) {
            replaceOrRegister(root, registry)
        }
        stateRegistry = null
        val a = Automaton.Builder()
        convert(a, root, HashMap())
        return a.finish()
    }

    private fun add(current: ByteArray, asBinary: Boolean) {
        require(current.size <= Automata.MAX_STRING_UNION_TERM_LENGTH) {
            "This builder doesn't allow terms larger than ${Automata.MAX_STRING_UNION_TERM_LENGTH} UTF-8 bytes, got ${current.size}"
        }
        val registry = checkNotNull(stateRegistry) { "Automaton already built." }
        val prev = previous
        if (prev != null && compareUnsignedBytes(prev, b = current) > 0) {
            throw IllegalArgumentException("Input must be in sorted UTF-8 order")
        }
        previous = current.copyOf()

        var pos = 0
        val max = current.size
        var state = root
        if (asBinary) {
            while (pos < max) {
                val next = state.lastChild(current[pos].toInt() and 0xFF) ?: break
                state = next
                pos++
            }
        } else {
            while (pos < max) {
                val packed = decodeUtf8CodePoint(current, pos, max)
                val cp = (packed ushr 3).toInt()
                val numBytes = (packed and 7L).toInt()
                val next = state.lastChild(cp) ?: break
                state = next
                pos += numBytes
            }
        }

        if (state.hasChildren()) {
            replaceOrRegister(state, registry)
        }

        if (asBinary) {
            while (pos < max) {
                state = state.newState(current[pos].toInt() and 0xFF, ::allocateId)
                pos++
            }
        } else {
            while (pos < max) {
                val packed = decodeUtf8CodePoint(current, pos, max)
                val cp = (packed ushr 3).toInt()
                val numBytes = (packed and 7L).toInt()
                state = state.newState(cp, ::allocateId)
                pos += numBytes
            }
        }
        state.isFinal = true
    }

    private fun replaceOrRegister(state: State, registry: HashMap<State, State>) {
        val child = state.lastChild()
        if (child.hasChildren()) {
            replaceOrRegister(child, registry)
        }
        val registered = registry[child]
        if (registered != null) {
            state.replaceLastChild(registered)
        } else {
            registry[child] = child
        }
    }

    companion object {
        fun build(input: Iterator<ByteArray>, asBinary: Boolean): Automaton {
            val builder = StringsToAutomaton()
            while (input.hasNext()) {
                builder.add(input.next(), asBinary)
            }
            return builder.completeAndConvert()
        }
    }
}

internal fun mix32(k: Int): Int {
    var h = k * 0x85EBCA6B.toInt()
    h = h xor (h ushr 13)
    h *= 0xC2B2AE35.toInt()
    return h xor (h ushr 16)
}

internal abstract class IntSet {
    abstract fun getArray(): IntArray
    abstract fun size(): Int
    abstract fun longHashCode(): Long

    override fun hashCode(): Int = longHashCode().hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IntSet) return false
        if (longHashCode() != other.longHashCode()) return false
        val sz = size()
        if (sz != other.size()) return false
        val a = getArray()
        val b = other.getArray()
        for (i in 0 until sz) {
            if (a[i] != b[i]) return false
        }
        return true
    }
}

internal class FrozenIntSet(
    val values: IntArray,
    val hashCodeValue: Long,
    val state: Int,
) : IntSet() {
    override fun getArray(): IntArray = values
    override fun size(): Int = values.size
    override fun longHashCode(): Long = hashCodeValue
}

internal class StateSet(initialCapacity: Int) : IntSet() {
    private val inner = HashMap<Int, Int>(initialCapacity)
    private var cachedHashCode: Long = 0L
    private var hashUpdated: Boolean = true
    private var arrayUpdated: Boolean = true
    private var arrayCache: IntArray = IntArray(0)

    fun incr(state: Int) {
        val prev = inner[state]
        if (prev == null) {
            inner[state] = 1
            keyChanged()
        } else {
            inner[state] = prev + 1
        }
    }

    fun decr(state: Int) {
        val prev = inner[state] ?: error("state $state missing from StateSet")
        if (prev <= 1) {
            inner.remove(state)
            keyChanged()
        } else {
            inner[state] = prev - 1
        }
    }

    fun reset() {
        inner.clear()
        keyChanged()
    }

    fun freeze(state: Int): FrozenIntSet = FrozenIntSet(getArray().copyOf(size()), longHashCode(), state)

    private fun keyChanged() {
        hashUpdated = false
        arrayUpdated = false
    }

    override fun getArray(): IntArray {
        if (arrayUpdated) return arrayCache
        val sz = inner.size
        arrayCache = IntArray(sz)
        var i = 0
        for (key in inner.keys) {
            arrayCache[i++] = key
        }
        arrayCache.sort()
        arrayUpdated = true
        return arrayCache
    }

    override fun size(): Int = inner.size

    override fun longHashCode(): Long {
        if (hashUpdated) return cachedHashCode
        var h = inner.size.toLong()
        for (key in inner.keys) {
            h += mix32(key).toLong()
        }
        cachedHashCode = h
        hashUpdated = true
        return h
    }
}

internal class TransitionList {
    var transitions: IntArray = IntArray(3)
    var next: Int = 0

    fun add(t: Transition) {
        if (transitions.size < next + 3) {
            transitions = growIntArray(transitions, next + 3)
        }
        transitions[next] = t.dest
        transitions[next + 1] = t.min
        transitions[next + 2] = t.max
        next += 3
    }
}

internal class PointTransitions {
    var point: Int = 0
    val ends: TransitionList = TransitionList()
    val starts: TransitionList = TransitionList()

    fun reset(point: Int) {
        this.point = point
        ends.next = 0
        starts.next = 0
    }
}

internal class PointTransitionSet {
    var count: Int = 0
    var points: Array<PointTransitions> = Array(5) { PointTransitions() }

    private val map = HashMap<Int, PointTransitions>()
    private var useHash: Boolean = false

    private val pointComparator: Comparator<PointTransitions> =
        Comparator { a, b -> a.point.compareTo(b.point) }

    private var pointSorter: ArrayTimSorter<PointTransitions> =
        ArrayTimSorter(points, pointComparator, maxOf(1, points.size ushr 6))

    private fun next(point: Int): PointTransitions {
        if (count == points.size) {
            val newSize = count + (count ushr 1) + 4
            val old = points
            points = Array(newSize) { idx -> if (idx < old.size) old[idx] else PointTransitions() }
            pointSorter = ArrayTimSorter(points, pointComparator, maxOf(1, points.size ushr 6))
        }
        val p = points[count]
        p.reset(point)
        count++
        return p
    }

    private fun find(point: Int): PointTransitions {
        if (useHash) {
            var p = map[point]
            if (p == null) {
                p = next(point)
                map[point] = p
            }
            return p
        } else {
            for (i in 0 until count) {
                if (points[i].point == point) {
                    return points[i]
                }
            }
            val p = next(point)
            if (count == HASHMAP_CUTOVER) {
                for (i in 0 until count) {
                    map[points[i].point] = points[i]
                }
                useHash = true
            }
            return p
        }
    }

    fun reset() {
        if (useHash) {
            map.clear()
            useHash = false
        }
        count = 0
    }

    fun sort() {
        if (count > 1) {
            pointSorter.sort(0, count)
        }
    }

    fun add(t: Transition) {
        find(t.min).starts.add(t)
        find(1 + t.max).ends.add(t)
    }

    companion object {
        private const val HASHMAP_CUTOVER = 30
    }
}

/**
 * Operations over [Automaton] instances: concatenation, union, intersection, complement,
 * repetition, determinization, reachability cleanup, prefix/suffix extraction, reversal, and
 * topological sorting.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.Operations`.
 */
public object Operations {
    /**
     * Default maximum effort that [determinize] spends before throwing
     * [TooComplexToDeterminizeException].
     */
    public const val DEFAULT_DETERMINIZE_WORK_LIMIT: Int = 10000

    /** Returns an automaton accepting the concatenation of two automata [a1] and [a2]. */
    public fun concatenate(a1: Automaton, a2: Automaton): Automaton = concatenate(listOf(a1, a2))

    /**
     * Returns an automaton accepting the concatenation of the languages of [list].
     */
    public fun concatenate(list: List<Automaton>): Automaton {
        val result = Automaton()
        for (a in list) {
            if (a.getNumStates() == 0) {
                return Automata.makeEmpty()
            }
            val numStates = a.getNumStates()
            for (s in 0 until numStates) {
                result.createState()
            }
        }

        var stateOffset = 0
        val t = Transition()
        for (i in list.indices) {
            val a = list[i]
            val numStates = a.getNumStates()
            val nextA = if (i == list.lastIndex) null else list[i + 1]

            for (s in 0 until numStates) {
                var numTransitions = a.initTransition(s, t)
                for (j in 0 until numTransitions) {
                    a.getNextTransition(t)
                    result.addTransition(stateOffset + s, stateOffset + t.dest, t.min, t.max)
                }

                if (a.isAccept(s)) {
                    var followA = nextA
                    var followOffset = stateOffset
                    var upto = i + 1
                    while (true) {
                        if (followA != null) {
                            numTransitions = followA.initTransition(0, t)
                            for (j in 0 until numTransitions) {
                                followA.getNextTransition(t)
                                result.addTransition(
                                    stateOffset + s,
                                    followOffset + numStates + t.dest,
                                    t.min,
                                    t.max,
                                )
                            }
                            if (followA.isAccept(0)) {
                                followOffset += followA.getNumStates()
                                followA = if (upto == list.lastIndex) null else list[upto + 1]
                                upto++
                            } else {
                                break
                            }
                        } else {
                            result.setAccept(stateOffset + s, true)
                            break
                        }
                    }
                }
            }
            stateOffset += numStates
        }

        if (result.getNumStates() == 0) {
            result.createState()
        }
        result.finishState()
        return removeDeadStates(result)
    }

    /**
     * Returns an automaton accepting the union of the empty string and the language of [a].
     */
    public fun optional(a: Automaton): Automaton {
        if (a.getNumStates() > 0 && a.isAccept(0)) {
            return a
        }

        var hasTransitionsToInitialState = false
        val t = Transition()
        outer@ for (state in 0 until a.getNumStates()) {
            val count = a.initTransition(state, t)
            for (i in 0 until count) {
                a.getNextTransition(t)
                if (t.dest == 0) {
                    hasTransitionsToInitialState = true
                    break@outer
                }
            }
        }

        if (!hasTransitionsToInitialState) {
            val result = Automaton()
            result.copy(a)
            if (result.getNumStates() == 0) {
                result.createState()
            }
            result.setAccept(0, true)
            return result
        }

        val result = Automaton()
        result.createState()
        result.setAccept(0, true)
        if (a.getNumStates() > 0) {
            result.copy(a)
            result.addEpsilon(0, 1)
        }
        result.finishState()
        return result
    }

    /**
     * Returns an automaton accepting the Kleene star (zero or more concatenated repetitions) of [a].
     */
    public fun repeat(a: Automaton): Automaton {
        if (a.getNumStates() == 0) {
            return a
        }
        if (a.isAccept(0) && a.getAcceptStates().cardinality() == 1) {
            return a
        }

        val builder = Automaton.Builder()
        builder.createState()
        builder.setAccept(0, true)
        val t = Transition()

        val stateMap = IntArray(a.getNumStates())
        for (state in 0 until a.getNumStates()) {
            if (!a.isAccept(state)) {
                stateMap[state] = builder.createState()
            } else if (a.getNumTransitions(state) == 0) {
                stateMap[state] = 0
            } else {
                val newState = builder.createState()
                stateMap[state] = newState
                builder.setAccept(newState, true)
            }
        }

        for (state in 0 until a.getNumStates()) {
            val src = stateMap[state]
            val count = a.initTransition(state, t)
            for (i in 0 until count) {
                a.getNextTransition(t)
                builder.addTransition(src, stateMap[t.dest], t.min, t.max)
            }
        }

        var count = a.initTransition(0, t)
        for (i in 0 until count) {
            a.getNextTransition(t)
            builder.addTransition(0, stateMap[t.dest], t.min, t.max)
        }

        val accepts = a.getAcceptStates()
        var s = accepts.nextSetBit(0)
        while (s != -1) {
            if (stateMap[s] != 0) {
                count = a.initTransition(0, t)
                for (i in 0 until count) {
                    a.getNextTransition(t)
                    builder.addTransition(stateMap[s], stateMap[t.dest], t.min, t.max)
                }
            }
            s = accepts.nextSetBit(s + 1)
        }

        return removeDeadStates(builder.finish())
    }

    /**
     * Returns an automaton accepting [count] or more concatenated repetitions of [a].
     */
    public fun repeat(a: Automaton, count: Int): Automaton {
        if (count == 0) {
            return repeat(a)
        }
        val list = ArrayList<Automaton>(count + 1)
        repeat(count) { list.add(a) }
        list.add(repeat(a))
        return concatenate(list)
    }

    /**
     * Returns an automaton accepting between [min] and [max] (inclusive) concatenated repetitions
     * of [a].
     */
    public fun repeat(a: Automaton, min: Int, max: Int): Automaton {
        if (min > max) {
            return Automata.makeEmpty()
        }

        val b = when (min) {
            0 -> Automata.makeEmptyString()
            1 -> Automaton().apply { copy(a) }
            else -> concatenate(List(min) { a })
        }

        var prevAcceptStates = toSet(b, 0)
        val builder = Automaton.Builder()
        builder.copy(b)
        for (i in min until max) {
            val numStates = builder.getNumStates()
            builder.copy(a)
            for (s in prevAcceptStates) {
                builder.addEpsilon(s, numStates)
            }
            prevAcceptStates = toSet(a, numStates)
        }

        return removeDeadStates(builder.finish())
    }

    private fun toSet(a: Automaton, offset: Int): List<Int> {
        val result = ArrayList<Int>()
        val isAccept = a.getAcceptStates()
        var upto = isAccept.nextSetBit(0)
        while (upto != -1) {
            result.add(offset + upto)
            upto = isAccept.nextSetBit(upto + 1)
        }
        return result
    }

    /**
     * Returns a deterministic automaton accepting the complement of the language of [a].
     *
     * @throws TooComplexToDeterminizeException if determinizing requires more than
     * [determinizeWorkLimit] effort.
     */
    public fun complement(
        a: Automaton,
        determinizeWorkLimit: Int = DEFAULT_DETERMINIZE_WORK_LIMIT,
    ): Automaton {
        val total = totalize(determinize(a, determinizeWorkLimit))
        val numStates = total.getNumStates()
        for (p in 0 until numStates) {
            total.setAccept(p, !total.isAccept(p))
        }
        return removeDeadStates(total)
    }

    /**
     * Returns a deterministic automaton accepting the intersection of [a1] and the complement of
     * [a2].
     */
    public fun minus(
        a1: Automaton,
        a2: Automaton,
        determinizeWorkLimit: Int = DEFAULT_DETERMINIZE_WORK_LIMIT,
    ): Automaton {
        if (isEmpty(a1) || a1 === a2) {
            return Automata.makeEmpty()
        }
        if (isEmpty(a2)) {
            return a1
        }
        return intersection(a1, complement(a2, determinizeWorkLimit))
    }

    /**
     * Returns an automaton accepting the intersection of [a1] and [a2].
     */
    public fun intersection(a1: Automaton, a2: Automaton): Automaton {
        if (a1 === a2) return a1
        if (a1.getNumStates() == 0) return a1
        if (a2.getNumStates() == 0) return a2

        val transitions1 = a1.getSortedTransitions()
        val transitions2 = a2.getSortedTransitions()
        val c = Automaton()
        c.createState()
        val worklist = ArrayDeque<StatePair>()
        val newStates = HashMap<StatePair, StatePair>()
        var p = StatePair(0, 0, 0)
        worklist.addLast(p)
        newStates[p] = p

        while (worklist.isNotEmpty()) {
            p = worklist.removeFirst()
            c.setAccept(p.s, a1.isAccept(p.s1) && a2.isAccept(p.s2))
            val t1 = transitions1[p.s1]
            val t2 = transitions2[p.s2]
            var b2 = 0
            for (n1 in t1.indices) {
                while (b2 < t2.size && t2[b2].max < t1[n1].min) {
                    b2++
                }
                var n2 = b2
                while (n2 < t2.size && t1[n1].max >= t2[n2].min) {
                    if (t2[n2].max >= t1[n1].min) {
                        val q = StatePair(t1[n1].dest, t2[n2].dest)
                        var r = newStates[q]
                        if (r == null) {
                            q.s = c.createState()
                            worklist.addLast(q)
                            newStates[q] = q
                            r = q
                        }
                        val min = maxOf(t1[n1].min, t2[n2].min)
                        val max = minOf(t1[n1].max, t2[n2].max)
                        c.addTransition(p.s, r.s, min, max)
                    }
                    n2++
                }
            }
        }
        c.finishState()
        return removeDeadStates(c)
    }

    /** Returns `true` if [a] has states unreachable from initial state `0` or unable to reach an accept state. */
    public fun hasDeadStates(a: Automaton): Boolean {
        val liveStates = getLiveStates(a)
        return liveStates.cardinality() < a.getNumStates()
    }

    /** Returns `true` if there are dead states reachable from initial state `0`. */
    public fun hasDeadStatesFromInitial(a: Automaton): Boolean {
        val reachableFromInitial = getLiveStatesFromInitial(a)
        val reachableFromAccept = getLiveStatesToAccept(a)
        reachableFromInitial.andNot(reachableFromAccept)
        return !reachableFromInitial.isEmpty()
    }

    /** Returns `true` if there are dead states that can reach an accept state. */
    public fun hasDeadStatesToAccept(a: Automaton): Boolean {
        val reachableFromInitial = getLiveStatesFromInitial(a)
        val reachableFromAccept = getLiveStatesToAccept(a)
        reachableFromAccept.andNot(reachableFromInitial)
        return !reachableFromAccept.isEmpty()
    }

    /** Returns an automaton accepting the union of [a1] and [a2]. */
    public fun union(a1: Automaton, a2: Automaton): Automaton = union(listOf(a1, a2))

    /**
     * Returns an automaton accepting the union of the languages of [list].
     */
    public fun union(list: Collection<Automaton>): Automaton {
        val result = Automaton()
        result.createState()

        for (a in list) {
            result.copy(a)
        }

        var stateOffset = 1
        for (a in list) {
            if (a.getNumStates() == 0) continue
            result.addEpsilon(0, stateOffset)
            stateOffset += a.getNumStates()
        }
        result.finishState()
        return mergeAcceptStatesWithNoTransition(removeDeadStates(result))
    }

    /**
     * Determinizes [a] via powerset construction, throwing [TooComplexToDeterminizeException] if
     * determinization exceeds [workLimit] effort units (`effortLimit = workLimit * 10L`).
     */
    public fun determinize(
        a: Automaton,
        workLimit: Int = DEFAULT_DETERMINIZE_WORK_LIMIT,
    ): Automaton {
        if (a.isDeterministic() || a.getNumStates() <= 1) {
            return a
        }

        val b = Automaton.Builder()
        val initialSet = FrozenIntSet(intArrayOf(0), (mix32(0) + 1).toLong(), 0)
        b.createState()

        val worklist = ArrayDeque<FrozenIntSet>()
        val newState = HashMap<IntSet, Int>()

        worklist.addLast(initialSet)
        b.setAccept(0, a.isAccept(0))
        newState[initialSet] = 0

        val points = PointTransitionSet()
        val statesSet = StateSet(5)
        val t = Transition()

        var effortSpent = 0L
        val effortLimit = workLimit.toLong() * 10L

        while (worklist.isNotEmpty()) {
            val s = worklist.removeFirst()

            effortSpent += s.values.size.toLong()
            if (effortSpent >= effortLimit) {
                throw TooComplexToDeterminizeException(a, workLimit)
            }

            for (s0 in s.values) {
                val numTransitions = a.getNumTransitions(s0)
                a.initTransition(s0, t)
                for (j in 0 until numTransitions) {
                    a.getNextTransition(t)
                    points.add(t)
                }
            }

            if (points.count == 0) {
                continue
            }

            points.sort()

            var lastPoint = -1
            var accCount = 0
            val r = s.state

            for (i in 0 until points.count) {
                val pt = points.points[i]
                val point = pt.point

                if (statesSet.size() > 0) {
                    var q = newState[statesSet]
                    if (q == null) {
                        q = b.createState()
                        val p = statesSet.freeze(q)
                        worklist.addLast(p)
                        b.setAccept(q, accCount > 0)
                        newState[p] = q
                    }
                    b.addTransition(r, q, lastPoint, point - 1)
                }

                var transitions = pt.ends.transitions
                var limit = pt.ends.next
                var j = 0
                while (j < limit) {
                    val dest = transitions[j]
                    statesSet.decr(dest)
                    if (a.isAccept(dest)) accCount--
                    j += 3
                }
                pt.ends.next = 0

                transitions = pt.starts.transitions
                limit = pt.starts.next
                j = 0
                while (j < limit) {
                    val dest = transitions[j]
                    statesSet.incr(dest)
                    if (a.isAccept(dest)) accCount++
                    j += 3
                }
                lastPoint = point
                pt.starts.next = 0
            }
            points.reset()
        }

        return b.finish()
    }

    /** Returns `true` if [a] accepts no strings. */
    public fun isEmpty(a: Automaton): Boolean {
        if (a.getNumStates() == 0) return true
        if (!a.isAccept(0) && a.getNumTransitions(0) == 0) return true
        if (a.isAccept(0)) return false

        val workList = ArrayDeque<Int>()
        val seen = GrowableBitSet(a.getNumStates())
        workList.addLast(0)
        seen.set(0)

        val t = Transition()
        while (workList.isNotEmpty()) {
            val state = workList.removeFirst()
            if (a.isAccept(state)) return false
            val count = a.initTransition(state, t)
            for (i in 0 until count) {
                a.getNextTransition(t)
                if (!seen.get(t.dest)) {
                    workList.addLast(t.dest)
                    seen.set(t.dest)
                }
            }
        }
        return true
    }

    /**
     * Returns `true` if [a] accepts all Unicode code-point strings. [a] must be deterministic.
     */
    public fun isTotal(a: Automaton): Boolean = isTotal(a, MIN_CODE_POINT, MAX_CODE_POINT)

    /**
     * Returns `true` if [a] accepts all strings over `[minAlphabet, maxAlphabet]`. [a] must be
     * deterministic.
     */
    public fun isTotal(a: Automaton, minAlphabet: Int, maxAlphabet: Int): Boolean {
        val states = getLiveStates(a)
        val spare = Transition()
        var seenStates = 0
        var state = states.nextSetBit(0)
        while (state != -1) {
            if (!a.isAccept(state)) return false
            var previousLabel = minAlphabet - 1
            val numTrans = a.getNumTransitions(state)
            for (transition in 0 until numTrans) {
                a.getTransition(state, transition, spare)
                if (spare.min > previousLabel + 1) return false
                previousLabel = spare.max
            }
            if (previousLabel < maxAlphabet) return false
            seenStates++
            if (state == Int.MAX_VALUE) break
            state = states.nextSetBit(state + 1)
        }
        return seenStates > 0
    }

    /**
     * Returns `true` if [s] is accepted by deterministic automaton [a].
     */
    public fun run(a: Automaton, s: String): Boolean {
        require(a.isDeterministic()) { "Automaton must be deterministic" }
        if (a.getNumStates() == 0) return false
        var state = 0
        var i = 0
        while (i < s.length) {
            val cp = codePointAt(s, i)
            val nextState = a.step(state, cp)
            if (nextState == -1) return false
            state = nextState
            i += charCount(cp)
        }
        return a.isAccept(state)
    }

    /**
     * Returns `true` if [length] code points starting at [offset] in [codePoints] are accepted by
     * deterministic automaton [a].
     */
    public fun run(
        a: Automaton,
        codePoints: IntArray,
        offset: Int = 0,
        length: Int = codePoints.size - offset,
    ): Boolean {
        require(a.isDeterministic()) { "Automaton must be deterministic" }
        if (a.getNumStates() == 0) return false
        var state = 0
        for (i in offset until offset + length) {
            val nextState = a.step(state, codePoints[i])
            if (nextState == -1) return false
            state = nextState
        }
        return a.isAccept(state)
    }

    private fun getLiveStates(a: Automaton): GrowableBitSet {
        val live = getLiveStatesFromInitial(a)
        live.and(getLiveStatesToAccept(a))
        return live
    }

    private fun getLiveStatesFromInitial(a: Automaton): GrowableBitSet {
        val numStates = a.getNumStates()
        val live = GrowableBitSet(numStates)
        if (numStates == 0) return live

        val workList = ArrayDeque<Int>()
        live.set(0)
        workList.addLast(0)

        val t = Transition()
        while (workList.isNotEmpty()) {
            val s = workList.removeFirst()
            val count = a.initTransition(s, t)
            for (i in 0 until count) {
                a.getNextTransition(t)
                if (!live.get(t.dest)) {
                    live.set(t.dest)
                    workList.addLast(t.dest)
                }
            }
        }
        return live
    }

    private fun getLiveStatesToAccept(a: Automaton): GrowableBitSet {
        val builder = Automaton.Builder()
        val t = Transition()
        val numStates = a.getNumStates()
        for (s in 0 until numStates) {
            builder.createState()
        }
        for (s in 0 until numStates) {
            val count = a.initTransition(s, t)
            for (i in 0 until count) {
                a.getNextTransition(t)
                builder.addTransition(t.dest, s, t.min, t.max)
            }
        }
        val a2 = builder.finish()

        val workList = ArrayDeque<Int>()
        val live = GrowableBitSet(numStates)
        val acceptBits = a.getAcceptStates()
        var s = acceptBits.nextSetBit(0)
        while (s != -1) {
            live.set(s)
            workList.addLast(s)
            s = acceptBits.nextSetBit(s + 1)
        }

        while (workList.isNotEmpty()) {
            val state = workList.removeFirst()
            val count = a2.initTransition(state, t)
            for (i in 0 until count) {
                a2.getNextTransition(t)
                if (!live.get(t.dest)) {
                    live.set(t.dest)
                    workList.addLast(t.dest)
                }
            }
        }
        return live
    }

    /**
     * Removes states unreachable from initial state `0` or unable to reach any accept state, along
     * with transitions targeting them.
     */
    public fun removeDeadStates(a: Automaton): Automaton {
        val numStates = a.getNumStates()
        val liveSet = getLiveStates(a)
        if (liveSet.cardinality() == numStates) {
            return a
        }

        val map = IntArray(numStates)
        val result = Automaton()
        for (i in 0 until numStates) {
            if (liveSet.get(i)) {
                map[i] = result.createState()
                result.setAccept(map[i], a.isAccept(i))
            }
        }

        val t = Transition()
        for (i in 0 until numStates) {
            if (liveSet.get(i)) {
                val numTransitions = a.initTransition(i, t)
                for (j in 0 until numTransitions) {
                    a.getNextTransition(t)
                    if (liveSet.get(t.dest)) {
                        result.addTransition(map[i], map[t.dest], t.min, t.max)
                    }
                }
            }
        }
        result.finishState()
        return result
    }

    internal fun mergeAcceptStatesWithNoTransition(a: Automaton): Automaton {
        val numStates = a.getNumStates()
        var count = 0
        var acceptWithNoTrans = IntArray(0)
        val acceptStates = a.getAcceptStates()
        for (i in 0 until numStates) {
            if (acceptStates.get(i) && a.getNumTransitions(i) == 0) {
                acceptWithNoTrans = growIntArray(acceptWithNoTrans, count + 1)
                acceptWithNoTrans[count++] = i
            }
        }
        if (count <= 1) return a

        val combined = acceptWithNoTrans.copyOf(count)
        val result = Automaton()
        for (s in 0 until numStates) {
            val remappedS = remap(s, combined)
            while (result.getNumStates() <= remappedS) {
                result.createState()
            }
            if (acceptStates.get(s)) {
                result.setAccept(remappedS, true)
            }
        }

        val t = Transition()
        for (s in 0 until numStates) {
            val remappedSource = remap(s, combined)
            val numTransitions = a.initTransition(s, t)
            for (j in 0 until numTransitions) {
                a.getNextTransition(t)
                val remappedDest = remap(t.dest, combined)
                result.addTransition(remappedSource, remappedDest, t.min, t.max)
            }
        }
        result.finishState()
        return result
    }

    private fun remap(s: Int, combinedStates: IntArray): Int {
        var low = 0
        var high = combinedStates.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val v = combinedStates[mid]
            if (v < s) {
                low = mid + 1
            } else if (v > s) {
                high = mid - 1
            } else {
                return combinedStates[0]
            }
        }
        return if (low <= 1) s else s - (low - 1)
    }

    /**
     * Returns the longest string prefix common to all accepted strings (never `null`). [a] must not
     * contain dead states reachable from the initial state.
     */
    public fun getCommonPrefix(a: Automaton): String {
        if (hasDeadStatesFromInitial(a)) {
            throw IllegalArgumentException("input automaton has dead states")
        }
        if (isEmpty(a)) {
            return ""
        }

        val builder = StringBuilder()
        val scratch = Transition()
        val numStates = a.getNumStates()
        var current = FixedBitSet(numStates)
        var next = FixedBitSet(numStates)
        current.set(0)

        algorithm@ while (true) {
            var label = -1
            var state = current.nextSetBit(0)
            while (state != -1) {
                if (a.isAccept(state)) {
                    break@algorithm
                }
                val numTrans = a.getNumTransitions(state)
                for (transition in 0 until numTrans) {
                    a.getTransition(state, transition, scratch)
                    if (label == -1) {
                        label = scratch.min
                    }
                    if (scratch.min != scratch.max || scratch.min != label) {
                        break@algorithm
                    }
                    next.set(scratch.dest)
                }
                state = if (state + 1 >= current.length) -1 else current.nextSetBit(state + 1)
            }

            if (label == -1) break
            appendCodePoint(builder, label)
            val tmp = current
            current = next
            next = tmp
            next.clear()
        }
        return builder.toString()
    }

    /**
     * Returns the longest byte prefix common to all strings accepted by binary automaton [a].
     */
    public fun getCommonPrefixBytes(a: Automaton): ByteArray {
        val prefix = getCommonPrefix(a)
        val out = ByteArray(prefix.length)
        for (i in prefix.indices) {
            val ch = prefix[i].code
            check(ch <= 255) { "automaton is not binary" }
            out[i] = ch.toByte()
        }
        return out
    }

    /**
     * Alias for [getCommonPrefixBytes], matching Lucene's `Operations.getCommonPrefixBytesRef`
     * (returning `ByteArray` in `kucene-store`, where `BytesRef` is defined in higher modules).
     */
    public fun getCommonPrefixBytesRef(a: Automaton): ByteArray = getCommonPrefixBytes(a)

    /**
     * If deterministic automaton [a] accepts exactly one string, returns its code-point sequence;
     * otherwise returns `null`.
     */
    public fun getSingleton(a: Automaton): IntArray? {
        require(a.isDeterministic()) { "input automaton must be deterministic" }
        var buf = IntArray(8)
        var len = 0
        val visited = HashSet<Int>()
        var s = 0
        val t = Transition()
        while (true) {
            visited.add(s)
            if (!a.isAccept(s)) {
                if (a.getNumTransitions(s) == 1) {
                    a.getTransition(s, 0, t)
                    if (t.min == t.max && !visited.contains(t.dest)) {
                        if (len == buf.size) buf = growIntArray(buf, len + 1)
                        buf[len++] = t.min
                        s = t.dest
                        continue
                    }
                }
            } else if (a.getNumTransitions(s) == 0) {
                return buf.copyOf(len)
            }
            return null
        }
    }

    /**
     * Returns the longest byte suffix common to all strings accepted by binary automaton [a].
     */
    public fun getCommonSuffixBytes(a: Automaton): ByteArray {
        val r = reverse(a)
        val bytes = getCommonPrefixBytes(r)
        bytes.reverse()
        return bytes
    }

    /**
     * Alias for [getCommonSuffixBytes], matching Lucene's `Operations.getCommonSuffixBytesRef`
     * (returning `ByteArray` in `kucene-store`, where `BytesRef` is defined in higher modules).
     */
    public fun getCommonSuffixBytesRef(a: Automaton): ByteArray = getCommonSuffixBytes(a)

    /** Returns an automaton accepting the reverse of the language accepted by [a]. */
    public fun reverse(a: Automaton): Automaton {
        if (isEmpty(a)) {
            return Automaton()
        }

        val numStates = a.getNumStates()
        val builder = Automaton.Builder()
        builder.createState()
        for (s in 0 until numStates) {
            builder.createState()
        }
        builder.setAccept(1, true)

        val t = Transition()
        for (s in 0 until numStates) {
            val numTransitions = a.initTransition(s, t)
            for (i in 0 until numTransitions) {
                a.getNextTransition(t)
                builder.addTransition(t.dest + 1, s + 1, t.min, t.max)
            }
        }

        val result = builder.finish()
        val acceptStates = a.getAcceptStates()
        var s = acceptStates.nextSetBit(0)
        while (s != -1) {
            result.addEpsilon(0, s + 1)
            s = acceptStates.nextSetBit(s + 1)
        }
        result.finishState()
        return removeDeadStates(result)
    }

    internal fun totalize(a: Automaton): Automaton {
        val result = Automaton()
        val numStates = a.getNumStates()
        for (i in 0 until numStates) {
            result.createState()
            result.setAccept(i, a.isAccept(i))
        }

        val deadState = result.createState()
        result.addTransition(deadState, deadState, MIN_CODE_POINT, MAX_CODE_POINT)

        val t = Transition()
        for (i in 0 until numStates) {
            var maxi = MIN_CODE_POINT
            val count = a.initTransition(i, t)
            for (j in 0 until count) {
                a.getNextTransition(t)
                result.addTransition(i, t.dest, t.min, t.max)
                if (t.min > maxi) {
                    result.addTransition(i, deadState, maxi, t.min - 1)
                }
                if (t.max + 1 > maxi) {
                    maxi = t.max + 1
                }
            }
            if (maxi <= MAX_CODE_POINT) {
                result.addTransition(i, deadState, maxi, MAX_CODE_POINT)
            }
        }
        result.finishState()
        return result
    }

    /**
     * Returns a topological ordering of all states reachable from the initial state `0`, throwing
     * [IllegalArgumentException] if the reachable subgraph contains a cycle.
     */
    public fun topoSortStates(a: Automaton): IntArray {
        val numStates = a.getNumStates()
        if (numStates == 0) return IntArray(0)

        val states = IntArray(numStates)
        val visited = GrowableBitSet(numStates)
        val onStack = GrowableBitSet(numStates)
        val nextTransIdx = IntArray(numStates)
        val stack = ArrayDeque<Int>()
        val t = Transition()

        visited.set(0)
        onStack.set(0)
        stack.addLast(0)
        var upto = 0

        while (stack.isNotEmpty()) {
            val state = stack.last()
            val count = a.getNumTransitions(state)
            var pushed = false
            while (nextTransIdx[state] < count) {
                val idx = nextTransIdx[state]++
                a.getTransition(state, idx, t)
                if (!visited.get(t.dest)) {
                    visited.set(t.dest)
                    onStack.set(t.dest)
                    stack.addLast(t.dest)
                    pushed = true
                    break
                } else if (onStack.get(t.dest)) {
                    throw IllegalArgumentException("Input automaton has a cycle.")
                }
            }
            if (!pushed) {
                onStack.clear(state)
                stack.removeLast()
                states[upto++] = state
            }
        }

        val trimmed = if (upto < states.size) states.copyOf(upto) else states
        trimmed.reverse()
        return trimmed
    }
}
