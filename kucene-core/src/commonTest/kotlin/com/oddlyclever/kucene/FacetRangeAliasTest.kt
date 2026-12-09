package com.oddlyclever.kucene

import com.oddlyclever.kucene.facet.range.Range as FacetRangeAlias
import com.oddlyclever.kucene.facet.rangeonrange.Range as RangeOnRangeAlias
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FacetRangeAliasTest {
    @Test
    fun rangeAliasesReferenceLongDoubleAndRangeOnRangeTypes() {
        val longRange: FacetRangeAlias = LongRange("0-10", 0L, true, 10L, true)
        val doubleRange: FacetRangeAlias = DoubleRange("0.0-1.5", 0.0, true, 1.5, false)
        assertEquals("0-10", longRange.label)
        assertEquals("0.0-1.5", doubleRange.label)

        val rorLong: RangeOnRangeAlias = LongRangeOnRange("box", longArrayOf(0L, 1L), longArrayOf(5L, 6L))
        val rorDouble: RangeOnRangeAlias = DoubleRangeOnRange("dbox", doubleArrayOf(0.0), doubleArrayOf(2.0))
        assertEquals("box", rorLong.label)
        assertEquals(2, rorLong.dims)
        assertTrue(rorDouble.dims == 1)
    }
}
