package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Frame-of-reference packing of a block of integers, byte-compatible with Lucene's postings `ForUtil`
 * for 256-int blocks (Lucene 10.4+, [ForUtil]) and 128-int blocks (Lucene 10.1-10.3, [FOR128]).
 *
 * Values of up to 8 or 16 bits are first "collapsed" so that each 32-bit int carries four (or two)
 * lanes taken a quarter (or half) block apart, which lets the encoder shift whole ints at once. The
 * packed output is `bitsPerValue * BLOCK_SIZE / 32` little-endian ints. Lucene's decoders are
 * generated code unrolled per bit width; this one inverts the encoder generically, which yields the
 * same values. Lucene's `ForDeltaUtil` is the same packing with lower lane-width thresholds followed
 * by a prefix sum ([decodeDeltas]).
 */
internal class ForCodec(val BLOCK_SIZE: Int) {
    private val quarter = BLOCK_SIZE / 4
    private val half = BLOCK_SIZE / 2

    private fun masks(primitive: Int): IntArray = when (primitive) {
        8 -> MASKS8
        16 -> MASKS16
        else -> MASKS32
    }

    /** Bytes taken by a block of values packed at [bitsPerValue] bits. */
    fun numBytes(bitsPerValue: Int): Int = bitsPerValue * BLOCK_SIZE / 8

    private fun forPrimitive(bitsPerValue: Int): Int = when {
        bitsPerValue <= 8 -> 8
        bitsPerValue <= 16 -> 16
        else -> 32
    }

    private fun deltaPrimitive(bitsPerValue: Int): Int = when {
        bitsPerValue <= 3 -> 8
        bitsPerValue <= 10 -> 16
        else -> 32
    }

    /** Packs a block of [values] at [bitsPerValue] bits each. [values] is left unchanged. */
    fun encode(values: IntArray, bitsPerValue: Int, out: DataOutput) = encode(values, bitsPerValue, forPrimitive(bitsPerValue), out)

    /** Packs doc-id deltas the way Lucene's `ForDeltaUtil.encodeDeltas` does. */
    fun encodeDeltas(values: IntArray, bitsPerValue: Int, out: DataOutput) = encode(values, bitsPerValue, deltaPrimitive(bitsPerValue), out)

    private fun encode(values: IntArray, bitsPerValue: Int, primitive: Int, out: DataOutput) {
        val ints = values.copyOf(BLOCK_SIZE)
        when (primitive) {
            8 -> collapse8(ints)
            16 -> collapse16(ints)
        }
        val numInts = BLOCK_SIZE * primitive / 32
        val numIntsPerShift = bitsPerValue * BLOCK_SIZE / 32
        val tmp = IntArray(numIntsPerShift)
        var idx = 0
        var shift = primitive - bitsPerValue
        for (i in 0 until numIntsPerShift) tmp[i] = ints[idx++] shl shift
        shift -= bitsPerValue
        while (shift >= 0) {
            for (i in 0 until numIntsPerShift) tmp[i] = tmp[i] or (ints[idx++] shl shift)
            shift -= bitsPerValue
        }
        val remainingBitsPerInt = shift + bitsPerValue
        val m = masks(primitive)
        val maskRemainingBitsPerInt = m[remainingBitsPerInt]
        var tmpIdx = 0
        var remainingBitsPerValue = bitsPerValue
        while (idx < numInts) {
            if (remainingBitsPerValue >= remainingBitsPerInt) {
                remainingBitsPerValue -= remainingBitsPerInt
                tmp[tmpIdx++] = tmp[tmpIdx - 1] or ((ints[idx] ushr remainingBitsPerValue) and maskRemainingBitsPerInt)
                if (remainingBitsPerValue == 0) {
                    idx++
                    remainingBitsPerValue = bitsPerValue
                }
            } else {
                val mask1 = m[remainingBitsPerValue]
                val mask2 = m[remainingBitsPerInt - remainingBitsPerValue]
                tmp[tmpIdx] = tmp[tmpIdx] or ((ints[idx++] and mask1) shl (remainingBitsPerInt - remainingBitsPerValue))
                remainingBitsPerValue = bitsPerValue - remainingBitsPerInt + remainingBitsPerValue
                tmp[tmpIdx] = tmp[tmpIdx] or ((ints[idx] ushr remainingBitsPerValue) and mask2)
                tmpIdx++
            }
        }
        for (i in 0 until numIntsPerShift) out.writeInt(tmp[i])
    }

    /** Reads a block of values packed at [bitsPerValue] bits into `values[0 until BLOCK_SIZE]`. */
    fun decode(bitsPerValue: Int, input: DataInput, values: IntArray) = decode(bitsPerValue, forPrimitive(bitsPerValue), input, values)

    /** Reads packed doc-id deltas and prefix-sums them from [base], as Lucene's `ForDeltaUtil.decodeAndPrefixSum`. */
    fun decodeDeltas(bitsPerValue: Int, input: DataInput, base: Int, values: IntArray) {
        decode(bitsPerValue, deltaPrimitive(bitsPerValue), input, values)
        var sum = base
        for (i in 0 until BLOCK_SIZE) {
            sum += values[i]
            values[i] = sum
        }
    }

    private fun decode(bitsPerValue: Int, primitive: Int, input: DataInput, values: IntArray) {
        val numInts = BLOCK_SIZE * primitive / 32
        val numIntsPerShift = bitsPerValue * BLOCK_SIZE / 32
        val tmp = IntArray(numIntsPerShift) { input.readInt() }
        val m = masks(primitive)
        val valueMask = when (primitive) {
            8 -> mask8(bitsPerValue)
            16 -> mask16(bitsPerValue)
            else -> mask32(bitsPerValue)
        }
        values.fill(0, 0, numInts)
        var idx = 0
        var shift = primitive - bitsPerValue
        while (shift >= 0) {
            for (i in 0 until numIntsPerShift) values[idx++] = (tmp[i] ushr shift) and valueMask
            shift -= bitsPerValue
        }
        val remainingBitsPerInt = shift + bitsPerValue
        val maskRemainingBitsPerInt = m[remainingBitsPerInt]
        var tmpIdx = 0
        var remainingBitsPerValue = bitsPerValue
        while (idx < numInts) {
            if (remainingBitsPerValue >= remainingBitsPerInt) {
                remainingBitsPerValue -= remainingBitsPerInt
                values[idx] = values[idx] or ((tmp[tmpIdx++] and maskRemainingBitsPerInt) shl remainingBitsPerValue)
                if (remainingBitsPerValue == 0) {
                    idx++
                    remainingBitsPerValue = bitsPerValue
                }
            } else {
                val mask1 = m[remainingBitsPerValue]
                val mask2 = m[remainingBitsPerInt - remainingBitsPerValue]
                values[idx] = values[idx] or ((tmp[tmpIdx] ushr (remainingBitsPerInt - remainingBitsPerValue)) and mask1)
                idx++
                remainingBitsPerValue = bitsPerValue - remainingBitsPerInt + remainingBitsPerValue
                values[idx] = values[idx] or ((tmp[tmpIdx++] and mask2) shl remainingBitsPerValue)
            }
        }
        when (primitive) {
            8 -> expand8(values)
            16 -> expand16(values)
        }
    }

    private fun collapse8(arr: IntArray) {
        for (i in 0 until quarter) arr[i] = (arr[i] shl 24) or (arr[quarter + i] shl 16) or (arr[2 * quarter + i] shl 8) or arr[3 * quarter + i]
    }

    private fun collapse16(arr: IntArray) {
        for (i in 0 until half) arr[i] = (arr[i] shl 16) or arr[half + i]
    }

    private fun expand8(arr: IntArray) {
        for (i in 0 until quarter) {
            val l = arr[i]
            arr[i] = (l ushr 24) and 0xFF
            arr[quarter + i] = (l ushr 16) and 0xFF
            arr[2 * quarter + i] = (l ushr 8) and 0xFF
            arr[3 * quarter + i] = l and 0xFF
        }
    }

    private fun expand16(arr: IntArray) {
        for (i in 0 until half) {
            val l = arr[i]
            arr[i] = (l ushr 16) and 0xFFFF
            arr[half + i] = l and 0xFFFF
        }
    }

    companion object {
        private val MASKS8 = IntArray(8) { mask8(it) }
        private val MASKS16 = IntArray(16) { mask16(it) }
        private val MASKS32 = IntArray(32) { mask32(it) }

        private fun expandMask16(mask16: Int): Int = mask16 or (mask16 shl 16)
        private fun expandMask8(mask8: Int): Int = expandMask16(mask8 or (mask8 shl 8))
        private fun mask32(bits: Int): Int = (1 shl bits) - 1
        private fun mask16(bits: Int): Int = expandMask16((1 shl bits) - 1)
        private fun mask8(bits: Int): Int = expandMask8((1 shl bits) - 1)
    }
}

/** Lucene 10.4+'s 256-int `ForUtil`. */
internal val ForUtil: ForCodec = ForCodec(256)

/** The 128-int `ForUtil` of Lucene 9.x through 10.3. */
internal val FOR128: ForCodec = ForCodec(128)

/**
 * Patched frame-of-reference packing of a block of non-negative integers, byte-compatible with Lucene's
 * postings `PForUtil`: up to 7 outliers are stored as (index, high byte) exceptions so the rest can be
 * packed narrower, and a block of equal values is stored as a single VInt.
 */
internal class PForCodec(private val forUtil: ForCodec) {
    private val MAX_EXCEPTIONS = 7

    fun encode(values: IntArray, out: DataOutput) {
        val ints = values.copyOf(forUtil.BLOCK_SIZE)
        val histogram = IntArray(32)
        var maxBitsRequired = 0
        for (i in 0 until forUtil.BLOCK_SIZE) {
            val bits = bitsRequired(ints[i])
            histogram[bits]++
            maxBitsRequired = maxOf(maxBitsRequired, bits)
        }
        val minBits = maxOf(0, maxBitsRequired - 8)
        var cumulativeExceptions = 0
        var patchedBitsRequired = maxBitsRequired
        var numExceptions = 0
        var b = maxBitsRequired
        while (b >= minBits) {
            if (cumulativeExceptions > MAX_EXCEPTIONS) break
            patchedBitsRequired = b
            numExceptions = cumulativeExceptions
            cumulativeExceptions += histogram[b]
            b--
        }
        val maxUnpatchedValue = (1 shl patchedBitsRequired) - 1
        val exceptions = ByteArray(numExceptions * 2)
        if (numExceptions > 0) {
            var count = 0
            for (i in 0 until forUtil.BLOCK_SIZE) {
                if (ints[i] > maxUnpatchedValue) {
                    exceptions[count * 2] = i.toByte()
                    exceptions[count * 2 + 1] = (ints[i] ushr patchedBitsRequired).toByte()
                    ints[i] = ints[i] and maxUnpatchedValue
                    count++
                }
            }
        }
        if (ints.all { it == ints[0] } && maxBitsRequired <= 8) {
            for (i in 0 until numExceptions) {
                exceptions[2 * i + 1] = ((exceptions[2 * i + 1].toInt() and 0xFF) shl patchedBitsRequired).toByte()
            }
            out.writeByte((numExceptions shl 5).toByte())
            out.writeVInt(ints[0])
        } else {
            out.writeByte(((numExceptions shl 5) or patchedBitsRequired).toByte())
            forUtil.encode(ints, patchedBitsRequired, out)
        }
        out.writeBytes(exceptions, 0, exceptions.size)
    }

    fun decode(input: DataInput, values: IntArray) {
        val token = input.readByte().toInt() and 0xFF
        val bitsPerValue = token and 0x1F
        if (bitsPerValue == 0) values.fill(input.readVInt(), 0, forUtil.BLOCK_SIZE) else forUtil.decode(bitsPerValue, input, values)
        repeat(token ushr 5) {
            val index = input.readByte().toInt() and 0xFF
            values[index] = values[index] or ((input.readByte().toInt() and 0xFF) shl bitsPerValue)
        }
    }

    fun skip(input: DataInput) {
        val token = input.readByte().toInt() and 0xFF
        val bitsPerValue = token and 0x1F
        val numExceptions = token ushr 5
        if (bitsPerValue == 0) {
            input.readVLong()
            input.skipBytes((numExceptions shl 1).toLong())
        } else {
            input.skipBytes((forUtil.numBytes(bitsPerValue) + (numExceptions shl 1)).toLong())
        }
    }

    companion object {
        /** Bits needed for [v]: at least 1, like Lucene's `PackedInts.bitsRequired`. */
        fun bitsRequired(v: Int): Int = maxOf(1, 64 - v.toLong().countLeadingZeroBits())
    }
}

/** Lucene 10.4+'s 256-int `PForUtil`. */
internal val PForUtil: PForCodec = PForCodec(ForUtil)

/** The 128-int `PForUtil` of Lucene 9.x through 10.3. */
internal val PFOR128: PForCodec = PForCodec(FOR128)
