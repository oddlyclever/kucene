package com.oddlyclever.kucene.store

/**
 * IEEE-754 32-bit float to compact 8-bit/int4 floating representations, matching Apache Lucene's
 * `org.apache.lucene.util.SmallFloat`.
 */
public object SmallFloat {
    /** Converts positive [f] to an 8-bit float with [numMantissaBits] and exponent offset [zeroExp]. */
    public fun floatToByte(f: Float, numMantissaBits: Int, zeroExp: Int): Byte {
        val fzero = (63 - zeroExp) shl numMantissaBits
        val bits = f.toRawBits()
        val smallfloat = bits shr (24 - numMantissaBits)
        return when {
            smallfloat <= fzero -> if (bits <= 0) 0.toByte() else 1.toByte()
            smallfloat >= fzero + 0x100 -> (-1).toByte()
            else -> (smallfloat - fzero).toByte()
        }
    }

    /** Decodes an 8-bit float encoded by [floatToByte] back to 32-bit `Float`. */
    public fun byteToFloat(b: Byte, numMantissaBits: Int, zeroExp: Int): Float {
        if (b == 0.toByte()) return 0.0f
        var bits = (b.toInt() and 0xFF) shl (24 - numMantissaBits)
        bits += (63 - zeroExp) shl 24
        return Float.fromBits(bits)
    }

    /** Specialized `floatToByte(f, numMantissaBits = 3, zeroExp = 15)`. */
    public fun floatToByte315(f: Float): Byte {
        val bits = f.toRawBits()
        val smallfloat = bits shr (24 - 3)
        if (smallfloat <= ((63 - 15) shl 3)) {
            return if (bits <= 0) 0.toByte() else 1.toByte()
        }
        if (smallfloat >= ((63 - 15) shl 3) + 0x100) {
            return (-1).toByte()
        }
        return (smallfloat - ((63 - 15) shl 3)).toByte()
    }

    /** Specialized `byteToFloat(b, numMantissaBits = 3, zeroExp = 15)`. */
    public fun byte315ToFloat(b: Byte): Float {
        if (b == 0.toByte()) return 0.0f
        var bits = (b.toInt() and 0xFF) shl (24 - 3)
        bits += (63 - 15) shl 24
        return Float.fromBits(bits)
    }

    /** Encodes non-negative long [i] into a monotonically ordered integer keeping 4 significant bits. */
    public fun longToInt4(i: Long): Int {
        require(i >= 0L) { "Only supports positive values, got $i" }
        val numBits = 64 - i.countLeadingZeroBits()
        return if (numBits < 4) {
            i.toInt()
        } else {
            val shift = numBits - 4
            var encoded = (i ushr shift).toInt()
            encoded = encoded and 0x07
            encoded = encoded or ((shift + 1) shl 3)
            encoded
        }
    }

    /** Decodes an integer produced by [longToInt4] back to a `Long`. */
    public fun int4ToLong(i: Int): Long {
        val bits = (i and 0x07).toLong()
        val shift = (i ushr 3) - 1
        return if (shift == -1) bits else (bits or 0x08L) shl shift
    }

    private val MAX_INT4: Int = longToInt4(Int.MAX_VALUE.toLong())
    private val NUM_FREE_VALUES: Int = 255 - MAX_INT4

    /** Lossily encodes non-negative integer [i] into a single byte preserving order. */
    public fun intToByte4(i: Int): Byte {
        require(i >= 0) { "Only supports positive values, got $i" }
        return if (i < NUM_FREE_VALUES) {
            i.toByte()
        } else {
            (NUM_FREE_VALUES + longToInt4((i - NUM_FREE_VALUES).toLong())).toByte()
        }
    }

    /** Decodes a byte produced by [intToByte4] back to a non-negative `Int`. */
    public fun byte4ToInt(b: Byte): Int {
        val i = b.toInt() and 0xFF
        return if (i < NUM_FREE_VALUES) {
            i
        } else {
            val decoded = NUM_FREE_VALUES.toLong() + int4ToLong(i - NUM_FREE_VALUES)
            check(decoded <= Int.MAX_VALUE.toLong()) { "Decoded int4 overflow: $decoded" }
            decoded.toInt()
        }
    }
}

/**
 * Resource lifecycle, cleanup, and directory file-deletion utilities matching Apache Lucene's
 * `org.apache.lucene.util.IOUtils`.
 *
 * Lucene's JVM `java.nio.file.Path` / `java.io.Reader` / `Charset` helpers (`fsync`, `rm`,
 * `getDecodingReader`) are intentionally omitted in pure-Kotlin `commonMain`; use [Directory.sync]
 * and [Directory.deleteFile] for portable storage operations.
 */
public object IOUtils {
    /** Standard UTF-8 charset name (`"UTF-8"`). */
    public const val UTF_8: String = "UTF-8"

    /** Closes every non-null resource in [objects], throwing the first exception if any occur. */
    public fun close(vararg objects: AutoCloseable?) {
        close(objects.asIterable())
    }

    /** Closes every non-null resource in [objects], throwing the first exception if any occur. */
    public fun close(objects: Iterable<AutoCloseable?>) {
        var th: Throwable? = null
        for (obj in objects) {
            if (obj == null) continue
            try {
                obj.close()
            } catch (t: Throwable) {
                th = useOrSuppress(th, t)
            }
        }
        if (th != null) {
            throw th
        }
    }

    /** Closes all non-null resources without throwing exceptions (used during error recovery). */
    public fun closeWhileHandlingException(vararg objects: AutoCloseable?) {
        closeWhileHandlingException(objects.asIterable())
    }

    /** Closes all non-null resources without throwing exceptions (used during error recovery). */
    public fun closeWhileHandlingException(objects: Iterable<AutoCloseable?>) {
        var firstError: Throwable? = null
        for (obj in objects) {
            if (obj == null) continue
            try {
                obj.close()
            } catch (t: Throwable) {
                firstError = useOrSuppress(firstError, t)
            }
        }
        // Explicitly ignored while already handling an upstream exception, matching Lucene IOUtils.
    }

    /**
     * Closes [objects] attaching any close exceptions as suppressed on [priorException] (or
     * throwing if [priorException] is `null`), matching `IOUtils.closeWhileSuppressingExceptions`.
     */
    public fun <T : Throwable> closeWhileSuppressingExceptions(priorException: T?, vararg objects: AutoCloseable?): T? =
        closeWhileSuppressingExceptions(priorException, objects.asIterable())

    /**
     * Closes [objects] attaching any close exceptions as suppressed on [priorException], matching
     * `IOUtils.closeWhileSuppressingExceptions`.
     */
    public fun <T : Throwable> closeWhileSuppressingExceptions(
        priorException: T?,
        objects: Iterable<AutoCloseable?>,
    ): T? {
        var result: Throwable? = priorException
        for (obj in objects) {
            if (obj == null) continue
            try {
                obj.close()
            } catch (t: Throwable) {
                result = useOrSuppress(result, t)
            }
        }
        @Suppress("UNCHECKED_CAST")
        return result as T?
    }

    /**
     * Returns [resource] if non-null or throws [IllegalStateException] naming [name], matching
     * Lucene's `IOUtils.requireResourceNonNull`.
     */
    public fun <T> requireResourceNonNull(resource: T?, name: String): T =
        resource ?: throw IllegalStateException("The resource $name could not be found")

    /** Rethrows [th], matching Lucene's `IOUtils.rethrowAlways`. */
    public fun rethrowAlways(th: Throwable): Nothing {
        throw th
    }

    /** Returns [first] with [second] attached as suppressed, or [second] when [first] is `null`. */
    public fun <T : Throwable> useOrSuppress(first: T?, second: T): T {
        if (first == null) return second
        if (first !== second) {
            first.addSuppressed(second)
        }
        return first
    }

    /** Runs [consumer] over every item in [collection], closing through errors and rethrowing first. */
    public fun <T> applyToAll(collection: Collection<T>, consumer: IOConsumer<T>) {
        var th: Throwable? = null
        for (item in collection) {
            try {
                consumer.accept(item)
            } catch (t: Throwable) {
                th = useOrSuppress(th, t)
            }
        }
        if (th != null) {
            throw th
        }
    }

    /** Deletes [files] from [dir], ignoring any deletion errors. */
    public fun deleteFilesIgnoringExceptions(dir: Directory, vararg files: String) {
        deleteFilesIgnoringExceptions(dir, files.asIterable())
    }

    /** Deletes [files] from [dir], ignoring any deletion errors. */
    public fun deleteFilesIgnoringExceptions(dir: Directory, files: Iterable<String>) {
        for (name in files) {
            try {
                dir.deleteFile(name)
            } catch (_: Throwable) {
            }
        }
    }

    /** Deletes all [files] from [dir], throwing the first encountered exception after trying all. */
    public fun deleteFiles(dir: Directory, files: Collection<String>) {
        var th: Throwable? = null
        for (name in files) {
            try {
                dir.deleteFile(name)
            } catch (t: Throwable) {
                th = useOrSuppress(th, t)
            }
        }
        if (th != null) {
            throw th
        }
    }

    /**
     * Deletes any existing [files] present in [dir], ignoring missing-file errors, matching
     * Lucene's `IOUtils.deleteFilesIfExist`.
     */
    public fun deleteFilesIfExist(dir: Directory, vararg files: String) {
        deleteFilesIfExist(dir, files.asIterable())
    }

    /**
     * Deletes any existing [files] present in [dir], ignoring missing-file errors, matching
     * Lucene's `IOUtils.deleteFilesIfExist`.
     */
    public fun deleteFilesIfExist(dir: Directory, files: Iterable<String>) {
        val present = dir.listAll().toHashSet()
        for (name in files) {
            if (name in present) {
                try {
                    dir.deleteFile(name)
                } catch (_: FileNotFoundStoreException) {
                }
            }
        }
    }
}

/**
 * Diagnostic logging stream interface used by writers and deleters, matching Apache Lucene's
 * `org.apache.lucene.util.InfoStream`.
 */
public abstract class InfoStream : AutoCloseable {
    /** Emits diagnostic [message] for subsystem [component]. */
    public abstract fun message(component: String, message: String)

    /** Returns `true` when logging is enabled for subsystem [component]. */
    public abstract fun isEnabled(component: String): Boolean

    public companion object {
        /** Shared no-op [InfoStream] discarding all messages. */
        public val NO_OUTPUT: InfoStream = object : InfoStream() {
            override fun message(component: String, message: String) = Unit
            override fun isEnabled(component: String): Boolean = false
            override fun close(): Unit = Unit
        }

        private var defaultStream: InfoStream = NO_OUTPUT

        /** Returns the global default [InfoStream]. */
        public fun getDefault(): InfoStream = defaultStream

        /** Sets the global default [InfoStream]. */
        public fun setDefault(infoStream: InfoStream) {
            defaultStream = infoStream
        }
    }
}

/**
 * Text sink [InfoStream] formatting tagged component lines, matching Apache Lucene's
 * `org.apache.lucene.util.PrintStreamInfoStream`.
 */
public open class PrintStreamInfoStream(
    private val sink: (String) -> Unit = ::println,
    /** Numeric stream identifier printed in every log line. */
    protected val messageID: Int = nextMessageId(),
) : InfoStream() {
    override fun message(component: String, message: String) {
        sink("$component $messageID: $message")
    }

    override fun isEnabled(component: String): Boolean = true

    /**
     * Returns `true` when writing directly to system stdout/stderr; always `false` for generic KMP
     * line sinks, matching Lucene's `PrintStreamInfoStream.isSystemStream` contract.
     */
    public open fun isSystemStream(): Boolean = false

    override fun close(): Unit = Unit

    public companion object {
        private var nextId: Int = 0

        private fun nextMessageId(): Int = nextId++
    }
}

/**
 * Pure-Kotlin named service registry and service-name validator, matching Apache Lucene's
 * `org.apache.lucene.util.NamedSPILoader`.
 *
 * Lucene's JVM `ServiceLoader`-based `reload(ClassLoader)` is intentionally omitted in `commonMain`;
 * services are registered explicitly via [register] or constructor initialization.
 */
public class NamedSPILoader<S : NamedSPILoader.NamedSPI>(
    initialServices: Iterable<S> = emptyList(),
) : Iterable<S> {
    /** Interface implemented by SPI providers registered in [NamedSPILoader]. */
    public interface NamedSPI {
        /** Unique ASCII alphanumeric name for this provider. */
        public fun getName(): String
    }

    private val services: LinkedHashMap<String, S> = LinkedHashMap()

    init {
        for (service in initialServices) {
            register(service)
        }
    }

    /** Registers [service] after validating its ASCII alphanumeric name (preserving first wins). */
    public fun register(service: S) {
        val name = service.getName()
        if (!services.containsKey(name)) {
            checkServiceName(name)
            services[name] = service
        }
    }

    /** Looks up a registered service by exact [name], throwing [IllegalArgumentException] if absent. */
    public fun lookup(name: String): S =
        services[name] ?: throw IllegalArgumentException(
            "An SPI service with name '$name' does not exist; available names: ${availableServices()}",
        )

    /** Returns the set of all registered service names. */
    public fun availableServices(): Set<String> = services.keys.toSet()

    override fun iterator(): Iterator<S> = services.values.iterator()

    public companion object {
        /** Validates that [name] meets Lucene's ASCII alphanumeric `< 128` char SPI constraint. */
        public fun checkServiceName(name: String) {
            if (name.length >= 128) {
                throw IllegalArgumentException(
                    "Illegal service name: '$name' is too long (must be < 128 chars).",
                )
            }
            for (c in name) {
                val ok = (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9')
                if (!ok) {
                    throw IllegalArgumentException(
                        "Illegal service name: '$name' must be simple ascii alphanumeric.",
                    )
                }
            }
        }
    }
}

/**
 * Reference-counting index file deleter deleting unreferenced segment files from a [Directory],
 * matching Apache Lucene's `org.apache.lucene.util.FileDeleter`.
 */
public class FileDeleter(
    private val directory: Directory,
    private val messenger: ((MsgType, String) -> Unit)? = null,
) {
    /** Diagnostic event categories emitted by [FileDeleter]. */
    public enum class MsgType {
        REF,
        FILE,
    }

    private val refCounts: HashMap<String, Int> = HashMap()

    /** Increments reference count for every file in [fileNames]. */
    public fun incRef(fileNames: Collection<String>) {
        for (file in fileNames) {
            incRef(file)
        }
    }

    /** Increments reference count for [fileName]. */
    public fun incRef(fileName: String) {
        val prev = refCounts[fileName] ?: 0
        messenger?.invoke(MsgType.REF, "IncRef \"$fileName\": pre-incr count is $prev")
        refCounts[fileName] = prev + 1
    }

    /**
     * Decrements reference counts for all [fileNames] and deletes any reaching `0`, throwing the
     * first encountered exception after attempting all files.
     */
    public fun decRef(fileNames: Collection<String>) {
        val toDelete = HashSet<String>()
        var firstThrowable: Throwable? = null
        for (fileName in fileNames) {
            try {
                if (decRef(fileName)) {
                    toDelete.add(fileName)
                }
            } catch (t: Throwable) {
                firstThrowable = IOUtils.useOrSuppress(firstThrowable, t)
            }
        }
        try {
            delete(toDelete)
        } catch (t: Throwable) {
            firstThrowable = IOUtils.useOrSuppress(firstThrowable, t)
        }
        if (firstThrowable != null) {
            throw firstThrowable
        }
    }

    private fun decRef(fileName: String): Boolean {
        val prev = refCounts[fileName] ?: 0
        messenger?.invoke(MsgType.REF, "DecRef \"$fileName\": pre-decr count is $prev")
        check(prev > 0) { "too many decRef calls: refCount is $prev for file \"$fileName\"" }
        val next = prev - 1
        if (next == 0) {
            refCounts.remove(fileName)
            return true
        }
        refCounts[fileName] = next
        return false
    }

    /** Initializes [fileName] with reference count `0` if not yet recorded. */
    public fun initRefCount(fileName: String) {
        if (!refCounts.containsKey(fileName)) {
            refCounts[fileName] = 0
        }
    }

    /** Returns recorded reference count for [fileName], or `0` if unrecorded. */
    public fun getRefCount(fileName: String): Int = refCounts[fileName] ?: 0

    /** Returns all tracked file names (including refCount `0`). */
    public fun getAllFiles(): Set<String> = refCounts.keys.toSet()

    /** Returns `true` iff [fileName] is tracked with reference count `> 0`. */
    public fun exists(fileName: String): Boolean = (refCounts[fileName] ?: 0) > 0

    /** Returns all tracked file names whose reference count is currently `0`. */
    public fun getUnrefedFiles(): Set<String> {
        val unrefed = HashSet<String>()
        for ((fileName, count) in refCounts) {
            if (count == 0) {
                messenger?.invoke(MsgType.FILE, "removing unreferenced file \"$fileName\"")
                unrefed.add(fileName)
            }
        }
        return unrefed
    }

    /** Deletes every file in [files] that currently has zero references. */
    public fun deleteFilesIfNoRef(files: Collection<String>) {
        val toDelete = HashSet<String>()
        for (fileName in files) {
            if (!exists(fileName)) {
                messenger?.invoke(MsgType.FILE, "will delete new file \"$fileName\"")
                toDelete.add(fileName)
            }
        }
        delete(toDelete)
    }

    /** Removes reference tracking for [fileName] and deletes it immediately. */
    public fun forceDelete(fileName: String) {
        refCounts.remove(fileName)
        deleteSingle(fileName)
    }

    /** Deletes [fileName] immediately when unreferenced. */
    public fun deleteFileIfNoRef(fileName: String) {
        if (!exists(fileName)) {
            messenger?.invoke(MsgType.FILE, "will delete new file \"$fileName\"")
            deleteSingle(fileName)
        }
    }

    private fun delete(toDelete: Collection<String>) {
        messenger?.invoke(MsgType.FILE, "now delete ${toDelete.size} files: $toDelete")
        for (fileName in toDelete) {
            if (fileName.startsWith("segments")) {
                deleteSingle(fileName)
            }
        }
        for (fileName in toDelete) {
            if (!fileName.startsWith("segments")) {
                deleteSingle(fileName)
            }
        }
    }

    private fun deleteSingle(fileName: String) {
        try {
            directory.deleteFile(fileName)
        } catch (_: FileNotFoundStoreException) {
            // Mirror Lucene FileDeleter ignoring absent file during deletion sweep
        }
    }
}

/**
 * Unchecked wrapper thrown when a blocking operation is interrupted, matching Apache Lucene's
 * `org.apache.lucene.util.ThreadInterruptedException`.
 */
public class ThreadInterruptedException(
    cause: Throwable? = null,
) : RuntimeException(cause)
