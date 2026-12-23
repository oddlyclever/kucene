package com.oddlyclever.kucene.analysis.icu.collationdata

import com.oddlyclever.kucene.analysis.icu.collation.Collator
import com.oddlyclever.kucene.analysis.icu.collation.RuleBasedCollator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Collation orders that hold on every target once the data is installed. */
class ICUCollationDataCommonTest {
    private fun RuleBasedCollator.compare(a: String, b: String): Int {
        val x = getRawCollationKey(a)
        val y = getRawCollationKey(b)
        for (i in 0 until minOf(x.size, y.size)) {
            val d = (x.bytes[i].toInt() and 0xff) - (y.bytes[i].toInt() and 0xff)
            if (d != 0) return d
        }
        return x.size - y.size
    }

    @Test
    fun rootAndTailoredOrders() {
        ICUCollationRootData.install()
        val root = Collator.getRootInstance()
        assertTrue(root.compare("a", "B") < 0)
        assertTrue(root.compare("b", "B") < 0)
        assertTrue(root.compare("cote", "côte") < 0)
        assertTrue(root.compare("ä", "z") < 0)
        assertTrue(Collator.getInstance("sv").compare("z", "ä") < 0)
        val phonebook = Collator.getInstance("de@collation=phonebook").also { it.setStrength(Collator.PRIMARY) }
        assertEquals(0, phonebook.compare("Mueller", "Müller"))
        val numeric = Collator.getRootInstance().also { it.setNumericCollation(true) }
        assertTrue(numeric.compare("9", "10") < 0)
        val primary = Collator.getRootInstance().also { it.setStrength(Collator.PRIMARY) }
        assertEquals(0, primary.compare("resume", "Résumé"))
        assertEquals(0, root.getRawCollationKey("").bytes.let { it[it.size - 1].toInt() })

        val phonebookRules = ICUCollationRootData.collationRules("de", "phonebook")
        assertTrue(phonebookRules != null && phonebookRules.contains("&AE"))
        assertTrue(ICUCollationRootData.collationRules("zh", "private-pinyin") != null)
    }

    @Test
    fun customRules() {
        ICUCollationRootData.install()
        val custom = RuleBasedCollator("&a < z [caseFirst upper]")
        assertTrue(custom.compare("z", "b") < 0)
        assertTrue(custom.compare("A", "a") < 0)
        val imported = RuleBasedCollator("[import de-u-co-phonebk]").also { it.setStrength(Collator.PRIMARY) }
        assertEquals(0, imported.compare("Mueller", "Müller"))
        assertEquals("&a < z [caseFirst upper]", custom.getRules())
    }
}
