package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.index.DirectoryReader
import com.oddlyclever.kucene.store.index.IndexCommit
import com.oddlyclever.kucene.store.index.StandardDirectoryReader

/**
 * A [DirectoryReader] over a Lucene 10 index, as Lucene's `StandardDirectoryReader`: opened from a directory, a
 * commit, or a writer (near-real-time), with [isCurrent] and `DirectoryReader.openIfChanged` behaving as Lucene's.
 * Open one with the `DirectoryReader.open` functions in this package.
 */
public class Lucene10DirectoryReader private constructor(
    directory: Directory,
    /** The store-level reader the leaves come from; search it with kucene-core's `IndexSearcher`. */
    public val storeReader: Lucene10StoreReader,
    internal val writer: Lucene10IndexWriter?,
    private val writerChange: Long,
    private val applyAllDeletes: Boolean,
    private val writeAllDeletes: Boolean,
) : StandardDirectoryReader(
    directory,
    storeReader.leaves().map { it.reader },
    version = storeReader.getVersion(),
    currentCheck = { currentCheck(directory, storeReader, writer, writerChange) },
    reopenHandler = { old -> reopen(old as Lucene10DirectoryReader) },
) {
    /** The commit this reader opened, as Lucene's `getIndexCommit`; for a near-real-time reader, the writer's last commit. */
    public fun getIndexCommit(): IndexCommit =
        storeReader.lucene10Reader.getIndexCommit(directory())
            ?: Lucene10IndexReader.listCommits(directory()).last()

    /** The segment infos this reader reads, as Lucene's `StandardDirectoryReader.getSegmentInfos`. */
    public fun getSegmentInfos(): SegmentInfos = storeReader.getSegmentInfos()

    override fun toString(): String = "StandardDirectoryReader(${storeReader.getSegmentInfos().segments.joinToString(" ") { it.info.name }})"

    internal companion object {
        fun open(dir: Directory): Lucene10DirectoryReader =
            Lucene10DirectoryReader(dir, Lucene10IndexReader.open(dir).asStoreReader(), null, 0L, false, false)

        fun open(commit: IndexCommit): Lucene10DirectoryReader =
            Lucene10DirectoryReader(
                commit.getDirectory(),
                Lucene10IndexReader.open(commit, Lucene10IndexReader.MIN_SUPPORTED_MAJOR).asStoreReader(),
                null, 0L, false, false,
            )

        fun open(writer: Lucene10IndexWriter, dir: Directory, applyAllDeletes: Boolean, writeAllDeletes: Boolean): Lucene10DirectoryReader {
            val reader = writer.openReader(writeAllDeletes)
            return Lucene10DirectoryReader(dir, reader.asStoreReader(), writer, writer.changeVersion, applyAllDeletes, writeAllDeletes)
        }

        private fun currentCheck(dir: Directory, store: Lucene10StoreReader, writer: Lucene10IndexWriter?, writerChange: Long): Boolean =
            if (writer != null) {
                writer.changeVersion == writerChange
            } else {
                val gen = SegmentInfos.lastCommitGeneration(dir.listAll())
                gen == store.getSegmentInfos().generation
            }

        private fun reopen(old: Lucene10DirectoryReader): DirectoryReader? {
            if (old.isCurrent()) return null
            return if (old.writer != null) {
                open(old.writer, old.directory(), old.applyAllDeletes, old.writeAllDeletes)
            } else {
                open(old.directory())
            }
        }
    }
}

/** Opens the latest commit in [directory], as Lucene's `DirectoryReader.open(Directory)`. */
public fun DirectoryReader.Companion.open(directory: Directory): DirectoryReader = Lucene10DirectoryReader.open(directory)

/** Opens [commit], as Lucene's `DirectoryReader.open(IndexCommit)`. */
public fun DirectoryReader.Companion.open(commit: IndexCommit): DirectoryReader = Lucene10DirectoryReader.open(commit)

/** Opens a near-real-time reader over [writer]'s current segments, as Lucene's `DirectoryReader.open(IndexWriter)`. */
public fun DirectoryReader.Companion.open(writer: IndexWriter): DirectoryReader = open(writer, true, false)

/**
 * Opens a near-real-time reader over [writer], as Lucene's `DirectoryReader.open(IndexWriter, boolean, boolean)`;
 * deletes are always applied, and [writeAllDeletes] also writes them to the segments' files.
 */
public fun DirectoryReader.Companion.open(writer: IndexWriter, applyAllDeletes: Boolean, writeAllDeletes: Boolean): DirectoryReader =
    Lucene10DirectoryReader.open(writer.delegate, writer.getDirectory(), applyAllDeletes, writeAllDeletes)

/**
 * Opens a near-real-time reader over [writer] if [oldReader] is no longer current, else returns `null`, as Lucene's
 * `DirectoryReader.openIfChanged(DirectoryReader, IndexWriter)`.
 */
public fun DirectoryReader.Companion.openIfChanged(oldReader: DirectoryReader, writer: IndexWriter): DirectoryReader? =
    openIfChanged(oldReader, writer, true)

/** As [openIfChanged] with [applyAllDeletes], as Lucene's `openIfChanged(DirectoryReader, IndexWriter, boolean)`. */
public fun DirectoryReader.Companion.openIfChanged(oldReader: DirectoryReader, writer: IndexWriter, applyAllDeletes: Boolean): DirectoryReader? {
    val old = oldReader as? Lucene10DirectoryReader
    if (old != null && old.isCurrent() && old.writer === writer.delegate) return null
    return open(writer, applyAllDeletes, false)
}

/**
 * Opens [commit] if [oldReader] reads a different one, else returns `null`, as Lucene's
 * `DirectoryReader.openIfChanged(DirectoryReader, IndexCommit)`.
 */
public fun DirectoryReader.Companion.openIfChanged(oldReader: DirectoryReader, commit: IndexCommit): DirectoryReader? {
    val old = oldReader as? Lucene10DirectoryReader
    if (old != null && old.getSegmentInfos().segmentsFileName == commit.getSegmentsFileName()) return null
    return open(commit)
}

/** Every commit in [directory], oldest first, as Lucene's `DirectoryReader.listCommits`. */
public fun DirectoryReader.Companion.listCommits(directory: Directory): List<IndexCommit> = Lucene10IndexReader.listCommits(directory)

/** A [com.oddlyclever.kucene.ReaderManager] over [directory]'s latest commit, as Lucene's `ReaderManager(Directory)`. */
public fun ReaderManager(directory: Directory): com.oddlyclever.kucene.ReaderManager =
    com.oddlyclever.kucene.ReaderManager(DirectoryReader.open(directory))

/** A [com.oddlyclever.kucene.ReaderManager] over [writer]'s near-real-time view, as Lucene's `ReaderManager(IndexWriter)`. */
public fun ReaderManager(writer: IndexWriter): com.oddlyclever.kucene.ReaderManager =
    com.oddlyclever.kucene.ReaderManager(DirectoryReader.open(writer))

/** A [com.oddlyclever.kucene.SearcherManager] over [directory]'s commits, as Lucene's `SearcherManager(Directory, SearcherFactory)`. */
public fun SearcherManager(
    directory: Directory,
    searcherFactory: com.oddlyclever.kucene.SearcherFactory? = null,
): com.oddlyclever.kucene.SearcherManager = com.oddlyclever.kucene.SearcherManager(
    DirectoryReader.open(directory),
    reopen = { r -> DirectoryReader.openIfChanged(r as DirectoryReader) },
    searcherFactory = searcherFactory ?: com.oddlyclever.kucene.SearcherFactory(),
)

/**
 * A [com.oddlyclever.kucene.SearcherManager] over [writer]'s near-real-time view, as Lucene's
 * `SearcherManager(IndexWriter, boolean, boolean, SearcherFactory)`.
 */
public fun SearcherManager(
    writer: IndexWriter,
    applyAllDeletes: Boolean = true,
    writeAllDeletes: Boolean = false,
    searcherFactory: com.oddlyclever.kucene.SearcherFactory? = null,
): com.oddlyclever.kucene.SearcherManager = com.oddlyclever.kucene.SearcherManager(
    DirectoryReader.open(writer, applyAllDeletes, writeAllDeletes),
    reopen = { r -> DirectoryReader.openIfChanged(r as DirectoryReader, writer, applyAllDeletes) },
    searcherFactory = searcherFactory ?: com.oddlyclever.kucene.SearcherFactory(),
)
