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
import org.apache.lucene.search.DocIdSetIterator
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneNormsAndLiveDocsCompatibilityTest {
    private val lucene: ByteBuffersDirectory by lazy {
        val dir = ByteBuffersDirectory()
        IndexWriter(dir, IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(false)).use { writer ->
            for (i in 0 until 70_000) {
                writer.addDocument(
                    Document().apply {
                        add(StringField("id", "d$i", Field.Store.NO))
                        add(TextField("body", "word ".repeat(1 + i % 7), Field.Store.NO))
                        if (i % 100 == 0) add(TextField("few", "rare term here", Field.Store.NO))
                        if (i % 3 != 0) add(TextField("many", "common " .repeat(1 + i % 40), Field.Store.NO))
                        add(TextField("same", "constant", Field.Store.NO))
                    },
                )
            }
            writer.forceMerge(1)
            writer.commit()
            for (i in 0 until 70_000 step 997) writer.deleteDocuments(Term("id", "d$i"))
            writer.commit()
        }
        dir
    }

    @Test
    fun normsMatchLuceneAndRewriteByteIdentically() {
        val kucene = lucene.toKucene()
        val commit = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader).segments.single()
        val segment = commit.info
        val fieldInfos = Lucene94FieldInfosFormat.read(kucene, segment)
        val norms = Lucene90NormsFormat.read(kucene, segment)

        DirectoryReader.open(lucene).use { reader ->
            val leaf = reader.leaves().single().reader()
            for (name in listOf("body", "few", "many", "same")) {
                val expected = leaf.getNormValues(name)!!
                val field = norms.getValue(fieldInfos[name]!!.number)
                var i = 0
                var doc = expected.nextDoc()
                while (doc != DocIdSetIterator.NO_MORE_DOCS) {
                    assertEquals(doc, field.docs[i], "doc #$i of $name")
                    assertEquals(expected.longValue(), field.values[i], "norm of doc $doc in $name")
                    i++
                    doc = expected.nextDoc()
                }
                assertEquals(field.docs.size, i, "doc count of $name")
            }
        }

        val nvd = kucene.toByteArray("${segment.name}.nvd")
        val nvm = kucene.toByteArray("${segment.name}.nvm")
        kucene.deleteFile("${segment.name}.nvd")
        kucene.deleteFile("${segment.name}.nvm")
        Lucene90NormsFormat.write(kucene, segment, norms)
        assertContentEquals(nvm, kucene.toByteArray("${segment.name}.nvm"))
        assertContentEquals(nvd, kucene.toByteArray("${segment.name}.nvd"))
    }

    @Test
    fun liveDocsMatchLuceneAndRewriteByteIdentically() {
        val kucene = lucene.toKucene()
        val commit = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader).segments.single()
        val live = Lucene90LiveDocsFormat.read(kucene, commit)
        assertEquals(commit.delCount, live.deletedCount)
        DirectoryReader.open(lucene).use { reader ->
            val expected = reader.leaves().single().reader().liveDocs!!
            for (doc in 0 until live.maxDoc) assertEquals(expected.get(doc), live.isLive(doc), "doc $doc")
        }
        val name = IndexFileNames.fileNameFromGeneration(commit.info.name, "liv", commit.delGen)!!
        val original = kucene.toByteArray(name)
        kucene.deleteFile(name)
        Lucene90LiveDocsFormat.write(kucene, commit.info, live, commit.delGen)
        assertContentEquals(original, kucene.toByteArray(name))
    }
}
