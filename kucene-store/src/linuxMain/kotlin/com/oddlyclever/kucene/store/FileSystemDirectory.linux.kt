@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.oddlyclever.kucene.store

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.linux.LOCK_EX
import platform.linux.LOCK_NB
import platform.linux.LOCK_UN
import platform.linux.SYS_flock
import platform.posix.EEXIST
import platform.posix.EINTR
import platform.posix.ENOENT
import platform.posix.EWOULDBLOCK
import platform.posix.O_CREAT
import platform.posix.O_EXCL
import platform.posix.O_RDONLY
import platform.posix.O_WRONLY
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.closedir
import platform.posix.errno
import platform.posix.fsync
import platform.posix.link
import platform.posix.mkdir
import platform.posix.open
import platform.posix.opendir
import platform.posix.pread
import platform.posix.readdir
import platform.posix.stat
import platform.posix.strerror
import platform.posix.syscall
import platform.posix.unlink

/**
 * POSIX filesystem [Directory] using positional `pread`, sequential `write`, `fsync`, and `flock`.
 */
public open class PosixFSDirectory(
    protected val rootPath: String,
) : Directory(), FileSystemBackedDirectory {
    override val directoryPath: String
        get() = rootPath
    init {
        ensureDirectories(rootPath)
    }

    override fun listAll(): List<String> {
        val dir = opendir(rootPath)
            ?: throw StoreException("Failed to open directory $rootPath: ${lastError()}")
        try {
            val names = mutableListOf<String>()
            while (true) {
                val entry = readdir(dir) ?: break
                val name = entry.pointed.d_name.toKString()
                if (name == "." || name == "..") continue
                memScoped {
                    val st = alloc<stat>()
                    if (stat(resolveSafe(name), st.ptr) == 0 && (st.st_mode.toInt() and S_IFMT) != S_IFDIR) {
                        names.add(name)
                    }
                }
            }
            return names.sorted()
        } finally {
            closedir(dir)
        }
    }

    override fun fileLength(name: String): Long {
        val full = resolveSafe(name)
        memScoped {
            val st = alloc<stat>()
            if (stat(full, st.ptr) != 0) {
                if (errno == ENOENT) throw FileNotFoundStoreException("File not found: $name")
                throw StoreException("stat failed for $name: ${lastError()}")
            }
            return st.st_size
        }
    }

    override fun deleteFile(name: String) {
        val full = resolveSafe(name)
        if (unlink(full) != 0) {
            if (errno == ENOENT) throw FileNotFoundStoreException("File not found: $name")
            throw StoreException("Failed to delete $name: ${lastError()}")
        }
    }

    override fun openInput(name: String): IndexInput {
        val full = resolveSafe(name)
        val fd = open(full, O_RDONLY, 0)
        if (fd < 0) {
            if (errno == ENOENT) throw FileNotFoundStoreException("File not found: $name")
            throw StoreException("Failed to open $name: ${lastError()}")
        }
        val size = memScoped {
            val st = alloc<stat>()
            if (platform.posix.fstat(fd, st.ptr) != 0) {
                val msg = lastError()
                platform.posix.close(fd)
                throw StoreException("fstat failed for $name: $msg")
            }
            st.st_size
        }
        return BufferedIndexInput(
            resourceDescription = "PosixIndexInput(path=$full)",
            source = LinuxRandomAccessSource(fd, size),
        )
    }

    override fun createOutput(name: String): IndexOutput {
        val full = resolveSafe(name)
        val fd = open(full, O_WRONLY or O_CREAT or O_EXCL, 0x1A4)
        if (fd < 0) {
            if (errno == EEXIST) throw FileAlreadyExistsStoreException("File already exists: $name")
            throw StoreException("Failed to create $name: ${lastError()}")
        }
        return LinuxIndexOutput(name, full, fd)
    }

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput {
        var counter = 0L
        while (true) {
            val idx = counter++
            val candidate = if (suffix.isEmpty()) "${prefix}_$idx.tmp" else "${prefix}_${suffix}_$idx.tmp"
            val full = resolveSafe(candidate)
            val fd = open(full, O_WRONLY or O_CREAT or O_EXCL, 0x1A4)
            if (fd >= 0) return LinuxIndexOutput(candidate, full, fd)
            if (errno != EEXIST) {
                throw StoreException("Failed to create temp output $candidate: ${lastError()}")
            }
        }
    }

    override fun rename(source: String, dest: String) {
        val src = resolveSafe(source)
        val dst = resolveSafe(dest)
        if (platform.posix.rename(src, dst) != 0) {
            if (errno == ENOENT) throw FileNotFoundStoreException("Source not found: $source")
            throw StoreException("Failed to rename $source to $dest: ${lastError()}")
        }
    }

    override fun sync(names: Collection<String>) {
        for (name in names) {
            val full = resolveSafe(name)
            val fd = open(full, O_RDONLY, 0)
            if (fd < 0) {
                if (errno == ENOENT) throw FileNotFoundStoreException("File not found for sync: $name")
                throw StoreException("Failed to open $name for sync: ${lastError()}")
            }
            try {
                if (fsync(fd) != 0) {
                    throw StoreException("fsync failed for $name: ${lastError()}")
                }
            } finally {
                platform.posix.close(fd)
            }
        }
    }

    override fun syncMetaData() {
        val dirFd = open(rootPath, O_RDONLY, 0)
        if (dirFd >= 0) {
            try {
                fsync(dirFd)
            } finally {
                platform.posix.close(dirFd)
            }
        }
    }

    override fun obtainLock(name: String): DirectoryLock {
        val full = resolveSafe(name)
        val fd = open(full, O_WRONLY or O_CREAT, 0x1A4)
        if (fd < 0) {
            throw LockObtainFailedException("Failed to open lock file $name: ${lastError()}")
        }
        if (syscall(SYS_flock.toLong(), fd, LOCK_EX or LOCK_NB) != 0L) {
            val err = errno
            val msg = lastError()
            platform.posix.close(fd)
            if (err == EWOULDBLOCK) throw LockObtainFailedException("Lock already held: $name")
            throw LockObtainFailedException("Failed to acquire lock $name: $msg")
        }
        return LinuxLock(fd, name)
    }

    override fun close(): Unit = Unit

    protected fun resolveSafe(name: String): String {
        require(name.isNotEmpty() && !name.contains('/') && !name.contains('\\') && name != "." && name != "..") {
            "Invalid flat directory filename: '$name'"
        }
        return if (rootPath.endsWith('/')) "$rootPath$name" else "$rootPath/$name"
    }

    private class LinuxRandomAccessSource(
        private val fd: Int,
        override val length: Long,
    ) : RandomAccessSource {
        override fun readFullyAt(position: Long, dest: ByteArray, offset: Int, length: Int) {
            if (position < 0L || position + length > this.length) {
                throw EndOfFileException("Read past EOF: pos=$position len=$length size=${this.length}")
            }
            if (length == 0) return
            var totalRead = 0
            dest.usePinned { pinned ->
                while (totalRead < length) {
                    val n = pread(
                        fd,
                        pinned.addressOf(offset + totalRead),
                        (length - totalRead).convert(),
                        position + totalRead,
                    ).toInt()
                    if (n < 0) {
                        if (errno == EINTR) continue
                        throw StoreException("pread failed at ${position + totalRead}: ${lastError()}")
                    }
                    if (n == 0) throw EndOfFileException("Unexpected EOF at ${position + totalRead}")
                    totalRead += n
                }
            }
        }

        override fun close() {
            platform.posix.close(fd)
        }
    }

    private class LinuxIndexOutput(
        name: String,
        path: String,
        private val fd: Int,
    ) : IndexOutput("PosixIndexOutput(path=$path)", name) {
        private val buffer = ByteArray(8192)
        private var bufPos = 0
        private var bytesWritten = 0L
        private val crc = Crc32()
        private var closed = false

        override val filePointer: Long get() = bytesWritten + bufPos
        override val checksum: Long get() = crc.value

        override fun writeByte(b: Byte) {
            checkOpen()
            if (bufPos >= buffer.size) flushBuffer()
            buffer[bufPos++] = b
            crc.update(b)
        }

        override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
            checkOpen()
            require(offset >= 0 && length >= 0 && offset + length <= src.size) {
                "Invalid range: offset=$offset length=$length size=${src.size}"
            }
            if (length == 0) return
            crc.update(src, offset, length)
            if (length <= buffer.size - bufPos) {
                src.copyInto(buffer, destinationOffset = bufPos, startIndex = offset, endIndex = offset + length)
                bufPos += length
                return
            }
            flushBuffer()
            if (length >= buffer.size) {
                writeFully(src, offset, length)
            } else {
                src.copyInto(buffer, destinationOffset = 0, startIndex = offset, endIndex = offset + length)
                bufPos = length
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                flushBuffer()
            } finally {
                platform.posix.close(fd)
            }
        }

        private fun flushBuffer() {
            if (bufPos > 0) {
                writeFully(buffer, 0, bufPos)
                bufPos = 0
            }
        }

        private fun writeFully(src: ByteArray, offset: Int, length: Int) {
            var written = 0
            src.usePinned { pinned ->
                while (written < length) {
                    val n = platform.posix.write(
                        fd,
                        pinned.addressOf(offset + written),
                        (length - written).convert(),
                    ).toInt()
                    if (n < 0) {
                        if (errno == EINTR) continue
                        throw StoreException("write failed to $name: ${lastError()}")
                    }
                    written += n
                }
            }
            bytesWritten += length
        }

        private fun checkOpen() {
            if (closed) throw StoreException("IndexOutput already closed: $name")
        }
    }

    private class LinuxLock(
        private val fd: Int,
        private val name: String,
    ) : DirectoryLock {
        private var released = false

        override fun ensureValid() {
            if (released) throw LockObtainFailedException("Lock already released: $name")
        }

        override fun close() {
            if (released) return
            released = true
            try {
                syscall(SYS_flock.toLong(), fd, LOCK_UN)
            } finally {
                platform.posix.close(fd)
            }
        }
    }
}

private fun ensureDirectories(path: String) {
    val clean = path.trimEnd('/')
    if (clean.isEmpty()) return
    var idx = if (clean.startsWith('/')) 1 else 0
    while (idx <= clean.length) {
        val next = clean.indexOf('/', idx)
        val sub = if (next == -1) clean else clean.substring(0, next)
        if (sub.isNotEmpty()) {
            val rc = mkdir(sub, 0x1ED.convert())
            if (rc != 0 && errno != EEXIST) {
                throw StoreException("Failed to create directory '$sub': ${lastError()}")
            }
        }
        if (next == -1) break
        idx = next + 1
    }
}

internal fun lastError(): String = strerror(errno)?.toKString() ?: "errno=$errno"

public actual fun openFileSystemDirectory(path: String): Directory = PosixFSDirectory(path)

private fun isValidFlatName(name: String): Boolean =
    name.isNotEmpty() && !name.contains('/') && !name.contains('\\') && name != "." && name != ".."

internal actual fun tryCreateHardLink(
    srcDirPath: String,
    srcFile: String,
    destDirPath: String,
    destFile: String,
): Boolean {
    if (!isValidFlatName(srcFile) || !isValidFlatName(destFile)) return false
    val srcPath = "${srcDirPath.trimEnd('/')}/$srcFile"
    val destPath = "${destDirPath.trimEnd('/')}/$destFile"
    return link(srcPath, destPath) == 0
}

internal actual fun openRafDirectory(path: String): Directory = PosixFSDirectory(path)

internal actual fun openDirectInput(dirPath: String, name: String, mergeBufferSize: Int): IndexInput? = null

internal actual fun createDirectOutput(dirPath: String, name: String, mergeBufferSize: Int): IndexOutput? = null
