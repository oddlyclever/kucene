package com.oddlyclever.kucene

import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document as LuceneDoc
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.misc.CollectorMemoryTracker as LuceneMemoryTracker
import org.apache.lucene.misc.search.HumanReadableQuery as LuceneHumanReadableQuery
import org.apache.lucene.misc.search.MemoryAccountingBitsetCollector as LuceneBitsetCollector
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneMiscExtrasParityTest {
    @Test
    fun humanReadableQueryBitsetCollectorAndGetTermInfoMatchLucene10() {
        val luceneDir = ByteBuffersDirectory()
        val kIndex = InMemoryIndex()

        IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(2)).use { w ->
            val docs = listOf(
                "0" to "red green red",
                "1" to "blue green",
                "2" to "red yellow",
                "3" to "purple",
            )
            for ((id, body) in docs) {
                w.addDocument(
                    LuceneDoc().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        add(LuceneTextField("body", body, LuceneField.Store.NO))
                    },
                )
                kIndex.addDocument(
                    Document(
                        listOf(
                            StringField("id", id, stored = true),
                            TextField("body", body),
                        ),
                    ),
                )
            }
            w.commit()
        }

        DirectoryReader.open(luceneDir).use { lr ->
            val ls = LuceneSearcher(lr)
            val kr = kIndex.asReader()
            val ks = IndexSearcher(kr)

            val lTerm = LuceneTermQuery(Term("body", "red"))
            val lHuman = LuceneHumanReadableQuery(lTerm, "tag")
            val kTerm = TermQuery("body", "red")
            val kHuman = HumanReadableQuery(kTerm, "tag")

            assertEquals("tag:${lTerm.toString("body")}", lHuman.toString("body"))
            assertEquals("tag:$kTerm", kHuman.toString())

            val lHits = ls.search(lHuman, 10)
            val kHits = ks.search(kHuman, 10)
            assertEquals(lHits.totalHits.value().toInt(), kHits.totalHits)
            for (i in lHits.scoreDocs.indices) {
                assertEquals(
                    lr.storedFields().document(lHits.scoreDocs[i].doc).get("id"),
                    ks.storedDocument(kHits.scoreDocs[i].docId).fields.first { it.name == "id" }.value,
                )
                assertTrue(abs(lHits.scoreDocs[i].score.toDouble() - kHits.scoreDocs[i].score) < 1e-5)
            }

            // GetTermInfo parity
            val info = GetTermInfo.getTermInfo(kr, "body", "red")
            assertEquals(lr.docFreq(Term("body", "red")), info.docFreq)
            assertEquals(lr.totalTermFreq(Term("body", "red")), info.totalTermFreq)

            // MemoryAccountingBitsetCollector parity
            val lTracker = LuceneMemoryTracker("t", 1_000_000L)
            val lCollector = LuceneBitsetCollector(lTracker)
            ls.search(lTerm, lCollector)
            val lBits = ls.search(lTerm, 10).scoreDocs.map { it.doc }.toSet()

            val kTracker = CollectorMemoryTracker("t", 1_000_000L)
            val kCollector = MemoryAccountingBitsetCollector(kTracker)
            val kBitSet = kCollector.collect(ks, kHuman)
            val kBits = buildSet {
                var b = kBitSet.nextSetBit(0)
                while (b != -1) {
                    add(b + kCollector.minDocBase)
                    b = kBitSet.nextSetBit(b + 1)
                }
            }
            assertEquals(lBits, kBits)
            assertTrue(lTracker.bytes > 0L && kTracker.getBytes() > 0L)
        }
    }
}
