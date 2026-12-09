package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.DoubleDocValuesField
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.JavascriptCompiler
import com.oddlyclever.kucene.NumericDocValuesField
import com.oddlyclever.kucene.SimpleBindings
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpellCheckerAndDictionariesTest {
    @Test
    fun fileDictionaryParsesWeightsAndPayloadsLikeLucene() {
        val withPayloads = FileDictionary(
            "alpha\t10\tpayA\r\nbeta\t5.9\ngamma\ndelta\t7\tpayD\n",
        ).toList()

        assertEquals(4, withPayloads.size)
        assertEquals("alpha", withPayloads[0].term)
        assertEquals(10L, withPayloads[0].weight)
        assertEquals("payA", withPayloads[0].payload?.decodeToString())

        assertEquals("beta", withPayloads[1].term)
        assertEquals(5L, withPayloads[1].weight)
        assertContentEquals(ByteArray(0), withPayloads[1].payload)

        assertEquals("gamma", withPayloads[2].term)
        assertEquals(1L, withPayloads[2].weight)
        assertContentEquals(ByteArray(0), withPayloads[2].payload)

        assertEquals("delta", withPayloads[3].term)
        assertEquals(7L, withPayloads[3].weight)
        assertEquals("payD", withPayloads[3].payload?.decodeToString())

        val withoutPayloads = FileDictionary("one|4\ntwo|2|ignored\nthree", "|").toList()
        assertEquals(3, withoutPayloads.size)
        assertNull(withoutPayloads[0].payload)
        assertNull(withoutPayloads[1].payload)
        assertNull(withoutPayloads[2].payload)
        assertEquals(4L, withoutPayloads[0].weight)
        assertEquals(2L, withoutPayloads[1].weight)
        assertEquals(1L, withoutPayloads[2].weight)

        assertTrue(FileDictionary("").toList().isEmpty())
        assertFailsWith<IllegalArgumentException> {
            FileDictionary("a\t1\tp\textra").toList()
        }
        assertFailsWith<IllegalArgumentException> {
            FileDictionary("a", "")
        }
    }

    @Test
    fun plainTextDictionaryWorksWithSuggesters() {
        val dict = PlainTextDictionary("apple\r\napricot\nbanana\n")
        val entries = dict.toList()
        assertEquals(listOf("apple", "apricot", "banana"), entries.map { it.term })
        assertTrue(entries.all { it.weight == 1L && it.payload == null && it.contexts.isEmpty() })

        val lookup = TSTLookup()
        lookup.build(dict)
        val hits = lookup.lookup("ap", onlyMorePopular = false, num = 5)
        assertEquals(listOf("apple", "apricot"), hits.map { it.key })
    }

    @Test
    fun luceneDictionaryExtractsSortedUniqueTerms() {
        val index = InMemoryIndex()
        index.addDocument(Document.of(TextField("body", "zebra apple mango")))
        index.addDocument(Document.of(TextField("body", "apple banana zebra")))

        val reader = index.asReader()
        val entries = LuceneDictionary(reader, "body").toList()
        assertEquals(listOf("apple", "banana", "mango", "zebra"), entries.map { it.term })
        assertTrue(entries.all { it.weight == 1L })
        assertTrue(LuceneDictionary(reader, "missing").toList().isEmpty())
    }

    @Test
    fun documentValueSourceDictionaryComputesWeightsFromValueSources() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StoredField("term", "kotlin"),
                NumericDocValuesField("clicks", 10L),
                DoubleDocValuesField("boost", 2.5),
                StoredField("payload", "p1"),
                StringField("ctx", "mobile", stored = true),
            ),
        )
        index.addDocument(
            Document.of(
                StoredField("term", "lucene"),
                NumericDocValuesField("clicks", 40L),
                DoubleDocValuesField("boost", 3.0),
                StringField("ctx", "search", stored = true),
            ),
        )
        index.addDocument(
            Document.of(
                StoredField("term", "unweighted"),
            ),
        )

        val reader = index.asReader()
        val fromField = DocumentValueSourceDictionary(
            reader = reader,
            field = "term",
            weightsValueSource = DoubleValuesSource.fromLongField("clicks"),
            payloadField = "payload",
            contextsField = "ctx",
        ).toList()
        assertEquals(listOf(10L, 40L, 0L), fromField.map { it.weight })
        assertEquals("p1", fromField[0].payload?.decodeToString())
        assertEquals(setOf("mobile"), fromField[0].contexts)
        assertContentEquals(ByteArray(0), fromField[1].payload)

        val expr = JavascriptCompiler.compile("clicks * boost")
        val bindings = SimpleBindings().apply {
            add("clicks", DoubleValuesSource.fromLongField("clicks"))
            add("boost", DoubleValuesSource.fromDoubleField("boost"))
        }
        val fromExpr = DocumentValueSourceDictionary(
            reader = reader,
            field = "term",
            weightsValueSource = expr.getDoubleValuesSource(bindings),
        ).toList()
        assertEquals(listOf(25L, 120L, 0L), fromExpr.map { it.weight })

        val fromConst = DocumentValueSourceDictionary(
            reader = reader,
            field = "term",
            weightsValueSource = DoubleValuesSource.constant(7.0),
        ).toList()
        assertEquals(listOf(7L, 7L, 7L), fromConst.map { it.weight })

        val fromQuery = DocumentValueSourceDictionary(
            reader = reader,
            field = "term",
            weightsValueSource = DoubleValuesSource.fromQuery(TermQuery("ctx", "search")),
        ).toList()
        assertEquals(0L, fromQuery[0].weight)
        assertTrue(fromQuery[1].weight >= 0L)
        assertEquals(0L, fromQuery[2].weight)
    }

    @Test
    fun spellCheckerIndexesAndSuggestsWithModesAndClearClose() {
        val dict = PlainTextDictionary(
            listOf(
                "hi",
                "two",
                "three",
                "banana",
                "spelling",
                "special",
                "specific",
                "search",
                "searching",
                "kotlin",
                "lucene",
            ),
        )
        val sc = SpellChecker()
        sc.indexDictionary(dict)

        assertFalse(sc.exist("hi"))
        assertTrue(sc.exist("two"))
        assertTrue(sc.exist("spelling"))

        val spellingSuggestions = sc.suggestSimilar("speling", 5)
        assertEquals("spelling", spellingSuggestions.firstOrNull())

        val shortSuggestions = sc.suggestSimilar("twoo", 5)
        assertTrue("two" in shortSuggestions)
        assertTrue("two" in sc.suggestSimilar("tow", 5, accuracy = 0.3f))

        val userIndex = InMemoryIndex()
        repeat(4) { userIndex.addDocument(Document.of(TextField("body", "special"))) }
        userIndex.addDocument(Document.of(TextField("body", "speling")))
        userIndex.addDocument(Document.of(TextField("body", "specific")))
        val reader = userIndex.asReader()

        assertEquals(
            listOf("speling"),
            sc.suggestSimilar("speling", 5, reader, "body", SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX),
        )
        val morePopular = sc.suggestSimilar("speling", 5, reader, "body", SuggestMode.SUGGEST_MORE_POPULAR)
        assertTrue("spelling" !in morePopular)
        assertTrue("special" in morePopular || "specific" in morePopular)

        sc.clearIndex()
        assertFalse(sc.exist("spelling"))
        assertTrue(sc.suggestSimilar("speling", 5).isEmpty())

        sc.close()
        assertFailsWith<IllegalStateException> {
            sc.exist("spelling")
        }
    }
}
