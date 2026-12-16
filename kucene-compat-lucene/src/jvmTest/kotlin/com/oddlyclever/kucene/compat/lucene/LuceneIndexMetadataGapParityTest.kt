package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import org.apache.lucene.index.CorruptIndexException as LuceneCorruptIndexException
import org.apache.lucene.index.FieldInfo as LuceneFieldInfo
import org.apache.lucene.index.FieldInfos as LuceneFieldInfos
import org.apache.lucene.index.IndexFileNames as LuceneIndexFileNames
import org.apache.lucene.index.IndexFormatTooNewException as LuceneIndexFormatTooNewException
import org.apache.lucene.index.IndexFormatTooOldException as LuceneIndexFormatTooOldException
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import org.apache.lucene.index.SegmentCommitInfo as LuceneSegmentCommitInfo
import org.apache.lucene.index.SegmentInfo as LuceneSegmentInfo
import org.apache.lucene.index.SegmentInfos as LuceneSegmentInfos
import org.apache.lucene.index.DocValuesSkipIndexType as LuceneDocValuesSkipIndexType
import org.apache.lucene.index.DocValuesType as LuceneDocValuesType
import org.apache.lucene.index.VectorEncoding as LuceneVectorEncoding
import org.apache.lucene.index.VectorSimilarityFunction as LuceneVectorSimilarityFunction
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.Version as LuceneUtilVersion
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneIndexMetadataGapParityTest {
    @Test
    fun indexFileNamesExceptionsAndFieldInfosMatchLucene106() {
        val names = listOf("_0.si", "_3_1a.liv", "segments_2", "_0_Lucene90_0.tim", "_4.cfe")
        for (f in names) {
            assertEquals(LuceneIndexFileNames.getExtension(f), IndexFileNames.getExtension(f))
            assertEquals(LuceneIndexFileNames.stripExtension(f), IndexFileNames.stripExtension(f))
            assertEquals(LuceneIndexFileNames.stripSegmentName(f), IndexFileNames.stripSegmentName(f))
            assertEquals(LuceneIndexFileNames.matchesExtension(f, "liv"), IndexFileNames.matchesExtension(f, "liv"))
            if (f.startsWith("_")) {
                assertEquals(LuceneIndexFileNames.parseGeneration(f), IndexFileNames.parseGeneration(f))
            }
        }
        assertEquals(
            LuceneIndexFileNames.getExtension("_0.si"),
            IndexFileNames.getExtension("_0.si"),
        )
        assertEquals(
            LuceneSegmentInfos.getLastCommitSegmentsFileName(names.toTypedArray()),
            SegmentInfos.getLastCommitSegmentsFileName(names),
        )

        val lCorrupt = LuceneCorruptIndexException("bad frame", "seg_0.fdx")
        val kCorrupt = CorruptIndexException("bad frame", "seg_0.fdx")
        assertEquals(lCorrupt.originalMessage, kCorrupt.getOriginalMessage())
        assertEquals(lCorrupt.resourceDescription, kCorrupt.getResourceDescription())

        val lOld = LuceneIndexFormatTooOldException("seg.si", 3, 5, 10)
        val kOld = IndexFormatTooOldException("seg.si", 3, 5, 10)
        assertEquals(lOld.version, kOld.getVersion())
        assertEquals(lOld.minVersion, kOld.getMinVersion())
        assertEquals(lOld.maxVersion, kOld.getMaxVersion())
        assertEquals(lOld.resourceDescription, kOld.getResourceDescription())

        val lNew = LuceneIndexFormatTooNewException("seg.si", 99, 1, 10)
        val kNew = IndexFormatTooNewException("seg.si", 99, 1, 10)
        assertEquals(lNew.version, kNew.getVersion())
        assertEquals(lNew.minVersion, kNew.getMinVersion())
        assertEquals(lNew.maxVersion, kNew.getMaxVersion())

        for ((kOpt, lOpt) in listOf(
            IndexOptions.None to LuceneIndexOptions.NONE,
            IndexOptions.Docs to LuceneIndexOptions.DOCS,
            IndexOptions.DocsAndFreqs to LuceneIndexOptions.DOCS_AND_FREQS,
            IndexOptions.DocsAndFreqsAndPositions to LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS,
            IndexOptions.DocsAndFreqsAndPositionsAndOffsets to LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS,
            IndexOptions.DocsAndCustomFreqs to LuceneIndexOptions.DOCS_AND_CUSTOM_FREQS,
        )) {
            assertEquals(lOpt.subsumes(LuceneIndexOptions.DOCS_AND_FREQS), kOpt.subsumes(IndexOptions.DocsAndFreqs))
        }

        val lFi = LuceneFieldInfo(
            "title", 0, false, false, false,
            LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS,
            LuceneDocValuesType.NONE, LuceneDocValuesSkipIndexType.NONE, -1L,
            emptyMap(), 0, 0, 0, 0,
            LuceneVectorEncoding.FLOAT32, LuceneVectorSimilarityFunction.EUCLIDEAN,
            false, false,
        )
        val kFi = FieldInfo("title", 0, indexOptions = IndexOptions.DocsAndFreqsAndPositions)
        assertEquals(lFi.fieldNumber, kFi.getFieldNumber())
        assertEquals(lFi.hasPayloads(), kFi.hasPayloads())
        assertEquals(lFi.hasTermVectors(), kFi.hasTermVectors())
        assertEquals(lFi.hasVectorValues(), kFi.hasVectorValues())
        assertEquals(lFi.isTermDocField(), kFi.isTermDocField())

        val lInfos = LuceneFieldInfos(arrayOf(lFi))
        val kInfos = FieldInfos(listOf(kFi))
        assertEquals(lInfos.hasFreq(), kInfos.hasFreq())
        assertEquals(lInfos.hasPostings(), kInfos.hasPostings())
        assertEquals(lInfos.hasProx(), kInfos.hasProx())
        assertEquals(lInfos.hasOffsets(), kInfos.hasOffsets())
        assertEquals(lInfos.hasNorms(), kInfos.hasNorms())
        assertEquals(lInfos.hasDocValues(), kInfos.hasDocValues())
        assertEquals(lInfos.hasPointValues(), kInfos.hasPointValues())
        assertEquals(lInfos.hasVectorValues(), kInfos.hasVectorValues())

        val segId = ByteArray(16) { 5 }
        val lSi = LuceneSegmentInfo(
            ByteBuffersDirectory(), LuceneUtilVersion.LATEST, LuceneUtilVersion.LATEST,
            "_0", 4, false, false, null, emptyMap(), segId, emptyMap(), null,
        )
        val kSi = SegmentInfo("_0", segId, LuceneVersion.LUCENE_10_6_0, LuceneVersion.LUCENE_10_6_0, 4, false)
        val lSci = LuceneSegmentCommitInfo(lSi, 1, 0, 2L, 3L, 4L, segId)
        val kSci = SegmentCommitInfo(kSi, 1, 0, 2L, 3L, 4L, segId)
        assertEquals(lSci.nextDelGen, kSci.getNextDelGen())
        assertEquals(lSci.nextFieldInfosGen, kSci.getNextFieldInfosGen())
        assertEquals(lSci.nextDocValuesGen, kSci.getNextDocValuesGen())
        assertEquals(lSci.hasDeletions(), kSci.hasDeletions())
        assertEquals(lSci.hasFieldUpdates(), kSci.hasFieldUpdates())
    }
}
