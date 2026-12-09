package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.store.CharsRef
import com.oddlyclever.kucene.store.SimpleCaseFolding

/**
 * Normalizes token terms using Unicode simple case folding as defined in Apache Lucene's
 * `org.apache.lucene.analysis.CaseFoldingFilter` (Lucene 10.6.0).
 *
 * Unlike [LowerCaseFilter], simple case folding maps characters such as Greek final sigma (`ς`)
 * and sharp S (`ß` / `ẞ`) consistently for case-insensitive matching while preserving token
 * positions, offsets, and position lengths.
 */
public object CaseFoldingFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val term = token.term
        if (!needsCaseFolding(term)) {
            token
        } else {
            val chars = term.toCharArray()
            CharacterUtils.simpleCaseFold(chars, 0, chars.size)
            val folded = chars.concatToString()
            if (folded == term) token else token.copy(term = folded)
        }
    }

    private fun needsCaseFolding(text: String): Boolean {
        for (i in 0 until text.length) {
            val c = text[i]
            if (c in 'A'..'Z' || c.code > 127) return true
        }
        return false
    }
}

/**
 * Utility functions and buffered character reader helpers for tokenizers and token filters,
 * matching Apache Lucene's `org.apache.lucene.analysis.CharacterUtils`.
 */
public object CharacterUtils {
    /**
     * A reusable character buffer used with [fill].
     */
    public class CharacterBuffer internal constructor(
        private val buffer: CharArray,
        internal var offset: Int,
        internal var length: Int,
    ) {
        internal var lastTrailingHighSurrogate: Char = '\u0000'

        /** Returns the internal character backing array. */
        public fun getBuffer(): CharArray = buffer

        /** Returns the start offset of valid data in [getBuffer]. */
        public fun getOffset(): Int = offset

        /** Returns the number of valid characters in [getBuffer] starting at [getOffset]. */
        public fun getLength(): Int = length

        /** Resets the buffer offset, length, and saved trailing high surrogate to zero. */
        public fun reset() {
            offset = 0
            length = 0
            lastTrailingHighSurrogate = '\u0000'
        }
    }

    /**
     * Creates a new [CharacterBuffer] backed by a `CharArray` of [bufferSize] (must be `>= 2`).
     */
    public fun newCharacterBuffer(bufferSize: Int): CharacterBuffer {
        require(bufferSize >= 2) { "buffersize must be >= 2" }
        return CharacterBuffer(CharArray(bufferSize), 0, 0)
    }

    /**
     * Converts each Unicode code point in `buffer[offset until limit)` to lowercase in place,
     * matching Lucene's `CharacterUtils.toLowerCase`.
     */
    public fun toLowerCase(buffer: CharArray, offset: Int, limit: Int) {
        require(buffer.size >= limit) { "limit ($limit) exceeds buffer.size (${buffer.size})" }
        require(offset in 0..buffer.size) { "offset ($offset) out of bounds for size ${buffer.size}" }
        var i = offset
        while (i < limit) {
            val c = buffer[i]
            if (c.code > 127) {
                while (i < limit) {
                    val cp = codePointAt(buffer, i, limit)
                    i += writeCodePoint(toLowerCodePoint(cp), buffer, i)
                }
                return
            } else if (c in 'A'..'Z') {
                buffer[i] = (c.code or 32).toChar()
            }
            i++
        }
    }

    /**
     * Applies Unicode simple case folding (Lucene 10.6.0 [SimpleCaseFolding.fold]) in place to
     * each code point in `buffer[offset until limit)`.
     */
    public fun simpleCaseFold(buffer: CharArray, offset: Int, limit: Int) {
        require(buffer.size >= limit) { "limit ($limit) exceeds buffer.size (${buffer.size})" }
        require(offset in 0..buffer.size) { "offset ($offset) out of bounds for size ${buffer.size}" }
        var i = offset
        while (i < limit) {
            val c = buffer[i]
            if (c.code > 127) {
                while (i < limit) {
                    val cp = codePointAt(buffer, i, limit)
                    i += writeCodePoint(SimpleCaseFolding.fold(cp), buffer, i)
                }
                return
            } else if (c in 'A'..'Z') {
                buffer[i] = (c.code or 32).toChar()
            }
            i++
        }
    }

    /**
     * Converts each Unicode code point in `buffer[offset until limit)` to uppercase in place,
     * matching Lucene's `CharacterUtils.toUpperCase`.
     */
    public fun toUpperCase(buffer: CharArray, offset: Int, limit: Int) {
        require(buffer.size >= limit) { "limit ($limit) exceeds buffer.size (${buffer.size})" }
        require(offset in 0..buffer.size) { "offset ($offset) out of bounds for size ${buffer.size}" }
        var i = offset
        while (i < limit) {
            val cp = codePointAt(buffer, i, limit)
            i += writeCodePoint(toUpperCodePoint(cp), buffer, i)
        }
    }

    /**
     * Decodes [srcLen] UTF-16 characters from `src[srcOff until srcOff + srcLen)` into Unicode
     * code points in [dest] starting at [destOff], returning the number of code points written.
     */
    public fun toCodePoints(src: CharArray, srcOff: Int, srcLen: Int, dest: IntArray, destOff: Int): Int {
        require(srcLen >= 0) { "srcLen must be >= 0" }
        var codePointCount = 0
        var i = 0
        while (i < srcLen) {
            val cp = codePointAt(src, srcOff + i, srcOff + srcLen)
            val charCount = charCount(cp)
            dest[destOff + codePointCount++] = cp
            i += charCount
        }
        return codePointCount
    }

    /**
     * Encodes [srcLen] Unicode code points from `src[srcOff until srcOff + srcLen)` as UTF-16
     * characters in [dest] starting at [destOff], returning the number of characters written.
     */
    public fun toChars(src: IntArray, srcOff: Int, srcLen: Int, dest: CharArray, destOff: Int): Int {
        require(srcLen >= 0) { "srcLen must be >= 0" }
        var written = 0
        for (i in 0 until srcLen) {
            written += writeCodePoint(src[srcOff + i], dest, destOff + written)
        }
        return written
    }

    /**
     * Fills [buffer] with up to [numChars] characters from [source], preserving UTF-16 surrogate
     * pairs across consecutive buffer boundaries just as Lucene's `CharacterUtils.fill` does.
     *
     * Returns `false` if [source] reached EOF while filling the requested [numChars] (there may
     * still be buffered characters when `buffer.getLength() > 0`).
     */
    public fun fill(
        buffer: CharacterBuffer,
        source: RollingCharBuffer.CharSource,
        numChars: Int,
    ): Boolean {
        val charBuffer = buffer.getBuffer()
        require(charBuffer.size >= 2) { "buffer size must be >= 2" }
        require(numChars >= 2 && numChars <= charBuffer.size) {
            "numChars must be >= 2 and <= the buffer size"
        }
        buffer.offset = 0
        val offset: Int
        if (buffer.lastTrailingHighSurrogate != '\u0000') {
            charBuffer[0] = buffer.lastTrailingHighSurrogate
            buffer.lastTrailingHighSurrogate = '\u0000'
            offset = 1
        } else {
            offset = 0
        }

        val read = readFully(source, charBuffer, offset, numChars - offset)
        buffer.length = offset + read
        val result = buffer.length == numChars
        if (buffer.length < numChars) {
            return result
        }
        if (charBuffer[buffer.length - 1].isHighSurrogate()) {
            buffer.lastTrailingHighSurrogate = charBuffer[--buffer.length]
        }
        return result
    }

    /**
     * Fills [buffer] completely from [source] while preserving surrogate pairs across boundaries.
     */
    public fun fill(buffer: CharacterBuffer, source: RollingCharBuffer.CharSource): Boolean =
        fill(buffer, source, buffer.getBuffer().size)

    internal fun readFully(
        source: RollingCharBuffer.CharSource,
        dest: CharArray,
        offset: Int,
        len: Int,
    ): Int {
        var read = 0
        while (read < len) {
            val r = source.read(dest, offset + read, len - read)
            if (r == -1) break
            read += r
        }
        return read
    }

    internal fun codePointAt(seq: CharArray, index: Int, limit: Int): Int {
        val c1 = seq[index]
        if (c1.isHighSurrogate() && index + 1 < limit) {
            val c2 = seq[index + 1]
            if (c2.isLowSurrogate()) {
                return 0x10000 + ((c1.code - 0xD800) shl 10) + (c2.code - 0xDC00)
            }
        }
        return c1.code
    }

    internal fun codePointAt(seq: CharSequence, index: Int): Int {
        val c1 = seq[index]
        if (c1.isHighSurrogate() && index + 1 < seq.length) {
            val c2 = seq[index + 1]
            if (c2.isLowSurrogate()) {
                return 0x10000 + ((c1.code - 0xD800) shl 10) + (c2.code - 0xDC00)
            }
        }
        return c1.code
    }

    internal fun charCount(codePoint: Int): Int = if (codePoint >= 0x10000) 2 else 1

    internal fun writeCodePoint(codePoint: Int, dest: CharArray, offset: Int): Int {
        require(codePoint in 0..0x10FFFF) { "Invalid Unicode code point: $codePoint" }
        return if (codePoint < 0x10000) {
            dest[offset] = codePoint.toChar()
            1
        } else {
            val u = codePoint - 0x10000
            dest[offset] = ((u ushr 10) + 0xD800).toChar()
            dest[offset + 1] = ((u and 0x3FF) + 0xDC00).toChar()
            2
        }
    }

    internal fun toLowerCodePoint(cp: Int): Int {
        if (cp < 0x10000) return cp.toChar().lowercaseChar().code
        val hi = (((cp - 0x10000) ushr 10) + 0xD800).toChar()
        val lo = (((cp - 0x10000) and 0x3FF) + 0xDC00).toChar()
        val lower = charArrayOf(hi, lo).concatToString().lowercase()
        if (lower.length == 2 && lower[0].isHighSurrogate() && lower[1].isLowSurrogate()) {
            return 0x10000 + ((lower[0].code - 0xD800) shl 10) + (lower[1].code - 0xDC00)
        }
        return cp
    }

    internal fun toUpperCodePoint(cp: Int): Int {
        if (cp < 0x10000) return cp.toChar().uppercaseChar().code
        val hi = (((cp - 0x10000) ushr 10) + 0xD800).toChar()
        val lo = (((cp - 0x10000) and 0x3FF) + 0xDC00).toChar()
        val upper = charArrayOf(hi, lo).concatToString().uppercase()
        if (upper.length == 2 && upper[0].isHighSurrogate() && upper[1].isLowSurrogate()) {
            return 0x10000 + ((upper[0].code - 0xD800) shl 10) + (upper[1].code - 0xDC00)
        }
        return cp
    }
}

/**
 * Hash table storing `CharArray` keys for allocation-free lookup by `CharArray` slice or
 * [CharSequence] (with optional case-insensitive matching), matching Apache Lucene's
 * `org.apache.lucene.analysis.CharArrayMap`.
 *
 * Removal and shrinking are intentionally unsupported; use [clear] to reset for reuse.
 */
public open class CharArrayMap<V> : AbstractMutableMap<Any, V> {
    internal var keyTable: Array<CharArray?>
    internal var valueTable: Array<Any?>
    internal val ignoreCase: Boolean
    internal var count: Int = 0

    private var cachedEntrySet: EntrySet? = null
    private var cachedKeySet: CharArraySet? = null

    /**
     * Creates a map sized to hold at least [startSize] entries without immediate rehashing.
     */
    public constructor(startSize: Int, ignoreCase: Boolean) {
        this.ignoreCase = ignoreCase
        var cap = INIT_SIZE
        while (startSize + (startSize shr 2) > cap) {
            cap = cap shl 1
        }
        keyTable = arrayOfNulls(cap)
        valueTable = arrayOfNulls(cap)
    }

    /**
     * Creates a map populated with all entries from [c].
     */
    public constructor(c: Map<*, V>, ignoreCase: Boolean) : this(c.size, ignoreCase) {
        for ((k, v) in c) {
            if (k != null) {
                put(k, v)
            }
        }
    }

    internal constructor(toCopy: CharArrayMap<V>) {
        this.keyTable = toCopy.keyTable
        this.valueTable = toCopy.valueTable
        this.ignoreCase = toCopy.ignoreCase
        this.count = toCopy.count
    }

    override val size: Int
        get() = count

    override fun clear() {
        count = 0
        keyTable.fill(null)
        valueTable.fill(null)
    }

    /** Returns `true` if `text[off until off + len)` is present as a key in this map. */
    public open fun containsKey(text: CharArray, off: Int, len: Int): Boolean =
        keyTable[getSlot(text, off, len)] != null

    /** Returns `true` if [cs] is present as a key in this map. */
    public open fun containsKey(cs: CharSequence): Boolean =
        keyTable[getSlot(cs)] != null

    override fun containsKey(key: Any): Boolean = when (key) {
        is CharArray -> containsKey(key, 0, key.size)
        else -> containsKey(key.toString())
    }

    /** Returns the value mapped to `text[off until off + len)`, or `null` if absent. */
    @Suppress("UNCHECKED_CAST")
    public open fun get(text: CharArray, off: Int, len: Int): V? =
        valueTable[getSlot(text, off, len)] as V?

    /** Returns the value mapped to [cs], or `null` if absent. */
    @Suppress("UNCHECKED_CAST")
    public open fun get(cs: CharSequence): V? =
        valueTable[getSlot(cs)] as V?

    override fun get(key: Any): V? = when (key) {
        is CharArray -> get(key, 0, key.size)
        else -> get(key.toString())
    }

    /** Associates [value] with [text], returning the previous value or `null`. */
    public open fun put(text: CharSequence, value: V): V? =
        put(text.toString(), value)

    /** Associates [value] with [text], returning the previous value or `null`. */
    public open fun put(text: String, value: V): V? =
        put(text.toCharArray(), value)

    /**
     * Associates [value] with [text], returning the previous value or `null`.
     *
     * When `ignoreCase` is `true`, [text] is lowercased in place; callers must not mutate [text]
     * afterwards.
     */
    @Suppress("UNCHECKED_CAST")
    public open fun put(text: CharArray, value: V): V? {
        if (ignoreCase) {
            CharacterUtils.toLowerCase(text, 0, text.size)
        }
        val slot = getSlot(text, 0, text.size)
        if (keyTable[slot] != null) {
            val oldValue = valueTable[slot] as V?
            valueTable[slot] = value
            return oldValue
        }
        keyTable[slot] = text
        valueTable[slot] = value
        count++
        if (count + (count shr 2) > keyTable.size) {
            rehash()
        }
        return null
    }

    override fun put(key: Any, value: V): V? = when (key) {
        is CharArray -> put(key, value)
        else -> put(key.toString(), value)
    }

    override fun remove(key: Any): V? =
        throw UnsupportedOperationException()

    override fun toString(): String {
        val sb = StringBuilder("{")
        for (entry in entries) {
            if (sb.length > 1) sb.append(", ")
            sb.append(entry.toString())
        }
        sb.append('}')
        return sb.toString()
    }

    internal open fun createEntrySet(): EntrySet = EntrySet(allowModify = true)

    override val entries: MutableSet<MutableMap.MutableEntry<Any, V>>
        get() = entrySetView()

    /**
     * Returns the cached [EntrySet] view providing direct [EntryIterator] access without copying
     * keys on iteration.
     */
    public fun entrySetView(): EntrySet {
        if (cachedEntrySet == null) {
            cachedEntrySet = createEntrySet()
        }
        return cachedEntrySet!!
    }

    internal fun originalKeys(): MutableSet<Any> = super.keys

    private class ReadOnlyKeySet(map: CharArrayMap<Any>) : CharArraySet(map) {
        override fun add(element: Any): Boolean = throw UnsupportedOperationException()
        override fun add(text: CharSequence): Boolean = throw UnsupportedOperationException()
        override fun add(text: String): Boolean = throw UnsupportedOperationException()
        override fun add(text: CharArray): Boolean = throw UnsupportedOperationException()
    }

    override val keys: MutableSet<Any>
        get() = keySetView()

    /**
     * Returns an unmodifiable [CharArraySet] view backed by this map's keys.
     */
    @Suppress("UNCHECKED_CAST")
    public fun keySetView(): CharArraySet {
        if (cachedKeySet == null) {
            cachedKeySet = ReadOnlyKeySet(this as CharArrayMap<Any>)
        }
        return cachedKeySet!!
    }

    private fun getSlot(text: CharArray, off: Int, len: Int): Int {
        var code = getHashCode(text, off, len)
        var pos = code and (keyTable.size - 1)
        var text2 = keyTable[pos]
        if (text2 != null && !equalsSlice(text, off, len, text2)) {
            val inc = ((code shr 8) + code) or 1
            do {
                code += inc
                pos = code and (keyTable.size - 1)
                text2 = keyTable[pos]
            } while (text2 != null && !equalsSlice(text, off, len, text2))
        }
        return pos
    }

    private fun getSlot(text: CharSequence): Int {
        var code = getHashCode(text)
        var pos = code and (keyTable.size - 1)
        var text2 = keyTable[pos]
        if (text2 != null && !equalsSeq(text, text2)) {
            val inc = ((code shr 8) + code) or 1
            do {
                code += inc
                pos = code and (keyTable.size - 1)
                text2 = keyTable[pos]
            } while (text2 != null && !equalsSeq(text, text2))
        }
        return pos
    }

    private fun rehash() {
        val newSize = keyTable.size shl 1
        val oldKeys = keyTable
        val oldValues = valueTable
        keyTable = arrayOfNulls(newSize)
        valueTable = arrayOfNulls(newSize)
        for (i in oldKeys.indices) {
            val text = oldKeys[i] ?: continue
            val slot = getSlot(text, 0, text.size)
            keyTable[slot] = text
            valueTable[slot] = oldValues[i]
        }
    }

    private fun equalsSlice(text1: CharArray, off: Int, len: Int, text2: CharArray): Boolean {
        if (len != text2.size) return false
        val limit = off + len
        if (ignoreCase) {
            var i = 0
            while (i < len) {
                val cp1 = CharacterUtils.codePointAt(text1, off + i, limit)
                val cp2 = CharacterUtils.codePointAt(text2, i, text2.size)
                if (CharacterUtils.toLowerCodePoint(cp1) != cp2) return false
                i += CharacterUtils.charCount(cp1)
            }
        } else {
            for (i in 0 until len) {
                if (text1[off + i] != text2[i]) return false
            }
        }
        return true
    }

    private fun equalsSeq(text1: CharSequence, text2: CharArray): Boolean {
        val len = text1.length
        if (len != text2.size) return false
        if (ignoreCase) {
            var i = 0
            while (i < len) {
                val cp1 = CharacterUtils.codePointAt(text1, i)
                val cp2 = CharacterUtils.codePointAt(text2, i, text2.size)
                if (CharacterUtils.toLowerCodePoint(cp1) != cp2) return false
                i += CharacterUtils.charCount(cp1)
            }
        } else {
            for (i in 0 until len) {
                if (text1[i] != text2[i]) return false
            }
        }
        return true
    }

    private fun getHashCode(text: CharArray, offset: Int, len: Int): Int {
        if (ignoreCase) {
            val stop = offset + len
            var code = 0
            var i = offset
            while (i < stop) {
                val cp = CharacterUtils.codePointAt(text, i, stop)
                code = code * 31 + CharacterUtils.toLowerCodePoint(cp)
                i += CharacterUtils.charCount(cp)
            }
            return code
        }
        return CharsRef.stringHashCode(text, offset, len)
    }

    private fun getHashCode(text: CharSequence): Int {
        var code = 0
        val len = text.length
        if (ignoreCase) {
            var i = 0
            while (i < len) {
                val cp = CharacterUtils.codePointAt(text, i)
                code = code * 31 + CharacterUtils.toLowerCodePoint(cp)
                i += CharacterUtils.charCount(cp)
            }
        } else {
            for (i in 0 until len) {
                code = code * 31 + text[i].code
            }
        }
        return code
    }

    /**
     * Entry iterator exposing zero-copy access to the current key array ([nextKey]) and
     * value ([currentValue], [setValue]).
     */
    public inner class EntryIterator internal constructor(
        private val allowModify: Boolean,
    ) : MutableIterator<MutableMap.MutableEntry<Any, V>> {
        private var pos: Int = -1
        private var lastPos: Int = -1

        init {
            goNext()
        }

        private fun goNext() {
            lastPos = pos
            pos++
            while (pos < keyTable.size && keyTable[pos] == null) {
                pos++
            }
        }

        override fun hasNext(): Boolean = pos < keyTable.size

        /** Advances and returns the next key array; callers must not mutate it. */
        public fun nextKey(): CharArray {
            goNext()
            return keyTable[lastPos]!!
        }

        /** Advances and returns the next key allocated as a `String`. */
        public fun nextKeyString(): String = nextKey().concatToString()

        /** Returns the value associated with the most recently returned key. */
        @Suppress("UNCHECKED_CAST")
        public fun currentValue(): V? = valueTable[lastPos] as V?

        /** Updates the value associated with the most recently returned key, returning the old value. */
        @Suppress("UNCHECKED_CAST")
        public fun setValue(value: V): V? {
            if (!allowModify) throw UnsupportedOperationException()
            val old = valueTable[lastPos] as V?
            valueTable[lastPos] = value
            return old
        }

        override fun next(): MutableMap.MutableEntry<Any, V> {
            goNext()
            return MapEntry(lastPos, allowModify)
        }

        override fun remove(): Unit = throw UnsupportedOperationException()
    }

    private inner class MapEntry(
        private val pos: Int,
        private val allowModify: Boolean,
    ) : MutableMap.MutableEntry<Any, V> {
        override val key: Any
            get() = keyTable[pos]!!.copyOf()

        @Suppress("UNCHECKED_CAST")
        override val value: V
            get() = valueTable[pos] as V

        @Suppress("UNCHECKED_CAST")
        override fun setValue(newValue: V): V {
            if (!allowModify) throw UnsupportedOperationException()
            val old = valueTable[pos] as V
            valueTable[pos] = newValue
            return old
        }

        override fun toString(): String {
            val k = keyTable[pos]!!.concatToString()
            val v = valueTable[pos]
            val vStr = if (v === this@CharArrayMap) "(this Map)" else v.toString()
            return "$k=$vStr"
        }
    }

    /**
     * Entry set view over this [CharArrayMap] returning [EntryIterator] instances.
     */
    public inner class EntrySet internal constructor(
        private val allowModify: Boolean,
    ) : AbstractMutableSet<MutableMap.MutableEntry<Any, V>>() {
        override fun iterator(): EntryIterator = EntryIterator(allowModify)

        override fun add(element: MutableMap.MutableEntry<Any, V>): Boolean =
            throw UnsupportedOperationException()

        override fun contains(element: MutableMap.MutableEntry<Any, V>): Boolean {
            val key = element.key
            val value = element.value
            val stored = this@CharArrayMap[key]
            return if (stored == null) value == null && containsKey(key) else stored == value
        }

        override fun remove(element: MutableMap.MutableEntry<Any, V>): Boolean =
            throw UnsupportedOperationException()

        override val size: Int
            get() = count

        override fun clear() {
            if (!allowModify) throw UnsupportedOperationException()
            this@CharArrayMap.clear()
        }
    }

    internal open class UnmodifiableCharArrayMap<V>(map: CharArrayMap<V>) : CharArrayMap<V>(map) {
        override fun clear() = throw UnsupportedOperationException()
        override fun put(key: Any, value: V): V? = throw UnsupportedOperationException()
        override fun put(text: CharArray, value: V): V? = throw UnsupportedOperationException()
        override fun put(text: CharSequence, value: V): V? = throw UnsupportedOperationException()
        override fun put(text: String, value: V): V? = throw UnsupportedOperationException()
        override fun remove(key: Any): V? = throw UnsupportedOperationException()
        override fun createEntrySet(): EntrySet = EntrySet(allowModify = false)
    }

    private class EmptyCharArrayMap<V> : UnmodifiableCharArrayMap<V>(CharArrayMap(0, false)) {
        override fun containsKey(text: CharArray, off: Int, len: Int): Boolean = false
        override fun containsKey(cs: CharSequence): Boolean = false
        override fun containsKey(key: Any): Boolean = false
        override fun get(text: CharArray, off: Int, len: Int): V? = null
        override fun get(cs: CharSequence): V? = null
        override fun get(key: Any): V? = null
    }

    public companion object {
        private const val INIT_SIZE: Int = 8
        private val EMPTY_MAP: CharArrayMap<Any?> = EmptyCharArrayMap()

        /** Returns an unmodifiable view backed by [map]. */
        @Suppress("UNCHECKED_CAST")
        public fun <V> unmodifiableMap(map: CharArrayMap<V>): CharArrayMap<V> {
            if (map === EMPTY_MAP || map.isEmpty()) return emptyMap()
            if (map is UnmodifiableCharArrayMap<*>) return map
            return UnmodifiableCharArrayMap(map)
        }

        /**
         * Returns a mutable copy of [map], preserving `ignoreCase` if [map] is a [CharArrayMap].
         */
        @Suppress("UNCHECKED_CAST")
        public fun <V> copy(map: Map<*, V>): CharArrayMap<V> {
            if (map === EMPTY_MAP) return emptyMap()
            if (map is CharArrayMap<*>) {
                val source = map as CharArrayMap<V>
                val copiedKeys = Array(source.keyTable.size) { idx -> source.keyTable[idx] }
                val copiedValues = Array(source.valueTable.size) { idx -> source.valueTable[idx] }
                return CharArrayMap(source).apply {
                    keyTable = copiedKeys
                    valueTable = copiedValues
                }
            }
            return CharArrayMap(map, false)
        }

        /** Returns the shared empty, unmodifiable [CharArrayMap]. */
        @Suppress("UNCHECKED_CAST")
        public fun <V> emptyMap(): CharArrayMap<V> = EMPTY_MAP as CharArrayMap<V>
    }
}

/**
 * Hash set storing character terms as `CharArray`s for allocation-free slice lookups (with
 * optional case-insensitive matching), matching Apache Lucene's
 * `org.apache.lucene.analysis.CharArraySet`.
 */
public open class CharArraySet internal constructor(
    internal val map: CharArrayMap<Any>,
) : AbstractMutableSet<Any>() {
    /** Creates a set sized to hold at least [startSize] terms. */
    public constructor(startSize: Int, ignoreCase: Boolean) : this(CharArrayMap(startSize, ignoreCase))

    /** Creates a set populated with the elements of [c]. */
    public constructor(c: Collection<*>, ignoreCase: Boolean) : this(c.size, ignoreCase) {
        for (element in c) {
            if (element != null) {
                add(element)
            }
        }
    }

    override fun clear() {
        map.clear()
    }

    /** Returns `true` if `text[off until off + len)` is present in this set. */
    public fun contains(text: CharArray, off: Int, len: Int): Boolean =
        map.containsKey(text, off, len)

    /** Returns `true` if [cs] is present in this set. */
    public fun contains(cs: CharSequence): Boolean =
        map.containsKey(cs)

    override fun contains(element: Any): Boolean =
        map.containsKey(element)

    /** Adds [text] to this set, returning `true` if it was not already present. */
    public open fun add(text: CharSequence): Boolean =
        map.put(text, PLACEHOLDER) == null

    /** Adds [text] to this set, returning `true` if it was not already present. */
    public open fun add(text: String): Boolean =
        map.put(text, PLACEHOLDER) == null

    /**
     * Adds [text] directly to this set, returning `true` if it was not already present.
     *
     * When `ignoreCase` is `true`, [text] is lowercased in place; callers must not mutate it
     * afterwards.
     */
    public open fun add(text: CharArray): Boolean =
        map.put(text, PLACEHOLDER) == null

    override fun add(element: Any): Boolean =
        map.put(element, PLACEHOLDER) == null

    override fun remove(element: Any): Boolean =
        throw UnsupportedOperationException()

    override val size: Int
        get() = map.size

    override fun iterator(): MutableIterator<Any> = map.originalKeys().iterator()

    override fun toString(): String {
        val sb = StringBuilder("[")
        for (item in this) {
            if (sb.length > 1) sb.append(", ")
            if (item is CharArray) {
                sb.append(item.concatToString())
            } else {
                sb.append(item)
            }
        }
        sb.append(']')
        return sb.toString()
    }

    public companion object {
        private val PLACEHOLDER: Any = Any()

        /** Shared empty, unmodifiable [CharArraySet]. */
        public val EMPTY_SET: CharArraySet = CharArraySet(CharArrayMap.emptyMap())

        /** Returns an unmodifiable view backed by [set]. */
        public fun unmodifiableSet(set: CharArraySet): CharArraySet {
            if (set === EMPTY_SET) return EMPTY_SET
            if (set.map is CharArrayMap.UnmodifiableCharArrayMap<*>) return set
            return CharArraySet(CharArrayMap.unmodifiableMap(set.map))
        }

        /**
         * Returns a mutable copy of [set], preserving `ignoreCase` if [set] is a [CharArraySet].
         */
        public fun copy(set: Set<*>): CharArraySet {
            if (set === EMPTY_SET) return EMPTY_SET
            if (set is CharArraySet) {
                return CharArraySet(CharArrayMap.copy(set.map))
            }
            return CharArraySet(set, false)
        }
    }
}
