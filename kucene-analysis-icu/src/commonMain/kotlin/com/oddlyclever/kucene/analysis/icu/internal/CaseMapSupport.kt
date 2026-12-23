package com.oddlyclever.kucene.analysis.icu.internal

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.UnicodeSet
import com.oddlyclever.kucene.analysis.icu.translit.Position
import com.oddlyclever.kucene.analysis.icu.translit.Replaceable
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Unicode 16.0.0 root case-mapping lookup and contextual `Transliterator` execution matching ICU4J
 * 77.1's `LowercaseTransliterator`, `UppercaseTransliterator`, `TitlecaseTransliterator`, and
 * `CaseFoldTransliterator`.
 */
internal object CaseMapSupport {
    private val casedSet: UnicodeSet by lazy { UnicodeSet("[:Cased:]") }
    private val caseIgnorableSet: UnicodeSet by lazy { UnicodeSet("[:Case_Ignorable:]") }

    private class Tables(
        val lower: Map<Int, String>,
        val upper: Map<Int, String>,
        val title: Map<Int, String>,
        val fold: Map<Int, String>,
    )

    private val tables: Tables by lazy { loadTables() }

    @OptIn(ExperimentalEncodingApi::class)
    private fun loadTables(): Tables {
        val totalLen = CaseMapData.PAYLOAD_CHUNKS.sumOf { it.length }
        val joined = StringBuilder(totalLen)
        for (chunk in CaseMapData.PAYLOAD_CHUNKS) joined.append(chunk)
        val raw = RawInflate.inflate(Base64.decode(joined.toString()), CaseMapData.RAW_SIZE)
        var pos = 0

        fun readVarInt(): Int {
            var result = 0
            var shift = 0
            while (true) {
                val b = raw[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
        }

        fun readTable(): Map<Int, String> {
            val count = readVarInt()
            val map = HashMap<Int, String>(count * 2)
            var cp = 0
            repeat(count) {
                cp += readVarInt()
                val byteLen = readVarInt()
                val str = raw.decodeToString(pos, pos + byteLen)
                pos += byteLen
                map[cp] = str
            }
            return map
        }

        return Tables(
            lower = readTable(),
            upper = readTable(),
            title = readTable(),
            fold = readTable(),
        )
    }

    fun toLower(text: String): String {
        val buf = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = Normalizer2.codePointAt(text, i)
            val charLen = Normalizer2.charCount(cp)
            if (cp == 0x03A3 && isFinalSigmaContext(text, i, i + charLen, 0, text.length)) {
                buf.append('\u03C2')
            } else {
                val mapped = tables.lower[cp]
                if (mapped != null) {
                    buf.append(mapped)
                } else {
                    buf.append(text, i, i + charLen)
                }
            }
            i += charLen
        }
        return buf.toString()
    }

    fun toUpper(text: String): String = mapUnconditional(text, tables.upper)

    fun foldCase(text: String): String = mapUnconditional(text, tables.fold)

    fun toTitle(text: String): String {
        val buf = StringBuilder(text.length)
        var i = 0
        var doTitle = true
        while (i < text.length) {
            val cp = Normalizer2.codePointAt(text, i)
            val charLen = Normalizer2.charCount(cp)
            val isCased = casedSet.contains(cp)
            val isIgn = caseIgnorableSet.contains(cp)
            if (doTitle) {
                val mapped = tables.title[cp]
                if (mapped != null) {
                    buf.append(mapped)
                } else {
                    buf.append(text, i, i + charLen)
                }
            } else if (cp == 0x03A3 && isFinalSigmaContext(text, i, i + charLen, 0, text.length)) {
                buf.append('\u03C2')
            } else {
                val mapped = tables.lower[cp]
                if (mapped != null) {
                    buf.append(mapped)
                } else {
                    buf.append(text, i, i + charLen)
                }
            }
            doTitle = !isCased && !isIgn
            i += charLen
        }
        return buf.toString()
    }

    fun handleLower(text: Replaceable, offsets: Position) {
        var i = offsets.start
        while (i < offsets.limit) {
            val cp = text.char32At(i)
            val charLen = Normalizer2.charCount(cp)
            val mapped = if (cp == 0x03A3 && isFinalSigmaContext(text, i, i + charLen, offsets.contextStart, offsets.contextLimit)) {
                "\u03C2"
            } else {
                tables.lower[cp]
            }
            if (mapped != null) {
                text.replace(i, i + charLen, mapped)
                val delta = mapped.length - charLen
                offsets.limit += delta
                offsets.contextLimit += delta
                i += mapped.length
            } else {
                i += charLen
            }
        }
        offsets.start = offsets.limit
    }

    fun handleUpper(text: Replaceable, offsets: Position) {
        handleUnconditional(text, offsets, tables.upper)
    }

    fun handleCaseFold(text: Replaceable, offsets: Position) {
        handleUnconditional(text, offsets, tables.fold)
    }

    fun handleTitle(text: Replaceable, offsets: Position) {
        if (offsets.start >= offsets.limit) return
        // Determine initial doTitle by scanning backwards past Case_Ignorable toward contextStart
        var doTitle = true
        var back = offsets.start - 1
        while (back >= offsets.contextStart) {
            val c = text.char32At(back)
            val isCased = casedSet.contains(c)
            val isIgn = caseIgnorableSet.contains(c)
            if (isCased || !isIgn) {
                doTitle = !isCased && !isIgn
                break
            }
            back -= Normalizer2.charCount(c)
        }

        var i = offsets.start
        while (i < offsets.limit) {
            val cp = text.char32At(i)
            val charLen = Normalizer2.charCount(cp)
            val isCased = casedSet.contains(cp)
            val isIgn = caseIgnorableSet.contains(cp)
            val mapped = if (doTitle) {
                tables.title[cp]
            } else if (cp == 0x03A3 && isFinalSigmaContext(text, i, i + charLen, offsets.contextStart, offsets.contextLimit)) {
                "\u03C2"
            } else {
                tables.lower[cp]
            }
            doTitle = !isCased && !isIgn
            if (mapped != null) {
                text.replace(i, i + charLen, mapped)
                val delta = mapped.length - charLen
                offsets.limit += delta
                offsets.contextLimit += delta
                i += mapped.length
            } else {
                i += charLen
            }
        }
        offsets.start = offsets.limit
    }

    private fun handleUnconditional(text: Replaceable, offsets: Position, map: Map<Int, String>) {
        var i = offsets.start
        while (i < offsets.limit) {
            val cp = text.char32At(i)
            val charLen = Normalizer2.charCount(cp)
            val mapped = map[cp]
            if (mapped != null) {
                text.replace(i, i + charLen, mapped)
                val delta = mapped.length - charLen
                offsets.limit += delta
                offsets.contextLimit += delta
                i += mapped.length
            } else {
                i += charLen
            }
        }
        offsets.start = offsets.limit
    }

    private fun mapUnconditional(text: String, map: Map<Int, String>): String {
        val buf = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = Normalizer2.codePointAt(text, i)
            val charLen = Normalizer2.charCount(cp)
            val mapped = map[cp]
            if (mapped != null) {
                buf.append(mapped)
            } else {
                buf.append(text, i, i + charLen)
            }
            i += charLen
        }
        return buf.toString()
    }

    private fun isFinalSigmaContext(
        text: CharSequence,
        cpStart: Int,
        cpEnd: Int,
        ctxStart: Int,
        ctxLimit: Int,
    ): Boolean {
        var precededByCased = false
        var back = cpStart
        while (back > ctxStart) {
            val prevCp = Normalizer2.codePointBefore(text, back)
            back -= Normalizer2.charCount(prevCp)
            if (casedSet.contains(prevCp)) {
                precededByCased = true
                break
            }
            if (!caseIgnorableSet.contains(prevCp)) break
        }
        if (!precededByCased) return false

        var fwd = cpEnd
        while (fwd < ctxLimit) {
            val nextCp = Normalizer2.codePointAt(text, fwd)
            if (casedSet.contains(nextCp)) return false
            if (!caseIgnorableSet.contains(nextCp)) break
            fwd += Normalizer2.charCount(nextCp)
        }
        return true
    }

    private fun isFinalSigmaContext(
        text: Replaceable,
        cpStart: Int,
        cpEnd: Int,
        ctxStart: Int,
        ctxLimit: Int,
    ): Boolean {
        var precededByCased = false
        var back = cpStart - 1
        while (back >= ctxStart) {
            val prevCp = text.char32At(back)
            if (casedSet.contains(prevCp)) {
                precededByCased = true
                break
            }
            if (!caseIgnorableSet.contains(prevCp)) break
            back -= Normalizer2.charCount(prevCp)
        }
        if (!precededByCased) return false

        var fwd = cpEnd
        while (fwd < ctxLimit) {
            val nextCp = text.char32At(fwd)
            if (casedSet.contains(nextCp)) return false
            if (!caseIgnorableSet.contains(nextCp)) break
            fwd += Normalizer2.charCount(nextCp)
        }
        return true
    }
}
