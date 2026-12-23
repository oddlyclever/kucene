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
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene10.Lucene104BlockTermState
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsCodec
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.apache.lucene.analysis.Analyzer
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute
import org.apache.lucene.codecs.FilterCodec
import org.apache.lucene.codecs.PostingsFormat as LucenePostingsFormat
import org.apache.lucene.codecs.lucene104.Lucene104Codec as Lucene104CodecBase
import org.apache.lucene.codecs.lucene104.Lucene104PostingsFormat.IntBlockTermState as Lucene104BTState
import org.apache.lucene.codecs.uniformsplit.RamUsageUtil as LuceneRamUsageUtil
import org.apache.lucene.codecs.uniformsplit.sharedterms.STUniformSplitPostingsFormat as LuceneSTUniformSplitPostingsFormat
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.DocValuesSkipIndexType
import org.apache.lucene.index.DocValuesType
import org.apache.lucene.index.FieldInfo as LuceneFieldInfo
import org.apache.lucene.index.FieldInfos as LuceneFieldInfos
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.PostingsEnum as LucenePostingsEnum
import org.apache.lucene.index.SegmentInfo as LuceneSegmentInfo
import org.apache.lucene.index.SegmentReadState as LuceneSegmentReadState
import org.apache.lucene.index.SegmentReader
import org.apache.lucene.index.Term
import org.apache.lucene.index.VectorEncoding
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext as LuceneIOContext
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.BytesRefBuilder as LuceneBytesRefBuilder
import org.apache.lucene.util.Version

class LuceneUniformSplitGapParityTest {
    @Test
    fun ramUsageUtilMatchesLucene106Estimates() {
        assertEquals(
            LuceneRamUsageUtil.ramBytesUsed(LuceneBytesRef("hello".toByteArray())),
            RamUsageUtil.ramBytesUsed(BytesRef("hello".encodeToByteArray())),
        )
        assertEquals(
            LuceneRamUsageUtil.ramBytesUsed(LuceneBytesRefBuilder().apply { append(LuceneBytesRef("abc".toByteArray())) }),
            RamUsageUtil.ramBytesUsed(BytesRefBuilder().apply { append(BytesRef("abc".encodeToByteArray())) }),
        )
        assertEquals(
            LuceneRamUsageUtil.ramBytesUsed(Lucene104BTState()),
            RamUsageUtil.ramBytesUsed(Lucene104BlockTermState()),
        )
        for (len in listOf(0, 1, 7, 32, 128)) {
            assertEquals(LuceneRamUsageUtil.ramBytesUsedByByteArrayOfLength(len), RamUsageUtil.ramBytesUsedByByteArrayOfLength(len))
            assertEquals(LuceneRamUsageUtil.ramBytesUsedByObjectArrayOfLength(len), RamUsageUtil.ramBytesUsedByObjectArrayOfLength(len))
            assertEquals(LuceneRamUsageUtil.ramBytesUsedByHashMapOfSize(len), RamUsageUtil.ramBytesUsedByHashMapOfSize(len))
            assertEquals(
                LuceneRamUsageUtil.ramBytesUsedByUnmodifiableArrayListOfSize(len),
                RamUsageUtil.ramBytesUsedByUnmodifiableArrayListOfSize(len),
            )
        }
    }

    @Test
    fun stUniformSplitMergeWritesWireFormatReadableByLucene106() {
        Lucene104PostingsCodec.register()

        val lStCodec = object : FilterCodec("Lucene104", Lucene104CodecBase()) {
            private val pf = LuceneSTUniformSplitPostingsFormat(4, 1, null, null, false)
            override fun postingsFormat(): LucenePostingsFormat = pf
        }

        // Write 2 Lucene STUniformSplit segments using payload analyzer + delete one doc before merge
        val lSrcDir = ByteBuffersDirectory()
        val payloadAnalyzer = object : Analyzer(PER_FIELD_REUSE_STRATEGY) {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val inner = StandardAnalyzer().tokenStream(fieldName, "")
                val tok = object : org.apache.lucene.analysis.Tokenizer() {
                    private val termAtt = addAttribute(CharTermAttribute::class.java)
                    private val payloadAtt = addAttribute(PayloadAttribute::class.java)
                    private var parts: List<String> = emptyList()
                    private var idx = 0
                    override fun reset() {
                        super.reset()
                        val text = input.readText()
                        parts = text.split(' ').filter { it.isNotEmpty() }
                        idx = 0
                    }
                    override fun incrementToken(): Boolean {
                        if (idx >= parts.size) return false
                        clearAttributes()
                        val token = parts[idx++]
                        termAtt.append(token)
                        payloadAtt.payload = LuceneBytesRef("p:$fieldName:$token")
                        return true
                    }
                }
                inner.close()
                return TokenStreamComponents(tok)
            }
        }
        val posType = FieldType().apply {
            setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS)
            setStored(false)
            setOmitNorms(true)
            freeze()
        }

        IndexWriter(
            lSrcDir,
            IndexWriterConfig(payloadAnalyzer)
                .setCodec(lStCodec)
                .setUseCompoundFile(false)
                .setMaxBufferedDocs(2)
                .setMergePolicy(org.apache.lucene.index.NoMergePolicy.INSTANCE),
        ).use { iw ->
            fun addDoc(id: String, f1: String, f2: String) {
                iw.addDocument(
                    LuceneDocument().apply {
                        add(StringField("id", id, LuceneField.Store.NO))
                        add(LuceneField("title", f1, posType))
                        add(LuceneField("body", f2, posType))
                    },
                )
            }
            addDoc("d0", "shared alpha", "shared beta")
            addDoc("d1", "onlyzero", "dropme")
            iw.commit()

            addDoc("d2", "shared gamma", "alpha beta")
            addDoc("d3", "omega", "shared gamma")
            iw.deleteDocuments(Term("id", "d1"))
            iw.commit()
        }

        // Open both Lucene segments, mirror files to Kucene ByteArrayDirectory, merge via Kucene STUniformSplitTermsWriter
        val kMergeDir = ByteArrayDirectory()
        val kFormat = STUniformSplitPostingsFormat(4, 1)

        val lSegReaders = ArrayList<SegmentReader>()
        val kFieldInfosPerSeg = ArrayList<FieldInfos>()
        val kDocMaps = ArrayList<MergeState.DocMap>()
        val kLiveDocs = ArrayList<Bits?>()
        val kMaxDocs = ArrayList<Int>()
        val kProducers = ArrayList<com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer>()

        DirectoryReader.open(lSrcDir).use { dirReader ->
            assertEquals(2, dirReader.leaves().size)
            var nextDocBase = 0
            for (ctx in dirReader.leaves()) {
                val sr = ctx.reader() as SegmentReader
                lSegReaders.add(sr)
                val segName = sr.segmentInfo.info.name
                val maxDoc = sr.maxDoc()

                for (fileName in sr.segmentInfo.files()) {
                    lSrcDir.openInput(fileName, LuceneIOContext.DEFAULT).use { inp ->
                        val bytes = ByteArray(inp.length().toInt())
                        inp.readBytes(bytes, 0, bytes.size)
                        kMergeDir.createOutput(fileName, IOContext.DEFAULT).use { out ->
                            out.writeBytes(bytes, 0, bytes.size)
                        }
                    }
                }

                val kFis = sr.fieldInfos.map { lfi ->
                    val opts = when (requireNotNull(lfi.indexOptions)) {
                        LuceneIndexOptions.NONE -> IndexOptions.NONE
                        LuceneIndexOptions.DOCS -> IndexOptions.DOCS
                        LuceneIndexOptions.DOCS_AND_FREQS -> IndexOptions.DOCS_AND_FREQS
                        LuceneIndexOptions.DOCS_AND_CUSTOM_FREQS -> IndexOptions.DOCS_AND_FREQS
                        LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS -> IndexOptions.DOCS_AND_FREQS_AND_POSITIONS
                        LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS -> IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
                    }
                    FieldInfo(
                        name = lfi.name,
                        number = lfi.number,
                        indexOptions = opts,
                        omitNorms = lfi.omitsNorms(),
                        storePayloads = lfi.hasPayloads(),
                    )
                }.let { FieldInfos(it) }
                kFieldInfosPerSeg.add(kFis)

                val lLive = sr.liveDocs
                val kLive = lLive?.let { bits ->
                    object : Bits {
                        override val length: Int = maxDoc
                        override fun get(index: Int): Boolean = bits.get(index)
                    }
                }
                kLiveDocs.add(kLive)
                val segBase = nextDocBase
                val segRemapped = IntArray(maxDoc) { d ->
                    if (lLive == null || lLive.get(d)) nextDocBase++ else -1
                }
                kDocMaps.add(MergeState.DocMap { d -> segRemapped[d] })
                kMaxDocs.add(maxDoc)

                val suff = sr.segmentInfo.info.codec.postingsFormat().let {
                    // PerFieldPostingsFormat writes suffix "_0" for segment postings
                    "${LuceneSTUniformSplitPostingsFormat().name}_0"
                }
                // Detect exact suffix from files in segment
                val actualSuffix = sr.segmentInfo.files()
                    .first { it.endsWith(".stustb") }
                    .removePrefix(segName)
                    .removeSuffix(".stustb")
                    .removePrefix("_")
                val kSi = SegmentInfo(segName, sr.segmentInfo.info.id, maxDoc, "Lucene104")
                kProducers.add(kFormat.fieldsProducer(SegmentReadState(kMergeDir, kSi, kFis, segmentSuffix = actualSuffix)))
            }

            val mergedFieldInfos = kFieldInfosPerSeg.first()
            val mergedMaxDoc = nextDocBase
            val mergedId = ByteArray(16) { (99 - it).toByte() }
            val mergedSegName = "_kmerged"
            val mergedSuffix = "SharedTermsUniformSplit_0"
            val kMergedSi = SegmentInfo(mergedSegName, mergedId, mergedMaxDoc, "Lucene104")

            val mergeState = FieldsMergeState(
                fieldsProducers = kProducers.toTypedArray(),
                docMaps = kDocMaps.toTypedArray(),
                segmentInfo = kMergedSi,
                mergeFieldInfos = mergedFieldInfos,
                fieldInfos = kFieldInfosPerSeg.toTypedArray(),
                liveDocs = kLiveDocs.toTypedArray(),
                maxDocs = kMaxDocs.toIntArray(),
            )
            kFormat.fieldsConsumer(
                SegmentWriteState(InfoStream.NO_OUTPUT, kMergeDir, kMergedSi, mergedFieldInfos, segmentSuffix = mergedSuffix),
            ).use { consumer ->
                consumer.merge(mergeState, null)
            }
            kProducers.forEach { it.close() }

            // Copy Kucene-merged segment files into a Lucene ByteBuffersDirectory and read with Lucene 10.6!
            val lVerifyDir = ByteBuffersDirectory()
            val mergedFiles = kMergeDir.listAll().filter { it.startsWith(mergedSegName) }
            for (f in mergedFiles) {
                val bytes = kMergeDir.openInput(f, IOContext.DEFAULT).use { inp ->
                    ByteArray(inp.length.toInt()).also { inp.readBytes(it, 0, it.size) }
                }
                lVerifyDir.createOutput(f, LuceneIOContext.DEFAULT).use { out ->
                    out.writeBytes(bytes, 0, bytes.size)
                }
            }

            val lMergedInfos = LuceneFieldInfos(
                mergedFieldInfos.map { fi ->
                    val opts = when (fi.indexOptions) {
                        IndexOptions.NONE -> LuceneIndexOptions.NONE
                        IndexOptions.DOCS -> LuceneIndexOptions.DOCS
                        IndexOptions.DOCS_AND_FREQS -> LuceneIndexOptions.DOCS_AND_FREQS
                        IndexOptions.DOCS_AND_FREQS_AND_POSITIONS -> LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS
                        IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS -> LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
                    }
                    LuceneFieldInfo(
                        fi.name,
                        fi.number,
                        fi.storeTermVector,
                        fi.omitNorms,
                        fi.storePayloads,
                        opts,
                        DocValuesType.NONE,
                        DocValuesSkipIndexType.NONE,
                        -1L,
                        emptyMap(),
                        0,
                        0,
                        0,
                        0,
                        VectorEncoding.FLOAT32,
                        VectorSimilarityFunction.EUCLIDEAN,
                        false,
                        false,
                    )
                }.toTypedArray(),
            )
            val lMergedSi = LuceneSegmentInfo(
                lVerifyDir,
                Version.LATEST,
                Version.LATEST,
                mergedSegName,
                mergedMaxDoc,
                false,
                false,
                lStCodec,
                emptyMap(),
                mergedId,
                emptyMap(),
                null,
            )
            val lReadState = LuceneSegmentReadState(
                lVerifyDir,
                lMergedSi,
                lMergedInfos,
                LuceneIOContext.DEFAULT,
                mergedSuffix,
            )

            LuceneSTUniformSplitPostingsFormat(4, 1, null, null, false).fieldsProducer(lReadState).use { lMergedProducer ->
                lMergedProducer.checkIntegrity()

                // Deleted doc d1 ("onlyzero" in title, "dropme" in body) must be absent; remaining shared terms + payloads match
                val lTitle = assertNotNull(lMergedProducer.terms("title")).iterator()
                val titleTerms = ArrayList<String>()
                while (true) {
                    val t = lTitle.next() ?: break
                    titleTerms.add(t.utf8ToString())
                }
                assertEquals(listOf("alpha", "gamma", "omega", "shared"), titleTerms)

                val lBody = assertNotNull(lMergedProducer.terms("body")).iterator()
                val bodyTerms = ArrayList<String>()
                while (true) {
                    val t = lBody.next() ?: break
                    bodyTerms.add(t.utf8ToString())
                }
                assertEquals(listOf("alpha", "beta", "gamma", "shared"), bodyTerms)

                // Check docs, positions, and payloads for "shared" across "title" and "body"
                assertEquals(true, lTitle.seekExact(LuceneBytesRef("shared")))
                val peTitle = lTitle.postings(null, LucenePostingsEnum.ALL.toInt())
                assertEquals(0, peTitle.nextDoc())
                assertEquals(0, peTitle.nextPosition())
                val titlePayload0 = peTitle.getPayload()!!
                assertContentEquals("p:title:shared".encodeToByteArray(), titlePayload0.bytes.copyOfRange(titlePayload0.offset, titlePayload0.offset + titlePayload0.length))
                assertEquals(1, peTitle.nextDoc())
                assertEquals(0, peTitle.nextPosition())
                val titlePayload1 = peTitle.getPayload()!!
                assertContentEquals("p:title:shared".encodeToByteArray(), titlePayload1.bytes.copyOfRange(titlePayload1.offset, titlePayload1.offset + titlePayload1.length))
                assertEquals(org.apache.lucene.search.DocIdSetIterator.NO_MORE_DOCS, peTitle.nextDoc())

                assertEquals(true, lBody.seekExact(LuceneBytesRef("shared")))
                val peBody = lBody.postings(null, LucenePostingsEnum.ALL.toInt())
                assertEquals(0, peBody.nextDoc())
                assertEquals(2, peBody.nextDoc())
                assertEquals(0, peBody.nextPosition())
                val bodyPayload2 = peBody.getPayload()!!
                assertContentEquals("p:body:shared".encodeToByteArray(), bodyPayload2.bytes.copyOfRange(bodyPayload2.offset, bodyPayload2.offset + bodyPayload2.length))
                assertEquals(org.apache.lucene.search.DocIdSetIterator.NO_MORE_DOCS, peBody.nextDoc())
            }
            lVerifyDir.close()
        }
        lSrcDir.close()
    }
}
