package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.collation.CollationAttributeFactory
import com.oddlyclever.kucene.analysis.collation.CollationDocValuesField
import com.oddlyclever.kucene.analysis.collation.CollationKeyAnalyzer
import com.oddlyclever.kucene.analysis.collation.CollationKeyGenerator
import com.oddlyclever.kucene.analysis.collation.tokenattributes.CollatedTermAttributeImpl
import com.oddlyclever.kucene.analysis.compound.hyphenation.ByteVector
import com.oddlyclever.kucene.analysis.compound.hyphenation.CharVector
import com.oddlyclever.kucene.analysis.compound.hyphenation.Hyphen
import com.oddlyclever.kucene.analysis.compound.hyphenation.PatternConsumer
import com.oddlyclever.kucene.analysis.compound.hyphenation.PatternParser
import com.oddlyclever.kucene.analysis.compound.hyphenation.TernaryTree
import com.oddlyclever.kucene.analysis.hunspell.DictEntries
import com.oddlyclever.kucene.analysis.hunspell.Dictionary
import com.oddlyclever.kucene.analysis.hunspell.DictionarySuggester
import com.oddlyclever.kucene.analysis.hunspell.FlyweightEntry
import com.oddlyclever.kucene.analysis.hunspell.FragmentChecker
import com.oddlyclever.kucene.analysis.hunspell.HunspellStemFilterFactory
import com.oddlyclever.kucene.analysis.hunspell.NGramFragmentChecker
import com.oddlyclever.kucene.analysis.hunspell.SortingStrategy
import com.oddlyclever.kucene.analysis.hunspell.SuggestibleEntryCache
import com.oddlyclever.kucene.analysis.morph.BinaryDictionary
import com.oddlyclever.kucene.analysis.morph.BinaryDictionaryWriter
import com.oddlyclever.kucene.analysis.morph.CharacterDefinitionWriter
import com.oddlyclever.kucene.analysis.morph.ConnectionCostsWriter
import com.oddlyclever.kucene.analysis.morph.Dictionary as MorphDictAlias
import com.oddlyclever.kucene.analysis.morph.DictionaryEntryWriter
import com.oddlyclever.kucene.analysis.morph.MorphData
import com.oddlyclever.kucene.analysis.morph.TokenType
import com.oddlyclever.kucene.analysis.snowball.SnowballPorterFilterFactory
import com.oddlyclever.kucene.analysis.snowball.SnowballStemmer
import com.oddlyclever.kucene.analysis.snowball.ext.*
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CommonAnalysisApisTest {

    @Test
    fun snowballExtStemmersAndFactoryWork() {
        val stemmers: List<SnowballStemmer> = listOf(
            ArabicStemmer(),
            ArmenianStemmer(),
            BasqueStemmer(),
            CatalanStemmer(),
            DanishStemmer(),
            DutchStemmer(),
            EnglishStemmer(),
            EstonianStemmer(),
            FinnishStemmer(),
            FrenchStemmer(),
            GermanStemmer(),
            GreekStemmer(),
            HindiStemmer(),
            HungarianStemmer(),
            IndonesianStemmer(),
            IrishStemmer(),
            ItalianStemmer(),
            LithuanianStemmer(),
            NepaliStemmer(),
            NorwegianStemmer(),
            PortugueseStemmer(),
            RomanianStemmer(),
            RussianStemmer(),
            SerbianStemmer(),
            SpanishStemmer(),
            SwedishStemmer(),
            TamilStemmer(),
            TurkishStemmer(),
            YiddishStemmer(),
        )
        assertEquals(29, stemmers.size)

        val en = EnglishStemmer()
        assertEquals("run", en.stemWord("running"))
        assertEquals(en, EnglishStemmer())
        en.setCurrent("connections")
        assertTrue(en.stem())
        assertEquals("connect", en.getCurrent())
        assertTrue(en.getCurrentBufferLength() == 7)

        val factory = SnowballPorterFilterFactory(mapOf("language" to "English", "protected" to "running"))
        val out = factory.create().filter(listOf(Token("running", 0, 0, 7), Token("jumps", 1, 8, 13))).map { it.term }
        assertEquals(listOf("running", "jump"), out)
        assertFailsWith<IllegalArgumentException> { SnowballPorterFilterFactory(mapOf("bad" to "1")) }
    }

    @Test
    fun hunspellSupplementaryApisWork() {
        val dict: Dictionary = HunspellDictionary.fromStrings(
            affix = "SET UTF-8\nSFX A Y 1\nSFX A 0 s .\n",
            dictionary = "2\napple/A po:noun\norange po:noun\n",
        )
        val entries: DictEntries = DictEntries.of(
            listOf(HunspellDictEntry("apple", "po:noun st:apple", "A")),
        )
        assertEquals("po:noun st:apple", entries.getMorphologicalData(0))
        assertEquals(listOf("noun"), entries.getMorphologicalValues(0, "po:"))

        val cache = SuggestibleEntryCache.buildCache(dict)
        val collected = ArrayList<String>()
        cache.processSuggestibleWords(5, 6) { entry: FlyweightEntry ->
            collected.add(entry.lowerCaseRoot().toString())
        }
        assertEquals(listOf("apple", "orange"), collected.sorted())

        val checker: FragmentChecker = NGramFragmentChecker.fromAllSimpleWords(3, dict)
        assertFalse(checker.hasImpossibleFragmentAround("apple", 0, 5))
        assertTrue(checker.hasImpossibleFragmentAround("xzqpl", 0, 5))

        val customSuggester = DictionarySuggester { _, _, word, _ -> listOf("${word}_sug") }
        assertEquals(
            listOf("aple_sug"),
            customSuggester.suggest(Hunspell(dict), cache, "aple", HunspellWordCase.LOWER),
        )

        val sorter = SortingStrategy.inMemory()
        assertEquals(listOf("apple", "orange"), sorter.sort(listOf("orange", "apple")))
        assertEquals(listOf("a", "b"), SortingStrategy.offline("test").sort(listOf("b", "a")))

        val stemFilter = HunspellStemFilterFactory(mapOf("dedup" to "true", "longestOnly" to "false")).create(dict)
        assertEquals(listOf("apple"), stemFilter.filter(listOf(Token("apples", 0, 0, 6))).map { it.term })
        assertFailsWith<IllegalArgumentException> { HunspellStemFilterFactory(mapOf("unknown" to "x")) }
    }

    @Test
    fun morphWritersAndBinaryDictionaryWork() {
        val entryWriter = object : DictionaryEntryWriter(32) {
            override fun putEntry(entry: Array<String>): Int {
                val start = currentPosition()
                writeShort(entry[1].toShort())
                writeShort(entry[2].toShort())
                writeInt(entry[3].toInt())
                posDict.add(entry[4])
                return currentPosition() - start
            }
        }

        class SimpleBinaryDict(
            bytes: ByteArray,
            offsets: IntArray,
            targetMap: IntArray,
        ) : BinaryDictionary<MorphData>(bytes, offsets, targetMap), MorphDictAlias<MorphData> {
            private val attrs = object : MorphData {
                override fun getLeftId(morphId: Int): Int = morphId + 1
                override fun getRightId(morphId: Int): Int = morphId + 2
                override fun getWordCost(morphId: Int): Int = morphId * 10
            }

            override fun getMorphAttributes(): MorphData = attrs
        }

        val writer = object : BinaryDictionaryWriter<SimpleBinaryDict>("test_dict", entryWriter) {
            fun register(sourceId: Int, wordId: Int, row: Array<String>) {
                put(row)
                addMapping(sourceId, wordId)
            }
        }
        writer.register(0, 7, arrayOf("surf", "1", "2", "100", "NOUN"))
        writer.register(0, 8, arrayOf("surf2", "3", "4", "200", "VERB"))
        val (offsets, map) = writer.buildTargetMap()
        val binDict = SimpleBinaryDict(writer.toDictionaryBytes(), offsets, map)
        assertEquals("test_dict", writer.getBaseFileName())
        assertEquals(listOf(7, 8), binDict.lookupWordIds(0).toList())
        assertEquals(TokenType.KNOWN, TokenType.valueOf("KNOWN"))

        val charWriter = CharacterDefinitionWriter(0, 2) { if (it == "ALPHA") 1.toByte() else 0.toByte() }
        charWriter.putInvokeDefinition("ALPHA", 1, 1, 0)
        charWriter.putCharacterCategory('A'.code, "ALPHA")
        val charDef = charWriter.build()
        assertEquals(1.toByte(), charDef.getCharacterClass('A'))
        assertTrue(charDef.isInvoke('A'))
        assertTrue(charDef.isGroup('A'))

        val costsWriter = ConnectionCostsWriter(3, 3)
        costsWriter.add(1, 2, 42)
        assertEquals(42, costsWriter.build().get(1, 2))
    }

    @Test
    fun hyphenationStructuresAndCollationApisWork() {
        val bv = ByteVector(4)
        val bOff = bv.alloc(3)
        bv.put(bOff, 7)
        assertEquals(7.toByte(), bv.get(bOff))
        assertEquals(3, bv.length())
        bv.trimToSize()
        assertEquals(3, bv.capacity())

        val cv = CharVector(4)
        val cOff = cv.alloc(2)
        cv.put(cOff, 'k')
        assertEquals('k', cv.get(cOff))
        assertEquals('k', cv.clone().get(cOff))
        cv.clear()
        assertEquals(0, cv.length())

        assertEquals("-", Hyphen("-").toString())
        assertEquals("{a}{c}{b}", Hyphen("a", "b", "c").toString())

        val classes = ArrayList<String>()
        val exceptions = HashMap<String, List<Any>>()
        val patterns = HashMap<String, String>()
        val parser = PatternParser(
            object : PatternConsumer {
                override fun addClass(chargroup: String) {
                    classes.add(chargroup)
                }

                override fun addException(word: String, hyphenword: List<Any>) {
                    exceptions[word] = hyphenword
                }

                override fun addPattern(pattern: String, values: String) {
                    patterns[pattern] = values
                }
            },
        )
        parser.parse(
            """
            <hyphenation-info>
              <classes>aA eE</classes>
              <exceptions>as-so-ciate</exceptions>
              <patterns>.ab3c 1st</patterns>
            </hyphenation-info>
            """.trimIndent(),
        )
        assertEquals(listOf("aA", "eE"), classes)
        assertTrue("associate" in exceptions)
        assertEquals("00030", patterns[".abc"])

        val tree = TernaryTree()
        tree.insert("alpha", 1.toChar())
        tree.insert("alpine", 2.toChar())
        tree.insert("beta", 3.toChar())
        tree.balance()
        assertEquals(3, tree.size())
        assertTrue(tree.knows("alpine"))
        assertEquals(2, tree.find("alpine"))
        assertEquals(-1, tree.find("gamma"))
        assertEquals(listOf("alpha", "alpine", "beta"), tree.clone().keys())

        val gen = CollationKeyGenerator.ASCII_FOLDED_CASE_INSENSITIVE
        val attrFactory = CollationAttributeFactory(gen)
        val attr: CollatedTermAttributeImpl = attrFactory.createInstance()
        attr.setTerm("Café")
        assertContentEquals("cafe".encodeToByteArray(), attr.getBytesRef())
        assertEquals(attr, attr.clone())
        attr.clear()
        assertEquals("", attr.getTerm())

        val dv = CollationDocValuesField("sort", CollationKeyGenerator.CASE_INSENSITIVE)
        dv.setStringValue("Hello")
        assertContentEquals("hello".encodeToByteArray(), dv.toField().binaryValue)

        val analyzer = CollationKeyAnalyzer(CollationKeyGenerator.CASE_INSENSITIVE)
        val aKey = analyzer.tokenize("f", "Alpha").single().term
        val bKey = analyzer.tokenize("f", "beta").single().term
        assertTrue(aKey < bKey)
    }
}
