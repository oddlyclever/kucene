package com.oddlyclever.kucene.compat.lucene.fst

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Immutable view over a slice `[offset, offset + length)` of a [ByteArray] with unsigned
 * lexicographical ordering and structural value equality.
 */
public class BytesRef(
    public val bytes: ByteArray,
    public val offset: Int = 0,
    public val length: Int = bytes.size - offset,
) : Comparable<BytesRef> {
    init {
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size) {
            "Invalid BytesRef slice: offset=$offset length=$length size=${bytes.size}"
        }
    }

    /** Returns `true` if this slice begins with [prefix]. */
    public fun startsWith(prefix: BytesRef): Boolean {
        if (prefix.length > length) return false
        for (i in 0 until prefix.length) {
            if (bytes[offset + i] != prefix.bytes[prefix.offset + i]) return false
        }
        return true
    }

    /** Returns an independent copy of `[offset, offset + length)`. */
    public fun toByteArray(): ByteArray = bytes.copyOfRange(offset, offset + length)

    /** Whether [other] holds the same values, like Lucene's `BytesRef.bytesEquals`. */
    public fun bytesEquals(other: BytesRef): Boolean = this == other

    /** Always `true`: the slice bounds are checked when it is created; kept for Lucene's `BytesRef.isValid`. */
    public fun isValid(): Boolean = true

    /** Decodes the slice as UTF-8. */
    public fun utf8ToString(): String = bytes.decodeToString(offset, offset + length)

    override fun compareTo(other: BytesRef): Int {
        val minLen = minOf(length, other.length)
        for (i in 0 until minLen) {
            val a = bytes[offset + i].toInt() and 0xFF
            val b = other.bytes[other.offset + i].toInt() and 0xFF
            if (a != b) return a - b
        }
        return length - other.length
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BytesRef || length != other.length) return false
        for (i in 0 until length) {
            if (bytes[offset + i] != other.bytes[other.offset + i]) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = 1
        for (i in 0 until length) {
            result = 31 * result + bytes[offset + i].toInt()
        }
        return result
    }

    override fun toString(): String {
        val sb = StringBuilder(length * 3 + 2).append('[')
        for (i in 0 until length) {
            if (i > 0) sb.append(' ')
            val b = bytes[offset + i].toInt() and 0xFF
            sb.append(b.toString(16))
        }
        return sb.append(']').toString()
    }

    public companion object {
        /** An independent copy of [other]'s slice, like Lucene's `BytesRef.deepCopyOf`. */
        public fun deepCopyOf(other: BytesRef): BytesRef = BytesRef(other.toByteArray())

        /** Shared empty [BytesRef]. */
        public val EMPTY: BytesRef = BytesRef(ByteArray(0))

        /** Encodes [text] as a UTF-8 [BytesRef]. */
        public fun fromUtf8(text: String): BytesRef {
            if (text.isEmpty()) return EMPTY
            return BytesRef(text.encodeToByteArray())
        }
    }
}

/**
 * Output algebra and wire serializer for an Apache Lucene [Fst].
 */
public abstract class Outputs<T> {
    /** Canonical sentinel representing no output. */
    public abstract val noOutput: T

    /** Returns the greatest common prefix shared by [output1] and [output2]. */
    public abstract fun common(output1: T, output2: T): T

    /** Returns `output - inc` where [inc] is a prefix returned by [common]. */
    public abstract fun subtract(output: T, inc: T): T

    /** Combines [prefix] followed by [output]. */
    public abstract fun add(prefix: T, output: T): T

    /** Encodes [output] onto [out]. */
    public abstract fun write(output: T, out: DataOutput)

    /** Encodes a final node [output] onto [out]. */
    public open fun writeFinalOutput(output: T, out: DataOutput) {
        write(output, out)
    }

    /** Reads an output written by [write] from [input]. */
    public abstract fun read(input: DataInput): T

    /** Skips an encoded output in [input]. */
    public open fun skipOutput(input: DataInput) {
        read(input)
    }

    /** Reads a final node output written by [writeFinalOutput] from [input]. */
    public open fun readFinalOutput(input: DataInput): T = read(input)

    /** Skips a final node output in [input]. */
    public open fun skipFinalOutput(input: DataInput) {
        skipOutput(input)
    }

    /** Merges two outputs associated with the same input key, if supported. */
    public open fun merge(first: T, second: T): T {
        throw UnsupportedOperationException("merge not supported for ${this::class.simpleName}")
    }

    /** Formats [output] for diagnostics. */
    public open fun outputToString(output: T): String = output.toString()

    internal fun isNoOutput(value: T): Boolean = value === noOutput || value == noOutput
}

/**
 * [Outputs] storing byte sequences (`BytesRef`), matching Lucene's `ByteSequenceOutputs`.
 */
public object ByteSequenceOutputs : Outputs<BytesRef>() {
    override val noOutput: BytesRef = BytesRef.EMPTY

    override fun common(output1: BytesRef, output2: BytesRef): BytesRef {
        val minLen = minOf(output1.length, output2.length)
        var mismatchPos = 0
        while (mismatchPos < minLen &&
            output1.bytes[output1.offset + mismatchPos] == output2.bytes[output2.offset + mismatchPos]
        ) {
            mismatchPos++
        }
        return when {
            mismatchPos == 0 -> noOutput
            mismatchPos == output1.length -> output1
            mismatchPos == output2.length -> output2
            else -> BytesRef(output1.bytes, output1.offset, mismatchPos)
        }
    }

    override fun subtract(output: BytesRef, inc: BytesRef): BytesRef {
        if (isNoOutput(inc)) return output
        require(output.startsWith(inc)) { "output does not start with inc" }
        return if (inc.length == output.length) {
            noOutput
        } else {
            BytesRef(output.bytes, output.offset + inc.length, output.length - inc.length)
        }
    }

    override fun add(prefix: BytesRef, output: BytesRef): BytesRef {
        if (isNoOutput(prefix)) return output
        if (isNoOutput(output)) return prefix
        val combined = ByteArray(prefix.length + output.length)
        prefix.bytes.copyInto(combined, destinationOffset = 0, startIndex = prefix.offset, endIndex = prefix.offset + prefix.length)
        output.bytes.copyInto(combined, destinationOffset = prefix.length, startIndex = output.offset, endIndex = output.offset + output.length)
        return BytesRef(combined)
    }

    override fun write(output: BytesRef, out: DataOutput) {
        out.writeVInt(output.length)
        if (output.length > 0) {
            out.writeBytes(output.bytes, output.offset, output.length)
        }
    }

    override fun read(input: DataInput): BytesRef {
        val len = input.readVInt()
        if (len == 0) return noOutput
        val buf = ByteArray(len)
        input.readBytes(buf, 0, len)
        return BytesRef(buf)
    }

    override fun skipOutput(input: DataInput) {
        val len = input.readVInt()
        if (len != 0) {
            input.skipBytes(len.toLong())
        }
    }

    /** Returns this singleton [ByteSequenceOutputs] instance, matching Lucene's `getSingleton`. */
    public fun getSingleton(): ByteSequenceOutputs = this
}

/**
 * [Outputs] storing non-negative 64-bit integers (`Long`), matching Lucene's `PositiveIntOutputs`.
 */
public object PositiveIntOutputs : Outputs<Long>() {
    override val noOutput: Long = 0L

    override fun common(output1: Long, output2: Long): Long {
        require(output1 >= 0L && output2 >= 0L) { "Negative output: $output1, $output2" }
        return if (output1 == 0L || output2 == 0L) 0L else minOf(output1, output2)
    }

    override fun subtract(output: Long, inc: Long): Long {
        require(output >= inc && inc >= 0L) { "Invalid subtract: output=$output inc=$inc" }
        return if (inc == 0L) output else if (output == inc) 0L else output - inc
    }

    override fun add(prefix: Long, output: Long): Long {
        require(prefix >= 0L && output >= 0L) { "Negative output: $prefix, $output" }
        return if (prefix == 0L) output else if (output == 0L) prefix else prefix + output
    }

    override fun write(output: Long, out: DataOutput) {
        require(output >= 0L) { "Negative output: $output" }
        out.writeVLong(output)
    }

    override fun read(input: DataInput): Long = input.readVLong()

    /** Returns this singleton [PositiveIntOutputs] instance, matching Lucene's `getSingleton`. */
    public fun getSingleton(): PositiveIntOutputs = this
}

/**
 * Empty [Outputs] (`Unit`) for building an unweighted FSA, matching Lucene's `NoOutputs`.
 */
public object NoOutputs : Outputs<Unit>() {
    override val noOutput: Unit = Unit

    override fun common(output1: Unit, output2: Unit): Unit = Unit

    override fun subtract(output: Unit, inc: Unit): Unit = Unit

    override fun add(prefix: Unit, output: Unit): Unit = Unit

    override fun merge(first: Unit, second: Unit): Unit = Unit

    override fun write(output: Unit, out: DataOutput): Unit = Unit

    override fun read(input: DataInput): Unit = Unit

    override fun outputToString(output: Unit): String = ""

    /** Returns this singleton [NoOutputs] instance, matching Lucene's `getSingleton`. */
    public fun getSingleton(): NoOutputs = this
}
