package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.IndexReader

/**
 * Manages safe acquisition, release, and controlled refresh of shared index resources, matching
 * Apache Lucene's `org.apache.lucene.search.ReferenceManager`.
 */
public abstract class ReferenceManager<G : Any>(
    initial: G,
) : AutoCloseable {
    /** Callback notified before and after refresh attempts. */
    public interface RefreshListener {
        /** Invoked just before a refresh begins. */
        public fun beforeRefresh() {}

        /** Invoked after a refresh attempt completes; [didRefresh] is `true` if swapped. */
        public fun afterRefresh(didRefresh: Boolean) {}
    }

    protected var current: G? = initial
    private val listeners: ArrayList<RefreshListener> = ArrayList()
    private var closed: Boolean = false

    private fun ensureOpen() {
        check(!closed && current != null) { "this ReferenceManager has been closed" }
    }

    /** Acquires the current reference, incrementing its ref count. Pair with [release]. */
    public fun acquire(): G {
        ensureOpen()
        val ref = checkNotNull(current)
        check(tryIncRef(ref)) { "Failed to increment reference count" }
        return ref
    }

    /** Releases a previously acquired reference. */
    public fun release(reference: G): Unit = decRef(reference)

    /** Attempts to refresh the managed reference if newer state is available. */
    public fun maybeRefresh(): Boolean {
        ensureOpen()
        return doMaybeRefresh()
    }

    /** Refreshes the managed reference synchronously. */
    public fun maybeRefreshBlocking() {
        ensureOpen()
        doMaybeRefresh()
    }

    private fun doMaybeRefresh(): Boolean {
        for (l in listeners) l.beforeRefresh()
        var refreshed = false
        try {
            val reference = checkNotNull(current)
            val newReference = refreshIfNeeded(reference)
            if (newReference != null) {
                swapReference(newReference)
                refreshed = true
            }
        } finally {
            for (l in listeners) l.afterRefresh(refreshed)
        }
        return refreshed
    }

    private fun swapReference(newReference: G) {
        val old = current
        current = newReference
        if (old != null) decRef(old)
    }

    /** Registers [listener] for refresh notifications. */
    public fun addListener(listener: RefreshListener) {
        if (listener !in listeners) listeners.add(listener)
    }

    /** Unregisters [listener]. */
    public fun removeListener(listener: RefreshListener) {
        listeners.remove(listener)
    }

    override fun close() {
        if (closed) return
        closed = true
        val cur = current
        current = null
        if (cur != null) decRef(cur)
        afterClose()
    }

    /** Decrements the reference count for [reference], closing underlying resources at 0. */
    protected abstract fun decRef(reference: G)

    /** Returns a refreshed instance if [referenceToRefresh] is stale, or `null` if up to date. */
    protected abstract fun refreshIfNeeded(referenceToRefresh: G): G?

    /** Increments the reference count for [reference], returning `false` if already closed. */
    protected abstract fun tryIncRef(reference: G): Boolean

    /** Returns the active reference count for [reference]. */
    protected abstract fun getRefCount(reference: G): Int

    /** Optional hook invoked after [close]. */
    protected open fun afterClose() {}
}

/**
 * Factory creating [IndexSearcher] instances for [SearcherManager], matching Apache Lucene's
 * `org.apache.lucene.search.SearcherFactory`.
 */
public open class SearcherFactory {
    /** Creates an [IndexSearcher] wrapping [reader] (with optional [previousReader] context). */
    public open fun newSearcher(reader: IndexReader, previousReader: IndexReader? = null): IndexSearcher =
        IndexSearcher(reader)
}

/**
 * Reference-counting [ReferenceManager] for [IndexSearcher] instances across reopens, matching
 * Apache Lucene's `org.apache.lucene.search.SearcherManager`.
 */
public class SearcherManager private constructor(
    initialSearcher: IndexSearcher,
    private val refCounts: MutableMap<IndexReader, Int>,
    private val reopen: (IndexReader) -> IndexReader?,
    private val searcherFactory: SearcherFactory,
) : ReferenceManager<IndexSearcher>(initialSearcher) {
    /**
     * Creates a [SearcherManager] starting with [initialReader] (ownership transferred to this
     * manager, ref count `1`), using [reopen] to produce updated readers during [maybeRefresh].
     */
    public constructor(
        initialReader: IndexReader,
        reopen: (IndexReader) -> IndexReader?,
        searcherFactory: SearcherFactory = SearcherFactory(),
    ) : this(
        initialSearcher = searcherFactory.newSearcher(initialReader, null),
        refCounts = HashMap<IndexReader, Int>().apply { put(initialReader, 1) },
        reopen = reopen,
        searcherFactory = searcherFactory,
    )

    override fun decRef(reference: IndexSearcher) {
        val r = reference.reader
        val count = refCounts[r] ?: return
        if (count <= 1) {
            refCounts.remove(r)
            r.close()
        } else {
            refCounts[r] = count - 1
        }
    }

    override fun tryIncRef(reference: IndexSearcher): Boolean {
        val r = reference.reader
        val count = refCounts[r] ?: return false
        if (count <= 0) return false
        refCounts[r] = count + 1
        return true
    }

    override fun getRefCount(reference: IndexSearcher): Int = refCounts[reference.reader] ?: 0

    override fun refreshIfNeeded(referenceToRefresh: IndexSearcher): IndexSearcher? {
        val newReader = reopen(referenceToRefresh.reader) ?: return null
        if (newReader === referenceToRefresh.reader) return null
        refCounts[newReader] = 1
        return searcherFactory.newSearcher(newReader, referenceToRefresh.reader)
    }

    /** Returns `true` if the managed reader has zero pending updates (current is still live). */
    public fun isSearcherCurrent(): Boolean {
        val s = acquire()
        return try {
            val next = reopen(s.reader)
            if (next != null && next !== s.reader) {
                next.close()
                false
            } else {
                true
            }
        } finally {
            release(s)
        }
    }
}

/**
 * Retains pinned [IndexSearcher] snapshots by version across refreshes so paginated sessions remain
 * consistent until pruned, matching Apache Lucene's `org.apache.lucene.search.SearcherLifetimeManager`.
 */
public class SearcherLifetimeManager(
    private val clockSeconds: () -> Double = { 0.0 },
    private val onCloseSearcher: (IndexSearcher) -> Unit = { it.reader.close() },
) : AutoCloseable {
    /** Decides whether a recorded searcher of age [ageSec] should be pruned. */
    public fun interface Pruner {
        /** Returns `true` to prune [searcher] given [ageSec] since replacement. */
        public fun doPrune(ageSec: Double, searcher: IndexSearcher): Boolean
    }

    /** Prunes any searcher replaced more than [maxAgeSec] seconds ago. */
    public class PruneByAge(
        /** Maximum retention age in seconds. */
        public val maxAgeSec: Double,
    ) : Pruner {
        init {
            require(maxAgeSec >= 0.0) { "maxAgeSec must be non-negative, got $maxAgeSec" }
        }

        override fun doPrune(ageSec: Double, searcher: IndexSearcher): Boolean = ageSec > maxAgeSec
    }

    private class Tracker(
        val version: Long,
        val searcher: IndexSearcher,
        val recordTimeSec: Double,
        var refCount: Int = 1,
    )

    private val searchers: LinkedHashMap<Long, Tracker> = LinkedHashMap()
    private val bySearcher: HashMap<IndexSearcher, Tracker> = HashMap()
    private var closed: Boolean = false

    private fun ensureOpen() {
        check(!closed) { "this SearcherLifetimeManager has been closed" }
    }

    private fun releaseTracker(tracker: Tracker) {
        tracker.refCount--
        if (tracker.refCount == 0) {
            bySearcher.remove(tracker.searcher)
            onCloseSearcher(tracker.searcher)
        }
    }

    /**
     * Records [searcher] under [version] and returns [version]. If [version] is already recorded,
     * leaves the existing entry unchanged.
     */
    public fun record(searcher: IndexSearcher, version: Long): Long {
        ensureOpen()
        if (version !in searchers) {
            val tracker = Tracker(version, searcher, clockSeconds())
            searchers[version] = tracker
            bySearcher[searcher] = tracker
        }
        return version
    }

    /**
     * Acquires the recorded [IndexSearcher] for [version], or returns `null` if it has been pruned.
     * Pair every non-null return with [release].
     */
    public fun acquire(version: Long): IndexSearcher? {
        ensureOpen()
        val tracker = searchers[version] ?: return null
        tracker.refCount++
        return tracker.searcher
    }

    /** Releases a searcher previously returned by [acquire]. */
    public fun release(searcher: IndexSearcher) {
        val tracker = bySearcher[searcher] ?: return
        releaseTracker(tracker)
    }

    /**
     * Passes tracked searchers in newest-to-oldest order to [pruner], removing and releasing any for
     * which [Pruner.doPrune] returns `true`. The newest live searcher always has `ageSec = 0.0`.
     */
    public fun prune(pruner: Pruner) {
        val ordered = searchers.values.sortedByDescending { it.recordTimeSec }
        val now = clockSeconds()
        var first = true
        var lastRecordTimeSec = 0.0
        for (tracker in ordered) {
            val ageSec = if (first) 0.0 else now - lastRecordTimeSec
            first = false
            if (pruner.doPrune(ageSec, tracker.searcher)) {
                searchers.remove(tracker.version)
                releaseTracker(tracker)
            }
            lastRecordTimeSec = tracker.recordTimeSec
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        val snapshot = searchers.values.toList()
        searchers.clear()
        for (tracker in snapshot) {
            releaseTracker(tracker)
        }
    }
}

/**
 * Tracks live uncommitted field values and deletions per document ID across [ReferenceManager]
 * refreshes, pruning buffered entries once a refresh completes, matching Apache Lucene's
 * `org.apache.lucene.search.LiveFieldValues`.
 */
public abstract class LiveFieldValues<S : Any, T : Any>(
    private val mgr: ReferenceManager<S>,
    private val missingValue: T,
) : ReferenceManager.RefreshListener, AutoCloseable {
    private var current: HashMap<String, T> = HashMap()
    private var old: HashMap<String, T> = HashMap()

    init {
        mgr.addListener(this)
    }

    override fun close() {
        mgr.removeListener(this)
    }

    override fun beforeRefresh() {
        old = current
        current = HashMap()
    }

    override fun afterRefresh(didRefresh: Boolean) {
        old = HashMap()
    }

    /** Records that document [id] was updated with live [value]. */
    public fun add(id: String, value: T) {
        current[id] = value
    }

    /** Records that document [id] was deleted (returning `null` from [get] until pruned). */
    public fun delete(id: String) {
        current[id] = missingValue
    }

    /** Approximate number of uncommitted entries held in RAM across live and pending refresh maps. */
    public fun size(): Int = current.size + old.size

    /**
     * Returns the live value for [id] (check-pointing through uncommitted buffers first, falling
     * back to [lookupFromSearcher] on an acquired [S]), or `null` if missing or deleted.
     */
    public fun get(id: String): T? {
        val cur = current[id]
        if (cur == missingValue) return null
        if (cur != null) return cur

        val prev = old[id]
        if (prev == missingValue) return null
        if (prev != null) return prev

        val s = mgr.acquire()
        return try {
            lookupFromSearcher(s, id)
        } finally {
            mgr.release(s)
        }
    }

    /** Reads the committed field value for [id] from an acquired searcher [s]. */
    protected abstract fun lookupFromSearcher(s: S, id: String): T?
}
