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
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.core.LowerCaseFilter as LuceneLowerCaseFilter
import org.apache.lucene.analysis.core.UpperCaseFilter as LuceneUpperCaseFilter
import org.apache.lucene.analysis.core.WhitespaceAnalyzer as LuceneWhitespaceAnalyzer
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.miscellaneous.LimitTokenCountAnalyzer as LuceneLimitTokenCountAnalyzer
import org.apache.lucene.analysis.miscellaneous.ProtectedTermFilter as LuceneProtectedTermFilter
import org.apache.lucene.analysis.query.QueryAutoStopWordAnalyzer as LuceneQueryAutoStopWordAnalyzer
import org.apache.lucene.analysis.shingle.FixedShingleFilter as LuceneFixedShingleFilter
import org.apache.lucene.analysis.shingle.ShingleAnalyzerWrapper as LuceneShingleAnalyzerWrapper
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneMoreAnalyzersAndFiltersParityTest {

    private data class ParityToken(
        val term: String,
        val position: Int,
        val startOffset: Int,
        val endOffset: Int,
    )

    private fun drainLucene(ts: TokenStream): List<ParityToken> {
        val termAtt = ts.addAttribute(CharTermAttribute::class.java)
        val posIncAtt = ts.addAttribute(PositionIncrementAttribute::class.java)
        val offsetAtt = ts.addAttribute(OffsetAttribute::class.java)
        val out = ArrayList<ParityToken>()
        ts.reset()
        var pos = -1
        while (ts.incrementToken()) {
            pos += posIncAtt.positionIncrement
            out.add(ParityToken(termAtt.toString(), pos, offsetAtt.startOffset(), offsetAtt.endOffset()))
        }
        ts.end()
        ts.close()
        return out
    }

    private fun fromKucene(tokens: List<Token>): List<ParityToken> =
        tokens.map { ParityToken(it.term, it.position, it.startOffset, it.endOffset) }

    private fun listTokenStream(tokens: List<Token>): TokenStream = object : TokenStream() {
        private val termAtt = addAttribute(CharTermAttribute::class.java)
        private val posIncAtt = addAttribute(PositionIncrementAttribute::class.java)
        private val posLenAtt = addAttribute(PositionLengthAttribute::class.java)
        private val offsetAtt = addAttribute(OffsetAttribute::class.java)
        private var index = 0
        private var prevPos = -1

        override fun incrementToken(): Boolean {
            if (index >= tokens.size) return false
            clearAttributes()
            val tok = tokens[index++]
            termAtt.append(tok.term)
            posIncAtt.positionIncrement = tok.position - prevPos
            prevPos = tok.position
            posLenAtt.positionLength = tok.positionLength
            offsetAtt.setOffset(tok.startOffset, tok.endOffset)
            return true
        }

        override fun reset() {
            super.reset()
            index = 0
            prevPos = -1
        }
    }

    private fun buildKuceneReader(docBatches: List<List<Map<String, String>>>): IndexReader {
        var docBase = 0
        val contexts = docBatches.mapIndexed { ord, batch ->
            val fieldDocFreqs = LinkedHashMap<String, LinkedHashMap<String, Int>>()
            for (doc in batch) {
                for ((field, text) in doc) {
                    val map = fieldDocFreqs.getOrPut(field) { LinkedHashMap() }
                    val uniqueTerms = WhitespaceAnalyzer.tokenize(field, text).mapTo(HashSet()) { it.term }
                    for (t in uniqueTerms) {
                        map[t] = (map[t] ?: 0) + 1
                    }
                }
            }
            val leaf = object : LeafReader() {
                override val maxDoc: Int get() = batch.size
                override val numDocs: Int get() = batch.size
                override val liveDocs: Bits? get() = null
                override val fieldInfos: FieldInfos = FieldInfos(
                    fieldDocFreqs.keys.mapIndexed { idx, name ->
                        FieldInfo(name = name, number = idx, indexOptions = IndexOptions.DOCS)
                    },
                )

                override fun terms(field: String): Terms? {
                    val freqs = fieldDocFreqs[field] ?: return null
                    val sorted = freqs.entries.sortedBy { it.key }
                    return object : Terms() {
                        override fun size(): Long = sorted.size.toLong()
                        override fun docCount(): Int = batch.size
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
            val ctx = LeafReaderContext(reader = leaf, ord = ord, docBase = docBase)
            docBase += batch.size
            ctx
        }
        return object : IndexReader() {
            override fun leaves(): List<LeafReaderContext> = contexts
            override fun doClose() {}
        }
    }

    @Test
    fun fixedShingleFilterMatchesLucene106AcrossLinearGapAndGraphStreams() {
        val textCases = listOf(
            "please divide this sentence into shingles",
            "one",
            "two words",
            "alpha beta gamma delta epsilon",
        )
        for (size in 2..4) {
            for (text in textCases) {
                val baseTokens = WhitespaceAnalyzer.tokenize("f", text)
                val luceneExpected = LuceneWhitespaceTokenizer().apply {
                    setReader(text.reader())
                }.let { src ->
                    LuceneFixedShingleFilter(src, size, "+", "*")
                }.let(::drainLucene)
                val kuceneActual = FixedShingleFilter(size, "+", "*").filter(baseTokens)
                assertEquals(luceneExpected, fromKucene(kuceneActual), "size=$size text=$text")
            }
        }

        val stopGaps = listOf(
            Token("please", position = 0, startOffset = 0, endOffset = 6),
            Token("sentence", position = 2, startOffset = 12, endOffset = 20),
            Token("end", position = 3, startOffset = 21, endOffset = 24),
        )
        val multiGap = listOf(
            Token("a", position = 0, startOffset = 0, endOffset = 1),
            Token("d", position = 3, startOffset = 6, endOffset = 7),
            Token("e", position = 4, startOffset = 8, endOffset = 9),
        )
        val synGraph = listOf(
            Token("a", position = 0, startOffset = 0, endOffset = 1, positionLength = 1),
            Token("b", position = 1, startOffset = 2, endOffset = 3, positionLength = 1),
            Token("c", position = 1, startOffset = 2, endOffset = 3, positionLength = 2),
            Token("d", position = 2, startOffset = 4, endOffset = 5, positionLength = 1),
            Token("e", position = 3, startOffset = 6, endOffset = 7, positionLength = 1),
        )
        val stackedSamePos = listOf(
            Token("fast", position = 0, startOffset = 0, endOffset = 4, positionLength = 1),
            Token("quick", position = 0, startOffset = 0, endOffset = 4, positionLength = 1),
            Token("brown", position = 1, startOffset = 5, endOffset = 10, positionLength = 1),
            Token("fox", position = 2, startOffset = 11, endOffset = 14, positionLength = 1),
            Token("hound", position = 2, startOffset = 11, endOffset = 14, positionLength = 1),
        )

        for (tokens in listOf(stopGaps, multiGap, synGraph, stackedSamePos)) {
            for (size in 2..4) {
                val luceneExpected = drainLucene(LuceneFixedShingleFilter(listTokenStream(tokens), size))
                val kuceneActual = FixedShingleFilter(size).filter(tokens)
                assertEquals(luceneExpected, fromKucene(kuceneActual), "graph size=$size tokens=$tokens")
            }
        }
    }

    @Test
    fun shingleAnalyzerWrapperMatchesLucene106() {
        val inputs = listOf(
            "Quick Brown Fox Jumps",
            "solo",
            "this is the test for shingle gaps",
        )
        val luceneDefault = LuceneShingleAnalyzerWrapper()
        val kuceneDefault = ShingleAnalyzerWrapper()
        for (text in inputs) {
            assertEquals(
                drainLucene(luceneDefault.tokenStream("body", text)),
                fromKucene(kuceneDefault.tokenize("body", text)),
            )
        }

        val luceneCustom = LuceneShingleAnalyzerWrapper(
            LuceneStandardAnalyzer(),
            2,
            3,
            "_",
            false,
            true,
            "?",
        )
        val kuceneCustom = ShingleAnalyzerWrapper(
            delegate = UnicodeStandardAnalyzer(),
            minShingleSize = 2,
            maxShingleSize = 3,
            tokenSeparator = "_",
            outputUnigrams = false,
            outputUnigramsIfNoShingles = true,
            fillerToken = "?",
        )
        for (text in inputs) {
            assertEquals(
                drainLucene(luceneCustom.tokenStream("body", text)),
                fromKucene(kuceneCustom.tokenize("body", text)),
            )
        }
    }

    @Test
    fun protectedTermFilterMatchesLucene106() {
        val samples = listOf(
            "Java Kotlin LUCENE Search Engine",
            "LUCENE ONLY",
            "plain words here",
        )
        for (ignoreCase in listOf(false, true)) {
            val protectedSet = setOf("LUCENE", "Kotlin")
            val luceneProtected = CharArraySet(protectedSet, ignoreCase)
            val luceneAnalyzer = object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val src = LuceneWhitespaceTokenizer()
                    val filtered = LuceneProtectedTermFilter(luceneProtected, src) { ts ->
                        LuceneUpperCaseFilter(LuceneLowerCaseFilter(ts))
                    }
                    return TokenStreamComponents(src, filtered)
                }
            }
            val kuceneFilter = ProtectedTermFilter(
                protectedTerms = protectedSet,
                delegate = UpperCaseFilter,
                ignoreCase = ignoreCase,
            )
            for (text in samples) {
                val luceneExpected = drainLucene(luceneAnalyzer.tokenStream("f", text))
                val kuceneActual = kuceneFilter.filter(WhitespaceAnalyzer.tokenize("f", text))
                assertEquals(luceneExpected, fromKucene(kuceneActual), "ignoreCase=$ignoreCase text=$text")
            }
        }
    }

    @Test
    fun limitTokenCountAnalyzerMatchesLucene106() {
        val luceneLimited = LuceneLimitTokenCountAnalyzer(LuceneWhitespaceAnalyzer(), 3)
        val kuceneLimited = LimitTokenCountAnalyzer(WhitespaceAnalyzer, 3)

        for (text in listOf("", "one", "one two three", "one two three four five")) {
            assertEquals(
                drainLucene(luceneLimited.tokenStream("body", text)),
                fromKucene(kuceneLimited.tokenize("body", text)),
            )
        }
    }

    @Test
    fun queryAutoStopWordAnalyzerMatchesLucene106() {
        val docs = listOf(
            mapOf("body" to "the brown fox", "title" to "fox guide"),
            mapOf("body" to "the lazy dog", "title" to "dog guide"),
            mapOf("body" to "the fast rabbit", "title" to "rabbit notes"),
            mapOf("body" to "the search index", "title" to "search guide"),
            mapOf("body" to "quick search engine", "title" to "engine guide"),
        )

        val luceneDir = ByteBuffersDirectory()
        IndexWriter(luceneDir, IndexWriterConfig(LuceneWhitespaceAnalyzer())).use { w ->
            for (d in docs) {
                val doc = Document()
                for ((field, value) in d) {
                    doc.add(TextField(field, value, Field.Store.NO))
                }
                w.addDocument(doc)
            }
            w.commit()
        }

        val kuceneReader = buildKuceneReader(listOf(docs.subList(0, 3), docs.subList(3, docs.size)))

        DirectoryReader.open(luceneDir).use { lr ->
            kuceneReader.use { kr ->
                val lucenePerFieldWhitespace = object : LuceneAnalyzer(PER_FIELD_REUSE_STRATEGY) {
                    override fun createComponents(fieldName: String): TokenStreamComponents =
                        TokenStreamComponents(LuceneWhitespaceTokenizer())
                }
                val lAutoDefault = LuceneQueryAutoStopWordAnalyzer(lucenePerFieldWhitespace, lr)
                val kAutoDefault = QueryAutoStopWordAnalyzer(WhitespaceAnalyzer, kr)

                for (field in listOf("body", "title", "unknown")) {
                    assertEquals(
                        lAutoDefault.getStopWords(field).toSet(),
                        kAutoDefault.getStopWords(field).toSet(),
                        "stopwords mismatch for field=$field",
                    )
                    val query = "the fox guide search engine"
                    assertEquals(
                        drainLucene(lAutoDefault.tokenStream(field, query)),
                        fromKucene(kAutoDefault.tokenize(field, query)),
                        "tokenized output mismatch for field=$field",
                    )
                }

                val lAutoFixed = LuceneQueryAutoStopWordAnalyzer(LuceneWhitespaceAnalyzer(), lr, listOf("body"), 3)
                val kAutoFixed = QueryAutoStopWordAnalyzer(WhitespaceAnalyzer, kr, listOf("body"), 3)
                assertEquals(lAutoFixed.getStopWords("body").toSet(), kAutoFixed.getStopWords("body").toSet())
                assertEquals(lAutoFixed.getStopWords("title").toSet(), kAutoFixed.getStopWords("title").toSet())
                assertEquals(
                    drainLucene(lAutoFixed.tokenStream("body", "the brown search engine")),
                    fromKucene(kAutoFixed.tokenize("body", "the brown search engine")),
                )
            }
        }
    }
}
