package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PayloadQueryTest {
    private fun leaf(p: Int, payload: Int?) = SpanLeaf("f", "t", p, payload?.let { byteArrayOf(it.toByte(), 0, 0, 0) })

    private fun span(vararg leaves: SpanLeaf) = SpanMatch(leaves.first().position, leaves.last().position + 1, 0).withLeaves(leaves.toList())

    @Test
    fun payloadFunctionsCombineFactors() {
        val spans = listOf(span(leaf(0, 2), leaf(1, 6)), span(leaf(4, null)))
        val q = { f: PayloadFunction -> PayloadScoreQuery(SpanTermQuery("f", "t"), f).payloadScore(spans) }
        assertEquals(9f, q(PayloadFunction.Sum))
        assertEquals(3f, q(PayloadFunction.Average))
        assertEquals(6f, q(PayloadFunction.Max))
        assertEquals(1f, q(PayloadFunction.Min))
        assertEquals(1f, PayloadScoreQuery(SpanTermQuery("f", "t"), PayloadFunction.Sum).payloadScore(emptyList()))
    }

    @Test
    fun payloadCheckComparesInOrder() {
        val five = byteArrayOf(5, 0, 0, 0)
        val check = { op: PayloadMatchOperation, type: PayloadType -> SpanPayloadCheckQuery(SpanTermQuery("f", "t"), listOf(five), type, op) }
        assertTrue(check(PayloadMatchOperation.Eq, PayloadType.String).accepts(listOf(leaf(0, 5))))
        assertTrue(!check(PayloadMatchOperation.Eq, PayloadType.String).accepts(listOf(leaf(0, 5), leaf(1, 5))))
        assertTrue(check(PayloadMatchOperation.Gt, PayloadType.Int).accepts(listOf(leaf(0, 6))))
        assertTrue(!check(PayloadMatchOperation.Lt, PayloadType.Int).accepts(listOf(leaf(0, 6))))
        assertTrue(!check(PayloadMatchOperation.Gte, PayloadType.Int).accepts(listOf(leaf(0, null))))
        assertTrue(SpanPayloadCheckQuery(SpanTermQuery("f", "t"), listOf(null)).accepts(listOf(leaf(0, null))))
    }
}
