package com.oddlyclever.kucene

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** The fdlibm port must match the JVM's StrictMath bit for bit over the ranges SloppyMath's tables use. */
class FdlibmParityTest {
    @Test
    fun matchesStrictMath() {
        val r = Random(1)
        repeat(200_000) {
            val a = r.nextDouble(0.0, 2 * Math.PI + 0.1)
            assertEquals(StrictMath.sin(a).toRawBits(), Fdlibm.sin(a).toRawBits(), "sin($a)")
            assertEquals(StrictMath.cos(a).toRawBits(), Fdlibm.cos(a).toRawBits(), "cos($a)")
            val x = r.nextDouble(0.0, 1.0)
            assertEquals(StrictMath.asin(x).toRawBits(), Fdlibm.asin(x).toRawBits(), "asin($x)")
        }
    }
}
