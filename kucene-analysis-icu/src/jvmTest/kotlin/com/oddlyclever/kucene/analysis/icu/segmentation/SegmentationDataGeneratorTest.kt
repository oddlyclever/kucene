package com.oddlyclever.kucene.analysis.icu.segmentation

import com.ibm.icu.lang.UCharacter
import com.ibm.icu.lang.UCharacterEnums.ECharacterCategory
import com.ibm.icu.lang.UProperty
import com.ibm.icu.lang.UScript
import com.ibm.icu.text.UnicodeSet
import java.io.File
import java.util.BitSet
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Builds `segmentation/SegmentationData.kt` from checked-in UCD 16.0.0 script files and ICU 77.1
 * word-break / syllable property sets, asserting that UCD 16.0.0 matches ICU4J 77.1 across every
 * Unicode code point (`0..0x10FFFF`) and verifying that committed generated data is current.
 *
 * Run with `-Pregenerate=true` (or `REGENERATE_ICU_DATA` set) to regenerate.
 */
class SegmentationDataGeneratorTest {
    private val root = File(javaClass.getResource("/icu-data/ucd16")!!.toURI())
    private val target =
        File("src/commonMain/kotlin/com/oddlyclever/kucene/analysis/icu/segmentation/SegmentationData.kt")

    private fun parseScripts(file: File, limit: Int): Pair<IntArray, Map<String, Int>> {
        val shortToCode = HashMap<String, Int>(limit * 2)
        val nameToCode = HashMap<String, Int>(limit * 2)
        for (code in 0 until limit) {
            val short = UScript.getShortName(code)
            val name = UScript.getName(code)
            if (!short.isNullOrEmpty() && short != "InvalidCode") {
                shortToCode[short] = code
            }
            if (!name.isNullOrEmpty() && name != "InvalidCode") {
                nameToCode[normalizeScriptKey(name)] = code
            }
        }
        val scripts = IntArray(0x110000) { UScript.UNKNOWN }
        val rangeRegex = Regex("^([0-9A-Fa-f]+)(?:\\.\\.([0-9A-Fa-f]+))?\\s*;\\s*([A-Za-z0-9_]+)$")
        for (raw in file.readLines()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val m = rangeRegex.matchEntire(line) ?: error("${file.name}: unreadable line: $raw")
            val start = m.groupValues[1].toInt(16)
            val end = if (m.groupValues[2].isEmpty()) start else m.groupValues[2].toInt(16)
            val valueName = m.groupValues[3]
            val code = nameToCode[normalizeScriptKey(valueName)]
                ?: shortToCode[valueName]
                ?: error("${file.name}: unknown script name '$valueName'")
            for (cp in start..end) {
                scripts[cp] = code
            }
        }
        return scripts to shortToCode
    }

    private fun parseScriptExtensions(
        file: File,
        scripts: IntArray,
        shortToCode: Map<String, Int>,
    ): Array<IntArray?> {
        val exts = arrayOfNulls<IntArray>(0x110000)
        val rangeRegex = Regex("^([0-9A-Fa-f]+)(?:\\.\\.([0-9A-Fa-f]+))?\\s*;\\s*(.+)$")
        for (raw in file.readLines()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val m = rangeRegex.matchEntire(line) ?: error("${file.name}: unreadable line: $raw")
            val start = m.groupValues[1].toInt(16)
            val end = if (m.groupValues[2].isEmpty()) start else m.groupValues[2].toInt(16)
            val codes = m.groupValues[3].trim().split(Regex("\\s+")).map { short ->
                shortToCode[short] ?: error("${file.name}: unknown script short name '$short'")
            }.sorted().toIntArray()
            for (cp in start..end) {
                exts[cp] = codes
            }
        }
        // Verify UCD 16.0.0 against ICU4J 77.1 UScript across every code point
        val bs = BitSet()
        for (cp in 0..0x10FFFF) {
            assertEquals(
                scripts[cp],
                UScript.getScript(cp),
                "UScript.getScript mismatch at U+${cp.toString(16).uppercase()}",
            )
            UScript.getScriptExtensions(cp, bs)
            val icuExts = IntArray(bs.cardinality()) {
                0
            }
            var idx = 0
            var s = bs.nextSetBit(0)
            while (s >= 0) {
                icuExts[idx++] = s
                s = bs.nextSetBit(s + 1)
            }
            icuExts.sort()
            val expected = exts[cp] ?: intArrayOf(scripts[cp])
            assertEquals(
                expected.toList(),
                icuExts.toList(),
                "UScript.getScriptExtensions mismatch at U+${cp.toString(16).uppercase()}",
            )
        }
        return exts
    }

    private fun buildPropMasks(): IntArray {
        val sets: List<Pair<Int, UnicodeSet>> = listOf(
            MASK_WB_CR to UnicodeSet("[\\p{Word_Break = CR}]"),
            MASK_WB_LF to UnicodeSet("[\\p{Word_Break = LF}]"),
            MASK_WB_NEWLINE to UnicodeSet("[\\p{Word_Break = Newline}]"),
            MASK_WB_EXTEND to UnicodeSet("[\\p{Word_Break = Extend}-[:Han:]]"),
            MASK_WB_ZWJ to UnicodeSet("[\\p{Word_Break = ZWJ}]"),
            MASK_WB_FORMAT to UnicodeSet("[\\p{Word_Break = Format}]"),
            MASK_WB_REGIONAL_INDICATOR to UnicodeSet("[\\p{Word_Break = Regional_Indicator}]"),
            MASK_WB_WSEGSPACE to UnicodeSet("[\\p{Word_Break = WSegSpace}]"),
            MASK_WB_KATAKANA to UnicodeSet("[\\p{Word_Break = Katakana}]"),
            MASK_WB_HEBREW_LETTER to UnicodeSet("[\\p{Word_Break = Hebrew_Letter}]"),
            MASK_WB_ALETTER_PLUS to UnicodeSet(
                "[[\\p{Word_Break = ALetter}]-[[:Han:][:Hiragana:][:Katakana:][\\uac00-\\ud7a3]]" +
                    "[[:LineBreak = Complex_Context:]-[\\p{Word_Break = Extend}-[:Han:]]-[\\p{Grapheme_Cluster_Break = Control}]]]",
            ),
            MASK_WB_SINGLE_QUOTE to UnicodeSet("[\\p{Word_Break = Single_Quote}]"),
            MASK_WB_DOUBLE_QUOTE to UnicodeSet("[\\p{Word_Break = Double_Quote}]"),
            MASK_WB_MIDNUMLET to UnicodeSet("[\\p{Word_Break = MidNumLet}]"),
            MASK_WB_MIDLETTER to UnicodeSet("[\\p{Word_Break = MidLetter}]"),
            MASK_WB_MIDNUM to UnicodeSet("[\\p{Word_Break = MidNum}]"),
            MASK_WB_NUMERIC to UnicodeSet("[\\p{Word_Break = Numeric}]"),
            MASK_WB_EXTENDNUMLET to UnicodeSet("[\\p{Word_Break = ExtendNumLet}]"),
            MASK_WB_EXTENDED_PICT to UnicodeSet("[\\p{Extended_Pictographic}]"),
            MASK_WB_HIRAGANA to UnicodeSet("[:Hiragana:]"),
            MASK_WB_IDEOGRAPHIC to UnicodeSet("[\\p{Ideographic}]"),
            MASK_WB_HANGUL_SYLLABLE to UnicodeSet("[\\uac00-\\ud7a3]"),
            MASK_EMOJI_OR_EXT_PICT to UnicodeSet("[[:Emoji:][:Extended_Pictographic:]]"),
            MASK_MY_CONS to UnicodeSet(
                "[[:Indic_Syllabic_Category = Consonant:][:Indic_Syllabic_Category = Consonant_Placeholder:][:Indic_Syllabic_Category = Vowel_Independent:]]",
            ),
            MASK_MY_VIRAMA to UnicodeSet("[:Indic_Syllabic_Category = Invisible_Stacker:]"),
            MASK_MY_ASAT to UnicodeSet("[:Indic_Syllabic_Category = Pure_Killer:]"),
            MASK_MY_WORDJOIN to UnicodeSet("[:Line_Break = Word_Joiner:]"),
            MASK_MY_EXTEND to UnicodeSet("[\\p{Word_Break = Extend}]"),
            MASK_COMPLEX_CONTEXT to UnicodeSet("[:LineBreak = Complex_Context:]"),
        )
        val masks = IntArray(0x110000)
        for ((bit, set) in sets) {
            for (rangeIdx in 0 until set.rangeCount) {
                val lo = set.getRangeStart(rangeIdx)
                val hi = set.getRangeEnd(rangeIdx)
                for (cp in lo..hi) {
                    masks[cp] = masks[cp] or bit
                }
            }
        }
        for (cp in 0..0x10FFFF) {
            val type = UCharacter.getType(cp)
            if (type == ECharacterCategory.COMBINING_SPACING_MARK.toInt() ||
                type == ECharacterCategory.NON_SPACING_MARK.toInt() ||
                type == ECharacterCategory.ENCLOSING_MARK.toInt()
            ) {
                masks[cp] = masks[cp] or MASK_COMBINING_MARK
            }
            if (UCharacter.isWhitespace(cp)) {
                masks[cp] = masks[cp] or MASK_ICU_WHITESPACE
            }
        }
        return masks
    }

    private fun generate(): String {
        val scriptLimit = 1 + UCharacter.getIntPropertyMaxValue(UProperty.SCRIPT)
        val (scripts, shortToCode) = parseScripts(File(root, "Scripts.txt"), scriptLimit)
        val scriptExts = parseScriptExtensions(File(root, "ScriptExtensions.txt"), scripts, shortToCode)
        val propMasks = buildPropMasks()

        val names = Array(scriptLimit) { code -> UScript.getName(code) ?: "" }
        val shortNames = Array(scriptLimit) { code -> UScript.getShortName(code) ?: "" }

        val scriptRanges = StringBuilder()
        run {
            var cp = 0
            while (cp <= 0x10FFFF) {
                val sc = scripts[cp]
                if (sc == UScript.UNKNOWN) {
                    cp++
                    continue
                }
                var end = cp
                while (end + 1 <= 0x10FFFF && scripts[end + 1] == sc) end++
                scriptRanges.append(cp.toString(16)).append(' ').append(end.toString(16)).append(' ').append(sc).append(';')
                cp = end + 1
            }
        }

        val scriptExtRanges = StringBuilder()
        run {
            var cp = 0
            while (cp <= 0x10FFFF) {
                val cur = scriptExts[cp]
                if (cur == null) {
                    cp++
                    continue
                }
                var end = cp
                while (end + 1 <= 0x10FFFF && scriptExts[end + 1]?.contentEquals(cur) == true) end++
                scriptExtRanges.append(cp.toString(16)).append(' ').append(end.toString(16))
                for (c in cur) scriptExtRanges.append(' ').append(c)
                scriptExtRanges.append(';')
                cp = end + 1
            }
        }

        val propRanges = StringBuilder()
        run {
            var cp = 0
            while (cp <= 0x10FFFF) {
                val mask = propMasks[cp]
                if (mask == 0) {
                    cp++
                    continue
                }
                var end = cp
                while (end + 1 <= 0x10FFFF && propMasks[end + 1] == mask) end++
                propRanges.append(cp.toString(16)).append(' ').append(end.toString(16)).append(' ').append(mask.toString(16)).append(';')
                cp = end + 1
            }
        }

        val out = StringBuilder()
        out.append(
            """
            |package com.oddlyclever.kucene.analysis.icu.segmentation
            |
            |// Generated by SegmentationDataGeneratorTest from UCD 16.0.0 Scripts.txt and ScriptExtensions.txt
            |// plus ICU 77.1 UAX #29 / Myanmar syllable property sets. Do not edit; regenerate with -Pregenerate=true.
            |
            |internal object SegmentationData {
            |    const val UNICODE_VERSION: String = "16.0.0"
            |    const val SCRIPT_CODE_LIMIT: Int = $scriptLimit
            |
            |    const val MASK_WB_CR: Int = 1 shl 0
            |    const val MASK_WB_LF: Int = 1 shl 1
            |    const val MASK_WB_NEWLINE: Int = 1 shl 2
            |    const val MASK_WB_EXTEND: Int = 1 shl 3
            |    const val MASK_WB_ZWJ: Int = 1 shl 4
            |    const val MASK_WB_FORMAT: Int = 1 shl 5
            |    const val MASK_WB_REGIONAL_INDICATOR: Int = 1 shl 6
            |    const val MASK_WB_WSEGSPACE: Int = 1 shl 7
            |    const val MASK_WB_KATAKANA: Int = 1 shl 8
            |    const val MASK_WB_HEBREW_LETTER: Int = 1 shl 9
            |    const val MASK_WB_ALETTER_PLUS: Int = 1 shl 10
            |    const val MASK_WB_SINGLE_QUOTE: Int = 1 shl 11
            |    const val MASK_WB_DOUBLE_QUOTE: Int = 1 shl 12
            |    const val MASK_WB_MIDNUMLET: Int = 1 shl 13
            |    const val MASK_WB_MIDLETTER: Int = 1 shl 14
            |    const val MASK_WB_MIDNUM: Int = 1 shl 15
            |    const val MASK_WB_NUMERIC: Int = 1 shl 16
            |    const val MASK_WB_EXTENDNUMLET: Int = 1 shl 17
            |    const val MASK_WB_EXTENDED_PICT: Int = 1 shl 18
            |    const val MASK_WB_HIRAGANA: Int = 1 shl 19
            |    const val MASK_WB_IDEOGRAPHIC: Int = 1 shl 20
            |    const val MASK_WB_HANGUL_SYLLABLE: Int = 1 shl 21
            |    const val MASK_EMOJI_OR_EXT_PICT: Int = 1 shl 22
            |    const val MASK_COMBINING_MARK: Int = 1 shl 23
            |    const val MASK_ICU_WHITESPACE: Int = 1 shl 24
            |    const val MASK_MY_CONS: Int = 1 shl 25
            |    const val MASK_MY_VIRAMA: Int = 1 shl 26
            |    const val MASK_MY_ASAT: Int = 1 shl 27
            |    const val MASK_MY_WORDJOIN: Int = 1 shl 28
            |    const val MASK_MY_EXTEND: Int = 1 shl 29
            |    const val MASK_COMPLEX_CONTEXT: Int = 1 shl 30
            |
            """.trimMargin(),
        )

        out.append("    val SCRIPT_NAMES: Array<String> = arrayOf(\n")
        for (chunk in names.toList().chunked(8)) {
            out.append("        ").append(chunk.joinToString(", ") { "\"${it.replace("\"", "\\\"")}\"" }).append(",\n")
        }
        out.append("    )\n\n")

        out.append("    val SCRIPT_SHORT_NAMES: Array<String> = arrayOf(\n")
        for (chunk in shortNames.toList().chunked(8)) {
            out.append("        ").append(chunk.joinToString(", ") { "\"${it.replace("\"", "\\\"")}\"" }).append(",\n")
        }
        out.append("    )\n\n")

        for ((fieldName, dataStr) in listOf(
            "SCRIPT_RANGES" to scriptRanges.toString(),
            "SCRIPT_EXT_RANGES" to scriptExtRanges.toString(),
            "PROP_RANGES" to propRanges.toString(),
        )) {
            out.append("    private val $fieldName: String = listOf(\n")
            for (chunk in dataStr.chunked(16_000)) {
                out.append("        \"").append(chunk).append("\",\n")
            }
            out.append("    ).joinToString(\"\")\n\n")
        }

        out.append(
            """
            |    private class RangeTable(encoded: String, radixValue: Int, val defaultValue: Int) {
            |        val starts: IntArray
            |        val ends: IntArray
            |        val values: IntArray
            |
            |        init {
            |            var count = 0
            |            for (ch in encoded) if (ch == ';') count++
            |            starts = IntArray(count)
            |            ends = IntArray(count)
            |            values = IntArray(count)
            |            var idx = 0
            |            var pos = 0
            |            while (pos < encoded.length) {
            |                val sp1 = encoded.indexOf(' ', pos)
            |                val sp2 = encoded.indexOf(' ', sp1 + 1)
            |                val semi = encoded.indexOf(';', sp2 + 1)
            |                starts[idx] = encoded.substring(pos, sp1).toInt(16)
            |                ends[idx] = encoded.substring(sp1 + 1, sp2).toInt(16)
            |                values[idx] = encoded.substring(sp2 + 1, semi).toInt(radixValue)
            |                idx++
            |                pos = semi + 1
            |            }
            |        }
            |
            |        fun lookup(cp: Int): Int {
            |            var lo = 0
            |            var hi = starts.size - 1
            |            while (lo <= hi) {
            |                val mid = (lo + hi) ushr 1
            |                when {
            |                    cp < starts[mid] -> hi = mid - 1
            |                    cp > ends[mid] -> lo = mid + 1
            |                    else -> return values[mid]
            |                }
            |            }
            |            return defaultValue
            |        }
            |    }
            |
            |    private class ExtTable(encoded: String) {
            |        val starts: IntArray
            |        val ends: IntArray
            |        val sets: Array<IntArray>
            |
            |        init {
            |            var count = 0
            |            for (ch in encoded) if (ch == ';') count++
            |            starts = IntArray(count)
            |            ends = IntArray(count)
            |            sets = Array(count) { IntArray(0) }
            |            var idx = 0
            |            var pos = 0
            |            while (pos < encoded.length) {
            |                val semi = encoded.indexOf(';', pos)
            |                val parts = encoded.substring(pos, semi).split(' ')
            |                starts[idx] = parts[0].toInt(16)
            |                ends[idx] = parts[1].toInt(16)
            |                sets[idx] = IntArray(parts.size - 2) { i -> parts[i + 2].toInt() }
            |                idx++
            |                pos = semi + 1
            |            }
            |        }
            |
            |        fun lookup(cp: Int): IntArray? {
            |            var lo = 0
            |            var hi = starts.size - 1
            |            while (lo <= hi) {
            |                val mid = (lo + hi) ushr 1
            |                when {
            |                    cp < starts[mid] -> hi = mid - 1
            |                    cp > ends[mid] -> lo = mid + 1
            |                    else -> return sets[mid]
            |                }
            |            }
            |            return null
            |        }
            |    }
            |
            |    private val scriptTable: RangeTable by lazy { RangeTable(SCRIPT_RANGES, 10, 103) }
            |    private val extTable: ExtTable by lazy { ExtTable(SCRIPT_EXT_RANGES) }
            |    private val propTable: RangeTable by lazy { RangeTable(PROP_RANGES, 16, 0) }
            |    private val asciiProps: IntArray by lazy { IntArray(128) { cp -> propTable.lookup(cp) } }
            |    private val asciiScripts: IntArray by lazy { IntArray(128) { cp -> scriptTable.lookup(cp) } }
            |
            |    fun getScript(cp: Int): Int {
            |        if (cp < 0 || cp > 0x10FFFF) return -1
            |        if (cp < 128) return asciiScripts[cp]
            |        return scriptTable.lookup(cp)
            |    }
            |
            |    fun hasScript(cp: Int, script: Int): Boolean {
            |        if (cp < 0 || cp > 0x10FFFF || script < 0 || script >= SCRIPT_CODE_LIMIT) return false
            |        val ext = extTable.lookup(cp) ?: return getScript(cp) == script
            |        for (c in ext) if (c == script) return true
            |        return false
            |    }
            |
            |    fun props(cp: Int): Int {
            |        if (cp < 0 || cp > 0x10FFFF) return 0
            |        if (cp < 128) return asciiProps[cp]
            |        return propTable.lookup(cp)
            |    }
            |
            |    fun isCombiningMark(cp: Int): Boolean = (props(cp) and MASK_COMBINING_MARK) != 0
            |
            |    fun isIcuWhitespace(cp: Int): Boolean = (props(cp) and MASK_ICU_WHITESPACE) != 0
            |
            |    fun isComplexContext(cp: Int): Boolean = (props(cp) and MASK_COMPLEX_CONTEXT) != 0
            |}
            |
            """.trimMargin(),
        )
        return out.toString()
    }

    private fun normalizeScriptKey(name: String): String =
        buildString(name.length) {
            for (ch in name) {
                if (ch != '_' && ch != '-' && ch != ' ') {
                    append(ch.lowercaseChar())
                }
            }
        }

    @Test
    fun generatedSegmentationDataIsCurrent() {
        val generated = generate()
        if (System.getProperty("regenerate") == "true" || System.getenv("REGENERATE_ICU_DATA") != null) {
            target.parentFile.mkdirs()
            target.writeText(generated)
        }
        assertEquals(
            generated,
            target.readText(),
            "SegmentationData.kt is stale; regenerate with -Pregenerate=true",
        )
    }

    private companion object {
        const val MASK_WB_CR: Int = 1 shl 0
        const val MASK_WB_LF: Int = 1 shl 1
        const val MASK_WB_NEWLINE: Int = 1 shl 2
        const val MASK_WB_EXTEND: Int = 1 shl 3
        const val MASK_WB_ZWJ: Int = 1 shl 4
        const val MASK_WB_FORMAT: Int = 1 shl 5
        const val MASK_WB_REGIONAL_INDICATOR: Int = 1 shl 6
        const val MASK_WB_WSEGSPACE: Int = 1 shl 7
        const val MASK_WB_KATAKANA: Int = 1 shl 8
        const val MASK_WB_HEBREW_LETTER: Int = 1 shl 9
        const val MASK_WB_ALETTER_PLUS: Int = 1 shl 10
        const val MASK_WB_SINGLE_QUOTE: Int = 1 shl 11
        const val MASK_WB_DOUBLE_QUOTE: Int = 1 shl 12
        const val MASK_WB_MIDNUMLET: Int = 1 shl 13
        const val MASK_WB_MIDLETTER: Int = 1 shl 14
        const val MASK_WB_MIDNUM: Int = 1 shl 15
        const val MASK_WB_NUMERIC: Int = 1 shl 16
        const val MASK_WB_EXTENDNUMLET: Int = 1 shl 17
        const val MASK_WB_EXTENDED_PICT: Int = 1 shl 18
        const val MASK_WB_HIRAGANA: Int = 1 shl 19
        const val MASK_WB_IDEOGRAPHIC: Int = 1 shl 20
        const val MASK_WB_HANGUL_SYLLABLE: Int = 1 shl 21
        const val MASK_EMOJI_OR_EXT_PICT: Int = 1 shl 22
        const val MASK_COMBINING_MARK: Int = 1 shl 23
        const val MASK_ICU_WHITESPACE: Int = 1 shl 24
        const val MASK_MY_CONS: Int = 1 shl 25
        const val MASK_MY_VIRAMA: Int = 1 shl 26
        const val MASK_MY_ASAT: Int = 1 shl 27
        const val MASK_MY_WORDJOIN: Int = 1 shl 28
        const val MASK_MY_EXTEND: Int = 1 shl 29
        const val MASK_COMPLEX_CONTEXT: Int = 1 shl 30
    }
}
