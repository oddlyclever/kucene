@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.oddlyclever.kucene.store

/**
 * Browser Origin Private File System (OPFS) synchronous access handle available inside Web Workers.
 */
public external interface FileSystemSyncAccessHandle : JsAny {
    /** Returns the current size of the file in bytes. */
    public fun getSize(): Double

    /** Resizes the file to [newSize] bytes. */
    public fun truncate(newSize: Double)

    /** Persists buffered changes to storage. */
    public fun flush()

    /** Releases this exclusive access handle. */
    public fun close()
}

private fun newUint8Array(length: Int): JsAny = js("new Uint8Array(length)")

private fun uint8Get(arr: JsAny, index: Int): Int = js("arr[index]")

private fun uint8Set(arr: JsAny, index: Int, value: Int): Unit = js("arr[index] = value")

private fun opfsReadAt(handle: FileSystemSyncAccessHandle, buf: JsAny, at: Double): Double =
    js("handle.read(buf, { at: at })")

private fun opfsWriteAt(handle: FileSystemSyncAccessHandle, buf: JsAny, at: Double): Double =
    js("handle.write(buf, { at: at })")

private class WasmOpfsSyncFileHandle(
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
        val buf = newUint8Array(length)
        val n = opfsReadAt(handle, buf, position.toDouble()).toInt()
        for (i in 0 until n) {
            dest[offset + i] = uint8Get(buf, i).toByte()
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
        val buf = newUint8Array(length)
        for (i in 0 until length) {
            uint8Set(buf, i, src[offset + i].toInt() and 0xFF)
        }
        return opfsWriteAt(handle, buf, position.toDouble()).toInt()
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
) : SyncFileContainerDirectory(WasmOpfsSyncFileHandle(handle))
