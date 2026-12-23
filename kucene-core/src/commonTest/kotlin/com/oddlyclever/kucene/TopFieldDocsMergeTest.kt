package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TopFieldDocsMergeTest {

    @Test
    fun searchFieldDocsPopulatesValuesAcrossSortTypes() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StringField("id", "d0"),
                TextField("body", "lucene search"),
                NumericDocValuesField("rank", 20L),
                DoubleDocValuesField("weight", 1.5),
                SortedDocValuesField("tag", "beta"),
                BinaryDocValuesField("raw", byteArrayOf(0x02, 0x10)),
                SortedNumericDocValuesField("multiNum", 30L),
                SortedNumericDocValuesField("multiNum", 10L),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d1"),
                TextField("body", "lucene kucene search"),
                NumericDocValuesField("rank", 10L),
                DoubleDocValuesField("weight", 3.25),
                // intentionally missing "tag" and "raw"
                SortedNumericDocValuesField("multiNum", 5L),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d2"),
                TextField("body", "search"),
                NumericDocValuesField("rank", 10L),
                DoubleDocValuesField("weight", 0.5),
                SortedDocValuesField("tag", "alpha"),
                BinaryDocValuesField("raw", byteArrayOf(0x01, 0xFF.toByte())),
                SortedNumericDocValuesField("multiNum", 50L),
            ),
        )

        val searcher = IndexSearcher(index.asReader())

        // Compound Numeric + DoubleField + Doc sort
        val sort1 = Sort.of(
            SortField.Numeric("rank"),
            SortField.DoubleField("weight", reverse = true),
            SortField.Doc(),
        )
        val res1 = searcher.searchFieldDocs(MatchAllDocsQuery, 10, sort1)
        assertEquals(3, res1.totalHits)
        assertEquals(listOf(1, 2, 0), res1.fieldDocs.map { it.docId })
        assertEquals(listOf<Any?>(10L, 3.25, 1), res1.fieldDocs[0].fields)
        assertEquals(listOf<Any?>(10L, 0.5, 2), res1.fieldDocs[1].fields)
        assertEquals(listOf<Any?>(20L, 1.5, 0), res1.fieldDocs[2].fields)
        assertEquals(res1.fieldDocs.map { it.docId }, index.searchFieldDocs(MatchAllDocsQuery, 10, sort1).fieldDocs.map { it.docId })

        // StringField with missingLast + reverse
        val strSort = Sort.of(SortField.StringField("tag", reverse = false, missingLast = true))
        val strRes = searcher.searchFieldDocs(MatchAllDocsQuery, 10, strSort)
        assertEquals(listOf(2, 0, 1), strRes.fieldDocs.map { it.docId })
        assertEquals(listOf("alpha", "beta", null), strRes.fieldDocs.map { it.fields[0] })

        // Binary sort (with reverse=true + missingLast=true, missing flips to first, matching Lucene)
        val binSort = Sort.of(SortField.Binary("raw", reverse = true, missingLast = true))
        val binRes = searcher.searchFieldDocs(MatchAllDocsQuery, 10, binSort)
        assertEquals(listOf(1, 0, 2), binRes.fieldDocs.map { it.docId })
        assertContentEquals(byteArrayOf(0x02, 0x10), binRes.fieldDocs[1].fields[0] as ByteArray)

        // SortedNumeric + Score + Values sort
        val scoreValSort = Sort.of(
            SortField.SortedNumeric("multiNum", NumericSortType.Long, selector = SortedNumericSelector.Min),
            SortField.Score(),
            SortField.Values(DoubleValuesSource.fromLongField("rank")),
        )
        val svRes = searcher.searchFieldDocs(TermQuery("body", "search"), 10, scoreValSort)
        assertEquals(listOf(1, 0, 2), svRes.fieldDocs.map { it.docId })
        assertEquals(5L, svRes.fieldDocs[0].fields[0])
        assertTrue(svRes.fieldDocs[0].fields[1] is Float)
        assertEquals(10.0, svRes.fieldDocs[0].fields[2])
    }

    @Test
    fun mergeTopFieldDocsPaginationShardIndexAndTieBreaker() {
        val sort = Sort.of(
            SortField.Numeric("priority"),
            SortField.StringField("label", missingLast = true),
        )

        val shard0 = TopFieldDocs(
            totalHits = 5,
            fieldDocs = listOf(
                FieldDoc(docId = 10, score = 1.0f, fields = listOf(1L, "alpha")),
                FieldDoc(docId = 11, score = 1.0f, fields = listOf(3L, "gamma")),
            ),
            fields = sort.fields,
        )
        val shard1 = TopFieldDocs(
            totalHits = 4,
            fieldDocs = listOf(
                FieldDoc(docId = 20, score = 1.0f, fields = listOf(1L, "alpha")),
                FieldDoc(docId = 21, score = 1.0f, fields = listOf(2L, null)),
            ),
            fields = sort.fields,
            totalHitsRelation = TotalHitsRelation.GreaterThanOrEqualTo,
        )
        val shard2 = TopFieldDocs(
            totalHits = 2,
            fieldDocs = listOf(
                FieldDoc(docId = 5, score = 1.0f, fields = listOf(2L, "beta")),
            ),
            fields = sort.fields,
        )

        val mergedTagged = TopDocs.merge(
            sort = sort,
            start = 1,
            topN = 3,
            shardHits = listOf(shard0, shard1, shard2),
            setShardIndex = true,
        )
        assertEquals(11, mergedTagged.totalHits)
        assertEquals(TotalHitsRelation.GreaterThanOrEqualTo, mergedTagged.totalHitsRelation)
        // Overall order: (1,"alpha",shard0), (1,"alpha",shard1), (2,"beta",shard2), (2,null,shard1), (3,"gamma",shard0)
        assertEquals(listOf(20, 5, 21), mergedTagged.fieldDocs.map { it.docId })
        assertEquals(listOf(1, 2, 1), mergedTagged.fieldDocs.map { it.shardIndex })

        // Custom tie-breaker flips shard0 vs shard1 on equal (1, "alpha")
        val reverseDocTie = TopDocs.merge(
            sort = sort,
            start = 0,
            topN = 2,
            shardHits = listOf(shard0, shard1),
            setShardIndex = true,
            tieBreaker = Comparator { a, b -> b.docId.compareTo(a.docId) },
        )
        assertEquals(listOf(20, 10), reverseDocTie.fieldDocs.map { it.docId })

        // Inconsistent shardIndex without setShardIndex throws
        val badShard = TopFieldDocs(
            totalHits = 1,
            fieldDocs = listOf(FieldDoc(docId = 1, score = 1.0f, fields = listOf(1L, "x"), shardIndex = 0)),
            fields = sort.fields,
        )
        assertFailsWith<IllegalArgumentException> {
            TopDocs.merge(sort, 10, listOf(shard0, badShard))
        }

        // Mismatched fields size throws
        val badFieldCount = TopFieldDocs(
            totalHits = 1,
            fieldDocs = listOf(FieldDoc(docId = 1, score = 1.0f, fields = listOf(1L))),
            fields = sort.fields,
        )
        assertFailsWith<IllegalArgumentException> {
            TopDocs.merge(sort, 10, listOf(shard0, badFieldCount))
        }
    }

    @Test
    fun searchAfterFieldDocsPaginatesThroughTies() {
        val index = InMemoryIndex()
        for (i in 0 until 6) {
            index.addDocument(
                Document.of(
                    StringField("id", "d$i"),
                    NumericDocValuesField("group", (i / 2).toLong()),
                    SortedDocValuesField("name", "item${5 - i}"),
                ),
            )
        }
        val searcher = IndexSearcher(index.asReader())
        val sort = Sort.of(SortField.Numeric("group"), SortField.StringField("name"))

        val all = searcher.searchFieldDocs(MatchAllDocsQuery, 10, sort)
        val collected = ArrayList<FieldDoc>()
        var after: FieldDoc? = null
        while (true) {
            val page = if (after == null) {
                searcher.searchFieldDocs(MatchAllDocsQuery, 2, sort)
            } else {
                searcher.searchAfterFieldDocs(after, MatchAllDocsQuery, 2, sort)
            }
            if (page.fieldDocs.isEmpty()) break
            collected.addAll(page.fieldDocs)
            after = page.fieldDocs.last()
        }
        assertEquals(all.fieldDocs, collected)
    }
}
