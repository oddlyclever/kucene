package com.oddlyclever.kucene.store

/**
 * Metadata describing an index segment flush, matching Apache Lucene's
 * `org.apache.lucene.store.FlushInfo`.
 */
public data class FlushInfo(
    /** Number of documents flushed in the segment. */
    public val numDocs: Int,
    /** Estimated byte size of the flushed segment. */
    public val estimatedSegmentSize: Long,
)

/**
 * Metadata describing a segment merge operation, matching Apache Lucene's
 * `org.apache.lucene.store.MergeInfo`.
 */
public data class MergeInfo(
    /** Sum of maxDoc across merged source segments. */
    public val totalMaxDoc: Int,
    /** Estimated total byte size of the merged output. */
    public val estimatedMergeBytes: Long,
    /** `true` if merge is triggered externally (e.g. `forceMerge`). */
    public val isExternal: Boolean,
    /** Target maximum segment count for the merge (`-1` if unbounded). */
    public val mergeMaxNumSegments: Int,
)

/**
 * Access pattern hint for opening inputs, matching Apache Lucene's
 * `org.apache.lucene.store.ReadAdvice`.
 */
public enum class ReadAdvice {
    /** Default OS buffering / access behavior. */
    NORMAL,

    /** Primarily random-access seeks. */
    RANDOM,

    /** Primarily sequential streaming reads. */
    SEQUENTIAL,
}

/**
 * I/O operation context carrying operation type ([Context]) and [FileOpenHint] metadata for
 * directory opens and writes, matching Apache Lucene's `org.apache.lucene.store.IOContext`.
 */
public interface IOContext {
    /** Top-level category of I/O operation. */
    public enum class Context {
        MERGE,
        FLUSH,
        DEFAULT,
    }

    /** Marker interface for file open optimization hints attached to an [IOContext]. */
    public interface FileOpenHint

    /** Returns the top-level [Context] classification. */
    public fun context(): Context

    /** Returns [MergeInfo] when [context] is [Context.MERGE], or `null` otherwise. */
    public fun mergeInfo(): MergeInfo?

    /** Returns [FlushInfo] when [context] is [Context.FLUSH], or `null` otherwise. */
    public fun flushInfo(): FlushInfo?

    /** Returns the unmodifiable set of [FileOpenHint]s attached to this context. */
    public fun hints(): Set<FileOpenHint>

    /** Returns a copy of this context replacing its hints with [hints]. */
    public fun withHints(vararg hints: FileOpenHint): IOContext

    /** Returns a copy of this context whose hints are the union of [hints()] and [hints]. */
    public fun union(vararg hints: FileOpenHint): IOContext {
        if (hints.isEmpty()) return this
        val combined = LinkedHashSet<FileOpenHint>(hints()).apply {
            for (h in hints) add(h)
        }
        return withHints(*combined.toTypedArray())
    }

    public companion object {
        /** Default I/O context with no attached hints. */
        public val DEFAULT: IOContext = SimpleIOContext(Context.DEFAULT, null, null, emptySet())

        /** Single-pass sequential read context carrying [ReadOnceHint.INSTANCE]. */
        public val READONCE: IOContext = SimpleIOContext(
            Context.DEFAULT,
            null,
            null,
            setOf(ReadOnceHint.INSTANCE),
        )

        /** Creates an [IOContext] for merging described by [mergeInfo]. */
        public fun merge(mergeInfo: MergeInfo): IOContext =
            SimpleIOContext(Context.MERGE, mergeInfo, null, emptySet())

        /** Creates a generic merge [IOContext]. */
        public fun merge(): IOContext =
            SimpleIOContext(Context.MERGE, null, null, emptySet())

        /** Creates an [IOContext] for flushing described by [flushInfo]. */
        public fun flush(flushInfo: FlushInfo): IOContext =
            SimpleIOContext(Context.FLUSH, null, flushInfo, emptySet())
    }
}

private data class SimpleIOContext(
    private val context: IOContext.Context,
    private val mergeInfo: MergeInfo?,
    private val flushInfo: FlushInfo?,
    private val hints: Set<IOContext.FileOpenHint>,
) : IOContext {
    override fun context(): IOContext.Context = context
    override fun mergeInfo(): MergeInfo? = mergeInfo
    override fun flushInfo(): FlushInfo? = flushInfo
    override fun hints(): Set<IOContext.FileOpenHint> = hints
    override fun withHints(vararg hints: IOContext.FileOpenHint): IOContext =
        copy(hints = hints.toSet())
}

/**
 * Hint specifying expected random vs sequential read access, matching Apache Lucene's
 * `org.apache.lucene.store.DataAccessHint`.
 */
public enum class DataAccessHint : IOContext.FileOpenHint {
    RANDOM,
    SEQUENTIAL,
}

/**
 * Hint identifying the semantic category of data stored in an opened file, matching Apache
 * Lucene's `org.apache.lucene.store.FileDataHint`.
 */
public enum class FileDataHint : IOContext.FileOpenHint {
    POSTINGS,
    KNN_VECTORS,
}

/**
 * Hint distinguishing index metadata vs bulk data files, matching Apache Lucene's
 * `org.apache.lucene.store.FileTypeHint`.
 */
public enum class FileTypeHint : IOContext.FileOpenHint {
    INDEX,
    DATA,
}

/**
 * Hint requesting that opened pages bypass OS page-cache retention where supported, matching Apache
 * Lucene's `org.apache.lucene.store.NoReuseHint`.
 */
public enum class NoReuseHint : IOContext.FileOpenHint {
    INSTANCE,
}

/**
 * Hint requesting that file pages be preloaded/warmed on open, matching Apache Lucene's
 * `org.apache.lucene.store.PreloadHint`.
 */
public enum class PreloadHint : IOContext.FileOpenHint {
    INSTANCE,
}

/**
 * Hint indicating an input stream will be read sequentially once and then closed, matching Apache
 * Lucene's `org.apache.lucene.store.ReadOnceHint`.
 */
public enum class ReadOnceHint : IOContext.FileOpenHint {
    INSTANCE,
}
