package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer

/**
 * Trie-backed mapping from single- or multi-token phrases to synonym expansion phrases and
 * `keepOrig` flags, matching Apache Lucene's `SynonymMap`.
 *
 * Build instances using [Builder], [SolrSynonymParser], or [WordnetSynonymParser], then pass them
 * to [SynonymGraphFilter].
 *
 * @property maxHorizontalContext Maximum number of tokens in any input phrase in this map.
 */
public class SynonymMap internal constructor(
    internal val root: TrieNode,
    public val maxHorizontalContext: Int,
    public val isEmpty: Boolean,
) {
    internal class Entry(
        val outputs: List<List<String>>,
        val includeOrig: Boolean,
    )

    internal class TrieNode {
        val children: HashMap<String, TrieNode> = HashMap()
        var entry: Entry? = null
    }

    /**
     * Builder for constructing a [SynonymMap] from explicit `(input, output, includeOrig)` rules.
     *
     * Mirrors Apache Lucene's `SynonymMap.Builder`.
     *
     * @property dedup When `true`, duplicate output phrases mapped to the same input phrase are
     *   deduplicated while preserving first-seen order.
     */
    public open class Builder(
        public val dedup: Boolean = true,
    ) {
        private class MutableEntry {
            val outputs: MutableList<List<String>> = ArrayList()
            var includeOrig: Boolean = false
        }

        private val rules: LinkedHashMap<List<String>, MutableEntry> = LinkedHashMap()
        private var maxInputTokens: Int = 0

        /**
         * Adds a synonym rule mapping [input] tokens to [output] tokens.
         *
         * @param includeOrig When `true`, the original matched input tokens are preserved alongside
         *   the synonym outputs (`keepOrig`).
         */
        public fun add(
            input: List<String>,
            output: List<String>,
            includeOrig: Boolean,
        ) {
            require(input.isNotEmpty()) { "input must not be empty" }
            require(output.isNotEmpty()) { "output must not be empty" }
            for (word in input) {
                require(word.isNotEmpty()) { "empty word in input is not allowed" }
            }
            for (word in output) {
                require(word.isNotEmpty()) { "empty word in output is not allowed" }
            }
            if (input.size > maxInputTokens) {
                maxInputTokens = input.size
            }
            val key = input.toList()
            val entry = rules.getOrPut(key) { MutableEntry() }
            if (includeOrig) {
                entry.includeOrig = true
            }
            val outCopy = output.toList()
            if (!dedup || outCopy !in entry.outputs) {
                entry.outputs.add(outCopy)
            }
        }

        /**
         * Adds a synonym rule where tokens inside [input] and [output] are delimited by
         * [WORD_SEPARATOR] (`'\u0000'`).
         */
        public fun add(
            input: String,
            output: String,
            includeOrig: Boolean,
        ) {
            add(input.split(WORD_SEPARATOR), output.split(WORD_SEPARATOR), includeOrig)
        }

        /** Compiles added rules into an immutable [SynonymMap]. */
        public open fun build(): SynonymMap {
            val root = TrieNode()
            for ((inputWords, mutableEntry) in rules) {
                var node = root
                for (word in inputWords) {
                    node = node.children.getOrPut(word) { TrieNode() }
                }
                node.entry = Entry(
                    outputs = mutableEntry.outputs.toList(),
                    includeOrig = mutableEntry.includeOrig,
                )
            }
            return SynonymMap(
                root = root,
                maxHorizontalContext = maxInputTokens,
                isEmpty = rules.isEmpty(),
            )
        }

        public companion object {
            /** Joins [words] with [WORD_SEPARATOR] (`'\u0000'`), matching Lucene's `Builder.join`. */
            public fun join(words: List<String>): String = words.joinToString(WORD_SEPARATOR.toString())
        }
    }

    /**
     * Abstract parser for reading structured synonym rule text into a [SynonymMap], matching Apache
     * Lucene's `org.apache.lucene.analysis.synonym.SynonymMap.Parser`.
     */
    public abstract class Parser(
        dedup: Boolean = true,
        public val analyzer: Analyzer = WhitespaceAnalyzer,
    ) : Builder(dedup) {
        /** Parses [rulesText] and builds a [SynonymMap]. */
        public abstract fun parse(rulesText: String): SynonymMap

        /**
         * Analyzes [text] using [analyzer], validating single-word-per-position continuity and
         * returning the tokenized terms.
         */
        public open fun analyze(text: String): List<String> = analyzeSynonymPhrase(analyzer, text)
    }

    /**
     * Parser for Solr-format synonym rules:
     * - Blank lines and lines starting with `#` are ignored.
     * - Explicit rules (`lhs1, lhs2 => rhs1, rhs2`) replace matched LHS phrases with RHS phrases
     *   with `includeOrig = false`.
     * - Equivalence lists (`a, b, c`) either expand all ordered pairs (`expand = true`,
     *   `includeOrig = true`) or map every term to the first term (`expand = false`,
     *   `includeOrig = false`).
     *
     * Mirrors Apache Lucene's `SolrSynonymParser`.
     */
    public class SolrSynonymParser(
        dedup: Boolean = true,
        public val expand: Boolean = true,
        analyzer: Analyzer = WhitespaceAnalyzer,
    ) : Parser(dedup = dedup, analyzer = analyzer) {
        /** Parses [rulesText] and adds all rules to this parser's builder. */
        public fun addRules(rulesText: String) {
            val lines = rulesText.split('\n')
            for ((idx, rawLine) in lines.withIndex()) {
                val line = rawLine.trimEnd('\r')
                if (line.isEmpty() || line[0] == '#') {
                    continue
                }
                try {
                    parseLine(line)
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException(
                        "Invalid synonym rule at line ${idx + 1}: ${e.message}",
                        e,
                    )
                }
            }
        }

        /** Parses [rulesText] and immediately builds a [SynonymMap]. */
        override fun parse(rulesText: String): SynonymMap {
            addRules(rulesText)
            return build()
        }

        private fun parseLine(line: String) {
            val sides = split(line, "=>")
            if (sides.size > 1) {
                require(sides.size == 2) {
                    "more than one explicit mapping specified on the same line"
                }
                val inputStrings = split(sides[0], ",")
                val inputs = inputStrings.map { analyze(unescape(it).trim()) }

                val outputStrings = split(sides[1], ",")
                val outputs = outputStrings.map { analyze(unescape(it).trim()) }

                for (inp in inputs) {
                    for (out in outputs) {
                        add(inp, out, includeOrig = false)
                    }
                }
            } else {
                val inputStrings = split(line, ",")
                val inputs = inputStrings.map { analyze(unescape(it).trim()) }
                if (expand) {
                    for (i in inputs.indices) {
                        for (j in inputs.indices) {
                            if (i != j) {
                                add(inputs[i], inputs[j], includeOrig = true)
                            }
                        }
                    }
                } else {
                    for (i in inputs.indices) {
                        add(inputs[i], inputs[0], includeOrig = false)
                    }
                }
            }
        }

        private companion object {
            fun split(s: String, separator: String): List<String> {
                val list = ArrayList<String>(2)
                val sb = StringBuilder()
                var pos = 0
                val end = s.length
                while (pos < end) {
                    if (s.startsWith(separator, pos)) {
                        if (sb.isNotEmpty()) {
                            list.add(sb.toString())
                            sb.setLength(0)
                        }
                        pos += separator.length
                        continue
                    }
                    var ch = s[pos++]
                    if (ch == '\\') {
                        sb.append(ch)
                        if (pos >= end) break
                        ch = s[pos++]
                    }
                    sb.append(ch)
                }
                if (sb.isNotEmpty()) {
                    list.add(sb.toString())
                }
                return list
            }

            fun unescape(s: String): String {
                if ('\\' !in s) return s
                val sb = StringBuilder(s.length)
                var i = 0
                while (i < s.length) {
                    val ch = s[i]
                    if (ch == '\\' && i < s.length - 1) {
                        sb.append(s[++i])
                    } else {
                        sb.append(ch)
                    }
                    i++
                }
                return sb.toString()
            }
        }
    }

    /**
     * Parser for Princeton WordNet Prolog synset rules (`s(synSetID, w_num, 'word', ...).`),
     * mirroring Apache Lucene's `org.apache.lucene.analysis.synonym.WordnetSynonymParser`.
     *
     * Consecutive lines sharing the same 9-digit synset identifier (`line.substring(2, 11)`)
     * form a synset. Single quotes inside entries escaped as `''` are unescaped to `'`.
     */
    public class WordnetSynonymParser(
        dedup: Boolean = true,
        public val expand: Boolean = true,
        analyzer: Analyzer = WhitespaceAnalyzer,
    ) : Parser(dedup = dedup, analyzer = analyzer) {
        /** Parses WordNet Prolog [rulesText] and adds all synset rules to this parser's builder. */
        public fun addRules(rulesText: String) {
            val lines = rulesText.split('\n')
            var lastSynSetID = ""
            val synset = ArrayList<List<String>>(8)

            for ((idx, rawLine) in lines.withIndex()) {
                val line = rawLine.trimEnd('\r')
                if (idx == lines.lastIndex && line.isEmpty()) {
                    continue
                }
                try {
                    require(line.length >= 11) { "line too short for synset header" }
                    val synSetID = line.substring(2, 11)
                    if (synSetID != lastSynSetID) {
                        addInternal(synset)
                        synset.clear()
                    }
                    synset.add(parseSynonym(line))
                    lastSynSetID = synSetID
                } catch (e: RuntimeException) {
                    throw IllegalArgumentException(
                        "Invalid synonym rule at line ${idx + 1}: ${e.message}",
                        e,
                    )
                }
            }

            addInternal(synset)
        }

        /** Parses [rulesText] and immediately builds a [SynonymMap]. */
        override fun parse(rulesText: String): SynonymMap {
            addRules(rulesText)
            return build()
        }

        private fun parseSynonym(line: String): List<String> {
            val openQuote = line.indexOf('\'')
            val closeQuote = line.lastIndexOf('\'')
            require(openQuote >= 0 && closeQuote > openQuote) {
                "missing quoted term in synset line"
            }
            val text = line.substring(openQuote + 1, closeQuote).replace("''", "'")
            return analyze(text)
        }

        private fun addInternal(synset: List<List<String>>) {
            if (synset.size <= 1) return
            if (expand) {
                for (i in synset.indices) {
                    for (j in synset.indices) {
                        if (i != j) {
                            add(synset[i], synset[j], includeOrig = true)
                        }
                    }
                }
            } else {
                for (i in synset.indices) {
                    add(synset[i], synset[0], includeOrig = false)
                }
            }
        }
    }

    public companion object {
        /** Word separator used in string-based synonym keys/outputs (`'\u0000'`). */
        public const val WORD_SEPARATOR: Char = '\u0000'
    }
}

/** Top-level alias for [SynonymMap.WordnetSynonymParser], matching Lucene's class name. */
public typealias WordnetSynonymParser = SynonymMap.WordnetSynonymParser

private fun analyzeSynonymPhrase(analyzer: Analyzer, text: String): List<String> {
    val tokens = analyzer.tokenize("", text)
    require(tokens.isNotEmpty()) { "term '$text' analyzed to empty token stream" }
    val result = ArrayList<String>(tokens.size)
    var prevPos = -1
    for (tok in tokens) {
        require(tok.term.isNotEmpty()) { "term '$text' analyzed to a zero-length token" }
        val posInc = tok.position - prevPos
        require(posInc == 1) {
            "term '$text' analyzed to token '${tok.term}' with posInc != 1 (got $posInc)"
        }
        prevPos = tok.position
        result.add(tok.term)
    }
    return result
}
