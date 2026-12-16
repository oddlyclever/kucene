package com.oddlyclever.kucene.replicator.nrt

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.ReferenceManager
import com.oddlyclever.kucene.SearcherFactory
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexReader
import com.oddlyclever.kucene.compat.lucene10.asStoreReader
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.FileDeleter

/** Reference-counts a replica's files and deletes those nothing holds, like Lucene's `ReplicaFileDeleter`. */
internal class ReplicaFileDeleter(private val node: Node, private val dir: Directory) {
    private val fileDeleter = FileDeleter(dir) { type, s -> if (type == FileDeleter.MsgType.FILE && node.isVerboseFiles()) node.message(s) }

    fun incRef(fileNames: Collection<String>) = fileDeleter.incRef(fileNames)

    fun decRef(fileNames: Collection<String>) = fileDeleter.decRef(fileNames)

    fun getRefCount(fileName: String): Int = fileDeleter.getRefCount(fileName)

    fun deleteIfNoRef(fileName: String) = fileDeleter.deleteFileIfNoRef(fileName)

    fun forceDeleteFile(fileName: String) = fileDeleter.forceDelete(fileName)

    /** Deletes every file nothing holds, other than the lock and [segmentsFileName], as Lucene's `deleteUnknownFiles`. */
    fun deleteUnknownFiles(segmentsFileName: String?) {
        val toDelete = fileDeleter.getUnrefedFiles().toMutableSet()
        for (fileName in dir.listAll()) {
            if (!fileDeleter.exists(fileName) && fileName != "write.lock" && fileName != segmentsFileName) {
                node.message("will delete unknown file \"$fileName\"")
                toDelete += fileName
            }
        }
        fileDeleter.deleteFilesIfNoRef(toDelete)
    }
}

/**
 * Hands out searchers over the segment infos a replica last switched to, like Lucene's `SegmentInfosSearcherManager`.
 */
internal class SegmentInfosSearcherManager private constructor(
    initial: IndexSearcher,
    private val dir: Directory,
    private val node: Node,
    private var currentInfos: SegmentInfos,
    private val searcherFactory: SearcherFactory,
) : ReferenceManager<IndexSearcher>(initial) {
    constructor(dir: Directory, node: Node, infosIn: SegmentInfos, searcherFactory: SearcherFactory) : this(
        searcherFactory.newSearcher(Lucene10IndexReader.open(dir, infosIn).asStoreReader(), null),
        dir,
        node,
        infosIn,
        searcherFactory,
    ) {
        node.message("SegmentInfosSearcherManager.init: use incoming infos version=${infosIn.version}")
    }

    override fun getRefCount(reference: IndexSearcher): Int = reference.reader.getRefCount()

    override fun tryIncRef(reference: IndexSearcher): Boolean = reference.reader.tryIncRef()

    override fun decRef(reference: IndexSearcher) = reference.reader.decRef()

    /** The infos searchers currently read. */
    fun getCurrentInfos(): SegmentInfos = currentInfos

    /** Switches to [infos], carrying over the commit generation, and refreshes, as Lucene's `setCurrentInfos`. */
    fun setCurrentInfos(infos: SegmentInfos) {
        infos.updateGeneration(currentInfos)
        node.message("mgr.setCurrentInfos: carry over infos gen=${infos.segmentsFileName}")
        currentInfos = infos
        maybeRefresh()
    }

    override fun refreshIfNeeded(referenceToRefresh: IndexSearcher): IndexSearcher {
        val r = Lucene10IndexReader.open(dir, currentInfos).asStoreReader()
        node.message("refreshed to version=${currentInfos.version}")
        return searcherFactory.newSearcher(r, referenceToRefresh.reader)
    }
}
