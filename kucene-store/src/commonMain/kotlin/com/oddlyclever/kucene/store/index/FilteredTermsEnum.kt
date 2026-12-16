package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.automaton.ByteRunnable
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.Transition
import com.oddlyclever.kucene.store.automaton.TransitionAccessor

/**
 * Abstract forwarding [TermsEnum] that filters terms through [accept] and optional seek targets via
 * [nextSeekTerm], matching Apache Lucene's `org.apache.lucene.index.FilteredTermsEnum`.
 *
 * Seeking methods (`seekExact`, `seekCeil`) throw [UnsupportedOperationException] because filtered
 * enumeration is forward-only.
 */
public abstract class FilteredTermsEnum protected constructor(
    /** Underlying delegate terms enumeration. */
    protected val tenum: TermsEnum,
    startWithSeek: Boolean = true,
) : TermsEnum() {
    /** Action returned by [accept] for the current term. */
    protected enum class AcceptStatus {
        /** Accept the current term and advance sequentially on the next [next] call. */
        YES,

        /** Accept the current term and seek via [nextSeekTerm] on the next [next] call. */
        YES_AND_SEEK,

        /** Reject the current term and advance sequentially. */
        NO,

        /** Reject the current term and immediately seek via [nextSeekTerm]. */
        NO_AND_SEEK,

        /** Reject the current term and terminate enumeration. */
        END,
    }

    /** Current positioned term text during [accept] and [nextSeekTerm] callbacks, or `null`. */
    protected var actualTerm: String? = null

    private var initialSeekTerm: String? = null
    private var doSeek: Boolean = startWithSeek

    /** Checks whether [term] should be accepted, skipped, seeked past, or stop enumeration. */
    protected abstract fun accept(term: String): AcceptStatus

    /** Sets the single initial seek target used by the default [nextSeekTerm] implementation. */
    protected fun setInitialSeekTerm(term: String?) {
        initialSeekTerm = term
    }

    /**
     * Returns the next term to seek to before scanning (initially [setInitialSeekTerm] and `null`
     * thereafter unless overridden).
     */
    protected open fun nextSeekTerm(currentTerm: String?): String? {
        val t = initialSeekTerm
        initialSeekTerm = null
        return t
    }

    override fun term(): String = tenum.term()

    override fun termBytes(): ByteArray = tenum.termBytes()

    override fun docFreq(): Int = tenum.docFreq()

    override fun totalTermFreq(): Long = tenum.totalTermFreq()

    override fun postings(flags: Int): PostingsEnum = tenum.postings(flags)

    override fun impacts(flags: Int): ImpactsEnum = tenum.impacts(flags)

    override fun ord(): Long = tenum.ord()

    override fun termState(): TermState = tenum.termState()

    override fun seekExact(term: String): Boolean =
        throw UnsupportedOperationException("${this::class.simpleName} does not support seeking")

    override fun seekCeil(term: String): SeekStatus =
        throw UnsupportedOperationException("${this::class.simpleName} does not support seeking")

    override fun next(): String? {
        while (true) {
            if (doSeek) {
                doSeek = false
                val target = nextSeekTerm(actualTerm)
                if (target == null || tenum.seekCeil(target) == SeekStatus.END) {
                    return null
                }
                actualTerm = tenum.term()
            } else {
                actualTerm = tenum.next() ?: return null
            }

            when (accept(actualTerm!!)) {
                AcceptStatus.YES_AND_SEEK -> {
                    doSeek = true
                    return actualTerm
                }
                AcceptStatus.YES -> return actualTerm
                AcceptStatus.NO_AND_SEEK -> doSeek = true
                AcceptStatus.END -> return null
                AcceptStatus.NO -> Unit
            }
        }
    }
}

/**
 * [FilteredTermsEnum] that matches at most one exact [singleRef] term, matching Apache Lucene's
 * `org.apache.lucene.index.SingleTermsEnum`.
 */
public class SingleTermsEnum(
    tenum: TermsEnum,
    private val singleRef: String,
) : FilteredTermsEnum(tenum, startWithSeek = true) {
    init {
        setInitialSeekTerm(singleRef)
    }

    override fun accept(term: String): AcceptStatus =
        if (term == singleRef) AcceptStatus.YES else AcceptStatus.END
}

/**
 * [FilteredTermsEnum] that enumerates indexed terms accepted by a [CompiledAutomaton] while
 * skipping unmatched regions of the term dictionary, matching Apache Lucene's
 * `org.apache.lucene.index.AutomatonTermsEnum`.
 */
public class AutomatonTermsEnum(
    tenum: TermsEnum,
    compiled: CompiledAutomaton,
) : FilteredTermsEnum(tenum, startWithSeek = true) {
    private val finite: Boolean
    private val byteRunnable: ByteRunnable
    private val transitionAccessor: TransitionAccessor
    private val commonSuffixBytes: ByteArray?

    private var visited: ShortArray
    private var curGen: Short = 0

    private var seekBytes = ByteArray(16)
    private var seekLength: Int = 0

    private var linear: Boolean = false
    private var linearUpperBound = ByteArray(16)
    private var linearUpperLength: Int = 0

    private val transition = Transition()
    private var savedStates = IntArray(16)

    init {
        require(compiled.type == CompiledAutomaton.AUTOMATON_TYPE.NORMAL) {
            "please use CompiledAutomaton.getTermsEnum instead"
        }
        finite = compiled.finite
        byteRunnable = requireNotNull(compiled.getByteRunnable()) {
            "CompiledAutomaton has no ByteRunnable"
        }
        transitionAccessor = requireNotNull(compiled.getTransitionAccessor()) {
            "CompiledAutomaton has no TransitionAccessor"
        }
        commonSuffixBytes = compiled.commonSuffixBytes
        visited = if (finite) ShortArray(0) else ShortArray(byteRunnable.getSize())
    }

    private fun setVisited(state: Int) {
        if (!finite) {
            if (state >= visited.size) {
                visited = visited.copyOf(maxOf(state + 1, visited.size * 2))
            }
            visited[state] = curGen
        }
    }

    private fun isVisited(state: Int): Boolean =
        !finite && state < visited.size && visited[state] == curGen

    private fun ensureSeekCapacity(minCap: Int) {
        if (seekBytes.size < minCap) {
            seekBytes = seekBytes.copyOf(maxOf(minCap, seekBytes.size + (seekBytes.size ushr 1) + 4))
        }
    }

    private fun ensureSavedStatesCapacity(minCap: Int) {
        if (savedStates.size < minCap) {
            savedStates = savedStates.copyOf(maxOf(minCap, savedStates.size + (savedStates.size ushr 1) + 4))
        }
    }

    override fun accept(term: String): AcceptStatus {
        val termBytes = term.encodeToByteArray()
        val matchesSuffix = commonSuffixBytes == null || endsWithBytes(termBytes, commonSuffixBytes)
        if (matchesSuffix && byteRunnable.run(termBytes, 0, termBytes.size)) {
            return if (linear) AcceptStatus.YES else AcceptStatus.YES_AND_SEEK
        }
        val belowUpper = linear && compareUnsigned(termBytes, termBytes.size, linearUpperBound, linearUpperLength) < 0
        return if (belowUpper) AcceptStatus.NO else AcceptStatus.NO_AND_SEEK
    }

    override fun nextSeekTerm(currentTerm: String?): String? {
        if (currentTerm == null) {
            seekLength = 0
            if (byteRunnable.isAccept(0)) {
                return ""
            }
        } else {
            val bytes = currentTerm.encodeToByteArray()
            ensureSeekCapacity(bytes.size)
            bytes.copyInto(seekBytes, 0)
            seekLength = bytes.size
        }

        if (!nextString()) {
            return null
        }
        return nextValidUtf8String(seekBytes, seekLength)
    }

    private fun setLinear(position: Int) {
        var state = 0
        var maxInterval = 0xFF
        for (i in 0 until position) {
            state = byteRunnable.step(state, seekBytes[i].toInt() and 0xFF)
            check(state >= 0) { "state=$state" }
        }
        val numTransitions = transitionAccessor.getNumTransitions(state)
        transitionAccessor.initTransition(state, transition)
        val targetByte = seekBytes[position].toInt() and 0xFF
        for (i in 0 until numTransitions) {
            transitionAccessor.getNextTransition(transition)
            if (targetByte in transition.min..transition.max) {
                maxInterval = transition.max
                break
            }
        }
        if (maxInterval != 0xFF) {
            maxInterval++
        }
        val len = position + 1
        if (linearUpperBound.size < len) {
            linearUpperBound = ByteArray(maxOf(len, linearUpperBound.size * 2))
        }
        seekBytes.copyInto(linearUpperBound, destinationOffset = 0, startIndex = 0, endIndex = position)
        linearUpperBound[position] = maxInterval.toByte()
        linearUpperLength = len
        linear = true
    }

    private fun nextString(): Boolean {
        var pos = 0
        ensureSavedStatesCapacity(seekLength + 1)
        savedStates[0] = 0

        while (true) {
            if (!finite) {
                curGen = (curGen + 1).toShort()
                if (curGen.toInt() == 0) {
                    visited.fill(-1)
                }
            }
            linear = false
            var state = savedStates[pos]
            while (pos < seekLength) {
                setVisited(state)
                val nextState = byteRunnable.step(state, seekBytes[pos].toInt() and 0xFF)
                if (nextState == -1) break
                ensureSavedStatesCapacity(pos + 2)
                savedStates[pos + 1] = nextState
                if (!linear && isVisited(nextState)) {
                    setLinear(pos)
                }
                state = nextState
                pos++
            }

            if (nextStringFrom(state, pos)) {
                return true
            }
            pos = backtrack(pos)
            if (pos < 0) {
                return false
            }
            val newState = byteRunnable.step(savedStates[pos], seekBytes[pos].toInt() and 0xFF)
            if (newState >= 0 && byteRunnable.isAccept(newState)) {
                return true
            }
            if (!finite) {
                pos = 0
            }
        }
    }

    private fun nextStringFrom(initialState: Int, position: Int): Boolean {
        var c = 0
        if (position < seekLength) {
            c = seekBytes[position].toInt() and 0xFF
            if (c++ == 0xFF) return false
        }

        seekLength = position
        var state = initialState
        setVisited(state)

        val numTransitions = transitionAccessor.getNumTransitions(state)
        transitionAccessor.initTransition(state, transition)
        for (i in 0 until numTransitions) {
            transitionAccessor.getNextTransition(transition)
            if (transition.max >= c) {
                val nextChar = maxOf(c, transition.min)
                ensureSeekCapacity(seekLength + 1)
                seekBytes[seekLength++] = nextChar.toByte()
                state = transition.dest
                while (!isVisited(state) && !byteRunnable.isAccept(state)) {
                    setVisited(state)
                    transitionAccessor.initTransition(state, transition)
                    transitionAccessor.getNextTransition(transition)
                    state = transition.dest
                    ensureSeekCapacity(seekLength + 1)
                    seekBytes[seekLength++] = transition.min.toByte()
                    if (!linear && isVisited(state)) {
                        setLinear(seekLength - 1)
                    }
                }
                return true
            }
        }
        return false
    }

    private fun backtrack(startPos: Int): Int {
        var position = startPos
        while (position-- > 0) {
            var nextChar = seekBytes[position].toInt() and 0xFF
            if (nextChar++ != 0xFF) {
                seekBytes[position] = nextChar.toByte()
                seekLength = position + 1
                return position
            }
        }
        return -1
    }
}

private fun endsWithBytes(target: ByteArray, suffix: ByteArray): Boolean {
    if (target.size < suffix.size) return false
    val off = target.size - suffix.size
    for (i in suffix.indices) {
        if (target[off + i] != suffix[i]) return false
    }
    return true
}

private fun compareUnsigned(a: ByteArray, aLen: Int, b: ByteArray, bLen: Int): Int {
    val minLen = minOf(aLen, bLen)
    for (i in 0 until minLen) {
        val ai = a[i].toInt() and 0xFF
        val bi = b[i].toInt() and 0xFF
        if (ai != bi) return ai - bi
    }
    return aLen.compareTo(bLen)
}

/**
 * Returns the lexicographically smallest valid UTF-8 [String] whose encoded UTF-8 byte sequence is
 * unsigned byte-wise `>= raw[0 until len]`, or `null` if no valid UTF-8 sequence is `>= raw`.
 */
internal fun nextValidUtf8String(raw: ByteArray, len: Int): String? {
    if (len == 0) return ""
    val codePoints = ArrayList<Int>(len)
    var i = 0
    while (i < len) {
        val b0 = raw[i].toInt() and 0xFF
        when {
            b0 < 0x80 -> {
                codePoints.add(b0)
                i++
            }
            b0 < 0xC2 -> {
                codePoints.add(0x80)
                return encodeCodePoints(codePoints)
            }
            b0 <= 0xDF -> {
                val b1 = if (i + 1 < len) raw[i + 1].toInt() and 0xFF else {
                    codePoints.add(((b0 and 0x1F) shl 6))
                    return encodeCodePoints(codePoints)
                }
                if (b1 < 0x80) {
                    codePoints.add(((b0 and 0x1F) shl 6))
                    return encodeCodePoints(codePoints)
                }
                if (b1 > 0xBF) {
                    val nextCp = ((b0 + 1 - 0xC0) shl 6)
                    codePoints.add(nextCp)
                    return encodeCodePoints(codePoints)
                }
                codePoints.add(((b0 and 0x1F) shl 6) or (b1 and 0x3F))
                i += 2
            }
            b0 <= 0xEF -> {
                val minB1 = if (b0 == 0xE0) 0xA0 else 0x80
                val maxB1 = if (b0 == 0xED) 0x9F else 0xBF
                if (i + 1 >= len) {
                    codePoints.add(((b0 and 0x0F) shl 12) or ((minB1 and 0x3F) shl 6))
                    return encodeCodePoints(codePoints)
                }
                val b1 = raw[i + 1].toInt() and 0xFF
                if (b1 < minB1) {
                    codePoints.add(((b0 and 0x0F) shl 12) or ((minB1 and 0x3F) shl 6))
                    return encodeCodePoints(codePoints)
                }
                if (b1 > maxB1) {
                    val nextB0 = b0 + 1
                    val nextMinB1 = if (nextB0 == 0xE0) 0xA0 else 0x80
                    val cp = if (nextB0 <= 0xEF) {
                        ((nextB0 and 0x0F) shl 12) or ((nextMinB1 and 0x3F) shl 6)
                    } else {
                        0x10000
                    }
                    codePoints.add(cp)
                    return encodeCodePoints(codePoints)
                }
                if (i + 2 >= len) {
                    codePoints.add(((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6))
                    return encodeCodePoints(codePoints)
                }
                val b2 = raw[i + 2].toInt() and 0xFF
                if (b2 < 0x80) {
                    codePoints.add(((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6))
                    return encodeCodePoints(codePoints)
                }
                if (b2 > 0xBF) {
                    val nextCp = if (b1 < maxB1) {
                        ((b0 and 0x0F) shl 12) or (((b1 + 1) and 0x3F) shl 6)
                    } else {
                        val nextB0 = b0 + 1
                        val nextMinB1 = if (nextB0 == 0xE0) 0xA0 else 0x80
                        if (nextB0 <= 0xEF) ((nextB0 and 0x0F) shl 12) or ((nextMinB1 and 0x3F) shl 6) else 0x10000
                    }
                    codePoints.add(nextCp)
                    return encodeCodePoints(codePoints)
                }
                codePoints.add(((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or (b2 and 0x3F))
                i += 3
            }
            b0 <= 0xF4 -> {
                val minB1 = if (b0 == 0xF0) 0x90 else 0x80
                val maxB1 = if (b0 == 0xF4) 0x8F else 0xBF
                if (i + 1 >= len) {
                    codePoints.add(((b0 and 0x07) shl 18) or ((minB1 and 0x3F) shl 12))
                    return encodeCodePoints(codePoints)
                }
                val b1 = raw[i + 1].toInt() and 0xFF
                if (b1 < minB1) {
                    codePoints.add(((b0 and 0x07) shl 18) or ((minB1 and 0x3F) shl 12))
                    return encodeCodePoints(codePoints)
                }
                if (b1 > maxB1) {
                    if (b0 == 0xF4) return incrementCodePointsPrefix(codePoints)
                    val nextB0 = b0 + 1
                    val nextMinB1 = if (nextB0 == 0xF0) 0x90 else 0x80
                    codePoints.add(((nextB0 and 0x07) shl 18) or ((nextMinB1 and 0x3F) shl 12))
                    return encodeCodePoints(codePoints)
                }
                if (i + 2 >= len) {
                    codePoints.add(((b0 and 0x07) shl 18) or ((b1 and 0x3F) shl 12))
                    return encodeCodePoints(codePoints)
                }
                val b2 = raw[i + 2].toInt() and 0xFF
                if (b2 < 0x80) {
                    codePoints.add(((b0 and 0x07) shl 18) or ((b1 and 0x3F) shl 12))
                    return encodeCodePoints(codePoints)
                }
                if (b2 > 0xBF) {
                    if (b1 < maxB1) {
                        codePoints.add(((b0 and 0x07) shl 18) or (((b1 + 1) and 0x3F) shl 12))
                        return encodeCodePoints(codePoints)
                    }
                    if (b0 == 0xF4) return incrementCodePointsPrefix(codePoints)
                    val nextB0 = b0 + 1
                    val nextMinB1 = if (nextB0 == 0xF0) 0x90 else 0x80
                    codePoints.add(((nextB0 and 0x07) shl 18) or ((nextMinB1 and 0x3F) shl 12))
                    return encodeCodePoints(codePoints)
                }
                if (i + 3 >= len) {
                    codePoints.add(((b0 and 0x07) shl 18) or ((b1 and 0x3F) shl 12) or ((b2 and 0x3F) shl 6))
                    return encodeCodePoints(codePoints)
                }
                val b3 = raw[i + 3].toInt() and 0xFF
                if (b3 < 0x80) {
                    codePoints.add(((b0 and 0x07) shl 18) or ((b1 and 0x3F) shl 12) or ((b2 and 0x3F) shl 6))
                    return encodeCodePoints(codePoints)
                }
                if (b3 > 0xBF) {
                    val cp = ((b0 and 0x07) shl 18) or ((b1 and 0x3F) shl 12) or ((b2 and 0x3F) shl 6) or 0x3F
                    if (cp >= 0x10FFFF) return incrementCodePointsPrefix(codePoints)
                    codePoints.add(cp + 1)
                    return encodeCodePoints(codePoints)
                }
                codePoints.add(
                    ((b0 and 0x07) shl 18) or ((b1 and 0x3F) shl 12) or ((b2 and 0x3F) shl 6) or (b3 and 0x3F),
                )
                i += 4
            }
            else -> return incrementCodePointsPrefix(codePoints)
        }
    }
    return encodeCodePoints(codePoints)
}

private fun incrementCodePointsPrefix(codePoints: MutableList<Int>): String? {
    for (idx in codePoints.lastIndex downTo 0) {
        var cp = codePoints[idx]
        if (cp < 0x10FFFF) {
            cp++
            if (cp in 0xD800..0xDFFF) {
                cp = 0xE000
            }
            while (codePoints.size > idx + 1) {
                codePoints.removeAt(codePoints.lastIndex)
            }
            codePoints[idx] = cp
            return encodeCodePoints(codePoints)
        }
    }
    return null
}

private fun encodeCodePoints(codePoints: List<Int>): String = buildString(codePoints.size) {
    for (cp in codePoints) {
        if (cp < 0x10000) {
            append(cp.toChar())
        } else {
            val offset = cp - 0x10000
            append((0xD800 + (offset ushr 10)).toChar())
            append((0xDC00 + (offset and 0x3FF)).toChar())
        }
    }
}
