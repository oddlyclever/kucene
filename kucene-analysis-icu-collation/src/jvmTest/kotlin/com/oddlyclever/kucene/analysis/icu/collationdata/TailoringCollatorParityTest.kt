package com.oddlyclever.kucene.analysis.icu.collationdata

import com.ibm.icu.text.RuleBasedCollator as IcuRuleBasedCollator
import com.ibm.icu.util.ULocale
import com.oddlyclever.kucene.analysis.icu.collation.Collator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every ICU 77 collation locale and collation type against ICU4J 77.1's `Collator.getInstance`: sort keys byte for
 * byte over each locale's exemplar-heavy sample text, at tertiary and identical strength.
 */
class TailoringCollatorParityTest {
    private fun hex(b: ByteArray, n: Int) = (0 until n).joinToString("") { (b[it].toInt() and 0xff).toString(16).padStart(2, '0') }

    private val pool: List<String> by lazy {
        val chars = ArrayList<String>()
        // Letters from every script ICU tailors, plus case, accents, contractions and expansions.
        val ranges = listOf(0x20..0x24F, 0x370..0x3FF, 0x400..0x52F, 0x530..0x58F, 0x590..0x5FF, 0x600..0x6FF, 0x900..0xDFF, 0xE00..0xEFF,
            0xF00..0xF6C, 0x1000..0x109F, 0x10A0..0x10FF, 0x1100..0x11FF, 0x1200..0x137F, 0x13A0..0x13FF, 0x1780..0x17FF, 0x1800..0x18AF,
            0x1E00..0x1EFF, 0x3040..0x30FF, 0x3100..0x312F, 0x4E00..0x4E80, 0x9F80..0x9FA0, 0xAC00..0xAC40, 0xFF00..0xFF60, 0x1F600..0x1F610, 0x1E900..0x1E95F)
        for (r in ranges) for (cp in r) if (Character.isDefined(cp)) chars += String(Character.toChars(cp))
        chars += listOf("ch", "Ch", "CH", "ll", "rr", "dz", "dzs", "cs", "ny", "ss", "aa", "Aa", "ij", "́", "̈", "̌", "̣", "เก")
        chars
    }

    @Test
    fun everyTailoringMatchesIcu() {
        ICUCollationRootData.install()
        val locales = ArrayList<String>()
        for (entry in com.oddlyclever.kucene.analysis.icu.collationdata.internal.TailoringIndex.INDEX.split(';')) {
            if (entry.isEmpty()) continue
            val parts = entry.split('|')
            locales += parts[0]
            for (t in parts[2].split(',')) if (t.isNotEmpty() && !t.endsWith("=missing")) locales += parts[0] + "@collation=" + t.substringBefore('=')
        }
        locales += listOf("de-AT", "sr_Latn_ME", "zh_Hant_TW", "pt_BR", "xx", "en@collation=search", "en@collation=searchjl", "ja@collation=nonsense")
        val random = Random(7)
        val texts = (1..1500).map { (1..1 + random.nextInt(5)).joinToString("") { pool[random.nextInt(pool.size)] } }
        var failures = 0
        val messages = ArrayList<String>()
        for (locale in locales) {
            for (strength in intArrayOf(Collator.TERTIARY, Collator.IDENTICAL)) {
                val icu = com.ibm.icu.text.Collator.getInstance(ULocale(locale)) as IcuRuleBasedCollator
                icu.strength = strength
                val kucene = Collator.getInstance(locale)
                kucene.setStrength(strength)
                for (text in texts) {
                    val e = icu.getRawCollationKey(text, null)
                    val a = kucene.getRawCollationKey(text)
                    if (hex(e.bytes, e.size) != hex(a.bytes, a.size)) {
                        failures++
                        if (messages.size < 10) messages += "$locale/$strength ${text.codePoints().toArray().joinToString(" ") { it.toString(16) }}: ${hex(e.bytes, e.size)} != ${hex(a.bytes, a.size)}"
                        break
                    }
                }
            }
        }
        assertEquals(0, failures, "${locales.size} locales; mismatches:\n" + messages.joinToString("\n"))
    }
}
