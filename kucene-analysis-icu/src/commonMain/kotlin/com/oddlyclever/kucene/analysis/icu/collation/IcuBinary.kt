package com.oddlyclever.kucene.analysis.icu.collation

/** A cursor over ICU binary data, like the `java.nio.ByteBuffer` ICU4J reads its data through. */
internal class IcuByteReader(private val bytes: ByteArray, var position: Int = 0, var bigEndian: Boolean = true) {
    val remaining: Int get() = bytes.size - position

    fun get(): Byte = bytes[position++]

    fun getChar(): Char {
        val a = bytes[position].toInt() and 0xff
        val b = bytes[position + 1].toInt() and 0xff
        position += 2
        return (if (bigEndian) (a shl 8) or b else (b shl 8) or a).toChar()
    }

    fun getInt(): Int {
        val b0 = bytes[position].toInt() and 0xff
        val b1 = bytes[position + 1].toInt() and 0xff
        val b2 = bytes[position + 2].toInt() and 0xff
        val b3 = bytes[position + 3].toInt() and 0xff
        position += 4
        return if (bigEndian) (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3 else (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
    }

    fun getLong(): Long {
        val hiFirst = getInt().toLong() and 0xffffffffL
        val second = getInt().toLong() and 0xffffffffL
        return if (bigEndian) (hiFirst shl 32) or second else (second shl 32) or hiFirst
    }

    fun skip(n: Int) {
        position += n
    }

    fun getChars(n: Int, skipBytes: Int): CharArray = CharArray(n) { getChar() }.also { skip(skipBytes) }

    fun getInts(n: Int, skipBytes: Int): IntArray = IntArray(n) { getInt() }.also { skip(skipBytes) }

    fun getLongs(n: Int, skipBytes: Int): LongArray = LongArray(n) { getLong() }.also { skip(skipBytes) }

    fun getString(n: Int, skipBytes: Int): String = getChars(n, skipBytes).concatToString()

    /**
     * Reads ICU's data header, like `ICUBinary.readHeader`: checks the magic bytes and [dataFormat], switches to the
     * data's byte order, skips the header and returns the data version as `major<<24 | minor<<16 | ...`.
     *
     * @throws IllegalArgumentException if the bytes are not ICU data of that format.
     */
    fun readHeader(dataFormat: Int): IntArray {
        val start = position
        require(remaining >= 24 && (bytes[start + 2].toInt() and 0xff) == 0xda && (bytes[start + 3].toInt() and 0xff) == 0x27) { "Not ICU data" }
        bigEndian = bytes[start + 8].toInt() != 0
        val headerSize = getChar().code
        val format = ((bytes[start + 12].toInt() and 0xff) shl 24) or ((bytes[start + 13].toInt() and 0xff) shl 16) or
            ((bytes[start + 14].toInt() and 0xff) shl 8) or (bytes[start + 15].toInt() and 0xff)
        require(format == dataFormat) { "ICU data format ${format.toString(16)} is not ${dataFormat.toString(16)}" }
        val formatVersion = IntArray(4) { bytes[start + 16 + it].toInt() and 0xff }
        val dataVersion = IntArray(4) { bytes[start + 20 + it].toInt() and 0xff }
        position = start + headerSize
        return formatVersion + dataVersion
    }
}

/** A read-only 32-bit `UTrie2`, ported from ICU4J 77.1's `Trie2_32` (lookup only). */
internal class Trie2_32 private constructor(
    private val index: CharArray,
    private val data32: IntArray,
    private val highStart: Int,
    private val highValueIndex: Int,
    private val errorValue: Int,
    val serializedLength: Int,
) : CollationTrie {
    override fun get(codePoint: Int): Int {
        if (codePoint >= 0) {
            if (codePoint < 0xd800 || (codePoint in 0xdc00..0xffff)) {
                var ix = index[codePoint shr SHIFT_2].code
                ix = (ix shl INDEX_SHIFT) + (codePoint and DATA_MASK)
                return data32[ix]
            }
            if (codePoint <= 0xffff) {
                var ix = index[LSCP_INDEX_2_OFFSET + ((codePoint - 0xd800) shr SHIFT_2)].code
                ix = (ix shl INDEX_SHIFT) + (codePoint and DATA_MASK)
                return data32[ix]
            }
            if (codePoint < highStart) {
                var ix = (INDEX_1_OFFSET - OMITTED_BMP_INDEX_1_LENGTH) + (codePoint shr SHIFT_1)
                ix = index[ix].code
                ix += (codePoint shr SHIFT_2) and INDEX_2_MASK
                ix = index[ix].code
                ix = (ix shl INDEX_SHIFT) + (codePoint and DATA_MASK)
                return data32[ix]
            }
            if (codePoint <= 0x10ffff) return data32[highValueIndex]
        }
        return errorValue
    }

    /** The value for a lead surrogate code unit, not the code point. */
    override fun getFromU16SingleLead(codeUnit: Char): Int {
        var ix = index[codeUnit.code shr SHIFT_2].code
        ix = (ix shl INDEX_SHIFT) + (codeUnit.code and DATA_MASK)
        return data32[ix]
    }

    companion object {
        private const val SHIFT_1 = 6 + 5
        private const val SHIFT_2 = 5
        private const val SHIFT_1_2 = SHIFT_1 - SHIFT_2
        private const val OMITTED_BMP_INDEX_1_LENGTH = 0x10000 shr SHIFT_1
        private const val INDEX_2_BLOCK_LENGTH = 1 shl SHIFT_1_2
        private const val INDEX_2_MASK = INDEX_2_BLOCK_LENGTH - 1
        private const val DATA_BLOCK_LENGTH = 1 shl SHIFT_2
        private const val DATA_MASK = DATA_BLOCK_LENGTH - 1
        private const val INDEX_SHIFT = 2
        private const val DATA_GRANULARITY = 1 shl INDEX_SHIFT
        private const val LSCP_INDEX_2_OFFSET = 0x10000 shr SHIFT_2
        private const val LSCP_INDEX_2_LENGTH = 0x400 shr SHIFT_2
        private const val INDEX_2_BMP_LENGTH = LSCP_INDEX_2_OFFSET + LSCP_INDEX_2_LENGTH
        private const val UTF8_2B_INDEX_2_LENGTH = 0x800 shr 6
        private const val INDEX_1_OFFSET = INDEX_2_BMP_LENGTH + UTF8_2B_INDEX_2_LENGTH
        private const val BAD_UTF8_DATA_OFFSET = 0x80

        /**
         * Reads a serialized 32-bit trie at the reader's position and advances past it.
         *
         * @throws IllegalArgumentException if the data is not a 32-bit `UTrie2`.
         */
        fun createFromSerialized(reader: IcuByteReader): Trie2_32 {
            val outer = reader.bigEndian
            val signature = reader.getInt()
            when (signature) {
                0x54726932 -> Unit
                0x32697254 -> reader.bigEndian = !reader.bigEndian
                else -> throw IllegalArgumentException("Buffer does not contain a serialized UTrie2")
            }
            try {
                val options = reader.getChar().code
                val indexLength = reader.getChar().code
                val shiftedDataLength = reader.getChar().code
                reader.getChar() // index2NullOffset
                val dataNullOffset = reader.getChar().code
                val shiftedHighStart = reader.getChar().code
                require((options and 0xf) == 1) { "Not a 32-bit UTrie2" }
                val dataLength = shiftedDataLength shl INDEX_SHIFT
                val index = reader.getChars(indexLength, 0)
                val data32 = reader.getInts(dataLength, 0)
                return Trie2_32(
                    index, data32, shiftedHighStart shl SHIFT_1, dataLength - DATA_GRANULARITY, data32[BAD_UTF8_DATA_OFFSET],
                    16 + indexLength * 2 + dataLength * 4,
                )
            } finally {
                reader.bigEndian = outer
            }
        }
    }
}
