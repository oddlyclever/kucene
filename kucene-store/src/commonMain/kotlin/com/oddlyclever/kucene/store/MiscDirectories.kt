package com.oddlyclever.kucene.store

/**
 * [FilterDirectory] overriding [copyFrom] to create filesystem hard links when both source and
 * destination unwrap to [FileSystemBackedDirectory] instances on a supporting filesystem, falling
 * back transparently to byte copying when hard-linking is unavailable or unsupported.
 *
 * Mirrors Apache Lucene's `org.apache.lucene.misc.store.HardlinkCopyDirectoryWrapper`.
 *
 * **Note:** Since write-once index files are never mutated after creation, sharing storage via a
 * hard link is safe and avoids redundant disk I/O during index replication or backup.
 */
public class HardlinkCopyDirectoryWrapper(
    delegate: Directory,
) : FilterDirectory(delegate) {
    override fun copyFrom(from: Directory, src: String, dest: String) {
        val fromUnwrapped = unwrap(from)
        val toUnwrapped = unwrap(this)
        if (fromUnwrapped is FileSystemBackedDirectory && toUnwrapped is FileSystemBackedDirectory) {
            if (tryCreateHardLink(fromUnwrapped.directoryPath, src, toUnwrapped.directoryPath, dest)) {
                return
            }
        }
        delegate.copyFrom(from, src, dest)
    }
}

/**
 * [FilterDirectory] bypassing OS page cache (using `Direct I/O` where supported by the host JVM
 * and filesystem) for large segment merges, while delegating smaller files and normal reads/writes
 * to [delegate], matching Apache Lucene's `org.apache.lucene.misc.store.DirectIODirectory`.
 */
public open class DirectIODirectory(
    delegate: Directory,
    /** Aligned merge I/O buffer size in bytes (defaults to [DEFAULT_MERGE_BUFFER_SIZE]). */
    public val mergeBufferSize: Int = DEFAULT_MERGE_BUFFER_SIZE,
    /** Minimum estimated merge size or file length in bytes required to use direct I/O. */
    public val minBytesDirect: Long = DEFAULT_MIN_BYTES_DIRECT,
) : FilterDirectory(delegate) {
    /** Creates a [DirectIODirectory] with default buffer and threshold settings. */
    public constructor(delegate: Directory) : this(
        delegate = delegate,
        mergeBufferSize = DEFAULT_MERGE_BUFFER_SIZE,
        minBytesDirect = DEFAULT_MIN_BYTES_DIRECT,
    )

    private var isOpen: Boolean = true

    init {
        require(mergeBufferSize > 0) { "mergeBufferSize must be > 0 (got $mergeBufferSize)" }
        require(minBytesDirect >= 0L) { "minBytesDirect must be >= 0 (got $minBytesDirect)" }
    }

    /** Path of the underlying [FileSystemBackedDirectory], or `null` if [delegate] is non-filesystem. */
    public val directoryPath: String?
        get() = (unwrap(delegate) as? FileSystemBackedDirectory)?.directoryPath

    /** Ensures this directory wrapper has not been closed, throwing [StoreException] otherwise. */
    protected fun ensureOpen() {
        if (!isOpen) {
            throw StoreException("This Directory is closed")
        }
    }

    /**
     * Determines whether direct I/O should be used for [name] given [category], optional
     * [estimatedMergeBytes], and optional [fileLength].
     */
    public open fun useDirectIO(
        name: String,
        category: WriteCategory,
        estimatedMergeBytes: Long? = null,
        fileLength: Long? = null,
    ): Boolean =
        category == WriteCategory.MERGE &&
            (estimatedMergeBytes == null || estimatedMergeBytes >= minBytesDirect) &&
            (fileLength == null || fileLength >= minBytesDirect)

    override fun openInput(name: String): IndexInput =
        openInput(name, WriteCategory.DEFAULT, null)

    /**
     * Opens [name] for reading, using direct I/O when [useDirectIO] returns `true` and the
     * underlying filesystem supports it, otherwise delegating to [delegate].
     */
    public open fun openInput(
        name: String,
        category: WriteCategory,
        estimatedMergeBytes: Long? = null,
    ): IndexInput {
        ensureOpen()
        val len = fileLength(name)
        val dirPath = directoryPath
        if (dirPath != null && useDirectIO(name, category, estimatedMergeBytes, len)) {
            openDirectInput(dirPath, name, mergeBufferSize)?.let { return it }
        }
        return delegate.openInput(name)
    }

    override fun createOutput(name: String): IndexOutput =
        createOutput(name, WriteCategory.DEFAULT, null)

    /**
     * Creates [name] for writing, using direct I/O when [useDirectIO] returns `true` and the
     * underlying filesystem supports it, otherwise delegating to [delegate].
     */
    public open fun createOutput(
        name: String,
        category: WriteCategory,
        estimatedMergeBytes: Long? = null,
    ): IndexOutput {
        ensureOpen()
        val dirPath = directoryPath
        if (dirPath != null && useDirectIO(name, category, estimatedMergeBytes, null)) {
            createDirectOutput(dirPath, name, mergeBufferSize)?.let { return it }
        }
        return delegate.createOutput(name)
    }

    override fun close() {
        isOpen = false
        super.close()
    }

    public companion object {
        /** Default merge I/O buffer size (`256 KiB`). */
        public const val DEFAULT_MERGE_BUFFER_SIZE: Int = 256 * 1024

        /** Default minimum merge or file size before direct I/O engages (`10 MiB`). */
        public const val DEFAULT_MIN_BYTES_DIRECT: Long = 10L * 1024L * 1024L
    }
}

/**
 * Legacy filesystem [Directory] reading files through platform random-access file APIs (synchronizing
 * concurrent reads per file on JVM/Android `RandomAccessFile`, or delegating to the native
 * positional directory on native targets), matching Apache Lucene's
 * `org.apache.lucene.misc.store.RAFDirectory`.
 *
 * Browser targets throw [UnsupportedOperationException] since no synchronous path-based filesystem
 * exists in the browser main thread.
 */
public open class RAFDirectory private constructor(
    private val rootPath: String,
    delegate: Directory,
) : FilterDirectory(delegate), FileSystemBackedDirectory {
    /** Opens (or creates) a [RAFDirectory] rooted at filesystem [path]. */
    public constructor(path: String) : this(path, openRafDirectory(path))

    override val directoryPath: String
        get() = rootPath

    /** Filesystem path backing this directory. */
    public val path: String
        get() = rootPath
}
