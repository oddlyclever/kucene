package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.MatchSpan
import com.oddlyclever.kucene.MemoryIndex
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.FilterTerms
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.LeafReader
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HighlighterBuildingBlocksTest {

    private class SimpleTerms(
        private val freqs: Boolean,
        private val positions: Boolean,
        private val offsets: Boolean,
        private val payloads: Boolean,
        private val entries: Map<String, List<Pair<Int, List<Pair<Int, Int>>>>>,
    ) : Terms() {
        private val sorted = entries.keys.sorted()

        override fun size(): Long = sorted.size.toLong()
        override fun docCount(): Int = 1
        override fun sumTotalTermFreq(): Long = entries.values.flatten().sumOf { it.second.size.toLong() }
        override fun hasFreqs(): Boolean = freqs
        override fun hasPositions(): Boolean = positions
        override fun hasOffsets(): Boolean = offsets
        override fun hasPayloads(): Boolean = payloads

        override fun iterator(): TermsEnum = object : TermsEnum() {
            private var pos = -1

            override fun next(): String? {
                pos++
                return if (pos < sorted.size) sorted[pos] else null
            }

            override fun seekCeil(term: String): SeekStatus {
                val idx = sorted.binarySearch(term)
                return if (idx >= 0) {
                    pos = idx
                    SeekStatus.FOUND
                } else {
                    pos = -idx - 1
                    if (pos < sorted.size) SeekStatus.NOT_FOUND else SeekStatus.END
                }
            }

            override fun term(): String = sorted[pos]
            override fun docFreq(): Int = entries.getValue(sorted[pos]).size
            override fun totalTermFreq(): Long = entries.getValue(sorted[pos]).sumOf { it.second.size.toLong() }

            override fun postings(flags: Int): PostingsEnum {
                val docs = entries.getValue(sorted[pos])
                return object : PostingsEnum() {
                    private var docIdx = -1
                    private var posIdx = -1

                    override fun docID(): Int = when {
                        docIdx < 0 -> -1
                        docIdx >= docs.size -> NO_MORE_DOCS
                        else -> docs[docIdx].first
                    }

                    override fun nextDoc(): Int {
                        docIdx++
                        posIdx = -1
                        return docID()
                    }

                    override fun advance(target: Int): Int {
                        if (docIdx >= docs.size) return NO_MORE_DOCS
                        do {
                            val d = nextDoc()
                            if (d >= target) return d
                        } while (true)
                    }

                    override fun cost(): Long = docs.size.toLong()
                    override fun freq(): Int = docs[docIdx].second.size
                    override fun nextPosition(): Int {
                        val list = docs[docIdx].second
                        return if (posIdx + 1 < list.size) {
                            posIdx++
                            posIdx
                        } else {
                            -1
                        }
                    }

                    override fun startOffset(): Int =
                        if (offsets) docs[docIdx].second[posIdx].first else -1

                    override fun endOffset(): Int =
                        if (offsets) docs[docIdx].second[posIdx].second else -1
                }
            }
        }
    }

    private class MapLeafReader(
        override val maxDoc: Int,
        private val fieldsMap: Map<String, Terms>,
    ) : LeafReader() {
        override val numDocs: Int get() = maxDoc
        override val liveDocs: Bits? get() = null
        override val fieldInfos: FieldInfos = FieldInfos(
            fieldsMap.entries.mapIndexed { idx, (name, t) ->
                val opts = when {
                    !t.hasFreqs() -> IndexOptions.DOCS
                    !t.hasPositions() -> IndexOptions.DOCS_AND_FREQS
                    !t.hasOffsets() -> IndexOptions.DOCS_AND_FREQS_AND_POSITIONS
                    else -> IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
                }
                FieldInfo(name = name, number = idx, indexOptions = opts, storePayloads = t.hasPayloads())
            },
        )

        override fun terms(field: String): Terms? = fieldsMap[field]
        override fun norms(field: String): NumericDocValues? = null
        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument = StoredDocument()
        }

        override fun close(): Unit = Unit
    }

    @Test
    fun termVectorLeafReaderReflectsCapabilitiesAndFilterTerms() {
        val docsTerms = SimpleTerms(freqs = false, positions = false, offsets = false, payloads = false, emptyMap())
        val freqsTerms = SimpleTerms(freqs = true, positions = false, offsets = false, payloads = false, emptyMap())
        val posTerms = SimpleTerms(freqs = true, positions = true, offsets = false, payloads = false, emptyMap())
        val offsetPayloadTerms = SimpleTerms(freqs = true, positions = true, offsets = true, payloads = true, emptyMap())

        assertEquals(IndexOptions.DOCS, TermVectorLeafReader("f", docsTerms).fieldInfos.fieldInfo("f")?.indexOptions)
        assertEquals(IndexOptions.DOCS_AND_FREQS, TermVectorLeafReader("f", freqsTerms).fieldInfos.fieldInfo("f")?.indexOptions)
        assertEquals(
            IndexOptions.DOCS_AND_FREQS_AND_POSITIONS,
            TermVectorLeafReader("f", posTerms).fieldInfos.fieldInfo("f")?.indexOptions,
        )
        val fullReader = TermVectorLeafReader("f", offsetPayloadTerms)
        val fullInfo = fullReader.fieldInfos.fieldInfo("f")
        assertNotNull(fullInfo)
        assertEquals(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS, fullInfo.indexOptions)
        assertTrue(fullInfo.storePayloads)
        assertEquals(1, fullReader.maxDoc)
        assertEquals(1, fullReader.numDocs)
        assertNotNull(fullReader.terms("f"))
        assertNull(fullReader.terms("other"))
        assertTrue(fullReader.storedFields().document(0).fields.isEmpty())

        val filtered = object : FilterTerms(offsetPayloadTerms) {}
        assertTrue(filtered.hasFreqs())
        assertTrue(filtered.hasPositions())
        assertTrue(filtered.hasOffsets())
        assertTrue(filtered.hasPayloads())
    }

    @Test
    fun overlayAndFilteredLeafReadersRemapDocsAndRestrictTerms() {
        val baseBody = SimpleTerms(
            freqs = true,
            positions = true,
            offsets = true,
            payloads = false,
            entries = mapOf(
                "alpha" to listOf(0 to listOf(0 to 5), 5 to listOf(0 to 5)),
                "gamma" to listOf(5 to listOf(6 to 11)),
            ),
        )
        val baseTitle = SimpleTerms(
            freqs = true,
            positions = true,
            offsets = false,
            payloads = false,
            entries = mapOf("heading" to listOf(5 to listOf(0 to 7))),
        )
        val baseReader = MapLeafReader(10, mapOf("body" to baseBody, "title" to baseTitle))

        val mem = MemoryIndex(storeOffsets = true)
        mem.addField("body", "alpha beta", StandardAnalyzer)
        val memLeaf = mem.asReader().leaves().single().reader
        assertTrue(memLeaf.terms("body")?.hasOffsets() == true)

        val overlay5 = OverlaySingleDocTermsLeafReader(baseReader, memLeaf, "body", targetDocId = 5)
        assertNull(overlay5.terms("missing"))
        assertNotNull(overlay5.terms("title"))
        val overlayBody = overlay5.terms("body")!!
        val te = overlayBody.iterator()
        assertTrue(te.seekExact("beta"))
        val pe = te.postings(PostingsEnum.OFFSETS)
        assertEquals(-1, pe.docID())
        assertEquals(5, pe.nextDoc())
        assertEquals(5, pe.docID())
        pe.nextPosition()
        assertEquals(6, pe.startOffset())
        assertEquals(10, pe.endOffset())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, pe.nextDoc())

        val peAdv5 = te.postings(PostingsEnum.OFFSETS)
        assertEquals(5, peAdv5.advance(3))
        val peAdvPast = te.postings(PostingsEnum.OFFSETS)
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, peAdvPast.advance(6))

        // Overlay at targetDocId = 0 returns overlay terms directly
        val overlay0 = OverlaySingleDocTermsLeafReader(baseReader, memLeaf, "body", targetDocId = 0)
        val te0 = overlay0.terms("body")!!.iterator()
        assertTrue(te0.seekExact("beta"))
        assertEquals(0, te0.postings(PostingsEnum.OFFSETS).nextDoc())

        // TermVectorFilteredLeafReader
        val vecTerms = SimpleTerms(
            freqs = true,
            positions = true,
            offsets = true,
            payloads = false,
            entries = mapOf("gamma" to listOf(0 to listOf(6 to 11))),
        )
        val filteredReader = TermVectorFilteredLeafReader(baseReader, vecTerms, "body")
        val fTe = filteredReader.terms("body")!!.iterator()
        assertEquals("gamma", fTe.next())
        assertNull(fTe.next())
        assertTrue(fTe.seekExact("gamma"))
        val fPe = fTe.postings(PostingsEnum.OFFSETS)
        assertEquals(5, fPe.advance(5))
        fPe.nextPosition()
        assertEquals(6, fPe.startOffset())

        val missingTerms = SimpleTerms(
            freqs = true,
            positions = true,
            offsets = true,
            payloads = false,
            entries = mapOf("not_in_base" to listOf(0 to listOf(0 to 3))),
        )
        val missingReader = TermVectorFilteredLeafReader(baseReader, missingTerms, "body")
        val mTe = missingReader.terms("body")!!.iterator()
        assertEquals("not_in_base", mTe.next())
        assertFailsWith<IllegalStateException> { mTe.postings(PostingsEnum.OFFSETS) }
    }

    @Test
    fun charArrayMatchersAndOffsetsEnumsOrderAndCloseCleanly() {
        val matcher = CharArrayMatcher.fromTerms(listOf("", "alpha", "caf\u00e9", "greek"))
        assertTrue(matcher.match(""))
        assertTrue(matcher.match("alpha"))
        assertTrue(matcher.match("xxcaf\u00e9yy".toCharArray(), 2, 4))
        assertFalse(matcher.match("bet"))
        assertFailsWith<IndexOutOfBoundsException> {
            matcher.match("abc".toCharArray(), 1, 5)
        }

        val byteMatcher = LabelledCharArrayMatcher.wrap("prefix:ca*") { bytes ->
            bytes.decodeToString().startsWith("ca")
        }
        assertEquals("prefix:ca*", byteMatcher.label)
        assertTrue(byteMatcher.match("caf\u00e9"))
        assertFalse(byteMatcher.match("dog"))

        // OffsetsEnum.EMPTY
        assertFalse(OffsetsEnum.EMPTY.nextPosition())
        assertEquals(0, OffsetsEnum.EMPTY.freq())
        assertFailsWith<UnsupportedOperationException> { OffsetsEnum.EMPTY.getTerm() }
        assertFailsWith<UnsupportedOperationException> { OffsetsEnum.EMPTY.startOffset() }
        assertFailsWith<UnsupportedOperationException> { OffsetsEnum.EMPTY.endOffset() }

        // MultiOffsetsEnum ordering and resource cleanup
        var closedCount = 0
        val e1 = object : OffsetsEnum() {
            private val inner = OfMatchSpans(listOf(MatchSpan(0, 0, 10, 15), MatchSpan(2, 2, 20, 25)), "zebra", 2)
            override fun nextPosition(): Boolean = inner.nextPosition()
            override fun freq(): Int = inner.freq()
            override fun getTerm(): String? = inner.getTerm()
            override fun startOffset(): Int = inner.startOffset()
            override fun endOffset(): Int = inner.endOffset()
            override fun close() { closedCount++ }
        }
        val e2 = object : OffsetsEnum() {
            private val inner = OfMatchSpans(listOf(MatchSpan(0, 0, 10, 15), MatchSpan(1, 1, 16, 19)), "apple", 1)
            override fun nextPosition(): Boolean = inner.nextPosition()
            override fun freq(): Int = inner.freq()
            override fun getTerm(): String? = inner.getTerm()
            override fun startOffset(): Int = inner.startOffset()
            override fun endOffset(): Int = inner.endOffset()
            override fun close() { closedCount++ }
        }
        val eNullTerm = object : OffsetsEnum() {
            private val inner = OfMatchSpans(listOf(MatchSpan(0, 0, 10, 15)), null, 1)
            override fun nextPosition(): Boolean = inner.nextPosition()
            override fun freq(): Int = inner.freq()
            override fun getTerm(): String? = inner.getTerm()
            override fun startOffset(): Int = inner.startOffset()
            override fun endOffset(): Int = inner.endOffset()
            override fun close() { closedCount++ }
        }

        val collected = ArrayList<Triple<String?, Int, Int>>()
        OffsetsEnum.MultiOffsetsEnum(listOf(eNullTerm, e1, e2)).use { multi ->
            while (multi.nextPosition()) {
                collected.add(Triple(multi.getTerm(), multi.startOffset(), multi.endOffset()))
            }
        }
        assertEquals(
            listOf(
                Triple("apple", 10, 15),
                Triple("zebra", 10, 15),
                Triple(null, 10, 15),
                Triple("apple", 16, 19),
                Triple("zebra", 20, 25),
            ),
            collected,
        )
        assertEquals(3, closedCount)
    }

    @Test
    fun fieldHighlighterScoresPassagesSummarizesAndRejectsMissingOffsets() {
        val text = "First filler sentence. Highlight target and highlight again! Middle. Trailing highlight."
        val mem = MemoryIndex(storeOffsets = true)
        mem.addField("body", text, StandardAnalyzer)
        val leaf = mem.asReader().leaves().single().reader

        val highlighter = FieldHighlighter(
            field = "body",
            fieldOffsetStrategy = PostingsOffsetStrategy(
                field = "body",
                terms = listOf("highlight"),
                automata = listOf(
                    LabelledCharArrayMatcher.wrap("tar*") { s, off, len ->
                        s.concatToString(off, off + len).startsWith("tar")
                    },
                ),
            ),
            breakIterator = SentenceBreakIterator(),
            passageScorer = PassageScorer(),
            maxPassages = 1,
            maxNoHighlightPassages = -1,
            passageFormatter = DefaultPassageFormatter(),
        )
        assertEquals(OffsetSource.POSTINGS, highlighter.offsetSource)
        assertNull(highlighter.highlightFieldForDoc(leaf, 0, ""))

        val topOne = highlighter.highlightFieldForDoc(leaf, 0, text)
        assertEquals("<b>Highlight</b> <b>target</b> and <b>highlight</b> again! ", topOne)

        // Summary fallback when NoOpOffsetStrategy matches nothing
        val noOpHighlighter = FieldHighlighter(
            field = "body",
            fieldOffsetStrategy = NoOpOffsetStrategy.INSTANCE,
            breakIterator = SentenceBreakIterator(),
            passageScorer = PassageScorer(),
            maxPassages = 1,
            maxNoHighlightPassages = -1,
            passageFormatter = DefaultPassageFormatter(),
        )
        assertEquals(OffsetSource.NONE_NEEDED, noOpHighlighter.offsetSource)
        assertEquals("First filler sentence. ", noOpHighlighter.highlightFieldForDoc(leaf, 0, text))

        val zeroSummaryHighlighter = FieldHighlighter(
            field = "body",
            fieldOffsetStrategy = NoOpOffsetStrategy.INSTANCE,
            breakIterator = SentenceBreakIterator(),
            passageScorer = PassageScorer(),
            maxPassages = 1,
            maxNoHighlightPassages = 0,
            passageFormatter = DefaultPassageFormatter(),
        )
        assertNull(zeroSummaryHighlighter.highlightFieldForDoc(leaf, 0, text))

        // Missing offsets throws IllegalArgumentException
        val noOffsetsMem = MemoryIndex(storeOffsets = false)
        noOffsetsMem.addField("body", text, StandardAnalyzer)
        val noOffsetsLeaf = noOffsetsMem.asReader().leaves().single().reader
        assertFailsWith<IllegalArgumentException> {
            highlighter.highlightFieldForDoc(noOffsetsLeaf, 0, text)
        }
    }
}
