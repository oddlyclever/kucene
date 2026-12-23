package com.oddlyclever.kucene.analysis.icu.collation

/** CE32 lookup by code point, and by UTF-16 code unit for lead surrogates: the collation data's trie. */
internal interface CollationTrie {
    fun get(c: Int): Int

    fun getFromU16SingleLead(c: Char): Int
}

/**
 * A writable code point map with separate lead-surrogate code unit values, the part of ICU4J's `Trie2Writable` the
 * collation builder uses. Built data looks values up in it directly.
 */
internal class MutableTrie(private val initialValue: Int, private val errorValue: Int) : CollationTrie {
    private val blocks = arrayOfNulls<IntArray>(0x110000 shr BLOCK_SHIFT)
    private val leadUnits = IntArray(0x400) { initialValue }

    /** One same-value range of code points. */
    class Range(val start: Int, val end: Int, val value: Int)

    override fun get(c: Int): Int {
        if (c < 0 || c > 0x10ffff) return errorValue
        val block = blocks[c shr BLOCK_SHIFT] ?: return initialValue
        return block[c and BLOCK_MASK]
    }

    override fun getFromU16SingleLead(c: Char): Int = if (c.isHighSurrogate()) leadUnits[c.code - 0xd800] else get(c.code)

    fun set(c: Int, value: Int) {
        require(c in 0..0x10ffff) { "Invalid code point." }
        val i = c shr BLOCK_SHIFT
        val block = blocks[i] ?: IntArray(BLOCK_SIZE) { initialValue }.also { blocks[i] = it }
        block[c and BLOCK_MASK] = value
    }

    fun setRange(start: Int, end: Int, value: Int, overwrite: Boolean) {
        require(start in 0..0x10ffff && end in 0..0x10ffff && start <= end) { "Invalid code point range." }
        for (c in start..end) {
            if (overwrite || get(c) == initialValue) set(c, value)
        }
    }

    fun setForLeadSurrogateCodeUnit(lead: Char, value: Int) {
        leadUnits[lead.code - 0xd800] = value
    }

    /** Same-value ranges over all code points, in order (lead-surrogate code unit values excluded). */
    fun ranges(): List<Range> = ranges(0, 0x10ffff)

    /** Same-value ranges over the 1024 supplementary code points whose lead surrogate is [lead]. */
    fun rangesForLeadSurrogate(lead: Char): List<Range> {
        val start = 0x10000 + ((lead.code - 0xd800) shl 10)
        return ranges(start, start + 0x3ff)
    }

    private fun ranges(from: Int, to: Int): List<Range> {
        val out = ArrayList<Range>()
        var start = from
        var value = get(from)
        var c = from + 1
        while (c <= to) {
            val block = blocks[c shr BLOCK_SHIFT]
            if (block == null && (c and BLOCK_MASK) == 0 && value == initialValue) {
                c = minOf(to + 1, c + BLOCK_SIZE)
                continue
            }
            val v = block?.get(c and BLOCK_MASK) ?: initialValue
            if (v != value) {
                out += Range(start, c - 1, value)
                start = c
                value = v
            }
            ++c
        }
        out += Range(start, to, value)
        return out
    }

    private companion object {
        const val BLOCK_SHIFT = 8
        const val BLOCK_SIZE = 1 shl BLOCK_SHIFT
        const val BLOCK_MASK = BLOCK_SIZE - 1
    }
}
