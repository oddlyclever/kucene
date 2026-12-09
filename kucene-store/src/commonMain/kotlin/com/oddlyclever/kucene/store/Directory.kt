package com.oddlyclever.kucene.store

/**
 * Exclusive writer lock held by an index writer on a [Directory].
 */
public interface DirectoryLock : AutoCloseable {
    /** Throws [LockObtainFailedException] if this lock is no longer valid. */
    public fun ensureValid()
}

/**
 * Flat-namespace collection of write-once files providing random-access reads, sequential outputs,
 * atomic renames, explicit durability barriers, and writer locking.
 */
public abstract class Directory : AutoCloseable {
    /** Returns all file names in this directory sorted lexicographically. */
    public abstract fun listAll(): List<String>

    /** Returns the byte length of [name], throwing [FileNotFoundStoreException] if absent. */
    public abstract fun fileLength(name: String): Long

    /** Deletes [name], throwing [FileNotFoundStoreException] if absent. */
    public abstract fun deleteFile(name: String)

    /** Opens [name] for synchronous random-access reading. */
    public abstract fun openInput(name: String): IndexInput

    /** Opens [name] for synchronous random-access reading with [context] hints. */
    public open fun openInput(name: String, context: IOContext): IndexInput = openInput(name)

    /** Opens [name] wrapped in a [ChecksumIndexInput]. */
    public open fun openChecksumInput(name: String): ChecksumIndexInput =
        ChecksumIndexInput(openInput(name))

    /**
     * Creates a new file [name] for sequential writing, throwing
     * [FileAlreadyExistsStoreException] if it already exists.
     */
    public abstract fun createOutput(name: String): IndexOutput

    /** Creates a new file [name] for sequential writing with [context] hints. */
    public open fun createOutput(name: String, context: IOContext): IndexOutput = createOutput(name)

    /**
     * Creates a unique temporary file whose name starts with [prefix] and ends with `.tmp`.
     */
    public abstract fun createTempOutput(prefix: String, suffix: String = ""): IndexOutput

    /** Creates a unique temporary file with [context] hints. */
    public open fun createTempOutput(prefix: String, suffix: String, context: IOContext): IndexOutput =
        createTempOutput(prefix, suffix)

    /** Atomically renames [source] to [dest], replacing [dest] if it already exists. */
    public abstract fun rename(source: String, dest: String)

    /** Flushes any buffered writes for all files in [names] to durable storage (`fsync`). */
    public abstract fun sync(names: Collection<String>)

    /** Flushes directory metadata (such as file creations and renames) to durable storage. */
    public abstract fun syncMetaData()

    /** Acquires an exclusive lock named [name], throwing [LockObtainFailedException] if held. */
    public abstract fun obtainLock(name: String): DirectoryLock

    /** Returns file names queued for deferred deletion (if any). */
    public open fun getPendingDeletions(): Set<String> = emptySet()

    /** Copies file [src] from [from] into [dest] inside this directory with [context] hints. */
    public open fun copyFrom(from: Directory, src: String, dest: String, context: IOContext): Unit =
        copyFrom(from, src, dest)

    /**
     * Copies file [src] from [from] into [dest] inside this directory.
     */
    public open fun copyFrom(from: Directory, src: String, dest: String) {
        var success = false
        var outputCreated = false
        try {
            from.openInput(src).use { input ->
                val out = createOutput(dest)
                outputCreated = true
                out.use { output ->
                    val len = input.length
                    val buf = ByteArray(minOf(len, 8192L).toInt().coerceAtLeast(1))
                    var remaining = len
                    while (remaining > 0L) {
                        val toRead = minOf(remaining, buf.size.toLong()).toInt()
                        input.readBytes(buf, 0, toRead)
                        output.writeBytes(buf, 0, toRead)
                        remaining -= toRead
                    }
                }
            }
            success = true
        } finally {
            if (outputCreated && !success) {
                try {
                    deleteFile(dest)
                } catch (_: Throwable) {
                }
            }
        }
    }
}

/**
 * Capability interface implemented by filesystem-backed [Directory] implementations exposing their
 * root [directoryPath] for wrappers such as [HardlinkCopyDirectoryWrapper] and [DirectIODirectory].
 */
public interface FileSystemBackedDirectory {
    /** Canonical/raw path to the backing filesystem directory. */
    public val directoryPath: String
}

/**
 * Pure-Kotlin in-memory [Directory] suitable for tests, small bundled indexes, and Web/fallback use.
 */
public class ByteArrayDirectory : Directory() {
    private val files = mutableMapOf<String, ByteArray>()
    private val activeLocks = mutableSetOf<String>()
    private var tempCounter = 0L
    private var closed = false

    override fun listAll(): List<String> {
        checkOpen()
        return files.keys.sorted()
    }

    override fun fileLength(name: String): Long {
        checkOpen()
        return (files[name] ?: throw FileNotFoundStoreException("File not found: $name")).size.toLong()
    }

    override fun deleteFile(name: String) {
        checkOpen()
        if (files.remove(name) == null) {
            throw FileNotFoundStoreException("File not found: $name")
        }
    }

    override fun openInput(name: String): IndexInput {
        checkOpen()
        val bytes = files[name] ?: throw FileNotFoundStoreException("File not found: $name")
        return BufferedIndexInput(
            resourceDescription = "ByteArrayIndexInput(name=$name)",
            source = ByteArrayRandomAccessSource(bytes),
        )
    }

    override fun createOutput(name: String): IndexOutput {
        checkOpen()
        if (name in files) {
            throw FileAlreadyExistsStoreException("File already exists: $name")
        }
        return InMemoryIndexOutput(name)
    }

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput {
        checkOpen()
        while (true) {
            val idx = tempCounter++
            val candidate = if (suffix.isEmpty()) "${prefix}_$idx.tmp" else "${prefix}_${suffix}_$idx.tmp"
            if (candidate !in files) {
                return InMemoryIndexOutput(candidate)
            }
        }
    }

    override fun rename(source: String, dest: String) {
        checkOpen()
        val bytes = files.remove(source) ?: throw FileNotFoundStoreException("Source not found: $source")
        files[dest] = bytes
    }

    override fun sync(names: Collection<String>) {
        checkOpen()
        for (name in names) {
            if (name !in files) throw FileNotFoundStoreException("Cannot sync missing file: $name")
        }
    }

    override fun syncMetaData() {
        checkOpen()
    }

    override fun obtainLock(name: String): DirectoryLock {
        checkOpen()
        if (!activeLocks.add(name)) {
            throw LockObtainFailedException("Lock already held: $name")
        }
        return InMemoryLock(name)
    }

    /** Returns a defensive copy of [name]'s committed bytes, or throws if absent. */
    public fun toByteArray(name: String): ByteArray {
        checkOpen()
        return (files[name] ?: throw FileNotFoundStoreException("File not found: $name")).copyOf()
    }

    override fun close() {
        closed = true
    }

    private fun checkOpen() {
        if (closed) throw StoreException("Directory already closed")
    }

    private inner class InMemoryLock(private val lockName: String) : DirectoryLock {
        private var released = false

        override fun ensureValid() {
            if (closed || released || lockName !in activeLocks) {
                throw LockObtainFailedException("Lock is no longer valid: $lockName")
            }
        }

        override fun close() {
            if (!released) {
                released = true
                activeLocks.remove(lockName)
            }
        }
    }

    private inner class InMemoryIndexOutput(name: String) : IndexOutput("ByteArrayIndexOutput(name=$name)", name) {
        private val out = ByteArrayDataOutput()
        private val crc = Crc32()
        private var outputClosed = false

        init {
            // Reserve name immediately so concurrent createOutput fails.
            files[name] = ByteArray(0)
        }

        override val filePointer: Long get() = out.size.toLong()
        override val checksum: Long get() = crc.value

        override fun writeByte(b: Byte) {
            checkOutputOpen()
            out.writeByte(b)
            crc.update(b)
        }

        override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
            checkOutputOpen()
            out.writeBytes(src, offset, length)
            if (length > 0) crc.update(src, offset, length)
        }

        override fun close() {
            if (outputClosed) return
            outputClosed = true
            files[name] = out.toByteArray()
        }

        private fun checkOutputOpen() {
            if (outputClosed) throw StoreException("IndexOutput already closed: $name")
        }
    }
}

/**
 * Opens a platform-native filesystem [Directory] rooted at [path], creating the directory if needed.
 *
 * Uses `FileChannel` positional I/O on JVM and Android (with `MMapDirectory` available on JVM),
 * POSIX `pread`/`fsync`/`flock` on Apple and Linux native targets (with `PosixMMapDirectory`
 * available via `openMMapDirectory`), Win32 `CreateFileW`/`ReadFile`/`LockFileEx` on Windows
 * native, and throws [UnsupportedOperationException] on browser targets where no synchronous
 * path-based filesystem exists (use [OpfsSyncDirectory] with a Web Worker OPFS
 * `FileSystemSyncAccessHandle`, or [ByteArrayDirectory]).
 */
public expect fun openFileSystemDirectory(path: String): Directory

internal expect fun tryCreateHardLink(
    srcDirPath: String,
    srcFile: String,
    destDirPath: String,
    destFile: String,
): Boolean

internal expect fun openRafDirectory(path: String): Directory

internal expect fun openDirectInput(
    dirPath: String,
    name: String,
    mergeBufferSize: Int,
): IndexInput?

internal expect fun createDirectOutput(
    dirPath: String,
    name: String,
    mergeBufferSize: Int,
): IndexOutput?
