@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.oddlyclever.kucene.store

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.posix.ENOENT
import platform.posix.MAP_FAILED
import platform.posix.MAP_SHARED
import platform.posix.O_RDONLY
import platform.posix.PROT_READ
import platform.posix.errno
import platform.posix.fstat
import platform.posix.memcpy
import platform.posix.mmap
import platform.posix.munmap
import platform.posix.open
import platform.posix.stat

/**
 * Memory-mapped POSIX filesystem [Directory] using `mmap(PROT_READ, MAP_SHARED)` for reading
 * and deterministic `munmap` when the root [IndexInput] closes.
 */
public class PosixMMapDirectory(
    rootPath: String,
) : PosixFSDirectory(rootPath) {
    override fun openInput(name: String): IndexInput {
        val full = resolveSafe(name)
        val fd = open(full, O_RDONLY, 0)
        if (fd < 0) {
            if (errno == ENOENT) throw FileNotFoundStoreException("File not found: $name")
            throw StoreException("Failed to open $name: ${lastError()}")
        }
        val size = memScoped {
            val st = alloc<stat>()
            if (fstat(fd, st.ptr) != 0) {
                val msg = lastError()
                platform.posix.close(fd)
                throw StoreException("fstat failed for $name: $msg")
            }
            st.st_size
        }
        if (size == 0L) {
            platform.posix.close(fd)
            return BufferedIndexInput(
                resourceDescription = "PosixMMapIndexInput(path=$full)",
                source = ByteArrayRandomAccessSource(ByteArray(0)),
            )
        }
        val mapped = mmap(null, size.convert(), PROT_READ, MAP_SHARED, fd, 0)
        val mmapErr = if (mapped == null || mapped == MAP_FAILED) lastError() else null
        platform.posix.close(fd)
        if (mmapErr != null || mapped == null || mapped == MAP_FAILED) {
            throw StoreException("mmap failed for $name (size=$size): $mmapErr")
        }
        return PosixMMapIndexInput(
            resourceDescription = "PosixMMapIndexInput(path=$full)",
            state = MappingState(),
            basePtr = mapped.reinterpret<ByteVar>(),
            mappedLength = size,
            sliceStart = 0L,
            length = size,
            isClone = false,
        )
    }

    private class MappingState(
        var unmapped: Boolean = false,
    )

    private class PosixMMapIndexInput(
        resourceDescription: String,
        private val state: MappingState,
        private val basePtr: CPointer<ByteVar>,
        private val mappedLength: Long,
        private val sliceStart: Long,
        override val length: Long,
        private val isClone: Boolean,
    ) : IndexInput(resourceDescription) {
        private var pos: Long = 0L
        private var closed: Boolean = false

        override val filePointer: Long get() = pos

        override fun seek(pos: Long) {
            ensureOpen()
            if (pos < 0L || pos > length) {
                throw EndOfFileException("Seek out of bounds: pos=$pos length=$length ($resourceDescription)")
            }
            this.pos = pos
        }

        override fun readByte(): Byte {
            ensureOpen()
            if (pos >= length) {
                throw EndOfFileException("Read past EOF at $pos ($resourceDescription)")
            }
            val b = basePtr[sliceStart + pos]
            pos++
            return b
        }

        override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
            ensureOpen()
            require(offset >= 0 && length >= 0 && offset + length <= dest.size) {
                "Invalid dest range: offset=$offset length=$length size=${dest.size}"
            }
            if (length == 0) return
            if (pos + length > this.length) {
                throw EndOfFileException("Read past EOF: pos=$pos len=$length length=${this.length} ($resourceDescription)")
            }
            dest.usePinned { pinned ->
                memcpy(
                    pinned.addressOf(offset),
                    basePtr + (sliceStart + pos),
                    length.convert(),
                )
            }
            pos += length
        }

        override fun clone(): IndexInput {
            ensureOpen()
            val copy = PosixMMapIndexInput(
                resourceDescription = resourceDescription,
                state = state,
                basePtr = basePtr,
                mappedLength = mappedLength,
                sliceStart = sliceStart,
                length = length,
                isClone = true,
            )
            copy.seek(pos)
            return copy
        }

        override fun slice(sliceDescription: String, offset: Long, length: Long): IndexInput {
            ensureOpen()
            require(offset >= 0L && length >= 0L && offset + length <= this.length) {
                "Invalid slice: offset=$offset length=$length parentLength=${this.length}"
            }
            return PosixMMapIndexInput(
                resourceDescription = "$resourceDescription[$sliceDescription]",
                state = state,
                basePtr = basePtr,
                mappedLength = mappedLength,
                sliceStart = sliceStart + offset,
                length = length,
                isClone = true,
            )
        }

        override fun close() {
            if (closed) return
            closed = true
            if (!isClone && !state.unmapped) {
                state.unmapped = true
                munmap(basePtr, mappedLength.convert())
            }
        }

        private fun ensureOpen() {
            if (closed || state.unmapped) {
                throw StoreException("IndexInput already closed or unmapped: $resourceDescription")
            }
        }
    }
}

/**
 * Opens a POSIX memory-mapped [PosixMMapDirectory] rooted at [path].
 */
public fun openMMapDirectory(path: String): PosixMMapDirectory = PosixMMapDirectory(path)
