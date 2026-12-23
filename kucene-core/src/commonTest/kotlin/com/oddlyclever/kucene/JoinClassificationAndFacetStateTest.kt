package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.MultiReader
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JoinClassificationAndFacetStateTest {

    @Test
    fun checkJoinIndexAndParentsChildrenBlockJoinWork() {
        val validIndex = InMemoryIndex().apply {
            // Block 0: children 0, 1 -> parent 2
            addDocument(Document(listOf(StringField("id", "c0", stored = true), TextField("title", "red shoes"))))
            addDocument(Document(listOf(StringField("id", "c1", stored = true), TextField("title", "red red boots"))))
            addDocument(Document(listOf(StringField("id", "p0", stored = true), StringField("type", "parent", stored = true), TextField("brand", "acme"))))
            // Block 1: child 3 -> parent 4
            addDocument(Document(listOf(StringField("id", "c2", stored = true), TextField("title", "red hat"))))
            addDocument(Document(listOf(StringField("id", "p1", stored = true), StringField("type", "parent", stored = true), TextField("brand", "beta"))))
        }
        val searcher = IndexSearcher(validIndex.asReader())
        val parentsFilter = TermQuery("type", "parent")
        CheckJoinIndex.check(searcher, parentsFilter)

        // ParentsChildrenBlockJoinQuery with unlimited vs limited children & custom combiner
        val unlimited = ParentsChildrenBlockJoinQuery(
            parentsFilter = parentsFilter,
            parentQuery = BooleanQuery(listOf(BooleanClause(parentsFilter, Occur.Must), BooleanClause(TermQuery("brand", "acme"), Occur.Must))),
            childQuery = TermQuery("title", "red"),
        )
        val unlimHits = searcher.search(unlimited, 10)
        assertEquals(listOf(1, 0), unlimHits.scoreDocs.map { it.docId })
        assertEquals(listOf(1, 0), validIndex.search(unlimited, 10).scoreDocs.map { it.docId })
        assertTrue(searcher.explain(unlimited, 1).isMatch)

        val limited = ParentsChildrenBlockJoinQuery(
            parentsFilter = parentsFilter,
            parentQuery = BooleanQuery(listOf(BooleanClause(parentsFilter, Occur.Must), BooleanClause(TermQuery("brand", "acme"), Occur.Must))),
            childQuery = TermQuery("title", "red"),
            childLimitPerParent = 1,
            scoreCombiner = { p, c -> p * 10f + c },
        )
        val limHits = searcher.search(limited, 10)
        assertEquals(listOf(0), limHits.scoreDocs.map { it.docId })

        assertFailsWith<IllegalArgumentException> {
            ParentsChildrenBlockJoinQuery(parentsFilter, parentsFilter, TermQuery("title", "red"), childLimitPerParent = 0)
        }

        // Invalid parentQuery matching a non-parent doc throws IllegalStateException
        val badParentQ = ParentsChildrenBlockJoinQuery(parentsFilter, TermQuery("title", "red"), TermQuery("title", "red"))
        assertFailsWith<IllegalStateException> { searcher.search(badParentQ, 10) }

        // CheckJoinIndex rejects segment with child as last doc
        val badTailIndex = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("type", "parent", stored = true))))
            addDocument(Document(listOf(TextField("title", "orphan child"))))
        }
        assertFailsWith<IllegalStateException> {
            CheckJoinIndex.check(IndexSearcher(badTailIndex.asReader()), parentsFilter)
        }

        // CheckJoinIndex rejects segment with zero parents
        val noParentIndex = InMemoryIndex().apply {
            addDocument(Document(listOf(TextField("title", "no parent"))))
        }
        assertFailsWith<IllegalStateException> {
            CheckJoinIndex.check(IndexSearcher(noParentIndex.asReader()), parentsFilter)
        }

        // CheckJoinIndex rejects live parent with deleted child
        val baseLeaf = validIndex.asReader().leaves().first().reader
        val liveBits = FixedBitSet(baseLeaf.maxDoc).apply {
            for (d in 0 until baseLeaf.maxDoc) set(d)
            clear(0) // delete child 0 while parent 2 remains live
        }
        val partiallyDeletedLeaf = object : LeafReader() {
            override val maxDoc: Int get() = baseLeaf.maxDoc
            override val numDocs: Int get() = baseLeaf.maxDoc - 1
            override val liveDocs get() = liveBits
            override val fieldInfos get() = baseLeaf.fieldInfos
            override fun terms(field: String): Terms? = baseLeaf.terms(field)
            override fun numericDocValues(field: String) = baseLeaf.numericDocValues(field)
            override fun binaryDocValues(field: String) = baseLeaf.binaryDocValues(field)
            override fun sortedDocValues(field: String) = baseLeaf.sortedDocValues(field)
            override fun sortedNumericDocValues(field: String) = baseLeaf.sortedNumericDocValues(field)
            override fun sortedSetDocValues(field: String) = baseLeaf.sortedSetDocValues(field)
            override fun norms(field: String) = baseLeaf.norms(field)
            override fun storedFields(): StoredFields = baseLeaf.storedFields()
            override fun visitPoints(field: String, visitor: (Int, ByteArray) -> Unit) = baseLeaf.visitPoints(field, visitor)
            override fun floatVectorValues(field: String) = baseLeaf.floatVectorValues(field)
            override fun byteVectorValues(field: String) = baseLeaf.byteVectorValues(field)
            override fun vectorGraph(field: String) = baseLeaf.vectorGraph(field)
            override fun close() {}
        }
        val partialReader = MultiReader(listOf(object : IndexReader() {
            private val ctxs = listOf(LeafReaderContext(partiallyDeletedLeaf, 0, 0))
            override fun leaves(): List<LeafReaderContext> = ctxs
            override fun doClose() {}
        }))
        assertFailsWith<IllegalStateException> {
            CheckJoinIndex.check(IndexSearcher(partialReader), parentsFilter)
        }
    }

    @Test
    fun docToDoubleVectorUtilsAndStringDocValuesReaderStateWork() {
        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0", stored = true), TextField("body", "alpha beta alpha gamma"), SortedDocValuesField("cat", "books"))))
            addDocument(Document(listOf(StringField("id", "1", stored = true), TextField("body", "beta delta"), SortedDocValuesField("cat", "music"))))
            addDocument(Document(listOf(StringField("id", "2", stored = true), TextField("body", "alpha"), SortedDocValuesField("cat", "books"))))
        }
        val reader = index.asReader()
        val searcher = IndexSearcher(reader)
        val fieldTerms = reader.leaves().first().reader.terms("body")!!

        val mockDocTerms = object : Terms() {
            private val items = listOf("alpha" to 2L, "beta" to 1L)
            override fun size(): Long = items.size.toLong()
            override fun docCount(): Int = 1
            override fun sumTotalTermFreq(): Long = 3L
            override fun iterator(): TermsEnum = object : TermsEnum() {
                private var idx = -1
                override fun next(): String? = if (idx + 1 < items.size) items[++idx].first else null
                override fun seekCeil(term: String): SeekStatus {
                    for (i in items.indices) {
                        if (items[i].first == term) {
                            idx = i
                            return SeekStatus.FOUND
                        }
                        if (items[i].first > term) {
                            idx = i
                            return SeekStatus.NOT_FOUND
                        }
                    }
                    idx = items.size
                    return SeekStatus.END
                }
                override fun term(): String = items[idx].first
                override fun docFreq(): Int = 1
                override fun totalTermFreq(): Long = items[idx].second
                override fun postings(flags: Int): PostingsEnum = object : PostingsEnum() {
                    override fun docID(): Int = DocIdSetIterator.NO_MORE_DOCS
                    override fun nextDoc(): Int = DocIdSetIterator.NO_MORE_DOCS
                    override fun advance(target: Int): Int = DocIdSetIterator.NO_MORE_DOCS
                    override fun cost(): Long = 0L
                    override fun freq(): Int = 0
                    override fun nextPosition(): Int = -1
                    override fun startOffset(): Int = -1
                    override fun endOffset(): Int = -1
                }
            }
        }

        val dense = DocToDoubleVectorUtils.toDenseLocalFreqDoubleArray(mockDocTerms)!!
        assertContentEquals(doubleArrayOf(2.0, 1.0), dense)
        assertNull(DocToDoubleVectorUtils.toDenseLocalFreqDoubleArray(null))

        // fieldTerms sorted: alpha, beta, delta, gamma
        val sparse = DocToDoubleVectorUtils.toSparseLocalFreqDoubleArray(mockDocTerms, fieldTerms)!!
        assertContentEquals(doubleArrayOf(2.0, 1.0, 0.0, 0.0), sparse)
        assertNull(DocToDoubleVectorUtils.toSparseLocalFreqDoubleArray(null, fieldTerms))

        // StringDocValuesReaderState reuse across multiple StringValueFacetCounts
        val state = StringDocValuesReaderState(reader, "cat")
        assertEquals(2, state.valueCount)
        assertTrue(state.toString().contains("StringDocValuesReaderState"))

        val directAll = StringValueFacetCounts("cat", reader)
        val stateAll = StringValueFacetCounts(state)
        assertEquals(directAll.allChildren("cat"), stateAll.allChildren("cat"))
        assertEquals(2, stateAll.specificValue("cat", "books"))
        assertEquals(-1, stateAll.specificValue("cat", "unknown"))

        val directFiltered = StringValueFacetCounts("cat", searcher, TermQuery("body", "beta"))
        val stateFiltered = StringValueFacetCounts(state, searcher, TermQuery("body", "beta"))
        assertEquals(directFiltered.topChildren(10, "cat"), stateFiltered.topChildren(10, "cat"))
        assertEquals(1, stateFiltered.specificValue("cat", "books"))
        assertEquals(1, stateFiltered.specificValue("cat", "music"))
    }
}
