package com.oddlyclever.kucene.analysis.icu

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Builds `internal/NormalizationData.kt` from the normalization sources ICU and Lucene compile into their binary
 * data, as ICU's `gennorm2` does, and checks the committed file is current. Run with `-Pregenerate=true` (or the
 * `REGENERATE_ICU_DATA` environment variable) to rewrite it.
 *
 * - `nfc`, `nfkc`, `nfkc_cf`, `nfkc_scf`: ICU 77's `nfc.txt`, then `nfkc.txt`, then `nfkc_cf.txt` or `nfkc_scf.txt`
 *   (Unicode 16.0.0), the data of ICU's built-in normalizers that Lucene 10.6's `ICUNormalizer2Filter` uses.
 * - `utr30`: Lucene 10.6's `lucene/analysis/icu/src/data/utr30/` files read in name order (its five folding files,
 *   then its `nfc.txt`, in which decompositions containing a diacritic are one-way, `nfkc.txt` and `nfkc_cf.txt`),
 *   the source of the `utr30.nrm` behind `ICUFoldingFilter`.
 *
 * Where two files map the same code point, the later one wins, as in `gennorm2`. The quick-check properties, which
 * `gennorm2` derives in ways its data files do not spell out, are read from ICU4J 77.1 itself.
 */
class NormalizationDataGeneratorTest {
    private val root = File(javaClass.getResource("/icu-data")!!.toURI())
    private val target = File("src/commonMain/kotlin/com/oddlyclever/kucene/analysis/icu/internal/NormalizationData.kt")

    private class Data {
        val ccc = HashMap<Int, Int>()
        val mappings = HashMap<Int, IntArray>()
        val roundTrip = HashMap<Int, Boolean>()
    }

    private fun load(files: List<File>): Data {
        val data = Data()
        val line = Regex("^([0-9A-Fa-f]+)(?:\\.\\.([0-9A-Fa-f]+))?\\s*([:>=-])\\s*(.*)$")
        for (file in files) {
            for (raw in file.readLines()) {
                val text = raw.substringBefore('#').trim()
                if (text.isEmpty() || text.startsWith("*")) continue
                val m = line.matchEntire(text) ?: error("${file.name}: unreadable line: $raw")
                val first = m.groupValues[1].toInt(16)
                val last = if (m.groupValues[2].isEmpty()) first else m.groupValues[2].toInt(16)
                val op = m.groupValues[3]
                val rest = m.groupValues[4].trim()
                for (cp in first..last) {
                    if (op == ":") {
                        data.ccc[cp] = rest.toInt()
                    } else if (op == "-") {
                        // "maps to itself": removes a mapping an earlier file gave the code point.
                        data.mappings.remove(cp)
                        data.roundTrip.remove(cp)
                    } else {
                        data.mappings[cp] = if (rest.isEmpty()) IntArray(0) else rest.split(Regex("\\s+")).map { it.toInt(16) }.toIntArray()
                        data.roundTrip[cp] = op == "="
                    }
                }
            }
        }
        return data
    }

    private class Built(val ccc: Map<Int, Int>, val decompositions: Map<Int, IntArray>, val compositions: Map<Long, Int>)

    private fun build(data: Data): Built {
        val full = HashMap<Int, IntArray>()
        fun decompose(cp: Int, depth: Int): IntArray {
            require(depth < 32) { "U+%04X does not terminate".format(cp) }
            full[cp]?.let { return it }
            val mapping = data.mappings[cp] ?: return intArrayOf(cp)
            val out = ArrayList<Int>()
            for (x in mapping) {
                if (isHangulSyllable(x)) out += hangul(x).toList() else if (x == cp) out += x else out += decompose(x, depth + 1).toList()
            }
            return out.toIntArray().also { full[cp] = it }
        }
        for (cp in data.mappings.keys) decompose(cp, 0)
        val compositions = HashMap<Long, Int>()
        for ((cp, v) in data.mappings) {
            if (data.roundTrip[cp] == true && v.size == 2) compositions[pairKey(v[0], v[1])] = cp
        }
        return Built(data.ccc, full, compositions)
    }

    private fun isHangulSyllable(cp: Int) = cp in 0xAC00 until 0xAC00 + 11172

    private fun hangul(cp: Int): IntArray {
        val i = cp - 0xAC00
        val l = 0x1100 + i / 588
        val v = 0x1161 + (i % 588) / 28
        val t = i % 28
        return if (t == 0) intArrayOf(l, v) else intArrayOf(l, v, 0x11A7 + t)
    }

    private fun pairKey(a: Int, b: Int): Long = (a.toLong() shl 21) or b.toLong()

    private fun hex(cp: Int) = cp.toString(16)

    /** `cp=hex hex;` entries for every code point whose full decomposition in [now] differs from [base]. */
    private fun decompositionDelta(base: Map<Int, IntArray>, now: Map<Int, IntArray>): String {
        val sb = StringBuilder()
        for (cp in (base.keys + now.keys).toSortedSet()) {
            val b = base[cp] ?: intArrayOf(cp)
            val n = now[cp] ?: intArrayOf(cp)
            if (b.contentEquals(n)) continue
            sb.append(hex(cp)).append('=').append(n.joinToString(" ") { hex(it) }).append(';')
        }
        return sb.toString()
    }

    /** `+a b c;` for compositions [now] adds over [base] and `-c;` for composites it drops. */
    private fun compositionDelta(base: Map<Long, Int>, now: Map<Long, Int>): String {
        val sb = StringBuilder()
        for ((k, c) in now.entries.sortedBy { it.value }) {
            if (base[k] != c) sb.append('+').append(hex((k ushr 21).toInt())).append(' ').append(hex((k and 0x1FFFFF).toInt())).append(' ').append(hex(c)).append(';')
        }
        for ((k, c) in base.entries.sortedBy { it.value }) {
            if (now[k] != c) sb.append('-').append(hex(c)).append(';')
        }
        return sb.toString()
    }

    /**
     * Per-code-point quick-check properties of one ICU data set, read from ICU4J 77.1's own `Normalizer2Impl` (the
     * data of Lucene 10.6's ICU), as `first last flags lcc tcc dcc;` ranges. They drive `spanQuickCheckYes`,
     * `hasBoundaryBefore` and `hasBoundaryAfter`, which decide where `ICUNormalizer2CharFilter` cuts its input and so
     * where it records offset corrections. Flags: 1 compose-yes with ccc 0, 2 "maybe" or non-zero ccc (norm16 at or
     * above minMaybeNo), 4 "maybe", 8 compose boundary before, 16 compose boundary after, 32 decompose fast-path yes,
     * 64 decompose yes, 128 decompose boundary before, 256 decompose boundary after.
     */
    private fun quickCheckProperties(normalizer: com.ibm.icu.text.Normalizer2): String {
        val impl = (normalizer as com.ibm.icu.impl.Norm2AllModes.Normalizer2WithImpl).impl
        val cls = impl.javaClass
        fun field(name: String) = cls.getDeclaredField(name).apply { isAccessible = true }.getInt(impl)
        val minNoNo = field("minNoNo")
        val minMaybeNo = field("minMaybeNo")
        val minCompNoMaybeCP = field("minCompNoMaybeCP")
        val minDecompNoCP = field("minDecompNoCP")
        val mostDecompYes = cls.getDeclaredMethod("isMostDecompYesAndZeroCC", Int::class.javaPrimitiveType).apply { isAccessible = true }
        val fcd16 = cls.getDeclaredMethod("getFCD16FromMaybeOrNonZeroCC", Int::class.javaPrimitiveType).apply { isAccessible = true }
        val sb = StringBuilder()
        var start = 0
        var prev: String? = null
        for (cp in 0..0x110000) {
            val key = if (cp == 0x110000) null else {
                val norm16 = impl.getNorm16(cp)
                var flags = 0
                if (cp < minCompNoMaybeCP || norm16 < minNoNo) flags = flags or 1
                var lcc = 0
                var tcc = 0
                if (norm16 >= minMaybeNo) {
                    flags = flags or 2
                    if (norm16 < com.ibm.icu.impl.Normalizer2Impl.MIN_YES_YES_WITH_CC) flags = flags or 4
                    val f = fcd16.invoke(impl, norm16) as Int
                    lcc = (f shr 8) and 0xff
                    tcc = f and 0xff
                }
                if (impl.hasCompBoundaryBefore(cp)) flags = flags or 8
                if (impl.hasCompBoundaryAfter(cp, false)) flags = flags or 16
                if (cp < minDecompNoCP || mostDecompYes.invoke(impl, norm16) as Boolean) flags = flags or 32
                var dcc = 0
                if (impl.isDecompYes(norm16)) {
                    flags = flags or 64
                    dcc = com.ibm.icu.impl.Normalizer2Impl.getCCFromYesOrMaybeYes(norm16)
                }
                if (impl.hasDecompBoundaryBefore(cp)) flags = flags or 128
                if (impl.hasDecompBoundaryAfter(cp)) flags = flags or 256
                "${flags.toString(16)} ${lcc.toString(16)} ${tcc.toString(16)} ${dcc.toString(16)}"
            }
            if (key != prev) {
                if (prev != null) sb.append(hex(start)).append(' ').append(hex(cp - 1)).append(' ').append(prev).append(';')
                start = cp
                prev = key
            }
        }
        return sb.toString()
    }

    private fun generate(): String {
        val icu = File(root, "icu77")
        val nfc = build(load(listOf(File(icu, "nfc.txt"))))
        val nfkc = build(load(listOf(File(icu, "nfc.txt"), File(icu, "nfkc.txt"))))
        val nfkcCf = build(load(listOf(File(icu, "nfc.txt"), File(icu, "nfkc.txt"), File(icu, "nfkc_cf.txt"))))
        val nfkcScf = build(load(listOf(File(icu, "nfc.txt"), File(icu, "nfkc.txt"), File(icu, "nfkc_scf.txt"))))
        val utr30Dir = File(root, "lucene-utr30")
        val utr30Files = utr30Dir.listFiles()!!.filter { it.name.endsWith(".txt") }.sortedBy { it.name }
        val utr30 = build(load(utr30Files))
        check(nfc.ccc == nfkc.ccc && nfc.ccc == nfkcCf.ccc && nfc.ccc == utr30.ccc) { "combining classes differ between sources" }

        val ccc = StringBuilder()
        var start = -1
        var prev = -1
        var cls = -1
        for ((cp, c) in nfc.ccc.entries.sortedBy { it.key }) {
            if (cp == prev + 1 && c == cls) {
                prev = cp
                continue
            }
            if (start >= 0) ccc.append(hex(start)).append(' ').append(hex(prev)).append(' ').append(cls.toString(16)).append(';')
            start = cp
            prev = cp
            cls = c
        }
        ccc.append(hex(start)).append(' ').append(hex(prev)).append(' ').append(cls.toString(16)).append(';')

        val emptyDec = emptyMap<Int, IntArray>()
        val sections = linkedMapOf(
            "CCC" to ccc.toString(),
            "NFC_DECOMPOSITIONS" to decompositionDelta(emptyDec, nfc.decompositions),
            "NFC_COMPOSITIONS" to compositionDelta(emptyMap(), nfc.compositions),
            "NFKC_DECOMPOSITIONS" to decompositionDelta(nfc.decompositions, nfkc.decompositions),
            "NFKC_COMPOSITIONS" to compositionDelta(nfc.compositions, nfkc.compositions),
            "NFKC_CF_DECOMPOSITIONS" to decompositionDelta(nfkc.decompositions, nfkcCf.decompositions),
            "NFKC_CF_COMPOSITIONS" to compositionDelta(nfkc.compositions, nfkcCf.compositions),
            "NFKC_SCF_DECOMPOSITIONS" to decompositionDelta(nfkcCf.decompositions, nfkcScf.decompositions),
            "NFKC_SCF_COMPOSITIONS" to compositionDelta(nfkcCf.compositions, nfkcScf.compositions),
            "UTR30_DECOMPOSITIONS" to decompositionDelta(nfkcCf.decompositions, utr30.decompositions),
            "UTR30_COMPOSITIONS" to compositionDelta(nfkcCf.compositions, utr30.compositions),
            "NFC_QUICK_CHECK" to quickCheckProperties(com.ibm.icu.text.Normalizer2.getNFCInstance()),
            "NFKC_QUICK_CHECK" to quickCheckProperties(com.ibm.icu.text.Normalizer2.getNFKCInstance()),
            "NFKC_CF_QUICK_CHECK" to quickCheckProperties(com.ibm.icu.text.Normalizer2.getNFKCCasefoldInstance()),
            "NFKC_SCF_QUICK_CHECK" to quickCheckProperties(com.ibm.icu.text.Normalizer2.getInstance(null, "nfkc_scf", com.ibm.icu.text.Normalizer2.Mode.COMPOSE)),
            "UTR30_QUICK_CHECK" to quickCheckProperties(org.apache.lucene.analysis.icu.ICUFoldingFilter.NORMALIZER),
        )
        val out = StringBuilder()
        out.append(
            """
            |package com.oddlyclever.kucene.analysis.icu.internal
            |
            |// Generated by NormalizationDataGeneratorTest from ICU 77's nfc.txt, nfkc.txt and nfkc_cf.txt and Lucene 10.6's
            |// utr30 files (Unicode 16.0.0). Do not edit; regenerate with -Pregenerate=true.
            |
            |/**
            | * Normalization data in the form [Normalizer2Data] decodes: combining classes as `first last class;` ranges, full
            | * decompositions as `cp=hex hex;` entries, and compositions as `+first second composite;` / `-composite;`. Each
            | * normalizer after NFC is stored as its difference from the one before it: NFKC over NFC, NFKC_Casefold over NFKC,
            | * NFKC_Simple_Casefold over NFKC_Casefold, and UTR #30 over NFKC_Casefold. `*_QUICK_CHECK` holds each data set's quick-check
            | * properties as `first last flags lcc tcc dcc;` ranges.
            | */
            |internal object NormalizationData {
            |    const val UNICODE_VERSION: String = "16.0.0"
            |
            """.trimMargin(),
        )
        for ((name, value) in sections) {
            val chunks = value.chunked(16_000)
            out.append("    val $name: String = listOf<String>(\n")
            for (chunk in chunks) out.append("        \"").append(chunk).append("\",\n")
            out.append("    ).joinToString(\"\")\n\n")
        }
        out.setLength(out.length - 1)
        out.append("}\n")
        return out.toString()
    }

    @Test
    fun generatedNormalizationDataIsCurrent() {
        val generated = generate()
        if (System.getProperty("regenerate") == "true" || System.getenv("REGENERATE_ICU_DATA") != null) {
            target.parentFile.mkdirs()
            target.writeText(generated)
        }
        assertEquals(generated, target.readText(), "NormalizationData.kt is stale; regenerate with -Pregenerate=true")
    }
}
