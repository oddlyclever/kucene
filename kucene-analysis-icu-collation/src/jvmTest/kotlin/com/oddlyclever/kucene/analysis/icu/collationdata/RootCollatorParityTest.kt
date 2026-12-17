package com.oddlyclever.kucene.analysis.icu.collationdata

import com.ibm.icu.text.RuleBasedCollator as IcuRuleBasedCollator
import com.ibm.icu.util.ULocale
import com.oddlyclever.kucene.analysis.icu.collation.Collator
import com.oddlyclever.kucene.analysis.icu.collation.ReorderCodes
import com.oddlyclever.kucene.analysis.icu.collation.RuleBasedCollator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Kucene's root collator against ICU4J 77.1's (Lucene 10.6's ICU): sort keys byte for byte for every code point and
 * for random text, under every strength and the attributes Lucene users set.
 */
class RootCollatorParityTest {
    private data class Config(val name: String, val apply: (IcuRuleBasedCollator, RuleBasedCollator) -> Unit)

    private val configs = listOf(
        Config("default") { _, _ -> },
        Config("primary") { i, k -> i.strength = com.ibm.icu.text.Collator.PRIMARY; k.setStrength(Collator.PRIMARY) },
        Config("secondary") { i, k -> i.strength = com.ibm.icu.text.Collator.SECONDARY; k.setStrength(Collator.SECONDARY) },
        Config("quaternary shifted") { i, k ->
            i.strength = com.ibm.icu.text.Collator.QUATERNARY; i.isAlternateHandlingShifted = true
            k.setStrength(Collator.QUATERNARY); k.setAlternateHandlingShifted(true)
        },
        Config("identical") { i, k -> i.strength = com.ibm.icu.text.Collator.IDENTICAL; k.setStrength(Collator.IDENTICAL) },
        Config("upper first") { i, k -> i.isUpperCaseFirst = true; k.setUpperCaseFirst(true) },
        Config("lower first case level") { i, k -> i.isLowerCaseFirst = true; i.isCaseLevel = true; k.setLowerCaseFirst(true); k.setCaseLevel(true) },
        Config("french numeric") { i, k -> i.isFrenchCollation = true; i.numericCollation = true; k.setFrenchCollation(true); k.setNumericCollation(true) },
        Config("no decomposition") { i, k -> i.decomposition = com.ibm.icu.text.Collator.NO_DECOMPOSITION; k.setDecomposition(Collator.NO_DECOMPOSITION) },
        Config("shifted symbols max variable") { i, k ->
            i.isAlternateHandlingShifted = true; i.maxVariable = com.ibm.icu.text.Collator.ReorderCodes.SYMBOL
            k.setAlternateHandlingShifted(true); k.setMaxVariable(ReorderCodes.SYMBOL)
        },
        Config("reorder greek digit latin") { i, k ->
            i.setReorderCodes(com.ibm.icu.lang.UScript.GREEK, com.ibm.icu.text.Collator.ReorderCodes.DIGIT, com.ibm.icu.lang.UScript.LATIN)
            k.setReorderCodes(14, ReorderCodes.DIGIT, 25)
        },
    )

    private fun hex(b: ByteArray, n: Int) = (0 until n).joinToString("") { (b[it].toInt() and 0xff).toString(16).padStart(2, '0') }

    @Test
    fun rootSortKeysMatchIcu() {
        ICUCollationRootData.install()
        val random = Random(31)
        val pool = listOf("a", "A", "é", "é", "ß", "Æ", " ", "-", "'", "1", "12", "007", "½", "ﬁ", "가", "각", "ア", "ｱ", "中", "𝐀", "ཱི", "̈́",
            "ậ", "\uD800", "￾", "￿", "ǅ", "Ω", "א", "ا", "x̀́", "Å", "Å", "ẞ", "Ö", "ö", "ŉ")
        for (config in configs) {
            val icu = com.ibm.icu.text.Collator.getInstance(ULocale.ROOT) as IcuRuleBasedCollator
            val kucene = Collator.getRootInstance()
            config.apply(icu, kucene)
            val texts = ArrayList<String>()
            for (cp in 0..0x10FFFF step (if (config.name == "default") 1 else 7)) texts += String(Character.toChars(cp))
            repeat(20_000) { texts += (1..1 + random.nextInt(6)).joinToString("") { pool[random.nextInt(pool.size)] } }
            for (text in texts) {
                val expected = icu.getRawCollationKey(text, null)
                val actual = kucene.getRawCollationKey(text)
                assertEquals(hex(expected.bytes, expected.size), hex(actual.bytes, actual.size), "${config.name} key of ${text.codePoints().toArray().joinToString(" ") { it.toString(16) }}")
            }
        }
    }
}
