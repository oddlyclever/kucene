package com.oddlyclever.kucene.store

import java.io.File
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
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

internal open class AndroidFileChannelDirectory(
    protected val root: Path,
) : Directory(), FileSystemBackedDirectory {
    override val directoryPath: String
        get() = root.toString()
    init {
        Files.createDirectories(root)
    }

    override fun listAll(): List<String> {
        val entries = root.toFile().listFiles()
            ?: throw StoreException("Failed to list directory $root")
        return entries.filter { it.isFile }.map { it.name }.sorted()
    }

    override fun fileLength(name: String): Long {
        val file = resolveSafe(name).toFile()
        if (!file.exists()) throw FileNotFoundStoreException("File not found: $name")
        return file.length()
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
            resourceDescription = "AndroidFileChannelIndexInput(path=$file)",
            source = AndroidRandomAccessSource(channel),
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
        return AndroidIndexOutput(name, file, channel)
    }

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput {
        var counter = 0L
        while (true) {
            val idx = counter++
            val candidate = if (suffix.isEmpty()) "${prefix}_$idx.tmp" else "${prefix}_${suffix}_$idx.tmp"
            val file = resolveSafe(candidate)
            try {
                val channel = FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
                return AndroidIndexOutput(candidate, file, channel)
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
                FileChannel.open(file, StandardOpenOption.READ).use { ch -> ch.force(true) }
            } catch (e: NoSuchFileException) {
                throw FileNotFoundStoreException("File not found for sync: $name", e)
            } catch (e: IOException) {
                throw StoreException("Failed to sync $name", e)
            }
        }
    }

    override fun syncMetaData() {
        try {
            FileChannel.open(root, StandardOpenOption.READ).use { ch -> ch.force(true) }
        } catch (_: IOException) {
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
        return AndroidLock(channel, lock, name)
    }

    override fun close() = Unit

    protected fun resolveSafe(name: String): Path {
        require(name.isNotEmpty() && !name.contains('/') && !name.contains('\\') && name != "." && name != "..") {
            "Invalid flat directory filename: '$name'"
        }
        return root.resolve(name)
    }

    private class AndroidRandomAccessSource(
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
                if (read < 0) throw EndOfFileException("Unexpected EOF at $currentPos")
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

    private class AndroidIndexOutput(
        name: String,
        path: Path,
        private val channel: FileChannel,
    ) : IndexOutput("AndroidFileChannelIndexOutput(path=$path)", name) {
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
                while (bb.hasRemaining()) channel.write(bb)
                bytesWritten += length
            } catch (e: IOException) {
                throw StoreException("Failed writing to $name", e)
            }
        }

        private fun checkOpen() {
            if (closed) throw StoreException("IndexOutput already closed: $name")
        }
    }

    private class AndroidLock(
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
    AndroidFileChannelDirectory(File(path).toPath())

private fun resolveSafeAndroidPath(dirPath: String, name: String): Path {
    require(name.isNotEmpty() && !name.contains('/') && !name.contains('\\') && name != "." && name != "..") {
        "Invalid flat directory filename: '$name'"
    }
    return File(dirPath).toPath().resolve(name)
}

internal actual fun tryCreateHardLink(
    srcDirPath: String,
    srcFile: String,
    destDirPath: String,
    destFile: String,
): Boolean {
    val srcPath = resolveSafeAndroidPath(srcDirPath, srcFile)
    val destDir = File(destDirPath).toPath()
    val destPath = resolveSafeAndroidPath(destDirPath, destFile)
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

internal actual fun openRafDirectory(path: String): Directory = AndroidRafDirectory(File(path).toPath())

private class AndroidRafDirectory(root: Path) : AndroidFileChannelDirectory(root) {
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
            source = AndroidRafRandomAccessSource(raf),
        )
    }

    private class AndroidRafRandomAccessSource(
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

internal actual fun openDirectInput(dirPath: String, name: String, mergeBufferSize: Int): IndexInput? = null

internal actual fun createDirectOutput(dirPath: String, name: String, mergeBufferSize: Int): IndexOutput? = null
