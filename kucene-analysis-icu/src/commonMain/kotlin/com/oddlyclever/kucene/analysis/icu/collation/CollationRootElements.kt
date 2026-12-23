package com.oddlyclever.kucene.analysis.icu.collation

/**
 * The root collation's elements (primary, secondary and tertiary weights in order), for finding weights between root
 * weights when compiling tailoring rules. Ported from ICU4J 77.1's `CollationRootElements`.
 */
internal class CollationRootElements(private val elements: LongArray) {
    fun getTertiaryBoundary(): Int = (elements[IX_SEC_TER_BOUNDARIES].toInt() shl 8) and 0xff00

    fun getFirstTertiaryCE(): Long = elements[elements[IX_FIRST_TERTIARY_INDEX].toInt()] and SEC_TER_DELTA_FLAG.toLong().inv()

    fun getLastTertiaryCE(): Long = elements[elements[IX_FIRST_SECONDARY_INDEX].toInt() - 1] and SEC_TER_DELTA_FLAG.toLong().inv()

    fun getLastCommonSecondary(): Int = (elements[IX_SEC_TER_BOUNDARIES].toInt() shr 16) and 0xff00

    fun getSecondaryBoundary(): Int = (elements[IX_SEC_TER_BOUNDARIES].toInt() shr 8) and 0xff00

    fun getFirstSecondaryCE(): Long = elements[elements[IX_FIRST_SECONDARY_INDEX].toInt()] and SEC_TER_DELTA_FLAG.toLong().inv()

    fun getLastSecondaryCE(): Long = elements[elements[IX_FIRST_PRIMARY_INDEX].toInt() - 1] and SEC_TER_DELTA_FLAG.toLong().inv()

    fun getFirstPrimary(): Long = elements[elements[IX_FIRST_PRIMARY_INDEX].toInt()]

    fun getFirstPrimaryCE(): Long = Collation.makeCE(getFirstPrimary())

    fun lastCEWithPrimaryBefore(pIn: Long): Long {
        var p = pIn
        if (p == 0L) return 0
        var index = findP(p)
        var q = elements[index]
        val secTer: Long
        if (p == (q and 0xffffff00L)) {
            var st = elements[index - 1]
            if ((st and DELTA) == 0L) {
                p = st and 0xffffff00L
                st = Collation.COMMON_SEC_AND_TER_CE.toLong()
            } else {
                index -= 2
                while (true) {
                    p = elements[index]
                    if ((p and DELTA) == 0L) {
                        p = p and 0xffffff00L
                        break
                    }
                    --index
                }
            }
            secTer = st
        } else {
            p = q and 0xffffff00L
            var st = Collation.COMMON_SEC_AND_TER_CE.toLong()
            while (true) {
                q = elements[++index]
                if ((q and DELTA) == 0L) break
                st = q
            }
            secTer = st
        }
        return (p shl 32) or (secTer and DELTA.inv())
    }

    fun firstCEWithPrimaryAtLeast(pIn: Long): Long {
        var p = pIn
        if (p == 0L) return 0
        var index = findP(p)
        if (p != (elements[index] and 0xffffff00L)) {
            while (true) {
                p = elements[++index]
                if ((p and DELTA) == 0L) break
            }
        }
        return (p shl 32) or Collation.COMMON_SEC_AND_TER_CE.toLong()
    }

    fun getPrimaryBefore(pIn: Long, isCompressible: Boolean): Long {
        var p = pIn
        var index = findPrimary(p)
        val step: Int
        val q = elements[index]
        if (p == (q and 0xffffff00L)) {
            step = q.toInt() and PRIMARY_STEP_MASK
            if (step == 0) {
                do {
                    p = elements[--index]
                } while ((p and DELTA) != 0L)
                return p and 0xffffff00L
            }
        } else {
            step = elements[index + 1].toInt() and PRIMARY_STEP_MASK
        }
        return if ((p and 0xffff) == 0L) {
            Collation.decTwoBytePrimaryByOneStep(p, isCompressible, step)
        } else {
            Collation.decThreeBytePrimaryByOneStep(p, isCompressible, step)
        }
    }

    fun getSecondaryBefore(p: Long, s: Int): Int {
        var index: Int
        var previousSec: Int
        var sec: Int
        if (p == 0L) {
            index = elements[IX_FIRST_SECONDARY_INDEX].toInt()
            previousSec = 0
            sec = (elements[index] shr 16).toInt()
        } else {
            index = findPrimary(p) + 1
            previousSec = Collation.BEFORE_WEIGHT16
            sec = getFirstSecTerForPrimary(index).toInt() ushr 16
        }
        while (s > sec) {
            previousSec = sec
            sec = (elements[index++] shr 16).toInt()
        }
        return previousSec
    }

    fun getTertiaryBefore(p: Long, s: Int, t: Int): Int {
        var index: Int
        var previousTer: Int
        var secTer: Long
        if (p == 0L) {
            if (s == 0) {
                index = elements[IX_FIRST_TERTIARY_INDEX].toInt()
                previousTer = 0
            } else {
                index = elements[IX_FIRST_SECONDARY_INDEX].toInt()
                previousTer = Collation.BEFORE_WEIGHT16
            }
            secTer = elements[index] and DELTA.inv()
        } else {
            index = findPrimary(p) + 1
            previousTer = Collation.BEFORE_WEIGHT16
            secTer = getFirstSecTerForPrimary(index)
        }
        val st = (s.toLong() shl 16) or t.toLong()
        while (st > secTer) {
            if ((secTer shr 16).toInt() == s) previousTer = secTer.toInt()
            secTer = elements[index++] and DELTA.inv()
        }
        return previousTer and 0xffff
    }

    fun findPrimary(p: Long): Int = findP(p)

    fun getPrimaryAfter(p: Long, indexIn: Int, isCompressible: Boolean): Long {
        var index = indexIn
        var q = elements[++index]
        val step = q.toInt() and PRIMARY_STEP_MASK
        if ((q and DELTA) == 0L && step != 0) {
            return if ((p and 0xffff) == 0L) {
                Collation.incTwoBytePrimaryByOffset(p, isCompressible, step)
            } else {
                Collation.incThreeBytePrimaryByOffset(p, isCompressible, step)
            }
        }
        while ((q and DELTA) != 0L) q = elements[++index]
        return q
    }

    fun getSecondaryAfter(indexIn: Int, s: Int): Int {
        var index = indexIn
        var secTer: Long
        val secLimit: Int
        if (index == 0) {
            index = elements[IX_FIRST_SECONDARY_INDEX].toInt()
            secTer = elements[index]
            secLimit = 0x10000
        } else {
            secTer = getFirstSecTerForPrimary(index + 1)
            secLimit = getSecondaryBoundary()
        }
        while (true) {
            val sec = (secTer shr 16).toInt()
            if (sec > s) return sec
            secTer = elements[++index]
            if ((secTer and DELTA) == 0L) return secLimit
        }
    }

    fun getTertiaryAfter(indexIn: Int, s: Int, t: Int): Int {
        var index = indexIn
        var secTer: Long
        val terLimit: Int
        if (index == 0) {
            if (s == 0) {
                index = elements[IX_FIRST_TERTIARY_INDEX].toInt()
                terLimit = 0x4000
            } else {
                index = elements[IX_FIRST_SECONDARY_INDEX].toInt()
                terLimit = getTertiaryBoundary()
            }
            secTer = elements[index] and DELTA.inv()
        } else {
            secTer = getFirstSecTerForPrimary(index + 1)
            terLimit = getTertiaryBoundary()
        }
        val st = ((s.toLong() and 0xffffffffL) shl 16) or t.toLong()
        while (true) {
            if (secTer > st) return secTer.toInt() and 0xffff
            secTer = elements[++index]
            if ((secTer and DELTA) == 0L || (secTer shr 16) > s) return terLimit
            secTer = secTer and DELTA.inv()
        }
    }

    private fun getFirstSecTerForPrimary(index: Int): Long {
        var secTer = elements[index]
        if ((secTer and DELTA) == 0L) return Collation.COMMON_SEC_AND_TER_CE.toLong()
        secTer = secTer and DELTA.inv()
        if (secTer > Collation.COMMON_SEC_AND_TER_CE) return Collation.COMMON_SEC_AND_TER_CE.toLong()
        return secTer
    }

    private fun findP(p: Long): Int {
        var start = elements[IX_FIRST_PRIMARY_INDEX].toInt()
        var limit = elements.size - 1
        while (start + 1 < limit) {
            var i = ((start.toLong() + limit.toLong()) / 2).toInt()
            var q = elements[i]
            if ((q and DELTA) != 0L) {
                var j = i + 1
                while (true) {
                    if (j == limit) break
                    q = elements[j]
                    if ((q and DELTA) == 0L) {
                        i = j
                        break
                    }
                    ++j
                }
                if ((q and DELTA) != 0L) {
                    j = i - 1
                    while (true) {
                        if (j == start) break
                        q = elements[j]
                        if ((q and DELTA) == 0L) {
                            i = j
                            break
                        }
                        --j
                    }
                    if ((q and DELTA) != 0L) break
                }
            }
            if (p < (q and 0xffffff00L)) limit = i else start = i
        }
        return start
    }

    companion object {
        const val PRIMARY_SENTINEL = 0xffffff00L
        const val SEC_TER_DELTA_FLAG = 0x80
        private const val DELTA = 0x80L
        const val PRIMARY_STEP_MASK = 0x7f
        const val IX_FIRST_TERTIARY_INDEX = 0
        const val IX_FIRST_SECONDARY_INDEX = 1
        const val IX_FIRST_PRIMARY_INDEX = 2
        const val IX_COMMON_SEC_AND_TER_CE = 3
        const val IX_SEC_TER_BOUNDARIES = 4
        const val IX_COUNT = 5
    }
}
