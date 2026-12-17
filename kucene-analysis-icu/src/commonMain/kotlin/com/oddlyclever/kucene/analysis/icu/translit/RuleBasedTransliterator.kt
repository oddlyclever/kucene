package com.oddlyclever.kucene.analysis.icu.translit

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.UnicodeSet
import com.oddlyclever.kucene.analysis.icu.internal.UnicodePropertySupport

internal class MatchState(segmentCount: Int) {
    val segStarts = IntArray(segmentCount + 1) { -1 }
    val segEnds = IntArray(segmentCount + 1) { -1 }

    fun snapshot(): IntArray = segStarts + segEnds

    fun restore(snap: IntArray) {
        val half = snap.size / 2
        snap.copyInto(segStarts, 0, 0, half)
        snap.copyInto(segEnds, 0, half, snap.size)
    }
}

internal sealed interface MatcherNode {
    fun addStarterRanges(out: MutableList<Int>)
}

internal class LiteralNode(val text: String) : MatcherNode {
    override fun addStarterRanges(out: MutableList<Int>) {
        if (text.isNotEmpty()) {
            val cp = Normalizer2.codePointAt(text, 0)
            out.add(cp)
            out.add(cp)
        }
    }
}

internal class UnicodeSetNode(val set: UnicodeSet) : MatcherNode {
    override fun addStarterRanges(out: MutableList<Int>) {
        val r = set.toRanges()
        var i = 0
        while (i < r.size) {
            out.add(r[i])
            out.add(r[i + 1])
            i += 2
        }
        for (s in set.strings()) {
            if (s.isNotEmpty()) {
                val cp = Normalizer2.codePointAt(s, 0)
                out.add(cp)
                out.add(cp)
            }
        }
    }
}

internal object DotNode : MatcherNode {
    override fun addStarterRanges(out: MutableList<Int>) {
        out.add(0)
        out.add(0x10FFFF)
    }

    fun matchesCp(cp: Int): Boolean =
        cp != 0x000A && cp != 0x000D && cp != 0x0085 && cp != 0x2028 && cp != 0x2029
}

internal class SegmentNode(val index: Int, val children: List<MatcherNode>) : MatcherNode {
    override fun addStarterRanges(out: MutableList<Int>) {
        for (child in children) {
            child.addStarterRanges(out)
            if (child !is QuantifierNode || child.minCount > 0) break
        }
    }
}

internal class SequenceNode(val children: List<MatcherNode>) : MatcherNode {
    override fun addStarterRanges(out: MutableList<Int>) {
        for (child in children) {
            child.addStarterRanges(out)
            if (child !is QuantifierNode || child.minCount > 0) break
        }
    }
}

internal class QuantifierNode(
    val inner: MatcherNode,
    val minCount: Int,
    val maxCount: Int,
) : MatcherNode {
    override fun addStarterRanges(out: MutableList<Int>) {
        inner.addStarterRanges(out)
    }
}

internal sealed interface ReplacerNode

internal class TextReplacerNode(val text: String) : ReplacerNode

internal class SegmentRefNode(val index: Int) : ReplacerNode

internal class FunctionReplacerNode(
    val translit: Transliterator,
    val args: List<ReplacerNode>,
) : ReplacerNode

internal object RuleMatcher {
    fun matches(
        nodes: List<MatcherNode>,
        nodeIdx: Int,
        text: Replaceable,
        pos: Int,
        limit: Int,
        state: MatchState,
        allowEther: Boolean = false,
        onMatch: (Int) -> Boolean,
    ): Boolean {
        if (nodeIdx >= nodes.size) return onMatch(pos)
        return when (val node = nodes[nodeIdx]) {
            is LiteralNode -> {
                val len = node.text.length
                if (pos + len > limit) return false
                for (i in 0 until len) {
                    if (text.charAt(pos + i) != node.text[i]) return false
                }
                matches(nodes, nodeIdx + 1, text, pos + len, limit, state, allowEther, onMatch)
            }
            is UnicodeSetNode -> {
                for (s in node.set.strings()) {
                    if (pos + s.length <= limit && regionMatches(text, pos, s)) {
                        if (matches(nodes, nodeIdx + 1, text, pos + s.length, limit, state, allowEther, onMatch)) {
                            return true
                        }
                    }
                }
                if (pos >= limit) {
                    return allowEther && node.set.contains(0xFFFF) &&
                        matches(nodes, nodeIdx + 1, text, pos, limit, state, allowEther, onMatch)
                }
                val cp = text.char32At(pos)
                if (!node.set.contains(cp)) return false
                matches(nodes, nodeIdx + 1, text, pos + Normalizer2.charCount(cp), limit, state, allowEther, onMatch)
            }
            is DotNode -> {
                if (pos >= limit) return false
                val cp = text.char32At(pos)
                if (!DotNode.matchesCp(cp)) return false
                matches(nodes, nodeIdx + 1, text, pos + Normalizer2.charCount(cp), limit, state, allowEther, onMatch)
            }
            is SegmentNode -> {
                val snap = state.snapshot()
                val startPos = pos
                val ok = matches(node.children, 0, text, startPos, limit, state, allowEther) { innerEnd ->
                    state.segStarts[node.index] = startPos
                    state.segEnds[node.index] = innerEnd
                    matches(nodes, nodeIdx + 1, text, innerEnd, limit, state, allowEther, onMatch)
                }
                if (!ok) state.restore(snap)
                ok
            }
            is SequenceNode -> {
                matches(node.children, 0, text, pos, limit, state, allowEther) { innerEnd ->
                    matches(nodes, nodeIdx + 1, text, innerEnd, limit, state, allowEther, onMatch)
                }
            }
            is QuantifierNode -> {
                val positions = ArrayList<Int>(4)
                positions.add(pos)
                val states = ArrayList<IntArray>(4)
                states.add(state.snapshot())
                var cur = pos
                while (positions.size - 1 < node.maxCount) {
                    var nextEnd = -1
                    val single = listOf(node.inner)
                    val snapBefore = state.snapshot()
                    val matched = matches(single, 0, text, cur, limit, state, allowEther) { endPos ->
                        if (endPos > cur || (allowEther && positions.size == 1 && endPos == cur)) {
                            nextEnd = endPos
                            true
                        } else {
                            false
                        }
                    }
                    if (!matched || nextEnd < cur) {
                        state.restore(snapBefore)
                        break
                    }
                    val etherOnlyMatch = nextEnd == cur
                    cur = nextEnd
                    positions.add(cur)
                    states.add(state.snapshot())
                    if (etherOnlyMatch) break
                }
                for (count in (positions.size - 1) downTo node.minCount) {
                    state.restore(states[count])
                    if (matches(nodes, nodeIdx + 1, text, positions[count], limit, state, allowEther, onMatch)) {
                        return true
                    }
                }
                state.restore(states[0])
                false
            }
        }
    }

    fun matchesBackward(
        nodes: List<MatcherNode>,
        nodeIdx: Int,
        text: Replaceable,
        pos: Int,
        contextStart: Int,
        state: MatchState,
        allowEther: Boolean = false,
        onMatch: (Int) -> Boolean,
    ): Boolean {
        if (nodeIdx < 0) return onMatch(pos)
        return when (val node = nodes[nodeIdx]) {
            is LiteralNode -> {
                val len = node.text.length
                if (pos - len < contextStart) return false
                for (i in 0 until len) {
                    if (text.charAt(pos - len + i) != node.text[i]) return false
                }
                matchesBackward(nodes, nodeIdx - 1, text, pos - len, contextStart, state, allowEther, onMatch)
            }
            is UnicodeSetNode -> {
                for (s in node.set.strings()) {
                    if (pos - s.length >= contextStart && regionMatches(text, pos - s.length, s)) {
                        if (matchesBackward(nodes, nodeIdx - 1, text, pos - s.length, contextStart, state, allowEther, onMatch)) {
                            return true
                        }
                    }
                }
                if (pos <= contextStart) {
                    return allowEther && node.set.contains(0xFFFF) &&
                        matchesBackward(nodes, nodeIdx - 1, text, pos, contextStart, state, allowEther, onMatch)
                }
                val cp = text.char32At(pos - 1)
                val charLen = Normalizer2.charCount(cp)
                if (pos - charLen < contextStart || !node.set.contains(cp)) return false
                matchesBackward(nodes, nodeIdx - 1, text, pos - charLen, contextStart, state, allowEther, onMatch)
            }
            is DotNode -> {
                if (pos <= contextStart) return false
                val cp = text.char32At(pos - 1)
                val charLen = Normalizer2.charCount(cp)
                if (pos - charLen < contextStart || !DotNode.matchesCp(cp)) return false
                matchesBackward(nodes, nodeIdx - 1, text, pos - charLen, contextStart, state, allowEther, onMatch)
            }
            is SegmentNode -> {
                val snap = state.snapshot()
                val endPos = pos
                val ok = matchesBackward(node.children, node.children.size - 1, text, endPos, contextStart, state, allowEther) { innerStart ->
                    state.segStarts[node.index] = innerStart
                    state.segEnds[node.index] = endPos
                    matchesBackward(nodes, nodeIdx - 1, text, innerStart, contextStart, state, allowEther, onMatch)
                }
                if (!ok) state.restore(snap)
                ok
            }
            is SequenceNode -> {
                matchesBackward(node.children, node.children.size - 1, text, pos, contextStart, state, allowEther) { innerStart ->
                    matchesBackward(nodes, nodeIdx - 1, text, innerStart, contextStart, state, allowEther, onMatch)
                }
            }
            is QuantifierNode -> {
                val positions = ArrayList<Int>(4)
                positions.add(pos)
                val states = ArrayList<IntArray>(4)
                states.add(state.snapshot())
                var cur = pos
                while (positions.size - 1 < node.maxCount) {
                    var prevStart = -1
                    val single = listOf(node.inner)
                    val snapBefore = state.snapshot()
                    val matched = matchesBackward(single, 0, text, cur, contextStart, state, allowEther) { startPos ->
                        if (startPos < cur || (allowEther && positions.size == 1 && startPos == cur)) {
                            prevStart = startPos
                            true
                        } else {
                            false
                        }
                    }
                    if (!matched || prevStart < contextStart || prevStart > cur) {
                        state.restore(snapBefore)
                        break
                    }
                    val etherOnlyMatch = prevStart == cur
                    cur = prevStart
                    positions.add(cur)
                    states.add(state.snapshot())
                    if (etherOnlyMatch) break
                }
                for (count in (positions.size - 1) downTo node.minCount) {
                    state.restore(states[count])
                    if (matchesBackward(nodes, nodeIdx - 1, text, positions[count], contextStart, state, allowEther, onMatch)) {
                        return true
                    }
                }
                state.restore(states[0])
                false
            }
        }
    }

    private fun regionMatches(text: Replaceable, offset: Int, str: String): Boolean {
        for (i in str.indices) {
            if (text.charAt(offset + i) != str[i]) return false
        }
        return true
    }
}

internal class TransliterationRule(
    val anteContext: List<MatcherNode>,
    val key: List<MatcherNode>,
    val postContext: List<MatcherNode>,
    val anchorStart: Boolean,
    val anchorEnd: Boolean,
    val segmentCount: Int,
    val output: List<ReplacerNode>,
    val cursorInsertIndex: Int, // index inside output list after which cursor '|' sits (-1 if end)
    val cursorCpOffset: Int,    // signed offset from '@' markers around '|'
) {
    private val keyStarterSet: UnicodeSet by lazy {
        val raw = ArrayList<Int>()
        for (node in key) {
            node.addStarterRanges(raw)
            if (node !is QuantifierNode || node.minCount > 0) break
        }
        if (raw.isEmpty()) {
            UnicodeSet.fromRanges(intArrayOf(0, 0x10FFFF))
        } else {
            var acc = IntArray(0)
            var i = 0
            while (i < raw.size) {
                acc = UnicodePropertySupport.union(acc, intArrayOf(raw[i], raw[i + 1]))
                i += 2
            }
            UnicodeSet.fromRanges(acc)
        }
    }

    fun matchesFirstCodePoint(cp: Int): Boolean =
        key.isEmpty() || keyStarterSet.contains(cp)

    fun addSourceSetRanges(acc: MutableList<Int>) {
        if (key.isEmpty()) {
            val anteR = ArrayList<Int>()
            anteContext.forEach { it.addStarterRanges(anteR) }
            if (anteR.isEmpty()) return
            acc.addAll(anteR)
            return
        }
        val first = keyStarterSet.toRanges()
        for (r in first) acc.add(r)
    }

    fun matchAndReplace(text: Replaceable, pos: Position, incremental: Boolean): Int {
        if (anchorStart && anteContext.isEmpty() && pos.start != pos.contextStart) return 0
        if (anchorEnd && postContext.isEmpty() && key.isEmpty() && pos.limit != pos.contextLimit) return 0

        val state = MatchState(segmentCount)
        var matchedKeyEnd = -1
        var matchedPostEnd = -1

        val matched = RuleMatcher.matchesBackward(
            anteContext,
            anteContext.size - 1,
            text,
            pos.start,
            pos.contextStart,
            state,
            allowEther = true,
        ) { anteStart ->
            if (anchorStart && anteStart != pos.contextStart) return@matchesBackward false
            RuleMatcher.matches(key, 0, text, pos.start, pos.limit, state, allowEther = false) { keyEnd ->
                RuleMatcher.matches(postContext, 0, text, keyEnd, pos.contextLimit, state, allowEther = true) { postEnd ->
                    if (anchorEnd && postEnd != pos.contextLimit) return@matches false
                    matchedKeyEnd = keyEnd
                    matchedPostEnd = postEnd
                    true
                }
            }
        }
        if (!matched) return 0

        // Perform replacement on [pos.start, matchedKeyEnd)
        val repStart = pos.start
        val keyLen = matchedKeyEnd - repStart
        val repBuf = StringBuilder()
        var cursorCharOffset = -1
        for (i in output.indices) {
            if (i == cursorInsertIndex) {
                cursorCharOffset = repBuf.length
            }
            evalReplacer(output[i], text, state, repBuf)
        }
        if (cursorInsertIndex == output.size || cursorInsertIndex < 0) {
            cursorCharOffset = repBuf.length
        }

        val replacement = repBuf.toString()
        text.replace(repStart, matchedKeyEnd, replacement)
        val delta = replacement.length - keyLen
        pos.limit += delta
        pos.contextLimit += delta

        var newStart = repStart + cursorCharOffset
        if (cursorCpOffset > 0) {
            var rem = cursorCpOffset
            while (rem > 0 && newStart < pos.limit) {
                newStart += Normalizer2.charCount(text.char32At(newStart))
                rem--
            }
            newStart += rem
        } else if (cursorCpOffset < 0) {
            var rem = -cursorCpOffset
            while (rem > 0 && newStart > pos.contextStart) {
                newStart -= Normalizer2.charCount(text.char32At(newStart - 1))
                rem--
            }
            newStart -= rem
        }
        pos.start = newStart.coerceIn(pos.contextStart, pos.limit)
        return 2
    }

    private fun evalReplacer(
        node: ReplacerNode,
        text: Replaceable,
        state: MatchState,
        out: StringBuilder,
    ) {
        when (node) {
            is TextReplacerNode -> out.append(node.text)
            is SegmentRefNode -> {
                if (node.index in 1 until state.segStarts.size) {
                    val s = state.segStarts[node.index]
                    val e = state.segEnds[node.index]
                    if (s >= 0 && e >= s) {
                        val tmp = CharArray(e - s)
                        text.getChars(s, e, tmp, 0)
                        out.append(tmp.concatToString())
                    }
                }
            }
            is FunctionReplacerNode -> {
                val argBuf = StringBuilder()
                for (a in node.args) evalReplacer(a, text, state, argBuf)
                out.append(node.translit.transliterate(argBuf.toString()))
            }
        }
    }
}

internal class TransliterationRuleSet(
    private val rules: List<TransliterationRule>,
) {
    private val buckets: Array<List<TransliterationRule>> by lazy { buildBuckets() }

    private fun buildBuckets(): Array<List<TransliterationRule>> {
        val arr = Array(256) { ArrayList<TransliterationRule>() }
        for (rule in rules) {
            for (b in 0..255) {
                if (rule.matchesFirstCodePoint(b)) {
                    arr[b].add(rule)
                }
            }
        }
        return Array(256) { idx -> arr[idx] }
    }

    fun getSourceSet(): UnicodeSet {
        var acc = IntArray(0)
        for (rule in rules) {
            val raw = ArrayList<Int>()
            rule.addSourceSetRanges(raw)
            var i = 0
            while (i < raw.size) {
                acc = UnicodePropertySupport.union(acc, intArrayOf(raw[i], raw[i + 1]))
                i += 2
            }
        }
        return UnicodeSet.fromRanges(acc)
    }

    fun transliterate(text: Replaceable, pos: Position, incremental: Boolean): Boolean {
        val cp = if (pos.start < pos.limit) text.char32At(pos.start) else return false
        val candidates = if (cp in 0..255) buckets[cp] else rules
        for (rule in candidates) {
            if (cp > 255 && !rule.matchesFirstCodePoint(cp)) continue
            val m = rule.matchAndReplace(text, pos, incremental)
            if (m != 0) return true
        }
        pos.start += Normalizer2.charCount(cp)
        return true
    }
}

/**
 * Rule-driven [Transliterator] compiled by [Transliterator.createFromRules] or loaded from an ICU
 * rule resource pack via [ICUTransliterators], matching ICU4J's `RuleBasedTransliterator`.
 */
public class RuleBasedTransliterator internal constructor(
    id: String,
    private val ruleSet: TransliterationRuleSet,
    filter: UnicodeSet? = null,
) : Transliterator(id, filter) {
    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        if (offsets.start >= offsets.limit) return
        while (offsets.start < offsets.limit) {
            if (!ruleSet.transliterate(text, offsets, isIncremental)) break
        }
    }

    override fun getSourceSet(): UnicodeSet = ruleSet.getSourceSet()

    internal fun cloneUnfiltered(): RuleBasedTransliterator =
        RuleBasedTransliterator(id, ruleSet, null)
}
