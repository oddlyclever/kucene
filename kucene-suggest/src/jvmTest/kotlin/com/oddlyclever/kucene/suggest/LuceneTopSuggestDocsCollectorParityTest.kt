package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.CollectionTerminatedException as KuceneCollectionTerminatedException
import com.oddlyclever.kucene.suggest.TopSuggestDocsCollector as KuceneTopSuggestDocsCollector
import org.apache.lucene.search.CollectionTerminatedException as LuceneCollectionTerminatedException
import org.apache.lucene.search.suggest.document.TopSuggestDocsCollector as LuceneTopSuggestDocsCollector
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneTopSuggestDocsCollectorParityTest {

    @Test
    fun topSuggestDocsCollectorMatchesLucene10() {
        for (skipDuplicates in listOf(false, true)) {
            val lCol = LuceneTopSuggestDocsCollector(3, skipDuplicates)
            val kCol = KuceneTopSuggestDocsCollector(3, skipDuplicates)

            val samples = listOf(
                Triple(0, "alpha", 10f),
                Triple(1, "beta", 9f),
                Triple(2, "alpha", 8f),
                Triple(3, "gamma", 7f),
                Triple(4, "delta", 5f),
            )
            for ((docId, key, score) in samples) {
                val lTerm = try {
                    lCol.collect(docId, key, null, score)
                    false
                } catch (_: LuceneCollectionTerminatedException) {
                    true
                }
                val kTerm = try {
                    kCol.collect(docId, key, null, score)
                    false
                } catch (_: KuceneCollectionTerminatedException) {
                    true
                }
                assertEquals(lTerm, kTerm, "early termination mismatch skipDuplicates=$skipDuplicates doc=$docId")
            }
            lCol.finish()
            kCol.finish()

            val lRes = lCol.get()
            val kRes = kCol.get()
            assertEquals(lRes.totalHits.value(), kRes.totalHits)
            assertEquals(
                lRes.scoreLookupDocs().map { Triple(it.doc, it.key.toString(), it.score) },
                kRes.scoreLookupDocs.map { Triple(it.doc, it.key, it.score) },
                "results mismatch skipDuplicates=$skipDuplicates",
            )
        }
    }
}
