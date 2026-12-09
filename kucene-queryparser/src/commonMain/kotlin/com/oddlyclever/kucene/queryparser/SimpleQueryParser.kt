package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.lowercaseLikeLucene

/**
 * Forgiving human-input query parser supporting weighted multi-field search and bitmask-controlled
 * operators (`+`, `-`, `|`, `"phrase"`, `"phrase"~N`, `prefix*`, `term~N`, `(subquery)`, `\`
 * escape, whitespace delimiters), matching Apache Lucene's `SimpleQueryParser`.
 *
 * Syntax errors (such as unmatched parentheses or quotes or dangling operators) are ignored rather
 * than throwing exceptions. An empty or whitespace-only input produces an empty [BooleanQuery]
 * (matching zero documents); `*` (after trimming whitespace) produces [MatchAllDocsQuery].
 */
public open class SimpleQueryParser(
    protected val analyzer: Analyzer = StandardAnalyzer,
    protected val weights: Map<String, Float>,
    protected val flags: Int = ALL_OPERATORS,
    defaultOperator: Occur = Occur.Should,
    private val fieldAnalyzers: Map<String, Analyzer> = emptyMap(),
) {
    /** Creates a [SimpleQueryParser] targeting a single [field] with weight `1.0f`. */
    public constructor(
        analyzer: Analyzer = StandardAnalyzer,
        field: String,
        flags: Int = ALL_OPERATORS,
        defaultOperator: Occur = Occur.Should,
    ) : this(analyzer, mapOf(field to 1.0f), flags, defaultOperator)

    /**
     * Implicit boolean operator applied between adjacent clauses when neither `+` nor `|` is
     * specified. Only [Occur.Should] and [Occur.Must] are permitted.
     */
    public var defaultOperator: Occur = defaultOperator
        set(value) {
            if (value != Occur.Should && value != Occur.Must) {
                throw IllegalArgumentException("invalid operator: only Should or Must are allowed")
            }
            field = value
        }

    init {
        if (defaultOperator != Occur.Should && defaultOperator != Occur.Must) {
            throw IllegalArgumentException("invalid operator: only Should or Must are allowed")
        }
    }

    /** Parses [queryText] into a [Query], never throwing on malformed user syntax. */
    public open fun parse(queryText: String): Query {
        if (queryText.trim() == "*") {
            return MatchAllDocsQuery
        }
        val data = queryText.toCharArray()
        val buffer = CharArray(data.size)
        val state = State(data, buffer, 0, data.size)
        parseSubQuery(state)
        return state.top ?: BooleanQuery(emptyList())
    }

    private fun analyzerFor(fieldName: String): Analyzer = fieldAnalyzers[fieldName] ?: analyzer

    private fun parseSubQuery(state: State) {
        while (state.index < state.length) {
            val ch = state.data[state.index]
            when {
                ch == '(' && (flags and PRECEDENCE_OPERATORS) != 0 -> consumeSubQuery(state)
                ch == ')' && (flags and PRECEDENCE_OPERATORS) != 0 -> ++state.index
                ch == '"' && (flags and PHRASE_OPERATOR) != 0 -> consumePhrase(state)
                ch == '+' && (flags and AND_OPERATOR) != 0 -> {
                    if (state.currentOperation == null && state.top != null) {
                        state.currentOperation = Occur.Must
                    }
                    ++state.index
                }
                ch == '|' && (flags and OR_OPERATOR) != 0 -> {
                    if (state.currentOperation == null && state.top != null) {
                        state.currentOperation = Occur.Should
                    }
                    ++state.index
                }
                ch == '-' && (flags and NOT_OPERATOR) != 0 -> {
                    ++state.not
                    ++state.index
                    continue
                }
                isSimpleWhitespace(ch) && (flags and WHITESPACE_OPERATOR) != 0 -> ++state.index
                else -> consumeToken(state)
            }
            state.not = 0
        }
    }

    private fun consumeSubQuery(state: State) {
        val start = ++state.index
        var precedence = 1
        var escaped = false

        while (state.index < state.length) {
            if (!escaped) {
                val ch = state.data[state.index]
                if (ch == '\\' && (flags and ESCAPE_OPERATOR) != 0) {
                    escaped = true
                    ++state.index
                    continue
                } else if (ch == '(') {
                    ++precedence
                } else if (ch == ')') {
                    --precedence
                    if (precedence == 0) break
                }
            }
            escaped = false
            ++state.index
        }

        when {
            state.index == state.length -> state.index = start
            state.index == start -> {
                state.currentOperation = null
                ++state.index
            }
            else -> {
                val subState = State(state.data, state.buffer, start, state.index)
                parseSubQuery(subState)
                buildQueryTree(state, subState.top)
                ++state.index
            }
        }
    }

    private fun consumePhrase(state: State) {
        val start = ++state.index
        var copied = 0
        var escaped = false
        var hasSlop = false

        while (state.index < state.length) {
            if (!escaped) {
                val ch = state.data[state.index]
                if (ch == '\\' && (flags and ESCAPE_OPERATOR) != 0) {
                    escaped = true
                    ++state.index
                    continue
                } else if (ch == '"') {
                    if (state.length > state.index + 1 &&
                        state.data[state.index + 1] == '~' &&
                        (flags and NEAR_OPERATOR) != 0
                    ) {
                        state.index++
                        if (state.length > state.index + 1) {
                            hasSlop = true
                        }
                        break
                    } else {
                        break
                    }
                }
            }
            escaped = false
            state.buffer[copied++] = state.data[state.index++]
        }

        when {
            state.index == state.length -> state.index = start
            state.index == start -> {
                state.currentOperation = null
                ++state.index
            }
            else -> {
                val phrase = state.buffer.concatToString(0, copied)
                val branch = if (hasSlop) {
                    newPhraseQuery(phrase, parseFuzziness(state))
                } else {
                    newPhraseQuery(phrase, 0)
                }
                buildQueryTree(state, branch)
                ++state.index
            }
        }
    }

    private fun consumeToken(state: State) {
        var copied = 0
        var escaped = false
        var prefix = false
        var fuzzy = false

        while (state.index < state.length) {
            if (!escaped) {
                val ch = state.data[state.index]
                if (ch == '\\' && (flags and ESCAPE_OPERATOR) != 0) {
                    escaped = true
                    prefix = false
                    ++state.index
                    continue
                } else if (tokenFinished(state)) {
                    break
                } else if (copied > 0 && ch == '~' && (flags and FUZZY_OPERATOR) != 0) {
                    fuzzy = true
                    break
                }
                prefix = copied > 0 && ch == '*' && (flags and PREFIX_OPERATOR) != 0
            }
            escaped = false
            state.buffer[copied++] = state.data[state.index++]
        }

        if (copied > 0) {
            val branch: Query? = if (fuzzy && (flags and FUZZY_OPERATOR) != 0) {
                val token = state.buffer.concatToString(0, copied)
                val fuzziness = minOf(parseFuzziness(state), FuzzyQuery.DEFAULT_MAX_EDITS)
                if (fuzziness == 0) {
                    newDefaultQuery(token)
                } else {
                    newFuzzyQuery(token, fuzziness)
                }
            } else if (prefix) {
                val token = state.buffer.concatToString(0, copied - 1)
                newPrefixQuery(token)
            } else {
                val token = state.buffer.concatToString(0, copied)
                newDefaultQuery(token)
            }
            buildQueryTree(state, branch)
        }
    }

    private fun buildQueryTree(state: State, initialBranch: Query?) {
        if (initialBranch == null) return
        var branch: Query = initialBranch
        if (state.not % 2 == 1) {
            branch = BooleanQuery(
                listOf(
                    BooleanClause(branch, Occur.MustNot),
                    BooleanClause(MatchAllDocsQuery, Occur.Should),
                ),
            )
        }

        val currentTop = state.top
        if (currentTop == null) {
            state.top = branch
        } else {
            val op = state.currentOperation ?: defaultOperator
            state.currentOperation = op

            val parent = if (state.previousOperation != op) {
                BooleanQuery(listOf(BooleanClause(currentTop, op), BooleanClause(branch, op)))
            } else {
                val existing = (currentTop as BooleanQuery).clauses
                BooleanQuery(existing + BooleanClause(branch, op))
            }
            state.top = parent
            state.previousOperation = op
        }
        state.currentOperation = null
    }

    private fun parseFuzziness(state: State): Int {
        val slopText = CharArray(state.length)
        var slopLength = 0
        if (state.data[state.index] == '~') {
            while (state.index < state.length) {
                state.index++
                if (state.index < state.length) {
                    if (tokenFinished(state)) break
                    slopText[slopLength++] = state.data[state.index]
                }
            }
            val fuzzyString = slopText.concatToString(0, slopLength)
            val parsed = if (fuzzyString.isEmpty()) 2 else fuzzyString.toIntOrNull() ?: 0
            return maxOf(0, parsed)
        }
        return 0
    }

    private fun tokenFinished(state: State): Boolean {
        val ch = state.data[state.index]
        return (ch == '"' && (flags and PHRASE_OPERATOR) != 0) ||
            (ch == '|' && (flags and OR_OPERATOR) != 0) ||
            (ch == '+' && (flags and AND_OPERATOR) != 0) ||
            (ch == '(' && (flags and PRECEDENCE_OPERATORS) != 0) ||
            (ch == ')' && (flags and PRECEDENCE_OPERATORS) != 0) ||
            (isSimpleWhitespace(ch) && (flags and WHITESPACE_OPERATOR) != 0)
    }

    /** Factory method to generate a standard query (no phrase or prefix operators). */
    protected open fun newDefaultQuery(text: String): Query? {
        val clauses = mutableListOf<BooleanClause>()
        for ((field, boost) in weights) {
            val q = buildAnalyzedFieldQuery(analyzerFor(field), field, text, quoted = false, defaultOperator, 0)
            if (q != null) {
                val weighted = if (boost != 1.0f) BoostQuery(q, boost) else q
                clauses.add(BooleanClause(weighted, Occur.Should))
            }
        }
        return simplify(BooleanQuery(clauses))
    }

    /** Factory method to generate a fuzzy query. */
    protected open fun newFuzzyQuery(text: String, fuzziness: Int): Query? {
        val clauses = mutableListOf<BooleanClause>()
        for ((field, boost) in weights) {
            val fieldAnalyzer = analyzerFor(field)
            val normalized = if (analyzerFoldsCase(fieldAnalyzer, field)) lowercaseLikeLucene(text) else text
            var q: Query = FuzzyQuery(field = field, term = normalized, maxEdits = fuzziness)
            if (boost != 1.0f) {
                q = BoostQuery(q, boost)
            }
            clauses.add(BooleanClause(q, Occur.Should))
        }
        return simplify(BooleanQuery(clauses))
    }

    /** Factory method to generate a phrase query with [slop]. */
    protected open fun newPhraseQuery(text: String, slop: Int): Query? {
        val clauses = mutableListOf<BooleanClause>()
        for ((field, boost) in weights) {
            val q = buildAnalyzedFieldQuery(analyzerFor(field), field, text, quoted = true, defaultOperator, slop)
            if (q != null) {
                val weighted = if (boost != 1.0f) BoostQuery(q, boost) else q
                clauses.add(BooleanClause(weighted, Occur.Should))
            }
        }
        return simplify(BooleanQuery(clauses))
    }

    /** Factory method to generate a prefix query. */
    protected open fun newPrefixQuery(text: String): Query? {
        val clauses = mutableListOf<BooleanClause>()
        for ((field, boost) in weights) {
            val fieldAnalyzer = analyzerFor(field)
            val normalized = if (analyzerFoldsCase(fieldAnalyzer, field)) lowercaseLikeLucene(text) else text
            var q: Query = PrefixQuery(field = field, prefix = normalized)
            if (boost != 1.0f) {
                q = BoostQuery(q, boost)
            }
            clauses.add(BooleanClause(q, Occur.Should))
        }
        return simplify(BooleanQuery(clauses))
    }

    /** Simplifies a [BooleanQuery] with 0 or 1 clause. */
    protected open fun simplify(bq: BooleanQuery): Query? = when (bq.clauses.size) {
        0 -> null
        1 -> bq.clauses[0].query
        else -> bq
    }

    private fun isSimpleWhitespace(ch: Char): Boolean =
        ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r'

    private class State(
        val data: CharArray,
        val buffer: CharArray,
        var index: Int,
        val length: Int,
    ) {
        var currentOperation: Occur? = null
        var previousOperation: Occur? = null
        var not: Int = 0
        var top: Query? = null
    }

    public companion object {
        /** Enables `AND` operator (`+`). */
        public const val AND_OPERATOR: Int = 1 shl 0

        /** Enables `NOT` operator (`-`). */
        public const val NOT_OPERATOR: Int = 1 shl 1

        /** Enables `OR` operator (`|`). */
        public const val OR_OPERATOR: Int = 1 shl 2

        /** Enables `PREFIX` operator (`*`). */
        public const val PREFIX_OPERATOR: Int = 1 shl 3

        /** Enables `PHRASE` operator (`"`). */
        public const val PHRASE_OPERATOR: Int = 1 shl 4

        /** Enables `PRECEDENCE` operators (`(` and `)`). */
        public const val PRECEDENCE_OPERATORS: Int = 1 shl 5

        /** Enables `ESCAPE` operator (`\`). */
        public const val ESCAPE_OPERATOR: Int = 1 shl 6

        /** Enables `WHITESPACE` operators (`' '`, `'\n'`, `'\r'`, `'\t'`). */
        public const val WHITESPACE_OPERATOR: Int = 1 shl 7

        /** Enables `FUZZY` operator (`~` on single terms). */
        public const val FUZZY_OPERATOR: Int = 1 shl 8

        /** Enables `NEAR` operator (`~` on phrases). */
        public const val NEAR_OPERATOR: Int = 1 shl 9

        /** Default flag mask enabling all operators. */
        public const val ALL_OPERATORS: Int = -1
    }
}
