package com.oddlyclever.kucene.store

/**
 * Group-varint encoding and decoding utilities (`4`-integer blocks prefixed by a 2-bit-per-value
 * length byte, followed by trailing `VInt`s), matching Apache Lucene 10.6's
 * `org.apache.lucene.util.GroupVIntUtil`.
 */
public object GroupVIntUtil {
    /** Maximum serialized byte length of a single group of 4 integers (`1` flag byte + `16` payload bytes). */
    public const val MAX_LENGTH_PER_GROUP: Int = 1 + 4 * 4

    /**
     * Random-access integer supplier used by block/packed decoders, matching Lucene's
     * `GroupVIntUtil.IntReader`.
     */
    public fun interface IntReader {
        /** Returns the integer value at [offset]. */
        public fun read(offset: Int): Int
    }

    /** Reads [limit] unsigned 32-bit integers from [input] into [dst] using group-varint framing. */
    public fun readGroupVInts(input: DataInput, dst: IntArray, limit: Int) {
        var i = 0
        while (i <= limit - 4) {
            readGroupVInt(input, dst, i)
            i += 4
        }
        while (i < limit) {
            dst[i] = input.readVInt()
            i++
        }
    }

    /** Reads a single 4-integer group from [input] into `dst[offset until offset + 4]`. */
    public fun readGroupVInt(input: DataInput, dst: IntArray, offset: Int) {
        val flag = input.readByte().toInt() and 0xFF
        val n1Minus1 = flag ushr 6
        val n2Minus1 = (flag ushr 4) and 0x03
        val n3Minus1 = (flag ushr 2) and 0x03
        val n4Minus1 = flag and 0x03

        dst[offset] = readIntInGroup(input, n1Minus1)
        dst[offset + 1] = readIntInGroup(input, n2Minus1)
        dst[offset + 2] = readIntInGroup(input, n3Minus1)
        dst[offset + 3] = readIntInGroup(input, n4Minus1)
    }

    /** Writes [limit] integers from [values] into [output] using [scratch] (`size >= MAX_LENGTH_PER_GROUP`). */
    public fun writeGroupVInts(output: DataOutput, scratch: ByteArray, values: IntArray, limit: Int) {
        if (limit >= 4) {
            require(scratch.size >= MAX_LENGTH_PER_GROUP) {
                "scratch length (${scratch.size}) must be >= $MAX_LENGTH_PER_GROUP"
            }
        }
        var readPos = 0
        while (limit - readPos >= 4) {
            val v1 = values[readPos]
            val v2 = values[readPos + 1]
            val v3 = values[readPos + 2]
            val v4 = values[readPos + 3]
            val n1Minus1 = numBytes(v1) - 1
            val n2Minus1 = numBytes(v2) - 1
            val n3Minus1 = numBytes(v3) - 1
            val n4Minus1 = numBytes(v4) - 1
            val flag = (n1Minus1 shl 6) or (n2Minus1 shl 4) or (n3Minus1 shl 2) or n4Minus1
            var writePos = 0
            scratch[writePos++] = flag.toByte()
            writePos = writeLeBytes(scratch, writePos, v1, n1Minus1 + 1)
            writePos = writeLeBytes(scratch, writePos, v2, n2Minus1 + 1)
            writePos = writeLeBytes(scratch, writePos, v3, n3Minus1 + 1)
            writePos = writeLeBytes(scratch, writePos, v4, n4Minus1 + 1)
            output.writeBytes(scratch, 0, writePos)
            readPos += 4
        }
        while (readPos < limit) {
            output.writeVInt(values[readPos])
            readPos++
        }
    }

    /** Reads [limit] unsigned 32-bit integers widened into [LongArray] [dst]. */
    public fun readGroupVInts(input: DataInput, dst: LongArray, limit: Int) {
        var i = 0
        while (i <= limit - 4) {
            readGroupVInt(input, dst, i)
            i += 4
        }
        while (i < limit) {
            dst[i] = input.readVInt().toLong() and 0xFFFF_FFFFL
            i++
        }
    }

    /** Reads a single 4-integer group from [input] widened as unsigned 32-bit values into [LongArray] [dst]. */
    public fun readGroupVInt(input: DataInput, dst: LongArray, offset: Int) {
        val flag = input.readByte().toInt() and 0xFF
        val n1Minus1 = flag ushr 6
        val n2Minus1 = (flag ushr 4) and 0x03
        val n3Minus1 = (flag ushr 2) and 0x03
        val n4Minus1 = flag and 0x03

        dst[offset] = readIntInGroup(input, n1Minus1).toLong() and 0xFFFF_FFFFL
        dst[offset + 1] = readIntInGroup(input, n2Minus1).toLong() and 0xFFFF_FFFFL
        dst[offset + 2] = readIntInGroup(input, n3Minus1).toLong() and 0xFFFF_FFFFL
        dst[offset + 3] = readIntInGroup(input, n4Minus1).toLong() and 0xFFFF_FFFFL
    }

    /**
     * Writes [limit] unsigned 32-bit values from [LongArray] [values] into [output] using [scratch].
     *
     * @throws IllegalArgumentException if any value in `[0, limit)` exceeds `[0, 0xFFFF_FFFF]`.
     */
    public fun writeGroupVInts(output: DataOutput, scratch: ByteArray, values: LongArray, limit: Int) {
        if (limit >= 4) {
            require(scratch.size >= MAX_LENGTH_PER_GROUP) {
                "scratch length (${scratch.size}) must be >= $MAX_LENGTH_PER_GROUP"
            }
        }
        var readPos = 0
        while (limit - readPos >= 4) {
            val v1 = toUInt32(values[readPos])
            val v2 = toUInt32(values[readPos + 1])
            val v3 = toUInt32(values[readPos + 2])
            val v4 = toUInt32(values[readPos + 3])
            val n1Minus1 = numBytes(v1) - 1
            val n2Minus1 = numBytes(v2) - 1
            val n3Minus1 = numBytes(v3) - 1
            val n4Minus1 = numBytes(v4) - 1
            val flag = (n1Minus1 shl 6) or (n2Minus1 shl 4) or (n3Minus1 shl 2) or n4Minus1
            var writePos = 0
            scratch[writePos++] = flag.toByte()
            writePos = writeLeBytes(scratch, writePos, v1, n1Minus1 + 1)
            writePos = writeLeBytes(scratch, writePos, v2, n2Minus1 + 1)
            writePos = writeLeBytes(scratch, writePos, v3, n3Minus1 + 1)
            writePos = writeLeBytes(scratch, writePos, v4, n4Minus1 + 1)
            output.writeBytes(scratch, 0, writePos)
            readPos += 4
        }
        while (readPos < limit) {
            output.writeVInt(toUInt32(values[readPos]))
            readPos++
        }
    }

    private fun readIntInGroup(input: DataInput, numBytesMinus1: Int): Int = when (numBytesMinus1) {
        0 -> input.readByte().toInt() and 0xFF
        1 -> input.readShort().toInt() and 0xFFFF
        2 -> (input.readShort().toInt() and 0xFFFF) or ((input.readByte().toInt() and 0xFF) shl 16)
        else -> input.readInt()
    }

    private fun numBytes(v: Int): Int = 4 - ((v or 1).countLeadingZeroBits() shr 3)

    private fun writeLeBytes(dst: ByteArray, offset: Int, value: Int, byteCount: Int): Int {
        var pos = offset
        var v = value
        repeat(byteCount) {
            dst[pos++] = (v and 0xFF).toByte()
            v = v ushr 8
        }
        return pos
    }

    private fun toUInt32(v: Long): Int {
        require(v in 0L..0xFFFF_FFFFL) { "value $v out of uint32 range" }
        return v.toInt()
    }
}

/**
 * Abstract metric counter matching Apache Lucene 10.6's `org.apache.lucene.util.Counter`.
 */
public abstract class Counter {
    /** Adds [delta] to this counter and returns the updated total. */
    public abstract fun addAndGet(delta: Long): Long

    /** Returns the current counter total. */
    public abstract fun get(): Long

    private class SerialCounter : Counter() {
        private var count: Long = 0L

        override fun addAndGet(delta: Long): Long {
            count += delta
            return count
        }

        override fun get(): Long = count
    }

    public companion object {
        /**
         * Creates a new [Counter]. [threadSafe] mirrors Lucene's factory signature; this pure-KMP
         * implementation returns a single-threaded counter suitable for all multiplatform targets.
         */
        @Suppress("UNUSED_PARAMETER")
        public fun newCounter(threadSafe: Boolean = false): Counter = SerialCounter()
    }
}

/**
 * In-place merge sorter over an object [Array] using a [Comparator], matching Apache Lucene 10.6's
 * `org.apache.lucene.util.ArrayInPlaceMergeSorter`.
 */
public class ArrayInPlaceMergeSorter<T>(
    private val arr: Array<T>,
    private val comparator: Comparator<in T>,
) : InPlaceMergeSorter() {
    override fun compare(i: Int, j: Int): Int = comparator.compare(arr[i], arr[j])

    override fun swap(i: Int, j: Int) {
        val tmp = arr[i]
        arr[i] = arr[j]
        arr[j] = tmp
    }
}

/**
 * List sorting utilities backed by Lucene's [IntroSorter] and [TimSorter], matching Apache Lucene
 * 10.6's `org.apache.lucene.util.CollectionUtil`.
 */
public object CollectionUtil {
    /** Sorts [list] in place using introsort with [comp]. */
    public fun <T> introSort(list: MutableList<T>, comp: Comparator<in T>) {
        if (list.size <= 1) return
        object : IntroSorter() {
            private var pivot: T? = null

            override fun setPivot(i: Int) {
                pivot = list[i]
            }

            @Suppress("UNCHECKED_CAST")
            override fun comparePivot(j: Int): Int = comp.compare(pivot as T, list[j])

            override fun compare(i: Int, j: Int): Int = comp.compare(list[i], list[j])

            override fun swap(i: Int, j: Int) {
                val tmp = list[i]
                list[i] = list[j]
                list[j] = tmp
            }
        }.sort(0, list.size)
    }

    /** Sorts comparable elements of [list] in place using introsort in natural order. */
    public fun <T : Comparable<T>> introSort(list: MutableList<T>) {
        introSort(list, naturalOrder())
    }

    /** Sorts [list] in place using adaptive timsort with [comp]. */
    public fun <T> timSort(list: MutableList<T>, comp: Comparator<in T>) {
        if (list.size <= 1) return
        val maxTempSlots = list.size / 64
        val tmp = arrayOfNulls<Any?>(maxTempSlots)
        object : TimSorter(maxTempSlots) {
            override fun copy(src: Int, dest: Int) {
                list[dest] = list[src]
            }

            override fun save(i: Int, len: Int) {
                for (k in 0 until len) {
                    tmp[k] = list[i + k]
                }
            }

            @Suppress("UNCHECKED_CAST")
            override fun restore(i: Int, j: Int) {
                list[j] = tmp[i] as T
            }

            @Suppress("UNCHECKED_CAST")
            override fun compareSaved(i: Int, j: Int): Int = comp.compare(tmp[i] as T, list[j])

            override fun compare(i: Int, j: Int): Int = comp.compare(list[i], list[j])

            override fun swap(i: Int, j: Int) {
                val t = list[i]
                list[i] = list[j]
                list[j] = t
            }
        }.sort(0, list.size)
    }

    /** Sorts comparable elements of [list] in place using timsort in natural order. */
    public fun <T : Comparable<T>> timSort(list: MutableList<T>) {
        timSort(list, naturalOrder())
    }

    /** Allocates a [HashMap] sized for [size] entries without premature rehashing. */
    public fun <K, V> newHashMap(size: Int): HashMap<K, V> =
        HashMap(maxOf(16, (size / 0.75f).toInt() + 1))

    /** Allocates a [HashSet] sized for [size] entries without premature rehashing. */
    public fun <E> newHashSet(size: Int): HashSet<E> =
        HashSet(maxOf(16, (size / 0.75f).toInt() + 1))
}

/**
 * Formatting helpers matching Apache Lucene 10.6's `org.apache.lucene.util.ToStringUtils`.
 */
public object ToStringUtils {
    private val HEX = "0123456789abcdef".toCharArray()

    /** Appends `b[0]=v0,b[1]=v1,...` for [bytes] into [buffer]. */
    public fun byteArray(buffer: StringBuilder, bytes: ByteArray) {
        for (i in bytes.indices) {
            buffer.append("b[").append(i).append("]=").append(bytes[i])
            if (i < bytes.lastIndex) {
                buffer.append(',')
            }
        }
    }

    /** Formats [x] as a full 16-digit `"0x..."` lowercase hexadecimal string. */
    public fun longHex(x: Long): String {
        var v = x
        val asHex = CharArray(16)
        for (i in 15 downTo 0) {
            asHex[i] = HEX[(v and 0x0FL).toInt()]
            v = v ushr 4
        }
        return "0x" + asHex.concatToString()
    }

    /**
     * Formats [bytes] as `[hex...]` preceded by its decoded UTF-8 string when valid, or only hex
     * bytes otherwise (returning `"null"` when [bytes] is `null`).
     */
    public fun bytesRefToString(bytes: ByteArray?): String {
        if (bytes == null) return "null"
        val hex = buildString(bytes.size * 3 + 2) {
            append('[')
            for (i in bytes.indices) {
                if (i > 0) append(' ')
                append((bytes[i].toInt() and 0xFF).toString(16))
            }
            append(']')
        }
        return try {
            val utf8 = bytes.decodeToString(throwOnInvalidSequence = true)
            "$utf8 $hex"
        } catch (_: CharacterCodingException) {
            hex
        }
    }
}
