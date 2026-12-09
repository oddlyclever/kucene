package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PointsFeatureAndPayloadTest {
    private fun intBe(v: Int): ByteArray = byteArrayOf(
        (v ushr 24).toByte(),
        (v ushr 16).toByte(),
        (v ushr 8).toByte(),
        v.toByte(),
    )

    private fun floatBe(f: Float): ByteArray = intBe(f.toRawBits())

    private fun docIds(index: InMemoryIndex, query: Query): Set<String> {
        val searcher = IndexSearcher(index.asReader())
        return searcher.search(query, 20).scoreDocs.map { searcher.storedDocument(it.docId).get("id")!! }.toSet()
    }

    @Test
    fun binaryPoint1DAnd2DQueriesWork() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StringField("id", "d0"),
                BinaryPoint.field("b1", byteArrayOf(0x01, 0x00)),
                BinaryPoint.field("b2", byteArrayOf(0x00, 0x10), byteArrayOf(0x00, 0x20)),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d1"),
                BinaryPoint.field("b1", byteArrayOf(0x02, 0x80.toByte())),
                BinaryPoint.field("b2", byteArrayOf(0x00, 0x15), byteArrayOf(0x00, 0x25)),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d2"),
                BinaryPoint.field("b1", byteArrayOf(0xFF.toByte(), 0x00)),
                BinaryPoint.field("b2", byteArrayOf(0x00, 0x30), byteArrayOf(0x00, 0x40)),
            ),
        )

        assertEquals(setOf("d1"), docIds(index, BinaryPoint.newExactQuery("b1", byteArrayOf(0x02, 0x80.toByte()))))
        assertEquals(
            setOf("d0", "d1"),
            docIds(index, BinaryPoint.newRangeQuery("b1", byteArrayOf(0x01, 0x00), byteArrayOf(0x03, 0x00))),
        )
        assertEquals(
            setOf("d1"),
            docIds(
                index,
                BinaryPoint.newRangeQuery(
                    "b2",
                    arrayOf(byteArrayOf(0x00, 0x12), byteArrayOf(0x00, 0x22)),
                    arrayOf(byteArrayOf(0x00, 0x20), byteArrayOf(0x00, 0x30)),
                ),
            ),
        )
        assertEquals(
            setOf("d0", "d2"),
            docIds(
                index,
                BinaryPoint.newSetQuery("b1", byteArrayOf(0x01, 0x00), byteArrayOf(0xFF.toByte(), 0x00)),
            ),
        )
        assertEquals(MatchNoDocsQuery, BinaryPoint.newSetQuery("b1"))
        assertFailsWith<IllegalArgumentException> { BinaryPoint.pack() }
        assertFailsWith<IllegalArgumentException> { BinaryPoint.pack(byteArrayOf(1), byteArrayOf(1, 2)) }
    }

    @Test
    fun int128AndBigIntegerPointHandleExtremes() {
        assertEquals("0", Int128.ZERO.toString())
        assertEquals("1", Int128.ONE.toString())
        assertEquals("-1", Int128.fromLong(-1L).toString())
        assertEquals("170141183460469231731687303715884105727", Int128.MAX_VALUE.toString())
        assertEquals("-170141183460469231731687303715884105728", Int128.MIN_VALUE.toString())

        assertEquals(Int128.MIN_VALUE, Int128.parse("-170141183460469231731687303715884105728"))
        assertEquals(Int128.MAX_VALUE, Int128.parse("170141183460469231731687303715884105727"))
        assertEquals(Int128.ZERO, Int128.parse("-0"))
        assertEquals(Int128.fromLong(Long.MIN_VALUE), Int128.parse(Long.MIN_VALUE.toString()))
        assertFailsWith<IllegalArgumentException> { Int128.parse("170141183460469231731687303715884105728") }
        assertFailsWith<IllegalArgumentException> { Int128.parse("-170141183460469231731687303715884105729") }
        assertFailsWith<IllegalArgumentException> { Int128.parse("abc") }

        val samples = listOf(
            Int128.MIN_VALUE,
            Int128.parse("-100000000000000000000000000000"),
            Int128.fromLong(-1L),
            Int128.ZERO,
            Int128.ONE,
            Int128.parse("100000000000000000000000000000"),
            Int128.MAX_VALUE,
        )
        for (i in samples.indices) {
            assertEquals(samples[i], Int128.fromSignedBytes(samples[i].toSignedBytes()))
            assertEquals(samples[i], BigIntegerPoint.decodeDimension(BigIntegerPoint.encode(samples[i])))
            if (i > 0) {
                assertTrue(samples[i - 1] < samples[i])
                assertTrue(
                    BinaryPoint.compareUnsignedSlice(
                        BigIntegerPoint.encode(samples[i - 1]),
                        0,
                        BigIntegerPoint.encode(samples[i]),
                        0,
                        BigIntegerPoint.BYTES,
                    ) < 0,
                )
            }
        }

        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StringField("id", "neg"),
                BigIntegerPoint.field("big", "-100000000000000000000000000000"),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "zero"),
                BigIntegerPoint.field("big", Int128.ZERO),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "pos"),
                BigIntegerPoint.field("big", "100000000000000000000000000000"),
            ),
        )

        assertEquals(setOf("neg"), docIds(index, BigIntegerPoint.newExactQuery("big", "-100000000000000000000000000000")))
        assertEquals(setOf("neg", "zero"), docIds(index, BigIntegerPoint.newRangeQuery("big", BigIntegerPoint.MIN_VALUE, Int128.ZERO)))
        assertEquals(setOf("neg", "pos"), docIds(index, BigIntegerPoint.newSetQuery("big", "-100000000000000000000000000000", "100000000000000000000000000000")))
    }

    @Test
    fun featureFieldEncodeDecodeAndPayloadMatcherFactoryWork() {
        val freq = FeatureField.encodeFeatureValue(12.5f)
        assertEquals(12.5f, FeatureField.decodeFeatureValue(freq))
        assertFailsWith<IllegalArgumentException> { FeatureField.encodeFeatureValue(0f) }
        assertFailsWith<IllegalArgumentException> { FeatureField.encodeFeatureValue(-1f) }
        assertFailsWith<IllegalArgumentException> { FeatureField.encodeFeatureValue(Float.NaN) }
        assertFailsWith<IllegalArgumentException> { FeatureField.encodeFeatureValue(Float.POSITIVE_INFINITY) }

        val intGt = PayloadMatcherFactory.createMatcherForOpAndType(PayloadType.Int, PayloadMatchOperation.Gt)
        assertTrue(intGt.comparePayload(intBe(10), intBe(20)))
        assertFalse(intGt.comparePayload(intBe(20), intBe(20)))

        val floatLte = PayloadMatcherFactory.createMatcherForOpAndType(PayloadType.Float, PayloadMatchOperation.Lte)
        assertTrue(floatLte.comparePayload(floatBe(2.5f), floatBe(2.5f)))
        assertFalse(floatLte.comparePayload(floatBe(2.5f), floatBe(Float.NaN)))

        val strLt = PayloadMatcherFactory.createMatcherForOpAndType(PayloadType.String, PayloadMatchOperation.Lt)
        assertTrue(strLt.comparePayload("beta".encodeToByteArray(), "alpha".encodeToByteArray()))
        assertFalse(strLt.comparePayload("alpha".encodeToByteArray(), "beta".encodeToByteArray()))

        val defaultEq = PayloadMatcherFactory.createMatcherForOpAndType(null, null)
        assertTrue(defaultEq.comparePayload(byteArrayOf(1, 2), byteArrayOf(1, 2)))
        assertFalse(defaultEq.comparePayload(byteArrayOf(1, 2), byteArrayOf(1, 3)))
    }
}
