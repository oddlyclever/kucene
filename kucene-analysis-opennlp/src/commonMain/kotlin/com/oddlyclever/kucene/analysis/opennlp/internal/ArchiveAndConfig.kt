package com.oddlyclever.kucene.analysis.opennlp.internal

/**
 * Pure-Kotlin reader for OpenNLP binary `.bin` ZIP archives (`STORED` and RFC 1951 `DEFLATE`),
 * Java `.properties` manifests, Modified UTF-8 binary model streams, and OpenNLP XML configs.
 */
internal object ZipArchive {
    private const val END_OF_CENTRAL_DIR_SIG = 0x06054B50
    private const val CENTRAL_DIR_HEADER_SIG = 0x02014B50
    private const val LOCAL_FILE_HEADER_SIG = 0x04034B50
    private const val METHOD_STORED = 0
    private const val METHOD_DEFLATE = 8

    /**
     * Extracts all regular entries from [zipBytes] keyed by entry name.
     *
     * @throws IllegalArgumentException if [zipBytes] is not a valid ZIP archive or uses an
     *   unsupported compression method.
     */
    fun readEntries(zipBytes: ByteArray): Map<String, ByteArray> {
        val eocdOffset = findEocdOffset(zipBytes)
        val totalEntries = u16(zipBytes, eocdOffset + 10)
        val centralDirOffset = u32(zipBytes, eocdOffset + 16).toInt()
        require(centralDirOffset in 0..zipBytes.size) {
            "Invalid ZIP central directory offset: $centralDirOffset"
        }

        val entries = LinkedHashMap<String, ByteArray>(totalEntries)
        var pos = centralDirOffset
        repeat(totalEntries) {
            require(pos + 46 <= zipBytes.size && i32(zipBytes, pos) == CENTRAL_DIR_HEADER_SIG) {
                "Corrupt ZIP central directory header at offset $pos"
            }
            val method = u16(zipBytes, pos + 10)
            val compressedSize = u32(zipBytes, pos + 20).toInt()
            val uncompressedSize = u32(zipBytes, pos + 24).toInt()
            val nameLen = u16(zipBytes, pos + 28)
            val extraLen = u16(zipBytes, pos + 30)
            val commentLen = u16(zipBytes, pos + 32)
            val localHeaderOffset = u32(zipBytes, pos + 42).toInt()
            val nameStart = pos + 46
            val name = zipBytes.decodeToString(nameStart, nameStart + nameLen)
            pos = nameStart + nameLen + extraLen + commentLen

            if (name.endsWith("/")) return@repeat

            require(
                localHeaderOffset + 30 <= zipBytes.size &&
                    i32(zipBytes, localHeaderOffset) == LOCAL_FILE_HEADER_SIG,
            ) {
                "Corrupt ZIP local file header for '$name' at offset $localHeaderOffset"
            }
            val localNameLen = u16(zipBytes, localHeaderOffset + 26)
            val localExtraLen = u16(zipBytes, localHeaderOffset + 28)
            val dataOffset = localHeaderOffset + 30 + localNameLen + localExtraLen
            require(compressedSize >= 0 && dataOffset + compressedSize <= zipBytes.size) {
                "Truncated ZIP payload for '$name'"
            }

            val content = when (method) {
                METHOD_STORED -> zipBytes.copyOfRange(dataOffset, dataOffset + compressedSize)
                METHOD_DEFLATE -> RawDeflate.inflate(zipBytes, dataOffset, compressedSize, uncompressedSize)
                else -> throw IllegalArgumentException(
                    "Unsupported ZIP compression method $method for entry '$name'",
                )
            }
            entries[name] = content
        }
        return entries
    }

    private fun findEocdOffset(bytes: ByteArray): Int {
        val minOffset = maxOf(0, bytes.size - 22 - 65535)
        for (i in bytes.size - 22 downTo minOffset) {
            if (i32(bytes, i) == END_OF_CENTRAL_DIR_SIG) {
                return i
            }
        }
        throw IllegalArgumentException("Not a valid ZIP archive: missing end-of-central-directory signature")
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun i32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun u32(bytes: ByteArray, offset: Int): Long = i32(bytes, offset).toLong() and 0xFFFFFFFFL
}

/** Internal RFC 1951 raw DEFLATE decoder for ZIP archives. */
internal object RawDeflate {
    private val LENGTH_BASE = intArrayOf(
        3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
        35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258,
    )
    private val LENGTH_EXTRA = intArrayOf(
        0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2,
        3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0,
    )
    private val DIST_BASE = intArrayOf(
        1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
        257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
    )
    private val DIST_EXTRA = intArrayOf(
        0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6,
        7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13,
    )
    private val CODE_LENGTH_ORDER = intArrayOf(
        16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15,
    )

    private val FIXED_TABLES: Pair<Huffman, Huffman> by lazy {
        val lit = IntArray(288)
        for (i in 0..143) lit[i] = 8
        for (i in 144..255) lit[i] = 9
        for (i in 256..279) lit[i] = 7
        for (i in 280..287) lit[i] = 8
        Huffman(lit) to Huffman(IntArray(32) { 5 })
    }

    fun inflate(src: ByteArray, offset: Int, length: Int, expectedSize: Int = length * 4): ByteArray {
        val input = BitReader(src, offset, offset + length)
        var out = ByteArray(maxOf(64, expectedSize))
        var n = 0
        fun ensure(extra: Int) {
            if (n + extra > out.size) {
                out = out.copyOf(maxOf(out.size * 2, n + extra))
            }
        }
        do {
            val last = input.bits(1) == 1
            when (val type = input.bits(2)) {
                0 -> {
                    input.alignToByte()
                    val len = input.bits(16)
                    val nlen = input.bits(16)
                    require(len == (nlen.inv() and 0xFFFF)) { "Invalid stored DEFLATE block length" }
                    ensure(len)
                    for (i in 0 until len) out[n++] = input.bits(8).toByte()
                }
                1, 2 -> {
                    val (litLen, dist) = if (type == 1) FIXED_TABLES else readDynamicTables(input)
                    while (true) {
                        val sym = litLen.decode(input)
                        if (sym < 256) {
                            ensure(1)
                            out[n++] = sym.toByte()
                        } else if (sym == 256) {
                            break
                        } else {
                            val li = sym - 257
                            require(li < 29) { "Invalid DEFLATE length symbol: $sym" }
                            val len = LENGTH_BASE[li] + input.bits(LENGTH_EXTRA[li])
                            val di = dist.decode(input)
                            require(di < 30) { "Invalid DEFLATE distance symbol: $di" }
                            val d = DIST_BASE[di] + input.bits(DIST_EXTRA[di])
                            require(d <= n) { "DEFLATE distance $d exceeds output buffer $n" }
                            ensure(len)
                            for (i in 0 until len) {
                                out[n] = out[n - d]
                                n++
                            }
                        }
                    }
                }
                else -> throw IllegalArgumentException("Invalid DEFLATE block type: $type")
            }
        } while (!last)
        return out.copyOf(n)
    }

    private fun readDynamicTables(input: BitReader): Pair<Huffman, Huffman> {
        val hlit = input.bits(5) + 257
        val hdist = input.bits(5) + 1
        val hclen = input.bits(4) + 4
        val clLens = IntArray(19)
        for (i in 0 until hclen) clLens[CODE_LENGTH_ORDER[i]] = input.bits(3)
        val clTree = Huffman(clLens)

        val lengths = IntArray(hlit + hdist)
        var i = 0
        while (i < lengths.size) {
            val sym = clTree.decode(input)
            if (sym < 16) {
                lengths[i++] = sym
            } else {
                val repVal = if (sym == 16) {
                    require(i > 0) { "DEFLATE repeat code 16 at start of table" }
                    lengths[i - 1]
                } else {
                    0
                }
                val repeat = when (sym) {
                    16 -> 3 + input.bits(2)
                    17 -> 3 + input.bits(3)
                    else -> 11 + input.bits(7)
                }
                require(i + repeat <= lengths.size) { "DEFLATE code length overflow" }
                repeat(repeat) { lengths[i++] = repVal }
            }
        }
        return Huffman(lengths.copyOfRange(0, hlit)) to Huffman(lengths.copyOfRange(hlit, hlit + hdist))
    }

    private class Huffman(lengths: IntArray) {
        private val count = IntArray(16)
        private val symbols = IntArray(lengths.size)

        init {
            for (len in lengths) if (len > 0) count[len]++
            val offs = IntArray(16)
            var left = 1
            for (len in 1..15) {
                left = (left shl 1) - count[len]
                require(left >= 0) { "Oversubscribed Huffman code table" }
                offs[len] = offs[len - 1] + count[len - 1]
            }
            for (sym in lengths.indices) {
                val len = lengths[sym]
                if (len != 0) symbols[offs[len]++] = sym
            }
        }

        fun decode(input: BitReader): Int {
            var code = 0
            var first = 0
            var index = 0
            for (len in 1..15) {
                code = code or input.bits(1)
                val c = count[len]
                if (code - c < first) return symbols[index + (code - first)]
                index += c
                first += c
                first = first shl 1
                code = code shl 1
            }
            throw IllegalArgumentException("Invalid Huffman symbol in DEFLATE stream")
        }
    }

    private class BitReader(private val src: ByteArray, private var pos: Int, private val end: Int) {
        private var bitBuf = 0
        private var bitCount = 0

        fun bits(n: Int): Int {
            while (bitCount < n) {
                require(pos < end) { "Unexpected end of DEFLATE stream" }
                bitBuf = bitBuf or ((src[pos++].toInt() and 0xFF) shl bitCount)
                bitCount += 8
            }
            val result = bitBuf and ((1 shl n) - 1)
            bitBuf = bitBuf ushr n
            bitCount -= n
            return result
        }

        fun alignToByte() {
            val drop = bitCount and 7
            bitBuf = bitBuf ushr drop
            bitCount -= drop
        }
    }
}

/** Big-endian Java `DataInput` reader supporting Modified UTF-8 strings. */
internal class BinaryDataReader(private val bytes: ByteArray) {
    private var pos = 0

    fun readInt(): Int {
        require(pos + 4 <= bytes.size) { "Unexpected EOF reading Int at $pos" }
        val v = ((bytes[pos].toInt() and 0xFF) shl 24) or
            ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
            ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
            (bytes[pos + 3].toInt() and 0xFF)
        pos += 4
        return v
    }

    fun readDouble(): Double {
        require(pos + 8 <= bytes.size) { "Unexpected EOF reading Double at $pos" }
        var bits = 0L
        for (i in 0 until 8) {
            bits = (bits shl 8) or (bytes[pos + i].toLong() and 0xFFL)
        }
        pos += 8
        return Double.fromBits(bits)
    }

    fun readUnsignedShort(): Int {
        require(pos + 2 <= bytes.size) { "Unexpected EOF reading unsigned short at $pos" }
        val v = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
        pos += 2
        return v
    }

    fun readUTF(): String {
        val utfLen = readUnsignedShort()
        require(pos + utfLen <= bytes.size) { "Unexpected EOF reading UTF string of length $utfLen at $pos" }
        val end = pos + utfLen
        val chars = CharArray(utfLen)
        var outLen = 0
        var p = pos
        while (p < end) {
            val c = bytes[p].toInt() and 0xFF
            when (c shr 4) {
                in 0..7 -> {
                    p++
                    chars[outLen++] = c.toChar()
                }
                12, 13 -> {
                    require(p + 1 < end) { "Malformed Modified UTF-8 2-byte sequence" }
                    val c2 = bytes[p + 1].toInt() and 0xFF
                    require((c2 and 0xC0) == 0x80) { "Malformed Modified UTF-8 continuation byte" }
                    p += 2
                    chars[outLen++] = (((c and 0x1F) shl 6) or (c2 and 0x3F)).toChar()
                }
                14 -> {
                    require(p + 2 < end) { "Malformed Modified UTF-8 3-byte sequence" }
                    val c2 = bytes[p + 1].toInt() and 0xFF
                    val c3 = bytes[p + 2].toInt() and 0xFF
                    require((c2 and 0xC0) == 0x80 && (c3 and 0xC0) == 0x80) {
                        "Malformed Modified UTF-8 3-byte continuation"
                    }
                    p += 3
                    chars[outLen++] = (((c and 0x0F) shl 12) or ((c2 and 0x3F) shl 6) or (c3 and 0x3F)).toChar()
                }
                else -> throw IllegalArgumentException("Malformed Modified UTF-8 byte: $c")
            }
        }
        pos = end
        return chars.concatToString(0, outLen)
    }
}

/** Parser for Java `.properties` manifest files embedded in OpenNLP `.bin` archives. */
internal object PropertiesParser {
    fun parse(text: String): Map<String, String> {
        val rawLines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val logicalLines = ArrayList<String>(rawLines.size)
        val acc = StringBuilder()
        var continuing = false
        for (rawLine in rawLines) {
            val trimmedStart = if (continuing) rawLine.trimStart() else rawLine
            if (!continuing) {
                val leadTrimmed = rawLine.trimStart()
                if (leadTrimmed.isEmpty() || leadTrimmed[0] == '#' || leadTrimmed[0] == '!') {
                    continue
                }
            }
            var backslashes = 0
            var idx = trimmedStart.length - 1
            while (idx >= 0 && trimmedStart[idx] == '\\') {
                backslashes++
                idx--
            }
            val hasContinuation = (backslashes % 2) == 1
            if (hasContinuation) {
                acc.append(trimmedStart, 0, trimmedStart.length - 1)
                continuing = true
            } else {
                acc.append(trimmedStart)
                logicalLines.add(acc.toString())
                acc.clear()
                continuing = false
            }
        }
        if (acc.isNotEmpty()) logicalLines.add(acc.toString())

        val props = LinkedHashMap<String, String>()
        for (line in logicalLines) {
            var i = 0
            while (i < line.length && line[i].isWhitespace()) i++
            if (i >= line.length) continue
            val keyBuf = StringBuilder()
            while (i < line.length) {
                val ch = line[i]
                if (ch == '\\') {
                    val next = decodeEscape(line, i + 1)
                    keyBuf.append(next.first)
                    i = next.second
                } else if (ch == '=' || ch == ':' || ch.isWhitespace()) {
                    break
                } else {
                    keyBuf.append(ch)
                    i++
                }
            }
            while (i < line.length && line[i].isWhitespace()) i++
            if (i < line.length && (line[i] == '=' || line[i] == ':')) {
                i++
                while (i < line.length && line[i].isWhitespace()) i++
            }
            val valBuf = StringBuilder()
            while (i < line.length) {
                val ch = line[i]
                if (ch == '\\') {
                    val next = decodeEscape(line, i + 1)
                    valBuf.append(next.first)
                    i = next.second
                } else {
                    valBuf.append(ch)
                    i++
                }
            }
            props[keyBuf.toString()] = valBuf.toString()
        }
        return props
    }

    private fun decodeEscape(s: String, idx: Int): Pair<Char, Int> {
        if (idx >= s.length) return '\\' to idx
        return when (val c = s[idx]) {
            't' -> '\t' to (idx + 1)
            'n' -> '\n' to (idx + 1)
            'r' -> '\r' to (idx + 1)
            'f' -> '\u000C' to (idx + 1)
            'u' -> {
                if (idx + 5 <= s.length) {
                    val hex = s.substring(idx + 1, idx + 5).toIntOrNull(16)
                    if (hex != null) return hex.toChar() to (idx + 5)
                }
                'u' to (idx + 1)
            }
            else -> c to (idx + 1)
        }
    }
}

/** Minimal XML element tree for OpenNLP `generator.featuregen`, `<dictionary>`, and `<tagdict>` entries. */
internal data class XmlElement(
    val name: String,
    val attributes: Map<String, String>,
    val text: String,
    val children: List<XmlElement>,
)

internal object MiniXmlParser {
    fun parse(xml: String): XmlElement {
        val cleaned = stripNoise(xml)
        val parser = Cursor(cleaned)
        parser.skipWhitespace()
        return parser.readElement()
    }

    private fun stripNoise(xml: String): String {
        val sb = StringBuilder(xml.length)
        var i = 0
        while (i < xml.length) {
            if (xml.startsWith("<!--", i)) {
                val end = xml.indexOf("-->", i + 4)
                i = if (end < 0) xml.length else end + 3
            } else if (xml.startsWith("<?", i)) {
                val end = xml.indexOf("?>", i + 2)
                i = if (end < 0) xml.length else end + 2
            } else {
                sb.append(xml[i++])
            }
        }
        return sb.toString()
    }

    private class Cursor(private val s: String) {
        private var pos = 0

        fun skipWhitespace() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun readElement(): XmlElement {
            require(pos < s.length && s[pos] == '<') { "Expected '<' at XML offset $pos" }
            pos++
            val tagName = readName()
            val attrs = LinkedHashMap<String, String>()
            while (pos < s.length) {
                skipWhitespace()
                if (s.startsWith("/>", pos)) {
                    pos += 2
                    return XmlElement(tagName, attrs, "", emptyList())
                }
                if (s[pos] == '>') {
                    pos++
                    break
                }
                val attrName = readName()
                skipWhitespace()
                require(pos < s.length && s[pos] == '=') { "Expected '=' after XML attribute '$attrName'" }
                pos++
                skipWhitespace()
                val quote = s[pos++]
                require(quote == '"' || quote == '\'') { "Expected quote for XML attribute '$attrName'" }
                val valStart = pos
                while (pos < s.length && s[pos] != quote) pos++
                require(pos < s.length) { "Unterminated XML attribute '$attrName'" }
                attrs[attrName] = unescape(s.substring(valStart, pos))
                pos++
            }

            val children = ArrayList<XmlElement>()
            val textBuf = StringBuilder()
            while (pos < s.length) {
                if (s.startsWith("</", pos)) {
                    pos += 2
                    val closeName = readName()
                    require(closeName == tagName) { "Mismatched closing tag </$closeName> for <$tagName>" }
                    skipWhitespace()
                    require(pos < s.length && s[pos] == '>') { "Expected '>' closing </$tagName>" }
                    pos++
                    return XmlElement(tagName, attrs, unescape(textBuf.toString()).trim(), children)
                } else if (s[pos] == '<') {
                    children.add(readElement())
                } else {
                    textBuf.append(s[pos++])
                }
            }
            throw IllegalArgumentException("Unclosed XML tag <$tagName>")
        }

        private fun readName(): String {
            val start = pos
            while (pos < s.length && !s[pos].isWhitespace() && s[pos] != '>' && s[pos] != '/' && s[pos] != '=') {
                pos++
            }
            require(pos > start) { "Expected XML identifier at offset $pos" }
            return s.substring(start, pos)
        }

        private fun unescape(raw: String): String {
            if ('&' !in raw) return raw
            return raw
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&amp;", "&")
        }
    }
}
