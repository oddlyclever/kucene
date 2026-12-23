package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Always-empty analyzer/stream emitting no tokens, matching Apache Lucene's
 * `org.apache.lucene.analysis.miscellaneous.EmptyTokenStream`.
 */
public object EmptyTokenStream : Analyzer {
    override fun tokenize(fieldName: String, text: String): List<Token> = emptyList()
}

/**
 * Concatenates multiple token streams sequentially, shifting each subsequent stream's character
 * offsets by the cumulative end offset of all preceding streams and continuing token positions
 * across boundaries, matching Apache Lucene's
 * `org.apache.lucene.analysis.miscellaneous.ConcatenatingTokenStream`.
 *
 * @property sources ordered token streams to concatenate.
 * @property sourceEndOffsets optional explicit final offset of each source stream (useful when
 *   trailing whitespace/stop words extend past the last emitted token's `endOffset`); when `null`,
 *   each source's last token `endOffset` (or `0` if empty) is used.
 * @property sourceEndIncrements optional trailing position increments reported by `end()` on each
 *   source (e.g. skipped trailing stop-words), defaulting to `0` per source as in Lucene's
 *   `Tokenizer.end()`.
 */
public class ConcatenatingTokenStream(
    private val sources: List<List<Token>>,
    private val sourceEndOffsets: List<Int>? = null,
    private val sourceEndIncrements: List<Int>? = null,
) {
    /** Convenience constructor concatenating vararg token lists. */
    public constructor(vararg sources: List<Token>) : this(sources.toList(), null, null)

    init {
        if (sourceEndOffsets != null) {
            require(sourceEndOffsets.size == sources.size) {
                "sourceEndOffsets.size (${sourceEndOffsets.size}) must match sources.size (${sources.size})"
            }
        }
        if (sourceEndIncrements != null) {
            require(sourceEndIncrements.size == sources.size) {
                "sourceEndIncrements.size (${sourceEndIncrements.size}) must match sources.size (${sources.size})"
            }
        }
    }

    /** Returns the concatenated token list with adjusted offsets and positions. */
    public fun toList(): List<Token> {
        if (sources.isEmpty()) return emptyList()
        val out = ArrayList<Token>()
        var offsetIncrement = 0
        var lastEmittedPos = -1
        var prevSourceTrailingIncr = 1

        for (srcIdx in sources.indices) {
            val src = sources[srcIdx]
            if (src.isNotEmpty()) {
                for (tokIdx in src.indices) {
                    val tok = src[tokIdx]
                    val inPosIncr = if (tokIdx == 0) {
                        tok.position + 1
                    } else {
                        tok.position - src[tokIdx - 1].position
                    }
                    val effectiveIncr = if (srcIdx > 0 && tokIdx == 0) {
                        inPosIncr + prevSourceTrailingIncr
                    } else {
                        inPosIncr
                    }
                    lastEmittedPos = if (lastEmittedPos < 0) effectiveIncr - 1 else lastEmittedPos + effectiveIncr
                    out.add(
                        tok.copy(
                            position = lastEmittedPos,
                            startOffset = tok.startOffset + offsetIncrement,
                            endOffset = tok.endOffset + offsetIncrement,
                        ),
                    )
                }
            }
            val srcEnd = sourceEndOffsets?.get(srcIdx) ?: src.lastOrNull()?.endOffset ?: 0
            offsetIncrement += srcEnd
            prevSourceTrailingIncr = sourceEndIncrements?.get(srcIdx) ?: 0
        }
        return out
    }
}

/**
 * Circular lookahead/lookbehind character buffer over a streaming [CharSource] supporting random
 * lookback up to the last [freeBefore] position, matching Apache Lucene's
 * `org.apache.lucene.analysis.util.RollingCharBuffer`.
 */
public class RollingCharBuffer {
    /** Pull-based character chunk provider analogous to `java.io.Reader.read(char[], int, int)`. */
    public fun interface CharSource {
        /** Reads up to [length] characters into [dest] starting at [offset], or `-1` on EOF. */
        public fun read(dest: CharArray, offset: Int, length: Int): Int
    }

    private var source: CharSource = CharSource { _, _, _ -> -1 }
    private var buffer: CharArray = CharArray(512)
    private var nextWrite: Int = 0
    private var nextPos: Int = 0
    private var count: Int = 0
    private var end: Boolean = false

    /** Resets the ring buffer and attaches a new [source]. */
    public fun reset(source: CharSource) {
        this.source = source
        nextPos = 0
        nextWrite = 0
        count = 0
        end = false
    }

    /** Convenience overload wrapping an in-memory [CharSequence]. */
    public fun reset(text: CharSequence) {
        var cursor = 0
        reset(
            CharSource { dest, off, len ->
                if (cursor >= text.length) {
                    -1
                } else {
                    val n = minOf(len, text.length - cursor)
                    for (i in 0 until n) {
                        dest[off + i] = text[cursor + i]
                    }
                    cursor += n
                    n
                }
            },
        )
    }

    /**
     * Returns the character code unit at absolute [pos], or `-1` on EOF. [pos] may advance ahead of
     * the read frontier by at most 1 and must not refer to positions freed by [freeBefore].
     */
    public fun get(pos: Int): Int {
        if (pos == nextPos) {
            if (end) return -1
            if (count == buffer.size) {
                val newBuffer = CharArray(maxOf(1 + count, (buffer.size * 3) ushr 1))
                buffer.copyInto(newBuffer, destinationOffset = 0, startIndex = nextWrite, endIndex = buffer.size)
                buffer.copyInto(newBuffer, destinationOffset = buffer.size - nextWrite, startIndex = 0, endIndex = nextWrite)
                nextWrite = buffer.size
                buffer = newBuffer
            }
            if (nextWrite == buffer.size) {
                nextWrite = 0
            }
            val toRead = buffer.size - maxOf(count, nextWrite)
            val readCount = source.read(buffer, nextWrite, toRead)
            if (readCount <= 0) {
                end = true
                return -1
            }
            val ch = buffer[nextWrite].code
            nextWrite += readCount
            count += readCount
            nextPos += readCount
            return ch
        }
        require(pos < nextPos) { "Cannot read ahead past frontier: pos=$pos, nextPos=$nextPos" }
        require(nextPos - pos <= count) { "Position $pos was already freed (nextPos=$nextPos, count=$count)" }
        return buffer[getIndex(pos)].code
    }

    /** Returns a copy of [length] characters starting at [posStart]. */
    public fun get(posStart: Int, length: Int): CharArray {
        require(length > 0) { "length must be > 0, got $length" }
        require(inBounds(posStart)) { "posStart=$posStart length=$length out of bounds" }
        val startIndex = getIndex(posStart)
        val endIndex = getIndex(posStart + length)
        val result = CharArray(length)
        if (endIndex >= startIndex && length < buffer.size) {
            buffer.copyInto(result, destinationOffset = 0, startIndex = startIndex, endIndex = endIndex)
        } else {
            val part1 = buffer.size - startIndex
            buffer.copyInto(result, destinationOffset = 0, startIndex = startIndex, endIndex = buffer.size)
            buffer.copyInto(result, destinationOffset = part1, startIndex = 0, endIndex = length - part1)
        }
        return result
    }

    /** Marks all characters strictly before [pos] as no longer needed. */
    public fun freeBefore(pos: Int) {
        require(pos in 0..nextPos) { "pos=$pos out of bounds 0..$nextPos" }
        val newCount = nextPos - pos
        require(newCount <= count && newCount <= buffer.size) {
            "Invalid freeBefore($pos): newCount=$newCount, count=$count, bufSize=${buffer.size}"
        }
        count = newCount
    }

    private fun inBounds(pos: Int): Boolean = pos >= 0 && pos < nextPos && pos >= nextPos - count

    private fun getIndex(pos: Int): Int {
        var index = nextWrite - (nextPos - pos)
        if (index < 0) index += buffer.size
        return index
    }
}

/**
 * Mutable character buffer exposing direct backing-array access (`buf` / [getArray]) without
 * intermediate copies, matching Apache Lucene's `org.apache.lucene.analysis.util.OpenStringBuilder`.
 */
public open class OpenStringBuilder : Appendable, CharSequence {
    /** Direct backing character array; only indices `0 until length` hold valid content. */
    public var buf: CharArray
        protected set

    /** Active character count stored in [buf]. */
    public var len: Int = 0
        protected set

    /** Creates an empty builder with initial capacity `32`. */
    public constructor() : this(32)

    /** Creates an empty builder with initial [size] capacity. */
    public constructor(size: Int) {
        buf = CharArray(size)
    }

    /** Wraps an existing [arr] whose active prefix has length [len]. */
    public constructor(arr: CharArray, len: Int) {
        buf = arr
        this.len = len
    }

    /** Sets active character count to [len] without clearing the backing array. */
    public fun setLength(len: Int) {
        this.len = len
    }

    /** Replaces the backing array and active length with [arr] and [end]. */
    public fun set(arr: CharArray, end: Int) {
        this.buf = arr
        this.len = end
    }

    /** Returns the backing character array. */
    public fun getArray(): CharArray = buf

    /** Returns the active character count. */
    public fun size(): Int = len

    override val length: Int
        get() = len

    /** Returns the current backing array capacity. */
    public fun capacity(): Int = buf.size

    override fun get(index: Int): Char = buf[index]

    /** Updates the character at [index] to [ch]. */
    public fun setCharAt(index: Int, ch: Char) {
        buf[index] = ch
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        throw UnsupportedOperationException("subSequence not supported")

    override fun append(value: CharSequence?): OpenStringBuilder {
        val csq = value ?: "null"
        return append(csq, 0, csq.length)
    }

    override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): OpenStringBuilder {
        val csq = value ?: "null"
        reserve(endIndex - startIndex)
        for (i in startIndex until endIndex) {
            unsafeWrite(csq[i])
        }
        return this
    }

    override fun append(value: Char): OpenStringBuilder {
        write(value)
        return this
    }

    /** Appends [b] without checking capacity (caller must call [reserve] first). */
    public fun unsafeWrite(b: Char) {
        buf[len++] = b
    }

    /** Appends [b] cast to `Char` without checking capacity. */
    public fun unsafeWrite(b: Int) {
        unsafeWrite(Char(b))
    }

    /** Copies `b[off until off + len]` into the buffer without bounds/capacity checks. */
    public fun unsafeWrite(b: CharArray, off: Int, len: Int) {
        b.copyInto(buf, destinationOffset = this.len, startIndex = off, endIndex = off + len)
        this.len += len
    }

    protected open fun resize(len: Int) {
        buf = buf.copyOf(maxOf(buf.size shl 1, len))
    }

    /** Ensures capacity for at least [num] additional characters beyond [len]. */
    public fun reserve(num: Int) {
        if (len + num > buf.size) resize(len + num)
    }

    /** Appends single character [b], growing [buf] if needed. */
    public fun write(b: Char) {
        if (len >= buf.size) resize(len + 1)
        unsafeWrite(b)
    }

    /** Appends integer code unit [b] cast to `Char`. */
    public fun write(b: Int) {
        write(Char(b))
    }

    /** Appends all characters of [b]. */
    public fun write(b: CharArray) {
        write(b, 0, b.size)
    }

    /** Appends `b[off until off + len]`, growing [buf] if needed. */
    public fun write(b: CharArray, off: Int, len: Int) {
        reserve(len)
        unsafeWrite(b, off, len)
    }

    /** Appends characters from [arr] matching Lucene's `write(OpenStringBuilder)`. */
    public fun write(arr: OpenStringBuilder) {
        write(arr.buf, 0, len)
    }

    /** Appends string [s], growing [buf] if needed. */
    public fun write(s: String) {
        reserve(s.length)
        for (i in s.indices) {
            buf[len + i] = s[i]
        }
        len += s.length
    }

    /** No-op flush for stream compatibility. */
    public fun flush() {}

    /** Resets active length to zero while preserving capacity. */
    public fun reset() {
        len = 0
    }

    /** Returns an exact copy of the active characters `0 until len`. */
    public fun toCharArray(): CharArray = buf.copyOfRange(0, len)

    override fun toString(): String = buf.concatToString(0, len)
}

/**
 * Array-backed character iterator supporting bounded slice traversal (`first`, `next`, `last`,
 * `previous`, `setIndex`), matching Apache Lucene's
 * `org.apache.lucene.analysis.util.CharArrayIterator`.
 */
public open class CharArrayIterator {
    private var array: CharArray = EMPTY_CHARS
    private var start: Int = 0
    private var index: Int = 0
    private var length: Int = 0
    private var limit: Int = 0

    /** Returns the backing character array. */
    public fun getText(): CharArray = array

    /** Returns the inclusive start offset within [getText]. */
    public fun getStart(): Int = start

    /** Returns the slice length in characters. */
    public fun getLength(): Int = length

    /** Configures traversal over `array[start until start + length]`. */
    public fun setText(array: CharArray, start: Int, length: Int) {
        this.array = array
        this.start = start
        this.index = start
        this.length = length
        this.limit = start + length
    }

    /** Optional subclass transformation hook invoked on yielded characters (identity by default). */
    protected open fun transformChar(ch: Char): Char = ch

    /** Returns the character at the current position, or [DONE] when positioned at [getEndIndex]. */
    public fun current(): Char = if (index == limit) DONE else transformChar(array[index])

    /** Moves to the start of the slice and returns its character (or [DONE] if empty). */
    public fun first(): Char {
        index = start
        return current()
    }

    /** Returns the relative beginning index (`0`). */
    public fun getBeginIndex(): Int = 0

    /** Returns the relative exclusive end index ([getLength]). */
    public fun getEndIndex(): Int = length

    /** Returns the current relative index in `0..length`. */
    public fun getIndex(): Int = index - start

    /** Moves to the last character of the slice (or start if empty) and returns [current]. */
    public fun last(): Char {
        index = if (limit == start) limit else limit - 1
        return current()
    }

    /** Advances by one character and returns the new [current] character or [DONE]. */
    public fun next(): Char {
        return if (++index >= limit) {
            index = limit
            DONE
        } else {
            current()
        }
    }

    /** Moves backward by one character and returns the new [current] character, or [DONE] at start. */
    public fun previous(): Char {
        return if (--index < start) {
            index = start
            DONE
        } else {
            current()
        }
    }

    /** Moves to relative [position] in `0..length`, throwing [IllegalArgumentException] if out of range. */
    public fun setIndex(position: Int): Char {
        if (position < getBeginIndex() || position > getEndIndex()) {
            throw IllegalArgumentException("Illegal Position: $position")
        }
        index = start + position
        return current()
    }

    private fun copyStateTo(target: CharArrayIterator) {
        target.array = array
        target.start = start
        target.index = index
        target.length = length
        target.limit = limit
    }

    /** Returns an independent copy preserving the backing slice and current cursor position. */
    public open fun copy(): CharArrayIterator = object : CharArrayIterator() {
        override fun transformChar(ch: Char): Char = this@CharArrayIterator.transformChar(ch)
    }.also { clone -> copyStateTo(clone) }

    public companion object {
        /** Sentinel character returned past the end or before the beginning of an iteration range. */
        public const val DONE: Char = '\uFFFF'

        private val EMPTY_CHARS = CharArray(0)

        /**
         * Returns a [CharArrayIterator] configured for sentence boundary iteration, matching Apache
         * Lucene's `CharArrayIterator.newSentenceInstance()`.
         */
        public fun newSentenceInstance(): CharArrayIterator = CharArrayIterator()

        /**
         * Returns a [CharArrayIterator] configured for word boundary iteration, matching Apache
         * Lucene's `CharArrayIterator.newWordInstance()`.
         */
        public fun newWordInstance(): CharArrayIterator = CharArrayIterator()
    }
}


/**
 * Sentence boundary locator consumed by [SegmentingTokenizerBase], returning monotonically
 * increasing UTF-16 split offsets `[0, ..., length]`.
 */
public fun interface SentenceBreaker {
    /** Returns sentence boundary offsets within `text[offset until offset + length]`. */
    public fun sentenceBoundaries(text: CharArray, offset: Int, length: Int): IntArray
}

/**
 * Abstract base class for sentence-then-word segmenting tokenizers, matching Apache Lucene's
 * `org.apache.lucene.analysis.util.SegmentingTokenizerBase`.
 */
public abstract class SegmentingTokenizerBase(
    private val sentenceBreaker: SentenceBreaker,
) : Analyzer {
    /** Returns `true` if [ch] is an unambiguous safe buffer split boundary (`\r`, `\n`, `\u0085`, `\u2028`, `\u2029`). */
    protected open fun isSafeEnd(ch: Char): Boolean = when (ch) {
        '\r', '\n', '\u0085', '\u2028', '\u2029' -> true
        else -> false
    }

    /**
     * Emits words for the sentence span `buffer[sentenceStart until sentenceEnd)` by invoking
     * [emit] with `(term, startOffset, endOffset)`.
     */
    protected abstract fun tokenizeSentence(
        buffer: CharArray,
        sentenceStart: Int,
        sentenceEnd: Int,
        emit: (term: String, startOffset: Int, endOffset: Int) -> Unit,
    )

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val chars = text.toCharArray()
        val bounds = sentenceBreaker.sentenceBoundaries(chars, 0, chars.size)
        if (bounds.size < 2) return emptyList()
        val out = ArrayList<Token>()
        var pos = 0
        for (i in 0 until bounds.size - 1) {
            val sStart = bounds[i]
            val sEnd = bounds[i + 1]
            if (sEnd <= sStart) continue
            tokenizeSentence(chars, sStart, sEnd) { term, startOffset, endOffset ->
                out.add(Token(term = term, position = pos++, startOffset = startOffset, endOffset = endOffset))
            }
        }
        return out
    }
}
