package com.oddlyclever.kucene.analysis.icu.translit

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.UnicodeSet
import com.oddlyclever.kucene.analysis.icu.translit.Transliterator.Companion.FORWARD
import com.oddlyclever.kucene.analysis.icu.translit.Transliterator.Companion.REVERSE

/**
 * Parses ICU rule-based transliteration syntax (`$var = ...;`, `:: [filter];`, `:: ID;`,
 * forward/reverse/bidirectional rules with `>`, `<`, `<>`, `→`, `←`, `↔`, `{`/`}` context,
 * `^`/`$` anchors, `(...)` / `$1` segments, `*`/`+`/`?` quantifiers, `.` wildcard, `|` / `@|` / `|@`
 * cursors, and `&TranslitID(...)` function replacers).
 */
internal object TransliteratorParser {
    private sealed interface BlockItem {
        class Rules(val list: ArrayList<ParsedRule> = ArrayList()) : BlockItem
        class SubTransform(val parts: ArrayList<String> = ArrayList()) : BlockItem
    }

    private data class ParsedRule(
        val left: String,
        val op: RuleOp,
        val right: String,
    )

    private enum class RuleOp { FWD, REV, BIDI }

    fun createFromRules(id: String, rules: String, dir: Int): Transliterator {
        require(dir == FORWARD || dir == REVERSE) { "Invalid transliterator direction: $dir" }
        val statements = splitStatements(rules)
        val variables = LinkedHashMap<String, UnicodeSet.SetData>()
        val patternVariables = LinkedHashMap<String, String>()
        val stringVariables = LinkedHashMap<String, String>()
        val blocks = ArrayList<BlockItem>()
        var leadGlobalFilter: UnicodeSet? = null
        var trailingInvFilter: UnicodeSet? = null
        var seenContent = false

        for (rawStmt in statements) {
            val stmt = rawStmt.trimRuleWs()
            if (stmt.isEmpty()) continue
            if (stmt.startsWith("use ", ignoreCase = false)) {
                // Deprecated/unused header pragma if present; ignore safely
                continue
            }
            if (stmt.startsWith("::")) {
                val pragma = stmt.substring(2).trimRuleWs()
                if (pragma.isEmpty()) continue
                // Check for standalone global filter pragma: `[...]` or `([revFilter])`
                val leadMatch = TransliteratorIDParser.tryParseFilterAt(pragma, 0)
                if (leadMatch != null && pragma.substring(leadMatch.second).isRuleBlank()) {
                    val set = UnicodeSet.parse(leadMatch.first, variables, allowStrings = true)
                    if (!seenContent && leadGlobalFilter == null) {
                        leadGlobalFilter = set
                        continue
                    }
                }
                if (pragma.startsWith("(") && pragma.endsWith(")")) {
                    val inner = pragma.substring(1, pragma.length - 1).trimRuleWs()
                    val invMatch = TransliteratorIDParser.tryParseFilterAt(inner, 0)
                    if (invMatch != null && inner.substring(invMatch.second).isRuleBlank()) {
                        trailingInvFilter = UnicodeSet.parse(invMatch.first, variables, allowStrings = true)
                        continue
                    }
                }
                seenContent = true
                val lastSub = blocks.lastOrNull() as? BlockItem.SubTransform
                    ?: BlockItem.SubTransform().also { blocks.add(it) }
                lastSub.parts.add(pragma)
                continue
            }

            // Variable definition (`$name = value`) vs conversion rule (`lhs > rhs` / `<>` / `→` / ...)
            val opPos = findTopLevelRuleOp(stmt)
            if (opPos == null) {
                val eq = findTopLevelChar(stmt, '=')
                require(eq > 0 && stmt[0] == '$') {
                    "Expected variable assignment or rule operator in statement: \"$stmt\""
                }
                val varName = stmt.substring(1, eq).trimRuleWs()
                require(varName.isNotEmpty()) { "Empty variable name in \"$stmt\"" }
                val rhs = stmt.substring(eq + 1).trimRuleWs()
                if (isCompleteUnicodeSet(rhs)) {
                    variables[varName] = UnicodeSet.parse(rhs, variables, allowStrings = true).toData()
                    patternVariables.remove(varName)
                    stringVariables.remove(varName)
                } else {
                    patternVariables[varName] = rhs
                    val expanded = expandQuotedOrEscaped(rhs, stringVariables)
                    stringVariables[varName] = expanded
                    if (!containsMatcherSyntax(rhs) && expanded.isNotEmpty()) {
                        val cp = Normalizer2.codePointAt(expanded, 0)
                        if (Normalizer2.charCount(cp) == expanded.length) {
                            variables[varName] = UnicodeSet.SetData(intArrayOf(cp, cp))
                        } else {
                            variables[varName] = UnicodeSet.SetData(IntArray(0), listOf(expanded))
                        }
                    }
                }
                continue
            }

            seenContent = true
            val (opIdx, opLen, op) = opPos
            val left = stmt.substring(0, opIdx).trimRuleWs()
            val right = stmt.substring(opIdx + opLen).trimRuleWs()
            val last = blocks.lastOrNull() as? BlockItem.Rules
                ?: BlockItem.Rules().also { blocks.add(it) }
            last.list.add(ParsedRule(left, op, right))
        }

        val activeGlobalFilter = if (dir == REVERSE) trailingInvFilter else leadGlobalFilter
        val orderedBlocks = if (dir == REVERSE) blocks.asReversed() else blocks

        // Single pure-rule block without sub-transforms returns RuleBasedTransliterator directly
        if (orderedBlocks.size == 1 && orderedBlocks[0] is BlockItem.Rules) {
            val rs = compileRuleBlock((orderedBlocks[0] as BlockItem.Rules).list, dir, variables, patternVariables, stringVariables)
            return RuleBasedTransliterator(id, rs, activeGlobalFilter)
        }

        val children = ArrayList<Transliterator>()
        for (block in orderedBlocks) {
            when (block) {
                is BlockItem.Rules -> {
                    val rs = compileRuleBlock(block.list, dir, variables, patternVariables, stringVariables)
                    children.add(RuleBasedTransliterator(id, rs, null))
                }
                is BlockItem.SubTransform -> {
                    val joinedSpec = block.parts.joinToString(";")
                    val subSpec = TransliteratorIDParser.parseCompoundID(joinedSpec, dir)
                    if (subSpec.steps.size <= 1) {
                        children.add(TransliteratorRegistry.getInstance(joinedSpec, dir))
                    } else {
                        val subChildren = subSpec.steps.map { step ->
                            val subCanon = if (step.filter != null) "${step.filter} ${step.basicID}" else step.basicID
                            TransliteratorRegistry.getInstance(subCanon, FORWARD)
                        }
                        val subGlobal = subSpec.globalFilter
                            ?: subSpec.steps[0].filter?.let { UnicodeSet(it) }
                        children.add(CompoundTransliterator(joinedSpec, subChildren, subGlobal))
                    }
                }
            }
        }
        if (children.isEmpty()) {
            return RuleBasedTransliterator(id, TransliterationRuleSet(emptyList()), activeGlobalFilter)
        }
        if (children.size == 1 && activeGlobalFilter == null) {
            return children[0]
        }
        return CompoundTransliterator(id, children, activeGlobalFilter)
    }

    private fun isRuleWhitespace(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\n' || c == '\r' ||
            c == '\u000B' || c == '\u000C' || c == '\u0085' ||
            c == '\u200E' || c == '\u200F' || c == '\u2028' || c == '\u2029'

    private fun String.trimRuleWs(): String {
        var s = 0
        var e = length
        while (s < e && isRuleWhitespace(this[s])) s++
        while (e > s && isRuleWhitespace(this[e - 1])) e--
        return substring(s, e)
    }

    private fun String.isRuleBlank(): Boolean {
        for (i in 0 until length) {
            if (!isRuleWhitespace(this[i])) return false
        }
        return true
    }

    private fun isCompleteUnicodeSet(rhs: String): Boolean {
        val m = TransliteratorIDParser.tryParseFilterAt(rhs, 0) ?: return false
        return rhs.substring(m.second).isRuleBlank()
    }

    private fun containsMatcherSyntax(rhs: String): Boolean {
        var i = 0
        while (i < rhs.length) {
            when (rhs[i]) {
                '\'' -> {
                    i++
                    while (i < rhs.length) {
                        if (rhs[i++] == '\'') {
                            if (i < rhs.length && rhs[i] == '\'') i++ else break
                        }
                    }
                }
                '\\' -> i += 2
                '[', '*', '+', '?', '(', '.', '$' -> return true
                else -> i++
            }
        }
        return false
    }

    private fun compileRuleBlock(
        rules: List<ParsedRule>,
        dir: Int,
        variables: Map<String, UnicodeSet.SetData>,
        patternVariables: Map<String, String>,
        stringVariables: Map<String, String>,
    ): TransliterationRuleSet {
        val compiled = ArrayList<TransliterationRule>(rules.size)
        for (r in rules) {
            val active = when (r.op) {
                RuleOp.FWD -> dir == FORWARD
                RuleOp.REV -> dir == REVERSE
                RuleOp.BIDI -> true
            }
            if (!active) continue
            val (lhsRaw, rhsRaw) = if (dir == FORWARD) r.left to r.right else r.right to r.left
            compiled.add(compileSingleRule(lhsRaw, rhsRaw, variables, patternVariables, stringVariables))
        }
        return TransliterationRuleSet(compiled)
    }

    private fun compileSingleRule(
        lhsRaw: String,
        rhsRaw: String,
        variables: Map<String, UnicodeSet.SetData>,
        patternVariables: Map<String, String>,
        stringVariables: Map<String, String>,
    ): TransliterationRule {
        val lhsSpec = parseLhs(lhsRaw, variables, patternVariables, stringVariables)
        val rhsKey = extractRhsKey(rhsRaw)
        val rhsSpec = parseRhs(rhsKey, stringVariables)
        return TransliterationRule(
            anteContext = lhsSpec.ante,
            key = lhsSpec.key,
            postContext = lhsSpec.post,
            anchorStart = lhsSpec.anchorStart,
            anchorEnd = lhsSpec.anchorEnd,
            segmentCount = lhsSpec.segmentCount,
            output = rhsSpec.output,
            cursorInsertIndex = rhsSpec.cursorInsertIndex,
            cursorCpOffset = rhsSpec.cursorCpOffset,
        )
    }

    private fun extractRhsKey(raw: String): String {
        val openBrace = findTopLevelChar(raw, '{')
        val closeBrace = findTopLevelChar(raw, '}')
        return when {
            openBrace >= 0 && closeBrace > openBrace -> raw.substring(openBrace + 1, closeBrace)
            openBrace >= 0 -> raw.substring(openBrace + 1)
            closeBrace >= 0 -> raw.substring(0, closeBrace)
            else -> raw
        }
    }

    private class LhsSpec(
        val ante: List<MatcherNode>,
        val key: List<MatcherNode>,
        val post: List<MatcherNode>,
        val anchorStart: Boolean,
        val anchorEnd: Boolean,
        val segmentCount: Int,
    )

    private fun parseLhs(
        raw: String,
        variables: Map<String, UnicodeSet.SetData>,
        patternVariables: Map<String, String>,
        stringVariables: Map<String, String>,
    ): LhsSpec {
        // Locate unquoted top-level '{' (ante) and '}' (post)
        val openBrace = findTopLevelChar(raw, '{')
        val closeBrace = findTopLevelChar(raw, '}')
        val anteRaw: String
        val keyRaw: String
        val postRaw: String
        when {
            openBrace >= 0 && closeBrace > openBrace -> {
                anteRaw = raw.substring(0, openBrace)
                keyRaw = raw.substring(openBrace + 1, closeBrace)
                postRaw = raw.substring(closeBrace + 1)
            }
            openBrace >= 0 -> {
                anteRaw = raw.substring(0, openBrace)
                keyRaw = raw.substring(openBrace + 1)
                postRaw = ""
            }
            closeBrace >= 0 -> {
                anteRaw = ""
                keyRaw = raw.substring(0, closeBrace)
                postRaw = raw.substring(closeBrace + 1)
            }
            else -> {
                anteRaw = ""
                keyRaw = raw
                postRaw = ""
            }
        }

        val segCounter = intArrayOf(0)
        val (anteNodes, anteAnchorStart, _) = parseMatcherSequence(anteRaw, variables, patternVariables, stringVariables, segCounter)
        val (keyNodes, keyAnchorStart, keyAnchorEnd) = parseMatcherSequence(keyRaw, variables, patternVariables, stringVariables, segCounter)
        val (postNodes, _, postAnchorEnd) = parseMatcherSequence(postRaw, variables, patternVariables, stringVariables, segCounter)

        return LhsSpec(
            ante = anteNodes,
            key = keyNodes,
            post = postNodes,
            anchorStart = anteAnchorStart || (anteNodes.isEmpty() && keyAnchorStart),
            anchorEnd = postAnchorEnd || (postNodes.isEmpty() && keyAnchorEnd),
            segmentCount = segCounter[0],
        )
    }

    private fun parseMatcherSequence(
        raw: String,
        variables: Map<String, UnicodeSet.SetData>,
        patternVariables: Map<String, String>,
        stringVariables: Map<String, String>,
        segCounter: IntArray,
        stopAtParen: Boolean = false,
        startOffset: Int = 0,
        expandingVars: Set<String> = emptySet(),
    ): Triple<List<MatcherNode>, Boolean, Boolean> {
        val p = LhsPatternParser(raw, startOffset, variables, patternVariables, stringVariables, segCounter, expandingVars)
        val (nodes, aStart, aEnd) = p.parse(stopAtParen)
        return Triple(nodes, aStart, aEnd)
    }

    private class LhsPatternParser(
        val s: String,
        var pos: Int,
        val variables: Map<String, UnicodeSet.SetData>,
        val patternVariables: Map<String, String>,
        val stringVariables: Map<String, String>,
        val segCounter: IntArray,
        val expandingVars: Set<String> = emptySet(),
    ) {
        fun parse(stopAtParen: Boolean): Triple<List<MatcherNode>, Boolean, Boolean> {
            val nodes = ArrayList<MatcherNode>()
            var anchorStart = false
            var anchorEnd = false

            while (pos < s.length) {
                val c = s[pos]
                if (isRuleWhitespace(c)) {
                    pos++
                    continue
                }
                if (stopAtParen && c == ')') {
                    pos++
                    return Triple(nodes, anchorStart, anchorEnd)
                }
                when (c) {
                    '^' -> {
                        anchorStart = true
                        pos++
                        continue
                    }
                    '$' -> {
                        if (pos + 1 < s.length && (s[pos + 1].isLetterOrDigit() || s[pos + 1] == '_')) {
                            val node = parseVariableMatcher()
                            nodes.add(maybeQuantify(node))
                        } else {
                            anchorEnd = true
                            pos++
                        }
                        continue
                    }
                    '[' -> {
                        val end = TransliteratorIDParser.skipUnicodeSet(s, pos)
                        val setPat = s.substring(pos, end)
                        pos = end
                        val set = UnicodeSet.parse(setPat, variables, allowStrings = true)
                        nodes.add(maybeQuantify(UnicodeSetNode(set)))
                    }
                    '(' -> {
                        pos++
                        val segIdx = ++segCounter[0]
                        val (inner, _, _) = parse(stopAtParen = true)
                        nodes.add(maybeQuantify(SegmentNode(segIdx, inner)))
                    }
                    '.' -> {
                        pos++
                        nodes.add(maybeQuantify(DotNode))
                    }
                    '\'' -> {
                        val quoted = parseQuoted()
                        val node = LiteralNode(quoted)
                        nodes.add(maybeQuantify(node))
                    }
                    '\\' -> {
                        if (pos + 1 < s.length && (s[pos + 1] == 'p' || s[pos + 1] == 'P') && pos + 2 < s.length && s[pos + 2] == '{') {
                            val close = s.indexOf('}', pos + 3)
                            require(close >= 0) { "Unterminated \\p{...} in rule LHS: \"$s\"" }
                            val set = UnicodeSet.parse(s.substring(pos, close + 1), variables, allowStrings = true)
                            pos = close + 1
                            nodes.add(maybeQuantify(UnicodeSetNode(set)))
                        } else {
                            val cp = parseEscape()
                            val node = LiteralNode(codePointToString(cp))
                            nodes.add(maybeQuantify(node))
                        }
                    }
                    '|', '@' -> {
                        // Cursor markers on LHS in bidirectional rules are ignored on LHS match
                        pos++
                    }
                    else -> {
                        val cp = Normalizer2.codePointAt(s, pos)
                        pos += Normalizer2.charCount(cp)
                        val node = LiteralNode(codePointToString(cp))
                        nodes.add(maybeQuantify(node))
                    }
                }
            }
            return Triple(nodes, anchorStart, anchorEnd)
        }

        private fun parseVariableMatcher(): MatcherNode {
            val start = pos + 1
            var end = start
            while (end < s.length && (s[end].isLetterOrDigit() || s[end] == '_')) end++
            while (end > start) {
                val name = s.substring(start, end)
                patternVariables[name]?.let { pat ->
                    require(name !in expandingVars) { "Circular variable reference \"\$$name\" in rule LHS: \"$s\"" }
                    pos = end
                    val (expandedNodes, _, _) = parseMatcherSequence(
                        pat,
                        variables,
                        patternVariables,
                        stringVariables,
                        segCounter,
                        expandingVars = expandingVars + name,
                    )
                    return when (expandedNodes.size) {
                        0 -> LiteralNode("")
                        1 -> expandedNodes[0]
                        else -> SequenceNode(expandedNodes)
                    }
                }
                variables[name]?.let { setData ->
                    pos = end
                    return UnicodeSetNode(UnicodeSet.fromRanges(setData.ranges, setData.strings))
                }
                stringVariables[name]?.let { txt ->
                    pos = end
                    return LiteralNode(txt)
                }
                end--
            }
            // Literal '$' fallback
            pos++
            return LiteralNode("$")
        }

        private fun maybeQuantify(node: MatcherNode): MatcherNode {
            var cur = node
            while (true) {
                while (pos < s.length && isRuleWhitespace(s[pos])) pos++
                if (pos >= s.length) break
                cur = when (s[pos]) {
                    '*' -> {
                        pos++
                        if (cur is QuantifierNode) QuantifierNode(cur.inner, 0, Int.MAX_VALUE) else QuantifierNode(cur, 0, Int.MAX_VALUE)
                    }
                    '+' -> {
                        pos++
                        if (cur is QuantifierNode) QuantifierNode(cur.inner, minOf(cur.minCount, 1), Int.MAX_VALUE) else QuantifierNode(cur, 1, Int.MAX_VALUE)
                    }
                    '?' -> {
                        pos++
                        if (cur is QuantifierNode) QuantifierNode(cur.inner, 0, cur.maxCount) else QuantifierNode(cur, 0, 1)
                    }
                    else -> return cur
                }
            }
            return cur
        }

        private fun parseQuoted(): String {
            pos++ // skip opening '
            if (pos < s.length && s[pos] == '\'') {
                pos++
                return "'"
            }
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                if (c == '\'') {
                    if (pos < s.length && s[pos] == '\'') {
                        sb.append('\'')
                        pos++
                    } else {
                        return sb.toString()
                    }
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun parseEscape(): Int {
            pos++ // skip '\'
            require(pos < s.length) { "Dangling '\\' in rule LHS: \"$s\"" }
            val e = s[pos++]
            return when (e) {
                'u' -> hex(4)
                'U' -> hex(8)
                'x' -> if (pos < s.length && s[pos] == '{') {
                    val close = s.indexOf('}', pos)
                    require(close > pos + 1) { "Invalid \\x{...} escape in rule: \"$s\"" }
                    s.substring(pos + 1, close).toInt(16).also { pos = close + 1 }
                } else {
                    hex(2)
                }
                't' -> '\t'.code
                'n' -> '\n'.code
                'r' -> '\r'.code
                else -> Normalizer2.codePointAt(s, pos - 1).also { pos += Normalizer2.charCount(it) - 1 }
            }
        }

        private fun hex(n: Int): Int {
            require(pos + n <= s.length) { "Short hex escape in rule: \"$s\"" }
            return s.substring(pos, pos + n).toInt(16).also { pos += n }
        }
    }

    private class RhsSpec(
        val output: List<ReplacerNode>,
        val cursorInsertIndex: Int,
        val cursorCpOffset: Int,
    )

    private fun parseRhs(raw: String, stringVariables: Map<String, String>): RhsSpec {
        val parser = RhsPatternParser(raw, stringVariables)
        return parser.parse()
    }

    private class RhsPatternParser(
        val s: String,
        val stringVariables: Map<String, String>,
    ) {
        var pos: Int = 0
        var cursorInsertIndex: Int = -1
        var cursorCpOffset: Int = 0

        fun parse(stopChar: Char? = null): RhsSpec {
            val out = ArrayList<ReplacerNode>()
            val textBuf = StringBuilder()

            fun flushText() {
                if (textBuf.isNotEmpty()) {
                    out.add(TextReplacerNode(textBuf.toString()))
                    textBuf.setLength(0)
                }
            }

            var seenCursor = false
            var beforeAtCount = 0
            var afterAtCount = 0

            while (pos < s.length) {
                val c = s[pos]
                if (stopChar != null && c == stopChar) {
                    pos++
                    break
                }
                if (isRuleWhitespace(c)) {
                    pos++
                    continue
                }
                when (c) {
                    '\'' -> {
                        pos++
                        if (pos < s.length && s[pos] == '\'') {
                            textBuf.append('\'')
                            pos++
                        } else {
                            while (pos < s.length) {
                                val qc = s[pos++]
                                if (qc == '\'') {
                                    if (pos < s.length && s[pos] == '\'') {
                                        textBuf.append('\'')
                                        pos++
                                    } else {
                                        break
                                    }
                                } else {
                                    textBuf.append(qc)
                                }
                            }
                        }
                    }
                    '\\' -> {
                        val cp = parseEscape()
                        textBuf.append(codePointToString(cp))
                    }
                    '$' -> {
                        if (pos + 1 < s.length && s[pos + 1] in '0'..'9') {
                            pos++
                            var num = 0
                            while (pos < s.length && s[pos] in '0'..'9') {
                                num = num * 10 + (s[pos] - '0')
                                pos++
                            }
                            flushText()
                            out.add(SegmentRefNode(num))
                        } else {
                            val resolved = tryResolveVar()
                            if (resolved != null) {
                                textBuf.append(resolved)
                            } else {
                                pos++
                                textBuf.append('$')
                            }
                        }
                    }
                    '&' -> {
                        val fnStart = pos + 1
                        val paren = s.indexOf('(', fnStart)
                        if (paren > fnStart) {
                            val fnId = s.substring(fnStart, paren).trim()
                            pos = paren + 1
                            val args = parseFunctionArgs()
                            val t = TransliteratorRegistry.getInstance(fnId, FORWARD)
                            flushText()
                            out.add(FunctionReplacerNode(t, args))
                        } else {
                            pos++
                            textBuf.append('&')
                        }
                    }
                    '@' -> {
                        if (seenCursor) afterAtCount++ else beforeAtCount++
                        pos++
                    }
                    '|' -> {
                        flushText()
                        cursorInsertIndex = out.size
                        seenCursor = true
                        pos++
                    }
                    '{', '}', '^', '*', '+', '?', '.' -> {
                        // Reverse-only context/quantifiers on RHS if rule is unidirectional
                        pos++
                    }
                    else -> {
                        val cp = Normalizer2.codePointAt(s, pos)
                        pos += Normalizer2.charCount(cp)
                        textBuf.append(codePointToString(cp))
                    }
                }
            }
            flushText()
            cursorCpOffset = if (seenCursor) afterAtCount - beforeAtCount else 0
            return RhsSpec(out, cursorInsertIndex, cursorCpOffset)
        }

        private fun parseFunctionArgs(): List<ReplacerNode> {
            val args = ArrayList<ReplacerNode>()
            val textBuf = StringBuilder()
            fun flush() {
                if (textBuf.isNotEmpty()) {
                    args.add(TextReplacerNode(textBuf.toString()))
                    textBuf.setLength(0)
                }
            }
            while (pos < s.length) {
                val c = s[pos]
                if (c == ')') {
                    pos++
                    break
                }
                if (isRuleWhitespace(c)) {
                    pos++
                    continue
                }
                when (c) {
                    '\'' -> {
                        pos++
                        if (pos < s.length && s[pos] == '\'') {
                            textBuf.append('\'')
                            pos++
                        } else {
                            while (pos < s.length) {
                                val qc = s[pos++]
                                if (qc == '\'') {
                                    if (pos < s.length && s[pos] == '\'') {
                                        textBuf.append('\'')
                                        pos++
                                    } else {
                                        break
                                    }
                                } else {
                                    textBuf.append(qc)
                                }
                            }
                        }
                    }
                    '\\' -> textBuf.append(codePointToString(parseEscape()))
                    '$' -> {
                        if (pos + 1 < s.length && s[pos + 1] in '0'..'9') {
                            pos++
                            var num = 0
                            while (pos < s.length && s[pos] in '0'..'9') {
                                num = num * 10 + (s[pos] - '0')
                                pos++
                            }
                            flush()
                            args.add(SegmentRefNode(num))
                        } else {
                            val resolved = tryResolveVar()
                            if (resolved != null) textBuf.append(resolved)
                            else { pos++; textBuf.append('$') }
                        }
                    }
                    '&' -> {
                        val fnStart = pos + 1
                        val paren = s.indexOf('(', fnStart)
                        if (paren > fnStart) {
                            val fnId = s.substring(fnStart, paren).trim()
                            pos = paren + 1
                            val nested = parseFunctionArgs()
                            flush()
                            args.add(FunctionReplacerNode(TransliteratorRegistry.getInstance(fnId, FORWARD), nested))
                        } else {
                            pos++; textBuf.append('&')
                        }
                    }
                    else -> {
                        val cp = Normalizer2.codePointAt(s, pos)
                        pos += Normalizer2.charCount(cp)
                        textBuf.append(codePointToString(cp))
                    }
                }
            }
            flush()
            return args
        }

        private fun tryResolveVar(): String? {
            val start = pos + 1
            var end = start
            while (end < s.length && (s[end].isLetterOrDigit() || s[end] == '_')) end++
            while (end > start) {
                val cand = s.substring(start, end)
                stringVariables[cand]?.let { v ->
                    pos = end
                    return v
                }
                end--
            }
            return null
        }

        private fun parseEscape(): Int {
            pos++
            val e = s[pos++]
            return when (e) {
                'u' -> hex(4)
                'U' -> hex(8)
                'x' -> if (pos < s.length && s[pos] == '{') {
                    val close = s.indexOf('}', pos)
                    require(close > pos + 1)
                    s.substring(pos + 1, close).toInt(16).also { pos = close + 1 }
                } else {
                    hex(2)
                }
                't' -> '\t'.code
                'n' -> '\n'.code
                'r' -> '\r'.code
                else -> Normalizer2.codePointAt(s, pos - 1).also { pos += Normalizer2.charCount(it) - 1 }
            }
        }

        private fun hex(n: Int): Int = s.substring(pos, pos + n).toInt(16).also { pos += n }
    }

    private fun expandQuotedOrEscaped(rhs: String, stringVariables: Map<String, String>): String {
        val sb = StringBuilder()
        var i = 0
        while (i < rhs.length) {
            val c = rhs[i]
            when {
                isRuleWhitespace(c) -> i++
                c == '\'' -> {
                    i++
                    if (i < rhs.length && rhs[i] == '\'') {
                        sb.append('\'')
                        i++
                    } else {
                        while (i < rhs.length) {
                            val qc = rhs[i++]
                            if (qc == '\'') {
                                if (i < rhs.length && rhs[i] == '\'') {
                                    sb.append('\'')
                                    i++
                                } else {
                                    break
                                }
                            } else {
                                sb.append(qc)
                            }
                        }
                    }
                }
                c == '\\' -> {
                    i++
                    if (i < rhs.length) {
                        val e = rhs[i++]
                        when (e) {
                            'u' -> { sb.append(rhs.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            'U' -> { sb.append(codePointToString(rhs.substring(i, i + 8).toInt(16))); i += 8 }
                            'x' -> if (i < rhs.length && rhs[i] == '{') {
                                val close = rhs.indexOf('}', i)
                                sb.append(codePointToString(rhs.substring(i + 1, close).toInt(16)))
                                i = close + 1
                            } else {
                                sb.append(rhs.substring(i, i + 2).toInt(16).toChar())
                                i += 2
                            }
                            't' -> sb.append('\t')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            else -> {
                                val cp = Normalizer2.codePointAt(rhs, i - 1)
                                i += Normalizer2.charCount(cp) - 1
                                sb.append(codePointToString(cp))
                            }
                        }
                    }
                }
                c == '$' -> {
                    val start = i + 1
                    var end = start
                    while (end < rhs.length && (rhs[end].isLetterOrDigit() || rhs[end] == '_')) end++
                    var matched: String? = null
                    while (end > start) {
                        matched = stringVariables[rhs.substring(start, end)]
                        if (matched != null) break
                        end--
                    }
                    if (matched != null) {
                        sb.append(matched)
                        i = end
                    } else {
                        sb.append('$')
                        i++
                    }
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun splitStatements(rules: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < rules.length) {
            val c = rules[i]
            when (c) {
                '#' -> {
                    // Comment runs to end of line
                    while (i < rules.length && rules[i] != '\n' && rules[i] != '\r') i++
                }
                '\'' -> {
                    cur.append(c)
                    i++
                    while (i < rules.length) {
                        val qc = rules[i++]
                        cur.append(qc)
                        if (qc == '\'') {
                            if (i < rules.length && rules[i] == '\'') {
                                cur.append('\'')
                                i++
                            } else {
                                break
                            }
                        }
                    }
                }
                '\\' -> {
                    cur.append(c)
                    i++
                    if (i < rules.length) {
                        cur.append(rules[i++])
                    }
                }
                '[' -> {
                    val end = TransliteratorIDParser.skipUnicodeSet(rules, i)
                    cur.append(rules, i, end)
                    i = end
                }
                ';' -> {
                    out.add(cur.toString())
                    cur.setLength(0)
                    i++
                }
                '\n', '\r' -> {
                    cur.append(' ')
                    i++
                }
                else -> {
                    cur.append(c)
                    i++
                }
            }
        }
        if (cur.isNotBlank()) out.add(cur.toString())
        return out
    }

    private fun findTopLevelRuleOp(stmt: String): Triple<Int, Int, RuleOp>? {
        var i = 0
        while (i < stmt.length) {
            when (val c = stmt[i]) {
                '\'' -> {
                    i++
                    while (i < stmt.length) {
                        if (stmt[i++] == '\'') {
                            if (i < stmt.length && stmt[i] == '\'') i++ else break
                        }
                    }
                }
                '\\' -> i += 2
                '[' -> i = TransliteratorIDParser.skipUnicodeSet(stmt, i)
                '<' -> {
                    return if (i + 1 < stmt.length && stmt[i + 1] == '>') {
                        Triple(i, 2, RuleOp.BIDI)
                    } else {
                        Triple(i, 1, RuleOp.REV)
                    }
                }
                '>' -> return Triple(i, 1, RuleOp.FWD)
                '\u2192' -> return Triple(i, 1, RuleOp.FWD)  // →
                '\u2190' -> return Triple(i, 1, RuleOp.REV)  // ←
                '\u2194' -> return Triple(i, 1, RuleOp.BIDI) // ↔
                else -> i++
            }
        }
        return null
    }

    private fun findTopLevelChar(stmt: String, target: Char): Int {
        var i = 0
        while (i < stmt.length) {
            when (stmt[i]) {
                '\'' -> {
                    i++
                    while (i < stmt.length) {
                        if (stmt[i++] == '\'') {
                            if (i < stmt.length && stmt[i] == '\'') i++ else break
                        }
                    }
                }
                '\\' -> i += 2
                '[' -> i = TransliteratorIDParser.skipUnicodeSet(stmt, i)
                target -> return i
                else -> i++
            }
        }
        return -1
    }
}
