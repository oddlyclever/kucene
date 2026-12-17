package com.oddlyclever.kucene.analysis.icu.collation

/** Allocates collation weights between two limits, ported from ICU4J 77.1's `CollationWeights`. */
internal class CollationWeights {
    private class WeightRange {
        var start = 0L
        var end = 0L
        var length = 0
        var count = 0
    }

    private var middleLength = 0
    private val minBytes = IntArray(5)
    private val maxBytes = IntArray(5)
    private val ranges = arrayOfNulls<WeightRange>(7)
    private var rangeIndex = 0
    private var rangeCount = 0

    fun initForPrimary(compressible: Boolean) {
        middleLength = 1
        minBytes[1] = Collation.MERGE_SEPARATOR_BYTE + 1
        maxBytes[1] = Collation.TRAIL_WEIGHT_BYTE
        if (compressible) {
            minBytes[2] = Collation.PRIMARY_COMPRESSION_LOW_BYTE + 1
            maxBytes[2] = Collation.PRIMARY_COMPRESSION_HIGH_BYTE - 1
        } else {
            minBytes[2] = 2
            maxBytes[2] = 0xff
        }
        minBytes[3] = 2
        maxBytes[3] = 0xff
        minBytes[4] = 2
        maxBytes[4] = 0xff
    }

    fun initForSecondary() {
        middleLength = 3
        minBytes[1] = 0
        maxBytes[1] = 0
        minBytes[2] = 0
        maxBytes[2] = 0
        minBytes[3] = Collation.LEVEL_SEPARATOR_BYTE + 1
        maxBytes[3] = 0xff
        minBytes[4] = 2
        maxBytes[4] = 0xff
    }

    fun initForTertiary() {
        middleLength = 3
        minBytes[1] = 0
        maxBytes[1] = 0
        minBytes[2] = 0
        maxBytes[2] = 0
        minBytes[3] = Collation.LEVEL_SEPARATOR_BYTE + 1
        maxBytes[3] = 0x3f
        minBytes[4] = 2
        maxBytes[4] = 0x3f
    }

    fun allocWeights(lowerLimit: Long, upperLimit: Long, n: Int): Boolean {
        if (!getWeightRanges(lowerLimit, upperLimit)) return false
        while (true) {
            val minLength = ranges[0]!!.length
            if (allocWeightsInShortRanges(n, minLength)) break
            if (minLength == 4) return false
            if (allocWeightsInMinLengthRanges(n, minLength)) break
            var i = 0
            while (i < rangeCount && ranges[i]!!.length == minLength) {
                lengthenRange(ranges[i]!!)
                ++i
            }
        }
        rangeIndex = 0
        if (rangeCount < ranges.size) ranges[rangeCount] = null
        return true
    }

    fun nextWeight(): Long {
        if (rangeIndex >= rangeCount) return 0xffffffffL
        val range = ranges[rangeIndex]!!
        val weight = range.start
        if (--range.count == 0) {
            ++rangeIndex
        } else {
            range.start = incWeight(weight, range.length)
        }
        return weight
    }

    private fun countBytes(idx: Int): Int = maxBytes[idx] - minBytes[idx] + 1

    private fun incWeight(weightIn: Long, lengthIn: Int): Long {
        var weight = weightIn
        var length = lengthIn
        while (true) {
            val b = getWeightByte(weight, length)
            if (b < maxBytes[length]) return setWeightByte(weight, length, b + 1)
            weight = setWeightByte(weight, length, minBytes[length])
            --length
        }
    }

    private fun incWeightByOffset(weightIn: Long, lengthIn: Int, offsetIn: Int): Long {
        var weight = weightIn
        var length = lengthIn
        var offset = offsetIn
        while (true) {
            offset += getWeightByte(weight, length)
            if (offset <= maxBytes[length]) return setWeightByte(weight, length, offset)
            offset -= minBytes[length]
            weight = setWeightByte(weight, length, minBytes[length] + offset % countBytes(length))
            offset /= countBytes(length)
            --length
        }
    }

    private fun lengthenRange(range: WeightRange) {
        val length = range.length + 1
        range.start = setWeightTrail(range.start, length, minBytes[length])
        range.end = setWeightTrail(range.end, length, maxBytes[length])
        range.count *= countBytes(length)
        range.length = length
    }

    private fun getWeightRanges(lowerLimit: Long, upperLimit: Long): Boolean {
        val lowerLength = lengthOfWeight(lowerLimit)
        val upperLength = lengthOfWeight(upperLimit)
        if (lowerLimit >= upperLimit) return false
        if (lowerLength < upperLength && lowerLimit == truncateWeight(upperLimit, lowerLength)) return false
        val lower = arrayOfNulls<WeightRange>(5)
        val middle = WeightRange()
        val upper = arrayOfNulls<WeightRange>(5)
        var weight = lowerLimit
        for (length in lowerLength downTo middleLength + 1) {
            val trail = getWeightTrail(weight, length)
            if (trail < maxBytes[length]) {
                lower[length] = WeightRange().also {
                    it.start = incWeightTrail(weight, length)
                    it.end = setWeightTrail(weight, length, maxBytes[length])
                    it.length = length
                    it.count = maxBytes[length] - trail
                }
            }
            weight = truncateWeight(weight, length - 1)
        }
        middle.start = if (weight < 0xff000000L) incWeightTrail(weight, middleLength) else 0xffffffffL
        weight = upperLimit
        for (length in upperLength downTo middleLength + 1) {
            val trail = getWeightTrail(weight, length)
            if (trail > minBytes[length]) {
                upper[length] = WeightRange().also {
                    it.start = setWeightTrail(weight, length, minBytes[length])
                    it.end = decWeightTrail(weight, length)
                    it.length = length
                    it.count = trail - minBytes[length]
                }
            }
            weight = truncateWeight(weight, length - 1)
        }
        middle.end = decWeightTrail(weight, middleLength)
        middle.length = middleLength
        if (middle.end >= middle.start) {
            middle.count = ((middle.end - middle.start) shr (8 * (4 - middleLength))).toInt() + 1
        } else {
            var length = 4
            while (length > middleLength) {
                val lo = lower[length]
                val up = upper[length]
                if (lo != null && up != null && lo.count > 0 && up.count > 0) {
                    val lowerEnd = lo.end
                    val upperStart = up.start
                    var merged = false
                    if (lowerEnd > upperStart) {
                        lo.end = up.end
                        lo.count = getWeightTrail(lo.end, length) - getWeightTrail(lo.start, length) + 1
                        merged = true
                    } else if (lowerEnd != upperStart && incWeight(lowerEnd, length) == upperStart) {
                        lo.end = up.end
                        lo.count += up.count
                        merged = true
                    }
                    if (merged) {
                        up.count = 0
                        while (--length > middleLength) {
                            lower[length] = null
                            upper[length] = null
                        }
                        break
                    }
                }
                --length
            }
        }
        rangeCount = 0
        if (middle.count > 0) {
            ranges[0] = middle
            rangeCount = 1
        }
        for (length in middleLength + 1..4) {
            val up = upper[length]
            if (up != null && up.count > 0) ranges[rangeCount++] = up
            val lo = lower[length]
            if (lo != null && lo.count > 0) ranges[rangeCount++] = lo
        }
        return rangeCount > 0
    }

    private fun allocWeightsInShortRanges(nIn: Int, minLength: Int): Boolean {
        var n = nIn
        var i = 0
        while (i < rangeCount && ranges[i]!!.length <= minLength + 1) {
            val r = ranges[i]!!
            if (n <= r.count) {
                if (r.length > minLength) r.count = n
                rangeCount = i + 1
                if (rangeCount > 1) {
                    val sorted = (0 until rangeCount).map { ranges[it]!! }.sortedBy { it.start }
                    for (k in sorted.indices) ranges[k] = sorted[k]
                }
                return true
            }
            n -= r.count
            ++i
        }
        return false
    }

    private fun allocWeightsInMinLengthRanges(n: Int, minLength: Int): Boolean {
        var count = 0
        var minLengthRangeCount = 0
        while (minLengthRangeCount < rangeCount && ranges[minLengthRangeCount]!!.length == minLength) {
            count += ranges[minLengthRangeCount]!!.count
            ++minLengthRangeCount
        }
        val nextCountBytes = countBytes(minLength + 1)
        if (n > count * nextCountBytes) return false
        var start = ranges[0]!!.start
        var end = ranges[0]!!.end
        for (i in 1 until minLengthRangeCount) {
            if (ranges[i]!!.start < start) start = ranges[i]!!.start
            if (ranges[i]!!.end > end) end = ranges[i]!!.end
        }
        var count2 = (n - count) / (nextCountBytes - 1)
        var count1 = count - count2
        if (count2 == 0 || (count1 + count2 * nextCountBytes) < n) {
            ++count2
            --count1
        }
        val r0 = ranges[0]!!
        r0.start = start
        if (count1 == 0) {
            r0.end = end
            r0.count = count
            lengthenRange(r0)
            rangeCount = 1
        } else {
            r0.end = incWeightByOffset(start, minLength, count1 - 1)
            r0.count = count1
            val r1 = ranges[1] ?: WeightRange().also { ranges[1] = it }
            r1.start = incWeight(r0.end, minLength)
            r1.end = end
            r1.length = minLength
            r1.count = count2
            lengthenRange(r1)
            rangeCount = 2
        }
        return true
    }

    companion object {
        fun lengthOfWeight(weight: Long): Int = when {
            (weight and 0xffffff) == 0L -> 1
            (weight and 0xffff) == 0L -> 2
            (weight and 0xff) == 0L -> 3
            else -> 4
        }

        private fun getWeightTrail(weight: Long, length: Int): Int = (weight shr (8 * (4 - length))).toInt() and 0xff

        private fun setWeightTrail(weight: Long, lengthIn: Int, trail: Int): Long {
            val length = 8 * (4 - lengthIn)
            return (weight and (0xffffff00L shl length)) or (trail.toLong() shl length)
        }

        private fun getWeightByte(weight: Long, idx: Int): Int = getWeightTrail(weight, idx)

        private fun setWeightByte(weight: Long, idxIn: Int, b: Int): Long {
            var idx = idxIn * 8
            var mask = if (idx < 32) 0xffffffffL shr idx else 0L
            idx = 32 - idx
            mask = mask or (0xffffff00L shl idx)
            return (weight and mask) or (b.toLong() shl idx)
        }

        private fun truncateWeight(weight: Long, length: Int): Long = weight and (0xffffffffL shl (8 * (4 - length)))

        private fun incWeightTrail(weight: Long, length: Int): Long = weight + (1L shl (8 * (4 - length)))

        private fun decWeightTrail(weight: Long, length: Int): Long = weight - (1L shl (8 * (4 - length)))
    }
}
