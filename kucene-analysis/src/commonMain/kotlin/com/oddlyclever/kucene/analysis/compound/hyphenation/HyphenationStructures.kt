package com.oddlyclever.kucene.analysis.compound.hyphenation

/**
 * Dynamic byte buffer backing ternary-tree values, matching Apache Lucene's
 * `org.apache.lucene.analysis.compound.hyphenation.ByteVector`.
 */
public class ByteVector {
    private var array: ByteArray
    private var blockSize: Int
    private var n: Int

    /** Creates a vector with default block size (`2048`). */
    public constructor() : this(DEFAULT_BLOCK_SIZE)

    /** Creates a vector with the given initial [capacity]. */
    public constructor(capacity: Int) {
        blockSize = if (capacity > 0) capacity else DEFAULT_BLOCK_SIZE
        array = ByteArray(blockSize)
        n = 0
    }

    /** Wraps an existing byte [array]. */
    public constructor(array: ByteArray) {
        blockSize = DEFAULT_BLOCK_SIZE
        this.array = array
        n = 0
    }

    /** Wraps [array] with allocation increment [capacity]. */
    public constructor(array: ByteArray, capacity: Int) {
        blockSize = if (capacity > 0) capacity else DEFAULT_BLOCK_SIZE
        this.array = array
        n = 0
    }

    /** Returns the backing array. */
    public fun getArray(): ByteArray = array

    /** Returns the number of allocated items. */
    public fun length(): Int = n

    /** Returns the current backing array capacity. */
    public fun capacity(): Int = array.size

    /** Stores [value] at [index]. */
    public fun put(index: Int, value: Byte) {
        array[index] = value
    }

    /** Returns the byte stored at [index]. */
    public fun get(index: Int): Byte = array[index]

    /** Allocates [size] additional bytes and returns the starting index. */
    public fun alloc(size: Int): Int {
        val index = n
        val len = array.size
        if (n + size >= len) {
            val aux = ByteArray(len + blockSize)
            array.copyInto(aux)
            array = aux
        }
        n += size
        return index
    }

    /** Shrinks the backing array to match [length]. */
    public fun trimToSize() {
        if (n < array.size) {
            array = array.copyOf(n)
        }
    }

    private companion object {
        private const val DEFAULT_BLOCK_SIZE: Int = 2048
    }
}

/**
 * Dynamic character buffer backing ternary-tree key storage, matching Apache Lucene's
 * `org.apache.lucene.analysis.compound.hyphenation.CharVector`.
 */
public class CharVector {
    private var array: CharArray
    private var blockSize: Int
    private var n: Int

    /** Creates a vector with default block size (`2048`). */
    public constructor() : this(DEFAULT_BLOCK_SIZE)

    /** Creates a vector with the given initial [capacity]. */
    public constructor(capacity: Int) {
        blockSize = if (capacity > 0) capacity else DEFAULT_BLOCK_SIZE
        array = CharArray(blockSize)
        n = 0
    }

    /** Wraps an existing char [array]. */
    public constructor(array: CharArray) {
        blockSize = DEFAULT_BLOCK_SIZE
        this.array = array
        n = array.size
    }

    /** Wraps [array] with allocation increment [capacity]. */
    public constructor(array: CharArray, capacity: Int) {
        blockSize = if (capacity > 0) capacity else DEFAULT_BLOCK_SIZE
        this.array = array
        n = array.size
    }

    /** Resets the logical length to `0`. */
    public fun clear() {
        n = 0
    }

    /** Returns an independent copy of this vector. */
    public fun clone(): CharVector = CharVector(array.copyOf(), blockSize).apply { this.n = this@CharVector.n }

    /** Returns the backing char array. */
    public fun getArray(): CharArray = array

    /** Returns the number of allocated items. */
    public fun length(): Int = n

    /** Returns the current backing array capacity. */
    public fun capacity(): Int = array.size

    /** Stores [value] at [index]. */
    public fun put(index: Int, value: Char) {
        array[index] = value
    }

    /** Returns the char stored at [index]. */
    public fun get(index: Int): Char = array[index]

    /** Allocates [size] additional characters and returns the starting index. */
    public fun alloc(size: Int): Int {
        val index = n
        val len = array.size
        if (n + size >= len) {
            val aux = CharArray(len + blockSize)
            array.copyInto(aux)
            array = aux
        }
        n += size
        return index
    }

    /** Shrinks the backing array to match [length]. */
    public fun trimToSize() {
        if (n < array.size) {
            array = array.copyOf(n)
        }
    }

    private companion object {
        private const val DEFAULT_BLOCK_SIZE: Int = 2048
    }
}

/**
 * Represents a structured hyphen break point (`preBreak`, `noBreak`, `postBreak`), matching Apache
 * Lucene's `org.apache.lucene.analysis.compound.hyphenation.Hyphen`.
 */
public class Hyphen(
    public val preBreak: String?,
    public val noBreak: String? = null,
    public val postBreak: String? = null,
) {
    override fun toString(): String {
        if (noBreak == null && postBreak == null && preBreak != null && preBreak == "-") {
            return "-"
        }
        return buildString {
            append('{').append(preBreak ?: "").append('}')
            append('{').append(postBreak ?: "").append('}')
            append('{').append(noBreak ?: "").append('}')
        }
    }
}

/**
 * Callback interface receiving parsed character classes, exceptions, and patterns from
 * [PatternParser], matching Apache Lucene's
 * `org.apache.lucene.analysis.compound.hyphenation.PatternConsumer`.
 */
public interface PatternConsumer {
    /** Registers a character equivalence class [chargroup]. */
    public fun addClass(chargroup: String)

    /** Registers an explicit hyphenation exception [word] with syllable parts [hyphenword]. */
    public fun addException(word: String, hyphenword: List<Any>)

    /** Registers a letter-only [pattern] with interletter digit weights [values]. */
    public fun addPattern(pattern: String, values: String)
}

/**
 * Pure-Kotlin XML parser for `<hyphenation-info>` pattern documents driving a [PatternConsumer],
 * matching Apache Lucene's `org.apache.lucene.analysis.compound.hyphenation.PatternParser`.
 *
 * Java SAX `DefaultHandler` callbacks (`characters`, `endElement`, `resolveEntity`,
 * `startElement`) are intentionally omitted because Kucene parses XML directly in pure Kotlin.
 */
public class PatternParser(
    private var consumer: PatternConsumer? = null,
) {
    /** Assigns the target [consumer] receiving parsed pattern callbacks. */
    public fun setConsumer(consumer: PatternConsumer?) {
        this.consumer = consumer
    }

    /** Parses `<hyphenation-info>` [xml] content and dispatches callbacks to the active consumer. */
    public fun parse(xml: String) {
        val target = consumer ?: return
        val cleaned = xml
            .replace(Regex("""<!--[\s\S]*?-->"""), " ")
            .replace(Regex("""<\?[\s\S]*?\?>"""), " ")
            .replace(Regex("""<!DOCTYPE[\s\S]*?>""", RegexOption.IGNORE_CASE), " ")

        var hyphenChar = '-'
        val hyphenMatch = Regex("""<\s*hyphen-char\b[^>]*\bvalue\s*=\s*(['"])(.*?)\1[^>]*>""").find(cleaned)
        if (hyphenMatch != null && hyphenMatch.groupValues[2].isNotEmpty()) {
            hyphenChar = hyphenMatch.groupValues[2][0]
        }

        extractTagBody(cleaned, "classes")?.let { body ->
            for (token in body.trim().split(WHITESPACE_REGEX)) {
                if (token.isNotEmpty()) target.addClass(token)
            }
        }

        extractTagBody(cleaned, "exceptions")?.let { body ->
            val normalized = body.replace(Regex("""<\s*hyphen\b[^>]*/\s*>"""), hyphenChar.toString())
            for (entry in normalized.trim().split(WHITESPACE_REGEX)) {
                if (entry.isEmpty()) continue
                val parts = entry.split(hyphenChar).filter { it.isNotEmpty() }
                if (parts.isNotEmpty()) {
                    val word = parts.joinToString("")
                    val items = ArrayList<Any>(parts.size * 2)
                    parts.forEachIndexed { idx, part ->
                        if (idx > 0) items.add(Hyphen(hyphenChar.toString()))
                        items.add(part)
                    }
                    target.addException(word, items)
                }
            }
        }

        extractTagBody(cleaned, "patterns")?.let { body ->
            for (raw in body.trim().split(WHITESPACE_REGEX)) {
                if (raw.isEmpty()) continue
                val letters = getPattern(raw)
                val values = getInterletterValues(raw)
                if (letters.isNotEmpty()) {
                    target.addPattern(letters, values)
                }
            }
        }
    }

    private fun extractTagBody(xml: String, tagName: String): String? {
        val m = Regex("""<\s*$tagName\b[^>]*>([\s\S]*?)<\s*/\s*$tagName\s*>""", RegexOption.IGNORE_CASE)
            .find(xml)
        return m?.groupValues?.get(1)
    }

    public companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")

        /** Strips digit weights from [word] to obtain the pattern's pure character key. */
        public fun getPattern(word: String): String = buildString(word.length) {
            for (ch in word) {
                if (ch !in '0'..'9') append(ch)
            }
        }

        /** Extracts interletter digit weights from raw TeX/FOP [pat]. */
        public fun getInterletterValues(pat: String): String = buildString(pat.length + 1) {
            val sentinel = pat + "a"
            var i = 0
            while (i < sentinel.length) {
                val ch = sentinel[i]
                if (ch in '0'..'9') {
                    append(ch)
                    i += 2
                } else {
                    append('0')
                    i += 1
                }
            }
        }
    }
}

/**
 * Pure-Kotlin Ternary Search Tree storing string keys mapped to `Char` values, matching Apache
 * Lucene's `org.apache.lucene.analysis.compound.hyphenation.TernaryTree`.
 */
public class TernaryTree {
    protected var lo: CharArray = CharArray(0)
    protected var hi: CharArray = CharArray(0)
    protected var eq: CharArray = CharArray(0)
    protected var sc: CharArray = CharArray(0)
    protected var kv: CharVector = CharVector()
    protected var root: Char = '\u0000'
    protected var freenode: Char = '\u0001'
    protected var length: Int = 0

    init {
        init()
    }

    /** Re-initializes internal node arrays and key storage. */
    protected fun init() {
        root = '\u0000'
        freenode = '\u0001'
        length = 0
        lo = CharArray(BLOCK_SIZE)
        hi = CharArray(BLOCK_SIZE)
        eq = CharArray(BLOCK_SIZE)
        sc = CharArray(BLOCK_SIZE)
        kv = CharVector()
    }

    /** Inserts [key] mapped to [value] (overwriting if already present). */
    public fun insert(key: String, value: Char) {
        var len = key.length + 1
        if (freenode.code + len > eq.size) {
            redimNodeArrays(eq.size + BLOCK_SIZE)
        }
        val chars = CharArray(len)
        for (i in key.indices) chars[i] = key[i]
        chars[key.length] = '\u0000'
        root = insertNode(root, chars, 0, value)
    }

    /** Inserts null-terminated [key] starting at [start] mapped to [value]. */
    public fun insert(key: CharArray, start: Int, value: Char) {
        val len = strlen(key, start) + 1
        if (freenode.code + len > eq.size) {
            redimNodeArrays(eq.size + BLOCK_SIZE)
        }
        root = insertNode(root, key, start, value)
    }

    private fun insertNode(nodeP: Char, key: CharArray, start: Int, value: Char): Char {
        val len = strlen(key, start)
        if (nodeP == '\u0000') {
            val p = freenode++
            eq[p.code] = value
            length++
            hi[p.code] = '\u0000'
            if (len > 0) {
                sc[p.code] = '\uFFFF'
                lo[p.code] = kv.alloc(len + 1).toChar()
                strcpy(kv.getArray(), lo[p.code].code, key, start)
            } else {
                sc[p.code] = '\u0000'
                lo[p.code] = '\u0000'
            }
            return p
        }

        var p = nodeP
        val pIdx = p.code
        if (sc[pIdx] == '\uFFFF') {
            val pp = freenode++
            lo[pp.code] = lo[pIdx]
            eq[pp.code] = eq[pIdx]
            lo[pIdx] = '\u0000'
            if (len > 0) {
                sc[pIdx] = kv.get(lo[pp.code].code)
                eq[pIdx] = pp
                lo[pp.code] = (lo[pp.code].code + 1).toChar()
                if (kv.get(lo[pp.code].code) == '\u0000') {
                    lo[pp.code] = '\u0000'
                    sc[pp.code] = '\u0000'
                    hi[pp.code] = '\u0000'
                } else {
                    sc[pp.code] = '\uFFFF'
                }
            } else {
                sc[pp.code] = '\uFFFF'
                hi[pIdx] = pp
                sc[pIdx] = '\u0000'
                eq[pIdx] = value
                length++
                return p
            }
        }

        val s = key[start]
        when {
            s < sc[pIdx] -> lo[pIdx] = insertNode(lo[pIdx], key, start, value)
            s == sc[pIdx] -> {
                if (s != '\u0000') {
                    eq[pIdx] = insertNode(eq[pIdx], key, start + 1, value)
                } else {
                    eq[pIdx] = value
                }
            }
            else -> hi[pIdx] = insertNode(hi[pIdx], key, start, value)
        }
        return p
    }

    private fun redimNodeArrays(newSize: Int) {
        val len = minOf(newSize, lo.size)
        lo = CharArray(newSize).also { lo.copyInto(it, endIndex = len) }
        hi = CharArray(newSize).also { hi.copyInto(it, endIndex = len) }
        eq = CharArray(newSize).also { eq.copyInto(it, endIndex = len) }
        sc = CharArray(newSize).also { sc.copyInto(it, endIndex = len) }
    }

    /** Returns the integer value stored for [key], or `-1` if absent. */
    public fun find(key: String): Int {
        val len = key.length
        val strKey = CharArray(len + 1)
        for (i in 0 until len) strKey[i] = key[i]
        strKey[len] = '\u0000'
        return find(strKey, 0)
    }

    /** Returns the integer value stored for null-terminated [key] starting at [start], or `-1`. */
    public fun find(key: CharArray, start: Int): Int {
        var i = start
        var p = root
        while (p != '\u0000') {
            val pIdx = p.code
            if (sc[pIdx] == '\uFFFF') {
                return if (strcmp(key, i, kv.getArray(), lo[pIdx].code) == 0) {
                    eq[pIdx].code
                } else {
                    -1
                }
            }
            val c = key[i]
            val d = c.code - sc[pIdx].code
            if (d == 0) {
                if (c == '\u0000') return eq[pIdx].code
                i++
                p = eq[pIdx]
            } else if (d < 0) {
                p = lo[pIdx]
            } else {
                p = hi[pIdx]
            }
        }
        return -1
    }

    /** Returns `true` if [key] exists in this tree. */
    public fun knows(key: String): Boolean = find(key) >= 0

    /** Returns the number of stored keys. */
    public fun size(): Int = length

    /** Returns an independent copy of this tree. */
    public fun clone(): TernaryTree = TernaryTree().also { copy ->
        copy.lo = lo.copyOf()
        copy.hi = hi.copyOf()
        copy.eq = eq.copyOf()
        copy.sc = sc.copyOf()
        copy.kv = kv.clone()
        copy.root = root
        copy.freenode = freenode
        copy.length = length
    }

    /** Inserts median-partitioned entries from [k] and [v] in range `offset until (offset + n)`. */
    protected fun insertBalanced(k: Array<String>, v: CharArray, offset: Int, n: Int) {
        if (n < 1) return
        val m = n shr 1
        insert(k[m + offset], v[m + offset])
        insertBalanced(k, v, offset, m)
        insertBalanced(k, v, offset + m + 1, n - m - 1)
    }

    /** Rebalances this tree to minimize search depth while preserving all keys and values. */
    public fun balance() {
        val n = length
        if (n <= 1) return
        val entries = collectSortedEntries()
        val k = Array(entries.size) { entries[it].first }
        val v = CharArray(entries.size) { entries[it].second }
        init()
        insertBalanced(k, v, 0, entries.size)
    }

    /** Trims internal arrays down to their active lengths. */
    public fun trimToSize() {
        balance()
        redimNodeArrays(freenode.code)
        kv.trimToSize()
    }

    /** Returns all keys stored in lexicographical traversal order. */
    public fun keys(): List<String> = collectSortedEntries().map { it.first }

    /** Returns diagnostic statistics describing key count, node count, and key array length. */
    public fun printStats(): String = buildString {
        appendLine("Number of keys = ${this@TernaryTree.length}")
        appendLine("Node count = ${freenode.code}")
        appendLine("Key Array length = ${kv.length()}")
    }

    /** Creates a new lexicographical [Iterator] over keys and char values stored in this tree. */
    public fun keysIterator(): Iterator = Iterator()

    /**
     * Lexicographical enumerator over [TernaryTree] keys and their associated character values,
     * matching Apache Lucene's `TernaryTree.Iterator`.
     */
    public inner class Iterator {
        private var entries: List<Pair<String, Char>> = emptyList()
        private var cursor: Int = 0

        init {
            rewind()
        }

        /** Resets iteration back to the first key in the tree. */
        public fun rewind() {
            entries = collectSortedEntries()
            cursor = 0
        }

        /** Returns `true` if another key remains. */
        public fun hasMoreElements(): Boolean = cursor < entries.size

        /** Returns the `Char` value associated with the current key, or `'\u0000'` when exhausted. */
        public fun getValue(): Char =
            if (cursor < entries.size) entries[cursor].second else '\u0000'

        /** Returns the current key and advances to the next entry. */
        public fun nextElement(): String {
            if (cursor >= entries.size) {
                throw NoSuchElementException("TernaryTree iterator exhausted")
            }
            return entries[cursor++].first
        }
    }

    private fun collectSortedEntries(): List<Pair<String, Char>> {
        val out = ArrayList<Pair<String, Char>>(length)
        val stack = StringBuilder()

        fun walk(p: Char) {
            if (p == '\u0000') return
            val idx = p.code
            val split = sc[idx]
            if (split == '\uFFFF') {
                val tailStart = lo[idx].code
                val arr = kv.getArray()
                val oldLen = stack.length
                var j = tailStart
                while (j < arr.size && arr[j] != '\u0000') {
                    stack.append(arr[j])
                    j++
                }
                out.add(stack.toString() to eq[idx])
                stack.setLength(oldLen)
                return
            }
            if (split == '\u0000') {
                out.add(stack.toString() to eq[idx])
            }
            walk(lo[idx])
            if (split != '\u0000') {
                stack.append(split)
                walk(eq[idx])
                stack.setLength(stack.length - 1)
            }
            walk(hi[idx])
        }

        walk(root)
        return out
    }

    public companion object {
        /** Node array allocation increment (`2048`). */
        protected const val BLOCK_SIZE: Int = 2048

        /** Compares two null-terminated char arrays starting at [startA] and [startB]. */
        public fun strcmp(a: CharArray, startA: Int, b: CharArray, startB: Int): Int {
            var ia = startA
            var ib = startB
            while (a[ia] == b[ib]) {
                if (a[ia] == '\u0000') return 0
                ia++
                ib++
            }
            return a[ia].code - b[ib].code
        }

        /** Compares [str] against null-terminated [a] starting at [start]. */
        public fun strcmp(str: String, a: CharArray, start: Int): Int {
            val len = str.length
            var i = 0
            while (i < len) {
                val d = str[i].code - a[start + i].code
                if (d != 0) return d
                if (a[start + i] == '\u0000') return d
                i++
            }
            return if (a[start + i] == '\u0000') 0 else -a[start + i].code
        }

        /** Copies null-terminated chars from [src] at [si] into [dst] at [di]. */
        public fun strcpy(dst: CharArray, di: Int, src: CharArray, si: Int) {
            var d = di
            var s = si
            while (src[s] != '\u0000') {
                dst[d++] = src[s++]
            }
            dst[d] = '\u0000'
        }

        /** Returns the length of null-terminated [a] starting at [start]. */
        public fun strlen(a: CharArray, start: Int): Int {
            var len = 0
            var i = start
            while (i < a.size && a[i] != '\u0000') {
                len++
                i++
            }
            return len
        }

        /** Returns the length of null-terminated [a]. */
        public fun strlen(a: CharArray): Int = strlen(a, 0)
    }
}
