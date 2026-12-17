package com.oddlyclever.kucene.analysis.icu.translit

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.UnicodeSet
import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript

internal class CompoundTransliterator(
    id: String,
    val children: List<Transliterator>,
    filter: UnicodeSet? = null,
) : Transliterator(id, filter) {
    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        if (children.isEmpty()) {
            offsets.start = offsets.limit
            return
        }
        var compoundLimit = offsets.limit
        val log = Position()
        for (child in children) {
            log.contextStart = offsets.contextStart
            log.contextLimit = offsets.contextLimit
            log.start = offsets.start
            log.limit = compoundLimit
            child.filteredTransliterate(text, log, isIncremental)
            val delta = log.limit - compoundLimit
            compoundLimit += delta
            offsets.contextLimit += delta
        }
        offsets.limit = compoundLimit
        offsets.start = compoundLimit
    }

    override fun getSourceSet(): UnicodeSet {
        getFilter()?.let { return it }
        if (children.isEmpty()) return UnicodeSet("[]")
        var acc: UnicodeSet = children[0].getSourceSet()
        for (i in 1 until children.size) {
            acc = UnicodeSet.fromRanges(
                UnicodeSet.union(acc.toRanges(), children[i].getSourceSet().toRanges()),
            )
        }
        return acc
    }
}

internal object TransliteratorIDParser {
    private const val ANY: String = "Any"
    private const val SEP: Char = '-'
    private const val TARGET_SEP: Char = '/'
    private const val ID_DELIM: Char = ';'

    data class SingleID(
        val canonID: String,
        val basicID: String,
        val filter: String? = null,
    )

    data class CompoundSpec(
        val steps: List<SingleID>,
        val globalFilter: UnicodeSet? = null,
    )

    fun parseFilterAndSpecs(id: String, direction: Int): CompoundSpec {
        val fwd = parseCompoundID(id, Transliterator.FORWARD)
        if (direction == Transliterator.FORWARD) return fwd
        return parseCompoundID(id, Transliterator.REVERSE)
    }

    fun parseCompoundID(id: String, dir: Int): CompoundSpec {
        val rawSteps = ArrayList<SingleID>()
        var globalFilterPattern: String? = null
        var trailingFilterPattern: String? = null

        var pos = skipWs(id, 0)
        // Optional leading global filter `[...]` or `[:...:]` or `\p{...}` followed by ';'
        val leadFilter = tryParseFilterAt(id, pos)
        if (leadFilter != null) {
            val after = skipWs(id, leadFilter.second)
            if (after < id.length && id[after] == ID_DELIM) {
                globalFilterPattern = leadFilter.first
                pos = skipWs(id, after + 1)
            }
        }

        while (pos < id.length) {
            pos = skipWs(id, pos)
            if (pos >= id.length) break
            if (id[pos] == ID_DELIM) {
                pos++
                continue
            }
            // Check for optional trailing inverse global filter `([filter])` at end of compound ID
            if (id[pos] == '(') {
                val close = findMatchingParen(id, pos)
                val inner = id.substring(pos + 1, close).trim()
                val invFilterMatch = tryParseFilterAt(inner, 0)
                if (invFilterMatch != null && inner.substring(invFilterMatch.second).isBlank()) {
                    val afterParen = skipWs(id, close + 1)
                    if (afterParen >= id.length || id[afterParen] == ID_DELIM) {
                        trailingFilterPattern = invFilterMatch.first
                        pos = if (afterParen < id.length && id[afterParen] == ID_DELIM) afterParen + 1 else afterParen
                        continue
                    }
                }
            }

            val single = parseSingleID(id, pos, dir)
                ?: throw IllegalArgumentException("Invalid transliterator ID near index $pos in \"$id\"")
            rawSteps.add(single.first)
            pos = skipWs(id, single.second)
            if (pos < id.length) {
                require(id[pos] == ID_DELIM) { "Expected ';' at index $pos in \"$id\"" }
                pos++
            }
        }

        val ordered = if (dir == Transliterator.REVERSE) rawSteps.asReversed() else rawSteps
        val activeFilterPattern = if (dir == Transliterator.REVERSE) trailingFilterPattern else globalFilterPattern
        val globalFilter = activeFilterPattern?.let { UnicodeSet(it) }
            ?: if (dir == Transliterator.FORWARD && ordered.size > 1) {
                ordered[0].filter?.let { UnicodeSet(it) }
            } else {
                null
            }
        return CompoundSpec(ordered, globalFilter)
    }

    fun parseSingleID(text: String, startPos: Int, dir: Int): Pair<SingleID, Int>? {
        var pos = skipWs(text, startPos)
        var stepFilter: String? = null
        val f = tryParseFilterAt(text, pos)
        if (f != null) {
            stepFilter = f.first
            pos = skipWs(text, f.second)
        }

        // Single spec forms:
        //   Fwd
        //   Fwd (Rev)
        //   Fwd ()
        //   (Rev)
        var specA: String? = null
        var specB: String? = null
        if (pos < text.length && text[pos] != '(') {
            val end = scanSpecEnd(text, pos)
            if (end > pos) {
                specA = text.substring(pos, end).trim()
                pos = skipWs(text, end)
            }
        }
        if (pos < text.length && text[pos] == '(') {
            val close = findMatchingParen(text, pos)
            specB = text.substring(pos + 1, close).trim()
            pos = skipWs(text, close + 1)
            // Trailing filter inside step? No, check filter after specs too if needed
        }

        if (dir == Transliterator.FORWARD) {
            val fwd = specA ?: return SingleID("$ANY-Null", "$ANY-Null", null) to pos
            if (fwd.isEmpty()) return SingleID("$ANY-Null", "$ANY-Null", stepFilter) to pos
            return singleSpecsToSingleID(fwd, stepFilter) to pos
        }

        // REVERSE mode
        if (specB != null) {
            if (specB.isEmpty()) {
                return SingleID("$ANY-Null", "$ANY-Null", null) to pos
            }
            val revFilterMatch = tryParseFilterAt(specB, 0)
            return if (revFilterMatch != null) {
                val revFilter = revFilterMatch.first
                val revSpec = specB.substring(revFilterMatch.second).trim()
                if (revSpec.isEmpty()) {
                    SingleID("$ANY-Null", "$ANY-Null", revFilter) to pos
                } else {
                    singleSpecsToSingleID(revSpec, revFilter) to pos
                }
            } else {
                singleSpecsToSingleID(specB, null) to pos
            }
        }
        val inv = specA?.let { invertSingleSpec(it) } ?: return null
        if (inv.isEmpty()) return SingleID("$ANY-Null", "$ANY-Null", stepFilter) to pos
        return singleSpecsToSingleID(inv, stepFilter) to pos
    }

    fun specsToID(source: String?, target: String, variant: String?): String {
        val s = if (source.isNullOrEmpty()) ANY else source
        return if (variant.isNullOrEmpty()) "$s$SEP$target" else "$s$SEP$target$TARGET_SEP$variant"
    }

    fun parseBasicID(spec: String): Triple<String, String, String?> {
        val trimmed = spec.trim()
        val slash = trimmed.indexOf(TARGET_SEP)
        val main = if (slash >= 0) trimmed.substring(0, slash).trim() else trimmed
        val variant = if (slash >= 0) trimmed.substring(slash + 1).trim().takeIf { it.isNotEmpty() } else null
        val dash = main.indexOf(SEP)
        val src = if (dash >= 0) main.substring(0, dash).trim().takeIf { it.isNotEmpty() } ?: ANY else ANY
        val tgt = if (dash >= 0) main.substring(dash + 1).trim() else main
        return Triple(src, tgt, variant)
    }

    private fun invertSingleSpec(spec: String): String {
        val (src, tgt, variant) = parseBasicID(spec)
        val specialInv = TransliteratorRegistry.findSpecialInverse(tgt)
        if (src.equals(ANY, ignoreCase = true) && specialInv != null) {
            return specsToID(ANY, specialInv, variant)
        }
        return specsToID(tgt, src, variant)
    }

    private fun singleSpecsToSingleID(spec: String, filter: String?): SingleID {
        val (src, tgt, variant) = parseBasicID(spec)
        val basic = specsToID(src, tgt, variant)
        val canon = if (filter != null) "$filter $basic" else basic
        return SingleID(canon, basic, filter)
    }

    private fun scanSpecEnd(text: String, start: Int): Int {
        var i = start
        while (i < text.length) {
            val c = text[i]
            if (c == ID_DELIM || c == '(' || c == ')' || c == '[' || c == '\n' || c == '\r') break
            i++
        }
        return i
    }

    private fun findMatchingParen(text: String, openPos: Int): Int {
        var i = openPos + 1
        var depth = 1
        while (i < text.length) {
            when (val c = text[i]) {
                '\\' -> i += 2
                '[' -> {
                    val endSet = skipUnicodeSet(text, i)
                    i = endSet
                }
                '(' -> { depth++; i++ }
                ')' -> {
                    depth--
                    if (depth == 0) return i
                    i++
                }
                else -> i++
            }
        }
        throw IllegalArgumentException("Unmatched '(' at $openPos in \"$text\"")
    }

    fun tryParseFilterAt(text: String, pos: Int): Pair<String, Int>? {
        if (pos >= text.length) return null
        if (text[pos] == '[') {
            val end = skipUnicodeSet(text, pos)
            return text.substring(pos, end) to end
        }
        if (pos + 2 < text.length && text[pos] == '\\' && (text[pos + 1] == 'p' || text[pos + 1] == 'P') && text[pos + 2] == '{') {
            val close = text.indexOf('}', pos + 3)
            require(close >= 0) { "Unterminated property filter at $pos in \"$text\"" }
            return text.substring(pos, close + 1) to (close + 1)
        }
        return null
    }

    fun skipUnicodeSet(text: String, openBracketPos: Int): Int {
        var i = openBracketPos + 1
        var depth = 1
        if (i < text.length && text[i] == ':') {
            val close = text.indexOf(":]", i + 1)
            require(close >= 0) { "Unterminated property set at $openBracketPos in \"$text\"" }
            return close + 2
        }
        while (i < text.length && depth > 0) {
            when (text[i]) {
                '\\' -> i += 2
                '[' -> {
                    if (i + 1 < text.length && text[i + 1] == ':') {
                        val close = text.indexOf(":]", i + 2)
                        require(close >= 0) { "Unterminated property set inside [...] at $i in \"$text\"" }
                        i = close + 2
                    } else {
                        depth++
                        i++
                    }
                }
                ']' -> {
                    depth--
                    i++
                }
                else -> i++
            }
        }
        require(depth == 0) { "Unterminated UnicodeSet at $openBracketPos in \"$text\"" }
        return i
    }

    fun parseScriptOrNull(name: String): Int {
        val code = UScript.getCodeFromName(name)
        return if (code != UScript.INVALID_CODE && code != UScript.UNKNOWN) code else UScript.INVALID_CODE
    }

    private fun skipWs(text: String, from: Int): Int {
        var i = from
        while (i < text.length && text[i].isWhitespace()) i++
        return i
    }
}
