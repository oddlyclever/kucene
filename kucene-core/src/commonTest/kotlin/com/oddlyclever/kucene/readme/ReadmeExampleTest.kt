package com.oddlyclever.kucene.readme

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import kotlin.test.Test
import kotlin.test.assertEquals

/** Keeps the README quick-start example compiling and correct. */
class ReadmeExampleTest {
    @Test
    fun quickStart() {
        val index = InMemoryIndex()
        index.addDocument(Document.of(StringField("id", "1"), TextField("body", "The quick brown fox")))
        index.addDocument(Document.of(StringField("id", "2"), TextField("body", "A lazy brown dog")))

        val hits = index.search(TermQuery("body", "brown"), topN = 10)
        val ids = hits.scoreDocs.map { index.document(it.docId).get("id") }
        assertEquals(setOf("1", "2"), ids.toSet())
    }
}
