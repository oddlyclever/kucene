package com.oddlyclever.kucene.queryparser.classic

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryBuilder
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.queryparser.DefaultOperator
import com.oddlyclever.kucene.queryparser.QueryParser
import com.oddlyclever.kucene.queryparser.charstream.CharStream
import com.oddlyclever.kucene.queryparser.charstream.FastCharStream

/**
 * Thrown when classic query syntax parsing fails, matching Apache Lucene's
 * `org.apache.lucene.queryparser.classic.ParseException`.
 */
public open class ParseException(
    message: String = "",
    cause: Throwable? = null,
) : Exception(message, cause) {
    public companion object {
        /** Escapes special characters in [str] for readable parse error messages. */
        public fun addEscapes(str: String): String = buildString(str.length + 8) {
            for (ch in str) {
                when (ch) {
                    '\b' -> append("\\b")
                    '\t' -> append("\\t")
                    '\n' -> append("\\n")
                    '\u000C' -> append("\\f")
                    '\r' -> append("\\r")
                    '\"' -> append("\\\"")
                    '\'' -> append("\\'")
                    '\\' -> append("\\\\")
                    else -> if (ch.code < 0x20 || ch.code > 0x7e) {
                        val s = "0000" + ch.code.toString(16)
                        append("\\u").append(s.substring(s.length - 4))
                    } else {
                        append(ch)
                    }
                }
            }
        }
    }
}

/**
 * Lexical scanner error matching Apache Lucene's `org.apache.lucene.queryparser.classic.TokenMgrError`.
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
 * Token IDs and lexical state constants matching Apache Lucene's
 * `org.apache.lucene.queryparser.classic.QueryParserConstants`.
 */
public interface QueryParserConstants {
    public companion object {
        /** End of input (`0`). */
        public const val EOF: Int = 0
        public const val _NUM_CHAR: Int = 1
        public const val _ESCAPED_CHAR: Int = 2
        public const val _TERM_START_CHAR: Int = 3
        public const val _TERM_CHAR: Int = 4
        public const val _WHITESPACE: Int = 5
        public const val _QUOTED_CHAR: Int = 6
        public const val AND: Int = 8
        public const val OR: Int = 9
        public const val NOT: Int = 10
        public const val PLUS: Int = 11
        public const val MINUS: Int = 12
        public const val BAREOPER: Int = 13
        public const val LPAREN: Int = 14
        public const val RPAREN: Int = 15
        public const val COLON: Int = 16
        public const val STAR: Int = 17
        public const val CARAT: Int = 18
        public const val QUOTED: Int = 19
        public const val TERM: Int = 20
        public const val FUZZY_SLOP: Int = 21
        public const val PREFIXTERM: Int = 22
        public const val WILDTERM: Int = 23
        public const val REGEXPTERM: Int = 24
        public const val RANGEIN_START: Int = 25
        public const val RANGEEX_START: Int = 26
        public const val NUMBER: Int = 27
        public const val RANGE_TO: Int = 28
        public const val RANGEIN_END: Int = 29
        public const val RANGEEX_END: Int = 30
        public const val RANGE_QUOTED: Int = 31
        public const val RANGE_GOOP: Int = 32

        /** Boost lexical state (`0`). */
        public const val Boost: Int = 0

        /** Range lexical state (`1`). */
        public const val Range: Int = 1

        /** Default lexical state (`2`). */
        public const val DEFAULT: Int = 2

        /** Token image descriptions indexed by token kind ID. */
        public val tokenImage: Array<String> = arrayOf(
            "<EOF>", "<_NUM_CHAR>", "<_ESCAPED_CHAR>", "<_TERM_START_CHAR>", "<_TERM_CHAR>",
            "<_WHITESPACE>", "<_QUOTED_CHAR>", "<token of kind 7>", "<AND>", "<OR>", "<NOT>",
            "\"+\"", "\"-\"", "<BAREOPER>", "\"(\"", "\")\"", "\":\"", "\"*\"", "\"^\"",
            "<QUOTED>", "<TERM>", "<FUZZY_SLOP>", "<PREFIXTERM>", "<WILDTERM>", "<REGEXPTERM>",
            "\"[\"", "\"{\"", "<NUMBER>", "\"TO\"", "\"]\"", "\"}\"", "<RANGE_QUOTED>", "<RANGE_GOOP>",
        )
    }
}

/** Token emitted by [QueryParserTokenManager]. */
public data class ClassicLexerToken(
    public val kind: Int,
    public val image: String,
    public val beginColumn: Int,
    public val endColumn: Int,
)

/**
 * Pure-Kotlin lexical token manager over a [CharStream], matching Apache Lucene's
 * `org.apache.lucene.queryparser.classic.QueryParserTokenManager`.
 */
public class QueryParserTokenManager(
    private var stream: CharStream,
) : QueryParserConstants {
    private var lexState: Int = QueryParserConstants.DEFAULT

    /** Resets scanning to [newStream] in [QueryParserConstants.DEFAULT] state. */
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

    private fun isWs(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u3000'

    /** Reads and returns the next [ClassicLexerToken], or an `EOF` token at end-of-stream. */
    public fun nextToken(): ClassicLexerToken {
        while (true) {
            val ch = beginTokenOrNull() ?: return ClassicLexerToken(
                QueryParserConstants.EOF,
                "",
                stream.getBeginColumn(),
                stream.getEndColumn(),
            )
            if (isWs(ch)) continue

            return when (lexState) {
                QueryParserConstants.Boost -> scanBoost(ch)
                QueryParserConstants.Range -> scanRange(ch)
                else -> scanDefault(ch)
            }
        }
    }

    /** Tokenizes the entire remaining stream up to (excluding) `EOF`. */
    public fun tokenizeAll(): List<ClassicLexerToken> {
        val out = ArrayList<ClassicLexerToken>()
        while (true) {
            val tok = nextToken()
            if (tok.kind == QueryParserConstants.EOF) break
            out.add(tok)
        }
        return out
    }

    private fun scanBoost(first: Char): ClassicLexerToken {
        if (first in '0'..'9') {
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
            return ClassicLexerToken(QueryParserConstants.NUMBER, stream.GetImage(), stream.getBeginColumn(), stream.getEndColumn())
        }
        stream.backup(1)
        lexState = QueryParserConstants.DEFAULT
        return nextToken()
    }

    private fun scanRange(first: Char): ClassicLexerToken = when (first) {
        ']' -> {
            lexState = QueryParserConstants.DEFAULT
            ClassicLexerToken(QueryParserConstants.RANGEIN_END, "]", stream.getBeginColumn(), stream.getEndColumn())
        }
        '}' -> {
            lexState = QueryParserConstants.DEFAULT
            ClassicLexerToken(QueryParserConstants.RANGEEX_END, "}", stream.getBeginColumn(), stream.getEndColumn())
        }
        '"' -> {
            var escaped = false
            while (true) {
                val c = readOrNull() ?: break
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    break
                }
            }
            ClassicLexerToken(QueryParserConstants.RANGE_QUOTED, stream.GetImage(), stream.getBeginColumn(), stream.getEndColumn())
        }
        else -> {
            while (true) {
                val c = readOrNull() ?: break
                if (isWs(c) || c == ']' || c == '}' || c == '"') {
                    stream.backup(1)
                    break
                }
            }
            val img = stream.GetImage()
            val kind = if (img == "TO") QueryParserConstants.RANGE_TO else QueryParserConstants.RANGE_GOOP
            ClassicLexerToken(kind, img, stream.getBeginColumn(), stream.getEndColumn())
        }
    }

    private fun scanDefault(first: Char): ClassicLexerToken {
        return when (first) {
            '(' -> ClassicLexerToken(QueryParserConstants.LPAREN, "(", stream.getBeginColumn(), stream.getEndColumn())
            ')' -> ClassicLexerToken(QueryParserConstants.RPAREN, ")", stream.getBeginColumn(), stream.getEndColumn())
            ':' -> ClassicLexerToken(QueryParserConstants.COLON, ":", stream.getBeginColumn(), stream.getEndColumn())
            '^' -> {
                lexState = QueryParserConstants.Boost
                ClassicLexerToken(QueryParserConstants.CARAT, "^", stream.getBeginColumn(), stream.getEndColumn())
            }
            '[' -> {
                lexState = QueryParserConstants.Range
                ClassicLexerToken(QueryParserConstants.RANGEIN_START, "[", stream.getBeginColumn(), stream.getEndColumn())
            }
            '{' -> {
                lexState = QueryParserConstants.Range
                ClassicLexerToken(QueryParserConstants.RANGEEX_START, "{", stream.getBeginColumn(), stream.getEndColumn())
            }
            '+' -> {
                val next = readOrNull()
                if (next == null || isWs(next)) {
                    if (next != null) stream.backup(1)
                    ClassicLexerToken(QueryParserConstants.PLUS, "+", stream.getBeginColumn(), stream.getEndColumn())
                } else {
                    stream.backup(1)
                    ClassicLexerToken(QueryParserConstants.PLUS, "+", stream.getBeginColumn(), stream.getEndColumn())
                }
            }
            '-' -> ClassicLexerToken(QueryParserConstants.MINUS, "-", stream.getBeginColumn(), stream.getEndColumn())
            '"' -> {
                var escaped = false
                while (true) {
                    val c = readOrNull() ?: break
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        break
                    }
                }
                ClassicLexerToken(QueryParserConstants.QUOTED, stream.GetImage(), stream.getBeginColumn(), stream.getEndColumn())
            }
            '/' -> {
                var escaped = false
                while (true) {
                    val c = readOrNull() ?: break
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '/') {
                        break
                    }
                }
                ClassicLexerToken(QueryParserConstants.REGEXPTERM, stream.GetImage(), stream.getBeginColumn(), stream.getEndColumn())
            }
            '~' -> {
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
                ClassicLexerToken(QueryParserConstants.FUZZY_SLOP, stream.GetImage(), stream.getBeginColumn(), stream.getEndColumn())
            }
            else -> scanTermOrWildcard(first)
        }
    }

    private fun isTermBreaker(c: Char): Boolean =
        isWs(c) || c in "+-!():^\"~[]{}/\\"

    private fun scanTermOrWildcard(first: Char): ClassicLexerToken {
        if (first == '*') {
            val next = readOrNull()
            if (next == null || isWs(next) || next in "():^~") {
                if (next != null) stream.backup(1)
                return ClassicLexerToken(QueryParserConstants.STAR, "*", stream.getBeginColumn(), stream.getEndColumn())
            }
            stream.backup(1)
        }

        var escaped = first == '\\'
        while (true) {
            val c = readOrNull() ?: break
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\') {
                escaped = true
                continue
            }
            if (isWs(c) || c in "():^\"~[]{}") {
                stream.backup(1)
                break
            }
        }
        val image = stream.GetImage()
        val kind = when {
            image == "AND" || image == "&&" -> QueryParserConstants.AND
            image == "OR" || image == "||" -> QueryParserConstants.OR
            image == "NOT" -> QueryParserConstants.NOT
            image == "*" -> QueryParserConstants.STAR
            image.contains('?') || (image.indexOf('*').let { idx -> idx >= 0 && idx < image.length - 1 }) ->
                QueryParserConstants.WILDTERM
            image.endsWith('*') -> QueryParserConstants.PREFIXTERM
            else -> QueryParserConstants.TERM
        }
        return ClassicLexerToken(kind, image, stream.getBeginColumn(), stream.getEndColumn())
    }
}

/**
 * Abstract base class holding Lucene classic query-parser configuration and template parsing hooks,
 * matching Apache Lucene's `org.apache.lucene.queryparser.classic.QueryParserBase`.
 */
public abstract class QueryParserBase(
    private var defaultField: String = "",
    analyzer: Analyzer = StandardAnalyzer,
) : QueryBuilder(analyzer) {
    /** Default boolean conjunction operator when omitted (`AND` or `OR`). */
    public var defaultOperator: DefaultOperator = DefaultOperator.Or

    /** Whether leading `*` or `?` wildcards are accepted (`false` by default in Lucene 10). */
    public var allowLeadingWildcard: Boolean = false

    /** Default slop applied to multi-term phrase queries (`0`). */
    public var phraseSlop: Int = 0

    /** Minimum similarity / edit-distance default for fuzzy queries (`2f`). */
    public var fuzzyMinSim: Float = 2f

    /** Prefix length required to match before computing fuzzy distance (`0`). */
    public var fuzzyPrefixLength: Int = 0

    /** Whether analyzed multi-token runs should form phrase queries automatically (`false`). */
    public var autoGeneratePhraseQueries: Boolean = false

    /** Default date resolution for range bounds that read as dates, like Lucene's `setDateResolution(Resolution)`. */
    public var dateResolution: com.oddlyclever.kucene.DateTools.Resolution? = null

    private val fieldDateResolutions = HashMap<String, com.oddlyclever.kucene.DateTools.Resolution>()

    /** Sets the date resolution of [fieldName] alone, like Lucene's `setDateResolution(String, Resolution)`. */
    public fun setDateResolution(fieldName: String, resolution: com.oddlyclever.kucene.DateTools.Resolution) {
        fieldDateResolutions[fieldName] = resolution
    }

    /** The date resolution of [fieldName], like Lucene's `getDateResolution`. */
    public fun getDateResolution(fieldName: String): com.oddlyclever.kucene.DateTools.Resolution? =
        fieldDateResolutions[fieldName] ?: dateResolution

    /**
     * The locale date range bounds are read in, like Lucene's `setLocale`; the current locale by default, or `en-US`
     * where the platform reports none (a Web Worker or Node).
     */
    public var locale: io.github.aughtone.types.locale.Locale = com.oddlyclever.kucene.queryparser.defaultLocale()

    /** The time zone inclusive upper date bounds end their day in, like Lucene's `setTimeZone`. */
    public var timeZone: kotlinx.datetime.TimeZone = kotlinx.datetime.TimeZone.currentSystemDefault()

    /** How multi-term queries score their terms, like Lucene's `setMultiTermRewriteMethod`; `null` keeps the constant-score default. */
    public var multiTermRewriteMethod: com.oddlyclever.kucene.MultiTermRewrite? = null

    /**
     * The most automaton states regexp and wildcard construction may create, like Lucene's `setDeterminizeWorkLimit`
     * (default 10,000, Lucene's `Operations.DEFAULT_DETERMINIZE_WORK_LIMIT`); validated and kept for API parity,
     * since Kucene's automaton queries do not determinize.
     */
    public var determinizeWorkLimit: Int = 10_000
        set(value) {
            require(value > 0) { "determinizeWorkLimit must be > 0, got $value" }
            field = value
        }

    /** Initializes target [field] and [analyzer]. */
    public open fun init(field: String, analyzer: Analyzer) {
        this.defaultField = field
        this.analyzer = analyzer
    }

    /** Returns the default field targeted by this parser. */
    public fun getField(): String = defaultField

    /** Reinitializes the underlying [CharStream]. */
    public abstract fun ReInit(stream: CharStream)

    /** Parses the initialized token stream targeting [field] into a [Query]. */
    public abstract fun TopLevelQuery(field: String): Query

    /** Parses [query] text into a [Query]. */
    public open fun parse(query: String): Query {
        ReInit(FastCharStream(query))
        return TopLevelQuery(defaultField)
    }

    public companion object {
        /** Escapes special classic query parser syntax characters in [s]. */
        public fun escape(s: String): String = QueryParser.escape(s)
    }
}
