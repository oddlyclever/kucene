package com.oddlyclever.kucene.analysis

/**
 * Big-endian binary reader supporting Java `DataInput` primitives (including Modified UTF-8)
 * in pure Kotlin Multiplatform code for loading compiled Stempel stemmer tables.
 */
internal class StempelDataReader(private val bytes: ByteArray) {
    private var pos: Int = 0

    fun readBoolean(): Boolean = readUnsignedByte() != 0

    fun readChar(): Char {
        val b1 = readUnsignedByte()
        val b2 = readUnsignedByte()
        return Char((b1 shl 8) or b2)
    }

    fun readInt(): Int {
        val b1 = readUnsignedByte()
        val b2 = readUnsignedByte()
        val b3 = readUnsignedByte()
        val b4 = readUnsignedByte()
        return (b1 shl 24) or (b2 shl 16) or (b3 shl 8) or b4
    }

    fun readUnsignedShort(): Int {
        val b1 = readUnsignedByte()
        val b2 = readUnsignedByte()
        return (b1 shl 8) or b2
    }

    fun readUTF(): String {
        val utfLen = readUnsignedShort()
        val end = pos + utfLen
        require(end <= bytes.size) { "Unexpected EOF while reading Modified UTF-8 string" }
        val chars = StringBuilder(utfLen)
        while (pos < end) {
            val c = bytes[pos++].toInt() and 0xFF
            when {
                c and 0x80 == 0 -> chars.append(Char(c))
                c shr 5 == 0b110 -> {
                    require(pos < end) { "Malformed Modified UTF-8 sequence" }
                    val c2 = bytes[pos++].toInt() and 0xFF
                    require(c2 and 0xC0 == 0x80) { "Malformed Modified UTF-8 byte" }
                    chars.append(Char(((c and 0x1F) shl 6) or (c2 and 0x3F)))
                }
                c shr 4 == 0b1110 -> {
                    require(pos + 1 < end) { "Malformed Modified UTF-8 sequence" }
                    val c2 = bytes[pos++].toInt() and 0xFF
                    val c3 = bytes[pos++].toInt() and 0xFF
                    require((c2 and 0xC0 == 0x80) && (c3 and 0xC0 == 0x80)) { "Malformed Modified UTF-8 byte" }
                    chars.append(Char(((c and 0x0F) shl 12) or ((c2 and 0x3F) shl 6) or (c3 and 0x3F)))
                }
                else -> throw IllegalArgumentException("Malformed Modified UTF-8 lead byte: $c")
            }
        }
        return chars.toString()
    }

    private fun readUnsignedByte(): Int {
        require(pos < bytes.size) { "Unexpected EOF while reading Stempel table at offset $pos" }
        return bytes[pos++].toInt() and 0xFF
    }
}

/**
 * Big-endian binary writer supporting Java `DataOutput` primitives (including Modified UTF-8)
 * in pure Kotlin Multiplatform code for serializing compiled Stempel stemmer tables.
 */
public class StempelDataWriter(initialCapacity: Int = 256) {
    private var buf = ByteArray(initialCapacity)
    private var size: Int = 0

    /** Writes a single-byte boolean flag (`1` for `true`, `0` for `false`). */
    public fun writeBoolean(v: Boolean) {
        writeByte(if (v) 1 else 0)
    }

    /** Writes a 16-bit big-endian UTF-16 [Char]. */
    public fun writeChar(c: Char) {
        val code = c.code
        writeByte((code ushr 8) and 0xFF)
        writeByte(code and 0xFF)
    }

    /** Writes a 32-bit big-endian [Int]. */
    public fun writeInt(v: Int) {
        writeByte((v ushr 24) and 0xFF)
        writeByte((v ushr 16) and 0xFF)
        writeByte((v ushr 8) and 0xFF)
        writeByte(v and 0xFF)
    }

    /** Writes [s] prefixed by its 16-bit Modified UTF-8 byte length. */
    public fun writeUTF(s: String) {
        var utfLen = 0
        for (i in 0 until s.length) {
            val c = s[i].code
            utfLen += when {
                c in 0x0001..0x007F -> 1
                c > 0x07FF -> 3
                else -> 2
            }
        }
        require(utfLen <= 65535) { "Encoded Modified UTF-8 string too long: $utfLen bytes" }
        writeByte((utfLen ushr 8) and 0xFF)
        writeByte(utfLen and 0xFF)
        for (i in 0 until s.length) {
            val c = s[i].code
            when {
                c in 0x0001..0x007F -> writeByte(c)
                c > 0x07FF -> {
                    writeByte(0xE0 or ((c ushr 12) and 0x0F))
                    writeByte(0x80 or ((c ushr 6) and 0x3F))
                    writeByte(0x80 or (c and 0x3F))
                }
                else -> {
                    writeByte(0xC0 or ((c ushr 6) and 0x1F))
                    writeByte(0x80 or (c and 0x3F))
                }
            }
        }
    }

    /** Returns a copy of the encoded bytes written so far. */
    public fun toByteArray(): ByteArray = buf.copyOf(size)

    private fun writeByte(b: Int) {
        if (size == buf.size) {
            buf = buf.copyOf(buf.size * 2)
        }
        buf[size++] = b.toByte()
    }
}

/**
 * Computes and applies reverse edit-patch scripts (`-`, `D`, `I`, `R`) transforming an inflected
 * word into its stem, matching Apache Lucene `lucene-analysis-stempel`'s `Diff`.
 *
 * Commands are pairs `(op, arg)` applied right-to-left from the end of a word where count arguments
 * are encoded relative to `'a' - 1` (`'a'` = 1, `'b'` = 2, ...).
 */
public class StempelDiff(
    private val insertCost: Int = 1,
    private val deleteCost: Int = 1,
    private val replaceCost: Int = 1,
    private val noopCost: Int = 0,
) {
    private var sizex: Int = 0
    private var sizey: Int = 0
    private var net: Array<IntArray> = emptyArray()
    private var way: Array<IntArray> = emptyArray()

    /**
     * Generates a reverse edit-patch string that transforms word [a] into stem [b].
     */
    public fun exec(a: String, b: String): String {
        val go = IntArray(4)
        val xOp = 1
        val yOp = 2
        val rOp = 3
        val dOp = 0

        val maxx = a.length + 1
        val maxy = b.length + 1
        if (maxx >= sizex || maxy >= sizey) {
            sizex = maxx + 8
            sizey = maxy + 8
            net = Array(sizex) { IntArray(sizey) }
            way = Array(sizex) { IntArray(sizey) }
        }

        for (x in 0 until maxx) {
            for (y in 0 until maxy) {
                net[x][y] = 0
            }
        }
        for (x in 1 until maxx) {
            net[x][0] = x
            way[x][0] = xOp
        }
        for (y in 1 until maxy) {
            net[0][y] = y
            way[0][y] = yOp
        }

        for (x in 1 until maxx) {
            for (y in 1 until maxy) {
                go[xOp] = net[x - 1][y] + deleteCost
                go[yOp] = net[x][y - 1] + insertCost
                go[rOp] = net[x - 1][y - 1] + replaceCost
                go[dOp] = net[x - 1][y - 1] + if (a[x - 1] == b[y - 1]) noopCost else 100
                var min = dOp
                if (go[min] >= go[xOp]) min = xOp
                if (go[min] > go[yOp]) min = yOp
                if (go[min] > go[rOp]) min = rOp
                way[x][y] = min
                net[x][y] = go[min].toShort().toInt()
            }
        }

        val result = StringBuilder()
        val base = Char('a'.code - 1)
        var deletes = base
        var equals = base
        var x = maxx - 1
        var y = maxy - 1
        while (x + y != 0) {
            when (way[x][y]) {
                xOp -> {
                    if (equals != base) {
                        result.append('-').append(equals)
                        equals = base
                    }
                    deletes = Char(deletes.code + 1)
                    x--
                }
                yOp -> {
                    if (deletes != base) {
                        result.append('D').append(deletes)
                        deletes = base
                    }
                    if (equals != base) {
                        result.append('-').append(equals)
                        equals = base
                    }
                    result.append('I')
                    result.append(b[--y])
                }
                rOp -> {
                    if (deletes != base) {
                        result.append('D').append(deletes)
                        deletes = base
                    }
                    if (equals != base) {
                        result.append('-').append(equals)
                        equals = base
                    }
                    result.append('R')
                    result.append(b[--y])
                    x--
                }
                dOp -> {
                    if (deletes != base) {
                        result.append('D').append(deletes)
                        deletes = base
                    }
                    equals = Char(equals.code + 1)
                    x--
                    y--
                }
            }
        }
        if (deletes != base) {
            result.append('D').append(deletes)
        }
        return result.toString()
    }

    public companion object {
        /**
         * Applies a Stempel patch string [diff] in place to [dest], working from the end of [dest].
         */
        public fun apply(dest: StringBuilder, diff: CharSequence?) {
            if (diff == null) return
            try {
                var pos = dest.length - 1
                if (pos < 0) return
                val count = diff.length / 2
                for (i in 0 until count) {
                    val cmd = diff[2 * i]
                    val param = diff[2 * i + 1]
                    val parNum = param.code - 'a'.code + 1
                    when (cmd) {
                        '-' -> pos = pos - parNum + 1
                        'R' -> dest[pos] = param
                        'D' -> {
                            val o = pos
                            pos -= parNum - 1
                            dest.deleteRange(pos, o + 1)
                        }
                        'I' -> {
                            pos += 1
                            dest.insert(pos, param)
                        }
                    }
                    pos--
                }
            } catch (_: IndexOutOfBoundsException) {
                // Match Lucene Diff.apply behavior when a generalized rule out-of-bounds a word.
            }
        }
    }
}

/**
 * Transition cell inside a [StempelRow] of a [StempelTrie].
 */
public class StempelCell(
    public var ref: Int = -1,
    public var cmd: Int = -1,
    public var cnt: Int = 0,
    public var skip: Int = 0,
) {
    /** Copy constructor creating a shallow copy of [other]. */
    public constructor(other: StempelCell) : this(other.ref, other.cmd, other.cnt, other.skip)

    override fun toString(): String = "ref($ref)cmd($cmd)cnt($cnt)skp($skip)"
}

/**
 * Sparse character-indexed row in the matrix representation of a [StempelTrie].
 */
public open class StempelRow {
    internal val cells: MutableMap<Char, StempelCell> = LinkedHashMap()
    internal var uniformCnt: Int = 0
    internal var uniformSkip: Int = 0

    /** Creates an empty row. */
    public constructor()

    /** Creates a row sharing the cell map structure of [old]. */
    public constructor(old: StempelRow) {
        cells.putAll(old.cells)
    }

    /** Associates transition character [way] with command index [cmd]. */
    public fun setCmd(way: Char, cmd: Int) {
        val c = at(way)
        if (c == null) {
            cells[way] = StempelCell(cmd = cmd, cnt = if (cmd >= 0) 1 else 0)
        } else {
            c.cmd = cmd
            c.cnt = if (cmd >= 0) 1 else 0
        }
    }

    /** Associates transition character [way] with child row index [ref]. */
    public fun setRef(way: Char, ref: Int) {
        val c = at(way)
        if (c == null) {
            cells[way] = StempelCell(ref = ref)
        } else {
            c.ref = ref
        }
    }

    /** Returns the number of active cells (those with a command or child reference). */
    public fun getCells(): Int = cells.values.count { it.cmd >= 0 || it.ref >= 0 }

    /** Returns the number of cells with child row transitions. */
    public fun getCellsPnt(): Int = cells.values.count { it.ref >= 0 }

    /** Returns the number of cells carrying patch commands. */
    public fun getCellsVal(): Int = cells.values.count { it.cmd >= 0 }

    /** Returns the command index for character [way], or `-1` if absent. */
    public fun getCmd(way: Char): Int = at(way)?.cmd ?: -1

    /** Returns the command count for character [way], or `-1` if absent. */
    public fun getCnt(way: Char): Int = at(way)?.cnt ?: -1

    /** Returns the next row index for character [way], or `-1` if absent. */
    public fun getRef(way: Char): Int = at(way)?.ref ?: -1

    /** Returns the [StempelCell] for character [index], or `null` if absent. */
    public fun at(index: Char): StempelCell? = cells[index]

    /**
     * Returns the common command index if all active commands in this row are identical and there are
     * no outgoing references (optionally requiring matching skip counts when [eqSkip] is true), or `-1`.
     */
    public fun uniformCmd(eqSkip: Boolean): Int {
        var ret = -1
        uniformCnt = 1
        uniformSkip = 0
        for (c in cells.values) {
            if (c.ref >= 0) return -1
            if (c.cmd >= 0) {
                if (ret < 0) {
                    ret = c.cmd
                    uniformSkip = c.skip
                } else if (ret == c.cmd) {
                    if (eqSkip) {
                        if (uniformSkip == c.skip) {
                            uniformCnt++
                        } else {
                            return -1
                        }
                    } else {
                        uniformCnt++
                    }
                } else {
                    return -1
                }
            }
        }
        return ret
    }

    /** Prints all active `[ch:cell]` entries in this row followed by a newline, matching Lucene's `Row.print`. */
    public fun print(out: Appendable) {
        for ((ch, cell) in cells) {
            out.append("[$ch:$cell]")
        }
        out.append('\n')
    }

    /** Formats [print] output directly as a [String]. */
    public fun printToString(): String = buildString { print(this) }

    /** Serializes active cells of this row into [out] in Lucene binary row format. */
    public fun store(out: StempelDataWriter) {
        val active = cells.entries.filter { it.value.cmd >= 0 || it.value.ref >= 0 }
        out.writeInt(active.size)
        for ((ch, e) in active) {
            out.writeChar(ch)
            out.writeInt(e.cmd)
            out.writeInt(e.cnt)
            out.writeInt(e.ref)
            out.writeInt(e.skip)
        }
    }

    /** Serializes this row to a binary byte array via [store]. */
    public fun store(): ByteArray = StempelDataWriter().also { store(it) }.toByteArray()

    internal companion object {
        fun read(reader: StempelDataReader): StempelRow {
            val row = StempelRow()
            val count = reader.readInt()
            for (i in 0 until count) {
                val ch = reader.readChar()
                val cell = StempelCell(
                    cmd = reader.readInt(),
                    cnt = reader.readInt(),
                    ref = reader.readInt(),
                    skip = reader.readInt(),
                )
                row.cells[ch] = cell
            }
            return row
        }
    }
}

/**
 * Character trie storing keys mapped to edit-patch commands, matching Apache Lucene's Stempel `Trie`.
 */
public open class StempelTrie {
    internal val rows: MutableList<StempelRow>
    internal val cmds: MutableList<String>
    internal val root: Int
    public val forward: Boolean

    /** Creates an empty trie reading keys forward ([forward] = `true`) or backward (`false`). */
    public constructor(forward: Boolean) {
        this.forward = forward
        this.root = 0
        this.cmds = ArrayList()
        this.rows = mutableListOf(StempelRow())
    }

    /** Creates a trie from pre-built [cmds], [rows], and [root] index. */
    public constructor(
        forward: Boolean,
        root: Int,
        cmds: MutableList<String>,
        rows: MutableList<StempelRow>,
    ) {
        this.forward = forward
        this.root = root
        this.cmds = cmds
        this.rows = rows
    }

    /** Returns all distinct patch commands encountered along the path for [key], or `null` if none. */
    public fun getAll(key: CharSequence): Array<CharSequence>? {
        if (key.isEmpty()) return null
        val res = IntArray(key.length)
        var resc = 0
        var now = getRow(root) ?: return null
        val e = StrEnum(key, forward)
        var br = false

        for (i in 0 until key.length - 1) {
            val ch = e.next()
            val wCmd = now.getCmd(ch)
            if (wCmd >= 0) {
                var n = wCmd
                for (j in 0 until resc) {
                    if (n == res[j]) {
                        n = -1
                        break
                    }
                }
                if (n >= 0) {
                    res[resc++] = n
                }
            }
            val wRef = now.getRef(ch)
            if (wRef >= 0) {
                now = getRow(wRef) ?: return null
            } else {
                br = true
                break
            }
        }
        if (!br) {
            val wCmd = now.getCmd(e.next())
            if (wCmd >= 0) {
                var n = wCmd
                for (j in 0 until resc) {
                    if (n == res[j]) {
                        n = -1
                        break
                    }
                }
                if (n >= 0) {
                    res[resc++] = n
                }
            }
        }
        if (resc < 1) return null
        return Array(resc) { j -> cmds[res[j]] }
    }

    /** Returns total active cell count across all rows. */
    public fun getCells(): Int = rows.sumOf { it.getCells() }

    /** Returns total pointer cell count across all rows. */
    public fun getCellsPnt(): Int = rows.sumOf { it.getCellsPnt() }

    /** Returns total command-bearing cell count across all rows. */
    public fun getCellsVal(): Int = rows.sumOf { it.getCellsVal() }

    /** Returns the exact patch command associated with [key], or `null` if [key] is not matched. */
    public open fun getFully(key: CharSequence): CharSequence? {
        if (key.isEmpty()) return null
        var now = getRow(root) ?: return null
        var cmd = -1
        val e = StrEnum(key, forward)
        var i = 0
        while (i < key.length) {
            val ch = e.next()
            i++
            val c = now.at(ch) ?: return null
            cmd = c.cmd
            for (skip in c.skip downTo 1) {
                if (i < key.length) {
                    e.next()
                } else {
                    return null
                }
                i++
            }
            val w = now.getRef(ch)
            if (w >= 0) {
                now = getRow(w) ?: return null
            } else if (i < key.length) {
                return null
            }
        }
        return if (cmd == -1) null else cmds[cmd]
    }

    /**
     * Returns the last patch command encountered along the longest matching prefix/suffix of [key],
     * or `null` if no command is found on the path.
     */
    public open fun getLastOnPath(key: CharSequence): CharSequence? {
        if (key.isEmpty()) return null
        var now = getRow(root) ?: return null
        var last: CharSequence? = null
        val e = StrEnum(key, forward)
        for (i in 0 until key.length - 1) {
            val ch = e.next()
            val wCmd = now.getCmd(ch)
            if (wCmd >= 0) {
                last = cmds[wCmd]
            }
            val wRef = now.getRef(ch)
            if (wRef >= 0) {
                now = getRow(wRef) ?: return last
            } else {
                return last
            }
        }
        val w = now.getCmd(e.next())
        return if (w >= 0) cmds[w] else last
    }

    /** Adds a mapping from [key] to edit-patch command [cmd]. */
    public open fun add(key: CharSequence, cmd: CharSequence) {
        if (key.isEmpty() || cmd.isEmpty()) return
        val cmdStr = cmd.toString()
        var idCmd = cmds.indexOf(cmdStr)
        if (idCmd == -1) {
            idCmd = cmds.size
            cmds.add(cmdStr)
        }
        var r = getRow(root) ?: return
        val e = StrEnum(key, forward)
        for (i in 0 until e.length - 1) {
            val ch = e.next()
            var node = r.getRef(ch)
            if (node >= 0) {
                r = getRow(node) ?: return
            } else {
                node = rows.size
                val n = StempelRow()
                rows.add(n)
                r.setRef(ch, node)
                r = n
            }
        }
        r.setCmd(e.next(), idCmd)
    }

    /** Returns a new trie optimized using reducer [by]. */
    public open fun reduce(by: StempelReduce): StempelTrie = by.optimize(this)

    /** Serializes this trie into Lucene's binary format (without the method header string). */
    public fun toBytes(): ByteArray {
        val out = StempelDataWriter()
        store(out)
        return out.toByteArray()
    }

    /** Serializes this trie into Lucene's binary format and returns the resulting bytes. */
    public fun store(): ByteArray = toBytes()

    /** Writes node, command, and cell statistics prefixed by [prefix] to [out], matching `Trie.printInfo`. */
    public open fun printInfo(out: Appendable, prefix: CharSequence) {
        out.append("${prefix}nds ${rows.size} cmds ${cmds.size} cells ${getCells()} valcells ${getCellsVal()} pntcells ${getCellsPnt()}\n")
    }

    /** Formats [printInfo] output with [prefix] as a [String]. */
    public fun printInfoToString(prefix: CharSequence = ""): String =
        buildString { printInfo(this, prefix) }

    /** Serializes this trie into [out] in Lucene binary trie format. */
    public open fun store(out: StempelDataWriter) {
        out.writeBoolean(forward)
        out.writeInt(root)
        out.writeInt(cmds.size)
        for (cmd in cmds) out.writeUTF(cmd)
        out.writeInt(rows.size)
        for (row in rows) row.store(out)
    }

    private fun getRow(index: Int): StempelRow? =
        if (index in 0 until rows.size) rows[index] else null

    private class StrEnum(private val s: CharSequence, up: Boolean) {
        private var from: Int = if (up) 0 else s.length - 1
        private val by: Int = if (up) 1 else -1

        val length: Int
            get() = s.length

        fun next(): Char {
            val ch = s[from]
            from += by
            return ch
        }
    }

    internal companion object {
        fun read(reader: StempelDataReader): StempelTrie {
            val forward = reader.readBoolean()
            val root = reader.readInt()
            val cmdCount = reader.readInt()
            val cmds = ArrayList<String>(cmdCount)
            for (i in 0 until cmdCount) {
                cmds.add(reader.readUTF())
            }
            val rowCount = reader.readInt()
            val rows = ArrayList<StempelRow>(rowCount)
            for (i in 0 until rowCount) {
                rows.add(StempelRow.read(reader))
            }
            return StempelTrie(forward, root, cmds, rows)
        }
    }
}

/**
 * Multi-level trie splitting patch commands across sequential [StempelTrie] layers.
 */
public open class StempelMultiTrie : StempelTrie {
    protected val eom: Char = '*'
    protected val eomNode: String = "*"
    internal var tries: MutableList<StempelTrie> = ArrayList()
    internal var by: Int = 1

    /** Creates an empty multi-trie with key traversal direction [forward]. */
    public constructor(forward: Boolean) : super(forward)

    internal constructor(forward: Boolean, by: Int, tries: MutableList<StempelTrie>) : super(forward) {
        this.by = by
        this.tries = tries
    }

    override fun getFully(key: CharSequence): CharSequence {
        val result = StringBuilder(tries.size * 2)
        for (i in 0 until tries.size) {
            val r = tries[i].getFully(key)
            if (r == null || (r.length == 1 && r[0] == eom)) {
                return result
            }
            result.append(r)
        }
        return result
    }

    override fun getLastOnPath(key: CharSequence): CharSequence {
        val result = StringBuilder(tries.size * 2)
        for (i in 0 until tries.size) {
            val r = tries[i].getLastOnPath(key)
            if (r == null || (r.length == 1 && r[0] == eom)) {
                return result
            }
            result.append(r)
        }
        return result
    }

    override fun add(key: CharSequence, cmd: CharSequence) {
        if (cmd.isEmpty()) return
        val levels = cmd.length / by
        while (levels >= tries.size) {
            tries.add(StempelTrie(forward))
        }
        for (i in 0 until levels) {
            tries[i].add(key, cmd.subSequence(by * i, by * i + by))
        }
        tries[levels].add(key, eomNode)
    }

    override fun reduce(by: StempelReduce): StempelTrie {
        val reduced = tries.mapTo(ArrayList(tries.size)) { it.reduce(by) }
        return StempelMultiTrie(forward, this.by, reduced)
    }

    /** Appends per-layer trie statistics prefixed by `[index] ` to [out], matching `MultiTrie.printInfo`. */
    public override fun printInfo(out: Appendable, prefix: CharSequence) {
        for (i in tries.indices) {
            tries[i].printInfo(out, "$prefix[${i + 1}] ")
        }
    }

    /** Serializes this multi-trie into [out] in Lucene binary multi-trie format. */
    public override fun store(out: StempelDataWriter) {
        out.writeBoolean(forward)
        out.writeInt(by)
        out.writeInt(tries.size)
        for (trie in tries) trie.store(out)
    }

    internal companion object {
        fun readMulti(reader: StempelDataReader): StempelMultiTrie {
            val forward = reader.readBoolean()
            val by = reader.readInt()
            val count = reader.readInt()
            val tries = ArrayList<StempelTrie>(count)
            for (i in 0 until count) {
                tries.add(StempelTrie.read(reader))
            }
            return StempelMultiTrie(forward, by, tries)
        }
    }
}

/**
 * Enhanced multi-level trie decomposing patch commands around skip (`-`) boundaries, matching
 * Apache Lucene `MultiTrie2` binary tables such as `stemmer_20000.tbl`.
 */
public class StempelMultiTrie2 : StempelMultiTrie {
    /** Creates an empty [StempelMultiTrie2] with key traversal direction [forward]. */
    public constructor(forward: Boolean) : super(forward)

    internal constructor(forward: Boolean, by: Int, tries: MutableList<StempelTrie>) : super(forward, by, tries)

    override fun getFully(key: CharSequence): CharSequence {
        var curKey = key
        val result = StringBuilder(tries.size * 2)
        try {
            var lastKey = curKey
            val p = arrayOfNulls<CharSequence>(tries.size)
            var lastCh = ' '
            for (i in 0 until tries.size) {
                val r = tries[i].getFully(lastKey)
                if (r == null || (r.length == 1 && r[0] == eom)) {
                    return result
                }
                if (cannotFollow(lastCh, r[0])) {
                    return result
                }
                lastCh = r[r.length - 2]
                p[i] = r
                if (r[0] == '-') {
                    if (i > 0) {
                        curKey = skip(curKey, lengthPP(p[i - 1]!!))
                    }
                    curKey = skip(curKey, lengthPP(r))
                }
                result.append(r)
                if (curKey.isNotEmpty()) {
                    lastKey = curKey
                }
            }
        } catch (_: IndexOutOfBoundsException) {
            // Return accumulated prefix result if skip exceeds remaining key characters.
        }
        return result
    }

    override fun getLastOnPath(key: CharSequence): CharSequence {
        var curKey = key
        val result = StringBuilder(tries.size * 2)
        try {
            var lastKey = curKey
            val p = arrayOfNulls<CharSequence>(tries.size)
            var lastCh = ' '
            for (i in 0 until tries.size) {
                val r = tries[i].getLastOnPath(lastKey)
                if (r == null || (r.length == 1 && r[0] == eom)) {
                    return result
                }
                if (cannotFollow(lastCh, r[0])) {
                    return result
                }
                lastCh = r[r.length - 2]
                p[i] = r
                if (r[0] == '-') {
                    if (i > 0) {
                        curKey = skip(curKey, lengthPP(p[i - 1]!!))
                    }
                    curKey = skip(curKey, lengthPP(r))
                }
                result.append(r)
                if (curKey.isNotEmpty()) {
                    lastKey = curKey
                }
            }
        } catch (_: IndexOutOfBoundsException) {
            // Return accumulated prefix result if skip exceeds remaining key characters.
        }
        return result
    }

    override fun add(key: CharSequence, cmd: CharSequence) {
        if (cmd.isEmpty()) return
        var curKey = key
        val p = decompose(cmd)
        val levels = p.size
        while (levels >= tries.size) {
            tries.add(StempelTrie(forward))
        }
        var lastKey = curKey
        for (i in 0 until levels) {
            if (curKey.isNotEmpty()) {
                tries[i].add(curKey, p[i])
                lastKey = curKey
            } else {
                tries[i].add(lastKey, p[i])
            }
            if (p[i].isNotEmpty() && p[i][0] == '-') {
                if (i > 0) {
                    curKey = skip(curKey, lengthPP(p[i - 1]))
                }
                curKey = skip(curKey, lengthPP(p[i]))
            }
        }
        if (curKey.isNotEmpty()) {
            tries[levels].add(curKey, eomNode)
        } else {
            tries[levels].add(lastKey, eomNode)
        }
    }

    /** Decomposes patch command [cmd] into segments delimited by skip (`-`) operations. */
    public fun decompose(cmd: CharSequence): Array<CharSequence> {
        var parts = 0
        var i = 0
        while (i in 0 until cmd.length) {
            val next = dashEven(cmd, i)
            if (i == next) {
                parts++
                i = next + 2
            } else {
                parts++
                i = next
            }
        }
        val part = arrayOfNulls<CharSequence>(parts)
        var x = 0
        i = 0
        while (i in 0 until cmd.length) {
            val next = dashEven(cmd, i)
            if (i == next) {
                part[x++] = cmd.subSequence(i, i + 2)
                i = next + 2
            } else {
                part[x++] = if (next < 0) cmd.subSequence(i, cmd.length) else cmd.subSequence(i, next)
                i = next
            }
        }
        return Array(parts) { idx -> part[idx]!! }
    }

    override fun reduce(by: StempelReduce): StempelTrie {
        val reduced = tries.mapTo(ArrayList(tries.size)) { it.reduce(by) }
        return StempelMultiTrie2(forward, this.by, reduced)
    }

    private fun cannotFollow(after: Char, goes: Char): Boolean = when (after) {
        '-', 'D' -> after == goes
        else -> false
    }

    private fun skip(input: CharSequence, count: Int): CharSequence =
        if (forward) input.subSequence(count, input.length) else input.subSequence(0, input.length - count)

    private fun dashEven(input: CharSequence, from: Int): Int {
        var idx = from
        while (idx < input.length) {
            if (input[idx] == '-') return idx
            idx += 2
        }
        return -1
    }

    private fun lengthPP(cmd: CharSequence): Int {
        var len = 0
        var i = 0
        while (i < cmd.length) {
            val op = cmd[i++]
            when (op) {
                '-', 'D' -> len += cmd[i].code - 'a'.code + 1
                'R' -> len++
                'I' -> Unit
            }
            i++
        }
        return len
    }

    internal companion object {
        fun readMulti2(reader: StempelDataReader): StempelMultiTrie2 {
            val forward = reader.readBoolean()
            val by = reader.readInt()
            val count = reader.readInt()
            val tries = ArrayList<StempelTrie>(count)
            for (i in 0 until count) {
                tries.add(StempelTrie.read(reader))
            }
            return StempelMultiTrie2(forward, by, tries)
        }
    }
}
