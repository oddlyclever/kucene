package com.oddlyclever.kucene.compat.lucene.codecs.simpletext

import com.oddlyclever.kucene.store.BufferedChecksumIndexInput
import com.oddlyclever.kucene.store.ChecksumIndexInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput

internal object SimpleTextUtil {
    const val NEWLINE: Byte = 10
    const val ESCAPE: Byte = 92
    val CHECKSUM: ByteArray = "checksum ".encodeToByteArray()

    fun write(out: DataOutput, s: String) {
        val bytes = s.encodeToByteArray()
        write(out, bytes, 0, bytes.size)
    }

    fun write(out: DataOutput, bytes: ByteArray, offset: Int = 0, length: Int = bytes.size) {
        val end = offset + length
        for (i in offset until end) {
            val b = bytes[i]
            if (b == NEWLINE || b == ESCAPE) {
                out.writeByte(ESCAPE)
            }
            out.writeByte(b)
        }
    }

    fun writeNewline(out: DataOutput) {
        out.writeByte(NEWLINE)
    }

    fun writeLine(out: DataOutput, prefix: ByteArray, value: String) {
        write(out, prefix)
        write(out, value)
        writeNewline(out)
    }

    fun writeLine(out: DataOutput, prefix: ByteArray, value: ByteArray, offset: Int = 0, length: Int = value.size) {
        write(out, prefix)
        write(out, value, offset, length)
        writeNewline(out)
    }

    fun readLine(input: DataInput): ByteArray {
        var buf = ByteArray(64)
        var upto = 0
        while (true) {
            val b = input.readByte()
            val decoded = when (b) {
                ESCAPE -> input.readByte()
                NEWLINE -> return buf.copyOf(upto)
                else -> b
            }
            if (upto == buf.size) {
                buf = buf.copyOf(buf.size * 2)
            }
            buf[upto++] = decoded
        }
    }

    fun writeChecksum(out: IndexOutput) {
        val checksum = out.checksum.toString().padStart(20, '0')
        write(out, CHECKSUM)
        write(out, checksum)
        writeNewline(out)
    }

    fun checkFooter(input: ChecksumIndexInput) {
        val expectedChecksum = input.checksum.toString().padStart(20, '0')
        val line = readLine(input)
        if (!startsWith(line, CHECKSUM)) {
            throw CorruptIndexException("SimpleText failure: expected checksum line but got ${line.decodeToString()}")
        }
        val actualChecksum = stripPrefixString(line, CHECKSUM)
        if (expectedChecksum != actualChecksum) {
            throw CorruptIndexException("SimpleText checksum failure: $actualChecksum != $expectedChecksum")
        }
        if (input.length != input.filePointer) {
            throw CorruptIndexException("Unexpected trailing data at offset ${input.filePointer} (expected ${input.length})")
        }
    }

    fun checkFooterAtEnd(input: IndexInput, allowEmpty: Boolean = false) {
        val footerStartPos = input.length - (CHECKSUM.size + 21L)
        if (footerStartPos < 0L) {
            throw CorruptIndexException("SimpleText file truncated before checksum footer: length=${input.length}")
        }
        input.clone().use { clone ->
            clone.seek(0L)
            val checksumIn = BufferedChecksumIndexInput(clone)
            if (allowEmpty && footerStartPos == 0L) {
                checkFooter(checksumIn)
                return
            }
            while (true) {
                readLine(checksumIn)
                if (checksumIn.filePointer >= footerStartPos) {
                    if (checksumIn.filePointer != footerStartPos) {
                        throw CorruptIndexException(
                            "SimpleText failure: footer does not start at expected position " +
                                "current=${checksumIn.filePointer} vs expected=$footerStartPos",
                        )
                    }
                    checkFooter(checksumIn)
                    break
                }
            }
        }
    }

    fun startsWith(line: ByteArray, prefix: ByteArray): Boolean {
        if (line.size < prefix.size) return false
        for (i in prefix.indices) {
            if (line[i] != prefix[i]) return false
        }
        return true
    }

    fun contentEquals(a: ByteArray, b: ByteArray): Boolean = a.contentEquals(b)

    fun equalsAt(expected: ByteArray, line: ByteArray, offset: Int): Boolean {
        if (line.size - offset != expected.size) return false
        for (i in expected.indices) {
            if (line[offset + i] != expected[i]) return false
        }
        return true
    }

    fun requirePrefix(line: ByteArray, prefix: ByteArray, context: String = ""): ByteArray {
        if (!startsWith(line, prefix)) {
            val ctx = if (context.isEmpty()) "" else " ($context)"
            throw CorruptIndexException(
                "Expected prefix '${prefix.decodeToString()}'$ctx, got '${line.decodeToString()}'",
            )
        }
        return line
    }

    fun stripPrefixBytes(line: ByteArray, prefix: ByteArray): ByteArray {
        requirePrefix(line, prefix)
        return line.copyOfRange(prefix.size, line.size)
    }

    fun stripPrefixString(line: ByteArray, prefix: ByteArray): String {
        requirePrefix(line, prefix)
        return line.decodeToString(prefix.size, line.size)
    }

    /** Formats bytes identically to Apache Lucene's `BytesRef.toString()` (`[a ff 0 ...]`). */
    fun bytesToHexString(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): String {
        val sb = StringBuilder(2 + 3 * length)
        sb.append('[')
        val end = offset + length
        for (i in offset until end) {
            if (i > offset) sb.append(' ')
            sb.append((bytes[i].toInt() and 0xFF).toString(16))
        }
        sb.append(']')
        return sb.toString()
    }

    /** Inverse of [bytesToHexString], matching `SimpleTextUtil.fromBytesRefString`. */
    fun fromBytesRefString(s: String): ByteArray {
        require(s.length >= 2 && s.first() == '[' && s.last() == ']') {
            "String '$s' was not created from BytesRef.toString"
        }
        if (s.length == 2) return ByteArray(0)
        val parts = s.substring(1, s.length - 1).split(' ')
        return ByteArray(parts.size) { i -> parts[i].toInt(16).toByte() }
    }

    fun unsignedDeltaWidth(minValue: Long, maxValue: Long): Int =
        (maxValue.toULong() - minValue.toULong()).toString().length

    fun formatUnsignedDelta(value: Long, minValue: Long, width: Int): String =
        (value.toULong() - minValue.toULong()).toString().padStart(width, '0')

    fun parseUnsignedDelta(minValue: Long, encoded: String): Long =
        (minValue.toULong() + encoded.toULong()).toLong()
}
