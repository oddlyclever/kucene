package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.compound.hyphenation.TernaryTree
import com.oddlyclever.kucene.analysis.hunspell.DictionarySuggester
import com.oddlyclever.kucene.analysis.hunspell.HunspellStemFilterFactory
import com.oddlyclever.kucene.analysis.hunspell.NGramFragmentChecker
import com.oddlyclever.kucene.analysis.hunspell.SuggestibleEntryCache
import com.oddlyclever.kucene.analysis.morph.CharacterDefinition
import com.oddlyclever.kucene.analysis.morph.CharacterDefinitionWriter
import com.oddlyclever.kucene.analysis.morph.ConnectionCosts
import com.oddlyclever.kucene.analysis.morph.ConnectionCostsWriter
import com.oddlyclever.kucene.analysis.morph.InMemoryMorphDictionary
import com.oddlyclever.kucene.analysis.morph.MorphData
import com.oddlyclever.kucene.analysis.morph.MorphDictionary
import com.oddlyclever.kucene.analysis.morph.MorphToken
import com.oddlyclever.kucene.analysis.morph.MorphTokenType
import com.oddlyclever.kucene.analysis.morph.TokenInfoFST
import com.oddlyclever.kucene.analysis.morph.Viterbi
import com.oddlyclever.kucene.analysis.morph.ViterbiNBest
import com.oddlyclever.kucene.analysis.morph.ViterbiPosition
import com.oddlyclever.kucene.analysis.snowball.SnowballPorterFilterFactory
import com.oddlyclever.kucene.store.ClasspathResourceLoader
import com.oddlyclever.kucene.store.Version
import com.oddlyclever.kucene.store.automaton.Operations
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnalysisParityGapClosureTest {

    @Test
    fun all39LanguageAnalyzersExposeDefaultStopSets() {
        val stopSets = listOf(
            ArabicAnalyzer.getDefaultStopSet(),
            ArmenianAnalyzer.getDefaultStopSet(),
            BasqueAnalyzer.getDefaultStopSet(),
            BengaliAnalyzer.getDefaultStopSet(),
            BrazilianAnalyzer.getDefaultStopSet(),
            BulgarianAnalyzer.getDefaultStopSet(),
            CatalanAnalyzer.getDefaultStopSet(),
            CJKAnalyzer.getDefaultStopSet(),
            CzechAnalyzer.getDefaultStopSet(),
            DanishAnalyzer.getDefaultStopSet(),
            DutchAnalyzer.getDefaultStopSet(),
            EnglishAnalyzer.getDefaultStopSet(),
            EstonianAnalyzer.getDefaultStopSet(),
            FinnishAnalyzer.getDefaultStopSet(),
            FrenchAnalyzer.getDefaultStopSet(),
            GalicianAnalyzer.getDefaultStopSet(),
            GermanAnalyzer.getDefaultStopSet(),
            GreekAnalyzer.getDefaultStopSet(),
            HindiAnalyzer.getDefaultStopSet(),
            HungarianAnalyzer.getDefaultStopSet(),
            IndonesianAnalyzer.getDefaultStopSet(),
            IrishAnalyzer.getDefaultStopSet(),
            ItalianAnalyzer.getDefaultStopSet(),
            LatvianAnalyzer.getDefaultStopSet(),
            LithuanianAnalyzer.getDefaultStopSet(),
            NepaliAnalyzer.getDefaultStopSet(),
            NorwegianAnalyzer.getDefaultStopSet(),
            PersianAnalyzer.getDefaultStopSet(),
            PortugueseAnalyzer.getDefaultStopSet(),
            RomanianAnalyzer.getDefaultStopSet(),
            RussianAnalyzer.getDefaultStopSet(),
            SerbianAnalyzer.getDefaultStopSet(),
            SoraniAnalyzer.getDefaultStopSet(),
            SpanishAnalyzer.getDefaultStopSet(),
            SwedishAnalyzer.getDefaultStopSet(),
            TamilAnalyzer.getDefaultStopSet(),
            TeluguAnalyzer.getDefaultStopSet(),
            ThaiAnalyzer.getDefaultStopSet(),
            TurkishAnalyzer.getDefaultStopSet(),
        )
        assertEquals(39, stopSets.size)
        for (set in stopSets) {
            assertTrue(set.isNotEmpty())
        }
        assertEquals(EnglishStopWords, EnglishAnalyzer.getDefaultStopSet())
        assertEquals(FrenchStopWords, FrenchAnalyzer.getDefaultStopSet())
    }

    @Test
    fun factoryNormalizeHooksAndCustomAnalyzerNormalizationWork() {
        // CharFilterFactory.normalize
        assertEquals("oe", MappingCharFilterFactory(mapOf("mapping" to "ö=>oe")).normalize("ö"))
        assertEquals("カタ", CJKWidthCharFilterFactory().normalize("ｶﾀ"))
        assertEquals("a b", PersianCharFilterFactory().normalize("a\u200Cb"))
        assertEquals("earth", PatternReplaceCharFilterFactory(mapOf("pattern" to "world", "replacement" to "earth")).normalize("world"))
        assertEquals("\u0E41", ThaiCharFilterFactory().normalize("\u0E40\u0E40"))

        // TokenFilterFactory.normalize (25 normalizing factories, including ASCIIFolding preserveOriginal=true)
        assertEquals(
            listOf("cafe"),
            ASCIIFoldingFilterFactory(mapOf("preserveOriginal" to "true"))
                .normalize(listOf(Token("café", 0, 0, 4))).map { it.term },
        )
        assertEquals("abc", LowerCaseFilterFactory().normalize(listOf(Token("ABC", 0, 0, 3))).single().term)
        assertEquals("ABC", UpperCaseFilterFactory().normalize(listOf(Token("abc", 0, 0, 3))).single().term)
        assertEquals("straße", CaseFoldingFilterFactory().normalize(listOf(Token("Straße", 0, 0, 6))).single().term)
        assertEquals("123", DecimalDigitFilterFactory().normalize(listOf(Token("١٢٣", 0, 0, 3))).single().term)
        assertEquals("trim", TrimFilterFactory().normalize(listOf(Token("  trim  ", 0, 0, 8))).single().term)
        assertEquals("blabar", ScandinavianFoldingFilterFactory().normalize(listOf(Token("blåbær", 0, 0, 6))).single().term)
        assertEquals("åæø", ScandinavianNormalizationFilterFactory().normalize(listOf(Token("aaäö", 0, 0, 4))).single().term)
        assertEquals("اسلام", ArabicNormalizationFilterFactory().normalize(listOf(Token("إسلام", 0, 0, 5))).single().term)
        assertEquals("apple", BengaliNormalizationFilterFactory().normalize(listOf(Token("apple", 0, 0, 5))).single().term)
        assertEquals("カタ", CJKWidthFilterFactory().normalize(listOf(Token("ｶﾀ", 0, 0, 2))).single().term)
        assertEquals("apfel", GermanNormalizationFilterFactory().normalize(listOf(Token("äpfel", 0, 0, 5))).single().term)
        assertEquals("σοφοσ", GreekLowerCaseFilterFactory().normalize(listOf(Token("ΣΟΦΟΣ", 0, 0, 5))).single().term)
        assertEquals("istanbul", TurkishLowerCaseFilterFactory().normalize(listOf(Token("İSTANBUL", 0, 0, 8))).single().term)
        assertEquals("ami", ElisionFilterFactory(mapOf("articles" to "l")).normalize(listOf(Token("l'ami", 0, 0, 5))).single().term)
        assertEquals("kralj", SerbianNormalizationFilterFactory(mapOf("haircut" to "regular")).normalize(listOf(Token("краљ", 0, 0, 4))).single().term)

        // Language normalizers smoke checks
        listOf(
            SoraniNormalizationFilterFactory(),
            PersianNormalizationFilterFactory(),
            IrishLowerCaseFilterFactory(),
            HindiNormalizationFilterFactory(),
            IndicNormalizationFilterFactory(),
            NorwegianNormalizationFilterFactory(),
            RomanianNormalizationFilterFactory(),
            TeluguNormalizationFilterFactory(),
            ThaiNormalizationFilterFactory(),
        ).forEach { factory ->
            val out = factory.normalize(listOf(Token("test", 0, 0, 4)))
            assertEquals(1, out.size)
        }

        // CustomAnalyzer getters, normalize, when, withDefaultMatchVersion
        val custom = CustomAnalyzer.builder()
            .withDefaultMatchVersion(Version.LUCENE_10_6_0)
            .addCharFilter("mapping", "mapping" to "ß=>ss")
            .withTokenizer("standard")
            .addTokenFilter("lowercase")
            .addTokenFilter("asciiFolding", "preserveOriginal" to "true")
            .`when`("protectedTerm", "protected" to "SPECIAL")
            .addTokenFilter("uppercase")
            .endwhen()
            .build()

        assertEquals(Version.LUCENE_10_6_0, custom.defaultMatchVersion)
        assertEquals(1, custom.getCharFilterFactories().size)
        assertTrue(custom.getTokenizerFactory() is StandardTokenizerFactory)
        assertEquals(3, custom.getTokenFilterFactories().size)
        assertEquals("strasse", custom.normalize("f", "Straße"))

        assertFailsWith<IllegalStateException> {
            CustomAnalyzer.builder()
                .withTokenizer("whitespace")
                .withDefaultMatchVersion(Version.LUCENE_10_6_0)
        }
    }

    @Test
    fun resourceLoaderAwareAndFilesystemLoaderWork() {
        val loader = ClasspathResourceLoader(
            owner = this,
            resources = mapOf(
                "stop.txt" to "# comment\nthe\nand\n".encodeToByteArray(),
                "keep.txt" to "keepme\n".encodeToByteArray(),
                "types.txt" to "<NUM>\n".encodeToByteArray(),
                "protected.txt" to "Java\nKotlin\n".encodeToByteArray(),
                "mapping.txt" to "\"ä\" => \"ae\"\n".encodeToByteArray(),
                "overrides.txt" to "running\trun\n".encodeToByteArray(),
                "wd_types.txt" to "# custom delimiter type\n_ => LOWER\n".encodeToByteArray(),
                "articles.txt" to "d\nl\n".encodeToByteArray(),
                "thai_dict.txt" to "สวัสดี\n".encodeToByteArray(),
                "hun.aff" to "SET UTF-8\nSFX S Y 1\nSFX S 0 s .\n".encodeToByteArray(),
                "hun.dic" to "1\nbook/S\n".encodeToByteArray(),
                "gap-w2v.txt" to "2 2\ncat 1.0 0.0\nfeline 0.99 0.14\n".encodeToByteArray(),
            ),
        )

        val fs = FilesystemResourceLoader(baseDirectory = "cfg", resources = mapOf("cfg/a.txt" to "one\n"))
        fs.registerClass("custom.Stop", StopFilter::class) { StopFilter(setOf("a")) }
        assertEquals(StopFilter::class, fs.findClass("custom.Stop", TokenFilter::class))
        assertTrue(fs.newInstance("custom.Stop", TokenFilter::class) is StopFilter)
        assertEquals(listOf("one"), fs.asResourceLoader().openResource("a.txt").decodeToString().lines().filter { it.isNotEmpty() })

        val stopFactory = StopFilterFactory(mapOf("words" to "stop.txt")).apply { inform(loader) }
        assertEquals(setOf("the", "and"), stopFactory.stopWords)

        val keepFactory = KeepWordFilterFactory(mapOf("words" to "keep.txt")).apply { inform(loader) }
        assertEquals(setOf("keepme"), keepFactory.words)

        val typeFactory = TypeTokenFilterFactory(mapOf("types" to "types.txt")).apply { inform(loader) }
        assertEquals(setOf("<NUM>"), typeFactory.stopTypes)

        val mapFactory = MappingCharFilterFactory(mapOf("mapping" to "mapping.txt")).apply { inform(loader) }
        assertEquals("ae", mapFactory.create().filter("ä").text)

        val kwFactory = KeywordMarkerFilterFactory(mapOf("protected" to "protected.txt")).apply { inform(loader) }
        assertEquals(setOf("Java", "Kotlin"), kwFactory.protectedWords)

        val condFactory = ConditionalTokenFilterFactory()
        val innerProtected = ProtectedTermFilterFactory(mapOf("protected" to "protected.txt"))
        condFactory.setInnerFactories(listOf(innerProtected))
        condFactory.inform(loader)
        assertEquals(setOf("Java", "Kotlin"), innerProtected.protectedTerms)

        val overrideFactory = StemmerOverrideFilterFactory(mapOf("dictionary" to "overrides.txt")).apply { inform(loader) }
        assertEquals(mapOf("running" to "run"), overrideFactory.overrides)

        val wdFactory = WordDelimiterFilterFactory(mapOf("protected" to "protected.txt", "types" to "wd_types.txt")).apply { inform(loader) }
        assertEquals(setOf("Java", "Kotlin"), wdFactory.protectedWords)
        assertEquals(listOf("foo_bar"), wdFactory.create().filter(listOf(Token("foo_bar", 0, 0, 7))).map { it.term })

        val wdgFactory = WordDelimiterGraphFilterFactory(mapOf("protected" to "protected.txt", "types" to "wd_types.txt")).apply { inform(loader) }
        assertEquals(setOf("Java", "Kotlin"), wdgFactory.protectedWords)

        val snowballFactory = SnowballPorterFilterFactory(mapOf("language" to "English", "protected" to "protected.txt")).apply { inform(loader) }
        assertEquals(setOf("Java", "Kotlin"), snowballFactory.protectedWords)

        val thaiFactory = ThaiTokenizerFactory(mapOf("dictionary" to "thai_dict.txt")).apply { inform(loader) }
        assertTrue(thaiFactory.create().tokenize("f", "สวัสดี").isNotEmpty())

        val elisionFactory = ElisionFilterFactory(mapOf("articles" to "articles.txt")).apply { inform(loader) }
        assertEquals(setOf("d", "l"), elisionFactory.articles)

        val hunspellFactory = HunspellStemFilterFactory(mapOf("dictionary" to "hun.dic", "affix" to "hun.aff")).apply { inform(loader) }
        assertEquals(listOf("book"), hunspellFactory.create().filter(listOf(Token("books", 0, 0, 5))).map { it.term })

        val w2vFactory = Word2VecSynonymFilterFactory(mapOf("model" to "gap-w2v.txt")).apply { inform(loader) }
        assertTrue(w2vFactory.create().filter(listOf(Token("cat", 0, 0, 3))).any { it.term == "feline" })
    }

    @Test
    fun stemmerOverrideMapRslpCompoundFilteringAndUtilitiesWork() {
        val builder = StemmerOverrideFilter.Builder(ignoreCase = true)
        assertTrue(builder.add("Running", "run"))
        assertFalse(builder.add("running", "ignored"))
        val overrideMap = builder.build()
        assertEquals("run", overrideMap.get("RUNNING"))
        assertEquals(listOf("run"), StemmerOverrideFilter(overrideMap).filter(listOf(Token("running", 0, 0, 7))).map { it.term })

        val setRule = RSLPStemmerBase.RuleWithSetExceptions("s", 3, "", arrayOf("lápis"))
        assertTrue(setRule.matches("casas"))
        assertFalse(setRule.matches("lápis"))
        val suffixRule = RSLPStemmerBase.RuleWithSuffixExceptions("es", 2, "", arrayOf("zes"))
        assertTrue(suffixRule.matches("flores"))
        assertFalse(suffixRule.matches("felizes"))

        val foldChars = "café".toCharArray()
        val foldedBuf = CharArray(16)
        val outLen = ASCIIFoldingFilter.foldToASCII(foldChars, 0, foldedBuf, 0, foldChars.size)
        assertEquals("cafe", foldedBuf.concatToString(0, outLen))
        assertEquals("GENERATE_WORD_PARTS | GENERATE_NUMBER_PARTS", WordDelimiterGraphFilter.flagsToString(WordDelimiterGraphFilter.GENERATE_WORD_PARTS or WordDelimiterGraphFilter.GENERATE_NUMBER_PARTS))

        val flatten = FlattenGraphFilter()
        val flatOut = flatten.filter(
            listOf(
                Token("wi", 0, 0, 2, 1),
                Token("wifi", 0, 0, 5, 2),
                Token("fi", 1, 3, 5, 1),
            ),
        )
        assertTrue(flatOut.isNotEmpty())
        assertTrue(flatten.getMaxLookaheadUsed() > 0)

        val concatFilter = ConcatenateGraphFilter(preserveSep = true)
        val auto = concatFilter.toAutomaton(listOf(Token("hello", 0, 0, 5), Token("world", 1, 6, 11)))
        assertTrue(auto.getNumStates() > 0)

        val cgq = CommonGramsQueryFilter()
        assertTrue(cgq.isGramType(CommonGramsFilter.GRAM_TYPE))
        assertFalse(cgq.isGramType("word"))

        assertTrue(LengthFilter(2, 4).accept(Token("abc", 0, 0, 3)))
        assertFalse(LengthFilter(2, 4).accept(Token("a", 0, 0, 1)))
        assertTrue(CodepointCountFilter(2, 3).accept(Token("ab", 0, 0, 2)))
        assertTrue(KeepWordFilter(setOf("yes")).accept(Token("yes", 0, 0, 3)))
        assertTrue(DateRecognizerFilter("yyyy-MM-dd").accept(Token("2026-12-15", 0, 0, 10)))

        val xml = "<hyphenation-info><classes>a b c d e</classes><patterns>ab1cd</patterns></hyphenation-info>"
        val tree = HyphenationCompoundWordTokenFilter.getHyphenationTree(xml)
        assertEquals("00100", tree.findPattern("abcd"))
        assertTrue(tree.printStats().contains("Number of keys"))
        tree.loadPatterns(xml)

        val tt = TernaryTree()
        tt.insert("beta", 'b')
        tt.insert("alpha", 'a')
        val iter = tt.keysIterator()
        val collected = ArrayList<Pair<String, Char>>()
        while (iter.hasMoreElements()) {
            val v = iter.getValue()
            collected.add(iter.nextElement() to v)
        }
        assertEquals(listOf("alpha" to 'a', "beta" to 'b'), collected)
        assertTrue(tt.printStats().contains("Number of keys = 2"))

        val germanFilter = GermanStemFilter()
        germanFilter.setStemmer(object : GermanStemFilter.GermanStemmer() {
            override fun stem(term: String): String = term.uppercase()
        })
        assertEquals(listOf("HAUS"), germanFilter.filter(listOf(Token("haus", 0, 0, 4))).map { it.term })

        val shingle = ShingleFilter()
        shingle.setTokenType("custom_shingle")
        assertEquals("custom_shingle", shingle.getTokenType())
        val wrapper = ShingleAnalyzerWrapper(WhitespaceAnalyzer)
        assertEquals(WhitespaceAnalyzer, wrapper.getWrappedAnalyzer("body"))

        val tee = TeeSinkTokenFilter()
        val sink = tee.newSinkTokenStream()
        tee.consumeAllTokens(listOf(Token("one", 0, 0, 3), Token("two", 1, 4, 7)))
        assertEquals(listOf("one", "two"), sink.tokens().map { it.term })

        val parser = SynonymMap.SolrSynonymParser()
        assertEquals(listOf("quick", "fox"), parser.analyze("quick fox"))

        val w2v = Dl4jModelReader.read("1 2\ncat 1.0 0.0\n")
        assertEquals(1, w2v.size)

        val sentIt = CharArrayIterator.newSentenceInstance()
        val wordIt = CharArrayIterator.newWordInstance()
        sentIt.setText("Hi.".toCharArray(), 0, 3)
        wordIt.setText("Hi.".toCharArray(), 0, 3)
        assertEquals('H', sentIt.first())
        assertEquals('H', wordIt.first())

        val osb = OpenStringBuilder()
        osb.append("abc")
        assertEquals('b', osb[1])

        val scand = ScandinavianNormalizer(setOf(ScandinavianNormalizer.Foldings.AA))
        assertEquals("å", scand.normalize("aa"))

        // Hunspell + Morph API checks
        val hunDict = HunspellDictionary.fromStrings("SET UTF-8\n", "1\nhello/A\n")
        val entries = hunDict.lookupEntries("hello")
        assertNotNull(entries)
        assertEquals(1, entries.size)
        val ngrams = ArrayList<Pair<Int, Int>>()
        NGramFragmentChecker.processNGrams(
            2,
            hunDict,
            NGramFragmentChecker.NGramConsumer { start, hash -> ngrams.add(start to hash) },
        )
        assertTrue(ngrams.isNotEmpty())
        val suggester = HunspellSuggester(hunDict)
            .withSuggestibleEntryCache()
            .withDictionarySuggester(DictionarySuggester { _, _, _, _ -> listOf("hello") })
        assertEquals(listOf("hello"), suggester.suggestNoTimeout("hxllo"))

        val charDefWriter = CharacterDefinitionWriter(0, 2, CharacterDefinition.LookupCharacterClass { name ->
            if (name == "ALPHA") 1.toByte() else 0.toByte()
        })
        charDefWriter.putCharacterCategory('a'.code, "ALPHA")
        charDefWriter.putInvokeDefinition("ALPHA", 1, 1, 0)
        assertTrue(charDefWriter.write().isNotEmpty())

        val costsWriter = ConnectionCostsWriter(2, 2).apply { add(0, 1, 42) }
        assertTrue(costsWriter.write().isNotEmpty())

        val morphDict = InMemoryMorphDictionary.Builder().add("東京", 1, 1, 10, "POS").build()
        val fst = TokenInfoFST(morphDict)
        val arc = fst.getFirstArc(TokenInfoFST.Arc())
        val after = fst.findTargetArc('東'.code, arc, TokenInfoFST.Arc(), true, fst.getBytesReader())
        assertNotNull(after)
        val afterBoth = fst.findTargetArc('京'.code, after, TokenInfoFST.Arc(), true, fst.getBytesReader())
        assertNotNull(afterBoth)
        assertTrue(afterBoth.isFinal)

        val tok = MorphToken("test".toCharArray(), 0, 4, 0, 4, MorphTokenType.KNOWN)
        assertEquals("test", tok.getSurfaceFormString())

        val wpa = Viterbi.WrappedPositionArray { ViterbiPosition() }
        val p0 = wpa.get(0)
        p0.add(cost = 10, lastRightId = 7, backPos = 0, backWordPos = 0, backIndex = 0, backId = 3, backType = MorphTokenType.KNOWN)
        assertEquals(3, p0.getBackID(0))
        assertEquals(7, p0.getLastRightID(0))
        val lattice = ViterbiNBest.Lattice<MorphData>()
        assertEquals(0, lattice.getRootBase())
    }

    @Test
    fun analysisFactorySpiAndStopFilterMakeStopSetWork() {
        val stopSet = StopFilter.makeStopSet(listOf("The", "And"), ignoreCase = true)
        assertTrue(stopSet.contains("the"))
        assertTrue(stopSet.contains("AND"))
        val filtered = StopFilter(stopSet).filter(
            listOf(Token("The", 0, 0, 3), Token("cat", 1, 4, 7)),
        )
        assertEquals(listOf("cat"), filtered.map { it.term })
        val arrSet = StopFilter.makeStopSet("Alpha", "Beta")
        assertTrue(arrSet.contains("Alpha"))
        assertFalse(arrSet.contains("alpha"))

        val f = object : TokenFilterFactory(mapOf("class" to "custom.MyFilter", "delim" to ":")) {
            val ch = requireChar("delim")
            init { ensureNoUnknownArgs() }
            override fun create(): TokenFilter = TokenFilter { it }
        }
        assertEquals(':', f.ch)
        assertEquals("custom.MyFilter", f.getClassArg())
        assertFalse(f.isExplicitLuceneMatchVersion())
        f.setExplicitLuceneMatchVersion(true)
        assertTrue(f.isExplicitLuceneMatchVersion())

        assertTrue("htmlstrip" in CharFilterFactory.availableCharFilters())
        assertTrue("standard" in TokenizerFactory.availableTokenizers())
        assertTrue("lowercase" in TokenFilterFactory.availableTokenFilters())
        assertEquals(HTMLStripCharFilterFactory::class, CharFilterFactory.lookupClass("htmlStrip"))
        assertEquals(StandardTokenizerFactory::class, TokenizerFactory.lookupClass("standard"))
        assertEquals(LowerCaseFilterFactory::class, TokenFilterFactory.lookupClass("lowercase"))
        assertEquals(HTMLStripCharFilterFactory.NAME, CharFilterFactory.findSPIName(HTMLStripCharFilterFactory::class))
        assertEquals(StandardTokenizerFactory.NAME, TokenizerFactory.findSPIName(StandardTokenizerFactory::class))
        assertEquals(LowerCaseFilterFactory.NAME, TokenFilterFactory.findSPIName(LowerCaseFilterFactory::class))
        assertTrue(CharFilterFactory.forName("htmlStrip") is HTMLStripCharFilterFactory)
        assertTrue(TokenizerFactory.forName("standard") is StandardTokenizerFactory)
        assertTrue(TokenFilterFactory.forName("lowercase") is LowerCaseFilterFactory)
    }
}
