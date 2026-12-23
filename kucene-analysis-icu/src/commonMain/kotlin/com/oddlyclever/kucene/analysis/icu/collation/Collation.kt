package com.oddlyclever.kucene.analysis.icu.collation

/** Constants and CE32 helpers of ICU's collation implementation, ported from ICU4J 77.1's `com.ibm.icu.impl.coll.Collation`. */
internal object Collation {
    const val SENTINEL_CP = -1
    const val TERMINATOR_BYTE = 0
    const val LEVEL_SEPARATOR_BYTE = 1
    const val BEFORE_WEIGHT16 = 0x100
    const val MERGE_SEPARATOR_BYTE = 2
    const val MERGE_SEPARATOR_PRIMARY = 0x02000000L
    const val MERGE_SEPARATOR_CE32 = 0x02000505
    const val PRIMARY_COMPRESSION_LOW_BYTE = 3
    const val PRIMARY_COMPRESSION_HIGH_BYTE = 0xff
    const val COMMON_BYTE = 5
    const val COMMON_WEIGHT16 = 0x0500
    const val COMMON_SECONDARY_CE = 0x05000000
    const val COMMON_TERTIARY_CE = 0x0500
    const val COMMON_SEC_AND_TER_CE = 0x05000500
    const val SECONDARY_MASK = 0xffff0000.toInt()
    const val CASE_MASK = 0xc000
    const val SECONDARY_AND_CASE_MASK = SECONDARY_MASK or CASE_MASK
    const val ONLY_TERTIARY_MASK = 0x3f3f
    const val ONLY_SEC_TER_MASK = SECONDARY_MASK or ONLY_TERTIARY_MASK
    const val CASE_AND_TERTIARY_MASK = CASE_MASK or ONLY_TERTIARY_MASK
    const val QUATERNARY_MASK = 0xc0
    const val CASE_AND_QUATERNARY_MASK = CASE_MASK or QUATERNARY_MASK
    const val UNASSIGNED_IMPLICIT_BYTE = 0xfe
    const val FIRST_UNASSIGNED_PRIMARY = 0xfe040200L
    const val TRAIL_WEIGHT_BYTE = 0xff
    const val FIRST_TRAILING_PRIMARY = 0xff020200L
    const val MAX_PRIMARY = 0xffff0000L
    const val MAX_REGULAR_CE32 = 0xffff0505.toInt()
    const val FFFD_PRIMARY = MAX_PRIMARY - 0x20000
    const val FFFD_CE32 = MAX_REGULAR_CE32 - 0x20000
    const val SPECIAL_CE32_LOW_BYTE = 0xc0
    const val FALLBACK_CE32 = SPECIAL_CE32_LOW_BYTE
    const val LONG_PRIMARY_CE32_LOW_BYTE = 0xc1
    const val UNASSIGNED_CE32 = -1
    const val NO_CE32 = 1
    const val NO_CE_PRIMARY = 1L
    const val NO_CE_WEIGHT16 = 0x0100
    const val NO_CE = 0x101000100L
    const val NO_LEVEL = 0
    const val PRIMARY_LEVEL = 1
    const val SECONDARY_LEVEL = 2
    const val CASE_LEVEL = 3
    const val TERTIARY_LEVEL = 4
    const val QUATERNARY_LEVEL = 5
    const val IDENTICAL_LEVEL = 6
    const val ZERO_LEVEL = 7
    const val NO_LEVEL_FLAG = 1
    const val PRIMARY_LEVEL_FLAG = 2
    const val SECONDARY_LEVEL_FLAG = 4
    const val CASE_LEVEL_FLAG = 8
    const val TERTIARY_LEVEL_FLAG = 0x10
    const val QUATERNARY_LEVEL_FLAG = 0x20
    const val IDENTICAL_LEVEL_FLAG = 0x40
    const val ZERO_LEVEL_FLAG = 0x80
    const val FALLBACK_TAG = 0
    const val LONG_PRIMARY_TAG = 1
    const val LONG_SECONDARY_TAG = 2
    const val RESERVED_TAG_3 = 3
    const val LATIN_EXPANSION_TAG = 4
    const val EXPANSION32_TAG = 5
    const val EXPANSION_TAG = 6
    const val BUILDER_DATA_TAG = 7
    const val PREFIX_TAG = 8
    const val CONTRACTION_TAG = 9
    const val DIGIT_TAG = 10
    const val U0000_TAG = 11
    const val HANGUL_TAG = 12
    const val LEAD_SURROGATE_TAG = 13
    const val OFFSET_TAG = 14
    const val IMPLICIT_TAG = 15
    const val MAX_EXPANSION_LENGTH = 31
    const val MAX_INDEX = 0x7ffff
    const val CONTRACT_SINGLE_CP_NO_MATCH = 0x100
    const val CONTRACT_NEXT_CCC = 0x200
    const val CONTRACT_TRAILING_CCC = 0x400
    const val HANGUL_NO_SPECIAL_JAMO = 0x100
    const val LEAD_ALL_UNASSIGNED = 0
    const val LEAD_ALL_FALLBACK = 0x100
    const val LEAD_MIXED = 0x200
    const val LEAD_TYPE_MASK = 0x300

    fun isAssignedCE32(ce32: Int): Boolean = ce32 != FALLBACK_CE32 && ce32 != UNASSIGNED_CE32

    fun makeLongPrimaryCE32(p: Long): Int = (p or LONG_PRIMARY_CE32_LOW_BYTE.toLong()).toInt()

    fun primaryFromLongPrimaryCE32(ce32: Int): Long = ce32.toLong() and 0xffffff00L

    fun ceFromLongPrimaryCE32(ce32: Int): Long = ((ce32 and 0xffffff00.toInt()).toLong() shl 32) or COMMON_SEC_AND_TER_CE.toLong()

    fun makeLongSecondaryCE32(lower32: Int): Int = lower32 or SPECIAL_CE32_LOW_BYTE or LONG_SECONDARY_TAG

    fun ceFromLongSecondaryCE32(ce32: Int): Long = ce32.toLong() and 0xffffff00L

    fun makeCE32FromTagIndexAndLength(tag: Int, index: Int, length: Int): Int = (index shl 13) or (length shl 8) or SPECIAL_CE32_LOW_BYTE or tag

    fun makeCE32FromTagAndIndex(tag: Int, index: Int): Int = (index shl 13) or SPECIAL_CE32_LOW_BYTE or tag

    fun isSpecialCE32(ce32: Int): Boolean = (ce32 and 0xff) >= SPECIAL_CE32_LOW_BYTE

    fun tagFromCE32(ce32: Int): Int = ce32 and 0xf

    fun hasCE32Tag(ce32: Int, tag: Int): Boolean = isSpecialCE32(ce32) && tagFromCE32(ce32) == tag

    fun isLongPrimaryCE32(ce32: Int): Boolean = hasCE32Tag(ce32, LONG_PRIMARY_TAG)

    fun isSimpleOrLongCE32(ce32: Int): Boolean =
        !isSpecialCE32(ce32) || tagFromCE32(ce32) == LONG_PRIMARY_TAG || tagFromCE32(ce32) == LONG_SECONDARY_TAG

    fun isSelfContainedCE32(ce32: Int): Boolean =
        !isSpecialCE32(ce32) || tagFromCE32(ce32) == LONG_PRIMARY_TAG || tagFromCE32(ce32) == LONG_SECONDARY_TAG ||
            tagFromCE32(ce32) == LATIN_EXPANSION_TAG

    fun isPrefixCE32(ce32: Int): Boolean = hasCE32Tag(ce32, PREFIX_TAG)

    fun isContractionCE32(ce32: Int): Boolean = hasCE32Tag(ce32, CONTRACTION_TAG)

    fun ce32HasContext(ce32: Int): Boolean =
        isSpecialCE32(ce32) && (tagFromCE32(ce32) == PREFIX_TAG || tagFromCE32(ce32) == CONTRACTION_TAG)

    fun latinCE0FromCE32(ce32: Int): Long =
        ((ce32 and 0xff000000.toInt()).toLong() shl 32) or COMMON_SECONDARY_CE.toLong() or ((ce32 and 0xff0000) shr 8).toLong()

    fun latinCE1FromCE32(ce32: Int): Long = ((ce32.toLong() and 0xff00L) shl 16) or COMMON_TERTIARY_CE.toLong()

    fun indexFromCE32(ce32: Int): Int = ce32 ushr 13

    fun lengthFromCE32(ce32: Int): Int = (ce32 shr 8) and 31

    fun digitFromCE32(ce32: Int): Int = (ce32 shr 8) and 0xf

    fun ceFromSimpleCE32(ce32: Int): Long =
        ((ce32 and 0xffff0000.toInt()).toLong() shl 32) or ((ce32 and 0xff00).toLong() shl 16) or ((ce32 and 0xff) shl 8).toLong()

    fun ceFromCE32(ce32In: Int): Long {
        val tertiary = ce32In and 0xff
        if (tertiary < SPECIAL_CE32_LOW_BYTE) {
            return ((ce32In and 0xffff0000.toInt()).toLong() shl 32) or ((ce32In and 0xff00).toLong() shl 16) or (tertiary shl 8).toLong()
        }
        val ce32 = ce32In - tertiary
        return if ((tertiary and 0xf) == LONG_PRIMARY_TAG) {
            (ce32.toLong() shl 32) or COMMON_SEC_AND_TER_CE.toLong()
        } else {
            ce32.toLong() and 0xffffffffL
        }
    }

    fun makeCE(p: Long): Long = (p shl 32) or COMMON_SEC_AND_TER_CE.toLong()

    fun makeCE(p: Long, s: Int, t: Int, q: Int): Long = (p shl 32) or (s.toLong() shl 16) or t.toLong() or (q shl 6).toLong()

    fun incTwoBytePrimaryByOffset(basePrimary: Long, isCompressible: Boolean, offsetIn: Int): Long {
        var offset = offsetIn
        val primary: Long
        if (isCompressible) {
            offset += ((basePrimary shr 16).toInt() and 0xff) - 4
            primary = (((offset % 251) + 4) shl 16).toLong()
            offset /= 251
        } else {
            offset += ((basePrimary shr 16).toInt() and 0xff) - 2
            primary = (((offset % 254) + 2) shl 16).toLong()
            offset /= 254
        }
        return primary or ((basePrimary and 0xff000000L) + (offset.toLong() shl 24))
    }

    fun incThreeBytePrimaryByOffset(basePrimary: Long, isCompressible: Boolean, offsetIn: Int): Long {
        var offset = offsetIn
        offset += ((basePrimary shr 8).toInt() and 0xff) - 2
        var primary = (((offset % 254) + 2) shl 8).toLong()
        offset /= 254
        if (isCompressible) {
            offset += ((basePrimary shr 16).toInt() and 0xff) - 4
            primary = primary or (((offset % 251) + 4) shl 16).toLong()
            offset /= 251
        } else {
            offset += ((basePrimary shr 16).toInt() and 0xff) - 2
            primary = primary or (((offset % 254) + 2) shl 16).toLong()
            offset /= 254
        }
        return primary or ((basePrimary and 0xff000000L) + (offset.toLong() shl 24))
    }

    fun decTwoBytePrimaryByOneStep(basePrimaryIn: Long, isCompressible: Boolean, step: Int): Long {
        var basePrimary = basePrimaryIn
        var byte2 = ((basePrimary shr 16).toInt() and 0xff) - step
        if (isCompressible) {
            if (byte2 < 4) {
                byte2 += 251
                basePrimary -= 0x1000000
            }
        } else if (byte2 < 2) {
            byte2 += 254
            basePrimary -= 0x1000000
        }
        return (basePrimary and 0xff000000L) or (byte2.toLong() shl 16)
    }

    fun decThreeBytePrimaryByOneStep(basePrimaryIn: Long, isCompressible: Boolean, step: Int): Long {
        var basePrimary = basePrimaryIn
        var byte3 = ((basePrimary shr 8).toInt() and 0xff) - step
        if (byte3 >= 2) return (basePrimary and 0xffff0000L) or (byte3.toLong() shl 8)
        byte3 += 254
        var byte2 = ((basePrimary shr 16).toInt() and 0xff) - 1
        if (isCompressible) {
            if (byte2 < 4) {
                byte2 = 0xfe
                basePrimary -= 0x1000000
            }
        } else if (byte2 < 2) {
            byte2 = 0xff
            basePrimary -= 0x1000000
        }
        return (basePrimary and 0xff000000L) or (byte2.toLong() shl 16) or (byte3.toLong() shl 8)
    }

    fun getThreeBytePrimaryForOffsetData(c: Int, dataCE: Long): Long {
        val p = dataCE ushr 32
        val lower32 = dataCE.toInt()
        val offset = (c - (lower32 shr 8)) * (lower32 and 0x7f)
        val isCompressible = (lower32 and 0x80) != 0
        return incThreeBytePrimaryByOffset(p, isCompressible, offset)
    }

    fun unassignedPrimaryFromCodePoint(cIn: Int): Long {
        var c = cIn + 1
        var primary = (2 + (c % 18) * 14).toLong()
        c /= 18
        primary = primary or ((2 + (c % 254)) shl 8).toLong()
        c /= 254
        primary = primary or ((4 + (c % 251)) shl 16).toLong()
        return primary or (UNASSIGNED_IMPLICIT_BYTE.toLong() shl 24)
    }

    fun unassignedCEFromCodePoint(c: Int): Long = makeCE(unassignedPrimaryFromCodePoint(c))
}
