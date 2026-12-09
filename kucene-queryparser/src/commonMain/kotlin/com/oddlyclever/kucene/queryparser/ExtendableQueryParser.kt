package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StandardAnalyzer

/**
 * Holds the components extracted for an extended field clause in [ExtendableQueryParser].
 *
 * @property topLevelParser parser instance invoking the extension.
 * @property field resolved index field name (defaulting to the parser's default field when omitted).
 * @property rawQueryString raw clause text following the extension field delimiter and colon.
 */
public data class ExtensionQuery(
    public val topLevelParser: QueryParser,
    public val field: String,
    public val rawQueryString: String,
)

/**
 * Custom extension handler plugged into [ExtendableQueryParser] via [Extensions], matching
 * Apache Lucene's `ParserExtension`.
 */
public fun interface ParserExtension {
    /**
     * Parses [query] into a Kucene [Query], throwing [QueryParseException] on invalid syntax.
     */
    public fun parse(query: ExtensionQuery): Query
}

/**
 * Registry mapping extension keys to [ParserExtension] implementations and defining how field names
 * and extension keys are encoded, matching Apache Lucene's `Extensions`.
 *
 * By default the delimiter is `':'` (`field:extKey` or `:extKey`), escaped as `field\:extKey:query`.
 * A custom delimiter such as `'_'` allows unescaped `field_extKey:query` syntax.
 *
 * @property extensionFieldDelimiter character separating field names from extension keys.
 */
public open class Extensions(
    public val extensionFieldDelimiter: Char = DEFAULT_EXTENSION_FIELD_DELIMITER,
) {
    private val extensions: HashMap<String, ParserExtension> = HashMap()

    /** Registers [extension] for the given extension [key]. */
    public fun add(key: String, extension: ParserExtension) {
        extensions[key] = extension
    }

    /** Returns the registered [ParserExtension] for [key], or `null` if none is registered. */
    public fun getExtension(key: String?): ParserExtension? =
        if (key == null) null else extensions[key]

    /**
     * Splits [field] at the first occurrence of [extensionFieldDelimiter] into `(fieldName, extKey)`.
     *
     * If the delimiter is absent, returns `(field, null)`. If the field starts with the delimiter,
     * [defaultField] is substituted as `fieldName`.
     */
    public open fun splitExtensionField(defaultField: String, field: String): Pair<String, String?> {
        val index = field.indexOf(extensionFieldDelimiter)
        if (index < 0) return field to null
        val indexField = if (index == 0) defaultField else field.substring(0, index)
        val extensionKey = field.substring(index + 1)
        return indexField to extensionKey
    }

    /** Escapes query syntax characters in [extField] using [QueryParser.escape]. */
    public open fun escapeExtensionField(extField: String): String = QueryParser.escape(extField)

    /** Builds an escaped extension field identifier combining [field], delimiter, and [extensionKey]. */
    public open fun buildExtensionField(extensionKey: String, field: String = ""): String =
        escapeExtensionField("$field$extensionFieldDelimiter$extensionKey")

    public companion object {
        /** Default separator character (`':'`) between field name and extension key. */
        public const val DEFAULT_EXTENSION_FIELD_DELIMITER: Char = ':'
    }
}

/**
 * Extensible classic [QueryParser] that dispatches clauses whose field identifier carries a
 * registered [ParserExtension] key in [extensions], matching Apache Lucene's
 * `ExtendableQueryParser`.
 *
 * When a field symbol has no extension key or its key is not registered in [extensions], parsing
 * falls back to standard [QueryParser] behavior.
 */
public open class ExtendableQueryParser(
    defaultField: String,
    analyzer: Analyzer = StandardAnalyzer,
    public val extensions: Extensions = Extensions(),
    defaultOperator: DefaultOperator = DefaultOperator.Or,
    fieldAnalyzers: Map<String, Analyzer> = emptyMap(),
) : QueryParser(defaultField, analyzer, defaultOperator, fieldAnalyzers) {
    /** Delimiter character configured on [extensions]. */
    public val extensionFieldDelimiter: Char
        get() = extensions.extensionFieldDelimiter

    override fun getFieldQuery(field: String?, queryText: String, quoted: Boolean): Query? {
        if (field != null) {
            val baseField = defaultField ?: field
            val (resolvedField, extKey) = extensions.splitExtensionField(baseField, field)
            val extension = extensions.getExtension(extKey)
            if (extension != null) {
                return extension.parse(ExtensionQuery(this, resolvedField, queryText))
            }
        }
        return super.getFieldQuery(field, queryText, quoted)
    }
}
