package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.analysis.compound.hyphenation.ByteVector
import com.oddlyclever.kucene.analysis.compound.hyphenation.CharVector
import com.oddlyclever.kucene.analysis.compound.hyphenation.PatternParser
import com.oddlyclever.kucene.analysis.hunspell.HunspellStemFilterFactory
import com.oddlyclever.kucene.analysis.hunspell.NGramFragmentChecker
import com.oddlyclever.kucene.analysis.morph.BinaryDictionary
import com.oddlyclever.kucene.analysis.snowball.SnowballPorterFilterFactory
import com.oddlyclever.kucene.analysis.snowball.SnowballStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.ArabicStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.EnglishStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.FrenchStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.GermanStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.RussianStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.SpanishStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.SwedishStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.TurkishStemmer
import org.apache.lucene.analysis.compound.hyphenation.ByteVector as LuceneByteVector
import org.apache.lucene.analysis.compound.hyphenation.CharVector as LuceneCharVector
import org.apache.lucene.analysis.compound.hyphenation.PatternParser as LucenePatternParser
import org.apache.lucene.analysis.hunspell.HunspellStemFilterFactory as LuceneHunspellStemFilterFactory
import org.apache.lucene.analysis.hunspell.NGramFragmentChecker as LuceneNGramFragmentChecker
import org.apache.lucene.analysis.morph.BinaryDictionary as LuceneBinaryDictionary
import org.apache.lucene.analysis.snowball.SnowballPorterFilterFactory as LuceneSnowballPorterFilterFactory
import org.tartarus.snowball.SnowballStemmer as LuceneSnowballStemmer
import org.tartarus.snowball.ext.ArabicStemmer as LuceneArabicStemmer
import org.tartarus.snowball.ext.EnglishStemmer as LuceneEnglishStemmer
import org.tartarus.snowball.ext.FrenchStemmer as LuceneFrenchStemmer
import org.tartarus.snowball.ext.GermanStemmer as LuceneGermanStemmer
import org.tartarus.snowball.ext.RussianStemmer as LuceneRussianStemmer
import org.tartarus.snowball.ext.SpanishStemmer as LuceneSpanishStemmer
import org.tartarus.snowball.ext.SwedishStemmer as LuceneSwedishStemmer
import org.tartarus.snowball.ext.TurkishStemmer as LuceneTurkishStemmer
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneCommonAnalysisApisParityTest {

    @Test
    fun snowballHunspellMorphAndHyphenationMatchLucene106() {
        val pairs: List<Triple<SnowballStemmer, LuceneSnowballStemmer, List<String>>> = listOf(
            Triple(EnglishStemmer(), LuceneEnglishStemmer(), listOf("running", "connections", "fairly")),
            Triple(FrenchStemmer(), LuceneFrenchStemmer(), listOf("continuellement", "chevaux", "parleront")),
            Triple(GermanStemmer(), LuceneGermanStemmer(), listOf("häusern", "laufenden", "schönheit")),
            Triple(SpanishStemmer(), LuceneSpanishStemmer(), listOf("corriendo", "felicidad", "libros")),
            Triple(RussianStemmer(), LuceneRussianStemmer(), listOf("бежать", "домами", "красный")),
            Triple(ArabicStemmer(), LuceneArabicStemmer(), listOf("المكتبات", "يدرسون", "كتابها")),
            Triple(TurkishStemmer(), LuceneTurkishStemmer(), listOf("kitaplar", "evlerimizden", "geliyor")),
            Triple(SwedishStemmer(), LuceneSwedishStemmer(), listOf("hästarna", "springande", "böckerna")),
        )
        for ((kStemmer, lStemmer, words) in pairs) {
            for (word in words) {
                kStemmer.setCurrent(word)
                kStemmer.stem()
                lStemmer.setCurrent(word)
                lStemmer.stem()
                assertEquals(lStemmer.current, kStemmer.getCurrent(), "Mismatch for word '$word' on ${kStemmer::class.simpleName}")
            }
        }

        assertEquals(LuceneSnowballPorterFilterFactory.NAME, SnowballPorterFilterFactory.NAME)
        assertEquals(LuceneHunspellStemFilterFactory.NAME, HunspellStemFilterFactory.NAME)
        assertEquals(LuceneBinaryDictionary.DICT_FILENAME_SUFFIX, BinaryDictionary.DICT_FILENAME_SUFFIX)
        assertEquals(LuceneBinaryDictionary.TARGETMAP_FILENAME_SUFFIX, BinaryDictionary.TARGETMAP_FILENAME_SUFFIX)
        assertEquals(LuceneBinaryDictionary.POSDICT_FILENAME_SUFFIX, BinaryDictionary.POSDICT_FILENAME_SUFFIX)

        val lChecker = LuceneNGramFragmentChecker.fromWords(3, listOf("hello", "world", "search"))
        val kChecker = NGramFragmentChecker.fromWords(3, listOf("hello", "world", "search"))
        for (probe in listOf("hello", "world", "search", "xzq", "helo")) {
            assertEquals(
                lChecker.hasImpossibleFragmentAround(probe, 0, probe.length),
                kChecker.hasImpossibleFragmentAround(probe, 0, probe.length),
                "NGramFragmentChecker mismatch on '$probe'",
            )
        }

        val lBv = LuceneByteVector(4)
        val kBv = ByteVector(4)
        val lPos = lBv.alloc(2)
        val kPos = kBv.alloc(2)
        lBv.put(lPos, 11)
        kBv.put(kPos, 11)
        assertEquals(lBv.length(), kBv.length())
        assertEquals(lBv.get(lPos), kBv.get(kPos))

        val lCv = LuceneCharVector(4)
        val kCv = CharVector(4)
        val lcPos = lCv.alloc(2)
        val kcPos = kCv.alloc(2)
        lCv.put(lcPos, 'z')
        kCv.put(kcPos, 'z')
        assertEquals(lCv.length(), kCv.length())
        assertEquals(lCv.get(lcPos), kCv.get(kcPos))

        val parserProbe = object : LucenePatternParser() {
            fun rawPattern(w: String): String = getPattern(w)
        }
        assertEquals(parserProbe.rawPattern(".ab3c2"), PatternParser.getPattern(".ab3c2"))
    }
}
