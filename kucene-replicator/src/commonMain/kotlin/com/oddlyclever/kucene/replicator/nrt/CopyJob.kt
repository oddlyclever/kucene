package com.oddlyclever.kucene.replicator.nrt

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.IndexOutput

/**
 * Copies one file's bytes from [input] into a temporary file on [dest], checking its checksum at the end, like
 * Lucene's `org.apache.lucene.replicator.nrt.CopyOneFile`. Call [visit] until it returns `true`.
 */
public class CopyOneFile : AutoCloseable {
    private val input: DataInput
    private val out: IndexOutput
    private val dest: ReplicaNode
    private val buffer: ByteArray

    /** The file being copied. */
    public val name: String

    /** The temporary file the bytes go to until the copy finishes. */
    public val tmpName: String

    /** The file's metadata on the primary. */
    public val metaData: FileMetaData

    /** The bytes to copy before the trailing checksum. */
    public val bytesToCopy: Long

    private var bytesCopied = 0L

    /** Starts copying [name], described by [metaData], from [input] to a new temporary file on [dest]. */
    public constructor(input: DataInput, dest: ReplicaNode, name: String, metaData: FileMetaData, buffer: ByteArray) {
        this.input = input
        this.name = name
        this.dest = dest
        this.buffer = buffer
        out = dest.createTempOutput(name, "copy")
        tmpName = out.name
        bytesToCopy = metaData.length - Long.SIZE_BYTES
        if (dest.isVerboseFiles()) dest.message("file $name: start copying to tmp file $tmpName length=${8 + bytesToCopy}")
        this.metaData = metaData
        dest.startCopyFile(name)
    }

    /** Continues [other]'s copy, reading the rest from [input], as Lucene's copy constructor does when a job is transferred. */
    public constructor(other: CopyOneFile, input: DataInput) {
        this.input = input
        dest = other.dest
        name = other.name
        out = other.out
        tmpName = other.tmpName
        metaData = other.metaData
        bytesCopied = other.bytesCopied
        bytesToCopy = other.bytesToCopy
        buffer = other.buffer
    }

    override fun close() {
        out.close()
        dest.finishCopyFile(name)
    }

    /**
     * Copies up to ten buffers, returning `true` once the whole file is copied and its checksum verified, like
     * Lucene's `visit`.
     *
     * @throws CorruptIndexException when the copied bytes' checksum does not match the primary's.
     */
    public fun visit(): Boolean {
        repeat(10) {
            val bytesLeft = bytesToCopy - bytesCopied
            if (bytesLeft == 0L) {
                val checksum = out.checksum
                if (checksum != metaData.checksum) {
                    dest.message("file $tmpName: checksum mismatch after copy (bits flipped during network copy?) after-copy checksum=$checksum vs expected=${metaData.checksum}; cancel job")
                    throw CorruptIndexException("file $name: checksum mismatch after file copy", tmpName)
                }
                val actualChecksumIn = CodecUtil.readBELong(input)
                if (actualChecksumIn != checksum) {
                    dest.message("file $tmpName: checksum claimed by primary disagrees with the file's footer: claimed checksum=$checksum vs actual=$actualChecksumIn")
                    throw CorruptIndexException("file $name: checksum mismatch after file copy", tmpName)
                }
                CodecUtil.writeBELong(out, checksum)
                bytesCopied += Long.SIZE_BYTES
                close()
                if (dest.isVerboseFiles()) dest.message("file $name: done copying [${Node.bytesToString(metaData.length)}]")
                return true
            }
            val toCopy = minOf(bytesLeft, buffer.size.toLong()).toInt()
            input.readBytes(buffer, 0, toCopy)
            out.writeBytes(buffer, 0, toCopy)
            bytesCopied += toCopy
        }
        return false
    }

    /** The bytes copied so far, like Lucene's `getBytesCopied`. */
    public fun getBytesCopied(): Long = bytesCopied
}

/**
 * Copies a set of files from a primary to a replica, like Lucene's `org.apache.lucene.replicator.nrt.CopyJob`.
 * Subclasses implement the transport ([start], [runBlocking], [newCopyOneFile]) and when the copy is done
 * ([finish], [getFailed]).
 */
public abstract class CopyJob protected constructor(
    /** Why the copy was started, for messages. */
    public val reason: String?,
    /** The files to copy, with their metadata on the primary. */
    protected val files: Map<String, FileMetaData>?,
    /** The replica the files go to. */
    protected val dest: ReplicaNode,
    /** Whether the copy is for a new point (rather than a pre-copied merge). */
    public val highPriority: Boolean,
    /** Called once the copy finishes or fails. */
    public val onceDone: OnceDone?,
) : Comparable<CopyJob> {
    /** Orders jobs by creation, like Lucene's `ord`. */
    public val ord: Long = ++counter

    /** The files still to copy, after skipping those already identical on the replica. */
    protected val toCopy: MutableList<Map.Entry<String, FileMetaData>> = try {
        dest.getFilesToCopy(files ?: emptyMap()).toMutableList()
    } catch (t: Throwable) {
        throw CorruptIndexException("exception while checking local files", "n/a", t)
    }

    /** Bytes to copy in all. */
    protected var totBytes: Long = 0

    /** Bytes copied so far. */
    protected var totBytesCopied: Long = 0

    /** The file being copied now. */
    protected var current: CopyOneFile? = null

    /** The failure that cancelled the job, or `null` while it runs. */
    protected var exc: Throwable? = null

    /** Why the job was cancelled. */
    protected var cancelReason: String? = null

    /** Files copied so far, by name, with their temporary file names. */
    protected val copiedFiles: MutableMap<String, String> = HashMap()

    /** Called when a copy job finishes, like Lucene's `CopyJob.OnceDone`. */
    public fun interface OnceDone {
        /** [job] finished or failed. */
        public fun run(job: CopyJob)
    }

    /**
     * Takes over the work [prevJob] already did for files this job also needs, then cancels [prevJob], like Lucene's
     * `transferAndCancel`.
     */
    public fun transferAndCancel(prevJob: CopyJob) {
        dest.message("CopyJob: now transfer prevJob $prevJob")
        try {
            doTransferAndCancel(prevJob)
        } catch (t: Throwable) {
            dest.message("xfer: exc during transferAndCancel")
            cancel("exc during transferAndCancel", t)
            throw t
        }
    }

    private fun doTransferAndCancel(prevJob: CopyJob) {
        if (prevJob.exc != null) {
            dest.message("xfer: prevJob was already cancelled; skip transfer")
            return
        }
        prevJob.exc = Throwable()
        val it = toCopy.iterator()
        var bytesAlreadyCopied = 0L
        while (it.hasNext()) {
            val ent = it.next()
            val fileName = ent.key
            val prevTmpFileName = prevJob.copiedFiles[fileName]
            val prevCurrent = prevJob.current
            if (prevTmpFileName != null) {
                bytesAlreadyCopied += ent.value.length
                dest.message("xfer: carry over already-copied file $fileName ($prevTmpFileName, ${ent.value.length} bytes)")
                copiedFiles[fileName] = prevTmpFileName
                prevJob.copiedFiles.remove(fileName)
                it.remove()
            } else if (prevCurrent != null && prevCurrent.name == fileName) {
                dest.message("xfer: carry over in-progress file $fileName (${prevCurrent.tmpName}) bytesCopied=${prevCurrent.getBytesCopied()} of ${prevCurrent.bytesToCopy}")
                bytesAlreadyCopied += prevCurrent.getBytesCopied()
                check(current == null)
                current = newCopyOneFile(prevCurrent)
                prevJob.current = null
                totBytes += current!!.metaData.length
                it.remove()
            } else {
                dest.message("xfer: file $fileName will be fully copied")
            }
        }
        dest.message("xfer: $bytesAlreadyCopied bytes already copied of $totBytes")
        dest.message("xfer: now delete old temp files: ${prevJob.copiedFiles.values}")
        for (f in prevJob.copiedFiles.values) runCatching { dest.getDirectory().deleteFile(f) }
        prevJob.current?.let { cur ->
            runCatching { cur.close() }
            if (dest.isVerboseFiles()) dest.message("remove partial file ${cur.tmpName}")
            dest.deleter.forceDeleteFile(cur.tmpName)
            prevJob.current = null
        }
    }

    /** A copy of [current] continuing over this job's transport. */
    protected abstract fun newCopyOneFile(current: CopyOneFile): CopyOneFile

    /** Begins the copy. */
    public abstract fun start()

    /** Copies everything before returning. */
    public abstract fun runBlocking()

    /** Cancels the job, deleting what it copied, like Lucene's `cancel`; a second cancel does nothing. */
    public open fun cancel(reason: String, exc: Throwable?) {
        if (this.exc != null) return
        dest.message("top: cancel after copying ${Node.bytesToString(totBytesCopied)}; exc=$exc:\n  files=${files?.keys}\n  copiedFiles=${copiedFiles.keys}")
        this.exc = exc ?: Throwable()
        cancelReason = reason
        for (f in copiedFiles.values) runCatching { dest.getDirectory().deleteFile(f) }
        current?.let { cur ->
            runCatching { cur.close() }
            if (dest.isVerboseFiles()) dest.message("remove partial file ${cur.tmpName}")
            dest.deleter.forceDeleteFile(cur.tmpName)
            current = null
        }
    }

    /** Whether this job copies a file [other] also copies. */
    public abstract fun conflicts(other: CopyJob): Boolean

    /** Renames the copied temporary files into place. */
    public abstract fun finish()

    /** Whether the job failed or was cancelled. */
    public abstract fun getFailed(): Boolean

    /** The files this job actually copies. */
    public abstract fun getFileNamesToCopy(): Set<String>

    /** Every file of the job's point, copied or already present. */
    public abstract fun getFileNames(): Set<String>

    /** The point being copied. */
    public abstract fun getCopyState(): CopyState

    /** Bytes copied so far. */
    public abstract fun getTotalBytesCopied(): Long

    private companion object {
        var counter = 0L
    }
}
