package com.oddlyclever.kucene.analysis.icu.translit

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.UnicodeSet

/**
 * Mutable UTF-16 text buffer abstraction corresponding to ICU4J's `com.ibm.icu.text.Replaceable`,
 * used by [Transliterator] and [com.oddlyclever.kucene.analysis.icu.ICUTransformFilter].
 */
public interface Replaceable {
    /** Total number of UTF-16 code units in this text. */
    public fun length(): Int

    /** Returns the UTF-16 code unit at [offset]. */
    public fun charAt(offset: Int): Char

    /**
     * Returns the Unicode code point containing the UTF-16 code unit at [offset] (combining
     * surrogate pairs regardless of whether [offset] points to the high or low surrogate).
     */
    public fun char32At(offset: Int): Int

    /** Copies `[srcStart, srcLimit)` into [dst] starting at [dstStart]. */
    public fun getChars(srcStart: Int, srcLimit: Int, dst: CharArray, dstStart: Int)

    /** Replaces the UTF-16 range `[start, limit)` with [text]. */
    public fun replace(start: Int, limit: Int, text: String)

    /** Replaces the UTF-16 range `[start, limit)` with `text[charsStart, charsStart + charsLen)`. */
    public fun replace(start: Int, limit: Int, text: CharArray, charsStart: Int, charsLen: Int)

    /** Copies `[start, limit)` to [dest] by inserting it without deleting the source range. */
    public fun copy(start: Int, limit: Int, dest: Int)
}

/**
 * In-memory [Replaceable] implementation backed by a [StringBuilder], matching ICU4J's
 * `ReplaceableString`.
 */
public class ReplaceableString(initial: String = "") : Replaceable {
    private val buf = StringBuilder(initial)

    override fun length(): Int = buf.length

    override fun charAt(offset: Int): Char = buf[offset]

    override fun char32At(offset: Int): Int {
        val c = buf[offset]
        if (c.isHighSurrogate() && offset + 1 < buf.length && buf[offset + 1].isLowSurrogate()) {
            return 0x10000 + ((c.code - 0xD800) shl 10) + (buf[offset + 1].code - 0xDC00)
        }
        if (c.isLowSurrogate() && offset > 0 && buf[offset - 1].isHighSurrogate()) {
            return 0x10000 + ((buf[offset - 1].code - 0xD800) shl 10) + (c.code - 0xDC00)
        }
        return c.code
    }

    override fun getChars(srcStart: Int, srcLimit: Int, dst: CharArray, dstStart: Int) {
        for (i in srcStart until srcLimit) {
            dst[dstStart + (i - srcStart)] = buf[i]
        }
    }

    override fun replace(start: Int, limit: Int, text: String) {
        val tail = buf.substring(limit)
        buf.setLength(start)
        buf.append(text)
        buf.append(tail)
    }

    override fun replace(start: Int, limit: Int, text: CharArray, charsStart: Int, charsLen: Int) {
        val tail = buf.substring(limit)
        buf.setLength(start)
        buf.append(text.concatToString(charsStart, charsStart + charsLen))
        buf.append(tail)
    }

    override fun copy(start: Int, limit: Int, dest: Int) {
        if (start >= limit) return
        val len = limit - start
        val tmp = CharArray(len)
        getChars(start, limit, tmp, 0)
        replace(dest, dest, tmp, 0, len)
    }

    override fun toString(): String = buf.toString()
}

/**
 * Cursor and context bounds passed through [Transliterator.filteredTransliterate] and
 * [Transliterator.handleTransliterate], matching ICU4J's `Transliterator.Position`.
 */
public class Position(
    public var contextStart: Int = 0,
    public var contextLimit: Int = 0,
    public var start: Int = 0,
    public var limit: Int = 0,
) {
    /** Copies all bounds (`contextStart`, `contextLimit`, `start`, `limit`) from [pos]. */
    public fun set(pos: Position) {
        contextStart = pos.contextStart
        contextLimit = pos.contextLimit
        start = pos.start
        limit = pos.limit
    }
}

/** Raw ICU transliteration rule source and base direction returned by [ICUTransliteratorSource]. */
public data class RuleResource(
    public val rules: String,
    public val direction: Int,
)

/**
 * Optional provider of ICU built-in rule resources, alias definitions, and Unicode character
 * names (supplied by `kucene-analysis-icu-translit` via [ICUTransliterators.register]).
 */
public interface ICUTransliteratorSource {
    /** Returns the canonical target ID if [canonicalId] is an alias, or `null`. */
    public fun aliasTarget(canonicalId: String): String?

    /** Returns the rule definition if [canonicalId] is a built-in rule entry, or `null`. */
    public fun ruleResource(canonicalId: String): RuleResource?

    /** All public rule and alias IDs provided by this source. */
    public fun availableRuleIDs(): Set<String>

    /** Returns the Unicode character name for [codePoint], or `null` if unavailable. */
    public fun unicodeName(codePoint: Int): String? = null

    /** Returns the code point named [name], or `-1` if unavailable. */
    public fun codePointForName(name: String): Int = -1
}

/** Global registration point for optional ICU transliteration rule packs. */
public object ICUTransliterators {
    private var source: ICUTransliteratorSource? = null

    /** Registers [translitSource] as the active provider for built-in ICU rule transliterators. */
    public fun register(translitSource: ICUTransliteratorSource) {
        source = translitSource
    }

    internal fun currentSource(): ICUTransliteratorSource? = source

    internal fun clear() {
        source = null
    }
}

/**
 * Pure-Kotlin transliteration engine matching Apache Lucene's use of `com.ibm.icu.text.Transliterator`:
 * supports algorithmic built-ins (`Null`, `Remove`, `NFC`/`NFD`/`NFKC`/`NFKD`/`FCD`/`FCC`,
 * `Lower`/`Upper`/`Title`/`CaseFold`, `Any-Hex*`/`Hex-Any*`, `Any-BreakInternal`, `Any-*`),
 * compound `;` transforms with per-step and global [UnicodeSet] filters, custom rule compilation
 * via [createFromRules], and optional ICU rule packs registered through [ICUTransliterators].
 */
public abstract class Transliterator protected constructor(
    public val id: String,
    private var filter: UnicodeSet? = null,
) {
    /** Transliterates the entire [text] and returns the transformed string. */
    public fun transliterate(text: String): String {
        val r = ReplaceableString(text)
        val pos = Position(0, text.length, 0, text.length)
        filteredTransliterate(r, pos, incremental = false)
        return r.toString()
    }

    /**
     * Transliterates the slice `[index.start, index.limit)` of [text] using [filter] if set,
     * updating [index] in place to reflect inserted/deleted characters.
     */
    public open fun filteredTransliterate(text: Replaceable, index: Position, incremental: Boolean) {
        val activeFilter = filter
        if (activeFilter == null) {
            handleTransliterate(text, index, incremental)
            index.limit = index.start
            return
        }

        var globalLimit = index.limit
        val log = Position()
        var isIncrementalRun = false

        while (true) {
            // Advance start over characters NOT in the filter
            while (index.start < globalLimit) {
                val cp = text.char32At(index.start)
                if (activeFilter.contains(cp)) break
                index.start += Normalizer2.charCount(cp)
            }
            if (index.start >= globalLimit) break

            val spanStart = index.start
            var spanEnd = spanStart
            while (spanEnd < globalLimit && activeFilter.contains(text.char32At(spanEnd))) {
                spanEnd += Normalizer2.charCount(text.char32At(spanEnd))
            }

            isIncrementalRun = incremental && spanEnd == globalLimit
            log.contextStart = index.contextStart
            log.contextLimit = index.contextLimit
            log.start = spanStart
            log.limit = spanEnd

            handleTransliterate(text, log, isIncrementalRun)

            val delta = log.limit - spanEnd
            index.start = log.start
            globalLimit += delta
            index.limit = globalLimit
            index.contextLimit += delta
            if (isIncrementalRun) break
            if (index.start > globalLimit) break
        }
        index.limit = globalLimit
    }

    /** Performs the actual transformation on `[offsets.start, offsets.limit)` within `[offsets.contextStart, offsets.contextLimit)`. */
    protected abstract fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean)

    /** Returns the [UnicodeSet] filter applied to this transliterator, or `null` if unfiltered. */
    public fun getFilter(): UnicodeSet? = filter

    /** Sets the [UnicodeSet] filter limiting which characters are passed to [handleTransliterate]. */
    public fun setFilter(filter: UnicodeSet?) {
        this.filter = filter
    }

    /** Returns the set of characters modified or matched by this transliterator. */
    public open fun getSourceSet(): UnicodeSet =
        if (filter != null) filter!! else UnicodeSet.fromRanges(intArrayOf(0, 0x10FFFF))

    /** Returns the inverse of this transliterator ([REVERSE] of [id]). */
    public fun getInverse(): Transliterator = getInstance(id, REVERSE)

    public companion object {
        /** Forward direction (`0`), matching `Transliterator.FORWARD`. */
        public const val FORWARD: Int = 0

        /** Reverse direction (`1`), matching `Transliterator.REVERSE`. */
        public const val REVERSE: Int = 1

        /** Returns a [Transliterator] for [id] in [dir] (`FORWARD` or `REVERSE`). */
        public fun getInstance(id: String, dir: Int = FORWARD): Transliterator =
            TransliteratorRegistry.getInstance(id, dir)

        /** Compiles a rule-based [Transliterator] from ICU rule source [rules] in [dir]. */
        public fun createFromRules(id: String, rules: String, dir: Int = FORWARD): Transliterator =
            TransliteratorParser.createFromRules(id, rules, dir)

        /** Returns the set of currently registered and built-in transliterator IDs. */
        public fun getAvailableIDs(): Set<String> = TransliteratorRegistry.getAvailableIDs()

        /** Registers [trans] in the global registry under its [Transliterator.id]. */
        public fun registerInstance(trans: Transliterator) {
            TransliteratorRegistry.registerInstance(trans)
        }
    }
}
