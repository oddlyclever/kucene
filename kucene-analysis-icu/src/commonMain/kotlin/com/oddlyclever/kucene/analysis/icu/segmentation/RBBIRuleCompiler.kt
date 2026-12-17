package com.oddlyclever.kucene.analysis.icu.segmentation

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.UnicodeSet
import com.oddlyclever.kucene.analysis.icu.translit.ICUTransliterators
import com.oddlyclever.kucene.analysis.icu.translit.TransliteratorIDParser

/**
 * Pure-Kotlin compiler and DFA runner for ICU `RuleBasedBreakIterator` (RBBI) rule syntax,
 * backing [RuleBasedBreakIterator.fromRules] and [ICUTokenizerFactory] `rulefiles`.
 */
internal object RBBIRuleCompiler {
    private enum class Section { FORWARD, OTHER }

    private sealed interface RegexAst {
        fun cloneAst(): RegexAst
    }

    private class SetAst(val set: UnicodeSet) : RegexAst {
        override fun cloneAst(): RegexAst = this
    }

    private class TagAst(val tag: Int) : RegexAst {
        override fun cloneAst(): RegexAst = TagAst(tag)
    }

    private object LookAheadAst : RegexAst {
        override fun cloneAst(): RegexAst = LookAheadAst
    }

    private class ConcatAst(val left: RegexAst, val right: RegexAst) : RegexAst {
        override fun cloneAst(): RegexAst = ConcatAst(left.cloneAst(), right.cloneAst())
    }

    private class OrAst(val left: RegexAst, val right: RegexAst) : RegexAst {
        override fun cloneAst(): RegexAst = OrAst(left.cloneAst(), right.cloneAst())
    }

    private class StarAst(val child: RegexAst) : RegexAst {
        override fun cloneAst(): RegexAst = StarAst(child.cloneAst())
    }

    private class PlusAst(val child: RegexAst) : RegexAst {
        override fun cloneAst(): RegexAst = PlusAst(child.cloneAst())
    }

    private class OptAst(val child: RegexAst) : RegexAst {
        override fun cloneAst(): RegexAst = OptAst(child.cloneAst())
    }

    private class ParsedRule(
        val root: RegexAst,
        val chainIn: Boolean,
        val explicitStatus: Int?,
    )

    private sealed interface PosNode {
        fun computeProps(follow: Array<IntBitSet>, words: Int)
        val nullable: Boolean
        val firstPos: IntBitSet
        val lastPos: IntBitSet
    }

    private class LeafNode(
        val posId: Int,
        val catId: Int, // >= 0 for character-category leaf, -1 for EndMark / LookAheadMark
        val isEndMark: Boolean = false,
        val endStatus: Int = 0,
        val endRuleId: Int = -1,
        val isLookAheadMark: Boolean = false,
        val lookAheadRuleId: Int = -1,
        words: Int,
    ) : PosNode {
        override val nullable: Boolean = false
        override val firstPos: IntBitSet = IntBitSet(words).apply { set(posId) }
        override val lastPos: IntBitSet = IntBitSet(words).apply { set(posId) }

        override fun computeProps(follow: Array<IntBitSet>, words: Int) {
            // Leaf properties are initialized eagerly
        }
    }

    private class EmptyNode(words: Int) : PosNode {
        override val nullable: Boolean = true
        override val firstPos: IntBitSet = IntBitSet(words)
        override val lastPos: IntBitSet = IntBitSet(words)

        override fun computeProps(follow: Array<IntBitSet>, words: Int) {}
    }

    private class SeqNode(val left: PosNode, val right: PosNode, words: Int) : PosNode {
        override var nullable: Boolean = false
        override val firstPos: IntBitSet = IntBitSet(words)
        override val lastPos: IntBitSet = IntBitSet(words)

        override fun computeProps(follow: Array<IntBitSet>, words: Int) {
            left.computeProps(follow, words)
            right.computeProps(follow, words)
            nullable = left.nullable && right.nullable
            firstPos.or(left.firstPos)
            if (left.nullable) firstPos.or(right.firstPos)
            lastPos.or(right.lastPos)
            if (right.nullable) lastPos.or(left.lastPos)
            left.lastPos.forEach { p -> follow[p].or(right.firstPos) }
        }
    }

    private class AltNode(val left: PosNode, val right: PosNode, words: Int) : PosNode {
        override var nullable: Boolean = false
        override val firstPos: IntBitSet = IntBitSet(words)
        override val lastPos: IntBitSet = IntBitSet(words)

        override fun computeProps(follow: Array<IntBitSet>, words: Int) {
            left.computeProps(follow, words)
            right.computeProps(follow, words)
            nullable = left.nullable || right.nullable
            firstPos.or(left.firstPos)
            firstPos.or(right.firstPos)
            lastPos.or(left.lastPos)
            lastPos.or(right.lastPos)
        }
    }

    private class RepeatStarNode(val child: PosNode, words: Int) : PosNode {
        override val nullable: Boolean = true
        override val firstPos: IntBitSet = IntBitSet(words)
        override val lastPos: IntBitSet = IntBitSet(words)

        override fun computeProps(follow: Array<IntBitSet>, words: Int) {
            child.computeProps(follow, words)
            firstPos.or(child.firstPos)
            lastPos.or(child.lastPos)
            lastPos.forEach { p -> follow[p].or(firstPos) }
        }
    }

    private class RepeatPlusNode(val child: PosNode, words: Int) : PosNode {
        override var nullable: Boolean = false
        override val firstPos: IntBitSet = IntBitSet(words)
        override val lastPos: IntBitSet = IntBitSet(words)

        override fun computeProps(follow: Array<IntBitSet>, words: Int) {
            child.computeProps(follow, words)
            nullable = child.nullable
            firstPos.or(child.firstPos)
            lastPos.or(child.lastPos)
            lastPos.forEach { p -> follow[p].or(firstPos) }
        }
    }

    private class RepeatOptNode(val child: PosNode, words: Int) : PosNode {
        override val nullable: Boolean = true
        override val firstPos: IntBitSet = IntBitSet(words)
        override val lastPos: IntBitSet = IntBitSet(words)

        override fun computeProps(follow: Array<IntBitSet>, words: Int) {
            child.computeProps(follow, words)
            firstPos.or(child.firstPos)
            lastPos.or(child.lastPos)
        }
    }

    private class IntBitSet(val wordsCount: Int) {
        val words = LongArray(wordsCount)

        fun set(bit: Int) {
            words[bit ushr 6] = words[bit ushr 6] or (1L shl (bit and 63))
        }

        fun contains(bit: Int): Boolean =
            ((words[bit ushr 6] ushr (bit and 63)) and 1L) != 0L

        fun or(other: IntBitSet) {
            for (i in 0 until wordsCount) {
                words[i] = words[i] or other.words[i]
            }
        }

        fun copy(): IntBitSet = IntBitSet(wordsCount).also { other ->
            words.copyInto(other.words)
        }

        fun isEmpty(): Boolean {
            for (w in words) if (w != 0L) return false
            return true
        }

        inline fun forEach(block: (Int) -> Unit) {
            for (wIdx in 0 until wordsCount) {
                var w = words[wIdx]
                while (w != 0L) {
                    val tz = w.countTrailingZeroBits()
                    block((wIdx shl 6) + tz)
                    w = w and (w - 1L)
                }
            }
        }

        override fun equals(other: Any?): Boolean =
            other is IntBitSet && words.contentEquals(other.words)

        override fun hashCode(): Int = words.contentHashCode()
    }

    private class SignatureKey(val words: IntArray) {
        override fun equals(other: Any?): Boolean =
            other is SignatureKey && words.contentEquals(other.words)

        override fun hashCode(): Int = words.contentHashCode()
    }

    internal class CompiledRbbiDfa(
        val rangeStarts: IntArray,
        val rangeCats: IntArray,
        val numCats: Int,
        val transitions: IntArray,      // state * numCats + cat -> nextState (0 = dead)
        val acceptStatus: IntArray,     // state -> max rule status, or -1 if non-accepting
        val lookAheadRuleMask: IntArray, // optional per-state lookahead flags (empty if unused)
        val endRulesByState: Array<IntArray>, // per-state (ruleId, status) pairs when lookahead is active
        val hasLookAhead: Boolean,
        val dictionarySet: UnicodeSet?,
    ) {
        fun charClass(cp: Int): Int {
            var lo = 0
            var hi = rangeStarts.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val s = rangeStarts[mid]
                when {
                    cp < s -> hi = mid - 1
                    cp > s -> lo = mid + 1
                    else -> return rangeCats[mid]
                }
            }
            return rangeCats[(lo - 1).coerceAtLeast(0)]
        }
    }

    fun compile(rules: String): RuleBasedBreakIterator {
        val statements = splitStatements(rules)
        val setVariables = LinkedHashMap<String, UnicodeSet.SetData>()
        val exprVariables = LinkedHashMap<String, RegexAst>()
        val forwardRules = ArrayList<ParsedRule>()

        var chain = false
        var quotedLiteralsOnly = false
        var section = Section.FORWARD

        for (rawStmt in statements) {
            val stmt = rawStmt.trimRuleWs()
            if (stmt.isEmpty()) continue
            if (stmt.startsWith("!!")) {
                when (stmt.substring(2).trimRuleWs()) {
                    "chain" -> chain = true
                    "quoted_literals_only" -> quotedLiteralsOnly = true
                    "forward" -> section = Section.FORWARD
                    "reverse", "safe_forward", "safe_reverse" -> section = Section.OTHER
                    "lookAheadHardBreak", "LBCMNoChain", "bof", "no_chain" -> Unit
                }
                continue
            }

            if (stmt.startsWith("$") && findTopLevelAssignment(stmt) > 0) {
                val eq = findTopLevelAssignment(stmt)
                val varName = stmt.substring(1, eq).trimRuleWs()
                require(varName.isNotEmpty()) { "Empty variable name in RBBI statement: \"$stmt\"" }
                val rhs = stmt.substring(eq + 1).trimRuleWs()
                if (isCompleteUnicodeSet(rhs)) {
                    val parsedSet = UnicodeSet.parse(rhs, setVariables, allowStrings = true)
                    setVariables[varName] = parsedSet.toData()
                    exprVariables[varName] = SetAst(parsedSet)
                } else {
                    val (ast, _, _) = ExprParser(rhs, exprVariables, quotedLiteralsOnly = false, isRuleTopLevel = false).parse()
                    require(ast != null) { "Empty variable expression for \"\$$varName\" in RBBI rules" }
                    exprVariables[varName] = ast
                    extractPureSetUnion(ast)?.let { setData ->
                        setVariables[varName] = setData
                    }
                }
                continue
            }

            if (section != Section.FORWARD) continue

            val parsed = parseRuleStatement(stmt, exprVariables, quotedLiteralsOnly)
            if (parsed != null) {
                forwardRules.add(parsed)
            }
        }

        val dfa = buildDfa(forwardRules, chain, setVariables["dictionary"]?.let { UnicodeSet.fromRanges(it.ranges, it.strings) })
        return CompiledRuleBasedBreakIterator(dfa)
    }

    private fun parseRuleStatement(
        stmt: String,
        exprVariables: Map<String, RegexAst>,
        quotedLiteralsOnly: Boolean,
    ): ParsedRule? {
        val (ast, chainIn, explicitStatus) = ExprParser(
            stmt,
            exprVariables,
            quotedLiteralsOnly = quotedLiteralsOnly,
            isRuleTopLevel = true,
        ).parse()
        return ast?.let { ParsedRule(it, chainIn, explicitStatus) }
    }

    private fun buildDfa(
        rules: List<ParsedRule>,
        chain: Boolean,
        dictionarySet: UnicodeSet?,
    ): CompiledRbbiDfa {
        if (rules.isEmpty()) {
            return CompiledRbbiDfa(
                rangeStarts = intArrayOf(0),
                rangeCats = intArrayOf(0),
                numCats = 1,
                transitions = intArrayOf(0, 0),
                acceptStatus = intArrayOf(-1, -1),
                lookAheadRuleMask = IntArray(0),
                endRulesByState = emptyArray(),
                hasLookAhead = false,
                dictionarySet = dictionarySet,
            )
        }

        // 1. Collect unique code point sets across all ASTs and detect if lookahead `/` is used
        val uniqueSetList = ArrayList<UnicodeSet>()
        val uniqueSetIndex = HashMap<UnicodeSet, Int>()
        var hasLookAhead = false

        fun collectSets(node: RegexAst) {
            when (node) {
                is SetAst -> {
                    val existing = uniqueSetIndex[node.set]
                    if (existing == null) {
                        uniqueSetIndex[node.set] = uniqueSetList.size
                        uniqueSetList.add(node.set)
                    }
                }
                is LookAheadAst -> hasLookAhead = true
                is ConcatAst -> { collectSets(node.left); collectSets(node.right) }
                is OrAst -> { collectSets(node.left); collectSets(node.right) }
                is StarAst -> collectSets(node.child)
                is PlusAst -> collectSets(node.child)
                is OptAst -> collectSets(node.child)
                is TagAst -> Unit
            }
        }
        for (r in rules) collectSets(r.root)

        // 2. Partition 0..0x10FFFF into equivalence classes over uniqueSetList
        val (rangeStarts, rangeCats, catSets, numCats) = partitionEquivalenceClasses(uniqueSetList)

        // Precompute which equivalence classes belong to each unique UnicodeSet (and string expansions)
        val setCatIds = Array(uniqueSetList.size) { uIdx ->
            val uSet = uniqueSetList[uIdx]
            val matches = ArrayList<Int>()
            for (c in 0 until numCats) {
                if (uIdx in catSets[c]) matches.add(c)
            }
            matches.toIntArray()
        }

        // 3. Assign concrete leaf positions for every rule AST
        // First pass counts total positions needed so BitSets have exact size
        var posCounter = 0
        val ruleEndPosIds = IntArray(rules.size) { -1 }

        fun countPositions(ast: RegexAst): Int = when (ast) {
            is SetAst -> {
                var c = setCatIds[uniqueSetIndex.getValue(ast.set)].size
                for (str in ast.set.strings()) {
                    var i = 0
                    while (i < str.length) {
                        val cp = Normalizer2.codePointAt(str, i)
                        i += Normalizer2.charCount(cp)
                        c++
                    }
                }
                maxOf(1, c)
            }
            is TagAst -> 1
            is LookAheadAst -> 1
            is ConcatAst -> countPositions(ast.left) + countPositions(ast.right)
            is OrAst -> countPositions(ast.left) + countPositions(ast.right)
            is StarAst -> countPositions(ast.child)
            is PlusAst -> countPositions(ast.child)
            is OptAst -> countPositions(ast.child)
        }

        // Over-estimate slightly when rules have inline tags or EndMarks (1 EndMark per rule + 1 extra if needed)
        var totalPositions = 0
        for (r in rules) {
            totalPositions += countPositions(r.root) + 2
        }
        val words = maxOf(1, (totalPositions + 63) / 64)
        val allLeaves = ArrayList<LeafNode>(totalPositions)
        val ruleRoots = ArrayList<PosNode>(rules.size)

        fun catIdForCp(cp: Int): Int {
            var lo = 0
            var hi = rangeStarts.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val s = rangeStarts[mid]
                when {
                    cp < s -> hi = mid - 1
                    cp > s -> lo = mid + 1
                    else -> return rangeCats[mid]
                }
            }
            return rangeCats[(lo - 1).coerceAtLeast(0)]
        }

        fun instantiate(ast: RegexAst, ruleId: Int): PosNode = when (ast) {
            is SetAst -> {
                val cats = setCatIds[uniqueSetIndex.getValue(ast.set)]
                var acc: PosNode? = null
                if (cats.isNotEmpty()) {
                    var catsOr: PosNode = LeafNode(posCounter++, cats[0], words = words).also { allLeaves.add(it) }
                    for (i in 1 until cats.size) {
                        val nextLeaf = LeafNode(posCounter++, cats[i], words = words).also { allLeaves.add(it) }
                        catsOr = AltNode(catsOr, nextLeaf, words)
                    }
                    acc = catsOr
                }
                for (str in ast.set.strings()) {
                    var i = 0
                    var strNode: PosNode? = null
                    while (i < str.length) {
                        val cp = Normalizer2.codePointAt(str, i)
                        i += Normalizer2.charCount(cp)
                        val leaf = LeafNode(posCounter++, catIdForCp(cp), words = words).also { allLeaves.add(it) }
                        strNode = if (strNode == null) leaf else SeqNode(strNode, leaf, words)
                    }
                    if (strNode != null) {
                        acc = if (acc == null) strNode else AltNode(acc, strNode, words)
                    }
                }
                acc ?: EmptyNode(words)
            }
            is TagAst -> EmptyNode(words)
            is LookAheadAst -> LeafNode(
                posId = posCounter++,
                catId = -1,
                isLookAheadMark = true,
                lookAheadRuleId = ruleId,
                words = words,
            ).also { allLeaves.add(it) }
            is ConcatAst -> SeqNode(instantiate(ast.left, ruleId), instantiate(ast.right, ruleId), words)
            is OrAst -> AltNode(instantiate(ast.left, ruleId), instantiate(ast.right, ruleId), words)
            is StarAst -> RepeatStarNode(instantiate(ast.child, ruleId), words)
            is PlusAst -> RepeatPlusNode(instantiate(ast.child, ruleId), words)
            is OptAst -> RepeatOptNode(instantiate(ast.child, ruleId), words)
        }

        val follow = Array(totalPositions) { IntBitSet(words) }
        val posCountActual: Int
        for (ruleIdx in rules.indices) {
            val r = rules[ruleIdx]
            val bodyNode = instantiate(r.root, ruleIdx)
            val endLeaf = LeafNode(
                posId = posCounter++,
                catId = -1,
                isEndMark = true,
                endStatus = r.explicitStatus ?: findLastTag(r.root) ?: 0,
                endRuleId = ruleIdx,
                words = words,
            ).also { allLeaves.add(it) }
            ruleEndPosIds[ruleIdx] = endLeaf.posId
            val root = SeqNode(bodyNode, endLeaf, words)
            root.computeProps(follow, words)
            ruleRoots.add(root)
        }
        posCountActual = posCounter

        // 4. Bypass zero-width LookAheadMark in followPos and firstPos while tagging states where LookAheadMark sits
        // Because LookAheadMark has catId == -1 and does NOT consume an input char, propagate its first/follow through
        val lookAheadPosMask = IntArray(posCountActual) { -1 }
        if (hasLookAhead) {
            for (leaf in allLeaves) {
                if (leaf.isLookAheadMark) lookAheadPosMask[leaf.posId] = leaf.lookAheadRuleId
            }
            // Transitive closure across nullable LookAheadMark positions in followPos and ruleRoots
            for (p in 0 until posCountActual) {
                var changed = true
                while (changed) {
                    changed = false
                    val snapshot = follow[p].copy()
                    snapshot.forEach { target ->
                        if (target < posCountActual && allLeaves[target].isLookAheadMark) {
                            follow[target].forEach { afterLa ->
                                if (!follow[p].contains(afterLa)) {
                                    follow[p].set(afterLa)
                                    changed = true
                                }
                            }
                        }
                    }
                }
            }
            for (root in ruleRoots) {
                var changed = true
                while (changed) {
                    changed = false
                    val snapshot = root.firstPos.copy()
                    snapshot.forEach { target ->
                        if (allLeaves[target].isLookAheadMark) {
                            follow[target].forEach { afterLa ->
                                if (!root.firstPos.contains(afterLa)) {
                                    root.firstPos.set(afterLa)
                                    changed = true
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Apply `!!chain;` chaining using ICU4J's calcChainedFollowPos semantics
        if (chain) {
            val origFollow = Array(posCountActual) { i -> follow[i].copy() }
            val chainInFirstPos = IntBitSet(words)
            for (ruleIdx in rules.indices) {
                if (rules[ruleIdx].chainIn) {
                    chainInFirstPos.or(ruleRoots[ruleIdx].firstPos)
                }
            }
            val chainLeavesByCat = Array(numCats) { ArrayList<Int>() }
            chainInFirstPos.forEach { q ->
                val leaf = allLeaves[q]
                if (leaf.catId >= 0) chainLeavesByCat[leaf.catId].add(q)
            }
            for (p in 0 until posCountActual) {
                val leafP = allLeaves[p]
                if (leafP.catId < 0) continue
                var reachesEnd = false
                origFollow[p].forEach { f ->
                    if (allLeaves[f].isEndMark) reachesEnd = true
                }
                if (!reachesEnd) continue
                for (q in chainLeavesByCat[leafP.catId]) {
                    follow[p].or(origFollow[q])
                }
            }
        }

        // 6. Subset construction from S0 = union(rule.firstPos)
        val startSet = IntBitSet(words)
        for (root in ruleRoots) startSet.or(root.firstPos)

        val stateMap = HashMap<IntBitSet, Int>()
        val states = ArrayList<IntBitSet>()
        // State 0 is dead state (empty set)
        states.add(IntBitSet(words))
        stateMap[states[0]] = 0
        // State 1 is start state
        states.add(startSet)
        stateMap[startSet] = 1

        val transRows = ArrayList<IntArray>()
        transRows.add(IntArray(numCats)) // dead row -> all 0

        var sIdx = 1
        val nextSet = IntBitSet(words)
        val byCat = Array(numCats) { IntBitSet(words) }

        while (sIdx < states.size) {
            val curSet = states[sIdx]
            for (c in 0 until numCats) {
                // Zero-out reuse buffer
                byCat[c].words.fill(0L)
            }
            curSet.forEach { p ->
                val leaf = allLeaves[p]
                if (leaf.catId >= 0) {
                    byCat[leaf.catId].or(follow[p])
                }
            }
            val row = IntArray(numCats)
            for (c in 0 until numCats) {
                val target = byCat[c]
                if (target.isEmpty()) {
                    row[c] = 0
                } else {
                    val existingId = stateMap[target]
                    if (existingId != null) {
                        row[c] = existingId
                    } else {
                        val newId = states.size
                        val copy = target.copy()
                        states.add(copy)
                        stateMap[copy] = newId
                        row[c] = newId
                    }
                }
            }
            transRows.add(row)
            sIdx++
        }

        val numStates = states.size
        val flatTransitions = IntArray(numStates * numCats)
        for (s in 0 until numStates) {
            transRows[s].copyInto(flatTransitions, s * numCats)
        }

        val acceptStatus = IntArray(numStates) { -1 }
        val laMask = if (hasLookAhead) IntArray(numStates) else IntArray(0)
        val endRulesByState = if (hasLookAhead) Array(numStates) { IntArray(0) } else emptyArray()

        for (s in 0 until numStates) {
            var bestStatus = -1
            val endList = if (hasLookAhead) ArrayList<Int>() else null
            var laBits = 0
            states[s].forEach { p ->
                val leaf = allLeaves[p]
                if (leaf.isEndMark) {
                    if (leaf.endStatus > bestStatus) bestStatus = leaf.endStatus
                    endList?.add(leaf.endRuleId)
                    endList?.add(leaf.endStatus)
                }
                if (hasLookAhead && leaf.isLookAheadMark) {
                    if (leaf.lookAheadRuleId < 31) laBits = laBits or (1 shl leaf.lookAheadRuleId)
                }
            }
            acceptStatus[s] = bestStatus
            if (hasLookAhead) {
                laMask[s] = laBits
                endRulesByState[s] = endList!!.toIntArray()
            }
        }

        return CompiledRbbiDfa(
            rangeStarts = rangeStarts,
            rangeCats = rangeCats,
            numCats = numCats,
            transitions = flatTransitions,
            acceptStatus = acceptStatus,
            lookAheadRuleMask = laMask,
            endRulesByState = endRulesByState,
            hasLookAhead = hasLookAhead,
            dictionarySet = dictionarySet,
        )
    }

    private data class PartitionResult(
        val rangeStarts: IntArray,
        val rangeCats: IntArray,
        val catSets: Array<Set<Int>>,
        val numCats: Int,
    )

    private fun partitionEquivalenceClasses(sets: List<UnicodeSet>): PartitionResult {
        val boundarySet = HashSet<Int>()
        boundarySet.add(0)
        boundarySet.add(0x110000)

        // Event sweep across [0, 0x110000)
        val events = ArrayList<Triple<Int, Int, Int>>() // (cp, setIdx, +1/-1)
        for (uIdx in sets.indices) {
            val ranges = sets[uIdx].toRanges()
            var i = 0
            while (i < ranges.size) {
                val lo = ranges[i]
                val hiNext = ranges[i + 1] + 1
                boundarySet.add(lo)
                boundarySet.add(hiNext)
                events.add(Triple(lo, uIdx, 1))
                events.add(Triple(hiNext, uIdx, -1))
                i += 2
            }
        }
        events.sortBy { it.first }
        val sortedBounds = boundarySet.toIntArray().also { it.sort() }

        val sigWords = maxOf(1, (sets.size + 31) / 32)
        val activeMask = IntArray(sigWords)
        val sigToCat = HashMap<SignatureKey, Int>()
        val catSetsList = ArrayList<Set<Int>>()
        val starts = ArrayList<Int>(sortedBounds.size)
        val cats = ArrayList<Int>(sortedBounds.size)

        var evIdx = 0
        for (bIdx in 0 until sortedBounds.size - 1) {
            val start = sortedBounds[bIdx]
            while (evIdx < events.size && events[evIdx].first == start) {
                val (_, uIdx, delta) = events[evIdx++]
                val w = uIdx ushr 5
                val bit = 1 shl (uIdx and 31)
                if (delta > 0) activeMask[w] = activeMask[w] or bit
                else activeMask[w] = activeMask[w] and bit.inv()
            }
            val key = SignatureKey(activeMask.copyOf())
            var cat = sigToCat[key]
            if (cat == null) {
                cat = catSetsList.size
                sigToCat[key] = cat
                val memberSet = HashSet<Int>()
                for (uIdx in sets.indices) {
                    if ((activeMask[uIdx ushr 5] ushr (uIdx and 31)) and 1 != 0) {
                        memberSet.add(uIdx)
                    }
                }
                catSetsList.add(memberSet)
            }
            if (cats.isNotEmpty() && cats.last() == cat) {
                // Coalesce adjacent spans sharing identical equivalence class
            } else {
                starts.add(start)
                cats.add(cat)
            }
        }

        return PartitionResult(
            rangeStarts = starts.toIntArray(),
            rangeCats = cats.toIntArray(),
            catSets = catSetsList.toTypedArray(),
            numCats = catSetsList.size,
        )
    }

    private fun findLastTag(ast: RegexAst): Int? = when (ast) {
        is TagAst -> ast.tag
        is ConcatAst -> findLastTag(ast.right) ?: findLastTag(ast.left)
        else -> null
    }

    private fun extractPureSetUnion(ast: RegexAst): UnicodeSet.SetData? {
        return when (ast) {
            is SetAst -> ast.set.toData()
            is OrAst -> {
                val l = extractPureSetUnion(ast.left) ?: return null
                val r = extractPureSetUnion(ast.right) ?: return null
                val mergedRanges = UnicodeSet.union(l.ranges, r.ranges)
                val mergedStrings = (l.strings + r.strings).distinct().sortedWith(
                    compareByDescending<String> { it.length }.thenBy { it },
                )
                UnicodeSet.SetData(mergedRanges, mergedStrings)
            }
            else -> null
        }
    }

    private class ExprParser(
        val s: String,
        val variables: Map<String, RegexAst>,
        val quotedLiteralsOnly: Boolean,
        val isRuleTopLevel: Boolean,
    ) {
        var pos = 0

        fun parse(): Triple<RegexAst?, Boolean, Int?> {
            var chainIn = true
            skipWs()
            if (isRuleTopLevel && pos < s.length && s[pos] == '^') {
                chainIn = false
                pos++
            }
            val expr = parseOr()
            skipWs()
            var explicitStatus: Int? = null
            if (isRuleTopLevel && pos < s.length && s[pos] == '{') {
                explicitStatus = parseStatusTag()
                skipWs()
            }
            require(pos == s.length) {
                "Unexpected trailing syntax near index $pos ('${s.substring(pos)}') in RBBI rule: \"$s\""
            }
            return Triple(expr, chainIn, explicitStatus)
        }

        private fun parseOr(): RegexAst? {
            var left = parseConcat() ?: return null
            while (true) {
                skipWs()
                if (pos < s.length && s[pos] == '|') {
                    pos++
                    val right = parseConcat()
                        ?: throw IllegalArgumentException("Missing right-hand branch after '|' in RBBI rule: \"$s\"")
                    left = OrAst(left, right)
                } else {
                    break
                }
            }
            return left
        }

        private fun parseConcat(): RegexAst? {
            var acc: RegexAst? = null
            while (true) {
                skipWs()
                if (pos >= s.length) break
                val c = s[pos]
                if (c == ')' || c == '|') break
                if (c == '{' && isRuleTopLevel && looksLikeTrailingTag()) break
                val atom = if (c == '/') {
                    pos++
                    LookAheadAst
                } else if (c == '{') {
                    TagAst(parseStatusTag())
                } else {
                    val base = parseAtom() ?: break
                    maybeQuantify(base)
                }
                acc = if (acc == null) atom else ConcatAst(acc, atom)
            }
            return acc
        }

        private fun looksLikeTrailingTag(): Boolean {
            val close = s.indexOf('}', pos + 1)
            if (close < 0) return false
            var k = close + 1
            while (k < s.length && isRuleWs(s[k])) k++
            return k == s.length
        }

        private fun parseAtom(): RegexAst? {
            skipWs()
            if (pos >= s.length) return null
            return when (val c = s[pos]) {
                '[' -> {
                    val end = TransliteratorIDParser.skipUnicodeSet(s, pos)
                    val pat = s.substring(pos, end)
                    pos = end
                    SetAst(UnicodeSet.parse(pat, toSetVars(), allowStrings = true))
                }
                '(' -> {
                    pos++
                    val inner = parseOr()
                        ?: throw IllegalArgumentException("Empty group '()' in RBBI rule: \"$s\"")
                    skipWs()
                    require(pos < s.length && s[pos] == ')') { "Unclosed '(' in RBBI rule: \"$s\"" }
                    pos++
                    inner
                }
                '.' -> {
                    pos++
                    SetAst(UnicodeSet.fromRanges(intArrayOf(0, 0x10FFFF)))
                }
                '$' -> parseVariableRef()
                '\'' -> {
                    val txt = parseQuoted()
                    stringToAst(txt)
                }
                '\\' -> {
                    if (pos + 1 < s.length && (s[pos + 1] == 'p' || s[pos + 1] == 'P') && pos + 2 < s.length && s[pos + 2] == '{') {
                        val close = s.indexOf('}', pos + 3)
                        require(close >= 0) { "Unterminated \\p{...} in RBBI rule: \"$s\"" }
                        val pat = s.substring(pos, close + 1)
                        pos = close + 1
                        SetAst(UnicodeSet.parse(pat, toSetVars(), allowStrings = true))
                    } else {
                        val cp = parseEscape()
                        SetAst(UnicodeSet.fromRanges(intArrayOf(cp, cp)))
                    }
                }
                '*', '+', '?', ')', '|', '}' -> {
                    throw IllegalArgumentException("Unexpected operator '$c' at index $pos in RBBI rule: \"$s\"")
                }
                else -> {
                    require(!quotedLiteralsOnly) {
                        "Unquoted literal '$c' at index $pos under !!quoted_literals_only; in RBBI rule: \"$s\""
                    }
                    val cp = Normalizer2.codePointAt(s, pos)
                    pos += Normalizer2.charCount(cp)
                    SetAst(UnicodeSet.fromRanges(intArrayOf(cp, cp)))
                }
            }
        }

        private fun maybeQuantify(base: RegexAst): RegexAst {
            var cur = base
            while (true) {
                skipWs()
                if (pos >= s.length) break
                cur = when (s[pos]) {
                    '*' -> { pos++; StarAst(cur) }
                    '+' -> { pos++; PlusAst(cur) }
                    '?' -> { pos++; OptAst(cur) }
                    else -> return cur
                }
            }
            return cur
        }

        private fun parseVariableRef(): RegexAst {
            val start = pos + 1
            var end = start
            while (end < s.length && (s[end].isLetterOrDigit() || s[end] == '_')) end++
            while (end > start) {
                val cand = s.substring(start, end)
                variables[cand]?.let { ast ->
                    pos = end
                    return ast.cloneAst()
                }
                end--
            }
            throw IllegalArgumentException("Undefined RBBI variable near index $pos in rule: \"$s\"")
        }

        private fun parseStatusTag(): Int {
            pos++ // skip '{'
            skipWs()
            val numStart = pos
            while (pos < s.length && s[pos].isDigit()) pos++
            require(pos > numStart) { "Expected integer status inside '{...}' at index $numStart in \"$s\"" }
            val value = s.substring(numStart, pos).toInt()
            skipWs()
            require(pos < s.length && s[pos] == '}') { "Unclosed '{...}' status tag in RBBI rule: \"$s\"" }
            pos++
            return value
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
            throw IllegalArgumentException("Unterminated quoted literal in RBBI rule: \"$s\"")
        }

        private fun parseEscape(): Int {
            pos++ // skip '\'
            require(pos < s.length) { "Dangling '\\' in RBBI rule: \"$s\"" }
            return when (val e = s[pos++]) {
                'u' -> hex(4)
                'U' -> hex(8)
                'x' -> if (pos < s.length && s[pos] == '{') {
                    val close = s.indexOf('}', pos)
                    require(close > pos + 1) { "Invalid \\x{...} escape in RBBI rule: \"$s\"" }
                    s.substring(pos + 1, close).toInt(16).also { pos = close + 1 }
                } else {
                    hex(2)
                }
                'n' -> '\n'.code
                'r' -> '\r'.code
                't' -> '\t'.code
                'N' -> {
                    require(pos < s.length && s[pos] == '{') { "Expected '{' after \\N in RBBI rule: \"$s\"" }
                    val close = s.indexOf('}', pos + 1)
                    require(close > pos + 1) { "Unterminated \\N{...} in RBBI rule: \"$s\"" }
                    val name = s.substring(pos + 1, close)
                    pos = close + 1
                    val src = ICUTransliterators.currentSource()
                        ?: throw UnsupportedOperationException(
                            "Unicode \\N{...} character names require kucene-analysis-icu-translit: \"$s\"",
                        )
                    val cp = src.codePointForName(name)
                    require(cp >= 0) { "Unknown Unicode character name \"$name\" in RBBI rule: \"$s\"" }
                    cp
                }
                else -> Normalizer2.codePointAt(s, pos - 1).also { pos += Normalizer2.charCount(it) - 1 }
            }
        }

        private fun hex(digits: Int): Int {
            require(pos + digits <= s.length) { "Short hex escape in RBBI rule: \"$s\"" }
            return s.substring(pos, pos + digits).toInt(16).also { pos += digits }
        }

        private fun stringToAst(txt: String): RegexAst {
            require(txt.isNotEmpty()) { "Empty string literal in RBBI rule: \"$s\"" }
            var i = 0
            var acc: RegexAst? = null
            while (i < txt.length) {
                val cp = Normalizer2.codePointAt(txt, i)
                i += Normalizer2.charCount(cp)
                val leaf = SetAst(UnicodeSet.fromRanges(intArrayOf(cp, cp)))
                acc = if (acc == null) leaf else ConcatAst(acc, leaf)
            }
            return acc!!
        }

        private fun toSetVars(): Map<String, UnicodeSet.SetData> {
            val out = HashMap<String, UnicodeSet.SetData>(variables.size * 2)
            for ((k, v) in variables) {
                extractPureSetUnion(v)?.let { out[k] = it }
            }
            return out
        }

        private fun skipWs() {
            while (pos < s.length && isRuleWs(s[pos])) pos++
        }
    }

    private fun isCompleteUnicodeSet(rhs: String): Boolean {
        val m = TransliteratorIDParser.tryParseFilterAt(rhs, 0) ?: return false
        return rhs.substring(m.second).isRuleBlank()
    }

    private fun findTopLevelAssignment(stmt: String): Int {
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
                '=' -> return i
                else -> i++
            }
        }
        return -1
    }

    private fun splitStatements(rules: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < rules.length) {
            val c = rules[i]
            when (c) {
                '#' -> {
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
                    if (i < rules.length) cur.append(rules[i++])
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
                else -> {
                    cur.append(c)
                    i++
                }
            }
        }
        if (!cur.toString().isRuleBlank()) out.add(cur.toString())
        return out
    }

    private fun isRuleWs(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\n' || c == '\r' ||
            c == '\u000B' || c == '\u000C' || c == '\u0085' ||
            c == '\u200E' || c == '\u200F' || c == '\u2028' || c == '\u2029'

    private fun String.trimRuleWs(): String {
        var s = 0
        var e = length
        while (s < e && isRuleWs(this[s])) s++
        while (e > s && isRuleWs(this[e - 1])) e--
        return substring(s, e)
    }

    private fun String.isRuleBlank(): Boolean {
        for (i in 0 until length) {
            if (!isRuleWs(this[i])) return false
        }
        return true
    }

    /** Runtime [RuleBasedBreakIterator] executing a compiled RBBI DFA table. */
    internal class CompiledRuleBasedBreakIterator(
        private val dfa: CompiledRbbiDfa,
    ) : RuleBasedBreakIterator() {
        private var text: CharArray = CharArray(0)
        private var start: Int = 0
        private var limit: Int = 0
        private var cur: Int = 0
        private var status: Int = WORD_NONE

        private val dictBreaks = DictionaryBreakEngine.DequeI()
        private var dictPos: Int = -1
        private var dictStatus: Int = WORD_NONE
        private var lookAheadPositions = IntArray(32) { -1 }

        override fun setText(text: CharArray, start: Int, length: Int) {
            this.text = text
            this.start = start
            this.limit = start + length
            this.cur = start
            this.status = WORD_NONE
            this.dictBreaks.removeAllElements()
            this.dictPos = -1
            this.dictStatus = WORD_NONE
        }

        override fun current(): Int = if (cur == DONE) DONE else cur - start

        override fun getRuleStatus(): Int = status

        override fun clone(): RuleBasedBreakIterator = CompiledRuleBasedBreakIterator(dfa)

        override fun next(): Int {
            if (dictPos in 0 until dictBreaks.size) {
                val rel = dictBreaks.elementAt(dictPos++)
                cur = start + rel
                status = dictStatus
                if (dictPos >= dictBreaks.size) {
                    dictBreaks.removeAllElements()
                    dictPos = -1
                }
                return rel
            }
            if (cur == DONE || cur >= limit) {
                cur = DONE
                return DONE
            }

            val spanStart = cur - start
            var state = 1
            var p = cur
            var lastAcceptPos = -1
            var lastAcceptStatus = WORD_NONE
            if (dfa.hasLookAhead) lookAheadPositions.fill(-1)

            val numCats = dfa.numCats
            while (p < limit && state != 0) {
                val cp = utf16CodePointAt(text, p, limit)
                val cat = dfa.charClass(cp)
                state = dfa.transitions[state * numCats + cat]
                if (state == 0) break
                p += utf16CharCount(cp)

                if (dfa.hasLookAhead) {
                    var laMask = dfa.lookAheadRuleMask[state]
                    while (laMask != 0) {
                        val bit = laMask.countTrailingZeroBits()
                        lookAheadPositions[bit] = p
                        laMask = laMask and (laMask - 1)
                    }
                }

                val st = dfa.acceptStatus[state]
                if (st >= 0) {
                    var resolvedPos = p
                    if (dfa.hasLookAhead) {
                        val endRules = dfa.endRulesByState[state]
                        var idx = 0
                        while (idx < endRules.size) {
                            val ruleId = endRules[idx]
                            val ruleSt = endRules[idx + 1]
                            if (ruleSt == st && ruleId in lookAheadPositions.indices && lookAheadPositions[ruleId] >= 0) {
                                resolvedPos = lookAheadPositions[ruleId]
                                break
                            }
                            idx += 2
                        }
                    }
                    lastAcceptPos = resolvedPos
                    lastAcceptStatus = st
                }
            }

            val spanEnd: Int
            val tokStatus: Int
            if (lastAcceptPos > cur) {
                spanEnd = lastAcceptPos - start
                tokStatus = lastAcceptStatus
            } else {
                val cp0 = utf16CodePointAt(text, cur, limit)
                spanEnd = (cur + utf16CharCount(cp0)) - start
                tokStatus = WORD_NONE
            }

            val dictSet = dfa.dictionarySet
            if (dictSet != null && spanEnd > spanStart) {
                var check = start + spanStart
                val absEnd = start + spanEnd
                var hasDict = false
                while (check < absEnd) {
                    val cp = utf16CodePointAt(text, check, absEnd)
                    if (dictSet.contains(cp)) {
                        hasDict = true
                        break
                    }
                    check += utf16CharCount(cp)
                }
                if (hasDict && DictionaryBreakHelper.tryPopulateDictionary(
                        text = text,
                        start = start,
                        limit = limit,
                        spanStart = spanStart,
                        spanEnd = spanEnd,
                        cjkWords = dictSet.contains('日'.code),
                        dictBreaks = dictBreaks,
                    )
                ) {
                    val firstBreak = dictBreaks.elementAt(1)
                    cur = start + firstBreak
                    status = tokStatus
                    dictStatus = tokStatus
                    dictPos = 2
                    if (dictPos >= dictBreaks.size) {
                        dictBreaks.removeAllElements()
                        dictPos = -1
                    }
                    return firstBreak
                }
            }

            cur = start + spanEnd
            status = tokStatus
            return spanEnd
        }
    }
}
