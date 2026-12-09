package com.oddlyclever.kucene.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Float16Test {

    @Test
    fun float16ConversionsMatchIeee754Binary16() {
        // Zeros
        assertEquals(0.0f.toRawBits(), Float16.float16ToFloat(0x0000.toShort()).toRawBits())
        assertEquals((-0.0f).toRawBits(), Float16.float16ToFloat(0x8000.toShort()).toRawBits())
        assertEquals(0x0000.toShort(), Float16.floatToFloat16(0.0f))
        assertEquals(0x8000.toShort(), Float16.floatToFloat16(-0.0f))

        // Standard normals
        assertEquals(1.0f, Float16.float16ToFloat(Float16.floatToFloat16(1.0f)))
        assertEquals(-2.5f, Float16.float16ToFloat(Float16.floatToFloat16(-2.5f)))
        assertEquals(65504.0f, Float16.float16ToFloat(0x7BFF.toShort()))
        assertEquals(-65504.0f, Float16.float16ToFloat(0xFBFF.toShort()))
        assertEquals(0x7BFF.toShort(), Float16.floatToFloat16(65504.0f))

        // Infinities and overflow tie-to-even (65520f overflows to +Inf)
        assertTrue(Float16.float16ToFloat(0x7C00.toShort()).let { it.isInfinite() && it > 0f })
        assertTrue(Float16.float16ToFloat(0xFC00.toShort()).let { it.isInfinite() && it < 0f })
        assertEquals(0x7C00.toShort(), Float16.floatToFloat16(65520.0f))
        assertEquals(0xFC00.toShort(), Float16.floatToFloat16(-65520.0f))
        assertEquals(0x7C00.toShort(), Float16.floatToFloat16(Float.POSITIVE_INFINITY))
        assertEquals(0xFC00.toShort(), Float16.floatToFloat16(Float.NEGATIVE_INFINITY))

        // Subnormals: smallest binary16 subnormal is 2^-24
        val smallestSubnormal = 1.0f / (1 shl 24)
        assertEquals(0x0001.toShort(), Float16.floatToFloat16(smallestSubnormal))
        assertEquals(smallestSubnormal, Float16.float16ToFloat(0x0001.toShort()))
        assertEquals(0x0000.toShort(), Float16.floatToFloat16(smallestSubnormal / 2.0f)) // exact tie to even -> 0
        assertEquals(0x0001.toShort(), Float16.floatToFloat16(smallestSubnormal * 0.6f))

        // NaN handling
        assertTrue(Float16.float16ToFloat(0x7E00.toShort()).isNaN())
        assertTrue(Float16.float16ToFloat(Float16.floatToFloat16(Float.NaN)).isNaN())
    }

    @Test
    fun checkFiniteZeroAndArrayHelpers() {
        val valid = Float16.fromFloatArray(floatArrayOf(0f, 1.5f, -3.25f))
        assertContentEquals(floatArrayOf(0f, 1.5f, -3.25f), Float16.toFloatArray(valid))
        assertContentEquals(valid, Float16.checkFiniteFloat16(valid))

        assertTrue(Float16.isZeroVectorFloat16(shortArrayOf(0, 0x8000.toShort())))
        assertFalse(Float16.isZeroVectorFloat16(valid))

        assertFailsWith<IllegalArgumentException> {
            Float16.checkFiniteFloat16(shortArrayOf(Float16.floatToFloat16(1f), 0x7C00.toShort()))
        }
        assertFailsWith<IllegalArgumentException> {
            Float16.checkFiniteFloat16(shortArrayOf(Float16.floatToFloat16(1f), 0x7E00.toShort()))
        }
    }
}
