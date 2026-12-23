package com.oddlyclever.kucene.store.automaton

import com.oddlyclever.kucene.store.InPlaceMergeSorter
import com.oddlyclever.kucene.store.index.FixedBitSet

internal const val MIN_CODE_POINT: Int = 0
internal const val MAX_CODE_POINT: Int = 0x10FFFF

internal fun codePointAt(s: CharSequence, index: Int): Int {
    val c1 = s[index]
    if (c1.isHighSurrogate() && index + 1 < s.length) {
        val c2 = s[index + 1]
        if (c2.isLowSurrogate()) {
            return 0x10000 + ((c1.code - 0xD800) shl 10) + (c2.code - 0xDC00)
        }
    }
    return c1.code
}

internal fun codePointAt(s: CharArray, index: Int, limit: Int): Int {
    val c1 = s[index]
    if (c1.isHighSurrogate() && index + 1 < limit) {
        val c2 = s[index + 1]
        if (c2.isLowSurrogate()) {
            return 0x10000 + ((c1.code - 0xD800) shl 10) + (c2.code - 0xDC00)
        }
    }
    return c1.code
}

internal fun charCount(codePoint: Int): Int = if (codePoint >= 0x10000) 2 else 1

internal fun appendCodePoint(sb: StringBuilder, codePoint: Int) {
    if (codePoint < 0x10000) {
        sb.append(codePoint.toChar())
    } else {
        val offset = codePoint - 0x10000
        sb.append((0xD800 + (offset ushr 10)).toChar())
        sb.append((0xDC00 + (offset and 0x3FF)).toChar())
    }
}

/**
 * Decodes one UTF-8 code point starting at [pos] in [bytes], returning `(codePoint.toLong() shl 3) or byteLength`.
 */
internal fun decodeUtf8CodePoint(bytes: ByteArray, pos: Int, end: Int): Long {
    val b0 = bytes[pos].toInt() and 0xFF
    return when {
        b0 < 0x80 -> (b0.toLong() shl 3) or 1L
        (b0 and 0xE0) == 0xC0 -> {
            require(pos + 1 < end) { "Truncated 2-byte UTF-8 sequence at index $pos" }
            val b1 = bytes[pos + 1].toInt() and 0x3F
            val cp = ((b0 and 0x1F) shl 6) or b1
            (cp.toLong() shl 3) or 2L
        }
        (b0 and 0xF0) == 0xE0 -> {
            require(pos + 2 < end) { "Truncated 3-byte UTF-8 sequence at index $pos" }
            val b1 = bytes[pos + 1].toInt() and 0x3F
            val b2 = bytes[pos + 2].toInt() and 0x3F
            val cp = ((b0 and 0x0F) shl 12) or (b1 shl 6) or b2
            (cp.toLong() shl 3) or 3L
        }
        (b0 and 0xF8) == 0xF0 -> {
            require(pos + 3 < end) { "Truncated 4-byte UTF-8 sequence at index $pos" }
            val b1 = bytes[pos + 1].toInt() and 0x3F
            val b2 = bytes[pos + 2].toInt() and 0x3F
            val b3 = bytes[pos + 3].toInt() and 0x3F
            val cp = ((b0 and 0x07) shl 18) or (b1 shl 12) or (b2 shl 6) or b3
            (cp.toLong() shl 3) or 4L
        }
        else -> throw IllegalArgumentException("Invalid UTF-8 lead byte: 0x${b0.toString(16)}")
    }
}

internal fun compareUnsignedBytes(
    a: ByteArray,
    aOff: Int = 0,
    aLen: Int = a.size - aOff,
    b: ByteArray,
    bOff: Int = 0,
    bLen: Int = b.size - bOff,
): Int {
    val limit = minOf(aLen, bLen)
    for (i in 0 until limit) {
        val va = a[aOff + i].toInt() and 0xFF
        val vb = b[bOff + i].toInt() and 0xFF
        if (va != vb) return va - vb
    }
    return aLen - bLen
}

internal fun startsWithBytes(target: ByteArray, prefix: ByteArray): Boolean {
    if (prefix.size > target.size) return false
    for (i in prefix.indices) {
        if (target[i] != prefix[i]) return false
    }
    return true
}

internal fun growIntArray(array: IntArray, minCapacity: Int): IntArray {
    if (array.size >= minCapacity) return array
    val newSize = maxOf(minCapacity, array.size + (array.size ushr 1) + 4)
    return array.copyOf(newSize)
}

/**
 * Dynamically growing pure-Kotlin bitset matching `java.util.BitSet` semantics used inside the
 * automaton package.
 */
internal class GrowableBitSet(initialBits: Int = 64) {
    private var words: LongArray = LongArray(maxOf(1, (initialBits + 63) ushr 6))
    private var wordsInUse: Int = 0

    private fun ensureWordCapacity(wordIndex: Int) {
        if (wordIndex >= words.size) {
            val newSize = maxOf(wordIndex + 1, words.size * 2)
            words = words.copyOf(newSize)
        }
    }

    private fun recalculateWordsInUse() {
        var i = wordsInUse - 1
        while (i >= 0 && words[i] == 0L) {
            i--
        }
        wordsInUse = i + 1
    }

    fun get(bitIndex: Int): Boolean {
        if (bitIndex < 0) throw IndexOutOfBoundsException("bitIndex < 0: $bitIndex")
        val wordIndex = bitIndex ushr 6
        if (wordIndex >= wordsInUse) return false
        return (words[wordIndex] and (1L shl (bitIndex and 63))) != 0L
    }

    fun set(bitIndex: Int) {
        if (bitIndex < 0) throw IndexOutOfBoundsException("bitIndex < 0: $bitIndex")
        val wordIndex = bitIndex ushr 6
        ensureWordCapacity(wordIndex)
        words[wordIndex] = words[wordIndex] or (1L shl (bitIndex and 63))
        if (wordIndex >= wordsInUse) {
            wordsInUse = wordIndex + 1
        }
    }

    fun set(bitIndex: Int, value: Boolean) {
        if (value) set(bitIndex) else clear(bitIndex)
    }

    fun clear(bitIndex: Int) {
        if (bitIndex < 0) throw IndexOutOfBoundsException("bitIndex < 0: $bitIndex")
        val wordIndex = bitIndex ushr 6
        if (wordIndex >= wordsInUse) return
        words[wordIndex] = words[wordIndex] and (1L shl (bitIndex and 63)).inv()
        if (wordIndex == wordsInUse - 1) {
            recalculateWordsInUse()
        }
    }

    fun clear() {
        for (i in 0 until wordsInUse) {
            words[i] = 0L
        }
        wordsInUse = 0
    }

    fun cardinality(): Int {
        var sum = 0
        for (i in 0 until wordsInUse) {
            sum += words[i].countOneBits()
        }
        return sum
    }

    fun isEmpty(): Boolean = wordsInUse == 0

    fun nextSetBit(fromIndex: Int): Int {
        val start = fromIndex.coerceAtLeast(0)
        var wordIndex = start ushr 6
        if (wordIndex >= wordsInUse) return -1
        var word = words[wordIndex] and (-1L shl (start and 63))
        while (true) {
            if (word != 0L) {
                return (wordIndex shl 6) + word.countTrailingZeroBits()
            }
            wordIndex++
            if (wordIndex >= wordsInUse) return -1
            word = words[wordIndex]
        }
    }

    fun and(other: GrowableBitSet) {
        if (this === other) return
        val newLimit = minOf(wordsInUse, other.wordsInUse)
        for (i in 0 until newLimit) {
            words[i] = words[i] and other.words[i]
        }
        for (i in newLimit until wordsInUse) {
            words[i] = 0L
        }
        wordsInUse = newLimit
        recalculateWordsInUse()
    }

    fun andNot(other: GrowableBitSet) {
        val limit = minOf(wordsInUse, other.wordsInUse)
        for (i in 0 until limit) {
            words[i] = words[i] and other.words[i].inv()
        }
        recalculateWordsInUse()
    }

    fun copyIntoShifted(target: GrowableBitSet, shift: Int) {
        var s = nextSetBit(0)
        while (s != -1) {
            target.set(shift + s)
            s = nextSetBit(s + 1)
        }
    }

    fun toFixedBitSet(numBits: Int): FixedBitSet {
        val result = FixedBitSet(numBits)
        var s = nextSetBit(0)
        while (s != -1 && s < numBits) {
            result.set(s)
            s = nextSetBit(s + 1)
        }
        return result
    }

    override fun hashCode(): Int {
        var h = 1234L
        for (i in wordsInUse - 1 downTo 0) {
            h = h xor (words[i] * (i + 1))
        }
        return ((h ushr 32) xor h).toInt()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GrowableBitSet) return false
        if (wordsInUse != other.wordsInUse) return false
        for (i in 0 until wordsInUse) {
            if (words[i] != other.words[i]) return false
        }
        return true
    }
}

/**
 * Holds one transition from an [Automaton]. This is typically used temporarily when iterating
 * through transitions by invoking [Automaton.initTransition] and [Automaton.getNextTransition].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.Transition`.
 */
public class Transition {
    /** Source state. */
    public var source: Int = 0

    /** Destination state. */
    public var dest: Int = 0

    /** Minimum accepted label (inclusive). */
    public var min: Int = 0

    /** Maximum accepted label (inclusive). */
    public var max: Int = 0

    /**
     * Remembers where we are in the iteration; initialized to `-1` until [Automaton.initTransition]
     * or [Automaton.next] sets it.
     */
    internal var transitionUpto: Int = -1

    override fun toString(): String = "$source --> $dest ${min.toChar()}-${max.toChar()}"
}

/**
 * Interface accessing the transitions of an automaton.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.TransitionAccessor`.
 */
public interface TransitionAccessor {
    /**
     * Initializes [t] to iterate through all transitions leaving [state]. You must call
     * [getNextTransition] to retrieve each transition. Returns the number of transitions leaving
     * [state].
     */
    public fun initTransition(state: Int, t: Transition): Int

    /** Iterates to the next transition after the previous one stored in [t]. */
    public fun getNextTransition(t: Transition)

    /** Returns how many transitions leave [state]. */
    public fun getNumTransitions(state: Int): Int

    /** Fills [t] with the [index]'th transition leaving [state]. */
    public fun getTransition(state: Int, index: Int, t: Transition)
}

/**
 * Represents an automaton and all its states and transitions. States are consecutive integers
 * starting at `0` (the initial state). Transitions carry inclusive `[min, max]` integer label
 * ranges (either Unicode code points or unsigned bytes depending on the caller).
 *
 * Transitions leaving each state must be added sequentially (finish all transitions from state `s`
 * before adding transitions from another state, then call [finishState]). Use [Automaton.Builder]
 * when transitions need to be added in arbitrary order.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.Automaton`.
 */
public class Automaton(
    numStates: Int = 2,
    numTransitions: Int = 2,
) : TransitionAccessor {

    private var nextState: Int = 0
    private var nextTransition: Int = 0
    private var curState: Int = -1
    private var states: IntArray = IntArray(maxOf(2, numStates * 2))
    private val isAccept: GrowableBitSet = GrowableBitSet(maxOf(1, numStates))
    private var transitions: IntArray = IntArray(maxOf(3, numTransitions * 3))
    private var deterministic: Boolean = true

    /**
     * Creates a new state, initialized with no transitions and `isAccept = false`, returning its ID.
     */
    public fun createState(): Int {
        growStates()
        val state = nextState / 2
        states[nextState] = -1
        states[nextState + 1] = 0
        nextState += 2
        return state
    }

    /** Marks or clears [state] as an accept state. */
    public fun setAccept(state: Int, accept: Boolean) {
        if (state !in 0 until getNumStates()) {
            throw IndexOutOfBoundsException("state=$state out of bounds for numStates=${getNumStates()}")
        }
        isAccept.set(state, accept)
    }

    /**
     * Returns all transitions leaving every state in sorted `(min, max, dest)` order as nested arrays.
     */
    public fun getSortedTransitions(): Array<Array<Transition>> {
        val numStates = getNumStates()
        val result = Array(numStates) { emptyArray<Transition>() }
        for (s in 0 until numStates) {
            val numTransitions = getNumTransitions(s)
            val arr = Array(numTransitions) { Transition() }
            val scratch = Transition()
            initTransition(s, scratch)
            for (t in 0 until numTransitions) {
                getNextTransition(scratch)
                arr[t].source = scratch.source
                arr[t].dest = scratch.dest
                arr[t].min = scratch.min
                arr[t].max = scratch.max
            }
            result[s] = arr
        }
        return result
    }

    /**
     * Returns a [FixedBitSet] tracking which states are accept states (`1` bit per accept state).
     */
    public fun getAcceptStates(): FixedBitSet = isAccept.toFixedBitSet(getNumStates())

    /**
     * Returns `true` if [state] is an accept state.
     */
    public fun isAccept(state: Int): Boolean {
        if (state < 0) throw IndexOutOfBoundsException("state=$state < 0")
        return isAccept.get(state)
    }

    /**
     * Adds a single-label transition from [source] to [dest] labeled `[label, label]`.
     */
    public fun addTransition(source: Int, dest: Int, label: Int) {
        addTransition(source, dest, label, label)
    }

    /**
     * Adds a range transition from [source] to [dest] accepting `[min, max]` inclusive.
     */
    public fun addTransition(source: Int, dest: Int, min: Int, max: Int) {
        require(min <= max) { "min ($min) must be <= max ($max)" }
        val numStates = getNumStates()
        if (source !in 0 until numStates) {
            throw IndexOutOfBoundsException("source=$source out of bounds (numStates=$numStates)")
        }
        if (dest !in 0 until numStates) {
            throw IndexOutOfBoundsException("dest=$dest out of bounds (numStates=$numStates)")
        }
        require(nextTransition < Int.MAX_VALUE - 3) { "Transition count overflow" }

        growTransitions()
        if (curState != source) {
            if (curState != -1) {
                finishCurrentState()
            }
            curState = source
            check(states[2 * curState] == -1) {
                "from state ($source) already had transitions added"
            }
            states[2 * curState] = nextTransition
        }

        transitions[nextTransition++] = dest
        transitions[nextTransition++] = min
        transitions[nextTransition++] = max
        states[2 * curState + 1]++
    }

    /**
     * Adds a virtual epsilon transition from [source] to [dest] by copying [dest]'s outgoing
     * transitions and accept status onto [source].
     *
     * Note that [dest] must already have had its own transitions finalized before calling this.
     */
    public fun addEpsilon(source: Int, dest: Int) {
        val t = Transition()
        val count = initTransition(dest, t)
        for (i in 0 until count) {
            getNextTransition(t)
            addTransition(source, t.dest, t.min, t.max)
        }
        if (isAccept(dest)) {
            setAccept(source, true)
        }
    }

    /**
     * Copies all states, accept flags, and transitions from [other] into this automaton, offsetting
     * state IDs cleanly after any existing states.
     */
    public fun copy(other: Automaton) {
        if (curState != -1) {
            finishState()
        }
        val stateOffset = getNumStates()
        states = growIntArray(states, nextState + other.nextState)
        other.states.copyInto(states, destinationOffset = nextState, startIndex = 0, endIndex = other.nextState)
        var i = 0
        while (i < other.nextState) {
            if (states[nextState + i] != -1) {
                states[nextState + i] += nextTransition
            }
            i += 2
        }
        nextState += other.nextState

        other.isAccept.copyIntoShifted(isAccept, stateOffset)

        transitions = growIntArray(transitions, nextTransition + other.nextTransition)
        other.transitions.copyInto(
            transitions,
            destinationOffset = nextTransition,
            startIndex = 0,
            endIndex = other.nextTransition,
        )
        var t = 0
        while (t < other.nextTransition) {
            transitions[nextTransition + t] += stateOffset
            t += 3
        }
        nextTransition += other.nextTransition

        if (!other.deterministic) {
            deterministic = false
        }
    }

    /**
     * Freezes and sorts/coalesces transitions for `curState`.
     */
    private fun finishCurrentState() {
        val numTransitions = states[2 * curState + 1]
        if (numTransitions == 0) {
            states[2 * curState] = -1
            return
        }

        val offset = states[2 * curState]
        val start = offset / 3
        destMinMaxSorter.sort(start, start + numTransitions)

        // Coalesce overlapping/adjacent intervals that go to the same destination.
        var upto = 0
        var min = -1
        var max = -1
        var dest = -1

        for (i in 0 until numTransitions) {
            val tDest = transitions[offset + 3 * i]
            val tMin = transitions[offset + 3 * i + 1]
            val tMax = transitions[offset + 3 * i + 2]

            if (dest == tDest) {
                if (tMin <= max + 1) {
                    if (tMax > max) {
                        max = tMax
                    }
                } else {
                    if (dest != -1) {
                        transitions[offset + 3 * upto] = dest
                        transitions[offset + 3 * upto + 1] = min
                        transitions[offset + 3 * upto + 2] = max
                        upto++
                    }
                    min = tMin
                    max = tMax
                }
            } else {
                if (dest != -1) {
                    transitions[offset + 3 * upto] = dest
                    transitions[offset + 3 * upto + 1] = min
                    transitions[offset + 3 * upto + 2] = max
                    upto++
                }
                dest = tDest
                min = tMin
                max = tMax
            }
        }

        if (dest != -1) {
            transitions[offset + 3 * upto] = dest
            transitions[offset + 3 * upto + 1] = min
            transitions[offset + 3 * upto + 2] = max
            upto++
        }

        nextTransition -= (numTransitions - upto) * 3
        states[2 * curState + 1] = upto

        // Sort final transitions by (min, max, dest) ascending.
        minMaxDestSorter.sort(start, start + upto)

        if (deterministic && upto > 1) {
            var lastMax = transitions[offset + 2]
            for (i in 1 until upto) {
                val nextMin = transitions[offset + 3 * i + 1]
                if (nextMin <= lastMax) {
                    deterministic = false
                    break
                }
                lastMax = transitions[offset + 3 * i + 2]
            }
        }
    }

    /**
     * Returns `true` if this automaton is deterministic (for every state and label there is at most
     * one outgoing transition).
     */
    public fun isDeterministic(): Boolean = deterministic

    /**
     * Finishes the current state once all of its transitions have been added. This is invoked
     * automatically when adding transitions to a different state, and must be called explicitly
     * after the last state's transitions.
     */
    public fun finishState() {
        if (curState != -1) {
            finishCurrentState()
            curState = -1
        }
    }

    /** Returns how many states this automaton has. */
    public fun getNumStates(): Int = nextState / 2

    /** Returns how many transitions this automaton has in total. */
    public fun getNumTransitions(): Int = nextTransition / 3

    override fun getNumTransitions(state: Int): Int {
        if (state !in 0 until getNumStates()) {
            throw IndexOutOfBoundsException("state=$state out of bounds (numStates=${getNumStates()})")
        }
        val count = states[2 * state + 1]
        return if (count == -1) 0 else count
    }

    private fun growStates() {
        if (nextState + 2 > states.size) {
            states = growIntArray(states, nextState + 2)
        }
    }

    private fun growTransitions() {
        if (nextTransition + 3 > transitions.size) {
            transitions = growIntArray(transitions, nextTransition + 3)
        }
    }

    private val destMinMaxSorter = object : InPlaceMergeSorter() {
        private fun swapOne(i: Int, j: Int) {
            val x = transitions[i]
            transitions[i] = transitions[j]
            transitions[j] = x
        }

        override fun swap(i: Int, j: Int) {
            val iStart = 3 * i
            val jStart = 3 * j
            swapOne(iStart, jStart)
            swapOne(iStart + 1, jStart + 1)
            swapOne(iStart + 2, jStart + 2)
        }

        override fun compare(i: Int, j: Int): Int {
            val iStart = 3 * i
            val jStart = 3 * j
            val iDest = transitions[iStart]
            val jDest = transitions[jStart]
            if (iDest != jDest) return if (iDest < jDest) -1 else 1
            val iMin = transitions[iStart + 1]
            val jMin = transitions[jStart + 1]
            if (iMin != jMin) return if (iMin < jMin) -1 else 1
            val iMax = transitions[iStart + 2]
            val jMax = transitions[jStart + 2]
            return if (iMax == jMax) 0 else if (iMax < jMax) -1 else 1
        }
    }

    private val minMaxDestSorter = object : InPlaceMergeSorter() {
        private fun swapOne(i: Int, j: Int) {
            val x = transitions[i]
            transitions[i] = transitions[j]
            transitions[j] = x
        }

        override fun swap(i: Int, j: Int) {
            val iStart = 3 * i
            val jStart = 3 * j
            swapOne(iStart, jStart)
            swapOne(iStart + 1, jStart + 1)
            swapOne(iStart + 2, jStart + 2)
        }

        override fun compare(i: Int, j: Int): Int {
            val iStart = 3 * i
            val jStart = 3 * j
            val iMin = transitions[iStart + 1]
            val jMin = transitions[jStart + 1]
            if (iMin != jMin) return if (iMin < jMin) -1 else 1
            val iMax = transitions[iStart + 2]
            val jMax = transitions[jStart + 2]
            if (iMax != jMax) return if (iMax < jMax) -1 else 1
            val iDest = transitions[iStart]
            val jDest = transitions[jStart]
            return if (iDest == jDest) 0 else if (iDest < jDest) -1 else 1
        }
    }

    override fun initTransition(state: Int, t: Transition): Int {
        if (state !in 0 until getNumStates()) {
            throw IndexOutOfBoundsException("state=$state out of bounds (numStates=${getNumStates()})")
        }
        t.source = state
        t.transitionUpto = states[2 * state]
        return getNumTransitions(state)
    }

    override fun getNextTransition(t: Transition) {
        val stateStart = states[2 * t.source]
        val stateCount = states[2 * t.source + 1]
        check(t.transitionUpto >= 0 && t.transitionUpto + 3 - stateStart <= 3 * stateCount) {
            "No more transitions leaving state ${t.source}"
        }
        t.dest = transitions[t.transitionUpto++]
        t.min = transitions[t.transitionUpto++]
        t.max = transitions[t.transitionUpto++]
    }

    override fun getTransition(state: Int, index: Int, t: Transition) {
        val i = states[2 * state] + 3 * index
        t.source = state
        t.dest = transitions[i]
        t.min = transitions[i + 1]
        t.max = transitions[i + 2]
    }

    /**
     * Returns the Graphviz DOT representation of this automaton.
     */
    public fun toDot(): String {
        val b = StringBuilder()
        b.append("digraph Automaton {\n")
        b.append("  rankdir = LR\n")
        b.append("  node [width=0.2, height=0.2, fontsize=8]\n")
        val numStates = getNumStates()
        if (numStates > 0) {
            b.append("  initial [shape=plaintext,label=\"\"]\n")
            b.append("  initial -> 0\n")
        }

        val t = Transition()
        for (state in 0 until numStates) {
            b.append("  ")
            b.append(state)
            if (isAccept(state)) {
                b.append(" [shape=doublecircle,label=\"").append(state).append("\"]\n")
            } else {
                b.append(" [shape=circle,label=\"").append(state).append("\"]\n")
            }
            val numTransitions = initTransition(state, t)
            for (i in 0 until numTransitions) {
                getNextTransition(t)
                b.append("  ")
                b.append(state)
                b.append(" -> ")
                b.append(t.dest)
                b.append(" [label=\"")
                appendCharString(t.min, b)
                if (t.max != t.min) {
                    b.append('-')
                    appendCharString(t.max, b)
                }
                b.append("\"]\n")
            }
        }
        b.append('}')
        return b.toString()
    }

    /** Returns sorted array of all interval start points across all states and transitions. */
    public fun getStartPoints(): IntArray {
        val pointSet = HashSet<Int>()
        pointSet.add(MIN_CODE_POINT)
        var s = 0
        while (s < nextState) {
            var trans = states[s]
            val limit = if (trans == -1) -1 else trans + 3 * states[s + 1]
            while (trans < limit) {
                val min = transitions[trans + 1]
                val max = transitions[trans + 2]
                pointSet.add(min)
                if (max < MAX_CODE_POINT) {
                    pointSet.add(max + 1)
                }
                trans += 3
            }
            s += 2
        }
        val points = pointSet.toIntArray()
        points.sort()
        return points
    }

    /**
     * Performs binary-search transition lookup from [state] for [label], assuming determinism.
     *
     * @return Destination state ID, or `-1` if no matching outgoing transition exists.
     */
    public fun step(state: Int, label: Int): Int = next(state, 0, label, null)

    /**
     * Looks for the next transition matching [label] starting from `transition.source` at
     * `transition.transitionUpto` (inclusive), updating [transition] with the matched transition
     * (or `transition.dest = -1` if none matched). Assumes determinism.
     */
    public fun next(transition: Transition, label: Int): Int =
        next(transition.source, transition.transitionUpto, label, transition)

    private fun next(
        state: Int,
        fromTransitionIndex: Int,
        label: Int,
        transition: Transition?,
    ): Int {
        require(state >= 0) { "state must be >= 0 (got $state)" }
        require(label >= 0) { "label must be >= 0 (got $label)" }
        val stateIndex = 2 * state
        val firstTransitionIndex = states[stateIndex]
        val numTransitions = states[stateIndex + 1]

        var low = maxOf(fromTransitionIndex, 0)
        var high = numTransitions - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val transitionIndex = firstTransitionIndex + 3 * mid
            val minLabel = transitions[transitionIndex + 1]
            if (minLabel > label) {
                high = mid - 1
            } else {
                val maxLabel = transitions[transitionIndex + 2]
                if (maxLabel < label) {
                    low = mid + 1
                } else {
                    val destState = transitions[transitionIndex]
                    if (transition != null) {
                        transition.dest = destState
                        transition.min = minLabel
                        transition.max = maxLabel
                        transition.transitionUpto = mid
                    }
                    return destState
                }
            }
        }
        if (transition != null) {
            transition.dest = -1
            transition.transitionUpto = low
        }
        return -1
    }

    override fun hashCode(): Int {
        var result = 1
        result = 31 * result + nextState
        result = 31 * result + nextTransition
        result = 31 * result + (if (deterministic) 1231 else 1237)
        result = 31 * result + isAccept.hashCode()
        for (i in 0 until nextState) {
            result = 31 * result + states[i]
        }
        for (i in 0 until nextTransition) {
            result = 31 * result + transitions[i]
        }
        return result
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Automaton) return false
        if (nextState != other.nextState ||
            nextTransition != other.nextTransition ||
            deterministic != other.deterministic ||
            isAccept != other.isAccept
        ) {
            return false
        }
        for (i in 0 until nextState) {
            if (states[i] != other.states[i]) return false
        }
        for (i in 0 until nextTransition) {
            if (transitions[i] != other.transitions[i]) return false
        }
        return true
    }

    /**
     * Accumulates states and transitions in arbitrary order and compiles them into a sorted,
     * immutable-layout [Automaton] via [finish].
     *
     * Ports Apache Lucene's `org.apache.lucene.util.automaton.Automaton.Builder`.
     */
    public class Builder(
        numStates: Int = 16,
        numTransitions: Int = 16,
    ) {
        private var nextState: Int = 0
        private val isAccept: GrowableBitSet = GrowableBitSet(maxOf(1, numStates))
        private var transitions: IntArray = IntArray(maxOf(4, numTransitions * 4))
        private var nextTransition: Int = 0

        /** Adds a new single-label transition from [source] to [dest] labeled `[label, label]`. */
        public fun addTransition(source: Int, dest: Int, label: Int) {
            addTransition(source, dest, label, label)
        }

        /** Adds a new range transition from [source] to [dest] accepting `[min, max]` inclusive. */
        public fun addTransition(source: Int, dest: Int, min: Int, max: Int) {
            if (transitions.size < nextTransition + 4) {
                transitions = growIntArray(transitions, nextTransition + 4)
            }
            transitions[nextTransition++] = source
            transitions[nextTransition++] = dest
            transitions[nextTransition++] = min
            transitions[nextTransition++] = max
        }

        /**
         * Adds a virtual epsilon transition from [source] to [dest] by copying [dest]'s outgoing
         * transitions and accept status onto [source]. [dest] must already have all transitions
         * added.
         */
        public fun addEpsilon(source: Int, dest: Int) {
            val limit = nextTransition
            var upto = 0
            while (upto < limit) {
                if (transitions[upto] == dest) {
                    addTransition(
                        source,
                        transitions[upto + 1],
                        transitions[upto + 2],
                        transitions[upto + 3],
                    )
                }
                upto += 4
            }
            if (isAccept(dest)) {
                setAccept(source, true)
            }
        }

        private val sorter = object : InPlaceMergeSorter() {
            private fun swapOne(i: Int, j: Int) {
                val x = transitions[i]
                transitions[i] = transitions[j]
                transitions[j] = x
            }

            override fun swap(i: Int, j: Int) {
                val iStart = 4 * i
                val jStart = 4 * j
                swapOne(iStart, jStart)
                swapOne(iStart + 1, jStart + 1)
                swapOne(iStart + 2, jStart + 2)
                swapOne(iStart + 3, jStart + 3)
            }

            override fun compare(i: Int, j: Int): Int {
                val iStart = 4 * i
                val jStart = 4 * j
                val iSrc = transitions[iStart]
                val jSrc = transitions[jStart]
                if (iSrc != jSrc) return if (iSrc < jSrc) -1 else 1
                val iMin = transitions[iStart + 2]
                val jMin = transitions[jStart + 2]
                if (iMin != jMin) return if (iMin < jMin) -1 else 1
                val iMax = transitions[iStart + 3]
                val jMax = transitions[jStart + 3]
                if (iMax != jMax) return if (iMax < jMax) -1 else 1
                val iDest = transitions[iStart + 1]
                val jDest = transitions[jStart + 1]
                return if (iDest == jDest) 0 else if (iDest < jDest) -1 else 1
            }
        }

        /** Compiles all added states and transitions into a new [Automaton]. */
        public fun finish(): Automaton {
            val numStates = nextState
            val numTransitions = nextTransition / 4
            val a = Automaton(numStates, numTransitions)

            for (state in 0 until numStates) {
                a.createState()
                a.setAccept(state, isAccept(state))
            }

            sorter.sort(0, numTransitions)
            var upto = 0
            while (upto < nextTransition) {
                a.addTransition(
                    transitions[upto],
                    transitions[upto + 1],
                    transitions[upto + 2],
                    transitions[upto + 3],
                )
                upto += 4
            }

            a.finishState()
            return a
        }

        /** Creates a new state and returns its ID. */
        public fun createState(): Int = nextState++

        /** Marks or clears [state] as an accept state. */
        public fun setAccept(state: Int, accept: Boolean) {
            if (state !in 0 until getNumStates()) {
                throw IndexOutOfBoundsException("state=$state out of bounds (numStates=${getNumStates()})")
            }
            isAccept.set(state, accept)
        }

        /** Returns `true` if [state] is an accept state. */
        public fun isAccept(state: Int): Boolean {
            if (state < 0) throw IndexOutOfBoundsException("state=$state < 0")
            return isAccept.get(state)
        }

        /** Returns how many states this builder currently has. */
        public fun getNumStates(): Int = nextState

        /** Copies all states and transitions from [other] into this builder. */
        public fun copy(other: Automaton) {
            val offset = getNumStates()
            val otherNumStates = other.getNumStates()
            copyStates(other)

            val t = Transition()
            for (s in 0 until otherNumStates) {
                val count = other.initTransition(s, t)
                for (i in 0 until count) {
                    other.getNextTransition(t)
                    addTransition(offset + s, offset + t.dest, t.min, t.max)
                }
            }
        }

        /** Copies all states and accept flags from [other] into this builder without transitions. */
        public fun copyStates(other: Automaton) {
            val otherNumStates = other.getNumStates()
            for (s in 0 until otherNumStates) {
                val newState = createState()
                setAccept(newState, other.isAccept(s))
            }
        }
    }

    internal companion object {
        fun appendCharString(c: Int, b: StringBuilder) {
            if (c in 0x21..0x7E && c != '\\'.code && c != '"'.code) {
                appendCodePoint(b, c)
            } else {
                b.append("\\\\U")
                val hex = c.toUInt().toString(16)
                for (pad in hex.length until 8) {
                    b.append('0')
                }
                b.append(hex)
            }
        }
    }
}

/**
 * Thrown when determinizing an [Automaton] exceeds the configured [determinizeWorkLimit].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.TooComplexToDeterminizeException`.
 */
public class TooComplexToDeterminizeException : RuntimeException {
    /** Automaton whose determinization exceeded [determinizeWorkLimit], if known. */
    public val automaton: Automaton?

    /** Source [RegExp] whose compilation exceeded [determinizeWorkLimit], if known. */
    public val regExp: RegExp?

    /** Configured maximum determinization work limit that was exceeded. */
    public val determinizeWorkLimit: Int

    /**
     * Constructs an exception for an [Automaton] that exceeded [determinizeWorkLimit].
     */
    public constructor(automaton: Automaton, determinizeWorkLimit: Int) : super(
        "Determinizing automaton with ${automaton.getNumStates()} states and " +
            "${automaton.getNumTransitions()} transitions would require more than " +
            "$determinizeWorkLimit effort.",
    ) {
        this.automaton = automaton
        this.regExp = null
        this.determinizeWorkLimit = determinizeWorkLimit
    }

    /**
     * Constructs an exception wrapping an inner [cause] thrown while determinizing [regExp].
     */
    public constructor(regExp: RegExp, cause: TooComplexToDeterminizeException) : super(
        "Determinizing $regExp would require more than ${cause.determinizeWorkLimit} effort.",
        cause,
    ) {
        this.automaton = cause.automaton
        this.regExp = regExp
        this.determinizeWorkLimit = cause.determinizeWorkLimit
    }

    /**
     * Constructs an exception with a custom [message] and optional [cause] (such as wrapping an
     * inner [TooComplexToDeterminizeException] from regex compilation).
     */
    public constructor(
        message: String,
        automaton: Automaton?,
        determinizeWorkLimit: Int,
        cause: Throwable? = null,
    ) : super(message, cause) {
        this.automaton = automaton
        this.regExp = null
        this.determinizeWorkLimit = determinizeWorkLimit
    }
}
