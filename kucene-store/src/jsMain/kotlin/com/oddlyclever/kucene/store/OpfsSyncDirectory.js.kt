package com.oddlyclever.kucene.store

import org.khronos.webgl.Uint8Array
import org.khronos.webgl.get
import org.khronos.webgl.set

/**
 * Browser Origin Private File System (OPFS) synchronous access handle available inside Web Workers.
 */
public external interface FileSystemSyncAccessHandle {
    /** Returns the current size of the file in bytes. */
    public fun getSize(): Double

    /** Reads bytes into [buffer] at the byte offset specified in [options] (`{ at: offset }`). */
    public fun read(buffer: Uint8Array, options: dynamic = definedExternally): Double

    /** Writes bytes from [buffer] at the byte offset specified in [options] (`{ at: offset }`). */
    public fun write(buffer: Uint8Array, options: dynamic = definedExternally): Double

    /** Resizes the file to [newSize] bytes. */
    public fun truncate(newSize: Double)

    /** Persists buffered changes to storage. */
    public fun flush()

    /** Releases this exclusive access handle. */
    public fun close()
}

private fun opfsOptionsAt(at: Double): dynamic {
    val opts = js("({})")
    opts.at = at
    return opts
}

private class JsOpfsSyncFileHandle(
    private val handle: FileSystemSyncAccessHandle,
) : SyncFileHandle {
    private var closed: Boolean = false

    override val size: Long
        get() {
            checkOpen()
            return handle.getSize().toLong()
        }

    override fun readAt(position: Long, dest: ByteArray, offset: Int, length: Int): Int {
        checkOpen()
        require(position >= 0L) { "position must be non-negative: $position" }
        require(offset >= 0 && length >= 0 && offset + length <= dest.size) {
            "Invalid dest range: offset=$offset length=$length size=${dest.size}"
        }
        if (length == 0) return 0
        val buf = Uint8Array(length)
        val n = handle.read(buf, opfsOptionsAt(position.toDouble())).toInt()
        for (i in 0 until n) {
            dest[offset + i] = buf[i]
        }
        return n
    }

    override fun writeAt(position: Long, src: ByteArray, offset: Int, length: Int): Int {
        checkOpen()
        require(position >= 0L) { "position must be non-negative: $position" }
        require(offset >= 0 && length >= 0 && offset + length <= src.size) {
            "Invalid src range: offset=$offset length=$length size=${src.size}"
        }
        if (length == 0) return 0
        val buf = Uint8Array(length)
        for (i in 0 until length) {
            buf[i] = src[offset + i]
        }
        return handle.write(buf, opfsOptionsAt(position.toDouble())).toInt()
    }

    override fun truncate(newSize: Long) {
        checkOpen()
        require(newSize >= 0L) { "newSize must be non-negative: $newSize" }
        handle.truncate(newSize.toDouble())
    }

    override fun flush() {
        checkOpen()
        handle.flush()
    }

    override fun close() {
        if (closed) return
        closed = true
        handle.close()
    }

    private fun checkOpen() {
        if (closed) throw StoreException("OPFS handle already closed")
    }
}

/**
 * Browser Web Worker [Directory] storing an entire index inside a single OPFS file accessed
 * through a synchronous [FileSystemSyncAccessHandle] with dual-superblock atomic commits.
 */
public class OpfsSyncDirectory(
    handle: FileSystemSyncAccessHandle,
) : SyncFileContainerDirectory(JsOpfsSyncFileHandle(handle))
