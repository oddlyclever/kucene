package com.oddlyclever.kucene.analysis.icu.collation

/** Iterates UTF-16 text assumed to be in FCD form, ported from ICU4J 77.1's `UTF16CollationIterator`. */
internal open class UTF16CollationIterator(d: CollationData, numeric: Boolean, s: CharSequence, p: Int) : CollationIterator(d, numeric) {
    protected var seq: CharSequence = s
    protected var start = 0
    protected var pos = p
    protected var limit = s.length

    override fun resetToOffset(newOffset: Int) {
        reset()
        pos = start + newOffset
    }

    override fun getOffset(): Int = pos - start

    override fun nextCodePoint(): Int {
        if (pos == limit) return Collation.SENTINEL_CP
        val c = seq[pos++]
        if (c.isHighSurrogate() && pos != limit) {
            val trail = seq[pos]
            if (trail.isLowSurrogate()) {
                ++pos
                return ((c.code - 0xD800) shl 10) + (trail.code - 0xDC00) + 0x10000
            }
        }
        return c.code
    }

    override fun previousCodePoint(): Int {
        if (pos == start) return Collation.SENTINEL_CP
        val c = seq[--pos]
        if (c.isLowSurrogate() && pos != start) {
            val lead = seq[pos - 1]
            if (lead.isHighSurrogate()) {
                --pos
                return ((lead.code - 0xD800) shl 10) + (c.code - 0xDC00) + 0x10000
            }
        }
        return c.code
    }

    override fun handleNextCE32(): Long {
        if (pos == limit) return NO_CP_AND_CE32
        val c = seq[pos++]
        return makeCodePointAndCE32Pair(c.code, trie.getFromU16SingleLead(c))
    }

    override fun handleGetTrailSurrogate(): Char {
        if (pos == limit) return 0.toChar()
        val trail = seq[pos]
        if (trail.isLowSurrogate()) ++pos
        return trail
    }

    override fun forwardNumCodePoints(num: Int) {
        var n = num
        while (n > 0 && pos != limit) {
            val c = seq[pos++]
            --n
            if (c.isHighSurrogate() && pos != limit && seq[pos].isLowSurrogate()) ++pos
        }
    }

    override fun backwardNumCodePoints(num: Int) {
        var n = num
        while (n > 0 && pos != start) {
            val c = seq[--pos]
            --n
            if (c.isLowSurrogate() && pos != start && seq[pos - 1].isHighSurrogate()) --pos
        }
    }
}

/**
 * Iterates UTF-16 text that may not be in FCD form, decomposing segments that are not, ported from ICU4J 77.1's
 * `FCDUTF16CollationIterator`.
 */
internal class FCDUTF16CollationIterator(d: CollationData, numeric: Boolean, s: CharSequence, p: Int) : UTF16CollationIterator(d, numeric, s, p) {
    private val rawSeq: CharSequence = s
    private var segmentStart = p
    private var segmentLimit = 0
    private val rawLimit = s.length
    private val nfcImpl = d.nfcImpl
    private var checkDir = 1

    override fun resetToOffset(newOffset: Int) {
        reset()
        seq = rawSeq
        pos = RAW_START + newOffset
        start = pos
        segmentStart = pos
        limit = rawLimit
        checkDir = 1
    }

    override fun getOffset(): Int = when {
        checkDir != 0 || seq === rawSeq -> pos - RAW_START
        pos == start -> segmentStart - RAW_START
        else -> segmentLimit - RAW_START
    }

    private fun nextUnit(forHandle: Boolean): Char? {
        while (true) {
            if (checkDir > 0) {
                if (pos == limit) return null
                var c = seq[pos++]
                if (CollationFCD.hasTccc(c.code)) {
                    if (CollationFCD.maybeTibetanCompositeVowel(c.code) || (pos != limit && CollationFCD.hasLccc(seq[pos].code))) {
                        --pos
                        nextSegment()
                        c = seq[pos++]
                    }
                }
                return c
            } else if (checkDir == 0 && pos != limit) {
                return seq[pos++]
            } else {
                switchToForward()
            }
        }
    }

    override fun nextCodePoint(): Int {
        val c = nextUnit(false) ?: return Collation.SENTINEL_CP
        if (c.isHighSurrogate() && pos != limit) {
            val trail = seq[pos]
            if (trail.isLowSurrogate()) {
                ++pos
                return ((c.code - 0xD800) shl 10) + (trail.code - 0xDC00) + 0x10000
            }
        }
        return c.code
    }

    override fun previousCodePoint(): Int {
        var c: Char
        while (true) {
            if (checkDir < 0) {
                if (pos == start) return Collation.SENTINEL_CP
                c = seq[--pos]
                if (CollationFCD.hasLccc(c.code)) {
                    if (CollationFCD.maybeTibetanCompositeVowel(c.code) || (pos != start && CollationFCD.hasTccc(seq[pos - 1].code))) {
                        ++pos
                        previousSegment()
                        c = seq[--pos]
                    }
                }
                break
            } else if (checkDir == 0 && pos != start) {
                c = seq[--pos]
                break
            } else {
                switchToBackward()
            }
        }
        if (c.isLowSurrogate() && pos != start) {
            val lead = seq[pos - 1]
            if (lead.isHighSurrogate()) {
                --pos
                return ((lead.code - 0xD800) shl 10) + (c.code - 0xDC00) + 0x10000
            }
        }
        return c.code
    }

    override fun handleNextCE32(): Long {
        val c = nextUnit(true) ?: return NO_CP_AND_CE32
        return makeCodePointAndCE32Pair(c.code, trie.getFromU16SingleLead(c))
    }

    override fun forwardNumCodePoints(num: Int) {
        var n = num
        while (n > 0 && nextCodePoint() >= 0) --n
    }

    override fun backwardNumCodePoints(num: Int) {
        var n = num
        while (n > 0 && previousCodePoint() >= 0) --n
    }

    private fun switchToForward() {
        if (checkDir < 0) {
            start = pos
            segmentStart = pos
            if (pos == segmentLimit) {
                limit = rawLimit
                checkDir = 1
            } else {
                checkDir = 0
            }
        } else {
            if (seq !== rawSeq) {
                seq = rawSeq
                pos = segmentLimit
                start = pos
                segmentStart = pos
            }
            limit = rawLimit
            checkDir = 1
        }
    }

    private fun nextSegment() {
        var p = pos
        var prevCC = 0
        while (true) {
            var q = p
            var c = codePointAt(seq, p)
            p += charCount(c)
            val fcd16 = nfcImpl.getFCD16(c)
            val leadCC = fcd16 shr 8
            if (leadCC == 0 && q != pos) {
                limit = q
                segmentLimit = q
                break
            }
            if (leadCC != 0 && (prevCC > leadCC || CollationFCD.isFCD16OfTibetanCompositeVowel(fcd16))) {
                do {
                    q = p
                    if (p == rawLimit) break
                    c = codePointAt(seq, p)
                    p += charCount(c)
                } while (nfcImpl.getFCD16(c) > 0xff)
                normalize(pos, q)
                pos = start
                break
            }
            prevCC = fcd16 and 0xff
            if (p == rawLimit || prevCC == 0) {
                limit = p
                segmentLimit = p
                break
            }
        }
        checkDir = 0
    }

    private fun switchToBackward() {
        if (checkDir > 0) {
            limit = pos
            segmentLimit = pos
            if (pos == segmentStart) {
                start = RAW_START
                checkDir = -1
            } else {
                checkDir = 0
            }
        } else {
            if (seq !== rawSeq) {
                seq = rawSeq
                pos = segmentStart
                limit = pos
                segmentLimit = pos
            }
            start = RAW_START
            checkDir = -1
        }
    }

    private fun previousSegment() {
        var p = pos
        var nextCC = 0
        while (true) {
            var q = p
            var c = codePointBefore(seq, p)
            p -= charCount(c)
            var fcd16 = nfcImpl.getFCD16(c)
            val trailCC = fcd16 and 0xff
            if (trailCC == 0 && q != pos) {
                start = q
                segmentStart = q
                break
            }
            if (trailCC != 0 && ((nextCC != 0 && trailCC > nextCC) || CollationFCD.isFCD16OfTibetanCompositeVowel(fcd16))) {
                do {
                    q = p
                    if (fcd16 <= 0xff || p == RAW_START) break
                    c = codePointBefore(seq, p)
                    p -= charCount(c)
                    fcd16 = nfcImpl.getFCD16(c)
                } while (fcd16 != 0)
                normalize(q, pos)
                pos = limit
                break
            }
            nextCC = fcd16 shr 8
            if (p == RAW_START || nextCC == 0) {
                start = p
                segmentStart = p
                break
            }
        }
        checkDir = 0
    }

    private fun normalize(from: Int, to: Int) {
        val normalized = nfcImpl.decompose(rawSeq, from, to)
        segmentStart = from
        segmentLimit = to
        seq = normalized
        start = 0
        limit = normalized.length
    }

    private companion object {
        const val RAW_START = 0

        fun codePointBefore(s: CharSequence, i: Int): Int {
            val c = s[i - 1]
            if (c.isLowSurrogate() && i >= 2 && s[i - 2].isHighSurrogate()) {
                return ((s[i - 2].code - 0xD800) shl 10) + (c.code - 0xDC00) + 0x10000
            }
            return c.code
        }
    }
}
