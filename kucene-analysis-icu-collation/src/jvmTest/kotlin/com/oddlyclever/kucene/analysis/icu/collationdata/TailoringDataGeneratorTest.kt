package com.oddlyclever.kucene.analysis.icu.collationdata

import com.ibm.icu.impl.ICUResourceBundle
import com.ibm.icu.util.UResourceBundle
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.Deflater
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Resolves every ICU 77 collation bundle as ICU4J's `CollationLoader` does (bundle fallback, `collations/default`,
 * each available collation type with `findWithFallback`) and writes the result as an index, each distinct
 * `%%CollationBin` tailoring binary, and compressed `Sequence` collation rule strings ([CollationRulesData]).
 * Run with `-Pregenerate=true` to rewrite the files.
 */
class TailoringDataGeneratorTest {
    private val dir = File("src/commonMain/kotlin/com/oddlyclever/kucene/analysis/icu/collationdata/internal")
    private val base = "com/ibm/icu/impl/data/icudata/coll"

    private fun bundleNames(): List<String> {
        val index = UResourceBundle.getBundleInstance(base, "res_index", ICUResourceBundle::class.java.classLoader)
        val installed = index.get("InstalledLocales")
        return ((0 until installed.size).map { installed.get(it).key } + "root").sorted()
    }

    private fun name(l: com.ibm.icu.util.ULocale): String = l.name.let { if (it.isEmpty() || it == "root") "root" else it }

    private fun writeVarInt(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while (v >= 0x80) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v)
    }

    private fun writeString(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        writeVarInt(out, bytes.size)
        out.write(bytes)
    }

    private fun rawDeflate(raw: ByteArray): ByteArray {
        val def = Deflater(Deflater.BEST_COMPRESSION, true)
        def.setInput(raw)
        def.finish()
        val buf = ByteArray(4096)
        val out = ByteArrayOutputStream(raw.size / 2)
        while (!def.finished()) {
            val n = def.deflate(buf)
            out.write(buf, 0, n)
        }
        def.end()
        return out.toByteArray()
    }

    @Test
    fun generatedTailoringDataIsCurrent() {
        val bins = LinkedHashMap<String, Int>()
        val uniqueRuleIds = LinkedHashMap<String, Int>()
        val bundleRuleEntries = LinkedHashMap<String, List<Pair<String, Int>>>()
        val index = StringBuilder()
        for (bundleName in bundleNames()) {
            val bundle = ICUResourceBundle.getBundleInstance(base, com.ibm.icu.util.ULocale(bundleName), ICUResourceBundle.OpenType.LOCALE_ROOT) as ICUResourceBundle
            val collations = try { bundle.get("collations") as ICUResourceBundle } catch (e: java.util.MissingResourceException) { null }
            val defaultType = collations?.findStringWithFallback("default") ?: "standard"
            val types = sortedSetOf<String>()
            var b: ICUResourceBundle? = bundle
            while (b != null) {
                try {
                    val c = b.get("collations")
                    for (i in 0 until c.size) if (c.get(i).key != "default") types += c.get(i).key
                } catch (_: java.util.MissingResourceException) {
                }
                b = b.parent as ICUResourceBundle?
            }
            index.append(bundleName).append('|').append(defaultType).append('|')
            val entries = ArrayList<String>()
            val ruleEntries = ArrayList<Pair<String, Int>>()
            for (type in types) {
                val typeLower = type.lowercase()
                val seq = try {
                    bundle.getWithFallback("collations/$typeLower").getString("Sequence")
                } catch (_: java.util.MissingResourceException) {
                    null
                }
                if (seq != null) {
                    val rIdx = uniqueRuleIds.getOrPut(seq) { uniqueRuleIds.size }
                    ruleEntries += typeLower to rIdx
                }
                val data = collations?.findWithFallback(type) as ICUResourceBundle? ?: continue
                val actual = name(data.uLocale)
                val key = if (actual == "root" && type == "standard") {
                    "root"
                } else if (!data.keys.toList().contains("%%CollationBin")) {
                    // ICU4J's CollationLoader fails for such a type; record it so Kucene fails the same way.
                    "missing"
                } else {
                    val bytes = data.get("%%CollationBin").binary.let { bb -> ByteArray(bb.remaining()).also { bb.get(it) } }
                    val b64 = Base64.getEncoder().encodeToString(bytes)
                    "T" + bins.getOrPut(b64) { bins.size }
                }
                entries += "$type=$key"
            }
            bundleRuleEntries[bundleName] = ruleEntries
            index.append(entries.joinToString(",")).append(';')
        }
        val outputs = LinkedHashMap<String, String>()
        val header = "package com.oddlyclever.kucene.analysis.icu.collationdata.internal\n\n" +
            "// Generated by TailoringDataGeneratorTest from ICU4J 77.1's coll/ bundles (Copyright Unicode, Inc. and others,\n" +
            "// https://www.unicode.org/copyright.html). Do not edit; regenerate with -Pregenerate=true.\n\n"
        val idx = StringBuilder(header)
        idx.append("/** Each collation bundle: `name|defaultType|type=tailoring,...;`, tailorings named `T<n>` or `root`. */\n")
        idx.append("internal object TailoringIndex {\n    val INDEX: String = listOf<String>(\n")
        for (chunk in index.toString().chunked(30_000)) idx.append("        \"").append(chunk).append("\",\n")
        idx.append("    ).joinToString(\"\")\n\n")
        idx.append("    fun binary(name: String): String? = when (name) {\n")
        for ((_, n) in bins) idx.append("        \"T$n\" -> T$n.BASE64\n")
        idx.append("        else -> null\n    }\n}\n")
        outputs["TailoringIndex"] = idx.toString()
        for ((b64, n) in bins) {
            val sb = StringBuilder(header)
            sb.append("internal object T$n {\n    val BASE64: String = listOf<String>(\n")
            for (chunk in b64.chunked(60_000)) sb.append("        \"").append(chunk).append("\",\n")
            sb.append("    ).joinToString(\"\")\n}\n")
            outputs["T$n"] = sb.toString()
        }

        // Pack compressed collation Sequence rule strings
        val rulesStream = ByteArrayOutputStream()
        writeVarInt(rulesStream, uniqueRuleIds.size)
        for (rule in uniqueRuleIds.keys) writeString(rulesStream, rule)
        writeVarInt(rulesStream, bundleRuleEntries.size)
        for ((bundleName, list) in bundleRuleEntries) {
            writeString(rulesStream, bundleName)
            writeVarInt(rulesStream, list.size)
            for ((typeLower, rIdx) in list) {
                writeString(rulesStream, typeLower)
                writeVarInt(rulesStream, rIdx)
            }
        }
        val rawRules = rulesStream.toByteArray()
        val rulesB64 = Base64.getEncoder().encodeToString(rawDeflate(rawRules))
        val rulesKt = StringBuilder(header)
        rulesKt.append("/** Raw-DEFLATE compressed ICU 77.1 collation `Sequence` rules (${bundleRuleEntries.size} bundles, ${uniqueRuleIds.size} unique rule strings). */\n")
        rulesKt.append("internal object CollationRulesData {\n")
        rulesKt.append("    const val RAW_SIZE: Int = ${rawRules.size}\n")
        rulesKt.append("    val PAYLOAD_CHUNKS: Array<String> = arrayOf(\n")
        for (chunk in rulesB64.chunked(120)) rulesKt.append("        \"").append(chunk).append("\",\n")
        rulesKt.append("    )\n}\n")
        outputs["CollationRulesData"] = rulesKt.toString()

        val regenerate = System.getProperty("regenerate") == "true"
        if (regenerate) {
            dir.listFiles()!!.filter { it.name.matches(Regex("T\\d+\\.kt")) }.forEach { it.delete() }
            for ((name, text) in outputs) File(dir, "$name.kt").writeText(text)
        }
        for ((name, text) in outputs) assertEquals(text, File(dir, "$name.kt").readText(), "$name.kt is stale; regenerate with -Pregenerate=true")
        assertEquals(outputs.keys.filter { it.startsWith("T") && it != "TailoringIndex" }.toSet(),
            dir.listFiles()!!.map { it.name.removeSuffix(".kt") }.filter { it.matches(Regex("T\\d+")) }.toSet(), "stale tailoring files")
    }

    @Test
    fun collationRulesMatchIcu4jLoadRules() {
        for (bundleName in bundleNames()) {
            val bundle = ICUResourceBundle.getBundleInstance(base, com.ibm.icu.util.ULocale(bundleName), ICUResourceBundle.OpenType.LOCALE_ROOT) as ICUResourceBundle
            val types = sortedSetOf<String>()
            var b: ICUResourceBundle? = bundle
            while (b != null) {
                try {
                    val c = b.get("collations")
                    for (i in 0 until c.size) if (c.get(i).key != "default") types += c.get(i).key
                } catch (_: java.util.MissingResourceException) {
                }
                b = b.parent as ICUResourceBundle?
            }
            for (type in types) {
                val expected = bundle.getWithFallback("collations/${type.lowercase()}").getString("Sequence")
                assertEquals(
                    expected,
                    ICUCollationRootData.collationRules(bundleName, type),
                    "Rule mismatch for $bundleName/$type",
                )
            }
        }
        // Fallback, BCP-47 alias, private-*, and missing checks
        assertEquals(ICUCollationRootData.collationRules("de", "phonebook"), ICUCollationRootData.collationRules("de_DE", "phonebook"))
        assertEquals(ICUCollationRootData.collationRules("de", "phonebook"), ICUCollationRootData.collationRules("de", "phonebk"))
        assertEquals(ICUCollationRootData.collationRules("root", "standard"), ICUCollationRootData.collationRules("en_US", "standard"))
        assertEquals(ICUCollationRootData.collationRules("root", "private-unihan"), ICUCollationRootData.collationRules("und", "private-unihan"))
        assertEquals(ICUCollationRootData.collationRules("ja", "private-kana"), ICUCollationRootData.collationRules("ja_JP", "private-kana"))
        assertEquals(ICUCollationRootData.collationRules("zh", "private-pinyin"), ICUCollationRootData.collationRules("zh_Hans", "private-pinyin"))
        assertNull(ICUCollationRootData.collationRules("de", "nonexistent_type"))
    }
}
