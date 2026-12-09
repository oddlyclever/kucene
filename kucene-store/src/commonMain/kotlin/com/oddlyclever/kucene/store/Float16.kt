package com.oddlyclever.kucene.store

/**
 * IEEE-754 binary16 (half-precision floating-point) conversion and validation utilities matching
 * Java's `Float.float16ToFloat` / `Float.floatToFloat16` and Apache Lucene's `VectorUtil`
 * float16 helpers.
 */
public object Float16 {
    /**
     * Converts an IEEE-754 binary16 value encoded in [float16] to a 32-bit IEEE-754 [Float],
     * matching `java.lang.Float.float16ToFloat`.
     */
    public fun float16ToFloat(float16: Short): Float {
        val bits = float16.toInt()
        val sign = (bits and 0x8000) shl 16
        val exp = bits and 0x7C00
        var sig = bits and 0x03FF
        return when {
            exp == 0x7C00 -> {
                if (sig == 0) {
                    Float.fromBits(sign or 0x7F80_0000)
                } else {
                    Float.fromBits(sign or 0x7FC0_0000 or (sig shl 13))
                }
            }
            exp == 0 -> {
                if (sig == 0) {
                    Float.fromBits(sign)
                } else {
                    var e = 113 // 127 - 14
                    while ((sig and 0x0400) == 0) {
                        sig = sig shl 1
                        e--
                    }
                    sig = sig and 0x03FF
                    Float.fromBits(sign or (e shl 23) or (sig shl 13))
                }
            }
            else -> {
                val biasedExp = (exp ushr 10) + 112
                Float.fromBits(sign or (biasedExp shl 23) or (sig shl 13))
            }
        }
    }

    /**
     * Converts a 32-bit IEEE-754 [value] to an IEEE-754 binary16 [Short] using round-to-nearest-even,
     * matching `java.lang.Float.floatToFloat16`.
     */
    public fun floatToFloat16(value: Float): Short {
        val bits = value.toRawBits()
        val sign = (bits ushr 16) and 0x8000
        val abs = bits and 0x7FFF_FFFF
        if (abs > 0x7F80_0000) {
            return (sign or 0x7E00 or ((bits ushr 13) and 0x03FF)).toShort()
        }
        if (abs >= 0x477F_F000) {
            return (sign or 0x7C00).toShort()
        }
        if (abs < 0x3300_0000) {
            return sign.toShort()
        }
        if (abs < 0x3880_0000) {
            val e = abs ushr 23
            val m = (abs and 0x007F_FFFF) or 0x0080_0000
            val shift = 126 - e
            val q = m ushr shift
            val rem = m and ((1 shl shift) - 1)
            val half = 1 shl (shift - 1)
            val rounded = if (rem > half || (rem == half && (q and 1) != 0)) q + 1 else q
            return (sign or rounded).toShort()
        }
        val biasedExp = (abs ushr 23) - 112
        val mantissa = abs and 0x007F_FFFF
        val sig = mantissa ushr 13
        val rem = mantissa and 0x1FFF
        val rounded = if (rem > 0x1000 || (rem == 0x1000 && (sig and 1) != 0)) {
            ((biasedExp shl 10) or sig) + 1
        } else {
            (biasedExp shl 10) or sig
        }
        return (sign or rounded).toShort()
    }

    /**
     * Verifies every component of [v] is a finite binary16 value, returning [v] for call chaining,
     * matching Lucene's `VectorUtil.checkFiniteFloat16`.
     */
    public fun checkFiniteFloat16(v: ShortArray): ShortArray {
        for (i in v.indices) {
            if ((v[i].toInt() and 0x7C00) == 0x7C00) {
                throw IllegalArgumentException(
                    "non-finite float16 value at vector[$i]=${float16ToFloat(v[i])}",
                )
            }
        }
        return v
    }

    /**
     * Returns `true` if every component of [v] is `+0` or `-0` in binary16, matching Lucene's
     * `VectorUtil.isZeroVectorFloat16`.
     */
    public fun isZeroVectorFloat16(v: ShortArray): Boolean {
        for (value in v) {
            if ((value.toInt() and 0x7FFF) != 0) {
                return false
            }
        }
        return true
    }

    /** Encodes each float in [values] into an IEEE-754 binary16 `ShortArray`. */
    public fun fromFloatArray(values: FloatArray): ShortArray =
        ShortArray(values.size) { floatToFloat16(values[it]) }

    /** Decodes an IEEE-754 binary16 `ShortArray` into a `FloatArray`. */
    public fun toFloatArray(values: ShortArray): FloatArray =
        FloatArray(values.size) { float16ToFloat(values[it]) }
}
