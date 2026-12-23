package com.oddlyclever.kucene.compat.lucene10.codecs.lucene104

import com.oddlyclever.kucene.compat.lucene10.ForUtil as InternalForUtil
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput

/**
 * Fixed-size 256-integer Frame-of-Reference bit-packer/unpacker matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene104.ForUtil`.
 */
public class ForUtil {
    /** Encodes `ints[0 until BLOCK_SIZE]` at [bitsPerValue] bits per entry into [out]. */
    public fun encode(ints: IntArray, bitsPerValue: Int, out: DataOutput) {
        InternalForUtil.encode(ints, bitsPerValue, out)
    }

    /** Encodes 256 delta values at [bitsPerValue] bits per entry (`ForDeltaUtil`) into [out]. */
    public fun encodeDeltas(ints: IntArray, bitsPerValue: Int, out: DataOutput) {
        InternalForUtil.encodeDeltas(ints, bitsPerValue, out)
    }

    /** Decodes 256 unsigned integers packed at [bitsPerValue] from [input] into [ints]. */
    public fun decode(bitsPerValue: Int, input: DataInput, ints: IntArray) {
        InternalForUtil.decode(bitsPerValue, input, ints)
    }

    /** Decodes 256 delta-packed integers from [input], prefix-summing onto [base] into [ints]. */
    public fun decodeDeltas(bitsPerValue: Int, input: DataInput, base: Int, ints: IntArray) {
        InternalForUtil.decodeDeltas(bitsPerValue, input, base, ints)
    }

    /** Returns the encoded byte length of one 256-integer block at [bitsPerValue]. */
    public fun numBytes(bitsPerValue: Int): Int = InternalForUtil.numBytes(bitsPerValue)

    public companion object {
        /** Block length in integers for Lucene 10.4 postings (`256`). */
        public const val BLOCK_SIZE: Int = 256
    }
}

/**
 * Posting-block decoder pairing an [IndexInput] stream with a [ForUtil] codec instance, matching
 * Apache Lucene's `org.apache.lucene.codecs.lucene104.PostingIndexInput`.
 */
public class PostingIndexInput(
    private val input: IndexInput,
    /** Frame-of-Reference codec used to unpack 256-integer blocks from this stream. */
    public val forUtil: ForUtil,
) {
    /** Decodes 256 integers packed at [bitsPerValue] bits per value into [ints]. */
    public fun decode(bitsPerValue: Int, ints: IntArray) {
        forUtil.decode(bitsPerValue, input, ints)
    }

    /** Decodes 256 delta-encoded integers at [bitsPerValue] bits per value from [base] into [ints]. */
    public fun decodeDeltas(bitsPerValue: Int, base: Int, ints: IntArray) {
        forUtil.decodeDeltas(bitsPerValue, input, base, ints)
    }
}
