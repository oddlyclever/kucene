package com.oddlyclever.kucene.analysis.icu

import com.ibm.icu.lang.UCharacter
import com.ibm.icu.lang.UProperty
import com.ibm.icu.lang.UScript
import com.ibm.icu.text.UnicodeSet as IcuUnicodeSet
import com.oddlyclever.kucene.analysis.icu.internal.RawInflate
import com.oddlyclever.kucene.analysis.icu.internal.UnicodePropertyData
import com.oddlyclever.kucene.analysis.icu.internal.UnicodePropertySupport
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.BitSet
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Builds `internal/UnicodePropertyData.kt` from ICU4J 77.1 (Unicode 16.0.0) binary, enumerated,
 * `General_Category_Mask`, `Script`, `Script_Extensions`, `Age`, and `Numeric_Value` tables plus
 * their ICU alias mappings, and verifies that committed generated data is current.
 *
 * Run with `-Pregenerate=true` (or `REGENERATE_ICU_DATA` set) to rewrite it.
 */
class UnicodePropertyDataGeneratorTest {
    private val target = File(
        "src/commonMain/kotlin/com/oddlyclever/kucene/analysis/icu/internal/UnicodePropertyData.kt",
    )

    private fun writeVarInt(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while ((v and 0x7F.inv()) != 0) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v)
    }

    private fun writeString(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        writeVarInt(out, bytes.size)
        out.write(bytes)
    }

    private fun writeLong(out: ByteArrayOutputStream, value: Long) {
        for (shift in 56 downTo 0 step 8) {
            out.write(((value ushr shift) and 0xFFL).toInt())
        }
    }

    private fun collectPropAliases(prop: Int): List<String> {
        val out = ArrayList<String>()
        for (choice in 0 until 10) {
            val name = try {
                UCharacter.getPropertyName(prop, choice)
            } catch (_: IllegalArgumentException) {
                break
            }
            if (!name.isNullOrEmpty() && name !in out) out.add(name)
        }
        return out
    }

    private fun collectValueAliases(prop: Int, value: Int): List<String> {
        val out = ArrayList<String>()
        for (choice in 0 until 10) {
            val name = try {
                UCharacter.getPropertyValueName(prop, value, choice)
            } catch (_: IllegalArgumentException) {
                break
            }
            if (!name.isNullOrEmpty() && name !in out) out.add(name)
        }
        return out
    }

    private fun normalizeAlias(alias: String): String {
        val sb = StringBuilder(alias.length)
        for (ch in alias) {
            if (ch == '_' || ch == '-' || ch.isWhitespace()) continue
            sb.append(if (ch in 'A'..'Z') (ch.code + 32).toChar() else ch)
        }
        return sb.toString()
    }

    private fun generatePayloadBase64(): Pair<String, Int> {
        val raw = ByteArrayOutputStream(128 * 1024)

        // 1. Binary properties (0..75)
        val binCount = UProperty.BINARY_LIMIT - UProperty.BINARY_START
        writeVarInt(raw, binCount)
        for (p in UProperty.BINARY_START until UProperty.BINARY_LIMIT) {
            writeVarInt(raw, p)
            val aliases = collectPropAliases(p).map(::normalizeAlias).distinct()
            writeVarInt(raw, aliases.size)
            for (a in aliases) writeString(raw, a)

            val set = IcuUnicodeSet().applyIntPropertyValue(p, 1)
            val rc = set.rangeCount
            writeVarInt(raw, rc)
            var prevNext = 0
            for (i in 0 until rc) {
                val lo = set.getRangeStart(i)
                val hi = set.getRangeEnd(i)
                writeVarInt(raw, lo - prevNext)
                writeVarInt(raw, hi - lo)
                prevNext = hi + 1
            }
        }

        // 2. All 27 Int/Enum properties (including Script = 4106 and Indic_Conjunct_Break = 4122)
        val intCount = UProperty.INT_LIMIT - UProperty.INT_START
        writeVarInt(raw, intCount)
        for (p in UProperty.INT_START until UProperty.INT_LIMIT) {
            writeVarInt(raw, p)
            val aliases = collectPropAliases(p).map(::normalizeAlias).distinct()
            writeVarInt(raw, aliases.size)
            for (a in aliases) writeString(raw, a)

            val minVal = UCharacter.getIntPropertyMinValue(p)
            val maxVal = UCharacter.getIntPropertyMaxValue(p)
            val observed = LinkedHashSet<Int>()
            for (v in minVal..maxVal) observed.add(v)
            val runs = ArrayList<IntArray>()
            var runStart = 0
            var prevVal = UCharacter.getIntPropertyValue(0, p)
            observed.add(prevVal)
            for (cp in 1..0x10FFFF) {
                val v = UCharacter.getIntPropertyValue(cp, p)
                observed.add(v)
                if (v != prevVal) {
                    runs.add(intArrayOf(runStart, cp - 1, prevVal))
                    runStart = cp
                    prevVal = v
                }
            }
            runs.add(intArrayOf(runStart, 0x10FFFF, prevVal))

            val valAliasesList = ArrayList<Pair<Int, List<String>>>()
            for (v in observed.sorted()) {
                val vAliases = collectValueAliases(p, v).map(::normalizeAlias).distinct()
                if (vAliases.isNotEmpty()) {
                    valAliasesList.add(v to vAliases)
                }
            }
            writeVarInt(raw, valAliasesList.size)
            for ((v, vAliases) in valAliasesList) {
                writeVarInt(raw, v)
                writeVarInt(raw, vAliases.size)
                for (a in vAliases) writeString(raw, a)
            }

            writeVarInt(raw, runs.size)
            for (r in runs) {
                writeVarInt(raw, r[1] - r[0])
                writeVarInt(raw, r[2])
            }
        }

        // 3. Script_Extensions aliases + non-default scx entries per script
        val scxAliases = collectPropAliases(UProperty.SCRIPT_EXTENSIONS).map(::normalizeAlias).distinct()
        writeVarInt(raw, scxAliases.size)
        for (a in scxAliases) writeString(raw, a)

        val bs = BitSet()
        val scxExtrasByScript = HashMap<Int, ArrayList<Int>>()
        for (cp in 0..0x10FFFF) {
            val baseScript = UCharacter.getIntPropertyValue(cp, UProperty.SCRIPT)
            UScript.getScriptExtensions(cp, bs)
            var s = bs.nextSetBit(0)
            while (s >= 0) {
                if (s != baseScript) {
                    scxExtrasByScript.getOrPut(s) { ArrayList() }.add(cp)
                }
                s = bs.nextSetBit(s + 1)
            }
        }
        writeVarInt(raw, scxExtrasByScript.size)
        for ((sc, cps) in scxExtrasByScript.entries.sortedBy { it.key }) {
            writeVarInt(raw, sc)
            val ranges = ArrayList<IntArray>()
            var lo = cps[0]
            var hi = cps[0]
            for (i in 1 until cps.size) {
                val cp = cps[i]
                if (cp == hi + 1) {
                    hi = cp
                } else {
                    ranges.add(intArrayOf(lo, hi))
                    lo = cp
                    hi = cp
                }
            }
            ranges.add(intArrayOf(lo, hi))
            writeVarInt(raw, ranges.size)
            var prevNext = 0
            for (r in ranges) {
                writeVarInt(raw, r[0] - prevNext)
                writeVarInt(raw, r[1] - r[0])
                prevNext = r[1] + 1
            }
        }

        // 4. General_Category_Mask aliases & compound masks
        val gcmAliases = collectPropAliases(UProperty.GENERAL_CATEGORY_MASK).map(::normalizeAlias).distinct()
        writeVarInt(raw, gcmAliases.size)
        for (a in gcmAliases) writeString(raw, a)

        val gcmMasks = LinkedHashMap<Int, List<String>>()
        for (bit in 0..30) {
            val mask = 1 shl bit
            val names = collectValueAliases(UProperty.GENERAL_CATEGORY_MASK, mask).map(::normalizeAlias).distinct()
            if (names.isNotEmpty()) gcmMasks[mask] = names
        }
        for (compoundAlias in listOf("C", "L", "LC", "M", "N", "P", "S", "Z", "cntrl", "digit", "punct")) {
            val mask = UCharacter.getPropertyValueEnum(UProperty.GENERAL_CATEGORY_MASK, compoundAlias)
            val names = collectValueAliases(UProperty.GENERAL_CATEGORY_MASK, mask).map(::normalizeAlias).distinct()
            if (names.isNotEmpty()) gcmMasks[mask] = names
        }
        writeVarInt(raw, gcmMasks.size)
        for ((mask, names) in gcmMasks) {
            writeVarInt(raw, mask)
            writeVarInt(raw, names.size)
            for (a in names) writeString(raw, a)
        }

        // 5. Age (distinct version table + RLE across 0..0x10FFFF)
        val ageAliases = collectPropAliases(UProperty.AGE).map(::normalizeAlias).distinct()
        writeVarInt(raw, ageAliases.size)
        for (a in ageAliases) writeString(raw, a)

        val versionIds = LinkedHashMap<Int, Int>()
        val versions = ArrayList<Int>()
        val ageRuns = ArrayList<IntArray>()
        fun verCode(cp: Int): Int {
            val v = UCharacter.getAge(cp)
            return ((v.major and 0xFF) shl 8) or (v.minor and 0xFF)
        }
        fun verIdx(code: Int): Int = versionIds.getOrPut(code) {
            val idx = versions.size
            versions.add(code)
            idx
        }
        var ageStart = 0
        var prevAgeIdx = verIdx(verCode(0))
        for (cp in 1..0x10FFFF) {
            val idx = verIdx(verCode(cp))
            if (idx != prevAgeIdx) {
                ageRuns.add(intArrayOf(ageStart, cp - 1, prevAgeIdx))
                ageStart = cp
                prevAgeIdx = idx
            }
        }
        ageRuns.add(intArrayOf(ageStart, 0x10FFFF, prevAgeIdx))
        writeVarInt(raw, versions.size)
        for (code in versions) writeVarInt(raw, code)
        writeVarInt(raw, ageRuns.size)
        for (r in ageRuns) {
            writeVarInt(raw, r[1] - r[0])
            writeVarInt(raw, r[2])
        }

        // 6. Numeric_Value
        val nvAliases = collectPropAliases(UProperty.NUMERIC_VALUE).map(::normalizeAlias).distinct()
        writeVarInt(raw, nvAliases.size)
        for (a in nvAliases) writeString(raw, a)

        val distinctDoubles = ArrayList<Double>()
        val doubleToIdx = HashMap<Long, Int>()
        val nvEntries = ArrayList<IntArray>() // [lo, hi, valIdx]
        var nvLo = -1
        var nvHi = -1
        var nvValIdx = -1
        for (cp in 0..0x10FFFF) {
            val d = UCharacter.getUnicodeNumericValue(cp)
            if (d != UCharacter.NO_NUMERIC_VALUE) {
                val bits = d.toRawBits()
                val idx = doubleToIdx.getOrPut(bits) {
                    val i = distinctDoubles.size
                    distinctDoubles.add(d)
                    i
                }
                if (nvLo >= 0 && cp == nvHi + 1 && idx == nvValIdx) {
                    nvHi = cp
                } else {
                    if (nvLo >= 0) nvEntries.add(intArrayOf(nvLo, nvHi, nvValIdx))
                    nvLo = cp
                    nvHi = cp
                    nvValIdx = idx
                }
            }
        }
        if (nvLo >= 0) nvEntries.add(intArrayOf(nvLo, nvHi, nvValIdx))
        writeVarInt(raw, distinctDoubles.size)
        for (d in distinctDoubles) writeLong(raw, d.toRawBits())
        writeVarInt(raw, nvEntries.size)
        var prevNvNext = 0
        for (e in nvEntries) {
            writeVarInt(raw, e[0] - prevNvNext)
            writeVarInt(raw, e[1] - e[0])
            writeVarInt(raw, e[2])
            prevNvNext = e[1] + 1
        }

        // 7. Name property aliases (resolved with clear UnsupportedOperationException until names payload lands)
        val naAliases = collectPropAliases(UProperty.NAME).map(::normalizeAlias).distinct()
        writeVarInt(raw, naAliases.size)
        for (a in naAliases) writeString(raw, a)

        val rawBytes = raw.toByteArray()
        val deflated = ByteArrayOutputStream()
        DeflaterOutputStream(deflated, Deflater(Deflater.BEST_COMPRESSION, true)).use {
            it.write(rawBytes)
        }
        @OptIn(ExperimentalEncodingApi::class)
        return Base64.encode(deflated.toByteArray()) to rawBytes.size
    }

    private fun generate(): String {
        val (b64, rawSize) = generatePayloadBase64()
        val chunks = b64.chunked(110)
        val out = StringBuilder(b64.length + 1024)
        out.append(
            """
            |package com.oddlyclever.kucene.analysis.icu.internal
            |
            |// Generated by UnicodePropertyDataGeneratorTest from ICU4J 77.1 (Unicode 16.0.0).
            |// Do not edit manually; regenerate with -Pregenerate=true.
            |
            |/**
            | * Raw-DEFLATE compressed UCD 16.0.0 binary, enumerated, mask, script-extension, age, numeric-value,
            | * and alias tables extracted from ICU4J 77.1 for [UnicodePropertySupport].
            | */
            |internal object UnicodePropertyData {
            |    const val RAW_SIZE: Int = $rawSize
            |    val PAYLOAD_CHUNKS: Array<String> = arrayOf(
            |
            """.trimMargin(),
        )
        for (chunk in chunks) {
            out.append("        \"").append(chunk).append("\",\n")
        }
        out.append(
            """
            |    )
            |}
            |
            """.trimMargin(),
        )
        return out.toString()
    }

    @Test
    fun generatedUnicodePropertyDataIsCurrent() {
        val generated = generate()
        if (System.getProperty("regenerate") == "true" || System.getenv("REGENERATE_ICU_DATA") != null) {
            target.parentFile.mkdirs()
            target.writeText(generated)
        }
        assertEquals(generated, target.readText(), "UnicodePropertyData.kt is stale; regenerate with -Pregenerate=true")
    }

    @Test
    fun rawInflateMatchesDeflaterAcrossBlockTypes() {
        fun rawDeflate(bytes: ByteArray, level: Int = Deflater.DEFAULT_COMPRESSION): ByteArray {
            val out = ByteArrayOutputStream()
            DeflaterOutputStream(out, Deflater(level, true)).use { it.write(bytes) }
            return out.toByteArray()
        }

        val samples = listOf(
            ByteArray(0),
            byteArrayOf(42),
            "hello world hello world hello world!".encodeToByteArray(),
            ByteArray(2048) { (it % 7).toByte() },
            Random(12345).nextBytes(4096),
            Random(99).nextBytes(32_000),
        )
        for (sample in samples) {
            for (level in intArrayOf(Deflater.NO_COMPRESSION, Deflater.BEST_SPEED, Deflater.BEST_COMPRESSION)) {
                val compressed = rawDeflate(sample, level)
                val roundTripped = RawInflate.inflate(compressed, maxOf(16, sample.size))
                assertContentEquals(sample, roundTripped, "Mismatch for size=${sample.size}, level=$level")
            }
        }
        // Also verify inflating the full UnicodePropertyData payload works without error
        assertEquals(UnicodePropertyData.RAW_SIZE, UnicodePropertySupport.decodedSize())
    }
}
