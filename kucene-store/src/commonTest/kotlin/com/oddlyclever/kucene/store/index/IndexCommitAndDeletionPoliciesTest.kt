package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.InfoStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IndexCommitAndDeletionPoliciesTest {
    private class StubCommit(
        private val dir: Directory,
        private val gen: Long,
        private val segCount: Int = 1,
    ) : IndexCommit() {
        private var deleted = false
        override fun getSegmentsFileName(): String = "segments_$gen"
        override fun getFileNames(): Collection<String> = listOf(getSegmentsFileName())
        override fun getDirectory(): Directory = dir
        override fun delete() {
            deleted = true
        }
        override fun isDeleted(): Boolean = deleted
        override fun getSegmentCount(): Int = segCount
        override fun getGeneration(): Long = gen
        override fun getUserData(): Map<String, String> = mapOf("gen" to gen.toString())
    }

    @Test
    fun testDeletionPoliciesAndSnapshotPersistence() {
        val dir = ByteArrayDirectory()
        val c1 = StubCommit(dir, 1L)
        val c2 = StubCommit(dir, 2L)
        val c3 = StubCommit(dir, 3L)

        KeepOnlyLastCommitDeletionPolicy().onCommit(listOf(c1, c2, c3))
        assertTrue(c1.isDeleted())
        assertTrue(c2.isDeleted())
        assertFalse(c3.isDeleted())

        val k1 = StubCommit(dir, 1L)
        val k2 = StubCommit(dir, 2L)
        val k3 = StubCommit(dir, 3L)
        KeepLastNCommitsDeletionPolicy(2).onCommit(listOf(k1, k2, k3))
        assertTrue(k1.isDeleted())
        assertFalse(k2.isDeleted())
        assertFalse(k3.isDeleted())

        val n1 = StubCommit(dir, 1L)
        val n2 = StubCommit(dir, 2L)
        NoDeletionPolicy.INSTANCE.onCommit(listOf(n1, n2))
        assertFalse(n1.isDeleted())
        assertFalse(n2.isDeleted())

        val s1 = StubCommit(dir, 1L)
        val snap = PersistentSnapshotDeletionPolicy(KeepOnlyLastCommitDeletionPolicy(), dir)
        snap.onInit(listOf(s1))
        val pinned = snap.snapshot()
        assertEquals(1, snap.getSnapshotCount())
        assertNotNull(snap.getLastSaveFile())

        val s2 = StubCommit(dir, 2L)
        snap.onCommit(listOf(s1, s2))
        // s1 was pinned so KeepOnlyLastCommitDeletionPolicy could not delete it
        assertFalse(s1.isDeleted())

        // Reload persisted snapshot generation from Directory
        val reloaded = PersistentSnapshotDeletionPolicy(KeepOnlyLastCommitDeletionPolicy(), dir)
        assertEquals(1, reloaded.getSnapshotCount())
        // As in Lucene, a policy can release only once a writer has initialised it.
        assertFailsWith<IllegalStateException> { reloaded.release(pinned.getGeneration()) }
        reloaded.onInit(listOf(s1, s2))
        reloaded.release(pinned.getGeneration())
        assertEquals(0, reloaded.getSnapshotCount())
    }

    @Test
    fun testTwoPhaseCommitToolAndWarmer() {
        val log = ArrayList<String>()
        val good = object : TwoPhaseCommit {
            override fun prepareCommit(): Long {
                log += "prep1"
                return 1L
            }
            override fun commit(): Long {
                log += "commit1"
                return 1L
            }
            override fun rollback() {
                log += "roll1"
            }
        }
        val failing = object : TwoPhaseCommit {
            override fun prepareCommit(): Long {
                log += "prep2"
                return 2L
            }
            override fun commit(): Long {
                throw IllegalStateException("boom")
            }
            override fun rollback() {
                log += "roll2"
            }
        }
        TwoPhaseCommitTool.execute(good)
        assertEquals(listOf("prep1", "commit1"), log)

        log.clear()
        assertFailsWith<TwoPhaseCommitTool.CommitFailException> {
            TwoPhaseCommitTool.execute(good, failing)
        }
        assertTrue("roll1" in log && "roll2" in log)

        val leaf = object : LeafReader() {
            override val maxDoc = 1
            override val numDocs = 1
            override val liveDocs: Bits? = null
            override val fieldInfos = FieldInfos(listOf(FieldInfo("body", 0, IndexOptions.DOCS, docValuesType = DocValuesType.NUMERIC)))
            override fun terms(field: String): Terms? = null
            override fun norms(field: String): NumericDocValues? = null
            override fun storedFields(): StoredFields = object : StoredFields {
                override fun document(docId: Int): StoredDocument = StoredDocument()
            }
            override fun close() {}
        }
        SimpleMergedSegmentWarmer(InfoStream.NO_OUTPUT).warm(leaf)
    }
}
