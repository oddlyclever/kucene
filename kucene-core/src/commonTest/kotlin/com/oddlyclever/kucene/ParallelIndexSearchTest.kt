package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.ParallelCompositeReader
import kotlin.test.Test
import kotlin.test.assertEquals

class ParallelIndexSearchTest {

    @Test
    fun searchAndSortSpanDisjointAndOverlappingFieldsAcrossParallelReaders() {
        val indexA = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "d0", stored = true), TextField("title", "kotlin search", stored = true), TextField("shared", "alpha", stored = true), NumericDocValuesField("price", 30L)))
            addDocument(Document.of(StringField("id", "d1", stored = true), TextField("title", "lucene core", stored = true), TextField("shared", "beta", stored = true), NumericDocValuesField("price", 10L)))
            addDocument(Document.of(StringField("id", "d2", stored = true), TextField("title", "kotlin index", stored = true), TextField("shared", "alpha", stored = true), NumericDocValuesField("price", 20L)))
        }
        val indexB = InMemoryIndex().apply {
            addDocument(Document.of(TextField("tags", "fast", stored = true), TextField("shared", "ignored", stored = true), NumericDocValuesField("rank", 100L)))
            addDocument(Document.of(TextField("tags", "fast", stored = true), TextField("shared", "ignored", stored = true), NumericDocValuesField("rank", 50L)))
            addDocument(Document.of(TextField("tags", "slow", stored = true), TextField("shared", "ignored", stored = true), NumericDocValuesField("rank", 200L)))
        }

        ParallelCompositeReader(indexA.asReader(), indexB.asReader()).use { parallel ->
            val searcher = IndexSearcher(parallel)

            // Cross-reader BooleanQuery: title=kotlin (indexA) AND tags=fast (indexB)
            val q = BooleanQuery(
                listOf(
                    BooleanClause(TermQuery("title", "kotlin"), Occur.Must),
                    BooleanClause(TermQuery("tags", "fast"), Occur.Must),
                ),
            )
            val hits = searcher.search(q, 10)
            assertEquals(listOf(0), hits.scoreDocs.map { it.docId })

            // Sort by doc values from indexB ("rank") descending
            val sorted = searcher.search(
                TermQuery("title", "kotlin"),
                10,
                Sort.of(SortField.Numeric("rank", reverse = true)),
            )
            assertEquals(listOf(2, 0), sorted.scoreDocs.map { it.docId })

            // First reader wins for overlapping "shared" field
            val sharedHits = searcher.search(TermQuery("shared", "alpha"), 10)
            assertEquals(listOf(0, 2), sharedHits.scoreDocs.map { it.docId })
            assertEquals(0, searcher.count(TermQuery("shared", "ignored")))

            // Merged stored fields contain fields from both indexes
            val doc = parallel.storedFields().document(0)
            assertEquals("kotlin search", doc.get("title"))
            assertEquals("fast", doc.get("tags"))
        }
    }
}
