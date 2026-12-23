package com.oddlyclever.kucene.replicator.nrt

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.ReferenceManager
import com.oddlyclever.kucene.SearcherFactory
import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene10.Lucene10StoreReader
import com.oddlyclever.kucene.store.Directory

/**
 * Common base of [PrimaryNode] and [ReplicaNode], like Lucene's `org.apache.lucene.replicator.nrt.Node`.
 *
 * Nodes do no locking of their own (ADR-0011): drive each node from one thread or coroutine at a time.
 *
 * @property id compact ordinal for this node.
 * @property dir the directory this node writes to.
 * @property searcherFactory makes the searchers the node's [getSearcherManager] hands out.
 * @property messages receives debug messages, or `null` for none (Lucene's `PrintStream`).
 */
public abstract class Node(
    protected val id: Int,
    protected val dir: Directory,
    protected val searcherFactory: SearcherFactory,
    protected val messages: ((String) -> Unit)? = null,
) : AutoCloseable {
    private var verboseFiles = true

    /** Manages the searchers over this node's current point. */
    protected lateinit var mgr: ReferenceManager<IndexSearcher>

    /** The node's state, as Lucene names them (`idle`, `syncing`, `closing`, ...). */
    internal var state: String = "idle"

    /** File metadata for the last sync that succeeded, used as a cache. */
    protected var lastFileMetaData: Map<String, FileMetaData>? = null

    /** The manager to acquire and release searchers with, like Lucene's `getSearcherManager`. */
    public fun getSearcherManager(): ReferenceManager<IndexSearcher> = mgr

    /** The directory this node writes to, like Lucene's `getDirectory`. */
    public fun getDirectory(): Directory = dir

    override fun toString(): String = "${this::class.simpleName}(id=$id)"

    /** Commits the node's current point to its directory. */
    public abstract fun commit()

    /** Whether the node is closed or closing. */
    public abstract fun isClosed(): Boolean

    /** Sends [message] to [messages], prefixed with the node's state and name. */
    public fun message(message: String) {
        messages?.invoke("$state ${name()} $message")
    }

    /** `P<id>` for a primary, `R<id>` for a replica, as in Lucene. */
    public fun name(): String = (if (this is PrimaryNode) "P" else "R") + id

    /** The version of the point the node currently searches, like Lucene's `getCurrentSearchingVersion`. */
    public fun getCurrentSearchingVersion(): Long {
        val searcher = mgr.acquire()
        try {
            return (searcher.reader as Lucene10StoreReader).getVersion()
        } finally {
            mgr.release(searcher)
        }
    }

    /** Whether file-level messages are sent, like Lucene's `isVerboseFiles`. */
    public fun isVerboseFiles(): Boolean = verboseFiles

    /** Turns file-level messages on or off, like Lucene's `setVerboseFiles`. */
    public fun setVerboseFiles(verboseFiles: Boolean) {
        this.verboseFiles = verboseFiles
    }

    /**
     * The identifying metadata of local file [fileName] (length, full index header, full footer, checksum), or `null`
     * when it is missing, corrupt or truncated, like Lucene's `readLocalFileMetaData`.
     */
    public fun readLocalFileMetaData(fileName: String): FileMetaData? {
        lastFileMetaData?.get(fileName)?.let { return it }
        if (fileName !in dir.listAll()) {
            if (verboseFiles) message("file $fileName: will copy [file does not exist]")
            return null
        }
        return try {
            dir.openInput(fileName).use { input ->
                val length = input.length
                val header = CodecUtil.readIndexHeader(input)
                val footer = CodecUtil.readFooter(input)
                val checksum = CodecUtil.retrieveChecksum(input)
                if (verboseFiles) message("file $fileName has length=${bytesToString(length)}")
                FileMetaData(header, footer, length, checksum)
            }
        } catch (e: Exception) {
            // Lucene treats a corrupt or truncated file (CorruptIndexException, EOFException) as one to copy again.
            if (verboseFiles) message("file $fileName: will copy [existing file is corrupt]")
            null
        }
    }

    public companion object {
        /** Commit-data key of the primary generation, which moves on with every new primary, like Lucene's `PRIMARY_GEN_KEY`. */
        public const val PRIMARY_GEN_KEY: String = "__primaryGen"

        /** Commit-data key of the point version, which moves on with every new reader, like Lucene's `VERSION_KEY`. */
        public const val VERSION_KEY: String = "__version"

        /** [bytes] in b, KB, MB or GB, as Lucene's `Node.bytesToString` writes it. */
        public fun bytesToString(bytes: Long): String = when {
            bytes < 1024 -> "$bytes b"
            bytes < 1024L * 1024 -> "${oneDecimal(bytes / 1024.0)} KB"
            bytes < 1024L * 1024 * 1024 -> "${oneDecimal(bytes / 1024.0 / 1024.0)} MB"
            else -> "${oneDecimal(bytes / 1024.0 / 1024.0 / 1024.0)} GB"
        }

        private fun oneDecimal(d: Double): String {
            val tenths = kotlin.math.round(d * 10).toLong()
            return "${tenths / 10}.${tenths % 10}"
        }
    }
}
