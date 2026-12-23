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

import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.apache.lucene.codecs.KnnVectorsReader as LuceneKnnVectorsReader
import org.apache.lucene.codecs.simpletext.SimpleTextCodec as LuceneSimpleTextCodec
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.KnnByteVectorField
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.SegmentReader
import org.apache.lucene.index.VectorSimilarityFunction as LuceneSimilarity
import org.apache.lucene.search.AcceptDocs
import org.apache.lucene.search.KnnCollector
import org.apache.lucene.search.TopDocs
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext as LuceneIOContext
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet

class LuceneSimpleTextKnnGapParityTest {
    @Test
    fun simpleTextKnnSearchAndOffHeapByteSizeMatchLucene106AcrossAllSimilarities() {
        val similarities = listOf(
            VectorSimilarityKind.EUCLIDEAN to LuceneSimilarity.EUCLIDEAN,
            VectorSimilarityKind.DOT_PRODUCT to LuceneSimilarity.DOT_PRODUCT,
            VectorSimilarityKind.COSINE to LuceneSimilarity.COSINE,
            VectorSimilarityKind.MAXIMUM_INNER_PRODUCT to LuceneSimilarity.MAXIMUM_INNER_PRODUCT,
        )

        val lDir = ByteBuffersDirectory()
        IndexWriter(lDir, IndexWriterConfig().setCodec(LuceneSimpleTextCodec()).setUseCompoundFile(false)).use { writer ->
            val docs = listOf(
                floatArrayOf(1f, 0f, 0f) to byteArrayOf(10, 0, 0),
                floatArrayOf(0f, 1f, 0f) to byteArrayOf(0, 10, 0),
                floatArrayOf(0.6f, 0.8f, 0f) to byteArrayOf(6, 8, 0),
                floatArrayOf(0f, 0f, 1f) to byteArrayOf(0, 0, 10),
            )
            // Unit norm / orthogonal vectors satisfy DOT_PRODUCT constraints across float and byte.
            for ((idx, pair) in docs.withIndex()) {
                val (fv, bv) = pair
                val doc = LuceneDocument()
                for ((kSim, lSim) in similarities) {
                    doc.add(KnnFloatVectorField("f_${kSim.name}", fv, lSim))
                    if (kSim != VectorSimilarityKind.DOT_PRODUCT) {
                        doc.add(KnnByteVectorField("b_${kSim.name}", bv, lSim))
                    } else {
                        // Lucene BYTE DOT_PRODUCT allows unit-scaled [-128..127] values without >1f unit restriction
                        val unitByte = when (idx) {
                            0 -> byteArrayOf(127, 0, 0)
                            1 -> byteArrayOf(0, 127, 0)
                            2 -> byteArrayOf(76, 102, 0)
                            else -> byteArrayOf(0, 0, 127)
                        }
                        doc.add(KnnByteVectorField("b_${kSim.name}", unitByte, lSim))
                    }
                }
                writer.addDocument(doc)
            }
            writer.forceMerge(1)
            writer.commit()
        }

        DirectoryReader.open(lDir).use { reader ->
            val leaf = reader.leaves().single().reader() as SegmentReader
            val lKnn: LuceneKnnVectorsReader = leaf.vectorReader
            val segName = leaf.segmentInfo.info.name
            val maxDoc = leaf.maxDoc()

            // Mirror segment files to Kucene ByteArrayDirectory
            val kDir = ByteArrayDirectory()
            for (fileName in lDir.listAll()) {
                lDir.openInput(fileName, LuceneIOContext.DEFAULT).use { inp ->
                    val bytes = ByteArray(inp.length().toInt())
                    inp.readBytes(bytes, 0, bytes.size)
                    kDir.createOutput(fileName, IOContext.DEFAULT).use { out ->
                        out.writeBytes(bytes, 0, bytes.size)
                    }
                }
            }

            val kFieldList = mutableListOf<FieldInfo>()
            var fNum = 0
            for ((kSim, _) in similarities) {
                kFieldList.add(FieldInfo("f_${kSim.name}", fNum++, vectorDimension = 3, vectorEncoding = VectorEncoding.FLOAT32, vectorSimilarity = kSim))
                kFieldList.add(FieldInfo("b_${kSim.name}", fNum++, vectorDimension = 3, vectorEncoding = VectorEncoding.BYTE, vectorSimilarity = kSim))
            }
            val kFieldInfos = FieldInfos(kFieldList)
            val kSegInfo = SegmentInfo(segName, leaf.segmentInfo.info.id, maxDoc, "SimpleText")

            val acceptMask = LuceneFixedBitSet(maxDoc).apply {
                set(0)
                set(2)
                set(3) // doc 1 filtered out
            }
            val lAccept = AcceptDocs.fromLiveDocs(acceptMask, maxDoc)
            val kAccept = object : Bits {
                override val length: Int = maxDoc
                override fun get(index: Int): Boolean = acceptMask.get(index)
            }

            val kSuffix = leaf.segmentInfo.files()
                .first { it.endsWith(".gri") }
                .removePrefix(segName)
                .removeSuffix(".gri")
                .removePrefix("_")

            SimpleTextKnnVectorsReader(SegmentReadState(kDir, kSegInfo, kFieldInfos, segmentSuffix = kSuffix)).use { kKnn ->
                for ((kSim, _) in similarities) {
                    val fName = "f_${kSim.name}"
                    val bName = "b_${kSim.name}"
                    val lFiF = leaf.fieldInfos.fieldInfo(fName)!!
                    val lFiB = leaf.fieldInfos.fieldInfo(bName)!!
                    val kFiF = kFieldInfos.fieldInfo(fName)!!
                    val kFiB = kFieldInfos.fieldInfo(bName)!!

                    assertEquals(lKnn.getOffHeapByteSize(lFiF), kKnn.getOffHeapByteSize(kFiF))
                    assertEquals(lKnn.getOffHeapByteSize(lFiB), kKnn.getOffHeapByteSize(kFiB))

                    val fTarget = floatArrayOf(0.8f, 0.6f, 0f)
                    val lFloatHits = collectAll { collector -> lKnn.search(fName, fTarget, collector, lAccept) }
                    val kFloatHits = ArrayList<Pair<Int, Float>>()
                    kKnn.search(fName, fTarget, kAccept) { d, s -> kFloatHits.add(d to s); true }
                    assertEquals(lFloatHits.size, kFloatHits.size, fName)
                    for (i in lFloatHits.indices) {
                        assertEquals(lFloatHits[i].first, kFloatHits[i].first, "$fName doc at $i")
                        assertEquals(lFloatHits[i].second, kFloatHits[i].second, 1e-6f, "$fName score at $i")
                    }

                    val bTarget = if (kSim == VectorSimilarityKind.DOT_PRODUCT) byteArrayOf(102, 76, 0) else byteArrayOf(8, 6, 0)
                    val lByteHits = collectAll { collector -> lKnn.search(bName, bTarget, collector, lAccept) }
                    val kByteHits = ArrayList<Pair<Int, Float>>()
                    kKnn.search(bName, bTarget, kAccept) { d, s -> kByteHits.add(d to s); true }
                    assertEquals(lByteHits.size, kByteHits.size, bName)
                    for (i in lByteHits.indices) {
                        assertEquals(lByteHits[i].first, kByteHits[i].first, "$bName doc at $i")
                        assertEquals(lByteHits[i].second, kByteHits[i].second, 1e-6f, "$bName score at $i")
                    }
                }

                // Dimension mismatch error parity
                val dummyCollector = recordingCollector()
                assertFailsWith<IllegalArgumentException> {
                    lKnn.search("f_COSINE", floatArrayOf(1f), dummyCollector, lAccept)
                }
                assertFailsWith<IllegalArgumentException> {
                    kKnn.search("f_COSINE", floatArrayOf(1f), kAccept) { _, _ -> true }
                }
            }
        }
        lDir.close()
    }

    private inline fun collectAll(runSearch: (KnnCollector) -> Unit): List<Pair<Int, Float>> {
        val collected = ArrayList<Pair<Int, Float>>()
        val collector = object : KnnCollector {
            private var visited = 0L
            override fun earlyTerminated(): Boolean = false
            override fun incVisitedCount(count: Int) { visited += count }
            override fun visitedCount(): Long = visited
            override fun visitLimit(): Long = Long.MAX_VALUE
            override fun k(): Int = Int.MAX_VALUE
            override fun collect(docId: Int, similarity: Float): Boolean {
                collected.add(docId to similarity)
                return true
            }
            override fun minCompetitiveSimilarity(): Float = Float.NEGATIVE_INFINITY
            override fun topDocs(): TopDocs = throw UnsupportedOperationException()
            override fun getSearchStrategy() = null
        }
        runSearch(collector)
        return collected
    }

    private fun recordingCollector(): KnnCollector = object : KnnCollector {
        override fun earlyTerminated(): Boolean = false
        override fun incVisitedCount(count: Int) {}
        override fun visitedCount(): Long = 0L
        override fun visitLimit(): Long = Long.MAX_VALUE
        override fun k(): Int = Int.MAX_VALUE
        override fun collect(docId: Int, similarity: Float): Boolean = true
        override fun minCompetitiveSimilarity(): Float = Float.NEGATIVE_INFINITY
        override fun topDocs(): TopDocs = throw UnsupportedOperationException()
        override fun getSearchStrategy() = null
    }
}
