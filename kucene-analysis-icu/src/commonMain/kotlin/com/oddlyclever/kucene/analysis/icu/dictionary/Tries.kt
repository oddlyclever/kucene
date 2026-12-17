package com.oddlyclever.kucene.analysis.icu.dictionary

/** The outcome of one trie step, like ICU's `BytesTrie.Result` / `CharsTrie.Result`. */
public enum class TrieResult(private val code: Int) {
    /** The input does not continue a key. */
    NoMatch(0),

    /** The input continues a key that has no value yet. */
    NoValue(1),

    /** The input completes a key with a value and no longer key continues it. */
    FinalValue(2),

    /** The input completes a key with a value, and longer keys continue it. */
    IntermediateValue(3),
    ;

    /** Whether the input so far matches some key prefix. */
    public fun matches(): Boolean = this != NoMatch

    /** Whether the input so far is a key with a value. */
    public fun hasValue(): Boolean = code >= 2

    /** Whether longer keys continue the input so far. */
    public fun hasNext(): Boolean = code and 1 != 0
}

/** A reader of ICU's serialized byte trie, like ICU4J's `com.ibm.icu.util.BytesTrie` (the subset dictionaries use). */
public class BytesTrie(private val bytes: ByteArray, private val root: Int = 0) {
    private var pos = root
    private var remainingMatchLength = -1

    /** Starts over at the root with [inByte]. A negative value is taken modulo 256, as ICU does. */
    public fun first(inByte: Int): TrieResult {
        remainingMatchLength = -1
        return nextImpl(root, if (inByte < 0) inByte + 0x100 else inByte)
    }

    /** Continues with [inByte]. A negative value is taken modulo 256, as ICU does. */
    public fun next(inByte: Int): TrieResult {
        var p = pos
        if (p < 0) return TrieResult.NoMatch
        val b = if (inByte < 0) inByte + 0x100 else inByte
        var length = remainingMatchLength
        if (length >= 0) {
            if (b == u(p++)) {
                remainingMatchLength = --length
                pos = p
                val node = u(p)
                return if (length < 0 && node >= MIN_VALUE_LEAD) valueResult(node and VALUE_IS_FINAL) else TrieResult.NoValue
            }
            stop()
            return TrieResult.NoMatch
        }
        return nextImpl(p, b)
    }

    /** The value of the key matched so far; valid only after a result with [TrieResult.hasValue]. */
    public fun getValue(): Int {
        var p = pos
        val lead = u(p++)
        return readValue(p, lead shr 1)
    }

    private fun u(i: Int): Int = bytes[i].toInt() and 0xff

    private fun stop() {
        pos = -1
    }

    private fun valueResult(finalBit: Int) = if (finalBit != 0) TrieResult.FinalValue else TrieResult.IntermediateValue

    private fun readValue(p: Int, lead: Int): Int = when {
        lead < MIN_TWO_BYTE_VALUE_LEAD -> lead - MIN_ONE_BYTE_VALUE_LEAD
        lead < MIN_THREE_BYTE_VALUE_LEAD -> ((lead - MIN_TWO_BYTE_VALUE_LEAD) shl 8) or u(p)
        lead < FOUR_BYTE_VALUE_LEAD -> ((lead - MIN_THREE_BYTE_VALUE_LEAD) shl 16) or (u(p) shl 8) or u(p + 1)
        lead == FOUR_BYTE_VALUE_LEAD -> (u(p) shl 16) or (u(p + 1) shl 8) or u(p + 2)
        else -> (bytes[p].toInt() shl 24) or (u(p + 1) shl 16) or (u(p + 2) shl 8) or u(p + 3)
    }

    private fun skipValue(p: Int, lead: Int): Int {
        var q = p
        if (lead >= (MIN_TWO_BYTE_VALUE_LEAD shl 1)) {
            q += when {
                lead < (MIN_THREE_BYTE_VALUE_LEAD shl 1) -> 1
                lead < (FOUR_BYTE_VALUE_LEAD shl 1) -> 2
                else -> 3 + ((lead shr 1) and 1)
            }
        }
        return q
    }

    private fun jumpByDelta(p0: Int): Int {
        var p = p0
        var delta = u(p++)
        if (delta < MIN_TWO_BYTE_DELTA_LEAD) {
            // one byte
        } else if (delta < MIN_THREE_BYTE_DELTA_LEAD) {
            delta = ((delta - MIN_TWO_BYTE_DELTA_LEAD) shl 8) or u(p++)
        } else if (delta < FOUR_BYTE_DELTA_LEAD) {
            delta = ((delta - MIN_THREE_BYTE_DELTA_LEAD) shl 16) or (u(p) shl 8) or u(p + 1)
            p += 2
        } else if (delta == FOUR_BYTE_DELTA_LEAD) {
            delta = (u(p) shl 16) or (u(p + 1) shl 8) or u(p + 2)
            p += 3
        } else {
            delta = (bytes[p].toInt() shl 24) or (u(p + 1) shl 16) or (u(p + 2) shl 8) or u(p + 3)
            p += 4
        }
        return p + delta
    }

    private fun skipDelta(p0: Int): Int {
        var p = p0
        val delta = u(p++)
        if (delta >= MIN_TWO_BYTE_DELTA_LEAD) {
            p += when {
                delta < MIN_THREE_BYTE_DELTA_LEAD -> 1
                delta < FOUR_BYTE_DELTA_LEAD -> 2
                else -> 3 + (delta and 1)
            }
        }
        return p
    }

    private fun branchNext(p0: Int, len0: Int, inByte: Int): TrieResult {
        var p = p0
        var length = len0
        if (length == 0) length = u(p++)
        ++length
        while (length > MAX_BRANCH_LINEAR_SUB_NODE_LENGTH) {
            if (inByte < u(p++)) {
                length = length shr 1
                p = jumpByDelta(p)
            } else {
                length -= length shr 1
                p = skipDelta(p)
            }
        }
        do {
            if (inByte == u(p++)) {
                var node = u(p)
                val result: TrieResult
                if (node and VALUE_IS_FINAL != 0) {
                    result = TrieResult.FinalValue
                } else {
                    ++p
                    node = node shr 1
                    val delta: Int
                    if (node < MIN_TWO_BYTE_VALUE_LEAD) {
                        delta = node - MIN_ONE_BYTE_VALUE_LEAD
                    } else if (node < MIN_THREE_BYTE_VALUE_LEAD) {
                        delta = ((node - MIN_TWO_BYTE_VALUE_LEAD) shl 8) or u(p++)
                    } else if (node < FOUR_BYTE_VALUE_LEAD) {
                        delta = ((node - MIN_THREE_BYTE_VALUE_LEAD) shl 16) or (u(p) shl 8) or u(p + 1)
                        p += 2
                    } else if (node == FOUR_BYTE_VALUE_LEAD) {
                        delta = (u(p) shl 16) or (u(p + 1) shl 8) or u(p + 2)
                        p += 3
                    } else {
                        delta = (bytes[p].toInt() shl 24) or (u(p + 1) shl 16) or (u(p + 2) shl 8) or u(p + 3)
                        p += 4
                    }
                    p += delta
                    node = u(p)
                    result = if (node >= MIN_VALUE_LEAD) valueResult(node and VALUE_IS_FINAL) else TrieResult.NoValue
                }
                pos = p
                return result
            }
            --length
            p = skipValue(p + 1, u(p))
        } while (length > 1)
        if (inByte == u(p++)) {
            pos = p
            val node = u(p)
            return if (node >= MIN_VALUE_LEAD) valueResult(node and VALUE_IS_FINAL) else TrieResult.NoValue
        }
        stop()
        return TrieResult.NoMatch
    }

    private fun nextImpl(p0: Int, inByte: Int): TrieResult {
        var p = p0
        while (true) {
            var node = u(p++)
            if (node < MIN_LINEAR_MATCH) {
                return branchNext(p, node, inByte)
            } else if (node < MIN_VALUE_LEAD) {
                var length = node - MIN_LINEAR_MATCH
                if (inByte == u(p++)) {
                    remainingMatchLength = --length
                    pos = p
                    node = u(p)
                    return if (length < 0 && node >= MIN_VALUE_LEAD) valueResult(node and VALUE_IS_FINAL) else TrieResult.NoValue
                }
                break
            } else if (node and VALUE_IS_FINAL != 0) {
                break
            } else {
                p = skipValue(p, node)
            }
        }
        stop()
        return TrieResult.NoMatch
    }

    private companion object {
        const val MAX_BRANCH_LINEAR_SUB_NODE_LENGTH = 5
        const val MIN_LINEAR_MATCH = 0x10
        const val MAX_LINEAR_MATCH_LENGTH = 0x10
        const val MIN_VALUE_LEAD = MIN_LINEAR_MATCH + MAX_LINEAR_MATCH_LENGTH
        const val VALUE_IS_FINAL = 1
        const val MIN_ONE_BYTE_VALUE_LEAD = MIN_VALUE_LEAD / 2
        const val MAX_ONE_BYTE_VALUE = 0x40
        const val MIN_TWO_BYTE_VALUE_LEAD = MIN_ONE_BYTE_VALUE_LEAD + MAX_ONE_BYTE_VALUE + 1
        const val MAX_TWO_BYTE_VALUE = 0x1aff
        const val MIN_THREE_BYTE_VALUE_LEAD = MIN_TWO_BYTE_VALUE_LEAD + (MAX_TWO_BYTE_VALUE shr 8) + 1
        const val FOUR_BYTE_VALUE_LEAD = 0x7e
        const val MAX_ONE_BYTE_DELTA = 0xbf
        const val MIN_TWO_BYTE_DELTA_LEAD = MAX_ONE_BYTE_DELTA + 1
        const val MIN_THREE_BYTE_DELTA_LEAD = 0xf0
        const val FOUR_BYTE_DELTA_LEAD = 0xfe
    }
}

/** A reader of ICU's serialized UTF-16 trie, like ICU4J's `com.ibm.icu.util.CharsTrie` (the subset dictionaries use). */
public class CharsTrie(private val chars: CharSequence, private val root: Int = 0) {
    private var pos = root
    private var remainingMatchLength = -1

    /** A saved position, like ICU's `CharsTrie.State`. */
    public class State {
        internal var pos: Int = 0
        internal var remainingMatchLength: Int = -1
    }

    /** Returns to the root, like ICU's `CharsTrie.reset`. */
    public fun reset(): CharsTrie {
        pos = root
        remainingMatchLength = -1
        return this
    }

    /** Saves the position into [state]. */
    public fun saveState(state: State): State {
        state.pos = pos
        state.remainingMatchLength = remainingMatchLength
        return state
    }

    /** Restores a position saved by [saveState] on this trie. */
    public fun resetToState(state: State): CharsTrie {
        pos = state.pos
        remainingMatchLength = state.remainingMatchLength
        return this
    }

    /** Starts over at the root with the code unit [inUnit]. */
    public fun first(inUnit: Int): TrieResult {
        remainingMatchLength = -1
        return nextImpl(root, inUnit)
    }

    /** Starts over at the root with the code point [cp], as one or two code units. */
    public fun firstForCodePoint(cp: Int): TrieResult =
        if (cp <= 0xffff) first(cp) else if (first(lead(cp)).hasNext()) next(trail(cp)) else TrieResult.NoMatch

    /** Continues with the code unit [inUnit]. */
    public fun next(inUnit: Int): TrieResult {
        var p = pos
        if (p < 0) return TrieResult.NoMatch
        var length = remainingMatchLength
        if (length >= 0) {
            if (inUnit == c(p++)) {
                remainingMatchLength = --length
                pos = p
                val node = c(p)
                return if (length < 0 && node >= MIN_VALUE_LEAD) valueResult(node shr 15) else TrieResult.NoValue
            }
            stop()
            return TrieResult.NoMatch
        }
        return nextImpl(p, inUnit)
    }

    /** Continues with the code point [cp], as one or two code units. */
    public fun nextForCodePoint(cp: Int): TrieResult =
        if (cp <= 0xffff) next(cp) else if (next(lead(cp)).hasNext()) next(trail(cp)) else TrieResult.NoMatch

    /** The value of the key matched so far; valid only after a result with [TrieResult.hasValue]. */
    public fun getValue(): Int {
        var p = pos
        val lead = c(p++)
        return if (lead and VALUE_IS_FINAL != 0) readValue(p, lead and 0x7fff) else readNodeValue(p, lead)
    }

    private fun c(i: Int): Int = chars[i].code

    private fun lead(cp: Int) = 0xD800 + ((cp - 0x10000) shr 10)

    private fun trail(cp: Int) = 0xDC00 + ((cp - 0x10000) and 0x3ff)

    private fun stop() {
        pos = -1
    }

    /**
     * Every (string, value) pair from this trie's root, in the order ICU4J's `CharsTrie.Iterator` returns them (no
     * length limit).
     */
    internal fun entries(): List<Pair<String, Int>> {
        val out = ArrayList<Pair<String, Int>>()
        val str = StringBuilder()
        val stack = ArrayList<Long>()
        var posI = root
        var skipValueFlag = false
        // Returns the next position, or -1 after a final value (recorded in out).
        fun branchNext(pIn: Int, lengthIn: Int): Int {
            var p = pIn
            var length = lengthIn
            while (length > MAX_BRANCH_LINEAR_SUB_NODE_LENGTH) {
                ++p
                stack += (skipDelta(p).toLong() shl 32) or (((length - (length shr 1)) shl 16).toLong()) or str.length.toLong()
                length = length shr 1
                p = jumpByDelta(p)
            }
            val trieUnit = chars[p++]
            var node = c(p++)
            val isFinal = (node and VALUE_IS_FINAL) != 0
            node = node and 0x7fff
            val value = readValue(p, node)
            p = skipValue(p, node)
            stack += (p.toLong() shl 32) or (((length - 1) shl 16).toLong()) or str.length.toLong()
            str.append(trieUnit)
            if (isFinal) {
                out += str.toString() to value
                return -1
            }
            return p + value
        }
        while (true) {
            var p = posI
            if (p < 0) {
                if (stack.isEmpty()) return out
                val top = stack.removeAt(stack.size - 1)
                var length = top.toInt()
                p = (top shr 32).toInt()
                str.setLength(length and 0xffff)
                length = length ushr 16
                if (length > 1) {
                    p = branchNext(p, length)
                    if (p < 0) {
                        posI = -1
                        continue
                    }
                } else {
                    str.append(chars[p++])
                }
            }
            // Walk to the next value.
            var emitted = false
            while (!emitted) {
                var node = c(p++)
                if (node >= MIN_VALUE_LEAD) {
                    if (skipValueFlag) {
                        p = skipNodeValue(p, node)
                        node = node and NODE_TYPE_MASK
                        skipValueFlag = false
                    } else {
                        val isFinal = (node and VALUE_IS_FINAL) != 0
                        val value = if (isFinal) readValue(p, node and 0x7fff) else readNodeValue(p, node)
                        out += str.toString() to value
                        if (isFinal) {
                            posI = -1
                        } else {
                            posI = p - 1
                            skipValueFlag = true
                        }
                        emitted = true
                        continue
                    }
                }
                if (node < MIN_LINEAR_MATCH) {
                    if (node == 0) node = c(p++)
                    p = branchNext(p, node + 1)
                    if (p < 0) {
                        posI = -1
                        emitted = true
                    }
                } else {
                    val length = node - MIN_LINEAR_MATCH + 1
                    str.append(chars, p, p + length)
                    p += length
                }
            }
        }
    }

    private fun valueResult(finalBit: Int) = if (finalBit != 0) TrieResult.FinalValue else TrieResult.IntermediateValue

    private fun readValue(p: Int, lead: Int): Int = when {
        lead < MIN_TWO_UNIT_VALUE_LEAD -> lead
        lead < THREE_UNIT_VALUE_LEAD -> ((lead - MIN_TWO_UNIT_VALUE_LEAD) shl 16) or c(p)
        else -> (c(p) shl 16) or c(p + 1)
    }

    private fun skipValue(p: Int, lead: Int): Int = if (lead >= MIN_TWO_UNIT_VALUE_LEAD) p + (if (lead < THREE_UNIT_VALUE_LEAD) 1 else 2) else p

    private fun readNodeValue(p: Int, lead: Int): Int = when {
        lead < MIN_TWO_UNIT_NODE_VALUE_LEAD -> (lead shr 6) - 1
        lead < THREE_UNIT_NODE_VALUE_LEAD -> (((lead and 0x7fc0) - MIN_TWO_UNIT_NODE_VALUE_LEAD) shl 10) or c(p)
        else -> (c(p) shl 16) or c(p + 1)
    }

    private fun skipNodeValue(p: Int, lead: Int): Int =
        if (lead >= MIN_TWO_UNIT_NODE_VALUE_LEAD) p + (if (lead < THREE_UNIT_NODE_VALUE_LEAD) 1 else 2) else p

    private fun jumpByDelta(p0: Int): Int {
        var p = p0
        var delta = c(p++)
        if (delta >= MIN_TWO_UNIT_DELTA_LEAD) {
            if (delta == THREE_UNIT_DELTA_LEAD) {
                delta = (c(p) shl 16) or c(p + 1)
                p += 2
            } else {
                delta = ((delta - MIN_TWO_UNIT_DELTA_LEAD) shl 16) or c(p++)
            }
        }
        return p + delta
    }

    private fun skipDelta(p0: Int): Int {
        var p = p0
        val delta = c(p++)
        if (delta >= MIN_TWO_UNIT_DELTA_LEAD) p += if (delta == THREE_UNIT_DELTA_LEAD) 2 else 1
        return p
    }

    private fun branchNext(p0: Int, len0: Int, inUnit: Int): TrieResult {
        var p = p0
        var length = len0
        if (length == 0) length = c(p++)
        ++length
        while (length > MAX_BRANCH_LINEAR_SUB_NODE_LENGTH) {
            if (inUnit < c(p++)) {
                length = length shr 1
                p = jumpByDelta(p)
            } else {
                length -= length shr 1
                p = skipDelta(p)
            }
        }
        do {
            if (inUnit == c(p++)) {
                var node = c(p)
                val result: TrieResult
                if (node and VALUE_IS_FINAL != 0) {
                    result = TrieResult.FinalValue
                } else {
                    ++p
                    val delta: Int
                    if (node < MIN_TWO_UNIT_VALUE_LEAD) {
                        delta = node
                    } else if (node < THREE_UNIT_VALUE_LEAD) {
                        delta = ((node - MIN_TWO_UNIT_VALUE_LEAD) shl 16) or c(p++)
                    } else {
                        delta = (c(p) shl 16) or c(p + 1)
                        p += 2
                    }
                    p += delta
                    node = c(p)
                    result = if (node >= MIN_VALUE_LEAD) valueResult(node shr 15) else TrieResult.NoValue
                }
                pos = p
                return result
            }
            --length
            p = skipValue(p + 1, c(p) and 0x7fff)
        } while (length > 1)
        if (inUnit == c(p++)) {
            pos = p
            val node = c(p)
            return if (node >= MIN_VALUE_LEAD) valueResult(node shr 15) else TrieResult.NoValue
        }
        stop()
        return TrieResult.NoMatch
    }

    private fun nextImpl(p0: Int, inUnit: Int): TrieResult {
        var p = p0
        var node = c(p++)
        while (true) {
            if (node < MIN_LINEAR_MATCH) {
                return branchNext(p, node, inUnit)
            } else if (node < MIN_VALUE_LEAD) {
                var length = node - MIN_LINEAR_MATCH
                if (inUnit == c(p++)) {
                    remainingMatchLength = --length
                    pos = p
                    node = c(p)
                    return if (length < 0 && node >= MIN_VALUE_LEAD) valueResult(node shr 15) else TrieResult.NoValue
                }
                break
            } else if (node and VALUE_IS_FINAL != 0) {
                break
            } else {
                p = skipNodeValue(p, node)
                node = node and NODE_TYPE_MASK
            }
        }
        stop()
        return TrieResult.NoMatch
    }

    internal companion object {
        const val MAX_BRANCH_LINEAR_SUB_NODE_LENGTH = 5
        const val MIN_LINEAR_MATCH = 0x30
        const val MAX_LINEAR_MATCH_LENGTH = 0x10
        const val MIN_VALUE_LEAD = MIN_LINEAR_MATCH + MAX_LINEAR_MATCH_LENGTH
        const val NODE_TYPE_MASK = MIN_VALUE_LEAD - 1
        const val VALUE_IS_FINAL = 0x8000
        const val MAX_ONE_UNIT_VALUE = 0x3fff
        const val MIN_TWO_UNIT_VALUE_LEAD = MAX_ONE_UNIT_VALUE + 1
        const val THREE_UNIT_VALUE_LEAD = 0x7fff
        const val MAX_ONE_UNIT_NODE_VALUE = 0xff
        const val MIN_TWO_UNIT_NODE_VALUE_LEAD = MIN_VALUE_LEAD + ((MAX_ONE_UNIT_NODE_VALUE + 1) shl 6)
        const val THREE_UNIT_NODE_VALUE_LEAD = 0x7fc0
        const val MAX_ONE_UNIT_DELTA = 0xfbff
        const val MIN_TWO_UNIT_DELTA_LEAD = MAX_ONE_UNIT_DELTA + 1
        const val THREE_UNIT_DELTA_LEAD = 0xffff
    }
}
