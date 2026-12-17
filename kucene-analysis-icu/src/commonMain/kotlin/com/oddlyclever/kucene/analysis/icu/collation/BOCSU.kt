package com.oddlyclever.kucene.analysis.icu.collation

/** Binary Ordered Compression for Unicode, for the identical level, ported from ICU4J 77.1's `BOCSU`. */
internal object BOCSU {
    private const val SLOPE_MIN = 3
    private const val SLOPE_MAX = 0xff
    private const val SLOPE_MIDDLE = 0x81
    private const val SLOPE_TAIL_COUNT = SLOPE_MAX - SLOPE_MIN + 1
    private const val SLOPE_SINGLE = 80
    private const val SLOPE_LEAD_2 = 42
    private const val SLOPE_LEAD_3 = 3
    private const val SLOPE_REACH_POS_1 = SLOPE_SINGLE
    private const val SLOPE_REACH_NEG_1 = -SLOPE_SINGLE
    private const val SLOPE_REACH_POS_2 = SLOPE_LEAD_2 * SLOPE_TAIL_COUNT + SLOPE_LEAD_2 - 1
    private const val SLOPE_REACH_NEG_2 = -SLOPE_REACH_POS_2 - 1
    private const val SLOPE_REACH_POS_3 = SLOPE_LEAD_3 * SLOPE_TAIL_COUNT * SLOPE_TAIL_COUNT + (SLOPE_LEAD_3 - 1) * SLOPE_TAIL_COUNT + (SLOPE_TAIL_COUNT - 1)
    private const val SLOPE_REACH_NEG_3 = -SLOPE_REACH_POS_3 - 1
    private const val SLOPE_START_POS_2 = SLOPE_MIDDLE + SLOPE_SINGLE + 1
    private const val SLOPE_START_POS_3 = SLOPE_START_POS_2 + SLOPE_LEAD_2
    private const val SLOPE_START_NEG_2 = SLOPE_MIDDLE + SLOPE_REACH_NEG_1
    private const val SLOPE_START_NEG_3 = SLOPE_START_NEG_2 - SLOPE_LEAD_2

    /** Appends the BOCSU encoding of [s] to [sink] and returns the last code point, as ICU does. */
    fun writeIdenticalLevelRun(prevIn: Int, s: CharSequence, sink: SortKeySink): Int {
        var prev = prevIn
        var i = 0
        val buf = ByteArray(4)
        while (i < s.length) {
            prev = if (prev < 0x4e00 || prev >= 0xa000) (prev and 0x7f.inv()) - SLOPE_REACH_NEG_1 else 0x9fff - SLOPE_REACH_POS_2
            val c = CollationIterator.codePointAt(s, i)
            i += CollationIterator.charCount(c)
            if (c == 0xfffe) {
                sink.append(2)
                prev = 0
            } else {
                val n = writeDiff(c - prev, buf, 0)
                sink.append(buf, n)
                prev = c
            }
        }
        return prev
    }

    private fun negDivMod(number: Int, factor: Int): Pair<Int, Int> {
        var modulo = number % factor
        var result = number / factor
        if (modulo < 0) {
            --result
            modulo += factor
        }
        return result to modulo
    }

    private fun writeDiff(diffIn: Int, buffer: ByteArray, offsetIn: Int): Int {
        var diff = diffIn
        var offset = offsetIn
        if (diff >= SLOPE_REACH_NEG_1) {
            if (diff <= SLOPE_REACH_POS_1) {
                buffer[offset++] = (SLOPE_MIDDLE + diff).toByte()
            } else if (diff <= SLOPE_REACH_POS_2) {
                buffer[offset++] = (SLOPE_START_POS_2 + diff / SLOPE_TAIL_COUNT).toByte()
                buffer[offset++] = (SLOPE_MIN + diff % SLOPE_TAIL_COUNT).toByte()
            } else if (diff <= SLOPE_REACH_POS_3) {
                buffer[offset + 2] = (SLOPE_MIN + diff % SLOPE_TAIL_COUNT).toByte()
                diff /= SLOPE_TAIL_COUNT
                buffer[offset + 1] = (SLOPE_MIN + diff % SLOPE_TAIL_COUNT).toByte()
                buffer[offset] = (SLOPE_START_POS_3 + diff / SLOPE_TAIL_COUNT).toByte()
                offset += 3
            } else {
                buffer[offset + 3] = (SLOPE_MIN + diff % SLOPE_TAIL_COUNT).toByte()
                diff /= SLOPE_TAIL_COUNT
                buffer[offset + 2] = (SLOPE_MIN + diff % SLOPE_TAIL_COUNT).toByte()
                diff /= SLOPE_TAIL_COUNT
                buffer[offset + 1] = (SLOPE_MIN + diff % SLOPE_TAIL_COUNT).toByte()
                buffer[offset] = SLOPE_MAX.toByte()
                offset += 4
            }
        } else {
            val (q, modulo) = negDivMod(diff, SLOPE_TAIL_COUNT)
            if (diff >= SLOPE_REACH_NEG_2) {
                buffer[offset++] = (SLOPE_START_NEG_2 + q).toByte()
                buffer[offset++] = (SLOPE_MIN + modulo).toByte()
            } else if (diff >= SLOPE_REACH_NEG_3) {
                buffer[offset + 2] = (SLOPE_MIN + modulo).toByte()
                val r = negDivMod(q, SLOPE_TAIL_COUNT)
                buffer[offset + 1] = (SLOPE_MIN + r.second).toByte()
                buffer[offset] = (SLOPE_START_NEG_3 + r.first).toByte()
                offset += 3
            } else {
                buffer[offset + 3] = (SLOPE_MIN + modulo).toByte()
                val r = negDivMod(q, SLOPE_TAIL_COUNT)
                buffer[offset + 2] = (SLOPE_MIN + r.second).toByte()
                val r2 = negDivMod(r.first, SLOPE_TAIL_COUNT)
                buffer[offset + 1] = (SLOPE_MIN + r2.second).toByte()
                buffer[offset] = SLOPE_MIN.toByte()
                offset += 4
            }
        }
        return offset
    }
}
