package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.analysis.WhitespaceAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.core.WhitespaceAnalyzer as LuceneWhitespaceAnalyzer
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.codecs.Codec
import org.apache.lucene.codecs.PostingsFormat
import org.apache.lucene.codecs.lucene104.Lucene104Codec
import org.apache.lucene.document.Document
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.LeafReaderContext
import org.apache.lucene.index.Term
import org.apache.lucene.search.suggest.BitsProducer
import org.apache.lucene.search.suggest.BufferedInputIterator as LuceneBufferedInputIterator
import org.apache.lucene.search.suggest.InputIterator
import org.apache.lucene.search.suggest.SortedInputIterator as LuceneSortedInputIterator
import org.apache.lucene.search.suggest.analyzing.SuggestStopFilter as LuceneSuggestStopFilter
import org.apache.lucene.search.suggest.document.Completion104PostingsFormat
import org.apache.lucene.search.suggest.document.CompletionAnalyzer as LuceneCompletionAnalyzer
import org.apache.lucene.search.suggest.document.ContextQuery as LuceneContextQuery
import org.apache.lucene.search.suggest.document.ContextSuggestField as LuceneContextSuggestField
import org.apache.lucene.search.suggest.document.FuzzyCompletionQuery as LuceneFuzzyCompletionQuery
import org.apache.lucene.search.suggest.document.PrefixCompletionQuery as LucenePrefixCompletionQuery
import org.apache.lucene.search.suggest.document.RegexCompletionQuery as LuceneRegexCompletionQuery
import org.apache.lucene.search.suggest.document.SuggestField as LuceneSuggestField
import org.apache.lucene.search.suggest.document.SuggestIndexSearcher as LuceneSuggestIndexSearcher
import org.apache.lucene.search.suggest.document.TopSuggestDocs as LuceneTopSuggestDocs
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.Bits
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneDocumentSuggesterAndIteratorsParityTest {

    private data class DocSpec(
        val key: String,
        val weight: Int,
        val contexts: List<String>? = null,
    )

    private data class NormalizedHit(
        val key: String,
        val context: String?,
        val score: Float,
    )

    private fun completionCodecFor(fieldName: String): Codec {
        val pf = Completion104PostingsFormat()
        return object : Lucene104Codec() {
            override fun getPostingsFormatForField(field: String): PostingsFormat =
                if (field == fieldName) pf else super.getPostingsFormatForField(field)
        }
    }

    private fun luceneInputIterator(entries: List<SuggestEntry>): InputIterator {
        val hasPayloads = entries.any { it.payload != null }
        val hasContexts = entries.any { it.contexts.isNotEmpty() }
        return object : InputIterator {
            private var idx = -1
            override fun next(): BytesRef? {
                idx++
                return if (idx < entries.size) BytesRef(entries[idx].term) else null
            }

            override fun weight(): Long = entries[idx].weight

            override fun payload(): BytesRef? {
                if (!hasPayloads) return null
                val p = entries[idx].payload
                return if (p != null) BytesRef(p) else BytesRef()
            }

            override fun hasPayloads(): Boolean = hasPayloads

            override fun contexts(): Set<BytesRef>? =
                if (hasContexts) entries[idx].contexts.mapTo(HashSet()) { BytesRef(it) } else null

            override fun hasContexts(): Boolean = hasContexts
        }
    }

    private fun drainLuceneIterator(it: InputIterator): List<Triple<String, Long, String?>> {
        val out = ArrayList<Triple<String, Long, String?>>()
        while (true) {
            val bytes = it.next() ?: break
            val payload = if (it.hasPayloads()) it.payload()?.utf8ToString() else null
            out.add(Triple(bytes.utf8ToString(), it.weight(), payload))
        }
        return out
    }

    @Test
    fun bufferedAndSortedIteratorsMatchLucene106() {
        val entries = listOf(
            SuggestEntry("delta", 4L, payload = "d4".encodeToByteArray(), contexts = setOf("c1")),
            SuggestEntry("alpha", 9L, payload = "a9".encodeToByteArray(), contexts = setOf("c2")),
            SuggestEntry("delta", 1L, payload = "d1".encodeToByteArray(), contexts = setOf("c3")),
            SuggestEntry("beta", 3L, payload = "b3".encodeToByteArray()),
        )

        val lBuf = LuceneBufferedInputIterator(luceneInputIterator(entries))
        val kBuf = BufferedInputIterator(entries)
        assertEquals(lBuf.hasPayloads(), kBuf.hasPayloads)
        assertEquals(lBuf.hasContexts(), kBuf.hasContexts)
        assertEquals(
            drainLuceneIterator(lBuf),
            kBuf.map { Triple(it.term, it.weight, it.payload?.decodeToString()) },
        )

        ByteBuffersDirectory().use { tempDir ->
            val lSorted = LuceneSortedInputIterator(tempDir, "sort", luceneInputIterator(entries))
            val kSorted = SortedInputIterator(entries)
            assertEquals(
                drainLuceneIterator(lSorted),
                kSorted.map { Triple(it.term, it.weight, it.payload?.decodeToString()) },
            )
        }
    }

    @Test
    fun suggestStopFilterMatchesLucene106() {
        val stopWords = setOf("the", "and", "of")
        val luceneStops = CharArraySet(stopWords, false)
        val kAnalyzer = SuggestStopAnalyzer(WhitespaceAnalyzer, stopWords, ignoreCase = false)

        val queries = listOf(
            "find the",
            "find the ",
            "find the popsicle",
            "the quick and the",
            "and",
            "and ",
        )
        for (q in queries) {
            val src = LuceneWhitespaceTokenizer().apply { setReader(q.reader()) }
            val ts = LuceneSuggestStopFilter(src, luceneStops)
            val termAtt = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAtt = ts.addAttribute(PositionIncrementAttribute::class.java)
            val offAtt = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var pos = -1
            val expected = ArrayList<Triple<String, Int, Pair<Int, Int>>>()
            while (ts.incrementToken()) {
                pos += posIncAtt.positionIncrement
                expected.add(Triple(termAtt.toString(), pos, offAtt.startOffset() to offAtt.endOffset()))
            }
            ts.end()
            ts.close()

            val actual = kAnalyzer.tokenize("s", q).map {
                Triple(it.term, it.position, it.startOffset to it.endOffset)
            }
            assertEquals(expected, actual, "mismatch for query='$q'")
        }
    }

    @Test
    fun documentSuggesterQueriesAndContextsMatchLucene106() {
        val field = "suggest"
        val corpus = listOf(
            DocSpec("suggest field", 10, listOf("docs", "api")),
            DocSpec("suggester engine", 20, listOf("core")),
            DocSpec("suggestive api", 6, listOf("api")),
            DocSpec("suggest field", 3, listOf("docs")),
            DocSpec("search index", 12, listOf("core")),
        )

        val luceneAnalyzer = LuceneCompletionAnalyzer(LuceneStandardAnalyzer())
        val kuceneAnalyzer = CompletionAnalyzer(StandardAnalyzer)

        val luceneDir = ByteBuffersDirectory()
        IndexWriter(
            luceneDir,
            IndexWriterConfig(luceneAnalyzer).setCodec(completionCodecFor(field)),
        ).use { writer ->
            for (spec in corpus) {
                val doc = Document()
                val ctxs = spec.contexts
                if (ctxs != null) {
                    doc.add(LuceneContextSuggestField(field, spec.key, spec.weight, *ctxs.toTypedArray()))
                } else {
                    doc.add(LuceneSuggestField(field, spec.key, spec.weight))
                }
                writer.addDocument(doc)
            }
            writer.commit()
        }

        val kSearcher = SuggestIndexSearcher(kuceneAnalyzer)
        for (spec in corpus) {
            val ctxs = spec.contexts
            if (ctxs != null) {
                kSearcher.addDocument(ContextSuggestField(field, spec.key, spec.weight, ctxs))
            } else {
                kSearcher.addDocument(SuggestField(field, spec.key, spec.weight))
            }
        }

        fun normalizeLucene(res: LuceneTopSuggestDocs): List<NormalizedHit> =
            res.scoreLookupDocs().map { NormalizedHit(it.key.toString(), it.context?.toString(), it.score) }

        fun normalizeKucene(res: TopSuggestDocs): List<NormalizedHit> =
            res.scoreLookupDocs.map { NormalizedHit(it.key, it.context, it.score) }

        DirectoryReader.open(luceneDir).use { reader ->
            val lSearcher = LuceneSuggestIndexSearcher(reader)

            // 1. ContextQuery with exact + prefix boosts + addAllContexts + skipDuplicates
            for (skipDup in listOf(false, true)) {
                val lCtx = LuceneContextQuery(LucenePrefixCompletionQuery(luceneAnalyzer, Term(field, "suggest"))).apply {
                    addContext("docs", 3f, true)
                    addContext("c", 2f, false)
                    addAllContexts()
                }
                val kCtx = ContextQuery(PrefixCompletionQuery(kuceneAnalyzer, field, "suggest"))
                    .addContext("docs", 3f, true)
                    .addContext("c", 2f, false)
                    .addAllContexts()

                val lHits = normalizeLucene(lSearcher.suggest(lCtx, 10, skipDup))
                val kHits = normalizeKucene(kSearcher.suggest(kCtx, 10, skipDup))
                assertEquals(lHits, kHits, "ContextQuery skipDuplicates=$skipDup")
            }

            // 2. ContextQuery with RegexCompletionQuery
            val lRegex = LuceneContextQuery(LuceneRegexCompletionQuery(Term(field, "sug.*ter"))).apply {
                addAllContexts()
            }
            val kRegex = ContextQuery(RegexCompletionQuery(field, "sug.*ter")).addAllContexts()
            assertEquals(
                normalizeLucene(lSearcher.suggest(lRegex, 5, true)),
                normalizeKucene(kSearcher.suggest(kRegex, 5, true)),
            )

            // 3. ContextQuery with FuzzyCompletionQuery (transposition typo "suggset")
            val lFuzzy = LuceneContextQuery(LuceneFuzzyCompletionQuery(luceneAnalyzer, Term(field, "suggset"))).apply {
                addContext("docs", 1f, true)
                addAllContexts()
            }
            val kFuzzy = ContextQuery(FuzzyCompletionQuery(kuceneAnalyzer, field, "suggset"))
                .addContext("docs", 1f, true)
                .addAllContexts()
            val lFuzzyHits = normalizeLucene(lSearcher.suggest(lFuzzy, 10, true))
            val kFuzzyHits = normalizeKucene(kSearcher.suggest(kFuzzy, 10, true))
            assertEquals(lFuzzyHits.map { it.key }, kFuzzyHits.map { it.key })
            assertEquals(lFuzzyHits.map { it.context }, kFuzzyHits.map { it.context })

            // 4. BitsProducer filter excluding doc 1 ("suggester engine")
            val skipDoc1 = object : BitsProducer() {
                override fun getBits(context: LeafReaderContext): Bits = object : Bits {
                    override fun get(index: Int): Boolean = (context.docBase + index) != 1
                    override fun length(): Int = context.reader().maxDoc()
                }
            }
            val lFiltered = LuceneContextQuery(
                LucenePrefixCompletionQuery(luceneAnalyzer, Term(field, "sug"), skipDoc1),
            ).apply {
                addAllContexts()
            }
            val kFiltered = ContextQuery(
                PrefixCompletionQuery(kuceneAnalyzer, field, "sug", filter = { it != 1 }),
            ).addAllContexts()
            assertEquals(
                normalizeLucene(lSearcher.suggest(lFiltered, 10, true)),
                normalizeKucene(kSearcher.suggest(kFiltered, 10, true)),
            )
        }
    }
}
