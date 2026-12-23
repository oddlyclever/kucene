package com.oddlyclever.kucene.analysis.icu.collation

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.UnicodeSet
import com.oddlyclever.kucene.analysis.icu.dictionary.CharsTrie
import com.oddlyclever.kucene.analysis.icu.dictionary.CharsTrieBuilder

/** Hangul syllable and Jamo constants. */
internal object Hangul {
    const val HANGUL_BASE = 0xac00
    const val HANGUL_END = 0xd7a3
    const val HANGUL_LIMIT = 0xd7a4
    const val JAMO_L_BASE = 0x1100
    const val JAMO_V_BASE = 0x1161
    const val JAMO_T_BASE = 0x11a7
    const val JAMO_L_COUNT = 19
    const val JAMO_V_COUNT = 21
    const val JAMO_T_COUNT = 28
    const val JAMO_VT_COUNT = JAMO_V_COUNT * JAMO_T_COUNT

    fun isJamoL(c: Int): Boolean = c - JAMO_L_BASE in 0 until JAMO_L_COUNT

    fun isJamoV(c: Int): Boolean = c - JAMO_V_BASE in 0 until JAMO_V_COUNT

    fun isHangul(c: Int): Boolean = c - HANGUL_BASE in 0 until HANGUL_LIMIT - HANGUL_BASE
}

/** Adds every code point of [s] to the set, like `UnicodeSet.addAll(CharSequence)`. */
internal fun CodePointSet.addAllCodePoints(s: CharSequence): CodePointSet {
    var i = 0
    while (i < s.length) {
        val c = Normalizer2.codePointAt(s, i)
        add(c)
        i += Normalizer2.charCount(c)
    }
    return this
}

/** Builds tailoring data from mappings, ported from ICU4J 77.1's `CollationDataBuilder` (without the fast-Latin table). */
internal class CollationDataBuilder {
    /** Rewrites CEs when copying mappings, for `[optimize]`-free reordering of builder data. */
    interface CEModifier {
        fun modifyCE32(ce32: Int): Long

        fun modifyCE(ce: Long): Long
    }

    private class ConditionalCE32(var context: String, var ce32: Int) {
        var defaultCE32 = Collation.NO_CE32
        var builtCE32 = Collation.NO_CE32
        var era = -1
        var next = -1

        fun hasContext(): Boolean = context.length > 1

        fun prefixLength(): Int = context[0].code
    }

    private var base: CollationData? = null
    private var trie: MutableTrie? = null
    private val ce32s = IntList().also { it.add(0) }
    private val ce64s = LongList()
    private val conditionalCE32s = ArrayList<ConditionalCE32>()
    private val contextChars = CodePointSet()
    private val contexts = StringBuilder()
    private var contextsEra = 0
    private var unsafeBackwardSet = CodePointSet()
    private var frozen = false
    private var modified = false
    private var collIter: DataBuilderCollationIterator? = null

    fun initForTailoring(b: CollationData) {
        check(trie == null) { "attempt to reuse a CollationDataBuilder" }
        base = b
        val t = MutableTrie(Collation.FALLBACK_CE32, Collation.FFFD_CE32)
        trie = t
        for (c in 0xc0..0xff) t.set(c, Collation.FALLBACK_CE32)
        val hangulCE32 = Collation.makeCE32FromTagAndIndex(Collation.HANGUL_TAG, 0)
        t.setRange(Hangul.HANGUL_BASE, Hangul.HANGUL_END, hangulCE32, true)
        unsafeBackwardSet.addAll(b.unsafeBackwardSet)
    }

    fun isCompressibleLeadByte(b: Int): Boolean = base!!.isCompressibleLeadByte(b)

    fun isCompressiblePrimary(p: Long): Boolean = isCompressibleLeadByte(p.toInt() ushr 24)

    fun hasMappings(): Boolean = modified

    fun isAssigned(c: Int): Boolean = Collation.isAssignedCE32(trie!!.get(c))

    fun add(prefix: CharSequence, s: CharSequence, ces: LongArray, cesLength: Int) {
        addCE32(prefix, s, encodeCEs(ces, cesLength))
    }

    fun encodeCEs(ces: LongArray, cesLength: Int): Int {
        require(cesLength in 0..Collation.MAX_EXPANSION_LENGTH) { "mapping to too many CEs" }
        check(isMutable()) { "attempt to add mappings after build()" }
        if (cesLength == 0) return encodeOneCEAsCE32(0)
        if (cesLength == 1) return encodeOneCE(ces[0])
        if (cesLength == 2) {
            val ce0 = ces[0]
            val ce1 = ces[1]
            val p0 = ce0 ushr 32
            if ((ce0 and 0xffffffffff00ffL) == Collation.COMMON_SECONDARY_CE.toLong() &&
                (ce1 and 0xffffffff00ffffffUL.toLong()) == Collation.COMMON_TERTIARY_CE.toLong() && p0 != 0L
            ) {
                return p0.toInt() or ((ce0.toInt() and 0xff00) shl 8) or ((ce1.toInt() shr 16) and 0xff00) or
                    Collation.SPECIAL_CE32_LOW_BYTE or Collation.LATIN_EXPANSION_TAG
            }
        }
        val newCE32s = IntArray(Collation.MAX_EXPANSION_LENGTH)
        var i = 0
        while (true) {
            if (i == cesLength) return encodeExpansion32(newCE32s, 0, cesLength)
            val ce32 = encodeOneCEAsCE32(ces[i])
            if (ce32 == Collation.NO_CE32) break
            newCE32s[i] = ce32
            ++i
        }
        return encodeExpansion(ces, 0, cesLength)
    }

    fun addCE32(prefix: CharSequence, s: CharSequence, ce32: Int) {
        require(s.isNotEmpty()) { "mapping from empty string" }
        check(isMutable()) { "attempt to add mappings after build()" }
        val t = trie!!
        val c = Normalizer2.codePointAt(s, 0)
        val cLength = Normalizer2.charCount(c)
        var oldCE32 = t.get(c)
        val hasContext = prefix.isNotEmpty() || s.length > cLength
        if (oldCE32 == Collation.FALLBACK_CE32) {
            val baseCE32 = base!!.getFinalCE32(base!!.getCE32(c))
            if (hasContext || Collation.ce32HasContext(baseCE32)) {
                oldCE32 = copyFromBaseCE32(c, baseCE32, true)
                t.set(c, oldCE32)
            }
        }
        if (!hasContext) {
            if (!isBuilderContextCE32(oldCE32)) {
                t.set(c, ce32)
            } else {
                val cond = getConditionalCE32ForCE32(oldCE32)
                cond.builtCE32 = Collation.NO_CE32
                cond.ce32 = ce32
            }
        } else {
            var cond: ConditionalCE32
            if (!isBuilderContextCE32(oldCE32)) {
                val index = addConditionalCE32("\u0000", oldCE32)
                t.set(c, makeBuilderContextCE32(index))
                contextChars.add(c)
                cond = getConditionalCE32(index)
            } else {
                cond = getConditionalCE32ForCE32(oldCE32)
                cond.builtCE32 = Collation.NO_CE32
            }
            val suffix = s.subSequence(cLength, s.length)
            val context = StringBuilder().append(prefix.length.toChar()).append(prefix).append(suffix).toString()
            unsafeBackwardSet.addAllCodePoints(suffix)
            while (true) {
                val next = cond.next
                if (next < 0) {
                    cond.next = addConditionalCE32(context, ce32)
                    break
                }
                val nextCond = getConditionalCE32(next)
                val cmp = context.compareTo(nextCond.context)
                if (cmp < 0) {
                    val index = addConditionalCE32(context, ce32)
                    cond.next = index
                    getConditionalCE32(index).next = next
                    break
                } else if (cmp == 0) {
                    nextCond.ce32 = ce32
                    break
                }
                cond = nextCond
            }
        }
        modified = true
    }

    fun copyFrom(src: CollationDataBuilder, modifier: CEModifier) {
        check(isMutable()) { "attempt to copyFrom() after build()" }
        val helper = CopyHelper(src, this, modifier)
        for (range in src.trie!!.ranges()) {
            if (range.value != Collation.UNASSIGNED_CE32 && range.value != Collation.FALLBACK_CE32) {
                helper.copyRangeCE32(range.start, range.end, range.value)
            }
        }
        modified = modified or src.modified
    }

    fun optimize(set: CodePointSet) {
        if (set.isEmpty()) return
        val t = trie!!
        set.forEachCodePoint { c ->
            var ce32 = t.get(c)
            if (ce32 == Collation.FALLBACK_CE32) {
                ce32 = base!!.getFinalCE32(base!!.getCE32(c))
                ce32 = copyFromBaseCE32(c, ce32, true)
                t.set(c, ce32)
            }
        }
        modified = true
    }

    fun suppressContractions(set: UnicodeSet) {
        if (set.isEmpty()) return
        val t = trie!!
        forEachSetCodePoint(set) { c ->
            var ce32 = t.get(c)
            if (ce32 == Collation.FALLBACK_CE32) {
                ce32 = base!!.getFinalCE32(base!!.getCE32(c))
                if (Collation.ce32HasContext(ce32)) {
                    ce32 = copyFromBaseCE32(c, ce32, false)
                    t.set(c, ce32)
                }
            } else if (isBuilderContextCE32(ce32)) {
                ce32 = getConditionalCE32ForCE32(ce32).ce32
                t.set(c, ce32)
                contextChars.remove(c)
            }
        }
        modified = true
    }

    private inline fun forEachSetCodePoint(set: UnicodeSet, action: (Int) -> Unit) {
        val r = set.toRanges()
        var i = 0
        while (i < r.size) {
            for (c in r[i]..r[i + 1]) action(c)
            i += 2
        }
    }

    fun build(data: CollationData) {
        buildMappings(data)
        val b = base
        if (b != null) {
            data.numericPrimary = b.numericPrimary
            data.compressibleBytes = b.compressibleBytes
            data.numScripts = b.numScripts
            data.scriptsIndex = b.scriptsIndex
            data.scriptStarts = b.scriptStarts
        }
    }

    fun getCEs(s: CharSequence, ces: LongArray, cesLength: Int): Int = getCEs(s, 0, ces, cesLength)

    fun getCEs(prefix: CharSequence, s: CharSequence, ces: LongArray, cesLength: Int): Int {
        val prefixLength = prefix.length
        return if (prefixLength == 0) getCEs(s, 0, ces, cesLength) else getCEs(StringBuilder(prefix).append(s), prefixLength, ces, cesLength)
    }

    private fun getCE32FromOffsetCE32(fromBase: Boolean, c: Int, ce32: Int): Int {
        val i = Collation.indexFromCE32(ce32)
        val dataCE = if (fromBase) base!!.ces[i] else ce64s[i]
        return Collation.makeLongPrimaryCE32(Collation.getThreeBytePrimaryForOffsetData(c, dataCE))
    }

    private fun addCE(ce: Long): Int {
        val length = ce64s.size
        for (i in 0 until length) if (ce == ce64s[i]) return i
        ce64s.add(ce)
        return length
    }

    private fun addCE32(ce32: Int): Int {
        val length = ce32s.size
        for (i in 0 until length) if (ce32 == ce32s[i]) return i
        ce32s.add(ce32)
        return length
    }

    private fun addConditionalCE32(context: String, ce32: Int): Int {
        val index = conditionalCE32s.size
        if (index > Collation.MAX_INDEX) throw IndexOutOfBoundsException("too many context-sensitive mappings")
        conditionalCE32s += ConditionalCE32(context, ce32)
        return index
    }

    private fun getConditionalCE32(index: Int): ConditionalCE32 = conditionalCE32s[index]

    private fun getConditionalCE32ForCE32(ce32: Int): ConditionalCE32 = getConditionalCE32(Collation.indexFromCE32(ce32))

    fun encodeOneCE(ce: Long): Int {
        val ce32 = encodeOneCEAsCE32(ce)
        if (ce32 != Collation.NO_CE32) return ce32
        val index = addCE(ce)
        if (index > Collation.MAX_INDEX) throw IndexOutOfBoundsException("too many mappings")
        return Collation.makeCE32FromTagIndexAndLength(Collation.EXPANSION_TAG, index, 1)
    }

    private fun encodeExpansion(ces: LongArray, start: Int, length: Int): Int {
        val first = ces[start]
        val ce64sMax = ce64s.size - length
        for (i in 0..ce64sMax) {
            if (first == ce64s[i]) {
                if (i > Collation.MAX_INDEX) throw IndexOutOfBoundsException("too many mappings")
                var j = 1
                while (true) {
                    if (j == length) return Collation.makeCE32FromTagIndexAndLength(Collation.EXPANSION_TAG, i, length)
                    if (ce64s[i + j] != ces[start + j]) break
                    ++j
                }
            }
        }
        val i = ce64s.size
        if (i > Collation.MAX_INDEX) throw IndexOutOfBoundsException("too many mappings")
        for (j in 0 until length) ce64s.add(ces[start + j])
        return Collation.makeCE32FromTagIndexAndLength(Collation.EXPANSION_TAG, i, length)
    }

    private fun encodeExpansion32(newCE32s: IntArray, start: Int, length: Int): Int {
        val first = newCE32s[start]
        val ce32sMax = ce32s.size - length
        for (i in 0..ce32sMax) {
            if (first == ce32s[i]) {
                if (i > Collation.MAX_INDEX) throw IndexOutOfBoundsException("too many mappings")
                var j = 1
                while (true) {
                    if (j == length) return Collation.makeCE32FromTagIndexAndLength(Collation.EXPANSION32_TAG, i, length)
                    if (ce32s[i + j] != newCE32s[start + j]) break
                    ++j
                }
            }
        }
        val i = ce32s.size
        if (i > Collation.MAX_INDEX) throw IndexOutOfBoundsException("too many mappings")
        for (j in 0 until length) ce32s.add(newCE32s[start + j])
        return Collation.makeCE32FromTagIndexAndLength(Collation.EXPANSION32_TAG, i, length)
    }

    private fun copyFromBaseCE32(c: Int, ce32In: Int, withContext: Boolean): Int {
        var ce32 = ce32In
        if (!Collation.isSpecialCE32(ce32)) return ce32
        val b = base!!
        when (Collation.tagFromCE32(ce32)) {
            Collation.LONG_PRIMARY_TAG, Collation.LONG_SECONDARY_TAG, Collation.LATIN_EXPANSION_TAG -> {}
            Collation.EXPANSION32_TAG -> ce32 = encodeExpansion32(b.ce32s, Collation.indexFromCE32(ce32), Collation.lengthFromCE32(ce32))
            Collation.EXPANSION_TAG -> ce32 = encodeExpansion(b.ces, Collation.indexFromCE32(ce32), Collation.lengthFromCE32(ce32))
            Collation.PREFIX_TAG -> {
                val trieIndex = Collation.indexFromCE32(ce32)
                ce32 = b.getCE32FromContexts(trieIndex)
                if (!withContext) return copyFromBaseCE32(c, ce32, false)
                val head = ConditionalCE32("", 0)
                val context = StringBuilder("\u0000")
                var index: Int
                if (Collation.isContractionCE32(ce32)) {
                    index = copyContractionsFromBaseCE32(context, c, ce32, head)
                } else {
                    ce32 = copyFromBaseCE32(c, ce32, true)
                    index = addConditionalCE32(context.toString(), ce32)
                    head.next = index
                }
                var cond = getConditionalCE32(index)
                for ((chars, value) in CharsTrie(b.contexts, trieIndex + 2).entries()) {
                    context.setLength(0)
                    context.append(chars).reverse().insert(0, chars.length.toChar())
                    ce32 = value
                    if (Collation.isContractionCE32(ce32)) {
                        index = copyContractionsFromBaseCE32(context, c, ce32, cond)
                    } else {
                        ce32 = copyFromBaseCE32(c, ce32, true)
                        index = addConditionalCE32(context.toString(), ce32)
                        cond.next = index
                    }
                    cond = getConditionalCE32(index)
                }
                ce32 = makeBuilderContextCE32(head.next)
                contextChars.add(c)
            }
            Collation.CONTRACTION_TAG -> {
                if (!withContext) {
                    ce32 = b.getCE32FromContexts(Collation.indexFromCE32(ce32))
                    return copyFromBaseCE32(c, ce32, false)
                }
                val head = ConditionalCE32("", 0)
                copyContractionsFromBaseCE32(StringBuilder("\u0000"), c, ce32, head)
                ce32 = makeBuilderContextCE32(head.next)
                contextChars.add(c)
            }
            Collation.HANGUL_TAG -> throw UnsupportedOperationException("We forbid tailoring of Hangul syllables.")
            Collation.OFFSET_TAG -> ce32 = getCE32FromOffsetCE32(true, c, ce32)
            Collation.IMPLICIT_TAG -> ce32 = encodeOneCE(Collation.unassignedCEFromCodePoint(c))
            else -> throw IllegalStateException("copyFromBaseCE32(c, ce32, withContext) requires ce32 == base.getFinalCE32(ce32)")
        }
        return ce32
    }

    private fun copyContractionsFromBaseCE32(context: StringBuilder, c: Int, ce32In: Int, condIn: ConditionalCE32): Int {
        var ce32 = ce32In
        var cond = condIn
        val b = base!!
        val trieIndex = Collation.indexFromCE32(ce32)
        var index: Int
        if ((ce32 and Collation.CONTRACT_SINGLE_CP_NO_MATCH) != 0) {
            index = -1
        } else {
            ce32 = b.getCE32FromContexts(trieIndex)
            ce32 = copyFromBaseCE32(c, ce32, true)
            index = addConditionalCE32(context.toString(), ce32)
            cond.next = index
            cond = getConditionalCE32(index)
        }
        val suffixStart = context.length
        for ((chars, value) in CharsTrie(b.contexts, trieIndex + 2).entries()) {
            context.append(chars)
            ce32 = copyFromBaseCE32(c, value, true)
            index = addConditionalCE32(context.toString(), ce32)
            cond.next = index
            cond = getConditionalCE32(index)
            context.setLength(suffixStart)
        }
        return index
    }

    private class CopyHelper(val src: CollationDataBuilder, val dest: CollationDataBuilder, val modifier: CEModifier) {
        val modifiedCEs = LongArray(Collation.MAX_EXPANSION_LENGTH)

        fun copyRangeCE32(start: Int, end: Int, ce32In: Int) {
            val ce32 = copyCE32(ce32In)
            dest.trie!!.setRange(start, end, ce32, true)
            if (isBuilderContextCE32(ce32)) dest.contextChars.add(start, end)
        }

        fun copyCE32(ce32In: Int): Int {
            var ce32 = ce32In
            if (!Collation.isSpecialCE32(ce32)) {
                val ce = modifier.modifyCE32(ce32)
                if (ce != Collation.NO_CE) ce32 = dest.encodeOneCE(ce)
            } else {
                val tag = Collation.tagFromCE32(ce32)
                if (tag == Collation.EXPANSION32_TAG) {
                    val srcCE32s = src.ce32s.buffer()
                    val srcIndex = Collation.indexFromCE32(ce32)
                    val length = Collation.lengthFromCE32(ce32)
                    var isModified = false
                    for (i in 0 until length) {
                        ce32 = srcCE32s[srcIndex + i]
                        var ce = 0L
                        if (Collation.isSpecialCE32(ce32) || modifier.modifyCE32(ce32).also { ce = it } == Collation.NO_CE) {
                            if (isModified) modifiedCEs[i] = Collation.ceFromCE32(ce32)
                        } else {
                            if (!isModified) {
                                for (j in 0 until i) modifiedCEs[j] = Collation.ceFromCE32(srcCE32s[srcIndex + j])
                                isModified = true
                            }
                            modifiedCEs[i] = ce
                        }
                    }
                    ce32 = if (isModified) dest.encodeCEs(modifiedCEs, length) else dest.encodeExpansion32(srcCE32s, srcIndex, length)
                } else if (tag == Collation.EXPANSION_TAG) {
                    val srcCEs = src.ce64s.buffer()
                    val srcIndex = Collation.indexFromCE32(ce32)
                    val length = Collation.lengthFromCE32(ce32)
                    var isModified = false
                    for (i in 0 until length) {
                        val srcCE = srcCEs[srcIndex + i]
                        val ce = modifier.modifyCE(srcCE)
                        if (ce == Collation.NO_CE) {
                            if (isModified) modifiedCEs[i] = srcCE
                        } else {
                            if (!isModified) {
                                for (j in 0 until i) modifiedCEs[j] = srcCEs[srcIndex + j]
                                isModified = true
                            }
                            modifiedCEs[i] = ce
                        }
                    }
                    ce32 = if (isModified) dest.encodeCEs(modifiedCEs, length) else dest.encodeExpansion(srcCEs, srcIndex, length)
                } else if (tag == Collation.BUILDER_DATA_TAG) {
                    var cond = src.getConditionalCE32ForCE32(ce32)
                    var destIndex = dest.addConditionalCE32(cond.context, copyCE32(cond.ce32))
                    ce32 = makeBuilderContextCE32(destIndex)
                    while (cond.next >= 0) {
                        cond = src.getConditionalCE32(cond.next)
                        val prevDestCond = dest.getConditionalCE32(destIndex)
                        destIndex = dest.addConditionalCE32(cond.context, copyCE32(cond.ce32))
                        val suffixStart = cond.prefixLength() + 1
                        dest.unsafeBackwardSet.addAllCodePoints(cond.context.substring(suffixStart))
                        prevDestCond.next = destIndex
                    }
                }
            }
            return ce32
        }
    }

    private fun getJamoCE32s(jamoCE32s: IntArray): Boolean {
        val b = base!!
        val t = trie!!
        var anyJamoAssigned = false
        var needToCopyFromBase = false
        for (j in 0 until CollationData.JAMO_CE32S_LENGTH) {
            val jamo = jamoCpFromIndex(j)
            var fromBase = false
            var ce32 = t.get(jamo)
            anyJamoAssigned = anyJamoAssigned or Collation.isAssignedCE32(ce32)
            if (ce32 == Collation.FALLBACK_CE32) {
                fromBase = true
                ce32 = b.getCE32(jamo)
            }
            if (Collation.isSpecialCE32(ce32)) {
                when (Collation.tagFromCE32(ce32)) {
                    Collation.LONG_PRIMARY_TAG, Collation.LONG_SECONDARY_TAG, Collation.LATIN_EXPANSION_TAG -> {}
                    Collation.EXPANSION32_TAG, Collation.EXPANSION_TAG, Collation.PREFIX_TAG, Collation.CONTRACTION_TAG ->
                        if (fromBase) {
                            ce32 = Collation.FALLBACK_CE32
                            needToCopyFromBase = true
                        }
                    Collation.IMPLICIT_TAG -> {
                        ce32 = Collation.FALLBACK_CE32
                        needToCopyFromBase = true
                    }
                    Collation.OFFSET_TAG -> ce32 = getCE32FromOffsetCE32(fromBase, jamo, ce32)
                    else -> throw IllegalStateException("unexpected special tag in ce32=0x" + ce32.toUInt().toString(16))
                }
            }
            jamoCE32s[j] = ce32
        }
        if (anyJamoAssigned && needToCopyFromBase) {
            for (j in 0 until CollationData.JAMO_CE32S_LENGTH) {
                if (jamoCE32s[j] == Collation.FALLBACK_CE32) {
                    val jamo = jamoCpFromIndex(j)
                    jamoCE32s[j] = copyFromBaseCE32(jamo, b.getCE32(jamo), true)
                }
            }
        }
        return anyJamoAssigned
    }

    private fun setDigitTags() {
        val t = trie!!
        val r = DIGITS.toRanges()
        var k = 0
        while (k < r.size) {
            for (c in r[k]..r[k + 1]) {
                var ce32 = t.get(c)
                if (ce32 != Collation.FALLBACK_CE32 && ce32 != Collation.UNASSIGNED_CE32) {
                    val index = addCE32(ce32)
                    if (index > Collation.MAX_INDEX) throw IndexOutOfBoundsException("too many mappings")
                    ce32 = Collation.makeCE32FromTagIndexAndLength(Collation.DIGIT_TAG, index, (c - r[k]) % 10)
                    t.set(c, ce32)
                }
            }
            k += 2
        }
    }

    private fun setLeadSurrogates() {
        val t = trie!!
        for (leadCode in 0xd800 until 0xdc00) {
            val lead = leadCode.toChar()
            var leadValue = -1
            for (range in t.rangesForLeadSurrogate(lead)) {
                var value = range.value
                if (value == Collation.UNASSIGNED_CE32) {
                    value = Collation.LEAD_ALL_UNASSIGNED
                } else if (value == Collation.FALLBACK_CE32) {
                    value = Collation.LEAD_ALL_FALLBACK
                } else {
                    leadValue = Collation.LEAD_MIXED
                    break
                }
                if (leadValue < 0) {
                    leadValue = value
                } else if (leadValue != value) {
                    leadValue = Collation.LEAD_MIXED
                    break
                }
            }
            t.setForLeadSurrogateCodeUnit(lead, Collation.makeCE32FromTagAndIndex(Collation.LEAD_SURROGATE_TAG, 0) or leadValue)
        }
    }

    private fun buildMappings(data: CollationData) {
        check(isMutable()) { "attempt to build() after build()" }
        val t = trie!!
        buildContexts()
        val jamoCE32s = IntArray(CollationData.JAMO_CE32S_LENGTH)
        var jamoIndex = -1
        if (getJamoCE32s(jamoCE32s)) {
            jamoIndex = ce32s.size
            for (i in 0 until CollationData.JAMO_CE32S_LENGTH) ce32s.add(jamoCE32s[i])
            var isAnyJamoVTSpecial = false
            for (i in Hangul.JAMO_L_COUNT until CollationData.JAMO_CE32S_LENGTH) {
                if (Collation.isSpecialCE32(jamoCE32s[i])) {
                    isAnyJamoVTSpecial = true
                    break
                }
            }
            val hangulCE32 = Collation.makeCE32FromTagAndIndex(Collation.HANGUL_TAG, 0)
            var c = Hangul.HANGUL_BASE
            for (i in 0 until Hangul.JAMO_L_COUNT) {
                var ce32 = hangulCE32
                if (!isAnyJamoVTSpecial && !Collation.isSpecialCE32(jamoCE32s[i])) ce32 = ce32 or Collation.HANGUL_NO_SPECIAL_JAMO
                val limit = c + Hangul.JAMO_VT_COUNT
                t.setRange(c, limit - 1, ce32, true)
                c = limit
            }
        } else {
            var c = Hangul.HANGUL_BASE
            while (c < Hangul.HANGUL_LIMIT) {
                val ce32 = base!!.getCE32(c)
                val limit = c + Hangul.JAMO_VT_COUNT
                t.setRange(c, limit - 1, ce32, true)
                c = limit
            }
        }
        setDigitTags()
        setLeadSurrogates()
        ce32s[0] = t.get(0)
        t.set(0, Collation.makeCE32FromTagAndIndex(Collation.U0000_TAG, 0))
        data.trie = t
        var c = 0x10000
        for (lead in 0xd800 until 0xdc00) {
            if (unsafeBackwardSet.containsSome(c, c + 0x3ff)) unsafeBackwardSet.add(lead)
            c += 0x400
        }
        frozen = true
        data.ce32s = ce32s.toArray()
        data.ces = ce64s.toArray()
        data.contexts = contexts.toString()
        data.base = base
        data.jamoCE32s = if (jamoIndex >= 0) jamoCE32s else base!!.jamoCE32s
        data.unsafeBackwardSet = unsafeBackwardSet
    }

    private fun clearContexts() {
        contexts.setLength(0)
        ++contextsEra
    }

    private fun buildContexts() {
        clearContexts()
        val t = trie!!
        contextChars.forEachCodePoint { c ->
            val ce32 = t.get(c)
            check(isBuilderContextCE32(ce32)) { "Impossible: No context data for c in contextChars." }
            t.set(c, buildContext(getConditionalCE32ForCE32(ce32)))
        }
    }

    private fun buildContext(head: ConditionalCE32): Int {
        var prefixBuilder: CharsTrieBuilder? = null
        var contractionBuilder: CharsTrieBuilder? = null
        var cond = head
        while (true) {
            val prefixLength = cond.prefixLength()
            val prefix = StringBuilder().append(cond.context, 0, prefixLength + 1)
            val prefixString = prefix.toString()
            val firstCond = cond
            var lastCond: ConditionalCE32
            do {
                lastCond = cond
                cond.defaultCE32 = Collation.NO_CE32
            } while (cond.next >= 0 && getConditionalCE32(cond.next).also { cond = it }.context.startsWith(prefixString))
            val ce32: Int
            val suffixStart = prefixLength + 1
            if (lastCond.context.length == suffixStart) {
                ce32 = lastCond.ce32
                cond = lastCond
            } else {
                val cb = contractionBuilder?.clear() ?: CharsTrieBuilder().also { contractionBuilder = it }
                var emptySuffixCE32 = Collation.NO_CE32
                var flags = 0
                if (firstCond.context.length == suffixStart) {
                    emptySuffixCE32 = firstCond.ce32
                    cond = getConditionalCE32(firstCond.next)
                } else {
                    flags = flags or Collation.CONTRACT_SINGLE_CP_NO_MATCH
                    cond = head
                    while (true) {
                        val length = cond.prefixLength()
                        if (length == prefixLength) break
                        if (cond.defaultCE32 != Collation.NO_CE32 &&
                            (length == 0 || prefixString.regionMatches(prefix.length - length, cond.context, 1, length))
                        ) {
                            emptySuffixCE32 = cond.defaultCE32
                        }
                        cond = getConditionalCE32(cond.next)
                    }
                    cond = firstCond
                }
                flags = flags or Collation.CONTRACT_NEXT_CCC
                while (true) {
                    val suffix = cond.context.substring(suffixStart)
                    var fcd16 = CollationNorm.fcd16(Normalizer2.codePointAt(suffix, 0))
                    if (fcd16 <= 0xff) flags = flags and Collation.CONTRACT_NEXT_CCC.inv()
                    fcd16 = CollationNorm.fcd16(Normalizer2.codePointBefore(suffix, suffix.length))
                    if (fcd16 > 0xff) flags = flags or Collation.CONTRACT_TRAILING_CCC
                    cb.add(suffix, cond.ce32)
                    if (cond === lastCond) break
                    cond = getConditionalCE32(cond.next)
                }
                val index = addContextTrie(emptySuffixCE32, cb)
                if (index > Collation.MAX_INDEX) throw IndexOutOfBoundsException("too many context-sensitive mappings")
                ce32 = Collation.makeCE32FromTagAndIndex(Collation.CONTRACTION_TAG, index) or flags
            }
            firstCond.defaultCE32 = ce32
            if (prefixLength == 0) {
                if (cond.next < 0) return ce32
            } else {
                prefix.deleteAt(0)
                prefix.reverse()
                val pb = prefixBuilder ?: CharsTrieBuilder().also { prefixBuilder = it }
                pb.add(prefix, ce32)
                if (cond.next < 0) break
            }
            cond = getConditionalCE32(cond.next)
        }
        val index = addContextTrie(head.defaultCE32, prefixBuilder!!)
        if (index > Collation.MAX_INDEX) throw IndexOutOfBoundsException("too many context-sensitive mappings")
        return Collation.makeCE32FromTagAndIndex(Collation.PREFIX_TAG, index)
    }

    private fun addContextTrie(defaultCE32: Int, trieBuilder: CharsTrieBuilder): Int {
        val context = StringBuilder()
        context.append((defaultCE32 shr 16).toChar()).append(defaultCE32.toChar())
        context.append(trieBuilder.buildCharSequence())
        val ctx = context.toString()
        var index = contexts.indexOf(ctx)
        if (index < 0) {
            index = contexts.length
            contexts.append(ctx)
        }
        return index
    }

    private fun getCEs(s: CharSequence, start: Int, ces: LongArray, cesLength: Int): Int {
        val it = collIter ?: DataBuilderCollationIterator(this, CollationData(NfcData)).also { collIter = it }
        return it.fetchCEs(s, start, ces, cesLength)
    }

    private fun isMutable(): Boolean = trie != null && !frozen

    private class DataBuilderCollationIterator(
        private val builder: CollationDataBuilder,
        private val builderData: CollationData,
    ) : CollationIterator(builderData, false) {
        private val jamoCE32s = IntArray(CollationData.JAMO_CE32S_LENGTH)
        private var s: CharSequence = ""
        private var pos = 0

        init {
            builderData.base = builder.base
            for (j in 0 until CollationData.JAMO_CE32S_LENGTH) {
                val jamo = jamoCpFromIndex(j)
                jamoCE32s[j] = Collation.makeCE32FromTagAndIndex(Collation.BUILDER_DATA_TAG, jamo) or IS_BUILDER_JAMO_CE32
            }
            builderData.jamoCE32s = jamoCE32s
        }

        fun fetchCEs(str: CharSequence, start: Int, ces: LongArray, cesLengthIn: Int): Int {
            var cesLength = cesLengthIn
            builderData.ce32s = builder.ce32s.buffer()
            builderData.ces = builder.ce64s.buffer()
            builderData.contexts = builder.contexts.toString()
            reset()
            s = str
            pos = start
            while (pos < s.length) {
                clearCEs()
                val c = Normalizer2.codePointAt(s, pos)
                pos += Normalizer2.charCount(c)
                var ce32 = builder.trie!!.get(c)
                val d: CollationData
                if (ce32 == Collation.FALLBACK_CE32) {
                    d = builder.base!!
                    ce32 = d.getCE32(c)
                } else {
                    d = builderData
                }
                appendCEsFromCE32(d, c, ce32, true)
                for (i in 0 until getCEsLength()) {
                    val ce = getCE(i)
                    if (ce != 0L) {
                        if (cesLength < Collation.MAX_EXPANSION_LENGTH) ces[cesLength] = ce
                        ++cesLength
                    }
                }
            }
            return cesLength
        }

        override fun resetToOffset(newOffset: Int) {
            reset()
            pos = newOffset
        }

        override fun getOffset(): Int = pos

        override fun nextCodePoint(): Int {
            if (pos == s.length) return Collation.SENTINEL_CP
            val c = Normalizer2.codePointAt(s, pos)
            pos += Normalizer2.charCount(c)
            return c
        }

        override fun previousCodePoint(): Int {
            if (pos == 0) return Collation.SENTINEL_CP
            val c = Normalizer2.codePointBefore(s, pos)
            pos -= Normalizer2.charCount(c)
            return c
        }

        override fun forwardNumCodePoints(num: Int) {
            repeat(num) { pos += Normalizer2.charCount(Normalizer2.codePointAt(s, pos)) }
        }

        override fun backwardNumCodePoints(num: Int) {
            repeat(num) { pos -= Normalizer2.charCount(Normalizer2.codePointBefore(s, pos)) }
        }

        override fun getDataCE32(c: Int): Int = builder.trie!!.get(c)

        override fun getCE32FromBuilderData(ce32: Int): Int {
            if ((ce32 and IS_BUILDER_JAMO_CE32) != 0) {
                return builder.trie!!.get(Collation.indexFromCE32(ce32))
            }
            val cond = builder.getConditionalCE32ForCE32(ce32)
            if (cond.builtCE32 == Collation.NO_CE32 || cond.era != builder.contextsEra) {
                try {
                    cond.builtCE32 = builder.buildContext(cond)
                } catch (e: IndexOutOfBoundsException) {
                    builder.clearContexts()
                    cond.builtCE32 = builder.buildContext(cond)
                }
                cond.era = builder.contextsEra
                builderData.contexts = builder.contexts.toString()
            }
            return cond.builtCE32
        }
    }

    companion object {
        private const val IS_BUILDER_JAMO_CE32 = 0x100
        private val DIGITS: UnicodeSet by lazy { UnicodeSet.parse("[:Nd:]") }

        private fun makeBuilderContextCE32(index: Int): Int = Collation.makeCE32FromTagAndIndex(Collation.BUILDER_DATA_TAG, index)

        private fun isBuilderContextCE32(ce32: Int): Boolean = Collation.hasCE32Tag(ce32, Collation.BUILDER_DATA_TAG)

        fun encodeOneCEAsCE32(ce: Long): Int {
            val p = ce ushr 32
            val lower32 = ce.toInt()
            val t = lower32 and 0xffff
            if ((ce and 0xffff00ff00ffL) == 0L) return p.toInt() or (lower32 ushr 16) or (t shr 8)
            if ((ce and 0xffffffffffL) == Collation.COMMON_SEC_AND_TER_CE.toLong()) return Collation.makeLongPrimaryCE32(p)
            if (p == 0L && (t and 0xff) == 0) return Collation.makeLongSecondaryCE32(lower32)
            return Collation.NO_CE32
        }

        fun jamoCpFromIndex(iIn: Int): Int {
            var i = iIn
            if (i < Hangul.JAMO_L_COUNT) return Hangul.JAMO_L_BASE + i
            i -= Hangul.JAMO_L_COUNT
            if (i < Hangul.JAMO_V_COUNT) return Hangul.JAMO_V_BASE + i
            i -= Hangul.JAMO_V_COUNT
            return Hangul.JAMO_T_BASE + 1 + i
        }
    }
}

/** A growable `int` list (ICU's `UVector32`). */
internal class IntList {
    private var a = IntArray(16)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == a.size) a = a.copyOf(size * 2)
        a[size++] = v
    }

    operator fun get(i: Int): Int = a[i]

    operator fun set(i: Int, v: Int) {
        a[i] = v
    }

    fun insert(index: Int, v: Int) {
        if (size == a.size) a = a.copyOf(size * 2)
        a.copyInto(a, index + 1, index, size)
        a[index] = v
        ++size
    }

    fun buffer(): IntArray = a

    fun toArray(): IntArray = a.copyOf(size)
}

/** A growable `long` list (ICU's `UVector64`). */
internal class LongList {
    private var a = LongArray(16)
    var size = 0
        private set

    fun add(v: Long) {
        if (size == a.size) a = a.copyOf(size * 2)
        a[size++] = v
    }

    operator fun get(i: Int): Long = a[i]

    operator fun set(i: Int, v: Long) {
        a[i] = v
    }

    fun buffer(): LongArray = a

    fun toArray(): LongArray = a.copyOf(size)
}
