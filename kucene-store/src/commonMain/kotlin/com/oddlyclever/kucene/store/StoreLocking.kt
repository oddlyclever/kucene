package com.oddlyclever.kucene.store

/**
 * Exclusive directory lock handle extending [DirectoryLock], matching Apache Lucene's
 * `org.apache.lucene.store.Lock`.
 */
public abstract class Lock : DirectoryLock {
    /** Releases this lock. */
    abstract override fun close()

    /** Verifies this lock is still valid, throwing [LockObtainFailedException] or [AlreadyClosedException] if not. */
    abstract override fun ensureValid()
}

/**
 * Factory creating exclusive write [Lock]s against a [Directory], matching Apache Lucene's
 * `org.apache.lucene.store.LockFactory`.
 */
public abstract class LockFactory {
    /** Obtains an exclusive [Lock] named [lockName] on [dir]. */
    public abstract fun obtainLock(dir: Directory, lockName: String): Lock
}

/**
 * No-op [LockFactory] returning a shared valid lock for read-only or externally synchronized
 * indexes, matching Apache Lucene's `org.apache.lucene.store.NoLockFactory`.
 */
public class NoLockFactory private constructor() : LockFactory() {
    override fun obtainLock(dir: Directory, lockName: String): Lock = SINGLETON_LOCK

    public companion object {
        /** Singleton [NoLockFactory] instance. */
        public val INSTANCE: NoLockFactory = NoLockFactory()

        internal val SINGLETON_LOCK: Lock = object : Lock() {
            override fun close() = Unit
            override fun ensureValid() = Unit
            override fun toString(): String = "NoLock"
        }
    }
}

/**
 * In-process [LockFactory] storing held lock names within this factory instance, matching Apache
 * Lucene's `org.apache.lucene.store.SingleInstanceLockFactory`.
 */
public class SingleInstanceLockFactory : LockFactory() {
    internal val locks: HashSet<String> = HashSet()

    override fun obtainLock(dir: Directory, lockName: String): Lock {
        if (!locks.add(lockName)) {
            throw LockObtainFailedException("lock instance already obtained: ($dir, $lockName)")
        }
        return SingleInstanceLock(lockName)
    }

    private inner class SingleInstanceLock(private val lockName: String) : Lock() {
        private var closed = false

        override fun ensureValid() {
            if (closed) {
                throw AlreadyClosedException("Lock instance already released: $this")
            }
            if (!locks.contains(lockName)) {
                throw AlreadyClosedException("Lock instance was invalidated from map: $this")
            }
        }

        override fun close() {
            if (closed) return
            try {
                if (!locks.remove(lockName)) {
                    throw AlreadyClosedException("Lock was already released: $this")
                }
            } finally {
                closed = true
            }
        }

        override fun toString(): String = "SingleInstanceLock($lockName)"
    }
}

/**
 * Base [LockFactory] for filesystem-backed [FSDirectory] implementations, matching Apache Lucene's
 * `org.apache.lucene.store.FSLockFactory`.
 */
public abstract class FSLockFactory : LockFactory() {
    final override fun obtainLock(dir: Directory, lockName: String): Lock {
        if (dir !is FSDirectory) {
            throw UnsupportedOperationException(
                "${this::class.simpleName} can only be used with FSDirectory subclasses, got: $dir",
            )
        }
        return obtainFSLock(dir, lockName)
    }

    /** Acquires a filesystem-backed lock named [lockName] inside [dir]. */
    protected abstract fun obtainFSLock(dir: FSDirectory, lockName: String): Lock

    public companion object {
        /** Returns the default filesystem [FSLockFactory] ([NativeFSLockFactory.INSTANCE]). */
        public fun getDefault(): FSLockFactory = NativeFSLockFactory.INSTANCE
    }
}

/**
 * Lock factory implementing locks via creation and deletion of lock files on [FSDirectory]
 * backends (JVM, Android, Apple, Linux, and Windows; JS/WasmJS main thread throws
 * [UnsupportedOperationException] via [openFileSystemDirectory]), matching Apache Lucene's
 * `org.apache.lucene.store.SimpleFSLockFactory`.
 */
public class SimpleFSLockFactory private constructor() : FSLockFactory() {
    override fun obtainFSLock(dir: FSDirectory, lockName: String): Lock {
        if (dir.listAll().contains(lockName)) {
            throw LockObtainFailedException("Lock held elsewhere: ${dir.directoryPath}/$lockName")
        }
        try {
            dir.createOutput(lockName, IOContext.DEFAULT).close()
        } catch (e: FileAlreadyExistsStoreException) {
            throw LockObtainFailedException("Lock held elsewhere: ${dir.directoryPath}/$lockName", e)
        }
        return SimpleFSLock(dir, lockName)
    }

    private class SimpleFSLock(
        private val dir: FSDirectory,
        private val lockName: String,
    ) : Lock() {
        private var closed = false

        override fun ensureValid() {
            if (closed) {
                throw AlreadyClosedException("Lock instance already released: $this")
            }
            if (!dir.listAll().contains(lockName)) {
                throw LockObtainFailedException("Lock file deleted: $lockName")
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                if (dir.listAll().contains(lockName)) {
                    dir.deleteFile(lockName)
                }
            } catch (t: Throwable) {
                throw LockReleaseFailedException("Unable to remove lock file: $lockName", t)
            }
        }

        override fun toString(): String = "SimpleFSLock(path=${dir.directoryPath}/$lockName)"
    }

    public companion object {
        /** Singleton [SimpleFSLockFactory] instance. */
        public val INSTANCE: SimpleFSLockFactory = SimpleFSLockFactory()
    }
}

/**
 * Native OS file lock factory delegating to the backing [FSDirectory] lock implementation
 * (JVM, Android, Apple, Linux, and Windows; JS/WasmJS main thread throws
 * [UnsupportedOperationException] via [openFileSystemDirectory]), matching Apache Lucene's
 * `org.apache.lucene.store.NativeFSLockFactory`.
 */
public class NativeFSLockFactory private constructor() : FSLockFactory() {
    override fun obtainFSLock(dir: FSDirectory, lockName: String): Lock {
        val raw = dir.backing.obtainLock(lockName)
        return NativeFSLock(raw, lockName)
    }

    private class NativeFSLock(
        private val raw: DirectoryLock,
        private val lockName: String,
    ) : Lock() {
        private var closed = false

        override fun ensureValid() {
            if (closed) {
                throw AlreadyClosedException("Lock instance already released: $this")
            }
            raw.ensureValid()
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                raw.close()
            } catch (t: Throwable) {
                throw LockReleaseFailedException("Unable to release native lock: $lockName", t)
            }
        }

        override fun toString(): String = "NativeFSLock($lockName)"
    }

    public companion object {
        /** Singleton [NativeFSLockFactory] instance. */
        public val INSTANCE: NativeFSLockFactory = NativeFSLockFactory()
    }
}

/**
 * [FilterDirectory] retrying failed lock acquisitions up to [lockWaitTimeout] milliseconds,
 * matching Apache Lucene's `org.apache.lucene.store.SleepingLockWrapper`.
 */
public class SleepingLockWrapper(
    delegate: Directory,
    private val lockWaitTimeout: Long,
    private val pollInterval: Long = DEFAULT_POLL_INTERVAL,
    private val onRetrySleep: (Long) -> Unit = {},
) : FilterDirectory(delegate) {
    init {
        require(lockWaitTimeout >= 0L || lockWaitTimeout == LOCK_OBTAIN_WAIT_FOREVER) {
            "lockWaitTimeout must be >= 0 or LOCK_OBTAIN_WAIT_FOREVER, got $lockWaitTimeout"
        }
        require(pollInterval > 0L) { "pollInterval must be positive, got $pollInterval" }
    }

    override fun obtainLock(name: String): DirectoryLock {
        var slept = 0L
        var lastFailure: LockObtainFailedException? = null
        while (true) {
            try {
                return delegate.obtainLock(name)
            } catch (e: LockObtainFailedException) {
                lastFailure = e
                if (lockWaitTimeout != LOCK_OBTAIN_WAIT_FOREVER && slept >= lockWaitTimeout) {
                    throw LockObtainFailedException(
                        "Lock obtain timed out after $slept ms: $name",
                        lastFailure,
                    )
                }
                onRetrySleep(pollInterval)
                slept += pollInterval
            }
        }
    }

    override fun toString(): String = "SleepingLockWrapper($delegate)"

    public companion object {
        /** Sentinel instructing [SleepingLockWrapper] to retry indefinitely. */
        public const val LOCK_OBTAIN_WAIT_FOREVER: Long = -1L

        /** Default retry polling interval in milliseconds (`1000`). */
        public const val DEFAULT_POLL_INTERVAL: Long = 1000L
    }
}

/**
 * [FilterDirectory] verifying [writeLock] validity prior to every mutating directory operation,
 * matching Apache Lucene's `org.apache.lucene.store.LockValidatingDirectoryWrapper`.
 */
public class LockValidatingDirectoryWrapper(
    delegate: Directory,
    private val writeLock: DirectoryLock,
) : FilterDirectory(delegate) {
    override fun deleteFile(name: String) {
        writeLock.ensureValid()
        delegate.deleteFile(name)
    }

    override fun createOutput(name: String): IndexOutput {
        writeLock.ensureValid()
        return delegate.createOutput(name)
    }

    override fun createOutput(name: String, context: IOContext): IndexOutput {
        writeLock.ensureValid()
        return delegate.createOutput(name, context)
    }

    override fun copyFrom(from: Directory, src: String, dest: String) {
        writeLock.ensureValid()
        delegate.copyFrom(from, src, dest)
    }

    override fun copyFrom(from: Directory, src: String, dest: String, context: IOContext) {
        writeLock.ensureValid()
        delegate.copyFrom(from, src, dest, context)
    }

    override fun rename(source: String, dest: String) {
        writeLock.ensureValid()
        delegate.rename(source, dest)
    }

    override fun syncMetaData() {
        writeLock.ensureValid()
        delegate.syncMetaData()
    }

    override fun sync(names: Collection<String>) {
        writeLock.ensureValid()
        delegate.sync(names)
    }
}

/**
 * Delegating [LockFactory] verifying each lock acquisition and release against a remote or
 * callback oracle, matching Apache Lucene's `org.apache.lucene.store.VerifyingLockFactory`.
 */
public class VerifyingLockFactory(
    private val lf: LockFactory,
    private val verify: (Byte) -> Byte,
) : LockFactory() {
    override fun obtainLock(dir: Directory, lockName: String): Lock {
        val inner = lf.obtainLock(dir, lockName)
        var verified = false
        try {
            val resp = verify(MSG_LOCK_ACQUIRED.toByte()).toInt()
            if (resp != MSG_LOCK_ACQUIRED) {
                throw StoreException("Lock verification failed on acquire: expected $MSG_LOCK_ACQUIRED, got $resp")
            }
            verified = true
            return CheckedLock(inner)
        } finally {
            if (!verified) {
                inner.close()
            }
        }
    }

    private inner class CheckedLock(private val lock: Lock) : Lock() {
        override fun ensureValid() {
            lock.ensureValid()
        }

        override fun close() {
            try {
                lock.ensureValid()
                val resp = verify(MSG_LOCK_RELEASED.toByte()).toInt()
                if (resp != MSG_LOCK_RELEASED) {
                    throw StoreException("Lock verification failed on release: expected $MSG_LOCK_RELEASED, got $resp")
                }
            } finally {
                lock.close()
            }
        }
    }

    public companion object {
        /** Protocol message byte indicating lock release (`0`). */
        public const val MSG_LOCK_RELEASED: Int = 0

        /** Protocol message byte indicating lock acquisition (`1`). */
        public const val MSG_LOCK_ACQUIRED: Int = 1
    }
}

/**
 * Pure-Kotlin state verifier enforcing mutual exclusion across simulated lock clients, matching
 * Apache Lucene's `org.apache.lucene.store.LockVerifyServer`.
 */
public class LockVerifyServer {
    private var lockedId: Int = -1

    /** Returns the ID of the client currently holding the lock, or `-1` when unlocked. */
    public fun currentHolder(): Int = lockedId

    /**
     * Validates and applies a lock state transition ([VerifyingLockFactory.MSG_LOCK_ACQUIRED] or
     * [VerifyingLockFactory.MSG_LOCK_RELEASED]) for [clientId], returning the echoed [command].
     */
    public fun processMessage(clientId: Int, command: Byte): Byte {
        when (command.toInt()) {
            VerifyingLockFactory.MSG_LOCK_ACQUIRED -> {
                if (lockedId != -1) {
                    throw IllegalStateException(
                        "Client $clientId obtained lock while already held by $lockedId",
                    )
                }
                lockedId = clientId
            }
            VerifyingLockFactory.MSG_LOCK_RELEASED -> {
                if (lockedId != clientId) {
                    throw IllegalStateException(
                        "Client $clientId released lock while held by $lockedId",
                    )
                }
                lockedId = -1
            }
            else -> throw IllegalArgumentException("Unrecognized lock command: $command")
        }
        return command
    }

    public companion object {
        /** Coordination handshake byte used by Lucene's lock verify test harness (`43`). */
        public const val START_GUN_SIGNAL: Int = 43
    }
}

/**
 * Pure-Kotlin lock acquisition/release stress utility for [Directory] and [LockFactory] testing,
 * matching Apache Lucene's `org.apache.lucene.store.LockStressTest`.
 */
public class LockStressTest {
    /**
     * Repeatedly acquires, validates, and releases [LOCK_FILE_NAME] for [rounds] iterations using
     * [lockFactory] (or `dir.obtainLock` when `null`), returning completed round count.
     */
    public fun run(dir: Directory, rounds: Int, lockFactory: LockFactory? = null): Int {
        require(rounds >= 0) { "rounds must be non-negative, got $rounds" }
        var completed = 0
        repeat(rounds) {
            val lock = if (lockFactory != null) {
                lockFactory.obtainLock(dir, LOCK_FILE_NAME)
            } else {
                dir.obtainLock(LOCK_FILE_NAME)
            }
            lock.use {
                it.ensureValid()
            }
            completed++
        }
        return completed
    }

    public companion object {
        /** Default lock file name used by stress tests (`"test.lock"`). */
        public const val LOCK_FILE_NAME: String = "test.lock"
    }
}
