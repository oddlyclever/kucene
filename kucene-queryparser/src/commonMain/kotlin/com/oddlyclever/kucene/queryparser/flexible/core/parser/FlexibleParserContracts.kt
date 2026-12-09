package com.oddlyclever.kucene.queryparser.flexible.core.parser

import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QueryNode

/**
 * Escapes query syntax characters in a [CharSequence], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.core.parser.EscapeQuerySyntax`.
 */
public interface EscapeQuerySyntax {
    /** Escaping context mode. */
    public enum class Type {
        /** Inside quoted string literals. */
        STRING,

        /** Unquoted query syntax text. */
        NORMAL,
    }

    /** Escapes [text] using rules for [type]. */
    public fun escape(text: CharSequence, type: Type): CharSequence
}

/**
 * Parses query text into a [QueryNode] AST, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.core.parser.SyntaxParser`.
 */
public fun interface SyntaxParser {
    /** Parses [query] targeting [defaultField] into the root [QueryNode]. */
    public fun parse(query: CharSequence, defaultField: CharSequence): QueryNode
}
