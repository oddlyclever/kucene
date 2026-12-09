package com.oddlyclever.kucene.queryparser.flexible.messages

/**
 * Localizable message holding a message key/template and positional arguments, matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.messages.Message`.
 */
public interface Message {
    /** Message key or template text. */
    public fun getKey(): String

    /** Positional formatting arguments. */
    public fun getArguments(): Array<Any?>

    /** Formats the localized message using [getArguments]. */
    public fun getLocalizedMessage(): String
}

/**
 * Default [Message] implementation formatting `{0}`, `{1}`, ... placeholders via [NLS], matching
 * Apache Lucene's `org.apache.lucene.queryparser.flexible.messages.MessageImpl`.
 */
public open class MessageImpl(
    private val key: String,
    private vararg val args: Any?,
) : Message {
    override fun getKey(): String = key

    override fun getArguments(): Array<Any?> = Array(args.size) { args[it] }

    override fun getLocalizedMessage(): String = NLS.getLocalizedMessage(key, *args)

    override fun toString(): String = buildString {
        append(key)
        if (args.isNotEmpty()) {
            append(' ').append(args.joinToString(", ", prefix = "[", postfix = "]"))
        }
    }
}

/**
 * Contract for exceptions/errors carrying a structured [Message], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.messages.NLSException`.
 */
public interface NLSException {
    /** Returns the [Message] describing this exception. */
    public fun getMessageObject(): Message
}

/**
 * Pure-Kotlin message formatting utility matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.messages.NLS`.
 */
public open class NLS {
    public companion object {
        /** Formats [key] by substituting `{0}`, `{1}`, ... with [args]. */
        public fun getLocalizedMessage(key: String, vararg args: Any?): String {
            var formatted = key
            for (i in args.indices) {
                formatted = formatted.replace("{$i}", args[i]?.toString() ?: "null")
            }
            return formatted
        }
    }
}
