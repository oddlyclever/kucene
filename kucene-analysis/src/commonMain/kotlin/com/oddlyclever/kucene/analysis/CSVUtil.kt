package com.oddlyclever.kucene.analysis

/**
 * Utility for parsing and quote-escaping CSV records, matching Apache Lucene's
 * `org.apache.lucene.analysis.util.CSVUtil`.
 */
public object CSVUtil {
    private const val QUOTE: Char = '"'
    private const val COMMA: Char = ','
    private const val ESCAPED_QUOTE: String = "\"\""
    private val QUOTE_REPLACE_PATTERN: Regex = Regex("^\"([^\"]+)\"$")

    /**
     * Parses a CSV-encoded [line] into field values, returning an empty array when quotes are
     * unbalanced.
     */
    public fun parse(line: String): Array<String> {
        var insideQuote = false
        val result = ArrayList<String>()
        var quoteCount = 0
        val sb = StringBuilder()
        for (i in 0 until line.length) {
            val c = line[i]
            if (c == QUOTE) {
                insideQuote = !insideQuote
                quoteCount++
            }
            if (c == COMMA && !insideQuote) {
                result.add(unQuoteUnEscape(sb.toString()))
                sb.clear()
                continue
            }
            sb.append(c)
        }
        result.add(sb.toString())
        if (quoteCount % 2 != 0) {
            return emptyArray()
        }
        return result.toTypedArray()
    }

    private fun unQuoteUnEscape(original: String): String {
        var result = original
        if (QUOTE in result) {
            val m = QUOTE_REPLACE_PATTERN.matchEntire(original)
            if (m != null) {
                result = m.groupValues[1]
            }
            if (ESCAPED_QUOTE in result) {
                result = result.replace(ESCAPED_QUOTE, "\"")
            }
        }
        return result
    }

    /** Quotes and escapes [original] for CSV serialization. */
    public fun quoteEscape(original: String): String {
        var result = original
        if (QUOTE in result) {
            result = result.replace("\"", ESCAPED_QUOTE)
        }
        if (COMMA in result) {
            result = "\"$result\""
        }
        return result
    }
}
