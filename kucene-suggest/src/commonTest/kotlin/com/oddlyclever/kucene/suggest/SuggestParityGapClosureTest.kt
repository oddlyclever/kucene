package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.KeywordAttribute
import com.oddlyclever.kucene.NumericDocValuesField
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.OffsetAttribute
import com.oddlyclever.kucene.PayloadAttribute
import com.oddlyclever.kucene.PositionIncrementAttribute
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryTerm
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.TokenStream
import com.oddlyclever.kucene.analysis.WhitespaceAnalyzer
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.automaton.RegExp
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SuggestParityGapClosureTest {

    @Test
    fun lookupPriorityQueueMaintainsTopResultsDescending() {
        val queue = Lookup.LookupPriorityQueue(3)
        queue.insertWithOverflow(LookupResult("low", 5L))
        queue.insertWithOverflow(LookupResult("mid", 20L))
        queue.insertWithOverflow(LookupResult("dropped", 2L))
        queue.insertWithOverflow(LookupResult("high", 50L))
        queue.insertWithOverflow(LookupResult("higher", 35L))

        val results = queue.getResults()
        assertEquals(3, results.size)
        assertEquals(listOf("high" to 50L, "higher" to 35L, "mid" to 20L), results.map { it.key to it.weight })
    }

    @Test
    fun inputIteratorWrapperAndDictionaryEntryIteratorsWorkCleanly() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StoredField("s", "alpha"),
                StoredField("s", "beta"),
                NumericDocValuesField("w", 12L),
                StoredField("p", "p0"),
                StoredField("c", "ctxA"),
                StoredField("c", "ctxB"),
                TextField("body", "lucene kucene search", stored = true),
            ),
        )
        index.addDocument(
            Document.of(
                StoredField("s", "gamma"),
                NumericDocValuesField("w", 30L),
                TextField("body", "search engine", stored = true),
            ),
        )

        index.asReader().use { reader ->
            val docDict = object : DocumentDictionary(reader, "s", "w", "p", "c") {
                fun createIter(): InputIterator = DocumentInputIterator(hasPayloads = true, hasContexts = true)
            }
            val iter = docDict.createIter()
            assertTrue(iter.hasPayloads)
            assertTrue(iter.hasContexts)
            val collected = ArrayList<SuggestEntry>()
            while (true) {
                val e = iter.next() ?: break
                assertEquals(e.weight, iter.weight())
                assertContentEquals(e.payload, iter.payload())
                assertEquals(e.contexts, iter.contexts())
                collected.add(e)
            }
            assertEquals(listOf("alpha" to 12L, "beta" to 12L, "gamma" to 30L), collected.map { it.term to it.weight })
            assertEquals(setOf("ctxA", "ctxB"), collected[0].contexts)
            assertContentEquals(ByteArray(0), collected[2].payload)

            val luceneDictIter = LuceneDictionary(reader, "body").getEntryIterator()
            assertFalse(luceneDictIter.hasPayloads)
            assertFalse(luceneDictIter.hasContexts)
            val terms = generateSequence { luceneDictIter.next()?.term }.toList()
            assertEquals(listOf("engine", "kucene", "lucene", "search"), terms)

            val termsEnum = reader.leaves().first().reader.terms("body")!!.iterator()
            val wrappedEnum = InputIterator.InputIteratorWrapper(termsEnum)
            val wrappedTerms = generateSequence { wrappedEnum.next() }.toList()
            assertTrue(wrappedTerms.all { it.weight == 1L && it.payload == null && it.contexts.isEmpty() })
            assertEquals(listOf("engine", "kucene", "lucene", "search"), wrappedTerms.map { it.term })

            val bytesIter = listOf(BytesRef.fromUtf8("one"), BytesRef.fromUtf8("two")).iterator()
            val wrappedBytes = InputIterator.InputIteratorWrapper {
                if (bytesIter.hasNext()) bytesIter.next() else null
            }
            assertEquals(1L, wrappedBytes.weight())
            assertNull(wrappedBytes.payload())
            assertEquals(emptySet(), wrappedBytes.contexts())
            assertEquals("one", wrappedBytes.next()?.term)
            assertEquals("two", wrappedBytes.next()?.term)
            assertNull(wrappedBytes.next())

            val dvsIter = DocumentValueSourceDictionary(
                reader,
                "s",
                DoubleValuesSource.fromLongField("w"),
                payloadField = "p",
                contextsField = "c",
            ).getEntryIterator()
            assertTrue(dvsIter.hasPayloads)
            assertTrue(dvsIter.hasContexts)
            assertEquals(listOf("alpha", "beta", "gamma"), dvsIter.map { it.term })
        }

        val fileIter = FileDictionary("foo\t7\tpay\nbar\t3\n").getEntryIterator()
        assertTrue(fileIter.hasPayloads)
        assertEquals(listOf("foo", "bar"), fileIter.map { it.term })

        val plainIter = PlainTextDictionary("x\ny").getEntryIterator()
        assertFalse(plainIter.hasPayloads)
        assertEquals(listOf("x", "y"), plainIter.map { it.term })
    }

    @Test
    fun analyzingInfixSuggesterLifecycleUpdateAndContextQueryWork() {
        val suggester = AnalyzingInfixSuggester()
        assertFailsWith<IllegalStateException> { suggester.refresh() }
        assertFailsWith<IllegalStateException> { suggester.commit() }

        suggester.build(
            listOf(
                SuggestEntry("alpha search", 10L, contexts = setOf("docs", "core")),
                SuggestEntry("beta search", 20L, contexts = setOf("docs", "legacy")),
                SuggestEntry("gamma guide", 30L, contexts = setOf("guides")),
            ),
        )
        assertEquals(3L, suggester.count)

        suggester.update(SuggestEntry("alpha search", 50L, payload = byteArrayOf(7), contexts = setOf("docs")))
        assertEquals(3L, suggester.count)
        assertEquals(50L, suggester.lookup("alpha", 5).single().weight)

        val clauses = mutableListOf<BooleanClause>()
        suggester.addContextToQuery(clauses, "docs", Occur.Must)
        suggester.addContextToQuery(clauses, BytesRef.fromUtf8("legacy"), Occur.MustNot)
        val filterQuery = BooleanQuery(clauses)
        val filtered = suggester.lookup("sea", filterQuery, 5, allTermsRequired = true, doHighlight = true)
        assertEquals(listOf("alpha search"), filtered.map { it.key })

        // All MUST_NOT context query preserves text match and excludes offending context.
        val excludeOnly = suggester.addContextToQuery(BooleanQuery(emptyList()), "docs", Occur.MustNot)
        assertEquals(emptyList<String>(), suggester.lookup("", excludeOnly, 5).map { it.key })
        val excludeWithQuery = suggester.lookup("g", excludeOnly, 5)
        assertEquals(listOf("gamma guide"), excludeWithQuery.map { it.key })

        suggester.refresh()
        suggester.commit()
        val out = ByteBuffersDataOutput()
        assertFalse(suggester.store(out))
        assertFalse(suggester.load(ByteArrayDataInput(ByteArray(0))))

        suggester.close()
        assertEquals(0L, suggester.count)
        assertFailsWith<IllegalStateException> { suggester.refresh() }
        assertFailsWith<IllegalStateException> { suggester.commit() }
        assertFailsWith<IllegalStateException> { suggester.lookup("alpha", 5) }
    }

    @Test
    fun analyzingAndFreeTextStoreLoadAndGetParity() {
        val analyzing = AnalyzingSuggester().apply {
            build(listOf(SuggestEntry("hello", 5L)))
        }
        assertFailsWith<UnsupportedOperationException> { analyzing.get("hello") }

        val ft = FreeTextSuggester(StandardAnalyzer, StandardAnalyzer, grams = 3)
        assertFalse(ft.store(ByteBuffersDataOutput()))
        ft.build(
            listOf(
                SuggestEntry("foo bar baz", 1L),
                SuggestEntry("foo bar qux", 1L),
                SuggestEntry("foo baz", 1L),
                SuggestEntry("caf\u00E9 crème", 1L),
            ),
        )
        assertFailsWith<UnsupportedOperationException> { ft.get("foo") }

        val out = ByteBuffersDataOutput()
        assertTrue(ft.store(out))
        val reloaded = FreeTextSuggester(StandardAnalyzer, StandardAnalyzer, grams = 3)
        assertTrue(reloaded.load(ByteArrayDataInput(out.toArrayCopy())))
        assertEquals(ft.count, reloaded.count)
        assertEquals(ft.lookup("foo ", 5), reloaded.lookup("foo ", 5))
        assertEquals(ft.lookup("foo b", 5), reloaded.lookup("foo b", 5))
        assertEquals(ft.lookup("caf", 5), reloaded.lookup("caf", 5))

        val wrongGrams = FreeTextSuggester(StandardAnalyzer, StandardAnalyzer, grams = 2)
        assertFailsWith<IllegalStateException> { wrongGrams.load(ByteArrayDataInput(out.toArrayCopy())) }

        val wrongSep = FreeTextSuggester(StandardAnalyzer, StandardAnalyzer, grams = 3, separator = 0x1F)
        assertFailsWith<IllegalStateException> { wrongSep.load(ByteArrayDataInput(out.toArrayCopy())) }
    }

    @Test
    fun suggestStopFilterTokenStreamPreservesTrailingStopwordAndOffsets() {
        fun tokenizeWithStream(text: String): Triple<List<String>, List<Pair<Int, Boolean>>, Int> {
            val upstream = TokenStream.fromTokens(WhitespaceAnalyzer.tokenize("q", text))
            val filter = SuggestStopFilter(upstream, setOf("the", "of"), ignoreCase = true)
            val terms = ArrayList<String>()
            val posAndKeyword = ArrayList<Pair<Int, Boolean>>()
            val termAtt = filter.getAttribute<CharTermAttribute>()!!
            val posAtt = filter.getAttribute<PositionIncrementAttribute>()!!
            val kwAtt = filter.getAttribute<KeywordAttribute>()!!
            val offAtt = filter.getAttribute<OffsetAttribute>()!!
            filter.reset()
            while (filter.incrementToken()) {
                terms.add(termAtt.toString())
                posAndKeyword.add(posAtt.getPositionIncrement() to kwAtt.isKeyword())
            }
            filter.end()
            val endOff = offAtt.endOffset()
            filter.close()
            return Triple(terms, posAndKeyword, endOff)
        }

        // Trailing "the" without space kept and marked keyword.
        val noTrailing = tokenizeWithStream("find the")
        assertEquals(listOf("find", "the"), noTrailing.first)
        assertEquals(listOf(1 to false, 1 to true), noTrailing.second)
        assertEquals("find the".length, noTrailing.third)

        // Trailing space drops "the"; inputLength check uses final endOffset from TokenStream.end().
        val withTrailing = tokenizeWithStream("find the popsicle")
        assertEquals(listOf("find", "popsicle"), withTrailing.first)
        assertEquals(listOf(1 to false, 2 to false), withTrailing.second)

        // Stream constructed with trailing whitespace after last stopword
        val explicitTrailingSpace = TokenStream.fromTokens(listOf(Token("the", position = 0, startOffset = 0, endOffset = 3)))
        val withExtraSpace = object : TokenStream(explicitTrailingSpace) {
            override fun incrementToken(): Boolean = explicitTrailingSpace.incrementToken()
            override fun end() {
                explicitTrailingSpace.end()
                getAttribute<OffsetAttribute>()!!.setOffset(4, 4)
            }
            override fun reset() = explicitTrailingSpace.reset()
        }
        val stopped = SuggestStopFilter(withExtraSpace, setOf("the"))
        stopped.reset()
        assertFalse(stopped.incrementToken())
        stopped.end()
        assertEquals(4, stopped.getAttribute<OffsetAttribute>()!!.endOffset())
        stopped.close()
    }

    @Test
    fun suggestFieldTokenStreamAndCompletionQueryContractWork() {
        val field = SuggestField("s", "hello world", 7)
        val ts = field.tokenStream(StandardAnalyzer) as CompletionTokenStream
        ts.reset()
        assertTrue(ts.incrementToken())
        assertEquals("hello\u001Fworld", ts.getAttribute<CharTermAttribute>()!!.toString())
        val payload = ts.getAttribute<PayloadAttribute>()!!.getPayload()!!
        val inp = ByteArrayDataInput(payload)
        val len = inp.readVInt()
        val buf = ByteArray(len)
        inp.readBytes(buf, 0, len)
        assertEquals("hello world", buf.decodeToString())
        assertEquals(8, inp.readVInt())
        assertEquals(SuggestField.TYPE, inp.readByte())
        ts.close()

        val ctxField = ContextSuggestField("cs", "hello", 5, "ctx1", "ctx2")
        val ctxTs = ctxField.tokenStream(StandardAnalyzer) as CompletionTokenStream
        ctxTs.reset()
        val emitted = ArrayList<String>()
        while (ctxTs.incrementToken()) {
            emitted.add(ctxTs.getAttribute<CharTermAttribute>()!!.toString())
        }
        assertEquals(
            setOf("ctx1\u001D\u001Fhello", "ctx2\u001D\u001Fhello"),
            emitted.toSet(),
        )
        ctxTs.close()

        // CompletionQuery : Query, getTerm, rewrite, visit, createWeight
        val prefixQ: Query = PrefixCompletionQuery(StandardAnalyzer, "s", "hel")
        val fuzzyQ = FuzzyCompletionQuery(StandardAnalyzer, "s", "hello", determinizeWorkLimit = 5000)
        val regexQ = RegexCompletionQuery("s", "hel.*", flags = RegExp.NONE, determinizeWorkLimit = 4000)
        val ctxQ = ContextQuery(PrefixCompletionQuery(StandardAnalyzer, "cs", "hel")).addContext("ctx1", 2.0f)

        assertEquals(QueryTerm("s", "hel"), (prefixQ as CompletionQuery).getTerm())
        assertEquals(5000, fuzzyQ.determinizeWorkLimit)
        assertEquals(RegExp.NONE, regexQ.flags)
        assertEquals(4000, regexQ.determinizeWorkLimit)

        val visited = ArrayList<Query>()
        val visitor = object : QueryVisitor() {
            override fun visitLeaf(query: Query) {
                visited.add(query)
            }
        }
        prefixQ.visit(visitor)
        fuzzyQ.visit(visitor)
        regexQ.visit(visitor)
        ctxQ.visit(visitor)
        assertEquals<List<Query>>(listOf(prefixQ, fuzzyQ, regexQ, ctxQ), visited)

        // Rewrite behavior against CompletionTerms leaf readers
        fun searcherWithType(fieldType: Byte, vararg extraTypes: Byte): IndexSearcher {
            val readers = (listOf(fieldType) + extraTypes.toList()).map { t ->
                val targetField = if (t == ContextSuggestField.TYPE) "cs" else "s"
                val nrt = NRTSuggester.fromEntries(listOf(Triple("hello", 10L, 0)))
                val compTerms = CompletionTerms(emptyTerms(), CompletionsTermsReader(nrt, 10L, 10L, t))
                completionLeafReader(if (t == SuggestField.TYPE && fieldType == ContextSuggestField.TYPE) "cs" else targetField, compTerms)
            }
            var docBase = 0
            val contexts = readers.mapIndexed { ord, reader ->
                val ctx = LeafReaderContext(reader, ord, docBase)
                docBase += reader.maxDoc
                ctx
            }
            val indexReader = object : IndexReader() {
                override fun leaves(): List<LeafReaderContext> = contexts
                override fun doClose() {
                    for (r in readers) r.close()
                }
            }
            return IndexSearcher(indexReader)
        }

        val plainSearcher = searcherWithType(SuggestField.TYPE)
        assertEquals(prefixQ, plainSearcher.rewrite(prefixQ))
        assertFailsWith<IllegalStateException> {
            ContextQuery(PrefixCompletionQuery(StandardAnalyzer, "s", "hel")).rewrite(plainSearcher)
        }

        val ctxSearcher = searcherWithType(ContextSuggestField.TYPE)
        val rewrittenToContext = PrefixCompletionQuery(StandardAnalyzer, "cs", "hel").rewrite(ctxSearcher)
        assertIs<ContextQuery>(rewrittenToContext)

        // Direct createWeight execution over NRT CompletionTerms + SuggestField.TYPE
        val weight = prefixQ.createWeight(plainSearcher, com.oddlyclever.kucene.ScoreMode.COMPLETE, 1f)
        val collector = TopSuggestDocsCollector(5)
        val leafCtx = plainSearcher.getLeafContexts().single()
        val supplier = weight.scorerSupplier(leafCtx)!!
        supplier.bulkScorer().score(collector.getLeafCollector(leafCtx), null, 0, Int.MAX_VALUE)
        assertEquals(listOf("hello"), collector.get().scoreLookupDocs.map { it.key })

        val fuzzyWeight = fuzzyQ.createWeight(plainSearcher, com.oddlyclever.kucene.ScoreMode.COMPLETE, 1f)
        assertTrue((fuzzyWeight as CompletionWeight).getAutomaton().getNumStates() > 0)
        val regexWeight = regexQ.createWeight(plainSearcher, com.oddlyclever.kucene.ScoreMode.COMPLETE, 1f)
        assertTrue((regexWeight as CompletionWeight).getAutomaton().getNumStates() > 0)
        val ctxWeight = ctxQ.createWeight(ctxSearcher, com.oddlyclever.kucene.ScoreMode.COMPLETE, 1f)
        assertTrue((ctxWeight as CompletionWeight).getAutomaton().getNumStates() > 0)
    }

    private fun emptyTerms(): Terms = object : Terms() {
        override fun size(): Long = 0L
        override fun docCount(): Int = 0
        override fun sumTotalTermFreq(): Long = 0L
        override fun iterator(): TermsEnum = object : TermsEnum() {
            override fun next(): String? = null
            override fun seekCeil(term: String): SeekStatus = SeekStatus.END
            override fun term(): String = ""
            override fun docFreq(): Int = 0
            override fun totalTermFreq(): Long = 0L
            override fun postings(flags: Int): PostingsEnum = throw UnsupportedOperationException()
        }
    }

    private fun completionLeafReader(fieldName: String, terms: CompletionTerms): LeafReader = object : LeafReader() {
        override val maxDoc: Int = 1
        override val numDocs: Int = 1
        override val liveDocs: Bits? = null
        override val fieldInfos: FieldInfos = FieldInfos(listOf(FieldInfo(fieldName, 0, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS)))
        override fun terms(field: String): Terms? = if (field == fieldName) terms else null
        override fun norms(field: String): com.oddlyclever.kucene.store.index.NumericDocValues? = null
        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument = StoredDocument()
        }
        override fun close() {}
    }
}
