package com.oddlyclever.kucene.analysis.icu.translit

import com.oddlyclever.kucene.analysis.icu.translit.data.TranslitRawInflate
import com.oddlyclever.kucene.analysis.icu.translit.data.TranslitRulesData
import com.oddlyclever.kucene.analysis.icu.translit.data.UnicodeNamesData
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * ICU 77.1's built-in rule-based transliterators (1,007 rule/alias entries backed by 372 unique
 * rule sets) and UCD 16.0.0 Unicode character name tables for `Any-Name`, `Name-Any`,
 * `[:Name=...:]`, and `\N{...}`.
 *
 * Call [install] once at startup before instantiating rule-based ICU transliterator IDs such as
 * `"Traditional-Simplified"`, `"Latin-ASCII"`, `"Han-Latin"`, or `"Cyrillic-Latin"`.
 */
public object ICUTransliterationRules : ICUTransliteratorSource {
    private class RuleTables(
        val aliases: Map<String, String>,
        val rules: Map<String, RuleResource>,
        val publicIDs: Set<String>,
    )

    private class NameTables(
        val cpToName: Map<Int, String>,
        val nameToCp: Map<String, Int>,
    )

    private val ruleTables: RuleTables by lazy { loadRuleTables() }
    private val nameTables: NameTables by lazy { loadNameTables() }

    /** Registers this rule and Unicode-name pack with [ICUTransliterators]. */
    public fun install() {
        ICUTransliterators.register(this)
    }

    override fun aliasTarget(canonicalId: String): String? =
        ruleTables.aliases[canonicalId.lowercase()]

    override fun ruleResource(canonicalId: String): RuleResource? =
        ruleTables.rules[canonicalId.lowercase()]

    override fun availableRuleIDs(): Set<String> = ruleTables.publicIDs

    override fun unicodeName(codePoint: Int): String? {
        if (codePoint !in 0..0x10FFFF || codePoint in 0xD800..0xDFFF) return null
        algorithmicName(codePoint)?.let { return it }
        return nameTables.cpToName[codePoint] ?: ""
    }

    override fun codePointForName(name: String): Int {
        val norm = name.trim().uppercase()
        if (norm.isEmpty()) return -1
        parseAlgorithmicName(norm)?.let { return it }
        return nameTables.nameToCp[norm] ?: -1
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun loadRuleTables(): RuleTables {
        val totalLen = TranslitRulesData.PAYLOAD_CHUNKS.sumOf { it.length }
        val joined = StringBuilder(totalLen)
        for (chunk in TranslitRulesData.PAYLOAD_CHUNKS) joined.append(chunk)
        val raw = TranslitRawInflate.inflate(Base64.decode(joined.toString()), TranslitRulesData.RAW_SIZE)
        var pos = 0

        fun readVarInt(): Int {
            var res = 0
            var shift = 0
            while (true) {
                val b = raw[pos++].toInt() and 0xFF
                res = res or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) return res
                shift += 7
            }
        }

        fun readString(): String {
            val len = readVarInt()
            return raw.decodeToString(pos, pos + len).also { pos += len }
        }

        val uniqueCount = readVarInt()
        val uniqueStrings = Array(uniqueCount) { readString() }

        val aliasCount = readVarInt()
        val aliases = HashMap<String, String>(aliasCount * 2)
        val publicIDs = LinkedHashSet<String>(aliasCount + 512)
        repeat(aliasCount) {
            val id = readString()
            val target = readString()
            aliases[id.lowercase()] = target
            publicIDs.add(id)
        }

        val ruleCount = readVarInt()
        val rules = HashMap<String, RuleResource>(ruleCount * 2)
        repeat(ruleCount) {
            val id = readString()
            val flags = raw[pos++].toInt() and 0xFF
            val dir = flags and 1
            val isPublic = (flags and 2) != 0
            val ruleIdx = readVarInt()
            rules[id.lowercase()] = RuleResource(uniqueStrings[ruleIdx], dir)
            if (isPublic) publicIDs.add(id)
        }

        return RuleTables(aliases, rules, publicIDs)
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun loadNameTables(): NameTables {
        val totalLen = UnicodeNamesData.PAYLOAD_CHUNKS.sumOf { it.length }
        val joined = StringBuilder(totalLen)
        for (chunk in UnicodeNamesData.PAYLOAD_CHUNKS) joined.append(chunk)
        val raw = TranslitRawInflate.inflate(Base64.decode(joined.toString()), UnicodeNamesData.RAW_SIZE)
        var pos = 0

        fun readVarInt(): Int {
            var res = 0
            var shift = 0
            while (true) {
                val b = raw[pos++].toInt() and 0xFF
                res = res or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) return res
                shift += 7
            }
        }

        val count = readVarInt()
        val cpToName = HashMap<Int, String>(count * 2)
        val nameToCp = HashMap<String, Int>(count * 2)
        var cp = 0
        repeat(count) {
            cp += readVarInt()
            val len = readVarInt()
            val name = raw.decodeToString(pos, pos + len)
            pos += len
            cpToName[cp] = name
            nameToCp[name] = cp
        }
        return NameTables(cpToName, nameToCp)
    }

    internal fun algorithmicName(cp: Int): String? {
        if (cp in HANGUL_SBASE until HANGUL_SBASE + HANGUL_SCOUNT) {
            val sIdx = cp - HANGUL_SBASE
            val lIdx = sIdx / HANGUL_NCOUNT
            val vIdx = (sIdx % HANGUL_NCOUNT) / HANGUL_TCOUNT
            val tIdx = sIdx % HANGUL_TCOUNT
            return "HANGUL SYLLABLE ${JAMO_L[lIdx]}${JAMO_V[vIdx]}${JAMO_T[tIdx]}"
        }
        val pfx = algorithmicHexPrefix(cp) ?: return null
        return pfx + cp.toString(16).uppercase().padStart(4, '0')
    }

    private fun parseAlgorithmicName(name: String): Int? {
        if (name.startsWith(HANGUL_PREFIX)) {
            val rem = name.substring(HANGUL_PREFIX.length)
            for (l in JAMO_L.indices) {
                val ls = JAMO_L[l]
                if (!rem.startsWith(ls)) continue
                val afterL = rem.substring(ls.length)
                for (v in JAMO_V.indices) {
                    val vs = JAMO_V[v]
                    if (!afterL.startsWith(vs)) continue
                    val afterV = afterL.substring(vs.length)
                    for (t in JAMO_T.indices) {
                        if (afterV == JAMO_T[t]) {
                            return HANGUL_SBASE + (l * HANGUL_VCOUNT + v) * HANGUL_TCOUNT + t
                        }
                    }
                }
            }
            return null
        }
        for ((prefix, ranges) in ALGO_HEX_PREFIXES) {
            if (name.startsWith(prefix)) {
                val hexPart = name.substring(prefix.length)
                if (hexPart.length !in 4..5) return null
                val cp = hexPart.toIntOrNull(16) ?: return null
                val expected = cp.toString(16).uppercase().padStart(4, '0')
                if (hexPart != expected) return null
                var i = 0
                while (i < ranges.size) {
                    if (cp in ranges[i]..ranges[i + 1]) return cp
                    i += 2
                }
                return null
            }
        }
        return null
    }

    private fun algorithmicHexPrefix(cp: Int): String? {
        for ((prefix, ranges) in ALGO_HEX_PREFIXES) {
            var i = 0
            while (i < ranges.size) {
                if (cp in ranges[i]..ranges[i + 1]) return prefix
                i += 2
            }
        }
        return null
    }

    private const val HANGUL_SBASE: Int = 0xAC00
    private const val HANGUL_LCOUNT: Int = 19
    private const val HANGUL_VCOUNT: Int = 21
    private const val HANGUL_TCOUNT: Int = 28
    private const val HANGUL_NCOUNT: Int = HANGUL_VCOUNT * HANGUL_TCOUNT
    private const val HANGUL_SCOUNT: Int = HANGUL_LCOUNT * HANGUL_NCOUNT
    private const val HANGUL_PREFIX: String = "HANGUL SYLLABLE "

    private val JAMO_L = arrayOf(
        "G", "GG", "N", "D", "DD", "R", "M", "B", "BB",
        "S", "SS", "", "J", "JJ", "C", "K", "T", "P", "H",
    )
    private val JAMO_V = arrayOf(
        "A", "AE", "YA", "YAE", "EO", "E", "YEO", "YE", "O",
        "WA", "WAE", "OE", "YO", "U", "WEO", "WE", "WI", "YU",
        "EU", "YI", "I",
    )
    private val JAMO_T = arrayOf(
        "", "G", "GG", "GS", "N", "NJ", "NH", "D", "L", "LG",
        "LM", "LB", "LS", "LT", "LP", "LH", "M", "B", "BS",
        "S", "SS", "NG", "J", "C", "K", "T", "P", "H",
    )

    private val ALGO_HEX_PREFIXES: List<Pair<String, IntArray>> = listOf(
        "CJK UNIFIED IDEOGRAPH-" to intArrayOf(
            0x3400, 0x4DBF,
            0x4E00, 0x9FFF,
            0x20000, 0x2A6DF,
            0x2A700, 0x2B739,
            0x2B740, 0x2B81D,
            0x2B820, 0x2CEA1,
            0x2CEB0, 0x2EBE0,
            0x2EBF0, 0x2EE5D,
            0x30000, 0x3134A,
            0x31350, 0x323AF,
        ),
        "CJK COMPATIBILITY IDEOGRAPH-" to intArrayOf(
            0xF900, 0xFA6D,
            0xFA70, 0xFAD9,
            0x2F800, 0x2FA1D,
        ),
        "TANGUT IDEOGRAPH-" to intArrayOf(
            0x17000, 0x187F7,
            0x18D00, 0x18D08,
        ),
        "KHITAN SMALL SCRIPT CHARACTER-" to intArrayOf(
            0x18B00, 0x18CD5,
            0x18CFF, 0x18CFF,
        ),
        "NUSHU CHARACTER-" to intArrayOf(0x1B170, 0x1B2FB),
        "EGYPTIAN HIEROGLYPH-" to intArrayOf(0x13460, 0x143FA),
    )
}
