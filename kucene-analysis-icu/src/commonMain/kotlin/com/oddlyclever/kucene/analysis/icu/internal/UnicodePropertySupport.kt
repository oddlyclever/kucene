package com.oddlyclever.kucene.analysis.icu.internal

import com.oddlyclever.kucene.analysis.icu.translit.ICUTransliterators
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Resolves ICU `UnicodeSet` property expressions (`[:Prop:]`, `[:Prop=Value:]`, `\p{...}`, `\P{...}`)
 * against the UCD 16.0.0 property and alias tables in [UnicodePropertyData].
 */
internal object UnicodePropertySupport {
    private const val PROP_GENERAL_CATEGORY: Int = 4101
    private const val PROP_CCC: Int = 4098
    private const val PROP_LCCC: Int = 4112
    private const val PROP_TCCC: Int = 4113
    private const val PROP_SCRIPT: Int = 4106
    private const val PROP_GENERAL_CATEGORY_MASK: Int = 8192
    private const val PROP_NUMERIC_VALUE: Int = 12288
    private const val PROP_AGE: Int = 16384
    private const val PROP_NAME: Int = 16389
    private const val PROP_SCRIPT_EXTENSIONS: Int = 28672

    private val BOOL_TRUE = setOf("y", "yes", "t", "true", "1")
    private val BOOL_FALSE = setOf("n", "no", "f", "false", "0")

    private class BlobReader(val data: ByteArray, var pos: Int = 0) {
        fun readVarInt(): Int {
            var result = 0
            var shift = 0
            while (true) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
        }

        fun skipVarInts(count: Int) {
            repeat(count) {
                while ((data[pos++].toInt() and 0x80) != 0) {
                    // scan to terminating byte
                }
            }
        }

        fun readString(): String {
            val len = readVarInt()
            val s = data.decodeToString(pos, pos + len)
            pos += len
            return s
        }

        fun readLong(): Long {
            var result = 0L
            for (i in 0 until 8) {
                result = (result shl 8) or (data[pos++].toInt().toLong() and 0xFFL)
            }
            return result
        }
    }

    private class BinarySlice(val startPos: Int, val rangeCount: Int)
    private class IntSlice(val propId: Int, val startPos: Int, val runCount: Int, val valueByAlias: Map<String, Int>)
    private class ScxSlice(val startPos: Int, val rangeCount: Int)

    private class Index(
        val raw: ByteArray,
        val propByAlias: Map<String, Int>,
        val binarySlices: Map<Int, BinarySlice>,
        val intSlices: Map<Int, IntSlice>,
        val scxByScript: Map<Int, ScxSlice>,
        val gcmByAlias: Map<String, Int>,
        val ageVersions: IntArray,
        val ageStartPos: Int,
        val ageRunCount: Int,
        val nvDoubles: DoubleArray,
        val nvStartPos: Int,
        val nvEntryCount: Int,
    )

    private val index: Index by lazy { buildIndex() }

    internal fun decodedSize(): Int = index.raw.size

    @OptIn(ExperimentalEncodingApi::class)
    private fun buildIndex(): Index {
        val totalLen = UnicodePropertyData.PAYLOAD_CHUNKS.sumOf { it.length }
        val joined = StringBuilder(totalLen)
        for (chunk in UnicodePropertyData.PAYLOAD_CHUNKS) joined.append(chunk)
        val raw = RawInflate.inflate(Base64.decode(joined.toString()), UnicodePropertyData.RAW_SIZE)
        val r = BlobReader(raw)

        val propByAlias = HashMap<String, Int>(256)
        val binarySlices = HashMap<Int, BinarySlice>(96)
        val intSlices = HashMap<Int, IntSlice>(32)

        // 1. Binary properties
        val binCount = r.readVarInt()
        repeat(binCount) {
            val propId = r.readVarInt()
            val aliasCount = r.readVarInt()
            repeat(aliasCount) { propByAlias[r.readString()] = propId }
            val rangeCount = r.readVarInt()
            val startPos = r.pos
            r.skipVarInts(rangeCount * 2)
            binarySlices[propId] = BinarySlice(startPos, rangeCount)
        }

        // 2. Int properties
        val intCount = r.readVarInt()
        repeat(intCount) {
            val propId = r.readVarInt()
            val aliasCount = r.readVarInt()
            repeat(aliasCount) { propByAlias[r.readString()] = propId }
            val valueEntryCount = r.readVarInt()
            val valueByAlias = HashMap<String, Int>(valueEntryCount * 2)
            repeat(valueEntryCount) {
                val value = r.readVarInt()
                val vAliasCount = r.readVarInt()
                repeat(vAliasCount) { valueByAlias[r.readString()] = value }
            }
            val runCount = r.readVarInt()
            val startPos = r.pos
            r.skipVarInts(runCount * 2)
            intSlices[propId] = IntSlice(propId, startPos, runCount, valueByAlias)
        }

        // 3. Script_Extensions
        val scxAliasCount = r.readVarInt()
        repeat(scxAliasCount) { propByAlias[r.readString()] = PROP_SCRIPT_EXTENSIONS }
        val scxScriptCount = r.readVarInt()
        val scxByScript = HashMap<Int, ScxSlice>(scxScriptCount * 2)
        repeat(scxScriptCount) {
            val sc = r.readVarInt()
            val rangeCount = r.readVarInt()
            val startPos = r.pos
            r.skipVarInts(rangeCount * 2)
            scxByScript[sc] = ScxSlice(startPos, rangeCount)
        }

        // 4. General_Category_Mask
        val gcmAliasCount = r.readVarInt()
        repeat(gcmAliasCount) { propByAlias[r.readString()] = PROP_GENERAL_CATEGORY_MASK }
        val gcmMaskCount = r.readVarInt()
        val gcmByAlias = HashMap<String, Int>(gcmMaskCount * 2)
        repeat(gcmMaskCount) {
            val mask = r.readVarInt()
            val mAliasCount = r.readVarInt()
            repeat(mAliasCount) { gcmByAlias[r.readString()] = mask }
        }

        // 5. Age
        val ageAliasCount = r.readVarInt()
        repeat(ageAliasCount) { propByAlias[r.readString()] = PROP_AGE }
        val ageVerCount = r.readVarInt()
        val ageVersions = IntArray(ageVerCount) { r.readVarInt() }
        val ageRunCount = r.readVarInt()
        val ageStartPos = r.pos
        r.skipVarInts(ageRunCount * 2)

        // 6. Numeric_Value
        val nvAliasCount = r.readVarInt()
        repeat(nvAliasCount) { propByAlias[r.readString()] = PROP_NUMERIC_VALUE }
        val nvDistinctCount = r.readVarInt()
        val nvDoubles = DoubleArray(nvDistinctCount) { Double.fromBits(r.readLong()) }
        val nvEntryCount = r.readVarInt()
        val nvStartPos = r.pos
        r.skipVarInts(nvEntryCount * 3)

        // 7. Name
        val naAliasCount = r.readVarInt()
        repeat(naAliasCount) { propByAlias[r.readString()] = PROP_NAME }

        return Index(
            raw = raw,
            propByAlias = propByAlias,
            binarySlices = binarySlices,
            intSlices = intSlices,
            scxByScript = scxByScript,
            gcmByAlias = gcmByAlias,
            ageVersions = ageVersions,
            ageStartPos = ageStartPos,
            ageRunCount = ageRunCount,
            nvDoubles = nvDoubles,
            nvStartPos = nvStartPos,
            nvEntryCount = nvEntryCount,
        )
    }

    fun resolvePropertySet(propertyAlias: String, valueAlias: String): IntArray {
        val idx = index
        val propNorm = normalizeAlias(propertyAlias)
        val valTrimmed = valueAlias.trim()
        val valNorm = normalizeAlias(valTrimmed)

        if (valTrimmed.isEmpty()) {
            when (propNorm) {
                "any" -> return intArrayOf(0, 0x10FFFF)
                "ascii" -> return intArrayOf(0, 0x7F)
                "assigned" -> {
                    val unassignedMask = idx.gcmByAlias["cn"] ?: 1
                    return complement(decodeGeneralCategoryMask(idx, unassignedMask))
                }
            }
            idx.gcmByAlias[propNorm]?.let { return decodeGeneralCategoryMask(idx, it) }
            idx.intSlices[PROP_SCRIPT]?.valueByAlias?.get(propNorm)?.let { sc ->
                return decodeIntMatch(idx, idx.intSlices.getValue(PROP_SCRIPT), sc)
            }
            idx.propByAlias[propNorm]?.let { propId ->
                idx.binarySlices[propId]?.let { return decodeBinaryRanges(idx.raw, it) }
            }
            throw IllegalArgumentException("Invalid or unknown UnicodeSet property alias: \"$propertyAlias\"")
        }

        val propId = idx.propByAlias[propNorm]
            ?: throw IllegalArgumentException("Invalid UnicodeSet property alias: \"$propertyAlias=$valueAlias\"")

        // Binary property with explicit boolean value
        idx.binarySlices[propId]?.let { slice ->
            return when {
                valNorm in BOOL_TRUE -> decodeBinaryRanges(idx.raw, slice)
                valNorm in BOOL_FALSE -> complement(decodeBinaryRanges(idx.raw, slice))
                else -> throw IllegalArgumentException("Invalid boolean property value '$valueAlias' for '$propertyAlias'")
            }
        }

        return when (propId) {
            PROP_GENERAL_CATEGORY, PROP_GENERAL_CATEGORY_MASK -> {
                val mask = idx.gcmByAlias[valNorm]
                    ?: idx.intSlices[PROP_GENERAL_CATEGORY]?.valueByAlias?.get(valNorm)?.let { 1 shl it }
                    ?: throw IllegalArgumentException("Invalid General_Category value '$valueAlias'")
                decodeGeneralCategoryMask(idx, mask)
            }
            PROP_SCRIPT_EXTENSIONS -> {
                val sc = idx.intSlices[PROP_SCRIPT]?.valueByAlias?.get(valNorm)
                    ?: throw IllegalArgumentException("Invalid Script_Extensions value '$valueAlias'")
                val base = decodeIntMatch(idx, idx.intSlices.getValue(PROP_SCRIPT), sc)
                val extraSlice = idx.scxByScript[sc] ?: return base
                val extras = decodeBinaryRanges(idx.raw, BinarySlice(extraSlice.startPos, extraSlice.rangeCount))
                union(base, extras)
            }
            PROP_CCC, PROP_LCCC, PROP_TCCC -> {
                val slice = idx.intSlices.getValue(propId)
                val cccSlice = idx.intSlices.getValue(PROP_CCC)
                val num = valTrimmed.toIntOrNull()
                val target = when {
                    num != null && num in 0..255 -> num
                    else -> slice.valueByAlias[valNorm] ?: cccSlice.valueByAlias[valNorm]
                        ?: throw IllegalArgumentException("Invalid combining class value '$valueAlias' for '$propertyAlias'")
                }
                decodeIntMatch(idx, slice, target)
            }
            PROP_AGE -> resolveAge(idx, valTrimmed)
            PROP_NUMERIC_VALUE -> resolveNumericValue(idx, valTrimmed)
            PROP_NAME -> {
                val src = ICUTransliterators.currentSource()
                    ?: throw UnsupportedOperationException(
                        "Unicode Name property ([:$propertyAlias=$valueAlias:]) requires kucene-analysis-icu-translit",
                    )
                if (src.unicodeName(0x0041) == null) {
                    throw UnsupportedOperationException(
                        "Unicode Name property ([:$propertyAlias=$valueAlias:]) requires kucene-analysis-icu-translit",
                    )
                }
                val cp = src.codePointForName(valTrimmed)
                if (cp < 0) {
                    throw IllegalArgumentException("Invalid Unicode character name: \"$valueAlias\"")
                }
                intArrayOf(cp, cp)
            }
            else -> {
                val slice = idx.intSlices[propId]
                    ?: throw IllegalArgumentException("Unsupported UnicodeSet property '$propertyAlias=$valueAlias'")
                val target = slice.valueByAlias[valNorm]
                    ?: throw IllegalArgumentException("Invalid value '$valueAlias' for property '$propertyAlias'")
                decodeIntMatch(idx, slice, target)
            }
        }
    }

    private fun decodeBinaryRanges(raw: ByteArray, slice: BinarySlice): IntArray {
        val r = BlobReader(raw, slice.startPos)
        val out = IntArray(slice.rangeCount * 2)
        var prevNext = 0
        for (i in 0 until slice.rangeCount) {
            val lo = prevNext + r.readVarInt()
            val hi = lo + r.readVarInt()
            out[2 * i] = lo
            out[2 * i + 1] = hi
            prevNext = hi + 1
        }
        return out
    }

    private fun decodeIntMatch(idx: Index, slice: IntSlice, targetValue: Int): IntArray {
        val r = BlobReader(idx.raw, slice.startPos)
        val out = ArrayList<Int>(64)
        var cp = 0
        repeat(slice.runCount) {
            val spanMinusOne = r.readVarInt()
            val v = r.readVarInt()
            val end = cp + spanMinusOne
            if (v == targetValue) {
                appendMerged(out, cp, end)
            }
            cp = end + 1
        }
        return out.toIntArray()
    }

    private fun decodeGeneralCategoryMask(idx: Index, mask: Int): IntArray {
        val slice = idx.intSlices.getValue(PROP_GENERAL_CATEGORY)
        val r = BlobReader(idx.raw, slice.startPos)
        val out = ArrayList<Int>(128)
        var cp = 0
        repeat(slice.runCount) {
            val spanMinusOne = r.readVarInt()
            val gc = r.readVarInt()
            val end = cp + spanMinusOne
            if ((mask and (1 shl gc)) != 0) {
                appendMerged(out, cp, end)
            }
            cp = end + 1
        }
        return out.toIntArray()
    }

    private fun resolveAge(idx: Index, versionStr: String): IntArray {
        val parts = versionStr.split('.')
        require(parts.size in 1..4) { "Invalid Unicode Age version: \"$versionStr\"" }
        val nums = IntArray(4)
        for (i in parts.indices) {
            val v = parts[i].toIntOrNull()
                ?: throw IllegalArgumentException("Invalid Unicode Age version: \"$versionStr\"")
            require(v in 0..255) { "Unicode Age component out of range 0..255: \"$versionStr\"" }
            nums[i] = v
        }
        val targetMajorMinor = (nums[0] shl 8) or nums[1]
        if (targetMajorMinor == 0 && nums[2] == 0 && nums[3] == 0) return IntArray(0)

        val r = BlobReader(idx.raw, idx.ageStartPos)
        val out = ArrayList<Int>(128)
        var cp = 0
        repeat(idx.ageRunCount) {
            val spanMinusOne = r.readVarInt()
            val verIdx = r.readVarInt()
            val end = cp + spanMinusOne
            val code = idx.ageVersions[verIdx]
            if (code != 0 && code <= targetMajorMinor) {
                appendMerged(out, cp, end)
            }
            cp = end + 1
        }
        return out.toIntArray()
    }

    private fun resolveNumericValue(idx: Index, rawValue: String): IntArray {
        if (rawValue.equals("NaN", ignoreCase = true)) return IntArray(0)
        val target = rawValue.toDoubleOrNull()
            ?: throw IllegalArgumentException("Invalid Numeric_Value '$rawValue'")
        val r = BlobReader(idx.raw, idx.nvStartPos)
        val out = ArrayList<Int>(64)
        var prevNext = 0
        repeat(idx.nvEntryCount) {
            val lo = prevNext + r.readVarInt()
            val hi = lo + r.readVarInt()
            val valIdx = r.readVarInt()
            prevNext = hi + 1
            if (idx.nvDoubles[valIdx] == target) {
                appendMerged(out, lo, hi)
            }
        }
        return out.toIntArray()
    }

    private fun appendMerged(out: ArrayList<Int>, lo: Int, hi: Int) {
        val sz = out.size
        if (sz > 0 && lo <= out[sz - 1] + 1) {
            if (hi > out[sz - 1]) out[sz - 1] = hi
        } else {
            out.add(lo)
            out.add(hi)
        }
    }

    fun normalizeAlias(alias: String): String {
        val sb = StringBuilder(alias.length)
        for (ch in alias) {
            if (ch == '_' || ch == '-' || ch.isWhitespace()) continue
            sb.append(if (ch in 'A'..'Z') (ch.code + 32).toChar() else ch)
        }
        return sb.toString()
    }

    fun union(a: IntArray, b: IntArray): IntArray {
        if (a.isEmpty()) return b
        if (b.isEmpty()) return a
        val out = ArrayList<Int>(a.size + b.size)
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            if (a[i] <= b[j]) {
                appendMerged(out, a[i], a[i + 1])
                i += 2
            } else {
                appendMerged(out, b[j], b[j + 1])
                j += 2
            }
        }
        while (i < a.size) {
            appendMerged(out, a[i], a[i + 1])
            i += 2
        }
        while (j < b.size) {
            appendMerged(out, b[j], b[j + 1])
            j += 2
        }
        return out.toIntArray()
    }

    fun complement(a: IntArray): IntArray {
        if (a.isEmpty()) return intArrayOf(0, 0x10FFFF)
        val out = ArrayList<Int>(a.size + 2)
        var cur = 0
        var i = 0
        while (i < a.size) {
            val lo = a[i]
            val hi = a[i + 1]
            if (cur < lo) {
                out.add(cur)
                out.add(lo - 1)
            }
            cur = hi + 1
            i += 2
        }
        if (cur <= 0x10FFFF) {
            out.add(cur)
            out.add(0x10FFFF)
        }
        return out.toIntArray()
    }
}
