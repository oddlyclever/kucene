package com.oddlyclever.kucene.compat.lucene.fst

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Immutable view over a slice `[offset, offset + length)` of an [IntArray] with lexicographical
 * ordering and structural value equality, matching Apache Lucene's `org.apache.lucene.util.IntsRef`.
 */
public class IntsRef(
    public val ints: IntArray,
    public val offset: Int = 0,
    public val length: Int = ints.size - offset,
) : Comparable<IntsRef> {
    init {
        require(offset >= 0 && length >= 0 && offset + length <= ints.size) {
            "Invalid IntsRef slice: offset=$offset length=$length size=${ints.size}"
        }
    }

    /** Returns `true` if this slice begins with [prefix]. */
    public fun startsWith(prefix: IntsRef): Boolean {
        if (prefix.length > length) return false
        for (i in 0 until prefix.length) {
            if (ints[offset + i] != prefix.ints[prefix.offset + i]) return false
        }
        return true
    }

    /** Returns an independent copy of `[offset, offset + length)`. */
    public fun toIntArray(): IntArray = ints.copyOfRange(offset, offset + length)

    /** Whether [other] holds the same values, like Lucene's `IntsRef.intsEquals`. */
    public fun intsEquals(other: IntsRef): Boolean = this == other

    /** Always `true`: the slice bounds are checked when it is created; kept for Lucene's `IntsRef.isValid`. */
    public fun isValid(): Boolean = true

    override fun compareTo(other: IntsRef): Int {
        val minLen = minOf(length, other.length)
        for (i in 0 until minLen) {
            val a = ints[offset + i]
            val b = other.ints[other.offset + i]
            if (a != b) return a.compareTo(b)
        }
        return length.compareTo(other.length)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IntsRef || length != other.length) return false
        for (i in 0 until length) {
            if (ints[offset + i] != other.ints[other.offset + i]) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = 1
        for (i in 0 until length) {
            result = 31 * result + ints[offset + i]
        }
        return result
    }

    override fun toString(): String {
        val sb = StringBuilder().append('[')
        for (i in 0 until length) {
            if (i > 0) sb.append(' ')
            sb.append(ints[offset + i].toString(16))
        }
        return sb.append(']').toString()
    }

    public companion object {
        /** An independent copy of [other]'s slice, like Lucene's `IntsRef.deepCopyOf`. */
        public fun deepCopyOf(other: IntsRef): IntsRef = IntsRef(other.toIntArray())

        /** Shared empty [IntsRef]. */
        public val EMPTY: IntsRef = IntsRef(IntArray(0))

        /** Wraps [values] into an [IntsRef]. */
        public fun of(vararg values: Int): IntsRef =
            if (values.isEmpty()) EMPTY else IntsRef(values)
    }
}

/**
 * [Outputs] storing sequences of UTF-16 characters (`String`), matching Apache Lucene's
 * `org.apache.lucene.util.fst.CharSequenceOutputs`.
 */
public object CharSequenceOutputs : Outputs<String>() {
    override val noOutput: String = ""

    override fun common(output1: String, output2: String): String {
        val minLen = minOf(output1.length, output2.length)
        var mismatchPos = 0
        while (mismatchPos < minLen && output1[mismatchPos] == output2[mismatchPos]) {
            mismatchPos++
        }
        return when (mismatchPos) {
            0 -> noOutput
            output1.length -> output1
            output2.length -> output2
            else -> output1.substring(0, mismatchPos)
        }
    }

    override fun subtract(output: String, inc: String): String {
        if (inc.isEmpty()) return output
        require(output.startsWith(inc)) { "output does not start with inc" }
        return if (inc.length == output.length) noOutput else output.substring(inc.length)
    }

    override fun add(prefix: String, output: String): String = when {
        prefix.isEmpty() -> output
        output.isEmpty() -> prefix
        else -> prefix + output
    }

    override fun write(output: String, out: DataOutput) {
        out.writeVInt(output.length)
        for (i in 0 until output.length) {
            out.writeVInt(output[i].code)
        }
    }

    override fun read(input: DataInput): String {
        val len = input.readVInt()
        if (len == 0) return noOutput
        val chars = CharArray(len) { input.readVInt().toChar() }
        return chars.concatToString()
    }

    override fun skipOutput(input: DataInput) {
        val len = input.readVInt()
        repeat(len) { input.readVInt() }
    }

    /** Returns this singleton [CharSequenceOutputs] instance, matching Lucene's `getSingleton`. */
    public fun getSingleton(): CharSequenceOutputs = this
}

/**
 * [Outputs] storing sequences of 32-bit integers ([IntsRef]), matching Apache Lucene's
 * `org.apache.lucene.util.fst.IntSequenceOutputs`.
 */
public object IntSequenceOutputs : Outputs<IntsRef>() {
    override val noOutput: IntsRef = IntsRef.EMPTY

    override fun common(output1: IntsRef, output2: IntsRef): IntsRef {
        val minLen = minOf(output1.length, output2.length)
        var mismatchPos = 0
        while (mismatchPos < minLen &&
            output1.ints[output1.offset + mismatchPos] == output2.ints[output2.offset + mismatchPos]
        ) {
            mismatchPos++
        }
        return when (mismatchPos) {
            0 -> noOutput
            output1.length -> output1
            output2.length -> output2
            else -> IntsRef(output1.ints, output1.offset, mismatchPos)
        }
    }

    override fun subtract(output: IntsRef, inc: IntsRef): IntsRef {
        if (isNoOutput(inc)) return output
        require(output.startsWith(inc)) { "output does not start with inc" }
        return if (inc.length == output.length) {
            noOutput
        } else {
            IntsRef(output.ints, output.offset + inc.length, output.length - inc.length)
        }
    }

    override fun add(prefix: IntsRef, output: IntsRef): IntsRef {
        if (isNoOutput(prefix)) return output
        if (isNoOutput(output)) return prefix
        val combined = IntArray(prefix.length + output.length)
        prefix.ints.copyInto(
            combined,
            destinationOffset = 0,
            startIndex = prefix.offset,
            endIndex = prefix.offset + prefix.length,
        )
        output.ints.copyInto(
            combined,
            destinationOffset = prefix.length,
            startIndex = output.offset,
            endIndex = output.offset + output.length,
        )
        return IntsRef(combined)
    }

    override fun write(output: IntsRef, out: DataOutput) {
        out.writeVInt(output.length)
        for (i in 0 until output.length) {
            out.writeVInt(output.ints[output.offset + i])
        }
    }

    override fun read(input: DataInput): IntsRef {
        val len = input.readVInt()
        if (len == 0) return noOutput
        val arr = IntArray(len) { input.readVInt() }
        return IntsRef(arr)
    }

    override fun skipOutput(input: DataInput) {
        val len = input.readVInt()
        repeat(len) { input.readVInt() }
    }

    /** Returns this singleton [IntSequenceOutputs] instance, matching Lucene's `getSingleton`. */
    public fun getSingleton(): IntSequenceOutputs = this
}

/**
 * [Outputs] holding a pair of independent component outputs ([outputs1], [outputs2]), matching
 * Apache Lucene's `org.apache.lucene.util.fst.PairOutputs`.
 */
public class PairOutputs<A, B>(
    private val outputs1: Outputs<A>,
    private val outputs2: Outputs<B>,
) : Outputs<PairOutputs.Pair<A, B>>() {

    /** Immutable value pair held by [PairOutputs]. */
    public class Pair<A, B> internal constructor(
        public val output1: A,
        public val output2: B,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Pair<*, *>) return false
            return output1 == other.output1 && output2 == other.output2
        }

        override fun hashCode(): Int =
            (output1?.hashCode() ?: 0) + (output2?.hashCode() ?: 0)

        override fun toString(): String = "Pair($output1,$output2)"
    }

    override val noOutput: Pair<A, B> = Pair(outputs1.noOutput, outputs2.noOutput)

    /** Constructs a canonical [Pair] collapsing empty component values to [noOutput]. */
    public fun newPair(a: A, b: B): Pair<A, B> {
        val normA = if (outputs1.isNoOutput(a)) outputs1.noOutput else a
        val normB = if (outputs2.isNoOutput(b)) outputs2.noOutput else b
        return if (outputs1.isNoOutput(normA) && outputs2.isNoOutput(normB)) {
            noOutput
        } else {
            Pair(normA, normB)
        }
    }

    override fun common(output1: Pair<A, B>, output2: Pair<A, B>): Pair<A, B> =
        newPair(
            outputs1.common(output1.output1, output2.output1),
            outputs2.common(output1.output2, output2.output2),
        )

    override fun subtract(output: Pair<A, B>, inc: Pair<A, B>): Pair<A, B> =
        newPair(
            outputs1.subtract(output.output1, inc.output1),
            outputs2.subtract(output.output2, inc.output2),
        )

    override fun add(prefix: Pair<A, B>, output: Pair<A, B>): Pair<A, B> =
        newPair(
            outputs1.add(prefix.output1, output.output1),
            outputs2.add(prefix.output2, output.output2),
        )

    override fun write(output: Pair<A, B>, out: DataOutput) {
        outputs1.write(output.output1, out)
        outputs2.write(output.output2, out)
    }

    override fun read(input: DataInput): Pair<A, B> =
        newPair(outputs1.read(input), outputs2.read(input))

    override fun skipOutput(input: DataInput) {
        outputs1.skipOutput(input)
        outputs2.skipOutput(input)
    }

    override fun outputToString(output: Pair<A, B>): String =
        "<pair:${outputs1.outputToString(output.output1)},${outputs2.outputToString(output.output2)}>"

    override fun toString(): String = "PairOutputs<$outputs1,$outputs2>"
}

/**
 * FST [Outputs] encoding one or two non-negative `Long` outputs per input (`Long` or [TwoLongs]),
 * matching Apache Lucene's `org.apache.lucene.misc.util.fst.UpToTwoPositiveIntOutputs`.
 */
public class UpToTwoPositiveIntOutputs private constructor(
    private val doShare: Boolean,
) : Outputs<Any>() {

    /** Pair of non-negative `Long` outputs emitted when the same key is added twice. */
    public data class TwoLongs(
        public val first: Long,
        public val second: Long,
    ) {
        init {
            require(first >= 0L && second >= 0L) {
                "TwoLongs components must be >= 0 (first=$first, second=$second)"
            }
        }
    }

    override val noOutput: Any = 0L

    /** Wraps non-negative single output [v] (`0L` maps to [noOutput]). */
    public fun get(v: Long): Long {
        require(v >= 0L) { "Negative output: $v" }
        return if (v == 0L) 0L else v
    }

    /** Constructs a [TwoLongs] pair ([first], [second]). */
    public fun get(first: Long, second: Long): TwoLongs = TwoLongs(first, second)

    override fun common(output1: Any, output2: Any): Any {
        val a = output1 as Long
        val b = output2 as Long
        require(a >= 0L && b >= 0L) { "Negative output: $a, $b" }
        return when {
            a == 0L || b == 0L -> 0L
            doShare -> minOf(a, b)
            a == b -> a
            else -> 0L
        }
    }

    override fun subtract(output: Any, inc: Any): Any {
        val out = output as Long
        val prefix = inc as Long
        require(out >= prefix && prefix >= 0L) { "Invalid subtract: output=$out inc=$prefix" }
        return when {
            prefix == 0L -> out
            out == prefix -> 0L
            else -> out - prefix
        }
    }

    override fun add(prefix: Any, output: Any): Any {
        val p = prefix as Long
        return if (output is Long) {
            when {
                p == 0L -> output
                output == 0L -> p
                else -> p + output
            }
        } else {
            val pair = output as TwoLongs
            TwoLongs(pair.first + p, pair.second + p)
        }
    }

    override fun write(output: Any, out: DataOutput) {
        if (output is Long) {
            out.writeVLong(output shl 1)
        } else {
            val pair = output as TwoLongs
            out.writeVLong((pair.first shl 1) or 1L)
            out.writeVLong(pair.second)
        }
    }

    override fun read(input: DataInput): Any {
        val code = input.readVLong()
        return if ((code and 1L) == 0L) {
            val v = code ushr 1
            if (v == 0L) noOutput else v
        } else {
            val first = code ushr 1
            val second = input.readVLong()
            TwoLongs(first, second)
        }
    }

    override fun skipOutput(input: DataInput) {
        val code = input.readVLong()
        if ((code and 1L) != 0L) {
            input.readVLong()
        }
    }

    override fun merge(first: Any, second: Any): Any =
        TwoLongs(first as Long, second as Long)

    override fun outputToString(output: Any): String = output.toString()

    public companion object {
        private val singletonShare = UpToTwoPositiveIntOutputs(true)
        private val singletonNoShare = UpToTwoPositiveIntOutputs(false)

        /** Returns the canonical [UpToTwoPositiveIntOutputs] instance for [doShare]. */
        public fun getSingleton(doShare: Boolean): UpToTwoPositiveIntOutputs =
            if (doShare) singletonShare else singletonNoShare
    }
}

/**
 * FST [Outputs] wrapper allowing an input key to map to one or more outputs (`T` or `List<T>`)
 * accumulated via [merge], matching Apache Lucene's `org.apache.lucene.misc.util.fst.ListOfOutputs`.
 */
@Suppress("UNCHECKED_CAST")
public class ListOfOutputs<T : Any>(
    private val outputs: Outputs<T>,
) : Outputs<Any>() {

    override val noOutput: Any = outputs.noOutput

    override fun common(output1: Any, output2: Any): Any =
        outputs.common(output1 as T, output2 as T)

    override fun subtract(output: Any, inc: Any): Any =
        outputs.subtract(output as T, inc as T)

    override fun add(prefix: Any, output: Any): Any {
        require(prefix !is List<*>) { "prefix must not be a List" }
        return if (output !is List<*>) {
            outputs.add(prefix as T, output as T)
        } else {
            val outList = output as List<T>
            val added = ArrayList<T>(outList.size)
            for (elem in outList) {
                added.add(outputs.add(prefix as T, elem))
            }
            added
        }
    }

    override fun write(output: Any, out: DataOutput) {
        require(output !is List<*>) { "arc output must not be a List" }
        outputs.write(output as T, out)
    }

    override fun writeFinalOutput(output: Any, out: DataOutput) {
        if (output !is List<*>) {
            out.writeVInt(1)
            outputs.write(output as T, out)
        } else {
            val outList = output as List<T>
            out.writeVInt(outList.size)
            for (elem in outList) {
                outputs.write(elem, out)
            }
        }
    }

    override fun read(input: DataInput): Any = outputs.read(input)

    override fun skipOutput(input: DataInput) {
        outputs.skipOutput(input)
    }

    override fun readFinalOutput(input: DataInput): Any {
        val count = input.readVInt()
        if (count == 1) {
            return outputs.read(input)
        }
        val list = ArrayList<T>(count)
        for (i in 0 until count) {
            list.add(outputs.read(input))
        }
        return list
    }

    override fun skipFinalOutput(input: DataInput) {
        val count = input.readVInt()
        repeat(count) {
            outputs.skipOutput(input)
        }
    }

    override fun merge(first: Any, second: Any): Any {
        val merged = ArrayList<T>()
        if (first !is List<*>) {
            merged.add(first as T)
        } else {
            merged.addAll(first as List<T>)
        }
        if (second !is List<*>) {
            merged.add(second as T)
        } else {
            merged.addAll(second as List<T>)
        }
        return merged
    }

    /** Returns [output] normalized as a `List<T>` (wrapping single values in a 1-element list). */
    public fun asList(output: Any): List<T> =
        if (output !is List<*>) listOf(output as T) else output as List<T>

    override fun outputToString(output: Any): String =
        if (output !is List<*>) {
            outputs.outputToString(output as T)
        } else {
            val list = output as List<T>
            buildString {
                append('[')
                for (i in list.indices) {
                    if (i > 0) append(", ")
                    append(outputs.outputToString(list[i]))
                }
                append(']')
            }
        }

    override fun toString(): String = "OneOrMoreOutputs($outputs)"
}
