package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.CodecReader
import com.oddlyclever.kucene.store.index.DirectoryReader
import com.oddlyclever.kucene.store.index.FilterCodecReader
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StoredField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** `IndexWriter.addIndexes` copies the same documents into the same segments as Lucene 10.6's, from readers or directories. */
class LuceneAddIndexesReadersParityTest {
    private fun ids(dir: org.apache.lucene.store.Directory) = org.apache.lucene.index.DirectoryReader.open(dir).use { r ->
        r.leaves().map { leaf ->
            val reader = leaf.reader()
            (0 until reader.maxDoc()).filter { reader.liveDocs?.get(it) != false }.map { reader.storedFields().document(it).get("id") }
        }
    }

    private fun copy(k: ByteArrayDirectory) = ByteBuffersDirectory().also { l ->
        for (name in k.listAll()) {
            if (name == "write.lock") continue
            val bytes = k.openInput(name).use { ByteArray(it.length.toInt()).also { b -> it.readBytes(b, 0, b.size) } }
            l.createOutput(name, org.apache.lucene.store.IOContext.DEFAULT).use { it.writeBytes(bytes, bytes.size) }
        }
    }

    @Test
    fun readersMergeIntoOneSegmentLikeLucene() {
        // A source index with three segments and some deletes, written by Lucene and read by both.
        val src = ByteBuffersDirectory()
        org.apache.lucene.index.IndexWriter(src, org.apache.lucene.index.IndexWriterConfig().setMaxBufferedDocs(4).setMergePolicy(org.apache.lucene.index.NoMergePolicy.INSTANCE)).use { w ->
            for (i in 0 until 12) w.addDocument(Document().apply { add(StringField("id", "$i", Field.Store.NO)); add(StoredField("id", "$i")) })
            w.deleteDocuments(LTerm("id", "2"), LTerm("id", "9"))
        }
        val kSrc = ByteArrayDirectory()
        for (name in src.listAll()) {
            val bytes = src.openInput(name, org.apache.lucene.store.IOContext.DEFAULT).use { ByteArray(it.length().toInt()).also { b -> it.readBytes(b, 0, b.size) } }
            kSrc.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }

        // Lucene: add the source's leaves, the second one with every other document filtered out.
        val l = ByteBuffersDirectory()
        org.apache.lucene.index.DirectoryReader.open(src).use { r ->
            val leaves = r.leaves().map { it.reader() as org.apache.lucene.index.CodecReader }
            val filtered = object : org.apache.lucene.index.FilterCodecReader(leaves[1]) {
                private val base = leaves[1].liveDocs
                override fun getLiveDocs(): org.apache.lucene.util.Bits = object : org.apache.lucene.util.Bits {
                    override fun get(index: Int) = index % 2 == 0 && (base == null || base.get(index))
                    override fun length() = maxDoc()
                }
                override fun numDocs() = (0 until maxDoc()).count { liveDocs.get(it) }
                override fun getCoreCacheHelper() = null
                override fun getReaderCacheHelper() = null
            }
            org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig()).use { w ->
                w.addIndexes(leaves[0], filtered, leaves[2])
                w.commit()
            }
        }

        // Kucene: the same, through the Lucene-shaped wrapper.
        val k = ByteArrayDirectory()
        DirectoryReader.open(kSrc).use { r ->
            val leaves = r.leaves().map { it.reader as CodecReader }
            val second = leaves[1]
            val filtered = object : FilterCodecReader(second) {
                private val base = second.liveDocs
                override val liveDocs: Bits = object : Bits {
                    override val length: Int get() = second.maxDoc
                    override fun get(index: Int) = index % 2 == 0 && (base == null || base.get(index))
                }
                override val numDocs: Int get() = (0 until maxDoc).count { liveDocs.get(it) }
            }
            IndexWriter(k, IndexWriterConfig()).use { w ->
                w.addIndexes(leaves[0], filtered, leaves[2])
                w.commit()
            }
        }
        assertEquals(ids(l), ids(copy(k)))
        assertEquals(1, ids(copy(k)).size)
    }

    private fun shape(dir: org.apache.lucene.store.Directory) = org.apache.lucene.index.DirectoryReader.open(dir).use { r ->
        r.leaves().map { leaf ->
            val reader = leaf.reader()
            reader.maxDoc() to (0 until reader.maxDoc()).filter { reader.liveDocs?.get(it) != false }.map { reader.storedFields().document(it).get("id") }
        }
    }

    @Test
    fun directoriesKeepTheirSegmentsLikeLucene() {
        val srcs = List(2) { n ->
            ByteBuffersDirectory().also { src ->
                org.apache.lucene.index.IndexWriter(src, org.apache.lucene.index.IndexWriterConfig().setMaxBufferedDocs(3).setMergePolicy(org.apache.lucene.index.NoMergePolicy.INSTANCE)).use { w ->
                    for (i in 0 until 7) w.addDocument(Document().apply { add(StringField("id", "$n-$i", Field.Store.NO)); add(StoredField("id", "$n-$i")) })
                    w.deleteDocuments(LTerm("id", "$n-1"), LTerm("id", "$n-5"))
                }
            }
        }
        val kSrcs = srcs.map { src ->
            ByteArrayDirectory().also { k ->
                for (name in src.listAll()) {
                    val bytes = src.openInput(name, org.apache.lucene.store.IOContext.DEFAULT).use { ByteArray(it.length().toInt()).also { b -> it.readBytes(b, 0, b.size) } }
                    k.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
                }
            }
        }
        val l = ByteBuffersDirectory()
        org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig().setMergePolicy(org.apache.lucene.index.NoMergePolicy.INSTANCE)).use { w ->
            w.addIndexes(*srcs.toTypedArray())
            w.commit()
        }
        val k = ByteArrayDirectory()
        IndexWriter(k, IndexWriterConfig().setMergePolicy(NoMergePolicy.INSTANCE)).use { w ->
            w.addIndexes(*kSrcs.toTypedArray())
            w.commit()
        }
        assertEquals(shape(l), shape(copy(k)))
    }
}
