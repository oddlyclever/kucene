package com.oddlyclever.kucene.replicator.nrt

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.SearcherFactory
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene10.Lucene104Codec
import com.oddlyclever.kucene.store.AlreadyClosedException
import com.oddlyclever.kucene.store.BufferedChecksumIndexInput
import com.oddlyclever.kucene.store.ByteBuffersDataInput
import com.oddlyclever.kucene.store.ByteBuffersIndexInput
import com.oddlyclever.kucene.store.ChecksumIndexInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.DirectoryLock
import com.oddlyclever.kucene.store.IndexOutput

/**
 * A node that copies near-real-time points from a primary and searches them, like Lucene's
 * `org.apache.lucene.replicator.nrt.ReplicaNode`. Subclasses supply the transport: [newCopyJob], [launch] and
 * [sendNewReplica]. Call [start] once with the current primary generation.
 *
 * @throws IllegalArgumentException when [dir] still has pending deletions.
 */
public abstract class ReplicaNode(
    id: Int,
    dir: Directory,
    searcherFactory: SearcherFactory = SearcherFactory(),
    messages: ((String) -> Unit)? = null,
) : Node(id, dir, searcherFactory, messages) {
    internal val deleter: ReplicaFileDeleter
    private val lastCommitFiles = HashSet<String>()

    /** Files of the point the replica searches now. */
    protected val lastNRTFiles: MutableSet<String> = HashSet()

    /** Jobs pre-copying merged segments. */
    protected val mergeCopyJobs: MutableSet<CopyJob> = HashSet()

    /** The job copying the newest point, or `null`. */
    protected var curNRTCopy: CopyJob? = null

    private val writeFileLock: DirectoryLock

    /** Pre-copied merged files no point uses yet. */
    internal val pendingMergeFiles: MutableSet<String> = HashSet()

    /** The generation of the primary this replica follows. */
    protected var lastPrimaryGen: Long = 0

    private val copying = HashSet<String>()

    init {
        require(dir.getPendingDeletions().isEmpty()) { "Directory $dir still has pending deleted files; cannot initialize IndexWriter" }
        writeFileLock = dir.obtainLock("write.lock")
        state = "init"
        deleter = ReplicaFileDeleter(this, dir)
    }

    /**
     * Opens the replica's last commit and, when it came from an older primary, copies the current primary's point
     * before searching, like Lucene's `start`.
     *
     * @throws IllegalStateException when already started.
     */
    protected fun start(curPrimaryGen: Long) {
        check(state == "init") { "already started" }
        message("top: now start")
        val segmentsFileName = SegmentInfos.getLastCommitSegmentsFileName(dir)
        var maxPendingGen = -1L
        for (fileName in dir.listAll()) {
            if (fileName.startsWith(IndexFileNames.PENDING_SEGMENTS)) {
                val gen = fileName.substring(IndexFileNames.PENDING_SEGMENTS.length + 1).toLong(36)
                if (gen > maxPendingGen) maxPendingGen = gen
            }
        }
        var infos: SegmentInfos
        if (segmentsFileName == null) {
            infos = SegmentInfos(LuceneVersion.LUCENE_10_6_0.major)
            message("top: init: no segments in index")
        } else {
            message("top: init: read existing segments commit $segmentsFileName")
            infos = SegmentInfos.readCommit(dir, segmentsFileName, Lucene104Codec.segmentInfoReader)
            val indexFiles = infos.files(false)
            lastCommitFiles += segmentsFileName
            lastCommitFiles += indexFiles
            deleter.incRef(lastCommitFiles)
            lastNRTFiles += indexFiles
            deleter.incRef(lastNRTFiles)
        }
        deleter.deleteUnknownFiles(segmentsFileName)
        val myPrimaryGen = infos.userData[PRIMARY_GEN_KEY]?.toLong() ?: -1L
        val doCommit: Boolean
        if (infos.size() > 0 && myPrimaryGen != -1L && myPrimaryGen != curPrimaryGen) {
            message("top: init: primary changed while we were down myPrimaryGen=$myPrimaryGen vs curPrimaryGen=$curPrimaryGen; sync now")
            deleter.decRef(listOf(segmentsFileName!!))
            lastCommitFiles.remove(segmentsFileName)
            var job: CopyJob
            while (true) {
                job = newCopyJob("sync on startup replica=${name()} myVersion=${infos.version}", null, null, true, null)
                job.start()
                try {
                    job.runBlocking()
                    job.finish()
                    break
                } catch (e: CorruptIndexException) {
                    job.cancel("startup failed", e)
                    // A checksum mismatch means bits flipped in transit: try again, as Lucene does.
                    if (e.message?.contains("checksum mismatch after file copy") != true) throw e
                }
            }
            lastPrimaryGen = job.getCopyState().primaryGen
            val syncInfos = SegmentInfos.readCommit(dir, toIndexInput(job.getCopyState().infosBytes), job.getCopyState().gen, Lucene104Codec.segmentInfoReader)
            syncInfos.updateGeneration(infos)
            infos = syncInfos
            deleter.incRef(job.getFileNames())
            deleter.decRef(lastNRTFiles)
            lastNRTFiles.clear()
            lastNRTFiles += job.getFileNames()
            lastFileMetaData = job.getCopyState().files
            message("top: init: done sync: version=${job.getCopyState().version}")
            doCommit = true
        } else {
            doCommit = false
            lastPrimaryGen = curPrimaryGen
            message("top: same primary as before")
        }
        if (infos.generation < maxPendingGen) {
            message("top: move infos generation from ${infos.generation} to $maxPendingGen")
            infos.setNextWriteGeneration(maxPendingGen)
        }
        sendNewReplica()
        mgr = SegmentInfosSearcherManager(dir, this, infos, searcherFactory)
        if (doCommit) commit()
        state = "idle"
    }

    override fun commit() {
        val manager = mgr as SegmentInfosSearcherManager
        val infos = manager.getCurrentInfos()
        val indexFiles = infos.files(false)
        deleter.incRef(indexFiles)
        message("top: commitInfos files=$indexFiles")
        dir.sync(indexFiles)
        infos.userData = mapOf(PRIMARY_GEN_KEY to lastPrimaryGen.toString(), VERSION_KEY to getCurrentSearchingVersion().toString())
        infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
        manager.getCurrentInfos().updateGeneration(infos)
        val segmentsFileName = infos.segmentsFileName!!
        message("top: commit wrote segments file $segmentsFileName version=${infos.version} sis=$infos commitData=${infos.userData}")
        deleter.incRef(listOf(segmentsFileName))
        deleter.decRef(lastCommitFiles)
        lastCommitFiles.clear()
        lastCommitFiles += indexFiles
        lastCommitFiles += segmentsFileName
    }

    /** Switches to the point [job] copied, releasing the previous one, like Lucene's `finishNRTCopy`. */
    protected open fun finishNRTCopy(job: CopyJob) {
        val copyState = job.getCopyState()
        if (state == "syncing") state = "idle"
        if (curNRTCopy === job) {
            curNRTCopy = null
        } else {
            check(job.getFailed())
        }
        if (job.getFailed()) return
        job.finish()
        val infos = SegmentInfos.readCommit(dir, toIndexInput(copyState.infosBytes), copyState.gen, Lucene104Codec.segmentInfoReader)
        (mgr as SegmentInfosSearcherManager).setCurrentInfos(infos)
        val newFiles = copyState.files.keys
        message("top: incRef newNRTFiles=$newFiles")
        deleter.incRef(newFiles)
        pendingMergeFiles.removeAll(newFiles)
        deleter.decRef(lastNRTFiles)
        lastNRTFiles.clear()
        lastNRTFiles += newFiles
        for (fileName in copyState.completedMergeFiles) {
            if (fileName in pendingMergeFiles) {
                pendingMergeFiles.remove(fileName)
                deleter.deleteIfNoRef(fileName)
            }
        }
        lastFileMetaData = copyState.files
        val s: IndexSearcher = mgr.acquire()
        val markerCount = try {
            s.count(TermQuery("marker", "marker"))
        } finally {
            mgr.release(s)
        }
        message("top: done sync: version=${copyState.version} markerCount=$markerCount")
    }

    private fun toIndexInput(input: ByteArray): ChecksumIndexInput =
        BufferedChecksumIndexInput(ByteBuffersIndexInput(ByteBuffersDataInput(listOf(input)), "SegmentInfos"))

    /**
     * A copy job for [files] (or, when `null`, for the primary's current point), like Lucene's `newCopyJob`.
     *
     * @throws NodeCommunicationException when the primary cannot be reached.
     */
    protected abstract fun newCopyJob(
        reason: String,
        files: Map<String, FileMetaData>?,
        prevFiles: Map<String, FileMetaData>?,
        highPriority: Boolean,
        onceDone: CopyJob.OnceDone?,
    ): CopyJob

    /** Runs [job], now or later, like Lucene's `launch`. */
    protected abstract fun launch(job: CopyJob)

    /** Tells the primary this replica exists, like Lucene's `sendNewReplica`. */
    protected abstract fun sendNewReplica()

    /**
     * Starts copying the primary's point [version] of [newPrimaryGen], returning the job, or `null` when the replica
     * is already there, the version is older, or the primary cannot be reached, like Lucene's `newNRTPoint`.
     *
     * @throws AlreadyClosedException when the replica is closed.
     */
    public fun newNRTPoint(newPrimaryGen: Long, version: Long): CopyJob? {
        if (isClosed()) throw AlreadyClosedException("this replica is closed: state=$state")
        maybeNewPrimary(newPrimaryGen)
        if (state == "idle") state = "syncing"
        val curVersion = getCurrentSearchingVersion()
        message("top: start sync sis.version=$version")
        if (version == curVersion) {
            message("top: new NRT point has same version as current; skipping")
            return null
        }
        if (version < curVersion) {
            message("top: new NRT point (version=$version) is older than current (version=$curVersion); skipping")
            return null
        }
        val job = try {
            newCopyJob("NRT point sync version=$version", null, lastFileMetaData, true) { j -> finishNRTCopy(j) }
        } catch (e: NodeCommunicationException) {
            message("top: exception while sending newNRTPoint; skipping")
            if (state == "syncing") state = "idle"
            return null
        }
        curNRTCopy?.let { prev ->
            job.transferAndCancel(prev)
            check(prev.getFailed())
        }
        curNRTCopy = job
        for (fileName in job.getFileNamesToCopy()) {
            check(fileName !in lastCommitFiles) { "fileName=$fileName is in lastCommitFiles and is being copied?" }
            for (mergeJob in mergeCopyJobs.toList()) {
                if (fileName in mergeJob.getFileNames()) {
                    message("top: now cancel merge copy job=$mergeJob: file $fileName is now being copied via NRT point")
                    mergeJob.cancel("newNRTPoint is copying over the same file", null)
                }
            }
        }
        try {
            job.start()
        } catch (e: NodeCommunicationException) {
            message("top: exception during start of copy; skipping")
            if (state == "syncing") state = "idle"
            return null
        }
        launch(job)
        return job
    }

    /** Whether a point is being copied, like Lucene's `isCopying`. */
    public fun isCopying(): Boolean = curNRTCopy != null

    override fun isClosed(): Boolean = state == "closed" || state == "closing" || state == "crashing" || state == "crashed"

    override fun close() {
        message("top: now close")
        state = "closing"
        curNRTCopy?.cancel("closing", null)
        message("top: close mgr")
        mgr.close()
        message("top: decRef lastNRTFiles=$lastNRTFiles")
        deleter.decRef(lastNRTFiles)
        lastNRTFiles.clear()
        message("top: delete if no ref pendingMergeFiles=$pendingMergeFiles")
        lastCommitFiles.clear()
        for (fileName in pendingMergeFiles) deleter.deleteIfNoRef(fileName)
        pendingMergeFiles.clear()
        message("top: close dir")
        writeFileLock.close()
        dir.close()
        message("top: done close")
        state = "closed"
    }

    /** Drops pre-copied merges from an older primary when [newPrimaryGen] is new, like Lucene's `maybeNewPrimary`. */
    protected fun maybeNewPrimary(newPrimaryGen: Long) {
        if (newPrimaryGen != lastPrimaryGen) {
            message("top: now change lastPrimaryGen from $lastPrimaryGen to $newPrimaryGen pendingMergeFiles=$pendingMergeFiles")
            for (fileName in pendingMergeFiles) deleter.deleteIfNoRef(fileName)
            check(newPrimaryGen > lastPrimaryGen) { "newPrimaryGen=$newPrimaryGen vs lastPrimaryGen=$lastPrimaryGen" }
            lastPrimaryGen = newPrimaryGen
            pendingMergeFiles.clear()
        } else {
            message("top: keep current lastPrimaryGen=$lastPrimaryGen")
        }
    }

    /**
     * Starts pre-copying a just-merged segment's [files] from primary [newPrimaryGen]; [finished] is called once the
     * job ends, like Lucene's `launchPreCopyMerge`.
     */
    protected fun launchPreCopyMerge(finished: () -> Unit, newPrimaryGen: Long, files: Map<String, FileMetaData>): CopyJob {
        maybeNewPrimary(newPrimaryGen)
        val primaryGenStart = lastPrimaryGen
        val fileNames = files.keys
        for (fileName in fileNames) {
            check(fileName !in pendingMergeFiles) { "file \"$fileName\" is already being warmed!" }
            check(fileName !in lastNRTFiles) { "file \"$fileName\" is already NRT visible!" }
        }
        val job = newCopyJob("warm merge on ${name()} filesNames=$fileNames", files, null, false) { job ->
            mergeCopyJobs.remove(job)
            message("done warming merge $fileNames failed?=${job.getFailed()}")
            if (!job.getFailed()) {
                if (lastPrimaryGen != primaryGenStart) {
                    message("merge pre copy finished but primary has changed; cancelling job files=$fileNames")
                    job.cancel("primary changed during merge copy", null)
                } else if (fileNames.any { it in lastNRTFiles || it in lastCommitFiles }) {
                    job.cancel("merged segment was separately copied via NRT point", null)
                } else {
                    job.finish()
                    message("merge pre copy finished files=$fileNames")
                    for (fileName in fileNames) {
                        check(fileName !in pendingMergeFiles) { "file \"$fileName\" is already in pendingMergeFiles" }
                        message("add file $fileName to pendingMergeFiles")
                        pendingMergeFiles += fileName
                    }
                }
            } else {
                message("merge copy finished with failure")
            }
            finished()
        }
        job.start()
        check(job.getFileNamesToCopy().size == files.size)
        mergeCopyJobs += job
        launch(job)
        return job
    }

    /** A new temporary file on the replica's directory, like Lucene's `createTempOutput`. */
    public fun createTempOutput(prefix: String, suffix: String): IndexOutput = dir.createTempOutput(prefix, suffix)

    /** The entries of [files] that differ from (or are missing in) the replica's directory, like Lucene's `getFilesToCopy`. */
    public fun getFilesToCopy(files: Map<String, FileMetaData>): List<Map.Entry<String, FileMetaData>> =
        files.entries.filter { !fileIsIdentical(it.key, it.value) }

    private fun fileIsIdentical(fileName: String, srcMetaData: FileMetaData): Boolean {
        val destMetaData = readLocalFileMetaData(fileName) ?: return false
        if (!destMetaData.header.contentEquals(srcMetaData.header) || !destMetaData.footer.contentEquals(srcMetaData.footer)) {
            if (isVerboseFiles()) message("file $fileName: will copy [header/footer is different]")
            return false
        }
        return true
    }

    /**
     * Marks [name] as being copied, like Lucene's `startCopyFile`.
     *
     * @throws IllegalStateException when it is already being copied.
     */
    public fun startCopyFile(name: String) {
        check(copying.add(name)) { "file $name is being copied in two places!" }
    }

    /**
     * Marks [name] as copied, like Lucene's `finishCopyFile`.
     *
     * @throws IllegalStateException when it was not being copied.
     */
    public fun finishCopyFile(name: String) {
        check(copying.remove(name)) { "file $name was not actually being copied?" }
    }
}
