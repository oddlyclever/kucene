package com.oddlyclever.kucene.apache.lucene9

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput

internal const val BLOCK_SIZE: Int = 128
internal const val BLOCK_SIZE_LOG2: Int = 7

/**
 * Pure-Kotlin Frame-of-Reference bit-packing over 128-element integer blocks, matching Apache
 * Lucene 9.x `ForUtil` wire layout.
 */
internal object ForUtil128 {
    private val masks8 = LongArray(9) { bits -> expandMask8(bits) }
    private val masks16 = LongArray(17) { bits -> expandMask16(bits) }
    private val masks32 = LongArray(33) { bits -> expandMask32(bits) }

    fun bitsRequired(value: Long): Int {
        if (value == 0L) return 1
        return maxOf(1, 64 - value.countLeadingZeroBits())
    }

    fun numBytes(bitsPerValue: Int): Int = bitsPerValue shl (BLOCK_SIZE_LOG2 - 3)

    fun encode(values: LongArray, bitsPerValue: Int, primitiveSize: Int, out: DataOutput) {
        require(bitsPerValue in 1..primitiveSize) {
            "bitsPerValue ($bitsPerValue) must be in 1..$primitiveSize"
        }
        val longs = values.copyOf(BLOCK_SIZE)
        when (primitiveSize) {
            8 -> collapse8(longs)
            16 -> collapse16(longs)
            32 -> collapse32(longs)
            else -> error("Unsupported primitiveSize=$primitiveSize")
        }

        val numLongs = (BLOCK_SIZE * primitiveSize) ushr 6
        val numLongsPerShift = bitsPerValue shl 1
        val tmp = LongArray(numLongsPerShift)

        var idx = 0
        var shift = primitiveSize - bitsPerValue
        for (i in 0 until numLongsPerShift) {
            tmp[i] = longs[idx++] shl shift
        }
        shift -= bitsPerValue
        while (shift >= 0) {
            for (i in 0 until numLongsPerShift) {
                tmp[i] = tmp[i] or (longs[idx++] shl shift)
            }
            shift -= bitsPerValue
        }

        val remainingBitsPerLong = shift + bitsPerValue
        val maskRemaining = mask(primitiveSize, remainingBitsPerLong)
        var tmpIdx = 0
        var remainingBitsPerValue = bitsPerValue
        while (idx < numLongs) {
            if (remainingBitsPerValue >= remainingBitsPerLong) {
                remainingBitsPerValue -= remainingBitsPerLong
                val ti = tmpIdx++
                tmp[ti] = tmp[ti] or ((longs[idx] ushr remainingBitsPerValue) and maskRemaining)
                if (remainingBitsPerValue == 0) {
                    idx++
                    remainingBitsPerValue = bitsPerValue
                }
            } else {
                val b1 = remainingBitsPerValue
                val b2 = remainingBitsPerLong - remainingBitsPerValue
                val mask1 = mask(primitiveSize, b1)
                val mask2 = mask(primitiveSize, b2)
                tmp[tmpIdx] = tmp[tmpIdx] or ((longs[idx++] and mask1) shl b2)
                remainingBitsPerValue = bitsPerValue - b2
                tmp[tmpIdx] = tmp[tmpIdx] or ((longs[idx] ushr remainingBitsPerValue) and mask2)
                tmpIdx++
            }
        }

        for (i in 0 until numLongsPerShift) {
            out.writeLong(tmp[i])
        }
    }

    fun decode(bitsPerValue: Int, primitiveSize: Int, input: DataInput, out: LongArray) {
        require(bitsPerValue in 1..primitiveSize) {
            "bitsPerValue ($bitsPerValue) must be in 1..$primitiveSize"
        }
        val numLongs = (BLOCK_SIZE * primitiveSize) ushr 6
        val numLongsPerShift = bitsPerValue shl 1
        val tmp = LongArray(numLongsPerShift) { input.readLong() }
        val laneMask = mask(primitiveSize, bitsPerValue)

        var idx = 0
        var shift = primitiveSize - bitsPerValue
        while (shift >= 0) {
            for (i in 0 until numLongsPerShift) {
                out[idx++] = (tmp[i] ushr shift) and laneMask
            }
            shift -= bitsPerValue
        }

        for (i in idx until numLongs) {
            out[i] = 0L
        }

        val remainingBitsPerLong = shift + bitsPerValue
        val maskRemaining = mask(primitiveSize, remainingBitsPerLong)
        var tmpIdx = 0
        var remainingBitsPerValue = bitsPerValue
        while (idx < numLongs) {
            if (remainingBitsPerValue >= remainingBitsPerLong) {
                remainingBitsPerValue -= remainingBitsPerLong
                out[idx] = out[idx] or ((tmp[tmpIdx++] and maskRemaining) shl remainingBitsPerValue)
                if (remainingBitsPerValue == 0) {
                    idx++
                    remainingBitsPerValue = bitsPerValue
                }
            } else {
                val b1 = remainingBitsPerValue
                val b2 = remainingBitsPerLong - remainingBitsPerValue
                val mask1 = mask(primitiveSize, b1)
                val mask2 = mask(primitiveSize, b2)
                out[idx] = out[idx] or ((tmp[tmpIdx] ushr b2) and mask1)
                idx++
                remainingBitsPerValue = bitsPerValue - b2
                out[idx] = out[idx] or ((tmp[tmpIdx++] and mask2) shl remainingBitsPerValue)
            }
        }

        when (primitiveSize) {
            8 -> expand8(out)
            16 -> expand16(out)
            32 -> expand32(out)
            else -> error("Unsupported primitiveSize=$primitiveSize")
        }
    }

    fun primitiveSizeForPFor(bitsPerValue: Int): Int = when {
        bitsPerValue <= 8 -> 8
        bitsPerValue <= 16 -> 16
        else -> 32
    }

    private fun mask(primitiveSize: Int, bits: Int): Long = when (primitiveSize) {
        8 -> masks8[bits]
        16 -> masks16[bits]
        32 -> masks32[bits]
        else -> error("Unsupported primitiveSize=$primitiveSize")
    }

    private fun expandMask32(bits: Int): Long {
        if (bits == 0) return 0L
        val m = if (bits >= 32) 0xFFFFFFFFL else (1L shl bits) - 1L
        return m or (m shl 32)
    }

    private fun expandMask16(bits: Int): Long {
        if (bits == 0) return 0L
        val m = if (bits >= 16) 0xFFFFL else (1L shl bits) - 1L
        val m32 = m or (m shl 16)
        return m32 or (m32 shl 32)
    }

    private fun expandMask8(bits: Int): Long {
        if (bits == 0) return 0L
        val m = if (bits >= 8) 0xFFL else (1L shl bits) - 1L
        val m16 = m or (m shl 8)
        val m32 = m16 or (m16 shl 16)
        return m32 or (m32 shl 32)
    }

    private fun collapse8(arr: LongArray) {
        for (i in 0 until 16) {
            arr[i] =
                (arr[i] shl 56) or
                    (arr[16 + i] shl 48) or
                    (arr[32 + i] shl 40) or
                    (arr[48 + i] shl 32) or
                    (arr[64 + i] shl 24) or
                    (arr[80 + i] shl 16) or
                    (arr[96 + i] shl 8) or
                    arr[112 + i]
        }
    }

    private fun expand8(arr: LongArray) {
        for (i in 0 until 16) {
            val l = arr[i]
            arr[i] = (l ushr 56) and 0xFFL
            arr[16 + i] = (l ushr 48) and 0xFFL
            arr[32 + i] = (l ushr 40) and 0xFFL
            arr[48 + i] = (l ushr 32) and 0xFFL
            arr[64 + i] = (l ushr 24) and 0xFFL
            arr[80 + i] = (l ushr 16) and 0xFFL
            arr[96 + i] = (l ushr 8) and 0xFFL
            arr[112 + i] = l and 0xFFL
        }
    }

    private fun collapse16(arr: LongArray) {
        for (i in 0 until 32) {
            arr[i] =
                (arr[i] shl 48) or
                    (arr[32 + i] shl 32) or
                    (arr[64 + i] shl 16) or
                    arr[96 + i]
        }
    }

    private fun expand16(arr: LongArray) {
        for (i in 0 until 32) {
            val l = arr[i]
            arr[i] = (l ushr 48) and 0xFFFFL
            arr[32 + i] = (l ushr 32) and 0xFFFFL
            arr[64 + i] = (l ushr 16) and 0xFFFFL
            arr[96 + i] = l and 0xFFFFL
        }
    }

    private fun collapse32(arr: LongArray) {
        for (i in 0 until 64) {
            arr[i] = (arr[i] shl 32) or arr[64 + i]
        }
    }

    private fun expand32(arr: LongArray) {
        for (i in 0 until 64) {
            val l = arr[i]
            arr[i] = l ushr 32
            arr[64 + i] = l and 0xFFFFFFFFL
        }
    }
}

/**
 * Delta + prefix-sum encoder/decoder used by `Lucene912PostingsFormat` (`primitiveSize` = 8 for
 * `bpv <= 4`, 16 for `bpv <= 11`, 32 otherwise; `bpv == 0` encodes an all-ones delta block).
 */
internal object ForDeltaUtil912 {
    fun encodeDeltas(deltas: LongArray, out: DataOutput) {
        if (deltas[0] == 1L && allEqual(deltas)) {
            out.writeByte(0)
            return
        }
        var or = 0L
        for (i in 0 until BLOCK_SIZE) {
            or = or or deltas[i]
        }
        val bitsPerValue = ForUtil128.bitsRequired(or)
        out.writeByte(bitsPerValue.toByte())
        ForUtil128.encode(deltas, bitsPerValue, primitiveSize(bitsPerValue), out)
    }

    fun decodeAndPrefixSum(input: DataInput, base: Long, out: LongArray) {
        val bitsPerValue = input.readByte().toInt() and 0xFF
        if (bitsPerValue == 0) {
            for (i in 0 until BLOCK_SIZE) {
                out[i] = base + i + 1L
            }
            return
        }
        ForUtil128.decode(bitsPerValue, primitiveSize(bitsPerValue), input, out)
        out[0] += base
        for (i in 1 until BLOCK_SIZE) {
            out[i] += out[i - 1]
        }
    }

    private fun primitiveSize(bitsPerValue: Int): Int = when {
        bitsPerValue <= 4 -> 8
        bitsPerValue <= 11 -> 16
        else -> 32
    }

    private fun allEqual(values: LongArray): Boolean {
        val first = values[0]
        for (i in 1 until BLOCK_SIZE) {
            if (values[i] != first) return false
        }
        return true
    }
}

/**
 * Delta + prefix-sum decoder used by `Lucene99PostingsFormat` (`primitiveSize` = 8 for `bpv <= 8`,
 * 16 for `bpv <= 16`, 32 otherwise).
 */
internal object ForDeltaUtil99 {
    fun decodeAndPrefixSum(input: DataInput, base: Long, out: LongArray) {
        val bitsPerValue = input.readByte().toInt() and 0xFF
        if (bitsPerValue == 0) {
            for (i in 0 until BLOCK_SIZE) {
                out[i] = base + i + 1L
            }
            return
        }
        ForUtil128.decode(bitsPerValue, ForUtil128.primitiveSizeForPFor(bitsPerValue), input, out)
        out[0] += base
        for (i in 1 until BLOCK_SIZE) {
            out[i] += out[i - 1]
        }
    }
}

/**
 * Patched Frame-of-Reference (PFor) block codec for 128-element integer blocks with up to 7
 * 8-bit exceptions, byte-compatible with Lucene 9.x `PForUtil`.
 */
internal object PForUtil912 {
    private const val MAX_EXCEPTIONS = 7

    fun encode(values: LongArray, out: DataOutput) {
        val longs = values.copyOf(BLOCK_SIZE)
        // Find top MAX_EXCEPTIONS + 1 values using a fixed-capacity min-heap stored in 1-based array.
        val heapSize = MAX_EXCEPTIONS + 1
        val heap = LongArray(heapSize + 1)
        for (i in 0..MAX_EXCEPTIONS) {
            heap[i + 1] = longs[i]
            siftUp(heap, i + 1)
        }
        var topValue = heap[1]
        for (i in (MAX_EXCEPTIONS + 1) until BLOCK_SIZE) {
            if (longs[i] > topValue) {
                heap[1] = longs[i]
                siftDown(heap, heapSize)
                topValue = heap[1]
            }
        }

        var max = 0L
        for (i in 1..heapSize) {
            if (heap[i] > max) max = heap[i]
        }

        val maxBitsRequired = ForUtil128.bitsRequired(max)
        val patchedBitsRequired = maxOf(ForUtil128.bitsRequired(topValue), maxBitsRequired - 8)
        var numExceptions = 0
        val maxUnpatchedValue = (1L shl patchedBitsRequired) - 1L
        for (i in 2..heapSize) {
            if (heap[i] > maxUnpatchedValue) {
                numExceptions++
            }
        }

        val exceptions = ByteArray(numExceptions * 2)
        if (numExceptions > 0) {
            var exceptionCount = 0
            for (i in 0 until BLOCK_SIZE) {
                if (longs[i] > maxUnpatchedValue) {
                    exceptions[exceptionCount * 2] = i.toByte()
                    exceptions[exceptionCount * 2 + 1] = (longs[i] ushr patchedBitsRequired).toByte()
                    longs[i] = longs[i] and maxUnpatchedValue
                    exceptionCount++
                }
            }
            check(exceptionCount == numExceptions) { "exception count mismatch: $exceptionCount != $numExceptions" }
        }

        if (allEqual(longs) && maxBitsRequired <= 8) {
            for (i in 0 until numExceptions) {
                exceptions[2 * i + 1] =
                    ((exceptions[2 * i + 1].toInt() and 0xFF) shl patchedBitsRequired).toByte()
            }
            out.writeByte((numExceptions shl 5).toByte())
            out.writeVLong(longs[0])
        } else {
            val token = (numExceptions shl 5) or patchedBitsRequired
            out.writeByte(token.toByte())
            ForUtil128.encode(longs, patchedBitsRequired, ForUtil128.primitiveSizeForPFor(patchedBitsRequired), out)
        }
        if (exceptions.isNotEmpty()) {
            out.writeBytes(exceptions, 0, exceptions.size)
        }
    }

    fun decode(input: DataInput, out: LongArray) {
        val token = input.readByte().toInt() and 0xFF
        val bitsPerValue = token and 0x1F
        if (bitsPerValue == 0) {
            val v = input.readVLong()
            for (i in 0 until BLOCK_SIZE) {
                out[i] = v
            }
        } else {
            ForUtil128.decode(bitsPerValue, ForUtil128.primitiveSizeForPFor(bitsPerValue), input, out)
        }
        val numExceptions = token ushr 5
        for (i in 0 until numExceptions) {
            val idx = input.readByte().toInt() and 0xFF
            val patch = (input.readByte().toLong() and 0xFFL) shl bitsPerValue
            out[idx] = out[idx] or patch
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
            input.skipBytes((ForUtil128.numBytes(bitsPerValue) + (numExceptions shl 1)).toLong())
        }
    }

    fun allEqual(values: LongArray): Boolean {
        val first = values[0]
        for (i in 1 until BLOCK_SIZE) {
            if (values[i] != first) return false
        }
        return true
    }

    private fun siftUp(heap: LongArray, startIdx: Int) {
        var i = startIdx
        val node = heap[i]
        var j = i ushr 1
        while (j > 0 && node < heap[j]) {
            heap[i] = heap[j]
            i = j
            j = j ushr 1
        }
        heap[i] = node
    }

    private fun siftDown(heap: LongArray, size: Int) {
        var i = 1
        val node = heap[i]
        var j = i shl 1
        var k = j + 1
        if (k <= size && heap[k] < heap[j]) {
            j = k
        }
        while (j <= size && heap[j] < node) {
            heap[i] = heap[j]
            i = j
            j = i shl 1
            k = j + 1
            if (k <= size && heap[k] < heap[j]) {
                j = k
            }
        }
        heap[i] = node
    }
}

/**
 * Utility to encode and decode `<docDelta, freq>` tail blocks in `Lucene99` / `Lucene912`.
 */
internal object PostingsUtil912 {
    fun writeVIntBlock(
        out: DataOutput,
        docBuffer: LongArray,
        freqBuffer: LongArray,
        num: Int,
        writeFreqs: Boolean,
    ) {
        if (writeFreqs) {
            val encodedDocs = LongArray(num) { i ->
                (docBuffer[i] shl 1) or (if (freqBuffer[i] == 1L) 1L else 0L)
            }
            GroupVInt9.writeGroupVInts(out, encodedDocs, num)
            for (i in 0 until num) {
                val freq = freqBuffer[i].toInt()
                if (freq != 1) {
                    out.writeVInt(freq)
                }
            }
        } else {
            GroupVInt9.writeGroupVInts(out, docBuffer, num)
        }
    }

    fun readVIntBlock(
        input: IndexInput,
        docBuffer: LongArray,
        freqBuffer: LongArray,
        num: Int,
        indexHasFreq: Boolean,
        decodeFreq: Boolean,
    ) {
        GroupVInt9.readGroupVInts(input, docBuffer, num)
        if (indexHasFreq && decodeFreq) {
            for (i in 0 until num) {
                val hasUnitFreq = docBuffer[i] and 0x01L
                docBuffer[i] = docBuffer[i] ushr 1
                freqBuffer[i] = if (hasUnitFreq != 0L) 1L else input.readVInt().toLong() and 0xFFFFFFFFL
            }
        } else if (indexHasFreq) {
            for (i in 0 until num) {
                docBuffer[i] = docBuffer[i] ushr 1
            }
        }
    }
}
