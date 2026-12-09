package com.oddlyclever.kucene.store.automaton

/**
 * Unicode simple case-folding and special-casing table used by [RegExp] and [Automata] for
 * case-insensitive matching.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.CaseExpansion`.
 */
internal object CaseExpansion {
    fun expand(c: Int, fn: (Int) -> Unit) {
        fn(c)
        val upper = toUpperCaseCodePoint(c)
        if (upper != c) {
            fn(upper)
        }
        val lower = toLowerCaseCodePoint(c)
        if (lower != c) {
            fn(lower)
        }
        when (c) {
            0x004B -> fn(0x212A) // K -> KELVIN SIGN
            0x0053 -> fn(0x017F) // S -> LATIN SMALL LETTER LONG S
            0x006B -> fn(0x212A) // k -> KELVIN SIGN
            0x0073 -> fn(0x017F) // s -> LATIN SMALL LETTER LONG S
            0x00B5 -> fn(0x03BC) // MICRO SIGN -> GREEK SMALL LETTER MU
            0x00C5 -> fn(0x212B) // A WITH RING ABOVE -> ANGSTROM SIGN
            0x00DF -> {
                fn(0x1E9E) // LATIN CAPITAL LETTER SHARP S
                fn(0x1DF95) // LATIN SMALL LIGATURE LONG S WITH DESCENDER S
            }
            0x00E5 -> fn(0x212B) // a WITH RING ABOVE -> ANGSTROM SIGN
            0x017F -> fn(0x0073) // LATIN SMALL LETTER LONG S -> s
            0x01C4 -> fn(0x01C5)
            0x01C6 -> fn(0x01C5)
            0x01C7 -> fn(0x01C8)
            0x01C9 -> fn(0x01C8)
            0x01CA -> fn(0x01CB)
            0x01CC -> fn(0x01CB)
            0x01F1 -> fn(0x01F2)
            0x01F3 -> fn(0x01F2)
            0x0345 -> {
                fn(0x03B9)
                fn(0x1FBE)
            }
            0x0390 -> fn(0x1FD3)
            0x0392 -> fn(0x03D0)
            0x0395 -> fn(0x03F5)
            0x0398 -> {
                fn(0x03D1)
                fn(0x03F4)
            }
            0x0399 -> {
                fn(0x0345)
                fn(0x1FBE)
            }
            0x039A -> fn(0x03F0)
            0x039C -> fn(0x00B5)
            0x03A0 -> fn(0x03D6)
            0x03A1 -> fn(0x03F1)
            0x03A3 -> fn(0x03C2)
            0x03A6 -> fn(0x03D5)
            0x03A9 -> fn(0x2126)
            0x03B0 -> fn(0x1FE3)
            0x03B2 -> fn(0x03D0)
            0x03B5 -> fn(0x03F5)
            0x03B8 -> {
                fn(0x03D1)
                fn(0x03F4)
            }
            0x03B9 -> {
                fn(0x0345)
                fn(0x1FBE)
            }
            0x03BA -> fn(0x03F0)
            0x03BC -> fn(0x00B5)
            0x03C0 -> fn(0x03D6)
            0x03C1 -> fn(0x03F1)
            0x03C2 -> fn(0x03C3)
            0x03C3 -> fn(0x03C2)
            0x03C6 -> fn(0x03D5)
            0x03C9 -> fn(0x2126)
            0x03D0 -> fn(0x03B2)
            0x03D1 -> {
                fn(0x03B8)
                fn(0x03F4)
            }
            0x03D5 -> fn(0x03C6)
            0x03D6 -> fn(0x03C0)
            0x03F0 -> fn(0x03BA)
            0x03F1 -> fn(0x03C1)
            0x03F4 -> {
                fn(0x0398)
                fn(0x03D1)
            }
            0x03F5 -> fn(0x03B5)
            0x0412 -> fn(0x1C80)
            0x0414 -> fn(0x1C81)
            0x041E -> fn(0x1C82)
            0x0421 -> fn(0x1C83)
            0x0422 -> {
                fn(0x1C84)
                fn(0x1C85)
            }
            0x042A -> fn(0x1C86)
            0x0432 -> fn(0x1C80)
            0x0434 -> fn(0x1C81)
            0x043E -> fn(0x1C82)
            0x0441 -> fn(0x1C83)
            0x0442 -> {
                fn(0x1C84)
                fn(0x1C85)
            }
            0x044A -> fn(0x1C86)
            0x0462 -> fn(0x1C87)
            0x0463 -> fn(0x1C87)
            0x1C80 -> fn(0x0432)
            0x1C81 -> fn(0x0434)
            0x1C82 -> fn(0x043E)
            0x1C83 -> fn(0x0441)
            0x1C84 -> {
                fn(0x0442)
                fn(0x1C85)
            }
            0x1C85 -> {
                fn(0x0442)
                fn(0x1C84)
            }
            0x1C86 -> fn(0x044A)
            0x1C87 -> fn(0x0463)
            0x1C88 -> fn(0xA64B)
            0x1E60 -> fn(0x1E9B)
            0x1E61 -> fn(0x1E9B)
            0x1E9B -> fn(0x1E61)
            0x1E9E -> fn(0x1DF95)
            0x1FBE -> {
                fn(0x0345)
                fn(0x03B9)
            }
            0x1FD3 -> fn(0x0390)
            0x1FE3 -> fn(0x03B0)
            0x2126 -> fn(0x03A9)
            0x212A -> fn(0x004B)
            0x212B -> fn(0x00C5)
            0xA64A -> fn(0x1C88)
            0xA64B -> fn(0x1C88)
            0xFB05 -> fn(0xFB06)
            0xFB06 -> fn(0xFB05)
            0x1DF95 -> {
                fn(0x00DF)
                fn(0x1E9E)
            }
        }
    }

    private fun toUpperCaseCodePoint(c: Int): Int = when (c) {
        in 0..0xFFFF -> c.toChar().uppercaseChar().code
        in 0x10428..0x1044F -> c - 0x28
        in 0x104D8..0x104FB -> c - 0x28
        in 0x10CC0..0x10CF2 -> c - 0x40
        in 0x118C0..0x118DF -> c - 0x20
        in 0x16E60..0x16E7F -> c - 0x20
        in 0x1E922..0x1E943 -> c - 0x22
        else -> c
    }

    private fun toLowerCaseCodePoint(c: Int): Int = when (c) {
        in 0..0xFFFF -> c.toChar().lowercaseChar().code
        in 0x10400..0x10427 -> c + 0x28
        in 0x104B0..0x104D3 -> c + 0x28
        in 0x10C80..0x10CB2 -> c + 0x40
        in 0x118A0..0x118BF -> c + 0x20
        in 0x16E40..0x16E5F -> c + 0x20
        in 0x1E900..0x1E921 -> c + 0x22
        else -> c
    }
}

/**
 * Automaton provider for resolving named `<identifier>` references inside [RegExp].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.AutomatonProvider`.
 */
public fun interface AutomatonProvider {
    /**
     * Returns the [Automaton] associated with [name], or `null` if no such automaton exists.
     */
    public fun getAutomaton(name: String): Automaton?
}

/**
 * Regular expression parser and compiler producing [Automaton] instances.
 *
 * Supports union (`|`), optional intersection (`&`), concatenation, repetition (`?`, `*`, `+`,
 * `{n}`, `{n,}`, `{n,m}`), character classes (`[...]`, `[^...]`, `\d`, `\D`, `\s`, `\S`, `\w`,
 * `\W`), wildcard (`.`), quoted literals (`"..."`), grouping (`(...)`), optional empty language
 * (`#`), optional any-string (`@`), optional named automata (`<name>`), optional numerical
 * intervals (`<min-max>`), and case-insensitive matching flags ([CASE_INSENSITIVE],
 * [CASE_INSENSITIVE_RANGE]).
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.RegExp`.
 */
public class RegExp {

    /** AST node kind for a parsed [RegExp]. */
    public enum class Kind {
        /** Union of two subexpressions. */
        REGEXP_UNION,

        /** Concatenation of two subexpressions. */
        REGEXP_CONCATENATION,

        /** Intersection of two subexpressions. */
        REGEXP_INTERSECTION,

        /** Optional (`?`) subexpression. */
        REGEXP_OPTIONAL,

        /** Zero-or-more (`*`) repetition. */
        REGEXP_REPEAT,

        /** Bounded-below (`{min,}`) repetition. */
        REGEXP_REPEAT_MIN,

        /** Bounded (`{min,max}`) repetition. */
        REGEXP_REPEAT_MINMAX,

        /** Complemented subexpression (used for negated character classes). */
        REGEXP_COMPLEMENT,

        /** Single code point. */
        REGEXP_CHAR,

        /** Single inclusive code-point range. */
        REGEXP_CHAR_RANGE,

        /** Union of multiple inclusive code-point ranges. */
        REGEXP_CHAR_CLASS,

        /** Any single Unicode code point (`.`). */
        REGEXP_ANYCHAR,

        /** Empty language (`#`). */
        REGEXP_EMPTY,

        /** Exact literal string. */
        REGEXP_STRING,

        /** Any Unicode string (`@`). */
        REGEXP_ANYSTRING,

        /** Named external automaton reference (`<name>`). */
        REGEXP_AUTOMATON,

        /** Decimal integer interval (`<n-m>`). */
        REGEXP_INTERVAL,
    }

    /** Type of this expression node. */
    public val kind: Kind

    /** First child expression, if applicable. */
    public val exp1: RegExp?

    /** Second child expression, if applicable. */
    public val exp2: RegExp?

    /** String literal or named automaton identifier, if applicable. */
    public val s: String?

    /** Single code point for [Kind.REGEXP_CHAR]. */
    public val c: Int

    /** Lower repetition bound or interval minimum. */
    public val min: Int

    /** Upper repetition bound or interval maximum. */
    public val max: Int

    /** Zero-padded fixed digit width for [Kind.REGEXP_INTERVAL], or `0` for unpadded. */
    public val digits: Int

    /** Inclusive range start code points for [Kind.REGEXP_CHAR_RANGE] / [Kind.REGEXP_CHAR_CLASS]. */
    public val from: IntArray?

    /** Inclusive range end code points for [Kind.REGEXP_CHAR_RANGE] / [Kind.REGEXP_CHAR_CLASS]. */
    public val to: IntArray?

    private val originalString: String?
    internal val flags: Int
    private var pos: Int = 0

    /**
     * Constructs a [RegExp] from [s] with all optional syntax flags ([ALL]) enabled.
     *
     * @throws IllegalArgumentException if [s] contains invalid syntax.
     */
    public constructor(s: String) : this(s, ALL, 0)

    /**
     * Constructs a [RegExp] from [s] with [syntaxFlags] controlling optional syntax constructs.
     *
     * @throws IllegalArgumentException if [s] or [syntaxFlags] is invalid.
     */
    public constructor(s: String, syntaxFlags: Int) : this(s, syntaxFlags, 0)

    /**
     * Constructs a [RegExp] from [s] with [syntaxFlags] and [matchFlags] (such as
     * [CASE_INSENSITIVE] and [CASE_INSENSITIVE_RANGE]).
     *
     * @throws IllegalArgumentException if [s] or any flag value is invalid.
     */
    public constructor(s: String, syntaxFlags: Int, matchFlags: Int) {
        require(syntaxFlags <= ALL) { "Illegal syntax flag" }
        require(!(matchFlags > 0 && matchFlags <= ALL)) { "Illegal match flag" }
        require((matchFlags and REMOVED_ASCII_CASE_INSENSITIVE) == 0) {
            "The ASCII_CASE_INSENSITIVE match flag (0x0100) has been removed, use CASE_INSENSITIVE"
        }
        flags = syntaxFlags or matchFlags
        originalString = s
        val e = if (s.isEmpty()) {
            makeString(flags, "")
        } else {
            val parsed = parseUnionExp()
            if (pos < originalString.length) {
                throw IllegalArgumentException("end-of-string expected at position $pos")
            }
            parsed
        }
        kind = e.kind
        exp1 = e.exp1
        exp2 = e.exp2
        this.s = e.s
        c = e.c
        min = e.min
        max = e.max
        digits = e.digits
        from = e.from
        to = e.to
    }

    private constructor(
        flags: Int,
        kind: Kind,
        exp1: RegExp?,
        exp2: RegExp?,
        s: String?,
        c: Int,
        min: Int,
        max: Int,
        digits: Int,
        from: IntArray?,
        to: IntArray?,
    ) {
        this.originalString = null
        this.kind = kind
        this.flags = flags
        this.exp1 = exp1
        this.exp2 = exp2
        this.s = s
        this.c = c
        this.min = min
        this.max = max
        this.digits = digits
        this.from = from
        this.to = to
    }

    /** Compiles this regular expression into an [Automaton] with no external named automata. */
    public fun toAutomaton(): Automaton = toAutomaton(null, null)

    /**
     * Compiles this regular expression into an [Automaton], resolving `<name>` references via
     * [automatonProvider].
     */
    public fun toAutomaton(automatonProvider: AutomatonProvider): Automaton =
        toAutomaton(null, automatonProvider)

    /**
     * Compiles this regular expression into an [Automaton], resolving `<name>` references via
     * [automata].
     */
    public fun toAutomaton(automata: Map<String, Automaton>): Automaton =
        toAutomaton(automata, null)

    private fun toAutomaton(
        automata: Map<String, Automaton>?,
        automatonProvider: AutomatonProvider?,
    ): Automaton = when (kind) {
        Kind.REGEXP_UNION -> {
            val list = ArrayList<Automaton>()
            findLeaves(exp1!!, Kind.REGEXP_UNION, list, automata, automatonProvider)
            findLeaves(exp2!!, Kind.REGEXP_UNION, list, automata, automatonProvider)
            Operations.union(list)
        }
        Kind.REGEXP_CONCATENATION -> {
            val list = ArrayList<Automaton>()
            findLeaves(exp1!!, Kind.REGEXP_CONCATENATION, list, automata, automatonProvider)
            findLeaves(exp2!!, Kind.REGEXP_CONCATENATION, list, automata, automatonProvider)
            Operations.concatenate(list)
        }
        Kind.REGEXP_INTERSECTION -> Operations.intersection(
            exp1!!.toAutomaton(automata, automatonProvider),
            exp2!!.toAutomaton(automata, automatonProvider),
        )
        Kind.REGEXP_OPTIONAL -> Operations.optional(exp1!!.toAutomaton(automata, automatonProvider))
        Kind.REGEXP_REPEAT -> Operations.repeat(exp1!!.toAutomaton(automata, automatonProvider))
        Kind.REGEXP_REPEAT_MIN -> Operations.repeat(exp1!!.toAutomaton(automata, automatonProvider), min)
        Kind.REGEXP_REPEAT_MINMAX -> Operations.repeat(exp1!!.toAutomaton(automata, automatonProvider), min, max)
        Kind.REGEXP_COMPLEMENT -> Operations.complement(
            exp1!!.toAutomaton(automata, automatonProvider),
            Int.MAX_VALUE,
        )
        Kind.REGEXP_CHAR -> if (check(CASE_INSENSITIVE)) {
            Automata.makeCaseInsensitiveChar(c)
        } else {
            Automata.makeChar(c)
        }
        Kind.REGEXP_CHAR_RANGE -> Automata.makeCharRange(from!![0], to!![0])
        Kind.REGEXP_CHAR_CLASS -> Automata.makeCharClass(from!!, to!!)
        Kind.REGEXP_ANYCHAR -> Automata.makeAnyChar()
        Kind.REGEXP_EMPTY -> Automata.makeEmpty()
        Kind.REGEXP_STRING -> if (check(CASE_INSENSITIVE)) {
            Automata.makeCaseInsensitiveString(s!!)
        } else {
            Automata.makeString(s!!)
        }
        Kind.REGEXP_ANYSTRING -> Automata.makeAnyString()
        Kind.REGEXP_AUTOMATON -> {
            val name = s!!
            val resolved = automata?.get(name) ?: automatonProvider?.getAutomaton(name)
                ?: throw IllegalArgumentException("'$name' not found")
            resolved
        }
        Kind.REGEXP_INTERVAL -> Automata.makeDecimalInterval(min, max, digits)
    }

    private fun findLeaves(
        exp: RegExp,
        targetKind: Kind,
        list: MutableList<Automaton>,
        automata: Map<String, Automaton>?,
        automatonProvider: AutomatonProvider?,
    ) {
        if (exp.kind == targetKind) {
            findLeaves(exp.exp1!!, targetKind, list, automata, automatonProvider)
            findLeaves(exp.exp2!!, targetKind, list, automata, automatonProvider)
        } else {
            list.add(exp.toAutomaton(automata, automatonProvider))
        }
    }

    private fun toCaseInsensitiveChar(codepoint: Int): IntArray {
        var buf = IntArray(4)
        var size = 0
        CaseExpansion.expand(codepoint) { variant ->
            if (size == buf.size) buf = growIntArray(buf, size + 1)
            buf[size++] = variant
        }
        val arr = buf.copyOf(size)
        arr.sort()
        return arr
    }

    private fun expandCaseInsensitiveRange(
        start: Int,
        end: Int,
        rangeStarts: IntListBuilder,
        rangeEnds: IntListBuilder,
    ) {
        require(start <= end) { "invalid range: from ($start) cannot be > to ($end)" }
        val scratch = Automaton()
        val state = scratch.createState()
        for (i in start..end) {
            CaseExpansion.expand(i) { ch ->
                scratch.addTransition(state, state, ch)
            }
        }
        scratch.finishState()
        val transition = Transition()
        val numTransitions = scratch.initTransition(state, transition)
        for (i in 0 until numTransitions) {
            scratch.getNextTransition(transition)
            rangeStarts.add(transition.min)
            rangeEnds.add(transition.max)
        }
    }

    /** Returns the original pattern string supplied to the constructor, if any. */
    public fun getOriginalString(): String? = originalString

    override fun toString(): String {
        val b = StringBuilder()
        toStringBuilder(b)
        return b.toString()
    }

    private fun escapeCharIfNeeded(b: StringBuilder, codePoint: Int): StringBuilder {
        b.append('\\')
        appendCodePoint(b, codePoint)
        return b
    }

    private fun toStringBuilder(b: StringBuilder) {
        when (kind) {
            Kind.REGEXP_UNION -> {
                b.append('(')
                exp1!!.toStringBuilder(b)
                b.append('|')
                exp2!!.toStringBuilder(b)
                b.append(')')
            }
            Kind.REGEXP_CONCATENATION -> {
                exp1!!.toStringBuilder(b)
                exp2!!.toStringBuilder(b)
            }
            Kind.REGEXP_INTERSECTION -> {
                b.append('(')
                exp1!!.toStringBuilder(b)
                b.append('&')
                exp2!!.toStringBuilder(b)
                b.append(')')
            }
            Kind.REGEXP_OPTIONAL -> {
                b.append('(')
                exp1!!.toStringBuilder(b)
                b.append(")?")
            }
            Kind.REGEXP_REPEAT -> {
                b.append('(')
                exp1!!.toStringBuilder(b)
                b.append(")*")
            }
            Kind.REGEXP_REPEAT_MIN -> {
                b.append('(')
                exp1!!.toStringBuilder(b)
                b.append("){").append(min).append(",}")
            }
            Kind.REGEXP_REPEAT_MINMAX -> {
                b.append('(')
                exp1!!.toStringBuilder(b)
                b.append("){").append(min).append(',').append(max).append('}')
            }
            Kind.REGEXP_COMPLEMENT -> {
                b.append("~(")
                exp1!!.toStringBuilder(b)
                b.append(')')
            }
            Kind.REGEXP_CHAR -> escapeCharIfNeeded(b, c)
            Kind.REGEXP_CHAR_RANGE -> {
                b.append('[')
                escapeCharIfNeeded(b, from!![0])
                b.append('-')
                escapeCharIfNeeded(b, to!![0])
                b.append(']')
            }
            Kind.REGEXP_CHAR_CLASS -> {
                b.append('[')
                val f = from!!
                val t = to!!
                for (i in f.indices) {
                    if (f[i] == t[i]) {
                        b.append('\\')
                        appendCodePoint(b, f[i])
                    } else {
                        b.append('\\')
                        appendCodePoint(b, f[i])
                        b.append("-\\")
                        appendCodePoint(b, t[i])
                    }
                }
                b.append(']')
            }
            Kind.REGEXP_ANYCHAR -> b.append('.')
            Kind.REGEXP_EMPTY -> b.append('#')
            Kind.REGEXP_STRING -> b.append('"').append(s).append('"')
            Kind.REGEXP_ANYSTRING -> b.append('@')
            Kind.REGEXP_AUTOMATON -> b.append('<').append(s).append('>')
            Kind.REGEXP_INTERVAL -> {
                val s1 = min.toString()
                val s2 = max.toString()
                b.append('<')
                if (digits > 0) repeat(maxOf(0, digits - s1.length)) { b.append('0') }
                b.append(s1).append('-')
                if (digits > 0) repeat(maxOf(0, digits - s2.length)) { b.append('0') }
                b.append(s2).append('>')
            }
        }
    }

    /** Returns an indented AST string dump describing this parsed expression tree. */
    public fun toStringTree(): String {
        val b = StringBuilder()
        toStringTree(b, "")
        return b.toString()
    }

    private fun toStringTree(b: StringBuilder, indent: String) {
        when (kind) {
            Kind.REGEXP_UNION, Kind.REGEXP_CONCATENATION, Kind.REGEXP_INTERSECTION -> {
                b.append(indent).append(kind).append('\n')
                exp1!!.toStringTree(b, "$indent  ")
                exp2!!.toStringTree(b, "$indent  ")
            }
            Kind.REGEXP_OPTIONAL, Kind.REGEXP_REPEAT, Kind.REGEXP_COMPLEMENT -> {
                b.append(indent).append(kind).append('\n')
                exp1!!.toStringTree(b, "$indent  ")
            }
            Kind.REGEXP_REPEAT_MIN -> {
                b.append(indent).append(kind).append(" min=").append(min).append('\n')
                exp1!!.toStringTree(b, "$indent  ")
            }
            Kind.REGEXP_REPEAT_MINMAX -> {
                b.append(indent).append(kind).append(" min=").append(min).append(" max=").append(max).append('\n')
                exp1!!.toStringTree(b, "$indent  ")
            }
            Kind.REGEXP_CHAR -> {
                b.append(indent).append(kind).append(" char=")
                appendCodePoint(b, c)
                b.append('\n')
            }
            Kind.REGEXP_CHAR_RANGE -> {
                b.append(indent).append(kind).append(" from=")
                appendCodePoint(b, from!![0])
                b.append(" to=")
                appendCodePoint(b, to!![0])
                b.append('\n')
            }
            Kind.REGEXP_CHAR_CLASS -> {
                b.append(indent).append(kind).append(" starts=")
                appendHexArray(b, from!!)
                b.append(" ends=")
                appendHexArray(b, to!!)
                b.append('\n')
            }
            Kind.REGEXP_ANYCHAR, Kind.REGEXP_EMPTY, Kind.REGEXP_ANYSTRING, Kind.REGEXP_AUTOMATON -> {
                b.append(indent).append(kind).append('\n')
            }
            Kind.REGEXP_STRING -> {
                b.append(indent).append(kind).append(" string=").append(s).append('\n')
            }
            Kind.REGEXP_INTERVAL -> {
                val s1 = min.toString()
                val s2 = max.toString()
                b.append(indent).append(kind).append('<')
                if (digits > 0) repeat(maxOf(0, digits - s1.length)) { b.append('0') }
                b.append(s1).append('-')
                if (digits > 0) repeat(maxOf(0, digits - s2.length)) { b.append('0') }
                b.append(s2).append(">\n")
            }
        }
    }

    private fun appendHexArray(sb: StringBuilder, range: IntArray) {
        sb.append('[')
        for (i in range.indices) {
            if (i > 0) sb.append(' ')
            sb.append("U+")
            val hex = range[i].toUInt().toString(16).uppercase()
            for (pad in hex.length until 4) {
                sb.append('0')
            }
            sb.append(hex)
        }
        sb.append(']')
    }

    /** Returns the set of named `<identifier>` automaton references occurring in this pattern. */
    public fun getIdentifiers(): Set<String> {
        val set = HashSet<String>()
        collectIdentifiers(set)
        return set
    }

    private fun collectIdentifiers(set: MutableSet<String>) {
        when (kind) {
            Kind.REGEXP_UNION, Kind.REGEXP_CONCATENATION, Kind.REGEXP_INTERSECTION -> {
                exp1!!.collectIdentifiers(set)
                exp2!!.collectIdentifiers(set)
            }
            Kind.REGEXP_OPTIONAL, Kind.REGEXP_REPEAT, Kind.REGEXP_REPEAT_MIN,
            Kind.REGEXP_REPEAT_MINMAX, Kind.REGEXP_COMPLEMENT,
            -> exp1!!.collectIdentifiers(set)
            Kind.REGEXP_AUTOMATON -> set.add(s!!)
            else -> Unit
        }
    }

    private class IntListBuilder {
        var data = IntArray(8)
        var size = 0

        fun add(v: Int) {
            if (size == data.size) data = growIntArray(data, size + 1)
            data[size++] = v
        }

        fun toArray(): IntArray = data.copyOf(size)
    }

    private fun peek(chars: String): Boolean {
        val orig = originalString ?: return false
        if (pos >= orig.length) return false
        val cp = codePointAt(orig, pos)
        var i = 0
        while (i < chars.length) {
            val ccp = codePointAt(chars, i)
            if (ccp == cp) return true
            i += charCount(ccp)
        }
        return false
    }

    private fun match(ch: Char): Boolean = match(ch.code)

    private fun match(cpTarget: Int): Boolean {
        val orig = originalString ?: return false
        if (pos >= orig.length) return false
        val cp = codePointAt(orig, pos)
        if (cp == cpTarget) {
            pos += charCount(cp)
            return true
        }
        return false
    }

    private fun more(): Boolean {
        val orig = originalString ?: return false
        return pos < orig.length
    }

    private fun next(): Int {
        val orig = originalString ?: throw IllegalArgumentException("unexpected end-of-string")
        if (pos >= orig.length) throw IllegalArgumentException("unexpected end-of-string")
        val ch = codePointAt(orig, pos)
        pos += charCount(ch)
        return ch
    }

    private fun check(flag: Int): Boolean = (flags and flag) != 0

    private fun parseUnionExp(): RegExp {
        var result = parseInterExp()
        while (match('|')) {
            result = makeUnion(flags, result, parseInterExp())
        }
        return result
    }

    private fun parseInterExp(): RegExp {
        var result = parseConcatExp()
        while (check(INTERSECTION) && match('&')) {
            result = makeIntersection(flags, result, parseConcatExp())
        }
        return result
    }

    private fun parseConcatExp(): RegExp {
        var result = parseRepeatExp()
        while (more() && !peek(")|") && (!check(INTERSECTION) || !peek("&"))) {
            result = makeConcatenation(flags, result, parseRepeatExp())
        }
        return result
    }

    private fun parseRepeatExp(): RegExp {
        var e = parseComplExp()
        val orig = originalString!!
        while (peek("?*+{")) {
            when {
                match('?') -> e = makeOptional(flags, e)
                match('*') -> e = makeRepeat(flags, e)
                match('+') -> e = makeRepeat(flags, e, 1)
                match('{') -> {
                    var start = pos
                    while (peek("0123456789")) next()
                    if (start == pos) throw IllegalArgumentException("integer expected at position $pos")
                    val n = orig.substring(start, pos).toInt()
                    var m = -1
                    if (match(',')) {
                        start = pos
                        while (peek("0123456789")) next()
                        if (start != pos) m = orig.substring(start, pos).toInt()
                    } else {
                        m = n
                    }
                    if (!match('}')) throw IllegalArgumentException("expected '}' at position $pos")
                    if (m != -1 && n > m) {
                        throw IllegalArgumentException("invalid repetition range(out of order): $n..$m")
                    }
                    e = if (m == -1) makeRepeat(flags, e, n) else makeRepeat(flags, e, n, m)
                }
            }
        }
        return e
    }

    private fun parseComplExp(): RegExp = parseCharClassExp()

    private fun parseCharClassExp(): RegExp {
        if (match('[')) {
            var negate = false
            if (match('^')) negate = true
            var e = parseCharClasses()
            if (negate) e = makeIntersection(flags, makeAnyChar(flags), makeComplement(flags, e))
            if (!match(']')) throw IllegalArgumentException("expected ']' at position $pos")
            return e
        }
        return parseSimpleExp()
    }

    private fun parseCharClasses(): RegExp {
        val starts = IntListBuilder()
        val ends = IntListBuilder()

        do {
            if (match('\\')) {
                if (peek("\\ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz")) {
                    expandPreDefined(starts, ends)
                } else {
                    val ch = next()
                    starts.add(ch)
                    ends.add(ch)
                }
            } else {
                val ch = parseCharExp()
                if (match('-')) {
                    if (check(CASE_INSENSITIVE_RANGE)) {
                        expandCaseInsensitiveRange(ch, parseCharExp(), starts, ends)
                    } else {
                        starts.add(ch)
                        ends.add(parseCharExp())
                    }
                } else if (check(CASE_INSENSITIVE)) {
                    for (form in toCaseInsensitiveChar(ch)) {
                        starts.add(form)
                        ends.add(form)
                    }
                } else {
                    starts.add(ch)
                    ends.add(ch)
                }
            }
        } while (more() && !peek("]"))

        return if (starts.size == 1) {
            if (starts.data[0] == ends.data[0]) {
                makeChar(flags, starts.data[0])
            } else {
                makeCharRange(flags, starts.data[0], ends.data[0])
            }
        } else {
            makeCharClass(flags, starts.toArray(), ends.toArray())
        }
    }

    private fun expandPreDefined(starts: IntListBuilder, ends: IntListBuilder) {
        when {
            peek("\\") -> {
                starts.add('\\'.code)
                ends.add('\\'.code)
                next()
            }
            peek("d") -> {
                starts.add('0'.code)
                ends.add('9'.code)
                next()
            }
            peek("D") -> {
                starts.add(MIN_CODE_POINT)
                ends.add('0'.code - 1)
                starts.add('9'.code + 1)
                ends.add(MAX_CODE_POINT)
                next()
            }
            peek("s") -> {
                starts.add('\t'.code)
                ends.add('\n'.code)
                starts.add('\r'.code)
                ends.add('\r'.code)
                starts.add(' '.code)
                ends.add(' '.code)
                next()
            }
            peek("S") -> {
                starts.add(MIN_CODE_POINT)
                ends.add('\t'.code - 1)
                starts.add('\n'.code + 1)
                ends.add('\r'.code - 1)
                starts.add('\r'.code + 1)
                ends.add(' '.code - 1)
                starts.add(' '.code + 1)
                ends.add(MAX_CODE_POINT)
                next()
            }
            peek("w") -> {
                starts.add('0'.code)
                ends.add('9'.code)
                starts.add('A'.code)
                ends.add('Z'.code)
                starts.add('_'.code)
                ends.add('_'.code)
                starts.add('a'.code)
                ends.add('z'.code)
                next()
            }
            peek("W") -> {
                starts.add(MIN_CODE_POINT)
                ends.add('0'.code - 1)
                starts.add('9'.code + 1)
                ends.add('A'.code - 1)
                starts.add('Z'.code + 1)
                ends.add('_'.code - 1)
                starts.add('_'.code + 1)
                ends.add('a'.code - 1)
                starts.add('z'.code + 1)
                ends.add(MAX_CODE_POINT)
                next()
            }
            peek("abcefghijklmnopqrtuvxyzABCEFGHIJKLMNOPQRTUVXYZ") -> {
                throw IllegalArgumentException("invalid character class \\${next()}")
            }
        }
    }

    private fun matchPredefinedCharacterClass(): RegExp? {
        if (match('\\') && peek("\\ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz")) {
            val starts = IntListBuilder()
            val ends = IntListBuilder()
            expandPreDefined(starts, ends)
            return makeCharClass(flags, starts.toArray(), ends.toArray())
        }
        return null
    }

    private fun parseSimpleExp(): RegExp {
        val orig = originalString!!
        return when {
            match('.') -> makeAnyChar(flags)
            check(EMPTY) && match('#') -> makeEmpty(flags)
            check(ANYSTRING) && match('@') -> makeAnyString(flags)
            match('"') -> {
                val start = pos
                while (more() && !peek("\"")) next()
                if (!match('"')) throw IllegalArgumentException("expected '\"' at position $pos")
                makeString(flags, orig.substring(start, pos - 1))
            }
            match('(') -> {
                if (match(')')) {
                    makeString(flags, "")
                } else {
                    val e = parseUnionExp()
                    if (!match(')')) throw IllegalArgumentException("expected ')' at position $pos")
                    e
                }
            }
            (check(AUTOMATON) || check(INTERVAL)) && match('<') -> {
                val start = pos
                while (more() && !peek(">")) next()
                if (!match('>')) throw IllegalArgumentException("expected '>' at position $pos")
                val str = orig.substring(start, pos - 1)
                val dashIdx = str.indexOf('-')
                if (dashIdx == -1) {
                    if (!check(AUTOMATON)) {
                        throw IllegalArgumentException("interval syntax error at position ${pos - 1}")
                    }
                    makeAutomaton(flags, str)
                } else {
                    if (!check(INTERVAL)) {
                        throw IllegalArgumentException("illegal identifier at position ${pos - 1}")
                    }
                    if (dashIdx == 0 || dashIdx == str.length - 1 || dashIdx != str.lastIndexOf('-')) {
                        throw IllegalArgumentException("interval syntax error at position ${pos - 1}")
                    }
                    try {
                        val smin = str.substring(0, dashIdx)
                        val smax = str.substring(dashIdx + 1)
                        var imin = smin.toInt()
                        var imax = smax.toInt()
                        val d = if (smin.length == smax.length) smin.length else 0
                        if (imin > imax) {
                            val t = imin
                            imin = imax
                            imax = t
                        }
                        makeInterval(flags, imin, imax, d)
                    } catch (e: NumberFormatException) {
                        throw IllegalArgumentException("interval syntax error at position ${pos - 1}", e)
                    }
                }
            }
            else -> matchPredefinedCharacterClass() ?: makeChar(flags, parseCharExp())
        }
    }

    private fun parseCharExp(): Int {
        match('\\')
        return next()
    }

    public companion object {
        /** Syntax flag enabling intersection (`&`). */
        public const val INTERSECTION: Int = 0x0001

        /** Syntax flag enabling empty language (`#`). */
        public const val EMPTY: Int = 0x0004

        /** Syntax flag enabling any-string (`@`). */
        public const val ANYSTRING: Int = 0x0008

        /** Syntax flag enabling named automata (`<identifier>`). */
        public const val AUTOMATON: Int = 0x0010

        /** Syntax flag enabling numerical intervals (`<n-m>`). */
        public const val INTERVAL: Int = 0x0020

        /** Syntax flag enabling all optional regexp syntax constructs. */
        public const val ALL: Int = 0xFF

        /** Syntax flag disabling all optional regexp syntax constructs. */
        public const val NONE: Int = 0x0000

        private const val REMOVED_ASCII_CASE_INSENSITIVE: Int = 0x0100

        /** Matching flag enabling Unicode simple/special case-insensitive matching. */
        public const val CASE_INSENSITIVE: Int = 0x0200

        /** Matching flag enabling case-insensitive expansion of `[a-z]` character class ranges. */
        public const val CASE_INSENSITIVE_RANGE: Int = 0x0400

        private fun newContainerNode(flags: Int, kind: Kind, exp1: RegExp?, exp2: RegExp?): RegExp =
            RegExp(flags, kind, exp1, exp2, null, 0, 0, 0, 0, null, null)

        private fun newRepeatingNode(flags: Int, kind: Kind, exp: RegExp, min: Int, max: Int): RegExp =
            RegExp(flags, kind, exp, null, null, 0, min, max, 0, null, null)

        private fun newLeafNode(
            flags: Int,
            kind: Kind,
            s: String?,
            c: Int,
            min: Int,
            max: Int,
            digits: Int,
            from: IntArray?,
            to: IntArray?,
        ): RegExp = RegExp(flags, kind, null, null, s, c, min, max, digits, from, to)

        private fun makeUnion(flags: Int, exp1: RegExp, exp2: RegExp): RegExp =
            newContainerNode(flags, Kind.REGEXP_UNION, exp1, exp2)

        private fun makeConcatenation(flags: Int, exp1: RegExp, exp2: RegExp): RegExp {
            if ((exp1.kind == Kind.REGEXP_CHAR || exp1.kind == Kind.REGEXP_STRING) &&
                (exp2.kind == Kind.REGEXP_CHAR || exp2.kind == Kind.REGEXP_STRING)
            ) {
                return makeStringPair(flags, exp1, exp2)
            }
            val rexp1: RegExp
            val rexp2: RegExp
            if (exp1.kind == Kind.REGEXP_CONCATENATION &&
                (exp1.exp2!!.kind == Kind.REGEXP_CHAR || exp1.exp2.kind == Kind.REGEXP_STRING) &&
                (exp2.kind == Kind.REGEXP_CHAR || exp2.kind == Kind.REGEXP_STRING)
            ) {
                rexp1 = exp1.exp1!!
                rexp2 = makeStringPair(flags, exp1.exp2, exp2)
            } else if ((exp1.kind == Kind.REGEXP_CHAR || exp1.kind == Kind.REGEXP_STRING) &&
                exp2.kind == Kind.REGEXP_CONCATENATION &&
                (exp2.exp1!!.kind == Kind.REGEXP_CHAR || exp2.exp1.kind == Kind.REGEXP_STRING)
            ) {
                rexp1 = makeStringPair(flags, exp1, exp2.exp1)
                rexp2 = exp2.exp2!!
            } else {
                rexp1 = exp1
                rexp2 = exp2
            }
            return newContainerNode(flags, Kind.REGEXP_CONCATENATION, rexp1, rexp2)
        }

        private fun makeStringPair(flags: Int, exp1: RegExp, exp2: RegExp): RegExp {
            val b = StringBuilder()
            if (exp1.kind == Kind.REGEXP_STRING) b.append(exp1.s) else appendCodePoint(b, exp1.c)
            if (exp2.kind == Kind.REGEXP_STRING) b.append(exp2.s) else appendCodePoint(b, exp2.c)
            return makeString(flags, b.toString())
        }

        private fun makeIntersection(flags: Int, exp1: RegExp, exp2: RegExp): RegExp =
            newContainerNode(flags, Kind.REGEXP_INTERSECTION, exp1, exp2)

        private fun makeOptional(flags: Int, exp: RegExp): RegExp =
            newContainerNode(flags, Kind.REGEXP_OPTIONAL, exp, null)

        private fun makeRepeat(flags: Int, exp: RegExp): RegExp =
            newContainerNode(flags, Kind.REGEXP_REPEAT, exp, null)

        private fun makeRepeat(flags: Int, exp: RegExp, min: Int): RegExp =
            newRepeatingNode(flags, Kind.REGEXP_REPEAT_MIN, exp, min, 0)

        private fun makeRepeat(flags: Int, exp: RegExp, min: Int, max: Int): RegExp =
            newRepeatingNode(flags, Kind.REGEXP_REPEAT_MINMAX, exp, min, max)

        private fun makeComplement(flags: Int, exp: RegExp): RegExp =
            newContainerNode(flags, Kind.REGEXP_COMPLEMENT, exp, null)

        private fun makeChar(flags: Int, c: Int): RegExp =
            newLeafNode(flags, Kind.REGEXP_CHAR, null, c, 0, 0, 0, null, null)

        private fun makeCharRange(flags: Int, from: Int, to: Int): RegExp {
            require(from <= to) { "invalid range: from ($from) cannot be > to ($to)" }
            return newLeafNode(
                flags,
                Kind.REGEXP_CHAR_RANGE,
                null,
                0,
                0,
                0,
                0,
                intArrayOf(from),
                intArrayOf(to),
            )
        }

        private fun makeCharClass(flags: Int, from: IntArray, to: IntArray): RegExp {
            check(from.size == to.size) {
                "invalid class: from.size (${from.size}) != to.size (${to.size})"
            }
            for (i in from.indices) {
                require(from[i] <= to[i]) { "invalid range: from (${from[i]}) cannot be > to (${to[i]})" }
            }
            return newLeafNode(flags, Kind.REGEXP_CHAR_CLASS, null, 0, 0, 0, 0, from, to)
        }

        private fun makeAnyChar(flags: Int): RegExp =
            newContainerNode(flags, Kind.REGEXP_ANYCHAR, null, null)

        private fun makeEmpty(flags: Int): RegExp =
            newContainerNode(flags, Kind.REGEXP_EMPTY, null, null)

        private fun makeString(flags: Int, s: String): RegExp =
            newLeafNode(flags, Kind.REGEXP_STRING, s, 0, 0, 0, 0, null, null)

        private fun makeAnyString(flags: Int): RegExp =
            newContainerNode(flags, Kind.REGEXP_ANYSTRING, null, null)

        private fun makeAutomaton(flags: Int, s: String): RegExp =
            newLeafNode(flags, Kind.REGEXP_AUTOMATON, s, 0, 0, 0, 0, null, null)

        private fun makeInterval(flags: Int, min: Int, max: Int, digits: Int): RegExp =
            newLeafNode(flags, Kind.REGEXP_INTERVAL, null, 0, min, max, digits, null, null)
    }
}
