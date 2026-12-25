package com.oddlyclever.kucene.analysis.icu.dictionary

/**
 * Bidirectional iteration over UTF-16 text with a cursor, with the contract of `java.text.CharacterIterator`:
 * [current] is [DONE] when the index is at [getEndIndex], and moving past either end returns [DONE].
 */
public interface CharacterIterator {
    /** Moves to [getBeginIndex] and returns that character, or [DONE] for empty text. */
    public fun first(): Char

    /** Moves to the last character and returns it, or [DONE] for empty text. */
    public fun last(): Char

    /** The character at the index, or [DONE] at the end. */
    public fun current(): Char

    /** Advances one character and returns the new current one, or [DONE]. */
    public fun next(): Char

    /** Moves back one character and returns it, or [DONE] at the beginning. */
    public fun previous(): Char

    /** Moves to [position] and returns the character there, or [DONE] at the end. */
    public fun setIndex(position: Int): Char

    /** The first index. */
    public fun getBeginIndex(): Int

    /** The index after the last character. */
    public fun getEndIndex(): Int

    /** The current index. */
    public fun getIndex(): Int

    public companion object {
        /** `java.text.CharacterIterator.DONE`. */
        public const val DONE: Char = '￿'
    }
}

/** A [CharacterIterator] over [text] from [begin] (inclusive) to [end] (exclusive), like `java.text.StringCharacterIterator`. */
public class StringCharacterIterator(
    private val text: CharSequence,
    private val begin: Int = 0,
    private val end: Int = text.length,
    position: Int = begin,
) : CharacterIterator {
    private var index = position

    init {
        require(begin in 0..end && end <= text.length && position in begin..end) { "Invalid substring range" }
    }

    override fun first(): Char {
        index = begin
        return current()
    }

    override fun last(): Char {
        index = if (end > begin) end - 1 else end
        return current()
    }

    override fun current(): Char = if (index in begin until end) text[index] else CharacterIterator.DONE

    override fun next(): Char {
        if (index < end - 1) {
            index++
            return text[index]
        }
        index = end
        return CharacterIterator.DONE
    }

    override fun previous(): Char {
        if (index > begin) {
            index--
            return text[index]
        }
        return CharacterIterator.DONE
    }

    override fun setIndex(position: Int): Char {
        require(position in begin..end) { "Invalid index" }
        index = position
        return current()
    }

    override fun getBeginIndex(): Int = begin

    override fun getEndIndex(): Int = end

    override fun getIndex(): Int = index
}

/**
 * Reads code points from a [CharacterIterator] the way ICU's `UCharacterIterator.getInstance(CharacterIterator)`
 * does, including its treatment of U+FFFF as the end of the text.
 */
internal class CodePointReader(private val iterator: CharacterIterator) {
    private fun nextUnit(): Int {
        val c = iterator.current()
        iterator.next()
        return if (c == CharacterIterator.DONE) DONE else c.code
    }

    private fun previousUnit(): Int {
        val c = iterator.previous()
        return if (c == CharacterIterator.DONE) DONE else c.code
    }

    fun nextCodePoint(): Int {
        val c1 = nextUnit()
        if (c1 in 0xD800..0xDBFF) {
            val c2 = nextUnit()
            if (c2 in 0xDC00..0xDFFF) return ((c1 - 0xD800) shl 10) + (c2 - 0xDC00) + 0x10000
            if (c2 != DONE) previousUnit()
        }
        return c1
    }

    companion object {
        const val DONE = -1
    }
}

/**
 * Finds dictionary words at the start of a text, like ICU's `com.ibm.icu.impl.breakiter.DictionaryMatcher`, which
 * ICU's dictionary break engines run against.
 */
public abstract class DictionaryMatcher {
    /**
     * Reads up to [maxLength] code points from [text], advancing it, and records each dictionary word that is a prefix
     * of them: its length in code points in [lengths] and, when [values] is given, its value, up to [limit] words.
     * The number of words is stored in `count[0]`. Returns the number of code points read.
     */
    public abstract fun matches(text: CharacterIterator, maxLength: Int, lengths: IntArray, count: IntArray, limit: Int, values: IntArray? = null): Int

    /** [TRIE_TYPE_BYTES] or [TRIE_TYPE_UCHARS]. */
    public abstract fun getType(): Int

    public companion object {
        /** `DictionaryData.TRIE_TYPE_BYTES`. */
        public const val TRIE_TYPE_BYTES: Int = 0

        /** `DictionaryData.TRIE_TYPE_UCHARS`. */
        public const val TRIE_TYPE_UCHARS: Int = 1
    }
}

/** ICU's `BytesDictionaryMatcher`: a byte trie over code points shifted by an offset into one byte. */
internal class BytesDictionaryMatcher(private val characters: ByteArray, private val transform: Int) : DictionaryMatcher() {
    init {
        require(transform and TRANSFORM_TYPE_MASK == TRANSFORM_TYPE_OFFSET) { "Unsupported dictionary transform $transform" }
    }

    private fun transform(c: Int): Int {
        if (c == 0x200D) return 0xFF
        if (c == 0x200C) return 0xFE
        val delta = c - (transform and TRANSFORM_OFFSET_MASK)
        return if (delta < 0 || 0xFD < delta) -1 else delta
    }

    override fun matches(text: CharacterIterator, maxLength: Int, lengths: IntArray, count: IntArray, limit: Int, values: IntArray?): Int {
        val reader = CodePointReader(text)
        val trie = BytesTrie(characters, 0)
        var c = reader.nextCodePoint()
        if (c == CodePointReader.DONE) return 0
        var result = trie.first(transform(c))
        var numChars = 1
        var found = 0
        while (true) {
            if (result.hasValue()) {
                if (found < limit) {
                    if (values != null) values[found] = trie.getValue()
                    lengths[found] = numChars
                    found++
                }
                if (result == TrieResult.FinalValue) break
            } else if (result == TrieResult.NoMatch) {
                break
            }
            if (numChars >= maxLength) break
            c = reader.nextCodePoint()
            if (c == CodePointReader.DONE) break
            ++numChars
            result = trie.next(transform(c))
        }
        count[0] = found
        return numChars
    }

    override fun getType(): Int = TRIE_TYPE_BYTES

    companion object {
        const val TRANSFORM_TYPE_OFFSET = 0x1000000
        const val TRANSFORM_TYPE_MASK = 0x7f000000
        const val TRANSFORM_OFFSET_MASK = 0x1fffff
    }
}

/** ICU's `CharsDictionaryMatcher`: a UTF-16 trie, with values (word costs) for CJK. */
internal class CharsDictionaryMatcher(private val characters: CharSequence) : DictionaryMatcher() {
    override fun matches(text: CharacterIterator, maxLength: Int, lengths: IntArray, count: IntArray, limit: Int, values: IntArray?): Int {
        val reader = CodePointReader(text)
        val trie = CharsTrie(characters, 0)
        var c = reader.nextCodePoint()
        if (c == CodePointReader.DONE) return 0
        var result = trie.firstForCodePoint(c)
        var numChars = 1
        var found = 0
        while (true) {
            if (result.hasValue()) {
                if (found < limit) {
                    if (values != null) values[found] = trie.getValue()
                    lengths[found] = numChars
                    found++
                }
                if (result == TrieResult.FinalValue) break
            } else if (result == TrieResult.NoMatch) {
                break
            }
            if (numChars >= maxLength) break
            c = reader.nextCodePoint()
            if (c == CodePointReader.DONE) break
            ++numChars
            result = trie.nextForCodePoint(c)
        }
        count[0] = found
        return numChars
    }

    override fun getType(): Int = TRIE_TYPE_UCHARS
}

/**
 * The binary dictionary files ICU's break iterators use (`thaidict.dict`, `laodict.dict`, `khmerdict.dict`,
 * `burmesedict.dict`, `cjdict.dict`), keyed as ICU's `brkitr` resource keys them.
 */
public interface ICUDictionarySource {
    /** The ICU data file for the dictionary key (`Thai`, `Laoo`, `Khmr`, `Mymr`, `Hani`, `Hira`, `Kana`), or null. */
    public fun dictionaryFile(key: String): ByteArray?
}

/**
 * Where ICU dictionary break engines find their dictionaries, like ICU's `DictionaryData.loadDictionaryFor`. The data
 * ships in the optional `com.oddlyclever.kucene:kucene-analysis-icu-dictionaries` artifact; call [register] with its source
 * once at startup. Without it, [loadDictionaryFor] returns null and the tokenizer refuses text that needs a dictionary.
 */
public object ICUDictionaries {
    private var source: ICUDictionarySource? = null
    private val cache = HashMap<String, DictionaryMatcher?>()

    /** Makes [dictionaries] the source of dictionary data. */
    public fun register(dictionaries: ICUDictionarySource) {
        source = dictionaries
        cache.clear()
    }

    /** Whether a dictionary source is registered. */
    public val isAvailable: Boolean get() = source != null

    /**
     * The matcher for ICU dictionary key [key] (`Thai`, `Laoo`, `Khmr`, `Mymr`, `Hani`, `Hira`, `Kana`), or null when
     * no source is registered or it has no such dictionary.
     *
     * @throws IllegalArgumentException if the registered data is not an ICU dictionary file.
     */
    public fun loadDictionaryFor(key: String): DictionaryMatcher? {
        val s = source ?: return null
        cache[key]?.let { return it }
        val bytes = s.dictionaryFile(key) ?: return null
        return parse(bytes).also { cache[key] = it }
    }

    /** Reads an ICU `.dict` file: the ICU data header, the `Dict` indexes, then a byte or UTF-16 trie. */
    internal fun parse(bytes: ByteArray): DictionaryMatcher? {
        fun u16(i: Int, big: Boolean) = if (big) ((bytes[i].toInt() and 0xff) shl 8) or (bytes[i + 1].toInt() and 0xff) else ((bytes[i + 1].toInt() and 0xff) shl 8) or (bytes[i].toInt() and 0xff)
        require(bytes.size > 32 && (bytes[2].toInt() and 0xff) == 0xda && (bytes[3].toInt() and 0xff) == 0x27) { "Not an ICU data file" }
        val bigEndian = bytes[8].toInt() != 0
        val headerSize = u16(0, bigEndian)
        val format = CharArray(4) { (bytes[12 + it].toInt() and 0xff).toChar() }.concatToString()
        require(format == "Dict") { "Not an ICU dictionary file: data format $format" }
        fun i32(i: Int): Int = if (bigEndian) {
            ((bytes[i].toInt() and 0xff) shl 24) or ((bytes[i + 1].toInt() and 0xff) shl 16) or ((bytes[i + 2].toInt() and 0xff) shl 8) or (bytes[i + 3].toInt() and 0xff)
        } else {
            ((bytes[i + 3].toInt() and 0xff) shl 24) or ((bytes[i + 2].toInt() and 0xff) shl 16) or ((bytes[i + 1].toInt() and 0xff) shl 8) or (bytes[i].toInt() and 0xff)
        }
        val base = headerSize
        val indexes = IntArray(IX_COUNT) { i32(base + 4 * it) }
        val offset = indexes[IX_STRING_TRIE_OFFSET]
        require(offset >= 4 * IX_COUNT) { "Bad dictionary trie offset $offset" }
        val trieType = indexes[IX_TRIE_TYPE] and TRIE_TYPE_MASK
        val totalSize = indexes[IX_TOTAL_SIZE] - offset
        val start = base + offset
        return when (trieType) {
            DictionaryMatcher.TRIE_TYPE_BYTES -> BytesDictionaryMatcher(bytes.copyOfRange(start, start + totalSize), indexes[IX_TRANSFORM])
            DictionaryMatcher.TRIE_TYPE_UCHARS -> {
                require(totalSize % 2 == 0) { "Odd UTF-16 dictionary size $totalSize" }
                val chars = CharArray(totalSize / 2) { u16(start + 2 * it, bigEndian).toChar() }
                CharsDictionaryMatcher(chars.concatToString())
            }
            else -> null
        }
    }

    private const val IX_STRING_TRIE_OFFSET = 0
    private const val IX_TOTAL_SIZE = 3
    private const val IX_TRIE_TYPE = 4
    private const val IX_TRANSFORM = 5
    private const val IX_COUNT = 8
    private const val TRIE_TYPE_MASK = 7
}
