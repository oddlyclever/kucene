package com.oddlyclever.kucene.compat.lucene

import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.TermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneCompoundCompatibilityTest {
    private fun index(compound: Boolean): ByteBuffersDirectory {
        val dir = ByteBuffersDirectory()
        IndexWriter(dir, IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(compound)).use { writer ->
            for (i in 0 until 200) {
                writer.addDocument(Document().apply {
                    add(StringField("id", "d$i", Field.Store.YES))
                    add(TextField("body", "socket timeout $i", Field.Store.NO))
                })
            }
            writer.commit()
        }
        return dir
    }

    @Test
    fun kuceneReadsInnerFilesOfLuceneCompoundSegments() {
        val lucene = index(compound = true)
        val kucene = lucene.toKucene()
        val segment = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader).segments.single().info
        assertTrue(segment.isCompoundFile)
        Lucene90CompoundFormat.open(kucene, segment).use { cfs ->
            val fieldInfos = Lucene94FieldInfosFormat.read(cfs, segment)
            assertEquals(setOf("id", "body"), fieldInfos.map { it.name }.toSet())
            val norms = Lucene90NormsFormat.read(cfs, segment)
            assertEquals(200, norms.getValue(fieldInfos["body"]!!.number).docs.size)
            for (name in cfs.listAll()) cfs.openInput(name).use { CodecUtil.checksumEntireFile(it) }
        }
    }

    @Test
    fun luceneOpensSegmentsKuceneCompounds() {
        val lucene = index(compound = false)
        val kucene = lucene.toKucene()
        val infos = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader)
        val commit = infos.segments.single()
        val si = commit.info
        val inner = si.files.filterNot { it.endsWith(".si") }.toSet()
        Lucene90CompoundFormat.write(kucene, si.copy(files = inner))
        for (file in inner) kucene.deleteFile(file)
        kucene.deleteFile("${si.name}.si")
        val compound = si.copy(isCompoundFile = true, files = setOf("${si.name}.cfs", "${si.name}.cfe", "${si.name}.si"))
        Lucene99SegmentInfoFormat.write(kucene, compound)
        infos.segments[0] = SegmentCommitInfo(compound, id = commit.id)
        infos.version++
        infos.commit(kucene, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)

        val target = ByteBuffersDirectory()
        kucene.copyInto(target)
        DirectoryReader.open(target).use { reader ->
            assertEquals(200, reader.numDocs())
            assertEquals(1, IndexSearcher(reader).search(TermQuery(Term("id", "d42")), 5).totalHits.value())
            assertEquals(200, IndexSearcher(reader).search(TermQuery(Term("body", "timeout")), 5).totalHits.value())
        }
    }
}
