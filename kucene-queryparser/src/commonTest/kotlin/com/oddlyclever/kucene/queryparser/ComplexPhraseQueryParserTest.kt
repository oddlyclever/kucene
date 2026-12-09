package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ComplexPhraseQueryParserTest {
    private fun sampleIndex(): InMemoryIndex = InMemoryIndex().apply {
        addDocument(Document.of(StringField("id", "0"), StringField("role", "admin"), TextField("body", "john smith works on search")))
        addDocument(Document.of(StringField("id", "1"), StringField("role", "user"), TextField("body", "jonathan peters builds search")))
        addDocument(Document.of(StringField("id", "2"), StringField("role", "user"), TextField("body", "john robert smith wrote tests")))
        addDocument(Document.of(StringField("id", "3"), StringField("role", "guest"), TextField("body", "smith john reversed order")))
        addDocument(Document.of(StringField("id", "4"), StringField("role", "admin"), TextField("body", "alpha beta smith")))
    }

    private fun hitIds(index: InMemoryIndex, parser: ComplexPhraseQueryParser, queryStr: String): Set<String> {
        val q = parser.parse(queryStr)
        return index.search(q, 10).scoreDocs.mapTo(LinkedHashSet()) { index.document(it.docId).get("id")!! }
    }

    @Test
    fun parsesWildcardFuzzyOrRangeNegationAndUnorderedPhrases() {
        val index = sampleIndex()
        val qp = ComplexPhraseQueryParser("body")

        assertEquals(setOf("0"), hitIds(index, qp, "\"jo* smith\""))
        assertEquals(setOf("0", "1"), hitIds(index, qp, "\"(john OR jonathan) (smith OR peters*)\""))
        assertEquals(setOf("1"), hitIds(index, qp, "\"jonathn~1 pet*\""))
        assertEquals(setOf("0"), hitIds(index, qp, "\"john -robert smith\"~1"))
        assertEquals(setOf("4"), hitIds(index, qp, "\"[a TO c] smith\""))
        assertEquals(setOf("0"), hitIds(index, qp, "+\"jo* smith\" +role:admin"))

        qp.inOrder = false
        assertEquals(setOf("0", "2", "3"), hitIds(index, qp, "\"smith john\"~2"))
    }

    @Test
    fun rejectsMixedFieldsNestedInsidePhrase() {
        val qp = ComplexPhraseQueryParser("body")
        assertFailsWith<QueryParseException> {
            qp.parse("\"title:john smith\"")
        }
    }
}
