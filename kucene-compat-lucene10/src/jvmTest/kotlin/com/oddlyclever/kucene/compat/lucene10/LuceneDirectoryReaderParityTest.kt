package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.DirectoryReader
import com.oddlyclever.kucene.store.index.NoDeletionPolicy
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** `DirectoryReader.open` / `openIfChanged` / `isCurrent` / `listCommits` behave as Lucene 10.6's. */
class LuceneDirectoryReaderParityTest {
    private fun lDoc(i: Int) = Document().apply { add(StringField("id", "$i", Field.Store.NO)) }
    private fun kDoc(i: Int) = Lucene10Document(listOf(IndexableField.Indexed.keyword("id", "$i")))

    @Test
    fun nearRealTimeAndCommitReadersMatchLucene() {
        val l = ByteBuffersDirectory()
        val k = ByteArrayDirectory()
        val lw = org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig().setIndexDeletionPolicy(org.apache.lucene.index.NoDeletionPolicy.INSTANCE))
        val kw = IndexWriter(k, IndexWriterConfig().setIndexDeletionPolicy(NoDeletionPolicy.INSTANCE))
        for (i in 0 until 5) { lw.addDocument(lDoc(i)); kw.addDocument(kDoc(i)) }
        lw.commit(); kw.commit()

        // Reader over the commit.
        var lr = org.apache.lucene.index.DirectoryReader.open(l)
        var kr = DirectoryReader.open(k)
        assertEquals(lr.numDocs(), kr.numDocs)
        assertEquals(lr.isCurrent, kr.isCurrent())
        assertEquals(org.apache.lucene.index.DirectoryReader.openIfChanged(lr) == null, DirectoryReader.openIfChanged(kr) == null)

        // A new commit makes it stale; openIfChanged moves to it.
        for (i in 5 until 8) { lw.addDocument(lDoc(i)); kw.addDocument(kDoc(i)) }
        lw.commit(); kw.commit()
        assertEquals(lr.isCurrent, kr.isCurrent())
        val lr2 = org.apache.lucene.index.DirectoryReader.openIfChanged(lr)!!
        val kr2 = DirectoryReader.openIfChanged(kr)!!
        assertEquals(lr2.numDocs(), kr2.numDocs)
        lr.close(); kr.close(); lr = lr2; kr = kr2

        // Near-real-time readers see uncommitted changes, and go stale on the next change.
        var lnrt = org.apache.lucene.index.DirectoryReader.open(lw)
        var knrt = DirectoryReader.open(kw)
        assertEquals(lnrt.numDocs(), knrt.numDocs)
        assertEquals(lnrt.isCurrent, knrt.isCurrent())
        lw.deleteDocuments(LTerm("id", "2")); kw.deleteDocuments(Term("id", "2"))
        lw.addDocument(lDoc(9)); kw.addDocument(kDoc(9))
        assertEquals(lnrt.isCurrent, knrt.isCurrent())
        val lnrt2 = org.apache.lucene.index.DirectoryReader.openIfChanged(lnrt, lw)!!
        val knrt2 = DirectoryReader.openIfChanged(knrt, kw)!!
        assertEquals(lnrt2.numDocs(), knrt2.numDocs)
        assertEquals(lnrt2.maxDoc(), knrt2.maxDoc)
        assertEquals(org.apache.lucene.index.DirectoryReader.openIfChanged(lnrt2, lw) == null, DirectoryReader.openIfChanged(knrt2, kw) == null)
        lnrt.close(); knrt.close(); lnrt2.close(); knrt2.close()

        // Every commit is listed, and each opens with its own documents.
        val lCommits = org.apache.lucene.index.DirectoryReader.listCommits(l)
        val kCommits = DirectoryReader.listCommits(k)
        assertEquals(lCommits.map { it.generation }, kCommits.map { it.getGeneration() })
        for ((lc, kc) in lCommits.zip(kCommits)) {
            org.apache.lucene.index.DirectoryReader.open(lc).use { a -> DirectoryReader.open(kc).use { b -> assertEquals(a.numDocs(), b.numDocs) } }
        }
        assertEquals(org.apache.lucene.index.DirectoryReader.openIfChanged(lr, lCommits.first()) == null, DirectoryReader.openIfChanged(kr, kCommits.first()) == null)
        lr.close(); kr.close(); lw.close(); kw.close()
    }

    @Test
    fun readerAndSearcherManagersRefreshLikeLucene() {
        val l = ByteBuffersDirectory()
        val k = ByteArrayDirectory()
        val lw = org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig())
        val kw = IndexWriter(k, IndexWriterConfig())
        val lrm = org.apache.lucene.index.ReaderManager(lw)
        val krm = ReaderManager(kw)
        val lsm = org.apache.lucene.search.SearcherManager(lw, null)
        val ksm = SearcherManager(kw)
        for (round in 0 until 3) {
            for (i in 0 until 4) { lw.addDocument(lDoc(round * 10 + i)); kw.addDocument(kDoc(round * 10 + i)) }
            if (round == 1) { lw.deleteDocuments(LTerm("id", "0")); kw.deleteDocuments(Term("id", "0")) }
            assertEquals(lrm.maybeRefresh(), krm.maybeRefresh())
            assertEquals(lsm.maybeRefresh(), ksm.maybeRefresh())
            val a = lrm.acquire(); val b = krm.acquire()
            assertEquals(a.numDocs(), b.numDocs)
            lrm.release(a); krm.release(b)
            val sa = lsm.acquire(); val sb = ksm.acquire()
            assertEquals(sa.indexReader.numDocs(), sb.reader.numDocs)
            lsm.release(sa); ksm.release(sb)
        }
        lrm.close(); krm.close(); lsm.close(); ksm.close(); lw.close(); kw.close()
    }
}
