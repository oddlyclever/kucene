package com.oddlyclever.kucene.analysis.icu.collation

/** A mutable set of code points kept as sorted, disjoint ranges: the subset of ICU's `UnicodeSet` collation uses. */
internal class CodePointSet {
    // Sorted, disjoint, non-adjacent [start, end] pairs.
    private var list = IntArray(16)
    private var len = 0

    val rangeCount: Int get() = len / 2

    fun rangeStart(i: Int): Int = list[2 * i]

    fun rangeEnd(i: Int): Int = list[2 * i + 1]

    fun isEmpty(): Boolean = len == 0

    fun clear() {
        len = 0
    }

    /** The index of the first range whose end is at least [c]. */
    private fun findRange(c: Int): Int {
        var lo = 0
        var hi = len / 2
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (list[2 * mid + 1] < c) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun contains(c: Int): Boolean {
        val i = findRange(c)
        return i < len / 2 && list[2 * i] <= c
    }

    fun containsNone(start: Int, end: Int): Boolean {
        val i = findRange(start)
        return i >= len / 2 || list[2 * i] > end
    }

    fun containsSome(start: Int, end: Int): Boolean = !containsNone(start, end)

    fun add(start: Int, end: Int = start): CodePointSet {
        if (start > end) return this
        var i = findRange(start - 1)
        var s = start
        var e = end
        var j = i
        while (j < len / 2 && list[2 * j] <= end + 1) {
            if (list[2 * j] < s) s = list[2 * j]
            if (list[2 * j + 1] > e) e = list[2 * j + 1]
            ++j
        }
        replace(i, j, intArrayOf(s, e))
        return this
    }

    fun remove(start: Int, end: Int = start): CodePointSet {
        if (start > end) return this
        val i = findRange(start)
        var j = i
        val keep = ArrayList<Int>(4)
        while (j < len / 2 && list[2 * j] <= end) {
            if (list[2 * j] < start) {
                keep += list[2 * j]
                keep += start - 1
            }
            if (list[2 * j + 1] > end) {
                keep += end + 1
                keep += list[2 * j + 1]
            }
            ++j
        }
        replace(i, j, keep.toIntArray())
        return this
    }

    fun addAll(other: CodePointSet): CodePointSet {
        for (k in 0 until other.rangeCount) add(other.rangeStart(k), other.rangeEnd(k))
        return this
    }

    fun removeAll(other: CodePointSet): CodePointSet {
        for (k in 0 until other.rangeCount) remove(other.rangeStart(k), other.rangeEnd(k))
        return this
    }

    fun retainAll(other: CodePointSet): CodePointSet {
        val result = CodePointSet()
        for (a in 0 until rangeCount) {
            for (b in 0 until other.rangeCount) {
                val s = maxOf(rangeStart(a), other.rangeStart(b))
                val e = minOf(rangeEnd(a), other.rangeEnd(b))
                if (s <= e) result.add(s, e)
            }
        }
        list = result.list
        len = result.len
        return this
    }

    inline fun forEachCodePoint(action: (Int) -> Unit) {
        for (k in 0 until rangeCount) {
            for (c in rangeStart(k)..rangeEnd(k)) action(c)
        }
    }

    /** Replaces ranges [from, to) with [pairs]. */
    private fun replace(from: Int, to: Int, pairs: IntArray) {
        val newLen = len - 2 * (to - from) + pairs.size
        val out = if (newLen > list.size) IntArray(maxOf(newLen, list.size * 2)) else list
        if (out !== list) list.copyInto(out, 0, 0, 2 * from)
        list.copyInto(out, 2 * from + pairs.size, 2 * to, len)
        pairs.copyInto(out, 2 * from)
        list = out
        len = newLen
    }

    fun copy(): CodePointSet {
        val c = CodePointSet()
        c.list = list.copyOf(maxOf(len, 2))
        c.len = len
        return c
    }

    override fun equals(other: Any?): Boolean {
        if (other !is CodePointSet || other.len != len) return false
        for (i in 0 until len) if (list[i] != other.list[i]) return false
        return true
    }

    override fun hashCode(): Int {
        var h = len
        for (i in 0 until len) h = h * 31 + list[i]
        return h
    }
}

/** The NFC data collation needs: FCD values and canonical decompositions. */
internal interface NfcImpl {
    /** `(lead ccc << 8) | trail ccc` of [c]'s canonical decomposition. */
    fun getFCD16(c: Int): Int

    /** Appends [c]'s full canonical decomposition, canonically ordered within [out]'s trailing run. */
    fun decompose(text: CharSequence, start: Int, limit: Int): String

    /** Whether [c]'s canonical decomposition starts with a non-zero combining class. */
    fun hasLccc(c: Int): Boolean
}

/** Collation data: the root or a tailoring's mappings, ported from ICU4J 77.1's `CollationData`. */
internal class CollationData(val nfcImpl: NfcImpl) {
    lateinit var trie: CollationTrie
    var ce32s: IntArray = IntArray(0)
    var ces: LongArray = LongArray(0)
    var contexts: String = ""
    var base: CollationData? = null
    var jamoCE32s = IntArray(JAMO_CE32S_LENGTH)
    var numericPrimary = 0x12000000L
    lateinit var compressibleBytes: BooleanArray
    lateinit var unsafeBackwardSet: CodePointSet
    var fastLatinTable: CharArray? = null
    var fastLatinTableHeader: CharArray? = null
    var numScripts = 0
    var scriptsIndex = CharArray(0)
    var scriptStarts = CharArray(0)
    var rootElements: LongArray? = null

    fun getCE32(c: Int): Int = trie.get(c)

    fun getCE32FromSupplementary(c: Int): Int = trie.get(c)

    fun isDigit(c: Int): Boolean = if (c < 0x660) c in 0x30..0x39 else Collation.hasCE32Tag(getCE32(c), Collation.DIGIT_TAG)

    fun isUnsafeBackward(c: Int, numeric: Boolean): Boolean = unsafeBackwardSet.contains(c) || (numeric && isDigit(c))

    fun isCompressibleLeadByte(b: Int): Boolean = compressibleBytes[b]

    fun isCompressiblePrimary(p: Long): Boolean = isCompressibleLeadByte(p.toInt() ushr 24)

    fun getCE32FromContexts(index: Int): Int = (contexts[index].code shl 16) or contexts[index + 1].code

    fun getIndirectCE32(ce32: Int): Int = when (Collation.tagFromCE32(ce32)) {
        Collation.DIGIT_TAG -> ce32s[Collation.indexFromCE32(ce32)]
        Collation.LEAD_SURROGATE_TAG -> Collation.UNASSIGNED_CE32
        Collation.U0000_TAG -> ce32s[0]
        else -> ce32
    }

    fun getFinalCE32(ce32: Int): Int = if (Collation.isSpecialCE32(ce32)) getIndirectCE32(ce32) else ce32

    fun getCEFromOffsetCE32(c: Int, ce32: Int): Long {
        val dataCE = ces[Collation.indexFromCE32(ce32)]
        return Collation.makeCE(Collation.getThreeBytePrimaryForOffsetData(c, dataCE))
    }

    fun getFCD16(c: Int): Int = nfcImpl.getFCD16(c)

    /**
     * The single CE [c] maps to, through the base data for fallback mappings.
     *
     * @throws UnsupportedOperationException if [c] does not map to exactly one CE.
     */
    fun getSingleCE(c: Int): Long {
        var d: CollationData
        var ce32 = getCE32(c)
        if (ce32 == Collation.FALLBACK_CE32) {
            d = base!!
            ce32 = d.getCE32(c)
        } else {
            d = this
        }
        fun notOne(): Nothing = throw UnsupportedOperationException(
            "there is not exactly one collation element for U+" + c.toString(16).uppercase().padStart(4, '0'),
        )
        while (Collation.isSpecialCE32(ce32)) {
            when (Collation.tagFromCE32(ce32)) {
                Collation.LATIN_EXPANSION_TAG, Collation.BUILDER_DATA_TAG, Collation.PREFIX_TAG, Collation.CONTRACTION_TAG,
                Collation.HANGUL_TAG, Collation.LEAD_SURROGATE_TAG -> notOne()
                Collation.FALLBACK_TAG, Collation.RESERVED_TAG_3 -> throw IllegalStateException("unexpected CE32 tag")
                Collation.LONG_PRIMARY_TAG -> return Collation.ceFromLongPrimaryCE32(ce32)
                Collation.LONG_SECONDARY_TAG -> return Collation.ceFromLongSecondaryCE32(ce32)
                Collation.EXPANSION32_TAG -> if (Collation.lengthFromCE32(ce32) == 1) ce32 = d.ce32s[Collation.indexFromCE32(ce32)] else notOne()
                Collation.EXPANSION_TAG -> if (Collation.lengthFromCE32(ce32) == 1) return d.ces[Collation.indexFromCE32(ce32)] else notOne()
                Collation.DIGIT_TAG -> ce32 = d.ce32s[Collation.indexFromCE32(ce32)]
                Collation.U0000_TAG -> ce32 = d.ce32s[0]
                Collation.OFFSET_TAG -> return d.getCEFromOffsetCE32(c, ce32)
                Collation.IMPLICIT_TAG -> return Collation.unassignedCEFromCodePoint(c)
            }
        }
        return Collation.ceFromSimpleCE32(ce32)
    }

    fun getFirstPrimaryForGroup(script: Int): Long {
        val index = getScriptIndex(script)
        return if (index == 0) 0 else scriptStarts[index].code.toLong() shl 16
    }

    fun getLastPrimaryForGroup(script: Int): Long {
        val index = getScriptIndex(script)
        if (index == 0) return 0
        val limit = scriptStarts[index + 1].code.toLong()
        return (limit shl 16) - 1
    }

    fun getGroupForPrimary(pIn: Long): Int {
        val p = pIn shr 16
        if (p < scriptStarts[1].code || scriptStarts[scriptStarts.size - 1].code <= p) return -1
        var index = 1
        while (p >= scriptStarts[index + 1].code) ++index
        for (i in 0 until numScripts) if (scriptsIndex[i].code == index) return i
        for (i in 0 until MAX_NUM_SPECIAL_REORDER_CODES) if (scriptsIndex[numScripts + i].code == index) return ReorderCodes.FIRST + i
        return -1
    }

    private fun getScriptIndex(scriptIn: Int): Int {
        var script = scriptIn
        return when {
            script < 0 -> 0
            script < numScripts -> scriptsIndex[script].code
            script < ReorderCodes.FIRST -> 0
            else -> {
                script -= ReorderCodes.FIRST
                if (script < MAX_NUM_SPECIAL_REORDER_CODES) scriptsIndex[numScripts + script].code else 0
            }
        }
    }

    fun getEquivalentScripts(script: Int): IntArray {
        val index = getScriptIndex(script)
        if (index == 0) return IntArray(0)
        if (script >= ReorderCodes.FIRST) return intArrayOf(script)
        val list = (0 until numScripts).filter { scriptsIndex[it].code == index }
        return if (list.size == 1) intArrayOf(script) else list.toIntArray()
    }

    fun makeReorderRanges(reorder: IntArray, ranges: MutableList<Int>) = makeReorderRanges(reorder, false, ranges)

    private fun makeReorderRanges(reorder: IntArray, latinMustMove: Boolean, ranges: MutableList<Int>) {
        ranges.clear()
        var length = reorder.size
        if (length == 0 || (length == 1 && reorder[0] == USCRIPT_UNKNOWN)) return
        val table = IntArray(scriptStarts.size - 1)
        run {
            var index = scriptsIndex[numScripts + REORDER_RESERVED_BEFORE_LATIN - ReorderCodes.FIRST].code
            if (index != 0) table[index] = 0xff
            index = scriptsIndex[numScripts + REORDER_RESERVED_AFTER_LATIN - ReorderCodes.FIRST].code
            if (index != 0) table[index] = 0xff
        }
        var lowStart = scriptStarts[1].code
        var highLimit = scriptStarts[scriptStarts.size - 1].code
        var specials = 0
        for (i in 0 until length) {
            val reorderCode = reorder[i] - ReorderCodes.FIRST
            if (reorderCode in 0 until MAX_NUM_SPECIAL_REORDER_CODES) specials = specials or (1 shl reorderCode)
        }
        for (i in 0 until MAX_NUM_SPECIAL_REORDER_CODES) {
            val index = scriptsIndex[numScripts + i].code
            if (index != 0 && (specials and (1 shl i)) == 0) lowStart = addLowScriptRange(table, index, lowStart)
        }
        var skippedReserved = 0
        if (specials == 0 && reorder[0] == USCRIPT_LATIN && !latinMustMove) {
            val index = scriptsIndex[USCRIPT_LATIN].code
            val start = scriptStarts[index].code
            skippedReserved = start - lowStart
            lowStart = start
        }
        var hasReorderToEnd = false
        var i = 0
        while (i < length) {
            var script = reorder[i++]
            if (script == USCRIPT_UNKNOWN) {
                hasReorderToEnd = true
                while (i < length) {
                    script = reorder[--length]
                    require(script != USCRIPT_UNKNOWN) { "setReorderCodes(): duplicate UScript.UNKNOWN" }
                    require(script != ReorderCodes.DEFAULT) { "setReorderCodes(): UScript.DEFAULT together with other scripts" }
                    val index = getScriptIndex(script)
                    if (index == 0) continue
                    require(table[index] == 0) { "setReorderCodes(): duplicate or equivalent script ${scriptCodeString(script)}" }
                    highLimit = addHighScriptRange(table, index, highLimit)
                }
                break
            }
            require(script != ReorderCodes.DEFAULT) { "setReorderCodes(): UScript.DEFAULT together with other scripts" }
            val index = getScriptIndex(script)
            if (index == 0) continue
            require(table[index] == 0) { "setReorderCodes(): duplicate or equivalent script ${scriptCodeString(script)}" }
            lowStart = addLowScriptRange(table, index, lowStart)
        }
        for (k in 1 until scriptStarts.size - 1) {
            val leadByte = table[k]
            if (leadByte != 0) continue
            val start = scriptStarts[k].code
            if (!hasReorderToEnd && start > lowStart) lowStart = start
            lowStart = addLowScriptRange(table, k, lowStart)
        }
        if (lowStart > highLimit) {
            if ((lowStart - (skippedReserved and 0xff00)) <= highLimit) {
                makeReorderRanges(reorder, true, ranges)
                return
            }
            throw IllegalStateException("setReorderCodes(): reordering too many partial-primary-lead-byte scripts")
        }
        var offset = 0
        var k = 1
        while (true) {
            var nextOffset = offset
            while (k < scriptStarts.size - 1) {
                val newLeadByte = table[k]
                if (newLeadByte != 0xff) {
                    nextOffset = newLeadByte - (scriptStarts[k].code shr 8)
                    if (nextOffset != offset) break
                }
                ++k
            }
            if (offset != 0 || k < scriptStarts.size - 1) ranges += (scriptStarts[k].code shl 16) or (offset and 0xffff)
            if (k == scriptStarts.size - 1) break
            offset = nextOffset
            ++k
        }
    }

    private fun addLowScriptRange(table: IntArray, index: Int, lowStartIn: Int): Int {
        var lowStart = lowStartIn
        val start = scriptStarts[index].code
        if ((start and 0xff) < (lowStart and 0xff)) lowStart += 0x100
        table[index] = lowStart shr 8
        val limit = scriptStarts[index + 1].code
        return ((lowStart and 0xff00) + ((limit and 0xff00) - (start and 0xff00))) or (limit and 0xff)
    }

    private fun addHighScriptRange(table: IntArray, index: Int, highLimitIn: Int): Int {
        var highLimit = highLimitIn
        val limit = scriptStarts[index + 1].code
        if ((limit and 0xff) > (highLimit and 0xff)) highLimit -= 0x100
        val start = scriptStarts[index].code
        highLimit = ((highLimit and 0xff00) - ((limit and 0xff00) - (start and 0xff00))) or (start and 0xff)
        table[index] = highLimit shr 8
        return highLimit
    }

    private fun scriptCodeString(script: Int): String = if (script < ReorderCodes.FIRST) script.toString() else "0x" + script.toString(16)

    companion object {
        const val REORDER_RESERVED_BEFORE_LATIN = ReorderCodes.FIRST + 14
        const val REORDER_RESERVED_AFTER_LATIN = ReorderCodes.FIRST + 15
        const val MAX_NUM_SPECIAL_REORDER_CODES = 8
        const val JAMO_CE32S_LENGTH = 19 + 21 + 27
        const val USCRIPT_UNKNOWN = 103
        const val USCRIPT_LATIN = 25
    }
}

/** ICU's `Collator.ReorderCodes`: script reordering codes beyond the `UScript` codes. */
public object ReorderCodes {
    /** Reset to the default order. */
    public const val DEFAULT: Int = -1

    /** No reordering. */
    public const val NONE: Int = 103

    /** All scripts not explicitly listed. */
    public const val OTHERS: Int = 103

    /** Spaces. */
    public const val SPACE: Int = 0x1000

    /** The first special reorder code. */
    public const val FIRST: Int = SPACE

    /** Punctuation. */
    public const val PUNCTUATION: Int = 0x1001

    /** Symbols. */
    public const val SYMBOL: Int = 0x1002

    /** Currency symbols. */
    public const val CURRENCY: Int = 0x1003

    /** Digits. */
    public const val DIGIT: Int = 0x1004
}
