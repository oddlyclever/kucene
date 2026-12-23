package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.SegmentInfos as LuceneSegmentInfos
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.TermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneSegmentInfosCompatibilityTest {

    private fun luceneIndex(compound: Boolean): ByteBuffersDirectory {
        val dir = ByteBuffersDirectory()
        val config = IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(compound)
        IndexWriter(dir, config).use { writer ->
            for (batch in 0 until 2) {
                for (i in 0 until 5) {
                    writer.addDocument(
                        Document().apply {
                            add(StringField("id", "doc-$batch-$i", Field.Store.YES))
                            add(TextField("body", "socket timeout number $i", Field.Store.NO))
                        },
                    )
                }
                writer.commit()
            }
            writer.deleteDocuments(Term("id", "doc-0-1"))
            writer.setLiveCommitData(mapOf("source" to "test").entries)
            writer.commit()
        }
        return dir
    }

    @Test
    fun kuceneReadsLuceneCommitsAndSegmentInfos() {
        for (compound in listOf(false, true)) {
            val lucene = luceneIndex(compound)
            val expected = LuceneSegmentInfos.readLatestCommit(lucene)
            val infos = SegmentInfos.readLatestCommit(lucene.toKucene(), lucene10SegmentInfoReader)

            assertEquals(expected.generation, infos.generation)
            assertEquals(expected.version, infos.version)
            assertEquals(expected.counter, infos.counter)
            assertEquals(expected.indexCreatedVersionMajor, infos.indexCreatedVersionMajor)
            assertEquals(expected.userData, infos.userData)
            assertEquals(expected.size(), infos.segments.size)
            for ((l, k) in expected.zip(infos.segments)) {
                assertEquals(l.info.name, k.info.name)
                assertContentEquals(l.info.id, k.info.id)
                assertEquals(l.info.codec.name, k.info.codecName)
                assertEquals(l.info.maxDoc(), k.info.maxDoc)
                assertEquals(l.info.useCompoundFile, k.info.isCompoundFile)
                assertEquals(l.info.files(), k.info.files)
                assertEquals(l.info.diagnostics, k.info.diagnostics)
                assertEquals(l.info.attributes, k.info.attributes)
                assertEquals(l.info.version.toString(), k.info.version.toString())
                assertEquals(l.delCount, k.delCount)
                assertEquals(l.delGen, k.delGen)
                assertContentEquals(l.id, k.id)
            }
        }
    }

    @Test
    fun luceneOpensCommitsKuceneWrites() {
        for ((format, writer) in listOf(
            SegmentInfos.VERSION_10_6 to LuceneVersion.LUCENE_10_6_0,
            SegmentInfos.VERSION_86 to LuceneVersion(10, 5, 0),
        )) {
            val lucene = luceneIndex(compound = true)
            val kucene = lucene.toKucene()
            val infos = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader)
            val previousGeneration = infos.generation
            infos.version++
            infos.userData = mapOf("written-by" to "kucene")
            val committed = infos.commit(kucene, format, writer)
            assertEquals("segments_" + (previousGeneration + 1).toString(36), committed)
            assertTrue(kucene.listAll().none { it.startsWith("pending_") })

            kucene.copyInto(lucene)
            val reread = LuceneSegmentInfos.readLatestCommit(lucene)
            assertEquals(previousGeneration + 1, reread.generation)
            assertEquals(mapOf("written-by" to "kucene"), reread.userData)
            assertEquals(writer.toString(), reread.commitLuceneVersion.toString())
            DirectoryReader.open(lucene).use { reader ->
                assertEquals(9, reader.numDocs())
                val hits = IndexSearcher(reader).search(TermQuery(Term("body", "timeout")), 20)
                assertEquals(9, hits.totalHits.value())
            }
        }
    }

    @Test
    fun emptyCommitRoundTripsThroughLucene() {
        val kucene = ByteArrayDirectory()
        val infos = SegmentInfos(indexCreatedVersionMajor = 10)
        infos.commit(kucene, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
        val lucene = ByteBuffersDirectory()
        kucene.copyInto(lucene)
        val reread = LuceneSegmentInfos.readLatestCommit(lucene)
        assertEquals(0, reread.size())
        assertEquals(10, reread.indexCreatedVersionMajor)
        DirectoryReader.open(lucene).use { assertEquals(0, it.numDocs()) }
    }

    @Test
    fun segmentInfoFileIsByteIdenticalAfterRewrite() {
        val lucene = luceneIndex(compound = false)
        val kucene = lucene.toKucene()
        val infos = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader)
        val si = infos.segments.first().info
        val original = kucene.toByteArray("${si.name}.si")
        kucene.deleteFile("${si.name}.si")
        Lucene99SegmentInfoFormat.write(kucene, si)
        assertContentEquals(original, kucene.toByteArray("${si.name}.si"))
    }
}
