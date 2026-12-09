package com.oddlyclever.kucene.queryparser.flexible.standard.parser

import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.queryparser.charstream.CharStream
import com.oddlyclever.kucene.queryparser.charstream.FastCharStream
import com.oddlyclever.kucene.queryparser.flexible.core.QueryNodeParseException
import com.oddlyclever.kucene.queryparser.flexible.core.messages.QueryParserMessages
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.AndQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BooleanQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BoostQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FieldQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FuzzyQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.GroupQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ModifierQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.OrQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.SlopQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.parser.EscapeQuerySyntax
import com.oddlyclever.kucene.queryparser.flexible.core.parser.SyntaxParser
import com.oddlyclever.kucene.queryparser.flexible.core.util.UnescapedCharSequence
import com.oddlyclever.kucene.queryparser.flexible.messages.Message
import com.oddlyclever.kucene.queryparser.flexible.messages.MessageImpl
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.IntervalQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.MinShouldMatchNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.RegexpQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.TermRangeQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.After
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.AnalyzedText
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.AtLeast
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Before
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.ContainedBy
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Containing
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Extend
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.FuzzyTerm
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.IntervalFunction
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.MaxGaps
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.MaxWidth
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NonOverlapping
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NotContainedBy
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NotContaining
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NotWithin
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Or
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Ordered
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Overlapping
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Phrase
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Unordered
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.UnorderedNoOverlaps
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Wildcard
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Within

/**
 * Token IDs, lexical state IDs, and literal images for [StandardSyntaxParser], matching Apache
 * Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.parser.StandardSyntaxParserConstants`.
 */
public interface StandardSyntaxParserConstants {
    public companion object {
        /** End-of-input token kind (`0`). */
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
        public const val FN_PREFIX: Int = 11
        public const val PLUS: Int = 12
        public const val MINUS: Int = 13
        public const val RPAREN: Int = 14
        public const val OP_COLON: Int = 15
        public const val OP_EQUAL: Int = 16
        public const val OP_LESSTHAN: Int = 17
        public const val OP_LESSTHANEQ: Int = 18
        public const val OP_MORETHAN: Int = 19
        public const val OP_MORETHANEQ: Int = 20
        public const val CARAT: Int = 21
        public const val TILDE: Int = 22
        public const val QUOTED: Int = 23
        public const val NUMBER: Int = 24
        public const val TERM: Int = 25
        public const val REGEXPTERM: Int = 26
        public const val RANGEIN_START: Int = 27
        public const val RANGEEX_START: Int = 28
        public const val LPAREN: Int = 29
        public const val ATLEAST: Int = 30
        public const val AFTER: Int = 31
        public const val BEFORE: Int = 32
        public const val CONTAINED_BY: Int = 33
        public const val CONTAINING: Int = 34
        public const val EXTEND: Int = 35
        public const val FN_OR: Int = 36
        public const val FUZZYTERM: Int = 37
        public const val MAXGAPS: Int = 38
        public const val MAXWIDTH: Int = 39
        public const val NON_OVERLAPPING: Int = 40
        public const val NOT_CONTAINED_BY: Int = 41
        public const val NOT_CONTAINING: Int = 42
        public const val NOT_WITHIN: Int = 43
        public const val ORDERED: Int = 44
        public const val OVERLAPPING: Int = 45
        public const val PHRASE: Int = 46
        public const val UNORDERED: Int = 47
        public const val UNORDERED_NO_OVERLAPS: Int = 48
        public const val WILDCARD: Int = 49
        public const val WITHIN: Int = 50
        public const val RANGE_TO: Int = 51
        public const val RANGEIN_END: Int = 52
        public const val RANGEEX_END: Int = 53
        public const val RANGE_QUOTED: Int = 54
        public const val RANGE_GOOP: Int = 55

        internal const val AT: Int = 56

        /** Lexical state for `fn:` interval function names (`0`). */
        public const val Function: Int = 0

        /** Lexical state inside `[...]` and `{...}` range clauses (`1`). */
        public const val Range: Int = 1

        /** Default lexical state (`2`). */
        public const val DEFAULT: Int = 2

        /** Display strings for parser token IDs, matching Lucene's `tokenImage`. */
        public val tokenImage: Array<String> = arrayOf(
            "<EOF>", "\"<_NUM_CHAR>\"", "\"<_ESCAPED_CHAR>\"", "\"<_TERM_START_CHAR>\"",
            "\"<_TERM_CHAR>\"", "\"<_WHITESPACE>\"", "\"<_QUOTED_CHAR>\"", "<token of kind 7>",
            "<AND>", "<OR>", "<NOT>", "\"fn:\"", "\"+\"", "\"-\"", "\")\"", "\":\"", "\"=\"",
            "\"<\"", "\"<=\"", "\">\"", "\">=\"", "\"^\"", "\"~\"", "<QUOTED>", "<NUMBER>",
            "<TERM>", "<REGEXPTERM>", "\"[\"", "\"{\"", "\"(\"", "<ATLEAST>", "\"after\"",
            "\"before\"", "<CONTAINED_BY>", "\"containing\"", "\"extend\"", "\"or\"",
            "<FUZZYTERM>", "<MAXGAPS>", "<MAXWIDTH>", "<NON_OVERLAPPING>", "<NOT_CONTAINED_BY>",
            "<NOT_CONTAINING>", "<NOT_WITHIN>", "\"ordered\"", "\"overlapping\"", "\"phrase\"",
            "\"unordered\"", "<UNORDERED_NO_OVERLAPS>", "\"wildcard\"", "\"within\"",
            "\"TO\"", "\"]\"", "\"}\"", "<RANGE_QUOTED>", "<RANGE_GOOP>", "\"@\"",
        )
    }
}

/**
 * Scanner token emitted by [StandardSyntaxParserTokenManager], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.parser.Token`.
 */
public open class Token(
    /** Integer token kind from [StandardSyntaxParserConstants]. */
    public var kind: Int = 0,
    /** Matched token slice, or `null` when synthetic. */
    public var image: String? = null,
) {
    /** 1-based starting line number. */
    public var beginLine: Int = 0

    /** 1-based starting column number. */
    public var beginColumn: Int = 0

    /** 1-based ending line number. */
    public var endLine: Int = 0

    /** 1-based ending column number. */
    public var endColumn: Int = 0

    /** Next token in the stream. */
    public var next: Token? = null

    /** Preceding special token, if any. */
    public var specialToken: Token? = null

    /** Creates an empty token with [kind] `0`. */
    public constructor() : this(0, null)

    /** Creates a token of [kind] with `null` image. */
    public constructor(kind: Int) : this(kind, null)

    /** Optional typed token payload (`null` by default). */
    public open fun getValue(): Any? = null

    override fun toString(): String = image ?: ""

    public companion object {
        /** Allocates a [Token] with [ofKind] and [image]. */
        public fun newToken(ofKind: Int, image: String? = null): Token = Token(ofKind, image)
    }
}

/**
 * Lexical scanner error matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.parser.TokenMgrError`.
 */
public open class TokenMgrError : Error {
    public var errorCode: Int = LEXICAL_ERROR

    /** Empty lexical error. */
    public constructor() : super()

    /** Constructs a lexical error with [message] and [reason] code. */
    public constructor(message: String?, reason: Int) : super(message) {
        errorCode = reason
    }

    /** Constructs a formatted lexical error from scanner position details. */
    public constructor(
        eofSeen: Boolean,
        lexState: Int,
        errorLine: Int,
        errorColumn: Int,
        errorAfter: String,
        curChar: Int,
        reason: Int,
    ) : super(lexicalError(eofSeen, lexState, errorLine, errorColumn, errorAfter, curChar)) {
        errorCode = reason
    }

    public companion object {
        /** Lexical error code (`0`). */
        public const val LEXICAL_ERROR: Int = 0

        /** Static lexer configuration error (`1`). */
        public const val STATIC_LEXER_ERROR: Int = 1

        /** Invalid lexical state transition error (`2`). */
        public const val INVALID_LEXICAL_STATE: Int = 2

        /** Infinite lexer loop error (`3`). */
        public const val LOOP_DETECTED: Int = 3

        internal fun lexicalError(
            eofSeen: Boolean,
            lexState: Int,
            errorLine: Int,
            errorColumn: Int,
            errorAfter: String,
            curChar: Int,
        ): String =
            "Lexical error at line $errorLine, column $errorColumn in state $lexState. " +
                if (eofSeen) "<EOF> " else "\"${curChar.toChar()}\" ($curChar), " +
                    "after : \"$errorAfter\""
    }
}

/**
 * Syntax error raised by [StandardSyntaxParser], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.parser.ParseException`.
 */
public open class ParseException : QueryNodeParseException {
    /** Offending token adjacent to the syntax error, if known. */
    public var currentToken: Token? = null

    /** Expected token sequences at the failure state, if known. */
    public var expectedTokenSequences: Array<IntArray>? = null

    /** Token display image table used when formatting [expectedTokenSequences]. */
    public var tokenImage: Array<String>? = null

    /** Constructs a parse exception from detailed expectation tables. */
    public constructor(
        currentTokenVal: Token?,
        expectedTokenSequencesVal: Array<IntArray>?,
        tokenImageVal: Array<String>?,
    ) : super(MessageImpl(QueryParserMessages.INVALID_SYNTAX, formatError(currentTokenVal, expectedTokenSequencesVal, tokenImageVal))) {
        currentToken = currentTokenVal
        expectedTokenSequences = expectedTokenSequencesVal
        tokenImage = tokenImageVal
        if (currentTokenVal?.next != null) {
            val tok = currentTokenVal.next!!
            setErrorLocation(tok.beginLine, tok.beginColumn, tok.image ?: "")
        }
    }

    /** Constructs an empty parse exception. */
    public constructor() : super(MessageImpl(QueryParserMessages.INVALID_SYNTAX, "Syntax error"))

    /** Constructs a parse exception carrying [message]. */
    public constructor(message: Message) : super(message)

    private companion object {
        private fun formatError(
            currentToken: Token?,
            expectedTokenSequences: Array<IntArray>?,
            tokenImage: Array<String>?,
        ): String {
            if (currentToken == null) return "Syntax error"
            val next = currentToken.next ?: currentToken
            val expected = expectedTokenSequences?.joinToString(" | ") { seq ->
                seq.joinToString(" ") { id -> tokenImage?.getOrNull(id) ?: id.toString() }
            }
            return if (expected.isNullOrEmpty()) {
                "Encountered \"${next.image ?: ""}\" at line ${next.beginLine}, column ${next.beginColumn}."
            } else {
                "Encountered \"${next.image ?: ""}\" at line ${next.beginLine}, column ${next.beginColumn}. Expected: $expected"
            }
        }
    }
}

/**
 * Escapes and unescapes query syntax characters for [StandardSyntaxParser], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.parser.EscapeQuerySyntaxImpl`.
 */
public open class EscapeQuerySyntaxImpl : EscapeQuerySyntax {
    override fun escape(text: CharSequence, type: EscapeQuerySyntax.Type): CharSequence {
        if (text.isEmpty()) return text
        val preserved = if (text is UnescapedCharSequence) {
            text.toStringEscaped(wildcardChars)
        } else {
            UnescapedCharSequence(text).toStringEscaped(wildcardChars)
        }
        return if (type == EscapeQuerySyntax.Type.STRING) {
            escapeQuoted(preserved)
        } else {
            escapeTerm(preserved)
        }
    }

    public companion object {
        private val wildcardChars = charArrayOf('*', '?')
        private val escapableTermExtraFirstChars = arrayOf("+", "-", "@")
        private val escapableTermChars = arrayOf(
            "\"", "<", ">", "=", "!", "(", ")", "^", "[", "{", ":", "]", "}", "~", "/",
        )
        private val escapableQuotedChars = arrayOf("\"")
        private val escapableWhiteChars = arrayOf(" ", "\t", "\n", "\r", "\u000C", "\b", "\u3000")
        private val escapableWordTokens = arrayOf(
            "AND", "OR", "NOT", "TO", "WITHIN", "SENTENCE", "PARAGRAPH", "INORDER",
        )

        private fun escapeChar(str: CharSequence): CharSequence {
            if (str.isEmpty()) return str
            var buffer: CharSequence = str
            for (ch in escapableTermChars) {
                buffer = escapeIgnoringCase(buffer, ch.lowercase(), "\\")
            }
            val first = buffer[0]
            for (extra in escapableTermExtraFirstChars) {
                if (first == extra[0]) {
                    buffer = "\\$buffer"
                    break
                }
            }
            return buffer
        }

        private fun escapeQuoted(str: CharSequence): CharSequence {
            if (str.isEmpty()) return str
            var buffer: CharSequence = str
            for (ch in escapableQuotedChars) {
                buffer = escapeIgnoringCase(buffer, ch.lowercase(), "\\")
            }
            return buffer
        }

        private fun escapeWhiteChar(str: CharSequence): CharSequence {
            if (str.isEmpty()) return str
            var buffer: CharSequence = str
            for (ch in escapableWhiteChars) {
                buffer = escapeIgnoringCase(buffer, ch.lowercase(), "\\")
            }
            return buffer
        }

        private fun escapeTerm(term: CharSequence): CharSequence {
            if (term.isEmpty()) return term
            var escaped = escapeChar(term)
            escaped = escapeWhiteChar(escaped)
            val s = escaped.toString()
            for (word in escapableWordTokens) {
                if (word.equals(s, ignoreCase = true)) {
                    return "\\$escaped"
                }
            }
            return escaped
        }

        private fun escapeIgnoringCase(
            string: CharSequence,
            sequence1: CharSequence,
            escapeChar: CharSequence,
        ): CharSequence {
            val count = string.length
            val seqLen = sequence1.length
            if (seqLen == 0) {
                return buildString(count * (1 + escapeChar.length)) {
                    for (i in 0 until count) {
                        append(escapeChar)
                        append(string[i])
                    }
                }
            }
            val lowercase = string.toString().lowercase()
            val result = StringBuilder()
            val first = sequence1[0]
            var start = 0
            var copyStart = 0
            while (start < count) {
                val firstIndex = lowercase.indexOf(first, start)
                if (firstIndex == -1) break
                var found = true
                if (seqLen > 1) {
                    if (firstIndex + seqLen > count) break
                    for (i in 1 until seqLen) {
                        if (lowercase[firstIndex + i] != sequence1[i]) {
                            found = false
                            break
                        }
                    }
                }
                if (found) {
                    result.append(string, copyStart, firstIndex)
                    result.append(escapeChar)
                    result.append(string, firstIndex, firstIndex + seqLen)
                    copyStart = firstIndex + seqLen
                    start = copyStart
                } else {
                    start = firstIndex + 1
                }
            }
            if (result.isEmpty() && copyStart == 0) return string
            result.append(string, copyStart, string.length)
            return result
        }

        /**
         * Removes query syntax backslashes (while decoding `\uXXXX` escapes and preserving per-character
         * escape metadata), matching Lucene's `EscapeQuerySyntaxImpl.discardEscapeChar`.
         */
        public fun discardEscapeChar(input: CharSequence): UnescapedCharSequence {
            val output = CharArray(input.length)
            val wasEscaped = BooleanArray(input.length)
            var length = 0
            var lastCharWasEscapeChar = false
            var codePointMultiplier = 0
            var codePoint = 0

            for (i in 0 until input.length) {
                val curChar = input[i]
                if (codePointMultiplier > 0) {
                    codePoint += hexToInt(curChar) * codePointMultiplier
                    codePointMultiplier = codePointMultiplier ushr 4
                    if (codePointMultiplier == 0) {
                        output[length++] = codePoint.toChar()
                        codePoint = 0
                    }
                } else if (lastCharWasEscapeChar) {
                    if (curChar == 'u') {
                        codePointMultiplier = 16 * 16 * 16
                    } else {
                        output[length] = curChar
                        wasEscaped[length] = true
                        length++
                    }
                    lastCharWasEscapeChar = false
                } else {
                    if (curChar == '\\') {
                        lastCharWasEscapeChar = true
                    } else {
                        output[length] = curChar
                        length++
                    }
                }
            }

            if (codePointMultiplier > 0) {
                throw ParseException(MessageImpl(QueryParserMessages.INVALID_SYNTAX_ESCAPE_UNICODE_TRUNCATION))
            }
            if (lastCharWasEscapeChar) {
                throw ParseException(MessageImpl(QueryParserMessages.INVALID_SYNTAX_ESCAPE_CHARACTER))
            }
            return UnescapedCharSequence(output, wasEscaped, 0, length)
        }

        private fun hexToInt(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> throw ParseException(MessageImpl(QueryParserMessages.INVALID_SYNTAX_ESCAPE_NONE_HEX_UNICODE, c))
        }
    }
}

/**
 * Lexical scanner for [StandardSyntaxParser], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.parser.StandardSyntaxParserTokenManager`.
 */
public open class StandardSyntaxParserTokenManager(
    private var inputStream: CharStream,
    lexState: Int = StandardSyntaxParserConstants.DEFAULT,
) : StandardSyntaxParserConstants {
    private var curLexState: Int = lexState

    /** Reinitializes scanning on [stream] in the default lexical state. */
    public fun ReInit(stream: CharStream) {
        inputStream = stream
        curLexState = StandardSyntaxParserConstants.DEFAULT
    }

    /** Reinitializes scanning on [stream] in [lexState]. */
    public fun ReInit(stream: CharStream, lexState: Int) {
        inputStream = stream
        SwitchTo(lexState)
    }

    /** Switches the active lexical state to [lexState]. */
    public fun SwitchTo(lexState: Int) {
        if (lexState !in 0..2) {
            throw TokenMgrError("Ignoring invalid lexical state : $lexState. State unchanged.", TokenMgrError.INVALID_LEXICAL_STATE)
        }
        curLexState = lexState
    }

    private fun readOrNull(): Char? = try {
        inputStream.readChar()
    } catch (_: IllegalStateException) {
        null
    }

    private fun beginOrNull(): Char? = try {
        inputStream.BeginToken()
    } catch (_: IllegalStateException) {
        null
    }

    private fun makeToken(kind: Int, image: String): Token =
        Token.newToken(kind, image).apply {
            beginLine = inputStream.getBeginLine()
            beginColumn = inputStream.getBeginColumn() + 1
            endLine = inputStream.getEndLine()
            endColumn = inputStream.getEndColumn()
        }

    /** Scans and returns the next [Token] (emitting [StandardSyntaxParserConstants.EOF] at end-of-input). */
    public open fun getNextToken(): Token {
        while (true) {
            val ch = beginOrNull() ?: return Token.newToken(StandardSyntaxParserConstants.EOF, "").apply {
                beginLine = inputStream.getBeginLine()
                beginColumn = inputStream.getBeginColumn() + 1
                endLine = inputStream.getEndLine()
                endColumn = inputStream.getEndColumn()
            }
            if (isWhitespace(ch)) continue

            return when (curLexState) {
                StandardSyntaxParserConstants.Range -> scanRangeToken(ch)
                StandardSyntaxParserConstants.Function -> scanFunctionToken(ch)
                else -> scanDefaultToken(ch)
            }
        }
    }

    private fun isWhitespace(ch: Char): Boolean =
        ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '\u3000'

    private fun isTermSpecialDisallow(ch: Char): Boolean =
        isWhitespace(ch) || ch == '+' || ch == '-' || ch == '!' || ch == '(' || ch == ')' ||
            ch == ':' || ch == '^' || ch == '@' || ch == '<' || ch == '>' || ch == '=' ||
            ch == '[' || ch == ']' || ch == '"' || ch == '{' || ch == '}' || ch == '~' || ch == '/'

    private fun isTermContChar(ch: Char): Boolean =
        ch == '-' || ch == '+' || !isTermSpecialDisallow(ch)

    private fun scanRangeToken(first: Char): Token {
        when (first) {
            ']' -> {
                curLexState = StandardSyntaxParserConstants.DEFAULT
                return makeToken(StandardSyntaxParserConstants.RANGEIN_END, "]")
            }
            '}' -> {
                curLexState = StandardSyntaxParserConstants.DEFAULT
                return makeToken(StandardSyntaxParserConstants.RANGEEX_END, "}")
            }
            '"' -> {
                var escaped = false
                while (true) {
                    val c = readOrNull() ?: throw TokenMgrError(
                        true,
                        curLexState,
                        inputStream.getEndLine(),
                        inputStream.getEndColumn(),
                        inputStream.GetImage(),
                        0,
                        TokenMgrError.LEXICAL_ERROR,
                    )
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        break
                    }
                }
                return makeToken(StandardSyntaxParserConstants.RANGE_QUOTED, inputStream.GetImage())
            }
            else -> {
                while (true) {
                    val c = readOrNull() ?: break
                    if (isWhitespace(c) || c == ']' || c == '}') {
                        inputStream.backup(1)
                        break
                    }
                }
                val img = inputStream.GetImage()
                val kind = if (img == "TO") StandardSyntaxParserConstants.RANGE_TO else StandardSyntaxParserConstants.RANGE_GOOP
                return makeToken(kind, img)
            }
        }
    }

    private fun scanFunctionToken(first: Char): Token {
        if (first == '(') {
            curLexState = StandardSyntaxParserConstants.DEFAULT
            return makeToken(StandardSyntaxParserConstants.LPAREN, "(")
        }
        while (true) {
            val c = readOrNull() ?: break
            if (!c.isLetterOrDigit() && c != '_') {
                inputStream.backup(1)
                break
            }
        }
        val img = inputStream.GetImage()
        val kind = when (img) {
            "atleast", "atLeast" -> StandardSyntaxParserConstants.ATLEAST
            "after" -> StandardSyntaxParserConstants.AFTER
            "before" -> StandardSyntaxParserConstants.BEFORE
            "containedBy", "containedby" -> StandardSyntaxParserConstants.CONTAINED_BY
            "containing" -> StandardSyntaxParserConstants.CONTAINING
            "extend" -> StandardSyntaxParserConstants.EXTEND
            "or" -> StandardSyntaxParserConstants.FN_OR
            "fuzzyterm", "fuzzyTerm" -> StandardSyntaxParserConstants.FUZZYTERM
            "maxgaps", "maxGaps" -> StandardSyntaxParserConstants.MAXGAPS
            "maxwidth", "maxWidth" -> StandardSyntaxParserConstants.MAXWIDTH
            "nonOverlapping", "nonoverlapping" -> StandardSyntaxParserConstants.NON_OVERLAPPING
            "notContainedBy", "notcontainedby" -> StandardSyntaxParserConstants.NOT_CONTAINED_BY
            "notContaining", "notcontaining" -> StandardSyntaxParserConstants.NOT_CONTAINING
            "notWithin", "notwithin" -> StandardSyntaxParserConstants.NOT_WITHIN
            "ordered" -> StandardSyntaxParserConstants.ORDERED
            "overlapping" -> StandardSyntaxParserConstants.OVERLAPPING
            "phrase" -> StandardSyntaxParserConstants.PHRASE
            "unordered" -> StandardSyntaxParserConstants.UNORDERED
            "unorderedNoOverlaps", "unorderednooverlaps" -> StandardSyntaxParserConstants.UNORDERED_NO_OVERLAPS
            "wildcard" -> StandardSyntaxParserConstants.WILDCARD
            "within" -> StandardSyntaxParserConstants.WITHIN
            else -> throw TokenMgrError(
                false,
                curLexState,
                inputStream.getEndLine(),
                inputStream.getEndColumn(),
                img,
                first.code,
                TokenMgrError.LEXICAL_ERROR,
            )
        }
        return makeToken(kind, img)
    }

    private fun scanDefaultToken(first: Char): Token {
        when (first) {
            '+' -> return makeToken(StandardSyntaxParserConstants.PLUS, "+")
            '-' -> return makeToken(StandardSyntaxParserConstants.MINUS, "-")
            '!' -> return makeToken(StandardSyntaxParserConstants.NOT, "!")
            '(' -> return makeToken(StandardSyntaxParserConstants.LPAREN, "(")
            ')' -> return makeToken(StandardSyntaxParserConstants.RPAREN, ")")
            ':' -> return makeToken(StandardSyntaxParserConstants.OP_COLON, ":")
            '=' -> return makeToken(StandardSyntaxParserConstants.OP_EQUAL, "=")
            '^' -> return makeToken(StandardSyntaxParserConstants.CARAT, "^")
            '~' -> return makeToken(StandardSyntaxParserConstants.TILDE, "~")
            '@' -> return makeToken(StandardSyntaxParserConstants.AT, "@")
            '[' -> {
                curLexState = StandardSyntaxParserConstants.Range
                return makeToken(StandardSyntaxParserConstants.RANGEIN_START, "[")
            }
            '{' -> {
                curLexState = StandardSyntaxParserConstants.Range
                return makeToken(StandardSyntaxParserConstants.RANGEEX_START, "{")
            }
            '<' -> {
                val next = readOrNull()
                if (next == '=') {
                    return makeToken(StandardSyntaxParserConstants.OP_LESSTHANEQ, "<=")
                }
                if (next != null) inputStream.backup(1)
                return makeToken(StandardSyntaxParserConstants.OP_LESSTHAN, "<")
            }
            '>' -> {
                val next = readOrNull()
                if (next == '=') {
                    return makeToken(StandardSyntaxParserConstants.OP_MORETHANEQ, ">=")
                }
                if (next != null) inputStream.backup(1)
                return makeToken(StandardSyntaxParserConstants.OP_MORETHAN, ">")
            }
            '&' -> {
                val next = readOrNull()
                if (next == '&') {
                    return makeToken(StandardSyntaxParserConstants.AND, "&&")
                }
                if (next != null) inputStream.backup(1)
            }
            '|' -> {
                val next = readOrNull()
                if (next == '|') {
                    return makeToken(StandardSyntaxParserConstants.OR, "||")
                }
                if (next != null) inputStream.backup(1)
            }
            '"' -> {
                var escaped = false
                while (true) {
                    val c = readOrNull() ?: throw TokenMgrError(
                        true,
                        curLexState,
                        inputStream.getEndLine(),
                        inputStream.getEndColumn(),
                        inputStream.GetImage(),
                        0,
                        TokenMgrError.LEXICAL_ERROR,
                    )
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        break
                    }
                }
                return makeToken(StandardSyntaxParserConstants.QUOTED, inputStream.GetImage())
            }
            '/' -> {
                var escaped = false
                while (true) {
                    val c = readOrNull() ?: throw TokenMgrError(
                        true,
                        curLexState,
                        inputStream.getEndLine(),
                        inputStream.getEndColumn(),
                        inputStream.GetImage(),
                        0,
                        TokenMgrError.LEXICAL_ERROR,
                    )
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '/') {
                        break
                    }
                }
                return makeToken(StandardSyntaxParserConstants.REGEXPTERM, inputStream.GetImage())
            }
        }

        // Handle escaping on start char or unescaped term/keyword/fn:
        if (first == '\\') {
            readOrNull() ?: throw TokenMgrError(
                true,
                curLexState,
                inputStream.getEndLine(),
                inputStream.getEndColumn(),
                "\\",
                0,
                TokenMgrError.LEXICAL_ERROR,
            )
        } else if (isTermSpecialDisallow(first)) {
            throw TokenMgrError(
                false,
                curLexState,
                inputStream.getEndLine(),
                inputStream.getEndColumn(),
                first.toString(),
                first.code,
                TokenMgrError.LEXICAL_ERROR,
            )
        }

        // Check for "fn:" prefix specifically when starting with unescaped 'f'
        if (first == 'f') {
            val c1 = readOrNull()
            val c2 = if (c1 == 'n') readOrNull() else null
            if (c1 == 'n' && c2 == ':') {
                curLexState = StandardSyntaxParserConstants.Function
                return makeToken(StandardSyntaxParserConstants.FN_PREFIX, "fn:")
            }
            if (c2 != null) inputStream.backup(2) else if (c1 != null) inputStream.backup(1)
        }

        var escaped = false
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
            if (!isTermContChar(c)) {
                inputStream.backup(1)
                break
            }
        }

        val img = inputStream.GetImage()
        return when {
            img == "AND" -> makeToken(StandardSyntaxParserConstants.AND, img)
            img == "OR" -> makeToken(StandardSyntaxParserConstants.OR, img)
            img == "NOT" -> makeToken(StandardSyntaxParserConstants.NOT, img)
            isNumberToken(img) -> makeToken(StandardSyntaxParserConstants.NUMBER, img)
            else -> makeToken(StandardSyntaxParserConstants.TERM, img)
        }
    }

    private fun isNumberToken(s: String): Boolean {
        if (s.isEmpty()) return false
        var i = 0
        var seenDigit = false
        while (i < s.length && s[i] in '0'..'9') {
            seenDigit = true
            i++
        }
        if (!seenDigit) return false
        if (i == s.length) return true
        if (s[i] != '.') return false
        i++
        var seenFrac = false
        while (i < s.length && s[i] in '0'..'9') {
            seenFrac = true
            i++
        }
        return seenFrac && i == s.length
    }

    public companion object {
        /** Literal token images indexed by token ID, matching Lucene's `jjstrLiteralImages`. */
        public val jjstrLiteralImages: Array<String?> = arrayOf(
            "", null, null, null, null, null, null, null, null, null, null, "fn:", "+", "-", ")",
            ":", "=", "<", "<=", ">", ">=", "^", "~", null, null, null, null, "[", "{", "(",
            null, "after", "before", null, "containing", "extend", "or", null, null, null,
            null, null, null, null, "ordered", "overlapping", "phrase", "unordered", null,
            "wildcard", "within", "TO", "]", "}", null, null, "@",
        )

        /** Lexical state names indexed by state ID. */
        public val lexStateNames: Array<String> = arrayOf("Function", "Range", "DEFAULT")

        /** Lexical state transition table matching Lucene's `jjnewLexState`. */
        public val jjnewLexState: IntArray = IntArray(StandardSyntaxParserConstants.tokenImage.size) { -1 }.apply {
            this[StandardSyntaxParserConstants.FN_PREFIX] = StandardSyntaxParserConstants.Function
            this[StandardSyntaxParserConstants.RANGEIN_START] = StandardSyntaxParserConstants.Range
            this[StandardSyntaxParserConstants.RANGEEX_START] = StandardSyntaxParserConstants.Range
            this[StandardSyntaxParserConstants.LPAREN] = StandardSyntaxParserConstants.DEFAULT
            this[StandardSyntaxParserConstants.RANGEIN_END] = StandardSyntaxParserConstants.DEFAULT
            this[StandardSyntaxParserConstants.RANGEEX_END] = StandardSyntaxParserConstants.DEFAULT
        }
    }
}

/**
 * Recursive-descent syntax parser building a [QueryNode] AST for Apache Lucene's flexible standard
 * query grammar, matching `org.apache.lucene.queryparser.flexible.standard.parser.StandardSyntaxParser`.
 */
public open class StandardSyntaxParser : SyntaxParser, StandardSyntaxParserConstants {
    /** Backing token scanner. */
    public var token_source: StandardSyntaxParserTokenManager

    /** Most recently consumed token. */
    public var token: Token

    /** Next lookahead token when pre-fetched. */
    public var jj_nt: Token? = null

    private var traceEnabled: Boolean = false

    /** Creates a parser backed by an empty [FastCharStream]. */
    public constructor() : this(FastCharStream(""))

    /** Creates a parser scanning from [stream]. */
    public constructor(stream: CharStream) : this(StandardSyntaxParserTokenManager(stream))

    /** Creates a parser consuming tokens from [tm]. */
    public constructor(tm: StandardSyntaxParserTokenManager) {
        token_source = tm
        token = Token()
        jj_nt = null
    }

    /** Reinitializes the scanner over [stream]. */
    public fun ReInit(stream: CharStream) {
        token_source.ReInit(stream)
        token = Token()
        jj_nt = null
    }

    /** Replaces the active token manager with [tm]. */
    public fun ReInit(tm: StandardSyntaxParserTokenManager) {
        token_source = tm
        token = Token()
        jj_nt = null
    }

    override fun parse(query: CharSequence, defaultField: CharSequence): QueryNode {
        ReInit(FastCharStream(query.toString()))
        return try {
            TopLevelQuery(defaultField)
        } catch (e: ParseException) {
            e.setQuery(query)
            throw e
        } catch (e: Error) {
            val message = MessageImpl(QueryParserMessages.INVALID_SYNTAX_CANNOT_PARSE, query, e.message ?: "")
            val ex = QueryNodeParseException(e)
            ex.setQuery(query)
            ex.setNonLocalizedMessage(message)
            throw ex
        }
    }

    private fun peekKind(): Int = peekNext().kind

    private fun peekNext(): Token {
        var next = token.next
        if (next == null) {
            next = token_source.getNextToken()
            token.next = next
        }
        jj_nt = next
        return next
    }

    /** Consumes and returns the next [Token]. */
    public fun getNextToken(): Token {
        val next = token.next ?: token_source.getNextToken()
        token.next = next
        token = next
        jj_nt = token.next
        return token
    }

    /** Returns the [index]-th token ahead without consuming it (`0` returns [token]). */
    public fun getToken(index: Int): Token {
        var t = token
        for (i in 0 until index) {
            var next = t.next
            if (next == null) {
                next = token_source.getNextToken()
                t.next = next
            }
            t = next
        }
        return t
    }

    /** Builds a [ParseException] describing the unexpected next token. */
    public open fun generateParseException(): ParseException =
        ParseException(token, null, StandardSyntaxParserConstants.tokenImage)

    /** Returns whether grammar trace logging is enabled. */
    public fun trace_enabled(): Boolean = traceEnabled

    /** Enables grammar trace logging. */
    public fun enable_tracing() {
        traceEnabled = true
    }

    /** Disables grammar trace logging. */
    public fun disable_tracing() {
        traceEnabled = false
    }

    private fun consume(expectedKind: Int): Token {
        val next = peekNext()
        if (next.kind == expectedKind) {
            return getNextToken()
        }
        throw ParseException(token, arrayOf(intArrayOf(expectedKind)), StandardSyntaxParserConstants.tokenImage)
    }

    private fun consumeAny(vararg kinds: Int): Token {
        val next = peekNext()
        for (k in kinds) {
            if (next.kind == k) return getNextToken()
        }
        throw ParseException(token, kinds.map { intArrayOf(it) }.toTypedArray(), StandardSyntaxParserConstants.tokenImage)
    }

    /** Parses the full input stream as a top-level query targeting [field]. */
    public fun TopLevelQuery(field: CharSequence?): QueryNode {
        val q = parseQuery(field)
        consume(StandardSyntaxParserConstants.EOF)
        return q
    }

    private fun parseQuery(field: CharSequence?): QueryNode {
        val clauses = ArrayList<QueryNode>()
        do {
            clauses.add(parseDisjQuery(field))
        } while (canStartDisjQuery(peekKind()))

        if (clauses.size == 1) {
            val first = clauses[0]
            if (first is ModifierQueryNode && first.getModifier() == ModifierQueryNode.Modifier.MOD_NOT) {
                clauses[0] = BooleanQueryNode(listOf(first))
            }
        }
        return if (clauses.size == 1) clauses[0] else BooleanQueryNode(clauses)
    }

    private fun canStartDisjQuery(kind: Int): Boolean = when (kind) {
        StandardSyntaxParserConstants.PLUS,
        StandardSyntaxParserConstants.MINUS,
        StandardSyntaxParserConstants.NOT,
        StandardSyntaxParserConstants.TERM,
        StandardSyntaxParserConstants.NUMBER,
        StandardSyntaxParserConstants.QUOTED,
        StandardSyntaxParserConstants.REGEXPTERM,
        StandardSyntaxParserConstants.RANGEIN_START,
        StandardSyntaxParserConstants.RANGEEX_START,
        StandardSyntaxParserConstants.LPAREN,
        StandardSyntaxParserConstants.FN_PREFIX,
        -> true
        else -> false
    }

    private fun parseDisjQuery(field: CharSequence?): QueryNode {
        val clauses = ArrayList<QueryNode>()
        clauses.add(parseConjQuery(field))
        while (peekKind() == StandardSyntaxParserConstants.OR) {
            consume(StandardSyntaxParserConstants.OR)
            clauses.add(parseConjQuery(field))
        }
        return if (clauses.size == 1) clauses[0] else OrQueryNode(clauses)
    }

    private fun parseConjQuery(field: CharSequence?): QueryNode {
        val clauses = ArrayList<QueryNode>()
        clauses.add(parseModClause(field))
        while (peekKind() == StandardSyntaxParserConstants.AND) {
            consume(StandardSyntaxParserConstants.AND)
            clauses.add(parseModClause(field))
        }
        return if (clauses.size == 1) clauses[0] else AndQueryNode(clauses)
    }

    private fun parseModClause(field: CharSequence?): QueryNode {
        var mod = ModifierQueryNode.Modifier.MOD_NONE
        when (peekKind()) {
            StandardSyntaxParserConstants.PLUS -> {
                consume(StandardSyntaxParserConstants.PLUS)
                mod = ModifierQueryNode.Modifier.MOD_REQ
            }
            StandardSyntaxParserConstants.MINUS, StandardSyntaxParserConstants.NOT -> {
                consumeAny(StandardSyntaxParserConstants.MINUS, StandardSyntaxParserConstants.NOT)
                mod = ModifierQueryNode.Modifier.MOD_NOT
            }
        }
        val clause = parseClause(field)
        return if (mod != ModifierQueryNode.Modifier.MOD_NONE) ModifierQueryNode(clause, mod) else clause
    }

    private fun parseClause(defaultField: CharSequence?): QueryNode {
        val first = peekNext()
        val secondKind = getToken(2).kind
        var field = defaultField

        // FieldRangeExpr: TERM (< | <= | > | >=) ...
        if (first.kind == StandardSyntaxParserConstants.TERM && (
                secondKind == StandardSyntaxParserConstants.OP_LESSTHAN ||
                    secondKind == StandardSyntaxParserConstants.OP_LESSTHANEQ ||
                    secondKind == StandardSyntaxParserConstants.OP_MORETHAN ||
                    secondKind == StandardSyntaxParserConstants.OP_MORETHANEQ
                )
        ) {
            return parseFieldRangeExpr()
        }

        // Field prefix: TERM (: | =) ...
        if (first.kind == StandardSyntaxParserConstants.TERM && (
                secondKind == StandardSyntaxParserConstants.OP_COLON ||
                    secondKind == StandardSyntaxParserConstants.OP_EQUAL
                )
        ) {
            val fieldTok = consume(StandardSyntaxParserConstants.TERM)
            field = EscapeQuerySyntaxImpl.discardEscapeChar(fieldTok.image ?: "")
            consumeAny(StandardSyntaxParserConstants.OP_COLON, StandardSyntaxParserConstants.OP_EQUAL)
        }

        return when (peekKind()) {
            StandardSyntaxParserConstants.LPAREN -> parseGroupingExpr(field)
            StandardSyntaxParserConstants.FN_PREFIX -> parseIntervalExpr(field)
            StandardSyntaxParserConstants.TERM,
            StandardSyntaxParserConstants.NUMBER,
            StandardSyntaxParserConstants.REGEXPTERM,
            StandardSyntaxParserConstants.RANGEIN_START,
            StandardSyntaxParserConstants.RANGEEX_START,
            StandardSyntaxParserConstants.QUOTED,
            -> parseTerm(field)
            else -> throw generateParseException()
        }
    }

    private fun parseGroupingExpr(field: CharSequence?): QueryNode {
        consume(StandardSyntaxParserConstants.LPAREN)
        var q = parseQuery(field)
        consume(StandardSyntaxParserConstants.RPAREN)
        if (peekKind() == StandardSyntaxParserConstants.CARAT) {
            q = parseBoost(q)
        }
        var minShouldMatch: Token? = null
        if (peekKind() == StandardSyntaxParserConstants.AT) {
            consume(StandardSyntaxParserConstants.AT)
            minShouldMatch = consume(StandardSyntaxParserConstants.NUMBER)
        }
        return if (minShouldMatch != null) {
            MinShouldMatchNode(parseInt(minShouldMatch), GroupQueryNode(q))
        } else {
            GroupQueryNode(q)
        }
    }

    private fun parseFieldRangeExpr(): TermRangeQueryNode {
        val fieldTok = consume(StandardSyntaxParserConstants.TERM)
        val field = EscapeQuerySyntaxImpl.discardEscapeChar(fieldTok.image ?: "")
        val op = consumeAny(
            StandardSyntaxParserConstants.OP_LESSTHAN,
            StandardSyntaxParserConstants.OP_LESSTHANEQ,
            StandardSyntaxParserConstants.OP_MORETHAN,
            StandardSyntaxParserConstants.OP_MORETHANEQ,
        )
        val term = consumeAny(
            StandardSyntaxParserConstants.TERM,
            StandardSyntaxParserConstants.QUOTED,
            StandardSyntaxParserConstants.NUMBER,
        )
        var raw = term.image ?: ""
        if (term.kind == StandardSyntaxParserConstants.QUOTED) {
            raw = raw.substring(1, raw.length - 1)
        }
        val unescaped = EscapeQuerySyntaxImpl.discardEscapeChar(raw)
        val lowerInclusive: Boolean
        val upperInclusive: Boolean
        val qLower: FieldQueryNode
        val qUpper: FieldQueryNode
        when (op.kind) {
            StandardSyntaxParserConstants.OP_LESSTHAN -> {
                lowerInclusive = true
                upperInclusive = false
                qLower = FieldQueryNode(field, "*", term.beginColumn, term.endColumn)
                qUpper = FieldQueryNode(field, unescaped, term.beginColumn, term.endColumn)
            }
            StandardSyntaxParserConstants.OP_LESSTHANEQ -> {
                lowerInclusive = true
                upperInclusive = true
                qLower = FieldQueryNode(field, "*", term.beginColumn, term.endColumn)
                qUpper = FieldQueryNode(field, unescaped, term.beginColumn, term.endColumn)
            }
            StandardSyntaxParserConstants.OP_MORETHAN -> {
                lowerInclusive = false
                upperInclusive = true
                qLower = FieldQueryNode(field, unescaped, term.beginColumn, term.endColumn)
                qUpper = FieldQueryNode(field, "*", term.beginColumn, term.endColumn)
            }
            StandardSyntaxParserConstants.OP_MORETHANEQ -> {
                lowerInclusive = true
                upperInclusive = true
                qLower = FieldQueryNode(field, unescaped, term.beginColumn, term.endColumn)
                qUpper = FieldQueryNode(field, "*", term.beginColumn, term.endColumn)
            }
            else -> throw Error("Unhandled operator=${op.image}")
        }
        return TermRangeQueryNode(qLower, qUpper, lowerInclusive, upperInclusive)
    }

    private fun parseTerm(field: CharSequence?): QueryNode {
        var q: QueryNode = when (peekKind()) {
            StandardSyntaxParserConstants.REGEXPTERM -> {
                val tok = consume(StandardSyntaxParserConstants.REGEXPTERM)
                val v = (tok.image ?: "").let { it.substring(1, it.length - 1) }
                RegexpQueryNode(field, v, 0, v.length)
            }
            StandardSyntaxParserConstants.TERM, StandardSyntaxParserConstants.NUMBER -> {
                val term = consumeAny(StandardSyntaxParserConstants.TERM, StandardSyntaxParserConstants.NUMBER)
                var node: QueryNode = FieldQueryNode(
                    field,
                    EscapeQuerySyntaxImpl.discardEscapeChar(term.image ?: ""),
                    term.beginColumn,
                    term.endColumn,
                )
                if (peekKind() == StandardSyntaxParserConstants.TILDE) {
                    node = parseFuzzyOp(field, term)
                }
                node
            }
            StandardSyntaxParserConstants.RANGEIN_START, StandardSyntaxParserConstants.RANGEEX_START -> parseTermRangeExpr(field)
            StandardSyntaxParserConstants.QUOTED -> parseQuotedTerm(field)
            else -> throw generateParseException()
        }
        if (peekKind() == StandardSyntaxParserConstants.CARAT) {
            q = parseBoost(q)
        }
        return q
    }

    private fun parseBoost(node: QueryNode): QueryNode {
        consume(StandardSyntaxParserConstants.CARAT)
        val boost = consume(StandardSyntaxParserConstants.NUMBER)
        return BoostQueryNode(node, parseFloat(boost))
    }

    private fun parseFuzzyOp(field: CharSequence?, term: Token): QueryNode {
        consume(StandardSyntaxParserConstants.TILDE)
        var fms = FuzzyQuery.DEFAULT_MAX_EDITS.toFloat()
        if (peekKind() == StandardSyntaxParserConstants.NUMBER) {
            val similarity = consume(StandardSyntaxParserConstants.NUMBER)
            fms = parseFloat(similarity)
            if (fms < 0.0f) {
                throw ParseException(MessageImpl(QueryParserMessages.INVALID_SYNTAX_FUZZY_LIMITS))
            } else if (fms >= 1.0f && fms != fms.toInt().toFloat()) {
                throw ParseException(MessageImpl(QueryParserMessages.INVALID_SYNTAX_FUZZY_EDITS))
            }
        }
        return FuzzyQueryNode(
            field,
            EscapeQuerySyntaxImpl.discardEscapeChar(term.image ?: ""),
            fms,
            term.beginColumn,
            term.endColumn,
        )
    }

    private fun parseQuotedTerm(field: CharSequence?): QueryNode {
        val term = consume(StandardSyntaxParserConstants.QUOTED)
        val raw = term.image ?: "\"\""
        val inner = raw.substring(1, raw.length - 1)
        var q: QueryNode = QuotedFieldQueryNode(
            field,
            EscapeQuerySyntaxImpl.discardEscapeChar(inner),
            term.beginColumn + 1,
            term.endColumn - 1,
        )
        if (peekKind() == StandardSyntaxParserConstants.TILDE) {
            consume(StandardSyntaxParserConstants.TILDE)
            val slop = consume(StandardSyntaxParserConstants.NUMBER)
            q = SlopQueryNode(q, parseInt(slop))
        }
        return q
    }

    private fun parseTermRangeExpr(field: CharSequence?): TermRangeQueryNode {
        val start = consumeAny(
            StandardSyntaxParserConstants.RANGEIN_START,
            StandardSyntaxParserConstants.RANGEEX_START,
        )
        val leftInclusive = start.kind == StandardSyntaxParserConstants.RANGEIN_START
        val left = consumeAny(
            StandardSyntaxParserConstants.RANGE_GOOP,
            StandardSyntaxParserConstants.RANGE_QUOTED,
            StandardSyntaxParserConstants.RANGE_TO,
        )
        consume(StandardSyntaxParserConstants.RANGE_TO)
        val right = consumeAny(
            StandardSyntaxParserConstants.RANGE_GOOP,
            StandardSyntaxParserConstants.RANGE_QUOTED,
            StandardSyntaxParserConstants.RANGE_TO,
        )
        val end = consumeAny(
            StandardSyntaxParserConstants.RANGEIN_END,
            StandardSyntaxParserConstants.RANGEEX_END,
        )
        val rightInclusive = end.kind == StandardSyntaxParserConstants.RANGEIN_END

        val leftImg = if (left.kind == StandardSyntaxParserConstants.RANGE_QUOTED) {
            val s = left.image ?: "\"\""
            s.substring(1, s.length - 1)
        } else {
            left.image ?: ""
        }
        val rightImg = if (right.kind == StandardSyntaxParserConstants.RANGE_QUOTED) {
            val s = right.image ?: "\"\""
            s.substring(1, s.length - 1)
        } else {
            right.image ?: ""
        }
        val qLower = FieldQueryNode(field, EscapeQuerySyntaxImpl.discardEscapeChar(leftImg), left.beginColumn, left.endColumn)
        val qUpper = FieldQueryNode(field, EscapeQuerySyntaxImpl.discardEscapeChar(rightImg), right.beginColumn, right.endColumn)
        return TermRangeQueryNode(qLower, qUpper, leftInclusive, rightInclusive)
    }

    private fun parseIntervalExpr(field: CharSequence?): IntervalQueryNode {
        val fn = parseIntervalFun()
        return IntervalQueryNode(field?.toString(), fn)
    }

    private fun parseIntervalFun(): IntervalFunction {
        if (peekKind() == StandardSyntaxParserConstants.FN_PREFIX) {
            consume(StandardSyntaxParserConstants.FN_PREFIX)
            val fnTok = getNextToken()
            consume(StandardSyntaxParserConstants.LPAREN)
            val result: IntervalFunction = when (fnTok.kind) {
                StandardSyntaxParserConstants.ATLEAST -> {
                    val msm = parseInt(consume(StandardSyntaxParserConstants.NUMBER))
                    AtLeast(msm, parseIntervalArgList())
                }
                StandardSyntaxParserConstants.MAXWIDTH -> {
                    val w = parseInt(consume(StandardSyntaxParserConstants.NUMBER))
                    MaxWidth(w, parseIntervalFun())
                }
                StandardSyntaxParserConstants.MAXGAPS -> {
                    val g = parseInt(consume(StandardSyntaxParserConstants.NUMBER))
                    MaxGaps(g, parseIntervalFun())
                }
                StandardSyntaxParserConstants.ORDERED -> Ordered(parseIntervalArgList())
                StandardSyntaxParserConstants.UNORDERED -> Unordered(parseIntervalArgList())
                StandardSyntaxParserConstants.UNORDERED_NO_OVERLAPS -> UnorderedNoOverlaps(parseIntervalFun(), parseIntervalFun())
                StandardSyntaxParserConstants.FN_OR -> Or(parseIntervalArgList())
                StandardSyntaxParserConstants.PHRASE -> Phrase(parseIntervalArgList())
                StandardSyntaxParserConstants.AFTER -> After(parseIntervalFun(), parseIntervalFun())
                StandardSyntaxParserConstants.BEFORE -> Before(parseIntervalFun(), parseIntervalFun())
                StandardSyntaxParserConstants.CONTAINING -> Containing(parseIntervalFun(), parseIntervalFun())
                StandardSyntaxParserConstants.NOT_CONTAINING -> NotContaining(parseIntervalFun(), parseIntervalFun())
                StandardSyntaxParserConstants.CONTAINED_BY -> ContainedBy(parseIntervalFun(), parseIntervalFun())
                StandardSyntaxParserConstants.NOT_CONTAINED_BY -> NotContainedBy(parseIntervalFun(), parseIntervalFun())
                StandardSyntaxParserConstants.OVERLAPPING -> Overlapping(parseIntervalFun(), parseIntervalFun())
                StandardSyntaxParserConstants.NON_OVERLAPPING -> NonOverlapping(parseIntervalFun(), parseIntervalFun())
                StandardSyntaxParserConstants.WITHIN -> {
                    val src = parseIntervalFun()
                    val pos = parseInt(consume(StandardSyntaxParserConstants.NUMBER))
                    val ref = parseIntervalFun()
                    Within(src, pos, ref)
                }
                StandardSyntaxParserConstants.NOT_WITHIN -> {
                    val m = parseIntervalFun()
                    val pos = parseInt(consume(StandardSyntaxParserConstants.NUMBER))
                    val s = parseIntervalFun()
                    NotWithin(m, pos, s)
                }
                StandardSyntaxParserConstants.EXTEND -> {
                    val src = parseIntervalFun()
                    val before = parseInt(consume(StandardSyntaxParserConstants.NUMBER))
                    val after = parseInt(consume(StandardSyntaxParserConstants.NUMBER))
                    Extend(src, before, after)
                }
                StandardSyntaxParserConstants.WILDCARD -> {
                    val pat = consumeIntervalTextOrQuoted()
                    val maxExp = if (peekKind() == StandardSyntaxParserConstants.NUMBER) {
                        parseInt(consume(StandardSyntaxParserConstants.NUMBER))
                    } else {
                        0
                    }
                    Wildcard(pat, maxExp)
                }
                StandardSyntaxParserConstants.FUZZYTERM -> {
                    val t = consumeIntervalTextOrQuoted()
                    val maxEdits = if (peekKind() == StandardSyntaxParserConstants.NUMBER) {
                        parseInt(consume(StandardSyntaxParserConstants.NUMBER))
                    } else {
                        null
                    }
                    val maxExp = if (peekKind() == StandardSyntaxParserConstants.NUMBER) {
                        parseInt(consume(StandardSyntaxParserConstants.NUMBER))
                    } else {
                        null
                    }
                    FuzzyTerm(t, maxEdits, maxExp)
                }
                else -> throw generateParseException()
            }
            consume(StandardSyntaxParserConstants.RPAREN)
            return result
        }
        return when (peekKind()) {
            StandardSyntaxParserConstants.QUOTED -> {
                val tok = consume(StandardSyntaxParserConstants.QUOTED)
                val s = tok.image ?: "\"\""
                AnalyzedText(s.substring(1, s.length - 1))
            }
            StandardSyntaxParserConstants.TERM, StandardSyntaxParserConstants.NUMBER -> {
                val tok = consumeAny(StandardSyntaxParserConstants.TERM, StandardSyntaxParserConstants.NUMBER)
                AnalyzedText(tok.image ?: "")
            }
            else -> throw generateParseException()
        }
    }

    private fun parseIntervalArgList(): List<IntervalFunction> {
        val list = ArrayList<IntervalFunction>()
        do {
            list.add(parseIntervalFun())
        } while (peekKind() != StandardSyntaxParserConstants.RPAREN && peekKind() != StandardSyntaxParserConstants.EOF)
        return list
    }

    private fun consumeIntervalTextOrQuoted(): String = when (peekKind()) {
        StandardSyntaxParserConstants.QUOTED -> {
            val tok = consume(StandardSyntaxParserConstants.QUOTED)
            val s = tok.image ?: "\"\""
            s.substring(1, s.length - 1)
        }
        StandardSyntaxParserConstants.TERM, StandardSyntaxParserConstants.NUMBER -> {
            consumeAny(StandardSyntaxParserConstants.TERM, StandardSyntaxParserConstants.NUMBER).image ?: ""
        }
        else -> throw generateParseException()
    }

    public companion object {
        /** Parses a floating-point literal from [token]. */
        public fun parseFloat(token: Token): Float =
            token.image?.toFloatOrNull()
                ?: throw ParseException(MessageImpl(QueryParserMessages.COULD_NOT_PARSE_NUMBER, token.image ?: ""))

        /** Parses a base-10 integer literal from [token]. */
        public fun parseInt(token: Token): Int =
            token.image?.toIntOrNull()
                ?: throw ParseException(MessageImpl(QueryParserMessages.COULD_NOT_PARSE_NUMBER, token.image ?: ""))
    }
}
