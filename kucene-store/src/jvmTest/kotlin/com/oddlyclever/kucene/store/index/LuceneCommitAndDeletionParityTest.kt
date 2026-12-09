package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.index.IndexCommit as LuceneIndexCommit
import org.apache.lucene.index.KeepLastNCommitsDeletionPolicy as LuceneKeepLastNCommitsDeletionPolicy
import org.apache.lucene.index.KeepOnlyLastCommitDeletionPolicy as LuceneKeepOnlyLastCommitDeletionPolicy
import org.apache.lucene.index.TwoPhaseCommit as LuceneTwoPhaseCommit
import org.apache.lucene.index.TwoPhaseCommitTool as LuceneTwoPhaseCommitTool
import org.apache.lucene.store.ByteBuffersDirectory as LuceneByteBuffersDirectory
import org.apache.lucene.store.Directory as LuceneDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneCommitAndDeletionParityTest {
    @Test
    fun testDeletionPolicyAndTwoPhaseCommitToolParity() {
        val kDir = ByteArrayDirectory()
        val lDir = LuceneByteBuffersDirectory()

        class KCommit(private val gen: Long) : IndexCommit() {
            private var del = false
            override fun getSegmentsFileName() = "segments_$gen"
            override fun getFileNames() = listOf(getSegmentsFileName())
            override fun getDirectory() = kDir
            override fun delete() { del = true }
            override fun isDeleted() = del
            override fun getSegmentCount() = 1
            override fun getGeneration() = gen
            override fun getUserData() = emptyMap<String, String>()
        }

        class LCommit(private val gen: Long) : LuceneIndexCommit() {
            private var del = false
            override fun getSegmentsFileName() = "segments_$gen"
            override fun getFileNames() = listOf(getSegmentsFileName())
            override fun getDirectory(): LuceneDirectory = lDir
            override fun delete() { del = true }
            override fun isDeleted() = del
            override fun getSegmentCount() = 1
            override fun getGeneration() = gen
            override fun getUserData() = emptyMap<String, String>()
        }

        val kCommits = (1L..4L).map(::KCommit)
        val lCommits = (1L..4L).map(::LCommit)
        KeepOnlyLastCommitDeletionPolicy().onCommit(kCommits)
        LuceneKeepOnlyLastCommitDeletionPolicy().onCommit(lCommits)
        assertEquals(lCommits.map { it.isDeleted }, kCommits.map { it.isDeleted() })

        val kNCommits = (1L..4L).map(::KCommit)
        val lNCommits = (1L..4L).map(::LCommit)
        KeepLastNCommitsDeletionPolicy(2).onCommit(kNCommits)
        LuceneKeepLastNCommitsDeletionPolicy(2).onCommit(lNCommits)
        assertEquals(lNCommits.map { it.isDeleted }, kNCommits.map { it.isDeleted() })

        val kOps = ArrayList<String>()
        val lOps = ArrayList<String>()
        TwoPhaseCommitTool.execute(object : TwoPhaseCommit {
            override fun prepareCommit(): Long { kOps += "P"; return 1L }
            override fun commit(): Long { kOps += "C"; return 1L }
            override fun rollback() { kOps += "R" }
        })
        LuceneTwoPhaseCommitTool.execute(object : LuceneTwoPhaseCommit {
            override fun prepareCommit(): Long { lOps += "P"; return 1L }
            override fun commit(): Long { lOps += "C"; return 1L }
            override fun rollback() { lOps += "R" }
        })
        assertEquals(lOps, kOps)
    }
}
