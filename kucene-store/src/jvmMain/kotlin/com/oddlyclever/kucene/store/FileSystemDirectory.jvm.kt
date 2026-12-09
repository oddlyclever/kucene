package com.oddlyclever.kucene.store

import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries

/**
 * Filesystem [Directory] backed by Java NIO [FileChannel] positional I/O and OS file locks.
 */
public open class FileChannelDirectory(
    protected val root: Path,
) : Directory(), FileSystemBackedDirectory {
    override val directoryPath: String
        get() = root.toString()
    init {
        Files.createDirectories(root)
    }

    override fun listAll(): List<String> =
        try {
            root.listDirectoryEntries()
                .filter { !it.isDirectory() }
                .map { it.fileName.toString() }
                .sorted()
        } catch (e: IOException) {
            throw StoreException("Failed to list directory $root", e)
        }

    override fun fileLength(name: String): Long {
        val file = resolveSafe(name)
        if (!file.exists()) throw FileNotFoundStoreException("File not found: $name")
        return try {
            file.fileSize()
        } catch (e: IOException) {
            throw StoreException("Failed to read file length for $name", e)
        }
    }

    override fun deleteFile(name: String) {
        val file = resolveSafe(name)
        try {
            Files.delete(file)
        } catch (e: NoSuchFileException) {
            throw FileNotFoundStoreException("File not found: $name", e)
        } catch (e: IOException) {
            throw StoreException("Failed to delete $name", e)
        }
    }

    override fun openInput(name: String): IndexInput {
        val file = resolveSafe(name)
        val channel = try {
            FileChannel.open(file, StandardOpenOption.READ)
        } catch (e: NoSuchFileException) {
            throw FileNotFoundStoreException("File not found: $name", e)
        } catch (e: IOException) {
            throw StoreException("Failed to open input $name", e)
        }
        return BufferedIndexInput(
            resourceDescription = "FileChannelIndexInput(path=$file)",
            source = FileChannelRandomAccessSource(channel),
        )
    }

    override fun createOutput(name: String): IndexOutput {
        val file = resolveSafe(name)
        val channel = try {
            FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        } catch (e: FileAlreadyExistsException) {
            throw FileAlreadyExistsStoreException("File already exists: $name", e)
        } catch (e: IOException) {
            throw StoreException("Failed to create output $name", e)
        }
        return FileChannelIndexOutput(name, file, channel)
    }

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput {
        var counter = 0L
        while (true) {
            val idx = counter++
            val candidate = if (suffix.isEmpty()) "${prefix}_$idx.tmp" else "${prefix}_${suffix}_$idx.tmp"
            val file = resolveSafe(candidate)
            try {
                val channel = FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
                return FileChannelIndexOutput(candidate, file, channel)
            } catch (_: FileAlreadyExistsException) {
                continue
            } catch (e: IOException) {
                throw StoreException("Failed to create temp output $candidate", e)
            }
        }
    }

    override fun rename(source: String, dest: String) {
        val src = resolveSafe(source)
        val dst = resolveSafe(dest)
        try {
            try {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: NoSuchFileException) {
            throw FileNotFoundStoreException("Source not found: $source", e)
        } catch (e: IOException) {
            throw StoreException("Failed to rename $source to $dest", e)
        }
    }

    override fun sync(names: Collection<String>) {
        for (name in names) {
            val file = resolveSafe(name)
            try {
                FileChannel.open(file, StandardOpenOption.READ).use { ch ->
                    ch.force(true)
                }
            } catch (e: NoSuchFileException) {
                throw FileNotFoundStoreException("File not found for sync: $name", e)
            } catch (e: IOException) {
                throw StoreException("Failed to sync $name", e)
            }
        }
    }

    override fun syncMetaData() {
        try {
            FileChannel.open(root, StandardOpenOption.READ).use { ch ->
                ch.force(true)
            }
        } catch (_: IOException) {
            // Opening a directory channel is unsupported on some platforms (e.g. Windows).
        }
    }

    override fun obtainLock(name: String): DirectoryLock {
        val file = resolveSafe(name)
        val channel = try {
            FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        } catch (e: IOException) {
            throw LockObtainFailedException("Failed to open lock file $name", e)
        }
        val lock = try {
            channel.tryLock()
        } catch (e: Throwable) {
            try {
                channel.close()
            } catch (_: IOException) {
            }
            throw LockObtainFailedException("Lock already held: $name", e)
        }
        if (lock == null) {
            try {
                channel.close()
            } catch (_: IOException) {
            }
            throw LockObtainFailedException("Lock already held: $name")
        }
        return FileChannelDirectoryLock(channel, lock, name)
    }

    override fun close(): Unit = Unit

    protected fun resolveSafe(name: String): Path {
        require(name.isNotEmpty() && !name.contains('/') && !name.contains('\\') && name != "." && name != "..") {
            "Invalid flat directory filename: '$name'"
        }
        return root.resolve(name)
    }

    private class FileChannelRandomAccessSource(
        private val channel: FileChannel,
    ) : RandomAccessSource {
        override val length: Long = try {
            channel.size()
        } catch (e: IOException) {
            throw StoreException("Failed to read channel size", e)
        }

        override fun readFullyAt(position: Long, dest: ByteArray, offset: Int, length: Int) {
            if (position < 0L || position + length > this.length) {
                throw EndOfFileException("Read past EOF: pos=$position len=$length size=${this.length}")
            }
            if (length == 0) return
            val buf = ByteBuffer.wrap(dest, offset, length)
            var currentPos = position
            while (buf.hasRemaining()) {
                val read = try {
                    channel.read(buf, currentPos)
                } catch (e: IOException) {
                    throw StoreException("Failed positional read at $currentPos", e)
                }
                if (read < 0) {
                    throw EndOfFileException("Unexpected EOF at $currentPos")
                }
                currentPos += read
            }
        }

        override fun close() {
            try {
                channel.close()
            } catch (e: IOException) {
                throw StoreException("Failed to close FileChannel", e)
            }
        }
    }

    private class FileChannelIndexOutput(
        name: String,
        path: Path,
        private val channel: FileChannel,
    ) : IndexOutput("FileChannelIndexOutput(path=$path)", name) {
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
                channel.close()
            }
        }

        private fun flushBuffer() {
            if (bufPos > 0) {
                writeFully(buffer, 0, bufPos)
                bufPos = 0
            }
        }

        private fun writeFully(src: ByteArray, offset: Int, length: Int) {
            val bb = ByteBuffer.wrap(src, offset, length)
            try {
                while (bb.hasRemaining()) {
                    channel.write(bb)
                }
                bytesWritten += length
            } catch (e: IOException) {
                throw StoreException("Failed writing to $name", e)
            }
        }

        private fun checkOpen() {
            if (closed) throw StoreException("IndexOutput already closed: $name")
        }
    }

    private class FileChannelDirectoryLock(
        private val channel: FileChannel,
        private val lock: FileLock,
        private val name: String,
    ) : DirectoryLock {
        override fun ensureValid() {
            if (!lock.isValid || !channel.isOpen) {
                throw LockObtainFailedException("Lock is no longer valid: $name")
            }
        }

        override fun close() {
            try {
                if (lock.isValid) lock.release()
            } finally {
                channel.close()
            }
        }
    }
}

public actual fun openFileSystemDirectory(path: String): Directory =
    FileChannelDirectory(Path.of(path))

private fun resolveSafePath(dirPath: String, name: String): Path {
    require(name.isNotEmpty() && !name.contains('/') && !name.contains('\\') && name != "." && name != "..") {
        "Invalid flat directory filename: '$name'"
    }
    return Path.of(dirPath).resolve(name)
}

internal actual fun tryCreateHardLink(
    srcDirPath: String,
    srcFile: String,
    destDirPath: String,
    destFile: String,
): Boolean {
    val srcPath = resolveSafePath(srcDirPath, srcFile)
    val destDir = Path.of(destDirPath)
    val destPath = resolveSafePath(destDirPath, destFile)
    if (!Files.isReadable(srcPath) || !Files.isWritable(destDir)) {
        return false
    }
    return try {
        Files.createLink(destPath, srcPath)
        true
    } catch (_: IOException) {
        false
    } catch (_: UnsupportedOperationException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

internal actual fun openRafDirectory(path: String): Directory = JvmRafDirectory(Path.of(path))

private class JvmRafDirectory(root: Path) : FileChannelDirectory(root) {
    override fun openInput(name: String): IndexInput {
        val file = resolveSafe(name).toFile()
        val raf = try {
            RandomAccessFile(file, "r")
        } catch (e: FileNotFoundException) {
            throw FileNotFoundStoreException("File not found: $name", e)
        } catch (e: IOException) {
            throw StoreException("Failed to open input $name", e)
        }
        return BufferedIndexInput(
            resourceDescription = "RAFIndexInput(path=${file.path})",
            source = JvmRafRandomAccessSource(raf),
        )
    }

    private class JvmRafRandomAccessSource(
        private val raf: RandomAccessFile,
    ) : RandomAccessSource {
        override val length: Long = try {
            raf.length()
        } catch (e: IOException) {
            throw StoreException("Failed to read file length", e)
        }

        override fun readFullyAt(position: Long, dest: ByteArray, offset: Int, length: Int) {
            if (position < 0L || position + length > this.length) {
                throw EndOfFileException("Read past EOF: pos=$position len=$length size=${this.length}")
            }
            if (length == 0) return
            synchronized(raf) {
                try {
                    raf.seek(position)
                    var total = 0
                    while (total < length) {
                        val toRead = minOf(8192, length - total)
                        val n = raf.read(dest, offset + total, toRead)
                        if (n < 0) {
                            throw EndOfFileException("Unexpected EOF at ${position + total}")
                        }
                        total += n
                    }
                } catch (e: StoreException) {
                    throw e
                } catch (e: IOException) {
                    throw StoreException("Failed positional RAF read at $position", e)
                }
            }
        }

        override fun close() {
            try {
                raf.close()
            } catch (e: IOException) {
                throw StoreException("Failed to close RandomAccessFile", e)
            }
        }
    }
}

private val DIRECT_OPEN_OPTION: OpenOption? by lazy {
    try {
        val clazz = Class.forName("com.sun.nio.file.ExtendedOpenOption").asSubclass(OpenOption::class.java)
        clazz.enumConstants?.firstOrNull { it.toString().equals("DIRECT", ignoreCase = true) }
    } catch (_: Throwable) {
        null
    }
}

private fun fileStoreBlockSizeOrNull(dir: Path): Int? = try {
    val bs = Files.getFileStore(dir).blockSize.toInt()
    if (bs >= 512 && (bs and (bs - 1)) == 0) bs else null
} catch (_: Throwable) {
    null
}

internal actual fun openDirectInput(
    dirPath: String,
    name: String,
    mergeBufferSize: Int,
): IndexInput? {
    val directOption = DIRECT_OPEN_OPTION ?: return null
    val dir = Path.of(dirPath)
    val file = resolveSafePath(dirPath, name)
    if (!Files.exists(file)) {
        throw FileNotFoundStoreException("File not found: $name")
    }
    val blockSize = fileStoreBlockSizeOrNull(dir) ?: return null
    val channel = try {
        FileChannel.open(file, StandardOpenOption.READ, directOption)
    } catch (_: UnsupportedOperationException) {
        return null
    } catch (_: IOException) {
        return null
    }
    val bufSize = ((maxOf(mergeBufferSize, blockSize) + blockSize - 1) / blockSize) * blockSize
    return BufferedIndexInput(
        resourceDescription = "DirectIOIndexInput(path=$file)",
        source = JvmDirectRandomAccessSource(channel, blockSize, bufSize),
        bufferSize = bufSize,
    )
}

internal actual fun createDirectOutput(
    dirPath: String,
    name: String,
    mergeBufferSize: Int,
): IndexOutput? {
    val directOption = DIRECT_OPEN_OPTION ?: return null
    val dir = Path.of(dirPath)
    val file = resolveSafePath(dirPath, name)
    if (Files.exists(file)) {
        throw FileAlreadyExistsStoreException("File already exists: $name")
    }
    val blockSize = fileStoreBlockSizeOrNull(dir) ?: return null
    val channel = try {
        FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, directOption)
    } catch (e: FileAlreadyExistsException) {
        throw FileAlreadyExistsStoreException("File already exists: $name", e)
    } catch (_: UnsupportedOperationException) {
        return null
    } catch (_: IOException) {
        return null
    }
    return JvmDirectIndexOutput(name, file, channel, blockSize, mergeBufferSize)
}

private class JvmDirectRandomAccessSource(
    private val channel: FileChannel,
    private val blockSize: Int,
    alignedBufferSize: Int,
) : RandomAccessSource {
    override val length: Long = try {
        channel.size()
    } catch (e: IOException) {
        throw StoreException("Failed to read channel size", e)
    }

    private val alignedCapacity: Int = alignedBufferSize
    private val directBuf: ByteBuffer = ByteBuffer.allocateDirect(alignedCapacity + blockSize).alignedSlice(blockSize)

    override fun readFullyAt(position: Long, dest: ByteArray, offset: Int, length: Int) {
        if (position < 0L || position + length > this.length) {
            throw EndOfFileException("Read past EOF: pos=$position len=$length size=${this.length}")
        }
        if (length == 0) return
        synchronized(this) {
            var remaining = length
            var curPos = position
            var destOff = offset
            while (remaining > 0) {
                val alignedPos = (curPos / blockSize) * blockSize
                val skip = (curPos - alignedPos).toInt()
                directBuf.clear()
                val totalRead = try {
                    channel.read(directBuf, alignedPos)
                } catch (e: IOException) {
                    throw StoreException("Failed DirectIO read at $alignedPos", e)
                }
                if (totalRead <= 0) {
                    throw EndOfFileException("Unexpected EOF at $curPos")
                }
                val available = totalRead - skip
                if (available <= 0) {
                    throw EndOfFileException("Unexpected EOF at $curPos")
                }
                val toCopy = minOf(remaining, available)
                directBuf.position(skip)
                directBuf.get(dest, destOff, toCopy)
                remaining -= toCopy
                curPos += toCopy
                destOff += toCopy
            }
        }
    }

    override fun close() {
        try {
            channel.close()
        } catch (e: IOException) {
            throw StoreException("Failed closing DirectIO channel", e)
        }
    }
}

private class JvmDirectIndexOutput(
    name: String,
    private val file: Path,
    private val channel: FileChannel,
    private val blockSize: Int,
    mergeBufferSize: Int,
) : IndexOutput("DirectIOIndexOutput(path=$file)", name) {
    private val bufferSize: Int = ((maxOf(mergeBufferSize, blockSize) + blockSize - 1) / blockSize) * blockSize
    private val directBuf: ByteBuffer = ByteBuffer.allocateDirect(bufferSize + blockSize).alignedSlice(blockSize)
    private var bytesWritten: Long = 0L
    private val crc = Crc32()
    private var closed: Boolean = false

    override val filePointer: Long get() = bytesWritten + directBuf.position()
    override val checksum: Long get() = crc.value

    override fun writeByte(b: Byte) {
        checkOpen()
        if (!directBuf.hasRemaining()) flushAlignedBuffer()
        directBuf.put(b)
        crc.update(b)
    }

    override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
        checkOpen()
        require(offset >= 0 && length >= 0 && offset + length <= src.size) {
            "Invalid range: offset=$offset length=$length size=${src.size}"
        }
        if (length == 0) return
        crc.update(src, offset, length)
        var pos = offset
        var rem = length
        while (rem > 0) {
            if (!directBuf.hasRemaining()) flushAlignedBuffer()
            val chunk = minOf(rem, directBuf.remaining())
            directBuf.put(src, pos, chunk)
            pos += chunk
            rem -= chunk
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        val buffered = directBuf.position()
        val alignedLen = (buffered / blockSize) * blockSize
        val tailLen = buffered - alignedLen
        val tail = if (tailLen > 0) ByteArray(tailLen) else null
        try {
            if (alignedLen > 0) {
                directBuf.limit(alignedLen)
                directBuf.position(0)
                while (directBuf.hasRemaining()) {
                    channel.write(directBuf)
                }
                bytesWritten += alignedLen
            }
            if (tail != null) {
                directBuf.limit(buffered)
                directBuf.position(alignedLen)
                directBuf.get(tail)
            }
        } catch (e: IOException) {
            try {
                channel.close()
            } catch (_: IOException) {
            }
            throw StoreException("Failed flushing DirectIO output $name", e)
        }
        try {
            channel.close()
        } catch (e: IOException) {
            throw StoreException("Failed closing DirectIO channel for $name", e)
        }
        if (tail != null) {
            try {
                FileChannel.open(file, StandardOpenOption.WRITE, StandardOpenOption.APPEND).use { appendCh ->
                    val tailBuf = ByteBuffer.wrap(tail)
                    while (tailBuf.hasRemaining()) {
                        appendCh.write(tailBuf)
                    }
                }
                bytesWritten += tailLen
            } catch (e: IOException) {
                throw StoreException("Failed writing trailing tail bytes for $name", e)
            }
        }
    }

    private fun flushAlignedBuffer() {
        directBuf.flip()
        val toWrite = directBuf.remaining()
        try {
            while (directBuf.hasRemaining()) {
                channel.write(directBuf)
            }
            bytesWritten += toWrite
        } catch (e: IOException) {
            throw StoreException("Failed writing DirectIO buffer for $name", e)
        } finally {
            directBuf.clear()
        }
    }

    private fun checkOpen() {
        if (closed) throw StoreException("IndexOutput already closed: $name")
    }
}
