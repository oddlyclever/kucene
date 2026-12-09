package com.oddlyclever.kucene.store

/**
 * Base [Directory] providing lifecycle open state (`ensureOpen`) and [LockFactory] integration,
 * matching Apache Lucene's `org.apache.lucene.store.BaseDirectory`.
 */
public abstract class BaseDirectory protected constructor(
    /** [LockFactory] used to obtain exclusive write locks on this directory. */
    protected val lockFactory: LockFactory,
) : Directory() {
    /** Whether this directory remains open for I/O. */
    protected var isOpen: Boolean = true

    final override fun obtainLock(name: String): Lock {
        ensureOpen()
        return lockFactory.obtainLock(this, name)
    }

    /** Throws [AlreadyClosedException] if this directory has been closed. */
    protected fun ensureOpen() {
        if (!isOpen) {
            throw AlreadyClosedException("this Directory is closed")
        }
    }

    override fun toString(): String = "${this::class.simpleName} lockFactory=$lockFactory"
}

/**
 * Filesystem-backed [BaseDirectory] delegating to [openFileSystemDirectory] (supported on JVM,
 * Android, Apple, Linux, and Windows; JS/WasmJS main thread throws
 * [UnsupportedOperationException]), matching Apache Lucene's `org.apache.lucene.store.FSDirectory`.
 */
public open class FSDirectory protected constructor(
    override val directoryPath: String,
    lockFactory: LockFactory = FSLockFactory.getDefault(),
    internal val backing: Directory = openFileSystemDirectory(directoryPath),
) : BaseDirectory(lockFactory), FileSystemBackedDirectory {
    private val pendingDeletes: LinkedHashSet<String> = LinkedHashSet()

    override fun listAll(): List<String> {
        ensureOpen()
        return backing.listAll().filter { it !in pendingDeletes }
    }

    override fun fileLength(name: String): Long {
        ensureOpen()
        return backing.fileLength(name)
    }

    override fun deleteFile(name: String) {
        ensureOpen()
        try {
            backing.deleteFile(name)
            pendingDeletes.remove(name)
        } catch (e: FileNotFoundStoreException) {
            throw e
        } catch (_: StoreException) {
            pendingDeletes.add(name)
        }
    }

    override fun openInput(name: String): IndexInput {
        ensureOpen()
        return backing.openInput(name)
    }

    override fun createOutput(name: String): IndexOutput {
        ensureOpen()
        pendingDeletes.remove(name)
        return backing.createOutput(name)
    }

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput {
        ensureOpen()
        return backing.createTempOutput(prefix, suffix)
    }

    override fun rename(source: String, dest: String) {
        ensureOpen()
        backing.rename(source, dest)
        pendingDeletes.remove(dest)
    }

    override fun sync(names: Collection<String>) {
        ensureOpen()
        backing.sync(names)
    }

    override fun syncMetaData() {
        ensureOpen()
        backing.syncMetaData()
    }

    /** Attempts deletion of any files previously marked for pending delete. */
    public fun deletePendingFiles() {
        ensureOpen()
        val it = pendingDeletes.iterator()
        while (it.hasNext()) {
            val f = it.next()
            try {
                backing.deleteFile(f)
                it.remove()
            } catch (_: FileNotFoundStoreException) {
                it.remove()
            } catch (_: StoreException) {
            }
        }
    }

    override fun getPendingDeletions(): Set<String> = pendingDeletes.toSet()

    override fun close() {
        isOpen = false
        backing.close()
    }

    override fun toString(): String = "${this::class.simpleName}@$directoryPath lockFactory=$lockFactory"

    public companion object {
        /** Opens the platform filesystem [FSDirectory] at [path] with optional [lockFactory]. */
        public fun open(
            path: String,
            lockFactory: LockFactory = FSLockFactory.getDefault(),
        ): FSDirectory = FSDirectory(path, lockFactory, openFileSystemDirectory(path))

        /** Lists visible non-hidden file names in [dir]. */
        public fun listAll(dir: FSDirectory): List<String> = dir.listAll()
    }
}

/**
 * Standard non-memory-mapped filesystem [FSDirectory] delegating to [openFileSystemDirectory]
 * (supported on JVM, Android, Apple, Linux, and Windows; JS/WasmJS main thread throws
 * [UnsupportedOperationException]), matching Apache Lucene's
 * `org.apache.lucene.store.NIOFSDirectory`.
 */
public open class NIOFSDirectory(
    directoryPath: String,
    lockFactory: LockFactory = FSLockFactory.getDefault(),
) : FSDirectory(directoryPath, lockFactory, openFileSystemDirectory(directoryPath))

/**
 * Composite [Directory] routing files by filename extension between primary and secondary
 * directories, matching Apache Lucene's `org.apache.lucene.store.FileSwitchDirectory`.
 */
public open class FileSwitchDirectory(
    private val primaryExtensions: Set<String>,
    private val primaryDirValue: Directory,
    private val secondaryDirValue: Directory,
    private val doClose: Boolean,
) : Directory() {
    /** Returns the primary [Directory] storing files whose extensions match `primaryExtensions`. */
    public fun getPrimaryDir(): Directory = primaryDirValue

    /** Returns the secondary fallback [Directory]. */
    public fun getSecondaryDir(): Directory = secondaryDirValue

    private fun getDirectory(name: String): Directory =
        if (getExtension(name) in primaryExtensions) primaryDirValue else secondaryDirValue

    override fun obtainLock(name: String): DirectoryLock = primaryDirValue.obtainLock(name)

    override fun close() {
        if (!doClose) return
        var firstError: Throwable? = null
        try {
            primaryDirValue.close()
        } catch (t: Throwable) {
            firstError = t
        }
        try {
            secondaryDirValue.close()
        } catch (t: Throwable) {
            if (firstError == null) firstError = t else firstError.addSuppressed(t)
        }
        if (firstError != null) throw firstError
    }

    override fun listAll(): List<String> {
        val merged = LinkedHashSet<String>()
        for (f in primaryDirValue.listAll()) {
            if (getExtension(f) in primaryExtensions) merged.add(f)
        }
        for (f in secondaryDirValue.listAll()) {
            if (getExtension(f) !in primaryExtensions) merged.add(f)
        }
        return merged.sorted()
    }

    override fun deleteFile(name: String): Unit = getDirectory(name).deleteFile(name)

    override fun fileLength(name: String): Long = getDirectory(name).fileLength(name)

    override fun createOutput(name: String): IndexOutput =
        getDirectory(name).createOutput(name)

    override fun createOutput(name: String, context: IOContext): IndexOutput =
        getDirectory(name).createOutput(name, context)

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput =
        getDirectory(suffix).createTempOutput(prefix, suffix)

    override fun createTempOutput(prefix: String, suffix: String, context: IOContext): IndexOutput =
        getDirectory(suffix).createTempOutput(prefix, suffix, context)

    override fun sync(names: Collection<String>) {
        val primaryNames = ArrayList<String>()
        val secondaryNames = ArrayList<String>()
        for (name in names) {
            if (getExtension(name) in primaryExtensions) primaryNames.add(name) else secondaryNames.add(name)
        }
        if (primaryNames.isNotEmpty()) primaryDirValue.sync(primaryNames)
        if (secondaryNames.isNotEmpty()) secondaryDirValue.sync(secondaryNames)
    }

    override fun rename(source: String, dest: String) {
        val srcDir = getDirectory(source)
        val dstDir = getDirectory(dest)
        if (srcDir === dstDir) {
            srcDir.rename(source, dest)
        } else {
            dstDir.copyFrom(srcDir, source, dest)
            srcDir.deleteFile(source)
        }
    }

    override fun syncMetaData() {
        primaryDirValue.syncMetaData()
        secondaryDirValue.syncMetaData()
    }

    override fun openInput(name: String): IndexInput = getDirectory(name).openInput(name)

    override fun openInput(name: String, context: IOContext): IndexInput =
        getDirectory(name).openInput(name, context)

    override fun getPendingDeletions(): Set<String> =
        primaryDirValue.getPendingDeletions() + secondaryDirValue.getPendingDeletions()

    public companion object {
        /** Extracts the trailing extension (without `.`) from [name], or `""` if none. */
        public fun getExtension(name: String): String {
            val i = name.lastIndexOf('.')
            return if (i == -1) "" else name.substring(i + 1)
        }
    }
}

/**
 * [FilterDirectory] caching newly flushed/small segments in RAM via [ByteBuffersDirectory] before
 * syncing them down to disk, matching Apache Lucene's
 * `org.apache.lucene.store.NRTCachingDirectory`.
 */
public open class NRTCachingDirectory(
    delegate: Directory,
    maxMergeSizeMB: Double,
    maxCachedMB: Double,
) : FilterDirectory(delegate), Accountable {
    private val cache: ByteBuffersDirectory = ByteBuffersDirectory()
    private val maxMergeSizeBytes: Long = (maxMergeSizeMB * 1024.0 * 1024.0).toLong()
    private val maxCachedBytes: Long = (maxCachedMB * 1024.0 * 1024.0).toLong()

    /** Lists names of files currently cached in memory. */
    public fun listCachedFiles(): List<String> = cache.listAll()

    override fun listAll(): List<String> {
        val merged = LinkedHashSet<String>()
        merged.addAll(cache.listAll())
        merged.addAll(delegate.listAll())
        return merged.sorted()
    }

    override fun deleteFile(name: String) {
        if (cache.fileExists(name)) {
            cache.deleteFile(name)
        } else {
            delegate.deleteFile(name)
        }
    }

    override fun fileLength(name: String): Long =
        if (cache.fileExists(name)) cache.fileLength(name) else delegate.fileLength(name)

    override fun createOutput(name: String): IndexOutput = createOutput(name, IOContext.DEFAULT)

    override fun createOutput(name: String, context: IOContext): IndexOutput {
        if (doCacheWrite(name, context)) {
            return cache.createOutput(name, context)
        }
        return delegate.createOutput(name, context)
    }

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput =
        createTempOutput(prefix, suffix, IOContext.DEFAULT)

    override fun createTempOutput(prefix: String, suffix: String, context: IOContext): IndexOutput {
        val out = cache.createTempOutput(prefix, suffix, context)
        if (doCacheWrite(out.name, context)) {
            return out
        }
        out.close()
        cache.deleteFile(out.name)
        return delegate.createTempOutput(prefix, suffix, context)
    }

    override fun openInput(name: String): IndexInput = openInput(name, IOContext.DEFAULT)

    override fun openInput(name: String, context: IOContext): IndexInput =
        if (cache.fileExists(name)) cache.openInput(name, context) else delegate.openInput(name, context)

    override fun rename(source: String, dest: String) {
        unCache(source)
        delegate.rename(source, dest)
    }

    override fun sync(names: Collection<String>) {
        for (name in names) {
            unCache(name)
        }
        delegate.sync(names)
    }

    override fun close() {
        for (name in cache.listAll()) {
            unCache(name)
        }
        cache.close()
        delegate.close()
    }

    /** Returns `true` if a new output for [name] under [context] should be buffered in RAM cache. */
    protected open fun doCacheWrite(name: String, context: IOContext): Boolean {
        val bytes = when {
            context.mergeInfo() != null -> context.mergeInfo()!!.estimatedMergeBytes
            context.flushInfo() != null -> context.flushInfo()!!.estimatedSegmentSize
            else -> 0L
        }
        return bytes <= maxMergeSizeBytes && ramBytesUsed() + bytes <= maxCachedBytes
    }

    private fun unCache(fileName: String) {
        if (!cache.fileExists(fileName)) return
        delegate.copyFrom(cache, fileName, fileName, IOContext.DEFAULT)
        cache.deleteFile(fileName)
    }

    override fun ramBytesUsed(): Long {
        var total = 0L
        for (f in cache.listAll()) {
            total += cache.fileLength(f)
        }
        return total
    }

    override fun toString(): String = "NRTCachingDirectory($delegate)"
}

/**
 * [FilterDirectory] recording every newly created, copied, or renamed destination file name,
 * matching Apache Lucene's `org.apache.lucene.store.TrackingDirectoryWrapper`.
 */
public class TrackingDirectoryWrapper(
    delegate: Directory,
) : FilterDirectory(delegate) {
    private val createdFileNames: LinkedHashSet<String> = LinkedHashSet()

    override fun deleteFile(name: String) {
        delegate.deleteFile(name)
        createdFileNames.remove(name)
    }

    override fun createOutput(name: String): IndexOutput =
        delegate.createOutput(name).also { createdFileNames.add(name) }

    override fun createOutput(name: String, context: IOContext): IndexOutput =
        delegate.createOutput(name, context).also { createdFileNames.add(name) }

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput =
        delegate.createTempOutput(prefix, suffix).also { createdFileNames.add(it.name) }

    override fun createTempOutput(prefix: String, suffix: String, context: IOContext): IndexOutput =
        delegate.createTempOutput(prefix, suffix, context).also { createdFileNames.add(it.name) }

    override fun copyFrom(from: Directory, src: String, dest: String) {
        delegate.copyFrom(from, src, dest)
        createdFileNames.add(dest)
    }

    override fun copyFrom(from: Directory, src: String, dest: String, context: IOContext) {
        delegate.copyFrom(from, src, dest, context)
        createdFileNames.add(dest)
    }

    override fun rename(source: String, dest: String) {
        delegate.rename(source, dest)
        createdFileNames.remove(source)
        createdFileNames.add(dest)
    }

    /** Returns an immutable snapshot of all files currently tracked as created since last clear. */
    public fun getCreatedFiles(): Set<String> = createdFileNames.toSet()

    /** Clears all tracked file names. */
    public fun clearCreatedFiles() {
        createdFileNames.clear()
    }
}
