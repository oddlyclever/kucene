package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SortedSetStateAndBitSetProducerTest {

    @Test
    fun facetUtilsLiveDocsDisiSkipsDeletedDocs() {
        val allDocs = object : DocIdSetIterator() {
            private var doc = -1
            override fun docID(): Int = doc
            override fun nextDoc(): Int {
                doc = if (doc < 4) doc + 1 else NO_MORE_DOCS
                return doc
            }

            override fun advance(target: Int): Int {
                doc = if (target <= 4) target else NO_MORE_DOCS
                return doc
            }

            override fun cost(): Long = 5L
        }
        assertSame(allDocs, FacetUtils.liveDocsDISI(allDocs, null))

        val liveBits = object : Bits {
            override val length: Int = 5
            override fun get(index: Int): Boolean = index != 1 && index != 3
        }
        val filtered = FacetUtils.liveDocsDISI(allDocs, liveBits)
        val collected = ArrayList<Int>()
        while (filtered.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
            collected.add(filtered.docID())
        }
        assertEquals(listOf(0, 2, 4), collected)
    }

    @Test
    fun defaultSortedSetDocValuesReaderStateSupportsFlatAndHierarchicalDims() {
        val config = FacetsConfig().apply {
            setHierarchical("date", true)
            setMultiValued("tag", true)
            setRequireDimCount("tag", true)
        }

        val index = InMemoryIndex().apply {
            addDocument(
                Document.of(
                    StringField("keep", "yes", true),
                    SortedSetDocValuesField("\$facets", FacetsConfig.pathToString(listOf("color", "red"))),
                    SortedSetDocValuesField("\$facets", FacetsConfig.pathToString(listOf("tag"))),
                    SortedSetDocValuesField("\$facets", FacetsConfig.pathToString(listOf("tag", "fast"))),
                    SortedSetDocValuesField("\$facets", FacetsConfig.pathToString(listOf("date"))),
                    SortedSetDocValuesField("\$facets", FacetsConfig.pathToString(listOf("date", "2024"))),
                    SortedSetDocValuesField("\$facets", FacetsConfig.pathToString(listOf("date", "2024", "01"))),
                ),
            )
            addDocument(
                Document.of(
                    StringField("keep", "no", true),
                    SortedSetDocValuesField("\$facets", FacetsConfig.pathToString(listOf("color", "blue"))),
                    SortedSetDocValuesField("\$facets", FacetsConfig.pathToString(listOf("date"))),
                    SortedSetDocValuesField("\$facets", FacetsConfig.pathToString(listOf("date", "2024"))),
                    SortedSetDocValuesField("\$facets", FacetsConfig.pathToString(listOf("date", "2024", "06"))),
                    SortedSetDocValuesField("\$facets", FacetsConfig.pathToString(listOf("date", "2025"))),
                ),
            )
        }

        val reader = index.asReader()
        val state = DefaultSortedSetDocValuesReaderState(reader, config)
        assertEquals(9, state.getSize())
        assertEquals(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, state.getField())
        assertEquals(setOf("color", "tag", "date"), state.getDims().toSet())

        val colorRange = assertNotNull(state.getOrdRange("color"))
        val colorIter = colorRange.iterator()
        val colorOrds = ArrayList<Int>()
        while (colorIter.hasNext()) colorOrds.add(colorIter.nextInt())
        assertEquals(listOf("color/blue", "color/red"), colorOrds.map {
            FacetsConfig.stringToPath(state.lookupOrd(it)).joinToString("/")
        })
        assertEquals("color", state.getDimension(colorOrds.first()))

        val tagRange = assertNotNull(state.getOrdRange("tag"))
        val tagOrds = ArrayList<Int>()
        val tagIter = tagRange.iterator()
        while (tagIter.hasNext()) tagOrds.add(tagIter.nextInt())
        assertEquals(listOf("tag", "tag/fast"), tagOrds.map {
            FacetsConfig.stringToPath(state.lookupOrd(it)).joinToString("/")
        })

        val dateTree = assertNotNull(state.getDimTree("date"))
        val topYearOrds = ArrayList<Int>()
        val yearIter = dateTree.iterator()
        while (yearIter.hasNext()) topYearOrds.add(yearIter.nextInt())
        assertEquals(
            listOf("date/2024", "date/2025"),
            topYearOrds.map { FacetsConfig.stringToPath(state.lookupOrd(it)).joinToString("/") },
        )
        val monthOrds = ArrayList<Int>()
        val monthIter = dateTree.iterator(topYearOrds[0])
        while (monthIter.hasNext()) monthOrds.add(monthIter.nextInt())
        assertEquals(
            listOf("date/2024/01", "date/2024/06"),
            monthOrds.map { FacetsConfig.stringToPath(state.lookupOrd(it)).joinToString("/") },
        )

        assertFailsWith<UnsupportedOperationException> { state.getOrdRange("date") }
        assertFailsWith<UnsupportedOperationException> { state.getDimTree("color") }
        assertFailsWith<IllegalArgumentException> {
            DefaultSortedSetDocValuesReaderState(reader, "missing_field", config)
        }

        val allFacets = SortedSetDocValuesFacetCounts(state)
        assertEquals(2, allFacets.topChildren(5, "date")?.value)
        assertEquals(2, allFacets.topChildren(5, "color")?.value)

        val searcher = IndexSearcher(reader)
        val hits = searcher.search(TermQuery("keep", "yes"), FacetsCollectorManager())
        val keepFacets = SortedSetDocValuesFacetCounts(state, hits)
        assertEquals(listOf(LabelAndValue("red", 1)), keepFacets.allChildren("color")?.labelValues)
        assertEquals(listOf(LabelAndValue("01", 1)), keepFacets.allChildren("date", "2024")?.labelValues)
    }

    @Test
    fun queryBitSetProducerCachesPerLeafAndIntegratesWithBlockJoin() {
        val index = InMemoryIndex().apply {
            // Block 0: child0, child1, parent2
            addDocument(Document.of(StringField("type", "child", true), TextField("skill", "kotlin")))
            addDocument(Document.of(StringField("type", "child", true), TextField("skill", "rust")))
            addDocument(Document.of(StringField("type", "parent", true), StringField("name", "alice", true)))
            // Block 1: child3, parent4
            addDocument(Document.of(StringField("type", "child", true), TextField("skill", "rust")))
            addDocument(Document.of(StringField("type", "parent", true), StringField("name", "bob", true)))
        }

        val reader = index.asReader()
        val ctx = reader.leaves().single()

        val producer = QueryBitSetProducer(TermQuery("type", "parent"))
        val producerSame = QueryBitSetProducer(TermQuery("type", "parent"))
        val producerOther = QueryBitSetProducer(TermQuery("type", "child"))
        assertEquals(producer, producerSame)
        assertEquals(producer.hashCode(), producerSame.hashCode())
        assertNotEquals(producer, producerOther)
        assertTrue(producer.toString().contains("QueryBitSetProducer"))

        val bs1 = assertNotNull(producer.getBitSet(ctx))
        val bs2 = assertNotNull(producer.getBitSet(ctx))
        assertSame(bs1, bs2)
        assertEquals(2, bs1.cardinality())
        assertTrue(!bs1.get(0))
        assertTrue(!bs1.get(1))
        assertTrue(bs1.get(2))
        assertTrue(!bs1.get(3))
        assertTrue(bs1.get(4))

        val emptyProducer = QueryBitSetProducer(TermQuery("type", "nonexistent"))
        assertNull(emptyProducer.getBitSet(ctx))
        assertNull(emptyProducer.getBitSet(ctx))

        val searcher = IndexSearcher(reader)
        val parentsOfRust = searcher.search(
            ToParentBlockJoinQuery(TermQuery("skill", "rust"), producer, JoinScoreMode.None),
            10,
        )
        assertEquals(setOf(2, 4), parentsOfRust.scoreDocs.map { it.docId }.toSet())

        val childrenOfAlice = searcher.search(
            ToChildBlockJoinQuery(TermQuery("name", "alice"), producer),
            10,
        )
        assertEquals(setOf(0, 1), childrenOfAlice.scoreDocs.map { it.docId }.toSet())
    }
}
