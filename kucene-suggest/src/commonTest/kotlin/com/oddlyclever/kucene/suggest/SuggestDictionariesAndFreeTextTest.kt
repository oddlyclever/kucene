package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.MemoryIndex
import com.oddlyclever.kucene.NumericDocValuesField
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SuggestDictionariesAndFreeTextTest {
    @Test
    fun documentDictionaryAndHighFrequencyDictionaryExtractExpectedEntries() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StoredField("title", "kotlin search"),
                NumericDocValuesField("weight", 40L),
                StoredField("payload", "p1"),
                StoredField("ctx", "mobile"),
                StoredField("ctx", "search"),
                TextField("body", "search engine kotlin", stored = true),
            ),
        )
        index.addDocument(
            Document.of(
                StoredField("title", "lucene index"),
                NumericDocValuesField("weight", 25L),
                StoredField("ctx", "jvm"),
                TextField("body", "search index lucene", stored = true),
            ),
        )
        index.addDocument(
            Document.of(
                StoredField("title", "memory index"),
                TextField("body", "index fast", stored = true),
            ),
        )

        index.asReader().use { reader ->
            val entries = DocumentDictionary(reader, "title", "weight", "payload", "ctx").toList()
            assertEquals(3, entries.size)
            assertEquals("kotlin search", entries[0].term)
            assertEquals(40L, entries[0].weight)
            assertContentEquals("p1".encodeToByteArray(), entries[0].payload)
            assertEquals(setOf("mobile", "search"), entries[0].contexts)

            // Missing payload becomes ByteArray(0) when payloadField is configured; missing weight -> 0L
            assertContentEquals(ByteArray(0), entries[1].payload)
            assertEquals(0L, entries[2].weight)

            val highFreq = HighFrequencyDictionary(reader, "body", 0.5f).toList()
            // totalDocs = 3 -> minNumDocs = (0.5 * 3).toInt() = 1
            assertTrue(highFreq.any { it.term == "search" && it.weight == 2L })
            assertTrue(highFreq.any { it.term == "index" && it.weight == 2L })

            val veryCommon = HighFrequencyDictionary(reader, "body", 0.9f).toList()
            // minNumDocs = (0.9 * 3).toInt() = 2 -> "search" (2), "index" (2)
            assertEquals(listOf("index", "search"), veryCommon.map { it.term })
        }

        // Works with AnalyzingInfixSuggester via Iterable<SuggestEntry>
        val mem = MemoryIndex()
        mem.addField(StoredField("title", "autocomplete"))
        mem.addField(NumericDocValuesField("w", 99L))
        mem.asReader().use { r ->
            val infix = AnalyzingInfixSuggester().apply {
                build(DocumentDictionary(r, "title", weightField = "w"))
            }
            assertEquals(listOf("autocomplete"), infix.lookup("auto", 5).map { it.key })
        }
    }

    @Test
    fun blendedInfixSuggesterReRanksByMatchPosition() {
        val entries = listOf(
            SuggestEntry("late match search", 10L),
            SuggestEntry("another filler late match search", 10L),
            SuggestEntry("search at start", 10L),
            SuggestEntry("middle search term", 10L),
        )

        val linear = BlendedInfixSuggester(blenderType = BlenderType.POSITION_LINEAR).apply {
            build(entries)
        }
        val linearRes = linear.lookup("search", 4)
        // "search at start" starts with key -> coeff 1.0 -> weight 10
        // "middle search term" match at pos 1 -> coeff 0.9 -> weight 9
        // "late match search" match at pos 2 -> coeff 0.8 -> weight 8
        // "another filler late match search" match at pos 4 -> coeff 0.6 -> weight 6
        assertEquals(
            listOf(
                "search at start",
                "middle search term",
                "late match search",
                "another filler late match search",
            ),
            linearRes.map { it.key },
        )
        assertEquals(listOf(10L, 9L, 8L, 6L), linearRes.map { it.weight })

        val reciprocal = BlendedInfixSuggester(blenderType = BlenderType.POSITION_RECIPROCAL).apply {
            build(entries)
        }
        val recRes = reciprocal.lookup("search", 2)
        assertEquals("search at start", recRes[0].key)
        assertEquals(10L, recRes[0].weight)
        assertEquals("middle search term", recRes[1].key)
        assertEquals(5L, recRes[1].weight)
    }

    @Test
    fun freeTextSuggesterSupportsPrefixNextWordAndBackoff() {
        val corpus = listOf(
            SuggestEntry("the quick brown fox", 1),
            SuggestEntry("the quick blue whale", 1),
            SuggestEntry("the quiet fox", 1),
            SuggestEntry("a quick brown dog", 1),
        )
        val suggester = FreeTextSuggester(grams = 3, separator = ' '.code.toByte()).apply {
            build(corpus)
        }
        assertEquals(4L, suggester.count)

        // Next-word completion after trailing space using trigram context ("the quick ")
        val afterTheQuick = suggester.lookup("the quick ", 5)
        assertEquals(listOf("the quick blue", "the quick brown"), afterTheQuick.map { it.key })

        // Unseen trigram context ("a quiet ") falls back to bigram ("quiet ") with ALPHA backoff
        val backoff = suggester.lookup("a quiet ", 5)
        assertTrue(backoff.any { it.key == "quiet fox" })

        // Prefix completion
        val prefix = suggester.lookup("the qu", 5)
        assertTrue(prefix.any { it.key == "the quick" })

        assertFailsWith<IllegalArgumentException> { suggester.lookup("the ", 5, contexts = setOf("c")) }
        assertFailsWith<IllegalArgumentException> { suggester.lookup("   ", 5) }
        assertFailsWith<IllegalArgumentException> { FreeTextSuggester().build(listOf(SuggestEntry("x", 1, payload = ByteArray(1)))) }
    }
}
