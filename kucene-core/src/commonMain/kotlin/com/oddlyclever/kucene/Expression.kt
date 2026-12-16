package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/** A function an [Expression] may call: [arity] double arguments to one double, like a Lucene expression function. */
public class ExpressionFunction(public val arity: Int, public val function: (DoubleArray) -> Double)

/**
 * A compiled formula, like Lucene's `Expression` from `JavascriptCompiler`: evaluates to a double per document
 * from the [variables] it references, bound to values by [Bindings].
 *
 * Expressions are interpreted rather than compiled to bytecode, with the same results: each operator works in
 * the same value type Lucene's generated code does (doubles for arithmetic and comparison, 64-bit integers for
 * bitwise and shift operators, 32-bit integers for logical tests), converting between them as the JVM does.
 * Transcendental functions use the platform's math library, so on non-JVM targets they may differ from Java's
 * `Math` in the last bit.
 */
public class Expression internal constructor(
    /** The text the expression was compiled from. */
    public val sourceText: String,
    /** The names of the variables it references, in order of first use; [evaluate] takes values in this order. */
    public val variables: List<String>,
    private val root: ExprNode,
) {
    /** Evaluates the expression with [values] for its [variables], in the same order. */
    public fun evaluate(values: DoubleArray): Double {
        require(values.size == variables.size) { "expected ${variables.size} values, got ${values.size}" }
        return root.eval(values, ExprType.DoubleType) as Double
    }

    /** A [DoubleValuesSource] computing this expression per document, with variables resolved by [bindings]. */
    public fun getDoubleValuesSource(bindings: Bindings): DoubleValuesSource =
        DoubleValuesSource.ExpressionValues(this, variables.map { bindings.getDoubleValuesSource(it) })

    /** A sort by this expression's value, ascending unless [reverse], like Lucene's `Expression.getSortField`. */
    public fun getSortField(bindings: Bindings, reverse: Boolean): SortField = SortField.Values(getDoubleValuesSource(bindings), reverse)

    /** A [Rescorer] re-ranking first-pass hits descending by this expression, like Lucene's `Expression.getRescorer`. */
    public fun getRescorer(bindings: Bindings): Rescorer = ExpressionRescorer(this, bindings)

    override fun toString(): String = sourceText
}

/** Resolves an [Expression]'s variable names to values, like Lucene's expression `Bindings`. */
public abstract class Bindings {
    /** The values for variable [name]; throws [IllegalArgumentException] for an unknown name. */
    public abstract fun getDoubleValuesSource(name: String): DoubleValuesSource
}

/**
 * Bindings from names to value sources or other expressions, like Lucene's `SimpleBindings`. Bind `_score` to
 * [DoubleValuesSource.Scores] to use the document's score.
 */
public class SimpleBindings : Bindings() {
    private val map = HashMap<String, (Bindings) -> DoubleValuesSource>()

    /** Binds [name] to [source]. */
    public fun add(name: String, source: DoubleValuesSource) {
        map[name] = { source }
    }

    /** Binds [name] to another [expression], whose own variables resolve through the bindings in use. */
    public fun add(name: String, expression: Expression) {
        map[name] = { b -> expression.getDoubleValuesSource(b) }
    }

    override fun getDoubleValuesSource(name: String): DoubleValuesSource {
        val f = map[name] ?: throw IllegalArgumentException("Invalid reference '$name'")
        return f(this)
    }

    /** Checks that every binding resolves and no expression refers back to itself; throws [IllegalArgumentException]. */
    public fun validate() {
        for ((name, f) in map) f(CycleDetection(setOf(name)))
    }

    private inner class CycleDetection(private val seen: Set<String>) : Bindings() {
        override fun getDoubleValuesSource(name: String): DoubleValuesSource {
            require(name !in seen) { "Recursion error: Cycle detected $seen->$name" }
            val f = map[name] ?: throw IllegalArgumentException("Invalid reference '$name'")
            return f(CycleDetection(seen + name))
        }
    }
}

/**
 * Compiles expression text, like Lucene's `JavascriptCompiler`, with the same grammar and functions.
 *
 * Kucene intentionally omits Lucene's ANTLR4-generated `JavascriptParser$*Context` classes (using the
 * pure-Kotlin recursive-descent parser `ExprParser`/`ExprNode` with no ANTLR runtime dependency across
 * KMP targets) and `convertLegacyFunctions` (deprecated Java `Method`/`MethodHandle` reflection plumbing
 * absent on multiplatform targets; custom functions are supplied directly as [ExpressionFunction]).
 */
public object JavascriptCompiler {
    /** Lucene's default functions: `java.lang.Math` functions plus `acosh`, `asinh`, `atanh`, `logn`, `haversin` and `haversinMeters`. */
    public val DEFAULT_FUNCTIONS: Map<String, ExpressionFunction> = mapOf(
        "abs" to f1 { abs(it) },
        "acos" to f1 { acos(it) },
        "acosh" to f1 { a -> ln(sqrt(a * a - 1.0) + a) },
        "asin" to f1 { asin(it) },
        "asinh" to f1 { x -> val neg = x.toRawBits() < 0; val a = abs(x); (if (neg) -1.0 else 1.0) * ln(sqrt(a * a + 1.0) + a) },
        "atan" to f1 { atan(it) },
        "atan2" to f2 { y, x -> atan2(y, x) },
        "atanh" to f1 { x -> val neg = x.toRawBits() < 0; val a = abs(x); (if (neg) -0.5 else 0.5) * ln((1.0 + a) / (1.0 - a)) },
        "ceil" to f1 { ceil(it) },
        "cos" to f1 { cos(it) },
        "cosh" to f1 { cosh(it) },
        "exp" to f1 { exp(it) },
        "floor" to f1 { floor(it) },
        "haversin" to ExpressionFunction(4) { a -> ExpressionMath.haversinKilometers(a[0], a[1], a[2], a[3]) },
        "haversinMeters" to ExpressionFunction(4) { a -> SloppyMath.haversinMeters(a[0], a[1], a[2], a[3]) },
        "ln" to f1 { ln(it) },
        "log10" to f1 { log10(it) },
        "logn" to f2 { base, x -> ln(x) / ln(base) },
        "max" to f2 { a, b -> max(a, b) },
        "min" to f2 { a, b -> min(a, b) },
        "pow" to f2 { a, b -> a.pow(b) },
        "sin" to f1 { sin(it) },
        "sinh" to f1 { sinh(it) },
        "sqrt" to f1 { sqrt(it) },
        "tan" to f1 { tan(it) },
        "tanh" to f1 { tanh(it) },
    )

    private fun f1(f: (Double) -> Double) = ExpressionFunction(1) { f(it[0]) }

    private fun f2(f: (Double, Double) -> Double) = ExpressionFunction(2) { f(it[0], it[1]) }

    /**
     * Compiles [sourceText] with [functions]. Throws [IllegalArgumentException] on a syntax error, an unknown
     * function or a call with the wrong number of arguments.
     */
    public fun compile(sourceText: String, functions: Map<String, ExpressionFunction> = DEFAULT_FUNCTIONS): Expression {
        val parser = ExprParser(sourceText, functions)
        val root = parser.parse()
        return Expression(sourceText, parser.variables.keys.toList(), root)
    }
}

/** The value type an expression node is evaluated in, as Lucene's code generator tracks it. */
internal enum class ExprType { IntType, LongType, DoubleType }

/** A parsed expression node; [eval] returns an `Int`, `Long` or `Double` matching the requested type. */
internal sealed class ExprNode {
    abstract fun eval(vars: DoubleArray, type: ExprType): Any

    protected fun fromDouble(d: Double, type: ExprType): Any = when (type) {
        ExprType.DoubleType -> d
        ExprType.LongType -> d.toLong()
        ExprType.IntType -> d.toInt()
    }

    protected fun fromLong(l: Long, type: ExprType): Any = when (type) {
        ExprType.DoubleType -> l.toDouble()
        ExprType.LongType -> l
        ExprType.IntType -> l.toInt()
    }

    protected fun fromBoolean(b: Boolean, type: ExprType): Any = when (type) {
        ExprType.DoubleType -> if (b) 1.0 else 0.0
        ExprType.LongType -> if (b) 1L else 0L
        ExprType.IntType -> if (b) 1 else 0
    }

    protected fun ExprNode.d(vars: DoubleArray) = eval(vars, ExprType.DoubleType) as Double

    protected fun ExprNode.l(vars: DoubleArray) = eval(vars, ExprType.LongType) as Long

    protected fun ExprNode.truth(vars: DoubleArray) = (eval(vars, ExprType.IntType) as Int) != 0

    class DecimalLiteral(val value: Double) : ExprNode() {
        override fun eval(vars: DoubleArray, type: ExprType) = fromDouble(value, type)
    }

    class IntegerLiteral(val value: Long) : ExprNode() {
        override fun eval(vars: DoubleArray, type: ExprType) = fromLong(value, type)
    }

    class Variable(val index: Int) : ExprNode() {
        override fun eval(vars: DoubleArray, type: ExprType) = fromDouble(vars[index], type)
    }

    class Call(val function: ExpressionFunction, val args: List<ExprNode>) : ExprNode() {
        override fun eval(vars: DoubleArray, type: ExprType) =
            fromDouble(function.function(DoubleArray(args.size) { args[it].d(vars) }), type)
    }

    class Group(val inner: ExprNode) : ExprNode() {
        override fun eval(vars: DoubleArray, type: ExprType) = inner.eval(vars, type)
    }

    class Unary(val op: String, val operand: ExprNode) : ExprNode() {
        override fun eval(vars: DoubleArray, type: ExprType): Any = when (op) {
            "!" -> fromBoolean(!operand.truth(vars), type)
            "~" -> fromLong(operand.l(vars) xor -1L, type)
            "+" -> operand.eval(vars, type)
            else -> fromDouble(-operand.d(vars), type)
        }
    }

    class Binary(val op: String, val left: ExprNode, val right: ExprNode) : ExprNode() {
        override fun eval(vars: DoubleArray, type: ExprType): Any = when (op) {
            "*" -> fromDouble(left.d(vars) * right.d(vars), type)
            "/" -> fromDouble(left.d(vars) / right.d(vars), type)
            "%" -> fromDouble(left.d(vars) % right.d(vars), type)
            "+" -> fromDouble(left.d(vars) + right.d(vars), type)
            "-" -> fromDouble(left.d(vars) - right.d(vars), type)
            "<<", ">>", ">>>" -> {
                val a = left.l(vars)
                val n = (right.eval(vars, ExprType.IntType) as Int) and 63
                fromLong(if (op == "<<") a shl n else if (op == ">>") a shr n else a ushr n, type)
            }
            "<" -> fromBoolean(left.d(vars) < right.d(vars), type)
            "<=" -> fromBoolean(left.d(vars) <= right.d(vars), type)
            ">" -> fromBoolean(left.d(vars) > right.d(vars), type)
            ">=" -> fromBoolean(left.d(vars) >= right.d(vars), type)
            "==" -> fromBoolean(left.d(vars) == right.d(vars), type)
            "!=" -> fromBoolean(left.d(vars) != right.d(vars), type)
            "&" -> fromLong(left.l(vars) and right.l(vars), type)
            "^" -> fromLong(left.l(vars) xor right.l(vars), type)
            "|" -> fromLong(left.l(vars) or right.l(vars), type)
            "&&" -> fromBoolean(left.truth(vars) && right.truth(vars), type)
            else -> fromBoolean(left.truth(vars) || right.truth(vars), type)
        }
    }

    class Conditional(val test: ExprNode, val ifTrue: ExprNode, val ifFalse: ExprNode) : ExprNode() {
        override fun eval(vars: DoubleArray, type: ExprType) =
            if (test.truth(vars)) ifTrue.eval(vars, type) else ifFalse.eval(vars, type)
    }
}

/** A recursive-descent parser for Lucene's `Javascript.g4` expression grammar. */
private class ExprParser(private val text: String, private val functions: Map<String, ExpressionFunction>) {
    private enum class Kind { Op, Variable, Octal, Hex, Decimal, End }

    private class Token(val kind: Kind, val text: String, val start: Int)

    val variables = LinkedHashMap<String, Int>()
    private val tokens = lex()
    private var pos = 0

    private fun fail(message: String, at: Int): Nothing =
        throw IllegalArgumentException("Invalid expression '$text': $message at position $at")

    fun parse(): ExprNode {
        if (tokens.size == 1) fail("empty expression", 0)
        val node = expression(0)
        if (peek().kind != Kind.End) fail("unexpected token '${peek().text}'", peek().start)
        return node
    }

    private fun peek() = tokens[pos]

    private fun next() = tokens[pos++]

    private fun expect(op: String) {
        val t = next()
        if (t.kind != Kind.Op || t.text != op) fail("expected '$op' but found '${t.text}'", t.start)
    }

    private fun binaryLevel(t: Token): Int = if (t.kind != Kind.Op) -1 else when (t.text) {
        "*", "/", "%" -> 11
        "+", "-" -> 10
        "<<", ">>", ">>>" -> 9
        "<", "<=", ">", ">=" -> 8
        "==", "!=" -> 7
        "&" -> 6
        "^" -> 5
        "|" -> 4
        "&&" -> 3
        "||" -> 2
        "?" -> 1
        else -> -1
    }

    /** Parses an expression whose binary operators all bind at least as tightly as [minLevel]. */
    private fun expression(minLevel: Int): ExprNode {
        var left = primary()
        while (true) {
            val t = peek()
            val level = binaryLevel(t)
            if (level < 0 || level < minLevel) return left
            next()
            left = if (t.text == "?") {
                val ifTrue = expression(0)
                expect(":")
                ExprNode.Conditional(left, ifTrue, expression(1))
            } else {
                ExprNode.Binary(t.text, left, expression(level + 1))
            }
        }
    }

    private fun primary(): ExprNode {
        val t = next()
        return when (t.kind) {
            Kind.Octal -> ExprNode.IntegerLiteral(t.text.substring(1).toLong(8))
            Kind.Hex -> ExprNode.IntegerLiteral(t.text.substring(2).toLong(16))
            Kind.Decimal -> ExprNode.DecimalLiteral(t.text.toDouble())
            Kind.Variable -> external(t)
            Kind.Op -> when (t.text) {
                "(" -> ExprNode.Group(expression(0)).also { expect(")") }
                "!", "~", "+", "-" -> ExprNode.Unary(t.text, expression(12))
                else -> fail("unexpected token '${t.text}'", t.start)
            }
            Kind.End -> fail("unexpected end of expression", t.start)
        }
    }

    private fun external(t: Token): ExprNode {
        val call = peek().kind == Kind.Op && peek().text == "("
        val args = ArrayList<ExprNode>()
        var end = t.start + t.text.length
        if (call) {
            next()
            if (!(peek().kind == Kind.Op && peek().text == ")")) {
                args += expression(0)
                while (peek().kind == Kind.Op && peek().text == ",") {
                    next()
                    args += expression(0)
                }
            }
            val close = next()
            if (close.kind != Kind.Op || close.text != ")") fail("expected ')' but found '${close.text}'", close.start)
            end = close.start + 1
        }
        val function = if (call) functions[t.text] else null
        if (function != null) {
            if (args.size != function.arity) {
                fail("Expected (${function.arity}) arguments for function call (${t.text}), but found (${args.size})", t.start)
            }
            return ExprNode.Call(function, args)
        }
        if (call && !(args.isEmpty() && '.' in t.text)) fail("Unrecognized function call (${t.text})", t.start)
        // The variable's name is its source text without whitespace, with string quotes normalized as Lucene does.
        val raw = if (call) text.substring(t.start, end).filterNot { it == ' ' || it == '\t' || it == '\n' || it == '\r' } else t.text
        val name = normalizeQuotes(raw)
        return ExprNode.Variable(variables.getOrPut(name) { variables.size })
    }

    private fun normalizeQuotes(s: String): String {
        val out = StringBuilder(s.length)
        var inDouble = false
        var i = 0
        while (i < s.length) {
            var c = s[i]
            if (c == '\\') {
                c = s[++i]
                if (c == '\\') out.append('\\')
            } else if (c == '\'') {
                if (inDouble) {
                    out.append('\\')
                } else {
                    var j = i + 1
                    while (s[j] != '\'') {
                        if (s[j] == '\\') j++
                        j++
                    }
                    out.append(s, i, j)
                    i = j
                }
            } else if (c == '"') {
                c = '\''
                inDouble = !inDouble
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    private fun lex(): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        val ops = listOf(">>>", "<<", ">>", "<=", ">=", "==", "!=", "&&", "||", "(", ")", ",", "!", "~", "*", "/", "%", "+", "-", "<", ">", "&", "^", "|", "?", ":")
        while (i < text.length) {
            val c = text[i]
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                i++
                continue
            }
            val start = i
            val numeric = numberAt(i)
            if (numeric != null) {
                out += Token(numeric.first, text.substring(i, numeric.second), start)
                i = numeric.second
                continue
            }
            if (isIdStart(c)) {
                val end = variableEnd(i)
                out += Token(Kind.Variable, text.substring(i, end), start)
                i = end
                continue
            }
            val op = ops.firstOrNull { text.startsWith(it, i) } ?: fail("unexpected character '$c'", i)
            out += Token(Kind.Op, op, start)
            i += op.length
        }
        out += Token(Kind.End, "<EOF>", text.length)
        return out
    }

    private fun isDigit(c: Char) = c in '0'..'9'

    private fun isIdStart(c: Char) = c == '_' || c == '$' || c in 'a'..'z' || c in 'A'..'Z'

    private fun isIdPart(c: Char) = isIdStart(c) || isDigit(c)

    private fun at(i: Int) = if (i < text.length) text[i] else '\u0000'

    /** The longest numeric token at [i] as ANTLR picks it (ties go to OCTAL, then HEX, then DECIMAL), or null. */
    private fun numberAt(i: Int): Pair<Kind, Int>? {
        var octal = -1
        if (at(i) == '0' && at(i + 1) in '0'..'7') {
            var j = i + 1
            while (at(j) in '0'..'7') j++
            octal = j
        }
        var hex = -1
        if (at(i) == '0' && (at(i + 1) == 'x' || at(i + 1) == 'X')) {
            var j = i + 2
            while (isDigit(at(j)) || at(j) in 'a'..'f' || at(j) in 'A'..'F') j++
            if (j > i + 2) hex = j
        }
        var decimal = -1
        var j = i
        var mantissa = false
        if (at(j) == '0') {
            j++
            mantissa = true
        } else if (at(j) in '1'..'9') {
            while (isDigit(at(j))) j++
            mantissa = true
        }
        if (mantissa) {
            if (at(j) == '.') {
                j++
                while (isDigit(at(j))) j++
            }
        } else if (at(j) == '.' && isDigit(at(j + 1))) {
            j++
            while (isDigit(at(j))) j++
            mantissa = true
        }
        if (mantissa) {
            if (at(j) == 'e' || at(j) == 'E') {
                var k = j + 1
                if (at(k) == '+' || at(k) == '-') k++
                if (isDigit(at(k))) {
                    while (isDigit(at(k))) k++
                    j = k
                }
            }
            decimal = j
        }
        val best = maxOf(octal, hex, decimal)
        if (best < 0) return null
        return when (best) {
            octal -> Kind.Octal to octal
            hex -> Kind.Hex to hex
            else -> Kind.Decimal to decimal
        }
    }

    /** End of a VARIABLE token: `ID ARRAY* ('.' ID ARRAY*)*`. */
    private fun variableEnd(start: Int): Int {
        var i = idEnd(start)
        i = arraysEnd(i)
        while (at(i) == '.' && isIdStart(at(i + 1))) i = arraysEnd(idEnd(i + 1))
        return i
    }

    private fun idEnd(start: Int): Int {
        var i = start + 1
        while (isIdPart(at(i))) i++
        return i
    }

    private fun arraysEnd(start: Int): Int {
        var i = start
        while (at(i) == '[') {
            val end = arrayEnd(i) ?: return i
            i = end
        }
        return i
    }

    /** End of `'[' (STRING | INTEGER) ']'` at [i], or null when it is not one. */
    private fun arrayEnd(i: Int): Int? {
        var j = i + 1
        val q = at(j)
        if (q == '\'' || q == '"') {
            j++
            while (j < text.length && text[j] != q) {
                if (text[j] == '\\' && (at(j + 1) == q || at(j + 1) == '\\')) j++
                j++
            }
            if (j >= text.length) return null
            j++
        } else if (q == '0') {
            j++
        } else if (q in '1'..'9') {
            while (isDigit(at(j))) j++
        } else {
            return null
        }
        return if (at(j) == ']') j + 1 else null
    }
}

/**
 * Math helper functions exposed to Lucene Javascript expressions, matching Apache Lucene's
 * `org.apache.lucene.expressions.js.ExpressionMath`.
 */
public object ExpressionMath {
    private const val TO_KILOMETERS: Double = 1.0 / 1000.0

    /**
     * Returns the haversine surface distance in kilometers between `(lat1, lon1)` and
     * `(lat2, lon2)` in decimal degrees using [SloppyMath].
     */
    public fun haversinKilometers(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double = SloppyMath.haversinMeters(SloppyMath.haversinSortKey(lat1, lon1, lat2, lon2)) * TO_KILOMETERS
}

/**
 * Parses a dotted and bracketed variable expression (such as `foo.bar['k'][0].baz()`) into typed
 * access segments, matching Apache Lucene's `org.apache.lucene.expressions.js.VariableContext`.
 */
public class VariableContext private constructor(
    /** Segment classification indicating member, string key, int index, or method call. */
    public val type: Type,
    /** Text name or unescaped key for [Type.MEMBER], [Type.STR_INDEX], and [Type.METHOD]; `null` otherwise. */
    public val text: String?,
    /** Zero-based element index for [Type.INT_INDEX]; `-1` otherwise. */
    public val integer: Int,
) {
    /** Segment kind inside a parsed variable reference chain. */
    public enum class Type {
        /** Dot-delimited property or root identifier (`foo.bar`). */
        MEMBER,

        /** Single-quoted bracket lookup (`['key']`). */
        STR_INDEX,

        /** Non-negative integer bracket lookup (`[0]`). */
        INT_INDEX,

        /** Zero-argument member invocation (`foo()`). */
        METHOD,
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VariableContext) return false
        return type == other.type && text == other.text && integer == other.integer
    }

    override fun hashCode(): Int {
        var result = type.hashCode()
        result = 31 * result + (text?.hashCode() ?: 0)
        result = 31 * result + integer
        return result
    }

    override fun toString(): String = "VariableContext(type=$type, text=$text, integer=$integer)"

    public companion object {
        /**
         * Parses a normalized expression variable [variable] into its ordered [VariableContext]
         * segments.
         */
        public fun parse(variable: String): List<VariableContext> {
            val contexts = ArrayList<VariableContext>()
            var i = addMember(variable, 0, contexts)
            while (i < variable.length) {
                if (variable[i] == '[') {
                    i = if (variable[++i] == '\'') {
                        addStringIndex(variable, i, contexts)
                    } else {
                        addIntIndex(variable, i, contexts)
                    }
                    ++i
                } else {
                    i = addMember(variable, i + 1, contexts)
                }
            }
            return contexts
        }

        private fun addMember(text: String, start: Int, contexts: MutableList<VariableContext>): Int {
            var j = start + 1
            while (j < text.length && text[j] != '[' && text[j] != '.' && text[j] != '(') {
                ++j
            }
            if (j + 1 < text.length && text[j] == '(' && text[j + 1] == ')') {
                contexts.add(VariableContext(Type.METHOD, text.substring(start, j), -1))
                j += 2
            } else {
                contexts.add(VariableContext(Type.MEMBER, text.substring(start, j), -1))
            }
            return j
        }

        private fun addStringIndex(text: String, start: Int, contexts: MutableList<VariableContext>): Int {
            var i = start + 1
            var j = i
            while (text[j] != '\'') {
                if (text[j] == '\\') ++j
                ++j
            }
            val buf = StringBuilder(j - i)
            while (i < j) {
                if (text[i] == '\\') ++i
                buf.append(text[i])
                ++i
            }
            contexts.add(VariableContext(Type.STR_INDEX, buf.toString(), -1))
            return j + 1
        }

        private fun addIntIndex(text: String, start: Int, contexts: MutableList<VariableContext>): Int {
            var j = start + 1
            while (text[j] != ']') ++j
            val index = text.substring(start, j).toInt()
            contexts.add(VariableContext(Type.INT_INDEX, null, index))
            return j
        }
    }
}
