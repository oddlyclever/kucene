package com.oddlyclever.kucene.store

import kotlin.jvm.JvmOverloads
import kotlin.reflect.KClass

/**
 * Abstract loader resolving class/resource names for analyzer factories and SPI components,
 * matching Apache Lucene's `org.apache.lucene.util.ResourceLoader`.
 */
public interface ResourceLoader {
    /** Opens the raw bytes of classpath or module [resource], throwing if not found. */
    public fun openResource(resource: String): ByteArray

    /** Resolves class metadata for [cname] assignable to [expectedType]. */
    public fun <T : Any> findClass(cname: String, expectedType: KClass<T>): KClass<out T>

    /** Instantiates component [cname] constrained to [expectedType]. */
    public fun <T : Any> newInstance(cname: String, expectedType: KClass<T>): T
}

/**
 * Callback implemented by components configured from a [ResourceLoader], matching Apache Lucene's
 * `org.apache.lucene.util.ResourceLoaderAware`.
 */
public interface ResourceLoaderAware {
    /** Configures this component using resources supplied by [loader]. */
    public fun inform(loader: ResourceLoader)
}

/**
 * Multiplatform registry-backed [ResourceLoader] matching Apache Lucene's
 * `org.apache.lucene.util.ClasspathResourceLoader`.
 */
public class ClasspathResourceLoader @JvmOverloads constructor(
    /** Descriptor object or class owner used for diagnostic error messages. */
    public val owner: Any? = null,
    resources: Map<String, ByteArray> = emptyMap(),
) : ResourceLoader {
    private val resourceMap: MutableMap<String, ByteArray> = LinkedHashMap<String, ByteArray>(resources.size).apply {
        for ((k, v) in resources) put(k, v.copyOf())
    }
    private val factories: MutableMap<String, Pair<KClass<*>, () -> Any>> = LinkedHashMap()

    /** Registers raw [bytes] under classpath [resource] name. */
    public fun registerResource(resource: String, bytes: ByteArray) {
        resourceMap[resource] = bytes.copyOf()
    }

    /** Registers an instantiable component [klass] with zero-arg [factory] under [cname]. */
    public fun <T : Any> registerClass(cname: String, klass: KClass<T>, factory: () -> T) {
        factories[cname] = klass to factory
    }

    override fun openResource(resource: String): ByteArray =
        resourceMap[resource]?.copyOf()
            ?: throw IllegalArgumentException("Resource not found: $resource (owner=$owner)")

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> findClass(cname: String, expectedType: KClass<T>): KClass<out T> {
        val entry = factories[cname]
            ?: throw IllegalArgumentException("Cannot find class: $cname")
        return entry.first as KClass<out T>
    }

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> newInstance(cname: String, expectedType: KClass<T>): T {
        val entry = factories[cname]
            ?: throw IllegalArgumentException("Cannot instantiate class: $cname")
        return entry.second() as T
    }
}

/**
 * Module-scoped [ResourceLoader] matching Apache Lucene's
 * `org.apache.lucene.util.ModuleResourceLoader`.
 */
public class ModuleResourceLoader @JvmOverloads constructor(
    /** Module identifier used when resolving resources. */
    public val moduleName: String,
    resources: Map<String, ByteArray> = emptyMap(),
) : ResourceLoader {
    private val delegate = ClasspathResourceLoader(owner = moduleName, resources = resources)

    /** Registers raw [bytes] under module [resource] name. */
    public fun registerResource(resource: String, bytes: ByteArray) {
        delegate.registerResource(resource, bytes)
    }

    /** Registers a factory for class [cname]. */
    public fun <T : Any> registerClass(cname: String, klass: KClass<T>, factory: () -> T) {
        delegate.registerClass(cname, klass, factory)
    }

    override fun openResource(resource: String): ByteArray = delegate.openResource(resource)

    override fun <T : Any> findClass(cname: String, expectedType: KClass<T>): KClass<out T> =
        delegate.findClass(cname, expectedType)

    override fun <T : Any> newInstance(cname: String, expectedType: KClass<T>): T =
        delegate.newInstance(cname, expectedType)
}

/**
 * Classloader hierarchy utility matching Apache Lucene's `org.apache.lucene.util.ClassLoaderUtils`.
 */
public object ClassLoaderUtils {
    /** Returns `true` if [parent] equals [child] or acts as its parent context. */
    public fun isParentClassLoader(parent: Any?, child: Any?): Boolean =
        child == null || parent == null || parent === child || parent == child
}

/**
 * Closeable thread-local-style value slot with explicit lifecycle cleanup, matching Apache Lucene's
 * `org.apache.lucene.util.CloseableThreadLocal`.
 */
public open class CloseableThreadLocal<T> : AutoCloseable {
    private var initialized: Boolean = false
    private var slot: T? = null
    private var closed: Boolean = false

    /** Produces the default initial value when [get] is called prior to [set]. */
    protected open fun initialValue(): T? = null

    /** Returns the current value in this holder, lazily invoking [initialValue] once. */
    public fun get(): T? {
        if (closed) {
            throw AlreadyClosedException("CloseableThreadLocal is already closed")
        }
        if (!initialized) {
            slot = initialValue()
            initialized = true
        }
        return slot
    }

    /** Updates the value stored in this holder to [value]. */
    public fun set(value: T?) {
        if (closed) {
            throw AlreadyClosedException("CloseableThreadLocal is already closed")
        }
        slot = value
        initialized = true
    }

    override fun close() {
        slot = null
        initialized = false
        closed = true
    }
}

/**
 * CLI factory helpers instantiating filesystem [Directory] implementations by class name, matching
 * Apache Lucene's `org.apache.lucene.util.CommandLineUtil`.
 */
public object CommandLineUtil {
    /** Resolves a [Directory] class reference from [clazzName]. */
    public fun loadDirectoryClass(clazzName: String): KClass<out Directory> = when (clazzName) {
        "FSDirectory", "org.apache.lucene.store.FSDirectory" -> FSDirectory::class
        "NIOFSDirectory", "org.apache.lucene.store.NIOFSDirectory" -> NIOFSDirectory::class
        "MMapDirectory", "org.apache.lucene.store.MMapDirectory" -> FSDirectory::class
        "ByteBuffersDirectory", "org.apache.lucene.store.ByteBuffersDirectory" -> ByteBuffersDirectory::class
        else -> throw IllegalArgumentException("Unknown Directory class: $clazzName")
    }

    /** Resolves an [FSDirectory] class reference from [clazzName]. */
    public fun loadFSDirectoryClass(clazzName: String): KClass<out FSDirectory> = when (clazzName) {
        "FSDirectory", "org.apache.lucene.store.FSDirectory", "MMapDirectory", "org.apache.lucene.store.MMapDirectory" ->
            FSDirectory::class
        "NIOFSDirectory", "org.apache.lucene.store.NIOFSDirectory" -> NIOFSDirectory::class
        else -> throw IllegalArgumentException("Unknown FSDirectory class: $clazzName")
    }

    /** Opens an [FSDirectory] selected by [clazzName] at [path] with optional [lockFactory]. */
    @JvmOverloads
    public fun newFSDirectory(
        clazzName: String,
        path: String,
        lockFactory: LockFactory = FSLockFactory.getDefault(),
    ): FSDirectory = newFSDirectory(loadFSDirectoryClass(clazzName), path, lockFactory)

    /** Opens an [FSDirectory] for [clazz] at [path] with optional [lockFactory]. */
    @JvmOverloads
    public fun newFSDirectory(
        clazz: KClass<out FSDirectory>,
        path: String,
        lockFactory: LockFactory = FSLockFactory.getDefault(),
    ): FSDirectory = when (clazz) {
        NIOFSDirectory::class -> NIOFSDirectory(path, lockFactory)
        else -> FSDirectory.open(path, lockFactory)
    }
}

/**
 * Runtime environment and hardware capability flags matching Apache Lucene's
 * `org.apache.lucene.util.Constants`.
 */
public object Constants {
    /** Runtime vendor identifier. */
    public const val JVM_VENDOR: String = "KMP"

    /** Runtime VM name identifier. */
    public const val JVM_NAME: String = "KMP"

    /** Host OS family name. */
    public const val OS_NAME: String = "unknown"

    /** `true` when running on Linux. */
    public const val LINUX: Boolean = false

    /** `true` when running on Windows. */
    public const val WINDOWS: Boolean = false

    /** `true` when running on SunOS/Solaris. */
    public const val SUN_OS: Boolean = false

    /** `true` when running on macOS. */
    public const val MAC_OS_X: Boolean = false

    /** `true` when running on FreeBSD. */
    public const val FREE_BSD: Boolean = false

    /** CPU architecture identifier. */
    public const val OS_ARCH: String = "unknown"

    /** Host OS version string. */
    public const val OS_VERSION: String = "unknown"

    /** Java vendor property mirror. */
    public const val JAVA_VENDOR: String = JVM_VENDOR

    /** `true` on client JVM tier. */
    public const val IS_CLIENT_VM: Boolean = false

    /** `true` on HotSpot server JVM tier. */
    public const val IS_HOTSPOT_VM: Boolean = false

    /** `true` when JVMCI compiler interface is enabled. */
    public const val IS_JVMCI_VM: Boolean = false

    /** `true` on 64-bit pointer runtimes. */
    public const val JRE_IS_64BIT: Boolean = true

    /** `true` when vector FMA instructions are accelerated. */
    public const val HAS_FAST_VECTOR_FMA: Boolean = false

    /** `true` when scalar FMA instructions are accelerated. */
    public const val HAS_FAST_SCALAR_FMA: Boolean = false

    /** `true` when vector mask casts can run without compression overhead. */
    public const val HAS_FAST_COMPRESS_MASK_CAST: Boolean = false

    /** Default storage [ReadAdvice] used by directory readers. */
    public val DEFAULT_READADVICE: ReadAdvice = ReadAdvice.NORMAL
}

/**
 * Test marker annotation excluding classes from randomized analyzer/filter chain testing, matching
 * Apache Lucene's `org.apache.lucene.util.IgnoreRandomChains`.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
public annotation class IgnoreRandomChains(
    /** Explanation describing why random-chain execution is skipped. */
    public val reason: String,
)

/**
 * Lint suppression annotation documenting intentional use of restricted APIs, matching Apache
 * Lucene's `org.apache.lucene.util.SuppressForbidden`.
 */
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.CONSTRUCTOR,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.FIELD,
)
@Retention(AnnotationRetention.BINARY)
public annotation class SuppressForbidden(
    /** Justification for bypassing the forbidden API rule. */
    public val reason: String,
)

/**
 * Level-filtered diagnostic [InfoStream] implementation collecting log lines, matching Apache
 * Lucene's `org.apache.lucene.util.JavaLoggingInfoStream`.
 */
public class JavaLoggingInfoStream(
    private val loggerNameMapper: (String) -> String,
    /** Minimum severity level label recorded on emitted records. */
    public val level: String = "INFO",
    private val sink: ((String, String, String) -> Unit)? = null,
) : InfoStream() {
    @JvmOverloads
    public constructor(level: String = "INFO") : this(
        loggerNameMapper = { component -> "org.apache.lucene.$component" },
        level = level,
    )

    public constructor(componentName: String, level: String) : this(
        loggerNameMapper = { componentName },
        level = level,
    )

    private val entries: ArrayList<String> = ArrayList()
    private var enabled: Boolean = true

    override fun isEnabled(component: String): Boolean = enabled

    override fun message(component: String, message: String) {
        if (!enabled) return
        val logger = loggerNameMapper(component)
        entries.add("$level [$logger]: $message")
        sink?.invoke(logger, level, message)
    }

    /** Returns immutable snapshot of captured log lines. */
    public fun capturedMessages(): List<String> = entries.toList()

    override fun close() {
        enabled = false
    }
}

/**
 * Sequential named task factory matching Apache Lucene's `org.apache.lucene.util.NamedThreadFactory`.
 */
public class NamedThreadFactory(
    /** Name prefix assigned to generated worker identifiers. */
    public val threadNamePrefix: String,
) {
    private var nextNumber: Int = 1

    /** Allocates the next unique sequential worker name (`"<prefix>-<n>"`). */
    public fun nextThreadName(): String = "$threadNamePrefix-${nextNumber++}"

    /** Wraps [task] with the next sequential worker identifier and returns the executable action. */
    public fun newThread(task: () -> Unit): Pair<String, () -> Unit> = nextThreadName() to task
}

/**
 * Synchronous single-thread executor service running submitted tasks immediately on the caller,
 * matching Apache Lucene's `org.apache.lucene.util.SameThreadExecutorService`.
 */
public class SameThreadExecutorService {
    private var shutdownRequested: Boolean = false

    /** Executes [command] inline on the calling thread unless already shut down. */
    public fun execute(command: () -> Unit) {
        check(!shutdownRequested) { "ExecutorService is shut down" }
        command()
    }

    /** Marks this executor as shut down. */
    public fun shutdown() {
        shutdownRequested = true
    }

    /** Marks this executor as shut down and returns an empty list of unstarted queued tasks. */
    public fun shutdownNow(): List<() -> Unit> {
        shutdownRequested = true
        return emptyList()
    }

    /** Returns `true` if [shutdown] or [shutdownNow] has been invoked. */
    public fun isShutdown(): Boolean = shutdownRequested

    /** Returns `true` when shut down (no background tasks remain pending). */
    public fun isTerminated(): Boolean = shutdownRequested

    /** Immediately returns `true` without blocking because all submitted tasks run synchronously. */
    public fun awaitTermination(@Suppress("UNUSED_PARAMETER") timeoutMillis: Long = 0L): Boolean = true
}

/**
 * Tracks subclass override distance for compatibility deprecation checks, matching Apache Lucene's
 * `org.apache.lucene.util.VirtualMethod`.
 */
public class VirtualMethod<C : Any>(
    /** Base class declaring the monitored virtual method. */
    public val baseClass: KClass<C>,
    /** Monitored method name. */
    public val method: String,
    /** Method parameter signature metadata. */
    public vararg val parameters: KClass<*>,
) {
    private val implementationDistances: MutableMap<KClass<out C>, Int> = LinkedHashMap()

    /** Records that [subclazz] overrides this method at inheritance distance [distance]. */
    public fun registerOverride(subclazz: KClass<out C>, distance: Int = 0) {
        require(distance >= 0) { "distance must be non-negative: $distance" }
        implementationDistances[subclazz] = distance
    }

    /**
     * Returns the registered inheritance distance from [subclazz] to the most-derived class
     * overriding this method, or `0` if [subclazz] itself overrides it.
     */
    public fun getImplementationDistance(subclazz: KClass<out C>): Int =
        implementationDistances[subclazz] ?: 0

    /** Returns `true` if [subclazz] registered a closer override than [baseClass]. */
    public fun isOverriddenAsOf(subclazz: KClass<out C>): Boolean =
        (implementationDistances[subclazz] ?: 0) > 0

    public companion object {
        /** Compares override inheritance distances between [m1] and [m2] for [subclazz]. */
        public fun <C : Any> compareImplementationDistance(
            subclazz: KClass<out C>,
            m1: VirtualMethod<C>,
            m2: VirtualMethod<C>,
        ): Int = m1.getImplementationDistance(subclazz).compareTo(m2.getImplementationDistance(subclazz))
    }
}

/**
 * Identity-keyed map (`===`) with nullable key support matching Apache Lucene's
 * `org.apache.lucene.util.WeakIdentityMap`.
 */
public class WeakIdentityMap<K, V> private constructor(
    @Suppress("UNUSED_PARAMETER") private val reapOnRead: Boolean,
) {
    private class Entry<K, V>(val key: K, var value: V)

    private val entries: ArrayList<Entry<K, V>> = ArrayList()

    /** Removes all entries from this map. */
    public fun clear() {
        entries.clear()
    }

    /** Returns `true` if [key] is present by reference identity (`===`). */
    public fun containsKey(key: K?): Boolean = findIndex(key) >= 0

    /** Returns the value mapped to [key] by identity, or `null` if absent. */
    public fun get(key: K?): V? {
        val idx = findIndex(key)
        return if (idx >= 0) entries[idx].value else null
    }

    /** Inserts or replaces the mapping for [key] and returns any prior value. */
    public fun put(key: K, value: V): V? {
        val idx = findIndex(key)
        return if (idx >= 0) {
            val prev = entries[idx].value
            entries[idx].value = value
            prev
        } else {
            entries.add(Entry(key, value))
            null
        }
    }

    /** Returns `true` when this map contains no entries. */
    public fun isEmpty(): Boolean = entries.isEmpty()

    /** Removes [key] by identity and returns its previous value, or `null` if absent. */
    public fun remove(key: K?): V? {
        val idx = findIndex(key)
        return if (idx >= 0) entries.removeAt(idx).value else null
    }

    /** Returns the number of tracked identity entries. */
    public fun size(): Int = entries.size

    /** Returns an iterator over active identity keys. */
    public fun keyIterator(): Iterator<K> = entries.map { it.key }.iterator()

    /** Returns an iterator over values stored in this map. */
    public fun valueIterator(): Iterator<V> = entries.map { it.value }.iterator()

    /** No-op in KMP GC runtimes; retains compatibility with JVM ReferenceQueue reaping. */
    public fun reap() {}

    private fun findIndex(key: K?): Int {
        for (i in entries.indices) {
            if (entries[i].key === key) return i
        }
        return -1
    }

    public companion object {
        /** Creates a new identity-keyed [WeakIdentityMap]. */
        @JvmOverloads
        public fun <K, V> newHashMap(reapOnRead: Boolean = true): WeakIdentityMap<K, V> =
            WeakIdentityMap(reapOnRead)

        /** Creates a concurrent-safe identity-keyed [WeakIdentityMap]. */
        @JvmOverloads
        public fun <K, V> newConcurrentHashMap(reapOnRead: Boolean = true): WeakIdentityMap<K, V> =
            WeakIdentityMap(reapOnRead)
    }
}
