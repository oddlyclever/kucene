package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.RamUsageEstimator.NUM_BYTES_ARRAY_HEADER
import com.oddlyclever.kucene.store.RamUsageEstimator.NUM_BYTES_OBJECT_HEADER
import com.oddlyclever.kucene.store.RamUsageEstimator.NUM_BYTES_OBJECT_REF
import com.oddlyclever.kucene.store.RamUsageEstimator.alignObjectSize
import com.oddlyclever.kucene.store.RamUsageEstimator.sizeOf

/**
 * Estimates the memory a buffered [Lucene10Document] holds, for the writer's `ramBufferSizeMB` flush trigger.
 *
 * Lucene measures its indexing chain's pooled buffers with sizes probed from the running JVM, so its flush points
 * depend on the JVM and cannot be reproduced. Kucene buffers documents as they were added, so this counts those
 * objects (each field, token, stored value, doc value, point and vector) with `RamUsageEstimator`'s fixed constants:
 * the same documents give the same figure, and flush at the same points, on every platform.
 */
internal object BufferedRam {
    private fun obj(fieldBytes: Int): Long = alignObjectSize(NUM_BYTES_OBJECT_HEADER.toLong() + fieldBytes)

    /** An `ArrayList` of [n] references: the list object and its backing array. */
    private fun list(n: Int): Long =
        obj(NUM_BYTES_OBJECT_REF + 8) + alignObjectSize(NUM_BYTES_ARRAY_HEADER.toLong() + n.toLong() * NUM_BYTES_OBJECT_REF)

    /** Estimated bytes [document] holds while buffered, including the writer's per-document bookkeeping. */
    fun document(document: Lucene10Document): Long {
        var bytes = obj(NUM_BYTES_OBJECT_REF) + list(document.fields.size) + 2L * NUM_BYTES_OBJECT_REF
        for (field in document.fields) bytes += field(field)
        return bytes
    }

    private fun field(field: IndexableField): Long = when (field) {
        is IndexableField.Indexed -> {
            var bytes = obj(3 * NUM_BYTES_OBJECT_REF + 2) + list(field.tokens.size)
            for (token in field.tokens) {
                bytes += obj(2 * NUM_BYTES_OBJECT_REF + 12) + sizeOf(token.term)
                token.payload?.let { bytes += sizeOf(it) }
            }
            bytes
        }
        is IndexableField.Stored -> obj(2 * NUM_BYTES_OBJECT_REF) + stored(field.value)
        is IndexableField.DocValue -> obj(3 * NUM_BYTES_OBJECT_REF + 9) + (field.bytes?.let { sizeOf(it) } ?: 0L)
        is IndexableField.Point -> obj(2 * NUM_BYTES_OBJECT_REF + 12) + sizeOf(field.packedValue)
        is IndexableField.Vector -> obj(3 * NUM_BYTES_OBJECT_REF) + sizeOf(field.vector)
        is IndexableField.ByteVector -> obj(3 * NUM_BYTES_OBJECT_REF) + sizeOf(field.vector)
        is IndexableField.Float16Vector -> obj(3 * NUM_BYTES_OBJECT_REF) + sizeOf(field.vector)
    }

    private fun stored(value: StoredValue): Long = when (value) {
        is StoredValue.Text -> obj(NUM_BYTES_OBJECT_REF) + sizeOf(value.value)
        is StoredValue.Bytes -> obj(NUM_BYTES_OBJECT_REF) + sizeOf(value.value)
        is StoredValue.IntValue, is StoredValue.FloatValue -> obj(4)
        is StoredValue.LongValue, is StoredValue.DoubleValue -> obj(8)
    }
}
