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
package com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit

import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.sharedterms.FieldsMergeState
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.sharedterms.STUniformSplitPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.sharedterms.STUniformSplitTerms
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.sharedterms.STUniformSplitTermsWriter
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene10.Lucene104BlockTermState
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsCodec
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class UniformSplitMergeAndRamTest {
    @Test
    fun ramUsageUtilMethodsEstimateMonotonicallyAndAlignCorrectly() {
        val bEmpty = BytesRef(ByteArray(0))
        val bLarge = BytesRef(ByteArray(64))
        assertTrue(RamUsageUtil.ramBytesUsed(bLarge) > RamUsageUtil.ramBytesUsed(bEmpty))

        val builder = BytesRefBuilder().apply { append(BytesRef("uniformsplit".encodeToByteArray())) }
        assertTrue(RamUsageUtil.ramBytesUsed(builder) > RamUsageUtil.ramBytesUsed(bEmpty))

        assertTrue(RamUsageUtil.ramBytesUsed(Lucene104BlockTermState()) > 0L)
        assertTrue(RamUsageUtil.ramBytesUsedByByteArrayOfLength(0) > 0L)
        assertEquals(0L, RamUsageUtil.ramBytesUsedByByteArrayOfLength(64) % 8L)
        assertEquals(0L, RamUsageUtil.ramBytesUsedByObjectArrayOfLength(17) % 8L)
        assertTrue(RamUsageUtil.ramBytesUsedByObjectArrayOfLength(32) >= RamUsageUtil.ramBytesUsedByByteArrayOfLength(32))
        assertTrue(RamUsageUtil.ramBytesUsedByHashMapOfSize(20) > RamUsageUtil.ramBytesUsedByHashMapOfSize(2))
        assertTrue(
            RamUsageUtil.ramBytesUsedByUnmodifiableArrayListOfSize(20) >
                RamUsageUtil.ramBytesUsedByUnmodifiableArrayListOfSize(2),
        )
    }

    @Test
    fun stUniformSplitMergeCombinesSharedTermsPositionsPayloadsAndDeletes() {
        Lucene104PostingsCodec.register()
        val format = STUniformSplitPostingsFormat(targetNumBlockLines = 4, deltaNumLines = 1)
        val dir = ByteBuffersDirectory()
        val fieldInfos = FieldInfos(
            listOf(
                FieldInfo("title", 0, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS, storePayloads = true),
                FieldInfo("body", 1, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS, storePayloads = true),
            ),
        )

        // Segment 0: 3 docs, doc 1 deleted
        val si0 = SegmentInfo("_0", ByteArray(16) { 1 }, 3, "Lucene104")
        val seg0Data = mapOf(
            "title" to mapOf(
                "alpha" to listOf(Triple(0, listOf(0 to "t0".encodeToByteArray()), 0), Triple(1, listOf(1 to null), 1)),
                "common" to listOf(Triple(2, listOf(0 to "c2".encodeToByteArray()), 2)),
            ),
            "body" to mapOf(
                "alpha" to listOf(Triple(0, listOf(2 to "b0".encodeToByteArray()), 4), Triple(2, listOf(3 to null), 6)),
                "deleted_only" to listOf(Triple(1, listOf(0 to null), 0)),
            ),
        )
        format.fieldsConsumer(SegmentWriteState(InfoStream.NO_OUTPUT, dir, si0, fieldInfos, segmentSuffix = "s0")).use {
            it.write(fieldsFrom(seg0Data), null)
        }

        // Segment 1: 2 docs, none deleted
        val si1 = SegmentInfo("_1", ByteArray(16) { 2 }, 2, "Lucene104")
        val seg1Data = mapOf(
            "title" to mapOf(
                "common" to listOf(Triple(1, listOf(4 to "c4".encodeToByteArray()), 8)),
                "zebra" to listOf(Triple(0, listOf(0 to null), 0)),
            ),
            "body" to mapOf(
                "alpha" to listOf(Triple(0, listOf(1 to "b3".encodeToByteArray()), 10)),
                "zebra" to listOf(Triple(1, listOf(2 to null), 12)),
            ),
        )
        format.fieldsConsumer(SegmentWriteState(InfoStream.NO_OUTPUT, dir, si1, fieldInfos, segmentSuffix = "s1")).use {
            it.write(fieldsFrom(seg1Data), null)
        }

        val p0 = format.fieldsProducer(SegmentReadState(dir, si0, fieldInfos, segmentSuffix = "s0"))
        val p1 = format.fieldsProducer(SegmentReadState(dir, si1, fieldInfos, segmentSuffix = "s1"))
        val live0 = object : Bits {
            override val length: Int = 3
            override fun get(index: Int): Boolean = index != 1
        }
        val dm0 = MergeState.removeDeletes(3, live0)
        val dm1 = MergeState.DocMap { docId -> 2 + docId }
        val mergedSi = SegmentInfo("_m", ByteArray(16) { 3 }, 4, "Lucene104")

        val mergeState = FieldsMergeState(
            fieldsProducers = arrayOf(p0, p1),
            docMaps = arrayOf(dm0, dm1),
            segmentInfo = mergedSi,
            mergeFieldInfos = fieldInfos,
            fieldInfos = arrayOf(fieldInfos, fieldInfos),
            liveDocs = arrayOf(live0, null),
            maxDocs = intArrayOf(3, 2),
        )

        p0.use { prod0 ->
            p1.use { prod1 ->
                format.fieldsConsumer(
                    SegmentWriteState(InfoStream.NO_OUTPUT, dir, mergedSi, fieldInfos, segmentSuffix = "m_fast"),
                ).use { consumer ->
                    (consumer as STUniformSplitTermsWriter).merge(mergeState, null)
                }

                // Also verify fallback merge path when needsIndexSort = true produces identical logical index
                mergeState.needsIndexSort = true
                format.fieldsConsumer(
                    SegmentWriteState(InfoStream.NO_OUTPUT, dir, mergedSi, fieldInfos, segmentSuffix = "m_fallback"),
                ).use { consumer ->
                    consumer.merge(mergeState, null)
                }
            }
        }

        for (suffix in listOf("m_fast", "m_fallback")) {
            format.fieldsProducer(SegmentReadState(dir, mergedSi, fieldInfos, segmentSuffix = suffix)).use { merged ->
                merged.checkIntegrity()
                val titleTerms = assertNotNull(merged.terms("title")) as STUniformSplitTerms
                val titleIter = titleTerms.iterator()
                assertEquals(listOf("alpha", "common", "zebra"), generateSequence { titleIter.next() }.toList())

                val teTitle = titleTerms.iterator()
                assertTrue(teTitle.seekExact("common"))
                val peCommon = teTitle.postings(PostingsEnum.ALL)
                assertEquals(1, peCommon.nextDoc()) // seg0 doc 2 -> 1
                assertEquals(0, peCommon.nextPosition())
                assertContentEquals("c2".encodeToByteArray(), peCommon.payload())
                assertEquals(3, peCommon.nextDoc()) // seg1 doc 1 -> 3
                assertEquals(4, peCommon.nextPosition())
                assertContentEquals("c4".encodeToByteArray(), peCommon.payload())
                assertEquals(DocIdSetIterator.NO_MORE_DOCS, peCommon.nextDoc())

                val bodyTerms = assertNotNull(merged.terms("body")) as STUniformSplitTerms
                // "deleted_only" had only deleted doc 1 and must not survive merge
                val bodyIter = bodyTerms.iterator()
                assertEquals(listOf("alpha", "zebra"), generateSequence { bodyIter.next() }.toList())

                val teBody = bodyTerms.iterator()
                assertTrue(teBody.seekExact("alpha"))
                val peAlpha = teBody.postings(PostingsEnum.ALL)
                assertEquals(0, peAlpha.nextDoc()) // seg0 doc 0 -> 0
                assertEquals(2, peAlpha.nextPosition())
                assertContentEquals("b0".encodeToByteArray(), peAlpha.payload())
                assertEquals(1, peAlpha.nextDoc()) // seg0 doc 2 -> 1
                assertEquals(2, peAlpha.nextDoc()) // seg1 doc 0 -> 2
                assertEquals(1, peAlpha.nextPosition())
                assertContentEquals("b3".encodeToByteArray(), peAlpha.payload())
                assertEquals(DocIdSetIterator.NO_MORE_DOCS, peAlpha.nextDoc())
            }
        }
    }

    private fun fieldsFrom(data: Map<String, Map<String, List<Triple<Int, List<Pair<Int, ByteArray?>>, Int>>>>): Fields =
        object : Fields() {
            private val names = data.keys.sorted()
            override fun iterator(): Iterator<String> = names.iterator()
            override fun size(): Int = names.size
            override fun terms(field: String): Terms? {
                val map = data[field] ?: return null
                val keys = map.keys.sorted()
                return object : Terms() {
                    override fun size(): Long = keys.size.toLong()
                    override fun docCount(): Int = map.values.flatten().map { it.first }.toSet().size
                    override fun sumTotalTermFreq(): Long = map.values.flatten().sumOf { it.second.size.toLong() }
                    override fun hasFreqs(): Boolean = true
                    override fun hasPositions(): Boolean = true
                    override fun hasOffsets(): Boolean = true
                    override fun hasPayloads(): Boolean = true
                    override fun iterator(): TermsEnum = object : TermsEnum() {
                        private var idx = -1
                        override fun next(): String? = (++idx).let { if (it < keys.size) keys[it] else null }
                        override fun seekCeil(term: String): SeekStatus = SeekStatus.END
                        override fun term(): String = keys[idx]
                        override fun docFreq(): Int = map.getValue(keys[idx]).size
                        override fun totalTermFreq(): Long = map.getValue(keys[idx]).sumOf { it.second.size.toLong() }
                        override fun postings(flags: Int): PostingsEnum {
                            val docs = map.getValue(keys[idx])
                            return object : PostingsEnum() {
                                private var di = -1
                                private var pi = -1
                                override fun docID(): Int = if (di < 0) -1 else if (di >= docs.size) NO_MORE_DOCS else docs[di].first
                                override fun nextDoc(): Int {
                                    di++
                                    pi = -1
                                    return docID()
                                }
                                override fun advance(target: Int): Int = slowAdvance(target)
                                override fun cost(): Long = docs.size.toLong()
                                override fun freq(): Int = docs[di].second.size
                                override fun nextPosition(): Int {
                                    pi++
                                    return docs[di].second[pi].first
                                }
                                override fun startOffset(): Int = docs[di].third + pi * 5
                                override fun endOffset(): Int = docs[di].third + pi * 5 + 4
                                override fun payload(): ByteArray? = docs[di].second[pi].second
                            }
                        }
                    }
                }
            }
        }
}
