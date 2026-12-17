package com.oddlyclever.kucene.analysis.icu.dictionaries

import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionaries
import com.oddlyclever.kucene.analysis.icu.dictionary.StringCharacterIterator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Kucene's dictionary matchers over the bundled dictionaries against ICU4J 77.1's own `DictionaryMatcher`s (loaded
 * through `DictionaryData.loadDictionaryFor`): returned length, word count, word lengths, values and the iterator's
 * final position, from every start offset of random text in each dictionary's script and of real dictionary words.
 */
class DictionaryMatcherParityTest {
    private val loadIcu = Class.forName("com.ibm.icu.impl.breakiter.DictionaryData")
        .getDeclaredMethod("loadDictionaryFor", String::class.java).apply { isAccessible = true }
    private val icuMatches = Class.forName("com.ibm.icu.impl.breakiter.DictionaryMatcher").getDeclaredMethod(
        "matches",
        java.text.CharacterIterator::class.java, Int::class.javaPrimitiveType, IntArray::class.java, IntArray::class.java,
        Int::class.javaPrimitiveType, IntArray::class.java,
    ).apply { isAccessible = true }

    private val ranges = mapOf(
        "Thai" to (0x0E01..0x0E5B), "Laoo" to (0x0E81..0x0EDF), "Khmr" to (0x1780..0x17F9), "Mymr" to (0x1000..0x109F),
        "Hani" to (0x4E00..0x4FFF), "Hira" to (0x3041..0x309F), "Kana" to (0x30A1..0x30FF),
    )

    private val samples = mapOf(
        "Thai" to "การทดสอบภาษาไทยเป็นสิ่งสำคัญมากสำหรับการค้นหา",
        "Laoo" to "ພາສາລາວແມ່ນພາສາທີ່ໃຊ້ໃນປະເທດລາວ",
        "Khmr" to "ភាសាខ្មែរគឺជាភាសាផ្លូវការរបស់ប្រទេសកម្ពុជា",
        "Mymr" to "မြန်မာဘာသာစကားသည်မြန်မာနိုင်ငံ၏ရုံးသုံးဘာသာစကားဖြစ်သည်",
        "Hani" to "我们在中华人民共和国的北京市学习自然语言处理技术",
        "Hira" to "わたしはにほんごをべんきょうしています",
        "Kana" to "コンピューターサイエンスとソフトウェアエンジニアリング",
    )

    @Test
    fun matchersAgreeWithIcu() {
        ICUWordDictionaries.install()
        val random = Random(77)
        for ((key, range) in ranges) {
            val icu = loadIcu.invoke(null, key)
            val kucene = ICUDictionaries.loadDictionaryFor(key)!!
            val texts = ArrayList<String>()
            texts += samples.getValue(key)
            repeat(300) { texts += String(CharArray(1 + random.nextInt(20)) { range.random(random).toChar() }) }
            texts += samples.getValue(key) + "𠀀x‍‌"
            for (text in texts) {
                for (start in text.indices) {
                    for (limit in listOf(1, 8, 20)) {
                        val maxLength = text.length - start
                        val iLengths = IntArray(20)
                        val iCount = IntArray(1)
                        val iValues = IntArray(20)
                        val iIt = java.text.StringCharacterIterator(text, start, text.length, start)
                        val iRet = icuMatches.invoke(icu, iIt, maxLength, iLengths, iCount, limit, iValues) as Int
                        val kLengths = IntArray(20)
                        val kCount = IntArray(1)
                        val kValues = IntArray(20)
                        val kIt = StringCharacterIterator(text, start, text.length, start)
                        val kRet = kucene.matches(kIt, maxLength, kLengths, kCount, limit, kValues)
                        val where = "$key at $start of \"$text\" limit $limit"
                        assertEquals(iRet, kRet, "$where returned")
                        assertEquals(iCount[0], kCount[0], "$where count")
                        assertEquals(iLengths.take(iCount[0]), kLengths.take(kCount[0]), "$where lengths")
                        assertEquals(iValues.take(iCount[0]), kValues.take(kCount[0]), "$where values")
                        assertEquals(iIt.index, kIt.getIndex(), "$where iterator position")
                    }
                }
            }
        }
    }
}
