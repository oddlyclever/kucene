package com.oddlyclever.kucene.queryparser.charstream

/**
 * Character stream contract feeding query-parser token managers, matching Apache Lucene's
 * `org.apache.lucene.queryparser.charstream.CharStream`.
 */
public interface CharStream {
    /** Reads the next character, throwing if end-of-input has been reached. */
    public fun readChar(): Char

    /** Returns the 1-based column number of the final character in the current token. */
    public fun getEndColumn(): Int

    /** Returns the 1-based line number of the final character in the current token. */
    public fun getEndLine(): Int

    /** Returns the 1-based column number of the first character in the current token. */
    public fun getBeginColumn(): Int

    /** Returns the 1-based line number of the first character in the current token. */
    public fun getBeginLine(): Int

    /** Pushes back [amount] recently read characters into the stream. */
    public fun backup(amount: Int)

    /** Begins scanning a new token and returns its first character. */
    public fun BeginToken(): Char

    /** Returns the string slice accumulated since the most recent [BeginToken] call. */
    public fun GetImage(): String

    /** Returns the trailing [len] characters accumulated in the stream buffer. */
    public fun GetSuffix(len: Int): CharArray

    /** Releases internal stream state after scanning completes. */
    public fun Done()
}

/**
 * Pure-Kotlin fast character stream over in-memory text, matching Apache Lucene's
 * `org.apache.lucene.queryparser.charstream.FastCharStream`.
 */
public class FastCharStream(
    private val input: String,
) : CharStream {
    private var buffer: CharArray = input.toCharArray()
    private var bufferLength: Int = buffer.size
    private var bufferPosition: Int = 0
    private var tokenStart: Int = 0
    private var bufferStart: Int = 0

    override fun readChar(): Char {
        if (bufferPosition >= bufferLength) {
            throw IllegalStateException("EOF")
        }
        return buffer[bufferPosition++]
    }

    override fun BeginToken(): Char {
        tokenStart = bufferPosition
        return readChar()
    }

    override fun backup(amount: Int) {
        bufferPosition -= amount
        if (bufferPosition < 0) bufferPosition = 0
    }

    override fun GetImage(): String =
        buffer.concatToString(tokenStart, bufferPosition)

    override fun GetSuffix(len: Int): CharArray {
        val value = CharArray(len)
        val srcPos = maxOf(0, bufferPosition - len)
        buffer.copyInto(value, destinationOffset = 0, startIndex = srcPos, endIndex = bufferPosition)
        return value
    }

    override fun Done() {
        buffer = CharArray(0)
        bufferLength = 0
        bufferPosition = 0
        tokenStart = 0
        bufferStart = 0
    }

    override fun getEndColumn(): Int = bufferStart + bufferPosition

    override fun getEndLine(): Int = 1

    override fun getBeginColumn(): Int = bufferStart + tokenStart

    override fun getBeginLine(): Int = 1
}
