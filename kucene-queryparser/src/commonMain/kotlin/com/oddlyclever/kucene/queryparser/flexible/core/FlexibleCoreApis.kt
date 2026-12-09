package com.oddlyclever.kucene.queryparser.flexible.core

import com.oddlyclever.kucene.queryparser.flexible.core.builders.QueryBuilder
import com.oddlyclever.kucene.queryparser.flexible.core.config.QueryConfigHandler
import com.oddlyclever.kucene.queryparser.flexible.core.messages.QueryParserMessages
import com.oddlyclever.kucene.queryparser.flexible.core.parser.SyntaxParser
import com.oddlyclever.kucene.queryparser.flexible.core.processors.QueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.messages.Message
import com.oddlyclever.kucene.queryparser.flexible.messages.MessageImpl
import com.oddlyclever.kucene.queryparser.flexible.messages.NLSException

/**
 * Serious flexible query parser error carrying an [Message], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.core.QueryNodeError`.
 */
public open class QueryNodeError : Error, NLSException {
    private val msg: Message

    /** Constructs an error from structured [message]. */
    public constructor(message: Message) : super(message.getKey()) {
        msg = message
    }

    /** Constructs an error wrapping [throwable]. */
    public constructor(throwable: Throwable) : super(throwable) {
        msg = MessageImpl(QueryParserMessages.EMPTY_MESSAGE)
    }

    /** Constructs an error from structured [message] and [throwable]. */
    public constructor(message: Message, throwable: Throwable) : super(message.getKey(), throwable) {
        msg = message
    }

    override fun getMessageObject(): Message = msg
}

/**
 * Checked/runtime flexible query node exception carrying a localizable [Message], matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.core.QueryNodeException`.
 */
public open class QueryNodeException : Exception, NLSException {
    protected var msg: Message = MessageImpl(QueryParserMessages.EMPTY_MESSAGE)

    /** Constructs an exception from structured [message]. */
    public constructor(message: Message) : super(message.getKey()) {
        msg = message
    }

    /** Constructs an exception wrapping [throwable]. */
    public constructor(throwable: Throwable) : super(throwable)

    /** Constructs an exception from structured [message] and [throwable]. */
    public constructor(message: Message, throwable: Throwable) : super(message.getKey(), throwable) {
        msg = message
    }

    override fun getMessageObject(): Message = msg

    override val message: String
        get() = getLocalizedMessage()

    /** Returns the formatted localized message string. */
    public open fun getLocalizedMessage(): String = msg.getLocalizedMessage()

    override fun toString(): String = "${msg}: ${super.toString()}"
}

/**
 * Thrown by [SyntaxParser] implementations on syntax errors, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.core.QueryNodeParseException`.
 */
public open class QueryNodeParseException : QueryNodeException {
    private var queryText: CharSequence? = null
    private var beginColumn: Int = -1
    private var beginLine: Int = -1
    private var errorTokenText: String = ""

    /** Constructs a parse exception from [message]. */
    public constructor(message: Message) : super(message)

    /** Constructs a parse exception wrapping [throwable]. */
    public constructor(throwable: Throwable) : super(throwable)

    /** Constructs a parse exception from [message] and [throwable]. */
    public constructor(message: Message, throwable: Throwable) : super(message, throwable)

    /** Records the original [query] string where parsing failed. */
    public fun setQuery(query: CharSequence?) {
        queryText = query
    }

    /** Returns the query string being parsed when the error occurred, or `null`. */
    public fun getQuery(): CharSequence? = queryText

    /** Updates source line/column and offending token details. */
    public fun setErrorLocation(beginLine: Int, beginColumn: Int, errorToken: String = "") {
        this.beginLine = beginLine
        this.beginColumn = beginColumn
        this.errorTokenText = errorToken
    }

    /** Replaces the message object without re-localizing. */
    public fun setNonLocalizedMessage(message: Message) {
        msg = message
    }

    /** Returns the offending token text, or `""` if unknown. */
    public fun getErrorToken(): String = errorTokenText

    /** Returns the 1-based line number of the error, or `-1`. */
    public fun getBeginLine(): Int = beginLine

    /** Returns the 1-based column number of the error, or `-1`. */
    public fun getBeginColumn(): Int = beginColumn
}

/**
 * Orchestrates the 3-stage flexible parser pipeline (`SyntaxParser` -> `QueryNodeProcessor` ->
 * `QueryBuilder`), matching Apache Lucene's `org.apache.lucene.queryparser.flexible.core.QueryParserHelper`.
 */
public open class QueryParserHelper(
    private var config: QueryConfigHandler? = null,
    private var syntaxParser: SyntaxParser? = null,
    private var processor: QueryNodeProcessor? = null,
    private var builder: QueryBuilder? = null,
) {
    /** Returns the active [QueryNodeProcessor], or `null`. */
    public fun getQueryNodeProcessor(): QueryNodeProcessor? = processor

    /** Sets [processor] and propagates the current [QueryConfigHandler] to it. */
    public fun setQueryNodeProcessor(processor: QueryNodeProcessor?) {
        this.processor = processor
        this.processor?.setQueryConfigHandler(config)
    }

    /** Sets the [SyntaxParser] stage. */
    public fun setSyntaxParser(syntaxParser: SyntaxParser?) {
        this.syntaxParser = syntaxParser
    }

    /** Returns the [SyntaxParser] stage. */
    public fun getSyntaxParser(): SyntaxParser? = syntaxParser

    /** Sets the [QueryBuilder] stage. */
    public fun setQueryBuilder(queryBuilder: QueryBuilder?) {
        builder = queryBuilder
    }

    /** Returns the [QueryBuilder] stage. */
    public fun getQueryBuilder(): QueryBuilder? = builder

    /** Sets [config] and propagates it to the active [QueryNodeProcessor]. */
    public fun setQueryConfigHandler(config: QueryConfigHandler?) {
        this.config = config
        processor?.setQueryConfigHandler(config)
    }

    /** Returns the active [QueryConfigHandler]. */
    public fun getQueryConfigHandler(): QueryConfigHandler? = config

    /** Parses [query] over [defaultField], runs the processor stage, and builds the output object. */
    public open fun parse(query: String, defaultField: String): Any? {
        val sp = syntaxParser ?: throw QueryNodeException(MessageImpl(QueryParserMessages.EMPTY_MESSAGE))
        val qb = builder ?: throw QueryNodeException(MessageImpl(QueryParserMessages.EMPTY_MESSAGE))
        var tree = sp.parse(query, defaultField)
        val proc = processor
        if (proc != null) {
            proc.setQueryConfigHandler(config)
            tree = proc.process(tree)
        }
        return qb.build(tree)
    }
}
