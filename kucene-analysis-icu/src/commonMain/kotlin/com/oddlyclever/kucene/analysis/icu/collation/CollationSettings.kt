package com.oddlyclever.kucene.analysis.icu.collation

/** A collator's attribute settings, ported from ICU4J 77.1's `CollationSettings`. */
internal class CollationSettings {
    var options = (Collator.TERTIARY shl STRENGTH_SHIFT) or (MAX_VAR_PUNCT shl MAX_VARIABLE_SHIFT)
    var variableTop = 0L
    var reorderTable: ByteArray? = null
    var minHighNoReorder = 0L
    var reorderRanges: LongArray? = null
    var reorderCodes: IntArray = IntArray(0)

    fun copy(): CollationSettings {
        val c = CollationSettings()
        c.options = options
        c.variableTop = variableTop
        c.reorderTable = reorderTable
        c.minHighNoReorder = minHighNoReorder
        c.reorderRanges = reorderRanges
        c.reorderCodes = reorderCodes
        return c
    }

    fun resetReordering() {
        reorderTable = null
        minHighNoReorder = 0
        reorderRanges = null
        reorderCodes = IntArray(0)
    }

    fun aliasReordering(data: CollationData, codesAndRanges: IntArray, codesLength: Int, table: ByteArray?) {
        val codes = if (codesLength == codesAndRanges.size) codesAndRanges else codesAndRanges.copyOf(codesLength)
        val rangesStart = codesLength
        val rangesLimit = codesAndRanges.size
        val rangesLength = rangesLimit - rangesStart
        if (table != null && (if (rangesLength == 0) !reorderTableHasSplitBytes(table) else rangesLength >= 2 &&
                (codesAndRanges[rangesStart] and 0xffff) == 0 && (codesAndRanges[rangesLimit - 1] and 0xffff) != 0)
        ) {
            reorderTable = table
            reorderCodes = codes
            var firstSplit = rangesStart
            while (firstSplit < rangesLimit && (codesAndRanges[firstSplit] and 0xff0000) == 0) ++firstSplit
            if (firstSplit == rangesLimit) {
                minHighNoReorder = 0
                reorderRanges = null
            } else {
                minHighNoReorder = codesAndRanges[rangesLimit - 1].toLong() and 0xffff0000L
                setReorderRanges(codesAndRanges, firstSplit, rangesLimit - firstSplit)
            }
            return
        }
        setReordering(data, codes)
    }

    fun setReordering(data: CollationData, codes: IntArray) {
        if (codes.isEmpty() || (codes.size == 1 && codes[0] == ReorderCodes.NONE)) {
            resetReordering()
            return
        }
        val rangesList = ArrayList<Int>()
        data.makeReorderRanges(codes, rangesList)
        var rangesLength = rangesList.size
        if (rangesLength == 0) {
            resetReordering()
            return
        }
        val ranges = rangesList.toIntArray()
        minHighNoReorder = ranges[rangesLength - 1].toLong() and 0xffff0000L
        val table = ByteArray(256)
        var b = 0
        var firstSplit = -1
        for (i in 0 until rangesLength) {
            val pair = ranges[i]
            val limit1 = pair ushr 24
            while (b < limit1) {
                table[b] = (b + pair).toByte()
                ++b
            }
            if ((pair and 0xff0000) != 0) {
                table[limit1] = 0
                b = limit1 + 1
                if (firstSplit < 0) firstSplit = i
            }
        }
        while (b <= 0xff) {
            table[b] = b.toByte()
            ++b
        }
        val rangesStart: Int
        if (firstSplit < 0) {
            rangesStart = 0
            rangesLength = 0
        } else {
            rangesStart = firstSplit
            rangesLength -= firstSplit
        }
        reorderTable = table
        reorderCodes = codes
        setReorderRanges(ranges, rangesStart, rangesLength)
    }

    private fun setReorderRanges(ranges: IntArray, rangesStart: Int, rangesLength: Int) {
        reorderRanges = if (rangesLength == 0) null else LongArray(rangesLength) { ranges[rangesStart + it].toLong() and 0xffffffffL }
    }

    fun hasReordering(): Boolean = reorderTable != null

    private fun reorderTableHasSplitBytes(table: ByteArray): Boolean = (1 until 256).any { table[it].toInt() == 0 }

    fun reorder(p: Long): Long {
        val b = reorderTable!![p.toInt() ushr 24]
        return if (b.toInt() != 0 || p <= Collation.NO_CE_PRIMARY) {
            ((b.toLong() and 0xffL) shl 24) or (p and 0xffffff)
        } else {
            reorderEx(p)
        }
    }

    private fun reorderEx(p: Long): Long {
        if (p >= minHighNoReorder) return p
        val q = p or 0xffff
        var i = 0
        val ranges = reorderRanges!!
        while (q >= ranges[i]) ++i
        return p + (ranges[i].toInt().toShort().toLong() shl 24)
    }

    fun setStrength(value: Int) {
        val noStrength = options and STRENGTH_MASK.inv()
        require(value in Collator.PRIMARY..Collator.QUATERNARY || value == Collator.IDENTICAL) { "illegal strength value $value" }
        options = noStrength or (value shl STRENGTH_SHIFT)
    }

    fun getStrength(): Int = getStrength(options)

    fun setFlag(bit: Int, value: Boolean) {
        options = if (value) options or bit else options and bit.inv()
    }

    fun getFlag(bit: Int): Boolean = (options and bit) != 0

    fun setCaseFirst(value: Int) {
        options = (options and CASE_FIRST_AND_UPPER_MASK.inv()) or value
    }

    fun getCaseFirst(): Int = options and CASE_FIRST_AND_UPPER_MASK

    fun setAlternateHandlingShifted(value: Boolean) {
        val noAlternate = options and ALTERNATE_MASK.inv()
        options = if (value) noAlternate or SHIFTED else noAlternate
    }

    fun getAlternateHandling(): Boolean = (options and ALTERNATE_MASK) != 0

    fun setMaxVariable(value: Int, defaultOptions: Int) {
        val noMax = options and MAX_VARIABLE_MASK.inv()
        options = when (value) {
            MAX_VAR_SPACE, MAX_VAR_PUNCT, MAX_VAR_SYMBOL, MAX_VAR_CURRENCY -> noMax or (value shl MAX_VARIABLE_SHIFT)
            -1 -> noMax or (defaultOptions and MAX_VARIABLE_MASK)
            else -> throw IllegalArgumentException("illegal maxVariable value $value")
        }
    }

    fun getMaxVariable(): Int = (options and MAX_VARIABLE_MASK) shr MAX_VARIABLE_SHIFT

    fun dontCheckFCD(): Boolean = (options and CHECK_FCD) == 0

    fun isNumeric(): Boolean = (options and NUMERIC) != 0

    companion object {
        const val CHECK_FCD = 1
        const val NUMERIC = 2
        const val SHIFTED = 4
        const val ALTERNATE_MASK = 0xc
        const val MAX_VARIABLE_SHIFT = 4
        const val MAX_VARIABLE_MASK = 0x70
        const val UPPER_FIRST = 0x100
        const val CASE_FIRST = 0x200
        const val CASE_FIRST_AND_UPPER_MASK = CASE_FIRST or UPPER_FIRST
        const val CASE_LEVEL = 0x400
        const val BACKWARD_SECONDARY = 0x800
        const val STRENGTH_SHIFT = 12
        const val STRENGTH_MASK = 0xf000
        const val MAX_VAR_SPACE = 0
        const val MAX_VAR_PUNCT = 1
        const val MAX_VAR_SYMBOL = 2
        const val MAX_VAR_CURRENCY = 3

        fun getStrength(options: Int): Int = options shr STRENGTH_SHIFT

        fun isTertiaryWithCaseBits(options: Int): Boolean = (options and (CASE_LEVEL or CASE_FIRST)) == CASE_FIRST

        fun getTertiaryMask(options: Int): Int =
            if (isTertiaryWithCaseBits(options)) Collation.CASE_AND_TERTIARY_MASK else Collation.ONLY_TERTIARY_MASK
    }
}
