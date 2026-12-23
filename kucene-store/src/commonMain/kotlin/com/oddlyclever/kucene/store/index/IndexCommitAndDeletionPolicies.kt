package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.InfoStream
import kotlin.jvm.JvmOverloads

/**
 * Protocol for two-phase commit participants (`prepareCommit`, `commit`, `rollback`), matching
 * Apache Lucene's `org.apache.lucene.index.TwoPhaseCommit`.
 */
public interface TwoPhaseCommit {
    /**
     * Stages pending changes prior to [commit]; returns the resulting commit sequence number or
     * `-1` if there were no changes to prepare.
     */
    public fun prepareCommit(): Long

    /**
     * Makes previously prepared changes (or implicitly prepares and commits) durable; returns the
     * commit sequence number or `-1` if no changes occurred.
     */
    public fun commit(): Long

    /** Aborts any uncommitted or prepared changes back to the prior commit state. */
    public fun rollback()
}

/**
 * Coordinates atomic two-phase commit across multiple [TwoPhaseCommit] participants, rolling back
 * every participant if any `prepareCommit` or `commit` step fails, matching Apache Lucene's
 * `org.apache.lucene.index.TwoPhaseCommitTool`.
 */
public object TwoPhaseCommitTool {
    /** Exception thrown when [TwoPhaseCommit.prepareCommit] fails on one participant. */
    public class PrepareCommitFailException(
        cause: Throwable,
        /** Participant whose [TwoPhaseCommit.prepareCommit] invocation failed. */
        public val obj: TwoPhaseCommit,
    ) : Exception("prepareCommit() failed on $obj", cause)

    /** Exception thrown when [TwoPhaseCommit.commit] fails on one participant. */
    public class CommitFailException(
        cause: Throwable,
        /** Participant whose [TwoPhaseCommit.commit] invocation failed. */
        public val obj: TwoPhaseCommit,
    ) : Exception("commit() failed on $obj", cause)

    private fun rollback(vararg objects: TwoPhaseCommit?) {
        for (obj in objects) {
            if (obj == null) continue
            try {
                obj.rollback()
            } catch (_: Throwable) {
                // Best-effort rollback across remaining participants, matching Lucene.
            }
        }
    }

    /** Executes two-phase commit across all non-null participants in [objects]. */
    public fun execute(vararg objects: TwoPhaseCommit?) {
        var current: TwoPhaseCommit? = null
        try {
            for (obj in objects) {
                if (obj == null) continue
                current = obj
                obj.prepareCommit()
            }
        } catch (t: Throwable) {
            rollback(*objects)
            throw PrepareCommitFailException(t, checkNotNull(current))
        }

        try {
            for (obj in objects) {
                if (obj == null) continue
                current = obj
                obj.commit()
            }
        } catch (t: Throwable) {
            rollback(*objects)
            throw CommitFailException(t, checkNotNull(current))
        }
    }
}

/**
 * Snapshot representing a single committed point in time in an index [Directory], matching Apache
 * Lucene's `org.apache.lucene.index.IndexCommit`.
 */
public abstract class IndexCommit protected constructor() : Comparable<IndexCommit> {
    /** Returns the `segments_N` commit file name. */
    public abstract fun getSegmentsFileName(): String

    /** Returns the set of all index file names referenced by this commit. */
    public abstract fun getFileNames(): Collection<String>

    /** Returns the [Directory] containing this commit. */
    public abstract fun getDirectory(): Directory

    /** Schedules this commit point for deletion if no longer retained. */
    public abstract fun delete()

    /** Returns `true` if [delete] has been invoked on this commit. */
    public abstract fun isDeleted(): Boolean

    /** Returns the number of segments in this commit. */
    public abstract fun getSegmentCount(): Int

    /** Returns the monotonically increasing generation number of this commit. */
    public abstract fun getGeneration(): Long

    /** Returns user metadata key-value pairs persisted with this commit. */
    public abstract fun getUserData(): Map<String, String>

    override fun compareTo(other: IndexCommit): Int {
        if (getDirectory() !== other.getDirectory()) {
            throw UnsupportedOperationException("cannot compare IndexCommits from two different directories")
        }
        return getGeneration().compareTo(other.getGeneration())
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is IndexCommit &&
                other.getDirectory() === getDirectory() &&
                other.getGeneration() == getGeneration()
            )

    override fun hashCode(): Int =
        31 * getDirectory().hashCode() + getGeneration().hashCode()
}

/**
 * Policy invoked at writer startup and after each commit to decide which historical [IndexCommit]
 * points may be deleted, matching Apache Lucene's `org.apache.lucene.index.IndexDeletionPolicy`.
 */
public abstract class IndexDeletionPolicy protected constructor() {
    /** Called once when opening an index writer; oldest commit is first, newest is last. */
    public abstract fun onInit(commits: List<IndexCommit>)

    /** Called after each successful commit; oldest commit is first, newest is last. */
    public abstract fun onCommit(commits: List<IndexCommit>)
}

/**
 * Default [IndexDeletionPolicy] removing all historical commits except the most recent one,
 * matching Apache Lucene's `org.apache.lucene.index.KeepOnlyLastCommitDeletionPolicy`.
 */
public class KeepOnlyLastCommitDeletionPolicy : IndexDeletionPolicy() {
    override fun onInit(commits: List<IndexCommit>) {
        onCommit(commits)
    }

    override fun onCommit(commits: List<IndexCommit>) {
        for (i in 0 until commits.size - 1) {
            commits[i].delete()
        }
    }
}

/**
 * [IndexDeletionPolicy] retaining at most the [numCommitsToKeep] most recent commits, matching
 * Apache Lucene's `org.apache.lucene.index.KeepLastNCommitsDeletionPolicy`.
 */
public open class KeepLastNCommitsDeletionPolicy(
    private val numCommitsToKeep: Int,
) : IndexDeletionPolicy() {
    init {
        require(numCommitsToKeep > 0) {
            "number of recent commits to keep must be positive (got: $numCommitsToKeep)"
        }
    }

    override fun onInit(commits: List<IndexCommit>) {
        onCommit(commits)
    }

    override fun onCommit(commits: List<IndexCommit>) {
        val deleteCount = commits.size - numCommitsToKeep
        for (i in 0 until deleteCount) {
            commits[i].delete()
        }
    }
}

/**
 * [IndexDeletionPolicy] that never deletes any prior commits, matching Apache Lucene's
 * `org.apache.lucene.index.NoDeletionPolicy`.
 */
public class NoDeletionPolicy private constructor() : IndexDeletionPolicy() {
    override fun onInit(commits: List<IndexCommit>) {}

    override fun onCommit(commits: List<IndexCommit>) {}

    public companion object {
        /** Singleton [NoDeletionPolicy] instance. */
        public val INSTANCE: IndexDeletionPolicy = NoDeletionPolicy()
    }
}

/**
 * [IndexDeletionPolicy] wrapper pinning arbitrary commits via [snapshot] and unpinning via
 * [release] so backups or readers can access commit files safely, matching Apache Lucene's
 * `org.apache.lucene.index.SnapshotDeletionPolicy`.
 */
public open class SnapshotDeletionPolicy(
    private val primary: IndexDeletionPolicy,
) : IndexDeletionPolicy() {
    /** Reference counts per snapshotted commit generation. */
    protected val refCounts: MutableMap<Long, Int> = HashMap()

    /** Active [IndexCommit] instances indexed by commit generation. */
    protected val indexCommits: MutableMap<Long, IndexCommit> = HashMap()

    /** Most recent commit seen by [onInit] or [onCommit]. */
    protected var lastCommit: IndexCommit? = null

    private var initCalled: Boolean = false

    override fun onCommit(commits: List<IndexCommit>) {
        primary.onCommit(wrapCommits(commits))
        lastCommit = commits.lastOrNull()
    }

    override fun onInit(commits: List<IndexCommit>) {
        initCalled = true
        primary.onInit(wrapCommits(commits))
        for (ic in commits) {
            val gen = ic.getGeneration()
            if (gen in refCounts) {
                indexCommits[gen] = ic
            }
        }
        if (commits.isNotEmpty()) lastCommit = commits.last()
    }

    /**
     * Pins and returns the most recent [IndexCommit].
     *
     * @throws IllegalStateException if no writer has initialised this policy, or the index has no commit yet.
     */
    public open fun snapshot(): IndexCommit {
        check(initCalled) { NOT_USED_BY_WRITER }
        val commit = lastCommit ?: throw IllegalStateException("No index commit to snapshot")
        incRef(commit)
        return commit
    }

    /** Unpins a previously snapshotted [commit]. */
    public open fun release(commit: IndexCommit) {
        releaseGen(commit.getGeneration())
    }

    /**
     * Decrements the pin count for [gen]; once it reaches zero the commit can be deleted at the next commit.
     *
     * @throws IllegalStateException if no writer has initialised this policy.
     * @throws IllegalArgumentException if [gen] is not snapshotted.
     */
    protected fun releaseGen(gen: Long) {
        check(initCalled) { NOT_USED_BY_WRITER }
        val count = refCounts[gen]
            ?: throw IllegalArgumentException("commit gen=$gen is not currently snapshotted")
        if (count <= 1) {
            refCounts.remove(gen)
            indexCommits.remove(gen)
        } else {
            refCounts[gen] = count - 1
        }
    }

    /** Increments snapshot pin count for [ic]. */
    protected fun incRef(ic: IndexCommit) {
        val gen = ic.getGeneration()
        val prev = refCounts[gen]
        if (prev == null) indexCommits[gen] = lastCommit ?: ic
        refCounts[gen] = (prev ?: 0) + 1
    }

    /** Returns all currently snapshotted [IndexCommit] instances. */
    public fun getSnapshots(): List<IndexCommit> = indexCommits.values.toList()

    /** Returns the total number of active snapshot references. */
    public fun getSnapshotCount(): Int = refCounts.values.sum()

    /** Returns the pinned [IndexCommit] for [gen], or `null` if not currently snapshotted. */
    public fun getIndexCommit(gen: Long): IndexCommit? = indexCommits[gen]

    private companion object {
        const val NOT_USED_BY_WRITER: String = "this instance is not being used by IndexWriter; be sure to use the instance returned from writer.getConfig().getIndexDeletionPolicy()"
    }

    private fun wrapCommits(commits: List<IndexCommit>): List<IndexCommit> =
        commits.map { SnapshotCommitPoint(it) }

    private inner class SnapshotCommitPoint(
        private val cp: IndexCommit,
    ) : IndexCommit() {
        override fun delete() {
            if (cp.getGeneration() !in refCounts) {
                cp.delete()
            }
        }

        override fun isDeleted(): Boolean = cp.isDeleted()
        override fun getSegmentsFileName(): String = cp.getSegmentsFileName()
        override fun getFileNames(): Collection<String> = cp.getFileNames()
        override fun getDirectory(): Directory = cp.getDirectory()
        override fun getGeneration(): Long = cp.getGeneration()
        override fun getUserData(): Map<String, String> = cp.getUserData()
        override fun getSegmentCount(): Int = cp.getSegmentCount()
        override fun toString(): String = "SnapshotDeletionPolicy.SnapshotCommitPoint($cp)"
    }
}

/**
 * [SnapshotDeletionPolicy] persisting active snapshot generation pins into [SNAPSHOTS_PREFIX]`N`
 * files inside [dir], matching Apache Lucene's
 * `org.apache.lucene.index.PersistentSnapshotDeletionPolicy`, file format included: a codec header
 * (`snapshots`, version 0), the number of pinned generations, then each generation and its count.
 *
 * [createFresh] deletes any saved snapshots first, as Lucene's `OpenMode.CREATE`; otherwise the newest
 * readable `snapshots_N` file is loaded and older ones are deleted, as `OpenMode.CREATE_OR_APPEND`.
 *
 * @throws CorruptIndexException if no saved snapshots file can be read.
 */
public open class PersistentSnapshotDeletionPolicy @JvmOverloads constructor(
    primary: IndexDeletionPolicy,
    private val dir: Directory,
    createFresh: Boolean = false,
) : SnapshotDeletionPolicy(primary) {
    private var nextWriteGen: Long = 0L

    init {
        if (createFresh) {
            for (name in dir.listAll()) {
                if (name.startsWith(SNAPSHOTS_PREFIX)) dir.deleteFile(name)
            }
        }
        loadPriorSnapshots()
    }

    /** Returns the most recently persisted `snapshots_N` file name, or `null` if none saved. */
    public fun getLastSaveFile(): String? =
        if (nextWriteGen == 0L) null else "$SNAPSHOTS_PREFIX${nextWriteGen - 1L}"

    /** Snapshots the last commit and persists the pins before returning, as Lucene does. */
    override fun snapshot(): IndexCommit {
        val ic = super.snapshot()
        var success = false
        try {
            persist()
            success = true
        } finally {
            if (!success) {
                try {
                    super.release(ic)
                } catch (_: Exception) {
                }
            }
        }
        return ic
    }

    /** Releases [commit] and persists the pins before returning. */
    override fun release(commit: IndexCommit) {
        super.release(commit)
        var success = false
        try {
            persist()
            success = true
        } finally {
            if (!success) {
                try {
                    incRef(commit)
                } catch (_: Exception) {
                }
            }
        }
    }

    /** Releases a persisted snapshot identified purely by commit generation [gen]. */
    public fun release(gen: Long) {
        releaseGen(gen)
        persist()
    }

    private fun persist() {
        val fileName = "$SNAPSHOTS_PREFIX$nextWriteGen"
        var success = false
        try {
            dir.createOutput(fileName).use { out ->
                out.writeBEInt(CODEC_MAGIC)
                out.writeString(CODEC_NAME)
                out.writeBEInt(VERSION_CURRENT)
                out.writeVInt(refCounts.size)
                for ((gen, count) in refCounts) {
                    out.writeVLong(gen)
                    out.writeVInt(count)
                }
            }
            success = true
        } finally {
            if (!success) {
                try {
                    dir.deleteFile(fileName)
                } catch (_: Exception) {
                }
            }
        }
        dir.sync(listOf(fileName))
        if (nextWriteGen > 0L) {
            try {
                dir.deleteFile("$SNAPSHOTS_PREFIX${nextWriteGen - 1L}")
            } catch (_: Exception) {
            }
        }
        nextWriteGen++
    }

    private fun loadPriorSnapshots() {
        var genLoaded = -1L
        var failure: Exception? = null
        val snapshotFiles = ArrayList<String>()
        for (file in dir.listAll()) {
            if (!file.startsWith(SNAPSHOTS_PREFIX)) continue
            val gen = file.substring(SNAPSHOTS_PREFIX.length).toLong()
            if (genLoaded != -1L && gen <= genLoaded) continue
            snapshotFiles += file
            val loaded = HashMap<Long, Int>()
            try {
                dir.openInput(file).use { input ->
                    val magic = input.readBEInt()
                    if (magic != CODEC_MAGIC) {
                        throw CorruptIndexException("codec header mismatch: actual header=$magic vs expected header=$CODEC_MAGIC", input)
                    }
                    val codec = input.readString()
                    if (codec != CODEC_NAME) {
                        throw CorruptIndexException("codec mismatch: actual codec=$codec vs expected codec=$CODEC_NAME", input)
                    }
                    val version = input.readBEInt()
                    if (version != VERSION_START) {
                        throw CorruptIndexException("unsupported snapshots version $version", input)
                    }
                    val count = input.readVInt()
                    repeat(count) {
                        val commitGen = input.readVLong()
                        loaded[commitGen] = input.readVInt()
                    }
                }
            } catch (e: Exception) {
                if (failure == null) failure = e
            }
            genLoaded = gen
            refCounts.clear()
            refCounts.putAll(loaded)
        }
        if (genLoaded == -1L) {
            failure?.let { throw it }
        } else {
            if (snapshotFiles.size > 1) {
                val current = "$SNAPSHOTS_PREFIX$genLoaded"
                for (file in snapshotFiles) {
                    if (file != current) {
                        try {
                            dir.deleteFile(file)
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            nextWriteGen = genLoaded + 1L
        }
    }

    public companion object {
        /** Filename prefix for persisted snapshot pin files (`"snapshots_"`). */
        public const val SNAPSHOTS_PREFIX: String = "snapshots_"

        private const val CODEC_NAME = "snapshots"
        private const val CODEC_MAGIC = 0x3fd76c17
        private const val VERSION_START = 0
        private const val VERSION_CURRENT = VERSION_START
    }
}

/**
 * Merged-segment warmer touching norms, doc values, terms, stored fields, and vectors so OS/reader
 * structures are populated before swap, matching Apache Lucene's
 * `org.apache.lucene.index.SimpleMergedSegmentWarmer`.
 */
public open class SimpleMergedSegmentWarmer(
    private val infoStream: InfoStream,
) {
    /** Warms metadata and core structures of [reader]. */
    public open fun warm(reader: LeafReader) {
        var indexedCount = 0
        var docValuesCount = 0
        var normsCount = 0
        for (info in reader.fieldInfos) {
            if (info.hasNorms) {
                reader.norms(info.name)
                normsCount++
            }
            if (info.docValuesType != DocValuesType.NONE) {
                when (info.docValuesType) {
                    DocValuesType.NUMERIC -> reader.numericDocValues(info.name)
                    DocValuesType.BINARY -> reader.binaryDocValues(info.name)
                    DocValuesType.SORTED -> reader.sortedDocValues(info.name)
                    DocValuesType.SORTED_NUMERIC -> reader.sortedNumericDocValues(info.name)
                    DocValuesType.SORTED_SET -> reader.sortedSetDocValues(info.name)
                    DocValuesType.NONE -> Unit
                }
                docValuesCount++
            }
            if (info.indexOptions != IndexOptions.NONE) {
                reader.terms(info.name)
                indexedCount++
            }
        }
        reader.storedFields()
        if (infoStream.isEnabled("SMSW")) {
            infoStream.message(
                "SMSW",
                "warmed segment: maxDoc=${reader.maxDoc} indexed=$indexedCount docValues=$docValuesCount norms=$normsCount",
            )
        }
    }
}
