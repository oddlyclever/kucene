package com.oddlyclever.kucene.vectors

import org.apache.lucene.util.quantization.QuantizedByteVectorValues.ScalarEncoding as LuceneScalarEncoding
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneQuantizedEncodingAndHnswParityTest {
    @Test
    fun testScalarEncodingParityAcrossAllVariantsAndDimensions() {
        val kEncodings = QuantizedByteVectorValues.ScalarEncoding.entries
        val lEncodings = LuceneScalarEncoding.entries
        assertEquals(lEncodings.size, kEncodings.size)

        for (i in kEncodings.indices) {
            val k = kEncodings[i]
            val l = lEncodings[i]
            assertEquals(l.name, k.name)
            assertEquals(l.wireNumber, k.getWireNumber(), k.name)
            assertEquals(l.bits, k.getBits(), k.name)
            assertEquals(l.queryBits, k.getQueryBits(), k.name)
            assertEquals(l.isAsymmetric, k.isAsymmetric(), k.name)
            assertEquals(l.docBitsPerDim, k.getDocBitsPerDim(), k.name)
            assertEquals(l.queryBitsPerDim, k.getQueryBitsPerDim(), k.name)

            for (dim in intArrayOf(1, 2, 3, 4, 5, 7, 8, 9, 15, 16, 17, 31, 32, 33, 64, 65)) {
                assertEquals(l.getDiscreteDimensions(dim), k.getDiscreteDimensions(dim), "${k.name} dim=$dim discrete")
                assertEquals(l.getDocPackedLength(dim), k.getDocPackedLength(dim), "${k.name} dim=$dim docLen")
                assertEquals(l.getQueryPackedLength(dim), k.getQueryPackedLength(dim), "${k.name} dim=$dim queryLen")
            }
        }

        for (bits in intArrayOf(1, 2, 4, 7, 8)) {
            assertEquals(
                LuceneScalarEncoding.fromNumBits(bits).name,
                QuantizedByteVectorValues.ScalarEncoding.fromNumBits(bits).name,
            )
        }
        for (wire in 0..4) {
            assertEquals(
                LuceneScalarEncoding.fromWireNumber(wire).orElse(null)?.name,
                QuantizedByteVectorValues.ScalarEncoding.fromWireNumber(wire)?.name,
            )
        }
        assertEquals(
            LuceneScalarEncoding.fromWireNumber(99).isEmpty,
            QuantizedByteVectorValues.ScalarEncoding.fromWireNumber(99) == null,
        )
    }
}
