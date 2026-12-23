package com.oddlyclever.kucene.analysis.icu.translit

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.Normalizer2Data
import com.oddlyclever.kucene.analysis.icu.UnicodeSet
import com.oddlyclever.kucene.analysis.icu.internal.CaseMapSupport
import com.oddlyclever.kucene.analysis.icu.segmentation.DefaultWordBreakIterator
import com.oddlyclever.kucene.analysis.icu.segmentation.RuleBasedBreakIterator
import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript

internal class NullTransliterator : Transliterator("Any-Null") {
    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        offsets.start = offsets.limit
    }

    override fun getSourceSet(): UnicodeSet = UnicodeSet("[]")
}

internal class RemoveTransliterator : Transliterator("Any-Remove") {
    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        val len = offsets.limit - offsets.start
        if (len > 0) {
            text.replace(offsets.start, offsets.limit, "")
            offsets.limit = offsets.start
            offsets.contextLimit -= len
        }
    }
}

internal class NormalizationTransliterator(
    id: String,
    private val normalizer: Normalizer2,
    private val fcdOnly: Boolean = false,
) : Transliterator(id) {
    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        if (offsets.start >= offsets.limit) return
        // Expand run boundaries to normalization boundaries inside [start, limit) when safe, matching ICU4J
        val runStart = offsets.start
        val runLimit = offsets.limit
        val src = CharArray(runLimit - runStart)
        text.getChars(runStart, runLimit, src, 0)
        val input = src.concatToString()
        val transformed = if (fcdOnly) normalizeFcd(input) else normalizer.normalize(input)
        if (transformed != input) {
            text.replace(runStart, runLimit, transformed)
            val delta = transformed.length - (runLimit - runStart)
            offsets.limit += delta
            offsets.contextLimit += delta
        }
        offsets.start = offsets.limit
    }

    private fun normalizeFcd(input: String): String =
        Normalizer2Data.nfc.makeFcd(input)
}

internal class CaseMapTransliterator(
    id: String,
    private val kind: Kind,
) : Transliterator(id) {
    enum class Kind { LOWER, UPPER, TITLE, CASEFOLD }

    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        when (kind) {
            Kind.LOWER -> CaseMapSupport.handleLower(text, offsets)
            Kind.UPPER -> CaseMapSupport.handleUpper(text, offsets)
            Kind.TITLE -> CaseMapSupport.handleTitle(text, offsets)
            Kind.CASEFOLD -> CaseMapSupport.handleCaseFold(text, offsets)
        }
    }
}

internal class EscapeTransliterator(
    id: String,
    private val prefix: String,
    private val suffix: String,
    private val radix: Int,
    private val minDigits: Int,
    private val useGroovySurrogates: Boolean,
) : Transliterator(id) {
    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        var cursor = offsets.start
        var limit = offsets.limit
        val buf = StringBuilder()
        while (cursor < limit) {
            val cp = if (useGroovySurrogates) text.charAt(cursor).code else text.char32At(cursor)
            val charLen = if (useGroovySurrogates) 1 else Normalizer2.charCount(cp)
            buf.setLength(0)
            buf.append(prefix)
            val digits = cp.toString(radix).uppercase()
            repeat((minDigits - digits.length).coerceAtLeast(0)) { buf.append('0') }
            buf.append(digits)
            buf.append(suffix)
            val rep = buf.toString()
            text.replace(cursor, cursor + charLen, rep)
            val delta = rep.length - charLen
            cursor += rep.length
            limit += delta
            offsets.contextLimit += delta
        }
        offsets.limit = limit
        offsets.start = limit
    }
}

internal class UnescapeTransliterator(
    id: String,
    private val spec: CharArray,
) : Transliterator(id) {
    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        var start = offsets.start
        var limit = offsets.limit
        while (start < limit) {
            var matchLen = 0
            var decodedCp = -1
            var ipat = 0
            while (ipat < spec.size && spec[ipat] != END) {
                val prefixLen = spec[ipat++].code
                val suffixLen = spec[ipat++].code
                val radix = spec[ipat++].code
                val minDigits = spec[ipat++].code
                val maxDigits = spec[ipat++].code
                var s = start
                var match = true
                for (i in 0 until prefixLen) {
                    if (s >= limit || text.charAt(s) != spec[ipat + i]) {
                        match = false
                        break
                    }
                    s++
                }
                if (match) {
                    var u = 0
                    var digitCount = 0
                    while (s < limit && digitCount < maxDigits) {
                        val d = hexDigitValue(text.charAt(s), radix)
                        if (d < 0) break
                        u = u * radix + d
                        digitCount++
                        s++
                    }
                    match = digitCount >= minDigits && u <= 0x10FFFF
                    if (match) {
                        for (i in 0 until suffixLen) {
                            if (s >= limit || text.charAt(s) != spec[ipat + prefixLen + i]) {
                                match = false
                                break
                            }
                            s++
                        }
                    }
                    if (match) {
                        decodedCp = u
                        matchLen = s - start
                        break
                    }
                }
                ipat += prefixLen + suffixLen
            }
            if (decodedCp >= 0) {
                val rep = codePointToString(decodedCp)
                text.replace(start, start + matchLen, rep)
                val delta = rep.length - matchLen
                limit += delta
                offsets.contextLimit += delta
            }
            if (start < limit) {
                start += Normalizer2.charCount(text.char32At(start))
            }
        }
        offsets.limit = limit
        offsets.start = limit
    }

    private fun hexDigitValue(ch: Char, radix: Int): Int {
        val v = when (ch) {
            in '0'..'9' -> ch.code - '0'.code
            in 'a'..'f' -> ch.code - 'a'.code + 10
            in 'A'..'F' -> ch.code - 'A'.code + 10
            else -> -1
        }
        return if (v in 0 until radix) v else -1
    }

    companion object {
        const val END: Char = '\uFFFF'

        fun buildSpec(entries: List<SpecEntry>): CharArray {
            val out = ArrayList<Char>()
            for (e in entries) {
                out.add(e.prefix.length.toChar())
                out.add(e.suffix.length.toChar())
                out.add(e.radix.toChar())
                out.add(e.minDigits.toChar())
                out.add(e.maxDigits.toChar())
                for (c in e.prefix) out.add(c)
                for (c in e.suffix) out.add(c)
            }
            out.add(END)
            return out.toCharArray()
        }

        class SpecEntry(
            val prefix: String,
            val suffix: String,
            val radix: Int,
            val minDigits: Int,
            val maxDigits: Int,
        )
    }
}

internal class BreakTransliterator(id: String) : Transliterator(id) {
    private val bi = DefaultWordBreakIterator(cjkWords = true)
    private val insertion = " "

    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        if (offsets.start >= offsets.limit) return
        val sliceStart = offsets.start
        val sliceLen = offsets.limit - sliceStart
        val chars = CharArray(sliceLen)
        text.getChars(sliceStart, offsets.limit, chars, 0)
        bi.setText(chars, 0, sliceLen)

        val boundaries = ArrayList<Int>()
        var b = 0
        while (b != RuleBasedBreakIterator.DONE) {
            val absPos = sliceStart + b
            if (absPos >= offsets.limit) break
            if (absPos > 0) {
                val prevCp = text.char32At(absPos - 1)
                val nextCp = text.char32At(absPos)
                if (letterOrMarkSet.contains(prevCp) && letterOrMarkSet.contains(nextCp)) {
                    boundaries.add(absPos)
                }
            }
            b = bi.next()
        }
        var delta = 0
        for (i in boundaries.indices.reversed()) {
            val pos = boundaries[i]
            text.replace(pos, pos, insertion)
            delta += insertion.length
        }
        offsets.limit += delta
        offsets.contextLimit += delta
        offsets.start = offsets.limit
    }

    private companion object {
        val letterOrMarkSet: UnicodeSet by lazy { UnicodeSet("[[:Letter:][:Mark:]]") }
    }
}

internal class UnicodeNameTransliterator(id: String) : Transliterator(id) {
    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        val src = ICUTransliterators.currentSource()
            ?: throw UnsupportedOperationException("Transliterator \"$id\" requires kucene-analysis-icu-translit")
        var cursor = offsets.start
        var limit = offsets.limit
        while (cursor < limit) {
            val cp = text.char32At(cursor)
            val charLen = Normalizer2.charCount(cp)
            val name = src.unicodeName(cp)
                ?: throw UnsupportedOperationException(
                    "Unicode character names for \"$id\" require kucene-analysis-icu-translit",
                )
            if (name.isNotEmpty()) {
                val rep = "\\N{$name}"
                text.replace(cursor, cursor + charLen, rep)
                val delta = rep.length - charLen
                cursor += rep.length
                limit += delta
                offsets.contextLimit += delta
            } else {
                cursor += charLen
            }
        }
        offsets.limit = limit
        offsets.start = limit
    }
}

internal class NameUnicodeTransliterator(id: String) : Transliterator(id) {
    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        val src = ICUTransliterators.currentSource()
            ?: throw UnsupportedOperationException("Transliterator \"$id\" requires kucene-analysis-icu-translit")
        var cursor = offsets.start
        var limit = offsets.limit
        while (cursor < limit) {
            val c = text.charAt(cursor)
            if (c == '\\' && cursor + 2 < limit && text.charAt(cursor + 1) == 'N' && text.charAt(cursor + 2) == '{') {
                val close = findCloseBrace(text, cursor + 3, limit)
                if (close > cursor + 3) {
                    val nameBuf = CharArray(close - (cursor + 3))
                    text.getChars(cursor + 3, close, nameBuf, 0)
                    val name = nameBuf.concatToString()
                    val cp = src.codePointForName(name)
                    if (cp >= 0) {
                        val rep = codePointToString(cp)
                        val matchLen = (close + 1) - cursor
                        text.replace(cursor, cursor + matchLen, rep)
                        val delta = rep.length - matchLen
                        cursor += rep.length
                        limit += delta
                        offsets.contextLimit += delta
                        continue
                    } else if (src.unicodeName(0) == null) {
                        throw UnsupportedOperationException(
                            "Unicode character names for \"$id\" require kucene-analysis-icu-translit",
                        )
                    }
                }
            }
            cursor += Normalizer2.charCount(text.char32At(cursor))
        }
        offsets.limit = limit
        offsets.start = limit
    }

    private fun findCloseBrace(text: Replaceable, start: Int, limit: Int): Int {
        for (i in start until limit) {
            if (text.charAt(i) == '}') return i
            if (text.charAt(i) == '\n' || text.charAt(i) == '\r') return -1
        }
        return -1
    }
}

internal class AnyTransliterator(
    id: String,
    private val target: String,
    private val targetScript: Int,
) : Transliterator(id) {
    private val cache = HashMap<Int, Transliterator?>()
    private val wideTarget: Boolean = isWideScript(targetScript)

    override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
        val allStart = offsets.start
        var allLimit = offsets.limit
        var runStart = allStart
        var runLimit = allStart

        while (runLimit < allLimit) {
            var sc = UScript.INVALID_CODE
            var s = runLimit
            // Include preceding COMMON/INHERITED characters for context-sensitive scripts
            while (s > allStart) {
                val cp = text.char32At(s - 1)
                val psc = UScript.getScript(cp)
                if (psc != UScript.COMMON && psc != UScript.INHERITED) break
                s -= Normalizer2.charCount(cp)
            }
            runStart = s
            var e = runLimit
            while (e < allLimit) {
                val cp = text.char32At(e)
                val csc = UScript.getScript(cp)
                if (csc != UScript.COMMON && csc != UScript.INHERITED) {
                    if (sc == UScript.INVALID_CODE) {
                        sc = csc
                    } else if (csc != sc) {
                        break
                    }
                }
                e += Normalizer2.charCount(cp)
            }
            runLimit = e

            val t = getDelegate(sc)
            if (t != null) {
                val sub = Position(
                    offsets.contextStart,
                    offsets.contextLimit,
                    maxOf(allStart, runStart),
                    minOf(allLimit, runLimit),
                )
                val origSubLimit = sub.limit
                t.filteredTransliterate(text, sub, isIncremental)
                val delta = sub.limit - origSubLimit
                allLimit += delta
                offsets.contextLimit += delta
                runLimit += delta
            }
        }
        offsets.limit = allLimit
        offsets.start = allLimit
    }

    private fun getDelegate(script: Int): Transliterator? {
        if (script == targetScript || script == UScript.INVALID_CODE) {
            return if (wideTarget) null else widthFix()
        }
        if (cache.containsKey(script)) return cache[script]
        val scriptName = UScript.getName(script)
        val directId = "$scriptName-$target"
        var resolved = tryResolveOptional(directId) ?: run {
            val pivotLatin = UScript.LATIN
            if (script != pivotLatin && targetScript != pivotLatin) {
                val step1 = tryResolveOptional("$scriptName-Latin")
                val step2 = if (step1 != null) tryResolveOptional("Latin-$target") else null
                if (step1 != null && step2 != null) {
                    CompoundTransliterator("$scriptName-$target", listOf(step1, step2))
                } else {
                    null
                }
            } else {
                null
            }
        }
        if (resolved != null && !wideTarget) {
            resolved = CompoundTransliterator(resolved.id, listOf(widthFix(), resolved))
        }
        val finalDelegate = resolved ?: if (wideTarget) null else widthFix()
        cache[script] = finalDelegate
        return finalDelegate
    }

    private fun tryResolveOptional(candidateId: String): Transliterator? {
        return try {
            TransliteratorRegistry.getInstance(candidateId, FORWARD)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private companion object {
        val widthFixInstance: Transliterator by lazy {
            TransliteratorRegistry.getInstance("[[:dt=Nar:][:dt=Wide:]] nfkd", FORWARD)
        }

        fun widthFix(): Transliterator = widthFixInstance

        fun isWideScript(script: Int): Boolean =
            script == UScript.BOPOMOFO ||
                script == UScript.HAN ||
                script == UScript.HANGUL ||
                script == UScript.HIRAGANA ||
                script == UScript.KATAKANA
    }
}

internal fun codePointToString(cp: Int): String = if (cp < 0x10000) {
    cp.toChar().toString()
} else {
    val u = cp - 0x10000
    charArrayOf(((u ushr 10) + 0xD800).toChar(), ((u and 0x3FF) + 0xDC00).toChar()).concatToString()
}
