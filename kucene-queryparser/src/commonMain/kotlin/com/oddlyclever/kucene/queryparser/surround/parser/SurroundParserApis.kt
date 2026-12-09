package com.oddlyclever.kucene.queryparser.surround.parser

import com.oddlyclever.kucene.queryparser.charstream.CharStream

/**
 * Thrown when Surround query syntax parsing fails, matching Apache Lucene's
 * `org.apache.lucene.queryparser.surround.parser.ParseException`.
 */
public open class ParseException(
    message: String = "",
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Lexical scanner error for Surround syntax, matching Apache Lucene's
 * `org.apache.lucene.queryparser.surround.parser.TokenMgrError`.
 */
public open class TokenMgrError(
    message: String = "",
    public val errorCode: Int = LEXICAL_ERROR,
) : Error(message) {
    public companion object {
        /** Lexical error code (`0`). */
        public const val LEXICAL_ERROR: Int = 0

        /** Static lexer creation failure code (`1`). */
        public const val STATIC_LEXER_ERROR: Int = 1

        /** Invalid lexical state code (`2`). */
        public const val INVALID_LEXICAL_STATE: Int = 2

        /** Infinite lexer loop code (`3`). */
        public const val LOOP_DETECTED: Int = 3
    }
}

/**
 * Token IDs and lexical states matching Apache Lucene's
 * `org.apache.lucene.queryparser.surround.parser.QueryParserConstants`.
 */
public interface QueryParserConstants {
    public companion object {
        /** End of input (`0`). */
        public const val EOF: Int = 0
        public const val _NUM_CHAR: Int = 1
        public const val _TERM_CHAR: Int = 2
        public const val _WHITESPACE: Int = 3
        public const val _STAR: Int = 4
        public const val _ONE_CHAR: Int = 5
        public const val _DISTOP_NUM: Int = 6
        public const val OR: Int = 8
        public const val AND: Int = 9
        public const val NOT: Int = 10
        public const val W: Int = 11
        public const val N: Int = 12
        public const val LPAREN: Int = 13
        public const val RPAREN: Int = 14
        public const val COMMA: Int = 15
        public const val COLON: Int = 16
        public const val CARAT: Int = 17
        public const val TRUNCQUOTED: Int = 18
        public const val QUOTED: Int = 19
        public const val SUFFIXTERM: Int = 20
        public const val TRUNCTERM: Int = 21
        public const val TERM: Int = 22
        public const val NUMBER: Int = 23

        /** Boost lexical state (`0`). */
        public const val Boost: Int = 0

        /** Default lexical state (`1`). */
        public const val DEFAULT: Int = 1
    }
}

/** Token emitted by Surround [QueryParserTokenManager]. */
public data class SurroundLexerToken(
    public val kind: Int,
    public val image: String,
    public val beginColumn: Int,
    public val endColumn: Int,
)

/**
 * Pure-Kotlin lexical token manager over a [CharStream] for Surround proximity query syntax,
 * matching Apache Lucene's `org.apache.lucene.queryparser.surround.parser.QueryParserTokenManager`.
 */
public class QueryParserTokenManager(
    private var stream: CharStream,
) : QueryParserConstants {
    private var lexState: Int = QueryParserConstants.DEFAULT

    /** Reinitializes scanning with [newStream]. */
    public fun reInit(newStream: CharStream, state: Int = QueryParserConstants.DEFAULT) {
        stream = newStream
        lexState = state
    }

    private fun readOrNull(): Char? = try {
        stream.readChar()
    } catch (_: IllegalStateException) {
        null
    }

    private fun beginTokenOrNull(): Char? = try {
        stream.BeginToken()
    } catch (_: IllegalStateException) {
        null
    }

    private fun isWs(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r'

    /** Reads the next Surround [SurroundLexerToken], or an `EOF` token when exhausted. */
    public fun nextToken(): SurroundLexerToken {
        while (true) {
            val ch = beginTokenOrNull() ?: return SurroundLexerToken(
                QueryParserConstants.EOF,
                "",
                stream.getBeginColumn(),
                stream.getEndColumn(),
            )
            if (isWs(ch)) continue

            if (lexState == QueryParserConstants.Boost && ch in '0'..'9') {
                var seenDot = false
                while (true) {
                    val c = readOrNull() ?: break
                    if (c in '0'..'9') continue
                    if (!seenDot && c == '.') {
                        seenDot = true
                        continue
                    }
                    stream.backup(1)
                    break
                }
                lexState = QueryParserConstants.DEFAULT
                return SurroundLexerToken(QueryParserConstants.NUMBER, stream.GetImage(), stream.getBeginColumn(), stream.getEndColumn())
            }
            lexState = QueryParserConstants.DEFAULT

            return when (ch) {
                '(' -> SurroundLexerToken(QueryParserConstants.LPAREN, "(", stream.getBeginColumn(), stream.getEndColumn())
                ')' -> SurroundLexerToken(QueryParserConstants.RPAREN, ")", stream.getBeginColumn(), stream.getEndColumn())
                ',' -> SurroundLexerToken(QueryParserConstants.COMMA, ",", stream.getBeginColumn(), stream.getEndColumn())
                ':' -> SurroundLexerToken(QueryParserConstants.COLON, ":", stream.getBeginColumn(), stream.getEndColumn())
                '^' -> {
                    lexState = QueryParserConstants.Boost
                    SurroundLexerToken(QueryParserConstants.CARAT, "^", stream.getBeginColumn(), stream.getEndColumn())
                }
                '"' -> {
                    while (true) {
                        val c = readOrNull() ?: break
                        if (c == '"') break
                    }
                    val img = stream.GetImage()
                    val tail = readOrNull()
                    val kind = if (tail == '*') {
                        SurroundLexerToken(QueryParserConstants.TRUNCQUOTED, stream.GetImage(), stream.getBeginColumn(), stream.getEndColumn())
                    } else {
                        if (tail != null) stream.backup(1)
                        SurroundLexerToken(QueryParserConstants.QUOTED, img, stream.getBeginColumn(), stream.getEndColumn())
                    }
                    kind
                }
                else -> scanWordOrOp()
            }
        }
    }

    /** Tokenizes all remaining Surround tokens up to `EOF`. */
    public fun tokenizeAll(): List<SurroundLexerToken> {
        val out = ArrayList<SurroundLexerToken>()
        while (true) {
            val tok = nextToken()
            if (tok.kind == QueryParserConstants.EOF) break
            out.add(tok)
        }
        return out
    }

    private fun scanWordOrOp(): SurroundLexerToken {
        while (true) {
            val c = readOrNull() ?: break
            if (isWs(c) || c in "(),:^\"") {
                stream.backup(1)
                break
            }
        }
        val img = stream.GetImage()
        val upper = img.uppercase()
        val kind = when {
            upper == "OR" -> QueryParserConstants.OR
            upper == "AND" -> QueryParserConstants.AND
            upper == "NOT" -> QueryParserConstants.NOT
            matchesDistOp(upper, 'W') -> QueryParserConstants.W
            matchesDistOp(upper, 'N') -> QueryParserConstants.N
            img.endsWith('*') && img.length > 1 && img.dropLast(1).none { it == '*' || it == '?' } ->
                QueryParserConstants.SUFFIXTERM
            img.contains('*') || img.contains('?') -> QueryParserConstants.TRUNCTERM
            else -> QueryParserConstants.TERM
        }
        return SurroundLexerToken(kind, img, stream.getBeginColumn(), stream.getEndColumn())
    }

    private fun matchesDistOp(upper: String, suffix: Char): Boolean {
        if (upper.isEmpty() || upper.last() != suffix) return false
        for (i in 0 until upper.length - 1) {
            if (upper[i] !in '0'..'9') return false
        }
        return true
    }
}
