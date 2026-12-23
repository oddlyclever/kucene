package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.store.ChecksumIndexInput
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.RandomAccessInput

/**
 * Reads files written by Lucene 8.x and earlier, whose fixed-width integers are big-endian, like Lucene's
 * `org.apache.lucene.backward_codecs.store.EndiannessReverserUtil`. Codec headers and footers are big-endian in
 * every Lucene version and are read the same way through these inputs.
 */
public object EndiannessReverserUtil {
    /** Opens [name] in [dir] for reading big-endian fixed-width values. */
    public fun openInput(dir: Directory, name: String): IndexInput = EndiannessReverserIndexInput(dir.openInput(name))

    /** Opens [name] in [dir] for checksummed reading of big-endian fixed-width values. */
    public fun openChecksumInput(dir: Directory, name: String): ChecksumIndexInput =
        EndiannessReverserChecksumIndexInput(dir.openInput(name))

    /** Wraps [input] so its fixed-width reads are big-endian. */
    public fun wrap(input: IndexInput): IndexInput = EndiannessReverserIndexInput(input)

    /** Wraps [input] so its positional fixed-width reads are big-endian. */
    public fun wrap(input: RandomAccessInput): RandomAccessInput = EndiannessReverserRandomAccessInput(input)
}

internal class EndiannessReverserIndexInput(private val inner: IndexInput) : IndexInput(inner.resourceDescription) {
    override val length: Long get() = inner.length
    override val filePointer: Long get() = inner.filePointer

    override fun readByte(): Byte = inner.readByte()

    override fun readBytes(dest: ByteArray, offset: Int, length: Int) = inner.readBytes(dest, offset, length)

    override fun readShort(): Short = reverse(inner.readShort())

    override fun readInt(): Int = reverse(inner.readInt())

    override fun readLong(): Long = reverse(inner.readLong())

    override fun readInts(dst: IntArray, offset: Int, length: Int) {
        for (i in offset until offset + length) dst[i] = readInt()
    }

    override fun readLongs(dst: LongArray, offset: Int, length: Int) {
        for (i in offset until offset + length) dst[i] = readLong()
    }

    override fun readFloats(dst: FloatArray, offset: Int, length: Int) {
        for (i in offset until offset + length) dst[i] = Float.fromBits(readInt())
    }

    override fun seek(pos: Long) = inner.seek(pos)

    override fun skipBytes(numBytes: Long) = inner.skipBytes(numBytes)

    override fun clone(): IndexInput = EndiannessReverserIndexInput(inner.clone())

    override fun slice(sliceDescription: String, offset: Long, length: Long): IndexInput =
        EndiannessReverserIndexInput(inner.slice(sliceDescription, offset, length))

    override fun randomAccessSlice(offset: Long, length: Long): RandomAccessInput =
        EndiannessReverserRandomAccessInput(inner.randomAccessSlice(offset, length))

    override fun close() = inner.close()
}

internal class EndiannessReverserChecksumIndexInput(inner: IndexInput) : ChecksumIndexInput(inner) {
    // Composed from single bytes so the running checksum sees every byte and no virtual call reverses twice.
    override fun readShort(): Short = (((readByte().toInt() and 0xFF) shl 8) or (readByte().toInt() and 0xFF)).toShort()

    override fun readInt(): Int =
        ((readByte().toInt() and 0xFF) shl 24) or ((readByte().toInt() and 0xFF) shl 16) or
            ((readByte().toInt() and 0xFF) shl 8) or (readByte().toInt() and 0xFF)

    override fun readLong(): Long = (readInt().toLong() shl 32) or (readInt().toLong() and 0xFFFFFFFFL)

    override fun readInts(dst: IntArray, offset: Int, length: Int) {
        for (i in offset until offset + length) dst[i] = readInt()
    }

    override fun readLongs(dst: LongArray, offset: Int, length: Int) {
        for (i in offset until offset + length) dst[i] = readLong()
    }

    override fun readFloats(dst: FloatArray, offset: Int, length: Int) {
        for (i in offset until offset + length) dst[i] = Float.fromBits(readInt())
    }
}

/** A [DataInput] over [inner] whose fixed-width reads are big-endian, like Lucene's `EndiannessReverserDataInput`. */
public class BigEndianDataInput(private val inner: DataInput) : DataInput() {
    override fun readByte(): Byte = inner.readByte()

    override fun readBytes(dest: ByteArray, offset: Int, length: Int): Unit = inner.readBytes(dest, offset, length)

    override fun readShort(): Short = (((readByte().toInt() and 0xFF) shl 8) or (readByte().toInt() and 0xFF)).toShort()

    override fun readInt(): Int =
        ((readByte().toInt() and 0xFF) shl 24) or ((readByte().toInt() and 0xFF) shl 16) or
            ((readByte().toInt() and 0xFF) shl 8) or (readByte().toInt() and 0xFF)

    override fun readLong(): Long = (readInt().toLong() shl 32) or (readInt().toLong() and 0xFFFFFFFFL)

    override fun skipBytes(numBytes: Long): Unit = inner.skipBytes(numBytes)
}

internal class EndiannessReverserRandomAccessInput(private val inner: RandomAccessInput) : RandomAccessInput {
    override val length: Long get() = inner.length

    override fun readByte(pos: Long): Byte = inner.readByte(pos)

    override fun readBytes(pos: Long, bytes: ByteArray, offset: Int, length: Int) = inner.readBytes(pos, bytes, offset, length)

    override fun readShort(pos: Long): Short = reverse(inner.readShort(pos))

    override fun readInt(pos: Long): Int = reverse(inner.readInt(pos))

    override fun readLong(pos: Long): Long = reverse(inner.readLong(pos))
}

private fun reverse(v: Short): Short {
    val i = v.toInt()
    return (((i and 0xFF) shl 8) or ((i ushr 8) and 0xFF)).toShort()
}

private fun reverse(v: Int): Int =
    ((v and 0xFF) shl 24) or ((v and 0xFF00) shl 8) or ((v ushr 8) and 0xFF00) or (v ushr 24)

private fun reverse(v: Long): Long {
    var x = v
    var r = 0L
    repeat(8) {
        r = (r shl 8) or (x and 0xFFL)
        x = x ushr 8
    }
    return r
}
