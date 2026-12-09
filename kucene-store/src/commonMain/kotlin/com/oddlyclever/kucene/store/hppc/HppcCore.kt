package com.oddlyclever.kucene.store.hppc

/**
 * Bit-mixing utilities for distributing integer, floating-point, and object hash codes over 32-bit
 * and 64-bit domains, matching Apache Lucene's `org.apache.lucene.internal.hppc.BitMixer`.
 */
public object BitMixer {
    private const val PHI_C32: Int = 0x9e3779b9.toInt()
    private val PHI_C64: Long = 0x9e3779b97f4a7c15uL.toLong()

    /** Mixes a signed byte key. */
    public fun mix(key: Byte): Int = key.toInt() * PHI_C32

    /** Mixes a signed short key using golden-ratio mixing. */
    public fun mix(key: Short): Int = mixPhi(key)

    /** Mixes a 16-bit character key using golden-ratio mixing. */
    public fun mix(key: Char): Int = mixPhi(key)

    /** Mixes a 32-bit integer key via MurmurHash3 finalization. */
    public fun mix(key: Int): Int = mix32(key)

    /** Mixes a single-precision float key via its IEEE-754 bit pattern. */
    public fun mix(key: Float): Int = mix32(key.toBits())

    /** Mixes a double-precision float key via 64-bit mixing of its IEEE-754 bit pattern. */
    public fun mix(key: Double): Int = mix64(key.toBits()).toInt()

    /** Mixes a 64-bit integer key down to 32 bits. */
    public fun mix(key: Long): Int = mix64(key).toInt()

    /** Mixes an object key's `hashCode()` (or `0` when `null`). */
    public fun mix(key: Any?): Int = if (key == null) 0 else mix32(key.hashCode())

    /** MurmurHash3 32-bit finalizer. */
    public fun mix32(k: Int): Int {
        var x = (k xor (k ushr 16)) * 0x85ebca6b.toInt()
        x = (x xor (x ushr 13)) * 0xc2b2ae35.toInt()
        return x xor (x ushr 16)
    }

    /** David Stafford variant 9 64-bit bit-mixer. */
    public fun mix64(z: Long): Long {
        var x = (z xor (z ushr 32)) * 0x4cd6944c5cc20b6dL
        x = (x xor (x ushr 29)) * 0xfc12c5b19d3259e9uL.toLong()
        return x xor (x ushr 32)
    }

    /** Golden-ratio mixer for `Byte`. */
    public fun mixPhi(k: Byte): Int {
        val h = k.toInt() * PHI_C32
        return h xor (h ushr 16)
    }

    /** Golden-ratio mixer for `Char`. */
    public fun mixPhi(k: Char): Int {
        val h = k.code * PHI_C32
        return h xor (h ushr 16)
    }

    /** Golden-ratio mixer for `Short`. */
    public fun mixPhi(k: Short): Int {
        val h = k.toInt() * PHI_C32
        return h xor (h ushr 16)
    }

    /** Golden-ratio mixer for `Int`. */
    public fun mixPhi(k: Int): Int {
        val h = k * PHI_C32
        return h xor (h ushr 16)
    }

    /** Golden-ratio mixer for `Float`. */
    public fun mixPhi(k: Float): Int {
        val h = k.toBits() * PHI_C32
        return h xor (h ushr 16)
    }

    /** Golden-ratio mixer for `Double`. */
    public fun mixPhi(k: Double): Int {
        val h = k.toBits() * PHI_C64
        return (h xor (h ushr 32)).toInt()
    }

    /** Golden-ratio mixer for `Long`. */
    public fun mixPhi(k: Long): Int {
        val h = k * PHI_C64
        return (h xor (h ushr 32)).toInt()
    }

    /** Golden-ratio mixer for any nullable reference. */
    public fun mixPhi(k: Any?): Int {
        val h = if (k == null) 0 else k.hashCode() * PHI_C32
        return h xor (h ushr 16)
    }
}

/**
 * Exception thrown when HPPC container backing buffer sizing exceeds allocation limits, matching
 * Apache Lucene's `org.apache.lucene.internal.hppc.BufferAllocationException`.
 */
public open class BufferAllocationException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * Reusable cursor-iterator base avoiding boilerplate state checks, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.AbstractIterator`.
 */
public abstract class AbstractIterator<E> : Iterator<E> {
    private enum class State {
        NOT_CACHED,
        CACHED,
        AT_END,
    }

    private var state: State = State.NOT_CACHED
    private var nextElement: Any? = null

    override fun hasNext(): Boolean {
        if (state == State.NOT_CACHED) {
            state = State.CACHED
            nextElement = fetch()
        }
        return state == State.CACHED
    }

    @Suppress("UNCHECKED_CAST")
    override fun next(): E {
        if (!hasNext()) {
            throw NoSuchElementException()
        }
        state = State.NOT_CACHED
        return nextElement as E
    }

    /** Computes the next element or calls [done] when exhausted. */
    protected abstract fun fetch(): E

    /** Marks iteration complete and returns a typed sentinel ignored by [next]. */
    @Suppress("UNCHECKED_CAST")
    protected fun done(): E {
        state = State.AT_END
        return null as E
    }
}

/** Reusable element cursor over `Int` HPPC collections (`IntCursor`). */
public class IntCursor {
    /** Position/slot index within the backing container. */
    public var index: Int = 0

    /** Current `Int` element value. */
    public var value: Int = 0

    override fun toString(): String = "[cursor, index: $index, value: $value]"
}

/** Reusable element cursor over `Long` HPPC collections (`LongCursor`). */
public class LongCursor {
    /** Position/slot index within the backing container. */
    public var index: Int = 0

    /** Current `Long` element value. */
    public var value: Long = 0L

    override fun toString(): String = "[cursor, index: $index, value: $value]"
}

/** Reusable element cursor over `Float` HPPC collections (`FloatCursor`). */
public class FloatCursor {
    /** Position/slot index within the backing container. */
    public var index: Int = 0

    /** Current `Float` element value. */
    public var value: Float = 0f

    override fun toString(): String = "[cursor, index: $index, value: $value]"
}

/** Reusable element cursor over `Double` HPPC collections (`DoubleCursor`). */
public class DoubleCursor {
    /** Position/slot index within the backing container. */
    public var index: Int = 0

    /** Current `Double` element value. */
    public var value: Double = 0.0

    override fun toString(): String = "[cursor, index: $index, value: $value]"
}

/** Reusable element cursor over `Char` HPPC collections (`CharCursor`). */
public class CharCursor {
    /** Position/slot index within the backing container. */
    public var index: Int = 0

    /** Current `Char` element value. */
    public var value: Char = '\u0000'

    override fun toString(): String = "[cursor, index: $index, value: $value]"
}

/** Reusable element cursor over object-valued HPPC collections (`ObjectCursor`). */
public class ObjectCursor<VType> {
    /** Position/slot index within the backing container. */
    public var index: Int = 0

    /** Current element reference value. */
    public var value: VType? = null

    override fun toString(): String = "[cursor, index: $index, value: $value]"
}

internal object HppcHashContainers {
    internal const val DEFAULT_EXPECTED_ELEMENTS: Int = 4
    internal const val DEFAULT_LOAD_FACTOR: Double = 0.75
    internal const val MIN_HASH_ARRAY_LENGTH: Int = 4
    internal const val MAX_HASH_ARRAY_LENGTH: Int = Int.MIN_VALUE ushr 1

    internal fun checkLoadFactor(loadFactor: Double, min: Double = 0.01, max: Double = 0.99): Double {
        if (loadFactor < min || loadFactor > max || loadFactor.isNaN()) {
            throw BufferAllocationException("Load factor out of range [$min, $max]: $loadFactor")
        }
        return loadFactor
    }

    internal fun nextHighestPowerOfTwo(v: Int): Int {
        var n = v - 1
        n = n or (n ushr 1)
        n = n or (n ushr 2)
        n = n or (n ushr 4)
        n = n or (n ushr 8)
        n = n or (n ushr 16)
        return n + 1
    }

    internal fun minBufferSize(elements: Int, loadFactor: Double): Int {
        if (elements < 0) {
            throw IllegalArgumentException("Number of elements must be >= 0: $elements")
        }
        var length = kotlin.math.ceil(elements.toDouble() / loadFactor).toLong()
        if (length == elements.toLong()) {
            length++
        }
        length = maxOf(MIN_HASH_ARRAY_LENGTH.toLong(), nextHighestPowerOfTwo(length.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).toLong())
        if (length > MAX_HASH_ARRAY_LENGTH.toLong()) {
            throw BufferAllocationException("Maximum array size exceeded for $elements elements")
        }
        return length.toInt()
    }

    internal fun nextBufferSize(arraySize: Int, elements: Int, loadFactor: Double): Int {
        if (arraySize == MAX_HASH_ARRAY_LENGTH) {
            throw BufferAllocationException("Maximum array size exceeded for $elements elements")
        }
        return arraySize shl 1
    }

    internal fun expandAtCount(arraySize: Int, loadFactor: Double): Int {
        return minOf(arraySize - 1, kotlin.math.ceil(arraySize * loadFactor).toInt())
    }
}
