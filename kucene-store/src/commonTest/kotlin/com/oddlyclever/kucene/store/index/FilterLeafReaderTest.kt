package com.oddlyclever.kucene.store.index

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class FilterLeafReaderTest {

    private class FakeLeafReader : LeafReader() {
        var closed = false
        override val maxDoc: Int = 3
        override val numDocs: Int = 3
        override val liveDocs: Bits? = null
        override val fieldInfos: FieldInfos = FieldInfos(
            listOf(
                FieldInfo("body", 0, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS),
                FieldInfo("secret", 1, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS),
            ),
        )

        private val bodyTerms = object : Terms() {
            override fun size(): Long = 1L
            override fun docCount(): Int = 2
            override fun sumTotalTermFreq(): Long = 2L
            override fun iterator(): TermsEnum = object : TermsEnum() {
                private var idx = -1
                private val word = "kotlin"
                override fun next(): String? = if (++idx == 0) word else null
                override fun seekCeil(term: String): SeekStatus =
                    if (term <= word) { idx = 0; if (term == word) SeekStatus.FOUND else SeekStatus.NOT_FOUND } else SeekStatus.END
                override fun term(): String = word
                override fun docFreq(): Int = 2
                override fun totalTermFreq(): Long = 2L
                override fun postings(flags: Int): PostingsEnum = object : PostingsEnum() {
                    private val docs = intArrayOf(0, 2)
                    private var pos = -1
                    override fun docID(): Int = if (pos in docs.indices) docs[pos] else if (pos >= docs.size) NO_MORE_DOCS else -1
                    override fun nextDoc(): Int {
                        pos++
                        return docID()
                    }
                    override fun advance(target: Int): Int {
                        while (nextDoc() < target) {}
                        return docID()
                    }
                    override fun cost(): Long = 2L
                    override fun freq(): Int = 1
                    override fun nextPosition(): Int = 0
                    override fun startOffset(): Int = 0
                    override fun endOffset(): Int = 6
                }
            }
        }

        override fun terms(field: String): Terms? = if (field == "body" || field == "secret") bodyTerms else null
        override fun norms(field: String): NumericDocValues? = null
        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument =
                StoredDocument(listOf(StoredFieldEntry("id", StoredValue.Text("d$docId"))))
        }
        override fun close() {
            closed = true
        }
    }

    @Test
    fun filterLeafReaderAndFilterIndexReaderDelegateAndMask() {
        val raw = FakeLeafReader()
        val masked = object : FilterLeafReader(raw) {
            override fun terms(field: String): Terms? {
                if (field == "secret") return null
                val inner = super.terms(field) ?: return null
                return object : FilterTerms(inner) {
                    override fun iterator(): TermsEnum {
                        val te = super.iterator()
                        return object : FilterTermsEnum(te) {
                            override fun postings(flags: Int): PostingsEnum {
                                val pe = super.postings(flags)
                                return object : FilterPostingsEnum(pe) {
                                    override fun nextDoc(): Int {
                                        var d = super.nextDoc()
                                        while (d == 0) d = super.nextDoc()
                                        return d
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        assertSame(raw, FilterLeafReader.unwrap(masked))
        val doubleWrapped = FilterLeafReader(masked)
        assertSame(raw, FilterLeafReader.unwrap(doubleWrapped))

        assertNull(masked.terms("secret"))
        val t = masked.terms("body")
        assertNotNull(t)
        assertEquals(2, t.docCount())
        val te = t.iterator()
        assertEquals("kotlin", te.next())
        val pe = te.postings()
        assertEquals(2, pe.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, pe.nextDoc())

        val composite = object : IndexReader() {
            private val leaves = listOf(LeafReaderContext(raw, ord = 0, docBase = 0))
            override fun leaves(): List<LeafReaderContext> = leaves
            override fun doClose() = raw.close()
        }
        val filteredIndex = FilterIndexReader(composite) { masked }
        assertSame(masked, filteredIndex.leaves().single().reader)
        assertEquals("d1", filteredIndex.storedFields().document(1).get("id"))
        filteredIndex.close()
        assertEquals(true, raw.closed)
    }
}
