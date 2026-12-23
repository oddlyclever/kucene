package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MoreAnalyzersAndFiltersTest {

    @Test
    fun fixedShingleFilterValidatesShingleSizeRange() {
        assertFailsWith<IllegalArgumentException> { FixedShingleFilter(shingleSize = 1) }
        assertFailsWith<IllegalArgumentException> { FixedShingleFilter(shingleSize = 5) }
    }

    @Test
    fun fixedShingleFilterEmitsFixedWidthShinglesWithoutUnigrams() {
        val tokens = WhitespaceAnalyzer.tokenize("body", "please divide this sentence into shingles")
        val bigram = FixedShingleFilter(shingleSize = 2).filter(tokens)
        assertEquals(
            listOf("please divide", "divide this", "this sentence", "sentence into", "into shingles"),
            bigram.map { it.term },
        )
        assertEquals(listOf(0, 1, 2, 3, 4), bigram.map { it.position })

        val trigram = FixedShingleFilter(shingleSize = 3, tokenSeparator = "-", fillerToken = "*").filter(tokens)
        assertEquals(
            listOf("please-divide-this", "divide-this-sentence", "this-sentence-into", "sentence-into-shingles"),
            trigram.map { it.term },
        )

        val shortTokens = WhitespaceAnalyzer.tokenize("body", "solo")
        assertTrue(FixedShingleFilter(shingleSize = 2).filter(shortTokens).isEmpty())
    }

    @Test
    fun fixedShingleFilterFillsGapsAndTraversesGraphPaths() {
        val gapped = listOf(
            Token("please", position = 0, startOffset = 0, endOffset = 6),
            Token("sentence", position = 2, startOffset = 12, endOffset = 20),
            Token("now", position = 3, startOffset = 21, endOffset = 24),
        )
        val tri = FixedShingleFilter(shingleSize = 3).filter(gapped)
        assertEquals(listOf("please _ sentence"), tri.map { it.term })
        assertEquals(listOf(0), tri.map { it.position })

        // Graph: a -> (b:1 -> d -> e | c:2 -> e)
        val graph = listOf(
            Token("a", position = 0, startOffset = 0, endOffset = 1, positionLength = 1),
            Token("b", position = 1, startOffset = 2, endOffset = 3, positionLength = 1),
            Token("c", position = 1, startOffset = 2, endOffset = 3, positionLength = 2),
            Token("d", position = 2, startOffset = 4, endOffset = 5, positionLength = 1),
            Token("e", position = 3, startOffset = 6, endOffset = 7, positionLength = 1),
        )
        val sh3 = FixedShingleFilter(shingleSize = 3).filter(graph)
        assertEquals(listOf("a b d", "a c e", "b d e"), sh3.map { it.term })
        assertEquals(listOf(0, 0, 1), sh3.map { it.position })
    }

    @Test
    fun customAnalyzerSupportsFixedShingleFactory() {
        val analyzer = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("fixedShingle", mapOf("shingleSize" to "2", "tokenSeparator" to "+"))
            .build()
        assertEquals(
            listOf("alpha+beta", "beta+gamma"),
            analyzer.tokenize("f", "alpha beta gamma").map { it.term },
        )
    }

    @Test
    fun shingleAnalyzerWrapperConfiguresAndValidates() {
        assertFailsWith<IllegalArgumentException> { ShingleAnalyzerWrapper(WhitespaceAnalyzer, 1, 2) }
        assertFailsWith<IllegalArgumentException> { ShingleAnalyzerWrapper(WhitespaceAnalyzer, 3, 2) }

        val wrapper = ShingleAnalyzerWrapper(
            delegate = UnicodeStandardAnalyzer(),
            minShingleSize = 2,
            maxShingleSize = 3,
            tokenSeparator = "_",
            outputUnigrams = false,
            outputUnigramsIfNoShingles = false,
            fillerToken = "?",
        )
        assertEquals(
            listOf("quick_brown", "quick_brown_fox", "brown_fox"),
            wrapper.tokenize("body", "Quick Brown Fox").map { it.term },
        )
    }

    @Test
    fun protectedTermFilterSkipsDelegateOnProtectedTerms() {
        val tokens = WhitespaceAnalyzer.tokenize("f", "Java Kotlin LUCENE rust")
        val exact = ProtectedTermFilter(
            protectedTerms = setOf("LUCENE"),
            delegate = LowerCaseFilter,
            ignoreCase = false,
        ).filter(tokens)
        assertEquals(listOf("java", "kotlin", "LUCENE", "rust"), exact.map { it.term })

        val caseInsensitive = ProtectedTermFilter(
            protectedTerms = setOf("kotlin", "java"),
            delegate = UpperCaseFilter,
            ignoreCase = true,
        ).filter(tokens)
        assertEquals(listOf("Java", "Kotlin", "LUCENE", "RUST"), caseInsensitive.map { it.term })
    }

    @Test
    fun limitTokenCountAnalyzerCapsTokens() {
        assertFailsWith<IllegalArgumentException> { LimitTokenCountAnalyzer(WhitespaceAnalyzer, 0) }

        val limited = LimitTokenCountAnalyzer(WhitespaceAnalyzer, maxTokenCount = 3)
        assertEquals(
            listOf("one", "two", "three"),
            limited.tokenize("body", "one two three four five").map { it.term },
        )
    }

    @Test
    fun queryAutoStopWordAnalyzerBuildsPerFieldStopWordsFromReader() {
        val reader = fakeIndexReader(
            leaves = listOf(
                LeafSpec(
                    numDocs = 3,
                    fields = mapOf(
                        "body" to mapOf("the" to 3, "and" to 2, "search" to 1),
                        "title" to mapOf("the" to 1, "guide" to 1),
                    ),
                ),
                LeafSpec(
                    numDocs = 2,
                    fields = mapOf(
                        "body" to mapOf("the" to 2, "and" to 1, "engine" to 1),
                        "title" to mapOf("guide" to 2),
                    ),
                ),
            ),
        )
        // Total numDocs = 5.
        // maxPercentDocs = 0.4f -> threshold = floor(5 * 0.4) = 2 (strictly greater than 2 -> df >= 3).
        // body: "the" df=5, "and" df=3 => stopped; "search" df=1, "engine" df=1 => kept.
        // title: "guide" df=3 => stopped; "the" df=1 => kept.
        val analyzer = QueryAutoStopWordAnalyzer(WhitespaceAnalyzer, reader)
        assertEquals(setOf("the", "and"), analyzer.getStopWords("body").toSet())
        assertEquals(setOf("guide"), analyzer.getStopWords("title").toSet())

        val bodyTokens = analyzer.tokenize("body", "the fast and reliable search engine")
        assertEquals(listOf("fast", "reliable", "search", "engine"), bodyTokens.map { it.term })
        assertEquals(listOf(1, 3, 4, 5), bodyTokens.map { it.position })

        val titleTokens = analyzer.tokenize("title", "the field guide")
        assertEquals(listOf("the", "field"), titleTokens.map { it.term })

        // Unindexed / unknown fields pass through untouched.
        assertEquals(
            listOf("the", "and"),
            analyzer.tokenize("other", "the and").map { it.term },
        )

        // Explicit field selection & maxDocFreq overload.
        val bodyOnly = QueryAutoStopWordAnalyzer(WhitespaceAnalyzer, reader, listOf("body"), maxDocFreq = 4)
        assertEquals(setOf("the"), bodyOnly.getStopWords("body").toSet())
        assertTrue(bodyOnly.getStopWords("title").isEmpty())
    }

    private data class LeafSpec(
        val numDocs: Int,
        val fields: Map<String, Map<String, Int>>,
    )

    private fun fakeIndexReader(leaves: List<LeafSpec>): IndexReader {
        var docBase = 0
        val contexts = leaves.mapIndexed { ord, spec ->
            val ctx = LeafReaderContext(reader = StubLeafReader(spec), ord = ord, docBase = docBase)
            docBase += spec.numDocs
            ctx
        }
        return object : IndexReader() {
            override fun leaves(): List<LeafReaderContext> = contexts
            override fun doClose() {}
        }
    }

    private class StubLeafReader(private val spec: LeafSpec) : LeafReader() {
        override val maxDoc: Int get() = spec.numDocs
        override val numDocs: Int get() = spec.numDocs
        override val liveDocs: Bits? get() = null
        override val fieldInfos: FieldInfos = FieldInfos(
            spec.fields.keys.mapIndexed { idx, name ->
                FieldInfo(name = name, number = idx, indexOptions = IndexOptions.DOCS)
            },
        )

        override fun terms(field: String): Terms? {
            val postings = spec.fields[field] ?: return null
            val sorted = postings.entries.sortedBy { it.key }
            return object : Terms() {
                override fun size(): Long = sorted.size.toLong()
                override fun docCount(): Int = spec.numDocs
                override fun sumTotalTermFreq(): Long = sorted.sumOf { it.value.toLong() }
                override fun iterator(): TermsEnum = object : TermsEnum() {
                    private var idx = -1
                    override fun next(): String? {
                        idx++
                        return if (idx < sorted.size) sorted[idx].key else null
                    }

                    override fun seekCeil(term: String): SeekStatus = throw UnsupportedOperationException()
                    override fun term(): String = sorted[idx].key
                    override fun docFreq(): Int = sorted[idx].value
                    override fun totalTermFreq(): Long = sorted[idx].value.toLong()
                    override fun postings(flags: Int): PostingsEnum = throw UnsupportedOperationException()
                }
            }
        }

        override fun norms(field: String): NumericDocValues? = null
        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument = throw UnsupportedOperationException()
        }

        override fun close() {}
    }
}
