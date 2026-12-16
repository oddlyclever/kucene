package com.oddlyclever.kucene.replicator.nrt

import com.oddlyclever.kucene.SearcherFactory
import com.oddlyclever.kucene.SearcherManager
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene10.IndexWriter
import com.oddlyclever.kucene.compat.lucene10.Lucene10LeafReader
import com.oddlyclever.kucene.compat.lucene10.Lucene10StoreReader
import com.oddlyclever.kucene.compat.lucene10.asStoreReader
import com.oddlyclever.kucene.store.AlreadyClosedException
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.ByteBuffersIndexOutput

/**
 * The node that owns the [IndexWriter] and publishes near-real-time points for replicas to copy, like Lucene's
 * `org.apache.lucene.replicator.nrt.PrimaryNode`. Subclasses supply the transport: how pre-copied merged segments
 * reach replicas ([preCopyMergedSegmentFiles]) and how replicas learn of new points.
 *
 * Construction installs a [PreCopyMergedSegmentWarmer] on the writer's config, records [primaryGen] (and an initial
 * version of 0) in the writer's live commit data, and opens the first point.
 *
 * @param forcePrimaryVersion raises the index version to at least this, or `-1` to keep it.
 */
public abstract class PrimaryNode(
    protected val writer: IndexWriter,
    id: Int,
    /** The primary generation, which moves on with every new primary, like Lucene's `getPrimaryGen`. */
    public val primaryGen: Long,
    forcePrimaryVersion: Long,
    searcherFactory: SearcherFactory = SearcherFactory(),
    messages: ((String) -> Unit)? = null,
) : Node(id, writer.getDirectory(), searcherFactory, messages) {
    private var curInfos: SegmentInfos? = null
    private var copyState: CopyState? = null
    private var remoteCloseTimeoutMs = -1
    private var copyingCount = 0

    /** Files of merged segments pre-copied to replicas that no point has published yet. */
    internal val finishedMergedFiles: MutableSet<String> = HashSet()

    init {
        message("top: now init primary")
        writer.getConfig().setMergedSegmentWarmer(PreCopyMergedSegmentWarmer(this))
        val commitData = HashMap<String, String>()
        for (ent in writer.getLiveCommitData()) commitData[ent.key] = ent.value
        commitData[PRIMARY_GEN_KEY] = primaryGen.toString()
        if (commitData[VERSION_KEY] == null) {
            commitData[VERSION_KEY] = "0"
            message("add initial commitData version=0")
        } else {
            message("keep current commitData version=${commitData[VERSION_KEY]}")
        }
        writer.setLiveCommitData(commitData.entries, false)
        if (forcePrimaryVersion != -1L) {
            message("now forcePrimaryVersion to version=$forcePrimaryVersion")
            writer.advanceSegmentInfosVersion(forcePrimaryVersion)
        }
        mgr = SearcherManager(writer.openReader(writeAllDeletes = true).asStoreReader(), { old -> refreshFromWriter(old) }, searcherFactory)
        setCurrentInfos(emptySet())
        message("init: infos version=${curInfos!!.version}")
    }

    /** A new reader from the writer when the index changed since [old], as Lucene's `SearcherManager(writer, ...)` refreshes. */
    private fun refreshFromWriter(old: com.oddlyclever.kucene.store.index.IndexReader): com.oddlyclever.kucene.store.index.IndexReader? {
        val next = writer.openReader(writeAllDeletes = true)
        return if (next.commit.version == (old as Lucene10StoreReader).getVersion()) {
            next.close()
            null
        } else {
            next.asStoreReader()
        }
    }

    /**
     * Flushes the writer and opens a new point when anything changed, returning whether it did, like Lucene's
     * `flushAndRefresh`. Merged files pre-copied before this call become part of the point's completed merges.
     */
    public fun flushAndRefresh(): Boolean {
        message("top: now flushAndRefresh")
        val completedMergeFiles = finishedMergedFiles.toSet()
        mgr.maybeRefreshBlocking()
        val result = setCurrentInfos(completedMergeFiles)
        if (result) {
            message("top: opened NRT reader version=${curInfos!!.version}")
            finishedMergedFiles.removeAll(completedMergeFiles)
        } else {
            message("top: no changes in flushAndRefresh; still version=${curInfos!!.version}")
        }
        return result
    }

    /** The version of the current point, like Lucene's `getCopyStateVersion`. */
    public fun getCopyStateVersion(): Long = copyState!!.version

    /** The version recorded in the writer's live commit data, like Lucene's `getLastCommitVersion`. */
    public fun getLastCommitVersion(): Long =
        writer.getLiveCommitData().firstOrNull { it.key == VERSION_KEY }?.value?.toLong() ?: throw AssertionError("missing VERSION_KEY")

    /** How long close waits for replicas still copying, like Lucene's `getRemoteCloseTimeoutMs`. */
    public fun getRemoteCloseTimeoutMs(): Int = remoteCloseTimeoutMs

    /** Sets how long close waits for replicas still copying; `-1` waits as long as needed, `0` not at all. */
    public fun setRemoteCloseTimeoutMs(remoteCloseTimeoutMs: Int) {
        require(remoteCloseTimeoutMs >= -1) { "bad timeout + + remoteCloseTimeoutMs" }
        this.remoteCloseTimeoutMs = remoteCloseTimeoutMs
    }

    override fun commit() {
        val commitData = mapOf(PRIMARY_GEN_KEY to primaryGen.toString(), VERSION_KEY to copyState!!.version.toString())
        message("top: commit commitData=$commitData")
        writer.setLiveCommitData(commitData.entries, false)
        writer.commit()
    }

    /**
     * The current point, its files held until [releaseCopyState], like Lucene's `getCopyState`.
     *
     * @throws AlreadyClosedException when the node is closing or closed.
     */
    public fun getCopyState(): CopyState {
        ensureOpen(false)
        val state = copyState!!
        writer.incRefDeleter(state.infos!!)
        copyingCount++
        return state
    }

    /** Releases a point from [getCopyState], like Lucene's `releaseCopyState`. */
    public fun releaseCopyState(copyState: CopyState) {
        writer.decRefDeleter(copyState.infos!!)
        copyingCount--
    }

    override fun isClosed(): Boolean = isClosed(false)

    internal fun isClosed(allowClosing: Boolean): Boolean = state == "closed" || (!allowClosing && state == "closing")

    private fun ensureOpen(allowClosing: Boolean) {
        if (isClosed(allowClosing)) throw AlreadyClosedException(state)
    }

    /** Publishes the searcher's current infos as the new point when its version moved on. */
    private fun setCurrentInfos(completedMergeFiles: Set<String>): Boolean {
        val searcher = mgr.acquire()
        val infos = try {
            (searcher.reader as Lucene10StoreReader).getSegmentInfos()
        } finally {
            mgr.release(searcher)
        }
        val old = curInfos
        if (old != null && infos.version == old.version) {
            message("top: skip switch to infos: version=${infos.version} is unchanged")
            return false
        }
        writer.incRefDeleter(infos)
        curInfos = infos
        if (old != null) writer.decRefDeleter(old)
        message("top: switch to infos version=${infos.version}")
        val buffer = ByteBuffersDataOutput()
        ByteBuffersIndexOutput(buffer, "temporary", "temporary").use { infos.write(it) }
        val infosBytes = buffer.toArrayCopy()
        val filesMetaData = LinkedHashMap<String, FileMetaData>()
        for (info in infos.segments) {
            for (fileName in info.files()) {
                val metaData = checkNotNull(readLocalFileMetaData(fileName)) { "file \"$fileName\" is missing metadata" }
                check(fileName !in filesMetaData)
                filesMetaData[fileName] = metaData
            }
        }
        lastFileMetaData = filesMetaData
        message("top: set copyState primaryGen=$primaryGen version=${infos.version} files=${filesMetaData.keys}")
        copyState = CopyState(filesMetaData, infos.version, infos.generation, infosBytes, completedMergeFiles, primaryGen, infos)
        return true
    }

    override fun close() {
        state = "closing"
        message("top: close primary")
        // Lucene waits for remote copies here; a node driven from one thread cannot be waited on (ADR-0011).
        if (copyingCount > 0 && remoteCloseTimeoutMs != 0) message("pendingCopies: $copyingCount")
        curInfos?.let { writer.decRefDeleter(it) }
        curInfos = null
        mgr.close()
        writer.rollback()
        dir.close()
        state = "closed"
    }

    /**
     * Copies the files of a just-merged segment [info] to replicas before the merge is published, like Lucene's
     * `preCopyMergedSegmentFiles`.
     */
    protected abstract fun preCopyMergedSegmentFiles(info: SegmentCommitInfo, files: Map<String, FileMetaData>)

    /** [PrimaryNode.preCopyMergedSegmentFiles] as the warmer calls it. */
    internal fun preCopy(info: SegmentCommitInfo, files: Map<String, FileMetaData>) = preCopyMergedSegmentFiles(info, files)
}

/**
 * The merged-segment warmer a [PrimaryNode] installs: it pre-copies each merged segment to replicas before the
 * writer publishes it, like Lucene's `PreCopyMergedSegmentWarmer`.
 */
internal class PreCopyMergedSegmentWarmer(private val primary: PrimaryNode) : IndexWriter.IndexReaderWarmer {
    override fun warm(reader: com.oddlyclever.kucene.store.index.LeafReader) {
        val info = (reader as Lucene10LeafReader).getSegmentInfo()
        val filesMetaData = LinkedHashMap<String, FileMetaData>()
        for (fileName in info.files()) {
            filesMetaData[fileName] = checkNotNull(primary.readLocalFileMetaData(fileName))
        }
        primary.preCopy(info, filesMetaData)
        primary.message("top: done warm merge $info")
        primary.finishedMergedFiles.addAll(filesMetaData.keys)
    }
}
