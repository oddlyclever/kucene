package com.oddlyclever.kucene

import org.apache.lucene.index.FieldInfos as LuceneFieldInfos
import org.apache.lucene.index.FieldInvertState as LuceneFieldInvertState
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import org.apache.lucene.index.LeafMetaData as LuceneLeafMetaData
import org.apache.lucene.util.Version as LuceneVersion
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneIndexCoreApisParityTest {
    @Test
    fun testLeafMetaDataAndFieldInvertStateParity() {
        val lMeta = LuceneLeafMetaData(10, LuceneVersion.LATEST, null, false)
        val kMeta = LeafMetaData(10, com.oddlyclever.kucene.store.Version.LATEST, null, false)
        assertEquals(lMeta.createdVersionMajor(), kMeta.createdVersionMajor)
        assertEquals(lMeta.minVersion().toString(), kMeta.minVersion.toString())
        assertEquals(lMeta.hasBlocks(), kMeta.hasBlocks)

        val lState = LuceneFieldInvertState(10, "body", LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS, 3, 5, 1, 20, 2, 4)
        val kState = FieldInvertState(10, "body", com.oddlyclever.kucene.store.index.IndexOptions.DOCS_AND_FREQS_AND_POSITIONS, 3, 5, 1, 20, 2, 4)
        assertEquals(lState.getLength(), kState.getLength())
        assertEquals(lState.getNumOverlap(), kState.getNumOverlap())
        assertEquals(lState.getMaxTermFrequency(), kState.getMaxTermFrequency())
        assertEquals(lState.getUniqueTermCount(), kState.getUniqueTermCount())
        assertEquals(lState.getOffset(), kState.getOffset())
        assertEquals(lState.getPosition(), kState.getPosition())
    }
}
