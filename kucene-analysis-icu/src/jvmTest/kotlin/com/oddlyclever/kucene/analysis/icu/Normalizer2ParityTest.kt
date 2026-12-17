package com.oddlyclever.kucene.analysis.icu

import com.ibm.icu.text.Normalizer2 as IcuNormalizer2
import org.apache.lucene.analysis.icu.ICUFoldingFilter
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Kucene's [Normalizer2] against ICU4J 77.1 (Unicode 16.0.0, Lucene 10.6's ICU) for `nfc`, `nfkc` and `nfkc_cf` in
 * both modes and against Lucene's own `utr30` folding normalizer: every code point alone, every code point after a
 * base letter and before a combining mark, and random strings weighted toward combining sequences.
 */
class Normalizer2ParityTest {
    private val cases: List<Pair<String, Pair<IcuNormalizer2, Normalizer2>>> = listOf(
        "nfc compose" to (IcuNormalizer2.getNFCInstance() to Normalizer2.getInstance("nfc", Normalizer2.Mode.Compose)),
        "nfc decompose" to (IcuNormalizer2.getNFDInstance() to Normalizer2.getInstance("nfc", Normalizer2.Mode.Decompose)),
        "nfkc compose" to (IcuNormalizer2.getNFKCInstance() to Normalizer2.getInstance("nfkc", Normalizer2.Mode.Compose)),
        "nfkc decompose" to (IcuNormalizer2.getNFKDInstance() to Normalizer2.getInstance("nfkc", Normalizer2.Mode.Decompose)),
        "nfkc_cf compose" to (IcuNormalizer2.getNFKCCasefoldInstance() to Normalizer2.getInstance("nfkc_cf", Normalizer2.Mode.Compose)),
        "nfkc_cf decompose" to (IcuNormalizer2.getInstance(null, "nfkc_cf", IcuNormalizer2.Mode.DECOMPOSE) to Normalizer2.getInstance("nfkc_cf", Normalizer2.Mode.Decompose)),
        "nfkc_scf compose" to (IcuNormalizer2.getInstance(null, "nfkc_scf", IcuNormalizer2.Mode.COMPOSE) to Normalizer2.getInstance("nfkc_scf", Normalizer2.Mode.Compose)),
        "nfkc_scf decompose" to (IcuNormalizer2.getInstance(null, "nfkc_scf", IcuNormalizer2.Mode.DECOMPOSE) to Normalizer2.getInstance("nfkc_scf", Normalizer2.Mode.Decompose)),
        "utr30" to (ICUFoldingFilter.NORMALIZER to Normalizer2.UTR30),
    )

    private fun hex(s: String) = s.codePoints().toArray().joinToString(" ") { it.toString(16) }

    private fun check(name: String, icu: IcuNormalizer2, kucene: Normalizer2, input: String) {
        val expected = icu.normalize(input)
        val actual = kucene.normalize(input)
        if (expected != actual) assertEquals(hex(expected), hex(actual), "$name of [${hex(input)}]")
        assertEquals(icu.spanQuickCheckYes(input), kucene.spanQuickCheckYes(input), "$name spanQuickCheckYes of [${hex(input)}]")
    }

    @Test
    fun everyCodePointHasIcusBoundaries() {
        for ((name, pair) in cases) {
            val (icu, kucene) = pair
            for (cp in 0..0x10FFFF) {
                assertEquals(icu.hasBoundaryBefore(cp), kucene.hasBoundaryBefore(cp), "$name hasBoundaryBefore U+${cp.toString(16)}")
                assertEquals(icu.hasBoundaryAfter(cp), kucene.hasBoundaryAfter(cp), "$name hasBoundaryAfter U+${cp.toString(16)}")
            }
        }
    }

    @Test
    fun filteredNormalizerMatchesIcu() {
        for (pattern in listOf("[^åäöÅÄÖ]", "[a-z\\u00C0-\\u024F]", "[[a-z]-[aeiou]]", "[\\x{1D400}-\\x{1D7FF}é]")) {
            val icu = com.ibm.icu.text.FilteredNormalizer2(ICUFoldingFilter.NORMALIZER, com.ibm.icu.text.UnicodeSet(pattern))
            val kucene = FilteredNormalizer2(Normalizer2.UTR30, UnicodeSet(pattern))
            for (text in listOf("Ångström är ÖÄ", "café naïve ÉCOLE", "𝐀𝐁𝐂 x\u0301y", "ﬁﬂ ＡＢＣ ①②", "")) {
                check("filtered $pattern", icu, kucene, text)
            }
        }
    }

    @Test
    fun everyCodePointMatchesIcu() {
        for ((name, pair) in cases) {
            val (icu, kucene) = pair
            for (cp in 0..0x10FFFF) {
                if (cp in 0xD800..0xDFFF) continue
                val s = String(Character.toChars(cp))
                check(name, icu, kucene, s)
                check(name, icu, kucene, "a$ś")
                check(name, icu, kucene, "ᄀ$s")
            }
        }
    }

    @Test
    fun randomStringsMatchIcu() {
        val random = Random(30)
        val combining = (0x300..0x36F) + (0x591..0x5C7) + (0x64B..0x65F) + (0x93C..0x94D) + (0x1AB0..0x1ACE) + (0x20D0..0x20F0) + (0x302A..0x302F) + (0x3099..0x309A)
        val bases = ('a'..'z').map { it.code } + (0xC0..0x24F) + (0x370..0x3FF) + (0x400..0x4FF) + (0x1100..0x1112) + (0x1161..0x1175) + (0x11A8..0x11C2) +
            (0xAC00..0xAC40) + (0x3040..0x30FF) + (0xFF00..0xFFEF) + (0x1E00..0x1EFF) + (0x2160..0x217F) + (0x1D400..0x1D44F) + (0x200B..0x200F) + (0xFE00..0xFE0F)
        repeat(60_000) {
            val sb = StringBuilder()
            repeat(1 + random.nextInt(8)) {
                val cp = when (random.nextInt(4)) {
                    0 -> combining[random.nextInt(combining.size)]
                    1, 2 -> bases[random.nextInt(bases.size)]
                    else -> random.nextInt(0x30000).let { if (it in 0xD800..0xDFFF) 0x41 else it }
                }
                sb.appendCodePoint(cp)
            }
            val s = sb.toString()
            for ((name, pair) in cases) check(name, pair.first, pair.second, s)
        }
    }
}
