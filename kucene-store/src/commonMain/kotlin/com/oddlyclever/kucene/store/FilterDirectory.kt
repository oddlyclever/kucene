package com.oddlyclever.kucene.store

/**
 * Abstract base wrapper delegating all [Directory] operations to [delegate], matching Apache
 * Lucene's `org.apache.lucene.store.FilterDirectory`.
 */
public open class FilterDirectory(
    /** Underlying [Directory] wrapped by this instance. */
    public val delegate: Directory,
) : Directory() {
    override fun listAll(): List<String> = delegate.listAll()

    override fun fileLength(name: String): Long = delegate.fileLength(name)

    override fun deleteFile(name: String): Unit = delegate.deleteFile(name)

    override fun openInput(name: String): IndexInput = delegate.openInput(name)

    override fun openInput(name: String, context: IOContext): IndexInput = delegate.openInput(name, context)

    override fun openChecksumInput(name: String): ChecksumIndexInput = delegate.openChecksumInput(name)

    override fun createOutput(name: String): IndexOutput = delegate.createOutput(name)

    override fun createOutput(name: String, context: IOContext): IndexOutput =
        delegate.createOutput(name, context)

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput =
        delegate.createTempOutput(prefix, suffix)

    override fun createTempOutput(prefix: String, suffix: String, context: IOContext): IndexOutput =
        delegate.createTempOutput(prefix, suffix, context)

    override fun rename(source: String, dest: String): Unit = delegate.rename(source, dest)

    override fun sync(names: Collection<String>): Unit = delegate.sync(names)

    override fun syncMetaData(): Unit = delegate.syncMetaData()

    override fun obtainLock(name: String): DirectoryLock = delegate.obtainLock(name)

    override fun getPendingDeletions(): Set<String> = delegate.getPendingDeletions()

    override fun copyFrom(from: Directory, src: String, dest: String): Unit =
        delegate.copyFrom(from, src, dest)

    override fun copyFrom(from: Directory, src: String, dest: String, context: IOContext): Unit =
        delegate.copyFrom(from, src, dest, context)

    override fun close(): Unit = delegate.close()

    override fun toString(): String = "${this::class.simpleName}($delegate)"

    public companion object {
        /** Returns the deepest non-[FilterDirectory] underlying [dir]. */
        public fun unwrap(dir: Directory): Directory {
            var current = dir
            while (current is FilterDirectory) {
                current = current.delegate
            }
            return current
        }
    }
}

/**
 * [IndexOutput] wrapper that reports total bytes written on [close] via [onCloseBytes], matching
 * Apache Lucene's `org.apache.lucene.misc.store.ByteTrackingIndexOutput`.
 */
public class ByteTrackingIndexOutput(
    private val delegate: IndexOutput,
    private val onCloseBytes: (Long) -> Unit,
) : IndexOutput(delegate.resourceDescription, delegate.name) {
    private var closed: Boolean = false

    override val filePointer: Long get() = delegate.filePointer

    override val checksum: Long get() = delegate.checksum

    override fun writeByte(b: Byte): Unit = delegate.writeByte(b)

    override fun writeBytes(b: ByteArray, offset: Int, length: Int): Unit =
        delegate.writeBytes(b, offset, length)

    override fun close() {
        if (closed) {
            delegate.close()
            return
        }
        closed = true
        val written = delegate.filePointer
        try {
            delegate.close()
        } finally {
            onCloseBytes(written)
        }
    }
}

/** Categorizes directory writes for [ByteWritesTrackingDirectoryWrapper]. */
public enum class WriteCategory {
    /** General output write (not attributed to flush or merge). */
    DEFAULT,

    /** Segment flush write. */
    FLUSH,

    /** Segment merge write. */
    MERGE,
}

/**
 * [FilterDirectory] tracking cumulative bytes written across outputs (optionally split into
 * [flushedBytes] and [mergedBytes] for write amplification measurement), matching Apache Lucene's
 * `org.apache.lucene.misc.store.ByteWritesTrackingDirectoryWrapper`.
 */
public class ByteWritesTrackingDirectoryWrapper(
    delegate: Directory,
    /** Whether temporary outputs should also be wrapped for byte counting. */
    public val trackTempOutput: Boolean = false,
) : FilterDirectory(delegate) {
    /** Total bytes written across all tracked outputs (all categories). */
    public var totalBytesWritten: Long = 0L
        private set

    /** Total bytes written under [WriteCategory.FLUSH]. */
    public var flushedBytes: Long = 0L
        private set

    /** Total bytes written under [WriteCategory.MERGE]. */
    public var mergedBytes: Long = 0L
        private set

    override fun createOutput(name: String): IndexOutput = createOutput(name, WriteCategory.DEFAULT)

    /** Opens a new tracked output for [name] tagged with [category]. */
    public fun createOutput(name: String, category: WriteCategory): IndexOutput =
        wrapOutput(delegate.createOutput(name), category)

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput =
        createTempOutput(prefix, suffix, WriteCategory.DEFAULT)

    /** Opens a new temporary output for [prefix]/[suffix], tracking writes when [trackTempOutput] is `true`. */
    public fun createTempOutput(
        prefix: String,
        suffix: String = "",
        category: WriteCategory,
    ): IndexOutput {
        val output = delegate.createTempOutput(prefix, suffix)
        return if (trackTempOutput) wrapOutput(output, category) else output
    }

    private fun wrapOutput(output: IndexOutput, category: WriteCategory): IndexOutput =
        ByteTrackingIndexOutput(output) { bytes ->
            totalBytesWritten += bytes
            when (category) {
                WriteCategory.FLUSH -> flushedBytes += bytes
                WriteCategory.MERGE -> mergedBytes += bytes
                WriteCategory.DEFAULT -> Unit
            }
        }
}
