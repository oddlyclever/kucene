package com.oddlyclever.kucene.analysis.icu.collationdata

import com.ibm.icu.impl.ICUResourceBundle
import com.ibm.icu.text.RuleBasedCollator as IcuRuleBasedCollator
import com.ibm.icu.util.ULocale
import com.ibm.icu.util.UResourceBundle
import com.oddlyclever.kucene.analysis.icu.collation.CollationRuleParseException
import com.oddlyclever.kucene.analysis.icu.collation.Collator
import com.oddlyclever.kucene.analysis.icu.collation.RuleBasedCollator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Differential parity tests for Kucene's `RuleBasedCollator(rules)` compiler against ICU4J 77.1's
 * `RuleBasedCollator(rules)` across all ICU locale rule strings (`Sequence`), rule syntax features,
 * and parse-error cases.
 */
class RuleBasedCollatorParityTest {
    private fun hex(b: ByteArray, n: Int): String =
        (0 until n).joinToString("") { (b[it].toInt() and 0xff).toString(16).padStart(2, '0') }

    private val samplePool: List<String> by lazy {
        val chars = ArrayList<String>()
        val ranges = listOf(
            0x20..0x24F, 0x370..0x3FF, 0x400..0x52F, 0x590..0x5FF, 0x600..0x6FF,
            0x900..0xDFF, 0xE00..0xEFF, 0x1000..0x109F, 0x1100..0x11FF,
            0x1E00..0x1EFF, 0x3040..0x30FF, 0x4E00..0x4E50, 0xAC00..0xAC30,
        )
        for (r in ranges) {
            for (cp in r) {
                if (Character.isDefined(cp)) chars += String(Character.toChars(cp))
            }
        }
        chars += listOf(
            "a", "A", "b", "B", "c", "ch", "Ch", "CH", "dz", "dzs", "ll", "rr",
            "ae", "AE", "oe", "OE", "ue", "UE", "ss", "ß", "ä", "Ä", "ö", "Ö", "ü", "Ü",
            "é", "é", "Å", "Å", "1", "2", "10", "007", " ", "-", "'", "\u0301", "\u0308",
        )
        chars
    }

    private fun assertRuleParity(label: String, rules: String, texts: List<String>) {
        val icu = IcuRuleBasedCollator(rules)
        val kucene = RuleBasedCollator(rules)
        for (strength in intArrayOf(Collator.PRIMARY, Collator.SECONDARY, Collator.TERTIARY, Collator.IDENTICAL)) {
            icu.strength = strength
            kucene.setStrength(strength)
            for (text in texts) {
                val e = icu.getRawCollationKey(text, null)
                val a = kucene.getRawCollationKey(text)
                assertEquals(
                    hex(e.bytes, e.size),
                    hex(a.bytes, a.size),
                    "$label/strength=$strength key of '$text'",
                )
            }
        }
    }

    @Test
    fun allUniqueLocaleRulesMatchIcu4jByteForByte() {
        ICUCollationRootData.install()
        val base = "com/ibm/icu/impl/data/icudata/coll"
        val index = UResourceBundle.getBundleInstance(base, "res_index", ICUResourceBundle::class.java.classLoader)
        val installed = index.get("InstalledLocales")
        val bundleNames = ((0 until installed.size).map { installed.get(it).key } + "root").sorted()

        val uniqueRules = LinkedHashMap<String, String>() // rules -> first bundle/type
        for (bn in bundleNames) {
            val bundle = ICUResourceBundle.getBundleInstance(
                base,
                ULocale(bn),
                ICUResourceBundle.OpenType.LOCALE_ROOT,
            ) as ICUResourceBundle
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
                val seq = bundle.getWithFallback("collations/${type.lowercase()}").getString("Sequence")
                if (seq.isEmpty()) continue
                // Skip internal private-* fragments that only compile inside their parent rule import unless standalone valid
                if (type.startsWith("private-")) continue
                uniqueRules.putIfAbsent(seq, "$bn/$type")
            }
        }

        val rng = Random(42)
        val texts = ArrayList<String>(400)
        texts += listOf(
            "", "a", "A", "b", "c", "ch", "d", "ä", "Ä", "ö", "ü", "ß", "Å", "ø", "æ",
            "0", "1", "9", "10", "α", "Α", "а", "А", "ב", "ا", "अ", "ก", "あ", "ア", "中", "가",
            "a b", "a-b", "café", "cafe\u0301", "Mueller", "Müller",
        )
        repeat(300) {
            texts += (1..(1 + rng.nextInt(4))).joinToString("") { samplePool[rng.nextInt(samplePool.size)] }
        }

        val failures = ArrayList<String>()
        for ((rules, label) in uniqueRules) {
            val icu = IcuRuleBasedCollator(rules)
            val kucene = try {
                RuleBasedCollator(rules)
            } catch (t: Throwable) {
                failures += "$label compile threw ${t::class.simpleName}: ${t.message}"
                continue
            }
            assertEquals(icu.getRules(), kucene.getRules(), "getRules mismatch for $label")
            for (strength in intArrayOf(Collator.TERTIARY, Collator.IDENTICAL)) {
                icu.strength = strength
                kucene.setStrength(strength)
                for (text in texts) {
                    val e = icu.getRawCollationKey(text, null)
                    val a = kucene.getRawCollationKey(text)
                    val eh = hex(e.bytes, e.size)
                    val ah = hex(a.bytes, a.size)
                    if (eh != ah) {
                        failures += "$label/strength=$strength text='$text': $eh != $ah"
                        break
                    }
                }
            }
        }
        assertEquals(0, failures.size, "${uniqueRules.size} unique locale rule sets; failures:\n" + failures.take(15).joinToString("\n"))
    }

    @Test
    fun syntaxEdgeCasesMatchIcu4jAndInvalidRulesFail() {
        ICUCollationRootData.install()
        val texts = listOf(
            "", "a", "A", "ab", "ac", "b", "c", "x", "xa", "xb", "y", "z", "0", "1", "9", "10", "12",
            "ae", "ä", "Ä", "oe", "ö", "Ö", "ue", "ü", "Ü", "pe", "pf", "α", "β", "ア", "一",
            " ", "-", "!", "Cafe", "Café", "cote", "côte",
        )

        val validRules = listOf(
            "before1" to "&[before 1] b < x < y",
            "before2" to "&[before 2] a << x << y",
            "before3" to "&[before 3] a <<< x <<< y",
            "positions" to "&[last secondary ignorable] <<< y &[first tertiary ignorable] = q &[first trailing] < z",
            "regular-var" to "&[last variable] < v &[first regular] < r &[last regular] < m &[first implicit] < w",
            "prefix-and-ext" to "&a < b|c/d << e|f/g <<< h",
            "starred" to "&a <* bcd <<* efg <<<* hij =* klm",
            "import-phonebook" to "[import de-u-co-phonebk] &z < aa",
            "reorder-and-settings" to "[reorder Grek Latn digit][strength 2][caseFirst upper][caseLevel on][alternate shifted][backwards 2][numericOrdering on]&a < b",
            "suppress-optimize" to "[suppressContractions [ae]][optimize [a-zA-Z]]&a < b << c <<< d",
            "quotes-and-escapes" to "&'a b' < \\u0078 << \\U00000079 <<< '#' = '*'",
        )

        for ((name, rules) in validRules) {
            assertRuleParity(name, rules, texts)
        }

        val invalidRules = listOf(
            "primary-after-ignorable" to "&[first primary ignorable] < x",
            "unclosed-bracket" to "[strength 2",
            "bad-before" to "&[before 4] a < b",
            "missing-reset" to "< a < b",
            "empty-reset" to "& < a",
            "unknown-setting" to "[nonexistentSetting foo]&a < b",
            "unclosed-quote" to "&'abc < d",
        )
        for ((name, badRules) in invalidRules) {
            assertFailsWith<CollationRuleParseException>("Expected CollationRuleParseException for $name: $badRules") {
                RuleBasedCollator(badRules)
            }
        }
    }
}
