package com.oddlyclever.kucene.replicator.nrt

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.SearcherFactory
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene10.IndexWriter
import com.oddlyclever.kucene.compat.lucene10.IndexWriterConfig
import com.oddlyclever.kucene.compat.lucene10.Term
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.Directory
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.IndexWriter as LuceneIndexWriter
import org.apache.lucene.index.IndexWriterConfig as LuceneIndexWriterConfig
import org.apache.lucene.index.SegmentCommitInfo as LuceneSegmentCommitInfo
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.SearcherFactory as LuceneSearcherFactory
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.Directory as LuceneDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.replicator.nrt.CopyJob as LuceneCopyJob
import org.apache.lucene.replicator.nrt.CopyOneFile as LuceneCopyOneFile
import org.apache.lucene.replicator.nrt.CopyState as LuceneCopyState
import org.apache.lucene.replicator.nrt.FileMetaData as LuceneFileMetaData
import org.apache.lucene.replicator.nrt.PrimaryNode as LucenePrimaryNode
import org.apache.lucene.replicator.nrt.ReplicaNode as LuceneReplicaNode
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One primary and one replica, driven through the same steps with Lucene 10.6's `replicator.nrt` and with Kucene's
 * port over an in-process transport: what the replica's searcher sees after each step must match, versions must only
 * move forward, and the replica's own commit must be an index Lucene reads cleanly.
 */
class LuceneNrtReplicationParityTest {
    // ---------------------------------------------------------------- Kucene in-process transport

    private class KPrimary(writer: IndexWriter) : PrimaryNode(writer, 0, 1, -1, SearcherFactory()) {
        val replicas = ArrayList<KReplica>()
        override fun preCopyMergedSegmentFiles(info: SegmentCommitInfo, files: Map<String, FileMetaData>) {
            for (r in replicas) r.preCopy(primaryGen, files)
        }
    }

    private class KCopyJob(
        reason: String,
        files: Map<String, FileMetaData>,
        dest: ReplicaNode,
        highPriority: Boolean,
        onceDone: OnceDone?,
        private val source: Directory,
        private val state: CopyState,
        private val release: () -> Unit,
    ) : CopyJob(reason, files, dest, highPriority, onceDone) {
        private val toCopyNames = toCopy.map { it.key }.toSet()

        override fun newCopyOneFile(current: CopyOneFile): CopyOneFile =
            CopyOneFile(current, source.openInput(current.name).also { it.seek(current.getBytesCopied()) })

        override fun start() {}

        override fun runBlocking() {
            try {
                for ((name, meta) in toCopy.toList()) {
                    val one = CopyOneFile(source.openInput(name), dest, name, meta, ByteArray(512))
                    current = one
                    while (!one.visit()) Unit
                    totBytesCopied += meta.length
                    copiedFiles[name] = one.tmpName
                    current = null
                }
            } finally {
                release()
            }
        }

        override fun conflicts(other: CopyJob): Boolean = getFileNames().any { it in other.getFileNames() }
        override fun finish() {
            for ((name, tmp) in copiedFiles) {
                if (name in dest.getDirectory().listAll()) dest.deleter.forceDeleteFile(name)
                dest.getDirectory().rename(tmp, name)
            }
            copiedFiles.clear()
        }
        override fun getFailed(): Boolean = exc != null
        override fun getFileNamesToCopy(): Set<String> = toCopyNames
        override fun getFileNames(): Set<String> = files!!.keys
        override fun getCopyState(): CopyState = state
        override fun getTotalBytesCopied(): Long = totBytesCopied
        override fun compareTo(other: CopyJob): Int = ord.compareTo(other.ord)
    }

    private class KReplica(dir: Directory, private val primary: KPrimary) : ReplicaNode(1, dir, SearcherFactory()) {
        fun begin() = start(primary.primaryGen)
        fun preCopy(gen: Long, files: Map<String, FileMetaData>) {
            var done = false
            launchPreCopyMerge({ done = true }, gen, files)
            check(done)
        }

        override fun newCopyJob(
            reason: String,
            files: Map<String, FileMetaData>?,
            prevFiles: Map<String, FileMetaData>?,
            highPriority: Boolean,
            onceDone: CopyJob.OnceDone?,
        ): CopyJob {
            if (files == null) {
                val state = primary.getCopyState()
                return KCopyJob(reason, state.files, this, highPriority, onceDone, primary.getDirectory(), state) { primary.releaseCopyState(state) }
            }
            val state = CopyState(files, 0, 0, ByteArray(0), emptySet(), primary.primaryGen, null)
            return KCopyJob(reason, files, this, highPriority, onceDone, primary.getDirectory(), state) {}
        }

        override fun launch(job: CopyJob) {
            job.runBlocking()
            job.onceDone?.run(job)
        }

        override fun sendNewReplica() {}
    }

    // ---------------------------------------------------------------- Lucene in-process transport

    private class LPrimary(writer: LuceneIndexWriter) : LucenePrimaryNode(writer, 0, 1, -1, LuceneSearcherFactory(), null) {
        val replicas = ArrayList<LReplica>()
        override fun preCopyMergedSegmentFiles(info: LuceneSegmentCommitInfo, files: Map<String, LuceneFileMetaData>) {
            for (r in replicas) r.preCopy(primaryGen, files)
        }
    }

    private class LCopyJob(
        reason: String,
        files: Map<String, LuceneFileMetaData>,
        dest: LuceneReplicaNode,
        highPriority: Boolean,
        onceDone: OnceDone?,
        private val source: LuceneDirectory,
        private val state: LuceneCopyState,
        private val release: () -> Unit,
    ) : LuceneCopyJob(reason, files, dest, highPriority, onceDone) {
        private val toCopyNames = toCopy.map { it.key }.toSet()
        override fun newCopyOneFile(current: LuceneCopyOneFile): LuceneCopyOneFile =
            LuceneCopyOneFile(current, source.openInput(current.name, IOContext.DEFAULT).also { it.seek(current.bytesCopied) })
        override fun start() {}
        override fun runBlocking() {
            try {
                for (ent in toCopy.toList()) {
                    val one = LuceneCopyOneFile(source.openInput(ent.key, IOContext.DEFAULT), dest, ent.key, ent.value, ByteArray(512))
                    current = one
                    while (!one.visit()) Unit
                    totBytesCopied += ent.value.length()
                    copiedFiles[ent.key] = one.tmpName
                    current = null
                }
            } finally {
                release()
            }
        }
        override fun conflicts(other: LuceneCopyJob): Boolean = fileNames.any { it in other.fileNames }
        override fun finish() {
            for ((name, tmp) in copiedFiles) {
                if (name in dest.directory.listAll()) dest.directory.deleteFile(name)
                dest.directory.rename(tmp, name)
            }
            copiedFiles.clear()
        }
        override fun getFailed(): Boolean = exc != null
        override fun getFileNamesToCopy(): Set<String> = toCopyNames
        override fun getFileNames(): Set<String> = files.keys
        override fun getCopyState(): LuceneCopyState = state
        override fun getTotalBytesCopied(): Long = totBytesCopied
        override fun compareTo(other: LuceneCopyJob): Int = ord.compareTo(other.ord)
    }

    private class LReplica(dir: LuceneDirectory, private val primary: LPrimary) : LuceneReplicaNode(1, dir, LuceneSearcherFactory(), null) {
        fun begin() = start(primary.primaryGen)
        fun preCopy(gen: Long, files: Map<String, LuceneFileMetaData>) {
            val done = AtomicBoolean()
            launchPreCopyMerge(done, gen, files)
            check(done.get())
        }
        override fun newCopyJob(
            reason: String,
            files: Map<String, LuceneFileMetaData>?,
            prevFiles: Map<String, LuceneFileMetaData>?,
            highPriority: Boolean,
            onceDone: LuceneCopyJob.OnceDone?,
        ): LuceneCopyJob {
            if (files == null) {
                val state = primary.copyState
                return LCopyJob(reason, state.files(), this, highPriority, onceDone, primary.directory, state) { primary.releaseCopyState(state) }
            }
            val state = LuceneCopyState(files, 0, 0, ByteArray(0), emptySet(), primary.primaryGen, null)
            return LCopyJob(reason, files, this, highPriority, onceDone, primary.directory, state) {}
        }
        override fun launch(job: LuceneCopyJob) {
            job.runBlocking()
            job.onceDone.run(job)
        }
        override fun sendNewReplica() {}
    }

    // ---------------------------------------------------------------- scenario

    private fun kSeen(replica: KReplica): Pair<List<String>, Int> {
        val s: IndexSearcher = replica.getSearcherManager().acquire()
        try {
            val all = s.search(MatchAllDocsQuery, 1000).scoreDocs.map { s.reader.storedFields().document(it.docId).get("id")!! }
            return all.sortedBy { it.toInt() } to s.count(TermQuery("body", "fox"))
        } finally {
            replica.getSearcherManager().release(s)
        }
    }

    private fun lSeen(replica: LReplica): Pair<List<String>, Int> {
        val s: LuceneIndexSearcher = replica.searcherManager.acquire()
        try {
            val all = s.search(LuceneMatchAllDocsQuery(), 1000).scoreDocs.map { s.storedFields().document(it.doc).get("id") }
            return all.sortedBy { it.toInt() } to s.count(LuceneTermQuery(LuceneTerm("body", "fox")))
        } finally {
            replica.searcherManager.release(s)
        }
    }

    @Test
    fun replicaSeesWhatLucenesReplicaSees() {
        val words = listOf("quick", "brown", "fox", "lazy", "dog")
        fun text(i: Int) = List(3) { words[(i * 7 + it * 3) % words.size] }.joinToString(" ")

        val kPrimaryDir = ByteArrayDirectory()
        val kReplicaDir = ByteArrayDirectory()
        val kWriter = IndexWriter(kPrimaryDir, IndexWriterConfig().apply { setAnalyzer(StandardAnalyzer); setMaxBufferedDocs(1000) })
        val kPrimary = KPrimary(kWriter)
        val kReplica = KReplica(kReplicaDir, kPrimary)
        kPrimary.replicas += kReplica
        kReplica.begin()

        val lPrimaryDir = ByteBuffersDirectory()
        val lReplicaDir = ByteBuffersDirectory()
        val lWriter = LuceneIndexWriter(lPrimaryDir, LuceneIndexWriterConfig(LuceneStandardAnalyzer()).setMaxBufferedDocs(1000))
        val lPrimary = LPrimary(lWriter)
        val lReplica = LReplica(lReplicaDir, lPrimary)
        lPrimary.replicas += lReplica
        lReplica.begin()

        val kVersions = ArrayList<Long>()
        fun step(label: String, k: () -> Unit, l: () -> Unit) {
            k(); l()
            val kChanged = kPrimary.flushAndRefresh()
            val lChanged = lPrimary.flushAndRefresh()
            assertEquals(lChanged, kChanged, "$label: flushAndRefresh changed")
            kReplica.newNRTPoint(kPrimary.primaryGen, kPrimary.getCopyStateVersion())
            lReplica.newNRTPoint(lPrimary.primaryGen, lPrimary.copyStateVersion)
            assertEquals(lSeen(lReplica), kSeen(kReplica), "$label: replica view")
            assertEquals(kPrimary.getCopyStateVersion(), kReplica.getCurrentSearchingVersion(), "$label: replica caught up")
            kVersions += kReplica.getCurrentSearchingVersion()
        }

        var next = 0
        repeat(3) { round ->
            step("add round $round", {
                repeat(20) { kWriter.addDocument(Document.of(StringField("id", "${next + it}"), TextField("body", text(next + it), stored = true))) }
            }, {
                repeat(20) { lWriter.addDocument(LuceneDocument().apply { add(LuceneStringField("id", "${next + it}", LuceneField.Store.YES)); add(LuceneTextField("body", text(next + it), LuceneField.Store.YES)) }) }
            })
            next += 20
        }
        step("deletes", { kWriter.deleteDocuments(Term("id", "3"), Term("id", "25")) }, { lWriter.deleteDocuments(LuceneTerm("id", "3"), LuceneTerm("id", "25")) })
        step("no change", {}, {})
        step("force merge", { kWriter.forceMerge(1) }, { lWriter.forceMerge(1) })
        assertTrue(kVersions.zipWithNext().all { (a, b) -> b >= a }, "versions only move forward: $kVersions")

        // The replica commits its point; Lucene reads that commit as a clean index with the same documents.
        kReplica.commit()
        val copy = ByteBuffersDirectory()
        for (name in kReplicaDir.listAll()) {
            if (name == "write.lock") continue
            val bytes = kReplicaDir.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            copy.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        CheckIndex(copy).use { assertTrue(it.checkIndex().clean) }
        kReplica.close(); kPrimary.close()
        lReplica.close(); lPrimary.close()
    }
}
