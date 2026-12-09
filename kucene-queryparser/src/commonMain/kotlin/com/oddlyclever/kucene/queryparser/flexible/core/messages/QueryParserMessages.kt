package com.oddlyclever.kucene.queryparser.flexible.core.messages

import com.oddlyclever.kucene.queryparser.flexible.messages.NLS

/**
 * Standard query parser error message templates matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.core.messages.QueryParserMessages`.
 */
public open class QueryParserMessages : NLS() {
    public companion object {
        public const val INVALID_SYNTAX: String = "Syntax Error: {0}"
        public const val INVALID_SYNTAX_CANNOT_PARSE: String = "Syntax Error, cannot parse {0}: {1}"
        public const val INVALID_SYNTAX_FUZZY_LIMITS: String = "Similarity must be between 0.0 and 1.0."
        public const val INVALID_SYNTAX_FUZZY_EDITS: String = "Minimum similarity for fuzzy query must be an integer >= 0."
        public const val INVALID_SYNTAX_ESCAPE_UNICODE_TRUNCATION: String = "Truncated unicode escape sequence."
        public const val INVALID_SYNTAX_ESCAPE_CHARACTER: String = "Invalid escape sequence."
        public const val INVALID_SYNTAX_ESCAPE_NONE_HEX_UNICODE: String = "Non-hex character in Unicode escape sequence: {0}"
        public const val NODE_ACTION_NOT_SUPPORTED: String = "Operation not supported on node."
        public const val PARAMETER_VALUE_NOT_SUPPORTED: String = "Parameter value not supported: {0}"
        public const val LUCENE_QUERY_CONVERSION_ERROR: String = "Cannot convert query syntax node: {0}"
        public const val EMPTY_MESSAGE: String = ""
        public const val WILDCARD_NOT_SUPPORTED: String = "Wildcard not allowed as first character: {0}"
        public const val TOO_MANY_BOOLEAN_CLAUSES: String = "Too many boolean clauses (max {0})."
        public const val LEADING_WILDCARD_NOT_ALLOWED: String = "Leading wildcard is not allowed: {0}"
        public const val COULD_NOT_PARSE_NUMBER: String = "Could not parse number: {0}"
        public const val NUMBER_CLASS_NOT_SUPPORTED_BY_POINTS_RANGE_QUERY: String =
            "Number class not supported by PointsRangeQuery: {0}"
        public const val UNSUPPORTED_NUMERIC_DATA_TYPE: String = "Unsupported numeric data type: {0}"
        public const val NUMERIC_CANNOT_BE_EMPTY: String = "Numeric field value cannot be empty."
        public const val POINT_RANGE_QUERY_CANNOT_BE_OPEN_ENDED: String =
            "Point range query cannot have null bounds on both ends."
    }
}
