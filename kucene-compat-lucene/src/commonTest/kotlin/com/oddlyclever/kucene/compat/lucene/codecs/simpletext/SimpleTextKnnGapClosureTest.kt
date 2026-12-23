/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.oddlyclever.kucene.compat.lucene.codecs.simpletext

import com.oddlyclever.kucene.compat.lucene.codecs.KnnFieldVectorsWriter
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.Float16
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SimpleTextKnnGapClosureTest {
    @Suppress("UNCHECKED_CAST")
    @Test
    fun searchAndGetOffHeapByteSizeWorkForFloatByteAndFloat16() {
        val dir = ByteArrayDirectory()
        val si = SegmentInfo("_0", ByteArray(16) { it.toByte() }, 4, "SimpleText")
        val fiFloat = FieldInfo(
            name = "vf",
            number = 0,
            vectorDimension = 2,
            vectorEncoding = VectorEncoding.FLOAT32,
            vectorSimilarity = VectorSimilarityKind.COSINE,
        )
        val fiByte = FieldInfo(
            name = "vb",
            number = 1,
            vectorDimension = 2,
            vectorEncoding = VectorEncoding.BYTE,
            vectorSimilarity = VectorSimilarityKind.EUCLIDEAN,
        )
        val fiF16 = FieldInfo(
            name = "vh",
            number = 2,
            vectorDimension = 2,
            vectorEncoding = VectorEncoding.FLOAT16,
            vectorSimilarity = VectorSimilarityKind.DOT_PRODUCT,
        )
        val fiAbsent = FieldInfo(
            name = "missing",
            number = 9,
            vectorDimension = 2,
            vectorEncoding = VectorEncoding.FLOAT32,
            vectorSimilarity = VectorSimilarityKind.COSINE,
        )
        val fieldInfos = FieldInfos(listOf(fiFloat, fiByte, fiF16))

        val fmt = SimpleTextKnnVectorsFormat()
        fmt.fieldsWriter(SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fieldInfos)).use { writer ->
            val fw = writer.addField(fiFloat) as KnnFieldVectorsWriter<FloatArray>
            fw.addValue(0, floatArrayOf(1f, 0f))
            fw.addValue(1, floatArrayOf(0f, 1f))
            fw.addValue(2, floatArrayOf(0.8f, 0.2f))

            val bw = writer.addField(fiByte) as KnnFieldVectorsWriter<ByteArray>
            bw.addValue(0, byteArrayOf(10, 0))
            bw.addValue(2, byteArrayOf(1, 0))
            bw.addValue(3, byteArrayOf(0, 10))

            val hw = writer.addField(fiF16) as KnnFieldVectorsWriter<ShortArray>
            hw.addValue(1, shortArrayOf(Float16.floatToFloat16(0.5f), Float16.floatToFloat16(0f)))
            hw.addValue(3, shortArrayOf(Float16.floatToFloat16(0.9f), Float16.floatToFloat16(0.1f)))

            writer.flush(4, null)
            writer.finish()
        }

        (fmt.fieldsReader(SegmentReadState(dir, si, fieldInfos)) as SimpleTextKnnVectorsReader).use { reader ->
            reader.checkIntegrity()

            assertNotNull(reader.getOffHeapByteSize(fiFloat)).let { assertTrue(it.isEmpty()) }
            assertNotNull(reader.getOffHeapByteSize(fiByte)).let { assertTrue(it.isEmpty()) }
            assertNotNull(reader.getOffHeapByteSize(fiF16)).let { assertTrue(it.isEmpty()) }
            assertNull(reader.getOffHeapByteSize(fiAbsent))

            // Accept filter dropping doc 0; float32 cosine scan
            val acceptDocs = object : Bits {
                override val length: Int = 4
                override fun get(index: Int): Boolean = index != 0
            }
            val floatHits = ArrayList<Pair<Int, Float>>()
            reader.search("vf", floatArrayOf(1f, 0f), acceptDocs) { docId, score ->
                floatHits.add(docId to score)
                true
            }
            assertEquals(listOf(1, 2), floatHits.map { it.first })
            assertTrue(floatHits[1].second > floatHits[0].second)

            // Early termination after first accepted hit
            val earlyHits = ArrayList<Int>()
            reader.search("vb", byteArrayOf(0, 10)) { docId, _ ->
                earlyHits.add(docId)
                false
            }
            assertEquals(1, earlyHits.size)

            // Float16 dot product search
            val f16Hits = ArrayList<Pair<Int, Float>>()
            reader.search("vh", shortArrayOf(Float16.floatToFloat16(1f), Float16.floatToFloat16(0f))) { docId, score ->
                f16Hits.add(docId to score)
                true
            }
            assertEquals(listOf(1, 3), f16Hits.map { it.first })
            assertTrue(f16Hits[1].second > f16Hits[0].second)

            // Missing field no-op
            val missingHits = ArrayList<Int>()
            reader.search("missing", floatArrayOf(1f, 0f)) { docId, _ ->
                missingHits.add(docId)
                true
            }
            assertTrue(missingHits.isEmpty())

            // Dimension mismatch throws IllegalArgumentException
            assertFailsWith<IllegalArgumentException> {
                reader.search("vf", floatArrayOf(1f)) { _, _ -> true }
            }
            assertFailsWith<IllegalArgumentException> {
                reader.search("vb", byteArrayOf(1)) { _, _ -> true }
            }
            assertFailsWith<IllegalArgumentException> {
                reader.search("vh", shortArrayOf(1)) { _, _ -> true }
            }
        }
    }
}
