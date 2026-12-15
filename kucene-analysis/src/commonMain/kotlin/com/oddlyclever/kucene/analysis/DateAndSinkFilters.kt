package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Filters out tokens whose terms cannot be parsed as dates according to [matcher] or a
 * `SimpleDateFormat`-style pattern, matching Apache Lucene's `DateRecognizerFilter`.
 *
 * Accepted tokens retain their original [Token.position], offsets, and [Token.positionLength]
 * (matching `FilteringTokenFilter` position increment accumulation).
 */
public class DateRecognizerFilter(
    private val matcher: (String) -> Boolean,
) : TokenFilter {

    /**
     * Creates a filter accepting tokens matching [pattern] (`y`, `M`, `d` fields and literals such
     * as `"MM/dd/yyyy"`, `"yyyy-MM-dd"`, or [DEFAULT_DATE_PATTERN]).
     *
     * When [lenient] is `false` (default), calendar bounds (months `1..12` and leap-year day
     * counts) are strictly enforced.
     */
    public constructor(
        pattern: String = DEFAULT_DATE_PATTERN,
        lenient: Boolean = false,
    ) : this(matcher = { term -> matchesPattern(term, pattern, lenient) })

    /** Returns `true` if [token] matches the configured date pattern, matching Lucene's `FilteringTokenFilter.accept`. */
    public fun accept(token: Token): Boolean = matcher(token.term)

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        return tokens.filter(::accept)
    }

    /**
     * Filters [tokens] while preserving token attributes on accepted date tokens.
     */
    public fun filterAttributed(tokens: List<AttributedToken>): List<AttributedToken> {
        if (tokens.isEmpty()) return emptyList()
        return tokens.filter { accept(it.token) }
    }

    public companion object {
        /** Default Lucene token type string for dates (`"date"`). */
        public const val DATE_TYPE: String = "date"

        /**
         * Default English `DateFormat.DEFAULT` pattern (`"MMM d, yyyy"`).
         */
        public const val DEFAULT_DATE_PATTERN: String = "MMM d, yyyy"

        private val MONTHS_FULL: List<String> = listOf(
            "january", "february", "march", "april", "may", "june",
            "july", "august", "september", "october", "november", "december",
        )

        private val MONTHS_SHORT: List<String> = listOf(
            "jan", "feb", "mar", "apr", "may", "jun",
            "jul", "aug", "sep", "oct", "nov", "dec",
        )

        /**
         * Returns `true` if [value] parses cleanly under [pattern]. Supports date pattern letters
         * `y` (`yy`/`yyyy`), `M` (`M`/`MM`/`MMM`/`MMMM`), and `d` (`d`/`dd`), plus `'...'`
         * quoted literals and separator characters.
         */
        public fun matchesPattern(
            value: String,
            pattern: String,
            lenient: Boolean = false,
        ): Boolean {
            if (value.isEmpty() || pattern.isEmpty()) return false
            val ops = compilePattern(pattern) ?: return false
            var pos = 0
            var year = 1970
            var month = 1
            var day = 1
            var hasYear = false
            var hasMonth = false
            var hasDay = false

            for (idx in ops.indices) {
                val op = ops[idx]
                when (op) {
                    is Op.Literal -> {
                        if (!value.startsWith(op.text, pos)) return false
                        pos += op.text.length
                    }
                    is Op.Year -> {
                        val digits = readDigits(value, pos, maxDigits = if (op.len <= 2) 2 else 4)
                        if (digits < 1) return false
                        if (op.len == 2 && digits != 2) return false
                        val parsed = value.substring(pos, pos + digits).toInt()
                        year = if (op.len == 2) 2000 + parsed else parsed
                        hasYear = true
                        pos += digits
                    }
                    is Op.MonthNum -> {
                        val nextIsNumeric = ops.getOrNull(idx + 1)?.let {
                            it is Op.DayNum || it is Op.Year || it is Op.MonthNum
                        } == true
                        val maxD = if (nextIsNumeric) op.len else 2
                        val digits = readDigits(value, pos, maxDigits = maxD)
                        if (digits < 1) return false
                        month = value.substring(pos, pos + digits).toInt()
                        hasMonth = true
                        pos += digits
                    }
                    is Op.MonthName -> {
                        val matched = matchMonthName(value, pos) ?: return false
                        month = matched.first
                        hasMonth = true
                        pos += matched.second
                    }
                    is Op.DayNum -> {
                        val nextIsNumeric = ops.getOrNull(idx + 1)?.let {
                            it is Op.DayNum || it is Op.Year || it is Op.MonthNum
                        } == true
                        val maxD = if (nextIsNumeric) op.len else 2
                        val digits = readDigits(value, pos, maxDigits = maxD)
                        if (digits < 1) return false
                        day = value.substring(pos, pos + digits).toInt()
                        hasDay = true
                        pos += digits
                    }
                }
            }

            if (pos != value.length) return false
            if (lenient) return true

            if (hasMonth && month !in 1..12) return false
            if (hasDay) {
                val maxDay = if (hasMonth) {
                    daysInMonth(if (hasYear) year else 2000, month)
                } else {
                    31
                }
                if (day !in 1..maxDay) return false
            }
            return true
        }

        private sealed class Op {
            class Literal(val text: String) : Op()
            class Year(val len: Int) : Op()
            class MonthNum(val len: Int) : Op()
            data object MonthName : Op()
            class DayNum(val len: Int) : Op()
        }

        private fun compilePattern(pattern: String): List<Op>? {
            val ops = ArrayList<Op>()
            var i = 0
            while (i < pattern.length) {
                val ch = pattern[i]
                when {
                    ch == '\'' -> {
                        if (i + 1 < pattern.length && pattern[i + 1] == '\'') {
                            ops.add(Op.Literal("'"))
                            i += 2
                        } else {
                            val end = pattern.indexOf('\'', i + 1)
                            if (end < 0) return null
                            ops.add(Op.Literal(pattern.substring(i + 1, end)))
                            i = end + 1
                        }
                    }
                    ch == 'y' || ch == 'M' || ch == 'd' -> {
                        var end = i + 1
                        while (end < pattern.length && pattern[end] == ch) end++
                        val count = end - i
                        when (ch) {
                            'y' -> ops.add(Op.Year(count))
                            'M' -> if (count >= 3) ops.add(Op.MonthName) else ops.add(Op.MonthNum(count))
                            'd' -> ops.add(Op.DayNum(count))
                        }
                        i = end
                    }
                    ch in 'A'..'Z' || ch in 'a'..'z' -> return null
                    else -> {
                        ops.add(Op.Literal(ch.toString()))
                        i++
                    }
                }
            }
            return ops
        }

        private fun readDigits(s: String, start: Int, maxDigits: Int): Int {
            var count = 0
            while (start + count < s.length && count < maxDigits && s[start + count] in '0'..'9') {
                count++
            }
            return count
        }

        private fun matchMonthName(s: String, start: Int): Pair<Int, Int>? {
            val lowerTail = s.substring(start).lowercase()
            for (idx in MONTHS_FULL.indices) {
                val full = MONTHS_FULL[idx]
                if (lowerTail.startsWith(full)) return (idx + 1) to full.length
            }
            for (idx in MONTHS_SHORT.indices) {
                val short = MONTHS_SHORT[idx]
                if (lowerTail.startsWith(short)) return (idx + 1) to short.length
            }
            return null
        }

        private fun daysInMonth(year: Int, month: Int): Int = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
            else -> 0
        }
    }
}

/**
 * [TokenFilter] capturing token snapshots passed through it so multiple independent downstream
 * sinks ([SinkTokenStream] / [AttributedSink]) can consume different filter pipelines without
 * re-tokenizing the input, matching Apache Lucene's `TeeSinkTokenFilter`.
 */
public class TeeSinkTokenFilter : TokenFilter {
    private var cachedTokens: List<Token> = emptyList()
    private var cachedAttributed: List<AttributedToken> = emptyList()

    /**
     * Downstream view reading plain [Token]s captured by this [TeeSinkTokenFilter].
     */
    public class SinkTokenStream internal constructor(
        private val tee: TeeSinkTokenFilter,
    ) {
        /** Returns a snapshot of the tokens most recently captured by the parent tee. */
        public fun tokens(): List<Token> = tee.snapshotTokens()

        /** Runs [filters] sequentially over the captured tokens. */
        public fun filterWith(vararg filters: TokenFilter): List<Token> =
            filterWith(filters.toList())

        /** Runs [filters] sequentially over the captured tokens. */
        public fun filterWith(filters: List<TokenFilter>): List<Token> {
            var current = tee.snapshotTokens()
            for (f in filters) {
                current = f.filter(current)
            }
            return current
        }
    }

    /**
     * Downstream view reading [AttributedToken]s captured by this [TeeSinkTokenFilter].
     */
    public class AttributedSink internal constructor(
        private val tee: TeeSinkTokenFilter,
    ) {
        /** Returns a snapshot of the attributed tokens most recently captured by the parent tee. */
        public fun tokens(): List<AttributedToken> = tee.snapshotAttributed()

        /** Runs [filters] sequentially over the captured attributed tokens. */
        public fun filterWith(vararg filters: AttributedTokenFilter): List<AttributedToken> =
            filterWith(filters.toList())

        /** Runs [filters] sequentially over the captured attributed tokens. */
        public fun filterWith(filters: List<AttributedTokenFilter>): List<AttributedToken> {
            var current = tee.snapshotAttributed()
            for (f in filters) {
                current = f.filter(current)
            }
            return current
        }
    }

    /** Creates a new [SinkTokenStream] fed whenever this tee filters tokens. */
    public fun newSinkTokenStream(): SinkTokenStream = SinkTokenStream(this)

    /** Creates a new [AttributedSink] fed whenever this tee filters attributed tokens. */
    public fun newAttributedSink(): AttributedSink = AttributedSink(this)

    /** Clears any cached token snapshots stored in this tee. */
    public fun reset() {
        cachedTokens = emptyList()
        cachedAttributed = emptyList()
    }

    /** Captures all [tokens] into this tee for downstream sinks without returning a stream. */
    public fun consumeAllTokens(tokens: List<Token>) {
        filter(tokens)
    }

    /** Captures all attributed [tokens] into this tee for downstream sinks. */
    public fun consumeAllAttributedTokens(tokens: List<AttributedToken>) {
        filterAttributed(tokens)
    }

    override fun filter(tokens: List<Token>): List<Token> {
        val snapshot = tokens.toList()
        cachedTokens = snapshot
        cachedAttributed = snapshot.map { AttributedToken(it) }
        return tokens
    }

    /**
     * Captures a deep snapshot of [tokens] for sinks and returns [tokens] unchanged.
     */
    public fun filterAttributed(tokens: List<AttributedToken>): List<AttributedToken> {
        val snapshot = tokens.map { it.copy(payload = it.payload?.copyOf()) }
        cachedAttributed = snapshot
        cachedTokens = snapshot.map { it.token }
        return tokens
    }

    private fun snapshotTokens(): List<Token> = cachedTokens.toList()

    private fun snapshotAttributed(): List<AttributedToken> =
        cachedAttributed.map { it.copy(payload = it.payload?.copyOf()) }
}
