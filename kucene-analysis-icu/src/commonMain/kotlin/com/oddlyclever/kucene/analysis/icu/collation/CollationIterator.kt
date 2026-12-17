package com.oddlyclever.kucene.analysis.icu.collation

import com.oddlyclever.kucene.analysis.icu.dictionary.CharsTrie
import com.oddlyclever.kucene.analysis.icu.dictionary.TrieResult

/**
 * Turns text into collation elements (CEs), ported from ICU4J 77.1's `CollationIterator` (the forward direction,
 * which sort keys use).
 */
internal abstract class CollationIterator(protected val data: CollationData, numeric: Boolean) {
    protected val trie: CollationTrie by lazy(LazyThreadSafetyMode.NONE) { data.trie }

    private class CEBuffer {
        var length = 0
        private var buffer = LongArray(INITIAL_CAPACITY)

        fun append(ce: Long) {
            if (length >= INITIAL_CAPACITY) ensureAppendCapacity(1)
            buffer[length++] = ce
        }

        fun appendUnsafe(ce: Long) {
            buffer[length++] = ce
        }

        fun ensureAppendCapacity(appCap: Int) {
            var capacity = buffer.size
            if (length + appCap <= capacity) return
            do {
                capacity *= if (capacity < 1000) 4 else 2
            } while (capacity < length + appCap)
            buffer = buffer.copyOf(capacity)
        }

        fun incLength() {
            if (length >= INITIAL_CAPACITY) ensureAppendCapacity(1)
            ++length
        }

        fun set(i: Int, ce: Long): Long {
            buffer[i] = ce
            return ce
        }

        fun get(i: Int): Long = buffer[i]

        companion object {
            const val INITIAL_CAPACITY = 40
        }
    }

    private class SkippedState {
        private val oldBuffer = StringBuilder()
        private val newBuffer = StringBuilder()
        private var pos = 0
        private var skipLengthAtMatch = 0
        private val state = CharsTrie.State()

        fun clear() {
            oldBuffer.setLength(0)
            pos = 0
        }

        fun isEmpty(): Boolean = oldBuffer.isEmpty()

        fun hasNext(): Boolean = pos < oldBuffer.length

        fun next(): Int {
            val c = codePointAt(oldBuffer, pos)
            pos += charCount(c)
            return c
        }

        fun incBeyond() {
            ++pos
        }

        fun backwardNumCodePoints(n: Int): Int {
            val length = oldBuffer.length
            val beyond = pos - length
            return if (beyond > 0) {
                if (beyond >= n) {
                    pos -= n
                    n
                } else {
                    pos = offsetByCodePoints(oldBuffer, length, beyond - n)
                    beyond
                }
            } else {
                pos = offsetByCodePoints(oldBuffer, pos, -n)
                0
            }
        }

        fun setFirstSkipped(c: Int) {
            skipLengthAtMatch = 0
            newBuffer.setLength(0)
            appendCodePoint(newBuffer, c)
        }

        fun skip(c: Int) {
            appendCodePoint(newBuffer, c)
        }

        fun recordMatch() {
            skipLengthAtMatch = newBuffer.length
        }

        fun replaceMatch() {
            val oldLength = oldBuffer.length
            if (pos > oldLength) pos = oldLength
            val rest = oldBuffer.substring(pos)
            oldBuffer.setLength(0)
            oldBuffer.append(newBuffer, 0, skipLengthAtMatch).append(rest)
            pos = 0
        }

        fun saveTrieState(trie: CharsTrie) {
            trie.saveState(state)
        }

        fun resetToTrieState(trie: CharsTrie) {
            trie.resetToState(state)
        }
    }

    private var ceBuffer = CEBuffer()
    private var cesIndex = 0
    private var skipped: SkippedState? = null
    private var numCpFwd = -1
    private var isNumeric = numeric

    abstract fun resetToOffset(newOffset: Int)

    abstract fun getOffset(): Int

    fun nextCE(): Long {
        if (cesIndex < ceBuffer.length) return ceBuffer.get(cesIndex++)
        ceBuffer.incLength()
        val cAndCE32 = handleNextCE32()
        val c = (cAndCE32 shr 32).toInt()
        var ce32 = cAndCE32.toInt()
        var t = ce32 and 0xff
        if (t < Collation.SPECIAL_CE32_LOW_BYTE) {
            return ceBuffer.set(cesIndex++, simpleCE(ce32, t))
        }
        val d: CollationData
        if (t == Collation.SPECIAL_CE32_LOW_BYTE) {
            if (c < 0) return ceBuffer.set(cesIndex++, Collation.NO_CE)
            d = data.base!!
            ce32 = d.getCE32(c)
            t = ce32 and 0xff
            if (t < Collation.SPECIAL_CE32_LOW_BYTE) return ceBuffer.set(cesIndex++, simpleCE(ce32, t))
        } else {
            d = data
        }
        if (t == Collation.LONG_PRIMARY_CE32_LOW_BYTE) {
            return ceBuffer.set(cesIndex++, ((ce32 - t).toLong() shl 32) or Collation.COMMON_SEC_AND_TER_CE.toLong())
        }
        return nextCEFromCE32(d, c, ce32)
    }

    private fun simpleCE(ce32: Int, t: Int): Long =
        ((ce32 and 0xffff0000.toInt()).toLong() shl 32) or ((ce32 and 0xff00).toLong() shl 16) or (t shl 8).toLong()

    fun fetchCEs(): Int {
        while (nextCE() != Collation.NO_CE) cesIndex = ceBuffer.length
        return ceBuffer.length
    }

    fun setCurrentCE(ce: Long) {
        ceBuffer.set(cesIndex - 1, ce)
    }

    fun getCEsLength(): Int = ceBuffer.length

    fun getCE(i: Int): Long = ceBuffer.get(i)

    fun clearCEs() {
        cesIndex = 0
        ceBuffer.length = 0
    }

    fun clearCEsIfNoneRemaining() {
        if (cesIndex == ceBuffer.length) clearCEs()
    }

    abstract fun nextCodePoint(): Int

    abstract fun previousCodePoint(): Int

    protected fun reset() {
        cesIndex = 0
        ceBuffer.length = 0
        skipped?.clear()
    }

    protected fun reset(numeric: Boolean) {
        reset()
        isNumeric = numeric
    }

    protected open fun handleNextCE32(): Long {
        val c = nextCodePoint()
        if (c < 0) return NO_CP_AND_CE32
        return makeCodePointAndCE32Pair(c, data.getCE32(c))
    }

    protected fun makeCodePointAndCE32Pair(c: Int, ce32: Int): Long = (c.toLong() shl 32) or (ce32.toLong() and 0xffffffffL)

    protected open fun handleGetTrailSurrogate(): Char = 0.toChar()

    protected open fun forbidSurrogateCodePoints(): Boolean = false

    protected abstract fun forwardNumCodePoints(num: Int)

    protected abstract fun backwardNumCodePoints(num: Int)

    protected open fun getDataCE32(c: Int): Int = data.getCE32(c)

    /** Resolves a builder-only CE32 while compiling rules; only the data builder's iterator has any. */
    protected open fun getCE32FromBuilderData(ce32: Int): Int = throw IllegalStateException("internal program error: should be unreachable")

    protected fun appendCEsFromCE32(dIn: CollationData, cIn: Int, ce32In: Int, forward: Boolean) {
        var d = dIn
        var c = cIn
        var ce32 = ce32In
        while (Collation.isSpecialCE32(ce32)) {
            when (Collation.tagFromCE32(ce32)) {
                Collation.FALLBACK_TAG, Collation.RESERVED_TAG_3 ->
                    throw IllegalStateException("internal program error: should be unreachable")
                Collation.BUILDER_DATA_TAG -> {
                    ce32 = getCE32FromBuilderData(ce32)
                    if (ce32 == Collation.FALLBACK_CE32) {
                        d = data.base!!
                        ce32 = d.getCE32(c)
                    }
                }
                Collation.LONG_PRIMARY_TAG -> {
                    ceBuffer.append(Collation.ceFromLongPrimaryCE32(ce32))
                    return
                }
                Collation.LONG_SECONDARY_TAG -> {
                    ceBuffer.append(Collation.ceFromLongSecondaryCE32(ce32))
                    return
                }
                Collation.LATIN_EXPANSION_TAG -> {
                    ceBuffer.ensureAppendCapacity(2)
                    ceBuffer.set(ceBuffer.length, Collation.latinCE0FromCE32(ce32))
                    ceBuffer.set(ceBuffer.length + 1, Collation.latinCE1FromCE32(ce32))
                    ceBuffer.length += 2
                    return
                }
                Collation.EXPANSION32_TAG -> {
                    var index = Collation.indexFromCE32(ce32)
                    var length = Collation.lengthFromCE32(ce32)
                    ceBuffer.ensureAppendCapacity(length)
                    do {
                        ceBuffer.appendUnsafe(Collation.ceFromCE32(d.ce32s[index++]))
                    } while (--length > 0)
                    return
                }
                Collation.EXPANSION_TAG -> {
                    var index = Collation.indexFromCE32(ce32)
                    var length = Collation.lengthFromCE32(ce32)
                    ceBuffer.ensureAppendCapacity(length)
                    do {
                        ceBuffer.appendUnsafe(d.ces[index++])
                    } while (--length > 0)
                    return
                }
                Collation.PREFIX_TAG -> {
                    if (forward) backwardNumCodePoints(1)
                    ce32 = getCE32FromPrefix(d, ce32)
                    if (forward) forwardNumCodePoints(1)
                }
                Collation.CONTRACTION_TAG -> {
                    val index = Collation.indexFromCE32(ce32)
                    val defaultCE32 = d.getCE32FromContexts(index)
                    if (!forward) {
                        ce32 = defaultCE32
                        continue
                    }
                    val nextCp: Int
                    val s = skipped
                    if (s == null && numCpFwd < 0) {
                        nextCp = nextCodePoint()
                        if (nextCp < 0) {
                            ce32 = defaultCE32
                            continue
                        } else if ((ce32 and Collation.CONTRACT_NEXT_CCC) != 0 && !CollationFCD.mayHaveLccc(nextCp)) {
                            backwardNumCodePoints(1)
                            ce32 = defaultCE32
                            continue
                        }
                    } else {
                        nextCp = nextSkippedCodePoint()
                        if (nextCp < 0) {
                            ce32 = defaultCE32
                            continue
                        } else if ((ce32 and Collation.CONTRACT_NEXT_CCC) != 0 && !CollationFCD.mayHaveLccc(nextCp)) {
                            backwardNumSkipped(1)
                            ce32 = defaultCE32
                            continue
                        }
                    }
                    ce32 = nextCE32FromContraction(d, ce32, d.contexts, index + 2, defaultCE32, nextCp)
                    if (ce32 == Collation.NO_CE32) return
                }
                Collation.DIGIT_TAG -> {
                    if (isNumeric) {
                        appendNumericCEs(ce32, forward)
                        return
                    }
                    ce32 = d.ce32s[Collation.indexFromCE32(ce32)]
                }
                Collation.U0000_TAG -> ce32 = d.ce32s[0]
                Collation.HANGUL_TAG -> {
                    val jamoCE32s = d.jamoCE32s
                    c -= HANGUL_BASE
                    val t = c % JAMO_T_COUNT
                    c /= JAMO_T_COUNT
                    val v = c % JAMO_V_COUNT
                    c /= JAMO_V_COUNT
                    if ((ce32 and Collation.HANGUL_NO_SPECIAL_JAMO) != 0) {
                        ceBuffer.ensureAppendCapacity(if (t == 0) 2 else 3)
                        ceBuffer.set(ceBuffer.length, Collation.ceFromCE32(jamoCE32s[c]))
                        ceBuffer.set(ceBuffer.length + 1, Collation.ceFromCE32(jamoCE32s[19 + v]))
                        ceBuffer.length += 2
                        if (t != 0) ceBuffer.appendUnsafe(Collation.ceFromCE32(jamoCE32s[39 + t]))
                        return
                    }
                    appendCEsFromCE32(d, Collation.SENTINEL_CP, jamoCE32s[c], forward)
                    appendCEsFromCE32(d, Collation.SENTINEL_CP, jamoCE32s[19 + v], forward)
                    if (t == 0) return
                    ce32 = jamoCE32s[39 + t]
                    c = Collation.SENTINEL_CP
                }
                Collation.LEAD_SURROGATE_TAG -> {
                    val trail = handleGetTrailSurrogate()
                    if (trail.isLowSurrogate()) {
                        c = ((c - 0xD800) shl 10) + (trail.code - 0xDC00) + 0x10000
                        ce32 = ce32 and Collation.LEAD_TYPE_MASK
                        if (ce32 == Collation.LEAD_ALL_UNASSIGNED) {
                            ce32 = Collation.UNASSIGNED_CE32
                        } else {
                            var fallback = ce32 == Collation.LEAD_ALL_FALLBACK
                            if (!fallback) {
                                ce32 = d.getCE32FromSupplementary(c)
                                fallback = ce32 == Collation.FALLBACK_CE32
                            }
                            if (fallback) {
                                d = d.base!!
                                ce32 = d.getCE32FromSupplementary(c)
                            }
                        }
                    } else {
                        ce32 = Collation.UNASSIGNED_CE32
                    }
                }
                Collation.OFFSET_TAG -> {
                    ceBuffer.append(d.getCEFromOffsetCE32(c, ce32))
                    return
                }
                Collation.IMPLICIT_TAG -> {
                    if (isSurrogate(c) && forbidSurrogateCodePoints()) {
                        ce32 = Collation.FFFD_CE32
                    } else {
                        ceBuffer.append(Collation.unassignedCEFromCodePoint(c))
                        return
                    }
                }
            }
        }
        ceBuffer.append(Collation.ceFromSimpleCE32(ce32))
    }

    private fun nextCEFromCE32(d: CollationData, c: Int, ce32: Int): Long {
        --ceBuffer.length
        appendCEsFromCE32(d, c, ce32, true)
        return ceBuffer.get(cesIndex++)
    }

    private fun getCE32FromPrefix(d: CollationData, ce32In: Int): Int {
        var index = Collation.indexFromCE32(ce32In)
        var ce32 = d.getCE32FromContexts(index)
        index += 2
        var lookBehind = 0
        val prefixes = CharsTrie(d.contexts, index)
        while (true) {
            val c = previousCodePoint()
            if (c < 0) break
            ++lookBehind
            val match = prefixes.nextForCodePoint(c)
            if (match.hasValue()) ce32 = prefixes.getValue()
            if (!match.hasNext()) break
        }
        forwardNumCodePoints(lookBehind)
        return ce32
    }

    private fun nextSkippedCodePoint(): Int {
        val s = skipped
        if (s != null && s.hasNext()) return s.next()
        if (numCpFwd == 0) return Collation.SENTINEL_CP
        val c = nextCodePoint()
        if (s != null && !s.isEmpty() && c >= 0) s.incBeyond()
        if (numCpFwd > 0 && c >= 0) --numCpFwd
        return c
    }

    private fun backwardNumSkipped(nIn: Int) {
        var n = nIn
        val s = skipped
        if (s != null && !s.isEmpty()) n = s.backwardNumCodePoints(n)
        backwardNumCodePoints(n)
        if (numCpFwd >= 0) numCpFwd += n
    }

    private fun nextCE32FromContraction(d: CollationData, contractionCE32: Int, trieChars: CharSequence, trieOffset: Int, ce32In: Int, cIn: Int): Int {
        var ce32 = ce32In
        var c = cIn
        var lookAhead = 1
        var sinceMatch = 1
        val suffixes = CharsTrie(trieChars, trieOffset)
        skipped?.let { if (!it.isEmpty()) it.saveTrieState(suffixes) }
        var match = suffixes.firstForCodePoint(c)
        while (true) {
            var nextCp = 0
            if (match.hasValue()) {
                ce32 = suffixes.getValue()
                if (!match.hasNext()) return ce32
                c = nextSkippedCodePoint()
                if (c < 0) return ce32
                skipped?.let { if (!it.isEmpty()) it.saveTrieState(suffixes) }
                sinceMatch = 1
            } else if (match == TrieResult.NoMatch || run { nextCp = nextSkippedCodePoint(); nextCp < 0 }) {
                if ((contractionCE32 and Collation.CONTRACT_TRAILING_CCC) != 0 &&
                    ((contractionCE32 and Collation.CONTRACT_SINGLE_CP_NO_MATCH) == 0 || sinceMatch < lookAhead)
                ) {
                    if (sinceMatch > 1) {
                        backwardNumSkipped(sinceMatch)
                        c = nextSkippedCodePoint()
                        lookAhead -= sinceMatch - 1
                        sinceMatch = 1
                    }
                    if (d.getFCD16(c) > 0xff) return nextCE32FromDiscontiguousContraction(d, suffixes, ce32, lookAhead, c)
                }
                break
            } else {
                c = nextCp
                ++sinceMatch
            }
            ++lookAhead
            match = suffixes.nextForCodePoint(c)
        }
        backwardNumSkipped(sinceMatch)
        return ce32
    }

    private fun nextCE32FromDiscontiguousContraction(dIn: CollationData, suffixes: CharsTrie, ce32In: Int, lookAheadIn: Int, cIn: Int): Int {
        var d = dIn
        var ce32 = ce32In
        var lookAhead = lookAheadIn
        var c = cIn
        var fcd16 = d.getFCD16(c)
        val nextCp = nextSkippedCodePoint()
        if (nextCp < 0) {
            backwardNumSkipped(1)
            return ce32
        }
        ++lookAhead
        var prevCC = fcd16 and 0xff
        fcd16 = d.getFCD16(nextCp)
        if (fcd16 <= 0xff) {
            backwardNumSkipped(2)
            return ce32
        }
        var s = skipped
        if (s == null || s.isEmpty()) {
            if (s == null) {
                s = SkippedState()
                skipped = s
            }
            suffixes.reset()
            if (lookAhead > 2) {
                backwardNumCodePoints(lookAhead)
                suffixes.firstForCodePoint(nextCodePoint())
                for (i in 3 until lookAhead) suffixes.nextForCodePoint(nextCodePoint())
                forwardNumCodePoints(2)
            }
            s.saveTrieState(suffixes)
        } else {
            s.resetToTrieState(suffixes)
        }
        s.setFirstSkipped(c)
        var sinceMatch = 2
        c = nextCp
        while (true) {
            var matched = false
            if (prevCC < (fcd16 shr 8)) {
                val match = suffixes.nextForCodePoint(c)
                if (match.hasValue()) {
                    matched = true
                    ce32 = suffixes.getValue()
                    sinceMatch = 0
                    s.recordMatch()
                    if (!match.hasNext()) break
                    s.saveTrieState(suffixes)
                }
            }
            if (!matched) {
                s.skip(c)
                s.resetToTrieState(suffixes)
                prevCC = fcd16 and 0xff
            }
            c = nextSkippedCodePoint()
            if (c < 0) break
            ++sinceMatch
            fcd16 = d.getFCD16(c)
            if (fcd16 <= 0xff) break
        }
        backwardNumSkipped(sinceMatch)
        val isTopDiscontiguous = s.isEmpty()
        s.replaceMatch()
        if (isTopDiscontiguous && !s.isEmpty()) {
            c = Collation.SENTINEL_CP
            while (true) {
                appendCEsFromCE32(d, c, ce32, true)
                if (!s.hasNext()) break
                c = s.next()
                ce32 = getDataCE32(c)
                if (ce32 == Collation.FALLBACK_CE32) {
                    d = data.base!!
                    ce32 = d.getCE32(c)
                } else {
                    d = data
                }
            }
            s.clear()
            ce32 = Collation.NO_CE32
        }
        return ce32
    }

    private fun appendNumericCEs(ce32In: Int, forward: Boolean) {
        var ce32 = ce32In
        val digits = StringBuilder()
        if (forward) {
            while (true) {
                digits.append(Collation.digitFromCE32(ce32).toChar())
                if (numCpFwd == 0) break
                val c = nextCodePoint()
                if (c < 0) break
                ce32 = data.getCE32(c)
                if (ce32 == Collation.FALLBACK_CE32) ce32 = data.base!!.getCE32(c)
                if (!Collation.hasCE32Tag(ce32, Collation.DIGIT_TAG)) {
                    backwardNumCodePoints(1)
                    break
                }
                if (numCpFwd > 0) --numCpFwd
            }
        } else {
            while (true) {
                digits.append(Collation.digitFromCE32(ce32).toChar())
                val c = previousCodePoint()
                if (c < 0) break
                ce32 = data.getCE32(c)
                if (ce32 == Collation.FALLBACK_CE32) ce32 = data.base!!.getCE32(c)
                if (!Collation.hasCE32Tag(ce32, Collation.DIGIT_TAG)) {
                    forwardNumCodePoints(1)
                    break
                }
            }
            digits.reverse()
        }
        var pos = 0
        do {
            while (pos < digits.length - 1 && digits[pos].code == 0) ++pos
            var segmentLength = digits.length - pos
            if (segmentLength > 254) segmentLength = 254
            appendNumericSegmentCEs(digits.subSequence(pos, pos + segmentLength))
            pos += segmentLength
        } while (pos < digits.length)
    }

    private fun appendNumericSegmentCEs(digits: CharSequence) {
        var length = digits.length
        val numericPrimary = data.numericPrimary
        if (length <= 7) {
            var value = digits[0].code
            for (i in 1 until length) value = value * 10 + digits[i].code
            var firstByte = 2
            var numBytes = 74
            if (value < numBytes) {
                ceBuffer.append(Collation.makeCE(numericPrimary or ((firstByte + value) shl 16).toLong()))
                return
            }
            value -= numBytes
            firstByte += numBytes
            numBytes = 40
            if (value < numBytes * 254) {
                val primary = numericPrimary or ((firstByte + value / 254) shl 16).toLong() or ((2 + value % 254) shl 8).toLong()
                ceBuffer.append(Collation.makeCE(primary))
                return
            }
            value -= numBytes * 254
            firstByte += numBytes
            numBytes = 16
            if (value < numBytes * 254 * 254) {
                var primary = numericPrimary or (2 + value % 254).toLong()
                value /= 254
                primary = primary or ((2 + value % 254) shl 8).toLong()
                value /= 254
                primary = primary or ((firstByte + value % 254) shl 16).toLong()
                ceBuffer.append(Collation.makeCE(primary))
                return
            }
        }
        val numPairs = (length + 1) / 2
        var primary = numericPrimary or ((132 - 4 + numPairs) shl 16).toLong()
        while (digits[length - 1].code == 0 && digits[length - 2].code == 0) length -= 2
        var pair: Int
        var pos: Int
        if ((length and 1) != 0) {
            pair = digits[0].code
            pos = 1
        } else {
            pair = digits[0].code * 10 + digits[1].code
            pos = 2
        }
        pair = 11 + 2 * pair
        var shift = 8
        while (pos < length) {
            if (shift == 0) {
                primary = primary or pair.toLong()
                ceBuffer.append(Collation.makeCE(primary))
                primary = numericPrimary
                shift = 16
            } else {
                primary = primary or (pair shl shift).toLong()
                shift -= 8
            }
            pair = 11 + 2 * (digits[pos].code * 10 + digits[pos + 1].code)
            pos += 2
        }
        primary = primary or ((pair - 1) shl shift).toLong()
        ceBuffer.append(Collation.makeCE(primary))
    }

    companion object {
        const val NO_CP_AND_CE32: Long = (-1L shl 32) or (Collation.FALLBACK_CE32.toLong() and 0xffffffffL)
        const val HANGUL_BASE = 0xac00
        const val JAMO_T_COUNT = 28
        const val JAMO_V_COUNT = 21

        fun isSurrogate(c: Int): Boolean = (c and 0xfffff800.toInt()) == 0xd800

        fun isLeadSurrogate(c: Int): Boolean = (c and 0xfffffc00.toInt()) == 0xd800

        fun isTrailSurrogate(c: Int): Boolean = (c and 0xfffffc00.toInt()) == 0xdc00

        fun codePointAt(s: CharSequence, i: Int): Int {
            val c = s[i]
            if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
                return ((c.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00) + 0x10000
            }
            return c.code
        }

        fun charCount(c: Int): Int = if (c >= 0x10000) 2 else 1

        fun appendCodePoint(sb: StringBuilder, c: Int) {
            if (c < 0x10000) {
                sb.append(c.toChar())
            } else {
                sb.append((0xD800 + ((c - 0x10000) shr 10)).toChar()).append((0xDC00 + ((c - 0x10000) and 0x3ff)).toChar())
            }
        }

        /** `String.offsetByCodePoints` over [s]. */
        fun offsetByCodePoints(s: CharSequence, index: Int, offset: Int): Int {
            var i = index
            if (offset >= 0) {
                repeat(offset) {
                    i += if (s[i].isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) 2 else 1
                }
            } else {
                repeat(-offset) {
                    i -= if (i >= 2 && s[i - 1].isLowSurrogate() && s[i - 2].isHighSurrogate()) 2 else 1
                }
            }
            return i
        }
    }
}
