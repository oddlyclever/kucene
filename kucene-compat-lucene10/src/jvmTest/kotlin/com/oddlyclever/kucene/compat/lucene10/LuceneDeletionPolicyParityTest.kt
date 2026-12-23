package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.index.IndexDeletionPolicy
import com.oddlyclever.kucene.store.index.KeepOnlyLastCommitDeletionPolicy
import com.oddlyclever.kucene.store.index.NoDeletionPolicy
import com.oddlyclever.kucene.store.index.PersistentSnapshotDeletionPolicy
import com.oddlyclever.kucene.store.index.SnapshotDeletionPolicy
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * The writer honours its `IndexDeletionPolicy` as Lucene 10.6's `IndexFileDeleter` does, and `PersistentSnapshotDeletionPolicy`
 * writes and reads Lucene's `snapshots_N` files byte for byte.
 */
class LuceneDeletionPolicyParityTest {
    private fun luceneDoc(i: Int) = Document().apply { add(StringField("id", "$i", Field.Store.NO)) }
    private fun kuceneDoc(i: Int) = Lucene10Document(listOf(IndexableField.Indexed.keyword("id", "$i")))

    private fun luceneGens(dir: org.apache.lucene.store.Directory) = DirectoryReader.listCommits(dir).map { it.generation }
    private fun kuceneGens(dir: Directory) = Lucene10IndexReader.listCommits(dir).map { it.getGeneration() }

    private fun bytes(dir: Directory, name: String) = dir.openInput(name).use { ByteArray(it.length.toInt()).also { b -> it.readBytes(b, 0, b.size) } }
    private fun bytes(dir: org.apache.lucene.store.Directory, name: String) =
        dir.openInput(name, IOContext.DEFAULT).use { ByteArray(it.length().toInt()).also { b -> it.readBytes(b, 0, b.size) } }

    /** Runs three commits under [policy], calling [between] after the first. */
    private fun luceneRun(dir: org.apache.lucene.store.Directory, policy: org.apache.lucene.index.IndexDeletionPolicy, between: () -> Unit = {}) {
        org.apache.lucene.index.IndexWriter(dir, org.apache.lucene.index.IndexWriterConfig().setIndexDeletionPolicy(policy)).use { w ->
            for (c in 0 until 3) {
                w.addDocument(luceneDoc(c))
                w.commit()
                if (c == 0) between()
            }
        }
    }

    private fun kuceneRun(dir: Directory, policy: IndexDeletionPolicy, between: () -> Unit = {}) {
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(deletionPolicy = policy)).use { w ->
            for (c in 0 until 3) {
                w.addDocument(kuceneDoc(c))
                w.commit()
                if (c == 0) between()
            }
        }
    }

    @Test
    fun keepOnlyLastAndNoDeletionKeepTheSameCommits() {
        val l1 = ByteBuffersDirectory()
        luceneRun(l1, org.apache.lucene.index.KeepOnlyLastCommitDeletionPolicy())
        val k1 = ByteArrayDirectory()
        kuceneRun(k1, KeepOnlyLastCommitDeletionPolicy())
        assertEquals(luceneGens(l1), kuceneGens(k1))

        val l2 = ByteBuffersDirectory()
        luceneRun(l2, org.apache.lucene.index.NoDeletionPolicy.INSTANCE)
        val k2 = ByteArrayDirectory()
        kuceneRun(k2, NoDeletionPolicy.INSTANCE)
        assertEquals(luceneGens(l2), kuceneGens(k2))
        assertEquals(3, kuceneGens(k2).size)

        // Reopening under KeepOnlyLast deletes the older commits at startup, as Lucene's IndexFileDeleter does.
        org.apache.lucene.index.IndexWriter(l2, org.apache.lucene.index.IndexWriterConfig()).close()
        Lucene10IndexWriter(k2).close()
        assertEquals(luceneGens(l2), kuceneGens(k2))
    }

    @Test
    fun snapshotsKeepTheirCommitAndReleaseFreesIt() {
        val l = ByteBuffersDirectory()
        val lp = org.apache.lucene.index.SnapshotDeletionPolicy(org.apache.lucene.index.KeepOnlyLastCommitDeletionPolicy())
        var lSnap: org.apache.lucene.index.IndexCommit? = null
        luceneRun(l, lp) { lSnap = lp.snapshot() }
        val k = ByteArrayDirectory()
        val kp = SnapshotDeletionPolicy(KeepOnlyLastCommitDeletionPolicy())
        var kSnap: com.oddlyclever.kucene.store.index.IndexCommit? = null
        kuceneRun(k, kp) { kSnap = kp.snapshot() }
        assertEquals(luceneGens(l), kuceneGens(k))
        assertEquals(lSnap!!.generation, kSnap!!.getGeneration())
        assertEquals(lp.snapshotCount, kp.getSnapshotCount())
        // The snapshotted commit opens with its own documents.
        assertEquals(DirectoryReader.open(lSnap).use { it.numDocs() }, Lucene10IndexReader.open(kSnap!!, 9).use { it.numDocs })

        // Release, then one more commit: only the last commit remains.
        org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig().setIndexDeletionPolicy(lp)).use { w ->
            lp.release(lSnap)
            w.addDocument(luceneDoc(9))
            w.commit()
        }
        Lucene10IndexWriter(k, Lucene10IndexWriterConfig(deletionPolicy = kp)).use { w ->
            kp.release(kSnap!!)
            w.addDocument(kuceneDoc(9))
            w.commit()
        }
        assertEquals(luceneGens(l), kuceneGens(k))
    }

    @Test
    fun unusedSnapshotPolicyRefusesLikeLucene() {
        val lucene = runCatching { org.apache.lucene.index.SnapshotDeletionPolicy(org.apache.lucene.index.KeepOnlyLastCommitDeletionPolicy()).snapshot() }.exceptionOrNull()
        val kucene = runCatching { SnapshotDeletionPolicy(KeepOnlyLastCommitDeletionPolicy()).snapshot() }.exceptionOrNull()
        assertEquals(lucene!!::class.simpleName, kucene!!::class.simpleName)
        assertEquals(lucene.message, kucene.message)
    }

    @Test
    fun persistentSnapshotsMatchLuceneOnDiskAndAcrossImplementations() {
        val l = ByteBuffersDirectory()
        val lp = org.apache.lucene.index.PersistentSnapshotDeletionPolicy(org.apache.lucene.index.KeepOnlyLastCommitDeletionPolicy(), l)
        luceneRun(l, lp) { lp.snapshot() }
        val k = ByteArrayDirectory()
        val kp = PersistentSnapshotDeletionPolicy(KeepOnlyLastCommitDeletionPolicy(), k)
        kuceneRun(k, kp) { kp.snapshot() }
        assertEquals(lp.lastSaveFile, kp.getLastSaveFile())
        assertContentEquals(bytes(l, lp.lastSaveFile), bytes(k, kp.getLastSaveFile()!!))
        assertEquals(luceneGens(l), kuceneGens(k))

        // Each side loads the other's snapshots file and keeps the pinned commit on reopen.
        val fromLucene = ByteArrayDirectory()
        for (name in l.listAll()) fromLucene.createOutput(name).use { it.writeBytes(bytes(l, name), 0, bytes(l, name).size) }
        val kLoaded = PersistentSnapshotDeletionPolicy(KeepOnlyLastCommitDeletionPolicy(), fromLucene)
        Lucene10IndexWriter(fromLucene, Lucene10IndexWriterConfig(deletionPolicy = kLoaded)).close()
        assertEquals(luceneGens(l), kuceneGens(fromLucene))
        assertEquals(lp.snapshotCount, kLoaded.getSnapshotCount())

        val fromKucene = ByteBuffersDirectory()
        for (name in k.listAll()) fromKucene.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes(k, name), bytes(k, name).size) }
        val lLoaded = org.apache.lucene.index.PersistentSnapshotDeletionPolicy(org.apache.lucene.index.KeepOnlyLastCommitDeletionPolicy(), fromKucene)
        org.apache.lucene.index.IndexWriter(fromKucene, org.apache.lucene.index.IndexWriterConfig().setIndexDeletionPolicy(lLoaded)).close()
        assertEquals(kuceneGens(k), luceneGens(fromKucene))
        assertEquals(kp.getSnapshotCount(), lLoaded.snapshotCount)
    }
}
