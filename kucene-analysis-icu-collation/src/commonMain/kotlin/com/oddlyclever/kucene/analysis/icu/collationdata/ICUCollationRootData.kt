package com.oddlyclever.kucene.analysis.icu.collationdata

import com.oddlyclever.kucene.analysis.icu.collation.ICUCollationData
import com.oddlyclever.kucene.analysis.icu.collation.ICUCollationDataSource
import com.oddlyclever.kucene.analysis.icu.collationdata.internal.CollationRawInflate
import com.oddlyclever.kucene.analysis.icu.collationdata.internal.CollationRulesData
import com.oddlyclever.kucene.analysis.icu.collationdata.internal.RootCollationData
import com.oddlyclever.kucene.analysis.icu.collationdata.internal.TailoringIndex
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * ICU 77's collation data (CLDR 47 root collation, locale tailorings, and `Sequence` rules, Unicode 16.0.0),
 * the data behind the collation keys Lucene 10.6's `ICUCollationKeyAnalyzer` indexes. Call [install] once
 * before creating collators.
 */
public object ICUCollationRootData : ICUCollationDataSource {
    private val rulesByBundle: Map<String, Map<String, String>> by lazy { loadRulesTable() }

    /** Registers this data with [ICUCollationData]. */
    public fun install() {
        ICUCollationData.register(this)
    }

    @OptIn(ExperimentalEncodingApi::class)
    override fun rootData(): ByteArray = Base64.decode(RootCollationData.BASE64)

    override fun tailoringIndex(): String = TailoringIndex.INDEX

    @OptIn(ExperimentalEncodingApi::class)
    override fun tailoringData(name: String): ByteArray? = TailoringIndex.binary(name)?.let { Base64.decode(it) }

    override fun collationRules(localeID: String, collationType: String): String? {
        val rawType = collationType.trim().lowercase().ifEmpty { "standard" }
        val canonicalType = TYPE_ALIASES[rawType] ?: rawType
        val candidate = normalizeLocale(localeID)
        val table = rulesByBundle
        var cur = candidate
        while (true) {
            val map = table[cur]
            if (map != null) {
                map[canonicalType]?.let { return it }
                if (canonicalType != rawType) map[rawType]?.let { return it }
            }
            if (cur == "root") break
            val cut = cur.lastIndexOf('_')
            cur = if (cut < 0) "root" else cur.substring(0, cut).trimEnd('_').ifEmpty { "root" }
        }
        return null
    }

    private fun normalizeLocale(localeID: String): String {
        val trimmed = localeID.trim().substringBefore('@').replace('-', '_')
        if (trimmed.isEmpty() || trimmed.equals("root", ignoreCase = true) || trimmed.equals("und", ignoreCase = true)) {
            return "root"
        }
        val parts = trimmed.split('_').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "root"
        val out = ArrayList<String>(parts.size)
        var i = 0
        val lang = parts[0].lowercase()
        if (lang == "und" || lang == "root") return "root"
        out += lang
        i++
        if (i < parts.size && parts[i].length == 4 && parts[i].all { it.isLetter() }) {
            out += parts[i].lowercase().replaceFirstChar { it.uppercaseChar() }
            i++
        }
        while (i < parts.size) {
            out += parts[i].uppercase()
            i++
        }
        return out.joinToString("_")
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun loadRulesTable(): Map<String, Map<String, String>> {
        val totalLen = CollationRulesData.PAYLOAD_CHUNKS.sumOf { it.length }
        val joined = StringBuilder(totalLen)
        for (chunk in CollationRulesData.PAYLOAD_CHUNKS) joined.append(chunk)
        val raw = CollationRawInflate.inflate(Base64.decode(joined.toString()), CollationRulesData.RAW_SIZE)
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
        val uniqueRules = Array(uniqueCount) { readString() }
        val bundleCount = readVarInt()
        val bundles = HashMap<String, Map<String, String>>(bundleCount * 2)
        repeat(bundleCount) {
            val bundleName = readString()
            val entryCount = readVarInt()
            val map = HashMap<String, String>(entryCount * 2)
            repeat(entryCount) {
                val type = readString()
                val ruleIdx = readVarInt()
                map[type] = uniqueRules[ruleIdx]
            }
            bundles[bundleName] = map
        }
        return bundles
    }

    private val TYPE_ALIASES = mapOf(
        "phonebk" to "phonebook",
        "dict" to "dictionary",
        "trad" to "traditional",
        "gb2312" to "gb2312han",
        "big5" to "big5han",
    )
}
