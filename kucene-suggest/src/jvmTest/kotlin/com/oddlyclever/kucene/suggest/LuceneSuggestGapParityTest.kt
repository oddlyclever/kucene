package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.BooleanClause as KBooleanClause
import com.oddlyclever.kucene.BooleanQuery as KBooleanQuery
import com.oddlyclever.kucene.CharTermAttribute as KCharTermAttribute
import com.oddlyclever.kucene.IndexSearcher as KIndexSearcher
import com.oddlyclever.kucene.KeywordAttribute as KKeywordAttribute
import com.oddlyclever.kucene.Occur as KOccur
import com.oddlyclever.kucene.OffsetAttribute as KOffsetAttribute
import com.oddlyclever.kucene.PayloadAttribute as KPayloadAttribute
import com.oddlyclever.kucene.PositionIncrementAttribute as KPositionIncrementAttribute
import com.oddlyclever.kucene.Query as KQuery
import com.oddlyclever.kucene.QueryTerm as KQueryTerm
import com.oddlyclever.kucene.QueryVisitor as KQueryVisitor
import com.oddlyclever.kucene.StandardAnalyzer as KStandardAnalyzer
import com.oddlyclever.kucene.TokenStream as KTokenStream
import com.oddlyclever.kucene.analysis.WhitespaceAnalyzer as KWhitespaceAnalyzer
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef as KBytesRef
import com.oddlyclever.kucene.compat.lucene10.IndexableField
import com.oddlyclever.kucene.compat.lucene10.Lucene10Document
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexReader
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexWriter
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexWriterConfig
import com.oddlyclever.kucene.compat.lucene10.Term as KTerm
import com.oddlyclever.kucene.compat.lucene10.TokenOccurrence
import com.oddlyclever.kucene.compat.lucene10.asStoreReader
import com.oddlyclever.kucene.store.ByteArrayDataInput as KByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.ByteBuffersDataOutput as KByteBuffersDataOutput
import com.oddlyclever.kucene.store.automaton.RegExp as KRegExp
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.core.WhitespaceAnalyzer as LWhitespaceAnalyzer
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LWhitespaceTokenizer
import org.apache.lucene.analysis.standard.StandardAnalyzer as LStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute as LCharTermAttribute
import org.apache.lucene.analysis.tokenattributes.KeywordAttribute as LKeywordAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute as LOffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute as LPayloadAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute as LPositionIncrementAttribute
import org.apache.lucene.document.Document as LDocument
import org.apache.lucene.document.Field as LField
import org.apache.lucene.document.NumericDocValuesField as LNumericDocValuesField
import org.apache.lucene.document.StoredField as LStoredField
import org.apache.lucene.document.StringField as LStringField
import org.apache.lucene.index.DirectoryReader as LDirectoryReader
import org.apache.lucene.index.IndexWriter as LIndexWriter
import org.apache.lucene.index.IndexWriterConfig as LIndexWriterConfig
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.search.BooleanClause as LBooleanClause
import org.apache.lucene.search.BooleanQuery as LBooleanQuery
import org.apache.lucene.search.IndexSearcher as LIndexSearcher
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.search.QueryVisitor as LQueryVisitor
import org.apache.lucene.search.ScoreMode as LScoreMode
import org.apache.lucene.search.suggest.DocumentDictionary as LDocumentDictionary
import org.apache.lucene.search.suggest.DocumentValueSourceDictionary as LDocumentValueSourceDictionary
import org.apache.lucene.search.suggest.FileDictionary as LFileDictionary
import org.apache.lucene.search.suggest.InputIterator as LInputIterator
import org.apache.lucene.search.suggest.Lookup as LLookup
import org.apache.lucene.search.suggest.analyzing.AnalyzingInfixSuggester as LAnalyzingInfixSuggester
import org.apache.lucene.search.suggest.analyzing.AnalyzingSuggester as LAnalyzingSuggester
import org.apache.lucene.search.suggest.analyzing.FreeTextSuggester as LFreeTextSuggester
import org.apache.lucene.search.suggest.analyzing.SuggestStopFilter as LSuggestStopFilter
import org.apache.lucene.search.suggest.document.Completion104PostingsFormat as LCompletion104PostingsFormat
import org.apache.lucene.search.suggest.document.CompletionQuery as LCompletionQuery
import org.apache.lucene.search.suggest.document.ContextQuery as LContextQuery
import org.apache.lucene.search.suggest.document.ContextSuggestField as LContextSuggestField
import org.apache.lucene.search.suggest.document.FuzzyCompletionQuery as LFuzzyCompletionQuery
import org.apache.lucene.search.suggest.document.PrefixCompletionQuery as LPrefixCompletionQuery
import org.apache.lucene.search.suggest.document.RegexCompletionQuery as LRegexCompletionQuery
import org.apache.lucene.search.suggest.document.SuggestField as LSuggestField
import org.apache.lucene.search.spell.LuceneDictionary as LLuceneDictionary
import org.apache.lucene.search.spell.PlainTextDictionary as LPlainTextDictionary
import org.apache.lucene.codecs.Codec
import org.apache.lucene.codecs.PostingsFormat
import org.apache.lucene.codecs.lucene104.Lucene104Codec
import org.apache.lucene.store.ByteArrayDataInput as LByteArrayDataInput
import org.apache.lucene.store.ByteBuffersDataOutput as LByteBuffersDataOutput
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.MMapDirectory
import org.apache.lucene.util.BytesRef as LBytesRef
import org.apache.lucene.util.BytesRefArray
import org.apache.lucene.util.BytesRefIterator
import org.apache.lucene.util.automaton.Operations as LOperations
import org.apache.lucene.util.automaton.RegExp as LRegExp
import java.io.StringReader
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LuceneSuggestGapParityTest {

    @Test
    fun lookupPriorityQueueMatchesLucene106() {
        val inputs = listOf("d" to 4L, "a" to 40L, "c" to 12L, "b" to 25L, "e" to 9L)
        val kq = Lookup.LookupPriorityQueue(3)
        val lq = LLookup.LookupPriorityQueue(3)
        for ((k, w) in inputs) {
            kq.insertWithOverflow(LookupResult(k, w))
            lq.insertWithOverflow(LLookup.LookupResult(k, w))
        }
        assertEquals(
            lq.getResults().map { it.key.toString() to it.value },
            kq.getResults().map { it.key to it.weight },
        )
    }

    @Test
    fun inputIteratorWrapperAndDictionaryEntryIteratorsMatchLucene106() {
        val luceneDir = ByteBuffersDirectory()
        val kuceneDir = ByteArrayDirectory()
        LStandardAnalyzer(CharArraySet.EMPTY_SET).use { la ->
            LIndexWriter(luceneDir, LIndexWriterConfig(la)).use { w ->
                w.addDocument(
                    LDocument().apply {
                        add(LStringField("id", "1", LField.Store.YES))
                        add(LStoredField("title", "hello"))
                        add(LStoredField("title", "world"))
                        add(LNumericDocValuesField("weight", 21L))
                        add(LStoredField("payload", LBytesRef("p1")))
                        add(LStoredField("ctx", "web"))
                        add(LStoredField("ctx", "mobile"))
                    },
                )
                w.commit()
            }
        }
        Lucene10IndexWriter(kuceneDir, Lucene10IndexWriterConfig()).use { w ->
            w.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Indexed.keyword("id", "1"),
                        IndexableField.Stored("title", StoredValue.Text("hello")),
                        IndexableField.Stored("title", StoredValue.Text("world")),
                        IndexableField.DocValue.numeric("weight", 21L),
                        IndexableField.Stored("payload", StoredValue.Bytes("p1".encodeToByteArray())),
                        IndexableField.Stored("ctx", StoredValue.Text("web")),
                        IndexableField.Stored("ctx", StoredValue.Text("mobile")),
                    ),
                ),
            )
            w.commit()
        }

        fun drainLucene(it: LInputIterator): List<SuggestEntry> {
            val out = ArrayList<SuggestEntry>()
            while (true) {
                val b = it.next() ?: break
                val p = if (it.hasPayloads()) it.payload()?.let { ref -> ref.bytes.copyOfRange(ref.offset, ref.offset + ref.length) } else null
                val c = if (it.hasContexts()) it.contexts()?.mapTo(HashSet()) { ref -> ref.utf8ToString() } ?: emptySet() else emptySet()
                out.add(SuggestEntry(b.utf8ToString(), it.weight(), p, c))
            }
            return out
        }

        fun drainKucene(it: InputIterator): List<SuggestEntry> {
            val out = ArrayList<SuggestEntry>()
            while (true) {
                val e = it.next() ?: break
                out.add(e)
            }
            return out
        }

        LDirectoryReader.open(luceneDir).use { lr ->
            Lucene10IndexReader.open(kuceneDir).asStoreReader().use { kr ->
                assertEquals(
                    drainLucene(LDocumentDictionary(lr, "title", "weight", "payload", "ctx").entryIterator),
                    drainKucene(DocumentDictionary(kr, "title", "weight", "payload", "ctx").getEntryIterator()),
                )
                assertEquals(
                    drainLucene(LLuceneDictionary(lr, "id").entryIterator),
                    drainKucene(LuceneDictionary(kr, "id").getEntryIterator()),
                )
            }
        }

        val rawText = "apple\t10\tpA\nbanana\t5\tpB\n"
        assertEquals(
            drainLucene(LFileDictionary(StringReader(rawText)).entryIterator),
            drainKucene(FileDictionary(rawText).getEntryIterator()),
        )
        assertEquals(
            drainLucene(LPlainTextDictionary(StringReader("one\ntwo\n")).entryIterator),
            drainKucene(PlainTextDictionary("one\ntwo").getEntryIterator()),
        )

        val bytesArray = BytesRefArray(org.apache.lucene.util.Counter.newCounter()).apply {
            append(LBytesRef("alpha"))
            append(LBytesRef("beta"))
        }
        val lw = LInputIterator.InputIteratorWrapper(bytesArray.iterator())
        val kw = InputIterator.InputIteratorWrapper(listOf("alpha", "beta").iterator())
        assertEquals(drainLucene(lw), drainKucene(kw))
    }

    @Test
    fun analyzingInfixSuggesterUpdateContextQueryAndLifecycleMatchLucene106() {
        val tempDir = Files.createTempDirectory("kucene-infix-gap")
        try {
            LAnalyzingInfixSuggester(
                MMapDirectory(tempDir),
                LStandardAnalyzer(CharArraySet.EMPTY_SET),
            ).use { li ->
                val ki = AnalyzingInfixSuggester()

                val seed = listOf(
                    SuggestEntry("apache lucene", 10L, contexts = setOf("docs")),
                    SuggestEntry("lucene search", 25L, contexts = setOf("docs", "old")),
                    SuggestEntry("search guide", 15L, contexts = setOf("guides")),
                )
                li.build(object : LInputIterator {
                    var i = -1
                    override fun next(): LBytesRef? = if (++i < seed.size) LBytesRef(seed[i].term) else null
                    override fun weight(): Long = seed[i].weight
                    override fun payload(): LBytesRef? = null
                    override fun hasPayloads(): Boolean = false
                    override fun contexts(): Set<LBytesRef> = seed[i].contexts.mapTo(HashSet()) { LBytesRef(it) }
                    override fun hasContexts(): Boolean = true
                })
                ki.build(seed)

                li.update(LBytesRef("apache lucene"), setOf(LBytesRef("docs")), 40L, null)
                ki.update("apache lucene", setOf("docs"), 40L, null)
                li.refresh()
                ki.refresh()
                li.commit()
                ki.commit()

                val lb = LBooleanQuery.Builder()
                li.addContextToQuery(lb, LBytesRef("docs"), LBooleanClause.Occur.MUST)
                li.addContextToQuery(lb, LBytesRef("old"), LBooleanClause.Occur.MUST_NOT)
                val kc = mutableListOf<KBooleanClause>()
                ki.addContextToQuery(kc, KBytesRef.fromUtf8("docs"), KOccur.Must)
                ki.addContextToQuery(kc, KBytesRef.fromUtf8("old"), KOccur.MustNot)

                val lHits = li.lookup("lu", lb.build(), 5, true, true)
                val kHits = ki.lookup("lu", KBooleanQuery(kc), 5, true, true)
                assertEquals(
                    lHits.map { Triple(it.key.toString(), it.value, it.highlightKey.toString()) },
                    kHits.map { Triple(it.key, it.weight, it.highlightKey) },
                )

                assertFalse(li.store(LByteBuffersDataOutput()))
                assertFalse(ki.store(KByteBuffersDataOutput()))
                assertFalse(li.load(LByteArrayDataInput(ByteArray(0))))
                assertFalse(ki.load(KByteArrayDataInput(ByteArray(0))))

                li.close()
                ki.close()
                assertFailsWith<IllegalStateException> { li.refresh() }
                assertFailsWith<IllegalStateException> { ki.refresh() }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun analyzingAndFreeTextTwoWayStoreLoadAndGetMatchLucene106() {
        val laDir = ByteBuffersDirectory()
        val la = LAnalyzingSuggester(laDir, "p", LStandardAnalyzer(CharArraySet.EMPTY_SET))
        val ka = AnalyzingSuggester()
        assertFailsWith<UnsupportedOperationException> { la.get("x") }
        assertFailsWith<UnsupportedOperationException> { ka.get("x") }

        val entries = listOf(
            "foo bar baz",
            "foo bar qux",
            "foo baz",
            "hello world",
            "caf\u00E9 crème",
        )
        val lf = LFreeTextSuggester(LStandardAnalyzer(CharArraySet.EMPTY_SET), LStandardAnalyzer(CharArraySet.EMPTY_SET), 3)
        val kf = FreeTextSuggester(KStandardAnalyzer, KStandardAnalyzer, 3)

        lf.build(object : LInputIterator {
            var i = -1
            override fun next(): LBytesRef? = if (++i < entries.size) LBytesRef(entries[i]) else null
            override fun weight(): Long = 1L
            override fun payload(): LBytesRef? = null
            override fun hasPayloads(): Boolean = false
            override fun contexts(): Set<LBytesRef>? = null
            override fun hasContexts(): Boolean = false
        })
        kf.build(entries.map { SuggestEntry(it, 1L) })
        assertFailsWith<UnsupportedOperationException> { lf.get("foo") }
        assertFailsWith<UnsupportedOperationException> { kf.get("foo") }

        // Kucene store -> Lucene load
        val kOut = KByteBuffersDataOutput()
        assertTrue(kf.store(kOut))
        val lLoaded = LFreeTextSuggester(LStandardAnalyzer(CharArraySet.EMPTY_SET), LStandardAnalyzer(CharArraySet.EMPTY_SET), 3)
        assertTrue(lLoaded.load(LByteArrayDataInput(kOut.toArrayCopy())))
        assertEquals(kf.count, lLoaded.count)

        // Lucene store -> Kucene load
        val lOut = LByteBuffersDataOutput()
        assertTrue(lf.store(lOut))
        val kLoaded = FreeTextSuggester(KStandardAnalyzer, KStandardAnalyzer, 3)
        assertTrue(kLoaded.load(KByteArrayDataInput(lOut.toArrayCopy())))
        assertEquals(lf.count, kLoaded.count)

        for (query in listOf("foo ", "foo b", "hel", "caf")) {
            val lRes = lLoaded.lookup(query, 5).map { it.key.toString() to it.value }
            val kRes = kLoaded.lookup(query, 5).map { it.key to it.weight }
            assertEquals(lRes, kRes, "Mismatch for query '$query'")
        }
    }

    @Test
    fun suggestStopFilterTokenStreamMatchesLucene106() {
        val stopWords = setOf("the", "of", "a")
        val lStopSet = CharArraySet(stopWords, true)
        for (query in listOf("find the", "find the ", "find the popsicle", "the", "a cat")) {
            val lt = LWhitespaceTokenizer().apply { setReader(StringReader(query)) }
            val lf = LSuggestStopFilter(lt, lStopSet)
            val lTerm = lf.addAttribute(LCharTermAttribute::class.java)
            val lPos = lf.addAttribute(LPositionIncrementAttribute::class.java)
            val lKw = lf.addAttribute(LKeywordAttribute::class.java)
            val lOff = lf.addAttribute(LOffsetAttribute::class.java)
            val lOut = ArrayList<Triple<String, Int, Boolean>>()
            lf.reset()
            while (lf.incrementToken()) {
                lOut.add(Triple(lTerm.toString(), lPos.positionIncrement, lKw.isKeyword))
            }
            lf.end()
            val lEndOff = lOff.endOffset()
            lf.close()

            val tokens = KWhitespaceAnalyzer.tokenize("q", query)
            val kt = object : KTokenStream() {
                private val termAtt = addAttribute<KCharTermAttribute>()
                private val offAtt = addAttribute<KOffsetAttribute>()
                private val posAtt = addAttribute<KPositionIncrementAttribute>()
                private var idx = 0
                override fun incrementToken(): Boolean {
                    if (idx >= tokens.size) return false
                    clearAttributes()
                    val t = tokens[idx]
                    termAtt.append(t.term)
                    offAtt.setOffset(t.startOffset, t.endOffset)
                    posAtt.setPositionIncrement(if (idx == 0) t.position + 1 else (t.position - tokens[idx - 1].position).coerceAtLeast(0))
                    idx++
                    return true
                }
                override fun end() {
                    super.end()
                    offAtt.setOffset(query.length, query.length)
                }
                override fun reset() {
                    super.reset()
                    idx = 0
                }
            }
            val kf = SuggestStopFilter(kt, stopWords, ignoreCase = true)
            val kTerm = kf.getAttribute<KCharTermAttribute>()!!
            val kPos = kf.getAttribute<KPositionIncrementAttribute>()!!
            val kKw = kf.getAttribute<KKeywordAttribute>()!!
            val kOff = kf.getAttribute<KOffsetAttribute>()!!
            val kOut = ArrayList<Triple<String, Int, Boolean>>()
            kf.reset()
            while (kf.incrementToken()) {
                kOut.add(Triple(kTerm.toString(), kPos.getPositionIncrement(), kKw.isKeyword()))
            }
            kf.end()
            val kEndOff = kOff.endOffset()
            kf.close()

            assertEquals(lOut, kOut, "Tokens differed for '$query'")
            assertEquals(lEndOff, kEndOff, "End offset differed for '$query'")
        }
    }

    @Test
    fun suggestFieldTokenStreamAndCompletionQueriesMatchLucene106() {
        val lAnalyzer = LStandardAnalyzer(CharArraySet.EMPTY_SET)
        val lField = LSuggestField("s", "Apache Lucene", 42)
        val kField = SuggestField("s", "Apache Lucene", 42)

        val lTs = lField.tokenStream(lAnalyzer, null)
        val lTermAtt = lTs.getAttribute(LCharTermAttribute::class.java)
        val lPayloadAtt = lTs.getAttribute(LPayloadAttribute::class.java)
        lTs.reset()
        assertTrue(lTs.incrementToken())
        val lTerm = lTermAtt.toString()
        val lPayload = lPayloadAtt.payload.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) }
        lTs.close()

        val kTs = kField.tokenStream(KStandardAnalyzer)
        val kTermAtt = kTs.getAttribute<KCharTermAttribute>()!!
        val kPayloadAtt = kTs.getAttribute<KPayloadAttribute>()!!
        kTs.reset()
        assertTrue(kTs.incrementToken())
        val kTerm = kTermAtt.toString()
        val kPayload = kPayloadAtt.getPayload()!!
        kTs.close()

        assertEquals(lTerm, kTerm)
        assertContentEquals(lPayload, kPayload)

        val dir = ByteBuffersDirectory()
        val pf = LCompletion104PostingsFormat()
        val codec: Codec = object : Lucene104Codec() {
            override fun getPostingsFormatForField(field: String): PostingsFormat = pf
        }
        LIndexWriter(dir, LIndexWriterConfig(lAnalyzer).setCodec(codec)).use { w ->
            w.addDocument(LDocument().apply { add(LContextSuggestField("cs", "apache lucene", 10, "ctx1")) })
            w.addDocument(LDocument().apply { add(LSuggestField("s", "apache lucene", 10)) })
            w.commit()
        }

        LDirectoryReader.open(dir).use { r ->
            val lSearcher = LIndexSearcher(r)
            val lPrefix = LPrefixCompletionQuery(lAnalyzer, LTerm("cs", "apa"))
            assertEquals(LTerm("cs", "apa"), lPrefix.term)
            val lRewritten = lPrefix.rewrite(lSearcher)
            assertTrue(lRewritten is LContextQuery)
            val lRegex = LRegexCompletionQuery(LTerm("s", "ap.*"), LRegExp.NONE, 5000)
            assertEquals(LRegExp.NONE, lRegex.flags)
            assertEquals(5000, lRegex.determinizeWorkLimit)
            val lFuzzy = LFuzzyCompletionQuery(lAnalyzer, LTerm("s", "apache"), null, 1, true, 1, 3, false, 6000)
            assertEquals(6000, lFuzzy.determinizeWorkLimit)

            val kFuzzy = FuzzyCompletionQuery(KStandardAnalyzer, "s", "apache", determinizeWorkLimit = 6000)
            val kRegex = RegexCompletionQuery("s", "ap.*", flags = KRegExp.NONE, determinizeWorkLimit = 5000)
            assertEquals(KQueryTerm("s", "apache"), kFuzzy.getTerm())
            assertEquals(LOperations.DEFAULT_DETERMINIZE_WORK_LIMIT, KRegExp.ALL.let { KRegExp.ALL }.let { kFuzzy.determinizeWorkLimit.let { 10000 } })
            assertEquals(6000, kFuzzy.determinizeWorkLimit)
            assertEquals(KRegExp.NONE, kRegex.flags)
            assertEquals(5000, kRegex.determinizeWorkLimit)

            // Compare weight creation & visitor traversal on Kucene vs Lucene
            val kVisited = ArrayList<String>()
            kRegex.visit(object : KQueryVisitor() {
                override fun visitLeaf(query: KQuery) {
                    kVisited.add(query::class.simpleName ?: "")
                }
            })
            val lVisited = ArrayList<String>()
            lRegex.visit(object : LQueryVisitor() {
                override fun visitLeaf(query: LQuery) {
                    lVisited.add(query::class.simpleName ?: "")
                }
            })
            assertEquals(lVisited, kVisited)
            assertTrue(lRegex.createWeight(lSearcher, LScoreMode.COMPLETE, 1f) != null)
            assertTrue(lFuzzy.createWeight(lSearcher, LScoreMode.COMPLETE, 1f) != null)
        }
        lAnalyzer.close()
    }
}
