package com.oddlyclever.kucene.analysis

/**
 * Loads stopword lists, Snowball word lists, stemmer override dictionaries, and comment-filtered
 * line lists from text sources, matching Apache Lucene's `WordlistLoader`.
 */
public object WordlistLoader {
    private val whitespaceRegex = Regex("\\s+")

    /**
     * Reads lines from [text], trims ASCII control/space whitespace on each line, and returns every
     * non-blank entry in encounter order.
     */
    public fun getWordSet(text: String): Set<String> {
        val result = LinkedHashSet<String>()
        for (raw in lineItems(text)) {
            val word = raw.trim { it <= ' ' }
            if (word.isNotEmpty()) {
                result.add(word)
            }
        }
        return result
    }

    /**
     * Reads lines from [text], skipping lines starting with [comment] before trimming, and returns
     * every non-blank entry in encounter order.
     */
    public fun getWordSet(text: String, comment: String): Set<String> {
        val result = LinkedHashSet<String>()
        for (raw in lineItems(text)) {
            if (!raw.startsWith(comment)) {
                val word = raw.trim { it <= ' ' }
                if (word.isNotEmpty()) {
                    result.add(word)
                }
            }
        }
        return result
    }

    /**
     * Parses a Snowball-formatted stopword list from [text] (stripping `|` comments and splitting
     * multi-word lines on whitespace).
     */
    public fun getSnowballWordSet(text: String): Set<String> {
        val result = LinkedHashSet<String>()
        for (raw in lineItems(text)) {
            val commentIdx = raw.indexOf('|')
            val line = if (commentIdx >= 0) raw.substring(0, commentIdx) else raw
            for (word in line.split(whitespaceRegex)) {
                if (word.isNotEmpty()) {
                    result.add(word)
                }
            }
        }
        return result
    }

    /**
     * Parses a tab-separated stem dictionary (`word\tstem`) from [text], matching Lucene's
     * `WordlistLoader.getStemDict`.
     */
    public fun getStemDict(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (raw in lineItems(text)) {
            val tab = raw.indexOf('\t')
            if (tab >= 0) {
                result[raw.substring(0, tab)] = raw.substring(tab + 1)
            }
        }
        return result
    }

    /**
     * Returns all non-blank, non-`#`-comment lines from [text], stripping an initial UTF-8 BOM
     * (`U+FEFF`) when present on the first non-empty output line and trimming each kept line.
     */
    public fun getLines(text: String): List<String> {
        val lines = ArrayList<String>()
        for (raw in lineItems(text)) {
            var line = raw
            if (lines.isEmpty() && line.isNotEmpty() && line[0] == '\uFEFF') {
                line = line.substring(1)
            }
            if (line.startsWith('#')) continue
            line = line.trim { it <= ' ' }
            if (line.isEmpty()) continue
            lines.add(line)
        }
        return lines
    }

    private fun lineItems(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val raw = text.lines()
        return if (text.endsWith('\n') || text.endsWith('\r')) {
            raw.dropLast(1)
        } else {
            raw
        }
    }
}
