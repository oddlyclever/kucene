package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

class PhraseWildcardTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("body", "big cat sat"))))
        addDocument(Document(listOf(TextField("body", "big car parked"))))
        addDocument(Document(listOf(TextField("body", "small cat big"))))
    }

    private fun docs(q: Query) = index.search(q, 10).scoreDocs.map { it.docId }.toSet()

    @Test
    fun expandsMultiTermPositions() {
        val q = PhraseWildcardQuery("body", listOf(PhraseWildcardTerm.Single("big"), PhraseWildcardTerm.Multi(PrefixQuery("body", "ca"))), maxMultiTermExpansions = 10)
        assertEquals(setOf(0, 1), docs(q))
        // One expansion allowed: the first matching term in term order, "car".
        assertEquals(setOf(1), docs(q.copy(maxMultiTermExpansions = 1)))
        val sloppy = PhraseWildcardQuery("body", listOf(PhraseWildcardTerm.Multi(PrefixQuery("body", "ca")), PhraseWildcardTerm.Single("big")), slop = 1, maxMultiTermExpansions = 10)
        assertEquals(setOf(2), docs(sloppy))
    }
}
