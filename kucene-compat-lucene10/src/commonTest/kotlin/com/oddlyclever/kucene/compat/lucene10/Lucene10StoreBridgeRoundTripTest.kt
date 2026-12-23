package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** kucene-core's searcher over a Kucene-written Lucene 10 index, on every target. */
class Lucene10StoreBridgeRoundTripTest {
    @Test
    fun coreSearcherRunsOverWriterOutput() {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 25)).use { w ->
            for (i in 0 until 100) {
                val words = listOf("red", if (i % 2 == 0) "fox" else "dog", if (i % 3 == 0) "jumps" else "sleeps")
                w.addDocument(Lucene10Document(listOf(
                    IndexableField.Indexed("body", words.mapIndexed { p, t -> TokenOccurrence(t.encodeToByteArray(), p) }, IndexOptions.DocsAndFreqsAndPositions),
                )))
            }
            w.deleteDocuments(Term("body", "sleeps"))
            w.commit()
        }
        Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
            val searcher = IndexSearcher(reader)
            assertEquals(34, reader.numDocs)
            assertEquals(34, searcher.search(TermQuery("body", "red"), 100).totalHits)
            assertEquals(17, searcher.search(PhraseQuery("body", listOf("fox", "jumps")), 100).totalHits)
            assertEquals(0, searcher.search(PhraseQuery("body", listOf("red", "jumps")), 100).totalHits)
        }
    }
}
