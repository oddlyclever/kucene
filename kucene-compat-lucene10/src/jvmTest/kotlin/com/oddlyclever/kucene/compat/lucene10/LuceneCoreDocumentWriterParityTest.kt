package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.FieldType
import com.oddlyclever.kucene.IntPointField
import com.oddlyclever.kucene.LongPointField
import com.oddlyclever.kucene.NumericDocValuesField
import com.oddlyclever.kucene.SortedDocValuesField
import com.oddlyclever.kucene.SortedSetDocValuesField
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.document.column.BinaryColumn
import com.oddlyclever.kucene.document.column.Column
import com.oddlyclever.kucene.document.column.ColumnBatch
import com.oddlyclever.kucene.document.column.LongColumn
import com.oddlyclever.kucene.document.column.LongTupleCursor
import com.oddlyclever.kucene.document.column.ObjectTupleCursor
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.IndexOptions
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField as LuceneSortedDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField as LuceneSortedSetDocValuesField
import org.apache.lucene.document.StoredField as LuceneStoredField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter as LuceneIndexWriter
import org.apache.lucene.index.IndexWriterConfig as LuceneIndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.BooleanClause
import org.apache.lucene.search.BooleanQuery
import org.apache.lucene.search.PhraseQuery
import org.apache.lucene.search.TermQuery
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.Sort
import org.apache.lucene.search.SortField
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.Directory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Lucene-format writer indexes core documents and column batches as Lucene 10.6's `IndexWriter` does (ADR-0008). */
class LuceneCoreDocumentWriterParityTest {
    private val words = listOf("quick", "brown", "fox", "jumps", "over", "lazy", "dog", "Search", "ENGINE", "kotlin")

    private data class Row(val id: String, val bodies: List<String>, val tag: String, val n: Long, val i: Int, val tags: List<String>)

    private fun rows(): List<Row> {
        val r = Random(3)
        return List(60) { k ->
            Row("$k", List(1 + r.nextInt(2)) { List(2 + r.nextInt(6)) { words.random(r) }.joinToString(" ") }, words.random(r), r.nextLong(-100, 100), r.nextInt(-50, 50), List(r.nextInt(3)) { words.random(r) })
        }
    }

    private fun toLucene(dir: ByteArrayDirectory): ByteBuffersDirectory {
        val target = ByteBuffersDirectory()
        for (name in dir.listAll()) {
            if (name == "write.lock") continue
            val bytes = dir.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            target.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return target
    }

    /** What a query run sees: (id, score) top hits for several queries, a sort by doc values, and point counts. */
    private fun observe(dir: Directory): List<Any> = DirectoryReader.open(dir).use { r ->
        val s = IndexSearcher(r)
        fun t(f: String, v: String) = TermQuery(LuceneTerm(f, v))
        fun bool(occur: BooleanClause.Occur, vararg qs: org.apache.lucene.search.Query) = BooleanQuery.Builder().apply { qs.forEach { add(it, occur) } }.build()
        val queries = listOf(
            bool(BooleanClause.Occur.SHOULD, t("body", "quick"), t("body", "fox")),
            PhraseQuery("body", "lazy", "dog"),
            PhraseQuery(3, "body", "fox", "jumps"),
            t("tag", "brown"),
            bool(BooleanClause.Occur.SHOULD, t("body", "search"), t("body", "engine")),
            bool(BooleanClause.Occur.MUST, t("body", "kotlin"), t("tag", "dog")),
        )
        val out = ArrayList<Any>()
        for (q in queries) {
            out.add(q.toString() to s.search(q, 30).scoreDocs.map { s.storedFields().document(it.doc).get("id") to it.score })
        }
        out.add(s.search(org.apache.lucene.search.MatchAllDocsQuery(), 60, Sort(SortField("n", SortField.Type.LONG), SortField("tag", SortField.Type.STRING))).scoreDocs
            .map { s.storedFields().document(it.doc).get("id") })
        out.add(s.count(IntPoint.newRangeQuery("i", -10, 20)) to s.count(LongPoint.newRangeQuery("n", 0, 50)))
        out.add((0 until r.maxDoc()).map { d -> s.storedFields().document(d).let { it.get("id") to it.getValues("body").toList() } }.sortedBy { it.first })
        out
    }

    @Test
    fun coreDocumentsMatchLucene() {
        val rows = rows()
        val lucene = ByteBuffersDirectory()
        LuceneIndexWriter(lucene, LuceneIndexWriterConfig(LuceneStandardAnalyzer()).setMaxBufferedDocs(25)).use { w ->
            for (row in rows) w.addDocument(LuceneDocument().apply {
                add(LuceneStringField("id", row.id, LuceneField.Store.YES))
                for (b in row.bodies) add(LuceneTextField("body", b, LuceneField.Store.YES))
                add(LuceneStringField("tag", row.tag, LuceneField.Store.NO))
                add(LuceneSortedDocValuesField("tag", BytesRef(row.tag)))
                add(LuceneNumericDocValuesField("n", row.n))
                add(LongPoint("n", row.n))
                add(IntPoint("i", row.i))
                for (t in row.tags) add(LuceneSortedSetDocValuesField("tags", BytesRef(t)))
                add(LuceneStoredField("note", "row ${row.id}"))
            })
        }
        val dir = ByteArrayDirectory()
        IndexWriter(dir, IndexWriterConfig().apply { setAnalyzer(StandardAnalyzer); setMaxBufferedDocs(25) }).use { w ->
            for (row in rows) w.addDocument(Document(buildList {
                add(StringField("id", row.id, stored = true))
                for (b in row.bodies) add(TextField("body", b, stored = true))
                add(StringField("tag", row.tag, stored = false))
                add(SortedDocValuesField("tag", row.tag))
                add(NumericDocValuesField("n", row.n))
                add(LongPointField("n", row.n))
                add(IntPointField("i", row.i))
                for (t in row.tags) add(SortedSetDocValuesField("tags", t))
                add(StoredField("note", "row ${row.id}"))
            }))
            w.commit()
        }
        val k = toLucene(dir)
        CheckIndex(k).use { assertTrue(it.checkIndex().clean) }
        assertEquals(observe(lucene), observe(k))
    }

    @Test
    fun columnBatchMatchesLuceneDocuments() {
        val rows = rows()
        val lucene = ByteBuffersDirectory()
        LuceneIndexWriter(lucene, LuceneIndexWriterConfig(LuceneStandardAnalyzer())).use { w ->
            for (row in rows) w.addDocument(LuceneDocument().apply {
                add(LuceneStringField("id", row.id, LuceneField.Store.YES))
                add(LuceneTextField("body", row.bodies[0], LuceneField.Store.YES))
                add(LuceneStringField("tag", row.tag, LuceneField.Store.NO))
                add(LuceneSortedDocValuesField("tag", BytesRef(row.tag)))
                add(LuceneNumericDocValuesField("n", row.n))
                add(LongPoint("n", row.n))
                add(IntPoint("i", row.i))
            })
        }
        fun type(block: FieldType.() -> Unit) = FieldType().apply(block).also { it.freeze() }
        fun bytesColumn(name: String, t: FieldType, values: List<String>): Column = object : BinaryColumn(name, t, Column.Density.SPARSE) {
            override fun storedType(): com.oddlyclever.kucene.store.index.StoredValue.Type = com.oddlyclever.kucene.store.index.StoredValue.Type.STRING
            override fun tuples(): ObjectTupleCursor<ByteArray> = object : ObjectTupleCursor<ByteArray>() {
                var d = -1
                override fun nextDoc(): Int = if (++d < values.size) d else DocIdSetIterator.NO_MORE_DOCS
                override fun value(): ByteArray = values[d].encodeToByteArray()
            }
        }
        fun longColumn(name: String, t: FieldType, kind: LongColumn.NumericKind, values: List<Long>): Column = object : LongColumn(name, t, Column.Density.SPARSE, kind) {
            override fun tuples(): LongTupleCursor = object : LongTupleCursor() {
                var d = -1
                override fun nextDoc(): Int = if (++d < values.size) d else DocIdSetIterator.NO_MORE_DOCS
                override fun longValue(): Long = values[d]
            }
        }
        val idType = type { setStored(true); setTokenized(false); setOmitNorms(true); setIndexOptions(IndexOptions.DOCS) }
        val tagType = type { setTokenized(false); setOmitNorms(true); setIndexOptions(IndexOptions.DOCS); setDocValuesType(DocValuesType.SORTED) }
        val nType = type { setIndexOptions(IndexOptions.NONE); setDocValuesType(DocValuesType.NUMERIC); setDimensions(1, 8) }
        val iType = type { setIndexOptions(IndexOptions.NONE); setDimensions(1, 4) }
        val batch = object : ColumnBatch() {
            override fun numDocs(): Int = rows.size
            override fun columns(): Iterable<Column> = listOf(
                bytesColumn("id", idType, rows.map { it.id }),
                bytesColumn("tag", tagType, rows.map { it.tag }),
                longColumn("n", nType, LongColumn.NumericKind.LONG, rows.map { it.n }),
                longColumn("i", iType, LongColumn.NumericKind.INT, rows.map { it.i.toLong() }),
            )
        }
        val dir = ByteArrayDirectory()
        IndexWriter(dir, IndexWriterConfig().apply { setAnalyzer(StandardAnalyzer) }).use { w ->
            // Text goes in per document; the batch carries the keyword, doc-values and point columns.
            w.addBatch(batch)
            w.commit()
        }
        // The batch alone has no body text: compare everything but the text queries and stored bodies.
        DirectoryReader.open(toLucene(dir)).use { kr ->
            DirectoryReader.open(lucene).use { lr ->
                val ks = IndexSearcher(kr); val ls = IndexSearcher(lr)
                for (q in listOf(org.apache.lucene.search.TermQuery(LuceneTerm("tag", "fox")), IntPoint.newRangeQuery("i", -10, 20), LongPoint.newRangeQuery("n", 0, 50))) {
                    assertEquals(ls.search(q, 60).scoreDocs.map { ls.storedFields().document(it.doc).get("id") to it.score },
                        ks.search(q, 60).scoreDocs.map { ks.storedFields().document(it.doc).get("id") to it.score }, "$q")
                }
                val sort = Sort(SortField("n", SortField.Type.LONG), SortField("tag", SortField.Type.STRING))
                assertEquals(ls.search(org.apache.lucene.search.MatchAllDocsQuery(), 60, sort).scoreDocs.map { ls.storedFields().document(it.doc).get("id") },
                    ks.search(org.apache.lucene.search.MatchAllDocsQuery(), 60, sort).scoreDocs.map { ks.storedFields().document(it.doc).get("id") })
            }
        }
    }
}
