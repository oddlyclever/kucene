@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.oddlyclever.kucene.store

import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.memset
import platform.windows.CREATE_NEW
import platform.windows.CloseHandle
import platform.windows.CreateDirectoryW
import platform.windows.CreateFileW
import platform.windows.DeleteFileW
import platform.windows.ERROR_ALREADY_EXISTS
import platform.windows.ERROR_FILE_EXISTS
import platform.windows.ERROR_FILE_NOT_FOUND
import platform.windows.ERROR_LOCK_VIOLATION
import platform.windows.ERROR_NO_MORE_FILES
import platform.windows.ERROR_PATH_NOT_FOUND
import platform.windows.ERROR_SHARING_VIOLATION
import platform.windows.FILE_ATTRIBUTE_DIRECTORY
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.FILE_SHARE_DELETE
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.FindClose
import platform.windows.FindFirstFileW
import platform.windows.FindNextFileW
import platform.windows.FlushFileBuffers
import platform.windows.GENERIC_READ
import platform.windows.GENERIC_WRITE
import platform.windows.GetFileSizeEx
import platform.windows.GetLastError
import platform.windows.HANDLE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.LARGE_INTEGER
import platform.windows.LOCKFILE_EXCLUSIVE_LOCK
import platform.windows.LOCKFILE_FAIL_IMMEDIATELY
import platform.windows.LockFileEx
import platform.windows.MOVEFILE_REPLACE_EXISTING
import platform.windows.MOVEFILE_WRITE_THROUGH
import platform.windows.MoveFileExW
import platform.windows.OPEN_ALWAYS
import platform.windows.OPEN_EXISTING
import platform.windows.OVERLAPPED
import platform.windows.ReadFile
import platform.windows.UnlockFileEx
import platform.windows.WIN32_FIND_DATAW
import platform.windows.WriteFile

/**
 * Windows native filesystem [Directory] backed by Win32 `CreateFileW`, positional `ReadFile`
 * (`OVERLAPPED`), `WriteFile`, `FlushFileBuffers`, `MoveFileExW`, and `LockFileEx`.
 */
public class Win32FSDirectory(
    private val rootPath: String,
) : Directory(), FileSystemBackedDirectory {
    override val directoryPath: String
        get() = rootPath
    init {
        ensureDirectories(rootPath)
    }

    override fun listAll(): List<String> {
        val pattern = resolveRaw("*")
        memScoped {
            val findData = alloc<WIN32_FIND_DATAW>()
            val findHandle = FindFirstFileW(pattern, findData.ptr)
            if (findHandle == null || findHandle == INVALID_HANDLE_VALUE) {
                val err = GetLastError().toInt()
                if (err == ERROR_FILE_NOT_FOUND || err == ERROR_NO_MORE_FILES) return emptyList()
                throw StoreException("Failed to list directory $rootPath (win32=$err)")
            }
            val names = mutableListOf<String>()
            try {
                while (true) {
                    val fileName = findData.cFileName.toKStringFromUtf16()
                    val isDir = (findData.dwFileAttributes and FILE_ATTRIBUTE_DIRECTORY.toUInt()) != 0u
                    if (fileName != "." && fileName != ".." && !isDir) {
                        names.add(fileName)
                    }
                    if (FindNextFileW(findHandle, findData.ptr) == 0) {
                        val err = GetLastError().toInt()
                        if (err == ERROR_NO_MORE_FILES) break
                        throw StoreException("FindNextFileW failed in $rootPath (win32=$err)")
                    }
                }
            } finally {
                FindClose(findHandle)
            }
            return names.sorted()
        }
    }

    override fun fileLength(name: String): Long {
        val full = resolveSafe(name)
        val handle = CreateFileW(
            full,
            GENERIC_READ,
            SHARE_ALL,
            null,
            OPEN_EXISTING.toUInt(),
            FILE_ATTRIBUTE_NORMAL.toUInt(),
            null,
        )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            val err = GetLastError().toInt()
            if (isNotFound(err)) throw FileNotFoundStoreException("File not found: $name")
            throw StoreException("Failed to open $name for size (win32=$err)")
        }
        try {
            return queryFileSize(handle, name)
        } finally {
            CloseHandle(handle)
        }
    }

    override fun deleteFile(name: String) {
        val full = resolveSafe(name)
        if (DeleteFileW(full) == 0) {
            val err = GetLastError().toInt()
            if (isNotFound(err)) throw FileNotFoundStoreException("File not found: $name")
            throw StoreException("Failed to delete $name (win32=$err)")
        }
    }

    override fun openInput(name: String): IndexInput {
        val full = resolveSafe(name)
        val handle = CreateFileW(
            full,
            GENERIC_READ,
            SHARE_ALL,
            null,
            OPEN_EXISTING.toUInt(),
            FILE_ATTRIBUTE_NORMAL.toUInt(),
            null,
        )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            val err = GetLastError().toInt()
            if (isNotFound(err)) throw FileNotFoundStoreException("File not found: $name")
            throw StoreException("Failed to open $name (win32=$err)")
        }
        val size = try {
            queryFileSize(handle, name)
        } catch (t: Throwable) {
            CloseHandle(handle)
            throw t
        }
        return BufferedIndexInput(
            resourceDescription = "Win32IndexInput(path=$full)",
            source = Win32RandomAccessSource(handle, size),
        )
    }

    override fun createOutput(name: String): IndexOutput {
        val full = resolveSafe(name)
        val handle = CreateFileW(
            full,
            GENERIC_WRITE.toUInt(),
            SHARE_ALL,
            null,
            CREATE_NEW.toUInt(),
            FILE_ATTRIBUTE_NORMAL.toUInt(),
            null,
        )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            val err = GetLastError().toInt()
            if (err == ERROR_FILE_EXISTS || err == ERROR_ALREADY_EXISTS) {
                throw FileAlreadyExistsStoreException("File already exists: $name")
            }
            throw StoreException("Failed to create output $name (win32=$err)")
        }
        return Win32IndexOutput(name, full, handle)
    }

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput {
        var counter = 0L
        while (true) {
            val idx = counter++
            val candidate = if (suffix.isEmpty()) "${prefix}_$idx.tmp" else "${prefix}_${suffix}_$idx.tmp"
            val full = resolveSafe(candidate)
            val handle = CreateFileW(
                full,
                GENERIC_WRITE.toUInt(),
                SHARE_ALL,
                null,
                CREATE_NEW.toUInt(),
                FILE_ATTRIBUTE_NORMAL.toUInt(),
                null,
            )
            if (handle != null && handle != INVALID_HANDLE_VALUE) {
                return Win32IndexOutput(candidate, full, handle)
            }
            val err = GetLastError().toInt()
            if (err != ERROR_FILE_EXISTS && err != ERROR_ALREADY_EXISTS) {
                throw StoreException("Failed to create temp output $candidate (win32=$err)")
            }
        }
    }

    override fun rename(source: String, dest: String) {
        val src = resolveSafe(source)
        val dst = resolveSafe(dest)
        val flags = (MOVEFILE_REPLACE_EXISTING or MOVEFILE_WRITE_THROUGH).toUInt()
        if (MoveFileExW(src, dst, flags) == 0) {
            val err = GetLastError().toInt()
            if (isNotFound(err)) throw FileNotFoundStoreException("Source not found: $source")
            throw StoreException("Failed to rename $source to $dest (win32=$err)")
        }
    }

    override fun sync(names: Collection<String>) {
        for (name in names) {
            val full = resolveSafe(name)
            val handle = CreateFileW(
                full,
                GENERIC_WRITE.toUInt(),
                SHARE_ALL,
                null,
                OPEN_EXISTING.toUInt(),
                FILE_ATTRIBUTE_NORMAL.toUInt(),
                null,
            )
            if (handle == null || handle == INVALID_HANDLE_VALUE) {
                val err = GetLastError().toInt()
                if (isNotFound(err)) throw FileNotFoundStoreException("File not found for sync: $name")
                throw StoreException("Failed to open $name for sync (win32=$err)")
            }
            try {
                if (FlushFileBuffers(handle) == 0) {
                    throw StoreException("FlushFileBuffers failed for $name (win32=${GetLastError()})")
                }
            } finally {
                CloseHandle(handle)
            }
        }
    }

    override fun syncMetaData() {
        // Directory-handle flushing is unsupported on standard Win32 filesystems; MoveFileExW uses MOVEFILE_WRITE_THROUGH.
    }

    override fun obtainLock(name: String): DirectoryLock {
        val full = resolveSafe(name)
        val handle = CreateFileW(
            full,
            GENERIC_READ or GENERIC_WRITE.toUInt(),
            SHARE_ALL,
            null,
            OPEN_ALWAYS.toUInt(),
            FILE_ATTRIBUTE_NORMAL.toUInt(),
            null,
        )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            val err = GetLastError().toInt()
            throw LockObtainFailedException("Failed to open lock file $name (win32=$err)")
        }
        val locked = memScoped {
            val ov = alloc<OVERLAPPED>()
            memset(ov.ptr, 0, sizeOf<OVERLAPPED>().convert())
            LockFileEx(
                handle,
                (LOCKFILE_EXCLUSIVE_LOCK or LOCKFILE_FAIL_IMMEDIATELY).toUInt(),
                0u,
                1u,
                0u,
                ov.ptr,
            )
        }
        if (locked == 0) {
            val err = GetLastError().toInt()
            CloseHandle(handle)
            if (err == ERROR_LOCK_VIOLATION || err == ERROR_SHARING_VIOLATION) {
                throw LockObtainFailedException("Lock already held: $name")
            }
            throw LockObtainFailedException("Failed to acquire lock $name (win32=$err)")
        }
        return Win32DirectoryLock(handle, name)
    }

    override fun close(): Unit = Unit

    private fun resolveSafe(name: String): String {
        require(name.isNotEmpty() && !name.contains('/') && !name.contains('\\') && name != "." && name != "..") {
            "Invalid flat directory filename: '$name'"
        }
        return resolveRaw(name)
    }

    private fun resolveRaw(child: String): String {
        val sep = if (rootPath.endsWith('\\') || rootPath.endsWith('/')) "" else "\\"
        return "$rootPath$sep$child"
    }

    private fun queryFileSize(handle: HANDLE, name: String): Long {
        memScoped {
            val li = alloc<LARGE_INTEGER>()
            if (GetFileSizeEx(handle, li.ptr) == 0) {
                throw StoreException("GetFileSizeEx failed for $name (win32=${GetLastError()})")
            }
            return li.QuadPart
        }
    }

    private class Win32RandomAccessSource(
        private val handle: HANDLE,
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
                    val curPos = position + totalRead
                    val toRead = length - totalRead
                    val bytesRead = memScoped {
                        val ov = alloc<OVERLAPPED>()
                        memset(ov.ptr, 0, sizeOf<OVERLAPPED>().convert())
                        ov.Offset = (curPos and 0xFFFFFFFFL).toUInt()
                        ov.OffsetHigh = (curPos ushr 32).toUInt()
                        val readVar = alloc<UIntVar>()
                        if (ReadFile(handle, pinned.addressOf(offset + totalRead), toRead.toUInt(), readVar.ptr, ov.ptr) == 0) {
                            throw StoreException("ReadFile failed at $curPos (win32=${GetLastError()})")
                        }
                        readVar.value.toInt()
                    }
                    if (bytesRead <= 0) {
                        throw EndOfFileException("Unexpected EOF at $curPos")
                    }
                    totalRead += bytesRead
                }
            }
        }

        override fun close() {
            CloseHandle(handle)
        }
    }

    private class Win32IndexOutput(
        name: String,
        path: String,
        private val handle: HANDLE,
    ) : IndexOutput("Win32IndexOutput(path=$path)", name) {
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
                CloseHandle(handle)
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
                    val toWrite = length - written
                    val n = memScoped {
                        val writtenVar = alloc<UIntVar>()
                        if (WriteFile(handle, pinned.addressOf(offset + written), toWrite.toUInt(), writtenVar.ptr, null) == 0) {
                            throw StoreException("WriteFile failed to $name (win32=${GetLastError()})")
                        }
                        writtenVar.value.toInt()
                    }
                    if (n <= 0) {
                        throw StoreException("WriteFile wrote 0 bytes to $name")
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

    private class Win32DirectoryLock(
        private val handle: HANDLE,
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
                memScoped {
                    val ov = alloc<OVERLAPPED>()
                    memset(ov.ptr, 0, sizeOf<OVERLAPPED>().convert())
                    UnlockFileEx(handle, 0u, 1u, 0u, ov.ptr)
                }
            } finally {
                CloseHandle(handle)
            }
        }
    }

    private companion object {
        private val SHARE_ALL: UInt = (FILE_SHARE_READ or FILE_SHARE_WRITE or FILE_SHARE_DELETE).toUInt()

        private fun isNotFound(err: Int): Boolean =
            err == ERROR_FILE_NOT_FOUND || err == ERROR_PATH_NOT_FOUND
    }
}

private fun ensureDirectories(path: String) {
    val clean = path.replace('/', '\\').trimEnd('\\')
    if (clean.isEmpty()) return
    var idx = if (clean.length >= 2 && clean[1] == ':') 2 else 0
    while (idx <= clean.length) {
        val next = clean.indexOf('\\', idx)
        val sub = if (next == -1) clean else clean.substring(0, next)
        if (sub.isNotEmpty() && !(sub.length == 2 && sub[1] == ':')) {
            if (CreateDirectoryW(sub, null) == 0) {
                val err = GetLastError().toInt()
                if (err != ERROR_ALREADY_EXISTS) {
                    throw StoreException("Failed to create directory '$sub' (win32=$err)")
                }
            }
        }
        if (next == -1) break
        idx = next + 1
    }
}

public actual fun openFileSystemDirectory(path: String): Directory = Win32FSDirectory(path)

internal actual fun tryCreateHardLink(
    srcDirPath: String,
    srcFile: String,
    destDirPath: String,
    destFile: String,
): Boolean = false

internal actual fun openRafDirectory(path: String): Directory = Win32FSDirectory(path)

internal actual fun openDirectInput(dirPath: String, name: String, mergeBufferSize: Int): IndexInput? = null

internal actual fun createDirectOutput(dirPath: String, name: String, mergeBufferSize: Int): IndexOutput? = null
