package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Lucene10NrtReaderTest {
    private fun doc(i: Int) = Lucene10Document(listOf(
        IndexableField.Indexed.keyword("id", "$i"),
        IndexableField.Indexed("body", listOf(TokenOccurrence("all".encodeToByteArray(), 0))),
    ))

    @Test
    fun seesUncommittedChangesAsPointInTimeViews() {
        val dir = ByteArrayDirectory()
        val w = Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 10))
        for (i in 0 until 30) w.addDocument(doc(i))
        w.commit()
        for (i in 30 until 45) w.addDocument(doc(i))
        w.deleteDocuments(Term("id", "3"), Term("id", "40"))
        val before = dir.listAll().filter { it.startsWith("segments_") }
        val first = w.openReader()
        assertEquals(before, dir.listAll().filter { it.startsWith("segments_") }, "no commit written")
        assertEquals(43, first.numDocs)
        assertEquals(43, first.termQuery("body", "all".encodeToByteArray(), n = 100).size)

        w.deleteDocuments(Term("id", "5"))
        for (i in 45 until 50) w.addDocument(doc(i))
        assertEquals(43, first.numDocs, "earlier reader keeps its view")
        w.openReader().use { second -> assertEquals(47, second.numDocs) }
        first.close()

        w.rollback()
        Lucene10IndexReader.open(dir).use { committed ->
            assertEquals(30, committed.numDocs)
            assertTrue(committed.termQuery("id", "3".encodeToByteArray()).isNotEmpty())
        }
    }
}
